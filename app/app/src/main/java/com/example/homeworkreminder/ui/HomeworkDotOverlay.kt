package com.example.homeworkreminder.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.example.homeworkreminder.data.HomeworkDot
import kotlin.math.roundToInt

@Composable
internal fun HomeworkDotOverlay(batch: HomeworkDot.Batch, modifier: Modifier = Modifier, onClick: () -> Unit) {
    var x by rememberSaveable { mutableFloatStateOf(1f) }
    var y by rememberSaveable { mutableFloatStateOf(0.7f) }
    if (batch.hits.isEmpty()) return
    BoxWithConstraints(modifier) {
        val size = 48.dp
        val width = with(LocalDensity.current) { (maxWidth - size).toPx().coerceAtLeast(0f) }
        val height = with(LocalDensity.current) { (maxHeight - size).toPx().coerceAtLeast(0f) }
        val description = "${batch.count} 条即将截止的作业，在作业列表中定位"
        Box(
            Modifier.offset { IntOffset((x * width).roundToInt(), (y * height).roundToInt()) }
                .size(size)
                .semantics { contentDescription = description }
                .clickable(role = Role.Button, onClick = onClick)
                // detectDragGestures consumes movement after touch slop, cancelling clickable.
                .pointerInput(width, height) {
                    detectDragGestures { change, delta ->
                        change.consume()
                        if (width > 0f) x = (x + delta.x / width).coerceIn(0f, 1f)
                        if (height > 0f) y = (y + delta.y / height).coerceIn(0f, 1f)
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            // 红圈灰底：圈是警示，底色和正文一致，数字读起来不跳。
            Box(
                Modifier.size(size).clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                    .border(2.dp, MaterialTheme.colorScheme.error, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Text(batch.count.toString(), color = MaterialTheme.colorScheme.onSurface,
                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            }
        }
    }
}
