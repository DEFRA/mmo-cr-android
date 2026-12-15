# MMO Catch Recording Android App - Local Database Security

| | |
|---|---|
| **Audience** | Delivery, security, architecture and assurance stakeholders |
| **Scope** | The on-device catch-record database of the native Android app |
| **Source of truth** | ADR 0006, 0010, 0021, 0028 in `docs/adr/` (DEFRA/mmo-cr-android) |

## 1. Summary

The app is offline-first: fishers record catches with no signal, so catch-record drafts, downloaded catch
records and cached reference data are held on the device. That data is protected at rest:

- The whole database file is **encrypted with SQLCipher (AES-256)**.
- The encryption passphrase is **random, unique per install, never hard-coded**.
- The passphrase is itself **encrypted by a non-exportable key in the Android Keystore** (hardware-backed
  where the device supports it).
- The database, passphrase file and Keystore key are **excluded from Android backup and device transfer**.
- Data lives in **app-private internal storage**, never external storage.

A lost or stolen device therefore yields only ciphertext: the database cannot be read without the Keystore
key, which cannot leave the device.

## 2. What is stored

| Item | Location | Protection |
|---|---|---|
| Catch-record drafts (vessel, trip dates, ports, gear, rectangles, species weights, landings) | `catch_record_draft.db` (Room) | SQLCipher-encrypted |
| Downloaded (server-to-device) catch records and cached reference data | Same database | SQLCipher-encrypted |
| Database passphrase | `filesDir/catch_record_draft.passphrase` | Encrypted with Keystore AES-GCM key |
| Keystore key `catch_record_draft_db_key` | Android Keystore | Non-exportable, hardware-backed where available |
| App language preference | DataStore | Not sensitive; not encrypted; the only item eligible for backup |

## 3. How it works

```
 first launch
   SecureRandom --> 32-byte passphrase
                        | encrypt (AES-256-GCM, Keystore key - never leaves the Keystore)
                        v
              filesDir/catch_record_draft.passphrase   (internal storage, MODE_PRIVATE)

 every launch
   passphrase file --> decrypt via Keystore --> passphrase (process memory only)
                        |
                        v
   Room + SQLCipher SupportOpenHelperFactory --> catch_record_draft.db (AES-256 page encryption)
```

1. **SQLCipher** (`net.zetetic:sqlcipher-android`) is plugged into Room as its `openHelperFactory`
   (`DatabaseModule`). The database pages and journal files are encrypted.
2. **Passphrase**: 32 random bytes from `SecureRandom`, generated once per install
   (`CatchRecordPassphraseProvider`). It exists in plaintext only in process memory.
3. **Keystore wrapping** (`KeystoreAesGcmCipher`): AES-256-GCM (authenticated, so tampering is detected)
   with a fresh random IV per encryption.
4. **Not authentication-bound**: the key does not require biometrics on each access, so background work
   (for example WorkManager sync) can read the database. Biometric/re-entry gating is a separate UI-level control.
5. **Deprecated library rejected**: `androidx.security-crypto` is deprecated and deliberately not used.

## 4. Threats and controls

| Threat | Control |
|---|---|
| Device lost/stolen; storage imaged | Database is ciphertext; the passphrase is wrapped by a Keystore key that cannot be exported |
| Another app reads our files | App-private internal storage and the Android app sandbox |
| Cloud backup, `adb backup` or device-to-device transfer copies data | Backup rules use an allowlist: only the language preference is included. Database, journal files and passphrase file are excluded (`backup_rules.xml`, `data_extraction_rules.xml`) |
| Backup restored on a new device | Nothing sensitive is backed up; the passphrase would be undecryptable without the original device key |
| Data intercepted in transit | HTTPS/TLS only; cleartext blocked (`usesCleartextTraffic="false"`, network security config) |
| Hard-coded or leaked key | No key or passphrase in source, resources or build config; generated at runtime |
| Tampering with the wrapped passphrase | The AES-GCM authentication tag fails decryption |
| One user seeing another's data on a shared device | Drafts carry an `ownerKey`; downloaded server rows are wiped on sign-out (ADR 0028) |
| Data from one backend environment reused in another | Process control: uninstall when switching tracks (ADR 0021) |

## 5. Verification

- **Instrumented test** `CatchRecordEncryptionSmokeTest`: writes a known value and asserts it does not appear
  in the raw database file bytes; asserts opening with a wrong passphrase fails. SQLCipher is native Android
  code, so this runs on a device or emulator, not the JVM.
- **Migration tests** (`CatchRecordMigrationTest`) run against the real encrypted database so schema changes
  preserve data (ADR 0010). Destructive migration fallback is not permitted.
- **Pipeline**: SonarCloud, CodeQL and secret scanning.

## 6. Known limitations and accepted risks

| Risk | Detail | Status |
|---|---|---|
| Key loss makes the database unreadable | Clearing app data, or Keystore key invalidation, permanently loses unsynced drafts. The app raises a typed `KeyUnavailableException` and never silently wipes data | **Open decision**: recovery behaviour (prompt, discard or escalate) must be decided before production |
| Compromised running app or rooted device | Data is decrypted in memory while the app runs; at-rest encryption does not defend against code execution inside the app process | Accepted |
| Key not user-authentication-bound | On an unlocked device, protection relies on the OS sandbox and the app's own biometric gate | Accepted trade-off to allow background sync |
| Multi-track installs on one device | Draft data could be reused against a different backend | Process control; technical guard deferred (ADR 0021) |
| Performance overhead | Small page-level AES cost | Acceptable at current data volumes |

## 7. Standards alignment

- DEFRA mobile and security standards: protect data at rest, encrypt in transit, no secrets in code.
- OWASP MASVS (STORAGE, CRYPTO): sensitive data encrypted, keys in the Keystore, no sensitive data in backups.
- UK Government Secure by Design.
- Native Android is an agreed architectural exception to DEFRA's "don't build native apps" guidance (ADR 0001).

## 8. References

- ADR 0006 - Catch-record draft persistence and at-rest encryption
- ADR 0010 - Draft migrations and active-draft uniqueness
- ADR 0021 - Local data separation per backend environment
- ADR 0028 - Server-to-device catch-record pull
- Code: `DatabaseModule.kt`, `CatchRecordPassphraseProvider.kt`, `core/security/KeystoreAesGcmCipher.kt`,
  `res/xml/backup_rules.xml`, `res/xml/data_extraction_rules.xml`, `res/xml/network_security_config.xml`