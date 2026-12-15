package uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.notification

/** How many records a submission notification announces; carries no record data (ADR 0030). */
enum class SubmissionCount { Single, Multiple }

/** Removes our success notification from the shade, e.g. on sign-out (ADR 0030). */
fun interface SubmissionNotificationCanceller {
    fun cancelSuccessNotification()
}

/** Drops a user's owed success notifications at sign-out so they cannot outlive the session (ADR 0030). */
fun interface OwedSubmissionNotificationClearer {
    suspend fun clearOwedFor(ownerKey: String)
}

/** Records the in-app Connection restored entry under the same lock as sign-out cleanup (ADR 0033). */
fun interface ConnectionRestoredRecorder {
    /** Skips the write if [ownerKey] is no longer the signed-in owner; never throws except on cancellation. */
    suspend fun recordConnectionRestored(
        ownerKey: String,
        atEpochMillis: Long,
    )
}

/** Posts the generic "submitted" system notification; implementations must never throw. */
interface SubmissionNotifier {
    /** Whether a notification would actually be shown (notifications on, permission granted). */
    fun canNotify(): Boolean

    /** Whether our own earlier success notification is still in the shade. */
    fun isSuccessNotificationShowing(): Boolean

    /** Posts (or replaces) the single success notification. */
    suspend fun showSubmitted(count: SubmissionCount)
}
