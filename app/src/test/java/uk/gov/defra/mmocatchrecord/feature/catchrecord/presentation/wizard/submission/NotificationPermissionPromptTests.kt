package uk.gov.defra.mmocatchrecord.feature.catchrecord.presentation.wizard.submission

import android.content.Context
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.core.app.ActivityOptionsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import uk.gov.defra.mmocatchrecord.common.design.MmoTheme

/** Stateful permission logic of [NotificationPermissionPrompt], with launches counted by a fake registry. */
@RunWith(RobolectricTestRunner::class)
class NotificationPermissionPromptTests {
    @get:Rule
    val composeTestRule = createComposeRule()

    private val registry = CountingRegistry()
    private val owner =
        object : ActivityResultRegistryOwner {
            override val activityResultRegistry: ActivityResultRegistry = registry
        }
    private var granted = false
    private var rationale = false
    private val lifecycleOwner =
        object : LifecycleOwner {
            val registry = LifecycleRegistry.createUnsafe(this)
            override val lifecycle: Lifecycle get() = registry
        }

    @Composable
    private fun Prompt() {
        CompositionLocalProvider(
            LocalActivityResultRegistryOwner provides owner,
            LocalLifecycleOwner provides lifecycleOwner,
        ) {
            MmoTheme {
                NotificationPermissionPrompt(
                    isGranted = { _: Context -> granted },
                    shouldShowRationale = { _: Context -> rationale },
                )
            }
        }
    }

    private fun resume() {
        composeTestRule.runOnUiThread {
            lifecycleOwner.registry.currentState = Lifecycle.State.STARTED
            lifecycleOwner.registry.currentState = Lifecycle.State.RESUMED
        }
        composeTestRule.waitForIdle()
    }

    @Test
    fun requestsExactlyOnceOnFirstCompositionWithoutShowingTheRationale() {
        composeTestRule.setContent { Prompt() }
        composeTestRule.waitForIdle()

        assertEquals(1, registry.launches)
        composeTestRule.onNodeWithTag(NotificationPermissionPromptTestTags.RATIONALE).assertDoesNotExist()
    }

    @Test
    fun doesNotRequestAgainAfterStateRestoration() {
        val restorationTester = StateRestorationTester(composeTestRule)
        restorationTester.setContent { Prompt() }
        composeTestRule.waitForIdle()
        assertEquals(1, registry.launches)

        restorationTester.emulateSavedInstanceStateRestore()
        composeTestRule.waitForIdle()

        assertEquals(1, registry.launches)
    }

    @Test
    fun whenARationaleIsRequiredItShowsInsetTextAndButtonAndDoesNotAutoLaunch() {
        rationale = true
        composeTestRule.setContent { Prompt() }
        composeTestRule.waitForIdle()

        assertEquals(0, registry.launches)
        composeTestRule.onNodeWithTag(NotificationPermissionPromptTestTags.RATIONALE).assertIsDisplayed()
        composeTestRule.onNodeWithTag(NotificationPermissionPromptTestTags.ACTION).assertIsDisplayed().performClick()
        assertEquals(1, registry.launches)
    }

    @Test
    fun theRationaleDisappearsAfterTheUserRespondsToTheSystemDialog() {
        rationale = true
        composeTestRule.setContent { Prompt() }
        composeTestRule.onNodeWithTag(NotificationPermissionPromptTestTags.ACTION).performClick()

        composeTestRule.runOnUiThread { registry.respond(granted = false) }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag(NotificationPermissionPromptTestTags.RATIONALE).assertDoesNotExist()
        assertEquals(1, registry.launches)
    }

    @Test
    fun theRationaleHidesOnResumeOnceNotificationsWereAllowedInSettings() {
        rationale = true
        composeTestRule.setContent { Prompt() }
        composeTestRule.onNodeWithTag(NotificationPermissionPromptTestTags.RATIONALE).assertIsDisplayed()

        granted = true
        resume()

        composeTestRule.onNodeWithTag(NotificationPermissionPromptTestTags.RATIONALE).assertDoesNotExist()
    }

    @Test
    fun theRationaleStaysOnResumeWhileStillNotGranted() {
        rationale = true
        composeTestRule.setContent { Prompt() }

        resume()

        composeTestRule.onNodeWithTag(NotificationPermissionPromptTestTags.RATIONALE).assertIsDisplayed()
    }

    @Test
    fun grantingThroughTheSystemDialogHidesTheRationale() {
        rationale = true
        composeTestRule.setContent { Prompt() }
        composeTestRule.onNodeWithTag(NotificationPermissionPromptTestTags.ACTION).performClick()

        composeTestRule.runOnUiThread { registry.respond(granted = true) }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag(NotificationPermissionPromptTestTags.RATIONALE).assertDoesNotExist()
    }

    private class CountingRegistry : ActivityResultRegistry() {
        var launches = 0
        private var lastRequestCode = 0

        override fun <I : Any?, O : Any?> onLaunch(
            requestCode: Int,
            contract: ActivityResultContract<I, O>,
            input: I,
            options: ActivityOptionsCompat?,
        ) {
            launches++
            lastRequestCode = requestCode
        }

        fun respond(granted: Boolean) {
            dispatchResult(lastRequestCode, granted)
        }
    }
}
