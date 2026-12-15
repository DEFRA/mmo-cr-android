package uk.gov.defra.mmocatchrecord.feature.catchrecord.data.sync

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.Data
import androidx.work.ListenableWorker
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.testing.TestListenableWorkerBuilder
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import uk.gov.defra.mmocatchrecord.core.session.FakeCurrentUserProvider
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.local.CatchRecordDraftDao
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.submission.remote.CatchRecordHttpException
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.submission.remote.CatchRecordUnauthorizedException
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.CatchRecordDraft
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.CatchRecordDraftRepository
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.CatchRecordDraftValidation
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.CatchRecordSubmissionRepository
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.DmyDate
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.DraftStatus
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.GearUse
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.PortSelection
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.PortSelectionMode
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.SpeciesWeightEntry
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.SubmissionFailureReason
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.notification.FakeSubmissionSuccessNotificationDispatcher
import uk.gov.defra.mmocatchrecord.feature.catchrecord.presentation.wizard.flow.FakeCatchRecordDraftRepository
import uk.gov.defra.mmocatchrecord.feature.catchrecord.presentation.wizard.flow.FakeCatchRecordSubmissionRepository
import java.io.IOException

/**
 * Unit tests for [CatchRecordSyncWorker] using `androidx.work:work-testing`'s [TestListenableWorkerBuilder]
 * (see ADR 0009) — a custom [WorkerFactory] wires the fake repositories in place of Hilt's real
 * `@AssistedInject` factory, since only [CatchRecordSyncWorker.doWork]'s logic is under test here, not the
 * Hilt-Work wiring itself.
 */
@RunWith(RobolectricTestRunner::class)
class CatchRecordSyncWorkerTests {
    private val draftRepository = FakeCatchRecordDraftRepository()
    private val draftDao = mock<CatchRecordDraftDao>()
    private val currentUser = FakeCurrentUserProvider()
    private val dispatcher = FakeSubmissionSuccessNotificationDispatcher()

    /**
     * Starts a fresh draft for "vessel-1", forces it to [DraftStatus.PendingSync], and persists it —
     * populated as a [CatchRecordDraftValidation]-complete draft (trip timing, ports, one confirmed gear
     * use with a stat rectangle and a confirmed species, not-landed decision answered) since
     * [CatchRecordSyncWorker.doWork] re-validates completeness before every retry attempt.
     */
    private fun pendingDraft(id: String = "draft-1"): CatchRecordDraft =
        runBlocking {
            val started = draftRepository.startDraft("vessel-1").getOrThrow()
            val pending =
                started.copy(
                    id = id,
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
            whenever(draftDao.findOwnerKey(id)).thenReturn(FakeCurrentUserProvider.TEST_OWNER_KEY)
            draftRepository.saveDraft(pending).getOrThrow()
        }

    private fun buildWorker(
        submissionRepository: CatchRecordSubmissionRepository,
        draftId: String?,
        runAttemptCount: Int = 0,
        priorAttempts: Int = 0,
    ): CatchRecordSyncWorker {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val inputData =
            if (draftId != null) {
                Data
                    .Builder()
                    .putString(CatchRecordSyncWorker.KEY_DRAFT_ID, draftId)
                    .putInt(CatchRecordSyncWorker.KEY_PRIOR_ATTEMPTS, priorAttempts)
                    .build()
            } else {
                Data.EMPTY
            }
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
                        draftRepository,
                        submissionRepository,
                        draftDao,
                        currentUser,
                        dispatcher,
                    )
            }
        return TestListenableWorkerBuilder<CatchRecordSyncWorker>(context, inputData = inputData)
            .setWorkerFactory(factory)
            .setRunAttemptCount(runAttemptCount)
            .build()
    }

    @Test
    fun `missing draft id input fails without attempting a submission`() =
        runTest {
            val submissionRepository = FakeCatchRecordSubmissionRepository()
            val worker = buildWorker(submissionRepository, draftId = null)

            val result = worker.doWork()

            assertEquals(ListenableWorker.Result.failure(), result)
            assertEquals(0, submissionRepository.submittedDrafts.size)
        }

    @Test
    fun `unknown draft id fails without attempting a submission`() =
        runTest {
            val submissionRepository = FakeCatchRecordSubmissionRepository()
            val worker = buildWorker(submissionRepository, draftId = "unknown-draft")

            val result = worker.doWork()

            assertEquals(ListenableWorker.Result.failure(), result)
            assertEquals(0, submissionRepository.submittedDrafts.size)
        }

    @Test
    fun `a draft no longer pending sync succeeds without re-submitting`() =
        runTest {
            val draft = pendingDraft()
            draftRepository.saveDraft(draft.copy(status = DraftStatus.Submitted)).getOrThrow()
            val submissionRepository = FakeCatchRecordSubmissionRepository()
            val worker = buildWorker(submissionRepository, draftId = draft.id)

            val result = worker.doWork()

            assertEquals(ListenableWorker.Result.success(), result)
            assertEquals(0, submissionRepository.submittedDrafts.size)
        }

    @Test
    fun `a draft owned by another user is not submitted and stays PendingSync`() =
        runTest {
            val draft = pendingDraft()
            whenever(draftDao.findOwnerKey(draft.id)).thenReturn("owner-b")
            val submissionRepository = FakeCatchRecordSubmissionRepository(shouldSucceed = true)

            val result = buildWorker(submissionRepository, draftId = draft.id).doWork()

            assertEquals(ListenableWorker.Result.success(), result)
            assertEquals(0, submissionRepository.submittedDrafts.size)
            assertEquals(DraftStatus.PendingSync, draftRepository.getDraftById(draft.id).getOrThrow()?.status)
        }

    @Test
    fun `an ownerless draft is retried and never submitted before the legacy claim`() =
        runTest {
            val draft = pendingDraft()
            whenever(draftDao.findOwnerKey(draft.id)).thenReturn(null)
            val submissionRepository = FakeCatchRecordSubmissionRepository(shouldSucceed = true)

            val result = buildWorker(submissionRepository, draftId = draft.id).doWork()

            assertEquals(ListenableWorker.Result.retry(), result)
            assertEquals(0, submissionRepository.submittedDrafts.size)
        }

    @Test
    fun `an ownerless draft stops retrying at the attempt cap and is left for the sweep`() =
        runTest {
            val draft = pendingDraft()
            whenever(draftDao.findOwnerKey(draft.id)).thenReturn(null)
            val submissionRepository = FakeCatchRecordSubmissionRepository(shouldSucceed = true)

            val result =
                buildWorker(
                    submissionRepository,
                    draftId = draft.id,
                    runAttemptCount = CatchRecordSyncWorker.MAX_ATTEMPTS,
                ).doWork()

            assertEquals(ListenableWorker.Result.success(), result)
            assertEquals(0, submissionRepository.submittedDrafts.size)
        }

    @Test
    fun `an owned draft retries without submitting while nobody is signed in`() =
        runTest {
            val draft = pendingDraft()
            whenever(draftDao.findOwnerKey(draft.id)).thenReturn(FakeCurrentUserProvider.TEST_OWNER_KEY)
            currentUser.ownerKey = null
            val submissionRepository = FakeCatchRecordSubmissionRepository(shouldSucceed = true)

            val result = buildWorker(submissionRepository, draftId = draft.id).doWork()

            assertEquals(ListenableWorker.Result.retry(), result)
            assertEquals(0, submissionRepository.submittedDrafts.size)
        }

    @Test
    fun `a signed-out owned draft stops retrying at the attempt cap and stays PendingSync`() =
        runTest {
            val draft = pendingDraft()
            whenever(draftDao.findOwnerKey(draft.id)).thenReturn(FakeCurrentUserProvider.TEST_OWNER_KEY)
            currentUser.ownerKey = null
            val submissionRepository = FakeCatchRecordSubmissionRepository(shouldSucceed = true)

            val result =
                buildWorker(
                    submissionRepository,
                    draftId = draft.id,
                    runAttemptCount = CatchRecordSyncWorker.MAX_ATTEMPTS,
                ).doWork()

            assertEquals(ListenableWorker.Result.success(), result)
            assertEquals(0, submissionRepository.submittedDrafts.size)
        }

    @Test
    fun `a draft owned by the current user is submitted`() =
        runTest {
            val draft = pendingDraft()
            whenever(draftDao.findOwnerKey(draft.id)).thenReturn(FakeCurrentUserProvider.TEST_OWNER_KEY)
            val submissionRepository = FakeCatchRecordSubmissionRepository(shouldSucceed = true)

            val result = buildWorker(submissionRepository, draftId = draft.id).doWork()

            assertEquals(ListenableWorker.Result.success(), result)
            assertEquals(1, submissionRepository.submittedDrafts.size)
        }

    @Test
    fun `successful submission updates the draft status to Submitted and succeeds`() =
        runTest {
            val draft = pendingDraft()
            val submissionRepository = FakeCatchRecordSubmissionRepository(shouldSucceed = true)
            val worker = buildWorker(submissionRepository, draftId = draft.id)

            val result = worker.doWork()

            assertEquals(ListenableWorker.Result.success(), result)
            assertEquals(1, submissionRepository.submittedDrafts.size)
            val updated = draftRepository.getDraftById(draft.id).getOrThrow()
            assertEquals(DraftStatus.Submitted, updated?.status)
        }

    @Test
    fun `AC3 successful submission stamps submittedAt and syncedAt, not just status`() =
        runTest {
            val draft = pendingDraft()
            val submissionRepository = FakeCatchRecordSubmissionRepository(shouldSucceed = true)
            val worker = buildWorker(submissionRepository, draftId = draft.id)

            val result = worker.doWork()

            assertEquals(ListenableWorker.Result.success(), result)
            val updated = draftRepository.getDraftById(draft.id).getOrThrow()
            assertEquals(DraftStatus.Submitted, updated?.status)
            assertNotNull(updated?.submittedAtEpochMillis)
            assertNotNull(updated?.syncedAtEpochMillis)
        }

    @Test
    fun `a draft failing submission validation fails without retrying`() =
        runTest {
            val draft = pendingDraft().copy(gearUses = emptyList())
            draftRepository.saveDraft(draft).getOrThrow()
            val submissionRepository = FakeCatchRecordSubmissionRepository(shouldSucceed = true)
            val worker = buildWorker(submissionRepository, draftId = draft.id)

            val result = worker.doWork()

            assertEquals(ListenableWorker.Result.failure(), result)
            assertEquals(0, submissionRepository.submittedDrafts.size)
        }

    @Test
    fun `a draft with a species needing review fails terminally without a network call`() =
        runTest {
            val base = pendingDraft()
            val flagged =
                base.copy(
                    gearUses =
                        base.gearUses.map { gear ->
                            gear.copy(speciesWeights = gear.speciesWeights.map { it.copy(needsReview = true) })
                        },
                )
            draftRepository.saveDraft(flagged).getOrThrow()
            val submissionRepository = FakeCatchRecordSubmissionRepository(shouldSucceed = true)
            val worker = buildWorker(submissionRepository, draftId = flagged.id)

            val result = worker.doWork()

            assertEquals(ListenableWorker.Result.failure(), result)
            assertEquals(0, submissionRepository.submittedDrafts.size)
        }

    @Test
    fun `a transient (IOException) failure requests a retry and leaves the draft pending sync`() =
        runTest {
            val draft = pendingDraft()
            val submissionRepository =
                FakeCatchRecordSubmissionRepository(shouldSucceed = false, failure = IOException("offline"))
            val worker = buildWorker(submissionRepository, draftId = draft.id)

            val result = worker.doWork()

            assertEquals(ListenableWorker.Result.retry(), result)
            val updated = draftRepository.getDraftById(draft.id).getOrThrow()
            assertEquals(DraftStatus.PendingSync, updated?.status)
        }

    @Test
    fun `a terminal (403) failure fails and persists SubmissionFailed with its reason`() =
        runTest {
            val draft = pendingDraft()
            val forbidden =
                CatchRecordHttpException(
                    operation = "submit",
                    httpStatusCode = HTTP_FORBIDDEN,
                    serverCode = null,
                    correlationId = null,
                    retryable = false,
                )
            val submissionRepository = FakeCatchRecordSubmissionRepository(shouldSucceed = false, failure = forbidden)
            val worker = buildWorker(submissionRepository, draftId = draft.id)

            val result = worker.doWork()

            assertEquals(ListenableWorker.Result.failure(), result)
            val updated = draftRepository.getDraftById(draft.id).getOrThrow()
            assertEquals(DraftStatus.SubmissionFailed, updated?.status)
            assertEquals(SubmissionFailureReason.NotAuthorisedForVessel.name, updated?.submissionFailureReason)
        }

    @Test
    fun `carried attempts count towards the transient cap`() =
        runTest {
            val draft = pendingDraft()
            val submissionRepository =
                FakeCatchRecordSubmissionRepository(shouldSucceed = false, failure = IOException("offline"))
            val worker =
                buildWorker(
                    submissionRepository,
                    draftId = draft.id,
                    runAttemptCount = 1,
                    priorAttempts = MAX_ATTEMPTS_CAP - 1,
                )

            assertEquals(ListenableWorker.Result.failure(), worker.doWork())
            val updated = draftRepository.getDraftById(draft.id).getOrThrow()
            assertEquals(SubmissionFailureReason.RetryLimitReached.name, updated?.submissionFailureReason)
        }

    @Test
    fun `carried attempts below the cap still retry`() =
        runTest {
            val draft = pendingDraft()
            val submissionRepository =
                FakeCatchRecordSubmissionRepository(shouldSucceed = false, failure = IOException("offline"))
            val worker =
                buildWorker(
                    submissionRepository,
                    draftId = draft.id,
                    runAttemptCount = 1,
                    priorAttempts = MAX_ATTEMPTS_CAP - 2,
                )

            assertEquals(ListenableWorker.Result.retry(), worker.doWork())
        }

    @Test
    fun `carried attempts count towards the no-owner cap`() =
        runTest {
            val draft = pendingDraft()
            whenever(draftDao.findOwnerKey(draft.id)).thenReturn(null)
            val submissionRepository = FakeCatchRecordSubmissionRepository(shouldSucceed = true)

            val worker =
                buildWorker(
                    submissionRepository,
                    draftId = draft.id,
                    runAttemptCount = 2,
                    priorAttempts = MAX_ATTEMPTS_CAP - 2,
                )

            assertEquals(ListenableWorker.Result.success(), worker.doWork())
        }

    @Test
    fun `runAttemptCount at the cap turns a still-transient failure terminal`() =
        runTest {
            val draft = pendingDraft()
            val submissionRepository =
                FakeCatchRecordSubmissionRepository(shouldSucceed = false, failure = IOException("offline"))
            val worker = buildWorker(submissionRepository, draftId = draft.id, runAttemptCount = MAX_ATTEMPTS_CAP)

            val result = worker.doWork()

            assertEquals(ListenableWorker.Result.failure(), result)
            val updated = draftRepository.getDraftById(draft.id).getOrThrow()
            assertEquals(DraftStatus.SubmissionFailed, updated?.status)
            assertEquals(SubmissionFailureReason.RetryLimitReached.name, updated?.submissionFailureReason)
        }

    @Test
    fun `a 401 retries once silently, then fails terminally as NeedsSignIn`() =
        runTest {
            val draft = pendingDraft()
            val submissionRepository =
                FakeCatchRecordSubmissionRepository(
                    shouldSucceed = false,
                    failure = CatchRecordUnauthorizedException(operation = "submit", correlationId = null),
                )
            val worker = buildWorker(submissionRepository, draftId = draft.id)

            val result = worker.doWork()

            assertEquals(ListenableWorker.Result.failure(), result)
            // Two submit() attempts: the original call plus the one silent-refresh retry (ADR 0026).
            assertEquals(2, submissionRepository.submittedDrafts.size)
            val updated = draftRepository.getDraftById(draft.id).getOrThrow()
            assertEquals(DraftStatus.SubmissionFailed, updated?.status)
            assertEquals(SubmissionFailureReason.NeedsSignIn.name, updated?.submissionFailureReason)
        }

    @Test
    fun `success marks the notification owed and dispatches exactly once`() =
        runTest {
            val draft = pendingDraft()

            val result = buildWorker(FakeCatchRecordSubmissionRepository(), draftId = draft.id).doWork()

            assertEquals(ListenableWorker.Result.success(), result)
            val updated = draftRepository.getDraftById(draft.id).getOrThrow()
            assertEquals(DraftStatus.Submitted, updated?.status)
            assertEquals(setOf(draft.id), draftRepository.awaitingNotificationIds)
            assertEquals(1, dispatcher.calls)
        }

    @Test
    fun `a transient failure neither sets the flag nor dispatches`() =
        runTest {
            val draft = pendingDraft()
            val repo = FakeCatchRecordSubmissionRepository(shouldSucceed = false, failure = IOException("offline"))

            val result = buildWorker(repo, draftId = draft.id).doWork()

            assertEquals(ListenableWorker.Result.retry(), result)
            assertEquals(emptySet<String>(), draftRepository.awaitingNotificationIds)
            assertEquals(0, dispatcher.calls)
        }

    @Test
    fun `a terminal failure never dispatches`() =
        runTest {
            val draft = pendingDraft()
            val forbidden = CatchRecordHttpException("submit", HTTP_FORBIDDEN, null, null, false)
            val repo = FakeCatchRecordSubmissionRepository(shouldSucceed = false, failure = forbidden)

            buildWorker(repo, draftId = draft.id).doWork()

            assertEquals(0, dispatcher.calls)
        }

    @Test
    fun `a failed Submitted save retries without dispatching`() =
        runTest {
            val draft = pendingDraft()
            val flaky = FailOnStatusDraftRepository(draftRepository, DraftStatus.Submitted)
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
                            flaky,
                            FakeCatchRecordSubmissionRepository(),
                            draftDao,
                            currentUser,
                            dispatcher,
                        )
                }
            val inputData = Data.Builder().putString(CatchRecordSyncWorker.KEY_DRAFT_ID, draft.id).build()
            val worker =
                TestListenableWorkerBuilder<CatchRecordSyncWorker>(
                    ApplicationProvider.getApplicationContext<Context>(),
                    inputData = inputData,
                ).setWorkerFactory(factory).build()

            assertEquals(ListenableWorker.Result.retry(), worker.doWork())
            assertEquals(0, dispatcher.calls)
        }

    @Test
    fun `a rerun on an already Submitted draft dispatches without re-submitting`() =
        runTest {
            val draft = pendingDraft()
            draftRepository.saveDraft(draft.copy(status = DraftStatus.Submitted)).getOrThrow()
            val repo = FakeCatchRecordSubmissionRepository()

            val result = buildWorker(repo, draftId = draft.id).doWork()

            assertEquals(ListenableWorker.Result.success(), result)
            assertEquals(0, repo.submittedDrafts.size)
            assertEquals(1, dispatcher.calls)
        }

    @Test
    fun `another user's draft never dispatches`() =
        runTest {
            val draft = pendingDraft()
            whenever(draftDao.findOwnerKey(draft.id)).thenReturn("owner-b")

            buildWorker(FakeCatchRecordSubmissionRepository(), draftId = draft.id).doWork()

            assertEquals(0, dispatcher.calls)
        }

    @Test
    fun `an ownerless draft never dispatches`() =
        runTest {
            val draft = pendingDraft()
            whenever(draftDao.findOwnerKey(draft.id)).thenReturn(null)

            buildWorker(FakeCatchRecordSubmissionRepository(), draftId = draft.id).doWork()

            assertEquals(0, dispatcher.calls)
        }

    @Test
    fun `a 401 followed by a successful token retry dispatches once`() =
        runTest {
            val draft = pendingDraft()
            val unauthorized = CatchRecordUnauthorizedException(operation = "submit", correlationId = null)
            val repo = FailThenSucceedSubmissionRepository(unauthorized)

            val result = buildWorker(repo, draftId = draft.id).doWork()

            assertEquals(ListenableWorker.Result.success(), result)
            assertEquals(2, repo.attempts)
            assertEquals(1, dispatcher.calls)
        }

    @Test
    fun `S6 a saveDraft failure while persisting the terminal state requests a retry, not a dropped failure`() =
        runTest {
            val draft = pendingDraft()
            val flakyRepository = FailOnStatusDraftRepository(draftRepository, DraftStatus.SubmissionFailed)
            val forbidden =
                CatchRecordHttpException(
                    operation = "submit",
                    httpStatusCode = HTTP_FORBIDDEN,
                    serverCode = null,
                    correlationId = null,
                    retryable = false,
                )
            val submissionRepository = FakeCatchRecordSubmissionRepository(shouldSucceed = false, failure = forbidden)
            val context = ApplicationProvider.getApplicationContext<Context>()
            val inputData = Data.Builder().putString(CatchRecordSyncWorker.KEY_DRAFT_ID, draft.id).build()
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
                            flakyRepository,
                            submissionRepository,
                            draftDao,
                            currentUser,
                            dispatcher,
                        )
                }
            val worker =
                TestListenableWorkerBuilder<CatchRecordSyncWorker>(context, inputData = inputData)
                    .setWorkerFactory(factory)
                    .build()

            val result = worker.doWork()

            assertEquals(ListenableWorker.Result.retry(), result)
        }

    @Test
    fun `B1 a successful submission retains progress persisted during submit, not just status`() =
        runTest {
            val draft = pendingDraft()
            val submissionRepository =
                FakeCatchRecordSubmissionRepository(
                    shouldSucceed = true,
                    onSubmit = { current ->
                        draftRepository
                            .saveDraft(current.copy(serverCatchRecordId = "cr-1", submissionStep = "submitted"))
                            .getOrThrow()
                    },
                )
            val worker = buildWorker(submissionRepository, draftId = draft.id)

            val result = worker.doWork()

            assertEquals(ListenableWorker.Result.success(), result)
            val updated = draftRepository.getDraftById(draft.id).getOrThrow()
            assertEquals(DraftStatus.Submitted, updated?.status)
            assertEquals("cr-1", updated?.serverCatchRecordId)
            assertEquals("submitted", updated?.submissionStep)
        }

    /** Re-review finding #1: a reload *exception* during failure handling must retry, never fall back to
     *  the stale pre-submit [draft] (which would wipe already-persisted progress on the next write). */
    @Test
    fun `B1 a reload exception while handling a failure requests a retry, not a stale-draft write`() =
        runTest {
            val draft = pendingDraft()
            val forbidden =
                CatchRecordHttpException(
                    operation = "submit",
                    httpStatusCode = HTTP_FORBIDDEN,
                    serverCode = null,
                    correlationId = null,
                    retryable = false,
                )
            val submissionRepository = FakeCatchRecordSubmissionRepository(shouldSucceed = false, failure = forbidden)
            val flakyRepository = FailReloadDraftRepository(draftRepository)
            val context = ApplicationProvider.getApplicationContext<Context>()
            val inputData = Data.Builder().putString(CatchRecordSyncWorker.KEY_DRAFT_ID, draft.id).build()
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
                            flakyRepository,
                            submissionRepository,
                            draftDao,
                            currentUser,
                            dispatcher,
                        )
                }
            val worker =
                TestListenableWorkerBuilder<CatchRecordSyncWorker>(context, inputData = inputData)
                    .setWorkerFactory(factory)
                    .build()

            val result = worker.doWork()

            assertEquals(ListenableWorker.Result.retry(), result)
            val updated = draftRepository.getDraftById(draft.id).getOrThrow()
            assertEquals(DraftStatus.PendingSync, updated?.status)
        }

    /** Re-review finding #1: a reload that finds the row gone must fail terminally — nothing to update. */
    @Test
    fun `B1 a reload returning no row while handling a failure fails without a stale-draft write`() =
        runTest {
            val draft = pendingDraft()
            val forbidden =
                CatchRecordHttpException(
                    operation = "submit",
                    httpStatusCode = HTTP_FORBIDDEN,
                    serverCode = null,
                    correlationId = null,
                    retryable = false,
                )
            val submissionRepository =
                FakeCatchRecordSubmissionRepository(
                    shouldSucceed = false,
                    failure = forbidden,
                    onSubmit = { current -> draftRepository.deleteDraft(current.id).getOrThrow().let { current } },
                )
            val worker = buildWorker(submissionRepository, draftId = draft.id)

            val result = worker.doWork()

            assertEquals(ListenableWorker.Result.failure(), result)
            assertNull(draftRepository.getDraftById(draft.id).getOrThrow())
        }

    @Test
    fun `B1 a terminal failure persists the latest reloaded draft, not a stale in-memory snapshot`() =
        runTest {
            val draft = pendingDraft()
            val forbidden =
                CatchRecordHttpException(
                    operation = "submit",
                    httpStatusCode = HTTP_FORBIDDEN,
                    serverCode = null,
                    correlationId = null,
                    retryable = false,
                )
            // Simulates RealCatchRecordSubmissionRepository persisting progress before an overall failure
            // (ADR 0026) — the worker must base its terminal write on this row, not the stale instance.
            val submissionRepository =
                FakeCatchRecordSubmissionRepository(
                    shouldSucceed = false,
                    failure = forbidden,
                    onSubmit = { current ->
                        draftRepository.saveDraft(current.copy(serverCatchRecordId = "cr-progressed")).getOrThrow()
                    },
                )
            val worker = buildWorker(submissionRepository, draftId = draft.id)

            val result = worker.doWork()

            assertEquals(ListenableWorker.Result.failure(), result)
            val updated = draftRepository.getDraftById(draft.id).getOrThrow()
            assertEquals("cr-progressed", updated?.serverCatchRecordId)
            assertEquals(DraftStatus.SubmissionFailed, updated?.status)
        }
}

private const val HTTP_FORBIDDEN = 403
private const val MAX_ATTEMPTS_CAP = CatchRecordSyncWorker.MAX_ATTEMPTS

/** S6 test support: fails only the [saveDraft] call that would persist [failOnStatus], else delegates. */
private class FailOnStatusDraftRepository(
    private val delegate: FakeCatchRecordDraftRepository,
    private val failOnStatus: DraftStatus,
) : CatchRecordDraftRepository by delegate {
    override suspend fun saveDraft(draft: CatchRecordDraft): Result<CatchRecordDraft> =
        if (draft.status == failOnStatus) {
            Result.failure(java.io.IOException("Simulated disk failure"))
        } else {
            delegate.saveDraft(draft)
        }

    override suspend fun saveSubmittedAwaitingNotification(draft: CatchRecordDraft): Result<CatchRecordDraft> =
        if (failOnStatus == DraftStatus.Submitted) {
            Result.failure(java.io.IOException("Simulated disk failure"))
        } else {
            delegate.saveSubmittedAwaitingNotification(draft)
        }
}

/** B1 test support: the worker's own initial lookup succeeds, but every reload after that (i.e. the
 *  failure-handling reload under test) fails, so a stale-fallback regression would be caught. */
private class FailReloadDraftRepository(
    private val delegate: FakeCatchRecordDraftRepository,
) : CatchRecordDraftRepository by delegate {
    private var callCount = 0

    override suspend fun getDraftById(draftId: String): Result<CatchRecordDraft?> {
        callCount++
        return if (callCount > 1) {
            Result.failure(java.io.IOException("Simulated reload failure"))
        } else {
            delegate.getDraftById(draftId)
        }
    }
}

/** Fails the first submit with [failure], then succeeds. */
private class FailThenSucceedSubmissionRepository(
    private val failure: Throwable,
) : CatchRecordSubmissionRepository {
    var attempts = 0
        private set

    override suspend fun submit(draft: CatchRecordDraft): Result<CatchRecordDraft> =
        if (attempts++ == 0) Result.failure(failure) else Result.success(draft)
}
