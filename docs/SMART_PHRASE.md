# Smart Phrase (स्मार्ट वाक्यांश)

Smart Phrase lets you save any frequently used text with a Nepali shortcut, a Roman shortcut, or both, and expand it on demand from any keyboard layout, completely offline.

## How It Works

- **Save any text:** Full sentences, addresses, signatures, multiline replies, punctuation, emoji, and mixed Nepali/English text are preserved verbatim.
- **Nepali and Roman shortcuts:** Give a phrase a Nepali shortcut (e.g., `मसछ`), a Roman shortcut (e.g., `ias`), or both. Shortcuts are matched case-insensitively for Roman input and NFC-normalised (ignoring joiners) for Nepali. Duplicate shortcuts are prevented and identify the phrase that already owns the shortcut.
- **Explicit tap only:** Typing a saved shortcut shows the phrase first in the suggestion bar with a lightning mark (`⚡`). Tapping the suggestion replaces only the typed shortcut with the exact saved text (without inserting `⚡`). Space, Enter, and punctuation never auto-expand a Smart Phrase, and ordinary typing, transliteration, learning, autocorrect, and swipe typing stay unaffected.
- **Long-press suggestion actions:** Long-pressing a Smart Phrase suggestion opens an inline bar with **Edit Smart Phrase** and **Delete Smart Phrase** (with Undo).

## Smartbar, Panel, and Selection Toolbar

- **Nine-control Smartbar:** `Collapse | Calendar | Sticker | Options | Clipboard | Smart Phrase ⚡ | Keyboard Settings | Voice | Language Flag`. All nine controls share equal slots and stay reachable down to 320 dp screens. Default alpha.5 and alpha.6 bars upgrade cleanly; customised bars keep their order with Smart Phrase added right after Clipboard.
- **Smart Phrase panel:** Tap the `⚡` icon on the Smartbar to browse saved phrases with their shortcut chips, tap any phrase to insert it and return to typing, add (`+`), edit, delete (`X`) with Undo, or search using the in-panel keypad (Roman queries also search their Nepali transliteration off the main thread).
- **Add / edit form:** Opens in a small translucent bottom sheet (`SmartPhraseEditorActivity`, not exported, excluded from recents, own task affinity) so you can type with the keyboard as in any app. All editor fields set `IME_FLAG_NO_PERSONALIZED_LEARNING`, and the Roman shortcut field stays literal Latin on every layout without transliterating on Save, Enter, or focus change.
- **Selection toolbar:** Selecting text offers `Sticker | Style | ⚡ Smart Phrase | Convert`. Tapping **Smart Phrase** opens the form pre-filled with the exact selected text without modifying the editor. Offline translation remains in the Nepali Utilities panel.

## On the Website

The web keyboard has the same `⚡` button, panel and suggestions with the same shortcut rules. Its phrases are separate from the app's: they are kept in the browser's local storage and are never sent to a server. There is no selection toolbar; a new phrase can take over the selected or typed text instead.

## Privacy and Storage

- **Offline in all editions:** Available in Strict Offline, Offline Complete, and Full editions with zero new permissions and zero network calls.
- **Excluded from backups:** Phrases are stored locally in `no_backup/smart_phrases/phrases-v1.json` (`Context.noBackupFilesDir`), so Android cloud backups and device-to-device transfers do not copy them.
- **Fast and private:** Typing reads an immutable in-memory hash index (no disk I/O per keystroke). Suggestions are suppressed in password, sensitive, non-text, and Incognito fields and where an app asks keyboards not to learn; email and web address fields do offer them, and phrase contents are never logged.
- **Deletion:** Remove any phrase with **X** in the Smart Phrase panel or from the long-press menu on its suggestion, or wipe all phrases via Android App Storage or uninstalling Akshar.
