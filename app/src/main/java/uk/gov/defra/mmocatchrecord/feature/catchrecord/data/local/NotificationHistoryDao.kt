package uk.gov.defra.mmocatchrecord.feature.catchrecord.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

/** DAO for the in-app notification history (ADR 0033); every read and write is scoped to an owner key. */
@Dao
interface NotificationHistoryDao {
    @Query(
        "SELECT * FROM notification_history WHERE ownerKey = :ownerKey " +
            "ORDER BY createdAtEpochMillis DESC, id DESC",
    )
    fun observeForOwner(ownerKey: String): Flow<List<NotificationHistoryEntity>>

    @Insert
    suspend fun insert(entity: NotificationHistoryEntity): Long

    @Query(
        "DELETE FROM notification_history WHERE ownerKey = :ownerKey AND id NOT IN (" +
            "SELECT id FROM notification_history WHERE ownerKey = :ownerKey " +
            "ORDER BY createdAtEpochMillis DESC, id DESC LIMIT :limit)",
    )
    suspend fun pruneToNewest(
        ownerKey: String,
        limit: Int,
    )

    @Query("DELETE FROM notification_history WHERE ownerKey = :ownerKey")
    suspend fun deleteForOwner(ownerKey: String)

    /** Inserts [entity] then keeps only the newest [limit] rows for its owner, atomically. */
    @Transaction
    suspend fun insertAndPrune(
        entity: NotificationHistoryEntity,
        limit: Int,
    ) {
        insert(entity)
        pruneToNewest(entity.ownerKey, limit)
    }
}
