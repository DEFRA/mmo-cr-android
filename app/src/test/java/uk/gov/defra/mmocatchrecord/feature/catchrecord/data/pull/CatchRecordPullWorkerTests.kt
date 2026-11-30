package uk.gov.defra.mmocatchrecord.feature.catchrecord.data.pull

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.ListenableWorker
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.testing.TestListenableWorkerBuilder
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Result mapping of [CatchRecordPullWorker], with the refresher replaced by a fake. */
@RunWith(RobolectricTestRunner::class)
class CatchRecordPullWorkerTests {
    private fun run(
        result: PullResult,
        attempt: Int = 0,
    ): ListenableWorker.Result =
        kotlinx.coroutines.runBlocking {
            buildWorker(FakeRemoteCatchRecordRefresher(result), attempt).doWork()
        }

    @Test
    fun `success and skipped both succeed`() =
        runTest {
            assertEquals(ListenableWorker.Result.success(), run(PullResult.Success))
            assertEquals(ListenableWorker.Result.success(), run(PullResult.Skipped))
        }

    @Test
    fun `offline and retryable failures retry until the attempt cap`() =
        runTest {
            assertEquals(ListenableWorker.Result.retry(), run(PullResult.Offline))
            assertEquals(ListenableWorker.Result.retry(), run(PullResult.Failed(retryable = true), attempt = 2))
            assertEquals(ListenableWorker.Result.failure(), run(PullResult.Offline, attempt = 3))
            assertEquals(ListenableWorker.Result.failure(), run(PullResult.Failed(retryable = true), attempt = 3))
        }

    @Test
    fun `unauthorized and terminal failures fail without retrying`() =
        runTest {
            assertEquals(ListenableWorker.Result.failure(), run(PullResult.Unauthorized))
            assertEquals(ListenableWorker.Result.failure(), run(PullResult.Failed(retryable = false)))
        }

    private fun buildWorker(
        refresher: RemoteCatchRecordRefresher,
        attempt: Int,
    ): CatchRecordPullWorker {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val factory =
            object : WorkerFactory() {
                override fun createWorker(
                    appContext: Context,
                    workerClassName: String,
                    workerParameters: WorkerParameters,
                ): ListenableWorker = CatchRecordPullWorker(appContext, workerParameters, refresher)
            }
        return TestListenableWorkerBuilder<CatchRecordPullWorker>(context)
            .setWorkerFactory(factory)
            .setRunAttemptCount(attempt)
            .build()
    }
}
