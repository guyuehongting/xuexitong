package com.example.homeworkreminder.schedule

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.util.AtomicFile
import com.example.homeworkreminder.widget.WidgetRefresh
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.time.LocalDate

class ScheduleRepository(private val context: Context) {
    private val json = Json { ignoreUnknownKeys = true }
    private val imports get() = File(context.filesDir, "schedule-imports")
    private val prefs get() = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val catalog get() = AtomicFile(File(context.filesDir, "schedule-catalog.json"))
    private fun readCatalog() = readStored(catalog)?.let { json.decodeFromString<ScheduleCatalog>(it) } ?: ScheduleCatalog()
    private fun writeCatalog(value: ScheduleCatalog) =
        writeAtomically(catalog, json.encodeToString(ScheduleCatalog.serializer(), value))

    private suspend fun readAdjustment(source: ScheduleSource, week: Int): WeeklyAdjustment? = withContext(Dispatchers.IO) {
        readStored(adjustmentFile(source, week))
            ?.let { text -> runCatching { json.decodeFromString<AdjustmentRecord>(text) }.getOrNull() }
            ?.adjustment
            ?.takeIf { it.week == week && source.review.adjustedOccurrence(it) != null }
    }

    /** 逐格编辑的存档：读写规则统一在 [WeekEditsArchive]，本地落地用 AtomicFile。 */
    private val weekEdits = WeekEditsArchive(
        store = AtomicFileWeekEditsStore(File(context.filesDir, EDITS)),
        legacy = { source, week -> readAdjustment(source, week) },
    )

    /**
     * 第 [week] 周的逐格编辑。新格式优先；没有时把旧的单次调课迁移成等价逐格编辑（不改动旧文件与原始记录）。
     */
    internal suspend fun readWeekEdits(source: ScheduleSource, week: Int): List<WeeklyCellEdit> =
        withContext(Dispatchers.IO) { weekEdits.read(source, week) }

    /** 整体原子保存；空列表等于把这一周（包括从旧调课迁移来的编辑）重置回原课表。 */
    internal suspend fun saveWeekEdits(source: ScheduleSource, week: Int, edits: List<WeeklyCellEdit>) =
        withContext(Dispatchers.IO) {
            weekEdits.save(source, week, edits)
            WidgetRefresh.schedule(context)
        }

    private fun adjustmentFile(source: ScheduleSource, week: Int) = AtomicFile(weekPath(ADJUSTMENTS, source, week))

    private fun weekPath(folder: String, source: ScheduleSource, week: Int): File {
        require(week in 1..source.review.totalWeeks) { "第 $week 周不在 1–${source.review.totalWeeks} 之间。" }
        require(source.id == "built-in" || source.id.matches(Regex("[0-9a-f]{64}")))
        return File(context.filesDir, "$folder/${source.id}-$week.json")
    }

    @Serializable
    private data class AdjustmentRecord(val adjustment: WeeklyAdjustment?)

    internal suspend fun loadSources(): LoadedScheduleSources = withContext(Dispatchers.IO) {
        val builtIn = runCatching { context.assets.open("schedule.json").bufferedReader().use { ScheduleImport.fromJson(it.readText()) } }
        val keys = imports.listFiles().orEmpty().map { it.name.substringBefore('.') }.distinct()
            .filter { it.matches(Regex("[0-9a-f]{64}")) && (File(imports, "$it.json").exists() || File(imports, "$it.json.bak").exists()) }
        val (local, saved) = synchronized(catalogLock) { keys.mapNotNull(::readLegacySource) to readCatalog() }
        val stored = (local.associateBy { it.id } + saved.sources).values
            .map { it.copy(review = ScheduleImport.normalizeStored(it.review)) }
            .sortedWith(compareByDescending<ScheduleSource> { it.review.term }.thenBy { it.label }.thenBy { it.id })
        val bundled = builtIn.getOrElse { if (it is FileNotFoundException || stored.isNotEmpty()) null else throw it }
        val available = listOfNotNull(bundled?.let { ScheduleSource("内置课表", it) }) + stored
        val remembered = saved.selectedId ?: prefs.getString(KEY_SELECTED_SOURCE, null)
        LoadedScheduleSources(available, selectedScheduleSource(available, remembered))
    }

    private fun readLegacySource(id: String): ScheduleSource? = runCatching {
        readStored(AtomicFile(File(imports, "$id.json")))?.let { json.decodeFromString<ScheduleSource>(it) }
    }.getOrNull()

    /** 文件解析成功即保存来源和选择。相同内容沿用现有来源 ID、日期和逐周编辑。 */
    internal suspend fun importDocument(uri: Uri): ScheduleSource = withContext(Dispatchers.IO) {
        val bytes = context.contentResolver.openInputStream(uri)?.use(::readScheduleBytes)
            ?: throw IOException("无法打开所选文件。")
        val source = importedScheduleSource(bytes, displayName(uri) ?: "导入文件")
        val saved = synchronized(catalogLock) {
            val current = readCatalog()
            val legacy = if (source.id in current.sources) null else readLegacySource(source.id)
            current.selectImported(source, legacy).also { writeCatalog(it) }
        }
        val imported = saved.sources.getValue(source.id)
        WidgetRefresh.schedule(context)
        imported.copy(review = ScheduleImport.normalizeStored(imported.review))
    }

    /** 保存开学日期（第 1 周周一）和补填的学期名称。 */
    internal suspend fun calibrate(source: ScheduleSource, termStart: LocalDate, term: String): ScheduleSource = withContext(Dispatchers.IO) {
        require(source.imported && source.id != "built-in")
        val updated = source.copy(review = source.review.copy(term = term, termStart = termStart.toString()))
        synchronized(catalogLock) { writeCatalog(readCatalog().saveAndSelect(updated)) }
        WidgetRefresh.schedule(context)
        updated
    }

    /** 上次选中的课表来源；完全退出再进也沿用。 */
    internal suspend fun rememberSource(id: String) = withContext(Dispatchers.IO) {
        synchronized(catalogLock) { writeCatalog(readCatalog().select(id)) }
        WidgetRefresh.schedule(context)
    }

    /** 课表格内字号倍率（0.8–1.5），浏览时一键放大/缩小用。 */
    internal fun gridTextScale(): Float = prefs.getFloat(KEY_TEXT_SCALE, 1f).coerceIn(MIN_TEXT_SCALE, MAX_TEXT_SCALE)

    internal suspend fun rememberGridTextScale(scale: Float) = withContext(Dispatchers.IO) {
        prefs.edit().putFloat(KEY_TEXT_SCALE, scale.coerceIn(MIN_TEXT_SCALE, MAX_TEXT_SCALE)).commit()
        Unit
    }

    internal suspend fun exportDocument(uri: Uri, source: ScheduleSource, week: Int): String =
        writeWorkbook(uri, source.review, week, source.review.withWeekEdits(week, readWeekEdits(source, week)))

    private suspend fun writeWorkbook(uri: Uri, source: ScheduleReview, week: Int, weekRecords: List<ScheduleRecord>?): String = withContext(Dispatchers.IO) {
        // Build the workbook before writing to the chosen document.
        val workbook = ByteArrayOutputStream().also { ScheduleWorkbook.write(source, week, it, weekRecords) }
        context.contentResolver.openOutputStream(uri, "wt")?.use { workbook.writeTo(it) }
            ?: throw IOException("无法写入所选位置。")
        val name = displayName(uri) ?: source.exportName(week)
        val directory = when {
            uri.authority == "com.android.externalstorage.documents" && DocumentsContract.isDocumentUri(context, uri) -> {
                val id = DocumentsContract.getDocumentId(uri)
                val volume = id.substringBefore(':')
                val folder = id.substringAfter(':').substringBeforeLast('/', "")
                "${if (volume == "primary") "内部存储" else volume}${if (folder.isBlank()) "" else "/$folder"}"
            }
            uri.authority == "com.android.providers.downloads.documents" -> "下载目录（系统文件）"
            else -> "系统文件选择器中选定的位置"
        }
        "$name\n保存位置：$directory"
    }

    private fun displayName(uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull()?.takeIf { it.isNotBlank() }
}

/** 用 AtomicFile 落地：写失败不留半截文件，读取时自动回退到上一次的 .bak。 */
private class AtomicFileWeekEditsStore(private val folder: File) : WeekEditsStore {
    override fun read(name: String): String? = readStored(AtomicFile(File(folder, name)))

    override fun write(name: String, text: String) {
        if (!folder.isDirectory && !folder.mkdirs()) throw IOException("无法建立课表编辑目录。")
        writeAtomically(AtomicFile(File(folder, name)), text)
    }
}

private fun readStored(file: AtomicFile): String? = try {
    file.openRead().bufferedReader().use { it.readText() }
} catch (_: FileNotFoundException) {
    null
}

private fun writeAtomically(file: AtomicFile, text: String) {
    val output = file.startWrite()
    try {
        output.write(text.toByteArray())
        file.finishWrite(output)
    } catch (e: IOException) {
        file.failWrite(output)
        throw e
    }
}

@Serializable
internal data class ScheduleSource(val label: String, val review: ScheduleReview, val imported: Boolean = false, val id: String = "built-in")

internal data class LoadedScheduleSources(val sources: List<ScheduleSource>, val selected: ScheduleSource?)

@Serializable
internal data class ScheduleCatalog(
    val sources: Map<String, ScheduleSource> = emptyMap(),
    val selectedId: String? = null,
) {
    fun select(id: String) = copy(selectedId = id)

    fun selectImported(source: ScheduleSource, legacy: ScheduleSource? = null): ScheduleCatalog =
        saveAndSelect(sources[source.id] ?: legacy?.takeIf { it.id == source.id } ?: source)

    fun saveAndSelect(source: ScheduleSource) = ScheduleCatalog(sources + (source.id to source), source.id)
}

internal fun importedScheduleSource(bytes: ByteArray, label: String): ScheduleSource {
    val review = ScheduleImport.decode(bytes)
    val id = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    return ScheduleSource(label, review, imported = true, id = id)
}

internal fun selectedScheduleSource(sources: List<ScheduleSource>, selectedId: String?): ScheduleSource? =
    sources.firstOrNull { it.id == selectedId } ?: sources.firstOrNull { it.imported } ?: sources.firstOrNull()

private val catalogLock = Any()
private const val EDITS = "schedule-week-edits"
private const val ADJUSTMENTS = "schedule-week-adjustments"
private const val PREFS = "schedule_prefs"
private const val KEY_SELECTED_SOURCE = "selected_source"
private const val KEY_TEXT_SCALE = "grid_text_scale"
internal const val MIN_TEXT_SCALE = 0.8f
internal const val MAX_TEXT_SCALE = 1.5f

private fun readScheduleBytes(input: InputStream): ByteArray {
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (true) {
        val n = input.read(buffer)
        if (n < 0) break
        if (out.size() + n > MAX_SCHEDULE_BYTES) throw ScheduleImportError("课表文件超过 2 MB。")
        out.write(buffer, 0, n)
    }
    return out.toByteArray()
}
