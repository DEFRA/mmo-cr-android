# 0028 - Server-to-device catch record pull and per-user local scoping

## Status

Accepted (2026-12-01)

## Context

Submission is upload-only (ADR 0009, 0026): a record submitted on one device never appeared on another device
signed in as the same user, because Home read only the local Room tables (ADR 0014). Sign-out also left every
local draft in place, with `RoomHomeRepository` stamping a hard-coded `"stub-user"` as the owner, so a second
user on a shared device could see the first user's drafts.

The backend already exposes `GET /v1/catch-records?status=&limit=` and `GET /v1/catch-records/{id}`
(ADR 0026) but no cursor or total count.

## Decision

- **Identity.** `CurrentUserProvider` returns an owner key: the SHA-256 hex of the MSAL account id. The raw id and
  the hash are never logged. Stub and fake sign-in use a fixed hashed stub user.
- **Schema v14 (additive only).** `catch_record_draft.ownerKey` (nullable, indexed with `status`) and a new
  `catch_record_remote_summary` table for downloaded read-only rows. `MIGRATION_13_14` changes nothing else.
- **Pull.** `RemoteCatchRecordRefresher` lists `SUBMITTED` and `COMPLETE` records, fetches detail only for new or
  changed `(id, version)` pairs (max 4 concurrent), and keeps a record only if the detail's `ownerUserId` hashes to
  the signed-in owner key. A `Mutex` makes concurrent refreshes share one run, and
  sign-out wipes the rows through the same `Mutex`, so an in-flight pull cannot re-add them. Stale rows are removed only when
  the listing was complete (not possibly truncated) and no detail call failed. Results never carry PII.
- **Merge.** `HomeRecordMerger` combines local drafts and remote rows. A local row wins unless it is Submitted, in
  which case the server status and time are used. Unmatched remote rows are server-only rows: shown, never
  tappable (U1).
- **Scoping.** Draft reads, `CatchRecordSyncWorker` and `CatchRecordSyncSweep` are owner-scoped, so one user's
  `PendingSync` draft is never submitted under another user's token. Legacy ownerless drafts are claimed by the
  first signed-in user (U4) exactly once per install, tracked by a non-identifier flag in app-private
  preferences that sign-out does not reset. A new draft cannot be created without a signed-in owner, and the sync
  worker retries (never submits) an ownerless draft until it is claimed. Home shows its error state when no owner
  can be resolved, instead of an empty list.
- **Sign-in reconcile.** A worker that skips another user's draft leaves it `PendingSync`. On every sign-in
  `SessionCoordinator` re-runs the pending-sync sweep, so the owner's drafts are queued again without a restart.
- **Scheduling.** `WorkManagerCatchRecordPullScheduler`: unique one-time work (`KEEP`, `CONNECTED`, not expedited)
  and a 12-hour periodic work. `SessionCoordinator` schedules on sign-in and, throttled to 15 minutes, when Home
  is reached or resumed. Home also has pull-to-refresh and a visible "Refresh records" button,
  both hidden when the flag is off. An expired session shows "Sign in again to refresh records" in a polite
  live region.
- **Sign-out (U2).** Cancels the pull work and deletes all downloaded remote rows before clearing the session.
  Owner-scoped drafts stay on the device for their owner.
- **Switch (U3).** Optional `ENABLE_RECORD_PULL` packaged-config flag, `false` when absent. The real refresher
  runs only when it is `true` and a real identity is in use; otherwise `StubRemoteCatchRecordRefresher` returns
  `Skipped` and no pull work is scheduled. Enable it in dev and test configs only, off in production until the backend questions are closed.

## Rejected options

- Writing server rows into the draft tables: a pull could overwrite an unsent local edit.
- Raw account id as the owner key: stores an identifier the app does not otherwise need.
- Wiping all local data on sign-out: loses unsent work, which breaks the offline-first rule.
- Expedited work: before API 31 it runs as a foreground service that needs a notification.

- **Other users' records.** Ids whose detail shows another owner are skipped for the rest of the process, held in
  memory only. Persisting them would amend the v14 schema, which dev devices may already have. The backend must
  reject `GET /{id}` for non-owners; the owner check is a second line of defence.

## Backend questions still open

- BQ1: is the detail `ownerUserId` the same token claim as the MSAL account id? If not, the owner check drops
  every record, so this must be verified before enabling the flag.
- BQ2: the list has no cursor or total count, so truncation is inferred from the page size.
- BQ3: list items carry no vessel id, so the detail call is needed for the vessel.
- BQ4: no "updated since" filter, so each pull lists everything.
- BQ5: soft-deleted or withdrawn records are only detected by absence from a complete listing.

## Consequences

Records submitted on another device appear after the next pull, and sign-out no longer exposes data across
users. Welsh strings for the refresh control need translator review. A draft whose owner does not sign in again
stays `PendingSync` until they do. ADR 0014, 0021 and 0026 carry short amendment notes.