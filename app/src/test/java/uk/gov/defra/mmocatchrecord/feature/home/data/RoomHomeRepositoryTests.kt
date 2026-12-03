package uk.gov.defra.mmocatchrecord.feature.home.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.cash.turbine.test
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import uk.gov.defra.mmocatchrecord.common.design.RecordStatusTag
import uk.gov.defra.mmocatchrecord.core.session.FakeCurrentUserProvider
import uk.gov.defra.mmocatchrecord.core.session.NoSignedInUserException
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.local.CatchRecordDatabase
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.local.FakeLegacyDraftClaimStore
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.local.LegacyDraftClaimer
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.local.RemoteCatchRecordSummaryEntity
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.local.RoomCatchRecordDraftRepository
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.CatchRecordDraftFactory
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.referencedata.ReferenceDataRepository
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.referencedata.Vessel
import uk.gov.defra.mmocatchrecord.feature.catchrecord.presentation.wizard.flow.FakeReferenceDataRepository
import java.util.concurrent.Executor

/** Delegates to [delegate] except [getVessels], which always fails (drives the empty-lookup fallback). */
private class FailingVesselsReferenceDataRepository(
    private val delegate: ReferenceDataRepository = FakeReferenceDataRepository(),
) : ReferenceDataRepository by delegate {
    override suspend fun getVessels(): Result<List<Vessel>> =
        Result.failure(java.io.IOException("Simulated reference-data failure"))
}

/** Real in-memory Room: owner scoping, legacy claim, vessel-name resolution and the remote merge. */
@RunWith(RobolectricTestRunner::class)
class RoomHomeRepositoryTests {
    private lateinit var database: CatchRecordDatabase
    private lateinit var draftRepository: RoomCatchRecordDraftRepository
    private val currentUser = FakeCurrentUserProvider()
    private val claimStore = FakeLegacyDraftClaimStore()
    private var idCounter = 0

    @Before
    fun setUp() {
        val sameThread = Executor { it.run() }
        database =
            Room
                .inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), CatchRecordDatabase::class.java)
                .allowMainThreadQueries()
                .setQueryExecutor(sameThread)
                .setTransactionExecutor(sameThread)
                .build()
        draftRepository = RoomCatchRecordDraftRepository(database.catchRecordDraftDao(), { 1_000L }, currentUser)
    }

    @After
    fun tearDown() {
        database.close()
    }

    private fun repository(referenceData: ReferenceDataRepository = FakeReferenceDataRepository()) =
        RoomHomeRepository(
            database.catchRecordDraftDao(),
            database.remoteCatchRecordDao(),
            referenceData,
            currentUser,
            LegacyDraftClaimer({ database.catchRecordDraftDao() }, claimStore),
        )

    private suspend fun startDraft(vesselId: String) {
        val id = "draft-${idCounter++}"
        draftRepository.startDraft(
            CatchRecordDraftFactory.newDraft(vesselId = vesselId, id = id, reference = "ref-$id"),
        )
    }

    private fun remote(
        serverId: String,
        owner: String = FakeCurrentUserProvider.TEST_OWNER_KEY,
        reference: String = "ref-$serverId",
        status: String = "SUBMITTED",
    ) = RemoteCatchRecordSummaryEntity(
        serverId = serverId,
        ownerKey = owner,
        catchRecordReference = reference,
        status = status,
        displayStatus = status,
        version = 1,
        vesselId = "vessel-achilles",
        vesselNameSnapshot = "ACHILLES",
        dateStarted = "2025-03-01",
        dateEnded = "2025-03-04",
        submittedAtEpochMillis = 5_000L,
        completedAtEpochMillis = null,
        updatedAtEpochMillis = 5_000L,
        lastPulledAtEpochMillis = 6_000L,
    )

    @Test
    fun `resolves a known vesselId to its reference-data display name`() =
        runTest {
            startDraft("vessel-achilles")

            val summary = repository().observeSummary().first()

            assertEquals("ACHILLES", summary.catchRecords.single().vesselName)
            assertEquals("vessel-achilles", summary.catchRecords.single().vesselId)
        }

    @Test
    fun `falls back to the raw vesselId when it has no matching reference-data vessel`() =
        runTest {
            startDraft("vessel-unknown")

            assertEquals(
                "vessel-unknown",
                repository()
                    .observeSummary()
                    .first()
                    .catchRecords
                    .single()
                    .vesselName,
            )
        }

    @Test
    fun `falls back to raw vessel ids when reference data fails to load`() =
        runTest {
            startDraft("vessel-achilles")

            val summary = repository(FailingVesselsReferenceDataRepository()).observeSummary().first()

            assertEquals("vessel-achilles", summary.catchRecords.single().vesselName)
        }

    @Test
    fun `another user's drafts and remote rows are never shown`() =
        runTest {
            startDraft("vessel-achilles")
            database.remoteCatchRecordDao().upsertAll(listOf(remote("s1", owner = "owner-b")))
            currentUser.ownerKey = "owner-b"

            val rows = repository().observeSummary().first().catchRecords

            assertEquals(listOf("remote_s1"), rows.map { it.id })
        }

    @Test
    fun `nobody signed in surfaces an error rather than an empty list`() =
        runTest {
            startDraft("vessel-achilles")
            currentUser.ownerKey = null

            repository().observeSummary().test {
                assertTrue(awaitError() is NoSignedInUserException)
            }
        }

    @Test
    fun `the legacy claim happens once so later ownerless rows are never claimed`() =
        runTest {
            startDraft("vessel-achilles")
            repository().observeSummary().first()
            assertTrue(claimStore.claimed)
            database.openHelper.writableDatabase.execSQL("UPDATE catch_record_draft SET ownerKey = NULL")

            assertTrue(
                repository()
                    .observeSummary()
                    .first()
                    .catchRecords
                    .isEmpty(),
            )
        }

    @Test
    fun `a legacy ownerless draft is claimed by the first signed-in user`() =
        runTest {
            startDraft("vessel-achilles")
            database.openHelper.writableDatabase.execSQL("UPDATE catch_record_draft SET ownerKey = NULL")

            assertEquals(
                1,
                repository()
                    .observeSummary()
                    .first()
                    .catchRecords.size,
            )
            currentUser.ownerKey = "owner-b"
            assertTrue(
                repository()
                    .observeSummary()
                    .first()
                    .catchRecords
                    .isEmpty(),
            )
        }

    @Test
    fun `server-only records are merged in as non-resumable Submitted rows`() =
        runTest {
            database.remoteCatchRecordDao().upsertAll(listOf(remote("s1"), remote("s2", status = "OTHER")))

            val row =
                repository()
                    .observeSummary()
                    .first()
                    .catchRecords
                    .single()

            assertTrue(row.isRemoteOnly)
            assertEquals(RecordStatusTag.Submitted, row.status)
            assertEquals("ACHILLES", row.vesselName)
            assertEquals(4, row.tripEndDate?.day)
        }

    @Test
    fun `emits again when remote rows arrive`() =
        runTest {
            startDraft("vessel-achilles")

            repository().observeSummary().test {
                assertEquals(1, awaitItem().catchRecords.size)
                database.remoteCatchRecordDao().upsertAll(listOf(remote("s1")))
                val second = awaitItem().catchRecords
                assertEquals(2, second.size)
                assertFalse(second.all { it.isRemoteOnly })
                cancel()
            }
        }
}
