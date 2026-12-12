package com.luudev.vocalens.presentation.vocabulary

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.debounce
import com.luudev.vocalens.domain.model.StarterDeck
import com.luudev.vocalens.domain.model.VocabularySort
import com.luudev.vocalens.domain.model.VocabularyWord
import com.luudev.vocalens.domain.usecase.DeleteVocabularyWord
import com.luudev.vocalens.domain.usecase.FilterVocabulary
import com.luudev.vocalens.domain.usecase.GetSavedVocabulary
import com.luudev.vocalens.domain.usecase.LookupVocabulary
import com.luudev.vocalens.domain.usecase.SaveVocabularyWord
import com.luudev.vocalens.domain.model.DictionaryEntry
import com.luudev.vocalens.domain.model.DictionaryError
import com.luudev.vocalens.domain.model.DictionaryException
import com.luudev.vocalens.domain.model.LibrarySyncStatus
import com.luudev.vocalens.domain.usecase.RequestLibrarySync
import com.luudev.vocalens.domain.usecase.ObserveLibrarySync

data class VocabularyUiState(
    val savedWords: List<VocabularyWord> = emptyList(),
    val query: String = "",
    val starterDeckId: String? = null,
    val sort: VocabularySort = VocabularySort.RecentlySaved,
    val pendingDeletion: VocabularyWord? = null,
    val storageError: Boolean = false,
    val lookupResults: List<DictionaryEntry> = emptyList(),
    val lookupLoading: Boolean = false,
    val lookupError: DictionaryError? = null,
    val savingWordId: String? = null,
    val librarySyncStatus: LibrarySyncStatus? = null
)

data class VocabularyBankUiState(
    val starterDecks: List<StarterDeck>,
    val selectedDeck: StarterDeck?,
    val words: List<VocabularyWord>
)

@OptIn(kotlinx.coroutines.FlowPreview::class)
class VocabularyViewModel(
    private val savedStateHandle: SavedStateHandle,
    private val getSavedVocabulary: GetSavedVocabulary,
    private val deleteVocabularyWord: DeleteVocabularyWord,
    private val lookupVocabulary: LookupVocabulary,
    private val saveVocabularyWord: SaveVocabularyWord,
    private val filterVocabulary: FilterVocabulary = FilterVocabulary(),
    private val requestLibrarySync: RequestLibrarySync? = null,
    private val observeLibrarySync: ObserveLibrarySync? = null
) : ViewModel() {
    var uiState by mutableStateOf(VocabularyUiState(
        query = savedStateHandle[QUERY] ?: "",
        starterDeckId = savedStateHandle[STARTER_DECK],
        sort = savedStateHandle.get<String>(SORT)?.let { name -> VocabularySort.entries.find { it.name == name } }
            ?: VocabularySort.RecentlySaved
    ))
        private set

    private var userId: String? = null
    private var wordsJob: Job? = null
    private var deleteJob: Job? = null
    private var lookupJob: Job? = null
    private var saveJob: Job? = null
    private var syncStatusJob: Job? = null
    private var lastSyncRequest = 0L

    fun onSyncLibrary() {
        val uid = userId ?: return
        val now = System.nanoTime()
        if (lastSyncRequest != 0L && now - lastSyncRequest < 5_000_000_000L) return
        lastSyncRequest = now
        requestLibrarySync?.invoke(uid)
    }

    fun onUserChanged(newUserId: String?) {
        val next = newUserId?.takeIf { it.isNotBlank() }
        if (next == userId) return
        wordsJob?.cancel()
        deleteJob?.cancel()
        lookupJob?.cancel()
        saveJob?.cancel()
        syncStatusJob?.cancel()
        lastSyncRequest = 0L
        userId = next
        val sameOwner = savedStateHandle.get<String>(OWNER) == next
        if (!sameOwner) {
            savedStateHandle[QUERY] = ""
            savedStateHandle[STARTER_DECK] = null
            savedStateHandle[SORT] = VocabularySort.RecentlySaved.name
        }
        savedStateHandle[OWNER] = next
        uiState = if (sameOwner) uiState.copy(savedWords = emptyList(),
            pendingDeletion = null, storageError = false, lookupResults = emptyList(),
            lookupLoading = false, lookupError = null, savingWordId = null, librarySyncStatus = null) else VocabularyUiState()
        if (next == null) return
        syncStatusJob = viewModelScope.launch {
            var latest = 0L
            observeLibrarySync?.invoke(next)?.debounce(750)?.collect { status ->
                if (userId == next) {
                    uiState = uiState.copy(librarySyncStatus = status)
                    if (status.pendingVersion > latest) requestLibrarySync?.invoke(next)
                    latest = status.pendingVersion
                }
            }
        }
        wordsJob = viewModelScope.launch {
            try {
                getSavedVocabulary(next).collect { words ->
                    if (userId == next) {
                        uiState = uiState.copy(savedWords = words, storageError = false)
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (userId == next) uiState = uiState.copy(storageError = true)
            }
        }
    }

    fun onStorageErrorDismissed() { uiState = uiState.copy(storageError = false) }

    fun onQueryChange(query: String) {
        lookupJob?.cancel()
        savedStateHandle[QUERY] = query
        uiState = uiState.copy(query = query, lookupResults = emptyList(), lookupLoading = false, lookupError = null)
    }

    fun onLookup() {
        val query = uiState.query.trim()
        if (query.isBlank()) return
        lookupJob?.cancel()
        uiState = uiState.copy(lookupLoading = true, lookupResults = emptyList(), lookupError = null)
        lookupJob = viewModelScope.launch {
            try {
                val results = lookupVocabulary(query)
                uiState = uiState.copy(lookupResults = results, lookupLoading = false)
            } catch (error: CancellationException) { throw error }
            catch (error: Exception) {
                uiState = uiState.copy(lookupLoading = false,
                    lookupError = (error as? DictionaryException)?.reason ?: DictionaryError.Network)
            }
        }
    }

    fun onSaveLookupWord(word: VocabularyWord) {
        val owner = userId ?: return
        if (word.meaning.isBlank() || saveJob?.isActive == true ||
            uiState.lookupResults.none { it.word == word } || uiState.savedWords.any { it.id == word.id }) return
        uiState = uiState.copy(savingWordId = word.id)
        saveJob = viewModelScope.launch {
            try { saveVocabularyWord(owner, word) }
            catch (error: CancellationException) { throw error }
            catch (error: Exception) {
                if (userId == owner) uiState = uiState.copy(storageError = true)
            } finally {
                if (userId == owner) uiState = uiState.copy(savingWordId = null)
            }
        }
    }

    fun onStarterDeckSelected(deckId: String?) {
        savedStateHandle[STARTER_DECK] = deckId
        uiState = uiState.copy(starterDeckId = deckId)
    }

    fun onSortSelected(sort: VocabularySort) {
        savedStateHandle[SORT] = sort.name
        uiState = uiState.copy(sort = sort)
    }

    fun onDeleteRequested(word: VocabularyWord) {
        if (uiState.savedWords.any { it.id == word.id }) uiState = uiState.copy(pendingDeletion = word)
    }
    fun onDeleteDismissed() { uiState = uiState.copy(pendingDeletion = null) }

    fun onDeleteConfirmed() {
        val word = uiState.pendingDeletion ?: return
        val owner = userId ?: return
        if (deleteJob?.isActive == true) return
        uiState = uiState.copy(pendingDeletion = null)
        deleteJob = viewModelScope.launch {
            try {
                deleteVocabularyWord(owner, word.id)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (userId == owner) uiState = uiState.copy(storageError = true)
            }
        }
    }

    fun vocabularyBank(starterDecks: List<StarterDeck>): VocabularyBankUiState {
        val selected = starterDecks.find { it.id == uiState.starterDeckId }
        val words = selected?.words ?: (uiState.savedWords + starterDecks.flatMap { it.words }).distinctBy { it.id }
        return VocabularyBankUiState(starterDecks, selected, filterVocabulary(words, "", null, uiState.sort))
    }

    private companion object {
        const val OWNER = "vocabulary_owner"
        const val QUERY = "vocabulary_query"
        const val STARTER_DECK = "vocabulary_starter_deck"
        const val SORT = "vocabulary_sort"
    }
}
