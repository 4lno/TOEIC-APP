package com.luudev.vocalens.presentation.statistics

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.luudev.vocalens.domain.model.StudyStatistics
import com.luudev.vocalens.domain.usecase.ObserveStudyStatistics
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

data class StudyStatisticsUiState(
    val userId: String? = null,
    val statistics: StudyStatistics? = null,
    val error: Boolean = false
)

class StudyStatisticsViewModel(private val observeStudyStatistics: ObserveStudyStatistics) : ViewModel() {
    var uiState by mutableStateOf(StudyStatisticsUiState())
        private set
    private var observation: Job? = null

    fun onUserChanged(uid: String?) {
        if (uiState.userId == uid) return
        stop()
        uiState = StudyStatisticsUiState(userId = uid)
    }

    fun start() {
        val uid = uiState.userId ?: return
        if (observation?.isActive == true) return
        uiState = uiState.copy(error = false)
        observation = viewModelScope.launch {
            try {
                observeStudyStatistics(uid).collect { statistics ->
                    if (uiState.userId == uid) uiState = uiState.copy(statistics = statistics, error = false)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                if (uiState.userId == uid) uiState = uiState.copy(error = true)
            }
        }
    }

    fun stop() {
        observation?.cancel()
        observation = null
    }
}
