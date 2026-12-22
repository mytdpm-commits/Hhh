package com.jarvis.assistant.audio

import kotlin.math.sqrt

object AudioConstants {
    const val INPUT_SAMPLE_RATE = 16000
    const val OUTPUT_SAMPLE_RATE = 24000
    const val INPUT_CHUNK_SAMPLES = 640 // 40 ms @ 16 kHz
    const val INPUT_CHUNK_BYTES = INPUT_CHUNK_SAMPLES * 2 // 16-bit PCM mono
    const val SPEECH_RMS_THRESHOLD = 0.035f
    const val SILENCE_TIMEOUT_MS = 1800L
    const val INPUT_MIME_TYPE = "audio/pcm;rate=16000"

    /**
     * Computes normalized RMS energy [0f, 1f] from little-endian 16-bit signed PCM bytes.
     */
    fun computePcm16Rms(bytes: ByteArray, length: Int = bytes.size): Float {
        val sampleCount = length / 2
        if (sampleCount <= 0) return 0f
        var sumSquares = 0.0
        var i = 0
        while (i + 1 < length) {
            val lo = bytes[i].toInt() and 0xFF
            val hi = bytes[i + 1].toInt()
            val sample = ((hi shl 8) or lo).toShort() / 32768.0
            sumSquares += sample * sample
            i += 2
        }
        val rms = sqrt(sumSquares / sampleCount).toFloat()
        // Boost perceptually so conversational speech maps visibly to 0.15..0.95
        return (rms * 3.8f).coerceIn(0f, 1f)
    }
}
