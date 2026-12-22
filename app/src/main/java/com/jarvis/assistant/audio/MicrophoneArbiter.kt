package com.jarvis.assistant.audio

import com.jarvis.assistant.data.JarvisStateBus
import com.jarvis.assistant.data.MicOwner
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Guarantees strictly one microphone owner at a time across Vosk wake-word listening
 * and Gemini Live streaming audio capture.
 */
object MicrophoneArbiter {

    private val mutex = Mutex()
    @Volatile
    private var currentOwner: MicOwner = MicOwner.NONE

    suspend fun acquire(
        requester: MicOwner,
        onEvictCurrent: suspend (MicOwner) -> Unit = {}
    ): Boolean = mutex.withLock {
        if (requester == MicOwner.NONE) return false
        if (currentOwner == requester) return true

        val previous = currentOwner
        if (previous != MicOwner.NONE) {
            JarvisStateBus.log("MIC", "Switching owner from $previous to $requester")
            try {
                onEvictCurrent(previous)
            } catch (e: Exception) {
                JarvisStateBus.log("MIC", "Eviction error for $previous: ${e.message}")
            }
        }
        currentOwner = requester
        JarvisStateBus.update { it.copy(micOwner = requester) }
        JarvisStateBus.log("MIC", "Acquired by $requester")
        return true
    }

    suspend fun release(owner: MicOwner) = mutex.withLock {
        if (currentOwner == owner) {
            currentOwner = MicOwner.NONE
            JarvisStateBus.update { it.copy(micOwner = MicOwner.NONE, inputLevel = 0f) }
            JarvisStateBus.log("MIC", "Released by $owner")
        }
    }

    fun getCurrentOwner(): MicOwner = currentOwner
}
