package com.example.homeworkreminder.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.homeworkreminder.schedule.ScheduleReview
import com.example.homeworkreminder.schedule.ScheduleSource
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

private val controlDateFormat = DateTimeFormatter.ofPattern("M/d")
private val weekArrowWidth = 48.dp
private val termPattern = Regex("^\\s*(\\d{4})\\s*[-–－~至]\\s*(\\d{4})\\s*[-–－_\\s]?\\s*([12一二三四])\\s*$")
private val semesterNames = mapOf("1" to "第一学期", "2" to "第二学期",
    "一" to "第一学期", "二" to "第二学期",
    "3" to "第三学期", "三" to "第三学期", "4" to "第四学期", "四" to "第四学期")

/**
 * 学期代号转成人话：`2026-2027-1` → `2026–2027 学年 · 第一学期`。
 * 认不出的格式原样返回，不猜。
 */
internal fun scheduleTermLabel(term: String): String {
    val match = termPattern.matchEntire(term) ?: return term
    val (from, to, no) = match.destructured
    val semester = semesterNames[no] ?: return term
    return "$from–$to 学年 · $semester"
}

private fun scheduleSourceSummary(source: ScheduleSource, showCourses: Boolean): String {
    val review = source.review
    val courses = review.records.filter { it.canPlace }.map { it.name }.distinct()
    val date = if (review.termStart == null) "未设开学日期" else "已设开学日期"
    val summary = "${courses.size} 门课 · $date"
    return if (showCourses && courses.isNotEmpty()) "$summary\n${courses.take(2).joinToString("、")}" else summary
}

@Composable
internal fun ScheduleControls(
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
    onPeriodTimes: () -> Unit,
    onLogin: () -> Unit,
) {
    val review = selected?.review
    val needCheck = review?.let { it.anomalies + it.conflicts } ?: 0
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (review != null) SettingsSection("本周") {
            SettingsRow(
                title = if (hasEdits) "继续编辑本周课表" else "本周单次调课",
                summary = if (hasCourses) null else if (review.placed == 0)
                    "没有可预览的课程，可重新导入课表" else "本周没有排课，可直接编辑空格",
                onClick = onAdjust.takeIf { !busy && editsReady },
            )
            if (hasEdits) {
                HorizontalDivider()
                SettingsRow("撤销本周编辑", summary = "本周已编辑",
                    onClick = onUndo.takeIf { !busy && editsReady })
            }
        }
        SettingsSection("课表数据") {
            if (needCheck > 0) HintRow("$needCheck 条记录需核对，仍可导出", warn = true)
            error?.let { HintRow(it, warn = true) }
            exported?.let { HintRow("已导出\n$it") }
            operation?.let {
                LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 16.dp))
                HintRow(it)
            }
            SettingsRow("选课表文件", summary = "支持 .xls、.xlsx、.ics 和 .json，可在「课表来源」切换",
                onClick = onImport.takeIf { !busy })
            HorizontalDivider()
            SettingsRow(if (review != null) "导出 Excel" else if (error == null) "读取课表" else "重试读取",
                onClick = onExportOrReload.takeIf { !busy })
            HorizontalDivider()
            SettingsRow(
                "上课时间",
                summary = "所有周共用，可改每节的上下课时间",
                onClick = onPeriodTimes.takeIf { !busy },
            )
        }
        if (selected != null) ScheduleSources(sources, selected.id, busy, onSelectSource)
        SettingsSection("导入与校准") {
            if (loginExpired) {
                SettingsRow("重新登录学习通", summary = "作业同步需要重新登录",
                    onClick = onLogin.takeIf { !busy })
                HorizontalDivider()
            }
            // 获取文件与教程并排：都在系统浏览器里完成，App 不接触账号和页面。
            SettingsRow(
                title = "获取课表文件",
                summary = "在浏览器打开教务系统下载课表",
                onClick = onOpenCduPortal.takeIf { !busy },
                trailing = {
                    OutlinedButton(onClick = onTutorial, enabled = !busy,
                        modifier = Modifier.heightIn(min = 32.dp),
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                    ) { Text("获取教程", fontSize = 12.sp, maxLines = 1) }
                },
            )
            if (review != null && review.termStart == null) {
                HintRow("这份课表还没有开学日期，周次旁的日期无法显示")
            }
            if (review != null && selected?.imported == true) {
                HorizontalDivider()
                SettingsRow(
                    if (review.termStart == null) "校准本学期日期" else "重新校准本学期日期",
                    summary = "用于推算每周起止日期",
                    onClick = onCalibrate.takeIf { !busy },
                )
            }
        }
    }
}

@Composable
private fun ScheduleSources(sources: List<ScheduleSource>, selectedId: String, busy: Boolean, select: (ScheduleSource) -> Unit) {
    SettingsSection("课表来源") {
        val groups = sources.groupBy { it.review.term }.toSortedMap(reverseOrder())
        groups.entries.forEachIndexed { index, (term, group) ->
            if (index > 0) HorizontalDivider()
            Text(
                scheduleTermLabel(term).ifBlank { "未填写学期" },
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 2.dp),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val labelCounts = group.groupingBy { it.label }.eachCount()
            for ((row, source) in group.sortedWith(compareBy({ it.label }, { it.id })).withIndex()) {
                if (row > 0) HorizontalDivider(Modifier.padding(start = 16.dp))
                val current = source.id == selectedId
                SettingsRow(
                    title = source.label.ifBlank { "未命名课表" },
                    summary = scheduleSourceSummary(source, showCourses = labelCounts.getValue(source.label) > 1),
                    trailing = if (current) {
                        { Icon(Icons.Filled.Check, contentDescription = "当前使用", tint = MaterialTheme.colorScheme.primary) }
                    } else null,
                    onClick = if (!current && !busy) { { select(source) } } else null,
                )
            }
        }
    }
}

/** 给周次和日期预留宽度。窄屏仍可从周次菜单回本周。 */
internal fun weekReturnButtonWidth(available: Dp, fontScale: Float): Dp {
    val scale = fontScale.coerceAtLeast(1f)
    val button = 56.dp * scale
    val heading = 96.dp * scale
    return if (available >= (weekArrowWidth + button) * 2 + heading) button else 0.dp
}

@Composable
internal fun WeekNavigation(review: ScheduleReview, week: Int, today: LocalDate, busy: Boolean, select: (Int) -> Unit) {
    val current = review.currentWeek(today)
    val weeks = remember(review.totalWeeks) { (1..review.totalWeeks).toList() }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val returnWidth = weekReturnButtonWidth(maxWidth, LocalDensity.current.fontScale)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            WeekArrow("‹", "上一周", !busy && week > 1) { select(week - 1) }
            // 对称留位放在箭头内侧，箭头和网格共用页面边缘。
            Spacer(Modifier.width(returnWidth))
            ControlMenu(weeks, { if (it == current) "回本周 · 第 $it 周" else "第 $it 周" }, select, Modifier.weight(1f)) { show ->
                TextButton(onClick = show, enabled = !busy, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    contentPadding = PaddingValues(vertical = 2.dp)) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("第 $week 周 ▾", fontSize = 16.sp, lineHeight = 18.sp, fontWeight = FontWeight.Bold)
                        review.weekStart(week)?.let { start ->
                            Text("${start.format(controlDateFormat)}–${start.plusDays(6).format(controlDateFormat)}",
                                fontSize = 12.sp, lineHeight = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            // 「回本周」放在下一周左边：它紧贴周次，翻多了随手一点就回来；
            // 固定宽度占位，避免它出现/消失时左右箭头跟着跳。
            if (week != current && returnWidth > 0.dp) {
                TextButton(onClick = { select(current) }, enabled = !busy,
                    modifier = Modifier.width(returnWidth).heightIn(min = 48.dp),
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                ) { Text("回本周", fontSize = 13.sp, maxLines = 1, color = MaterialTheme.colorScheme.primary) }
            } else {
                Spacer(Modifier.width(returnWidth))
            }
            WeekArrow("›", "下一周", !busy && week < review.totalWeeks) { select(week + 1) }
        }
    }
}

@Composable
private fun WeekArrow(glyph: String, label: String, enabled: Boolean, action: () -> Unit) {
    IconButton(onClick = action, enabled = enabled, modifier = Modifier.size(weekArrowWidth)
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

/** 分组内的一行说明文字，不带底色块。 */
@Composable
private fun HintRow(text: String, warn: Boolean = false) {
    Text(
        text,
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
        style = MaterialTheme.typography.bodySmall,
        color = if (warn) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/**
 * 课表底部的格内字号一键调整：按 10% 一档增减，持久化到本机；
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
