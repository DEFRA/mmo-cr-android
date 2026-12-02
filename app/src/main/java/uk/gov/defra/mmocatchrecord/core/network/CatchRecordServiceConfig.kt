package uk.gov.defra.mmocatchrecord.core.network

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Missing or invalid catch-record service URL; no fallback host is permitted. */
class MissingCatchRecordServiceUrlException :
    IllegalStateException("CATCH_RECORD_SERVICE_URL is missing or invalid; PDF download is unavailable.")

/** Validates the optional catch-record service URL and builds its PDF route (ADR 0028). */
object CatchRecordServiceConfig {
    /** PLACEHOLDER route until the backend contract is confirmed (ADR 0028); never ship as final. */
    const val PDF_PATH_PLACEHOLDER = "api/v1/catch-records/"

    /** The validated HTTPS service URL with a trailing slash; @throws MissingCatchRecordServiceUrlException. */
    fun requireServiceUrl(configuredUrl: String): String {
        val trimmed = configuredUrl.trim()
        val parsed = trimmed.toHttpUrlOrNull()
        val valid =
            parsed != null &&
                parsed.isHttps &&
                parsed.username.isEmpty() &&
                parsed.password.isEmpty() &&
                parsed.query == null &&
                parsed.fragment == null
        if (!valid) throw MissingCatchRecordServiceUrlException()
        return if (trimmed.endsWith("/")) trimmed else "$trimmed/"
    }

    fun pdfApiUrl(serviceUrl: String): String = serviceUrl + PDF_PATH_PLACEHOLDER
}
