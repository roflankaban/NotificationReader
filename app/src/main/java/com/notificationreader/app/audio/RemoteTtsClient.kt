package com.notificationreader.app.audio

import com.notificationreader.app.data.RemoteTtsSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URL
import java.net.UnknownHostException
import java.security.MessageDigest
import java.util.Locale

sealed interface RemoteTtsResult {
    data class Success(
        val audioFile: File,
        val fromCache: Boolean,
        val latencyMs: Long
    ) : RemoteTtsResult

    data class Failure(
        val reason: String,
        val isNetworkError: Boolean
    ) : RemoteTtsResult
}

class RemoteTtsClient(
    baseCacheDir: File,
    private val clock: () -> Long = System::currentTimeMillis
) {
    private val cacheDir = File(baseCacheDir, CACHE_FOLDER_NAME)
    private val cacheLock = Any()

    @Volatile
    private var cooldownUntilMs: Long = 0L

    suspend fun synthesize(
        text: String,
        settings: RemoteTtsSettings,
        speechRate: Float,
        bypassCooldown: Boolean = false
    ): RemoteTtsResult = withContext(Dispatchers.IO) {
        val trimmedText = text.trim()
        if (trimmedText.isEmpty()) {
            return@withContext RemoteTtsResult.Failure(
                reason = "Порожній текст",
                isNetworkError = false
            )
        }

        val endpoint = resolveSpeechEndpoint(settings.baseUrl)
            ?: return@withContext RemoteTtsResult.Failure(
                reason = "Некоректний URL сервера",
                isNetworkError = false
            )

        val model = settings.model.trim().ifBlank { RemoteTtsSettings.DEFAULT_MODEL }
        val voice = settings.voice.trim().ifBlank { RemoteTtsSettings.DEFAULT_VOICE }
        val coercedSpeed = speechRate.coerceIn(
            TtsSpeechEngine.MIN_SPEECH_RATE,
            TtsSpeechEngine.MAX_SPEECH_RATE
        )
        val cacheKey = computeCacheKey(endpoint, model, voice, coercedSpeed, trimmedText)

        findCachedFile(cacheKey)?.let { cached ->
            runCatching { cached.setLastModified(clock()) }
            return@withContext RemoteTtsResult.Success(
                audioFile = cached,
                fromCache = true,
                latencyMs = 0L
            )
        }

        if (!bypassCooldown && isInCooldown()) {
            return@withContext RemoteTtsResult.Failure(
                reason = "Сервер тимчасово недоступний",
                isNetworkError = true
            )
        }

        val startTime = clock()
        var connection: HttpURLConnection? = null
        try {
            val url = URL(endpoint)
            connection = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = settings.timeoutSeconds.coerceIn(
                    RemoteTtsSettings.MIN_TIMEOUT_SECONDS,
                    RemoteTtsSettings.MAX_TIMEOUT_SECONDS
                ) * 1000
                doOutput = true
                doInput = true
                useCaches = false
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("Accept", "audio/wav, audio/mpeg, audio/ogg, */*")
                val apiKey = settings.apiKey.trim()
                if (apiKey.isNotEmpty()) {
                    setRequestProperty("Authorization", "Bearer $apiKey")
                }
            }

            val bodyBytes = buildRequestBody(model, voice, trimmedText, coercedSpeed)
                .toByteArray(Charsets.UTF_8)
            connection.setFixedLengthStreamingMode(bodyBytes.size)
            connection.outputStream.use { out ->
                out.write(bodyBytes)
                out.flush()
            }

            val statusCode = connection.responseCode
            if (statusCode !in 200..299) {
                val errorBody = runCatching {
                    connection.errorStream?.use { readLimitedBytes(it, MAX_ERROR_BYTES) }
                        ?.toString(Charsets.UTF_8)
                        ?.trim()
                }.getOrNull().orEmpty()
                val detail = errorBody.take(120).takeIf { it.isNotBlank() }?.let { ": $it" }.orEmpty()
                return@withContext RemoteTtsResult.Failure(
                    reason = "HTTP $statusCode$detail",
                    isNetworkError = false
                )
            }

            val contentType = connection.contentType
            val audioBytes = connection.inputStream.use { stream ->
                readLimitedBytes(stream, MAX_AUDIO_BYTES)
            }

            if (audioBytes.isEmpty()) {
                return@withContext RemoteTtsResult.Failure(
                    reason = "Сервер повернув порожнє аудіо",
                    isNetworkError = false
                )
            }

            val extension = detectAudioExtension(contentType, audioBytes)
            val savedFile = writeToCache(cacheKey, extension, audioBytes)
            resetCooldown()

            RemoteTtsResult.Success(
                audioFile = savedFile,
                fromCache = false,
                latencyMs = (clock() - startTime).coerceAtLeast(0L)
            )
        } catch (e: ConnectException) {
            recordNetworkFailure()
            RemoteTtsResult.Failure(
                reason = "Не вдалося підключитися до ПК",
                isNetworkError = true
            )
        } catch (e: UnknownHostException) {
            recordNetworkFailure()
            RemoteTtsResult.Failure(
                reason = "Хост сервера не знайдено",
                isNetworkError = true
            )
        } catch (e: NoRouteToHostException) {
            recordNetworkFailure()
            RemoteTtsResult.Failure(
                reason = "Немає маршруту до ПК",
                isNetworkError = true
            )
        } catch (e: SocketTimeoutException) {
            val isConnectTimeout = e.message?.contains("connect", ignoreCase = true) == true
            if (isConnectTimeout) {
                recordNetworkFailure()
                RemoteTtsResult.Failure(
                    reason = "Таймаут підключення до ПК",
                    isNetworkError = true
                )
            } else {
                RemoteTtsResult.Failure(
                    reason = "Час очікування генерації вичерпано",
                    isNetworkError = true
                )
            }
        } catch (e: Exception) {
            val message = e.message?.take(120)?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
            RemoteTtsResult.Failure(
                reason = message,
                isNetworkError = false
            )
        } finally {
            runCatching { connection?.disconnect() }
        }
    }

    fun clearCache(): Int = synchronized(cacheLock) {
        val files = cacheDir.listFiles() ?: return 0
        var deleted = 0
        for (file in files) {
            if (file.isFile && runCatching { file.delete() }.getOrDefault(false)) {
                deleted++
            }
        }
        deleted
    }

    internal fun isInCooldown(): Boolean = clock() < cooldownUntilMs

    internal fun recordNetworkFailure() {
        cooldownUntilMs = clock() + COOLDOWN_MS
    }

    internal fun resetCooldown() {
        cooldownUntilMs = 0L
    }

    private fun findCachedFile(cacheKey: String): File? = synchronized(cacheLock) {
        if (!cacheDir.exists()) return null
        for (ext in KNOWN_EXTENSIONS) {
            val candidate = File(cacheDir, "$cacheKey.$ext")
            if (candidate.isFile && candidate.length() > 0L) {
                return candidate
            }
        }
        null
    }

    private fun writeToCache(cacheKey: String, extension: String, bytes: ByteArray): File =
        synchronized(cacheLock) {
            if (!cacheDir.exists()) {
                cacheDir.mkdirs()
            }
            val target = File(cacheDir, "$cacheKey.$extension")
            val temp = File(cacheDir, "$cacheKey.$extension.tmp")
            temp.writeBytes(bytes)
            if (target.exists()) {
                target.delete()
            }
            if (!temp.renameTo(target)) {
                temp.copyTo(target, overwrite = true)
                temp.delete()
            }
            target.setLastModified(clock())
            pruneCacheLocked()
            target
        }

    private fun pruneCacheLocked() {
        val files = cacheDir.listFiles()
            ?.filter { it.isFile && !it.name.endsWith(".tmp") }
            ?.sortedBy { it.lastModified() }
            ?.toMutableList()
            ?: return

        var totalBytes = files.sumOf { it.length() }
        while (files.size > MAX_CACHE_FILES || totalBytes > MAX_CACHE_BYTES) {
            val oldest = files.removeAt(0)
            val size = oldest.length()
            if (runCatching { oldest.delete() }.getOrDefault(false)) {
                totalBytes -= size
            }
        }
    }

    private fun readLimitedBytes(stream: InputStream, maxBytes: Int): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        var total = 0
        while (true) {
            val read = stream.read(buffer)
            if (read == -1) break
            total += read
            if (total > maxBytes) {
                throw IllegalStateException("Відповідь занадто велика")
            }
            output.write(buffer, 0, read)
        }
        return output.toByteArray()
    }

    companion object {
        private const val CACHE_FOLDER_NAME = "remote_tts_cache"
        private const val CONNECT_TIMEOUT_MS = 3_000
        private const val MAX_AUDIO_BYTES = 15 * 1024 * 1024
        private const val MAX_ERROR_BYTES = 4 * 1024
        private const val MAX_CACHE_FILES = 150
        private const val MAX_CACHE_BYTES = 40L * 1024L * 1024L
        internal const val COOLDOWN_MS = 30_000L
        private val KNOWN_EXTENSIONS = listOf("wav", "mp3", "ogg")

        fun resolveSpeechEndpoint(rawUrl: String): String? {
            val trimmed = rawUrl.trim()
            if (trimmed.isEmpty()) return null

            val withScheme = if (
                trimmed.startsWith("http://", ignoreCase = true) ||
                trimmed.startsWith("https://", ignoreCase = true)
            ) {
                trimmed
            } else {
                "http://$trimmed"
            }

            val normalized = withScheme.trimEnd('/')
            val endpoint = when {
                normalized.endsWith("/v1/audio/speech", ignoreCase = true) -> normalized
                normalized.endsWith("/tts", ignoreCase = true) -> normalized
                normalized.endsWith("/v1", ignoreCase = true) -> "$normalized/audio/speech"
                else -> "$normalized/v1/audio/speech"
            }

            val host = runCatching { URI(endpoint).host }.getOrNull()
            return if (!host.isNullOrBlank()) endpoint else null
        }

        fun buildRequestBody(
            model: String,
            voice: String,
            text: String,
            speed: Float
        ): String {
            val formattedSpeed = String.format(Locale.US, "%.2f", speed)
            return buildString {
                append("{\"model\":\"")
                append(escapeJsonString(model))
                append("\",\"voice\":\"")
                append(escapeJsonString(voice))
                append("\",\"input\":\"")
                append(escapeJsonString(text))
                append("\",\"response_format\":\"wav\",\"speed\":")
                append(formattedSpeed)
                append('}')
            }
        }

        fun computeCacheKey(
            endpoint: String,
            model: String,
            voice: String,
            speed: Float,
            text: String
        ): String {
            val formattedSpeed = String.format(Locale.US, "%.2f", speed)
            val payload = "$endpoint|$model|$voice|$formattedSpeed|${text.trim()}"
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(payload.toByteArray(Charsets.UTF_8))
            return buildString(digest.size * 2) {
                for (byte in digest) {
                    val value = byte.toInt() and 0xFF
                    append(HEX_CHARS[value ushr 4])
                    append(HEX_CHARS[value and 0x0F])
                }
            }
        }

        fun detectAudioExtension(contentType: String?, bytes: ByteArray): String {
            if (bytes.size >= 4) {
                // RIFF header -> WAV
                if (bytes[0] == 'R'.code.toByte() &&
                    bytes[1] == 'I'.code.toByte() &&
                    bytes[2] == 'F'.code.toByte() &&
                    bytes[3] == 'F'.code.toByte()
                ) {
                    return "wav"
                }
                // OggS header -> OGG/Opus
                if (bytes[0] == 'O'.code.toByte() &&
                    bytes[1] == 'g'.code.toByte() &&
                    bytes[2] == 'g'.code.toByte() &&
                    bytes[3] == 'S'.code.toByte()
                ) {
                    return "ogg"
                }
                // ID3 header -> MP3
                if (bytes[0] == 'I'.code.toByte() &&
                    bytes[1] == 'D'.code.toByte() &&
                    bytes[2] == '3'.code.toByte()
                ) {
                    return "mp3"
                }
                // Raw MP3 frame sync (0xFF followed by 0xE0 mask)
                val b0 = bytes[0].toInt() and 0xFF
                val b1 = bytes[1].toInt() and 0xFF
                if (b0 == 0xFF && (b1 and 0xE0) == 0xE0) {
                    return "mp3"
                }
            }

            val normalizedType = contentType?.lowercase(Locale.ROOT).orEmpty()
            return when {
                normalizedType.contains("mpeg") || normalizedType.contains("mp3") -> "mp3"
                normalizedType.contains("ogg") || normalizedType.contains("opus") -> "ogg"
                else -> "wav"
            }
        }

        internal fun escapeJsonString(value: String): String {
            return buildString(value.length + 16) {
                for (ch in value) {
                    when (ch) {
                        '\\' -> append("\\\\")
                        '"' -> append("\\\"")
                        '\n' -> append("\\n")
                        '\r' -> append("\\r")
                        '\t' -> append("\\t")
                        '\b' -> append("\\b")
                        '\u000C' -> append("\\f")
                        else -> if (ch < ' ') {
                            append("\\u")
                            append(String.format(Locale.ROOT, "%04x", ch.code))
                        } else {
                            append(ch)
                        }
                    }
                }
            }
        }

        private const val HEX_CHARS = "0123456789abcdef"
    }
}
