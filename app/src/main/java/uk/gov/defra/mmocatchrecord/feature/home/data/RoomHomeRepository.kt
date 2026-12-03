package uk.gov.defra.mmocatchrecord.feature.home.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import uk.gov.defra.mmocatchrecord.common.design.RecordStatusTag
import uk.gov.defra.mmocatchrecord.core.session.CurrentUserProvider
import uk.gov.defra.mmocatchrecord.core.session.NoSignedInUserException
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.local.CatchRecordDraftDao
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.local.DraftSummaryMappers
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.local.LegacyDraftClaimer
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.local.RemoteCatchRecordDao
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.local.RemoteCatchRecordSummaryEntity
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.DmyDate
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.referencedata.ReferenceDataRepository
import uk.gov.defra.mmocatchrecord.feature.home.domain.HomeRecordMerger
import uk.gov.defra.mmocatchrecord.feature.home.domain.HomeRepository
import uk.gov.defra.mmocatchrecord.feature.home.domain.HomeSummary
import uk.gov.defra.mmocatchrecord.feature.home.domain.RemoteRecordSummary
import javax.inject.Inject

private val SERVER_SUBMITTED_STATUSES = setOf("SUBMITTED", "COMPLETE")

/**
 * Room-backed [HomeRepository] (ADR 0014, 0028): the signed-in user's drafts merged with their server records,
 * with vessel ids resolved to display names (raw id as fallback).
 */
class RoomHomeRepository
    @Inject
    constructor(
        private val draftDao: CatchRecordDraftDao,
        private val remoteDao: RemoteCatchRecordDao,
        private val referenceDataRepository: ReferenceDataRepository,
        private val currentUserProvider: CurrentUserProvider,
        private val legacyDraftClaimer: LegacyDraftClaimer,
    ) : HomeRepository {
        override fun observeSummary(): Flow<HomeSummary> =
            flow {
                val ownerKey = currentUserProvider.currentOwnerKey() ?: throw NoSignedInUserException()
                legacyDraftClaimer.claimIfNeeded(ownerKey)
                emitAll(observeForOwner(ownerKey))
            }

        private suspend fun observeForOwner(ownerKey: String): Flow<HomeSummary> {
            val vesselNamesById =
                referenceDataRepository.getVessels().getOrDefault(emptyList()).associate { it.id to it.name }
            return combine(
                draftDao.observeRecordSummaries(ownerKey),
                remoteDao.observeForOwner(ownerKey),
            ) { drafts, remote ->
                val local =
                    drafts.mapNotNull(DraftSummaryMappers::toDomain).map { record ->
                        record.copy(vesselName = vesselNamesById[record.vesselId] ?: record.vesselId)
                    }
                HomeSummary(HomeRecordMerger.merge(local, remote.mapNotNull(::toRemoteSummary)))
            }
        }

        private fun toRemoteSummary(entity: RemoteCatchRecordSummaryEntity): RemoteRecordSummary? =
            entity.status.takeIf { it in SERVER_SUBMITTED_STATUSES }?.let {
                RemoteRecordSummary(
                    serverId = entity.serverId,
                    catchRecordReference = entity.catchRecordReference,
                    status = RecordStatusTag.Submitted,
                    vesselId = entity.vesselId,
                    vesselName = entity.vesselNameSnapshot,
                    tripEndDate = (entity.dateEnded ?: entity.dateStarted)?.let(::parseIsoDate),
                    sortTimeEpochMillis = entity.updatedAtEpochMillis,
                )
            }

        private fun parseIsoDate(iso: String): DmyDate? {
            val parts = iso.split('-')
            val year = parts.getOrNull(0)?.toIntOrNull()
            val month = parts.getOrNull(1)?.toIntOrNull()
            val day = parts.getOrNull(2)?.toIntOrNull()
            return if (year != null && month != null && day != null) DmyDate(day, month, year) else null
        }
    }
