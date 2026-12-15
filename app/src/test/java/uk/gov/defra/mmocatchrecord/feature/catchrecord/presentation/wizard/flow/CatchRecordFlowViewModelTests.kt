@file:Suppress("detekt.MaxLineLength", "detekt.LargeClass")

package uk.gov.defra.mmocatchrecord.feature.catchrecord.presentation.wizard.flow

import app.cash.turbine.test
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import uk.gov.defra.mmocatchrecord.core.architecture.UiStatus
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.submission.remote.CatchRecordUnauthorizedException
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.CatchRecordDraft
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.CatchRecordDraftFactory
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.DmyDate
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.DraftStatus
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.GearUse
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.MeasurementValue
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.PortSelection
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.PortSelectionMode
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.SpeciesWeightEntry
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.SubmissionFailureReason
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.referencedata.GearMeasurementFieldKeys
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.referencedata.GearType
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.referencedata.ReferenceDataRepository
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.referencedata.Vessel

@OptIn(ExperimentalCoroutinesApi::class)
class CatchRecordFlowViewModelTests {
    @Before
    fun setUp() {
        Dispatchers.setMain(StandardTestDispatcher())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Suppress("LongParameterList")
    private fun buildViewModel(
        repository: FakeCatchRecordDraftRepository,
        referenceDataRepository: ReferenceDataRepository = FakeReferenceDataRepository(),
        submissionRepository: FakeCatchRecordSubmissionRepository = FakeCatchRecordSubmissionRepository(),
        connectivityChecker: FakeNetworkConnectivityChecker = FakeNetworkConnectivityChecker(),
        syncScheduler: FakeCatchRecordSyncScheduler = FakeCatchRecordSyncScheduler(),
        clock: () -> Long = { 0L },
        idFactory: () -> String = gearIdSequenceFactory(),
        dispatcher: kotlinx.coroutines.CoroutineDispatcher,
    ) = CatchRecordFlowViewModel(
        repository,
        referenceDataRepository,
        submissionRepository,
        connectivityChecker,
        syncScheduler,
        clock,
        idFactory,
        dispatcher,
    )

    /** Deterministic, unique-per-call id generator for gear uses created during a single test. */
    private fun gearIdSequenceFactory(): () -> String {
        var counter = 0
        return { "gear-use-${counter++}" }
    }

    /**
     * A fully complete, [CatchRecordDraftValidation]-valid draft (trip timing, ports, one confirmed gear
     * use with a stat rectangle and a confirmed species, and the not-landed decision answered `false`) —
     * the minimum a draft must satisfy to reach [WizardStep.CheckYourAnswers]/be submitted. Used by the
     * Phase 8 accept-declaration-and-submit tests below, which exercise submission itself rather than the
     * per-step wizard gating already covered elsewhere.
     */
    private fun CatchRecordDraft.asSubmissionReady(): CatchRecordDraft =
        copy(
            isTripToday = true,
            departureDate = DmyDate(1, 1, 2020),
            returnDate = DmyDate(1, 1, 2020),
            departurePort = PortSelection("port-hastings", PortSelectionMode.Favourite),
            returnPort = PortSelection("port-hastings", PortSelectionMode.Favourite),
            gearUses =
                listOf(
                    GearUse(
                        id = "gear-use-1",
                        gearTypeId = "gear-seine-nets",
                        statisticalSubRectangleCode = "38E95",
                        confirmedUsedOnTrip = true,
                        speciesWeights =
                            listOf(
                                SpeciesWeightEntry(
                                    id = "species-1",
                                    speciesId = "species-cod",
                                    confirmedCaught = true,
                                    weightAboveMinimumSizeKg = 1.0,
                                ),
                            ),
                    ),
                ),
            notLandedStraightAway = false,
        )

    /**
     * Shared setup for the Phase 4 per-gear stat-rectangle loop test: a resumed draft with two confirmed
     * (but no stat-rectangle yet) gear uses, sat on [WizardStep.GearStatRectangle] awaiting the first gear's
     * rectangle. Extracted purely to keep the test body under detekt's [LongMethod] limit.
     */
    private suspend fun TestScope.setUpTwoConfirmedGearsAwaitingStatRectangle():
        Triple<CatchRecordFlowViewModel, GearUse, GearUse> {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val repository = FakeCatchRecordDraftRepository(idFactory = { "draft-1" })
        val started = repository.startDraft("vessel-achilles").getOrThrow()
        val gearOne =
            GearUse(
                id = "gear-use-1",
                gearTypeId = "gear-seine-nets",
                statisticalSubRectangleCode = null,
                confirmedUsedOnTrip = true,
            )
        val gearTwo =
            GearUse(
                id = "gear-use-2",
                gearTypeId = "gear-seine-nets",
                statisticalSubRectangleCode = null,
                confirmedUsedOnTrip = true,
            )
        repository
            .saveDraft(
                started.copy(
                    isTripToday = true,
                    departurePort = PortSelection("port-hastings", PortSelectionMode.Favourite),
                    returnPort = PortSelection("port-hastings", PortSelectionMode.Favourite),
                    gearUses = listOf(gearOne, gearTwo),
                ),
            ).getOrThrow()

        val viewModel = buildViewModel(repository = repository, dispatcher = dispatcher)
        viewModel.dispatch(CatchRecordFlowEvent.EnterFlowForDraft("draft-1"))
        testScheduler.advanceUntilIdle()
        viewModel.dispatch(CatchRecordFlowEvent.ResumeDraft)
        testScheduler.advanceUntilIdle()
        return Triple(viewModel, gearOne, gearTwo)
    }

    @Test
    fun `enter flow with no active draft loads vessels and goes to vessel selection idle state`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val repository = FakeCatchRecordDraftRepository()
            val viewModel = buildViewModel(repository = repository, dispatcher = dispatcher)

            viewModel.state.test {
                assertEquals(CatchRecordFlowViewState(), awaitItem())
                viewModel.dispatch(CatchRecordFlowEvent.EnterFlow)
                assertEquals(UiStatus.Loading, awaitItem().status)
                val loaded = awaitItem()
                assertEquals(UiStatus.Idle, loaded.status)
                assertEquals(WizardStep.VesselSelection, loaded.currentStep)
                assertEquals(2, loaded.vessels.size)
                assertTrue(loaded.previouslyUsedPorts.isEmpty())
            }
        }

    @Test
    fun `selecting a vessel uses its submitted trip history for previously used ports`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val repository = FakeCatchRecordDraftRepository(idFactory = { "draft-past" })
            val past = repository.startDraft("vessel-hercules").getOrThrow()
            repository.saveDraft(past.asSubmissionReady().copy(status = DraftStatus.Submitted)).getOrThrow()
            val viewModel =
                buildViewModel(repository = repository, idFactory = { "draft-new" }, dispatcher = dispatcher)
            viewModel.dispatch(CatchRecordFlowEvent.EnterFlow)
            testScheduler.advanceUntilIdle()

            viewModel.dispatch(CatchRecordFlowEvent.VesselSelected("vessel-hercules"))
            testScheduler.advanceUntilIdle()

            val state = viewModel.state.value
            assertEquals(listOf("port-hastings"), state.previouslyUsedPorts.map { it.id })
            assertEquals(DeparturePortEntryMode.FavouriteList, state.departurePortEntryMode)
        }

    @Test
    fun `selecting a vessel with no trip history falls back to reference data previously used ports`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val repository = FakeCatchRecordDraftRepository()
            val viewModel = buildViewModel(repository = repository, dispatcher = dispatcher)
            viewModel.dispatch(CatchRecordFlowEvent.EnterFlow)
            testScheduler.advanceUntilIdle()

            viewModel.dispatch(CatchRecordFlowEvent.VesselSelected("vessel-achilles"))
            testScheduler.advanceUntilIdle()

            assertEquals(
                listOf("port-hastings", "port-dover"),
                viewModel.state.value.previouslyUsedPorts
                    .map { it.id },
            )
        }

    @Test
    fun `history ports missing from reference data are dropped, never replaced by stub favourites`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val repository = FakeCatchRecordDraftRepository(idFactory = { "draft-past" })
            val past = repository.startDraft("vessel-achilles").getOrThrow()
            repository
                .saveDraft(
                    past.asSubmissionReady().copy(
                        status = DraftStatus.Submitted,
                        departurePort = PortSelection("port-retired", PortSelectionMode.FirstTime),
                        returnPort = PortSelection("port-retired", PortSelectionMode.FirstTime),
                    ),
                ).getOrThrow()
            val viewModel =
                buildViewModel(repository = repository, idFactory = { "draft-new" }, dispatcher = dispatcher)
            viewModel.dispatch(CatchRecordFlowEvent.EnterFlow)
            testScheduler.advanceUntilIdle()

            viewModel.dispatch(CatchRecordFlowEvent.VesselSelected("vessel-achilles"))
            testScheduler.advanceUntilIdle()

            assertTrue(
                viewModel.state.value.previouslyUsedPorts
                    .isEmpty(),
            )
            assertEquals(DeparturePortEntryMode.Search, viewModel.state.value.departurePortEntryMode)
        }

    @Test
    fun `selecting a vessel before ports are loaded still resolves history against reference data`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val repository = FakeCatchRecordDraftRepository(idFactory = { "draft-past" })
            val past = repository.startDraft("vessel-hercules").getOrThrow()
            repository.saveDraft(past.asSubmissionReady().copy(status = DraftStatus.Submitted)).getOrThrow()
            val viewModel =
                buildViewModel(repository = repository, idFactory = { "draft-new" }, dispatcher = dispatcher)

            viewModel.dispatch(CatchRecordFlowEvent.VesselSelected("vessel-hercules"))
            testScheduler.advanceUntilIdle()

            assertEquals(
                listOf("port-hastings"),
                viewModel.state.value.previouslyUsedPorts
                    .map { it.id },
            )
        }

    @Test
    fun `enter flow always starts a new record at vessel selection even when an active draft exists`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val repository = FakeCatchRecordDraftRepository()
            repository.startDraft("vessel-achilles")
            val viewModel = buildViewModel(repository = repository, dispatcher = dispatcher)

            viewModel.state.test {
                awaitItem()
                viewModel.dispatch(CatchRecordFlowEvent.EnterFlow)
                assertEquals(UiStatus.Loading, awaitItem().status)
                val loaded = awaitItem()
                assertEquals(WizardStep.VesselSelection, loaded.currentStep)
                assertEquals(UiStatus.Idle, loaded.status)
                assertFalse(loaded.isDraftPersisted)
                assertEquals(DeparturePortEntryMode.Search, loaded.departurePortEntryMode)
            }
        }

    @Test
    fun `enter flow for draft loads the chosen draft, not just the most recently modified one`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            var draftIdCounter = 0
            val repository = FakeCatchRecordDraftRepository(idFactory = { "draft-${draftIdCounter++}" })
            val chosen = repository.startDraft("vessel-achilles").getOrThrow()
            repository.startDraft("vessel-hercules").getOrThrow()
            val viewModel = buildViewModel(repository = repository, dispatcher = dispatcher)

            viewModel.state.test {
                awaitItem()
                viewModel.dispatch(CatchRecordFlowEvent.EnterFlowForDraft(chosen.id))
                assertEquals(UiStatus.Loading, awaitItem().status)
                val loaded = awaitItem()
                assertEquals(WizardStep.DraftResume, loaded.currentStep)
                assertTrue(loaded.isDraftPersisted)
                assertEquals(chosen.id, (loaded.status as UiStatus.Content).value.id)
                assertEquals(2, loaded.vessels.size)
                assertEquals(DeparturePortEntryMode.FavouriteList, loaded.departurePortEntryMode)
            }
        }

    @Test
    fun `enter flow for an unknown draft id surfaces a terminal non-retryable error`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val repository = FakeCatchRecordDraftRepository()
            val viewModel = buildViewModel(repository = repository, dispatcher = dispatcher)

            viewModel.state.test {
                awaitItem()
                viewModel.dispatch(CatchRecordFlowEvent.EnterFlowForDraft("missing-draft"))
                assertEquals(UiStatus.Loading, awaitItem().status)
                val errored = awaitItem()
                assertTrue(errored.status is UiStatus.Error)
                assertFalse((errored.status as UiStatus.Error).isRetryable)
            }
        }

    @Test
    fun `fresh viewmodel rehydrates persisted draft after process death`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val repository = FakeCatchRecordDraftRepository(idFactory = { "draft-1" })
            val started = repository.startDraft("vessel-achilles").getOrThrow()
            repository.saveDraft(started.copy(isTripToday = false, departureDate = DmyDate(10, 9, 2026))).getOrThrow()

            val recreated = buildViewModel(repository = repository, dispatcher = dispatcher)
            recreated.state.test {
                awaitItem()
                recreated.dispatch(CatchRecordFlowEvent.EnterFlowForDraft("draft-1"))
                awaitItem()
                val loaded = awaitItem()
                assertEquals(WizardStep.DraftResume, loaded.currentStep)
                val draft = (loaded.status as UiStatus.Content<CatchRecordDraft>).value
                assertEquals(DmyDate(10, 9, 2026), draft.departureDate)
                recreated.dispatch(CatchRecordFlowEvent.ResumeDraft)
                val resumed = awaitItem()
                assertEquals(WizardStep.ReturnDate, resumed.currentStep)
            }
        }

    /**
     * Regression test: verifies both [CatchRecordDraft.departureDate] and [CatchRecordDraft.returnDate]
     * (the two values `DepartureDateScreen`/`ReturnDateScreen` seed their fields from) survive a simulated
     * process death — a brand-new [CatchRecordFlowViewModel] instance backed by the same (Room-equivalent)
     * repository must rehydrate both dates from the persisted draft, so re-entering either date step after
     * the app was closed and reopened shows the previously saved value rather than blank fields.
     */
    @Test
    fun `fresh viewmodel rehydrates both departure and return dates after process death`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val repository = FakeCatchRecordDraftRepository(idFactory = { "draft-1" })
            val started = repository.startDraft("vessel-achilles").getOrThrow()
            repository
                .saveDraft(
                    started.copy(
                        isTripToday = false,
                        departureDate = DmyDate(3, 7, 2026),
                        returnDate = DmyDate(5, 7, 2026),
                    ),
                ).getOrThrow()

            val recreated = buildViewModel(repository = repository, dispatcher = dispatcher)
            recreated.state.test {
                awaitItem()
                recreated.dispatch(CatchRecordFlowEvent.EnterFlowForDraft("draft-1"))
                awaitItem()
                val loaded = awaitItem()
                val draft = (loaded.status as UiStatus.Content<CatchRecordDraft>).value
                assertEquals(DmyDate(3, 7, 2026), draft.departureDate)
                assertEquals(DmyDate(5, 7, 2026), draft.returnDate)
            }
        }

    /** ADR 0016: a stub-id draft must not crash on resume — it loses the affected gear's confirmed/
     *  dependent data (user sees "Used on trip?" reset to unanswered), rather than carrying a dead id. */
    @Test
    fun `enter flow reconciles a stub-era draft whose gear type id is absent from live reference data`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val repository = FakeCatchRecordDraftRepository(idFactory = { "draft-1" })
            val started = repository.startDraft("vessel-achilles").getOrThrow()
            val stubEraGearUse =
                GearUse(
                    id = "gear-use-1",
                    gearTypeId = "gear-pots",
                    statisticalSubRectangleCode = "38E95",
                    confirmedUsedOnTrip = true,
                    speciesWeights =
                        listOf(
                            SpeciesWeightEntry(
                                id = "sw-1",
                                speciesId = "species-cod",
                                confirmedCaught = true,
                                weightAboveMinimumSizeKg = 1.0,
                            ),
                        ),
                )
            repository.saveDraft(started.copy(gearUses = listOf(stubEraGearUse))).getOrThrow()
            val liveOnlyReferenceData =
                FakeReferenceDataRepository(gearTypes = listOf(GearType("live-gear-1", "Live gear")))
            val viewModel =
                buildViewModel(
                    repository = repository,
                    referenceDataRepository = liveOnlyReferenceData,
                    dispatcher = dispatcher,
                )

            viewModel.state.test {
                awaitItem()
                viewModel.dispatch(CatchRecordFlowEvent.EnterFlowForDraft("draft-1"))
                awaitItem()
                val loaded = awaitItem()
                val reconciled = (loaded.status as UiStatus.Content<CatchRecordDraft>).value.gearUses.single()
                assertNull(reconciled.statisticalSubRectangleCode)
                assertTrue(reconciled.speciesWeights.isEmpty())
                assertEquals(false, reconciled.confirmedUsedOnTrip)
            }
            val persisted =
                repository
                    .getDraftById("draft-1")
                    .getOrThrow()
                    ?.gearUses
                    ?.single()
            assertEquals(false, persisted?.confirmedUsedOnTrip)
        }

    @Test
    fun `vessel selected with no existing draft persists it immediately so it survives back navigation`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val repository = FakeCatchRecordDraftRepository(idFactory = { "draft-1" })
            val viewModel = buildViewModel(repository = repository, dispatcher = dispatcher)

            viewModel.state.test {
                awaitItem()
                viewModel.dispatch(CatchRecordFlowEvent.VesselSelected("vessel-hercules"))
                assertEquals(UiStatus.Loading, awaitItem().status)
                val loaded = awaitItem()
                assertEquals(WizardStep.TripToday, loaded.currentStep)
                assertEquals("vessel-hercules", (loaded.status as UiStatus.Content<CatchRecordDraft>).value.vesselId)
                assertEquals(DeparturePortEntryMode.Search, loaded.departurePortEntryMode)
                assertTrue(loaded.isDraftPersisted)
            }
            assertEquals(1, repository.startDraftCallCount)
            assertEquals("vessel-hercules", repository.persistedDrafts.single().vesselId)
        }

    @Test
    fun `vessel selection persists exactly one row and subsequent save and continue does not re-create`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val repository = FakeCatchRecordDraftRepository(idFactory = { "draft-1" })
            val viewModel =
                buildViewModel(repository = repository, clock = { 1_725_811_200_000L }, dispatcher = dispatcher)
            viewModel.dispatch(CatchRecordFlowEvent.VesselSelected("vessel-achilles"))
            testScheduler.advanceUntilIdle()
            assertEquals(1, repository.startDraftCallCount)
            assertTrue(viewModel.state.value.isDraftPersisted)

            viewModel.state.test {
                skipItems(1)
                viewModel.dispatch(CatchRecordFlowEvent.TripTodayAnswered(true))
                assertEquals(UiStatus.Loading, awaitItem().status)
                val afterFirstSave = awaitItem()
                assertTrue(afterFirstSave.isDraftPersisted)

                viewModel.dispatch(
                    CatchRecordFlowEvent.SaveAndContinue(
                        (afterFirstSave.status as UiStatus.Content<CatchRecordDraft>).value.copy(
                            departurePort = PortSelection("port-hastings", PortSelectionMode.Favourite),
                        ),
                        WizardStep.ReturnPort,
                    ),
                )
                assertEquals(UiStatus.Loading, awaitItem().status)
                val afterSecondSave = awaitItem()
                assertTrue(afterSecondSave.isDraftPersisted)
            }
            assertEquals(1, repository.startDraftCallCount)
            assertEquals("vessel-achilles", repository.persistedDrafts.single().vesselId)
        }

    @Test
    fun `vessel selected passes the selected vessel's length to gear types`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val repository = FakeCatchRecordDraftRepository(idFactory = { "draft-1" })
            val recordingReferenceData =
                RecordingReferenceDataRepository(
                    FakeReferenceDataRepository(
                        vessels =
                            listOf(
                                Vessel("vessel-achilles", "ACHILLES", lengthOverallMetres = 8.74, pln = "PH101"),
                            ),
                    ),
                )
            val viewModel =
                buildViewModel(
                    repository = repository,
                    referenceDataRepository = recordingReferenceData,
                    dispatcher = dispatcher,
                )

            viewModel.state.test {
                awaitItem()
                viewModel.dispatch(CatchRecordFlowEvent.EnterFlow)
                awaitItem()
                awaitItem()
                viewModel.dispatch(CatchRecordFlowEvent.VesselSelected("vessel-achilles"))
                awaitItem()
                awaitItem()
            }
            assertEquals(listOf(null, 8.74), recordingReferenceData.gearTypesCalls)
        }

    @Test
    fun `selecting a vessel assigns a Trip ID from its PLN and the start time`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val repository = FakeCatchRecordDraftRepository(idFactory = { "draft-1" })
            val referenceData =
                FakeReferenceDataRepository(
                    vessels = listOf(Vessel("vessel-achilles", "ACHILLES", pln = "PH101")),
                )
            // 2026-09-20T10:22:33Z, i.e. 11:22:33 BST
            val viewModel =
                buildViewModel(
                    repository = repository,
                    referenceDataRepository = referenceData,
                    clock = { 1_789_899_753_000L },
                    dispatcher = dispatcher,
                )

            viewModel.dispatch(CatchRecordFlowEvent.EnterFlow)
            testScheduler.advanceUntilIdle()
            viewModel.dispatch(CatchRecordFlowEvent.VesselSelected("vessel-achilles"))
            testScheduler.advanceUntilIdle()

            val persisted = repository.persistedDrafts.single()
            assertEquals("GBR-PH101-200926-112233", persisted.catchRecordReference)
            assertEquals("GBR-PH101-200926-112233", viewModel.state.value.catchRecordReference)
        }

    @Test
    fun `selecting a vessel with no PLN blocks starting a record with a non-retryable error`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val repository = FakeCatchRecordDraftRepository(idFactory = { "draft-1" })
            val referenceData =
                FakeReferenceDataRepository(vessels = listOf(Vessel("vessel-achilles", "ACHILLES", pln = " - ")))
            val viewModel =
                buildViewModel(
                    repository = repository,
                    referenceDataRepository = referenceData,
                    dispatcher = dispatcher,
                )

            viewModel.dispatch(CatchRecordFlowEvent.EnterFlow)
            testScheduler.advanceUntilIdle()
            viewModel.dispatch(CatchRecordFlowEvent.VesselSelected("vessel-achilles"))
            testScheduler.advanceUntilIdle()

            val status = viewModel.state.value.status as UiStatus.Error
            assertTrue(status.message.contains("registration details are missing"))
            assertFalse(status.isRetryable)
            assertEquals(0, repository.startDraftCallCount)
            assertTrue(repository.persistedDrafts.isEmpty())
        }

    @Test
    fun `trip today yes defaults both dates to injected today and skips to departure port`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val repository = FakeCatchRecordDraftRepository(idFactory = { "draft-1" })
            val viewModel =
                buildViewModel(repository = repository, clock = { 1_725_811_200_000L }, dispatcher = dispatcher)
            viewModel.dispatch(CatchRecordFlowEvent.VesselSelected("vessel-achilles"))
            testScheduler.advanceUntilIdle()

            viewModel.state.test {
                skipItems(1)
                viewModel.dispatch(CatchRecordFlowEvent.TripTodayAnswered(true))
                assertEquals(UiStatus.Loading, awaitItem().status)
                val updated = awaitItem()
                val draft = (updated.status as UiStatus.Content<CatchRecordDraft>).value
                assertEquals(WizardStep.DeparturePort, updated.currentStep)
                assertEquals(DmyDate(8, 9, 2024), draft.departureDate)
                assertEquals(DmyDate(8, 9, 2024), draft.returnDate)
            }
        }

    @Test
    fun `trip today no advances to departure date`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val repository = FakeCatchRecordDraftRepository()
            val viewModel = buildViewModel(repository = repository, dispatcher = dispatcher)
            viewModel.dispatch(CatchRecordFlowEvent.VesselSelected("vessel-achilles"))
            testScheduler.advanceUntilIdle()

            viewModel.state.test {
                skipItems(1)
                viewModel.dispatch(CatchRecordFlowEvent.TripTodayAnswered(false))
                assertEquals(UiStatus.Loading, awaitItem().status)
                val updated = awaitItem()
                val draft = (updated.status as UiStatus.Content<CatchRecordDraft>).value
                assertEquals(WizardStep.DepartureDate, updated.currentStep)
                assertNull(draft.departureDate)
                assertNull(draft.returnDate)
            }
        }

    @Test
    fun `delete draft returns to vessel selection and removes persisted draft`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val repository = FakeCatchRecordDraftRepository(idFactory = { "draft-1" })
            val viewModel = buildViewModel(repository = repository, dispatcher = dispatcher)
            repository.startDraft("vessel-achilles")
            viewModel.dispatch(CatchRecordFlowEvent.EnterFlowForDraft("draft-1"))
            testScheduler.advanceUntilIdle()

            viewModel.state.test {
                skipItems(1)
                viewModel.dispatch(CatchRecordFlowEvent.DeleteDraft)
                assertEquals(UiStatus.Loading, awaitItem().status)
                val updated = awaitItem()
                assertEquals(UiStatus.Idle, updated.status)
                assertEquals(WizardStep.VesselSelection, updated.currentStep)
                assertTrue(updated.isDraftDeleted)
            }
            assertTrue(repository.deletedDraftIds.contains("draft-1"))
        }

    @Test
    fun `repository failure surfaces retryable error state`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val referenceData = FakeReferenceDataRepository().apply { failNextOperation = true }
            val viewModel =
                buildViewModel(
                    repository = FakeCatchRecordDraftRepository(),
                    referenceDataRepository = referenceData,
                    dispatcher = dispatcher,
                )

            viewModel.state.test {
                awaitItem()
                viewModel.dispatch(CatchRecordFlowEvent.EnterFlow)
                assertEquals(UiStatus.Loading, awaitItem().status)
                val errored = awaitItem()
                assertTrue(errored.status is UiStatus.Error)
                assertTrue((errored.status as UiStatus.Error).isRetryable)
            }
        }

    @Test
    fun `gear type selected records pending gear type without persisting`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val repository = FakeCatchRecordDraftRepository(idFactory = { "draft-1" })
            val viewModel = buildViewModel(repository = repository, dispatcher = dispatcher)
            viewModel.dispatch(CatchRecordFlowEvent.EnterFlow)
            testScheduler.advanceUntilIdle()
            viewModel.dispatch(CatchRecordFlowEvent.VesselSelected("vessel-achilles"))
            testScheduler.advanceUntilIdle()

            viewModel.state.test {
                skipItems(1)
                viewModel.dispatch(CatchRecordFlowEvent.GearTypeSelected("gear-seine-nets"))
                val updated = awaitItem()
                assertEquals("gear-seine-nets", updated.pendingGearTypeId)
            }
            // GearTypeSelected only records in-memory pending state; it never triggers its own persistence
            // call beyond the one already made by VesselSelected above.
            assertEquals(1, repository.startDraftCallCount)
        }

    /**
     * Regression test for the reported "title always shows Seine nets" bug (see
     * `gearTypeSelected`'s doc comment): a subsequent invalid/unselectable gear-type id (e.g. bypassing the
     * gear-search screen's own UI-level filtering) must *clear* any existing `pendingGearTypeId` rather than
     * silently leaving the previous, now-stale selection in place.
     */
    @Test
    fun `gear type selected with an invalid id clears any previous pending gear type`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val repository = FakeCatchRecordDraftRepository(idFactory = { "draft-1" })
            val viewModel = buildViewModel(repository = repository, dispatcher = dispatcher)
            viewModel.dispatch(CatchRecordFlowEvent.EnterFlow)
            testScheduler.advanceUntilIdle()
            viewModel.dispatch(CatchRecordFlowEvent.VesselSelected("vessel-achilles"))
            testScheduler.advanceUntilIdle()
            viewModel.dispatch(CatchRecordFlowEvent.GearTypeSelected("gear-seine-nets"))
            testScheduler.advanceUntilIdle()
            assertEquals("gear-seine-nets", viewModel.state.value.pendingGearTypeId)

            viewModel.state.test {
                skipItems(1)
                // An id absent from the loaded reference data — exactly like a bypassed/invalid selection,
                // or a real TBC placeholder gear type with an empty measurementFields schema (see
                // StubReferenceDataRepository) reached via a direct event dispatch.
                viewModel.dispatch(CatchRecordFlowEvent.GearTypeSelected("gear-unknown"))
                val updated = awaitItem()
                assertNull(updated.pendingGearTypeId)
            }
        }

    @Test
    fun `gear measurements submitted appends a new gear use and advances to gear summary`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val repository = FakeCatchRecordDraftRepository(idFactory = { "draft-1" })
            val viewModel =
                buildViewModel(repository = repository, idFactory = { "gear-use-1" }, dispatcher = dispatcher)
            viewModel.dispatch(CatchRecordFlowEvent.EnterFlow)
            testScheduler.advanceUntilIdle()
            viewModel.dispatch(CatchRecordFlowEvent.VesselSelected("vessel-achilles"))
            testScheduler.advanceUntilIdle()
            viewModel.dispatch(CatchRecordFlowEvent.GearTypeSelected("gear-seine-nets"))
            testScheduler.advanceUntilIdle()

            viewModel.state.test {
                skipItems(1)
                viewModel.dispatch(
                    CatchRecordFlowEvent.GearMeasurementsSubmitted(
                        mapOf(GearMeasurementFieldKeys.MESH_SIZE_MM to MeasurementValue.Numeric(100.0, "mm")),
                    ),
                )
                assertEquals(UiStatus.Loading, awaitItem().status)
                val updated = awaitItem()
                assertEquals(WizardStep.GearSummary, updated.currentStep)
                assertNull(updated.pendingGearTypeId)
                val draft = (updated.status as UiStatus.Content<CatchRecordDraft>).value
                assertEquals(1, draft.gearUses.size)
                val gearUse = draft.gearUses.single()
                assertEquals("gear-use-1", gearUse.id)
                assertEquals("gear-seine-nets", gearUse.gearTypeId)
                assertEquals(
                    MeasurementValue.Numeric(100.0, "mm"),
                    gearUse.measurements[GearMeasurementFieldKeys.MESH_SIZE_MM],
                )
                assertTrue(!gearUse.confirmedUsedOnTrip)
                assertNull(gearUse.numberOfShots)
            }
        }

    @Test
    fun `resubmitting measurements for an already-added gear use updates it in place after Back navigation`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val repository = FakeCatchRecordDraftRepository(idFactory = { "draft-1" })
            val viewModel = buildViewModel(repository = repository, dispatcher = dispatcher)
            viewModel.dispatch(CatchRecordFlowEvent.EnterFlow)
            testScheduler.advanceUntilIdle()
            viewModel.dispatch(CatchRecordFlowEvent.VesselSelected("vessel-achilles"))
            testScheduler.advanceUntilIdle()
            viewModel.dispatch(CatchRecordFlowEvent.GearTypeSelected("gear-seine-nets"))
            testScheduler.advanceUntilIdle()
            val gearUseId = requireNotNull(viewModel.state.value.pendingGearUseId)
            viewModel.dispatch(
                CatchRecordFlowEvent.GearMeasurementsSubmitted(
                    mapOf(GearMeasurementFieldKeys.MESH_SIZE_MM to MeasurementValue.Numeric(80.0, "mm")),
                    gearTypeId = "gear-seine-nets",
                    gearUseId = gearUseId,
                ),
            )
            testScheduler.advanceUntilIdle()
            assertNull(viewModel.state.value.pendingGearUseId)

            viewModel.dispatch(
                CatchRecordFlowEvent.GearMeasurementsSubmitted(
                    mapOf(GearMeasurementFieldKeys.MESH_SIZE_MM to MeasurementValue.Numeric(90.0, "mm")),
                    gearTypeId = "gear-seine-nets",
                    gearUseId = gearUseId,
                ),
            )
            testScheduler.advanceUntilIdle()

            val state = viewModel.state.value
            assertEquals(WizardStep.GearSummary, state.currentStep)
            val gearUse = (state.status as UiStatus.Content<CatchRecordDraft>).value.gearUses.single()
            assertEquals(gearUseId, gearUse.id)
            assertEquals(
                MeasurementValue.Numeric(90.0, "mm"),
                gearUse.measurements[GearMeasurementFieldKeys.MESH_SIZE_MM],
            )
        }

    @Test
    fun `resubmitting measurements for one gear use leaves a second gear use unchanged`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val repository = FakeCatchRecordDraftRepository(idFactory = { "draft-1" })
            val viewModel = buildViewModel(repository = repository, dispatcher = dispatcher)
            viewModel.dispatch(CatchRecordFlowEvent.EnterFlow)
            testScheduler.advanceUntilIdle()
            viewModel.dispatch(CatchRecordFlowEvent.VesselSelected("vessel-achilles"))
            testScheduler.advanceUntilIdle()

            viewModel.dispatch(CatchRecordFlowEvent.GearTypeSelected("gear-seine-nets"))
            testScheduler.advanceUntilIdle()
            val firstGearUseId = requireNotNull(viewModel.state.value.pendingGearUseId)
            viewModel.dispatch(
                CatchRecordFlowEvent.GearMeasurementsSubmitted(
                    mapOf(GearMeasurementFieldKeys.MESH_SIZE_MM to MeasurementValue.Numeric(80.0, "mm")),
                    gearTypeId = "gear-seine-nets",
                    gearUseId = firstGearUseId,
                ),
            )
            testScheduler.advanceUntilIdle()

            viewModel.dispatch(CatchRecordFlowEvent.GearTypeSelected("gear-seine-nets"))
            testScheduler.advanceUntilIdle()
            val secondGearUseId = requireNotNull(viewModel.state.value.pendingGearUseId)
            viewModel.dispatch(
                CatchRecordFlowEvent.GearMeasurementsSubmitted(
                    mapOf(GearMeasurementFieldKeys.MESH_SIZE_MM to MeasurementValue.Numeric(90.0, "mm")),
                    gearTypeId = "gear-seine-nets",
                    gearUseId = secondGearUseId,
                ),
            )
            testScheduler.advanceUntilIdle()

            // Resubmit (a Back-navigation re-save) for the first gear use only — the second must be untouched.
            viewModel.dispatch(
                CatchRecordFlowEvent.GearMeasurementsSubmitted(
                    mapOf(GearMeasurementFieldKeys.MESH_SIZE_MM to MeasurementValue.Numeric(100.0, "mm")),
                    gearTypeId = "gear-seine-nets",
                    gearUseId = firstGearUseId,
                ),
            )
            testScheduler.advanceUntilIdle()

            val gearUses = (viewModel.state.value.status as UiStatus.Content<CatchRecordDraft>).value.gearUses
            assertEquals(2, gearUses.size)
            val updatedFirst = gearUses.single { it.id == firstGearUseId }
            val untouchedSecond = gearUses.single { it.id == secondGearUseId }
            assertEquals(
                MeasurementValue.Numeric(100.0, "mm"),
                updatedFirst.measurements[GearMeasurementFieldKeys.MESH_SIZE_MM],
            )
            assertEquals(
                MeasurementValue.Numeric(90.0, "mm"),
                untouchedSecond.measurements[GearMeasurementFieldKeys.MESH_SIZE_MM],
            )
        }

    @Test
    fun `gear measurements submitted with no pending gear type and no explicit id is a no-op`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val repository = FakeCatchRecordDraftRepository(idFactory = { "draft-1" })
            val viewModel = buildViewModel(repository = repository, dispatcher = dispatcher)
            viewModel.dispatch(CatchRecordFlowEvent.EnterFlow)
            testScheduler.advanceUntilIdle()
            viewModel.dispatch(CatchRecordFlowEvent.VesselSelected("vessel-achilles"))
            testScheduler.advanceUntilIdle()
            val stepBefore = viewModel.state.value.currentStep

            // Defensive only: a direct event dispatch bypassing gear-type selection entirely, with neither a
            // pending nor an explicit gear type to fall back to — the handler must no-op rather than guess.
            viewModel.dispatch(
                CatchRecordFlowEvent.GearMeasurementsSubmitted(
                    mapOf(GearMeasurementFieldKeys.MESH_SIZE_MM to MeasurementValue.Numeric(80.0, "mm")),
                ),
            )
            testScheduler.advanceUntilIdle()

            assertEquals(stepBefore, viewModel.state.value.currentStep)
            val draft = (viewModel.state.value.status as UiStatus.Content<CatchRecordDraft>).value
            assertTrue(draft.gearUses.isEmpty())
        }

    @Test
    fun `gear measurements submitted with an explicit gear type but no pending gear use id generates a fresh id`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val repository = FakeCatchRecordDraftRepository(idFactory = { "draft-1" })
            val viewModel =
                buildViewModel(
                    repository = repository,
                    idFactory = { "generated-gear-use-id" },
                    dispatcher = dispatcher,
                )
            viewModel.dispatch(CatchRecordFlowEvent.EnterFlow)
            testScheduler.advanceUntilIdle()
            viewModel.dispatch(CatchRecordFlowEvent.VesselSelected("vessel-achilles"))
            testScheduler.advanceUntilIdle()

            // Defensive only: gearTypeId supplied directly (bypassing gear-type selection), so there is no
            // pending gear-use id to reuse either — the handler must mint a fresh one via idFactory().
            viewModel.dispatch(
                CatchRecordFlowEvent.GearMeasurementsSubmitted(
                    mapOf(GearMeasurementFieldKeys.MESH_SIZE_MM to MeasurementValue.Numeric(80.0, "mm")),
                    gearTypeId = "gear-seine-nets",
                ),
            )
            testScheduler.advanceUntilIdle()

            val gearUse = (viewModel.state.value.status as UiStatus.Content<CatchRecordDraft>).value.gearUses.single()
            assertEquals("generated-gear-use-id", gearUse.id)
            assertEquals("gear-seine-nets", gearUse.gearTypeId)
        }

    @Test
    fun `species added with an explicit gear use id targets that gear even when it is already complete`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val repository = FakeCatchRecordDraftRepository(idFactory = { "draft-1" })
            val started = repository.startDraft("vessel-achilles").getOrThrow()
            val completeGear =
                GearUse(
                    id = "gear-use-1",
                    gearTypeId = "gear-seine-nets",
                    statisticalSubRectangleCode = "38E95",
                    confirmedUsedOnTrip = true,
                    speciesWeights =
                        listOf(
                            SpeciesWeightEntry(
                                id = "species-1",
                                speciesId = "species-cod",
                                confirmedCaught = true,
                                weightAboveMinimumSizeKg = 1.0,
                            ),
                        ),
                )
            repository
                .saveDraft(
                    started.copy(
                        isTripToday = true,
                        departurePort = PortSelection("port-hastings", PortSelectionMode.Favourite),
                        returnPort = PortSelection("port-hastings", PortSelectionMode.Favourite),
                        gearUses = listOf(completeGear),
                    ),
                ).getOrThrow()
            val viewModel = buildViewModel(repository = repository, dispatcher = dispatcher)
            viewModel.dispatch(CatchRecordFlowEvent.EnterFlowForDraft("draft-1"))
            testScheduler.advanceUntilIdle()
            viewModel.dispatch(CatchRecordFlowEvent.ResumeDraft)
            testScheduler.advanceUntilIdle()

            viewModel.dispatch(CatchRecordFlowEvent.SpeciesAddedToCurrentGear("species-plaice", "gear-use-1"))
            testScheduler.advanceUntilIdle()

            val state = viewModel.state.value
            assertEquals(WizardStep.GearSpeciesChecklist, state.currentStep)
            val gearUse = (state.status as UiStatus.Content<CatchRecordDraft>).value.gearUses.single()
            assertTrue(gearUse.speciesWeights.any { it.speciesId == "species-plaice" })

            viewModel.dispatch(CatchRecordFlowEvent.SpeciesAddedToCurrentGear("species-haddock", "removed-gear"))
            testScheduler.advanceUntilIdle()
            val unchanged = (viewModel.state.value.status as UiStatus.Content<CatchRecordDraft>).value
            assertTrue(
                unchanged.gearUses.none { gear ->
                    gear.speciesWeights.any { it.speciesId == "species-haddock" }
                },
            )
        }

    @Test
    fun `gear removed persists filtered gear list without changing step`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val repository = FakeCatchRecordDraftRepository(idFactory = { "draft-1" })
            val started = repository.startDraft("vessel-achilles").getOrThrow()
            val gearUseToKeep =
                GearUse(id = "gear-use-keep", gearTypeId = "gear-seine-nets", statisticalSubRectangleCode = null)
            val gearUseToRemove =
                GearUse(id = "gear-use-remove", gearTypeId = "gear-seine-nets", statisticalSubRectangleCode = null)
            repository
                .saveDraft(
                    started.copy(
                        isTripToday = true,
                        departurePort = PortSelection("port-hastings", PortSelectionMode.Favourite),
                        returnPort = PortSelection("port-hastings", PortSelectionMode.Favourite),
                        gearUses = listOf(gearUseToKeep, gearUseToRemove),
                    ),
                ).getOrThrow()

            val viewModel = buildViewModel(repository = repository, dispatcher = dispatcher)
            viewModel.dispatch(CatchRecordFlowEvent.EnterFlowForDraft("draft-1"))
            testScheduler.advanceUntilIdle()
            viewModel.dispatch(CatchRecordFlowEvent.ResumeDraft)
            testScheduler.advanceUntilIdle()

            viewModel.state.test {
                val current = awaitItem()
                val currentDraft = (current.status as UiStatus.Content<CatchRecordDraft>).value
                val updatedDraft = currentDraft.copy(gearUses = listOf(gearUseToKeep))
                viewModel.dispatch(CatchRecordFlowEvent.GearRemoved(updatedDraft))
                assertEquals(UiStatus.Loading, awaitItem().status)
                val afterRemoval = awaitItem()
                assertEquals(WizardStep.GearSummary, afterRemoval.currentStep)
                val draft = (afterRemoval.status as UiStatus.Content<CatchRecordDraft>).value
                assertEquals(listOf("gear-use-keep"), draft.gearUses.map { it.id })
            }
        }

    /**
     * Phase 4/5 interleaved per-gear loop: with two confirmed gears, each gear's stat-rectangle step must
     * complete *and* its species step must complete before the next gear's stat-rectangle step is ever
     * reached (see [nextGearUsePendingStatRectangle]/[nextGearUsePendingSpecies]/[nextWizardStepForDraft]).
     * Once every confirmed gear has both, the flow proceeds to the Phase 5B trip-level
     * [WizardStep.NotLandedStraightAwayDecision] step (not per-gear) — answering `false` there advances
     * straight to [WizardStep.CheckYourAnswers] (Phase 6/7 not yet built), skipping
     * [WizardStep.NotLandedStraightAwaySpecies] entirely.
     */
    @Suppress("LongMethod")
    @Test
    fun `interleaved gear loop completes both gears rectangle and species before 5B decision`() =
        runTest {
            val (viewModel, gearOne, gearTwo) = setUpTwoConfirmedGearsAwaitingStatRectangle()

            viewModel.state.test {
                val current = awaitItem()
                val currentDraft = (current.status as UiStatus.Content<CatchRecordDraft>).value
                assertEquals(WizardStep.GearStatRectangle, current.currentStep)
                assertEquals(gearOne.id, nextGearUsePendingStatRectangle(currentDraft)?.id)

                // Save gear one's rectangle: gear one's own species step is next, NOT gear two's rectangle.
                val afterGearOneRectangle =
                    currentDraft.copy(
                        gearUses =
                            currentDraft.gearUses.map {
                                if (it.id == gearOne.id) it.copy(statisticalSubRectangleCode = "38E95") else it
                            },
                    )
                viewModel.dispatch(
                    CatchRecordFlowEvent.SaveAndContinue(
                        afterGearOneRectangle,
                        nextWizardStepForDraft(afterGearOneRectangle),
                    ),
                )
                assertEquals(UiStatus.Loading, awaitItem().status)
                val afterGearOneRectangleState = awaitItem()
                assertEquals(WizardStep.GearSpeciesSearch, afterGearOneRectangleState.currentStep)
                val draftAfterGearOneRectangle =
                    (afterGearOneRectangleState.status as UiStatus.Content<CatchRecordDraft>).value
                assertEquals(gearOne.id, nextGearUsePendingSpecies(draftAfterGearOneRectangle)?.id)

                // Confirm gear one's species: gear two's rectangle step is next.
                val afterGearOneSpecies =
                    draftAfterGearOneRectangle.copy(
                        gearUses =
                            draftAfterGearOneRectangle.gearUses.map {
                                if (it.id == gearOne.id) {
                                    it.copy(
                                        speciesWeights =
                                            listOf(
                                                SpeciesWeightEntry(
                                                    id = "sw-1",
                                                    speciesId = "species-cod",
                                                    confirmedCaught = true,
                                                    weightAboveMinimumSizeKg = 1.0,
                                                ),
                                            ),
                                    )
                                } else {
                                    it
                                }
                            },
                    )
                viewModel.dispatch(
                    CatchRecordFlowEvent.SaveAndContinue(
                        afterGearOneSpecies,
                        nextWizardStepForDraft(afterGearOneSpecies),
                    ),
                )
                assertEquals(UiStatus.Loading, awaitItem().status)
                val afterGearOneSpeciesState = awaitItem()
                assertEquals(WizardStep.GearStatRectangle, afterGearOneSpeciesState.currentStep)
                val draftAfterGearOneSpecies =
                    (afterGearOneSpeciesState.status as UiStatus.Content<CatchRecordDraft>).value
                assertEquals(gearTwo.id, nextGearUsePendingStatRectangle(draftAfterGearOneSpecies)?.id)

                // Save gear two's rectangle: gear two's own species step is next.
                val afterGearTwoRectangle =
                    draftAfterGearOneSpecies.copy(
                        gearUses =
                            draftAfterGearOneSpecies.gearUses.map {
                                if (it.id == gearTwo.id) it.copy(statisticalSubRectangleCode = "38E98") else it
                            },
                    )
                viewModel.dispatch(
                    CatchRecordFlowEvent.SaveAndContinue(
                        afterGearTwoRectangle,
                        nextWizardStepForDraft(afterGearTwoRectangle),
                    ),
                )
                assertEquals(UiStatus.Loading, awaitItem().status)
                val afterGearTwoRectangleState = awaitItem()
                assertEquals(WizardStep.GearSpeciesSearch, afterGearTwoRectangleState.currentStep)

                // Confirm gear two's species: every confirmed gear is now fully done, so the trip-level
                // Phase 5B decision step is next — not another per-gear step.
                val draftAfterGearTwoRectangle =
                    (afterGearTwoRectangleState.status as UiStatus.Content<CatchRecordDraft>).value
                val afterGearTwoSpecies =
                    draftAfterGearTwoRectangle.copy(
                        gearUses =
                            draftAfterGearTwoRectangle.gearUses.map {
                                if (it.id == gearTwo.id) {
                                    it.copy(
                                        speciesWeights =
                                            listOf(
                                                SpeciesWeightEntry(
                                                    id = "sw-2",
                                                    speciesId = "species-plaice",
                                                    confirmedCaught = true,
                                                    weightAboveMinimumSizeKg = 1.0,
                                                ),
                                            ),
                                    )
                                } else {
                                    it
                                }
                            },
                    )
                viewModel.dispatch(
                    CatchRecordFlowEvent.SaveAndContinue(
                        afterGearTwoSpecies,
                        nextWizardStepForDraft(afterGearTwoSpecies),
                    ),
                )
                assertEquals(UiStatus.Loading, awaitItem().status)
                val afterGearTwoSpeciesState = awaitItem()
                assertEquals(WizardStep.NotLandedStraightAwayDecision, afterGearTwoSpeciesState.currentStep)
                val draftAfterGearTwoSpecies =
                    (afterGearTwoSpeciesState.status as UiStatus.Content<CatchRecordDraft>).value
                assertNull(nextGearUsePendingStatRectangle(draftAfterGearTwoSpecies))
                assertNull(nextGearUsePendingSpecies(draftAfterGearTwoSpecies))

                // Answering "No" to the 5B decision skips WizardStep.NotLandedStraightAwaySpecies entirely,
                // landing on the Phase 8 check-your-answers step directly (Phase 6/7 not yet built — see
                // resolveSubmissionStep's TODO).
                val afterDecision = draftAfterGearTwoSpecies.copy(notLandedStraightAway = false)
                viewModel.dispatch(
                    CatchRecordFlowEvent.SaveAndContinue(afterDecision, nextWizardStepForDraft(afterDecision)),
                )
                assertEquals(UiStatus.Loading, awaitItem().status)
                val afterDecisionState = awaitItem()
                assertEquals(WizardStep.CheckYourAnswers, afterDecisionState.currentStep)
            }
        }

    /** ADR 0017/R7: the Check-your-answers "Change" edit path must carry coordinates alongside the code —
     *  without this, editing an already-completed gear's rectangle would silently drop/stale its
     *  coordinates, since this is a separate dispatch path from the normal add-path [CatchRecordFlowEvent.SaveAndContinue]. */
    @Test
    fun `editing a gear's statistical sub-rectangle persists its centre coordinates too`() =
        runTest {
            val (viewModel, gearOne, _) = setUpTwoConfirmedGearsAwaitingStatRectangle()

            viewModel.state.test {
                awaitItem()
                viewModel.dispatch(
                    CatchRecordFlowEvent.EditGearStatRectangle(
                        gearUseId = gearOne.id,
                        statisticalSubRectangleCode = "38E95",
                        statisticalSubRectangleLatitude = 50.9,
                        statisticalSubRectangleLongitude = 0.6,
                    ),
                )
                assertEquals(UiStatus.Loading, awaitItem().status)
                val edited = awaitItem()
                assertEquals(WizardStep.CheckYourAnswers, edited.currentStep)
                val editedGearUse =
                    (edited.status as UiStatus.Content<CatchRecordDraft>).value.gearUses.first { it.id == gearOne.id }
                assertEquals("38E95", editedGearUse.statisticalSubRectangleCode)
                assertEquals(50.9, editedGearUse.statisticalSubRectangleLatitude)
                assertEquals(0.6, editedGearUse.statisticalSubRectangleLongitude)
            }
        }

    // --- Phase 8: accept-declaration-and-submit online/offline branching -------------------------

    @Test
    fun `accepting the declaration while online and submission succeeds routes to submission success`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val repository = FakeCatchRecordDraftRepository(idFactory = { "draft-1" })
            val started = repository.startDraft("vessel-achilles").getOrThrow()
            repository.saveDraft(started.asSubmissionReady()).getOrThrow()
            val submissionRepository = FakeCatchRecordSubmissionRepository(shouldSucceed = true)
            val connectivityChecker = FakeNetworkConnectivityChecker(connected = true)
            val syncScheduler = FakeCatchRecordSyncScheduler()
            val viewModel =
                buildViewModel(
                    repository = repository,
                    submissionRepository = submissionRepository,
                    connectivityChecker = connectivityChecker,
                    syncScheduler = syncScheduler,
                    dispatcher = dispatcher,
                )
            viewModel.dispatch(CatchRecordFlowEvent.EnterFlowForDraft("draft-1"))
            testScheduler.advanceUntilIdle()
            viewModel.dispatch(CatchRecordFlowEvent.ResumeDraft)
            testScheduler.advanceUntilIdle()

            viewModel.state.test {
                awaitItem()
                viewModel.dispatch(CatchRecordFlowEvent.AcceptDeclarationAndSubmit)
                assertEquals(UiStatus.Loading, awaitItem().status)
                val submitted = awaitItem()
                assertEquals(WizardStep.SubmissionSuccess, submitted.currentStep)
                val draft = (submitted.status as UiStatus.Content<CatchRecordDraft>).value
                assertEquals(DraftStatus.Submitted, draft.status)
                assertTrue("online submission never owes a notification", repository.awaitingNotificationIds.isEmpty())
            }
            assertEquals(listOf(started.id), submissionRepository.submittedDrafts.map { it.id })
            assertTrue(syncScheduler.scheduledDraftIds.isEmpty())
        }

    @Test
    fun `accepting the declaration while online but a transient failure falls back to pending sync`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val repository = FakeCatchRecordDraftRepository(idFactory = { "draft-1" })
            val started = repository.startDraft("vessel-achilles").getOrThrow()
            repository.saveDraft(started.asSubmissionReady()).getOrThrow()
            val submissionRepository =
                FakeCatchRecordSubmissionRepository(shouldSucceed = false, failure = java.io.IOException("offline"))
            val connectivityChecker = FakeNetworkConnectivityChecker(connected = true)
            val syncScheduler = FakeCatchRecordSyncScheduler()
            val viewModel =
                buildViewModel(
                    repository = repository,
                    submissionRepository = submissionRepository,
                    connectivityChecker = connectivityChecker,
                    syncScheduler = syncScheduler,
                    dispatcher = dispatcher,
                )
            viewModel.dispatch(CatchRecordFlowEvent.EnterFlowForDraft("draft-1"))
            testScheduler.advanceUntilIdle()
            viewModel.dispatch(CatchRecordFlowEvent.ResumeDraft)
            testScheduler.advanceUntilIdle()

            viewModel.state.test {
                awaitItem()
                viewModel.dispatch(CatchRecordFlowEvent.AcceptDeclarationAndSubmit)
                assertEquals(UiStatus.Loading, awaitItem().status)
                val submitted = awaitItem()
                assertEquals(WizardStep.SubmissionPendingSync, submitted.currentStep)
                val draft = (submitted.status as UiStatus.Content<CatchRecordDraft>).value
                assertEquals(DraftStatus.PendingSync, draft.status)
            }
            assertEquals(listOf(started.id), syncScheduler.scheduledDraftIds)
        }

    /** B1: the repository persists partial progress (create succeeded) before the overall submit() call
     *  still fails transiently — the PendingSync row must retain that progress, not a stale snapshot. */
    @Test
    fun `B1 a transient failure after partial progress keeps the server id, idempotency key and step`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val repository = FakeCatchRecordDraftRepository(idFactory = { "draft-1" })
            val started = repository.startDraft("vessel-achilles").getOrThrow()
            repository.saveDraft(started.asSubmissionReady()).getOrThrow()
            val submissionRepository =
                FakeCatchRecordSubmissionRepository(
                    shouldSucceed = false,
                    failure = java.io.IOException("offline"),
                    onSubmit = { current ->
                        repository
                            .saveDraft(
                                current.copy(
                                    serverCatchRecordId = "cr-1",
                                    createIdempotencyKey = "create-key-1",
                                    submissionStep = "created",
                                ),
                            ).getOrThrow()
                    },
                )
            val connectivityChecker = FakeNetworkConnectivityChecker(connected = true)
            val syncScheduler = FakeCatchRecordSyncScheduler()
            val viewModel =
                buildViewModel(
                    repository = repository,
                    submissionRepository = submissionRepository,
                    connectivityChecker = connectivityChecker,
                    syncScheduler = syncScheduler,
                    dispatcher = dispatcher,
                )
            viewModel.dispatch(CatchRecordFlowEvent.EnterFlowForDraft("draft-1"))
            testScheduler.advanceUntilIdle()
            viewModel.dispatch(CatchRecordFlowEvent.ResumeDraft)
            testScheduler.advanceUntilIdle()

            viewModel.state.test {
                awaitItem()
                viewModel.dispatch(CatchRecordFlowEvent.AcceptDeclarationAndSubmit)
                assertEquals(UiStatus.Loading, awaitItem().status)
                val submitted = awaitItem()
                val draft = (submitted.status as UiStatus.Content<CatchRecordDraft>).value
                assertEquals("cr-1", draft.serverCatchRecordId)
                assertEquals("create-key-1", draft.createIdempotencyKey)
                assertEquals("created", draft.submissionStep)
                assertEquals(DraftStatus.PendingSync, draft.status)
            }
        }

    /** B1 (re-review finding #4): a successful online submit's reloaded row must retain progress the
     *  repository already persisted (server id/step), not just flip status to Submitted. */
    @Test
    fun `B1 a successful online submission retains the server id and step persisted during submit`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val repository = FakeCatchRecordDraftRepository(idFactory = { "draft-1" })
            val started = repository.startDraft("vessel-achilles").getOrThrow()
            repository.saveDraft(started.asSubmissionReady()).getOrThrow()
            val submissionRepository =
                FakeCatchRecordSubmissionRepository(
                    shouldSucceed = true,
                    onSubmit = { current ->
                        repository
                            .saveDraft(current.copy(serverCatchRecordId = "cr-1", submissionStep = "submitted"))
                            .getOrThrow()
                    },
                )
            val viewModel =
                buildViewModel(
                    repository = repository,
                    submissionRepository = submissionRepository,
                    connectivityChecker = FakeNetworkConnectivityChecker(connected = true),
                    dispatcher = dispatcher,
                )
            viewModel.dispatch(CatchRecordFlowEvent.EnterFlowForDraft("draft-1"))
            testScheduler.advanceUntilIdle()
            viewModel.dispatch(CatchRecordFlowEvent.ResumeDraft)
            testScheduler.advanceUntilIdle()

            viewModel.dispatch(CatchRecordFlowEvent.AcceptDeclarationAndSubmit)
            testScheduler.advanceUntilIdle()

            val content = viewModel.state.value.status as UiStatus.Content<CatchRecordDraft>
            assertEquals(DraftStatus.Submitted, content.value.status)
            assertEquals("cr-1", content.value.serverCatchRecordId)
            assertEquals("submitted", content.value.submissionStep)
        }

    /** B1 (re-review finding #4): a terminal submission failure must persist the progress already
     *  written server-side, not discard it in favour of the stale pre-submit snapshot. */
    @Test
    fun `B1 a terminal submission failure retains the server id persisted before it failed`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val repository = FakeCatchRecordDraftRepository(idFactory = { "draft-1" })
            val started = repository.startDraft("vessel-achilles").getOrThrow()
            repository.saveDraft(started.asSubmissionReady()).getOrThrow()
            val submissionRepository =
                FakeCatchRecordSubmissionRepository(
                    shouldSucceed = false,
                    onSubmit = { current ->
                        repository
                            .saveDraft(current.copy(serverCatchRecordId = "cr-1", submissionStep = "created"))
                            .getOrThrow()
                    },
                )
            val viewModel =
                buildViewModel(
                    repository = repository,
                    submissionRepository = submissionRepository,
                    connectivityChecker = FakeNetworkConnectivityChecker(connected = true),
                    dispatcher = dispatcher,
                )
            viewModel.dispatch(CatchRecordFlowEvent.EnterFlowForDraft("draft-1"))
            testScheduler.advanceUntilIdle()
            viewModel.dispatch(CatchRecordFlowEvent.ResumeDraft)
            testScheduler.advanceUntilIdle()

            viewModel.dispatch(CatchRecordFlowEvent.AcceptDeclarationAndSubmit)
            testScheduler.advanceUntilIdle()

            val content = viewModel.state.value.status as UiStatus.Content<CatchRecordDraft>
            assertEquals(DraftStatus.SubmissionFailed, content.value.status)
            assertEquals("cr-1", content.value.serverCatchRecordId)
            assertEquals("created", content.value.submissionStep)
        }

    @Test
    fun `accepting the declaration while online but a terminal failure sets could-not-send, not pending sync`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val repository = FakeCatchRecordDraftRepository(idFactory = { "draft-1" })
            val started = repository.startDraft("vessel-achilles").getOrThrow()
            repository.saveDraft(started.asSubmissionReady()).getOrThrow()
            val submissionRepository = FakeCatchRecordSubmissionRepository(shouldSucceed = false)
            val connectivityChecker = FakeNetworkConnectivityChecker(connected = true)
            val syncScheduler = FakeCatchRecordSyncScheduler()
            val viewModel =
                buildViewModel(
                    repository = repository,
                    submissionRepository = submissionRepository,
                    connectivityChecker = connectivityChecker,
                    syncScheduler = syncScheduler,
                    dispatcher = dispatcher,
                )
            viewModel.dispatch(CatchRecordFlowEvent.EnterFlowForDraft("draft-1"))
            testScheduler.advanceUntilIdle()
            viewModel.dispatch(CatchRecordFlowEvent.ResumeDraft)
            testScheduler.advanceUntilIdle()

            viewModel.state.test {
                awaitItem()
                viewModel.dispatch(CatchRecordFlowEvent.AcceptDeclarationAndSubmit)
                assertEquals(UiStatus.Loading, awaitItem().status)
                val submitted = awaitItem()
                assertEquals(WizardStep.SubmissionFailed, submitted.currentStep)
                val draft = (submitted.status as UiStatus.Content<CatchRecordDraft>).value
                assertEquals(DraftStatus.SubmissionFailed, draft.status)
            }
            assertTrue(syncScheduler.scheduledDraftIds.isEmpty())
        }

    /** N3: "Try again" must clear the stale reason so the next failure (if any) is not misreported. */
    @Test
    fun `N3 retrying a failed submission clears the previous failure reason and re-queues`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val repository = FakeCatchRecordDraftRepository(idFactory = { "draft-1" })
            val started = repository.startDraft("vessel-achilles").getOrThrow()
            repository.saveDraft(started.asSubmissionReady()).getOrThrow()
            val submissionRepository = FakeCatchRecordSubmissionRepository(shouldSucceed = false)
            val connectivityChecker = FakeNetworkConnectivityChecker(connected = true)
            val syncScheduler = FakeCatchRecordSyncScheduler()
            val viewModel =
                buildViewModel(
                    repository = repository,
                    submissionRepository = submissionRepository,
                    connectivityChecker = connectivityChecker,
                    syncScheduler = syncScheduler,
                    dispatcher = dispatcher,
                )
            viewModel.dispatch(CatchRecordFlowEvent.EnterFlowForDraft("draft-1"))
            testScheduler.advanceUntilIdle()
            viewModel.dispatch(CatchRecordFlowEvent.ResumeDraft)
            testScheduler.advanceUntilIdle()
            viewModel.dispatch(CatchRecordFlowEvent.AcceptDeclarationAndSubmit)
            testScheduler.advanceUntilIdle()

            viewModel.state.test {
                awaitItem()
                viewModel.dispatch(CatchRecordFlowEvent.RetryFailedSubmission)
                assertEquals(UiStatus.Loading, awaitItem().status)
                val retried = awaitItem()
                assertEquals(WizardStep.SubmissionPendingSync, retried.currentStep)
                val draft = (retried.status as UiStatus.Content<CatchRecordDraft>).value
                assertEquals(DraftStatus.PendingSync, draft.status)
                assertNull(draft.submissionFailureReason)
            }
        }

    /** N3: a "Try again" dispatch while the draft is not SubmissionFailed must be a no-op. */
    @Test
    fun `N3 retrying a failed submission is ignored when the draft is not in SubmissionFailed state`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val repository = FakeCatchRecordDraftRepository(idFactory = { "draft-1" })
            val started = repository.startDraft("vessel-achilles").getOrThrow()
            repository.saveDraft(started.asSubmissionReady()).getOrThrow()
            val submissionRepository = FakeCatchRecordSubmissionRepository(shouldSucceed = true)
            val connectivityChecker = FakeNetworkConnectivityChecker(connected = true)
            val syncScheduler = FakeCatchRecordSyncScheduler()
            val viewModel =
                buildViewModel(
                    repository = repository,
                    submissionRepository = submissionRepository,
                    connectivityChecker = connectivityChecker,
                    syncScheduler = syncScheduler,
                    dispatcher = dispatcher,
                )
            viewModel.dispatch(CatchRecordFlowEvent.EnterFlowForDraft("draft-1"))
            testScheduler.advanceUntilIdle()
            viewModel.dispatch(CatchRecordFlowEvent.ResumeDraft)
            testScheduler.advanceUntilIdle()

            viewModel.dispatch(CatchRecordFlowEvent.RetryFailedSubmission)
            testScheduler.advanceUntilIdle()

            assertTrue(submissionRepository.submittedDrafts.isEmpty())
            assertTrue(syncScheduler.scheduledDraftIds.isEmpty())
        }

    @Test
    fun `a 401 is retried once in the same attempt and then fails as needs sign in`() =
        runTest {
            val unauthorized = CatchRecordUnauthorizedException("submit", correlationId = null)
            val (repository, submissionRepository, viewModel) =
                submitOnlineWith(FakeCatchRecordSubmissionRepository(shouldSucceed = false, failure = unauthorized))

            assertEquals(2, submissionRepository.submittedDrafts.size)
            assertEquals(WizardStep.SubmissionFailed, viewModel.state.value.currentStep)
            assertEquals(
                SubmissionFailureReason.NeedsSignIn.name,
                repository.persistedDrafts.single().submissionFailureReason,
            )
        }

    @Test
    fun `a draft deleted mid-submission surfaces an error instead of an endless spinner`() =
        runTest {
            lateinit var repository: FakeCatchRecordDraftRepository
            val submissionRepository =
                FakeCatchRecordSubmissionRepository(
                    shouldSucceed = false,
                    onSubmit = { current ->
                        repository.deleteDraft(current.id).getOrThrow()
                        current
                    },
                )
            val (repo, _, viewModel) = submitOnlineWith(submissionRepository) { repository = it }

            assertTrue(repo.persistedDrafts.isEmpty())
            assertTrue(viewModel.state.value.status is UiStatus.Error)
            assertFalse(viewModel.state.value.isSubmitting)
        }

    @Test
    fun `a failed reload after a submission failure surfaces a retryable error`() =
        runTest {
            lateinit var repository: FakeCatchRecordDraftRepository
            val submissionRepository =
                FakeCatchRecordSubmissionRepository(
                    shouldSucceed = false,
                    onSubmit = { current ->
                        repository.failNextOperation = true
                        current
                    },
                )
            val (_, _, viewModel) = submitOnlineWith(submissionRepository) { repository = it }

            val status = viewModel.state.value.status as UiStatus.Error
            assertTrue(status.isRetryable)
            assertFalse(viewModel.state.value.isSubmitting)
        }

    private suspend fun TestScope.submitOnlineWith(
        submissionRepository: FakeCatchRecordSubmissionRepository,
        onRepository: (FakeCatchRecordDraftRepository) -> Unit = {},
    ): Triple<FakeCatchRecordDraftRepository, FakeCatchRecordSubmissionRepository, CatchRecordFlowViewModel> {
        val repository = FakeCatchRecordDraftRepository(idFactory = { "draft-1" })
        onRepository(repository)
        val started = repository.startDraft("vessel-achilles").getOrThrow()
        repository.saveDraft(started.asSubmissionReady()).getOrThrow()
        val viewModel =
            buildViewModel(
                repository = repository,
                submissionRepository = submissionRepository,
                connectivityChecker = FakeNetworkConnectivityChecker(connected = true),
                dispatcher = StandardTestDispatcher(testScheduler),
            )
        viewModel.dispatch(CatchRecordFlowEvent.EnterFlowForDraft("draft-1"))
        testScheduler.advanceUntilIdle()
        viewModel.dispatch(CatchRecordFlowEvent.ResumeDraft)
        testScheduler.advanceUntilIdle()
        viewModel.dispatch(CatchRecordFlowEvent.AcceptDeclarationAndSubmit)
        testScheduler.advanceUntilIdle()
        return Triple(repository, submissionRepository, viewModel)
    }

    @Test
    fun `accepting the declaration while offline never attempts a submission and enqueues pending sync`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val repository = FakeCatchRecordDraftRepository(idFactory = { "draft-1" })
            val started = repository.startDraft("vessel-achilles").getOrThrow()
            repository.saveDraft(started.asSubmissionReady()).getOrThrow()
            val submissionRepository = FakeCatchRecordSubmissionRepository(shouldSucceed = true)
            val connectivityChecker = FakeNetworkConnectivityChecker(connected = false)
            val syncScheduler = FakeCatchRecordSyncScheduler()
            val viewModel =
                buildViewModel(
                    repository = repository,
                    submissionRepository = submissionRepository,
                    connectivityChecker = connectivityChecker,
                    syncScheduler = syncScheduler,
                    dispatcher = dispatcher,
                )
            viewModel.dispatch(CatchRecordFlowEvent.EnterFlowForDraft("draft-1"))
            testScheduler.advanceUntilIdle()
            viewModel.dispatch(CatchRecordFlowEvent.ResumeDraft)
            testScheduler.advanceUntilIdle()

            viewModel.state.test {
                awaitItem()
                viewModel.dispatch(CatchRecordFlowEvent.AcceptDeclarationAndSubmit)
                assertEquals(UiStatus.Loading, awaitItem().status)
                val submitted = awaitItem()
                assertEquals(WizardStep.SubmissionPendingSync, submitted.currentStep)
                val draft = (submitted.status as UiStatus.Content<CatchRecordDraft>).value
                assertEquals(DraftStatus.PendingSync, draft.status)
            }
            assertTrue(submissionRepository.submittedDrafts.isEmpty())
            assertEquals(listOf(started.id), syncScheduler.scheduledDraftIds)
        }

    /** Regression: a double-tap before recomposition must not queue the draft for sync twice. */
    @Test
    fun `double dispatching accept declaration while offline enqueues pending sync only once`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val repository = FakeCatchRecordDraftRepository(idFactory = { "draft-1" })
            val started = repository.startDraft("vessel-achilles").getOrThrow()
            repository.saveDraft(started.asSubmissionReady()).getOrThrow()
            val submissionRepository = FakeCatchRecordSubmissionRepository(shouldSucceed = true)
            val connectivityChecker = FakeNetworkConnectivityChecker(connected = false)
            val syncScheduler = FakeCatchRecordSyncScheduler()
            val viewModel =
                buildViewModel(
                    repository = repository,
                    submissionRepository = submissionRepository,
                    connectivityChecker = connectivityChecker,
                    syncScheduler = syncScheduler,
                    dispatcher = dispatcher,
                )
            viewModel.dispatch(CatchRecordFlowEvent.EnterFlowForDraft("draft-1"))
            testScheduler.advanceUntilIdle()
            viewModel.dispatch(CatchRecordFlowEvent.ResumeDraft)
            testScheduler.advanceUntilIdle()

            viewModel.dispatch(CatchRecordFlowEvent.AcceptDeclarationAndSubmit)
            viewModel.dispatch(CatchRecordFlowEvent.AcceptDeclarationAndSubmit)
            testScheduler.advanceUntilIdle()

            assertEquals(listOf(started.id), syncScheduler.scheduledDraftIds)
        }

    /** Regression: the same double-tap gap online must not submit the draft twice. */
    @Test
    fun `double dispatching accept declaration while online submits only once`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val repository = FakeCatchRecordDraftRepository(idFactory = { "draft-1" })
            val started = repository.startDraft("vessel-achilles").getOrThrow()
            repository.saveDraft(started.asSubmissionReady()).getOrThrow()
            val submissionRepository = FakeCatchRecordSubmissionRepository(shouldSucceed = true)
            val connectivityChecker = FakeNetworkConnectivityChecker(connected = true)
            val syncScheduler = FakeCatchRecordSyncScheduler()
            val viewModel =
                buildViewModel(
                    repository = repository,
                    submissionRepository = submissionRepository,
                    connectivityChecker = connectivityChecker,
                    syncScheduler = syncScheduler,
                    dispatcher = dispatcher,
                )
            viewModel.dispatch(CatchRecordFlowEvent.EnterFlowForDraft("draft-1"))
            testScheduler.advanceUntilIdle()
            viewModel.dispatch(CatchRecordFlowEvent.ResumeDraft)
            testScheduler.advanceUntilIdle()

            viewModel.dispatch(CatchRecordFlowEvent.AcceptDeclarationAndSubmit)
            viewModel.dispatch(CatchRecordFlowEvent.AcceptDeclarationAndSubmit)
            testScheduler.advanceUntilIdle()

            assertEquals(listOf(started.id), submissionRepository.submittedDrafts.map { it.id })
        }

    /** A draft already queued for sync must never be resubmitted, e.g. a stray late-arriving dispatch. */
    @Test
    fun `accepting the declaration again for an already pending-sync draft is a no-op`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val repository = FakeCatchRecordDraftRepository(idFactory = { "draft-1" })
            val started = repository.startDraft("vessel-achilles").getOrThrow()
            repository.saveDraft(started.asSubmissionReady().copy(status = DraftStatus.PendingSync)).getOrThrow()
            val submissionRepository = FakeCatchRecordSubmissionRepository(shouldSucceed = true)
            val connectivityChecker = FakeNetworkConnectivityChecker(connected = true)
            val syncScheduler = FakeCatchRecordSyncScheduler()
            val viewModel =
                buildViewModel(
                    repository = repository,
                    submissionRepository = submissionRepository,
                    connectivityChecker = connectivityChecker,
                    syncScheduler = syncScheduler,
                    dispatcher = dispatcher,
                )
            viewModel.dispatch(CatchRecordFlowEvent.EnterFlowForDraft("draft-1"))
            testScheduler.advanceUntilIdle()
            viewModel.dispatch(CatchRecordFlowEvent.ResumeDraft)
            testScheduler.advanceUntilIdle()

            viewModel.dispatch(CatchRecordFlowEvent.AcceptDeclarationAndSubmit)
            testScheduler.advanceUntilIdle()

            assertTrue(submissionRepository.submittedDrafts.isEmpty())
            assertTrue(syncScheduler.scheduledDraftIds.isEmpty())
        }

    /** A persisted-Submitted draft (e.g. a stray late-arriving dispatch) must never be resubmitted. */
    @Test
    fun `accepting the declaration again for an already submitted draft is a no-op`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val repository = FakeCatchRecordDraftRepository(idFactory = { "draft-1" })
            val started = repository.startDraft("vessel-achilles").getOrThrow()
            repository.saveDraft(started.asSubmissionReady().copy(status = DraftStatus.Submitted)).getOrThrow()
            val submissionRepository = FakeCatchRecordSubmissionRepository(shouldSucceed = true)
            val connectivityChecker = FakeNetworkConnectivityChecker(connected = true)
            val syncScheduler = FakeCatchRecordSyncScheduler()
            val viewModel =
                buildViewModel(
                    repository = repository,
                    submissionRepository = submissionRepository,
                    connectivityChecker = connectivityChecker,
                    syncScheduler = syncScheduler,
                    dispatcher = dispatcher,
                )
            viewModel.dispatch(CatchRecordFlowEvent.EnterFlowForDraft("draft-1"))
            testScheduler.advanceUntilIdle()
            viewModel.dispatch(CatchRecordFlowEvent.ResumeDraft)
            testScheduler.advanceUntilIdle()

            viewModel.dispatch(CatchRecordFlowEvent.AcceptDeclarationAndSubmit)
            testScheduler.advanceUntilIdle()

            assertTrue(submissionRepository.submittedDrafts.isEmpty())
            assertTrue(syncScheduler.scheduledDraftIds.isEmpty())
        }

    /**
     * Review finding: remote submit succeeding but the local "mark Submitted" save then failing must
     * retry only that local save, never re-submit remotely — see [CatchRecordFlowViewModel.RetryAction].
     */
    @Test
    fun `retry after a local save failure following a successful remote submit does not resubmit`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val repository = FakeCatchRecordDraftRepository(idFactory = { "draft-1" })
            val started = repository.startDraft("vessel-achilles").getOrThrow()
            repository.saveDraft(started.asSubmissionReady()).getOrThrow()
            val submissionRepository = FakeCatchRecordSubmissionRepository(shouldSucceed = true)
            val connectivityChecker = FakeNetworkConnectivityChecker(connected = true)
            val syncScheduler = FakeCatchRecordSyncScheduler()
            val viewModel =
                buildViewModel(
                    repository = repository,
                    submissionRepository = submissionRepository,
                    connectivityChecker = connectivityChecker,
                    syncScheduler = syncScheduler,
                    dispatcher = dispatcher,
                )
            viewModel.dispatch(CatchRecordFlowEvent.EnterFlowForDraft("draft-1"))
            testScheduler.advanceUntilIdle()
            viewModel.dispatch(CatchRecordFlowEvent.ResumeDraft)
            testScheduler.advanceUntilIdle()
            repository.throwOnNextSaveDraft = java.io.IOException("Simulated local save failure")

            viewModel.dispatch(CatchRecordFlowEvent.AcceptDeclarationAndSubmit)
            testScheduler.advanceUntilIdle()
            val errored = viewModel.state.value
            val erroredStatus = errored.status as UiStatus.Error
            assertTrue(erroredStatus.isRetryable)
            assertEquals("We could not save your catch record on this device. Try again.", erroredStatus.message)
            assertFalse(errored.isSubmitting)
            assertEquals(1, submissionRepository.submittedDrafts.size)

            viewModel.dispatch(CatchRecordFlowEvent.Retry)
            testScheduler.advanceUntilIdle()

            val recovered = viewModel.state.value
            assertEquals(WizardStep.SubmissionSuccess, recovered.currentStep)
            assertFalse(recovered.isSubmitting)
            assertEquals(DraftStatus.Submitted, (recovered.status as UiStatus.Content<CatchRecordDraft>).value.status)
            assertEquals(1, submissionRepository.submittedDrafts.size)
        }

    /** Review finding: a thrown exception (not a [Result] failure) from [FakeNetworkConnectivityChecker]
     *  must reset `isSubmitting` and surface a safe, retryable error; Retry then recovers. */
    @Test
    fun `a thrown connectivity check exception resets isSubmitting and retry recovers`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val repository = FakeCatchRecordDraftRepository(idFactory = { "draft-1" })
            val started = repository.startDraft("vessel-achilles").getOrThrow()
            repository.saveDraft(started.asSubmissionReady()).getOrThrow()
            val submissionRepository = FakeCatchRecordSubmissionRepository(shouldSucceed = true)
            val connectivityChecker = FakeNetworkConnectivityChecker(connected = true)
            val syncScheduler = FakeCatchRecordSyncScheduler()
            val viewModel =
                buildViewModel(
                    repository = repository,
                    submissionRepository = submissionRepository,
                    connectivityChecker = connectivityChecker,
                    syncScheduler = syncScheduler,
                    dispatcher = dispatcher,
                )
            viewModel.dispatch(CatchRecordFlowEvent.EnterFlowForDraft("draft-1"))
            testScheduler.advanceUntilIdle()
            viewModel.dispatch(CatchRecordFlowEvent.ResumeDraft)
            testScheduler.advanceUntilIdle()
            connectivityChecker.throwOnNextIsConnected = java.io.IOException("Simulated connectivity failure")

            viewModel.dispatch(CatchRecordFlowEvent.AcceptDeclarationAndSubmit)
            testScheduler.advanceUntilIdle()
            val errored = viewModel.state.value
            val erroredStatus = errored.status as UiStatus.Error
            assertTrue(erroredStatus.isRetryable)
            assertEquals("We could not save your changes. Check your connection and try again.", erroredStatus.message)
            assertFalse(errored.isSubmitting)

            viewModel.dispatch(CatchRecordFlowEvent.Retry)
            testScheduler.advanceUntilIdle()

            val recovered = viewModel.state.value
            assertEquals(WizardStep.SubmissionSuccess, recovered.currentStep)
            assertFalse(recovered.isSubmitting)
            assertEquals(listOf(started.id), submissionRepository.submittedDrafts.map { it.id })
        }

    /** As above, but the thrown exception comes from [FakeCatchRecordSubmissionRepository.submit]. */
    @Test
    fun `a thrown submit exception resets isSubmitting and retry recovers`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val repository = FakeCatchRecordDraftRepository(idFactory = { "draft-1" })
            val started = repository.startDraft("vessel-achilles").getOrThrow()
            repository.saveDraft(started.asSubmissionReady()).getOrThrow()
            val submissionRepository = FakeCatchRecordSubmissionRepository(shouldSucceed = true)
            val connectivityChecker = FakeNetworkConnectivityChecker(connected = true)
            val syncScheduler = FakeCatchRecordSyncScheduler()
            val viewModel =
                buildViewModel(
                    repository = repository,
                    submissionRepository = submissionRepository,
                    connectivityChecker = connectivityChecker,
                    syncScheduler = syncScheduler,
                    dispatcher = dispatcher,
                )
            viewModel.dispatch(CatchRecordFlowEvent.EnterFlowForDraft("draft-1"))
            testScheduler.advanceUntilIdle()
            viewModel.dispatch(CatchRecordFlowEvent.ResumeDraft)
            testScheduler.advanceUntilIdle()
            submissionRepository.throwOnNextSubmit = java.io.IOException("Simulated submit failure")

            viewModel.dispatch(CatchRecordFlowEvent.AcceptDeclarationAndSubmit)
            testScheduler.advanceUntilIdle()
            val errored = viewModel.state.value
            val erroredStatus = errored.status as UiStatus.Error
            assertTrue(erroredStatus.isRetryable)
            assertEquals("We could not save your changes. Check your connection and try again.", erroredStatus.message)
            assertFalse(errored.isSubmitting)

            viewModel.dispatch(CatchRecordFlowEvent.Retry)
            testScheduler.advanceUntilIdle()

            val recovered = viewModel.state.value
            assertEquals(WizardStep.SubmissionSuccess, recovered.currentStep)
            assertFalse(recovered.isSubmitting)
        }

    /** As above, but the thrown exception comes from [FakeCatchRecordDraftRepository.saveDraft] on the
     *  offline pending-sync path, which must retry only [enqueuePendingSync][CatchRecordFlowViewModel]. */
    @Test
    fun `a thrown pending-sync save exception resets isSubmitting and retry recovers`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val repository = FakeCatchRecordDraftRepository(idFactory = { "draft-1" })
            val started = repository.startDraft("vessel-achilles").getOrThrow()
            repository.saveDraft(started.asSubmissionReady()).getOrThrow()
            val submissionRepository = FakeCatchRecordSubmissionRepository(shouldSucceed = true)
            val connectivityChecker = FakeNetworkConnectivityChecker(connected = false)
            val syncScheduler = FakeCatchRecordSyncScheduler()
            val viewModel =
                buildViewModel(
                    repository = repository,
                    submissionRepository = submissionRepository,
                    connectivityChecker = connectivityChecker,
                    syncScheduler = syncScheduler,
                    dispatcher = dispatcher,
                )
            viewModel.dispatch(CatchRecordFlowEvent.EnterFlowForDraft("draft-1"))
            testScheduler.advanceUntilIdle()
            viewModel.dispatch(CatchRecordFlowEvent.ResumeDraft)
            testScheduler.advanceUntilIdle()
            repository.throwOnNextSaveDraft = java.io.IOException("Simulated local save failure")

            viewModel.dispatch(CatchRecordFlowEvent.AcceptDeclarationAndSubmit)
            testScheduler.advanceUntilIdle()
            val errored = viewModel.state.value
            val erroredStatus = errored.status as UiStatus.Error
            assertTrue(erroredStatus.isRetryable)
            assertEquals("We could not save your catch record on this device. Try again.", erroredStatus.message)
            assertFalse(errored.isSubmitting)

            viewModel.dispatch(CatchRecordFlowEvent.Retry)
            testScheduler.advanceUntilIdle()

            val recovered = viewModel.state.value
            assertEquals(WizardStep.SubmissionPendingSync, recovered.currentStep)
            assertFalse(recovered.isSubmitting)
            assertEquals(listOf(started.id), syncScheduler.scheduledDraftIds)
        }

    /**
     * As above, but [FakeCatchRecordSyncScheduler.scheduleSync] throws after the pending-sync save already
     * succeeded: the record is safely saved, so Retry must not duplicate the saved draft or schedule twice.
     */
    @Test
    fun `a thrown scheduleSync exception after a successful save resets isSubmitting and retry recovers`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val repository = FakeCatchRecordDraftRepository(idFactory = { "draft-1" })
            val started = repository.startDraft("vessel-achilles").getOrThrow()
            repository.saveDraft(started.asSubmissionReady()).getOrThrow()
            val submissionRepository = FakeCatchRecordSubmissionRepository(shouldSucceed = true)
            val connectivityChecker = FakeNetworkConnectivityChecker(connected = false)
            val syncScheduler = FakeCatchRecordSyncScheduler()
            val viewModel =
                buildViewModel(
                    repository = repository,
                    submissionRepository = submissionRepository,
                    connectivityChecker = connectivityChecker,
                    syncScheduler = syncScheduler,
                    dispatcher = dispatcher,
                )
            viewModel.dispatch(CatchRecordFlowEvent.EnterFlowForDraft("draft-1"))
            testScheduler.advanceUntilIdle()
            viewModel.dispatch(CatchRecordFlowEvent.ResumeDraft)
            testScheduler.advanceUntilIdle()
            syncScheduler.throwOnNextScheduleSync = java.io.IOException("Simulated scheduler failure")

            viewModel.dispatch(CatchRecordFlowEvent.AcceptDeclarationAndSubmit)
            testScheduler.advanceUntilIdle()
            val errored = viewModel.state.value
            val erroredStatus = errored.status as UiStatus.Error
            assertTrue(erroredStatus.isRetryable)
            assertEquals("We could not save your changes. Check your connection and try again.", erroredStatus.message)
            assertFalse(errored.isSubmitting)
            assertTrue(syncScheduler.scheduledDraftIds.isEmpty())

            viewModel.dispatch(CatchRecordFlowEvent.Retry)
            testScheduler.advanceUntilIdle()

            val recovered = viewModel.state.value
            assertEquals(WizardStep.SubmissionPendingSync, recovered.currentStep)
            assertFalse(recovered.isSubmitting)
            assertEquals(listOf(started.id), syncScheduler.scheduledDraftIds)
        }

    /** ADR 0018: a vessel's existing drafts are resumed only from Home, never adopted by selection. */
    @Test
    fun `vessel selected never reuses an existing active draft for the same vessel`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            var nextId = 0
            val repository = FakeCatchRecordDraftRepository(idFactory = { "draft-${nextId++}" })
            val existing =
                repository
                    .startDraft(
                        CatchRecordDraftFactory.newDraft(
                            vesselId = "vessel-achilles",
                            id = "existing-draft",
                            reference = "ref-existing",
                        ),
                    ).getOrThrow()
            repository
                .saveDraft(
                    existing.copy(
                        isTripToday = false,
                        departureDate = DmyDate(1, 1, 2026),
                        returnDate = DmyDate(2, 1, 2026),
                    ),
                ).getOrThrow()
            val viewModel = buildViewModel(repository = repository, dispatcher = dispatcher)

            viewModel.state.test {
                awaitItem()
                viewModel.dispatch(CatchRecordFlowEvent.VesselSelected("vessel-achilles"))
                assertEquals(UiStatus.Loading, awaitItem().status)
                val loaded = awaitItem()
                val draft = (loaded.status as UiStatus.Content<CatchRecordDraft>).value
                assertTrue("a newly created draft must be marked as persisted", loaded.isDraftPersisted)
                assertTrue("selection must not adopt the existing draft", draft.id != "existing-draft")
                assertNull(draft.isTripToday)
                assertNull(draft.departureDate)
                assertNull(draft.returnDate)
            }
            assertEquals(2, repository.startDraftCallCount)
        }

    /** Regression for the H2 data-loss path: re-answering "trip was today" must not rewrite the dates of
     *  a pre-existing draft for the same vessel. */
    @Test
    fun `answering trip today after selecting a vessel leaves an existing draft's dates untouched`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            var nextId = 0
            val repository = FakeCatchRecordDraftRepository(idFactory = { "draft-${nextId++}" })
            val existing =
                repository
                    .startDraft(
                        CatchRecordDraftFactory.newDraft(
                            vesselId = "vessel-achilles",
                            id = "existing-draft",
                            reference = "ref-existing",
                        ),
                    ).getOrThrow()
            repository
                .saveDraft(
                    existing.copy(
                        isTripToday = false,
                        departureDate = DmyDate(1, 1, 2026),
                        returnDate = DmyDate(2, 1, 2026),
                    ),
                ).getOrThrow()
            val viewModel =
                buildViewModel(repository = repository, clock = { 1_725_811_200_000L }, dispatcher = dispatcher)

            viewModel.dispatch(CatchRecordFlowEvent.VesselSelected("vessel-achilles"))
            testScheduler.advanceUntilIdle()
            viewModel.dispatch(CatchRecordFlowEvent.TripTodayAnswered(true))
            testScheduler.advanceUntilIdle()

            val untouched = repository.getDraftById("existing-draft").getOrThrow()
            assertEquals(DmyDate(1, 1, 2026), untouched?.departureDate)
            assertEquals(DmyDate(2, 1, 2026), untouched?.returnDate)
            assertEquals(false, untouched?.isTripToday)
        }

    /** Re-entrancy guard: a double tap on a vessel must not create two records. */
    @Test
    fun `a second vessel selection dispatched while loading is ignored`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            var nextId = 0
            val repository = FakeCatchRecordDraftRepository(idFactory = { "draft-${nextId++}" })
            val viewModel = buildViewModel(repository = repository, dispatcher = dispatcher)

            viewModel.dispatch(CatchRecordFlowEvent.VesselSelected("vessel-achilles"))
            viewModel.dispatch(CatchRecordFlowEvent.VesselSelected("vessel-achilles"))
            testScheduler.advanceUntilIdle()

            assertEquals(1, repository.startDraftCallCount)
        }

    @Test
    fun `save and continue surfaces a retryable error when saving an already-persisted draft fails`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val repository = FakeCatchRecordDraftRepository(idFactory = { "draft-1" })
            val viewModel = buildViewModel(repository = repository, dispatcher = dispatcher)
            viewModel.dispatch(CatchRecordFlowEvent.VesselSelected("vessel-achilles"))
            testScheduler.advanceUntilIdle()
            viewModel.dispatch(CatchRecordFlowEvent.TripTodayAnswered(true))
            testScheduler.advanceUntilIdle()
            assertTrue(viewModel.state.value.isDraftPersisted)

            repository.failNextOperation = true
            viewModel.state.test {
                skipItems(1)
                val currentDraft = (viewModel.state.value.status as UiStatus.Content<CatchRecordDraft>).value
                viewModel.dispatch(
                    CatchRecordFlowEvent.SaveAndContinue(
                        currentDraft.copy(departurePort = PortSelection("port-hastings", PortSelectionMode.Favourite)),
                        WizardStep.ReturnPort,
                    ),
                )
                assertEquals(UiStatus.Loading, awaitItem().status)
                val errored = awaitItem()
                assertTrue(errored.status is UiStatus.Error)
                assertTrue((errored.status as UiStatus.Error).isRetryable)
            }
            // startDraft is never called a second time once persisted — only saveDraft could have failed.
            assertEquals(1, repository.startDraftCallCount)
        }

    @Test
    fun `removing gear before any draft exists is a no-op`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val repository = FakeCatchRecordDraftRepository()
            val viewModel = buildViewModel(repository = repository, dispatcher = dispatcher)
            val initialStatus = viewModel.state.value.status
            assertFalse(viewModel.state.value.isDraftPersisted)
            val phantomDraft =
                CatchRecordDraftFactory.newDraft(
                    vesselId = "vessel-hercules",
                    id = "draft-x",
                    reference = "ref-x",
                )

            viewModel.dispatch(CatchRecordFlowEvent.GearRemoved(phantomDraft.copy(gearUses = emptyList())))
            testScheduler.advanceUntilIdle()

            assertEquals(initialStatus, viewModel.state.value.status)
            assertEquals(0, repository.startDraftCallCount)
        }

    @Test
    fun `editing gear measurements before any draft exists is a no-op`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val repository = FakeCatchRecordDraftRepository()
            val viewModel = buildViewModel(repository = repository, dispatcher = dispatcher)
            val initialStatus = viewModel.state.value.status
            assertFalse(viewModel.state.value.isDraftPersisted)

            viewModel.dispatch(CatchRecordFlowEvent.EditGearMeasurements("gear-use-missing", emptyMap()))
            testScheduler.advanceUntilIdle()

            assertEquals(initialStatus, viewModel.state.value.status)
            assertEquals(0, repository.startDraftCallCount)
        }

    @Test
    fun `editing a gear rectangle keeps its species and flags them, so submission is blocked`() =
        runTest {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val repository = FakeCatchRecordDraftRepository(idFactory = { "draft-1" })
            val started = repository.startDraft("vessel-achilles").getOrThrow()
            val gearUse =
                GearUse(
                    id = "gear-use-1",
                    gearTypeId = "gear-seine-nets",
                    statisticalSubRectangleCode = "38E95",
                    confirmedUsedOnTrip = true,
                    speciesWeights =
                        listOf(
                            SpeciesWeightEntry(
                                id = "sw-1",
                                speciesId = "species-cod",
                                weightAboveMinimumSizeKg = 5.0,
                                confirmedCaught = true,
                            ),
                        ),
                )
            repository.saveDraft(started.copy(gearUses = listOf(gearUse))).getOrThrow()
            val viewModel = buildViewModel(repository = repository, dispatcher = dispatcher)
            viewModel.dispatch(CatchRecordFlowEvent.EnterFlowForDraft("draft-1"))
            testScheduler.advanceUntilIdle()

            viewModel.dispatch(
                CatchRecordFlowEvent.EditGearStatRectangle(
                    gearUseId = "gear-use-1",
                    statisticalSubRectangleCode = "30F10",
                    statisticalSubRectangleLatitude = null,
                    statisticalSubRectangleLongitude = null,
                ),
            )
            testScheduler.advanceUntilIdle()

            val saved = (viewModel.state.value.status as UiStatus.Content<CatchRecordDraft>).value
            val entry =
                saved.gearUses
                    .single()
                    .speciesWeights
                    .single()
            assertEquals("30F10", saved.gearUses.single().statisticalSubRectangleCode)
            assertEquals(true, entry.needsReview)
            assertEquals(true, entry.confirmedCaught)
            assertEquals(5.0, entry.weightAboveMinimumSizeKg)
            assertEquals("gear-use-1", nextGearUsePendingSpecies(saved)?.id)
            assertEquals(WizardStep.GearSpeciesChecklist, viewModel.state.value.currentStep)
        }
}

/** Records every [getGearTypes] call's `vesselLengthMetres` argument (ADR 0016 band-selection wiring). */
private class RecordingReferenceDataRepository(
    private val delegate: FakeReferenceDataRepository,
) : ReferenceDataRepository by delegate {
    val gearTypesCalls = mutableListOf<Double?>()

    override suspend fun getGearTypes(vesselLengthMetres: Double?): Result<List<GearType>> {
        gearTypesCalls += vesselLengthMetres
        return delegate.getGearTypes(vesselLengthMetres)
    }
}
