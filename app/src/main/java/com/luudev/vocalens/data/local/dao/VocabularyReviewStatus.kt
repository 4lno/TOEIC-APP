package com.luudev.vocalens.data.local.dao

data class VocabularyReviewStatus(val reviewedAt: Long, val learningStatus: String) {
    // Two devices can record different ratings at the same millisecond.
    fun supersedes(other: VocabularyReviewStatus?): Boolean = other == null ||
        reviewedAt > other.reviewedAt ||
        (reviewedAt == other.reviewedAt && learningStatus == "LEARNING" && other.learningStatus == "MASTERED")
}

internal const val REVIEW_STATUS_SQL = "CASE WHEN rating IN ('GOOD', 'EASY') THEN 'MASTERED' ELSE 'LEARNING' END"
internal const val LATEST_SELF_RATING_SQL = "reviewMode = 'SELF_RATED' ORDER BY reviewedAt DESC, $REVIEW_STATUS_SQL LIMIT 1"
