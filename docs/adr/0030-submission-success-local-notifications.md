# 0030 - Submission-success local notifications

## Status

Superseded - reverted 2026-12-09 at QA request; parked on branch `feat/CRAR-436-submission-notifications-v2`; the Room schema v16 column `awaitingSuccessNotification` is retained (inert) because released builds already carry v16 and ADR 0010 forbids destructive migration. Originally accepted (2026-12-04) for CRAR-436 (parent CRAR-77). Cross-references ADR 0009 (offline sync), 0014
(reconciliation sweep, in-app confirmation) and 0028 (owner-scoped drafts).

## Context

A catch record submitted while offline is kept as `PendingSync` and sent later by `CatchRecordSyncWorker`.
The user must be told by a system notification when that background submission succeeds, never while it is
pending or after a failure, exactly once per record, and combined when several records succeed together.

## Decision

1. **Detect only in the worker.** The online path (`completeSubmission`) shows `SubmissionSuccessScreen`
   and never sets the flag, so it never notifies. Every record the worker submits (offline submit,
   failed-online fallback, "Try again") is covered.
2. **Persisted one-shot flag.** `catch_record_draft.awaitingSuccessNotification` (Room v15 -> v16,
   additive, `NOT NULL DEFAULT 0`) is set in the same transaction as `Submitted` by
   `saveSubmittedAwaitingNotification` (`replaceDraftAggregateAwaitingNotification`), used only by the sync
   worker. It is not a domain field: `replaceDraftAggregate` re-reads the stored value inside its transaction,
   so no ordinary save, even of a stale copy read before the dispatcher cleared it, can set it back to 1.
3. **Save, notify, clear.** `RoomSubmissionSuccessNotificationDispatcher` runs under a process-wide
   `Mutex`: read owed ids for the signed-in owner, post, then clear. It is called after the save, again on
   a worker rerun that finds `Submitted` (process death), and from the app-start sweep. If the
   process dies between post and clear, the repeat post uses the same tag and id, so it replaces rather than
   duplicates; `setOnlyAlertOnce` suppresses a second alert. This is an at-least-once edge: if the post
   succeeds but the clear fails, the next dispatch reposts under the same tag and id. Sign-out cancels that
   tag and id via `SubmissionNotificationCanceller` and clears the signed-out owner's owed flags via
   `OwedSubmissionNotificationClearer` (owner read before MSAL sign-out; failures never block it). Edge: a
   worker finishing during sign-out can leave an owed flag that notifies the same owner at next sign-in or
   cold start (owner-scoped, so no cross-user leak).
4. **Never fails the work.** The dispatcher catches everything except cancellation and logs a redacted
   warning. `SecurityException` from `notify` is caught in the notifier.
5. **Single id, combined text.** One fixed tag and id. `Multiple` is used when more than one record is owed
   in the same dispatch or our notification is still active; otherwise `Single`. No time-based batching.
   `activeNotifications` can lag, so the worst case is singular text on a notification, never a duplicate.
6. **Notifications off.** If notifications are disabled, permission is missing or the channel is muted, the
   flag is still cleared so enabling them later does not release stale notifications.
7. **Channel.** `catch_record_submissions`, `IMPORTANCE_DEFAULT`, created at app start. The id and importance
   cannot change after release; only name and description may.
8. **Content and tap.** Generic text only (no reference, vessel, species, location), `VISIBILITY_PRIVATE`,
   `BigTextStyle` so large fonts are not cut off, `CATEGORY_STATUS`, `setAutoCancel`. Tapping opens
   `MainActivity` with an explicit intent, `FLAG_IMMUTABLE` and no extras (no deep link). The text follows
   the in-app language (ADR 0012) via a configuration context built from `AppLanguageRepository`; the
   channel name and description follow the device language. Ticket titles are kept verbatim.
9. **Permission.** `POST_NOTIFICATIONS` is declared. On API 33+, `SubmissionPendingSyncScreen` requests it
   once in context; if Android says a rationale is needed it shows GOV.UK inset text and a secondary
   "Turn on notifications" button instead. Denial is a silent no-op.

## Alternatives rejected

- **Status check only (poll for `Submitted`):** cannot tell a new success from an old one, so it duplicates.
- **Separate outbox table:** `REPLACE` upserts cascade-delete child rows and risk losing the outbox entry.
- **Time-based batching with WorkManager:** delays the notification and adds a second scheduler.

## Consequences

- One additive column and a few small DAO queries; no new tables or dependencies.
- The Play listing and privacy notice may need a line about notifications.
- Welsh strings are machine-assisted placeholders pending professional review.
- No governance exception is required.