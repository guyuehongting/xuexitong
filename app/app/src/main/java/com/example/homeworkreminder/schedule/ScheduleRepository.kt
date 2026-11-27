package com.example.homeworkreminder.schedule

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.util.AtomicFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

class ScheduleRepository(private val context: Context) {
    private val json = Json { ignoreUnknownKeys = true }
    private val imports get() = File(context.filesDir, "schedule-imports")

    internal suspend fun readAdjustment(source: ScheduleSource, week: Int): WeeklyAdjustment? = withContext(Dispatchers.IO) {
        readStored(adjustmentFile(source, week))
            ?.let { text -> runCatching { json.decodeFromString<AdjustmentRecord>(text) }.getOrNull() }
            ?.adjustment
            ?.takeIf { it.week == week && source.review.adjustedOccurrence(it) != null }
    }

    internal suspend fun saveAdjustment(source: ScheduleSource, week: Int, adjustment: WeeklyAdjustment?) = withContext(Dispatchers.IO) {
        require(adjustment == null || adjustment.week == week && source.review.adjustedOccurrence(adjustment) != null)
        writeAtomically(adjustmentFile(source, week),
            json.encodeToString(AdjustmentRecord.serializer(), AdjustmentRecord(adjustment)))
    }

    /**
     * 第 [week] 周的逐格编辑。新格式优先；没有时把旧的单次调课迁移成等价逐格编辑（不改动旧文件与原始记录）。
     */
    internal suspend fun readWeekEdits(source: ScheduleSource, week: Int): List<WeeklyCellEdit> = withContext(Dispatchers.IO) {
        val stored = readStored(editFile(source, week))
            ?.let { text -> runCatching { json.decodeFromString<WeeklyCellEdits>(text) }.getOrNull() }
        if (stored != null) return@withContext if (stored.week == week) WeeklyEdits.sanitize(stored.edits) else emptyList()
        WeeklyEdits.migrate(source.review, week, readAdjustment(source, week))
    }

    /** 整体原子保存；空列表等于把这一周（包括从旧调课迁移来的编辑）重置回原课表。 */
    internal suspend fun saveWeekEdits(source: ScheduleSource, week: Int, edits: List<WeeklyCellEdit>) = withContext(Dispatchers.IO) {
        val clean = WeeklyEdits.normalize(edits)
        val folder = File(context.filesDir, EDITS)
        if (!folder.isDirectory && !folder.mkdirs()) throw IOException("无法建立课表编辑目录。")
        writeAtomically(editFile(source, week), json.encodeToString(WeeklyCellEdits.serializer(), WeeklyCellEdits(week, clean)))
        // 新版存档优先；保留旧文件作为原始记录。
    }

    private fun readStored(file: AtomicFile): String? = try {
        file.openRead().bufferedReader().use { it.readText() }
    } catch (_: java.io.FileNotFoundException) {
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

    private fun adjustmentFile(source: ScheduleSource, week: Int) = AtomicFile(weekPath(ADJUSTMENTS, source, week))

    private fun editFile(source: ScheduleSource, week: Int) = AtomicFile(weekPath(EDITS, source, week))

    private fun weekPath(folder: String, source: ScheduleSource, week: Int): File {
        require(week in 1..source.review.totalWeeks) { "第 $week 周不在 1–${source.review.totalWeeks} 之间。" }
        require(source.id == "built-in" || source.id.matches(Regex("[0-9a-f]{64}")))
        return File(context.filesDir, "$folder/${source.id}-$week.json")
    }

    @Serializable
    private data class AdjustmentRecord(val adjustment: WeeklyAdjustment?)

    internal suspend fun sources(): List<ScheduleSource> = withContext(Dispatchers.IO) {
        val builtIn = context.assets.open("schedule.json").bufferedReader().use { ScheduleImport.fromJson(it.readText()) }
        val keys = imports.listFiles().orEmpty().map { it.name.substringBefore('.') }.distinct()
            .filter { it.matches(Regex("[0-9a-f]{64}")) && (File(imports, "$it.json").exists() || File(imports, "$it.json.bak").exists()) }
        val local = keys.mapNotNull { key ->
            runCatching {
                AtomicFile(File(imports, "$key.json")).openRead().bufferedReader().use {
                    json.decodeFromString<ScheduleSource>(it.readText()).let { source ->
                    source.copy(review = ScheduleImport.normalizeStored(source.review))
                }
                }
            }.getOrNull()
        }.sortedWith(compareByDescending<ScheduleSource> { it.review.term }.thenBy { it.label }.thenBy { it.id })
        listOf(ScheduleSource("内置课表", builtIn)) + local
    }

    internal suspend fun saveOnlineSnapshot(account: String, review: ScheduleReview): ScheduleSource = withContext(Dispatchers.IO) {
        val id = MessageDigest.getInstance("SHA-256")
            .digest(("online:$account:${review.term}").toByteArray())
            .joinToString("") { "%02x".format(it) }
        val source = ScheduleSource("学习通在线课表", review, imported = true, id = id)
        if (!imports.isDirectory && !imports.mkdirs()) throw IOException("无法保存在线课表。")
        writeAtomically(AtomicFile(File(imports, "$id.json")), json.encodeToString(ScheduleSource.serializer(), source))
        source
    }

    internal suspend fun importDocument(uri: Uri, reference: ScheduleReview?): ScheduleSource = withContext(Dispatchers.IO) {
        val bytes = context.contentResolver.openInputStream(uri)?.use(::readScheduleBytes)
            ?: throw IOException("无法打开所选文件。")
        val review = ScheduleImport.decode(bytes, reference)
        val id = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        val source = ScheduleSource(displayName(uri) ?: "导入文件", review, imported = true, id = id)
        if (!imports.isDirectory && !imports.mkdirs()) throw IOException("无法保存导入结果。")
        val file = AtomicFile(File(imports, "$id.json"))
        val output = file.startWrite()
        try {
            output.write(json.encodeToString(ScheduleSource.serializer(), source).toByteArray())
            file.finishWrite(output)
        } catch (e: IOException) {
            file.failWrite(output)
            throw e
        }
        source
    }

    internal suspend fun exportDocument(uri: Uri, source: ScheduleSource, week: Int): String =
        writeWorkbook(uri, source.review, week, source.review.withWeekEdits(week, readWeekEdits(source, week)))

    internal suspend fun exportDocument(uri: Uri, source: ScheduleReview, week: Int, edits: List<WeeklyCellEdit>): String =
        writeWorkbook(uri, source, week, source.withWeekEdits(week, edits))

    internal suspend fun exportDocument(uri: Uri, source: ScheduleReview, week: Int): String =
        writeWorkbook(uri, source, week, null)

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

@Serializable
internal data class ScheduleSource(val label: String, val review: ScheduleReview, val imported: Boolean = false, val id: String = "built-in")

private const val EDITS = "schedule-week-edits"
private const val ADJUSTMENTS = "schedule-week-adjustments"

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
