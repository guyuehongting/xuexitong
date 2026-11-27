package com.example.homeworkreminder.schedule

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Bounded reader for the BIFF8 timetable layout also used by tools/xls-read.js. */
internal object SchoolXls {
    private const val END = -2
    private val signature = byteArrayOf(0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte(), 0xA1.toByte(), 0xB1.toByte(), 0x1A, 0xE1.toByte())
    data class Cell(val row: Int, val col: Int, val text: String, val lastRow: Int = row)

    fun matches(bytes: ByteArray) = bytes.size >= 8 && bytes.copyOfRange(0, 8).contentEquals(signature)

    fun read(bytes: ByteArray): List<Cell> {
        require(matches(bytes) && bytes.size >= 512)
        val file = bytes.le()
        val shift = file.u16(30)
        require(shift in listOf(9, 12) && file.u16(32) == 6 && file.u16(28) == 0xfffe)
        val size = 1 shl shift
        val count = bytes.size / size - 1
        fun sector(n: Int): ByteBuffer {
            require(n in 0 until count)
            return ByteBuffer.wrap(bytes, (n + 1) * size, size).slice().order(ByteOrder.LITTLE_ENDIAN)
        }
        val fatCount = file.getInt(44)
        require(fatCount in 1..count)
        val fatSectors = (0 until 109).map { file.getInt(76 + 4 * it) }.filter { it >= 0 }.toMutableList()
        var difat = file.getInt(68)
        val difatCount = file.getInt(72)
        require(difatCount in 0..count)
        val difatSeen = hashSetOf<Int>()
        repeat(difatCount) {
            require(difatSeen.add(difat))
            val block = sector(difat)
            for (i in 0 until size / 4 - 1) block.getInt(i * 4).takeIf { it >= 0 }?.let(fatSectors::add)
            require(fatSectors.size <= fatCount)
            difat = block.getInt(size - 4)
        }
        require(fatSectors.size == fatCount && fatSectors.distinct().size == fatCount)
        val fat = fatSectors.flatMap { n -> sector(n).let { block -> List(size / 4) { block.getInt(it * 4) } } }
        fun chain(start: Int) = collect(start, count, size, fat, ::sector)
        val directory = chain(file.getInt(48)).le()
        var root = -1
        var workbook = -1
        var length = -1
        for (p in 0 until directory.capacity() step 128) {
            val type = directory.get(p + 66).toInt()
            val nameLength = directory.u16(p + 64)
            if (type == 5) root = directory.getInt(p + 116)
            if (type != 2 || nameLength !in 2..64 || nameLength % 2 != 0) continue
            val name = directory.bytes(p, nameLength - 2).toString(Charsets.UTF_16LE)
            if (name.equals("Workbook", true) || name.equals("Book", true)) {
                workbook = directory.getInt(p + 116)
                length = directory.getInt(p + 120)
                break
            }
        }
        require(length in 1..bytes.size)
        val stream = if (length < file.getInt(56)) {
            val miniStream = chain(root).le()
            val index = chain(file.getInt(60)).le()
            collect(workbook, miniStream.capacity() / 64, 64, List(index.capacity() / 4) { index.getInt(it * 4) }) { n ->
                miniStream.duplicate().apply { position(n * 64); limit((n + 1) * 64) }.slice()
            }
        } else chain(workbook)
        require(stream.size >= length)
        return readWorkbook(stream.copyOf(length).le())
    }

    private fun collect(start: Int, count: Int, size: Int, links: List<Int>, block: (Int) -> ByteBuffer): ByteArray {
        val seen = linkedSetOf<Int>()
        var n = start
        while (n != END) {
            require(n in 0 until count && n in links.indices && seen.add(n))
            n = links[n]
        }
        return ByteArray(seen.size * size).also { out ->
            seen.forEachIndexed { i, index -> block(index).get(out, i * size, size) }
        }
    }

    private data class Record(val id: Int, val data: ByteBuffer)
    private fun readWorkbook(book: ByteBuffer): List<Cell> {
        val records = buildList {
            var p = 0
            while (p + 4 <= book.capacity()) {
                val id = book.u16(p)
                val length = book.u16(p + 2)
                require(p + 4 + length <= book.capacity())
                if (id == 0 && length == 0) break
                add(Record(id, book.bytes(p + 4, length).le()))
                p += 4 + length
            }
        }
        require(records.firstOrNull()?.id == 0x0809 && records.none { it.id == 0x002f })
        val sstIndex = records.indexOfFirst { it.id == 0x00fc }
        val strings = if (sstIndex >= 0) {
            val sst = records[sstIndex].data
            val size = sst.getInt(4)
            require(size in 0..100_000)
            val reader = StringTable(listOf(sst) + records.drop(sstIndex + 1).takeWhile { it.id == 0x003c }.map { it.data })
            List(size) { reader.readString() }
        } else emptyList()
        // Inspect each worksheet independently; coordinates repeat across worksheets.
        val sheets = mutableListOf<List<Cell>>()
        var sheet: MutableList<Cell>? = null
        val verticalMerges = mutableMapOf<Pair<Int, Int>, Int>()
        for ((id, data) in records) {
            when (id) {
                0x0809 -> if (data.u16(2) == 0x0010) {
                    sheet = mutableListOf()
                    verticalMerges.clear()
                }
                0x000a -> {
                    sheet?.let { cells ->
                        sheets.add(cells.map { cell ->
                            cell.copy(lastRow = verticalMerges[cell.row to cell.col] ?: cell.row)
                        })
                    }
                    sheet = null
                }
                0x00e5 -> if (sheet != null) {
                    val count = data.u16(0)
                    require(data.capacity() == 2 + 8 * count)
                    repeat(count) { index ->
                        val offset = 2 + 8 * index
                        val firstRow = data.u16(offset)
                        val lastRow = data.u16(offset + 2)
                        val firstCol = data.u16(offset + 4)
                        val lastCol = data.u16(offset + 6)
                        if (lastRow > firstRow && firstCol == lastCol) verticalMerges[firstRow to firstCol] = lastRow
                    }
                }
                else -> if (sheet != null) readCell(id, data, strings, sheet)
            }
        }
        val matches = sheets.filter { sheetCells -> sheetCells.any { it.text.trim() == "星期一" } }
        require(matches.size <= 1) { "文件含多张课表，请只保留本人要导入的一张。" }
        val timetable = matches.singleOrNull().orEmpty()
        require(timetable.sumOf { it.text.length.toLong() } <= MAX_SCHEDULE_BYTES) { "课表展开后过大。" }
        return timetable
    }

    private fun readCell(id: Int, d: ByteBuffer, strings: List<String>, out: MutableList<Cell>) {
        when (id) {
            0x00fd -> out += Cell(d.u16(0), d.u16(2), strings[d.getInt(6)])
            0x0203 -> out += Cell(d.u16(0), d.u16(2), formatNumber(d.getDouble(6)))
            0x027e -> out += Cell(d.u16(0), d.u16(2), rk(d.getInt(6)))
            0x00bd -> {
                require(d.capacity() >= 12 && (d.capacity() - 6) % 6 == 0)
                repeat((d.capacity() - 6) / 6) { k -> out += Cell(d.u16(0), d.u16(2) + k, rk(d.getInt(6 + 6 * k))) }
            }
            0x0204 -> {
                val wide = d.get(8).toInt() and 1 != 0
                out += Cell(d.u16(0), d.u16(2), d.bytes(9, d.u16(6) * if (wide) 2 else 1)
                    .toString(if (wide) Charsets.UTF_16LE else Charsets.ISO_8859_1))
            }
            0x0006, 0x0205 -> out += Cell(d.u16(0), d.u16(2), "[无法读取公式或错误单元格]")
        }
    }

    private fun rk(raw: Int): String {
        val value = if (raw and 2 != 0) (raw shr 2).toDouble() else Double.fromBits((raw.toLong() and 0xfffffffcL) shl 32)
        return formatNumber(if (raw and 1 != 0) value / 100 else value)
    }

    private fun formatNumber(n: Double): String = if (n == n.toInt().toDouble()) n.toInt().toString() else n.toString()

    private class StringTable(private val chunks: List<ByteBuffer>) {
        private val size = chunks.sumOf { it.capacity() }.toLong()
        private var chunk = 0
        private var pos = 8
        private fun remaining() = chunks[chunk].capacity() - pos
        private fun next() { chunk++; pos = 0 }
        private fun byte(): Int {
            while (remaining() == 0) next()
            return chunks[chunk].get(pos++).toInt() and 0xff
        }
        private fun word() = byte() or (byte() shl 8)
        fun readString(): String {
            val count = word()
            val flags = byte()
            var wide = flags and 1 != 0
            val rich = if (flags and 8 != 0) word() else 0
            val extra = if (flags and 4 != 0) word().toLong() or (word().toLong() shl 16) else 0L
            require(extra <= size)
            val text = buildString {
                repeat(count) {
                    if (remaining() == 0) { next(); wide = byte() and 1 != 0 }
                    require(remaining() >= if (wide) 2 else 1)
                    append((if (wide) word() else byte()).toChar())
                }
            }
            repeat(rich * 4 + extra.toInt()) { byte() }
            return text
        }
    }

    private fun ByteArray.le(): ByteBuffer = ByteBuffer.wrap(this).order(ByteOrder.LITTLE_ENDIAN)
    private fun ByteBuffer.u16(i: Int) = getShort(i).toInt() and 0xffff
    private fun ByteBuffer.bytes(start: Int, count: Int) = ByteArray(count).also { out ->
        duplicate().apply { position(start) }.get(out)
    }
}
