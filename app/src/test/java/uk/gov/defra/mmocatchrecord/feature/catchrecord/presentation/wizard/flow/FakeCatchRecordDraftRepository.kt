@file:Suppress("detekt.MaxLineLength")

package uk.gov.defra.mmocatchrecord.feature.catchrecord.presentation.wizard.flow

import kotlinx.coroutines.flow.MutableStateFlow
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.local.CatchRecordReferenceGenerator
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.CatchRecordDraft
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.CatchRecordDraftFactory
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.CatchRecordDraftRepository
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.DraftStatus

class FakeCatchRecordDraftRepository(
    private val idFactory: () -> String = { "draft-id" },
    private val clock: () -> Long = { 0L },
) : CatchRecordDraftRepository {
    private val drafts = mutableMapOf<String, CatchRecordDraft>()
    private val draftsFlow = MutableStateFlow<List<CatchRecordDraft>>(emptyList())
    val deletedDraftIds = mutableListOf<String>()

    /** Ids saved through [saveSubmittedAwaitingNotification] (the worker's atomic Submitted + owed write). */
    val awaitingNotificationIds = mutableSetOf<String>()
    var failNextOperation: Boolean = false

    /** Throws [throwOnNextSaveDraft] from the next [saveDraft] call instead of returning, then clears
     *  itself — simulates an unexpected exception (not a [Result] failure) bypassing `.fold`. */
    var throwOnNextSaveDraft: Throwable? = null

    /** Number of real [startDraft] invocations — used by BR-XX tests to assert "exactly one write". */
    var startDraftCallCount: Int = 0
        private set

    /** Every persisted draft, for assertions that must not guess the view model's generated draft id. */
    val persistedDrafts: List<CatchRecordDraft>
        get() = drafts.values.toList()

    override suspend fun getDraftById(draftId: String): Result<CatchRecordDraft?> {
        if (failNextOperation) return failure()
        return Result.success(drafts[draftId])
    }

    /** Mirrors the real DAO: always a new row, never adopting an existing draft (ADR 0018). */
    override suspend fun startDraft(candidate: CatchRecordDraft): Result<CatchRecordDraft> {
        startDraftCallCount++
        if (failNextOperation) return failure()
        if (drafts.containsKey(candidate.id)) {
            return Result.failure(IllegalStateException("Draft '${candidate.id}' already exists"))
        }
        val creationTime = clock()
        var reference = candidate.catchRecordReference
        while (reference != null && drafts.values.any { it.catchRecordReference == reference }) {
            reference = CatchRecordReferenceGenerator.nextAfter(reference)
        }
        val stamped =
            candidate.copy(
                catchRecordReference = reference,
                createdAtEpochMillis = candidate.createdAtEpochMillis ?: creationTime,
                modifiedAtEpochMillis = creationTime,
            )
        drafts[stamped.id] = stamped
        publishDrafts()
        return Result.success(stamped)
    }

    /**
     * Test-only convenience mirroring the pre-BR-XX single-argument API: builds a candidate via
     * [CatchRecordDraftFactory] so existing seed-only call sites keep compiling unchanged.
     */
    suspend fun startDraft(vesselId: String): Result<CatchRecordDraft> {
        val id = idFactory()
        return startDraft(CatchRecordDraftFactory.newDraft(vesselId = vesselId, id = id, reference = "ref-$id"))
    }

    /** Mirrors [uk.gov.defra.mmocatchrecord.feature.catchrecord.data.local.RoomCatchRecordDraftRepository]. */
    override suspend fun saveDraft(draft: CatchRecordDraft): Result<CatchRecordDraft> {
        throwOnNextSaveDraft?.let {
            throwOnNextSaveDraft = null
            throw it
        }
        if (failNextOperation) return failure()
        val now = clock()
        val isSynced = draft.status == DraftStatus.Submitted
        val isSubmissionAccepted = isSynced || draft.status == DraftStatus.PendingSync
        val updated =
            draft.copy(
                submittedAtEpochMillis = draft.submittedAtEpochMillis ?: now.takeIf { isSubmissionAccepted },
                syncedAtEpochMillis = draft.syncedAtEpochMillis ?: now.takeIf { isSynced },
            )
        drafts[updated.id] = updated
        publishDrafts()
        return Result.success(updated)
    }

    override suspend fun saveSubmittedAwaitingNotification(draft: CatchRecordDraft): Result<CatchRecordDraft> =
        saveDraft(draft.copy(status = DraftStatus.Submitted)).onSuccess { awaitingNotificationIds += it.id }

    override suspend fun deleteDraft(draftId: String): Result<Unit> {
        if (failNextOperation) return failure()
        drafts.remove(draftId)
        deletedDraftIds += draftId
        publishDrafts()
        return Result.success(Unit)
    }

    override suspend fun markReadyToSubmit(draftId: String): Result<CatchRecordDraft> {
        if (failNextOperation) return failure()
        val existing = drafts[draftId] ?: return Result.failure(NoSuchElementException("No draft $draftId"))
        val updated = existing.copy(status = DraftStatus.ReadyToSubmit)
        drafts[draftId] = updated
        publishDrafts()
        return Result.success(updated)
    }

    override suspend fun getPreviouslyUsedPortIds(vesselId: String): Result<List<String>> {
        if (failNextOperation) return failure()
        return Result.success(
            drafts.values
                .filter {
                    it.vesselId == vesselId &&
                        (it.status == DraftStatus.Submitted || it.status == DraftStatus.PendingSync)
                }.sortedWith(
                    compareByDescending<CatchRecordDraft> { it.modifiedAtEpochMillis }.thenByDescending { it.id },
                ).flatMap { listOfNotNull(it.departurePort?.portId, it.returnPort?.portId) }
                .distinct(),
        )
    }

    private fun publishDrafts() {
        draftsFlow.value = drafts.values.toList()
    }

    private fun <T> failure(): Result<T> {
        failNextOperation = false
        // A generic repository I/O failure — matches SafeErrorMapper's transient/retryable classification
        // for IOException (see that class's docs), which is what a real Room/disk failure looks like.
        return Result.failure(java.io.IOException("Simulated failure"))
    }
}
