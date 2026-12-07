package uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.pdf

import android.net.Uri
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.CatchRecordDraft
import java.io.File

/** A downloaded catch-record PDF held in app-private cache, with the file name to offer the user. */
data class PdfFile(
    val file: File,
    val fileName: String,
)

/** Why a PDF download failed; [isRetryable] is true only when trying again could succeed (ADR 0029). */
sealed class PdfDownloadError(
    val isRetryable: Boolean,
    cause: Throwable? = null,
) : Exception(null, cause) {
    /** No connectivity; raised before any request is made. */
    data object Offline : PdfDownloadError(isRetryable = true)

    /** HTTP 401: the session or token is no longer accepted. */
    data object Unauthorised : PdfDownloadError(isRetryable = false)

    /** HTTP 403: the server does not allow this user's role to download. */
    data object Forbidden : PdfDownloadError(isRetryable = false)

    /** HTTP 404, or a malformed identifier. */
    data object NotFound : PdfDownloadError(isRetryable = false)

    /** I/O failure, timeout or HTTP 5xx. */
    class Transient(
        cause: Throwable? = null,
    ) : PdfDownloadError(isRetryable = true, cause = cause)

    /** The response was not an acceptable PDF (wrong type, missing %PDF- header, too large). */
    data object Invalid : PdfDownloadError(isRetryable = false)

    /** The PDF download switch (ENABLE_RECORD_PDF) is off. */
    data object NotConfigured : PdfDownloadError(isRetryable = false)
}

/** Downloads the PDF for one submission of a submitted catch record. */
fun interface CatchRecordPdfRepository {
    suspend fun download(
        serverRecordId: String,
        submissionNumber: Int,
    ): Result<PdfFile>
}

/** Whether the PDF download feature is configured for this build; hides the button when false. */
fun interface CatchRecordPdfAvailability {
    fun isAvailable(): Boolean
}

/** Removes stale cached PDFs left by an earlier session. */
fun interface PdfCacheCleaner {
    fun clear()
}

/** Copies a cached PDF to a user-chosen document [Uri]. */
fun interface PdfSaver {
    suspend fun save(
        pdf: PdfFile,
        destination: Uri,
    ): Result<Unit>
}

/** What the PDF route needs: the server record id and the PDF_RECEIPT submission number (ADR 0029). */
data class PdfTarget(
    val serverRecordId: String,
    val submissionNumber: Int,
)

/** The PDF target, or null (button hidden) until the submit response gave both a server id and a number. */
fun CatchRecordDraft.pdfTarget(): PdfTarget? {
    val id = serverCatchRecordId ?: return null
    val number = pdfSubmissionNumber ?: return null
    return PdfTarget(id, number)
}
