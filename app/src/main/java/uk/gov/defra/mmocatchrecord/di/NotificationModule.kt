package uk.gov.defra.mmocatchrecord.di

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.notification.AndroidSubmissionNotifier
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.notification.RoomSubmissionSuccessNotificationDispatcher
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.notification.ConnectionRestoredRecorder
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.notification.OwedSubmissionNotificationClearer
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.notification.SubmissionNotificationCanceller
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.notification.SubmissionNotifier
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.notification.SubmissionSuccessNotificationDispatcher
import uk.gov.defra.mmocatchrecord.feature.notifications.data.RoomNotificationHistoryRepository
import uk.gov.defra.mmocatchrecord.feature.notifications.domain.NotificationHistoryRepository

/** Binds the submission-success notification collaborators (ADR 0030). */
@Module
@InstallIn(SingletonComponent::class)
interface NotificationModule {
    @Binds
    fun bindNotifier(impl: AndroidSubmissionNotifier): SubmissionNotifier

    @Binds
    fun bindCanceller(impl: AndroidSubmissionNotifier): SubmissionNotificationCanceller

    @Binds
    fun bindDispatcher(impl: RoomSubmissionSuccessNotificationDispatcher): SubmissionSuccessNotificationDispatcher

    @Binds
    fun bindHistory(impl: RoomNotificationHistoryRepository): NotificationHistoryRepository

    @Binds
    fun bindConnectionRestoredRecorder(impl: RoomSubmissionSuccessNotificationDispatcher): ConnectionRestoredRecorder

    @Binds
    fun bindOwedClearer(impl: RoomSubmissionSuccessNotificationDispatcher): OwedSubmissionNotificationClearer
}
