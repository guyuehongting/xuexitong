package com.example.homeworkreminder.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.homeworkreminder.schedule.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.DateTimeFormatter

private const val XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
private val dateFormat = DateTimeFormatter.ofPattern("MM/dd")

@Composable
fun ScheduleScreen(signedIn: Boolean, loginExpired: Boolean, onLogin: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val repo = remember(context) { ScheduleRepository(context.applicationContext) }
    val scope = rememberCoroutineScope()
    var sources by remember { mutableStateOf<List<ScheduleSource>>(emptyList()) }
    var selectedId by rememberSaveable { mutableStateOf("built-in") }
    var week by rememberSaveable { mutableIntStateOf(0) }
    var pendingId by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingWeek by rememberSaveable { mutableIntStateOf(0) }
    var pendingUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    var loadingSources by remember { mutableStateOf(true) }
    var request by remember { mutableIntStateOf(0) }
    var operation by remember { mutableStateOf<String?>("正在读取本地课表…") }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    var exported by rememberSaveable { mutableStateOf<String?>(null) }
    val selected = sources.firstOrNull { it.id == selectedId } ?: sources.firstOrNull()
    val review = selected?.review
    val selectedWeek = review?.let { if (week in 1..it.totalWeeks) week else it.currentWeek() } ?: 1

    fun choose(source: ScheduleSource) {
        selectedId = source.id
        week = source.review.currentWeek()
        error = null
        exported = null
    }

    LaunchedEffect(request) {
        loadingSources = true
        operation = "正在读取本地课表…"
        try {
            sources = repo.sources()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            error = "未能读取本地课表，请重试或手动导入。"
        } finally {
            loadingSources = false
            operation = null
        }
    }

    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            operation = "正在读取并核对课表…"
            error = null
            exported = null
            try {
                val imported = repo.importDocument(uri, sources.firstOrNull { !it.imported }?.review)
                sources = (sources.filterNot { it.id == imported.id } + imported)
                choose(imported)
            } catch (e: CancellationException) {
                throw e
            } catch (e: ScheduleImportError) {
                error = "导入失败：${e.message}"
            } catch (_: Exception) {
                error = "导入失败：无法读取或保存该文件，请重新选择。"
            } finally {
                operation = null
            }
        }
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(XLSX)) { uri ->
        pendingUri = uri
        if (uri == null) pendingId = null
    }
    LaunchedEffect(pendingUri, loadingSources) {
        val uri = pendingUri ?: return@LaunchedEffect
        if (loadingSources) return@LaunchedEffect
        val target = sources.firstOrNull { it.id == pendingId }?.review
        operation = "正在生成 Excel…"
        error = null
        exported = null
        try {
            if (target == null || pendingWeek !in 1..target.totalWeeks) {
                error = "导出失败：课表已变更，请重新选择课表。"
            } else {
                exported = repo.exportDocument(uri, target, pendingWeek)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            error = "导出失败：无法写入所选位置，请换一个文件夹重试。"
        } finally {
            pendingUri = null
            pendingId = null
            operation = null
        }
    }

    val busy = operation != null || pendingId != null
    Column(modifier.fillMaxSize()) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text("周课表", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                Text(selected?.let { "数据来源：${it.label}" } ?: "数据来源：本地课表", style = MaterialTheme.typography.bodyMedium)
                val connection = when {
                    loginExpired -> "学习通登录已失效 · 不影响本地课表"
                    signedIn -> "学习通已有登录记录 · 课表未接入在线读取"
                    else -> "学习通未登录 · 导入教务 .xls 或项目 .json 无需登录"
                }
                Text(connection, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (loginExpired) TextButton(onClick = onLogin, enabled = !busy, contentPadding = PaddingValues(horizontal = 0.dp)) {
                    Text("重新登录学习通（作业同步）")
                }
            }
            if (review != null) {
                val sourceOptions = sources.sortedWith(compareByDescending<ScheduleSource> { it.review.term }.thenBy { it.label })
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ChoiceMenu("学期：${review.term}", sourceOptions, busy, { "${it.review.term} · ${it.label}" }, { choose(it) }, Modifier.weight(1f))
                    ChoiceMenu("第 $selectedWeek 周", (1..review.totalWeeks).toList(), busy, { "第 $it 周" }, {
                        week = it; exported = null
                    }, Modifier.weight(0.65f))
                }
                review.weekStart(selectedWeek)?.let { start ->
                    Text("${start.format(dateFormat)} – ${start.plusDays(6).format(dateFormat)}", style = MaterialTheme.typography.titleSmall)
                }
                if (review.termStart == null) Text("源文件未提供开学日期，按周次查看。", style = MaterialTheme.typography.bodySmall)
                val active = remember(review, selectedWeek) { review.inWeek(selectedWeek) }
                if (active.isEmpty()) {
                    StatusText(if (review.placed == 0) "没有可预览的课程。可重新导入，或导出明细核对。" else "本周没有排课，可切换周次查看。", false)
                } else {
                    WeekGrid(review, active, selectedWeek)
                }
                ReviewSummary(review)
            }
        }
        HorizontalDivider()
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            error?.let { StatusText(it, true) }
            exported?.let { StatusText("已导出\n$it", false) }
            operation?.let {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(it, style = MaterialTheme.typography.bodySmall)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = { open.launch(arrayOf("*/*")) }, enabled = !busy, modifier = Modifier.weight(1f)) { Text("手动导入") }
                Button(onClick = {
                    if (selected == null) {
                        error = null
                        request++
                    } else {
                        pendingId = selected.id
                        pendingWeek = selectedWeek
                        save.launch(selected.review.exportName(selectedWeek))
                    }
                }, enabled = !busy, modifier = Modifier.weight(1f)) {
                    Text(if (review != null) "导出 Excel" else if (error == null) "读取课表" else "重试读取")
                }
            }
        }
    }
}

@Composable
private fun StatusText(text: String, error: Boolean) {
    val colors = MaterialTheme.colorScheme
    Text(text, Modifier.fillMaxWidth().background(if (error) colors.errorContainer else colors.surfaceContainerHigh,
        RoundedCornerShape(10.dp)).padding(12.dp), color = if (error) colors.onErrorContainer else colors.onSurface,
        style = MaterialTheme.typography.bodyMedium)
}

@Composable
private fun <T> ChoiceMenu(title: String, choices: List<T>, busy: Boolean, label: (T) -> String, select: (T) -> Unit,
                           modifier: Modifier = Modifier) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier) {
        OutlinedButton(onClick = { expanded = true }, enabled = !busy, modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 10.dp)) {
            Text("$title ▾", maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }
        DropdownMenu(expanded, { expanded = false }, modifier = Modifier.heightIn(max = 360.dp)) {
            choices.forEach { choice -> DropdownMenuItem(text = { Text(label(choice)) }, onClick = { expanded = false; select(choice) }) }
        }
    }
}

@Composable
private fun WeekGrid(review: ScheduleReview, active: List<ScheduleRecord>, week: Int) {
    val colors = MaterialTheme.colorScheme
    val start = review.weekStart(week)
    val maxPeriod = maxOf(review.periods.maxOfOrNull { it.n } ?: 0, active.maxOf { it.to })
    val byDay = remember(active) { active.groupBy { it.day } }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("节次 × 星期 · 横滑查看完整一周", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        Column(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).width(64.dp + 104.dp * 7)) {
            Row(Modifier.background(colors.surfaceContainerHigh)) {
                GridText("节次", Modifier.width(64.dp), bold = true)
                WEEKDAYS.forEachIndexed { i, day ->
                    val date = start?.plusDays(i.toLong())
                    GridText(day + (date?.let { "\n${it.format(dateFormat)}" } ?: ""), Modifier.width(104.dp)
                        .background(if (date == LocalDate.now()) colors.primaryContainer else colors.surfaceContainerHigh), bold = true)
                }
            }
            for (period in 1..maxPeriod) {
                HorizontalDivider()
                Row(Modifier.height(IntrinsicSize.Min)) {
                    val time = review.periods.firstOrNull { it.n == period }?.time?.substringBefore('–').orEmpty()
                    GridText("$period" + if (time.isBlank()) "" else "\n$time", Modifier.width(64.dp).fillMaxHeight().background(colors.surfaceContainerLow), true)
                    for (day in 1..7) {
                        val slots = byDay[day].orEmpty().filter { period in it.from..it.to }
                        val tint = when {
                            slots.size > 1 -> colors.errorContainer
                            slots.isNotEmpty() -> colors.secondaryContainer
                            else -> colors.surface
                        }
                        Box(Modifier.width(104.dp).fillMaxHeight().padding(1.dp).background(tint, RoundedCornerShape(5.dp))) {
                            val display = slots.take(3).joinToString("\n") { r -> listOf(r.name, r.room).filter { it.isNotBlank() }.joinToString(" · ") } +
                                if (slots.size > 3) "\n另 ${slots.size - 3} 条" else ""
                            GridText(display, Modifier.fillMaxWidth(), bold = slots.size > 1)
                        }
                    }
                }
            }
            HorizontalDivider()
        }
    }
}

@Composable
private fun GridText(text: String, modifier: Modifier, bold: Boolean = false) {
    Text(text, modifier.heightIn(min = 48.dp).padding(horizontal = 7.dp, vertical = 7.dp),
        style = MaterialTheme.typography.bodySmall, fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal,
        maxLines = 8, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
}

@Composable
private fun ReviewSummary(review: ScheduleReview) {
    val issues = remember(review) { review.records.filter { it.status != "正常" } }
    var visible by remember(review) { mutableIntStateOf(4) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("核对结果", style = MaterialTheme.typography.titleMedium)
        Text("可排课 ${review.placed} 条 · 异常 ${review.anomalies} 条 · 冲突 ${review.conflicts} 条" +
            if (review.duplicateCount > 0) " · 已去重 ${review.duplicateCount} 条" else "", style = MaterialTheme.typography.bodySmall)
        if (issues.isNotEmpty()) {
            Text("部分记录需核对，仍可导出。核对明细会保留原文。", style = MaterialTheme.typography.bodySmall)
            issues.take(visible).forEach { item ->
                HorizontalDivider()
                Column(Modifier.padding(vertical = 3.dp)) {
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
