package com.example.homeworkreminder.ui

import com.example.homeworkreminder.data.AccountSlot
import org.junit.Assert.*
import org.junit.Test

class AccountScreenTest {
    @Test fun marksOnlyCurrentRow() {
        val slots = listOf("12345678", "98765432").map { AccountSlot(it, null, null, null, emptyMap(), 0) }
        val rows = accountRows(slots, "98765432")
        assertEquals(listOf(false, true), rows.map { it.isCurrent })
        rows.forEach { assertFalse(it.label.contains(it.uid)) }
    }

    @Test fun masksPhoneBeforeUsingName() {
        val phone = "13800138000"
        val label = accountPrimaryLine(phone, "测试姓名", "12345678")
        assertEquals("138****8000", label)
        assertFalse(label.contains(phone))
    }

    @Test fun fallsBackToNameThenPartialUidThenGenericLabel() {
        assertEquals("测试姓名", accountPrimaryLine(null, "测试姓名", "12345678"))
        assertEquals("账号 …5678", accountPrimaryLine(null, null, "12345678"))
        assertEquals("账号", accountPrimaryLine(null, null, "1234"))
    }
}
