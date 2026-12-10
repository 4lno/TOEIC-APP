package com.luudev.vocalens.domain.usecase

import com.luudev.vocalens.domain.model.FlashcardRating
import com.luudev.vocalens.domain.model.FlashcardRating.*
import com.luudev.vocalens.domain.model.FlashcardSchedule
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ScheduleFlashcardReviewTest {
    private val schedule = ScheduleFlashcardReview()
    private val zone = ZoneId.of("Asia/Ho_Chi_Minh")
    private val day = LocalDate.of(2026, 12, 10)
    private val reviewedAt = day.atTime(23, 55).atZone(zone).toInstant().toEpochMilli()
    private val previousReview = day.minusDays(7).atStartOfDay(zone).toInstant().toEpochMilli()

    @Test fun ratingsMoveTheSevenDayLevelByTheAgreedRules() {
        assertSchedule(AGAIN, 7, 1)
        assertSchedule(HARD, 7, 3)
        assertSchedule(GOOD, 7, 14)
        assertSchedule(EASY, 7, 30)
    }

    @Test fun firstReviewsStartAtOneDayOrThreeForEasy() {
        assertSchedule(AGAIN, null, 1)
        assertSchedule(HARD, null, 1)
        assertSchedule(GOOD, null, 1)
        assertSchedule(EASY, null, 3)
    }

    @Test fun boundsKeepIntervalsBetweenOneAndSixtyDays() {
        assertSchedule(HARD, 1, 1)
        assertSchedule(GOOD, 60, 60)
        assertSchedule(EASY, 30, 60)
    }

    @Test fun additionalSameDayReviewsCanShortenButCannotAdvanceTheSchedule() {
        val earlierToday = day.atStartOfDay(zone).toInstant().toEpochMilli()
        for (rating in listOf(GOOD, EASY)) {
            assertNull(schedule(rating, 7, earlierToday, reviewedAt, zone))
        }
        assertEquals(startOfDay(3), schedule(HARD, 7, earlierToday, reviewedAt, zone)?.nextReviewAt)
        assertEquals(startOfDay(1), schedule(AGAIN, 7, earlierToday, reviewedAt, zone)?.nextReviewAt)
        assertNull(schedule(AGAIN, 7, reviewedAt + 1, reviewedAt, zone))
    }

    private fun assertSchedule(rating: FlashcardRating, previousInterval: Int?, expectedDays: Int) {
        val previous = previousReview.takeIf { previousInterval != null }
        assertEquals(FlashcardSchedule(expectedDays, startOfDay(expectedDays), reviewedAt),
            schedule(rating, previousInterval, previous, reviewedAt, zone))
    }

    private fun startOfDay(offset: Int) =
        day.plusDays(offset.toLong()).atStartOfDay(zone).toInstant().toEpochMilli()
}
