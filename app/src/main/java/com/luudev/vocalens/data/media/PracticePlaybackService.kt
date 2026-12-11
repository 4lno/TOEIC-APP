package com.luudev.vocalens.data.media

import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import com.google.firebase.auth.FirebaseAuth
import com.luudev.vocalens.MainActivity
import com.luudev.vocalens.R
import com.luudev.vocalens.data.local.database.VocabLensDatabase
import com.luudev.vocalens.data.remote.FirebaseServices
import com.luudev.vocalens.data.repository.LocalPracticeRepositoryImpl
import com.luudev.vocalens.domain.model.PracticeMediaType
import com.luudev.vocalens.domain.repository.PracticeRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(UnstableApi::class)
class PracticePlaybackService : MediaSessionService() {
    private data class PlaybackKey(val userId: String, val lessonId: String)
    private data class Checkpoint(val key: PlaybackKey, val seconds: Long, val finished: Boolean, val at: Long)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val checkpoints = Channel<Checkpoint>(Channel.UNLIMITED)
    private lateinit var repository: PracticeRepository
    private lateinit var player: ExoPlayer
    private lateinit var session: MediaSession
    private var lastCheckpoint: Checkpoint? = null
    private var openRequest: Job? = null
    private val auth by lazy { FirebaseServices.auth() }
    private val authListener = FirebaseAuth.AuthStateListener { firebaseAuth ->
        val key = currentKey()
        if (key != null && firebaseAuth.currentUser?.uid != key.userId) {
            checkpoint()
            player.stop()
            player.clearMediaItems()
            stopSelf()
        }
    }

    override fun onCreate() {
        super.onCreate()
        repository = LocalPracticeRepositoryImpl(VocabLensDatabase.getInstance(applicationContext).lessonDao())
        player = ExoPlayer.Builder(this)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH).build(), true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()
        player.addListener(object : Player.Listener {
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (!playWhenReady) checkpoint()
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) checkpoint()
            }

            override fun onPositionDiscontinuity(old: Player.PositionInfo, new: Player.PositionInfo, reason: Int) {
                if (reason == Player.DISCONTINUITY_REASON_SEEK) checkpoint(allowZero = true)
            }
        })
        val sessionActivity = PendingIntent.getActivity(this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE)
        session = MediaSession.Builder(this, player).setSessionActivity(sessionActivity).setCallback(PlaybackCallback()).build()
        auth.addAuthStateListener(authListener)
        // Drain final checkpoints after service teardown, before this writer exits.
        CoroutineScope(Dispatchers.Main.immediate).launch {
            for (entry in checkpoints) {
                try {
                    repository.savePlayback(entry.key.userId, entry.key.lessonId, entry.seconds * 1000, entry.finished, entry.at)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    Log.w(TAG, "Could not save practice playback position", error)
                }
            }
        }
        scope.launch {
            while (true) {
                delay(5_000)
                if (player.isPlaying) checkpoint()
            }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session

    override fun onDestroy() {
        auth.removeAuthStateListener(authListener)
        checkpoint()
        checkpoints.close()
        scope.cancel()
        session.release()
        player.release()
        super.onDestroy()
    }

    private fun currentKey() = player.currentMediaItem?.localConfiguration?.tag as? PlaybackKey

    private fun checkpoint(allowZero: Boolean = false) {
        val key = currentKey() ?: return
        val finished = player.playbackState == Player.STATE_ENDED
        val seconds = player.currentPosition.coerceAtLeast(0) / 1000
        val previous = lastCheckpoint
        if (!finished && !allowZero && seconds == 0L && previous?.key != key) return
        if (previous?.key == key && previous.seconds == seconds && previous.finished == finished) return
        val entry = Checkpoint(key, seconds, finished, System.currentTimeMillis())
        if (checkpoints.trySend(entry).isSuccess) lastCheckpoint = entry
    }

    private inner class PlaybackCallback : MediaSession.Callback {
        override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
            val commands = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon()
            if (controller.packageName == packageName) commands.add(OPEN_LESSON)
            val playerCommands = MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS.buildUpon()
                .remove(Player.COMMAND_CHANGE_MEDIA_ITEMS)
                .remove(Player.COMMAND_SET_MEDIA_ITEM)
                .build()
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session, controller)
                .setAvailableSessionCommands(commands.build()).setAvailablePlayerCommands(playerCommands).build()
        }

        override fun onCustomCommand(
            session: MediaSession, controller: MediaSession.ControllerInfo, customCommand: SessionCommand, args: Bundle
        ): ListenableFuture<SessionResult> {
            if (customCommand != OPEN_LESSON || controller.packageName != packageName) {
                return Futures.immediateFuture(SessionResult(SessionResult.RESULT_ERROR_PERMISSION_DENIED))
            }
            val userId = auth.currentUser?.uid
            val lessonId = args.getString(LESSON_ID)
            if (userId == null || lessonId.isNullOrBlank()) {
                return Futures.immediateFuture(SessionResult(SessionResult.RESULT_ERROR_BAD_VALUE))
            }
            val result = SettableFuture.create<SessionResult>()
            openRequest?.cancel()
            val request = scope.launch {
                try {
                    val lesson = repository.getPlayback(userId, lessonId)
                    if (lesson == null || auth.currentUser?.uid != userId) {
                        result.set(SessionResult(SessionResult.RESULT_ERROR_BAD_VALUE))
                        return@launch
                    }
                    val key = PlaybackKey(userId, lesson.id)
                    if (currentKey() != key) {
                        checkpoint()
                        player.pause()
                        player.setPlaybackSpeed(1f)
                        val metadata = MediaMetadata.Builder().setTitle(lesson.title)
                            .setArtist(getString(R.string.app_name))
                            .setMediaType(if (lesson.mediaType == PracticeMediaType.Podcast)
                                MediaMetadata.MEDIA_TYPE_PODCAST_EPISODE else MediaMetadata.MEDIA_TYPE_VIDEO)
                            .build()
                        player.setMediaItem(MediaItem.Builder().setUri(lesson.mediaUrl).setMediaId(lesson.id)
                            .setMediaMetadata(metadata).setTag(key).build(), lesson.resumePositionMs)
                    }
                    if (player.playbackState == Player.STATE_IDLE) player.prepare()
                    result.set(SessionResult(SessionResult.RESULT_SUCCESS))
                } catch (error: CancellationException) {
                    result.cancel(false)
                    throw error
                } catch (error: Exception) {
                    Log.w(TAG, "Could not open practice lesson", error)
                    result.set(SessionResult(SessionResult.RESULT_ERROR_UNKNOWN))
                }
            }
            openRequest = request
            result.addListener({ if (result.isCancelled) request.cancel() }, mainExecutor)
            return result
        }
    }

    companion object {
        val OPEN_LESSON = SessionCommand("com.luudev.vocalens.OPEN_PRACTICE_LESSON", Bundle.EMPTY)
        const val LESSON_ID = "lessonId"
        private const val TAG = "PracticePlayback"
    }
}
