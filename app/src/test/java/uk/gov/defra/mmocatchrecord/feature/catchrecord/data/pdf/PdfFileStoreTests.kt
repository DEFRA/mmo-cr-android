package uk.gov.defra.mmocatchrecord.feature.catchrecord.data.pdf

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.Source
import okio.Timeout
import okio.buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.pdf.PdfDownloadError
import java.io.File

class PdfFileStoreTests {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun body(content: String) = content.toResponseBody("application/pdf".toMediaType())

    private fun pdfDir() = File(tempFolder.root, "pdf")

    private fun PdfFileStore.saveNow(
        reference: String,
        body: ResponseBody,
    ) = runBlocking { save(reference, body) }

    @Test
    fun `saves a valid pdf under cache pdf with the sanitised name and no partial file`() {
        val store = PdfFileStore(tempFolder.root)

        val saved = store.saveNow("B14974-27072026-150815", body("%PDF-1.7 content"))

        assertEquals("RecordYourCatch_B14974-27072026-150815.pdf", saved.fileName)
        assertEquals("%PDF-1.7 content", saved.file.readText())
        assertEquals(pdfDir(), saved.file.parentFile)
        assertEquals(listOf(saved.file.name), pdfDir().list()!!.toList())
    }

    @Test
    fun `file name replaces path traversal and unsafe characters`() {
        assertEquals("RecordYourCatch_" + "______" + "etc_passwd.pdf", PdfFileStore.fileNameFor("../../etc/passwd"))
        assertEquals("RecordYourCatch_a_b_c.pdf", PdfFileStore.fileNameFor("a b\\c"))
        assertEquals("RecordYourCatch_record.pdf", PdfFileStore.fileNameFor(""))
        assertEquals(
            "RecordYourCatch_" + "a".repeat(64) + ".pdf",
            PdfFileStore.fileNameFor("a".repeat(200)),
        )
    }

    @Test
    fun `a traversal reference still lands inside the pdf directory`() {
        val saved = PdfFileStore(tempFolder.root).saveNow("../../evil", body("%PDF-1.4"))

        assertEquals(pdfDir().canonicalFile, saved.file.canonicalFile.parentFile)
    }

    @Test
    fun `rejects a body without the pdf magic bytes and leaves nothing behind`() {
        val store = PdfFileStore(tempFolder.root)

        assertThrows(PdfDownloadError.Invalid::class.java) { store.saveNow("R1", body("<html>nope</html>")) }
        assertThrows(PdfDownloadError.Invalid::class.java) { store.saveNow("R1", body("%PD")) }
        assertTrue(pdfDir().list()!!.isEmpty())
    }

    @Test
    fun `rejects a body over the size cap and leaves nothing behind`() {
        val store = PdfFileStore(tempFolder.root, maxBytes = 20)

        assertThrows(PdfDownloadError.Invalid::class.java) {
            store.saveNow("R1", body("%PDF-" + "x".repeat(100)))
        }
        assertTrue(pdfDir().list()!!.isEmpty())
    }

    @Test
    fun `rejects a body of unknown length that grows past the cap while streaming`() {
        val store = PdfFileStore(tempFolder.root, maxBytes = 20)
        val payload = Buffer().writeUtf8("%PDF-" + "x".repeat(100))
        val unknownLength =
            object : ResponseBody() {
                override fun contentType() = "application/pdf".toMediaType()

                override fun contentLength() = -1L

                override fun source() = payload
            }

        assertThrows(PdfDownloadError.Invalid::class.java) { store.saveNow("R1", unknownLength) }
        assertTrue(pdfDir().list()!!.isEmpty())
    }

    @Test
    fun `save clears leftovers from earlier downloads`() {
        val store = PdfFileStore(tempFolder.root)
        val first = store.saveNow("R1", body("%PDF-1"))
        File(pdfDir(), "stale.part").writeText("junk")

        val second = store.saveNow("R2", body("%PDF-2"))

        assertFalse(first.file.exists())
        assertEquals(listOf(second.file.name), pdfDir().list()!!.toList())
    }

    @Test
    fun `delete removes the file and clear removes everything`() {
        val store = PdfFileStore(tempFolder.root)
        val saved = store.saveNow("R1", body("%PDF-1"))

        store.delete(saved)
        assertFalse(saved.file.exists())

        store.saveNow("R2", body("%PDF-2"))
        store.clear()
        assertTrue(pdfDir().list()!!.isEmpty())
    }

    @Test
    fun `clear is a no-op when the directory does not exist`() {
        PdfFileStore(tempFolder.root).clear()
    }

    @Test
    fun `cancelling while copying stops the write and leaves no partial file`() {
        val store = PdfFileStore(tempFolder.root)

        assertThrows(CancellationException::class.java) {
            runBlocking {
                val job = coroutineContext.job
                val source =
                    object : Source {
                        private var served = false

                        override fun read(
                            sink: Buffer,
                            byteCount: Long,
                        ): Long {
                            if (served) return -1L
                            served = true
                            sink.writeUtf8("%PDF-1 content")
                            job.cancel()
                            return sink.size
                        }

                        override fun timeout() = Timeout.NONE

                        override fun close() = Unit
                    }.buffer()
                val body =
                    object : ResponseBody() {
                        override fun contentType() = null

                        override fun contentLength() = -1L

                        override fun source() = source
                    }
                store.save("R1", body)
            }
        }

        assertTrue(pdfDir().list()!!.isEmpty())
    }
}
