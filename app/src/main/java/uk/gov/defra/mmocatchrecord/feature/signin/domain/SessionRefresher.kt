package uk.gov.defra.mmocatchrecord.feature.signin.domain

/** Result of a silent session refresh against the identity provider (ADR 0030). Carries no token. */
enum class SessionRefreshResult {
    /** The identity provider still accepts the session. */
    REFRESHED,

    /** The refresh token is expired or revoked, or no account exists: the session is over. */
    REJECTED,

    /** Offline, throttled or unclassified: nothing is learned, so nothing changes. */
    TRANSIENT,
}

/** Port the root coordinator uses to re-verify the session online without UI. */
fun interface SessionRefresher {
    suspend fun refresh(): SessionRefreshResult
}
