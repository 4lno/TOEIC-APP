package com.luudev.vocalens.data.local

import com.luudev.vocalens.data.local.dao.*
import com.luudev.vocalens.data.local.entity.StudySessionEntity
import java.time.DayOfWeek
import java.time.temporal.TemporalAdjusters.previousOrSame
import kotlinx.coroutines.flow.combine

data class LearningStatistics(
    val mastered: Int, val pending: Int, val reviewedToday: Int, val streak: Int,
    val totalXp: Int, val todayXp: Int, val todayMinutes: Int,
    val recentMinutes: Int, val hasRecentActivity: Boolean,
    val courseProgress: Float, val continuedLessonTitle: String?,
    val studiedDaysThisWeek: Set<DayOfWeek>
)

class LocalLearningStatistics(private val statistics: StatisticsDao, private val study: StudyDao) {
    fun observe(uid: String) = combine(statistics.observeLibrary(uid), statistics.observeCourses(uid),
        study.observeSessions(uid), study.observeReviews(uid), observeStudyDay()) { library, courses, sessions, reviews, today ->
        val activity = summarizeStudySessions(sessions, today)
        LearningStatistics(library.mastered, library.pending,
            reviews.asSequence().filter { it.reviewedAt in today.startsAt until today.endsAt }
                .map { it.vocabularyId }.distinct().count(),
            activity.streakDays, activity.totalXp, activity.todayXp, activity.todayMinutes,
            activity.recentMinutes, activity.hasRecentActivity,
            courses.progress.coerceIn(0f, 1f), courses.continuedLessonTitle, activity.studiedDaysThisWeek)
    }
}

internal data class StudySessionSummary(
    val streakDays: Int,
    val totalXp: Int,
    val todayXp: Int,
    val todayMinutes: Int,
    val flashcardMinutesToday: Int,
    val recentMinutes: Int,
    val hasRecentActivity: Boolean,
    val studiedDaysThisWeek: Set<DayOfWeek>
)

internal fun summarizeStudySessions(sessions: List<StudySessionEntity>, today: StudyDay): StudySessionSummary {
    val closed = sessions.filter { it.status != "ACTIVE" && it.endedAt != null }
    val complete = closed.filter { it.status == "COMPLETED" }
    val todaySessions = closed.filter { it.endedAt!! in today.startsAt until today.endsAt }
    val activeDates = complete.filter { it.activeDurationMs > 0 }.map { today.dateOf(it.endedAt!!) }.toSet()
    var day = if (today.date in activeDates) today.date else today.date.minusDays(1)
    var streak = 0
    while (day in activeDates) { streak++; day = day.minusDays(1) }
    val weekStart = today.date.with(previousOrSame(DayOfWeek.MONDAY))
    val studiedDaysThisWeek = activeDates.asSequence()
        .filter { it in weekStart..today.date }
        .map { it.dayOfWeek }
        .toSet()
    val recent = closed.maxByOrNull { it.endedAt!! }
    return StudySessionSummary(
        streakDays = streak,
        totalXp = complete.sumOf { it.earnedXp },
        todayXp = todaySessions.filter { it.status == "COMPLETED" }.sumOf { it.earnedXp },
        todayMinutes = (todaySessions.sumOf { it.activeDurationMs } / 60_000).toInt(),
        flashcardMinutesToday = (todaySessions.filter { it.sessionType == "VOCAB_REVIEW" }.sumOf { it.activeDurationMs } / 60_000).toInt(),
        recentMinutes = ((recent?.activeDurationMs ?: 0) / 60_000).toInt(),
        hasRecentActivity = recent != null,
        studiedDaysThisWeek = studiedDaysThisWeek
    )
}
