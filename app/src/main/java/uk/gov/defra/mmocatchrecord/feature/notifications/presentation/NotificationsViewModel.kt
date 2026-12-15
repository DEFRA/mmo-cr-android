package uk.gov.defra.mmocatchrecord.feature.notifications.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import timber.log.Timber
import uk.gov.defra.mmocatchrecord.core.architecture.ViewState
import uk.gov.defra.mmocatchrecord.feature.notifications.domain.NotificationHistoryItem
import uk.gov.defra.mmocatchrecord.feature.notifications.domain.NotificationHistoryRepository
import javax.inject.Inject

/** Immutable state of the Notifications tab; [items] are newest first. */
data class NotificationsViewState(
    val isLoading: Boolean = true,
    val hasError: Boolean = false,
    val items: List<NotificationHistoryItem> = emptyList(),
) : ViewState

/** Exposes the signed-in user's notification history from Room as a [StateFlow] (ADR 0033). */
@HiltViewModel
class NotificationsViewModel
    @Inject
    constructor(
        repository: NotificationHistoryRepository,
    ) : ViewModel() {
        val state: StateFlow<NotificationsViewState> =
            repository
                .observe()
                .toViewState()
                .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), NotificationsViewState())

        private fun Flow<List<NotificationHistoryItem>>.toViewState(): Flow<NotificationsViewState> =
            map { NotificationsViewState(isLoading = false, items = it) }
                .catch { error ->
                    Timber.w(error, "Notification history could not be loaded")
                    emit(NotificationsViewState(isLoading = false, hasError = true))
                }

        private companion object {
            const val STOP_TIMEOUT_MILLIS = 5_000L
        }
    }
