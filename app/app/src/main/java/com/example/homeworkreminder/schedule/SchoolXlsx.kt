package com.example.homeworkreminder.schedule

import java.io.IOException
import javax.xml.parsers.ParserConfigurationException
import javax.xml.parsers.SAXParserFactory
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.SAXParseException
import org.xml.sax.ext.DefaultHandler2

/** Reads the first OOXML worksheet into the same cell layout used by the BIFF8 importer. */
internal object SchoolXlsx {
    const val SHEET_PART = "xl/worksheets/sheet1.xml"
    const val STRINGS_PART = "xl/sharedStrings.xml"
    private const val MAIN = "http://schemas.openxmlformats.org/spreadsheetml/2006/main"
    private const val STRICT = "http://purl.oclc.org/ooxml/spreadsheetml/main"
    private const val MAX_ROW = 1_048_576
    private const val MAX_COLUMN = 16_384
    private const val MAX_CELLS = 100_000
    private val cellRef = Regex("([A-Z]{1,3})([1-9][0-9]{0,6})")

    fun read(sheet: ByteArray, strings: ByteArray?): List<SchoolXls.Cell> {
        val table = strings?.let { StringTable().apply { parse(it, this) }.values }.orEmpty()
        val worksheet = Worksheet(table)
        parse(sheet, worksheet)
        return worksheet.cells.map { cell ->
            cell.copy(lastRow = worksheet.merges[cell.row to cell.col] ?: cell.row)
        }
    }

    private fun parse(bytes: ByteArray, handler: SheetXml) {
        try {
            val parser = SAXParserFactory.newInstance().apply { isNamespaceAware = true }.newSAXParser().xmlReader
            // Reject DTDs without depending on parser-specific feature flags.
            parser.setProperty("http://xml.org/sax/properties/lexical-handler", handler)
            parser.entityResolver = handler
            parser.contentHandler = handler
            parser.errorHandler = handler
            parser.parse(InputSource(bytes.inputStream()))
        } catch (_: SAXException) {
            throw ScheduleImportError("XLSX 的工作表或共享字符串格式无效。")
        } catch (_: IOException) {
            throw ScheduleImportError("无法读取 XLSX 工作表。")
        } catch (_: ParserConfigurationException) {
            throw ScheduleImportError("无法读取 XLSX 工作表。")
        }
    }

    private fun address(ref: String): Pair<Int, Int> {
        val (letters, digits) = cellRef.matchEntire(ref)?.destructured
            ?: throw ScheduleImportError("XLSX 的单元格坐标无效。")
        val row = digits.toInt()
        val col = letters.fold(0) { result, c -> result * 26 + (c - 'A' + 1) }
        if (row > MAX_ROW || col > MAX_COLUMN) throw ScheduleImportError("XLSX 的单元格坐标超出范围。")
        return row to col
    }

    private abstract class SheetXml(private val root: String) : DefaultHandler2() {
        private val path = mutableListOf<String>()
        protected fun ancestor(level: Int) = path.getOrNull(path.lastIndex - level)
        protected val text = StringBuilder()
        protected var capture = false

        final override fun startElement(uri: String, localName: String, qName: String, attributes: Attributes) {
            val name = if (uri == MAIN || uri == STRICT) localName else ""
            if (path.isEmpty() && name != root || path.size >= 64) throw SAXException()
            path.add(name)
            start(name, attributes)
        }

        final override fun endElement(uri: String, localName: String, qName: String) {
            end(path.removeAt(path.lastIndex))
        }

        final override fun characters(ch: CharArray, start: Int, length: Int) {
            if (capture) text.append(ch, start, length)
        }

        final override fun startDTD(name: String?, publicId: String?, systemId: String?) { throw SAXException() }
        final override fun resolveEntity(publicId: String?, systemId: String?): InputSource = throw SAXException()
        final override fun fatalError(e: SAXParseException) { throw e }

        protected abstract fun start(name: String, attrs: Attributes)
        protected abstract fun end(name: String)
    }

    private class StringTable : SheetXml("sst") {
        val values = mutableListOf<String>()

        override fun start(name: String, attrs: Attributes) {
            if (name == "si" && ancestor(1) == "sst") text.setLength(0)
            if (name == "t" && (ancestor(1) == "si" || ancestor(1) == "r" && ancestor(2) == "si")) capture = true
        }

        override fun end(name: String) {
            if (name == "t") capture = false
            if (name == "si" && ancestor(0) == "sst") {
                if (values.size >= MAX_CELLS) throw ScheduleImportError("XLSX 的共享字符串过多。")
                values.add(text.toString())
            }
        }
    }

    private class Worksheet(private val strings: List<String>) : SheetXml("worksheet") {
        val cells = mutableListOf<SchoolXls.Cell>()
        val merges = mutableMapOf<Pair<Int, Int>, Int>()
        private var row = 0
        private var cellRow = 0
        private var column = 0
        private var type: String? = null
        private var textLength = 0L

        override fun start(name: String, attrs: Attributes) {
            when {
                name == "row" && ancestor(1) == "sheetData" -> {
                    row = attrs.getValue("r")?.let { it.toIntOrNull() ?: 0 } ?: row + 1
                    column = 0
                    if (row !in 1..MAX_ROW) throw ScheduleImportError("XLSX 的工作表行号无效。")
                }
                name == "c" && ancestor(1) == "row" -> {
                    val (r, c) = attrs.getValue("r")?.let(::address) ?: (row to column + 1)
                    cellRow = r
                    column = c
                    if (column > MAX_COLUMN) throw ScheduleImportError("XLSX 的单元格列号超出范围。")
                    type = attrs.getValue("t")
                    text.setLength(0)
                }
                name == "v" && ancestor(1) == "c" && type != "inlineStr" -> capture = true
                name == "t" && type == "inlineStr" && (ancestor(1) == "is" ||
                    ancestor(1) == "r" && ancestor(2) == "is") -> capture = true
                name == "mergeCell" && ancestor(1) == "mergeCells" -> {
                    val ends = attrs.getValue("ref").orEmpty().split(':', limit = 2)
                    if (ends.size != 2) throw ScheduleImportError("XLSX 的合并单元格坐标无效。")
                    val first = address(ends[0])
                    val last = address(ends[1])
                    if (first.first < last.first && first.second == last.second) {
                        if (merges.size >= MAX_CELLS) throw ScheduleImportError("XLSX 的合并单元格过多。")
                        merges[first] = last.first
                    }
                }
            }
        }

        override fun end(name: String) {
            if (name == "v" || name == "t") capture = false
            if (name != "c" || ancestor(0) != "row" || text.isEmpty()) return
            val value = when (type) {
                "s" -> text.toString().trim().toIntOrNull()?.let(strings::getOrNull)
                    ?: throw ScheduleImportError("XLSX 的共享字符串索引无效。")
                "inlineStr", "str" -> text.toString()
                null, "n" -> text.toString().trim().let { number ->
                    val n = number.toDoubleOrNull()
                    if (n != null && n == n.toInt().toDouble()) n.toInt().toString() else number
                }
                else -> return
            }
            textLength += value.length
            if (textLength > MAX_SCHEDULE_BYTES || cells.size >= MAX_CELLS) {
                throw ScheduleImportError("XLSX 展开后的工作表过大。")
            }
            cells.add(SchoolXls.Cell(cellRow, column, value))
        }
    }
}
