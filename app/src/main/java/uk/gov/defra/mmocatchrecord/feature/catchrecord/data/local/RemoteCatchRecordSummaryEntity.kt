package uk.gov.defra.mmocatchrecord.feature.catchrecord.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Read-only copy of a server catch record (SUBMITTED or COMPLETE) downloaded for [ownerKey] (ADR 0028).
 * Kept apart from the draft aggregate so server data can never overwrite an unsent local edit.
 */
@Entity(
    tableName = "catch_record_remote_summary",
    indices = [Index(value = ["ownerKey"])],
)
data class RemoteCatchRecordSummaryEntity(
    @PrimaryKey val serverId: String,
    val ownerKey: String,
    val catchRecordReference: String,
    val status: String,
    val displayStatus: String,
    val version: Int,
    val vesselId: String?,
    val vesselNameSnapshot: String?,
    val dateStarted: String?,
    val dateEnded: String?,
    val submittedAtEpochMillis: Long?,
    val completedAtEpochMillis: Long?,
    val updatedAtEpochMillis: Long,
    val lastPulledAtEpochMillis: Long,
)

/** The `(serverId, version)` pair used to skip detail calls for unchanged records. */
data class RemoteRecordVersionRow(
    val serverId: String,
    val version: Int,
)
