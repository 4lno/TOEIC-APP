package com.luudev.vocalens.data.repository

import android.content.res.AssetManager
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.MetadataChanges
import com.luudev.vocalens.domain.model.StarterDeck
import com.luudev.vocalens.domain.model.VocabularyCategory
import com.luudev.vocalens.domain.model.VocabularyWord
import com.luudev.vocalens.domain.repository.StarterDeckRepository
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

class FirestoreStarterDeckRepository(
    private val firestore: FirebaseFirestore,
    private val assets: AssetManager
) : StarterDeckRepository {
    override fun observePublished() = flow {
        emit(bundledDecks())
        emitAll(callbackFlow<List<StarterDeck>> {
            val listener = firestore.collection("starterDecks").whereEqualTo("published", true)
                .addSnapshotListener(MetadataChanges.INCLUDE) { snapshot, error ->
                    if (error != null) {
                        // The bundled or cached catalogue stays usable if Firestore is unavailable.
                        close()
                    } else if (snapshot != null && (!snapshot.metadata.isFromCache || !snapshot.isEmpty)) {
                        trySend(snapshot.documents.mapNotNull { document ->
                            decode(document.id, JSONObject(document.data.orEmpty()))
                        }.sortedBy { it.words.first().category.ordinal })
                    }
                }
            awaitClose { listener.remove() }
        })
    }.distinctUntilChanged()

    private suspend fun bundledDecks() = withContext(Dispatchers.IO) {
        val rows = assets.open("starter-decks.json").bufferedReader().use { JSONArray(it.readText()) }
        (0 until rows.length()).mapNotNull { index ->
            val row = rows.getJSONObject(index)
            decode(row.getString("id"), row)
        }
    }

    private fun decode(id: String, row: JSONObject): StarterDeck? {
        val category = VocabularyCategory.entries.find { it.name == row.optString("category") } ?: return null
        val name = row.optString("name").trim()
        val entries = row.optJSONArray("words") ?: return null
        if (!validId.matches(id) || !row.optBoolean("published") || name.isBlank()) return null
        val words = (0 until entries.length()).mapNotNull { index ->
            val entry = entries.optJSONObject(index) ?: return@mapNotNull null
            val wordId = entry.optString("id")
            val english = entry.optString("english").trim()
            val meaning = entry.optString("meaning").trim()
            val phonetic = entry.optString("phonetic").trim()
            if (!validId.matches(wordId) || english.length !in 1..300 ||
                meaning.length !in 1..2000 || phonetic.length > 500) return@mapNotNull null
            // The canonical deck is editable. A personal word is a snapshot compatible with library sync.
            val snapshot = listOf(id, wordId, category.name, english, meaning, phonetic).joinToString("\u0000")
            VocabularyWord("starter-${UUID.nameUUIDFromBytes(snapshot.toByteArray(Charsets.UTF_8))}",
                english, phonetic, meaning, category,
                entry.optString("partOfSpeech", "noun").takeIf { it.length in 1..100 },
                entry.optString("exampleSentence").takeIf { it.length in 1..10000 })
        }.distinctBy { it.id }
        return if (words.isEmpty()) null else StarterDeck("starter-$id", name, words)
    }

    private companion object {
        val validId = Regex("[A-Za-z0-9_-]{1,100}")
    }
}
