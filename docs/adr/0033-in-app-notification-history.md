# 0033 - In-app notification history

## Status

Accepted (2026-12-15). Extends ADR 0030 (submission-success local notifications). Cross-references ADR 0006
(encrypted Room), 0010 (no destructive migration) and 0028 (owner-scoped data). ADR numbers 0031 and 0032 were
already taken, so this record uses 0033.

## Context

The system notifications the app posts (ADR 0030) disappear from the shade, can be switched off, and leave no
record. The Notifications tab was heading-only. Users need a durable, in-app list of the same updates.

## Decision

1. **New Room table.** `notification_history` (`id` auto-generated, `ownerKey`, `type`, `createdAtEpochMillis`)
   with an index on `ownerKey`. Room v17 -> v18 via `MIGRATION_17_18`, purely additive (`CREATE TABLE`/`CREATE INDEX`
   `IF NOT EXISTS`); exported schema `18.json`; no destructive fallback (ADR 0010). It lives in the existing
   SQLCipher database (ADR 0006).
2. **Type, not text.** Only a `NotificationType` name is stored (`SubmittedSingle`, `SubmittedMultiple`,
   `ConnectionRestored`). Title and body come from string resources at display time, so the list follows the
   in-app language (ADR 0012) and no catch data (reference, vessel, species, location) is ever persisted.
   The submitted titles and bodies reuse the existing `submission_notification_*` strings, so the sent text is
   unchanged.
3. **Recording.** `RoomSubmissionSuccessNotificationDispatcher` records an entry in the same pass that decides
   Single or Multiple, **even when system notifications are off, muted or denied**, then clears the owed flag.
   If the history write fails the flag stays owed and the next dispatch retries (at-least-once: a rare repeat
   entry is possible, matching ADR 0030).
4. **Owner scoping and sign-out.** Every read and write is keyed by owner. `clearOwedFor` (called at sign-out
   with the owner read before MSAL sign-out) also deletes that owner's history, in a `finally` so a failed flag
   clear cannot skip it.
5. **Bounded.** The newest 100 entries per owner are kept; older rows are pruned in the insert transaction.
6. **Presentation.** `NotificationsViewModel` exposes a `StateFlow` (`WhileSubscribed`) from Room, newest first,
   with loading, empty and error states. Stateless composables render two card types: "Record submitted"
   (blue label strip) and "Connection restored" (banner plus blue body). Each card is one merged semantics node
   reading label, time, title and body. Timestamps use `dd/MM/yyyy h:mma` in the device time zone.
7. **Connection restored.** The type, text (English and Welsh) and card are implemented, but nothing records it
   yet. No clean hook exists: `CatchRecordSyncWorker` also runs immediately for an online submit that falls back
   to `PendingSync`, so recording there would claim a restored connection that never dropped, and one entry per
   queued record would spam the list. Follow-up: record it on an observed offline -> online transition (via
   `ConnectivityObserver`) when the owner has `PendingSync` drafts, de-duplicated per outage.

## Alternatives rejected

- **Store rendered title/body:** freezes the language at write time and risks persisting free text.
- **Derive history from draft status:** cannot represent "Multiple" or connection events and loses entries once
  drafts are deleted.
- **Destructive migration:** forbidden by ADR 0010.

## Consequences

- One additive table and DAO; no new dependencies.
- Welsh strings are machine-assisted placeholders pending professional review.
- The "Connection restored" card uses a flat dark-blue banner because no fish photograph exists in the app
  resources; swap in the asset when supplied. The card also shows a timestamp, which the design omits, so the
  announced and visible text agree.
- No governance exception is required.