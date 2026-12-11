package com.example.homeworkreminder.widget

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import java.io.IOException

class WidgetRefreshTest {
    @Test
    fun successfulUpdateKeepsNextRevision() = runBlocking {
        var revision: Int? = 4
        // Glance 更新时就要读到新版本，成功后继续沿用它。
        refreshWidgetRevision(revision, { revision = it }) { assertEquals(5, revision) }
        assertEquals(5, revision)
    }

    @Test
    fun failedUpdateRestoresPreviousRevision() = runBlocking {
        // 有版本和首次刷新都要恢复原样，并把更新失败交给调用方记录。
        for (previous in listOf(4, null)) {
            var revision = previous
            val failure = IOException("更新失败")
            val result = runCatching {
                refreshWidgetRevision(previous, { revision = it }) { throw failure }
            }
            assertSame(failure, result.exceptionOrNull())
            assertEquals(previous, revision)
        }
    }
}
