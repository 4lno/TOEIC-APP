package com.luudev.vocalens.domain.model

enum class FlashcardRating { AGAIN, HARD, GOOD, EASY }

data class FlashcardSchedule(val intervalDays: Int, val nextReviewAt: Long, val reviewedAt: Long) {
    fun supersedes(other: FlashcardSchedule?): Boolean = other == null || order.compare(this, other) > 0

    private companion object {
        // Equal-time reviews converge on the earlier deadline.
        val order = compareBy<FlashcardSchedule> { it.reviewedAt }
            .thenByDescending { it.nextReviewAt }
            .thenByDescending { it.intervalDays }
    }
}

data class FlashcardReview(
    val sessionId: String,
    val wordId: String,
    val rating: FlashcardRating,
    val reviewedAt: Long,
    val responseDurationMs: Long,
    val activeDurationMs: Long,
    val completed: Boolean,
    val starterWord: VocabularyWord? = null
)
