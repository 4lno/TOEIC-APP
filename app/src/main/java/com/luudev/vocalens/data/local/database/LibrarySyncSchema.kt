package com.luudev.vocalens.data.local.database

import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import com.luudev.vocalens.data.local.dao.LATEST_SELF_RATING_SQL
import com.luudev.vocalens.data.local.dao.REVIEW_STATUS_SQL

/** Capture every library mutation in the same SQLite transaction, including FK cascades. */
object LibrarySyncSchema : RoomDatabase.Callback() {
    fun createTables(db: SupportSQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS library_sync_queue (
            sequence INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, userId TEXT NOT NULL,
            stream TEXT NOT NULL, documentId TEXT NOT NULL, parentId TEXT NOT NULL, deleted INTEGER NOT NULL)""")
        db.execSQL("""CREATE TABLE IF NOT EXISTS library_sync_cursor (
            userId TEXT NOT NULL, stream TEXT NOT NULL, seconds INTEGER NOT NULL, nanos INTEGER NOT NULL,
            importing INTEGER NOT NULL, initialized INTEGER NOT NULL, error TEXT,
            PRIMARY KEY(userId, stream))""")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_library_sync_queue_userId_stream_documentId_parentId ON library_sync_queue(userId, stream, documentId, parentId)")
    }

    override fun onOpen(db: SupportSQLiteDatabase) {
        listOf("user_vocabulary" to "vocabulary", "collections" to "collections", "collection_items" to "items").forEach { (table, stream) ->
            val id = if (table == "collections") "collectionId" else "vocabularyId"
            val parent = if (table == "collection_items") "row.collectionId" else "''"
            val operations = if (table == "collections") listOf("INSERT", "UPDATE", "DELETE") else listOf("INSERT", "DELETE")
            operations.forEach { operation ->
                val row = if (operation == "DELETE") "OLD" else "NEW"
                db.execSQL("""CREATE TRIGGER IF NOT EXISTS library_${table}_${operation.lowercase()}
                    AFTER $operation ON $table
                    WHEN NOT EXISTS (SELECT 1 FROM library_sync_cursor WHERE userId = $row.userId AND stream = 'control' AND importing = 1)
                    BEGIN INSERT INTO library_sync_queue(userId, stream, documentId, parentId, deleted)
                    VALUES ($row.userId, '$stream', $row.$id, ${parent.replace("row", row)}, ${if (operation == "DELETE") 1 else 0}); END""")
            }
        }
        db.execSQL("""CREATE TRIGGER IF NOT EXISTS library_review_schedule_update
            AFTER UPDATE OF nextReviewAt, reviewIntervalDays, scheduleReviewedAt ON user_vocabulary
            WHEN NEW.nextReviewAt IS NOT NULL AND NEW.reviewIntervalDays IS NOT NULL AND NEW.scheduleReviewedAt IS NOT NULL
                AND (NEW.nextReviewAt IS NOT OLD.nextReviewAt OR NEW.reviewIntervalDays IS NOT OLD.reviewIntervalDays
                    OR NEW.scheduleReviewedAt IS NOT OLD.scheduleReviewedAt)
                AND NOT EXISTS (SELECT 1 FROM library_sync_cursor WHERE userId = NEW.userId AND stream = 'control' AND importing = 1)
            BEGIN INSERT INTO library_sync_queue(userId, stream, documentId, parentId, deleted)
            VALUES (NEW.userId, 'reviewSchedules', NEW.vocabularyId, '', 0); END""")
        db.execSQL("""CREATE TRIGGER IF NOT EXISTS library_review_status_insert
            AFTER INSERT ON vocabulary_reviews WHEN NEW.reviewMode = 'SELF_RATED'
                AND NOT EXISTS (SELECT 1 FROM library_sync_cursor WHERE userId = NEW.userId AND stream = 'control' AND importing = 1)
            BEGIN INSERT INTO library_sync_queue(userId, stream, documentId, parentId, deleted)
            VALUES (NEW.userId, 'reviewStatuses', NEW.vocabularyId, '', 0); END""")
        db.execSQL("""CREATE TRIGGER IF NOT EXISTS library_review_status_restore
            AFTER INSERT ON user_vocabulary
            WHEN EXISTS (SELECT 1 FROM vocabulary_reviews WHERE userId = NEW.userId
                    AND vocabularyId = NEW.vocabularyId AND reviewMode = 'SELF_RATED')
                AND NOT EXISTS (SELECT 1 FROM library_sync_cursor WHERE userId = NEW.userId AND stream = 'control' AND importing = 1)
            BEGIN INSERT INTO library_sync_queue(userId, stream, documentId, parentId, deleted)
            VALUES (NEW.userId, 'reviewStatuses', NEW.vocabularyId, '', 0); END""")
        restoreExistingRatings(db)
    }

    private fun restoreExistingRatings(db: SupportSQLiteDatabase) {
        val accounts = """SELECT userId FROM users WHERE NOT EXISTS (
            SELECT 1 FROM library_sync_cursor c WHERE c.userId = users.userId AND c.stream = 'reviewStatusesSeed')"""
        val rating = """SELECT $REVIEW_STATUS_SQL FROM vocabulary_reviews
            WHERE userId = user_vocabulary.userId AND vocabularyId = user_vocabulary.vocabularyId AND $LATEST_SELF_RATING_SQL"""
        db.beginTransaction()
        try {
            db.execSQL("""UPDATE user_vocabulary SET learningStatus = ($rating)
                WHERE userId IN ($accounts) AND ($rating) IS NOT NULL""")
            db.execSQL("""INSERT INTO library_sync_queue(userId, stream, documentId, parentId, deleted)
                SELECT userId, 'reviewStatuses', vocabularyId, '', 0 FROM user_vocabulary
                WHERE userId IN ($accounts) AND ($rating) IS NOT NULL AND NOT EXISTS (
                    SELECT 1 FROM library_sync_queue q WHERE q.userId = user_vocabulary.userId
                        AND q.stream = 'reviewStatuses' AND q.documentId = user_vocabulary.vocabularyId)""")
            db.execSQL("""INSERT INTO library_sync_cursor(userId, stream, seconds, nanos, importing, initialized, error)
                SELECT userId, 'reviewStatusesSeed', 0, 0, 0, 1, NULL FROM ($accounts)""")
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }
}
