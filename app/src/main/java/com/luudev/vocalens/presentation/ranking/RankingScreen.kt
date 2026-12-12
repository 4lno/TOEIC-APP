package com.luudev.vocalens.presentation.ranking

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.luudev.vocalens.R
import com.luudev.vocalens.domain.model.RankingEntry
import com.luudev.vocalens.domain.model.RankingSnapshot
import com.luudev.vocalens.presentation.components.AppGlyph
import com.luudev.vocalens.presentation.components.AppIcon
import com.luudev.vocalens.presentation.components.PondLeaf
import com.luudev.vocalens.presentation.components.pondBackground
import com.luudev.vocalens.presentation.theme.KoiColors
import com.luudev.vocalens.presentation.theme.VocaLensTheme

@Composable
fun RankingRoute(viewModel: RankingViewModel, onBack: () -> Unit) {
    LifecycleResumeEffect(viewModel, viewModel.uiState.userId) {
        viewModel.start()
        onPauseOrDispose { viewModel.stop() }
    }
    RankingScreen(viewModel.uiState, viewModel::retry, onBack)
}

@Composable
fun RankingScreen(state: RankingUiState, onRetry: () -> Unit, onBack: () -> Unit) {
    val ranking = state.ranking
    var personal by rememberSaveable { mutableStateOf(false) }
    val leaderboardScroll = rememberLazyListState()
    val personalScroll = rememberLazyListState()
    BackHandler(enabled = personal) { personal = false }
    Box(Modifier.fillMaxSize().pondBackground(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            Modifier.widthIn(max = 600.dp).fillMaxSize(),
            state = if (personal) personalScroll else leaderboardScroll,
            contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 12.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                RankingHeader(personal, onPersonal = { personal = true }, onBack = {
                    if (personal) personal = false else onBack()
                })
            }
            if (personal) item {
                PersonalXpCard(ranking.myTotalXp, ranking.entries.firstOrNull { it.userId == state.userId }?.rank)
            }
            if (!personal && ranking.entries.isNotEmpty()) item { RankingPodium(ranking.entries.take(3), state.userId) }
            if (state.loading) item {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth().clip(CircleShape),
                    color = KoiColors.Primary, trackColor = KoiColors.SoftWater)
            }
            if (state.error) item { RankingNotice(stringResource(R.string.ranking_error), warning = true) }
            if (ranking.fromCache) item { RankingNotice(stringResource(R.string.ranking_cached)) }
            if (ranking.pendingSessions > 0) item { RankingNotice(stringResource(R.string.ranking_pending, ranking.pendingSessions)) }
            if (ranking.rejectedSessions > 0) item {
                RankingNotice(stringResource(R.string.ranking_rejected, ranking.rejectedSessions), warning = true)
            }
            item {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(if (personal) R.string.ranking_sync_status else R.string.ranking_learners), color = KoiColors.Ink,
                            style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        if (!personal) Text(stringResource(R.string.ranking_order), color = KoiColors.Muted,
                            style = MaterialTheme.typography.bodyMedium)
                    }
                    OutlinedButton(onClick = onRetry, shape = RoundedCornerShape(11.dp),
                        border = BorderStroke(1.dp, KoiColors.Outline),
                        colors = ButtonDefaults.outlinedButtonColors(containerColor = KoiColors.Surface.copy(alpha = .68f)),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)) {
                        AppIcon(AppGlyph.Sync, KoiColors.Primary, Modifier.size(17.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.ranking_sync), color = KoiColors.Primary)
                    }
                }
            }
            if (!personal && !state.loading && !state.error && ranking.entries.isEmpty()) item {
                Surface(shape = RoundedCornerShape(24.dp), color = KoiColors.Surface,
                    border = BorderStroke(1.dp, KoiColors.Outline)) {
                    Column(Modifier.fillMaxWidth().padding(28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.size(60.dp).background(KoiColors.SoftOrange, CircleShape), contentAlignment = Alignment.Center) {
                            AppIcon(AppGlyph.Sparkles, KoiColors.OrangeInk, Modifier.size(28.dp))
                        }
                        Spacer(Modifier.height(16.dp))
                        Text(stringResource(R.string.ranking_empty_title), color = KoiColors.Ink,
                            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(8.dp))
                        Text(stringResource(R.string.ranking_empty), color = KoiColors.Muted,
                            style = MaterialTheme.typography.bodyMedium, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    }
                }
            }
            if (!personal) {
                items(ranking.entries, key = { it.userId }) { entry -> RankingRow(entry, entry.userId == state.userId) }
            } else {
                item {
                    Surface(color = KoiColors.Surface, shape = RoundedCornerShape(24.dp),
                        border = BorderStroke(1.dp, KoiColors.Outline)) {
                        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                            XpStatusRow(stringResource(R.string.ranking_pending_label), ranking.pendingSessions.toString(), AppGlyph.Clock)
                            HorizontalDivider(color = KoiColors.Outline)
                            XpStatusRow(stringResource(R.string.ranking_rejected_label), ranking.rejectedSessions.toString(), AppGlyph.Bell)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RankingHeader(personal: Boolean, onPersonal: () -> Unit, onBack: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalIconButton(onClick = onBack, colors = IconButtonDefaults.filledTonalIconButtonColors(
                containerColor = Color.White, contentColor = KoiColors.Ink)) {
                AppIcon(AppGlyph.Back, KoiColors.Ink, description = stringResource(R.string.ranking_back))
            }
            if (!personal) {
                Box(Modifier.weight(1f)) {
                    Surface(shape = CircleShape, color = KoiColors.Surface.copy(alpha = .65f),
                        border = BorderStroke(1.dp, KoiColors.Outline)) {
                        Row(Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            PondLeaf(Modifier.size(15.dp))
                            Text(stringResource(R.string.ranking_eyebrow), color = KoiColors.Muted,
                                style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
                TextButton(onClick = onPersonal,
                    contentPadding = PaddingValues(horizontal = 4.dp)) {
                    Text(stringResource(R.string.ranking_personal_tab), color = KoiColors.Primary, textAlign = TextAlign.End)
                }
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(if (personal) R.string.ranking_personal_title else R.string.ranking_title),
                modifier = Modifier.weight(1f), color = KoiColors.Ink, style = MaterialTheme.typography.headlineLarge,
                fontWeight = FontWeight.Bold, letterSpacing = (-1).sp)
            if (!personal) Box(Modifier.size(width = 82.dp, height = 86.dp)) {
                PondLeaf(Modifier.align(Alignment.BottomCenter).size(72.dp))
                Image(painterResource(R.drawable.mascot_cheer), contentDescription = null,
                    modifier = Modifier.align(Alignment.TopCenter).size(width = 82.dp, height = 74.dp))
            }
        }
    }
}

@Composable
private fun XpStatusRow(label: String, value: String, glyph: AppGlyph) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        AppIcon(glyph, KoiColors.Primary, Modifier.size(20.dp))
        Text(label, Modifier.weight(1f), color = KoiColors.Muted, style = MaterialTheme.typography.bodyMedium)
        Text(value, color = KoiColors.Ink, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun PersonalXpCard(xp: Long, rank: Int?) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp))
        .background(Brush.linearGradient(listOf(KoiColors.DeepWater, KoiColors.Primary))).padding(22.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.ranking_my_xp), color = KoiColors.SoftWater,
                style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
            Box(Modifier.size(36.dp).background(Color.White.copy(alpha = 0.12f), CircleShape), contentAlignment = Alignment.Center) {
                AppIcon(AppGlyph.Sparkles, KoiColors.SoftOrange, Modifier.size(20.dp))
            }
        }
        Text(stringResource(R.string.ranking_xp, xp), color = KoiColors.Surface,
            style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(18.dp))
        HorizontalDivider(color = Color.White.copy(alpha = 0.16f))
        Spacer(Modifier.height(14.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AppIcon(AppGlyph.Chart, KoiColors.SoftOrange, Modifier.size(18.dp))
            Text(if (rank != null) stringResource(R.string.ranking_position, rank)
                else stringResource(R.string.ranking_keep_learning),
                color = KoiColors.Surface, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun RankingRow(entry: RankingEntry, own: Boolean) {
    val accent = when (entry.rank) {
        1 -> KoiColors.OrangeInk
        2 -> KoiColors.Primary
        3 -> KoiColors.Lily
        else -> KoiColors.Muted
    }
    val badge = when (entry.rank) {
        1 -> KoiColors.SoftOrange
        2 -> KoiColors.SoftWater
        3 -> KoiColors.Mint
        else -> KoiColors.Mint
    }
    Surface(shape = RoundedCornerShape(16.dp), color = if (own) KoiColors.Surface else Color.White,
        border = if (own) BorderStroke(1.dp, KoiColors.Primary) else null,
        shadowElevation = if (own) 0.dp else 2.dp) {
        Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.size(34.dp).background(badge, RoundedCornerShape(11.dp)), contentAlignment = Alignment.Center) {
                Text("${entry.rank}", color = accent, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            }
            RankingAvatar(entry.displayName, modifier = Modifier.size(38.dp),
                background = if (own) KoiColors.Primary else KoiColors.SoftWater,
                foreground = if (own) KoiColors.Surface else KoiColors.DeepWater, koi = own)
            Column(Modifier.weight(1f)) {
                Text(entry.displayName, color = KoiColors.Ink, fontWeight = FontWeight.SemiBold,
                    style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (own) Text(stringResource(R.string.ranking_you_label), color = KoiColors.Primary,
                    style = MaterialTheme.typography.labelSmall)
            }
            Text(stringResource(R.string.ranking_xp, entry.totalXp), modifier = Modifier.widthIn(max = 98.dp),
                color = KoiColors.DeepWater, textAlign = TextAlign.End,
                style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun RankingNotice(message: String, warning: Boolean = false) {
    Surface(color = if (warning) KoiColors.SoftOrange else KoiColors.Surface,
        shape = RoundedCornerShape(16.dp)) {
        Row(Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            AppIcon(if (warning) AppGlyph.Bell else AppGlyph.Clock,
                if (warning) KoiColors.OrangeInk else KoiColors.Primary, Modifier.size(18.dp))
            Text(message, color = if (warning) KoiColors.OrangeInk else KoiColors.Muted,
                style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
        }
    }
}

@Preview(showBackground = true, widthDp = 390, heightDp = 844)
@Composable
private fun RankingPreview() {
    VocaLensTheme(darkTheme = false, dynamicColor = false) {
        RankingScreen(RankingUiState(userId = "me", loading = false, ranking = RankingSnapshot(
            myTotalXp = 1250, entries = listOf(
                RankingEntry("first", "Minh Anh", 2400, 1),
                RankingEntry("second", "Hoàng Nam", 1800, 2),
                RankingEntry("me", "Trương Lưu", 1250, 3),
                RankingEntry("fourth", "Khánh Linh", 980, 4)
            )
        )), {}, {})
    }
}

@Preview(showBackground = true, widthDp = 360, heightDp = 800)
@Composable
private fun EmptyRankingPreview() {
    VocaLensTheme(darkTheme = false, dynamicColor = false) {
        RankingScreen(RankingUiState(loading = false), {}, {})
    }
}
