package uk.gov.defra.mmocatchrecord.feature.catchrecord.data.sync

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import timber.log.Timber
import uk.gov.defra.mmocatchrecord.core.error.CatchRecordErrorClassification
import uk.gov.defra.mmocatchrecord.core.error.SafeErrorMapper
import uk.gov.defra.mmocatchrecord.core.error.submissionFailureReasonFor
import uk.gov.defra.mmocatchrecord.core.session.CurrentUserProvider
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.local.CatchRecordDraftDao
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.CatchRecordDraft
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.CatchRecordDraftRepository
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.CatchRecordDraftValidation
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.CatchRecordSubmissionRepository
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.DraftStatus
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.DraftSubmissionValidation
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.SubmissionFailureReason
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.notification.SubmissionSuccessNotificationDispatcher

/**
 * Background retry of a queued (`PendingSync`) catch-record submission once connectivity returns — see
 * [WorkManagerCatchRecordSyncScheduler] (which enqueues this with a `NetworkType.CONNECTED` constraint) and
 * ADR 0009. Calls the exact same [CatchRecordSubmissionRepository.submit] method as the online path in
 * `CatchRecordFlowViewModel`, so both submission paths are guaranteed to behave identically.
 *
 * Relies entirely on WorkManager's own built-in retry/backoff policy (the default exponential backoff) on
 * [androidx.work.ListenableWorker.Result.retry] — no custom retry/backoff logic is implemented here.
 */
@HiltWorker
class CatchRecordSyncWorker
    @AssistedInject
    constructor(
        @Assisted context: Context,
        @Assisted params: WorkerParameters,
        private val draftRepository: CatchRecordDraftRepository,
        private val submissionRepository: CatchRecordSubmissionRepository,
        private val draftDao: CatchRecordDraftDao,
        private val currentUserProvider: CurrentUserProvider,
        private val notificationDispatcher: SubmissionSuccessNotificationDispatcher,
    ) : CoroutineWorker(context, params) {
        override suspend fun doWork(): Result {
            val draftId = inputData.getString(KEY_DRAFT_ID)
            val draft = draftId?.let { draftRepository.getDraftById(it).getOrNull() } ?: return Result.failure()

            preSubmitResult(draftId, draft)?.let { return it }

            return submissionRepository.submit(draft).fold(
                onSuccess = { markSubmitted(it) },
                onFailure = { handleFailure(draft, it) },
            )
        }

        // A non-null result ends the work early: already handled, another user's draft, or invalid data.
        private suspend fun preSubmitResult(
            draftId: String,
            draft: CatchRecordDraft,
        ): Result? {
            // Already handled (e.g. a previous run succeeded before a process death, or it was discarded).
            if (draft.status != DraftStatus.PendingSync) return alreadyHandledResult(draft)

            // ADR 0028: never submit under another user's token; the draft waits for its owner to sign in.
            ownerGateResult(draftId)?.let { return it }

            // Re-validate before every retry; invalid data is terminal and retrying cannot fix it.
            if (CatchRecordDraftValidation.validateForSubmission(draft) is DraftSubmissionValidation.Invalid) {
                Timber.e("PendingSync draft %s failed submission validation; not retrying", draftId)
                return Result.failure()
            }
            return null
        }

        // Dispatch is idempotent; this recovers a notification owed if the process died after the save.
        private suspend fun alreadyHandledResult(draft: CatchRecordDraft): Result {
            if (draft.status == DraftStatus.Submitted) notificationDispatcher.dispatchPending()
            return Result.success()
        }

        private suspend fun ownerGateResult(draftId: String): Result? {
            val draftOwner = draftDao.findOwnerKey(draftId) ?: return waitForLegacyClaim()
            val currentOwner = currentUserProvider.currentOwnerKey() ?: return waitForLegacyClaim()
            return if (draftOwner == currentOwner) null else Result.success()
        }

        // Ownerless (awaiting claim) or signed-out: retries to the cap, then stays PendingSync for the sweep/reconnect.
        private fun waitForLegacyClaim(): Result =
            if (totalAttempts() < MAX_ATTEMPTS) Result.retry() else Result.success()

        // Attempts made by earlier, replaced work (carried by the scheduler) plus this work's own.
        private fun totalAttempts(): Int = runAttemptCount + inputData.getInt(KEY_PRIOR_ATTEMPTS, 0)

        private suspend fun markSubmitted(draft: CatchRecordDraft): Result =
            draftRepository.saveSubmittedAwaitingNotification(draft).fold(
                onSuccess = {
                    notificationDispatcher.dispatchPending()
                    Result.success()
                },
                onFailure = { Result.retry() },
            )

        /** 401 gets one same-attempt retry before giving up (ADR 0026); [draft] is reloaded first since
         *  a failed/empty reload must never fall back to the stale pre-submit [draft] (B1 re-review). */
        private suspend fun handleFailure(
            draft: CatchRecordDraft,
            error: Throwable,
            isTokenRetry: Boolean = false,
        ): Result =
            draftRepository.getDraftById(draft.id).fold(
                onSuccess = { it?.let { latest -> resolveFailure(latest, error, isTokenRetry) } ?: Result.failure() },
                onFailure = { Result.retry() },
            )

        /** The classification/terminal-reason logic, once [draft.id]'s latest persisted row is known. */
        private suspend fun resolveFailure(
            latest: CatchRecordDraft,
            error: Throwable,
            isTokenRetry: Boolean,
        ): Result {
            val classification = SafeErrorMapper.classify(error)
            Timber.w(error, "Background submission failed (%s)", classification)
            if (classification == CatchRecordErrorClassification.NeedsAuthentication && !isTokenRetry) {
                return submissionRepository.submit(latest).fold(
                    onSuccess = { markSubmitted(it) },
                    onFailure = { handleFailure(latest, it, isTokenRetry = true) },
                )
            }
            if (classification == CatchRecordErrorClassification.Transient && totalAttempts() < MAX_ATTEMPTS) {
                return Result.retry()
            }
            val reason =
                if (classification == CatchRecordErrorClassification.Transient) {
                    // S7: the retry cap, not the server, stopped this — a distinct reason from a genuine
                    // server rejection so the failed screen's copy doesn't blame the data.
                    SubmissionFailureReason.RetryLimitReached
                } else {
                    submissionFailureReasonFor(error)
                }
            return failTerminally(latest, reason)
        }

        /** S6: if persisting the terminal state itself fails, retry the whole work rather than losing the
         *  failure reason to a dropped write — `Result.failure()` here would never be revisited. */
        private suspend fun failTerminally(
            draft: CatchRecordDraft,
            reason: SubmissionFailureReason,
        ): Result {
            Timber.e("Draft %s submission terminal (%s); not retrying", draft.id, reason)
            return draftRepository
                .saveDraft(draft.copy(status = DraftStatus.SubmissionFailed, submissionFailureReason = reason.name))
                .fold(
                    onSuccess = { Result.failure() },
                    onFailure = { Result.retry() },
                )
        }

        companion object {
            const val KEY_DRAFT_ID = "draftId"
            const val KEY_PRIOR_ATTEMPTS = "priorAttempts"

            /** ADR 0009 amendment: caps indefinite exponential retry of a never-resolving transient failure. */
            const val MAX_ATTEMPTS = 8
        }
    }
