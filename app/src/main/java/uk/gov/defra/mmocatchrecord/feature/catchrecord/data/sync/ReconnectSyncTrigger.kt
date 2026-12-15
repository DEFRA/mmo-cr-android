package uk.gov.defra.mmocatchrecord.feature.catchrecord.data.sync

import dagger.Lazy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber
import uk.gov.defra.mmocatchrecord.core.connectivity.ConnectivityObserver
import uk.gov.defra.mmocatchrecord.core.di.ApplicationScope
import uk.gov.defra.mmocatchrecord.core.di.IoDispatcher
import uk.gov.defra.mmocatchrecord.core.session.CurrentUserProvider
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.local.CatchRecordDraftDao
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.CatchRecordSyncScheduler
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.notification.ConnectionRestoredRecorder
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
        private val restoredRecorder: ConnectionRestoredRecorder,
        private val clock: () -> Long,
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
                // Each change is stamped at the edge; the debounce collapses flapping into one settled state.
                connectivityObserver.isOnline
                    .map { online -> online to clock() }
                    .debounce(SETTLE_MILLIS)
                    .collect { (online, edgeMillis) ->
                        val restored = online && sawOffline
                        sawOffline = !online
                        if (restored) onReconnected(edgeMillis)
                    }
            }
        }

        /** Never throws except on cancellation; a failed lookup is retried by the next reconnect or sweep. */
        private suspend fun onReconnected(edgeMillis: Long) {
            try {
                val ownerKey = currentUserProvider.currentOwnerKey() ?: return
                val pendingIds = draftDao.get().findPendingSyncDraftIds(ownerKey)
                if (pendingIds.isEmpty()) return
                Timber.i("Connection restored; retrying %d pending draft(s)", pendingIds.size)
                // Recorded first and stamped at the edge so it sorts below any submitted entry the retry causes.
                recordRestored(ownerKey, edgeMillis)
                withContext(ioDispatcher) { pendingIds.forEach { retryOne(it) } }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (
                @Suppress("TooGenericExceptionCaught") error: Exception,
            ) {
                Timber.w(error, "Reconnect sync trigger could not read pending drafts")
            }
        }

        private suspend fun retryOne(draftId: String) {
            try {
                scheduler.retryNow(draftId)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (
                @Suppress("TooGenericExceptionCaught") error: Exception,
            ) {
                Timber.w(error, "Reconnect retry failed for draft %s", draftId)
            }
        }

        private suspend fun recordRestored(
            ownerKey: String,
            edgeMillis: Long,
        ) {
            try {
                restoredRecorder.recordConnectionRestored(ownerKey, edgeMillis)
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
