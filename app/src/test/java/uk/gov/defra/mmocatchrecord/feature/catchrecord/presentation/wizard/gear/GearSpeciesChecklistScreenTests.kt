@file:Suppress("detekt.LargeClass")

package uk.gov.defra.mmocatchrecord.feature.catchrecord.presentation.wizard.gear

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import uk.gov.defra.mmocatchrecord.common.design.INVALID_INPUT_MESSAGE_TAG_SUFFIX
import uk.gov.defra.mmocatchrecord.common.design.MmoTheme
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.CatchRecordDraft
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.DraftStatus
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.GearUse
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.PortSelection
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.PortSelectionMode
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.SpeciesWeightEntry
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.referencedata.GearType
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.referencedata.Species
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.referencedata.SpeciesWeightPrecision
import uk.gov.defra.mmocatchrecord.feature.catchrecord.presentation.wizard.flow.CatchRecordFlowEvent
import uk.gov.defra.mmocatchrecord.feature.catchrecord.presentation.wizard.flow.CatchRecordFlowViewModel
import uk.gov.defra.mmocatchrecord.feature.catchrecord.presentation.wizard.flow.FakeCatchRecordDraftRepository
import uk.gov.defra.mmocatchrecord.feature.catchrecord.presentation.wizard.flow.FakeCatchRecordSubmissionRepository
import uk.gov.defra.mmocatchrecord.feature.catchrecord.presentation.wizard.flow.FakeCatchRecordSyncScheduler
import uk.gov.defra.mmocatchrecord.feature.catchrecord.presentation.wizard.flow.FakeNetworkConnectivityChecker
import uk.gov.defra.mmocatchrecord.feature.catchrecord.presentation.wizard.flow.FakeReferenceDataRepository
import uk.gov.defra.mmocatchrecord.feature.catchrecord.presentation.wizard.flow.WizardStep
import uk.gov.defra.mmocatchrecord.feature.catchrecord.presentation.wizard.flow.WizardTestTheme

/**
 * JVM/Robolectric port of the androidTest `GearSpeciesChecklistScreenTest` — see that file's doc comment
 * for why [GearSpeciesChecklistScreenContent] (the public, state-independent content composable) is
 * exercised directly, and the top-level package doc on why a `testDebugUnitTest`-reachable equivalent is
 * needed for the Kover/SonarCloud coverage gate.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class GearSpeciesChecklistScreenTests {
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

    private val seineNets = GearType(id = "gear-seine-nets", name = "Seine nets (not specified)")

    private val cod =
        Species(
            id = "species-cod",
            name = "Atlantic cod (COD)",
            faoCode = "COD",
            weightPrecision = SpeciesWeightPrecision.OneDecimalPlace,
        )

    private val plaice =
        Species(
            id = "species-plaice",
            name = "Plaice (PLE)",
            faoCode = "PLE",
            weightPrecision = SpeciesWeightPrecision.WholeNumber,
            monthlyQuotaKg = 10.0,
        )

    private val speciesList = listOf(cod, plaice)

    private fun gearUseWithAddedSpecies(speciesIds: List<String>) =
        GearUse(
            id = "gear-use-1",
            gearTypeId = seineNets.id,
            statisticalSubRectangleCode = "38E95",
            speciesWeights =
                speciesIds.mapIndexed { index, id ->
                    SpeciesWeightEntry(id = "sw-$index", speciesId = id, confirmedCaught = false)
                },
            confirmedUsedOnTrip = true,
        )

    private fun draftWith(gearUse: GearUse) =
        CatchRecordDraft(
            id = "draft-1",
            vesselId = "vessel-1",
            gearUses = listOf(gearUse),
            modifiedAtEpochMillis = 0L,
            status = DraftStatus.Draft,
        )

    @Test
    fun checkingASpeciesRevealsTheAboveMinimumFieldAndSubmittingSavesIt() {
        var submitted: CatchRecordDraft? = null
        val gearUse = gearUseWithAddedSpecies(listOf(cod.id))
        composeTestRule.setContent {
            MmoTheme {
                GearSpeciesChecklistScreenContent(
                    draft = draftWith(gearUse),
                    gearUse = gearUse,
                    speciesList = speciesList,
                    onRemoveSpeciesRequested = {},
                    onAddAnotherSpecies = {},
                    onSubmit = { submitted = it },
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                )
            }
        }

        composeTestRule.onNodeWithTag("${GearSpeciesChecklistScreenTestTags.CHECKBOX_PREFIX}_0").performClick()
        composeTestRule
            .onNodeWithTag("${GearSpeciesChecklistScreenTestTags.ABOVE_MIN_FIELD_PREFIX}_${cod.id}")
            .performScrollTo()
            .performTextInput("5.5")
        composeTestRule.onNodeWithTag(GearSpeciesChecklistScreenTestTags.SAVE_ACTION).performScrollTo().performClick()

        val savedEntry =
            submitted
                ?.gearUses
                ?.single()
                ?.speciesWeights
                ?.single { it.speciesId == cod.id }
        assertEquals(true, savedEntry?.confirmedCaught)
        assertEquals(5.5, savedEntry?.weightAboveMinimumSizeKg)
    }

    @Test
    fun addBelowMinimumLinkRevealsFieldAndRemoveLinkClearsItAndCollapsesItAgain() {
        val gearUse = gearUseWithAddedSpecies(listOf(cod.id))
        composeTestRule.setContent {
            MmoTheme {
                GearSpeciesChecklistScreenContent(
                    draft = draftWith(gearUse),
                    gearUse = gearUse,
                    speciesList = speciesList,
                    onRemoveSpeciesRequested = {},
                    onAddAnotherSpecies = {},
                    onSubmit = {},
                )
            }
        }

        composeTestRule.onNodeWithTag("${GearSpeciesChecklistScreenTestTags.CHECKBOX_PREFIX}_0").performClick()
        composeTestRule
            .onNodeWithTag("${GearSpeciesChecklistScreenTestTags.ADD_BELOW_MIN_ACTION_PREFIX}_${cod.id}")
            .performClick()
        composeTestRule
            .onNodeWithTag("${GearSpeciesChecklistScreenTestTags.BELOW_MIN_FIELD_PREFIX}_${cod.id}")
            .assertIsDisplayed()

        composeTestRule
            .onNodeWithTag("${GearSpeciesChecklistScreenTestTags.BELOW_MIN_FIELD_PREFIX}_${cod.id}")
            .performTextInput("2")
        composeTestRule
            .onNodeWithTag("${GearSpeciesChecklistScreenTestTags.REMOVE_BELOW_MIN_ACTION_PREFIX}_${cod.id}")
            .performClick()

        composeTestRule
            .onNodeWithTag("${GearSpeciesChecklistScreenTestTags.ADD_BELOW_MIN_ACTION_PREFIX}_${cod.id}")
            .assertIsDisplayed()
    }

    @Test
    fun addDiscardedLinkRevealsFieldAndCanBeSubmittedAlongsideAboveMinimum() {
        var submitted: CatchRecordDraft? = null
        val gearUse = gearUseWithAddedSpecies(listOf(cod.id))
        composeTestRule.setContent {
            MmoTheme {
                GearSpeciesChecklistScreenContent(
                    draft = draftWith(gearUse),
                    gearUse = gearUse,
                    speciesList = speciesList,
                    onRemoveSpeciesRequested = {},
                    onAddAnotherSpecies = {},
                    onSubmit = { submitted = it },
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                )
            }
        }

        composeTestRule.onNodeWithTag("${GearSpeciesChecklistScreenTestTags.CHECKBOX_PREFIX}_0").performClick()
        composeTestRule
            .onNodeWithTag("${GearSpeciesChecklistScreenTestTags.ABOVE_MIN_FIELD_PREFIX}_${cod.id}")
            .performScrollTo()
            .performTextInput("5")
        composeTestRule
            .onNodeWithTag("${GearSpeciesChecklistScreenTestTags.ADD_DISCARDED_ACTION_PREFIX}_${cod.id}")
            .performScrollTo()
            .performClick()
        composeTestRule
            .onNodeWithTag("${GearSpeciesChecklistScreenTestTags.DISCARDED_FIELD_PREFIX}_${cod.id}")
            .performScrollTo()
            .performTextInput("1")
        composeTestRule.onNodeWithTag(GearSpeciesChecklistScreenTestTags.SAVE_ACTION).performScrollTo().performClick()

        val savedEntry =
            submitted
                ?.gearUses
                ?.single()
                ?.speciesWeights
                ?.single { it.speciesId == cod.id }
        assertEquals(1.0, savedEntry?.weightLegallyDiscardedKg)
    }

    @Test
    fun aPreviouslySavedBelowMinimumAndDiscardedWeightReopenAlreadyDisclosedAndPrefilled() {
        val gearUse =
            GearUse(
                id = "gear-use-1",
                gearTypeId = seineNets.id,
                statisticalSubRectangleCode = "38E95",
                speciesWeights =
                    listOf(
                        SpeciesWeightEntry(
                            id = "sw-0",
                            speciesId = cod.id,
                            confirmedCaught = true,
                            weightAboveMinimumSizeKg = 5.5,
                            weightBelowMinimumSizeKg = 2.0,
                            weightLegallyDiscardedKg = 1.5,
                        ),
                    ),
                confirmedUsedOnTrip = true,
            )
        composeTestRule.setContent {
            MmoTheme {
                GearSpeciesChecklistScreenContent(
                    draft = draftWith(gearUse),
                    gearUse = gearUse,
                    speciesList = speciesList,
                    onRemoveSpeciesRequested = {},
                    onAddAnotherSpecies = {},
                    onSubmit = {},
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                )
            }
        }

        // Both optional fields were already disclosed and pre-filled from the saved entry — "Remove"
        // links (not "Add") confirm the dirty-tracking baseline re-derives from the existing weights.
        composeTestRule
            .onNodeWithTag("${GearSpeciesChecklistScreenTestTags.REMOVE_BELOW_MIN_ACTION_PREFIX}_${cod.id}")
            .performScrollTo()
            .assertIsDisplayed()
        composeTestRule
            .onNodeWithTag("${GearSpeciesChecklistScreenTestTags.REMOVE_DISCARDED_ACTION_PREFIX}_${cod.id}")
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun noSpeciesCheckedOnSaveShowsChecklistRequiredError() {
        var submitted: CatchRecordDraft? = null
        val gearUse = gearUseWithAddedSpecies(listOf(cod.id))
        composeTestRule.setContent {
            MmoTheme {
                GearSpeciesChecklistScreenContent(
                    draft = draftWith(gearUse),
                    gearUse = gearUse,
                    speciesList = speciesList,
                    onRemoveSpeciesRequested = {},
                    onAddAnotherSpecies = {},
                    onSubmit = { submitted = it },
                )
            }
        }

        composeTestRule.onNodeWithTag(GearSpeciesChecklistScreenTestTags.SAVE_ACTION).performClick()

        composeTestRule.onNodeWithTag(GearSpeciesChecklistScreenTestTags.CHECKLIST_ERROR).assertIsDisplayed()
        assertNull(submitted)
    }

    @Test
    fun blankMandatoryAboveMinimumFieldShowsRequiredErrorInSummary() {
        val gearUse = gearUseWithAddedSpecies(listOf(cod.id))
        composeTestRule.setContent {
            MmoTheme {
                GearSpeciesChecklistScreenContent(
                    draft = draftWith(gearUse),
                    gearUse = gearUse,
                    speciesList = speciesList,
                    onRemoveSpeciesRequested = {},
                    onAddAnotherSpecies = {},
                    onSubmit = {},
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                )
            }
        }

        composeTestRule.onNodeWithTag("${GearSpeciesChecklistScreenTestTags.CHECKBOX_PREFIX}_0").performClick()
        composeTestRule.onNodeWithTag(GearSpeciesChecklistScreenTestTags.SAVE_ACTION).performScrollTo().performClick()

        composeTestRule.onNodeWithTag(GearSpeciesChecklistScreenTestTags.ERROR_SUMMARY).assertIsDisplayed()
        composeTestRule.onAllNodesWithText("Enter the weight above minimum size retained").onFirst().assertIsDisplayed()
    }

    @Test
    fun blankAboveMinimumFieldBlocksSaveForEveryTickedSpecies() {
        var submitted: CatchRecordDraft? = null
        val gearUse = gearUseWithAddedSpecies(listOf(plaice.id))
        composeTestRule.setContent {
            MmoTheme {
                GearSpeciesChecklistScreenContent(
                    draft = draftWith(gearUse),
                    gearUse = gearUse,
                    speciesList = speciesList,
                    onRemoveSpeciesRequested = {},
                    onAddAnotherSpecies = {},
                    onSubmit = { submitted = it },
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                )
            }
        }

        composeTestRule.onNodeWithTag("${GearSpeciesChecklistScreenTestTags.CHECKBOX_PREFIX}_0").performClick()
        composeTestRule.onNodeWithTag(GearSpeciesChecklistScreenTestTags.SAVE_ACTION).performScrollTo().performClick()

        assertNull(submitted)
        composeTestRule.onNodeWithTag(GearSpeciesChecklistScreenTestTags.ERROR_SUMMARY).assertIsDisplayed()
        composeTestRule.onAllNodesWithText("Enter the weight above minimum size retained").onFirst().assertIsDisplayed()
    }

    private fun enterCodWeightAndSave(weight: String) {
        val gearUse = gearUseWithAddedSpecies(listOf(cod.id))
        composeTestRule.setContent {
            MmoTheme {
                GearSpeciesChecklistScreenContent(
                    draft = draftWith(gearUse),
                    gearUse = gearUse,
                    speciesList = speciesList,
                    onRemoveSpeciesRequested = {},
                    onAddAnotherSpecies = {},
                    onSubmit = {},
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                )
            }
        }

        composeTestRule.onNodeWithTag("${GearSpeciesChecklistScreenTestTags.CHECKBOX_PREFIX}_0").performClick()
        val fieldTag = "${GearSpeciesChecklistScreenTestTags.ABOVE_MIN_FIELD_PREFIX}_${cod.id}"
        val field = composeTestRule.onNodeWithTag(fieldTag).performScrollTo()
        field.performTextInput(weight)
        field.assertTextEquals(weight)
        composeTestRule.onNodeWithTag("${fieldTag}_$INVALID_INPUT_MESSAGE_TAG_SUFFIX").assertDoesNotExist()
        composeTestRule.onNodeWithTag(GearSpeciesChecklistScreenTestTags.SAVE_ACTION).performScrollTo().performClick()
    }

    @Test
    fun twoDecimalPlaceWeightIsAcceptedWhileTypingAndRejectedOnSaveWithAPrecisionError() {
        enterCodWeightAndSave("10.55")

        composeTestRule
            .onAllNodesWithText("Weight for Atlantic cod must be a number with up to 1 decimal place")
            .onFirst()
            .assertIsDisplayed()
    }

    @Test
    fun negativeWeightIsAcceptedWhileTypingAndRejectedOnSaveWithABelowMinimumError() {
        enterCodWeightAndSave("-8")

        composeTestRule
            .onAllNodesWithText("Weight for Atlantic cod must be more than 0kg")
            .onFirst()
            .assertIsDisplayed()
    }

    @Test
    fun nonNumericWeightIsAcceptedWhileTypingAndRejectedOnSaveWithANotANumberError() {
        enterCodWeightAndSave("A1")

        composeTestRule
            .onAllNodesWithText("Weight for Atlantic cod must be a number")
            .onFirst()
            .assertIsDisplayed()
    }

    @Test
    fun weightExceedingTheMonthlyQuotaShowsAMonthlyQuotaError() {
        val gearUse = gearUseWithAddedSpecies(listOf(plaice.id))
        composeTestRule.setContent {
            MmoTheme {
                GearSpeciesChecklistScreenContent(
                    draft = draftWith(gearUse),
                    gearUse = gearUse,
                    speciesList = speciesList,
                    onRemoveSpeciesRequested = {},
                    onAddAnotherSpecies = {},
                    onSubmit = {},
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                )
            }
        }

        composeTestRule.onNodeWithTag("${GearSpeciesChecklistScreenTestTags.CHECKBOX_PREFIX}_0").performClick()
        composeTestRule
            .onNodeWithTag("${GearSpeciesChecklistScreenTestTags.ABOVE_MIN_FIELD_PREFIX}_${plaice.id}")
            .performScrollTo()
            .performTextInput("11")
        composeTestRule.onNodeWithTag(GearSpeciesChecklistScreenTestTags.SAVE_ACTION).performScrollTo().performClick()

        composeTestRule
            .onAllNodesWithText("The weight entered would exceed your quota for this species. Enter a lower weight.")
            .onFirst()
            .assertIsDisplayed()
    }

    @Test
    fun zeroAboveMinimumFieldShowsBelowMinimumRangeError() {
        val gearUse = gearUseWithAddedSpecies(listOf(cod.id))
        composeTestRule.setContent {
            MmoTheme {
                GearSpeciesChecklistScreenContent(
                    draft = draftWith(gearUse),
                    gearUse = gearUse,
                    speciesList = speciesList,
                    onRemoveSpeciesRequested = {},
                    onAddAnotherSpecies = {},
                    onSubmit = {},
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                )
            }
        }

        composeTestRule.onNodeWithTag("${GearSpeciesChecklistScreenTestTags.CHECKBOX_PREFIX}_0").performClick()
        composeTestRule
            .onNodeWithTag("${GearSpeciesChecklistScreenTestTags.ABOVE_MIN_FIELD_PREFIX}_${cod.id}")
            .performScrollTo()
            .performTextInput("0")
        composeTestRule.onNodeWithTag(GearSpeciesChecklistScreenTestTags.SAVE_ACTION).performScrollTo().performClick()

        composeTestRule
            .onAllNodesWithText("Weight for Atlantic cod must be more than 0kg")
            .onFirst()
            .assertIsDisplayed()
    }

    @Test
    fun aboveMinimumFieldOverTheMaximumShowsAboveMaximumRangeError() {
        val gearUse = gearUseWithAddedSpecies(listOf(cod.id))
        composeTestRule.setContent {
            MmoTheme {
                GearSpeciesChecklistScreenContent(
                    draft = draftWith(gearUse),
                    gearUse = gearUse,
                    speciesList = speciesList,
                    onRemoveSpeciesRequested = {},
                    onAddAnotherSpecies = {},
                    onSubmit = {},
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                )
            }
        }

        composeTestRule.onNodeWithTag("${GearSpeciesChecklistScreenTestTags.CHECKBOX_PREFIX}_0").performClick()
        composeTestRule
            .onNodeWithTag("${GearSpeciesChecklistScreenTestTags.ABOVE_MIN_FIELD_PREFIX}_${cod.id}")
            .performScrollTo()
            .performTextInput("10000.1")
        composeTestRule.onNodeWithTag(GearSpeciesChecklistScreenTestTags.SAVE_ACTION).performScrollTo().performClick()

        composeTestRule
            .onAllNodesWithText("Weight for Atlantic cod must be 10,000kg or less")
            .onFirst()
            .assertIsDisplayed()
    }

    @Test
    fun removeASpeciesLinkIsAlwaysEnabledWhenSpeciesAreAdded() {
        val gearUse = gearUseWithAddedSpecies(listOf(cod.id))
        composeTestRule.setContent {
            MmoTheme {
                GearSpeciesChecklistScreenContent(
                    draft = draftWith(gearUse),
                    gearUse = gearUse,
                    speciesList = speciesList,
                    onRemoveSpeciesRequested = {},
                    onAddAnotherSpecies = {},
                    onSubmit = {},
                )
            }
        }

        composeTestRule
            .onNodeWithTag(GearSpeciesChecklistScreenTestTags.REMOVE_SPECIES_ACTION)
            .assertIsDisplayed()
            .assertIsEnabled()
    }

    @Test
    fun removeASpeciesLinkNavigatesToTheRemoveSpeciesPage() {
        var navigated = false
        val gearUse = gearUseWithAddedSpecies(listOf(cod.id, plaice.id))
        composeTestRule.setContent {
            MmoTheme {
                GearSpeciesChecklistScreenContent(
                    draft = draftWith(gearUse),
                    gearUse = gearUse,
                    speciesList = speciesList,
                    onRemoveSpeciesRequested = { navigated = true },
                    onAddAnotherSpecies = {},
                    onSubmit = {},
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                )
            }
        }

        composeTestRule
            .onNodeWithTag(GearSpeciesChecklistScreenTestTags.REMOVE_SPECIES_ACTION)
            .performScrollTo()
            .performClick()

        assertTrue(navigated)
    }

    private fun gearUseWithConfirmedWeight(weightKg: Double) =
        GearUse(
            id = "gear-use-1",
            gearTypeId = seineNets.id,
            statisticalSubRectangleCode = "38E95",
            speciesWeights =
                listOf(
                    SpeciesWeightEntry(
                        id = "sw-0",
                        speciesId = cod.id,
                        confirmedCaught = true,
                        weightAboveMinimumSizeKg = weightKg,
                    ),
                ),
            confirmedUsedOnTrip = true,
        )

    /** BR-XX (ADR 0014, Phase D) dirty-state coverage — weight fields only (checklist selection is excluded). */
    @Test
    fun openingWithAnExistingWeightNeverReportsDirty() {
        var lastDirty = true
        val gearUse = gearUseWithConfirmedWeight(5.5)
        composeTestRule.setContent {
            MmoTheme {
                GearSpeciesChecklistScreenContent(
                    draft = draftWith(gearUse),
                    gearUse = gearUse,
                    speciesList = speciesList,
                    onRemoveSpeciesRequested = {},
                    onAddAnotherSpecies = {},
                    onSubmit = {},
                    onDirtyChanged = { lastDirty = it },
                )
            }
        }

        assertFalse(lastDirty)
    }

    @Test
    fun editingTheAboveMinimumWeightReportsDirty() {
        var lastDirty = false
        val gearUse = gearUseWithConfirmedWeight(5.5)
        composeTestRule.setContent {
            MmoTheme {
                GearSpeciesChecklistScreenContent(
                    draft = draftWith(gearUse),
                    gearUse = gearUse,
                    speciesList = speciesList,
                    onRemoveSpeciesRequested = {},
                    onAddAnotherSpecies = {},
                    onSubmit = {},
                    onDirtyChanged = { lastDirty = it },
                )
            }
        }

        composeTestRule
            .onNodeWithTag("${GearSpeciesChecklistScreenTestTags.ABOVE_MIN_FIELD_PREFIX}_${cod.id}")
            .performTextInput("6")
        composeTestRule.waitForIdle()

        assertTrue(lastDirty)
    }

    @Test
    fun reclearingTheWeightBackToTheSavedValueReportsClean() {
        var lastDirty = false
        val gearUse = gearUseWithConfirmedWeight(5.5)
        composeTestRule.setContent {
            MmoTheme {
                GearSpeciesChecklistScreenContent(
                    draft = draftWith(gearUse),
                    gearUse = gearUse,
                    speciesList = speciesList,
                    onRemoveSpeciesRequested = {},
                    onAddAnotherSpecies = {},
                    onSubmit = {},
                    onDirtyChanged = { lastDirty = it },
                )
            }
        }

        composeTestRule
            .onNodeWithTag("${GearSpeciesChecklistScreenTestTags.ABOVE_MIN_FIELD_PREFIX}_${cod.id}")
            .performTextClearance()
        composeTestRule
            .onNodeWithTag("${GearSpeciesChecklistScreenTestTags.ABOVE_MIN_FIELD_PREFIX}_${cod.id}")
            .performTextInput("5.5")
        composeTestRule.waitForIdle()

        assertFalse(lastDirty)
    }

    @Test
    fun togglingTheChecklistSelectionAloneDoesNotReportDirty() {
        var lastDirty = true
        val gearUse = gearUseWithAddedSpecies(listOf(cod.id))
        composeTestRule.setContent {
            MmoTheme {
                GearSpeciesChecklistScreenContent(
                    draft = draftWith(gearUse),
                    gearUse = gearUse,
                    speciesList = speciesList,
                    onRemoveSpeciesRequested = {},
                    onAddAnotherSpecies = {},
                    onSubmit = {},
                    onDirtyChanged = { lastDirty = it },
                )
            }
        }

        composeTestRule.onNodeWithTag("${GearSpeciesChecklistScreenTestTags.CHECKBOX_PREFIX}_0").performClick()
        composeTestRule.waitForIdle()

        assertFalse(lastDirty)
    }

    @Test
    fun savingNavigatesToAFreshInstanceThatStartsClean() {
        var lastDirty = false
        composeTestRule.setContent {
            MmoTheme {
                var submitted by remember { mutableStateOf<CatchRecordDraft?>(null) }
                val gearUse = gearUseWithConfirmedWeight(5.5)
                if (submitted == null) {
                    GearSpeciesChecklistScreenContent(
                        draft = draftWith(gearUse),
                        gearUse = gearUse,
                        speciesList = speciesList,
                        onRemoveSpeciesRequested = {},
                        onAddAnotherSpecies = {},
                        onSubmit = { submitted = it },
                        onDirtyChanged = { lastDirty = it },
                        modifier = Modifier.verticalScroll(rememberScrollState()),
                    )
                } else {
                    // A fresh instance for the re-entered edit route — see DepartureDateScreen's equivalent comment.
                    val updatedGearUse = requireNotNull(submitted).gearUses.single()
                    GearSpeciesChecklistScreenContent(
                        draft = requireNotNull(submitted),
                        gearUse = updatedGearUse,
                        speciesList = speciesList,
                        onRemoveSpeciesRequested = {},
                        onAddAnotherSpecies = {},
                        onSubmit = {},
                        onDirtyChanged = { lastDirty = it },
                    )
                }
            }
        }

        composeTestRule
            .onNodeWithTag("${GearSpeciesChecklistScreenTestTags.ABOVE_MIN_FIELD_PREFIX}_${cod.id}")
            .performScrollTo()
            .performTextClearance()
        composeTestRule
            .onNodeWithTag("${GearSpeciesChecklistScreenTestTags.ABOVE_MIN_FIELD_PREFIX}_${cod.id}")
            .performScrollTo()
            .performTextInput("6")
        composeTestRule.waitForIdle()
        assertTrue(lastDirty)
        composeTestRule.onNodeWithTag(GearSpeciesChecklistScreenTestTags.SAVE_ACTION).performScrollTo().performClick()
        composeTestRule.waitForIdle()

        assertFalse(lastDirty)
    }

    @Test
    fun screenPreviewRendersWithoutError() {
        // CatchRecordWizardScaffold resolves its language/connectivity state from Hilt view models unless
        // LocalInspectionMode is true (see that composable's doc comment) — providing it here mirrors what
        // Android Studio's own @Preview renderer does, letting this Preview composable run under plain
        // Robolectric without a Hilt component.
        composeTestRule.setContent {
            CompositionLocalProvider(LocalInspectionMode provides true) {
                GearSpeciesChecklistScreenPreview()
            }
        }

        composeTestRule.onNodeWithTag(GearSpeciesChecklistScreenTestTags.SCREEN).assertIsDisplayed()
    }

    @Test
    fun zeroBelowMinimumFieldShowsBelowMinimumRangeError() {
        val gearUse = gearUseWithAddedSpecies(listOf(cod.id))
        composeTestRule.setContent {
            MmoTheme {
                GearSpeciesChecklistScreenContent(
                    draft = draftWith(gearUse),
                    gearUse = gearUse,
                    speciesList = speciesList,
                    onRemoveSpeciesRequested = {},
                    onAddAnotherSpecies = {},
                    onSubmit = {},
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                )
            }
        }

        composeTestRule.onNodeWithTag("${GearSpeciesChecklistScreenTestTags.CHECKBOX_PREFIX}_0").performClick()
        composeTestRule
            .onNodeWithTag("${GearSpeciesChecklistScreenTestTags.ABOVE_MIN_FIELD_PREFIX}_${cod.id}")
            .performScrollTo()
            .performTextInput("5")
        composeTestRule
            .onNodeWithTag("${GearSpeciesChecklistScreenTestTags.ADD_BELOW_MIN_ACTION_PREFIX}_${cod.id}")
            .performScrollTo()
            .performClick()
        composeTestRule
            .onNodeWithTag("${GearSpeciesChecklistScreenTestTags.BELOW_MIN_FIELD_PREFIX}_${cod.id}")
            .performScrollTo()
            .performTextInput("0")
        composeTestRule.onNodeWithTag(GearSpeciesChecklistScreenTestTags.SAVE_ACTION).performScrollTo().performClick()

        composeTestRule
            .onAllNodesWithText("Weight for Atlantic cod must be more than 0kg")
            .onFirst()
            .assertIsDisplayed()
    }

    @Test
    fun zeroDiscardedFieldShowsBelowMinimumRangeError() {
        val gearUse = gearUseWithAddedSpecies(listOf(cod.id))
        composeTestRule.setContent {
            MmoTheme {
                GearSpeciesChecklistScreenContent(
                    draft = draftWith(gearUse),
                    gearUse = gearUse,
                    speciesList = speciesList,
                    onRemoveSpeciesRequested = {},
                    onAddAnotherSpecies = {},
                    onSubmit = {},
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                )
            }
        }

        composeTestRule.onNodeWithTag("${GearSpeciesChecklistScreenTestTags.CHECKBOX_PREFIX}_0").performClick()
        composeTestRule
            .onNodeWithTag("${GearSpeciesChecklistScreenTestTags.ABOVE_MIN_FIELD_PREFIX}_${cod.id}")
            .performScrollTo()
            .performTextInput("5")
        composeTestRule
            .onNodeWithTag("${GearSpeciesChecklistScreenTestTags.ADD_DISCARDED_ACTION_PREFIX}_${cod.id}")
            .performScrollTo()
            .performClick()
        composeTestRule
            .onNodeWithTag("${GearSpeciesChecklistScreenTestTags.DISCARDED_FIELD_PREFIX}_${cod.id}")
            .performScrollTo()
            .performTextInput("0")
        composeTestRule.onNodeWithTag(GearSpeciesChecklistScreenTestTags.SAVE_ACTION).performScrollTo().performClick()

        composeTestRule
            .onAllNodesWithText("Weight for Atlantic cod must be more than 0kg")
            .onFirst()
            .assertIsDisplayed()
    }

    @Test
    fun wholeNumberSpeciesRejectsATypedDecimalWeightWithAPrecisionError() {
        // AC8: the field must not block typing a ".", so an out-of-precision value can reach validation.
        val gearUse = gearUseWithAddedSpecies(listOf(plaice.id))
        composeTestRule.setContent {
            MmoTheme {
                GearSpeciesChecklistScreenContent(
                    draft = draftWith(gearUse),
                    gearUse = gearUse,
                    speciesList = speciesList,
                    onRemoveSpeciesRequested = {},
                    onAddAnotherSpecies = {},
                    onSubmit = {},
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                )
            }
        }

        composeTestRule.onNodeWithTag("${GearSpeciesChecklistScreenTestTags.CHECKBOX_PREFIX}_0").performClick()
        composeTestRule
            .onNodeWithTag("${GearSpeciesChecklistScreenTestTags.ABOVE_MIN_FIELD_PREFIX}_${plaice.id}")
            .performScrollTo()
            .performTextInput("10.5")
        composeTestRule.onNodeWithTag(GearSpeciesChecklistScreenTestTags.SAVE_ACTION).performScrollTo().performClick()

        composeTestRule
            .onAllNodesWithText("Weight for Plaice must be a whole number")
            .onFirst()
            .assertIsDisplayed()
    }

    @Test
    fun discardedWeightExceedingRetainedWeightShowsADiscardedExceedsRetainedError() {
        // AC7: discarded weight must be strictly lower than the weight above minimum size retained.
        val gearUse = gearUseWithAddedSpecies(listOf(cod.id))
        composeTestRule.setContent {
            MmoTheme {
                GearSpeciesChecklistScreenContent(
                    draft = draftWith(gearUse),
                    gearUse = gearUse,
                    speciesList = speciesList,
                    onRemoveSpeciesRequested = {},
                    onAddAnotherSpecies = {},
                    onSubmit = {},
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                )
            }
        }

        composeTestRule.onNodeWithTag("${GearSpeciesChecklistScreenTestTags.CHECKBOX_PREFIX}_0").performClick()
        composeTestRule
            .onNodeWithTag("${GearSpeciesChecklistScreenTestTags.ABOVE_MIN_FIELD_PREFIX}_${cod.id}")
            .performScrollTo()
            .performTextInput("5")
        composeTestRule
            .onNodeWithTag("${GearSpeciesChecklistScreenTestTags.ADD_DISCARDED_ACTION_PREFIX}_${cod.id}")
            .performScrollTo()
            .performClick()
        composeTestRule
            .onNodeWithTag("${GearSpeciesChecklistScreenTestTags.DISCARDED_FIELD_PREFIX}_${cod.id}")
            .performScrollTo()
            .performTextInput("10")
        composeTestRule.onNodeWithTag(GearSpeciesChecklistScreenTestTags.SAVE_ACTION).performScrollTo().performClick()

        composeTestRule
            .onAllNodesWithText("Weight above minimum size retained must be higher than weight legally discarded")
            .onFirst()
            .assertIsDisplayed()
    }

    @Test
    fun aPreExistingOutOfPrecisionWeightStillShowsAPrecisionErrorOnReopen() {
        val gearUse =
            GearUse(
                id = "gear-use-1",
                gearTypeId = seineNets.id,
                statisticalSubRectangleCode = "38E95",
                speciesWeights =
                    listOf(
                        SpeciesWeightEntry(
                            id = "sw-0",
                            speciesId = plaice.id,
                            confirmedCaught = true,
                            weightAboveMinimumSizeKg = 5.5,
                        ),
                    ),
                confirmedUsedOnTrip = true,
            )
        composeTestRule.setContent {
            MmoTheme {
                GearSpeciesChecklistScreenContent(
                    draft = draftWith(gearUse),
                    gearUse = gearUse,
                    speciesList = speciesList,
                    onRemoveSpeciesRequested = {},
                    onAddAnotherSpecies = {},
                    onSubmit = {},
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                )
            }
        }

        composeTestRule.onNodeWithTag(GearSpeciesChecklistScreenTestTags.SAVE_ACTION).performScrollTo().performClick()

        composeTestRule
            .onAllNodesWithText("Weight for Plaice must be a whole number")
            .onFirst()
            .assertIsDisplayed()
    }

    @Test
    fun weightExceedingTheAnnualQuotaShowsAnAnnualQuotaError() {
        val annualQuotaOnlySpecies =
            Species(
                id = "species-sole",
                name = "Sole (SOL)",
                faoCode = "SOL",
                weightPrecision = SpeciesWeightPrecision.OneDecimalPlace,
                monthlyQuotaKg = null,
                annualQuotaKg = 20.0,
            )
        val gearUse = gearUseWithAddedSpecies(listOf(annualQuotaOnlySpecies.id))
        composeTestRule.setContent {
            MmoTheme {
                GearSpeciesChecklistScreenContent(
                    draft = draftWith(gearUse),
                    gearUse = gearUse,
                    speciesList = speciesList + annualQuotaOnlySpecies,
                    onRemoveSpeciesRequested = {},
                    onAddAnotherSpecies = {},
                    onSubmit = {},
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                )
            }
        }

        composeTestRule.onNodeWithTag("${GearSpeciesChecklistScreenTestTags.CHECKBOX_PREFIX}_0").performClick()
        composeTestRule
            .onNodeWithTag("${GearSpeciesChecklistScreenTestTags.ABOVE_MIN_FIELD_PREFIX}_${annualQuotaOnlySpecies.id}")
            .performScrollTo()
            .performTextInput("21")
        composeTestRule.onNodeWithTag(GearSpeciesChecklistScreenTestTags.SAVE_ACTION).performScrollTo().performClick()

        composeTestRule
            .onAllNodesWithText(
                "The weight entered would exceed your annual quota for this species. Enter a lower weight.",
            ).onFirst()
            .assertIsDisplayed()
    }

    /** Covers [uk.gov.defra.mmocatchrecord.feature.catchrecord.presentation.wizard.gear.GearSpeciesChecklistSupport]'s
     *  `?: return@map entry` fallback: an added-but-unchecked species entry passes through save unchanged. */
    @Test
    fun savingWithOnlyOneOfTwoAddedSpeciesCheckedLeavesTheUncheckedEntryUnconfirmedAndUnchanged() {
        var submitted: CatchRecordDraft? = null
        val gearUse = gearUseWithAddedSpecies(listOf(cod.id, plaice.id))
        composeTestRule.setContent {
            MmoTheme {
                GearSpeciesChecklistScreenContent(
                    draft = draftWith(gearUse),
                    gearUse = gearUse,
                    speciesList = speciesList,
                    onRemoveSpeciesRequested = {},
                    onAddAnotherSpecies = {},
                    onSubmit = { submitted = it },
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                )
            }
        }

        composeTestRule.onNodeWithTag("${GearSpeciesChecklistScreenTestTags.CHECKBOX_PREFIX}_0").performClick()
        composeTestRule
            .onNodeWithTag("${GearSpeciesChecklistScreenTestTags.ABOVE_MIN_FIELD_PREFIX}_${cod.id}")
            .performScrollTo()
            .performTextInput("5.5")
        composeTestRule.onNodeWithTag(GearSpeciesChecklistScreenTestTags.SAVE_ACTION).performScrollTo().performClick()

        val savedEntries = requireNotNull(submitted).gearUses.single().speciesWeights
        val confirmedCod = savedEntries.single { it.speciesId == cod.id }
        val uncheckedPlaice = savedEntries.single { it.speciesId == plaice.id }
        assertTrue(confirmedCod.confirmedCaught)
        assertEquals(5.5, confirmedCod.weightAboveMinimumSizeKg)
        assertFalse(uncheckedPlaice.confirmedCaught)
        assertNull(uncheckedPlaice.weightAboveMinimumSizeKg)
    }

    private fun buildViewModel(
        dispatcher: CoroutineDispatcher,
        repository: FakeCatchRecordDraftRepository = FakeCatchRecordDraftRepository(idFactory = { "draft-1" }),
    ) = CatchRecordFlowViewModel(
        repository,
        FakeReferenceDataRepository(),
        FakeCatchRecordSubmissionRepository(),
        FakeNetworkConnectivityChecker(),
        FakeCatchRecordSyncScheduler(),
        { 0L },
        { "gear-use-1" },
        dispatcher,
    )

    /** Seeds a draft with one confirmed gear use still pending species — see [nextGearUsePendingSpecies]. */
    private suspend fun seedDraftPendingSpecies(repository: FakeCatchRecordDraftRepository) {
        val started = repository.startDraft("vessel-achilles").getOrThrow()
        val gearUse =
            GearUse(
                id = "gear-use-1",
                gearTypeId = seineNets.id,
                statisticalSubRectangleCode = "38E95",
                confirmedUsedOnTrip = true,
            )
        repository
            .saveDraft(
                started.copy(
                    isTripToday = true,
                    departurePort = PortSelection("port-hastings", PortSelectionMode.Favourite),
                    returnPort = PortSelection("port-hastings", PortSelectionMode.Favourite),
                    gearUses = listOf(gearUse),
                ),
            ).getOrThrow()
    }

    @Test
    fun `adding another species on the add path navigates for the current gear use id`() =
        runTest {
            val repository = FakeCatchRecordDraftRepository(idFactory = { "draft-1" })
            seedDraftPendingSpecies(repository)
            val viewModel = buildViewModel(dispatcher = StandardTestDispatcher(testScheduler), repository = repository)
            var navigatedStep: WizardStep? = null
            var navigatedForGear: Pair<WizardStep, String>? = null
            composeTestRule.setContent {
                WizardTestTheme {
                    GearSpeciesChecklistScreen(
                        viewModel = viewModel,
                        onNavigate = { navigatedStep = it },
                        onNavigateForGear = { step, gearUseId -> navigatedForGear = step to gearUseId },
                        onBack = {},
                    )
                }
            }
            viewModel.dispatch(CatchRecordFlowEvent.EnterFlowForDraft("draft-1"))
            testScheduler.advanceUntilIdle()
            viewModel.dispatch(CatchRecordFlowEvent.ResumeDraft)
            testScheduler.advanceUntilIdle()
            composeTestRule.waitForIdle()

            composeTestRule.onNodeWithTag(GearSpeciesChecklistScreenTestTags.ADD_SPECIES_ACTION).performClick()

            assertEquals(WizardStep.GearSpeciesSearch to "gear-use-1", navigatedForGear)
            assertNull(navigatedStep)
        }

    @Test
    fun `adding another species while editing a gear use navigates via the plain onNavigate callback`() =
        runTest {
            val repository = FakeCatchRecordDraftRepository(idFactory = { "draft-1" })
            seedDraftPendingSpecies(repository)
            val viewModel = buildViewModel(dispatcher = StandardTestDispatcher(testScheduler), repository = repository)
            var navigatedStep: WizardStep? = null
            var navigatedForGearCalled = false
            composeTestRule.setContent {
                WizardTestTheme {
                    GearSpeciesChecklistScreen(
                        viewModel = viewModel,
                        onNavigate = { navigatedStep = it },
                        onNavigateForGear = { _, _ -> navigatedForGearCalled = true },
                        editGearUseId = "gear-use-1",
                        onBack = {},
                    )
                }
            }
            viewModel.dispatch(CatchRecordFlowEvent.EnterFlowForDraft("draft-1"))
            testScheduler.advanceUntilIdle()
            viewModel.dispatch(CatchRecordFlowEvent.ResumeDraft)
            testScheduler.advanceUntilIdle()
            composeTestRule.waitForIdle()

            composeTestRule.onNodeWithTag(GearSpeciesChecklistScreenTestTags.ADD_SPECIES_ACTION).performClick()

            assertEquals(WizardStep.GearSpeciesSearch, navigatedStep)
            assertFalse(navigatedForGearCalled)
        }

    private fun flaggedGearUse() =
        gearUseWithAddedSpecies(listOf(cod.id, plaice.id)).let { gear ->
            gear.copy(
                speciesWeights =
                    gear.speciesWeights.mapIndexed { index, entry ->
                        entry.copy(
                            confirmedCaught = true,
                            weightAboveMinimumSizeKg = 5.0,
                            needsReview = index == 0,
                        )
                    },
            )
        }

    @Test
    fun needsReviewBannerHasHeadingIsFocusedAndOnlyFlaggedRowsShowTheTag() {
        val gearUse = flaggedGearUse()
        composeTestRule.setContent {
            MmoTheme {
                GearSpeciesChecklistScreenContent(
                    draft = draftWith(gearUse),
                    gearUse = gearUse,
                    speciesList = speciesList,
                    onRemoveSpeciesRequested = {},
                    onAddAnotherSpecies = {},
                    onSubmit = {},
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag(GearSpeciesChecklistScreenTestTags.NEEDS_REVIEW_BANNER).assertIsFocused()
        composeTestRule
            .onNode(hasTestTag(GearSpeciesChecklistScreenTestTags.NEEDS_REVIEW_BANNER))
            .assert(hasText("Check your species and weights", substring = true))
        composeTestRule
            .onNode(
                SemanticsMatcher.keyIsDefined(
                    SemanticsProperties.Heading,
                ) and hasText("Check your species and weights"),
                useUnmergedTree = true,
            ).assertIsDisplayed()
        composeTestRule.onAllNodesWithText("Needs review").assertCountEquals(1)
    }

    @Test
    fun noBannerOrTagIsShownWhenNothingNeedsReview() {
        val gearUse = gearUseWithAddedSpecies(listOf(cod.id))
        composeTestRule.setContent {
            MmoTheme {
                GearSpeciesChecklistScreenContent(
                    draft = draftWith(gearUse),
                    gearUse = gearUse,
                    speciesList = speciesList,
                    onRemoveSpeciesRequested = {},
                    onAddAnotherSpecies = {},
                    onSubmit = {},
                )
            }
        }

        composeTestRule.onNodeWithTag(GearSpeciesChecklistScreenTestTags.NEEDS_REVIEW_BANNER).assertDoesNotExist()
        composeTestRule.onAllNodesWithText("Needs review").assertCountEquals(0)
    }

    @Test
    fun savingAFlaggedChecklistSubmitsEntriesWithTheFlagCleared() {
        var submitted: CatchRecordDraft? = null
        val gearUse = flaggedGearUse()
        composeTestRule.setContent {
            MmoTheme {
                GearSpeciesChecklistScreenContent(
                    draft = draftWith(gearUse),
                    gearUse = gearUse,
                    speciesList = speciesList,
                    onRemoveSpeciesRequested = {},
                    onAddAnotherSpecies = {},
                    onSubmit = { submitted = it },
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                )
            }
        }

        composeTestRule.onNodeWithTag(GearSpeciesChecklistScreenTestTags.SAVE_ACTION).performScrollTo().performClick()

        val entries =
            submitted
                ?.gearUses
                ?.single()
                ?.speciesWeights
                .orEmpty()
        assertEquals(2, entries.size)
        assertTrue(entries.none { it.needsReview })
    }

    @Test
    fun needsReviewBannerRemainsAMergedFocusedNodeAtTwoTimesFontScale() {
        val gearUse = flaggedGearUse()
        composeTestRule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 2f)) {
                MmoTheme {
                    GearSpeciesChecklistScreenContent(
                        draft = draftWith(gearUse),
                        gearUse = gearUse,
                        speciesList = speciesList,
                        onRemoveSpeciesRequested = {},
                        onAddAnotherSpecies = {},
                        onSubmit = {},
                    )
                }
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag(GearSpeciesChecklistScreenTestTags.NEEDS_REVIEW_BANNER).assertIsFocused()
        composeTestRule.onNodeWithTag(GearSpeciesChecklistScreenTestTags.NEEDS_REVIEW_BANNER).assertIsDisplayed()
    }
}
