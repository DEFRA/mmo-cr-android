package uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.pdf

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.CatchRecordDraft
import uk.gov.defra.mmocatchrecord.feature.catchrecord.presentation.wizard.flow.FakeNetworkConnectivityChecker

class DownloadCatchRecordPdfUseCaseTests {
    private val repository = FakeCatchRecordPdfRepository()

    private fun useCase(connected: Boolean = true) =
        DownloadCatchRecordPdfUseCase(repository, FakeNetworkConnectivityChecker(connected = connected))

    @Test
    fun `offline fails with Offline and makes no repository call`() {
        val result = runBlocking { useCase(connected = false)("R1", 1) }

        assertEquals(PdfDownloadError.Offline, result.exceptionOrNull())
        assertEquals(0, repository.callCount)
    }

    @Test
    fun `malformed ids fail with NotFound and make no repository call`() {
        val tooLong = "a".repeat(201)

        listOf("..", ".", "%2e", "%2e%2e", "a/b", "a\\b", "a b", "a.b", "a?x=1", "R1\n", "", " ", tooLong).forEach {
            assertEquals(it, PdfDownloadError.NotFound, runBlocking { useCase()(it, 1) }.exceptionOrNull())
        }
        assertEquals(0, repository.callCount)
    }

    @Test
    fun `submission numbers outside 1 to 1000 fail with NotFound and make no repository call`() {
        listOf(Int.MIN_VALUE, -1, 0, 1001, Int.MAX_VALUE).forEach {
            assertEquals(
                it.toString(),
                PdfDownloadError.NotFound,
                runBlocking { useCase()("R1", it) }.exceptionOrNull(),
            )
        }
        assertEquals(0, repository.callCount)
    }

    @Test
    fun `boundary ids and numbers pass validation`() {
        val longest = "a".repeat(200)

        runBlocking {
            useCase()(longest, 1)
            useCase()("3f2b8c1e-9d4a-4e7b-8a61-0c5d2f9e7b34", 1000)
        }

        assertEquals(2, repository.callCount)
        assertEquals("3f2b8c1e-9d4a-4e7b-8a61-0c5d2f9e7b34", repository.lastServerRecordId)
        assertEquals(1000, repository.lastSubmissionNumber)
    }

    @Test
    fun `online delegates the id and number to the repository`() {
        val result = runBlocking { useCase()("R1", 3) }

        assertEquals(repository.result, result)
        assertEquals(1, repository.callCount)
        assertEquals("R1", repository.lastServerRecordId)
        assertEquals(3, repository.lastSubmissionNumber)
    }

    @Test
    fun `pdf target needs both the server id and the submission number and ignores the reference`() {
        fun draft(
            serverId: String?,
            number: Int?,
        ) = CatchRecordDraft(
            id = "d",
            vesselId = "v",
            modifiedAtEpochMillis = 0L,
            catchRecordReference = "GBR-B1-270726-150815",
            serverCatchRecordId = serverId,
            pdfSubmissionNumber = number,
        )

        assertEquals(PdfTarget("srv-1", 2), draft("srv-1", 2).pdfTarget())
        assertNull(draft(null, 2).pdfTarget())
        assertNull(draft("srv-1", null).pdfTarget())
        assertNull(draft(null, null).pdfTarget())
    }

    @Test
    fun `errors expose retryability`() {
        assertEquals(true, PdfDownloadError.Offline.isRetryable)
        assertEquals(true, PdfDownloadError.Transient().isRetryable)
        listOf(
            PdfDownloadError.Unauthorised,
            PdfDownloadError.Forbidden,
            PdfDownloadError.NotFound,
            PdfDownloadError.Invalid,
            PdfDownloadError.NotConfigured,
        ).forEach { assertEquals(false, it.isRetryable) }
    }
}
