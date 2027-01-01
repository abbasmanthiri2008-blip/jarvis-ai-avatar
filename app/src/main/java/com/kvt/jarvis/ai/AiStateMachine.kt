package com.kvt.jarvis.ai

import android.util.Log
import java.io.File
import java.io.FileInputStream

/**
 * Explicit AI request lifecycle state machine so the UI can never be stuck
 * on an ambiguous or endless "Thinking..." indicator.
 */
enum class AiState(val label: String) {
    IDLE("IDLE"),
    LOADING_MODEL("LOADING MODEL…"),
    READY("READY"),
    THINKING("THINKING…"),
    GENERATING("GENERATING…"),
    SPEAKING("SPEAKING…"),
    ERROR("ERROR")
}

/**
 * Guaranteed terminal outcome for every AI request.
 */
enum class RequestOutcome {
    SUCCESS,
    ERROR,
    CANCELLED,
    TIMEOUT
}

/**
 * Structured Android Logcat logger under tag JARVIS_AI_DEBUG.
 *
 * Security rule: NEVER pass API keys, tokens, passwords, or private conversation
 * text into any log method.
 */
object JarvisDebugLog {
    const val TAG = "JARVIS_AI_DEBUG"

    fun d(msg: String) {
        try {
            Log.d(TAG, msg)
        } catch (_: Throwable) {
            // Safe no-op during local JVM unit tests where android.util.Log is stubbed.
        }
    }

    fun i(msg: String) {
        try {
            Log.i(TAG, msg)
        } catch (_: Throwable) {
        }
    }

    fun w(msg: String) {
        try {
            Log.w(TAG, msg)
        } catch (_: Throwable) {
        }
    }

    fun e(msg: String, tr: Throwable? = null) {
        try {
            if (tr != null) Log.e(TAG, msg, tr) else Log.e(TAG, msg)
        } catch (_: Throwable) {
        }
    }
}

/**
 * Validates GGUF model files before passing them to native llama.cpp.
 * Checks existence, readability, non-zero minimum size, and the 4-byte "GGUF" magic header.
 */
object GgufValidator {
    private val GGUF_MAGIC = byteArrayOf('G'.code.toByte(), 'G'.code.toByte(), 'U'.code.toByte(), 'F'.code.toByte())
    private const val MIN_HEADER_BYTES = 24L

    fun validate(file: File): Result<Unit> {
        if (!file.exists()) {
            return Result.failure(
                IllegalStateException("AI model not installed. Please download or import a GGUF model.")
            )
        }
        if (!file.isFile || !file.canRead()) {
            return Result.failure(
                IllegalStateException("Model file is not readable: ${file.name}")
            )
        }
        if (file.length() < MIN_HEADER_BYTES) {
            return Result.failure(
                IllegalStateException("Invalid or incomplete GGUF file (${file.length()} bytes): ${file.name}")
            )
        }
        return try {
            val header = ByteArray(4)
            val read = FileInputStream(file).use { it.read(header) }
            if (read != 4 || !header.contentEquals(GGUF_MAGIC)) {
                Result.failure(
                    IllegalStateException("Invalid GGUF file header (corrupt or wrong format): ${file.name}")
                )
            } else {
                Result.success(Unit)
            }
        } catch (e: Exception) {
            Result.failure(
                IllegalStateException("Could not verify GGUF file '${file.name}': ${e.message}", e)
            )
        }
    }

    fun hasValidMagic(file: File): Boolean = validate(file).isSuccess

    fun sanitizeFileName(raw: String?): String {
        val cleaned = raw.orEmpty()
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .replace(Regex("""[^A-Za-z0-9._-]"""), "_")
            .trim('_')
        return when {
            cleaned.isEmpty() -> "imported_model.gguf"
            cleaned.endsWith(".gguf", ignoreCase = true) -> cleaned
            else -> "$cleaned.gguf"
        }
    }
}
