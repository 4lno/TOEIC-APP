package com.luudev.vocalens.domain.repository

import com.luudev.vocalens.domain.model.PracticeLesson
import com.luudev.vocalens.domain.model.LessonPlayback
import kotlinx.coroutines.flow.Flow

interface PracticeRepository {
    fun observeLessons(userId: String): Flow<List<PracticeLesson>>
    suspend fun getPlayback(userId: String, lessonId: String): LessonPlayback?
    suspend fun savePlayback(userId: String, lessonId: String, positionMs: Long, finished: Boolean, at: Long)
}

interface PracticeCatalogRepository {
    suspend fun refresh()
}
