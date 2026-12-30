# Akshar (अक्षर) - F-Droid Distribution & Compliance Guide

Akshar supports **two complementary F-Droid distribution paths** - both **100% free, ad-free, Strict Offline (`org.projectakshar.keyboard`), and zero paid infrastructure**:

1. **Akshar Official Self-Hosted F-Droid Repository (GitHub Pages):**
   - URL: `https://rajsitaula.github.io/akshar/fdroid/repo`
   - Built automatically on every GitHub Release via [`.github/workflows/fdroid-repo.yml`](../.github/workflows/fdroid-repo.yml) and [`tools/fdroid/build_pages_repo.py`](../tools/fdroid/build_pages_repo.py).
   - Distributes our **permanently signed Strict Offline Edition APKs** (`akshar-<tag>-offline.apk` from `v0.9.0-alpha.1` on; `akshar-<tag>-offline-release.apk` for releases up to `v0.8.0-alpha.1`; the job accepts both names and never takes the Offline Complete or Full APK), preserving the exact `org.projectakshar.keyboard` application ID and Akshar developer signing identity (`SIGNING_CERT_SHA256.txt`).
   - Hosted free on GitHub Pages (zero conflict with `projectakshar.org`).
2. **Official F-Droid.org Main Repository (on hold, not submitted):**
   - **Status:** Akshar is not in the official repository and the submission is on hold. Nothing is prepared or submitted, and a new submission needs the project owner's decision. The recipe below is kept as a record and stays pinned to `v0.8.0-alpha.1`.
   - Recipe: [`fdroid/metadata/org.projectakshar.keyboard.yml`](../fdroid/metadata/org.projectakshar.keyboard.yml) (`0.8.0-alpha.1`, `versionCode 9`, `commit: v0.8.0-alpha.1`)
   - Metadata: [`fastlane/metadata/android/`](../fastlane/metadata/android/) (`en-US` and `ne-NP`)
   - Builds strictly from source (`gradle: [offline]`), disables `dependenciesInfo` (`includeInApk = false`, `includeInBundle = false`), strips unknown-license `sabdakosh`-derived headwords and definition-derived word forms before scanning, and recompiles `akshar_ne_v1.akd` deterministically using `--foss-only` (at the pinned tag: 50,000 MPP `LGPL-2.1-only` words + Leipzig `CC-BY-4.0` frequencies/bigrams). From `2026-12-24` the default build of the source tree is itself the open build (<!--lex:entries-->196,585<!--/lex--> entries, no quarantined list), and `--foss-only` gives the same bytes there.
   - **Submission gate:** Any future submission needs the project owner's explicit approval first.

---

## 1. Release Channels (Alpha, Beta & Stable)

Every release distributed through GitHub Releases, Akshar's self-hosted F-Droid repository, and Obtainium is clearly labeled by channel:

| Channel | Tag Pattern | Status Today | Recommended For |
| :--- | :--- | :--- | :--- |
| **Alpha** | `v0.x.y-alpha.N` | **Active (`v0.9.0-alpha.1`)** | Early testers willing to report bugs and typing edge cases |
| **Beta** | `v0.x.y-beta.N` / `v1.0.0-rc.N` | **Upcoming** | Broader community testing ahead of v1.0 |
| **Stable** | `v1.x.y` | **Upcoming** | Daily-driver production installs (default in `fastlane/obtainium/stable.json`) |

All Fastlane changelogs under `fastlane/metadata/android/{en-US,ne-NP}/changelogs/<versionCode>.txt` explicitly prefix entries with `[Alpha]` / `[अल्फा]`, `[Beta]` / `[बेटा]`, or `[Stable]` / `[स्थिर]`.

---

## 2. Signing & Upgrade Compatibility Matrix

All four distribution channels use the same official application ID: **`org.projectakshar.keyboard`**. Android only permits in-place upgrades when both the package ID **and** APK signing certificate match:

| Distribution Channel | Edition Shipped | APK Signing Key | Seamless In-Place Upgrade With |
| :--- | :--- | :--- | :--- |
| **GitHub Releases** | Strict Offline, Offline Complete & Full | Akshar Release Key (`98:98:BF:...`) | **Akshar Self-Hosted F-Droid Repo** & **Obtainium** |
| **Akshar Self-Hosted F-Droid Repo** *(GitHub Pages)* | Strict Offline only | Akshar Release Key (`98:98:BF:...`) | **GitHub Releases** & **Obtainium** |
| **Google Play Closed Testing** | Offline Complete from `v0.9.0-alpha.1` on *(Strict Offline up to `v0.8.0-alpha.1`)* | Google Play App Signing Key | Google Play updates only *(uninstall first before switching to/from GitHub or F-Droid)* |
| **Official F-Droid.org Main Repo** *(on hold, not submitted)* | Strict Offline (Pure-FOSS dict) | F-Droid Signing Key *(or Akshar key once Reproducible Builds `Binaries:` matches)* | Official F-Droid.org updates only *(unless Reproducible Builds matches our signed APK)* |

> **Switching between incompatible signers:** Export your Akshar backup (**Settings -> Other -> Back up & Restore**), uninstall `org.projectakshar.keyboard`, install from the new channel, and restore your backup.

---

## 3. One-Time Owner Setup: Activate Akshar Self-Hosted F-Droid Repo

Zero paid services are needed. Perform these steps once on a trusted offline/personal machine:

### Step 1: Generate a dedicated F-Droid repository signing key

**Recommended (one command, no copy/paste):** on a machine with a JDK or Android Studio and the GitHub CLI (`gh auth login` as a repo admin), run:

```bash
bash tools/fdroid/setup_repo_key.sh
```

It generates `~/akshar-fdroid-signing/akshar-fdroid-repo.p12` plus its password file, self-checks them, and sets all four secrets below with `gh secret set`. A PKCS12 keystore has a single password, so `FDROID_REPO_KEYSTORE_PASSWORD` and `FDROID_REPO_KEY_PASSWORD` are set to the same value. Back up both files in your password manager, then skip to Step 3.

Manual alternative:
Use a **dedicated** keystore strictly for signing the F-Droid repository index (`index-v2.json` / `entry.jar`) - keep it separate from the APK release keystore and **never** commit it to Git:

```bash
keytool -genkeypair -v \
  -keystore akshar-fdroid-repo.p12 \
  -storetype PKCS12 \
  -alias akshar-fdroid-repo \
  -keyalg RSA -keysize 4096 \
  -validity 10000 \
  -dname "CN=Akshar Official F-Droid Repo, O=Akshar Contributors, C=NP"

# Record the SHA-256 fingerprint (64 hex chars without colons for fdroidrepos:// links)
keytool -list -v -keystore akshar-fdroid-repo.p12 -alias akshar-fdroid-repo | grep "SHA256:"

# Base64-encode for GitHub Actions Secret (works on both macOS and Linux; do NOT paste into issues or logs)
base64 < akshar-fdroid-repo.p12 | tr -d '\n' > akshar-fdroid-repo.p12.b64
```

Back up `akshar-fdroid-repo.p12` securely offline alongside your APK release keystore (rotating or losing it forces F-Droid clients to re-add the repository).

### Step 2: Add 4 GitHub Actions Secrets on `Rajsitaula/akshar`
Go to **GitHub -> Settings -> Secrets and variables -> Actions -> New repository secret**:

- `FDROID_REPO_KEYSTORE_BASE64`: contents of `akshar-fdroid-repo.p12.b64`
- `FDROID_REPO_KEYSTORE_PASSWORD`: keystore password chosen in Step 1
- `FDROID_REPO_KEY_ALIAS`: `akshar-fdroid-repo`
- `FDROID_REPO_KEY_PASSWORD`: key password chosen in Step 1

### Step 3: Enable GitHub Pages (GitHub Actions source)
Go to **GitHub -> Settings -> Pages -> Build and deployment -> Source** and select **GitHub Actions**.

### Step 4: Publish the repository
Go to **GitHub -> Actions -> Akshar Self-Hosted F-Droid Repository (GitHub Pages) -> Run workflow**.
- Future GitHub Releases automatically re-index and republish `https://rajsitaula.github.io/akshar/fdroid/repo`.
- After the first run succeeds, copy the printed SHA-256 fingerprint from the workflow summary (or `https://rajsitaula.github.io/akshar/fdroid/repo/fingerprint.txt`) into `FDROID_DISTRIBUTION.repoFingerprint` in `website/src/lib/releases.ts` so the `projectakshar.org` QR code embeds the pinned cryptographic fingerprint automatically.

---

## 4. Official F-Droid.org Submission Checklist (Owner Approval Required)

Before opening a Merge Request to `https://gitlab.com/fdroid/fdroiddata`:

1. Tag a release (e.g., `v0.8.0-alpha.1` or `v0.9.0-beta.1`) that includes:
   - `dependenciesInfo { includeInApk = false; includeInBundle = false }` in `app/build.gradle.kts`
   - Rebranded `fastlane/metadata/android/{en-US,ne-NP}/` assets + matching `changelogs/<versionCode>.txt`
   - `tools/dict-pipeline/build_dictionaries.py --rebuild-akd-only --foss-only`
2. Verify all automated checks pass locally and in CI:
   ```bash
   python3 -B tools/fdroid/validate_fdroid.py
   python3 -B -m unittest -v tools/fdroid/test_fdroid.py
   ```
3. Update `versionName`, `versionCode`, and `commit` in [`fdroid/metadata/org.projectakshar.keyboard.yml`](../fdroid/metadata/org.projectakshar.keyboard.yml) to that tagged release.
4. Test the build recipe locally with `fdroidserver` (`fdroid build --verbose --latest org.projectakshar.keyboard` and `fdroid scanner org.projectakshar.keyboard`) and verify zero scanner warnings.
5. **Reproducible Builds (optional next step):** Once a tagged release publishes a matching pure-FOSS signed APK (or community-verified open vocabulary replaces unknown-license headwords in the primary APK), add `Binaries:` to the YAML recipe and verify bit-for-bit equality with `fdroid build --verify` so official F-Droid.org can distribute Akshar signed with Akshar's own developer key.
6. Obtain explicit project-owner approval, then fork `https://gitlab.com/fdroid/fdroiddata`, copy `fdroid/metadata/org.projectakshar.keyboard.yml` to `metadata/org.projectakshar.keyboard.yml`, and open the Merge Request.

---

## 5. Reproducible Builds Technical Investigation

To minimize signing-key conflicts across distribution channels, we audited every determinism factor in Akshar's Android build pipeline:

| Component | Status | Implementation / Notes |
| :--- | :--- | :--- |
| **Google `DEPENDENCY_INFO_BLOCK`** | **Hardened** | Disabled via `dependenciesInfo { includeInApk = false; includeInBundle = false }` in `app/build.gradle.kts`. |
| **Pure-FOSS `akshar_ne_v1.akd`** | **Verified Deterministic** | Automated unit test (`tools/fdroid/test_fdroid.py`) confirms identical bytes across repeated `--rebuild-akd-only --foss-only` builds, that the result equals the committed `akshar_ne_v1.akd`, and that its entry count is the one recorded in `PROVENANCE.json` (<!--lex:entries-->196,585<!--/lex-->). |
| **Rust JNI Native Library (`libfl_native.so`)** | **Hardened** | `lib/native/src/main/rust/CMakeLists.txt` uses pinned Rust `1.93.0`, `--locked` Cargo builds, `-Wl,--build-id=none`, and `--remap-path-prefix` for source and `.cargo` paths to prevent host path leakage across build machines. |
| **Git Commit Metadata** | **Deterministic on Tags** | `BUILD_COMMIT_HASH` comes from `git rev-parse HEAD` at the tagged commit. |
| **APK Contents Parity** | **Documented** | The <!--lex:released-tag-->v0.8.0-alpha.1<!--/lex--> APKs bundle the older `akshar_ne_v1.akd` of <!--lex:released-entries-->193,423<!--/lex--> entries, whereas the recipe pinned to that tag compiles the open-only file of that tag (50,000 words at the pinned tag). In the present source tree the default build and the `--foss-only` build give the same bytes, so a release made from it has no such gap. |

### How to achieve bit-for-bit Official F-Droid.org Reproducible Builds (`Binaries:`)
Because of the dictionary content difference above, official F-Droid.org will initially sign its source-built APK with F-Droid's own signing key (meaning users cannot upgrade in-place between official F-Droid.org and GitHub Releases / Akshar's self-hosted F-Droid repo). Two clean paths resolve this permanently:

1. **Recommended long-term path:** Replace the unknown-license `sabdakosh`-derived headwords with verified openly licensed & `CC0-1.0` community-contributed Akshar Corpus vocabulary so GitHub Releases and official F-Droid.org build the exact same `akshar_ne_v1.akd` bytes, then add `Binaries:` to `fdroid/metadata/org.projectakshar.keyboard.yml`.
2. **Interim option:** Publish a companion pure-FOSS signed APK (`akshar-v<ver>-offline-foss-release.apk`) built with `--foss-only` on GitHub Releases and point `Binaries:` in `org.projectakshar.keyboard.yml` to it, verifying bit-for-bit equality with `fdroid build --verify` / `apksigcopier`.

**Prebuilt ONNX Runtime from v0.9.0-alpha.1.** Every edition, Strict Offline included, now links `com.microsoft.onnxruntime:onnxruntime-android:1.22.0` (MIT), a prebuilt native library from Maven Central, to run the bundled TransliterationLM model (MIT; its training data is not stated by upstream). Official F-Droid.org builds from source and its scanner refuses prebuilt native libraries, so the recipe (on hold, pinned to `v0.8.0-alpha.1`) cannot be moved to a newer tag as it is: ONNX Runtime would have to be built from source inside the recipe (see the reduced-operator build in [`architecture/NEURAL_TRANSLITERATION_RUNTIME.md`](architecture/NEURAL_TRANSLITERATION_RUNTIME.md)), or a flavor without the runtime would have to exist for F-Droid. Neither is done; this is the project owner's decision. The self-hosted repository below is not affected, because it publishes the APK that Akshar's own CI builds and signs.

**Bundled Nepali word language model pack (`open-sa`, CC BY-SA 4.0).** After `v0.9.0-alpha.5`, every edition also bundles the pruned 2.5 MB `open-sa` word language model pack under `app/src/main/assets/ime/lm/ne_NP/open-sa/` (`ne-open-sa-3g-p1e-6g.aklm`, `PACK.json`, `LICENSE`). It is pure data read in Kotlin with zero native binaries and zero network calls, built offline from CC BY-SA 4.0 sources via `tools/lm/lmbuild.py`, and remains completely separate from `akshar_ne_v1.akd` and Apache-2.0 code.

Meanwhile, **Akshar's self-hosted F-Droid repository on GitHub Pages** distributes the exact permanently signed GitHub Release Strict Offline APK (`98:98:BF:...`), giving F-Droid app users immediate 100% seamless in-place upgrade compatibility with GitHub Releases and Obtainium.

