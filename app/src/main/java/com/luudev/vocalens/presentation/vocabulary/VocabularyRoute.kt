package com.luudev.vocalens.presentation.vocabulary

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.TextButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.saveable.rememberSaveable
import com.luudev.vocalens.presentation.theme.KoiColors
import android.speech.tts.TextToSpeech
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.luudev.vocalens.R
import com.luudev.vocalens.domain.model.StarterDeck
import java.util.Locale

/** Owns device speech and lifecycle; form and list state remain in the ViewModel. */
@Composable
fun VocabularyRoute(viewModel: VocabularyViewModel, collectionViewModel: CollectionViewModel,
    onStartFlashcards: () -> Unit,
    starterDecks: List<StarterDeck>, onReviewStarterDeck: (String) -> Unit,
    soundEnabled: Boolean = true, onBackClick: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val lifecycleOwner = LocalLifecycleOwner.current
    val snackbarHostState = remember { SnackbarHostState() }
    var engine by remember { mutableStateOf<TextToSpeech?>(null) }
    var initialized by remember { mutableStateOf(false) }
    var voiceAvailable by remember { mutableStateOf(false) }
    var speechMessage by remember { mutableStateOf<String?>(null) }
    val loadingMessage = stringResource(R.string.vocabulary_voice_loading)
    val unavailableMessage = stringResource(R.string.vocabulary_voice_unavailable)
    val soundDisabledMessage = stringResource(R.string.profile_sound_disabled)
    val storageErrorMessage = stringResource(R.string.vocabulary_storage_error)

    LaunchedEffect(viewModel.uiState.storageError) {
        if (viewModel.uiState.storageError) {
            snackbarHostState.showSnackbar(storageErrorMessage)
            viewModel.onStorageErrorDismissed()
        }
    }

    DisposableEffect(context, lifecycleOwner) {
        var disposed = false
        initialized = false
        voiceAvailable = false
        val tts = TextToSpeech(context) { status ->
            if (!disposed) {
                val languageStatus = if (status == TextToSpeech.SUCCESS) engine?.setLanguage(Locale.UK)
                    else null
                voiceAvailable = languageStatus != null && languageStatus >= TextToSpeech.LANG_AVAILABLE
                initialized = true
            }
        }
        engine = tts
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) tts.stop()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            disposed = true
            lifecycleOwner.lifecycle.removeObserver(observer)
            tts.stop()
            tts.shutdown()
            engine = null
        }
    }
    LaunchedEffect(speechMessage) {
        speechMessage?.let {
            snackbarHostState.showSnackbar(it)
            speechMessage = null
        }
    }

    var collectionsSelected by rememberSaveable(collectionViewModel.uiState.ownerId) { mutableStateOf(false) }
    BackHandler(enabled = collectionsSelected && collectionViewModel.uiState.selectedId == null && !collectionViewModel.uiState.busy) {
        collectionsSelected = false
    }
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            PrimaryTabRow(selectedTabIndex = if (collectionsSelected) 1 else 0,
                containerColor = KoiColors.Surface, contentColor = KoiColors.Primary) {
                Tab(selected = !collectionsSelected, onClick = { collectionsSelected = false },
                    enabled = !collectionViewModel.uiState.busy,
                    text = { Text(stringResource(R.string.collection_tab_words)) })
                Tab(selected = collectionsSelected, onClick = { collectionsSelected = true },
                    enabled = !collectionViewModel.uiState.busy,
                    text = { Text(stringResource(R.string.collection_tab)) })
            }
            viewModel.uiState.librarySyncStatus?.let { status ->
                val message = when {
                    status.error -> stringResource(R.string.library_sync_error)
                    status.pending > 0 -> stringResource(R.string.library_sync_pending, status.pending)
                    else -> stringResource(R.string.library_sync_hint)
                }
                Surface(color = KoiColors.Surface) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(message, modifier = Modifier.weight(1f), color = KoiColors.Ink,
                            style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = viewModel::onSyncLibrary) { Text(stringResource(R.string.library_sync_action)) }
                    }
                }
            }
            if (collectionsSelected) CollectionsScreen(collectionViewModel.uiState, collectionViewModel::onEvent,
                onBack = { collectionsSelected = false }, modifier = Modifier.weight(1f),
                starterDecks = starterDecks, onReviewStarterDeck = onReviewStarterDeck)
            else VocabularyScreen(
                modifier = Modifier.weight(1f),
                uiState = viewModel.uiState,
                vocabularyBank = viewModel.vocabularyBank(starterDecks),
                onBackClick = onBackClick,
                onQueryChange = viewModel::onQueryChange,
                onLookup = viewModel::onLookup,
                onSaveLookupWord = viewModel::onSaveLookupWord,
                onStarterDeckSelected = viewModel::onStarterDeckSelected,
                onSortSelected = viewModel::onSortSelected,
                onSpeakWord = { word ->
                    when {
                        !soundEnabled -> speechMessage = soundDisabledMessage
                        !initialized -> speechMessage = loadingMessage
                        !voiceAvailable -> speechMessage = unavailableMessage
                        else -> {
                            val accent = viewModel.uiState.lookupResults.firstOrNull { it.word.id == word.id }?.accent
                            val locale = if (accent == com.luudev.vocalens.domain.model.DictionaryAccent.American) Locale.US else Locale.UK
                            val languageStatus = engine?.setLanguage(locale)
                            if (languageStatus == null || languageStatus < TextToSpeech.LANG_AVAILABLE) {
                                speechMessage = unavailableMessage
                                return@VocabularyScreen
                            }
                            val result = engine?.speak(word.english, TextToSpeech.QUEUE_FLUSH, null, word.id)
                            if (result != TextToSpeech.SUCCESS) speechMessage = unavailableMessage
                        }
                    }
                },
                onDeleteRequested = viewModel::onDeleteRequested,
                onDeleteConfirmed = viewModel::onDeleteConfirmed,
                onDeleteDismissed = viewModel::onDeleteDismissed,
                onStartReview = onStartFlashcards,
                onReviewStarterDeck = onReviewStarterDeck
            )
        }
        SnackbarHost(snackbarHostState, Modifier.align(Alignment.BottomCenter).padding(16.dp))
    }
}
