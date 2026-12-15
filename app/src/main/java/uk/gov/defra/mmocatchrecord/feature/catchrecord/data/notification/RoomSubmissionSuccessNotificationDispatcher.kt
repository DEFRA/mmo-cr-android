package uk.gov.defra.mmocatchrecord.feature.catchrecord.data.notification

import dagger.Lazy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import timber.log.Timber
import uk.gov.defra.mmocatchrecord.core.session.CurrentUserProvider
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.local.CatchRecordDraftDao
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.notification.ConnectionRestoredRecorder
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.notification.OwedSubmissionNotificationClearer
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.notification.SubmissionCount
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.notification.SubmissionNotifier
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.notification.SubmissionSuccessNotificationDispatcher
import uk.gov.defra.mmocatchrecord.feature.notifications.domain.NotificationHistoryRepository
import uk.gov.defra.mmocatchrecord.feature.notifications.domain.NotificationType
import javax.inject.Inject
import javax.inject.Singleton

/** Reads owed flags, posts one notification, records history, then clears them (save, notify, clear — ADR 0030). */
@Singleton
class RoomSubmissionSuccessNotificationDispatcher
    @Inject
    constructor(
        private val draftDao: Lazy<CatchRecordDraftDao>,
        private val currentUserProvider: CurrentUserProvider,
        private val notifier: SubmissionNotifier,
        private val history: NotificationHistoryRepository,
    ) : SubmissionSuccessNotificationDispatcher,
        OwedSubmissionNotificationClearer,
        ConnectionRestoredRecorder {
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
            mutex.withLock {
                try {
                    draftDao.get().clearAwaitingSuccessNotificationForOwner(ownerKey)
                } finally {
                    history.clearFor(ownerKey)
                }
            }
        }

        override suspend fun recordConnectionRestored(
            ownerKey: String,
            atEpochMillis: Long,
        ) {
            mutex.withLock {
                if (currentUserProvider.currentOwnerKey() != ownerKey) return
                recordHistory(ownerKey, NotificationType.ConnectionRestored, atEpochMillis)
            }
        }

        private suspend fun dispatchLocked() {
            val ownerKey = currentUserProvider.currentOwnerKey() ?: return
            val dao = draftDao.get()
            val ids = dao.findAwaitingSuccessNotificationIds(ownerKey)
            if (ids.isEmpty()) return
            val multiple = ids.size > 1 || notifier.isSuccessNotificationShowing()
            val count = if (multiple) SubmissionCount.Multiple else SubmissionCount.Single
            if (notifier.canNotify()) notifier.showSubmitted(count)
            // Recorded even when system notifications are off or muted (ADR 0033).
            val type = if (multiple) NotificationType.SubmittedMultiple else NotificationType.SubmittedSingle
            recordHistory(ownerKey, type, null)
            dao.clearAwaitingSuccessNotification(ids)
        }

        // A failing history write must not leave the flag owed, or every dispatch would re-post the notification.
        private suspend fun recordHistory(
            ownerKey: String,
            type: NotificationType,
            atEpochMillis: Long?,
        ) {
            try {
                history.record(ownerKey, type, atEpochMillis)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (
                @Suppress("TooGenericExceptionCaught") error: Exception,
            ) {
                Timber.w(error, "Notification history entry could not be recorded")
            }
        }
    }
