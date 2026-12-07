package uk.gov.defra.mmocatchrecord.feature.catchrecord.data.pdf

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.ResponseBody
import okio.Buffer
import okio.buffer
import okio.sink
import timber.log.Timber
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.pdf.PdfDownloadError
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.pdf.PdfFile
import java.io.File
import java.io.IOException

private const val DEFAULT_MAX_BYTES = 25L * 1024 * 1024
private const val CHUNK_BYTES = 8L * 1024
private const val PART_SUFFIX = ".part"
private const val PDF_MAGIC = "%PDF-"

/** Streams a response body into `cacheDir/pdf/` atomically and validates it is a PDF within [maxBytes]. */
class PdfFileStore(
    cacheDir: File,
    private val maxBytes: Long = DEFAULT_MAX_BYTES,
) {
    private val directory = File(cacheDir, "pdf")

    /** Replaces earlier files, then writes [body] as an allow-listed [fileName] atomically via `.part`. */
    @Throws(IOException::class, PdfDownloadError::class)
    suspend fun save(
        fileName: String,
        body: ResponseBody,
    ): PdfFile {
        clear()
        ensureDirectory()
        if (body.contentLength() > maxBytes) throw PdfDownloadError.Invalid
        val target = File(directory, fileName)
        val partial = File(directory, fileName + PART_SUFFIX)
        try {
            writeValidated(body, partial)
            publish(partial, target)
        } finally {
            deleteIfPresent(partial)
        }
        return PdfFile(file = target, fileName = fileName)
    }

    /** Removes a cached PDF once it is saved or abandoned. */
    fun delete(pdf: PdfFile) {
        deleteIfPresent(pdf.file)
    }

    /** Removes every cached PDF and partial file. */
    fun clear() {
        directory.listFiles()?.forEach(::deleteIfPresent)
    }

    private fun deleteIfPresent(file: File) {
        if (file.exists() && !file.delete()) Timber.w("PDF cache file not deleted")
    }

    private fun ensureDirectory() {
        if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Cannot create PDF cache directory")
    }

    private fun publish(
        partial: File,
        target: File,
    ) {
        if (!partial.renameTo(target)) throw IOException("Cannot finalise PDF file")
    }

    private suspend fun writeValidated(
        body: ResponseBody,
        destination: File,
    ) {
        val source = body.source()
        val magicLength = PDF_MAGIC.length.toLong()
        if (!source.request(magicLength) || source.peek().readUtf8(magicLength) != PDF_MAGIC) {
            throw PdfDownloadError.Invalid
        }
        destination.sink().buffer().use { sink ->
            val chunk = Buffer()
            var total = 0L
            while (source.read(chunk, CHUNK_BYTES) != -1L) {
                currentCoroutineContext().ensureActive()
                total += chunk.size
                if (total > maxBytes) throw PdfDownloadError.Invalid
                sink.write(chunk, chunk.size)
            }
        }
    }
}
