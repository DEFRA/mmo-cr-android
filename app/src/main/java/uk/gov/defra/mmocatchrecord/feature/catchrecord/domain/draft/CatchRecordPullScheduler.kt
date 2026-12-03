package uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft

/** Lets JVM-testable callers trigger the server-to-device record pull without WorkManager (ADR 0028). */
interface CatchRecordPullScheduler {
    /** Enqueues one pull when the network is available; a pull already queued is kept, not duplicated. */
    fun scheduleNow()

    /** Ensures the 12-hourly background pull is registered. */
    fun schedulePeriodic()

    /** Cancels every queued or periodic pull, e.g. on sign-out. */
    fun cancelAll()
}

/** Default for callers that need no scheduling, e.g. previews and tests. */
object NoOpCatchRecordPullScheduler : CatchRecordPullScheduler {
    override fun scheduleNow() = Unit

    override fun schedulePeriodic() = Unit

    override fun cancelAll() = Unit
}

/** Clears the downloaded server records, e.g. on sign-out (ADR 0028). */
fun interface DownloadedRecordsCleaner {
    suspend fun clear()
}

/** Re-enqueues the signed-in user's stranded `PendingSync` drafts, e.g. right after sign-in (ADR 0028). */
fun interface PendingSyncReconciler {
    suspend fun reconcile()
}
