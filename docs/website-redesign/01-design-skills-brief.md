# Akshar Design Skills Brief (Unified Rulebook)

- **Target Project**: Project Akshar (`https://projectakshar.org`) — complete website rebuild in [`website/`](../../website) (SvelteKit 2 + Svelte 5 runes + strict TypeScript + `@sveltejs/adapter-node`, branch `feat/website-interactive-revamp`)
- **Brand Anchor**: [`docs/UI_UX_DESIGN.md`](../UI_UX_DESIGN.md) — **Akshar (अक्षर)**, *"Your language. Your keyboard. Your privacy."*
- **Status**: Authoritative single rulebook for all downstream website engineering, design, and QA agents. Where the four upstream skill repositories disagree, **Section 4 (Conflict Resolution Matrix)** governs.
- **Security Note**: All four repositories were shallow-cloned into an isolated scratch directory outside this git repository and checked out at exact verified commit SHAs. **Zero upstream scripts, installers, or hooks were executed.**

---

## 1. Pinned Source Repositories, Licenses & Inspected Inventory

All four repositories are licensed under the **MIT License**, which is fully compatible with Akshar's **Apache-2.0** website source license (and imposes no obligations on Akshar's **CC0-1.0** Language Lab datasets). We synthesize principles and design rules without vendoring upstream runtime code or executing upstream scripts. If attribution is included in `THIRD_PARTY_NOTICES.md` or design docs, retain the exact copyright lines below.

| Short Name | Repository URL | Pinned Commit SHA | License & Copyright Line | Attribution / Asset Caveats |
| --- | --- | --- | --- | --- |
| **ui-ux-pro-max-skill** | `https://github.com/nextlevelbuilder/ui-ux-pro-max-skill` | `ec6f956a4c4aff66d1ff1e6eec879010ef582746` | MIT — `Copyright (c) 2024 Next Level Builder` | Code/data MIT. Retain notice if distributing copies/substantial portions. |
| **taste-skill** | `https://github.com/leonxlnx/taste-skill` | `bada7b70eb0c0f0d59ebfeac5c3022d54646b0eb` | MIT — `Copyright (c) 2026 Leonxlnx` | Taste Skill v2.6. MIT for skill docs/tooling; bundled fonts require keeping `OFL.txt` if used. |
| **emilkowalski-skills** | `https://github.com/emilkowalski/skills` | `82d613b20ae1ef6e8c1951232d8f8edabf784f95` | MIT — `Copyright (c) 2026 Emil Kowalski` | Code/docs MIT. Retain notice if distributing copies/substantial portions. |
| **hallmark** | `https://github.com/nutlope/hallmark` | `04977e15f3dfd6ee4b74c887dac3eb52665d6c92` | MIT — `Copyright (c) 2026 Hallmark contributors` | Hallmark v2.0.0. Its photo index (`photos.json`) references Wikimedia Commons files under CC0/PD/CC BY/CC BY-SA (must credit each photo if used); intentionally forbids AI picking from Unsplash/Pexels/Pixabay. |

### 1.1 Inspected File Inventory (Read-Only)

- **ui-ux-pro-max-skill**
  - `LICENSE`, `README.md` (lines 1–200)
  - `.claude/skills/ui-ux-pro-max/SKILL.md` (full)
  - `.claude/skills/ui-ux-pro-max/references/quick-reference.md` (full — all 10 categories / 141 UX rules)
  - `src/ui-ux-pro-max/data/google-fonts.csv` (verified `Mukta`, `Noto Sans Devanagari`, `Noto Serif Devanagari` metadata)
  - `src/ui-ux-pro-max/data/ux-guidelines.csv` (verified rule #120 `IME Composition Enter`, #102, #108, #123, #126, #137, #138)
  - `src/ui-ux-pro-max/data/stacks/svelte.csv` (verified Svelte 5 runes guidance)
  - Scripts inspected (NOT executed): `.claude/skills/ui-ux-pro-max/scripts/search.py`, `stack/scripts/design-audit.mjs`, `stack/scripts/setup.sh`
- **taste-skill**
  - `LICENSE`, `README.md` (lines 1–200)
  - `skills/taste-skill/SKILL.md` (full)
  - `skills/taste-skill/references/craft.md` (full)
  - `skills/taste-skill/references/motion.md` (full)
  - `skills/taste-skill/references/writing.md` (full)
  - `skills/taste-skill/references/interactions.md` (full)
  - Scripts inspected (NOT executed): `install.sh`, `skills/taste-skill/scripts/look.mjs`, `skills/taste-skill/scripts/gate.mjs`
- **emilkowalski-skills**
  - `LICENSE`, `README.md` (full)
  - `skills/emil-design-eng/SKILL.md` (lines 1–400)
  - `skills/apple-design/SKILL.md` (full)
  - `skills/review-animations/STANDARDS.md` (full)
  - `skills/mobile-native/SKILL.md` (lines 1–160)
  - `skills/break-ui/SKILL.md` (lines 1–120)
  - `skills/fix-layout-shift/SKILL.md` (lines 1–100)
  - `ui-cheatsheet.md`, `performance-cheatsheet.md` (full)
  - Scripts check: No `.sh`/`.js`/`.mjs`/`.py`/`.cjs` executable scripts exist in this repo.
- **hallmark**
  - `LICENSE`, `README.md` (full)
  - `skills/hallmark/SKILL.md` (full)
  - `skills/hallmark/references/gates.md` (full — Floor, Reflex, Finish, Judged clauses)
  - `skills/hallmark/references/craft.md` (full)
  - `skills/hallmark/references/responsive.md` (full)
  - `skills/hallmark/references/dark-mode.md` (full)
  - `skills/hallmark/references/microinteractions.md` (full)
  - Scripts inspected (NOT executed): `skills/hallmark/scripts/sloplint.mjs`, `skills/hallmark/scripts/capture.mjs`

### 1.2 Upstream Script Safety Inspection Summary

| Script | Observed Behavior (Static Read Only) | Executed? |
| --- | --- | --- |
| `ui-ux-pro-max-skill/stack/scripts/setup.sh` | Runs `npm install`, `npx playwright install chromium`, and `npx --yes ui-ux-pro-max-cli init --ai claude` (network downloads + mutates user/project config). | **NO** |
| `ui-ux-pro-max-skill/stack/scripts/design-audit.mjs` | Local Playwright script opening a URL/file across 360/390/768/1024/1440/1920px viewports and checking overflow, unsized images, mobile tap targets, focus visibility, contrast, headings, and console errors. | **NO** |
| `ui-ux-pro-max-skill/.claude/skills/ui-ux-pro-max/scripts/search.py` | Local stdlib-only Python BM25 CSV search & design-system/token generator; writes files only when `--persist` or `--preview` is passed. | **NO** |
| `taste-skill/install.sh` | Symlinks `skills/*` into `$HOME/.claude/skills` and/or `$HOME/.codex/skills` (or Windows junctions). | **NO** |
| `taste-skill/skills/taste-skill/scripts/look.mjs` | Local Chrome/Chromium audit server bound to `127.0.0.1:5460–5479`; captures 1440/390/1024/768/320px screenshots and JSON reports; notes page scripts run inside headless Chrome. | **NO** |
| `taste-skill/skills/taste-skill/scripts/gate.mjs` | Agent Stop-hook finish gate writing `.taste-skill/build.json` / `gate.json` and running headless Chrome checks (`consistency.mjs`, `layout/check.mjs`). | **NO** |
| `hallmark/skills/hallmark/scripts/sloplint.mjs` | Zero-dependency Node 18+ static checker across `.html`, `.css`, `.svelte`, `.jsx`, `.tsx`, `.vue`, `.astro`, with optional `--render` headless Chrome pass and `--before`/`--kept` redesign diffing. | **NO** |
| `hallmark/skills/hallmark/scripts/capture.mjs` | Puppeteer-core screenshot helper targeting URLs/files or `--cdp <port>` across 1440/1280/834/390px viewports. | **NO** |

### 1.3 Baseline Gap Observed in Current Website Code

Current [`website/src/app.css`](../../website/src/app.css) drifts from the official Akshar palette in [`docs/UI_UX_DESIGN.md`](../UI_UX_DESIGN.md):
- Current web: `--bg: #faf7f2`, `--text: #1b1917`, `--accent: #b91c1c`, dark `--bg: #111318`, `--font-sans: 'Inter', 'Noto Sans Devanagari', ...`
- Official Akshar identity: **Himalayan Deep Indigo** `#1B2A4A`, **Crimson Rhododendron (Lali Gurans)** `#C8102E`, **Warm Parchment** `#FAF6F0`, **Gold Accent (Marigold / Brass)** `#E0A458`, **Noto Sans Devanagari** + **Mukta** (SIL OFL-1.1).

The rebuild should align the website's `:root` token system (in OKLCH + hex fallbacks) directly with [`docs/UI_UX_DESIGN.md`](../UI_UX_DESIGN.md).

---

## 2. Distilled Principles Tailored to Akshar

### 2.1 Apple-Inspired Craftsmanship (from `emilkowalski-skills` + `hallmark`)
- **Directness & low latency**: Respond on `pointerdown` / `:active` immediately rather than waiting for `click`/release. Eliminate artificial delays and 300ms tap delays (`touch-action: manipulation`).
- **Four human needs**: Every screen serves *safety/predictability, understanding, achievement,* and *joy* — never decorative noise.
- **Simplicity, not minimalism**: Show the common path first (try typing Nepali immediately), with progressive disclosure for layouts (Bakaman / Romanized / Direct / English), morphology details, and Language Lab tooling.
- **Materials & depth**:
  - Use translucent layers (`backdrop-filter: blur(20px) saturate(180%)` with semi-transparent tinted background and a bright 1px top/bottom highlight edge) **only** for floating chrome that scrolls over content (sticky header, floating drawer/sheet).
  - Never stack a translucent surface on top of another translucent surface.
  - Pair modal tasks with a dimming scrim; keep parallel non-blocking panels (e.g., layout cheatsheet drawer) un-scrimmed.
  - Pair with `@media (prefers-reduced-transparency: reduce)` solid fallback and `@media (prefers-contrast: more)` crisp border fallback.
- **Unseen details compound**: Match nested radii (`inner = outer - padding`, minimum `2px`), keep `flex-shrink: 0` on icons/avatars, use `font-variant-numeric: tabular-nums` on benchmark scores, word counts, and timers, use `Intl.PluralRules` / `Intl.NumberFormat` for counts, and reserve `min-height: 1lh` for form helper/error slots.

### 2.2 Devanagari + Latin Typography Pairing
Sources: [`docs/UI_UX_DESIGN.md`](../UI_UX_DESIGN.md), `ui-ux-pro-max-skill` (`google-fonts.csv` + `ux-guidelines.csv`), `emilkowalski-skills` (`apple-design` §15), `hallmark` (`craft.md` §1).

- **Approved Font Families (2 primary + 1 monospace outlier = max 3)**:
  1. **Primary UI, Body & Keycap Font**: `Noto Sans Devanagari` (Google, SIL OFL-1.1, variable `wght: 100..900`, `wdth: 62.5..100`, covers `devanagari | latin | latin-ext`) paired with a clean Latin sans fallback (e.g., `system-ui, -apple-system, BlinkMacSystemFont, 'Segoe UI', sans-serif`, or `Inter` *strictly for body/Latin fallback*, never as an unstyled display face).
  2. **Editorial / Display Accent Font**: `Mukta` (Ek Type, SIL OFL-1.1, weights `200–800`, covers `devanagari | latin | latin-ext`). Warm, balanced Nepali-native proportions; harmonizes Devanagari shirorekha with Latin geometry.
  3. **Outlier (Code, Unicode Codepoints, Phonetic Input Keys, Benchmarks Only)**: `ui-monospace, 'SFMono-Regular', Menlo, Monaco, Consolas, monospace` — **never** used as costume on UI labels, nav links, table headers, or eyebrows (Hallmark Gate 64).
- **Devanagari Vertical Clearance & Leading (Critical)**:
  - Devanagari has tall upper matras (`ि`, `ी`, `े`, `ै`, `ं`, `ँ`, reph `र्`) and deep lower matras (`ु`, `ू`, `ृ`, halanta `्`).
  - **Body prose**: `16px` (`1rem`) minimum, `line-height: 1.65`–`1.75`, measure `45–75ch` (`max-width: 65ch`).
  - **Display headings**: `line-height: 1.08–1.20` for Devanagari or bilingual headings (tight Latin `0.88–0.96` clips upper/lower matras!). Latin-only poster words may tighten to `1.00–1.05`, never under `1.0` when wrapping.
  - **Keycaps & chips**: Never pair tight `line-height` with `overflow: hidden`. Give generous vertical padding so `ी`, `ै`, `ँ`, `ू`, `ृ`, and conjuncts (`क्ष`, `त्र`, `ज्ञ`, `श्र`, `द्य`, `द्व`, eyelash `र्‍य`) never clip at `100%–200%` text scaling.
- **Size-Specific Tracking**:
  - Large Latin display headings (`≥ 2rem`): `-0.02em` to `-0.03em`.
  - **Devanagari text**: Always keep `letter-spacing: 0` (positive tracking breaks the connecting horizontal shirorekha bar!).
  - Labels, nav links, captions, table headers: sentence case (or lowercase), **never** tracked uppercase (`letter-spacing ≤ 0.03em`, Hallmark Gate 67).
- **Standalone Matras**: Always display dependent vowel signs and virama on keycaps/charts with a dotted circle `◌` (`U+25CC`): `◌ा`, `◌ि`, `◌ी`, `◌ु`, `◌ू`, `◌े`, `◌ै`, `◌ो`, `◌ौ`, `◌्`.
- **Optical Sizing & Weight Budget**:
  - Limit running font weights to **3 max** across the page (e.g., `400` regular, `500` medium, `700` bold). In dark mode, nudge body weight optically down by ~50 units if the variable font supports it (e.g. `400` → `350`).
  - Slightly scale wide Devanagari conjunct key labels (`~88–92%`) so they never crowd key edges.
  - Always set `font-display: swap`, `font-synthesis: none`, `text-wrap: balance` on headings, `text-wrap: pretty` on prose, and `lang="ne"` on Nepali-script blocks so browsers apply Nepali OpenType shaping/line-breaking.
- **IME Composition Safety (`ui-ux-pro-max-skill` #120)**:
  - For custom `Enter` shortcuts in the playground, search, or Lab forms: call `e.preventDefault()` on handled `Enter` **before** guarding `if (e.isComposing || e.keyCode === 229) return;`, preserve `Shift+Enter`/modifier newlines, ignore `e.repeat`, and keep an explicit visible submit button for virtual keyboards.

### 2.3 Tactile Hardware-Like Virtual Keyboard Design
Sources: [`docs/UI_UX_DESIGN.md`](../UI_UX_DESIGN.md), `emilkowalski-skills` (`apple-design`, `emil-design-eng`, `mobile-native`), `ui-ux-pro-max-skill` (§2).

- **Physical Anatomy**: Use the real Akshar 4-zone layout (Smartbar candidate strip / progressive-disclosure actions, optional Devanagari/Latin number row, character grid for Bakaman / Romanized / Direct / English QWERTY, bottom functional row with `?१२३`, mode/globe switch, `,`, mode-labeled spacebar, `।` Purna Biram, and Enter/Action in Crimson Rhododendron `#C8102E`).
- **Tactile Keycap Styling (Zero Cheap Skeuomorphism)**:
  - Light mode ("Akshar Parchment"): Canvas `#FAF6F0`, character keycaps `#FFFFFF` (tinted subtle edge hairline + tight bottom shadow simulating key travel, e.g., `0 1px 0` lip + subtle contact shadow), modifiers `#ECE4D8`, ink `#1B2A4A`, Enter/Action `#C8102E` with `#FFFFFF` ink (>5.8:1).
  - Dark mode ("Himalayan Night"): Canvas `#121B2E`, character keycaps `#1B2A4A` (lighter than canvas — never darker holes!), modifiers `#15223B`, ink `#F5EFE6`, Enter `#C8102E`, Shift/active `#E0A458`.
  - No neon glows, no multi-stop rainbow gradients, no CSS 3D bevel gimmicks.
- **Instant Press Feel**:
  - Respond on `pointerdown` / `:active` with crisp vertical travel / subtle scale (`transform: translateY(1px) scale(0.97)`), `transition: transform 80ms var(--ease-out), background-color 80ms ease`.
  - **No exit/open animation on typing itself**: Typed glyphs, candidate chip updates, and spacebar layout switches must render at **0ms latency**. Typing is a 100+/day action — animation kills perceived speed (`emilkowalski-skills` frequency rule).
- **Touch & Mobile-Native Keycap Rules**:
  - `touch-action: manipulation` on every keycap (kills 300ms double-tap wait).
  - `user-select: none; -webkit-user-select: none;` on keycaps and buttons (never on output text or body prose!).
  - `-webkit-tap-highlight-color: transparent;` globally on `html`.
  - Gate hover highlights inside `@media (hover: hover) and (pointer: fine)` so tapped keys never stay stuck in hover state on phones/tablets.
  - Minimum comfortable touch height and spacing (see §2.7 WCAG/touch matrix); extend hit-test area cleanly where narrow keys occur on 375px screens.
  - Keep active layout clearly printed on the spacebar (`नेपाली · बाकमान`, `नेपाली · Romanized`, `नेपाली · कखग`, `English`) so bilingual typists never guess the mode.
- **Optional Keycap Preview / Long-Press Popup**: Origin-aware (`transform-origin: bottom center`), appears instantly on press, dismissed cleanly on release/cancel without blocking the next keypress.

### 2.4 Micro-Interactions
Sources: `emilkowalski-skills` (`emil-design-eng`, `STANDARDS.md`), `hallmark` (`microinteractions.md`), `taste-skill` (`interactions.md`).

- **Button press**: `:active { transform: scale(0.97); }` (`100–160ms var(--ease-out)`). Hover is **one** clear signal (colour/tonal shift), never simultaneous lift + glow + shadow + scale.
- **Popovers, menus, dropdowns**: Origin-aware (`transform-origin` anchored to trigger, never `center` — **modals stay `center`**). Enter from `scale(0.95); opacity: 0` (never `scale(0)`). Prefer CSS transitions or `@starting-style` over `@keyframes` so rapid toggles interrupt and retarget smoothly.
- **Tooltips**: Initial hover delay `800ms` (Hallmark Gate 17 / prevents accidental flicker); focus delay `0ms` for keyboard users; **skip delay and animation** when moving between adjacent toolbar tooltips (`data-instant`). Stays open on hover onto tooltip; dismisses on `Escape` (WCAG 1.4.13).
- **Tabs & segmented controls**: Sliding indicator moves via `transform` (`translateX` / `scaleX`, never `width`) in `180–220ms var(--ease-out)`. Outgoing content fades quickly (`120ms`).
- **Copy to clipboard** (e.g., playground output, Devanagari text, CLI snippet): Swap button label to *Copied* / *कपी भयो* for `2.5s` inside the button (fixed/reserved width so adjacent layout never jumps!). No toast needed.
- **Silent success & toasts**: When the user already sees the result (text typed, theme toggled, word voted), show **no toast**. Reserve toasts for failures and invisible async outcomes; `aria-live="polite"`, errors persist until fixed/dismissed with a retry action; non-error confirmations auto-dismiss in `4–5s` and pause on hover/focus.
- **Forms & Language Lab validation**:
  - Visible label above input (no floating placeholder-labels).
  - Validate on `blur` after touch (never on first keystroke), then re-check on `input` so errors clear immediately when fixed.
  - Keep submit enabled until request is in flight (never pre-disable submit on empty form).
  - Keep entered values on error; focus an error summary (multiple errors) or the first invalid field.
  - Reserve `min-height: 1lh` for helper/error text so submit buttons never jump (CLS fix).
  - Allow paste everywhere; never print fake "Sent" / "Saved" states without a real server response (Hallmark Gate 70).
- **Interactive demo controls**: Start with a working Romanized Nepali example preloaded or one-tap try chips; keep controls right beside the output they change. No fake sliders for counts.

### 2.5 Motion Physics & Reduced-Motion Rules
Sources: `emilkowalski-skills` (`apple-design`, `STANDARDS.md`), `taste-skill` (`motion.md`), `hallmark` (`craft.md` §5, `gates.md` 10a/12/15/27/62), `ui-ux-pro-max-skill` (§7).

- **Unified Motion Tokens**:
  ```css
  :root {
    --ease-out: cubic-bezier(0.23, 1, 0.32, 1);       /* arrivals, UI state, exits */
    --ease-in-out: cubic-bezier(0.77, 0, 0.175, 1);   /* on-screen morphs & toggles */
    --ease-drawer: cubic-bezier(0.32, 0.72, 0, 1);    /* sheets & drawers */
    --dur-instant: 0ms;     /* typing, keyboard shortcuts, adjacent tooltips */
    --dur-micro: 120ms;     /* key press, active tint, colour swap */
    --dur-short: 180ms;     /* hover, tooltip, dropdown, tab indicator */
    --dur-modal: 280ms;     /* dialogs, sheets, popovers (max 420ms for full drawers) */
    --dur-reveal: 600ms;    /* optional editorial entrance (once, subtle 14px rise) */
  }
  ```
- **GPU Compositor Only**: Animate `transform` and `opacity` only (`clip-path` only for deliberate reveals). **Never** `transition: all`, **never** animate `width`, `height`, `top`, `left`, `margin`, or `padding`.
- **Duration Rules**:
  - Frequent UI transitions: **≤ 300ms** (modals/drawers exception up to `420ms`).
  - Exits faster than enters (`~65–75%` of enter duration), using strong `--ease-out` (fast initial response; see Conflict #8 below).
  - Focus rings: **0ms** (never fade in).
- **Frequency Gate** (most critical rule for a keyboard product):
  - `100+/day` (keystrokes, transliteration candidates, layout toggle, keyboard shortcuts): **0ms / no motion.**
  - `10+/day` (nav hover, tab switching, list filtering): minimal micro-feedback (`≤ 180ms`) or instant.
  - `Occasional` (sheets, dialogs, info drawers, copy feedback): crisp `180–280ms`.
  - `Rare / editorial` (landing hero settle, one showcase reveal): calm `450–650ms`, staggered `30–60ms` (capped ≤ 240–500ms total), **once**.
- **Springs**: Use critically damped springs (`damping: 1.0` / `bounce: 0`, `response: 0.3–0.4s`) for any gesture-driven drawer/sheet/carousel that can be grabbed mid-flight. Use subtle under-damped bounce (`bounce: 0.1–0.2`) **only** when released from a physical flick/throw with velocity handoff. Never bounce ordinary buttons, menus, or cards.
- **No-JS & Reduced-Motion Fallbacks (Mandatory)**:
  - **Content visible by default**: Hide reveal targets only under a JS-set class (e.g., `html.m-live`) or use `@starting-style` so SSR/no-JS renders 100% readable content (Hallmark Gate 62).
  - `@media (prefers-reduced-motion: reduce)`: Collapse spatial transforms, springs, parallax, and loops to instant state or gentle `≤ 150ms` opacity fade; keep meaningful feedback (color/state change).
  - `@media (prefers-reduced-transparency: reduce)`: Raise translucent chrome to opaque surface tokens and drop `backdrop-filter`.
  - `@media (prefers-contrast: more)`: Increase border clarity and surface separation.
- **Auto-playing media / loops**: Any demo loop longer than `5s` must pause on hover, focus, off-screen, and reduced motion, and expose a visible in-frame pause control (Hallmark Gate 18, Taste Skill `interactions.md`).

### 2.6 Restraint & Anti-AI-Slop Rules
Distilled from Hallmark's **Floor** (non-negotiable) + Taste Skill 2.6 bans + Akshar's *Zero-Noise Guarantee*:

1. **Zero invented proof**: Never invent download counts, user counts, star counts, benchmark numbers, testimonials, quotes, or logo walls. Use verified figures only (e.g., from `lexiconFacts.json`, GitHub releases, or published benchmark data) with clear provenance/date.
2. **Zero template punctuation & decoration**:
   - No eyebrows above headings (short inert category labels/pills like `FEATURES`, `OPEN SOURCE`, `01 / OVERVIEW`). Open with air, a clear heading, a hairline, or a surface shift instead.
   - No tracked-caps labels (`uppercase` + `letter-spacing > 0.03em` at `≤ 15px`).
   - No middle-dot meta strings (`Fast · Private · Free`), no arrows glued to link text (`Learn more →`), no decorative status dots.
   - No em/en dashes (`—`, `–`) in UI copy — use commas, colons, parentheses, or full stops.
   - No buzzwords (`seamless`, `robust`, `empower`, `supercharge`, `elevate`, `effortless`, `unlock`, `unleash`, `next-generation`, `world-class`, `game-changer`, `quietly trusted by`), no stock CTAs (*Learn more*, *Get started*). Use concrete verbs: *Try keyboard*, *Download APK*, *Verify words*, *Compare layouts*.
3. **Zero AI visual clichés**:
   - No purple-to-blue, purple-to-pink, or cyan-on-dark gradients; no aurora blobs, floating blurred orbs, or glowing dark cards.
   - No emoji as UI icons — use **one** consistent SVG icon library (e.g., Lucide, `1.5–2px` stroke, `round` caps/joins, `aria-hidden="true"` when beside text).
   - No card inside a card (max 1 containment layer; use whitespace, hairlines, and tinted wells before cards).
   - No 3-equal-column icon-above-heading feature tile grids by reflex. Vary composition, scale, and surface ladder rungs across sections.
   - No hand-drawn fake browser bars (traffic lights / URL pills) or fake OS window chrome. Frame real Akshar screenshots or the live interactive keyboard cleanly in Akshar's own surface tokens.
   - No stock sites (Unsplash/Pexels/Pixabay) or generic hand-drawn SVG illustrations of mountains/people. Show the **real interactive keyboard, real app screenshots, real Devanagari typography, and real layout/benchmark data**.
   - No "paywall / Pro / VIP" UI, cookie/ad clutter, or fake newsletter sign-up closes — end pages on Akshar's actual jobs (download, try playground, contribute in Language Lab).
4. **Token discipline & accent restraint**:
   - All colors and font stacks defined as `:root` custom properties (OKLCH preferred with hex fallback); **zero** raw hex literals or ad-hoc `font-family` declarations in components.
   - Default **Restrained posture**: Crimson Rhododendron (`#C8102E`) occupies **≤ 5% of any viewport** (Enter key, primary CTA, active indicator, focus ring, link hover). Himalayan Deep Indigo (`#1B2A4A`) and Warm Parchment (`#FAF6F0`) carry the calm editorial tone; Gold (`#E0A458`) is reserved for dark-mode active accents / Shift / pinned indicators (never raw Gold as small text on light Parchment).
5. **One primary button style**: One filled-primary button recipe per page; secondary actions are outlined or typographic. Never two filled primary buttons side by side.
6. **Copy density budget**:
   - Hero: concise headline (≤ 7 words / ~50 chars, readable in 3 seconds), 1 crisp sentence (≤ 12–16 words), and 1 primary + 1 quiet secondary action — all visible at `1280×800` without scrolling.
   - Landing sections: concise, scannable blocks (`~80 words` per 900px screen target for marketing pages; working tools like `/playground` and `/lab/*` prioritize clear functional controls and evidence over word-count caps).

### 2.7 Accessibility — WCAG 2.2 AA
Sources: `ui-ux-pro-max-skill` (`quick-reference.md` §1–2, §8), `hallmark` (`gates.md` 15/17/18/26/33/40/41/49/73), `emilkowalski-skills` (`mobile-native`, `apple-design`).

| Criterion | Akshar Standard |
| --- | --- |
| **Contrast (1.4.3 / 1.4.11)** | Normal text `≥ 4.5:1` (target `≥ 7:1` for Himalayan Deep Indigo `#1B2A4A` on Parchment `#FAF6F0`, which is > 12:1). Large text (`≥ 24px` or `≥ 18.66px` bold), icons, focus rings, and form field edges `≥ 3:1`. Check **both** light and dark themes numerically. |
| **Color independence (1.4.1)** | Never convey status, diff, validation, or chart series by color alone (pair with icon/text/pattern). |
| **Focus visible & not obscured (2.4.7 / 2.4.11)** | Instant (`0ms`) `:focus-visible` outline at `≥ 3:1` contrast (2–3px offset); never `outline: none` without replacement. Sticky header uses `scroll-padding-top` and sits above content z-index so focused targets are never obscured. |
| **Keyboard navigation (2.1.1 / 2.1.2)** | Logical Tab order matching visual order; skip-to-main-content link; Escape closes dialogs/popovers/menus and returns focus to opener; trap focus inside `<dialog>` modals (`inert` background); move focus to main content on route navigation. |
| **Target size (2.5.8 / mobile HIG)** | **Web desktop/mouse floor**: `≥ 24×24 CSS px` (WCAG 2.2 AA) — actual Akshar buttons/inputs `44–48px` on marketing pages, `36–40px` min in dense Lab/admin tables with expanded hit areas. **Mobile touch**: `≥ 44×44px` (`48px` preferred under `(pointer: coarse)`) with `≥ 8px` gap on primary controls. (For the 10-column virtual keyboard row at `375px`, keys fill edge-to-edge proportionally with generous vertical height `≥ 42–46px` and `4–6px` visual gap; document the physical keyboard layout geometry exception per WCAG 2.5.8 spacing/equivalent physical-typing rule.) |
| **Dragging alternatives (2.5.7)** | Any reorder/swipe/slider interaction must expose single-pointer click and keyboard alternatives (e.g., Up/Down buttons, arrow keys). |
| **Accessible auth & paste (3.3.8)** | Never block paste anywhere (including `/admin` token login); support password managers and `autocomplete`. |
| **Text zoom & reflow (1.4.4 / 1.4.10)** | Never use `user-scalable=no` or `maximum-scale=1`. Support 200% zoom and 320px width with zero horizontal scrolling and zero clipped Devanagari matras. |
| **Forms & live regions (3.3.1–3.3.4 / 4.1.3)** | Explicit `<label for>`, `aria-describedby` linking errors, `aria-invalid` cleared on fix, persistent errors, `aria-live="polite"` for candidate updates (debounced/settled, never spamming every keystroke), copy confirmations, and Lab counts. |
| **Bilingual semantics (3.1.1 / 3.1.2)** | Keep `<html lang="en">` or `"ne"` synced with active UI language; wrap inline opposite-script runs (`नेपाली` inside English prose or Latin inside Nepali prose) with `lang="ne"` / `lang="en"`. |
| **Non-text content (1.1.1)** | Descriptive `alt` on screenshots/meaningful images; `alt=""` if redundant with adjacent text; `aria-hidden="true"` on decorative SVGs; `aria-label` on icon-only buttons; chart summaries + accessible data tables. |

### 2.8 Responsive Composition (`375 / 768 / 1024 / 1440 / 1920px`)
Sources: `hallmark` (`responsive.md`, Gates 6a/34/44/49/50), `ui-ux-pro-max-skill` (`quick-reference.md` §5, `design-audit.mjs`), `emilkowalski-skills` (`mobile-native`).

- **Core Breakpoints**: Use consistent `rem`-based media queries (`40rem` ≈ `640px`, `48rem` ≈ `768px`, `64rem` ≈ `1024px`) so layouts adapt with user font-size preferences. Audit explicitly at **320px** (floor stress test), **375px**, **768px**, **1024px**, **1440px**, and **1920px** (plus `1280×800` hero fold check).

| Width | Layout & Gutter Rules | Hero & Interactive Keyboard | Navigation & Data Tables |
| --- | --- | --- | --- |
| **375px** *(+ 320px floor)* | Single column; `16px` horizontal gutter (`max(16px, env(safe-area-inset-left/right))`); `clamp()` display steps down; `16px` min inputs (prevents iOS zoom). | Stacked content height (`min-h: auto` or `svh`); full-width keyboard playground tray; compact key gaps (`3–5px`), `42–46px` key height; no horizontal scroll. | Collapsed mobile menu sheet (focus-trapped, Escape closes); tables restack into labelled rows or pin primary + action column. |
| **768px** | `24px` gutter; balanced 2-column splits where content fits without cramping; no lone orphan items on final grid row (F20). | Hero stays clean and unclipped; keyboard playground comfortable width with full Devanagari hints visible. | Clean top bar or compact menu if links would wrap; 2-column feature/comparison grids. |
| **1024px** | `32px` gutter; multi-column layouts unlock; sticky side rails (e.g., `/docs`, `/lab`) clear sticky header height (`top: calc(var(--nav-h) + 1rem)`). | Split hero (`minmax(0, 1fr)` tracks); interactive playground beside clear copy. | Full single-line nav (`white-space: nowrap`, zero wrapping!). |
| **1440px** | Primary design reference. Capped container `max-width: 1200–1360px` (consistent site-wide; `65ch` max on prose). Generous section spacing (`96–144px`, varied rhythm). | Hero headline + sentence + primary CTA + live visual focal point all visible within `1440×900` (and `1280×800`!). | Single-line top bar (`56–72px`), crisp active state, language EN/नेपाली toggle + theme toggle. |
| **1920px** | **Same capped container (`1360–1440px` max) centered** — gutters grow, measure and column counts do **not** stretch endlessly (Hallmark Gate 44d). `vw`-sized graphics carry `max-width`. | Same hero composition as 1440px, calmly framed with breathing room. | Nav items aligned to container or clean edge-aligned chrome; no tiny stranded corners. |

- **Hard CSS Guardrails**:
  - `overflow-x: clip` on `html` and `body` (never `overflow-x: hidden`, which breaks `position: sticky`; never `width: 100vw`).
  - `100svh` for hero/first-screen minimums; `100dvh` for full-height app drawers/sheets (never bare `100vh`).
  - Image/media-bearing grid tracks **always** use `minmax(0, 1fr)`; display headings carry `overflow-wrap: break-word; min-width: 0`.
  - Every `<button>`, nav link, CTA, and tab uses `white-space: nowrap` and short labels (2–4 words) so nothing wraps awkwardly from `320px` to `1920px`.
  - Every `<img>` declares `width` and `height` (or `aspect-ratio`); LCP image uses `fetchpriority="high"` (never `loading="lazy"`).

---

## 3. Unified Browser Visual Audit Checklist

Run this audit using Akshar's own dev server (`cd website && npm run dev`) + Playwright/Chromium verification + `npm run check && npm test && npm run build`. **Do not execute untrusted upstream scripts.**

### A. Static & Code Gate Pass
- [ ] `npm run check` (`svelte-check`) passes with 0 errors; Svelte 5 runes used cleanly (`$state`, `$derived`, `$props`, `$effect`).
- [ ] `npm test` (`vitest run`) passes (engine parity, PII checks, validation, rate limiting, routes).
- [ ] `npm run build` succeeds cleanly.
- [ ] No raw hex colors or `font-family` declarations outside `:root` / `[data-theme]` token block.
- [ ] Zero `transition: all`; zero animations on `width`, `height`, `top`, `left`, `margin`, `padding`.
- [ ] Zero `100vw`, zero bare `100vh` on heroes/drawers, zero `overflow-x: hidden` on `html`/`body` (use `overflow-x: clip`).
- [ ] Zero eyebrows, zero tracked-caps labels (`uppercase` + tracking > `0.03em` at `≤ 15px`), zero middle-dot meta chains, zero arrows glued to link text, zero em/en dashes in UI copy, zero emoji-as-icons, zero card-in-card nesting.
- [ ] Every `<svg>` decorative icon has `aria-hidden="true"`; every icon-only button has `aria-label`; every `<button>` has explicit `type`.
- [ ] Every `<img>` has `width`, `height`, and accurate `alt`; LCP asset has no `loading="lazy"`.
- [ ] No invented metrics, testimonials, fake sends, or placeholder names.

### B. Multi-Viewport Visual & DOM Pass (`320`, `375`, `768`, `1024`, `1280×800`, `1440×900`, `1920×1080`)
- [ ] **Zero horizontal overflow** (`document.documentElement.scrollWidth <= window.innerWidth`) at every tested width.
- [ ] **Hero fold**: Headline, 1-sentence lede, primary CTA, and interactive focal point all visible above the fold at `1280×800` and `1440×900`.
- [ ] **1920px framing**: Container stays capped and centered; gutters grow; grids do not gain extra columns or stretch prose past `65ch`.
- [ ] **Single-line chrome**: Zero wrapped nav links, CTAs, or buttons across `320–1920px`.
- [ ] **Devanagari legibility**: Inspect `नेपाली`, `अक्षर`, `क्ष`, `त्र`, `ज्ञ`, `श्र`, `र्‍य`, `◌ी`, `◌ै`, `◌ँ`, `◌ू`, `◌ृ` at both `100%` and `200%` zoom — zero matra clipping, zero shirorekha breakage (`letter-spacing: 0`), dotted circle `◌` rendered for standalone matras.
- [ ] **Light & dark mode parity**: Inspect **both** `Akshar Parchment` (light) and `Himalayan Night` (dark) — verify ≥ 4.5:1 text / ≥ 3:1 large+icon+focus+border contrast, dark cards lighter than canvas, no theme flash before first paint, `color-scheme` and `theme-color` updated.
- [ ] **Zero console errors / failed network requests / 404 assets**.

### C. Worst-Case Content, Stress & CLS Pass (from `break-ui` + `fix-layout-shift`)
- [ ] Test cold load with cache disabled + Slow 4G throttling at `390px` and `1440px` — confirm **CLS < 0.1** (target `0.00`–`0.02`), fonts swap smoothly, reserved helper/error slots and button widths prevent post-interaction jumps.
- [ ] Test worst-case real data: long Nepali compound words, long English contributors/URLs, count of `0` (empty state), `1` (singular pluralization), and `1,000+` items, missing optional fields, and `200%` browser zoom.
- [ ] Verify IME composition: typing with Nepali/CJK IME and pressing `Enter` commits composition without prematurely submitting forms.
- [ ] Verify keyboard-only flow: Skip link, Tab order, instant visible focus ring (never obscured by sticky header), `Escape` closes drawers/dialogs and returns focus, arrow keys operate tabs/pickers.
- [ ] Verify `prefers-reduced-motion: reduce`, `prefers-reduced-transparency: reduce`, and **JavaScript disabled** (core copy/links/structure visible, no blank opacity-0 sections).
- [ ] Verify virtual keyboard feel on real phone hardware (if available) or touch emulation: no sticky hover after tap, no gray tap flash, no iOS input auto-zoom (`font-size >= 16px`), instant `:active` press response, crisp 0ms character commit.

### D. Fresh-Context Visual Review Loop (from `hallmark` §6 + `taste-skill` `look.mjs`)
- [ ] Capture hero alone first (`1440×900`, `1280×800`, `375×812`) and critique cold before polishing secondary sections.
- [ ] Inspect quarter-size overview for hierarchy/squint test and full-size crops for Devanagari rendering, spacing, and alignment.
- [ ] Record exact findings and fixes; re-capture once after fixes. Never mark a visual check passed without inspecting the rendered screenshot.

---

## 4. Explicit Conflict Resolution Matrix

Where the four pinned skills give competing rules, downstream engineering agents **MUST** follow the **Akshar Unified Decision** column below.

| # | Conflict Area | Competing Upstream Rules | **Akshar Unified Decision** | Rationale |
| --- | --- | --- | --- | --- |
| **1** | **Bounce / Spring Easing** | *taste-skill*: "Never a bounce or an overshoot." *hallmark* (Gate 12): No bounce/overshoot except declared playful spring. *emilkowalski* & *ui-ux-pro-max*: Springs recommended; `bounce: 0.1–0.3` for momentum/flick. | **Default critically damped (`bounce: 0` / `damping: 1.0`) or `--ease-out`.** Allow subtle bounce (`0.1–0.2`) **only** on momentum-released gestures (flicked mobile drawer/carousel). Zero bounce on buttons, keys, menus, or reveals. | Matches Apple's actual WWDC guidance while respecting calm editorial restraint. |
| **2** | **Exit Easing Curve** | *hallmark* (`craft.md` §5) & *ui-ux-pro-max* (§7): Use `--ease-in` / acceleration on exit. *emilkowalski* (`STANDARDS.md`): **Never `ease-in` on UI**; use `--ease-out` always. | **Use strong `--ease-out` for BOTH enters and exits; make exits 65–75% shorter than enters.** | Faster exit duration delivers snap while avoiding the sluggish initial lag of `ease-in`. |
| **3** | **Motion Volume & Scroll Choreography** | *taste-skill*: Mandates 1 big pinned/scrubbed stage (1–3 screens) and reveals on 1/3–1/2 of sections (FAILs `< 2` moving sections). *hallmark*: 1 reveal per page max; `still` allowed. *emilkowalski*: 0ms for 100+/day actions, UI < 300ms. | **Zero animation on keyboard/typing/frequent actions. Quiet, optional 1-time reveals on ≤ 3 landing beats (`450–650ms`, subtle `14px` rise, visible without JS). No mandatory scroll-jacked multi-screen pin** — use an interactive live playground as the landing page's memorable "big moment" instead! | Akshar is a *typing utility*, not a movie promo. An instant live keyboard beats a 3-screen scroll stunt. |
| **4** | **Hover Lift & Shadows** | *taste-skill*: "Nothing lifts and nothing casts a shadow; colour/fill only." *hallmark* (Gate 11/F24): Colour step or 1px lift; border OR shadow, never both; shadows off in dark mode. *emilkowalski*: Semi-transparent soft shadows; `scale(0.97)` press. | **Buttons/links**: hover = single colour/tonal shift (no lift); `:active` = `scale(0.97)` (`translateY(1px)` on hardware keycaps). **Cards/panels**: light mode uses **either** hairline border **or** one ultra-soft tinted shadow (never both); **dark mode** drops cast shadows and uses +3% lightness steps + hairline ring. | Clean flat-plus-tactile discipline; zero heavy shadows or muddy dark glows. |
| **5** | **Button Press Feedback** | *hallmark* (`microinteractions.md`): `translateY(1px)` press drop. *emilkowalski* & *taste-skill*: `transform: scale(0.97)` on `:active`. | **Standard UI buttons**: `scale(0.97)` on `:active`. **Hardware virtual keycaps**: `translateY(1px) scale(0.98)` (simulates real key travel while keeping neighboring keys crisp). | Tactile distinction between page controls and physical-feeling keys. |
| **6** | **Section Count & Word Budget** | *taste-skill*: ≥ 8 distinct sections on full sites (excl. nav/footer). *hallmark* (Floor 13 / Gate 58): 6–9 sections *incl.* hero & footer, ≤ 450 visible words, ~80 words/screen. | **Home page**: 6–8 focused sections (incl. hero & footer), ~80 words per screen target (calm, punchy, scannable). **Tool/docs/Lab pages** (`/playground`, `/lab/*`, `/docs`, `/benchmark`): **exempt** from word/section quotas — optimize for task clarity and real evidence. | Prevents bloated marketing fluff without handicapping functional tools or documentation. |
| **7** | **Pure `#000000` / `#FFFFFF` & Cream Palette** | *hallmark* (Gate 7a/7b): Bans pure `#000`/`#fff`; Gate 65 flags cream + serif + terracotta. *Akshar `UI_UX_DESIGN.md`*: Parchment `#FAF6F0`, white `#FFFFFF` keycaps, AMOLED `#000000`, Indigo `#1B2A4A`, Crimson `#C8102E`. | **Akshar's documented brand palette wins.** Use `#FAF6F0`, `#1B2A4A`, `#C8102E`, `#E0A458`, and `#121B2E` (Himalayan Night) in semantic tokens. Use warm-tinted `#FFFDF9` / `#FFFFFF` keycaps only on the parchment keyboard surface (declared token exception) and reserve pure `#000000` strictly if an optional AMOLED Night theme is offered. Pair with **sans-serif** `Noto Sans Devanagari` + `Mukta` (avoiding the Gate 65 cream+serif+terracotta cliché!). | Preserves authentic Nepali lokta-paper + rhododendron brand identity and passes Gate 65 cleanly. |
| **8** | **Typography: Display & System Font** | *hallmark* (Gate 1): No Inter/Roboto/system-ui as display. *taste-skill*: Serif only when supplied/requested. *emilkowalski*: Default to system font. *Akshar*: `Noto Sans Devanagari` + `Mukta` (SIL OFL-1.1). | **`Noto Sans Devanagari` (UI/body/keycaps) + `Mukta` (editorial/display headings)** — **not** raw system font, **not** Inter as display, and **no serif** (unless an optional future literary view requests `Noto Serif Devanagari`). Keep `letter-spacing: 0` on all Devanagari text. | Native Devanagari shaping and shirorekha craft outweigh generic Latin font rules. |
| **9** | **Dark Mode Dual-Theme & Shadows** | *hallmark* (`dark-mode.md`): "Never emit dual-mode unprompted; shadows off in dark." *ui-ux-pro-max*: Pair light/dark together. *Akshar*: Website already ships `light dark` + `[data-theme='dark']` toggle. | **Full dual-mode parity required** (`Akshar Parchment` light + `Himalayan Night` dark, honoring OS preference + persisted toggle read pre-paint to prevent flash). Zero drop shadows in dark mode; use lightness elevation + hairline borders. | Respects existing site capability and [`docs/UI_UX_DESIGN.md`](../UI_UX_DESIGN.md). |
| **10** | **Product / Device Mockup Frames** | *hallmark* (Gate 47a/47b): No hand-drawn browser/OS bars; at most 1 device frame with real content. *taste-skill*: Real product views & devices allowed when full fidelity. | **Prefer live interactive Akshar components (real playground/keyboard) and real Android/iOS screenshots** captured cleanly in Akshar surface tokens. At most **1 subtle minimal phone bezel** where mobile context genuinely clarifies the IME; **never** hand-draw macOS traffic lights or fake URL bars. | Authentic product proof without decorative imitation chrome. |
| **11** | **Touch Targets vs Keyboard Density** | *ui-ux-pro-max* / Apple HIG: `44×44pt` (`48dp` Android) + `8px` gap. WCAG 2.2 AA web (`2.5.8`): `24×24 CSS px` min. *hallmark* (39b): `44–52px` marketing, `32–40px` app UI. | **Marketing buttons/CTAs**: `44–52px` height. **App/Lab controls**: `36–40px` visual with `44px` hit target (`48px` on `pointer: coarse`). **Virtual keyboard keys on 375px phone**: `42–46px` tall, proportional row width, minimal `3–5px` gap (matches real mobile OS keyboards; documented WCAG spacing/equivalent typing exception). | Balances strict accessibility with authentic mobile keyboard usability. |
| **12** | **`overscroll-behavior: none` vs Native Scroll** | *emilkowalski* (`mobile-native`): `overscroll-behavior: none` on `html, body`. *taste-skill*: "Keep native scroll, keys and touch." | **Keep native document scroll / pull-to-refresh on editorial & content pages.** Apply `overscroll-behavior: contain` only inside inner scrollable drawers, modal sheets, autocomplete lists, and the virtual keyboard tray. | Preserves expected mobile browser behavior while preventing scroll chaining in app widgets. |
| **13** | **`backdrop-filter` Blur & Translucency** | *emilkowalski* (`apple-design`): Translucent chrome (`blur(20px) saturate(180%)`). *ui-ux-pro-max*: Exclude blur-heavy styles on dense dashboards; blur for dismissal/overlap only. *hallmark*: No decorative glow/blur. | **Use `backdrop-filter: blur(16–20px) saturate(160%)` sparingly on sticky top nav and overlapping sheets only**, never stacked two-deep, never on dense Lab tables, with solid fallback under `prefers-reduced-transparency: reduce`. | Crisp Apple-like depth where chrome actually overlaps scrolling content, zero performance/contrast drag. |
| **14** | **Crossfade `blur(2px)` Masking** | *emilkowalski*: `filter: blur(2px)` masks awkward crossfades. *taste-skill*: Restrict to `transform`/`clip`/`opacity`. *hallmark*: Blur permitted only when smooth on element alone. | **Prefer crisp `opacity` + `transform` transitions.** Optional `filter: blur(2px)` allowed only on isolated, occasional state-morph icons/labels (never on keycaps, large surfaces, lists, or reduced motion). | Pragmatic polish without risking Safari repaint stalls. |
| **15** | **Tooltips Delay Behavior** | *hallmark* (Gate 17): Hover delay `800–1000ms`, focus `0ms`. *emilkowalski*: Skip delay on *subsequent* adjacent tooltips. | **Combine both**: First tooltip waits `800ms` on hover (`0ms` on focus); moving to an adjacent tooltip in the same toolbar shows it **immediately (`0ms`, no animation)**. | Prevents accidental noise while making power-user toolbars feel instant. |
| **16** | **Upstream Hooks & Automated Scripts** | *taste-skill* (`gate.mjs` Stop hook), *hallmark* (`sloplint.mjs` / `install-hook.mjs`), *ui-ux-pro-max* (`setup.sh`). | **Do NOT install global agent hooks or execute untrusted upstream scripts.** Implement Akshar's own checklist (§3) using repo-native `npm run check`, `npm test`, `npm run build`, and controlled local Playwright/browser review. | Protects supply-chain hygiene and keeps CI deterministic. |

---

## 5. Quick Reference Card for Downstream Agents

```text
Brand Palette : Indigo #1B2A4A · Crimson #C8102E (≤5%) · Parchment #FAF6F0 · Gold #E0A458 (dark/active) · Night #121B2E
Typography    : Noto Sans Devanagari (UI/body/keycaps) + Mukta (display) + monospace (code/figures only)
Devanagari    : letter-spacing: 0 · line-height ≥ 1.65 body / ≥ 1.10 display · ◌ (U+25CC) on standalone matras · lang="ne"
Motion        : 0ms typing/keys · 100–180ms UI · ≤280ms dialogs (420ms drawer) · --ease-out cubic-bezier(0.23,1,0.32,1)
Compositor    : transform & opacity only · NO transition: all · NO width/height/top/left animations · NO bounce on UI
Keyboard UX   : pointerdown/:active instant · scale(0.98) translateY(1px) · touch-action: manipulation · user-select: none
Anti-Slop     : NO eyebrows · NO tracked caps · NO middle-dot meta · NO arrow suffix · NO em-dash · NO emoji icons · NO fake stats
Accessibility : WCAG 2.2 AA · ≥4.5:1 text / ≥3:1 UI & focus · instant focus ring · IME isComposing/229 safe · 200% zoom safe
Responsive    : 320 floor · 375 / 768 / 1024 / 1440 / 1920px · overflow-x: clip · svh hero / dvh drawer · capped container
Dark Mode     : Full Parchment + Himalayan Night parity · no dark drop shadows · lightness elevation · pre-paint theme script
```
