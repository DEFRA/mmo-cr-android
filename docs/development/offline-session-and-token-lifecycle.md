# Offline session and token lifecycle — Catch Recording apps (Android and iOS)

| | |
|---|---|
| **Status** | Draft |
| **Version** | 0.1 |
| **Date** | 2026-12-01 |
| **Owner** | TO CONFIRM (placeholder: owner name / team) |
| **Audience** | Technical architects, developers, test engineers |
| **Applies to** | MMO Catch Recording Android app and iOS app |
| **Change history** | 0.1 – First draft. The offline grace period moved from 7 days to 14 days (a 10-day value was briefly used on the way). |

## 1. Purpose and scope

This document describes how the Catch Recording apps decide whether a user may keep working without a connection. It covers how a session is created, how long it stays valid, how it is refreshed, when it expires, and how errors are handled.

The offline grace period is **14 days** on both platforms. The business logic is the same on Android and iOS. Where the two platforms use different libraries, this is listed in Appendix A as implementation detail only.

Out of scope: catch record content, reference data content, and password reset flows.

## 2. Terminology: three different things

People often say "the token lasts 14 days". That is not correct. There are three separate concepts.

| Concept | What it is | Who controls it | Typical lifetime |
|---|---|---|---|
| **Entra access token and ID token** | Short-lived tokens issued by Microsoft Entra External ID, used to call protected services. | Microsoft Entra (tenant policy). | About 60–90 minutes (access token) and about 1 hour (ID token). Entra default. **Verify against tenant.** |
| **Entra refresh token** | A longer-lived token held by the authentication library (MSAL). It is used to get new access tokens silently. | Microsoft Entra. Not configurable by the app. | 90 days of inactivity. The window slides each time the token is used. Entra default and not configurable. **Verify against tenant.** It must stay at least 14 days. |
| **App offline grace period** | A rule owned by the app. The app stores one UTC timestamp, "last verified online". The user may work offline while that timestamp is no more than 14 days old. | The app (configurable, see section 8). | 14 days (default). |

Key points:

- **The app does not control token validity.** Entra does. The 14 days is the app's own offline grace period, not a token lifetime.
- The "last verified online" value is a **timestamp**, never a token.
- The app never stores, logs or inspects a token value. Only the authentication library handles tokens.
- Conditional Access **sign-in frequency** (if set for this app) must be **at least 14 days**. A shorter value would force users to sign in again even though the app's grace period would have allowed them in.
- The sign-in flow must be **email with password**. The email one-time-passcode flow issues refresh tokens that last only **24 hours** and must **not** be used.

## 3. Lifecycle

### 3.1 Creation (sign-in)

1. The user enters email and password on the Sign In screen.
2. The app signs in through MSAL **Native Authentication**. There is no browser and no redirect.
3. The password is held in memory only for the attempt. It is never written to disk and never logged.
4. On success the library holds the tokens in its own protected cache. The app records the current UTC time as **last verified online**.

A user cannot sign in for the first time while offline. There is nothing to authenticate against.

### 3.2 Validity

- Access and ID tokens are short-lived and managed by the library.
- The session is "valid for offline use" while the stored last verified online timestamp is within the grace period (14 days by default).
- Being valid offline is an app decision made from stored state. It is not a statement that Entra currently accepts the session.

### 3.3 Silent refresh

When the device appears online, the app asks the library for a silent token refresh in the background. Success proves that Entra still accepts the session. The app then resets the clock (section 5).

### 3.4 Expiry

A session expires in either of two ways:

- **App expiry:** the device is offline and the last verified online timestamp is more than 14 days old, or has never been recorded.
- **Entra expiry:** the refresh token is expired or revoked (for example the password changed elsewhere, or an administrator revoked sessions).

In both cases the app shows the Sign In screen. See section 6.

### 3.5 Sign-out

Sign-out clears the library's session and the app's stored session state, including the last verified online timestamp. On-device drafts and queued submissions are not deleted by session expiry. Whether explicit sign-out should also keep them is **TO CONFIRM** (section 11).

## 4. Decision table (at launch and at every return to the foreground)

The check runs the same way on both platforms.

| # | Condition | Action |
|---|---|---|
| 1 | No session recorded on this device | Show Sign In. |
| 2 | Device appears online | Try a silent refresh in the background (see 2a–2c). |
| 2a | Refresh succeeds | Reset the clock to now. Proceed (to biometric unlock if enabled, otherwise into the app). |
| 2b | Refresh fails because the refresh token is expired or revoked | Clear the local session. Show Sign In. |
| 2c | Refresh fails because there is no connectivity after all | Fall through to row 3. Do not claim success. |
| 3 | Device is offline, and last verified online is within 14 days | Proceed (to biometric unlock if enabled, otherwise into the app). |
| 4 | Device is offline, and last verified online is more than 14 days ago, or was never recorded | Show Sign In. |
| 5 | Stored timestamp is later than the device clock | Treat as **not verified** (see 5.2). Same outcome as row 4 when offline. |

Rules about timing:

- The offline check (rows 3–5) is made **synchronously from stored state**. It never waits for the network and never blocks launch.
- The background refresh in row 2 runs after the app has decided what to show. It can only move the user to Sign In **later** (row 2b). It never confirms anything while the device is genuinely offline.

## 5. Reset rules and clock protection

### 5.1 What resets the clock

| Event | Resets "last verified online"? |
|---|---|
| Successful **online** sign-in | Yes |
| Successful **silent refresh** | Yes |
| Biometric or app-lock unlock | **No, never** |
| Opening the app offline | No |
| Failed refresh of any kind | No |

The app keeps two separate values:

- **Last verified online:** the only value used for the grace period.
- **Last authenticated (local):** used only for local app-lock re-entry. It must never extend the grace period. Otherwise a user could keep working indefinitely without the device ever going online.

### 5.2 Clock-tamper guard

If the stored last verified online timestamp is **later** than the current device clock (for example the clock was wound back), it is treated as **not verified at all**. It is never treated as "still fresh". A changed clock must not be usable to extend offline access.

### 5.3 Session-write failure

If the app cannot persist the last verified online timestamp, the failure must be **surfaced and handled**, not swallowed. The grace-period check must not be trusted while a write has failed, because a stale timestamp would make the user look verified when they are not (or the reverse). The exact user-facing handling is **TO CONFIRM** (section 11).

## 6. Behaviour when the session expires

- The app shows **Sign In**.
- The user cannot sign in until the device is online. This is expected.
- **On-device drafts and queued submissions are kept.** Expiry never deletes local data.
- Submissions that need a live token stay queued and retry automatically. An expired or not-yet-refreshed token is treated as a retryable condition, not as something the user must fix by hand. Queued submissions are sent after the user has signed in again and a valid token is available.
- A 14-day offline session can open the app, read downloaded reference data, create and edit drafts, and view queued submissions. It cannot submit to the backend or sync reference data.

## 7. Error handling

### 7.1 Sign-in errors

| Situation | What the user sees | Notes |
|---|---|---|
| Invalid credentials (unknown email, malformed username, wrong password) | **One generic message**, identical in every case | Prevents account enumeration. Never show separate messages for "no such user" and "wrong password". |
| No network | "Check your connection" | Sign-in is not attempted. |
| Anything else (MFA step, browser-required step, rate limited or locked out) | One generic "service unavailable" message | The sign-in screen does not support MFA email codes. |
| Not configured (tenant or client settings missing in this build) | A clear "not configured" message | No silent failure and no fallback to a different backend. |
| Session-write failure | Surfaced and handled | See 5.3. |

### 7.2 Silent refresh failure classification

| Failure | Meaning | App action |
|---|---|---|
| Refresh token expired or revoked (Entra rejects the session) | Terminal | Clear local session. Show Sign In. |
| No connectivity, DNS failure, timeout | Transient | Do not change state. Fall to the offline check. Do not reset the clock. |
| Entra or service temporarily unavailable, rate limited | Transient | Same as no connectivity. Retry at the next trigger. |
| Unclassified or unexpected error | Unknown | Treat as transient: do not reset the clock, do not clear the session. Log a redacted diagnostic. Whether to treat repeated unknown errors as terminal is **TO CONFIRM**. |

Logs and error messages must never contain tokens, passwords or personal data.

## 8. Configuration

The grace period is a **single setting**. Changing it must not need a code change.

| Item | Proposal (all **TO CONFIRM**) |
|---|---|
| Key name | `OFFLINE_GRACE_PERIOD_DAYS` |
| Default | 14 |
| Type | Whole number of days |
| Valid range | Positive integer, from 1 to 90 (the upper bound must stay below the Entra refresh token inactivity window) |
| Missing or invalid value | Fall back to 14 and log a redacted warning. Alternative to consider: fail the build or start-up for an invalid value. |

How it is supplied per environment:

- **Android:** a GitHub Environment variable, validated against the app configuration allow-list schema and packaged into the app's configuration at build time. The key must be added to the schema and to the project README.
- **iOS:** the platform's own stage configuration, in the same way.

Both platforms must read the same key name and apply the same validation and fallback rules, so that behaviour stays identical.

## 9. Biometric app-lock (separate layer)

Biometric app-lock is a convenience layer on top of a session that is already valid offline. It is **not** authentication with the backend.

- It is opt-in through a Settings toggle.
- It is offered only when all of these are true: a local session exists, it is within the grace period, the user opted in, and biometrics are enrolled and available. Otherwise the user sees the normal Sign In form and is never left stuck.
- The biometric secret is a locally generated, opaque value (not a credential and not derived from a token). It is protected so that it becomes unusable if biometric enrolment changes. The user then falls back to Sign In.
- A cancelled or failed attempt lets the user retry or use Sign In. Lockout or unavailability goes straight to Sign In.
- **Known gap (both platforms, tracked):** the biometric secret is not cryptographically tied to the Entra refresh token. It decides only whether the unlock screen is shown. Android matches iOS here on purpose, for parity. Do not strengthen one platform alone. Revisit both together.
- Biometric unlock never resets the grace period (section 5.1).

## 10. Testing and validation

Automated tests use an **injectable clock** so that time can be controlled exactly. No test waits for real time.

### 10.1 Automated scenarios (boundary and rule tests)

| Scenario | Expected result |
|---|---|
| Offline, last verified 13 days ago | Proceed |
| Offline, last verified exactly 14 days ago | Proceed (boundary inclusive, **TO CONFIRM**: agree the inclusive or exclusive boundary on both platforms) |
| Offline, last verified 14 days and 1 second ago | Sign In |
| Offline, no timestamp ever recorded | Sign In |
| Stored timestamp later than device clock (clock set back) | Not verified, Sign In when offline |
| Online, silent refresh succeeds | Clock reset to now |
| Online, refresh token expired or revoked | Session cleared, Sign In |
| Online check, then connectivity lost during refresh | Offline check applies, clock not reset |
| Biometric unlock succeeds | Clock not reset |
| First sign-in attempted offline | Blocked with "check your connection" |
| Sign-out | Session and timestamp cleared |
| Timestamp write fails | Failure surfaced, grace period not trusted |
| Configured value missing, invalid, or changed (for example 7, 14) | Fallback or new value applied without code change |

Error-handling and security-critical paths (sign-in errors, refresh classification, clock guard, session-write failure) need full automated coverage.

### 10.2 Manual cross-platform checks

Run the parity checklist below against the DEV Entra tenant on a real device for each platform. Use the same account and the same steps. Record results only after they have actually been run.

### 10.3 Parity checklist (results to be completed by testers)

| Scenario | Expected behaviour | Android result | iOS result |
|---|---|---|---|
| Sign in online with valid credentials | Signed in, clock set | | |
| Sign in with wrong password | One generic message | | |
| Sign in with unknown email | Same generic message as wrong password | | |
| Sign in with no network | "Check your connection", no attempt made | | |
| Launch offline within 14 days | Proceeds | | |
| Launch offline after more than 14 days | Sign In | | |
| Device clock set back | Not verified, Sign In when offline | | |
| Foreground online, refresh succeeds | Clock reset | | |
| Session revoked in Entra, then foreground online | Session cleared, Sign In | | |
| Biometric unlock offline, within window | Proceeds, clock not reset | | |
| Biometric unlock after window ends | Sign In shown instead | | |
| Draft and queued submissions after expiry | Retained | | |
| Queued submission after sign-in again | Sent automatically | | |
| Grace period value changed by configuration | New value takes effect, no code change | | |
| Sign out | Session cleared | | |

## 11. Implementation status

This table states what is built. It does not claim anything has been tested or verified in the DEV tenant.

| Platform | 14-day offline grace period | Notes |
|---|---|---|
| iOS | **Implemented** (14 days, per the iOS reference document) | Checked at launch and on return to the foreground only. Configuration key per section 8 not yet confirmed. Test and tenant verification status: not recorded here. |
| Android | **Implemented, pending DEV-tenant parity checks** | Offline grace check (14 days default, inclusive boundary, clock-ahead guard), `OFFLINE_GRACE_PERIOD_DAYS` key, background silent refresh with classification, and session-write failure handling are built and unit-tested (ADR 0030). Checked at launch and on return to the foreground only. Not yet verified against the DEV tenant or compared step by step with iOS (section 10.3). |

## 12. Open decisions and TO CONFIRM

1. **Continuous checking or launch/foreground only.** iOS checks only at launch and return to the foreground. A user who stays in the app offline past 14 days without backgrounding is not checked. This is a known gap. Decide whether both platforms keep this, or close it on both together.
2. **Configuration key name and validation.** `OFFLINE_GRACE_PERIOD_DAYS`, default 14, range 1–90 and the fallback behaviour are proposals only.
3. **Entra tenant confirmations** (to be confirmed by the tenant team):
   - The sign-in flow is email with password (not the 24-hour one-time-passcode flow).
   - Any Conditional Access sign-in frequency for this app is at least 14 days.
   - The actual refresh token lifetime, and the access and ID token lifetimes, in the tenant.
   - Whether External ID tenant defaults differ from the workforce tenant defaults quoted here.
4. **Boundary rule** at exactly 14 days (inclusive or exclusive), agreed identically on both platforms.
5. **Session-write failure handling** (what the user sees and what the app does).
6. **Unclassified refresh errors:** transient only, or terminal after repeated failures.
7. **Sign-out and local data:** whether explicit sign-out keeps drafts and queued submissions.
8. **Owner** of this document and **where it is hosted** (Confluence space and page).
9. **Implementation status** per platform, to be updated as work lands, including Android enforcement.

## Appendix A. Platform building blocks (implementation detail only)

These differences are not business logic. The behaviour in sections 3–9 is identical.

| Need | Android | iOS |
|---|---|---|
| Authentication library | MSAL for Android (Native Authentication) | MSAL for iOS (Native Authentication) |
| Secure storage of app state | Android Keystore with an app data store | Keychain |
| Biometric unlock | BiometricPrompt (strong biometrics) | Face ID / Touch ID |
| Biometric key invalidation on enrolment change | Keystore key invalidated on new enrolment | Keychain item protected by current biometric set |
| Background queued submission | WorkManager | Platform background tasks and an on-device queue |
| Configuration source | GitHub Environment variable, packaged into app configuration | Stage configuration |
