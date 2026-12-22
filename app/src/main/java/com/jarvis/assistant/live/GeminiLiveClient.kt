package com.jarvis.assistant.live

import android.util.Base64
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.jarvis.assistant.audio.AudioConstants
import com.jarvis.assistant.data.JarvisStateBus
import com.jarvis.assistant.data.JarvisVoice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

data class GeminiToolCall(
    val id: String,
    val name: String,
    val args: JsonObject
)

interface GeminiLiveListener {
    fun onConnecting()
    fun onSetupComplete()
    fun onAudioOutput(pcm24kBytes: ByteArray)
    fun onInterrupted()
    fun onTurnComplete()
    fun onToolCalls(calls: List<GeminiToolCall>)
    fun onReconnecting(attempt: Int, maxAttempts: Int)
    fun onDisconnected(reason: String)
    fun onError(message: String, fatal: Boolean)
}

/**
 * Real OkHttp WebSocket client for Gemini Live BidiGenerateContent.
 * Handles both text and binary JSON frames, setup handshake, 16 kHz PCM streaming,
 * 24 kHz PCM playback events, barge-in interruptions, tool calls, voice switching,
 * and exponential-backoff reconnection. Never logs API keys.
 */
class GeminiLiveClient(
    private val scope: CoroutineScope,
    private val listener: GeminiLiveListener
) {
    private val okHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    @Volatile
    private var webSocket: WebSocket? = null
    private val isSetupComplete = AtomicBoolean(false)
    private val manualDisconnect = AtomicBoolean(false)
    private val isConnecting = AtomicBoolean(false)

    private var currentApiKey: String = ""
    private var currentModel: String = GeminiLiveConfig.DEFAULT_MODEL
    private var currentVoice: JarvisVoice = JarvisVoice.DEFAULT
    private var reconnectAttempt = 0
    private var reconnectJob: Job? = null
    private var pendingVoiceAnnouncement: String? = null

    fun isReady(): Boolean = webSocket != null && isSetupComplete.get()

    fun connect(apiKey: String, modelName: String, voice: JarvisVoice) {
        val trimmedKey = apiKey.trim()
        if (trimmedKey.isEmpty()) {
            listener.onError("Gemini API key is missing. Add it in Settings.", fatal = true)
            return
        }

        manualDisconnect.set(false)
        currentApiKey = trimmedKey
        currentModel = modelName.ifBlank { GeminiLiveConfig.DEFAULT_MODEL }
        currentVoice = voice
        reconnectJob?.cancel()
        openSocket(isReconnect = false)
    }

    /**
     * Switches the active Gemini Live voice mid-conversation by cleanly re-handshaking
     * the session with the new prebuilt voice configuration.
     */
    fun switchVoice(newVoice: JarvisVoice) {
        currentVoice = newVoice
        if (currentApiKey.isEmpty() || manualDisconnect.get()) return
        pendingVoiceAnnouncement = "Voice switched to ${newVoice.voiceName}. Briefly confirm in one short sentence."
        JarvisStateBus.log("LIVE", "Reconnecting to apply voice ${newVoice.voiceName}")
        isSetupComplete.set(false)
        webSocket?.close(1000, "Voice switch")
        webSocket = null
        reconnectAttempt = 0
        openSocket(isReconnect = false)
    }

    fun disconnect(reason: String = "Session ended") {
        manualDisconnect.set(true)
        isSetupComplete.set(false)
        isConnecting.set(false)
        reconnectJob?.cancel()
        reconnectJob = null
        pendingVoiceAnnouncement = null
        val ws = webSocket
        webSocket = null
        try {
            ws?.close(1000, reason)
        } catch (_: Exception) {
        }
        listener.onDisconnected(reason)
    }

    fun sendPcm16AudioChunk(pcmBytes: ByteArray): Boolean {
        val ws = webSocket ?: return false
        if (!isSetupComplete.get() || pcmBytes.isEmpty()) return false

        val encoded = Base64.encodeToString(pcmBytes, Base64.NO_WRAP)
        val payload = JsonObject().apply {
            add("realtimeInput", JsonObject().apply {
                add("mediaChunks", JsonArray().apply {
                    add(JsonObject().apply {
                        addProperty("mimeType", AudioConstants.INPUT_MIME_TYPE)
                        addProperty("data", encoded)
                    })
                })
            })
        }.toString()
        return ws.send(payload)
    }

    fun sendAudioStreamEnd() {
        val ws = webSocket ?: return
        if (!isSetupComplete.get()) return
        val payload = JsonObject().apply {
            add("realtimeInput", JsonObject().apply {
                addProperty("audioStreamEnd", true)
            })
        }.toString()
        ws.send(payload)
    }

    fun sendTextTurn(text: String) {
        val ws = webSocket ?: return
        if (!isSetupComplete.get() || text.isBlank()) return
        val payload = JsonObject().apply {
            add("clientContent", JsonObject().apply {
                add("turns", JsonArray().apply {
                    add(JsonObject().apply {
                        addProperty("role", "user")
                        add("parts", JsonArray().apply {
                            add(JsonObject().apply {
                                addProperty("text", text)
                            })
                        })
                    })
                })
                addProperty("turnComplete", true)
            })
        }.toString()
        ws.send(payload)
    }

    fun sendToolResponse(callId: String, toolName: String, result: JsonObject) {
        val ws = webSocket ?: return
        if (!isSetupComplete.get()) return
        val responseObj = JsonObject().apply {
            add("toolResponse", JsonObject().apply {
                add("functionResponses", JsonArray().apply {
                    add(JsonObject().apply {
                        addProperty("id", callId)
                        addProperty("name", toolName)
                        add("response", JsonObject().apply {
                            add("output", result)
                        })
                    })
                })
            })
        }
        ws.send(responseObj.toString())
        JarvisStateBus.log("LIVE", "Sent toolResponse for $toolName")
    }

    private fun openSocket(isReconnect: Boolean) {
        if (!isConnecting.compareAndSet(false, true)) return

        if (isReconnect) {
            listener.onReconnecting(reconnectAttempt, MAX_RECONNECT_ATTEMPTS)
        } else {
            listener.onConnecting()
        }

        val encodedKey = URLEncoder.encode(currentApiKey, StandardCharsets.UTF_8.name())
        val request = Request.Builder()
            .url("${GeminiLiveConfig.WS_BASE_URL}?key=$encodedKey")
            .build()

        JarvisStateBus.log("LIVE", "Opening WebSocket (${currentModel}, voice=${currentVoice.voiceName})")
        webSocket = okHttpClient.newWebSocket(request, socketListener)
    }

    private val socketListener = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            isConnecting.set(false)
            isSetupComplete.set(false)
            reconnectAttempt = 0
            val setupPayload = GeminiLiveConfig.buildSetupMessage(currentModel, currentVoice)
            webSocket.send(setupPayload)
            JarvisStateBus.log("LIVE", "WebSocket open; sent setup handshake")
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            handleServerJson(text)
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            // Gemini Live may send JSON payloads as binary UTF-8 frames.
            val decoded = bytes.string(StandardCharsets.UTF_8)
            handleServerJson(decoded)
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            JarvisStateBus.log("LIVE", "WebSocket closing code=$code reason=$reason")
            webSocket.close(code, reason)
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            isConnecting.set(false)
            isSetupComplete.set(false)
            if (this@GeminiLiveClient.webSocket !== webSocket) return
            this@GeminiLiveClient.webSocket = null

            if (manualDisconnect.get() || code == 1000) {
                if (!manualDisconnect.get()) {
                    listener.onDisconnected(reason.ifBlank { "Closed" })
                }
                return
            }

            if (code == 1008 || code == 4001 || code == 4003) {
                listener.onError(formatCloseError(code, reason), fatal = true)
                return
            }

            scheduleReconnect("Connection closed ($code)")
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            isConnecting.set(false)
            isSetupComplete.set(false)
            if (this@GeminiLiveClient.webSocket !== webSocket) return
            this@GeminiLiveClient.webSocket = null

            val statusCode = response?.code
            val safeError = t.message
                ?.replace(currentApiKey, "[REDACTED]")
                ?: "Network failure"

            JarvisStateBus.log("LIVE", "WebSocket failure code=${statusCode ?: -1}: $safeError")

            if (manualDisconnect.get()) return

            if (statusCode == 400 || statusCode == 401 || statusCode == 403 || statusCode == 404) {
                val message = when (statusCode) {
                    401, 403 -> "Invalid or unauthorized Gemini API key ($statusCode)."
                    404 -> "Live model not found ($currentModel)."
                    else -> "Gemini Live rejected connection ($statusCode)."
                }
                listener.onError(message, fatal = true)
                return
            }

            scheduleReconnect(safeError)
        }
    }

    private fun handleServerJson(raw: String) {
        val root = try {
            JsonParser.parseString(raw).asJsonObject
        } catch (e: Exception) {
            JarvisStateBus.log("LIVE", "Unparseable server frame (${raw.length} chars)")
            return
        }

        if (root.has("error")) {
            val errorMsg = root.getAsJsonObject("error")?.get("message")?.asString
                ?: "Server returned an error"
            JarvisStateBus.log("LIVE", "Server error: $errorMsg")
            listener.onError(errorMsg, fatal = true)
            return
        }

        if (root.has("setupComplete")) {
            isSetupComplete.set(true)
            JarvisStateBus.log("LIVE", "Setup complete")
            listener.onSetupComplete()
            val announcement = pendingVoiceAnnouncement
            pendingVoiceAnnouncement = null
            if (!announcement.isNullOrBlank()) {
                sendTextTurn(announcement)
            }
            return
        }

        if (root.has("serverContent")) {
            val content = root.getAsJsonObject("serverContent")
            if (content.get("interrupted")?.asBoolean == true) {
                JarvisStateBus.log("LIVE", "Model output interrupted (barge-in)")
                listener.onInterrupted()
            }
            content.getAsJsonObject("modelTurn")
                ?.getAsJsonArray("parts")
                ?.forEach { element ->
                    val part = element.asJsonObject
                    val inlineData = part.getAsJsonObject("inlineData")
                    if (inlineData != null) {
                        val mime = inlineData.get("mimeType")?.asString.orEmpty()
                        val data = inlineData.get("data")?.asString
                        if (!data.isNullOrEmpty() && mime.startsWith("audio/pcm")) {
                            try {
                                val pcmBytes = Base64.decode(data, Base64.DEFAULT)
                                listener.onAudioOutput(pcmBytes)
                            } catch (_: IllegalArgumentException) {
                                JarvisStateBus.log("LIVE", "Invalid base64 audio chunk dropped")
                            }
                        }
                    }
                }
            if (content.get("turnComplete")?.asBoolean == true) {
                listener.onTurnComplete()
            }
        }

        if (root.has("toolCall")) {
            val callsArray = root.getAsJsonObject("toolCall")?.getAsJsonArray("functionCalls")
            if (callsArray != null && callsArray.size() > 0) {
                val parsed = callsArray.mapNotNull { el ->
                    val obj = el.asJsonObject
                    val name = obj.get("name")?.asString ?: return@mapNotNull null
                    val id = obj.get("id")?.asString ?: name
                    val args = obj.getAsJsonObject("args") ?: JsonObject()
                    GeminiToolCall(id = id, name = name, args = args)
                }
                if (parsed.isNotEmpty()) {
                    JarvisStateBus.log("LIVE", "Tool calls received: ${parsed.joinToString { it.name }}")
                    listener.onToolCalls(parsed)
                }
            }
        }

        if (root.has("toolCallCancellation")) {
            JarvisStateBus.log("LIVE", "Tool call cancelled by server")
        }
    }

    private fun scheduleReconnect(reason: String) {
        if (manualDisconnect.get()) return
        if (reconnectAttempt >= MAX_RECONNECT_ATTEMPTS) {
            listener.onError("Disconnected: $reason", fatal = true)
            return
        }
        reconnectAttempt += 1
        val backoffMs = (1000L shl (reconnectAttempt - 1)).coerceAtMost(8000L)
        JarvisStateBus.log("LIVE", "Reconnecting in ${backoffMs}ms (attempt $reconnectAttempt/$MAX_RECONNECT_ATTEMPTS)")
        reconnectJob?.cancel()
        reconnectJob = scope.launch(Dispatchers.IO) {
            delay(backoffMs)
            if (!manualDisconnect.get()) {
                openSocket(isReconnect = true)
            }
        }
    }

    private fun formatCloseError(code: Int, reason: String): String {
        val cleanReason = reason.replace(currentApiKey, "[REDACTED]").ifBlank { "Rejected by server" }
        return "Live API rejected session ($code): $cleanReason"
    }

    fun release() {
        disconnect("Client released")
        okHttpClient.dispatcher.executorService.shutdown()
    }

    companion object {
        private const val MAX_RECONNECT_ATTEMPTS = 4
    }
}
