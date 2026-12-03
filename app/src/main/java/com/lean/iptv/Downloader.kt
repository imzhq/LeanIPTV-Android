package com.lean.iptv

import android.content.Context
import android.os.SystemClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

object OfflineDownloads {

    private val activeJobs = ConcurrentHashMap<String, Job>()

    private fun dir(context: Context): File =
        File(context.filesDir, "downloads").apply { if (!exists()) mkdirs() }

    private fun safeKey(key: String): String =
        key.replace(Regex("""[^a-zA-Z0-9._-]"""), "_")

    fun fileFor(context: Context, key: String): File =
        File(dir(context), "${safeKey(key)}.mp4")

    fun partFileFor(context: Context, key: String): File =
        File(dir(context), "${safeKey(key)}.part")

    fun isDownloaded(context: Context, key: String): Boolean {
        val f = fileFor(context, key)
        return f.exists() && f.length() > 1024L
    }

    fun isDownloading(key: String): Boolean =
        activeJobs[safeKey(key)]?.isActive == true

    fun cancelDownload(context: Context, key: String) {
        val safe = safeKey(key)
        activeJobs.remove(safe)?.cancel()
        try {
            partFileFor(context, key).delete()
        } catch (_: Exception) {
        }
    }

    fun deleteDownload(context: Context, key: String): Boolean {
        cancelDownload(context, key)
        val target = fileFor(context, key)
        return try {
            if (target.exists()) target.delete() else true
        } catch (_: Exception) {
            false
        }
    }

    fun playableSource(context: Context, key: String, fallbackUrl: String): String {
        val f = fileFor(context, key)
        return if (f.exists() && f.length() > 1024L) f.absolutePath else fallbackUrl
    }

    private fun openConn(url: String, rangeHeader: String? = null): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "VLC/3.0.20 LibVLC/3.0.20")
            setRequestProperty("Connection", "keep-alive")
            if (rangeHeader != null) {
                setRequestProperty("Range", rangeHeader)
            }
        }

    suspend fun downloadToDevice(
        context: Context,
        key: String,
        url: String,
        onProgress: (percent: Int?, downloadedMb: Float, totalMb: Float?, speedMbps: Float) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        val safe = safeKey(key)
        val target = fileFor(context, key)
        val temp = partFileFor(context, key)
        val job = coroutineContext[Job]
        if (job != null) {
            activeJobs[safe] = job
        }

        try {
            ensureActive()

            if (target.exists() && target.length() > 1024L) {
                val mb = target.length() / 1_048_576f
                withContext(Dispatchers.Main) { onProgress(100, mb, mb, 0f) }
                return@withContext Result.success(target)
            }

            if (temp.exists()) {
                temp.delete()
            }

            var totalBytes = -1L
            var acceptsRanges = false
            val probe = openConn(url)
            try {
                probe.requestMethod = "GET"
                probe.connect()
                val code = probe.responseCode
                if (code !in 200..299) {
                    return@withContext Result.failure(Exception("HTTP $code"))
                }
                totalBytes = probe.contentLengthLong
                acceptsRanges = probe.getHeaderField("Accept-Ranges")
                    ?.contains("bytes", ignoreCase = true) == true
            } finally {
                try {
                    probe.disconnect()
                } catch (_: Exception) {
                }
            }

            ensureActive()

            val totalMb = if (totalBytes > 0L) totalBytes / 1_048_576f else null
            val downloaded = AtomicLong(0L)
            val startMs = SystemClock.elapsedRealtime()
            var lastUiMs = startMs
            var lastUiBytes = 0L
            var smoothSpeedMbps = 0f

            suspend fun emitProgress(force: Boolean = false) {
                val now = SystemClock.elapsedRealtime()
                val elapsedSinceUi = now - lastUiMs
                if (!force && elapsedSinceUi < 250L) return
                val bytesNow = downloaded.get()
                if (elapsedSinceUi >= 200L) {
                    val instantMbps = ((bytesNow - lastUiBytes) * 8f / 1_000_000f) / (elapsedSinceUi / 1000f)
                    smoothSpeedMbps = if (smoothSpeedMbps == 0f) {
                        instantMbps
                    } else {
                        (smoothSpeedMbps * 0.6f + instantMbps * 0.4f)
                    }
                    lastUiMs = now
                    lastUiBytes = bytesNow
                }
                val pct = if (totalBytes > 0L) {
                    ((bytesNow * 100L) / totalBytes).toInt().coerceIn(0, 100)
                } else {
                    null
                }
                val dlMb = bytesNow / 1_048_576f
                withContext(Dispatchers.Main) {
                    onProgress(pct, dlMb, totalMb, smoothSpeedMbps)
                }
            }

            val useParallelRanges = acceptsRanges && totalBytes >= 8L * 1_048_576L
            if (useParallelRanges) {
                RandomAccessFile(temp, "rw").use { raf ->
                    raf.setLength(totalBytes)
                }

                val parts = 3
                val chunkSize = totalBytes / parts
                coroutineScope {
                    (0 until parts).map { idx ->
                        async(Dispatchers.IO) {
                            val start = idx * chunkSize
                            val end = if (idx == parts - 1) {
                                totalBytes - 1
                            } else {
                                ((idx + 1) * chunkSize) - 1
                            }
                            var c: HttpURLConnection? = null
                            try {
                                ensureActive()
                                c = openConn(url, "bytes=$start-$end")
                                c.connect()
                                if (c.responseCode != HttpURLConnection.HTTP_PARTIAL &&
                                    c.responseCode != HttpURLConnection.HTTP_OK
                                ) {
                                    throw Exception("Range HTTP ${c.responseCode}")
                                }
                                RandomAccessFile(temp, "rw").use { raf ->
                                    raf.seek(start)
                                    val buf = ByteArray(131_072)
                                    c.inputStream.use { input ->
                                        var pos = start
                                        while (pos <= end) {
                                            ensureActive()
                                            val toRead = minOf(buf.size.toLong(), end - pos + 1).toInt()
                                            val read = input.read(buf, 0, toRead)
                                            if (read <= 0) break
                                            raf.write(buf, 0, read)
                                            pos += read
                                            downloaded.addAndGet(read.toLong())
                                            emitProgress(force = false)
                                        }
                                    }
                                }
                            } finally {
                                try {
                                    c?.disconnect()
                                } catch (_: Exception) {
                                }
                            }
                        }
                    }.awaitAll()
                }
            } else {
                var conn: HttpURLConnection? = null
                try {
                    conn = openConn(url)
                    conn.connect()
                    val code = conn.responseCode
                    if (code !in 200..299) {
                        return@withContext Result.failure(Exception("HTTP $code"))
                    }
                    conn.inputStream.use { input ->
                        FileOutputStream(temp, false).use { output ->
                            val buf = ByteArray(131_072)
                            while (true) {
                                ensureActive()
                                val read = input.read(buf)
                                if (read <= 0) break
                                output.write(buf, 0, read)
                                downloaded.addAndGet(read.toLong())
                                emitProgress(force = false)
                            }
                            output.flush()
                        }
                    }
                } finally {
                    try {
                        conn?.disconnect()
                    } catch (_: Exception) {
                    }
                }
            }

            ensureActive()

            val finalBytes = downloaded.get()
            if (finalBytes <= 1024L || !temp.exists() || temp.length() <= 1024L) {
                temp.delete()
                return@withContext Result.failure(Exception("Empty download"))
            }

            if (target.exists()) target.delete()
            if (!temp.renameTo(target)) {
                temp.copyTo(target, overwrite = true)
                temp.delete()
            }

            emitProgress(force = true)
            Result.success(target)
        } catch (e: Exception) {
            try {
                temp.delete()
            } catch (_: Exception) {
            }
            Result.failure(e)
        } finally {
            if (job != null) {
                activeJobs.remove(safe, job)
            } else {
                activeJobs.remove(safe)
            }
        }
    }
}
