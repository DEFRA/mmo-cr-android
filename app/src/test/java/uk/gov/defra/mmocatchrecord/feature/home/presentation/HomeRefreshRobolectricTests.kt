package uk.gov.defra.mmocatchrecord.feature.home.presentation

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import uk.gov.defra.mmocatchrecord.R
import uk.gov.defra.mmocatchrecord.common.design.MmoTheme
import uk.gov.defra.mmocatchrecord.common.design.RecordStatusTag
import uk.gov.defra.mmocatchrecord.core.architecture.UiStatus
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.DmyDate
import uk.gov.defra.mmocatchrecord.feature.home.domain.CatchRecordSummary
import uk.gov.defra.mmocatchrecord.feature.home.domain.HomeSummary

/** Compose coverage of the manual refresh control and server-only rows on Home (ADR 0028). */
@RunWith(RobolectricTestRunner::class)
class HomeRefreshRobolectricTests {
    @get:Rule
    val composeTestRule = createComposeRule()

    private val draftRow = CatchRecordSummary("3", null, "ACHILLES", null, RecordStatusTag.Draft)

    private fun setContent(
        records: List<CatchRecordSummary> = listOf(draftRow),
        refresh: RefreshState = RefreshState.Idle,
        onRefresh: () -> Unit = {},
        fontScale: Float = 1f,
        pullEnabled: Boolean = true,
    ) {
        val state =
            HomeViewState(
                status = UiStatus.Content(HomeSummary(records)),
                refresh = refresh,
                isRecordPullEnabled = pullEnabled,
            )
        composeTestRule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                MmoTheme {
                    HomeScreenContent(
                        state = state,
                        currentLanguage = "en",
                        onLanguageToggle = {},
                        isOffline = false,
                        selectedTab = 0,
                        onTabSelected = {},
                        onSignOut = {},
                        onCreateCatchRecord = {},
                        onResumeDraft = {},
                        onRefresh = onRefresh,
                    )
                }
            }
        }
    }

    private fun context(): Context = ApplicationProvider.getApplicationContext()

    private fun scrollTo(tag: String) {
        composeTestRule
            .onNodeWithTag(HomeScreenTestTags.TAB_LIST)
            .performScrollToNode(hasTestTag(tag))
    }

    @Test
    fun `the refresh button is visible, at least 48dp tall and invokes the callback`() {
        var refreshes = 0
        setContent(onRefresh = { refreshes++ })

        scrollTo(HomeScreenTestTags.REFRESH_ACTION)
        composeTestRule
            .onNodeWithTag(HomeScreenTestTags.REFRESH_ACTION)
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertTextEquals("Refresh records")
            .performClick()

        assertEquals(1, refreshes)
    }

    @Test
    fun `the refresh button is not shown when the record pull is disabled`() {
        setContent(pullEnabled = false)

        composeTestRule.onNodeWithTag(HomeScreenTestTags.REFRESH_ACTION).assertDoesNotExist()
    }

    @Test
    fun `a sign-in-required refresh status is announced in a polite live region`() {
        setContent(refresh = RefreshState.SignInRequired)

        scrollTo(HomeScreenTestTags.REFRESH_ACTION)
        composeTestRule
            .onNodeWithTag(HomeScreenTestTags.REFRESH_STATUS)
            .assertTextEquals("Sign in again to refresh records.")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
    }

    @Test
    fun `the refresh button stays reachable at 200 percent font scale`() {
        setContent(fontScale = 2f)

        scrollTo(HomeScreenTestTags.REFRESH_ACTION)
        composeTestRule
            .onNodeWithTag(HomeScreenTestTags.REFRESH_ACTION)
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun `the refresh button is disabled while refreshing`() {
        setContent(refresh = RefreshState.Refreshing)

        scrollTo(HomeScreenTestTags.REFRESH_ACTION)
        composeTestRule.onNodeWithTag(HomeScreenTestTags.REFRESH_ACTION).assertIsNotEnabled()
    }

    private fun assertRefreshAnnouncement(
        state: RefreshState,
        resId: Int,
    ) {
        setContent(refresh = state)

        scrollTo(HomeScreenTestTags.REFRESH_ACTION)
        composeTestRule
            .onNodeWithTag(HomeScreenTestTags.REFRESH_STATUS)
            .assertTextEquals(context().getString(resId))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
    }

    @Test
    fun `refreshing is announced in a polite live region`() =
        assertRefreshAnnouncement(RefreshState.Refreshing, R.string.records_refreshing)

    @Test
    fun `updated is announced in a polite live region`() =
        assertRefreshAnnouncement(RefreshState.Updated, R.string.records_refreshed)

    @Test
    fun `offline is announced in a polite live region`() =
        assertRefreshAnnouncement(RefreshState.Offline, R.string.records_refresh_offline)

    @Test
    fun `failed is announced in a polite live region`() =
        assertRefreshAnnouncement(RefreshState.Failed, R.string.records_refresh_failed)

    @Test
    fun `an idle refresh state shows an empty status`() {
        setContent(refresh = RefreshState.Idle)

        scrollTo(HomeScreenTestTags.REFRESH_ACTION)
        composeTestRule.onNodeWithTag(HomeScreenTestTags.REFRESH_STATUS).assertTextEquals("")
    }

    @Test
    fun `a server-only row is shown but has no click action`() {
        val remote =
            CatchRecordSummary(
                id = "remote_s1",
                catchRecordReference = "MMO-REF-009",
                vesselId = "v",
                tripEndDate = DmyDate(9, 1, 2026),
                status = RecordStatusTag.Submitted,
                vesselName = "ACHILLES",
                serverCatchRecordId = "s1",
                isRemoteOnly = true,
            )
        setContent(records = listOf(remote))

        scrollTo(CatchRecordsListSectionTestTags.row("remote_s1"))
        composeTestRule
            .onNodeWithTag(CatchRecordsListSectionTestTags.row("remote_s1"))
            .assertIsDisplayed()
            .assertHasNoClickAction()
    }
}
