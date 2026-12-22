package com.jarvis.assistant.wake

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import com.google.gson.JsonParser
import com.jarvis.assistant.audio.AudioConstants
import com.jarvis.assistant.data.JarvisStateBus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.vosk.Model
import org.vosk.Recognizer
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Offline wake-word detector powered by Vosk 0.3.75.
 * Uses strict grammar mode and ONLY triggers on finalized exact matches for:
 * "hey jarvis", "ok jarvis", "okay jarvis", and "jarvis".
 * Never triggers on partial hypotheses.
 */
class VoskWakeDetector(
    private val onWakeDetected: (String) -> Unit,
    private val onLevelChanged: (Float) -> Unit,
    private val onError: (String) -> Unit
) {
    private var model: Model? = null
    private var audioRecord: AudioRecord? = null
    private var listenJob: Job? = null
    private val running = AtomicBoolean(false)

    @SuppressLint("MissingPermission")
    fun start(scope: CoroutineScope, modelDir: File): Boolean {
        if (running.getAndSet(true)) return true

        val loadedModel = try {
            model ?: Model(modelDir.absolutePath).also { model = it }
        } catch (e: Exception) {
            running.set(false)
            onError("Failed to load Vosk model: ${e.message}")
            return false
        }

        val recognizer = try {
            Recognizer(loadedModel, AudioConstants.INPUT_SAMPLE_RATE.toFloat(), WAKE_GRAMMAR_JSON)
        } catch (e: Exception) {
            running.set(false)
            onError("Failed to initialize Vosk recognizer: ${e.message}")
            return false
        }

        val minBuf = AudioRecord.getMinBufferSize(
            AudioConstants.INPUT_SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) {
            recognizer.close()
            running.set(false)
            onError("Wake-word microphone buffer unavailable")
            return false
        }

        val record = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                AudioConstants.INPUT_SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minBuf * 2, 8192)
            )
        } catch (e: Exception) {
            recognizer.close()
            running.set(false)
            onError("Unable to open wake-word microphone: ${e.message}")
            return false
        }

        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            recognizer.close()
            running.set(false)
            onError("Wake-word microphone could not initialize")
            return false
        }

        audioRecord = record
        try {
            record.startRecording()
        } catch (e: Exception) {
            releaseRecord()
            recognizer.close()
            running.set(false)
            onError("Wake-word recording failed: ${e.message}")
            return false
        }

        listenJob = scope.launch(Dispatchers.IO) {
            val buffer = ByteArray(4096)
            try {
                JarvisStateBus.log("WAKE", "Vosk offline wake listener started")
                while (currentCoroutineContext().isActive && running.get()) {
                    val read = record.read(buffer, 0, buffer.size)
                    if (read > 0) {
                        val level = AudioConstants.computePcm16Rms(buffer, read)
                        onLevelChanged(level * 0.45f)

                        // Strictly ignore partialResult(); only accept finalized exact matches.
                        if (recognizer.acceptWaveForm(buffer, read)) {
                            val resultJson = recognizer.result
                            val matched = matchFinalizedWakePhrase(resultJson)
                            if (matched != null) {
                                JarvisStateBus.log("WAKE", "Finalized wake phrase matched: \"$matched\"")
                                running.set(false)
                                onWakeDetected(matched)
                                break
                            }
                        }
                    } else if (read == AudioRecord.ERROR_INVALID_OPERATION || read == AudioRecord.ERROR_BAD_VALUE) {
                        break
                    }
                }
            } catch (e: Exception) {
                if (running.get()) {
                    onError("Wake-word listener error: ${e.message}")
                }
            } finally {
                onLevelChanged(0f)
                releaseRecord()
                try {
                    recognizer.close()
                } catch (_: Exception) {
                }
                running.set(false)
                JarvisStateBus.log("WAKE", "Vosk offline wake listener stopped")
            }
        }
        return true
    }

    fun stop() {
        running.set(false)
        listenJob?.cancel()
        listenJob = null
        releaseRecord()
        onLevelChanged(0f)
    }

    fun release() {
        stop()
        try {
            model?.close()
        } catch (_: Exception) {
        }
        model = null
    }

    @Synchronized
    private fun releaseRecord() {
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

    companion object {
        const val WAKE_GRAMMAR_JSON = """["hey jarvis","ok jarvis","okay jarvis","jarvis","[unk]"]"""

        val ALLOWED_PHRASES = setOf(
            "hey jarvis",
            "ok jarvis",
            "okay jarvis",
            "jarvis"
        )

        /**
         * Parses a finalized Vosk JSON result and returns the wake phrase ONLY if it is an
         * exact match against ALLOWED_PHRASES.
         */
        fun matchFinalizedWakePhrase(finalResultJson: String?): String? {
            if (finalResultJson.isNullOrBlank()) return null
            val text = try {
                JsonParser.parseString(finalResultJson)
                    .asJsonObject
                    .get("text")
                    ?.asString
                    ?.trim()
                    ?.lowercase()
                    ?.replace(Regex("\\s+"), " ")
                    .orEmpty()
            } catch (_: Exception) {
                return null
            }
            return if (text in ALLOWED_PHRASES) text else null
        }
    }
}
