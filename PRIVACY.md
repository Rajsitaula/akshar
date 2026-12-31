# Privacy Policy - Akshar (अक्षर) Ecosystem

**Effective Date:** December 19, 2026 *(Android Alpha & Ecosystem Foundation)*  
**Last Updated:** December 26, 2026 *(`v0.9.0-alpha.2`: Offline Complete adds Android on-device English voice typing alongside Shrota Nepali, Preeti Half-Shift layout, typing performance, M3 Expressive UI)*  
**Tagline:** *Your language. Your keyboard. Your privacy.*

This document truthfully describes how **Akshar (अक्षर)** - covering **Akshar Keyboard**, **Akshar Engine**, **Akshar Corpus**, **Akshar Lab & Website**, **Akshar Benchmark**, and **Akshar SDK** - handles data in the actual codebase today, as well as the non-negotiable privacy boundaries governing optional features.

---

## 1. Non-Negotiable Privacy Commitments

Akshar treats keyboard software as security-sensitive infrastructure. Akshar **never** silently collects, logs, or uploads:

- Keystrokes or typed sentences
- Passwords, PINs, OTPs, or financial credentials
- Clipboard contents or clipboard history
- Personal dictionary entries or rejection-learning state
- Private messages, contact lists, or sensitive input-field contents
- Advertising identifiers, analytics telemetry, or background usage profiling

Akshar requires **no mandatory accounts**, displays **zero advertisements**, sends **zero promotional notifications**, and **never sells, rents, or shares user data**.

---

## 2. Actual Android Permissions by Edition

Verified directly from [`app/src/main/AndroidManifest.xml`](app/src/main/AndroidManifest.xml) [`app/src/voice/AndroidManifest.xml`](app/src/voice/AndroidManifest.xml) and [`app/src/full/AndroidManifest.xml`](app/src/full/AndroidManifest.xml):

| Permission | Strict Offline Edition (`offline`) | Offline Complete Edition (`voice`) | Full Edition (`full`) | Purpose |
| :--- | :--- | :--- | :--- | :--- |
| `android.permission.INTERNET` | **ABSENT (CI-verified)** | **ABSENT (CI-verified)** | **ABSENT today** *(reserved strictly for future opt-in connected features)* | No edition declares it, so no edition can open a network connection. All typing features run on the device in all three editions. |
| `android.permission.RECORD_AUDIO` | **ABSENT (CI-verified)** | Declared *(opt-in runtime prompt; on-device recognition only)* | Declared *(opt-in runtime prompt)* | Used exclusively for Voice Typing, from the moment the user taps the microphone key until dictation stops; never used in background or in password, PIN, OTP, or payment fields. The setup wizard may ask for it once and can be skipped. |
| `android.permission.VIBRATE` | Declared | Declared | Declared | Optional keypress haptic feedback. |
| `android.permission.POST_NOTIFICATIONS` | Declared | Declared | Declared | Optional crash alert notification (Android 13+). |
| `android.permission.CAMERA` | **ABSENT** | **ABSENT** | **ABSENT** | Not requested. |

---

## 3. Data Stored Locally on Your Device

All keyboard data remains strictly inside Android's private application sandbox:

1. **Preferences (`JetPref` DataStore):** Layouts, theme, height, haptics, autocorrection toggle, and toolbar order.
2. **Clipboard History (Optional, Local Room DB):**
   - Can be disabled or cleared anytime in **Settings → Clipboard**.
   - **Hardened sensitive-field suppression:** Clipboard persistence, media URI cloning, and smartbar clipboard suggestions are automatically suppressed in Incognito Mode, `IME_FLAG_NO_PERSONALIZED_LEARNING`, password/PIN fields (`PASSWORD`, `VISIBLE_PASSWORD`, `WEB_PASSWORD`), and whenever clips carry `EXTRA_IS_SENSITIVE` (API 26–32 compatibility & API 33+).
   - Never uploaded to any server and excluded from Android backups.
3. **Personal Dictionary & On-Device Learning (Local Room DB + RAM Overlay + Local File of Your Choices):**
   - Words and text-expansion shortcuts you explicitly add remain strictly local on your device.
   - **Excluded from Android cloud backup and device-to-device transfer** in both [`res/xml/backup_rules.xml`](app/src/main/res/xml/backup_rules.xml) and [`res/xml/data_extraction_rules.xml`](app/src/main/res/xml/data_extraction_rules.xml) using strict allowlist rules (explicit local export remains available in Settings).
   - **Incognito and sensitive-field privacy gate:** Personal dictionary words, shortcuts, and session overlay data are suppressed from suggestions, spell-checking, and swipe typing in password/PIN fields (including numeric PIN), effective Incognito sessions, and fields carrying OTP, PIN, or payment hints, while static transliteration and bundled dictionaries keep working.
   - **No learning in private or structured fields:** Session state (word usage, bigrams, explicit Romanized candidate picks and verbatim preferences, rejections, and suggestion blocks) is learned in ordinary text fields only, and learning is disabled in password/PIN fields, Incognito sessions, OTP/PIN/password/payment fields, email/URI/number/phone/datetime/raw editors, and whenever an app sets `IME_FLAG_NO_PERSONALIZED_LEARNING` (even if Incognito mode is set to Forced Off). Words that look like codes, numbers, emails, web addresses, or passwords are never kept in word usage, next-word, rejection, or Romanized pick records, even in ordinary text fields.
   - **Your explicit choices are kept on this device across restarts:** When you pick a candidate for a Romanized word yourself (a tap in the suggestion row, including the typed English word), undo a correction, or remove a suggestion, that choice is saved so the keyboard still follows it after a restart: about three consistent picks of the same candidate put it first, also for Space, and later picks of another candidate reverse it. The choices are stored in one app-private file (`no_backup/personalization/learned-v1.tsv`) that is never included in Android backup or device transfer and never leaves the device. How often you type which words, word pairs, sentences, keystrokes and clipboard text are never written to it; those counts stay in memory and are gone when the keyboard process ends. Nothing is recorded, and so nothing is saved, in password/PIN fields, Incognito sessions, no-learning fields and the other private or structured fields listed above. **Remember my word choices** in the dictionary settings (on by default) can be switched off: from then on nothing more is written or read, and new choices are forgotten when the keyboard process ends. **Clear learned typing data** in the dictionary settings deletes the file and every learned choice (suggestions you removed stay removed, and are kept in a new file while saving is on); uninstalling the app deletes everything. Removing a suggestion or deleting a word from your personal dictionary also forgets the choices that pointed at it.
   - **Emoji history:** Recently used and pinned emoji are saved with your keyboard settings, so they are included in Android backup like your other settings. They are not updated in private or sensitive fields.
   - **Emoji Studio history:** The blends you sent recently and the blends you starred are saved the same way, as the names of the two emoji and the style, not as pictures. Nothing is recorded in password, PIN, sensitive, and Incognito fields or while the emoji history is switched off. A sent sticker is drawn on the device and kept in the app's private cache (at most 40 files); no blend is fetched from anywhere.
4. **On-Device Neural Transliteration (all editions):** Romanized Nepali suggestions are ranked with a small model (TransliterationLM by Nikit Hamal, MIT) that is part of the app and runs on your device through ONNX Runtime. It is given the Romanized letters of the word being typed and nothing else, has fixed weights and learns nothing, never uses the network (no edition has the `INTERNET` permission), and stores nothing you type. It runs in Incognito and no-learning fields without remembering anything, and never in password fields. What it worked out for a field is dropped from memory when you leave the field or hide the keyboard. You can switch it off in **Settings → Typing → Neural transliteration**; the keyboard then uses its rule-based engine alone, as it also does by itself if the model cannot be loaded on a device.
5. **Offline Handwriting & Nepali Utilities:** Pure-Kotlin stroke recognition, Bikram Sambat calendar, snippets, numeral conversion, and Preeti↔Unicode conversion run 100% on-device. Preeti/numeral converters never read sensitive clipboard items.
6. **Emoji History & Imported Themes (`.flex`):** Stored locally; archive imports enforce strict Zip-Slip and Zip-Bomb limits.
7. **Smart Phrases (Local File, Excluded from Backups):** Saved Smart Phrases and their shortcuts are kept in a single app-private JSON file inside Android's `no_backup` directory (`no_backup/smart_phrases/phrases-v1.json`) so they are excluded from Android cloud backups and device-to-device transfers. Phrases are added only when you explicitly save them, never collected or logged automatically, never suggested in password, sensitive, or Incognito fields, and the add/edit form sets `IME_FLAG_NO_PERSONALIZED_LEARNING` so nothing typed there is learned. You can delete any phrase anytime with the **X** button in the Smart Phrase panel (or from the long-press menu on its suggestion), or delete all saved phrases by clearing app storage or uninstalling Akshar.

---

## 4. The Three Editions (Strict Offline, Offline Complete, Full) & Optional Connected Features

Akshar is built in three editions from the same source code. The middle one, **Offline Complete**, was called *Offline Voice* during development; its Gradle flavor is still named `voice`.

- **Strict Offline Edition (`offline`):** Never declares `INTERNET` or `RECORD_AUDIO` (enforced by GitHub Actions CI). It has no voice typing: no speech model is in the app and the microphone cannot be opened. From `v0.9.0-alpha.1` it does contain an inference runtime (ONNX Runtime) and the transliteration model described in section 3, used only to turn Romanized typing into Devanagari on the device, and Emoji Studio. Receives updated dictionaries strictly through app releases or explicit local user imports - never via automatic network requests. This is the edition in Akshar's self-hosted F-Droid repository.
- **Offline Complete Edition (`voice`):** Everything in the Strict Offline Edition plus on-device Nepali and English voice typing (experimental). Declares `RECORD_AUDIO` and never `INTERNET` (enforced by GitHub Actions CI). On all Nepali layouts (including Romanized Nepali), speech is recognized on your phone by the bundled Shrota ASR model (by Nikit Hamal); audio stays in memory for the sentence being spoken, is never written to storage, and cannot leave the device. On English layouts, Akshar uses Android's built-in on-device speech recognizer (`SpeechRecognizer.createOnDeviceSpeechRecognizer`, Android 12+ with offline English installed), and declares Android 11+ `<queries>` visibility for `android.speech.RecognitionService` solely for that on-device recognizer. Offline Complete **never** silently falls back to cloud speech recognition: if Android's offline English recognition is unavailable on your device, Akshar shows how to enable or install it and lets you dictate in Nepali instead. Voice typing is refused in password, PIN, OTP, and payment fields. This is the edition built for Google Play from `v0.9.0-alpha.1` on; Google Play builds up to `v0.8.0-alpha.1` were the Strict Offline Edition.
- **Full Edition (`full`):** Core typing intelligence, the bundled Nepali & English dictionaries, handwriting, clipboard, text editing, and Nepali utilities still run **100% offline**. Optional connected features require explicit user activation:
  - **Voice Typing (`ne-NP` / `en-US`):** Requests `RECORD_AUDIO` only after displaying a clear privacy notice and only captures audio after the user taps the microphone key. A permission grant never opens the microphone, wherever it is given: after you allow it from the voice panel, the panel comes back ready and listening starts when you tap Speak. Capture stops immediately on password, PIN, OTP, and payment fields, on a field change, when the keyboard is hidden or the screen turns off, and on panel dismissal, and never happens in the background. The engine follows the keyboard layout: Nepali layouts use the on-device Shrota engine unless you pick Android speech yourself, English layouts use Android speech, and Akshar never moves from an on-device engine to one that may go online without telling you:
    - **On-device (experimental, default for Nepali):** Speech is recognized on your phone by the Shrota ASR model (by Nikit Hamal), which is included in the Offline Complete and Full Edition apps. Audio stays in memory only for the sentence being spoken, is never written to storage, and never leaves the device. No edition has the `INTERNET` permission, so Akshar itself cannot upload audio or text. Recognized text is not logged and is not used for learning.
    - **Android speech (on-device English in Offline Complete & Full; consented fallback in Full only):** Audio is routed to your device's `SpeechRecognizer` service. English dictation uses Android's on-device recognizer first (Android 12 and newer), which recognizes speech on the phone. In the **Full Edition only**, where the on-device recognizer is missing or has no model for the language, the device's default speech service is offered as an option; it is asked to prefer offline recognition, but its provider may send audio to its servers under its own policy. Before the first use of that service Akshar shows a one-time notice saying so, and starts it only after you tap **Continue**. The choice is remembered on the device.
  - **Future Optional Dictionary Updates (Full Edition only):** Will require explicit user approval and SHA-256 package integrity verification before installation.

---

## 5. Ethical Community Contributions (Akshar Lab & Future Keyboard Prompts)

### Public Website Contributions (`website/` - Akshar Lab)
Voluntary linguistic submissions (Romanized pairs, dictionary entries, sentences, verification votes) submitted on the Akshar website are:
- **Explicitly user-initiated** with an informed consent checkbox explaining public `CC0-1.0` redistribution in **Akshar Corpus**;
- **Screened by automated PII filters** rejecting emails, phone numbers, card numbers, and obvious secrets before persistence;
- **Protected against abuse** via Cloudflare Turnstile and sliding-window rate limiting;
- **Moderated by humans** (`pending → verified / rejected / disputed`) before ever entering Akshar Corpus.

### Future In-Keyboard Contribution Rule (Full Edition Only)
Akshar will **never** implement background keyboard telemetry for linguistic data collection. If a future Full-edition build offers an optional user-triggered button to contribute a missing word or transliteration to Akshar Lab, it must enforce all six gates before any transmission:

1. Show the **exact text** that would be submitted.
2. Allow the user to **edit or remove** any information.
3. Explain clearly how the contribution will be used publicly under **Akshar Corpus**.
4. Obtain **explicit user consent** for that submission.
5. **Block submissions** from password, PIN, Incognito, or sensitive input fields.
6. Run **PII detection and human moderation** prior to inclusion.

### Optional Google Play Closed Testing Signup (`forms.gle/YvtEwjhJ9dVjb53t5`)
Participating in Google Play Closed Testing is **completely optional** - direct signed GitHub Release APKs require zero account, zero email, and zero form submission. If you choose to join Google Play Closed Testing:
- The external registration form is hosted on Google Forms (`https://forms.gle/YvtEwjhJ9dVjb53t5`) and collects your details solely so the maintainer can add your Google Play email address to Google Play Console's Closed Testing allowlist for `org.projectakshar.keyboard` (the Offline Complete Edition from `v0.9.0-alpha.1` on; the Strict Offline Edition up to `v0.8.0-alpha.1`).
- Your submitted email address is **never sold, shared with third parties, or used for marketing**, and the offline Akshar Keyboard app itself never reads or accesses your Google account or email.
- Google Play delivery is governed by Google's platform terms and privacy policy.

---

## 6. Crash Logs & Your Controls

Local crash dialogs let **you** inspect technical stack traces before deciding whether to copy or share them - nothing is uploaded automatically. You can clear clipboard history, personal dictionary entries, emoji history, or all app data at any time via **Settings** or Android App Storage.

Questions or privacy reports may be filed privately via [GitHub Security Advisories](https://github.com/Rajsitaula/akshar/security/advisories/new).
