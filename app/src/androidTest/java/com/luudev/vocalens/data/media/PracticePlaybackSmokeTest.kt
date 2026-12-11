package com.luudev.vocalens.data.media

import android.content.ComponentName
import android.content.Context
import android.os.PowerManager
import androidx.annotation.OptIn
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.luudev.vocalens.BuildConfig
import com.luudev.vocalens.MainActivity
import com.luudev.vocalens.R
import com.luudev.vocalens.data.local.database.VocabLensDatabase
import com.luudev.vocalens.data.local.entity.UserEntity
import com.luudev.vocalens.data.remote.FirebaseServices
import com.luudev.vocalens.data.repository.FirestorePracticeCatalogRepository
import com.luudev.vocalens.data.repository.LocalPracticeRepositoryImpl
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

@OptIn(UnstableApi::class)
class PracticePlaybackSmokeTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun streamsBothLessonsAndResumesPodcastAfterScreenOff() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        assumeTrue(BuildConfig.FIREBASE_EMULATOR_HOST.isNotBlank())
        assumeTrue(InstrumentationRegistry.getArguments().getString("practiceMediaSmoke") == "true")
        val context = instrumentation.targetContext
        val auth = FirebaseServices.auth()
        val user = checkNotNull(auth.signInAnonymously().await().user)
        val db = VocabLensDatabase.getInstance(context)
        val now = System.currentTimeMillis()
        db.userDao().synchronize(UserEntity(user.uid, "${user.uid}@example.com", "Media test", createdAt = now, updatedAt = now))
        val repo = LocalPracticeRepositoryImpl(db.lessonDao())
        val podcast = "technical-jargon-for-developers"
        val video = "the-12-english-tenses"
        val power = context.getSystemService(PowerManager::class.java)
        val automation = instrumentation.uiAutomation
        try {
            FirestorePracticeCatalogRepository(db.lessonDao(), FirebaseServices.firestore(), context.assets).refresh()
            assertEquals("Technical Jargon or Diplomacy for Developers", repo.getPlayback(user.uid, podcast)?.title)
            assertEquals("The 12 English Tenses Explained", repo.getPlayback(user.uid, video)?.title)
            automation.executeShellCommand("input keyevent KEYCODE_WAKEUP").close()
            automation.executeShellCommand("wm dismiss-keyguard").close()
            ActivityScenario.launch(MainActivity::class.java).use {
                click(context, R.string.home_nav_practice)
                click(context, R.string.practice_podcast)
                click(context, R.string.practice_start)
                val controller = connect(context)
                try {
                    awaitLesson(controller, podcast)
                    withContext(Dispatchers.Main) {
                        controller.seekTo(30_000)
                        controller.setPlaybackSpeed(1.5f)
                    }
                    click(context, R.string.practice_play)
                    waitFor("Podcast plays after seeking") {
                        withContext(Dispatchers.Main) { controller.isPlaying && controller.currentPosition >= 31_000 }
                    }
                    assertEquals(1.5f, withContext(Dispatchers.Main) { controller.playbackParameters.speed }, 0f)
                    automation.executeShellCommand("input keyevent KEYCODE_SLEEP").close()
                    waitFor("Screen turns off") { !power.isInteractive }
                    val position = withContext(Dispatchers.Main) { controller.currentPosition }
                    waitFor("Podcast keeps playing with the screen off") {
                        withContext(Dispatchers.Main) { controller.isPlaying && controller.currentPosition >= position + 2_000 }
                    }
                    withContext(Dispatchers.Main) { controller.pause() }
                    waitFor("Podcast position is saved") { (repo.getPlayback(user.uid, podcast)?.resumePositionMs ?: 0L) >= position }
                    val savedPosition = checkNotNull(repo.getPlayback(user.uid, podcast)).resumePositionMs

                    automation.executeShellCommand("input keyevent KEYCODE_WAKEUP").close()
                    automation.executeShellCommand("wm dismiss-keyguard").close()
                    waitFor("Screen wakes up") { power.isInteractive }
                    back(context)
                    click(context, R.string.practice_video)
                    click(context, R.string.practice_start)
                    awaitLesson(controller, video)
                    click(context, R.string.practice_play)
                    waitFor("Video renders and plays") {
                        withContext(Dispatchers.Main) {
                            controller.isPlaying && controller.currentPosition >= 1_000 && controller.videoSize.width > 0
                        }
                    }
                    back(context)
                    waitFor("Video pauses on exit") { withContext(Dispatchers.Main) { !controller.playWhenReady } }
                    click(context, R.string.practice_podcast)
                    click(context, R.string.practice_start)
                    awaitLesson(controller, podcast)
                    assertEquals(savedPosition, withContext(Dispatchers.Main) { controller.currentPosition })
                } finally {
                    withContext(Dispatchers.Main) {
                        controller.pause()
                        controller.release()
                    }
                }
            }
        } finally {
            automation.executeShellCommand("input keyevent KEYCODE_WAKEUP").close()
            auth.signOut()
        }
    }

    private fun click(context: Context, text: Int) = compose.onNodeWithText(context.getString(text)).performClick()

    private fun back(context: Context) =
        compose.onNodeWithContentDescription(context.getString(R.string.practice_player_back)).performClick()

    private suspend fun connect(context: Context): MediaController {
        val connection = withContext(Dispatchers.Main) {
            val token = SessionToken(context, ComponentName(context, PracticePlaybackService::class.java))
            MediaController.Builder(context, token).buildAsync()
        }
        return connection.get(15, TimeUnit.SECONDS)
    }

    private suspend fun awaitLesson(controller: MediaController, id: String) {
        waitFor("$id is ready") {
            compose.waitForIdle()
            withContext(Dispatchers.Main) {
                check(controller.playerError == null) { controller.playerError.toString() }
                controller.currentMediaItem?.mediaId == id && controller.playbackState == Player.STATE_READY
            }
        }
    }

    private suspend fun waitFor(description: String, condition: suspend () -> Boolean) {
        val reached = withTimeoutOrNull(25_000) {
            while (!condition()) delay(200)
            true
        }
        assertTrue(description, reached == true)
    }
}
