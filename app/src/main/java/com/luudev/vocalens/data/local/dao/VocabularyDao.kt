package com.luudev.vocalens.data.local.dao

import androidx.room.*
import com.luudev.vocalens.data.local.entity.*
import com.luudev.vocalens.domain.model.FlashcardSchedule
import kotlinx.coroutines.flow.Flow

data class DueWordCounts(val due: Int, val overdue: Int)

data class VocabularyReviewProgress(
    val savedAt: Long,
    val lastReviewedAt: Long?,
    val nextReviewAt: Long?,
    val reviewIntervalDays: Int?,
    val scheduleReviewedAt: Long?
) {
    val schedule: FlashcardSchedule?
        get() {
            val days = reviewIntervalDays ?: return null
            val due = nextReviewAt ?: return null
            val reviewed = scheduleReviewedAt ?: return null
            return FlashcardSchedule(days, due, reviewed)
        }
}

@Dao
abstract class VocabularyDao {
    @Query("""SELECT v.* FROM vocabulary v JOIN user_vocabulary uv ON uv.vocabularyId = v.vocabularyId
        WHERE uv.userId = :userId ORDER BY uv.savedAt DESC, v.vocabularyId ASC""")
    abstract fun observeWords(userId: String): Flow<List<VocabularyEntity>>
    @Query("""SELECT v.* FROM user_vocabulary uv JOIN vocabulary v ON uv.vocabularyId = v.vocabularyId
        WHERE uv.userId = :userId AND uv.nextReviewAt < :before
        ORDER BY uv.nextReviewAt, uv.vocabularyId""")
    abstract fun observeDueWords(userId: String, before: Long): Flow<List<VocabularyEntity>>
    @Query("""SELECT COUNT(*) AS due, COALESCE(SUM(nextReviewAt < :today), 0) AS overdue FROM user_vocabulary
        WHERE userId = :userId AND nextReviewAt < :tomorrow""")
    abstract fun observeDueCounts(userId: String, today: Long, tomorrow: Long): Flow<DueWordCounts>
    @Query("""SELECT savedAt, lastReviewedAt, nextReviewAt, reviewIntervalDays, scheduleReviewedAt FROM user_vocabulary
        WHERE userId = :userId AND vocabularyId = :wordId""")
    abstract suspend fun reviewProgress(userId: String, wordId: String): VocabularyReviewProgress?
    @Query("""UPDATE user_vocabulary SET nextReviewAt = :nextReviewAt, reviewIntervalDays = :intervalDays,
        scheduleReviewedAt = :reviewedAt
        WHERE userId = :userId AND vocabularyId = :wordId""")
    abstract suspend fun saveReviewSchedule(userId: String, wordId: String, nextReviewAt: Long, intervalDays: Int, reviewedAt: Long)

    @Query("""UPDATE user_vocabulary SET savedAt = :savedAt, nextReviewAt = NULL, reviewIntervalDays = NULL,
        scheduleReviewedAt = NULL
        WHERE userId = :userId AND vocabularyId = :wordId AND savedAt != :savedAt""")
    abstract suspend fun applyRemoteSavedAt(userId: String, wordId: String, savedAt: Long)

    @Insert(onConflict = OnConflictStrategy.IGNORE) protected abstract suspend fun insertContent(word: VocabularyEntity)
    @Query("SELECT * FROM vocabulary WHERE vocabularyId = :id")
    abstract suspend fun content(id: String): VocabularyEntity?
    @Insert(onConflict = OnConflictStrategy.IGNORE) protected abstract suspend fun insertSaved(word: UserVocabularyEntity)
    @Query("SELECT COUNT(*) FROM vocabulary_reviews WHERE userId = :uid AND vocabularyId = :id")
    protected abstract suspend fun reviewCount(uid: String, id: String): Int
    @Query("SELECT COUNT(*) FROM vocabulary_reviews WHERE userId = :uid AND vocabularyId = :id AND isCorrect = 1")
    protected abstract suspend fun correctCount(uid: String, id: String): Int
    @Query("SELECT MAX(reviewedAt) FROM vocabulary_reviews WHERE userId = :uid AND vocabularyId = :id")
    protected abstract suspend fun lastReviewed(uid: String, id: String): Long?
    @Query("""SELECT $REVIEW_STATUS_SQL FROM vocabulary_reviews WHERE userId = :uid AND vocabularyId = :id
        AND $LATEST_SELF_RATING_SQL""")
    protected abstract suspend fun lastLearningStatus(uid: String, id: String): String?
    @Query("""UPDATE user_vocabulary SET learningStatus = :status
        WHERE userId = :uid AND vocabularyId = :id AND learningStatus != :status""")
    abstract suspend fun applyLearningStatus(uid: String, id: String, status: String)
    @Transaction
    open suspend fun saveWord(userId: String, word: VocabularyEntity, now: Long) {
        require(userId.isNotBlank() && word.vocabularyId.isNotBlank() && word.english.isNotBlank() && word.meaningVi.isNotBlank())
        val existing = content(word.vocabularyId)
        require(existing == null || (existing.english == word.english && existing.phonetic == word.phonetic &&
            existing.meaningVi == word.meaningVi && (existing.categoryCode ?: "Objects") == (word.categoryCode ?: "Objects"))) {
            "Use a new ID for different vocabulary content"
        }
        insertContent(word)
        val last = lastReviewed(userId, word.vocabularyId)
        insertSaved(UserVocabularyEntity(userId, word.vocabularyId,
            learningStatus = lastLearningStatus(userId, word.vocabularyId) ?: if (last == null) "NEW" else "LEARNING", savedAt = now,
            lastReviewedAt = last, reviewCount = reviewCount(userId, word.vocabularyId),
            correctCount = correctCount(userId, word.vocabularyId), updatedAt = now))
    }
    @Query("""SELECT COUNT(*) FROM vocabulary_reviews r JOIN study_sessions s
        ON s.userId = r.userId AND s.sessionId = r.sessionId
        WHERE r.userId = :uid AND r.vocabularyId = :id AND s.status = 'ACTIVE'""")
    protected abstract suspend fun activeReviews(uid: String, id: String): Int
    @Query("DELETE FROM user_vocabulary WHERE userId = :userId AND vocabularyId = :wordId")
    protected abstract suspend fun removeSaved(userId: String, wordId: String)
    @Transaction
    open suspend fun deleteWord(userId: String, wordId: String) {
        check(activeReviews(userId, wordId) == 0) { "Finish the active review before removing this word" }
        removeSaved(userId, wordId)
    }
}
