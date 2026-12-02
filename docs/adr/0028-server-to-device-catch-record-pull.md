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
- **Pull.** `RemoteCatchRecordRefresher` lists `SUBMITTED` and `COMPLETE`
  records (the list `status` filter accepts one of `DRAFT`, `SUBMITTED`, `COMPLETE`; default limit 20, max 100). List items carry the full record, so new or changed `(id, version)` pairs are stored straight from
  the list; a detail GET (max 4 concurrent) is a fallback only for items missing `ownerUserId`. A record is kept
  only if its `ownerUserId` hashes to the signed-in owner key. A `Mutex` makes concurrent refreshes share one run, and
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
  is reached or resumed. Home has no manual refresh control, since the design has none and a drag-only
  pull-to-refresh would fail WCAG 2.2 SC 2.5.7, so refreshing is automatic only.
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

- **Other users' records.** Ids whose server record shows another owner are skipped for the rest of the process, held in
  memory only. Persisting them would amend the v14 schema, which dev devices may already have. The backend must
  reject `GET /{id}` for non-owners; the owner check is a second line of defence.

## Backend answers (December 2026)

- `ownerUserId` is the Entra `oid` claim, which is what MSAL's account id returns, so owner keys match.
  This still needs confirming end to end once a submission succeeds.
- The list returns only the caller's records, and `GET /{id}` rejects non-owners. The app's owner check stays as
  a second line of defence.
- The list has no pagination or "updated since" filter: one bounded page, with `limit` and `status` query
  params. Truncation is still inferred from the page size, so a full page never deletes rows, and each pull
  lists everything.
- There is no deleted or voided marker, so withdrawn records are only detected by absence from a complete listing.

## Consequences

Records submitted on another device appear after the next pull, and sign-out no longer exposes data across
users. A draft whose owner does not sign in again
stays `PendingSync` until they do. ADR 0014, 0021 and 0026 carry short amendment notes.