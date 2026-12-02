package uk.gov.defra.mmocatchrecord.feature.catchrecord.data.pull

import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.local.RemoteCatchRecordSummaryEntity
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.submission.remote.CatchRecordListingItemDto
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.submission.remote.RetrieveCatchRecordResponseDto
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.format.DateTimeParseException

private const val ISO_DATE_LENGTH = 10

/** Maps a list item (plus its detail, if fetched) to a [RemoteCatchRecordSummaryEntity]; bad dates become `null`. */
internal object RemoteCatchRecordMapper {
    fun toEntity(
        item: CatchRecordListingItemDto,
        ownerKey: String,
        nowMillis: Long,
    ): RemoteCatchRecordSummaryEntity =
        RemoteCatchRecordSummaryEntity(
            serverId = item.id,
            ownerKey = ownerKey,
            catchRecordReference = item.catchRecordReference,
            status = item.status,
            displayStatus = item.displayStatus,
            version = item.version,
            vesselId = item.vessel.id?.takeIf { it.isNotBlank() },
            vesselNameSnapshot = item.vessel.nameSnapshot,
            dateStarted = parseDate(item.trip.dateStarted),
            dateEnded = parseDate(item.trip.dateEnded),
            submittedAtEpochMillis = parseInstantMillis(item.submittedAt),
            completedAtEpochMillis = parseInstantMillis(item.completedAt),
            updatedAtEpochMillis = parseInstantMillis(item.updatedAt) ?: 0L,
            lastPulledAtEpochMillis = nowMillis,
        )

    fun toEntity(
        item: CatchRecordListingItemDto,
        detail: RetrieveCatchRecordResponseDto,
        ownerKey: String,
        nowMillis: Long,
    ): RemoteCatchRecordSummaryEntity =
        RemoteCatchRecordSummaryEntity(
            serverId = item.id,
            ownerKey = ownerKey,
            catchRecordReference = item.catchRecordReference,
            status = item.status,
            displayStatus = item.displayStatus,
            version = item.version,
            vesselId = detail.vessel.id.takeIf { it.isNotBlank() },
            vesselNameSnapshot = (detail.vessel.nameSnapshot.takeIf { it.isNotBlank() } ?: item.vessel.nameSnapshot),
            dateStarted = parseDate(detail.trip.dateStarted) ?: parseDate(item.trip.dateStarted),
            dateEnded = parseDate(detail.trip.dateEnded) ?: parseDate(item.trip.dateEnded),
            submittedAtEpochMillis = parseInstantMillis(item.submittedAt ?: detail.submittedAt),
            completedAtEpochMillis = parseInstantMillis(item.completedAt ?: detail.completedAt),
            updatedAtEpochMillis = parseInstantMillis(item.updatedAt) ?: 0L,
            lastPulledAtEpochMillis = nowMillis,
        )

    /** An ISO calendar date (`yyyy-MM-dd`, extra time part ignored) or `null` if absent or unparseable. */
    fun parseDate(raw: String?): String? =
        raw?.takeIf { it.length >= ISO_DATE_LENGTH }?.let {
            try {
                LocalDate.parse(it.substring(0, ISO_DATE_LENGTH)).toString()
            } catch (_: DateTimeParseException) {
                null
            }
        }

    fun parseInstantMillis(raw: String?): Long? =
        raw?.let {
            try {
                OffsetDateTime.parse(it).toInstant().toEpochMilli()
            } catch (_: DateTimeParseException) {
                null
            }
        }
}
