# 0029 - Catch record PDF download

## Status

Accepted (2026-12-02) for CRAR-441. The backend endpoint contract is **not yet confirmed**; the feature
ships off behind the `ENABLE_RECORD_PDF` switch until it is.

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
   `RecordYourCatch_<sanitised reference>.pdf`. Leftovers are removed before each download.
4. **User chooses where it goes.** The cached file is copied through the system Save-as picker
   (`ActivityResultContracts.CreateDocument("application/pdf")`): no storage permission. "Open PDF" then
   uses `ACTION_VIEW` with `FLAG_GRANT_READ_URI_PERMISSION`. No notification and no WorkManager; the
   download is a foreground, user-initiated action. The cache copy is deleted after saving or cancelling.
5. **Online only.** The use case checks connectivity before any request (offline means zero API calls).
   The button stays enabled offline so the user gets an explanation rather than a dead control.
6. **Roles are enforced by the server.** A `403` shows a non-retryable permission message; the app does
   not duplicate role logic.
7. **Identifier.** The PDF request uses the stored server record id (`draft.serverCatchRecordId`, set by
   submission, ADR 0026) and falls back to the catch record reference only when no server id exists. Ids are
   validated as `[A-Za-z0-9_-]+` (UUIDs pass) before any request.
8. **Configuration and route.** The base URL is the shared catch-recording root
   (`requireCatchRecordingServiceRootUrl()`, `API_BASE_URL` + `catch-recording-service/`, ADR 0026), through
   the same authenticated Retrofit/`OkHttpClient` setup as submission. The call is
   `@Streaming @GET v1/catch-records/{id}/pdf`; this route is **unconfirmed** and mirrors the record
   endpoints. The optional boolean `ENABLE_RECORD_PDF` (off when absent, like `ENABLE_RECORD_PULL`, ADR 0028)
   shows the button; when off the button is hidden and the repository is the `NotConfigured` stub.
   There is no separate PDF service URL.

## Scope

The button sits on the submission success screen only. A catch record details screen and Home row changes
are a follow-up ticket.

## Consequences

- A PDF containing personal data is exported to a location the user chooses. **Flag for DEFRA security
  review.** Cache copies are app-private and short-lived.
- A `401` cannot trigger a global sign-out: no session-expiry path exists yet, so the screen shows a
  "session expired" message.

## Open items

- Confirm the endpoint path (`v1/catch-records/{id}/pdf`), identifier, query and `Accept` contract.
- Token audience/scope for the catch-record service, and the roles allowed to download
  (ADR 0019 Q3 / Q3b / Q6).
- Welsh copy review by the Welsh Language Unit (drafts in `values-cy`).
- Release gate: `ENABLE_RECORD_PDF` must not be set in any environment until the backend contract is confirmed.
- Release gate: DEFRA security must sign off the token audience/host before `ENABLE_RECORD_PDF` is set in any environment.
- Release gate: Welsh copy review by the Welsh Language Unit is pending; the drafts must not ship unreviewed.
