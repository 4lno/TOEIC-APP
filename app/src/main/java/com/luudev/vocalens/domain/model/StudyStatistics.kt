package com.luudev.vocalens.domain.model

import java.time.LocalDate

data class DailyReviews(
    val date: LocalDate,
    val distinctWords: Int,
    val ratings: Map<FlashcardRating, Int>
)

data class StudyStatistics(
    val targetWords: Int,
    val streakDays: Int,
    val flashcardMinutesToday: Int,
    val totalXp: Int,
    val dueWords: Int,
    val overdueWords: Int,
    val days: List<DailyReviews>
) {
    val reviewedToday: Int get() = days.last().distinctWords
    val remainingWords: Int get() = (targetWords - reviewedToday).coerceAtLeast(0)
    val progress: Float get() = (reviewedToday.toFloat() / targetWords.coerceAtLeast(1)).coerceIn(0f, 1f)
}
