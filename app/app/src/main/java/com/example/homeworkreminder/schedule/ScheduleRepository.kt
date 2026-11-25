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

    internal suspend fun sources(): List<ScheduleSource> = withContext(Dispatchers.IO) {
        val builtIn = context.assets.open("schedule.json").bufferedReader().use { ScheduleImport.fromJson(it.readText()) }
        val keys = imports.listFiles().orEmpty().map { it.name.substringBefore('.') }.distinct()
            .filter { it.matches(Regex("[0-9a-f]{64}")) && (File(imports, "$it.json").exists() || File(imports, "$it.json.bak").exists()) }
        val local = keys.mapNotNull { key ->
            runCatching {
                AtomicFile(File(imports, "$key.json")).openRead().bufferedReader().use {
                    json.decodeFromString<ScheduleSource>(it.readText())
                }
            }.getOrNull()
        }.sortedWith(compareByDescending<ScheduleSource> { it.review.term }.thenBy { it.label }.thenBy { it.id })
        listOf(ScheduleSource("内置课表", builtIn)) + local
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

    internal suspend fun exportDocument(uri: Uri, source: ScheduleReview, week: Int): String = withContext(Dispatchers.IO) {
        // Build the workbook before writing to the chosen document.
        val workbook = ByteArrayOutputStream().also { ScheduleWorkbook.write(source, week, it) }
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
