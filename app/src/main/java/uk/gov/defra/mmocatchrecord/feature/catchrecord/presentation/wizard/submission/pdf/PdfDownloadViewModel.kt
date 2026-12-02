package uk.gov.defra.mmocatchrecord.feature.catchrecord.presentation.wizard.submission.pdf

import android.net.Uri
import androidx.annotation.StringRes
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import uk.gov.defra.mmocatchrecord.R
import uk.gov.defra.mmocatchrecord.core.architecture.BaseViewModel
import uk.gov.defra.mmocatchrecord.core.architecture.ViewState
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.pdf.CatchRecordPdfAvailability
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.pdf.DownloadCatchRecordPdfUseCase
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.pdf.PdfCacheCleaner
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.pdf.PdfDownloadError
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.pdf.PdfFile
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.pdf.PdfSaver
import javax.inject.Inject

/** Where the PDF download is up to; every state has an explicit UI (ADR 0028). */
sealed interface PdfDownloadState {
    data object Idle : PdfDownloadState

    data object InProgress : PdfDownloadState

    /** Copying the PDF to the chosen location. */
    data object Saving : PdfDownloadState

    /** Downloaded to app-private cache; waiting for the user to pick where to save it. */
    data class ReadyToSave(
        val pdf: PdfFile,
    ) : PdfDownloadState

    data class Saved(
        val uri: Uri,
    ) : PdfDownloadState

    data class Error(
        @StringRes val messageRes: Int,
        val isRetryable: Boolean,
    ) : PdfDownloadState
}

/** [state] plus whether the feature is configured; when [isAvailable] is false the UI shows nothing. */
data class PdfDownloadViewState(
    val isAvailable: Boolean,
    val state: PdfDownloadState = PdfDownloadState.Idle,
) : ViewState

sealed interface PdfDownloadEvent {
    data class Download(
        val reference: String,
    ) : PdfDownloadEvent

    /** The Save-as picker returned; a null [uri] means the user cancelled. */
    data class SaveLocationChosen(
        val uri: Uri?,
    ) : PdfDownloadEvent

    /** "Open PDF" had no app to handle it. */
    data object NoAppToOpen : PdfDownloadEvent
}

/** Drives download -> Save-as -> open for one submitted record; scoped to the success screen's back stack entry. */
@HiltViewModel
class PdfDownloadViewModel
    @Inject
    constructor(
        private val downloadPdf: DownloadCatchRecordPdfUseCase,
        private val saver: PdfSaver,
        cacheCleaner: PdfCacheCleaner,
        availability: CatchRecordPdfAvailability,
        defaultDispatcher: CoroutineDispatcher = Dispatchers.Default,
    ) : BaseViewModel<PdfDownloadViewState, PdfDownloadEvent>(
            initialState = PdfDownloadViewState(isAvailable = availability.isAvailable()),
            defaultDispatcher = defaultDispatcher,
        ) {
        init {
            launchInViewModelScope { cacheCleaner.clear() }
        }

        override fun dispatch(event: PdfDownloadEvent) {
            when (event) {
                is PdfDownloadEvent.Download -> download(event.reference)
                is PdfDownloadEvent.SaveLocationChosen -> saveLocationChosen(event.uri)
                PdfDownloadEvent.NoAppToOpen -> setState(PdfDownloadState.Error(R.string.pdf_error_no_app, false))
            }
        }

        private fun setState(state: PdfDownloadState) = updateState { it.copy(state = state) }

        private fun download(reference: String) {
            val current = currentState.state
            val busy =
                current is PdfDownloadState.InProgress ||
                    current is PdfDownloadState.ReadyToSave ||
                    current is PdfDownloadState.Saving
            if (!currentState.isAvailable || busy) return
            setState(PdfDownloadState.InProgress)
            launchInViewModelScope {
                downloadPdf(reference).fold(
                    onSuccess = { setState(PdfDownloadState.ReadyToSave(it)) },
                    onFailure = { setState(errorStateFor(it)) },
                )
            }
        }

        private fun saveLocationChosen(uri: Uri?) {
            val ready = currentState.state as? PdfDownloadState.ReadyToSave ?: return
            if (uri == null) {
                ready.pdf.file.delete()
                setState(PdfDownloadState.Idle)
                return
            }
            setState(PdfDownloadState.Saving)
            launchInViewModelScope {
                val result = saver.save(ready.pdf, uri)
                ready.pdf.file.delete()
                setState(
                    result.fold(
                        onSuccess = { PdfDownloadState.Saved(uri) },
                        onFailure = { PdfDownloadState.Error(R.string.pdf_error_save_failed, isRetryable = true) },
                    ),
                )
            }
        }

        override fun onCleared() {
            (currentState.state as? PdfDownloadState.ReadyToSave)?.pdf?.file?.delete()
            super.onCleared()
        }

        private fun errorStateFor(error: Throwable): PdfDownloadState.Error {
            val known = error as? PdfDownloadError
            val message =
                when (known) {
                    PdfDownloadError.Offline -> R.string.pdf_error_offline
                    PdfDownloadError.Unauthorised -> R.string.pdf_error_session_expired
                    PdfDownloadError.Forbidden -> R.string.pdf_error_forbidden
                    PdfDownloadError.NotFound -> R.string.pdf_error_not_found
                    PdfDownloadError.Invalid -> R.string.pdf_error_invalid
                    PdfDownloadError.NotConfigured -> R.string.pdf_error_not_configured
                    is PdfDownloadError.Transient, null -> R.string.pdf_error_transient
                }
            return PdfDownloadState.Error(message, isRetryable = known?.isRetryable ?: true)
        }
    }
