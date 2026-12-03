package uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.pdf

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.CatchRecordDraft
import uk.gov.defra.mmocatchrecord.feature.catchrecord.presentation.wizard.flow.FakeNetworkConnectivityChecker

class DownloadCatchRecordPdfUseCaseTests {
    @Test
    fun `offline fails with Offline and makes no repository call`() {
        val repository = FakeCatchRecordPdfRepository()
        val useCase = DownloadCatchRecordPdfUseCase(repository, FakeNetworkConnectivityChecker(connected = false))

        val result = runBlocking { useCase("R1") }

        assertEquals(PdfDownloadError.Offline, result.exceptionOrNull())
        assertEquals(0, repository.callCount)
    }

    @Test
    fun `blank reference fails with NotFound and makes no repository call`() {
        val repository = FakeCatchRecordPdfRepository()
        val useCase = DownloadCatchRecordPdfUseCase(repository, FakeNetworkConnectivityChecker(connected = true))

        assertEquals(PdfDownloadError.NotFound, runBlocking { useCase(" ") }.exceptionOrNull())
        assertEquals(0, repository.callCount)
    }

    @Test
    fun `malformed references fail with NotFound and make no repository call`() {
        val repository = FakeCatchRecordPdfRepository()
        val useCase = DownloadCatchRecordPdfUseCase(repository, FakeNetworkConnectivityChecker(connected = true))

        listOf("..", ".", "%2e", "%2e%2e", "a/b", "a\\b", "a b", "a.b", "a?x=1", "R1\n", "").forEach {
            assertEquals(it, PdfDownloadError.NotFound, runBlocking { useCase(it) }.exceptionOrNull())
        }
        assertEquals(0, repository.callCount)
    }

    @Test
    fun `allowed characters pass validation`() {
        val repository = FakeCatchRecordPdfRepository()
        val useCase = DownloadCatchRecordPdfUseCase(repository, FakeNetworkConnectivityChecker(connected = true))

        assertEquals(repository.result, runBlocking { useCase("B14974-27072026_150815") })
    }

    @Test
    fun `server record ids such as UUIDs pass validation`() {
        val repository = FakeCatchRecordPdfRepository()
        val useCase = DownloadCatchRecordPdfUseCase(repository, FakeNetworkConnectivityChecker(connected = true))

        runBlocking { useCase("3f2b8c1e-9d4a-4e7b-8a61-0c5d2f9e7b34") }

        assertEquals("3f2b8c1e-9d4a-4e7b-8a61-0c5d2f9e7b34", repository.lastReference)
    }

    @Test
    fun `pdf record id prefers the server id and falls back to the reference`() {
        fun draft(
            serverId: String?,
            reference: String?,
        ) = CatchRecordDraft(
            id = "d",
            vesselId = "v",
            modifiedAtEpochMillis = 0L,
            catchRecordReference = reference,
            serverCatchRecordId = serverId,
        )

        assertEquals("srv-1", draft("srv-1", "GBR-B1-270726-150815").pdfRecordId())
        assertEquals("GBR-B1-270726-150815", draft(null, "GBR-B1-270726-150815").pdfRecordId())
        assertEquals(null, draft(null, null).pdfRecordId())
    }

    @Test
    fun `online delegates to the repository`() {
        val repository = FakeCatchRecordPdfRepository()
        val useCase = DownloadCatchRecordPdfUseCase(repository, FakeNetworkConnectivityChecker(connected = true))

        val result = runBlocking { useCase("R1") }

        assertEquals(repository.result, result)
        assertEquals(1, repository.callCount)
        assertEquals("R1", repository.lastReference)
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
