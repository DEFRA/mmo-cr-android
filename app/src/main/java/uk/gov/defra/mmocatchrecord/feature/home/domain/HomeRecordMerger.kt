package uk.gov.defra.mmocatchrecord.feature.home.domain

import uk.gov.defra.mmocatchrecord.common.design.RecordStatusTag
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.DmyDate

/** A server record downloaded for the signed-in user, already mapped to Home-screen terms (ADR 0028). */
data class RemoteRecordSummary(
    val serverId: String,
    val catchRecordReference: String,
    val status: RecordStatusTag,
    val vesselId: String?,
    val vesselName: String?,
    val tripEndDate: DmyDate?,
    val sortTimeEpochMillis: Long,
)

/** Merges local drafts with downloaded server records for the Home list (ADR 0028). */
object HomeRecordMerger {
    /** An unsent local row wins over its server copy; a Submitted one takes the server status and time. */
    fun merge(
        local: List<CatchRecordSummary>,
        remote: List<RemoteRecordSummary>,
    ): List<CatchRecordSummary> {
        val remoteById = remote.associateBy { it.serverId }
        val remoteByReference = remote.associateBy { it.catchRecordReference }
        val matchedIds = mutableSetOf<String>()
        val merged =
            local.map { row ->
                val match =
                    row.serverCatchRecordId?.let(remoteById::get)
                        ?: row.catchRecordReference?.let(remoteByReference::get)
                if (match == null) {
                    row
                } else {
                    matchedIds += match.serverId
                    if (row.status == RecordStatusTag.Submitted) applyServerCopy(row, match) else row
                }
            }
        val remoteOnly = remote.filter { it.serverId !in matchedIds }.map(::toRemoteOnlyRow)
        return (merged + remoteOnly).sortedWith(
            compareByDescending<CatchRecordSummary> { it.sortTimeEpochMillis }.thenByDescending { it.id },
        )
    }

    private fun applyServerCopy(
        row: CatchRecordSummary,
        match: RemoteRecordSummary,
    ): CatchRecordSummary =
        row.copy(
            status = match.status,
            tripEndDate = match.tripEndDate ?: row.tripEndDate,
            serverCatchRecordId = match.serverId,
            sortTimeEpochMillis = maxOf(row.sortTimeEpochMillis, match.sortTimeEpochMillis),
        )

    private fun toRemoteOnlyRow(remote: RemoteRecordSummary): CatchRecordSummary {
        val vesselId = remote.vesselId.orEmpty()
        return CatchRecordSummary(
            id = "remote_${remote.serverId}",
            catchRecordReference = remote.catchRecordReference,
            vesselId = vesselId,
            tripEndDate = remote.tripEndDate,
            status = remote.status,
            vesselName = remote.vesselName ?: vesselId,
            serverCatchRecordId = remote.serverId,
            isRemoteOnly = true,
            sortTimeEpochMillis = remote.sortTimeEpochMillis,
        )
    }
}
