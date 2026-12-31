package app.shixin.mail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GoogleReaderConsentTest {
    @Test fun requestRequiresActiveReaderUserIntentAndExplicitConsent() {
        for (active in listOf(false, true)) {
            for (requested in listOf(false, true)) {
                assertFalse(googleRequestAllowed(active, requested, null))
                assertFalse(googleRequestAllowed(active, requested, false))
            }
        }
        assertFalse(googleRequestAllowed(false, true, true))
        assertFalse(googleRequestAllowed(true, false, true))
        assertTrue(googleRequestAllowed(true, true, true))
    }

    @Test fun missingConsentOffersSettingsInsteadOfPauseOrRetry() {
        val denied = googleStatusModel(false, null, "", true, false)
        assertEquals(GoogleStatusPhase.NEEDS_CONSENT, denied.phase)
        assertEquals("请先在邮件翻译设置中启用 Google 在线翻译", denied.label)
        assertEquals("前往设置", denied.action)
        assertTrue(denied.actionEnabled)
        assertEquals(denied, googleStatusModel(false, null, "", false, false))
        assertEquals(denied, googleStatusModel(false, null, "错误", true, false))
        assertEquals(denied, googleStatusModel(true, null, "", true, false))
    }

    @Test fun pendingConsentDoesNotFlashPausedAndAgreedCanResume() {
        val waiting = googleStatusModel(false, null, "", true, null)
        assertEquals(GoogleStatusPhase.TRANSLATING, waiting.phase)
        assertEquals("取消", waiting.action)
        val paused = googleStatusModel(false, null, "", false, true)
        assertEquals(GoogleStatusPhase.PAUSED, paused.phase)
        assertEquals("继续翻译", paused.action)
        assertTrue(paused.actionEnabled)
    }
}
