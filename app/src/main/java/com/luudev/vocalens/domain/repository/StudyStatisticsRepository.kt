package com.luudev.vocalens.domain.repository

import com.luudev.vocalens.domain.model.StudyStatistics
import kotlinx.coroutines.flow.Flow

interface StudyStatisticsRepository {
    fun observeStatistics(userId: String): Flow<StudyStatistics>
}
