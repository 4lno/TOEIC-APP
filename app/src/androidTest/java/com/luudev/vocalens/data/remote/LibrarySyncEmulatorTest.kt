package com.luudev.vocalens.data.remote

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Source
import com.luudev.vocalens.data.local.database.LibrarySyncSchema
import com.luudev.vocalens.data.local.database.VocabLensDatabase
import com.luudev.vocalens.data.local.entity.*
import com.luudev.vocalens.data.repository.FirebaseLibrarySyncRepository
import com.luudev.vocalens.data.repository.LocalFlashcardRepositoryImpl
import com.luudev.vocalens.domain.model.FlashcardRating
import com.luudev.vocalens.domain.model.FlashcardReview
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID
import java.time.LocalDate
import java.time.ZoneId

/** Explicit demo Firebase apps; this test cannot address the production project. */
class LibrarySyncEmulatorTest {
    @Test fun restoresWordsCollectionsAndMembershipsAcrossDevicesThenPropagatesRenameAndDeletion() = runBlocking {
        withDevices { (uid, cloud, a, b) ->
            var activeUid: String? = uid
            val repoA = FirebaseLibrarySyncRepository(a, cloud, { activeUid })
            val repoB = FirebaseLibrarySyncRepository(b, cloud, { uid })
            // Simulate pre-sync legacy data with no outbox entries and a nullable category.
            a.librarySyncDao().saveCursor(LibrarySyncCursor(uid, "control", importing = true))
            a.vocabularyDao().saveWord(uid, VocabularyEntity("fish", "fish", "/fɪʃ/", "cá", createdAt = 1), 1)
            repeat(101) { index ->
                a.vocabularyDao().saveWord(uid, VocabularyEntity("word-$index", "word $index", "", "nghĩa $index", createdAt = 1), 1)
            }
            a.collectionDao().create(CollectionEntity(uid, "animals", "Animals", createdAt = 1, updatedAt = 1))
            a.collectionDao().addItem(CollectionItemEntity(uid, "animals", "fish", 1))
            a.librarySyncDao().saveCursor(LibrarySyncCursor(uid, "control"))
            assertTrue(a.librarySyncDao().pending(uid).isEmpty())
            repoA.synchronize(uid)
            repoB.synchronize(uid)
            assertEquals(102, b.vocabularyDao().observeWords(uid).first().size)
            assertEquals("cá", b.vocabularyDao().observeWords(uid).first().single { it.vocabularyId == "fish" }.meaningVi)
            assertEquals("fish", b.collectionDao().observeWords(uid, "animals").first().single().english)
            assertTrue(b.librarySyncDao().pending(uid).isEmpty())
            b.collectionDao().update(uid, "animals", "Sea animals", "", 2)
            repoB.synchronize(uid)
            repoA.synchronize(uid)
            assertEquals("Sea animals", a.collectionDao().observeCollections(uid).first().single().name)
            a.collectionDao().update(uid, "animals", "Offline edit A", "", 3)
            b.collectionDao().update(uid, "animals", "Offline edit B", "", 4)
            repoB.synchronize(uid)
            repoA.synchronize(uid)
            repoB.synchronize(uid)
            assertEquals("Offline edit A", b.collectionDao().observeCollections(uid).first().single().name)
            activeUid = "different-account"
            try {
                repoA.synchronize(uid)
                fail("A switched account must not synchronize the previous library")
            } catch (_: IllegalStateException) { }
            activeUid = uid
            a.vocabularyDao().deleteWord(uid, "fish")
            a.collectionDao().delete(uid, "animals")
            repoA.synchronize(uid)
            repoB.synchronize(uid)
            assertFalse(b.vocabularyDao().observeWords(uid).first().any { it.vocabularyId == "fish" })
            assertTrue(b.collectionDao().observeCollections(uid).first().isEmpty())
            assertTrue(b.librarySyncDao().pending(uid).isEmpty())
            repoB.synchronize(uid)
            assertEquals(101, b.vocabularyDao().observeWords(uid).first().size)
            assertTrue(cloud.collection("users").document(uid).collection("vocabulary").document("fish").get().await().getBoolean("deleted")!!)
        }
    }

    @Test fun schedulesRestoreAndNewerReviewWinsWhenOfflineDeviceSyncsLate() = runBlocking {
        withDevices { (uid, cloud, a, b) ->
            val repoA = FirebaseLibrarySyncRepository(a, cloud, { uid })
            val repoB = FirebaseLibrarySyncRepository(b, cloud, { uid })
            val word = VocabularyEntity("fish", "fish", "", "fish", createdAt = 1)
            val zone = ZoneId.systemDefault()
            val firstDay = LocalDate.now(zone).minusDays(10)
            fun time(day: Long) = firstDay.plusDays(day).atTime(9, 0).atZone(zone).toInstant().toEpochMilli()
            suspend fun rate(db: VocabLensDatabase, id: String, at: Long, rating: FlashcardRating) {
                val flashcards = LocalFlashcardRepositoryImpl(db)
                flashcards.start(uid, id, at)
                flashcards.review(uid, FlashcardReview(id, word.vocabularyId, rating, at + 10, 10, 10, completed = true))
            }
            suspend fun schedule(db: VocabLensDatabase) = db.vocabularyDao().reviewProgress(uid, word.vocabularyId)?.schedule

            // Model an upgrade from an already synchronized library with a local v4 schedule.
            a.vocabularyDao().saveWord(uid, word, 1)
            repoA.synchronize(uid)
            val control = checkNotNull(a.librarySyncDao().cursor(uid, "control"))
            a.librarySyncDao().saveCursor(control.copy(importing = true))
            rate(a, "first", time(0), FlashcardRating.EASY)
            a.librarySyncDao().saveCursor(control)
            a.librarySyncDao().saveCursor(LibrarySyncCursor(uid, "reviewSchedulesSeed"))
            assertTrue(a.librarySyncDao().pending(uid).isEmpty())
            repoA.synchronize(uid)
            repoB.synchronize(uid)
            val original = checkNotNull(schedule(a))
            assertEquals(original, schedule(b))
            assertTrue(b.studyDao().observeReviews(uid).first().isEmpty())
            assertEquals(listOf("fish"), LocalFlashcardRepositoryImpl(b).observeDueWords(uid).first().map { it.id })

            rate(b, "same-day", time(0) + 1000, FlashcardRating.EASY)
            assertEquals(original, schedule(b))
            assertEquals(listOf("reviewStatuses"), b.librarySyncDao().pending(uid).map { it.stream })

            cloud.disableNetwork().await()
            try {
                rate(a, "older-offline", time(1), FlashcardRating.GOOD)
                assertEquals(7, schedule(a)?.intervalDays)
                try {
                    repoA.synchronize(uid)
                    fail("An offline sync must not acknowledge the queued review")
                } catch (_: FirebaseFirestoreException) { }
                assertTrue(a.librarySyncDao().dirty(uid, "reviewSchedules", "fish"))
            } finally {
                cloud.enableNetwork().await()
            }
            rate(b, "newer", time(2), FlashcardRating.EASY)
            repoB.synchronize(uid)
            repoA.synchronize(uid)
            assertEquals(14, schedule(b)?.intervalDays)
            assertEquals(schedule(b), schedule(a))
            assertTrue(a.librarySyncDao().pending(uid).isEmpty())
            assertTrue(b.librarySyncDao().pending(uid).isEmpty())

            rate(b, "before-deletion", time(3), FlashcardRating.GOOD)
            a.vocabularyDao().deleteWord(uid, "fish")
            repoA.synchronize(uid)
            a.vocabularyDao().saveWord(uid, word, time(4))
            repoA.synchronize(uid)
            repoB.synchronize(uid)
            assertEquals(time(4), b.vocabularyDao().reviewProgress(uid, "fish")?.savedAt)
            assertNull(schedule(b))
            val cloudSchedule = cloud.collection("users").document(uid).collection("reviewSchedules").document("fish")
            assertTrue(cloudSchedule.get(Source.SERVER).await().getBoolean("deleted") == true)
            assertTrue(b.librarySyncDao().pending(uid).isEmpty())
        }
    }

    @Test fun masterySyncsWithoutScheduleChangesAndRestoresAfterResave() = runBlocking {
        withDevices { (uid, cloud, a, b) ->
            val repoA = FirebaseLibrarySyncRepository(a, cloud, { uid })
            val repoB = FirebaseLibrarySyncRepository(b, cloud, { uid })
            val word = VocabularyEntity("fish", "fish", "", "cá", createdAt = 1)
            val at = LocalDate.now().atTime(9, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            suspend fun rate(db: VocabLensDatabase, id: String, offset: Long, rating: FlashcardRating) {
                val flashcards = LocalFlashcardRepositoryImpl(db)
                flashcards.start(uid, id, at + offset)
                flashcards.review(uid, FlashcardReview(id, word.vocabularyId, rating, at + offset + 1, 1, 1, completed = true))
            }
            suspend fun mastered(db: VocabLensDatabase) = db.statisticsDao().observeLibrary(uid).first().mastered

            a.vocabularyDao().saveWord(uid, word, 1)
            rate(a, "first", 10, FlashcardRating.HARD)
            repoA.synchronize(uid)
            repoB.synchronize(uid)
            val schedule = checkNotNull(b.vocabularyDao().reviewProgress(uid, word.vocabularyId)?.schedule)
            assertEquals(0, mastered(b))

            rate(a, "same-day", 20, FlashcardRating.GOOD)
            repoA.synchronize(uid)
            repoB.synchronize(uid)
            assertEquals(1, mastered(b))
            assertEquals(schedule, b.vocabularyDao().reviewProgress(uid, word.vocabularyId)?.schedule)
            assertTrue(b.studyDao().observeReviews(uid).first().isEmpty())

            rate(a, "delayed", 30, FlashcardRating.EASY)
            rate(b, "newer", 40, FlashcardRating.AGAIN)
            repoB.synchronize(uid)
            repoA.synchronize(uid)
            assertEquals(0, mastered(a))
            assertEquals(0, mastered(b))

            rate(a, "remembered", 50, FlashcardRating.EASY)
            repoA.synchronize(uid)
            repoB.synchronize(uid)
            b.vocabularyDao().deleteWord(uid, word.vocabularyId)
            repoB.synchronize(uid)
            b.vocabularyDao().saveWord(uid, word, at + 60)
            repoB.synchronize(uid)
            assertEquals(1, mastered(b))
            assertNull(b.vocabularyDao().reviewProgress(uid, word.vocabularyId)?.schedule)
        }
    }

    private data class Devices(val uid: String, val cloud: FirebaseFirestore, val a: VocabLensDatabase, val b: VocabLensDatabase)

    private suspend fun withDevices(test: suspend (Devices) -> Unit) = withTimeout(90_000) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val options = FirebaseOptions.Builder().setApplicationId("1:123:android:test")
            .setApiKey("demo-key").setProjectId("demo-vocablens").build()
        val app = FirebaseApp.initializeApp(context, options, "library-${UUID.randomUUID()}")!!
        val auth = FirebaseAuth.getInstance(app).apply { useEmulator("10.0.2.2", 9099) }
        val cloud = FirebaseFirestore.getInstance(app).apply { useEmulator("10.0.2.2", 8080) }
        val a = Room.inMemoryDatabaseBuilder(context, VocabLensDatabase::class.java).addCallback(LibrarySyncSchema).build()
        val b = Room.inMemoryDatabaseBuilder(context, VocabLensDatabase::class.java).addCallback(LibrarySyncSchema).build()
        try {
            val user = auth.signInAnonymously().await().user!!
            val uid = user.uid
            for (db in listOf(a, b)) db.userDao().synchronize(UserEntity(uid, "local@example.com", "Test", createdAt = 1, updatedAt = 1))
            test(Devices(uid, cloud, a, b))
        } finally {
            auth.currentUser?.delete()?.await()
            a.close(); b.close()
            cloud.terminate().await()
            app.delete()
        }
    }
}
