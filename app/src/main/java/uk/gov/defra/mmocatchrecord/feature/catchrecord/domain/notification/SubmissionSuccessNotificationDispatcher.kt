package uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.notification

/** Posts the owed success notification for records the sync worker submitted (ADR 0030). */
fun interface SubmissionSuccessNotificationDispatcher {
    /** Idempotent and never throws except on cancellation. */
    suspend fun dispatchPending()
}
