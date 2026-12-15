package com.lean.iptv

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.PowerManager
import android.os.SystemClock
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.util.VLCVideoLayout
import java.io.File

interface PlayerControl {
    fun pause()
    fun stopStream()
}

object PlayerHolder {
    @Volatile
    var player: PlayerControl? = null
}

private val liveSteps = listOf(250, 400, 600, 1000, 1500)
private const val VOD_CACHE_SEC = 10
private const val NEXT_EP_WINDOW_MS = 90_000L
private const val CATCH_UP_RATE = 1.45f
private val formatNames = listOf(".ts", ".m3u8 (HLS)", "no extension")

private fun liveVariant(url: String, mode: Int): String {
    if (mode == 0) return url
    val base = url.removeSuffix(".ts")
    return when (mode) {
        1 -> "$base.m3u8"
        else -> {
            val i = base.lastIndexOf("/live/")
            if (i >= 0) base.substring(0, i) + "/" + base.substring(i + 6) else base
        }
    }
}

private fun clock(ms: Long): String {
    val s = maxOf(ms, 0L) / 1000
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    return if (h > 0) String.format("%d:%02d:%02d", h, m, sec) else String.format("%d:%02d", m, sec)
}

private fun isEnglishLabel(name: String?): Boolean {
    if (name.isNullOrBlank()) return false
    val lower = name.lowercase()
    return lower.contains("english") ||
        Regex("""\beng\b""").containsMatchIn(lower) ||
        Regex("""\ben\b""").containsMatchIn(lower) ||
        lower.contains("[eng]") ||
        lower.contains("(eng)") ||
        lower.contains("[en]") ||
        lower.contains("(en)")
}

private fun Context.findComponentActivity(): ComponentActivity? {
    var c: Context = this
    while (c is ContextWrapper) {
        if (c is ComponentActivity) return c
        c = c.baseContext
    }
    return null
}

class ViewState {
    var layout: VLCVideoLayout? = null
    var attachedLayout: VLCVideoLayout? = null
    var attached = false
}

class VlcSession(context: Context) : PlayerControl {
    val libVlc = LibVLC(
        context.applicationContext,
        arrayListOf(
            "--http-reconnect",
            "--audio-language=eng,en,English",
            "--adaptive-maxwidth=1280",
            "--adaptive-maxheight=720"
        )
    )
    val mediaPlayer = MediaPlayer(libVlc)

    @Volatile
    var userPaused = false

    @Volatile
    var stoppedByLock = false

    @Volatile
    var released = false

    @Volatile
    var manualAudioChosen = false

    @Volatile
    var manualSubChosen = false

    @Volatile
    var englishAppliedOnce = false

    override fun pause() {
        userPaused = true
        if (released) return
        try {
            mediaPlayer.pause()
        } catch (_: Exception) {
        }
    }

    override fun stopStream() {
        stoppedByLock = true
        if (released) return
        try {
            mediaPlayer.stop()
        } catch (_: Exception) {
        }
    }

    fun attachIfNeeded(layout: VLCVideoLayout, viewState: ViewState, forceReattach: Boolean = false) {
        if (released) return
        if (!forceReattach && viewState.attached && viewState.attachedLayout === layout) return
        try {
            if (viewState.attached) {
                try {
                    mediaPlayer.detachViews()
                } catch (_: Exception) {
                }
                viewState.attached = false
                viewState.attachedLayout = null
            }
            mediaPlayer.attachViews(layout, null, false, false)
            mediaPlayer.setAspectRatio(null)
            mediaPlayer.setScale(0f)
            viewState.attached = true
            viewState.attachedLayout = layout
        } catch (_: Exception) {
            viewState.attached = false
            viewState.attachedLayout = null
        }
    }

    fun enforceEnglishDubOnce(): String {
        if (released) return ""
        return try {
            val audioTracks = mediaPlayer.audioTracks?.filter { it.id >= 0 } ?: emptyList()
            if (audioTracks.isEmpty()) return ""

            if (!manualAudioChosen && !englishAppliedOnce) {
                englishAppliedOnce = true
                val engTrack = audioTracks.firstOrNull { isEnglishLabel(it.name) }
                if (engTrack != null && mediaPlayer.audioTrack != engTrack.id) {
                    mediaPlayer.audioTrack = engTrack.id
                }
            }

            audioTracks.firstOrNull { it.id == mediaPlayer.audioTrack }?.name ?: "Default"
        } catch (_: Exception) {
            ""
        }
    }

    fun start(source: String, live: Boolean, bufferMs: Int, startSec: Int) {
        if (released) return
        userPaused = false
        stoppedByLock = false
        manualAudioChosen = false
        manualSubChosen = false
        englishAppliedOnce = false
        try {
            val isLocalFile = !live && !source.startsWith("http://") && !source.startsWith("https://")
            val media = if (isLocalFile) {
                Media(libVlc, File(source).absolutePath)
            } else {
                Media(libVlc, Uri.parse(source))
            }.apply {
                setHWDecoderEnabled(true, false)
                addOption(":network-caching=$bufferMs")
                addOption(":http-reconnect")
                addOption(":audio-language=eng,en,English")
                if (live) {
                    addOption(":live-caching=$bufferMs")
                    addOption(":clock-jitter=0")
                    addOption(":clock-synchro=0")
                } else {
                    addOption(":file-caching=$bufferMs")
                    addOption(":adaptive-maxwidth=1280")
                    addOption(":adaptive-maxheight=720")
                    if (startSec > 0) addOption(":start-time=$startSec")
                }
            }
            mediaPlayer.media = media
            media.release()
            mediaPlayer.setAspectRatio(null)
            mediaPlayer.setScale(0f)
            mediaPlayer.play()
        } catch (_: Exception) {
        }
    }

    fun release() {
        if (released) return
        released = true
        try {
            mediaPlayer.setEventListener(null)
        } catch (_: Exception) {
        }
        Thread {
            try {
                mediaPlayer.stop()
            } catch (_: Exception) {
            }
            try {
                mediaPlayer.detachViews()
            } catch (_: Exception) {
            }
            try {
                mediaPlayer.release()
            } catch (_: Exception) {
            }
            try {
                libVlc.release()
            } catch (_: Exception) {
            }
        }.start()
    }
}

@Composable
fun PlayerScreen(
    title: String,
    url: String,
    live: Boolean,
    inPip: Boolean,
    pipTick: Int = 0,
    startPositionMs: Long = 0L,
    hasNextEpisode: Boolean = false,
    onNextEpisode: (() -> Unit)? = null,
    onEnterPip: () -> Unit,
    onProgress: ((positionMs: Long, durationMs: Long) -> Unit)? = null,
    mediaId: String = url
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val prefs = remember { context.getSharedPreferences("lean", Context.MODE_PRIVATE) }
    val powerManager = remember { context.getSystemService(Context.POWER_SERVICE) as PowerManager }
    val downloadKey = remember(mediaId, url) { mediaId.ifBlank { url } }
    val session = remember(url, downloadKey) { VlcSession(context) }
    val viewState = remember(url, downloadKey) { ViewState() }

    var liveMs by remember { mutableIntStateOf(prefs.getInt("live_buf_ms_v10", 500)) }
    val movieSec = VOD_CACHE_SEC
    var liveFmt by remember { mutableIntStateOf(prefs.getInt("live_fmt_v1", 0).coerceIn(0, 2)) }
    var restartKey by remember { mutableIntStateOf(0) }
    var resumeMs by remember(url, startPositionMs) { mutableLongStateOf(startPositionMs) }
    var pendingSeekMs by remember(url, startPositionMs) { mutableLongStateOf(startPositionMs) }
    var hasPlayed by remember(url) { mutableStateOf(false) }
    var bufferingPct by remember(url) { mutableFloatStateOf(100f) }
    var lastBufferEvent by remember(url) { mutableLongStateOf(0L) }
    var errorStamp by remember(url) { mutableLongStateOf(0L) }
    var errorCount by remember(url) { mutableIntStateOf(0) }
    var status by remember(url) { mutableStateOf("") }
    var catchUp by remember(url) { mutableStateOf(false) }
    var gainedMs by remember(url) { mutableLongStateOf(0L) }
    var audioLabel by remember(url) { mutableStateOf("") }
    var subLabel by remember(url) { mutableStateOf("Off") }

    var showControls by remember { mutableStateOf(false) }
    var touchStamp by remember { mutableIntStateOf(0) }
    var playing by remember(url) { mutableStateOf(false) }
    var timeMs by remember(url, startPositionMs) { mutableLongStateOf(startPositionMs) }
    var lengthMs by remember(url) { mutableLongStateOf(0L) }
    var progress by remember(url) { mutableFloatStateOf(0f) }
    var scrubbing by remember(url) { mutableStateOf(false) }

    fun stopPlaybackService() {
        try {
            context.stopService(Intent(context, PlaybackService::class.java))
        } catch (_: Exception) {
        }
    }

    fun startPlaybackServiceIfPip() {
        if (!inPip) {
            stopPlaybackService()
            return
        }
        try {
            context.startForegroundService(
                Intent(context, PlaybackService::class.java)
                    .putExtra(PlaybackService.EXTRA_TITLE, title)
            )
        } catch (_: Exception) {
        }
    }

    fun syncTrackLabels() {
        if (session.released) return
        try {
            val aTracks = session.mediaPlayer.audioTracks?.filter { it.id >= 0 } ?: emptyList()
            val curA = aTracks.firstOrNull { it.id == session.mediaPlayer.audioTrack }
            audioLabel = curA?.name ?: if (aTracks.isEmpty()) "Single" else "Default"

            val sTracks = session.mediaPlayer.spuTracks?.filter { it.id >= 0 } ?: emptyList()
            val curS = sTracks.firstOrNull { it.id == session.mediaPlayer.spuTrack }
            subLabel = curS?.name ?: "Off"
        } catch (_: Exception) {
        }
    }

    fun restoreVideoImage(forceReattach: Boolean) {
        if (session.released || session.stoppedByLock) return
        viewState.layout?.let { layout ->
            session.attachIfNeeded(layout, viewState, forceReattach = forceReattach)
            layout.requestLayout()
            layout.invalidate()
        }
        try {
            session.mediaPlayer.setAspectRatio(null)
            session.mediaPlayer.setScale(0f)
            if (!session.userPaused && !session.mediaPlayer.isPlaying) {
                session.mediaPlayer.play()
            }
            playing = session.mediaPlayer.isPlaying
        } catch (_: Exception) {
        }
    }

    fun setSystemBarsVisible(visible: Boolean) {
        val act = context.findComponentActivity() ?: return
        val win = act.window
        val controller = WindowCompat.getInsetsController(win, win.decorView)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (visible) {
            controller.show(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    fun toggleHud() {
        val next = !showControls
        showControls = next
        if (next) {
            touchStamp++
            syncTrackLabels()
        }
        setSystemBarsVisible(next)
    }

    DisposableEffect(lifecycleOwner, session, url, inPip) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> {
                    if (!live && !session.released) {
                        try {
                            val mpTime = session.mediaPlayer.time
                            val pos = when {
                                mpTime > 1_000L -> mpTime
                                resumeMs > 1_000L -> resumeMs
                                else -> maxOf(mpTime, resumeMs)
                            }
                            val dur = maxOf(session.mediaPlayer.length, lengthMs)
                            if (pos > 1_000L) onProgress?.invoke(pos, dur)
                        } catch (_: Exception) {
                        }
                    }
                    // If screen is locked while NOT in PiP, end the stream cleanly
                    if (!powerManager.isInteractive && !inPip) {
                        session.stopStream()
                        stopPlaybackService()
                    }
                }
                Lifecycle.Event.ON_START, Lifecycle.Event.ON_RESUME -> {
                    if (inPip) {
                        startPlaybackServiceIfPip()
                    } else {
                        stopPlaybackService()
                    }
                    if (session.stoppedByLock && powerManager.isInteractive) {
                        if (!live) {
                            pendingSeekMs = resumeMs
                        }
                        restartKey++
                    } else {
                        restoreVideoImage(forceReattach = true)
                    }
                }
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    DisposableEffect(Unit) {
        setSystemBarsVisible(false)
        onDispose {
            setSystemBarsVisible(true)
        }
    }

    DisposableEffect(session, url) {
        onDispose {
            stopPlaybackService()
            if (!live && !session.released) {
                try {
                    val mpTime = session.mediaPlayer.time
                    val pos = when {
                        mpTime > 1_000L -> mpTime
                        resumeMs > 1_000L -> resumeMs
                        else -> maxOf(mpTime, resumeMs)
                    }
                    val dur = maxOf(session.mediaPlayer.length, lengthMs)
                    if (pos > 1_000L) onProgress?.invoke(pos, dur)
                } catch (_: Exception) {
                    if (resumeMs > 1_000L) onProgress?.invoke(resumeMs, lengthMs)
                }
            }
        }
    }

    DisposableEffect(session) {
        PlayerHolder.player = session
        session.mediaPlayer.setEventListener { event ->
            when (event.type) {
                MediaPlayer.Event.Playing -> {
                    hasPlayed = true
                    bufferingPct = 100f
                    errorCount = 0
                    errorStamp = 0L
                    status = ""
                    if (!live) {
                        session.enforceEnglishDubOnce()
                        syncTrackLabels()
                    }
                    if (!live && pendingSeekMs > 2_000L) {
                        val seekTarget = pendingSeekMs
                        pendingSeekMs = 0L
                        try {
                            if (session.mediaPlayer.time < 2_000L) {
                                session.mediaPlayer.time = seekTarget
                            }
                        } catch (_: Exception) {
                        }
                    }
                }
                MediaPlayer.Event.Buffering -> {
                    bufferingPct = event.buffering
                    lastBufferEvent = SystemClock.elapsedRealtime()
                    if (live && catchUp && hasPlayed && event.buffering < 100f) {
                        try {
                            session.mediaPlayer.setRate(1.0f)
                        } catch (_: Exception) {
                        }
                        catchUp = false
                    }
                }
                MediaPlayer.Event.EncounteredError -> {
                    if (!session.stoppedByLock) {
                        status = "Playback error"
                        errorStamp = SystemClock.elapsedRealtime()
                    }
                }
                MediaPlayer.Event.EndReached -> {
                    if (live && !session.stoppedByLock) {
                        status = "Stream ended"
                        errorStamp = SystemClock.elapsedRealtime()
                    }
                }
                else -> {}
            }
        }
        onDispose {
            if (PlayerHolder.player === session) PlayerHolder.player = null
            session.release()
        }
    }

    LaunchedEffect(inPip, pipTick) {
        if (session.released) return@LaunchedEffect
        if (inPip) {
            startPlaybackServiceIfPip()
            restoreVideoImage(forceReattach = true)
        } else {
            stopPlaybackService()
            restoreVideoImage(forceReattach = false)
        }
    }

    LaunchedEffect(url, liveMs, liveFmt, restartKey) {
        if (session.released) return@LaunchedEffect
        if (restartKey > 0) {
            withContext(Dispatchers.IO) {
                try {
                    if (!session.released) session.mediaPlayer.stop()
                } catch (_: Exception) {
                }
            }
            delay(100)
        }
        if (session.released) return@LaunchedEffect
        hasPlayed = false
        bufferingPct = 0f
        catchUp = false
        gainedMs = 0L
        try {
            session.mediaPlayer.setRate(1.0f)
        } catch (_: Exception) {
        }
        val bufferMs = if (live) liveMs else movieSec * 1000
        val startSec = if (live) 0 else (resumeMs / 1000).toInt()
        val playSource = if (live) {
            liveVariant(url, liveFmt)
        } else {
            OfflineDownloads.playableSource(context, downloadKey, url)
        }
        session.start(playSource, live, bufferMs, startSec)
        restoreVideoImage(forceReattach = true)
    }

    LaunchedEffect(errorStamp) {
        if (errorStamp != 0L && !session.stoppedByLock) {
            if (errorCount < 5) {
                delay(1500)
                errorCount++
                if (!live && !session.released) {
                    try {
                        val t = session.mediaPlayer.time
                        if (t > 0L) {
                            resumeMs = t
                            pendingSeekMs = t
                        }
                    } catch (_: Exception) {
                    }
                }
                restartKey++
            } else {
                status = "Playback failed. Try Reconnect, and check that no other device is using the account."
            }
        }
    }

    LaunchedEffect(session) {
        var lastTime = -1L
        var lastMove = SystemClock.elapsedRealtime()
        var lastRecover = 0L
        var ticks = 0
        while (true) {
            delay(400)
            if (session.released) break
            try {
                if (session.stoppedByLock) {
                    playing = false
                    continue
                }
                val mp = session.mediaPlayer
                val now = SystemClock.elapsedRealtime()
                val t = mp.time
                playing = mp.isPlaying
                if (t >= 0L) {
                    timeMs = t
                    if (!live && t > 1_000L) resumeMs = t
                }
                lengthMs = mp.length
                if (!scrubbing && lengthMs > 0L) progress = (t.toFloat() / lengthMs.toFloat()).coerceIn(0f, 1f)
                if (t != lastTime) {
                    lastTime = t
                    lastMove = now
                }

                if (live && catchUp && mp.isPlaying) {
                    gainedMs += ((CATCH_UP_RATE - 1f) * 400f).toLong()
                }

                ticks++
                if (!live && ticks % 12 == 0 && resumeMs > 1_000L) {
                    onProgress?.invoke(resumeMs, lengthMs)
                }

                if (live) {
                    val lastSign = maxOf(lastMove, lastBufferEvent)
                    val limit = if (hasPlayed) 12_000L else 45_000L
                    if (!session.userPaused && now - lastSign > limit && now - lastRecover > 20_000L) {
                        lastRecover = now
                        lastMove = now
                        restartKey++
                    }
                }
            } catch (_: Exception) {
                break
            }
        }
    }

    LaunchedEffect(touchStamp, showControls) {
        if (showControls) {
            delay(6000)
            showControls = false
            setSystemBarsVisible(false)
        }
    }

    DisposableEffect(Unit) {
        val power = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        val cpuLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "leaniptv:play")
        cpuLock.setReferenceCounted(false)
        cpuLock.acquire()

        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        val wifiLock = wifi.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "leaniptv:wifi")
        wifiLock.setReferenceCounted(false)
        wifiLock.acquire()

        onDispose {
            if (cpuLock.isHeld) cpuLock.release()
            if (wifiLock.isHeld) wifiLock.release()
        }
    }

    DisposableEffect(Unit) {
        val window = (context as? Activity)?.window
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }

    fun stepLive(dir: Int) {
        val found = liveSteps.indexOfFirst { it >= liveMs }
        val idx = if (found < 0) liveSteps.lastIndex else found
        liveMs = liveSteps[(idx + dir).coerceIn(0, liveSteps.lastIndex)]
        prefs.edit().putInt("live_buf_ms_v10", liveMs).apply()
        errorCount = 0
        restartKey++
    }

    fun cycleFormat() {
        liveFmt = (liveFmt + 1) % 3
        prefs.edit().putInt("live_fmt_v1", liveFmt).apply()
        errorCount = 0
        errorStamp = 0L
        status = ""
        restartKey++
    }

    fun toggleCatchUp() {
        if (session.released) return
        try {
            if (catchUp) {
                session.mediaPlayer.setRate(1.0f)
                catchUp = false
            } else {
                session.mediaPlayer.setRate(CATCH_UP_RATE)
                catchUp = true
            }
        } catch (_: Exception) {
        }
    }

    fun reconnect() {
        errorCount = 0
        if (!live && !session.released) {
            try {
                val t = maxOf(session.mediaPlayer.time, 0L)
                resumeMs = t
                if (t > 2_000L) pendingSeekMs = t
            } catch (_: Exception) {
            }
        }
        restartKey++
    }

    fun seekBy(deltaMs: Long) {
        if (session.released) return
        pendingSeekMs = 0L
        try {
            val mp = session.mediaPlayer
            val len = mp.length
            var target = maxOf(mp.time + deltaMs, 0L)
            if (len > 2000L) target = minOf(target, len - 1000L)
            mp.time = target
            if (!live) {
                resumeMs = target
                if (target > 1_000L) onProgress?.invoke(target, len)
            }
        } catch (_: Exception) {
        }
    }

    fun togglePlay() {
        if (session.released) return
        try {
            val mp = session.mediaPlayer
            if (mp.isPlaying) {
                session.userPaused = true
                mp.pause()
            } else {
                session.userPaused = false
                mp.play()
            }
        } catch (_: Exception) {
        }
    }

    fun cycleAudioTrack() {
        if (session.released) return
        try {
            val tracks = session.mediaPlayer.audioTracks?.filter { it.id >= 0 } ?: return
            if (tracks.isEmpty()) return
            session.manualAudioChosen = true
            val curId = session.mediaPlayer.audioTrack
            val idx = tracks.indexOfFirst { it.id == curId }
            val next = tracks[(idx + 1) % tracks.size]
            session.mediaPlayer.audioTrack = next.id
            audioLabel = next.name ?: "Track ${next.id}"
        } catch (_: Exception) {
        }
    }

    fun cycleSubtitleTrack() {
        if (session.released) return
        try {
            val tracks = session.mediaPlayer.spuTracks?.filter { it.id >= 0 } ?: emptyList()
            session.manualSubChosen = true
            if (tracks.isEmpty()) {
                session.mediaPlayer.spuTrack = -1
                subLabel = "None"
                return
            }
            val curId = session.mediaPlayer.spuTrack
            if (curId < 0) {
                session.mediaPlayer.spuTrack = tracks.first().id
                subLabel = tracks.first().name ?: "On"
            } else {
                val idx = tracks.indexOfFirst { it.id == curId }
                if (idx >= 0 && idx + 1 < tracks.size) {
                    val next = tracks[idx + 1]
                    session.mediaPlayer.spuTrack = next.id
                    subLabel = next.name ?: "Track ${next.id}"
                } else {
                    session.mediaPlayer.spuTrack = -1
                    subLabel = "Off"
                }
            }
        } catch (_: Exception) {
        }
    }

    val nearEndOfEpisode = !live &&
        hasNextEpisode &&
        onNextEpisode != null &&
        lengthMs > 0L &&
        timeMs > 0L &&
        (lengthMs - timeMs) <= NEXT_EP_WINDOW_MS

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            factory = { ctx ->
                VLCVideoLayout(ctx).also { layout ->
                    viewState.layout = layout
                    session.attachIfNeeded(layout, viewState, forceReattach = false)
                }
            },
            update = { layout ->
                viewState.layout = layout
                session.attachIfNeeded(layout, viewState, forceReattach = false)
            },
            modifier = Modifier.fillMaxSize()
        )

        Box(
            Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectTapGestures(onTap = { toggleHud() })
                }
        )

        if (!inPip && errorCount == 0 && (!hasPlayed || bufferingPct < 100f)) {
            Column(
                Modifier.align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                CircularProgressIndicator(color = Color.White)
                Text(
                    if (hasPlayed) "Buffering ${bufferingPct.toInt()}%" else "Connecting...",
                    color = Color.Gray,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(top = 8.dp)
                )
            }
        }

        if (!inPip && errorStamp != 0L && status.isNotEmpty()) {
            Text(
                status,
                color = Color.Red,
                fontSize = 13.sp,
                modifier = Modifier
                    .align(Alignment.Center)
                    .background(Color(0xCC000000))
                    .padding(12.dp)
            )
        }

        if (live && !inPip && showControls) {
            Column(
                Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .background(Color(0x99000000))
                    .padding(8.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(title, color = Color.White, maxLines = 1, modifier = Modifier.weight(1f))
                    TextButton(onClick = { touchStamp++; onEnterPip() }) { Text("PiP", color = Color.White, maxLines = 1) }
                }
            }

            Column(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(Color(0x99000000))
                    .padding(8.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("Live buffer: ${liveMs / 1000.0} s", color = Color.White, fontSize = 13.sp)
                Text(
                    "Format: ${formatNames[liveFmt]}  |  " +
                        String.format("Caught up: %.1f s", gainedMs / 1000.0),
                    color = Color.Yellow,
                    fontSize = 12.sp
                )
                Row {
                    TextButton(onClick = { touchStamp++; stepLive(-1) }) { Text("Lower delay", color = Color.White) }
                    TextButton(onClick = { touchStamp++; stepLive(1) }) { Text("More stable", color = Color.White) }
                    TextButton(onClick = { touchStamp++; reconnect() }) { Text("Reconnect", color = Color.White) }
                }
                Row {
                    TextButton(onClick = { touchStamp++; toggleCatchUp() }) {
                        Text(if (catchUp) "Stop catch-up" else "Catch up", color = Color.White)
                    }
                    TextButton(onClick = { touchStamp++; cycleFormat() }) {
                        Text("Switch format", color = Color.White)
                    }
                }
                Text(
                    "Tap once to hide/show controls",
                    color = Color.Gray,
                    fontSize = 11.sp
                )
            }
        }

        if (!live && !inPip && showControls) {
            Column(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(Color(0x99000000))
                    .padding(8.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Slider(
                    value = progress.coerceIn(0f, 1f),
                    onValueChange = {
                        progress = it
                        scrubbing = true
                        touchStamp++
                    },
                    onValueChangeFinished = {
                        pendingSeekMs = 0L
                        try {
                            if (!session.released) {
                                session.mediaPlayer.position = progress
                                if (lengthMs > 0L) {
                                    val target = (progress * lengthMs).toLong()
                                    resumeMs = target
                                    if (target > 1_000L) onProgress?.invoke(target, lengthMs)
                                }
                            }
                        } catch (_: Exception) {
                        }
                        scrubbing = false
                    }
                )
                Row(Modifier.fillMaxWidth()) {
                    Text(clock(timeMs), color = Color.White, fontSize = 12.sp, modifier = Modifier.weight(1f))
                    Text(clock(lengthMs), color = Color.White, fontSize = 12.sp)
                }
                if (audioLabel.isNotEmpty()) {
                    Text(
                        "Audio: $audioLabel  |  Subs: $subLabel",
                        color = Color(0xFF9EC8C6),
                        fontSize = 11.sp,
                        maxLines = 1
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { touchStamp++; seekBy(-30_000L) }) { Text("-30s", color = Color.White, maxLines = 1) }
                    TextButton(onClick = { touchStamp++; togglePlay() }) {
                        Text(if (playing) "Pause" else "Play", color = Color.White, maxLines = 1)
                    }
                    TextButton(onClick = { touchStamp++; seekBy(30_000L) }) { Text("+30s", color = Color.White, maxLines = 1) }
                    TextButton(onClick = { touchStamp++; cycleAudioTrack() }) { Text("Audio", color = Color.Yellow, maxLines = 1) }
                    TextButton(onClick = { touchStamp++; cycleSubtitleTrack() }) { Text("Subs", color = Color.White, maxLines = 1) }
                    TextButton(onClick = { touchStamp++; onEnterPip() }) { Text("PiP", color = Color.White, maxLines = 1) }
                    if (nearEndOfEpisode) {
                        TextButton(
                            onClick = {
                                touchStamp++
                                val finalPos = maxOf(timeMs, lengthMs)
                                onProgress?.invoke(finalPos, lengthMs)
                                onNextEpisode?.invoke()
                            }
                        ) {
                            Text("Next", color = Color.Yellow, maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}
