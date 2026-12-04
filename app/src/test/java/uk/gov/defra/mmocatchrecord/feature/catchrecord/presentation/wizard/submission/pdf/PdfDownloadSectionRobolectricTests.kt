package uk.gov.defra.mmocatchrecord.feature.catchrecord.presentation.wizard.submission.pdf

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.core.app.ActivityOptionsCompat
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import uk.gov.defra.mmocatchrecord.R
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.CatchRecordDraft
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.pdf.DownloadCatchRecordPdfUseCase
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.pdf.FakeCatchRecordPdfRepository
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.pdf.PdfDownloadError
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.pdf.PdfFile
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.pdf.PdfSaver
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.pdf.PdfTarget
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.pdf.pdfTarget
import uk.gov.defra.mmocatchrecord.feature.catchrecord.presentation.wizard.flow.FakeNetworkConnectivityChecker
import uk.gov.defra.mmocatchrecord.feature.catchrecord.presentation.wizard.flow.WizardTestTheme
import uk.gov.defra.mmocatchrecord.feature.catchrecord.presentation.wizard.submission.SubmissionSuccessScreenContent
import uk.gov.defra.mmocatchrecord.feature.catchrecord.presentation.wizard.submission.SubmissionSuccessScreenTestTags
import java.io.File

/** Compose coverage for the Download PDF control on the submission success screen (ADR 0029). */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w400dp-h1600dp")
class PdfDownloadSectionRobolectricTests {
    @get:Rule
    val composeTestRule = createAndroidComposeRule<ComponentActivity>()

    private val savedUri = Uri.parse("content://documents/document/1")

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun string(id: Int) = composeTestRule.activity.getString(id)

    private fun viewModel(
        repository: FakeCatchRecordPdfRepository = FakeCatchRecordPdfRepository(),
        connected: Boolean = true,
        available: Boolean = true,
        saver: PdfSaver = PdfSaver { _, _ -> Result.success(Unit) },
    ) = PdfDownloadViewModel(
        downloadPdf = DownloadCatchRecordPdfUseCase(repository, FakeNetworkConnectivityChecker(connected)),
        saver = saver,
        cacheCleaner = {},
        availability = { available },
        defaultDispatcher = UnconfinedTestDispatcher(),
    )

    private fun showSuccessScreen(
        viewModel: PdfDownloadViewModel,
        serverId: String? = "3f2b8c1e-9d4a",
        submissionNumber: Int? = 2,
    ) {
        val draft =
            CatchRecordDraft(
                id = "d1",
                vesselId = "v1",
                modifiedAtEpochMillis = 0L,
                catchRecordReference = "B14974-27072026-150815",
                serverCatchRecordId = serverId,
                pdfSubmissionNumber = submissionNumber,
            )
        composeTestRule.setContent {
            WizardTestTheme {
                SubmissionSuccessScreenContent(
                    draft = draft,
                    onViewRecords = {},
                    pdfDownload = { PdfDownloadSection(viewModel = viewModel, target = draft.pdfTarget()) },
                )
            }
        }
    }

    private fun showContent(
        state: PdfDownloadState,
        onDownload: () -> Unit = {},
        onOpen: (Uri) -> Unit = {},
    ) {
        composeTestRule.setContent {
            WizardTestTheme { PdfDownloadContent(state = state, onDownload = onDownload, onOpen = onOpen) }
        }
    }

    private class RecordingRegistry : ActivityResultRegistry() {
        var launches = 0
        private var requestCode = 0

        override fun <I, O> onLaunch(
            requestCode: Int,
            contract: ActivityResultContract<I, O>,
            input: I,
            options: ActivityOptionsCompat?,
        ) {
            launches++
            this.requestCode = requestCode
        }

        fun <O> deliver(result: O) = dispatchResult(requestCode, result)
    }

    private fun showWithRegistry(
        viewModel: PdfDownloadViewModel,
        registry: RecordingRegistry,
    ) {
        val owner =
            object : ActivityResultRegistryOwner {
                override val activityResultRegistry: ActivityResultRegistry = registry
            }
        composeTestRule.setContent {
            WizardTestTheme {
                CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                    PdfDownloadSection(viewModel = viewModel, target = PdfTarget("R1", 1))
                }
            }
        }
    }

    private val cached = PdfFile(File("catch-record-1.pdf"), "catch-record-1.pdf")

    @Test
    fun `cancelling the picker then downloading again relaunches the picker`() {
        val registry = RecordingRegistry()
        showWithRegistry(viewModel(FakeCatchRecordPdfRepository(Result.success(cached))), registry)

        composeTestRule.onNodeWithTag(PdfDownloadTestTags.DOWNLOAD_ACTION).performClick()
        composeTestRule.waitForIdle()
        assertEquals(1, registry.launches)
        composeTestRule.runOnIdle { registry.deliver<Uri?>(null) }
        composeTestRule.onNodeWithTag(PdfDownloadTestTags.DOWNLOAD_ACTION).assertIsEnabled().performClick()
        composeTestRule.waitForIdle()

        assertEquals(2, registry.launches)
    }

    @Test
    fun `a failed save then retry relaunches the picker`() {
        val registry = RecordingRegistry()
        val vm =
            viewModel(
                FakeCatchRecordPdfRepository(Result.success(cached)),
                saver = { _, _ -> Result.failure(java.io.IOException("disk")) },
            )
        showWithRegistry(vm, registry)

        composeTestRule.onNodeWithTag(PdfDownloadTestTags.DOWNLOAD_ACTION).performClick()
        composeTestRule.waitForIdle()
        composeTestRule.runOnIdle { registry.deliver<Uri?>(savedUri) }
        composeTestRule.onNodeWithText(string(R.string.pdf_error_save_failed)).assertIsDisplayed()
        composeTestRule.onNodeWithTag(PdfDownloadTestTags.DOWNLOAD_ACTION).assertIsEnabled().performClick()
        composeTestRule.waitForIdle()

        assertEquals(2, registry.launches)
    }

    @Test
    fun `saving disables the button and announces progress`() {
        showContent(PdfDownloadState.Saving)

        composeTestRule.onNodeWithTag(PdfDownloadTestTags.DOWNLOAD_ACTION).assertIsNotEnabled()
        composeTestRule
            .onNodeWithTag(PdfDownloadTestTags.STATUS, useUnmergedTree = true)
            .assertTextEquals(string(R.string.pdf_download_saving))
    }

    @Test
    fun `success screen shows the download button next to view your catch records`() {
        showSuccessScreen(viewModel())

        composeTestRule.onNodeWithTag(PdfDownloadTestTags.DOWNLOAD_ACTION).assertIsDisplayed().assertHasClickAction()
        composeTestRule
            .onNodeWithTag(PdfDownloadTestTags.DOWNLOAD_ACTION)
            .assertTextEquals(string(R.string.pdf_download_action))
        composeTestRule.onNodeWithTag(SubmissionSuccessScreenTestTags.VIEW_RECORDS_ACTION).assertIsDisplayed()
    }

    @Test
    fun `button is hidden when the feature is switched off`() {
        showSuccessScreen(viewModel(available = false))
        composeTestRule.onNodeWithTag(PdfDownloadTestTags.DOWNLOAD_ACTION).assertDoesNotExist()
    }

    @Test
    fun `download uses the server record id and the pdf submission number`() {
        val repository = FakeCatchRecordPdfRepository()
        showSuccessScreen(viewModel(repository))
        composeTestRule.onNodeWithTag(PdfDownloadTestTags.DOWNLOAD_ACTION).performClick()
        assertEquals("3f2b8c1e-9d4a", repository.lastServerRecordId)
        assertEquals(2, repository.lastSubmissionNumber)
    }

    @Test
    fun `button is hidden without a server record id even when a reference exists`() {
        showSuccessScreen(viewModel(), serverId = null)
        composeTestRule.onNodeWithTag(PdfDownloadTestTags.DOWNLOAD_ACTION).assertDoesNotExist()
    }

    @Test
    fun `button is hidden without a pdf submission number`() {
        showSuccessScreen(viewModel(), submissionNumber = null)
        composeTestRule.onNodeWithTag(PdfDownloadTestTags.DOWNLOAD_ACTION).assertDoesNotExist()
    }

    @Test
    fun `tapping offline shows the offline message and makes no request`() {
        val repository = FakeCatchRecordPdfRepository()
        showSuccessScreen(viewModel(repository, connected = false))

        composeTestRule.onNodeWithTag(PdfDownloadTestTags.DOWNLOAD_ACTION).performClick()

        composeTestRule.onNodeWithTag(PdfDownloadTestTags.ERROR, useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithText(string(R.string.pdf_error_offline)).assertIsDisplayed()
        assertEquals(0, repository.callCount)
    }

    @Test
    fun `a forbidden response shows the permission message`() {
        val repository = FakeCatchRecordPdfRepository(Result.failure(PdfDownloadError.Forbidden))
        showSuccessScreen(viewModel(repository))

        composeTestRule.onNodeWithTag(PdfDownloadTestTags.DOWNLOAD_ACTION).performClick()

        composeTestRule.onNodeWithText(string(R.string.pdf_error_forbidden)).assertIsDisplayed()
        composeTestRule.onNodeWithTag(PdfDownloadTestTags.DOWNLOAD_ACTION).assertIsEnabled()
    }

    @Test
    fun `in progress disables the button and announces progress`() {
        showContent(PdfDownloadState.InProgress)

        composeTestRule.onNodeWithTag(PdfDownloadTestTags.DOWNLOAD_ACTION).assertIsNotEnabled()
        composeTestRule
            .onNodeWithTag(
                PdfDownloadTestTags.STATUS,
                useUnmergedTree = true,
            ).assertTextEquals(string(R.string.pdf_download_in_progress))
    }

    @Test
    fun `ready to save shows no message and keeps the button disabled`() {
        showContent(PdfDownloadState.ReadyToSave(PdfFile(File("a.pdf"), "a.pdf")))

        composeTestRule.onNodeWithTag(PdfDownloadTestTags.DOWNLOAD_ACTION).assertIsNotEnabled()
        composeTestRule.onNodeWithTag(PdfDownloadTestTags.STATUS, useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun `saved shows pdf saved and an open action that reports the uri`() {
        var opened: Uri? = null
        showContent(PdfDownloadState.Saved(savedUri), onOpen = { opened = it })

        composeTestRule
            .onNodeWithTag(
                PdfDownloadTestTags.STATUS,
                useUnmergedTree = true,
            ).assertTextEquals(string(R.string.pdf_download_saved))
        composeTestRule
            .onNodeWithTag(
                PdfDownloadTestTags.OPEN_ACTION,
            ).assertTextEquals(string(R.string.pdf_open_action))
        composeTestRule.onNodeWithTag(PdfDownloadTestTags.OPEN_ACTION).performClick()

        assertEquals(savedUri, opened)
    }

    @Test
    fun `open pdf starts ACTION_VIEW with a read grant`() {
        val repository = FakeCatchRecordPdfRepository()
        val vm = viewModel(repository)
        val file = File.createTempFile("catch-record-", ".pdf").apply { writeText("%PDF-1") }
        repository.result = Result.success(PdfFile(file, file.name))
        showSuccessScreen(vm)
        composeTestRule.onNodeWithTag(PdfDownloadTestTags.DOWNLOAD_ACTION).performClick()
        composeTestRule.runOnIdle { vm.dispatch(PdfDownloadEvent.SaveLocationChosen(savedUri)) }

        composeTestRule.onNodeWithTag(PdfDownloadTestTags.OPEN_ACTION).performClick()

        val started = shadowOf(composeTestRule.activity).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, started.action)
        assertEquals("application/pdf", started.type)
        assertEquals(savedUri, started.data)
        assertTrue(started.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
    }

    @Test
    fun `open pdf with no handler shows the no app message`() {
        val repository = FakeCatchRecordPdfRepository()
        val vm = viewModel(repository)
        val file = File.createTempFile("catch-record-", ".pdf").apply { writeText("%PDF-1") }
        repository.result = Result.success(PdfFile(file, file.name))
        showSuccessScreen(vm)
        composeTestRule.onNodeWithTag(PdfDownloadTestTags.DOWNLOAD_ACTION).performClick()
        composeTestRule.runOnIdle { vm.dispatch(PdfDownloadEvent.SaveLocationChosen(savedUri)) }

        shadowOf(ApplicationProvider.getApplicationContext<Application>()).checkActivities(true)
        composeTestRule.onNodeWithTag(PdfDownloadTestTags.OPEN_ACTION).performClick()

        composeTestRule.onNodeWithText(string(R.string.pdf_error_no_app)).assertIsDisplayed()
    }

    @Test
    fun `status and error messages sit in a polite live region`() {
        showContent(PdfDownloadState.Error(R.string.pdf_error_transient, isRetryable = true))

        val politeLiveRegion =
            SemanticsMatcher("is a polite live region") { node ->
                SemanticsProperties.LiveRegion in node.config &&
                    node.config[SemanticsProperties.LiveRegion] == LiveRegionMode.Polite
            }
        composeTestRule.onNodeWithTag(PdfDownloadTestTags.ERROR, useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNode(politeLiveRegion).assertExists()
    }

    @Test
    fun `touch target is at least 48dp tall at double font scale`() {
        composeTestRule.setContent {
            val density = androidx.compose.ui.platform.LocalDensity.current
            androidx.compose.runtime.CompositionLocalProvider(
                androidx.compose.ui.platform.LocalDensity provides Density(density.density, fontScale = 2f),
            ) {
                WizardTestTheme {
                    PdfDownloadContent(state = PdfDownloadState.Idle, onDownload = {}, onOpen = {})
                }
            }
        }

        val bounds = composeTestRule.onNodeWithTag(PdfDownloadTestTags.DOWNLOAD_ACTION).getUnclippedBoundsInRoot()
        assertTrue(bounds.height >= 48.dp)
        assertTrue(bounds.width >= 48.dp)
    }
}
