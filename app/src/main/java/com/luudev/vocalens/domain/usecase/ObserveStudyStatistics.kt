package com.luudev.vocalens.domain.usecase

import com.luudev.vocalens.domain.repository.StudyStatisticsRepository

class ObserveStudyStatistics(private val repository: StudyStatisticsRepository) {
    operator fun invoke(userId: String) = repository.observeStatistics(userId)
}
