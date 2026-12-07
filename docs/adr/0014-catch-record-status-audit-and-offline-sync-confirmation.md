# 0014 - Catch-record status, audit timestamps and offline-sync confirmation

## Status

Accepted (Phase A, Phase B, Phase C, Phase D, Phase E, Phase F, Phase G, Phase H and Phase J). **Phase A's "Draft
materialisation moved to the first Save and continue (BR-XX)" decision below is superseded by Phase I.**
**The status model and labels in Phases A, F and H are superseded by Phase J.**

## Context

CRAR-152 ("offline-first drafts, retry & sync for fishers with no signal") requires FR10 audit
date-times (created/last updated/submission/synchronisation), a user-facing status model that matches the
ticket's real states (not the placeholder `Unsent`/`Amended`/`Late` set), and a fix to a BR-XX violation
where `CatchRecordFlowViewModel.vesselSelected()` persisted an empty draft row immediately on vessel
selection, before the user had entered anything or pressed "Save and continue".

## Decision (Phase A)

### Consolidated status model

`CatchRecordStatus { SUBMITTED, AMENDED, UNSENT, LATE }` (`feature/home/domain/HomeDomain.kt`) is deleted.
`AMENDED` and `LATE` do not correspond to any real Phase A/B state and are dropped rather than carried
forward as dead constants. A new `common/design/RecordStatusTag { Draft, ReadyToSubmit, AwaitingSync,
Submitted }` replaces it, and `DraftStatus.toRecordStatusTag()` (`feature/home/presentation/
RecordStatusMapping.kt`) maps the persisted `DraftStatus` to it 1:1, with `Discarded` mapping to `null`
(filtered from the records list). Placing the tag enum in `common.design` also removes a pre-existing
layering smell where `common/design/CommonComponents.kt` imported from `feature.home.domain`; the
dependency now runs the correct direction (`feature.home` depends on `common.design`).

### `PendingSync` keeps its persisted name, displays as "Waiting to send"

The persisted `DraftStatus.PendingSync` enum constant is not renamed — renaming a persisted enum-backed
column value is a migration/compatibility risk for no behavioural gain. Only the **display** label differs:
GDS plain-English guidance favours "Waiting to send" over the ticket's literal "Awaiting sync" wording, so
`RecordStatusTag.AwaitingSync` is shown to the user as "Waiting to send" (`status_awaiting_sync_title`).

### Three nullable audit columns, no `DEFAULT`

`DraftEntity`/`CatchRecordDraft` gain `createdAtEpochMillis`, `submittedAtEpochMillis`,
`syncedAtEpochMillis: Long?`, all with no `@ColumnInfo(defaultValue = ...)`. A `DEFAULT 0` timestamp reads
back as 1 Jan 1970 — a silently-wrong audit value on a regulatory record is worse than a visibly-absent
(`null`) one. `MIGRATION_6_7` backfills `createdAtEpochMillis` from the only pre-existing timestamp,
`modifiedAtEpochMillis`, for every pre-v7 row: this is a safe **upper bound** on the true creation time (a
row cannot have been created after it was last modified), whereas `submittedAtEpochMillis`/
`syncedAtEpochMillis` are left `null` — a pre-v7 row genuinely has no recorded submission/sync time, and
inventing one would corrupt the audit trail. `ADD COLUMN` does not touch the existing partial unique index
(`index_catch_record_draft_active_vessel`, ADR 0010) or the `Index(["vesselId","status"])`, so no index
work was needed; `fallbackToDestructiveMigration` was not reintroduced (ADR 0010).

### `submittedAt` (user action) vs `syncedAt` (acknowledgement) — deliberately different instants

`RoomCatchRecordDraftRepository.saveDraft` stamps `submittedAtEpochMillis` the first time an incoming draft
reaches `PendingSync` **or** `Submitted` (the moment the user accepted the declaration), and
`syncedAtEpochMillis` only the first time a draft reaches `Submitted` (the moment the backend acknowledged
it). For an **online** submission both land in the same `saveDraft` call and therefore the same instant.
For an **offline** submission, the draft first becomes `PendingSync` (stamping `submittedAt`, `syncedAt`
still null) and only later, once `CatchRecordSyncWorker` (ADR 0009) succeeds, transitions to `Submitted`
(stamping `syncedAt`). Both fields are stamped once and never overwritten by a later `saveDraft`.

### `PendingSync` is not "active"

> Superseded by [ADR 0018](0018-independent-catch-record-drafts.md): the v6 partial unique index is dropped
> and a vessel may hold any number of simultaneous drafts, so "active" no longer gates anything in SQL.
> `DraftStatus.isActive` survives only as a presentation/domain predicate.

`DraftStatus.isActive` remains `Draft || ReadyToSubmit` — `PendingSync` deliberately does **not** count.
The v6 partial unique index predicate (`WHERE status IN ('Draft','ReadyToSubmit')`, ADR 0010) is unchanged.
If `PendingSync` counted as active, a fisher with no signal would be blocked from starting a second trip's
draft for the same vessel until connectivity returned and the queued submission synced — defeating this
ticket's entire purpose. A vessel can therefore have one `PendingSync` record awaiting sync **and** a new
active `Draft` in progress at the same time.

### Draft materialisation moved to the first "Save and continue" (BR-XX)

> Superseded: `vesselSelected` persists a brand-new draft immediately again (to stop an abandoned selection
> being silently lost), and per [ADR 0018](0018-independent-catch-record-drafts.md) it never reads an
> existing one. `startDraft(candidate)`'s signature and `isDraftPersisted` are unchanged.

Previously `CatchRecordFlowViewModel.vesselSelected()` called `startDraft(vesselId)`, which inserted a row
immediately — so an abandoned vessel selection left an empty draft polluting the records list, violating
BR-XX ("a record is only a Draft once the user explicitly taps Save and continue"). `vesselSelected` now
only reads (`getActiveDraft`); if none exists it builds an **unpersisted** candidate via the new pure
`CatchRecordDraftFactory.newDraft(...)` and holds it in `CatchRecordFlowViewState.isDraftPersisted = false`
with zero database writes. `CatchRecordDraftRepository.startDraft` changed signature from
`startDraft(vesselId: String)` to `startDraft(candidate: CatchRecordDraft)`, moving candidate construction
to the caller while keeping the exact ADR 0010 race-safe `findOrCreateActiveDraft` path, its partial unique
index, and its lost-race-returns-the-winner semantics unchanged — only the call site moved. `saveAndContinue`
calls `startDraft` once, on the first save only, then proceeds via the existing `saveDraft` path on every
subsequent save; `persistDraftWithoutStepChange`/`persistGearEdit` guard with an early return if
`!isDraftPersisted`, since both are only reachable after a first save in practice.

`catchRecordReference` is still generated at candidate-build time (the ticket's "when you started" framing)
while `createdAtEpochMillis` is stamped at first persist — these are deliberately different instants: a
reference is assigned the moment the user picks a vessel, but the record is not a Draft, and has no audit
creation time, until they choose to keep it.

### Presentation-layer import of `CatchRecordReferenceGenerator`

`CatchRecordFlowViewModel` (presentation) now imports `CatchRecordReferenceGenerator` from
`data.local` directly to build the unpersisted candidate. This is a minor, flagged layering deviation with
existing precedent (`core.error.SafeErrorMapper` already imports `DraftMappingException` from the same
package) — the generator was not relocated to the domain layer in order to preserve that layer's existing
"no `java.time`" convention.

### Incidental WCAG contrast fix

The former `Amended` tag's light-blue background (`0xFFE1EDF7`) paired with `MmoColors.GovBlue`
(`0xFF1D70B8`) text measured ~4.35:1 contrast, just under the WCAG AA 4.5:1 threshold. The new
`ReadyToSubmit` tag reuses the same background but pairs it with `MmoColors.GovBlueHover` (`0xFF003078`),
measuring ~10.42:1.

## Consequences

- Later phases (manual retry, the sync sweep, `ExistingWorkPolicy`, the debug failure toggle, the
  unsaved-changes dialog, the FR9 banner) build on `isDraftPersisted` and the `RecordStatusTag`/
  `DraftStatus` split introduced here; append their decisions as new sections below rather than editing the
  Phase A sections above.
- `RoomHomeRepository`/the records-list `Flow` DAO query remain out of scope for Phase A; `FakeHomeRepository`
  continues to stand in until a later phase wires the real repository.

## Decision (Phase B)

### Flat list projection, not the full aggregate

`CatchRecordDraftDao.observeRecordSummaries()` is a single flat `@Query` (`DraftSummaryRow`), not the
`@Transaction`/`@Relation` aggregate `getDraftWithChildren` uses. For N records that aggregate is N×5 queries
plus full object-graph mapping on every emission, on an encrypted (SQLCipher) database, to render ~5 fields
per row. `DraftSummaryMappers.toDomain` maps each row to a `CatchRecordSummary`, returning `null` (filtered
by `mapNotNull`) for an unrecognised/`Discarded` status — belt-and-braces alongside the SQL
`status != 'Discarded'` predicate. The full aggregate is still loaded on demand only when a draft is resumed
(`getDraftById`). Sort is `modifiedAtEpochMillis DESC, id DESC`, the `id` tiebreak making test ordering
deterministic when two rows share a timestamp.

### `HomeRepository` becomes reactive; `HomeSummary` drops pagination

`HomeRepository.observeSummary(): Flow<HomeSummary>` replaces the one-shot `suspend fun getSummary():
Result<HomeSummary>` — a single read cannot reflect a background `CatchRecordSyncWorker` transition
(`PendingSync` → `Submitted`) without the user manually refreshing, which defeats FR7/FR9. `HomeViewModel`
collects this flow for its lifetime in `init` rather than exposing a one-shot `load()`. `HomeSummary` drops
`totalCount`/`pageStart`/`pageEnd` (the list is local-only, bounded to one fisher's own device records — see
`PaginationBar` removal below); `pendingCatchRecordCount` is now a derived getter
(`count { status == AwaitingSync }`) rather than a stored field, so it can never drift from the list it
summarises. `FakeHomeRepository` (`main`) is deleted; a hand-written, colocated `src/test` fake
(`MutableSharedFlow<Result<HomeSummary>>(replay = 1)`) replaces it for `HomeViewModelTests`.

### Stacked rows, not the 4-column table — recorded DesignSystem deviation

`CatchRecordsTableSection` is replaced by `catchRecordsListSection`, rendering each record as a stacked
GOV.UK-style row in a `LazyColumn` rather than a 4-column table. With a Retry button added for `AwaitingSync`
rows, a fixed-column table cannot meet WCAG 1.4.4 (200% text reflow) or 1.4.10 (reflow at ~320dp) without
clipping a column. There is no Figma reference for this screen; the stacked layout is a plan-approved,
written-brief deviation from both the prior table and the DesignSystem's default table component — recorded
here per the figma-design instructions' deviation-register requirement. The "Created by" column is dropped
entirely (it never had real data behind stub sign-in); the catch record reference becomes the row's
`heading()` instead.

### `LazyColumn` replaces `Modifier.verticalScroll` (R14)

`HomeTabContent` wrapped its content in `Modifier.verticalScroll`, which cannot contain a nested
`LazyColumn` (it crashes at runtime). `HomeTabContent` is restructured into a single top-level `LazyColumn`
with the banner/heading/accordions as `item {}` blocks and the records via `catchRecordsListSection`.

### Touch targets: `LocalMinimumInteractiveComponentSize`, not `Spacing.minTouchTarget`

Rows and the Retry button use `sizeIn(minWidth/minHeight = LocalMinimumInteractiveComponentSize.current)`
per the approved brief, rather than the codebase's prevailing `Spacing.minTouchTarget` constant used
elsewhere (e.g. `PrimaryActionButton`). Both currently resolve to 48dp; this is a flagged, minor
inconsistency rather than a regression — a future cleanup could fold `Spacing.minTouchTarget` to delegate to
the same Material3 local so there is one source of truth.

### Draft recovery is list-selectable, not most-recent-only (FR2)

`DraftResumeRoute` gains an optional `draftId`; `CatchRecordFlowViewModel.enterFlowForDraft(draftId)` loads
the chosen draft via `getDraftById` (erroring, terminal/non-retryable, if not found) instead of always
loading via `getAnyActiveDraft`. A row tap for a `Draft`/`ReadyToSubmit` record navigates straight into this
route; `enterFlow()`'s existing-draft branch is unchanged (used only for the "resume whatever's active" entry
point, e.g. the wizard's own re-entry). Both submission screens' "View your catch records" actions now land
on the records list instead of plain Home.

### Cross-package import: `data.local` → `home.domain`

`DraftSummaryMappers` (in `feature.catchrecord.data.local`) imports `CatchRecordSummary` and
`toRecordStatusTag` from `feature.home.domain`/`feature.home.presentation`. This mirrors the existing Phase A
precedent of `common.design` depending on `feature.home` concepts being corrected the other way; here the
catch-record data layer depends on the home feature's domain shape because the summary projection is
inherently Home-screen-shaped. Flagged as a minor layering coupling, not reversed, because splitting
`CatchRecordSummary` into a separate shared module was judged disproportionate for Phase B's scope.

### `PaginationBar` removed; related dead strings cleaned up

`PaginationBar(onNextClick = {})` was a visibly interactive control that did nothing — replaced by a plain
count line (`catch_records_count`). `showing_x_to_y_of_z` and `next` are deleted per the brief; `col_created_by`
and `col_status` are additionally deleted (beyond the brief's literal wording) since the table they belonged
to no longer exists and Android Lint's unused-resource check would otherwise fail `lint`.

### Offline banner promoted to the Home `Scaffold` (FR4)

`OfflineBanner` itself is unchanged (its `liveRegion = Polite` semantics and `testTag("offline_banner")`
already satisfied WCAG 4.1.3). It now renders once in `HomeScreenContent`'s `Scaffold` body, driven by
`ConnectivityViewModel.isOffline`, covering all three Home tabs — previously it was wizard-only.

## Consequences (Phase B)

- Phase C's manual retry wires `catchRecordsListSection`/`CatchRecordRow`'s existing `onRetry: (String) ->
  Unit` no-op parameter to real retry logic; no further UI changes to the row should be needed.
- `HomeScreenRobolectricTests` is the Kover/SonarCloud-reachable Compose coverage for the records list and
  offline banner, since `connectedDebugAndroidTest` coverage is not merged into that gate.
- `RoomCatchRecordDraftRepository`/`RoomHomeRepository` are the shipped Phase B implementations;
  `FakeHomeRepository` remains only in `src/test`.

## Decision (Phase C)

### `ExistingWorkPolicy.REPLACE` → `KEEP` (see ADR 0009 amendment)

Moved to ADR 0009, since it is that ADR's decision being corrected, not a new one. In summary: `KEEP` is a
duplicate-submission correctness fix, not a style preference, and it is what lets both the manual retry use
case and the reconciliation sweep below skip any `getWorkInfosForUniqueWork` guard.

### App-start reconciliation sweep is domain-state reconciliation, not WorkManager distrust (FR7)

WorkManager already persists enqueued work across process death, device reboot (its own `RescheduleReceiver`
— confirmed present in the merged manifest, see Consequences) and force-stop (`ForceStopRunnable`).
`CatchRecordSyncSweep` is not a redundant re-implementation of that. It exists because writing
`status = PendingSync` to Room and enqueuing the WorkManager request are **not one atomic transaction**, so
a row can be stranded at `PendingSync` with no in-flight (or ever-scheduled) work in four scenarios: (1) the
process dies between `saveDraft(PendingSync)` and `scheduleSync` in `CatchRecordFlowViewModel`; (2) the
worker returned `Result.failure()` on validation, leaving the row stuck with no further retries scheduled;
(3) WorkManager pruned its own completed-work record, which is unrelated to the Room row's status; (4) the
record predates this feature (a draft already `PendingSync` before the sweep/scheduler existed). `KEEP`
makes the sweep's re-enqueue of an already-enqueued/running unique name a safe no-op, so no
`getWorkInfosForUniqueWork` check is needed before calling `scheduleSync`.

### Sweep dependency resolution is deferred via `dagger.Lazy`, not resolved at Hilt field-injection time

`CatchRecordSyncSweep` is field-injected eagerly into `MmoApplication` so it runs once per process, but its
constructor takes `Lazy<CatchRecordDraftDao>`, not `CatchRecordDraftDao` directly. Hilt's field injection
of `MmoApplication` happens synchronously, on the calling thread, as part of `super.onCreate()` — resolving
the real (SQLCipher) `CatchRecordDatabase` at that point, even indirectly, violates both "never on the main
thread" and "must not block onCreate" (R6), since `DatabaseModule.provideCatchRecordDatabase()` calls
`SqlCipherLibraryLoader.ensureLoaded()` (a `System.loadLibrary` call) the moment anything resolves it, not
lazily on first query. Wrapping the DAO dependency in `Lazy` means merely constructing `CatchRecordSyncSweep`
is cheap; the database is only touched inside `sweep()`'s own `applicationScope.launch { }` body, which also
`runCatching`-wraps the DAO resolution so a database failure (or, incidentally, SQLCipher's native library
being entirely absent under a Robolectric/JVM test — see Consequences) is logged via Timber and never
crashes the caller.

### Manual retry (FR8/AC4): always enqueue, double-dispatch guarded by view-state, not debounced in the UI

`RetryCatchRecordSubmissionUseCase` always calls `scheduleSync(draftId)` and only branches on
`NetworkConnectivityChecker.isConnected()` to decide the returned result (`Enqueued` vs
`EnqueuedWhileOffline`) for messaging — retrying while offline is not a no-op, since the `CONNECTED`
constraint on the already-enqueued request is what defers it, and that is the truthful, FR7-consistent
behaviour to describe to the user (`records_retry_offline_message`). Double-tap protection is two layers:
`KEEP` at the scheduler is the authoritative guard (a repeat `scheduleSync` call for an already
`ENQUEUED`/`RUNNING` unique name is a no-op); `HomeViewState.retryingIds` is a visual-feedback-only layer
that disables the row's Retry button and swaps its label, cleared once the draft's `RecordStatusTag` is
observed to actually change between two consecutive summary emissions (tracked via a
`lastKnownStatusByDraftId` map in `HomeViewModel`). This leaves one known residual edge case: a draft that
fails validation permanently (worker returns `Result.failure()`, not `retry()`) and so never changes status
again would stay visually disabled until the next full-summary-changing event; this is acceptable for Phase
C's scope and is mitigated by the fact the row remaining visually "pending" is not incorrect — the draft
genuinely has no further automatic retry path once validation fails terminally.

### Rejected: `getWorkInfosForUniqueWorkFlow`, expedited work, `ProcessLifecycleOwner`, an `androidx.startup.Initializer`

- **`getWorkInfosForUniqueWorkFlow`** per row — rejected for Phase C: it would need N concurrent flows for N
  rows just to drive the `retryingIds` visual guard, when `KEEP` already makes the guard's correctness
  independent of observing WorkManager's own state. Noted here as the natural upgrade path if a future phase
  wants live per-row progress (e.g. "Sending…" vs "Waiting to send").
- **Expedited work** for the retry/worker request — rejected: it is quota-controlled, can silently downgrade
  to regular work, and on API ≤30 may require a foreground service under Android 14/15's FGS-type rules. A
  short, `CONNECTED`-constrained submission does not justify that cost; WorkManager's default exponential
  backoff is kept as-is.
- **`ProcessLifecycleOwner`** to trigger the sweep — rejected: it fires on every foreground transition, not
  once per process, repeating the encrypted-DB read for no additional benefit over a single app-start sweep.
- **An `androidx.startup.Initializer`** — rejected: needless additional risk/indirection given the app has
  already removed `WorkManagerInitializer` from `InitializationProvider` (ADR 0009); a direct call from
  `MmoApplication.onCreate()` is simpler and consistent with that existing pattern.

### Debug-only submission-failure toggle: build-type source sets, not a `BuildConfig.DEBUG` guard

Secure by Design favours *eliminating* a capability over guarding it. A `BuildConfig.DEBUG` runtime check
still compiles the failure-injection code, its toggle storage and its settings-row UI into the release APK;
R8/ProGuard shrinking would *probably* strip the now-dead branch, but that is a best-effort optimisation, not
a guarantee, and anything present in the binary is reachable from a repackaged/re-signed APK or an attached
debugger. `app/src/debug` and `app/src/release` (both new) instead mean the release variant's compiled
classes **do not contain** `FailureInjectingSubmissionRepository`/`DebugSubmissionFailureToggle`/
`DebugSettingsSectionImpl` at all — verified directly against the assembled release artifact (R11), not
inferred from source. The in-memory `MutableStateFlow<Boolean>` toggle (rather than DataStore) cannot persist
across restarts and keeps the debug source set free of any additional storage dependency.

### R15 — OEM battery managers can still suppress background work

Some OEM battery-optimisation layers (e.g. manufacturer-specific "battery saver"/app-hibernation features
beyond stock Android Doze) can suppress or delay WorkManager jobs regardless of constraints being met, and
this is not solvable from inside the app. FR8's manual retry, this sweep, and FR6's honest "will be sent
automatically when you're back online" copy are the available mitigations — a user is never left with a
silently-stuck record and no way to act on it.

## Consequences (Phase C)

- The merged debug manifest (`:app:processDebugMainManifest`) was inspected directly and confirms WorkManager's
  reboot machinery survived the `WorkManagerInitializer` removal: `android.permission.RECEIVE_BOOT_COMPLETED`
  and the `androidx.work.impl.background.systemalarm.RescheduleReceiver` (with its `BOOT_COMPLETED` intent
  filter) are both present — only the `WorkManagerInitializer` `<meta-data>` entry under
  `InitializationProvider` was removed, which is the intended, narrowly-scoped effect of that `tools:node`.
- `FakeCatchRecordDraftRepository.saveDraft` (test-only) now mirrors `RoomCatchRecordDraftRepository`'s
  `submittedAt`/`syncedAt` stamping, so `CatchRecordSyncWorkerTests` can assert AC3 end-to-end without a real
  Room database; this was a pre-existing gap (the fake previously stored drafts verbatim).
- `CatchRecordSyncSweepTests`/`RoomCatchRecordDraftRepositoryTests` use a plain unencrypted
  `Room.inMemoryDatabaseBuilder` (no SQLCipher, no Hilt) under Robolectric — SQLCipher's native library is
  genuinely unavailable on a JVM test run, which is also why `CatchRecordMigrationTest` must be an
  `androidTest`, not a Robolectric test (see that test's own doc comment).
- `CatchRecordMigrationTest` applies each `Migration.migrate(db)` directly rather than via
  `MigrationTestHelper.runMigrationsAndValidate`: that helper reads the live on-disk `TableInfo` — including
  indices — and compares it to Room's annotation-derived expected schema, so the moment a seeded v6 database
  genuinely carries `index_catch_record_draft_active_vessel` (as any real post-ADR-0010 device does), the
  comparison fails with "Migration didn't properly handle: catch_record_draft", reporting the correctly
  preserved raw index as an unexpected extra. This is independent, concrete proof of R3 (Room's schema
  tooling cannot see this index) rather than just a theoretical risk — explicit raw-SQL row/index assertions
  are therefore not optional belt-and-braces, they are the **only** way to validate this migration.
- Phase D (the unsaved-changes dialog, the pre-submit offline notice) and Phase E (the FR9 sync-confirmation
  banner, the DataStore watermark) build on this phase's `retryingIds`/offline-message plumbing in
  `HomeViewState` and the now-correct `KEEP` policy; append their decisions as new sections below.

## Decision (Phase D)

### BR-XX: `BackHandler`, not `PredictiveBackHandler` — and no opt-in to predictive back (D1)

The manifest gains **no** `android:enableOnBackInvokedCallback`. Since 2026-10-14 the app targets 36, so
predictive back is on by default; `BackHandler` still works because it registers via
`OnBackPressedDispatcher` (androidx.activity 1.13.0), which bridges to `OnBackInvokedCallback`.
`CatchRecordWizardScaffold` uses `BackHandler(enabled = hasUnsavedChanges)`, called **unconditionally** with
only `enabled` varying, so callback registration order is never disturbed by the composable
appearing/disappearing. `PredictiveBackHandler` is rejected: it exists for UI that genuinely animates
in step with the gesture's progress, and animating *toward* the previous screen only to then refuse to
leave is a misleading prediction, not an honest one.

_Update 2026-10-14: targetSdk raised to 36; wizard back interception unaffected, system back-to-home/cross-activity animations now shown._

### Dirty-state tracking must never fire spuriously (D3)

Each free-input screen computes its own `hasUnsavedChanges` as a `rememberSaveable` local baseline compared,
trimmed and case-normalised where relevant, against the live field value — recomputed fresh on every
recomposition from the current persisted draft, never captured once at first composition. Opening a screen,
or a pure radio/checklist selection with nothing free-typed to lose, must never set it; a successful
`saveAndContinue` resets the baseline to the just-persisted draft so the flag is false again immediately.
This is the single most safety-critical property of the feature — a false positive would train users to
distrust or dismiss the warning — so it is covered by a dedicated "clean state, back press, no dialog,
navigation proceeds" test ahead of every other Phase D test.

### Scope: free-input wizard screens only

Wired into `trip/DepartureDateScreen.kt`, `trip/ReturnDateScreen.kt` (via the shared `DateStepSupport.kt`),
`trip/DeparturePortScreen.kt`, `trip/ReturnPortScreen.kt`, `gear/GearMeasurementScreen.kt`,
`gear/GearSpeciesChecklistScreen.kt` and `landing/NotLandedStraightAwayScreens.kt` — all seven genuinely
carry free-typed or free-searched state a back press could silently discard. For the latter two,
dirtiness is computed only from the weight-entry `rawValues` map; toggling a species checklist selection
alone never touches `rawValues` and so never reports dirty, since a tap-to-select commits immediately and
has nothing uncommitted to lose.

### The dialog: Material 3 `AlertDialog`, not a GDS question page (D4)

GDS publishes no official unsaved-data pattern and no production modal-dialog component; the closest
analogue is a full question page. A native Material 3 `AlertDialog` is used because the trigger is a
back gesture — a full interruption page would itself need back interception, creating the same problem
recursively — and because `AlertDialog` is the Android-idiomatic, TalkBack-correct construct. WCAG 2.2 AA
(2.4.3 Focus Order, 2.4.7 Focus Visible, 2.4.11 Focus Not Obscured) is upheld and tested. `onDismissRequest`
(back press and outside-tap) is wired to `onStay`, never `onLeave`: both mean "stay on this page", so an
accidental outside-tap can never discard data.

### FR6: the pre-submission offline notice reuses the existing connectivity source

`CheckYourAnswersScreenContent` reads `isOffline` from `rememberWizardScaffoldState()` — the same
`ConnectivityViewModel.isOffline` the `OfflineBanner`/scaffold banner already use — rather than
introducing a second connectivity mechanism. The notice is shown **before** the user taps submit, so an
offline outcome is never a surprise; the existing post-submission `submission_pending_sync_body` copy is
unchanged, since it was already GDS-aligned.

## Consequences (Phase D)

- `UnsavedChangesDialog` (`common/design/UnsavedChangesDialog.kt`, new) is the only new production file; all
  other Phase D production changes are additive parameters/local state on existing screens, keeping the
  diff reviewable and every existing call site source-compatible (`hasUnsavedChanges`/`onDiscardChanges`
  both default).
- Robolectric is the primary coverage mechanism per project convention (`connectedDebugAndroidTest` is not
  merged into Kover/SonarCloud); a genuine on-device `UnsavedChangesDialogTest` (`androidTest`) is still
  added for a real-device WCAG pass (touch targets, back-press-as-stay), in addition to the JVM/Robolectric
  suite that carries the bulk of the dirty-tracking and dialog-interaction assertions.
- Testing this phase surfaced two reusable Compose-test lessons: a plain `var` captured in a test's
  composable closure does not trigger recomposition on reassignment (it must be
  `by remember { mutableStateOf(...) }`) for a branch-swap to be observable; and asserting
  `assertIsDisplayed()` on a content-less placeholder `Box` in a `NavHost` test fails even on successful
  navigation, since a zero-size node is "not displayed" — asserting
  `navController.currentDestination?.hasRoute<T>()` directly is the correct pattern instead.
- Phase E's FR9 sync-confirmation banner is independent of this phase's dialog/offline-notice work and does
  not need to touch `CatchRecordWizardScaffold`'s new parameters; it reads the same `ConnectivityViewModel`
  pattern this phase reused for FR6 on the Home screen instead.


## Decision (Phase E)

### Detected from the reactive summary flow, not `ConnectivityViewModel` (supersedes the Phase D note above)

The Phase D consequences note above speculated Phase E would read `ConnectivityViewModel` on the Home screen,
by analogy with FR6. That does not hold: FR9 ("users shall receive confirmation when a waiting record has
been successfully submitted") must fire for **both** FR7 automatic sync and FR8 manual retry, and a
reconnect event is neither necessary (FR8 can succeed while the device output still reports online, e.g. a
flaky connection recovering between the retry dispatch and the worker's own check) nor sufficient (FR7
reconciliation syncing a previously `PendingSync` draft at app start, before `ConnectivityViewModel` emits
anything new) as a signal. `HomeViewModel.applySummary` instead reuses the exact
`lastKnownStatusByDraftId` snapshot already maintained for the Phase C retry-guard: on every emission it
finds every draft whose status is now `Submitted` where the **previous** snapshot held `AwaitingSync`, which
is true precisely once, for precisely the transition FR9 describes, regardless of which path triggered it.

### Cold start cannot produce a false positive, without a separate flag

`lastKnownStatusByDraftId` starts as `emptyMap()`, so on the very first emission
`lastKnownStatusByDraftId[record.id]` is `null` for every draft — `null != AwaitingSync`, so nothing is ever
reported "newly synced" on cold start even though the flow's first emission may already contain `Submitted`
drafts. No separate `hasObservedFirstSummary` boolean was needed.

### Singular/plural wording reuses the existing `<plurals>` pattern

A single `<plurals name="sync_confirmation_message">` resource (English and Welsh) covers both cases —
`quantity="one"` takes the draft's `catchRecordReference` (`"Catch record %1$s has been submitted"`),
`quantity="other"` takes the transitioned count (`"%1$d catch records have been submitted"`) — matching the
existing `late_submission_warning_title` plurals pattern (Phase 8) rather than inventing a new convention.
If a sync sweep (Phase C's `CatchRecordSyncSweep`) resolves more than one stranded `PendingSync` draft in the
same emission, the user sees one plural message rather than one message per draft. A `null`
`catchRecordReference` on a newly-`Submitted` single draft (not expected in practice, since a reference is
assigned at candidate-build time) falls back to the existing `records_reference_pending` string rather than
crashing.

### Message built in the ViewModel via `Resources.getQuantityString`, not `pluralStringResource`

Every other plural in this codebase is read with `pluralStringResource` inside a composable
(`LateSubmissionWarningScreen`). `HomeViewModel` is not a composable and already reads `home_summary_load_error`
and `records_retry_offline_message` via `Context.getString` — `context.resources.getQuantityString(...)` is
the direct, non-Compose equivalent, consistent with that existing pattern rather than introducing a second
mechanism.

### New `SyncConfirmationMessage` composable, not a reuse of `OfflineRetryMessage`

A second, near-identical transient/self-dismissing/polite-live-region composable
(`SyncConfirmationMessage`) was added rather than parameterising `OfflineRetryMessage`, because the two
messages are independent state (`offlineRetryMessage` and `syncConfirmationMessage` can both be non-null at
once — a user could retry one draft while another simultaneously finishes syncing) and sharing one
component would couple their dismiss timers and test tags for no real gain at this size.

## Consequences (Phase E)

- `SyncConfirmationMessage.kt` (new) and its wiring into `HomeTabContent` are the only new production
  surface; `HomeViewModel`/`HomeViewState`/`HomeEvent` changes are additive (`syncConfirmationMessage: String?`
  defaults to `null`, `HomeEvent.SyncConfirmationMessageShown` is a new case), keeping every existing call
  site source-compatible.
- Coverage follows the project convention: `HomeViewModelTests` carries the transition-detection/cold-start/
  singular-plural/dismiss assertions, with a Robolectric render check in `HomeScreenRobolectricTests` for the
  composable itself (`connectedDebugAndroidTest` is not merged into Kover/SonarCloud).
- This closes out CRAR-152 (offline-first drafts, retry & sync) — FR1–FR10 are now all implemented across
  Phases A–E.

## Decision (Phase F)

### Reversal to a 4-column table — explicit developer direction overrides the Phase B deviation

The developer supplied a reference image of a GOV.UK-style 4-column table (Trip end date | Vessel | Status |
Created by) plus a "Showing X to Y of Z" Previous/Next pagination bar and asked for the Home records list to
match it. This directly reverses the Phase B decision above. Two options were presented (keep Phase B's
accessible stacked rows and only reskin colours, or rebuild the literal table); the developer chose the
literal rebuild. This is recorded here as the required governance-exception entry — raise with Delivery
Architecture (`delivery.architecture@defra.gov.uk`) per the DEFRA process for deviating from a settled ADR.

### WCAG 1.4.10 data-table exception resolves the Phase B accessibility objection

Phase B rejected the 4-column table because a fixed-column layout clips at 200% text/320dp reflow. WCAG
1.4.10 exempts content "for which two-dimensional layout is essential to the information" — explicitly
including data tables — provided there is a mechanism to reach the clipped content, e.g. horizontal
scrolling. `catchRecordsListSection`'s header and each row share one hoisted `Modifier.horizontalScroll`
(a single `ScrollState` instance passed into every row so all rows and the header stay aligned even though
each remains a separate `LazyColumn` item). This satisfies 1.4.10 without reintroducing the Phase B clipping
risk; WCAG 1.4.4 (200% text zoom with no loss of content) is still met because scrolling, not clipping, is
the response to overflow.

### Column widths recalibrated to fit a typical phone without scrolling

The first implementation sized columns generously (545dp total row width), which forced a horizontal scroll
on every phone just to see "Created by" — scrolling should be the WCAG 1.4.10 fallback for narrow/zoomed
viewports, not the default experience the reference design shows. Columns/gaps were tightened to ~372dp
total (fits a ~412dp-wide phone unscrolled; narrower devices still fall back to scrolling). Locked in by
`created by column is visible without horizontal scrolling at a typical phone width`
(`HomeScreenRobolectricTests`, `@Config(qualifiers = "w412dp-h915dp")`).

### Real pagination, not the Phase B "count line"

Phase B removed `PaginationBar` because it was a non-functional dead control. Phase F reinstates
Previous/Next, but wired to real client-side paging (`CATCH_RECORDS_PAGE_SIZE = 10`) over the already-loaded
list, with a "Showing X to Y of Z" live region and disabled (not just unstyled) buttons at the first/last
page — this is a working control, unlike the one Phase B removed.

### "Created by" always shows "You" — no fabricated per-record data

`RoomHomeRepository.signedInUserId` is still a hardcoded stub (no real auth/session store). Rather than
plumb that internal value into the UI or invent per-record authorship, the column always renders a
localised "You" string (`records_created_by_you`) — honest for a single-user device, but a column with no
real variation. Flagged so this is revisited once real multi-user/session data exists.

### Dropped: the visible catch-record reference — flagged UX risk

Phase B showed `catchRecordReference` as each row's bold heading. The reference image's table has no
reference column, so it is no longer shown anywhere in the list (still used elsewhere, e.g.
`records_reference_pending`). This removes a user-facing identifier from the list and is flagged as a UX
regression risk worth a product/accessibility confirmation, not reversed unilaterally here.

### Kept the real 4-status model — did not reintroduce `Amended`/`Late`

The reference image's status chips read "Submitted"/"Amended"/"Unsent"/"Late". Phase A deliberately dropped
`AMENDED`/`LATE` as not corresponding to any real state. Phase F keeps the real `Draft`/`ReadyToSubmit`/
`AwaitingSync`/`Submitted` model and does not fabricate fake statuses to match the image; the existing
`StatusTag` colour mapping already coincidentally resembles the image's palette.

## Consequences (Phase F)

- This is a governance exception to Phase B, not a correction of it — Phase B's reasoning was sound at the
  time; raise the reversal with Delivery Architecture per DEFRA process.
- `col_status`/`col_created_by`/`pagination_showing`/`pagination_previous`/`pagination_next`/
  `pagination_page_content_description`/`records_created_by_you` are reinstated/added; `catch_records_count`
  (Phase B's count line) is deleted as it is now unused (Android Lint unused-resource convention).
- `HomeScreenRobolectricTests` continues to carry the Compose coverage for the records list; discrete
  `items(pageRecords, key = { it.id })` entries (not one composite `item {}`) are required for
  `performScrollToNode` to reach off-screen rows in tests.
- Welsh translations for the new strings are best-effort and not yet reviewed by a Welsh-language
  specialist.

## Decision (Phase G — removal of the manual retry button)

Phase C's FR8 manual "Retry" button under each `AwaitingSync` row (`StatusCell`), its disabling
`HomeViewState.retryingIds` guard, the `HomeEvent.RetrySubmission`/`OfflineRetryMessageShown` events, the
`RetryCatchRecordSubmissionUseCase` and the `OfflineRetryMessage` banner are all removed. Automatic sync
already covers the "submit once back online" requirement without a manual action: `CatchRecordSyncWorker`
is enqueued via `CatchRecordSyncScheduler` with a `NetworkType.CONNECTED` constraint the moment a draft
first goes offline (`CatchRecordFlowViewModel.enqueuePendingSync`), and `CatchRecordSyncSweep` re-enqueues
any stranded `AwaitingSync` draft on app start — so WorkManager alone delivers automatic submission the
instant the device regains connectivity, making the manual retry affordance redundant. The FR9
`syncConfirmationMessage` plumbing (`HomeViewModel.applySummary`/`syncConfirmationMessage`) is unchanged —
it still fires for this automatic sync.

## Consequences (Phase G)

- This supersedes Phase C's "two layers of double-tap protection" decision — `ExistingWorkPolicy.KEEP`
  alone (already noted in Phase C as sufficient on its own) is now the only safeguard against a duplicate
  enqueue.
- `records_retry_action`/`records_retry_pending`/`records_retry_offline_message` strings (en/cy) are
  removed as unused.
- This is a product descope of FR8, not a DEFRA/GDS/Android standards deviation; flagged here for
  visibility, no governance exception required.

## Decision (Phase H — reinstated "Amended"/"Unsent" display labels)

Per explicit developer instruction, `RecordStatusTag.ReadyToSubmit` and `.AwaitingSync` now display as
"Amended" and "Unsent" (`status_ready_to_submit`/`status_awaiting_sync` and their `_title` legend
counterparts, en/cy) to match the reference image's chip wording. This reverses Phase F's stated rationale
("did not reintroduce Amended/Late") for these two labels only. `RecordStatusTag.Draft` keeps its
"Draft" label — the reference image shows no draft row — so "Late" is **not** reintroduced. The enum
constant names, persisted `DraftStatus` values and tag colours are unchanged; this is a label-only reversal,
not a reintroduction of the deleted `CatchRecordStatus` model.

## Consequences (Phase H)

- Flagged governance exception to Phase F, authorised directly by the developer; raise with Delivery
  Architecture per DEFRA process if the labels need to diverge from the real state model again.
- Descriptions (`status_ready_to_submit_desc`/`status_awaiting_sync_desc`) are unchanged — they still
  accurately describe the real `ReadyToSubmit`/`AwaitingSync` states, independent of their display label.

## Decision (Phase I — reversal of Phase A's BR-XX deferral: persist on vessel selection)

A reported data-loss bug showed Phase A's deferral (§"Draft materialisation moved to the first Save and
continue") was wrong in practice: `VesselSelectionScreen`'s radio option has no separate confirmation step —
selecting it both answers and immediately advances the wizard, so from the user's perspective that tap
*is* the explicit "Save and continue" action BR-XX refers to, not the *next* screen's answer. Because
`vesselSelected()` held the new draft only in memory until the following `TripTodayAnswered`, a user who
selected a vessel and immediately navigated back (or left the app) lost the selection entirely instead of it
being resumable from the records list, contradicting the ticket's expected behaviour. `vesselSelected()` now
calls the race-safe `CatchRecordDraftRepository.startDraft` immediately when no active draft exists for the
vessel (the same path `saveAndContinue` already used), and `CatchRecordFlowViewState.isDraftPersisted` is
always `true` once a draft is loaded. `CatchRecordDraftFactory.newDraft` is unchanged — only how soon its
result is persisted — and `saveAndContinue`'s `wasDraftPersisted` branch is retained unchanged since it is
still exercised by `EnterFlowForDraft`/`ResumeDraft` resuming an existing draft.

## Consequences (Phase I)

- This reverses Phase A's BR-XX rationale ("abandoned vessel selection left an empty draft polluting the
  records list"): an abandoned vessel selection is now intentionally visible in the Drafts list so it can be
  resumed, trading that previously-accepted "pollution" concern for data-loss prevention. Flagged as a
  governance-exception reversal of a settled ADR decision; raise with Delivery Architecture
  (`delivery.architecture@defra.gov.uk`) per DEFRA process.
- `persistDraftWithoutStepChange`/`persistGearEdit`'s `!isDraftPersisted` early-return guards are retained as
  defence-in-depth but are no longer reachable via normal navigation (a draft always exists and is persisted
  by the time those screens can dispatch), only via a direct/bypassed event dispatch.
- `CatchRecordFlowViewModelTests` is updated: the Phase A regression tests asserting zero `startDraft` calls
  and `isDraftPersisted == false` immediately after `VesselSelected` are replaced with tests asserting the
  opposite (persisted immediately, exactly one `startDraft` call); the two guard no-op tests now simulate "no
  draft exists yet" directly rather than via `VesselSelected`, since that state is no longer reachable that way.



## Decision (Phase J — status management rules)

The ticket's Status Management Rules define four user-facing statuses, superseding Phases A, F and H:

| Status | UI managed | Backend persisted | Source `DraftStatus` |
|---|---|---|---|
| Draft | Yes | Yes | `Draft`, `ReadyToSubmit` |
| Submitted | Yes | Yes | `Submitted` |
| Complete/Pending | Yes | No (mobile only) | `PendingSync` |
| Amended | Yes | No | none yet (no amend/re-submit flow) |

`RecordStatusTag` is now `{ Draft, CompletePending, Submitted, Amended }`. `ReadyToSubmit` displays as
Draft because the record has not been successfully submitted; only Draft rows are resumable.
Persisted `DraftStatus` values are unchanged, so no Room migration is needed.

## Consequences (Phase J)

- `Amended` is added before anything can produce it, reversing Phase A's "no dead constants" rule at the
  product owner's direction; a follow-up ticket must deliver the amend/re-submit flow that derives it.
- Strings `status_ready_to_submit*` and `status_awaiting_sync*` are removed; `status_complete_pending*`
  and `status_amended*` are added. Welsh copy is machine-translated pending professional review.
- The Complete/Pending description says "while offline" per the ticket, although `PendingSync` is also
  set when an online submission attempt fails; raise with content design.
- Flagged governance exception to the Phase A/F/H decisions; raise with Delivery Architecture
  (`delivery.architecture@defra.gov.uk`) per DEFRA process.

## Amendment - Home also shows server records (2026-12-01)

Home now merges the owner-scoped local drafts with records pulled from the server, and `HomeSummary.signedInUserId`
is gone. Server-only rows are not resumable. See [ADR 0028](0028-server-to-device-catch-record-pull.md).
