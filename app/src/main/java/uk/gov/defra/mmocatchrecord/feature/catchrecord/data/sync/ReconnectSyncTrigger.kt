package uk.gov.defra.mmocatchrecord.feature.catchrecord.data.sync

import dagger.Lazy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber
import uk.gov.defra.mmocatchrecord.core.connectivity.ConnectivityObserver
import uk.gov.defra.mmocatchrecord.core.di.ApplicationScope
import uk.gov.defra.mmocatchrecord.core.di.IoDispatcher
import uk.gov.defra.mmocatchrecord.core.session.CurrentUserProvider
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.local.CatchRecordDraftDao
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.CatchRecordSyncScheduler
import uk.gov.defra.mmocatchrecord.feature.notifications.domain.NotificationHistoryRepository
import uk.gov.defra.mmocatchrecord.feature.notifications.domain.NotificationType
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Re-queues the signed-in user's `PendingSync` drafts when connectivity returns, instead of waiting out
 * WorkManager backoff (ADR 0009), and records one "Connection restored" entry per outage (ADR 0033).
 */
@Singleton
class ReconnectSyncTrigger
    @Inject
    constructor(
        private val connectivityObserver: ConnectivityObserver,
        private val scheduler: CatchRecordSyncScheduler,
        private val currentUserProvider: CurrentUserProvider,
        private val draftDao: Lazy<CatchRecordDraftDao>,
        private val notificationHistory: NotificationHistoryRepository,
        @ApplicationScope private val applicationScope: CoroutineScope,
        @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
    ) {
        private var started = false

        /** Starts observing once per process; repeat calls are no-ops. */
        @OptIn(FlowPreview::class)
        @Synchronized
        fun start() {
            if (started) return
            started = true
            applicationScope.launch {
                var sawOffline = false
                // The debounce collapses sub-second flapping into a single settled state.
                connectivityObserver.isOnline.debounce(SETTLE_MILLIS).collect { online ->
                    val restored = online && sawOffline
                    sawOffline = !online
                    if (restored) onReconnected()
                }
            }
        }

        /** Never throws except on cancellation; a failed lookup is retried by the next reconnect or sweep. */
        private suspend fun onReconnected() {
            try {
                val ownerKey = currentUserProvider.currentOwnerKey() ?: return
                val pendingIds = draftDao.get().findPendingSyncDraftIds(ownerKey)
                if (pendingIds.isEmpty()) return
                Timber.i("Connection restored; retrying %d pending draft(s)", pendingIds.size)
                withContext(ioDispatcher) { pendingIds.forEach { retryOne(it) } }
                recordRestored(ownerKey)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (
                @Suppress("TooGenericExceptionCaught") error: Exception,
            ) {
                Timber.w(error, "Reconnect sync trigger could not read pending drafts")
            }
        }

        private fun retryOne(draftId: String) {
            try {
                scheduler.retryNow(draftId)
            } catch (
                @Suppress("TooGenericExceptionCaught") error: Exception,
            ) {
                Timber.w(error, "Reconnect retry failed for draft %s", draftId)
            }
        }

        private suspend fun recordRestored(ownerKey: String) {
            try {
                notificationHistory.record(ownerKey, NotificationType.ConnectionRestored)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (
                @Suppress("TooGenericExceptionCaught") error: Exception,
            ) {
                Timber.w(error, "Could not record the connection-restored history entry")
            }
        }

        private companion object {
            const val SETTLE_MILLIS = 2_000L
        }
    }
