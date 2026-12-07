package uk.gov.defra.mmocatchrecord.feature.catchrecord.data.notification

import dagger.Lazy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import timber.log.Timber
import uk.gov.defra.mmocatchrecord.core.session.CurrentUserProvider
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.local.CatchRecordDraftDao
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.notification.OwedSubmissionNotificationClearer
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.notification.SubmissionCount
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.notification.SubmissionNotifier
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.notification.SubmissionSuccessNotificationDispatcher
import javax.inject.Inject
import javax.inject.Singleton

/** Reads the owed flags, posts one notification, then clears them (save, notify, clear — ADR 0030). */
@Singleton
class RoomSubmissionSuccessNotificationDispatcher
    @Inject
    constructor(
        private val draftDao: Lazy<CatchRecordDraftDao>,
        private val currentUserProvider: CurrentUserProvider,
        private val notifier: SubmissionNotifier,
    ) : SubmissionSuccessNotificationDispatcher,
        OwedSubmissionNotificationClearer {
        private val mutex = Mutex()

        override suspend fun dispatchPending() {
            try {
                mutex.withLock { dispatchLocked() }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (
                @Suppress("TooGenericExceptionCaught") error: Exception,
            ) {
                Timber.w(error, "Submission success notification could not be dispatched")
            }
        }

        override suspend fun clearOwedFor(ownerKey: String) {
            mutex.withLock { draftDao.get().clearAwaitingSuccessNotificationForOwner(ownerKey) }
        }

        private suspend fun dispatchLocked() {
            val ownerKey = currentUserProvider.currentOwnerKey() ?: return
            val dao = draftDao.get()
            val ids = dao.findAwaitingSuccessNotificationIds(ownerKey)
            if (ids.isEmpty()) return
            if (notifier.canNotify()) {
                val multiple = ids.size > 1 || notifier.isSuccessNotificationShowing()
                notifier.showSubmitted(if (multiple) SubmissionCount.Multiple else SubmissionCount.Single)
            }
            dao.clearAwaitingSuccessNotification(ids)
        }
    }
