package uk.gov.defra.mmocatchrecord.feature.signin.data

import uk.gov.defra.mmocatchrecord.feature.signin.domain.SessionRefreshResult
import uk.gov.defra.mmocatchrecord.feature.signin.domain.SessionRefresher

/**
 * Forces a network refresh so a cached access token cannot mask a revoked session (ADR 0031). The token
 * itself is never returned or read here.
 */
internal class MsalSessionRefresher(
    private val nativeAuthClient: NativeAuthClient,
) : SessionRefresher {
    override suspend fun refresh(): SessionRefreshResult =
        when (nativeAuthClient.refreshSession(listOf(API_SCOPE), forceRefresh = true)) {
            SilentRefreshOutcome.Refreshed -> SessionRefreshResult.REFRESHED
            SilentRefreshOutcome.SessionRejected, SilentRefreshOutcome.NoAccount -> SessionRefreshResult.REJECTED
            is SilentRefreshOutcome.Transient -> SessionRefreshResult.TRANSIENT
        }
}
