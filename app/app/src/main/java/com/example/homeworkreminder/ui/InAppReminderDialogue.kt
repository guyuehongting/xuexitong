package com.example.homeworkreminder.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.homeworkreminder.data.HomeworkCache

@Composable
internal fun InAppReminderDialogue(batch: List<HomeworkCache.Entry>, dismiss: () -> Unit) {
    Dialog(onDismissRequest = dismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().safeDrawingPadding().padding(16.dp), contentAlignment = Alignment.BottomCenter) {
            Box(Modifier.matchParentSize().clickable(remember { MutableInteractionSource() }, null, onClick = dismiss)
                .clearAndSetSemantics { })
            Surface(
                modifier = Modifier.widthIn(max = 520.dp).fillMaxWidth().semantics { paneTitle = "作业临期提醒" },
                shape = CardShape, color = MaterialTheme.colorScheme.surface,
                shadowElevation = 8.dp,
            ) {
                Column(Modifier.clickable(remember { MutableInteractionSource() }, null, onClick = dismiss)
                    .padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("作业助手", Modifier.background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(50))
                        .padding(horizontal = 10.dp, vertical = 4.dp).semantics { heading() },
                        color = MaterialTheme.colorScheme.onPrimaryContainer, style = MaterialTheme.typography.labelLarge)
                    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("有 ${batch.size} 项作业即将截止。", style = MaterialTheme.typography.titleMedium)
                        batch.take(2).forEach { task ->
                            Text("${task.courseName} · ${task.title}", maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(cardDeadlineText(task, System.currentTimeMillis()), color = MaterialTheme.colorScheme.tertiary,
                                style = MaterialTheme.typography.bodySmall)
                        }
                        if (batch.size > 2) Text("另有 ${batch.size - 2} 项", style = MaterialTheme.typography.bodySmall)
                    }
                    TextButton(onClick = dismiss, modifier = Modifier.align(Alignment.End),
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.primary)) { Text("知道了 ▸") }
                }
            }
        }
    }
}
