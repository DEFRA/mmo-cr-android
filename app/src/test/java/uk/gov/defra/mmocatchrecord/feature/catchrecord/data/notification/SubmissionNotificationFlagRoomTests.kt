package uk.gov.defra.mmocatchrecord.feature.catchrecord.data.notification

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.Data
import androidx.work.ListenableWorker
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.testing.TestListenableWorkerBuilder
import dagger.Lazy
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import uk.gov.defra.mmocatchrecord.core.session.FakeCurrentUserProvider
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.local.CatchRecordDatabase
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.local.CatchRecordDraftDao
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.local.RoomCatchRecordDraftRepository
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.sync.CatchRecordSyncWorker
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.CatchRecordDraft
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.CatchRecordDraftFactory
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.DmyDate
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.DraftStatus
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.GearUse
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.PortSelection
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.PortSelectionMode
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.SpeciesWeightEntry
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.notification.FakeSubmissionNotifier
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.notification.SubmissionCount
import uk.gov.defra.mmocatchrecord.feature.catchrecord.presentation.wizard.flow.FakeCatchRecordSubmissionRepository
import uk.gov.defra.mmocatchrecord.feature.notifications.domain.FakeNotificationHistoryRepository

/** Room-backed (in-memory) checks of the owed-notification flag lifecycle (ADR 0030). */
@RunWith(RobolectricTestRunner::class)
class SubmissionNotificationFlagRoomTests {
    private lateinit var database: CatchRecordDatabase
    private lateinit var dao: CatchRecordDraftDao
    private lateinit var repository: RoomCatchRecordDraftRepository
    private val currentUser = FakeCurrentUserProvider()
    private val owner = FakeCurrentUserProvider.TEST_OWNER_KEY
    private var idCounter = 0

    @Before
    fun setUp() {
        database =
            Room
                .inMemoryDatabaseBuilder(
                    ApplicationProvider.getApplicationContext(),
                    CatchRecordDatabase::class.java,
                ).allowMainThreadQueries()
                .build()
        dao = database.catchRecordDraftDao()
        repository = RoomCatchRecordDraftRepository(dao = dao, clock = { 1_000L }, currentUserProvider = currentUser)
    }

    @After
    fun tearDown() = database.close()

    private suspend fun seed(status: DraftStatus): CatchRecordDraft {
        val id = "draft-${idCounter++}"
        val started =
            repository
                .startDraft(CatchRecordDraftFactory.newDraft(vesselId = "vessel-$id", id = id, reference = "ref-$id"))
                .getOrThrow()
        return repository.saveDraft(started.copy(status = status)).getOrThrow()
    }

    private suspend fun seedOwed(): String {
        val draft = seed(DraftStatus.Submitted)
        dao.markAwaitingSuccessNotification(draft.id)
        return draft.id
    }

    @Test
    fun `a stale copy saved after the flag was cleared cannot resurrect it`() =
        runTest {
            val pending = seed(DraftStatus.PendingSync)
            val stale = repository.saveSubmittedAwaitingNotification(pending).getOrThrow()
            assertEquals(listOf(pending.id), dao.findAwaitingSuccessNotificationIds(owner))

            dao.clearAwaitingSuccessNotification(listOf(pending.id))
            repository.saveDraft(stale).getOrThrow()

            assertTrue(dao.findAwaitingSuccessNotificationIds(owner).isEmpty())
        }

    @Test
    fun `an ordinary save never sets the flag`() =
        runTest {
            val draft = seed(DraftStatus.Submitted)

            repository.saveDraft(draft).getOrThrow()

            assertTrue(dao.findAwaitingSuccessNotificationIds(owner).isEmpty())
        }

    @Test
    fun `an ordinary save keeps a flag that is still owed`() =
        runTest {
            val id = seedOwed()
            val draft = repository.getDraftById(id).getOrThrow()!!

            repository.saveDraft(draft).getOrThrow()

            assertEquals(listOf(id), dao.findAwaitingSuccessNotificationIds(owner))
        }

    @Test
    fun `saving as submitted marks the row owed in the same write`() =
        runTest {
            val pending = seed(DraftStatus.PendingSync)

            val saved = repository.saveSubmittedAwaitingNotification(pending).getOrThrow()

            assertEquals(DraftStatus.Submitted, saved.status)
            assertEquals(listOf(pending.id), dao.findAwaitingSuccessNotificationIds(owner))
        }

    @Test
    fun `another owner's flagged row is excluded`() =
        runTest {
            val id = seedOwed()
            database.openHelper.writableDatabase.execSQL("UPDATE catch_record_draft SET ownerKey = 'owner-b'")

            assertTrue(dao.findAwaitingSuccessNotificationIds(owner).isEmpty())
            assertEquals(listOf(id), dao.findAwaitingSuccessNotificationIds("owner-b"))
        }

    @Test
    fun `a PendingSync row with the flag set is excluded`() =
        runTest {
            val pending = seed(DraftStatus.PendingSync)
            dao.markAwaitingSuccessNotification(pending.id)

            assertTrue(dao.findAwaitingSuccessNotificationIds(owner).isEmpty())
        }

    @Test
    fun `clearing touches only the given ids`() =
        runTest {
            val first = seedOwed()
            val second = seedOwed()

            dao.clearAwaitingSuccessNotification(listOf(first))

            assertEquals(listOf(second), dao.findAwaitingSuccessNotificationIds(owner))
        }

    @Test
    fun `clearing for an owner clears only that owner's flags`() =
        runTest {
            val mine = seedOwed()
            val other = seedOwed()
            database.openHelper.writableDatabase.execSQL(
                "UPDATE catch_record_draft SET ownerKey = 'owner-b' WHERE id = '$other'",
            )

            dao.clearAwaitingSuccessNotificationForOwner(owner)

            assertTrue(dao.findAwaitingSuccessNotificationIds(owner).isEmpty())
            assertEquals(listOf(other), dao.findAwaitingSuccessNotificationIds("owner-b"))
            assertEquals(false, dao.findAwaitingSuccessNotification(mine))
        }

    @Test
    fun `worker success with the real dispatcher notifies once and leaves the flag cleared`() =
        runTest {
            val pending = completePending(seed(DraftStatus.PendingSync))
            repository.saveDraft(pending).getOrThrow()
            val notifier = FakeSubmissionNotifier()
            val dispatcher =
                RoomSubmissionSuccessNotificationDispatcher(
                    Lazy { dao },
                    currentUser,
                    notifier,
                    FakeNotificationHistoryRepository(),
                )

            val result = worker(pending.id, dispatcher).doWork()
            dispatcher.dispatchPending()

            assertEquals(ListenableWorker.Result.success(), result)
            assertEquals(DraftStatus.Submitted, repository.getDraftById(pending.id).getOrThrow()?.status)
            assertEquals(listOf(SubmissionCount.Single), notifier.shown)
            assertTrue(dao.findAwaitingSuccessNotificationIds(owner).isEmpty())
        }

    private fun worker(
        draftId: String,
        dispatcher: RoomSubmissionSuccessNotificationDispatcher,
    ): CatchRecordSyncWorker {
        val factory =
            object : WorkerFactory() {
                override fun createWorker(
                    appContext: Context,
                    workerClassName: String,
                    workerParameters: WorkerParameters,
                ): ListenableWorker =
                    CatchRecordSyncWorker(
                        appContext,
                        workerParameters,
                        repository,
                        FakeCatchRecordSubmissionRepository(),
                        dao,
                        currentUser,
                        dispatcher,
                    )
            }
        val input = Data.Builder().putString(CatchRecordSyncWorker.KEY_DRAFT_ID, draftId).build()
        return TestListenableWorkerBuilder<CatchRecordSyncWorker>(
            ApplicationProvider.getApplicationContext<Context>(),
            inputData = input,
        ).setWorkerFactory(factory).build()
    }

    private fun completePending(draft: CatchRecordDraft): CatchRecordDraft =
        draft.copy(
            status = DraftStatus.PendingSync,
            isTripToday = true,
            departureDate = DmyDate(1, 1, 2020),
            returnDate = DmyDate(1, 1, 2020),
            departurePort = PortSelection("port-hastings", PortSelectionMode.Favourite),
            returnPort = PortSelection("port-hastings", PortSelectionMode.Favourite),
            gearUses =
                listOf(
                    GearUse(
                        id = "gear-use-1",
                        gearTypeId = "gear-seine-nets",
                        statisticalSubRectangleCode = "38E95",
                        confirmedUsedOnTrip = true,
                        speciesWeights =
                            listOf(
                                SpeciesWeightEntry(
                                    id = "species-1",
                                    speciesId = "species-cod",
                                    confirmedCaught = true,
                                    weightAboveMinimumSizeKg = 1.0,
                                ),
                            ),
                    ),
                ),
            notLandedStraightAway = false,
        )
}
