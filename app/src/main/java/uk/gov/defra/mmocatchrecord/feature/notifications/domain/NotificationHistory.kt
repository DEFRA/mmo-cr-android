package uk.gov.defra.mmocatchrecord.feature.notifications.domain

import kotlinx.coroutines.flow.Flow

/** Kinds of in-app notification; the text for each comes from string resources (ADR 0033). */
enum class NotificationType {
    SubmittedSingle,
    SubmittedMultiple,
    ConnectionRestored,
}

/** A history entry shown on the Notifications tab. Carries no catch data. */
data class NotificationHistoryItem(
    val id: Long,
    val type: NotificationType,
    val createdAtEpochMillis: Long,
)

/** Owner-scoped in-app notification history (ADR 0033). */
interface NotificationHistoryRepository {
    /** The signed-in user's entries, newest first; empty when nobody is signed in. */
    fun observe(): Flow<List<NotificationHistoryItem>>

    /** Records an entry for [ownerKey] stamped [atEpochMillis] or now; kept even if system notifications are off. */
    suspend fun record(
        ownerKey: String,
        type: NotificationType,
        atEpochMillis: Long? = null,
    )

    /** Deletes every entry for [ownerKey], e.g. at sign-out. */
    suspend fun clearFor(ownerKey: String)
}
