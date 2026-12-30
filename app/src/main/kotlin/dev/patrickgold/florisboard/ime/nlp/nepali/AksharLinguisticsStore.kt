/*
 * Copyright (C) 2026 The Akshar Contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package dev.patrickgold.florisboard.ime.nlp.nepali

import android.content.Context
import dev.patrickgold.florisboard.ime.dictionary.DictionaryManager
import dev.patrickgold.florisboard.ime.dictionary.FREQUENCY_MAX
import dev.patrickgold.florisboard.ime.dictionary.FREQUENCY_MIN
import dev.patrickgold.florisboard.ime.dictionary.UserDictionaryEntry
import dev.patrickgold.florisboard.ime.nlp.personalization.PersonalizationStore
import dev.patrickgold.florisboard.ime.nlp.PersonalizationPrivacyGate
import dev.patrickgold.florisboard.ime.nlp.nepali.neural.NeuralPrimaryRows
import dev.patrickgold.florisboard.ime.nlp.nepali.neural.NeuralTransliterationController
import dev.patrickgold.florisboard.lib.FlorisLocale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.akshar.linguistics.AksharDictionaryLoader
import org.akshar.linguistics.DevanagariUnicodeComposer
import org.akshar.linguistics.EnglishWordEngine
import org.akshar.linguistics.NepaliAutocorrectEngine
import org.akshar.linguistics.NepaliCoreLexicon
import org.akshar.linguistics.NepaliWordPredictor
import org.akshar.linguistics.PersonalizationNormalizer
import org.akshar.linguistics.RomanizedNepaliTransliterator
import org.akshar.linguistics.TransliterationEnhancementConfig
import org.akshar.linguistics.UserLexiconOverlay
import org.florisboard.lib.android.readText
import kotlin.math.roundToInt

/**
 * Shared process-wide holder for Akshar's offline linguistic engines so the bundled Nepali
 * compact binary lexicon (`akshar_ne_v1.akd`, LibreOffice/MPP LGPL-2.1, with TSV fallback) and
 * 58,000-word English lexicon (SCOWL) are loaded once on [Dispatchers.IO] and shared cleanly
 * across Romanized Nepali, Devanagari (Bakaman/Unicode Phonetic/Alphabet), and English providers.
 *
 * Also bridges [DictionaryManager] (Room personal dictionary + Android System User Dictionary)
 * into the pure-Kotlin [UserLexiconOverlay] while keeping rejection learning and usage history
 * strictly disabled during private/incognito/password sessions. What the user chose on purpose in
 * ordinary fields (Romanized candidate picks, undone corrections, removed suggestions) is kept
 * across restarts by [PersonalizationStore], in a file that is never backed up; nothing reaches
 * that file from a private session, because nothing is recorded in one.
 */
object AksharLinguisticsStore {
    private const val NEPALI_LOCAL_BINARY_DICT_ASSET = "ime/dict/ne_NP/akshar_ne_local.akd"
    private const val NEPALI_BINARY_DICT_ASSET = "ime/dict/ne_NP/akshar_ne_v1.akd"
    private const val NEPALI_DICT_ASSET = "ime/dict/ne_NP/akshar_ne_v1.tsv"
    private const val NEPALI_ALIASES_ASSET = "ime/dict/ne_NP/akshar_ne_aliases_v1.tsv"
    private const val NEPALI_ROMAN_ASSET = "ime/dict/ne_NP/akshar_ne_roman_v1.tsv"
    private const val ENGLISH_DICT_ASSET = "ime/dict/en_US/akshar_en_v1.tsv"
    private const val NAMES_ASSET = "ime/dict/names/akshar_names_v1.txt"
    private const val MILLIS_PER_DAY = 86_400_000L

    /**
     * BCP-47 "undetermined" tag for Latin entries saved for "All languages". It must not read as
     * English: such words keep Romanized Nepali input Latin, as they did before cross-locale sync.
     */
    private const val ALL_LANGUAGES_LOCALE_TAG = "und"

    private val loadMutex = Mutex()
    private val syncLock = Any()

    @Volatile
    private var assetsLoaded: Boolean = false

    @Volatile
    var nepaliLexicon: NepaliCoreLexicon = NepaliCoreLexicon.default()
        private set

    @Volatile
    var englishEngine: EnglishWordEngine = EnglishWordEngine.builtIn()
        private set

    @Volatile
    var romanizedTransliterator: RomanizedNepaliTransliterator =
        RomanizedNepaliTransliterator(
            lexicon = nepaliLexicon,
            englishEngine = englishEngine,
            enhancementConfig = TransliterationEnhancementConfig.ARCHITECTURE_A,
        )
        private set

    /**
     * The input session ended (field left, keyboard hidden, private mode switched). The lexicon
     * remembers the analyses of the words it was asked about, among them the candidate words of
     * what was typed; that table is in memory only and is emptied here, for the loaded lexicon and
     * for the built-in one the engines used before it was loaded. This does not depend on neural
     * transliteration: the rule-based engine fills the same table. Safe from any thread.
     */
    fun endInputSession() {
        nepaliLexicon.clearRecognitionCache()
        // The field is left or the keyboard hidden: what was learned in it is written now, on the
        // store's own thread. Nothing is written when nothing changed.
        flushPersonalizationNow()
    }

    /**
     * The neural-primary ranker for the lexicon that is loaded now, built on first use and again
     * when the lexicon, the English list, the controller or the experiment switch changed. It holds
     * no model and loads none: the model lives in `NeuralTransliteration`.
     */
    @Volatile
    private var neuralRows: NeuralPrimaryRows? = null

    fun neuralPrimary(controller: NeuralTransliterationController, softProperNouns: Boolean): NeuralPrimaryRows {
        val lexicon = nepaliLexicon
        val english = englishEngine
        neuralRows?.let { if (it.isFor(lexicon, english, softProperNouns, controller)) return it }
        return synchronized(this) {
            neuralRows?.takeIf { it.isFor(lexicon, english, softProperNouns, controller) }
                ?: NeuralPrimaryRows(lexicon, english, softProperNouns, controller).also { neuralRows = it }
        }
    }

    @Volatile
    var nepaliPredictor: NepaliWordPredictor = NepaliWordPredictor(nepaliLexicon)
        private set

    @Volatile
    var nepaliAutocorrect: NepaliAutocorrectEngine = NepaliAutocorrectEngine(nepaliLexicon)
        private set

    val userOverlay: UserLexiconOverlay = UserLexiconOverlay()

    /**
     * Keeps the learned part of [userOverlay] across restarts, once the application has attached
     * it. All of its file work runs on its own background thread; the calls below only schedule.
     */
    @Volatile
    private var personalizationStore: PersonalizationStore? = null

    internal fun attachPersonalizationStore(store: PersonalizationStore?) {
        personalizationStore = store
    }

    /** Something was learned: one write is scheduled a little later, however often this is called. */
    internal fun markPersonalizationDirty() {
        personalizationStore?.markDirty()
    }

    /** Writes what was learned now, in the background, if it changed. Never blocks the caller. */
    fun flushPersonalizationNow() {
        personalizationStore?.flushNow()
    }

    private var lastSyncedVersion: Long = -1L
    private var lastSyncedExtraLanguage: String? = null
    private var lastSyncedPersonalWords: Map<String, String> = emptyMap()
    private var lastSyncedShortcuts: Map<String, String> = emptyMap()

    /**
     * Lazily loads the bundled `ne_NP` compact binary lexicon (`AKD1` v1, falling back to TSV)
     * and `en_US` TSV dictionary from APK assets on [Dispatchers.IO]. Falls back safely to the
     * built-in starter engines if an asset is missing or corrupt.
     */
    suspend fun ensureLoaded(context: Context) {
        if (assetsLoaded) return
        loadMutex.withLock {
            if (assetsLoaded) return
            withContext(Dispatchers.IO) {
                val appAssets = (context.applicationContext ?: context).assets
                val loadedNepali = loadNepaliFromAssets(appAssets)
                // Warm lazy binary wordMetaTable + Romanized phonetic indexes off the typing path
                // so the first Romanized keystroke does not stall.
                loadedNepali.warmUpIndexes()

                val loadedEnglish = runCatching {
                    val tsv = appAssets.readText(ENGLISH_DICT_ASSET)
                    // Without the names, English still loads: they only keep `eSewa` as typed.
                    val names = runCatching { appAssets.readText(NAMES_ASSET) }.getOrDefault("")
                    EnglishWordEngine.fromTsv(tsv, namesText = names)
                }.getOrElse { EnglishWordEngine.builtIn() }

                nepaliLexicon = loadedNepali
                englishEngine = loadedEnglish
                romanizedTransliterator = RomanizedNepaliTransliterator(
                    lexicon = loadedNepali,
                    englishEngine = loadedEnglish,
                    enhancementConfig = TransliterationEnhancementConfig.ARCHITECTURE_A,
                )
                nepaliPredictor = NepaliWordPredictor(loadedNepali)
                nepaliAutocorrect = NepaliAutocorrectEngine(loadedNepali)
                assetsLoaded = true
            }
        }
    }

    /**
     * The Nepali lexicon with its correction alias table and its Roman spellings. Both files are
     * optional: a build without them gets a lexicon without aliases or listed spellings.
     */
    private fun loadNepaliFromAssets(assets: android.content.res.AssetManager): NepaliCoreLexicon {
        val aliases = runCatching { assets.readText(NEPALI_ALIASES_ASSET) }.getOrNull()
        val roman = runCatching { assets.readText(NEPALI_ROMAN_ASSET) }.getOrNull()
        return AksharDictionaryLoader.attachAliases(loadNepaliWordsFromAssets(assets), aliases, roman)
    }

    private fun loadNepaliWordsFromAssets(assets: android.content.res.AssetManager): NepaliCoreLexicon {
        val base = NepaliCoreLexicon.default()
        for (binaryAsset in listOf(NEPALI_LOCAL_BINARY_DICT_ASSET, NEPALI_BINARY_DICT_ASSET)) {
            val loaded = runCatching {
                val bytes = assets.open(binaryAsset).use { it.readBytes() }
                AksharDictionaryLoader.loadNepaliBinaryLexicon(
                    bytes = bytes,
                    base = base,
                    verifyChecksum = true,
                )
            }.getOrNull()
            if (loaded != null) {
                return loaded
            }
        }
        return runCatching {
            val tsv = assets.readText(NEPALI_DICT_ASSET)
            AksharDictionaryLoader.loadNepaliLexicon(tsv, base = base)
        }.getOrElse { base }
    }

    /**
     * Synchronizes manual personal dictionary entries from [DictionaryManager] across all
     * supported locales (Nepali, English, and "All languages" entries) into [userOverlay] whenever
     * the personal dictionary version changes, preserving cross-locale entries, learned entries,
     * Romanized preferences, rejection learning, and blocked words.
     */
    fun syncedOverlay(locale: FlorisLocale): UserLexiconOverlay {
        val dictManager = DictionaryManager.defaultOrNull() ?: return userOverlay
        val version = dictManager.changeVersion.value
        val activeLang = locale.language.trim().lowercase()
        val extraLang = activeLang.takeIf { it.isNotEmpty() && it != "ne" && it != "en" }
        if (version == lastSyncedVersion && (extraLang == null || extraLang == lastSyncedExtraLanguage)) {
            return userOverlay
        }
        synchronized(syncLock) {
            if (version == lastSyncedVersion && (extraLang == null || extraLang == lastSyncedExtraLanguage)) {
                return userOverlay
            }
            val entries = runCatching { dictManager.queryAllSupportedUserEntries(locale) }.getOrElse { emptyList() }
            val (syncedWords, syncedShortcuts) = applyManualDictionaryEntries(
                overlay = userOverlay,
                entries = entries,
                previousWords = lastSyncedPersonalWords,
                previousShortcuts = lastSyncedShortcuts,
            )
            lastSyncedPersonalWords = syncedWords
            lastSyncedShortcuts = syncedShortcuts
            lastSyncedVersion = version
            if (extraLang != null) {
                lastSyncedExtraLanguage = extraLang
            }
        }
        return userOverlay
    }

    /**
     * Pure hydration helper applying manual [UserDictionaryEntry] rows into [overlay] while
     * keeping each entry's own locale tag and removing only words/shortcuts deleted since the
     * previous sync. Never removes entries that were not previously synced from the manual
     * dictionary (such as auto-learned words).
     */
    internal fun applyManualDictionaryEntries(
        overlay: UserLexiconOverlay,
        entries: List<UserDictionaryEntry>,
        previousWords: Map<String, String>,
        previousShortcuts: Map<String, String>,
    ): Pair<Map<String, String>, Map<String, String>> {
        val currentWords = HashMap<String, String>(entries.size)
        val currentShortcuts = HashMap<String, String>()

        for (entry in entries) {
            val word = entry.word.trim()
            if (word.isEmpty()) continue
            val wordKey = PersonalizationNormalizer.lookupKey(word)
            if (wordKey.isEmpty()) continue
            val scaledFreq = (entry.freq.coerceIn(FREQUENCY_MIN, FREQUENCY_MAX) * 1000.0 / FREQUENCY_MAX)
                .roundToInt()
                .coerceIn(1, 1000)
            val entryLocale = entry.locale?.trim()?.takeIf { it.isNotEmpty() }
                ?: if (DevanagariUnicodeComposer.containsDevanagari(word)) "ne" else ALL_LANGUAGES_LOCALE_TAG
            overlay.addWord(word = word, frequency = scaledFreq, localeTag = entryLocale)
            currentWords[wordKey] = word
            val shortcut = entry.shortcut?.trim()?.takeIf { it.isNotEmpty() }
            if (shortcut != null) {
                val shortcutKey = PersonalizationNormalizer.lookupKey(shortcut)
                if (shortcutKey.isNotEmpty()) {
                    overlay.addShortcut(shortcut = shortcut, expansion = word)
                    currentShortcuts[shortcutKey] = shortcut
                }
            }
        }

        // Remove only entries deleted from the manual user dictionary since the previous sync.
        for ((staleKey, staleWord) in previousWords) {
            if (staleKey !in currentWords) {
                overlay.removeWord(staleWord)
            }
        }
        for ((staleKey, staleShortcut) in previousShortcuts) {
            if (staleKey !in currentShortcuts) {
                overlay.removeShortcut(staleShortcut)
            }
        }

        return currentWords to currentShortcuts
    }

    internal fun currentEpochDay(): Long = System.currentTimeMillis() / MILLIS_PER_DAY

    fun recordRejection(rawTyped: String, rejectedText: String, isPrivateSession: Boolean): Boolean {
        if (isPrivateSession) return false
        if (!PersonalizationPrivacyGate.isRecordableText(rawTyped) ||
            !PersonalizationPrivacyGate.isRecordableText(rejectedText)
        ) {
            return false
        }
        val recorded = userOverlay.recordRejection(
            rawTyped = rawTyped,
            rejectedText = rejectedText,
            isPrivateSession = false,
        )
        if (recorded) markPersonalizationDirty()
        return recorded
    }

    fun recordRomanizedPreference(
        romanInput: String,
        targetWord: String,
        isVerbatim: Boolean,
        isPrivateSession: Boolean,
        epochDay: Long = currentEpochDay(),
    ): Boolean {
        if (isPrivateSession) return false
        val recorded = userOverlay.recordRomanizedPreference(
            romanInput = romanInput,
            targetWord = targetWord,
            isVerbatim = isVerbatim,
            epochDay = epochDay,
            isPrivateSession = false,
        )
        if (recorded) markPersonalizationDirty()
        return recorded
    }

    fun refreshRomanizedPreferenceRecency(
        romanInput: String,
        targetWord: String,
        isPrivateSession: Boolean,
        epochDay: Long = currentEpochDay(),
    ): Boolean {
        if (isPrivateSession) return false
        return userOverlay.refreshRomanizedPreferenceRecency(
            romanInput = romanInput,
            targetWord = targetWord,
            epochDay = epochDay,
            isPrivateSession = false,
        )
    }

    fun recordRomanizedPreferenceRejection(
        romanInput: String,
        rejectedTarget: String,
        isPrivateSession: Boolean,
        epochDay: Long = currentEpochDay(),
    ): Boolean {
        if (isPrivateSession) return false
        val recorded = userOverlay.recordRomanizedPreferenceRejection(
            romanInput = romanInput,
            rejectedTarget = rejectedTarget,
            epochDay = epochDay,
            isPrivateSession = false,
        )
        if (recorded) markPersonalizationDirty()
        return recorded
    }

    /**
     * Records a committed word for in-memory usage ranking. Codes, numbers, email and web
     * addresses, and other tokens rejected by [PersonalizationPrivacyGate.isRecordableText] are
     * never recorded, even in ordinary text fields.
     */
    fun recordCommittedWord(word: String, isPrivateSession: Boolean) {
        if (isPrivateSession || !PersonalizationPrivacyGate.isRecordableText(word)) return
        userOverlay.recordCommittedWord(
            word = word,
            isPrivateSession = false,
        )
    }

    /**
     * Records an in-memory next-word transition. Skipped when either word fails
     * [PersonalizationPrivacyGate.isRecordableText], so a code or number never becomes a
     * next-word prediction.
     */
    fun recordCommittedBigram(previousWord: String, nextWord: String, isPrivateSession: Boolean) {
        if (isPrivateSession) return
        if (!PersonalizationPrivacyGate.isRecordableText(previousWord) ||
            !PersonalizationPrivacyGate.isRecordableText(nextWord)
        ) {
            return
        }
        userOverlay.recordCommittedBigram(
            previousWord = previousWord,
            nextWord = nextWord,
            isPrivateSession = false,
        )
    }

    /**
     * Clears locally learned typing history (recency/usage counts, learned bigrams, and
     * autocorrect rejections) while keeping explicit personal dictionary words, text shortcuts,
     * and blocked words intact. With the store attached the file of learned choices is deleted too,
     * and a write that was still pending cannot bring it back.
     */
    fun clearLearnedTypingData() {
        val store = personalizationStore
        if (store != null) {
            store.clearLearnedData()
        } else {
            userOverlay.clearLearnedHistory()
        }
    }

    fun blockSuggestion(word: String, isPrivateSession: Boolean = false): Boolean {
        if (isPrivateSession) return false
        val trimmed = word.trim()
        if (trimmed.isEmpty()) return false
        userOverlay.blockWord(trimmed)
        markPersonalizationDirty()
        return true
    }
}
