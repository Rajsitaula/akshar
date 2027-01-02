🌐 **Language:** **English** | [नेपाली](Installation-ne)

# Installing Akshar (अक्षर)

Akshar Keyboard is distributed through **Google Play Closed Testing** (Offline Complete Edition from `v0.9.0-alpha.1` on; Strict Offline Edition before that) and as **permanently signed Android Alpha APKs** of all three editions directly through GitHub Releases (no Google account or login required).

> [!NOTE]
> **Alpha Software Notice:** Akshar is in active early development and is **not yet production-ready**. Starting with `v0.7.0-alpha.1`, release builds use the official package ID `org.projectakshar.keyboard` (installing cleanly side-by-side with Gboard, Hamro Keyboard, and FlorisBoard). Local developer debug builds use `org.projectakshar.keyboard.debug`.

---

## System Requirements

| Platform | Requirement / Status |
| :--- | :--- |
| **Android** | Android 8.0 Oreo or newer (`minSdk = 26`, `targetSdk = 36`) |
| **Package ID (Signed Release & Google Play)** | `org.projectakshar.keyboard` *(coexists cleanly with Gboard and FlorisBoard)* |
| **Package ID (Local Dev Debug)** | `org.projectakshar.keyboard.debug` |
| **Google Play** | **Active Closed Testing** (`org.projectakshar.keyboard`; Offline Complete Edition from `v0.9.0-alpha.1` on, Strict Offline Edition up to `v0.8.0-alpha.1`) - see steps below |
| **F-Droid (Self-Hosted &amp; Official)** | **Self-Hosted Akshar F-Droid Repo** automated on GitHub Pages (`https://rajsitaula.github.io/akshar/fdroid/repo`, QR &amp; setup at `projectakshar.org/download#fdroid`); **Official F-Droid.org** pure-FOSS recipe prepared (pending compliance check &amp; owner approval) - see [`docs/FDROID.md`](https://github.com/Rajsitaula/akshar/blob/main/docs/FDROID.md) |
| **iOS** | **Early prototype** - not on the App Store or TestFlight yet; developers can build the app and keyboard from source in Xcode ([iOS Development](iOS-Development)) |

---

## Option 1: Install via Google Play Closed Testing (Offline Complete Edition)

From `v0.9.0-alpha.1` on, Google Play distributes Akshar's **Offline Complete Edition** (`org.projectakshar.keyboard`, zero `INTERNET` permission; `RECORD_AUDIO` for on-device Shrota Nepali and Android on-device English voice typing after you tap the microphone key, with zero cloud fallback). Play builds up to `v0.8.0-alpha.1` were the Strict Offline Edition. The Play update is uploaded by the maintainer after the GitHub release, so it can reach testers later than the direct APKs. If you want no microphone permission at all, install the Strict Offline APK from GitHub Releases or from the Akshar F-Droid repository instead.

1. **Fill out the tester signup form first:** https://forms.gle/YvtEwjhJ9dVjb53t5
2. **Wait briefly** while the maintainer adds your email address to the Google Play tester allowlist.
3. **Opt in to testing (Join Testing):** https://play.google.com/apps/testing/org.projectakshar.keyboard
4. **Download Akshar Keyboard from Google Play Store:** https://play.google.com/store/apps/details?id=org.projectakshar.keyboard *(Note: Google Play returns "Not Found" until Steps 1-3 are completed.)*

> [!IMPORTANT]
> **Use the same Google account** for both the signup form and Google Play Store. Google Play Closed Testing is completely optional; if you prefer zero account or form submission, download a signed APK directly from GitHub Releases below. Your form email is used solely for Play Console tester allowlisting and is never accessed by the offline keyboard app.

---

## Choosing Your Edition: Strict Offline, Offline Complete or Full

Akshar builds three Android flavors from the same open-source codebase ([ADR-0004](https://github.com/Rajsitaula/akshar/blob/main/docs/adr/0004-distribution-variants-offline-vs-full.md) describes the first two; Offline Complete was added in `v0.9.0-alpha.1` and was called Offline Voice while it was being developed, and its build name is still `voice`). All three share one app ID and one signing key.

| Comparison | Strict Offline Edition (`offline`) | Offline Complete Edition (`voice`) | Full Edition (`full`) |
| :--- | :--- | :--- | :--- |
| **`INTERNET` permission** | **ABSENT** *(CI-verified on merged manifest)* | **ABSENT** *(CI-verified on merged manifest)* | **ABSENT today** *(reserved strictly for future opt-in connected features)* |
| **`RECORD_AUDIO` permission** | **ABSENT** *(CI-verified on merged manifest)* | **Declared** *(runtime prompt; used for voice typing only)* | **Declared** *(runtime prompt; used for voice typing only)* |
| **Core Nepali & English Typing** | 100% Offline | 100% Offline | 100% Offline |
| **Bakaman, Romanized, Alphabet, QWERTY** | Included | Included | Included |
| **Dictionaries, Predictions, Personal Dictionary** | Included (100% Offline) | Included (100% Offline) | Included (100% Offline) |
| **Handwriting, Text Editing, BS Date, Preeti Tools** | Included (100% Offline) | Included (100% Offline) | Included (100% Offline) |
| **Neural Romanized Nepali Transliteration** *(experimental, on by default)* | Included: ONNX Runtime and a transliteration model run on the device | Included | Included |
| **Emoji Studio** *(experimental)* | Included | Included | Included |
| **On-Device Nepali Voice Typing** *(experimental, bundled Shrota model)* | Not included *(no speech model; the app cannot open the microphone)* | Included *(all Nepali layouts incl. Romanized; explicit tap-to-speak; blocked in password fields)* | Included *(explicit tap-to-speak; blocked in password fields)* |
| **On-Device English Voice Typing** *(Android built-in on-device recognizer, API 31+)* | Not included | Included *(English layouts only; zero cloud fallback)* | Included |
| **Consented Android System Speech Fallback** *(optional cloud-capable default service)* | Not included | Not included | Included *(explicit one-time user consent required)* |
| **Ads, Telemetry, Accounts** | **Zero** | **Zero** | **Zero** |
| **Where to Get It** | GitHub Releases, Akshar F-Droid repository | GitHub Releases, Google Play Closed Testing | GitHub Releases |

> [!TIP]
> **Which should I pick?** Choose the **Strict Offline Edition** if you want manifest proof that the keyboard can never access the internet or the microphone. Choose the **Offline Complete Edition** if you want on-device Nepali (Shrota) and English (Android on-device) voice typing with zero cloud fallback. Choose the **Full Edition** if you also want optional consented Android system speech fallback. Core typing is 100% offline in all three editions.

> [!NOTE]
> Physical-device profiling for `v0.9.0-alpha.7` by the project is still pending. Voice typing, neural transliteration and Emoji Studio remain experimental.

---

## Verified Releases & Direct Downloads

<!-- AKSHAR:GENERATED:START id="installation-releases" -->
- **Minimum Android Version:** Android 8.0+ (`minSdk` `26`) · Current repository version: `0.9.0-alpha.7` *(Early Alpha - not yet production-ready)*.
- **Official Releases Page:** [GitHub Releases](https://github.com/Rajsitaula/akshar/releases) · Release workflow: [`.github/workflows/release.yml`](https://github.com/Rajsitaula/akshar/blob/main/.github/workflows/release.yml).

| Tag | Channel | Release Notes (Repository) | Releases Index |
| :--- | :--- | :--- | :--- |
| `v0.9.0-alpha.7` | Pre-Release | [`v0.9.0-alpha.7.md`](https://github.com/Rajsitaula/akshar/blob/main/.github/release-notes/v0.9.0-alpha.7.md) | [GitHub Releases](https://github.com/Rajsitaula/akshar/releases) |
| `v0.9.0-alpha.5` | Pre-Release | [`v0.9.0-alpha.5.md`](https://github.com/Rajsitaula/akshar/blob/main/.github/release-notes/v0.9.0-alpha.5.md) | [GitHub Releases](https://github.com/Rajsitaula/akshar/releases) |
| `v0.9.0-alpha.4` | Pre-Release | [`v0.9.0-alpha.4.md`](https://github.com/Rajsitaula/akshar/blob/main/.github/release-notes/v0.9.0-alpha.4.md) | [GitHub Releases](https://github.com/Rajsitaula/akshar/releases) |
| `v0.9.0-alpha.3` | Pre-Release | [`v0.9.0-alpha.3.md`](https://github.com/Rajsitaula/akshar/blob/main/.github/release-notes/v0.9.0-alpha.3.md) | [GitHub Releases](https://github.com/Rajsitaula/akshar/releases) |
| `v0.9.0-alpha.2` | Pre-Release | [`v0.9.0-alpha.2.md`](https://github.com/Rajsitaula/akshar/blob/main/.github/release-notes/v0.9.0-alpha.2.md) | [GitHub Releases](https://github.com/Rajsitaula/akshar/releases) |
| `v0.9.0-alpha.1` | Pre-Release | [`v0.9.0-alpha.1.md`](https://github.com/Rajsitaula/akshar/blob/main/.github/release-notes/v0.9.0-alpha.1.md) | [GitHub Releases](https://github.com/Rajsitaula/akshar/releases) |
| `v0.8.0-alpha.1` | Pre-Release | [`v0.8.0-alpha.1.md`](https://github.com/Rajsitaula/akshar/blob/main/.github/release-notes/v0.8.0-alpha.1.md) | [GitHub Releases](https://github.com/Rajsitaula/akshar/releases) |
| `v0.7.1-alpha.1` | Pre-Release | [`v0.7.1-alpha.1.md`](https://github.com/Rajsitaula/akshar/blob/main/.github/release-notes/v0.7.1-alpha.1.md) | [GitHub Releases](https://github.com/Rajsitaula/akshar/releases) |
| `v0.7.0-alpha.1` | Pre-Release | [`v0.7.0-alpha.1.md`](https://github.com/Rajsitaula/akshar/blob/main/.github/release-notes/v0.7.0-alpha.1.md) | [GitHub Releases](https://github.com/Rajsitaula/akshar/releases) |
| `v0.6.0-alpha.1` | Pre-Release | [`v0.6.0-alpha.1.md`](https://github.com/Rajsitaula/akshar/blob/main/.github/release-notes/v0.6.0-alpha.1.md) | [GitHub Releases](https://github.com/Rajsitaula/akshar/releases) |
| `v0.5.0-alpha.1` | Pre-Release | [`v0.5.0-alpha.1.md`](https://github.com/Rajsitaula/akshar/blob/main/.github/release-notes/v0.5.0-alpha.1.md) | [GitHub Releases](https://github.com/Rajsitaula/akshar/releases) |
| `v0.4.0-alpha.1` | Pre-Release | [`v0.4.0-alpha.1.md`](https://github.com/Rajsitaula/akshar/blob/main/.github/release-notes/v0.4.0-alpha.1.md) | [GitHub Releases](https://github.com/Rajsitaula/akshar/releases) |
| `v0.3.0-alpha.1` | Pre-Release | [`v0.3.0-alpha.1.md`](https://github.com/Rajsitaula/akshar/blob/main/.github/release-notes/v0.3.0-alpha.1.md) | [GitHub Releases](https://github.com/Rajsitaula/akshar/releases) |
| `v0.2.0-alpha.1` | Pre-Release | [`v0.2.0-alpha.1.md`](https://github.com/Rajsitaula/akshar/blob/main/.github/release-notes/v0.2.0-alpha.1.md) | [GitHub Releases](https://github.com/Rajsitaula/akshar/releases) |
| `v0.1.0-alpha.1` | Pre-Release | [`v0.1.0-alpha.1.md`](https://github.com/Rajsitaula/akshar/blob/main/.github/release-notes/v0.1.0-alpha.1.md) | [GitHub Releases](https://github.com/Rajsitaula/akshar/releases) |

*Verify APK checksums with `sha256sum -c SHA256SUMS.txt` after downloading from [GitHub Releases](https://github.com/Rajsitaula/akshar/releases).*
<!-- AKSHAR:GENERATED:END id="installation-releases" -->

---

## How to Install the APK on Android

### Option A: Direct Install on Your Phone
1. Download the **Strict Offline**, **Offline Complete** or **Full** `.apk` file from the release page linked above on your Android phone.
2. Open the downloaded `.apk` from your browser downloads or file manager.
3. If Android asks for permission to install apps from your browser/file manager, allow **Install unknown apps** for that browser/file manager (you can turn it back off after installing).
4. Tap **Install**.
5. Open **Akshar (अक्षर)** and follow the onboarding steps in **[Getting Started](Getting-Started)**.

### Option B: Install via `adb` (Computer to Phone)
If you use Android Developer Tools:

```bash
adb install -r akshar-v0.9.0-alpha.1-offline.apk
```

---

## Verifying APK Integrity (`SHA256SUMS.txt`)

Before installing, you can verify that your downloaded APK matches the official GitHub Release checksum:

### On Linux or macOS
```bash
# Download both the APK and SHA256SUMS.txt into the same folder, then run:
sha256sum -c --ignore-missing SHA256SUMS.txt
# macOS alternative:
shasum -a 256 -c --ignore-missing SHA256SUMS.txt
```

### On Windows (PowerShell)
```powershell
Get-FileHash .\akshar-v0.9.0-alpha.1-offline.apk -Algorithm SHA256
Get-Content .\SHA256SUMS.txt
```
Confirm that the SHA-256 hex digest matches byte-for-byte.

---

## Upgrading or Switching Editions

- **Upgrading within the `org.projectakshar.keyboard` series (`v0.7.0-alpha.1`+):** GitHub Release APKs, Obtainium, and Akshar's self-hosted F-Droid repository share the exact same Akshar release signing key (`SIGNING_CERT_SHA256.txt`) for seamless in-place upgrades. Google Play Closed Testing uses Google Play App Signing, and official F-Droid.org source builds use F-Droid's signing key unless Reproducible Builds matches - back up (**Settings -> Other -> Back up & Restore**), uninstall, and reinstall when switching between different signers. See the full Signing Compatibility Matrix in [`docs/FDROID.md`](https://github.com/Rajsitaula/akshar/blob/main/docs/FDROID.md).
- **Upgrading from older `v0.1`-`v0.6` builds (`org.akshar.keyboard.debug`):** This is a clean one-time install under the official `org.projectakshar.keyboard` package ID.
- **Switching between Strict Offline, Offline Complete and Full:** the three editions share one app ID and one signing key, so one installs over another. Uninstall `org.projectakshar.keyboard` first if you want a clean permission reset (especially when moving from `full` or `voice` down to `offline`), then install the desired edition.
- **File names:** from `v0.9.0-alpha.1` the APKs are named `akshar-<tag>-offline.apk`, `akshar-<tag>-offline-complete.apk` and `akshar-<tag>-full.apk`. Releases up to `v0.8.0-alpha.1` used `akshar-<tag>-offline-release.apk` and `akshar-<tag>-full-release.apk`.
- **Want the latest `main` features before a tagged release?** Developers can compile directly from source - see **[Build From Source](Build-From-Source)** or inspect CI build artifacts on [Akshar CI](https://github.com/Rajsitaula/akshar/actions/workflows/android.yml) (GitHub login required for CI workflow artifacts).

---

## Next Steps

- Complete setup & learn the Flag Language Switch: **[Getting Started](Getting-Started)**
- Verify permissions and privacy guarantees: **[Offline & Privacy](Offline-Privacy)**
- Installation error or OEM restriction? Check **[Troubleshooting](Troubleshooting)**
