package uk.gov.defra.mmocatchrecord.core.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class CatchRecordServiceConfigTests {
    @Test
    fun `accepts an https url and appends a trailing slash`() {
        assertEquals(
            "https://svc.example.test/",
            CatchRecordServiceConfig.requireServiceUrl(" https://svc.example.test "),
        )
        assertEquals(
            "https://svc.example.test/x/",
            CatchRecordServiceConfig.requireServiceUrl("https://svc.example.test/x/"),
        )
    }

    @Test
    fun `rejects blank cleartext malformed and decorated urls`() {
        listOf(
            "",
            "   ",
            "http://svc.example.test",
            "not a url",
            "https://user:pw@svc.example.test",
            "https://svc.example.test?x=1",
            "https://svc.example.test#frag",
        ).forEach { candidate ->
            assertThrows(candidate, MissingCatchRecordServiceUrlException::class.java) {
                CatchRecordServiceConfig.requireServiceUrl(candidate)
            }
        }
    }

    @Test
    fun `pdf api url is service url plus the placeholder path`() {
        assertEquals(
            "https://svc.example.test/" + CatchRecordServiceConfig.PDF_PATH_PLACEHOLDER,
            CatchRecordServiceConfig.pdfApiUrl("https://svc.example.test/"),
        )
    }
}
