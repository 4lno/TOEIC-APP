package com.luudev.vocalens.presentation.components

import com.luudev.vocalens.presentation.theme.KoiColors
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.luudev.vocalens.R

@Composable
@Preview
fun BrandHeader(modifier: Modifier = Modifier, showAiBadge: Boolean = true) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(52.dp).shadow(8.dp, RoundedCornerShape(18.dp), spotColor = KoiColors.Water)) {
            Image(painterResource(R.drawable.vocablens_logo), contentDescription = null,
                modifier = Modifier.fillMaxSize().scale(1.22f))
        }
        Spacer(Modifier.height(if (showAiBadge) 13.dp else 8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.welcome_brand), color = KoiColors.Ink,
                fontSize = if (showAiBadge) 23.sp else 20.sp,
                fontWeight = FontWeight.Bold, letterSpacing = (-0.7).sp)
            if (showAiBadge) {
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.welcome_ai), color = KoiColors.Primary, fontSize = 11.sp,
                    fontWeight = FontWeight.Bold, modifier = Modifier
                        .background(KoiColors.SoftWater, RoundedCornerShape(4.dp))
                        .padding(horizontal = 3.dp, vertical = 1.dp))
            }
        }
    }
}
