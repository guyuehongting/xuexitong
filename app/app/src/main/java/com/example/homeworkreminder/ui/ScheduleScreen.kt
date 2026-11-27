package com.example.homeworkreminder.ui

import android.net.Uri
import android.webkit.WebSettings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.homeworkreminder.net.ChaoxingScheduleApi
import com.example.homeworkreminder.net.HttpStatusFailure
import com.example.homeworkreminder.net.LoginRequired
import com.example.homeworkreminder.net.UnrecognizedPage
import com.example.homeworkreminder.net.currentAccount
import com.example.homeworkreminder.schedule.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDateTime

private const val XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
// 输入里的控制字符会被清掉，所以这两个分隔符不会出现在存档里。
private const val CELL_SEPARATOR = "\u0002"
private const val FIELD_SEPARATOR = "\u0001"

/** 整周草稿；空表示不在编辑模式。转屏后草稿仍在，退出时不会留下隐藏 tab 的状态。 */
private val weekDraftSaver: Saver<List<WeeklyCellEdit>?, String> = Saver(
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

@Composable
fun ScheduleScreen(
    signedIn: Boolean,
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
    val selected = sources.firstOrNull { it.id == selectedId } ?: sources.firstOrNull()
    val review = selected?.review
    val selectedWeek = review?.let { if (week in 1..it.totalWeeks) week else it.currentWeek() } ?: 1
    var edits by remember(selected, selectedWeek) { mutableStateOf<List<WeeklyCellEdit>>(emptyList()) }
    var editsReady by remember(selected, selectedWeek) { mutableStateOf(false) }
    var draft by rememberSaveable(selected?.id, selectedWeek, stateSaver = weekDraftSaver) {
        mutableStateOf<List<WeeklyCellEdit>?>(null)
    }
    var editSaving by remember { mutableStateOf(false) }
    var editNotice by rememberSaveable { mutableStateOf<String?>(null) }
    var discardAsk by remember { mutableStateOf(false) }
    var cellTarget by remember { mutableStateOf<Pair<Int, Int>?>(null) }

    LaunchedEffect(selected, selectedWeek) {
        editsReady = false
        if (selected != null) {
            try {
                edits = repo.readWeekEdits(selected, selectedWeek)
                editsReady = true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                edits = emptyList()
                error = "未能读取本周编辑，当前显示原课表。"
            }
        }
    }

    fun choose(source: ScheduleSource) {
        selectedId = source.id
        week = source.review.currentWeek()
        error = null
        exported = null
    }

    fun exitEdit() {
        draft = null
        editNotice = null
    }

    /** 有未保存修改就先确认；没改直接退出，什么都不写。 */
    fun requestExitEdit() {
        if (editSaving) return
        if (draft != null && (draft ?: emptyList()) != edits) discardAsk = true else exitEdit()
    }

    fun startEdit() {
        if (!editsReady || editSaving || selected == null) return
        error = null
        editNotice = null
        draft = edits
    }

    fun saveDraft() {
        val source = selected ?: return
        val target = draft ?: return
        if (editSaving) return
        val targetWeek = selectedWeek
        val cells = target.sortedWith(compareBy({ it.day }, { it.period }))
        editSaving = true
        editNotice = null
        scope.launch {
            try {
                repo.saveWeekEdits(source, targetWeek, cells)
                if (selectedId == source.id && selectedWeek == targetWeek) {
                    edits = cells
                    draft = null
                    exported = null
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // 保存失败保留草稿，不关闭编辑模式。
                editNotice = "未能保存本周编辑，草稿已保留，请重试。"
            } finally {
                editSaving = false
            }
        }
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

    var onlineNotice by remember { mutableStateOf<String?>(null) }
    var onlineLoginExpired by remember(signedIn, loginExpired) { mutableStateOf(false) }

    fun importOnline() {
        if (operation != null || pendingId != null || editSaving || !signedIn || loginExpired || onlineLoginExpired) return
        operation = "正在读取学习通课表…"
        error = null
        exported = null
        onlineNotice = null
        scope.launch {
            try {
                val account = currentAccount() ?: throw LoginRequired()
                val review = ChaoxingScheduleApi(WebSettings.getDefaultUserAgent(context)).fetchOnce { progress ->
                    operation = "正在读取学习通课表 · 第 ${progress.week}/${progress.totalWeeks} 周"
                }
                if (currentAccount() != account) throw LoginRequired()
                val imported = repo.saveOnlineSnapshot(account, review)
                sources = sources.filterNot { it.id == imported.id } + imported
                choose(imported)
                onlineNotice = "已保存 ${review.totalWeeks} 周、${review.records.size} 条课次，可离线查看。"
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: LoginRequired) {
                onlineLoginExpired = true
                error = "学习通登录已失效或发生变更。请重新登录，已有课表未改动。"
            } catch (_: UnrecognizedPage) {
                error = "学习通没有返回完整、可显示的课表，已有课表未改动。"
            } catch (e: HttpStatusFailure) {
                error = if (e.code == 403 || e.code == 429) "学习通限制了本次读取，已有课表未改动。"
                else "学习通暂时无法读取，已有课表未改动。"
            } catch (_: Exception) {
                error = "未能完整读取或保存学习通课表，已有课表未改动。"
            } finally {
                operation = null
            }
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
        review?.let { r -> runCatching { r.withWeekEdits(selectedWeek, shownEdits) }.getOrElse { r.inWeek(selectedWeek) } }.orEmpty()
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
                dirty = shownEdits != edits,
                notice = editNotice,
                cancel = ::requestExitEdit,
                save = ::saveDraft,
            )
            ScheduleGrid(
                review, active, selectedWeek, now, Modifier.weight(1f),
                onCellEdit = { day, period -> if (!editSaving) cellTarget = day to period },
                cellEdits = shownEdits,
                controls = {},
            )
        }
    } else {
        Column(modifier.fillMaxSize()) {
            if (review != null) WeekNavigation(review, selectedWeek, today, busy) {
                week = it
                exported = null
            }
            ScheduleGrid(
                review, active, selectedWeek, now, Modifier.weight(1f),
                onCellEdit = null,
                cellEdits = edits,
                controls = {
                    ScheduleControls(
                        sources = sources,
                        selected = selected,
                        signedIn = signedIn,
                        loginExpired = loginExpired || onlineLoginExpired,
                        onlineNotice = onlineNotice,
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
                                editSaving = true
                                scope.launch {
                                    try {
                                        repo.saveWeekEdits(selected, selectedWeek, emptyList())
                                        edits = emptyList()
                                        error = null
                                    } catch (cancelled: CancellationException) {
                                        throw cancelled
                                    } catch (_: Exception) {
                                        error = "未能撤销本周编辑，请重试。"
                                    } finally {
                                        editSaving = false
                                    }
                                }
                            }
                        },
                        onImport = { open.launch(arrayOf("*/*")) },
                        onImportOnline = ::importOnline,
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
                        onLogin = {
                            onlineLoginExpired = false
                            onLogin()
                        },
                    )
                },
            )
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
            confirm = { cell ->
                draft = WeekEditDraft.merge(shownEdits, day, period, cell, prefill, occupants)
                cellTarget = null
            },
        )
    }

    if (discardAsk) {
        AlertDialog(
            onDismissRequest = { discardAsk = false },
            title = { Text("放弃本周编辑？") },
            text = { Text("这一周未保存的修改会丢失，课表回到上次保存的样子。") },
            confirmButton = {
                TextButton(onClick = { discardAsk = false; exitEdit() }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text("放弃修改")
                }
            },
            dismissButton = {
                TextButton(onClick = { discardAsk = false }, modifier = Modifier.heightIn(min = 48.dp)) { Text("继续编辑") }
            },
        )
    }
}
