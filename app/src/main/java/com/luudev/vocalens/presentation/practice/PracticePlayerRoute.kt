package com.luudev.vocalens.presentation.practice

import android.content.ComponentName
import android.content.pm.ActivityInfo
import android.os.Bundle
import android.view.View
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.annotation.OptIn
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionResult
import androidx.media3.session.SessionToken
import androidx.media3.ui.PlayerView
import com.google.common.util.concurrent.ListenableFuture
import com.luudev.vocalens.R
import com.luudev.vocalens.data.media.PracticePlaybackService
import com.luudev.vocalens.domain.model.PracticeLesson
import com.luudev.vocalens.domain.model.PracticeMediaType
import com.luudev.vocalens.presentation.components.AppGlyph
import com.luudev.vocalens.presentation.components.AppIcon
import com.luudev.vocalens.presentation.components.pondBackground
import com.luudev.vocalens.presentation.theme.KoiColors
import java.util.Locale
import java.util.concurrent.Executor
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine

@OptIn(UnstableApi::class)
@Composable
fun PracticePlayerRoute(lesson: PracticeLesson, onBack: () -> Unit) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val isVideo = lesson.mediaType == PracticeMediaType.Video
    var controller by remember { mutableStateOf<MediaController?>(null) }
    var requestError by remember { mutableStateOf(false) }
    var opened by remember(lesson.id) { mutableStateOf(false) }
    var retry by remember { mutableIntStateOf(0) }
    var reconnect by remember { mutableIntStateOf(0) }
    var activeLessonId by remember { mutableStateOf<String?>(null) }
    var position by remember(lesson.id) { mutableLongStateOf(0) }
    var duration by remember(lesson.id) { mutableLongStateOf(lesson.durationSeconds * 1000L) }
    var isSeekable by remember(lesson.id) { mutableStateOf(false) }
    var buffering by remember(lesson.id) { mutableStateOf(false) }
    var ended by remember(lesson.id) { mutableStateOf(false) }
    var playing by remember(lesson.id) { mutableStateOf(false) }
    var playerError by remember(lesson.id) { mutableStateOf(false) }
    var speed by remember(lesson.id) { mutableFloatStateOf(1f) }

    val connection = remember(context, reconnect) {
        val token = SessionToken(context, ComponentName(context, PracticePlaybackService::class.java))
        MediaController.Builder(context, token).buildAsync()
    }
    DisposableEffect(connection) { onDispose { MediaController.releaseFuture(connection) } }
    LaunchedEffect(connection) {
        try {
            controller = connection.awaitResult()
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            requestError = true
        }
    }

    LaunchedEffect(controller, lesson.id, retry) {
        val current = controller ?: return@LaunchedEffect
        opened = false
        requestError = false
        try {
            val args = Bundle().apply { putString(PracticePlaybackService.LESSON_ID, lesson.id) }
            val result = current.sendCustomCommand(PracticePlaybackService.OPEN_LESSON, args).awaitResult()
            opened = result.resultCode == SessionResult.RESULT_SUCCESS
            requestError = !opened
            if (opened && isVideo && !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) current.pause()
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            requestError = true
        }
    }

    val current = controller
    if (current != null) {
        DisposableEffect(current, lifecycle, lesson.id) {
            fun readPlayer() {
                activeLessonId = current.currentMediaItem?.mediaId
                if (activeLessonId != lesson.id) return
                position = current.currentPosition.coerceAtLeast(0)
                duration = current.duration.takeIf { it > 0 } ?: lesson.durationSeconds * 1000L
                isSeekable = current.isCurrentMediaItemSeekable
                playing = current.playWhenReady
                buffering = current.playbackState == Player.STATE_BUFFERING
                ended = current.playbackState == Player.STATE_ENDED
                playerError = current.playerError != null
                speed = current.playbackParameters.speed
            }
            val listener = object : Player.Listener {
                override fun onEvents(player: Player, events: Player.Events) = readPlayer()
            }
            val lifecycleObserver = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_STOP && isVideo && current.currentMediaItem?.mediaId == lesson.id) {
                    current.pause()
                }
            }
            current.addListener(listener)
            lifecycle.addObserver(lifecycleObserver)
            readPlayer()
            onDispose {
                current.removeListener(listener)
                lifecycle.removeObserver(lifecycleObserver)
            }
        }
        LaunchedEffect(current, opened) {
            while (opened) {
                if (current.currentMediaItem?.mediaId == lesson.id) position = current.currentPosition.coerceAtLeast(0)
                delay(300)
            }
        }
    }

    val activePlayer = current?.takeIf { opened && activeLessonId == lesson.id }
    val hasError = requestError || playerError
    var fullscreen by rememberSaveable(lesson.id) { mutableStateOf(false) }
    var fullscreenControlsVisible by remember { mutableStateOf(false) }
    val back = {
        if (fullscreen) {
            fullscreen = false
        } else {
            current?.takeIf { isVideo && it.currentMediaItem?.mediaId == lesson.id }?.pause()
            onBack()
        }
    }
    BackHandler(onBack = back)
    if (fullscreen) FullscreenWindow()

    val retryPlayback: () -> Unit = {
        playerError = false
        requestError = false
        if (activePlayer != null) activePlayer.prepare()
        else if (controller == null) reconnect++ else retry++
    }
    var speedMenu by remember { mutableStateOf(false) }
    var seekPreview by remember(lesson.id) { mutableStateOf<Float?>(null) }
    val scrollState = rememberScrollState()

    val screen = if (fullscreen) Modifier.fillMaxSize().background(Color.Black)
        else Modifier.fillMaxSize().pondBackground().windowInsetsPadding(WindowInsets.safeDrawing).verticalScroll(scrollState)
    val content = if (fullscreen) Modifier.fillMaxSize() else Modifier.widthIn(max = 680.dp).fillMaxWidth().padding(16.dp)
    Column(screen, horizontalAlignment = Alignment.CenterHorizontally) {
        Column(content, verticalArrangement = Arrangement.spacedBy(12.dp)) playerContent@{
            if (!fullscreen) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = back) {
                        AppIcon(AppGlyph.Back, KoiColors.Ink, description = stringResource(R.string.practice_player_back))
                    }
                    Text(lesson.title, style = MaterialTheme.typography.titleLarge, color = KoiColors.Ink)
                }
                Text(lesson.category, style = MaterialTheme.typography.bodyMedium, color = KoiColors.DeepWater)
            }
            if (isVideo) {
                val videoFrame = if (fullscreen) Modifier.fillMaxSize()
                    .windowInsetsPadding(WindowInsets.displayCutout.union(WindowInsets.captionBar))
                else Modifier.fillMaxWidth().aspectRatio(16f / 9f)
                Box(videoFrame.background(Color.Black)) {
                    AndroidView(
                        factory = { viewContext ->
                            PlayerView(viewContext).apply {
                                useController = false
                                setShowPreviousButton(false)
                                setShowNextButton(false)
                                setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { visibility ->
                                    fullscreenControlsVisible = visibility == View.VISIBLE
                                })
                            }
                        },
                        update = { view ->
                            view.player = activePlayer
                            view.keepScreenOn = fullscreen && activePlayer != null && playing && !ended
                            if (view.useController != fullscreen) {
                                view.useController = fullscreen
                                view.setShowBuffering(if (fullscreen) PlayerView.SHOW_BUFFERING_ALWAYS else PlayerView.SHOW_BUFFERING_NEVER)
                                if (fullscreen) view.showController()
                            }
                        },
                        onRelease = { it.player = null },
                        modifier = Modifier.matchParentSize()
                    )
                    if (activePlayer != null && !hasError && (!fullscreen || fullscreenControlsVisible)) {
                        FilledIconButton(
                            onClick = { fullscreen = !fullscreen },
                            modifier = Modifier.align(if (fullscreen) Alignment.TopEnd else Alignment.BottomEnd).padding(8.dp),
                            colors = IconButtonDefaults.filledIconButtonColors(containerColor = Color.Black.copy(alpha = 0.65f))
                        ) {
                            AppIcon(if (fullscreen) AppGlyph.Close else AppGlyph.Expand, Color.White,
                                description = stringResource(if (fullscreen) R.string.practice_exit_fullscreen else R.string.practice_fullscreen))
                        }
                    }
                    if (fullscreen && hasError) {
                        Surface(Modifier.align(Alignment.Center).padding(16.dp), color = Color.Black.copy(alpha = 0.85f),
                            contentColor = Color.White, shape = MaterialTheme.shapes.medium) {
                            Column(Modifier.padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(stringResource(R.string.practice_player_error))
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(onClick = retryPlayback) { Text(stringResource(R.string.practice_retry)) }
                                    TextButton(onClick = back, colors = ButtonDefaults.textButtonColors(contentColor = Color.White)) {
                                        Text(stringResource(R.string.practice_exit_fullscreen))
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                Image(painterResource(artwork(lesson.artworkKey)), contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(18.dp)))
            }
            if (fullscreen) return@playerContent

            if (hasError) {
                Text(stringResource(R.string.practice_player_error), color = MaterialTheme.colorScheme.error)
                TextButton(onClick = retryPlayback) { Text(stringResource(R.string.practice_retry)) }
            } else if (!opened || buffering) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            val max = duration.coerceAtLeast(1).toFloat()
            Slider(
                value = (seekPreview ?: position.toFloat()).coerceIn(0f, max),
                onValueChange = { seekPreview = it },
                onValueChangeFinished = {
                    seekPreview?.let { activePlayer?.seekTo(it.toLong()) }
                    seekPreview = null
                },
                valueRange = 0f..max,
                enabled = activePlayer != null && isSeekable && !hasError
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(playTime(seekPreview?.toLong() ?: position), color = KoiColors.Muted)
                Text(playTime(duration), color = KoiColors.Muted)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically) {
                Button(
                    onClick = {
                        if (playing && !ended) activePlayer?.pause()
                        else {
                            if (ended) activePlayer?.seekTo(0)
                            activePlayer?.play()
                        }
                    },
                    enabled = activePlayer != null && !hasError
                ) {
                    Text(stringResource(if (playing && !ended) R.string.practice_pause else R.string.practice_play))
                }
                Box {
                    OutlinedButton(onClick = { speedMenu = true }, enabled = activePlayer != null && !hasError) {
                        Text(stringResource(R.string.practice_speed, speed.toString()))
                    }
                    DropdownMenu(expanded = speedMenu, onDismissRequest = { speedMenu = false }) {
                        for (rate in listOf(0.75f, 1f, 1.25f, 1.5f, 2f)) {
                            DropdownMenuItem(text = { Text("$rate×") }, onClick = {
                                activePlayer?.setPlaybackSpeed(rate)
                                speedMenu = false
                            })
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FullscreenWindow() {
    val activity = LocalActivity.current ?: return
    DisposableEffect(activity) {
        val window = activity.window
        val insets = WindowCompat.getInsetsController(window, window.decorView)
        val previousOrientation = activity.requestedOrientation
        val previousBehavior = insets.systemBarsBehavior
        insets.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        insets.hide(WindowInsetsCompat.Type.systemBars())
        activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        onDispose {
            activity.requestedOrientation = previousOrientation
            insets.systemBarsBehavior = previousBehavior
            insets.show(WindowInsetsCompat.Type.systemBars())
        }
    }
}

private fun playTime(ms: Long): String {
    val seconds = ms.coerceAtLeast(0) / 1000
    return if (seconds >= 3600) String.format(Locale.ROOT, "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
        else String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60)
}

private suspend fun <T> ListenableFuture<T>.awaitResult(): T = suspendCancellableCoroutine { continuation ->
    addListener({
        try {
            continuation.resume(get())
        } catch (error: Exception) {
            continuation.resumeWithException(error)
        }
    }, Executor { it.run() })
    continuation.invokeOnCancellation { cancel(false) }
}
