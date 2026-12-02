package com.example.homeworkreminder.ui

import org.junit.Assert.*
import org.junit.Test

class SubmitSuccessTest {
    @Test fun onlyMatchingSuccessIsConsumedOnce() {
        val gate = SubmitOutcomeGate()
        assertNull(gate.consume("PROFER_PROBE:SUBMIT_OK", "test"))
        assertNull(gate.consume("PROFER_PROBE:SUBMIT_OK:stale", "test"))
        assertEquals(SubmitOutcome.FAILURE, gate.consume("PROFER_PROBE:SUBMIT_FAIL:test", "test"))
        assertEquals(SubmitOutcome.SUCCESS, gate.consume("PROFER_PROBE:SUBMIT_OK:test", "test"))
        assertNull(gate.consume("PROFER_PROBE:SUBMIT_OK:test", "test"))
    }

    @Test fun signalDoesNotStackAndCanBeDismissed() {
        SubmitSuccessSignal.dismiss()
        try {
            assertFalse(SubmitSuccessSignal.visible)
            SubmitSuccessSignal.publish(null, null)
            SubmitSuccessSignal.publish(null, null)
            assertTrue(SubmitSuccessSignal.visible)
            SubmitSuccessSignal.dismiss()
            assertFalse(SubmitSuccessSignal.visible)
        } finally {
            SubmitSuccessSignal.dismiss()
        }
    }
}
