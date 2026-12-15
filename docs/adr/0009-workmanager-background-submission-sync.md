# 0009 - WorkManager for background catch-record submission sync

## Status

Accepted

## Context

Phase 8 (check-your-answers + submission) must support the offline-first requirement that a catch record
can be submitted even with no connectivity at the moment the user taps "Accept and submit trip details".
Per GDS/DEFRA offline-first conventions, a transient/no-connectivity condition is never terminal — the
record is saved locally and sent automatically once connectivity returns, without the user having to
remember to retry manually.

This introduces a genuinely new architectural surface not present anywhere else in the app yet: a
**background job that must survive process death and app restarts, wait for a connectivity constraint, and
retry with backoff** until it succeeds. No prior background-scheduling mechanism (`WorkManager`,
`AlarmManager`, a foreground service, etc.) exists in the codebase — this is the first. Given its scope
(new dependency, new Hilt integration point, new manifest configuration, a new failure/retry contract that
other developers will need to understand and extend for future sync needs, e.g. Phase 6/7 landing-storage
data), this warrants its own ADR rather than being treated as an incidental implementation detail of Phase 8.

## Decision

Use **`androidx.work` (WorkManager) with Hilt-Work (`androidx.hilt:hilt-work` + `HiltWorkerFactory`)** to
schedule and execute the background submission retry:

- `CatchRecordSubmissionRepository.submit(draft)` is the single submission entry point, called identically
  by both the online path (`CatchRecordFlowViewModel.acceptDeclarationAndSubmit`, invoked directly) and the
  offline/retry path (`CatchRecordSyncWorker`, invoked by WorkManager) — there is exactly one submission
  code path, never two divergent implementations.
- `CatchRecordSyncScheduler` (domain interface) / `WorkManagerCatchRecordSyncScheduler` (impl) enqueues a
  single `OneTimeWorkRequest` for `CatchRecordSyncWorker`, constrained to `NetworkType.CONNECTED`, whenever
  a draft is left in `DraftStatus.PendingSync` — either because the device was offline at submit time, or
  because an online submission attempt failed transiently.
- The work request is enqueued with `enqueueUniqueWork(..., ExistingWorkPolicy.KEEP, ...)` keyed by
  `draftId` — **amended from `REPLACE`, see Phase C below** — so re-entering the flow for the same
  still-pending draft never piles up duplicate queued work.
- `CatchRecordSyncWorker` is a `@HiltWorker` `CoroutineWorker`: it re-fetches the draft, no-ops
  (`Result.success()`) if it's no longer `PendingSync` (already handled by an earlier run of the same work,
  e.g. after process death), otherwise calls `submit(draft)` and marks the draft `Submitted` on success.
- **No custom retry/backoff logic is written.** Any `Result.retry()` relies entirely on WorkManager's own
  built-in exponential backoff policy — this keeps the worker itself simple and avoids re-implementing a
  retry policy WorkManager already provides and tests.
- `MmoApplication` implements `Configuration.Provider`, supplying a `Configuration` built from the injected
  `HiltWorkerFactory`, so `CatchRecordSyncWorker`'s constructor-injected dependencies
  (`CatchRecordDraftRepository`, `CatchRecordSubmissionRepository`) are resolved the same way as any other
  Hilt-injected class. This requires removing the default `androidx.startup.InitializationProvider`'s
  `WorkManagerInitializer` from the manifest (`tools:node="remove"`) so WorkManager is initialized
  on-demand from the custom `Configuration` instead of eagerly via the default initializer — this is
  mandatory for the custom `Configuration` to take effect and is enforced by Android Lint's
  `RemoveWorkManagerInitializer` check.

Alternatives considered:

- **A custom `AlarmManager` + `BroadcastReceiver` poll loop** — rejected: reinvents constraint-awareness
  (network state), backoff, and doze-mode/battery-optimisation compliance that WorkManager already handles;
  significantly more code and more edge cases to get right and test.
- **A foreground service that stays alive until connectivity returns** — rejected: unnecessary persistent
  notification/battery cost for what is fundamentally a "run once when a condition becomes true" job; not
  the right tool for a single deferred one-shot action.
- **Retrying only in-memory/in-process (e.g. on next app foreground)** — rejected: does not satisfy
  "sent automatically... when you next have a mobile signal or Wi-Fi connection" without the user having to
  reopen the app; also does not survive process death, which WorkManager does.

## Consequences

- `androidx.work` and `androidx.hilt:hilt-work` are new dependencies, and `CatchRecordSyncWorker` is the
  first `CoroutineWorker` in the codebase — any future background-sync need (in particular, Phase 6/7
  landing-storage/dependent-data invalidation sync, if it needs one) should reuse this same
  scheduler/worker/manifest pattern rather than introducing a second background-scheduling mechanism.
- The manifest's `WorkManagerInitializer` removal + custom `Configuration.Provider` wiring is a one-time,
  easy-to-forget step; any future worker added to this app does **not** need to repeat it (one
  `Configuration.Provider` covers the whole app), but removing/breaking that wiring will silently disable
  Hilt injection into every worker, not just this one.
- `CatchRecordSyncWorker`'s "re-fetch the draft and no-op if it's no longer `PendingSync`" guard is the only
  safeguard against a duplicate/non-idempotent submission on retry (e.g. after process death immediately
  following a successful submit but before the status update landed) — this relies on
  `CatchRecordSubmissionRepository.submit` itself being safe to call at most meaningfully once per draft in
  practice; if a real backend submission endpoint is added later, it should be verified as idempotent (e.g.
  keyed by `catchRecordReference`) or this guard strengthened.
- This is a stub submission repository today (per ADR-0008's precedent of stub-first reference data) — when
  a real submission API is introduced, this ADR's WorkManager scheduling/retry design should still hold;
  only `CatchRecordSubmissionRepository`'s implementation changes.

## Amendment — CRAR-152 Phase C (2026-10-06): `REPLACE` → `KEEP`

`REPLACE` was found to be a **correctness bug, not a preference**, once FR8 (manual retry) and FR7 (an
app-start reconciliation sweep) were added: WorkManager cancellation is cooperative, so `REPLACE` enqueued
while a request is **RUNNING** cannot retract an HTTP call the server already accepted — against a
non-idempotent backend that is a **duplicate submission of a regulatory catch record**. `KEEP` makes
re-enqueuing an `ENQUEUED`/`RUNNING` unique name a no-op (correct — never disturb an in-flight submission)
while still enqueuing after a terminal state (correct — retry works). This is also what gives the manual
retry use case and the reconciliation sweep free idempotence with no `getWorkInfosForUniqueWork` guard
needed in either caller. See ADR 0014's Phase C section for the sweep and `syncedAt` stamping this enabled.

## Amendment — ADR 0026 (2026-11-13): `runAttemptCount` cap and terminal classification required

"No custom retry/backoff logic is written" (above) is **superseded**, not reversed, now that
`StubCatchRecordSubmissionRepository` is being replaced with a real backend integration (ADR 0026): a real
terminal 4xx (e.g. `403`/`422`) would otherwise retry forever under WorkManager's own backoff, which was
never a risk against a stub that always succeeded. WorkManager's built-in exponential backoff policy is
still used unchanged for every transient failure — no custom delay/backoff math is added. What ADR 0026
adds is (a) a terminal/transient classification of the submission failure, and (b) a cap on
`CoroutineWorker.runAttemptCount` so a failure that is classified transient but never resolves still
becomes terminal (`DraftStatus.SubmissionFailed`) after `MAX_ATTEMPTS`, rather than retrying indefinitely.
See ADR 0026 for the full classification table and rationale.

## Amendment - reconnect trigger and validated network (2026-12-15)

**Problem.** A record submitted offline could stay `PendingSync` after connectivity returned: a job already in
WorkManager's exponential backoff (30s doubling, up to 5h) is untouched by the app-start sweep (`KEEP`), the
worker had no attempt cap while signed out, and the Submit screen judges "offline" by a validated internet
network while the work constraint only required `CONNECTED`.

**Decision.**
1. **Validated network.** On API 28+ the work uses `setRequiredNetworkRequest` with `NET_CAPABILITY_INTERNET` +
   `NET_CAPABILITY_VALIDATED` (falling back to `NetworkType.CONNECTED` on API 26-27), and backoff is now
   explicit (`EXPONENTIAL`, 30s). Research finding: AOSP `JobInfo.Builder.setRequiredNetworkType` already adds
   `INTERNET` + `VALIDATED` for every network type ("All types require validated Internet"), so the explicit
   request mainly documents and pins the contract rather than changing platform behaviour; the real gap was
   backoff. Source: android.googlesource.com/platform/frameworks/base, `apex/jobscheduler/framework/java/android/app/job/JobInfo.java`.
   WorkManager's own in-process constraint tracker was not separately verified.
2. **`retryNow(draftId)`** on `CatchRecordSyncScheduler`: replaces work that is waiting (`ENQUEUED`/`BLOCKED`,
   i.e. in backoff) with `REPLACE`, re-enqueues absent or finished work with `KEEP`, and **never touches `RUNNING`
   work** (this keeps the `KEEP` rationale above: cancelling cannot retract an accepted HTTP call). The state check
   and enqueue are not atomic, so a job that starts in between could be replaced; the idempotency below bounds that.
3. **`ReconnectSyncTrigger`** (started from `MmoApplication.onCreate`) observes `ConnectivityObserver.isOnline`,
   settles it for 2s to absorb flapping, and on an offline -> online transition calls `retryNow` for each of the
   signed-in owner's `PendingSync` drafts. The initial value is ignored.
4. **Worker cap.** With no signed-in user the worker now stops at `MAX_ATTEMPTS` and returns `success()`, leaving
   the draft `PendingSync` for the sweep or the next reconnect, as for an unclaimed legacy draft.

**Idempotency.** Submission is resumable and idempotent per draft: create/submit send a persisted
`Idempotency-Key`, progress is stored in `submissionStep`, 409/412 conflicts are recovered from the server
snapshot, and `RealCatchRecordSubmissionRepository` serialises calls per draft with a `Mutex`. The mutex is
in-process only, so the residual duplicate risk is a worker and a replacement overlapping across a process
restart, which the server-side idempotency key covers.
## Amendment - retry cap survives reconnect (2026-12-15)

**Problem.** `retryNow` uses `REPLACE`, which creates a new WorkSpec with `runAttemptCount` 0, so each reconnect
reset the `MAX_ATTEMPTS` cap (transient -> `RetryLimitReached`, and the no-owner cap); a permanently failing
draft never reached a terminal state.

**Decision.** When replacing waiting work, `retryNow` (now `suspend`, using `await()` rather than blocking) reads
the existing work's `runAttemptCount` plus any count it already carried, and passes the total to the new request
as input `KEY_PRIOR_ATTEMPTS` (and a `prior-attempts-N` tag, since `WorkInfo` exposes tags but not input data).
The worker's cap checks use `runAttemptCount + KEY_PRIOR_ATTEMPTS`. Finished or absent work is re-enqueued with
nothing carried. `RUNNING` work is still left untouched.
