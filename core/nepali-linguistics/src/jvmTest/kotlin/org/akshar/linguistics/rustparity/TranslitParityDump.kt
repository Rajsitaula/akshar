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

import org.akshar.linguistics.AksharBinaryLexicon
import org.akshar.linguistics.AksharDictionaryLoader
import org.akshar.linguistics.DevanagariDeletionEngine
import org.akshar.linguistics.DevanagariScript
import org.akshar.linguistics.DevanagariTextNormalizer
import org.akshar.linguistics.DevanagariUnicodeComposer
import org.akshar.linguistics.EnglishWordEngine
import org.akshar.linguistics.NepaliCoreLexicon
import org.akshar.linguistics.NepaliMorphologyEngine
import org.akshar.linguistics.NepaliOrthography
import org.akshar.linguistics.NepaliPhonetics
import org.akshar.linguistics.NepaliTypingContext
import org.akshar.linguistics.NikitInspiredEnhancements
import org.akshar.linguistics.PhoneticSyllableLattice
import org.akshar.linguistics.PreetiHalfShiftKeyMapper
import org.akshar.linguistics.RomanizedNepaliTransliterator
import org.akshar.linguistics.RomanizedSentenceTransliterator
import org.akshar.linguistics.TransliterationEnhancementConfig
import org.akshar.linguistics.UserLexiconOverlay
import org.akshar.linguistics.lm.AklmFiles
import org.akshar.linguistics.lm.NepaliLanguageModel
import org.akshar.linguistics.lm.NepaliTypingLanguageModel
import org.akshar.linguistics.lm.TypingLanguageModelConfig
import org.akshar.linguistics.morph.NepaliMorphology
import org.akshar.linguistics.numbers.CurrencyForm
import org.akshar.linguistics.numbers.DigitSystem
import org.akshar.linguistics.numbers.LargeNumberForm
import org.akshar.linguistics.numbers.NepaliNumberEngine
import org.akshar.linguistics.numbers.NumberOptions
import org.akshar.linguistics.numbers.NumberStyle
import org.akshar.linguistics.numbers.PercentForm
import org.akshar.linguistics.numbers.TimeForm
import java.io.BufferedWriter
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStreamWriter
import java.nio.charset.StandardCharsets
import kotlin.random.Random
import kotlin.test.Test

/**
 * Opt-in JVM parity exporter for the Rust `akshar-core::translit` subsystem.
 *
 * Does nothing unless `akshar.translit.parity.dir` (or `AKSHAR_TRANSLIT_PARITY_DIR`) is set.
 * Optionally also emits a compact CI sample (< 200 KB) when `akshar.translit.sample.dir` (or
 * `AKSHAR_TRANSLIT_SAMPLE_DIR`) is set, and Kotlin hot-path timings when `akshar.translit.bench`
 * is `"true"`.
 */
class TranslitParityDump {

    @Test
    fun exportTranslitParityIfEnabled() {
        val outDirPath = propOrEnv("akshar.translit.parity.dir", "AKSHAR_TRANSLIT_PARITY_DIR")
        val sampleDirPath = propOrEnv("akshar.translit.sample.dir", "AKSHAR_TRANSLIT_SAMPLE_DIR")
        val runBench = propOrEnv("akshar.translit.bench", "AKSHAR_TRANSLIT_BENCH") == "true"
        if (outDirPath.isEmpty() && sampleDirPath.isEmpty() && !runBench) return

        val repoRoot = generateSequence(File("").absoluteFile) { it.parentFile }
            .first { File(it, "settings.gradle.kts").isFile }
        val dictDir = repoRoot.resolve("app/src/main/assets/ime/dict")
        val lmFile = repoRoot.resolve(
            "app/src/main/assets/ime/lm/ne_NP/open-sa/ne-open-sa-3g-p1e-6g.aklm",
        )

        val akdBytes = dictDir.resolve("ne_NP/akshar_ne_v1.akd").readBytes()
        val aliasesTsv = dictDir.resolve("ne_NP/akshar_ne_aliases_v1.tsv").readText()
        val romanTsv = dictDir.resolve("ne_NP/akshar_ne_roman_v1.tsv").readText()
        val enTsv = dictDir.resolve("en_US/akshar_en_v1.tsv").readText()
        val namesText = dictDir.resolve("names/akshar_names_v1.txt").readText()

        val lexicon = AksharDictionaryLoader.attachAliases(
            AksharDictionaryLoader.loadNepaliBinaryLexicon(akdBytes),
            aliasesTsv,
            romanTsv,
        ).also { it.warmUpIndexes() }
        val binary = requireNotNull(lexicon.binaryIndex)
        val english = EnglishWordEngine.fromTsv(enTsv, namesText = namesText)
        val lm = AklmFiles.map(lmFile, verifyChecksum = true)

        val allDictWords = dictDir.resolve("ne_NP/akshar_ne_v1.tsv").useLines { lines ->
            lines.drop(1).map { it.substringBefore('\t') }.filter { it.isNotEmpty() }.toList()
        }
        val listedRomanRows = romanTsv.lineSequence().drop(1)
            .map { it.substringBefore('\t') }.filter { it.isNotEmpty() }.toList()
        val namesList = namesText.lineSequence()
            .filter { it.isNotEmpty() && !it.startsWith("#") }.toList()
        val englishWords = enTsv.lineSequence().drop(1)
            .map { it.substringBefore('\t') }.filter { it.isNotEmpty() }.toList()

        val overlays = buildOverlays()
        val coreIndex = CoreLookupMirror(lexicon, binary)

        if (outDirPath.isNotEmpty()) {
            val outDir = File(outDirPath).apply { mkdirs() }
            exportAll(
                dir = outDir,
                compact = false,
                lexicon = lexicon,
                coreIndex = coreIndex,
                english = english,
                lm = lm,
                overlays = overlays,
                allDictWords = allDictWords,
                listedRomanRows = listedRomanRows,
                namesList = namesList,
                englishWords = englishWords,
            )
        }

        if (sampleDirPath.isNotEmpty()) {
            val sampleDir = File(sampleDirPath).apply { mkdirs() }
            exportAll(
                dir = sampleDir,
                compact = true,
                lexicon = lexicon,
                coreIndex = coreIndex,
                english = english,
                lm = lm,
                overlays = overlays,
                allDictWords = allDictWords,
                listedRomanRows = listedRomanRows,
                namesList = namesList,
                englishWords = englishWords,
            )
        }

        if (runBench) {
            runKotlinTimings(
                lexicon = lexicon,
                english = english,
                allDictWords = allDictWords,
                listedRomanRows = listedRomanRows,
            )
        }
    }

    private fun propOrEnv(prop: String, env: String): String =
        (System.getProperty(prop) ?: System.getenv(env))?.trim().orEmpty()

    private fun openWriter(file: File): BufferedWriter =
        BufferedWriter(OutputStreamWriter(FileOutputStream(file), StandardCharsets.UTF_8), 1 shl 18)

    private fun esc(s: String): String {
        val sb = StringBuilder(s.length)
        for (c in s) {
            when (c) {
                '\\' -> sb.append("\\\\")
                '\t' -> sb.append("\\t")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\u0000' -> sb.append("\\0")
                else -> sb.append(c)
            }
        }
        return sb.toString()
    }

    private fun dblHex(v: Double): String = java.lang.Double.doubleToRawLongBits(v).toULong().toString(16)

    private fun buildOverlays(): List<UserLexiconOverlay?> {
        val empty = UserLexiconOverlay()
        val filled = UserLexiconOverlay().apply {
            addWord("अक्षर", 500, "ne")
            addWord("काठमाडौंकै", 450, "ne")
            addWord("Akshar", 500, "ne")
            addWord("CustomEn", 500, "en")
            addWord("नेपालीनाम", 600, "ne")
            addLearnedWord("सिटौला", 320, "ne", confirmCount = 4, lastUsedEpochDay = 20_818L)
            addShortcut("नम", "नमस्ते, आरामै हुनुहुन्छ?")
            addShortcut("adr", "काठमाडौँ, नेपाल")
            blockWord("बदमास")
            blockWord("सालो")
            recordRejection("ramro", "रामो", isPrivateSession = false)
            recordRejection("ramro", "रामो", isPrivateSession = false)
            repeat(3) {
                recordCommittedWord("नेपाल")
                recordCommittedBigram("मेरो", "नेपाल")
            }
            recordRomanizedPreference("messi", "मेसी", isVerbatim = false, epochDay = 20_818L)
            recordRomanizedPreference("messi", "मेसी", isVerbatim = false, epochDay = 20_818L)
            recordRomanizedPreference("messi", "मेसी", isVerbatim = false, epochDay = 20_818L)
            recordRomanizedPreference("ghar", "ghar", isVerbatim = true, epochDay = 20_818L)
            recordRomanizedPreference("ghar", "ghar", isVerbatim = true, epochDay = 20_818L)
            recordRomanizedPreference("ghar", "ghar", isVerbatim = true, epochDay = 20_818L)
            recordRomanizedPreference("office", "अफिस", isVerbatim = false, epochDay = 20_818L)
            recordRomanizedPreference("office", "अफिस", isVerbatim = false, epochDay = 20_818L)
            recordRomanizedPreference("office", "अफिस", isVerbatim = false, epochDay = 20_818L)
            // Single pick preference (must not promote above top candidate)
            recordRomanizedPreference("katha", "कता", isVerbatim = false, epochDay = 20_818L)
        }
        return listOf(null, empty, filled)
    }

    @Suppress("LongParameterList")
    private fun exportAll(
        dir: File,
        compact: Boolean,
        lexicon: NepaliCoreLexicon,
        coreIndex: CoreLookupMirror,
        english: EnglishWordEngine,
        lm: NepaliLanguageModel,
        overlays: List<UserLexiconOverlay?>,
        allDictWords: List<String>,
        listedRomanRows: List<String>,
        namesList: List<String>,
        englishWords: List<String>,
    ) {
        val rng = Random(20270101)
        val counts = LinkedHashMap<String, Int>()

        counts["unicode"] = exportUnicode(File(dir, "unicode.tsv"), compact, allDictWords, rng)
        counts["phonetics"] = exportPhonetics(File(dir, "phonetics.tsv"), compact, allDictWords, rng)
        counts["lattice"] = exportLattice(File(dir, "lattice.tsv"), compact, allDictWords, rng)
        counts["numbers"] = exportNumbers(File(dir, "numbers.tsv"), compact, allDictWords, rng)
        counts["nikit"] = exportNikit(File(dir, "nikit.tsv"), compact, allDictWords, rng)

        val (tcCount, fixCount) = exportTransliterator(
            casesFile = File(dir, "translit_cases.tsv"),
            fixtureFile = File(dir, "translit_fixture.tsv"),
            compact = compact,
            lexicon = lexicon,
            coreIndex = coreIndex,
            english = english,
            lm = lm,
            overlays = overlays,
            allDictWords = allDictWords,
            listedRomanRows = listedRomanRows,
            namesList = namesList,
            englishWords = englishWords,
            rng = rng,
        )
        counts["translit_cases"] = tcCount
        counts["translit_fixture_rows"] = fixCount

        println("TRANSLIT_PARITY_EXPORT dir=${dir.absolutePath} compact=$compact")
        for ((k, v) in counts) println("  $k=$v")
    }

    // -------------------------------------------------------------------------
    // Area 1: Unicode, Composer, Deletion
    // -------------------------------------------------------------------------

    private fun exportUnicode(
        file: File,
        compact: Boolean,
        allDictWords: List<String>,
        rng: Random,
    ): Int {
        var n = 0
        openWriter(file).use { w ->
            val dictSlice = if (compact) allDictWords.take(15) else allDictWords
            val brokenSeeds = generateBrokenDevanagari(if (compact) 15 else 5_000, rng)
            for (word in dictSlice + brokenSeeds) {
                val nd = DevanagariUnicodeComposer.normalizeDevanagari(word)
                val er = DevanagariUnicodeComposer.toPreferredEyelashRa(word)
                val nw = DevanagariTextNormalizer.normalizeWord(word)
                val dw = DevanagariTextNormalizer.dropViramaAfterMatra(word)
                val hv = if (DevanagariTextNormalizer.hasViramaAfterMatra(word)) "1" else "0"
                w.write("NORM\t${esc(word)}\t${esc(nd)}\t${esc(er)}\t${esc(nw)}\t${esc(dw)}\t$hv\n")
                n++
            }

            val textCount = if (compact) 10 else 2_000
            for (i in 0 until textCount) {
                val s = randomDevaText(brokenSeeds, rng, i)
                val out = DevanagariTextNormalizer.normalizeText(s)
                w.write("NORMTEXT\t${esc(s)}\t${esc(out)}\n")
                n++
            }

            val composeCount = if (compact) 25 else 25_000
            val composeInputs = generateComposeCases(composeCount, rng)
            for (c in composeInputs) {
                val act = DevanagariUnicodeComposer.compose(c.prec, c.ins, c.ikar, c.full)
                val ik = if (c.ikar) "1" else "0"
                val fl = if (c.full) "1" else "0"
                w.write(
                    "COMPOSE\t${esc(c.prec)}\t${esc(c.ins)}\t$ik\t$fl\t" +
                        "${act.deleteCharsBeforeCursor}\t${esc(act.insertText)}\n",
                )
                n++
            }

            val preetiCount = if (compact) 12 else 5_000
            val preetiSeeds = listOf(
                "g]kfn", "gd:t]", "lsg", "lIf", "0f", "if", "If", "cf]", "cf}", "P]",
                "km", "Km", "em", "Em", "pm", "qm", "Qm", "lkm", "lem", "lqm", "lQm",
                "wd{", "O{", "..", "g]kfnL", "s'g}", "ljBfno", "zAb", "sfo{",
            )
            val allPreetiKeys = (PreetiHalfShiftKeyMapper.normalKeys + PreetiHalfShiftKeyMapper.shiftKeys)
            for (i in 0 until preetiCount) {
                val seq = if (i < preetiSeeds.size) {
                    preetiSeeds[i]
                } else {
                    val len = rng.nextInt(1, 24)
                    buildString(len) {
                        repeat(len) {
                            if (rng.nextInt(10) == 0) append(' ')
                            else append(allPreetiKeys[rng.nextInt(allPreetiKeys.size)])
                        }
                    }
                }
                val typed = PreetiHalfShiftKeyMapper.typeSequence(seq)
                w.write("PREETI_SEQ\t${esc(seq)}\t${esc(typed)}\n")
                n++
            }

            val delCount = if (compact) 25 else 20_000
            val delInputs = generateDeletionInputs(delCount, allDictWords, rng)
            for (s in delInputs) {
                val plan = DevanagariDeletionEngine.charsToDeleteBeforeCursor(s)
                val pStr = plan?.toString() ?: "NONE"
                w.write("DELETE\t${esc(s)}\t$pStr\n")
                n++
            }

            val aksharaCount = if (compact) 25 else 20_000
            for (i in 0 until aksharaCount) {
                val s = delInputs[i % delInputs.size]
                val cursor = when (i % 5) {
                    0 -> 0
                    1 -> s.length
                    2 -> s.length + 3
                    else -> if (s.isEmpty()) 0 else rng.nextInt(0, s.length + 1)
                }
                val prev = DevanagariDeletionEngine.previousAksharaBoundary(s, cursor)
                val next = DevanagariDeletionEngine.nextAksharaBoundary(s, cursor)
                w.write("AKSHARA\t${esc(s)}\t$cursor\t$prev\t$next\n")
                n++
            }
        }
        return n
    }

    private data class ComposeCase(val prec: String, val ins: String, val ikar: Boolean, val full: Boolean)

    private fun generateBrokenDevanagari(count: Int, rng: Random): List<String> {
        val fixed = listOf(
            "",
            "नमस्ते",
            "काठमाडौँ",
            "गर्‍यो",
            "गऱ्यो",
            "क़ख़ग़ज़ड़ढ़फ़य़",
            "\u0928\u093C",
            "\u0930\u093C",
            "\u0933\u093C",
            "\u0929\u093C",
            "\u0915\u0902\u093E\u093C",
            "\u0915\u0951\u0902\u093E\u093C",
            "\u0915\u094D\u094D\u0915",
            "गरि्यो",
            "गर्ि",
            "अा",
            "आे",
            "आै",
            "एे",
            "काे",
            "काै",
            "ि",
            "्",
            "ँ",
            "क\u200D",
            "क\u200C",
            "क\u094D\u200Dख",
            "क\u094D\u200Cख",
            "😀नमस्ते",
            "hello world 123",
            "क".repeat(120),
        )
        val out = ArrayList<String>(count)
        out.addAll(fixed)
        val pool = charArrayOf(
            'क', 'ख', 'ग', 'न', 'र', 'ळ', 'य', 'अ', 'आ', 'इ', 'ए', '\u0958', '\u0959', '\u095B', 'ऱ', 'ऩ', 'ऴ',
            'ा', 'ि', 'ी', 'ु', 'ू', 'े', 'ै', 'ो', 'ौ', 'ृ', '्', 'ँ', 'ं', 'ः', '़', '\u0951',
            '\uA8E0', '\u200D', '\u200C', 'a', '1', ' ',
        )
        while (out.size < count) {
            val len = rng.nextInt(1, 20)
            val sb = StringBuilder(len)
            repeat(len) { sb.append(pool[rng.nextInt(pool.size)]) }
            out.add(sb.toString())
        }
        return out
    }

    private fun randomDevaText(words: List<String>, rng: Random, idx: Int): String {
        if (idx == 0) return ""
        if (idx == 1) return "   \t\u00A0\u2009\u202F\u3000  "
        if (idx == 2) return "  गरि्यो\u00A0\u00A0गऱ्यो \n  अा\u3000काे  "
        val parts = rng.nextInt(1, 8)
        val seps = arrayOf(" ", "  ", "\t", "\u00A0", "\u2009", "\u202F", "\u3000", "\n", " \n ")
        return buildString {
            if (rng.nextBoolean()) append(seps[rng.nextInt(seps.size)])
            for (p in 0 until parts) {
                if (p > 0) append(seps[rng.nextInt(seps.size)])
                append(words[rng.nextInt(words.size)])
            }
            if (rng.nextBoolean()) append(seps[rng.nextInt(seps.size)])
        }
    }

    private fun generateComposeCases(count: Int, rng: Random): List<ComposeCase> {
        val out = ArrayList<ComposeCase>(count)
        val fixed = listOf(
            ComposeCase("", "", false, false),
            ComposeCase("क", "ि", false, false),
            ComposeCase("क", "ि", true, false),
            ComposeCase("क", "ि", true, true),
            ComposeCase("व्य", "ि", true, false),
            ComposeCase("व्य\u200Cि", "क", true, false),
            ComposeCase("ि", "क्ष", true, false),
            ComposeCase("सि", "्", true, false),
            ComposeCase("स्ि", "त", true, false),
            ComposeCase("क्", "्", false, false),
            ComposeCase("क्", "्र", false, false),
            ComposeCase("स्ि", "्", true, false),
            ComposeCase("क\u0902", "ा", false, false),
            ComposeCase("न", "़", false, false),
            ComposeCase("😀\u0902", "ा", false, false),
            ComposeCase("प", PreetiHalfShiftKeyMapper.HOOK_STRING, false, false),
            ComposeCase("प", PreetiHalfShiftKeyMapper.HOOK_STRING, true, true),
            ComposeCase("पि", PreetiHalfShiftKeyMapper.HOOK_STRING, true, true),
            ComposeCase("त्रि", PreetiHalfShiftKeyMapper.HOOK_STRING, true, true),
            ComposeCase("त्ति", PreetiHalfShiftKeyMapper.HOOK_STRING, true, true),
            ComposeCase("प्", PreetiHalfShiftKeyMapper.HOOK_STRING, true, true),
            ComposeCase("भ्", PreetiHalfShiftKeyMapper.HOOK_STRING, true, true),
            ComposeCase("उ", PreetiHalfShiftKeyMapper.HOOK_STRING, true, true),
            ComposeCase("धम", "र्", true, true),
            ComposeCase("इ", "र्", true, true),
            ComposeCase("धर्म", "र्", true, true),
            ComposeCase("क्", "ा", true, true),
            ComposeCase("क्ि", "ा", true, true),
            ComposeCase("अ", "ा", true, true),
            ComposeCase("आ", "े", true, true),
            ComposeCase("आ", "ै", true, true),
            ComposeCase("ए", "े", true, true),
            ComposeCase("का", "े", true, true),
            ComposeCase("का", "ै", true, true),
            ComposeCase("के", "ा", true, true),
            ComposeCase("कै", "ा", true, true),
            ComposeCase("।", "।", true, true),
        )
        out.addAll(fixed)
        val precs = arrayOf(
            "", "क", "क्", "कि", "क्ि", "क\u200Cि", "क्\u200Cि", "ि", "प", "प्", "पि", "भ", "भ्",
            "त्र", "त्रि", "त्त", "उ", "अ", "आ", "इ", "ए", "का", "के", "कै", "क\u0902", "धम",
            "धर्म", "न", "र", "।", "नमस्ते", "😀", "😀\u0902", "व्य", "व्य\u200Cि", "क\u093C",
            "क\u093C्", "क\u093Cि",
        )
        val insList = arrayOf(
            "", "क", "ख", "त", "र", "क्ष", "त्र", "ज्ञ", "ा", "ि", "ी", "े", "ै", "ो", "्", "्र",
            "र्", "ं", "ँ", "़", "\u0951", "।", PreetiHalfShiftKeyMapper.HOOK_STRING, "\u200D",
            "\u200C", "a", "😀",
        )
        while (out.size < count) {
            val prec = precs[rng.nextInt(precs.size)] +
                if (rng.nextInt(3) == 0) precs[rng.nextInt(precs.size)] else ""
            val ins = insList[rng.nextInt(insList.size)]
            val ikar = rng.nextBoolean()
            val full = rng.nextBoolean()
            out.add(ComposeCase(prec, ins, ikar, full))
        }
        return out
    }

    private fun generateDeletionInputs(count: Int, dict: List<String>, rng: Random): List<String> {
        val out = ArrayList<String>(count)
        out.addAll(
            listOf(
                "", "क", "कि", "क्", "क्\u200D", "क्\u200C", "क\u200D", "क\u200C", "व्य\u200Cि",
                "क्\u200Cि", "\u200Cि", "नमस्ते", "क्षत्रिय", "गर्‍यो", "abc", "😀", "क😀ख",
                "😀\u200D😀", "🇳🇵", "क\u093C्\u200Dख\u093Cिं",
            ),
        )
        val extras = arrayOf(
            "क", "ख", "ग", "र", "य", "्", "ि", "ा", "ं", "ँ", "़", "\u200D", "\u200C", "a", " ",
            "😀", "🇳🇵",
        )
        while (out.size < count) {
            if (rng.nextBoolean() && dict.isNotEmpty()) {
                val w = dict[rng.nextInt(dict.size)]
                out.add(if (rng.nextInt(4) == 0) "$w${extras[rng.nextInt(extras.size)]}" else w)
            } else {
                val len = rng.nextInt(1, 14)
                out.add(buildString { repeat(len) { append(extras[rng.nextInt(extras.size)]) } })
            }
        }
        return out
    }

    // -------------------------------------------------------------------------
    // Area 2: Phonetics
    // -------------------------------------------------------------------------

    private fun exportPhonetics(
        file: File,
        compact: Boolean,
        allDictWords: List<String>,
        rng: Random,
    ): Int {
        var n = 0
        openWriter(file).use { w ->
            val dictSlice = if (compact) allDictWords.take(20) else allDictWords
            val extraDeva = listOf(
                "", "नमस्ते", "काठमाडौं", "ज्ञान", "क्षत्रिय", "क़ख़ग़ज़ड़ढ़फ़य़", "१२३४५६७८९०",
                "ॐ", "अः", "गर्‍यो", "क\u094D\u200Dख", "ABCxyz", "😀", "नमस्ते".repeat(20),
            )
            for (word in dictSlice + extraDeva) {
                val rom = NepaliPhonetics.romanize(word)
                w.write("ROMANIZE\t${esc(word)}\t${esc(rom)}\n")
                n++
            }

            val looseCount = if (compact) 25 else 25_000
            val latinPool = generateLatinWords(looseCount, allDictWords, rng)
            for (lat in latinPool) {
                val lk = NepaliPhonetics.looseKey(lat)
                val lks = NepaliPhonetics.looseKeys(lat).joinToString(",")
                val sk = NepaliPhonetics.skeleton(lk)
                w.write("LOOSE\t${esc(lat)}\t${esc(lk)}\t${esc(lks)}\t${esc(sk)}\n")
                n++
            }

            val fidCount = if (compact) 25 else 25_000
            for (i in 0 until fidCount) {
                val deva = allDictWords[rng.nextInt(allDictWords.size)]
                val rom = NepaliPhonetics.romanize(deva)
                val lat = when (i % 5) {
                    0 -> rom
                    1 -> mutateLatin(rom, rng)
                    2 -> rom.replace("bh", "v").replace("chh", "x")
                    3 -> latinPool[rng.nextInt(latinPool.size)].lowercase()
                    else -> rom.replace("kh", "k").replace("gh", "g").replace("sh", "s")
                }
                val strict = i % 2 == 1
                val fid = NepaliPhonetics.phoneticFidelity(lat, deva, rom, strictAspiration = strict)
                val flips = NepaliPhonetics.unrequestedAspirationCount(lat, rom)
                val st = if (strict) "1" else "0"
                w.write("FIDELITY\t${esc(lat)}\t${esc(deva)}\t$st\t${dblHex(fid)}\t$flips\n")
                n++
            }
        }
        return n
    }

    // -------------------------------------------------------------------------
    // Area 3: PhoneticSyllableLattice
    // -------------------------------------------------------------------------

    private fun exportLattice(
        file: File,
        compact: Boolean,
        allDictWords: List<String>,
        rng: Random,
    ): Int {
        var n = 0
        openWriter(file).use { w ->
            val count = if (compact) 25 else 20_000
            val inputs = generateLatinWords(count, allDictWords, rng)
            for (i in 0 until count) {
                val lat = inputs[i]
                val enh = i % 2 == 1
                val maxRes = if (i % 7 == 0) 4 else 8
                val gen = PhoneticSyllableLattice.generate(lat, maxResults = maxRes, enhancedMode = enh)
                val encoded = gen.joinToString("|") { "${esc(it.text)}:${dblHex(it.logScore)}" }
                val eFlag = if (enh) "1" else "0"
                w.write("LATTICE\t${esc(lat)}\t$eFlag\t$maxRes\t$encoded\n")
                n++
            }
        }
        return n
    }

    // -------------------------------------------------------------------------
    // Area 4: NepaliNumberEngine
    // -------------------------------------------------------------------------

    private fun exportNumbers(
        file: File,
        compact: Boolean,
        allDictWords: List<String>,
        rng: Random,
    ): Int {
        var n = 0
        openWriter(file).use { w ->
            val devInputs = generateDigitInputs(if (compact) 20 else 5_000, rng)
            for (raw in devInputs) {
                val res = NepaliNumberEngine.devanagariDigits(raw)
                w.write("DEV_DIGITS\t${esc(raw)}\t${if (res != null) esc(res) else "NONE"}\n")
                n++
            }

            val wordProbes = ArrayList<String>()
            if (compact) {
                for (v in listOf(0, 1, 5, 10, 15, 20, 25, 50, 75, 99)) {
                    wordProbes.add(org.akshar.linguistics.numbers.NepaliNumberWords.cardinal(v))
                }
                wordProbes.addAll(
                    listOf(
                        "सय", "हजार", "लाख", "करोड", "पहिलो", "पाँचौँ", "साढे", "आधा",
                        "जना", "रुपैयाँ", "प्रतिशत", "बजे", "नमस्ते", "", "५औँ", "२०८१मा",
                    ),
                )
            } else {
                for (v in 0..99) {
                    wordProbes.add(org.akshar.linguistics.numbers.NepaliNumberWords.cardinal(v))
                    wordProbes.addAll(org.akshar.linguistics.numbers.NepaliNumberWords.spellings(v))
                }
                wordProbes.addAll(
                    listOf(
                        "सय", "हजार", "लाख", "करोड", "अर्ब", "खर्ब", "नील", "पद्म", "शङ्ख", "पहिलो",
                        "पाँचौँ", "साढे", "आधा", "बिस", "बीस", "वीस", "पच्चिस", "पच्चीस", "दस", "दश",
                        "जना", "वटा", "रुपैयाँ", "प्रतिशत", "बजे", "गते", "साल", "किलो", "१२३", "123",
                        "नमस्ते", "", "एक्कासी", "सुन्न", "नौका", "५औँ", "२०८१मा", "१०वटा", "८सी", "पचा०",
                        "5kg", "mp3",
                    ),
                )
            }
            val extraCount = if (compact) 10 else 5_000
            repeat(extraCount) {
                wordProbes.add(allDictWords[rng.nextInt(allDictWords.size)])
            }
            for (word in wordProbes) {
                val df = NepaliNumberEngine.digitForm(word)
                val prot = if (NepaliNumberEngine.isProtected(word)) "1" else "0"
                val fol = if (NepaliNumberEngine.isFollower(word)) "1" else "0"
                val brk = NepaliNumberEngine.digitLetterBreaks(word)
                w.write(
                    "NUM_WORD\t${esc(word)}\t${if (df != null) esc(df) else "NONE"}\t$prot\t$fol\t$brk\n",
                )
                n++
            }

            val folCount = if (compact) 20 else 5_000
            val folSeeds = listOf(
                "0", "1", "5", "12", "13", "32", "33", "100", "101", "1900", "2081", "2200", "2201",
                "-5", "3.5", "५", "१२", "२०८१", "पाँच", "पचास", "एक सय", "तीन दशमलव पाँच", "नमस्ते", "",
            )
            for (i in 0 until folCount) {
                val prev = if (i < folSeeds.size) {
                    folSeeds[i]
                } else {
                    when (i % 4) {
                        0 -> rng.nextInt(-20, 2300).toString()
                        1 -> DevanagariScript.toNepaliDigits(rng.nextInt(0, 2300).toString())
                        2 -> wordProbes[rng.nextInt(wordProbes.size)]
                        else -> "${rng.nextInt(0, 50)}.${rng.nextInt(0, 99)}"
                    }
                }
                val limit = (i % 10) + 1
                val res = NepaliNumberEngine.followers(prev, limit).joinToString(",")
                w.write("FOLLOWERS\t${esc(prev)}\t$limit\t${esc(res)}\n")
                n++
            }

            val exprSeeds = generateNumberExpressions(if (compact) 25 else 5_000, rng)
            val clockSymOpts = NumberOptions(
                digits = DigitSystem.DEVANAGARI,
                grouping = true,
                currency = CurrencyForm.SYMBOL,
                percent = PercentForm.SYMBOL,
                time = TimeForm.CLOCK,
            )
            for (exprStr in exprSeeds) {
                val parsed = NepaliNumberEngine.parse(exprStr)
                if (parsed == null) {
                    w.write("PARSE\t${esc(exprStr)}\t0\t\t\t\n")
                } else {
                    val ws = NepaliNumberEngine.words(parsed)
                    val d1 = NepaliNumberEngine.digits(parsed, NumberOptions.DEFAULT)
                    val d2 = NepaliNumberEngine.digits(parsed, clockSymOpts)
                    w.write("PARSE\t${esc(exprStr)}\t1\t${esc(ws)}\t${esc(d1)}\t${esc(d2)}\n")
                }
                n++
            }

            val normSentences = generateNumberSentences(if (compact) 20 else 10_000, rng)
            val optList = listOf(
                NumberOptions.DEFAULT,
                NumberOptions.ALWAYS_DIGITS,
                NumberOptions.KEEP_WORDS,
                NumberOptions(
                    style = NumberStyle.DIGITS_WHERE_NUMERIC,
                    digits = DigitSystem.INTERNATIONAL,
                    grouping = true,
                    currency = CurrencyForm.SYMBOL,
                    percent = PercentForm.SYMBOL,
                    time = TimeForm.CLOCK,
                    large = LargeNumberForm.DIGITS,
                    convertExistingDigits = true,
                ),
            )
            for (i in normSentences.indices) {
                val text = normSentences[i]
                val opt = optList[i % optList.size]
                val out = NepaliNumberEngine.normalize(text, opt)
                w.write(
                    "NUM_NORM\t${opt.style.ordinal}\t${opt.digits.ordinal}\t" +
                        "${if (opt.grouping) 1 else 0}\t${opt.currency.ordinal}\t" +
                        "${opt.percent.ordinal}\t${opt.time.ordinal}\t${opt.large.ordinal}\t" +
                        "${if (opt.convertExistingDigits) 1 else 0}\t${esc(text)}\t${esc(out)}\n",
                )
                n++
            }
        }
        return n
    }

    // -------------------------------------------------------------------------
    // Area 5: Nikit utilities & Typing Context
    // -------------------------------------------------------------------------

    private fun exportNikit(
        file: File,
        compact: Boolean,
        allDictWords: List<String>,
        rng: Random,
    ): Int {
        var n = 0
        openWriter(file).use { w ->
            val keys = RomanizedNepaliTransliterator.curatedRomanizedAliases().sorted()
            w.write("DIRECT_KEYS\t${esc(keys.joinToString(","))}\n")
            n++
            val aliasSample = if (compact) keys.take(15) else keys
            for (k in aliasSample) {
                val v = RomanizedNepaliTransliterator.directAliasCandidates(k).orEmpty()
                w.write("DIRECT_VAL\t${esc(k)}\t${esc(v.joinToString("|"))}\n")
                n++
            }

            val latinCount = if (compact) 20 else 10_000
            val latins = generateLatinWords(latinCount, allDictWords, rng)
            for (l in latins) {
                val lo = l.lowercase()
                val el = NikitInspiredEnhancements.normalizeElongation(lo)
                val ca = NikitInspiredEnhancements.chatAltRoman(lo)
                w.write("NIKIT_ROM\t${esc(lo)}\t${esc(el)}\t${esc(ca)}\n")
                n++
            }

            val devaSlice = if (compact) allDictWords.take(20) else allDictWords
            for (word in devaSlice) {
                val hd = NikitInspiredEnhancements.orthographicKey(word)
                val sk = AksharBinaryLexicon.devanagariSkeleton(word)
                w.write("NIKIT_DEVA\t${esc(word)}\t${esc(hd)}\t${esc(sk)}\n")
                n++
            }

            val ctxCount = if (compact) 15 else 5_000
            val ctxFixed = listOf(
                "" to "",
                "मेरो नाम " to "",
                "मेरो नाम ram" to "ram",
                "आज। भोलि " to "",
                "तिमी, म " to "",
                "नेपाल! काठमाडौं " to "",
                "a b c" to "c",
                "   " to "",
            )
            for (i in 0 until ctxCount) {
                val (before, comp) = if (i < ctxFixed.size) {
                    ctxFixed[i]
                } else {
                    val seps = arrayOf(" ", "  ", "\n", "\t", ". ", "। ", "॥ ", ", ", "? ", "! ")
                    val parts = rng.nextInt(1, 6)
                    val sb = StringBuilder()
                    var last = ""
                    for (p in 0 until parts) {
                        if (p > 0) sb.append(seps[rng.nextInt(seps.size)])
                        last = allDictWords[rng.nextInt(allDictWords.size)]
                        sb.append(last)
                    }
                    if (rng.nextBoolean()) {
                        sb.append(" ")
                        sb.toString() to ""
                    } else {
                        sb.toString() to last
                    }
                }
                val (p1, p2) = NepaliTypingContext.previousTwoWords(before, comp)
                w.write(
                    "PREV2\t${esc(before)}\t${esc(comp)}\t${p1?.let { esc(it) } ?: "NONE"}\t" +
                        "${p2?.let { esc(it) } ?: "NONE"}\n",
                )
                n++
            }
        }
        return n
    }

    // -------------------------------------------------------------------------
    // Area 6: Full TransliteratorEngine + Fixture Recorder
    // -------------------------------------------------------------------------

    private data class TranslitCase(
        val configId: Int, // 0=ARCH_A, 1=ARCH_A_NEPALI_ONLY, 2=DISABLED
        val overlayId: Int, // 0=null, 1=empty, 2=filled
        val useLm: Boolean,
        val lmWeight: Double,
        val allowOffensive: Boolean,
        val maxCandidates: Int,
        val word: String,
        val prev: String?,
        val prevPrev: String?,
    )

    @Suppress("LongParameterList")
    private fun exportTransliterator(
        casesFile: File,
        fixtureFile: File,
        compact: Boolean,
        lexicon: NepaliCoreLexicon,
        coreIndex: CoreLookupMirror,
        english: EnglishWordEngine,
        lm: NepaliLanguageModel,
        overlays: List<UserLexiconOverlay?>,
        allDictWords: List<String>,
        listedRomanRows: List<String>,
        namesList: List<String>,
        englishWords: List<String>,
        rng: Random,
    ): Pair<Int, Int> {
        val tArchA = RomanizedNepaliTransliterator(
            lexicon,
            english,
            TransliterationEnhancementConfig.ARCHITECTURE_A,
        )
        val tNepOnly = RomanizedNepaliTransliterator(
            lexicon,
            english,
            TransliterationEnhancementConfig.ARCHITECTURE_A_NEPALI_ONLY,
        )
        val tDisabled = RomanizedNepaliTransliterator(
            lexicon,
            english,
            TransliterationEnhancementConfig.DISABLED,
        )
        val transliterators = arrayOf(tArchA, tNepOnly, tDisabled)
        val typingLmZero = NepaliTypingLanguageModel(lm, TypingLanguageModelConfig.DEFAULT)
        val typingLmActive = NepaliTypingLanguageModel(
            lm,
            TypingLanguageModelConfig(romanContextWeight = 0.35),
        )

        val cases = buildTranslitCases(
            compact = compact,
            lexicon = lexicon,
            allDictWords = allDictWords,
            listedRomanRows = listedRomanRows,
            namesList = namesList,
            englishWords = englishWords,
            rng = rng,
        )
        val bypassTokens = buildBypassAndLearningTokens(
            compact = compact,
            listedRomanRows = listedRomanRows,
            namesList = namesList,
            englishWords = englishWords,
            rng = rng,
        )
        val sentences = buildSentences(compact)

        val collector = FixtureCollector(lexicon, coreIndex, english, lm, overlays, compact)
        var caseCount = 0

        openWriter(casesFile).use { w ->
            // 1. Transliterate cases
            for (c in cases) {
                val tr = transliterators[c.configId]
                val ov = overlays[c.overlayId]
                val tlm = if (!c.useLm) null else if (c.lmWeight > 0.0) typingLmActive else typingLmZero
                val out = tr.transliterate(
                    romanizedWord = c.word,
                    previousNepaliWord = c.prev,
                    maxCandidates = c.maxCandidates,
                    overlay = ov,
                    allowPossiblyOffensive = c.allowOffensive,
                    englishEngine = english,
                    previousPreviousNepaliWord = c.prevPrev,
                    languageModel = tlm,
                )
                collector.recordForTranslitCall(c, out)
                val encoded = out.joinToString("|") { cand ->
                    "${esc(cand.text)};${dblHex(cand.confidence)};" +
                        "${if (cand.isAutoCommit) 1 else 0};${if (cand.isVerbatim) 1 else 0}"
                }
                w.write(
                    "TRANSLIT\t${c.configId}\t${c.overlayId}\t${if (c.useLm) 1 else 0}\t" +
                        "${dblHex(c.lmWeight)}\t${if (c.allowOffensive) 1 else 0}\t" +
                        "${c.maxCandidates}\t${esc(c.word)}\t${c.prev?.let { esc(it) } ?: "NONE"}\t" +
                        "${c.prevPrev?.let { esc(it) } ?: "NONE"}\t$encoded\n",
                )
                caseCount++
            }

            // 2. isBypassedToken + learningInputOf
            for ((idx, tok) in bypassTokens.withIndex()) {
                val ovId = idx % overlays.size
                val ov = overlays[ovId]
                val configId = if (idx % 3 == 0) 2 else 0
                val tr = transliterators[configId]
                val bypassed = tr.isBypassedToken(tok, ov)
                val learn = tr.learningInputOf(tok, ov)
                collector.recordForBypassAndLearn(tok, configId, ovId)
                w.write(
                    "GUARD\t$configId\t$ovId\t${esc(tok)}\t${if (bypassed) 1 else 0}\t${esc(learn)}\n",
                )
                caseCount++
            }

            // 3. Sentence transliteration
            val sentTr = RomanizedSentenceTransliterator(tArchA)
            for (s in sentences) {
                val res = sentTr.transliterate(s, maxCandidates = 5)
                var prevOut = ""
                for (t in res.tokens) {
                    if (t.isWord) {
                        val (p1, p2) = NepaliTypingContext.previousTwoWords(prevOut)
                        val tc = TranslitCase(
                            configId = 0,
                            overlayId = 0,
                            useLm = false,
                            lmWeight = 0.0,
                            allowOffensive = false,
                            maxCandidates = 5,
                            word = t.raw,
                            prev = p1,
                            prevPrev = p2,
                        )
                        collector.recordForTranslitCall(tc, t.candidates)
                    }
                    prevOut += t.selected
                }
                val tokEnc = res.tokens.joinToString("|") { tk ->
                    "${esc(tk.raw)};${if (tk.isWord) 1 else 0};${esc(tk.selected)}"
                }
                w.write("SENT\t${esc(s)}\t${esc(res.output)}\t$tokEnc\n")
                caseCount++
            }
        }

        val fixtureRows = collector.writeFixture(fixtureFile, compact)
        return caseCount to fixtureRows
    }

    private fun buildTranslitCases(
        compact: Boolean,
        lexicon: NepaliCoreLexicon,
        allDictWords: List<String>,
        listedRomanRows: List<String>,
        namesList: List<String>,
        englishWords: List<String>,
        rng: Random,
    ): List<TranslitCase> {
        val out = ArrayList<TranslitCase>()
        val curated = listOf(
            "namaste", "kathmandu", "nepal", "nepali", "ramro", "tapai", "tapaiko", "tapaiharu",
            "garxa", "garxu", "hunxa", "xaina", "vayo", "testo", "yesto", "rajniti", "rajnitile",
            "gatey", "ma", "pachas", "ek", "cha", "chha", "hami", "janchhau", "garirakheko",
            "paraaaaa", "ramroooo", "hunxaaaa", "kathmandubasi", "pokhareli", "nagarne",
            "namte", "maste", "goryo", "garyo", "paryo", "puryaunchha", "karya", "surya",
            "messi", "huawei", "messiko", "man", "stadium", "off", "office", "meeting", "github",
            "eSewa", "ESewa", "YouTube", "connectIPS", "getText", "kW", "dB", "pH", "haMro",
            "Namaste", "NAMASTE", "https://akshar.org", "user@example.com", "@akshar", "#nepal",
            "v1.2.3", "12:30", "12345", "foo_bar", "", "   ", "नमस्ते", "a".repeat(60),
            "नम", "adr", "akshar", "sitaula", "badmas", "katha", "ghar", "kitabharu",
            "vidyarthiharulai", "bujhe", "bhayena", "aayesi", "xetra", "parikxa", "gyan", "krishi",
        )
        // Focused scenarios testing context, overlays, modes, LM, and limits
        for (w in curated) {
            out.add(TranslitCase(0, 0, false, 0.0, false, 5, w, null, null))
            out.add(TranslitCase(1, 0, false, 0.0, false, 5, w, null, null))
            out.add(TranslitCase(2, 0, false, 0.0, false, 5, w, null, null))
            if (!compact) {
                out.add(TranslitCase(0, 2, false, 0.0, false, 8, w, null, null))
            }
        }
        // Specific context cases
        val contextCases = listOf(
            Triple("ma", "घर", null),
            Triple("ma", "college", null),
            Triple("ma", "आज", null),
            Triple("ma", "गर्छु", null),
            Triple("ma", "नेपाल", "मेरो"),
            Triple("janchhau", "हामी", null),
            Triple("garchhau", "हामीले", null),
            Triple("garyau", "नेपाल", "हामी"),
            Triple("jana", "५", null),
            Triple("jana", "पाँच", null),
            Triple("baje", "10", null),
            Triple("sal", "२०८१", null),
            Triple("naam", "मेरो", null),
            Triple("nepal", "मेरो", null),
            Triple("janchhu", "घर", "म"),
            Triple("messi", null, null),
            Triple("ghar", null, null),
            Triple("office", null, null),
            Triple("katha", null, null),
            Triple("ramro", null, null),
            Triple("नम", null, null),
            Triple("adr", null, null),
            Triple("nepalin", null, null),
            Triple("kathmand", null, null),
        )
        for ((w, prev, pp) in contextCases) {
            out.add(TranslitCase(0, 0, false, 0.0, false, 8, w, prev, pp))
            out.add(TranslitCase(0, 2, false, 0.0, false, 8, w, prev, pp))
            out.add(TranslitCase(0, 0, true, 0.35, false, 8, w, prev, pp))
            out.add(TranslitCase(0, 0, false, 0.0, true, 3, w, prev, pp))
        }
        // Offensive words tested with both allowOffensive=false and true
        val offensiveSample = lexicon.entries.filter { it.isPossiblyOffensive }.take(20)
        for (e in offensiveSample) {
            val rom = NepaliPhonetics.romanize(e.word)
            out.add(TranslitCase(0, 0, false, 0.0, false, 5, rom, null, null))
            out.add(TranslitCase(0, 0, false, 0.0, true, 5, rom, null, null))
        }
        if (compact) {
            return listOf(
                TranslitCase(0, 0, false, 0.0, false, 5, "namaste", null, null),
                TranslitCase(0, 0, false, 0.0, false, 5, "kathmandu", null, null),
                TranslitCase(0, 0, false, 0.0, false, 5, "garxa", null, null),
                TranslitCase(0, 0, false, 0.0, false, 5, "testo", null, null),
                TranslitCase(0, 0, false, 0.0, false, 5, "pachas", null, null),
                TranslitCase(0, 0, false, 0.0, false, 5, "garyo", null, null),
                TranslitCase(0, 0, false, 0.0, false, 5, "office", null, null),
                TranslitCase(1, 0, false, 0.0, false, 5, "office", null, null),
                TranslitCase(2, 0, false, 0.0, false, 5, "namaste", null, null),
                TranslitCase(0, 0, false, 0.0, false, 5, "eSewa", null, null),
                TranslitCase(0, 0, false, 0.0, false, 5, "getText", null, null),
                TranslitCase(0, 0, false, 0.0, false, 5, "https://akshar.org", null, null),
                TranslitCase(0, 0, false, 0.0, false, 5, "ma", "घर", null),
                TranslitCase(0, 0, false, 0.0, false, 5, "janchhau", "हामी", null),
                TranslitCase(0, 0, false, 0.0, false, 5, "jana", "५", null),
                TranslitCase(0, 0, true, 0.35, false, 5, "naam", "मेरो", null),
                TranslitCase(0, 2, false, 0.0, false, 5, "नम", null, null),
                TranslitCase(0, 2, false, 0.0, false, 5, "messi", null, null),
                TranslitCase(0, 2, false, 0.0, false, 5, "ghar", null, null),
                TranslitCase(0, 2, false, 0.0, false, 5, "ramro", null, null),
                TranslitCase(0, 0, false, 0.0, false, 5, "", null, null),
                TranslitCase(0, 0, false, 0.0, false, 5, "नमस्ते", null, null),
            )
        }

        // Scale up to 20,000+ diverse seeded cases!
        val prevWords = listOf(
            null, null, null, "मेरो", "हाम्रो", "नेपाल", "घर", "हामी", "हामीले", "म", "५", "१०",
            "२०८१", "पाँच", "धेरै", "आज", "गर्छु", "college", "तिमी", "तपाईंको",
        )
        val prevPrevWords = listOf(null, null, null, "म", "हामी", "आज", "मेरो", "नेपाल")
        val targetTotal = 20_500
        val curatedAliasList = RomanizedNepaliTransliterator.curatedRomanizedAliases().sorted()
        while (out.size < targetTotal) {
            val pick = rng.nextInt(100)
            val word = when {
                pick < 30 -> {
                    val dw = allDictWords[rng.nextInt(allDictWords.size)]
                    NepaliPhonetics.romanize(dw)
                }
                pick < 45 -> listedRomanRows[rng.nextInt(listedRomanRows.size)]
                pick < 55 -> curatedAliasList[rng.nextInt(curatedAliasList.size)]
                pick < 65 -> englishWords[rng.nextInt(englishWords.size)]
                pick < 73 -> namesList[rng.nextInt(namesList.size)]
                pick < 85 -> {
                    val dw = allDictWords[rng.nextInt(minOf(20_000, allDictWords.size))]
                    mutateLatin(NepaliPhonetics.romanize(dw), rng)
                }
                pick < 92 -> {
                    val dw = allDictWords[rng.nextInt(minOf(10_000, allDictWords.size))]
                    val rom = NepaliPhonetics.romanize(dw)
                    when (rng.nextInt(4)) {
                        0 -> rom.replaceFirstChar { it.uppercaseChar() }
                        1 -> rom.uppercase()
                        2 -> injectInnerCap(rom, rng)
                        else -> rom + (rom.lastOrNull()?.toString() ?: "").repeat(3)
                    }
                }
                else -> randomSpecialToken(rng)
            }
            val cfgId = when (rng.nextInt(10)) {
                0 -> 1
                1 -> 2
                else -> 0
            }
            val ovId = when (rng.nextInt(10)) {
                0 -> 1
                1, 2 -> 2
                else -> 0
            }
            val useLm = rng.nextInt(10) == 0
            val lmWeight = if (useLm && rng.nextBoolean()) 0.35 else 0.0
            val allowOff = rng.nextInt(10) == 0
            val maxC = when (rng.nextInt(6)) {
                0 -> 1
                1 -> 2
                2 -> 3
                3 -> 8
                else -> 5
            }
            val prev = prevWords[rng.nextInt(prevWords.size)]
            val pp = if (prev != null) prevPrevWords[rng.nextInt(prevPrevWords.size)] else null
            out.add(TranslitCase(cfgId, ovId, useLm, lmWeight, allowOff, maxC, word, prev, pp))
        }
        return out
    }

    private fun buildBypassAndLearningTokens(
        compact: Boolean,
        listedRomanRows: List<String>,
        namesList: List<String>,
        englishWords: List<String>,
        rng: Random,
    ): List<String> {
        val out = ArrayList<String>(listOf(
            "", "   ", "namaste", "Namaste", "NAMASTE", "naMaste", "haMro", "eSewa", "ESewa",
            "getText", "myValue", "kW", "dB", "pH", "xH", "hunxha", "exhibition", "foo_bar",
            "https://akshar.org", "a@b.com", "@user", "#tag", "123", "v1.0", "नेपाल", "testo",
            "Testo", "TESTO", "gharma", "GharMa", "officeWork", "unknownCamEl",
        ))
        if (compact) {
            return listOf(
                "", "namaste", "Namaste", "NAMASTE", "haMro", "eSewa", "getText", "kW",
                "xH", "hunxha", "foo_bar", "https://akshar.org", "a@b.com", "@user", "#tag", "नेपाल",
            )
        }
        val target = 2_000
        while (out.size < target) {
            val w = when (rng.nextInt(5)) {
                0 -> injectInnerCap(listedRomanRows[rng.nextInt(listedRomanRows.size)], rng)
                1 -> namesList[rng.nextInt(namesList.size)]
                2 -> englishWords[rng.nextInt(englishWords.size)] +
                    englishWords[rng.nextInt(englishWords.size)].replaceFirstChar { it.uppercaseChar() }
                3 -> randomSpecialToken(rng)
                else -> listedRomanRows[rng.nextInt(listedRomanRows.size)].uppercase()
            }
            out.add(w)
        }
        return out
    }

    private fun buildSentences(compact: Boolean): List<String> {
        val base = listOf(
            "",
            "namaste nepal",
            "mero naam ram ho.",
            "aaja office jana ali dhila hunxa.",
            "hami ghar janchhau ra khana khanchhau।",
            "check https://akshar.org/docs, www.nepal.gov.np! mail@akshar.org @akshar #nepal v1.2.3-beta 12:30",
            "eSewa ra connectIPS bata 500 pathau.",
            "getText() ra my_var_123 unchanged.",
            "aaja 5 jana sathi haru sanga meeting xa.",
            "kathmandu ma pani paryo, tara ma ghar ma chhu.",
            "rajniti ko kura nagara, pokhareli sathi aayo.",
            "foo.bar.com/path/to/file.html.",
        )
        if (compact) {
            return listOf(
                "namaste nepal",
                "mero naam ram ho.",
                "hami ghar janchhau।",
                "check https://akshar.org/docs, eSewa 500!",
            )
        }
        val out = ArrayList<String>(500)
        out.addAll(base)
        val phrases = listOf(
            "namaste", "mero", "naam", "nepal", "kathmandu", "ma", "office", "meeting", "hunxa",
            "vayo", "testo", "ramro", "hami", "janchhau", "5", "jana", "10", "baje", "eSewa",
            "https://example.com", "a@b.org", "@dev", "#akshar", "v2.0.1", "9:45", "getText",
        )
        val seps = listOf(" ", " ", " ", ", ", ". ", "। ", "? ", "! ", "\n")
        val rng = Random(998877)
        while (out.size < 500) {
            val len = rng.nextInt(2, 12)
            out.add(buildString {
                for (i in 0 until len) {
                    if (i > 0) append(seps[rng.nextInt(seps.size)])
                    append(phrases[rng.nextInt(phrases.size)])
                }
            })
        }
        return out
    }

    // -------------------------------------------------------------------------
    // Random generators for phonetics/lattice/numbers
    // -------------------------------------------------------------------------

    private fun generateLatinWords(count: Int, allDictWords: List<String>, rng: Random): List<String> {
        val fixed = listOf(
            "", "a", "k", "x", "xh", "exh", "exhibition", "chh", "chhh", "chhhh", "ksh", "kshh",
            "jh", "jhn", "jn", "zn", "gy", "gyan", "rajniti", "xetra", "parikxa", "hunxa", "hunxha",
            "krishi", "drishti", "tri", "haru", "sathiharu", "sathiharuko", "aunu", "aaunu",
            "cat", "city", "ch", "sh", "ph", "bh", "vayo", "w", "q", "z", "ee", "oo", "ou",
            "aaun", "aun", "aen", "ain", "bhanjyang", "surung", "namaste", "kathmandu", "123",
            "NAMASTE", "NaMaStE", "a-b_c", "a".repeat(80),
        )
        val out = ArrayList<String>(count)
        out.addAll(fixed)
        val letters = "abcdefghijklmnopqrstuvwxyz"
        while (out.size < count) {
            val pick = rng.nextInt(10)
            if (pick < 6 && allDictWords.isNotEmpty()) {
                val rom = NepaliPhonetics.romanize(allDictWords[rng.nextInt(allDictWords.size)])
                out.add(if (pick < 3) rom else mutateLatin(rom, rng))
            } else {
                val len = rng.nextInt(1, 16)
                out.add(buildString(len) {
                    repeat(len) { append(letters[rng.nextInt(letters.length)]) }
                })
            }
        }
        return out
    }

    private fun mutateLatin(s: String, rng: Random): String {
        if (s.length < 2) return s
        val idx = rng.nextInt(s.length)
        return when (rng.nextInt(5)) {
            0 -> s.removeRange(idx, idx + 1)
            1 -> if (idx + 1 < s.length) {
                val cs = s.toCharArray()
                val tmp = cs[idx]
                cs[idx] = cs[idx + 1]
                cs[idx + 1] = tmp
                cs.concatToString()
            } else {
                s
            }
            2 -> s.substring(0, idx) + ('a' + rng.nextInt(26)) + s.substring(idx)
            3 -> s.substring(0, idx) + ('a' + rng.nextInt(26)) + s.substring(idx + 1)
            else -> s.replace("chh", "x").replace("bh", "v")
        }
    }

    private fun injectInnerCap(s: String, rng: Random): String {
        if (s.length < 2) return s
        val idx = rng.nextInt(1, s.length)
        val cs = s.toCharArray()
        cs[idx] = cs[idx].uppercaseChar()
        return cs.concatToString()
    }

    private fun randomSpecialToken(rng: Random): String = when (rng.nextInt(10)) {
        0 -> "https://example${rng.nextInt(99)}.com/p"
        1 -> "user${rng.nextInt(99)}@mail.com"
        2 -> "@handle_${rng.nextInt(99)}"
        3 -> "#tag${rng.nextInt(99)}"
        4 -> "v${rng.nextInt(9)}.${rng.nextInt(9)}.${rng.nextInt(9)}"
        5 -> "${rng.nextInt(24)}:${rng.nextInt(60).toString().padStart(2, '0')}"
        6 -> "${rng.nextInt(100000)}"
        7 -> "snake_${rng.nextInt(99)}_case"
        8 -> "नमस्ते"
        else -> ""
    }

    private fun generateDigitInputs(count: Int, rng: Random): List<String> {
        val out = ArrayList<String>(count)
        out.addAll(
            listOf(
                "", "0", "123", "2081", "12:30", "1,23,456.78", "+977-9841000000", "50%", "2081/01/15",
                "abc", "123a", "a123", "...", ":-/", "१२३", "12३",
            ),
        )
        val chars = "0123456789,.:/-+%ab१२ "
        while (out.size < count) {
            val len = rng.nextInt(1, 14)
            out.add(buildString(len) { repeat(len) { append(chars[rng.nextInt(chars.length)]) } })
        }
        return out
    }

    private fun generateNumberExpressions(count: Int, rng: Random): List<String> {
        val fixed = listOf(
            "", "शून्य", "एक", "पाँच", "पचास", "एक सय पाँच", "एक हजार दुई सय पैंतालीस",
            "दुई लाख", "साढे दुई लाख", "पौने तीन करोड", "माइनस पाँच", "तीन दशमलव एक चार",
            "आधा", "डेढ", "अढाई", "साढे पाँच", "सवा तीन", "पौने चार", "दुई तिहाइ", "तीन चौथाइ",
            "पहिलो", "दोस्रो", "पाँचौँ", "छैटौँ", "एक सय एकौँ", "५औँ", "२/३",
            "पचास प्रतिशत", "५०%", "पाँच सय रुपैयाँ", "पाँच रुपैयाँ पचास पैसा", "रु. ५००", "$25",
            "€10", "£5", "५० पैसा", "बिहान पाँच बजे", "साढे पाँच बजे", "पाँच बजेर तीस मिनेट",
            "५:३०", "५:३० बजे", "२०८१ साल बैशाख १५ गते", "सन् २०२४ जनवरी ५ तारिख",
            "२०८१/०१/१५", "2081-01-15", "९८४१२३४५६७", "+977-9841234567", "01-4234567",
            "नौ आठ चार एक दुई तीन चार पाँच छ सात", "पाँच किलो", "तीन वर्ग मिटर", "२.५ करोड",
            "माइनस १२", "दुई चार", "एक सय एक सय", "नमस्ते", "12,34,567.89", "२ लाख ५० हजार",
        )
        val out = ArrayList<String>(count)
        out.addAll(fixed)
        val units = arrayOf("एक", "दुई", "तीन", "चार", "पाँच", "छ", "सात", "आठ", "नौ", "दश", "बीस", "पचास")
        val scales = arrayOf("सय", "हजार", "लाख", "करोड")
        val markers = arrayOf("रुपैयाँ", "प्रतिशत", "किलो", "मिटर", "बजे", "गते", "साल", "जना")
        while (out.size < count) {
            val s = when (rng.nextInt(6)) {
                0 -> "${units[rng.nextInt(units.size)]} ${scales[rng.nextInt(scales.size)]} " +
                    units[rng.nextInt(units.size)]
                1 -> "${units[rng.nextInt(units.size)]} ${markers[rng.nextInt(markers.size)]}"
                2 -> "साढे ${units[rng.nextInt(units.size)]} ${markers[rng.nextInt(markers.size)]}"
                3 -> "${rng.nextInt(-50, 50000)}"
                4 -> "${rng.nextInt(1, 24)}:${rng.nextInt(0, 60).toString().padStart(2, '0')}"
                else -> "${units[rng.nextInt(units.size)]} दशमलव ${units[rng.nextInt(9)]}"
            }
            out.add(s)
        }
        return out
    }

    private fun generateNumberSentences(count: Int, rng: Random): List<String> {
        val fixed = listOf(
            "",
            "मसँग पाँच सय रुपैयाँ छ।",
            "आज बिहान साढे पाँच बजे उठें।",
            "पाँच बजेर तीस मिनेटमा भेटौं।",
            "यो काम पचास प्रतिशत सकियो।",
            "दुई किलो स्याउ र तीन लिटर दूध ल्याऊ।",
            "मेरो नम्बर नौ आठ चार एक डबल दुई तीन चार पाँच छ हो।",
            "एक दिन सात समुद्र पारि जाउँला।",
            "सात दोबाटो मा दुई चार कुरा भयो।",
            "हजारौँ मानिसहरू आएका थिए।",
            "बैशाख पन्ध्र गते कार्यक्रम छ।",
            "म पहिलो भएँ, ऊ पाँचौँ भयो।",
            "२ लाख रुपैयाँ दिनुस्, अनि पाँच सय रुपैयाँ थप्नुस्।",
            "2024 मा पाँच सय रुपैयाँ भयो।",
            "छ सय रुपैयाँ र छ जना मान्छे र छ किलो चामल छ।",
            "पाँच रुपैयाँ पचास पैसा लाग्यो।",
            "दुई चार दिनमा आउँछु।",
            "तीन वर्ग मिटर जग्गा छ।",
            "आधा किलो र डेढ लिटर।",
            "सवा पाँच बजे र पौने छ बजे।",
        )
        val out = ArrayList<String>(count)
        out.addAll(fixed)
        val templates = arrayOf(
            "आज %s छ।",
            "मलाई %s चाहियो।",
            "त्यहाँ %s थिए र %s आयो।",
            "%s मा भेटौं।",
            "कुल %s भयो।",
        )
        val exprs = generateNumberExpressions(500, rng)
        while (out.size < count) {
            val tmpl = templates[rng.nextInt(templates.size)]
            val e1 = exprs[rng.nextInt(exprs.size)]
            val e2 = exprs[rng.nextInt(exprs.size)]
            out.add(tmpl.replaceFirst("%s", e1).replaceFirst("%s", e2))
        }
        return out
    }

    // -------------------------------------------------------------------------
    // Core lookup mirror (exact match to NepaliCoreLexicon's core+binary merge)
    // -------------------------------------------------------------------------

    private class CoreLookupMirror(
        private val lexicon: NepaliCoreLexicon,
        private val binary: AksharBinaryLexicon,
    ) {
        private val byWord = HashMap<String, NepaliCoreLexicon.Entry>(lexicon.entries.size * 2)
        private val looseIndex = HashMap<String, MutableList<NepaliCoreLexicon.Entry>>()
        private val skeletonIndex = HashMap<String, MutableList<NepaliCoreLexicon.Entry>>()

        init {
            for (e in lexicon.entries) {
                byWord[e.word] = e
                val r = NepaliPhonetics.romanize(e.word)
                val hasKsha = e.word.contains("\u0915\u094D\u0937")
                val keys = (listOf(NepaliPhonetics.looseKey(r)) +
                    e.aliases.map { NepaliPhonetics.looseKey(it, xAsKsh = hasKsha) })
                    .filter { it.isNotEmpty() }
                    .distinct()
                for (k in keys) {
                    looseIndex.getOrPut(k) { ArrayList() }.add(e)
                    val sk = NepaliPhonetics.skeleton(k)
                    val list = skeletonIndex.getOrPut(sk) { ArrayList() }
                    if (list.lastOrNull() !== e) list.add(e)
                }
            }
        }

        private fun merged(e: NepaliCoreLexicon.Entry): NepaliCoreLexicon.Entry =
            lexicon.entry(e.word) ?: e

        fun lookupRomanLoose(qk: String, limit: Int): List<NepaliCoreLexicon.Entry> {
            val out = LinkedHashMap<String, NepaliCoreLexicon.Entry>()
            looseIndex[qk]?.forEach { e -> if (e.word !in out) out[e.word] = merged(e) }
            for (e in binary.lookupRomanLooseKey(qk, limit)) {
                if (e.word !in out) out[e.word] = merged(e)
            }
            return out.values.toList()
        }

        fun lookupRomanSkeleton(sk: String, limit: Int): List<NepaliCoreLexicon.Entry> {
            val out = LinkedHashMap<String, NepaliCoreLexicon.Entry>()
            skeletonIndex[sk]?.forEach { e -> if (e.word !in out) out[e.word] = merged(e) }
            for (e in binary.lookupRomanSkeleton(sk, limit)) {
                if (e.word !in out) out[e.word] = merged(e)
            }
            return out.values.toList()
        }

        fun lookupDevaSkeleton(sk: String, limit: Int): List<NepaliCoreLexicon.Entry> =
            binary.lookupDevanagariSkeleton(sk, limit).map { merged(it) }
    }

    // -------------------------------------------------------------------------
    // Fixture collector recording every trait call needed by the test cases
    // -------------------------------------------------------------------------

    private inner class FixtureCollector(
        private val lexicon: NepaliCoreLexicon,
        private val coreIndex: CoreLookupMirror,
        private val english: EnglishWordEngine,
        private val lm: NepaliLanguageModel,
        private val overlays: List<UserLexiconOverlay?>,
        private val compact: Boolean,
    ) {
        val entries = LinkedHashMap<String, NepaliCoreLexicon.Entry>()
        val flagsMap = LinkedHashMap<String, Int>()
        val romanizations = LinkedHashMap<String, String>()
        val listedSpellings = LinkedHashMap<String, List<String>>()
        val romanLoose = LinkedHashMap<Pair<String, Int>, List<NepaliCoreLexicon.Entry>>()
        val romanSkeleton = LinkedHashMap<Pair<String, Int>, List<NepaliCoreLexicon.Entry>>()
        val romanPrefix = LinkedHashMap<Pair<String, Int>, List<NepaliCoreLexicon.Entry>>()
        val devaSkeleton = LinkedHashMap<Pair<String, Int>, List<NepaliCoreLexicon.Entry>>()
        val preferredForms = LinkedHashMap<Pair<Int, String>, String>()
        val misspellings = LinkedHashMap<String, List<org.akshar.linguistics.MisspellingIndex.Match>>()
        val mweNext = LinkedHashMap<String, List<Pair<String, Int>>>()
        val bigrams = LinkedHashMap<Pair<String, String>, Int>()
        val trigrams = LinkedHashMap<Triple<String, String, String>, Int>()

        val enKnown = HashSet<String>()
        val enOffensive = HashSet<String>()
        val enNames = HashSet<String>()

        val morphRecognise = LinkedHashMap<String, String>()
        val morphDecomp = LinkedHashMap<String, List<Pair<String, Double>>>()

        val lmWordIds = LinkedHashMap<String, Int>()
        val lmNextStates = LinkedHashMap<Pair<Long, Int>, Long>()
        val lmLogProbs = LinkedHashMap<Pair<Long, Int>, Float>()

        val touchedRomanQueries = HashSet<Pair<String, Int>>() // (query, ovId)
        val touchedDevaWords = HashSet<Pair<String, Int>>() // (word, ovId)
        val touchedDevaSkel = HashSet<String>()
        val touchedDevaMorph = HashSet<Pair<String, Int>>()
        val touchedTokens = HashSet<Pair<String, Int>>() // (token, ovId)
        val touchedContexts = HashSet<Triple<String?, String?, Int>>() // (prev, prevPrev, ovId)
        val touchedEnglish = HashSet<String>()

        private fun recordEntry(e: NepaliCoreLexicon.Entry) {
            if (e.word !in entries) entries[e.word] = e
            val f = lexicon.flagsOf(e.word)
            if (f >= 0) flagsMap[e.word] = f
            lexicon.romanizationOf(e.word)?.let { romanizations[e.word] = it }
        }

        private fun recordWordMeta(
            w: String,
            ovId: Int,
            withDevaSkel: Boolean = !compact,
            withMorph: Boolean = !compact,
        ) {
            if (w.isEmpty()) return
            if (touchedDevaWords.add(w to ovId)) {
                lexicon.entry(w)?.let { recordEntry(it) }
                val f = lexicon.flagsOf(w)
                if (f >= 0) flagsMap[w] = f
                lexicon.romanizationOf(w)?.let { romanizations[w] = it }
                val ov = overlays[ovId]
                lexicon.preferredFormOf(w, ov)?.let { pref ->
                    preferredForms[ovId to w] = pref
                    recordWordMeta(pref, ovId, withDevaSkel = withDevaSkel, withMorph = withMorph)
                }
            }
            if (withDevaSkel && touchedDevaSkel.add(w)) {
                // Record Devanagari skeleton candidates for orthographic snapping
                val sk = AksharBinaryLexicon.devanagariSkeleton(w)
                if (sk.isNotEmpty()) {
                    recordDevaSkel(sk, 12)
                    if (sk.length >= 4) {
                        val seen = HashSet<String>()
                        for (i in sk.indices) {
                            val v = sk.removeRange(i, i + 1)
                            if (v.isNotEmpty() && seen.add(v)) recordDevaSkel(v, 16)
                        }
                    }
                }
            }
            if (withMorph && touchedDevaMorph.add(w to ovId)) {
                // Record morphology recognise across combinations used by lattice + eyelash-ra
                recordRecognise(w, ovId, weakRoots = false, analyseListed = false)
                if (NepaliOrthography.hasPlainRaYa(w) || w.contains(DevanagariScript.EYELASH_RA)) {
                    recordRecognise(w, ovId, weakRoots = true, analyseListed = false)
                    recordRecognise(w, ovId, weakRoots = false, analyseListed = true)
                    val withJoiner = insertEyelashCandidates(w)
                    for (cand in withJoiner) {
                        recordRecognise(cand, ovId, weakRoots = false, analyseListed = true)
                        recordRecognise(cand, ovId, weakRoots = true, analyseListed = false)
                        lexicon.entry(cand)?.let { recordEntry(it) }
                    }
                }
            }
        }

        private fun insertEyelashCandidates(w: String): List<String> {
            val res = ArrayList<String>()
            var i = 0
            while (i + 2 < w.length) {
                if (w[i] == DevanagariScript.LETTER_RA && w[i + 1] == DevanagariScript.VIRAMA) {
                    if (w[i + 2] == '\u092F') {
                        res.add(w.substring(0, i + 2) + DevanagariScript.ZWJ + w.substring(i + 2))
                    } else if (w[i + 2] == DevanagariScript.ZWJ && i + 3 < w.length && w[i + 3] == '\u092F') {
                        res.add(w.substring(0, i + 2) + w.substring(i + 3))
                    }
                }
                i++
            }
            return res
        }

        private fun recordDevaSkel(sk: String, limit: Int) {
            val key = sk to limit
            if (key in devaSkeleton) return
            val list = coreIndex.lookupDevaSkeleton(sk, limit)
            if (list.isNotEmpty()) {
                devaSkeleton[key] = list
                for (e in list) recordEntry(e)
            }
        }

        private fun recordRecognise(w: String, ovId: Int, weakRoots: Boolean, analyseListed: Boolean) {
            val k = "$ovId\u0001${if (weakRoots) 1 else 0}\u0001${if (analyseListed) 1 else 0}\u0001$w"
            if (k in morphRecognise) return
            val ov = overlays[ovId]
            val rec = NepaliMorphology.recognise(w, lexicon, ov, weakRoots = weakRoots, analyseListed = analyseListed)
            if (!rec.isListed && !rec.isPersonal && !rec.isForm && !rec.isWeakForm && rec.root == null) return
            val sp = rec.analysis?.spelling?.ordinal ?: rec.weakAnalysis?.spelling?.ordinal ?: -1
            val root = rec.root ?: ""
            morphRecognise[k] = "${esc(rec.word)}\t${if (rec.isListed) 1 else 0}\t" +
                "${if (rec.isPersonal) 1 else 0}\t${if (rec.isForm) 1 else 0}\t" +
                "${if (rec.isWeakForm) 1 else 0}\t${rec.flags}\t${rec.weight}\t" +
                "${esc(root)}\t$sp"
        }

        private fun recordEnglishToken(tok: String) {
            if (tok.isEmpty() || !touchedEnglish.add(tok)) return
            if (english.isKnownEnglishWord(tok)) enKnown.add(tok)
            if (english.isPossiblyOffensive(tok)) enOffensive.add(tok)
            if (tok in english.names) enNames.add(tok)
            val cap = tok.lowercase().replaceFirstChar { it.uppercaseChar() }
            if (cap != tok && english.isKnownEnglishWord(cap)) enKnown.add(cap)
            // Also record camelCase split segments for isJoinedEnglish
            var start = 0
            for (i in 1..tok.length) {
                val atEnd = i == tok.length
                if (!atEnd && !(tok[i] in 'A'..'Z' && tok[i - 1] in 'a'..'z')) continue
                val seg = tok.substring(start, i)
                if (seg != tok) {
                    if (english.isKnownEnglishWord(seg)) enKnown.add(seg)
                    val segCap = seg.replaceFirstChar { it.uppercaseChar() }
                    if (english.isKnownEnglishWord(segCap)) enKnown.add(segCap)
                }
                start = i
            }
        }

        private fun recordRomanLookup(query: String, ovId: Int) {
            val lower = query.lowercase()
            val qKeys = NepaliPhonetics.looseKeys(lower)
            val listed = lexicon.aliases.wordsSpelled(lower)
            if (listed.isNotEmpty()) {
                listedSpellings[lower] = listed
                for (w in listed) recordWordMeta(w, ovId)
            }
            var hasExactLoose = false
            for (qk in qKeys) {
                val lh = recordLoose(qk, 64, ovId)
                if (lh.isNotEmpty()) hasExactLoose = true
                if (qk.length >= 3 && !qk.endsWith('n')) {
                    recordLoose(qk + "n", 16, ovId)
                }
                val el = elideY(qk)
                if (el != null) recordLoose(el, 16, ovId)
                val sk = NepaliPhonetics.skeleton(qk)
                recordSkel(sk, 64, ovId)
            }
            if (!hasExactLoose && lower.length >= 4) {
                val seen = HashSet<String>()
                for (qk in qKeys) {
                    if (qk.length >= 4) {
                        val cs = qk.toCharArray()
                        for (i in 0 until cs.size - 1) {
                            if (cs[i] == cs[i + 1]) continue
                            val t = cs[i]
                            cs[i] = cs[i + 1]
                            cs[i + 1] = t
                            val sw = cs.concatToString()
                            cs[i + 1] = cs[i]
                            cs[i] = t
                            if (seen.add(sw)) recordLoose(sw, 16, ovId)
                        }
                    }
                    if (qk.length >= 6) {
                        for (i in qk.indices) {
                            val del = qk.removeRange(i, i + 1)
                            if (del.length >= 5 && seen.add(del)) recordLoose(del, 16, ovId)
                        }
                    }
                }
            }
        }

        private fun elideY(key: String): String? {
            if (key.length < 4 || !key.contains('y')) return null
            val sb = StringBuilder(key.length)
            var changed = false
            for (i in key.indices) {
                val c = key[i]
                if (c == 'y' && i > 0 && i + 1 < key.length && key[i - 1] in "aeiou" && key[i + 1] == 'e') {
                    changed = true
                    continue
                }
                sb.append(c)
            }
            return if (changed && sb.length >= 3) sb.toString() else null
        }

        private fun recordLoose(qk: String, limit: Int, ovId: Int): List<NepaliCoreLexicon.Entry> {
            val key = qk to limit
            val list = romanLoose.getOrPut(key) { coreIndex.lookupRomanLoose(qk, limit) }
            for (e in list) recordWordMeta(e.word, ovId)
            return list
        }

        private fun recordSkel(sk: String, limit: Int, ovId: Int) {
            val key = sk to limit
            val list = romanSkeleton.getOrPut(key) { coreIndex.lookupRomanSkeleton(sk, limit) }
            for (e in list) recordWordMeta(e.word, ovId)
        }

        private fun recordPrefix(qk: String, limit: Int, ovId: Int) {
            val key = qk to limit
            val list = romanPrefix.getOrPut(key) { lexicon.romanPrefixCompletions(qk, limit) }
            for (e in list) recordWordMeta(e.word, ovId)
        }

        private fun recordMorphDecomp(q: String, enhanced: Boolean, ovId: Int, withCurated: Boolean) {
            val ov = overlays[ovId]
            val k = "$ovId\u0001${if (enhanced) 1 else 0}\u0001$q"
            if (k in morphDecomp) return
            val res = if (!enhanced) {
                NepaliMorphologyEngine.decomposeRomanizedInflection(q, lexicon, ov)
            } else {
                val cs: ((String) -> List<String>?)? =
                    if (withCurated) NikitInspiredEnhancements::directCandidates else null
                NepaliMorphologyEngine.decomposeEnhancedRomanizedInflection(q, lexicon, ov, cs)
            }
            if (res.isNotEmpty()) {
                morphDecomp[k] = res
                for ((w, _) in res) recordWordMeta(w, ovId)
            }
        }

        fun recordForBypassAndLearn(rawToken: String, configId: Int, ovId: Int) {
            val t = rawToken.trim()
            if (t.isEmpty()) return
            recordEnglishToken(t)
            val folded = NepaliPhonetics.chatXhAsChh(t.lowercase())
            val q = if (configId != 2) NikitInspiredEnhancements.normalizeElongation(folded) else folded
            recordEnglishToken(q)
            touchedRomanQueries.add(q to ovId)
            touchedTokens.add(t to ovId)
            recordRomanLookup(q, ovId)
            recordMorphDecomp(q, enhanced = false, ovId = ovId, withCurated = false)
        }

        fun recordForTranslitCall(c: TranslitCase, result: List<org.akshar.linguistics.TransliterationCandidate>) {
            val tok = c.word.trim()
            if (tok.isEmpty()) return
            val ovId = c.overlayId
            val ov = overlays[ovId]
            touchedTokens.add(tok to ovId)
            recordEnglishToken(tok)
            val folded = NepaliPhonetics.chatXhAsChh(tok.lowercase())
            val lower = if (c.configId != 2) NikitInspiredEnhancements.normalizeElongation(folded) else folded
            recordEnglishToken(lower)
            touchedRomanQueries.add(lower to ovId)

            recordRomanLookup(lower, ovId)
            recordMorphDecomp(lower, enhanced = false, ovId = ovId, withCurated = false)
            if (c.configId != 2) {
                recordMorphDecomp(lower, enhanced = true, ovId = ovId, withCurated = true)
                val alt = NikitInspiredEnhancements.chatAltRoman(lower)
                if (alt != lower) {
                    recordRomanLookup(alt, ovId)
                    recordMorphDecomp(alt, enhanced = false, ovId = ovId, withCurated = false)
                    recordMorphDecomp(alt, enhanced = true, ovId = ovId, withCurated = false)
                    NikitInspiredEnhancements.directCandidates(alt)?.forEach { recordWordMeta(it, ovId) }
                }
                NikitInspiredEnhancements.directCandidates(lower)?.forEach { recordWordMeta(it, ovId) }
                // Compound split halves
                if (lower.length >= 9 && lower.all { it in 'a'..'z' }) {
                    for (split in 3..(lower.length - 3)) {
                        recordRomanLookup(lower.substring(0, split), ovId)
                        recordRomanLookup(lower.substring(split), ovId)
                    }
                }
                val ms = lexicon.misspelledWords(lower)
                if (ms.isNotEmpty()) {
                    misspellings[lower] = ms
                    for (m in ms) recordWordMeta(m.entry.word, ovId)
                }
            }

            // Lattice outputs
            val gen = PhoneticSyllableLattice.generate(lower, 8, enhancedMode = c.configId != 2)
            for (g in gen) recordWordMeta(g.text, ovId, withDevaSkel = true, withMorph = true)
            if (compact) {
                for (m in lexicon.lookupRomanized(lower).sortedByDescending { it.quality }.take(12)) {
                    recordWordMeta(m.entry.word, ovId, withDevaSkel = true, withMorph = true)
                }
            }

            // Prefix completions
            for (qk in NepaliPhonetics.looseKeys(lower)) {
                if (qk.length >= 3) recordPrefix(qk, 6, ovId)
            }

            // Overlay personal words + prefs + results
            if (ov != null && ov.snapshot.hasActiveOverlayData) {
                for ((pw, _) in ov.personalWordsMatchingRoman(lower)) {
                    recordWordMeta(pw.word, ovId, withDevaSkel = true, withMorph = true)
                }
                for (pw in ov.personalWordsWithRomanPrefix(lower, 4)) recordWordMeta(pw.word, ovId)
                for (pref in ov.activeRomanizedPreferences(lower)) {
                    recordWordMeta(pref.targetWord, ovId, withDevaSkel = true, withMorph = true)
                }
            }
            for (cand in result) {
                if (!cand.isVerbatim) recordWordMeta(cand.text, ovId, withDevaSkel = true, withMorph = true)
            }

            // Context: bigrams, trigrams, MWEs, LM
            val prev = c.prev?.trim()?.takeIf { it.isNotEmpty() }
                ?.let { DevanagariUnicodeComposer.normalizeDevanagari(it) }
            val pp = c.prevPrev?.trim()?.takeIf { it.isNotEmpty() }
                ?.let { DevanagariUnicodeComposer.normalizeDevanagari(it) }
            if (prev != null) {
                touchedContexts.add(Triple(prev, pp, ovId))
                if (prev !in mweNext) {
                    val mwes = lexicon.mweNextWords(prev, 16)
                    if (mwes.isNotEmpty()) mweNext[prev] = mwes
                }
                // Record all bigrams/trigrams from lexicon for this context
                for ((w, bw) in lexicon.nextWords(prev)) {
                    bigrams[prev to w] = bw
                }
                if (pp != null) {
                    for ((w, _) in lexicon.nextWordsForContext(pp, prev)) {
                        val tw = lexicon.trigramWeight(pp, prev, w)
                        if (tw > 0) trigrams[Triple(pp, prev, w)] = tw
                    }
                }
                // LM states and log probs
                if (c.useLm && c.lmWeight > 0.0) {
                    var state = 0L
                    if (pp != null) {
                        val id = lm.wordId(pp)
                        lmWordIds[pp] = id
                        val next = lm.nextState(state, id)
                        lmNextStates[state to id] = next
                        state = next
                    }
                    val pid = lm.wordId(prev)
                    lmWordIds[prev] = pid
                    val next = lm.nextState(state, pid)
                    lmNextStates[state to pid] = next
                    state = next
                    if (state != 0L) {
                        val candsToScore = HashSet<String>()
                        for (cand in result) if (!cand.isVerbatim) candsToScore.add(cand.text)
                        for (g in gen) candsToScore.add(g.text)
                        for (m in lexicon.lookupRomanized(lower)) candsToScore.add(m.entry.word)
                        NikitInspiredEnhancements.directCandidates(lower)?.let { candsToScore.addAll(it) }
                        if (c.configId != 2) {
                            val alt = NikitInspiredEnhancements.chatAltRoman(lower)
                            if (alt != lower) {
                                for (m in lexicon.lookupRomanized(alt)) candsToScore.add(m.entry.word)
                                NikitInspiredEnhancements.directCandidates(alt)?.let { candsToScore.addAll(it) }
                            }
                            for (m in lexicon.misspelledWords(lower)) candsToScore.add(m.entry.word)
                        }
                        for ((w, _) in NepaliMorphologyEngine.decomposeRomanizedInflection(lower, lexicon, ov)) {
                            candsToScore.add(w)
                        }
                        if (c.configId != 2) {
                            for (
                                (w, _) in NepaliMorphologyEngine.decomposeEnhancedRomanizedInflection(
                                    lower,
                                    lexicon,
                                    ov,
                                    NikitInspiredEnhancements::directCandidates,
                                )
                            ) {
                                candsToScore.add(w)
                            }
                        }
                        for (qk in NepaliPhonetics.looseKeys(lower)) {
                            if (qk.length >= 3) {
                                for (e in lexicon.romanPrefixCompletions(qk, 6)) candsToScore.add(e.word)
                            }
                        }
                        if (c.configId != 2) {
                            for ((cw, _) in NikitInspiredEnhancements.decomposeCompound(lower, lexicon)) {
                                candsToScore.add(cw)
                            }
                        }
                        if (ov != null && ov.snapshot.hasActiveOverlayData) {
                            for ((pw, _) in ov.personalWordsMatchingRoman(lower)) candsToScore.add(pw.word)
                            for (p in ov.activeRomanizedPreferences(lower)) {
                                if (!p.isVerbatim) candsToScore.add(p.targetWord)
                            }
                        }
                        val snapshotCands = candsToScore.toList()
                        for (w in snapshotCands) {
                            if (c.configId != 2) {
                                val canon = NikitInspiredEnhancements.canonicalizeOrthography(w, lower, lexicon)
                                if (canon != w) candsToScore.add(canon)
                            }
                            if (org.akshar.linguistics.NepaliGrammarPostProcessor.isSecondPersonVerb(w)) {
                                candsToScore.add(w + "ँ")
                            }
                        }
                        for (w in candsToScore) {
                            val wid = lm.wordId(w)
                            lmWordIds[w] = wid
                            if (wid != 0) {
                                lmLogProbs[state to wid] = lm.logProb(state, wid)
                                lmLogProbs[0L to wid] = lm.logProb(0L, wid)
                            }
                        }
                    }
                }
            }
        }

        fun writeFixture(file: File, compact: Boolean): Int {
            var rows = 0
            openWriter(file).use { w ->
                // Starter entries (for compact mode, only those referenced in `entries`)
                val starters = if (compact) {
                    lexicon.entries.filter { it.word in entries }
                } else {
                    lexicon.entries
                }
                for (e in starters) {
                    w.write(
                        "STARTER\t${esc(e.word)}\t${e.frequency}\t${e.flags}\t" +
                            "${esc(e.aliases.joinToString(","))}\n",
                    )
                    rows++
                }
                for (e in entries.values) {
                    w.write(
                        "ENTRY\t${esc(e.word)}\t${e.frequency}\t${e.flags}\t" +
                            "${esc(e.aliases.joinToString(","))}\n",
                    )
                    rows++
                }
                for ((word, f) in flagsMap) {
                    if (word !in entries) {
                        w.write("FLAGS\t${esc(word)}\t$f\n")
                        rows++
                    }
                }
                for ((word, rom) in romanizations) {
                    if (compact && rom == NepaliPhonetics.romanize(word)) continue
                    w.write("ROMAN\t${esc(word)}\t${esc(rom)}\n")
                    rows++
                }
                for ((lower, list) in listedSpellings) {
                    w.write("LISTED\t${esc(lower)}\t${esc(list.joinToString("|"))}\n")
                    rows++
                }
                for ((key, list) in romanLoose) {
                    if (list.isEmpty()) continue
                    val enc = list.joinToString("|") { esc(it.word) }
                    w.write("LOOSE_HIT\t${esc(key.first)}\t${key.second}\t$enc\n")
                    rows++
                }
                for ((key, list) in romanSkeleton) {
                    if (list.isEmpty()) continue
                    val enc = list.joinToString("|") { esc(it.word) }
                    w.write("SKEL_HIT\t${esc(key.first)}\t${key.second}\t$enc\n")
                    rows++
                }
                for ((key, list) in romanPrefix) {
                    if (list.isEmpty()) continue
                    val enc = list.joinToString("|") { esc(it.word) }
                    w.write("PREFIX_HIT\t${esc(key.first)}\t${key.second}\t$enc\n")
                    rows++
                }
                for ((key, list) in devaSkeleton) {
                    if (list.isEmpty()) continue
                    val enc = list.joinToString("|") { esc(it.word) }
                    w.write("DEVA_SKEL_HIT\t${esc(key.first)}\t${key.second}\t$enc\n")
                    rows++
                }
                for ((key, pref) in preferredForms) {
                    w.write("PREF_FORM\t${key.first}\t${esc(key.second)}\t${esc(pref)}\n")
                    rows++
                }
                for ((lower, list) in misspellings) {
                    val enc = list.joinToString("|") { m ->
                        "${esc(m.entry.word)};${dblHex(m.distance)};${if (m.isConfident) 1 else 0}"
                    }
                    w.write("MISSP\t${esc(lower)}\t$enc\n")
                    rows++
                }
                for ((prev, list) in mweNext) {
                    val enc = list.joinToString("|") { "${esc(it.first)};${it.second}" }
                    w.write("MWE\t${esc(prev)}\t$enc\n")
                    rows++
                }
                for ((pair, bw) in bigrams) {
                    if (compact && pair.second !in entries) continue
                    w.write("BIGRAM\t${esc(pair.first)}\t${esc(pair.second)}\t$bw\n")
                    rows++
                }
                for ((tri, tw) in trigrams) {
                    if (compact && tri.third !in entries) continue
                    w.write("TRIGRAM\t${esc(tri.first)}\t${esc(tri.second)}\t${esc(tri.third)}\t$tw\n")
                    rows++
                }
                for (tok in enKnown.sorted()) {
                    w.write("EN_KNOWN\t${esc(tok)}\n")
                    rows++
                }
                for (tok in enOffensive.sorted()) {
                    w.write("EN_OFF\t${esc(tok)}\n")
                    rows++
                }
                for (tok in enNames.sorted()) {
                    w.write("EN_NAME\t${esc(tok)}\n")
                    rows++
                }
                for ((k, v) in morphRecognise) {
                    val parts = k.split('\u0001')
                    w.write("MORPH_REC\t${parts[0]}\t${parts[1]}\t${parts[2]}\t${esc(parts[3])}\t$v\n")
                    rows++
                }
                for ((k, list) in morphDecomp) {
                    val parts = k.split('\u0001')
                    val enc = list.joinToString("|") { "${esc(it.first)};${dblHex(it.second)}" }
                    w.write("MORPH_DEC\t${parts[0]}\t${parts[1]}\t${esc(parts[2])}\t$enc\n")
                    rows++
                }
                for ((word, id) in lmWordIds) {
                    w.write("LM_ID\t${esc(word)}\t$id\n")
                    rows++
                }
                for ((k, next) in lmNextStates) {
                    w.write("LM_STATE\t${k.first}\t${k.second}\t$next\n")
                    rows++
                }
                for ((k, lp) in lmLogProbs) {
                    val bits = java.lang.Float.floatToRawIntBits(lp).toUInt().toString(16)
                    w.write("LM_LP\t${k.first}\t${k.second}\t$bits\n")
                    rows++
                }
                // Overlay data per overlayId (1=empty, 2=filled)
                for (ovId in 1 until overlays.size) {
                    val ov = overlays[ovId] ?: continue
                    val snap = ov.snapshot
                    w.write("OV_ACTIVE\t$ovId\t${if (snap.hasActiveOverlayData) 1 else 0}\n")
                    rows++
                    if (!snap.hasActiveOverlayData) continue
                    for (pw in snap.personalWords) {
                        w.write(
                            "OV_WORD\t$ovId\t${esc(pw.word)}\t${pw.frequency}\t${esc(pw.localeTag)}\t" +
                                "${if (pw.isExplicit) 1 else 0}\t${pw.confirmCount}\t${pw.lastUsedEpochDay}\n",
                        )
                        rows++
                    }
                    for (sc in snap.shortcutList) {
                        w.write("OV_SHORTCUT\t$ovId\t${esc(sc.shortcut)}\t${esc(sc.expansion)}\n")
                        rows++
                    }
                    for (b in snap.blocked.values) {
                        w.write("OV_BLOCKED\t$ovId\t${esc(b)}\n")
                        rows++
                    }
                    for (r in snap.rejections.values) {
                        w.write("OV_REJ\t$ovId\t${esc(r.rawTyped)}\t${esc(r.rejectedText)}\t${r.count}\n")
                        rows++
                    }
                    for (b in snap.bigrams.values) {
                        val bw = ov.userBigramWeight(b.previousWord, b.nextWord)
                        w.write("OV_BIGRAM\t$ovId\t${esc(b.previousWord)}\t${esc(b.nextWord)}\t$bw\n")
                        rows++
                    }
                    for (u in snap.wordUsages.values) {
                        val ub = ov.wordUsageBoost(u.word)
                        w.write("OV_USAGE\t$ovId\t${esc(u.word)}\t${u.count}\t${dblHex(ub)}\n")
                        rows++
                    }
                    // Romanized query-dependent overlay outputs
                    val queriedRomans = touchedRomanQueries.filter { it.second == ovId }.map { it.first }.toSet()
                    for (q in queriedRomans) {
                        val matches = ov.personalWordsMatchingRoman(q)
                        if (matches.isNotEmpty()) {
                            val enc = matches.joinToString("|") { "${esc(it.first.word)};${dblHex(it.second)}" }
                            w.write("OV_ROM_MATCH\t$ovId\t${esc(q)}\t$enc\n")
                            rows++
                        }
                        val prefs = ov.activeRomanizedPreferences(q)
                        if (prefs.isNotEmpty()) {
                            val enc = prefs.joinToString("|") { p ->
                                "${esc(p.romanKey)};${esc(p.targetWord)};${if (p.isVerbatim) 1 else 0};" +
                                    "${p.acceptCount};${p.rejectCount};${p.lastUsedEpochDay}"
                            }
                            w.write("OV_ACTIVE_PREF\t$ovId\t${esc(q)}\t$enc\n")
                            rows++
                        }
                        val pfx = ov.personalWordsWithRomanPrefix(q, 4)
                        if (pfx.isNotEmpty()) {
                            val enc = pfx.joinToString("|") { esc(it.word) }
                            w.write("OV_ROM_PFX\t$ovId\t${esc(q)}\t$enc\n")
                            rows++
                        }
                        val pv = if (ov.prefersVerbatimRoman(q)) 1 else 0
                        val pn = if (ov.prefersNepaliRoman(q)) 1 else 0
                        if (pv == 1 || pn == 1) {
                            w.write("OV_PREFERS\t$ovId\t${esc(q)}\t$pv\t$pn\n")
                            rows++
                        }
                        val choice = ov.romanizedChoice(q)
                        if (choice != null) {
                            w.write(
                                "OV_CHOICE\t$ovId\t${esc(q)}\t${esc(choice.targetWord)}\t" +
                                    "${if (choice.isVerbatim) 1 else 0}\t${choice.evidence}\t" +
                                    "${dblHex(choice.strength)}\n",
                            )
                            rows++
                        }
                        // Also record per-target preference boost and rejection count
                        val targets = snap.romanPreferences[q.lowercase()].orEmpty().map { it.targetWord }.toSet()
                        for (tgt in targets) {
                            val pb = ov.romanizedPreferenceBoost(q, tgt)
                            if (pb > 0.0) {
                                w.write("OV_PREF_BOOST\t$ovId\t${esc(q)}\t${esc(tgt)}\t${dblHex(pb)}\n")
                                rows++
                            }
                        }
                    }
                }
            }
            return rows
        }
    }

    // -------------------------------------------------------------------------
    // Optional Kotlin hot-path benchmark on this machine
    // -------------------------------------------------------------------------

    private fun runKotlinTimings(
        lexicon: NepaliCoreLexicon,
        english: EnglishWordEngine,
        allDictWords: List<String>,
        listedRomanRows: List<String>,
    ) {
        val rng = Random(42)
        val normInputs = allDictWords.take(20_000)
        val romInputs = allDictWords.take(20_000)
        val looseInputs = listedRomanRows.take(10_000)
        val latticeInputs = listedRomanRows.take(2_000)
        val parityDir = propOrEnv("akshar.translit.parity.dir", "AKSHAR_TRANSLIT_PARITY_DIR")
            .ifEmpty { "/home/blackkspydo/data/raj-projects/akshar-data/scratch/rust-core/translit-parity" }
        val numFile = File(parityDir, "numbers.tsv")
        val numInputs = if (numFile.isFile) {
            numFile.useLines { lines ->
                lines.filter { it.startsWith("NUM_NORM\t") }
                    .map { it.split('\t')[9] }
                    .take(2_000)
                    .toList()
            }
        } else {
            generateNumberSentences(2_000, rng)
        }
        val translitInputs = listedRomanRows.take(2_000)
        val tr = RomanizedNepaliTransliterator(
            lexicon,
            english,
            TransliterationEnhancementConfig.ARCHITECTURE_A,
        )

        fun bench(name: String, ops: Int, warmup: Int, repeats: Int, fn: () -> Long) {
            var sink = 0L
            repeat(warmup) { sink += fn() }
            val timesNs = LongArray(repeats)
            for (r in 0 until repeats) {
                val t0 = System.nanoTime()
                sink += fn()
                timesNs[r] = System.nanoTime() - t0
            }
            timesNs.sort()
            val medianNs = timesNs[repeats / 2]
            val usPerOp = medianNs.toDouble() / 1000.0 / ops.toDouble()
            println("KT_BENCH\t$name\tops=$ops\trepeats=$repeats\tmedian_us_per_op=%.3f\tsink=$sink".format(usPerOp))
        }

        bench("normalize_devanagari", normInputs.size, 3, 7) {
            var acc = 0L
            for (w in normInputs) acc += DevanagariUnicodeComposer.normalizeDevanagari(w).length
            acc
        }
        bench("compose_preeti_full", 5_000, 3, 7) {
            var acc = 0L
            for (i in 0 until 5_000) {
                val a = DevanagariUnicodeComposer.compose("व्य\u200Cि", "क", true, true)
                acc += a.insertText.length
            }
            acc
        }
        bench("akshara_prev_next", normInputs.size, 3, 7) {
            var acc = 0L
            for (w in normInputs) {
                val mid = w.length / 2
                acc += DevanagariDeletionEngine.previousAksharaBoundary(w, mid)
                acc += DevanagariDeletionEngine.nextAksharaBoundary(w, mid)
            }
            acc
        }
        bench("romanize", romInputs.size, 3, 7) {
            var acc = 0L
            for (w in romInputs) acc += NepaliPhonetics.romanize(w).length
            acc
        }
        bench("loose_key", looseInputs.size, 3, 7) {
            var acc = 0L
            for (w in looseInputs) acc += NepaliPhonetics.looseKey(w).length
            acc
        }
        bench("lattice_enh", latticeInputs.size, 2, 5) {
            var acc = 0L
            for (w in latticeInputs) acc += PhoneticSyllableLattice.generate(w, 8, true).size
            acc
        }
        bench("nikit_hdkey", normInputs.size, 3, 7) {
            var acc = 0L
            for (w in normInputs) acc += NikitInspiredEnhancements.orthographicKey(w).length
            acc
        }
        bench("numbers_normalize", numInputs.size, 2, 5) {
            var acc = 0L
            for (s in numInputs) acc += NepaliNumberEngine.normalize(s).length
            acc
        }
        bench("transliterate_arch_a", translitInputs.size, 2, 5) {
            var acc = 0L
            for (w in translitInputs) acc += tr.transliterate(w, maxCandidates = 5).size
            acc
        }
    }
}
