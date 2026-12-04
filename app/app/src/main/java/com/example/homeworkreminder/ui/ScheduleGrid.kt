package com.example.homeworkreminder.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.homeworkreminder.R
import com.example.homeworkreminder.schedule.ScheduleRecord
import com.example.homeworkreminder.schedule.ScheduleReview
import com.example.homeworkreminder.schedule.SchoolPeriods
import com.example.homeworkreminder.schedule.WEEKDAYS
import com.example.homeworkreminder.schedule.WeeklyCellEdit
import com.example.homeworkreminder.schedule.WeeklyEdits
import java.time.LocalDateTime
import kotlin.math.roundToInt

private val courseTints = listOf(Color(0xFFE1EBFA), Color(0xFFDFEFE8), Color(0xFFF1E7F5), Color(0xFFF6ECD9))

/** 单格字号可调范围：与编辑弹窗一致；null 表示自动。 */
private const val MIN_TEXT_SP = 8
private const val MAX_TEXT_SP = 16

internal fun currentGridPeriod(review: ScheduleReview, week: Int, now: LocalDateTime): Int? {
    val start = review.weekStart(week) ?: return null
    if (week !in 1..review.totalWeeks || now.toLocalDate() !in start..start.plusDays(6)) return null
    val time = now.toLocalTime()
    return (1..SchoolPeriods.count).firstOrNull { time >= SchoolPeriods.start(it) && time < SchoolPeriods.end(it) }
}

@Composable
internal fun ScheduleGrid(
    review: ScheduleReview?, active: List<ScheduleRecord>, week: Int, now: LocalDateTime,
    modifier: Modifier,
    onCellEdit: ((Int, Int) -> Unit)? = null,
    cellEdits: List<WeeklyCellEdit> = emptyList(),
    textScale: Float = 1f,
    onImport: (() -> Unit)? = null,
    controls: @Composable () -> Unit,
) {
    if (review == null) {
        // 没有任何课表时这里就是整个页面：图形在上，一句结论，再给下一步怎么做。
        Column(
            modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            controls()
            Spacer(Modifier.height(40.dp))
            Image(
                painter = painterResource(R.drawable.ic_empty_schedule),
                contentDescription = null,
                modifier = Modifier.width(120.dp),
            )
            Spacer(Modifier.height(16.dp))
            Text(
                "页面正在修复中，请稍后重试",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(18.dp))
            Text(
                "403 Forbidden",
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
            )
            Text(
                "nginx",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            if (onImport != null) {
                Spacer(Modifier.height(28.dp))
                OutlinedButton(onClick = onImport, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text("导入课表")
                }
                Spacer(Modifier.height(4.dp))
            }
            Spacer(Modifier.height(12.dp))
            Text(
                "支持教务导出的 Excel（.xls）或本应用导出的 JSON。导入后可以校准本学期开学日期。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        return
    }
    val colors = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val scale = density.fontScale
    val weekStart = review.weekStart(week)
    val today = now.toLocalDate()
    val todayIndex = (0..6).firstOrNull { weekStart?.plusDays(it.toLong()) == today }
    val current = currentGridPeriod(review, week, now)
    val todayTint = colors.primary.copy(alpha = 0.12f)
    // 有 onCellEdit 即编辑模式：每格独立可点、不合并、不打开详情
    val editing = onCellEdit != null
    var detail by remember(review, week, active) { mutableStateOf<List<ScheduleRecord>>(emptyList()) }
    if (detail.isNotEmpty()) CourseDetails(detail, week) { detail = emptyList() }
    val scroll = rememberScrollState()
    LaunchedEffect(review, week) { scroll.scrollTo(0) }
    val measurer = rememberTextMeasurer()
    fun widthOf(text: String, style: TextStyle): Dp = with(density) {
        measurer.measure(text, style, maxLines = 1, softWrap = false).size.width.toDp()
    }
    val count = SchoolPeriods.count
    val header = 33.dp * scale.coerceAtLeast(1f)
    val dateStyle = TextStyle(fontSize = 10.sp, lineHeight = 12.sp)
    val weekdayStyle = TextStyle(fontSize = 11.sp, lineHeight = 13.sp, fontWeight = FontWeight.Bold)
    // 时间轴不再显示节次序号，只显示两行完整时间（开始 / 结束），字号固定、按实测宽度适配
    val timeSize = if (scale >= 1.3f) 9.sp else 10.sp
    val timeStyle = TextStyle(fontSize = timeSize, lineHeight = (timeSize.value * 1.15f).sp)
    val timeLineHeight = with(density) {
        measurer.measure("08:30", timeStyle, maxLines = 1, softWrap = false).size.height.toDp()
    }
    val tinyLineHeight = with(density) {
        measurer.measure(
            "课", TextStyle(fontSize = MIN_TEXT_SP.sp, lineHeight = (MIN_TEXT_SP * 1.2f).sp),
            maxLines = 1, softWrap = false,
        ).size.height.toDp()
    }
    val editByCell = remember(cellEdits) { cellEdits.associateBy { it.day to it.period } }
    // 单格字号：按坐标读取（8–16sp），null 自动；内容与该格课程对不上时不用它的字号
    fun sizesAt(record: ScheduleRecord, day: Int, period: Int): Pair<Int?, Int?> {
        val edit = editByCell[day to period] ?: return null to null
        if (edit.name.ifBlank { WeeklyEdits.UNTITLED } != record.name || edit.room != record.room) return null to null
        return edit.titleSizeSp?.coerceIn(MIN_TEXT_SP, MAX_TEXT_SP) to edit.roomSizeSp?.coerceIn(MIN_TEXT_SP, MAX_TEXT_SP)
    }
    fun keyAt(record: ScheduleRecord, day: Int, period: Int): CellKey {
        val (title, room) = sizesAt(record, day, period)
        return CellKey(record.name, record.room, record.teacher, title, room)
    }

    BoxWithConstraints(modifier.fillMaxWidth()) {
        // 时间轴：默认 10%/52dp 上限；实测两行时间更宽才加宽，避免末位裁切又不横向滚动
        val defaultAxis = (maxWidth * 0.10f).coerceAtMost(52.dp)
        // 窄列只影响课程块字号；时间轴始终显示完整的开始与结束时间
        val compact = isCompact(maxWidth, defaultAxis, scale)
        val axisNeeded = (1..count).maxOf { period ->
            val lines = timeLines(period)
            maxOf(widthOf(lines.first, timeStyle), widthOf(lines.second, timeStyle))
        } + 4.dp
        val axis = timeAxisWidth(maxWidth, axisNeeded)
        // 各列宽度按表头文字实测分配：周一“11/23”这类长日期不被裁切，其余列仍等分
        val dates = (0..6).map { weekStart?.plusDays(it.toLong()) }
        val dayNeeds = dates.mapIndexed { index, date ->
            val weekday = widthOf("周${WEEKDAYS[index].last()}", weekdayStyle)
            val day = date?.let { showsMonth(it.dayOfMonth, index, scale) } ?: false
            val label = date?.let { if (day) "${it.monthValue}/${it.dayOfMonth}" else "${it.dayOfMonth}" }
            maxOf(weekday, label?.let { widthOf(it, dateStyle) } ?: 0.dp) + 4.dp
        }
        val dayWidths = with(density) {
            val totalPx = constraints.maxWidth
            val axisPx = axis.roundToPx()
            val rest = totalPx - axisPx
            val px = allocateWidths(rest.toFloat(), dayNeeds.map { it.toPx() })
            // 逐列向下取整，余数给最后一列，保证七列总和不超过可用宽度
            val widths = IntArray(px.size) { px[it].toInt() }
            widths[widths.lastIndex] = rest - widths.dropLast(1).sum()
            widths.map { it.toDp() }
        }
        // 节高：按视口均分让 11 节同屏，下限为实测文字高度（两行时间 / 两行最小课程字）
        val minSlot = maxOf(timeLineHeight * 2 + 2.dp, tinyLineHeight * 2 + 8.dp)
        val slot = with(density) { rowSlot(maxHeight, header, count, minSlot).roundToPx().toDp() }
        val bodyHeight = GridRows.bodyHeight(slot, count)
        Column {
            Row(Modifier.fillMaxWidth().height(header).background(colors.surfaceContainer), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.width(axis), contentAlignment = Alignment.Center) { Text("时间", fontSize = 10.sp) }
                repeat(7) { index ->
                    val date = dates[index]
                    val isToday = index == todayIndex
                    Column(
                        Modifier.width(dayWidths[index]).fillMaxHeight().background(if (isToday) todayTint else Color.Transparent)
                            .semantics { if (isToday) stateDescription = "今天" },
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
                    ) {
                        Text("周${WEEKDAYS[index].last()}", fontSize = 11.sp, lineHeight = 13.sp,
                            fontWeight = if (isToday) FontWeight.Bold else FontWeight.Medium, maxLines = 1, softWrap = false)
                        if (date != null) {
                            Text(if (showsMonth(date.dayOfMonth, index, scale)) "${date.monthValue}/${date.dayOfMonth}" else "${date.dayOfMonth}",
                                color = colors.onSurfaceVariant, fontSize = 10.sp, lineHeight = 12.sp, maxLines = 1, softWrap = false)
                        }
                    }
                }
            }
            Column(Modifier.weight(1f).verticalScroll(scroll)) {
                Row(Modifier.fillMaxWidth()) {
                    Column(Modifier.width(axis)) {
                        for (period in 1..count) {
                            if (period == 5 || period == 9) {
                                Spacer(Modifier.height(GridRows.separator).fillMaxWidth().background(colors.surfaceContainer))
                            }
                            PeriodTimeLabel(period, current == period, slot, timeStyle)
                        }
                    }
                    repeat(7) { index ->
                        val day = index + 1
                        val records = active
                            .filter { it.day == day && it.from in 1..count && it.to in it.from..count }
                            .sortedBy { it.from }
                        // 逐节算内容签名：同一格有 2 门及以上课 → 签名列表 >1，属于真正重叠，不会被合并
                        val keysAt = HashMap<Int, List<CellKey>>()
                        val recordsByCell = HashMap<Int, List<ScheduleRecord>>()
                        for (period in 1..count) {
                            val covering = records.filter { period in it.from..it.to }
                            if (covering.isEmpty()) continue
                            keysAt[period] = covering.map { keyAt(it, day, period) }
                                .sortedWith(compareBy({ it.name }, { it.room }, { it.teacher }, { it.titleSizeSp }, { it.roomSizeSp }))
                            recordsByCell[period] = covering
                        }
                        val runs = if (editing) {
                            splitCells(count) { keysAt[it].orEmpty() }
                        } else {
                            mergeCells(count) { keysAt[it].orEmpty() }
                        }
                        Box(Modifier.width(dayWidths[index]).height(bodyHeight)
                            .background(if (index == todayIndex) todayTint else Color.Transparent)) {
                            Column(Modifier.fillMaxSize()) {
                                for (period in 1..count) {
                                    if (period == 5 || period == 9) {
                                        Spacer(Modifier.height(GridRows.separator).fillMaxWidth()
                                            .background(colors.outlineVariant.copy(alpha = 0.22f)))
                                    }
                                    Box(Modifier.height(slot).fillMaxWidth().gridLine(period, colors.outlineVariant, colors.outline))
                                }
                            }
                            runs.forEach { run ->
                                val primary = run.keys.first()
                                CourseTile(
                                    title = if (run.conflict) "冲突 · ${run.keys.size} 门" else primary.name,
                                    room = if (run.conflict) "" else primary.room,
                                    conflict = run.conflict,
                                    compact = compact,
                                    width = dayWidths[index],
                                    height = GridRows.height(run.from, run.to, slot, count),
                                    expandedTitle = run.to - run.from >= 2,
                                    titleSizeSp = run.keys.first().titleSizeSp,
                                    roomSizeSp = run.keys.first().roomSizeSp,
                                    textScale = textScale,
                                    modifier = Modifier.offset(y = GridRows.top(run.from, slot, count)),
                                    onClick = if (editing) {
                                        { onCellEdit?.invoke(day, run.from) }
                                    } else {
                                        {
                                            detail = if (run.conflict) {
                                                (run.from..run.to).flatMap { recordsByCell[it].orEmpty() }.distinct()
                                            } else {
                                                recordsByCell[run.from].orEmpty().take(1).map { it.copy(from = run.from, to = run.to) }
                                            }
                                        }
                                    },
                                )
                            }
                            // 有课的格子由课程块接收点击，空格在这里提供独立入口。
                            if (editing) {
                                Column(Modifier.fillMaxSize()) {
                                    for (period in 1..count) {
                                        if (period == 5 || period == 9) Spacer(Modifier.height(GridRows.separator))
                                        val cell = Modifier.height(slot).fillMaxWidth()
                                        if (!recordsByCell[period].isNullOrEmpty()) {
                                            Spacer(cell)
                                            continue
                                        }
                                        val (startTime, endTime) = timeLines(period)
                                        val emptyInteraction = remember { MutableInteractionSource() }
                                        val emptyPressed by emptyInteraction.collectIsPressedAsState()
                                        val emptyScale by animateFloatAsState(
                                            targetValue = if (emptyPressed && pressMotion) 0.94f else 1f,
                                            animationSpec = AppSpring,
                                            label = "empty cell press",
                                        )
                                        Box(
                                            cell.clickable(
                                                interactionSource = emptyInteraction,
                                                indication = LocalIndication.current,
                                            ) { onCellEdit?.invoke(day, period) }
                                                .graphicsLayer { scaleX = emptyScale; scaleY = emptyScale }
                                                .background(
                                                    if (emptyPressed) colors.primary.copy(alpha = 0.08f) else Color.Transparent,
                                                    RoundedCornerShape(10.dp),
                                                )
                                                .semantics { contentDescription = "${WEEKDAYS[index]} $startTime–$endTime，添加课程" },
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text("+", color = colors.primary.copy(alpha = 0.65f), fontSize = 14.sp)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                controls()
            }
        }
    }
}

private fun Modifier.gridLine(period: Int, weak: Color, strong: Color) = drawBehind {
    val dashed = period == 3 || period == 7
    val group = period == 5 || period == 9
    drawLine(
        if (group || dashed) strong.copy(alpha = 0.65f) else weak.copy(alpha = 0.34f),
        Offset.Zero, Offset(size.width, 0f),
        strokeWidth = (if (dashed) 1.5.dp else 1.dp).toPx(),
        pathEffect = if (dashed) PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())) else null,
    )
}

/** 时间轴一行：开始时间在上、结束时间在下，两行都完整显示，不加省略号。 */
@Composable
private fun PeriodTimeLabel(period: Int, isCurrent: Boolean, slot: Dp, style: TextStyle) {
    val colors = MaterialTheme.colorScheme
    val lines = timeLines(period)
    Box(
        Modifier.fillMaxWidth().height(slot).gridLine(period, colors.outlineVariant, colors.outline),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(lines.first, style = style, maxLines = 1, softWrap = false,
                color = if (isCurrent) colors.primary else colors.onSurface)
            Text(lines.second, style = style, maxLines = 1, softWrap = false,
                color = if (isCurrent) colors.primary else colors.onSurfaceVariant)
        }
        if (isCurrent) {
            Box(Modifier.align(Alignment.CenterStart).size(4.dp).background(colors.primary, CircleShape)
                .semantics { stateDescription = "当前节次" })
        }
    }
}

/**
 * 课程块：课名与地点都在卡内完整排版，尽量用满卡片高度。
 * 字号由大到小试着塞进卡片高度（单格字号覆盖优先）：课名先保住较大字号、地点靠缩小让位；
 * 最小字号仍放不下时，地点给一段可滚动的完整文字，绝不省略、也不只靠详情查看。
 */
@Composable
private fun CourseTile(
    title: String, room: String, conflict: Boolean, compact: Boolean,
    width: Dp, height: Dp, expandedTitle: Boolean, titleSizeSp: Int?, roomSizeSp: Int?,
    textScale: Float, modifier: Modifier, onClick: (() -> Unit)?,
) {
    val colors = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    // 按下时轻微内缩，松手回弹；这是基础按压反馈，不受设置页总开关影响。
    val pressInteraction = remember { MutableInteractionSource() }
    val pressed by pressInteraction.collectIsPressedAsState()
    val motion = pressMotion
    val pressScale by animateFloatAsState(
        targetValue = if (pressed && motion) 0.96f else 1f,
        animationSpec = AppSpring,
        label = "course tile press",
    )
    val base = if (compact) 10f else 11f
    // 自动字号只向下让位，不超过常规基线，避免相邻卡片忽大忽小；
    // 再乘上底部一键调整的倍率，并限制在可读范围内。
    fun scaled(sizeSp: Float) = ((sizeSp * textScale).coerceIn(MIN_TEXT_SP.toFloat(), 24f) * 2f)
        .roundToInt() / 2f
    val autoSizes = listOf(base, base - 1f, base - 2f).map(::scaled).distinct().sortedDescending()
    val titleSizes = titleSizeSp?.let { listOf(scaled(it.toFloat())) } ?: autoSizes
    val roomSizes = roomSizeSp?.let { listOf(scaled(it.toFloat())) } ?: autoSizes
    val textWidthPx = with(density) { (width - 6.dp).toPx().coerceAtLeast(1f) }.toInt()
    val innerHeightPx = with(density) { (height - 8.dp).toPx().coerceAtLeast(1f) }
    val gapPx = with(density) { if (room.isBlank()) 0f else 2.dp.toPx() }

    fun tileStyle(sizeSp: Float) = TextStyle(
        fontSize = sizeSp.sp, lineHeight = (sizeSp * 1.2f).sp, letterSpacing = 0.sp,
    )
    fun titleStyle(sizeSp: Float) = tileStyle(sizeSp).copy(fontWeight = FontWeight.SemiBold)
    fun measure(text: String, style: TextStyle, maxLines: Int = Int.MAX_VALUE) = measurer.measure(
        text = text,
        style = style,
        overflow = TextOverflow.Clip,
        softWrap = true,
        maxLines = maxLines,
        constraints = Constraints(maxWidth = textWidthPx),
    )

    val (fit, titleLines) = remember(title, room, textWidthPx, innerHeightPx, titleSizeSp, roomSizeSp, textScale, compact, expandedTitle, density, measurer) {
        fun fitWithTitleLines(lines: Int) = fitCellText(
            available = innerHeightPx,
            gap = gapPx,
            titleSizes = titleSizes,
            roomSizes = roomSizes,
            titleHeight = { measure(title, titleStyle(it), lines).size.height.toFloat() },
            roomHeight = { if (room.isBlank()) 0f else measure(room, tileStyle(it)).size.height.toFloat() },
        )
        val limits = if (expandedTitle) listOf(Int.MAX_VALUE, 6, 4, 3, 2, 1) else listOf(3, 2, 1)
        limits.asSequence().map { fitWithTitleLines(it) to it }
            .firstOrNull { it.first.fits || it.second == 1 }!!
    }

    Surface(
        modifier = modifier.height(height).fillMaxWidth()
            .graphicsLayer { scaleX = pressScale; scaleY = pressScale }
            .then(
                if (onClick != null) {
                    Modifier.clickable(
                        interactionSource = pressInteraction,
                        indication = LocalIndication.current,
                        onClick = onClick,
                    )
                } else Modifier,
            )
            .padding(1.dp),
        shape = RoundedCornerShape(12.dp),
        color = if (conflict) colors.errorContainer else courseTints[Math.floorMod(title.hashCode(), courseTints.size)],
        contentColor = if (conflict) colors.onErrorContainer else Color(0xFF20344C),
    ) {
        Column(
            Modifier.clipToBounds().padding(horizontal = 2.dp, vertical = 3.dp)
                .then(if (!fit.fits) Modifier.verticalScroll(rememberScrollState()) else Modifier),
        ) {
            Text(
                title,
                style = titleStyle(fit.titleSizeSp),
                maxLines = titleLines,
                overflow = TextOverflow.Ellipsis,
            )
            if (room.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    room,
                    style = tileStyle(fit.roomSizeSp),
                    color = Color(0xFF48576A),
                    softWrap = true,
                    overflow = TextOverflow.Clip,
                )
            }
        }
    }
}

@Composable
private fun CourseDetails(detail: List<ScheduleRecord>, week: Int, dismiss: () -> Unit) {
    AnimatedDialog(onDismiss = dismiss) {
        Column(Modifier.padding(start = 24.dp, end = 24.dp, top = 20.dp, bottom = 8.dp)) {
            Text(
                if (detail.size > 1) "重叠课程" else "课程详情",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(12.dp))
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                detail.forEach { course ->
                    Text(course.name, style = MaterialTheme.typography.titleMedium)
                    Text("第 $week 周 · ${course.dayLabel} · ${SchoolPeriods.start(course.from)}–${SchoolPeriods.end(course.to)}")
                    Text("教室：${course.room.ifBlank { "未提供" }}")
                    if (course.teacher.isNotBlank()) Text("教师：${course.teacher}")
                    if (course.reasons.isNotBlank()) Text(course.reasons)
                    if (detail.size > 1) HorizontalDivider()
                }
            }
            Spacer(Modifier.height(8.dp))
            TextButton(onClick = dismiss, modifier = Modifier.align(Alignment.End)) { Text("关闭") }
        }
    }
}
