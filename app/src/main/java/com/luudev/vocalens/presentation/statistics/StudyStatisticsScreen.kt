package com.luudev.vocalens.presentation.statistics

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.luudev.vocalens.R
import com.luudev.vocalens.domain.model.DailyReviews
import com.luudev.vocalens.domain.model.FlashcardRating
import com.luudev.vocalens.domain.model.StudyStatistics
import com.luudev.vocalens.presentation.components.AppGlyph
import com.luudev.vocalens.presentation.components.AppIcon
import com.luudev.vocalens.presentation.components.pondBackground
import com.luudev.vocalens.presentation.theme.KoiColors
import java.time.format.DateTimeFormatter

private val dateLabel = DateTimeFormatter.ofPattern("d/M")

@Composable
fun StudyStatisticsRoute(viewModel: StudyStatisticsViewModel, onBack: () -> Unit, onReviewDue: () -> Unit) {
    LifecycleResumeEffect(viewModel, viewModel.uiState.userId) {
        viewModel.start()
        onPauseOrDispose { viewModel.stop() }
    }
    StudyStatisticsScreen(viewModel.uiState, onBack, onReviewDue, viewModel::start)
}

@Composable
internal fun StudyStatisticsScreen(
    state: StudyStatisticsUiState,
    onBack: () -> Unit,
    onReviewDue: () -> Unit,
    onRetry: () -> Unit
) {
    var period by rememberSaveable { mutableIntStateOf(7) }
    Box(Modifier.fillMaxSize().pondBackground(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 600.dp).fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                FilledTonalIconButton(onClick = onBack, colors = IconButtonDefaults.filledTonalIconButtonColors(
                    containerColor = KoiColors.Surface, contentColor = KoiColors.Ink)) {
                    AppIcon(AppGlyph.Back, KoiColors.Ink, description = stringResource(R.string.flashcard_back))
                }
                Text(stringResource(R.string.profile_stats), color = KoiColors.Ink,
                    style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            }
            val statistics = state.statistics
            if (statistics == null && !state.error) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = KoiColors.Primary)
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (state.error) item {
                        Column {
                            Text(stringResource(R.string.local_storage_error), color = MaterialTheme.colorScheme.error)
                            TextButton(onClick = onRetry) { Text(stringResource(R.string.local_storage_retry)) }
                        }
                    }
                    if (statistics != null) {
                        val days = statistics.days.takeLast(period)
                        item { TodayGoal(statistics) }
                        item { DueWords(statistics, onReviewDue, enabled = !state.error) }
                        item { Overview(statistics) }
                        item { ReviewActivity(days, period, onPeriodChange = { period = it }) }
                        item { ReviewRatings(days, period) }
                    }
                }
            }
        }
    }
}

@Composable
private fun TodayGoal(statistics: StudyStatistics) {
    val percent = ((100L * statistics.reviewedToday) / statistics.targetWords.coerceAtLeast(1)).coerceAtMost(100).toInt()
    StatisticsCard(stringResource(R.string.home_today)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.home_word_goal, statistics.reviewedToday, statistics.targetWords),
                modifier = Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            Text(stringResource(R.string.home_percent, percent),
                color = KoiColors.Primary, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        }
        LinearProgressIndicator(progress = { statistics.progress }, modifier = Modifier.fillMaxWidth().height(8.dp),
            color = KoiColors.Primary, trackColor = KoiColors.SoftWater, strokeCap = StrokeCap.Round,
            gapSize = 0.dp, drawStopIndicator = {})
        Text(if (statistics.remainingWords == 0) stringResource(R.string.statistics_goal_complete)
            else stringResource(R.string.home_remaining, statistics.remainingWords),
            color = KoiColors.Muted, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun DueWords(statistics: StudyStatistics, onReviewDue: () -> Unit, enabled: Boolean) {
    StatisticsCard(stringResource(R.string.statistics_due_title)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.statistics_due_count, statistics.dueWords),
                    style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.statistics_overdue_count, statistics.overdueWords),
                    color = if (statistics.overdueWords > 0) KoiColors.OrangeInk else KoiColors.Muted,
                    style = MaterialTheme.typography.bodySmall)
            }
            Button(onClick = onReviewDue, enabled = enabled && statistics.dueWords > 0,
                colors = ButtonDefaults.buttonColors(containerColor = KoiColors.Primary)) {
                Text(stringResource(R.string.statistics_review_now))
            }
        }
    }
}

@Composable
private fun Overview(statistics: StudyStatistics) {
    StatisticsCard(stringResource(R.string.statistics_overview)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Metric(statistics.streakDays, stringResource(R.string.profile_streak), Modifier.weight(1f))
            Metric(statistics.flashcardMinutesToday, stringResource(R.string.statistics_flashcard_minutes), Modifier.weight(1f))
            Metric(statistics.totalXp, stringResource(R.string.profile_total_xp), Modifier.weight(1f))
        }
    }
}

@Composable
private fun Metric(value: Int, label: String, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("%,d".format(value), color = KoiColors.DeepWater,
            style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Text(label, color = KoiColors.Muted, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun ReviewActivity(days: List<DailyReviews>, period: Int, onPeriodChange: (Int) -> Unit) {
    StatisticsCard(stringResource(R.string.statistics_activity)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (length in listOf(7, 30)) {
                FilterChip(selected = period == length, onClick = { onPeriodChange(length) },
                    label = { Text(stringResource(R.string.statistics_period, length)) },
                    colors = FilterChipDefaults.filterChipColors(selectedContainerColor = KoiColors.SoftWater,
                        selectedLabelColor = KoiColors.DeepWater))
            }
        }
        Text(stringResource(R.string.statistics_words_per_day), color = KoiColors.Muted,
            style = MaterialTheme.typography.bodySmall)
        ReviewChart(days)
        if (days.none { it.distinctWords > 0 }) Text(stringResource(R.string.statistics_no_reviews),
            color = KoiColors.Muted, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun ReviewChart(days: List<DailyReviews>) {
    val axisMaximum = days.maxOf { it.distinctWords }.coerceAtLeast(1)
    val chartHeight = 104.dp
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.height(chartHeight), verticalArrangement = Arrangement.SpaceBetween) {
            ChartLabel(axisMaximum.toString())
            ChartLabel("0")
        }
        Column(Modifier.weight(1f)) {
            Row(Modifier.fillMaxWidth().height(chartHeight), verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(if (days.size > 7) 2.dp else 7.dp)) {
                days.forEachIndexed { index, day ->
                    val description = stringResource(R.string.statistics_chart_day, day.date.format(dateLabel), day.distinctWords)
                    val color = when {
                        day.distinctWords == 0 -> KoiColors.Outline
                        index == days.lastIndex -> KoiColors.DeepWater
                        else -> KoiColors.Water
                    }
                    val barHeight = (chartHeight * (day.distinctWords.toFloat() / axisMaximum)).coerceAtLeast(2.dp)
                    Box(Modifier.weight(1f).height(barHeight)
                        .background(color, RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp))
                        .semantics { contentDescription = description })
                }
            }
            HorizontalDivider(color = KoiColors.Outline)
            Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                ChartLabel(days.first().date.format(dateLabel))
                ChartLabel(days[days.size / 2].date.format(dateLabel))
                ChartLabel(days.last().date.format(dateLabel))
            }
        }
    }
}

@Composable
private fun ChartLabel(label: String) {
    Text(label, color = KoiColors.Muted, style = MaterialTheme.typography.labelSmall)
}

@Composable
private fun ReviewRatings(days: List<DailyReviews>, period: Int) {
    val counts = FlashcardRating.entries.associateWith { rating -> days.sumOf { it.ratings[rating] ?: 0 } }
    val total = counts.values.sum().coerceAtLeast(1)
    StatisticsCard(stringResource(R.string.flashcard_breakdown)) {
        Text(stringResource(R.string.statistics_rating_period, period), color = KoiColors.Muted,
            style = MaterialTheme.typography.bodySmall)
        counts.forEach { (rating, count) ->
            val (label, color) = when (rating) {
                FlashcardRating.AGAIN -> R.string.flashcard_again to KoiColors.OrangeInk
                FlashcardRating.HARD -> R.string.flashcard_hard to KoiColors.Orange
                FlashcardRating.GOOD -> R.string.flashcard_good to KoiColors.Primary
                FlashcardRating.EASY -> R.string.flashcard_easy to KoiColors.Lily
            }
            RatingRow(stringResource(label), count, count.toFloat() / total, color)
        }
    }
}

@Composable
private fun RatingRow(label: String, count: Int, share: Float, color: Color) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Text(stringResource(R.string.statistics_rating_count, count),
                style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
        }
        LinearProgressIndicator(progress = { share }, modifier = Modifier.fillMaxWidth().height(5.dp),
            color = color, trackColor = KoiColors.SoftWater, gapSize = 0.dp,
            strokeCap = StrokeCap.Round, drawStopIndicator = {})
    }
}

@Composable
private fun StatisticsCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Surface(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(22.dp),
        color = KoiColors.Surface, contentColor = KoiColors.Ink, border = BorderStroke(1.dp, KoiColors.Outline)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            content()
        }
    }
}
