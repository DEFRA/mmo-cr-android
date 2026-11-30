package uk.gov.defra.mmocatchrecord.feature.home.presentation

import uk.gov.defra.mmocatchrecord.core.architecture.UiStatus
import uk.gov.defra.mmocatchrecord.core.architecture.ViewState
import uk.gov.defra.mmocatchrecord.feature.home.domain.HomeSummary

/** Immutable UI state for [HomeViewModel]; [refresh] is the manual server pull state (ADR 0028). */
data class HomeViewState(
    val status: UiStatus<HomeSummary> = UiStatus.Idle,
    val syncConfirmationMessage: String? = null,
    val refresh: RefreshState = RefreshState.Idle,
    val isRecordPullEnabled: Boolean = true,
) : ViewState

/** State of the user-requested server refresh; every non-idle value is announced in text (WCAG 4.1.3). */
enum class RefreshState { Idle, Refreshing, Updated, Offline, Failed, SignInRequired }

/** UI-originated intents for [HomeViewModel] (FR9, CRAR-152 Phase E). */
sealed interface HomeEvent {
    data object SyncConfirmationMessageShown : HomeEvent

    data object RefreshRequested : HomeEvent
}
