@file:Suppress("detekt.FunctionNaming", "detekt.LongMethod", "detekt.LongParameterList", "detekt.MaxLineLength")

package uk.gov.defra.mmocatchrecord.feature.catchrecord.presentation.wizard.gear

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import uk.gov.defra.mmocatchrecord.R
import uk.gov.defra.mmocatchrecord.common.design.AppLanguageProvider
import uk.gov.defra.mmocatchrecord.common.design.GdsNumericField
import uk.gov.defra.mmocatchrecord.common.design.GdsNumericFieldKind
import uk.gov.defra.mmocatchrecord.common.design.MmoTheme
import uk.gov.defra.mmocatchrecord.common.design.PrimaryActionButton
import uk.gov.defra.mmocatchrecord.common.design.Spacing
import uk.gov.defra.mmocatchrecord.core.architecture.UiStatus
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.CatchRecordDraft
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.DraftStatus
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.MeasurementValue
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.referencedata.GearMeasurementField
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.referencedata.GearMeasurementFieldKeys
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.referencedata.GearMeasurementFieldType
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.referencedata.GearType
import uk.gov.defra.mmocatchrecord.feature.catchrecord.presentation.wizard.flow.CatchRecordFlowEvent
import uk.gov.defra.mmocatchrecord.feature.catchrecord.presentation.wizard.flow.CatchRecordFlowViewModel
import uk.gov.defra.mmocatchrecord.feature.catchrecord.presentation.wizard.flow.CatchRecordFlowViewState
import uk.gov.defra.mmocatchrecord.feature.catchrecord.presentation.wizard.flow.CatchRecordWizardScaffold
import uk.gov.defra.mmocatchrecord.feature.catchrecord.presentation.wizard.flow.WizardErrorState
import uk.gov.defra.mmocatchrecord.feature.catchrecord.presentation.wizard.flow.WizardLoadingState
import uk.gov.defra.mmocatchrecord.feature.catchrecord.presentation.wizard.flow.WizardStep
import uk.gov.defra.mmocatchrecord.feature.catchrecord.presentation.wizard.flow.WizardUnsavedChangesConfig
import uk.gov.defra.mmocatchrecord.feature.catchrecord.presentation.wizard.flow.catchRecordReference

object GearMeasurementScreenTestTags {
    const val SCREEN = "gear_measurement_screen"
    const val FIELD_ERROR_PREFIX = "gear_measurement_field_error"
    const val INSTRUCTION = "gear_measurement_instruction"
    const val FIELD_PREFIX = "gear_measurement_field"
    const val SAVE_ACTION = "gear_measurement_save_action"
    const val ERROR_MESSAGE = "gear_measurement_error_message"
}

/**
 * Generic, schema-driven "Enter the measurements for {gear}" screen: the fields shown are resolved from
 * the pending gear type's [GearType.measurementFields], not hardcoded per gear type — this is the
 * framework the task asks for, with only the two confirmed schemas (Seine nets, Bottom otter trawls)
 * populated in [uk.gov.defra.mmocatchrecord.feature.catchrecord.data.referencedata.StubReferenceDataRepository].
 *
 * [editGearUseId], when non-null, means this is a check-your-answers "Change" edit of an *already-completed*
 * gear use's measurements (finding: "Completed gear measurement/stat/species must be editable through
 * Change and back flows") rather than the forward "add a new gear" flow: the existing gear use's own gear
 * type and previously captured values are used (never [CatchRecordFlowViewState.pendingGearTypeId], which is
 * only ever set by the add-new-gear path), the submitted measurements update that gear use in place via
 * [CatchRecordFlowEvent.EditGearMeasurements], and the flow returns to [WizardStep.CheckYourAnswers].
 */
@Suppress("FunctionNaming")
@Composable
fun GearMeasurementScreen(
    viewModel: CatchRecordFlowViewModel,
    onNavigate: (WizardStep) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    editGearUseId: String? = null,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var hasUnsavedChanges by rememberSaveable { mutableStateOf(false) }
    // Pinned per back-stack entry so navigating Back here still resolves this gear after it was saved.
    var boundGearTypeId by rememberSaveable { mutableStateOf(state.pendingGearTypeId) }
    var boundGearUseId by rememberSaveable { mutableStateOf(state.pendingGearUseId) }
    LaunchedEffect(state.pendingGearTypeId, state.pendingGearUseId) {
        if (editGearUseId == null && boundGearUseId == null && state.pendingGearUseId != null) {
            boundGearTypeId = state.pendingGearTypeId
            boundGearUseId = state.pendingGearUseId
        }
    }
    @Suppress("AssignedValueIsNeverRead")
    GearMeasurementScreen(
        state = state,
        editGearUseId = editGearUseId,
        boundGearTypeId = boundGearTypeId,
        boundGearUseId = boundGearUseId,
        onSubmit = { measurements ->
            if (editGearUseId != null) {
                viewModel.dispatch(CatchRecordFlowEvent.EditGearMeasurements(editGearUseId, measurements))
                onNavigate(WizardStep.CheckYourAnswers)
            } else {
                viewModel.dispatch(
                    CatchRecordFlowEvent.GearMeasurementsSubmitted(
                        measurements = measurements,
                        gearTypeId = boundGearTypeId ?: state.pendingGearTypeId,
                        gearUseId = boundGearUseId ?: state.pendingGearUseId,
                    ),
                )
                onNavigate(WizardStep.GearSummary)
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
private fun GearMeasurementScreen(
    state: CatchRecordFlowViewState,
    onSubmit: (Map<String, MeasurementValue>) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    editGearUseId: String? = null,
    boundGearTypeId: String? = null,
    boundGearUseId: String? = null,
    onRetry: () -> Unit = {},
    hasUnsavedChanges: Boolean = false,
    onDirtyChanged: (Boolean) -> Unit = {},
) {
    val draft = (state.status as? UiStatus.Content<CatchRecordDraft>)?.value
    val editingGearUse = measurementGearUseFor(draft, editGearUseId ?: boundGearUseId ?: state.pendingGearUseId)
    val gearTypeId =
        editingGearUse?.gearTypeId ?: (boundGearTypeId ?: state.pendingGearTypeId).takeIf { editGearUseId == null }
    val gearType = state.gearTypes.firstOrNull { it.id == gearTypeId }
    CatchRecordWizardScaffold(
        screenTestTag = GearMeasurementScreenTestTags.SCREEN,
        title =
            gearType?.let {
                stringResource(
                    R.string.gear_measurement_title,
                    GearMeasurementSupport.titleGearNameFor(it),
                )
            }
                ?: stringResource(R.string.gear_measurement_title_fallback),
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
                    testTag = GearMeasurementScreenTestTags.ERROR_MESSAGE,
                    isRetryable = status.isRetryable,
                    onRetry = onRetry,
                )
            is UiStatus.Content ->
                if (gearType == null || (editGearUseId != null && editingGearUse == null)) {
                    // Defensive only: the add path pins its gear type/gear use on entry; the edit path
                    // supplies a valid editGearUseId — see editRouteFor.
                    WizardErrorState(
                        stringResource(R.string.gear_measurement_missing_gear_type),
                        GearMeasurementScreenTestTags.ERROR_MESSAGE,
                    )
                } else {
                    GearMeasurementScreenContent(
                        gearType = gearType,
                        initialMeasurements = editingGearUse?.measurements.orEmpty(),
                        onSubmit = onSubmit,
                        onDirtyChanged = onDirtyChanged,
                    )
                }
        }
    }
}

@Suppress("FunctionNaming", "LongMethod")
@Composable
fun GearMeasurementScreenContent(
    gearType: GearType,
    onSubmit: (Map<String, MeasurementValue>) -> Unit,
    modifier: Modifier = Modifier,
    initialMeasurements: Map<String, MeasurementValue> = emptyMap(),
    onDirtyChanged: (Boolean) -> Unit = {},
) {
    var rawValues by
        rememberSaveable(gearType.id) {
            mutableStateOf(GearMeasurementSupport.rawValuesFor(gearType, initialMeasurements))
        }
    var errors by remember(gearType.id) { mutableStateOf<Map<String, GearMeasurementFieldError>>(emptyMap()) }
    var focusFirstInvalid by remember { mutableStateOf(false) }
    val fieldFocusRequesters =
        remember(gearType.id) { gearType.measurementFields.associate { it.key to FocusRequester() } }
    // BR-XX (ADR 0014, Phase D): recomputes the baseline from the *current* initialMeasurements each time,
    // rather than a cached snapshot, so a successful save clears dirty state with no manual reset.
    val initialRawValues =
        remember(gearType, initialMeasurements) {
            GearMeasurementSupport.rawValuesFor(gearType, initialMeasurements)
        }
    val isDirty =
        gearType.measurementFields.any { field ->
            rawValues[field.key].orEmpty().trim() != initialRawValues[field.key].orEmpty()
        }
    LaunchedEffect(isDirty) { onDirtyChanged(isDirty) }

    LaunchedEffect(focusFirstInvalid) {
        if (focusFirstInvalid) {
            gearType.measurementFields.firstOrNull { it.key in errors }?.let {
                fieldFocusRequesters[it.key]?.requestFocus()
            }
            focusFirstInvalid = false
        }
    }

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
        Text(
            text = stringResource(R.string.gear_measurement_whole_number_instruction),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.testTag(GearMeasurementScreenTestTags.INSTRUCTION),
        )
        gearType.measurementFields.forEachIndexed { index, field ->
            GdsNumericField(
                label = gearMeasurementFieldLabel(field),
                value = rawValues[field.key].orEmpty(),
                onValueChange = { newValue ->
                    rawValues = rawValues + (field.key to newValue)
                    errors = errors - field.key
                },
                testTag = "${GearMeasurementScreenTestTags.FIELD_PREFIX}_$index",
                kind =
                    if (field.type ==
                        GearMeasurementFieldType.Integer
                    ) {
                        GdsNumericFieldKind.Integer
                    } else {
                        GdsNumericFieldKind.Decimal
                    },
                errorText = errors[field.key]?.let { gearMeasurementErrorMessage(field, it) },
                errorTestTag = "${GearMeasurementScreenTestTags.FIELD_ERROR_PREFIX}_$index",
                modifier = Modifier.focusRequester(fieldFocusRequesters.getValue(field.key)),
            )
        }
        PrimaryActionButton(
            text = stringResource(R.string.save_and_continue),
            onClick = {
                val result = GearMeasurementInputValidator.validate(gearType.measurementFields, rawValues)
                if (result.isValid) {
                    errors = emptyMap()
                    onSubmit(result.measurements)
                } else {
                    errors = result.errors
                    focusFirstInvalid = true
                }
            },
            modifier = Modifier.testTag(GearMeasurementScreenTestTags.SAVE_ACTION),
        )
    }
}

private fun measurementGearUseFor(
    draft: CatchRecordDraft?,
    gearUseId: String?,
) = gearUseId?.let { id -> draft?.gearUses?.firstOrNull { it.id == id } }

@Suppress("FunctionNaming")
@Composable
private fun gearMeasurementFieldLabel(field: GearMeasurementField): String =
    when (field.key) {
        GearMeasurementFieldKeys.MESH_SIZE_MM -> stringResource(R.string.gear_measurement_field_mesh_size_mm)
        GearMeasurementFieldKeys.NUMBER_OF_TRAWL_NETS ->
            stringResource(
                R.string.gear_measurement_field_number_of_trawl_nets,
            )
        GearMeasurementFieldKeys.TOTAL_POTS_OR_TRAPS_HAULED ->
            stringResource(R.string.gear_measurement_field_total_pots_or_traps_hauled)
        GearMeasurementFieldKeys.TOTAL_POTS_OR_TRAPS_LEFT_IN_WATER ->
            stringResource(R.string.gear_measurement_field_total_pots_or_traps_left_in_water)
        GearMeasurementFieldKeys.NUMBER_OF_RODS_AND_LINES ->
            stringResource(R.string.gear_measurement_field_number_of_rods_and_lines)
        GearMeasurementFieldKeys.TOTAL_HOOKS_HAULED ->
            stringResource(R.string.gear_measurement_field_total_hooks_hauled)
        GearMeasurementFieldKeys.TOTAL_HOOKS_LEFT_IN_WATER ->
            stringResource(R.string.gear_measurement_field_total_hooks_left_in_water)
        GearMeasurementFieldKeys.TOTAL_LENGTH_OF_NETS_HAULED_M ->
            stringResource(R.string.gear_measurement_field_total_length_of_nets_hauled_m)
        GearMeasurementFieldKeys.TOTAL_LENGTH_OF_NETS_LEFT_IN_WATER_M ->
            stringResource(R.string.gear_measurement_field_total_length_of_nets_left_in_water_m)
        // Defensive fallback for any future schema field added before its own string resource is wired up.
        else -> field.label
    }

@Suppress("FunctionNaming")
@Composable
private fun gearMeasurementErrorMessage(
    field: GearMeasurementField,
    error: GearMeasurementFieldError,
): String {
    val label = gearMeasurementFieldLabel(field)
    return when (error) {
        GearMeasurementFieldError.Required ->
            requiredMessageRes(field.key)?.let { stringResource(it) }
                ?: stringResource(R.string.gear_measurement_error_required, label)
        GearMeasurementFieldError.Numeric -> stringResource(R.string.gear_measurement_error_numeric, label)
    }
}

// Per-measurement "required" wording from the design; null falls back to the generic message.
private fun requiredMessageRes(key: String): Int? =
    when (key) {
        GearMeasurementFieldKeys.NUMBER_OF_TRAWL_NETS -> R.string.gear_measurement_error_required_number_of_trawl_nets
        GearMeasurementFieldKeys.NUMBER_OF_RODS_AND_LINES ->
            R.string.gear_measurement_error_required_number_of_rods_and_lines
        GearMeasurementFieldKeys.TOTAL_HOOKS_HAULED -> R.string.gear_measurement_error_required_total_hooks_hauled
        GearMeasurementFieldKeys.TOTAL_POTS_OR_TRAPS_HAULED ->
            R.string.gear_measurement_error_required_total_pots_or_traps_hauled
        GearMeasurementFieldKeys.TOTAL_LENGTH_OF_NETS_HAULED_M ->
            R.string.gear_measurement_error_required_total_length_of_nets_hauled_m
        GearMeasurementFieldKeys.TOTAL_HOOKS_LEFT_IN_WATER ->
            R.string.gear_measurement_error_required_total_hooks_left_in_water
        GearMeasurementFieldKeys.TOTAL_POTS_OR_TRAPS_LEFT_IN_WATER ->
            R.string.gear_measurement_error_required_total_pots_or_traps_left_in_water
        GearMeasurementFieldKeys.TOTAL_LENGTH_OF_NETS_LEFT_IN_WATER_M ->
            R.string.gear_measurement_error_required_total_length_of_nets_left_in_water_m
        else -> null
    }

@Preview(showBackground = true, backgroundColor = 0xFFFFFFFF)
@Suppress("FunctionNaming")
@Composable
fun GearMeasurementScreen_SeineNetsPreview() {
    val gearType =
        GearType(
            id = "gear-seine-nets",
            name = "Seine nets (not specified)",
            measurementFields =
                listOf(
                    GearMeasurementField(
                        key = GearMeasurementFieldKeys.MESH_SIZE_MM,
                        label = "Mesh size (mm)",
                        type = GearMeasurementFieldType.Integer,
                        unit = "mm",
                    ),
                ),
        )
    val sampleDraft =
        CatchRecordDraft(
            id = "draft-1",
            vesselId = "vessel-1",
            modifiedAtEpochMillis = 1605830400000L,
            status = DraftStatus.Draft,
        )
    val state =
        CatchRecordFlowViewState(
            status = UiStatus.Content(sampleDraft),
            gearTypes = listOf(gearType),
            pendingGearTypeId = gearType.id,
        )
    MmoTheme {
        AppLanguageProvider(language = "en") {
            GearMeasurementScreen(state = state, onSubmit = {}, onBack = {})
        }
    }
}
