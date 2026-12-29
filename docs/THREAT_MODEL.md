# Akshar (अक्षर) - Security Architecture & Threat Model

> **Akshar (अक्षर)** - *"Your language. Your keyboard. Your privacy."*  
> An Input Method Editor (IME) observes nearly everything a user types across every application on their device. Akshar treats security and privacy as first-class engineering invariants, not marketing claims.

---

## Epistemic Status Legend

| Tag | Meaning |
| --- | --- |
| **[VERIFIED BASELINE]** | Directly confirmed by inspecting FlorisBoard commit `2a44855c` source code and `AndroidManifest.xml`. |
| **[VERIFIED GAP]** | A concrete security or privacy weakness observed in `2a44855c` that Akshar MUST remediate. |
| **[SECURITY REQUIREMENT]** | Mandatory architectural invariant, hardening fix, or verification gate for Akshar. |

---

## 1. Security Principles & Non-Negotiables

1. **Local-First, Offline-Capable Core**: All core typing (Bakaman, Romanized transliteration, Nepali/English suggestions, autocorrect, emoji, offline stickers, Nepali utilities) runs 100% on-device with zero network communication.
2. **Strict Edition Isolation**: The **Strict Offline Edition** (`offline` flavor) declares **zero `android.permission.INTERNET`** in its merged manifest - enforced by automated CI tests.
3. **Zero Surveillance / Zero Ads**: No analytics SDKs, no crash-telemetry uploaders, no advertising networks, and no silent keystroke collection.
4. **Fail-Closed in Sensitive Contexts**: Whenever the active input field is a password, PIN, OTP, or requests `IME_FLAG_NO_PERSONALIZED_LEARNING`, or when Incognito mode is enabled, Akshar suspends learning, clipboard history capture, suggestions, and any optional online features.
5. **Least Privilege & Just-In-Time (JIT) Permissions**: Optional sensors (microphone for voice, camera for future companion avatar) are never declared or requested until explicit, visible user action, and never run in the background.

---

## 2. Asset Inventory & Sensitivity Classification

| Asset | Storage / Lifecycle | Sensitivity | Primary Threats |
| --- | --- | --- | --- |
| **Live Keystrokes & Composing Buffer** | Volatile RAM inside `InputMethodService` | **CRITICAL** | Exfiltration via network, leakage into logcat/crash dumps, shoulder-surfing/UI residue |
| **Clipboard History (Text, Images, Videos)** | Local Room DB (`ClipboardHistoryDatabase`) + app-private media files (`ClipboardMediaProvider`) | **CRITICAL** | Capture of copied passwords/OTPs/2FA codes/bank numbers, persistence during Incognito mode, unauthorized cross-app URI access |
| **Personal Dictionary & On-Device Learned Choices** | Local Room DB (`floris_user_dictionary`) + app-private file of explicit choices (`no_backup/personalization/learned-v1.tsv`) | **HIGH** | Unintended cloud upload via Android Auto Backup, cross-user profiling, learning sensitive terms from password/incognito fields |
| **User Preferences & Backup Archives** | JetPref DataStore (`jetpref_datastore`) + user-triggered export ZIPs | **MEDIUM** | Exposure of custom layouts, theme paths, or optional user-provided API keys (if stored unencrypted) |
| **Imported `.flex` Extensions / Themes / Language Packs** | App-private files extracted from user-supplied ZIPs | **HIGH** | Zip-Slip path traversal, Zip-Bomb storage/RAM DoS, malicious JSON/Snygg parser crashes, spoofed/tampered community packs |
| **Optional Sensor Streams (Mic / Camera)** | Transient runtime buffers (Full Edition / Companion Activity) | **HIGH** | Background eavesdropping, undisclosed audio routing to third-party speech provider, unrequested frame retention |
| **Optional Online Queries (Translation / User-Key GIF)** | Transient HTTPS payload (Full Edition, off by default) | **MEDIUM–HIGH** | Leaking surrounding editor text instead of explicit selection, unencrypted transport, third-party query tracking |

---

## 3. Trust Boundaries & Data Flow Architecture

```mermaid
flowchart TB
    subgraph Device["User Android Device (Trusted Execution Boundary)"]
        HostApp["Host App Input Field<br/>(WhatsApp, Banking, Browser, etc.)"]
        SysClip["Android System Clipboard<br/>(ClipData + EXTRA_IS_SENSITIVE)"]
        ExtSrc["Untrusted External Input<br/>(.flex ZIP via ACTION_VIEW / ACTION_SEND<br/>Deep Links ui://akshar/)"]

        subgraph IME["Akshar IME Process (Privileged Keystroke Boundary)"]
            Service["AksharImeService<br/>(InputAttributes + Incognito Guard)"]
            Core["Nepali & English Local Engine<br/>(Bakaman, Transliteration, Trie/N-gram)"]
            ClipMgr["ClipboardManager<br/>(Sensitive & Incognito Gate)"]
            ExtMgr["ExtensionManager + Hardened ZipUtils<br/>(Schema & Bomb Guard)"]
            Storage[("App-Private Storage<br/>JetPref | Room DBs | Media<br/>Cloud Backup Excluded for Dict/Clip")]
        end

        subgraph Companion["Akshar Companion App Activity"]
            Settings["Settings / Privacy Dashboard / Licenses"]
            Avatar["Future Optional Camera Avatar<br/>(On-Device MediaPipe Only, JIT Camera)"]
        end
    end

    subgraph CloudBoundary["External / Optional Boundary (ABSENT in Strict Offline Edition)"]
        Speech["Installed SpeechRecognizer Service<br/>(Opt-in Voice Tap Only)"]
        OptNet["Optional Full-Edition HTTPS Providers<br/>(User-Key Translation / Opt-in Model Download)"]
    end

    HostApp <-->|"IPC: EditorInfo + InputConnection"| Service
    SysClip -->|"onPrimaryClipChanged()"| ClipMgr
    ExtSrc -->|"Untrusted Boundary - Validate Strictly"| ExtMgr
    Service --> Core
    Service <--> Storage
    ClipMgr <--> Storage
    ExtMgr --> Storage
    Service -.->|"Full Edition Opt-in Only: Explicit Tap"| Speech
    Service -.->|"Full Edition Opt-in Only: Selected Text Only"| OptNet
```

### Trust Boundary Summary
1. **Boundary B1 (Host App ↔ IME Service)**: Host apps pass `EditorInfo` (`inputType`, `imeOptions`). Akshar MUST never leak text from App A into App B via suggestions or unprotected clipboard previews, and MUST obey `IME_FLAG_NO_PERSONALIZED_LEARNING` and password input variations strictly.
2. **Boundary B2 (External Files / Intents ↔ Akshar App)**: `.flex` ZIP files and `ui://akshar/*` deep links originate from untrusted apps (browsers, messengers, file managers). All inputs crossing B2 are treated as hostile.
3. **Boundary B3 (App-Private Storage ↔ OS Backup / File Sharing)**: `ClipboardMediaProvider` and `FileProvider` expose scoped URIs only via temporary grants; sensitive databases MUST NOT cross into Android Cloud Auto Backup silently.
4. **Boundary B4 (Device ↔ Optional Network / Third-Party Services)**: Does **not exist** in the Strict Offline Edition. In the Full Edition, every crossing requires explicit user opt-in, clear privacy disclosure, TLS 1.3 / HTTPS enforcement, and strict payload minimization.

---

## 4. Verified Upstream Security Posture (`2a44855c`) **[VERIFIED BASELINE]**

Code inspection of FlorisBoard commit `2a44855c` confirms a strong privacy foundation:

| Control | Verified Baseline Implementation (`2a44855c`) | Status |
| --- | --- | --- |
| **Zero Network Permission** | `app/src/main/AndroidManifest.xml` requests ONLY `VIBRATE` and `POST_NOTIFICATIONS`. No `INTERNET` or `ACCESS_NETWORK_STATE`. | Verified Clean |
| **Zero Direct Network I/O** | No `OkHttp`, `Ktor`, `Retrofit`, `HttpURLConnection`, or socket code in the app. Coil 3.4.0 (`coil-compose`, `coil-gif`) is bundled **without** `coil-network-*` fetchers. | Verified Clean |
| **Provider Isolation** | `ClipboardMediaProvider` and `androidx.core.content.FileProvider` both set `android:exported="false"` and `android:grantUriPermissions="true"`. | Verified Clean |
| **Sensitive Clipboard Metadata** | `ClipboardItem` tracks `isSensitive` (`ClipDescription.EXTRA_IS_SENSITIVE`), supports masked UI display, lockscreen guard, and accelerated auto-expiry (`historyAutoCleanSensitiveAfter`). | Verified Present (see Gap #1 below) |
| **Incognito & No-Personalized-Learning** | Framework recognizes `EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING` and manual Incognito mode toggle. | Verified Partial (see Gap #1 below) |
| **Zip-Slip Canonical Prefix Check** | `ZipUtils.unzip()` verifies `canonicalDestinationFilePath.startsWith(canonicalDestinationDirPath + separator)` and caps path lengths. | Verified Partial (see Gap #2 below) |

---

## 5. Verified Security Gaps & Mandatory Remediations **[VERIFIED GAP]**

Auditing `2a44855c` exposed **7 concrete security/privacy gaps** that MUST be remediated on schedule before Akshar ships publicly.

### Gap 1: Clipboard Capture Active During Incognito Mode & Sensitive Fields **[VERIFIED GAP - P0]**
- **Evidence**: In [`ClipboardManager.kt`](../app/src/main/kotlin/dev/patrickgold/florisboard/ime/clipboard/ClipboardManager.kt) (`onPrimaryClipChanged()`, lines 167–213), incoming system clipboard events are converted to `ClipboardItem` and passed directly to `insertOrMoveBeginning(item)` whenever `prefs.clipboard.historyEnabled` is true. It does **not** check whether Akshar is currently in Incognito mode or whether the active editor field is a password / sensitive field.
- **Risk**: Users copying passwords, recovery phrases, or OTPs while in Incognito mode or inside password fields have those secrets persisted to the SQLite `ClipboardHistoryDatabase` on disk.
- **Mandatory Remediation (Phase 1 / Phase 3)**:
  1. In `onPrimaryClipChanged()`, check `isIncognitoActive()` and `isSensitiveEditorFocused()`. If either is true, **skip persisting** the clip to `ClipboardHistoryDatabase` completely (in-memory ephemeral primary clip only if needed, cleared on expiry/blur).
  2. Never persist `ClipDescription.EXTRA_IS_SENSITIVE == true` items to unencrypted long-term history (keep ephemeral in RAM with mandatory short TTL, default ≤ 60 seconds, masked in UI).
  3. Add unit + instrumentation regression tests proving zero rows are written to `ClipboardHistoryDatabase` under Incognito or password focus.

### Gap 2: Unsigned `.flex` Extension Imports & Zip-Bomb Exposure **[VERIFIED GAP - P0]**
- **Evidence**:
  - `AndroidManifest.xml` exposes `ACTION_VIEW` and `ACTION_SEND` on `FlorisAppActivity` for `application/vnd.florisboard.extension+zip` and `application/octet-stream`.
  - `ExtensionManager` extracts `.flex` archives via [`ZipUtils.kt`](../app/src/main/kotlin/dev/patrickgold/florisboard/lib/io/ZipUtils.kt) with **zero cryptographic signature or SHA-256 checksum verification**.
  - In `ZipUtils.copy()` (lines 165–174), the size guard checks `if (srcEntry.size > 100000000) return`, which trusts the **attacker-controlled ZIP central-directory header** (`srcEntry.size` can be spoofed or `-1`), enforces **no streaming byte counter**, enforces **no cumulative archive extracted-size cap**, enforces **no entry-count limit**, and silently `continue`s on Zip-Slip entries instead of aborting the entire malicious archive.
- **Risk**: A crafted 50 KB `.flex` archive can trigger a Zip-Bomb exhausting device storage/memory (DoS), or inject deceptive unverified layouts/keymaps (e.g., key-remapping spoofing).
- **Mandatory Remediation (Phase 1 / Phase 3)**:
  1. **Fail-Closed Zip-Slip**: Abort and delete temporary extraction directory immediately if ANY entry escapes `dstDir.canonicalPath` or contains symlink/traversal segments (`..`).
  2. **True Streaming Zip-Bomb Guard**: Count actual decompressed bytes read from `InputStream` - enforce hard limits (e.g., max `20 MB` per file, max `50 MB` cumulative total per `.flex`, max `500` entries, max `100:1` compression ratio). Abort and purge on violation.
  3. **Strict Data-Only Validation**: Reject any archive containing executable/binary extensions (`.dex`, `.jar`, `.apk`, `.so`, `.sh`, `.class`); validate JSON/Snygg schemas strictly before registering.
  4. **Integrity & User Consent**: Display archive SHA-256 fingerprint + source provenance warning dialog before importing third-party `.flex` files; evaluate Ed25519 signature verification for official Akshar language/sticker packs.

### Gap 3: Android Cloud Auto Backup & Device Transfer of Personal Dictionary **[REMEDIATED - P1]**
- **Prior Baseline Gap**: Upstream FlorisBoard included `<include domain="database" path="floris_user_dictionary"/>` in backup rules, and the earlier API 31+ `res/xml-v31/backup_rules.xml` still included `database/floris_user_dictionary` in `<device-transfer>`.
- **Current Implementation**:
  - [`AndroidManifest.xml`](../app/src/main/AndroidManifest.xml) splits `android:fullBackupContent="@xml/backup_rules"` (API 30 and below) and `android:dataExtractionRules="@xml/data_extraction_rules"` (API 31+).
  - Both [`app/src/main/res/xml/backup_rules.xml`](../app/src/main/res/xml/backup_rules.xml) and [`app/src/main/res/xml/data_extraction_rules.xml`](../app/src/main/res/xml/data_extraction_rules.xml) use strict allowlist rules containing only `root/jetpref_datastore` and `file/ime` across `<full-backup-content>`, `<cloud-backup>`, and `<device-transfer>`. No `database` domain entry is included anywhere, so `floris_user_dictionary`, any future personalization tables, and clipboard databases are excluded from both cloud backup and device-to-device transfer.
  - Automated JVM test [`BackupRulesXmlTest.kt`](../app/src/test/kotlin/dev/patrickgold/florisboard/app/BackupRulesXmlTest.kt) parses the manifest and both XML files to fail CI if any `database` domain or dictionary/personalization/clipboard path is introduced.
- **Remaining Future Work**: Provide explicit, user-initiated local encrypted backup/restore (AES-256-GCM with passphrase) for users who choose to migrate personal dictionaries manually.

### Gap 4: Exported Deep Links Expose Devtools Routes in Release Builds **[VERIFIED GAP - P1]**
- **Evidence**: `FlorisAppActivity` (`android:exported="true"`) accepts `BROWSABLE` deep links for `ui://akshar/` (rebranded from `ui://florisboard/` in Phase 0). In [`Routes.kt`](../app/src/main/kotlin/dev/patrickgold/florisboard/app/Routes.kt) (lines 204–220), `Routes.Devtools.Home` (`devtools`), `AndroidLocales` (`devtools/android/locales`), `AndroidSettings` (`devtools/android/settings`), and `ExportDebugLog` (`export-debug-log`) are all registered via `composableWithDeepLink`.
- **Risk**: Any webpage or third-party app can invoke `ui://akshar/export-debug-log` or `ui://akshar/devtools/...` on production devices, enabling UI-redress / social-engineering tricks to trigger debug log exports or expose internal diagnostics.
- **Mandatory Remediation (Phase 1)**:
  1. Remove `composableWithDeepLink` from all `Devtools.*` routes in non-debug builds (or disable `Devtools` deep-link registration completely unless `BuildConfig.DEBUG` is true).
  2. Restrict exported deep links to a minimal allowlist of safe user settings screens (e.g., `settings/home`, `settings/theme`, `settings/localization`).

### Gap 5: Crash Reports & Debug Logs Potential Keystroke/PII Leakage **[VERIFIED GAP - P1]**
- **Evidence**: `CrashDialogActivity` / `CrashUtility` and `flogDebug` provide local crash inspection and debug log export. If future NLP, transliteration, or editor modules log input tokens or exceptions containing raw `EditorContent`, keystrokes could end up in exported crash files.
- **Risk**: Accidental disclosure of private messages, passwords, or Nepali personal text when a user shares a bug report on GitHub.
- **Mandatory Remediation (Phase 1 / Ongoing)**:
  1. **Zero-Keystroke Logging Policy**: Never log raw keystrokes, `EditorContent`, composing strings, clipboard text, or user dictionary entries at any log level (`DEBUG`/`INFO`/`WARN`/`ERROR`). Log only metadata (codepoint lengths, layout IDs, latency in ms, error codes).
  2. **Sanitizer Pipeline**: Implement a centralized `CrashReportSanitizer` that scrubs file paths with user data, strips any `EditorContent`/`ClipData` strings from exception messages, and warns the user to review crash reports before sharing.
  3. **CI Lint Check**: Add a custom static check / regex lint rule flagging unsafe logging of `editorContent`, `composingText`, or `clipboardItem.text`.

### Gap 6: Sensitive Input Field Detection Matrix **[ENFORCED VIA `PersonalizationPrivacyGate` - P0]**
Using [`PersonalizationPrivacyGate.kt`](../app/src/main/kotlin/dev/patrickgold/florisboard/ime/nlp/PersonalizationPrivacyGate.kt), [`InputAttributes.kt`](../app/src/main/kotlin/dev/patrickgold/florisboard/ime/editor/InputAttributes.kt), and `EditorInfo` (`imeOptions`, `hintText`, `privateImeOptions`, `fieldName`, `label`), Akshar enforces the following deterministic matrix across every input session:

| Field Category / Android Flag | Local Learning (`canLearn`) | Personal Overlay in Suggestions (`canUsePersonalData`) | Clipboard History Capture | Word Suggestions & Autocorrect | Romanized Transliteration |
| --- | --- | --- | --- | --- | --- |
| Password fields (`PASSWORD`, `VISIBLE_PASSWORD`, `WEB_PASSWORD`, `TYPE_NUMBER_VARIATION_PASSWORD` PIN) | **OFF** | **OFF** (`overlay = null`) | **OFF** | **OFF** | **OFF** (direct script/ASCII or numeric pad) |
| Effective **Incognito Mode** (`FORCE_ON`, or `DYNAMIC_ON_OFF` with `IME_FLAG_NO_PERSONALIZED_LEARNING` or user toggle) | **OFF** | **OFF** (`overlay = null`) | **OFF** | Static dictionary only | Allowed (stateless, static only) |
| Conservative **OTP / PIN / payment hints** (`otp`, `one-time`, `verification code`, `passcode`, `pin`, `cvv`, `cvc`, `card number`, `credit/debit card`, `expiry`, `iban`, `routing/account number`, `ओटीपी`, `पिन`) | **OFF** | **OFF** (`overlay = null`) | User setting / host flags | Static dictionary only | Allowed (stateless, static only) |
| `IME_FLAG_NO_PERSONALIZED_LEARNING` with `IncognitoMode.FORCE_OFF` | **OFF** | Allowed (user chose Forced Off) | **OFF** | Static + personal overlay (read-only) | Allowed (read-only) |
| Structured & raw fields (`EMAIL_ADDRESS`, `WEB_EMAIL_ADDRESS`, `URI`, `NUMBER`, `PHONE`, `DATETIME`, `TYPE_NULL`) | **OFF** | Allowed (keeps manual shortcuts working) | User setting | Auto-commit **OFF** | Bypassed in email/non-text; no auto-commit in URI |
| Normal text (`NORMAL`, `SHORT_MESSAGE`, `LONG_MESSAGE`, `FILTER`, `WEB_EDIT_TEXT`) | Allowed (subject to user toggles) | Allowed (subject to user toggles) | User setting (respects `EXTRA_IS_SENSITIVE`) | Enabled (local) | Enabled (when Romanized active) |

Note: Plain-text fields with neither restrictive Android flags nor recognizable OTP/PIN/payment hints cannot be distinguished from ordinary prose with 100% certainty; `:core:nepali-linguistics` provides `SensitiveTokenFilter` as defense-in-depth for token-level filtering in future persistent learning.

**On-device neural transliteration in private sessions (every edition from v0.9.0-alpha.1, on by default, the user can switch it off).** The transliteration model runs on the device, needs no network and stores nothing, so it is "stateless, static only" in the sense of the matrix above. It runs in incognito and no-learning fields without storing anything, and never in password fields. With the `NeuralPrimaryCoordinator` of `:core:nepali-linguistics` the rules are:

| Session | Neural model asked | Result memory (in RAM) | Personal data / learning | Logging of input |
| --- | --- | --- | --- | --- |
| Password fields (`isSensitiveField = true`) | **Never** | Not read, not written | **OFF** | None |
| Incognito / no-learning sessions (`isPrivateSession = true`) | Yes | **Not read, not written** | **OFF** (nothing is learned; the caller passes `overlay = null`) | None |
| Normal text | Yes | Bounded, in RAM only, never written to disk | As the user's settings allow | None |

The model keeps the scores of one word only while that word is ranked (`StepRuntimeNeuralEngine` drops them at the end of every call). The platform must call `NeuralPrimaryCoordinator.endSession()` when an input session ends: it stops work in flight, clears the result memory and empties the lexicon's in-RAM table of word analyses (which holds the candidate words of the session), so nothing derived from the text of one session is kept for the next. This holds in the core by itself: the result memory belongs to one session, and a request that is still running when the session ends cannot store its row or leave analyses behind, whether or not the platform cancelled it. The same table is filled by the rule engine with the model off; `NepaliCoreLexicon.clearRecognitionCache()` empties it without the coordinator, for the lexicon it is called on and every lexicon that one was made from. No result memory is ever persisted. See [`architecture/NEURAL_PRIMARY_RANKING.md`](architecture/NEURAL_PRIMARY_RANKING.md).

The Android keyboard uses this coordinator for Romanized typing when neural transliteration is switched on, and keeps to these rules as follows. A password, e-mail or non-text field gets no suggestion row at all, so the coordinator is not even asked there. `NlpManager.onInputSessionEnded` (field left, keyboard hidden, incognito switched) reaches `NeuralPrimaryCoordinator.endSession()` through `NeuralTransliterationController.endSession`, and a row that a running request stores while the session ends is cleared again before that request returns. The same call empties the lexicon's in-memory table of word analyses first, in every edition and whatever the neural setting is (`AksharLinguisticsStore.endInputSession()`), because the rule-based engine fills that table as well; it is emptied once more when the last suggestion job of the ended session has finished. The one place where typed words can be written is the developer diagnostics log: off by default, local, never written in a private session or a password field, exported only by the user's own action. The only file the model path writes by itself is the start guard (`noBackupFilesDir/neural/neural-transliteration-start-guard`): four numbers (a format number, the app version code, a count of model starts that did not finish, one flag), no input, not backed up; it lets the keyboard stop loading a model whose start ended the process twice in a row. See section 7 of [`architecture/NEURAL_TRANSLITERATION_RUNTIME.md`](architecture/NEURAL_TRANSLITERATION_RUNTIME.md).

### Gap 7: Optional Network, Sensor & Edition Isolation Boundaries **[SECURITY REQUIREMENT - P1]**
1. **Strict Offline Edition (`offline` flavor)**:
   - Zero `INTERNET`, `ACCESS_NETWORK_STATE`, `RECORD_AUDIO`, or `CAMERA` permissions in merged `AndroidManifest.xml` (unless microphone is explicitly separated; default Strict Offline omits `INTERNET` completely and delegates voice to external system voice IME if user invokes it).
   - Verified automatically in CI via merged-manifest assertion test, and on every built APK against the exact permission table `scripts/ci/permission_matrix.json` (`scripts/ci/permission_matrix.py`: a permission that is missing or extra fails the build; the same check runs in the release and Play bundle workflows).
   - From v0.9.0-alpha.1 it contains an inference runtime (ONNX Runtime, a prebuilt library from Maven Central, ARM ABIs only) and the TransliterationLM model files. They run Romanized transliteration on the device and nothing else; no permission was added for them, and the network stays unreachable.
2. **Microphone (Voice Typing - Full Edition / Optional)**:
   - `RECORD_AUDIO` requested strictly Just-In-Time (JIT) when the user explicitly taps the microphone button.
   - Visible active-recording indicator displayed in the keyboard strip; audio capture stops immediately on keyboard hide, focus loss, or screen lock.
   - Clear one-time privacy notice before first use explaining whether audio is sent to Android's installed `SpeechRecognizer` (e.g., Google Speech Services) or processed on-device.
3. **Camera (Future Animated Avatar - Companion Activity Only)**:
   - **Never** accessed from `InputMethodService`. Launched strictly inside a visible companion Activity upon explicit user tap, with JIT `CAMERA` permission.
   - Processed 100% on-device via Apache-2.0 MediaPipe Face Landmarker; zero raw frames saved to disk or transmitted over the network.
4. **Optional Translation & GIF Providers (Full Edition Only, Off by Default)**:
   - Must be explicitly enabled in Settings with clear per-feature privacy disclosure.
   - **Payload Minimization**: Translation transmits **ONLY** the text explicitly selected or typed into the dedicated translation input box - **NEVER** surrounding text from `InputConnection.getTextBeforeCursor()` / `getTextAfterCursor()`.
   - **Transport Security**: HTTPS / TLS 1.2+ only (`android:usesCleartextTraffic="false"` in `network_security_config.xml`, with optional explicit user exception ONLY for user-configured local LAN self-hosted LibreTranslate endpoints if supported).
   - **Credential Protection**: Any user-provided API key (e.g., personal Google Cloud Translation or GIPHY key) is stored using Android Keystore-backed encryption, never logged, and excluded from unencrypted backups.

---

## 6. STRIDE Threat Matrix

| STRIDE Category | Concrete Threat Scenario | Impact | Mitigation in Akshar | Target Gate |
| --- | --- | --- | --- | --- |
| **Spoofing** | Malicious `.flex` layout silently swaps keys or injects spoofed banking prompts | High | Data-only schema validation, SHA-256 fingerprint display, untrusted-source warning dialog, no executable code in `.flex` | Phase 1 / 3 |
| **Tampering** | Crafted `.flex` archive uses `../` traversal (Zip-Slip) to overwrite app preferences or dictionaries | Critical | Fail-closed canonical path validation in `ZipUtils.unzip()` + abort & purge temp dir on first invalid entry | Phase 1 |
| **Repudiation** | User unsure whether Akshar sent typed text or audio off-device | Medium | Transparent Privacy Dashboard showing Offline Edition status, zero-network proof, per-feature opt-in audit, and open-source reproducible builds | Phase 2 / 4 |
| **Information Disclosure** | Passwords/OTPs copied in Incognito or password field saved to `ClipboardHistoryDatabase`; personal dictionary uploaded via Android Auto Backup; keystrokes in crash logs | Critical | Suppress clipboard DB persistence in Incognito & sensitive fields (Gap 1); exclude personal dictionary & clipboard DB from cloud backup (Gap 3); zero-keystroke logging + `CrashReportSanitizer` (Gap 5) | Phase 1 |
| **Denial of Service** | 10 KB `.flex` Zip-Bomb expands to multi-GB, crashing IME and locking user out of typing | High | Streaming byte-count cap (20 MB/file, 50 MB total), entry-count cap (500), compression-ratio cap (100:1), graceful fallback to built-in default layout | Phase 1 |
| **Elevation of Privilege** | External webpage triggers `ui://akshar/export-debug-log` or `devtools/*` on exported `FlorisAppActivity` | Medium | Strip `Devtools` deep links in release builds (Gap 4); keep all `ContentProvider`s `exported="false"` | Phase 1 |

---

## 7. Security Verification & Incident Response **[SECURITY REQUIREMENT]**

### Automated Security Regression Gates (CI)
1. **Merged-Manifest Permission Gate**: Fails build if `offline` flavor merged manifest contains `android.permission.INTERNET`, `ACCESS_NETWORK_STATE`, `CAMERA`, or unapproved permissions.
2. **Sensitive-Field & Incognito Unit Suite**: Automated Kotest verification of `InputAttributes` matrix and `ClipboardManager` suppression.
3. **Zip-Slip & Zip-Bomb Unit Suite**: Adversarial test archives (`../evil`, spoofed `entry.size = 10` expanding to 50 MB, 1,000-entry archive) verified to throw and leave zero residual files.
4. **Backup Rules Verification**: Unit/XML lint test (`BackupRulesXmlTest`) confirming `floris_user_dictionary`, personalization paths, and clipboard databases are absent from `<full-backup-content>`, `<cloud-backup>`, and `<device-transfer>` rules.
5. **Release Deep-Link Verification**: Test confirming `devtools/*` routes are not deep-linkable in release configuration.

### Vulnerability Disclosure
- Security advisories and responsible disclosure instructions are maintained in [`SECURITY.md`](../SECURITY.md) and via GitHub Security Advisories at `https://github.com/Rajsitaula/akshar/security` (see also [`PRIVACY.md`](../PRIVACY.md)).
- Security fixes affecting keystroke confidentiality or clipboard leakage receive P0 hotfix priority ahead of feature work.
