// `dispatch`'s cyclomatic complexity grows by exactly one flat `when` branch per wizard event (each a
// one-line delegation to its own private handler, not nested logic) — same rationale as the existing
// `TooManyFunctions` suppression: it scales with the number of wizard steps/events, not with genuine
// per-branch complexity, so a file-level suppression is more honest than an arbitrary split.
@file:Suppress("detekt.TooManyFunctions", "detekt.MaxLineLength", "detekt.CyclomaticComplexMethod")

package uk.gov.defra.mmocatchrecord.feature.catchrecord.presentation.wizard.flow

import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import timber.log.Timber
import uk.gov.defra.mmocatchrecord.core.architecture.BaseViewModel
import uk.gov.defra.mmocatchrecord.core.architecture.UiStatus
import uk.gov.defra.mmocatchrecord.core.connectivity.NetworkConnectivityChecker
import uk.gov.defra.mmocatchrecord.core.error.CatchRecordErrorClassification
import uk.gov.defra.mmocatchrecord.core.error.SafeErrorMapper
import uk.gov.defra.mmocatchrecord.core.error.SafeUserFacingError
import uk.gov.defra.mmocatchrecord.core.error.submissionFailureReasonFor
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.local.CatchRecordReferenceGenerator
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.CatchRecordDraft
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.CatchRecordDraftFactory
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.CatchRecordDraftRepository
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.CatchRecordDraftValidation
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.CatchRecordSubmissionRepository
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.CatchRecordSyncScheduler
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.DmyDate
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.DraftInvalidation
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.DraftStatus
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.DraftSubmissionValidation
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.GearUse
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.MissingVesselRegistrationException
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.SpeciesWeightEntry
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.SubmissionFailureReason
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.hasSpeciesNeedingReview
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.referencedata.GearType
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.referencedata.Port
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.referencedata.ReferenceDataRepository
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.referencedata.Species
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.referencedata.StatisticalSubRectangle
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.referencedata.Vessel
import java.time.Instant
import java.time.ZoneOffset
import javax.inject.Inject

private const val SUBMISSION_VALIDATION_MESSAGE =
    "Your catch record is incomplete. Go back and complete every step before submitting."

/** What [CatchRecordFlowEvent.Retry] re-attempts: the whole event, or (submission only) just the
 *  stage that failed — see `acceptDeclarationAndSubmit`. Not part of [CatchRecordFlowViewState]. */
private sealed interface RetryAction {
    data class DispatchEvent(
        val event: CatchRecordFlowEvent,
    ) : RetryAction

    data class ResumeCompleteSubmission(
        val draft: CatchRecordDraft,
    ) : RetryAction

    data class ResumeEnqueuePendingSync(
        val draft: CatchRecordDraft,
    ) : RetryAction
}

/** Nav-graph-scoped ViewModel shared by every catch-record wizard screen — its size scales with the
 *  number of wizard steps/events the flow has, not with any one function's complexity (see file header). */
@HiltViewModel
@Suppress("TooManyFunctions", "LongParameterList", "LargeClass")
class CatchRecordFlowViewModel
    @Inject
    constructor(
        private val draftRepository: CatchRecordDraftRepository,
        private val referenceDataRepository: ReferenceDataRepository,
        private val submissionRepository: CatchRecordSubmissionRepository,
        private val connectivityChecker: NetworkConnectivityChecker,
        private val syncScheduler: CatchRecordSyncScheduler,
        private val clock: () -> Long,
        private val idFactory: () -> String,
        defaultDispatcher: CoroutineDispatcher = Dispatchers.Default,
    ) : BaseViewModel<CatchRecordFlowViewState, CatchRecordFlowEvent>(
            initialState = CatchRecordFlowViewState(),
            defaultDispatcher = defaultDispatcher,
        ) {
        private var lastFailedAction: RetryAction? = null

        /** Delegates to [BaseViewModel.updateState], then snapshots any resulting [UiStatus.Content] draft
         *  into [CatchRecordFlowViewState.lastKnownDraft] within the very same atomic state update. */
        private fun setState(reducer: (CatchRecordFlowViewState) -> CatchRecordFlowViewState) {
            updateState { previous ->
                val next = reducer(previous)
                (next.status as? UiStatus.Content<CatchRecordDraft>)?.let { next.copy(lastKnownDraft = it.value) }
                    ?: next
            }
        }

        override fun dispatch(event: CatchRecordFlowEvent) {
            when (event) {
                CatchRecordFlowEvent.EnterFlow -> enterFlow()
                is CatchRecordFlowEvent.EnterFlowForDraft -> enterFlowForDraft(event.draftId)
                CatchRecordFlowEvent.ResumeDraft -> resumeDraft()
                CatchRecordFlowEvent.DeleteDraft -> deleteDraft()
                is CatchRecordFlowEvent.VesselSelected -> vesselSelected(event.vesselId)
                is CatchRecordFlowEvent.TripTodayAnswered -> tripTodayAnswered(event.isTripToday)
                is CatchRecordFlowEvent.SaveAndContinue -> saveAndContinue(event.updatedDraft, event.nextStep)
                is CatchRecordFlowEvent.GearTypeSelected -> gearTypeSelected(event.gearTypeId)
                is CatchRecordFlowEvent.GearMeasurementsSubmitted -> gearMeasurementsSubmitted(event)
                is CatchRecordFlowEvent.GearRemoved -> persistDraftWithoutStepChange(event, event.updatedDraft)
                is CatchRecordFlowEvent.SpeciesAddedToCurrentGear -> speciesAddedToCurrentGear(event)
                is CatchRecordFlowEvent.SpeciesRemoved -> persistDraftWithoutStepChange(event, event.updatedDraft)
                CatchRecordFlowEvent.MarkReadyToSubmit -> markReadyToSubmit()
                CatchRecordFlowEvent.AcceptDeclarationAndSubmit -> acceptDeclarationAndSubmit()
                CatchRecordFlowEvent.Retry -> retryLastFailedEvent()
                CatchRecordFlowEvent.RetryFailedSubmission -> retryFailedSubmission()
                is CatchRecordFlowEvent.EditGearMeasurements -> editGearMeasurements(event)
                is CatchRecordFlowEvent.EditGearStatRectangle -> editGearStatRectangle(event)
                is CatchRecordFlowEvent.SpeciesAddedToGearUse -> speciesAddedToGearUse(event)
                is CatchRecordFlowEvent.EditGearSpeciesWeights -> editGearSpeciesWeights(event)
            }
        }

        private data class ReferenceDataBundle(
            val vessels: List<Vessel>,
            val ports: List<Port>,
            val gearTypes: List<GearType>,
            val statisticalSubRectangles: List<StatisticalSubRectangle>,
            val species: List<Species>,
        )

        /** The five reference-data lists every wizard-entry path needs — shared by [enterFlow]/[enterFlowForDraft]. */
        private suspend fun loadReferenceData(): ReferenceDataBundle =
            ReferenceDataBundle(
                vessels = referenceDataRepository.getVessels().getOrThrow(),
                ports = referenceDataRepository.getPorts().getOrThrow(),
                gearTypes = referenceDataRepository.getGearTypes().getOrThrow(),
                statisticalSubRectangles = referenceDataRepository.getStatisticalSubRectangles().getOrThrow(),
                species = referenceDataRepository.getSpecies().getOrThrow(),
            )

        private suspend fun previouslyUsedPortsFor(
            draft: CatchRecordDraft?,
            ports: List<Port>,
        ): List<Port> = draft?.let { previouslyUsedPortsForVessel(it.vesselId, ports) }.orEmpty()

        /** Prefers the vessel's own submitted-trip history; the reference-data fallback applies only with no history. */
        private suspend fun previouslyUsedPortsForVessel(
            vesselId: String,
            ports: List<Port>,
        ): List<Port> {
            val historyIds = draftRepository.getPreviouslyUsedPortIds(vesselId).getOrThrow()
            if (historyIds.isEmpty()) return referenceDataRepository.getPreviouslyUsedPorts(vesselId).getOrThrow()
            val knownPorts = ports.ifEmpty { referenceDataRepository.getPorts().getOrThrow() }
            val portsById = knownPorts.associateBy { it.id }
            return historyIds.mapNotNull { portsById[it] }
        }

        /** "Create a new catch record" always starts fresh at vessel selection; an existing draft is
         *  resumed only from the Home records list (FR2, [enterFlowForDraft]). */
        private fun enterFlow() {
            setState { it.copy(status = UiStatus.Loading) }
            launchInViewModelScope {
                runCatching {
                    val referenceData = loadReferenceData()
                    // Built from scratch rather than copied, so no field of a previously loaded draft can
                    // survive into the new record.
                    setState {
                        CatchRecordFlowViewState(
                            status = UiStatus.Idle,
                            currentStep = WizardStep.VesselSelection,
                            vessels = referenceData.vessels,
                            ports = referenceData.ports,
                            gearTypes = referenceData.gearTypes,
                            statisticalSubRectangles = referenceData.statisticalSubRectangles,
                            species = referenceData.species,
                            isFlowEntered = true,
                        )
                    }
                }.onFailure { emitLoadError(CatchRecordFlowEvent.EnterFlow, it) }
            }
        }

        /** ADR 0016: clears a stub-era draft's gear-use state once its id no longer resolves against
         *  live [gearTypes], persisting the change so it is not silently re-applied on every resume. */
        private suspend fun reconcileAgainstLiveGearTypes(
            draft: CatchRecordDraft,
            gearTypes: List<GearType>,
        ): CatchRecordDraft {
            val reconciled = DraftInvalidation.reconcileAgainstLiveGearTypes(draft, gearTypes.map { it.id }.toSet())
            return if (reconciled == draft) draft else draftRepository.saveDraft(reconciled).getOrThrow()
        }

        /** FR2: as [enterFlow], but resumes the specific [draftId] chosen from the Home records list. */
        private fun enterFlowForDraft(draftId: String) {
            setState { it.copy(status = UiStatus.Loading) }
            launchInViewModelScope {
                runCatching {
                    val referenceData = loadReferenceData()
                    val draft =
                        draftRepository.getDraftById(draftId).getOrThrow()
                            ?: error("Draft '$draftId' was not found")
                    val reconciledDraft = reconcileAgainstLiveGearTypes(draft, referenceData.gearTypes)
                    val previouslyUsedPorts = previouslyUsedPortsFor(reconciledDraft, referenceData.ports)
                    setState {
                        it.copy(
                            status = UiStatus.Content(reconciledDraft),
                            currentStep = WizardStep.DraftResume,
                            vessels = referenceData.vessels,
                            ports = referenceData.ports,
                            gearTypes = referenceData.gearTypes,
                            statisticalSubRectangles = referenceData.statisticalSubRectangles,
                            species = referenceData.species,
                            previouslyUsedPorts = previouslyUsedPorts,
                            departurePortEntryMode = deriveDeparturePortEntryMode(previouslyUsedPorts),
                            isDraftPersisted = true,
                        )
                    }
                }.onFailure { emitLoadError(CatchRecordFlowEvent.EnterFlowForDraft(draftId), it) }
            }
        }

        private fun resumeDraft() {
            val draft = currentDraftOrNull() ?: return
            setState {
                it.copy(currentStep = nextWizardStepForDraft(draft, clock()), status = UiStatus.Content(draft))
            }
        }

        private fun deleteDraft() {
            val draft = currentDraftOrNull() ?: return
            setState { it.copy(status = UiStatus.Loading) }
            launchInViewModelScope {
                draftRepository.deleteDraft(draft.id).fold(
                    onSuccess = {
                        setState {
                            it.copy(
                                status = UiStatus.Idle,
                                currentStep = WizardStep.VesselSelection,
                                isDraftDeleted = true,
                                previouslyUsedPorts = emptyList(),
                                departurePortEntryMode = DeparturePortEntryMode.Search,
                                isDraftPersisted = false,
                            )
                        }
                    },
                    onFailure = { emitLoadError(CatchRecordFlowEvent.DeleteDraft, it) },
                )
            }
        }

        /** ADR 0018: always creates a new, independent draft — a vessel's existing drafts are resumed only
         *  from the Home records list. The [UiStatus.Loading] guard stops a double tap creating two. */
        private fun vesselSelected(vesselId: String) {
            if (currentState.status == UiStatus.Loading) return
            setState { it.copy(status = UiStatus.Loading) }
            launchInViewModelScope {
                runCatching {
                    val vesselLength = currentState.vessels.firstOrNull { it.id == vesselId }?.lengthOverallMetres
                    val gearTypes = referenceDataRepository.getGearTypes(vesselLength).getOrThrow()
                    val draft = startNewDraft(vesselId)
                    val previouslyUsedPorts = previouslyUsedPortsForVessel(vesselId, currentState.ports)
                    emitLoadedDraft(
                        draft,
                        WizardStep.TripToday,
                        previouslyUsedPorts,
                        isDraftPersisted = true,
                        gearTypes,
                    )
                }.onFailure { emitLoadError(CatchRecordFlowEvent.VesselSelected(vesselId), it) }
            }
        }

        /** Persists a brand-new draft the moment a vessel is chosen, so it survives back-navigation
         *  or app exit before the next step's save — supersedes ADR 0014's original deferral. */
        private suspend fun startNewDraft(vesselId: String): CatchRecordDraft {
            val vessels = currentState.vessels.ifEmpty { referenceDataRepository.getVessels().getOrThrow() }
            val rssNumber =
                CatchRecordReferenceGenerator.normaliseRssNumber(
                    vessels.firstOrNull { it.id == vesselId }?.pln,
                ) ?: throw MissingVesselRegistrationException()
            return draftRepository
                .startDraft(
                    CatchRecordDraftFactory.newDraft(
                        vesselId = vesselId,
                        id = idFactory(),
                        reference = CatchRecordReferenceGenerator.generate(rssNumber, clock()),
                    ),
                ).getOrThrow()
        }

        private fun tripTodayAnswered(isTripToday: Boolean) {
            val draft = currentDraftOrNull() ?: return
            val updatedDraft =
                if (isTripToday) {
                    val today = currentDate()
                    draft.copy(isTripToday = true, departureDate = today, returnDate = today)
                } else {
                    draft.copy(isTripToday = false, departureDate = null, returnDate = null)
                }
            saveAndContinue(updatedDraft, if (isTripToday) WizardStep.DeparturePort else WizardStep.DepartureDate)
        }

        private fun saveAndContinue(
            updatedDraft: CatchRecordDraft,
            nextStep: WizardStep,
        ) {
            val previousDraft = currentDraftOrNull()
            val wasDraftPersisted = currentState.isDraftPersisted
            setState { it.copy(status = UiStatus.Loading) }
            launchInViewModelScope {
                val reconciled = DraftInvalidation.reconcile(previousDraft, updatedDraft)
                val basisResult =
                    if (wasDraftPersisted) Result.success(reconciled) else draftRepository.startDraft(reconciled)
                basisResult.fold(
                    onSuccess = { basis -> saveAndEmit(basis, nextStep, updatedDraft) },
                    onFailure = { emitLoadError(CatchRecordFlowEvent.SaveAndContinue(updatedDraft, nextStep), it) },
                )
            }
        }

        /** The one-extra-write BR-XX path (see ADR 0014): [basis] is persisted and [originalEvent] drives retry. */
        private suspend fun saveAndEmit(
            basis: CatchRecordDraft,
            nextStep: WizardStep,
            originalEvent: CatchRecordDraft,
        ) {
            draftRepository.saveDraft(basis).fold(
                onSuccess = { saved ->
                    setState {
                        it.copy(
                            status = UiStatus.Content(saved),
                            currentStep = nextStep,
                            // Only ever meaningful transiently between the gear-search and
                            // gear-measurement steps; harmless to clear unconditionally elsewhere.
                            pendingGearTypeId = null,
                            pendingGearUseId = null,
                            isDraftPersisted = true,
                        )
                    }
                },
                onFailure = { emitLoadError(CatchRecordFlowEvent.SaveAndContinue(originalEvent, nextStep), it) },
            )
        }

        /**
         * Validates [gearTypeId] against the currently loaded reference data before recording it as the
         * pending gear-type selection: a gear type with no confirmed measurement schema
         * (`GearType.measurementFields` empty) must never be accepted, even via a direct event dispatch that
         * bypassed [uk.gov.defra.mmocatchrecord.feature.catchrecord.presentation.wizard.gear.GearTypeSearch.selectableGearTypes]'s
         * UI-level filtering (which already hides such gear types from the search screen's suggestions).
         *
         * Bug fix: an invalid selection now *clears* any existing [CatchRecordFlowViewState.pendingGearTypeId]
         * rather than silently leaving it untouched. Previously, silently ignoring an invalid id meant a
         * *stale* `pendingGearTypeId` left over from an earlier, valid selection in the same session (e.g.
         * "Seine nets", commonly the first gear type a user tries) would carry straight through to the
         * measurement screen and the resulting `GearUse.gearTypeId` — the wrong gear silently "wins" instead
         * of the invalid selection being surfaced. The UI-level filtering
         * ([uk.gov.defra.mmocatchrecord.feature.catchrecord.presentation.wizard.gear.GearTypeSearch.selectableGearTypes])
         * remains the primary defence and already prevents a real user from ever reaching this with an
         * invalid id, but this is now defensive-in-depth: an invalid/bypassed id results in a *cleared*
         * pending selection (surfaced by [uk.gov.defra.mmocatchrecord.feature.catchrecord.presentation.wizard.gear.GearMeasurementScreen]'s
         * existing "missing gear type" defensive error state), never a stale one.
         */
        private fun gearTypeSelected(gearTypeId: String) {
            val gearType = currentState.gearTypes.firstOrNull { it.id == gearTypeId }
            if (gearType == null || gearType.measurementFields.isEmpty()) {
                setState { it.copy(pendingGearTypeId = null, pendingGearUseId = null) }
                return
            }
            setState { it.copy(pendingGearTypeId = gearTypeId, pendingGearUseId = idFactory()) }
        }

        private fun gearMeasurementsSubmitted(event: CatchRecordFlowEvent.GearMeasurementsSubmitted) {
            val draft = currentDraftOrNull() ?: return
            val existingGearUse = event.gearUseId?.let { id -> draft.gearUses.firstOrNull { it.id == id } }
            val updatedGearUses =
                if (existingGearUse != null) {
                    draft.gearUses.map {
                        if (it.id ==
                            existingGearUse.id
                        ) {
                            it.copy(measurements = event.measurements)
                        } else {
                            it
                        }
                    }
                } else {
                    val gearTypeId = event.gearTypeId ?: currentState.pendingGearTypeId ?: return
                    draft.gearUses +
                        GearUse(
                            id = event.gearUseId ?: currentState.pendingGearUseId ?: idFactory(),
                            gearTypeId = gearTypeId,
                            statisticalSubRectangleCode = null,
                            measurements = event.measurements,
                        )
                }
            saveAndContinue(draft.copy(gearUses = updatedGearUses), WizardStep.GearSummary)
        }

        private fun speciesAddedToCurrentGear(event: CatchRecordFlowEvent.SpeciesAddedToCurrentGear) {
            val speciesId = event.speciesId
            val draft = currentDraftOrNull() ?: return
            val currentGearUse =
                if (event.gearUseId != null) {
                    draft.gearUses.firstOrNull { it.id == event.gearUseId }
                } else {
                    nextGearUsePendingSpecies(draft)
                } ?: return
            val alreadyAdded = currentGearUse.speciesWeights.any { it.speciesId == speciesId }
            val updatedGearUse =
                if (alreadyAdded) {
                    currentGearUse
                } else {
                    currentGearUse.copy(
                        speciesWeights =
                            currentGearUse.speciesWeights +
                                SpeciesWeightEntry(id = idFactory(), speciesId = speciesId),
                    )
                }
            val updatedDraft =
                draft.copy(gearUses = draft.gearUses.map { if (it.id == updatedGearUse.id) updatedGearUse else it })
            saveAndContinue(updatedDraft, WizardStep.GearSpeciesChecklist)
        }

        /**
         * Persists [updatedDraft] without advancing [WizardStep] — shared by the gear-summary checklist's
         * "Remove gear" action ([CatchRecordFlowEvent.GearRemoved]) and the species checklist's
         * "Remove a species" action ([CatchRecordFlowEvent.SpeciesRemoved]), both of which keep the user on
         * their current checklist screen after the bulk removal.
         */
        private fun persistDraftWithoutStepChange(
            event: CatchRecordFlowEvent,
            updatedDraft: CatchRecordDraft,
        ) {
            if (!currentState.isDraftPersisted) return
            val previousDraft = currentDraftOrNull()
            setState { it.copy(status = UiStatus.Loading) }
            launchInViewModelScope {
                val reconciled = DraftInvalidation.reconcile(previousDraft, updatedDraft)
                draftRepository.saveDraft(reconciled).fold(
                    onSuccess = { saved -> setState { it.copy(status = UiStatus.Content(saved)) } },
                    onFailure = { emitLoadError(event, it) },
                )
            }
        }

        /**
         * Persists an edit made via a Check-your-answers "Change" link to an *already-completed* gear
         * (finding: "Completed gear measurement/stat/species must be editable through Change and back
         * flows"): [transform] updates the existing [GearUse] identified by [gearUseId] in place (never
         * appending a new one); FR10 dependent-data invalidation is applied by the same
         * [DraftInvalidation.reconcile] call every other persistence path goes through; [nextStep] is
         * [WizardStep.CheckYourAnswers] for a completed edit, or [WizardStep.GearSpeciesChecklist] for the
         * "add a species mid-edit" step (see [speciesAddedToGearUse]).
         */
        private fun persistGearEdit(
            event: CatchRecordFlowEvent,
            gearUseId: String,
            nextStep: WizardStep,
            resolveNextStep: (CatchRecordDraft) -> WizardStep = { nextStep },
            transform: (GearUse) -> GearUse,
        ) {
            if (!currentState.isDraftPersisted) return
            val draft = currentDraftOrNull() ?: return
            if (draft.gearUses.none { it.id == gearUseId }) return
            val updatedDraft =
                draft.copy(gearUses = draft.gearUses.map { if (it.id == gearUseId) transform(it) else it })
            setState { it.copy(status = UiStatus.Loading) }
            launchInViewModelScope {
                val reconciled = DraftInvalidation.reconcile(draft, updatedDraft)
                draftRepository.saveDraft(reconciled).fold(
                    onSuccess = { saved ->
                        setState { it.copy(status = UiStatus.Content(saved), currentStep = resolveNextStep(saved)) }
                    },
                    onFailure = { emitLoadError(event, it) },
                )
            }
        }

        private fun editGearMeasurements(event: CatchRecordFlowEvent.EditGearMeasurements) {
            persistGearEdit(event, event.gearUseId, WizardStep.CheckYourAnswers) {
                it.copy(measurements = event.measurements)
            }
        }

        private fun editGearStatRectangle(event: CatchRecordFlowEvent.EditGearStatRectangle) {
            persistGearEdit(
                event,
                event.gearUseId,
                WizardStep.CheckYourAnswers,
                // FR10: a changed area flags the gear's species, so re-confirm them before CYA.
                resolveNextStep = { saved ->
                    val flagged =
                        saved.gearUses.firstOrNull { it.id == event.gearUseId }?.hasSpeciesNeedingReview() == true
                    if (flagged) WizardStep.GearSpeciesChecklist else WizardStep.CheckYourAnswers
                },
            ) {
                it.copy(
                    statisticalSubRectangleCode = event.statisticalSubRectangleCode,
                    statisticalSubRectangleLatitude = event.statisticalSubRectangleLatitude,
                    statisticalSubRectangleLongitude = event.statisticalSubRectangleLongitude,
                )
            }
        }

        private fun editGearSpeciesWeights(event: CatchRecordFlowEvent.EditGearSpeciesWeights) {
            persistGearEdit(event, event.gearUseId, WizardStep.CheckYourAnswers) {
                it.copy(speciesWeights = event.speciesWeights)
            }
        }

        private fun speciesAddedToGearUse(event: CatchRecordFlowEvent.SpeciesAddedToGearUse) {
            val draft = currentDraftOrNull() ?: return
            val gearUse = draft.gearUses.firstOrNull { it.id == event.gearUseId } ?: return
            if (gearUse.speciesWeights.any { it.speciesId == event.speciesId }) {
                // Already added — a no-op re-navigation only, mirroring speciesAddedToCurrentGear.
                setState { it.copy(currentStep = WizardStep.GearSpeciesChecklist) }
                return
            }
            persistGearEdit(event, event.gearUseId, WizardStep.GearSpeciesChecklist) {
                it.copy(
                    speciesWeights =
                        it.speciesWeights + SpeciesWeightEntry(id = idFactory(), speciesId = event.speciesId),
                )
            }
        }

        private fun markReadyToSubmit() {
            val draft = currentDraftOrNull() ?: return
            launchInViewModelScope {
                draftRepository.markReadyToSubmit(draft.id).fold(
                    onSuccess = { updated -> setState { it.copy(status = UiStatus.Content(updated)) } },
                    onFailure = { emitLoadError(CatchRecordFlowEvent.MarkReadyToSubmit, it) },
                )
            }
        }

        /**
         * Phase 8 "Accept and submit trip details": attempts an online submission when connected, falling
         * back to the offline pending-sync path both when there is no connectivity at all *and* when an
         * online attempt itself fails (e.g. the stub/real backend call throws) — either way the user's
         * declaration has been accepted and the draft must not be lost, only queued — see ADR 0009.
         *
         * Validates the draft's completeness first (see [CatchRecordDraftValidation]) — an incomplete draft
         * must never be submitted, even if this were somehow reached with one (defence-in-depth against a
         * future bug or a corrupted/persisted state, not just the normal step-by-step wizard gating).
         */
        private fun acceptDeclarationAndSubmit() {
            val draft = currentDraftOrNull() ?: return
            val alreadyQueuedOrDone = draft.status == DraftStatus.PendingSync || draft.status == DraftStatus.Submitted
            if (currentState.isSubmitting || alreadyQueuedOrDone) {
                Timber.d("Ignored duplicate Accept and submit dispatch; submission already in flight or done.")
                return
            }
            val validation = CatchRecordDraftValidation.validateForSubmission(draft)
            if (validation is DraftSubmissionValidation.Invalid) {
                Timber.w("Blocked submission of an incomplete draft: %s", validation.issues.joinToString())
                setState {
                    it.copy(status = UiStatus.Error(message = SUBMISSION_VALIDATION_MESSAGE, isRetryable = false))
                }
                return
            }
            beginSubmissionAttempt()
            launchInViewModelScope {
                runSubmissionStage(RetryAction.DispatchEvent(CatchRecordFlowEvent.AcceptDeclarationAndSubmit)) {
                    if (connectivityChecker.isConnected()) {
                        attemptOnlineSubmit(draft)
                    } else {
                        enqueuePendingSync(draft)
                    }
                }
            }
        }

        /** [isTokenRetry] bounds the 401 path to a single same-attempt retry — see ADR 0026 §6. */
        private suspend fun attemptOnlineSubmit(
            draft: CatchRecordDraft,
            isTokenRetry: Boolean = false,
        ) {
            submissionRepository.submit(draft).fold(
                onSuccess = { completeSubmission(it) },
                onFailure = { handleOnlineSubmitFailure(draft, it, isTokenRetry) },
            )
        }

        /** B1: reloads [draft] before acting — [submissionRepository] may have already persisted resumable
         *  progress (server id/version, idempotency keys, step) even though this attempt still failed. */
        private suspend fun handleOnlineSubmitFailure(
            draft: CatchRecordDraft,
            error: Throwable,
            isTokenRetry: Boolean,
        ) {
            val classification = SafeErrorMapper.classify(error)
            Timber.w(error, "Online submission failed (%s)", classification)
            val retryAction = RetryAction.DispatchEvent(CatchRecordFlowEvent.AcceptDeclarationAndSubmit)
            // A failed/empty reload must never fall back to the stale pre-submit [draft] (B1 re-review).
            val latest =
                draftRepository.getDraftById(draft.id).fold(
                    onSuccess = {
                        it ?: return emitSubmissionStageError(
                            retryAction,
                            IllegalStateException("Draft no longer exists"),
                            SafeErrorMapper::map,
                        )
                    },
                    onFailure = {
                        return emitSubmissionStageError(
                            retryAction,
                            it,
                            SafeErrorMapper::mapSubmitLocalSave,
                        )
                    },
                )
            when {
                classification == CatchRecordErrorClassification.NeedsAuthentication && !isTokenRetry ->
                    attemptOnlineSubmit(latest, isTokenRetry = true)
                classification == CatchRecordErrorClassification.Transient -> enqueuePendingSync(latest)
                else -> failSubmission(latest, submissionFailureReasonFor(error))
            }
        }

        /** Terminal: no [RetryAction] stage wraps this — "Try again" re-enters via [retryFailedSubmission]. */
        private suspend fun failSubmission(
            draft: CatchRecordDraft,
            reason: SubmissionFailureReason,
        ) {
            draftRepository
                .saveDraft(draft.copy(status = DraftStatus.SubmissionFailed, submissionFailureReason = reason.name))
                .fold(
                    onSuccess = { saved ->
                        setState {
                            it.copy(
                                status = UiStatus.Content(saved),
                                currentStep = WizardStep.SubmissionFailed,
                                isSubmitting = false,
                            )
                        }
                    },
                    onFailure = { emitLoadError(CatchRecordFlowEvent.AcceptDeclarationAndSubmit, it) },
                )
        }

        /** "Try again": re-queues a [DraftStatus.SubmissionFailed] draft, guarded by [retrySubmissionStage]
         *  so a double tap on "Try again" cannot queue it twice (mirrors [acceptDeclarationAndSubmit]). */
        private fun retryFailedSubmission() {
            val draft = currentDraftOrNull() ?: return
            if (draft.status != DraftStatus.SubmissionFailed) {
                Timber.d("Ignored Retry failed submission dispatch; draft is not in SubmissionFailed state.")
                return
            }
            retrySubmissionStage(draft.copy(submissionFailureReason = null), ::enqueuePendingSync)
        }

        /** Re-attempts only the stage that previously failed (see [RetryAction]), never the whole event;
         *  [stage] already guards its own exceptions (see [completeSubmission]/[enqueuePendingSync]). */
        private fun retrySubmissionStage(
            draft: CatchRecordDraft,
            stage: suspend (CatchRecordDraft) -> Unit,
        ) {
            if (currentState.isSubmitting) {
                Timber.d("Ignored duplicate Retry dispatch; submission already in flight.")
                return
            }
            beginSubmissionAttempt()
            launchInViewModelScope { stage(draft) }
        }

        private fun beginSubmissionAttempt() {
            setState { it.copy(status = UiStatus.Loading, isSubmitting = true) }
        }

        /** Runs [block], catching any thrown exception (not just a [Result] failure) so a throwing
         *  dependency still resets [CatchRecordFlowViewState.isSubmitting] and surfaces a safe error. */
        @Suppress("TooGenericExceptionCaught")
        private suspend fun runSubmissionStage(
            retryAction: RetryAction,
            errorMapper: (Throwable) -> SafeUserFacingError = SafeErrorMapper::map,
            block: suspend () -> Unit,
        ) {
            try {
                block()
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (throwable: Throwable) {
                emitSubmissionStageError(retryAction, throwable, errorMapper)
            }
        }

        /** The on-device save ([mapSubmitLocalSave][SafeErrorMapper.mapSubmitLocalSave]) is the only risk
         *  here; a thrown or [Result] failure from [draftRepository] gets that message either way. */
        private suspend fun completeSubmission(draft: CatchRecordDraft) {
            val retryAction = RetryAction.ResumeCompleteSubmission(draft)
            runSubmissionStage(retryAction, errorMapper = SafeErrorMapper::mapSubmitLocalSave) {
                draftRepository.saveDraft(draft.copy(status = DraftStatus.Submitted)).fold(
                    onSuccess = { saved ->
                        setState {
                            it.copy(
                                status = UiStatus.Content(saved),
                                currentStep = WizardStep.SubmissionSuccess,
                                isSubmitting = false,
                            )
                        }
                    },
                    onFailure = { emitSubmissionStageError(retryAction, it, SafeErrorMapper::mapSubmitLocalSave) },
                )
            }
        }

        /** The on-device save is mapped via [mapSubmitLocalSave][SafeErrorMapper.mapSubmitLocalSave];
         *  a later [scheduleSync] throw is not — see [finishPendingSync]. */
        private suspend fun enqueuePendingSync(draft: CatchRecordDraft) {
            val retryAction = RetryAction.ResumeEnqueuePendingSync(draft)
            runSubmissionStage(retryAction, errorMapper = SafeErrorMapper::mapSubmitLocalSave) {
                draftRepository.saveDraft(draft.copy(status = DraftStatus.PendingSync)).fold(
                    onSuccess = { saved -> finishPendingSync(retryAction, saved) },
                    onFailure = { emitSubmissionStageError(retryAction, it, SafeErrorMapper::mapSubmitLocalSave) },
                )
            }
        }

        /** Runs after [draft] is already safely saved as [DraftStatus.PendingSync], so a [scheduleSync]
         *  failure here is not an on-device save failure and gets the generic safe message instead. */
        private suspend fun finishPendingSync(
            retryAction: RetryAction,
            draft: CatchRecordDraft,
        ) {
            runSubmissionStage(retryAction) {
                syncScheduler.scheduleSync(draft.id)
                setState {
                    it.copy(
                        status = UiStatus.Content(draft),
                        currentStep = WizardStep.SubmissionPendingSync,
                        isSubmitting = false,
                    )
                }
            }
        }

        /** [gearTypes] is re-fetched per the selected vessel's length band; `null` leaves the existing list. */
        private fun emitLoadedDraft(
            draft: CatchRecordDraft,
            nextStep: WizardStep,
            previouslyUsedPorts: List<Port>,
            isDraftPersisted: Boolean,
            gearTypes: List<GearType>? = null,
        ) {
            setState {
                it.copy(
                    status = UiStatus.Content(draft),
                    currentStep = nextStep,
                    previouslyUsedPorts = previouslyUsedPorts,
                    departurePortEntryMode = deriveDeparturePortEntryMode(previouslyUsedPorts),
                    gearTypes = gearTypes ?: it.gearTypes,
                    isDraftPersisted = isDraftPersisted,
                )
            }
        }

        private fun deriveDeparturePortEntryMode(previouslyUsedPorts: List<Port>): DeparturePortEntryMode =
            if (previouslyUsedPorts.isEmpty()) {
                DeparturePortEntryMode.Search
            } else {
                DeparturePortEntryMode.FavouriteList
            }

        private fun currentDate(): DmyDate {
            val localDate = Instant.ofEpochMilli(clock()).atZone(ZoneOffset.UTC).toLocalDate()
            return DmyDate(localDate.dayOfMonth, localDate.monthValue, localDate.year)
        }

        /** Only [UiStatus.Content] carries a draft — see [retryLastFailedEvent] for why that matters on retry. */
        private fun currentDraftOrNull(): CatchRecordDraft? =
            (currentState.status as? UiStatus.Content<CatchRecordDraft>)?.value

        /** Re-attempts whichever [RetryAction] most recently failed — a whole event after restoring
         *  [CatchRecordFlowViewState.lastKnownDraft], or just the failed submission stage. */
        private fun retryLastFailedEvent() {
            when (val action = lastFailedAction ?: return) {
                is RetryAction.DispatchEvent -> {
                    lastFailedAction = null
                    currentState.lastKnownDraft?.let { draft -> setState { it.copy(status = UiStatus.Content(draft)) } }
                    dispatch(action.event)
                }
                is RetryAction.ResumeCompleteSubmission -> {
                    lastFailedAction = null
                    retrySubmissionStage(action.draft, ::completeSubmission)
                }
                is RetryAction.ResumeEnqueuePendingSync -> {
                    lastFailedAction = null
                    retrySubmissionStage(action.draft, ::enqueuePendingSync)
                }
            }
        }

        /** Records [event] as retryable (see [retryLastFailedEvent]) and logs [throwable] via Timber (never
         *  the user-facing message, ADR 0011), mapping it to a safe message via [errorMapper]. */
        private fun emitLoadError(
            event: CatchRecordFlowEvent,
            throwable: Throwable,
            errorMapper: (Throwable) -> SafeUserFacingError = SafeErrorMapper::map,
        ) {
            emitError(RetryAction.DispatchEvent(event), throwable, errorMapper)
        }

        /** As [emitLoadError], but for a submission stage (see [RetryAction]) rather than a whole event.
         *  [errorMapper] is required: every caller already has a specific mapper to pass (see [SafeErrorMapper]). */
        private fun emitSubmissionStageError(
            retryAction: RetryAction,
            throwable: Throwable,
            errorMapper: (Throwable) -> SafeUserFacingError,
        ) {
            emitError(retryAction, throwable, errorMapper)
        }

        private fun emitError(
            retryAction: RetryAction,
            throwable: Throwable,
            errorMapper: (Throwable) -> SafeUserFacingError,
        ) {
            Timber.w(throwable, "CatchRecordFlowViewModel action failed: ${retryAction::class.simpleName}")
            lastFailedAction = retryAction
            val safeError = errorMapper(throwable)
            setState {
                it.copy(
                    status = UiStatus.Error(message = safeError.message, isRetryable = safeError.isRetryable),
                    isSubmitting = false,
                )
            }
        }
    }
