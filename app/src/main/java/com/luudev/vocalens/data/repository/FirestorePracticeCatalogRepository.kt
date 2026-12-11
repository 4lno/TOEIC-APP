package com.luudev.vocalens.data.repository

import android.content.res.AssetManager
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Source
import com.luudev.vocalens.data.local.dao.LessonDao
import com.luudev.vocalens.data.local.entity.LessonEntity
import com.luudev.vocalens.domain.repository.PracticeCatalogRepository
import java.net.URI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

class FirestorePracticeCatalogRepository(
    private val dao: LessonDao,
    private val firestore: FirebaseFirestore,
    private val assets: AssetManager
) : PracticeCatalogRepository {
    override suspend fun refresh() {
        dao.insertStarterLessons(starterLessons())
        val snapshot = firestore.collection("lessons").whereEqualTo("published", true).get(Source.SERVER).await()
        dao.replaceCatalog(snapshot.documents.mapNotNull { document ->
            decode(document.id, JSONObject(document.data.orEmpty()))
        })
    }

    private suspend fun starterLessons() = withContext(Dispatchers.IO) {
        val data = assets.open("practice-lessons.json").bufferedReader().use { JSONArray(it.readText()) }
        (0 until data.length()).map { index ->
            val row = data.getJSONObject(index)
            checkNotNull(decode(row.getString("id"), row))
        }
    }

    private fun decode(id: String, row: JSONObject): LessonEntity? {
        val title = row.optString("title").trim()
        val url = row.optString("mediaUrl")
        val uri = runCatching { URI(url) }.getOrNull()
        val type = row.optString("mediaType")
        val seconds = row.optLong("durationSeconds", 0)
        val difficulty = row.optString("difficulty", "INTERMEDIATE")
        if (id.isBlank() || title.isBlank() || uri?.scheme != "https" || uri.host == null ||
            type !in setOf("VIDEO", "PODCAST") || seconds !in 1L..Int.MAX_VALUE.toLong() ||
            difficulty !in setOf("EASY", "INTERMEDIATE", "HARD")) return null
        val publishedAt = row.optLong("publishedAt", 0)
        return LessonEntity(
            lessonId = id, title = title, categoryCode = row.optString("category"),
            mediaType = type, mediaUrl = url, durationSeconds = seconds.toInt(), difficulty = difficulty,
            artworkUri = row.optString("artworkKey"), isToeic = row.optBoolean("toeic"),
            isFeatured = row.optBoolean("featured"), publishedAt = publishedAt,
            updatedAt = row.optLong("updatedAt", publishedAt)
        )
    }
}
