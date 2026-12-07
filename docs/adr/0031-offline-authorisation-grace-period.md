# 0031 - Offline authorisation grace period

## Status

Accepted - 2026-12-07 (implemented; DEV-tenant parity checks with iOS **not yet run**). Closes
[ADR 0019](0019-entra-external-id-authentication.md) **Q4**. Behaviour follows the shared spec
`docs/development/offline-session-and-token-lifecycle.md` and the iOS reference; where they differ, iOS wins.

## Context

MSAL's token lifetimes do not decide how long a field user may keep working offline. The app must enforce
its own period, measured from the last time the identity provider confirmed the session, with the same
logic on Android and iOS. ADR 0019 deliberately keeps that timestamp (`lastVerifiedOnlineAtMillis`)
separate from the biometric app-lock timestamp so a local unlock can never extend it.

## Decision

1. **Period.** 14 days by default, set per environment by `CR_APP_CFG_OFFLINE_GRACE_PERIOD_DAYS`, packaged
   as `OFFLINE_GRACE_PERIOD_DAYS` (ADR 0024). Valid values are whole days from 1 to 90. A missing key, a blank
   value or a non-string JSON number silently uses 14. A present, non-empty value that is non-numeric or out of
   range also uses 14 and logs one redacted warning naming only the key. The value is
   not checked at release time.
2. **Boundary.** Exactly 14 days is still inside the window (`elapsed <= grace`); 14 days plus 1 ms is
   outside. This is an assumption to confirm identically with iOS.
3. **Clock-tamper guard.** A stored time later than "now" is treated as not verified, never as fresh. All
   times are epoch milliseconds, so time zones and daylight saving have no effect. Subtraction fails closed
   on overflow. Known gap: a clock rewound *after* expiry to a time still after the stored timestamp passes
   this guard (also true on iOS); a "highest clock seen" guard is a possible joint follow-up.
4. **When it runs.** At launch and on each return to the foreground only (`OfflineGracePolicy`, evaluated
   by `SessionCoordinator`). There is no continuous in-session timer; that is an open cross-platform decision.
5. **Decision table.** The phase is decided from stored state without waiting for the network:
   never authenticated, never verified online, expired or clock-ahead gives Sign In; otherwise the
   biometric re-entry policy gives App lock or Home. Biometric unlock is therefore only offered inside the
   window and never calls `recordVerifiedOnlineNow`.
6. **Online but already past the window.** Sign In is shown immediately; a refresh does not promote the
   user (assumption, matches "the refresh can only move the user to Sign In later").
7. **Background silent refresh.** When the phase is not Sign In, the device is online, no refresh is in
   flight and 15 minutes have passed since the last attempt, one refresh runs with `forceRefresh = true`
   (a cached access token alone does not prove Entra still accepts the session). Result:

   | Result | Cause | Action |
   |---|---|---|
   | `REFRESHED` | token acquired | `recordVerifiedOnlineNow`; phase unchanged |
   | `REJECTED` | refresh token expired or revoked (`invalid_grant`, `no_tokens_found`, no account, browser required) | MSAL sign-out, cancel pull, clear downloaded records, clear timestamps, Sign In. Drafts and queued submissions are untouched |
   | `TRANSIENT` | offline, 429, 5xx, timeout, anything unclassified | nothing changes; retried on a later trigger |

   Classification uses exception types and public error codes only (`SilentRefreshClassifier`), never
   messages, and never `GetAccessTokenError.isNoAccountFound()` (its constant equals `invalid_scopes` in
   MSAL 8.6.0). The token value is never read, stored or logged. A result that arrives after the session
   changed (sign-out or new sign-in) is discarded. Stub and fake sign-in builds have no MSAL, so their
   refresher always returns `TRANSIENT`.
8. **Expiry is not sign-out.** Expiry shows Sign In but keeps the MSAL account and stored timestamps; only a
   rejected refresh token or an explicit sign-out clears them.
9. **Session-write failure** (closes the ADR 0019 known gap). Writes throw `SessionWriteException`.
   A failed sign-in write signs out of MSAL best-effort and shows Sign In with a "could not save your
   sign-in" notice. A failed online-verification write or failed clear sets a process-lifetime flag that
   distrusts stored timestamps (Sign In on the next evaluation). A failed biometric write stays on App lock.

## Consequences

- New config key `OFFLINE_GRACE_PERIOD_DAYS` (schema, README, `local.properties.example`); optional.
- `NativeAuthClient.refreshSession` and `SessionRefresher` added; MSAL types stay inside `MsalNativeAuthClient`
  and the classifier.
- Existing `SessionCoordinator` tests that seeded only the app-lock timestamp now also seed the online one.

## Known gaps and follow-ups

- **Follow-up ticket:** ADR 0026 makes an HTTP 401 on submission terminal (`NeedsSignIn`), but the shared
  spec and iOS say an expired token is retryable. `MsalTokenProvider` still returns a token while the UI shows
  Sign In after expiry. Neither is changed here.
- Continuous in-session checking; clock rewound after expiry; biometric secret not bound to the refresh token.
- Tenant limits can shorten the effective period (24-hour refresh tokens for the email one-time-passcode
  flow, Conditional Access sign-in frequency below 14 days). Confirm with the tenant owner.
- On a rejected refresh, downloaded server-copy records are cleared as on sign-out; confirm this is wanted.
- The Welsh text for the "could not save your sign-in" notice is English pending human translation. A
  "session expired" notice is not built.
- Parity checks against the DEV tenant and iOS (spec section 10.3) are outstanding.
- The write-failure latch lives for the process only: after a restart the app can route to Home on stale
  timestamps while offline. Online, the first refresh returns `NoAccount`, maps to `REJECTED` and corrects it.
- Unverified: that MSAL `getCurrentAccount()` returns the account after the browser-fallback interactive
  sign-in. If it does not, `NoAccount` maps to `REJECTED` and signs the user out; needs a DEV-tenant check of the
  browser path.
