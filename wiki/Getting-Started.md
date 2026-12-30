🌐 **Language:** **English** | [नेपाली](Getting-Started-ne)

# Getting Started with Akshar (अक्षर)

This guide walks you through enabling Akshar Keyboard on Android, switching smoothly between Nepali and English typing modes, and customizing your first-day experience.

> [!NOTE]
> Haven't installed the APK yet? Start with **[Installation](Installation)** to choose between the **Strict Offline Edition**, the **Offline Complete Edition** and the **Full Edition**.

---

## Step 1: Enable & Select Akshar Keyboard

After installing `org.projectakshar.keyboard.debug`:

1. Open the **Akshar (अक्षर)** app from your Android launcher.
2. Follow the built-in setup wizard:
   - Tap **Enable in System Settings** → toggle **Akshar Debug** on.
   - Android displays its standard system warning for all third-party keyboards (*"This input method may be able to collect all the text you type..."*). Android shows this message for every non-system keyboard regardless of permissions. In Akshar's **Strict Offline Edition**, the app has **zero `INTERNET` permission** - see **[Offline & Privacy](Offline-Privacy)** to verify this yourself.
   - Tap **Select Input Method** → choose **Akshar Debug**.
   - Choose your preferred Nepali & English layouts in the **Choose your layouts** step, then review the interactive **Akshar Quick Guide** (with a live typing box) showing the Flag switcher, long-press Enter (`Shift+Enter`), `▸|◂` ZWJ/ZWNJ joiner, Bikram Sambat date & converter, pre-formatted snippets, offline emoji search, and toolbar shortcuts. You can reopen this guide anytime from **Settings Home -> Quick Guide & Shortcuts**.
   - *(Android 13+ optional)* You may skip notification permission if you don't want local crash alert notifications; typing does not require it.

### Manual Path (If You Prefer Android Settings)
- Open **Android Settings → System → Languages & input → On-screen keyboard → Manage on-screen keyboards** (on Samsung OneUI: **Settings → General management → Keyboard list and default**).
- Enable **Akshar Debug** and select it as your active keyboard.

---

## Step 2: Meet Your Built-In Layouts

<p align="center">
  <img src="https://raw.githubusercontent.com/Rajsitaula/akshar/main/docs/assets/screenshots/akshar-layouts-strip.png" alt="Akshar Built-In Nepali Layouts: Bakaman, Romanized, and Alphabet" width="100%">
</p>

On first launch, Akshar enables four default subtypes (`AksharDefaultSubtypes.ALL`), plus two additional Nepali presets you can toggle with visual previews inside **Settings -> Languages & Layouts**:

| Flag Badge | Default Spacebar | Layout | Default? | Best For |
| :---: | :--- | :--- | :---: | :--- |
| **`🇳🇵`** | `अक्षर` *(subtle)* | **Traditional Nepali Bakaman** | Enabled | Experienced Nepali typists, journalists, and Preeti/MPP desktop typists ([Bakaman Keyboard](Bakaman-Keyboard)) |
| **`🇺🇸→🇳🇵`** | `अक्षर` *(subtle)* | **Romanized Nepali** | Enabled | Typing Nepali phonetically with English letters (`namaste` -> `नमस्ते`) with natural English mixing ([Romanized Nepali](Romanized-Nepali)) |
| **`🇳🇵अ`** | `अक्षर` *(subtle)* | **Direct Nepali Alphabet** | Enabled | Learners and casual typists who prefer direct क-ह / अ-औ letters ([Keyboard Layouts](Keyboard-Layouts)) |
| **`🇺🇸`** | `AKSHAR` *(subtle)* | **English QWERTY** | Enabled | Standard English typing with offline completions and next-word predictions |
| **`🇳🇵य`** | `अक्षर` *(subtle)* | **Nepali - Unicode Phonetic** | Opt-in preset | Typists familiar with the 30-key MPP mobile direct Unicode grid (`ट ◌ौ ◌े र त य`) ([Keyboard Layouts](Keyboard-Layouts)) |
| **`🇳🇵प`** | `अक्षर` *(subtle)* | **Bakaman Preeti Half-Shift** | Opt-in preset | Bakaman typists who prefer 11 Preeti half-consonants on Shift ([Bakaman Keyboard](Bakaman-Keyboard)) |

> [!TIP]
> **Visual Layout Previews:** Open **Akshar -> Settings -> Languages & Layouts** to preview and toggle any combination of Nepali and English layouts without guessing.

---

## Step 3: Switch Modes with the Flag Language Switch

Akshar places a clear **Flag Language Switch** button (`🇳🇵`, `🇳🇵प`, `🇺🇸→🇳🇵`, `🇳🇵य`, `🇳🇵अ`, `🇺🇸`) on the **Smartbar right next to the Voice Input mic** - freeing up the bottom row for a wider, easier-to-tap Spacebar showing only a whisper-subtle **`अक्षर`** / **`AKSHAR`** brand watermark (customizable in **Settings -> Keyboard -> Space bar display mode**):

- **Single tap on the Flag button:** Cycles to your next configured Akshar layout.
- **Long-press the Flag button:** Opens the **Akshar Subtype Picker** listing each configured mode with its flag badge, full name, and a **Manage / Add layouts** shortcut to toggle layouts anytime:
  - `🇳🇵 नेपाली - बकमान (Traditional Bakaman)`
  - `🇳🇵प नेपाली - प्रीति/बकमान (Preeti Half-Shift)` *(when enabled)*
  - `🇳🇵य नेपाली - युनिकोड ध्वन्यात्मक (Unicode Phonetic)` *(when enabled)*
  - `🇺🇸→🇳🇵 नेपाली - Romanized (English → Nepali)`
  - `🇳🇵अ नेपाली - वर्णमाला (Direct Alphabet)`
  - `🇺🇸 English (United States)`
- **Long-press the Spacebar:** Opens the **Android System Keyboard Picker** so you can jump to Gboard, FlorisBoard, or any other installed Android keyboard in one gesture.

---

## Step 4: Everyday Typing Tips

### Typing in Romanized Nepali (`🇺🇸→🇳🇵`)
- Type Nepali words the way you naturally spell them in chat - e.g., `chha`, `cha`, or `xa` for `छ`; `hunchha`, `huncha`, or `hunxa` for `हुन्छ`; `ramro` or `raamro` for `राम्रो`.
- Press **Space** to accept the top suggestion, or tap any candidate in the suggestion strip.
- **Mix English freely:** Common English words (`office`, `meeting`, `email`, `wifi`) stay in English automatically, and your verbatim Latin spelling is always kept as a 1-tap candidate.
- **Undo an auto-commit in 1 tap:** If pressing Space auto-committed the wrong word, press **Backspace immediately** once to revert it cleanly to what you originally typed.

### Typing in Traditional Bakaman (`🇳🇵`)
- The home row follows exact MPP/LTK Bakaman order: **`ब क म ा न ज व प ि स ु`**.
- Tap **`्` (halanta)** directly on the bottom row to form conjuncts (`क + ् + ष → क्ष`, `प + ् + र → प्र`), or use single-tap conjunct keys (`त्र`, `ज्ञ`, `द्ध`, and shifted `क्ष`, `श्र`, `द्य`, `द्व`).
- **Per-step Devanagari Backspace:** Pressing Backspace peels off one matra, virama, or consonant at a time (e.g., `कि` → `क`) without erasing the entire syllable, while keeping emoji sequences intact.
- **Suggestions stay non-intrusive:** Bakaman defaults to **suggestions only** (no aggressive auto-replacement of valid Nepali words or proper nouns).

### Insert Today's Date While Typing
Type `today` or `date` for the Gregorian date, or `मिति`, `आज`, `गते` (in Romanized Nepali `miti`, `aaja`, `gate`) for the Bikram Sambat date, then tap a format in the suggestion bar.

### Quick Access to Nepali Productivity Tools
Open the Smartbar quick-actions tray to access:
- **Nepali Utilities Panel:** Bikram Sambat (`1970–2100 BS`) month calendar with AD dates (tap a day to insert it; a home screen **Nepali date** widget shows today's date too), categorized Nepali snippets, `१२३ ↔ 123` numeral converter, and clean-room **Preeti ↔ Unicode** converter.
- **Text Editing Panel:** 4×4 cursor/selection/copy/cut/paste/undo/redo panel with **Devanagari akshara-aware** left/right movement.
- **Offline Handwriting Panel *(Experimental)*:** Draw Nepali or English characters directly on-device with zero network calls.
- **Voice Typing *(Offline Complete and Full Editions; experimental)*:** Dictate in Nepali with recognition on the phone itself (bundled Shrota model). The Full Edition can also dictate English, and Nepali if you choose it, through the Android speech service. The microphone opens only after your tap, and voice typing is automatically blocked in password fields.

---

## Step 5: Personalize Appearance & Preferences

Open the **Akshar** companion app to customize:
- **Themes (`Snygg v2`):** Choose from 4 original Akshar themes - **Akshar Parchment (Day)**, **Akshar Himalayan (Night)**, **Akshar Rhododendron (Day)**, and **Akshar AMOLED (Night)** - plus 6 upstream FlorisBoard themes.
- **App Language:** Switch the companion app UI between **English** and **नेपाली** (`values-ne`, 1,015+ localized strings).
- **Keyboard Height & Window Modes:** Use standard full-width, one-handed compact (left/right), or freely resizable floating mode.
- **Personal Dictionary & Shortcuts:** Add custom Nepali/English names or text-expansion shortcuts in **Settings → Dictionary → Personal dictionary** (stored 100% locally and excluded from Android cloud backups).

---

## Next Steps

- Learn every layout in detail: **[Keyboard Layouts](Keyboard-Layouts)**
- Master phonetic transliteration & code-switching: **[Romanized Nepali](Romanized-Nepali)**
- View the complete 47-key desktop & 4-row mobile map: **[Bakaman Keyboard](Bakaman-Keyboard)**
- Review all privacy protections: **[Offline & Privacy](Offline-Privacy)**
- Hit an issue on Xiaomi, Samsung, or another device? Check **[Troubleshooting](Troubleshooting)** and **[FAQ](FAQ)**
