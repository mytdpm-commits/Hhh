package com.jarvis.assistant.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import com.jarvis.assistant.data.JarvisStateBus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Streams 16 kHz mono 16-bit PCM microphone audio for Gemini Live.
 * Includes hardware AEC/NS when available, RMS level reporting, and automatic silence detection.
 */
class PcmAudioRecorder(
    private val onAudioChunk: (ByteArray) -> Unit,
    private val onLevelChanged: (Float) -> Unit,
    private val onSilenceDetected: () -> Unit,
    private val onSpeechDetected: () -> Unit,
    private val onError: (String) -> Unit
) {
    private var audioRecord: AudioRecord? = null
    private var aec: AcousticEchoCanceler? = null
    private var ns: NoiseSuppressor? = null
    private var captureJob: Job? = null
    private val running = AtomicBoolean(false)

    @SuppressLint("MissingPermission")
    fun start(scope: CoroutineScope): Boolean {
        if (running.getAndSet(true)) return true

        val minBuf = AudioRecord.getMinBufferSize(
            AudioConstants.INPUT_SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) {
            running.set(false)
            onError("Microphone buffer initialization failed")
            return false
        }

        val bufferSize = maxOf(minBuf * 2, AudioConstants.INPUT_CHUNK_BYTES * 4)
        val record = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                AudioConstants.INPUT_SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferSize
            )
        } catch (e: Exception) {
            running.set(false)
            onError("Unable to open microphone: ${e.message}")
            return false
        }

        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            running.set(false)
            onError("Microphone could not initialize")
            return false
        }

        attachEffects(record.audioSessionId)
        audioRecord = record

        try {
            record.startRecording()
        } catch (e: Exception) {
            releaseResources()
            running.set(false)
            onError("Failed to start microphone recording: ${e.message}")
            return false
        }

        captureJob = scope.launch(Dispatchers.IO) {
            val chunk = ByteArray(AudioConstants.INPUT_CHUNK_BYTES)
            var speechActive = false
            var lastSpeechAt = System.currentTimeMillis()
            var silenceNotified = false

            try {
                while (currentCoroutineContext().isActive && running.get()) {
                    val read = record.read(chunk, 0, chunk.size)
                    if (read > 0) {
                        val copy = if (read == chunk.size) chunk.clone() else chunk.copyOf(read)
                        val level = AudioConstants.computePcm16Rms(copy, read)
                        onLevelChanged(level)
                        onAudioChunk(copy)

                        val now = System.currentTimeMillis()
                        if (level >= AudioConstants.SPEECH_RMS_THRESHOLD) {
                            lastSpeechAt = now
                            if (!speechActive) {
                                speechActive = true
                                silenceNotified = false
                                onSpeechDetected()
                            }
                        } else if (speechActive && !silenceNotified && (now - lastSpeechAt) >= AudioConstants.SILENCE_TIMEOUT_MS) {
                            silenceNotified = true
                            speechActive = false
                            onSilenceDetected()
                        }
                    } else if (read == AudioRecord.ERROR_INVALID_OPERATION || read == AudioRecord.ERROR_BAD_VALUE) {
                        JarvisStateBus.log("AUDIO_IN", "AudioRecord read error code=$read")
                        break
                    }
                }
            } catch (e: Exception) {
                if (running.get()) {
                    onError("Microphone stream interrupted: ${e.message}")
                }
            } finally {
                onLevelChanged(0f)
                releaseResources()
                running.set(false)
            }
        }

        JarvisStateBus.log("AUDIO_IN", "Started 16 kHz mono PCM capture")
        return true
    }

    fun stop() {
        running.set(false)
        captureJob?.cancel()
        captureJob = null
        releaseResources()
        onLevelChanged(0f)
    }

    private fun attachEffects(sessionId: Int) {
        try {
            if (AcousticEchoCanceler.isAvailable()) {
                aec = AcousticEchoCanceler.create(sessionId)?.apply { enabled = true }
            }
        } catch (_: Exception) {
        }
        try {
            if (NoiseSuppressor.isAvailable()) {
                ns = NoiseSuppressor.create(sessionId)?.apply { enabled = true }
            }
        } catch (_: Exception) {
        }
    }

    @Synchronized
    private fun releaseResources() {
        try {
            aec?.release()
        } catch (_: Exception) {
        }
        aec = null
        try {
            ns?.release()
        } catch (_: Exception) {
        }
        ns = null
        val rec = audioRecord
        audioRecord = null
        if (rec != null) {
            try {
                if (rec.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    rec.stop()
                }
            } catch (_: Exception) {
            }
            try {
                rec.release()
            } catch (_: Exception) {
            }
        }
    }
}
