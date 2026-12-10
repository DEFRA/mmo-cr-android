# 0029 - Catch record PDF download

## Status

Accepted (2026-12-02) for CRAR-441; route, identifier and filename handling aligned on 2026-12-03 with the
merged web implementation (DEFRA/mmo-cr-external-frontend PR #55, CRAR-439). The feature still ships off
behind the `ENABLE_RECORD_PDF` switch until the open items below are closed.

Amended (2026-12-10): the "Open PDF" (`ACTION_VIEW`) action was removed; the success screen offers Download only.

## Context

A signed-in user must be able to download a PDF of a submitted catch record, "the same as the web
service" (CRAR-441). The app has no on-device PDF renderer and the web service already owns the layout.

## Decision

1. **Server-generated PDF.** The app downloads the PDF the backend produces; it never renders one.
2. **Authenticated OkHttp stream.** A Retrofit `@Streaming @GET` call through the app's shared
   `OkHttpClient` (so `AuthInterceptor` and `AcceptLanguageInterceptor` apply). Android `DownloadManager`
   was rejected: it bypasses our interceptors and token handling. A per-call `readTimeout` of 60s; no
   body-level logging.
3. **App-private cache first.** The body is streamed with okio to `cacheDir/pdf/` as a `.part` file, checked
   (HTTP 200, `application/pdf`, `%PDF-` magic bytes, size cap), then atomically renamed to
   the allow-listed download file name (decision 9). Leftovers are removed before each download.
4. **User chooses where it goes.** The cached file is copied through the system Save-as picker
   (`ActivityResultContracts.CreateDocument("application/pdf")`):    no storage permission. The app does not
      open the saved file itself; the user opens it from the location they chose. No notification and no WorkManager; the
   download is a foreground, user-initiated action. The cache copy is deleted after saving or cancelling.
5. **Online only.** The use case checks connectivity before any request (offline means zero API calls).
   The button stays enabled offline so the user gets an explanation rather than a dead control.
6. **Roles are enforced by the server.** A `403` shows a non-retryable permission message; the app does
   not duplicate role logic.
7. **Identifier and submission number.** The request uses only the stored server record id
   (`draft.serverCatchRecordId`, ADR 0026); the catch record reference is never used. The id is validated
   (non-empty, at most 200 characters, `[A-Za-z0-9_-]+`) and the submission number as an integer 1..1000
   before any request. The number is the highest `submissionNumber` among `PDF_RECEIPT` entries in the
   `artifacts` of the submit response (or of the recovery GET when a conflict shows the record is already
   submitted), stored on the draft as `pdfSubmissionNumber` (Room v15). It is cleared when the draft is
   replaced again, as the web app clears it when a section is edited. With no number the button is hidden.
8. **Configuration and route.** The base URL is the shared catch-recording root
   (`requireCatchRecordingServiceRootUrl()`, `API_BASE_URL` + `catch-recording-service/`, ADR 0026), through
   the same authenticated Retrofit/`OkHttpClient` setup as submission. The call is
   `@Streaming @GET v1/catch-records/{id}/submissions/{submissionNumber}/pdf` with no query parameters and
   `Accept: application/pdf, application/json`, matching the web contract. The optional boolean `ENABLE_RECORD_PDF` (off when absent, like `ENABLE_RECORD_PULL`, ADR 0028)
   shows the button (together with a server id and a PDF submission number); when off the button is hidden and the repository is the `NotConfigured` stub.
   There is no separate PDF service URL.

9. **File name.** The `filename="..."` in `Content-Disposition` is used as the Save-as name only if it
   matches `^[A-Za-z0-9][A-Za-z0-9-]{0,150}\.pdf$` (rejects traversal, quotes, control characters and other
   extensions); otherwise the name is `catch-record-<submissionNumber>.pdf`.

## Scope

The button sits on the submission success screen only. A catch record details screen and Home row changes
are a follow-up ticket.

## Consequences

- A PDF containing personal data is exported to a location the user chooses. **Flag for DEFRA security
  review.** Cache copies are app-private and short-lived.
- A `401` cannot trigger a global sign-out: no session-expiry path exists yet, so the screen shows a
  "session expired" message.

## Open items

- Token audience/scope for the catch-record service, and the roles allowed to download
  (ADR 0019 Q3 / Q3b / Q6).
- Welsh copy review by the Welsh Language Unit (drafts in `values-cy`).
- Release gate: `ENABLE_RECORD_PDF` must not be set in any environment until the open items below are closed.
- Release gate: DEFRA security must sign off the token audience/host before `ENABLE_RECORD_PDF` is set in any environment.
- Release gate: Welsh copy review by the Welsh Language Unit is pending; the drafts must not ship unreviewed.
