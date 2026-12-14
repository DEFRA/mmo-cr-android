package uk.gov.defra.mmocatchrecord.feature.catchrecord.presentation.wizard.gear

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import uk.gov.defra.mmocatchrecord.common.design.MmoTheme
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.CatchRecordDraft
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.DraftStatus
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.GearUse
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.SpeciesWeightEntry
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.referencedata.GearType
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.referencedata.Species
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.referencedata.SpeciesWeightPrecision

/**
 * Exercises [GearSpeciesChecklistScreenContent] directly (the public, state-independent content
 * composable) rather than the private state-driven wrapper — mirrors the same approach other wizard
 * screen tests take when the outer `internal`/`private` wrapper only adds scaffold/title chrome.
 */
class GearSpeciesChecklistScreenTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private val seineNets = GearType(id = "gear-seine-nets", name = "Seine nets (not specified)")

    // One decimal place allowed, no quota configured.
    private val cod =
        Species(
            id = "species-cod",
            name = "Atlantic cod (COD)",
            faoCode = "COD",
            weightPrecision = SpeciesWeightPrecision.OneDecimalPlace,
        )

    // Whole numbers only, small monthly quota so the quota path is exercisable.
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
                )
            }
        }

        composeTestRule.onNodeWithTag("${GearSpeciesChecklistScreenTestTags.CHECKBOX_PREFIX}_0").performClick()
        composeTestRule
            .onNodeWithTag("${GearSpeciesChecklistScreenTestTags.ABOVE_MIN_FIELD_PREFIX}_${cod.id}")
            .performTextInput("5.5")
        composeTestRule.onNodeWithTag(GearSpeciesChecklistScreenTestTags.SAVE_ACTION).performClick()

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
                )
            }
        }

        composeTestRule.onNodeWithTag("${GearSpeciesChecklistScreenTestTags.CHECKBOX_PREFIX}_0").performClick()
        composeTestRule
            .onNodeWithTag("${GearSpeciesChecklistScreenTestTags.ABOVE_MIN_FIELD_PREFIX}_${cod.id}")
            .performTextInput("5")
        composeTestRule
            .onNodeWithTag("${GearSpeciesChecklistScreenTestTags.ADD_DISCARDED_ACTION_PREFIX}_${cod.id}")
            .performClick()
        composeTestRule
            .onNodeWithTag("${GearSpeciesChecklistScreenTestTags.DISCARDED_FIELD_PREFIX}_${cod.id}")
            .performTextInput("1")
        composeTestRule.onNodeWithTag(GearSpeciesChecklistScreenTestTags.SAVE_ACTION).performClick()

        val savedEntry =
            submitted
                ?.gearUses
                ?.single()
                ?.speciesWeights
                ?.single { it.speciesId == cod.id }
        assertEquals(1.0, savedEntry?.weightLegallyDiscardedKg)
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
                )
            }
        }

        composeTestRule.onNodeWithTag("${GearSpeciesChecklistScreenTestTags.CHECKBOX_PREFIX}_0").performClick()
        composeTestRule.onNodeWithTag(GearSpeciesChecklistScreenTestTags.SAVE_ACTION).performClick()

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
                )
            }
        }

        composeTestRule.onNodeWithTag("${GearSpeciesChecklistScreenTestTags.CHECKBOX_PREFIX}_0").performClick()
        composeTestRule.onNodeWithTag(GearSpeciesChecklistScreenTestTags.SAVE_ACTION).performClick()

        assertNull(submitted)
        composeTestRule.onNodeWithTag(GearSpeciesChecklistScreenTestTags.ERROR_SUMMARY).assertIsDisplayed()
        composeTestRule.onAllNodesWithText("Enter the weight above minimum size retained").onFirst().assertIsDisplayed()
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
                )
            }
        }

        composeTestRule.onNodeWithTag("${GearSpeciesChecklistScreenTestTags.CHECKBOX_PREFIX}_0").performClick()
        composeTestRule
            .onNodeWithTag("${GearSpeciesChecklistScreenTestTags.ABOVE_MIN_FIELD_PREFIX}_${plaice.id}")
            .performTextInput("10.5")
        composeTestRule.onNodeWithTag(GearSpeciesChecklistScreenTestTags.SAVE_ACTION).performClick()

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
                )
            }
        }

        composeTestRule.onNodeWithTag("${GearSpeciesChecklistScreenTestTags.CHECKBOX_PREFIX}_0").performClick()
        composeTestRule
            .onNodeWithTag("${GearSpeciesChecklistScreenTestTags.ABOVE_MIN_FIELD_PREFIX}_${cod.id}")
            .performTextInput("5")
        composeTestRule
            .onNodeWithTag("${GearSpeciesChecklistScreenTestTags.ADD_DISCARDED_ACTION_PREFIX}_${cod.id}")
            .performClick()
        composeTestRule
            .onNodeWithTag("${GearSpeciesChecklistScreenTestTags.DISCARDED_FIELD_PREFIX}_${cod.id}")
            .performTextInput("10")
        composeTestRule.onNodeWithTag(GearSpeciesChecklistScreenTestTags.SAVE_ACTION).performClick()

        composeTestRule
            .onAllNodesWithText("Weight above minimum size retained must be higher than weight legally discarded")
            .onFirst()
            .assertIsDisplayed()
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
                )
            }
        }

        composeTestRule.onNodeWithTag("${GearSpeciesChecklistScreenTestTags.CHECKBOX_PREFIX}_0").performClick()
        val field =
            composeTestRule.onNodeWithTag("${GearSpeciesChecklistScreenTestTags.ABOVE_MIN_FIELD_PREFIX}_${cod.id}")
        field.performTextInput(weight)
        field.assertTextEquals(weight)
        composeTestRule.onNodeWithTag(GearSpeciesChecklistScreenTestTags.SAVE_ACTION).performClick()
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
                )
            }
        }

        composeTestRule.onNodeWithTag("${GearSpeciesChecklistScreenTestTags.CHECKBOX_PREFIX}_0").performClick()
        composeTestRule
            .onNodeWithTag("${GearSpeciesChecklistScreenTestTags.ABOVE_MIN_FIELD_PREFIX}_${plaice.id}")
            .performTextInput("11")
        composeTestRule.onNodeWithTag(GearSpeciesChecklistScreenTestTags.SAVE_ACTION).performClick()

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
                )
            }
        }

        composeTestRule.onNodeWithTag("${GearSpeciesChecklistScreenTestTags.CHECKBOX_PREFIX}_0").performClick()
        composeTestRule
            .onNodeWithTag("${GearSpeciesChecklistScreenTestTags.ABOVE_MIN_FIELD_PREFIX}_${cod.id}")
            .performTextInput("0")
        composeTestRule.onNodeWithTag(GearSpeciesChecklistScreenTestTags.SAVE_ACTION).performClick()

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
                )
            }
        }

        composeTestRule.onNodeWithTag("${GearSpeciesChecklistScreenTestTags.CHECKBOX_PREFIX}_0").performClick()
        composeTestRule
            .onNodeWithTag("${GearSpeciesChecklistScreenTestTags.ABOVE_MIN_FIELD_PREFIX}_${cod.id}")
            .performTextInput("10000.1")
        composeTestRule.onNodeWithTag(GearSpeciesChecklistScreenTestTags.SAVE_ACTION).performClick()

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
                )
            }
        }

        composeTestRule.onNodeWithTag(GearSpeciesChecklistScreenTestTags.REMOVE_SPECIES_ACTION).performClick()

        assertTrue(navigated)
    }

    @Test
    fun needsReviewBannerAndTagAreShownForAFlaggedSpeciesAndSaveClearsTheFlag() {
        var submitted: CatchRecordDraft? = null
        val base = gearUseWithAddedSpecies(listOf(cod.id))
        val gearUse =
            base.copy(
                speciesWeights =
                    base.speciesWeights.map {
                        it.copy(confirmedCaught = true, weightAboveMinimumSizeKg = 5.0, needsReview = true)
                    },
            )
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

        composeTestRule.onNodeWithTag(GearSpeciesChecklistScreenTestTags.NEEDS_REVIEW_BANNER).assertIsDisplayed()
        composeTestRule.onAllNodesWithText("Needs review").onFirst().assertIsDisplayed()
        composeTestRule.onNodeWithTag(GearSpeciesChecklistScreenTestTags.SAVE_ACTION).performClick()

        assertTrue(
            submitted
                ?.gearUses
                ?.single()
                ?.speciesWeights
                ?.none { it.needsReview } == true,
        )
    }
}
