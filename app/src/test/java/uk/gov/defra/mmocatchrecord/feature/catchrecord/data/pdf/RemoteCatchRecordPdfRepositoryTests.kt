package uk.gov.defra.mmocatchrecord.feature.catchrecord.data.pdf

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.junit4.MockWebServerRule
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import retrofit2.Retrofit
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.pdf.PdfDownloadError
import java.util.concurrent.TimeUnit

/** [RemoteCatchRecordPdfRepository] against a real MockWebServer round trip. */
class RemoteCatchRecordPdfRepositoryTests {
    @JvmField
    @Rule
    val serverRule = MockWebServerRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun repository(
        maxBytes: Long = 1024,
        readTimeoutMillis: Long = 5_000,
    ): RemoteCatchRecordPdfRepository {
        val client =
            OkHttpClient
                .Builder()
                .readTimeout(readTimeoutMillis, TimeUnit.MILLISECONDS)
                .build()
        val api =
            Retrofit
                .Builder()
                .baseUrl(serverRule.server.url("/catch-recording-service/"))
                .client(client)
                .build()
                .create(CatchRecordPdfApi::class.java)
        return RemoteCatchRecordPdfRepository(api, PdfFileStore(tempFolder.root, maxBytes), Dispatchers.Unconfined)
    }

    private fun pdfResponse(
        body: String = "%PDF-1.7 hello",
        contentType: String = "application/pdf",
        code: Int = 200,
        disposition: String? = null,
    ) = MockResponse
        .Builder()
        .code(code)
        .addHeader("Content-Type", contentType)
        .apply { disposition?.let { addHeader("Content-Disposition", it) } }
        .body(body)
        .build()

    private fun failureOf(serverRecordId: String = "B1-2-3"): Throwable =
        runBlocking { repository().download(serverRecordId, 1) }.exceptionOrNull()!!

    @Test
    fun `200 application pdf is stored and the request is a GET for the record and submission number`() {
        serverRule.server.enqueue(pdfResponse())

        val pdf = runBlocking { repository().download("srv-1", 3) }.getOrThrow()

        assertEquals("catch-record-3.pdf", pdf.fileName)
        assertEquals("%PDF-1.7 hello", pdf.file.readText())
        val request = serverRule.server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/catch-recording-service/v1/catch-records/srv-1/submissions/3/pdf", request.url.encodedPath)
        assertEquals(null, request.url.encodedQuery)
        assertEquals("application/pdf, application/json", request.headers["Accept"])
    }

    @Test
    fun `a valid Content-Disposition filename is used as the display name`() {
        serverRule.server.enqueue(pdfResponse(disposition = "attachment; filename=\"GBR-B1-270726-150815.pdf\""))

        val pdf = runBlocking { repository().download("srv-1", 1) }.getOrThrow()

        assertEquals("GBR-B1-270726-150815.pdf", pdf.fileName)
    }

    @Test
    fun `unsafe or missing Content-Disposition values fall back to the numbered name`() {
        listOf(
            "attachment; filename=\"../etc/passwd.pdf\"",
            "attachment; filename=\"a\"b.pdf\"",
            "attachment; filename=report.pdf",
            "attachment; filename=\"report.exe\"",
            "attachment; filename=\"report.json\"",
            null,
        ).forEach { header ->
            serverRule.server.enqueue(pdfResponse(disposition = header))

            val pdf = runBlocking { repository().download("srv-1", 12) }.getOrThrow()

            assertEquals(header, "catch-record-12.pdf", pdf.fileName)
        }
    }

    @Test
    fun `an IllegalArgumentException from the api maps to NotFound`() {
        val api =
            object : CatchRecordPdfApi {
                override suspend fun download(
                    id: String,
                    submissionNumber: Int,
                    accept: String,
                ): retrofit2.Response<okhttp3.ResponseBody> = throw IllegalArgumentException("bad path")
            }
        val repository = RemoteCatchRecordPdfRepository(api, PdfFileStore(tempFolder.root), Dispatchers.Unconfined)

        val error = runBlocking { repository.download("..", 1) }.exceptionOrNull()

        assertEquals(PdfDownloadError.NotFound, error)
    }

    @Test
    fun `dot segments and percent sequences are sent as a single encoded segment`() {
        serverRule.server.enqueue(pdfResponse())

        runBlocking { repository().download("%2e%2e", 1) }
        val traversal = runBlocking { repository().download("..", 1) }.exceptionOrNull()

        assertEquals(
            "/catch-recording-service/v1/catch-records/%252e%252e/submissions/1/pdf",
            serverRule.server
                .takeRequest()
                .url.encodedPath,
        )
        assertEquals(PdfDownloadError.NotFound, traversal)
        assertEquals(1, serverRule.server.requestCount)
    }

    @Test
    fun `an id containing slashes is encoded as one path segment`() {
        serverRule.server.enqueue(pdfResponse())

        runBlocking { repository().download("a/b", 1) }

        assertEquals(
            "/catch-recording-service/v1/catch-records/a%2Fb/submissions/1/pdf",
            serverRule.server
                .takeRequest()
                .url.encodedPath,
        )
    }

    @Test
    fun `http errors map to typed errors`() {
        mapOf(
            401 to PdfDownloadError.Unauthorised,
            403 to PdfDownloadError.Forbidden,
            404 to PdfDownloadError.NotFound,
        ).forEach { (code, expected) ->
            serverRule.server.enqueue(
                MockResponse
                    .Builder()
                    .code(code)
                    .body("{}")
                    .build(),
            )
            assertEquals("HTTP $code", expected, failureOf())
        }
    }

    @Test
    fun `5xx and other failures are transient and retryable`() {
        listOf(500, 503, 429).forEach { code ->
            serverRule.server.enqueue(
                MockResponse
                    .Builder()
                    .code(code)
                    .body("oops")
                    .build(),
            )
            val error = failureOf()
            assertTrue("HTTP $code", error is PdfDownloadError.Transient)
            assertTrue((error as PdfDownloadError).isRetryable)
        }
    }

    @Test
    fun `a read timeout is transient`() {
        serverRule.server.enqueue(
            MockResponse
                .Builder()
                .code(200)
                .addHeader("Content-Type", "application/pdf")
                .headersDelay(2, TimeUnit.SECONDS)
                .build(),
        )

        val error = runBlocking { repository(readTimeoutMillis = 200).download("R1", 1) }.exceptionOrNull()

        assertTrue(error is PdfDownloadError.Transient)
    }

    @Test
    fun `wrong content type is invalid`() {
        serverRule.server.enqueue(pdfResponse(contentType = "text/html"))

        assertEquals(PdfDownloadError.Invalid, failureOf())
    }

    @Test
    fun `missing content type is invalid`() {
        serverRule.server.enqueue(
            MockResponse
                .Builder()
                .code(200)
                .body("%PDF-1")
                .build(),
        )

        assertEquals(PdfDownloadError.Invalid, failureOf())
    }

    @Test
    fun `body without the pdf header is invalid`() {
        serverRule.server.enqueue(pdfResponse(body = "<html>login</html>"))

        assertEquals(PdfDownloadError.Invalid, failureOf())
    }

    @Test
    fun `oversize body is invalid`() {
        serverRule.server.enqueue(pdfResponse(body = "%PDF-" + "x".repeat(5_000)))

        assertEquals(PdfDownloadError.Invalid, failureOf())
    }

    @Test
    fun `a 2xx other than 200 is invalid`() {
        serverRule.server.enqueue(pdfResponse(code = 206))

        assertEquals(PdfDownloadError.Invalid, failureOf())
    }

    @Test
    fun `unavailable repository reports not configured`() {
        val error = runBlocking { UnavailableCatchRecordPdfRepository().download("R1", 1) }.exceptionOrNull()

        assertEquals(PdfDownloadError.NotConfigured, error)
    }
}
