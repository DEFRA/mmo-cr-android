package uk.gov.defra.mmocatchrecord.feature.home.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import uk.gov.defra.mmocatchrecord.common.design.RecordStatusTag

class HomeRecordMergerTests {
    private fun local(
        id: String,
        status: RecordStatusTag,
        reference: String? = "ref-$id",
        serverId: String? = null,
        time: Long = 100L,
    ) = CatchRecordSummary(id, reference, "v", null, status, "V", serverId, false, time)

    private fun remote(
        serverId: String,
        reference: String = "ref-$serverId",
        time: Long = 500L,
    ) = RemoteRecordSummary(serverId, reference, RecordStatusTag.Submitted, "v", "V", null, time)

    @Test
    fun `an empty remote list returns the local rows sorted newest first`() {
        val older = local("a", RecordStatusTag.Draft, time = 1)
        val newer = local("b", RecordStatusTag.Draft, time = 2)

        val rows = HomeRecordMerger.merge(listOf(older, newer), emptyList())

        assertEquals(listOf("b", "a"), rows.map { it.id })
    }

    @Test
    fun `an unmatched remote row becomes a remote-only row`() {
        val row = HomeRecordMerger.merge(emptyList(), listOf(remote("s1"))).single()

        assertEquals("remote_s1", row.id)
        assertTrue(row.isRemoteOnly)
    }

    @Test
    fun `an unsent local draft wins over its server copy matched by reference`() {
        val draft = local("a", RecordStatusTag.Draft, reference = "R1")

        val rows = HomeRecordMerger.merge(listOf(draft), listOf(remote("s1", reference = "R1")))

        assertEquals(1, rows.size)
        assertEquals(RecordStatusTag.Draft, rows.single().status)
        assertFalse(rows.single().isRemoteOnly)
    }

    @Test
    fun `a submitted local row takes the server time and is matched by server id`() {
        val submitted = local("a", RecordStatusTag.Submitted, reference = null, serverId = "s1")

        val rows = HomeRecordMerger.merge(listOf(submitted), listOf(remote("s1")))

        assertEquals(1, rows.size)
        assertEquals(500L, rows.single().sortTimeEpochMillis)
        assertEquals("s1", rows.single().serverCatchRecordId)
    }

    @Test
    fun `ties sort by id descending`() {
        val rows =
            HomeRecordMerger.merge(
                listOf(local("a", RecordStatusTag.Draft), local("b", RecordStatusTag.Draft)),
                emptyList(),
            )

        assertEquals(listOf("b", "a"), rows.map { it.id })
    }

    @Test
    fun `a remote row without a vessel falls back to an empty id and name`() {
        val noVessel = remote("s1").copy(vesselId = null, vesselName = null)

        val row = HomeRecordMerger.merge(emptyList(), listOf(noVessel)).single()

        assertEquals("", row.vesselName)
    }
}
