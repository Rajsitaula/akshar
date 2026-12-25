# Troubleshooting Akshar Keyboard

This guide covers common installation, layout, voice typing, privacy, and Android OEM quirks - grounded in Akshar's actual Android architecture and [`docs/COMPATIBILITY.md`](https://github.com/Rajsitaula/akshar/blob/main/docs/COMPATIBILITY.md).

---

## 1. Installation & Upgrade Issues

### "App not installed" or Package Signature Conflict
- **Cause:** Switching between a locally compiled debug APK and a GitHub Release debug APK (both share `org.projectakshar.keyboard.debug` but use different debug signing keys), or a corrupted download.
- **Fix:**
  1. Verify your download against `SHA256SUMS.txt` (see **[Installation](Installation)**).
  2. Uninstall the previous `org.projectakshar.keyboard.debug` build (export your personal dictionary first if needed in **Settings → Dictionary**).
  3. Install the newly downloaded APK cleanly.

### Android Blocks Installing the APK ("Unknown Apps")
- **Fix:** Allow **Install unknown apps** temporarily for your browser or file manager when prompted by Android, install Akshar, and optionally toggle **Install unknown apps** back off afterward.

---

## 2. Switching Keyboards & Layouts

### I Can't Find How to Switch Back to Gboard / Another Keyboard
- **Long-press the Spacebar** to open the **Android System Keyboard Picker** (`SHOW_INPUT_METHOD_PICKER`).
- **Tapping vs. Long-Pressing the Flag Key (`🇳🇵`, `🇺🇸→🇳🇵`, `🇳🇵य`, `🇳🇵अ`, `🇺🇸`):**
  - **Single tap** cycles through your Akshar layouts.
  - **Long-press** opens the **Akshar Subtype Picker** (showing all Akshar modes).
- **Android System Fallback:** You can also tap Android's small keyboard icon in the bottom-right navigation bar (when enabled by your device) or switch via **Android Settings → System → Languages & input**.

### Traditional Bakaman Is Missing Preeti Half-Consonants on Shift
- **Cause:** The default `nepali_bakaman` layout uses canonical **MPP/LTK Traditional** shifted conjuncts (`ङ्क, ङ्ग, द्द, द्य...`).
- **Fix:** Open **Akshar Settings → Typing → Subtypes** and add **`🇳🇵 नेपाली - प्रीति/बकमान (Preeti Half-Shift)`** (`nepali_bakaman_preeti`). See **[Bakaman Keyboard](Bakaman-Keyboard)**.

---

## 3. Romanized Transliteration & Autocorrection Issues

### Romanized Mode Converted an English Word or Name I Wanted to Keep
- **Immediate 1-Tap Fix:** Press **Backspace immediately once** right after Space auto-committed the word - Akshar reverts cleanly to your original Latin input (`tryRevertLastCommittedCandidate`) and records a local rejection so it stops repeating that unwanted auto-conversion (disabled in Incognito mode).
- **Always Available:** Tap the verbatim Latin chip directly in the suggestion strip before pressing Space.
- **Permanent Personal Word:** Add frequently used names or local terms to **Akshar Settings → Dictionary → Personal dictionary**.

### Autocorrection Feels Too Active (or Off)
- Open **Akshar Settings → Typing → Autocorrect** to toggle `prefs.correction.autoCorrect`. Note that Traditional Bakaman (`NepaliDevanagariProvider`) intentionally stays **suggestions-only** by default to protect deliberate Nepali typing and proper nouns.

---

## 4. Voice Typing Issues

### Voice Typing Says "Strict Offline Edition"
- **Cause:** You installed the **Strict Offline Edition (`offline`)**, which is CI-verified to have **zero `RECORD_AUDIO`** and **zero `INTERNET`** permissions.
- **Fix:** Either use the **system voice IME handoff** button shown in the panel, or switch to the **Offline Complete Edition** APK (on-device Nepali voice typing) or the **Full Edition (`full`)** APK (which also offers voice typing through the Android speech service) if you want built-in voice typing.

### Voice Typing Stops or Refuses to Start in a Password / PIN Field
- **Expected Security Behavior:** Akshar intentionally blocks and cancels Voice Typing whenever focus enters a password or PIN input field (`PASSWORD`, `VISIBLE_PASSWORD`, `WEB_PASSWORD`).

### Voice Typing Fails to Recognize Nepali (`ne-NP`)
- For voice typing through Android speech, Akshar routes Full-Edition voice input to your device's installed Android `SpeechRecognizer` service (the on-device Nepali voice typing of the Offline Complete and Full Editions does not use it). Ensure your device has a speech recognition provider installed and enabled (with Nepali `ne-NP` speech support and internet connectivity if required by that speech service).

---

## 5. Clipboard & Personal Dictionary Issues

### Copied Text (OTP, Password, or Banking App Clip) Didn't Save to Clipboard History
- **Expected Privacy Behavior:** Akshar intentionally **suppresses** clipboard history persistence, media URI cloning, and smartbar clipboard suggestions whenever:
  - **Incognito Mode** is active;
  - The app requests `IME_FLAG_NO_PERSONALIZED_LEARNING`;
  - Focus is in a **password or PIN** field; or
  - The copied clip carries Android's **`EXTRA_IS_SENSITIVE`** flag (API 26–36).

### My Personal Dictionary Didn't Restore After Factory Reset
- **Expected Privacy Behavior:** Akshar explicitly excludes `floris_user_dictionary` from Android cloud backup and device-to-device transfer (`backup_rules.xml` and `data_extraction_rules.xml`) so personal words never silently leave your device. Use the explicit local export/import controls inside **Settings → Dictionary** before switching phones.

---

## 6. Android OEM-Specific Quirks

Devices popular in Nepal sometimes apply vendor-specific restrictions to third-party keyboards (documented in [`docs/COMPATIBILITY.md`](https://github.com/Rajsitaula/akshar/blob/main/docs/COMPATIBILITY.md)):

| Device / Skin | Common Symptom | What to Do |
| :--- | :--- | :--- |
| **Xiaomi MIUI / HyperOS** *(Redmi, POCO, Xiaomi)* | System forces Xiaomi's "Secure Keyboard" in password fields, or kills Akshar in the background. | MIUI's Secure Keyboard is a system security toggle (Akshar never tries to bypass it; you can configure it in MIUI **Additional settings → Languages & input → Secure keyboard** if you prefer). If Akshar resets to default after clearing RAM, set Battery Saver to **No restrictions** for Akshar Debug. |
| **Samsung OneUI** *(Galaxy A / M / S / Z)* | Keyboard stops appearing or spellchecker sleeps after idle time; extra space below keyboard. | Exclude Akshar from **Battery → Background usage limits → Deep sleeping apps**. Bottom chin padding respects OneUI's **"Show button to hide keyboard"** setting. |
| **Oppo / Realme / OnePlus** *(ColorOS / Realme UI / OxygenOS)* | System back gesture accidentally triggers while tapping outer keys (`ञ`, `ब`, `⌫`), or keyboard reloads frequently. | Adjust keyboard horizontal padding/height in **Akshar Settings → Keyboard**, or lower system edge-gesture sensitivity. |
| **Vivo FuntouchOS / OriginOS** | Custom system font slightly alters Devanagari matra alignment, or background restriction unloads IME. | Reset to default system font if third-party theme fonts clip Devanagari, and allow Akshar under system background/auto-start settings. |
| **De-Googled / LineageOS / AOSP** | Newer emojis appear missing in the emoji tray. | Expected fallback when no downloadable `EmojiCompat` font provider is installed: Akshar filters unsupported glyphs cleanly instead of displaying blank boxes (`□`). |

---

## 7. Devanagari Rendering, Conjuncts & Backspace

- **Eyelash-Ra (`र्‍` in `गर्‍यो`, `पर्‍यो`):** Use Shift+`ण` or long-press `र` on Bakaman, or long-press `r` on Romanized. Akshar emits standard Nepali `U+0930 U+094D U+200D`.
- **Backspace only deletes one matra (`कि` → `क`):** This is intentional! Akshar's `DevanagariDeletionEngine` peels one logical step per Backspace press instead of erasing the entire syllable.
- **App splits conjuncts or drops cursor position in a web browser / Flutter / React Native app:** Some Android `WebView`, Chromium, or cross-platform editors have `InputConnection` quirks. Please report the exact app name, Android version, and synthetic reproduction text so we can test and fix it.

---

## 8. How to Report a Bug Safely

If your issue isn't solved above, open a structured report via **[GitHub Issues](https://github.com/Rajsitaula/akshar/issues/new/choose)** and include:
1. Akshar version & edition (`offline` vs `full`, e.g., `v0.4.0-alpha.1-offline-debug`)
2. Device model, Android version, and OEM skin (e.g., Redmi Note / HyperOS, Android 14)
3. Active layout (`Bakaman`, `Preeti Half-Shift`, `Unicode Phonetic`, `Romanized`, `Direct Alphabet`, or `QWERTY`)
4. App where the issue happened and minimal steps to reproduce using **synthetic/dummy text only**

> [!WARNING]
> **Privacy Reminder:** Never attach screenshots, screen recordings, or logs containing passwords, OTPs, banking details, phone numbers, or private conversations. For security or privacy vulnerabilities, report privately via **[GitHub Security Advisories](https://github.com/Rajsitaula/akshar/security/advisories/new)**.
