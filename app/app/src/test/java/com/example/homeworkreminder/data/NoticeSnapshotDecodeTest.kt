package com.example.homeworkreminder.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NoticeSnapshotDecodeTest {
    @Test fun unknownFieldsPreserveItemsAndHistory() {
        val snapshot = NoticeSnapshot.decode("""
            {"syncedAtMillis":42,"unknown":true,"seenKeys":["a"],"readKeys":["a"],
             "items":[{"key":"a","title":"活动","course":"数学","timeLabel":null,"hasStableId":true,"extra":1}]}
        """.trimIndent())!!
        assertEquals("a", snapshot.items.single().key)
        assertEquals(setOf("a"), snapshot.seenKeys)
        assertEquals(setOf("a"), snapshot.readKeys)
    }

    @Test fun invalidItemPreservesSeenAndReadHistory() {
        val snapshot = NoticeSnapshot.decode("""
            {"syncedAtMillis":42,"seenKeys":["a","b"],"readKeys":["a"],"items":[{"key":"a"}]}
        """.trimIndent())
        assertEquals(NoticeSnapshot(42, emptyList(), setOf("a", "b"), setOf("a")), snapshot)
    }

    @Test fun invalidMetadataCannotBeRecovered() {
        assertNull(NoticeSnapshot.decode("""{"syncedAtMillis":42,"seenKeys":false,"items":[]}"""))
        assertNull(NoticeSnapshot.decode("{"))
    }
}
