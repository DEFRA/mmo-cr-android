package uk.gov.defra.mmocatchrecord.feature.notifications.presentation

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import uk.gov.defra.mmocatchrecord.common.design.MmoTheme
import uk.gov.defra.mmocatchrecord.feature.home.presentation.HomeScreenContent
import uk.gov.defra.mmocatchrecord.feature.home.presentation.HomeScreenTestTags
import uk.gov.defra.mmocatchrecord.feature.home.presentation.HomeViewState
import uk.gov.defra.mmocatchrecord.feature.notifications.domain.NotificationHistoryItem
import uk.gov.defra.mmocatchrecord.feature.notifications.domain.NotificationType
import java.time.ZoneOffset

@RunWith(RobolectricTestRunner::class)
class NotificationsTabRobolectricTests {
    @get:Rule
    val composeTestRule = createComposeRule()

    // 2026-04-18T09:41:00Z
    private val time = 1_776_505_260_000L

    private fun show(state: NotificationsViewState) {
        composeTestRule.setContent {
            MmoTheme { NotificationsTabContent(state, zone = ZoneOffset.UTC) }
        }
    }

    private fun scrollTo(tag: String) {
        composeTestRule.onNodeWithTag(NotificationsTestTags.LIST).performScrollToNode(hasTestTag(tag))
    }

    @Test
    fun `timestamp uses dd MM yyyy h mma with uppercase meridiem`() {
        assertEquals("18/04/2026 9:41AM", formatNotificationTimestamp(time, ZoneOffset.UTC))
        val afternoon = time + 5 * 3_600_000L + 24 * 60_000L
        assertEquals("18/04/2026 3:05PM", formatNotificationTimestamp(afternoon, ZoneOffset.UTC))
    }

    @Test
    fun `home screen content renders the history cards on the notifications tab`() {
        composeTestRule.setContent {
            MmoTheme {
                HomeScreenContent(
                    state = HomeViewState(),
                    currentLanguage = "en",
                    onLanguageToggle = {},
                    isOffline = false,
                    selectedTab = 1,
                    onTabSelected = {},
                    onSignOut = {},
                    onCreateCatchRecord = {},
                    onResumeDraft = {},
                    notificationsState =
                        NotificationsViewState(
                            isLoading = false,
                            items = listOf(NotificationHistoryItem(1, NotificationType.SubmittedSingle, time)),
                        ),
                )
            }
        }

        composeTestRule.onNodeWithTag(HomeScreenTestTags.NOTIFICATIONS_TAB_HEADING).assertIsDisplayed()
        composeTestRule.onNodeWithTag(NotificationsTestTags.card(1)).assertIsDisplayed()
    }

    @Test
    fun `shows the heading and intro`() {
        show(NotificationsViewState(isLoading = false))

        composeTestRule.onNodeWithTag(NotificationsTestTags.HEADING).assertIsDisplayed()
        composeTestRule
            .onNodeWithTag(NotificationsTestTags.INTRO)
            .assertTextContains("View updates about your catch records, submissions and sync status")
    }

    @Test
    fun `heading carries heading semantics`() {
        show(NotificationsViewState(isLoading = false))

        val config = composeTestRule.onNodeWithTag(NotificationsTestTags.HEADING).fetchSemanticsNode().config
        assertTrue(config.getOrNull(SemanticsProperties.Heading) != null)
    }

    @Test
    fun `an empty history shows the empty state`() {
        show(NotificationsViewState(isLoading = false))

        composeTestRule.onNodeWithTag(NotificationsTestTags.EMPTY).assertIsDisplayed()
        composeTestRule.onNodeWithText("You have no notifications yet").assertIsDisplayed()
    }

    @Test
    fun `loading shows neither empty state nor error`() {
        show(NotificationsViewState(isLoading = true))

        composeTestRule.onNodeWithTag(NotificationsTestTags.HEADING).assertIsDisplayed()
        composeTestRule.onAllNodesWithTag(NotificationsTestTags.EMPTY).assertCountEquals(0)
        composeTestRule.onAllNodesWithTag(NotificationsTestTags.ERROR).assertCountEquals(0)
    }

    @Test
    fun `an error shows the load error message`() {
        show(NotificationsViewState(isLoading = false, hasError = true))

        composeTestRule.onNodeWithTag(NotificationsTestTags.ERROR).assertIsDisplayed()
        composeTestRule.onNodeWithText("We could not load your notifications. Try again later.").assertIsDisplayed()
    }

    @Test
    fun `a submitted card reads label time title and body as one node`() {
        show(
            NotificationsViewState(
                isLoading = false,
                items = listOf(NotificationHistoryItem(1, NotificationType.SubmittedSingle, time)),
            ),
        )

        val card = composeTestRule.onNodeWithTag(NotificationsTestTags.card(1))
        card.assertIsDisplayed()
        val text =
            card
                .fetchSemanticsNode()
                .config
                .getOrNull(SemanticsProperties.Text)
                .orEmpty()
                .map { it.text }
        assertEquals(
            listOf(
                "Record submitted",
                "18/04/2026 9:41AM",
                "Catch Records - Record Submitted",
                "Your catch record has been submitted.",
            ),
            text,
        )
    }

    @Test
    fun `a connection restored card shows its generic text`() {
        show(
            NotificationsViewState(
                isLoading = false,
                items = listOf(NotificationHistoryItem(7, NotificationType.ConnectionRestored, time)),
            ),
        )

        composeTestRule.onNodeWithTag(NotificationsTestTags.card(7)).assertIsDisplayed()
        composeTestRule.onNodeWithText("Connection restored").assertIsDisplayed()
        composeTestRule
            .onNodeWithText("We're sending your catch records. One or more records may be submitted late.")
            .assertIsDisplayed()
    }

    @Test
    fun `cards are listed in the given order and the footer follows`() {
        show(
            NotificationsViewState(
                isLoading = false,
                items =
                    listOf(
                        NotificationHistoryItem(2, NotificationType.SubmittedMultiple, time + 1),
                        NotificationHistoryItem(1, NotificationType.SubmittedSingle, time),
                    ),
            ),
        )

        val first =
            composeTestRule
                .onNodeWithTag(NotificationsTestTags.card(2))
                .fetchSemanticsNode()
                .boundsInRoot.top
        val second =
            composeTestRule
                .onNodeWithTag(NotificationsTestTags.card(1))
                .fetchSemanticsNode()
                .boundsInRoot.top
        assertTrue(first < second)
        scrollTo(NotificationsTestTags.ROYAL_CREST)
        composeTestRule.onNodeWithTag(NotificationsTestTags.ROYAL_CREST).assertIsDisplayed()
    }
}
