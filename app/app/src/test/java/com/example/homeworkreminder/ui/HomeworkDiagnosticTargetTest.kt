package com.example.homeworkreminder.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class HomeworkDiagnosticTargetTest {
    @Test fun knownEndpointDropsQueryAndFragment() {
        val path = "mooc1.chaoxing.com/mooc-ans/work/phone/doHomeWork"
        assertEquals(path, HomeworkPage.diagnosticTarget("https://$path?workId=synthetic#synthetic"))
    }

    @Test fun unknownEndpointDoesNotExposePath() {
        assertEquals("mooc1.chaoxing.com/REDACTED",
            HomeworkPage.diagnosticTarget("https://mooc1.chaoxing.com/synthetic/account"))
    }

    @Test fun unrecognizedHostsAndInvalidOriginsAreRedacted() {
        for (url in listOf("https://synthetic.chaoxing.com/path", "http://mooc1.chaoxing.com/path",
            "https://synthetic@mooc1.chaoxing.com/path", null)) {
            assertEquals("REDACTED", HomeworkPage.diagnosticTarget(url))
        }
    }
}
