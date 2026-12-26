# 05 · Akshar Design System, Visual Tokens & Information Architecture

- **Target Project**: Project Akshar (`https://projectakshar.org`) in `website/` (SvelteKit 2 + Svelte 5 runes + strict TypeScript + `@sveltejs/adapter-node`, branch `feat/website-interactive-revamp`)
- **Upstream Inputs**:
  - [`01-design-skills-brief.md`](./01-design-skills-brief.md) (Unified Rulebook & Conflict Resolution Matrix)
  - [`02-audit-inventory.md`](./02-audit-inventory.md) (Codebase, PostgreSQL, CI Couplings & URL Preservation Audit)
  - [`03-keyboard-fidelity-and-engine.md`](./03-keyboard-fidelity-and-engine.md) (Shipped Android Layouts, Snygg v2 Themes & Kotlin/JS Engine)
  - [`04-backend-and-privacy-architecture.md`](./04-backend-and-privacy-architecture.md) (Go `/api/v1` Accounts, 8-Mode Language Lab, Voice Lab & Privacy Boundary)
  - [`docs/UI_UX_DESIGN.md`](../UI_UX_DESIGN.md) (Official Akshar Brand Identity)
- **Status**: Authoritative Phase 2 Design & Information Architecture contract for downstream frontend, engine, and QA engineering.

---

## 1. Visual Design Philosophy & Non-Negotiable Guardrails

Akshar (**अक्षर**) is a daily bilingual writing instrument inspired by traditional Nepali lokta parchment (`#FAF6F0`), Himalayan midnight indigo (`#1B2A4A`), and Lali Gurans crimson rhododendron (`#C8102E`). Every screen on `projectakshar.org` must feel calm, tactile, direct, and unmistakably Nepali without template noise.

### 1.1 Ten Architectural Guardrails
1. **Product before pitch**: The first screen puts a real, zero-latency, five-layout Akshar keyboard under the visitor's fingers. Never put a static marketing collage where the live instrument belongs.
2. **Strict accent budget**: Crimson Rhododendron (`#C8102E`) occupies **at most 5% of any viewport** (single primary page CTA, virtual keyboard `Enter` key, active input caret/underline, and light-mode `:focus-visible` ring). Warm Parchment and Himalayan Deep Indigo carry 95%+ of visual surface area.
3. **One filled primary CTA recipe**: Never place two filled primary buttons side by side. Secondary actions use crisp `1px` `--border-control` outlines or quiet underlined text links.
4. **Zero AI-slop & template punctuation**:
   - Zero eyebrows or category pills above headings.
   - Zero tracked uppercase labels (`text-transform: uppercase` with `letter-spacing > 0.03em` is banned; keep everything in natural sentence case except real acronyms like `NFC`, `APK`, `BS`, `CC0`, `ZWJ` at `letter-spacing: 0`).
   - Zero em dashes or en dashes in UI copy (use commas, colons, parentheses, or full stops).
   - Zero middle-dot marketing chains (`Fast · Private · Free` banned) and zero arrows glued to link text (`Explore →` banned).
   - Zero emoji used as UI chrome icons (use one consistent `1.75px` round-cap/join inline SVG set with `aria-hidden="true"`, reserving emoji and stickers strictly for the actual Emoji & Sticker showcase/drawer).
   - Zero card-in-card nesting (maximum one bordered containment layer; separate inner groups with whitespace, `1px` hairlines, or flat surface-rungs).
   - Zero fake browser chrome, macOS traffic-light dots, aurora gradients, stock photography, or invented metrics.
5. **Zero-latency typing frequency gate**: Keystrokes, Smartbar candidate updates, Shift toggles, and layout switches execute in **`0ms`** (no exit/entry fade on typed glyphs). Tactile keycap press travel runs on `pointerdown` / `:active` in `80ms var(--ease-out)` with zero bounce.
6. **Zero-CLS layout switching**: Switching between 3-character-row layouts (`Romanized`, `Unicode Phonetic`, `English US`) and 4-character-row layouts (`बकमान`, `वर्णमाला`, `प्रीति/बकमान`) **must not change total keyboard height by even 1px**.
7. **Self-hosted typography & strict CSP**: Production runs read-only (`read_only: true`) under `font-src 'self' data:` and Linux visitors often have **zero** system Devanagari fonts installed. Bundle subsetted WOFF2 files for `Noto Sans Devanagari` and `Mukta` directly under `website/static/fonts/`.
8. **Pre-paint SSR theme & locale**: Inject `data-theme="light|dark"` and `lang="en|ne"` directly onto `<html>` in `hooks.server.ts` (`transformPageChunk`) from first-party cookies (`akshar_theme`, `akshar_lang`) so dark-mode visitors never experience a light background flash before hydration.
9. **Enforced local-only typing boundary**: Typing on `/`, `/keyboard`, `/transliteration`, and `/playground` triggers **zero network requests** and never places typed text into URL query strings (resolving Doc 04 F7 via an in-memory modal when reporting a correction).
10. **100% bilingual parity**: Every route, navigation item, footer link, `<title>`, Open Graph description, and error state ships complete `en` and `ne` copy.

---

## 2. Color System, CSS Custom Properties & Verified WCAG 2.2 AA Matrix

### 2.1 Production `:root` and `[data-theme="dark"]` Token Contract (`website/src/app.css`)

All component stylesheets must consume semantic custom properties below. Raw hex literals and ad-hoc `font-family` declarations outside `app.css` (and generated Snygg theme stylesheets) are prohibited.

```css
/* ==========================================================================
   AKSHAR DESIGN SYSTEM TOKENS — OKLCH WITH SRGB HEX FALLBACKS
   ========================================================================== */

:root {
  color-scheme: light;

  /* 1. Surface Ladder — Akshar Parchment (Day) */
  --surface-canvas: #FAF6F0;         /* Lokta paper page background */
  --surface-subtle: #F2ECE2;         /* Tinted section band / hover fill */
  --surface-well: #EAE2D6;           /* Recessed segmented-control track */
  --surface-elevated: #FFFDF9;       /* Elevated card / Lokta sheet / workbench */
  --surface-chrome: rgba(250, 246, 240, 0.88); /* Sticky translucent header */
  --surface-scrim: rgba(18, 27, 46, 0.44);     /* Modal dialog backdrop */

  /* 2. Ink Hierarchy — Himalayan Deep Indigo */
  --ink-primary: #1B2A4A;            /* Primary prose, headings, keycap glyphs */
  --ink-secondary: #3E4E6E;          /* Supporting copy, inactive nav links */
  --ink-muted: #4C5B78;              /* Metadata, hints, captions (safe on all wells) */
  --ink-on-accent: #FFFFFF;          /* Label ink on Crimson fills */
  --ink-on-gold: #121B2E;            /* Label ink on Gold Shift-active fills */

  /* 3. Brand & Semantic Accents (Crimson <= 5% viewport area) */
  --accent-primary: #C8102E;         /* Crimson Rhododendron: primary CTA & Enter */
  --accent-primary-hover: #A20D25;   /* Pressed / hover Crimson */
  --accent-primary-soft: #F8ECEE;    /* Soft Crimson wash (auto-commit chip fill) */
  --accent-primary-text: #A20D25;    /* High-contrast Crimson inline text/underline */
  --accent-gold: #E0A458;            /* Marigold / Brass: Shift Lock & active badge fill */
  --accent-gold-text: #7A4B0C;       /* Accessible warm amber text on light surfaces */

  --status-success: #166534;
  --status-success-bg: #EAF5EE;
  --status-warning: #92400E;
  --status-warning-bg: #FEF3C7;
  --status-danger: #A20D25;
  --status-danger-bg: #FDECEE;

  /* 4. Hairlines, Interactive Borders & Focus */
  --border-subtle: #DDD4C7;          /* Structural dividers & passive containers */
  --border-control: #827769;         /* Inputs, secondary buttons (>= 3.48:1 UI contrast) */
  --focus-ring: #C8102E;             /* Instant 0ms 2px focus outline (5.46:1 on canvas) */

  /* 5. Tactile Hardware Keyboard Tokens (Doc 03: akshar_parchment_day) */
  --kb-chassis: #EFEAE2;
  --kb-smartbar: #EAE3D8;
  --kb-key: #FFFFFF;
  --kb-key-hover: #FCF9F4;
  --kb-key-active: #EAE2D6;
  --kb-key-mod: #ECE4D8;
  --kb-key-mod-active: #DDD3C5;
  --kb-key-border: rgba(27, 42, 74, 0.11);
  --kb-key-lip: rgba(27, 42, 74, 0.20);
  --kb-enter: #C8102E;
  --kb-enter-hover: #A20D25;
  --kb-enter-lip: #7A091B;
  --kb-autocommit-bg: #F8ECEE;
  --kb-autocommit-border: #C8102E;
  --kb-autocommit-ink: #A20D25;
  --kb-popup-bg: #F5EFE6;
  --kb-popup-focus: #DDD3C5;
  --kb-divider: rgba(27, 42, 74, 0.22);
  --kb-space-label: #4C5B78;

  /* 6. Elevation (Light mode: border OR single soft tinted shadow, never both) */
  --shadow-popover: 0 10px 28px -6px rgba(27, 42, 74, 0.14);

  /* 7. Typography, Spatial Grid & Motion */
  --font-ui: 'Noto Sans Devanagari', system-ui, -apple-system, BlinkMacSystemFont, 'Segoe UI', sans-serif;
  --font-display: 'Mukta', 'Noto Sans Devanagari', system-ui, sans-serif;
  --font-mono: ui-monospace, 'SFMono-Regular', 'DejaVu Sans Mono', Menlo, Monaco, Consolas, monospace;

  --body-weight: 400;
  --nav-h: 3.75rem;                  /* 60px */
  --container-max: 82.5rem;          /* 1320px */
  --prose-max: 65ch;
  --gutter: clamp(1rem, 3vw, 2.25rem);

  --radius-xs: 6px;
  --radius-sm: 8px;                  /* Keycaps & chips */
  --radius-md: 11px;                 /* Primary buttons & inputs */
  --radius-lg: 16px;                 /* Keyboard deck & cards */
  --radius-xl: 20px;                 /* Outer workbench chassis (inner = outer - padding) */

  --ease-out: cubic-bezier(0.23, 1, 0.32, 1);
  --ease-in-out: cubic-bezier(0.77, 0, 0.175, 1);
  --ease-drawer: cubic-bezier(0.32, 0.72, 0, 1);
  --dur-instant: 0ms;
  --dur-key: 80ms;
  --dur-micro: 120ms;
  --dur-short: 180ms;
  --dur-modal: 260ms;
  --dur-drawer: 360ms;
}

@supports (color: oklch(0% 0 0)) {
  :root {
    --surface-canvas: oklch(97.46% 0.0090 78.3);
    --surface-subtle: oklch(94.50% 0.0148 80.7);
    --surface-well: oklch(91.58% 0.0183 78.2);
    --surface-elevated: oklch(99.35% 0.0042 78.3);
    --ink-primary: oklch(28.95% 0.0622 263.9);
    --ink-secondary: oklch(42.44% 0.0573 263.7);
    --ink-muted: oklch(47.04% 0.0509 263.3);
    --accent-primary: oklch(53.04% 0.2074 22.3);
    --accent-primary-hover: oklch(45.47% 0.1764 21.9);
    --accent-primary-soft: oklch(95.31% 0.0132 5.8);
    --accent-primary-text: oklch(45.47% 0.1764 21.9);
    --accent-gold: oklch(76.07% 0.1171 70.9);
    --border-subtle: oklch(87.30% 0.0180 77.2);
    --border-control: oklch(57.52% 0.0249 73.9);
    --kb-chassis: oklch(93.87% 0.0120 79.8);
    --kb-key-mod: oklch(92.19% 0.0183 78.2);
  }
}

[data-theme="dark"] {
  color-scheme: dark;

  /* 1. Surface Ladder — Himalayan Night (Lightness elevation, zero drop shadows) */
  --surface-canvas: #121B2E;         /* Himalayan Night base canvas */
  --surface-subtle: #162238;         /* +3.2% L subtle band */
  --surface-well: #0E1626;           /* Recessed track / hardware chassis */
  --surface-elevated: #18243C;       /* Elevated cards & panels (lighter than canvas) */
  --surface-chrome: rgba(18, 27, 46, 0.88);
  --surface-scrim: rgba(6, 10, 18, 0.68);

  /* 2. Ink Hierarchy */
  --ink-primary: #F5EFE6;            /* Warm lokta-ivory ink */
  --ink-secondary: #C5CEDF;          /* Calm cool-ivory secondary prose */
  --ink-muted: #98A8C4;              /* Muted metadata & keycap hints */
  --ink-on-accent: #FFFFFF;
  --ink-on-gold: #121B2E;

  /* 3. Brand & Semantic Accents */
  --accent-primary: #C8102E;         /* Crimson fill for primary CTA & Enter */
  --accent-primary-hover: #E0314B;   /* Lifted Crimson hover on dark surfaces */
  --accent-primary-soft: #2A1B2E;
  --accent-primary-text: #F56B80;    /* Accessible rose-crimson inline text (>= 4.94:1) */
  --accent-gold: #E0A458;            /* Gold active indicator, Shift Lock, focus ring */
  --accent-gold-text: #E0A458;

  --status-success: #5EEAD4;
  --status-success-bg: #122B2E;
  --status-warning: #FBBF24;
  --status-warning-bg: #2B2212;
  --status-danger: #F56B80;
  --status-danger-bg: #2D1622;

  /* 4. Hairlines, Control Borders & Focus */
  --border-subtle: #263754;
  --border-control: #657B9F;         /* >= 3.31:1 across canvas and #1B2A4A cards */
  --focus-ring: #E0A458;             /* 7.87:1 on canvas, 6.52:1 on #1B2A4A keycaps */

  /* 5. Tactile Hardware Keyboard Tokens (Doc 01 & Doc 03: Himalayan Night) */
  --kb-chassis: #0E1626;
  --kb-smartbar: #131E33;
  --kb-key: #1B2A4A;                 /* Lighter than #121B2E canvas — never dark holes */
  --kb-key-hover: #22345A;
  --kb-key-active: #2B3F63;
  --kb-key-mod: #15223B;
  --kb-key-mod-active: #213354;
  --kb-key-border: #2C3E5E;
  --kb-key-lip: rgba(245, 239, 230, 0.08);
  --kb-enter: #C8102E;
  --kb-enter-hover: #E0314B;
  --kb-enter-lip: #8F0B20;
  --kb-autocommit-bg: #261C30;
  --kb-autocommit-border: #E0A458;
  --kb-autocommit-ink: #F5EFE6;
  --kb-popup-bg: #253759;
  --kb-popup-focus: #39527E;
  --kb-divider: rgba(244, 247, 251, 0.20);
  --kb-space-label: #98A8C4;

  /* 6. Elevation & Variable Font Optical Weight Compensation */
  --shadow-popover: none;            /* Zero cast shadows in dark mode */
  --body-weight: 360;                /* Optical weight reduction for light-on-dark text */
}

@supports (color: oklch(0% 0 0)) {
  [data-theme="dark"] {
    --surface-canvas: oklch(22.39% 0.0396 264.2);
    --surface-subtle: oklch(25.60% 0.0450 263.5);
    --surface-well: oklch(20.13% 0.0345 263.4);
    --surface-elevated: oklch(26.22% 0.0483 263.2);
    --ink-primary: oklch(95.43% 0.0136 78.3);
    --ink-secondary: oklch(84.97% 0.0256 263.3);
    --ink-muted: oklch(72.86% 0.0446 261.7);
    --accent-primary: oklch(53.04% 0.2074 22.3);
    --accent-primary-hover: oklch(59.60% 0.2020 19.8);
    --accent-primary-text: oklch(70.16% 0.1698 13.2);
    --accent-gold: oklch(76.07% 0.1171 70.9);
    --border-subtle: oklch(33.80% 0.0560 261.8);
    --border-control: oklch(57.95% 0.0615 260.1);
    --kb-chassis: oklch(20.13% 0.0345 263.4);
    --kb-key: oklch(28.95% 0.0622 263.9);
    --kb-key-mod: oklch(25.41% 0.0509 262.5);
  }
}

@media (prefers-reduced-transparency: reduce) {
  :root, [data-theme="dark"] {
    --surface-chrome: var(--surface-canvas);
  }
}

@media (prefers-contrast: more) {
  :root {
    --border-subtle: #827769;
    --border-control: #1B2A4A;
  }
  [data-theme="dark"] {
    --border-subtle: #657B9F;
    --border-control: #F5EFE6;
  }
}
```

### 2.2 Numerically Verified WCAG 2.2 AA Contrast Matrix

Every foreground/surface pairing below was computed using exact IEC 61966-2-1 sRGB relative luminance ($L = 0.2126 R + 0.7152 G + 0.0722 B$). WCAG 2.2 AA requires **`>= 4.50:1`** for normal text and **`>= 3.00:1`** for large text, UI control boundaries, icons, and focus indicators.

#### Light Theme (`Akshar Parchment`)
| Foreground Token | Hex | Surface Token | Hex | Measured Ratio | WCAG 2.2 Gate |
| --- | --- | --- | --- | ---: | --- |
| `--ink-primary` | `#1B2A4A` | `--surface-canvas` | `#FAF6F0` | **13.21 : 1** | AAA Text (`>= 7.0`) |
| `--ink-primary` | `#1B2A4A` | `--kb-key` | `#FFFFFF` | **14.22 : 1** | AAA Keycap (`>= 7.0`) |
| `--ink-primary` | `#1B2A4A` | `--kb-key-mod` | `#ECE4D8` | **11.24 : 1** | AAA Modifier (`>= 7.0`) |
| `--ink-secondary` | `#3E4E6E` | `--surface-canvas` | `#FAF6F0` | **7.74 : 1** | AAA Text (`>= 7.0`) |
| `--ink-secondary` | `#3E4E6E` | `--surface-well` | `#EAE2D6` | **6.49 : 1** | AA Text (`>= 4.5`) |
| `--ink-muted` | `#4C5B78` | `--surface-canvas` | `#FAF6F0` | **6.35 : 1** | AA Text (`>= 4.5`) |
| `--ink-muted` | `#4C5B78` | `--kb-key-mod` | `#ECE4D8` | **5.42 : 1** | AA Key Hint (`>= 4.5`) |
| `--ink-on-accent` | `#FFFFFF` | `--accent-primary` (`CTA` / `Enter`) | `#C8102E` | **5.88 : 1** | AA Button (`>= 4.5`) |
| `--ink-on-accent` | `#FFFFFF` | `--accent-primary-hover` | `#A20D25` | **8.01 : 1** | AAA Button (`>= 7.0`) |
| `--kb-autocommit-ink` | `#A20D25` | `--kb-autocommit-bg` | `#F8ECEE` | **6.95 : 1** | AA Smartbar (`>= 4.5`) |
| `--focus-ring` | `#C8102E` | `--surface-canvas` | `#FAF6F0` | **5.46 : 1** | AA Focus (`>= 3.0`) |
| `--border-control` | `#827769` | `--surface-canvas` | `#FAF6F0` | **4.07 : 1** | AA UI Control (`>= 3.0`) |
| `--border-control` | `#827769` | `--kb-key-mod` | `#ECE4D8` | **3.48 : 1** | AA UI Control (`>= 3.0`) |
| `--status-success` | `#166534` | `--surface-canvas` | `#FAF6F0` | **6.62 : 1** | AA Status (`>= 4.5`) |
| `--status-warning` | `#92400E` | `--surface-canvas` | `#FAF6F0` | **6.59 : 1** | AA Status (`>= 4.5`) |

#### Dark Theme (`Himalayan Night`)
| Foreground Token | Hex | Surface Token | Hex | Measured Ratio | WCAG 2.2 Gate |
| --- | --- | --- | --- | ---: | --- |
| `--ink-primary` | `#F5EFE6` | `--surface-canvas` | `#121B2E` | **15.03 : 1** | AAA Text (`>= 7.0`) |
| `--ink-primary` | `#F5EFE6` | `--kb-key` / Card | `#1B2A4A` | **12.44 : 1** | AAA Keycap (`>= 7.0`) |
| `--ink-primary` | `#F5EFE6` | `--kb-key-mod` | `#15223B` | **13.88 : 1** | AAA Modifier (`>= 7.0`) |
| `--ink-secondary` | `#C5CEDF` | `--surface-canvas` | `#121B2E` | **10.86 : 1** | AAA Text (`>= 7.0`) |
| `--ink-secondary` | `#C5CEDF` | `--kb-key` / Card | `#1B2A4A` | **8.99 : 1** | AAA Text (`>= 7.0`) |
| `--ink-muted` | `#98A8C4` | `--surface-canvas` | `#121B2E` | **7.15 : 1** | AAA Text (`>= 7.0`) |
| `--ink-muted` | `#98A8C4` | `--kb-key` / Card | `#1B2A4A` | **5.91 : 1** | AA Key Hint (`>= 4.5`) |
| `--ink-on-accent` | `#FFFFFF` | `--accent-primary` (`CTA` / `Enter`) | `#C8102E` | **5.88 : 1** | AA Button (`>= 4.5`) |
| `--accent-primary-text` | `#F56B80` | `--surface-canvas` | `#121B2E` | **5.97 : 1** | AA Inline Text (`>= 4.5`) |
| `--accent-primary-text` | `#F56B80` | `--kb-key` / Card | `#1B2A4A` | **4.94 : 1** | AA Inline Text (`>= 4.5`) |
| `--accent-gold` / Focus | `#E0A458` | `--surface-canvas` | `#121B2E` | **7.87 : 1** | AAA Focus/Badge (`>= 3.0`) |
| `--accent-gold` / Focus | `#E0A458` | `--kb-key` / Card | `#1B2A4A` | **6.52 : 1** | AA Focus/Badge (`>= 3.0`) |
| `--ink-on-gold` | `#121B2E` | `--accent-gold` (Shift Lock fill) | `#E0A458` | **7.87 : 1** | AAA Button (`>= 7.0`) |
| `--border-control` | `#657B9F` | `--surface-canvas` | `#121B2E` | **4.00 : 1** | AA UI Control (`>= 3.0`) |
| `--border-control` | `#657B9F` | `--kb-key` / Card | `#1B2A4A` | **3.31 : 1** | AA UI Control (`>= 3.0`) |

---

## 3. Bilingual Devanagari + Latin Typography System

### 3.1 Self-Hosted Font Stack (SIL OFL-1.1)
1. **Primary UI, Body, Smartbar & Keycaps (`--font-ui`)**: `Noto Sans Devanagari` variable WOFF2 (`wght: 350..700`, `devanagari` + `latin` subsets served from `/fonts/noto-sans-devanagari-*.woff2`) with clean system sans fallback.
2. **Editorial & Display Headings (`--font-display`)**: `Mukta` WOFF2 (`500`, `700` served from `/fonts/mukta-*.woff2`, sourced from `store/google-play/_src/fonts/Mukta-*.ttf` + `OFL-Mukta.txt`). Harmonizes Devanagari shirorekha proportions with warm humanist Latin forms.
3. **Technical Outlier (`--font-mono`)**: System monospace strictly for Unicode codepoints (`U+0915`), SHA-256 hashes, CLI snippets, and `tabular-nums` benchmark/character counters. Never used on nav links, badges, or table headings.
4. **Nepali Art-Text Sticker Fonts (Lazy-loaded on Sticker Studio / Drawer only)**: Subsetted WOFF2 derivatives of `akshar_art_kalam_bold.ttf`, `akshar_art_rozha_one.ttf`, and `akshar_art_yatra_one.ttf` with OFL-1.1 notices on `/licenses`.

### 3.2 Exact Bilingual Type Scale & Matra-Safe Leading

| Role | Token / Selector | Family | Weight | Fluid Size (`clamp`) | Line Height | Tracking (`en` / `ne`) |
| --- | --- | --- | :---: | --- | :---: | --- |
| **Hero Display (`h1`)** | `--type-hero` | `Mukta` | `700` | `clamp(1.95rem, 3.6vw, 3.25rem)` (`31–52px`) | **`1.14`** (min `1.12`) | `-0.02em` / **`0`** |
| **Page Title (`h1` subpages)** | `--type-h1` | `Mukta` | `700` | `clamp(1.75rem, 2.8vw, 2.5rem)` (`28–40px`) | **`1.16`** | `-0.015em` / **`0`** |
| **Section Heading (`h2`)** | `--type-h2` | `Mukta` | `700` | `clamp(1.4rem, 2.1vw, 1.9rem)` (`22.4–30.4px`) | **`1.20`** | `-0.01em` / **`0`** |
| **Subsection Heading (`h3`)** | `--type-h3` | `Mukta` | `500` | `clamp(1.125rem, 1.4vw, 1.35rem)` (`18–21.6px`) | **`1.30`** | `0` / **`0`** |
| **Lead / Composer Output** | `--type-lead` | `Noto Sans Devanagari` | `400` | `clamp(1.06rem, 1.45vw, 1.3rem)` (`17–20.8px`) | **`1.68`** | `0` / **`0`** |
| **Body Prose** | `--type-body` | `Noto Sans Devanagari` | `var(--body-weight)` | `1rem` (`16px` floor) | **`1.68`** (`>= 1.65`) | `0` / **`0`** |
| **UI Control / Nav / Button** | `--type-ui` | `Noto Sans Devanagari` | `500` | `0.88rem–0.94rem` (`14–15px`) | **`1.25`** | `0` / **`0`** |
| **Keycap Primary Glyph** | `--type-key` | `Noto Sans Devanagari` | `500` | `clamp(0.94rem, 1.42vw, 1.16rem)` (`15–18.5px`) | **`1.32`** (`overflow: visible`) | **`0`** |
| **Keycap Multi-Conjunct** | `--type-key-conj` | `Noto Sans Devanagari` | `500` | `clamp(0.76rem, 1.15vw, 0.96rem)` (`86–88%` scale) | **`1.32`** (`overflow: visible`) | **`0`** |
| **Caption / Meta / Hint** | `--type-meta` | `Noto Sans Devanagari` | `400` | `0.78rem–0.84rem` (`12.5–13.5px`) | **`1.50`** | `0` / **`0`** |

### 3.3 Mandatory Devanagari Engineering Rules
1. **Zero letter-spacing on Devanagari**: Every element carrying `[lang="ne"]` or Devanagari script sets `letter-spacing: 0 !important`. Positive tracking fractures the horizontal connecting shirorekha bar.
2. **Unbroken HarfBuzz run for standalone matras (`◌`, `U+25CC`)**:
   - Dependent vowel signs and combining marks (`ा`, `ि`, `ी`, `ु`, `ू`, `ृ`, `े`, `ै`, `ो`, `ौ`, `ं`, `ँ`, `ः`, `्`) displayed in isolation on keycaps or reference tables **must** prepend `U+25CC` (`◌`) in the **same unbroken text node** (`"\u25CC" + mark`, e.g., `◌ि`, `◌ौ`, `◌्`).
   - **Critical browser-verified rule**: Never wrap `◌` in a separate `<span style="opacity:0.45">◌</span>` before the combining mark. Splitting `U+25CC` and `U+093E..U+094D` across DOM nodes either breaks HarfBuzz left-matra (`ि`) reordering or causes HarfBuzz to inherit the faded span opacity onto the entire matra cluster, dropping contrast below `4.5:1`.
   - **Zero `U+25CC` emission invariant**: `U+25CC` exists exclusively in presentation formatting (`formatKeycapFace()`). Key commitment handlers must pass raw logical codepoints and assert `!output.includes('\u25CC')`.
3. **Eyelash Ra & Joiners**: Render eyelash Ra (`र्‍`, `U+0930 U+094D U+200D`) accurately on keycaps (`ण` Shift on Bakaman, `ज्ञ` Shift on वर्णमाला) and strip `ZWJ` only on tiny top-right preview hints where `U+200D` would dangle alone.
4. **Script & language tagging**: Keep `<html lang="en|ne">` synced with active UI locale, wrap inline Nepali runs inside English pages in `<span lang="ne">`, and set `font-synthesis: none`, `text-wrap: balance` on headings, and `text-wrap: pretty` on prose.

---

## 4. Tactile Virtual Keyboard Anatomy & Engine Integration

### 4.1 Geometry & 4-Zone Hardware Architecture (Aligned to Doc 03 §2–§4)

All web virtual keyboards (Hero, `/keyboard`, `/transliteration`, `/playground`) render through **one shared `<AksharKeyboard />` component** driven by JSON generated directly from `app/src/main/assets/ime/keyboard/org.florisboard.layouts/` (zero hand-retyped key tables).

```mermaid
flowchart TD
    subgraph Chassis["Akshar Keyboard Chassis (--kb-chassis, radius 16px, container unit u = width / 10)"]
        SB["Zone 1: Smartbar (min-height 40px, --kb-smartbar)\n[BS Patro / Stickers Toggle] + [Scrollable Candidates: Primary Auto-Commit 1px Border] + [Layout Pill]"]
        NR["Zone 2: Optional Number Row (Off by default, user-toggleable on /keyboard & /playground)\n१ २ ३ ४ ५ ६ ७ ८ ९ ० (Devanagari) or 1 2 3 4 5 6 7 8 9 0"]
        CG["Zone 3: Fixed-Height Character Grid (Zero CLS across 3-row & 4-row layouts)\nRomanized (10-9-7) | Bakaman (11-11-11-9) | वर्णमाला (10-10-9-8) | Phonetic (11-11-8) | Preeti (11-11-11-9) | English (10-9-7)"]
        BR["Zone 4: Bottom Functional Row\n[?१२३ 1.56u] [ , 1.0u ] [ Spacebar: अक्षर · Mode ] [ । or . 1.0u ] [ ▸|◂ ZWJ/ZWNJ 1.0u on Direct Deva ] [ ↵ Crimson Enter 1.56u ]"]
    end
    SB --> NR --> CG --> BR
```

### 4.2 Exact Tactile Keycap & Interaction Rules
- **Proportional Widths (`u = container_inner_width / 10`)**:
  - Character keys: `flex: 1 1 0; min-width: 0` (`1.0u` on 10-key rows; `0.909u` auto-fitted on 11-key Bakaman/Phonetic rows; 9-key QWERTY second row inset `4.5%` on desktop / `3.5%` on mobile so keys align staggered like real mobile hardware while edge hit-targets remain continuous).
  - Functional modifiers (`⇧`, `⌫`, `?१२३` / `कखग`, `↵` Enter): `flex: 1.56 1 0` (`1.56u`).
  - Spacebar: `flex: 4.8 1 0`, displaying centered active mode label (`अक्षर · Romanized`, `अक्षर · बकमान`, `अक्षर · वर्णमाला`, `अक्षर · ध्वन्यात्मक`, `अक्षर · प्रीति`, `AKSHAR · English`).
  - Joiner key (`▸|◂` normal = `ZWJ U+200D`, `◂|▸` Shift/long-press = `ZWNJ U+200C`): `1.0u`, rendered between `।` and `↵` on direct Devanagari layouts (`Bakaman`, `Preeti`, `वर्णमाला`, `Unicode Phonetic`), omitted on `Romanized` and `English` (matching shipped Android JSON in Doc 03 §2.3).
- **Fixed Deck Height (Zero CLS)**:
  - Desktop (`>= 640px`): `.kb-deck` height fixed at `218px` (`264px` when optional number row is toggled on `/playground`).
  - Mobile (`< 640px`): `.kb-deck` height fixed at `192px` (`~44px` per row on 4-row decks, `3px` horizontal gap, `4px` vertical gap; top-right secondary hints hidden below `544px` on 11-column rows to keep primary Devanagari glyphs uncluttered).
- **Tactile Physics & Mobile Touch**:
  - Press state on `pointerdown` / `:active`: `transform: translateY(1px) scale(0.98)` in `80ms var(--ease-out)`. **Do not transition `background-color` on `.kb-key`** so light/dark theme switches paint instantaneously without mid-gray transitional frames.
  - Long-press (`300ms` pointer hold): Origin-aware key popup (`transform-origin: bottom center`, `1.1×` key width) exposing Doc 03 Appendix A popups (Devanagari digits `१–०` on row 1, `॥` and `.np` on Purna Biram, conjunct variants).
  - Mobile OS keyboard suppression: Interactive composer surfaces bound to the virtual keyboard use `inputmode="none"` while virtual-keyboard mode is active so tapping keys on Android/iOS does not pop the native OS keyboard over Akshar's demo, with an explicit toggle to type via the user's own system keyboard when desired.
  - Physical keyboard & IME safety: Guard `keydown` listeners with `if (e.isComposing || e.keyCode === 229) return;` so visitors with an OS-level Nepali/CJK IME never experience double commits or premature form submission.
- **Two-Stage Kotlin/JS Engine Progressive Loading (Doc 03 §7.4)**:
  - **Stage 0 (SSR / Initial Paint)**: Layout JSON + CSS tokens render immediately; direct Devanagari layouts (`Bakaman`, `वर्णमाला`, `Phonetic`) compose on main thread at `0ms`.
  - **Stage 1 (Hero idle / focus)**: `akshar-core.mjs` (`~107–120 KB` brotli) runs in a Web Worker with built-in lexicon.
  - **Stage 2 (Idle background, skipped if `navigator.connection.saveData`)**: Streams `akshar_ne_v1.<sha8>.akd.gz` (`2.04 MB` gzip) via `DecompressionStream` inside the Worker for 100% rule-engine candidate parity with Android. Display honest scope note on `/transliteration` and `/playground`: *"Runs Akshar's rule engine and 165,474-word dictionary in your browser. The Android app can also re-rank words on-device with a compact neural model."*

---

## 5. Information Architecture, Navigation & Complete URL Preservation Contract

### 5.1 Compact Primary Navigation & Mobile Drawer

```mermaid
flowchart LR
    Brand["Akshar अक्षर (Vector Keycap SVG)"] --> Nav["Primary Nav (>= 1024px single line)"]
    Nav --> N1["Home (/)"]
    Nav --> N2["Keyboard (/keyboard)"]
    Nav --> N3["Transliteration (/transliteration)"]
    Nav --> N4["Playground (/playground)"]
    Nav --> N5["Voice Lab (/voice-lab)"]
    Nav --> N6["Community (/community)"]
    Nav --> Utils["Right Utilities: ने/EN | Theme ☾/☀ | Sign in or Profile | Get Akshar (/download)"]
```

- **Desktop Top Bar (`>= 64rem` / `1024px`)**:
  - Height `60px` (`--nav-h`), sticky with `backdrop-filter: blur(18px) saturate(160%)` (`--surface-chrome`) and `1px` `--border-subtle` bottom hairline.
  - Responsive spacing verified in Playwright: `padding: 6px 7px; font-size: 0.86rem` from `1024px` to `1183px`, stepping up to `padding: 6px 10px; font-size: 0.90rem` at `>= 1184px` (`74rem`) so all 6 links + `ने / EN` + theme toggle + `Sign in` + `Get Akshar` sit on **one single unwrapped line** with `>= 32px` right-gutter clearance at `1024px`.
  - **Header CTA discipline**: `Get Akshar` in the sticky header uses the crisp outlined control recipe (`1px solid var(--border-control)`) whenever the page hero already displays a filled Crimson primary CTA, preserving the single-filled-primary-CTA rule.
  - **Account state (`Sign in` / `Profile`)**: When `/api/v1/features` reports `accounts: true` (Doc 04 §6.2), renders `Sign in` (`/signin`) for anonymous visitors and `Profile` (`/profile`, showing chosen display name initial + verified points pill) for authenticated sessions. When `accounts: false` (Phase 0 unconfigured fallback), gracefully hides `/signin` or shows a clean `No account needed` Community shortcut so zero broken links ever appear.
  - **Voice Lab reload attribute**: Every `<a href="/voice-lab">` carries `data-sveltekit-reload` so the document receives the route-scoped `Permissions-Policy: microphone=(self)` HTTP header required by Doc 04 §11.3.
- **Mobile Navigation Drawer (`< 64rem` / `1024px`)**:
  - Clean `40×40px` (`44px` hit area) menu toggle button (`aria-expanded`, `aria-controls="mobile-drawer"`).
  - Full-height sheet (`height: calc(100dvh - var(--nav-h))`, `overscroll-behavior: contain`, solid `--surface-canvas` background — never stacked blur-on-blur), focus-trapped while open, dismissed on `Escape` or route change, exposing the 6 primary links, `Get Akshar` + `Sign in / Profile` action row, and compact supporting links (`About`, `Releases`, `Developers`, `Privacy`, `Support`).

### 5.2 Complete Site Map: Primary & 12 Required Supporting Destinations

| Tier | Route | Bilingual Title (`EN` / `नेपाली`) | Core Purpose & Primary Job |
| --- | --- | --- | --- |
| **Primary** | `/` | Home / गृहपृष्ठ | Live Akshar Hero Stage + concise 6-beat visual product overview |
| **Primary** | `/keyboard` | Keyboard / किबोर्ड | Deep dive into all 6 layouts, Snygg v2 themes, BS Patro, snippets, stickers & device screenshots |
| **Primary** | `/transliteration` | Transliteration / रोमनाइज्ड रूपान्तरण | Interactive Romanized Nepali workbench, morphology/chat-alias explorer & Kotlin/JS architecture |
| **Primary** | `/playground` | Playground / प्रयोगशाला | Full-screen multi-layout Nepali writing studio with BS calendar, Preeti converter, numerals, stickers & Unicode inspector |
| **Primary** | `/voice-lab` | Voice Lab / स्वर प्रयोगशाला | Opt-in 18+ Nepali speech prompt recorder (16 kHz mono WAV, explicit 5-box consent, local-playback preview when collection flag is off; Doc 04 §11) |
| **Primary** | `/community` | Community / समुदाय | Unified Language Lab hub (8 typed modes, blind review queue, daily challenges, opt-in leaderboard & legacy Lab tasks) |
| **Primary** | `/download` | Get Akshar / अक्षर डाउनलोड | `Offline`, `Offline Complete` (Shrota voice), and `Full` APK editions, server-rendered F-Droid QR + SHA-256 fingerprint, Google Play testing |
| **Auth** | `/signin` & `/profile` | Sign in & Profile / साइन इन र प्रोफाइल | Optional Google/GitHub/Email OTP sign-in (`/auth/confirm#t=...`), points ledger, badges, recording manager, JSON export & 7-day deletion |
| **Supporting 1** | `/about` | About / अक्षरको बारेमा | Project Akshar history, Nepali linguistic mission, FlorisBoard Apache-2.0 foundation, governance |
| **Supporting 2** | `/vision` | Vision / दृष्टिकोण | Long-term roadmap for open Nepali speech, offline neural typing, iOS parity, and digital language sovereignty |
| **Supporting 3** | `/roadmap` | Roadmap / कार्ययोजना | Shipped milestones vs active engineering phases and corpus quarantine transparency |
| **Supporting 4** | `/releases` | Releases / संस्करणहरू | Versioned release notes (`v0.1.0-alpha.1` through `CURRENT_RELEASE_TAG`), APK checksums, CycloneDX SBOM links |
| **Supporting 5** | `/contributors` | Contributors / योगदानकर्ताहरू | Opt-in contributor leaderboard, verified handle acknowledgements, code & linguistic credits |
| **Supporting 6** | `/developers` | Developers / विकासकर्ताहरू | Monorepo architecture, Kotlin/JS engine build, Snygg theme authoring, F-Droid reproducible builds & setup docs |
| **Supporting 7** | `/datasets` | Datasets / भाषा तथ्याङ्क | `165,474`-word lexicon provenance (`lexiconFacts.json`), CC0-1.0 community corpus schemas, sealed snapshot manifests |
| **Supporting 8** | `/benchmarks` | Benchmarks / गुणस्तर मापन | Public `seed` & `v2` transliteration evaluation methodology, held-out `v3` leakage policy, engine latency metrics |
| **Supporting 9** | `/privacy` | Privacy Policy / गोपनीयता नीति | **Google Play Store legal URL**: Android Offline zero-permission proof, web local-only typing guarantee, optional account/voice retention & deletion |
| **Supporting 10** | `/terms` | Terms of Use / प्रयोगका सर्तहरू | Plain-language website & optional account terms, CC0-1.0 text contribution terms, Voice Lab consent summary, abuse rules |
| **Supporting 11** | `/licenses` | Licenses & Notices / इजाजतपत्र | Apache-2.0 source, 33 lexicon attributions from `lexiconFacts.json`, LGPL-2.1 dictionary text, SIL OFL-1.1 fonts, MIT Fluent Emoji & neural model |
| **Supporting 12** | `/support` | Support & Help / सहायता | 60-second Android setup guide, Android third-party IME warning explainer, FAQ, bug reporting & security contact (`/security`) |

### 5.3 Backward-Compatible URL Preservation, Redirect & CI Coupling Contract

Per [`02-audit-inventory.md`](./02-audit-inventory.md) §7–§8, **zero existing public URLs, query parameters, hash anchors, API contracts, or monorepo Python CI checks may break**.

| Existing Route / Endpoint | External / CI Caller | Rebuild Action | Required Query / Hash / File Contract |
| --- | --- | --- | --- |
| `/` | `smoke-web.sh`, `deploy/rajlab/deploy.sh`, F-Droid metadata | **Keep `200 OK`** | Deployment rolls back automatically if `GET /` is non-200. |
| `/download` | `README.md`, `scripts/wiki/validate.py` | **Keep `200 OK` at `website/src/routes/download/+page.svelte`** | **CI coupling**: `validate.py` scans this exact file path and checks `releases.ts`. Preserve `#fdroid` and `#google-play-testing`. |
| `/features` | Sitemap, existing links | **`308` redirect -> `/keyboard`** (preserving hash) or keep `200 OK` alias | Map `#screenshots` -> `/keyboard#screenshots` and `#unicode-phonetic-preview` -> `/keyboard#unicode-phonetic-preview`. |
| `/playground` | Home, `/lab`, `+error.svelte` | **Keep `200 OK`** | Preserve `?tab=phonetic`, `?tab=unicode-phonetic`, `?tab=nepali_unicode_phonetic`, `?mode=phonetic` (auto-select Unicode Phonetic layout). Replace outgoing report URL query string with in-page modal (Doc 04 F7). |
| `/lab` | `docs/CONTRIBUTOR_QUICKSTART.md`, research docs | **Keep `200 OK`** (or render shared Community Lab workspace; cross-linked with `/community`) | Keep all `/lab/*` workflows functional during Phase 0–3 coexistence! |
| `/lab/transliteration` | Legacy `/playground` links, `LabQuickNav` | **Keep `200 OK`** | Continue reading legacy prefill params (`?romanized=`, `?roman=`, `?observed=`, `?context=`, `?suggested=`, `?mode=report`) without auto-submitting, while new UI uses in-memory modal. |
| `/lab/dictionary`, `/lab/sentences`, `/lab/verify`, `/lab/words`, `/lab/words/suggest` | `docs/LAB_MODERATION.md`, `docs/linguistics/COMMUNITY_VALIDATION.md` | **Keep all 5 routes `200 OK`** | Preserve `?status=` and `?kind=` filters on `/lab/verify` (restricting `disputed`/`rejected` to admins per Doc 04 F1!). |
| `/corpus` | Header/Footer/Home links | **`308` redirect -> `/datasets`** (or keep `/corpus` rendering shared data + canonical tag to `/datasets`) | Must read counts exclusively from `website/src/lib/lexiconFacts.json` (`tools/provenance/sync.py --check`). |
| `/benchmark` | Header/Footer/Home links | **`308` redirect -> `/benchmarks`** | Update `/sitemap.xml` to include `/benchmarks`. |
| `/changelog` | Footer, `tools/provenance/known_mentions.json` | **Keep `website/src/routes/changelog/+page.svelte` (`200 OK`)** and expose `/releases` (`200 OK` or `308` canonical) | **CI coupling**: `tools/provenance/known_mentions.json` specifically whitelists `website/src/routes/changelog/*` for historical lexicon word counts (`v0.5`–`v0.8`)! Keep historical count strings inside `routes/changelog/` and re-export or render into `/releases`. |
| `/docs` | Header/Footer, Sitemap | **Keep `200 OK`** | Link cleanly from `/developers` and `/support`. |
| `/roadmap`, `/contributors`, `/developers`, `/about`, `/licenses`, `/security` | Sitemap, GitHub docs, Footer | **Keep all 6 routes `200 OK`** | Complete `100%` bilingual `en`/`ne` translation on each. |
| `/privacy` | **Google Play Store Console (`PLAY_CONSOLE_v0.9.0-alpha.1.md`)** | **Keep `200 OK` (P0 store requirement)** | Never redirect to another slug; expand before Phase 1 accounts / Phase 3 Voice Lab ship (Doc 04 §12). |
| `/admin` & `/admin/vocabulary` | Maintainer workflows, `robots.txt` (`Disallow: /admin`) | **Keep `200 OK` (auth-gated)** | Coexists with Phase 2 moderator queue (`/admin/moderation`). |
| `/api/health` | Docker `HEALTHCHECK`, `smoke-web.sh`, `deploy.sh` | **Keep exact `200` `{"ok":true,"storage":"postgres"}` & `503` on DB down** | `Cache-Control: no-store`, `<= 3s` query timeout. |
| `/api/contributions*`, `/api/vocabulary*`, `/api/admin*` | Live production Lab & CLI TSV import/export scripts | **Keep 100% intact in SvelteKit** | Apply Doc 04 F1 fix on `GET /api/contributions`; new Go service handles `/api/v1/*`. |

---

## 6. Three Interactive Hero Directions, Visual Critique & Recommendation

All three hero architectures were built as self-contained interactive prototypes with real five-layout Akshar keyboards (`Romanized`, `बकमान`, `वर्णमाला`, `ध्वन्यात्मक`, `English`), live Smartbar candidate ranking, Bikram Sambat date insertion (`२०८३ पुस १०`), and `Akshar Parchment` / `Himalayan Night` dual theming, then rendered in headless Chromium (`chromium-1217`, `deviceScaleFactor: 2`) across `375×812` (light/dark), `768×960`, `1024×820`, `1280×800`, `1440×900` (light/dark/interactive), and `1920×1080`.

### 6.1 Prototype Files & Key Rendered Screenshots

- **Prototypes Directory**: `/home/blackkspydo/.t3/userdata/providers/antigravity/ac0a3dfd6dddb20962cecff6ee5fe65e19d3923be20e52c5ab52ff877f7e4c32/antigravity-acp/brain/0c4f4401-80e1-4713-a7a1-e7b6a7da22d4/scratch/hero-prototypes/`
  - `direction-a.html` — **Direction A: "Studio Hardware Stage"**
  - `direction-b.html` — **Direction B: "Editorial Split Workbench"**
  - `direction-c.html` — **Direction C: "Live Paper & Docked Keyboard"**
- **Screenshots Directory**: `/home/blackkspydo/.t3/userdata/providers/antigravity/ac0a3dfd6dddb20962cecff6ee5fe65e19d3923be20e52c5ab52ff877f7e4c32/antigravity-acp/brain/0c4f4401-80e1-4713-a7a1-e7b6a7da22d4/scratch/hero-prototypes/screenshots/` (`27` PNGs across all viewports, themes, and interactive layout states).

### 6.2 Measured Multi-Viewport Layout & Fold Verification (Post-Fix Pass)

| Direction | `375×812` (`kbBottom`) | `768×960` (`kbBottom`) | `1024×820` (`kbBottom`) | `1280×800` (`kbBottom`) | `1440×900` (`kbBottom`) | `1920×1080` (`kbBottom`) | `overflowX` | `wrappedNav` | `allAboveFold` |
| --- | :---: | :---: | :---: | :---: | :---: | :---: | :---: | :---: | :---: |
| **A: Studio Hardware Stage** | `753px` | `794px` | `726px` | `723px` | `779px` | `871px` | `false` (0) | `false` (0) | **`true` (8/8)** |
| **B: Editorial Split Workbench** | `776px` | `927px` | `663px` | `653px` | `703px` | `793px` | `false` (0) | `false` (0) | **`true` (8/8)** |
| **C: Live Paper & Docked Keyboard** | `766px` | `817px` | `726px` | `716px` | `774px` | `874px` | `false` (0) | `false` (0) | **`true` (8/8)** |

### 6.3 Six Defects Caught & Resolved During Cold Screenshot Review

1. **HarfBuzz `U+25CC` (`◌`) Standalone Matra Opacity Inheritance**: Wrapping `◌` in `<span class="key-circle" style="opacity:0.45">◌</span>` before combining marks (`ा`, `ि`, `ु`, `े`, `ौ`, `्`) caused Chromium's HarfBuzz shaper to apply `45%` opacity to the entire combined matra glyph on `Bakaman` and `Unicode Phonetic` keys. Passing `"\u25CC" + mark` as a single unbroken string restored crisp `14.22:1` keycap contrast and accurate `◌ि` left-side shaping while keeping `hasDottedCircleInText: false` on key press.
2. **`1024×820` Sticky Header Right-Edge Tightness**: With `10px` horizontal nav-link padding, the outlined `Get Akshar` header button sat `2px` from the `1024px` right edge. Stepping `.nav-link` padding to `6px 7px` (`0.86rem`) between `64rem` and `74rem` restored a clean `32px` right gutter with zero wrapping.
3. **`375×812` Five-Layout Switcher Pill Clipping**: Horizontal scroll clipped the 5th tab (`English` -> `E...`), and equal fifths (`flex: 1 1 0`) caused 9-letter `Romanized` to touch its pill border. Switching mobile `.layout-tab` to content-proportional `flex: 1 0 auto` (`0.71rem`, `padding: 0 5px`) fits all five tabs (`Romanized`, `बकमान`, `वर्णमाला`, `ध्वन्यात्मक`, `English`) cleanly inside `375px` with zero clipping.
4. **`375×812` Smartbar Candidate Breathing Room**: Hiding the redundant text suffix on the Smartbar right pill (`a→अ` instead of `a→अ · Romanized`) and collapsing the BS Patro label to its calendar icon below `544px` freed `~150px` for multiple Devanagari candidate chips on phones.
5. **Direction B Mobile `375×812` Fold Cutoff**: Initial stacked mobile height (`954px`) sliced the bottom two keyboard rows below `812px`. Compacting mobile composer height (`66px`) and deferring the extended privacy footnote below the fold brought `kbBottom` to `776px` (`100%` above the fold).
6. **Dark-Theme Keycap Transition & Direction C Lokta Sheet Proportions**: Removing `background-color` from `.kb-key` CSS transitions eliminated mid-gray keycap frames on theme toggle; replacing uncapped `flex: 1` vertical stretch on Direction C's Lokta sheet with centered `clamp(110px, 16vh, 164px)` manuscript proportions and a `4×2` Nepali Art-Text sticker grid locked the paper canvas and docked keyboard together cleanly.

### 6.4 Cold Architectural Critique of the Three Directions

#### Direction A — "Studio Hardware Stage"
- **Architecture**: Centered `Mukta` Devanagari headline `हाम्रो भाषा, हाम्रो अक्षर।`, 1-line subtitle, and `Get Akshar` + `Open full playground` action pair (`~24%` vertical budget) set directly above a unified `1060px`-wide precision Akshar Hardware Chassis (`~74%` of hero area) integrating the 5-layout switcher, 4 Snygg surface theme dots (`Parchment`, `Himalayan Night`, `Chandra-Surya`, `Dhaka Topi`), recessed live typing screen, Smartbar, and full tactile keyboard.
- **Cold Critique**:
  - *What works brilliantly*: Instant visual authority and spacious typing ergonomics. Because the keyboard gets the full `1060px` stage width on desktop, even 11-column `बकमान` and `ध्वन्यात्मक` rows feel effortless to read and click, and the integrated Snygg theme dots prove Akshar's customization craft in one click without extra marketing sections.
  - *Trade-off*: Leaves room for only one short sentence above the keyboard; detailed edition facts (`Offline` zero-internet-permission APK vs `Offline Complete` voice) must wait for the recessed screen footer or Section 2/6.

#### Direction B — "Editorial Split Workbench"
- **Architecture**: Asymmetric `minmax(0, 0.85fr) minmax(0, 1.15fr)` desktop grid (`>= 1024px`, single-column touch stack `< 1024px`): flush-left bilingual headline, 1-line value proposition, `Get Akshar` + `Compare layouts`, 1-tap sample phrase chips (`नमस्ते`, `हिमालको बाटो`, `क्ष त्र ज्ञ श्र`), and hairline-separated local-only privacy statement on the left; elevated wide composer + tactile Akshar keyboard on the right.
- **Cold Critique**:
  - *What works brilliantly*: Strongest narrative clarity for first-time English + Nepali visitors who want both the explicit privacy/offline explanation and a live keyboard side by side.
  - *Trade-off*: At `1024px`–`1280px`, splitting horizontal width (`1.15fr` ≈ `540–660px`) compresses 11-column `बकमान` keycaps compared to Direction A's `1060px` wide stage, and mobile requires tighter vertical compression to keep the keyboard above `812px`.

#### Direction C — "Live Paper & Docked Keyboard"
- **Architecture**: Opens directly into a ruled Crimson-margin Lokta-parchment writing sheet where `हाम्रो भाषा, हाम्रो अक्षर।` is live editable text with a blinking caret and inline BS date/copy bar, docked immediately above a wide tactile Akshar keyboard featuring an interactive Nepali Art-Text Sticker & Emoji drawer toggle in the Smartbar.
- **Cold Critique**:
  - *What works brilliantly*: Purest writing-tool joy. Editing the hero headline itself and toggling real Nepali Art-Text expressions (`नमस्ते!`, `शुभकामना`, `चिया खाऔँ`, `मम खाने?`) inside the docked keyboard feels unlike any generic software website on the internet.
  - *Trade-off*: Subordinates the Android app download job (`Get Akshar` sits in the lower-right sheet footer), risking first-time visitors mistaking Akshar for a web-only Nepali editor rather than an installable Android keyboard.

### 6.5 Clear Recommendation

**Ship Direction A ("Studio Hardware Stage") as the Homepage (`/`) Hero, enriched with two proven elements from Directions C and B, and repurpose Directions B and C onto their natural dedicated product routes:**
1. **Homepage (`/`) -> Direction A ("Studio Hardware Stage")** + **Direction C's `Stickers` drawer toggle** inside the Smartbar (next to the `२०८३ पुस १०` BS Patro chip) + **Direction B's factual privacy line** inside the hardware screen footer (`Runs locally in this tab. Android Offline edition carries no internet permission.`). This gives `/` unmistakable Apple-grade hardware presence, full `1060px` keycap comfort across all five layouts, instant theme + sticker delight, and immediate Android download clarity above the `1280×800` and `1440×900` fold.
2. **Transliteration Page (`/transliteration`) -> Direction B's Asymmetric Split Workbench** (pairing Romanized input rules, chat-alias chips, and morphology breakdown on the left with the live transliteration workbench on the right).
3. **Playground Page (`/playground`) -> Direction C's Live Lokta Paper & Docked Keyboard** (giving typists a distraction-free, full-canvas Nepali writing sheet docked above the complete multi-layout Akshar keyboard, BS calendar, Preeti converter, and Sticker/Emoji drawer).

---

## 7. Short Visual Homepage (`/`) Blueprint (6 Focused Beats, Zero Slop)

Total page budget: **6 sections (including Hero and Footer)**, varied surface rhythm (`Canvas` -> `Subtle Band` -> `Canvas` -> `Elevated Workbench` -> `Subtle Band` -> `Canvas Footer`), `<= 80 words` of marketing prose per `900px` viewport scroll, zero eyebrows, zero 3-equal-icon-card grids, zero invented statistics.

### Beat 1 — Studio Hardware Stage Hero (`--surface-canvas`)
- **Heading (`h1`, `Mukta 700`, `lang="ne"`)**: `हाम्रो भाषा, हाम्रो अक्षर।`
- **Single-sentence lede**: `Type authentic Nepali and English right on this keyboard, or install Akshar on Android with zero network tracking.`
- **Actions**: Primary filled Crimson `Get Akshar` (`/download`) + quiet underlined link `Open full playground` (`/playground`).
- **Focal Stage**: `1060px` Akshar Studio Hardware Deck with top-rail 5-layout tabs (`Romanized`, `बकमान`, `वर्णमाला`, `ध्वन्यात्मक`, `English`), 4 real Snygg theme dots (`Parchment`, `Himalayan Night`, `Chandra-Surya`, `Dhaka Topi`), Copy/Clear, recessed live NFC typing screen (`नमस्ते! आज मौसम कस्तो छ? kathmandu|`), Smartbar (`२०८३ पुस १०` Patro chip, `Stickers` drawer toggle, ranked Kotlin/JS candidates), and full tactile key deck.

### Beat 2 — Six Authentic Layouts, One Muscle Memory (`--surface-subtle` band, 1px top/bottom hairlines)
- **Composition**: Asymmetric 2-column showcase (`minmax(0, 0.9fr) minmax(0, 1.1fr)`), **not** a 3-card feature grid.
- **Left**: Heading `Every way Nepal types, built from one Unicode core.` + concise explanation that traditional typists (`बकमान` and `प्रीति` half-shift), phonetic learners (`ध्वन्यात्मक`), school learners (`वर्णमाला`), and everyday chatters (`Romanized` + `English`) all emit clean logical-order NFC Devanagari. Quiet link: `Explore keyboard layouts` (`/keyboard`).
- **Right**: Interactive mini key-row & real physical-device Android screenshot switcher (`akshar-bakaman.jpg`, `akshar-romanized.jpg`, `akshar-alphabet.jpg` served as responsive `<picture>` AVIF/WebP with intrinsic `width="923" height="2000"` in a single minimal phone bezel — maximum 1 device frame on the page per Hallmark Gate 47b).

### Beat 3 — Nepali Stickers, Art-Text & Bikram Sambat Tools (`--surface-canvas`)
- **Composition**: Horizontal tactile gallery strip (`4` distinct visual artifacts on flat `--surface-elevated` tiles with `1px` `--border-subtle`, zero nested cards):
  1. **Original Nepali Vector Characters** (`Apache-2.0` SVG paths from `akshar_sticker_*.xml`).
  2. **Momo Couple 2-Frame Loop** (honoring `prefers-reduced-motion: reduce` + explicit in-tile pause toggle).
  3. **Live Nepali Art-Text Greeting Switcher** (`नमस्ते`, `शुभकामना`, `चिया खाऔँ`, `धेरै राम्रो` rendered in subsetted OFL-1.1 `Kalam` / `Rozha One` / `Yatra One` across Akshar palettes).
  4. **Bikram Sambat Patro & Nepali CLDR Emoji Search** (live `२०८३` date conversion preview + Nepali search query `चिया` / `मम` / `नमस्ते`).

### Beat 4 — Honest Romanized Engine Proof (`--surface-canvas` with single `--surface-elevated` comparison table)
- **Heading**: `Built for real Nepali spelling, not naive letter swaps.`
- **Interactive Single-Row Proof**: Pre-loaded interactive comparison chips using real verified words from Doc 03 §6.1 (`bato` -> `बाटो`, `himal` -> `हिमाल`, `tarkari` -> `तरकारी`, `dashain` -> `दसैं`, `kathmandu` -> `काठमाडौं`, `pachas` -> `पचास / ५०`, `meeting` -> `meeting` code-switch preservation). Clicking any chip runs it live through the Kotlin/JS worker and shows ranked candidates + morphology breakdown.
- **Required Honesty Note (Doc 03 §7.5 & §9)**: Plain caption stating that the web demo runs Akshar's shared rule engine and `165,474`-word lexicon locally in the browser, while the Android app can additionally re-rank candidates on-device with a compact neural language model. Link: `Try full transliteration workbench` (`/transliteration`).

### Beat 5 — Open-Source & Community Language Lab Invite (`--surface-subtle` band)
- **Heading**: `Shaped in the open by Nepali speakers.`
- **Verified Provenance Only**: Pulls exact entry count (`165,474` verified lexicon entries across `33` documented sources) dynamically from `website/src/lib/lexiconFacts.json` (never hardcoded integers!). Explains in two crisp sentences how anyone can review Nepali words under `CC0-1.0` without an account, or sign in to donate reviewed speech prompts in Voice Lab.
- **Actions**: Outlined button `Contribute in Community Lab` (`/community`) + quiet link `Inspect datasets and licenses` (`/datasets`).

### Beat 6 — Edition Download Strip & Compact Bilingual Footer (`--surface-canvas`)
- **Download Strip**: Imports `CURRENT_RELEASE_TAG` dynamically from `website/src/lib/releases.ts` (`v0.9.0-alpha.1`). Clear 3-edition row (`Offline` with zero internet permission, `Offline Complete` with on-device Shrota Nepali voice, `Full` with optional online tools off by default) + server-rendered F-Droid SVG QR code + `Get Akshar` (`/download`).
- **Compact 4-Column Bilingual Footer (`100%` `en` + `ne` translated)**:
  - Column 1: Akshar vector keycap mark, tagline (`Your language. Your keyboard. Your privacy.` / `तपाईंको भाषा। तपाईंको किबोर्ड। तपाईंको गोपनीयता।`), Apache-2.0 & FlorisBoard attribution.
  - Column 2 (*Product* / *उत्पादन*): `Keyboard` (`/keyboard`), `Transliteration` (`/transliteration`), `Playground` (`/playground`), `Get Akshar` (`/download`), `Releases` (`/releases`).
  - Column 3 (*Community & Research* / *समुदाय र अनुसन्धान*): `Community Lab` (`/community`), `Voice Lab` (`/voice-lab`), `Datasets` (`/datasets`), `Benchmarks` (`/benchmarks`), `Contributors` (`/contributors`), `Developers` (`/developers`).
  - Column 4 (*About & Trust* / *विश्वास र नीति*): `About` (`/about`), `Vision` (`/vision`), `Roadmap` (`/roadmap`), `Support` (`/support`), `Privacy Policy` (`/privacy`), `Terms` (`/terms`), `Licenses` (`/licenses`), `Security` (`/security`).

---

## 8. Engineering Handoff Checklist for Phase 3 Implementation

- [ ] **Self-hosted WOFF2 fonts** placed in `website/static/fonts/` (`Noto Sans Devanagari` + `Mukta`, plus lazy-loaded Art-Text WOFF2 subsets) with `@font-face` in `website/src/app.css` and `OFL-1.1` texts linked on `/licenses`.
- [ ] **Official vector logo** copied from `.github/akshar-logo.svg` to `website/static/akshar-logo.svg` and vector-path `favicon.svg` updated (replacing `<text>अ</text>` so systems without Devanagari fonts render the favicon crisply); dedicated absolute-URL `og:image` (`https://projectakshar.org/og-image.png`) configured.
- [ ] **SSR pre-paint `data-theme` and `lang`** injected on `<html>` via `hooks.server.ts` `transformPageChunk` reading `akshar_theme` and `akshar_lang` cookies.
- [ ] **Generated layout & Snygg theme JSON** built directly from `app/src/main/assets/ime/` (zero hand-copied layouts); `U+25CC` rendered in a single unbroken string with combining marks and asserted absent from committed text.
- [ ] **Privacy import-graph Vitest gate** (Doc 04 §2.1) asserting keyboard, transliteration, playground, and engine modules never import `$lib/client/api.ts` or invoke `fetch`/`XMLHttpRequest`/`sendBeacon`/`WebSocket`.
- [ ] **Monorepo CI gates verified**: `npm run check`, `npm test`, `npm run build`, `python3 tools/provenance/sync.py --check`, `python3 scripts/wiki/validate.py`, `python3 tools/sbom/test_sbom.py`, and `bash scripts/ci/smoke-web.sh`.
