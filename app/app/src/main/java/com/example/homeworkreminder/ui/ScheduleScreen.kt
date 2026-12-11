package com.example.homeworkreminder.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.example.homeworkreminder.schedule.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.LocalDateTime

private const val XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
/** 成都大学官方入口：VPN 门户；登录后进数智教务「我的课表 → 打印」导出 Excel。 */
private const val CDU_PORTAL_URL = "https://vpn.cdu.edu.cn/portal/#!/login"
internal fun openSchedulePortal(context: Context) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(CDU_PORTAL_URL)))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, "没有找到可打开网页的浏览器，请安装或用系统浏览器打开。", Toast.LENGTH_LONG).show()
    }
}
private const val EXTERNAL_STORAGE_PROVIDER = "com.android.externalstorage.documents"
// 输入里的控制字符会被清掉，所以这两个分隔符不会出现在存档里。
private const val CELL_SEPARATOR = "\u0002"
private const val FIELD_SEPARATOR = "\u0001"
private const val SAVE_FAILED = "未能保存本周编辑，草稿已保留，请重试。"
private const val WEEK_EDITS_READ_FAILED = "未能读取本周编辑，已保留当前显示。请重试。"

/**
 * 串行写盘队列：后一次写等前一次写完再开始，避免快速连改时旧草稿覆盖新草稿。
 * 写盘本身用 NonCancellable 包住，界面重组或退到后台不会把写到一半的文件丢掉。
 */
private class EditWriteQueue {
    private var last: Job? = null

    fun submit(scope: CoroutineScope, write: suspend () -> Unit, fail: () -> Unit, finish: () -> Unit) {
        val previous = last
        last = scope.launch {
            try {
                previous?.join()
                withContext(NonCancellable) { write() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                fail()
            } finally {
                finish()
            }
        }
    }
}

/**
 * 下载目录在 DocumentsUI 里的 document id（通常是 `primary:Download`）。
 * 平台只把它当定位提示，取不到或对不上就返回 null，选择器照常打开。
 */
internal fun downloadFolderDocumentId(storageRoot: String, downloadPath: String): String? {
    val root = storageRoot.trimEnd('/')
    val download = downloadPath.trimEnd('/')
    if (root.isEmpty() || !download.startsWith("$root/")) return null
    val relative = download.removePrefix("$root/").trim('/')
    return relative.takeIf { it.isNotEmpty() }?.let { "primary:$it" }
}

@Suppress("DEPRECATION")
private fun downloadFolderUri(): Uri? = runCatching {
    val storage = Environment.getExternalStorageDirectory()
    val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
    val id = downloadFolderDocumentId(storage.absolutePath, downloads.absolutePath) ?: return@runCatching null
    DocumentsContract.buildDocumentUri(EXTERNAL_STORAGE_PROVIDER, id)
}.getOrNull()

// 各 ROM 对 .xlsx、.ics 等的 MIME 标记不同，文件内容由导入器识别。
private val scheduleImportMimeTypes = arrayOf("*/*")

/** 「选课表文件」选择器优先打开下载目录。 */
private class OpenScheduleDocument : ActivityResultContracts.OpenDocument() {
    override fun createIntent(context: Context, input: Array<String>): Intent =
        super.createIntent(context, input).apply {
            downloadFolderUri()?.let { putExtra(DocumentsContract.EXTRA_INITIAL_URI, it) }
        }
}

internal val weekDraftSaver: Saver<List<WeeklyCellEdit>?, String> = Saver(
    save = { draft ->
        if (draft == null) "0" else "1" + draft.joinToString(CELL_SEPARATOR) { cell ->
            listOf(cell.day, cell.period, cell.name, cell.room, cell.teacher, cell.titleSizeSp ?: -1, cell.roomSizeSp ?: -1)
                .joinToString(FIELD_SEPARATOR)
        }
    },
    restore = { text ->
        if (!text.startsWith("1")) null
        else text.drop(1).split(CELL_SEPARATOR).filter { it.isNotEmpty() }.mapNotNull { record ->
            val fields = record.split(FIELD_SEPARATOR)
            if (fields.size != 7) return@mapNotNull null
            WeeklyCellEdit(
                day = fields[0].toIntOrNull() ?: return@mapNotNull null,
                period = fields[1].toIntOrNull() ?: return@mapNotNull null,
                name = fields[2],
                room = fields[3],
                teacher = fields[4],
                titleSizeSp = fields[5].toIntOrNull()?.takeIf { it > 0 },
                roomSizeSp = fields[6].toIntOrNull()?.takeIf { it > 0 },
            )
        }
    },
)

private fun ScheduleReview?.recordsWithEdits(week: Int, edits: List<WeeklyCellEdit>): List<ScheduleRecord> =
    this?.let { review ->
        runCatching { review.withWeekEdits(week, edits) }.getOrElse { review.inWeek(week) }
    }.orEmpty()

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScheduleScreen(
    loginExpired: Boolean,
    onLogin: () -> Unit,
    modifier: Modifier = Modifier,
    onEditingChange: (Boolean) -> Unit = {},
) {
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
    val selected = selectedScheduleSource(sources, selectedId)
    val review = selected?.review
    val selectedWeek = review?.let { if (week in 1..it.totalWeeks) week else it.currentWeek() } ?: 1
    // 逐周缓存读盘结果：切到已读过的周立刻出图，没读过的周先显示「原课表」而不是空白，
    // 同时绝不把上一周的逐周编辑套到新的一周上（那会显示成错误的调课）。
    val weekEditCache = remember(selected?.id) { mutableStateMapOf<Int, List<WeeklyCellEdit>>() }
    val edits = weekEditCache[selectedWeek].orEmpty()
    var editsReady by remember(selected?.id, selectedWeek) {
        mutableStateOf(selected == null || weekEditCache.containsKey(selectedWeek))
    }
    fun setWeekEdits(target: Int, cells: List<WeeklyCellEdit>) {
        weekEditCache[target] = cells
    }
    var draft by rememberSaveable(selected?.id, selectedWeek, stateSaver = weekDraftSaver) {
        mutableStateOf<List<WeeklyCellEdit>?>(null)
    }
    var editWrites by remember { mutableIntStateOf(0) }
    val editSaving = editWrites > 0
    val editWriter = remember { EditWriteQueue() }
    /** 进入编辑前的已存内容：即时落盘后，「放弃修改」靠它写回去。 */
    // 和草稿一起过重建：进程被系统回收后回来，草稿还在、基线没了，按返回就会跳过
    // 「放弃本周编辑？」直接退出，改过的东西也留在课表里。
    var editBaseline by rememberSaveable(selected?.id, selectedWeek, stateSaver = weekDraftSaver) {
        mutableStateOf<List<WeeklyCellEdit>?>(null)
    }
    var editNotice by rememberSaveable { mutableStateOf<String?>(null) }
    var discardAsk by remember { mutableStateOf(false) }
    var cellTarget by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var more by rememberSaveable { mutableStateOf(false) }
    var tutorial by remember { mutableStateOf(false) }
    var calibration by remember { mutableStateOf<ScheduleSource?>(null) }
    var periodTimes by remember { mutableStateOf(false) }
    var calibrationError by remember { mutableStateOf<String?>(null) }
    var calibrating by remember { mutableStateOf(false) }
    var textScale by remember { mutableFloatStateOf(repo.gridTextScale()) }

    LaunchedEffect(selected, selectedWeek) {
        if (selected != null) {
            editsReady = weekEditCache.containsKey(selectedWeek)
            try {
                setWeekEdits(selectedWeek, repo.readWeekEdits(selected, selectedWeek))
                editsReady = true
                if (error == WEEK_EDITS_READ_FAILED) error = null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                error = WEEK_EDITS_READ_FAILED
            }
        }
    }

    fun openCduPortal() = openSchedulePortal(context)

    fun choose(source: ScheduleSource) {
        if (operation != null) return
        operation = "正在保存课表选择…"
        error = null
        exported = null
        scope.launch {
            try {
                repo.rememberSource(source.id)
                selectedId = source.id
                week = source.review.currentWeek()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                error = "未能保存当前课表选择。"
            } finally {
                operation = null
            }
        }
    }

    /** 用本地今天 + 用户确认的周次/星期回推第 1 周周一，并随课表保存。 */
    fun applyCalibration(source: ScheduleSource, today: LocalDate, weekNumber: Int, dayOfWeek: Int, term: String) {
        if (calibrating) return
        calibrationError = null
        val start = WeekCalibration.termStart(today, weekNumber, dayOfWeek)
        calibrating = true
        scope.launch {
            try {
                val updated = repo.calibrate(source, start, term)
                sources = sources.filterNot { it.id == updated.id } + updated
                selectedId = updated.id
                week = weekNumber
                exported = null
                calibration = null
                error = null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                calibrationError = "未能保存，原课表和校准未更改。请重试。"
            } finally {
                calibrating = false
            }
        }
    }

    fun changeTextScale(delta: Float) {
        val next = nextGridTextScale(textScale, delta)
        if (next == textScale) return
        textScale = next
        scope.launch { repo.rememberGridTextScale(next) }
    }

    fun exitEdit() {
        draft = null
        editBaseline = null
        editNotice = null
    }

    /**
     * 把整周草稿立刻落盘。写盘串行执行，快速连改也不会被旧内容覆盖；
     * 失败保留草稿并给出可重试的提示，不静默吞掉。
     */
    fun persist(cells: List<WeeklyCellEdit>, failure: String = SAVE_FAILED, afterSuccess: (() -> Unit)? = null) {
        val source = selected ?: return
        val targetWeek = selectedWeek
        editWrites += 1
        editNotice = null
        editWriter.submit(scope,
            write = {
                repo.saveWeekEdits(source, targetWeek, cells)
                if (selectedId == source.id) {
                    setWeekEdits(targetWeek, cells)
                    exported = null
                }
                afterSuccess?.invoke()
            },
            fail = { editNotice = failure },
            finish = { editWrites -= 1 },
        )
    }

    /** 有改动就先确认；没改动直接退出，什么都不写。 */
    fun requestExitEdit() {
        if (editSaving) return
        val baseline = editBaseline
        if (WeekEditDraft.needsDiscardConfirm(draft, baseline)) discardAsk = true else exitEdit()
    }

    fun startEdit() {
        more = false
        if (!editsReady || editSaving || selected == null) return
        error = null
        editNotice = null
        // 留一份进入编辑前的快照：改格子会即时落盘，「放弃修改」靠它回滚。
        editBaseline = edits
        draft = edits
    }

    /** 改一格就存一次：不点任何按钮、直接从最近任务划掉也不会丢。 */
    fun editCell(next: List<WeeklyCellEdit>) {
        draft = next
        persist(next)
    }

    /** 顶栏「保存」：确认已落盘后退出编辑模式。 */
    fun finishEdit() {
        if (editSaving) return
        val current = draft ?: return exitEdit()
        if (current != edits) persist(current) { exitEdit() } else exitEdit()
    }

    /** 放弃本次修改：把进入编辑前的已存内容写回去，磁盘上也回到原样。 */
    fun discardEdits() {
        discardAsk = false
        val baseline = editBaseline
        if (baseline == null || draft == baseline) return exitEdit()
        draft = baseline
        persist(baseline, failure = "未能撤销本次修改，请重试。") { exitEdit() }
    }

    LaunchedEffect(request) {
        loadingSources = true
        operation = "正在读取本地课表…"
        try {
            val (loaded, restored) = repo.loadSources()
            sources = loaded
            if (selectedId != restored?.id) week = 0
            selectedId = restored?.id ?: "built-in"
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            error = "本地课表读取失败，可在「更多」里重新导入。"
        } finally {
            loadingSources = false
            operation = null
        }
    }

    val open = rememberLauncherForActivityResult(OpenScheduleDocument()) { uri ->
        if (uri != null) scope.launch {
            operation = "正在读取并核对课表…"
            error = null
            exported = null
            try {
                val imported = repo.importDocument(uri)
                sources = sources.filterNot { it.id == imported.id } + imported
                selectedId = imported.id
                week = imported.review.currentWeek()
                more = false
                if (imported.review.termStart == null) {
                    calibrationError = null
                    calibration = imported
                }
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
        val target = sources.firstOrNull { it.id == pendingId }
        operation = "正在生成 Excel…"
        error = null
        exported = null
        try {
            if (target == null || pendingWeek !in 1..target.review.totalWeeks) {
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

    val busy = operation != null || pendingId != null || editSaving
    val now by produceState(LocalDateTime.now()) {
        while (true) {
            value = LocalDateTime.now()
            delay(1_000)
        }
    }
    val today = now.toLocalDate()
    val shownEdits = draft ?: edits
    val active = remember(review, selectedWeek, shownEdits) {
        review.recordsWithEdits(selectedWeek, shownEdits)
    }
    val weekRecords = remember(review, selectedWeek) { review?.inWeek(selectedWeek).orEmpty() }
    val editing = draft != null

    LaunchedEffect(editing) { onEditingChange(editing) }
    DisposableEffect(Unit) { onDispose { onEditingChange(false) } }
    BackHandler(enabled = editing) { requestExitEdit() }

    if (editing && review != null) {
        Column(modifier.fillMaxSize()) {
            WeekEditTopBar(
                week = selectedWeek,
                weekStart = review.weekStart(selectedWeek),
                saving = editSaving,
                notice = editNotice,
                cancel = ::requestExitEdit,
                periods = { periodTimes = true },
                save = ::finishEdit,
            )
            ScheduleGrid(
                review, active, selectedWeek, now, Modifier.weight(1f),
                onCellEdit = { day, period -> if (!editSaving) cellTarget = day to period },
                cellEdits = shownEdits,
                textScale = textScale,
            )
        }
    } else {
        Column(modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                TypewriterTitle("本周课表", Modifier.weight(1f))
                if (review != null) TextButton(onClick = ::startEdit, enabled = !busy && editsReady) {
                    Text(if (edits.isNotEmpty()) "继续编辑" else "编辑")
                }
                TextButton(onClick = { more = true }) { Text("更多") }
            }
            when {
                loadingSources -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
                review == null -> ScheduleEmpty(Modifier.weight(1f).fillMaxWidth(), canImport = !busy, error = error) {
                    open.launch(scheduleImportMimeTypes)
                }
                else -> key(selected.id) {
                    WeekNavigation(review, selectedWeek, today, busy) {
                        week = it
                        exported = null
                    }
                    if (error == WEEK_EDITS_READ_FAILED) {
                        Text(
                            WEEK_EDITS_READ_FAILED,
                            Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    BrowsingScheduleGrid(review, selectedWeek, now, edits, textScale, Modifier.weight(1f).fillMaxWidth())
                }
            }
        }
        if (more) ModalBottomSheet(
            onDismissRequest = { more = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surface,
        ) {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text("课表管理", Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.titleMedium)
                    if (review != null) GridTextToolbar(textScale, !busy) { changeTextScale(it) }
                    ScheduleControls(
                        sources = sources,
                        selected = selected,
                        loginExpired = loginExpired,
                        busy = busy,
                        editsReady = editsReady,
                        hasEdits = edits.isNotEmpty(),
                        hasCourses = active.isNotEmpty(),
                        error = error,
                        exported = exported,
                        operation = operation,
                        onSelectSource = ::choose,
                        onAdjust = ::startEdit,
                        onUndo = {
                            if (selected != null && editsReady && !busy) {
                                editWrites += 1
                                scope.launch {
                                    try {
                                        repo.saveWeekEdits(selected, selectedWeek, emptyList())
                                        setWeekEdits(selectedWeek, emptyList())
                                        error = null
                                    } catch (cancelled: CancellationException) {
                                        throw cancelled
                                    } catch (_: Exception) {
                                        error = "未能撤销本周编辑，请重试。"
                                    } finally {
                                        editWrites -= 1
                                    }
                                }
                            }
                        },
                        onImport = { open.launch(scheduleImportMimeTypes) },
                        onExportOrReload = {
                            if (selected == null) {
                                error = null
                                request++
                            } else {
                                pendingId = selected.id
                                pendingWeek = selectedWeek
                                save.launch(selected.review.exportName(selectedWeek))
                            }
                        },
                        onOpenCduPortal = ::openCduPortal,
                        onTutorial = { tutorial = true },
                        onCalibrate = {
                            more = false
                            calibrationError = null
                            calibration = selected
                        },
                        onPeriodTimes = {
                            more = false
                            periodTimes = true
                        },
                        onLogin = onLogin,
                    )
            }
        }
    }

    val target = cellTarget
    if (target != null && editing) {
        val (day, period) = target
        val occupants = WeekEditDraft.occupants(weekRecords, day, period)
        val prefill = WeekEditDraft.prefill(shownEdits, weekRecords, day, period)
        WeekCellEditDialog(
            week = selectedWeek,
            day = day,
            period = period,
            prefill = prefill,
            conflicts = occupants.size,
            dismiss = { cellTarget = null },
            confirm = { cell, up, down ->
                // 填了复制格数就铺到相邻节次；清空时只清这一格，不往旁边传播。
                val next = if (up > 0 || down > 0) {
                    WeekEditDraft.spread(shownEdits, day, period, cell, up, down, SchoolPeriods.count)
                } else {
                    WeekEditDraft.merge(shownEdits, day, period, cell, prefill, occupants)
                }
                cellTarget = null
                // 确认一格就落盘：不点顶栏按钮、直接划掉或退出也不会丢。
                if (next != shownEdits) editCell(next)
            },
        )
    }

    if (discardAsk) {
        AnimatedConfirmDialog(
            title = "放弃本周编辑？",
            onDismiss = { discardAsk = false },
            dismissLabel = "继续编辑",
            confirmLabel = "放弃修改",
            onConfirm = ::discardEdits,
        ) {
            Text("这一周未保存的修改会丢失，课表回到上次保存的样子。")
        }
    }

    if (periodTimes) {
        PeriodTimesDialog(
            dismiss = { periodTimes = false },
            save = { rows ->
                // 改回和学校一致的作息就不落存档，下次读到的仍是默认。
                val custom = rows?.takeUnless { it == SchoolPeriods.defaultTimes() }
                PeriodTimesStore.save(context, custom)
                SchoolPeriods.applyCustom(custom)
                periodTimes = false
            },
        )
    }

    calibration?.let { source ->
        WeekCalibrationDialog(
            totalWeeks = source.review.totalWeeks,
            initialTerm = source.review.term,
            initialWeek = WeekCalibration.defaultWeek(
                (sources.firstOrNull { it.id == source.id }?.review?.termStart ?: source.review.termStart)
                    ?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
                today, source.review.totalWeeks,
            ),
            initialDayOfWeek = WeekCalibration.dayOfWeek(today),
            saving = calibrating,
            today = today,
            onDismiss = { if (!calibrating) calibration = null },
            error = calibrationError,
            onConfirm = { weekNumber, dayOfWeek, term -> applyCalibration(source, today, weekNumber, dayOfWeek, term) },
        )
    }

    if (tutorial) ScheduleTutorialDialog { tutorial = false }
}

private data class DisplayedScheduleWeek(val number: Int, val edits: List<WeeklyCellEdit>)

@Composable
private fun BrowsingScheduleGrid(
    review: ScheduleReview, week: Int, now: LocalDateTime, edits: List<WeeklyCellEdit>, textScale: Float, modifier: Modifier,
) {
    val animateWeek = motionAllowed
    val weekShift = with(LocalDensity.current) { 24.dp.roundToPx() }
    AnimatedContent(
        targetState = DisplayedScheduleWeek(week, edits),
        contentKey = { it.number },
        modifier = modifier,
        transitionSpec = {
            if (!animateWeek) {
                EnterTransition.None togetherWith ExitTransition.None
            } else {
                // 往后翻：新的一周从右 24dp 处淡入、旧的往左退；往前翻方向相反。
                val sign = if (targetState.number > initialState.number) 1 else -1
                ((slideInHorizontally(tween(180)) { sign * weekShift } + fadeIn(tween(150))) togetherWith
                    (slideOutHorizontally(tween(180)) { -sign * weekShift } + fadeOut(tween(120))))
                    .using(null)
            }
        },
        label = "week",
    ) { shownWeek ->
        val layerRecords = remember(review, shownWeek) { review.recordsWithEdits(shownWeek.number, shownWeek.edits) }
        ScheduleGrid(review, layerRecords, shownWeek.number, now, Modifier.fillMaxSize(), cellEdits = shownWeek.edits, textScale = textScale)
    }
}
