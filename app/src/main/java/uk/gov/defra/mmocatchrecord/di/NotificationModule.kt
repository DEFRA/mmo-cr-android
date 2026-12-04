package uk.gov.defra.mmocatchrecord.di

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.notification.AndroidSubmissionNotifier
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.notification.RoomSubmissionSuccessNotificationDispatcher
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.notification.OwedSubmissionNotificationClearer
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.notification.SubmissionNotificationCanceller
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.notification.SubmissionNotifier
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.notification.SubmissionSuccessNotificationDispatcher

/** Binds the submission-success notification collaborators (ADR 0030). */
@Module
@InstallIn(SingletonComponent::class)
abstract class NotificationModule {
    @Binds
    abstract fun bindNotifier(impl: AndroidSubmissionNotifier): SubmissionNotifier

    @Binds
    abstract fun bindCanceller(impl: AndroidSubmissionNotifier): SubmissionNotificationCanceller

    @Binds
    abstract fun bindDispatcher(
        impl: RoomSubmissionSuccessNotificationDispatcher,
    ): SubmissionSuccessNotificationDispatcher

    @Binds
    abstract fun bindOwedClearer(impl: RoomSubmissionSuccessNotificationDispatcher): OwedSubmissionNotificationClearer
}
