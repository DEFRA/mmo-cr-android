package uk.gov.defra.mmocatchrecord.feature.catchrecord.data.pdf

import android.content.ContentResolver
import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.pdf.PdfFile
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream

class ContentResolverPdfSaverTests {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private val destination = mock<Uri>()
    private val resolver = mock<ContentResolver>()

    private fun pdf() = tempFolder.newFile().apply { writeText("%PDF-1") }.let { PdfFile(it, it.name) }

    @Test
    fun `copies the file and keeps the document`() {
        val out = ByteArrayOutputStream()
        whenever(resolver.openOutputStream(destination, "wt")).thenReturn(out)
        var deleted = 0
        val saver = ContentResolverPdfSaver(resolver, Dispatchers.Unconfined) { _, _ -> ++deleted > 0 }

        val result = runBlocking { saver.save(pdf(), destination) }

        assertTrue(result.isSuccess)
        assertEquals("%PDF-1", out.toString())
        assertEquals(0, deleted)
    }

    @Test
    fun `a write failure deletes the partial document`() {
        val failing =
            object : OutputStream() {
                override fun write(b: Int): Unit = throw IOException("disk full")
            }
        whenever(resolver.openOutputStream(destination, "wt")).thenReturn(failing)
        val deleted = mutableListOf<Uri>()
        val saver = ContentResolverPdfSaver(resolver, Dispatchers.Unconfined) { _, uri -> deleted.add(uri) }

        val result = runBlocking { saver.save(pdf(), destination) }

        assertTrue(result.exceptionOrNull() is IOException)
        assertEquals(listOf(destination), deleted)
    }

    @Test
    fun `a missing stream or denied access fails and still deletes best effort`() {
        whenever(resolver.openOutputStream(destination, "wt")).thenReturn(null).thenThrow(SecurityException("no"))
        val saver =
            ContentResolverPdfSaver(resolver, Dispatchers.Unconfined) { _, _ -> error("provider cannot delete") }

        val first = runBlocking { saver.save(pdf(), destination) }
        val second = runBlocking { saver.save(pdf(), destination) }

        assertTrue(first.exceptionOrNull() is IOException)
        assertTrue(second.exceptionOrNull() is SecurityException)
    }

    @Test
    fun `an unexpected runtime failure becomes a save error and deletes the partial document`() {
        val failing =
            object : OutputStream() {
                override fun write(b: Int): Unit = throw IllegalStateException("provider bug")
            }
        whenever(resolver.openOutputStream(destination, "wt")).thenReturn(failing)
        val deleted = mutableListOf<Uri>()
        val saver = ContentResolverPdfSaver(resolver, Dispatchers.Unconfined) { _, uri -> deleted.add(uri) }

        val result = runBlocking { saver.save(pdf(), destination) }

        assertTrue(result.exceptionOrNull() is IllegalStateException)
        assertEquals(listOf(destination), deleted)
    }

    @Test
    fun `cancellation mid copy deletes the partial document and is rethrown`() {
        val deleted = mutableListOf<Uri>()
        val saver = ContentResolverPdfSaver(resolver, Dispatchers.Unconfined) { _, uri -> deleted.add(uri) }

        assertThrows(CancellationException::class.java) {
            runBlocking {
                val job = coroutineContext.job
                val cancelling =
                    object : OutputStream() {
                        override fun write(b: Int) = job.cancel()
                    }
                whenever(resolver.openOutputStream(destination, "wt")).thenReturn(cancelling)
                saver.save(pdf(), destination)
            }
        }

        assertEquals(listOf(destination), deleted)
    }
}
