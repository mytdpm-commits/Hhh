package com.jarvis.assistant.wake

import android.content.Context
import com.jarvis.assistant.data.JarvisStateBus
import com.jarvis.assistant.data.WakeModelStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream

/**
 * Manages the offline Vosk English small model in app-private storage.
 * Never fakes wake-word detection: if the model is not yet installed, reports
 * WakeModelStatus.NOT_INSTALLED honestly and supports verified HTTPS download
 * with Zip-Slip path-traversal protection.
 */
class VoskModelManager(private val context: Context) {

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    fun getModelDir(): File = File(context.filesDir, MODEL_DIR_NAME)

    fun isModelReady(): Boolean {
        val dir = getModelDir()
        return dir.isDirectory &&
            File(dir, "am").isDirectory &&
            File(dir, "conf").isDirectory &&
            File(dir, "graph").isDirectory
    }

    fun syncStatus() {
        if (isModelReady()) {
            JarvisStateBus.update {
                it.copy(
                    wakeModelStatus = WakeModelStatus.READY,
                    wakeModelProgress = 1f,
                    wakeModelMessage = "Offline model ready"
                )
            }
        } else {
            JarvisStateBus.update {
                it.copy(
                    wakeModelStatus = WakeModelStatus.NOT_INSTALLED,
                    wakeModelProgress = 0f,
                    wakeModelMessage = "Offline model required (~40 MB)"
                )
            }
        }
    }

    /**
     * If a developer bundled the model under assets/model-en-us, copies it once to filesDir.
     */
    suspend fun unpackBundledIfPresent(): Boolean = withContext(Dispatchers.IO) {
        if (isModelReady()) return@withContext true
        val entries = try {
            context.assets.list("model-en-us")
        } catch (_: Exception) {
            null
        }
        if (entries.isNullOrEmpty()) return@withContext false

        return@withContext try {
            copyAssetDir("model-en-us", getModelDir())
            val ready = isModelReady()
            syncStatus()
            ready
        } catch (e: Exception) {
            JarvisStateBus.log("WAKE", "Failed to unpack bundled model: ${e.message}")
            false
        }
    }

    suspend fun downloadModel(): Boolean = withContext(Dispatchers.IO) {
        if (isModelReady()) {
            syncStatus()
            return@withContext true
        }

        JarvisStateBus.update {
            it.copy(
                wakeModelStatus = WakeModelStatus.DOWNLOADING,
                wakeModelProgress = 0f,
                wakeModelMessage = "Downloading offline wake model..."
            )
        }

        val zipFile = File(context.cacheDir, "$MODEL_DIR_NAME.zip")
        val targetRoot = context.filesDir
        val targetRootCanonical = targetRoot.canonicalPath + File.separator

        try {
            val request = Request.Builder().url(MODEL_URL).build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IllegalStateException("Download failed (HTTP ${response.code})")
                }
                val body = response.body ?: throw IllegalStateException("Empty download body")
                val totalBytes = body.contentLength().coerceAtLeast(1L)
                var downloaded = 0L

                body.byteStream().use { input ->
                    FileOutputStream(zipFile).use { output ->
                        val buffer = ByteArray(16 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                            downloaded += read
                            val pct = (downloaded.toFloat() / totalBytes.toFloat()).coerceIn(0f, 0.9f)
                            JarvisStateBus.update {
                                it.copy(
                                    wakeModelProgress = pct,
                                    wakeModelMessage = "Downloading (${(pct * 100).toInt()}%)"
                                )
                            }
                        }
                    }
                }
            }

            JarvisStateBus.update {
                it.copy(
                    wakeModelProgress = 0.92f,
                    wakeModelMessage = "Extracting model..."
                )
            }

            // Safely extract zip entries while guarding against path traversal (Zip Slip).
            ZipInputStream(zipFile.inputStream().buffered()).use { zis ->
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    val entry = zis.nextEntry ?: break
                    val outFile = File(targetRoot, entry.name)
                    val outCanonical = outFile.canonicalPath
                    if (!outCanonical.startsWith(targetRootCanonical)) {
                        throw SecurityException("Blocked unsafe archive entry: ${entry.name}")
                    }
                    if (entry.isDirectory) {
                        outFile.mkdirs()
                    } else {
                        outFile.parentFile?.mkdirs()
                        FileOutputStream(outFile).use { out ->
                            while (true) {
                                val read = zis.read(buffer)
                                if (read <= 0) break
                                out.write(buffer, 0, read)
                            }
                        }
                    }
                    zis.closeEntry()
                }
            }

            if (!isModelReady()) {
                throw IllegalStateException("Extracted model files incomplete")
            }

            JarvisStateBus.log("WAKE", "Offline Vosk model ready")
            syncStatus()
            true
        } catch (e: Exception) {
            JarvisStateBus.log("WAKE", "Model download error: ${e.message}")
            JarvisStateBus.update {
                it.copy(
                    wakeModelStatus = WakeModelStatus.ERROR,
                    wakeModelProgress = 0f,
                    wakeModelMessage = e.message ?: "Model download failed"
                )
            }
            false
        } finally {
            if (zipFile.exists()) zipFile.delete()
        }
    }

    private fun copyAssetDir(assetPath: String, destDir: File) {
        val children = context.assets.list(assetPath).orEmpty()
        if (children.isEmpty()) {
            destDir.parentFile?.mkdirs()
            context.assets.open(assetPath).use { input ->
                FileOutputStream(destDir).use { output ->
                    input.copyTo(output)
                }
            }
        } else {
            destDir.mkdirs()
            for (child in children) {
                copyAssetDir("$assetPath/$child", File(destDir, child))
            }
        }
    }

    companion object {
        const val MODEL_DIR_NAME = "vosk-model-small-en-us-0.15"
        const val MODEL_URL = "https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip"
    }
}
