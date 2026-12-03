package uk.gov.defra.mmocatchrecord.feature.catchrecord.data.pdf

import okhttp3.ResponseBody
import retrofit2.Response
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.Path
import retrofit2.http.Streaming

/** Streams the PDF for one catch record. The route is unconfirmed pending the backend contract (ADR 0029). */
internal interface CatchRecordPdfApi {
    @Streaming
    @GET("v1/catch-records/{id}/pdf")
    suspend fun download(
        @Path("id") id: String,
        @Header("Accept") accept: String = "application/pdf",
    ): Response<ResponseBody>
}
