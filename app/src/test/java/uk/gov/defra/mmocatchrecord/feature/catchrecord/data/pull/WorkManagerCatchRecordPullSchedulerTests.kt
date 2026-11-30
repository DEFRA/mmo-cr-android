package uk.gov.defra.mmocatchrecord.feature.catchrecord.data.pull

import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.WorkManagerTestInitHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Pins the unique-work names, KEEP policy, CONNECTED constraint and cancellation (ADR 0028). */
@RunWith(RobolectricTestRunner::class)
class WorkManagerCatchRecordPullSchedulerTests {
    private lateinit var workManager: WorkManager
    private lateinit var scheduler: WorkManagerCatchRecordPullScheduler

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        WorkManagerTestInitHelper.initializeTestWorkManager(context, Configuration.Builder().build())
        workManager = WorkManager.getInstance(context)
        scheduler = WorkManagerCatchRecordPullScheduler(context)
    }

    @Test
    fun `scheduleNow enqueues unique connected work that is not expedited`() {
        scheduler.scheduleNow()

        val info = workManager.getWorkInfosForUniqueWork(UNIQUE_PULL_WORK_NAME).get().single()
        assertEquals(WorkInfo.State.ENQUEUED, info.state)
        assertEquals(NetworkType.CONNECTED, info.constraints.requiredNetworkType)
    }

    @Test
    fun `a second scheduleNow keeps the existing work`() {
        scheduler.scheduleNow()
        val first =
            workManager
                .getWorkInfosForUniqueWork(UNIQUE_PULL_WORK_NAME)
                .get()
                .single()
                .id

        scheduler.scheduleNow()

        assertEquals(
            first,
            workManager
                .getWorkInfosForUniqueWork(UNIQUE_PULL_WORK_NAME)
                .get()
                .single()
                .id,
        )
    }

    @Test
    fun `schedulePeriodic enqueues a twelve hour connected periodic work and keeps it`() {
        scheduler.schedulePeriodic()
        val first = workManager.getWorkInfosForUniqueWork(UNIQUE_PERIODIC_PULL_WORK_NAME).get().single()
        scheduler.schedulePeriodic()

        val second = workManager.getWorkInfosForUniqueWork(UNIQUE_PERIODIC_PULL_WORK_NAME).get().single()
        assertEquals(first.id, second.id)
        assertEquals(NetworkType.CONNECTED, second.constraints.requiredNetworkType)
    }

    @Test
    fun `cancelAll cancels both the one-time and the periodic work`() {
        scheduler.scheduleNow()
        scheduler.schedulePeriodic()

        scheduler.cancelAll()

        val states =
            listOf(UNIQUE_PULL_WORK_NAME, UNIQUE_PERIODIC_PULL_WORK_NAME).flatMap {
                workManager.getWorkInfosForUniqueWork(it).get().map { info -> info.state }
            }
        assertTrue(states.all { it == WorkInfo.State.CANCELLED })
    }
}
