# Security Policy & Architecture

An Input Method Editor (keyboard) observes nearly everything a user types across every application on their device. **Akshar (अक्षर)** treats security and privacy as first-class engineering invariants across all six ecosystem pillars.

Canonical sources: [`SECURITY.md`](https://github.com/Rajsitaula/akshar/blob/main/SECURITY.md), [`PRIVACY.md`](https://github.com/Rajsitaula/akshar/blob/main/PRIVACY.md), and [`docs/THREAT_MODEL.md`](https://github.com/Rajsitaula/akshar/blob/main/docs/THREAT_MODEL.md).

---

## Reporting a Vulnerability (Private Disclosure)

> [!CAUTION]
> **Do NOT report security or privacy vulnerabilities via public GitHub issues, discussions, or pull requests.**

Report privately through **GitHub Private Vulnerability Reporting (Security Advisories)**:
- **[https://github.com/Rajsitaula/akshar/security/advisories/new](https://github.com/Rajsitaula/akshar/security/advisories/new)**

*(A dedicated PGP-signed security contact address will be published once an official project domain is selected by the project owner.)*

### Supported Versions
- **Website and Language Lab:** the version that is live now, deployed from `main`
- **Android keyboard:** the newest release of each edition (see [Releases](Releases)) and the newest build on Google Play
- **Source code:** `main`
- Older releases get no fixes; please update to the newest version

### What to Include
- Affected component (`app/`, `core/nepali-linguistics/`, `website/`, `tools/corpus/`, `tools/dict-pipeline/`, etc.) and commit SHA or tag
- Clear description of the vulnerability and security/privacy impact
- Minimal reproduction steps using **synthetic/dummy inputs only** *(never include real passwords, OTPs, personal messages, or credentials)*
- Suggested mitigation or patch, if available

### Response Targets
- **Acknowledgment:** Within 72 hours
- **Triage & Severity Assessment:** Within 7 days
- **Coordinated Disclosure:** Patch verification, credit (if desired), and public advisory upon fix release

---

## Implemented Security Controls Across the Ecosystem

### 1. Android Keyboard & Manifest Boundaries (`app/`)
- **CI-Enforced Strict Offline Isolation:** Merged `offlineDebug` manifests are automatically verified in CI to contain **zero `android.permission.INTERNET`** and **zero `android.permission.RECORD_AUDIO`**. `RECORD_AUDIO` is declared exclusively in `app/src/full/AndroidManifest.xml` for opt-in Voice Typing and blocked in password fields. Coil `3.4.0` is bundled without `coil-network-*`.
- **Sensitive-Field & Incognito Suppression:** Clipboard history persistence, media URI cloning, and smartbar clipboard suggestions are automatically suppressed in Incognito mode, `IME_FLAG_NO_PERSONALIZED_LEARNING`, password/PIN fields (`PASSWORD`, `VISIBLE_PASSWORD`, `WEB_PASSWORD`), and whenever clips carry `EXTRA_IS_SENSITIVE` (API 26–32 compat & API 33+).
- **Zero Cloud Backup or Device Transfer of Personal Dictionaries & Clipboard:** `floris_user_dictionary` and clipboard databases are excluded from Android cloud backup and device-to-device transfer in [`res/xml/backup_rules.xml`](https://github.com/Rajsitaula/akshar/blob/main/app/src/main/res/xml/backup_rules.xml) and [`res/xml/data_extraction_rules.xml`](https://github.com/Rajsitaula/akshar/blob/main/app/src/main/res/xml/data_extraction_rules.xml) (enforced by `BackupRulesXmlTest`).
- **Hardened `.flex` Extension Imports (`ZipUtils`):** Protected against Zip-Slip path traversal and streamed Zip-Bombs (`MAX_ENTRIES`, `MAX_ENTRY_BYTES`, `MAX_TOTAL_UNCOMPRESSED_BYTES`, `MAX_READ_FILE_BYTES`), verified by `ZipUtilsSecurityTest`. Extensions are strictly declarative JSON/assets - zero executable DEX/JS code.
- **Release-Build Debug Gating:** All `Devtools` routes, `ui://akshar/devtools`, `ui://akshar/export-debug-log`, `OtherScreen` devtools entry, and `DevtoolsOverlay` are gated behind `BuildConfig.DEBUG`.
- **Private-Session-Safe Learning:** `UserLexiconOverlay.recordRejection(..., isPrivateSession = true)` is a strict no-op inside `:core:nepali-linguistics`.

### 2. Akshar Lab & Website (`website/`)
- **Constant-Time Maintainer Auth:** `/admin` and `/api/admin/*` verify `ADMIN_API_TOKEN` via `crypto.timingSafeEqual` (SHA-256 digest comparison), fail closed (HTTP `503`) if unset, and issue HMAC-SHA256 signed `HttpOnly`, `SameSite=Strict` cookies (12-hour TTL).
- **Abuse & PII Defenses:** Fail-closed Cloudflare Turnstile verification in production, per-IP sliding-window rate limits (HTTP `429`), salted HMAC-SHA256 voter fingerprints (stripped from exports), strict automated PII blocking (HTTP `422`), and verified-only (`status = 'verified' AND cc0_consent = TRUE`) exports.

### 3. Akshar Corpus & Dictionary Pipelines (`corpus/`, `tools/`)
- **Cryptographic Integrity:** Pinning of upstream `.dic`/`.aff` inputs and exported TSV outputs via SHA-256 in `PROVENANCE.json`, dataset manifests, and `package_manifest.json`.
- **Anti-Elevation Controls:** Automated validation rejects untrusted tier promotion (e.g., `generated`/`experimental` records inside `human-verified` files), prohibited licenses, and PII across ASCII and Devanagari digits.

### 4. Upstream Coordination
Vulnerabilities affecting inherited FlorisBoard Android IME components are coordinated responsibly with upstream FlorisBoard maintainers where applicable (strictly respecting FlorisBoard's human-only upstream contribution policy).

---

## Related Wiki Pages & Source Links

- **Wiki:** [Offline Privacy](Offline-Privacy) · [Akshar Lab](Akshar-Lab) · [Akshar Corpus](Akshar-Corpus) · [Testing](Testing)
- **Repository:** [`SECURITY.md`](https://github.com/Rajsitaula/akshar/blob/main/SECURITY.md) · [`PRIVACY.md`](https://github.com/Rajsitaula/akshar/blob/main/PRIVACY.md) · [`docs/THREAT_MODEL.md`](https://github.com/Rajsitaula/akshar/blob/main/docs/THREAT_MODEL.md)
