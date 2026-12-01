package com.example.homeworkreminder.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DetailRedirectTest {
    @Test fun acceptsOnlyExactSameWorkMobileResponse() {
        val host = "https://mooc1.chaoxing.com"
        val source = "$host/mooc-ans/android/mtaskmsgspecial?taskrefId=w&courseId=c&clazzId=b"
        val final = "$host/mooc-ans/work/phone/task-work?taskrefId=w&courseId=c&classId=b&enc_task=fixture%2f%2B"
        assertEquals(final, verifiedDetailRedirect(source, final))
        assertNull(verifiedDetailRedirect(source, source))
        assertNull(verifiedDetailRedirect(source, final.replace("classId=b", "classId=n")))
        assertNull(verifiedDetailRedirect(source, final.replace("taskrefId=w", "taskrefId=n")))
        assertNull(verifiedDetailRedirect(source, final.replace("courseId=c", "courseId=n")))
        assertNull(verifiedDetailRedirect(source, "$final&clazzId=b"))
        assertNull(verifiedDetailRedirect(source, final.replace("task-work", "doHomeWork")))
    }
}
