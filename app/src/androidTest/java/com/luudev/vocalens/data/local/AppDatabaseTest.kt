package com.luudev.vocalens.data.local

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.luudev.vocalens.data.local.database.LibrarySyncSchema
import com.luudev.vocalens.data.local.database.VocabLensDatabase
import com.luudev.vocalens.data.local.entity.*
import com.luudev.vocalens.data.repository.*
import com.luudev.vocalens.domain.model.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.ZoneId

@RunWith(AndroidJUnit4::class)
class AppDatabaseTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var db: VocabLensDatabase
    private val word = VocabularyWord("book", "Book", "/bʊk/", "Quyển sách", VocabularyCategory.Objects)
    @Before fun setUp() = runBlocking {
        db = Room.inMemoryDatabaseBuilder(context, VocabLensDatabase::class.java).build()
        db.userDao().synchronize(UserEntity("A", "a@example.com", "An", createdAt = 1, updatedAt = 1))
        db.userDao().synchronize(UserEntity("B", "b@example.com", "Binh", createdAt = 1, updatedAt = 1))
    }
    @After fun tearDown() { db.close() }

    private suspend fun save(uid: String = "A") = LocalVocabularyRepositoryImpl(db.vocabularyDao()).saveWord(uid, word)
    private suspend fun mustFail(block: suspend () -> Unit) {
        var failed = false
        try { block() } catch (expected: Exception) { failed = true }
        assertTrue("Expected constraint or validation failure", failed)
    }
    private suspend fun start(uid: String = "A", id: String = "session", at: Long = 1000) =
        db.studyDao().start(StudySessionEntity(uid, id, sessionType = "VOCAB_REVIEW", startedAt = at))
    private fun review(uid: String = "A", id: String = "review") = VocabularyReviewEntity(
        uid, id, "session", "book", "QUIZ", isCorrect = true, reviewedAt = 1500)

    @Test fun schemaContainsLearningAndXpOutboxTablesAndRealForeignKeys() = runBlocking {
        val tables = mutableSetOf<String>()
        db.openHelper.readableDatabase.query("SELECT name FROM sqlite_master WHERE type='table'").use {
            while (it.moveToNext()) tables.add(it.getString(0))
        }
        assertTrue(tables.containsAll(setOf("users", "user_settings", "vocabulary", "user_vocabulary", "collections",
            "collection_items", "lessons", "user_lesson_progress", "study_sessions", "vocabulary_reviews", "xp_sync")))
        mustFail { save("unknown") }
    }

    @Test fun savedWordsAndCollectionsAreIsolatedAndDeletionCascadesOnlyLinks() = runBlocking {
        save("A"); save("B")
        val collections = db.collectionDao()
        collections.save(CollectionEntity("A", "toeic", "TOEIC", createdAt = 1, updatedAt = 1))
        collections.addItem(CollectionItemEntity("A", "toeic", "book", 2))
        collections.addItem(CollectionItemEntity("A", "toeic", "book", 3))
        assertEquals(1, collections.observeWords("A", "toeic").first().size)
        mustFail { collections.addItem(CollectionItemEntity("B", "toeic", "book", 4)) }
        collections.delete("A", "toeic")
        assertEquals(1, db.vocabularyDao().observeWords("A").first().size)
        collections.save(CollectionEntity("A", "new", "New", createdAt = 1, updatedAt = 1))
        collections.addItem(CollectionItemEntity("A", "new", "book", 2))
        db.vocabularyDao().deleteWord("A", "book")
        assertTrue(collections.observeWords("A", "new").first().isEmpty())
        assertEquals(1, db.vocabularyDao().observeWords("B").first().size)
    }

    @Test fun collectionCrudCountsAndMembershipRollbackAreAccountScoped() = runBlocking {
        save("A"); save("B")
        val repository = LocalCollectionRepositoryImpl(db.collectionDao())
        repository.create("A", "Travel", "Words for trips")
        val id = repository.observeCollections("A").first().single().id
        assertTrue(repository.observeCollections("B").first().isEmpty())
        repository.update("A", id, "TOEIC", "Updated description")
        assertEquals("TOEIC", repository.observeCollections("A").first().single().name)
        mustFail { repository.update("B", id, "Wrong owner", "") }
        repository.setWords("A", id, setOf("book"))
        assertEquals(1, repository.observeCollections("A").first().single().wordCount)
        mustFail { repository.setWords("A", id, setOf("book", "missing")) }
        assertEquals(1, repository.observeWords("A", id).first().size)
        mustFail { repository.setWords("B", id, setOf("book")) }
        repository.removeWord("A", id, "book")
        assertEquals(0, repository.observeCollections("A").first().single().wordCount)
        repository.setWords("A", id, setOf("book"))
        repository.setWords("A", id, emptySet())
        assertTrue(repository.observeWords("A", id).first().isEmpty())
        repository.setWords("A", id, setOf("book"))
        repository.delete("A", id)
        mustFail { repository.update("A", id, "Cannot recreate", "") }
        assertTrue(repository.observeCollections("A").first().isEmpty())
        assertEquals(1, db.vocabularyDao().observeWords("A").first().size)
        assertEquals(1, db.vocabularyDao().observeWords("B").first().size)
    }

    @Test fun reviewAndXpRetriesAreIdempotentAndHistorySurvivesUnsave() = runBlocking {
        save(); start()
        db.studyDao().recordReview(review())
        db.studyDao().recordReview(review())
        assertEquals(1, db.studyDao().observeReviews("A").first().size)
        mustFail { db.vocabularyDao().deleteWord("A", "book") }
        db.studyDao().finish("A", "session", "COMPLETED", 2000, 1000, 5)
        db.studyDao().finish("A", "session", "COMPLETED", 2000, 1000, 5)
        db.studyDao().recordReview(review())
        mustFail { db.studyDao().recordReview(review().copy(isCorrect = false)) }
        assertEquals(5, db.studyDao().session("A", "session")!!.earnedXp)
        db.vocabularyDao().deleteWord("A", "book")
        assertEquals(1, db.studyDao().observeReviews("A").first().size)
        save()
        db.openHelper.readableDatabase.query("SELECT reviewCount, correctCount FROM user_vocabulary WHERE userId='A'").use {
            assertTrue(it.moveToFirst()); assertEquals(1, it.getInt(0)); assertEquals(1, it.getInt(1))
        }
    }

    @Test fun invalidOrCrossAccountReviewDoesNotWriteOrIncrementCounters() = runBlocking {
        save(); start()
        mustFail { db.studyDao().recordReview(review("B")) }
        mustFail { db.studyDao().recordReview(review().copy(reviewMode = "SELF_RATED", rating = "GOOD")) }
        mustFail { db.studyDao().recordReview(review().copy(reviewedAt = 999)) }
        db.studyDao().recordReview(review().copy(reviewMode = "SELF_RATED", rating = "GOOD", isCorrect = null))
        assertNull(db.studyDao().observeReviews("A").first().single().isCorrect)
        assertTrue(db.studyDao().observeReviews("B").first().isEmpty())
    }

    @Test fun flashcardCompletionAndRetrySaveOneReviewAndAwardXpOnce() = runBlocking {
        save()
        val repository = LocalFlashcardRepositoryImpl(db)
        repository.start("A", "flash", 1000)
        val event = FlashcardReview("flash", "book", FlashcardRating.GOOD, 2000, 1000, 1000, true)
        repository.review("A", event)
        repository.review("A", event)
        assertEquals(1, db.studyDao().observeReviews("A").first().size)
        assertEquals("SELF_RATED", db.studyDao().observeReviews("A").first().single().reviewMode)
        val session = db.studyDao().session("A", "flash")!!
        assertEquals("COMPLETED", session.status)
        assertEquals(5, session.earnedXp)
        assertEquals(listOf("flash"), db.xpSyncDao().pending("A").map { it.sessionId })
        assertTrue(db.xpSyncDao().pending("B").isEmpty())
        db.xpSyncDao().mark("A", "flash", "SYNCED")
        repository.review("A", event)
        assertTrue(db.xpSyncDao().pending("A").isEmpty())
        val stats = LocalLearningStatistics(db.statisticsDao(), db.studyDao()).observe("A").first()
        assertEquals(5, stats.totalXp)
        assertEquals(0, LocalLearningStatistics(db.statisticsDao(), db.studyDao()).observe("B").first().totalXp)
    }

    @Test fun starterDeckReviewSavesWordAndProgressOnlyForTheLearner() = runBlocking {
        val starter = word.copy(id = "starter-book")
        val repository = LocalFlashcardRepositoryImpl(db)
        val vocabulary = db.vocabularyDao()
        repository.start("A", "starter", 1000)
        val event = FlashcardReview("starter", starter.id, FlashcardRating.GOOD,
            2000, 1000, 1000, completed = true, starterWord = starter)

        assertTrue(vocabulary.observeWords("A").first().isEmpty())
        mustFail { repository.review("A", event.copy(reviewedAt = 999)) }
        assertTrue(vocabulary.observeWords("A").first().isEmpty())
        repository.review("A", event)
        repository.review("A", event)

        assertEquals(starter.id, vocabulary.observeWords("A").first().single().vocabularyId)
        assertEquals(1, db.studyDao().sessionReviewCount("A", "starter"))
        assertEquals(1, db.statisticsDao().observeLibrary("A").first().mastered)
        assertNotNull(vocabulary.reviewProgress("A", starter.id)?.nextReviewAt)
        assertTrue(vocabulary.observeWords("B").first().isEmpty())
        vocabulary.deleteWord("A", starter.id)
        repository.review("A", event)
        assertTrue(vocabulary.observeWords("A").first().isEmpty())
    }

    @Test fun flashcardXpUsesPersistedSessionReviewsRegardlessOfRating() = runBlocking {
        save()
        LocalVocabularyRepositoryImpl(db.vocabularyDao()).saveWord("A", word.copy(id = "phone"))
        val repository = LocalFlashcardRepositoryImpl(db)
        repository.start("A", "flash", 1000)
        val first = FlashcardReview("flash", "book", FlashcardRating.AGAIN, 1500, 500, 500, false)
        repository.review("A", first)
        repository.review("A", first)
        assertEquals(0, db.studyDao().session("A", "flash")!!.earnedXp)
        val last = FlashcardReview("flash", "phone", FlashcardRating.HARD, 2000, 500, 1000, true)
        repository.review("A", last)
        repository.review("A", last)
        assertEquals(2, db.studyDao().sessionReviewCount("A", "flash"))
        assertEquals(10, db.studyDao().session("A", "flash")!!.earnedXp)

        repository.start("A", "next", 3000)
        repository.review("A", first.copy(sessionId = "next", reviewedAt = 3500, completed = true))
        assertEquals(5, db.studyDao().session("A", "next")!!.earnedXp)
        assertEquals(15, LocalLearningStatistics(db.statisticsDao(), db.studyDao()).observe("A").first().totalXp)
    }

    @Test fun latestFlashcardRatingUpdatesMasteryAndSurvivesResavingTheWord() = runBlocking {
        save("A"); save("B")
        val flashcards = LocalFlashcardRepositoryImpl(db)
        suspend fun rate(at: Long, rating: FlashcardRating) {
            val id = "flash-$at"
            flashcards.start("A", id, at - 1)
            flashcards.review("A", FlashcardReview(id, "book", rating, at, 1, 1, completed = true))
        }
        suspend fun mastered(uid: String = "A") = db.statisticsDao().observeLibrary(uid).first().mastered

        rate(1000, FlashcardRating.GOOD)
        assertEquals(1, mastered())
        assertEquals(0, mastered("B"))
        val firstDeadline = requireNotNull(db.vocabularyDao().reviewProgress("A", "book")?.nextReviewAt)
        assertEquals(listOf("book"), db.vocabularyDao().observeDueWords("A", firstDeadline + 1).first().map { it.vocabularyId })

        rate(2000, FlashcardRating.HARD)
        assertEquals(0, mastered())
        val schedule = db.vocabularyDao().reviewProgress("A", "book")?.schedule
        rate(3000, FlashcardRating.EASY)
        assertEquals(1, mastered())
        assertEquals(schedule, db.vocabularyDao().reviewProgress("A", "book")?.schedule)
        db.vocabularyDao().deleteWord("A", "book")
        save()
        assertEquals(1, mastered())

        rate(4000, FlashcardRating.AGAIN)
        assertEquals(0, mastered())
        db.vocabularyDao().deleteWord("A", "book")
        save()
        assertEquals(0, mastered())
        db.openHelper.readableDatabase.query("SELECT learningStatus FROM user_vocabulary WHERE userId = 'A' AND vocabularyId = 'book'").use {
            assertTrue(it.moveToFirst())
            assertEquals("LEARNING", it.getString(0))
        }
    }

    @Test fun existingRatingsAreRestoredOnceAndQueuedForSync() = runBlocking {
        save(); start()
        db.studyDao().recordReview(review().copy(reviewMode = "SELF_RATED", rating = "GOOD", isCorrect = null))
        db.vocabularyDao().applyLearningStatus("A", "book", "LEARNING")
        LibrarySyncSchema.onOpen(db.openHelper.writableDatabase)
        assertEquals(1, db.statisticsDao().observeLibrary("A").first().mastered)
        val event = db.librarySyncDao().pending("A").single()
        assertEquals("reviewStatuses", event.stream)
        db.librarySyncDao().acknowledge("A", event.stream, event.documentId, event.parentId, event.sequence)
        LibrarySyncSchema.onOpen(db.openHelper.writableDatabase)
        assertTrue(db.librarySyncDao().pending("A").isEmpty())
    }

    @Test fun studyStatisticsDeduplicateDailyWordsAndTrackRatingsAndDueBoundaries() = runBlocking {
        save("A"); save("B")
        val vocabulary = db.vocabularyDao()
        val study = db.studyDao()
        val library = LocalVocabularyRepositoryImpl(vocabulary)
        library.saveWord("A", word.copy(id = "cup", english = "Cup"))
        library.saveWord("A", word.copy(id = "fish", english = "Fish"))
        db.userDao().save("A", "An", 4, reminder = true, sound = true, now = 1)
        val date = LocalDate.of(2026, 3, 8)
        val today = StudyDay(date, ZoneId.of("America/New_York"))
        val days = MutableStateFlow(today)
        val repository = LocalStudyStatisticsRepositoryImpl(db.userDao(), study, vocabulary, days)
        suspend fun rate(at: Long, rating: FlashcardRating, duration: Long, uid: String = "A", wordId: String = "book") {
            val id = "flash-$at"
            start(uid, id, at)
            study.recordReview(VocabularyReviewEntity(uid, id, id, wordId, "SELF_RATED", rating.name, reviewedAt = at + 1))
            study.finish(uid, id, "COMPLETED", at + duration, duration, 5)
        }

        rate(today.startOf(date.minusDays(30)), FlashcardRating.EASY, 1000)
        rate(today.startOf(date.minusDays(7)), FlashcardRating.HARD, 1000)
        rate(today.startsAt - 120_000, FlashcardRating.GOOD, 60_000)
        rate(today.startsAt, FlashcardRating.AGAIN, 60_000)
        rate(today.startsAt + 120_000, FlashcardRating.HARD, 40_000)
        rate(today.startsAt + 240_000, FlashcardRating.EASY, 90_000, wordId = "cup")
        rate(today.startsAt, FlashcardRating.EASY, 60_000, uid = "B")
        val lesson = LessonEntity("lesson-stats", "Lesson", mediaType = "VIDEO", mediaUrl = "https://example.com/lesson.mp4",
            durationSeconds = 300, difficulty = "EASY", publishedAt = 1, updatedAt = 1)
        db.lessonDao().saveLesson(lesson)
        val lessonStart = today.startsAt + 360_000
        study.start(StudySessionEntity("A", "lesson-session", lessonId = lesson.lessonId, sessionType = "LESSON", startedAt = lessonStart))
        study.finish("A", "lesson-session", "COMPLETED", lessonStart + 300_000, 300_000, 0)

        vocabulary.saveReviewSchedule("A", "book", today.startsAt - 1, 1, today.startsAt - 120_000)
        vocabulary.saveReviewSchedule("A", "cup", today.startsAt, 1, today.startsAt - 120_000)
        vocabulary.saveReviewSchedule("A", "fish", today.endsAt, 1, today.startsAt)
        vocabulary.saveReviewSchedule("B", "book", today.startsAt, 1, today.startsAt - 120_000)

        val report = repository.observeStatistics("A").first()
        assertEquals(4, report.targetWords)
        assertEquals(2, report.reviewedToday)
        assertEquals(2, report.remainingWords)
        assertEquals(0.5f, report.progress, 0.001f)
        assertEquals(2, report.streakDays)
        assertEquals(3, report.flashcardMinutesToday)
        assertEquals(30, report.totalXp)
        assertEquals(2, report.dueWords)
        assertEquals(1, report.overdueWords)
        assertEquals(30, report.days.size)
        assertEquals(mapOf(FlashcardRating.AGAIN to 1, FlashcardRating.HARD to 1, FlashcardRating.EASY to 1), report.days.last().ratings)
        assertEquals(1, report.days.takeLast(7).sumOf { it.ratings[FlashcardRating.HARD] ?: 0 })
        assertEquals(2, report.days.sumOf { it.ratings[FlashcardRating.HARD] ?: 0 })
        assertEquals(1, report.days.sumOf { it.ratings[FlashcardRating.EASY] ?: 0 })

        days.value = StudyDay(date.plusDays(1), today.zone)
        val tomorrow = repository.observeStatistics("A").first()
        assertEquals(0, tomorrow.reviewedToday)
        assertEquals(3, tomorrow.dueWords)
        assertEquals(2, tomorrow.overdueWords)
    }

    @Test fun flashcardInvalidCompletionRollsBackReviewAndInterruptedSessionCanRestart() = runBlocking {
        save()
        val repository = LocalFlashcardRepositoryImpl(db)
        repository.start("A", "old", 1000)
        val event = FlashcardReview("old", "book", FlashcardRating.HARD, 2000, -1, 1000, true)
        mustFail { repository.review("A", event) }
        assertTrue(db.studyDao().observeReviews("A").first().isEmpty())
        assertEquals("ACTIVE", db.studyDao().session("A", "old")!!.status)
        repository.review("A", event.copy(completed = false, responseDurationMs = 1000))
        repository.start("A", "new", 3000)
        assertEquals("ABANDONED", db.studyDao().session("A", "old")!!.status)
        assertEquals(0, db.studyDao().session("A", "old")!!.earnedXp)
        assertEquals(1, db.studyDao().observeReviews("A").first().size)
        assertEquals("ACTIVE", db.studyDao().session("A", "new")!!.status)
        repository.abandon("A", "new", 4000, 1000)
        assertEquals("ABANDONED", db.studyDao().session("A", "new")!!.status)
        assertTrue(db.xpSyncDao().pending("A").isEmpty())
    }

    @Test fun sessionsRejectOverlapAndInvalidAccounting() = runBlocking {
        start()
        mustFail { start(id = "second", at = 2000) }
        mustFail { db.studyDao().finish("A", "session", "COMPLETED", 2000, 1001, 5) }
        mustFail { db.studyDao().finish("A", "session", "ABANDONED", 2000, 1000, 5) }
        db.studyDao().finish("A", "session", "ABANDONED", 2000, 1000, 0)
        mustFail { start(id = "backdated", at = 1500) }
        start(id = "next", at = 2000)
        assertEquals("ACTIVE", db.studyDao().session("A", "next")!!.status)
    }

    @Test fun lessonsHaveIndependentProgressAndCompletionSurvivesRewatch() = runBlocking {
        val lesson = LessonEntity("lesson", "Actual lesson", mediaType = "VIDEO", mediaUrl = "https://example.com/lesson.mp4",
            durationSeconds = 100, difficulty = "EASY", publishedAt = 1, updatedAt = 1)
        db.lessonDao().saveLesson(lesson)
        db.lessonDao().saveProgress(UserLessonProgressEntity("A", "lesson", "IN_PROGRESS", 80, updatedAt = 2))
        assertEquals(80, db.lessonDao().observeLessons("A").first().single().lastPositionSeconds)
        assertNull(db.lessonDao().observeLessons("B").first().single().lastPositionSeconds)
        mustFail { db.lessonDao().saveProgress(UserLessonProgressEntity("A", "lesson", "IN_PROGRESS", 101, updatedAt = 3)) }
        db.lessonDao().saveProgress(UserLessonProgressEntity("A", "lesson", "COMPLETED", 100, completedAt = 4, updatedAt = 4))
        db.lessonDao().saveProgress(UserLessonProgressEntity("A", "lesson", "IN_PROGRESS", 5, updatedAt = 5))
        assertEquals("COMPLETED", db.lessonDao().observeLessons("A").first().single().status)
        val repo = LocalPracticeRepositoryImpl(db.lessonDao())
        assertEquals(1f, repo.observeLessons("A").first().single().progress, 0f)
        assertEquals(0f, repo.observeLessons("B").first().single().progress, 0f)
    }

    @Test fun unpublishedLessonsKeepPlaybackProgressForRepublishing() = runBlocking {
        val dao = db.lessonDao()
        val repository = LocalPracticeRepositoryImpl(dao)
        val lesson = LessonEntity("podcast", "Actual podcast", mediaType = "PODCAST", mediaUrl = "https://example.com/audio.m4a",
            durationSeconds = 100, difficulty = "EASY", publishedAt = 1, updatedAt = 1)
        dao.insertStarterLessons(listOf(lesson))
        repository.savePlayback("A", lesson.lessonId, 32_400, finished = false, at = 2)
        assertEquals(32_000L, repository.getPlayback("A", lesson.lessonId)?.resumePositionMs)
        assertEquals(0L, repository.getPlayback("B", lesson.lessonId)?.resumePositionMs)

        dao.replaceCatalog(emptyList())
        dao.insertStarterLessons(listOf(lesson))
        assertTrue(repository.observeLessons("A").first().isEmpty())
        assertNull(repository.getPlayback("A", lesson.lessonId))

        dao.replaceCatalog(listOf(lesson.copy(title = "Updated podcast")))
        assertEquals(32_000L, repository.getPlayback("A", lesson.lessonId)?.resumePositionMs)
        assertEquals("Updated podcast", repository.observeLessons("A").first().single().title)
        repository.savePlayback("A", lesson.lessonId, 99_900, finished = true, at = 3)
        assertEquals(0L, repository.getPlayback("A", lesson.lessonId)?.resumePositionMs)
        assertEquals(1f, repository.observeLessons("A").first().single().progress, 0f)
    }

    @Test fun profileAndDashboardStartAtZeroAndReflectOnlyOwnersActualData() = runBlocking {
        val stats = LocalLearningStatistics(db.statisticsDao(), db.studyDao())
        val profiles = LocalProfileRepositoryImpl(db.userDao(), stats)
        val dashboard = LocalDashboardRepositoryImpl(db.userDao(), stats)
        assertEquals(0, profiles.observeProfile("A").first().totalXp)
        assertEquals(0, dashboard.observeDashboard("A").first().studyMinutes)
        val now = System.currentTimeMillis()
        save(); start(at = now - 60_000)
        db.studyDao().recordReview(review().copy(reviewedAt = now - 1000))
        db.studyDao().finish("A", "session", "COMPLETED", now, 60_000, 5)
        assertEquals(5, profiles.observeProfile("A").first().totalXp)
        assertEquals(1, dashboard.observeDashboard("A").first().completedWords)
        assertEquals(1, dashboard.observeDashboard("A").first().studyMinutes)
        assertEquals(0, profiles.observeProfile("B").first().totalXp)
        val profile = profiles.observeProfile("A").first()
        profiles.saveProfile("A", profile.copy(fullName = "New name", dailyGoal = 50, soundEnabled = false, email = "fake@example.com"))
        db.userDao().synchronize(UserEntity("A", "updated@example.com", "Auth name", createdAt = now, updatedAt = now))
        val updated = profiles.observeProfile("A").first()
        assertEquals("New name", updated.fullName)
        assertEquals("updated@example.com", updated.email)
        assertEquals(50, updated.dailyGoal)
        assertFalse(updated.soundEnabled)
    }

    @Test fun dataPersistsAfterClosingAndReopeningFreshDatabase() = runBlocking {
        val name = "new-erd-persistence-test.db"
        context.deleteDatabase(name)
        var disk = Room.databaseBuilder(context, VocabLensDatabase::class.java, name).build()
        try {
            disk.userDao().synchronize(UserEntity("A", "a@example.com", "An", createdAt = 1, updatedAt = 1))
            LocalVocabularyRepositoryImpl(disk.vocabularyDao()).saveWord("A", word)
            disk.close()
            disk = Room.databaseBuilder(context, VocabLensDatabase::class.java, name).build()
            assertEquals(listOf(word), LocalVocabularyRepositoryImpl(disk.vocabularyDao()).observeSavedWords("A").first())
            assertTrue(disk.vocabularyDao().observeWords("B").first().isEmpty())
        } finally { disk.close(); context.deleteDatabase(name) }
    }
}
