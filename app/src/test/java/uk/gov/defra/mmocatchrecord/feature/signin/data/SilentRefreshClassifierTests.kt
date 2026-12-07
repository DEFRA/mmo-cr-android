package uk.gov.defra.mmocatchrecord.feature.signin.data

import com.microsoft.identity.client.exception.MsalClientException
import com.microsoft.identity.client.exception.MsalServiceException
import com.microsoft.identity.client.exception.MsalUiRequiredException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.UnknownHostException

/** The pure silent-refresh classification (ADR 0031) built from real, public-constructor MSAL exceptions. */
class SilentRefreshClassifierTests {
    private fun classify(
        exception: Throwable?,
        browser: Boolean = false,
    ) = classifyRefreshFailure(exception, browser)

    @Test
    fun `invalid grant, no tokens and no account are a rejected session`() {
        listOf(
            MsalUiRequiredException.INVALID_GRANT,
            MsalUiRequiredException.NO_TOKENS_FOUND,
            MsalUiRequiredException.NO_ACCOUNT_FOUND,
        ).forEach { code ->
            assertEquals(code, SilentRefreshOutcome.SessionRejected, classify(MsalUiRequiredException(code, "x")))
        }
    }

    @Test
    fun `an invalid_grant code on any MSAL exception is a rejected session`() {
        assertEquals(
            SilentRefreshOutcome.SessionRejected,
            classify(MsalServiceException("invalid_grant", "x", 400, null)),
        )
    }

    @Test
    fun `a browser-required error is a rejected session`() {
        assertEquals(SilentRefreshOutcome.SessionRejected, classify(null, browser = true))
    }

    @Test
    fun `network client errors and IO causes are transient network failures`() {
        val network = SilentRefreshOutcome.Transient("network")

        assertEquals(network, classify(MsalClientException(MsalClientException.DEVICE_NETWORK_NOT_AVAILABLE, "x")))
        assertEquals(network, classify(MsalClientException(MsalClientException.IO_ERROR, "x")))
        assertEquals(network, classify(RuntimeException("wrapper", UnknownHostException("host"))))
        assertEquals(network, classify(IOException("timeout")))
    }

    @Test
    fun `throttling and server errors are transient service failures`() {
        val service = SilentRefreshOutcome.Transient("service")

        assertEquals(service, classify(MsalServiceException("x", "m", 429, null)))
        assertEquals(service, classify(MsalServiceException("x", "m", 500, null)))
        assertEquals(service, classify(MsalServiceException("x", "m", 503, null)))
        val unavailable = MsalServiceException(MsalServiceException.SERVICE_NOT_AVAILABLE, "m", 400, null)
        assertEquals(service, classify(unavailable))
        assertEquals(service, classify(MsalServiceException(MsalServiceException.REQUEST_TIMEOUT, "m", 400, null)))
    }

    @Test
    fun `anything unknown is transient and never rejects the session`() {
        val unclassified = SilentRefreshOutcome.Transient("unclassified")

        assertEquals(unclassified, classify(null))
        assertEquals(unclassified, classify(IllegalStateException("boom")))
        assertEquals(unclassified, classify(MsalServiceException("something_else", "m", 400, null)))
        assertEquals(unclassified, classify(MsalClientException("something_else", "m")))
        assertEquals(unclassified, classify(MsalUiRequiredException("interaction_required", "m")))
    }

    @Test
    fun `the outcome never carries the SDK message`() {
        val outcome = classify(MsalClientException("something_else", "secret-bearer-abc123"))

        assertTrue(outcome is SilentRefreshOutcome.Transient)
        assertEquals("unclassified", (outcome as SilentRefreshOutcome.Transient).safeDiagnostic)
    }
}
