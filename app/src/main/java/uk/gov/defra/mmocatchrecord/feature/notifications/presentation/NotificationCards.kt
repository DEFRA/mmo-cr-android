package uk.gov.defra.mmocatchrecord.feature.notifications.presentation

import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import uk.gov.defra.mmocatchrecord.R
import uk.gov.defra.mmocatchrecord.common.design.MmoColors
import uk.gov.defra.mmocatchrecord.common.design.Spacing
import uk.gov.defra.mmocatchrecord.feature.notifications.domain.NotificationHistoryItem
import uk.gov.defra.mmocatchrecord.feature.notifications.domain.NotificationType
import java.time.ZoneId

private val CARD_SHAPE = RoundedCornerShape(12.dp)
private val BANNER_HEIGHT = 120.dp

@StringRes
private fun NotificationType.titleRes(): Int =
    when (this) {
        NotificationType.SubmittedSingle -> R.string.submission_notification_single_title
        NotificationType.SubmittedMultiple -> R.string.submission_notification_multiple_title
        NotificationType.ConnectionRestored -> R.string.notifications_connection_restored_title
    }

@StringRes
private fun NotificationType.bodyRes(): Int =
    when (this) {
        NotificationType.SubmittedSingle -> R.string.submission_notification_single_body
        NotificationType.SubmittedMultiple -> R.string.submission_notification_multiple_body
        NotificationType.ConnectionRestored -> R.string.notifications_connection_restored_body
    }

/** One merged TalkBack node reading label, time, title then body, per WCAG 2.2 AA. */
@Suppress("FunctionNaming")
@Composable
internal fun NotificationCard(
    item: NotificationHistoryItem,
    zone: ZoneId,
) {
    val time = formatNotificationTimestamp(item.createdAtEpochMillis, zone)
    val modifier =
        Modifier
            .fillMaxWidth()
            .clip(CARD_SHAPE)
            .border(BorderStroke(1.dp, MmoColors.Grey2), CARD_SHAPE)
            .semantics(mergeDescendants = true) {}
            .testTag(NotificationsTestTags.card(item.id))
    if (item.type == NotificationType.ConnectionRestored) {
        ConnectionRestoredCard(item.type, time, modifier)
    } else {
        SubmittedCard(item.type, time, modifier)
    }
}

@Suppress("FunctionNaming")
@Composable
private fun SubmittedCard(
    type: NotificationType,
    time: String,
    modifier: Modifier,
) {
    Column(modifier = modifier.background(MmoColors.White)) {
        Text(
            text = stringResource(R.string.notifications_label_record_submitted),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
            color = MmoColors.White,
            modifier = Modifier.fillMaxWidth().background(MmoColors.GovBlue).padding(Spacing.s, Spacing.xs),
        )
        CardText(type, time, MmoColors.Text, MmoColors.SecondaryText)
    }
}

/** No fish photo exists in the app resources yet, so a flat dark-blue placeholder banner stands in. */
@Suppress("FunctionNaming")
@Composable
private fun ConnectionRestoredCard(
    type: NotificationType,
    time: String,
    modifier: Modifier,
) {
    Column(modifier = modifier) {
        Box(modifier = Modifier.fillMaxWidth().height(BANNER_HEIGHT).background(MmoColors.GovBlueHover))
        Box(modifier = Modifier.fillMaxWidth().background(MmoColors.GovBlue)) {
            CardText(type, time, MmoColors.White, MmoColors.White)
        }
    }
}

@Suppress("FunctionNaming")
@Composable
private fun CardText(
    type: NotificationType,
    time: String,
    textColor: Color,
    timeColor: Color,
) {
    Column(modifier = Modifier.padding(Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        Text(
            text = time,
            style = MaterialTheme.typography.bodyMedium,
            color = timeColor,
            textAlign = TextAlign.End,
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            text = stringResource(type.titleRes()),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = textColor,
        )
        Text(text = stringResource(type.bodyRes()), style = MaterialTheme.typography.bodyLarge, color = textColor)
    }
}
