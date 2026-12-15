package uk.gov.defra.mmocatchrecord.feature.catchrecord.data.local

import uk.gov.defra.mmocatchrecord.core.session.CurrentUserProvider
import uk.gov.defra.mmocatchrecord.core.session.NoSignedInUserException
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.CatchRecordDraft
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.CatchRecordDraftRepository
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.DraftStatus
import javax.inject.Inject

/**
 * Room-backed, offline-first [CatchRecordDraftRepository] implementation. See ADR 0006 for the
 * SQLCipher-encrypted database this reads/writes, and ADR 0018 for why every draft is independent.
 */
class RoomCatchRecordDraftRepository
    @Inject
    constructor(
        private val dao: CatchRecordDraftDao,
        private val clock: () -> Long,
        private val currentUserProvider: CurrentUserProvider,
    ) : CatchRecordDraftRepository {
        override suspend fun getDraftById(draftId: String): Result<CatchRecordDraft?> =
            runCatching { dao.getDraftWithChildren(draftId)?.let(DraftMappers::toDomain) }

        override suspend fun startDraft(candidate: CatchRecordDraft): Result<CatchRecordDraft> =
            runCatching {
                val creationTime = clock()
                val stamped =
                    candidate.copy(
                        createdAtEpochMillis = candidate.createdAtEpochMillis ?: creationTime,
                        modifiedAtEpochMillis = creationTime,
                    )
                val ownerKey = currentUserProvider.currentOwnerKey() ?: throw NoSignedInUserException()
                val owned =
                    DraftMappers
                        .toEntities(
                            stamped,
                        ).draft
                        .copy(ownerKey = ownerKey)
                val created = dao.createDraft(owned)
                dao.getDraftWithChildren(created.id)?.let(DraftMappers::toDomain)
                    ?: error("Draft '${created.id}' vanished immediately after creation")
            }

        override suspend fun saveDraft(draft: CatchRecordDraft): Result<CatchRecordDraft> =
            runCatching { stamped(draft).also { persist(it, owesNotification = false) } }

        override suspend fun saveSubmittedAwaitingNotification(draft: CatchRecordDraft): Result<CatchRecordDraft> =
            runCatching {
                stamped(draft.copy(status = DraftStatus.Submitted)).also { persist(it, owesNotification = true) }
            }

        private fun stamped(draft: CatchRecordDraft): CatchRecordDraft {
            val now = clock()
            val isSynced = draft.status == DraftStatus.Submitted
            val isSubmissionAccepted = isSynced || draft.status == DraftStatus.PendingSync
            return draft.copy(
                modifiedAtEpochMillis = now,
                submittedAtEpochMillis = draft.submittedAtEpochMillis ?: now.takeIf { isSubmissionAccepted },
                syncedAtEpochMillis = draft.syncedAtEpochMillis ?: now.takeIf { isSynced },
            )
        }

        override suspend fun deleteDraft(draftId: String): Result<Unit> = runCatching { dao.deleteDraftById(draftId) }

        override suspend fun markReadyToSubmit(draftId: String): Result<CatchRecordDraft> =
            runCatching {
                val existing =
                    dao.getDraftWithChildren(draftId)?.let(DraftMappers::toDomain)
                        ?: error("No draft found with id $draftId")
                val updated = existing.copy(status = DraftStatus.ReadyToSubmit, modifiedAtEpochMillis = clock())
                persist(updated, owesNotification = false)
                updated
            }

        private suspend fun persist(
            draft: CatchRecordDraft,
            owesNotification: Boolean,
        ) {
            val entities = DraftMappers.toEntities(draft)
            if (owesNotification) {
                dao.replaceDraftAggregateAwaitingNotification(
                    draft = entities.draft,
                    gearUses = entities.gearUses,
                    measurements = entities.measurements,
                    speciesWeights = entities.speciesWeights,
                    landingStorage = entities.landingStorage,
                    notLandedSpecies = entities.notLandedSpecies,
                )
            } else {
                dao.replaceDraftAggregate(
                    draft = entities.draft,
                    gearUses = entities.gearUses,
                    measurements = entities.measurements,
                    speciesWeights = entities.speciesWeights,
                    landingStorage = entities.landingStorage,
                    notLandedSpecies = entities.notLandedSpecies,
                )
            }
        }

        override suspend fun getPreviouslyUsedPortIds(vesselId: String): Result<List<String>> =
            runCatching {
                dao
                    .findSubmittedTripPorts(vesselId)
                    .flatMap { listOfNotNull(it.departurePortId, it.returnPortId) }
                    .distinct()
            }
    }
