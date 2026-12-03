package com.lean.iptv

import android.Manifest
import android.app.PictureInPictureParams
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.util.Rational
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    var inPip by mutableStateOf(false)
    var pipTick by mutableStateOf(0)

    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )

        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        setContent { App(this) }
    }

    fun enterPip() {
        try {
            if (!isInPictureInPictureMode && PlayerHolder.player != null) {
                enterPictureInPictureMode(
                    PictureInPictureParams.Builder()
                        .setAspectRatio(Rational(16, 9))
                        .build()
                )
            }
        } catch (_: Exception) {
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (PlayerHolder.player != null) enterPip()
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        inPip = isInPictureInPictureMode
        pipTick++

        if (!isInPictureInPictureMode && lifecycle.currentState == Lifecycle.State.CREATED) {
            PlayerHolder.player?.pause()
            stopService(Intent(this, PlaybackService::class.java))
        }
    }
}

sealed class Screen {
    object Login : Screen()
    object Home : Screen()
    data class Items(val kind: Kind, val category: Category) : Screen()
    data class Episodes(val series: Item) : Screen()
    data class Play(
        val mediaId: String,
        val title: String,
        val url: String,
        val live: Boolean,
        val startPositionMs: Long = 0L,
        val seriesId: String? = null,
        val seriesName: String? = null,
        val episodeId: String? = null
    ) : Screen()
}

@Composable
fun App(activity: MainActivity) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("lean", Context.MODE_PRIVATE) }
    val state = remember { AppState(prefs) }
    val scope = rememberCoroutineScope()
    val stack = remember { mutableStateListOf<Screen>(Screen.Login) }

    BackHandler(enabled = stack.size > 1) {
        stack.removeAt(stack.lastIndex)
    }

    fun latestSavedPos(mediaId: String, fallbackMs: Long): Long {
        val saved = state.continueWatching.firstOrNull { it.id == mediaId }?.positionMs
        return if (saved != null && saved > 0L) saved else fallbackMs
    }

    fun open(item: Item, kind: Kind) {
        val api = state.api ?: return
        when (kind) {
            Kind.LIVE -> stack.add(
                Screen.Play(
                    mediaId = "live_${item.id}",
                    title = item.name,
                    url = api.liveUrl(item),
                    live = true
                )
            )
            Kind.MOVIES -> {
                val mediaId = "movie_${item.id}"
                stack.add(
                    Screen.Play(
                        mediaId = mediaId,
                        title = item.name,
                        url = api.movieUrl(item),
                        live = false,
                        startPositionMs = latestSavedPos(mediaId, 0L)
                    )
                )
            }
            Kind.SERIES -> stack.add(Screen.Episodes(item))
        }
    }

    fun openEpisode(seriesId: String, seriesName: String, ep: Episode, replaceTop: Boolean = false) {
        val api = state.api ?: return
        val mediaId = "ep_${seriesId}_${ep.id}"
        state.setLastWatchedEpisode(seriesId, ep.id)
        val nextScreen = Screen.Play(
            mediaId = mediaId,
            title = "$seriesName · S${ep.season}E${ep.number}",
            url = api.episodeUrl(ep),
            live = false,
            startPositionMs = latestSavedPos(mediaId, 0L),
            seriesId = seriesId,
            seriesName = seriesName,
            episodeId = ep.id
        )
        if (replaceTop && stack.isNotEmpty()) {
            stack[stack.lastIndex] = nextScreen
        } else {
            stack.add(nextScreen)
        }
    }

    MaterialTheme(colorScheme = darkColorScheme()) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black)
                .safeDrawingPadding()
        ) {
            when (val s = stack.last()) {
                is Screen.Login -> LoginScreen(state) {
                    scope.launch {
                        if (state.login()) {
                            stack.clear()
                            stack.add(Screen.Home)
                        }
                    }
                }
                is Screen.Home -> HomeScreen(
                    state = state,
                    onCategory = { stack.add(Screen.Items(state.kind, it)) },
                    onItem = { open(it, state.kind) },
                    onContinue = { entry ->
                        if (entry.seriesId != null && entry.episodeId != null) {
                            state.setLastWatchedEpisode(entry.seriesId, entry.episodeId)
                        }
                        stack.add(
                            Screen.Play(
                                mediaId = entry.id,
                                title = entry.title,
                                url = entry.url,
                                live = entry.live,
                                startPositionMs = latestSavedPos(entry.id, entry.positionMs),
                                seriesId = entry.seriesId,
                                seriesName = entry.seriesName,
                                episodeId = entry.episodeId
                            )
                        )
                    },
                    onLogout = {
                        state.logout()
                        stack.clear()
                        stack.add(Screen.Login)
                    }
                )
                is Screen.Items -> ItemsScreen(state, s.kind, s.category) { open(it, s.kind) }
                is Screen.Episodes -> EpisodesScreen(state, s.series) { ep ->
                    openEpisode(s.series.id, s.series.name, ep, replaceTop = false)
                }
                is Screen.Play -> {
                    val nextEp = remember(s.seriesId, s.episodeId, state.episodeCache[s.seriesId]) {
                        state.nextEpisodeFor(s.seriesId, s.episodeId)
                    }
                    val freshStartMs = latestSavedPos(s.mediaId, s.startPositionMs)
                    LaunchedEffect(s.seriesId, s.episodeId) {
                        val sid = s.seriesId
                        val api = state.api
                        if (sid != null && api != null && state.episodeCache[sid] == null) {
                            try {
                                state.episodeCache[sid] = api.episodes(sid)
                            } catch (_: Exception) {
                            }
                        }
                    }
                    PlayerScreen(
                        title = s.title,
                        url = s.url,
                        live = s.live,
                        inPip = activity.inPip,
                        pipTick = activity.pipTick,
                        startPositionMs = freshStartMs,
                        hasNextEpisode = nextEp != null,
                        onNextEpisode = if (nextEp != null && s.seriesId != null && s.seriesName != null) {
                            {
                                openEpisode(s.seriesId, s.seriesName, nextEp, replaceTop = true)
                            }
                        } else {
                            null
                        },
                        onEnterPip = { activity.enterPip() },
                        onProgress = { posMs, durMs ->
                            state.recordProgress(
                                id = s.mediaId,
                                title = s.title,
                                url = s.url,
                                live = s.live,
                                positionMs = posMs,
                                durationMs = durMs,
                                seriesId = s.seriesId,
                                seriesName = s.seriesName,
                                episodeId = s.episodeId
                            )
                        }
                    )
                }
            }
        }
    }
}
