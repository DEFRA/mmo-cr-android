package uk.gov.defra.mmocatchrecord.feature.catchrecord.data.local

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Real Room [Migration]s for every [CatchRecordDatabase] schema version bump, v1 through v14 — see ADR 0010.
 * Each migration's SQL is derived directly from the committed `app/schemas` JSON history (the authoritative
 * record of each version's actual column/table shape), never destructively dropping/recreating the whole
 * database. Registered via `.addMigrations(...)` in `di/DatabaseModule.kt`.
 */
object CatchRecordMigrations {
    /** v1 -> v2 (Phase 3): [GearUseEntity] gained `numberOfShots`/`confirmedUsedOnTrip`. */
    val MIGRATION_1_2 =
        object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE catch_record_gear_use ADD COLUMN numberOfShots INTEGER")
                db.execSQL(
                    "ALTER TABLE catch_record_gear_use ADD COLUMN confirmedUsedOnTrip INTEGER NOT NULL DEFAULT 0",
                )
            }
        }

    /** v2 -> v3 (Phase 4): [GearUseEntity]'s `statRectangleId` renamed to `statisticalSubRectangleCode`. */
    val MIGRATION_2_3 =
        object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE catch_record_gear_use RENAME COLUMN statRectangleId TO statisticalSubRectangleCode",
                )
            }
        }

    /**
     * v3 -> v4 (Phase 5): [DraftEntity] gained `notLandedStraightAway`; [SpeciesWeightEntity]'s
     * `retainedAboveMcrsKg`/`retainedBelowMcrsKg`/`discardedKg` (non-null) were replaced by
     * `weightAboveMinimumSizeKg`/`weightBelowMinimumSizeKg`/`weightLegallyDiscardedKg` (nullable) plus a new
     * `confirmedCaught` column; [NotLandedSpeciesEntity] is a new table. Every pre-existing species-weight
     * row is mapped with `confirmedCaught = 1`: under the pre-v4 model, any persisted row already
     * represented a captured catch entry (there was no "added but unconfirmed" state yet), so this is a
     * safe, data-preserving best-effort default rather than an invented value.
     */
    val MIGRATION_3_4 =
        object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE catch_record_draft ADD COLUMN notLandedStraightAway INTEGER")

                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS catch_record_species_weight_new (" +
                        "`id` TEXT NOT NULL, `gearUseId` TEXT NOT NULL, `speciesId` TEXT NOT NULL, " +
                        "`weightAboveMinimumSizeKg` REAL, `weightBelowMinimumSizeKg` REAL, " +
                        "`weightLegallyDiscardedKg` REAL, `confirmedCaught` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`id`), FOREIGN KEY(`gearUseId`) REFERENCES `catch_record_gear_use`(`id`) " +
                        "ON UPDATE NO ACTION ON DELETE CASCADE)",
                )
                db.execSQL(
                    "INSERT INTO catch_record_species_weight_new " +
                        "(id, gearUseId, speciesId, weightAboveMinimumSizeKg, weightBelowMinimumSizeKg, " +
                        "weightLegallyDiscardedKg, confirmedCaught) " +
                        "SELECT id, gearUseId, speciesId, retainedAboveMcrsKg, retainedBelowMcrsKg, discardedKg, 1 " +
                        "FROM catch_record_species_weight",
                )
                db.execSQL("DROP TABLE catch_record_species_weight")
                db.execSQL("ALTER TABLE catch_record_species_weight_new RENAME TO catch_record_species_weight")
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_catch_record_species_weight_gearUseId " +
                        "ON catch_record_species_weight (gearUseId)",
                )

                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS catch_record_not_landed_species (" +
                        "`rowId` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `draftId` TEXT NOT NULL, " +
                        "`speciesId` TEXT NOT NULL, `weightAboveMinimumSizeKeptOnboardKg` REAL, " +
                        "FOREIGN KEY(`draftId`) REFERENCES `catch_record_draft`(`id`) " +
                        "ON UPDATE NO ACTION ON DELETE CASCADE)",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_catch_record_not_landed_species_draftId " +
                        "ON catch_record_not_landed_species (draftId)",
                )
            }
        }

    /**
     * v4 -> v5 (Phase 8): [DraftEntity] gained `catchRecordReference` and
     * `lateSubmissionWarningAcknowledged` (defaulting existing rows to `false`/`0` — a pre-existing draft
     * has not seen a late-submission warning it didn't exist to be shown).
     */
    val MIGRATION_4_5 =
        object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE catch_record_draft ADD COLUMN catchRecordReference TEXT")
                db.execSQL(
                    "ALTER TABLE catch_record_draft ADD COLUMN lateSubmissionWarningAcknowledged " +
                        "INTEGER NOT NULL DEFAULT 0",
                )
            }
        }

    // v5 -> v6 is a no-op (ADR 0018): v6 had no Room-visible schema change, and its active-vessel dedupe
    // and partial unique index are both reversed by MIGRATION_10_11.
    val MIGRATION_5_6 =
        object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) = Unit
        }

    /** v6 -> v7 (CRAR-152 Phase A, FR10): [DraftEntity] gained three nullable audit columns — see ADR 0014. */
    val MIGRATION_6_7 =
        object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE catch_record_draft ADD COLUMN createdAtEpochMillis INTEGER")
                db.execSQL("ALTER TABLE catch_record_draft ADD COLUMN submittedAtEpochMillis INTEGER")
                db.execSQL("ALTER TABLE catch_record_draft ADD COLUMN syncedAtEpochMillis INTEGER")
                db.execSQL(
                    "UPDATE catch_record_draft SET createdAtEpochMillis = modifiedAtEpochMillis " +
                        "WHERE createdAtEpochMillis IS NULL",
                )
            }
        }

    /**
     * v7 -> v8 (ADR 0016): six new, purely additive reference-data cache tables — no existing draft table
     * is altered, so an in-progress draft is unaffected. SQL copied verbatim from the exported v8 schema.
     */
    val MIGRATION_7_8 =
        object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS reference_data_vessel (`id` TEXT NOT NULL, `name` TEXT NOT NULL, " +
                        "`displayName` TEXT NOT NULL, `pln` TEXT, `cfr` TEXT, `lengthOverallMetres` REAL, " +
                        "PRIMARY KEY(`id`))",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS reference_data_port (`id` TEXT NOT NULL, `code` TEXT NOT NULL, " +
                        "`name` TEXT NOT NULL, `displayName` TEXT NOT NULL, `latitude` REAL, `longitude` REAL, " +
                        "`statisticalAreaId` TEXT NOT NULL, PRIMARY KEY(`id`))",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS reference_data_species (`id` TEXT NOT NULL, " +
                        "`faoCode` TEXT NOT NULL, `scientificName` TEXT, `displayName` TEXT NOT NULL, " +
                        "PRIMARY KEY(`id`))",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS reference_data_gear (`id` TEXT NOT NULL, " +
                        "`vesselLengthBand` TEXT NOT NULL, `code` TEXT NOT NULL, `name` TEXT NOT NULL, " +
                        "`categoryId` TEXT NOT NULL, `categoryCode` TEXT NOT NULL, `categoryName` TEXT NOT NULL, " +
                        "`pairFishing` INTEGER NOT NULL, `orderIndex` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`id`, `vesselLengthBand`))",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS reference_data_gear_measurement (" +
                        "`rowId` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `gearId` TEXT NOT NULL, " +
                        "`vesselLengthBand` TEXT NOT NULL, `key` TEXT NOT NULL, `label` TEXT NOT NULL, " +
                        "`type` TEXT NOT NULL, `unit` TEXT, `orderIndex` INTEGER NOT NULL, " +
                        "FOREIGN KEY(`gearId`, `vesselLengthBand`) REFERENCES " +
                        "`reference_data_gear`(`id`, `vesselLengthBand`) ON UPDATE NO ACTION ON DELETE CASCADE)",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_reference_data_gear_measurement_gearId_vesselLengthBand " +
                        "ON reference_data_gear_measurement (gearId, vesselLengthBand)",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS reference_data_metadata (`datasetKey` TEXT NOT NULL, " +
                        "`collectionId` TEXT NOT NULL, `schemaVersion` TEXT NOT NULL, `manifestVersion` TEXT, " +
                        "`manifestEtag` TEXT, `responseETag` TEXT, `fetchedAtEpochMillis` INTEGER NOT NULL, " +
                        "`languageTag` TEXT, PRIMARY KEY(`datasetKey`))",
                )
            }
        }

    /**
     * v8 -> v9 (ADR 0017): two new nullable columns on the existing gear-use table for a statistical
     * sub-rectangle's centre coordinates (FR5-FR7) — no backfill, since inventing historical coordinates
     * for an already-saved draft would misrepresent a regulatory record (same reasoning as ADR 0014's "no
     * DEFAULT 0 timestamp").
     */
    val MIGRATION_8_9 =
        object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE catch_record_gear_use ADD COLUMN statisticalSubRectangleLatitude REAL")
                db.execSQL("ALTER TABLE catch_record_gear_use ADD COLUMN statisticalSubRectangleLongitude REAL")
            }
        }

    // v9 -> v10: unique Trip IDs; the earliest duplicate keeps its value, later ones get the lowest free
    // `-2`, `-3`… suffix so the unique index can be created.
    val MIGRATION_9_10 =
        object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                dedupeReferences(db)
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_catch_record_draft_catchRecordReference` " +
                        "ON `catch_record_draft` (`catchRecordReference`)",
                )
            }

            private fun dedupeReferences(db: SupportSQLiteDatabase) {
                val taken = mutableSetOf<String>()
                db
                    .query("SELECT catchRecordReference FROM catch_record_draft WHERE catchRecordReference IS NOT NULL")
                    .use { cursor -> while (cursor.moveToNext()) taken += cursor.getString(0) }
                val renames = mutableListOf<Pair<String, String>>()
                db
                    .query(
                        "SELECT id, catchRecordReference FROM catch_record_draft WHERE catchRecordReference IN (" +
                            "SELECT catchRecordReference FROM catch_record_draft " +
                            "WHERE catchRecordReference IS NOT NULL " +
                            "GROUP BY catchRecordReference HAVING COUNT(*) > 1) " +
                            "ORDER BY catchRecordReference, " +
                            "COALESCE(createdAtEpochMillis, modifiedAtEpochMillis), id",
                    ).use { cursor ->
                        var previous: String? = null
                        while (cursor.moveToNext()) {
                            val id = cursor.getString(0)
                            val reference = cursor.getString(1)
                            if (reference == previous) {
                                val renamed =
                                    generateSequence(2) { it + 1 }
                                        .map { "$reference-$it" }
                                        .first { it !in taken }
                                taken += renamed
                                renames += id to renamed
                            }
                            previous = reference
                        }
                    }
                renames.forEach { (id, reference) ->
                    db.execSQL(
                        "UPDATE catch_record_draft SET catchRecordReference = ? WHERE id = ?",
                        arrayOf(reference, id),
                    )
                }
            }
        }

    // v10 -> v11 (ADR 0018): drops the v6 partial unique index so a vessel may hold many independent
    // active drafts. `IF EXISTS` because no fresh install or exported schema ever carried it.
    val MIGRATION_10_11 =
        object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("DROP INDEX IF EXISTS index_catch_record_draft_active_vessel")
            }
        }

    /** v11 -> v12 (ADR 0026): resumable-submission columns on [DraftEntity], plus a legacy reference rewrite. */
    val MIGRATION_11_12 =
        object : Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE catch_record_draft ADD COLUMN serverCatchRecordId TEXT")
                db.execSQL("ALTER TABLE catch_record_draft ADD COLUMN serverVersion INTEGER")
                db.execSQL("ALTER TABLE catch_record_draft ADD COLUMN createIdempotencyKey TEXT")
                db.execSQL("ALTER TABLE catch_record_draft ADD COLUMN submitIdempotencyKey TEXT")
                db.execSQL("ALTER TABLE catch_record_draft ADD COLUMN submissionStep TEXT")
                db.execSQL("ALTER TABLE catch_record_draft ADD COLUMN submissionFailureReason TEXT")
                rewriteLegacyReferences(db)
            }

            /** `{PREFIX}-DDMMYYYY-HHMMSS` -> `GBR-{PREFIX}-DDMMYY-HHMMSS`; rationale/safety in ADR 0026. */
            private fun rewriteLegacyReferences(db: SupportSQLiteDatabase) {
                // substr positions count back from the end of the fixed 16-char `-DDMMYYYY-HHMMSS` suffix.
                db.execSQL(
                    "UPDATE catch_record_draft SET catchRecordReference = " +
                        "'GBR-' || substr(catchRecordReference, 1, length(catchRecordReference) - 16) || '-' || " +
                        "substr(catchRecordReference, length(catchRecordReference) - 14, 2) || " +
                        "substr(catchRecordReference, length(catchRecordReference) - 12, 2) || " +
                        "substr(catchRecordReference, length(catchRecordReference) - 8, 2) || '-' || " +
                        "substr(catchRecordReference, length(catchRecordReference) - 5, 6) " +
                        "WHERE catchRecordReference GLOB " +
                        "'*-[0-9][0-9][0-9][0-9][0-9][0-9][0-9][0-9]-[0-9][0-9][0-9][0-9][0-9][0-9]'",
                )
            }
        }

    /** v12 -> v13 (ADR 0026 OQ-3): new `apiMeasurementId` column, backfilled by a forced gears re-fetch. */
    val MIGRATION_12_13 =
        object : Migration(12, 13) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE reference_data_gear_measurement ADD COLUMN apiMeasurementId TEXT")
                // Drop cached gears metadata so the next sync is an unconditional GET, not a 304 — see ADR 0026.
                db.execSQL("DELETE FROM reference_data_metadata WHERE datasetKey LIKE 'gears:%'")
            }
        }

    /** v13 -> v14 (ADR 0028): additive only — `ownerKey` on drafts plus the remote-summary table. */
    val MIGRATION_13_14 =
        object : Migration(13, 14) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE catch_record_draft ADD COLUMN ownerKey TEXT")
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_catch_record_draft_ownerKey_status` " +
                        "ON `catch_record_draft` (`ownerKey`, `status`)",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `catch_record_remote_summary` (" +
                        "`serverId` TEXT NOT NULL, `ownerKey` TEXT NOT NULL, " +
                        "`catchRecordReference` TEXT NOT NULL, `status` TEXT NOT NULL, " +
                        "`displayStatus` TEXT NOT NULL, `version` INTEGER NOT NULL, `vesselId` TEXT, " +
                        "`vesselNameSnapshot` TEXT, `dateStarted` TEXT, `dateEnded` TEXT, " +
                        "`submittedAtEpochMillis` INTEGER, `completedAtEpochMillis` INTEGER, " +
                        "`updatedAtEpochMillis` INTEGER NOT NULL, `lastPulledAtEpochMillis` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`serverId`))",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_catch_record_remote_summary_ownerKey` " +
                        "ON `catch_record_remote_summary` (`ownerKey`)",
                )
            }
        }

    /** v14 -> v15 (ADR 0029): additive nullable `pdfSubmissionNumber` on drafts. */
    val MIGRATION_14_15 =
        object : Migration(14, 15) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE catch_record_draft ADD COLUMN pdfSubmissionNumber INTEGER")
            }
        }

    /** v15 -> v16 (ADR 0030): additive awaitingSuccessNotification flag on drafts, default 0. */
    val MIGRATION_15_16 =
        object : Migration(15, 16) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE catch_record_draft ADD COLUMN awaitingSuccessNotification " +
                        "INTEGER NOT NULL DEFAULT 0",
                )
            }
        }

    /** v16 -> v17 (ADR 0006/0010): additive needsReview flag on species weights, default 0. */
    val MIGRATION_16_17 =
        object : Migration(16, 17) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE catch_record_species_weight ADD COLUMN needsReview INTEGER NOT NULL DEFAULT 0",
                )
            }
        }

    /** v17 -> v18 (ADR 0033): additive notification_history table; no existing table is touched. */
    val MIGRATION_17_18 =
        object : Migration(17, 18) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `notification_history` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `ownerKey` TEXT NOT NULL, " +
                        "`type` TEXT NOT NULL, `createdAtEpochMillis` INTEGER NOT NULL)",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_notification_history_ownerKey` " +
                        "ON `notification_history` (`ownerKey`)",
                )
            }
        }

    val ALL =
        arrayOf(
            MIGRATION_1_2,
            MIGRATION_2_3,
            MIGRATION_3_4,
            MIGRATION_4_5,
            MIGRATION_5_6,
            MIGRATION_6_7,
            MIGRATION_7_8,
            MIGRATION_8_9,
            MIGRATION_9_10,
            MIGRATION_10_11,
            MIGRATION_11_12,
            MIGRATION_12_13,
            MIGRATION_13_14,
            MIGRATION_14_15,
            MIGRATION_15_16,
            MIGRATION_16_17,
            MIGRATION_17_18,
        )
}
