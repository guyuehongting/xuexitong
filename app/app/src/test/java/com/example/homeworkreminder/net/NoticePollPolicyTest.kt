package com.example.homeworkreminder.net

import org.junit.Assert.assertEquals
import org.junit.Test

class NoticePollPolicyTest {
    @Test fun allFourConditionsAreRequired() {
        assertEquals(300_000L, nextPollDelayMillis(true, true, true, true))
        assertEquals(null, nextPollDelayMillis(false, true, true, true))
        assertEquals(null, nextPollDelayMillis(true, false, true, true))
        assertEquals(null, nextPollDelayMillis(true, true, false, true))
        assertEquals(null, nextPollDelayMillis(true, true, true, false))
    }
}
