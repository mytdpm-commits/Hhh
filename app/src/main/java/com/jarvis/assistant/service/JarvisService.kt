package com.jarvis.assistant.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.R
import com.jarvis.assistant.MainActivity
import com.jarvis.assistant.audio.MicrophoneArbiter
import com.jarvis.assistant.audio.PcmAudioPlayer
import com.jarvis.assistant.audio.PcmAudioRecorder
import com.jarvis.assistant.data.AssistantState
import com.jarvis.assistant.data.JarvisPreferences
import com.jarvis.assistant.data.JarvisStateBus
import com.jarvis.assistant.data.JarvisVoice
import com.jarvis.assistant.data.MicOwner
import com.jarvis.assistant.data.PendingConfirmation
import com.jarvis.assistant.live.GeminiLiveClient
import com.jarvis.assistant.live.GeminiLiveListener
import com.jarvis.assistant.live.GeminiToolCall
import com.jarvis.assistant.tools.JarvisToolExecutor
import com.jarvis.assistant.tools.ToolHostCallbacks
import com.jarvis.assistant.wake.VoskModelManager
import com.jarvis.assistant.wake.VoskWakeDetector
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

/**
 * Foreground microphone service coordinating single-owner mic arbitration between
 * offline Vosk wake-word listening and real-time Gemini Live voice sessions.
 */
class JarvisService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private lateinit var prefs: JarvisPreferences
    private lateinit var modelManager: VoskModelManager
    private lateinit var wakeDetector: VoskWakeDetector
    private lateinit var audioRecorder: PcmAudioRecorder
    private lateinit var audioPlayer: PcmAudioPlayer
    private lateinit var liveClient: GeminiLiveClient
    private lateinit var toolExecutor: JarvisToolExecutor

    private var pendingConfirmationDeferred: CompletableDeferred<Boolean>? = null
    private var isLiveSessionActive = false

    override fun onCreate() {
        super.onCreate()
        prefs = JarvisPreferences(this)
        modelManager = VoskModelManager(this)
        modelManager.syncStatus()
        createNotificationChannel()

        audioPlayer = PcmAudioPlayer(
            onLevelChanged = { level ->
                JarvisStateBus.update { it.copy(outputLevel = level) }
            },
            onPlaybackStateChanged = { speaking ->
                if (isLiveSessionActive) {
                    JarvisStateBus.update { snapshot ->
                        if (snapshot.state == AssistantState.AWAITING_CONFIRMATION) {
                            snapshot
                        } else {
                            val nextState = if (speaking) AssistantState.SPEAKING else AssistantState.LISTENING
                            snapshot.copy(state = nextState, statusDetail = nextState.displayLabel)
                        }
                    }
                }
            }
        )

        audioRecorder = PcmAudioRecorder(
            onAudioChunk = { chunk -> liveClient.sendPcm16AudioChunk(chunk) },
            onLevelChanged = { level ->
                JarvisStateBus.update { it.copy(inputLevel = level) }
            },
            onSpeechDetected = {
                if (isLiveSessionActive) {
                    // Interrupt local speaker output smoothly when user starts speaking over Jarvis.
                    audioPlayer.interrupt()
                    JarvisStateBus.update { snapshot ->
                        if (snapshot.state == AssistantState.SPEAKING || snapshot.state == AssistantState.THINKING) {
                            snapshot.copy(state = AssistantState.LISTENING, statusDetail = "Listening")
                        } else snapshot
                    }
                }
            },
            onSilenceDetected = {
                if (isLiveSessionActive) {
                    liveClient.sendAudioStreamEnd()
                    JarvisStateBus.update { snapshot ->
                        if (snapshot.state == AssistantState.LISTENING) {
                            snapshot.copy(state = AssistantState.THINKING, statusDetail = "Thinking")
                        } else snapshot
                    }
                }
            },
            onError = { message ->
                JarvisStateBus.log("AUDIO_IN", message)
                JarvisStateBus.update {
                    it.copy(state = AssistantState.ERROR, statusDetail = message, errorMessage = message)
                }
            }
        )

        wakeDetector = VoskWakeDetector(
            onWakeDetected = { phrase ->
                serviceScope.launch {
                    JarvisStateBus.update { it.copy(lastWakePhrase = phrase) }
                    MicrophoneArbiter.release(MicOwner.VOSK_WAKE)
                    startLiveSession()
                }
            },
            onLevelChanged = { level ->
                if (!isLiveSessionActive) {
                    JarvisStateBus.update { it.copy(inputLevel = level) }
                }
            },
            onError = { message ->
                JarvisStateBus.log("WAKE", message)
                serviceScope.launch {
                    MicrophoneArbiter.release(MicOwner.VOSK_WAKE)
                    JarvisStateBus.update {
                        it.copy(statusDetail = message, errorMessage = message)
                    }
                }
            }
        )

        toolExecutor = JarvisToolExecutor(
            context = this,
            callbacks = object : ToolHostCallbacks {
                override suspend fun requestConfirmation(
                    toolName: String,
                    targetDescription: String,
                    detail: String
                ): Boolean {
                    val requestId = UUID.randomUUID().toString()
                    val deferred = CompletableDeferred<Boolean>()
                    pendingConfirmationDeferred?.complete(false)
                    pendingConfirmationDeferred = deferred

                    JarvisStateBus.update {
                        it.copy(
                            state = AssistantState.AWAITING_CONFIRMATION,
                            statusDetail = targetDescription,
                            pendingConfirmation = PendingConfirmation(
                                id = requestId,
                                toolName = toolName,
                                targetDescription = targetDescription,
                                detail = detail
                            )
                        )
                    }

                    val approved = withTimeoutOrNull(45_000L) { deferred.await() } ?: false
                    pendingConfirmationDeferred = null
                    JarvisStateBus.update {
                        it.copy(
                            pendingConfirmation = null,
                            state = if (isLiveSessionActive) AssistantState.EXECUTING_TOOL else AssistantState.IDLE,
                            statusDetail = if (isLiveSessionActive) "Executing action" else AssistantState.IDLE.displayLabel
                        )
                    }
                    return approved
                }

                override fun onVoiceSwitchRequested(voice: JarvisVoice) {
                    prefs.setVoice(voice)
                    JarvisStateBus.update { it.copy(activeVoice = voice) }
                    liveClient.switchVoice(voice)
                }

                override fun onTaskCompleted(summary: String) {
                    JarvisStateBus.log("TASK", "Completed: $summary")
                    JarvisStateBus.update { it.copy(statusDetail = summary.take(48)) }
                }
            }
        )

        liveClient = GeminiLiveClient(
            scope = serviceScope,
            listener = object : GeminiLiveListener {
                override fun onConnecting() {
                    JarvisStateBus.update {
                        it.copy(
                            state = AssistantState.CONNECTING,
                            statusDetail = "Connecting",
                            errorMessage = null,
                            isConnected = false
                        )
                    }
                    updateNotification(getString(R.string.notification_live_session))
                }

                override fun onSetupComplete() {
                    audioPlayer.start()
                    val micStarted = audioRecorder.start(serviceScope)
                    JarvisStateBus.update {
                        it.copy(
                            state = if (micStarted) AssistantState.LISTENING else AssistantState.ERROR,
                            statusDetail = if (micStarted) "Listening" else "Microphone unavailable",
                            isConnected = true,
                            isSessionActive = true
                        )
                    }
                }

                override fun onAudioOutput(pcm24kBytes: ByteArray) {
                    audioPlayer.enqueuePcm24k(pcm24kBytes)
                }

                override fun onInterrupted() {
                    audioPlayer.interrupt()
                    JarvisStateBus.update {
                        it.copy(state = AssistantState.LISTENING, statusDetail = "Listening")
                    }
                }

                override fun onTurnComplete() {
                    JarvisStateBus.update { snapshot ->
                        if (snapshot.state == AssistantState.THINKING) {
                            snapshot.copy(state = AssistantState.LISTENING, statusDetail = "Listening")
                        } else snapshot
                    }
                }

                override fun onToolCalls(calls: List<GeminiToolCall>) {
                    serviceScope.launch(Dispatchers.IO) {
                        calls.forEach { call ->
                            JarvisStateBus.update {
                                it.copy(
                                    state = AssistantState.EXECUTING_TOOL,
                                    statusDetail = call.name.replace('_', ' '),
                                    lastToolName = call.name
                                )
                            }
                            val result = toolExecutor.execute(call.name, call.args)
                            liveClient.sendToolResponse(call.id, call.name, result)
                        }
                        if (isLiveSessionActive) {
                            JarvisStateBus.update {
                                it.copy(state = AssistantState.LISTENING, statusDetail = "Listening")
                            }
                        }
                    }
                }

                override fun onReconnecting(attempt: Int, maxAttempts: Int) {
                    JarvisStateBus.update {
                        it.copy(
                            state = AssistantState.RECONNECTING,
                            statusDetail = "Reconnecting ($attempt/$maxAttempts)",
                            isConnected = false
                        )
                    }
                }

                override fun onDisconnected(reason: String) {
                    JarvisStateBus.log("LIVE", "Disconnected: $reason")
                    serviceScope.launch {
                        cleanupLiveSession(resumeWakeIfEnabled = true)
                    }
                }

                override fun onError(message: String, fatal: Boolean) {
                    JarvisStateBus.log("LIVE", "Error (fatal=$fatal): $message")
                    serviceScope.launch {
                        if (fatal) {
                            cleanupLiveSession(resumeWakeIfEnabled = false)
                            JarvisStateBus.update {
                                it.copy(
                                    state = AssistantState.ERROR,
                                    statusDetail = message,
                                    errorMessage = message,
                                    isConnected = false,
                                    isSessionActive = false
                                )
                            }
                        }
                    }
                }
            }
        )

        JarvisStateBus.update {
            it.copy(
                activeVoice = prefs.getVoice(),
                wakeWordEnabled = prefs.isWakeWordEnabled(),
                isLightTheme = prefs.isLightTheme(),
                accessibilityEnabled = JarvisAccessibilityService.isServiceEnabled(this)
            )
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureForeground(getString(R.string.notification_idle))

        when (intent?.action) {
            ACTION_START_SESSION -> serviceScope.launch { startLiveSession() }
            ACTION_STOP_SESSION -> serviceScope.launch { stopLiveSession() }
            ACTION_TOGGLE_SESSION -> serviceScope.launch {
                if (isLiveSessionActive) stopLiveSession() else startLiveSession()
            }
            ACTION_SYNC_WAKE -> serviceScope.launch { syncWakeListener() }
            ACTION_SWITCH_VOICE -> {
                val voice = JarvisVoice.fromName(intent.getStringExtra(EXTRA_VOICE_NAME))
                prefs.setVoice(voice)
                JarvisStateBus.update { it.copy(activeVoice = voice) }
                if (isLiveSessionActive) {
                    liveClient.switchVoice(voice)
                }
            }
            ACTION_CONFIRM_TOOL -> {
                pendingConfirmationDeferred?.complete(true)
            }
            ACTION_CANCEL_TOOL -> {
                pendingConfirmationDeferred?.complete(false)
            }
            ACTION_STOP_ALL -> serviceScope.launch {
                cleanupLiveSession(resumeWakeIfEnabled = false)
                stopWakeListener()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
            else -> serviceScope.launch { syncWakeListener() }
        }
        return START_STICKY
    }

    private suspend fun startLiveSession() {
        if (!hasAudioPermission()) {
            JarvisStateBus.update {
                it.copy(
                    state = AssistantState.ERROR,
                    statusDetail = "Microphone permission required",
                    errorMessage = "Grant microphone permission to talk with Jarvis."
                )
            }
            return
        }

        val apiKey = prefs.getApiKey()
        if (apiKey.isEmpty()) {
            JarvisStateBus.update {
                it.copy(
                    state = AssistantState.ERROR,
                    statusDetail = "API key required in Settings",
                    errorMessage = "Open Settings and save your Gemini API key."
                )
            }
            return
        }

        isLiveSessionActive = true
        JarvisStateBus.update {
            it.copy(
                isSessionActive = true,
                state = AssistantState.CONNECTING,
                statusDetail = "Connecting",
                errorMessage = null
            )
        }

        MicrophoneArbiter.acquire(MicOwner.GEMINI_LIVE) { previous ->
            if (previous == MicOwner.VOSK_WAKE) {
                wakeDetector.stop()
            }
        }

        updateNotification(getString(R.string.notification_live_session))
        liveClient.connect(
            apiKey = apiKey,
            modelName = prefs.getModelName(),
            voice = prefs.getVoice()
        )
    }

    private suspend fun stopLiveSession() {
        liveClient.disconnect("Stopped by user")
        cleanupLiveSession(resumeWakeIfEnabled = true)
    }

    private suspend fun cleanupLiveSession(resumeWakeIfEnabled: Boolean) {
        isLiveSessionActive = false
        pendingConfirmationDeferred?.complete(false)
        pendingConfirmationDeferred = null
        audioRecorder.stop()
        audioPlayer.stop()
        MicrophoneArbiter.release(MicOwner.GEMINI_LIVE)

        JarvisStateBus.update {
            it.copy(
                isSessionActive = false,
                isConnected = false,
                inputLevel = 0f,
                outputLevel = 0f,
                pendingConfirmation = null,
                state = AssistantState.IDLE,
                statusDetail = AssistantState.IDLE.displayLabel
            )
        }

        if (resumeWakeIfEnabled && prefs.isWakeWordEnabled()) {
            syncWakeListener()
        } else {
            updateNotification(getString(R.string.notification_idle))
        }
    }

    private suspend fun syncWakeListener() {
        if (isLiveSessionActive) return
        if (!prefs.isWakeWordEnabled()) {
            stopWakeListener()
            JarvisStateBus.update {
                it.copy(
                    wakeWordEnabled = false,
                    state = AssistantState.IDLE,
                    statusDetail = AssistantState.IDLE.displayLabel
                )
            }
            updateNotification(getString(R.string.notification_idle))
            return
        }

        if (!hasAudioPermission()) {
            JarvisStateBus.update {
                it.copy(
                    state = AssistantState.IDLE,
                    statusDetail = "Microphone permission required"
                )
            }
            return
        }

        modelManager.unpackBundledIfPresent()
        if (!modelManager.isModelReady()) {
            modelManager.syncStatus()
            JarvisStateBus.update {
                it.copy(
                    wakeWordEnabled = true,
                    state = AssistantState.IDLE,
                    statusDetail = "Download wake model in Settings"
                )
            }
            updateNotification(getString(R.string.notification_idle))
            return
        }

        MicrophoneArbiter.acquire(MicOwner.VOSK_WAKE) { previous ->
            if (previous == MicOwner.GEMINI_LIVE) {
                audioRecorder.stop()
            }
        }

        val started = wakeDetector.start(serviceScope, modelManager.getModelDir())
        if (started) {
            JarvisStateBus.update {
                it.copy(
                    wakeWordEnabled = true,
                    state = AssistantState.WAKE_LISTENING,
                    statusDetail = AssistantState.WAKE_LISTENING.displayLabel,
                    errorMessage = null
                )
            }
            updateNotification(getString(R.string.notification_listening_wake))
        } else {
            MicrophoneArbiter.release(MicOwner.VOSK_WAKE)
        }
    }

    private suspend fun stopWakeListener() {
        wakeDetector.stop()
        MicrophoneArbiter.release(MicOwner.VOSK_WAKE)
    }

    private fun hasAudioPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun ensureForeground(statusText: String) {
        val notification = buildNotification(statusText)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun updateNotification(statusText: String) {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(NOTIFICATION_ID, buildNotification(statusText))
    }

    private fun buildNotification(statusText: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, JarvisService::class.java).apply { action = ACTION_STOP_ALL },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(getString(R.string.notification_title))
            .setContentText(statusText)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(openIntent)
            .addAction(0, getString(R.string.action_stop), stopIntent)
            .build()
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.notification_channel_description)
            setShowBadge(false)
        }
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(channel)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        isLiveSessionActive = false
        pendingConfirmationDeferred?.complete(false)
        audioRecorder.stop()
        audioPlayer.stop()
        wakeDetector.release()
        liveClient.release()
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "jarvis_voice_service_channel"
        private const val NOTIFICATION_ID = 7001

        const val ACTION_START_SESSION = "com.jarvis.assistant.action.START_SESSION"
        const val ACTION_STOP_SESSION = "com.jarvis.assistant.action.STOP_SESSION"
        const val ACTION_TOGGLE_SESSION = "com.jarvis.assistant.action.TOGGLE_SESSION"
        const val ACTION_SYNC_WAKE = "com.jarvis.assistant.action.SYNC_WAKE"
        const val ACTION_SWITCH_VOICE = "com.jarvis.assistant.action.SWITCH_VOICE"
        const val ACTION_CONFIRM_TOOL = "com.jarvis.assistant.action.CONFIRM_TOOL"
        const val ACTION_CANCEL_TOOL = "com.jarvis.assistant.action.CANCEL_TOOL"
        const val ACTION_STOP_ALL = "com.jarvis.assistant.action.STOP_ALL"
        const val EXTRA_VOICE_NAME = "extra_voice_name"

        fun dispatch(context: Context, action: String, voiceName: String? = null) {
            val intent = Intent(context, JarvisService::class.java).apply {
                this.action = action
                if (voiceName != null) putExtra(EXTRA_VOICE_NAME, voiceName)
            }
            ContextCompat.startForegroundService(context, intent)
        }
    }
}
