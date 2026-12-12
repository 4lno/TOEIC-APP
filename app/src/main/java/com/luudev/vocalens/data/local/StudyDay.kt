package com.luudev.vocalens.data.local

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow

internal data class StudyDay(val date: LocalDate, val zone: ZoneId) {
    val startsAt = date.startMillis()
    val endsAt = date.plusDays(1).startMillis()

    fun startOf(day: LocalDate): Long = day.startMillis()
    fun dateOf(at: Long): LocalDate = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()

    private fun LocalDate.startMillis() = atStartOfDay(zone).toInstant().toEpochMilli()
}

internal fun observeStudyDay() = flow {
    while (true) {
        val now = Instant.now()
        val zone = ZoneId.systemDefault()
        val day = StudyDay(now.atZone(zone).toLocalDate(), zone)
        emit(day)
        delay((day.endsAt - now.toEpochMilli()).coerceIn(1, 60_000))
    }
}.distinctUntilChanged()
