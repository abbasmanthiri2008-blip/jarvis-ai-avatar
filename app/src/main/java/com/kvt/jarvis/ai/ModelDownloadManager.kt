package com.kvt.jarvis.ai

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

data class ModelDownloadProgress(
    val modelId: String,
    val bytesDownloaded: Long,
    val totalBytes: Long,
    val speedMbps: Double,
    val isActive: Boolean,
    val error: String? = null
) {
    val fraction: Float
        get() = if (totalBytes > 0L) (bytesDownloaded.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f
}

/**
 * In-app GGUF Model Hub downloader storing models privately in `filesDir/models/`.
 * Supports HTTP Range resume, cancellation, live speed/progress, and disk cleanup.
 */
class ModelDownloadManager(context: Context) {

    private val modelsDir = File(context.applicationContext.filesDir, "models").apply { mkdirs() }
    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    @Volatile private var activeCall: Call? = null
    @Volatile private var cancelRequested = false

    fun getModelsDir(): File = modelsDir

    fun modelFile(spec: LocalModelSpec): File = File(modelsDir, spec.fileName)

    fun partialFile(spec: LocalModelSpec): File = File(modelsDir, "${spec.fileName}.part")

    fun isDownloaded(spec: LocalModelSpec): Boolean {
        val f = modelFile(spec)
        return f.exists() && f.length() > (spec.sizeBytes * 0.95).toLong() && GgufValidator.hasValidMagic(f)
    }

    fun downloadedFileIds(): Set<String> =
        ModelCatalog.ALL_FREE_MODELS.filter { isDownloaded(it) }.map { it.id }.toSet()

    fun listCustomGgufFiles(): List<File> {
        val knownNames = ModelCatalog.ALL_FREE_MODELS.map { it.fileName.lowercase() }.toSet()
        return modelsDir.listFiles()
            ?.filter { it.isFile && it.extension.equals("gguf", ignoreCase = true) && it.name.lowercase() !in knownNames }
            .orEmpty()
    }

    fun deleteModel(spec: LocalModelSpec): Boolean {
        partialFile(spec).delete()
        return modelFile(spec).delete()
    }

    fun cancelActiveDownload() {
        cancelRequested = true
        activeCall?.cancel()
    }

    suspend fun download(
        spec: LocalModelSpec,
        onProgress: (ModelDownloadProgress) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        cancelRequested = false
        val target = modelFile(spec)
        if (isDownloaded(spec)) {
            onProgress(ModelDownloadProgress(spec.id, target.length(), target.length(), 0.0, false))
            return@withContext Result.success(target)
        }

        val part = partialFile(spec)
        val existingBytes = if (part.exists()) part.length() else 0L

        // Pre-check available storage (+150 MB safety cushion)
        val freeBytes = modelsDir.usableSpace
        val needed = (spec.sizeBytes - existingBytes).coerceAtLeast(0L) + 150L * 1024L * 1024L
        if (freeBytes < needed) {
            return@withContext Result.failure(
                IllegalStateException(
                    "Not enough storage. Need ${"%.2f".format(needed / (1024.0 * 1024.0 * 1024.0))} GB free."
                )
            )
        }

        val reqBuilder = Request.Builder().url(spec.downloadUrl)
        if (existingBytes > 0L) {
            reqBuilder.header("Range", "bytes=$existingBytes-")
        }

        val call = http.newCall(reqBuilder.build())
        activeCall = call

        try {
            call.execute().use { resp ->
                if (!resp.isSuccessful && resp.code != 206) {
                    return@withContext Result.failure(
                        IllegalStateException("Download failed: HTTP ${resp.code}")
                    )
                }

                val isResume = resp.code == 206
                val body = resp.body ?: return@withContext Result.failure(
                    IllegalStateException("Empty response body")
                )
                val bodyLen = body.contentLength()
                val totalBytes = when {
                    isResume && bodyLen > 0L -> existingBytes + bodyLen
                    bodyLen > 0L -> bodyLen
                    else -> spec.sizeBytes
                }

                var downloaded = if (isResume) existingBytes else 0L
                val startNs = System.nanoTime()
                var lastReportNs = 0L
                val startBytes = downloaded

                FileOutputStream(part, isResume).use { out ->
                    val buf = ByteArray(64 * 1024)
                    val input = body.byteStream()
                    while (true) {
                        if (cancelRequested) {
                            throw InterruptedException("Download paused/cancelled")
                        }
                        val read = input.read(buf)
                        if (read == -1) break
                        out.write(buf, 0, read)
                        downloaded += read

                        val nowNs = System.nanoTime()
                        if (nowNs - lastReportNs >= 200_000_000L || downloaded >= totalBytes) {
                            lastReportNs = nowNs
                            val elapsedSec = ((nowNs - startNs) / 1_000_000_000.0).coerceAtLeast(0.05)
                            val mbps = ((downloaded - startBytes) / (1024.0 * 1024.0)) / elapsedSec
                            onProgress(
                                ModelDownloadProgress(
                                    modelId = spec.id,
                                    bytesDownloaded = downloaded,
                                    totalBytes = totalBytes,
                                    speedMbps = mbps,
                                    isActive = true
                                )
                            )
                        }
                    }
                    out.flush()
                }

                val check = GgufValidator.validate(part)
                if (check.isFailure) {
                    val errMsg = check.exceptionOrNull()?.message ?: "Downloaded file is not a valid GGUF model."
                    part.delete()
                    JarvisDebugLog.e("Download validation failed for ${spec.id}: $errMsg")
                    onProgress(ModelDownloadProgress(spec.id, 0L, spec.sizeBytes, 0.0, false, errMsg))
                    return@withContext Result.failure(IllegalStateException(errMsg))
                }

                if (target.exists()) target.delete()
                if (!part.renameTo(target)) {
                    part.copyTo(target, overwrite = true)
                    part.delete()
                }

                JarvisDebugLog.i("Download complete & verified GGUF: ${spec.fileName} (${target.length()} bytes)")
                onProgress(ModelDownloadProgress(spec.id, target.length(), target.length(), 0.0, false))
                Result.success(target)
            }
        } catch (e: Exception) {
            val msg = if (cancelRequested) "Download paused — tap Download to resume." else (e.message ?: "Download error")
            onProgress(
                ModelDownloadProgress(
                    modelId = spec.id,
                    bytesDownloaded = if (part.exists()) part.length() else 0L,
                    totalBytes = spec.sizeBytes,
                    speedMbps = 0.0,
                    isActive = false,
                    error = msg
                )
            )
            Result.failure(IllegalStateException(msg, e))
        } finally {
            activeCall = null
        }
    }
}
