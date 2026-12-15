package uk.gov.defra.mmocatchrecord.feature.catchrecord.data.sync

import android.content.Context
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.workDataOf
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.first
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.CatchRecordSyncScheduler
import java.util.concurrent.TimeUnit
import javax.inject.Inject

/**
 * WorkManager-backed [CatchRecordSyncScheduler] — see [CatchRecordSyncWorker] and ADR 0009.
 * [ExistingWorkPolicy.KEEP] avoids racing a duplicate submission against an already in-flight request.
 */
class WorkManagerCatchRecordSyncScheduler
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
    ) : CatchRecordSyncScheduler {
        override fun scheduleSync(draftId: String) = enqueue(draftId, ExistingWorkPolicy.KEEP)

        /**
         * Replaces only waiting (`ENQUEUED`/`BLOCKED`) work so backoff is skipped; `RUNNING` work is never
         * replaced, as cancelling cannot retract an accepted HTTP call. Finished work is re-enqueued.
         */
        override suspend fun retryNow(draftId: String) {
            val infos =
                WorkManager
                    .getInstance(context)
                    .getWorkInfosForUniqueWorkFlow(uniqueWorkName(draftId))
                    .first()
            val policy = retryPolicy(infos.map { it.state }) ?: return
            // REPLACE restarts runAttemptCount at 0, so carry it or the retry cap never trips (ADR 0009).
            val prior = if (policy == ExistingWorkPolicy.REPLACE) carriedAttempts(infos) else 0
            enqueue(draftId, policy, prior)
        }

        private fun enqueue(
            draftId: String,
            policy: ExistingWorkPolicy,
            priorAttempts: Int = 0,
        ) {
            val request =
                OneTimeWorkRequestBuilder<CatchRecordSyncWorker>()
                    .setConstraints(networkConstraints())
                    .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF_SECONDS, TimeUnit.SECONDS)
                    .setInputData(
                        workDataOf(
                            CatchRecordSyncWorker.KEY_DRAFT_ID to draftId,
                            CatchRecordSyncWorker.KEY_PRIOR_ATTEMPTS to priorAttempts,
                        ),
                    ).addTag(PRIOR_ATTEMPTS_TAG_PREFIX + priorAttempts)
                    .build()
            WorkManager.getInstance(context).enqueueUniqueWork(uniqueWorkName(draftId), policy, request)
        }

        /** API 28+ requires validated internet, matching the Submit screen's online check. */
        private fun networkConstraints(): Constraints {
            val builder = Constraints.Builder()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val request =
                    NetworkRequest
                        .Builder()
                        .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                        .addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                        .build()
                builder.setRequiredNetworkRequest(request, NetworkType.CONNECTED)
            } else {
                builder.setRequiredNetworkType(NetworkType.CONNECTED)
            }
            return builder.build()
        }

        companion object {
            private const val BACKOFF_SECONDS = 30L

            /** The policy for [retryNow] given the unique work's states; null when running work must be left alone. */
            internal fun retryPolicy(states: List<WorkInfo.State>): ExistingWorkPolicy? =
                when {
                    WorkInfo.State.RUNNING in states -> null
                    states.any { !it.isFinished } -> ExistingWorkPolicy.REPLACE
                    else -> ExistingWorkPolicy.KEEP
                }

            // WorkInfo exposes tags but not input data, so the carried count travels as a tag too.
            internal const val PRIOR_ATTEMPTS_TAG_PREFIX = "prior-attempts-"

            /** Attempts already made by the waiting work: its own runs plus any count it was itself carrying. */
            internal fun carriedAttempts(infos: List<WorkInfo>): Int =
                infos.filter { !it.state.isFinished }.maxOfOrNull { it.runAttemptCount + carriedTag(it) } ?: 0

            private fun carriedTag(info: WorkInfo): Int {
                val tag = info.tags.firstOrNull { it.startsWith(PRIOR_ATTEMPTS_TAG_PREFIX) }
                return tag?.removePrefix(PRIOR_ATTEMPTS_TAG_PREFIX)?.toIntOrNull() ?: 0
            }

            fun uniqueWorkName(draftId: String): String = "catch-record-sync-$draftId"
        }
    }
