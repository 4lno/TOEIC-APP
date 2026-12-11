package com.luudev.vocalens.presentation.ranking

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.luudev.vocalens.R
import com.luudev.vocalens.domain.model.RankingEntry
import com.luudev.vocalens.presentation.components.AppGlyph
import com.luudev.vocalens.presentation.components.AppIcon
import com.luudev.vocalens.presentation.components.KoiDecoration
import com.luudev.vocalens.presentation.theme.KoiColors

private val Gold = Color(0xFFFFC658)
private val GoldInk = Color(0xFF75400E)

@Composable
internal fun RankingPodium(entries: List<RankingEntry>, userId: String?) {
    Row(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 8.dp),
        verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        // Keep the domain rank on each medal, including when participants have equal XP.
        for (place in listOf(1, 0, 2)) {
            val entry = entries.getOrNull(place)
            if (entry == null) Spacer(Modifier.weight(1f))
            else PodiumPlace(entry, place, entry.userId == userId, Modifier.weight(1f))
        }
    }
}

@Composable
private fun PodiumPlace(entry: RankingEntry, place: Int, own: Boolean, modifier: Modifier) {
    val leader = place == 0
    val (top, bottom) = when (place) {
        0 -> Color(0xFFFFC775) to Color(0xFFEF8C3A)
        1 -> Color(0xFF328B90) to Color(0xFF1C626C)
        else -> Color(0xFF3B887C) to Color(0xFF225F5A)
    }
    val edge = if (leader) KoiColors.Orange else KoiColors.Primary
    val nameColor = if (leader) GoldInk else KoiColors.Surface
    val shape = RoundedCornerShape(15.dp)
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        if (leader) PodiumCrown()
        RankingAvatar(entry.displayName, modifier = Modifier.size(if (leader) 68.dp else 55.dp),
            background = if (leader) KoiColors.SoftOrange else KoiColors.SoftWater,
            foreground = if (leader) GoldInk else KoiColors.DeepWater, koi = true,
            border = BorderStroke(2.dp, edge),
            textStyle = if (leader) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleLarge)
        Box(Modifier.fillMaxWidth()) {
            Box(Modifier.fillMaxWidth().shadow(5.dp, shape).clip(shape)
                .background(Brush.verticalGradient(listOf(top, bottom)))) {
                Box(Modifier.fillMaxWidth().height(7.dp).background(Color.White.copy(alpha = .18f)))
                Column(Modifier.fillMaxWidth()
                    .heightIn(min = when (place) { 0 -> 112.dp; 1 -> 88.dp; else -> 77.dp })
                    .padding(start = 6.dp, top = 23.dp, end = 6.dp, bottom = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(entry.displayName, color = nameColor, style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (own) Text(stringResource(R.string.ranking_you_label), color = nameColor,
                            style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center)
                    }
                    val xp = stringResource(R.string.ranking_xp, entry.totalXp)
                    if (leader) Surface(shape = CircleShape, color = Color(0xFFFFDEA0),
                        border = BorderStroke(1.dp, KoiColors.Surface.copy(alpha = .6f))) {
                        Text(xp, Modifier.padding(horizontal = 8.dp, vertical = 3.dp), color = GoldInk,
                            style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                    } else Text(xp, color = KoiColors.Surface, style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                }
            }
            if (leader) Image(painterResource(R.drawable.mascot_cheer), contentDescription = null,
                modifier = Modifier.align(Alignment.TopStart).offset(x = (-7).dp, y = (-47).dp)
                    .size(width = 54.dp, height = 58.dp))
            PodiumMedal(entry.rank, leader, Modifier.align(Alignment.TopCenter).offset(y = if (leader) (-17).dp else (-15).dp))
        }
    }
}

@Composable
internal fun RankingAvatar(
    name: String,
    modifier: Modifier,
    background: Color,
    foreground: Color,
    koi: Boolean,
    border: BorderStroke? = null,
    textStyle: TextStyle = MaterialTheme.typography.titleMedium
) {
    Box(modifier) {
        Surface(Modifier.matchParentSize(), shape = CircleShape, color = background, border = border) {
            Box(contentAlignment = Alignment.Center) {
                if (border != null) Box(Modifier.fillMaxSize().padding(4.dp)
                    .background(Color.White.copy(alpha = .48f), CircleShape))
                Text(name.trim().take(1).uppercase().ifEmpty { "?" }, color = foreground,
                    style = textStyle, fontWeight = FontWeight.Bold)
            }
        }
        if (koi) KoiDecoration(Modifier.align(Alignment.BottomEnd).offset(x = 3.dp, y = 1.dp)
            .size(if (border == null) 15.dp else 24.dp))
    }
}

@Composable
private fun PodiumCrown() {
    Box(Modifier.width(68.dp).height(28.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(width = 33.dp, height = 23.dp)) {
            val w = size.width
            val h = size.height
            val crown = Path().apply {
                moveTo(w * .11f, h * .31f); lineTo(w * .33f, h * .54f)
                lineTo(w * .50f, h * .12f); lineTo(w * .67f, h * .54f)
                lineTo(w * .89f, h * .31f); lineTo(w * .78f, h * .86f)
                lineTo(w * .22f, h * .86f); close()
            }
            drawPath(crown, Brush.verticalGradient(listOf(Color(0xFFFFE08B), Gold, Color(0xFFE59C2D))))
            drawCircle(Gold, w * .065f, Offset(w * .11f, h * .31f))
            drawCircle(Gold, w * .065f, Offset(w * .5f, h * .12f))
            drawCircle(Gold, w * .065f, Offset(w * .89f, h * .31f))
        }
        AppIcon(AppGlyph.Sparkles, Gold, Modifier.align(Alignment.BottomStart).size(13.dp))
        AppIcon(AppGlyph.Sparkles, Gold, Modifier.align(Alignment.TopEnd).size(12.dp))
    }
}

@Composable
private fun PodiumMedal(rank: Int, leader: Boolean, modifier: Modifier) {
    val (highlight, rim, ink) = when (rank) {
        1 -> Triple(Color(0xFFFFE4A0), Color(0xFFEAAD3F), GoldInk)
        2 -> Triple(Color(0xFFF4F7F7), Color(0xFF9CAFB6), Color(0xFF465C66))
        else -> Triple(Color(0xFFFBE1CB), Color(0xFFCC9062), Color(0xFF78482B))
    }
    val diameter = if (leader) 33.dp else 27.dp
    Box(modifier.size(width = diameter, height = diameter + 7.dp)) {
        Canvas(Modifier.matchParentSize()) {
            val w = size.width
            val h = size.height
            val ribbon = Path().apply {
                moveTo(w * .2f, w * .54f); lineTo(w * .03f, h * .93f)
                lineTo(w * .24f, h * .89f); lineTo(w * .34f, h)
                lineTo(w * .5f, w * .72f); lineTo(w * .66f, h)
                lineTo(w * .76f, h * .89f); lineTo(w * .97f, h * .93f)
                lineTo(w * .8f, w * .54f); close()
            }
            drawPath(ribbon, rim.copy(alpha = .9f))
            val center = Offset(w / 2f, w / 2f)
            drawCircle(rim, w * .49f, center)
            drawCircle(Brush.linearGradient(listOf(highlight, rim)), w * .41f, center)
            drawCircle(highlight, w * .37f, center, style = Stroke(1.dp.toPx()))
        }
        Box(Modifier.size(diameter), contentAlignment = Alignment.Center) {
            Text(rank.toString(), color = ink, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        }
    }
}
