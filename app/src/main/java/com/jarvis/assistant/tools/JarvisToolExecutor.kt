package com.jarvis.assistant.tools

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.SystemClock
import android.provider.AlarmClock
import android.provider.ContactsContract
import android.view.KeyEvent
import androidx.core.content.ContextCompat
import com.google.gson.JsonObject
import com.jarvis.assistant.data.JarvisStateBus
import com.jarvis.assistant.data.JarvisVoice
import com.jarvis.assistant.service.JarvisAccessibilityService
import kotlinx.coroutines.delay

/**
 * Callback allowing the executor to request explicit user confirmation on sensitive actions
 * (such as calls or pay/send/delete taps) and switch Gemini Live voices mid-conversation.
 */
interface ToolHostCallbacks {
    suspend fun requestConfirmation(
        toolName: String,
        targetDescription: String,
        detail: String
    ): Boolean

    fun onVoiceSwitchRequested(voice: JarvisVoice)
    fun onTaskCompleted(summary: String)
}

/**
 * Executes all 16 Jarvis tools against real Android SDKs and JarvisAccessibilityService,
 * enforcing SafetyGuard rules and explicit confirmation gates.
 */
class JarvisToolExecutor(
    private val context: Context,
    private val callbacks: ToolHostCallbacks
) {
    private var torchEnabled = false

    suspend fun execute(name: String, args: JsonObject): JsonObject {
        JarvisStateBus.log("TOOL", "Executing $name")
        return try {
            when (name) {
                "inspect_screen" -> inspectScreen()
                "tap" -> tap(args)
                "type_text" -> typeText(args)
                "scroll" -> scroll(args)
                "press_key" -> pressKey(args)
                "wait" -> waitDuration(args)
                "open_app" -> openApp(args)
                "open_url" -> openUrl(args)
                "media_control" -> mediaControl(args)
                "set_volume" -> setVolume(args)
                "flashlight" -> toggleFlashlight(args)
                "set_alarm" -> setAlarm(args)
                "set_timer" -> setTimer(args)
                "call_contact" -> callContact(args)
                "set_voice" -> setVoice(args)
                "task_complete" -> taskComplete(args)
                else -> errorResult("Unknown tool: $name")
            }
        } catch (e: Exception) {
            JarvisStateBus.log("TOOL", "Error in $name: ${e.message}")
            errorResult("Tool $name failed: ${e.message ?: "unexpected error"}")
        }
    }

    private fun requireAccessibility(): Pair<JarvisAccessibilityService?, JsonObject?> {
        val service = JarvisAccessibilityService.instance
            ?: return null to errorResult(
                "Phone control accessibility service is disabled. Enable Jarvis Phone Control in Settings."
            )
        val pkg = service.activePackageName()
        if (SafetyGuard.isPackageBlocked(pkg)) {
            return null to errorResult(
                "Blocked by safety policy: Jarvis never inspects or automates sensitive app ($pkg)."
            )
        }
        return service to null
    }

    private fun inspectScreen(): JsonObject {
        val (service, error) = requireAccessibility()
        if (error != null || service == null) return error!!
        return service.inspectCurrentScreen()
    }

    private suspend fun tap(args: JsonObject): JsonObject {
        val (service, error) = requireAccessibility()
        if (error != null || service == null) return error!!

        val text = args.stringOrNull("text")
        val x = args.floatOrNull("x")
        val y = args.floatOrNull("y")

        val resolvedLabel = text ?: if (x != null && y != null) {
            service.findLabelNear(x, y)
        } else {
            null
        }

        if (SafetyGuard.isSensitiveTapTarget(resolvedLabel)) {
            val approved = callbacks.requestConfirmation(
                toolName = "tap",
                targetDescription = resolvedLabel ?: "Sensitive control",
                detail = "Jarvis wants to tap \"$resolvedLabel\" in ${service.activePackageName() ?: "current app"}."
            )
            if (!approved) {
                return errorResult("User declined confirmation to tap \"$resolvedLabel\".")
            }
        }

        return when {
            !text.isNullOrBlank() -> service.tapByText(text)
            x != null && y != null -> service.tapAtCoordinates(x, y)
            else -> errorResult("Provide either text or both x and y coordinates.")
        }
    }

    private fun typeText(args: JsonObject): JsonObject {
        val (service, error) = requireAccessibility()
        if (error != null || service == null) return error!!
        val text = args.stringOrNull("text") ?: return errorResult("Missing text parameter.")
        val targetLabel = args.stringOrNull("target_label")
        return service.typeIntoNode(text, targetLabel)
    }

    private fun scroll(args: JsonObject): JsonObject {
        val (service, error) = requireAccessibility()
        if (error != null || service == null) return error!!
        val direction = args.stringOrNull("direction")?.lowercase() ?: "down"
        return service.scroll(direction)
    }

    private fun pressKey(args: JsonObject): JsonObject {
        val (service, error) = requireAccessibility()
        if (error != null || service == null) return error!!
        val key = args.stringOrNull("key")?.lowercase() ?: return errorResult("Missing key parameter.")
        return service.pressSystemKey(key)
    }

    private suspend fun waitDuration(args: JsonObject): JsonObject {
        val ms = (args.longOrNull("milliseconds") ?: 1000L).coerceIn(100L, 10000L)
        delay(ms)
        return okResult("Waited ${ms}ms")
    }

    private fun openApp(args: JsonObject): JsonObject {
        val query = args.stringOrNull("app")?.trim()
            ?: return errorResult("Missing app parameter.")

        if (SafetyGuard.isPackageBlocked(query) || SafetyGuard.isAppLabelBlocked(query)) {
            return errorResult("Blocked by safety policy: Jarvis cannot open or automate $query.")
        }

        val pm = context.packageManager

        // Direct package match first.
        pm.getLaunchIntentForPackage(query)?.let { intent ->
            if (SafetyGuard.isPackageBlocked(query)) {
                return errorResult("Blocked by safety policy: $query")
            }
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            return okResult("Opened $query")
        }

        // Resolve launcher apps by display label.
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val activities = pm.queryIntentActivities(launcherIntent, 0)
        val match = activities.firstOrNull { info ->
            val label = info.loadLabel(pm).toString()
            label.equals(query, ignoreCase = true)
        } ?: activities.firstOrNull { info ->
            val label = info.loadLabel(pm).toString()
            label.contains(query, ignoreCase = true)
        }

        if (match == null) {
            return errorResult("Could not find an installed app matching \"$query\".")
        }

        val targetPkg = match.activityInfo.packageName
        val targetLabel = match.loadLabel(pm).toString()
        if (SafetyGuard.isPackageBlocked(targetPkg) || SafetyGuard.isAppLabelBlocked(targetLabel)) {
            return errorResult("Blocked by safety policy: Jarvis cannot open or automate $targetLabel.")
        }

        val launch = pm.getLaunchIntentForPackage(targetPkg)
            ?: return errorResult("No launch activity for $targetLabel.")
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(launch)
        return okResult("Opened $targetLabel")
    }

    private fun openUrl(args: JsonObject): JsonObject {
        val rawUrl = args.stringOrNull("url") ?: return errorResult("Missing url parameter.")
        val safeUrl = SafetyGuard.validateSafeWebUrl(rawUrl)
            ?: return errorResult("Blocked URL: only http and https links are allowed.")

        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(safeUrl)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            okResult("Opened URL $safeUrl")
        } catch (e: Exception) {
            errorResult("No browser available to open URL: ${e.message}")
        }
    }

    private fun mediaControl(args: JsonObject): JsonObject {
        val action = args.stringOrNull("action")?.lowercase()
            ?: return errorResult("Missing action parameter.")
        val keyCode = when (action) {
            "play" -> KeyEvent.KEYCODE_MEDIA_PLAY
            "pause" -> KeyEvent.KEYCODE_MEDIA_PAUSE
            "toggle" -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
            "next" -> KeyEvent.KEYCODE_MEDIA_NEXT
            "previous" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
            "stop" -> KeyEvent.KEYCODE_MEDIA_STOP
            else -> return errorResult("Unsupported media action: $action")
        }
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val eventTime = SystemClock.uptimeMillis()
        audioManager.dispatchMediaKeyEvent(KeyEvent(eventTime, eventTime, KeyEvent.ACTION_DOWN, keyCode, 0))
        audioManager.dispatchMediaKeyEvent(KeyEvent(eventTime, eventTime, KeyEvent.ACTION_UP, keyCode, 0))
        return okResult("Media command sent: $action")
    }

    private fun setVolume(args: JsonObject): JsonObject {
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val streamName = args.stringOrNull("stream")?.lowercase() ?: "media"
        val streamType = when (streamName) {
            "media" -> AudioManager.STREAM_MUSIC
            "ring" -> AudioManager.STREAM_RING
            "alarm" -> AudioManager.STREAM_ALARM
            "notification" -> AudioManager.STREAM_NOTIFICATION
            "call" -> AudioManager.STREAM_VOICE_CALL
            else -> return errorResult("Unsupported stream: $streamName")
        }

        val maxVol = audioManager.getStreamMaxVolume(streamType)
        val levelPct = args.intOrNull("level_percent")
        val delta = args.intOrNull("delta_steps")

        return try {
            if (levelPct != null) {
                val clampedPct = levelPct.coerceIn(0, 100)
                val targetIndex = ((clampedPct / 100f) * maxVol).toInt().coerceIn(0, maxVol)
                audioManager.setStreamVolume(streamType, targetIndex, 0)
                okResult("Set $streamName volume to $clampedPct%")
            } else if (delta != null) {
                val current = audioManager.getStreamVolume(streamType)
                val targetIndex = (current + delta).coerceIn(0, maxVol)
                audioManager.setStreamVolume(streamType, targetIndex, 0)
                val pct = if (maxVol > 0) (targetIndex * 100) / maxVol else 0
                okResult("Adjusted $streamName volume to $pct%")
            } else {
                errorResult("Specify level_percent or delta_steps.")
            }
        } catch (e: SecurityException) {
            errorResult("Cannot change $streamName volume while Do Not Disturb restricts it.")
        }
    }

    private fun toggleFlashlight(args: JsonObject): JsonObject {
        val state = args.stringOrNull("state")?.lowercase() ?: "toggle"
        val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val cameraId = cameraManager.cameraIdList.firstOrNull { id ->
            val chars = cameraManager.getCameraCharacteristics(id)
            val hasFlash = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            val lensFacing = chars.get(CameraCharacteristics.LENS_FACING)
            hasFlash && lensFacing == CameraCharacteristics.LENS_FACING_BACK
        } ?: return errorResult("No rear flashlight found on this device.")

        val desired = when (state) {
            "on" -> true
            "off" -> false
            "toggle" -> !torchEnabled
            else -> return errorResult("Invalid flashlight state: $state")
        }
        return try {
            cameraManager.setTorchMode(cameraId, desired)
            torchEnabled = desired
            okResult(if (desired) "Flashlight turned on" else "Flashlight turned off")
        } catch (e: Exception) {
            errorResult("Flashlight unavailable: ${e.message}")
        }
    }

    private fun setAlarm(args: JsonObject): JsonObject {
        val hour = args.intOrNull("hour") ?: return errorResult("Missing hour parameter.")
        val minute = args.intOrNull("minute") ?: return errorResult("Missing minute parameter.")
        val message = args.stringOrNull("message") ?: "Jarvis Alarm"

        val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, hour.coerceIn(0, 23))
            putExtra(AlarmClock.EXTRA_MINUTES, minute.coerceIn(0, 59))
            putExtra(AlarmClock.EXTRA_MESSAGE, message)
            putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            okResult(String.format("Alarm set for %02d:%02d (%s)", hour.coerceIn(0, 23), minute.coerceIn(0, 59), message))
        } catch (e: Exception) {
            errorResult("Unable to set alarm: ${e.message}")
        }
    }

    private fun setTimer(args: JsonObject): JsonObject {
        val seconds = args.intOrNull("seconds") ?: return errorResult("Missing seconds parameter.")
        val clamped = seconds.coerceIn(1, 86400)
        val message = args.stringOrNull("message") ?: "Jarvis Timer"

        val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
            putExtra(AlarmClock.EXTRA_LENGTH, clamped)
            putExtra(AlarmClock.EXTRA_MESSAGE, message)
            putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            okResult("Timer started for $clamped seconds ($message)")
        } catch (e: Exception) {
            errorResult("Unable to start timer: ${e.message}")
        }
    }

    private suspend fun callContact(args: JsonObject): JsonObject {
        val query = args.stringOrNull("contact")?.trim()
            ?: return errorResult("Missing contact parameter.")

        val phoneNumber = if (query.matches(Regex("[+0-9\\s\\-().]{3,}"))) {
            query
        } else {
            lookupContactPhone(query)
                ?: return errorResult(
                    "Could not find phone number for \"$query\". Grant Contacts permission or provide the phone number."
                )
        }

        val approved = callbacks.requestConfirmation(
            toolName = "call_contact",
            targetDescription = "Call $query",
            detail = "Open the phone dialer for $phoneNumber?"
        )
        if (!approved) {
            return errorResult("User cancelled the call to $query.")
        }

        val dialIntent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:${Uri.encode(phoneNumber)}")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(dialIntent)
            okResult("Opened dialer for $query ($phoneNumber)")
        } catch (e: Exception) {
            errorResult("Unable to open dialer: ${e.message}")
        }
    }

    private fun lookupContactPhone(nameQuery: String): String? {
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_CONTACTS
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) return null

        val uri = ContactsContract.CommonDataKinds.Phone.CONTENT_URI
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER
        )
        val selection = "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?"
        val selectionArgs = arrayOf("%$nameQuery%")

        context.contentResolver.query(uri, projection, selection, selectionArgs, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val numberIndex = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                if (numberIndex >= 0) {
                    return cursor.getString(numberIndex)
                }
            }
        }
        return null
    }

    private fun setVoice(args: JsonObject): JsonObject {
        val voiceName = args.stringOrNull("voice")
            ?: return errorResult("Missing voice parameter.")
        val target = JarvisVoice.entries.firstOrNull {
            it.voiceName.equals(voiceName.trim(), ignoreCase = true)
        } ?: return errorResult("Unsupported voice: $voiceName")

        callbacks.onVoiceSwitchRequested(target)
        return okResult("Switching voice to ${target.voiceName}")
    }

    private fun taskComplete(args: JsonObject): JsonObject {
        val summary = args.stringOrNull("summary") ?: "Done."
        callbacks.onTaskCompleted(summary)
        return okResult(summary)
    }

    private fun okResult(message: String): JsonObject = JsonObject().apply {
        addProperty("status", "ok")
        addProperty("message", message)
    }

    private fun errorResult(message: String): JsonObject = JsonObject().apply {
        addProperty("status", "error")
        addProperty("message", message)
    }

    private fun JsonObject.stringOrNull(key: String): String? {
        val el = get(key) ?: return null
        return if (el.isJsonNull) null else el.asString
    }

    private fun JsonObject.intOrNull(key: String): Int? {
        val el = get(key) ?: return null
        return if (el.isJsonNull) null else try { el.asInt } catch (_: Exception) { null }
    }

    private fun JsonObject.longOrNull(key: String): Long? {
        val el = get(key) ?: return null
        return if (el.isJsonNull) null else try { el.asLong } catch (_: Exception) { null }
    }

    private fun JsonObject.floatOrNull(key: String): Float? {
        val el = get(key) ?: return null
        return if (el.isJsonNull) null else try { el.asFloat } catch (_: Exception) { null }
    }
}
