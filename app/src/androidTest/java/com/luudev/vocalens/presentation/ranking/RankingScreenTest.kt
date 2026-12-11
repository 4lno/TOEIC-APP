package com.luudev.vocalens.presentation.ranking

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasAnySibling
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performClick
import com.luudev.vocalens.domain.model.RankingEntry
import com.luudev.vocalens.domain.model.RankingSnapshot
import com.luudev.vocalens.presentation.theme.VocaLensTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class RankingScreenTest {
    @get:Rule val compose = createComposeRule()

    @Test fun personalXpOpensAndReturnsToRankingWithoutRequestingSync() {
        var syncs = 0
        val state = RankingUiState(userId = "me", ranking = RankingSnapshot(
            myTotalXp = 1250, entries = listOf(
                RankingEntry("a", "Minh Anh", 2400, 1),
                RankingEntry("b", "Hoàng Nam", 1800, 2),
                RankingEntry("me", "Trương Lưu", 1250, 3),
                RankingEntry("c", "Khánh Linh", 980, 4)
            )
        ))
        compose.setContent {
            VocaLensTheme(darkTheme = false, dynamicColor = false) {
                RankingScreen(state, { syncs++ }, {})
            }
        }
        compose.onNodeWithText("Top 50 · Tổng XP đã xác nhận").assertDoesNotExist()
        compose.onAllNodes(hasText("Bạn") and hasAnySibling(hasText("Trương Lưu")), useUnmergedTree = true)
            .assertCountEquals(2)
        compose.onAllNodes(hasText("Bạn") and hasAnySibling(hasText("Minh Anh")), useUnmergedTree = true)
            .assertCountEquals(0)
        compose.onNodeWithText("XP của tôi").performClick()
        compose.onNodeWithText("XP của bạn").assertIsDisplayed()
        compose.onNodeWithText("1250 XP").assertIsDisplayed()
        compose.onNodeWithContentDescription("Quay lại").performClick()
        compose.onNodeWithText("Bảng xếp hạng").assertIsDisplayed()
        compose.runOnIdle { assertEquals(0, syncs) }
    }

    @Test fun showsConfirmedXpCurrentUserAndPendingSessions() {
        compose.setContent {
            VocaLensTheme(darkTheme = false, dynamicColor = false) {
                RankingScreen(RankingUiState(userId = "A", ranking = RankingSnapshot(
                    entries = listOf(RankingEntry("A", "An", 50, 1)), myTotalXp = 50,
                    pendingSessions = 2)), {}, {})
            }
        }
        compose.onNodeWithText("2 lượt ôn đang chờ đồng bộ XP.").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("XP của tôi").performClick()
        compose.onNodeWithText("50 XP").assertIsDisplayed()
        compose.onNodeWithText("Bạn đang ở hạng #1 · Top 50").assertIsDisplayed()
    }

    @Test fun failureOffersRetryAndBack() {
        var retries = 0
        var backs = 0
        compose.setContent {
            VocaLensTheme(darkTheme = false, dynamicColor = false) {
                RankingScreen(RankingUiState(error = true), { retries++ }, { backs++ })
            }
        }
        compose.onNodeWithText("Đồng bộ").performClick()
        compose.onNodeWithContentDescription("Quay lại").performClick()
        compose.runOnIdle {
            assertEquals(1, retries)
            assertEquals(1, backs)
        }
    }
}
