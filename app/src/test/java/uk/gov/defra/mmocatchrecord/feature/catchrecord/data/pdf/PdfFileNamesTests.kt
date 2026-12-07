package uk.gov.defra.mmocatchrecord.feature.catchrecord.data.pdf

import org.junit.Assert.assertEquals
import org.junit.Test

class PdfFileNamesTests {
    private fun name(header: String?) = suggestedFileName(header, 7)

    @Test
    fun `a valid quoted filename is kept`() {
        assertEquals("GBR-B1-270726-150815.pdf", name("attachment; filename=\"GBR-B1-270726-150815.pdf\""))
        assertEquals("a.pdf", name("inline;filename=\"a.pdf\""))
        assertEquals("a.pdf", name("attachment; FILENAME=\"a.pdf\""))
        assertEquals("a.pdf", name("filename=\"a.pdf\""))
    }

    @Test
    fun `the longest allowed name is kept and one more character falls back`() {
        val longest = "a".repeat(151) + ".pdf"

        assertEquals(longest, name("attachment; filename=\"$longest\""))
        assertEquals("catch-record-7.pdf", name("attachment; filename=\"a$longest\""))
    }

    @Test
    fun `unsafe or unexpected filenames fall back to the numbered name`() {
        listOf(
            "attachment; filename=\"../etc/passwd.pdf\"",
            "attachment; filename=\"..\\evil.pdf\"",
            "attachment; filename=\"a\"b.pdf\"",
            "attachment; filename=report.pdf",
            "attachment; filename=\"report.exe\"",
            "attachment; filename=\"report.json\"",
            "attachment; filename=\"report.pdf\r\nX: y\"",
            "attachment; filename=\"report.pdf\n\"",
            "attachment; filename=\"-report.pdf\"",
            "attachment; filename=\"re port.pdf\"",
            "attachment; filename=\"\"",
            "attachment; filename*=UTF-8''report.pdf",
            "attachment; xfilename=\"report.pdf\"",
            "attachment",
            "",
            null,
        ).forEach { assertEquals(it, "catch-record-7.pdf", name(it)) }
    }
}
