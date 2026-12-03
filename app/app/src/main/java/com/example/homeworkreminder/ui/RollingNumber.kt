package com.example.homeworkreminder.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import kotlin.math.roundToInt

/**
 * 数字滚动：值变化时从旧数字补间到新数字，而不是硬切。
 * 用于分段 tab 的计数、摘要计数。等宽数字（tnum）避免宽度跳动。
 */
@Composable
internal fun RollingNumber(
    value: Int,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
    fontWeight: FontWeight? = null,
) {
    val animatable = remember { Animatable(value.toFloat()) }
    val motion = motionAllowed
    LaunchedEffect(value) {
        if (!motion) {
            animatable.snapTo(value.toFloat())
        } else {
            animatable.animateTo(value.toFloat(), tween(durationMillis = 420, easing = FastOutSlowInEasing))
        }
    }
    Text(
        text = animatable.value.roundToInt().toString(),
        modifier = modifier,
        style = style.copy(fontFeatureSettings = "tnum"),
        color = color,
        fontWeight = fontWeight,
        maxLines = 1,
    )
}
