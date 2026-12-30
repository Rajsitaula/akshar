# Build From Source

Every component of the **Akshar (अक्षर)** ecosystem - Android Keyboard, Akshar Engine (JVM & iOS XCFramework), Dictionary Pipeline, Akshar Corpus, Akshar Benchmark, and Official Website & Lab - can be built and verified reproducibly from source with zero proprietary SDKs or `-SNAPSHOT` dependencies.

---

## Prerequisites & Android Toolchain

<!-- AKSHAR:GENERATED:START id="android-toolchain" -->
| Component | Version / Value | Source |
| :--- | :--- | :--- |
| **Version Name / Code** | `0.9.0-alpha.5` (`14`) | [`gradle.properties`](https://github.com/Rajsitaula/akshar/blob/main/gradle.properties) |
| **Application ID** | `org.projectakshar.keyboard` (`.debug` on debug builds) | [`gradle.properties`](https://github.com/Rajsitaula/akshar/blob/main/gradle.properties) |
| **Android SDK Levels** | `minSdk` `26` · `targetSdk` `36` · `compileSdk` `37` | [`gradle.properties`](https://github.com/Rajsitaula/akshar/blob/main/gradle.properties) |
| **Gradle Wrapper** | `9.6.0` | [`gradle/wrapper/gradle-wrapper.properties`](https://github.com/Rajsitaula/akshar/blob/main/gradle/wrapper/gradle-wrapper.properties) |
| **Android Gradle Plugin (AGP)** | `9.5.3` | [`gradle/libs.versions.toml`](https://github.com/Rajsitaula/akshar/blob/main/gradle/libs.versions.toml) |
| **Kotlin** | `2.3.20` | [`gradle/libs.versions.toml`](https://github.com/Rajsitaula/akshar/blob/main/gradle/libs.versions.toml) |
| **JDK** | `17` | [`gradle/tools.versions.toml`](https://github.com/Rajsitaula/akshar/blob/main/gradle/tools.versions.toml) |
| **Android Build Tools** | `36.0.0` | [`gradle/tools.versions.toml`](https://github.com/Rajsitaula/akshar/blob/main/gradle/tools.versions.toml) |
| **CMake / NDK** | CMake `4.1.2` · NDK `29.0.14206865` | [`gradle/tools.versions.toml`](https://github.com/Rajsitaula/akshar/blob/main/gradle/tools.versions.toml) |
| **Rust Toolchain** | `1.93.0` (rustup `1.28.2`) | [`gradle/tools.versions.toml`](https://github.com/Rajsitaula/akshar/blob/main/gradle/tools.versions.toml) |
| **Jetpack Compose BOM** | `2026.12.00` | [`gradle/libs.versions.toml`](https://github.com/Rajsitaula/akshar/blob/main/gradle/libs.versions.toml) |
| **Room / KSP / Kotest** | Room `2.8.4` · KSP `2.3.6` · Kotest `6.1.11` | [`gradle/libs.versions.toml`](https://github.com/Rajsitaula/akshar/blob/main/gradle/libs.versions.toml) |
<!-- AKSHAR:GENERATED:END id="android-toolchain" -->

Additional optional component prerequisites:
- **macOS iOS XCFramework:** macOS 14.5+, Xcode 16+, JDK 17 (no Android SDK/NDK/Rust required).
- **Dictionary Pipeline, Corpus & Benchmark:** Python 3.9+ / 3.12+ standard library only (zero `pip` packages).
- **Website & Akshar Lab:** Node.js 22+, npm 10+ (and Docker Compose / PostgreSQL for full DB mode).

---

## 1. Clone the Repository

```bash
git clone https://github.com/Rajsitaula/akshar.git
cd akshar
```

---

## 2. Build Android Keyboard & Akshar Engine (Linux / macOS / Windows)

Ensure your Android SDK has `platforms;android-37.1`, `build-tools;36.0.0`, `cmake;4.1.2`, and `ndk;29.0.14206865`, and Rust `1.93.0` has the four Android targets installed:

```bash
rustup toolchain install 1.93.0 --profile minimal
rustup default 1.93.0
rustup target add aarch64-linux-android armv7-linux-androideabi i686-linux-android x86_64-linux-android
```

Build both Strict Offline and Full Android debug APKs and run JVM/Android unit tests:

```bash
# Run Akshar Engine (shared KMP commonTest suite) & pure Kotlin library tests
./gradlew :core:nepali-linguistics:jvmTest :lib:kotlin:test

# Build Strict Offline and Full debug APKs
./gradlew assembleOfflineDebug assembleFullDebug

# Run Android unit tests for both flavors
./gradlew :app:testOfflineDebugUnitTest :app:testFullDebugUnitTest
```

Built APKs appear under:
- `app/build/outputs/apk/offline/debug/app-offline-debug.apk`
- `app/build/outputs/apk/full/debug/app-full-debug.apk`

To verify the Strict Offline Edition merged manifest permission boundary locally:

```bash
MERGED=$(find app/build/intermediates/merged_manifests/offlineDebug -name AndroidManifest.xml | head -n 1)
! grep -qE "android.permission.(INTERNET|RECORD_AUDIO)" "$MERGED" && echo "OK: Strict Offline clean"
```

---

## 3. Build Shared KMP Engine Only (No Android SDK / NDK / Rust Needed)

Passing `-Pakshar.kmpOnly=true` skips `:app` and `:lib:*` so you can build/test `:core:nepali-linguistics` standalone on any machine:

```bash
# JVM tests only (Linux / macOS / Windows)
./gradlew -Pakshar.kmpOnly=true :core:nepali-linguistics:jvmTest

# Apple targets + static XCFramework (macOS with Xcode 16+ only)
./gradlew -Pakshar.kmpOnly=true \
  :core:nepali-linguistics:compileKotlinIosArm64 \
  :core:nepali-linguistics:iosSimulatorArm64Test \
  :core:nepali-linguistics:assembleNepaliLinguisticsKitReleaseXCFramework
```

---

## 4. Rebuild & Verify Open Dictionaries, Akshar Corpus & Benchmark

```bash
# Verify bundled open dictionaries against PROVENANCE.json SHA-256 (zero network)
python3 tools/dict-pipeline/build_dictionaries.py --verify-only
python3 -B -m unittest -v tools/dict-pipeline/test_pipeline.py

# Optional: Rebuild dictionaries from pinned LibreOffice/MPP & SCOWL sources
python3 tools/dict-pipeline/build_dictionaries.py

# Validate Akshar Corpus schemas, manifests, NFC & PII rules + run CLI unit tests
python3 -B tools/corpus/akshar_corpus.py validate --corpus-dir corpus
python3 -B -m unittest -v tools/corpus/test_corpus.py

# Validate Akshar Benchmark datasets, SHA-256 manifest, leakage checks & metrics tests
python3 benchmarks/tools/check_leakage.py
python3 -B -m unittest -v benchmarks/tools/test_benchmark.py
```

---

## 5. Build & Run Official Website & Akshar Lab (`website/`)

```bash
cd website
cp .env.example .env
npm ci
npm run check   # SvelteKit sync + TypeScript / Svelte typecheck
npm test        # Vitest suite
npm run build   # Production @sveltejs/adapter-node bundle in ./build
```

For local interactive development (uses a seeded in-memory store when `DATABASE_URL` is unset):

```bash
npm run dev
```

Or run with PostgreSQL via Docker Compose (after setting `PUBLIC_APP_URL`, `ORIGIN`, `POSTGRES_PASSWORD`, `ADMIN_API_TOKEN`, and `ADMIN_SESSION_SECRET`):

```bash
docker compose up -d --build
```

---

## Related Wiki Pages & Source Links

- **Wiki:** [Android Development](Android-Development) · [iOS Development](iOS-Development) · [Testing](Testing) · [Releases](Releases) · [Troubleshooting](Troubleshooting)
- **Repository:** [`.github/workflows/android.yml`](https://github.com/Rajsitaula/akshar/blob/main/.github/workflows/android.yml) · [`settings.gradle.kts`](https://github.com/Rajsitaula/akshar/blob/main/settings.gradle.kts) · [`gradle/tools.versions.toml`](https://github.com/Rajsitaula/akshar/blob/main/gradle/tools.versions.toml)
