package com.luudev.vocalens.data.local

import com.luudev.vocalens.data.local.entity.StudySessionEntity
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Test

class LocalLearningStatisticsTest {
    private val sunday = StudyDay(LocalDate.of(2026, 12, 13), ZoneId.of("Asia/Ho_Chi_Minh"))

    @Test
    fun marksOnlyDaysWithCompletedStudyInTheCurrentWeek() {
        val sessions = listOf(
            session("last-sunday", -7),
            session("monday", -6),
            session("wednesday-abandoned", -4, status = "ABANDONED"),
            session("thursday-empty", -3, duration = 0),
            session("saturday", -1),
            session("saturday-again", -1),
            session("next-monday", 1)
        )

        val summary = summarizeStudySessions(sessions, sunday)

        assertEquals(setOf(DayOfWeek.MONDAY, DayOfWeek.SATURDAY), summary.studiedDaysThisWeek)
        assertEquals(1, summary.streakDays)
    }

    @Test
    fun aNewWeekClearsLastWeeksMarksWhileTheStreakContinues() {
        val monday = sunday.copy(date = sunday.date.plusDays(1))
        val sundaySession = session("sunday", 0)
        val lastWeek = summarizeStudySessions(listOf(sundaySession), sunday)
        val beforeStudy = summarizeStudySessions(listOf(sundaySession), monday)
        val afterStudy = summarizeStudySessions(listOf(sundaySession, session("monday", 1)), monday)

        assertEquals(setOf(DayOfWeek.SUNDAY), lastWeek.studiedDaysThisWeek)
        assertEquals(emptySet<DayOfWeek>(), beforeStudy.studiedDaysThisWeek)
        assertEquals(1, beforeStudy.streakDays)
        assertEquals(setOf(DayOfWeek.MONDAY), afterStudy.studiedDaysThisWeek)
        assertEquals(2, afterStudy.streakDays)
    }

    private fun session(
        id: String,
        daysFromSunday: Long,
        status: String = "COMPLETED",
        duration: Long = 60_000
    ): StudySessionEntity {
        val endsAt = sunday.startOf(sunday.date.plusDays(daysFromSunday)) + 60_000
        return StudySessionEntity(
            userId = "learner",
            sessionId = id,
            sessionType = "VOCAB_REVIEW",
            status = status,
            startedAt = endsAt - duration,
            endedAt = endsAt,
            activeDurationMs = duration
        )
    }
}
