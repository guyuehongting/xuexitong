package com.example.homeworkreminder.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountSlotsTest {
    private val sample = AccountSlot(
        uid = "uid-abc-123",
        phone = "13812348000",
        name = "张三",
        school = "示例大学",
        cookies = mapOf(
            "https://i.chaoxing.com" to "a=1; b=2",
            "https://mooc1.chaoxing.com" to "token=x=y; nickname=李四; note=a;b=c",
        ),
        savedAtMillis = 1_700_000_000_000L,
    )

    @Test fun roundTripsSpecialCharactersInFieldsAndCookies() {
        // 姓名/学校含换行与分隔符，Cookie 值含 `;`、`=`、中文、换行，都要原样回来。
        val tricky = sample.copy(
            name = "张\n三",
            school = "示例\n大学;分号=等号",
            cookies = mapOf(
                "https://i.chaoxing.com" to "a=1; b=2",
                "https://mooc1.chaoxing.com" to "token=x=y; 名字=李四\n第二行; raw=a;b=c",
            ),
        )
        val decoded = AccountSlot.decode(tricky.encode())
        assertEquals(tricky, decoded)
    }

    @Test fun roundTripsListThroughSlotsEncoding() {
        val other = sample.copy(uid = "uid-def-456", phone = "139****0000", name = null)
        val list = listOf(sample, other)
        assertEquals(list, AccountSlot.decodeSlots(AccountSlot.encodeSlots(list)))
    }

    @Test fun emptyCookieMapSurvivesTrailingField() {
        val slot = sample.copy(cookies = emptyMap())
        assertEquals(slot, AccountSlot.decode(slot.encode()))
    }

    @Test fun decodeRejectsDirtyInput() {
        assertNull(AccountSlot.decode(null))
        assertNull(AccountSlot.decode(""))
        assertNull(AccountSlot.decode("garbage"))
        // 字段数不足/多余
        assertNull(AccountSlot.decode("uid\u001Fa\u001Fb\u001Fc"))
        assertNull(AccountSlot.decode("uid\u001Fa\u001Fb\u001Fc\u001F1\u001F\u001Fextra"))
        // 时间戳非法
        assertNull(AccountSlot.decode("uid\u001Fa\u001Fb\u001Fc\u001Fnot-a-long\u001F"))
        // 空 uid
        assertNull(AccountSlot.decode("\u001Fa\u001Fb\u001Fc\u001F1\u001F"))
    }

    @Test fun emptySlotsDecodesToEmptyList() {
        assertTrue(AccountSlot.decodeSlots(null).isEmpty())
        assertTrue(AccountSlot.decodeSlots("").isEmpty())
    }

    @Test fun maskPhoneBranches() {
        assertEquals("138****8000", maskPhone("13812348000"))
        assertEquals("138****8000", maskPhone("138****8000"))
        assertNull(maskPhone(null))
        assertNull(maskPhone(""))
        assertNull(maskPhone("12345"))
        assertNull(maskPhone("1381234a000"))
        // 其它长度按前 1/3 后 1/3
        assertEquals("12***67", maskPhone("1234567"))
        val twelve = maskPhone("123456789012")
        assertEquals("1234****9012", twelve)
        assertFalse(twelve!!.contains("123456789012"))
    }

    @Test fun accountLabelPriorityAndNoLeak() {
        assertEquals("138****8000", accountLabel("13812348000", "张三", "abcdef"))
        assertEquals("张三", accountLabel(null, "张三", "abcdef"))
        assertEquals("账号 …cdef", accountLabel(null, null, "abcdef"))
        assertEquals("账号", accountLabel(null, null, "abc"))
        assertEquals("账号", accountLabel(null, null, null))
        assertEquals("138****8000", accountLabel("138****8000", "张三", "abcdef"))

        val label = accountLabel("13812348000", null, "abcdef")
        assertFalse(label.contains("13812348000"))
        assertFalse(label.contains("abcdef"))
    }
}
