package com.jarvis.assistant.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Process-wide immutable state bridge shared cleanly between JarvisService,
 * JarvisAccessibilityService, ToolExecutor, and Compose UI.
 */
object JarvisStateBus {

    private const val MAX_DEBUG_LOGS = 80

    private val _snapshot = MutableStateFlow(JarvisRuntimeSnapshot())
    val snapshot: StateFlow<JarvisRuntimeSnapshot> = _snapshot.asStateFlow()

    fun update(transform: (JarvisRuntimeSnapshot) -> JarvisRuntimeSnapshot) {
        _snapshot.update(transform)
    }

    fun log(tag: String, message: String) {
        // Guard against accidental API key leaks in debug logs.
        val sanitized = sanitize(message)
        val entry = DebugLogEntry(
            timestampMs = System.currentTimeMillis(),
            tag = tag,
            message = sanitized
        )
        _snapshot.update { current ->
            val updated = (current.debugLogs + entry).takeLast(MAX_DEBUG_LOGS)
            current.copy(debugLogs = updated)
        }
    }

    fun clearLogs() {
        _snapshot.update { it.copy(debugLogs = emptyList()) }
    }

    private fun sanitize(input: String): String {
        return input
            .replace(Regex("key=[A-Za-z0-9_\\-]+"), "key=[REDACTED]")
            .replace(Regex("AIza[A-Za-z0-9_\\-]{20,}"), "[REDACTED_KEY]")
    }
}
