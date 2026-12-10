package com.luudev.vocalens.data.repository

import androidx.room.withTransaction
import com.google.firebase.Timestamp
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.Source
import com.luudev.vocalens.data.local.database.VocabLensDatabase
import com.luudev.vocalens.data.local.entity.*
import com.luudev.vocalens.data.sync.LibrarySyncScheduler
import com.luudev.vocalens.domain.model.FlashcardSchedule
import com.luudev.vocalens.domain.repository.LibrarySyncRepository
import com.luudev.vocalens.domain.model.LibrarySyncStatus
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID

/** Room owns UI state. Library edits use commit order and schedules use review order. */
class FirebaseLibrarySyncRepository(
    private val database: VocabLensDatabase,
    private val firestore: FirebaseFirestore,
    private val currentUid: () -> String?,
    private val scheduler: LibrarySyncScheduler? = null
) : LibrarySyncRepository {
    private val dao get() = database.librarySyncDao()
    private val vocabulary get() = database.vocabularyDao()
    override fun requestSync(userId: String) { scheduler?.enqueue(userId) }
    override fun observeStatus(userId: String) = combine(dao.observePending(userId), dao.observeControl(userId),
        dao.observeLatestChange(userId)) { count, control, version ->
        LibrarySyncStatus(count, control?.error != null, version)
    }
    private fun ensureOwner(uid: String) { check(currentUid() == uid) { "Library account changed" } }
    private fun stream(uid: String, kind: String) = firestore.collection("users").document(uid).collection(kind)
    private fun documentId(event: LibrarySyncEntity): String = if (event.stream == "items")
        UUID.nameUUIDFromBytes("${event.parentId}:${event.documentId}".toByteArray(Charsets.UTF_8)).toString()
        else event.documentId

    override suspend fun synchronize(userId: String) = lock.withLock {
        ensureOwner(userId)
        seedExisting(userId)
        push(userId)
        for (kind in listOf("vocabulary", "collections", "items")) pull(userId, kind)
        pushReviewSchedules(userId)
        pull(userId, REVIEW_SCHEDULES)
        database.withTransaction {
            val control = dao.cursor(userId, "control") ?: LibrarySyncCursor(userId, "control")
            dao.saveCursor(control.copy(error = null))
        }
    }

    suspend fun recordError(uid: String, code: String) = database.withTransaction {
        val control = dao.cursor(uid, "control") ?: LibrarySyncCursor(uid, "control")
        dao.saveCursor(control.copy(error = code))
    }

    private suspend fun seedExisting(uid: String): Unit = database.withTransaction {
        val control = dao.cursor(uid, "control") ?: LibrarySyncCursor(uid, "control")
        val sql = database.openHelper.writableDatabase
        if (!control.initialized) {
            listOf(Triple("user_vocabulary", "vocabulary", "vocabularyId"), Triple("collections", "collections", "collectionId"),
                Triple("collection_items", "items", "vocabularyId")).forEach { (table, kind, id) ->
                val parent = if (kind == "items") "source.collectionId" else "''"
                sql.execSQL("""INSERT INTO library_sync_queue(userId, stream, documentId, parentId, deleted)
                    SELECT source.userId, '$kind', source.$id, $parent, 0 FROM $table source WHERE source.userId = ?
                    AND NOT EXISTS(SELECT 1 FROM library_sync_queue q WHERE q.userId = source.userId
                        AND q.stream = '$kind' AND q.documentId = source.$id AND q.parentId = $parent)""", arrayOf(uid))
            }
            dao.saveCursor(control.copy(initialized = true))
        }
        val scheduleSeed = dao.cursor(uid, "reviewSchedulesSeed") ?: LibrarySyncCursor(uid, "reviewSchedulesSeed")
        if (!scheduleSeed.initialized) {
            sql.execSQL("""INSERT INTO library_sync_queue(userId, stream, documentId, parentId, deleted)
                SELECT source.userId, '$REVIEW_SCHEDULES', source.vocabularyId, '', 0 FROM user_vocabulary source
                WHERE source.userId = ? AND source.nextReviewAt IS NOT NULL AND source.reviewIntervalDays IS NOT NULL
                AND source.scheduleReviewedAt IS NOT NULL
                AND NOT EXISTS(SELECT 1 FROM library_sync_queue q WHERE q.userId = source.userId
                    AND q.stream = '$REVIEW_SCHEDULES' AND q.documentId = source.vocabularyId)""", arrayOf(uid))
            dao.saveCursor(scheduleSeed.copy(initialized = true))
        }
    }

    private suspend fun push(uid: String) {
        while (true) {
            ensureOwner(uid)
            val pending = dao.pending(uid, reviewSchedules = false)
            if (pending.isEmpty()) return
            val batch = firestore.batch()
            for (event in pending) {
                val payload = database.withTransaction { payload(event) }
                val stamped = payload + ("serverUpdatedAt" to FieldValue.serverTimestamp())
                batch.set(stream(uid, event.stream).document(documentId(event)), stamped)
                if (event.stream == "vocabulary" && payload["deleted"] == true) {
                    batch.set(stream(uid, REVIEW_SCHEDULES).document(event.documentId), stamped)
                }
            }
            ensureOwner(uid)
            batch.commit().await()
            ensureOwner(uid)
            database.withTransaction {
                pending.forEach { dao.acknowledge(uid, it.stream, it.documentId, it.parentId, it.sequence) }
            }
        }
    }

    private suspend fun pushReviewSchedules(uid: String) {
        while (true) {
            ensureOwner(uid)
            val pending = dao.pending(uid, reviewSchedules = true)
            if (pending.isEmpty()) return
            for (event in pending) {
                val id = event.documentId
                // A concurrent local save must publish the word before its schedule.
                if (dao.dirty(uid, "vocabulary", id)) return
                val progress = vocabulary.reviewProgress(uid, id)
                val schedule = progress?.schedule
                val winner = if (progress != null && schedule != null) {
                    commitReviewSchedule(uid, id, progress.savedAt, schedule)
                } else null
                importing(uid) {
                    if (winner != null && progress != null) applyReviewSchedule(uid, id, progress.savedAt, winner)
                    dao.acknowledge(uid, REVIEW_SCHEDULES, id, event.parentId, event.sequence)
                }
            }
        }
    }

    private suspend fun commitReviewSchedule(
        uid: String, id: String, savedAt: Long, schedule: FlashcardSchedule
    ): FlashcardSchedule? {
        val wordRef = stream(uid, "vocabulary").document(id)
        val scheduleRef = stream(uid, REVIEW_SCHEDULES).document(id)
        return firestore.runTransaction<FlashcardSchedule?> { transaction ->
            ensureOwner(uid)
            val word = transaction.get(wordRef)
            if (word.getBoolean("deleted") != false || word.getLong("savedAt") != savedAt) return@runTransaction null
            val document = transaction.get(scheduleRef).data
            val remote = document?.takeIf { it["deleted"] == false && (it["wordSavedAt"] as Number).toLong() == savedAt }
                ?.let(::decodeReviewSchedule)
            if (!schedule.supersedes(remote)) return@runTransaction remote
            transaction.set(scheduleRef, mapOf(
                "wordId" to id, "wordSavedAt" to savedAt, "reviewedAt" to schedule.reviewedAt,
                "nextReviewAt" to schedule.nextReviewAt, "reviewIntervalDays" to schedule.intervalDays,
                "deleted" to false, "serverUpdatedAt" to FieldValue.serverTimestamp()
            ))
            schedule
        }.await()
    }

    private fun decodeReviewSchedule(data: Map<String, Any?>) = FlashcardSchedule(
        (data["reviewIntervalDays"] as Number).toInt(),
        (data["nextReviewAt"] as Number).toLong(),
        (data["reviewedAt"] as Number).toLong()
    )

    private suspend fun applyReviewSchedule(uid: String, id: String, savedAt: Long, schedule: FlashcardSchedule) {
        val progress = vocabulary.reviewProgress(uid, id) ?: return
        if (progress.savedAt == savedAt && schedule.supersedes(progress.schedule)) {
            vocabulary.saveReviewSchedule(uid, id, schedule.nextReviewAt, schedule.intervalDays, schedule.reviewedAt)
        }
    }

    private suspend fun importing(uid: String, apply: suspend () -> Unit) = database.withTransaction {
        ensureOwner(uid)
        val control = dao.cursor(uid, "control") ?: LibrarySyncCursor(uid, "control", initialized = true)
        dao.saveCursor(control.copy(importing = true))
        apply()
        dao.saveCursor(control.copy(importing = false))
    }

    private fun payload(event: LibrarySyncEntity): Map<String, Any?> {
        val base = if (event.stream == "collections") mapOf("collectionId" to event.documentId)
            else if (event.stream == "items") mapOf("collectionId" to event.parentId, "wordId" to event.documentId)
            else mapOf("wordId" to event.documentId)
        if (event.deleted) return base + ("deleted" to true)
        val sql = database.openHelper.writableDatabase
        val (query, args) = when (event.stream) {
            "vocabulary" -> """SELECT v.*, uv.savedAt FROM vocabulary v JOIN user_vocabulary uv ON uv.vocabularyId = v.vocabularyId
                WHERE uv.userId = ? AND uv.vocabularyId = ?""" to arrayOf(event.userId, event.documentId)
            "collections" -> "SELECT * FROM collections WHERE userId = ? AND collectionId = ?" to arrayOf(event.userId, event.documentId)
            else -> "SELECT * FROM collection_items WHERE userId = ? AND collectionId = ? AND vocabularyId = ?" to
                arrayOf(event.userId, event.parentId, event.documentId)
        }
        sql.query(query, args).use { row ->
            if (!row.moveToFirst()) return base + ("deleted" to true)
            fun text(column: String): String? = row.getColumnIndexOrThrow(column).let { if (row.isNull(it)) null else row.getString(it) }
            fun number(column: String) = row.getLong(row.getColumnIndexOrThrow(column))
            return base + ("deleted" to false) + when (event.stream) {
                "vocabulary" -> mapOf("english" to text("english"), "phonetic" to text("phonetic"), "meaning" to text("meaningVi"),
                    "partOfSpeech" to text("partOfSpeech"), "exampleSentence" to text("exampleSentence"),
                    "category" to (text("categoryCode") ?: "Objects"), "createdAt" to number("createdAt"), "savedAt" to number("savedAt"))
                "collections" -> mapOf("name" to text("name"), "description" to text("description"),
                    "createdAt" to number("createdAt"), "updatedAt" to number("updatedAt"))
                else -> mapOf("addedAt" to number("addedAt"))
            }
        }
    }

    private suspend fun pull(uid: String, kind: String) {
        val cursor = dao.cursor(uid, kind)
        // Inclusive timestamp replays the boundary so equal server timestamps cannot be skipped.
        var query: Query = stream(uid, kind).orderBy("serverUpdatedAt").limit(100)
        if (cursor != null) query = query.whereGreaterThanOrEqualTo("serverUpdatedAt", Timestamp(cursor.seconds, cursor.nanos))
        var last: com.google.firebase.firestore.DocumentSnapshot? = null
        while (true) {
            ensureOwner(uid)
            val page = (if (last == null) query else query.startAfter(last)).get(Source.SERVER).await()
            ensureOwner(uid)
            if (page.isEmpty) return
            for (document in page.documents) {
                val data = document.data ?: continue
                val timestamp = document.getTimestamp("serverUpdatedAt") ?: error("Missing library timestamp")
                // Fetch parents only for an item whose parents are absent locally (concurrent device edits).
                if (kind == "items" && data["deleted"] == false) ensureParents(uid, data)
                if (kind == REVIEW_SCHEDULES && data["deleted"] == false) {
                    val id = data["wordId"] as String
                    val savedAt = (data["wordSavedAt"] as Number).toLong()
                    if (vocabulary.reviewProgress(uid, id)?.savedAt != savedAt && !dao.dirty(uid, "vocabulary", id)) {
                        pullDocument(uid, "vocabulary", id)
                    }
                }
                importing(uid) {
                    apply(uid, kind, data)
                    dao.saveCursor(LibrarySyncCursor(uid, kind, timestamp.seconds, timestamp.nanoseconds))
                }
            }
            last = page.documents.last()
            if (page.size() < 100) return
        }
    }

    private suspend fun ensureParents(uid: String, data: Map<String, Any?>) {
        for ((kind, field) in listOf("vocabulary" to "wordId", "collections" to "collectionId")) {
            val id = data[field] as String
            val exists = database.withTransaction { exists(uid, kind, id) }
            if (exists || dao.dirty(uid, kind, id)) continue
            pullDocument(uid, kind, id)
        }
    }

    private suspend fun pullDocument(uid: String, kind: String, id: String) {
        val data = stream(uid, kind).document(id).get(Source.SERVER).await().data ?: return
        importing(uid) { apply(uid, kind, data) }
    }

    private fun exists(uid: String, kind: String, id: String): Boolean {
        val table = if (kind == "vocabulary") "user_vocabulary" else "collections"
        val column = if (kind == "vocabulary") "vocabularyId" else "collectionId"
        return database.openHelper.writableDatabase.query("SELECT 1 FROM $table WHERE userId = ? AND $column = ?", arrayOf(uid, id))
            .use { it.moveToFirst() }
    }

    private suspend fun apply(uid: String, kind: String, data: Map<String, Any?>) {
        fun text(key: String) = data[key] as String
        fun time(key: String) = (data[key] as Number).toLong()
        val id = text(if (kind == "collections") "collectionId" else "wordId")
        val parent = if (kind == "items") text("collectionId") else ""
        if (kind == REVIEW_SCHEDULES) {
            if (data["deleted"] == false) applyReviewSchedule(uid, id, time("wordSavedAt"), decodeReviewSchedule(data))
            return
        }
        if (dao.dirty(uid, kind, id, parent)) return
        val deleted = data["deleted"] == true
        when (kind) {
            "vocabulary" -> if (deleted) database.vocabularyDao().deleteWord(uid, id) else {
                // Legacy Room rows may have no category; their domain category is Objects.
                val existing = vocabulary.content(id)
                val category = if (existing != null && existing.categoryCode == null && text("category") == "Objects")
                    null else text("category")
                vocabulary.saveWord(uid, VocabularyEntity(id, text("english"), text("phonetic"), text("meaning"),
                    data["partOfSpeech"] as? String, data["exampleSentence"] as? String, category, time("createdAt")), time("savedAt"))
                vocabulary.applyRemoteSavedAt(uid, id, time("savedAt"))
            }
            "collections" -> if (deleted) database.collectionDao().delete(uid, id) else {
                database.collectionDao().save(CollectionEntity(uid, id, text("name"), data["description"] as? String,
                    time("createdAt"), time("updatedAt")))
            }
            "items" -> if (deleted) database.collectionDao().removeItem(uid, parent, id) else {
                if (exists(uid, "vocabulary", id) && exists(uid, "collections", parent))
                    database.collectionDao().addItem(CollectionItemEntity(uid, parent, id, time("addedAt")))
            }
        }
    }

    private companion object {
        const val REVIEW_SCHEDULES = "reviewSchedules"
        val lock = Mutex()
    }
}
