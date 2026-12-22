package com.jarvis.assistant.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import com.jarvis.assistant.data.JarvisStateBus
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * Streams 24 kHz mono 16-bit PCM audio output from Gemini Live with low-latency barge-in interruption.
 */
class PcmAudioPlayer(
    private val onLevelChanged: (Float) -> Unit,
    private val onPlaybackStateChanged: (Boolean) -> Unit
) {
    private val queue = LinkedBlockingQueue<ByteArray>(256)
    private val running = AtomicBoolean(false)
    private val isSpeaking = AtomicBoolean(false)
    private var workerThread: Thread? = null
    @Volatile
    private var audioTrack: AudioTrack? = null

    fun start() {
        if (running.getAndSet(true)) return
        workerThread = thread(name = "jarvis-pcm-player", isDaemon = true) {
            val minBuf = AudioTrack.getMinBufferSize(
                AudioConstants.OUTPUT_SAMPLE_RATE,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            if (minBuf <= 0) {
                JarvisStateBus.log("AUDIO_OUT", "AudioTrack min buffer invalid: $minBuf")
                running.set(false)
                return@thread
            }

            val track = try {
                AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANT)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setSampleRate(AudioConstants.OUTPUT_SAMPLE_RATE)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .build()
                    )
                    .setBufferSizeInBytes(maxOf(minBuf * 2, 16384))
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
            } catch (e: Exception) {
                JarvisStateBus.log("AUDIO_OUT", "Failed to create AudioTrack: ${e.message}")
                running.set(false)
                return@thread
            }

            audioTrack = track
            track.play()
            JarvisStateBus.log("AUDIO_OUT", "Started 24 kHz mono PCM player")

            try {
                while (running.get()) {
                    val chunk = queue.poll(120, TimeUnit.MILLISECONDS)
                    if (chunk != null) {
                        if (!isSpeaking.getAndSet(true)) {
                            onPlaybackStateChanged(true)
                        }
                        val level = AudioConstants.computePcm16Rms(chunk, chunk.size)
                        onLevelChanged(level)
                        track.write(chunk, 0, chunk.size, AudioTrack.WRITE_BLOCKING)
                    } else if (isSpeaking.get() && queue.isEmpty()) {
                        isSpeaking.set(false)
                        onLevelChanged(0f)
                        onPlaybackStateChanged(false)
                    }
                }
            } catch (_: InterruptedException) {
                // Exiting normally.
            } finally {
                onLevelChanged(0f)
                if (isSpeaking.getAndSet(false)) {
                    onPlaybackStateChanged(false)
                }
                try {
                    track.stop()
                } catch (_: Exception) {
                }
                try {
                    track.release()
                } catch (_: Exception) {
                }
                audioTrack = null
            }
        }
    }

    fun enqueuePcm24k(pcmBytes: ByteArray) {
        if (!running.get() || pcmBytes.isEmpty()) return
        if (!queue.offer(pcmBytes)) {
            // Drop oldest if buffer severely backlogged.
            queue.poll()
            queue.offer(pcmBytes)
        }
    }

    /**
     * Immediately drops queued audio and flushes the hardware AudioTrack buffer for barge-in.
     */
    fun interrupt() {
        queue.clear()
        val track = audioTrack
        if (track != null) {
            try {
                track.pause()
                track.flush()
                track.play()
            } catch (_: Exception) {
            }
        }
        onLevelChanged(0f)
        if (isSpeaking.getAndSet(false)) {
            onPlaybackStateChanged(false)
        }
    }

    fun stop() {
        running.set(false)
        queue.clear()
        workerThread?.interrupt()
        workerThread = null
        onLevelChanged(0f)
        if (isSpeaking.getAndSet(false)) {
            onPlaybackStateChanged(false)
        }
    }
}
