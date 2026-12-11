package com.example.homeworkreminder.schedule

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonArray
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 用真实的学习通导出文件验证 .xls（BIFF8 / OLE2）解析路径。
 *
 * 其余格式测试用的都是手工构造的最小样本，覆盖不到真实教务课表的
 * 合并单元格、多节次时间串、学期表头这些结构。这里直接吃
 * 12288 字节的真文件，确认「用户从学习通下载的 .xls 能导入」不是纸上结论。
 */
class RealScheduleFileTest {
    private fun resource(name: String): ByteArray =
        javaClass.getResourceAsStream("/schedule/$name")?.readBytes()
            ?: error("测试资源缺失：$name")

    @Test
    fun chaoxingXlsDecodesToPlacedRecords() {
        val bytes = resource("xskb.xls")
        assertTrue("应被识别为 OLE2/BIFF8 格式", SchoolXls.matches(bytes))

        val review = ScheduleImport.decode(bytes)
        println(
            "term=${review.term} termStart=${review.termStart} weeks=${review.totalWeeks} " +
                "records=${review.records.size} placed=${review.placed} anomalies=${review.anomalies} " +
                "duplicates=${review.duplicateCount} periods=${review.periods.size}",
        )
        println("names=" + review.records.map { it.name }.distinct().sorted())
        println("first=" + review.records.firstOrNull())

        assertTrue("学期名不应为空", review.term.isNotBlank())
        assertTrue("总周数应在 1..60", review.totalWeeks in 1..60)
        assertTrue("应解析出课程记录", review.records.isNotEmpty())
        assertTrue("应至少有一条能排进课表的记录", review.placed > 0)
        assertEquals("真实文件不应出现解析错误", 0, review.anomalies)

        // 以下为 2026-12-11 这份真实文件的具体值，用来钉住解析结果：
        // 学习通改了导出格式时这里会失败，提醒重新核对而不是静默退化。
        assertEquals("2026-2027-1", review.term)
        assertEquals(20, review.totalWeeks)
        assertEquals(46, review.records.size)
        assertEquals("46 条都应能排进课表", 46, review.placed)
        assertEquals(0, review.duplicateCount)
        assertEquals(11, review.periods.size)
        // xls 里没有开学日期，只有周次；导入时由用户在确认页补。
        assertEquals(null, review.termStart)
        assertTrue("理论力学应在课表里", review.records.any { it.name == "理论力学" })
        assertTrue(
            "应解析出教师和教室",
            review.records.any { it.name == "大学物理实验A(2)" && it.teacher == "潘雪" && it.room == "7202" },
        )
    }

    /**
     * 把真实 .xls 的解析结果拼成「项目课表 .json」再导入一次。
     *
     * 一次覆盖两件事：项目 json 的解析路径确实可用，且 xls 与 json 两条路
     * 得到同一份课表（用户换 json 导入不会丢课）。之前 .json 只有手工构造
     * 的小样本，没有从真实数据生成过。
     */
    @Test
    fun projectJsonBuiltFromRealXlsRoundTrips() {
        val source = ScheduleImport.decode(resource("xskb.xls"))
        val json = buildJsonObject {
            put("term", source.term)
            put("termStart", "2026-09-07")
            put("totalWeeks", source.totalWeeks)
            put(
                "courses",
                buildJsonArray {
                    source.records.forEach { record ->
                        addJsonObject {
                            put("name", record.name)
                            put("code", record.code)
                            put("teacher", record.teacher)
                            put(
                                "blocks",
                                buildJsonArray {
                                    addJsonObject {
                                        put("room", record.room)
                                        put("day", record.day)
                                        put("from", record.from)
                                        put("to", record.to)
                                        put("weeks", weekRanges(record.weeks))
                                    }
                                },
                            )
                        }
                    }
                },
            )
        }

        val roundTrip = ScheduleImport.decode(json.toString().encodeToByteArray())
        println("json bytes=${json.toString().length} records=${roundTrip.records.size} placed=${roundTrip.placed}")

        assertEquals("2026-2027-1", roundTrip.term)
        assertEquals("2026-09-07", roundTrip.termStart)
        assertEquals(source.records.size, roundTrip.records.size)
        assertEquals(source.placed, roundTrip.placed)
        assertEquals("json 路径不应出现解析错误", 0, roundTrip.anomalies)
        assertEquals(
            "xls 与 json 两条路应得到同一批课程",
            source.records.map { it.name }.distinct().sorted(),
            roundTrip.records.map { it.name }.distinct().sorted(),
        )
    }

    /** 项目 json 的 weeks 是区间对 `[[1,2],[5,8]]`，不是平铺的周次列表。 */
    private fun weekRanges(weeks: List<Int>) = buildJsonArray {
        var start = 0
        while (start < weeks.size) {
            var end = start
            while (end + 1 < weeks.size && weeks[end + 1] == weeks[end] + 1) end++
            addJsonArray {
                add(JsonPrimitive(weeks[start]))
                add(JsonPrimitive(weeks[end]))
            }
            start = end + 1
        }
    }
}
