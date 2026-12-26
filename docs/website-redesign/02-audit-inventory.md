# 02 — Existing Website, Database & Deployment Audit Inventory

- **Audit Date (UTC):** `2026-12-25`
- **Target Domain:** `https://projectakshar.org` (live on Rajlab behind Cloudflare Tunnel)
- **Branch Audited:** `feat/website-interactive-revamp`
- **Current Release Tag in Source & Live:** `v0.9.0-alpha.1`
- **Scope:** Complete pre-rebuild technical audit of `website/`, PostgreSQL schema & migrations, Akshar Language Lab & Word Review flows, CI/CD pipelines, Rajlab production runtime, baseline test/bundle metrics, live HTTP/TTFB probe, and URL preservation contract.

---

## 1. Executive Summary

1. **Zero-UI-Dependency SvelteKit 2 + Svelte 5 Application:** `website/` runs on SvelteKit `^2.15.2`, Svelte `^5.17.0` (runes), `@sveltejs/adapter-node` `^5.2.12` (`precompress: true`), TypeScript `^5.7.3`, and `pg` `^8.13.1` as its **only** runtime npm dependency. There is no Tailwind, CSS framework, icon library, external font CDN, or analytics script.
2. **Two Distinct Community Data Subsystems (8 Production Tables Total):** In addition to the original Akshar Lab tables from `001_init.sql` and `002_domain_tags.sql` (`schema_migrations`, `contributions`, `contribution_votes`, `abuse_reports`, `moderation_events`), migration `003_vocabulary_validation.sql` introduced a second, append-only **Word Review (Vocabulary Validation)** subsystem (`vocab_items`, `vocab_votes`, `vocab_events`) enforced by a PostgreSQL trigger (`vocab_refuse_change()`) that raises an exception on any `UPDATE` or `DELETE` against `vocab_votes` or `vocab_events`. **Both subsystems are already live in production on `https://projectakshar.org`.**
3. **Hardened Pull-Based Production Architecture on Rajlab:** GitHub Actions (`website-publish.yml`) validates, smoke-tests against a real PostgreSQL 16 container (`scripts/ci/smoke-web.sh`), and pushes immutable `ghcr.io/rajsitaula/akshar-web:<sha>` and `:stable` images on merged `main` PRs (`scripts/ci/publish-web.sh`). On `rajlab`, a systemd timer (`akshar-deploy.timer`) polls GHCR every 5 minutes, dumps PostgreSQL (`pg_dump -Fc`), runs `node db/migrate.mjs`, starts a read-only container (`read_only: true`, `cap_drop: ALL`, `127.0.0.1:8090:3000`), verifies `/api/health` (`storage == "postgres"`) and `/`, and auto-rolls back the container image (never the database) on failure.
4. **Hidden Monorepo CI Couplings Discovered:** Three Python CI tools outside `website/` inspect specific files inside `website/`:
   - `tools/provenance/sync.py` generates/checks `website/src/lib/lexiconFacts.json` and fails CI if superseded lexicon word counts appear outside `website/src/routes/changelog/*`.
   - `scripts/wiki/validate.py` checks `website/src/lib/releases.ts` for `CURRENT_RELEASE_TAG` parity with `gradle.properties` and scans `website/src/lib/i18n.ts` and `website/src/routes/download/+page.svelte` for stale hardcoded version tags.
   - `tools/sbom/generate_sbom.py` + `tools/sbom/test_sbom.py` build `akshar-<tag>-website.cdx.json` from `website/package.json` + `website/package-lock.json` and assert `>= 190` deduplicated npm components.
5. **Key Pre-Existing Production & UX Gaps Identified:**
   - **Missing `ADDRESS_HEADER` in `deploy/rajlab/compose.yml`:** Behind local `cloudflared` -> `127.0.0.1:8090`, `@sveltejs/adapter-node` sees the Docker bridge gateway IP for all requests unless `ADDRESS_HEADER=CF-Connecting-IP` is set — causing global IP rate-limit bucket sharing and weakened `IP + User-Agent` HMAC voter separation.
   - **Incomplete Nepali (`ne`) Localization:** `i18n.ts` only translates `nav`, `footer`, `home`, and `common`. Ten full pages (`/about`, `/benchmark`, `/changelog`, `/corpus`, `/developers`, `/docs`, `/licenses`, `/privacy`, `/security`, `/contributors`) plus `+error.svelte` and major sections of `/features` and `/roadmap` are English-only.
   - **Unoptimized Image Assets & Eager Homepage Payload:** `website/static/screenshots/` holds `2.55 MiB` of raw PNG/JPEG files with zero WebP/AVIF derivatives; `/` eagerly loads an `846 KiB` PNG (`akshar-collage.png`) and bundles the full browser transliteration lexicon (`74.85 KiB` gzipped JS on `/`).
   - **`www.projectakshar.org` DNS Unconfigured:** Live `https://projectakshar.org` responds fast (`135.6 ms` TTFB on `/`, `77.2 ms` on `/api/health` via Cloudflare `KTM`), but `www.projectakshar.org` fails DNS resolution (`NXDOMAIN`), and responses lack `Strict-Transport-Security` (HSTS).

---

## 2. Complete `website/` Codebase & Asset Inventory

### 2.1 Build, Config & Container Files

| File | Purpose & Key Technical Facts |
| --- | --- |
| `website/package.json` | Package `akshar-website@0.1.0` (`"type": "module"`, `Apache-2.0`). Scripts: `dev`, `build`, `preview`, `start` (`node build`), `check` (`svelte-kit sync && svelte-check`), `test` (`vitest run`), `db:migrate` (`node db/migrate.mjs`). Runtime deps: `pg@^8.13.1` only. Dev deps: `@sveltejs/adapter-node@^5.2.12`, `@sveltejs/kit@^2.15.2`, `svelte@^5.17.0`, `vite@^6.0.7`, `vitest@^2.1.8`, `svelte-check@^4.1.1`, `typescript@^5.7.3`. |
| `website/svelte.config.js` | Configures `adapter({ out: 'build', precompress: true })` (emits `.gz` and `.br` for immutable client assets and static text assets) and SvelteKit `csp` (`mode: 'auto'`, which injects cryptographic nonces for SSR scripts). CSP directives: `default-src 'self'`; `script-src 'self' https://challenges.cloudflare.com`; `style-src 'self' 'unsafe-inline'`; `img-src 'self' data: blob:`; `font-src 'self' data:`; `connect-src 'self'`; `frame-src https://challenges.cloudflare.com`; `frame-ancestors 'none'`; `object-src 'none'`; `base-uri 'self'`; `form-action 'self'`. |
| `website/vite.config.ts` | Minimal Vite config with `plugins: [sveltekit()]`. No custom chunk splitting or image plugins. |
| `website/vitest.config.ts` | Aliases `$lib` -> `src/lib`; runs `src/**/*.test.ts` in `node` environment. (No browser/DOM component tests currently configured.) |
| `website/tsconfig.json` | Extends `./.svelte-kit/tsconfig.json` in strict mode. |
| `website/Dockerfile` | 4-stage `node:22-bookworm-slim` build (`deps` -> `builder` -> `prod-deps` -> `runner`). Runs as non-root `USER node`, `ENV NODE_ENV=production PORT=3000 HOST=0.0.0.0`, copies `node_modules`, `build`, `db` (so `node db/migrate.mjs` can run from the same image!), and `package.json`. Built-in Docker `HEALTHCHECK` hits `http://127.0.0.1:3000/api/health` every `10s` (`start-period=20s`, `retries=6`). |
| `website/docker-compose.yml` | **Local/self-hosted dev stack only** (NOT used on Rajlab). Builds `website/Dockerfile` locally alongside `postgres:16-alpine` mounting `./db/migrations:/docker-entrypoint-initdb.d:ro`. Uses `PUBLIC_APP_URL` (note: production `deploy/rajlab/compose.yml` sets `PUBLIC_SITE_URL`, and `config.ts` accepts `PUBLIC_SITE_URL || PUBLIC_APP_URL`). |
| `website/.env.example` | Documents `PUBLIC_SITE_URL`, `PUBLIC_APP_URL`, `ORIGIN`, `PORT`, `PUBLIC_GITHUB_REPO_URL`, `DATABASE_URL`, `PUBLIC_TURNSTILE_SITE_KEY`, `TURNSTILE_SECRET_KEY`, `ADMIN_API_TOKEN`, `ADMIN_SESSION_SECRET`. |

### 2.2 Global Shell, Hooks & Styling

| File | Purpose & Key Technical Facts |
| --- | --- |
| `website/src/app.html` | Root HTML shell (`lang="en"`, `<meta name="color-scheme" content="light dark" />`, `<link rel="icon" href="/favicon.svg" type="image/svg+xml" />`, `data-sveltekit-preload-data="hover"`). Note: SSR always emits `<html lang="en">` initially; client `$effect` in `+layout.svelte` updates `document.documentElement.lang` and `dataset.theme` after hydration, while `<div class="app-shell" data-theme={prefs.theme}>` carries SSR theme scoping (except `:root[data-theme='dark']` in `app.css` targets `<html>`, meaning dark-mode visitors get a brief light `:root` background flash before hydration!). |
| `website/src/app.d.ts` | Declares `App.Locals.isAdmin: boolean` and `Window.turnstile` types. |
| `website/src/hooks.server.ts` | Populates `event.locals.isAdmin = verifyAdminRequest(event.request, event.cookies)` on every request and appends four response headers: `X-Content-Type-Options: nosniff`, `Referrer-Policy: strict-origin-when-cross-origin`, `X-Frame-Options: DENY`, `Permissions-Policy: camera=(), microphone=(), geolocation=()`. |
| `website/src/app.css` | `525` lines of global design tokens and utility classes. Light palette (`--bg: #faf7f2`, `--bg-elevated: #ffffff`, `--bg-subtle: #f2ece1`, `--accent: #b91c1c`, `--forest: #166534`, `--amber: #b45309`) and Dark palette (`:root[data-theme='dark']`: `--bg: #111318`, `--bg-elevated: #181c24`, `--accent: #ef4444`, `--forest: #4ade80`, `--amber: #fbbf24`). Container `--max-w: 1140px`. Font stack uses system/installed fonts (`'Inter', 'Noto Sans Devanagari', 'Kohinoor Devanagari', 'Nirmala UI', system-ui, ...`) — **no `@font-face` webfont files are bundled or preloaded**. |
| `website/src/routes/+layout.server.ts` | Reads cookies `akshar_lang` (`'ne' \| 'en'`, default `'en'`) and `akshar_theme` (`'dark' \| 'light'`, default `'light'`), plus `siteConfig: getPublicSiteConfig()` (`appUrl`, `githubRepoUrl`, `turnstileSiteKey`, `turnstileEnabled`). Because root `+layout.server.ts` reads cookies on every page, **every page is dynamically SSR-rendered (`cf-cache-status: DYNAMIC`) and zero routes are statically prerendered**. |
| `website/src/routes/+layout.svelte` | Initializes Svelte 5 runes context (`initPreferences`), sets default `<meta name="description">` and Open Graph tags (`og:image` points to relative `/screenshots/akshar-collage.png`), and renders `<Header />`, `<main>`, `<Footer />`. |
| `website/src/routes/+error.svelte` | Custom error card displaying `HTTP {page.status}` and links to `/`, `/playground`, `/lab` (English-only). |

### 2.3 Client Libraries & Browser Engines (`website/src/lib/`)

| File | Lines | Purpose & Key Technical Facts |
| --- | ---: | --- |
| `engine/phonetics.ts` | 306 | Clean-room Devanagari NFC normalizer (`normalizeDevanagari`), bypass detector (`isBypassedToken` for `@handles`, `#tags`, URLs, emails, numbers, camelCase), Devanagari-to-Romanizer, Levenshtein similarity, and dual-`x` phonetic key generator (`looseKeysForQuery`: chat `x -> chh` छ and Sanskrit `x/kx -> ksh` क्ष). |
| `engine/lattice.ts` | 584 | Weighted beam-search (`BEAM_WIDTH = 44`) phonetic syllable lattice (`generatePhoneticCandidates`) for unseen OOV Romanized Nepali words, including schwa deletion, nasal modifiers, and vocalic `ri` (`ृ`). |
| `engine/lexicon.ts` | 679 | In-memory browser starter lexicon (`RAW_ENTRIES`: ~320 curated Nepali words with informal chat aliases, `RAW_BIGRAMS`: ~78 bigrams, `ENGLISH_CODE_SWITCH_WORDS`: ~195 common English words preserved in Latin). **Note:** This is a lightweight TypeScript demo engine, not the 165,474-word `AKD1` binary lexicon or ONNX `TransliterationLM` shipped in Android APKs. |
| `engine/morphology.ts` | 415 | Productive Nepali nominal vibhakti/plural suffix decomposer (`-harulai`, `-bata`, `-ko`, `-ma`, `-le`, etc.) and consonant/vowel verb inflection generator (`-nuhos`, `-dai`, `-eko`, `-xa`, etc.). |
| `engine/transliterator.ts` | 230 | Top-level `transliterateWord()` and `transliterateSentence(input, overrides)` combining lexicon lookup, morphology, phonetic lattice, prefix completion, bigram boosting, English code-switching, and softmax confidence. Used on `/` and `/playground`. |
| `nepaliUnicodePhonetic.ts` | 686 | Complete 60-key (`11-11-8` grid, 30 Normal + 30 Shift) MPP mobile `nepali_unicode_phonetic` specification, visual-only `U+25CC` (`◌`) keycap helpers (guarantees `0` `U+25CC` emitted into text), code-point-step backspace, Unicode scalar inspector, 6 guided practice words (`हाम्रो`, `नेपाली`, `अक्षर`, `काठमाडौं`, `विद्यालय`, `संविधान`), and `AKSHAR_LAYOUT_COMPARISON` (6 layouts). |
| `qr.ts` | 464 | Zero-dependency ISO/IEC 18004 QR Code encoder (Versions 1–10, Byte mode, ECC Level M, GF(256) Reed-Solomon, 8-mask penalty evaluation) rendering crisp SVG path data for the F-Droid repository QR code on `/download`. |
| `releases.ts` | 225 | Single source of truth for `CURRENT_RELEASE_TAG` (`'v0.9.0-alpha.1'`), `PLAY_CLOSED_TESTING`, `FDROID_DISTRIBUTION` (including pinned repo SHA-256 fingerprint), `RELEASE_CHANNELS` (`alpha`, `beta`, `stable`), `RELEASE_ARTIFACTS` (`offline`, `voice` [Offline Complete], `full`), and GitHub release/blob/tree URL builders. **Checked by `scripts/wiki/validate.py`!** |
| `lexiconFacts.json` | 314 | **Auto-generated by `tools/provenance/sync.py`** from `app/src/main/assets/ime/dict/ne_NP/PROVENANCE.json` (`165,474` entries, `4.44 MiB` AKD1, 33 source attributions, quarantine disclosure for `v0.5.0-alpha.1`–`v0.8.0-alpha.1`). Read by `/corpus`, `/licenses`, and `/roadmap`. **Must never be edited by hand or deleted.** |
| `screenshots.ts` | 199 | Bilingual metadata and dimensions for `HERO_COLLAGE_GRAPHIC` (`1884×1112`), `LAYOUTS_STRIP_GRAPHIC` (`1600×650`), and 7 `ANDROID_SCREENSHOTS` (`923×2000`: `bakaman`, `romanized`, `alphabet`, `bs-date`, `snippets`, `quick-actions`, `emoji`). |
| `playgroundReport.ts` | 97 | Builds and parses `/lab/transliteration?romanized=...&observed=...&context=...` (plus legacy `?roman=` and `?suggested=`) for 1-click wrong-transliteration reporting without auto-submitting or pre-checking CC0 consent. |
| `labTaxonomy.ts` | 165 | `LAB_DOMAIN_OPTIONS` (5 active tags + 4 legacy tags), `PART_OF_SPEECH_OPTIONS` (8 POS categories), `formatMeaningPos()`, and `DEVANAGARI_HELPER_GROUPS` (25 tap-to-insert Devanagari marks, conjuncts, and digits `०–९`). |
| `vocabTaxonomy.ts` | 237 | Browser-safe taxonomy for Word Review: 7 `VOCAB_TASKS` (`validity`, `spelling_report`, `regional`, `preferred_spelling`, `example_sentence`, `romanization`, `morph_form`), 15 `VocabChoice` options (`needsSignoff` metadata), and 18 `REGION_OPTIONS` (10 Glottolog 5.4 varieties, 7 Nepal provinces, `other`). |
| `formHelpers.ts` | 64 | `insertTextAtCursor()` for the Devanagari tap helper and `mergeAlternativeSpellings()` chip-draft merger. |
| `i18n.ts` | 180 | `Locale` (`'en' \| 'ne'`), `ThemeMode` (`'light' \| 'dark'`), `COPY` dictionary (only covers `nav`, `footer`, `home`, `common`), and `pickText(locale, en, ne)`. **Checked by `scripts/wiki/validate.py`!** |
| `preferences.svelte.ts` | 48 | Svelte 5 `$state` class `PreferencesState` persisting `akshar_lang` and `akshar_theme` in 1-year `SameSite=Lax` first-party cookies. |

### 2.4 Reusable Svelte Components (`website/src/lib/components/`)

| Component | Lines | Used On | Purpose |
| --- | ---: | --- | --- |
| `Header.svelte` | 270 | `+layout.svelte` (all pages) | Sticky top nav with 8 primary links (`/download`, `/features`, `/playground`, `/lab`, `/corpus`, `/benchmark`, `/developers`, `/docs`), `नेपाली / EN` locale toggle, `☾ / ☀` theme toggle, GitHub external link, and `<960px` mobile drawer (adds `/about` and `/privacy`). |
| `Footer.svelte` | 168 | `+layout.svelte` (all pages) | 4-column footer (brand + FlorisBoard Apache-2.0 credit + privacy badge; Product; Ecosystem; Trust & Legal including `/admin` Moderation link). Note: several link labels in `Footer.svelte` (`Roadmap`, `Changelog`, `About Akshar`, `Privacy Policy`, `Security`, `Licenses & Notices`, `Contributors`) are hardcoded in English rather than using `COPY`. |
| `LabQuickNav.svelte` | 74 | `/lab/{transliteration,dictionary,sentences,verify,words,words/suggest}` | Sub-navigation pill bar across the 5 Lab tasks + `No account needed · CC0-1.0 Open Data` badge. |
| `TurnstileWidget.svelte` | 84 | `/lab/{transliteration,dictionary,sentences,words,words/suggest}` | Dynamically injects `https://challenges.cloudflare.com/turnstile/v0/api.js?render=explicit` when `siteKey` is non-empty, handles `resetKey` after form submit, or renders a local/dev notice callout when unconfigured. |
| `AlternativeSpellingsInput.svelte` | 212 | `/lab/{transliteration,dictionary,sentences}` | Multi-chip tag input supporting Enter/comma/paste splitting, NFC normalization, case-insensitive deduplication, and Backspace chip removal. |
| `DevanagariHelperStrip.svelte` | 176 | `/lab/{transliteration,dictionary,sentences,verify,words,words/suggest}` | Collapsible virtual key strip for inserting Devanagari combining marks (`ँ ं ् ः ।`), conjuncts (`क्ष त्र ज्ञ ऋ ङ ञ ण श ष ळ`), and Nepali digits (`०–९`) without losing input caret focus. |
| `NepaliLayoutComparison.svelte` | 166 | `/features` | Bilingual comparison table of Akshar's 5 Nepali layouts + English US, highlighting 100% NFC Unicode Devanagari output parity. |
| `NepaliUnicodePhoneticPreview.svelte` | 1,170 | `/playground` (`?tab=phonetic`), `/features` (`#unicode-phonetic-preview`) | Full interactive 60-key `11-11-8` virtual keyboard with Normal / 1-tap Shift / Shift Lock / physical `Shift` listener, guided step-by-step word practice, live NFC output, and collapsible Unicode code-point inspector. Largest component CSS/JS footprint in the app. |
| `ScreenshotGallery.svelte` | 527 | `/features` (`#screenshots`) | 3-panel layouts strip + interactive 7-screenshot phone spotlight explorer with modal lightbox and keyboard navigation (`Escape`, `ArrowLeft`, `ArrowRight`). |

### 2.5 Static Assets, Screenshots & Branding Inventory

| Asset Path | Tracked Location | Dimensions / Format | Raw Size | Notes & Rebuild Considerations |
| --- | --- | --- | ---: | --- |
| `/favicon.svg` | `website/static/favicon.svg` | `64×64` SVG | `443 B` | Crimson `#B91C1C` rounded square using `<text font-family="Noto Sans Devanagari...">अ</text>`. Renders inconsistently on systems lacking Devanagari serif/sans fonts because `अ` is a `<text>` node rather than vector `<path>` outlines. |
| *(Not in `website/static/`)* | `.github/akshar-logo.svg` | `108×108` SVG | `1,329 B` | Official tactile keycap brand mark (`#1B2A4A` navy rounded square, `#FAF6F0`/`#E2DBD0` keycap bevel, `#C8102E` crimson rhododendron shirorekha, pure vector `<path>` Devanagari `अ`). Currently **not** copied into `website/static/` or used in `Header.svelte`! |
| *(Not in `website/static/`)* | `.github/social-preview.png` | `1280×640` PNG | `371 KiB` | Dedicated 2:1 social card in `.github/`, whereas `+layout.svelte` sets `og:image` to relative `/screenshots/akshar-collage.png` (`846 KiB`, `1884×1112`, relative URL instead of absolute `https://projectakshar.org/...`). |
| `/screenshots/akshar-collage.png` | `website/static/screenshots/` | `1884×1112` PNG | `846 KiB` | Loaded `loading="eager"` above the fold on `/` and `loading="lazy"` on `/download`. Prime candidate for responsive AVIF/WebP optimization. |
| `/screenshots/akshar-layouts-strip.png` | `website/static/screenshots/` | `1600×650` PNG | `408 KiB` | Loaded `loading="eager"` on `/features`. |
| `/screenshots/akshar-bakaman.jpg` | `website/static/screenshots/` | `923×2000` JPEG | `216 KiB` | Physical-device capture: Traditional Bakaman + Welcome Home. |
| `/screenshots/akshar-emoji.jpg` | `website/static/screenshots/` | `923×2000` JPEG | `216 KiB` | Physical-device capture: Emoji Picker & CLDR v48 Nepali search. |
| `/screenshots/akshar-alphabet.jpg` | `website/static/screenshots/` | `923×2000` JPEG | `209 KiB` | Physical-device capture: Direct Nepali Alphabet (Varnamala). |
| `/screenshots/akshar-snippets.jpg` | `website/static/screenshots/` | `923×2000` JPEG | `197 KiB` | Physical-device capture: Nepali Quick Snippets (Wakyansa). |
| `/screenshots/akshar-romanized.jpg` | `website/static/screenshots/` | `923×2000` JPEG | `192 KiB` | Physical-device capture: Romanized Nepali layout. |
| `/screenshots/akshar-bs-date.jpg` | `website/static/screenshots/` | `923×2000` JPEG | `171 KiB` | Physical-device capture: Bikram Sambat Date (Miti) panel. |
| `/screenshots/akshar-quick-actions.jpg` | `website/static/screenshots/` | `923×2000` JPEG | `157 KiB` | Physical-device capture: Quick Actions & Resize overflow. |

> **Note:** Identical copies of the 9 screenshot files exist in `docs/assets/screenshots/` (generated via `scripts/brand/generate_screenshot_collage.py`). `website/lib/releases.test.ts` explicitly asserts that every file referenced in `website/src/lib/screenshots.ts` exists on disk under `website/static/` with positive dimensions.

### 2.6 Bilingual (`en` / `ne`) Coverage Audit

- **Fully bilingual (`en` + `ne`):** `/`, `/download`, `/playground`, `/lab`, `/lab/transliteration`, `/lab/dictionary`, `/lab/sentences`, `/lab/verify`, `/lab/words`, `/lab/words/suggest`, and components `Header`, `LabQuickNav`, `AlternativeSpellingsInput`, `DevanagariHelperStrip`, `NepaliLayoutComparison`, `NepaliUnicodePhoneticPreview`, `ScreenshotGallery`.
- **Partially bilingual (hero/headings translated, data tables/cards English-only):** `/features` (`featureCards`, `availabilityRows`, `editionRows` are English-only), `/roadmap` (`focusAllocation`, `phases` are English-only), `Footer.svelte` (7 link labels + copyright line English-only), `TurnstileWidget.svelte` (dev-mode callout English-only).
- **100% English-only (zero `pickText` / `COPY` usage):** `/about`, `/benchmark`, `/changelog`, `/corpus`, `/developers`, `/docs`, `/licenses`, `/privacy`, `/security`, `/contributors`, `/admin`, `/admin/vocabulary`, `+error.svelte`, and all `<title>` / `<meta name="description">` / Open Graph tags.

---

## 3. Database Schema, Migrations & Production Data Invariants

### 3.1 Migration Runner (`website/db/migrate.mjs`)

- Connects via `process.env.DATABASE_URL` (exits `1` if unset).
- Ensures `schema_migrations (version TEXT PRIMARY KEY, applied_at TIMESTAMPTZ NOT NULL DEFAULT NOW())` exists.
- Reads all `*.sql` files in `website/db/migrations/` sorted lexicographically (`001_init.sql`, `002_domain_tags.sql`, `003_vocabulary_validation.sql`).
- Skips versions already present in `schema_migrations`; applies each new `.sql` file inside an explicit `BEGIN ... COMMIT` transaction (rolling back on error) and inserts its filename into `schema_migrations`.
- Each `.sql` file also ends with `INSERT INTO schema_migrations (version) VALUES ('...') ON CONFLICT (version) DO NOTHING;` so fresh `docker-entrypoint-initdb.d` initialization and `db/migrate.mjs` stay consistent.

### 3.2 Complete Production Table Catalog (8 Tables — ALL MUST BE PRESERVED)

#### Table 1: `schema_migrations` (`001_init.sql`)
- **Columns:** `version TEXT PRIMARY KEY`, `applied_at TIMESTAMPTZ NOT NULL DEFAULT NOW()`.
- **Invariant:** Existing migration filenames (`001_init.sql`, `002_domain_tags.sql`, `003_vocabulary_validation.sql`) must never be renamed, deleted, or modified incompatibly. New schema changes must be added as `004_*.sql`+.

#### Table 2: `contributions` (`001_init.sql`, altered by `002_domain_tags.sql`)
- **Purpose:** Community submissions for Romanized transliteration pairs, Nepali dictionary words, and parallel sentences.
- **Columns & Constraints:**
  - `id TEXT PRIMARY KEY` (generated as `ctr_<16-hex>`)
  - `kind TEXT NOT NULL CHECK (kind IN ('transliteration', 'dictionary', 'sentence'))`
  - `status TEXT NOT NULL DEFAULT 'pending' CHECK (status IN ('pending', 'verified', 'rejected', 'disputed'))`
  - `romanized_input TEXT`
  - `devanagari_text TEXT NOT NULL`
  - `alternative_spellings JSONB NOT NULL DEFAULT '[]'::jsonb` (JSON array of strings)
  - `meaning_pos TEXT`
  - `usage_example TEXT`
  - `sentence_tag TEXT CHECK (sentence_tag IS NULL OR sentence_tag IN ('everyday', 'colloquial', 'formal', 'mixed_nepali_english', 'geography', 'standard', 'mixed-nepali-english', 'regional', 'literary'))` *(expanded in `002_domain_tags.sql` — includes both current underscore tags and legacy hyphen/literary tags)*
  - `context_note TEXT`
  - `contributor_handle TEXT`
  - `is_anonymous BOOLEAN NOT NULL DEFAULT TRUE`
  - `cc0_consent BOOLEAN NOT NULL CHECK (cc0_consent = TRUE)`
  - `content_hash TEXT NOT NULL UNIQUE` (SHA-256 of canonical `{kind, roman, deva, tag}`)
  - `confirm_count INTEGER NOT NULL DEFAULT 0 CHECK (confirm_count >= 0)`
  - `reject_count INTEGER NOT NULL DEFAULT 0 CHECK (reject_count >= 0)`
  - `report_count INTEGER NOT NULL DEFAULT 0 CHECK (report_count >= 0)`
  - `moderator_note TEXT`
  - `created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()`
  - `updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()`
  - `verified_at TIMESTAMPTZ`
- **Indexes:** `idx_contributions_status_created (status, created_at DESC)`, `idx_contributions_kind_status (kind, status)`, partial index `idx_contributions_verified_handle (contributor_handle) WHERE status = 'verified' AND contributor_handle IS NOT NULL AND is_anonymous = FALSE`.

#### Table 3: `contribution_votes` (`001_init.sql`, altered by `003_vocabulary_validation.sql`)
- **Purpose:** Peer verification votes on `contributions`.
- **Columns & Constraints:**
  - `id TEXT PRIMARY KEY` (`vot_<16-hex>`)
  - `contribution_id TEXT NOT NULL REFERENCES contributions(id) ON DELETE CASCADE`
  - `voter_fingerprint TEXT NOT NULL` (24-hex HMAC-SHA256 of `ip|userAgent`)
  - `vote_type TEXT NOT NULL CHECK (vote_type IN ('verify', 'reject', 'correction', 'unsure'))` *(`'unsure'` added in `003_vocabulary_validation.sql`)*
  - `suggested_correction TEXT`
  - `comment TEXT`
  - `created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()`
  - `UNIQUE (contribution_id, voter_fingerprint)`
- **Indexes:** `idx_contribution_votes_contribution (contribution_id, created_at DESC)`.

#### Table 4: `abuse_reports` (`001_init.sql`)
- **Purpose:** Community abuse/PII flags on `contributions`.
- **Columns & Constraints:**
  - `id TEXT PRIMARY KEY` (`rpt_<16-hex>`)
  - `contribution_id TEXT NOT NULL REFERENCES contributions(id) ON DELETE CASCADE`
  - `reporter_fingerprint TEXT NOT NULL`
  - `reason TEXT NOT NULL CHECK (reason IN ('spam', 'pii', 'abusive', 'wrong_language', 'copyright', 'other'))`
  - `details TEXT`
  - `resolved BOOLEAN NOT NULL DEFAULT FALSE`
  - `created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()`
- **Indexes:** `idx_abuse_reports_open (resolved, created_at DESC)`.

#### Table 5: `moderation_events` (`001_init.sql`)
- **Purpose:** Audit log of submission, consensus transitions, abuse quarantines, and admin actions on `contributions`.
- **Columns & Constraints:**
  - `id TEXT PRIMARY KEY` (`evt_<16-hex>`)
  - `contribution_id TEXT NOT NULL REFERENCES contributions(id) ON DELETE CASCADE`
  - `actor TEXT NOT NULL`
  - `action TEXT NOT NULL`
  - `previous_status TEXT`
  - `new_status TEXT NOT NULL`
  - `reason TEXT`
  - `created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()`
- **Indexes:** `idx_moderation_events_created (created_at DESC)`.

#### Table 6: `vocab_items` (`003_vocabulary_validation.sql`)
- **Purpose:** Word-level community suggestions and maintainer-imported vocabulary validation items (`/lab/words`, `/admin/vocabulary`).
- **Columns & Constraints:**
  - `id TEXT PRIMARY KEY` (`voc_<16-hex>`)
  - `task TEXT NOT NULL CHECK (task IN ('validity', 'spelling_report', 'regional', 'preferred_spelling', 'example_sentence', 'romanization', 'morph_form'))`
  - `unit TEXT NOT NULL CHECK (unit IN ('word', 'phrase', 'pair'))`
  - `word TEXT NOT NULL`
  - `candidates JSONB NOT NULL DEFAULT '[]'::jsonb`
  - `roman TEXT`, `stem TEXT`, `sentence TEXT`, `region TEXT`, `variety TEXT`, `note TEXT`
  - `origin TEXT NOT NULL CHECK (origin IN ('community', 'maintainer_import'))`
  - `import_id TEXT UNIQUE`
  - `import_data JSONB` (maintainer-only TSV metadata; never exposed to public API)
  - `contributor_handle TEXT`
  - `is_anonymous BOOLEAN NOT NULL DEFAULT TRUE`
  - `cc0_consent BOOLEAN NOT NULL`
  - `content_hash TEXT NOT NULL UNIQUE`
  - `near_key TEXT NOT NULL` (collision key across joiners, hraswa/dirgha, चंद्रबिन्दु/अनुस्वार, ब/व, श/ष/स)
  - `report_count INTEGER NOT NULL DEFAULT 0 CHECK (report_count >= 0)`
  - `status TEXT NOT NULL DEFAULT 'pending' CHECK (status IN ('pending', 'awaiting_signoff', 'disputed', 'verified', 'rejected'))`
  - `decision JSONB` (`{ choice, value }`)
  - `basis TEXT CHECK (basis IS NULL OR basis IN ('community_consensus', 'maintainer_signed_off', 'maintainer_decision'))`
  - `signoff_by TEXT`, `signoff_at TIMESTAMPTZ`, `decided_at TIMESTAMPTZ`
  - `round INTEGER NOT NULL DEFAULT 1 CHECK (round >= 1)`
  - `offensive BOOLEAN NOT NULL DEFAULT FALSE`
  - `hidden BOOLEAN NOT NULL DEFAULT FALSE`
  - `flags JSONB NOT NULL DEFAULT '[]'::jsonb` (`burst_agreement`, `near_duplicate`, `malformed`, `word_not_in_sentence`)
  - `created_at TIMESTAMPTZ NOT NULL`, `updated_at TIMESTAMPTZ NOT NULL`
  - Table check: `CHECK (origin = 'maintainer_import' OR cc0_consent = TRUE)` (imported items intentionally have `cc0_consent = FALSE`!).
- **Indexes:** `idx_vocab_items_status_task (status, task)`, `idx_vocab_items_near_key (task, near_key)`.

#### Table 7: `vocab_votes` (`003_vocabulary_validation.sql`) — **APPEND-ONLY TRIGGER**
- **Purpose:** Per-round reviewer judgements on `vocab_items`.
- **Columns & Constraints:**
  - `id TEXT PRIMARY KEY` (`vvt_<16-hex>`)
  - `item_id TEXT NOT NULL REFERENCES vocab_items(id)` *(no `ON DELETE CASCADE`!)*
  - `round INTEGER NOT NULL`
  - `voter_fingerprint TEXT NOT NULL`
  - `choice TEXT NOT NULL`
  - `value TEXT`
  - `offensive BOOLEAN NOT NULL DEFAULT FALSE`
  - `comment TEXT`
  - `created_at TIMESTAMPTZ NOT NULL`
  - `UNIQUE (item_id, round, voter_fingerprint)`
- **Trigger:** `BEFORE UPDATE OR DELETE ON vocab_votes FOR EACH ROW EXECUTE FUNCTION vocab_refuse_change()` -> raises `vocab_votes is append-only`.

#### Table 8: `vocab_events` (`003_vocabulary_validation.sql`) — **APPEND-ONLY TRIGGER**
- **Purpose:** Immutable state-transition history for `vocab_items` (powers audit history and `admin_revert`).
- **Columns & Constraints:**
  - `seq BIGSERIAL PRIMARY KEY`
  - `id TEXT NOT NULL UNIQUE` (`vev_<16-hex>`)
  - `item_id TEXT NOT NULL REFERENCES vocab_items(id)` *(no `ON DELETE CASCADE`!)*
  - `actor TEXT NOT NULL`
  - `action TEXT NOT NULL`
  - `before_state JSONB` (nullable for initial creation)
  - `after_state JSONB NOT NULL`
  - `detail JSONB NOT NULL DEFAULT '{}'::jsonb`
  - `reason TEXT`
  - `created_at TIMESTAMPTZ NOT NULL`
- **Indexes:** `idx_vocab_events_item (item_id, seq)`.
- **Trigger:** `BEFORE UPDATE OR DELETE ON vocab_events FOR EACH ROW EXECUTE FUNCTION vocab_refuse_change()` -> raises `vocab_events is append-only`.

### 3.3 Storage Layer & Critical Invariants (`db.ts` & `vocabDb.ts`)

1. **Dual Connection Pools:** `PostgresContributionStore` (`db.ts`) creates a `pg.Pool` with `max: 10`, `connectionTimeoutMillis: 3000`, `query_timeout: 3000`. `PostgresVocabStore` (`vocabDb.ts`) creates a second `pg.Pool` with `max: 5`, `connectionTimeoutMillis: 3000`, `query_timeout: 10_000`. Both attach `pool.on('error', ...)` so PostgreSQL restarts return HTTP `503` on `/api/health` instead of crashing the Node process (tested explicitly by `scripts/ci/smoke-web.sh`!).
2. **In-Memory Dev Fallback vs Production Enforcement:** When `DATABASE_URL` is unset, `getStore()` returns `InMemoryContributionStore({ seed: true })` (6 sample rows) and `getVocabStore()` returns `InMemoryVocabStore()`. In production, `deploy/rajlab/compose.yml` sets `AKSHAR_REQUIRE_POSTGRES="true"`, causing `GET /api/health` to return HTTP `503` if `store.mode !== 'postgres'` or if `SELECT 1 FROM contributions LIMIT 0` fails.
3. **Expand/Contract Migration Rule:** Because `deploy/rajlab/deploy.sh` runs `node db/migrate.mjs` **before** swapping the `website` container — and `--rollback` rolls back **only** the Docker image without restoring the database — **no new migration may drop, rename, or tighten constraints on columns read/written by the currently deployed `stable` image**.
4. **Cross-Table Export Dependency:** `vocabExport.ts` (`GET /api/admin/vocabulary/export`) reads from **both** `VocabStore` (`vocab_items` + `vocab_votes`) **and** `ContributionStore` (`contributions` where `kind = 'dictionary'`, `contribution_votes`, `moderation_events`) to emit `task: "missing_word"` decisions alongside word-review decisions, adhering to `corpus/schemas/community_vocabulary_decision.schema.json`.
5. **Hash & Fingerprint Stability:**
   - Changing `computeContentHash()` (`validation.ts`) or `contentHashOf()` (`vocabulary.ts`) would allow duplicate inserts of already-stored rows.
   - Changing `deriveClientFingerprint()` (`auth.ts`, HMAC-SHA256 keyed by `ADMIN_SESSION_SECRET || 'akshar-lab-fingerprint-v1'` over `${ip}|${userAgent.slice(0, 120)}`) would allow prior voters to double-vote on open items.

---

## 4. Language Lab Flows, Moderation, Auth, Turnstile & Rate Limiting

### 4.1 Public Submission & Review Flows

| Flow | UI Route(s) | API Endpoint(s) | Turnstile? | Rate Limit Bucket | CC0 Checkbox? | Key Validation & Consensus Rules |
| --- | --- | --- | :---: | --- | :---: | --- |
| Submit Romanized Pair / Wrong-Word Report | `/lab/transliteration` (prefill from `/playground`) | `POST /api/contributions` (`kind: 'transliteration'`) | **Yes** | `submit` (12 / 10m) | **Yes** | Latin input `<=80`, Devanagari `<=120`, `<=12` alts, NFC + collapse `््`, PII/spam block, SHA-256 `content_hash` dedup (`409`). |
| Submit Dictionary Word | `/lab/dictionary` | `POST /api/contributions` (`kind: 'dictionary'`) | **Yes** | `submit` (12 / 10m) | **Yes** | Strict `normalizeNepali` + `checkNepaliEntry` (`devanagari.ts`, mirrors `process_vocabulary.py`: fake-vowel fix, mark reordering, ZWJ/ZWNJ halanta rules, rejects digits/dandas/non-Devanagari), `<=80` chars, `<=10` alts, meaning/POS `<=240`, example `<=320`. |
| Submit Parallel Sentence | `/lab/sentences` | `POST /api/contributions` (`kind: 'sentence'`) | **Yes** | `submit` (12 / 10m) | **Yes** | Romanized `3..400` chars (must have Latin), Devanagari `3..500` chars, `<=8` alts, required `sentenceTag`. |
| Browse & Vote on Contributions | `/lab/verify` | `GET /api/contributions`, `POST /api/contributions/[id]/vote` | **No** | `vote` (45 / 10m) | **No** | One vote per `(contribution_id, voter_fingerprint)`: `verify`, `reject`, `correction` (requires `suggestedCorrection <=300`), or `unsure` (no state change). `>=3` verify & `0` reject -> `verified`; `>=3` reject & `0` verify -> `rejected`; conflict (`2/1` or `1/2`) or `correction` -> `disputed`; `>=2` rejects or `correction` on `verified` -> reopens to `disputed`. |
| Flag Contribution Abuse / PII | `/lab/verify` | `POST /api/contributions/[id]/report` | **No** | `report` (10 / 10m) | **No** | Reasons: `spam`, `pii`, `abusive`, `wrong_language`, `copyright`, `other`. Single `pii` report or `>=2` total reports immediately quarantines `pending`/`verified` to `disputed` (`verified_at = null`). |
| Suggest Word Review Item | `/lab/words/suggest` | `POST /api/vocabulary` | **Yes** | `submit` (12 / 10m) | **Yes** | 6 suggestable tasks (`spelling_report`, `regional`, `preferred_spelling`, `example_sentence`, `romanization`, `morph_form`; `validity` is maintainer-import only). Flags `near_duplicate` via `nearKey` without blocking; hides self-flagged offensive sentences from public view. |
| Answer Word Review Question | `/lab/words` | `GET /api/vocabulary`, `POST /api/vocabulary/[id]/vote` | **Yes** | `vote` (45 / 10m) | **Yes** | Blind queue (no tallies/identities/import notes exposed; `candidates` sorted; fewest-vote items served first; excludes items already answered in current `round`). `>=3` unanimous decisive answers -> `verified` (or `rejected` for `unnatural` sentence), **unless** choice `needsSignoff` (removes/demotes word), item is `offensive`, or votes arrived within `10 min` (`burst_agreement`) -> held in `awaiting_signoff`. Disagreement at `>=3` decisive answers -> `disputed`. |
| Flag Word Review Item | `/lab/words` | `POST /api/vocabulary/[id]/report` | **No** | `report` (10 / 10m) | **No** | Deduplicated per reporter via `vocab_events`; single `pii`/`abusive` report or `>=2` other reports sets `hidden = true` and moves non-rejected item to `disputed`. |

### 4.2 Automated PII & Spam Defenses (`validation.ts`)

- **Nepali Digit De-obfuscation:** Converts Devanagari digits `०–९` (`U+0966..U+096F`) to ASCII `0–9` before running PII regexes so phone/card numbers typed in Nepali digits are caught.
- **PII Blockers (returns HTTP `422`, `code: 'pii_detected'`):**
  - Emails (`user@domain.tld`)
  - Nepal mobile numbers (`+977` / `00977` / `0` + `96/97/98xxxxxxxx`) and international/generic phone formats
  - 13–19 digit payment card / numeric ID sequences
  - Secret assignments (`password=`, `api_key:`, `otp=`, `pin:`) and token prefixes (`ghp_`, `github_pat_`, `sk-`, `AKIA`, `Bearer ...`, JWT `eyJ...`)
- **Spam Blockers (returns HTTP `400`):** Control characters, `>=8` identical consecutive characters, `>=2` URLs, standalone short URLs (`<40` chars), and any URL at all in Word Review inputs.

### 4.3 Admin Authentication & Maintainer Consoles (`/admin` & `/admin/vocabulary`)

- **Authentication (`auth.ts`):**
  - Single shared server secret `ADMIN_API_TOKEN` compared via `crypto.timingSafeEqual(sha256(a), sha256(b))` (eliminates length-leak timing side channels). Fails closed (`503`) if `ADMIN_API_TOKEN` is unset.
  - `POST /api/admin/login` (rate-limited: `8` attempts / `15 min` per IP) issues cookie `akshar_admin_session` containing `base64url(JSON({ role: 'admin', exp, nonce })).hmacSha256(ADMIN_SESSION_SECRET)` with `HttpOnly`, `SameSite=Strict`, `Path=/`, `Max-Age=43200` (12 hours), and `Secure` when `url.protocol === 'https:'`.
  - CLI/automation endpoints also accept `Authorization: Bearer <ADMIN_API_TOKEN>` on every `/api/admin/**` request (`verifyAdminRequest` in `hooks.server.ts`).
- **Maintainer Capabilities:**
  - `/admin`: Triage `disputed` + `pending` contributions (`verify`, `reject`, `dispute`, `restore_pending`), inspect open abuse reports (auto-resolved on `verify`/`reject`) and audit events, download verified-only CC0 JSONL (`GET /api/admin/export[?kind=...]`).
  - `/admin/vocabulary`: Triage `awaiting_signoff` + `disputed` + `pending` word items (`sign_off`, `decide`, `reject`, `dispute`, `reopen` [increments `round`], `revert` [restores `before_state` of a chosen `eventId`, requires `reason`], `hide`, `unhide`, `clear_offensive`), upload TSV review queues (`POST /api/admin/vocabulary/import`, `text/tab-separated-values`, `<=512 KB`, `<=2000` rows), and download validated decisions JSONL + dataset manifest (`GET /api/admin/vocabulary/export[?format=manifest]`).

### 4.4 Cloudflare Turnstile & Rate Limiter Audit Notes

1. **Turnstile (`turnstile.ts`):** Calls `https://challenges.cloudflare.com/turnstile/v0/siteverify` when `TURNSTILE_SECRET_KEY` is set. Both `PUBLIC_TURNSTILE_SITE_KEY` and `TURNSTILE_SECRET_KEY` are required (`:?`) in `deploy/rajlab/compose.yml`. Notice that CSP in `svelte.config.js` **must** continue allowing `script-src https://challenges.cloudflare.com` and `frame-src https://challenges.cloudflare.com`.
2. **In-Memory Rate Limiter (`rateLimit.ts`):** `SlidingWindowRateLimiter` (`maxBuckets: 10_000`) lives in Node process memory (resets on container redeploy; acceptable for single-container Rajlab deployment).
3. **CRITICAL FINDING — Missing `ADDRESS_HEADER` in `deploy/rajlab/compose.yml`:**
   - `@sveltejs/adapter-node` only trusts proxy IP headers when `ADDRESS_HEADER` (and `XFF_DEPTH` if using `X-Forwarded-For`) is set in the container environment.
   - `deploy/rajlab/compose.yml` currently sets `ORIGIN=https://projectakshar.org` (which ensures `url.protocol === 'https:'` for `Secure` admin cookies and SvelteKit CSRF origin checks), **but does NOT set `ADDRESS_HEADER=cf-connecting-ip`**.
   - Without `ADDRESS_HEADER=cf-connecting-ip`, `event.getClientAddress()` returns the Docker bridge peer IP (`172.x.0.1`) for **every** visitor routed through `cloudflared -> 127.0.0.1:8090`. Consequently:
     1. A single user submitting 12 items in 10 minutes rate-limits **all** visitors globally (`submit:172.x.0.1`).
     2. Two distinct reviewers on different networks who happen to share the same browser `User-Agent` string collide on `voterFingerprint` (`HMAC(ip|ua)`) and receive `409 already_voted`!
   - Because port `8090` is bound strictly to `127.0.0.1:8090` on Rajlab and only reachable via the local `cloudflared` daemon, setting `ADDRESS_HEADER=cf-connecting-ip` in `deploy/rajlab/compose.yml` is safe against direct header spoofing (noted as an open deployment checklist item in `docs/linguistics/COMMUNITY_VALIDATION.md:104`).

---

## 5. Deployment, CI/CD & Rajlab Infrastructure Audit

### 5.1 GitHub Actions & Monorepo CI Gates

| Workflow / Script | Trigger | Exact Contract That Must Not Break |
| --- | --- | --- |
| `.github/workflows/website-publish.yml` | PR & push to `main` touching `website/**`, `deploy/rajlab/**`, `scripts/ci/{publish,smoke}-web.sh`, `core/**`, or Gradle root files | Runs `npm ci`, `npm run check`, `npm test`, `npm run build` in `website/` on Node 22, then runs `bash scripts/ci/smoke-web.sh`. On `push` to `main`, runs `bash scripts/ci/publish-web.sh`. |
| `scripts/ci/smoke-web.sh` | Called by `website-publish.yml` & `publish-web.sh` | Builds `website/Dockerfile` (`linux/amd64`) with OCI labels (`source`, `title`, `licenses`, `version` read from `./website/package.json`, `revision`), boots `deploy/rajlab/compose.yml` on port `18090`, runs `node db/migrate.mjs` **twice** (idempotency check!), asserts `GET /api/health` returns JSON with `ok == true` and `storage == "postgres"`, asserts `GET /` returns HTTP 200, **stops `postgres`, and asserts `GET /api/health` returns HTTP `503` within 10s**. |
| `scripts/ci/publish-web.sh` | `push` to `main` in `Rajsitaula/akshar` | Verifies commit `$GITHUB_SHA` is the merge commit of a merged PR to `main` via GitHub API, checks `git merge-base --is-ancestor` against current `ghcr.io/rajsitaula/akshar-web:stable`, pushes write-once `:<sha>` tag, and promotes `:stable`. |
| `.github/workflows/android.yml` (`website-and-lab-ci` + SBOM/Wiki jobs) | PR & push via `scripts/ci/changed_components.py` | Runs `npm ci && npm run check && npm test && npm run build` in `website/`, plus monorepo checks: `tools/provenance/sync.py --check`, `scripts/wiki/validate.py`, and `tools/sbom/generate_sbom.py` / `test_sbom.py`. |
| `.github/workflows/release.yml` | Release tag `v*` | Publishes `akshar-${TAG}-website.cdx.json` CycloneDX 1.5 SBOM generated from `website/package.json` and `website/package-lock.json`. |

### 5.2 Rajlab Production Runtime & Rollback Contract (`deploy/rajlab/*`)

1. **Systemd Polling Timer (`akshar-deploy.timer` & `akshar-deploy.service`):**
   - Fires `2min` after boot and every `5min` after unit completion (`AccuracySec=15s`).
   - Runs `/opt/akshar/deploy.sh` as `root` with `ProtectSystem=strict`, `ProtectHome=read-only`, `PrivateTmp=true`, `NoNewPrivileges=true`, `ReadWritePaths=/var/lib/akshar-deploy`, `TimeoutStartSec=15min`.
   - **Important implication:** `deploy.sh` and `compose.yml` on `/opt/akshar/` are manually installed by the operator and are **not** auto-updated when `website/` changes! Changes to `deploy/rajlab/*` require manual operator installation on Rajlab over Tailscale SSH.
2. **Container Hardening (`deploy/rajlab/compose.yml`):**
   - `website` runs with `read_only: true`, `tmpfs: [/tmp]`, `cap_drop: [ALL]`, `security_opt: [no-new-privileges:true]`, `init: true`, bound strictly to `"127.0.0.1:${AKSHAR_HOST_PORT:-8090}:3000"`.
   - **Important implication for rebuild:** The website server process **cannot write anywhere on the container filesystem except `/tmp`** (ephemeral RAM). Never introduce file-based caches, SQLite files, or runtime asset writes inside `/app`.
   - Persistent data lives exclusively in external Docker volume `akshar-production-pg` mounted into `postgres:16-alpine` (no host port exposed).
3. **Deployment, Healthcheck & Rollback State Machine (`deploy/rajlab/deploy.sh`):**
   - Acquires `/var/lib/akshar-deploy/lock` via `flock -n`.
   - Pulls `ghcr.io/rajsitaula/akshar-web:stable`, resolves immutable `@sha256:<64-hex>` digest, and verifies `linux/amd64`, `org.opencontainers.image.source == https://github.com/Rajsitaula/akshar`, and 40-hex `org.opencontainers.image.revision`.
   - Skips if digest equals `current` (re-activating `current` if `healthy()` fails) or equals `failed` (quarantined digest).
   - Creates a pre-migration custom-format PostgreSQL dump (`pg_dump -U akshar -d akshar_lab -Fc`) under `/var/lib/akshar-deploy/backups/` (retains newest 7 dumps).
   - Marks `pending`, runs `docker compose run --rm --no-deps website node db/migrate.mjs` **(the image MUST keep `/app/db/migrate.mjs` and `/app/db/migrations/*.sql` at that exact path!)**, brings up `website --wait --wait-timeout 150`, and runs `healthy()`:
     1. `GET http://127.0.0.1:8090/api/health` -> HTTP 200 JSON with `ok == true` and `storage == "postgres"`.
     2. `GET http://127.0.0.1:8090/` -> HTTP 200.
   - On failure (or interrupted `pending` state on next run), `rollback` restores the `previous`/`current` image digest and writes the bad digest to `/var/lib/akshar-deploy/failed` so the 5-minute timer will not retry it in a loop. Manual rollback: `sudo bash /opt/akshar/deploy.sh --rollback`.

---

## 6. Baseline Verification, Bundle Sizes & Live `projectakshar.org` Probe

### 6.1 Typecheck, Test & Route Counts (Measured Locally on `feat/website-interactive-revamp`)

- **`npm run check` (`svelte-kit sync && svelte-check`):** `0 errors and 0 warnings`.
- **`npm test` (`vitest run`):**
  - **Test Files:** `13` total (`12 passed`, `1 skipped` — `vocabDb.postgres.test.ts` runs when `AKSHAR_TEST_DATABASE_URL` points to a throwaway PostgreSQL instance).
  - **Test Cases:** `77` total (`73 passed`, `4 skipped`):
    - `src/lib/server/vocabulary.test.ts`: `23` passed
    - `src/lib/engine/parity.test.ts`: `9` passed
    - `src/lib/nepaliUnicodePhonetic.test.ts`: `6` passed
    - `src/lib/server/vocabExport.test.ts`: `6` passed
    - `src/lib/releases.test.ts`: `5` passed
    - `src/lib/server/validation.test.ts`: `5` passed
    - `src/lib/server/vocabRules.test.ts`: `5` passed
    - `src/lib/playgroundReport.test.ts`: `4` passed
    - `src/lib/qr.test.ts`: `3` passed
    - `src/lib/server/contributions.test.ts`: `3` passed
    - `src/routes/api/vocabulary/vocabulary.routes.test.ts`: `3` passed
    - `src/lib/server/rateLimit.test.ts`: `1` passed
    - `src/lib/server/vocabDb.postgres.test.ts`: `4` skipped
- **Route Inventory Count (`42` total routes):**
  - **Public Page Routes:** `22` (all listed in `/sitemap.xml`)
  - **Protected Admin Page Routes:** `2` (`/admin`, `/admin/vocabulary`)
  - **Server/API Endpoints (`+server.ts`):** `18` (`16` under `/api/**` + `/robots.txt` + `/sitemap.xml`, exposing `20` HTTP method handlers)
  - *(Plus `1` root `+layout.svelte` and `1` `+error.svelte` = `26` compiled SvelteKit client nodes `0..25`.)*

### 6.2 Production Build Payload Sizes (`npm run build` -> `website/build/client`)

Build completed in `12.95s` via Vite `6.0.7` + `@sveltejs/adapter-node` (`precompress: true`).

#### Aggregate Asset Totals

| Category | File Count | Raw Bytes | Raw (KiB) | Gzip Bytes | Gzip (KiB) | Brotli Bytes | Brotli (KiB) |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| Client JavaScript (`_app/immutable/**/*.js`) | 57 | 566,306 B | **553.03 KiB** | 214,625 B | **209.59 KiB** | 181,483 B | **177.23 KiB** |
| Client CSS (`_app/immutable/**/*.css`) | 21 | 36,878 B | **36.01 KiB** | 11,605 B | **11.33 KiB** | 9,660 B | **9.43 KiB** |
| **Total Client JS + CSS** | **78** | **603,184 B** | **589.05 KiB** | **226,230 B** | **220.93 KiB** | **191,143 B** | **186.66 KiB** |
| Static Assets (`favicon.svg` + 9 screenshots) | 10 | 2,670,412 B | **2,607.82 KiB** (2.55 MiB) | — | *(binary images)* | — | *(binary images)* |

#### Per-Route Initial JS & CSS Closure Sizes (Root Shell + Route Imports)

| Route | Page Node Chunk (Raw / Gzip) | Total Initial JS (Raw / Gzip / Brotli) | Total Initial CSS (Raw / Gzip) | Payload Observations |
| --- | ---: | ---: | ---: | --- |
| Root Shell (`start` + `app` + `+layout`) | — | 129.90 KiB / **52.22 KiB** / 45.98 KiB | 11.41 KiB / **2.94 KiB** | Baseline Svelte 5 runtime + router + `Header` + `Footer` + `i18n` + `releases`. |
| `/` (Homepage — `nodes/2`) | 16.29 KiB / 5.98 KiB | 198.35 KiB / **74.85 KiB** / 65.07 KiB | 13.51 KiB / **3.67 KiB** | Eagerly pulls `chunks/C5pQCRZu.js` (`39.75 KiB` raw / `13.08 KiB` gz — full browser transliterator + lexicon) + `846 KiB` PNG collage! |
| `/playground` (`nodes/22`) | 13.83 KiB / 5.23 KiB | 218.55 KiB / **81.51 KiB** / 70.76 KiB | 20.58 KiB / **5.22 KiB** | Heaviest JS route: loads **both** Romanized transliterator (`39.75 KiB`) and `NepaliUnicodePhoneticPreview` (`34.34 KiB`) upfront even when only one tab is active. |
| `/features` (`nodes/13`) | 32.43 KiB / 10.46 KiB | 208.62 KiB / **76.63 KiB** / 66.66 KiB | 23.00 KiB / **5.87 KiB** | Heaviest CSS route: bundles `ScreenshotGallery`, `NepaliLayoutComparison`, `NepaliUnicodePhoneticPreview`, and feature tables + `408 KiB` eager PNG strip. |
| `/download` (`nodes/12`) | 32.70 KiB / 11.34 KiB | 174.04 KiB / **66.62 KiB** / 58.19 KiB | 13.96 KiB / **3.75 KiB** | Includes client-side `qr.ts` Reed-Solomon encoder (could be computed in `+page.server.ts` or at build time to save ~10 KiB client JS). |
| `/lab/words` (`nodes/19`) | 16.74 KiB / 6.69 KiB | 164.82 KiB / **66.76 KiB** / 58.42 KiB | 13.24 KiB / **3.73 KiB** | Includes `vocabTaxonomy`, `DevanagariHelperStrip`, `TurnstileWidget`, `LabQuickNav`. |
| `/lab/transliteration` (`nodes/17`) | 16.64 KiB / 6.16 KiB | 161.36 KiB / **65.18 KiB** / 57.14 KiB | 14.15 KiB / **4.06 KiB** | Includes `AlternativeSpellingsInput`, `DevanagariHelperStrip`, `TurnstileWidget`. |
| `/lab/verify` (`nodes/18`) | 20.01 KiB / 7.03 KiB | 161.02 KiB / **64.09 KiB** / 56.17 KiB | 14.46 KiB / **4.01 KiB** | Largest Lab page chunk. |
| `/lab/words/suggest` (`nodes/20`) | 12.63 KiB / 5.15 KiB | 160.72 KiB / **65.22 KiB** / 57.09 KiB | 13.04 KiB / **3.57 KiB** | Word Review suggestion form. |
| `/lab/dictionary` (`nodes/15`) | 13.59 KiB / 5.34 KiB | 159.13 KiB / **64.77 KiB** / 56.84 KiB | 14.06 KiB / **3.96 KiB** | Dictionary word form. |
| `/lab/sentences` (`nodes/16`) | 12.54 KiB / 4.94 KiB | 158.08 KiB / **64.38 KiB** / 56.52 KiB | 14.06 KiB / **3.96 KiB** | Parallel sentence form. |
| `/roadmap` (`nodes/24`) | 8.92 KiB / 4.14 KiB | 150.51 KiB / **59.50 KiB** / 52.33 KiB | 12.17 KiB / **3.25 KiB** | Pulls `lexiconFacts.json` chunk (`13.05 KiB` server / shared client data) for quarantine counts. |
| `/lab` (`nodes/14`) | 18.79 KiB / 6.05 KiB | 148.69 KiB / **58.27 KiB** / 51.04 KiB | 11.76 KiB / **3.18 KiB** | Lab landing hub. |
| `/admin/vocabulary` (`nodes/5`) | 10.56 KiB / 4.33 KiB | 148.39 KiB / **60.00 KiB** / 52.84 KiB | 11.41 KiB / **2.94 KiB** | Protected word-review console. |
| `/corpus` (`nodes/9`) | 6.73 KiB / 3.11 KiB | 148.32 KiB / **58.47 KiB** / 51.51 KiB | 11.55 KiB / **3.08 KiB** | Pulls `lexiconFacts.json`. |
| `/licenses` (`nodes/21`) | 4.89 KiB / 2.35 KiB | 146.48 KiB / **57.71 KiB** / 50.86 KiB | 11.41 KiB / **2.94 KiB** | Pulls `lexiconFacts.json` (33 lexicon source rows). |
| `/changelog` (`nodes/7`) | 16.44 KiB / 6.34 KiB | 146.34 KiB / **58.56 KiB** / 51.35 KiB | 11.55 KiB / **3.08 KiB** | Static release history (`v0.1.0-alpha.1`..`v0.9.0-alpha.1`). |
| `/admin` (`nodes/4`) | 10.39 KiB / 4.01 KiB | 141.27 KiB / **56.74 KiB** / 50.02 KiB | 11.41 KiB / **2.94 KiB** | Protected contribution moderation console. |
| `/about`, `/benchmark`, `/contributors`, `/developers`, `/docs`, `/privacy`, `/security` | 3.69–7.88 KiB / 1.70–3.42 KiB | 133.60–137.78 KiB / **53.92–55.63 KiB** | 11.41–11.65 KiB / **2.94–3.12 KiB** | Lightweight static prose/table pages. |

### 6.3 Live `https://projectakshar.org` Timing & Header Probe (Observed `2026-12-25T16:42:49Z`)

All probes below were executed read-only via `curl` against the live Cloudflare edge (`cf-ray: *-KTM`, Kathmandu datacenter, HTTP/2, `alt-svc: h3=":443"; ma=86400`).

| URL Probed | HTTP Status | Body Size | DNS | TCP | TLS | TTFB (`starttransfer`) | Total Time | `cf-cache-status` | `cache-control` |
| --- | :---: | ---: | ---: | ---: | ---: | ---: | ---: | :---: | --- |
| `https://projectakshar.org/` | `200` | `17,625 B` | `6.7 ms` | `13.1 ms` | `69.5 ms` | **`135.6 ms`** | `137.8 ms` | `DYNAMIC` | *(none)* |
| `https://projectakshar.org/api/health` | `200` | `32 B` | `1.3 ms` | `8.1 ms` | `52.3 ms` | **`77.2 ms`** | `77.9 ms` | `DYNAMIC` | `no-store` |
| `https://projectakshar.org/lab/words` | `200` | `9,532 B` | `1.5 ms` | `5.5 ms` | `48.9 ms` | **`109.0 ms`** | `109.8 ms` | `DYNAMIC` | *(none)* |
| `https://projectakshar.org/favicon.svg` | `200` | `443 B` | `1.5 ms` | `10.4 ms` | `53.5 ms` | **`87.6 ms`** | `88.8 ms` | `EXPIRED` | `max-age=14400` |
| `https://www.projectakshar.org/` | *(error 6)* | `0 B` | — | — | — | — | `31.6 ms` | — | `Could not resolve host: www.projectakshar.org` |

**Observed Live Production Facts:**
1. **Database & Deployment State:** `/api/health` returned `{"ok":true,"storage":"postgres"}`. `/` is already serving `v0.9.0-alpha.1` and `/lab/words` is live (`HTTP 200`), confirming `003_vocabulary_validation.sql` has already been applied to the production `akshar-production-pg` volume! (`favicon.svg` `last-modified: Fri, 25 Dec 2026 16:14:43 GMT` matches the current container build.)
2. **Observed Security Headers on `/`:**
   - `content-security-policy: default-src 'self'; frame-src https://challenges.cloudflare.com; connect-src 'self'; font-src 'self' data:; img-src 'self' data: blob:; object-src 'none'; script-src 'self' https://challenges.cloudflare.com 'nonce-<base64>'; style-src 'self' 'unsafe-inline'; base-uri 'self'; form-action 'self'; frame-ancestors 'none'`
   - `permissions-policy: camera=(), microphone=(), geolocation=()`
   - `referrer-policy: strict-origin-when-cross-origin`
   - `x-content-type-options: nosniff`
   - `x-frame-options: DENY`
   - **Missing:** `strict-transport-security` (HSTS is neither emitted by `hooks.server.ts` nor enabled at Cloudflare edge).
3. **Edge Caching Behavior:** All HTML pages return `x-sveltekit-page: true` and `cf-cache-status: DYNAMIC` (no `Cache-Control` header), so every page hit traverses the Cloudflare Tunnel back to Rajlab (`~109–136 ms` TTFB from KTM; higher for international visitors). Non-hashed `/static/*` files get Cloudflare's default `cache-control: max-age=14400` (`4h`).

---

## 7. Complete URL Preservation, Query/Anchor & Redirect Map

No public URL, API contract, query parameter prefill, or hash anchor below may break during the website rebuild. Any page consolidated into another view **must** return a permanent `308` / `301` redirect preserving query strings (or keep its route alive).

### 7.1 Public & Admin Page Routes (24 Routes)

| Existing Path | External / In-Repo Callers | Rebuild Contract (Preserve Direct vs Redirect) | Required Hash Anchors & Query Parameters to Preserve |
| --- | --- | --- | --- |
| `/` | `fdroid/metadata/org.projectakshar.keyboard.yml`, `app/.../akshar-nepali-lexicon-sources.json`, `scripts/ci/smoke-web.sh`, `deploy/rajlab/deploy.sh` | **MUST PRESERVE (`200 OK`)** — `smoke-web.sh` & `deploy.sh` fail deployment if `GET /` is non-200! | — |
| `/download` | `README.md` (`/download#fdroid`), `scripts/wiki/validate.py` (`website/src/routes/download/+page.svelte` file path check!), Header/Footer/Home CTAs | **MUST PRESERVE (`200 OK`)** (keep file `website/src/routes/download/+page.svelte` or update `scripts/wiki/validate.py` in lockstep) | `#google-play-testing`, `#fdroid` |
| `/features` | Home screenshot collage, `/download`, `/playground`, Sitemap | **MUST PRESERVE (`200 OK`)** | `#screenshots`, `#unicode-phonetic-preview` |
| `/playground` | Home, `/features`, `/lab`, `+error.svelte`, Sitemap | **MUST PRESERVE (`200 OK`)** | `?tab=phonetic`, `?tab=unicode-phonetic`, `?tab=nepali_unicode_phonetic`, `?mode=phonetic` (all open the Direct Unicode Phonetic tab; default opens Romanized) |
| `/lab` | `docs/CONTRIBUTOR_QUICKSTART.md` (EN & NE), `docs/research/AKSHAR_OWNED_MODEL_TRAINING_PLAN.md`, Header/Footer, Sitemap | **MUST PRESERVE (`200 OK`)** | — |
| `/lab/transliteration` | `/playground` ("Report Incorrect Transliteration"), `/lab`, `/lab/verify`, `LabQuickNav` | **MUST PRESERVE (`200 OK`)** (or `308` preserving query params if unified into a tabbed `/lab` workspace, though keeping dedicated subroutes is strongly preferred for clean URLs & SSR) | `?romanized=<str>` (alias `?roman=<str>`), `?observed=<str>`, `?context=<str>`, legacy `?suggested=<str>`, `?mode=report` |
| `/lab/dictionary` | `/lab`, `/lab/words/suggest`, `LabQuickNav`, Sitemap | **MUST PRESERVE (`200 OK`)** | — |
| `/lab/sentences` | `/lab`, `/benchmark`, `LabQuickNav`, Sitemap | **MUST PRESERVE (`200 OK`)** | — |
| `/lab/verify` | `/lab`, Footer, submission success banners, `LabQuickNav`, Sitemap | **MUST PRESERVE (`200 OK`)** | `?status=pending\|verified\|disputed\|rejected\|all`, `?kind=transliteration\|dictionary\|sentence\|all` |
| `/lab/words` | `docs/LAB_MODERATION.md`, `docs/linguistics/COMMUNITY_VALIDATION.md`, `/lab`, `LabQuickNav`, Sitemap | **MUST PRESERVE (`200 OK`)** | — |
| `/lab/words/suggest` | `docs/linguistics/COMMUNITY_VALIDATION.md`, `/lab`, `/lab/words`, Sitemap | **MUST PRESERVE (`200 OK`)** | — |
| `/corpus` | Header, Footer, Home pillar 03, Sitemap | **MUST PRESERVE (`200 OK`)** | — |
| `/benchmark` | Header, Footer, Home pillar 05, Sitemap | **MUST PRESERVE (`200 OK`)** | — |
| `/developers` | Header, Footer, Home pillar 02, Sitemap | **MUST PRESERVE (`200 OK`)** | — |
| `/docs` | Header, Footer, Sitemap | **MUST PRESERVE (`200 OK`)** | — |
| `/roadmap` | Footer, `/download`, Home pillar 06, Sitemap | **MUST PRESERVE (`200 OK`)** (or `308` if merged, update `/sitemap.xml`) | — |
| `/changelog` | Footer, `tools/provenance/known_mentions.json` (`website/src/routes/changelog/*`), Sitemap | **MUST PRESERVE (`200 OK`)** — note `known_mentions.json` specifically exempts `website/src/routes/changelog/*` for historical lexicon counts! | — |
| `/contributors` | Home, Footer, Sitemap | **MUST PRESERVE (`200 OK`)** | — |
| `/privacy` | `docs/releases/PLAY_CONSOLE_v0.9.0-alpha.1.md` (**Google Play Store Privacy Policy URL!**), Home, Footer, `/about`, `/features`, Sitemap | **MUST PRESERVE (`200 OK`) — CRITICAL LEGAL/STORE LINK** | — |
| `/security` | Footer, Sitemap | **MUST PRESERVE (`200 OK`)** | — |
| `/licenses` | Home, Footer, `/about`, Sitemap | **MUST PRESERVE (`200 OK`)** | — |
| `/about` | Mobile Header, Footer, Sitemap | **MUST PRESERVE (`200 OK`)** | — |
| `/admin` | Footer ("Moderation"), `docs/LAB_MODERATION.md` | **MUST PRESERVE (`200 OK`, auth-gated UI, disallowed in `robots.txt`)** | — |
| `/admin/vocabulary` | `/admin`, `docs/LAB_MODERATION.md`, `docs/linguistics/COMMUNITY_VALIDATION.md` | **MUST PRESERVE (`200 OK`, auth-gated UI, covered by `Disallow: /admin` in `robots.txt`)** | — |

### 7.2 API, Health, SEO & Static Asset Endpoints (18 Server Routes + Static Paths)

| Endpoint / Path | Method(s) | Callers & Exact Contract |
| --- | :---: | --- |
| `/api/health` | `GET` | **CRITICAL DEPLOYMENT GATE:** Called by Docker `HEALTHCHECK`, `scripts/ci/smoke-web.sh`, `deploy/rajlab/deploy.sh`, and `status.sh`. Must return `200` `{"ok":true,"storage":"postgres"}` (`Cache-Control: no-store`) when healthy, and `503` when PostgreSQL is unreachable or `AKSHAR_REQUIRE_POSTGRES=true` without Postgres. |
| `/api/contributions` | `GET`, `POST` | Public Lab contributions list (`?status=&kind=&q=&limit=&offset=`) & Turnstile-protected submission (`201`). |
| `/api/contributions/[id]/vote` | `POST` | Peer vote (`verify \| reject \| correction \| unsure`) on contribution `[id]`. |
| `/api/contributions/[id]/report` | `POST` | Abuse/PII report on contribution `[id]`. |
| `/api/vocabulary` | `GET`, `POST` | Word Review blind queue (`?task=&view=open\|validated&offensive=1&limit=`) & Turnstile-protected suggestion (`201`). |
| `/api/vocabulary/[id]/vote` | `POST` | Turnstile + CC0-protected Word Review answer on item `[id]`. |
| `/api/vocabulary/[id]/report` | `POST` | Abuse/PII report on Word Review item `[id]`. |
| `/api/admin/login` | `POST` | Constant-time `ADMIN_API_TOKEN` check -> sets `akshar_admin_session` cookie. |
| `/api/admin/logout` | `POST` | Clears `akshar_admin_session` cookie. |
| `/api/admin/queue` | `GET` | Admin overview (`stats`, `queue`, `reports`, `events`); accepts cookie or `Bearer` token. |
| `/api/admin/moderate` | `POST` | Admin contribution moderation (`verify \| reject \| dispute \| restore_pending`). |
| `/api/admin/export` | `GET` | Verified-only CC0 JSONL download (`?kind=transliteration\|dictionary\|sentence`, header `X-Akshar-Verified-Count`). |
| `/api/admin/vocabulary` | `GET` | Admin Word Review overview (`?status=`) or single item detail (`?id=`). |
| `/api/admin/vocabulary/moderate` | `POST` | Admin Word Review action (`sign_off \| decide \| reject \| dispute \| reopen \| revert \| hide \| unhide \| clear_offensive`). |
| `/api/admin/vocabulary/import` | `POST` | CLI/UI TSV queue import (`Content-Type: text/tab-separated-values`, `Authorization: Bearer` or cookie, documented in `docs/linguistics/COMMUNITY_VALIDATION.md`). |
| `/api/admin/vocabulary/export` | `GET` | CLI/UI JSONL decisions export or `?format=manifest` JSON manifest (documented in `docs/linguistics/COMMUNITY_VALIDATION.md`). |
| `/robots.txt` | `GET` | Must continue disallowing `/admin` and `/api/` and advertising `Sitemap: <origin>/sitemap.xml`. |
| `/sitemap.xml` | `GET` | Dynamic XML sitemap of all public routes; update if any new public pages are added in the redesign. |
| `/favicon.svg` & `/screenshots/*` | `GET` | Static assets. Keep `/favicon.svg` and existing `/screenshots/*` paths (or check `website/src/lib/releases.test.ts` if replacing/augmenting with `.webp`/`.avif`). Also add a dedicated absolute-URL social preview image (e.g., `/og-image.png`) rather than relying on relative `/screenshots/akshar-collage.png`. |

---

## 8. Prioritized Migration & Rebuild Risk Register

| Severity | Risk / Constraint | Impact if Ignored | Required Mitigation in Rebuild |
| :---: | --- | --- | --- |
| **P0** | **Production PostgreSQL backward compatibility & append-only triggers** | `deploy.sh` runs `node db/migrate.mjs` against live `akshar-production-pg` before starting the new container, and image rollback never rolls back DB schema. Dropping/renaming columns or attempting `UPDATE`/`DELETE` on `vocab_votes` / `vocab_events` breaks production and blocks rollback. | Keep `001_init.sql`..`003_vocabulary_validation.sql` untouched, keep `/app/db/migrate.mjs` in `Dockerfile`, and use strictly additive `004_*.sql` migrations if any new columns/tables are needed. |
| **P0** | **Deployment healthcheck contract (`/api/health` + `/`)** | `smoke-web.sh` and `deploy/rajlab/deploy.sh` assert `GET /api/health` returns `{"ok":true,"storage":"postgres"}` (`200`) when Postgres is up, `503` within 10s when Postgres stops, and `GET /` returns `200`. | Preserve `/api/health` exact JSON schema and fast (`<=3s` timeout) DB probe, plus `pool.on('error', ...)` handlers on all `pg.Pool` instances. |
| **P0** | **Read-only container root filesystem (`read_only: true`) & strict CSP** | Writing anywhere outside `/tmp` crashes at runtime on Rajlab (`EROFS`). Loading Google Fonts, unpkg/CDN scripts, inline event handlers without SvelteKit nonces, or external images fails CSP in browsers. | Bundle any self-hosted fonts/icons/SVGs statically inside `website/static/` or Vite assets (`font-src 'self' data:`), never load third-party CDNs (except `https://challenges.cloudflare.com`), and keep zero runtime disk writes. |
| **P1** | **Monorepo CI assertions outside `website/`** | `tools/provenance/sync.py --check`, `scripts/wiki/validate.py`, and `tools/sbom/test_sbom.py` fail PR CI if `website/src/lib/lexiconFacts.json`, `website/src/lib/releases.ts`, `website/src/lib/i18n.ts`, `website/src/routes/download/+page.svelte`, `website/src/routes/changelog/*`, or `website/package-lock.json` violate their invariants. | Keep `lexiconFacts.json` untouched and read lexicon counts from it; keep `CURRENT_RELEASE_TAG` in `website/src/lib/releases.ts` and import it everywhere; keep historical lexicon counts confined to `website/src/routes/changelog/*`; keep `package-lock.json` clean with SPDX-licensed packages (`>= 190` total lockfile components). |
| **P1** | **Missing `ADDRESS_HEADER` behind Cloudflare Tunnel** | All production visitors share one IP bucket in `rateLimit.ts` and collide in `voterFingerprint` when User-Agents match. | Recommend adding `ADDRESS_HEADER: cf-connecting-ip` to `deploy/rajlab/compose.yml` (safe because port `8090` is bound to `127.0.0.1` behind local `cloudflared`). |
| **P1** | **Eager homepage JS & unoptimized PNG payload + dark-mode flash** | `/` ships `74.85 KiB` gz JS + `846 KiB` PNG above the fold; dark-mode cookies (`akshar_theme=dark`) flash light background until client `$effect` sets `document.documentElement.dataset.theme`. | Render `data-theme` directly on `<html>` during SSR via `hooks.server.ts` `transformPageChunk`; convert heavy screenshots/collages to responsive WebP/AVIF; lazy-load heavy interactive keyboard modules below the fold or on interaction where appropriate; pre-render F-Droid QR SVG on the server. |
| **P2** | **Incomplete Nepali (`ne`) localization & missing `www` DNS / HSTS** | Switching to `नेपाली` leaves 10+ pages in English; `https://www.projectakshar.org` fails DNS lookup; no HSTS header. | Centralize/complete bilingual `en`/`ne` copy across all redesigned pages and `<svelte:head>` metadata; flag `www.projectakshar.org` Cloudflare DNS + Redirect Rule and HSTS header for operator enablement. |
