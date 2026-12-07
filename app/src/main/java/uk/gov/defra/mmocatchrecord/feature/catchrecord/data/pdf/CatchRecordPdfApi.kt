package uk.gov.defra.mmocatchrecord.feature.catchrecord.data.pdf

import okhttp3.ResponseBody
import retrofit2.Response
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.Path
import retrofit2.http.Streaming

/** Streams one submission's PDF from the Catch Recording Service, as the web app does (ADR 0029). */
internal interface CatchRecordPdfApi {
    @Streaming
    @GET("v1/catch-records/{id}/submissions/{submissionNumber}/pdf")
    suspend fun download(
        @Path("id") id: String,
        @Path("submissionNumber") submissionNumber: Int,
        @Header("Accept") accept: String = "application/pdf, application/json",
    ): Response<ResponseBody>
}
