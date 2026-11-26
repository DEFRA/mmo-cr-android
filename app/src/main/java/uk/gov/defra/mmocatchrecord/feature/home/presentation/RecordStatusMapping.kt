package uk.gov.defra.mmocatchrecord.feature.home.presentation

import uk.gov.defra.mmocatchrecord.common.design.RecordStatusTag
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.DraftStatus

/** Maps a persisted [DraftStatus] to its Home-screen display tag; `Discarded` drafts are list-filtered. */
fun DraftStatus.toRecordStatusTag(): RecordStatusTag? =
    when (this) {
        // A failed send is "not successfully submitted" (Draft) per the status rules; opening it shows Try again.
        DraftStatus.Draft, DraftStatus.ReadyToSubmit, DraftStatus.SubmissionFailed -> RecordStatusTag.Draft
        DraftStatus.PendingSync -> RecordStatusTag.CompletePending
        DraftStatus.Submitted -> RecordStatusTag.Submitted
        DraftStatus.Discarded -> null
    }
