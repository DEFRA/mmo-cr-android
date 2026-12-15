package uk.gov.defra.mmocatchrecord.feature.catchrecord.data.sync

import android.net.NetworkCapabilities
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.ExistingWorkPolicy
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.WorkManagerTestInitHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.sync.WorkManagerCatchRecordSyncScheduler.Companion.retryPolicy
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.sync.WorkManagerCatchRecordSyncScheduler.Companion.uniqueWorkName

/**
 * Pins the [ExistingWorkPolicy.KEEP] duplicate-submission guard (ADR 0009 Phase C) and the unique-work
 * shape WorkManager actually enqueues, via `work-testing`'s synchronous executor.
 */
@RunWith(RobolectricTestRunner::class)
class WorkManagerCatchRecordSyncSchedulerTests {
    private lateinit var workManager: WorkManager
    private lateinit var scheduler: WorkManagerCatchRecordSyncScheduler

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val config = Configuration.Builder().build()
        WorkManagerTestInitHelper.initializeTestWorkManager(context, config)
        workManager = WorkManager.getInstance(context)
        scheduler = WorkManagerCatchRecordSyncScheduler(context)
    }

    @Test
    fun `scheduleSync enqueues unique work named catch-record-sync-id with KEEP`() {
        scheduler.scheduleSync("draft-1")

        val infos = workManager.getWorkInfosForUniqueWork(uniqueWorkName("draft-1")).get()
        assertEquals(1, infos.size)
        assertEquals(WorkInfo.State.ENQUEUED, infos.single().state)
    }

    @Test
    @Config(sdk = [27])
    fun `scheduleSync requires a CONNECTED network constraint`() {
        scheduler.scheduleSync("draft-2")

        val info = workManager.getWorkInfosForUniqueWork(uniqueWorkName("draft-2")).get().single()
        assertEquals(androidx.work.NetworkType.CONNECTED, info.constraints.requiredNetworkType)
    }

    @Test
    fun `re-scheduling while already enqueued does not replace the existing request (KEEP)`() {
        scheduler.scheduleSync("draft-3")
        val firstId =
            workManager
                .getWorkInfosForUniqueWork(uniqueWorkName("draft-3"))
                .get()
                .single()
                .id

        scheduler.scheduleSync("draft-3")

        val infos = workManager.getWorkInfosForUniqueWork(uniqueWorkName("draft-3")).get()
        assertEquals(1, infos.size)
        assertEquals(firstId, infos.single().id)
        assertTrue(
            "KEEP must not cancel/replace an in-flight request",
            infos
                .single()
                .state.isFinished
                .not(),
        )
    }

    /** ADR 0018: a vessel can hold several drafts, so unique work must key on draft id, not vessel. */
    @Test
    fun `two drafts for the same vessel enqueue independent unique work`() {
        scheduler.scheduleSync("draft-4a")
        scheduler.scheduleSync("draft-4b")

        val first = workManager.getWorkInfosForUniqueWork(uniqueWorkName("draft-4a")).get().single()
        val second = workManager.getWorkInfosForUniqueWork(uniqueWorkName("draft-4b")).get().single()
        assertNotEquals(uniqueWorkName("draft-4a"), uniqueWorkName("draft-4b"))
        assertNotEquals(first.id, second.id)
        assertEquals(WorkInfo.State.ENQUEUED, first.state)
        assertEquals(WorkInfo.State.ENQUEUED, second.state)
    }

    @Test
    @Config(sdk = [28])
    fun `on API 28+ the work requires a validated internet network request`() {
        scheduler.scheduleSync("draft-5")

        val info = workManager.getWorkInfosForUniqueWork(uniqueWorkName("draft-5")).get().single()
        val request = requireNotNull(info.constraints.requiredNetworkRequest)
        assertTrue(request.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET))
        assertTrue(request.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED))
    }

    @Test
    fun `retryNow replaces work that is waiting so backoff is skipped`() {
        scheduler.scheduleSync("draft-7")
        val firstId =
            workManager
                .getWorkInfosForUniqueWork(uniqueWorkName("draft-7"))
                .get()
                .single()
                .id

        scheduler.retryNow("draft-7")

        val live =
            workManager
                .getWorkInfosForUniqueWork(
                    uniqueWorkName("draft-7"),
                ).get()
                .single { !it.state.isFinished }
        assertNotEquals(firstId, live.id)
    }

    @Test
    fun `retryNow enqueues afresh when nothing is queued`() {
        scheduler.retryNow("draft-9")

        val infos = workManager.getWorkInfosForUniqueWork(uniqueWorkName("draft-9")).get()
        assertEquals(WorkInfo.State.ENQUEUED, infos.single().state)
    }

    @Test
    fun `retryPolicy never replaces running work`() {
        assertNull(retryPolicy(listOf(WorkInfo.State.RUNNING)))
        assertNull(retryPolicy(listOf(WorkInfo.State.ENQUEUED, WorkInfo.State.RUNNING)))
    }

    @Test
    fun `retryPolicy replaces waiting work and keeps for finished or absent work`() {
        assertEquals(ExistingWorkPolicy.REPLACE, retryPolicy(listOf(WorkInfo.State.ENQUEUED)))
        assertEquals(ExistingWorkPolicy.REPLACE, retryPolicy(listOf(WorkInfo.State.BLOCKED)))
        assertEquals(ExistingWorkPolicy.KEEP, retryPolicy(listOf(WorkInfo.State.SUCCEEDED)))
        assertEquals(ExistingWorkPolicy.KEEP, retryPolicy(emptyList()))
    }
}
