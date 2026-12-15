package uk.gov.defra.mmocatchrecord.feature.catchrecord.data.local

import androidx.room.Database
import androidx.room.RoomDatabase

/**
 * SQLCipher-encrypted (see ADR 0006) Room database for the catch-record draft aggregate. Opened via
 * `net.zetetic...SupportOpenHelperFactory` as its `openHelperFactory` — see `di/DatabaseModule.kt`.
 *
 * v2 -> v3 (Phase 4): [GearUseEntity]'s `statRectangleId` column was renamed to
 * `statisticalSubRectangleCode` to reflect that it holds a recorded statistical sub-rectangle **code**
 * (e.g. `"38E95"`), not a reference-data row id — see [GearUseEntity] and
 * `uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.GearUse.statisticalSubRectangleCode`.
 *
 * v3 -> v4 (Phase 5): [SpeciesWeightEntity]'s `retainedAboveMcrsKg`/`retainedBelowMcrsKg`/`discardedKg`
 * (non-nullable `Double`) columns were replaced by `weightAboveMinimumSizeKg`/`weightBelowMinimumSizeKg`/
 * `weightLegallyDiscardedKg` (all nullable `Double?`) plus a new `confirmedCaught` column, to match the
 * confirmed species-checklist screenshots' field vocabulary and progressive-disclosure behaviour; and a
 * new [NotLandedSpeciesEntity] table plus [DraftEntity]'s new `notLandedStraightAway` column were added
 * for the Phase 5B trip-level follow-up.
 *
 * v4 -> v5 (Phase 8): [DraftEntity] gained `catchRecordReference` (the user-facing reference generated
 * once at draft creation, see [CatchRecordReferenceGenerator]) and `lateSubmissionWarningAcknowledged`
 * (breaks what would otherwise be an infinite wizard-step loop on the late-submission warning screen — see
 * `presentation.wizard.WizardStep`), plus [DraftStatus.PendingSync] as a new stored status value.
 *
 * v5 -> v6: a no-op since ADR 0018 — see [CatchRecordMigrations.MIGRATION_5_6].
 *
 * v6 -> v7 (CRAR-152 Phase A, FR10): [DraftEntity] gained three nullable audit columns —
 * `createdAtEpochMillis`/`submittedAtEpochMillis`/`syncedAtEpochMillis` — see ADR 0014.
 *
 * v7 -> v8 (ADR 0016): six new, purely additive reference-data cache tables (vessels/ports/species/gears/
 * gear-measurements/metadata) — no pre-existing draft table is touched, so an in-progress draft survives.
 *
 * v8 -> v9 (ADR 0017): [GearUseEntity] gained two nullable coordinate columns —
 * `statisticalSubRectangleLatitude`/`statisticalSubRectangleLongitude` — capturing the selected
 * statistical sub-rectangle's centre (FR5-FR7); not backfilled for existing rows.
 *
 * v9 -> v10: a unique index on [DraftEntity]'s `catchRecordReference` enforces Trip ID uniqueness.
 *
 * v10 -> v11 (ADR 0018): drops the v6 partial unique index so a vessel may hold many independent drafts.
 *
 * v11 -> v12 (ADR 0026): six nullable resumable-submission columns on [DraftEntity], plus a legacy
 * `catchRecordReference` rewrite to the server format — see [CatchRecordMigrations.MIGRATION_11_12].
 *
 * v12 -> v13 (ADR 0026 OQ-3): a nullable `apiMeasurementId` cache column carries the live gear-measurement
 * id through to `characteristicId` — see [ReferenceDataGearMeasurementEntity].
 *
 * v13 -> v14 (ADR 0028): [DraftEntity] gained a nullable `ownerKey` column (plus index), and the new
 * [RemoteCatchRecordSummaryEntity] table holds read-only server records; purely additive.
 *
 * v14 -> v15 (ADR 0029): [DraftEntity] gained a nullable `pdfSubmissionNumber` column; purely additive.
 *
 * v17 -> v18 (ADR 0033): the new [NotificationHistoryEntity] table for the in-app notification history;
 * purely additive.
 *
 * Every version bump above has a real [androidx.room.migration.Migration] registered in
 * [CatchRecordMigrations] (see `di/DatabaseModule.kt`) — a draft in progress must survive every schema
 * change, so `fallbackToDestructiveMigration` must never be reintroduced for this database (ADR 0010).
 */
@Database(
    entities = [
        DraftEntity::class,
        GearUseEntity::class,
        MeasurementEntity::class,
        SpeciesWeightEntity::class,
        LandingStorageEntity::class,
        NotLandedSpeciesEntity::class,
        ReferenceDataVesselEntity::class,
        ReferenceDataPortEntity::class,
        ReferenceDataSpeciesEntity::class,
        ReferenceDataGearEntity::class,
        ReferenceDataGearMeasurementEntity::class,
        ReferenceDataMetadataEntity::class,
        RemoteCatchRecordSummaryEntity::class,
        NotificationHistoryEntity::class,
    ],
    version = 18,
    exportSchema = true,
)
abstract class CatchRecordDatabase : RoomDatabase() {
    abstract fun catchRecordDraftDao(): CatchRecordDraftDao

    abstract fun referenceDataDao(): ReferenceDataDao

    abstract fun remoteCatchRecordDao(): RemoteCatchRecordDao

    abstract fun notificationHistoryDao(): NotificationHistoryDao
}
