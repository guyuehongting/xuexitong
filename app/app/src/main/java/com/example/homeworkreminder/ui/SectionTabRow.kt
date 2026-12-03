package com.example.homeworkreminder.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 纯文字分段 tab：无胶囊、无边框。
 * 选中项加粗放大，下方一条横线在它中间向下凹进去，凹的最低点放一个小圆点；
 * 切换时凹陷与圆点整体滑动过去（与导航指示条同一套弹簧）。
 */
@Composable
internal fun SectionTabRow(
    labels: List<String>,
    counts: List<Int>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val accent = selectionAccent()
    val lineColor = MaterialTheme.colorScheme.outlineVariant
    val progress = remember { Animatable(selectedIndex.toFloat()) }
    // 分段切换是“点了按钮”的反馈，总开关关掉也要有滑动。
    val motion = pressMotion
    LaunchedEffect(selectedIndex) {
        if (!motion) {
            progress.snapTo(selectedIndex.toFloat())
        } else {
            progress.animateTo(selectedIndex.toFloat(), AppSpring)
        }
    }

    Column(modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth()) {
            labels.forEachIndexed { index, label ->
                val selected = index == selectedIndex
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .selectable(selected = selected, role = Role.Tab) { onSelect(index) }
                        .semantics { this.selected = selected }
                        .padding(vertical = 10.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.Bottom,
                ) {
                    Text(
                        text = label,
                        fontSize = if (selected) 17.sp else 15.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        color = if (selected) MaterialTheme.colorScheme.onSurface
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                    Spacer(Modifier.width(4.dp))
                    RollingNumber(
                        value = counts.getOrElse(index) { 0 },
                        style = MaterialTheme.typography.labelMedium,
                        color = if (selected) accent else MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                    )
                }
            }
        }
        Canvas(Modifier.fillMaxWidth().height(12.dp)) {
            val slot = size.width / labels.size.coerceAtLeast(1)
            val cx = (progress.value + 0.5f) * slot
            val dip = 6.dp.toPx()
            val half = minOf(slot * 0.32f, 44.dp.toPx())
            val stroke = 1.dp.toPx()
            val y = stroke / 2f
            val path = Path().apply {
                moveTo(0f, y)
                lineTo(cx - half, y)
                cubicTo(cx - half * 0.5f, y, cx - half * 0.5f, y + dip, cx, y + dip)
                cubicTo(cx + half * 0.5f, y + dip, cx + half * 0.5f, y, cx + half, y)
                lineTo(size.width, y)
            }
            drawPath(path, color = lineColor, style = Stroke(width = stroke, cap = StrokeCap.Round))
            drawCircle(accent, radius = 2.5.dp.toPx(), center = Offset(cx, y + dip))
        }
    }
}
