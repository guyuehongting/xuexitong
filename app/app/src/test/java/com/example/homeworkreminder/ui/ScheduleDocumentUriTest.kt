package com.example.homeworkreminder.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ScheduleDocumentUriTest {
    @Test
    fun mapsDownloadsFolderUnderPrimaryStorage() {
        assertEquals(
            "primary:Download",
            downloadFolderDocumentId("/storage/emulated/0", "/storage/emulated/0/Download"),
        )
        // 结尾斜杠与常见机型一致，不产生多余的分隔符。
        assertEquals(
            "primary:Download",
            downloadFolderDocumentId("/storage/emulated/0/", "/storage/emulated/0/Download/"),
        )
        assertEquals(
            "primary:Download/课表",
            downloadFolderDocumentId("/storage/emulated/0", "/storage/emulated/0/Download/课表/"),
        )
    }

    @Test
    fun ignoresPathsOutsideStorageRoot() {
        // 存储根之外（例如外接卡）不猜 volume，交给系统默认位置。
        assertNull(downloadFolderDocumentId("/storage/emulated/0", "/storage/emulated/1/Download"))
        assertNull(downloadFolderDocumentId("", "/storage/emulated/0/Download"))
        // 根目录本身或只差前缀的路径都不是下载目录。
        assertNull(downloadFolderDocumentId("/storage/emulated/0", "/storage/emulated/0"))
        assertNull(downloadFolderDocumentId("/storage/emulated/0", "/storage/emulated/00/Download"))
    }
}
