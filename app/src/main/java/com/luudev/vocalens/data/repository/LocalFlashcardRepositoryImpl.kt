package com.luudev.vocalens.data.repository

import androidx.room.withTransaction
import com.luudev.vocalens.data.local.database.VocabLensDatabase
import com.luudev.vocalens.data.local.entity.StudySessionEntity
import com.luudev.vocalens.data.local.entity.VocabularyReviewEntity
import com.luudev.vocalens.data.local.entity.XpSyncEntity
import com.luudev.vocalens.data.mapper.toDomain
import com.luudev.vocalens.data.sync.XpSyncScheduler
import com.luudev.vocalens.domain.model.FlashcardReview
import com.luudev.vocalens.domain.repository.FlashcardRepository
import com.luudev.vocalens.domain.usecase.CalculateFlashcardXp
import com.luudev.vocalens.domain.usecase.ScheduleFlashcardReview
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map

class LocalFlashcardRepositoryImpl(
    private val database: VocabLensDatabase,
    private val calculateFlashcardXp: CalculateFlashcardXp = CalculateFlashcardXp(),
    private val syncScheduler: XpSyncScheduler? = null
) : FlashcardRepository {
    private val study = database.studyDao()
    private val vocabulary = database.vocabularyDao()
    private val scheduleReview = ScheduleFlashcardReview()

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun observeDueWords(userId: String) = flow {
        while (true) {
            val now = Instant.now()
            val zone = ZoneId.systemDefault()
            val tomorrow = now.atZone(zone).toLocalDate().plusDays(1)
                .atStartOfDay(zone).toInstant().toEpochMilli()
            emit(tomorrow)
            delay((tomorrow - now.toEpochMilli()).coerceIn(1, 60_000))
        }
    }.distinctUntilChanged().flatMapLatest { before ->
        vocabulary.observeDueWords(userId, before).map { words -> words.map { it.toDomain() } }
    }

    override suspend fun start(userId: String, sessionId: String, startedAt: Long) = database.withTransaction {
        // Recover sessions interrupted by process death before opening a new deck.
        study.activeVocabularySessions(userId).filter { it.sessionId != sessionId }.forEach {
            study.finish(userId, it.sessionId, "ABANDONED", startedAt.coerceAtLeast(it.startedAt), 0, 0)
        }
        study.start(StudySessionEntity(userId, sessionId, sessionType = "VOCAB_REVIEW", startedAt = startedAt))
    }

    override suspend fun review(userId: String, review: FlashcardReview) {
        database.withTransaction {
            val progress = vocabulary.reviewProgress(userId, review.wordId)
            val recorded = study.recordReview(VocabularyReviewEntity(
                userId = userId, reviewId = "${review.sessionId}:${review.wordId}",
                sessionId = review.sessionId, vocabularyId = review.wordId,
                reviewMode = "SELF_RATED", rating = review.rating.name,
                responseDurationMs = review.responseDurationMs, reviewedAt = review.reviewedAt
            ))
            if (recorded) {
                val previous = checkNotNull(progress)
                val lastReview = listOfNotNull(previous.lastReviewedAt, previous.scheduleReviewedAt).maxOrNull()
                val schedule = scheduleReview(review.rating, previous.reviewIntervalDays, lastReview,
                    review.reviewedAt, ZoneId.systemDefault())
                if (schedule != null) {
                    vocabulary.saveReviewSchedule(userId, review.wordId, schedule.nextReviewAt, schedule.intervalDays,
                        schedule.reviewedAt)
                }
            }
            if (review.completed) {
                val session = requireNotNull(study.session(userId, review.sessionId))
                val earnedXp = calculateFlashcardXp(
                    reviewedCardCount = study.sessionReviewCount(userId, review.sessionId), completed = true)
                study.finish(userId, review.sessionId, "COMPLETED", review.reviewedAt,
                    review.activeDurationMs.coerceIn(0, review.reviewedAt - session.startedAt), earnedXp)
                if (session.status == "ACTIVE") {
                    database.xpSyncDao().enqueue(XpSyncEntity(userId, review.sessionId))
                }
            }
        }
        if (review.completed) {
            // The durable queue is already committed. Login/retry also schedules it if this fails.
            runCatching { syncScheduler?.enqueue(userId) }
        }
    }

    override suspend fun abandon(userId: String, sessionId: String, endedAt: Long, activeDurationMs: Long) {
        val session = requireNotNull(study.session(userId, sessionId))
        val end = endedAt.coerceAtLeast(session.startedAt)
        study.finish(userId, sessionId, "ABANDONED", end, activeDurationMs.coerceIn(0, end - session.startedAt), 0)
    }
}
