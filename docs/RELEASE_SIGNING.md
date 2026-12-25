# Akshar Android Release Signing Guide

This guide explains how maintainers set up permanent Android release signing for Akshar (`org.projectakshar.keyboard`) in under 5 minutes so every future release upgrades cleanly in place without uninstalling.

## Why Permanent Signing Matters

- **Seamless in-place upgrades:** Android allows an APK to upgrade an existing installation only when both APKs share the exact same `applicationId` and signing certificate. Ephemeral CI debug keys rotate whenever a build environment resets, forcing users to uninstall and reinstall.
- **Side-by-side coexistence:** Signed release builds use `org.projectakshar.keyboard`, while local/CI debug builds continue to use `org.projectakshar.keyboard.debug`. Both can be installed side by side on the same device.
- **Verifiable provenance:** Publishing the public signing certificate SHA-256 fingerprint lets users (and tools like Obtainium or F-Droid) verify that every release APK came from the same official Akshar key.
- **Zero-secret fallback:** Until all 4 GitHub Actions secrets are configured, local builds and `.github/workflows/release.yml` automatically fall back to `offlineDebug`, `voiceDebug` and `fullDebug` builds with zero breakage.

> **One-time transition note for existing alpha testers:** Earlier alpha releases (`v0.1.0-alpha.1` through `v0.5.0-alpha.1`) shipped debug-signed `org.akshar.keyboard.debug` APKs. Installing the permanently signed `org.projectakshar.keyboard` release APK (`v0.7.0-alpha.1` and newer) is a clean one-time install (it installs side by side with the old debug build; users can optionally export their settings via **Settings -> Other -> Backup** before uninstalling the old debug build). Every signed release after that upgrades directly in place.

---

## Step 1: Generate a Permanent Release Keystore

Run this once on a trusted, offline-capable maintainer machine (JDK 17+ `keytool`):

```bash
keytool -genkeypair \
  -v \
  -storetype PKCS12 \
  -keystore akshar-release.jks \
  -alias akshar-release \
  -keyalg RSA \
  -keysize 4096 \
  -validity 10000 \
  -dname "CN=Akshar Keyboard, O=Akshar Contributors, L=Kathmandu, C=NP"
```

Choose a strong keystore password (for PKCS12, use the same password for both keystore password and key password).

**CRITICAL SECURITY RULES:**
- **NEVER commit `akshar-release.jks` or any password to Git.**
- Store an encrypted offline backup of `akshar-release.jks`, the alias, and passwords in at least two secure locations (for example, a password manager plus an encrypted offline drive). If the release keystore is lost, existing users cannot receive in-place updates on `org.projectakshar.keyboard`.

---

## Step 2: Record the Public Signing Certificate SHA-256 Fingerprint

Extract the public certificate fingerprint so you can publish it in release notes and on the website:

```bash
keytool -list -v -keystore akshar-release.jks -alias akshar-release | grep -E "SHA256:|Alias name:|Valid from:"
```

Save the `SHA256:` line (for example `AA:BB:CC:...`). This fingerprint is public and safe to publish; it allows anyone to verify downloaded APKs.

---

## Step 3: Encode the Keystore as Base64

Encode the binary keystore file into a single-line base64 string for GitHub Actions Secrets:

- **Linux:**
  ```bash
  base64 -w 0 akshar-release.jks > akshar-release.jks.b64
  ```
- **macOS:**
  ```bash
  base64 -i akshar-release.jks | tr -d '\n' > akshar-release.jks.b64
  ```

Delete `akshar-release.jks.b64` from disk immediately after pasting it into GitHub Secrets.

---

## Step 4: Configure GitHub Actions Secrets

In GitHub, open **Repository Settings -> Secrets and variables -> Actions -> New repository secret** and add all 4 secrets:

| Secret Name | Value |
| --- | --- |
| `AKSHAR_KEYSTORE_BASE64` | Single-line base64 output from Step 3 |
| `AKSHAR_KEYSTORE_PASSWORD` | Keystore password chosen in Step 1 |
| `AKSHAR_KEY_ALIAS` | Key alias (for example `akshar-release`) |
| `AKSHAR_KEY_PASSWORD` | Key password (same as keystore password for PKCS12) |

### What Happens Automatically on the Next Release Tag

When `.github/workflows/release.yml` runs on a `v*` tag (or manual `workflow_dispatch`):

1. Detects that all 4 secrets are configured (if all 4 are unset, it falls back cleanly to `offlineDebug`, `voiceDebug` and `fullDebug`; if only a partial subset is set, it fails fast so a misconfigured release is never published silently).
2. Decodes the keystore to `$RUNNER_TEMP/akshar-release.jks` with `chmod 600` and shreds/removes it in an `if: always()` cleanup step.
3. Builds `assembleOfflineRelease`, `assembleVoiceRelease` (the Offline Complete Edition; `voice` is its build name) and `assembleFullRelease` (`org.projectakshar.keyboard`, R8-optimized with `app/proguard-rules.pro`).
4. Runs `aapt2 dump permissions` and merged-manifest checks on `app-offline-release.apk` to enforce **zero `INTERNET`** and **zero `RECORD_AUDIO`** permissions on the Strict Offline Edition.
5. Verifies the three signed APKs with `apksigner verify --verbose --print-certs`, confirms they share the exact same certificate, and attaches `SIGNING_CERT_SHA256.txt` alongside `akshar-<tag>-offline.apk`, `akshar-<tag>-offline-complete.apk`, `akshar-<tag>-full.apk`, and `SHA256SUMS.txt` on the GitHub Release. (Releases up to `v0.8.0-alpha.1` used the names `akshar-<tag>-offline-release.apk` and `akshar-<tag>-full-release.apk`.)

---

## Local Signed Release Builds (Optional)

To build signed release APKs locally without modifying any repository files, export the 4 environment variables read by `app/build.gradle.kts`:

```bash
export AKSHAR_KEYSTORE_PATH="/path/to/akshar-release.jks"
export AKSHAR_KEYSTORE_PASSWORD="..."
export AKSHAR_KEY_ALIAS="akshar-release"
export AKSHAR_KEY_PASSWORD="..."

./gradlew assembleOfflineRelease assembleVoiceRelease assembleFullRelease
```

When these environment variables are not set, `app/build.gradle.kts` leaves the optional `aksharRelease` signing config inactive and local debug/test builds continue working normally.

---

## Verifying a Published Release APK

Any user or maintainer can verify an official Akshar release APK locally:

```bash
# 1. Verify file integrity against published SHA256SUMS.txt
sha256sum -c SHA256SUMS.txt

# 2. Verify APK signature and compare SHA-256 against SIGNING_CERT_SHA256.txt
apksigner verify --verbose --print-certs akshar-<tag>-offline.apk

# 3. Verify Strict Offline Edition permissions (must show zero INTERNET and zero RECORD_AUDIO)
aapt2 dump permissions akshar-<tag>-offline.apk
```
