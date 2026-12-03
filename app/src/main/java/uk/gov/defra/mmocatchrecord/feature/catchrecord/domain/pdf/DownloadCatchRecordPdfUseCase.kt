package uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.pdf

import uk.gov.defra.mmocatchrecord.core.connectivity.NetworkConnectivityChecker
import javax.inject.Inject

private val VALID_RECORD_ID = Regex("[A-Za-z0-9_-]+")
private const val MAX_RECORD_ID_LENGTH = 200
private val SUBMISSION_NUMBERS = 1..1000

/** Downloads a catch-record PDF, refusing malformed ids/numbers and any request while offline (ADR 0029). */
class DownloadCatchRecordPdfUseCase
    @Inject
    constructor(
        private val repository: CatchRecordPdfRepository,
        private val connectivityChecker: NetworkConnectivityChecker,
    ) {
        suspend operator fun invoke(
            serverRecordId: String,
            submissionNumber: Int,
        ): Result<PdfFile> =
            when {
                serverRecordId.length > MAX_RECORD_ID_LENGTH || !VALID_RECORD_ID.matches(serverRecordId) ->
                    Result.failure(PdfDownloadError.NotFound)
                submissionNumber !in SUBMISSION_NUMBERS -> Result.failure(PdfDownloadError.NotFound)
                !connectivityChecker.isConnected() -> Result.failure(PdfDownloadError.Offline)
                else -> repository.download(serverRecordId, submissionNumber)
            }
    }
