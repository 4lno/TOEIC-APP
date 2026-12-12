package com.luudev.vocalens.presentation.navigation

import com.luudev.vocalens.presentation.theme.KoiColors
import com.luudev.vocalens.presentation.flashcard.FlashcardRoute
import com.luudev.vocalens.presentation.flashcard.FlashcardViewModel
import androidx.activity.compose.BackHandler
import com.luudev.vocalens.presentation.camera.CameraRoute
import com.luudev.vocalens.presentation.camera.CameraViewModel
import com.luudev.vocalens.presentation.camera.CameraWordViewModel
import com.luudev.vocalens.presentation.camera.CameraWordDialog
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.luudev.vocalens.presentation.components.BottomNavigationBar
import com.luudev.vocalens.presentation.home.HomeAction
import com.luudev.vocalens.presentation.home.HomeScreen
import com.luudev.vocalens.presentation.home.HomeUiState
import com.luudev.vocalens.presentation.vocabulary.CollectionViewModel
import com.luudev.vocalens.presentation.vocabulary.VocabularyRoute
import com.luudev.vocalens.presentation.vocabulary.VocabularyViewModel
import com.luudev.vocalens.presentation.practice.PracticeScreen
import com.luudev.vocalens.presentation.practice.PracticePlayerRoute
import com.luudev.vocalens.presentation.practice.PracticeViewModel
import com.luudev.vocalens.presentation.profile.ProfileScreen
import com.luudev.vocalens.presentation.profile.ProfileViewModel
import com.luudev.vocalens.presentation.ranking.RankingViewModel
import com.luudev.vocalens.presentation.ranking.RankingRoute
import com.luudev.vocalens.presentation.statistics.StudyStatisticsRoute
import com.luudev.vocalens.presentation.statistics.StudyStatisticsViewModel

/** Hosts main destinations. Screens and the bottom bar only emit navigation events. */
@Composable
fun MainNavigation(
    homeUiState: HomeUiState,
    onHomeAction: (HomeAction) -> Unit,
    onDismissHomeAction: () -> Unit,
    vocabularyViewModel: VocabularyViewModel,
    collectionViewModel: CollectionViewModel,
    flashcardViewModel: FlashcardViewModel,
    cameraViewModel: CameraViewModel,
    cameraWordViewModel: CameraWordViewModel,
    practiceViewModel: PracticeViewModel,
    profileViewModel: ProfileViewModel,
    rankingViewModel: RankingViewModel,
    statisticsViewModel: StudyStatisticsViewModel,
    onLogoutConfirmed: () -> Unit,
    modifier: Modifier = Modifier
) {
    var destination by rememberSaveable { mutableStateOf(MainDestination.Home) }
    var flashcardOrigin by rememberSaveable { mutableStateOf(MainDestination.Home) }
    var statisticsOrigin by rememberSaveable { mutableStateOf(MainDestination.Home) }
    var startDueOnOpen by rememberSaveable { mutableStateOf(false) }
    val stateHolder = rememberSaveableStateHolder()
    val showingPlayer = destination == MainDestination.Practice && practiceViewModel.uiState.selectedLesson != null

    BackHandler(enabled = destination != MainDestination.Home) {
        destination = if (destination == MainDestination.Statistics) statisticsOrigin else MainDestination.Home
    }

    fun openFlashcards(origin: MainDestination, dueOnly: Boolean = false, collectionId: String? = null) {
        flashcardViewModel.prepare(collectionId)
        flashcardOrigin = origin
        startDueOnOpen = dueOnly
        destination = MainDestination.Flashcards
    }

    fun openStatistics(origin: MainDestination) {
        stateHolder.removeState(MainDestination.Statistics.name)
        statisticsOrigin = origin
        destination = MainDestination.Statistics
    }

    Scaffold(
        modifier = modifier,
        containerColor = if (destination == MainDestination.Profile) KoiColors.DeepWater else KoiColors.Mint,
        contentWindowInsets = if (showingPlayer) WindowInsets(0, 0, 0, 0) else WindowInsets.safeDrawing,
        bottomBar = {
            if (destination != MainDestination.Flashcards && destination != MainDestination.Statistics && !showingPlayer) {
                BottomNavigationBar(destination.tab, onTabSelected = { tab ->
                    destination = MainDestination.fromTab(tab)
                })
            }
        }
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
            // Retain each destination's local state, including the home scroll position.
            stateHolder.SaveableStateProvider(destination.name) {
                when (destination) {
                    MainDestination.Home -> HomeScreen(homeUiState, onAction = { action ->
                        when (action) {
                            HomeAction.Camera -> destination = MainDestination.Camera
                            HomeAction.Profile -> destination = MainDestination.Profile
                            HomeAction.Statistics -> openStatistics(MainDestination.Home)
                            HomeAction.Ranking -> destination = MainDestination.Ranking
                            HomeAction.Vocabulary -> destination = MainDestination.Vocabulary
                            HomeAction.Flashcards -> openFlashcards(MainDestination.Home)
                            HomeAction.Practice, HomeAction.Listening, HomeAction.Courses -> destination = MainDestination.Practice
                            else -> onHomeAction(action)
                        }
                    }, onDismissAction = onDismissHomeAction)
                    MainDestination.Vocabulary -> VocabularyRoute(vocabularyViewModel, collectionViewModel,
                        onStartFlashcards = { openFlashcards(MainDestination.Vocabulary) },
                        starterDecks = flashcardViewModel.uiState.starterDecks,
                        onReviewStarterDeck = { id -> openFlashcards(MainDestination.Vocabulary, collectionId = id) },
                        soundEnabled = profileViewModel.uiState.profile.soundEnabled) {
                        destination = MainDestination.Home
                    }
                    MainDestination.Flashcards -> {
                        val loading = flashcardViewModel.uiState.loading
                        LaunchedEffect(startDueOnOpen, loading) {
                            if (startDueOnOpen && !loading) {
                                startDueOnOpen = false
                                flashcardViewModel.startDue()
                            }
                        }
                        FlashcardRoute(flashcardViewModel, soundEnabled = profileViewModel.uiState.profile.soundEnabled,
                            onBack = { destination = flashcardOrigin },
                            onOpenVocabulary = { destination = MainDestination.Vocabulary })
                    }
                    MainDestination.Practice -> {
                        LaunchedEffect(practiceViewModel) { practiceViewModel.refreshCatalog() }
                        val lesson = practiceViewModel.uiState.selectedLesson
                        if (lesson != null) {
                            PracticePlayerRoute(lesson, onBack = practiceViewModel::onDismissLesson)
                        } else {
                            PracticeScreen(
                                uiState = practiceViewModel.uiState,
                                onBackClick = { destination = MainDestination.Home },
                                onMediaTypeSelected = practiceViewModel::onMediaTypeSelected,
                                onQueryChange = practiceViewModel::onQueryChange,
                                onFilterSelected = practiceViewModel::onFilterSelected,
                                onDurationSelected = practiceViewModel::onDurationSelected,
                                onToggleSort = practiceViewModel::onToggleSort,
                                onLessonClick = practiceViewModel::onLessonClick,
                                onRefresh = practiceViewModel::refreshCatalog
                            )
                        }
                    }
                    MainDestination.Ranking -> RankingRoute(rankingViewModel, onBack = { destination = MainDestination.Home })
                    MainDestination.Statistics -> StudyStatisticsRoute(statisticsViewModel,
                        onBack = { destination = statisticsOrigin },
                        onReviewDue = { openFlashcards(MainDestination.Statistics, dueOnly = true) })
                    MainDestination.Profile -> ProfileScreen(
                        uiState = profileViewModel.uiState,
                        onOpenDialog = profileViewModel::onOpenDialog,
                        onDismissDialog = profileViewModel::onDismissDialog,
                        onNameChange = profileViewModel::onNameChange,
                        onEmailChange = profileViewModel::onEmailChange,
                        onGoalSelected = profileViewModel::onGoalSelected,
                        onSaveInfo = profileViewModel::onSaveInfo,
                        onSaveGoal = profileViewModel::onSaveGoal,
                        onReminderChanged = profileViewModel::onReminderChanged,
                        onSoundChanged = profileViewModel::onSoundChanged,
                        onOpenStatistics = { openStatistics(MainDestination.Profile) },
                        onLogoutConfirmed = onLogoutConfirmed
                    )
                    MainDestination.Camera -> CameraRoute(cameraViewModel,
                        onWordSelected = cameraWordViewModel::selectWord,
                        wordEditor = { CameraWordDialog(cameraWordViewModel) }) {
                        destination = MainDestination.Home
                    }
                }
            }
        }
    }
}
