package uk.gov.defra.mmocatchrecord.feature.signin.presentation

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import uk.gov.defra.mmocatchrecord.R
import uk.gov.defra.mmocatchrecord.common.design.AppLanguageProvider
import uk.gov.defra.mmocatchrecord.common.design.MmoTheme
import uk.gov.defra.mmocatchrecord.core.architecture.UiStatus
import uk.gov.defra.mmocatchrecord.core.connectivity.ConnectivityViewModel
import uk.gov.defra.mmocatchrecord.core.connectivity.FakeConnectivityObserver
import uk.gov.defra.mmocatchrecord.core.language.AppLanguage
import uk.gov.defra.mmocatchrecord.core.language.AppLanguageViewModel
import uk.gov.defra.mmocatchrecord.core.language.FakeAppLanguageRepository
import uk.gov.defra.mmocatchrecord.feature.signin.data.FakeSignInRepository
import uk.gov.defra.mmocatchrecord.feature.signin.domain.SignInUseCase

/** Robolectric coverage is needed because instrumented coverage is not merged into Kover/SonarCloud.
 * Below-the-fold assertions scroll through the tall sign-in content. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class SignInScreenTests {
    @get:Rule
    val composeTestRule = createComposeRule()

    @Before
    fun setUp() {
        Dispatchers.setMain(StandardTestDispatcher())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `blank field errors show inline with the Error prefix announced on each field`() {
        composeTestRule.setContent {
            MmoTheme {
                SignInContent(
                    state =
                        SignInViewState(
                            usernameError = R.string.signin_error_email_blank,
                            passwordError = R.string.signin_error_password_blank,
                        ),
                    currentLanguage = "en",
                    onLanguageToggle = {},
                    onUsernameChanged = {},
                    onPasswordChanged = {},
                    onSubmit = {},
                )
            }
        }

        listOf(SignInScreenTestTags.USERNAME_FIELD, SignInScreenTestTags.PASSWORD_FIELD).forEach { tag ->
            composeTestRule
                .onNodeWithTag("${tag}_${SignInScreenTestTags.INLINE_ERROR_SUFFIX}", useUnmergedTree = true)
                .performScrollTo()
                .assertIsDisplayed()
        }
        composeTestRule
            .onNodeWithContentDescription("Error: Enter your email address.")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        composeTestRule
            .onNodeWithTag(SignInScreenTestTags.USERNAME_FIELD)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Error, "Error: Enter your email address."))
        composeTestRule
            .onNodeWithTag(SignInScreenTestTags.PASSWORD_FIELD)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Error, "Error: Enter your password."))
        composeTestRule.onNodeWithTag(SignInScreenTestTags.ERROR_MESSAGE).assertDoesNotExist()
    }

    @Test
    fun `the session-save notice shows with the Error prefix and is announced politely`() {
        composeTestRule.setContent {
            MmoTheme {
                SignInContent(
                    state = SignInViewState(),
                    currentLanguage = "en",
                    onLanguageToggle = {},
                    onUsernameChanged = {},
                    onPasswordChanged = {},
                    onSubmit = {},
                    sessionNoticeRes = R.string.signin_error_session_save_failed,
                )
            }
        }

        val message =
            "We could not save your sign-in on this device. Check that your device has free storage space, " +
                "then try again."
        composeTestRule.onNodeWithTag(SignInScreenTestTags.SESSION_NOTICE).performScrollTo().assertIsDisplayed()
        composeTestRule
            .onNodeWithContentDescription("Error: $message")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
    }

    @Test
    fun `no session notice shows by default`() {
        composeTestRule.setContent {
            MmoTheme {
                SignInContent(
                    state = SignInViewState(),
                    currentLanguage = "en",
                    onLanguageToggle = {},
                    onUsernameChanged = {},
                    onPasswordChanged = {},
                    onSubmit = {},
                )
            }
        }

        composeTestRule.onNodeWithTag(SignInScreenTestTags.SESSION_NOTICE).assertDoesNotExist()
    }

    @Test
    fun `incorrect credentials flag both fields with the same message and no inline field error`() {
        composeTestRule.setContent {
            MmoTheme {
                SignInContent(
                    state =
                        SignInViewState(
                            error = SignInError(R.string.signin_error_invalid_credentials, isRetryable = false),
                        ),
                    currentLanguage = "en",
                    onLanguageToggle = {},
                    onUsernameChanged = {},
                    onPasswordChanged = {},
                    onSubmit = {},
                )
            }
        }

        val expected = "Error: The email address or password you entered is incorrect."
        listOf(SignInScreenTestTags.USERNAME_FIELD, SignInScreenTestTags.PASSWORD_FIELD).forEach { tag ->
            composeTestRule
                .onNodeWithTag(tag)
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Error, expected))
            composeTestRule
                .onNodeWithTag("${tag}_${SignInScreenTestTags.INLINE_ERROR_SUFFIX}", useUnmergedTree = true)
                .assertDoesNotExist()
        }
        composeTestRule.onNodeWithTag(SignInScreenTestTags.ERROR_MESSAGE).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `the error copy follows the in-app welsh toggle rather than the device locale`() {
        composeTestRule.setContent {
            MmoTheme {
                AppLanguageProvider(language = "cy") {
                    SignInContent(
                        state =
                            SignInViewState(
                                error = SignInError(R.string.signin_error_generic, isRetryable = true),
                            ),
                        currentLanguage = "cy",
                        onLanguageToggle = {},
                        onUsernameChanged = {},
                        onPasswordChanged = {},
                        onSubmit = {},
                    )
                }
            }
        }

        // Resolving in composition is what makes the Welsh copy reachable at all (B1).
        composeTestRule
            .onNodeWithText("Aeth rhywbeth o'i le. Rhowch gynnig arall ar fewngofnodi.")
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun `sign in content renders fields, header, trouble section and the expandable details`() {
        composeTestRule.setContent {
            MmoTheme {
                SignInContent(
                    state = SignInViewState(username = "james.wilson@company.co.uk", password = ""),
                    currentLanguage = "en",
                    onLanguageToggle = {},
                    onUsernameChanged = {},
                    onPasswordChanged = {},
                    onSubmit = {},
                )
            }
        }

        composeTestRule.onNodeWithTag(SignInScreenTestTags.USERNAME_FIELD).performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag(SignInScreenTestTags.PASSWORD_FIELD).performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag(SignInScreenTestTags.SUBMIT_ACTION).performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("CYM").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Having trouble signing in?").performScrollTo().assertIsDisplayed()

        composeTestRule.onNodeWithText("Create an account").performScrollTo().performClick()
        composeTestRule.onNodeWithText("Vessel owner:").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Skipper or agent:").performScrollTo().assertIsDisplayed()

        composeTestRule.onNodeWithText("Forgotten your password?").performScrollTo().performClick()
    }

    @Test
    fun `typing into the username and password fields updates the controlled state`() {
        var state by mutableStateOf(SignInViewState())
        composeTestRule.setContent {
            MmoTheme {
                SignInContent(
                    state = state,
                    currentLanguage = "en",
                    onLanguageToggle = {},
                    onUsernameChanged = { state = state.copy(username = it) },
                    onPasswordChanged = { state = state.copy(password = it) },
                    onSubmit = {},
                )
            }
        }

        composeTestRule.onNodeWithTag(SignInScreenTestTags.USERNAME_FIELD).performScrollTo().performTextInput("alice")
        composeTestRule.onNodeWithTag(SignInScreenTestTags.PASSWORD_FIELD).performScrollTo().performTextInput("secret")

        assertEquals("alice", state.username)
        assertEquals("secret", state.password)
    }

    @Test
    fun `an error state shows the error message and a welsh language shows the english toggle label`() {
        var toggled = false
        composeTestRule.setContent {
            MmoTheme {
                SignInContent(
                    state =
                        SignInViewState(
                            error = SignInError(R.string.signin_error_generic, isRetryable = true),
                        ),
                    currentLanguage = "cy",
                    onLanguageToggle = { toggled = true },
                    onUsernameChanged = {},
                    onPasswordChanged = {},
                    onSubmit = {},
                )
            }
        }

        composeTestRule.onNodeWithTag(SignInScreenTestTags.ERROR_MESSAGE).performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("ENG").performScrollTo().performClick()
        assertTrue(toggled)
    }

    @Test
    fun `submitting shows the loading indicator then the retryable error message on failure`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val repository =
                FakeSignInRepository(accounts = mapOf("alice@example.com" to "valid-fixture-input"))
            val viewModel =
                SignInViewModel(
                    SignInUseCase(repository),
                    defaultDispatcher = dispatcher,
                )

            composeTestRule.setContent {
                MmoTheme {
                    val state by viewModel.state.collectAsState()
                    SignInContent(
                        state = state,
                        currentLanguage = "en",
                        onLanguageToggle = {},
                        onUsernameChanged = { viewModel.dispatch(SignInEvent.UsernameChanged(it)) },
                        onPasswordChanged = { viewModel.dispatch(SignInEvent.PasswordChanged(it)) },
                        onSubmit = { viewModel.dispatch(SignInEvent.SubmitRequested) },
                    )
                }
            }

            composeTestRule
                .onNodeWithTag(
                    SignInScreenTestTags.USERNAME_FIELD,
                ).performScrollTo()
                .performTextInput("alice")
            composeTestRule.onNodeWithTag(SignInScreenTestTags.PASSWORD_FIELD).performScrollTo().performTextInput("x")
            composeTestRule.onNodeWithTag(SignInScreenTestTags.SUBMIT_ACTION).performScrollTo().performClick()
            composeTestRule.waitForIdle()
            assertTrue(viewModel.state.value.status is UiStatus.Loading)

            testScheduler.advanceUntilIdle()
            composeTestRule.waitForIdle()

            composeTestRule.onNodeWithTag(SignInScreenTestTags.ERROR_MESSAGE).performScrollTo().assertIsDisplayed()
            assertFalse(viewModel.state.value.status is UiStatus.Loading)
        }

    @Test
    fun `the stateful screen wrapper wires the real view models and navigates on success`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val repository = FakeSignInRepository()
            val viewModel =
                SignInViewModel(
                    SignInUseCase(repository),
                    defaultDispatcher = dispatcher,
                )
            val languageViewModel = AppLanguageViewModel(FakeAppLanguageRepository())
            val connectivityViewModel = ConnectivityViewModel(FakeConnectivityObserver()) { true }
            var signedIn = false

            composeTestRule.setContent {
                MmoTheme {
                    SignInScreen(
                        onSignedIn = { signedIn = true },
                        viewModel = viewModel,
                        languageViewModel = languageViewModel,
                        connectivityViewModel = connectivityViewModel,
                    )
                }
            }

            composeTestRule.onNodeWithTag(SignInScreenTestTags.SCREEN).assertIsDisplayed()
            composeTestRule
                .onNodeWithTag(
                    SignInScreenTestTags.USERNAME_FIELD,
                ).performScrollTo()
                .performTextInput("alice")
            composeTestRule.onNodeWithTag(SignInScreenTestTags.PASSWORD_FIELD).performScrollTo().performTextInput("x")
            composeTestRule.onNodeWithTag(SignInScreenTestTags.SUBMIT_ACTION).performScrollTo().performClick()
            testScheduler.advanceUntilIdle()
            composeTestRule.waitForIdle()

            assertTrue(signedIn)
            assertEquals(AppLanguage.ENGLISH, languageViewModel.language.value)
        }

    @Test
    fun `the preview composable renders without crashing`() {
        composeTestRule.setContent {
            SignInScreenPreview()
        }
        composeTestRule.onNodeWithTag(SignInScreenTestTags.USERNAME_FIELD).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `forgotten password opens the reset journey and is disabled while signing in`() {
        var opened = 0
        var state by mutableStateOf(SignInViewState())
        composeTestRule.setContent {
            MmoTheme {
                SignInContent(
                    state = state,
                    currentLanguage = "en",
                    onLanguageToggle = {},
                    onUsernameChanged = {},
                    onPasswordChanged = {},
                    onSubmit = {},
                    onForgottenPassword = { opened++ },
                )
            }
        }

        composeTestRule.onNodeWithTag(SignInScreenTestTags.FORGOTTEN_PASSWORD).performScrollTo().performClick()
        assertEquals(1, opened)

        state = SignInViewState(status = UiStatus.Loading)
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag(SignInScreenTestTags.FORGOTTEN_PASSWORD).performScrollTo().assertIsNotEnabled()
        composeTestRule.onNodeWithTag(SignInScreenTestTags.FORGOTTEN_PASSWORD).performClick()
        assertEquals(1, opened)
    }

    @Test
    fun `offline shows the notice, blocks sign in and the notice action re-checks`() {
        var rechecks = 0
        var offline by mutableStateOf(true)
        composeTestRule.setContent {
            MmoTheme {
                SignInContent(
                    state = SignInViewState(),
                    currentLanguage = "en",
                    onLanguageToggle = {},
                    onUsernameChanged = {},
                    onPasswordChanged = {},
                    onSubmit = {},
                    isOffline = offline,
                    onRecheckConnection = { rechecks++ },
                )
            }
        }

        composeTestRule.onNodeWithTag("gds_offline_notice").assertIsDisplayed()
        composeTestRule.onNodeWithTag("gds_offline_notice_action").performClick()
        assertEquals(1, rechecks)
        composeTestRule.onNodeWithTag(SignInScreenTestTags.SUBMIT_ACTION).performScrollTo().assertIsNotEnabled()

        offline = false
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("gds_offline_notice").assertDoesNotExist()
        composeTestRule.onNodeWithTag(SignInScreenTestTags.SUBMIT_ACTION).performScrollTo().assertIsEnabled()
    }

    @Test
    fun `the stateful wrapper shows the offline notice from the connectivity view model`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val connectivity = ConnectivityViewModel(FakeConnectivityObserver(initiallyOnline = false)) { false }
            val viewModel = SignInViewModel(SignInUseCase(FakeSignInRepository()), defaultDispatcher = dispatcher)
            val languageViewModel = AppLanguageViewModel(FakeAppLanguageRepository())
            composeTestRule.setContent {
                MmoTheme {
                    SignInScreen(
                        onSignedIn = {},
                        viewModel = viewModel,
                        languageViewModel = languageViewModel,
                        connectivityViewModel = connectivity,
                    )
                }
            }

            composeTestRule.onNodeWithTag("gds_offline_notice").assertIsDisplayed()
            composeTestRule.onNodeWithTag("gds_offline_notice_action").performClick()
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithTag("gds_offline_notice").assertIsDisplayed()
        }
}
