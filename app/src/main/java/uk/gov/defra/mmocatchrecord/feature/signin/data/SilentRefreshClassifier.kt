package uk.gov.defra.mmocatchrecord.feature.signin.data

import com.microsoft.identity.client.exception.MsalClientException
import com.microsoft.identity.client.exception.MsalException
import com.microsoft.identity.client.exception.MsalServiceException
import com.microsoft.identity.client.exception.MsalUiRequiredException

private const val INVALID_GRANT_CODE = "invalid_grant"
private const val HTTP_TOO_MANY_REQUESTS = 429
private const val HTTP_SERVER_ERROR_FROM = 500
private const val HTTP_SERVER_ERROR_TO = 599

private val REJECTED_UI_REQUIRED_CODES =
    setOf(
        MsalUiRequiredException.INVALID_GRANT,
        MsalUiRequiredException.NO_TOKENS_FOUND,
        MsalUiRequiredException.NO_ACCOUNT_FOUND,
    )

private val NETWORK_CLIENT_CODES =
    setOf(MsalClientException.DEVICE_NETWORK_NOT_AVAILABLE, MsalClientException.IO_ERROR)

private val TRANSIENT_SERVICE_CODES =
    setOf(MsalServiceException.SERVICE_NOT_AVAILABLE, MsalServiceException.REQUEST_TIMEOUT)

/**
 * Pure mapping of a silent-refresh failure onto [SilentRefreshOutcome] (ADR 0031), using exception types and
 * public error codes only. Never reads a message; unknown failures are transient so they never sign a user out.
 */
internal fun classifyRefreshFailure(
    exception: Throwable?,
    isBrowserRequired: Boolean,
): SilentRefreshOutcome =
    when {
        isBrowserRequired -> SilentRefreshOutcome.SessionRejected
        exception is MsalUiRequiredException ->
            if (exception.errorCode in REJECTED_UI_REQUIRED_CODES) {
                SilentRefreshOutcome.SessionRejected
            } else {
                SilentRefreshOutcome.Transient(UNCLASSIFIED)
            }
        exception is MsalException && exception.errorCode == INVALID_GRANT_CODE -> SilentRefreshOutcome.SessionRejected
        exception is MsalClientException && exception.errorCode in NETWORK_CLIENT_CODES ->
            SilentRefreshOutcome.Transient(NETWORK)
        hasNetworkCause(exception) -> SilentRefreshOutcome.Transient(NETWORK)
        exception is MsalServiceException && exception.isTransientService() -> SilentRefreshOutcome.Transient(SERVICE)
        else -> SilentRefreshOutcome.Transient(UNCLASSIFIED)
    }

private fun MsalServiceException.isTransientService(): Boolean =
    httpStatusCode == HTTP_TOO_MANY_REQUESTS ||
        httpStatusCode in HTTP_SERVER_ERROR_FROM..HTTP_SERVER_ERROR_TO ||
        errorCode in TRANSIENT_SERVICE_CODES

private const val NETWORK = "network"
private const val SERVICE = "service"
private const val UNCLASSIFIED = "unclassified"
