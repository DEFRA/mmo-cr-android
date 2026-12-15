package uk.gov.defra.mmocatchrecord.feature.catchrecord.data.local

import android.database.sqlite.SQLiteConstraintException
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

// Runs each migration's SQL on plain in-memory SQLite; SQLCipher is native-only, so full-schema
// row preservation stays in the androidTest `CatchRecordMigrationTest`.
@RunWith(RobolectricTestRunner::class)
class CatchRecordMigrationsJvmTests {
    private fun createDb(
        startVersion: Int,
        createStatements: List<String>,
    ): SupportSQLiteDatabase {
        val configuration =
            SupportSQLiteOpenHelper.Configuration
                .builder(RuntimeEnvironment.getApplication())
                .name(null)
                .callback(
                    object : SupportSQLiteOpenHelper.Callback(startVersion) {
                        override fun onCreate(db: SupportSQLiteDatabase) {
                            createStatements.forEach { db.execSQL(it) }
                        }

                        override fun onUpgrade(
                            db: SupportSQLiteDatabase,
                            oldVersion: Int,
                            newVersion: Int,
                        ) = Unit
                    },
                ).build()
        return FrameworkSQLiteOpenHelperFactory().create(configuration).writableDatabase
    }

    @Test
    fun `MIGRATION_1_2 adds numberOfShots and confirmedUsedOnTrip with a safe default`() {
        val db =
            createDb(
                1,
                listOf(
                    "CREATE TABLE catch_record_gear_use (id TEXT PRIMARY KEY NOT NULL)",
                    "INSERT INTO catch_record_gear_use (id) VALUES ('g1')",
                ),
            )

        CatchRecordMigrations.MIGRATION_1_2.migrate(db)

        db.query("SELECT numberOfShots, confirmedUsedOnTrip FROM catch_record_gear_use WHERE id = 'g1'").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertTrue(cursor.isNull(cursor.getColumnIndexOrThrow("numberOfShots")))
            assertEquals(0, cursor.getInt(cursor.getColumnIndexOrThrow("confirmedUsedOnTrip")))
        }
        db.close()
    }

    @Test
    fun `MIGRATION_2_3 renames statRectangleId to statisticalSubRectangleCode preserving the value`() {
        val db =
            createDb(
                2,
                listOf(
                    "CREATE TABLE catch_record_gear_use (id TEXT PRIMARY KEY NOT NULL, statRectangleId TEXT)",
                    "INSERT INTO catch_record_gear_use (id, statRectangleId) VALUES ('g1', '38E95')",
                ),
            )

        CatchRecordMigrations.MIGRATION_2_3.migrate(db)

        db.query("SELECT statisticalSubRectangleCode FROM catch_record_gear_use WHERE id = 'g1'").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("38E95", cursor.getString(cursor.getColumnIndexOrThrow("statisticalSubRectangleCode")))
        }
        db.close()
    }

    @Test
    fun `MIGRATION_3_4 adds notLandedStraightAway and remaps species weight columns marking rows confirmed`() {
        val db =
            createDb(
                3,
                listOf(
                    "CREATE TABLE catch_record_draft (id TEXT PRIMARY KEY NOT NULL)",
                    "CREATE TABLE catch_record_gear_use (id TEXT PRIMARY KEY NOT NULL)",
                    "INSERT INTO catch_record_gear_use (id) VALUES ('g1')",
                    "CREATE TABLE catch_record_species_weight (id TEXT PRIMARY KEY NOT NULL, " +
                        "gearUseId TEXT NOT NULL, speciesId TEXT NOT NULL, retainedAboveMcrsKg REAL NOT NULL, " +
                        "retainedBelowMcrsKg REAL NOT NULL, discardedKg REAL NOT NULL)",
                    "INSERT INTO catch_record_species_weight " +
                        "(id, gearUseId, speciesId, retainedAboveMcrsKg, retainedBelowMcrsKg, discardedKg) " +
                        "VALUES ('sw1', 'g1', 'species-cod', 1.5, 0.5, 0.2)",
                ),
            )

        CatchRecordMigrations.MIGRATION_3_4.migrate(db)

        db.query("SELECT notLandedStraightAway FROM catch_record_draft").use { cursor ->
            assertTrue("table must still have zero rows, only the new column", !cursor.moveToFirst())
        }
        db
            .query(
                "SELECT speciesId, weightAboveMinimumSizeKg, weightBelowMinimumSizeKg, " +
                    "weightLegallyDiscardedKg, confirmedCaught FROM catch_record_species_weight WHERE id = 'sw1'",
            ).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("species-cod", cursor.getString(cursor.getColumnIndexOrThrow("speciesId")))
                assertEquals(1.5, cursor.getDouble(cursor.getColumnIndexOrThrow("weightAboveMinimumSizeKg")), 0.0001)
                assertEquals(0.5, cursor.getDouble(cursor.getColumnIndexOrThrow("weightBelowMinimumSizeKg")), 0.0001)
                assertEquals(0.2, cursor.getDouble(cursor.getColumnIndexOrThrow("weightLegallyDiscardedKg")), 0.0001)
                assertEquals(1, cursor.getInt(cursor.getColumnIndexOrThrow("confirmedCaught")))
            }

        db.execSQL(
            "INSERT INTO catch_record_not_landed_species (draftId, speciesId) VALUES ('d1', 'species-plaice')",
        )
        db.query("SELECT draftId, speciesId FROM catch_record_not_landed_species").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("d1", cursor.getString(cursor.getColumnIndexOrThrow("draftId")))
        }
        db.close()
    }

    @Test
    fun `MIGRATION_4_5 adds catchRecordReference and defaults lateSubmissionWarningAcknowledged to false`() {
        val db =
            createDb(
                4,
                listOf(
                    "CREATE TABLE catch_record_draft (id TEXT PRIMARY KEY NOT NULL)",
                    "INSERT INTO catch_record_draft (id) VALUES ('d1')",
                ),
            )

        CatchRecordMigrations.MIGRATION_4_5.migrate(db)

        db
            .query(
                "SELECT catchRecordReference, lateSubmissionWarningAcknowledged FROM catch_record_draft " +
                    "WHERE id = 'd1'",
            ).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertTrue(cursor.isNull(cursor.getColumnIndexOrThrow("catchRecordReference")))
                assertEquals(0, cursor.getInt(cursor.getColumnIndexOrThrow("lateSubmissionWarningAcknowledged")))
            }
        db.close()
    }

    @Suppress("LongMethod")
    @Test
    fun `MIGRATION_5_6 is a no-op that neither discards active drafts nor creates the active-vessel index`() {
        val db =
            createDb(
                5,
                listOf(
                    "CREATE TABLE catch_record_draft (id TEXT PRIMARY KEY NOT NULL, vesselId TEXT NOT NULL, " +
                        "status TEXT NOT NULL, modifiedAtEpochMillis INTEGER NOT NULL)",
                    "INSERT INTO catch_record_draft VALUES ('a1', 'vessel-a', 'Draft', 100)",
                    "INSERT INTO catch_record_draft VALUES ('a2', 'vessel-a', 'Draft', 200)",
                    "INSERT INTO catch_record_draft VALUES ('b1', 'vessel-b', 'ReadyToSubmit', 100)",
                ),
            )

        CatchRecordMigrations.MIGRATION_5_6.migrate(db)

        fun statusOf(id: String): String =
            db.query("SELECT status FROM catch_record_draft WHERE id = ?", arrayOf(id)).use { cursor ->
                cursor.moveToFirst()
                cursor.getString(cursor.getColumnIndexOrThrow("status"))
            }

        assertEquals("Draft", statusOf("a1"))
        assertEquals("Draft", statusOf("a2"))
        assertEquals("ReadyToSubmit", statusOf("b1"))
        assertTrue(activeVesselIndexNames(db).isEmpty())
        db.close()
    }

    @Test
    fun `MIGRATION_10_11 drops the active-vessel index and lets a vessel hold several active drafts`() {
        val db =
            createDb(
                10,
                listOf(
                    "CREATE TABLE catch_record_draft (id TEXT PRIMARY KEY NOT NULL, vesselId TEXT NOT NULL, " +
                        "status TEXT NOT NULL, modifiedAtEpochMillis INTEGER NOT NULL)",
                    "CREATE UNIQUE INDEX index_catch_record_draft_active_vessel " +
                        "ON catch_record_draft (vesselId) WHERE status IN ('Draft', 'ReadyToSubmit')",
                    "INSERT INTO catch_record_draft VALUES ('a1', 'vessel-a', 'Draft', 100)",
                ),
            )
        assertThrows(SQLiteConstraintException::class.java) {
            db.execSQL("INSERT INTO catch_record_draft VALUES ('a2', 'vessel-a', 'Draft', 200)")
        }

        CatchRecordMigrations.MIGRATION_10_11.migrate(db)

        assertTrue(activeVesselIndexNames(db).isEmpty())
        db.execSQL("INSERT INTO catch_record_draft VALUES ('a2', 'vessel-a', 'Draft', 200)")
        db.execSQL("INSERT INTO catch_record_draft VALUES ('a3', 'vessel-a', 'ReadyToSubmit', 300)")
        db.query("SELECT COUNT(*) FROM catch_record_draft WHERE vesselId = 'vessel-a'").use { cursor ->
            cursor.moveToFirst()
            assertEquals(3, cursor.getInt(0))
        }
        db.close()
    }

    /** Tolerates a DB that never had the index — a fresh install never created it (see ADR 0018). */
    @Test
    fun `MIGRATION_10_11 succeeds when the active-vessel index was never created`() {
        val db =
            createDb(
                10,
                listOf(
                    "CREATE TABLE catch_record_draft (id TEXT PRIMARY KEY NOT NULL, vesselId TEXT NOT NULL, " +
                        "status TEXT NOT NULL, modifiedAtEpochMillis INTEGER NOT NULL)",
                    "INSERT INTO catch_record_draft VALUES ('a1', 'vessel-a', 'Draft', 100)",
                ),
            )

        CatchRecordMigrations.MIGRATION_10_11.migrate(db)

        db.query("SELECT COUNT(*) FROM catch_record_draft").use { cursor ->
            cursor.moveToFirst()
            assertEquals(1, cursor.getInt(0))
        }
        db.close()
    }

    @Test
    fun `MIGRATION_11_12 adds the submission columns and rewrites only legacy-shaped references`() {
        val db =
            createDb(
                11,
                listOf(
                    "CREATE TABLE catch_record_draft (id TEXT PRIMARY KEY NOT NULL, catchRecordReference TEXT)",
                    "INSERT INTO catch_record_draft VALUES ('a', 'B14974-27072026-150815')",
                    "INSERT INTO catch_record_draft VALUES ('b', 'GBR-B14974-270726-150815')",
                    "INSERT INTO catch_record_draft VALUES ('c', NULL)",
                    "INSERT INTO catch_record_draft VALUES ('d', 'B14974-1')",
                ),
            )

        CatchRecordMigrations.MIGRATION_11_12.migrate(db)

        val query =
            db.query(
                "SELECT id, catchRecordReference, serverCatchRecordId, serverVersion, createIdempotencyKey, " +
                    "submitIdempotencyKey, submissionStep, submissionFailureReason FROM catch_record_draft ORDER BY id",
            )
        query.use { cursor ->
            val references = mutableMapOf<String, String?>()
            while (cursor.moveToNext()) {
                val id = cursor.getString(cursor.getColumnIndexOrThrow("id"))
                references[id] = cursor.getString(cursor.getColumnIndexOrThrow("catchRecordReference"))
                for (column in listOf(
                    "serverCatchRecordId",
                    "serverVersion",
                    "createIdempotencyKey",
                    "submitIdempotencyKey",
                    "submissionStep",
                    "submissionFailureReason",
                )) {
                    assertTrue(cursor.isNull(cursor.getColumnIndexOrThrow(column)))
                }
            }
            assertEquals("GBR-B14974-270726-150815", references["a"])
            assertEquals("GBR-B14974-270726-150815", references["b"])
            assertEquals(null, references["c"])
            assertEquals("B14974-1", references["d"])
        }
        db.close()
    }

    @Test
    fun `MIGRATION_12_13 adds apiMeasurementId as a nullable column`() {
        val db =
            createDb(
                12,
                listOf(
                    "CREATE TABLE reference_data_gear_measurement (rowId INTEGER PRIMARY KEY AUTOINCREMENT, " +
                        "gearId TEXT NOT NULL)",
                    "INSERT INTO reference_data_gear_measurement (gearId) VALUES ('gear-1')",
                    "CREATE TABLE reference_data_metadata (datasetKey TEXT NOT NULL PRIMARY KEY)",
                ),
            )

        CatchRecordMigrations.MIGRATION_12_13.migrate(db)

        db.query("SELECT apiMeasurementId FROM reference_data_gear_measurement WHERE gearId = 'gear-1'").use {
            assertTrue(it.moveToFirst())
            assertTrue(it.isNull(it.getColumnIndexOrThrow("apiMeasurementId")))
        }
        db.close()
    }

    /** ADR 0026: an existing install's stale gears metadata must be dropped, forcing an unconditional refetch. */
    @Test
    fun `MIGRATION_12_13 invalidates cached gears metadata but leaves other datasets alone`() {
        val db =
            createDb(
                12,
                listOf(
                    "CREATE TABLE reference_data_gear_measurement (rowId INTEGER PRIMARY KEY AUTOINCREMENT, " +
                        "gearId TEXT NOT NULL)",
                    "CREATE TABLE reference_data_metadata (datasetKey TEXT NOT NULL PRIMARY KEY)",
                    "INSERT INTO reference_data_metadata (datasetKey) VALUES ('gears:under-10m')",
                    "INSERT INTO reference_data_metadata (datasetKey) VALUES ('gears:all')",
                    "INSERT INTO reference_data_metadata (datasetKey) VALUES ('vessels')",
                ),
            )

        CatchRecordMigrations.MIGRATION_12_13.migrate(db)

        db.query("SELECT datasetKey FROM reference_data_metadata").use { cursor ->
            val remaining = buildList { while (cursor.moveToNext()) add(cursor.getString(0)) }
            assertEquals(listOf("vessels"), remaining)
        }
        db.close()
    }

    private fun activeVesselIndexNames(db: SupportSQLiteDatabase): List<String> =
        db
            .query(
                "SELECT name FROM sqlite_master WHERE type = 'index' AND " +
                    "name = 'index_catch_record_draft_active_vessel'",
            ).use { cursor -> buildList { while (cursor.moveToNext()) add(cursor.getString(0)) } }

    @Test
    fun `MIGRATION_9_10 suffixes duplicate references then enforces uniqueness`() {
        val db =
            createDb(
                9,
                listOf(
                    "CREATE TABLE catch_record_draft (id TEXT PRIMARY KEY NOT NULL, catchRecordReference TEXT, " +
                        "createdAtEpochMillis INTEGER, modifiedAtEpochMillis INTEGER NOT NULL)",
                    "INSERT INTO catch_record_draft VALUES ('a', 'REF1', 10, 10)",
                    "INSERT INTO catch_record_draft VALUES ('b', 'REF1', 20, 20)",
                    "INSERT INTO catch_record_draft VALUES ('c', 'REF1', NULL, 30)",
                    "INSERT INTO catch_record_draft VALUES ('d', 'REF2', 5, 5)",
                    "INSERT INTO catch_record_draft VALUES ('e', NULL, 1, 1)",
                    "INSERT INTO catch_record_draft VALUES ('f', NULL, 2, 2)",
                ),
            )

        CatchRecordMigrations.MIGRATION_9_10.migrate(db)

        fun referenceOf(id: String): String? =
            db.query("SELECT catchRecordReference FROM catch_record_draft WHERE id = ?", arrayOf(id)).use { cursor ->
                cursor.moveToFirst()
                if (cursor.isNull(0)) null else cursor.getString(0)
            }

        assertEquals("REF1", referenceOf("a"))
        assertEquals("REF1-2", referenceOf("b"))
        assertEquals("REF1-3", referenceOf("c"))
        assertEquals("REF2", referenceOf("d"))
        assertEquals(null, referenceOf("e"))
        assertThrows(SQLiteConstraintException::class.java) {
            db.execSQL("INSERT INTO catch_record_draft VALUES ('g', 'REF2', 1, 1)")
        }
        db.close()
    }

    @Test
    fun `MIGRATION_9_10 skips suffixes already held by another record`() {
        val db =
            createDb(
                9,
                listOf(
                    "CREATE TABLE catch_record_draft (id TEXT PRIMARY KEY NOT NULL, catchRecordReference TEXT, " +
                        "createdAtEpochMillis INTEGER, modifiedAtEpochMillis INTEGER NOT NULL)",
                    "INSERT INTO catch_record_draft VALUES ('a', 'REF1', 10, 10)",
                    "INSERT INTO catch_record_draft VALUES ('b', 'REF1', 20, 20)",
                    "INSERT INTO catch_record_draft VALUES ('c', 'REF1-2', 5, 5)",
                    "INSERT INTO catch_record_draft VALUES ('d', 'REF1-2', 6, 6)",
                ),
            )

        CatchRecordMigrations.MIGRATION_9_10.migrate(db)

        val references =
            db.query("SELECT id, catchRecordReference FROM catch_record_draft ORDER BY id").use { cursor ->
                buildMap { while (cursor.moveToNext()) put(cursor.getString(0), cursor.getString(1)) }
            }
        assertEquals(mapOf("a" to "REF1", "b" to "REF1-3", "c" to "REF1-2", "d" to "REF1-2-2"), references)
        db.close()
    }

    @Test
    fun `MIGRATION_13_14 adds a nullable ownerKey and the remote summary table keeping existing rows`() {
        val db =
            createDb(
                13,
                listOf(
                    "CREATE TABLE catch_record_draft (id TEXT PRIMARY KEY NOT NULL, status TEXT NOT NULL)",
                    "INSERT INTO catch_record_draft VALUES ('d1', 'Draft')",
                ),
            )

        CatchRecordMigrations.MIGRATION_13_14.migrate(db)

        db.query("SELECT status, ownerKey FROM catch_record_draft WHERE id = 'd1'").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("Draft", cursor.getString(0))
            assertTrue(cursor.isNull(1))
        }
        db.execSQL(
            "INSERT INTO catch_record_remote_summary (serverId, ownerKey, catchRecordReference, status, " +
                "displayStatus, version, updatedAtEpochMillis, lastPulledAtEpochMillis) " +
                "VALUES ('s1', 'o', 'R', 'SUBMITTED', 'Submitted', 1, 1, 1)",
        )
        db.query("SELECT COUNT(*) FROM catch_record_remote_summary").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(1, cursor.getInt(0))
        }
        db.close()
    }

    @Test
    fun `MIGRATION_14_15 adds a nullable pdfSubmissionNumber keeping existing rows`() {
        val db =
            createDb(
                14,
                listOf(
                    "CREATE TABLE catch_record_draft (id TEXT PRIMARY KEY NOT NULL, status TEXT NOT NULL)",
                    "INSERT INTO catch_record_draft VALUES ('d1', 'Submitted')",
                ),
            )

        CatchRecordMigrations.MIGRATION_14_15.migrate(db)

        db.query("SELECT status, pdfSubmissionNumber FROM catch_record_draft WHERE id = 'd1'").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("Submitted", cursor.getString(0))
            assertTrue(cursor.isNull(1))
        }
        db.execSQL("UPDATE catch_record_draft SET pdfSubmissionNumber = 3 WHERE id = 'd1'")
        db.query("SELECT pdfSubmissionNumber FROM catch_record_draft").use {
            assertTrue(it.moveToFirst())
            assertEquals(3, it.getInt(0))
        }
        db.close()
    }

    @Test
    fun `MIGRATION_15_16 adds awaitingSuccessNotification defaulting to zero keeping rows`() {
        val db =
            createDb(
                15,
                listOf(
                    "CREATE TABLE catch_record_draft (id TEXT PRIMARY KEY NOT NULL, status TEXT NOT NULL)",
                    "INSERT INTO catch_record_draft VALUES ('d1', 'Submitted')",
                ),
            )

        CatchRecordMigrations.MIGRATION_15_16.migrate(db)

        db.query("SELECT status, awaitingSuccessNotification FROM catch_record_draft WHERE id = 'd1'").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("Submitted", cursor.getString(0))
            assertEquals(0, cursor.getInt(1))
        }
        db.close()
    }

    @Test
    fun `MIGRATION_16_17 adds needsReview to species weights defaulting to false without losing rows`() {
        val db =
            createDb(
                16,
                listOf(
                    "CREATE TABLE catch_record_species_weight " +
                        "(id TEXT PRIMARY KEY NOT NULL, confirmedCaught INTEGER NOT NULL)",
                    "INSERT INTO catch_record_species_weight VALUES ('sw1', 1)",
                ),
            )

        CatchRecordMigrations.MIGRATION_16_17.migrate(db)

        db
            .query(
                "SELECT confirmedCaught, needsReview FROM catch_record_species_weight WHERE id = 'sw1'",
            ).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(1, cursor.getInt(0))
                assertEquals(0, cursor.getInt(1))
            }
        db.close()
    }

    @Test
    fun `MIGRATION_17_18 creates the owner-indexed notification_history table without touching drafts`() {
        val db =
            createDb(
                17,
                listOf(
                    "CREATE TABLE catch_record_draft (id TEXT PRIMARY KEY NOT NULL)",
                    "INSERT INTO catch_record_draft VALUES ('d1')",
                ),
            )

        CatchRecordMigrations.MIGRATION_17_18.migrate(db)
        db.execSQL("INSERT INTO notification_history (ownerKey, type, createdAtEpochMillis) VALUES ('o', 'X', 5)")

        db.query("SELECT id, ownerKey, type, createdAtEpochMillis FROM notification_history").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(1, cursor.getInt(0))
            assertEquals("o", cursor.getString(1))
            assertEquals(5, cursor.getInt(3))
        }
        db.query("SELECT COUNT(*) FROM catch_record_draft").use {
            assertTrue(it.moveToFirst())
            assertEquals(1, it.getInt(0))
        }
        db.query("SELECT name FROM sqlite_master WHERE name = 'index_notification_history_ownerKey'").use {
            assertTrue(it.moveToFirst())
        }
        db.close()
    }

    @Test
    fun `ALL contains every migration in ascending version order`() {
        val versions = CatchRecordMigrations.ALL.map { it.startVersion to it.endVersion }

        assertEquals(
            listOf(
                1 to 2,
                2 to 3,
                3 to 4,
                4 to 5,
                5 to 6,
                6 to 7,
                7 to 8,
                8 to 9,
                9 to 10,
                10 to 11,
                11 to 12,
                12 to 13,
                13 to 14,
                14 to 15,
                15 to 16,
                16 to 17,
                17 to 18,
            ),
            versions,
        )
    }
}
