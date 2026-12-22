package com.jarvis.assistant.data

enum class JarvisVoice(val voiceName: String, val styleLabel: String) {
    AOEDE("Aoede", "Breezy"),
    CHARON("Charon", "Informative"),
    KORE("Kore", "Firm (Default)"),
    FENRIR("Fenrir", "Excitable"),
    PUCK("Puck", "Upbeat"),
    LEDA("Leda", "Youthful"),
    ORUS("Orus", "Composed"),
    ZEPHYR("Zephyr", "Bright");

    companion object {
        val DEFAULT = KORE

        fun fromName(name: String?): JarvisVoice {
            if (name.isNullOrBlank()) return DEFAULT
            return entries.firstOrNull { it.voiceName.equals(name.trim(), ignoreCase = true) }
                ?: DEFAULT
        }
    }
}

enum class AssistantState(val displayLabel: String) {
    IDLE("Tap orb to speak"),
    WAKE_LISTENING("Say \"Hey Jarvis\""),
    CONNECTING("Connecting"),
    LISTENING("Listening"),
    THINKING("Thinking"),
    SPEAKING("Speaking"),
    EXECUTING_TOOL("Executing action"),
    AWAITING_CONFIRMATION("Confirmation required"),
    RECONNECTING("Reconnecting"),
    ERROR("Connection error")
}

enum class MicOwner {
    NONE,
    VOSK_WAKE,
    GEMINI_LIVE
}

enum class WakeModelStatus {
    NOT_INSTALLED,
    DOWNLOADING,
    READY,
    ERROR
}

data class PendingConfirmation(
    val id: String,
    val toolName: String,
    val targetDescription: String,
    val detail: String
)

data class DebugLogEntry(
    val timestampMs: Long,
    val tag: String,
    val message: String
)

data class JarvisRuntimeSnapshot(
    val state: AssistantState = AssistantState.IDLE,
    val statusDetail: String = AssistantState.IDLE.displayLabel,
    val errorMessage: String? = null,
    val inputLevel: Float = 0f,
    val outputLevel: Float = 0f,
    val micOwner: MicOwner = MicOwner.NONE,
    val isSessionActive: Boolean = false,
    val isConnected: Boolean = false,
    val activeVoice: JarvisVoice = JarvisVoice.DEFAULT,
    val wakeWordEnabled: Boolean = false,
    val wakeModelStatus: WakeModelStatus = WakeModelStatus.NOT_INSTALLED,
    val wakeModelProgress: Float = 0f,
    val wakeModelMessage: String = "Model not installed",
    val isLightTheme: Boolean = false,
    val accessibilityEnabled: Boolean = false,
    val lastToolName: String? = null,
    val lastWakePhrase: String? = null,
    val pendingConfirmation: PendingConfirmation? = null,
    val debugLogs: List<DebugLogEntry> = emptyList()
)
