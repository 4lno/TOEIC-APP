package com.luudev.vocalens.domain.repository

import com.luudev.vocalens.domain.model.FlashcardReview
import com.luudev.vocalens.domain.model.VocabularyWord
import kotlinx.coroutines.flow.Flow

interface FlashcardRepository {
    fun observeDueWords(userId: String): Flow<List<VocabularyWord>>
    suspend fun start(userId: String, sessionId: String, startedAt: Long)
    suspend fun review(userId: String, review: FlashcardReview)
    suspend fun abandon(userId: String, sessionId: String, endedAt: Long, activeDurationMs: Long)
}
