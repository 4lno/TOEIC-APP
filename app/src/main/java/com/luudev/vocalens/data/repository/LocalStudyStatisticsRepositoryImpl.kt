package com.luudev.vocalens.data.repository

import com.luudev.vocalens.data.local.StudyDay
import com.luudev.vocalens.data.local.dao.StudyDao
import com.luudev.vocalens.data.local.dao.UserDao
import com.luudev.vocalens.data.local.dao.VocabularyDao
import com.luudev.vocalens.data.local.observeStudyDay
import com.luudev.vocalens.data.local.summarizeStudySessions
import com.luudev.vocalens.domain.model.DailyReviews
import com.luudev.vocalens.domain.model.FlashcardRating
import com.luudev.vocalens.domain.model.StudyStatistics
import com.luudev.vocalens.domain.repository.StudyStatisticsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn

internal class LocalStudyStatisticsRepositoryImpl(
    private val users: UserDao,
    private val study: StudyDao,
    private val vocabulary: VocabularyDao,
    private val studyDays: Flow<StudyDay> = observeStudyDay()
) : StudyStatisticsRepository {
    @OptIn(ExperimentalCoroutinesApi::class)
    override fun observeStatistics(userId: String) = studyDays.flatMapLatest { today ->
        val firstDay = today.date.minusDays((HISTORY_DAYS - 1).toLong())
        combine(
            users.observeProfile(userId),
            study.observeSessions(userId),
            study.observeReviewsInRange(userId, today.startOf(firstDay), today.endsAt),
            vocabulary.observeDueCounts(userId, today.startsAt, today.endsAt)
        ) { profile, sessions, reviews, due ->
            val summary = summarizeStudySessions(sessions, today)
            val reviewsByDate = reviews.groupBy { today.dateOf(it.reviewedAt) }
            val days = List(HISTORY_DAYS) { offset ->
                val date = firstDay.plusDays(offset.toLong())
                val dailyReviews = reviewsByDate[date].orEmpty()
                val ratings = dailyReviews.asSequence().filter { it.reviewMode == "SELF_RATED" }
                    .mapNotNull { review -> FlashcardRating.entries.find { it.name == review.rating } }
                    .groupingBy { it }.eachCount()
                DailyReviews(date, dailyReviews.distinctBy { it.vocabularyId }.size, ratings)
            }
            StudyStatistics(profile?.dailyGoal ?: 25, summary.streakDays, summary.flashcardMinutesToday,
                summary.totalXp, due.due, due.overdue, days)
        }
    }.flowOn(Dispatchers.Default)

    private companion object {
        const val HISTORY_DAYS = 30
    }
}
