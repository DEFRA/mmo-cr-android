package uk.gov.defra.mmocatchrecord.feature.notifications.presentation

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import uk.gov.defra.mmocatchrecord.R
import uk.gov.defra.mmocatchrecord.common.design.MmoColors
import uk.gov.defra.mmocatchrecord.common.design.MmoTheme
import uk.gov.defra.mmocatchrecord.common.design.RoyalCrestFooter
import uk.gov.defra.mmocatchrecord.common.design.Spacing
import uk.gov.defra.mmocatchrecord.feature.notifications.domain.NotificationHistoryItem
import uk.gov.defra.mmocatchrecord.feature.notifications.domain.NotificationType
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Test tags for the Notifications tab; cards are tagged per history id via [card]. */
object NotificationsTestTags {
    const val HEADING = "home_feature_notifications_tab_heading"
    const val ROYAL_CREST = "home_feature_notifications_royal_crest"
    const val LIST = "notifications_list"
    const val INTRO = "notifications_intro"
    const val EMPTY = "notifications_empty"
    const val ERROR = "notifications_error"

    fun card(id: Long) = "notifications_card_$id"
}

private val TIMESTAMP_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("dd/MM/yyyy h:mma", Locale.ENGLISH)

/** Formats [epochMillis] as `dd/MM/yyyy h:mma`, e.g. `18/04/2026 9:41AM`, in [zone]. */
fun formatNotificationTimestamp(
    epochMillis: Long,
    zone: ZoneId = ZoneId.systemDefault(),
): String = TIMESTAMP_FORMAT.format(Instant.ofEpochMilli(epochMillis).atZone(zone))

/** Stateless Notifications tab: heading, intro, newest-first cards (or empty/error state) and the footer. */
@Suppress("FunctionNaming")
@Composable
fun NotificationsTabContent(
    state: NotificationsViewState,
    modifier: Modifier = Modifier,
    zone: ZoneId = ZoneId.systemDefault(),
) {
    LazyColumn(
        modifier = modifier.fillMaxSize().padding(Spacing.m).testTag(NotificationsTestTags.LIST),
        verticalArrangement = Arrangement.spacedBy(Spacing.m),
    ) {
        item {
            Text(
                text = stringResource(R.string.nav_notifications),
                style = MaterialTheme.typography.headlineMedium,
                color = MmoColors.Text,
                modifier = Modifier.semantics { heading() }.testTag(NotificationsTestTags.HEADING),
            )
        }
        item {
            Text(
                text = stringResource(R.string.notifications_intro),
                style = MaterialTheme.typography.bodyLarge,
                color = MmoColors.Text,
                modifier = Modifier.testTag(NotificationsTestTags.INTRO),
            )
        }
        stateItems(state, zone)
        item { RoyalCrestFooter(testTag = NotificationsTestTags.ROYAL_CREST) }
    }
}

private fun LazyListScope.stateItems(
    state: NotificationsViewState,
    zone: ZoneId,
) {
    when {
        state.hasError -> item { NotificationsMessage(R.string.notifications_load_error, NotificationsTestTags.ERROR) }
        state.isLoading -> Unit // Room answers quickly; nothing is shown until the first emission.
        state.items.isEmpty() -> item { EmptyNotifications() }
        else -> items(state.items, key = { it.id }) { NotificationCard(it, zone) }
    }
}

@Suppress("FunctionNaming")
@Composable
private fun NotificationsMessage(
    @StringRes message: Int,
    tag: String,
) {
    Text(
        text = stringResource(message),
        style = MaterialTheme.typography.bodyLarge,
        color = MmoColors.Text,
        modifier = Modifier.fillMaxWidth().testTag(tag),
    )
}

@Suppress("FunctionNaming")
@Composable
private fun EmptyNotifications() {
    Column(
        verticalArrangement = Arrangement.spacedBy(Spacing.xs),
        modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.testTag(NotificationsTestTags.EMPTY),
    ) {
        Text(
            text = stringResource(R.string.notifications_empty_title),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MmoColors.Text,
        )
        Text(
            text = stringResource(R.string.notifications_empty_body),
            style = MaterialTheme.typography.bodyLarge,
            color = MmoColors.Text,
        )
    }
}

@Preview(showBackground = true, backgroundColor = 0xFFFFFFFF)
@Suppress("FunctionNaming")
@Composable
private fun NotificationsTabPreview() {
    MmoTheme {
        NotificationsTabContent(
            NotificationsViewState(
                isLoading = false,
                items =
                    listOf(
                        NotificationHistoryItem(2, NotificationType.ConnectionRestored, 1_776_500_000_000),
                        NotificationHistoryItem(1, NotificationType.SubmittedSingle, 1_776_400_000_000),
                    ),
            ),
        )
    }
}
