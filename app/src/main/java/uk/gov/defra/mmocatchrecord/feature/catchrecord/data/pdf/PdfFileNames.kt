package uk.gov.defra.mmocatchrecord.feature.catchrecord.data.pdf

private val QUOTED_FILENAME = Regex("(?:^|;)\\s*filename=\"([^\"]*)\"", RegexOption.IGNORE_CASE)
private val SAFE_PDF_NAME = Regex("[A-Za-z0-9][A-Za-z0-9-]{0,150}\\.pdf")

/**
 * The Save-as name: the quoted `filename` from [contentDisposition] if it passes the web app's allow-list
 * (no traversal, quotes or control characters; `.pdf` only), else `catch-record-<n>.pdf` (ADR 0029).
 */
internal fun suggestedFileName(
    contentDisposition: String?,
    submissionNumber: Int,
): String {
    val candidate = contentDisposition?.let { QUOTED_FILENAME.find(it)?.groupValues?.get(1) }
    return if (candidate != null &&
        SAFE_PDF_NAME.matches(candidate)
    ) {
        candidate
    } else {
        "catch-record-$submissionNumber.pdf"
    }
}
