# Security Policy - Akshar (अक्षर) Ecosystem

**Akshar (अक्षर)** is an input method editor (keyboard), linguistic engine, and community dataset platform. We treat security and privacy vulnerabilities with the highest priority across every component of the ecosystem.

---

## Supported Versions

| Component | Supported version | Security fixes |
| :--- | :--- | :--- |
| Website and Language Lab ([projectakshar.org](https://projectakshar.org)), including its API | The version that is live now | Yes, deployed from `main` |
| Android keyboard: Strict Offline, Offline Complete and Full editions | The newest [release](https://github.com/Rajsitaula/akshar/releases) of each edition, and the newest build on Google Play | Yes, in the next release |
| Source code: engine, SDK, corpus, benchmark and tools | `main` | Yes |
| Older Android releases and older commits | None | No, please update to the newest version |

Akshar is in its alpha stage. Fixes are not carried back to older releases. A self-hosted copy of the website is supported when it runs the current `main`, including its database migrations.

Published advisories: [github.com/Rajsitaula/akshar/security/advisories](https://github.com/Rajsitaula/akshar/security/advisories?state=published)

---

## Reporting a Vulnerability

**Please DO NOT report security or privacy vulnerabilities through public GitHub issues, discussions, or pull requests.**

Report privately using **GitHub Private Vulnerability Reporting (Security Advisories)**:

- https://github.com/Rajsitaula/akshar/security/advisories/new

*(A dedicated PGP-signed security email will be published once an official project domain is selected by the project owner.)*

### What to Include
- Affected component (`app/`, `core/nepali-linguistics/`, `website/`, `tools/corpus/`, `tools/dict-pipeline/`, etc.) and commit/release tag
- Description of the vulnerability and security/privacy impact
- Minimal reproduction steps using **synthetic/dummy inputs only** (never include real passwords, OTPs, personal messages, or credentials)
- Suggested mitigation or patch, if available

### Response Targets
- **Acknowledgment:** Within 72 hours
- **Triage & Severity Assessment:** Within 7 days
- **Coordinated Disclosure:** Patch verification, credit (if desired), and public advisory upon fix release

---

## Implemented Security Controls & High-Priority Scope

We actively audit and welcome responsible reports covering:

1. **Android Keyboard & Manifest Boundaries:**
   - Any unexpected permission (CI strictly enforces zero `INTERNET` and zero `RECORD_AUDIO` in `offlineDebug` merged manifests)
   - Clipboard privacy bypasses across Incognito mode, `IME_FLAG_NO_PERSONALIZED_LEARNING`, password/PIN fields, or `EXTRA_IS_SENSITIVE` (API 26–36)
   - Keystroke, composing-buffer, or personal-dictionary leakage into logs, crash reports, or Android cloud backups (personal dictionary excluded in `backup_rules.xml`)
   - Extension/theme archive attacks in `ZipUtils` (hardened against Zip-Slip path traversal and streamed Zip-Bombs via `MAX_ENTRIES`, `MAX_ENTRY_BYTES`, `MAX_TOTAL_UNCOMPRESSED_BYTES`, and `MAX_READ_FILE_BYTES`)
   - Exposed Android activities, deep links (`ui://akshar/`), or debug tools (`Devtools` routes, `export-debug-log` deep link, and overlays are gated behind `BuildConfig.DEBUG`)
2. **Akshar Lab & Website (`website/`):**
   - Authentication or session-handling bypasses on `/admin` and `/api/admin/*` (constant-time token verification + signed HttpOnly `SameSite=Strict` cookies)
   - Cloudflare Turnstile bypasses, rate-limit evasion, one visitor counting as several voters or reporters, SQL injection, XSS, CSRF, or PII leakage in community contributions
3. **Akshar Corpus & Dictionary Pipelines (`corpus/`, `tools/`):**
   - SHA-256 integrity bypasses, untrusted data-tier elevation (e.g. unverified/generated entries entering `human-verified`), or malicious input handling
4. **Upstream FlorisBoard Vulnerabilities:**
   - Coordinated responsibly with upstream FlorisBoard maintainers where applicable.

See [docs/THREAT_MODEL.md](docs/THREAT_MODEL.md) and [docs/LAB_MODERATION.md](docs/LAB_MODERATION.md) for detailed threat modeling and moderation controls.
