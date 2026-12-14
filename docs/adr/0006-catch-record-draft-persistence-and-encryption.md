# 0006 - Catch-record draft persistence & at-rest encryption

## Status

Accepted

## Context

[ADR 0003](0003-room-offline-persistence.md) introduced Room only as a compile-time stub ("no real
entities yet"). The "Create a Catch Record" journey (Epic E4-S01) now needs a **real, offline-first,
multi-step draft aggregate** (vessel, trip dates, ports, gear uses, statistical-rectangle selections,
species weights, landing/storage entries) that survives process death and app restarts while the vessel is
at sea with no connectivity, per copilot-instructions §2 offline-first and security constraints.

The catch-record draft is operational fishing data that must be protected at rest on a device that may be
lost, stolen, or shared. This requires an at-rest encryption story that is Secure by Design (OWASP MASVS),
not just Room's default plaintext SQLite file.

## Decision

Persist the catch-record draft aggregate as **real Room entities/DAOs**, with the underlying SQLite
database encrypted using **SQLCipher for Android** (`net.zetetic:sqlcipher-android`), wired into Room via
`net.zetetic.database.sqlcipher.SupportOpenHelperFactory` (the current `sqlcipher-android` 4.x
`androidx.sqlite.db.SupportSQLiteOpenHelper.Factory` implementation) as Room's `openHelperFactory`.

- The SQLCipher passphrase is a randomly generated value, **never hard-coded**, generated once per install
  and **wrapped (encrypted) by a non-auth-bound Android Keystore key** (`AndroidKeyStore` provider, AES-GCM,
  hardware-backed where the device supports it). The wrapped passphrase is stored in **internal app
  storage only** (`filesDir`, `MODE_PRIVATE`), never external storage, never a backup-eligible location,
  and excluded from Android Auto Backup / cloud backup per the security instructions.
- The Keystore key is **not** biometric/auth-bound: the database must be readable in the background (e.g.
  by WorkManager sync work in a later stage) without requiring the user to re-authenticate every time. App
  re-entry biometric gating (already covered by `core/security`) is a separate, UI-level concern from
  database-file-at-rest encryption.
- We explicitly **reject `androidx.security-crypto`** (Jetpack Security Crypto — `EncryptedFile` /
  `EncryptedSharedPreferences`) for this purpose: it is in maintenance mode / deprecated upstream with no
  Kotlin-first replacement announced at time of writing, and per the repo's security instructions,
  deprecated crypto libraries must not be adopted for new work. It remains unused anywhere in this project.
- Foreign keys cascade (`onDelete = CASCADE`) from the draft root to its child tables, supporting FR10's
  dependent-data invalidation (e.g. changing a stat-rectangle selection invalidates dependent species/weight
  rows) without orphaned rows.
- **One active (non-terminal-status) draft per vessel** (the confirmed "draft singularity" assumption) is
  enforced at the repository layer, inside the same transaction that looks up/creates a draft (Room's
  annotation-based indices cannot express a partial/conditional `WHERE status IN (...)` unique constraint);
  a plain `(vesselId, status)` index supports the lookup query's performance.
- Room's schema export (`app/schemas`, already enabled by ADR 0003) now has real schema JSON committed for
  the catch-record entities, enabling safe future migrations.

This ADR supersedes the "no real entities yet" statement in ADR 0003: Room is no longer a stub for this
feature — ADR 0003's choice of Room as the persistence layer stands, but its schema is now real.

## Consequences

- A new build dependency, `net.zetetic:sqlcipher-android`, is added (pinned version in the Gradle version
  catalog) alongside `androidx.sqlite` — this is a deviation from the plain Room defaults noted in
  copilot-instructions §5 and is recorded here as the governing ADR.
- Every read/write to the catch-record Room database now pays a small SQLCipher overhead (page-level AES);
  this is acceptable for the draft's data volume (single active draft per vessel, low write frequency).
- Losing the wrapped-passphrase file (e.g. app data cleared) makes the encrypted database permanently
  unreadable; this is an accepted trade-off consistent with "app data cleared" already discarding local
  state under Android's app-storage model. The repository layer must treat an `SQLiteException` on open as
  a **terminal, non-retryable** error distinct from a transient offline failure (see error-handling
  standards) and must not attempt to silently delete/recreate user data as its first recovery step.
- **Open decision (2026-11-03):** the same permanent-loss outcome occurs if the *Keystore key* is lost or
  invalidated while the passphrase file survives. `KeystoreAesGcmCipher.decrypt` now throws a typed
  `KeyUnavailableException` instead of minting a fresh key and failing as an opaque `AEADBadTagException`,
  so the condition is explicit and diagnosable. **No automatic reset of the draft store is implemented**:
  discarding an unsynced catch record is a product/business decision, not an engineering default. The
  recovery behaviour (prompt the user, discard, or escalate) must be decided before the draft store ships
  to production users.
- Unit/instrumented tests must include an encryption smoke test asserting the raw database file is **not**
  plaintext-readable (e.g. a known field value does not appear as a substring of the raw file bytes).
- `androidx.security-crypto` remains listed in the Gradle version catalog only if another Stage-1 area
  still references it; this feature does not depend on it and no new code may introduce a dependency on it.
  **Update (2026-11-02):** nothing ever referenced it, so the dependency and both version-catalog entries
  were removed under ADR 0019. The AES-GCM pattern described above now lives in the shared
  `core/security/KeystoreAesGcmCipher` and is reused by `DataStoreSessionStore`.

**Update (2026-12-14) - stat-rectangle change keeps species and flags them for review (FR10):**
changing a gear use's statistical sub-rectangle (non-null A -> non-null B) no longer deletes its species/weight
rows. `DraftInvalidation.reconcile` keeps them and sets `SpeciesWeightEntry.needsReview = true` (idempotent; not
set on the first-time selection or an unchanged rectangle; A -> B -> A keeps the flag). Unconfirming a gear or an
unknown live gear type still clears them. `catch_record_species_weight.needsReview` (v17) persists the flag,
which is local only and never sent in the submission payload. `DraftSubmissionIssue.SpeciesNeedsReview` blocks
submission and the sync worker, and `isSpeciesPending` routes the user to the species checklist, where a
successful Save clears the flag. Trip-level not-landed entries are not flagged (they are pruned only when their
species is no longer confirmed). The checklist shows a bespoke GOV.UK-style notification banner and a "Needs
review" tag (icon plus text) with no Figma design: a recorded deviation for Delivery Architecture governance. The
Welsh strings are English placeholders pending translation and content sign-off.
