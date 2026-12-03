package com.example.homeworkreminder.ui

import android.icu.text.BreakIterator
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

private const val TitleCharacterMillis = 150

/** 单字淡入跨越的「字符数」宽度，>1 时相邻字会重叠淡入，看起来更连贯。 */
private const val TitleFadeSpread = 1.25f

@Composable
internal fun TypewriterTitle(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.headlineSmall,
) {
    val motionEnabled = motionAllowed
    val characters = remember(text) { titleCharacters(text) }
    val reveal = remember(text, motionEnabled) { Animatable(0f) }
    var finished by remember(text, motionEnabled) { mutableStateOf(false) }
    var titleLayout by remember(text) { mutableStateOf<TextLayoutResult?>(null) }
    val playing = motionEnabled && !finished && characters.isNotEmpty()

    LaunchedEffect(reveal) {
        if (motionEnabled && characters.isNotEmpty()) {
            reveal.animateTo(
                targetValue = characters.size.toFloat(),
                animationSpec = tween(characters.size * TitleCharacterMillis, easing = LinearEasing),
            )
            finished = true
        }
    }

    Box(modifier.clearAndSetSemantics { contentDescription = text }) {
        // Keep the complete title's measured size and wrapping throughout the reveal.
        Text(
            text = text,
            style = style,
            onTextLayout = { titleLayout = it },
            modifier = Modifier.graphicsLayer { alpha = if (playing) 0f else 1f },
        )
        if (playing) {
            titleLayout?.let { layout ->
                Box(Modifier.matchParentSize(), contentAlignment = androidx.compose.ui.AbsoluteAlignment.TopLeft) {
                    characters.forEachIndexed { index, range ->
                        val character = text.substring(range)
                        if (character.isNotBlank()) {
                            val bounds = layout.getBoundingBox(range.first)
                            Text(
                                text = character,
                                style = style,
                                softWrap = false,
                                modifier = Modifier
                                    .absoluteOffset {
                                        IntOffset(bounds.left.roundToInt(), bounds.top.roundToInt())
                                    }
                                    .graphicsLayer {
                                        val raw = ((reveal.value - index) / TitleFadeSpread).coerceIn(0f, 1f)
                                        val progress = raw * raw * (3f - 2f * raw)
                                        alpha = progress
                                        translationY = (1f - progress) * 6.dp.toPx()
                                    },
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun titleCharacters(text: String): List<IntRange> = buildList {
    val iterator = BreakIterator.getCharacterInstance().apply { setText(text) }
    var start = iterator.first()
    var end = iterator.next()
    while (end != BreakIterator.DONE) {
        add(start until end)
        start = end
        end = iterator.next()
    }
}
