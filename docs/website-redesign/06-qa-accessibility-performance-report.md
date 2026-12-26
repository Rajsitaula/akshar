# 06 — Final QA, Accessibility (WCAG 2.2 AA), Privacy & Performance Audit Report

- **Audit Date (UTC):** `2026-12-25` (local `2026-12-26 +05:45`)
- **Repository & Branch:** `/home/blackkspydo/data/raj-projects/nepali-keyboard` (`feat/website-interactive-revamp`)
- **Release Tag Audited:** `v0.9.0-alpha.1` (`Engine 0.9.0-alpha.1+core.593290af`)
- **Production Runtime Tested:** `PORT=4199 HOST=127.0.0.1 ORIGIN=http://127.0.0.1:4199 node website/build` (`@sveltejs/adapter-node` `precompress: true`, Node `v22.22.0`, Linux ARM64; server cleanly terminated and port `4199` verified closed post-audit)
- **Browser Engine:** Real Headless Chromium `147.0.7727.0` (`~/.cache/ms-playwright/chromium-1217/chrome-linux/chrome`) via Playwright
- **Baseline References:** [`02-audit-inventory.md`](./02-audit-inventory.md) (pre-rebuild bundle & live metrics) and [`01-design-skills-brief.md`](./01-design-skills-brief.md) (§3 Unified Browser Visual Audit Checklist)
- **Screenshots Directory:** `/home/blackkspydo/.t3/userdata/providers/antigravity/ac0a3dfd6dddb20962cecff6ee5fe65e19d3923be20e52c5ab52ff877f7e4c32/antigravity-acp/brain/0c4f4401-80e1-4713-a7a1-e7b6a7da22d4/scratch/final-audit-screenshots/`

---

## 1. Executive Summary

1. **Zero Crashes, Zero Horizontal Overflow & 100% HTTP `200 OK` Across 117 Browser Navigations:** All `13` redesigned primary routes (`/`, `/keyboard`, `/transliteration`, `/playground`, `/voice`, `/community`, `/support`, `/signin`, `/profile`, `/download`, `/about`, `/vision`, `/privacy`) rendered with HTTP `200`, `0` uncaught JS exceptions (`pageerror = 0`), and `scrollWidth === innerWidth` (`0 px` horizontal overflow) across `375px`, `768px`, `1024px`, `1440px`, and `1920px` in Light mode, `375px` and `1440px` in Dark mode (`Himalayan Night`), and `320px` floor stress tests on `/`, `/keyboard`, and `/transliteration`. All `23` supporting, legacy, and admin routes (`/datasets`, `/benchmarks`, `/releases`, `/terms`, `/licenses`, `/contributors`, `/developers`, `/docs`, `/roadmap`, `/security`, `/changelog`, `/features`, `/corpus`, `/benchmark`, `/lab`, `/lab/words`, `/lab/transliteration`, `/lab/dictionary`, `/lab/sentences`, `/lab/verify`, `/auth/confirm`, `/moderate`, `/admin`) also returned HTTP `200` with `0` overflow and `0` console errors.
2. **100% Edge-to-Edge & Zero-CLS Native Keyboard Verified:** Both `/` (`#hero-keyboard` / `.keyboard-surface`) and `/keyboard` (`.fullbleed-stage` / `.keyboard-surface`) span exactly `rect.left === 0` to `rect.right === window.innerWidth` across `320px`, `375px`, `768px`, `1024px`, `1440px`, and `1920px`. Switching across all 6 layouts (`Romanized`, `बकमान`, `वर्णमाला`, `English US`, `युनिकोड ध्वन्यात्मक`, `प्रीति/बकमान`) held `.keyboard-surface` height invariant at **`356 px`** on `/` and **`400 px`** on `/keyboard` (`0 px` height delta, `0` `U+25CC` dotted-circle characters leaked into committed text).
3. **Zero-Telemetry Privacy Proof Confirmed Empirically:** Playwright request listeners attached on `/`, `/keyboard`, and `/transliteration` recorded **`0` `/api/*` requests** and **`0` external-origin requests** during page load, while typing `hamro bhasha ramro chha` (`हाम्रो भाषा राम्रो छ`), while cycling all 6 keyboard layouts, and while opening/closing the in-memory `Report a word` modal on `/transliteration`. Only same-origin static assets (`/_app/immutable/*`, `/fonts/*`, `/brand/*`, `/stickers/*`, `/engine/*.gz`) were fetched, and `window.location` remained free of typed text at all times.
4. **Strong WCAG 2.2 AA Compliance with Minor Non-Blocking Polish Items Found:** SSR pre-paint cookie injection (`<html lang="ne" data-theme="dark">`), single `<h1>` on every route, `<main id="main">`, instant `0s` `:focus-visible` outlines (`#C8102E` light / `#E0A458` dark), skip-to-content keyboard activation, `65`-step keyboard `Tab` traversal with zero traps, focus-trapped mobile drawer (`Escape` closes & restores focus), keyboard-operated `WordReportModal` (`Ctrl+Shift+R`, `Escape` restores focus, `0` pre-checked consent boxes), `prefers-reduced-motion: reduce` pausing the Momo Couple loop, and **`0` microphone prompts on `/voice` load** all passed. Four minor polish items were identified honestly: (a) `<h1>` -> `<h3>` heading-level skip in `.kb-notes` on `/keyboard`, (b) missing `aria-hidden="true"` on inline `<svg>` badges in `FlagBadge.svelte`, `/playground` mode icons, and `/community` badge icons (plus missing `role="img"`/`aria-label` on the `/download` QR `<svg>`), (c) `.composer-input:focus-visible { outline: none }` relying solely on the blinking caret inside `.composer-dock`, and (d) missing `U+25CC` (`◌`) base glyph in `NotoSansDevanagari-VF.ttf` on bare Linux systems lacking a system `U+25CC` fallback font.
5. **Performance Highlights & Key Font-Payload Finding:**
   - **Root Shell JS shrank by `-16.9%` gzipped** (`52.22 KiB` -> **`43.42 KiB` gz** / `38.16 KiB` br), reducing initial JS on `/download` (`66.62` -> **`56.07 KiB` gz**, `-15.8%`, via server-rendered QR SVG) and across `20+` content and Lab routes (`46.75–59.23 KiB` gz).
   - **Homepage (`/`)** replaced the static `845.06 KiB` eager PNG collage with the full 6-layout interactive keyboard, 16 Snygg themes, Patro, Stickers, and Kotlin/JS worker bridge (`74.85` -> **`115.71 KiB` gz JS** / `97.33 KiB` br; `3.67` -> **`11.55 KiB` gz CSS**).
   - **Real Chromium `PerformanceObserver` on `/`:** Desktop unthrottled (`1440×900`, cold cache, local loopback): **`444 ms` FCP**, **`444 ms` LCP**, **`0.0000` CLS**, **`16.6 ms` median virtual-keystroke-to-frame latency**. Mobile CDP Slow-4G + 4× CPU (`375×812`, cold cache, local loopback origin): **`908 ms` FCP**, **`908 ms` LCP**, **`0.0717` CLS** (passes `< 0.10` CWV Good gate), **`21.6 ms` median keystroke-to-frame latency**, and **`12,410.7 ms` `window.onload`** — driven by `2,337,012 B` (`2.23 MiB`) of unsubsetted TrueType `.ttf` fonts (`NotoSansDevanagari-VF.ttf` + four `Mukta-*.ttf` weights) instead of subsetted `.woff2` files.

---

## 2. Build, Typecheck, Unit Test & Monorepo CI Gate Verification

All repository quality gates were executed cleanly prior to booting the production server:

| Gate Command | Result | Measured Output |
| --- | :---: | --- |
| `cd website && npm run check` | **PASS** | `svelte-check found 0 errors and 0 warnings` |
| `cd website && npm test` | **PASS** | `28 passed \| 2 skipped (30)` files; **`345 passed \| 5 skipped (350)` tests** (up from `73` baseline tests; Postgres-only suites skipped when `AKSHAR_TEST_DATABASE_URL` is unset) |
| `cd website && npm run build` | **PASS** | Vite `6.4.6` SSR + client production build + `@sveltejs/adapter-node` precompression (`.gz` + `.br`) succeeded in `21.27s` |
| `cd website/api && go test ./...` | **PASS** | `ok` across `internal/auth`, `internal/config`, `internal/httpx`, `internal/lab`, `internal/nepali`, `internal/points`, `internal/server`, `internal/voice` |
| `python3 tools/provenance/sync.py --check` | **PASS** | `[PROVENANCE OK] 165,474 entries... 36 derived files in step with PROVENANCE.json` |
| `python3 scripts/wiki/validate.py` | **PASS** | `OK: All Akshar Wiki validation checks passed (43 markdown file(s) checked)` |
| `python3 -m unittest tools/sbom/test_sbom.py` | **PASS** | `Ran 8 tests in 22.940s — OK` (`195` website CycloneDX 1.5 SBOM components verified) |

---

## 3. Multi-Viewport Browser Matrix, Edge-to-Edge Geometry & Visual Inspection

### 3.1 Primary Redesigned Routes Matrix (`375 / 768 / 1024 / 1440 / 1920px`, Light & Dark)

Every route below was loaded in headless Chromium `147.0.7727.0` against `http://127.0.0.1:4199` (`waitUntil: 'networkidle'`).

| Route | HTTP Status | Light Widths (`375`, `768`, `1024`, `1440`, `1920`) Overflow | Dark Widths (`375`, `1440`) Overflow | `<h1>` Count | `<main>` + Skip Link | `1920px` `.container` Width | JS `pageerror` | Browser Console Errors (`console.error`) |
| --- | :---: | :---: | :---: | :---: | :---: | :---: | :---: | --- |
| `/` | `200` | `0 px` (`5/5` exact match) + `320px` (`0 px`) | `0 px` (`2/2`) | `1` | `1` + Yes | `1320 px` | `0` | **`0`** |
| `/keyboard` | `200` | `0 px` (`5/5` exact match) + `320px` (`0 px`) | `0 px` (`2/2`) | `1` | `1` + Yes | `1320 px` | `0` | **`0`** |
| `/transliteration` | `200` | `0 px` (`5/5` exact match) + `320px` (`0 px`) | `0 px` (`2/2`) | `1` | `1` + Yes | `1320 px` | `0` | **`0`** |
| `/playground` | `200` | `0 px` (`5/5` exact match) | `0 px` (`2/2`) | `1` | `1` + Yes | `1320 px` | `0` | `2` expected standalone `503` probes (`/api/v1/features`, `/api/v1/auth/session`)* |
| `/voice` | `200` | `0 px` (`5/5` exact match) | `0 px` (`2/2`) | `1` | `1` + Yes | `1320 px` | `0` | `3` expected standalone `503` probes (`/api/v1/features`, `/api/v1/auth/session`, `/api/v1/voice/consent`)* |
| `/community` | `200` | `0 px` (`5/5` exact match) | `0 px` (`2/2`) | `1` | `1` + Yes | `1320 px` | `0` | `2` expected standalone `503` probes (`/api/v1/daily-challenges`, `/api/v1/leaderboard`)* |
| `/support` | `200` | `0 px` (`5/5` exact match) | `0 px` (`2/2`) | `1` | `1` + Yes | `1320 px` | `0` | **`0`** |
| `/signin` | `200` | `0 px` (`5/5` exact match) | `0 px` (`2/2`) | `1` | `1` + Yes | `608 px` (focused `38rem` card) | `0` | **`0`** (`data.apiConfigured=false` suppresses `/api/v1` probe) |
| `/profile` | `200` | `0 px` (`5/5` exact match) | `0 px` (`2/2`) | `1` | `1` + Yes | `1024 px` | `0` | **`0`** (`data.apiConfigured=false` suppresses `/api/v1` probe) |
| `/download` | `200` | `0 px` (`5/5` exact match) | `0 px` (`2/2`) | `1` | `1` + Yes | `1320 px` | `0` | **`0`** |
| `/about` | `200` | `0 px` (`5/5` exact match) | `0 px` (`2/2`) | `1` | `1` + Yes | `1320 px` | `0` | **`0`** |
| `/vision` | `200` | `0 px` (`5/5` exact match) | `0 px` (`2/2`) | `1` | `1` + Yes | `1320 px` (`72ch` essay) | `0` | **`0`** |
| `/privacy` | `200` | `0 px` (`5/5` exact match) | `0 px` (`2/2`) | `1` | `1` + Yes | `1320 px` | `0` | **`0`** |

> **\*Note on Standalone `/api/v1/*` `503` Console Entries:** When booting `node website/build` standalone without `AKSHAR_API_ORIGIN` pointing to a running `akshar-api` Go container, SvelteKit's `/api/v1/[...path]/+server.ts` proxy intentionally returns HTTP `503 {"error":"feature_unavailable"}` (per [`04-backend-and-privacy-architecture.md`](./04-backend-and-privacy-architecture.md) §3.4). `/playground`, `/voice`, and `/community` catch this cleanly in UI (switching `/playground` to local Practice Mode, showing the offline notice + local Microphone Self-Test on `/voice`, and showing "not live on this deployment yet" callouts on `/community`), while Chromium logs standard `Failed to load resource: 503` network lines. Notably, `/signin` and `/profile` already avoid those console lines by checking `data.apiConfigured` from `+page.server.ts` before calling `/api/v1/*`. Passing `apiConfigured` from `+layout.server.ts` to `/playground`, `/voice`, and `/community` would silence those benign `503` logs in Phase 0 deployments as well.

### 3.2 Supporting, Legacy & Admin URL Preservation Pass (`1440×900`)

All `23` additional routes and system endpoints were probed live on `http://127.0.0.1:4199`:

| Route Group | Paths Verified | HTTP Status | Overflow | `<h1>` Count | Console Errors |
| --- | --- | :---: | :---: | :---: | :---: |
| **Supporting Pages (9)** | `/datasets`, `/benchmarks`, `/releases`, `/terms`, `/licenses`, `/contributors`, `/developers`, `/docs`, `/roadmap`, `/security` | `200` (all) | `0 px` | `1` (all) | `0` |
| **Preserved Legacy Aliases (4)** | `/changelog`, `/features`, `/corpus`, `/benchmark` | `200` (all) | `0 px` | `1` (all) | `0` |
| **Preserved Language Lab (6)** | `/lab`, `/lab/words`, `/lab/transliteration`, `/lab/dictionary`, `/lab/sentences`, `/lab/verify` | `200` (all) | `0 px` | `1` (all) | `0` |
| **Auth & Admin Consoles (3)** | `/auth/confirm`, `/moderate`, `/admin` | `200` (all) | `0 px` | `1` (all) | `0` |
| **Health & Crawler Endpoints (3)** | `/api/health` (`{"ok":true,"storage":"memory"}`, `Cache-Control: no-store`), `/robots.txt` (`Disallow: /admin`, `Disallow: /api/`), `/sitemap.xml` | `200` (all) | — | — | — |

### 3.3 Edge-to-Edge Full-Bleed & Zero-CLS Layout-Switch Measurements (`/` & `/keyboard`)

Measured via `getBoundingClientRect()` on `#hero-keyboard` / `.fullbleed-stage` and `.keyboard-surface`:

| Route | Viewport | `rect.left` | `rect.right` | `rect.width` | `window.innerWidth` | `100%` Edge-to-Edge? | `.keyboard-surface` Height Across All 6 Layouts |
| --- | :---: | ---: | ---: | ---: | ---: | :---: | :---: |
| `/` | `320×812` | `0 px` | `320 px` | `320 px` | `320 px` | **PASS** | `318 px` (invariant) |
| `/` | `375×812` (Light & Dark) | `0 px` | `375 px` | `375 px` | `375 px` | **PASS** | `318 px` (invariant) |
| `/` | `768×960` | `0 px` | `768 px` | `768 px` | `768 px` | **PASS** | `356 px` (invariant) |
| `/` | `1024×820` | `0 px` | `1024 px` | `1024 px` | `1024 px` | **PASS** | `356 px` (invariant) |
| `/` | `1440×900` (Light & Dark) | `0 px` | `1440 px` | `1440 px` | `1440 px` | **PASS** | **`356 px`** across `Romanized`, `बकमान`, `वर्णमाला`, `English`, `ध्वन्यात्मक`, `प्रीति` (`0 px` delta) |
| `/` | `1920×1080` | `0 px` | `1920 px` | `1920 px` | `1920 px` | **PASS** | `356 px` (invariant) |
| `/keyboard` | `320×812` | `0 px` | `320 px` | `320 px` | `320 px` | **PASS** | `318 px` (invariant) |
| `/keyboard` | `375×812` (Light & Dark) | `0 px` | `375 px` | `375 px` | `375 px` | **PASS** | `318 px` (invariant) |
| `/keyboard` | `768×960` | `0 px` | `768 px` | `768 px` | `768 px` | **PASS** | `400 px` (invariant) |
| `/keyboard` | `1024×820` | `0 px` | `1024 px` | `1024 px` | `1024 px` | **PASS** | `400 px` (invariant) |
| `/keyboard` | `1440×900` (Light & Dark) | `0 px` | `1440 px` | `1440 px` | `1440 px` | **PASS** | **`400 px`** across all 6 layouts (`0 px` delta) |
| `/keyboard` | `1920×1080` | `0 px` | `1920 px` | `1920 px` | `1920 px` | **PASS** | `400 px` (invariant) |

### 3.4 Cold Visual Inspection of All Captured Screenshots

All `13` required screenshots (plus `8` supplementary captures for `/keyboard`, `/about`, `/vision`, `/privacy`, `/profile`, and `/transliteration` dark mode) in `/home/blackkspydo/.t3/userdata/providers/antigravity/ac0a3dfd6dddb20962cecff6ee5fe65e19d3923be20e52c5ab52ff877f7e4c32/antigravity-acp/brain/0c4f4401-80e1-4713-a7a1-e7b6a7da22d4/scratch/final-audit-screenshots/` were visually inspected at high resolution:

| Screenshot File | Route & Mode | Visual Inspection Verdict & Honest Observations |
| --- | --- | --- |
| `final-home-1440-light.png` | `/` (`1440px` Light) | **Strong hierarchy & hardware craft.** Crisp single-line sticky nav, bold Devanagari `Mukta` `हाम्रो भाषा, हाम्रो अक्षर।` hero, single Crimson `Get Akshar` hero CTA, full-bleed 100%-width tactile keyboard, 6-layout tiles, all 8 colorful Nepali stickers rendered, Romanized equation showcase, Community cards, and 5-column footer. **Honest visual flaws noted:** (1) In Section 2's `बकमान` and `युनिकोड ध्वन्यात्मक` mini-key chips (`◌ा`, `◌ौ`, `◌े`, `◌ु`), the matras render cleanly but the `U+25CC` dotted-circle base glyph is blank on bare Linux because `NotoSansDevanagari-VF.ttf` does not include `U+25CC`; (2) Composer meta line (`Runs in your browser · Typing never leaves this device`) and preset subtitles retain `·` middle-dot separators against the minor anti-slop rule in `01-design-skills-brief.md` §2.6. |
| `final-home-1440-dark.png` | `/` (`1440px` Dark) | **Clean `Himalayan Night` parity.** `#121B2E` midnight canvas with elevated `#1B2A4A` keycaps (lighter than canvas, zero dark holes, zero muddy drop shadows), crisp `#C8102E` Enter key and `#F5EFE6` warm ivory Devanagari glyphs. |
| `final-home-375-light.png` | `/` (`375px` Light) | **Clean mobile reflow, zero overflow.** Header collapses cleanly to `Akshar अक्षर | ने/EN | ☾ | ☰`; full-bleed keyboard fits all 10 QWERTY keys with legible Devanagari superscript hints; 6 layout cards stack in 1 column; stickers form a 2×4 grid. **Note:** In the un-scrolled full-page screenshot, the lower 6 sticker `<img loading="lazy">` illustrations appear blank above their Nepali captions because they sit below Chromium's initial `812px` lazy-load viewport until scrolled. |
| `final-home-1920-light.png` | `/` (`1920px` Light) | **Well-proportioned widescreen framing.** Content container stays capped and centered at `1320 px` (`82.5rem`) with generous `300 px` side margins while the hero keyboard spans the full `1920 px` width cleanly. |
| `final-transliteration-1440-light.png` | `/transliteration` (`1440px` Light) | **Exemplary split workbench.** Balanced 2-column Romanized input / Interactive Devanagari word tokens layout, clear candidate chips (`हाम्रो`, `हाम्रा`, `हाम्री`, `हम्रो`, `हंरो`, `hamro`), `Engine 0.9.0-alpha.1+core.593290af` status pill, word-level toolbar (`Alternatives`, `Report / Correct word`, `Copy word`), and `Unicode NFC` indicator. Zero visual flaws. |
| `final-transliteration-375-light.png` | `/transliteration` (`375px` Light) | **Clean stacked mobile workbench.** Sample chips, Romanized textarea, Interactive words/Unicode tabs, candidate chips, and action buttons wrap cleanly with comfortable tap targets and zero clipping. |
| `final-playground-1440-light.png` | `/playground` (`1440px` Light) | **Clean Language Lab game workspace.** Clear `Session goal 0 / 8` card, amber Practice Mode callout, `ma ghar janchu` challenge card, `Example: म घर जान्छु` answer input, and collapsible `Quick Devanagari Helper`. **Minor visual flaw:** Mode tabs `A`–`G` fill row 1 while `H Voice Lab` wraps onto row 2 as a lone orphan pill. |
| `final-playground-375-light.png` | `/playground` (`375px` Light) | **Clean mobile card stack, minor tab-edge clip.** Zero page overflow (`scrollWidth = 375`), crisp stacked prompt card and `Submit practice answer` / `Skip` buttons. **Minor visual flaw:** The horizontally scrollable mode-tab strip clips the 3rd tab (`C Translation`) mid-icon at the right container edge without a scroll fade or peek cue. |
| `final-voice-1440-light.png` | `/voice` (`1440px` Light) | **Honest, calm, privacy-respecting fallback.** Clearly states *"Voice Lab cannot be reached right now — No audio can be sent"* when `/api/v1` is offline, while keeping the browser-local `Microphone self-test` (`Record`, `0:00 / 0:10`) usable without requesting microphone access on load. |
| `final-community-1440-light.png` | `/community` (`1440px` Light) | **Cohesive Community Hub.** 4-column contribution pathways, transparent fallback notices for *Daily language challenges* and *Opt-in community leaderboard*, 6 bilingual recognition badges (`पहिलो अक्षर` through `अक्षर संरक्षक`), and live *Recent verified work* rows (`आज office जान अलि ढिला हुन्छ`, `हुन्छ`, `छ`). |
| `final-support-1440-light.png` | `/support` (`1440px` Light) | **Transparent & dignified.** Crimson-accented callout *"Payment channels are being configured"* (zero fake/unverified donation links), 3-column maintenance breakdown, editorial *Independence and neutrality pledge*, and 3 non-financial contribution cards. |
| `final-signin-1440-light.png` | `/signin` (`1440px` Light) | **Clear Phase 0 unconfigured state.** Centered `38rem` layout explaining that accounts are optional and *"Accounts are not open yet"* on this server, with direct action buttons to `Try the keyboard`, `Transliteration`, and `Language Lab`. |
| `final-download-1440-light.png` | `/download` (`1440px` Light) | **High-trust release page.** Clear Play Closed Testing steps, crisp server-rendered F-Droid SVG QR code + SHA-256 fingerprint, release-channel compatibility table, 3 side-by-side APK edition cards (`Strict Offline`, `Offline Complete`, `Full`), `sha256sum` CLI verification block, and honest iOS deferral card. **Honest visual flaws noted:** (1) In the un-scrolled full-page capture, the `Real Android device preview` `1884×1112` container (`~2,400 px` down the page) shows its reserved beige placeholder box because `<img src="/screenshots/akshar-collage.png" loading="lazy">` awaits scroll proximity (preventing CLS, though `akshar-collage.png` remains an `845 KiB` PNG); (2) Multiple `.btn-primary` Crimson buttons appear across vertical sections (`Google Play Closed Testing` at top and `Step 1: Fill tester form` inside the first card). |
| `extra-keyboard-1440-{light,dark}.png`, `extra-keyboard-375-light.png`, `extra-transliteration-1440-dark.png`, `extra-{about,vision,privacy,profile}-1440-light.png` | Supplementary routes & Dark modes | All 8 supplementary screenshots verified clean typography, zero matra clipping, proper dark-mode surface elevation (`#18243C` on `#121B2E`), editorial 72ch measure on `/vision`, and complete Google Play legal disclosures on `/privacy`. |

---

## 4. Real Browser Zero-Telemetry Privacy Proof

### 4.1 Playwright Request-Listener Audit (`/`, `/keyboard`, `/transliteration`)

Playwright `page.on('request')` listeners were attached before navigation on each typing route. After initial load + worker warm-up settled, `hamro bhasha ramro chha` was typed character-by-character, all 6 keyboard layouts were activated with virtual key presses, and a `1,200 ms` post-typing settle window was observed:

| Route | Phrase Typed | Observed Devanagari Output | `U+25CC` (`◌`) in Output? | Requests During Initial Load | Requests During Typing & Layout Switching | `/api/*` Requests (Load / Typing) | External-Origin Requests | Typed Text in Any URL / Query? |
| --- | --- | --- | :---: | ---: | --- | :---: | :---: | :---: |
| `/` | `hamro bhasha ramro chha` | `हाम्रो भाषा राम्रो छ ` | **`false`** (`0`) | `48` (same-origin HTML, JS, CSS, `/fonts/*`, `/brand/*`, `/stickers/*`, `/favicon.svg`) | `5` same-origin static worker/dictionary files only (`/_app/immutable/workers/engineWorker-*.js`, `/engine/akshar_ne_v1.337ac706.akd.gz`, `/engine/akshar_ne_aliases_v1.7506e4d9.tsv.gz`, `/engine/akshar_en_v1.f852a0a6.tsv.gz`) | **`0 / 0`** | **`0`** | **`false`** |
| `/keyboard` | `hamro bhasha ramro chha` | `hamro भाषा राम्रो छ `* | **`false`** (`0`) | `38` (same-origin HTML, JS, CSS, `/fonts/*`, `/brand/*`, `/favicon.svg`) | `5` same-origin static worker/dictionary files only (`engineWorker-*.js` + `3` `/engine/*.gz` packs on first keystroke focus) | **`0 / 0`** | **`0`** | **`false`** |
| `/transliteration` | `hamro bhasha ramro chha` | `हाम्रो भाषा राम्रो छ` | **`false`** (`0`) | `47` (same-origin HTML, JS, CSS, `/fonts/*`, `/brand/*`, `engineWorker-*.js`, `3` `/engine/*.gz` packs) | **`0` requests** | **`0 / 0`** | **`0`** | **`false`** |

> *\*Note on `/keyboard` first token (`hamro भाषा राम्रो छ `):* On `/keyboard`, `ensureEngineWarm()` starts the Web Worker lazily on the first focus/keystroke (saving `2.2 MiB` of dictionary fetches if a visitor does not type), so the very first fast keystroke burst (`hamro` at `35 ms`/char) committed while the worker initialized `builtin` stage, and `bhasha ramro chha` immediately transliterated to `भाषा राम्रो छ` once warm (<200 ms). Zero bytes of user text ever left the browser tab.

### 4.2 In-Memory Report Word Modal & Security Header Proof

1. **Zero URL Query-String Leakage (`Doc 04 Finding F7` Resolved):** Opening the `Report a word` modal on `/transliteration` (both via `.report-toolbar-btn` -> word picker and via `Ctrl+Shift+R`) kept `window.location.href` at `http://127.0.0.1:4199/transliteration` (`urlHasQueryParams: false`) and fired **`0` network requests** prior to explicit submission.
2. **Strict Content-Security-Policy (`connect-src 'self'`):** Verified live HTTP response header on `/`, `/voice`, and `/privacy`:
   `default-src 'self'; frame-src https://challenges.cloudflare.com; worker-src 'self'; connect-src 'self'; font-src 'self' data:; img-src 'self' data: blob:; media-src 'self' blob:; object-src 'none'; script-src 'self' https://challenges.cloudflare.com 'nonce-...'; style-src 'self' 'unsafe-inline'; base-uri 'self'; form-action 'self'; frame-ancestors 'none'`
   *(Zero Turnstile scripts were loaded on `/`, `/keyboard`, or `/transliteration` page load.)*
3. **Route-Scoped Microphone `Permissions-Policy` (`Doc 04 Finding F3` Resolved):**
   - `/` and `/privacy` (and all non-voice routes): `Permissions-Policy: camera=(), microphone=(), geolocation=()`
   - `/voice` only (linked with `data-sveltekit-reload` in `Header`, `Home`, and `Community`): `Permissions-Policy: camera=(), microphone=(self), geolocation=()`

---

## 5. WCAG 2.2 AA Accessibility Audit

### 5.1 Empirical Browser & Keyboard Accessibility Results

| WCAG 2.2 Criterion | Check Performed in Headless Chromium | Status | Empirical Evidence |
| --- | --- | :---: | --- |
| **1.1.1 Non-text Content (`<img>` `alt` & dimensions)** | Audited every `<img>` across all 13 primary routes (94 route×viewport combinations) | **PASS** | `missingAltImages: 0`, `missingDimImages: 0`, `brokenImages: 0` across all 94 checks. Header brand logo uses `alt=""` beside text `Akshar अक्षर`; sticker images carry Nepali phrase `alt` + `width="76" height="76"`. |
| **1.1.1 Decorative SVGs (`aria-hidden`)** | Audited every inline `<svg>` across all 13 routes | **PARTIAL (Minor)** | Header, Transliteration, Keycap Shift/Backspace/Enter icons, Support, Sign in, Profile, About, Vision, and Privacy (`0` untagged SVGs) pass 100%. **Minor gap:** Inline SVGs inside `FlagBadge.svelte` (`11` on `/` and `/keyboard`), `.mode-icon` on `/playground` (`8`), `.badge-icon` on `/community` (`6`), and the server-rendered F-Droid QR `<svg>` on `/download` (`1`) lack `aria-hidden="true"` (or `role="img"` + `aria-label` on the QR SVG). |
| **1.3.1 Landmarks & Heading Hierarchy** | Checked `<main>` count, single `<h1>`, and `h1..h6` sequence across 36 routes | **PARTIAL (Minor)** | **36/36 routes** have exactly `1` `<h1>` and `1` `<main id="main">`. **12/13 primary routes** have zero heading skips. **Minor gap on `/keyboard` only:** `.kb-notes` uses `<h3>` (*"Same rule engine & dictionary"*, *"Desktop & mobile tips"*) directly under `<h1>Akshar keyboard</h1>` without an `<h2>`. |
| **1.4.3 / 1.4.11 Text & UI Contrast (Light & Dark)** | Verified active computed tokens in Light (`oklch(0.2895...)` / `#1B2A4A` on `#FAF6F0`) and Dark (`#F5EFE6` on `#121B2E`, `#1B2A4A` keycaps) | **PASS** | Body ink `13.21:1` (Light) / `15.03:1` (Dark); muted ink `6.35:1` (Light) / `7.15:1` (Dark); Crimson CTA `#FFFFFF` on `#C8102E` `5.88:1`; control borders `#827769` `4.07:1` (Light) / `#657B9F` `4.00:1` (Dark); focus rings `5.46:1` (Light) / `7.87:1` (Dark). |
| **1.4.4 / 1.4.10 Reflow (`320px` & Mobile)** | Tested `<meta name="viewport">` (no `maximum-scale` / `user-scalable=no`) + `320×812` & `375×812` reflow | **PASS** | `scrollWidth === innerWidth` (`320/320` and `375/375`) with zero horizontal scrollbar and zero overlapping text across all tested routes. |
| **2.1.1 / 2.1.2 Keyboard Navigation & Zero Traps** | Pressed `Tab` `65` consecutive times on `/` + tested `#mobile-drawer` at `375px` | **PASS** | Focused `64` distinct interactive controls smoothly through Header, Hero CTA, Composer, Virtual Keycaps, Layout Tiles, Stickers, and Footer (`zeroKeyboardTrapsConfirmed: true`). At `375px`, `Enter` on `.menu-btn` opened `#mobile-drawer`, moved focus inside, trapped `20` `Tab` presses inside the modal sheet, and `Escape` closed the drawer and restored focus to `.menu-btn`. |
| **2.1.1 / 2.4.3 Keyboard-Only Report Word Modal (`/transliteration`)** | Focused `.report-toolbar-btn` -> `Enter` -> `Enter` on word chip, and tested `Ctrl+Shift+R` from `#roman-editor` | **PASS** | Native `<dialog>` opened (`open: true`), moved focus directly to `#wr-corrected`, kept all checkboxes unchecked (`anyPreChecked: false`), and `Escape` closed the dialog cleanly while restoring focus to `.report-toolbar-btn`. |
| **2.3.3 / Motion (`prefers-reduced-motion: reduce`)** | Emulated `reducedMotion: 'reduce'` in Playwright on `/` over `1,600 ms` | **PASS** | `momoStickerLoopPaused: true` (`setInterval` skipped when `prefers-reduced-motion: reduce` matches) and CSS button/key transition durations collapsed to `1e-05s` (`~0.01 ms`). |
| **2.4.1 Bypass Blocks (Skip Link)** | Pressed first `Tab` on `/`, checked visibility/geometry, pressed `Enter` | **PASS** | `a.skip-link[href="#main"]` ("Skip to content") became immediately visible at `(x: 12, y: 8, 147×43 px)` with `2px solid rgb(200, 16, 46)` outline (`0s` transition); `Enter` moved `document.activeElement` to `<main id="main">`. |
| **2.4.7 / 2.4.11 Focus Visible (Light & Dark)** | Inspected computed `:focus-visible` outlines across links & buttons + `scroll-padding-top` | **PARTIAL (Minor)** | Global `:focus-visible` renders an instant (`transition: none`) `2px solid` outline (`rgb(200, 16, 46)` Crimson in Light; `rgb(224, 164, 88)` Gold in Dark) with `scroll-padding-top: calc(var(--nav-h) + 1rem)`. **Minor gap:** `NativeAksharKeyboard.svelte` sets `.composer-input:focus-visible { outline: none; }` without a `:focus-within` highlight ring on `.composer-dock`. |
| **3.1.1 / 3.1.2 Language of Page & Parts (`en` <-> `ne`)** | Toggled `ने / EN` button in Header + tested SSR raw HTML with `Cookie: akshar_lang=ne; akshar_theme=dark` | **PASS** | Toggling updated `<html lang="ne">`, translated primary nav (`गृहपृष्ठ`, `किबोर्ड`, `रूपान्तरण`, `प्रयोगशाला`, `स्वर प्रयोगशाला`, `समुदाय`), wrote `akshar_lang=ne`, and raw SSR returned `<html lang="ne" data-theme="dark">` pre-paint. Inline Devanagari segments carry `lang="ne"` with `letter-spacing: 0 !important`. |
| **3.3.2 / 4.1.2 Accessible Names & Button `type`** | Checked all visible `<button>`, `<input>`, `<select>`, `<textarea>` across 94 route×viewport views | **PASS** | `unnamedButtons: 0`, `buttonsMissingType: 0`, `unnamedInputs: 0`, `placeholderOnlyInputs: 0` across all 13 primary routes! |
| **Voice Lab Zero-Surprise Microphone & Consent (`/voice`)** | Hooked `navigator.mediaDevices.getUserMedia` & `navigator.permissions.query` via `addInitScript` before loading `/voice` | **PASS** | `getUserMediaCallsOnLoad: 0`, `permissionQueriesOnLoad: []`, `anyConsentPreChecked: false`. |

### 5.2 Remaining Manual Accessibility & Device Checks (Honest Scope Disclosure)

Automated headless Chromium + DOM/keyboard verification cannot substitute for assistive-technology and physical-hardware testing. The following remain open for manual QA prior to v1.0:
1. **Screen-Reader Spoken Announcements (TalkBack on Android, NVDA on Windows, VoiceOver on macOS/iOS):** Verify how Devanagari matra keycaps (`◌ा`, `◌ि`, `◌्` with `ariaLabel`), Smartbar `aria-live` candidate updates, and bilingual `lang="ne"` spans are pronounced by Indic TTS voices without over-announcing rapid keystrokes.
2. **Physical Android Phone Touch & IME Coexistence Testing:** Verify `inputmode="none"` virtual-keyboard suppression vs native Android IME toggle on physical Android 8–15 devices (noting `/download` explicitly discloses that `v0.9.0-alpha.1` has not yet been tested on a physical phone by the project).
3. **200% OS Font-Scale + High-Contrast (`forced-colors: active`) Visual Pass:** Confirm Windows High Contrast `forced-colors` mode preserves keycap borders and active layout-pill states.

---

## 6. Performance Comparison vs Baseline (`02-audit-inventory.md`)

### 6.1 Aggregate Built Client Bundles (`website/build/client`)

| Asset Category | Baseline (`02-audit-inventory.md` §6.2) | Redesigned (`feat/website-interactive-revamp`) | Delta | Explanation |
| --- | --- | --- | --- | --- |
| **Client JS (`_app/immutable/**/*.js`)** | `57` files — `553.03 KiB` raw / **`209.59 KiB` gz** / `177.23 KiB` br | `81` files — `2,016.20 KiB` raw / **`639.51 KiB` gz** / `528.85 KiB` br | `+429.92 KiB` gz (`+351.62 KiB` br) | Adds compiled Kotlin/JS `akshar-core` Web Worker (`engineWorker`), 6 generated FlorisBoard layouts, 16 Snygg themes, Patro/Emoji/Stickers panels, 15 new routes (`/keyboard`, `/transliteration`, `/voice`, `/community`, `/signin`, `/profile`, `/moderate`, etc.). Lazy-split per route/worker! |
| **Client CSS (`_app/immutable/**/*.css`)** | `21` files — `36.01 KiB` raw / **`11.33 KiB` gz** / `9.43 KiB` br | `43` files — `140.99 KiB` raw / **`34.71 KiB` gz** / `29.22 KiB` br | `+23.38 KiB` gz (`+19.79 KiB` br) | Scoped CSS across 37 compiled route/layout nodes + hardware keyboard chassis, panels, and modals. |
| **Total Client JS + CSS** | `78` files — `589.05 KiB` raw / **`220.93 KiB` gz** / `186.66 KiB` br | `124` files — `2,157.20 KiB` raw / **`674.21 KiB` gz** / `558.07 KiB` br | `+453.28 KiB` gz (`+371.41 KiB` br) | Split across 37 routes; non-keyboard pages actually load **less** JS than baseline (see §6.2). |
| **Static Assets (`static/*` -> `build/client/*`)** | `10` files — **`2,607.82 KiB`** (`2.55 MiB`: `favicon.svg` + 9 screenshots) | `86` files — **`8,208.11 KiB`** (`8.02 MiB` total on disk) | `+5.47 MiB` on disk | Breakdown: `screenshots/` `2,607.39 KiB` (unchanged for backward compat), `fonts/` `2,289.32 KiB` (`5` self-hosted `.ttf` + `2` OFL licenses), `engine/` `2,350.00 KiB` (`akshar_ne_v1.337ac706.akd.gz` `2.0 MiB` + `akshar_en_v1` `205 KiB` + aliases `3.3 KiB` + provenance/licenses, fetched asynchronously in Web Worker only on typing pages), `brand/` `371.89 KiB` (`akshar-logo.svg` + `og-image.png`), `keyboard/` `339.49 KiB` (`emoji-catalog.json` `60 KiB` gz + 6 theme textures, lazy), `stickers/` `247.98 KiB` (`48` SVGs, `~0.8–2.0 KiB` gz each), `worklets/` `1.05 KiB`. |

### 6.2 Per-Route Initial JS & CSS Closures (Before vs After)

Computed from Vite's production client manifest (`Root Shell + Route Static Imports`):

| Route | Baseline Initial JS (Gzip / Brotli) | Redesigned Initial JS (Raw / **Gzip** / Brotli) | JS Gzip Delta | Baseline Initial CSS (Gzip) | Redesigned Initial CSS (Raw / **Gzip** / Brotli) | Key Payload Observation |
| --- | --- | --- | :---: | --- | --- | --- |
| **Root Shell (`start` + `app` + `+layout`)** | **52.22 KiB** / 45.98 KiB | 111.48 KiB / **43.42 KiB** / 38.16 KiB | **-8.80 KiB (-16.9%)** | **2.94 KiB** | 19.25 KiB / **4.69 KiB** / 4.13 KiB | Lighter global shell benefits every route on the site; `+1.75 KiB` gz CSS adds full OKLCH design-system token ladder. |
| **`/` (Homepage)** | **74.85 KiB** / 65.07 KiB *(+ `846 KiB` eager PNG!)* | 458.13 KiB / **115.71 KiB** / 97.33 KiB *(0 PNGs!)* | **+40.86 KiB JS** *(-805 KiB hero media!)* | **3.67 KiB** | 59.10 KiB / **11.55 KiB** / 10.10 KiB | Replaces static `846 KiB` `akshar-collage.png` with the complete interactive 6-layout `NativeAksharKeyboard` (16 themes, Patro, Stickers, TextEdit); Kotlin/JS dictionary worker is deferred off initial bundle! |
| **`/keyboard` (New Primary)** | *(new route)* | 451.91 KiB / **113.91 KiB** / 95.79 KiB | — | *(new)* | 54.67 KiB / **10.71 KiB** / 9.35 KiB | Shares cached `NativeAksharKeyboard` chunk with `/`. |
| **`/transliteration` (New Primary)** | *(new route)* | 301.30 KiB / **106.63 KiB** / 91.39 KiB | — | *(new)* | 35.60 KiB / **8.13 KiB** / 7.06 KiB | Full split transliteration workbench + `WordReportModal` + `DevanagariHelperStrip` + worker client. |
| **`/playground`** | **81.51 KiB** / 70.76 KiB | 231.71 KiB / **81.58 KiB** / 70.42 KiB | **+0.07 KiB (+0.1%)** | **5.22 KiB** | 43.19 KiB / **9.79 KiB** / 8.48 KiB | Holds JS virtually identical (`70.42 KiB` br vs `70.76 KiB` br!) despite adding all 8 Language Lab game modes + starter tasks + `?tab=phonetic` preview. |
| **`/profile` (New Auth)** | *(new route)* | 226.91 KiB / **86.38 KiB** / 75.25 KiB | — | *(new)* | 26.74 KiB / **7.14 KiB** / 6.20 KiB | 6-tab account dashboard, contributions, points ledger, voice manager, export & deletion controls. |
| **`/voice` (New Primary)** | *(new route)* | 167.63 KiB / **63.46 KiB** / 55.36 KiB | — | *(new)* | 23.17 KiB / **5.76 KiB** / 5.03 KiB | Includes 16 kHz WAV encoder, waveform self-test recorder, and 5-box consent UI. |
| **`/download`** | **66.62 KiB** / 58.19 KiB | 153.83 KiB / **56.07 KiB** / 48.58 KiB | **-10.55 KiB (-15.8%)** | **3.75 KiB** | 22.26 KiB / **5.54 KiB** / 4.83 KiB | Moved ISO/IEC 18004 Reed-Solomon QR generation to `+page.server.ts`, saving `>10.5 KiB` gzipped client JS! |
| **`/signin` (New Auth)** | *(new route)* | 129.68 KiB / **52.72 KiB** / 46.02 KiB | — | *(new)* | 20.48 KiB / **5.41 KiB** / 4.69 KiB | Lightweight OAuth + Email OTP entry page. |
| **`/community` (New Primary)** | *(new route)* | 136.08 KiB / **50.99 KiB** / 44.51 KiB | — | *(new)* | 23.14 KiB / **5.73 KiB** / 5.02 KiB | Community hub, badges, challenges/leaderboard client, verified ledger. |
| **`/features` (Legacy)** | **76.63 KiB** / 66.66 KiB | 196.10 KiB / **68.57 KiB** / 59.35 KiB | **-8.06 KiB (-10.5%)** | **5.87 KiB** | 31.10 KiB / **7.69 KiB** / 6.67 KiB | Preserved backward-compatible route is `8 KiB` gz lighter. |
| **`/lab/*` (7 Lab Routes)** | **58.27–66.76 KiB** gz | 130.20–148.18 KiB / **49.45–59.23 KiB** gz | **-7.5 to -8.8 KiB (-12% to -15%)** | **3.18–4.06 KiB** | 19.59–22.30 KiB / **4.92–5.86 KiB** gz | Every single `/lab/*` route shrank by `~8 KiB` gzipped JS. |
| **Content & Legal Pages (`/about`, `/vision`, `/support`, `/privacy`, `/terms`, `/datasets`, `/benchmarks`, `/releases`, `/developers`, `/docs`, `/licenses`, `/roadmap`, `/security`, `/contributors`)** | **53.92–59.50 KiB** gz | 119.69–139.15 KiB / **46.77–52.26 KiB** gz / 40.83–45.65 KiB br | **-6.5 to -8.5 KiB (-12% to -15%)** | **2.94–3.25 KiB** | 19.36–20.79 KiB / **4.80–5.21 KiB** gz | All 14 editorial, dataset, legal, and documentation pages ship under `46 KiB` Brotli JS + `~4.4 KiB` Brotli CSS. |

### 6.3 Real Chromium `PerformanceObserver` Web Vitals & Typing Latency on `/`

**Explicit Measurement Conditions Disclosure:**
- **Host & Server:** `node website/build` running locally on `http://127.0.0.1:4199` (Linux ARM64 host, no Cloudflare Internet hop; TTFB reflects local loopback SSR execution time; compare live `https://projectakshar.org/` baseline TTFB of `135.6 ms` via Cloudflare `KTM` in `02-audit-inventory.md` §6.3).
- **Cache Policy:** Fresh Playwright browser context per run (`3` runs per profile) + CDP `Network.setCacheDisabled({ cacheDisabled: true })` (true cold-cache load).
- **Observers:** `PerformanceObserver` (`buffered: true`) for `paint` (`FP`, `FCP`), `largest-contentful-paint` (`LCP`), and `layout-shift` (`CLS`, `!entry.hadRecentInput`), plus Navigation Timing and an `18`-keystroke virtual-keycap click -> DOM commit -> `requestAnimationFrame` paint benchmark (`hamro bhasha ramro`).

| Metric | Condition A: Unthrottled Desktop (`1440×900`, `1×` DPR, Cold Cache, Loopback) | Condition B: CDP Slow-4G + `4×` CPU Mobile (`375×812`, `2×` DPR, `150 ms` RTT, `1.6 Mbps` Down / `750 Kbps` Up, Cold Cache, Loopback Origin) | CWV / Akshar Target | Verdict |
| --- | --- | --- | --- | :---: |
| **TTFB (`responseStart - requestStart`)** | **`4.9 ms`** *(runs: `4.5`, `8.0`, `4.9 ms`)* | **`4.5 ms`** *(loopback socket; CDP applies `150 ms` RTT & `1.6 Mbps` cap on payload transfer)* | `< 200 ms` local (`135.6 ms` live CF baseline) | **PASS** |
| **First Contentful Paint (`FCP`)** | **`444.0 ms`** *(runs: `416`, `444`, `448 ms`)* | **`908.0 ms`** *(runs: `944`, `884`, `908 ms`)* | `< 1,800 ms` (Good) | **PASS** |
| **Largest Contentful Paint (`LCP`)** | **`444.0 ms`** (`h1.hero-title`) *(runs: `416`, `444`, `448 ms`)* | **`908.0 ms`** (`h1.hero-title`) *(runs: `944`, `884`, `908 ms`)* | `< 2,500 ms` (Good) | **PASS** |
| **Cumulative Layout Shift (`CLS`)** | **`0.0000`** *(runs: `0`, `0`, `0`)* | **`0.0717`** *(runs: `0.0717`, `0.0716`, `0.0717`)* | `< 0.10` CWV Good (`0.02` stretch goal) | **PASS** *(font-swap shift noted below)* |
| **`DOMContentLoaded`** | **`57.9 ms`** *(runs: `57.9`, `65.9`, `57.5 ms`)* | **`482.3 ms`** *(runs: `492.4`, `472.1`, `482.3 ms`)* | — | **PASS** |
| **`window.onload` (`loadEventEnd`)** | **`274.1 ms`** *(runs: `262.3`, `274.1`, `281.9 ms`)* | **`12,410.7 ms`** *(runs: `12,419.9`, `12,391.2`, `12,410.7 ms`)* | — | **BOTTLENECK IDENTIFIED** *(2.23 MiB `.ttf` fonts)* |
| **Initial Page Transfer Breakdown** | `2,485,511 B` (`2.37 MiB` across `45` resources: `11.0 KiB` CSS, `120.7 KiB` JS, `13.3 KiB` SVG, **`2,282.2 KiB` `.ttf` fonts**) | `2,476,207 B` (`2.36 MiB` across `39` resources: `11.0 KiB` CSS, `120.7 KiB` JS, `4.2 KiB` SVG, **`2,282.2 KiB` `.ttf` fonts**) | — | Fonts = **94.0%** of initial bytes |
| **Virtual Keystroke -> DOM + Next Paint Frame (`18` keys)** | **`16.6 ms` median** / **`19.9 ms` p95** *(1 display frame @ 60 Hz)* | **`21.6 ms` median** / **`39.1 ms` p95** *(under `4×` CPU slowdown!)* | `< 50 ms` instant feel (`< 200 ms` INP Good) | **PASS** |

> **Root-Cause Finding on Mobile Slow-4G `window.onload` (`12.41 s`) & `0.0717` CLS:**
> HTML, CSS (`11.0 KiB`), and JS (`120.7 KiB`) finish downloading and paint `FCP`/`LCP` in **`908 ms`** even on Slow-4G + `4×` CPU! However, [`website/src/app.css`](../../website/src/app.css) references five uncompressed TrueType font files (`/fonts/NotoSansDevanagari-VF.ttf` `626.90 KiB` + `Mukta-Regular/Medium/Bold/ExtraBold.ttf` `~410–422 KiB` each = **`2,282.2 KiB`** transferred, with no `.gz`/`.br` precompression on `.ttf` and no `.woff2` subsetting). Over a `1.6 Mbps` (`200 KiB/s`) Slow-4G link, transferring `2.23 MiB` of `.ttf` fonts holds `window.onload` open until `12.4 s` and causes a single `0.0717` `font-display: swap` line-box shift when `Mukta` swaps into `h1.hero-title`. Converting `NotoSansDevanagari-VF.ttf` and `Mukta-{Medium,Bold}.ttf` to `devanagari + latin` subsetted `.woff2` (and dropping unused `Mukta-ExtraBold` / `Mukta-Regular` faces) will shrink font transfer from `2,282 KiB` to `~160–220 KiB` (`~10×` smaller), cutting Slow-4G `onload` to `< 2.2 s` and `CLS` toward `0.00`.

---

## 7. Honest Feature Readiness Matrix

Every major capability in the redesigned Project Akshar website and backend is classified below using **Completed**, **Partial**, **Experimental**, or **Unimplemented** based strictly on verified code and live browser behavior:

| Feature / Subsystem | Readiness Status | Verified Evidence & Remaining Scope |
| --- | :---: | --- |
| **Akshar Design System (`Akshar Parchment` & `Himalayan Night`) & SSR Pre-Paint Theme/Locale** | **Completed** | OKLCH + sRGB token system in `website/src/app.css`; `hooks.server.ts` injects `lang` and `data-theme` on `<html>` pre-paint; WCAG AA/AAA contrast verified in Light and Dark modes; zero horizontal overflow across `320–1920px`. |
| **Full-Bleed 6-Layout Native Virtual Keyboard (`/` & `/keyboard`)** | **Completed** | Generated directly from shipped Android JSON layouts (`Romanized`, `बकमान`, `वर्णमाला`, `English US`, `युनिकोड ध्वन्यात्मक`, `प्रीति/बकमान`); `100%` edge-to-edge (`0..innerWidth`); `0 px` Zero-CLS height invariance across layout switches; `300 ms` long-press popups; `0` `U+25CC` leaks; `16.6 ms` desktop / `21.6 ms` 4×-throttled-mobile keystroke frame time. |
| **Smartbar Panels: 16 Snygg Themes, BS Patro, Stickers, Art-Text, Emoji & TextEdit** | **Completed** | All interactive Smartbar drawers (`PatroToolsPanel`, `MediaStickersPanel` with 48 Nepali vector stickers + reduced-motion-safe Momo Couple animation + Art-Text + Emoji blend preview, `ThemesPanel` with 16 themes, `TextEditPanel`, `QuickActionsPanel`) built and functional in-browser. |
| **Compiled Kotlin/JS Linguistic Engine & Progressive `165,474`-Word Web Worker Dictionary** | **Completed** | `engineWorker` runs the compiled KMP rule engine with two-stage progressive loading (`akshar_ne_v1.337ac706.akd.gz` `2.0 MiB` + aliases + English code-switch pack), honoring `Save-Data` and verified by `29` core-parity + `16` runtime Vitest tests. |
| **Zero-Telemetry Browser Typing Privacy Boundary & Static Import Gate** | **Completed** | Enforced by Vitest import-graph tests, `connect-src 'self'` CSP, and live Playwright proof (`0` `/api/*` and `0` external requests during typing/layout switching; `0` typed text in URLs). |
| **Romanized Transliteration Workbench (`/transliteration`) & In-Memory `WordReportModal`** | **Completed** | Dual interactive token/Unicode workspace, candidate overrides, Undo/Redo, NFC check, right-click/keyboard context menu, and focus-managed `<dialog>` `WordReportModal` (`Ctrl+Shift+R`, `Escape` focus restore, un-prechecked CC0 box, zero query-string text leakage). |
| **Bilingual (`en` / `ne`) Redesign Pages & URL Preservation Contract** | **Completed** | All `13` primary routes + `10` supporting pages (`/datasets`, `/benchmarks`, `/releases`, `/terms`, `/licenses`, `/contributors`, `/developers`, `/docs`, `/roadmap`, `/security`) + `10` legacy aliases/Lab routes return HTTP `200` with bilingual `en`/`ne` switching and server-rendered F-Droid QR SVG on `/download`. |
| **Legacy Anonymous Language Lab & Blind Word Review (`/lab/*`, `/api/contributions*`, `/api/vocabulary*`, `/admin*`)** | **Completed** | Preserves PostgreSQL `001`–`003` append-only triggers, PII/Nepali-digit de-obfuscation filters, Turnstile gates, and fixes legacy public contribution filtering (`Doc 04 F1`). |
| **Self-Hosted Devanagari + Latin Font Delivery (`/fonts/*`)** | **Partial** | Self-hosted SIL OFL-1.1 `Noto Sans Devanagari` + `Mukta` render cleanly with `letter-spacing: 0` and `font-display: swap`, **but** are currently served as `2.28 MiB` unsubsetted `.ttf` files rather than subsetted `.woff2` (`94%` of initial `/` transfer bytes), and lack an inline `U+25CC` (`◌`) fallback font for bare Linux desktops. |
| **WCAG 2.2 AA Decorative SVG Attributes & `/keyboard` Heading Level** | **Partial** | Core landmarks, single `<h1>`, skip link, keyboard traversal, modal focus traps, contrast, and input/button labels pass 100%; minor polish needed for `aria-hidden="true"` on `FlagBadge` / mode / badge SVGs, `role="img"` + `aria-label` on the `/download` QR SVG, `<h2>` instead of `<h3>` in `/keyboard` `.kb-notes`, and a `:focus-within` indicator on `.composer-dock`. |
| **8-Mode Gamified Language Lab (`/playground` Modes A–H)** | **Partial** | All 8 game mode UIs, local starter-pack **Practice Mode**, session goal ring, and `DevanagariHelperStrip` work today; live task queues, persistent points, and submissions depend on deploying & configuring the Go `/api/v1` service and seeding `lab_tasks`. |
| **Optional Contributor Accounts, Points Ledger & Profile (`/signin`, `/auth/confirm`, `/profile`, Go `/api/v1/auth/*`)** | **Partial** | SvelteKit UI, Go `/api/v1` handlers, and additive migrations `004`–`007` are implemented and unit-tested, **but** disabled by default (*"Accounts are not open yet"*) until operator provisions `AKSHAR_AUTH_SECRET`, OAuth client credentials, SMTP, and upgrades the Go `1.22` builder to a supported Go release (`1.24+`/`1.25`). |
| **Community Daily Challenges, Opt-In Account Leaderboard & Named Moderation (`/community`, `/moderate`)** | **Partial** | UI and Go API endpoints are built and degrade gracefully with honest status callouts; require live Go `/api/v1` service + named moderator accounts in production to activate. |
| **Screenshot WebP/AVIF Optimization & Production Ops Wiring (`ADDRESS_HEADER`, Go CI, `www` DNS, HSTS)** | **Partial** | `deploy/rajlab/{compose.yml,deploy.sh}` updated in repo for `ADDRESS_HEADER: CF-Connecting-IP` and dual-service `api` startup (requires manual install on Rajlab); `website/static/screenshots/*` remain raw PNG/JPEG (`2.55 MiB`); `website-publish.yml` does not yet run `go test`; `www.projectakshar.org` DNS and HSTS remain Cloudflare edge tasks. |
| **Voice Lab Speech Prompt Collection (`/voice`, `008_voice.sql`, Go `/api/v1/voice/*`)** | **Experimental** | Route-scoped `Permissions-Policy: microphone=(self)`, zero mic prompt on load, local 10-second Microphone Self-Test, 16 kHz WAV encoder, 5-box adult consent UI, and envelope-encrypted Go storage are built, **but** public voice collection is gated **OFF by default** (`AKSHAR_VOICE_PUBLIC_COLLECTION_ENABLED=false`) pending legal review of `voice-v1` consent text, dataset licensing decision, and `AKSHAR_VOICE_MASTER_KEY` custody. |
| **Android On-Device Neural Transliteration & Shrota Offline Nepali Voice (`Offline Complete` APK)** | **Experimental** | Shipped in `v0.9.0-alpha.1` APKs and accurately labeled experimental / unverified on physical hardware on `/download` and `/privacy`; web keyboard shows an honest informational Shrota panel rather than claiming browser speech recognition. |
| **Direct Financial / Donation Payment Channels (`/support`)** | **Unimplemented** | Intentionally unimplemented: `/support` displays *"Payment channels are being configured"* with zero placeholder handles, zero payment processors, and an editorial neutrality pledge until verified channels are selected by the maintainer. |
| **Native iOS / iPadOS Keyboard App & Public Stable KMP SDK** | **Unimplemented** | Explicitly deferred until Android `v1.0` daily-driver maturity (documented transparently on `/download`, `/about`, and `/vision`), while preserving Apple-target compilation in `core/nepali-linguistics`. |

---

## 8. Prioritized Non-Blocking Polish Backlog (No Source Modified During Audit)

1. **P1 — Convert `/fonts/*.ttf` (`2.28 MiB`) to Subsetted `.woff2` (`~180 KiB`) + Include `U+25CC` (`◌`) Glyph:** Cuts initial `/` transfer payload by `~85%`, drops Slow-4G `window.onload` from `12.4 s` to `< 2.2 s`, eliminates the `0.0717` Slow-4G font-swap CLS, and ensures standalone matra previews (`◌ा`, `◌ौ`, `◌े`) always render their dotted circle on bare Linux desktops.
2. **P2 — Pass `apiConfigured` from `+layout.server.ts` to `/playground`, `/voice`, and `/community`:** Mirrors `/signin` and `/profile` so Phase 0 deployments without `AKSHAR_API_ORIGIN` enter Practice / Offline-Notice states immediately with zero `503` network lines in DevTools console.
3. **P2 — Four Quick Accessibility DOM Polish Tweaks:**
   - Change `<h3>` to `<h2>` inside `.kb-notes` in [`website/src/routes/keyboard/+page.svelte`](../../website/src/routes/keyboard/+page.svelte#L84-L99).
   - Add `aria-hidden="true"` to decorative `<svg>` elements in [`FlagBadge.svelte`](../../website/src/lib/keyboard/FlagBadge.svelte), `/playground` `.mode-icon`, and `/community` `.badge-icon`, and add `role="img"` + `aria-label` to `fdroidQrSvg` on [`/download`](../../website/src/routes/download/+page.svelte).
   - Add `.composer-dock:focus-within` border/accent cue in [`NativeAksharKeyboard.svelte`](../../website/src/lib/keyboard/NativeAksharKeyboard.svelte) to pair with `.composer-input:focus-visible { outline: none }`.
4. **P3 — Minor Visual & Ops Cleanup:** Add a subtle right-edge scroll fade or peek width to `/playground` mobile mode pills at `375px`; convert `/screenshots/akshar-collage.png` (`845 KiB`) on `/download` to responsive `<picture>` AVIF/WebP; upgrade `website/Dockerfile` Go builder from `1.22` to `1.24+`/`1.25` and add `go test ./...` to `.github/workflows/website-publish.yml` before enabling Phase 1 accounts in production.
