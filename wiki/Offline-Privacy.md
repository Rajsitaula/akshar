🌐 **Language:** **English** | [नेपाली](Offline-Privacy-ne)

# Offline-First Architecture & Privacy Guarantees

**Your language. Your keyboard. Your privacy.**

A keyboard sees almost everything you type - messages, searches, notes, and sensitive forms. Akshar treats keyboard software as **security-sensitive infrastructure**, anchored by verifiable, technical privacy guarantees rather than marketing promises.

Read the formal policy in [`PRIVACY.md`](https://github.com/Rajsitaula/akshar/blob/main/PRIVACY.md) and threat model in [`docs/THREAT_MODEL.md`](https://github.com/Rajsitaula/akshar/blob/main/docs/THREAT_MODEL.md).

---

## Non-Negotiable Privacy Commitments

Akshar **never** silently collects, logs, or uploads:

- Keystrokes or typed sentences
- Passwords, PINs, OTPs, or financial credentials
- Clipboard contents or clipboard history
- Personal dictionary entries or rejection-learning state
- Private messages, contact lists, or sensitive input-field contents
- Advertising identifiers, analytics telemetry, or background usage profiling

Akshar requires **no mandatory accounts**, displays **zero advertisements**, sends **zero promotional notifications**, and **never sells, rents, or shares user data**.

---

## Android Permissions Matrix (Verified From Manifests)

<!-- AKSHAR:GENERATED:START id="permissions-matrix" -->
| Android Permission | Strict Offline Edition (`offline`) | Offline Complete Edition (`voice`) | Full Edition (`full`) | Purpose |
| :--- | :--- | :--- | :--- | :--- |
| `android.permission.INTERNET` | **Not declared (CI-verified)** | **Not declared** | **Not declared** | Network / internet access |
| `android.permission.POST_NOTIFICATIONS` | Declared | Declared | Declared | Android 13+ system notifications (e.g., crash diagnostics dialog) |
| `android.permission.RECORD_AUDIO` | **Not declared (CI-verified)** | Declared | Declared | In-IME voice typing microphone input, only after a tap on the microphone key (blocked in password fields) |
| `android.permission.VIBRATE` | Declared | Declared | Declared | Optional haptic feedback on keypress |

*Sources: [`app/src/main/AndroidManifest.xml`](https://github.com/Rajsitaula/akshar/blob/main/app/src/main/AndroidManifest.xml) (base/offline), [`app/src/voice/AndroidManifest.xml`](https://github.com/Rajsitaula/akshar/blob/main/app/src/voice/AndroidManifest.xml) (Offline Complete edition overlay; `voice` is its build name) and [`app/src/full/AndroidManifest.xml`](https://github.com/Rajsitaula/akshar/blob/main/app/src/full/AndroidManifest.xml) (full edition overlay); enforced in [`Akshar CI`](https://github.com/Rajsitaula/akshar/blob/main/.github/workflows/android.yml).*
<!-- AKSHAR:GENERATED:END id="permissions-matrix" -->

---

## How Strict Offline Is Enforced & How You Can Verify It

### 1. Automated CI Enforcement
Every pull request, `main` push, and GitHub Release runs automated checks in [`android.yml`](https://github.com/Rajsitaula/akshar/blob/main/.github/workflows/android.yml) and [`release.yml`](https://github.com/Rajsitaula/akshar/blob/main/.github/workflows/release.yml) that inspect the **final merged manifest** (`app/build/intermediates/merged_manifests/offlineDebug/AndroidManifest.xml`) - catching even transitive permissions pulled in by libraries. If `android.permission.INTERNET` or `android.permission.RECORD_AUDIO` appears, the build fails immediately.

### 2. Independent Verification on Any Downloaded APK
You don't have to take our word for it - verify the downloaded APK yourself using Android SDK's `aapt2` or `apkanalyzer`:

```bash
# Using Android Build Tools aapt2:
aapt2 dump permissions akshar-<version>-offline-debug.apk

# Or using Android Studio's apkanalyzer:
apkanalyzer manifest permissions akshar-<version>-offline-debug.apk
```
In the Strict Offline Edition, neither `android.permission.INTERNET` nor `android.permission.RECORD_AUDIO` will appear.

---

## Sensitive-Field, Clipboard & Local Storage Hardening

All keyboard data stays inside Android's private application sandbox:

1. **Clipboard Privacy Hardening:**
   - Optional local Room clipboard history can be turned off or cleared anytime in **Settings → Clipboard**.
   - Clipboard persistence, media URI cloning, and smartbar clipboard suggestions are **automatically suppressed** in:
     - **Incognito Mode**
     - Apps setting `IME_FLAG_NO_PERSONALIZED_LEARNING`
     - **Password and PIN fields** (`PASSWORD`, `VISIBLE_PASSWORD`, `WEB_PASSWORD`)
     - Clips marked with **`EXTRA_IS_SENSITIVE`** (supported across API 26–32 compatibility keys and API 33+ native API)
   - Nepali numeral and Preeti converters never read sensitive clipboard entries.
2. **Personal Dictionary Excluded From Cloud Backups & Device Transfer:**
   - Local personal dictionary entries and text-expansion shortcuts (`floris_user_dictionary`) are explicitly excluded from Android cloud backup and device-to-device transfer in [`app/src/main/res/xml/backup_rules.xml`](https://github.com/Rajsitaula/akshar/blob/main/app/src/main/res/xml/backup_rules.xml) and [`app/src/main/res/xml/data_extraction_rules.xml`](https://github.com/Rajsitaula/akshar/blob/main/app/src/main/res/xml/data_extraction_rules.xml).
   - Personal dictionary words and overlay data are suppressed from suggestions, spell-checking, and swipe typing in password/PIN fields, effective Incognito sessions, and fields carrying OTP/PIN/payment hints, while static transliteration and bundled dictionaries continue working.
   - Local session learning, suggestion blocking, and emoji usage history are disabled in private, sensitive, and structured/raw fields, and whenever an app sets `IME_FLAG_NO_PERSONALIZED_LEARNING` (even if Incognito mode is set to Forced Off).
3. **Hardened Extension/Theme Imports (`ZipUtils`):**
   - Importing `.flex` themes or extensions enforces strict Zip-Slip path traversal checks and streamed Zip-Bomb limits (`MAX_ENTRIES`, `MAX_ENTRY_BYTES`, `MAX_TOTAL_UNCOMPRESSED_BYTES`, `MAX_READ_FILE_BYTES`).
4. **Release Build Debug-Tool Guard:**
   - All developer diagnostic routes (`ui://akshar/devtools`, `ui://akshar/export-debug-log`) and overlays are strictly gated behind `BuildConfig.DEBUG`.
5. **Local Crash Dialogs Only:**
   - If a crash occurs, a local dialog lets **you** inspect the stack trace first before deciding whether to copy or share it - nothing is ever uploaded automatically.

---

## Voice Typing Privacy Boundary (Offline Complete and Full Editions)

- **Strict Offline Edition:** Does not declare `RECORD_AUDIO` and contains no speech model, so it cannot open the microphone. Opening Voice Typing explains the strict-offline guarantee and offers a handoff to your device's system voice IME if installed. It does contain an inference runtime (ONNX Runtime) and a transliteration model for neural Romanized Nepali; they work on the letters you type, on the device, and have no network code.
- **Offline Complete Edition** (build name `voice`; called Offline Voice while it was being developed): Declares `RECORD_AUDIO` and no `INTERNET`. Nepali layouts (including Romanized Nepali) use the bundled Shrota Tiny v9 model on the phone, and English layouts use Android's built-in on-device speech recognizer (Android 12+, with zero silent fallback to cloud speech). Audio is never saved, and the app has no network permission.
- **Full Edition:** Everything in Offline Complete, plus optional Android system speech recognition fallback requiring explicit one-time user consent (and optional Android speech for Nepali). That fallback service is a separate app subject to its provider's policy and may use the network.
- In both editions with a microphone, recording starts **only** after you tap the microphone key, stops when you close the panel, and is refused in password, PIN and payment fields. The full description is in [`PRIVACY.md`](https://github.com/Rajsitaula/akshar/blob/main/PRIVACY.md).

---

## Ethical Community Contributions (Akshar Lab)

Akshar improves its open Nepali dictionaries through **transparent, voluntary community contributions** - never hidden keyboard telemetry:

- On the public **[Akshar Lab](Akshar-Lab)** website, every submission is explicitly initiated by the user with informed `CC0-1.0` consent, automated PII screening (rejecting emails, phone numbers, card numbers, and secrets), Cloudflare Turnstile + rate limiting, and human moderation before entering **[Akshar Corpus](Akshar-Corpus)**.
- If a future Full-edition build adds an optional user-triggered button to suggest a missing Nepali word, [`PRIVACY.md`](https://github.com/Rajsitaula/akshar/blob/main/PRIVACY.md) mandates six hard gates: show the exact text, let you edit/remove anything, explain public `CC0-1.0` usage, require explicit per-submission consent, block password/Incognito/sensitive fields, and apply PII checks + human moderation.

---

## Reporting a Privacy or Security Issue

Please report potential security or privacy vulnerabilities privately via **[GitHub Security Advisories](https://github.com/Rajsitaula/akshar/security/advisories/new)** (never in public issues). See **[Security](Security)** for scope and response targets.
