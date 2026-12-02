package uk.gov.defra.mmocatchrecord.feature.catchrecord.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

/** DAO for the downloaded, read-only server records (ADR 0028); every read is scoped to an owner key. */
@Dao
interface RemoteCatchRecordDao {
    @Query(
        "SELECT * FROM catch_record_remote_summary WHERE ownerKey = :ownerKey " +
            "ORDER BY updatedAtEpochMillis DESC, serverId DESC",
    )
    fun observeForOwner(ownerKey: String): Flow<List<RemoteCatchRecordSummaryEntity>>

    @Query("SELECT serverId, version FROM catch_record_remote_summary WHERE ownerKey = :ownerKey")
    suspend fun findVersions(ownerKey: String): List<RemoteRecordVersionRow>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entities: List<RemoteCatchRecordSummaryEntity>)

    @Query("DELETE FROM catch_record_remote_summary WHERE ownerKey = :ownerKey AND serverId NOT IN (:serverIds)")
    suspend fun deleteForOwnerNotIn(
        ownerKey: String,
        serverIds: List<String>,
    )

    @Query("DELETE FROM catch_record_remote_summary WHERE ownerKey = :ownerKey")
    suspend fun deleteForOwner(ownerKey: String)

    @Query("DELETE FROM catch_record_remote_summary")
    suspend fun deleteAll()

    /** Upserts [upserts] and, when [staleSafe], removes this owner's rows missing from [keepIds], atomically. */
    @Transaction
    suspend fun applyPull(
        ownerKey: String,
        upserts: List<RemoteCatchRecordSummaryEntity>,
        keepIds: List<String>,
        staleSafe: Boolean,
    ) {
        if (upserts.isNotEmpty()) upsertAll(upserts)
        if (staleSafe) {
            if (keepIds.isEmpty()) deleteForOwner(ownerKey) else deleteForOwnerNotIn(ownerKey, keepIds)
        }
    }
}
