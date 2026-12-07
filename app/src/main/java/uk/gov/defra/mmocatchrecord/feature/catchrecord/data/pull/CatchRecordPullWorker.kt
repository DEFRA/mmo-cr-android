package uk.gov.defra.mmocatchrecord.feature.catchrecord.data.pull

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject

/**
 * Background server-to-device record pull (ADR 0028), scheduled by [WorkManagerCatchRecordPullScheduler].
 * Retries offline and retryable failures up to [MAX_ATTEMPTS] times; anything else is terminal.
 */
@HiltWorker
internal class CatchRecordPullWorker
    @AssistedInject
    constructor(
        @Assisted context: Context,
        @Assisted params: WorkerParameters,
        private val refresher: RemoteCatchRecordRefresher,
    ) : CoroutineWorker(context, params) {
        override suspend fun doWork(): Result =
            when (val result = refresher.refresh()) {
                PullResult.Success, PullResult.Skipped -> Result.success()
                PullResult.Offline -> retryOrGiveUp()
                PullResult.Unauthorized -> Result.failure()
                is PullResult.Failed -> if (result.retryable) retryOrGiveUp() else Result.failure()
            }

        private fun retryOrGiveUp(): Result = if (runAttemptCount < MAX_ATTEMPTS) Result.retry() else Result.failure()

        companion object {
            const val MAX_ATTEMPTS = 3
        }
    }
