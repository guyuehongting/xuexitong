package com.example.homeworkreminder.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.homeworkreminder.schedule.ScheduleReview
import com.example.homeworkreminder.schedule.ScheduleSource
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

private val controlDateFormat = DateTimeFormatter.ofPattern("M/d")

@Composable
internal fun ScheduleControls(
    textScale: Float,
    onTextScale: (Float) -> Unit,
    sources: List<ScheduleSource>,
    selected: ScheduleSource?,
    loginExpired: Boolean,
    busy: Boolean,
    editsReady: Boolean,
    hasEdits: Boolean,
    hasCourses: Boolean,
    error: String?,
    exported: String?,
    operation: String?,
    onSelectSource: (ScheduleSource) -> Unit,
    onAdjust: () -> Unit,
    onUndo: () -> Unit,
    onImport: () -> Unit,
    onExportOrReload: () -> Unit,
    onOpenCduPortal: () -> Unit,
    onTutorial: () -> Unit,
    onCalibrate: () -> Unit,
    onLogin: () -> Unit,
) {
    val review = selected?.review
    val typography = MaterialTheme.typography
    val secondary = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("数据管理", style = typography.headlineSmall)
        if (review != null) {
            Text("本周", style = typography.titleMedium)
            FilledTonalButton(onClick = onAdjust, enabled = !busy && editsReady,
                modifier = Modifier.heightIn(min = 48.dp), shape = RoundedCornerShape(12.dp)) { Text(if (hasEdits) "继续编辑" else "编辑本周") }
            if (hasEdits) {
                Column {
                    Text("本周已编辑", style = typography.bodySmall, color = secondary)
                    TextButton(onClick = onUndo, enabled = !busy && editsReady,
                        modifier = Modifier.heightIn(min = 48.dp)) { Text("撤销本周编辑") }
                }
            }
            Text("显示", style = typography.titleMedium)
            GridTextToolbar(textScale, !busy, onTextScale)
            if (!hasCourses) {
                StatusText(if (review.placed == 0) "没有可预览的课程。可重新导入，或导出明细核对。" else "本周没有排课，可直接编辑空格。", false)
            }
        }
        HorizontalDivider()
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("课表文件", style = typography.titleMedium)
            if (loginExpired) TextButton(onClick = onLogin, enabled = !busy, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("重新登录学习通（作业同步）")
            }
            error?.let { StatusText(it, true) }
            exported?.let { StatusText("已导出\n$it", false) }
            operation?.let {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(it, style = typography.bodySmall)
            }
            DataActions(busy, if (review != null) "导出 Excel" else if (error == null) "读取课表" else "重试读取",
                onImport, onExportOrReload)
            // 获取文件与教程并排：都在系统浏览器里完成，App 不接触账号和页面。
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onOpenCduPortal, enabled = !busy, modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp)) {
                    Text("获取课表文件", fontSize = 14.sp)
                }
                TextButton(onClick = onTutorial, enabled = !busy, modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp)) {
                    Text("获取教程", fontSize = 14.sp)
                }
            }
            if (review != null && review.termStart == null) {
                StatusText("这份课表还没有开学日期，周次旁的日期无法显示。", false)
            }
            if (review != null && selected?.imported == true) {
                TextButton(onClick = onCalibrate, enabled = !busy, modifier = Modifier.heightIn(min = 48.dp),
                    contentPadding = PaddingValues(horizontal = 0.dp, vertical = 0.dp)) {
                    Text(if (review.termStart == null) "校准本学期日期" else "重新校准本学期日期", fontSize = 14.sp)
                }
            }
        }
        if (review != null) Surface(
            modifier = Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surfaceContainerLow,
            shape = MaterialTheme.shapes.medium,
        ) {
            Box(Modifier.padding(12.dp)) { ReviewSummary(review) }
        }
        if (selected != null) {
            ControlMenu(sources.sortedByDescending { it.review.term }, { "${it.review.term} · ${it.label}" }, onSelectSource, Modifier.wrapContentWidth()) { show ->
                TextButton(onClick = show, enabled = !busy, modifier = Modifier.heightIn(min = 48.dp), shape = RoundedCornerShape(12.dp)) {
                    Text("${selected.review.term} ▾", fontSize = 13.sp)
                }
            }
        }
    }
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
internal fun WeekNavigation(review: ScheduleReview, week: Int, today: LocalDate, busy: Boolean, select: (Int) -> Unit) {
    val current = review.currentWeek(today)
    val weeks = remember(review.totalWeeks) { (1..review.totalWeeks).toList() }
    Column {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            WeekArrow("‹", "上一周", !busy && week > 1) { select(week - 1) }
            ControlMenu(weeks, { if (it == current) "回本周 · 第 $it 周" else "第 $it 周" }, select, Modifier.weight(1f)) { show ->
                TextButton(onClick = show, enabled = !busy, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    contentPadding = PaddingValues(vertical = 2.dp)) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)) {
                        Text("第 $week 周 ▾", Modifier.align(Alignment.CenterVertically), fontSize = 16.sp, lineHeight = 18.sp, fontWeight = FontWeight.Bold)
                        review.weekStart(week)?.let { start ->
                            Text("· ${start.format(controlDateFormat)}–${start.plusDays(6).format(controlDateFormat)}", Modifier.align(Alignment.CenterVertically),
                                fontSize = 12.sp, lineHeight = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            WeekArrow("›", "下一周", !busy && week < review.totalWeeks) { select(week + 1) }
            if (week != current) TextButton(onClick = { select(current) }, enabled = !busy,
                modifier = Modifier.heightIn(min = 48.dp), contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
            ) { Text("回本周", fontSize = 13.sp, maxLines = 1, color = MaterialTheme.colorScheme.primary) }
        }
    }
}

@Composable
private fun WeekArrow(glyph: String, label: String, enabled: Boolean, action: () -> Unit) {
    IconButton(onClick = action, enabled = enabled, modifier = Modifier.size(48.dp)
        .semantics { contentDescription = label }) {
        Text(glyph, Modifier.clearAndSetSemantics { }, fontSize = 24.sp,
            color = if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f))
    }
}

@Composable
private fun <T> ControlMenu(options: List<T>, label: (T) -> String, select: (T) -> Unit, modifier: Modifier,
                            anchor: @Composable (() -> Unit) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier) {
        anchor { expanded = true }
        DropdownMenu(expanded, { expanded = false }, modifier = Modifier.heightIn(max = 360.dp)) {
            options.forEach { option ->
                DropdownMenuItem(text = { Text(label(option)) }, onClick = { expanded = false; select(option) })
            }
        }
    }
}

@Composable
private fun DataActions(busy: Boolean, secondaryLabel: String, onImport: () -> Unit, onExportOrReload: () -> Unit) {
    val density = LocalDensity.current
    val measure = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelLarge
    val textWidth = maxOf(measure.measure("选课表文件", style, maxLines = 1).size.width,
        measure.measure(secondaryLabel, style, maxLines = 1).size.width)
    val halfWidth = with(density) { textWidth.toDp() } + 24.dp
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (density.fontScale < 1.25f && maxWidth >= halfWidth * 2 + 12.dp) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                DataAction("选课表文件", busy, true, onImport, Modifier.weight(1f))
                DataAction(secondaryLabel, busy, false, onExportOrReload, Modifier.weight(1f))
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                DataAction("选课表文件", busy, true, onImport, Modifier.fillMaxWidth())
                DataAction(secondaryLabel, busy, false, onExportOrReload, Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun DataAction(label: String, busy: Boolean, primary: Boolean, action: () -> Unit, modifier: Modifier) {
    val target = modifier.heightIn(min = 48.dp)
    val shape = RoundedCornerShape(12.dp)
    val padding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
    if (primary) Button(action, target, enabled = !busy, shape = shape, contentPadding = padding) {
        Text(label, textAlign = TextAlign.Center)
    } else OutlinedButton(action, target, enabled = !busy, shape = shape, contentPadding = padding) {
        Text(label, textAlign = TextAlign.Center)
    }
}

@Composable
private fun StatusText(text: String, error: Boolean) {
    val colors = MaterialTheme.colorScheme
    Text(text, Modifier.fillMaxWidth().background(if (error) colors.errorContainer else colors.surfaceContainerHigh,
        RoundedCornerShape(12.dp)).padding(12.dp), color = if (error) colors.onErrorContainer else colors.onSurface,
        style = MaterialTheme.typography.bodyMedium)
}

@Composable
private fun ReviewSummary(review: ScheduleReview) {
    val issues = remember(review) { review.records.filter { it.status != "正常" } }
    var visible by remember(review) { mutableIntStateOf(4) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("核对结果", style = MaterialTheme.typography.titleMedium)
        Row(Modifier.fillMaxWidth()) {
            listOf("可排课" to review.placed, "异常" to review.anomalies, "冲突" to review.conflicts).forEach { (label, value) ->
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(value.toString(), fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Text(label, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        if (review.duplicateCount > 0) Text("已去重 ${review.duplicateCount} 条", fontSize = 12.sp)
        if (issues.isNotEmpty()) {
            Text("部分记录需核对，仍可导出。核对明细会保留原文。", style = MaterialTheme.typography.bodySmall)
            issues.take(visible).forEach { item ->
                HorizontalDivider()
                Column(Modifier.padding(vertical = 8.dp)) {
                    Text("${item.status} · ${item.name.ifBlank { "未识别课程" }} ${item.dayLabel} ${item.periodLabel}", style = MaterialTheme.typography.labelLarge)
                    Text(item.reasons, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (item.error.isNotEmpty()) Text(item.raw, style = MaterialTheme.typography.bodySmall, maxLines = 3,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                }
            }
            if (visible < issues.size) TextButton(onClick = { visible += 12 }, contentPadding = PaddingValues(horizontal = 0.dp)) { Text("查看更多（共 ${issues.size} 条）") }
        }
    }
}

/**
 * 数据管理里的格内字号一键调整：按 10% 一档增减，持久化到本机；
 * 具体每格仍会按卡片高度自适应，不强制放大到溢出。
 */
@Composable
internal fun GridTextToolbar(scale: Float, enabled: Boolean, onChange: (Float) -> Unit) {
    val canShrink = nextGridTextScale(scale, -0.1f) < scale
    val canGrow = nextGridTextScale(scale, 0.1f) > scale
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text("格内字号", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { onChange(-0.1f) }, enabled = enabled && canShrink,
                modifier = Modifier.heightIn(min = 48.dp)) { Text("A−") }
            Text("${(scale * 100).roundToInt()}%", modifier = Modifier.widthIn(min = 48.dp),
                textAlign = TextAlign.Center, style = MaterialTheme.typography.labelLarge)
            TextButton(onClick = { onChange(0.1f) }, enabled = enabled && canGrow,
                modifier = Modifier.heightIn(min = 48.dp)) { Text("A+") }
        }
    }
}
