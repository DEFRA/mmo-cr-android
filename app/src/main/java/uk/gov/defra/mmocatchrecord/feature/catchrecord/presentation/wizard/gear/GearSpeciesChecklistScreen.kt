@file:Suppress("detekt.FunctionNaming", "detekt.LongMethod", "detekt.LongParameterList", "detekt.MaxLineLength")

package uk.gov.defra.mmocatchrecord.feature.catchrecord.presentation.wizard.gear

import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import uk.gov.defra.mmocatchrecord.R
import uk.gov.defra.mmocatchrecord.common.design.AppLanguageProvider
import uk.gov.defra.mmocatchrecord.common.design.CustomWarningIcon
import uk.gov.defra.mmocatchrecord.common.design.GdsCheckboxGroup
import uk.gov.defra.mmocatchrecord.common.design.GdsLinkAction
import uk.gov.defra.mmocatchrecord.common.design.GdsNumericField
import uk.gov.defra.mmocatchrecord.common.design.GdsNumericFieldKind
import uk.gov.defra.mmocatchrecord.common.design.MmoColors
import uk.gov.defra.mmocatchrecord.common.design.MmoTheme
import uk.gov.defra.mmocatchrecord.common.design.PrimaryActionButton
import uk.gov.defra.mmocatchrecord.common.design.Spacing
import uk.gov.defra.mmocatchrecord.common.design.govukFocusIndicator
import uk.gov.defra.mmocatchrecord.core.architecture.UiStatus
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.CatchRecordDraft
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.DraftStatus
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.GearUse
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.MeasurementValue
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.SpeciesWeightEntry
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.hasSpeciesNeedingReview
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.referencedata.GearMeasurementFieldKeys
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.referencedata.GearType
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.referencedata.Species
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.referencedata.SpeciesWeightPrecision
import uk.gov.defra.mmocatchrecord.feature.catchrecord.presentation.wizard.flow.CatchRecordFlowEvent
import uk.gov.defra.mmocatchrecord.feature.catchrecord.presentation.wizard.flow.CatchRecordFlowViewModel
import uk.gov.defra.mmocatchrecord.feature.catchrecord.presentation.wizard.flow.CatchRecordFlowViewState
import uk.gov.defra.mmocatchrecord.feature.catchrecord.presentation.wizard.flow.CatchRecordWizardScaffold
import uk.gov.defra.mmocatchrecord.feature.catchrecord.presentation.wizard.flow.WizardErrorState
import uk.gov.defra.mmocatchrecord.feature.catchrecord.presentation.wizard.flow.WizardErrorSummary
import uk.gov.defra.mmocatchrecord.feature.catchrecord.presentation.wizard.flow.WizardErrorSummaryItem
import uk.gov.defra.mmocatchrecord.feature.catchrecord.presentation.wizard.flow.WizardLoadingState
import uk.gov.defra.mmocatchrecord.feature.catchrecord.presentation.wizard.flow.WizardStep
import uk.gov.defra.mmocatchrecord.feature.catchrecord.presentation.wizard.flow.WizardUnsavedChangesConfig
import uk.gov.defra.mmocatchrecord.feature.catchrecord.presentation.wizard.flow.catchRecordReference
import uk.gov.defra.mmocatchrecord.feature.catchrecord.presentation.wizard.flow.nextGearUsePendingSpecies
import uk.gov.defra.mmocatchrecord.feature.catchrecord.presentation.wizard.flow.nextWizardStepForDraft
import uk.gov.defra.mmocatchrecord.feature.catchrecord.presentation.wizard.flow.rememberWizardGearUse
import uk.gov.defra.mmocatchrecord.feature.catchrecord.presentation.wizard.gear.GearSpeciesChecklistSupport.initialDisclosedKeysFor
import uk.gov.defra.mmocatchrecord.feature.catchrecord.presentation.wizard.gear.GearSpeciesChecklistSupport.rawValueKey
import uk.gov.defra.mmocatchrecord.feature.catchrecord.presentation.wizard.gear.GearSpeciesChecklistSupport.rawValuesFor
import uk.gov.defra.mmocatchrecord.feature.catchrecord.presentation.wizard.gear.GearSpeciesChecklistSupport.replaceGearUse
import uk.gov.defra.mmocatchrecord.feature.catchrecord.presentation.wizard.gear.GearSpeciesChecklistSupport.validateChecklist
import uk.gov.defra.mmocatchrecord.feature.catchrecord.presentation.wizard.map.MapSupport
import uk.gov.defra.mmocatchrecord.feature.catchrecord.presentation.wizard.species.SpeciesSupport
import uk.gov.defra.mmocatchrecord.feature.catchrecord.presentation.wizard.species.SpeciesWeightFieldError
import uk.gov.defra.mmocatchrecord.feature.catchrecord.presentation.wizard.species.SpeciesWeightFieldKind

object GearSpeciesChecklistScreenTestTags {
    const val SCREEN = "gear_species_checklist_screen"
    const val ERROR_SUMMARY = "gear_species_checklist_error_summary"
    const val CHECKLIST_ERROR = "gear_species_checklist_error_message"
    const val CHECKBOX_PREFIX = "gear_species_checklist_checkbox"
    const val ABOVE_MIN_FIELD_PREFIX = "gear_species_checklist_above_min_field"
    const val BELOW_MIN_FIELD_PREFIX = "gear_species_checklist_below_min_field"
    const val DISCARDED_FIELD_PREFIX = "gear_species_checklist_discarded_field"
    const val ADD_BELOW_MIN_ACTION_PREFIX = "gear_species_checklist_add_below_min_action"
    const val REMOVE_BELOW_MIN_ACTION_PREFIX = "gear_species_checklist_remove_below_min_action"
    const val ADD_DISCARDED_ACTION_PREFIX = "gear_species_checklist_add_discarded_action"
    const val REMOVE_DISCARDED_ACTION_PREFIX = "gear_species_checklist_remove_discarded_action"
    const val ADD_SPECIES_ACTION = "gear_species_checklist_add_species_action"
    const val REMOVE_SPECIES_ACTION = "gear_species_checklist_remove_species_action"
    const val SAVE_ACTION = "gear_species_checklist_save_action"
    const val NEEDS_REVIEW_BANNER = "gear_species_checklist_needs_review_banner"
}

/**
 * "Which species did you catch with {gear}?" checklist + progressive-disclosure weight capture (Phase 5A,
 * screen 2) — mirrors [GearSummaryScreenContent]'s checklist shape (checking a row reveals fields; "Add
 * a species" mirrors "Add another gear" exactly), plus two new add/remove-link progressive-disclosure
 * cycles for the optional below-minimum/discarded weight fields.
 *
 * "Remove a species" opens its own dedicated page ([RemoveSpeciesScreen]) with an independent,
 * unchecked-by-default selection, rather than reusing this screen's "confirmed caught" checkboxes.
 */
@Suppress("FunctionNaming")
@Composable
fun GearSpeciesChecklistScreen(
    viewModel: CatchRecordFlowViewModel,
    onNavigate: (WizardStep) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    editGearUseId: String? = null,
    gearUseId: String? = null,
    onNavigateForGear: (WizardStep, String) -> Unit = { step, _ -> onNavigate(step) },
    onNavigateToRemoveSpecies: (gearUseId: String) -> Unit = {},
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var hasUnsavedChanges by rememberSaveable { mutableStateOf(false) }
    @Suppress("AssignedValueIsNeverRead")
    GearSpeciesChecklistScreen(
        state = state,
        editGearUseId = editGearUseId,
        gearUseId = gearUseId,
        onRemoveSpeciesRequested = onNavigateToRemoveSpecies,
        onAddAnotherSpecies = { currentGearUseId ->
            if (editGearUseId != null) {
                onNavigate(WizardStep.GearSpeciesSearch)
            } else {
                onNavigateForGear(WizardStep.GearSpeciesSearch, currentGearUseId)
            }
        },
        onSubmit = { updatedDraft ->
            if (editGearUseId != null) {
                val speciesWeights = updatedDraft.gearUses.firstOrNull { it.id == editGearUseId }?.speciesWeights
                if (speciesWeights != null) {
                    viewModel.dispatch(CatchRecordFlowEvent.EditGearSpeciesWeights(editGearUseId, speciesWeights))
                }
                onNavigate(WizardStep.CheckYourAnswers)
            } else {
                val nextStep = nextWizardStepForDraft(updatedDraft)
                viewModel.dispatch(CatchRecordFlowEvent.SaveAndContinue(updatedDraft, nextStep))
                onNavigate(nextStep)
            }
        },
        onRetry = { viewModel.dispatch(CatchRecordFlowEvent.Retry) },
        onBack = onBack,
        modifier = modifier,
        hasUnsavedChanges = hasUnsavedChanges,
        onDirtyChanged = { hasUnsavedChanges = it },
    )
}

@Suppress("FunctionNaming", "LongParameterList")
@Composable
private fun GearSpeciesChecklistScreen(
    state: CatchRecordFlowViewState,
    onRemoveSpeciesRequested: (gearUseId: String) -> Unit,
    onAddAnotherSpecies: (gearUseId: String) -> Unit,
    onSubmit: (CatchRecordDraft) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    editGearUseId: String? = null,
    gearUseId: String? = null,
    onRetry: () -> Unit = {},
    hasUnsavedChanges: Boolean = false,
    onDirtyChanged: (Boolean) -> Unit = {},
) {
    val draft = (state.status as? UiStatus.Content<CatchRecordDraft>)?.value
    val currentGearUse = rememberWizardGearUse(draft, editGearUseId, gearUseId, ::nextGearUsePendingSpecies)
    val gearType = currentGearUse?.let { gearUse -> state.gearTypes.firstOrNull { it.id == gearUse.gearTypeId } }
    val gearNameWithMeasurement =
        currentGearUse?.let { MapSupport.gearNameWithIdentifyingMeasurementFor(gearType, it) }

    CatchRecordWizardScaffold(
        screenTestTag = GearSpeciesChecklistScreenTestTags.SCREEN,
        title =
            gearNameWithMeasurement?.let { stringResource(R.string.gear_species_search_title, it) }
                ?: stringResource(R.string.gear_species_search_title_fallback),
        onBack = onBack,
        modifier = modifier,
        referenceNumber = state.catchRecordReference,
        unsavedChanges = WizardUnsavedChangesConfig(hasUnsavedChanges = hasUnsavedChanges),
    ) {
        when (val status = state.status) {
            UiStatus.Idle, UiStatus.Loading -> WizardLoadingState()
            is UiStatus.Error ->
                WizardErrorState(
                    message = status.message,
                    testTag = GearSpeciesChecklistScreenTestTags.CHECKLIST_ERROR,
                    isRetryable = status.isRetryable,
                    onRetry = onRetry,
                )
            is UiStatus.Content ->
                if (draft == null || currentGearUse == null) {
                    // Defensive only — see the equivalent branch in GearSpeciesSearchScreen.
                    WizardErrorState(
                        stringResource(R.string.gear_species_search_title_fallback),
                        GearSpeciesChecklistScreenTestTags.CHECKLIST_ERROR,
                    )
                } else {
                    GearSpeciesChecklistScreenContent(
                        draft = draft,
                        gearUse = currentGearUse,
                        speciesList = state.species,
                        onRemoveSpeciesRequested = { onRemoveSpeciesRequested(currentGearUse.id) },
                        onAddAnotherSpecies = { onAddAnotherSpecies(currentGearUse.id) },
                        onSubmit = onSubmit,
                        onDirtyChanged = onDirtyChanged,
                    )
                }
        }
    }
}

@Suppress("FunctionNaming", "LongMethod", "CyclomaticComplexMethod", "LongParameterList")
@Composable
fun GearSpeciesChecklistScreenContent(
    draft: CatchRecordDraft,
    gearUse: GearUse,
    speciesList: List<Species>,
    onRemoveSpeciesRequested: () -> Unit,
    onAddAnotherSpecies: () -> Unit,
    onSubmit: (CatchRecordDraft) -> Unit,
    modifier: Modifier = Modifier,
    onDirtyChanged: (Boolean) -> Unit = {},
) {
    var checkedIds by
        rememberSaveable(gearUse.id) {
            mutableStateOf(
                gearUse.speciesWeights
                    .filter { it.confirmedCaught }
                    .map { it.speciesId }
                    .toSet(),
            )
        }
    var rawValues by rememberSaveable(gearUse.id) { mutableStateOf(rawValuesFor(gearUse)) }
    var disclosed by rememberSaveable(gearUse.id) { mutableStateOf(initialDisclosedKeysFor(gearUse)) }
    var errors by remember(gearUse.id) { mutableStateOf<Map<String, SpeciesWeightFieldError>>(emptyMap()) }
    var checklistError by remember(gearUse.id) { mutableStateOf(false) }
    var focusSummary by remember { mutableStateOf(false) }
    val summaryFocusRequester = remember { FocusRequester() }
    val fieldFocusRequesters =
        remember(checkedIds) {
            checkedIds
                .flatMap { speciesId -> SpeciesWeightFieldKind.entries.map { rawValueKey(speciesId, it) } }
                .associateWith { FocusRequester() }
        }

    LaunchedEffect(focusSummary) {
        if (focusSummary) {
            summaryFocusRequester.requestFocus()
            focusSummary = false
        }
    }

    // BR-XX (ADR 0014, Phase D): weight fields only (D3 scope) — checklist selection is commit-on-tap.
    val initialRawValues = remember(gearUse) { rawValuesFor(gearUse) }
    val isDirty =
        rawValues.keys.union(initialRawValues.keys).any { key ->
            rawValues[key].orEmpty().trim() != initialRawValues[key].orEmpty()
        }
    LaunchedEffect(isDirty) { onDirtyChanged(isDirty) }

    val options =
        GearSpeciesChecklistSupport.checkboxOptionsFor(
            gearUse,
            speciesList,
            needsReviewTag = stringResource(R.string.species_needs_review_tag),
        )

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
        if (gearUse.hasSpeciesNeedingReview()) {
            SpeciesNeedsReviewBanner(requestFocus = errors.isEmpty() && !focusSummary)
        }
        if (errors.isNotEmpty()) {
            SpeciesChecklistErrorSummary(
                errors = errors,
                speciesList = speciesList,
                fieldFocusRequesters = fieldFocusRequesters,
                summaryFocusRequester = summaryFocusRequester,
            )
        }
        if (checklistError) {
            Text(
                text = stringResource(R.string.species_checklist_error_required),
                color = MmoColors.ErrorRed,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.testTag(GearSpeciesChecklistScreenTestTags.CHECKLIST_ERROR),
            )
        }
        Text(
            text = stringResource(R.string.gear_species_checklist_instruction),
            style = MaterialTheme.typography.bodyLarge,
        )
        GdsCheckboxGroup(
            options = options,
            checkedOptionIds = checkedIds,
            onCheckedChange = { id, checked ->
                checkedIds = if (checked) checkedIds + id else checkedIds - id
                checklistError = false
            },
            optionTestTagPrefix = GearSpeciesChecklistScreenTestTags.CHECKBOX_PREFIX,
            conditionalContent = { speciesId ->
                val species = speciesList.firstOrNull { it.id == speciesId }
                if (species != null) {
                    SpeciesWeightFields(
                        speciesId = speciesId,
                        species = species,
                        rawValues = rawValues,
                        disclosed = disclosed,
                        errors = errors,
                        fieldFocusRequesters = fieldFocusRequesters,
                        onValueChange = { key, value ->
                            rawValues = rawValues + (key to value)
                            errors = errors - key
                        },
                        onToggleDisclosed = { key ->
                            val wasDisclosed = key in disclosed
                            disclosed = if (wasDisclosed) disclosed - key else disclosed + key
                            if (wasDisclosed) {
                                rawValues = rawValues - key
                                errors = errors - key
                            }
                        },
                    )
                }
            },
        )
        GdsLinkAction(
            text = stringResource(R.string.add_a_species_action),
            onClick = onAddAnotherSpecies,
            testTag = GearSpeciesChecklistScreenTestTags.ADD_SPECIES_ACTION,
        )
        GdsLinkAction(
            text = stringResource(R.string.remove_a_species_action),
            onClick = onRemoveSpeciesRequested,
            testTag = GearSpeciesChecklistScreenTestTags.REMOVE_SPECIES_ACTION,
        )
        PrimaryActionButton(
            text = stringResource(R.string.save_and_continue),
            onClick = {
                if (checkedIds.isEmpty()) {
                    checklistError = true
                } else {
                    val validation =
                        validateChecklist(
                            draft = draft,
                            gearUse = gearUse,
                            speciesList = speciesList,
                            checkedIds = checkedIds,
                            rawValues = rawValues,
                            disclosed = disclosed,
                        )
                    errors = validation.errors
                    if (validation.errors.isNotEmpty()) {
                        focusSummary = true
                    } else {
                        onSubmit(replaceGearUse(draft, gearUse.copy(speciesWeights = validation.entries)))
                    }
                }
            },
            modifier = Modifier.testTag(GearSpeciesChecklistScreenTestTags.SAVE_ACTION),
        )
    }
}

/**
 * Bespoke GOV.UK-style notification banner (no Figma design; see ADR 0006): one merged node. Focus
 * moves to it once on entry (no live region, to avoid a double announcement) unless [requestFocus] is false.
 */
@Suppress("FunctionNaming")
@Composable
internal fun SpeciesNeedsReviewBanner(
    modifier: Modifier = Modifier,
    requestFocus: Boolean = true,
) {
    val focusRequester = remember { FocusRequester() }
    var hasFocus by remember { mutableStateOf(false) }
    var focusRequested by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(requestFocus) {
        if (requestFocus && !focusRequested) {
            focusRequested = true
            focusRequester.requestFocus()
        }
    }
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .border(width = Spacing.xxs, color = MmoColors.GovBlue)
                .padding(Spacing.s)
                .focusRequester(focusRequester)
                .onFocusChanged { hasFocus = it.isFocused }
                .then(if (hasFocus) Modifier.govukFocusIndicator() else Modifier)
                .focusable()
                .semantics(mergeDescendants = true) {}
                .testTag(GearSpeciesChecklistScreenTestTags.NEEDS_REVIEW_BANNER),
        horizontalArrangement = Arrangement.spacedBy(Spacing.s),
    ) {
        CustomWarningIcon(tint = MmoColors.GovBlue, modifier = Modifier.size(Spacing.l))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            Text(
                text = stringResource(R.string.species_needs_review_banner_title),
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = MmoColors.Text,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                text = stringResource(R.string.species_needs_review_banner_body),
                style = MaterialTheme.typography.bodyLarge,
                color = MmoColors.Text,
            )
        }
    }
}

@Suppress("FunctionNaming")
@Composable
private fun SpeciesChecklistErrorSummary(
    errors: Map<String, SpeciesWeightFieldError>,
    speciesList: List<Species>,
    fieldFocusRequesters: Map<String, FocusRequester>,
    summaryFocusRequester: FocusRequester,
) {
    WizardErrorSummary(
        title = stringResource(R.string.error_summary_title),
        items =
            errors.mapNotNull { (key, error) ->
                val speciesId = key.substringBefore("::")
                val kindName = key.substringAfter("::")
                val kind =
                    SpeciesWeightFieldKind.entries.firstOrNull { it.name == kindName } ?: return@mapNotNull null
                val species = speciesList.firstOrNull { it.id == speciesId } ?: return@mapNotNull null
                WizardErrorSummaryItem(
                    message = speciesWeightErrorMessage(species, error, kind),
                    onClick = { fieldFocusRequesters[key]?.requestFocus() },
                )
            },
        focusRequester = summaryFocusRequester,
        testTag = GearSpeciesChecklistScreenTestTags.ERROR_SUMMARY,
    )
}

@Suppress("FunctionNaming", "LongParameterList")
@Composable
private fun SpeciesWeightFields(
    speciesId: String,
    species: Species,
    rawValues: Map<String, String>,
    disclosed: Set<String>,
    errors: Map<String, SpeciesWeightFieldError>,
    fieldFocusRequesters: Map<String, FocusRequester>,
    onValueChange: (key: String, value: String) -> Unit,
    onToggleDisclosed: (key: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    // No keystroke filtering: invalid weights (e.g. "10.55", "-8", "A1") reach save-time validation (AC8/Scenario 11).
    val numericKind = GdsNumericFieldKind.Decimal
    val aboveKey = rawValueKey(speciesId, SpeciesWeightFieldKind.AboveMinimumSize)
    val belowKey = rawValueKey(speciesId, SpeciesWeightFieldKind.BelowMinimumSize)
    val discardedKey = rawValueKey(speciesId, SpeciesWeightFieldKind.LegallyDiscarded)

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        GdsNumericField(
            label = stringResource(R.string.weight_above_minimum_size_label),
            value = rawValues[aboveKey].orEmpty(),
            onValueChange = { onValueChange(aboveKey, it) },
            testTag = "${GearSpeciesChecklistScreenTestTags.ABOVE_MIN_FIELD_PREFIX}_$speciesId",
            kind = numericKind,
            filterInput = false,
            errorText =
                errors[aboveKey]?.let {
                    speciesWeightErrorMessage(
                        species,
                        it,
                        SpeciesWeightFieldKind.AboveMinimumSize,
                    )
                },
            modifier = Modifier.focusRequester(fieldFocusRequesters.getValue(aboveKey)),
        )
        if (belowKey in disclosed) {
            GdsNumericField(
                label = stringResource(R.string.weight_below_minimum_size_label),
                value = rawValues[belowKey].orEmpty(),
                onValueChange = { onValueChange(belowKey, it) },
                testTag = "${GearSpeciesChecklistScreenTestTags.BELOW_MIN_FIELD_PREFIX}_$speciesId",
                kind = numericKind,
                filterInput = false,
                errorText =
                    errors[belowKey]?.let {
                        speciesWeightErrorMessage(
                            species,
                            it,
                            SpeciesWeightFieldKind.BelowMinimumSize,
                        )
                    },
                modifier = Modifier.focusRequester(fieldFocusRequesters.getValue(belowKey)),
            )
            GdsLinkAction(
                text = stringResource(R.string.remove_weight_below_minimum_size_action),
                onClick = { onToggleDisclosed(belowKey) },
                testTag = "${GearSpeciesChecklistScreenTestTags.REMOVE_BELOW_MIN_ACTION_PREFIX}_$speciesId",
            )
        } else {
            GdsLinkAction(
                text = stringResource(R.string.add_weight_below_minimum_size_action),
                onClick = { onToggleDisclosed(belowKey) },
                testTag = "${GearSpeciesChecklistScreenTestTags.ADD_BELOW_MIN_ACTION_PREFIX}_$speciesId",
            )
        }
        if (discardedKey in disclosed) {
            GdsNumericField(
                label = stringResource(R.string.weight_legally_discarded_label),
                value = rawValues[discardedKey].orEmpty(),
                onValueChange = { onValueChange(discardedKey, it) },
                testTag = "${GearSpeciesChecklistScreenTestTags.DISCARDED_FIELD_PREFIX}_$speciesId",
                kind = numericKind,
                filterInput = false,
                errorText =
                    errors[discardedKey]?.let {
                        speciesWeightErrorMessage(species, it, SpeciesWeightFieldKind.LegallyDiscarded)
                    },
                modifier = Modifier.focusRequester(fieldFocusRequesters.getValue(discardedKey)),
            )
            GdsLinkAction(
                text = stringResource(R.string.remove_weight_legally_discarded_action),
                onClick = { onToggleDisclosed(discardedKey) },
                testTag = "${GearSpeciesChecklistScreenTestTags.REMOVE_DISCARDED_ACTION_PREFIX}_$speciesId",
            )
        } else {
            GdsLinkAction(
                text = stringResource(R.string.add_weight_legally_discarded_action),
                onClick = { onToggleDisclosed(discardedKey) },
                testTag = "${GearSpeciesChecklistScreenTestTags.ADD_DISCARDED_ACTION_PREFIX}_$speciesId",
            )
        }
    }
}

@Suppress("FunctionNaming")
@Composable
internal fun speciesWeightErrorMessage(
    species: Species,
    error: SpeciesWeightFieldError,
    kind: SpeciesWeightFieldKind = SpeciesWeightFieldKind.AboveMinimumSize,
): String {
    val name = SpeciesSupport.displayNameFor(species)
    return when (error) {
        SpeciesWeightFieldError.Required ->
            if (kind == SpeciesWeightFieldKind.KeptOnboard) {
                stringResource(R.string.species_weight_error_required_kept_onboard)
            } else {
                stringResource(R.string.species_weight_error_required_above_min)
            }
        SpeciesWeightFieldError.NotANumber -> stringResource(R.string.species_weight_error_not_a_number, name)
        SpeciesWeightFieldError.BelowMinimum -> stringResource(R.string.species_weight_error_below_minimum, name)
        SpeciesWeightFieldError.AboveMaximum -> stringResource(R.string.species_weight_error_above_maximum, name)
        SpeciesWeightFieldError.Precision ->
            if (species.weightPrecision == SpeciesWeightPrecision.WholeNumber) {
                stringResource(R.string.species_weight_error_whole_number, name)
            } else {
                stringResource(R.string.species_weight_error_one_decimal, name)
            }
        SpeciesWeightFieldError.MonthlyQuotaExceeded -> stringResource(R.string.species_weight_error_monthly_quota)
        SpeciesWeightFieldError.AnnualQuotaExceeded -> stringResource(R.string.species_weight_error_annual_quota)
        SpeciesWeightFieldError.DiscardedExceedsRetained ->
            stringResource(R.string.species_weight_error_discarded_exceeds_retained)
    }
}

@Preview(showBackground = true, backgroundColor = 0xFFFFFFFF)
@Suppress("FunctionNaming")
@Composable
fun GearSpeciesChecklistScreenPreview() {
    val gearType = GearType(id = "gear-seine-nets", name = "Seine nets (not specified)")
    val sampleSpecies =
        listOf(
            Species(
                id = "species-cod",
                name = "Atlantic cod (COD)",
                faoCode = "COD",
                weightPrecision = SpeciesWeightPrecision.OneDecimalPlace,
                monthlyQuotaKg = 50.0,
                annualQuotaKg = 500.0,
            ),
            Species(id = "species-plaice", name = "Plaice (TBC)", faoCode = "PLE"),
        )
    val gearUse =
        GearUse(
            id = "gear-use-1",
            gearTypeId = gearType.id,
            statisticalSubRectangleCode = "38E95",
            measurements = mapOf(GearMeasurementFieldKeys.MESH_SIZE_MM to MeasurementValue.Numeric(100.0, "mm")),
            confirmedUsedOnTrip = true,
            speciesWeights =
                listOf(
                    SpeciesWeightEntry(
                        id = "weight-1",
                        speciesId = "species-cod",
                        weightAboveMinimumSizeKg = 12.5,
                        confirmedCaught = true,
                    ),
                ),
        )
    val sampleDraft =
        CatchRecordDraft(
            id = "draft-1",
            vesselId = "vessel-1",
            gearUses = listOf(gearUse),
            modifiedAtEpochMillis = 1605830400000L,
            status = DraftStatus.Draft,
        )
    val state =
        CatchRecordFlowViewState(
            status = UiStatus.Content(sampleDraft),
            gearTypes = listOf(gearType),
            species = sampleSpecies,
        )
    MmoTheme {
        AppLanguageProvider(language = "en") {
            GearSpeciesChecklistScreen(
                state = state,
                onRemoveSpeciesRequested = {},
                onAddAnotherSpecies = {},
                onSubmit = {},
                onBack = {},
            )
        }
    }
}
