package com.luudev.vocalens.presentation.vocabulary

import androidx.lifecycle.SavedStateHandle
import com.luudev.vocalens.domain.model.VocabularyCategory
import com.luudev.vocalens.domain.model.VocabularySort
import com.luudev.vocalens.domain.model.VocabularyWord
import com.luudev.vocalens.domain.repository.VocabularyRepository
import com.luudev.vocalens.domain.usecase.DeleteVocabularyWord
import com.luudev.vocalens.domain.usecase.GetSavedVocabulary
import com.luudev.vocalens.domain.usecase.LookupVocabulary
import com.luudev.vocalens.domain.usecase.SaveVocabularyWord
import com.luudev.vocalens.domain.repository.DictionaryRepository
import com.luudev.vocalens.domain.model.DictionaryEntry
import com.luudev.vocalens.domain.model.DictionaryError
import com.luudev.vocalens.domain.model.DictionaryException
import com.luudev.vocalens.domain.model.StarterDeck
import kotlinx.coroutines.delay
import com.luudev.vocalens.testing.MainDispatcherRule
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.advanceTimeBy
import com.luudev.vocalens.domain.model.LibrarySyncStatus
import com.luudev.vocalens.domain.repository.LibrarySyncRepository
import com.luudev.vocalens.domain.usecase.ObserveLibrarySync
import com.luudev.vocalens.domain.usecase.RequestLibrarySync
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RoomVocabularyViewModelTest {
    @get:Rule val mainDispatcher = MainDispatcherRule()
    private val headphones = VocabularyWord("headphones", "Headphones", "", "Tai nghe", VocabularyCategory.Technology)
    private val notebook = VocabularyWord("notebook", "Notebook", "", "Sổ ghi chép", VocabularyCategory.Objects)

    @Test fun libraryChangesScheduleSyncButErrorStatusDoesNotCreateRetryLoopAndLogoutStopsObservation() = runTest {
        val repo = repository()
        val status = MutableStateFlow(LibrarySyncStatus())
        val requests = mutableListOf<String>()
        val sync = object : LibrarySyncRepository {
            override suspend fun synchronize(userId: String) = Unit
            override fun requestSync(userId: String) { requests += userId }
            override fun observeStatus(userId: String) = status
        }
        val vm = VocabularyViewModel(SavedStateHandle(), GetSavedVocabulary(repo), DeleteVocabularyWord(repo),
            LookupVocabulary(object : DictionaryRepository {
                override suspend fun lookup(query: String) = emptyList<DictionaryEntry>()
            }), SaveVocabularyWord(repo), requestLibrarySync = RequestLibrarySync(sync), observeLibrarySync = ObserveLibrarySync(sync))
        vm.onUserChanged("A")
        runCurrent()
        status.value = LibrarySyncStatus(pending = 1, pendingVersion = 1)
        advanceTimeBy(751); runCurrent()
        assertEquals(listOf("A"), requests)
        status.value = status.value.copy(error = true)
        advanceTimeBy(751); runCurrent()
        assertEquals(listOf("A"), requests)
        assertTrue(vm.uiState.librarySyncStatus!!.error)
        status.value = status.value.copy(pending = 2, pendingVersion = 2)
        advanceTimeBy(751); runCurrent()
        assertEquals(listOf("A", "A"), requests)
        vm.onUserChanged(null)
        status.value = status.value.copy(pendingVersion = 3)
        advanceTimeBy(751); runCurrent()
        assertNull(vm.uiState.librarySyncStatus)
        assertEquals(2, requests.size)
    }

    private class FakeRepository : VocabularyRepository {
        val users = mutableMapOf<String, MutableStateFlow<List<VocabularyWord>>>()
        var failDeletion = false
        fun words(uid: String) = users.getOrPut(uid) { MutableStateFlow(emptyList()) }
        override fun observeSavedWords(userId: String): Flow<List<VocabularyWord>> = words(userId)
        override suspend fun saveWord(userId: String, word: VocabularyWord) {
            words(userId).value = words(userId).value.filterNot { it.id == word.id } + word
        }
        override suspend fun deleteWord(userId: String, wordId: String) {
            if (failDeletion) error("Disk unavailable")
            words(userId).value = words(userId).value.filterNot { it.id == wordId }
        }
    }

    private fun repository() = FakeRepository().apply { words("A").value = listOf(headphones, notebook) }
    private fun viewModel(repo: FakeRepository, handle: SavedStateHandle = SavedStateHandle()) =
        VocabularyViewModel(handle, GetSavedVocabulary(repo), DeleteVocabularyWord(repo),
            LookupVocabulary(object : DictionaryRepository {
                override suspend fun lookup(query: String) = emptyList<DictionaryEntry>()
            }), SaveVocabularyWord(repo)).apply { onUserChanged("A") }

    @Test fun lookupDoesNotFilterNotebookAndCanSaveTranslation() = runTest {
        val repo = repository()
        val word = VocabularyWord("hello", "hello", "/hello/", "xin chào", VocabularyCategory.Objects,
            "interjection", "Hello, everyone.")
        var received = ""
        val vm = VocabularyViewModel(SavedStateHandle(), GetSavedVocabulary(repo), DeleteVocabularyWord(repo),
            LookupVocabulary(object : DictionaryRepository {
                override suspend fun lookup(query: String): List<DictionaryEntry> {
                    received = query
                    return listOf(DictionaryEntry(word, "A greeting", "", "", ""))
                }
            }), SaveVocabularyWord(repo))
        vm.onUserChanged("A")
        runCurrent()
        vm.onQueryChange(" hello ")
        vm.onLookup()
        runCurrent()
        assertEquals("hello", received)
        assertEquals(2, vm.vocabularyBank(emptyList()).words.size)
        assertEquals(word, vm.uiState.lookupResults.single().word)
        vm.onSaveLookupWord(word)
        runCurrent()
        assertTrue(repo.words("A").value.contains(word))
        assertEquals("interjection", repo.words("A").value.last().partOfSpeech)
    }

    @Test fun queryChangeCancelsOldLookupAndErrorsAllowRetry() = runTest {
        val repo = repository()
        val vm = VocabularyViewModel(SavedStateHandle(), GetSavedVocabulary(repo), DeleteVocabularyWord(repo),
            LookupVocabulary(object : DictionaryRepository {
                override suspend fun lookup(query: String): List<DictionaryEntry> {
                    if (query == "old") delay(1000)
                    throw DictionaryException(DictionaryError.NotFound)
                }
            }), SaveVocabularyWord(repo))
        vm.onUserChanged("A")
        vm.onQueryChange("old")
        vm.onLookup()
        runCurrent()
        assertTrue(vm.uiState.lookupLoading)
        vm.onQueryChange("new")
        assertFalse(vm.uiState.lookupLoading)
        assertTrue(vm.uiState.lookupResults.isEmpty())
        vm.onLookup()
        runCurrent()
        assertEquals(DictionaryError.NotFound, vm.uiState.lookupError)
        assertFalse(vm.uiState.lookupLoading)
    }

    @Test fun cancelingDeletionKeepsWords() = runTest {
        val repo = repository()
        val vm = viewModel(repo)
        runCurrent()
        vm.onDeleteRequested(headphones)
        vm.onDeleteDismissed()
        assertEquals(2, repo.words("A").value.size)
        assertNull(vm.uiState.pendingDeletion)
    }

    @Test fun deletingASavedCopyKeepsTheSharedWordAndRefreshesTheLibrary() = runTest {
        val repo = repository()
        val decks = listOf(StarterDeck("starter-technology", "Technology", listOf(headphones)))
        val vm = viewModel(repo)
        runCurrent()
        vm.onStarterDeckSelected(decks.single().id)
        vm.onDeleteRequested(headphones)
        vm.onDeleteConfirmed()
        runCurrent()
        assertEquals(listOf(headphones), vm.vocabularyBank(decks).words)
        vm.onDeleteRequested(headphones)
        assertNull(vm.uiState.pendingDeletion)
        vm.onStarterDeckSelected(null)
        assertEquals(listOf(notebook, headphones), vm.vocabularyBank(decks).words)
        val restored = viewModel(repo)
        runCurrent()
        assertEquals(listOf(notebook), restored.uiState.savedWords)
    }

    @Test fun deckSelectionShowsItsWordsAndAllCombinesSharedAndSavedWords() = runTest {
        val passport = VocabularyWord("passport", "Passport", "", "Hộ chiếu", VocabularyCategory.Travel)
        val decks = listOf(
            StarterDeck("starter-technology", "Technology", listOf(headphones)),
            StarterDeck("starter-travel", "Travel", listOf(passport))
        )
        val vm = viewModel(repository())
        runCurrent()
        assertEquals(listOf(headphones, notebook, passport), vm.vocabularyBank(decks).words)
        vm.onStarterDeckSelected("starter-travel")
        assertEquals(listOf(passport), vm.vocabularyBank(decks).words)
        assertEquals(decks.last(), vm.vocabularyBank(decks).selectedDeck)
        val withoutTravel = vm.vocabularyBank(decks.take(1))
        assertEquals(listOf(headphones, notebook), withoutTravel.words)
        assertNull(withoutTravel.selectedDeck)
        vm.onStarterDeckSelected(null)
        assertEquals(listOf(headphones, notebook, passport), vm.vocabularyBank(decks).words)
        assertEquals(listOf(headphones, notebook), vm.uiState.savedWords)
    }

    @Test fun restoresFiltersForSameOwner() = runTest {
        val repo = repository()
        val handle = SavedStateHandle()
        val decks = listOf(StarterDeck("starter-objects", "Objects", listOf(notebook)))
        val vm = viewModel(repo, handle)
        runCurrent()
        vm.onQueryChange("so ghi")
        vm.onStarterDeckSelected(decks.single().id)
        vm.onSortSelected(VocabularySort.Alphabetical)
        val restored = viewModel(repo, handle)
        runCurrent()
        assertEquals("so ghi", restored.uiState.query)
        assertEquals(decks.single().id, restored.uiState.starterDeckId)
        assertEquals(VocabularySort.Alphabetical, restored.uiState.sort)
        assertEquals(listOf(notebook), restored.vocabularyBank(decks).words)
    }

    @Test fun deletingLastWordLeavesEmptyBank() = runTest {
        val repo = repository().apply { words("A").value = listOf(headphones) }
        val vm = viewModel(repo)
        runCurrent()
        vm.onDeleteRequested(headphones)
        vm.onDeleteConfirmed()
        runCurrent()
        assertTrue(vm.uiState.savedWords.isEmpty())
    }

    @Test fun switchingAccountsImmediatelyClearsOldWordsAndFilters() = runTest {
        val repo = repository().apply { words("B").value = listOf(notebook) }
        val vm = viewModel(repo)
        runCurrent()
        vm.onQueryChange("head")
        vm.onUserChanged("B")
        assertTrue(vm.uiState.savedWords.isEmpty())
        assertEquals("", vm.uiState.query)
        runCurrent()
        assertEquals(listOf(notebook), vm.uiState.savedWords)
        repo.words("A").value = emptyList()
        runCurrent()
        assertEquals(listOf(notebook), vm.uiState.savedWords)
        vm.onUserChanged(null)
        assertTrue(vm.uiState.savedWords.isEmpty())
        repo.words("B").value = listOf(headphones)
        runCurrent()
        assertTrue(vm.uiState.savedWords.isEmpty())
    }

    @Test fun failedDeletionKeepsWordAndShowsStorageError() = runTest {
        val repo = repository().apply { failDeletion = true }
        val vm = viewModel(repo)
        runCurrent()
        vm.onDeleteRequested(headphones)
        vm.onDeleteConfirmed()
        runCurrent()
        assertTrue(vm.uiState.storageError)
        assertEquals(2, vm.uiState.savedWords.size)
    }
}
