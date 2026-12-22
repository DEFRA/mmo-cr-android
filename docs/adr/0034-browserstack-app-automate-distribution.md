# 0034 - Hand off Android Play releases to CDP journey tests

## Status

Accepted for implementation. Enabling each environment is a separate operational decision.

## Decision

After an internal or closed-track Play release, mirror the **Play-generated universal APK** for
the released package and versionCode to BrowserStack App Automate. Verify its Play app-signing
certificate and manifest before upload. This preserves the signing identity used by certificate-bound
authentication without exporting a signing key. It is not a claim that the universal APK is identical
to every device-specific split delivered by Play. Do not rebuild an APK, upload the AAB to BrowserStack
for conversion, or use the upload key as a substitute.

The Android release workflow owns `mmo-cr-android-<release environment>` in the uploader's
BrowserStack account. Each upload returns an exact `bs://` identifier; the alias selects the most
recent upload. Configure the alias once per approved CDP environment rather than changing a secret or
opening a configuration PR on every release. Only QA starts journeys, manually in the CDP portal.
Neither manual AAB distribution nor production promotion publishes an APK to BrowserStack.

The mirror is optional and non-blocking: a failed handoff must be visible, must not undo the Play
release, and does not qualify an older build as tested. An Environment without the per-app
`PLAY_APP_SIGNING_CERT_SHA256` variable is not set up for BrowserStack, so releases skip it without a
warning; BrowserStack credentials may be repository secrets. A partly configured Environment still
warns. Keep emulator CI and human UAT.
`browserstack_upload` is a default-on dispatch input, not a GitHub Environment variable. A deliberate
skip needs no BrowserStack credentials. GitHub re-runs retain their original inputs; to change that
decision, dispatch the same workflow on the original tag in BrowserStack-only mode. Select one packaging
environment and enter the revision; it is mandatory, so the run never guesses which build QA receives,
and invalid inputs fail an ungated validation job before any approval or external call. The run uploads
the exact Play-generated APK for that tag, environment and revision, even if superseded. This
intentionally moves the QA alias to the selected build; never substitute a different APK if the
requested one is unavailable.
Read Play to identify an existing APK, never to allocate a release version. This mode does not compile,
sign, release or promote, and is excluded from automatic revision allocation. Unlike the optional
release step, a standalone handoff must report failure if it cannot deliver the requested APK.

Use approved service accounts and synthetic journey data only. Do not enable uploads until procurement
and security have approved the service. The pre-prod build uses the **production backend**: it
additionally needs service owner and CDP approval before use. Do not relax release TLS or change Entra
registrations for testing.

## Deviation: global BrowserStack endpoint (data residency)

Uploads use the global endpoint `https://api-cloud.browserstack.com/app-automate/upload`, as directed
by the release owner on 2026-12-22. The [CI/CD standard](../../.github/instructions/ci-cd.instructions.md)
requires UK-located cloud devices and storage. The global service does not guarantee that: uploaded
APKs, logs and video may be stored and processed outside the UK. This is a **governance exception**:
raise it with security and Delivery Architecture (`delivery.architecture@defra.gov.uk`) before enabling uploads.
To move to UK geo-region restriction later (Enterprise plan), change the upload endpoint and QA hub to the
UK endpoints BrowserStack confirms, and re-upload every build: restricted accounts cannot use global uploads.

## References

- [Three-app release topology](0022-android-three-app-release-topology.md) and [config revisions](0032-config-revision-release.md)
- [Play-generated APKs](https://developers.google.com/android-publisher/download-apks)
- [App Automate upload and lookup](https://www.browserstack.com/docs/app-automate/api-reference/appium/apps) and [UK geo-region restriction](https://www.browserstack.com/docs/app-automate/appium/references/geo-region-restriction)
- [CDP BrowserStack guidance](https://github.com/DEFRA/cdp-documentation/blob/main/how-to/testing/browserstack-from-portal.md) and [journey tests](https://github.com/DEFRA/cdp-documentation/blob/main/how-to/testing/testing.md)
- [Operator and QA runbook](../../README.md#browserstack-handoff-and-manual-cdp-journeys)
