package uk.gov.defra.mmocatchrecord.feature.catchrecord.data.pull

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import dagger.hilt.android.qualifiers.ApplicationContext
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.CatchRecordPullScheduler
import java.util.concurrent.TimeUnit
import javax.inject.Inject

private const val PERIODIC_PULL_HOURS = 12L
private const val BACKOFF_DELAY_MINUTES = 15L

internal const val UNIQUE_PULL_WORK_NAME = "catch-record-pull"
internal const val UNIQUE_PERIODIC_PULL_WORK_NAME = "catch-record-pull-periodic"

/**
 * WorkManager-backed [CatchRecordPullScheduler]. Deliberately not expedited: before API 31 expedited work runs
 * as a foreground service needing a notification (ADR 0028).
 */
class WorkManagerCatchRecordPullScheduler
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
    ) : CatchRecordPullScheduler {
        override fun scheduleNow() {
            val request =
                OneTimeWorkRequestBuilder<CatchRecordPullWorker>()
                    .setConstraints(connectedConstraints())
                    .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF_DELAY_MINUTES, TimeUnit.MINUTES)
                    .build()
            WorkManager
                .getInstance(context)
                .enqueueUniqueWork(UNIQUE_PULL_WORK_NAME, ExistingWorkPolicy.KEEP, request)
        }

        override fun schedulePeriodic() {
            val request =
                PeriodicWorkRequestBuilder<CatchRecordPullWorker>(PERIODIC_PULL_HOURS, TimeUnit.HOURS)
                    .setConstraints(connectedConstraints())
                    .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF_DELAY_MINUTES, TimeUnit.MINUTES)
                    .build()
            WorkManager
                .getInstance(context)
                .enqueueUniquePeriodicWork(UNIQUE_PERIODIC_PULL_WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
        }

        override fun cancelAll() {
            val workManager = WorkManager.getInstance(context)
            workManager.cancelUniqueWork(UNIQUE_PULL_WORK_NAME)
            workManager.cancelUniqueWork(UNIQUE_PERIODIC_PULL_WORK_NAME)
        }

        private fun connectedConstraints(): Constraints =
            Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
    }
