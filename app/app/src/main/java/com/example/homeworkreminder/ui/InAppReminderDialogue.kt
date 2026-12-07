package com.example.homeworkreminder.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.homeworkreminder.data.HomeworkCache
import com.example.homeworkreminder.data.TestMode

@Composable
internal fun InAppReminderDialogue(batch: List<HomeworkCache.Entry>, dismiss: () -> Unit) {
    AnimatedDialog(
        onDismiss = dismiss,
        alignment = Alignment.BottomCenter,
        modifier = Modifier.safeDrawingPadding()
            .padding(bottom = if (TestMode.demoMode) 32.dp else 0.dp)
            .padding(16.dp).widthIn(max = 520.dp)
            .semantics { paneTitle = "作业临期提醒" },
    ) {
        Column(
            Modifier.fillMaxWidth().dismissInAppReminderOnClick(dismiss).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                "作业助手",
                Modifier.background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(50))
                    .padding(horizontal = 10.dp, vertical = 4.dp).semantics { heading() },
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                style = MaterialTheme.typography.labelLarge,
            )
            Column(
                Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text("有 ${batch.size} 项作业即将截止。", style = MaterialTheme.typography.titleMedium)
                batch.take(2).forEach { task ->
                    Text("${task.courseName} · ${task.title}", maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(
                        cardDeadlineText(task, System.currentTimeMillis()),
                        color = MaterialTheme.colorScheme.tertiary,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                if (batch.size > 2) Text("另有 ${batch.size - 2} 项", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

internal fun Modifier.dismissInAppReminderOnClick(dismiss: () -> Unit): Modifier = clickable(
    interactionSource = null,
    indication = null,
    onClickLabel = "关闭作业临期提醒",
    onClick = dismiss,
)
