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

package org.akshar.linguistics.rustparity

import org.akshar.linguistics.AksharDictionaryLoader
import org.akshar.linguistics.BikramSambatCalendar
import org.akshar.linguistics.DateSuggestions
import org.akshar.linguistics.EnglishWordEngine
import org.akshar.linguistics.NepaliAutocorrectEngine
import org.akshar.linguistics.NepaliCoreLexicon
import org.akshar.linguistics.NepaliPhonetics
import org.akshar.linguistics.NepaliTypingContext
import org.akshar.linguistics.NepaliWordPredictor
import org.akshar.linguistics.RomanizedNepaliTransliterator
import org.akshar.linguistics.TransliterationCandidate
import org.akshar.linguistics.TransliterationEnhancementConfig
import org.akshar.linguistics.TransliterationMode
import org.akshar.linguistics.UserLexiconOverlay
import org.akshar.linguistics.lm.AklmFiles
import org.akshar.linguistics.lm.NepaliTypingLanguageModel
import org.akshar.linguistics.numbers.NepaliNumberEngine
import java.io.BufferedWriter
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStreamWriter
import java.nio.charset.StandardCharsets
import java.util.Locale
import kotlin.random.Random
import kotlin.test.Test

/**
 * Opt-in end-to-end parity exporter comparing Android's Kotlin engine composition against
 * `rust/akshar-core` `AksharEngine::suggest`.
 *
 * Does nothing unless `akshar.engine.parity.out` (or env `AKSHAR_ENGINE_PARITY_OUT`) or
 * `akshar.engine.parity.sample` (or env `AKSHAR_ENGINE_PARITY_SAMPLE`) is set.
 *
 * Because `app/` Android classes (`NlpManager`, `NepaliRomanizedProvider`,
 * `NepaliDevanagariProvider`, `LatinLanguageProvider`, `DateSuggestionRow`,
 * `AksharCandidatePresentation`) depend on Android SDK types and cannot run directly in
 * `:core:nepali-linguistics:jvmTest`, this harness drives the exact `:core` calls each
 * provider makes in its exact order and applies the same pure row-assembly rules.
 */
class EngineParityDump {

    private companion object {
        const val FLAG_PERSONAL = 0x01
        const val FLAG_AUTO_COMMIT = 0x02
        const val FLAG_SUGGESTIONS = 0x04
        const val FLAG_LM = 0x08
        const val FLAG_OFFENSIVE = 0x10
        const val FLAG_AUTOCORRECT_OPT_IN = 0x20
        const val FLAG_DEVA_DIGITS = 0x40
        const val FLAG_SENSITIVE = 0x80
        const val FLAG_PRIVATE = 0x100

        const val EPOCH_NORMAL = 20587L // 2026-05-14 AD
        const val EPOCH_MAY_DEDUP = 20579L // 2026-05-06 AD
        const val EPOCH_LEAP = 19782L // 2024-02-29 AD
        const val EPOCH_NEW_YEAR = 20557L // 2026-04-14 AD (2083-01-01 BS)
        const val EPOCH_OUT_OF_RANGE = -40000L // 1860-06-25 AD (outside BS table)
    }

    private data class ExpectedCandidate(
        val text: String,
        val kind: Char, // 'W' = Word, 'D' = Date, 'N' = DevanagariDigit
        val isAutoCommit: Boolean,
        val isVerbatim: Boolean,
        val isEligibleForUserRemoval: Boolean,
        val secondaryText: String?,
        val rawTypedText: String?,
        val confidence: Double,
    )

    private class DualWriter(
        private val full: BufferedWriter?,
        private val sample: BufferedWriter?,
        private val sampleCaps: Map<String, Int>,
    ) {
        private val counts = HashMap<String, Int>()
        var fullCases = 0
        var sampleCases = 0

        fun writeRawHeader(line: String) {
            full?.apply {
                write(line)
                newLine()
            }
            sample?.apply {
                write(line)
                newLine()
            }
        }

        fun emitCase(category: String, row: String) {
            full?.apply {
                write(row)
                newLine()
            }
            fullCases++
            val s = sample ?: return
            val cap = sampleCaps[category] ?: 0
            val cur = counts[category] ?: 0
            if (cur < cap) {
                s.write(row)
                s.newLine()
                counts[category] = cur + 1
                sampleCases++
            }
        }
    }

    private data class EngineBundle(
        val lexicon: NepaliCoreLexicon,
        val english: EnglishWordEngine,
        val typingLm: NepaliTypingLanguageModel,
        val translitBilingual: RomanizedNepaliTransliterator,
        val translitNepaliOnly: RomanizedNepaliTransliterator,
        val predictor: NepaliWordPredictor,
        val autocorrect: NepaliAutocorrectEngine,
        val overlay: UserLexiconOverlay,
    )

    @Test
    fun exportEngineParityIfEnabled() {
        val outPath = propOrEnv("akshar.engine.parity.out", "AKSHAR_ENGINE_PARITY_OUT")
        val samplePath = propOrEnv("akshar.engine.parity.sample", "AKSHAR_ENGINE_PARITY_SAMPLE")
        if (outPath.isEmpty() && samplePath.isEmpty()) return

        val repoRoot = findRepoRoot()
        val dictDir = repoRoot.resolve("app/src/main/assets/ime/dict")
        val lmFile = repoRoot.resolve(
            "app/src/main/assets/ime/lm/ne_NP/open-sa/ne-open-sa-3g-p1e-6g.aklm",
        )

        val akdBytes = dictDir.resolve("ne_NP/akshar_ne_v1.akd").readBytes()
        val aliasesTsv = dictDir.resolve("ne_NP/akshar_ne_aliases_v1.tsv").readText(Charsets.UTF_8)
        val romanTsv = dictDir.resolve("ne_NP/akshar_ne_roman_v1.tsv").readText(Charsets.UTF_8)
        val enTsv = dictDir.resolve("en_US/akshar_en_v1.tsv").readText(Charsets.UTF_8)
        val namesText = dictDir.resolve("names/akshar_names_v1.txt").readText(Charsets.UTF_8)

        val lexicon = AksharDictionaryLoader.attachAliases(
            AksharDictionaryLoader.loadNepaliBinaryLexicon(akdBytes),
            aliasesTsv,
            romanTsv,
        ).also { it.warmUpIndexes() }
        val english = EnglishWordEngine.fromTsv(enTsv, namesText = namesText)
        val lm = AklmFiles.map(lmFile, verifyChecksum = true)
        val typingLm = NepaliTypingLanguageModel(lm)

        val translitBilingual = RomanizedNepaliTransliterator(
            lexicon = lexicon,
            englishEngine = english,
            enhancementConfig = TransliterationEnhancementConfig.ARCHITECTURE_A,
        )
        val translitNepaliOnly = RomanizedNepaliTransliterator(
            lexicon = lexicon,
            englishEngine = english,
            enhancementConfig = TransliterationEnhancementConfig.ARCHITECTURE_A.copy(
                mode = TransliterationMode.NEPALI_ONLY,
            ),
        )
        val predictor = NepaliWordPredictor(lexicon)
        val autocorrect = NepaliAutocorrectEngine(lexicon)
        val overlay = buildFixtureOverlay()

        val bundle = EngineBundle(
            lexicon = lexicon,
            english = english,
            typingLm = typingLm,
            translitBilingual = translitBilingual,
            translitNepaliOnly = translitNepaliOnly,
            predictor = predictor,
            autocorrect = autocorrect,
            overlay = overlay,
        )

        val romanKeys = romanTsv.lineSequence()
            .drop(1)
            .map { it.substringBefore('\t').trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .toList()
        val aliasInputs = aliasesTsv.lineSequence()
            .drop(1)
            .map { it.substringBefore('\t').trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .toList()
        val devaWords = dictDir.resolve("ne_NP/akshar_ne_v1.tsv").useLines { lines ->
            lines.drop(1)
                .map { it.substringBefore('\t').trim() }
                .filter { it.isNotEmpty() }
                .toList()
        }
        val enWords = enTsv.lineSequence()
            .drop(1)
            .map { it.substringBefore('\t').trim() }
            .filter { it.isNotEmpty() }
            .toList()
        val mixedNames = namesText.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .toList()

        val sampleCaps = mapOf(
            "ROMAN_PREFIX" to 75,
            "ROMAN_CONTEXT" to 48,
            "ROMAN_ENGLISH_MIX" to 52,
            "ROMAN_NUMBERS_DATES" to 45,
            "ROMAN_OVERLAY" to 52,
            "ROMAN_NEXT_WORD" to 38,
            "ROMAN_EDGE_JUNK" to 45,
            "DEVA_DIRECT" to 60,
            "DEVA_NEXT_WORD" to 28,
            "ENGLISH_LATIN" to 60,
        )

        val fullW = outPath.takeIf { it.isNotEmpty() }?.let { path ->
            File(path).also { it.parentFile?.mkdirs() }.let(::openWriter)
        }
        val sampleW = samplePath.takeIf { it.isNotEmpty() }?.let { path ->
            File(path).also { it.parentFile?.mkdirs() }.let(::openWriter)
        }

        try {
            val out = DualWriter(fullW, sampleW, sampleCaps)
            out.writeRawHeader("# akshar-engine-parity v1")
            for (line in overlay.exportToTsv().lineSequence()) {
                if (line.isNotEmpty()) {
                    out.writeRawHeader("OVERLAY\t$line")
                }
            }

            val rng = Random(0x414B_5348_4152_454EL)

            emitRomanPrefixCases(bundle, out, romanKeys, devaWords, rng)
            emitRomanContextCases(bundle, out, devaWords, romanKeys, rng)
            emitRomanEnglishMixCases(bundle, out, enWords, mixedNames, rng)
            emitRomanNumbersAndDateCases(bundle, out)
            emitRomanOverlayCases(bundle, out)
            emitRomanNextWordCases(bundle, out, devaWords, rng)
            emitRomanEdgeAndJunkCases(bundle, out, devaWords, enWords)
            emitDevaDirectCases(bundle, out, devaWords, aliasInputs, rng)
            emitDevaNextWordCases(bundle, out, devaWords, rng)
            emitEnglishLatinCases(bundle, out, enWords, mixedNames, rng)

            println(
                "EngineParityDump complete: fullCases=${out.fullCases}, sampleCases=${out.sampleCases}",
            )
        } finally {
            fullW?.close()
            sampleW?.close()
        }
    }

    private fun buildFixtureOverlay(): UserLexiconOverlay {
        val ov = UserLexiconOverlay()
        // Explicit personal Nepali words
        ov.addWord("अक्षरकिबोर्ड", frequency = 900, localeTag = "ne_NP")
        ov.addWord("काभ्रेपलाञ्चोक", frequency = 850, localeTag = "ne_NP")
        ov.addWord("सिन्धुलीगढी", frequency = 820, localeTag = "ne_NP")
        ov.addWord("झ्यालखाना", frequency = 780, localeTag = "ne_NP")
        ov.addWord("देउरालीडाँडा", frequency = 760, localeTag = "ne_NP")
        // Explicit English word saved under "All languages" ("und") / Nepali (keeps Latin in Romanized)
        ov.addWord("aksharlabs", frequency = 800, localeTag = "und")
        ov.addWord("koteshworhub", frequency = 780, localeTag = "ne_NP")
        // Explicit English word saved under en_US (must NOT hijack Romanized mode)
        ov.addWord("rustlang", frequency = 850, localeTag = "en_US")
        ov.addWord("florisboard", frequency = 800, localeTag = "en_US")
        // Learned words
        ov.addLearnedWord(
            "पोखरावासी",
            frequency = 620,
            localeTag = "ne_NP",
            confirmCount = 3,
            lastUsedEpochDay = EPOCH_NORMAL,
        )
        ov.addLearnedWord(
            "birgunjcity",
            frequency = 580,
            localeTag = "en_US",
            confirmCount = 3,
            lastUsedEpochDay = EPOCH_NORMAL,
        )
        // Shortcuts
        ov.addShortcut("omw", "on my way")
        ov.addShortcut("adr", "काठमाडौँ, नेपाल")
        ov.addShortcut("nmst", "नमस्ते हजुर")
        // Blocked words
        ov.blockWord("घरमा")
        ov.blockWord("helloworld")
        ov.blockWord("मदिरालय")
        // Confirmed Romanized preference (2 accepts -> confirmed Nepali choice)
        ov.recordRomanizedPreference("k", "के", isVerbatim = false, epochDay = EPOCH_NORMAL, isPrivateSession = false)
        ov.recordRomanizedPreference("k", "के", isVerbatim = false, epochDay = EPOCH_NORMAL, isPrivateSession = false)
        // Confirmed Romanized preference (2 accepts -> confirmed verbatim choice for a Nepali word)
        ov.recordRomanizedPreference("ram", "ram", isVerbatim = true, epochDay = EPOCH_NORMAL, isPrivateSession = false)
        ov.recordRomanizedPreference("ram", "ram", isVerbatim = true, epochDay = EPOCH_NORMAL, isPrivateSession = false)
        // Confirmed Nepali choice overriding English code-switch word
        ov.recordRomanizedPreference(
            "check", "चेक", isVerbatim = false, epochDay = EPOCH_NORMAL, isPrivateSession = false,
        )
        ov.recordRomanizedPreference(
            "check", "चेक", isVerbatim = false, epochDay = EPOCH_NORMAL, isPrivateSession = false,
        )
        // Single-accept Romanized preference (tiebreak only)
        ov.recordRomanizedPreference(
            "sathi", "साथी", isVerbatim = false, epochDay = EPOCH_NORMAL, isPrivateSession = false,
        )
        // Rejections (suppress auto-commit)
        ov.recordRejection("namaste", "नमस्ते", isPrivateSession = false)
        ov.recordRejection("teh", "the", isPrivateSession = false)
        // User bigrams & usage
        for (i in 0 until 5) {
            ov.recordCommittedWord("अक्षरकिबोर्ड", isPrivateSession = false)
            ov.recordCommittedWord("नेपाल", isPrivateSession = false)
            ov.recordCommittedBigram("मेरो", "अक्षरकिबोर्ड", isPrivateSession = false)
            ov.recordCommittedBigram("good", "aksharlabs", isPrivateSession = false)
        }
        return ov
    }

    private fun emitRomanPrefixCases(
        b: EngineBundle,
        out: DualWriter,
        romanKeys: List<String>,
        devaWords: List<String>,
        rng: Random,
    ) {
        val coreTokens = listOf(
            "namaste", "nepal", "kathmandu", "aaja", "bholi", "hijo", "miti", "gate",
            "ramro", "tapai", "dhanyabad", "sanchai", "khaana", "ghar", "paani", "chha",
            "xh", "hunxa", "kasto", "mero", "timro", "hamro", "desh", "manche", "sathi",
            "bidesh", "padhai", "samaya", "kura", "kaam", "bajaar", "bihana", "beluka",
            "raati", "din", "mahina", "barsa", "shahar", "gaun", "himal", "pahaad",
            "tarai", "nadi", "pokhara", "lalitpur", "bhaktapur", "biratnagar", "chitwan",
            "Namaste", "NAMASTE", "haMro", "Kathmandu", "namasteee", "ramrooo", "hoinaaa",
            "garnuhos", "januhos", "aunu", "khanu", "bolnu", "lekhnu", "padhnu", "dekhnu",
            "sunnu", "basnu", "uthnu", "sutnu", "hasi", "khusi", "dukha", "maya", "prem",
            "shanti", "swagat", "subhakamana", "dashain", "tihar", "holi", "lhosar",
            "kripaya", "maaf", "hunchha", "hudaina", "thikai", "ekdam", "dherai", "ali",
            "matra", "pani", "tara", "ani", "kina", "kasari", "kaha", "kahile", "ko",
        )

        val picked = LinkedHashSet<String>()
        picked.addAll(coreTokens)

        // Top dictionary words romanized
        for (word in devaWords.take(350)) {
            val r = NepaliPhonetics.romanize(word)
            if (r.length in 2..12 && r.all { it in 'a'..'z' }) {
                picked.add(r)
            }
        }

        // Seeded sample from shipped akshar_ne_roman_v1.tsv
        val shuffledRoman = romanKeys.filter { it.length in 2..12 }.shuffled(rng)
        for (token in shuffledRoman.take(1500)) {
            picked.add(token)
        }

        val flagsDefault = FLAG_AUTO_COMMIT or FLAG_SUGGESTIONS or FLAG_LM
        val flagsDesktop = FLAG_AUTO_COMMIT or FLAG_SUGGESTIONS or FLAG_LM or FLAG_DEVA_DIGITS

        var idx = 0
        for (token in picked) {
            val maxLen = token.length.coerceAtMost(12)
            val isNepaliOnly = idx % 6 == 0
            val maxCand = if (idx % 5 == 0) 5 else 8
            val flags = if (idx % 4 == 0) flagsDesktop else flagsDefault
            for (len in 1..maxLen) {
                val prefix = token.substring(0, len)
                emitCase(
                    b = b,
                    out = out,
                    category = "ROMAN_PREFIX",
                    mode = 'R',
                    translitMode = if (isNepaliOnly) 'N' else 'B',
                    maxCand = maxCand,
                    flags = flags,
                    epochDay = EPOCH_NORMAL,
                    composing = prefix,
                    textBefore = prefix,
                    prev = null,
                    prevPrev = null,
                )
            }
            idx++
        }
    }

    private fun emitRomanContextCases(
        b: EngineBundle,
        out: DualWriter,
        devaWords: List<String>,
        romanKeys: List<String>,
        rng: Random,
    ) {
        val numberFollowers = listOf(
            "पाँच" to "baje",
            "५" to "rupaiya",
            "१०" to "din",
            "तीन" to "jana",
            "दुई" to "ota",
            "सय" to "barsa",
            "बीस" to "hajar",
            "चार" to "mahina",
            "एक" to "choti",
            "सात" to "kilo",
            "दश" to "lakh",
            "आठ" to "ghanta",
        )
        val flagsLm = FLAG_AUTO_COMMIT or FLAG_SUGGESTIONS or FLAG_LM
        val flagsNoLm = FLAG_AUTO_COMMIT or FLAG_SUGGESTIONS

        for ((num, follower) in numberFollowers) {
            for (flags in listOf(flagsLm, flagsNoLm)) {
                emitCase(
                    b, out, "ROMAN_CONTEXT", 'R', 'B', 8, flags, EPOCH_NORMAL,
                    composing = follower, textBefore = "$num $follower", prev = null, prevPrev = null,
                )
                emitCase(
                    b, out, "ROMAN_CONTEXT", 'R', 'B', 8, flags, EPOCH_NORMAL,
                    composing = follower, textBefore = "", prev = num, prevPrev = null,
                )
            }
        }

        // RomanizedWordBoundary partial-Devanagari-before-Romanized edge cases
        val boundaryCases = listOf(
            Triple("मेरो घरnam", "nam", null),
            Triple("आज नेपालka", "ka", null),
            Triple("म स्कुलजाँदैchhu", "chhu", null),
            Triple("नेपाल। nam", "nam", null),
            Triple("मेरो नाम ram", "ram", null),
            Triple("म आज ghar", "ghar", null),
        )
        for ((before, comp, _) in boundaryCases) {
            emitCase(
                b, out, "ROMAN_CONTEXT", 'R', 'B', 8, flagsLm, EPOCH_NORMAL,
                composing = comp, textBefore = before, prev = null, prevPrev = null,
            )
        }

        val commonPrev = listOf(
            "म", "तिमी", "तपाईँ", "हामी", "मेरो", "तिम्रो", "हाम्रो", "नेपाल",
            "नेपालको", "आज", "भोलि", "हिजो", "यो", "त्यो", "काम", "घर",
            "सरकार", "देश", "राम्रो", "धेरै", "सबै", "केही", "फेरि", "अहिले",
        )
        val commonTargets = listOf(
            "naam", "ghar", "kaam", "desh", "jaanchhu", "chha", "ho", "hunchha",
            "ma", "ko", "le", "lai", "bata", "pani", "tara", "ra", "kura", "din",
            "samaya", "ramro", "thulo", "sano", "naya", "purano", "manche", "sathi",
            "paani", "khaana", "bajaar", "shahar", "gaun", "kasto", "kina", "kasari",
        )
        val extraTargets = romanKeys.filter { it.length in 2..10 }.shuffled(rng).take(200)
        val extraPrev = devaWords.take(400).shuffled(rng).take(120)

        for (i in 0 until 2400) {
            val prev = if (i < 1600) commonPrev[i % commonPrev.size] else extraPrev[i % extraPrev.size]
            val prevPrev = if (i % 3 == 0) commonPrev[(i / 3) % commonPrev.size] else null
            val target = if (i < 1400) {
                commonTargets[(i * 7) % commonTargets.size]
            } else {
                extraTargets[i % extraTargets.size]
            }
            val useTextBefore = i % 2 == 0
            val before = buildString {
                if (prevPrev != null) append(prevPrev).append(' ')
                append(prev).append(' ').append(target)
            }
            val flags = if (i % 4 == 0) flagsNoLm else flagsLm
            emitCase(
                b, out, "ROMAN_CONTEXT", 'R', 'B', 8, flags, EPOCH_NORMAL,
                composing = target,
                textBefore = if (useTextBefore) before else "",
                prev = if (useTextBefore) null else prev,
                prevPrev = if (useTextBefore) null else prevPrev,
            )
        }
    }

    private fun emitRomanEnglishMixCases(
        b: EngineBundle,
        out: DualWriter,
        enWords: List<String>,
        mixedNames: List<String>,
        rng: Random,
    ) {
        val explicitMix = listOf(
            "office", "meeting", "email", "hello", "phone", "internet", "computer",
            "bank", "bus", "school", "college", "hospital", "doctor", "project",
            "einstein", "Einstein", "EINSTEIN", "algorithm", "keyboard", "mountain",
            "quantum", "python", "linux", "windows", "macos", "android", "github",
            "eSewa", "iPhone", "MacBook", "GitHub", "YouTube", "WhatsApp", "PayPal",
            "LinkedIn", "TikTok", "ChatGPT", "OpenAI", "iOS", "kW", "dB", "pH",
            "ram", "Ram", "kam", "man", "sun", "pen", "car", "bar", "far", "tar",
            "cat", "bat", "hat", "mat", "rat", "sat", "pat", "van", "can", "fan",
        )
        val sampledEn = enWords.filter { it.length in 2..12 && it.all { c -> c in 'a'..'z' } }
            .shuffled(rng)
            .take(550)
        val sampledNames = mixedNames.shuffled(rng).take(350)

        val allTokens = LinkedHashSet<String>()
        allTokens.addAll(explicitMix)
        allTokens.addAll(sampledEn)
        allTokens.addAll(sampledNames)

        val flags = FLAG_AUTO_COMMIT or FLAG_SUGGESTIONS or FLAG_LM
        for (token in allTokens) {
            // Test BOTH BilingualMixed and NepaliOnly
            emitCase(b, out, "ROMAN_ENGLISH_MIX", 'R', 'B', 8, flags, EPOCH_NORMAL, token, token, null, null)
            emitCase(b, out, "ROMAN_ENGLISH_MIX", 'R', 'N', 8, flags, EPOCH_NORMAL, token, token, null, null)
        }
    }

    private fun emitRomanNumbersAndDateCases(b: EngineBundle, out: DualWriter) {
        val numberInputs = listOf(
            "0", "1", "5", "12", "42", "100", "2026", "2083", "9841234567",
            "12.5", "100%", "3:30", "1,000", "v2", "2nd", "a1b2",
        )
        val base = FLAG_AUTO_COMMIT or FLAG_SUGGESTIONS or FLAG_LM
        for (num in numberInputs) {
            emitCase(
                b, out, "ROMAN_NUMBERS_DATES", 'R', 'B', 8, base or FLAG_DEVA_DIGITS, EPOCH_NORMAL,
                num, num, null, null,
            )
            emitCase(
                b, out, "ROMAN_NUMBERS_DATES", 'R', 'B', 8, base, EPOCH_NORMAL,
                num, num, null, null,
            )
            emitCase(
                b, out, "ROMAN_NUMBERS_DATES", 'R', 'B', 1, base or FLAG_DEVA_DIGITS, EPOCH_NORMAL,
                num, num, null, null,
            )
        }

        val dateInputs = listOf(
            "today", "Today", "TODAY", "date", "Date", "DATE",
            "aaja", "Aaja", "aja", "aaj", "aj", "miti", "Miti", "mitee",
            "gate", "Gate", "gatey", "bholi", "hijo", "toda", "aajaa",
            "आज", "मिति", "गते", "भोलि", "हिजो",
        )
        val epochs = listOf(EPOCH_NORMAL, EPOCH_MAY_DEDUP, EPOCH_LEAP, EPOCH_NEW_YEAR, EPOCH_OUT_OF_RANGE)
        for (epoch in epochs) {
            for (word in dateInputs) {
                emitCase(b, out, "ROMAN_NUMBERS_DATES", 'R', 'B', 8, base, epoch, word, word, null, null)
                emitCase(b, out, "ROMAN_NUMBERS_DATES", 'R', 'N', 8, base, epoch, word, word, null, null)
                if (epoch == EPOCH_NORMAL) {
                    emitCase(b, out, "ROMAN_NUMBERS_DATES", 'R', 'B', 5, base, epoch, word, word, null, null)
                }
            }
        }
    }

    private fun emitRomanOverlayCases(b: EngineBundle, out: DualWriter) {
        val tokens = listOf(
            // Personal Nepali words & prefixes
            "aksharkibord", "akshar", "kavre", "kavrepalanchok", "sindhuli", "sindhuligadhi",
            "jhyalkhana", "jhyal", "deuralidanda", "deurali", "pokharawasi", "pokhara",
            // Personal English words (all-lang vs en_US)
            "aksharlabs", "koteshworhub", "rustlang", "florisboard", "birgunjcity",
            // Shortcuts
            "omw", "OMW", "adr", "nmst",
            // Blocked words
            "gharma", "ghar", "helloworld", "madiralaya",
            // Romanized preferences (confirmed Nepali, confirmed verbatim, override code-switch, single)
            "k", "K", "ram", "Ram", "RAM", "check", "Check", "sathi", "Sathi",
            // Rejected auto-commit
            "namaste", "Namaste", "teh",
            // Additional common words affected by usage/bigrams
            "nepal", "mero", "good", "hello", "office", "meeting", "aaja",
        )
        val flagsOn = FLAG_PERSONAL or FLAG_AUTO_COMMIT or FLAG_SUGGESTIONS or FLAG_LM
        val flagsOff = FLAG_AUTO_COMMIT or FLAG_SUGGESTIONS or FLAG_LM
        val flagsPrivate = FLAG_PRIVATE or FLAG_AUTO_COMMIT or FLAG_SUGGESTIONS or FLAG_LM

        for (token in tokens) {
            for (tMode in listOf('B', 'N')) {
                for (flags in listOf(flagsOn, flagsOff, flagsPrivate)) {
                    emitCase(b, out, "ROMAN_OVERLAY", 'R', tMode, 8, flags, EPOCH_NORMAL, token, token, null, null)
                }
            }
            // Also prefix-by-prefix for key overlay tokens
            if (token.length >= 4) {
                for (len in 2..token.length.coerceAtMost(8)) {
                    val p = token.substring(0, len)
                    emitCase(b, out, "ROMAN_OVERLAY", 'R', 'B', 8, flagsOn, EPOCH_NORMAL, p, p, null, null)
                    emitCase(b, out, "ROMAN_OVERLAY", 'R', 'B', 8, flagsOff, EPOCH_NORMAL, p, p, null, null)
                }
            }
        }
        // Context bigrams with overlay
        for (flags in listOf(flagsOn, flagsOff)) {
            emitCase(
                b, out, "ROMAN_OVERLAY", 'R', 'B', 8, flags, EPOCH_NORMAL,
                "akshar", "मेरो akshar", "मेरो", null,
            )
            emitCase(
                b, out, "ROMAN_OVERLAY", 'R', 'B', 8, flags, EPOCH_NORMAL,
                "", "मेरो ", null, null,
            )
            emitCase(
                b, out, "ROMAN_OVERLAY", 'E', 'B', 8, flags, EPOCH_NORMAL,
                "", "good ", null, null,
            )
        }
    }

    private fun emitRomanNextWordCases(
        b: EngineBundle,
        out: DualWriter,
        devaWords: List<String>,
        rng: Random,
    ) {
        val seeds = LinkedHashSet<String>()
        seeds.addAll(
            listOf(
                "म", "तिमी", "तपाईँ", "हामी", "मेरो", "तिम्रो", "हाम्रो", "नेपाल",
                "नेपालको", "काठमाडौँ", "आज", "भोलि", "हिजो", "नमस्ते", "धन्यवाद",
                "राम्रो", "धेरै", "पाँच", "१०", "घर", "काम", "सरकार", "देश", "यो",
                "त्यो", "सबै", "केही", "अहिले", "फेरि", "किन", "कस्तो", "को",
            ),
        )
        seeds.addAll(devaWords.take(1500).shuffled(rng).take(260))

        val flagsLm = FLAG_AUTO_COMMIT or FLAG_SUGGESTIONS or FLAG_LM
        val flagsNoLm = FLAG_AUTO_COMMIT or FLAG_SUGGESTIONS
        val flagsLmOv = flagsLm or FLAG_PERSONAL
        val flagsLmOff = flagsLm or FLAG_OFFENSIVE

        val seedList = seeds.toList()
        for ((i, w) in seedList.withIndex()) {
            val prevPrev = if (i % 3 == 0) seedList[(i + 7) % seedList.size] else null
            val before = if (prevPrev != null) "$prevPrev $w " else "$w "
            emitCase(b, out, "ROMAN_NEXT_WORD", 'R', 'B', 8, flagsLm, EPOCH_NORMAL, "", before, null, null)
            emitCase(b, out, "ROMAN_NEXT_WORD", 'R', 'B', 8, flagsNoLm, EPOCH_NORMAL, "", before, null, null)
            if (i % 3 == 0) {
                emitCase(b, out, "ROMAN_NEXT_WORD", 'R', 'B', 8, flagsLmOv, EPOCH_NORMAL, "", before, null, null)
            }
            if (i % 4 == 0) {
                emitCase(b, out, "ROMAN_NEXT_WORD", 'R', 'B', 8, flagsLmOff, EPOCH_NORMAL, "", before, null, null)
            }
            if (i % 10 == 0) {
                // Without trailing space -> must return empty
                emitCase(b, out, "ROMAN_NEXT_WORD", 'R', 'B', 8, flagsLm, EPOCH_NORMAL, "", w, null, null)
            }
        }
    }

    private fun emitRomanEdgeAndJunkCases(
        b: EngineBundle,
        out: DualWriter,
        devaWords: List<String>,
        enWords: List<String>,
    ) {
        val junk = listOf(
            "", " ", "   ", "\t",
            "https://akshar.org", "http://example.com/a/b", "www.nepal.gov.np",
            "user@example.com", "ram.bahadur+1@gmail.com",
            "@akshar", "@nepal_ime", "#nepal", "#akshar2026",
            "getText", "myFileName", "parseHttpUrl", "user_name", "snake_case_id",
            "v1.2.3", "0xDEADBEEF", "123456", "9800000000",
            "...", "!!!", "???", "(test)", "[abc]", "\"quoted\"", "---", "+=-/*",
            "a".repeat(40), "namaste".repeat(6), "abcdefghijklmnopqrstuvwxyz",
            "hello123", "nepal_1", "foo/bar", "c:\\path", "a|b|c",
            "क", "नेपाल", "नेपाल123", "emoji😀", "a\u200Db",
        )
        val flagsDefault = FLAG_AUTO_COMMIT or FLAG_SUGGESTIONS or FLAG_LM
        val flagsNoAuto = FLAG_SUGGESTIONS or FLAG_LM
        val flagsSensitive = FLAG_SENSITIVE or FLAG_PERSONAL or FLAG_AUTO_COMMIT or FLAG_SUGGESTIONS or FLAG_LM
        val flagsNoSuggest = FLAG_AUTO_COMMIT or FLAG_LM

        for (tok in junk) {
            emitCase(b, out, "ROMAN_EDGE_JUNK", 'R', 'B', 8, flagsDefault, EPOCH_NORMAL, tok, tok, null, null)
            emitCase(b, out, "ROMAN_EDGE_JUNK", 'R', 'N', 8, flagsDefault, EPOCH_NORMAL, tok, tok, null, null)
            emitCase(b, out, "ROMAN_EDGE_JUNK", 'R', 'B', 8, flagsNoAuto, EPOCH_NORMAL, tok, tok, null, null)
        }

        // Sensitive field & suggestions disabled must always return empty
        for (mode in listOf('R', 'D', 'E')) {
            for (tok in listOf("namaste", "aaja", "today", "नेपाल", "आज", "hello", "omw")) {
                emitCase(b, out, "ROMAN_EDGE_JUNK", mode, 'B', 8, flagsSensitive, EPOCH_NORMAL, tok, tok, null, null)
                emitCase(b, out, "ROMAN_EDGE_JUNK", mode, 'B', 8, flagsNoSuggest, EPOCH_NORMAL, tok, tok, null, null)
            }
        }

        // Offensive filtering on vs off across Nepali and English lexicon entries marked offensive
        val offensiveDeva = devaWords.filter { w ->
            val f = b.lexicon.flagsOf(w)
            f != null && (f and 0x08) != 0
        }.take(60)
        for (w in offensiveDeva) {
            val r = NepaliPhonetics.romanize(w)
            if (r.isNotEmpty()) {
                emitCase(b, out, "ROMAN_EDGE_JUNK", 'R', 'B', 8, flagsDefault, EPOCH_NORMAL, r, r, null, null)
                emitCase(
                    b, out, "ROMAN_EDGE_JUNK", 'R', 'B', 8, flagsDefault or FLAG_OFFENSIVE, EPOCH_NORMAL,
                    r, r, null, null,
                )
            }
            emitCase(b, out, "ROMAN_EDGE_JUNK", 'D', 'B', 8, flagsDefault, EPOCH_NORMAL, w, w, null, null)
            emitCase(
                b, out, "ROMAN_EDGE_JUNK", 'D', 'B', 8, flagsDefault or FLAG_OFFENSIVE, EPOCH_NORMAL,
                w, w, null, null,
            )
        }
        val offensiveEn = enWords.filter { b.english.isPossiblyOffensive(it) }.take(60)
        for (w in offensiveEn) {
            emitCase(b, out, "ROMAN_EDGE_JUNK", 'R', 'B', 8, flagsDefault, EPOCH_NORMAL, w, w, null, null)
            emitCase(
                b, out, "ROMAN_EDGE_JUNK", 'R', 'B', 8, flagsDefault or FLAG_OFFENSIVE, EPOCH_NORMAL,
                w, w, null, null,
            )
            emitCase(b, out, "ROMAN_EDGE_JUNK", 'E', 'B', 8, flagsDefault, EPOCH_NORMAL, w, w, null, null)
            emitCase(
                b, out, "ROMAN_EDGE_JUNK", 'E', 'B', 8, flagsDefault or FLAG_OFFENSIVE, EPOCH_NORMAL,
                w, w, null, null,
            )
        }
    }

    private fun emitDevaDirectCases(
        b: EngineBundle,
        out: DualWriter,
        devaWords: List<String>,
        aliasInputs: List<String>,
        rng: Random,
    ) {
        val flagsBase = FLAG_SUGGESTIONS or FLAG_LM
        val flagsOv = flagsBase or FLAG_PERSONAL

        // Date triggers in Devanagari direct mode
        for (epoch in listOf(EPOCH_NORMAL, EPOCH_MAY_DEDUP, EPOCH_OUT_OF_RANGE)) {
            for (w in listOf("आज", "मिति", "गते", "भोलि", "हिजो", "today", "date")) {
                emitCase(b, out, "DEVA_DIRECT", 'D', 'B', 8, flagsBase, epoch, w, w, null, null)
            }
        }

        // Prefix-by-prefix on starter + sampled dictionary words
        val sampleWords = LinkedHashSet<String>()
        sampleWords.addAll(
            listOf(
                "नेपाल", "नमस्ते", "काठमाडौँ", "धन्यवाद", "विश्वविद्यालय", "सरकार",
                "संविधान", "विकास", "शिक्षा", "स्वास्थ्य", "अर्थतन्त्र", "प्रविधि",
                "अक्षरकिबोर्ड", "काभ्रेपलाञ्चोक", "सिन्धुलीगढी", "झ्यालखाना", "घरमा",
            ),
        )
        sampleWords.addAll(devaWords.take(2000).shuffled(rng).take(320))

        val prevPool = listOf("मेरो", "नेपालको", "आज", "यो", "राम्रो", "धेरै", "हामी", "म")
        var idx = 0
        for (word in sampleWords) {
            val maxLen = word.length.coerceAtMost(8)
            val prev = if (idx % 3 == 0) prevPool[idx % prevPool.size] else null
            val flags = if (idx % 4 == 0) flagsOv else flagsBase
            for (len in 1..maxLen) {
                val prefix = word.substring(0, len)
                val before = if (prev != null) "$prev $prefix" else prefix
                emitCase(b, out, "DEVA_DIRECT", 'D', 'B', 8, flags, EPOCH_NORMAL, prefix, before, null, null)
            }
            idx++
        }

        // Autocorrect / alias / misspelling cases
        val typos = LinkedHashSet<String>()
        typos.addAll(
            listOf(
                "बिकाश", "नेपल", "नमास्ते", "कठमाण्डौ", "विस्वविद्यालय", "स्वास्थ",
                "सविधान", "प्रबिधि", "शिक्ष", "सरकर", "धन्न्यवाद", "अर्थतन्त",
                "सिँहदरबार", "काठमाण्डू", "नेपालि", "मानिसहरु", "गर्नुहोस", "हुनछ",
            ),
        )
        typos.addAll(aliasInputs.shuffled(rng).take(450))
        // Synthetic 1-char Devanagari deletions/swaps
        for (w in devaWords.filter { it.length in 4..8 }.shuffled(rng).take(300)) {
            val pos = rng.nextInt(1, w.length - 1)
            typos.add(w.removeRange(pos, pos + 1))
        }
        for (typo in typos) {
            emitCase(b, out, "DEVA_DIRECT", 'D', 'B', 8, flagsBase, EPOCH_NORMAL, typo, typo, null, null)
        }
    }

    private fun emitDevaNextWordCases(
        b: EngineBundle,
        out: DualWriter,
        devaWords: List<String>,
        rng: Random,
    ) {
        val seeds = LinkedHashSet<String>()
        seeds.addAll(
            listOf(
                "म", "तिमी", "तपाईँ", "हामी", "मेरो", "तिम्रो", "हाम्रो", "नेपाल",
                "नेपालको", "आज", "भोलि", "हिजो", "नमस्ते", "घर", "काम", "सरकार",
            ),
        )
        seeds.addAll(devaWords.take(1500).shuffled(rng).take(220))
        val flagsLm = FLAG_SUGGESTIONS or FLAG_LM
        val flagsNoLm = FLAG_SUGGESTIONS
        val flagsLmOv = flagsLm or FLAG_PERSONAL

        val list = seeds.toList()
        for ((i, w) in list.withIndex()) {
            val prevPrev = if (i % 3 == 0) list[(i + 5) % list.size] else null
            val before = if (prevPrev != null) "$prevPrev $w " else "$w "
            emitCase(b, out, "DEVA_NEXT_WORD", 'D', 'B', 8, flagsLm, EPOCH_NORMAL, "", before, null, null)
            emitCase(b, out, "DEVA_NEXT_WORD", 'D', 'B', 8, flagsNoLm, EPOCH_NORMAL, "", before, null, null)
            if (i % 3 == 0) {
                emitCase(b, out, "DEVA_NEXT_WORD", 'D', 'B', 8, flagsLmOv, EPOCH_NORMAL, "", before, null, null)
            }
            if (i % 10 == 0) {
                emitCase(b, out, "DEVA_NEXT_WORD", 'D', 'B', 8, flagsLm, EPOCH_NORMAL, "", w, null, null)
            }
        }
    }

    private fun emitEnglishLatinCases(
        b: EngineBundle,
        out: DualWriter,
        enWords: List<String>,
        mixedNames: List<String>,
        rng: Random,
    ) {
        val flagsPlain = FLAG_AUTO_COMMIT or FLAG_SUGGESTIONS
        val flagsAuto = flagsPlain or FLAG_AUTOCORRECT_OPT_IN
        val flagsAutoOv = flagsAuto or FLAG_PERSONAL
        val flagsNoAuto = FLAG_SUGGESTIONS or FLAG_AUTOCORRECT_OPT_IN

        // Date triggers in English-only mode
        for (epoch in listOf(EPOCH_NORMAL, EPOCH_MAY_DEDUP, EPOCH_OUT_OF_RANGE)) {
            for (w in listOf("today", "Today", "TODAY", "date", "Date", "aaja", "आज", "miti")) {
                emitCase(b, out, "ENGLISH_LATIN", 'E', 'B', 8, flagsAuto, epoch, w, w, null, null)
            }
        }

        // Prefixes and completions
        val prefixWords = LinkedHashSet<String>()
        prefixWords.addAll(
            listOf(
                "hello", "world", "keyboard", "nepal", "kathmandu", "office", "meeting",
                "tomorrow", "yesterday", "today", "document", "computer", "internet",
                "rustlang", "florisboard", "aksharlabs", "birgunjcity", "helloworld",
                "omw", "eSewa", "iPhone", "MacBook", "GitHub", "Hello", "WORLD",
            ),
        )
        prefixWords.addAll(enWords.filter { it.length in 3..10 }.shuffled(rng).take(220))
        prefixWords.addAll(mixedNames.shuffled(rng).take(60))

        var idx = 0
        for (word in prefixWords) {
            val maxLen = word.length.coerceAtMost(8)
            val flags = when (idx % 4) {
                0 -> flagsAutoOv
                1 -> flagsAuto
                2 -> flagsPlain
                else -> flagsNoAuto
            }
            for (len in 1..maxLen) {
                val p = word.substring(0, len)
                emitCase(b, out, "ENGLISH_LATIN", 'E', 'B', 8, flags, EPOCH_NORMAL, p, p, null, null)
            }
            idx++
        }

        // Typos (autocorrect opt-in ON vs OFF, with and without overlay)
        val typos = listOf(
            "teh", "hte", "recieve", "definately", "seperate", "occured", "untill",
            "helol", "meetign", "ofice", "keyborad", "compuetr", "interent", "docuemnt",
            "thansk", "pleaes", "tomorow", "yesterady", "becuase", "wierd", "freind",
            "goverment", "enviroment", "arguement", "accomodate", "calender", "cemetary",
            "acheive", "beleive", "foriegn", "gratefull", "happend", "immediatly",
            "independant", "knowlege", "liason", "millenium", "neccessary", "noticable",
            "occurance", "persistant", "posession", "priviledge", "publicly", "realy",
            "refered", "religous", "rember", "rythm", "sence", "suprise", "tendancy",
            "therefor", "threshhold", "truely", "unfortunatly", "usefull", "vaccum",
        )
        for (t in typos) {
            emitCase(b, out, "ENGLISH_LATIN", 'E', 'B', 8, flagsAuto, EPOCH_NORMAL, t, t, null, null)
            emitCase(b, out, "ENGLISH_LATIN", 'E', 'B', 8, flagsPlain, EPOCH_NORMAL, t, t, null, null)
            emitCase(b, out, "ENGLISH_LATIN", 'E', 'B', 8, flagsAutoOv, EPOCH_NORMAL, t, t, null, null)
            emitCase(b, out, "ENGLISH_LATIN", 'E', 'B', 8, flagsNoAuto, EPOCH_NORMAL, t, t, null, null)
        }

        // English next-word prediction after space (and no trailing space -> empty)
        val nextSeeds = listOf(
            "good", "thank", "how", "happy", "see", "let", "please", "in", "on", "at",
            "the", "my", "your", "this", "that", "very", "have", "will", "can", "do",
            "we", "you", "they", "i", "it", "not", "all", "new", "best", "first",
        )
        for (w in nextSeeds) {
            emitCase(b, out, "ENGLISH_LATIN", 'E', 'B', 8, flagsAuto, EPOCH_NORMAL, "", "$w ", null, null)
            emitCase(b, out, "ENGLISH_LATIN", 'E', 'B', 8, flagsAutoOv, EPOCH_NORMAL, "", "$w ", null, null)
            emitCase(b, out, "ENGLISH_LATIN", 'E', 'B', 8, flagsAuto, EPOCH_NORMAL, "", w, null, null)
        }
    }

    private fun emitCase(
        b: EngineBundle,
        out: DualWriter,
        category: String,
        mode: Char,
        translitMode: Char,
        maxCand: Int,
        flags: Int,
        epochDay: Long,
        composing: String,
        textBefore: String,
        prev: String?,
        prevPrev: String?,
    ) {
        val (autoIdx, candidates) = runKotlinEngine(
            b = b,
            mode = mode,
            translitMode = translitMode,
            maxCand = maxCand,
            flags = flags,
            epochDay = epochDay,
            composing = composing,
            textBefore = textBefore,
            explicitPrev = prev,
            explicitPrevPrev = prevPrev,
        )

        val sb = StringBuilder(256)
        sb.append("CASE\t").append(category)
            .append('\t').append(mode)
            .append('\t').append(translitMode)
            .append('\t').append(maxCand)
            .append('\t').append(flags.toString(16))
            .append('\t').append(epochDay)
            .append('\t').append(esc(composing))
            .append('\t').append(esc(textBefore))
            .append('\t').append(escOpt(prev))
            .append('\t').append(escOpt(prevPrev))
            .append('\t').append(autoIdx ?: -1)
            .append('\t')
        for ((i, c) in candidates.withIndex()) {
            if (i > 0) sb.append("||")
            sb.append(escField(c.text))
                .append('|').append(c.kind)
                .append('|').append(if (c.isAutoCommit) '1' else '0')
                .append('|').append(if (c.isVerbatim) '1' else '0')
                .append('|').append(if (c.isEligibleForUserRemoval) '1' else '0')
                .append('|').append(escOptField(c.secondaryText))
                .append('|').append(escOptField(c.rawTypedText))
                .append('|').append(String.format(Locale.ROOT, "%.6f", c.confidence))
        }
        out.emitCase(category, sb.toString())
    }

    private fun runKotlinEngine(
        b: EngineBundle,
        mode: Char,
        translitMode: Char,
        maxCand: Int,
        flags: Int,
        epochDay: Long,
        composing: String,
        textBefore: String,
        explicitPrev: String?,
        explicitPrevPrev: String?,
    ): Pair<Int?, List<ExpectedCandidate>> {
        val sensitive = (flags and FLAG_SENSITIVE) != 0
        val allowSuggestions = (flags and FLAG_SUGGESTIONS) != 0
        if (sensitive || !allowSuggestions) {
            return null to emptyList()
        }

        val limit = maxCand.coerceIn(1, 16)
        val canUsePersonal = (flags and FLAG_PERSONAL) != 0
        val allowAutoCommit = (flags and FLAG_AUTO_COMMIT) != 0
        val allowLm = (flags and FLAG_LM) != 0
        val allowOffensive = (flags and FLAG_OFFENSIVE) != 0
        val autocorrectOptIn = (flags and FLAG_AUTOCORRECT_OPT_IN) != 0
        val devaDigits = (flags and FLAG_DEVA_DIGITS) != 0

        val overlay = if (canUsePersonal) b.overlay else null
        val lm = if (allowLm) b.typingLm else null
        val composingBlank = composing.isBlank()

        val (prevWord, prevPrevWord) = resolvePreviousWords(
            mode = mode,
            composing = composing,
            composingBlank = composingBlank,
            textBefore = textBefore,
            explicitPrev = explicitPrev,
            explicitPrevPrev = explicitPrevPrev,
        )

        var candidates: List<ExpectedCandidate> = when (mode) {
            'R' -> {
                if (composingBlank) {
                    if (textBefore.endsWith(' ') && prevWord != null) {
                        b.predictor.predictNextWords(
                            previousNepaliWord = prevWord,
                            maxCandidates = limit,
                            overlay = overlay,
                            allowPossiblyOffensive = allowOffensive,
                            previousPreviousNepaliWord = prevPrevWord,
                            languageModel = lm,
                        ).map { c ->
                            ExpectedCandidate(
                                text = c.text,
                                kind = 'W',
                                isAutoCommit = false,
                                isVerbatim = c.isVerbatim,
                                isEligibleForUserRemoval = !c.isVerbatim,
                                secondaryText = null,
                                rawTypedText = null,
                                confidence = c.confidence.coerceIn(0.0, 1.0),
                            )
                        }
                    } else {
                        emptyList()
                    }
                } else {
                    val translit = if (translitMode == 'N') b.translitNepaliOnly else b.translitBilingual
                    val raw = translit.transliterate(
                        romanizedWord = composing,
                        previousNepaliWord = prevWord,
                        maxCandidates = limit,
                        overlay = overlay,
                        allowPossiblyOffensive = allowOffensive,
                        englishEngine = b.english,
                        previousPreviousNepaliWord = prevPrevWord,
                        languageModel = lm,
                    )
                    val row = raw.map { c ->
                        ExpectedCandidate(
                            text = c.text,
                            kind = 'W',
                            isAutoCommit = allowAutoCommit && c.isAutoCommit,
                            isVerbatim = c.isVerbatim,
                            isEligibleForUserRemoval = !c.isVerbatim,
                            secondaryText = romanizedSecondaryText(c.text, composing, c.isVerbatim),
                            rawTypedText = composing.takeIf { !c.isVerbatim },
                            confidence = c.confidence.coerceIn(0.0, 1.0),
                        )
                    }.toMutableList()
                    val digits = if (devaDigits) NepaliNumberEngine.devanagariDigits(composing) else null
                    if (digits != null && row.isNotEmpty() && row.size < limit) {
                        row.add(
                            ExpectedCandidate(
                                text = digits,
                                kind = 'N',
                                isAutoCommit = false,
                                isVerbatim = false,
                                isEligibleForUserRemoval = false,
                                secondaryText = null,
                                rawTypedText = null,
                                confidence = 0.0,
                            ),
                        )
                    }
                    row
                }
            }

            'D' -> {
                if (!composingBlank) {
                    val completions = b.predictor.predictCompletions(
                        devanagariPrefix = composing,
                        previousNepaliWord = prevWord,
                        maxCandidates = limit,
                        overlay = overlay,
                        allowPossiblyOffensive = allowOffensive,
                        previousPreviousNepaliWord = prevPrevWord,
                    )
                    val combined = LinkedHashMap<String, TransliterationCandidate>()
                    for (c in completions) combined[c.text] = c
                    if (composing.length >= 2 && !b.autocorrect.isValidWord(composing, overlay)) {
                        val corrs = b.autocorrect.corrections(
                            typed = composing,
                            maxCandidates = limit,
                            allowPossiblyOffensive = allowOffensive,
                            overlay = overlay,
                        )
                        for (c in corrs) {
                            if (c.word != composing && !combined.containsKey(c.word)) {
                                combined[c.word] = TransliterationCandidate(
                                    text = c.word,
                                    confidence = c.confidence,
                                    isAutoCommit = false,
                                    isVerbatim = false,
                                )
                            }
                        }
                    }
                    combined.values.take(limit).map { c ->
                        ExpectedCandidate(
                            text = c.text,
                            kind = 'W',
                            isAutoCommit = false,
                            isVerbatim = c.isVerbatim,
                            isEligibleForUserRemoval = !c.isVerbatim,
                            secondaryText = null,
                            rawTypedText = composing.takeIf { c.text != it },
                            confidence = c.confidence.coerceIn(0.0, 1.0),
                        )
                    }
                } else if (textBefore.endsWith(' ') && prevWord != null) {
                    b.predictor.predictNextWords(
                        previousNepaliWord = prevWord,
                        maxCandidates = limit,
                        overlay = overlay,
                        allowPossiblyOffensive = allowOffensive,
                        previousPreviousNepaliWord = prevPrevWord,
                        languageModel = lm,
                    ).map { c ->
                        ExpectedCandidate(
                            text = c.text,
                            kind = 'W',
                            isAutoCommit = false,
                            isVerbatim = c.isVerbatim,
                            isEligibleForUserRemoval = !c.isVerbatim,
                            secondaryText = null,
                            rawTypedText = null,
                            confidence = c.confidence.coerceIn(0.0, 1.0),
                        )
                    }
                } else {
                    emptyList()
                }
            }

            'E' -> {
                if (composingBlank && !textBefore.endsWith(' ')) {
                    emptyList()
                } else {
                    b.english.suggest(
                        composing = composing,
                        previousWord = prevWord,
                        maxCandidates = limit,
                        allowPossiblyOffensive = allowOffensive,
                        autocorrectEnabled = allowAutoCommit && autocorrectOptIn,
                        overlay = overlay,
                    ).map { c ->
                        ExpectedCandidate(
                            text = c.text,
                            kind = 'W',
                            isAutoCommit = allowAutoCommit && c.isAutoCommit,
                            isVerbatim = c.isVerbatim,
                            isEligibleForUserRemoval = !c.isVerbatim,
                            secondaryText = null,
                            rawTypedText = composing.takeIf {
                                !composingBlank && !c.isVerbatim && !c.text.equals(it, ignoreCase = true)
                            },
                            confidence = c.confidence.coerceIn(0.0, 1.0),
                        )
                    }
                }
            }

            else -> error("Unknown mode: $mode")
        }

        // DateSuggestionRow placement mirroring NlpManager + DateSuggestionRow.kt
        if (!composingBlank) {
            val isTransliterated = mode == 'R'
            val englishOnly = mode == 'E'
            val reading = if (isTransliterated) candidates.firstOrNull()?.text else null
            val adDate = BikramSambatCalendar.adFromEpochDay(epochDay)
            val dateStrings = DateSuggestions.forWord(composing, adDate, englishOnly, reading)
            if (dateStrings.isNotEmpty()) {
                val dates = dateStrings.map { d ->
                    ExpectedCandidate(
                        text = d,
                        kind = 'D',
                        isAutoCommit = false,
                        isVerbatim = false,
                        isEligibleForUserRemoval = false,
                        secondaryText = null,
                        rawTypedText = null,
                        confidence = 0.0,
                    )
                }
                val firstIdx = candidates.indexOfFirst { isTransliterated || it.text == composing }
                val orderedWords = if (firstIdx >= 0) {
                    val first = candidates[firstIdx]
                    val rest = candidates.filterIndexed { i, _ -> i != firstIdx }
                    listOf(first) + rest
                } else {
                    val fallback = ExpectedCandidate(
                        text = composing,
                        kind = 'W',
                        isAutoCommit = false,
                        isVerbatim = true,
                        isEligibleForUserRemoval = false,
                        secondaryText = null,
                        rawTypedText = null,
                        confidence = 0.0,
                    )
                    listOf(fallback) + candidates
                }
                candidates = DateSuggestions.insertInto(orderedWords, dates)
            }
        }

        val autoIdx = candidates.indexOfFirst { it.isAutoCommit }.takeIf { it >= 0 }
        return autoIdx to candidates
    }

    private fun resolvePreviousWords(
        mode: Char,
        composing: String,
        composingBlank: Boolean,
        textBefore: String,
        explicitPrev: String?,
        explicitPrevPrev: String?,
    ): Pair<String?, String?> {
        if (explicitPrev != null) return explicitPrev to explicitPrevPrev
        if (textBefore.isEmpty()) return null to null
        val comp = if (composingBlank) "" else composing
        return when (mode) {
            'R' -> romanizedPreviousTwoWords(textBefore, comp)
            'D' -> NepaliTypingContext.previousTwoWords(textBefore, comp)
            'E' -> latinPreviousWord(textBefore, comp) to null
            else -> null to null
        }
    }

    private fun isDevanagariWordChar(ch: Char): Boolean {
        val cp = ch.code
        return (cp in 0x0900..0x097F && cp != 0x0964 && cp != 0x0965) ||
            cp == 0x200C || cp == 0x200D
    }

    private fun romanizedPreviousTwoWords(textBefore: String, composing: String): Pair<String?, String?> {
        val before = textBefore.removeSuffix(composing)
        if (composing.isEmpty() || before.isEmpty() || !isDevanagariWordChar(before.last())) {
            return NepaliTypingContext.previousTwoWords(textBefore, composing)
        }
        return NepaliTypingContext.previousTwoWords(before.dropLastWhile { isDevanagariWordChar(it) })
    }

    private fun latinPreviousWord(textBefore: String, composing: String): String? {
        val prefix = textBefore.removeSuffix(composing).trimEnd()
        if (prefix.isEmpty()) return null
        val lastBreak = prefix.lastIndexOfAny(charArrayOf(' ', '\n', '\t', '.', ',', '?', '!', '।'))
        val token = if (lastBreak >= 0) prefix.substring(lastBreak + 1) else prefix
        return token.takeIf { it.isNotBlank() }
    }

    private fun romanizedSecondaryText(candidateText: String, rawTyped: String, isVerbatim: Boolean): String? {
        if (isVerbatim) return null
        val primary = candidateText.trim()
        val secondary = rawTyped.trim()
        if (secondary.isEmpty()) return null
        if (secondary.equals(primary, ignoreCase = true)) return null
        if (primary.startsWith(secondary, ignoreCase = true)) return null
        return secondary
    }

    private fun esc(s: String): String = buildString(s.length) {
        for (c in s) {
            when (c) {
                '\\' -> append("\\\\")
                '\t' -> append("\\t")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                else -> append(c)
            }
        }
    }

    private fun escOpt(s: String?): String = if (s == null) "\\N" else esc(s)

    private fun escField(s: String): String = buildString(s.length) {
        for (c in s) {
            when (c) {
                '\\' -> append("\\\\")
                '\t' -> append("\\t")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '|' -> append("\\p")
                else -> append(c)
            }
        }
    }

    private fun escOptField(s: String?): String = if (s == null) "\\N" else escField(s)

    private fun propOrEnv(prop: String, env: String): String =
        (System.getProperty(prop) ?: System.getenv(env))?.trim().orEmpty()

    private fun findRepoRoot(): File =
        generateSequence(File("").absoluteFile) { it.parentFile }
            .first { File(it, "settings.gradle.kts").isFile }

    private fun openWriter(file: File): BufferedWriter =
        BufferedWriter(OutputStreamWriter(FileOutputStream(file), StandardCharsets.UTF_8), 1 shl 18)
}
