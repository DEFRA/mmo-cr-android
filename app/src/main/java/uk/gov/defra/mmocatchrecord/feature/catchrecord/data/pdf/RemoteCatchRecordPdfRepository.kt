package uk.gov.defra.mmocatchrecord.feature.catchrecord.data.pdf

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.ResponseBody
import retrofit2.Response
import timber.log.Timber
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.pdf.CatchRecordPdfRepository
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.pdf.PdfDownloadError
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.pdf.PdfFile
import java.io.IOException

private const val HTTP_OK = 200
private const val HTTP_UNAUTHORIZED = 401
private const val HTTP_FORBIDDEN = 403
private const val HTTP_NOT_FOUND = 404

/** Fetches the PDF over the authenticated client, stores it via [store] and maps failures to [PdfDownloadError]. */
internal class RemoteCatchRecordPdfRepository(
    private val api: CatchRecordPdfApi,
    private val store: PdfFileStore,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : CatchRecordPdfRepository {
    override suspend fun download(
        serverRecordId: String,
        submissionNumber: Int,
    ): Result<PdfFile> =
        withContext(ioDispatcher) {
            try {
                Result.success(fetch(serverRecordId, submissionNumber))
            } catch (error: PdfDownloadError) {
                Result.failure(error)
            } catch (_: IllegalArgumentException) {
                Result.failure(PdfDownloadError.NotFound)
            } catch (error: IOException) {
                Timber.w("Catch record PDF download failed: %s", error.javaClass.simpleName)
                Result.failure(PdfDownloadError.Transient(error))
            }
        }

    private suspend fun fetch(
        serverRecordId: String,
        submissionNumber: Int,
    ): PdfFile {
        val response = api.download(serverRecordId, submissionNumber)
        val body = response.body()
        if (!response.isSuccessful || body == null) {
            response.errorBody()?.close()
            throw errorFor(response)
        }
        body.use {
            if (response.code() != HTTP_OK || !it.isPdf()) throw PdfDownloadError.Invalid
            return store.save(suggestedFileName(response.headers()["Content-Disposition"], submissionNumber), it)
        }
    }

    private fun errorFor(response: Response<ResponseBody>): PdfDownloadError =
        when (response.code()) {
            HTTP_UNAUTHORIZED -> PdfDownloadError.Unauthorised
            HTTP_FORBIDDEN -> PdfDownloadError.Forbidden
            HTTP_NOT_FOUND -> PdfDownloadError.NotFound
            HTTP_OK -> PdfDownloadError.Invalid
            else -> PdfDownloadError.Transient()
        }

    private fun ResponseBody.isPdf(): Boolean {
        val type = contentType() ?: return false
        return type.type == "application" && type.subtype == "pdf"
    }
}

/** Used when no catch-record service URL is configured; the UI hides the button so this is a safety net. */
internal class UnavailableCatchRecordPdfRepository : CatchRecordPdfRepository {
    override suspend fun download(
        serverRecordId: String,
        submissionNumber: Int,
    ): Result<PdfFile> = Result.failure(PdfDownloadError.NotConfigured)
}
