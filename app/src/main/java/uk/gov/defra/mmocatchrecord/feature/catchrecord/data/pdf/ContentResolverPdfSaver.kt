package uk.gov.defra.mmocatchrecord.feature.catchrecord.data.pdf

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.pdf.PdfFile
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.pdf.PdfSaver
import java.io.IOException

/** Copies the cached PDF to the document the user picked in the system Save-as dialogue (no storage permission). */
class ContentResolverPdfSaver(
    private val contentResolver: ContentResolver,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val deleteDocument: (ContentResolver, Uri) -> Boolean = DocumentsContract::deleteDocument,
) : PdfSaver {
    override suspend fun save(
        pdf: PdfFile,
        destination: Uri,
    ): Result<Unit> =
        withContext(ioDispatcher) {
            try {
                val output =
                    contentResolver.openOutputStream(destination, "wt") ?: throw IOException("No output stream")
                output.use { out -> pdf.file.inputStream().use { it.copyTo(out) } }
                Result.success(Unit)
            } catch (error: IOException) {
                discard(destination)
                Result.failure(error)
            } catch (error: SecurityException) {
                discard(destination)
                Result.failure(error)
            }
        }

    /** Best effort: removes the partly written document so no truncated PDF is left behind. */
    private fun discard(destination: Uri) {
        try {
            deleteDocument(contentResolver, destination)
        } catch (_: Exception) {
            // Not every provider supports deletion; the save failure is still reported.
        }
    }
}
