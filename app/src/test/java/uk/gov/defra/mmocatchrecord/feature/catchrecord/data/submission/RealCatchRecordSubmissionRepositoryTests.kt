@file:Suppress("detekt.LargeClass")

package uk.gov.defra.mmocatchrecord.feature.catchrecord.data.submission

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.doSuspendableAnswer
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoInteractions
import org.mockito.kotlin.whenever
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.submission.remote.ArtifactMetadataDto
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.submission.remote.CatchRecordHttpException
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.submission.remote.CatchRecordListResponseDto
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.submission.remote.CatchRecordListingItemDto
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.submission.remote.CatchRecordListingProgressDto
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.submission.remote.CatchRecordListingTripDto
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.submission.remote.CatchRecordListingVesselDto
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.submission.remote.CatchRecordRecoverySnapshotDto
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.submission.remote.CatchRecordRemoteDataSource
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.submission.remote.CompleteReplacementPayloadDto
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.submission.remote.ProgressDto
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.submission.remote.SectionCompletionDto
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.submission.remote.StandardSaveResponseDto
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.submission.remote.StatisticalAreaDto
import uk.gov.defra.mmocatchrecord.feature.catchrecord.data.submission.remote.SubmissionResponseDto
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.CatchRecordDraft
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.DraftStatus
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.GearUse
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.MeasurementValue
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.MissingVesselRegistrationException
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.PortSelection
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.PortSelectionMode
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.SpeciesWeightEntry
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.SubmissionMappingException
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft.UnresolvedGearMeasurementException
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.map.MapDataRepository
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.referencedata.GearMeasurementField
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.referencedata.GearMeasurementFieldType
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.referencedata.GearType
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.referencedata.Port
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.referencedata.ReferenceDataRefreshScheduler
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.referencedata.Species
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.referencedata.StatisticalSubRectangle
import uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.referencedata.Vessel
import uk.gov.defra.mmocatchrecord.feature.catchrecord.presentation.wizard.flow.FakeCatchRecordDraftRepository
import uk.gov.defra.mmocatchrecord.feature.catchrecord.presentation.wizard.flow.FakeReferenceDataRepository
import uk.gov.defra.mmocatchrecord.mapdata.MapDataset
import uk.gov.defra.mmocatchrecord.mapdata.SerializableBBox
import uk.gov.defra.mmocatchrecord.mapdata.SerializableMultiPolygon
import uk.gov.defra.mmocatchrecord.mapdata.SerializablePoint
import uk.gov.defra.mmocatchrecord.mapdata.SerializableSubRectangle

private const val REFERENCE = "GBR-PH101-270726-150815"
private const val LEGACY_REFERENCE = "PH101-27072026-150815"

/** [RealCatchRecordSubmissionRepository]'s resumable create/replace/submit sequence (ADR 0026, Phase 4). */
class RealCatchRecordSubmissionRepositoryTests {
    private val draftRepository = FakeCatchRecordDraftRepository()
    private val referenceDataRepository =
        FakeReferenceDataRepository(
            vessels = listOf(Vessel(id = "vessel-1", name = "Boat", pln = "PH101")),
            ports = listOf(Port(id = "port-1", name = "Hastings", statisticalAreaId = "area-1", code = "GBHTG")),
            gearTypes = listOf(GearType(id = "gear-1", name = "Seine net", code = "DRB")),
            species = listOf(Species(id = "species-1", name = "Mackerel", faoCode = "MAC")),
            statisticalSubRectangles =
                listOf(
                    StatisticalSubRectangle(
                        id = "rect-1",
                        code = "38E95",
                        statisticalAreaId = "area-1",
                        icesRectangleName = "38E9",
                    ),
                ),
        )
    private val remote = mock<CatchRecordRemoteDataSource>()
    private var nextKey = 0
    private val idFactory = { "key-${nextKey++}" }

    private fun repository() =
        RealCatchRecordSubmissionRepository(
            remote,
            draftRepository,
            referenceDataRepository,
            idFactory,
            mapDataRepository = datasetOf(datasetRectangle("38E95", "38E9")),
            clock = { 0L },
        )

    private fun fixtureDraft(
        status: String? = null,
        serverCatchRecordId: String? = null,
        serverVersion: Int? = null,
        reference: String? = REFERENCE,
    ): CatchRecordDraft =
        CatchRecordDraft(
            id = "draft-1",
            vesselId = "vessel-1",
            catchRecordReference = reference,
            departurePort = PortSelection("port-1", PortSelectionMode.FirstTime),
            returnPort = PortSelection("port-1", PortSelectionMode.FirstTime),
            isTripToday = true,
            gearUses =
                listOf(
                    GearUse(
                        id = "gear-use-1",
                        gearTypeId = "gear-1",
                        statisticalSubRectangleCode = "38E95",
                        speciesWeights =
                            listOf(SpeciesWeightEntry(id = "sw-1", speciesId = "species-1", confirmedCaught = true)),
                        confirmedUsedOnTrip = true,
                    ),
                ),
            status = DraftStatus.ReadyToSubmit,
            modifiedAtEpochMillis = 0L,
            submissionStep = status,
            serverCatchRecordId = serverCatchRecordId,
            serverVersion = serverVersion,
        )

    private suspend fun seed(draft: CatchRecordDraft) {
        draftRepository.startDraft(draft)
    }

    private fun standardSaveResponse(
        id: String = "cr-1",
        version: Int = 1,
    ) = StandardSaveResponseDto(
        id = id,
        catchRecordReference = REFERENCE,
        status = "DRAFT",
        displayStatus = "Draft",
        version = version,
        savedSection = null,
        sectionCompletion = SectionCompletionDto(trip = true, pairFishing = true, gears = true),
        progress =
            ProgressDto(
                hasUnsubmittedChanges = true,
                numberOfSubmissions = 0,
                incompleteGearAssociationIds = emptyList(),
                currentIncompleteGearAssociationId = null,
                allGearsComplete = true,
            ),
    )

    private fun submissionResponse(
        artifacts: List<ArtifactMetadataDto> = listOf(ArtifactMetadataDto(1, "JSON_SNAPSHOT")),
    ) = SubmissionResponseDto(
        id = "cr-1",
        catchRecordReference = REFERENCE,
        status = "SUBMITTED",
        displayStatus = "Submitted",
        version = 2,
        savedSection = null,
        sectionCompletion = SectionCompletionDto(trip = true, pairFishing = true, gears = true),
        progress = ProgressDto(false, 1, emptyList(), null, true),
        submittedAt = "2026-07-27T15:08:15Z",
        submittedBy = "user-1",
        artifacts = artifacts,
    )

    private fun recoverResponse(
        id: String = "cr-1",
        version: Int = 2,
        status: String = "DRAFT",
        hasUnsubmittedChanges: Boolean = true,
        artifacts: List<ArtifactMetadataDto> = emptyList(),
    ) = CatchRecordRecoverySnapshotDto(
        id = id,
        catchRecordReference = REFERENCE,
        status = status,
        version = version,
        hasUnsubmittedChanges = hasUnsubmittedChanges,
        artifacts = artifacts,
    )

    @Test
    fun `submit stores the highest PDF_RECEIPT submission number from the response`() =
        runTest {
            seed(fixtureDraft(status = "replaced", serverCatchRecordId = "cr-1", serverVersion = 2))
            val artifacts =
                listOf(
                    ArtifactMetadataDto(1, "PDF_RECEIPT"),
                    ArtifactMetadataDto(5, "JSON_SNAPSHOT"),
                    ArtifactMetadataDto(3, "PDF_RECEIPT"),
                )
            whenever(remote.submit(any(), any(), any())).thenReturn(submissionResponse(artifacts))

            val saved = repository().submit(draftRepository.persistedDrafts.single()).getOrThrow()

            assertEquals(3, saved.pdfSubmissionNumber)
            assertEquals(3, draftRepository.persistedDrafts.single().pdfSubmissionNumber)
        }

    @Test
    fun `submit leaves no PDF submission number when the response has no PDF_RECEIPT`() =
        runTest {
            seed(fixtureDraft(status = "replaced", serverCatchRecordId = "cr-1", serverVersion = 2))
            whenever(remote.submit(any(), any(), any())).thenReturn(submissionResponse())

            val saved = repository().submit(draftRepository.persistedDrafts.single()).getOrThrow()

            assertNull(saved.pdfSubmissionNumber)
        }

    @Test
    fun `a conflict recovered as already submitted takes the PDF number from the recovered artifacts`() =
        runTest {
            seed(fixtureDraft(status = "replaced", serverCatchRecordId = "cr-1", serverVersion = 2))
            val conflict = CatchRecordHttpException("submit", 409, "VERSION_CONFLICT", null, retryable = false)
            whenever(remote.submit(any(), any(), any())).thenAnswer { throw conflict }
            whenever(remote.recover("cr-1")).thenReturn(
                recoverResponse(
                    status = "SUBMITTED",
                    hasUnsubmittedChanges = false,
                    artifacts = listOf(ArtifactMetadataDto(2, "PDF_RECEIPT")),
                ),
            )

            val saved = repository().submit(draftRepository.persistedDrafts.single()).getOrThrow()

            assertEquals(2, saved.pdfSubmissionNumber)
        }

    @Test
    fun `replacing the record again clears a previously stored PDF submission number`() =
        runTest {
            seed(
                fixtureDraft(status = "created", serverCatchRecordId = "cr-1", serverVersion = 1)
                    .copy(pdfSubmissionNumber = 4),
            )
            whenever(remote.replace(any(), any(), any())).thenReturn(standardSaveResponse(version = 2))
            whenever(remote.submit(any(), any(), any())).thenReturn(submissionResponse())

            val saved = repository().submit(draftRepository.persistedDrafts.single()).getOrThrow()

            assertNull(saved.pdfSubmissionNumber)
        }

    @Test
    fun `a brand-new draft is created, replaced and submitted in order`() =
        runTest {
            seed(fixtureDraft())
            whenever(remote.createDraft(any(), any())).thenReturn(standardSaveResponse(version = 1))
            whenever(remote.replace(any(), any(), any())).thenReturn(standardSaveResponse(version = 2))
            whenever(remote.submit(any(), any(), any())).thenReturn(submissionResponse())

            val result = repository().submit(draftRepository.persistedDrafts.single())

            assertTrue(result.isSuccess)
            val saved = result.getOrThrow()
            assertEquals("cr-1", saved.serverCatchRecordId)
            assertEquals("submitted", saved.submissionStep)
            verify(remote).createDraft(any(), any())
            verify(remote).replace(any(), any(), any())
            verify(remote).submit(any(), any(), any())
        }

    @Test
    fun `resuming from created skips create and calls replace then submit`() =
        runTest {
            seed(fixtureDraft(status = "created", serverCatchRecordId = "cr-1", serverVersion = 1))
            whenever(remote.replace(any(), any(), any())).thenReturn(standardSaveResponse(version = 2))
            whenever(remote.submit(any(), any(), any())).thenReturn(submissionResponse())

            val result = repository().submit(draftRepository.persistedDrafts.single())

            assertTrue(result.isSuccess)
        }

    private fun datasetRectangle(
        code: String,
        icesName: String,
        objectId: Long = 38313L,
    ) = SerializableSubRectangle(
        code = code,
        objectId = objectId,
        icesName = icesName,
        areaKm2 = 1.0,
        bbox = SerializableBBox(0.0, 50.0, 1.0, 51.0),
        centroid = SerializablePoint(0.5, 50.5),
        geometry = SerializableMultiPolygon(emptyList()),
        isSeaOverlapping = true,
    )

    private fun repositoryWithDataset(vararg rectangles: SerializableSubRectangle) =
        RealCatchRecordSubmissionRepository(
            remote,
            draftRepository,
            referenceDataRepository,
            idFactory,
            mapDataRepository = datasetOf(*rectangles),
            clock = { 0L },
        )

    private fun datasetOf(vararg rectangles: SerializableSubRectangle) =
        MapDataRepository {
            Result.success(
                MapDataset(MapDataset.CURRENT_FORMAT_VERSION, emptyList(), rectangles.toList(), emptyList()),
            )
        }

    private suspend fun replacedStatisticalArea(repository: RealCatchRecordSubmissionRepository): StatisticalAreaDto {
        seed(fixtureDraft(status = "created", serverCatchRecordId = "cr-1", serverVersion = 1))
        whenever(remote.replace(any(), any(), any())).thenReturn(standardSaveResponse(version = 2))
        whenever(remote.submit(any(), any(), any())).thenReturn(submissionResponse())
        assertTrue(repository.submit(draftRepository.persistedDrafts.single()).isSuccess)
        val payload = argumentCaptor<CompleteReplacementPayloadDto>()
        verify(remote).replace(any(), any(), payload.capture())
        return payload.firstValue.gears
            .single()
            .statisticalArea
    }

    @Test
    fun `the statistical area id is the dataset OBJECTID while the snapshot keeps the code`() =
        runTest {
            val area = replacedStatisticalArea(repositoryWithDataset(datasetRectangle("38E95", "38E9", 38313L)))

            assertEquals(StatisticalAreaDto(id = "38313", codeSnapshot = "38E95", nameSnapshot = "38E9"), area)
        }

    @Test
    fun `stub reference-data rectangle ids never reach the payload`() =
        runTest {
            val area = replacedStatisticalArea(repositoryWithDataset(datasetRectangle("38E95", "DATASET")))

            assertEquals("38313", area.id)
            assertEquals("DATASET", area.nameSnapshot)
        }

    @Test
    fun `an unavailable map dataset fails the submission before replace without a mapping error`() =
        runTest {
            seed(fixtureDraft(status = "created", serverCatchRecordId = "cr-1", serverVersion = 1))
            val repository =
                RealCatchRecordSubmissionRepository(
                    remote,
                    draftRepository,
                    referenceDataRepository,
                    idFactory,
                    mapDataRepository = { Result.failure(java.io.IOException("asset")) },
                    clock = { 0L },
                )

            val result = repository.submit(draftRepository.persistedDrafts.single())

            assertTrue(result.exceptionOrNull() is java.io.IOException)
            verify(remote, never()).replace(any(), any(), any())
        }

    @Test
    fun `resuming from replaced skips both create and replace`() =
        runTest {
            seed(fixtureDraft(status = "replaced", serverCatchRecordId = "cr-1", serverVersion = 2))
            whenever(remote.submit(any(), any(), any())).thenReturn(submissionResponse())

            val result = repository().submit(draftRepository.persistedDrafts.single())

            assertTrue(result.isSuccess)
        }

    @Test
    fun `an already-submitted draft makes no network calls at all`() =
        runTest {
            seed(fixtureDraft(status = "submitted", serverCatchRecordId = "cr-1", serverVersion = 2))

            val result = repository().submit(draftRepository.persistedDrafts.single())

            assertTrue(result.isSuccess)
            verifyNoInteractions(remote)
        }

    @Test
    fun `a non-conforming legacy reference is regenerated and written back before create`() =
        runTest {
            seed(fixtureDraft(reference = LEGACY_REFERENCE))
            whenever(remote.createDraft(any(), any())).thenReturn(standardSaveResponse(version = 1))
            whenever(remote.replace(any(), any(), any())).thenReturn(standardSaveResponse(version = 2))
            whenever(remote.submit(any(), any(), any())).thenReturn(submissionResponse())

            val result = repository().submit(draftRepository.persistedDrafts.single())

            assertTrue(result.isSuccess)
            assertTrue(
                result
                    .getOrThrow()
                    .catchRecordReference
                    .orEmpty()
                    .startsWith("GBR-PH101-"),
            )
        }

    @Test
    fun `a create idempotency conflict recovers the id from the owner listing`() =
        runTest {
            seed(fixtureDraft())
            val conflict = CatchRecordHttpException("createDraft", 409, "IDEMPOTENCY_CONFLICT", null, retryable = false)
            whenever(remote.createDraft(any(), any())).thenAnswer { throw conflict }
            whenever(remote.list(limit = 100)).thenReturn(
                CatchRecordListResponseDto(
                    items =
                        listOf(
                            CatchRecordListingItemDto(
                                id = "cr-1",
                                catchRecordReference = REFERENCE,
                                status = "DRAFT",
                                displayStatus = "Draft",
                                version = 1,
                                vessel = CatchRecordListingVesselDto(),
                                trip = CatchRecordListingTripDto(),
                                createdAt = "2026-07-27T15:00:00Z",
                                updatedAt = "2026-07-27T15:00:00Z",
                                submittedAt = null,
                                completedAt = null,
                                progress = CatchRecordListingProgressDto(),
                            ),
                        ),
                    limit = 100,
                    count = 1,
                ),
            )
            whenever(remote.recover("cr-1")).thenReturn(recoverResponse(version = 1))
            whenever(remote.replace(any(), any(), any())).thenReturn(standardSaveResponse(version = 2))
            whenever(remote.submit(any(), any(), any())).thenReturn(submissionResponse())

            val result = repository().submit(draftRepository.persistedDrafts.single())

            assertTrue(result.isSuccess)
            assertEquals("cr-1", result.getOrThrow().serverCatchRecordId)
        }

    @Test
    fun `a submit conflict that is COMPLETE server-side with no unsubmitted changes is treated as success`() =
        runTest {
            seed(fixtureDraft(status = "replaced", serverCatchRecordId = "cr-1", serverVersion = 2))
            val conflict = CatchRecordHttpException("submit", 409, "VERSION_CONFLICT", null, retryable = false)
            whenever(remote.submit(any(), any(), any())).thenAnswer { throw conflict }
            whenever(remote.recover("cr-1"))
                .thenReturn(recoverResponse(status = "COMPLETE", hasUnsubmittedChanges = false))

            val result = repository().submit(draftRepository.persistedDrafts.single())

            assertTrue(result.isSuccess)
            assertEquals("submitted", result.getOrThrow().submissionStep)
        }

    @Test
    fun `B2 a SUBMITTED conflict that still has unsubmitted changes is not treated as success`() =
        runTest {
            seed(fixtureDraft(status = "replaced", serverCatchRecordId = "cr-1", serverVersion = 2))
            val conflict = CatchRecordHttpException("submit", 409, "VERSION_CONFLICT", null, retryable = false)
            whenever(remote.submit(any(), any(), any())).thenAnswer { throw conflict }
            whenever(remote.recover("cr-1"))
                .thenReturn(recoverResponse(status = "SUBMITTED", hasUnsubmittedChanges = true))

            val result = repository().submit(draftRepository.persistedDrafts.single())

            assertFalse(result.isSuccess)
        }

    @Test
    fun `B2 a replace conflict refreshes the version and retries exactly once`() =
        runTest {
            seed(fixtureDraft(status = "created", serverCatchRecordId = "cr-1", serverVersion = 1))
            val conflict = CatchRecordHttpException("replace", 409, "VERSION_CONFLICT", null, retryable = false)
            whenever(remote.replace(eq("cr-1"), eq("1"), any())).thenAnswer { throw conflict }
            whenever(remote.recover("cr-1")).thenReturn(recoverResponse(version = 5))
            whenever(remote.replace(eq("cr-1"), eq("5"), any())).thenReturn(standardSaveResponse(version = 6))
            whenever(remote.submit(any(), any(), any())).thenReturn(submissionResponse())

            val result = repository().submit(draftRepository.persistedDrafts.single())

            assertTrue(result.isSuccess)
            verify(remote, times(2)).replace(any(), any(), any())
        }

    @Test
    fun `B2 a replace conflict that never resolves stops after one refresh, not an infinite loop`() =
        runTest {
            seed(fixtureDraft(status = "created", serverCatchRecordId = "cr-1", serverVersion = 1))
            val conflict = CatchRecordHttpException("replace", 409, "VERSION_CONFLICT", null, retryable = false)
            whenever(remote.replace(any(), any(), any())).thenAnswer { throw conflict }
            whenever(remote.recover("cr-1")).thenReturn(recoverResponse(version = 5))

            val result = repository().submit(draftRepository.persistedDrafts.single())

            assertFalse(result.isSuccess)
            verify(remote, times(2)).replace(any(), any(), any())
            verify(remote, times(1)).recover("cr-1")
        }

    @Test
    fun `B2 a submit idempotency conflict that never resolves stops after one refresh and rotates the key`() =
        runTest {
            seed(fixtureDraft(status = "replaced", serverCatchRecordId = "cr-1", serverVersion = 2))
            val conflict = CatchRecordHttpException("submit", 409, "IDEMPOTENCY_CONFLICT", null, retryable = false)
            val keysAtCallTime = mutableListOf<String>()
            whenever(remote.submit(any(), any(), any())).thenAnswer { invocation ->
                val key = invocation.getArgument<String>(2)
                // Each key must already be persisted before the call that uses it (lost-response replay).
                assertEquals(key, draftRepository.persistedDrafts.single().submitIdempotencyKey)
                keysAtCallTime += key
                throw conflict
            }
            whenever(remote.recover("cr-1")).thenReturn(recoverResponse(version = 2, status = "DRAFT"))

            val result = repository().submit(draftRepository.persistedDrafts.single())

            assertFalse(result.isSuccess)
            assertEquals(2, keysAtCallTime.size)
            assertNotEquals(keysAtCallTime[0], keysAtCallTime[1])
        }

    @Test
    fun `B1 a transient IOException on submit is retried with the same idempotency key and If-Match`() =
        runTest {
            seed(fixtureDraft(status = "replaced", serverCatchRecordId = "cr-1", serverVersion = 2))
            whenever(remote.submit(any(), any(), any())).thenAnswer { throw java.io.IOException("offline") }
            val sharedRepository = repository()

            val first = sharedRepository.submit(draftRepository.persistedDrafts.single())

            assertFalse(first.isSuccess)
            val keyAfterFirst = draftRepository.persistedDrafts.single().submitIdempotencyKey
            requireNotNull(keyAfterFirst)

            whenever(remote.submit(any(), any(), any())).thenReturn(submissionResponse())
            val second = sharedRepository.submit(draftRepository.persistedDrafts.single())

            assertTrue(second.isSuccess)
            verify(remote, times(2)).submit(eq("cr-1"), eq("2"), eq(keyAfterFirst))
        }

    @Test
    fun `B2 a submit conflict recovered as a newer DRAFT version refreshes version and key before succeeding`() =
        runTest {
            seed(fixtureDraft(status = "replaced", serverCatchRecordId = "cr-1", serverVersion = 2))
            val conflict = CatchRecordHttpException("submit", 409, "VERSION_CONFLICT", null, retryable = false)
            whenever(remote.recover("cr-1")).thenReturn(recoverResponse(version = 5, status = "DRAFT"))
            val keysAtCallTime = mutableListOf<String>()
            whenever(remote.submit(eq("cr-1"), any(), any())).thenAnswer { invocation ->
                keysAtCallTime += invocation.getArgument<String>(2)
                if (invocation.getArgument<String>(1) == "2") throw conflict else submissionResponse()
            }

            val result = repository().submit(draftRepository.persistedDrafts.single())

            assertTrue(result.isSuccess)
            val saved = result.getOrThrow()
            assertEquals("submitted", saved.submissionStep)
            assertEquals(5, saved.serverVersion)
            assertNotEquals(keysAtCallTime[0], saved.submitIdempotencyKey)
        }

    @Test
    fun `B2 a create conflict recovered as SUBMITTED server-side ends submitted without further writes`() =
        runTest {
            seed(fixtureDraft())
            val conflict = CatchRecordHttpException("createDraft", 409, "IDEMPOTENCY_CONFLICT", null, retryable = false)
            whenever(remote.createDraft(any(), any())).thenAnswer { throw conflict }
            whenever(remote.list(limit = 100)).thenReturn(
                CatchRecordListResponseDto(
                    items =
                        listOf(
                            CatchRecordListingItemDto(
                                id = "cr-1",
                                catchRecordReference = REFERENCE,
                                status = "SUBMITTED",
                                displayStatus = "Submitted",
                                version = 3,
                                vessel = CatchRecordListingVesselDto(),
                                trip = CatchRecordListingTripDto(),
                                createdAt = "2026-07-27T15:00:00Z",
                                updatedAt = "2026-07-27T15:00:00Z",
                                submittedAt = "2026-07-27T15:05:00Z",
                                completedAt = null,
                                progress = CatchRecordListingProgressDto(),
                            ),
                        ),
                    limit = 100,
                    count = 1,
                ),
            )
            whenever(remote.recover("cr-1"))
                .thenReturn(recoverResponse(version = 3, status = "SUBMITTED", hasUnsubmittedChanges = false))

            val result = repository().submit(draftRepository.persistedDrafts.single())

            assertTrue(result.isSuccess)
            val saved = result.getOrThrow()
            assertEquals("submitted", saved.submissionStep)
            assertEquals("cr-1", saved.serverCatchRecordId)
            verify(remote, never()).replace(any(), any(), any())
            verify(remote, never()).submit(any(), any(), any())
        }

    @Test
    fun `B2 ensureReplaced never PUTs onto a SUBMITTED record with unsubmitted changes`() =
        runTest {
            seed(fixtureDraft(status = "created", serverCatchRecordId = "cr-1", serverVersion = 1))
            val conflict = CatchRecordHttpException("replace", 409, "VERSION_CONFLICT", null, retryable = false)
            whenever(remote.replace(any(), any(), any())).thenAnswer { throw conflict }
            whenever(remote.recover("cr-1"))
                .thenReturn(recoverResponse(status = "SUBMITTED", hasUnsubmittedChanges = true))

            val result = repository().submit(draftRepository.persistedDrafts.single())

            assertFalse(result.isSuccess)
            verify(remote, times(1)).replace(any(), any(), any())
        }

    @Test
    fun `S5 a 404 on replace clears resumable state so the next attempt restarts from create`() =
        runTest {
            seed(fixtureDraft(status = "created", serverCatchRecordId = "cr-1", serverVersion = 1))
            val notFound = CatchRecordHttpException("replace", 404, "CATCH_RECORD_NOT_FOUND", null, retryable = false)
            whenever(remote.replace(any(), any(), any())).thenAnswer { throw notFound }

            val result = repository().submit(draftRepository.persistedDrafts.single())

            assertFalse(result.isSuccess)
            val saved = draftRepository.persistedDrafts.single()
            assertNull(saved.serverCatchRecordId)
            assertNull(saved.serverVersion)
            assertNull(saved.submissionStep)
            assertNull(saved.createIdempotencyKey)
            assertNull(saved.submitIdempotencyKey)
            assertNull(saved.pdfSubmissionNumber)
        }

    @Test
    fun `S5 a 404 on submit clears resumable state so the next attempt restarts from create`() =
        runTest {
            seed(fixtureDraft(status = "replaced", serverCatchRecordId = "cr-1", serverVersion = 2))
            val notFound = CatchRecordHttpException("submit", 404, "CATCH_RECORD_NOT_FOUND", null, retryable = false)
            whenever(remote.submit(any(), any(), any())).thenAnswer { throw notFound }

            val result = repository().submit(draftRepository.persistedDrafts.single())

            assertFalse(result.isSuccess)
            val saved = draftRepository.persistedDrafts.single()
            assertNull(saved.serverCatchRecordId)
            assertNull(saved.submissionStep)
        }

    @Test
    fun `B1 submit reloads the latest persisted row before resuming, never overwriting newer progress`() =
        runTest {
            // The in-memory `draft` passed in is stale (no progress at all), but the persisted row has
            // already advanced to "replaced" by a previous attempt — resume from there, not from scratch.
            seed(fixtureDraft(status = "replaced", serverCatchRecordId = "cr-1", serverVersion = 2))
            val staleInMemoryDraft = fixtureDraft()
            whenever(remote.submit(any(), any(), any())).thenReturn(submissionResponse())

            val result = repository().submit(staleInMemoryDraft)

            assertTrue(result.isSuccess)
            verify(remote, never()).createDraft(any(), any())
            verify(remote, never()).replace(any(), any(), any())
        }

    @Test
    fun `B1 two concurrent submit calls for the same draft do not double-create`() =
        runTest {
            seed(fixtureDraft())
            val secondCallStarted = CompletableDeferred<Unit>()
            whenever(remote.createDraft(any(), any())).doSuspendableAnswer {
                secondCallStarted.await()
                standardSaveResponse(version = 1)
            }
            whenever(remote.replace(any(), any(), any())).thenReturn(standardSaveResponse(version = 2))
            whenever(remote.submit(any(), any(), any())).thenReturn(submissionResponse())
            val sharedRepository = repository()
            val draft = draftRepository.persistedDrafts.single()

            // `first` blocks inside createDraft (holding the per-draft mutex) until `second` has actually
            // started and is contending for that same mutex, proving this is a real race, not two serial calls.
            val first = async { sharedRepository.submit(draft) }
            val second =
                async {
                    secondCallStarted.complete(Unit)
                    sharedRepository.submit(draft)
                }

            assertTrue(first.await().isSuccess)
            assertTrue(second.await().isSuccess)
            verify(remote, times(1)).createDraft(any(), any())
        }

    @Test
    fun `an unresolvable reference-data field surfaces as a terminal mapping failure, not a crash`() =
        runTest {
            val noCodePorts =
                FakeReferenceDataRepository(
                    ports = listOf(Port(id = "port-1", name = "Hastings", statisticalAreaId = "area-1")),
                )
            seed(fixtureDraft(status = "created", serverCatchRecordId = "cr-1", serverVersion = 1))
            val repository =
                RealCatchRecordSubmissionRepository(
                    remote,
                    draftRepository,
                    noCodePorts,
                    idFactory,
                    mapDataRepository = datasetOf(datasetRectangle("38E95", "38E9")),
                    clock = { 0L },
                )

            val result = repository.submit(draftRepository.persistedDrafts.single())

            assertFalse(result.isSuccess)
            assertTrue(result.exceptionOrNull() is SubmissionMappingException)
        }

    @Test
    fun `a blank apiMeasurementId is a transient mapping failure that schedules a reference-data refresh`() =
        runTest {
            val staleGearData =
                FakeReferenceDataRepository(
                    vessels = referenceDataRepository.getVessels().getOrThrow(),
                    ports = referenceDataRepository.getPorts().getOrThrow(),
                    gearTypes =
                        listOf(
                            GearType(
                                id = "gear-1",
                                name = "Seine net",
                                code = "DRB",
                                measurementFields =
                                    listOf(
                                        GearMeasurementField(
                                            key = "mesh_size_mm",
                                            label = "Mesh",
                                            type = GearMeasurementFieldType.Decimal,
                                        ),
                                    ),
                            ),
                        ),
                    species = referenceDataRepository.getSpecies().getOrThrow(),
                    statisticalSubRectangles = referenceDataRepository.getStatisticalSubRectangles().getOrThrow(),
                )
            val draft =
                fixtureDraft(status = "created", serverCatchRecordId = "cr-1", serverVersion = 1)
                    .copy(
                        gearUses =
                            listOf(
                                GearUse(
                                    id = "gear-use-1",
                                    gearTypeId = "gear-1",
                                    statisticalSubRectangleCode = "38E95",
                                    measurements = mapOf("mesh_size_mm" to MeasurementValue.Numeric(80.0, "mm")),
                                    confirmedUsedOnTrip = true,
                                ),
                            ),
                    )
            seed(draft)
            val scheduler = mock<ReferenceDataRefreshScheduler>()
            val repository =
                RealCatchRecordSubmissionRepository(
                    remote,
                    draftRepository,
                    staleGearData,
                    idFactory,
                    scheduler,
                    mapDataRepository = datasetOf(datasetRectangle("38E95", "38E9")),
                    clock = { 0L },
                )

            val result = repository.submit(draftRepository.persistedDrafts.single())

            assertTrue(result.exceptionOrNull() is UnresolvedGearMeasurementException)
            verify(scheduler).scheduleRefreshAfterSignIn()
        }

    @Test
    fun `a draft that no longer exists fails without any network call`() =
        runTest {
            val result = repository().submit(fixtureDraft())

            assertTrue(result.isFailure)
            verifyNoInteractions(remote)
        }

    @Test
    fun `a cancellation mid-submission is rethrown, never returned as a failure`() =
        runTest {
            seed(fixtureDraft())
            whenever(remote.createDraft(any(), any())).thenAnswer { throw CancellationException("stopped") }

            val thrown = runCatching { repository().submit(draftRepository.persistedDrafts.single()) }

            assertTrue(thrown.exceptionOrNull() is CancellationException)
        }

    @Test
    fun `a legacy reference with an unknown vessel fails as a missing registration`() =
        runTest {
            seed(fixtureDraft(reference = LEGACY_REFERENCE).copy(vesselId = "vessel-unknown"))

            val result = repository().submit(draftRepository.persistedDrafts.single())

            assertTrue(result.exceptionOrNull() is MissingVesselRegistrationException)
        }

    @Test
    fun `a legacy reference on a vessel with no usable PLN fails as a missing registration`() =
        runTest {
            val blankPln =
                FakeReferenceDataRepository(vessels = listOf(Vessel(id = "vessel-1", name = "Boat", pln = "--")))
            seed(fixtureDraft(reference = LEGACY_REFERENCE))
            val repository =
                RealCatchRecordSubmissionRepository(
                    remote,
                    draftRepository,
                    blankPln,
                    idFactory,
                    mapDataRepository = datasetOf(datasetRectangle("38E95", "38E9")),
                    clock = { 0L },
                )

            val result = repository.submit(draftRepository.persistedDrafts.single())

            assertTrue(result.exceptionOrNull() is MissingVesselRegistrationException)
        }

    @Test
    fun `a non-conflict create failure is rethrown and reuses the persisted create key`() =
        runTest {
            seed(fixtureDraft().copy(createIdempotencyKey = "existing-key"))
            val serverError = CatchRecordHttpException("createDraft", 500, null, null, retryable = true)
            whenever(remote.createDraft(any(), any())).thenAnswer { throw serverError }

            val result = repository().submit(draftRepository.persistedDrafts.single())

            assertEquals(serverError, result.exceptionOrNull())
            verify(remote).createDraft(any(), eq("existing-key"))
            verify(remote, never()).list(anyOrNull(), anyOrNull())
        }

    @Test
    fun `a create conflict with no matching listed record fails terminally`() =
        runTest {
            seed(fixtureDraft())
            val conflict = CatchRecordHttpException("createDraft", 409, "IDEMPOTENCY_CONFLICT", null, retryable = false)
            whenever(remote.createDraft(any(), any())).thenAnswer { throw conflict }
            whenever(remote.list(limit = 100)).thenReturn(CatchRecordListResponseDto(emptyList(), 100, 0))

            val result = repository().submit(draftRepository.persistedDrafts.single())

            assertTrue(result.exceptionOrNull() is IllegalStateException)
            verify(remote, never()).recover(any())
        }

    @Test
    fun `a create conflict recovered as a non-draft record with unsubmitted changes fails terminally`() =
        runTest {
            seed(fixtureDraft())
            val conflict = CatchRecordHttpException("createDraft", 409, "IDEMPOTENCY_CONFLICT", null, retryable = false)
            whenever(remote.createDraft(any(), any())).thenAnswer { throw conflict }
            whenever(remote.list(limit = 100)).thenReturn(CatchRecordListResponseDto(listOf(listingItem()), 100, 1))
            whenever(remote.recover("cr-1")).thenReturn(recoverResponse(status = "SUBMITTED"))

            val result = repository().submit(draftRepository.persistedDrafts.single())

            assertTrue(result.exceptionOrNull() is IllegalStateException)
            verify(remote, never()).replace(any(), any(), any())
        }

    @Test
    fun `a 412 on replace is treated as a version conflict and refreshed`() =
        runTest {
            seed(fixtureDraft(status = "created", serverCatchRecordId = "cr-1", serverVersion = 1))
            val stale = CatchRecordHttpException("replace", 412, "PRECONDITION_FAILED", null, retryable = false)
            whenever(remote.replace(eq("cr-1"), any(), any())).thenAnswer { invocation ->
                if (invocation.getArgument<String>(1) == "1") throw stale else standardSaveResponse(version = 4)
            }
            whenever(remote.recover("cr-1")).thenReturn(recoverResponse(version = 3))
            whenever(remote.submit(any(), any(), any())).thenReturn(submissionResponse())

            val result = repository().submit(draftRepository.persistedDrafts.single())

            assertTrue(result.isSuccess)
            verify(remote).replace(eq("cr-1"), eq("3"), any())
        }

    @Test
    fun `a replace conflict recovered as done server-side ends submitted`() =
        runTest {
            seed(fixtureDraft(status = "created", serverCatchRecordId = "cr-1", serverVersion = 1))
            val conflict = CatchRecordHttpException("replace", 409, "VERSION_CONFLICT", null, retryable = false)
            whenever(remote.replace(any(), any(), any())).thenAnswer { throw conflict }
            whenever(remote.recover("cr-1"))
                .thenReturn(recoverResponse(status = "SUBMITTED", hasUnsubmittedChanges = false))

            val result = repository().submit(draftRepository.persistedDrafts.single())

            assertEquals("submitted", result.getOrThrow().submissionStep)
            verify(remote, never()).submit(any(), any(), any())
        }

    @Test
    fun `non-conflict replace and submit failures are rethrown without recovery`() =
        runTest {
            seed(fixtureDraft(status = "created", serverCatchRecordId = "cr-1", serverVersion = 1))
            val forbidden = CatchRecordHttpException("replace", 403, "FORBIDDEN", null, retryable = false)
            whenever(remote.replace(any(), any(), any())).thenAnswer { throw forbidden }

            val replaceResult = repository().submit(draftRepository.persistedDrafts.single())

            assertEquals(forbidden, replaceResult.exceptionOrNull())
            val tooLarge = CatchRecordHttpException("submit", 413, "TOO_LARGE", null, retryable = false)
            draftRepository.saveDraft(draftRepository.persistedDrafts.single().copy(submissionStep = "replaced"))
            whenever(remote.submit(any(), any(), any())).thenAnswer { throw tooLarge }

            val submitResult = repository().submit(draftRepository.persistedDrafts.single())

            assertEquals(tooLarge, submitResult.exceptionOrNull())
            verify(remote, never()).recover(any())
        }

    @Test
    fun `a submit conflict recovered as a non-draft record with unsubmitted changes fails terminally`() =
        runTest {
            seed(fixtureDraft(status = "replaced", serverCatchRecordId = "cr-1", serverVersion = 2))
            val conflict = CatchRecordHttpException("submit", 409, "VERSION_CONFLICT", null, retryable = false)
            whenever(remote.submit(any(), any(), any())).thenAnswer { throw conflict }
            whenever(remote.recover("cr-1")).thenReturn(recoverResponse(status = "COMPLETE"))

            val result = repository().submit(draftRepository.persistedDrafts.single())

            assertTrue(result.exceptionOrNull() is IllegalStateException)
            verify(remote, times(1)).submit(any(), any(), any())
        }

    private fun listingItem() =
        CatchRecordListingItemDto(
            id = "cr-1",
            catchRecordReference = REFERENCE,
            status = "SUBMITTED",
            displayStatus = "Submitted",
            version = 3,
            vessel = CatchRecordListingVesselDto(),
            trip = CatchRecordListingTripDto(),
            createdAt = "2026-07-27T15:00:00Z",
            updatedAt = "2026-07-27T15:00:00Z",
            submittedAt = null,
            completedAt = null,
            progress = CatchRecordListingProgressDto(),
        )
}
