package uk.gov.defra.mmocatchrecord.feature.catchrecord.data.pdf

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.pdf.PdfFile
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.pdf.PdfSaver
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

private const val BUFFER_BYTES = 8 * 1024

/** Copies the cached PDF to the document the user picked in the system Save-as dialogue (no storage permission). */
class ContentResolverPdfSaver(
    private val contentResolver: ContentResolver,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val deleteDocument: (ContentResolver, Uri) -> Boolean = DocumentsContract::deleteDocument,
) : PdfSaver {
    @Suppress("TooGenericExceptionCaught") // Any provider failure must surface as a save error.
    override suspend fun save(
        pdf: PdfFile,
        destination: Uri,
    ): Result<Unit> =
        withContext(ioDispatcher) {
            try {
                val output =
                    contentResolver.openOutputStream(destination, "wt") ?: throw IOException("No output stream")
                output.use { out -> pdf.file.inputStream().use { copy(it, out) } }
                Result.success(Unit)
            } catch (error: CancellationException) {
                discard(destination)
                throw error
            } catch (error: Exception) {
                discard(destination)
                Result.failure(error)
            }
        }

    private suspend fun copy(
        input: InputStream,
        out: OutputStream,
    ) {
        val buffer = ByteArray(BUFFER_BYTES)
        while (true) {
            currentCoroutineContext().ensureActive()
            val read = input.read(buffer)
            if (read < 0) break
            out.write(buffer, 0, read)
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
