package app.shixin.mail

import com.google.android.gms.common.api.CommonStatusCodes
import java.io.IOException
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeoutException
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class GmailAuthorizationTest {
    @Test
    fun accessTokenRequiresResolutionEvenWhenTokenIsPresent() {
        assertThrows(NeedsConsent::class.java) {
            requireGmailAccessToken(hasResolution = true, token = "test-only-ignored")
        }
        assertThrows(NeedsConsent::class.java) {
            requireGmailAccessToken(hasResolution = true, token = null)
        }
    }

    @Test
    fun accessTokenWithoutResolutionRejectsNullOrBlankToken() {
        assertThrows(IOException::class.java) {
            requireGmailAccessToken(hasResolution = false, token = null)
        }
        assertThrows(IOException::class.java) {
            requireGmailAccessToken(hasResolution = false, token = "")
        }
        assertThrows(IOException::class.java) {
            requireGmailAccessToken(hasResolution = false, token = " \t\n ")
        }
    }

    @Test
    fun accessTokenWithoutResolutionReturnsTokenAsIs() {
        val token = "test-only-value"
        assertEquals(token, requireGmailAccessToken(hasResolution = false, token = token))
    }

    @Test
    fun authErrorKindMapsNetworkStatusCodes() {
        assertEquals(SyncErrorKind.NETWORK, gmailAuthErrorKind(CommonStatusCodes.NETWORK_ERROR))
        assertEquals(SyncErrorKind.NETWORK, gmailAuthErrorKind(CommonStatusCodes.TIMEOUT))
    }

    @Test
    fun authErrorKindMapsConsentStatusCodes() {
        assertEquals(SyncErrorKind.CONSENT, gmailAuthErrorKind(CommonStatusCodes.SIGN_IN_REQUIRED))
        assertEquals(SyncErrorKind.CONSENT, gmailAuthErrorKind(CommonStatusCodes.RESOLUTION_REQUIRED))
    }

    @Test
    fun authErrorKindReturnsNullForOtherStatusCodes() {
        assertNull(gmailAuthErrorKind(CommonStatusCodes.DEVELOPER_ERROR))
        assertNull(gmailAuthErrorKind(CommonStatusCodes.SUCCESS))
        assertNull(gmailAuthErrorKind(123456))
    }

    @Test
    fun syncFailureLabelMapsExecutionTimeoutToNetwork() {
        val failure = ExecutionException(TimeoutException("secret timeout detail"))
        assertEquals(syncErrorLabel(SyncErrorKind.NETWORK), syncFailureLabel(failure))
    }

    @Test
    fun syncFailureLabelMapsNestedNeedsConsentToConsent() {
        val failure = ExecutionException(
            IllegalStateException("secret wrapper detail", NeedsConsent()),
        )
        assertEquals(syncErrorLabel(SyncErrorKind.CONSENT), syncFailureLabel(failure))
    }

    @Test
    fun syncFailureLabelDoesNotEchoExceptionMessage() {
        val label = syncFailureLabel(
            ExecutionException("secretToken123", IllegalStateException("private detail")),
        )
        assertTrue(label.startsWith("同步失败"))
        assertFalse(label.contains("secretToken123"))
    }

    @Test
    fun watchHistoryIdRequiresMatchingAddressAndReturnsRawId() {
        val matching = JSONObject()
            .put("emailAddress", "User.Name@Example.COM")
            .put("historyId", "000123456789")
        assertEquals(
            "000123456789",
            gmailWatchHistoryId(matching, "user.name@example.com"),
        )

        val missingAddress = JSONObject().put("historyId", "123")
        assertThrows(NeedsConsent::class.java) {
            gmailWatchHistoryId(missingAddress, "user@example.com")
        }

        val mismatched = JSONObject()
            .put("emailAddress", "other@example.com")
            .put("historyId", "123")
        assertThrows(NeedsConsent::class.java) {
            gmailWatchHistoryId(mismatched, "user@example.com")
        }
    }
}
