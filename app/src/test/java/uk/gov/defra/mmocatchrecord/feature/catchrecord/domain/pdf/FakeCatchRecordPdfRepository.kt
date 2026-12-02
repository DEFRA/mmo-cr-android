package uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.pdf

import java.io.File

/** Test double for [CatchRecordPdfRepository]; counts calls and returns a scripted result. */
class FakeCatchRecordPdfRepository(
    var result: Result<PdfFile> = Result.success(PdfFile(File("RecordYourCatch_R1.pdf"), "RecordYourCatch_R1.pdf")),
) : CatchRecordPdfRepository {
    var callCount = 0
        private set
    var lastReference: String? = null
        private set

    /** When set, [download] suspends until this completes (to test the in-progress state). */
    var gate: kotlinx.coroutines.CompletableDeferred<Unit>? = null

    override suspend fun download(reference: String): Result<PdfFile> {
        callCount++
        lastReference = reference
        gate?.await()
        return result
    }
}
