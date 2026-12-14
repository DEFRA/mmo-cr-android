package uk.gov.defra.mmocatchrecord.feature.catchrecord.domain.draft

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests for the FR10 "dependent-data invalidation" reducer helper — see [DraftInvalidation]'s doc
 * comment for the rules under test.
 */
class DraftInvalidationTests {
    private fun draft(
        gearUses: List<GearUse> = emptyList(),
        notLandedStraightAway: Boolean? = null,
        notLandedSpeciesEntries: List<NotLandedSpeciesEntry> = emptyList(),
    ) = CatchRecordDraft(
        id = "draft-1",
        vesselId = "vessel-1",
        gearUses = gearUses,
        notLandedStraightAway = notLandedStraightAway,
        notLandedSpeciesEntries = notLandedSpeciesEntries,
        modifiedAtEpochMillis = 0L,
    )

    @Test
    fun `reconcile with no previous draft returns next gear uses unchanged`() {
        val gearUse =
            GearUse(
                id = "gear-use-1",
                gearTypeId = "gear-seine-nets",
                statisticalSubRectangleCode = "38E95",
                confirmedUsedOnTrip = true,
            )
        val next = draft(gearUses = listOf(gearUse))

        val result = DraftInvalidation.reconcile(previous = null, next = next)

        assertEquals(gearUse, result.gearUses.single())
    }

    @Test
    fun `reconcile ignores a gear use absent from the previous draft`() {
        val gearUse =
            GearUse(
                id = "gear-use-new",
                gearTypeId = "gear-seine-nets",
                statisticalSubRectangleCode = "38E95",
                confirmedUsedOnTrip = false,
            )
        val previous = draft(gearUses = emptyList())
        val next = draft(gearUses = listOf(gearUse))

        val result = DraftInvalidation.reconcile(previous, next)

        assertEquals(gearUse, result.gearUses.single())
    }

    @Test
    fun `unconfirming a gear use clears its stat rectangle, coordinates and species weights`() {
        val previousGearUse =
            GearUse(
                id = "gear-use-1",
                gearTypeId = "gear-seine-nets",
                statisticalSubRectangleCode = "38E95",
                statisticalSubRectangleLatitude = 50.9,
                statisticalSubRectangleLongitude = 0.6,
                confirmedUsedOnTrip = true,
                speciesWeights = listOf(SpeciesWeightEntry(id = "sw-1", speciesId = "species-cod")),
            )
        val nextGearUse = previousGearUse.copy(confirmedUsedOnTrip = false)
        val previous = draft(gearUses = listOf(previousGearUse))
        val next = draft(gearUses = listOf(nextGearUse))

        val result = DraftInvalidation.reconcile(previous, next)

        val reconciled = result.gearUses.single()
        assertNull(reconciled.statisticalSubRectangleCode)
        assertNull(reconciled.statisticalSubRectangleLatitude)
        assertNull(reconciled.statisticalSubRectangleLongitude)
        assertTrue(reconciled.speciesWeights.isEmpty())
    }

    private fun gearWithSpecies(
        id: String = "gear-use-1",
        code: String? = "38E95",
        entries: List<SpeciesWeightEntry> =
            listOf(
                SpeciesWeightEntry(
                    id = "sw-1",
                    speciesId = "species-cod",
                    weightAboveMinimumSizeKg = 5.0,
                    confirmedCaught = true,
                ),
                SpeciesWeightEntry(id = "sw-2", speciesId = "species-ple"),
            ),
    ) = GearUse(
        id = id,
        gearTypeId = "gear-seine-nets",
        statisticalSubRectangleCode = code,
        confirmedUsedOnTrip = true,
        speciesWeights = entries,
    )

    @Test
    fun `changing the statistical sub rectangle keeps species weights and flags them for review`() {
        val previousGearUse = gearWithSpecies()
        val nextGearUse = previousGearUse.copy(statisticalSubRectangleCode = "30F10")

        val result = DraftInvalidation.reconcile(draft(listOf(previousGearUse)), draft(listOf(nextGearUse)))

        val reconciled = result.gearUses.single()
        assertEquals("30F10", reconciled.statisticalSubRectangleCode)
        assertEquals(
            previousGearUse.speciesWeights.map { it.copy(needsReview = true) },
            reconciled.speciesWeights,
        )
        assertTrue(reconciled.speciesWeights.all { it.needsReview })
        assertEquals(5.0, reconciled.speciesWeights.first().weightAboveMinimumSizeKg)
        assertTrue(reconciled.speciesWeights.first().confirmedCaught)
    }

    @Test
    fun `flagging is idempotent and an A to B to A change keeps the flag`() {
        val a = gearWithSpecies()
        val b =
            DraftInvalidation.reconcile(
                draft(listOf(a)),
                draft(listOf(a.copy(statisticalSubRectangleCode = "30F10"))),
            )
        val backToA =
            DraftInvalidation.reconcile(
                b,
                draft(listOf(b.gearUses.single().copy(statisticalSubRectangleCode = "38E95"))),
            )
        val again = DraftInvalidation.reconcile(backToA, backToA)

        assertTrue(
            backToA.gearUses
                .single()
                .speciesWeights
                .all { it.needsReview },
        )
        assertEquals(backToA, again)
    }

    @Test
    fun `a first-time rectangle set or the same rectangle does not flag species`() {
        val unset = gearWithSpecies(code = null)
        val firstTime =
            DraftInvalidation.reconcile(
                draft(listOf(unset)),
                draft(listOf(unset.copy(statisticalSubRectangleCode = "38E95"))),
            )
        val set = gearWithSpecies()
        val same = DraftInvalidation.reconcile(draft(listOf(set)), draft(listOf(set.copy(numberOfShots = 2))))

        assertTrue(
            firstTime.gearUses
                .single()
                .speciesWeights
                .none { it.needsReview },
        )
        assertTrue(
            same.gearUses
                .single()
                .speciesWeights
                .none { it.needsReview },
        )
    }

    @Test
    fun `unconfirming a flagged gear use and live gear reconciliation still clear species weights`() {
        val flagged =
            gearWithSpecies(entries = listOf(SpeciesWeightEntry(id = "sw-1", speciesId = "s", needsReview = true)))
        val unconfirmed =
            DraftInvalidation.reconcile(
                draft(listOf(flagged)),
                draft(listOf(flagged.copy(confirmedUsedOnTrip = false))),
            )
        val notLive =
            DraftInvalidation.reconcileAgainstLiveGearTypes(
                draft(listOf(flagged)),
                liveGearTypeIds = emptySet(),
            )

        assertTrue(
            unconfirmed.gearUses
                .single()
                .speciesWeights
                .isEmpty(),
        )
        assertTrue(
            notLive.gearUses
                .single()
                .speciesWeights
                .isEmpty(),
        )
    }

    @Test
    fun `changing one gear use rectangle leaves other gear uses and not landed entries untouched`() {
        val changed = gearWithSpecies(id = "gear-use-1")
        val other = gearWithSpecies(id = "gear-use-2")
        val notLanded =
            listOf(NotLandedSpeciesEntry(speciesId = "species-cod", weightAboveMinimumSizeKeptOnboardKg = 1.0))
        val previous = draft(listOf(changed, other), notLandedStraightAway = true, notLandedSpeciesEntries = notLanded)
        val next = previous.copy(gearUses = listOf(changed.copy(statisticalSubRectangleCode = "30F10"), other))

        val result = DraftInvalidation.reconcile(previous, next)

        assertEquals(other, result.gearUses[1])
        assertTrue(result.gearUses[0].speciesWeights.all { it.needsReview })
        assertEquals(notLanded, result.notLandedSpeciesEntries)
    }

    @Test
    fun `setting the statistical sub rectangle for the first time keeps species weights`() {
        val previousGearUse =
            GearUse(
                id = "gear-use-1",
                gearTypeId = "gear-seine-nets",
                statisticalSubRectangleCode = null,
                confirmedUsedOnTrip = true,
            )
        val speciesWeights = listOf(SpeciesWeightEntry(id = "sw-1", speciesId = "species-cod"))
        val nextGearUse = previousGearUse.copy(statisticalSubRectangleCode = "38E95", speciesWeights = speciesWeights)
        val previous = draft(gearUses = listOf(previousGearUse))
        val next = draft(gearUses = listOf(nextGearUse))

        val result = DraftInvalidation.reconcile(previous, next)

        assertEquals(speciesWeights, result.gearUses.single().speciesWeights)
    }

    @Test
    fun `an unrelated gear use change is left untouched`() {
        val previousGearUse =
            GearUse(
                id = "gear-use-1",
                gearTypeId = "gear-seine-nets",
                statisticalSubRectangleCode = "38E95",
                confirmedUsedOnTrip = true,
                numberOfShots = 1,
            )
        val nextGearUse = previousGearUse.copy(numberOfShots = 4)
        val previous = draft(gearUses = listOf(previousGearUse))
        val next = draft(gearUses = listOf(nextGearUse))

        val result = DraftInvalidation.reconcile(previous, next)

        assertEquals(nextGearUse, result.gearUses.single())
    }

    @Test
    fun `not landed species entries are cleared outright when not landing straight away is not true`() {
        val entries =
            listOf(NotLandedSpeciesEntry(speciesId = "species-cod", weightAboveMinimumSizeKeptOnboardKg = 1.0))
        val next = draft(notLandedStraightAway = false, notLandedSpeciesEntries = entries)

        val result = DraftInvalidation.reconcile(previous = null, next = next)

        assertTrue(result.notLandedSpeciesEntries.isEmpty())
    }

    @Test
    fun `an already-empty not landed species list is returned as the same instance when not landing straight away`() {
        val next = draft(notLandedStraightAway = false, notLandedSpeciesEntries = emptyList())

        val result = DraftInvalidation.reconcile(previous = null, next = next)

        assertEquals(next, result)
    }

    @Test
    fun `orphaned not landed species entries are pruned when their species is no longer confirmed caught`() {
        val confirmedGearUse =
            GearUse(
                id = "gear-use-1",
                gearTypeId = "gear-seine-nets",
                statisticalSubRectangleCode = "38E95",
                confirmedUsedOnTrip = true,
                speciesWeights =
                    listOf(SpeciesWeightEntry(id = "sw-1", speciesId = "species-cod", confirmedCaught = true)),
            )
        val entries =
            listOf(
                NotLandedSpeciesEntry(speciesId = "species-cod", weightAboveMinimumSizeKeptOnboardKg = 1.0),
                NotLandedSpeciesEntry(speciesId = "species-haddock", weightAboveMinimumSizeKeptOnboardKg = 2.0),
            )
        val next =
            draft(
                gearUses = listOf(confirmedGearUse),
                notLandedStraightAway = true,
                notLandedSpeciesEntries = entries,
            )

        val result = DraftInvalidation.reconcile(previous = null, next = next)

        assertEquals(listOf("species-cod"), result.notLandedSpeciesEntries.map { it.speciesId })
    }

    @Test
    fun `not landed species entries are unchanged when every entry is still confirmed caught`() {
        val confirmedGearUse =
            GearUse(
                id = "gear-use-1",
                gearTypeId = "gear-seine-nets",
                statisticalSubRectangleCode = "38E95",
                confirmedUsedOnTrip = true,
                speciesWeights =
                    listOf(SpeciesWeightEntry(id = "sw-1", speciesId = "species-cod", confirmedCaught = true)),
            )
        val entries =
            listOf(NotLandedSpeciesEntry(speciesId = "species-cod", weightAboveMinimumSizeKeptOnboardKg = 1.0))
        val next =
            draft(
                gearUses = listOf(confirmedGearUse),
                notLandedStraightAway = true,
                notLandedSpeciesEntries = entries,
            )

        val result = DraftInvalidation.reconcile(previous = null, next = next)

        assertEquals(next, result)
    }

    @Test
    fun `a stub-era gear type id absent from live gear types has its dependent data cleared`() {
        val stubEraGearUse =
            GearUse(
                id = "gear-use-1",
                gearTypeId = "gear-pots",
                statisticalSubRectangleCode = "38E95",
                statisticalSubRectangleLatitude = 50.9,
                statisticalSubRectangleLongitude = 0.6,
                confirmedUsedOnTrip = true,
                speciesWeights = listOf(SpeciesWeightEntry(id = "sw-1", speciesId = "species-cod")),
            )
        val next = draft(gearUses = listOf(stubEraGearUse))

        val result = DraftInvalidation.reconcileAgainstLiveGearTypes(next, liveGearTypeIds = setOf("live-gear-1"))

        val reconciled = result.gearUses.single()
        assertNull(reconciled.statisticalSubRectangleCode)
        assertNull(reconciled.statisticalSubRectangleLatitude)
        assertNull(reconciled.statisticalSubRectangleLongitude)
        assertTrue(reconciled.speciesWeights.isEmpty())
        assertEquals(false, reconciled.confirmedUsedOnTrip)
    }

    @Test
    fun `a gear use whose gear type id is still live is left untouched`() {
        val liveGearUse =
            GearUse(
                id = "gear-use-1",
                gearTypeId = "live-gear-1",
                statisticalSubRectangleCode = "38E95",
                confirmedUsedOnTrip = true,
                speciesWeights = listOf(SpeciesWeightEntry(id = "sw-1", speciesId = "species-cod")),
            )
        val next = draft(gearUses = listOf(liveGearUse))

        val result = DraftInvalidation.reconcileAgainstLiveGearTypes(next, liveGearTypeIds = setOf("live-gear-1"))

        assertEquals(liveGearUse, result.gearUses.single())
    }
}
