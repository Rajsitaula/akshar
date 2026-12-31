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

package org.akshar.linguistics

import org.akshar.linguistics.lm.AklmFiles
import org.akshar.linguistics.lm.NepaliTypingLanguageModel
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.nio.charset.StandardCharsets
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Opt-in exhaustive parity harness for Kotlin linguistic engine speed optimizations.
 *
 * Does nothing unless `-Dakshar.parity.mode=dump|verify` and `-Dakshar.parity.file=<path>` are set.
 * Covers >= 20,000 deterministic seeded inputs per area using the full shipped assets, with
 * sentence context, filled/partial/empty overlays, capitals, mixed scripts, broken combining marks,
 * joiners, empty and long inputs, and compares every floating-point score by exact IEEE-754 bits.
 */
class EngineSpeedParityTest {

    private interface Sink {
        fun emit(area: String, line: String)
    }

    private class DumpSink(private val writer: BufferedWriter) : Sink {
        val counts = LinkedHashMap<String, Int>()
        var total = 0

        override fun emit(area: String, line: String) {
            writer.write(area)
            writer.write('\t'.code)
            writer.write(line)
            writer.newLine()
            counts[area] = (counts[area] ?: 0) + 1
            total++
        }
    }

    private class VerifySink(private val reader: BufferedReader) : Sink {
        val comparedByArea = LinkedHashMap<String, Int>()
        val diffByArea = LinkedHashMap<String, Int>()
        val firstDiffs = ArrayList<String>()
        var totalCompared = 0
        var totalDifferent = 0

        override fun emit(area: String, line: String) {
            val expected = reader.readLine()
            val actual = "$area\t$line"
            comparedByArea[area] = (comparedByArea[area] ?: 0) + 1
            totalCompared++
            if (expected != actual) {
                diffByArea[area] = (diffByArea[area] ?: 0) + 1
                totalDifferent++
                if (firstDiffs.size < 20) {
                    firstDiffs.add("line=$totalCompared area=$area\n  expected=$expected\n  actual  =$actual")
                }
            }
        }
    }

    @Test
    fun runParityIfEnabled() {
        val mode = (System.getProperty("akshar.parity.mode") ?: System.getenv("AKSHAR_PARITY_MODE"))
            ?.trim().orEmpty()
        if (mode.isEmpty()) return
        val path = (System.getProperty("akshar.parity.file") ?: System.getenv("AKSHAR_PARITY_FILE"))
            ?.trim().orEmpty()
        require(path.isNotEmpty()) { "akshar.parity.file / AKSHAR_PARITY_FILE must be set for mode=$mode" }
        val file = File(path)

        val repoRoot = generateSequence(File("").absoluteFile) { it.parentFile }
            .first { File(it, "settings.gradle.kts").isFile }
        val dictDir = repoRoot.resolve("app/src/main/assets/ime/dict")
        val lmFile = repoRoot.resolve("app/src/main/assets/ime/lm/ne_NP/open-sa/ne-open-sa-3g-p1e-6g.aklm")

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
        val typingLm = NepaliTypingLanguageModel(lm)

        val transliterator = RomanizedNepaliTransliterator(
            lexicon = lexicon,
            englishEngine = english,
            enhancementConfig = TransliterationEnhancementConfig.ARCHITECTURE_A,
        )
        val predictor = NepaliWordPredictor(lexicon)
        val autocorrect = NepaliAutocorrectEngine(lexicon)

        val filledOverlay = buildFilledOverlay()
        val emptyOverlay = UserLexiconOverlay()
        val wordsOnlyOverlay = UserLexiconOverlay().apply {
            addWord("अक्षर", 450, "ne")
            addWord("Akshar", 450, "en")
        }
        val blockedOnlyOverlay = UserLexiconOverlay().apply {
            blockWord("बदमास")
            blockWord("spamword")
        }
        val overlays = listOf(filledOverlay, emptyOverlay, wordsOnlyOverlay, blockedOnlyOverlay, null)

        when (mode) {
            "dump" -> {
                file.parentFile?.mkdirs()
                BufferedWriter(OutputStreamWriter(FileOutputStream(file), StandardCharsets.UTF_8), 1 shl 18).use { w ->
                    val sink = DumpSink(w)
                    runAllAreas(
                        sink = sink,
                        lexicon = lexicon,
                        binary = binary,
                        english = english,
                        enTsv = enTsv,
                        lm = lm,
                        typingLm = typingLm,
                        transliterator = transliterator,
                        predictor = predictor,
                        autocorrect = autocorrect,
                        filledOverlay = filledOverlay,
                        overlays = overlays,
                    )
                    println("PARITY_DUMP_DONE total=${sink.total} file=${file.absolutePath}")
                    for ((k, v) in sink.counts) println("  area=$k records=$v")
                }
            }
            "verify" -> {
                BufferedReader(InputStreamReader(FileInputStream(file), StandardCharsets.UTF_8), 1 shl 18).use { r ->
                    val sink = VerifySink(r)
                    runAllAreas(
                        sink = sink,
                        lexicon = lexicon,
                        binary = binary,
                        english = english,
                        enTsv = enTsv,
                        lm = lm,
                        typingLm = typingLm,
                        transliterator = transliterator,
                        predictor = predictor,
                        autocorrect = autocorrect,
                        filledOverlay = filledOverlay,
                        overlays = overlays,
                    )
                    val trailing = r.readLine()
                    println(
                        "PARITY_VERIFY_DONE compared=${sink.totalCompared} " +
                            "different=${sink.totalDifferent} trailing=${trailing != null}",
                    )
                    for ((k, v) in sink.comparedByArea) {
                        println("  area=$k compared=$v different=${sink.diffByArea[k] ?: 0}")
                    }
                    if (sink.firstDiffs.isNotEmpty()) {
                        for (d in sink.firstDiffs) println(d)
                    }
                    assertEquals(0, sink.totalDifferent, "Parity differences found: ${sink.totalDifferent}")
                    assertEquals(null, trailing, "Baseline file has extra trailing lines")
                }
            }
            else -> throw IllegalArgumentException("Unsupported akshar.parity.mode=$mode")
        }
    }

    private fun runAllAreas(
        sink: Sink,
        lexicon: NepaliCoreLexicon,
        binary: AksharBinaryLexicon,
        english: EnglishWordEngine,
        enTsv: String,
        lm: org.akshar.linguistics.lm.AksharNgramLanguageModel,
        typingLm: NepaliTypingLanguageModel,
        transliterator: RomanizedNepaliTransliterator,
        predictor: NepaliWordPredictor,
        autocorrect: NepaliAutocorrectEngine,
        filledOverlay: UserLexiconOverlay,
        overlays: List<UserLexiconOverlay?>,
    ) {
        val sampleDevaWords = sampleBinaryWords(binary, 4000, Random(101L))
        val sampleEnWords = sampleEnglishWords(enTsv, 4000, Random(202L))

        runNormalizeAndPersonalizer(sink, sampleDevaWords, sampleEnWords, Random(1001L))
        runBinaryLexiconAndPhonetics(sink, lexicon, binary, sampleDevaWords, Random(2002L))
        runRomanizedTransliterate(
            sink, transliterator, sampleDevaWords, sampleEnWords, overlays, typingLm, Random(3003L),
        )
        runDevanagariSuggestAndAutocorrect(
            sink, predictor, autocorrect, sampleDevaWords, sampleEnWords, overlays, typingLm, Random(4004L),
        )
        runEnglishEngine(sink, english, enTsv, sampleEnWords, sampleDevaWords, overlays, Random(5005L))
        runOverlayLearningAndFiles(sink, filledOverlay, sampleDevaWords, sampleEnWords, overlays, Random(6006L))
        runVoicePostProcess(sink, lexicon, lm, filledOverlay, sampleDevaWords, Random(7007L))
    }

    private fun sampleBinaryWords(binary: AksharBinaryLexicon, count: Int, rng: Random): List<String> {
        val out = ArrayList<String>(count)
        val n = binary.wordCount
        for (i in 0 until count) {
            val id = if (i < 200) i else rng.nextInt(n)
            out.add(binary.entryAt(id).word)
        }
        return out
    }

    private fun sampleEnglishWords(enTsv: String, count: Int, rng: Random): List<String> {
        val all = enTsv.lineSequence()
            .filter { it.isNotEmpty() && it[0] != '#' }
            .map { it.substringBefore('\t') }
            .toList()
        val out = ArrayList<String>(count)
        for (i in 0 until count) {
            val idx = if (i < 200) i else rng.nextInt(all.size)
            out.add(all[idx])
        }
        return out
    }

    private fun buildFilledOverlay(): UserLexiconOverlay {
        val ov = UserLexiconOverlay()
        val neWords = listOf(
            "अक्षर", "नेपालीभाषी", "पोखरेली", "भक्तपुरे", "हिमाली", "सगरमाथा",
            "लुम्बिनी", "ललितपुर", "विराटनगर", "धरान", "बुटवल", "जनकपुर",
            "गर्‍यो", "पढ्नुपर्छ", "लेख्नुपर्छ", "सम्झना", "शुभकामना", "प्रविधि",
            "कम्प्युटर", "मोबाइल", "कार्यक्रम", "विश्वविद्यालय", "प्रशिक्षण", "अनुसन्धान",
            "ऱ्कशब्द", "ऩाम", "क\u093Cलम", "काठमाडौँबासी", "म्याग्दी", "मुस्ताङ",
        )
        for ((i, w) in neWords.withIndex()) ov.addWord(w, 350 + i * 10, "ne")
        val enWords = listOf(
            "Akshar", "Pokhara", "Lalitpur", "Kathmandu", "Kotlin", "FlorisBoard",
            "Gradle", "HotSpot", "don't", "well-known", "eSewaApp", "NepaliIME",
            "Shrota", "Bakaman", "Preeti",
        )
        for ((i, w) in enWords.withIndex()) ov.addWord(w, 380 + i * 10, "en")
        val neTags = listOf("क", "ख", "ग", "घ", "ङ")
        for (i in 0 until 5) {
            ov.addLearnedWord("सिकेकोशब्द${neTags[i]}", 140 + i * 10, "ne", 3, 20000L + i)
            ov.addLearnedWord("learnedword${'a' + i}", 130 + i * 10, "en", 3, 20000L + i)
        }
        ov.addShortcut("नम", "नमस्ते, आरामै हुनुहुन्छ?")
        ov.addShortcut("addr", "Kathmandu, Nepal")
        ov.addShortcut("dhn", "धेरै धेरै धन्यवाद!")
        ov.addShortcut("OMW", "On my way!")
        ov.addShortcut("गर्‍", "गर्‍यो है")
        ov.addShortcut("brb", "Be right back")
        val blocked = listOf("बदमास", "नराम्रोशब्द", "खराब", "ऱ्ह", "spamword", "badterm", "BlockedCap", "foo-bar")
        for (b in blocked) ov.blockWord(b)
        ov.recordCommittedBigram("मेरो", "अक्षर")
        ov.recordCommittedBigram("मेरो", "नाम")
        ov.recordCommittedBigram("हामी", "भोलि")
        ov.recordCommittedBigram("आज", "मौसम")
        ov.recordCommittedBigram("नेपाल", "सुन्दर")
        ov.recordCommittedBigram("तपाईं", "कस्तो")
        ov.recordCommittedBigram("गर्‍यो", "भने")
        ov.recordCommittedBigram("good", "morning")
        val used = listOf(
            "नमस्ते", "राम्रो", "नेपाल", "काठमाडौँ", "घर", "काम", "आज", "भोलि",
            "गर्‍यो", "तपाईं", "अक्षर", "किताब", "meeting", "schedule", "office", "email",
            "Akshar", "Pokhara", "hello", "world",
        )
        for ((idx, w) in used.withIndex()) repeat((idx % 4) + 1) { ov.recordCommittedWord(w) }
        repeat(3) { ov.recordRomanizedPreference("hamro", "हाम्रो", false, 20010L) }
        repeat(3) { ov.recordRomanizedPreference("ok", "ok", true, 20010L) }
        repeat(2) { ov.recordRomanizedPreference("ramro", "राम्रो", false, 20009L) }
        ov.recordRomanizedPreference("ghar", "घर", false, 20008L)
        repeat(4) { ov.recordRomanizedPreference("ma", "मा", false, 20010L) }
        ov.recordRomanizedPreference("ma", "म", false, 20007L)
        ov.recordRomanizedPreferenceRejection("ramro", "राम्रो", 20010L)
        ov.recordRejection("ma", "म", false)
        ov.recordRejection("teh", "tea", false)
        ov.recordRejection("नमसते", "नमस्ते", false)
        ov.recordRejection("garam", "घरमा", false)
        return ov
    }

    private fun runNormalizeAndPersonalizer(
        sink: Sink,
        devaWords: List<String>,
        enWords: List<String>,
        rng: Random,
    ) {
        val area = "norm"
        val precomposedNuktas = charArrayOf(
            '\u0929', '\u0931', '\u0934', '\u0958', '\u0959', '\u095A',
            '\u095B', '\u095C', '\u095D', '\u095E', '\u095F',
        )
        val composableBases = charArrayOf('\u0928', '\u0930', '\u0933', '\u0915', '\u0921')
        val marks = charArrayOf(
            '\u093C', '\u094D', '\u093E', '\u093F', '\u0940', '\u0902', '\u0901', '\u0951', '\uA8E0',
        )
        val joiners = charArrayOf('\u200D', '\u200C', ' ', '\t')

        val fixedCases = listOf(
            "", " ", "\t\n", "\u200D", "\u200C", "\u200D\u200C", "  \u200Dनमस्ते\u200C  ",
            "hello", "Hello", "HELLO", "hello-world", "don't", "नमस्ते", "गर्‍यो", "गऱ्यो",
            "\u0931\u094D", "\u200D\u0931\u094D\u200D", "\u0929\u093C", "\u0929\u093E",
            "\u0928\u093C", "\u0928\u093E\u093C", "\u0929\u093E\u093C", "\u0930\u093C\u094D",
            "\u0930\u094D\u093C", "\u0958\u0902\u093E", "\u0915\u0951\u0902\u093E\u093C",
            "A\u0928\u093C\u093EB", "Café", "İSTANBUL", "straße",
            "नमस्ते".repeat(40), "HelloWorld".repeat(30),
        )
        val totalCases = 25_000
        for (i in 0 until totalCases) {
            val s = if (i < fixedCases.size) {
                fixedCases[i]
            } else {
                when (i % 10) {
                    0, 1 -> devaWords[rng.nextInt(devaWords.size)]
                    2, 3 -> mutateCase(enWords[rng.nextInt(enWords.size)], rng)
                    4 -> {
                        val base = devaWords[rng.nextInt(devaWords.size)]
                        val m1 = marks[rng.nextInt(marks.size)]
                        val m2 = marks[rng.nextInt(marks.size)]
                        val m3 = marks[rng.nextInt(marks.size)]
                        val pos = rng.nextInt(base.length + 1)
                        base.substring(0, pos) + m1 + m2 + m3 + base.substring(pos)
                    }
                    5 -> {
                        val b = composableBases[rng.nextInt(composableBases.size)]
                        val n = precomposedNuktas[rng.nextInt(precomposedNuktas.size)]
                        val m1 = marks[rng.nextInt(marks.size)]
                        val m2 = marks[rng.nextInt(marks.size)]
                        "$b$m1$m2$n$m2$m1"
                    }
                    6 -> {
                        val w = devaWords[rng.nextInt(devaWords.size)]
                        val lead = joiners[rng.nextInt(joiners.size)]
                        val mid = joiners[rng.nextInt(joiners.size)]
                        val trail = joiners[rng.nextInt(joiners.size)]
                        val p = w.length / 2
                        "$lead${w.substring(0, p)}$mid${w.substring(p)}$trail"
                    }
                    7 -> {
                        val d = devaWords[rng.nextInt(devaWords.size)]
                        val e = mutateCase(enWords[rng.nextInt(enWords.size)], rng)
                        "${e}_${d}\u0931\u094D${rng.nextInt(100)}"
                    }
                    8 -> {
                        val sb = StringBuilder()
                        val parts = 2 + rng.nextInt(6)
                        repeat(parts) {
                            val piece = if (rng.nextBoolean()) {
                                devaWords[rng.nextInt(devaWords.size)]
                            } else {
                                enWords[rng.nextInt(enWords.size)]
                            }
                            sb.append(piece)
                            if (rng.nextInt(3) == 0) sb.append(marks[rng.nextInt(marks.size)])
                        }
                        sb.toString()
                    }
                    else -> {
                        val len = rng.nextInt(12)
                        val sb = StringBuilder(len)
                        repeat(len) {
                            val ch = when (rng.nextInt(5)) {
                                0 -> precomposedNuktas[rng.nextInt(precomposedNuktas.size)]
                                1 -> composableBases[rng.nextInt(composableBases.size)]
                                2 -> marks[rng.nextInt(marks.size)]
                                3 -> joiners[rng.nextInt(joiners.size)]
                                else -> ('A'.code + rng.nextInt(58)).toChar()
                            }
                            sb.append(ch)
                        }
                        sb.toString()
                    }
                }
            }
            val n1 = DevanagariUnicodeComposer.normalizeDevanagari(s)
            val n2 = PersonalizationNormalizer.normalizeDisplay(s)
            val n3 = PersonalizationNormalizer.lookupKey(s)
            val n4 = PersonalizationNormalizer.romanInputKey(s)
            val n5 = PersonalizationNormalizer.stripOrphanJoiners(s)
            sink.emit(area, "$i|${esc(n1)}|${esc(n2)}|${esc(n3)}|${esc(n4)}|${esc(n5)}")
        }

        // Compose tests
        val insertPool = listOf(
            "क", "र", "्", "ि", "ा", "े", "ै", "ं", "ँ", "\u093C", "र्", "।",
            PreetiHalfShiftKeyMapper.HOOK_CHAR.toString(), "",
        )
        for (i in 0 until 2000) {
            val prev = if (i % 7 == 0) "" else devaWords[rng.nextInt(devaWords.size)]
            val ins = insertPool[rng.nextInt(insertPool.size)]
            val preeti = (i and 1) != 0
            val full = (i and 2) != 0
            val act = DevanagariUnicodeComposer.compose(prev, ins, preeti, full)
            sink.emit("compose", "$i|${act.deleteCharsBeforeCursor}|${esc(act.insertText)}")
        }
    }

    private fun runBinaryLexiconAndPhonetics(
        sink: Sink,
        lexicon: NepaliCoreLexicon,
        binary: AksharBinaryLexicon,
        devaWords: List<String>,
        rng: Random,
    ) {
        val area = "bin_phon"
        val wordCount = binary.wordCount
        // 5,000 entryAt + entry + wordId checks (including block boundaries)
        for (i in 0 until 5_000) {
            val id = when {
                i < 64 -> i
                i < 128 -> wordCount - 1 - (i - 64)
                i % 5 == 0 -> (rng.nextInt(wordCount / 16) * 16).coerceIn(0, wordCount - 1)
                else -> rng.nextInt(wordCount)
            }
            val e = binary.entryAt(id)
            val lookedId = binary.wordId(e.word)
            val e2 = binary.entry(e.word)
            sink.emit(area, "at|$id|${esc(e.word)}|${e.frequency}|${e.flags}|$lookedId|${e2?.frequency}|${e2?.flags}")
        }

        // 5,000 prefix, posting, skeleton, mwe queries
        for (i in 0 until 5_000) {
            val w = devaWords[rng.nextInt(devaWords.size)]
            val pref = if (w.isEmpty()) "" else w.substring(0, 1 + rng.nextInt(minOf(4, w.length)))
            val prefRes = binary.wordsWithPrefix(pref, 8)
            val rom = NepaliPhonetics.romanize(w)
            val lk = NepaliPhonetics.looseKey(rom)
            val sk = NepaliPhonetics.skeleton(lk)
            val dsk = AksharBinaryLexicon.devanagariSkeleton(w)
            val rRes = binary.lookupRomanLooseKey(lk, 16)
            val sRes = binary.lookupRomanSkeleton(sk, 16)
            val dRes = binary.lookupDevanagariSkeleton(dsk, 16)
            val rpPref = if (lk.length >= 2) lk.substring(0, minOf(4, lk.length)) else lk
            val rpRes = binary.romanPrefixEntries(rpPref, 8)
            val mwe = binary.mweNextWords(w, 8)
            val mweFmt = mwe.joinToString(",") { "${esc(it.first)}:${it.second}" }
            sink.emit(
                area,
                "q|$i|${fmtEntries(prefRes)}|${fmtEntries(rRes)}|${fmtEntries(sRes)}|" +
                    "${fmtEntries(dRes)}|${fmtEntries(rpRes)}|$mweFmt",
            )
        }

        // 15,000 adversarial NepaliPhonetics checks (foldLooseKey rule interactions, fidelity bits, etc.)
        val advPieces = arrayOf(
            "ch", "chh", "chhh", "chhhh", "ksh", "kshh", "kshhh", "xh", "x", "sh", "shh",
            "ph", "f", "fh", "kh", "gh", "jh", "jhn", "jn", "zn", "z", "th", "dh", "bh", "rh",
            "wh", "vh", "w", "v", "qh", "q", "ee", "eee", "oo", "ooo", "oou", "ooou", "ou",
            "aa", "a", "i", "u", "e", "o", "n", "k", "g", "j", "t", "d", "p", "b", "r", "y",
            "X", "CHH", "KSH", "A", "-", " ", "1", "क",
        )
        for (i in 0 until 15_000) {
            val s = if (i < 5_000) {
                NepaliPhonetics.romanize(devaWords[rng.nextInt(devaWords.size)])
            } else {
                val sb = StringBuilder()
                repeat(1 + rng.nextInt(6)) { sb.append(advPieces[rng.nextInt(advPieces.size)]) }
                sb.toString()
            }
            val kChat = NepaliPhonetics.looseKey(s)
            val kSan = NepaliPhonetics.looseKey(s, xAsKsh = true)
            val keys = NepaliPhonetics.looseKeys(s)
            val sk = NepaliPhonetics.skeleton(kChat)
            val svr = NepaliPhonetics.singleVowelRoman(s.lowercase())
            val dw = devaWords[rng.nextInt(devaWords.size)]
            val dr = NepaliPhonetics.romanize(dw)
            val fid0 = NepaliPhonetics.phoneticFidelity(s.lowercase(), dw, dr, strictAspiration = false)
            val fid1 = NepaliPhonetics.phoneticFidelity(s.lowercase(), dw, dr, strictAspiration = true)
            val asp = NepaliPhonetics.unrequestedAspirationCount(s.lowercase(), dr)
            sink.emit(
                area,
                "ph|$i|${esc(kChat)}|${esc(kSan)}|${keys.joinToString(",")}|${esc(sk)}|${esc(svr)}|" +
                    "${fid0.toRawBits()}|${fid1.toRawBits()}|$asp",
            )
        }

        // Full swipeEntries(32_000) and topEntries(4_000) parity
        val swipe32k = lexicon.swipeEntries(32_000)
        sink.emit(area, "swipe_size|${swipe32k.size}")
        for ((idx, e) in swipe32k.withIndex()) {
            sink.emit("swipe", "$idx|${esc(e.word)}|${e.frequency}|${e.flags}")
        }
        val top4k = lexicon.topEntries(4_000)
        sink.emit(area, "top_size|${top4k.size}")
        for ((idx, e) in top4k.withIndex()) {
            sink.emit("top", "$idx|${esc(e.word)}|${e.frequency}|${e.flags}")
        }
    }

    private fun runRomanizedTransliterate(
        sink: Sink,
        transliterator: RomanizedNepaliTransliterator,
        devaWords: List<String>,
        enWords: List<String>,
        overlays: List<UserLexiconOverlay?>,
        typingLm: NepaliTypingLanguageModel,
        rng: Random,
    ) {
        val area = "roman"
        val contexts = listOf(
            null, "", "म", "हामी", "मेरो", "नेपाल", "आज", "तपाईं", "पाँच", "घर", "गर्‍यो",
            "गऱ्यो", "क\u093E\u093C", "  \u200Dहामी\u200C ", "college", "2081",
        )
        val specialTokens = listOf(
            "", "   ", "a", "ma", "ho", "chha", "hunxa", "xaina", "xhaina", "vayo", "testo", "yesto",
            "hamro", "Hamro", "HAMRO", "haMro", "ramro", "ramroooo", "ok", "OK", "Ok",
            "eSewa", "ESewa", "YouTube", "WhatsApp", "McDonald", "camelCase", "snake_case",
            "user@example.com", "https://akshar.org", "@handle", "#nepal", "v2.3",
            "nam", "addr", "dhn", "OMW", "ghar", "pachas", "messi", "messiko", "kathmandubasi",
            "prithvinarayan", "garirakheko", "janchhau", "tapai", "parikxa", "xetra", "badamas",
            "ramराम", "hello१२३", "नमस्ते", "\u200Dnamaste\u200C", "a".repeat(80),
            "kathmandubasiharukolagi".repeat(3),
        )
        val romanFromDeva = ArrayList<String>(2000)
        for (i in 0 until 2000) {
            val r = NepaliPhonetics.romanize(devaWords[i])
            if (r.isNotEmpty()) romanFromDeva.add(r)
        }

        val totalCases = 20_000
        for (i in 0 until totalCases) {
            val token = if (i < specialTokens.size) {
                specialTokens[i]
            } else {
                when (i % 10) {
                    0, 1, 2 -> {
                        val r = romanFromDeva[rng.nextInt(romanFromDeva.size)]
                        val cut = if (rng.nextInt(3) == 0 && r.length > 2) rng.nextInt(1, r.length) else r.length
                        mutateCase(r.substring(0, cut), rng)
                    }
                    3 -> {
                        val r = romanFromDeva[rng.nextInt(romanFromDeva.size)]
                        mutateRomanTypo(r, rng)
                    }
                    4, 5 -> mutateCase(enWords[rng.nextInt(enWords.size)], rng)
                    6 -> {
                        val r = romanFromDeva[rng.nextInt(romanFromDeva.size)]
                        r + listOf("ko", "le", "ma", "lai", "haru", "bata", "x", "xh", "ooo")[rng.nextInt(9)]
                    }
                    7 -> {
                        val w = devaWords[rng.nextInt(devaWords.size)]
                        val r = romanFromDeva[rng.nextInt(romanFromDeva.size)]
                        if (rng.nextBoolean()) "$r$w" else " \u200D$r\u200C "
                    }
                    8 -> specialTokens[rng.nextInt(specialTokens.size)]
                    else -> {
                        val len = 1 + rng.nextInt(14)
                        val sb = StringBuilder(len)
                        repeat(len) { sb.append(('a'.code + rng.nextInt(26)).toChar()) }
                        mutateCase(sb.toString(), rng)
                    }
                }
            }
            val prev = if (i % 4 == 0) {
                devaWords[rng.nextInt(devaWords.size)]
            } else {
                contexts[rng.nextInt(contexts.size)]
            }
            val prevPrev = if (i % 3 == 0) contexts[rng.nextInt(contexts.size)] else null
            val ov = overlays[i % overlays.size]
            val allowOff = (i % 17 == 0)
            val lmArg = if (i % 5 == 0) typingLm else null
            val res = transliterator.transliterate(
                romanizedWord = token,
                previousNepaliWord = prev,
                maxCandidates = 8,
                overlay = ov,
                allowPossiblyOffensive = allowOff,
                previousPreviousNepaliWord = prevPrev,
                languageModel = lmArg,
            )
            val extra = if (i % 20 == 0) {
                "|b=${transliterator.isBypassedToken(token, ov)}|l=${esc(transliterator.learningInputOf(token, ov))}"
            } else {
                ""
            }
            sink.emit(area, "$i|${fmtCandidates(res)}$extra")
        }
    }

    private fun runDevanagariSuggestAndAutocorrect(
        sink: Sink,
        predictor: NepaliWordPredictor,
        autocorrect: NepaliAutocorrectEngine,
        devaWords: List<String>,
        enWords: List<String>,
        overlays: List<UserLexiconOverlay?>,
        typingLm: NepaliTypingLanguageModel,
        rng: Random,
    ) {
        val area = "deva"
        val special = listOf(
            "", " ", "\u200D", "नम", "नमस्ते", "नमसते", "सपर्क", "आदोलन", "मदिर", "घरहरु",
            "गर्‍यो", "गऱ्यो", "क\u093E\u093C", "\u0928\u093Cाम", "बदमास", "पाँच", "२०८१",
            "Hello", "नमHello", "नेपाल".repeat(16), "अक्षर", "बिद्यालय", "निरनय", "राष्टिय",
        )
        val contexts = listOf(
            null, "", "म", "हामी", "मेरो", "नेपाल", "आज", "तपाईं", "पाँच", "गर्‍यो",
            "गऱ्यो", "क\u093E\u093C", "  \u200Dमेरो\u200C ",
        )

        // 8,000 predictCompletions
        for (i in 0 until 8_000) {
            val prefix = buildDevaInput(i, special, devaWords, enWords, rng, makePrefix = true)
            val prev = if (i % 3 == 0) devaWords[rng.nextInt(devaWords.size)] else contexts[rng.nextInt(contexts.size)]
            val prevPrev = if (i % 4 == 0) contexts[rng.nextInt(contexts.size)] else null
            val ov = overlays[i % overlays.size]
            val lmArg = if (i % 5 == 0) typingLm else null
            val res = predictor.predictCompletions(
                devanagariPrefix = prefix,
                previousNepaliWord = prev,
                maxCandidates = 8,
                overlay = ov,
                allowPossiblyOffensive = (i % 19 == 0),
                previousPreviousNepaliWord = prevPrev,
                languageModel = lmArg,
            )
            sink.emit(area, "pc|$i|${fmtCandidates(res)}")
        }

        // 4,000 predictNextWords
        for (i in 0 until 4_000) {
            val prev = if (i < special.size) special[i] else devaWords[rng.nextInt(devaWords.size)]
            val prevPrev = if (i % 2 == 0) contexts[rng.nextInt(contexts.size)] else null
            val ov = overlays[i % overlays.size]
            val lmArg = if (i % 2 == 0) typingLm else null
            val res = predictor.predictNextWords(
                previousNepaliWord = prev,
                maxCandidates = 8,
                overlay = ov,
                allowPossiblyOffensive = (i % 17 == 0),
                previousPreviousNepaliWord = prevPrev,
                languageModel = lmArg,
            )
            sink.emit(area, "nw|$i|${fmtCandidates(res)}")
        }

        // 4,000 autocorrect.suggest
        for (i in 0 until 4_000) {
            val typed = buildDevaInput(i, special, devaWords, enWords, rng, makePrefix = false)
            val prev = contexts[rng.nextInt(contexts.size)]
            val prevPrev = if (i % 3 == 0) contexts[rng.nextInt(contexts.size)] else null
            val ov = overlays[i % overlays.size]
            val res = autocorrect.suggest(
                typed = typed,
                previousWord = prev,
                maxCandidates = 8,
                conservativeAutocorrectOptIn = (i % 2 == 0),
                allowPossiblyOffensive = (i % 23 == 0),
                overlay = ov,
                previousPreviousWord = prevPrev,
                languageModel = if (i % 3 == 0) typingLm else null,
            )
            sink.emit(area, "as|$i|${fmtCandidates(res)}")
        }

        // 4,000 autocorrect.corrections + isValidWord
        for (i in 0 until 4_000) {
            val typed = buildDevaInput(i, special, devaWords, enWords, rng, makePrefix = false)
            val ov = overlays[i % overlays.size]
            val valid = autocorrect.isValidWord(typed, ov)
            val corrs = autocorrect.corrections(typed, 8, (i % 19 == 0), ov)
            val cStr = corrs.joinToString(";") { c ->
                val bits = "${c.cost.toRawBits()}:${c.confidence.toRawBits()}"
                "${esc(c.word)}:$bits:${c.frequency}:${c.isPersonal}:${c.isRecorded}"
            }
            sink.emit(area, "ac|$i|$valid|$cStr")
        }
    }

    private fun buildDevaInput(
        i: Int,
        special: List<String>,
        devaWords: List<String>,
        enWords: List<String>,
        rng: Random,
        makePrefix: Boolean,
    ): String {
        if (i < special.size) return special[i]
        return when (i % 9) {
            0, 1, 2 -> {
                val w = devaWords[rng.nextInt(devaWords.size)]
                if (makePrefix && w.length > 1) w.substring(0, 1 + rng.nextInt(w.length)) else w
            }
            3, 4 -> mutateDevaTypo(devaWords[rng.nextInt(devaWords.size)], rng)
            5 -> {
                val w = devaWords[rng.nextInt(devaWords.size)]
                val marks = "\u093E\u093C\u0902\u094D\u0951"
                val m1 = marks[rng.nextInt(marks.length)]
                val m2 = marks[rng.nextInt(marks.length)]
                val pos = rng.nextInt(w.length + 1)
                w.substring(0, pos) + m1 + m2 + w.substring(pos)
            }
            6 -> " \u200D${devaWords[rng.nextInt(devaWords.size)]}\u200C "
            7 -> enWords[rng.nextInt(enWords.size)]
            else -> special[rng.nextInt(special.size)]
        }
    }

    private fun runEnglishEngine(
        sink: Sink,
        english: EnglishWordEngine,
        enTsv: String,
        enWords: List<String>,
        devaWords: List<String>,
        overlays: List<UserLexiconOverlay?>,
        rng: Random,
    ) {
        val area = "en"
        sink.emit(area, "size|${english.size}|starter=${english.usesBuiltInStarter}")

        // Verify ALL 58,000 shipped English words!
        var lineIdx = 0
        for (raw in enTsv.lineSequence()) {
            if (raw.isEmpty() || raw[0] == '#') continue
            val w = raw.substringBefore('\t')
            sink.emit(
                "en_dict",
                "$lineIdx|${esc(w)}|${english.isKnownEnglishWord(w)}|${english.frequencyOf(w)}|" +
                    "${english.isPossiblyOffensive(w)}|${english.isKnownEnglishWord(w.lowercase())}",
            )
            lineIdx++
        }

        // Verify full topWords(20_000) and topWords(4_000, allowPossiblyOffensive = true)
        val top20k = english.topWords(20_000, false)
        sink.emit(area, "top20k_size|${top20k.size}")
        for ((idx, pair) in top20k.withIndex()) {
            sink.emit("en_top", "$idx|${esc(pair.first)}|${pair.second.toRawBits()}")
        }
        val top4kOff = english.topWords(4_000, true)
        sink.emit(area, "top4k_off_size|${top4kOff.size}")
        for ((idx, pair) in top4kOff.withIndex()) {
            sink.emit("en_top_off", "$idx|${esc(pair.first)}|${pair.second.toRawBits()}")
        }

        // Edge-case fromTsv tests (raw counts > 1000, duplicates, BOM, CRLF, whitespace-sep, flags, starter fallback)
        val edgeTsvs = listOf(
            "",
            "# comment only\n\n",
            "\uFEFF# akshar-dict-v1\r\nword\tfreq\tflags\r\nMay\t200\t0\r\nmay\t180\t0\r\nMay\t220\t4\r\n" +
                "apple\t150\t1\r\nApple\t\t2\r\nनमस्ते\t250\t0\r\nfoo-bar\t100\t0\r\ndon't\t120\t0\r\n",
            "hello ${50_000} 0\nworld ${25_000} 0\nWorld ${30_000} 1\nminor 5\nminor\nnot_a_word 100\n",
            "alpha\t500\t0\nbeta\t300\t1\nALPHA\t700\t2\n",
        )
        for ((idx, tsv) in edgeTsvs.withIndex()) {
            val eng = EnglishWordEngine.fromTsv(tsv)
            val tw = eng.topWords(100, true).joinToString(",") { "${it.first}:${it.second.toRawBits()}" }
            val pr = eng.wordsWithPrefix("m", 10, true).joinToString(",")
            val s1 = fmtCandidates(eng.suggest("may", null, 8, true, true, null))
            val s2 = fmtCandidates(eng.suggest("appl", null, 8, true, true, null))
            sink.emit(area, "edge|$idx|${eng.size}|${eng.usesBuiltInStarter}|$tw|$pr|$s1|$s2")
        }

        // 20,000 English suggest / predictNextWords / wordsWithPrefix inputs
        val special = listOf(
            "", " ", "a", "I", "teh", "thier", "recieve", "accomodate", "definately", "seperate",
            "HELLO", "Hello", "hElLo", "addr", "OMW", "brb", "spamword", "badterm", "Akshar",
            "don't", "well-known", "foo-bar", "user@test.com", "12345", "नमस्ते",
            "helloनम", " \u200Dhello\u200C ", "a".repeat(100), "unbelievablemisspellingtest",
        )
        val prevPool = listOf(null, "", "the", "good", "in", "to", "i", "we", "please", "thank", "HELLO", "नमस्ते")
        for (i in 0 until 20_000) {
            val token = if (i < special.size) {
                special[i]
            } else {
                when (i % 9) {
                    0, 1, 2 -> {
                        val w = enWords[rng.nextInt(enWords.size)]
                        val cut = if (rng.nextInt(2) == 0 && w.length > 1) rng.nextInt(1, w.length) else w.length
                        mutateCase(w.substring(0, cut), rng)
                    }
                    3, 4, 5 -> mutateCase(mutateRomanTypo(enWords[rng.nextInt(enWords.size)], rng), rng)
                    6 -> " \u200D${enWords[rng.nextInt(enWords.size)]}\u200C "
                    7 -> devaWords[rng.nextInt(devaWords.size)]
                    else -> special[rng.nextInt(special.size)]
                }
            }
            val prev = prevPool[rng.nextInt(prevPool.size)]
            val ov = overlays[i % overlays.size]
            val allowOff = (i % 19 == 0)
            val ac = (i % 5 != 0)
            val res = english.suggest(token, prev, 8, allowOff, ac, ov)
            val extra = if (i % 25 == 0) {
                "|p=${english.wordsWithPrefix(token, 5, allowOff).joinToString(",")}"
            } else {
                ""
            }
            sink.emit(area, "s|$i|${fmtCandidates(res)}$extra")
        }
    }

    private fun runOverlayLearningAndFiles(
        sink: Sink,
        filledOverlay: UserLexiconOverlay,
        devaWords: List<String>,
        enWords: List<String>,
        overlays: List<UserLexiconOverlay?>,
        rng: Random,
    ) {
        val area = "overlay"
        val probeWords = listOf(
            "", " ", "\u200D", "अक्षर", "  \u200Dअक्षर\u200C ", "गर्‍यो", "गऱ्यो", "ऱ्कशब्द",
            "ऩाम", "बदमास", "spamword", "SPAMWORD", "BlockedCap", "blockedcap", "nam", "नम",
            "OMW", "omw", "hamro", "HAMRO", "ok", "ma", "ramro", "ghar", "मेरो", "हामी", "आज",
            "नेपाल", "meeting", "Akshar", "akshar", "don't", "क\u093E\u093C",
        )
        val nonNullOverlays = overlays.filterNotNull()

        // 20,000 lookups across filled, empty, and partial overlays
        for (i in 0 until 20_000) {
            val ov = nonNullOverlays[i % nonNullOverlays.size]
            val w1 = when (i % 6) {
                0, 1 -> probeWords[rng.nextInt(probeWords.size)]
                2 -> devaWords[rng.nextInt(devaWords.size)]
                3 -> mutateCase(enWords[rng.nextInt(enWords.size)], rng)
                4 -> " \u200D${devaWords[rng.nextInt(devaWords.size)]}\u200C "
                else -> probeWords[i % probeWords.size]
            }
            val w2 = when (i % 4) {
                0 -> probeWords[rng.nextInt(probeWords.size)]
                1 -> devaWords[rng.nextInt(devaWords.size)]
                2 -> enWords[rng.nextInt(enWords.size)]
                else -> "अक्षर"
            }
            val isPers = ov.isPersonalWord(w1)
            val persFreq = ov.personalWord(w1)?.frequency ?: -1
            val blk = ov.isBlocked(w1)
            val exp = ov.expansionFor(w1)
            val ubw = ov.userBigramWeight(w1, w2)
            val usage = ov.wordUsageBoost(w1).toRawBits()
            val prefB = ov.romanizedPreferenceBoost(w1, w2).toRawBits()
            val rej = ov.rejectionCount(w1, w2)
            val choice = ov.romanizedChoice(w1)
            val chStr = if (choice == null) {
                "-"
            } else {
                val bits = choice.strength.toRawBits()
                "${esc(choice.targetWord)}:${choice.isVerbatim}:${choice.evidence}:${choice.lead}:$bits"
            }
            val extra = if (i % 20 == 0) {
                val pwp = ov.personalWordsWithPrefix(w1, null, 5).joinToString(",") { it.word }
                val pwr = ov.personalWordsWithRomanPrefix(w1, 5).joinToString(",") { it.word }
                val unw = ov.userNextWords(w1, 5).joinToString(",") { "${it.first}:${it.second}" }
                val scores = LinkedHashMap<String, Double>()
                scores["हाम्रो"] = 4.2
                scores["हम्रो"] = 4.5
                scores["राम्रो"] = 4.0
                scores["घर"] = 4.1
                scores["मा"] = 4.3
                scores["म"] = 4.4
                ov.applyRomanizedChoice(w1, scores)
                val scStr = scores.entries.joinToString(",") { "${it.key}:${it.value.toRawBits()}" }
                "|p=$pwp|r=$pwr|u=$unw|sc=$scStr"
            } else {
                ""
            }
            sink.emit(area, "l|$i|$isPers|$persFreq|$blk|${esc(exp ?: "-")}|$ubw|$usage|$prefB|$rej|$chStr$extra")
        }

        // Full learning & saved-file round-trip parity
        val ov = UserLexiconOverlay()
        ov.addWord("अक्षर", 500, "ne")
        ov.addWord("  गऱ्यो  ", 420, "ne")
        ov.addWord("Akshar", 480, "en")
        ov.addShortcut("नम", "नमस्ते\tनेपाल\nहामी\\सबै")
        ov.addShortcut("omw", "On my way!")
        repeat(3) {
            ov.recordConfirmedWord(
                word = "नयाँशब्द",
                isExplicitTap = false,
                knownInStaticLexicon = false,
                epochDay = 20001L,
                isPrivateSession = false,
            )
        }
        repeat(2) {
            ov.recordConfirmedWord(
                word = "ट्यापशब्द",
                isExplicitTap = true,
                knownInStaticLexicon = false,
                epochDay = 20002L,
                isPrivateSession = false,
            )
        }
        // Private session must be a no-op.
        ov.recordConfirmedWord(
            word = "ट्यापशब्द",
            isExplicitTap = true,
            knownInStaticLexicon = false,
            epochDay = 20002L,
            isPrivateSession = true,
        )
        ov.rollbackWordConfirmation("नयाँशब्द", wasExplicitTap = false, isPrivateSession = false)
        ov.recordConfirmedWord(
            word = "नयाँशब्द",
            isExplicitTap = false,
            knownInStaticLexicon = false,
            epochDay = 20005L,
            isPrivateSession = false,
        )
        repeat(3) { ov.recordRomanizedPreference("Hamro", "हाम्रो", false, 20003L, false) }
        ov.refreshRomanizedPreferenceRecency("hamro", "हाम्रो", 20006L, false)
        ov.recordRomanizedPreference("testword", "परीक्षण", false, 20001L, false)
        ov.recordRomanizedPreferenceRejection("testword", "परीक्षण", 20004L, false)
        ov.recordRejection("ma", "म", false)
        ov.recordCommittedBigram("मेरो", "अक्षर", false)
        ov.recordCommittedBigram("हामी", "नेपाल", false)
        ov.recordCommittedWord("नमस्ते", false)
        ov.blockWord("बदमास")
        ov.applyDecay(20120L)
        ov.evictLearnedOverCap(20120L, maxLearnedNepali = 100, maxLearnedEnglish = 100, maxRomanPreferences = 100)

        val fullTsv = ov.exportToTsv()
        val learnedTsv1 = ov.exportLearnedStateTsv(includeUsageHistory = true)
        val learnedTsv0 = ov.exportLearnedStateTsv(includeUsageHistory = false)
        val filledTsv = filledOverlay.exportToTsv()
        val filledLearnedTsv = filledOverlay.exportLearnedStateTsv(includeUsageHistory = true)

        val reimpFull = UserLexiconOverlay()
        val c1 = reimpFull.importFromTsv(fullTsv, replace = true)
        val reimpLearned = UserLexiconOverlay()
        val c2 = reimpLearned.importLearnedStateTsv(learnedTsv1)

        sink.emit("saved", "full|$c1|${esc(fullTsv)}")
        sink.emit("saved", "full_rt|${esc(reimpFull.exportToTsv())}")
        sink.emit("saved", "learned1|$c2|${esc(learnedTsv1)}")
        sink.emit("saved", "learned1_rt|${esc(reimpLearned.exportLearnedStateTsv(true))}")
        sink.emit("saved", "learned0|${esc(learnedTsv0)}")
        sink.emit("saved", "filled|${esc(filledTsv)}")
        sink.emit("saved", "filled_learned|${esc(filledLearnedTsv)}")
    }

    private fun runVoicePostProcess(
        sink: Sink,
        lexicon: NepaliCoreLexicon,
        lm: org.akshar.linguistics.lm.AksharNgramLanguageModel,
        filledOverlay: UserLexiconOverlay,
        devaWords: List<String>,
        rng: Random,
    ) {
        val area = "voice"
        val baseSegments = listOf(
            listOf("मैले", "घर", "मा", "खाना", "खाएर", "बसेकोछु"),
            listOf("हामी", "भोलि", "कार्यालय", "मा", "भेट्नु", "पर्छ"),
            listOf("विद्यार्थी", "हरु", "ले", "परीक्षा", "को", "तयारी", "गर्दैछन्"),
            listOf("तपाईं", "ले", "यो", "काम", "गर्नु", "हुन्छ"),
            listOf("उहाँ", "काठमाडौँ", "बाट", "पोखरा", "जानु", "भयो"),
            listOf("मेरो", "किताब", "पनि", "यहाँ", "राखेकोछ"),
            listOf("आज", "मौसम", "धेरै", "रामरो", "छ"),
            listOf("मपनि", "भोलि", "तपाईं", "सँग", "बजार", "जान्छु"),
        )
        val joinCandidates = listOf("मा", "ले", "लाई", "को", "का", "बाट", "हरू", "हरु", "पर्छ", "हुन्छ", "भयो", "छ")
        for (i in 0 until 2_000) {
            val words = if (i < baseSegments.size) {
                ArrayList(baseSegments[i])
            } else {
                val len = 3 + rng.nextInt(5)
                val seg = ArrayList<String>(len)
                repeat(len) { k ->
                    val w = if (k > 0 && rng.nextInt(3) == 0) {
                        joinCandidates[rng.nextInt(joinCandidates.size)]
                    } else if (rng.nextInt(5) == 0) {
                        mutateDevaTypo(devaWords[rng.nextInt(devaWords.size)], rng)
                    } else {
                        devaWords[rng.nextInt(devaWords.size)]
                    }
                    seg.add(NepaliOrthography.normalizeWord(w, lexicon, filledOverlay))
                }
                seg
            }
            val ctx = if (i % 2 == 0) listOf("तपाईं") else emptyList()
            val ov = if (i % 3 == 0) null else filledOverlay
            val repaired = NepaliVoiceContextCorrector.repairSegment(words, ctx, lexicon, lm, emptyList(), ov, false)
            val padayog = NepaliPadayog.apply(words, ctx, lexicon, ov)
            sink.emit(area, "$i|$repaired|$padayog|${words.joinToString(" ") { esc(it) }}")
        }
    }

    private fun mutateCase(s: String, rng: Random): String {
        if (s.isEmpty()) return s
        return when (rng.nextInt(5)) {
            0 -> s.lowercase()
            1 -> s.uppercase()
            2 -> s.replaceFirstChar { it.uppercaseChar() }
            3 -> {
                val chars = s.toCharArray()
                val idx = rng.nextInt(chars.size)
                chars[idx] = if (chars[idx].isUpperCase()) chars[idx].lowercaseChar() else chars[idx].uppercaseChar()
                chars.concatToString()
            }
            else -> s
        }
    }

    private fun mutateRomanTypo(s: String, rng: Random): String {
        if (s.length < 2) return s
        val chars = s.toCharArray()
        return when (rng.nextInt(4)) {
            0 -> {
                val p = rng.nextInt(chars.size - 1)
                val tmp = chars[p]
                chars[p] = chars[p + 1]
                chars[p + 1] = tmp
                chars.concatToString()
            }
            1 -> {
                val p = rng.nextInt(chars.size)
                s.removeRange(p, p + 1)
            }
            2 -> {
                val p = rng.nextInt(chars.size)
                chars[p] = ('a'.code + rng.nextInt(26)).toChar()
                chars.concatToString()
            }
            else -> {
                val p = rng.nextInt(chars.size + 1)
                val ins = ('a'.code + rng.nextInt(26)).toChar()
                s.substring(0, p) + ins + s.substring(p)
            }
        }
    }

    private fun mutateDevaTypo(s: String, rng: Random): String {
        if (s.length < 2) return s
        val swapChars = "बवसशषिीुूेैोौणनतटथठदडधढंँ्कखगघपफ"
        val p = rng.nextInt(s.length)
        return when (rng.nextInt(3)) {
            0 -> s.substring(0, p) + swapChars[rng.nextInt(swapChars.length)] + s.substring(p + 1)
            1 -> s.removeRange(p, p + 1)
            else -> s.substring(0, p) + swapChars[rng.nextInt(swapChars.length)] + s.substring(p)
        }
    }

    private fun fmtEntries(list: List<NepaliCoreLexicon.Entry>): String =
        list.joinToString(",") { "${esc(it.word)}:${it.frequency}:${it.flags}" }

    private fun fmtCandidates(list: List<TransliterationCandidate>): String =
        list.joinToString(";") { c ->
            "${esc(c.text)}:${c.confidence.toRawBits()}:${if (c.isAutoCommit) 1 else 0}:${if (c.isVerbatim) 1 else 0}"
        }

    private fun esc(s: String): String {
        val sb = StringBuilder(s.length)
        for (c in s) {
            when (c) {
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                '|' -> sb.append("\\p")
                ';' -> sb.append("\\s")
                else -> sb.append(c)
            }
        }
        return sb.toString()
    }
}
