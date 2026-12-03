package com.lean.iptv

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

object OfflineDownloads {

    private fun dir(context: Context): File =
        File(context.filesDir, "downloads").apply { if (!exists()) mkdirs() }

    private fun safeKey(key: String): String =
        key.replace(Regex("""[^a-zA-Z0-9._-]"""), "_")

    fun fileFor(context: Context, key: String): File =
        File(dir(context), "${safeKey(key)}.mp4")

    fun isDownloaded(context: Context, key: String): Boolean {
        val f = fileFor(context, key)
        return f.exists() && f.length() > 1024L
    }

    fun playableSource(context: Context, key: String, fallbackUrl: String): String {
        val f = fileFor(context, key)
        return if (f.exists() && f.length() > 1024L) f.absolutePath else fallbackUrl
    }

    suspend fun downloadToDevice(
        context: Context,
        key: String,
        url: String,
        onProgress: (percent: Int?, downloadedMb: Float, totalMb: Float?) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        val target = fileFor(context, key)
        val temp = File(dir(context), "${safeKey(key)}.part")
        var conn: HttpURLConnection? = null
        try {
            if (target.exists() && target.length() > 1024L) {
                val mb = target.length() / 1_048_576f
                withContext(Dispatchers.Main) { onProgress(100, mb, mb) }
                return@withContext Result.success(target)
            }

            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 30_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "VLC/3.0.20 LibVLC/3.0.20")
            }
            conn.connect()

            val code = conn.responseCode
            if (code !in 200..299) {
                return@withContext Result.failure(Exception("HTTP $code"))
            }

            val totalBytes = conn.contentLengthLong.takeIf { it > 0L }
            var downloadedBytes = 0L
            var lastUiUpdate = 0L

            conn.inputStream.use { input ->
                FileOutputStream(temp, false).use { output ->
                    val buffer = ByteArray(65_536) // 64 KB buffer for smooth throughput
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                        downloadedBytes += read

                        val now = android.os.SystemClock.elapsedRealtime()
                        if (now - lastUiUpdate >= 250L) {
                            lastUiUpdate = now
                            val pct = totalBytes?.let { ((downloadedBytes * 100L) / it).toInt().coerceIn(0, 100) }
                            val dlMb = downloadedBytes / 1_048_576f
                            val totMb = totalBytes?.let { it / 1_048_576f }
                            withContext(Dispatchers.Main) { onProgress(pct, dlMb, totMb) }
                        }
                    }
                    output.flush()
                }
            }

            if (downloadedBytes <= 1024L) {
                temp.delete()
                return@withContext Result.failure(Exception("Empty download"))
            }

            if (target.exists()) target.delete()
            if (!temp.renameTo(target)) {
                temp.copyTo(target, overwrite = true)
                temp.delete()
            }

            val finalMb = target.length() / 1_048_576f
            withContext(Dispatchers.Main) { onProgress(100, finalMb, finalMb) }
            Result.success(target)
        } catch (e: Exception) {
            try {
                temp.delete()
            } catch (_: Exception) {
            }
            Result.failure(e)
        } finally {
            try {
                conn?.disconnect()
            } catch (_: Exception) {
            }
        }
    }
}
