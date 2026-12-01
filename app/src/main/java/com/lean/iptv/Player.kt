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
import androidx.compose.runtime.key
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.util.VLCVideoLayout

interface PlayerControl {
    fun pause()
}

object PlayerHolder {
    @Volatile
    var player: PlayerControl? = null
}

private val liveSteps = listOf(800, 1500, 2500, 4000, 5000, 6000, 8000) // milliseconds
private val movieSteps = listOf(20, 35, 50, 75)                        // seconds

private fun clock(ms: Long): String {
    val s = maxOf(ms, 0L) / 1000
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    return if (h > 0) String.format("%d:%02d:%02d", h, m, sec) else String.format("%d:%02d", m, sec)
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
    var attached = false
    var stopped = false
}

class VlcSession(context: Context) : PlayerControl {
    val libVlc = LibVLC(
        context.applicationContext,
        arrayListOf(
            "--http-reconnect",
            "--audio-language=eng,en"
        )
    )
    val mediaPlayer = MediaPlayer(libVlc)

    @Volatile
    var userPaused = false

    @Volatile
    var released = false

    override fun pause() {
        userPaused = true
        if (released) return
        try {
            mediaPlayer.pause()
        } catch (_: Exception) {
        }
    }

    fun attachFresh(layout: VLCVideoLayout, viewState: ViewState) {
        if (released) return
        try {
            if (viewState.attached) {
                mediaPlayer.detachViews()
                viewState.attached = false
            }
        } catch (_: Exception) {
        }
        try {
            mediaPlayer.attachViews(layout, null, false, false)
            viewState.attached = true
        } catch (_: Exception) {
            viewState.attached = false
        }
    }

    fun start(url: String, live: Boolean, bufferMs: Int, startSec: Int) {
        if (released) return
        userPaused = false
        try {
            val media = Media(libVlc, Uri.parse(url)).apply {
                setHWDecoderEnabled(true, false)
                addOption(":network-caching=$bufferMs")
                addOption(":http-reconnect")
                addOption(":audio-language=eng,en")
                if (live) {
                    addOption(":live-caching=$bufferMs")
                } else {
                    addOption(":file-caching=$bufferMs")
                    if (startSec > 0) addOption(":start-time=$startSec")
                }
            }
            mediaPlayer.media = media
            media.release()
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
    onEnterPip: () -> Unit,
    onProgress: ((positionMs: Long, durationMs: Long) -> Unit)? = null
) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("lean", Context.MODE_PRIVATE) }
    val session = remember(url) { VlcSession(context) }
    val viewState = remember(url) { ViewState() }

    var liveMs by remember { mutableIntStateOf(prefs.getInt("live_buf_ms_v6", 5000)) }
    var movieSec by remember { mutableIntStateOf(prefs.getInt("movie_buf_s_v3", 40)) }
    var restartKey by remember { mutableIntStateOf(0) }
    var surfaceGen by remember { mutableIntStateOf(0) }
    var resumeMs by remember { mutableLongStateOf(startPositionMs) }
    var hasPlayed by remember { mutableStateOf(false) }
    var bufferingPct by remember { mutableFloatStateOf(100f) }
    var lastBufferEvent by remember { mutableLongStateOf(0L) }
    var errorStamp by remember { mutableLongStateOf(0L) }
    var errorCount by remember { mutableIntStateOf(0) }
    var status by remember { mutableStateOf("") }

    var showControls by remember { mutableStateOf(false) }
    var touchStamp by remember { mutableIntStateOf(0) }
    var playing by remember { mutableStateOf(false) }
    var timeMs by remember { mutableLongStateOf(startPositionMs) }
    var lengthMs by remember { mutableLongStateOf(0L) }
    var progress by remember { mutableFloatStateOf(0f) }
    var scrubbing by remember { mutableStateOf(false) }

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
        if (next) touchStamp++
        setSystemBarsVisible(next)
    }

    DisposableEffect(Unit) {
        setSystemBarsVisible(false)
        onDispose {
            setSystemBarsVisible(true)
        }
    }

    DisposableEffect(session, url) {
        onDispose {
            if (!live && !session.released) {
                try {
                    val pos = maxOf(session.mediaPlayer.time, resumeMs)
                    val dur = maxOf(session.mediaPlayer.length, lengthMs)
                    if (pos > 0L) onProgress?.invoke(pos, dur)
                } catch (_: Exception) {
                    if (resumeMs > 0L) onProgress?.invoke(resumeMs, lengthMs)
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
                    errorCount = 0
                    errorStamp = 0L
                    status = ""
                }
                MediaPlayer.Event.Buffering -> {
                    bufferingPct = event.buffering
                    lastBufferEvent = SystemClock.elapsedRealtime()
                }
                MediaPlayer.Event.EncounteredError -> {
                    status = "Playback error"
                    errorStamp = SystemClock.elapsedRealtime()
                }
                MediaPlayer.Event.EndReached -> {
                    if (live) {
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

    DisposableEffect(session) {
        val owner = context.findComponentActivity()
        val observer = LifecycleEventObserver { _, event ->
            if (session.released) return@LifecycleEventObserver
            when (event) {
                Lifecycle.Event.ON_STOP -> {
                    viewState.stopped = true
                    if (!live) {
                        try {
                            val t = session.mediaPlayer.time
                            if (t > 0L) resumeMs = t
                        } catch (_: Exception) {
                        }
                    }
                    try {
                        session.mediaPlayer.detachViews()
                    } catch (_: Exception) {
                    }
                    viewState.attached = false
                }
                Lifecycle.Event.ON_START -> {
                    if (viewState.stopped) {
                        viewState.stopped = false
                        surfaceGen++
                        if (!session.userPaused) {
                            try {
                                session.mediaPlayer.play()
                            } catch (_: Exception) {
                            }
                        }
                    }
                }
                else -> {}
            }
        }
        owner?.lifecycle?.addObserver(observer)
        onDispose { owner?.lifecycle?.removeObserver(observer) }
    }

    LaunchedEffect(pipTick) {
        if (pipTick > 0 && !session.released) {
            delay(120)
            surfaceGen++
        }
    }

    LaunchedEffect(url, liveMs, restartKey) {
        if (session.released) return@LaunchedEffect
        if (restartKey > 0) {
            withContext(Dispatchers.IO) {
                try {
                    if (!session.released) session.mediaPlayer.stop()
                } catch (_: Exception) {
                }
            }
            delay(400)
        }
        if (session.released) return@LaunchedEffect
        hasPlayed = false
        bufferingPct = 0f
        val bufferMs = if (live) liveMs else movieSec * 1000
        val startSec = if (live) 0 else (resumeMs / 1000).toInt()
        session.start(url, live, bufferMs, startSec)
    }

    LaunchedEffect(errorStamp) {
        if (errorStamp != 0L) {
            if (errorCount < 5) {
                delay(4500)
                errorCount++
                if (!live && !session.released) {
                    try {
                        val t = session.mediaPlayer.time
                        if (t > 0L) resumeMs = t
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
            delay(500)
            if (session.released) break
            try {
                val mp = session.mediaPlayer
                val now = SystemClock.elapsedRealtime()
                val t = mp.time
                playing = mp.isPlaying
                if (t >= 0L) {
                    timeMs = t
                    if (!live && t > 0L) resumeMs = t
                }
                lengthMs = mp.length
                if (!scrubbing && lengthMs > 0L) progress = (t.toFloat() / lengthMs.toFloat()).coerceIn(0f, 1f)
                if (t != lastTime) {
                    lastTime = t
                    lastMove = now
                }

                ticks++
                if (!live && ticks % 20 == 0 && resumeMs > 5_000L) {
                    onProgress?.invoke(resumeMs, lengthMs)
                }

                if (live) {
                    val lastSign = maxOf(lastMove, lastBufferEvent)
                    val limit = if (hasPlayed) 16_000L else 60_000L
                    if (!session.userPaused && now - lastSign > limit && now - lastRecover > 25_000L) {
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
        try {
            context.startForegroundService(
                Intent(context, PlaybackService::class.java)
                    .putExtra(PlaybackService.EXTRA_TITLE, title)
            )
        } catch (_: Exception) {
        }
        onDispose {
            try {
                context.stopService(Intent(context, PlaybackService::class.java))
            } catch (_: Exception) {
            }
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
        prefs.edit().putInt("live_buf_ms_v6", liveMs).apply()
        errorCount = 0
        restartKey++
    }

    fun stepMovie(dir: Int) {
        try {
            val t = session.mediaPlayer.time
            if (t > 0L) resumeMs = t
        } catch (_: Exception) {
        }
        val found = movieSteps.indexOfFirst { it >= movieSec }
        val idx = if (found < 0) movieSteps.lastIndex else found
        movieSec = movieSteps[(idx + dir).coerceIn(0, movieSteps.lastIndex)]
        prefs.edit().putInt("movie_buf_s_v3", movieSec).apply()
        errorCount = 0
        restartKey++
    }

    fun reconnect() {
        errorCount = 0
        if (!live && !session.released) {
            try {
                resumeMs = maxOf(session.mediaPlayer.time, 0L)
            } catch (_: Exception) {
            }
        }
        restartKey++
    }

    fun seekBy(deltaMs: Long) {
        if (session.released) return
        try {
            val mp = session.mediaPlayer
            val len = mp.length
            var target = maxOf(mp.time + deltaMs, 0L)
            if (len > 2000L) target = minOf(target, len - 1000L)
            mp.time = target
            if (!live) resumeMs = target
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

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        key(surfaceGen) {
            AndroidView(
                factory = { ctx ->
                    VLCVideoLayout(ctx).also { layout ->
                        viewState.layout = layout
                        session.attachFresh(layout, viewState)
                    }
                },
                modifier = Modifier.fillMaxSize()
            )
        }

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
                    TextButton(onClick = { touchStamp++; onEnterPip() }) { Text("PiP", color = Color.White) }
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
                Row {
                    TextButton(onClick = { touchStamp++; stepLive(-1) }) { Text("Lower delay", color = Color.White) }
                    TextButton(onClick = { touchStamp++; stepLive(1) }) { Text("More stable", color = Color.White) }
                    TextButton(onClick = { touchStamp++; reconnect() }) { Text("Reconnect", color = Color.White) }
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
                        try {
                            if (!session.released) {
                                session.mediaPlayer.position = progress
                                if (lengthMs > 0L) resumeMs = (progress * lengthMs).toLong()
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
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { touchStamp++; seekBy(-30_000L) }) { Text("-30 s", color = Color.White) }
                    TextButton(onClick = { touchStamp++; togglePlay() }) {
                        Text(if (playing) "Pause" else "Play", color = Color.White)
                    }
                    TextButton(onClick = { touchStamp++; seekBy(30_000L) }) { Text("+30 s", color = Color.White) }
                    TextButton(onClick = { touchStamp++; stepMovie(-1) }) { Text("Cache -", color = Color.White) }
                    TextButton(onClick = { touchStamp++; stepMovie(1) }) { Text("Cache +", color = Color.White) }
                    TextButton(onClick = { touchStamp++; onEnterPip() }) { Text("PiP", color = Color.White) }
                }
                Text(
                    "VOD cache: ${movieSec} s · Tap once to hide/show controls",
                    color = Color.Gray,
                    fontSize = 11.sp
                )
            }
        }
    }
}
