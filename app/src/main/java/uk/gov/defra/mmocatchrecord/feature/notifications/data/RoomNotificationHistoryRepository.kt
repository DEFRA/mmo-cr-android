package uk.gov.defra.mmocatchrecord.feature.notifications.data

import dagger.Lazy
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import uk.gov.defra.mmocatchrecord.core.session.CurrentUserProvider
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.local.NotificationHistoryDao
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.local.NotificationHistoryEntity
import uk.gov.defra.mmocatchrecord.feature.notifications.domain.NotificationHistoryItem
import uk.gov.defra.mmocatchrecord.feature.notifications.domain.NotificationHistoryRepository
import uk.gov.defra.mmocatchrecord.feature.notifications.domain.NotificationType
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Room-backed [NotificationHistoryRepository]. The DAO is lazy so app start never opens the database;
 * keeps only the newest [MAX_ENTRIES_PER_OWNER] entries per owner.
 */
@Singleton
class RoomNotificationHistoryRepository
    @Inject
    constructor(
        private val dao: Lazy<NotificationHistoryDao>,
        private val currentUserProvider: CurrentUserProvider,
        private val clock: () -> Long,
    ) : NotificationHistoryRepository {
        override fun observe(): Flow<List<NotificationHistoryItem>> =
            flow {
                val ownerKey = currentUserProvider.currentOwnerKey()
                if (ownerKey == null) {
                    emit(emptyList())
                } else {
                    emitAll(dao.get().observeForOwner(ownerKey).map { rows -> rows.mapNotNull(::toItem) })
                }
            }

        override suspend fun record(
            ownerKey: String,
            type: NotificationType,
            atEpochMillis: Long?,
        ) {
            dao.get().insertAndPrune(
                NotificationHistoryEntity(
                    ownerKey = ownerKey,
                    type = type.name,
                    createdAtEpochMillis =
                        atEpochMillis ?: clock(),
                ),
                MAX_ENTRIES_PER_OWNER,
            )
        }

        override suspend fun clearFor(ownerKey: String) {
            dao.get().deleteForOwner(ownerKey)
        }

        // An unknown type (e.g. written by a newer build) is skipped rather than crashing the list.
        private fun toItem(entity: NotificationHistoryEntity): NotificationHistoryItem? =
            NotificationType.entries.firstOrNull { it.name == entity.type }?.let {
                NotificationHistoryItem(entity.id, it, entity.createdAtEpochMillis)
            }

        companion object {
            const val MAX_ENTRIES_PER_OWNER = 100
        }
    }
