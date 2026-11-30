package com.mikasa.optimizer.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.mikasa.optimizer.R

/**
 * Reuses the Windows client's Wings of Freedom vector, including its upright
 * feather direction, blue left wing and white right wing.
 */
@Composable
fun WingEmblem(
    modifier: Modifier = Modifier,
    leftWing: Color = Color(0xFF8FB5FF),
    rightWing: Color = Color(0xFFF3F8FF),
    accent: Color = Color(0xFFFF9DCB),
) {
    BoxWithConstraints(modifier = modifier, contentAlignment = Alignment.Center) {
        val emblemSize = maxWidth
        val shape = RoundedCornerShape(emblemSize * 0.2f)
        androidx.compose.foundation.layout.Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(shape)
                .background(
                    Brush.linearGradient(
                        listOf(Color(0xFF0C1738), Color(0xFF091029), Color(0xFF140F33)),
                        start = Offset.Zero,
                        end = Offset(240f, 240f),
                    ),
                )
                .border(
                    0.8.dp,
                    Color(0xFF819CFF).copy(alpha = 0.3f),
                    shape,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.fillMaxSize()) {
                drawCircle(
                    brush = Brush.radialGradient(
                        listOf(Color(0xFF3B57B8).copy(alpha = 0.34f), Color.Transparent),
                        center = Offset(size.width * 0.5f, size.height * 0.52f),
                        radius = size.width * 0.52f,
                    ),
                    radius = size.width * 0.52f,
                    center = Offset(size.width * 0.5f, size.height * 0.52f),
                )
            }
            Image(
                painter = painterResource(R.drawable.wings_of_freedom),
                contentDescription = null,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(emblemSize * 0.055f),
                contentScale = ContentScale.Fit,
            )
        }
    }
}
