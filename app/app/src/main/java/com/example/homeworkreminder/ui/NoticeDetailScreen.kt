package com.example.homeworkreminder.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.homeworkreminder.data.NoticeDetail
import com.example.homeworkreminder.data.NoticeState

/**
 * 通知详情：全部字段来自本地快照，不依赖学习通网页。
 *
 * 收件箱里绝大多数活动早就过期，学习通那边已经翻不到，
 * 所以这里把能确定的都摊开讲清楚，只在还有课程页可去时给一个出口。
 */
@Composable
internal fun NoticeDetailScreen(
    detail: NoticeDetail,
    onBack: () -> Unit,
    onOpenCourse: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onBack)
    Column(modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "返回通知")
            }
            Text("通知详情", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold)
        }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                Text(detail.course, style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(6.dp))
                Text(detail.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(10.dp))
                StateChip(detail.state, detail.stateLabel)
            }
            HorizontalDivider(Modifier.padding(vertical = 12.dp),
                color = MaterialTheme.colorScheme.outlineVariant)
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                DetailRow("开始时间", detail.startLabel ?: "未公布")
                DetailRow("结束时间", detail.endLabel ?: "未公布")
                DetailRow("当前状态", detail.stateLabel)
                detail.windowLabel?.let { DetailRow("说明", it) }
                DetailRow("来源", detail.sourceName)
            }
            if (onOpenCourse != null) {
                Spacer(Modifier.height(20.dp))
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onOpenCourse) {
                        Text("去学习通查看该课程")
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun StateChip(state: NoticeState, label: String) {
    val colors = MaterialTheme.colorScheme
    val (container, content) = when (state) {
        NoticeState.OPEN -> colors.primaryContainer to colors.onPrimaryContainer
        NoticeState.UPCOMING -> colors.secondaryContainer to colors.onSecondaryContainer
        // 已参与但活动还在进行，比「已结束」轻一级，用中性底但保留一点色。
        NoticeState.DONE -> colors.tertiaryContainer to colors.onTertiaryContainer
        NoticeState.CLOSED -> colors.surfaceVariant to colors.onSurfaceVariant
    }
    Surface(color = container, shape = MaterialTheme.shapes.small) {
        Text(label, Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            style = MaterialTheme.typography.labelMedium, color = content, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun DetailRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth().clickable(enabled = false) { }) {
        Text(label, Modifier.width(88.dp), style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
    }
}
