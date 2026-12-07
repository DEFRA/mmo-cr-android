package uk.gov.defra.mmocatchrecord.feature.catchrecord.presentation.wizard.submission.pdf

import android.net.Uri
import androidx.annotation.StringRes
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber
import uk.gov.defra.mmocatchrecord.R
import uk.gov.defra.mmocatchrecord.core.architecture.BaseViewModel
import uk.gov.defra.mmocatchrecord.core.architecture.ViewState
import uk.gov.defra.mmocatchrecord.core.di.IoDispatcher
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.pdf.CatchRecordPdfAvailability
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.pdf.DownloadCatchRecordPdfUseCase
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.pdf.PdfCacheCleaner
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.pdf.PdfDownloadError
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.pdf.PdfFile
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.pdf.PdfSaver
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.pdf.PdfTarget
import java.io.File
import javax.inject.Inject

/** Where the PDF download is up to; every state has an explicit UI (ADR 0029). */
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
        val target: PdfTarget,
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
        @IoDispatcher private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    ) : BaseViewModel<PdfDownloadViewState, PdfDownloadEvent>(
            initialState = PdfDownloadViewState(isAvailable = availability.isAvailable()),
            defaultDispatcher = defaultDispatcher,
        ) {
        // Stale-PII cleanup must finish before the first download writes a file.
        private val staleCacheCleared = CompletableDeferred<Unit>()

        init {
            launchInViewModelScope {
                try {
                    withContext(ioDispatcher) { cacheCleaner.clear() }
                } finally {
                    staleCacheCleared.complete(Unit)
                }
            }
        }

        override fun dispatch(event: PdfDownloadEvent) {
            when (event) {
                is PdfDownloadEvent.Download -> download(event.target)
                is PdfDownloadEvent.SaveLocationChosen -> saveLocationChosen(event.uri)
                PdfDownloadEvent.NoAppToOpen -> setState(PdfDownloadState.Error(R.string.pdf_error_no_app, false))
            }
        }

        private fun setState(state: PdfDownloadState) = updateState { it.copy(state = state) }

        private fun download(target: PdfTarget) {
            val current = currentState.state
            val busy =
                current is PdfDownloadState.InProgress ||
                    current is PdfDownloadState.ReadyToSave ||
                    current is PdfDownloadState.Saving
            if (!currentState.isAvailable || busy) return
            setState(PdfDownloadState.InProgress)
            launchInViewModelScope {
                staleCacheCleared.await()
                downloadPdf(target.serverRecordId, target.submissionNumber).fold(
                    onSuccess = { setState(PdfDownloadState.ReadyToSave(it)) },
                    onFailure = { setState(errorStateFor(it)) },
                )
            }
        }

        private fun saveLocationChosen(uri: Uri?) {
            val ready = currentState.state as? PdfDownloadState.ReadyToSave ?: return
            if (uri == null) {
                setState(PdfDownloadState.Idle)
                launchInViewModelScope { deleteQuietly(ready.pdf.file) }
                return
            }
            setState(PdfDownloadState.Saving)
            launchInViewModelScope {
                // The cache copy is removed even if the save is cancelled (view model cleared).
                val result =
                    try {
                        saver.save(ready.pdf, uri)
                    } finally {
                        deleteQuietly(ready.pdf.file)
                    }
                setState(
                    result.fold(
                        onSuccess = { PdfDownloadState.Saved(uri) },
                        onFailure = { PdfDownloadState.Error(R.string.pdf_error_save_failed, isRetryable = true) },
                    ),
                )
            }
        }

        override fun onCleared() {
            val ready = currentState.state as? PdfDownloadState.ReadyToSave
            if (ready != null) CoroutineScope(ioDispatcher).launch { deleteQuietly(ready.pdf.file) }
        }

        private suspend fun deleteQuietly(file: File) {
            withContext(NonCancellable + ioDispatcher) {
                if (file.exists() && !file.delete()) Timber.w("PDF cache file not deleted")
            }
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
