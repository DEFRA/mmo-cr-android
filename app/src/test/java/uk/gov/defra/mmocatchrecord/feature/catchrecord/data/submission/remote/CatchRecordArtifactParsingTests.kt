package uk.gov.defra.mmocatchrecord.feature.catchrecord.data.submission.remote

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

private val artifactJson = Json { ignoreUnknownKeys = true }

private const val SUBMISSION_PREFIX =
    """{"id":"cr-1","catchRecordReference":"GBR-B1-270726-150815","status":"SUBMITTED","displayStatus":"Submitted",""" +
        """"version":2,"savedSection":null,"sectionCompletion":{"trip":true,"pairFishing":true,"gears":true},""" +
        """"progress":{"hasUnsubmittedChanges":false,"numberOfSubmissions":1,"incompleteGearAssociationIds":[],""" +
        """"currentIncompleteGearAssociationId":null,"allGearsComplete":true},""" +
        """"submittedAt":"2026-07-27T15:08:15Z","submittedBy":"user-1","unknownField":true"""

/** The submit response's `artifacts` and the latest-PDF selection mirrored from the web app (ADR 0029). */
class CatchRecordArtifactParsingTests {
    private fun parse(artifacts: String?): SubmissionResponseDto {
        val tail = artifacts?.let { ""","artifacts":$it}""" } ?: "}"
        return artifactJson.decodeFromString(SubmissionResponseDto.serializer(), SUBMISSION_PREFIX + tail)
    }

    private fun latest(artifacts: String?) = latestPdfSubmissionNumber(parse(artifacts).artifacts)

    @Test
    fun `a response without artifacts still decodes and has no PDF number`() {
        assertEquals(emptyList<ArtifactMetadataDto>(), parse(null).artifacts)
        assertNull(latest(null))
        assertNull(latest("[]"))
    }

    @Test
    fun `the highest PDF_RECEIPT submission number is chosen`() {
        val artifacts =
            """[{"submissionNumber":1,"type":"PDF_RECEIPT"},{"submissionNumber":3,"type":"PDF_RECEIPT"},""" +
                """{"submissionNumber":2,"type":"PDF_RECEIPT","extra":"x"}]"""

        assertEquals(3, latest(artifacts))
    }

    @Test
    fun `other artifact types are ignored`() {
        val artifacts =
            """[{"submissionNumber":9,"type":"JSON_SNAPSHOT"},{"submissionNumber":2,"type":"PDF_RECEIPT"}]"""

        assertEquals(2, latest(artifacts))
        assertNull(latest("""[{"submissionNumber":9,"type":"JSON_SNAPSHOT"}]"""))
    }

    @Test
    fun `missing zero and negative numbers are ignored`() {
        val artifacts =
            """[{"type":"PDF_RECEIPT"},{"submissionNumber":0,"type":"PDF_RECEIPT"},""" +
                """{"submissionNumber":-4,"type":"PDF_RECEIPT"},{"submissionNumber":null,"type":"PDF_RECEIPT"},""" +
                """{"submissionNumber":2}]"""

        assertNull(latest(artifacts))
        assertEquals(6, latest(artifacts.dropLast(1) + "," + """{"submissionNumber":6,"type":"PDF_RECEIPT"}]"""))
    }
}
