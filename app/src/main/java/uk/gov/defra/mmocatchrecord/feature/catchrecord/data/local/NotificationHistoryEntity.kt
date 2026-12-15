package uk.gov.defra.mmocatchrecord.feature.catchrecord.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * One row of the in-app notification history for [ownerKey] (ADR 0033). Holds only the [type] name and time;
 * the displayed text is resolved from string resources, so no catch data is ever stored here.
 */
@Entity(
    tableName = "notification_history",
    indices = [Index(value = ["ownerKey"])],
)
data class NotificationHistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val ownerKey: String,
    val type: String,
    val createdAtEpochMillis: Long,
)
