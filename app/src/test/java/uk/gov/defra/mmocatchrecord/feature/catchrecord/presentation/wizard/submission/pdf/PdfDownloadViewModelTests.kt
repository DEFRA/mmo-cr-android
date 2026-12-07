package uk.gov.defra.mmocatchrecord.feature.catchrecord.presentation.wizard.submission.pdf

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.kotlin.mock
import uk.gov.defra.mmocatchrecord.R
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.pdf.DownloadCatchRecordPdfUseCase
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.pdf.FakeCatchRecordPdfRepository
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.pdf.PdfCacheCleaner
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.pdf.PdfDownloadError
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.pdf.PdfFile
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.pdf.PdfSaver
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.pdf.PdfTarget
import uk.gov.defra.mmocatchrecord.feature.catchrecord.presentation.wizard.flow.FakeNetworkConnectivityChecker

@OptIn(ExperimentalCoroutinesApi::class)
class PdfDownloadViewModelTests {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var dispatcher: TestDispatcher
    private val destination = mock<Uri>()

    @Before
    fun setUp() {
        dispatcher = StandardTestDispatcher()
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun cachedPdf(): PdfFile {
        val file = tempFolder.newFile("catch-record-1.pdf").apply { writeText("%PDF-1") }
        return PdfFile(file, file.name)
    }

    private fun cachedPdf2(): PdfFile {
        val file = tempFolder.newFile().apply { writeText("%PDF-1") }
        return PdfFile(file, "catch-record-1.pdf")
    }

    private fun viewModel(
        repository: FakeCatchRecordPdfRepository,
        connected: Boolean = true,
        available: Boolean = true,
        saver: PdfSaver = PdfSaver { _, _ -> Result.success(Unit) },
        cacheCleaner: PdfCacheCleaner = PdfCacheCleaner {},
    ) = PdfDownloadViewModel(
        downloadPdf = DownloadCatchRecordPdfUseCase(repository, FakeNetworkConnectivityChecker(connected)),
        saver = saver,
        cacheCleaner = cacheCleaner,
        availability = { available },
        defaultDispatcher = dispatcher,
        ioDispatcher = dispatcher,
    )

    private fun PdfDownloadViewModel.current() = state.value.state

    @Test
    fun `unavailable feature ignores download`() =
        runTest(dispatcher) {
            val repository = FakeCatchRecordPdfRepository()
            val vm = viewModel(repository, available = false)

            vm.dispatch(PdfDownloadEvent.Download(PdfTarget("R1", 1)))
            advanceUntilIdle()

            assertFalse(vm.state.value.isAvailable)
            assertEquals(PdfDownloadState.Idle, vm.current())
            assertEquals(0, repository.callCount)
        }

    @Test
    fun `download moves Idle to InProgress to ReadyToSave and ignores a double tap`() =
        runTest(dispatcher) {
            val pdf = cachedPdf()
            val gate = CompletableDeferred<Unit>()
            val repository = FakeCatchRecordPdfRepository(Result.success(pdf)).also { it.gate = gate }
            val vm = viewModel(repository)

            vm.dispatch(PdfDownloadEvent.Download(PdfTarget("R1", 1)))
            assertEquals(PdfDownloadState.InProgress, vm.current())
            vm.dispatch(PdfDownloadEvent.Download(PdfTarget("R1", 1)))
            gate.complete(Unit)
            advanceUntilIdle()

            assertEquals(PdfDownloadState.ReadyToSave(pdf), vm.current())
            assertEquals(1, repository.callCount)
            vm.dispatch(PdfDownloadEvent.Download(PdfTarget("R1", 1)))
            advanceUntilIdle()
            assertEquals(1, repository.callCount)
        }

    @Test
    fun `offline shows the offline message without any repository call`() =
        runTest(dispatcher) {
            val repository = FakeCatchRecordPdfRepository()
            val vm = viewModel(repository, connected = false)

            vm.dispatch(PdfDownloadEvent.Download(PdfTarget("R1", 1)))
            advanceUntilIdle()

            assertEquals(PdfDownloadState.Error(R.string.pdf_error_offline, true), vm.current())
            assertEquals(0, repository.callCount)
        }

    @Test
    fun `each failure maps to its message and retryability`() =
        runTest(dispatcher) {
            val expected =
                listOf(
                    PdfDownloadError.Unauthorised to PdfDownloadState.Error(R.string.pdf_error_session_expired, false),
                    PdfDownloadError.Forbidden to PdfDownloadState.Error(R.string.pdf_error_forbidden, false),
                    PdfDownloadError.NotFound to PdfDownloadState.Error(R.string.pdf_error_not_found, false),
                    PdfDownloadError.Invalid to PdfDownloadState.Error(R.string.pdf_error_invalid, false),
                    PdfDownloadError.NotConfigured to PdfDownloadState.Error(R.string.pdf_error_not_configured, false),
                    PdfDownloadError.Transient() to PdfDownloadState.Error(R.string.pdf_error_transient, true),
                    java.io.IOException("x") to PdfDownloadState.Error(R.string.pdf_error_transient, true),
                )
            expected.forEach { (error, state) ->
                val vm = viewModel(FakeCatchRecordPdfRepository(Result.failure(error)))
                vm.dispatch(PdfDownloadEvent.Download(PdfTarget("R1", 1)))
                advanceUntilIdle()
                assertEquals(state, vm.current())
            }
        }

    @Test
    fun `retry after a transient error downloads again`() =
        runTest(dispatcher) {
            val repository = FakeCatchRecordPdfRepository(Result.failure(PdfDownloadError.Transient()))
            val vm = viewModel(repository)
            vm.dispatch(PdfDownloadEvent.Download(PdfTarget("R1", 1)))
            advanceUntilIdle()

            repository.result = Result.success(cachedPdf())
            vm.dispatch(PdfDownloadEvent.Download(PdfTarget("R1", 1)))
            advanceUntilIdle()

            assertTrue(vm.current() is PdfDownloadState.ReadyToSave)
            assertEquals(2, repository.callCount)
        }

    @Test
    fun `cancelling the picker returns to Idle and deletes the cached file`() =
        runTest(dispatcher) {
            val pdf = cachedPdf()
            val vm = viewModel(FakeCatchRecordPdfRepository(Result.success(pdf)))
            vm.dispatch(PdfDownloadEvent.Download(PdfTarget("R1", 1)))
            advanceUntilIdle()

            vm.dispatch(PdfDownloadEvent.SaveLocationChosen(null))
            advanceUntilIdle()

            assertEquals(PdfDownloadState.Idle, vm.current())
            assertFalse(pdf.file.exists())
        }

    @Test
    fun `choosing a location saves the file then deletes the cache copy`() =
        runTest(dispatcher) {
            val pdf = cachedPdf()
            var saved: Pair<PdfFile, Uri>? = null
            val vm =
                viewModel(
                    FakeCatchRecordPdfRepository(Result.success(pdf)),
                    saver = { file, uri ->
                        saved = file to uri
                        Result.success(Unit)
                    },
                )
            vm.dispatch(PdfDownloadEvent.Download(PdfTarget("R1", 1)))
            advanceUntilIdle()

            vm.dispatch(PdfDownloadEvent.SaveLocationChosen(destination))
            advanceUntilIdle()

            assertEquals(PdfDownloadState.Saved(destination), vm.current())
            assertEquals(pdf to destination, saved)
            assertFalse(pdf.file.exists())
        }

    @Test
    fun `a failed save shows a retryable error and still removes the cache copy`() =
        runTest(dispatcher) {
            val pdf = cachedPdf()
            val vm =
                viewModel(
                    FakeCatchRecordPdfRepository(Result.success(pdf)),
                    saver = { _, _ -> Result.failure(java.io.IOException("disk")) },
                )
            vm.dispatch(PdfDownloadEvent.Download(PdfTarget("R1", 1)))
            advanceUntilIdle()

            vm.dispatch(PdfDownloadEvent.SaveLocationChosen(destination))
            advanceUntilIdle()

            assertEquals(PdfDownloadState.Error(R.string.pdf_error_save_failed, true), vm.current())
            assertFalse(pdf.file.exists())
        }

    @Test
    fun `a picker result with nothing ready is ignored`() =
        runTest(dispatcher) {
            val vm = viewModel(FakeCatchRecordPdfRepository())

            vm.dispatch(PdfDownloadEvent.SaveLocationChosen(destination))
            advanceUntilIdle()

            assertEquals(PdfDownloadState.Idle, vm.current())
        }

    @Test
    fun `saving is busy, ignores a second picker result and a download, then completes`() =
        runTest(dispatcher) {
            val pdf = cachedPdf()
            val gate = CompletableDeferred<Unit>()
            var saves = 0
            val repository = FakeCatchRecordPdfRepository(Result.success(pdf))
            val vm =
                viewModel(
                    repository,
                    saver = { _, _ ->
                        saves++
                        gate.await()
                        Result.success(Unit)
                    },
                )
            vm.dispatch(PdfDownloadEvent.Download(PdfTarget("R1", 1)))
            advanceUntilIdle()

            vm.dispatch(PdfDownloadEvent.SaveLocationChosen(destination))
            assertEquals(PdfDownloadState.Saving, vm.current())
            vm.dispatch(PdfDownloadEvent.SaveLocationChosen(destination))
            vm.dispatch(PdfDownloadEvent.Download(PdfTarget("R1", 1)))
            gate.complete(Unit)
            advanceUntilIdle()

            assertEquals(1, saves)
            assertEquals(1, repository.callCount)
            assertEquals(PdfDownloadState.Saved(destination), vm.current())
        }

    @Test
    fun `a picker result while in progress or after saving is ignored`() =
        runTest(dispatcher) {
            val gate = CompletableDeferred<Unit>()
            val repository = FakeCatchRecordPdfRepository(Result.success(cachedPdf())).also { it.gate = gate }
            val vm = viewModel(repository)
            vm.dispatch(PdfDownloadEvent.Download(PdfTarget("R1", 1)))

            vm.dispatch(PdfDownloadEvent.SaveLocationChosen(destination))
            vm.dispatch(PdfDownloadEvent.SaveLocationChosen(null))

            assertEquals(PdfDownloadState.InProgress, vm.current())
        }

    @Test
    fun `a new view model clears stale cached pdfs`() =
        runTest(dispatcher) {
            var cleared = 0
            viewModel(FakeCatchRecordPdfRepository(), cacheCleaner = { cleared++ })

            advanceUntilIdle()

            assertEquals(1, cleared)
        }

    @Test
    fun `cancel then download again and save failed then retry both reach ReadyToSave`() =
        runTest(dispatcher) {
            val repository = FakeCatchRecordPdfRepository(Result.success(cachedPdf()))
            val vm = viewModel(repository, saver = { _, _ -> Result.failure(java.io.IOException("x")) })
            vm.dispatch(PdfDownloadEvent.Download(PdfTarget("R1", 1)))
            advanceUntilIdle()
            vm.dispatch(PdfDownloadEvent.SaveLocationChosen(null))
            repository.result = Result.success(cachedPdf2())
            vm.dispatch(PdfDownloadEvent.Download(PdfTarget("R1", 1)))
            advanceUntilIdle()
            assertTrue(vm.current() is PdfDownloadState.ReadyToSave)

            vm.dispatch(PdfDownloadEvent.SaveLocationChosen(destination))
            advanceUntilIdle()
            assertEquals(PdfDownloadState.Error(R.string.pdf_error_save_failed, true), vm.current())
            repository.result = Result.success(cachedPdf2())
            vm.dispatch(PdfDownloadEvent.Download(PdfTarget("R1", 1)))
            advanceUntilIdle()

            assertTrue(vm.current() is PdfDownloadState.ReadyToSave)
        }

    @Test
    fun `no app to open shows a non retryable message`() =
        runTest(dispatcher) {
            val vm = viewModel(FakeCatchRecordPdfRepository())

            vm.dispatch(PdfDownloadEvent.NoAppToOpen)

            assertEquals(PdfDownloadState.Error(R.string.pdf_error_no_app, false), vm.current())
        }

    @Test
    fun `clearing the view model deletes an unsaved cache file`() =
        runTest(dispatcher) {
            val pdf = cachedPdf()
            val vm = viewModel(FakeCatchRecordPdfRepository(Result.success(pdf)))
            vm.dispatch(PdfDownloadEvent.Download(PdfTarget("R1", 1)))
            advanceUntilIdle()

            vm.javaClass
                .getDeclaredMethod("onCleared")
                .apply { isAccessible = true }
                .invoke(vm)
            advanceUntilIdle()

            assertFalse(pdf.file.exists())
        }

    @Test
    fun `clearing the view model while saving still deletes the cache file`() =
        runTest(dispatcher) {
            val pdf = cachedPdf()
            val vm =
                viewModel(
                    FakeCatchRecordPdfRepository(Result.success(pdf)),
                    saver = { _, _ ->
                        CompletableDeferred<Unit>().await()
                        Result.success(Unit)
                    },
                )
            val store = ViewModelStore()
            ViewModelProvider(
                store,
                object : ViewModelProvider.Factory {
                    @Suppress("UNCHECKED_CAST")
                    override fun <T : ViewModel> create(modelClass: Class<T>): T = vm as T
                },
            )[PdfDownloadViewModel::class.java]
            vm.dispatch(PdfDownloadEvent.Download(PdfTarget("R1", 1)))
            advanceUntilIdle()
            vm.dispatch(PdfDownloadEvent.SaveLocationChosen(destination))
            advanceUntilIdle()
            assertEquals(PdfDownloadState.Saving, vm.current())

            store.clear()
            advanceUntilIdle()

            assertFalse(pdf.file.exists())
        }

    @Test
    fun `a download waits for the startup cache clear to finish`() =
        runTest(dispatcher) {
            val order = mutableListOf<String>()
            val pdf = cachedPdf()
            val vm =
                PdfDownloadViewModel(
                    downloadPdf =
                        DownloadCatchRecordPdfUseCase(
                            { _, _ ->
                                order += "download"
                                Result.success(pdf)
                            },
                            FakeNetworkConnectivityChecker(true),
                        ),
                    saver = { _, _ -> Result.success(Unit) },
                    cacheCleaner = { order += "cleared" },
                    availability = { true },
                    defaultDispatcher = dispatcher,
                    ioDispatcher = StandardTestDispatcher(testScheduler),
                )

            vm.dispatch(PdfDownloadEvent.Download(PdfTarget("R1", 1)))
            advanceUntilIdle()

            assertEquals(listOf("cleared", "download"), order)
            assertTrue(vm.current() is PdfDownloadState.ReadyToSave)
        }
}
