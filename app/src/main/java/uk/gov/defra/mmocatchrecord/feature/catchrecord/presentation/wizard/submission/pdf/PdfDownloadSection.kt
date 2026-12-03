package uk.gov.defra.mmocatchrecord.feature.catchrecord.presentation.wizard.submission.pdf

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import uk.gov.defra.mmocatchrecord.R
import uk.gov.defra.mmocatchrecord.common.design.GdsWarningText
import uk.gov.defra.mmocatchrecord.common.design.SecondaryActionButton
import uk.gov.defra.mmocatchrecord.common.design.Spacing
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.pdf.PdfTarget

object PdfDownloadTestTags {
    const val DOWNLOAD_ACTION = "pdf_download_action"
    const val OPEN_ACTION = "pdf_open_action"
    const val STATUS = "pdf_download_status"
    const val ERROR = "pdf_download_error"
}

private const val PDF_MIME_TYPE = "application/pdf"

/**
 * Download PDF control for the submission success screen (ADR 0029). Hidden when the feature is off
 * or there is no [target] (server record id + PDF submission number); launches the Save-as picker once a file is ready.
 */
@Composable
fun PdfDownloadSection(
    viewModel: PdfDownloadViewModel,
    target: PdfTarget?,
    modifier: Modifier = Modifier,
) {
    val viewState by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val picker =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(PDF_MIME_TYPE)) { uri ->
            viewModel.dispatch(PdfDownloadEvent.SaveLocationChosen(uri))
        }
    // Survives rotation so the picker is not relaunched; reset in an effect once ReadyToSave is left.
    var pickerLaunched by rememberSaveable { mutableStateOf(false) }
    val state = viewState.state
    val readyPdf = (state as? PdfDownloadState.ReadyToSave)?.pdf
    LaunchedEffect(readyPdf) {
        if (readyPdf == null) {
            pickerLaunched = false
        } else if (!pickerLaunched) {
            pickerLaunched = true
            picker.launch(readyPdf.fileName)
        }
    }
    if (viewState.isAvailable && target != null) {
        PdfDownloadContent(
            state = state,
            onDownload = { viewModel.dispatch(PdfDownloadEvent.Download(target)) },
            onOpen = { uri -> openPdf(context, uri) { viewModel.dispatch(PdfDownloadEvent.NoAppToOpen) } },
            modifier = modifier,
        )
    }
}

private fun openPdf(
    context: Context,
    uri: Uri,
    onNoApp: () -> Unit,
) {
    val intent =
        Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, PDF_MIME_TYPE)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    try {
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        onNoApp()
    }
}

/** Stateless Download PDF button plus a polite live region announcing progress, success and errors (WCAG 4.1.3). */
@Composable
fun PdfDownloadContent(
    state: PdfDownloadState,
    onDownload: () -> Unit,
    onOpen: (Uri) -> Unit,
    modifier: Modifier = Modifier,
) {
    val busy =
        state is PdfDownloadState.InProgress ||
            state is PdfDownloadState.Saving ||
            state is PdfDownloadState.ReadyToSave
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        SecondaryActionButton(
            text = stringResource(R.string.pdf_download_action),
            onClick = onDownload,
            enabled = !busy,
            modifier = Modifier.testTag(PdfDownloadTestTags.DOWNLOAD_ACTION),
        )
        Column(
            modifier = Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
            verticalArrangement = Arrangement.spacedBy(Spacing.s),
        ) {
            when (state) {
                PdfDownloadState.Idle, is PdfDownloadState.ReadyToSave -> Unit
                PdfDownloadState.InProgress -> StatusText(R.string.pdf_download_in_progress)
                PdfDownloadState.Saving -> StatusText(R.string.pdf_download_saving)
                is PdfDownloadState.Saved -> StatusText(R.string.pdf_download_saved)
                is PdfDownloadState.Error ->
                    GdsWarningText(
                        text = stringResource(state.messageRes),
                        testTag = PdfDownloadTestTags.ERROR,
                    )
            }
        }
        if (state is PdfDownloadState.Saved) {
            SecondaryActionButton(
                text = stringResource(R.string.pdf_open_action),
                onClick = { onOpen(state.uri) },
                modifier = Modifier.testTag(PdfDownloadTestTags.OPEN_ACTION),
            )
        }
    }
}

@Composable
private fun StatusText(messageRes: Int) {
    Text(
        text = stringResource(messageRes),
        style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Bold),
        modifier = Modifier.testTag(PdfDownloadTestTags.STATUS),
    )
}
