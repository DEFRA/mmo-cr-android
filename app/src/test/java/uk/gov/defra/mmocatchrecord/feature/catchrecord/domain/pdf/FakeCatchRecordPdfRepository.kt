package uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.pdf

import java.io.File

/** Test double for [CatchRecordPdfRepository]; counts calls and returns a scripted result. */
class FakeCatchRecordPdfRepository(
    var result: Result<PdfFile> = Result.success(PdfFile(File("catch-record-1.pdf"), "catch-record-1.pdf")),
) : CatchRecordPdfRepository {
    var callCount = 0
        private set
    var lastServerRecordId: String? = null
        private set
    var lastSubmissionNumber: Int? = null
        private set

    /** When set, [download] suspends until this completes (to test the in-progress state). */
    var gate: kotlinx.coroutines.CompletableDeferred<Unit>? = null

    override suspend fun download(
        serverRecordId: String,
        submissionNumber: Int,
    ): Result<PdfFile> {
        callCount++
        lastServerRecordId = serverRecordId
        lastSubmissionNumber = submissionNumber
        gate?.await()
        return result
    }
}
