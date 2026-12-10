package com.luudev.vocalens.domain.usecase

import com.luudev.vocalens.domain.model.FlashcardRating
import java.time.Instant
import java.time.ZoneId

data class FlashcardSchedule(val intervalDays: Int, val nextReviewAt: Long)

class ScheduleFlashcardReview {
    private val intervals = listOf(1, 3, 7, 14, 30, 60)

    operator fun invoke(
        rating: FlashcardRating,
        previousIntervalDays: Int?,
        lastReviewedAt: Long?,
        reviewedAt: Long,
        zone: ZoneId
    ): FlashcardSchedule? {
        val reviewDate = Instant.ofEpochMilli(reviewedAt).atZone(zone).toLocalDate()
        val previousLevel = previousIntervalDays?.let(intervals::indexOf) ?: -1
        if (previousLevel >= 0 && lastReviewedAt != null) {
            if (reviewedAt < lastReviewedAt) return null
            val lastReviewDate = Instant.ofEpochMilli(lastReviewedAt).atZone(zone).toLocalDate()
            val advances = rating == FlashcardRating.GOOD || rating == FlashcardRating.EASY
            if (lastReviewDate == reviewDate && advances) return null
        }

        val level = when (rating) {
            FlashcardRating.AGAIN -> 0
            FlashcardRating.HARD -> (previousLevel - 1).coerceAtLeast(0)
            FlashcardRating.GOOD -> (previousLevel + 1).coerceAtMost(intervals.lastIndex)
            FlashcardRating.EASY -> (previousLevel + 2).coerceAtMost(intervals.lastIndex)
        }
        val interval = intervals[level]
        val nextReviewAt = reviewDate.plusDays(interval.toLong()).atStartOfDay(zone).toInstant().toEpochMilli()
        return FlashcardSchedule(interval, nextReviewAt)
    }
}
