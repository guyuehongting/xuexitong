package com.example.homeworkreminder.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

@Composable
internal fun SkeletonBlock(
    modifier: Modifier = Modifier,
    height: Dp = 12.dp,
    shape: Shape = RoundedCornerShape(6.dp),
) {
    val colors = MaterialTheme.colorScheme
    val base = colors.surfaceContainerHigh
    val block = modifier.height(height).clip(shape).background(base)
    if (!motionAllowed) {
        Box(block)
        return
    }

    val transition = rememberInfiniteTransition(label = "Skeleton shimmer")
    val progress = transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(380, easing = LinearEasing)),
        label = "Shimmer offset",
    )
    val gradientColors = listOf(
        base.copy(alpha = 0f),
        colors.surfaceContainerHighest,
        base.copy(alpha = 0f),
    )
    Box(block.drawBehind {
        if (size.width > 0f) {
            val startX = size.width * (3f * progress.value - 2f)
            drawRect(
                brush = Brush.linearGradient(
                    colors = gradientColors,
                    start = Offset(startX, 0f),
                    end = Offset(startX + 2f * size.width, size.height),
                ),
            )
        }
    })
}

@Composable
internal fun SkeletonHomeworkCard() {
    Surface(
        modifier = Modifier.fillMaxWidth().height(96.dp),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp, androidx.compose.ui.Alignment.CenterVertically),
        ) {
            val lineShape = RoundedCornerShape(4.dp)
            SkeletonBlock(Modifier.fillMaxWidth(0.70f), height = 16.dp, shape = lineShape)
            SkeletonBlock(Modifier.fillMaxWidth(0.45f), shape = lineShape)
            SkeletonBlock(Modifier.fillMaxWidth(0.30f), shape = lineShape)
        }
    }
}
