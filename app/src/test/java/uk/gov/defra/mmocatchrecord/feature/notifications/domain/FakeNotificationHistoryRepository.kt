package uk.gov.defra.mmocatchrecord.feature.notifications.domain

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

/** Test double for [NotificationHistoryRepository] that records calls and can be told to fail. */
class FakeNotificationHistoryRepository : NotificationHistoryRepository {
    val items = MutableStateFlow<List<NotificationHistoryItem>>(emptyList())
    val recorded = mutableListOf<Pair<String, NotificationType>>()
    val recordedAt = mutableListOf<Long?>()
    val cleared = mutableListOf<String>()
    var recordFailure: Throwable? = null
    var observeFlow: Flow<List<NotificationHistoryItem>> = items

    override fun observe(): Flow<List<NotificationHistoryItem>> = observeFlow

    override suspend fun record(
        ownerKey: String,
        type: NotificationType,
        atEpochMillis: Long?,
    ) {
        recordFailure?.let { throw it }
        recorded += ownerKey to type
        recordedAt += atEpochMillis
    }

    override suspend fun clearFor(ownerKey: String) {
        cleared += ownerKey
    }
}
