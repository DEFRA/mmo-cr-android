package uk.gov.defra.mmocatchrecord.feature.signin.data

import timber.log.Timber

internal const val MISSING_API_SCOPE = "MSAL_API_SCOPE is not configured"

/** The packaged gateway scope (ADR 0019 Q3) as MSAL scopes, or null when blank so callers fail closed. */
internal fun apiScopesOrNull(apiScope: String): List<String>? {
    val trimmed = apiScope.trim()
    if (trimmed.isEmpty()) {
        Timber.e(MISSING_API_SCOPE)
        return null
    }
    return listOf(trimmed)
}
