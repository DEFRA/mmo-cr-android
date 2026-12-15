package uk.gov.defra.mmocatchrecord.feature.catchrecord.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Room entity for the root [uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.CatchRecordDraft]
 * aggregate. See ADR 0006 for the SQLCipher at-rest encryption wrapping this database, and ADR 0007 for how
 * this is driven by the wizard flow.
 *
 * Drafts are independent — a vessel may hold many active ones (ADR 0018), so no uniqueness is enforced
 * on `vesselId`. The `(vesselId, status)` index below serves the submitted-trip port-history lookup.
 */
@Entity(
    tableName = "catch_record_draft",
    indices = [
        Index(value = ["vesselId", "status"]),
        // Trip ID uniqueness (v10); SQLite unique indexes allow many NULLs, so unset references are fine.
        Index(value = ["catchRecordReference"], unique = true),
        // Owner scoping (v14, ADR 0028): serves the per-user Home list and pending-sync queries.
        Index(value = ["ownerKey", "status"]),
    ],
)
data class DraftEntity(
    @PrimaryKey val id: String,
    val vesselId: String,
    val isTripToday: Boolean?,
    val departureDay: Int?,
    val departureMonth: Int?,
    val departureYear: Int?,
    val returnDay: Int?,
    val returnMonth: Int?,
    val returnYear: Int?,
    val departurePortId: String?,
    val departurePortSelectionMode: String?,
    val returnPortId: String?,
    val returnPortSelectionMode: String?,
    val status: String,
    val modifiedAtEpochMillis: Long,
    /** Phase 5B: `null` (column default) until the "not landing straight away" question is answered. */
    val notLandedStraightAway: Boolean? = null,
    /** Trip ID generated once at draft creation (unique, see [CatchRecordReferenceGenerator]). */
    val catchRecordReference: String? = null,
    /**
     * Phase 8: see [uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.CatchRecordDraft]'s
     * `lateSubmissionWarningAcknowledged`.
     */
    val lateSubmissionWarningAcknowledged: Boolean = false,
    /**
     * FR10 audit columns. Deliberately `Long?` with no `@ColumnInfo(defaultValue)` — see
     * ADR 0014: a `DEFAULT 0` would silently read back as 1 Jan 1970 instead of visibly absent.
     */
    val createdAtEpochMillis: Long? = null,
    val submittedAtEpochMillis: Long? = null,
    val syncedAtEpochMillis: Long? = null,
    /** ADR 0026 (v11 -> v12): resumable submission state, all nullable/appended (append-only schema). */
    val serverCatchRecordId: String? = null,
    val serverVersion: Int? = null,
    val createIdempotencyKey: String? = null,
    val submitIdempotencyKey: String? = null,
    val submissionStep: String? = null,
    val submissionFailureReason: String? = null,
    /** ADR 0028 (v13 -> v14): SHA-256 owner key; `null` for a legacy draft not yet claimed by a user. */
    val ownerKey: String? = null,
    /** ADR 0029 (v14 -> v15): latest PDF_RECEIPT submission number; `null` until a submission returns one. */
    val pdfSubmissionNumber: Int? = null,
    /** ADR 0030 (v15 -> v16): inert, retained only for schema v16 compatibility; no code reads or writes it. */
    @ColumnInfo(defaultValue = "0") val awaitingSuccessNotification: Boolean = false,
)

/** One gear deployment within a draft trip. Cascades from [DraftEntity] on delete (FR10 invalidation). */
@Entity(
    tableName = "catch_record_gear_use",
    foreignKeys = [
        ForeignKey(
            entity = DraftEntity::class,
            parentColumns = ["id"],
            childColumns = ["draftId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["draftId"])],
)
data class GearUseEntity(
    @PrimaryKey val id: String,
    val draftId: String,
    val gearTypeId: String,
    val statisticalSubRectangleCode: String?,
    val orderIndex: Int,
    val numberOfShots: Int?,
    val confirmedUsedOnTrip: Boolean,
    // Appended (v8 -> v9, see CatchRecordMigrations.MIGRATION_8_9) to keep the exported schema's column
    // order append-only — see ADR-0017.
    val statisticalSubRectangleLatitude: Double? = null,
    val statisticalSubRectangleLongitude: Double? = null,
)

/**
 * A single gear-specific measurement key/value row. Kept as a flexible key/value shape (rather than fixed
 * columns) because gear-type-specific measurement fields are not yet confirmed (blocked on later-phase
 * screenshots) — see [uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.MeasurementValue].
 */
@Entity(
    tableName = "catch_record_measurement",
    foreignKeys = [
        ForeignKey(
            entity = GearUseEntity::class,
            parentColumns = ["id"],
            childColumns = ["gearUseId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["gearUseId"])],
)
data class MeasurementEntity(
    @PrimaryKey(autoGenerate = true) @ColumnInfo(name = "rowId") val rowId: Long = 0,
    val gearUseId: String,
    val key: String,
    val numericValue: Double?,
    val unit: String?,
    val textValue: String?,
)

/** A species catch entry captured for one species within a [GearUseEntity] (Phase 5). */
@Entity(
    tableName = "catch_record_species_weight",
    foreignKeys = [
        ForeignKey(
            entity = GearUseEntity::class,
            parentColumns = ["id"],
            childColumns = ["gearUseId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["gearUseId"])],
)
data class SpeciesWeightEntity(
    @PrimaryKey val id: String,
    val gearUseId: String,
    val speciesId: String,
    val weightAboveMinimumSizeKg: Double?,
    val weightBelowMinimumSizeKg: Double?,
    val weightLegallyDiscardedKg: Double?,
    val confirmedCaught: Boolean,
    /** Added in v17: set when the gear's stat rectangle changed (FR10); NOT NULL DEFAULT 0 via migration. */
    @ColumnInfo(defaultValue = "0") val needsReview: Boolean = false,
)

/**
 * A trip-level (not per-gear) "not landing straight away" species entry (Phase 5B). Cascades from
 * [DraftEntity] on delete, mirroring [LandingStorageEntity].
 */
@Entity(
    tableName = "catch_record_not_landed_species",
    foreignKeys = [
        ForeignKey(
            entity = DraftEntity::class,
            parentColumns = ["id"],
            childColumns = ["draftId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["draftId"])],
)
data class NotLandedSpeciesEntity(
    @PrimaryKey(autoGenerate = true) @ColumnInfo(name = "rowId") val rowId: Long = 0,
    val draftId: String,
    val speciesId: String,
    val weightAboveMinimumSizeKeptOnboardKg: Double?,
)

/** A landing/storage key/value row (flexible shape — fields TBD, see domain model doc comment). */
@Entity(
    tableName = "catch_record_landing_storage",
    foreignKeys = [
        ForeignKey(
            entity = DraftEntity::class,
            parentColumns = ["id"],
            childColumns = ["draftId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["draftId"])],
)
data class LandingStorageEntity(
    @PrimaryKey(autoGenerate = true) @ColumnInfo(name = "rowId") val rowId: Long = 0,
    val draftId: String,
    val entryId: String,
    val key: String,
    val value: String,
)
