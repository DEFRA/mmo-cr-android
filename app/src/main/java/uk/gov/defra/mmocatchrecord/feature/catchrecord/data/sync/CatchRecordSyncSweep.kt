package uk.gov.defra.mmocatchrecord.feature.catchrecord.data.sync

import dagger.Lazy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import timber.log.Timber
import uk.gov.defra.mmocatchrecord.core.di.ApplicationScope
import uk.gov.defra.mmocatchrecord.core.session.CurrentUserProvider
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.local.CatchRecordDraftDao
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.local.LegacyDraftClaimer
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.CatchRecordSyncScheduler
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.notification.SubmissionSuccessNotificationDispatcher
import javax.inject.Inject
import javax.inject.Singleton

/**
 * App-start domain-state reconciliation (FR7, CRAR-152 Phase C) — re-enqueues drafts stranded at
 * `PendingSync` with no in-flight work; see ADR 0014. Repeat calls are safe: `KEEP` no-ops re-enqueues.
 */
@Singleton
class CatchRecordSyncSweep
    @Inject
    constructor(
        private val draftDao: Lazy<CatchRecordDraftDao>,
        private val scheduler: CatchRecordSyncScheduler,
        private val currentUserProvider: CurrentUserProvider,
        private val legacyDraftClaimer: LegacyDraftClaimer,
        private val notificationDispatcher: SubmissionSuccessNotificationDispatcher,
        @ApplicationScope private val applicationScope: CoroutineScope,
    ) {
        /** [draftDao] is resolved lazily, off the calling thread, so a DB failure never crashes [sweep]'s caller. */
        fun sweep() {
            applicationScope.launch { reconcile() }
        }

        /** Re-enqueues the signed-in user's stranded drafts; never throws except on cancellation. */
        suspend fun reconcile() {
            try {
                pendingIdsForCurrentUser().forEach { scheduleOne(it) }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (
                @Suppress("TooGenericExceptionCaught") error: Exception,
            ) {
                Timber.w(error, "Reconciliation sweep could not read pending drafts")
            }
            notificationDispatcher.dispatchPending()
        }

        /** Only the signed-in user's drafts are swept; legacy ownerless ones are claimed once first (ADR 0028). */
        private suspend fun pendingIdsForCurrentUser(): List<String> {
            val ownerKey = currentUserProvider.currentOwnerKey() ?: return emptyList()
            legacyDraftClaimer.claimIfNeeded(ownerKey)
            return draftDao.get().findPendingSyncDraftIds(ownerKey)
        }

        private fun scheduleOne(draftId: String) {
            Timber.i("Reconciliation sweep re-enqueuing stranded PendingSync draft %s", draftId)
            scheduler.scheduleSync(draftId)
        }
    }
