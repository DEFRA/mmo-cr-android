package uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.pdf

import uk.gov.defra.mmocatchrecord.core.connectivity.NetworkConnectivityChecker
import javax.inject.Inject

private val VALID_REFERENCE = Regex("[A-Za-z0-9_-]+")

/** Downloads a catch-record PDF, refusing malformed references and any request while offline (ADR 0028). */
class DownloadCatchRecordPdfUseCase
    @Inject
    constructor(
        private val repository: CatchRecordPdfRepository,
        private val connectivityChecker: NetworkConnectivityChecker,
    ) {
        suspend operator fun invoke(reference: String): Result<PdfFile> =
            when {
                !VALID_REFERENCE.matches(reference) -> Result.failure(PdfDownloadError.NotFound)
                !connectivityChecker.isConnected() -> Result.failure(PdfDownloadError.Offline)
                else -> repository.download(reference)
            }
    }
