package uk.gov.defra.mmocatchrecord.feature.catchrecord.data.pull

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RemoteCatchRecordMapperTests {
    @Test
    fun `parseDate accepts an ISO date and ignores a trailing time part`() {
        assertEquals("2026-07-27", RemoteCatchRecordMapper.parseDate("2026-07-27"))
        assertEquals("2026-07-27", RemoteCatchRecordMapper.parseDate("2026-07-27T10:00:00Z"))
    }

    @Test
    fun `parseDate returns null for null, short or invalid input`() {
        assertNull(RemoteCatchRecordMapper.parseDate(null))
        assertNull(RemoteCatchRecordMapper.parseDate("2026-07"))
        assertNull(RemoteCatchRecordMapper.parseDate("2026-13-45"))
        assertNull(RemoteCatchRecordMapper.parseDate("not-a-date!"))
    }

    @Test
    fun `parseInstantMillis parses offset timestamps and rejects bad ones`() {
        assertEquals(1_000L, RemoteCatchRecordMapper.parseInstantMillis("1970-01-01T00:00:01Z"))
        assertEquals(0L, RemoteCatchRecordMapper.parseInstantMillis("1970-01-01T01:00:00+01:00"))
        assertNull(RemoteCatchRecordMapper.parseInstantMillis("yesterday"))
        assertNull(RemoteCatchRecordMapper.parseInstantMillis(null))
    }
}
