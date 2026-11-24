package com.dspro.android.ui.chaos

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChaosFailureActionPolicyTest {
    @Test
    fun foregroundCapture_putsRetryAndWebSessionInOverflow() {
        val plan = chaosFailureActionPlan(
            ChaosFailureInputs(
                needsForegroundExtract = true,
                canImportVideo = true,
                canOpenWebSession = true,
            ),
        )
        assertEquals(ChaosCardAction.FOREGROUND_CAPTURE, plan.primary)
        assertEquals(ChaosCardAction.IMPORT_VIDEO, plan.secondary)
        assertTrue(plan.overflow.contains(ChaosCardAction.RETRY))
        assertTrue(plan.overflow.contains(ChaosCardAction.WEB_SESSION))
        assertTrue(plan.directActionCount() <= 2)
        assertTrue(plan.primary.label.length >= 2)
        assertTrue(ChaosCardAction.entries.none { it.label.contains("提纯") })
        assertTrue(ChaosCardAction.entries.none { it.label.contains("混沌") })
        assertTrue(ChaosCardAction.entries.none { it.label.contains("转正") })
        assertTrue(ChaosCardAction.entries.none { it.label.contains("平台通行证") })
    }

    @Test
    fun plainFailure_prefersRetryWithImportSecondary() {
        val plan = chaosFailureActionPlan(
            ChaosFailureInputs(
                needsForegroundExtract = false,
                canImportVideo = true,
                canOpenWebSession = false,
            ),
        )
        assertEquals(ChaosCardAction.RETRY, plan.primary)
        assertEquals(ChaosCardAction.IMPORT_VIDEO, plan.secondary)
        assertTrue(plan.directActionCount() <= 2)
    }

    @Test
    fun textOnlyFailure_retryOnly() {
        val plan = chaosFailureActionPlan(
            ChaosFailureInputs(
                needsForegroundExtract = false,
                canImportVideo = false,
                canOpenWebSession = false,
            ),
        )
        assertEquals(ChaosCardAction.RETRY, plan.primary)
        assertNull(plan.secondary)
        assertTrue(plan.overflow.isEmpty())
        assertTrue(plan.directActionCount() <= 2)
    }
}