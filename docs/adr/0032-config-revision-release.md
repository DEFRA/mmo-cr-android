# 0032 - Config revisions: re-release a tag with new configuration

## Status

Accepted - 2026-12-10. Amends the *Versioning* section of
[ADR 0022](0022-android-three-app-release-topology.md); everything else in ADR 0022 and
[ADR 0023](0023-android-compile-once-package-per-environment.md) stands.

## Context

Configuration (`CR_APP_CFG_*` Environment variables) is applied when the base bundle is packaged for an
environment, not at compile time (ADR 0023, [ADR 0024](0024-packaged-app-configuration.md)). A change that is
configuration-only should therefore not need a source change, a new `VERSION_CODE` and a new tag. Play,
however, never accepts the same versionCode twice in an app. Under ADR 0022 a second run on the same tag
produced the same code, so the "already on track" rule skipped every stage and the new configuration never
shipped.

An Android `versionCode` is a whole number up to 2 100 000 000, so a form like `10036.1` is not possible.
The revision has to be encoded in the integer.

## Decision

1. **Code layout.** The uploaded versionCode is `channel × 1 000 000 + N × 100 + R`:
   - `channel` is 2 for internal tracks and 1 for closed tracks, unchanged from ADR 0022.
   - `N` is the build number from `version.properties` (1..9999), unchanged.
   - `R` is the **config revision** (0..99).

   For N = 36: pre-prod gets 1003600 at R = 0, 1003601 at R = 1, and so on. Internal tracks get 2003600 and up.
2. **R is automatic.** In the `compile` job, `resolve-config-revision.sh` counts earlier `android-release.yml`
   runs that ran on this tag and at its commit, with a lower run id than the current run. That count is R.
   - The first release run on a tag has R = 0. Each later release run on the same tag adds one.
     BrowserStack-only dispatches are not releases and do not consume R ([ADR 0034](0034-browserstack-app-automate-distribution.md)).
   - The count comes from the GitHub Actions API using the run's own token (`actions: read`). The Play API is
     still never queried to choose a version.
3. **Stable across re-runs.** Only older runs are counted, so every attempt of a run resolves the same R:
   - *Re-run failed jobs* reuses the `compile` output.
   - *Re-run all jobs* recomputes the same value.

   The idempotent skip/resume rules of ADR 0022 therefore still hold within a run.
4. **One R per run.** R is passed as a job output to every stage. `production` promotes the code that the
   same run put on `pre-prod`.
5. **Override for recovery only.** The optional `config_revision` input (0..99) replaces the automatic value
   and logs a warning. Set it to the original run's R to finish that release in a new run, for example after
   a production approval expired; stages already on Play are then skipped. It is also the fix if run history
   was deleted.
6. **Limits and failure modes.** A run that fails before upload still uses up its R. The resulting gaps are
   harmless, because Play only needs codes to increase. R runs from 0 to 99, so the 101st run on a tag fails;
   raise `VERSION_CODE` instead. Fastlane fails if `CONFIG_REVISION` is not set on CI, and defaults to 0
   locally.
7. **Visible skips.** If a stage's code is already on Play, the stage packages nothing: it is skipped, or it
   releases an earlier upload. It then raises a run warning (`::warning`), and its summary row reads
   **⚠️ SKIPPED** with a note that this run's configuration was not applied. A reused R is therefore never
   mistaken for a configuration release.

## Consequences

- A configuration-only release is a new run of Android Release on the existing tag. Source, tag and
  `versionName` stay unchanged.
- Each revision is a real update for users. Rolling back configuration means another revision carrying the old
  values, because a code can never go down.
- **One-way change.** Codes from this scheme (≥ 1 000 100) are higher than every code of the old
  `channel × 10 000 + N` scheme (≤ 29 999), so Play accepts them. Returning to the old scheme would be
  impossible once one is uploaded.
- The cap of 2 100 000 000 leaves room for more channels.
