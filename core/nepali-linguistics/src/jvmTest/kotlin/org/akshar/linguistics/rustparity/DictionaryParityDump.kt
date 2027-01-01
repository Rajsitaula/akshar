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
import org.akshar.linguistics.EnglishWordEngine
import org.akshar.linguistics.LexiconEligibilityConfig
import org.akshar.linguistics.LexiconFeature
import org.akshar.linguistics.NepaliCoreLexicon
import org.akshar.linguistics.NepaliPhonetics
import org.akshar.linguistics.TransliterationCandidate
import org.akshar.linguistics.UserLexiconOverlay
import org.akshar.linguistics.lm.AksharMixtureLanguageModel
import org.akshar.linguistics.lm.AksharNgramLanguageModel
import org.akshar.linguistics.lm.AklmFiles
import org.akshar.linguistics.lm.NepaliLanguageModel
import org.akshar.linguistics.lm.NepaliLmText
import java.io.BufferedWriter
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStreamWriter
import java.nio.charset.StandardCharsets
import java.util.Locale
import kotlin.random.Random
import kotlin.test.Test

/**
 * Opt-in parity fixture exporter for Part 2 (`dictionary`) of `rust/akshar-core`.
 *
 * Does nothing unless `akshar.rustparity.dictionary.out` (or env `AKSHAR_RUSTPARITY_DICTIONARY_OUT`)
 * is set. Optionally writes a small CI sample (< 180 KB) when `akshar.rustparity.dictionary.sample`
 * (or env `AKSHAR_RUSTPARITY_DICTIONARY_SAMPLE`) is also set.
 */
class DictionaryParityDump {

    private class DualWriter(
        private val full: BufferedWriter,
        private val sample: BufferedWriter?,
        private val sampleCaps: Map<String, Int>,
    ) {
        private val counts = HashMap<String, Int>()
        var fullLines = 0
        var sampleLines = 0

        fun emit(tag: String, body: String) {
            full.write(tag)
            full.write('\t'.code)
            full.write(body)
            full.newLine()
            fullLines++
            val s = sample ?: return
            val cap = sampleCaps[tag] ?: 0
            val cur = counts[tag] ?: 0
            if (cur < cap) {
                s.write(tag)
                s.write('\t'.code)
                s.write(body)
                s.newLine()
                counts[tag] = cur + 1
                sampleLines++
            }
        }
    }

    @Test
    fun exportDictionaryParityIfEnabled() {
        val outPath = propOrEnv("akshar.rustparity.dictionary.out", "AKSHAR_RUSTPARITY_DICTIONARY_OUT")
        if (outPath.isEmpty()) return
        val samplePath = propOrEnv("akshar.rustparity.dictionary.sample", "AKSHAR_RUSTPARITY_DICTIONARY_SAMPLE")

        val repoRoot = generateSequence(File("").absoluteFile) { it.parentFile }
            .first { File(it, "settings.gradle.kts").isFile }
        val dictDir = repoRoot.resolve("app/src/main/assets/ime/dict")
        val lmFile = repoRoot.resolve("app/src/main/assets/ime/lm/ne_NP/open-sa/ne-open-sa-3g-p1e-6g.aklm")
        val fixtureDir = repoRoot.resolve("tools/lm/fixture")

        val akdBytes = dictDir.resolve("ne_NP/akshar_ne_v1.akd").readBytes()
        val aliasesTsv = dictDir.resolve("ne_NP/akshar_ne_aliases_v1.tsv").readText(StandardCharsets.UTF_8)
        val romanTsv = dictDir.resolve("ne_NP/akshar_ne_roman_v1.tsv").readText(StandardCharsets.UTF_8)
        val enTsv = dictDir.resolve("en_US/akshar_en_v1.tsv").readText(StandardCharsets.UTF_8)
        val namesTxt = dictDir.resolve("names/akshar_names_v1.txt").readText(StandardCharsets.UTF_8)

        val akd = AksharBinaryLexicon.fromBytes(akdBytes, verifyChecksum = true)
        akd.warmUpIndexes()
        val lexicon = AksharDictionaryLoader.attachAliases(
            NepaliCoreLexicon.default().withBinaryIndex(akd),
            aliasesTsv,
            romanTsv,
        )
        lexicon.warmUpIndexes()
        val english = EnglishWordEngine.fromTsv(enTsv, namesText = namesTxt)
        val lmMain = AklmFiles.map(lmFile)
        val lmCols = AksharNgramLanguageModel.load(fixtureDir.resolve("tiny-columns.aklm").readBytes())
        val lmBits = AksharNgramLanguageModel.load(fixtureDir.resolve("tiny-bits.aklm").readBytes())
        val lmMix = AksharMixtureLanguageModel.of(listOf(lmMain, lmBits), floatArrayOf(0.75f, 0.25f))

        val outFile = File(outPath)
        outFile.parentFile?.mkdirs()
        val sampleFile = samplePath.takeIf { it.isNotEmpty() }?.let { f ->
            File(f).also { it.parentFile?.mkdirs() }
        }

        val sampleCaps = mapOf(
            "META" to 100,
            "STARTER" to 40,
            "ELIG" to 120,
            "ELIG_META" to 40,
            "AKD_ID" to 60,
            "NE_WORD" to 80,
            "NE_ALIAS" to 40,
            "NE_ROMAN_LISTED" to 50,
            "NE_PREFIX" to 40,
            "AKD_ROMAN_LOOSE" to 40,
            "AKD_ROMAN_SKEL" to 40,
            "NE_ROMAN_PREFIX" to 40,
            "AKD_DEVA_SKEL" to 40,
            "NE_DEVA_SKEL_CANDS" to 30,
            "NE_MWE" to 30,
            "NE_BIGRAM" to 30,
            "NE_TRIGRAM" to 30,
            "NE_NEXT_WEIGHTS" to 30,
            "NE_SWIPE" to 2,
            "NE_TOP" to 1,
            "NE_MISSPELL" to 40,
            "NE_LOOKUP_ROMANIZED" to 25,
            "EN_WORD" to 80,
            "EN_NAME" to 60,
            "EN_BIGRAM" to 30,
            "EN_TOP" to 1,
            "EN_SUGGEST" to 60,
            "EN_SUGGEST_OV" to 30,
            "EN_SPELL" to 40,
            "LM_VOCAB" to 60,
            "LM_WORDID" to 50,
            "LM_STEP" to 60,
            "LM_UNK" to 50,
            "LM_PREDICT" to 30,
            "LM_TEXT" to 40,
        )

        val fullWriter = BufferedWriter(
            OutputStreamWriter(FileOutputStream(outFile), StandardCharsets.UTF_8),
            1 shl 20,
        )
        val sampleWriter = sampleFile?.let {
            BufferedWriter(OutputStreamWriter(FileOutputStream(it), StandardCharsets.UTF_8), 1 shl 16)
        }

        try {
            val sink = DualWriter(fullWriter, sampleWriter, sampleCaps)
            val rng = Random(20270101L)

            exportMeta(sink, lexicon, akd, english, lmMain, lmCols, lmBits, lmMix)
            exportStarter(sink, lexicon)
            exportEligibility(sink)
            val allAkdWords = exportAkdWords(sink, akd)
            exportNepaliWords(sink, lexicon, akd, allAkdWords, dictDir, rng)
            exportAliasesAndRomanListed(sink, lexicon, aliasesTsv, romanTsv, rng)
            exportNepaliIndexes(sink, lexicon, akd, allAkdWords, rng)
            exportNepaliNgramsSwipeMisspell(sink, lexicon, allAkdWords, rng)
            exportEnglish(sink, english, enTsv, namesTxt, rng)
            exportLanguageModels(sink, lmMain, lmCols, lmBits, lmMix, allAkdWords, rng)

            fullWriter.flush()
            sampleWriter?.flush()
            println(
                "DictionaryParityDump done: full=${sink.fullLines} lines ($outPath), " +
                    "sample=${sink.sampleLines} lines ($samplePath)",
            )
        } finally {
            fullWriter.close()
            sampleWriter?.close()
        }
    }

    private fun exportMeta(
        sink: DualWriter,
        lexicon: NepaliCoreLexicon,
        akd: AksharBinaryLexicon,
        english: EnglishWordEngine,
        lmMain: AksharNgramLanguageModel,
        lmCols: AksharNgramLanguageModel,
        lmBits: AksharNgramLanguageModel,
        lmMix: AksharMixtureLanguageModel,
    ) {
        fun put(k: String, v: Any) = sink.emit("META", "$k\t${esc(v.toString())}")
        put("ne.wordCount", lexicon.size)
        put("ne.recognitionTailCount", lexicon.recognitionOnlySize)
        put("ne.starterCount", lexicon.entries.size)
        put("ne.bigramCount", lexicon.bigramCount)
        put("ne.trigramCount", lexicon.trigramCount)
        put("akd.wordCount", akd.wordCount)
        put("akd.recognitionTailCount", akd.recognitionTailCount)
        put("akd.romanKeyCount", akd.romanKeyCount)
        put("akd.skeletonKeyCount", akd.skeletonKeyCount)
        put("akd.mweKeyCount", akd.mweKeyCount)
        put("akd.devaSkeletonKeyCount", akd.devaSkeletonKeyCount)
        put("akd.provenance", akd.provenance)
        put("en.size", english.size)
        put("lm.order", lmMain.order)
        put("lm.vocabSize", lmMain.vocabularySize)
        put("lm.startState", lmMain.startState)
        put("lm.sizeBytes", lmMain.sizeBytes)
        put("lm.layout", lmMain.layout)
        put("lm.charOrder", lmMain.characterOrder)
        put("lm.mixWeightHex", f32Hex(lmMain.mixtureWeight))
        put("tiny_cols.order", lmCols.order)
        put("tiny_cols.vocabSize", lmCols.vocabularySize)
        put("tiny_cols.startState", lmCols.startState)
        put("tiny_cols.layout", lmCols.layout)
        put("tiny_bits.order", lmBits.order)
        put("tiny_bits.vocabSize", lmBits.vocabularySize)
        put("tiny_bits.startState", lmBits.startState)
        put("tiny_bits.layout", lmBits.layout)
        put("mix.order", lmMix.order)
        put("mix.vocabSize", lmMix.vocabularySize)
        put("mix.startState", lmMix.startState)
    }

    private fun exportStarter(sink: DualWriter, lexicon: NepaliCoreLexicon) {
        for ((i, e) in lexicon.entries.withIndex()) {
            val aliases = e.aliases.joinToString(",")
            sink.emit("STARTER", "$i\t${esc(e.word)}\t${e.frequency}\t${e.flags}\t${esc(aliases)}")
        }
    }

    private fun exportEligibility(sink: DualWriter) {
        val configs = listOf(
            0 to LexiconEligibilityConfig.TIERS_OFF,
            1 to LexiconEligibilityConfig.DEFAULT,
        )
        val features = LexiconFeature.entries
        for ((tiersOn, cfg) in configs) {
            for (flags in 0..255) {
                sink.emit("ELIG_META", "$tiersOn\t$flags\t${cfg.rankClass(flags)}\t${b01(cfg.isWord(flags))}")
                for (isPersonal in 0..1) {
                    for (allowOff in 0..1) {
                        for (feature in features) {
                            val res = if (isPersonal == 1) {
                                cfg.ofPersonal(feature, flags, allowOff == 1)
                            } else {
                                cfg.of(feature, flags, allowOff == 1)
                            }
                            sink.emit(
                                "ELIG",
                                "$tiersOn\t$isPersonal\t$allowOff\t${feature.ordinal}\t$flags\t" +
                                    "${b01(res.recognized)}\t${res.use.ordinal}\t${b01(res.correctable)}",
                            )
                        }
                    }
                }
            }
        }
    }

    private fun exportAkdWords(sink: DualWriter, akd: AksharBinaryLexicon): Array<String> {
        val words = Array(akd.wordCount) { "" }
        for (id in 0 until akd.wordCount) {
            val e = akd.entryAt(id)
            words[id] = e.word
            sink.emit("AKD_ID", "$id\t${esc(e.word)}\t${e.frequency}\t${e.flags}")
        }
        return words
    }

    private fun exportNepaliWords(
        sink: DualWriter,
        lexicon: NepaliCoreLexicon,
        akd: AksharBinaryLexicon,
        allAkdWords: Array<String>,
        dictDir: File,
        rng: Random,
    ) {
        val probes = LinkedHashSet<String>(30_000)
        // Edge cases first so CI sample includes them.
        probes.addAll(
            listOf(
                "",
                "नमस्ते",
                "नेपाल",
                "तपाईं",
                "गर्\u200Dयो",
                "गऱ्यो",
                "\u0958\u093E\u0928", // precomposed QA + aa + na
                "क\u0902\u093E", // swapped anusvara + matra
                "hello",
                "नेपाल123",
                "अ".repeat(120),
                "🎉नेपाल",
                "गर्\u200Cने",
            ),
        )
        // Discover recognition tail words from TSV if present.
        val neTsv = dictDir.resolve("ne_NP/akshar_ne_v1.tsv")
        if (neTsv.isFile) {
            var tailAdded = 0
            neTsv.useLines { seq ->
                for (line in seq) {
                    if (line.isEmpty() || line[0] == '#') continue
                    val w = line.substringBefore('\t').trim()
                    if (w.isNotEmpty() && akd.inRecognitionTail(w)) {
                        probes.add(w)
                        tailAdded++
                        if (tailAdded >= 2_000) break
                    }
                }
            }
        }
        // All starter words.
        for (e in lexicon.entries) probes.add(e.word)
        // 20,000 seeded AKD words + mutations.
        var added = 0
        while (added < 20_000 && allAkdWords.isNotEmpty()) {
            val w = allAkdWords[rng.nextInt(allAkdWords.size)]
            if (probes.add(w)) added++
            if (added % 4 == 0 && w.length >= 2) {
                // Broken spelling / mutated Devanagari.
                val pos = rng.nextInt(w.length)
                probes.add(w.removeRange(pos, pos + 1))
                probes.add(w + "\u0902\u093E")
            }
        }
        for (w in probes) {
            val e = lexicon.entry(w)
            val rom = lexicon.romanizationOf(w)
            val hasRecord = e != null && !lexicon.isRecognitionOnly(w)
            sink.emit(
                "NE_WORD",
                "${esc(w)}\t${b01(w in lexicon)}\t${b01(hasRecord)}\t" +
                    "${b01(akd.inRecognitionTail(w))}\t${b01(lexicon.isRecognitionOnly(w))}\t" +
                    "${lexicon.flagsOf(w)}\t${lexicon.frequencyOf(w)}\t${b01(lexicon.isRecognized(w))}\t" +
                    "${e?.frequency ?: 0}\t${e?.flags ?: -1}\t${esc(e?.aliases?.joinToString(",").orEmpty())}\t" +
                    "${if (rom == null) "-" else esc(rom)}",
            )
        }
    }

    private fun exportAliasesAndRomanListed(
        sink: DualWriter,
        lexicon: NepaliCoreLexicon,
        aliasesTsv: String,
        romanTsv: String,
        rng: Random,
    ) {
        val aliasInputs = LinkedHashSet<String>()
        aliasInputs.addAll(listOf("", "नेपाल", "गऱ्यो", "नमस्ते", "अ".repeat(80)))
        for (line in aliasesTsv.lineSequence()) {
            val t = line.trim()
            if (t.isEmpty() || t.startsWith("#")) continue
            val col0 = line.substringBefore('\t').trim(' ')
            if (col0.isNotEmpty()) aliasInputs.add(col0)
        }
        for (inp in aliasInputs) {
            val al = lexicon.aliases.aliasOf(inp)
            val pref = lexicon.preferredFormOf(inp)
            sink.emit(
                "NE_ALIAS",
                "${esc(inp)}\t${b01(al != null)}\t${esc(al?.input.orEmpty())}\t" +
                    "${esc(al?.preferred.orEmpty())}\t${al?.kind?.ordinal ?: -1}\t${esc(pref.orEmpty())}",
            )
        }

        val romanKeys = LinkedHashSet<String>()
        romanKeys.addAll(listOf("", "messi", "stadium", "abstract", "Messi", "zzzznotlisted", "a".repeat(100)))
        for (line in romanTsv.lineSequence()) {
            if (line.isEmpty() || line[0] == '#') continue
            val k = line.substringBefore('\t')
            if (k.isNotEmpty()) romanKeys.add(k)
        }
        val keyList = romanKeys.toList()
        for (i in 0 until 10_000) {
            val base = keyList[rng.nextInt(keyList.size)]
            val mutated = when (i % 4) {
                0 -> base + "z"
                1 -> base.uppercase()
                2 -> if (base.length > 2) base.substring(0, base.length - 1) else "${base}x"
                else -> "q${base}1"
            }
            romanKeys.add(mutated)
        }
        for (k in romanKeys) {
            val words = lexicon.aliases.wordsSpelled(k)
            sink.emit("NE_ROMAN_LISTED", "${esc(k)}\t${esc(words.joinToString(" "))}")
        }
    }

    private fun exportNepaliIndexes(
        sink: DualWriter,
        lexicon: NepaliCoreLexicon,
        akd: AksharBinaryLexicon,
        allAkdWords: Array<String>,
        rng: Random,
    ) {
        // 1. wordsWithPrefix (20,000 seeded prefixes)
        val prefixes = LinkedHashSet<String>(21_000)
        prefixes.addAll(listOf("", "न", "ने", "नेप", "ग", "त", "क", "अ".repeat(60), "abc", "र्\u200D"))
        while (prefixes.size < 20_000 && allAkdWords.isNotEmpty()) {
            val w = allAkdWords[rng.nextInt(allAkdWords.size)]
            val len = rng.nextInt(1, minOf(w.length, 5) + 1)
            prefixes.add(w.substring(0, len))
        }
        for (p in prefixes) {
            val res = lexicon.wordsWithPrefix(p, 16)
            sink.emit("NE_PREFIX", "${esc(p)}\t16\t${encodeEntries(res)}")
        }

        // 2. Roman loose, skeleton, prefix, Devanagari skeleton, MWE (20,000 each)
        val looseProbes = LinkedHashSet<String>(21_000)
        looseProbes.addAll(listOf("", "namaste", "nepal", "gar", "k", "c", "ks", "a".repeat(80), "xyz123"))
        val skelProbes = LinkedHashSet<String>(21_000)
        skelProbes.addAll(listOf("", "nmst", "npl", "gr", "k", "ks", "z".repeat(50)))
        val rPrefixProbes = LinkedHashSet<String>(21_000)
        rPrefixProbes.addAll(listOf("", "nam", "nep", "gar", "k", "tap", "zzz"))
        val devaSkelProbes = LinkedHashSet<String>(21_000)
        devaSkelProbes.addAll(listOf("", "नमसत", "नपल", "गर", "क", "अ".repeat(40)))
        val devaCandProbes = LinkedHashSet<String>(11_000)
        devaCandProbes.addAll(listOf("", "नमस्ते", "नेपाल", "काठमाडौँ", "गर्छ", "अ".repeat(50)))
        val mweProbes = LinkedHashSet<String>(21_000)
        mweProbes.addAll(listOf("", "नेपाल", "मेरो", "तपाईं", "घर", "काम", "सरकार", "अ".repeat(40)))

        for (e in lexicon.entries) {
            val r = NepaliPhonetics.romanize(e.word)
            val lk = NepaliPhonetics.looseKey(r)
            if (lk.isNotEmpty()) {
                looseProbes.add(lk)
                skelProbes.add(NepaliPhonetics.skeleton(lk))
                if (lk.length >= 2) rPrefixProbes.add(lk.substring(0, minOf(lk.length, 4)))
            }
            val dsk = AksharBinaryLexicon.devanagariSkeleton(e.word)
            if (dsk.isNotEmpty()) devaSkelProbes.add(dsk)
            devaCandProbes.add(e.word)
            mweProbes.add(e.word)
        }
        while (looseProbes.size < 20_000 && allAkdWords.isNotEmpty()) {
            val w = allAkdWords[rng.nextInt(allAkdWords.size)]
            val r = NepaliPhonetics.romanize(w)
            val lk = NepaliPhonetics.looseKey(r)
            if (lk.isNotEmpty()) {
                looseProbes.add(lk)
                if (skelProbes.size < 20_000) skelProbes.add(NepaliPhonetics.skeleton(lk))
                if (rPrefixProbes.size < 20_000) {
                    val cut = rng.nextInt(1, minOf(lk.length, 6) + 1)
                    rPrefixProbes.add(lk.substring(0, cut))
                }
            }
            if (devaSkelProbes.size < 20_000) {
                val dsk = AksharBinaryLexicon.devanagariSkeleton(w)
                if (dsk.isNotEmpty()) devaSkelProbes.add(dsk)
            }
            if (devaCandProbes.size < 10_000) devaCandProbes.add(w)
            if (mweProbes.size < 20_000) mweProbes.add(w)
        }

        for (k in looseProbes) {
            sink.emit("AKD_ROMAN_LOOSE", "${esc(k)}\t32\t${encodeEntries(akd.lookupRomanLooseKey(k, 32))}")
        }
        for (sk in skelProbes) {
            sink.emit("AKD_ROMAN_SKEL", "${esc(sk)}\t32\t${encodeEntries(akd.lookupRomanSkeleton(sk, 32))}")
        }
        var idx = 0
        for (p in rPrefixProbes) {
            val strict = (idx and 1) == 0
            val res = if (strict) {
                lexicon.romanPrefixCompletions(p, 16)
            } else {
                akd.romanPrefixEntries(p, 16)
            }
            sink.emit("NE_ROMAN_PREFIX", "${esc(p)}\t16\t${b01(strict)}\t${encodeEntries(res)}")
            idx++
        }
        for (sk in devaSkelProbes) {
            sink.emit("AKD_DEVA_SKEL", "${esc(sk)}\t32\t${encodeEntries(akd.lookupDevanagariSkeleton(sk, 32))}")
        }
        for (w in devaCandProbes) {
            sink.emit("NE_DEVA_SKEL_CANDS", "${esc(w)}\t24\t${encodeEntries(lexicon.devaSkeletonCandidates(w, 24))}")
        }
        for (w in mweProbes) {
            val mwes = lexicon.mweNextWords(w, 8)
            val enc = mwes.joinToString("|") { "${esc(it.first)}:${it.second}" }
            sink.emit("NE_MWE", "${esc(w)}\t8\t$enc")
        }
    }

    private fun exportNepaliNgramsSwipeMisspell(
        sink: DualWriter,
        lexicon: NepaliCoreLexicon,
        allAkdWords: Array<String>,
        rng: Random,
    ) {
        val prevSet = LinkedHashSet<String>()
        val pairCtx = LinkedHashSet<Pair<String?, String>>()
        for (b in lexicon.bigrams()) {
            sink.emit("NE_BIGRAM", "${esc(b.previous)}\t${esc(b.next)}\t${lexicon.bigramWeight(b.previous, b.next)}")
            prevSet.add(b.previous)
            pairCtx.add(null to b.previous)
        }
        for (t in lexicon.trigrams()) {
            sink.emit(
                "NE_TRIGRAM",
                "${esc(t.prevPrev)}\t${esc(t.previous)}\t${esc(t.next)}\t" +
                    "${lexicon.trigramWeight(t.prevPrev, t.previous, t.next)}",
            )
            pairCtx.add(t.prevPrev to t.previous)
        }
        // Random misses.
        for (i in 0 until 2_000) {
            val a = allAkdWords[rng.nextInt(allAkdWords.size)]
            val b = allAkdWords[rng.nextInt(allAkdWords.size)]
            sink.emit("NE_BIGRAM", "${esc(a)}\t${esc(b)}\t${lexicon.bigramWeight(a, b)}")
            if (i < 500) {
                val c = allAkdWords[rng.nextInt(allAkdWords.size)]
                sink.emit("NE_TRIGRAM", "${esc(a)}\t${esc(b)}\t${esc(c)}\t${lexicon.trigramWeight(a, b, c)}")
            }
        }
        pairCtx.add(null to "")
        pairCtx.add("" to "मेरो")
        pairCtx.add("मेरो" to "अज्ञात")
        for ((pp, prev) in pairCtx) {
            val weights = lexicon.nextWordWeights(pp, prev)
            val enc = weights.entries.joinToString("|") { "${esc(it.key)}:${it.value}" }
            sink.emit("NE_NEXT_WEIGHTS", "${esc(pp.orEmpty())}\t${esc(prev)}\t$enc")
        }

        // Swipe entries & top entries.
        val swipeCombos = listOf(
            Triple(50, 5, false),
            Triple(50, 5, true),
            Triple(500, 1, false),
            Triple(500, 50, false),
            Triple(5000, 5, false),
            Triple(32000, 5, false),
        )
        for ((lim, minFreq, allowOff) in swipeCombos) {
            val res = lexicon.swipeEntries(limit = lim, allowOffensive = allowOff, minFrequency = minFreq)
            sink.emit("NE_SWIPE", "$lim\t$minFreq\t${b01(allowOff)}\t${encodeEntries(res)}")
        }
        for ((lim, allowOff) in listOf(200 to false, 200 to true, 5000 to false)) {
            val res = lexicon.topEntries(limit = lim, allowOffensive = allowOff)
            sink.emit("NE_TOP", "$lim\t${b01(allowOff)}\t${encodeEntries(res)}")
        }

        // Misspelled words (20,000 seeded Roman inputs).
        val misspellInputs = LinkedHashSet<String>(21_000)
        misspellInputs.addAll(
            listOf(
                "", "namte", "maste", "namaske", "dhanybad", "kathmndu", "xetri", "hunxa",
                "bhimsen", "tapai", "garxu", "NAMTE", "a".repeat(80), "1234",
            ),
        )
        val starterRoman = lexicon.entries.take(800).map { NepaliPhonetics.romanize(it.word) }
            .filter { it.length >= 4 }
        val alphabet = "abcdefghijklmnopqrstuvwxyz"
        while (misspellInputs.size < 20_000) {
            val base = starterRoman[rng.nextInt(starterRoman.size)]
            val mut = when (rng.nextInt(5)) {
                0 -> {
                    val p = rng.nextInt(base.length)
                    base.removeRange(p, p + 1)
                }
                1 -> {
                    val p = rng.nextInt(base.length)
                    val ch = alphabet[rng.nextInt(alphabet.length)]
                    base.substring(0, p) + ch + base.substring(p + 1)
                }
                2 -> {
                    val p = rng.nextInt(base.length - 1)
                    val arr = base.toCharArray()
                    val tmp = arr[p]
                    arr[p] = arr[p + 1]
                    arr[p + 1] = tmp
                    arr.concatToString()
                }
                3 -> base.replace('c', 'x')
                else -> base.uppercase()
            }
            misspellInputs.add(mut)
        }
        for (inp in misspellInputs) {
            val ms = lexicon.misspelledWords(inp)
            val enc = ms.joinToString("|") { m ->
                "${esc(m.entry.word)},${m.entry.frequency},${m.entry.flags}," +
                    "${f64Hex(m.distance)},${b01(m.isConfident)}"
            }
            sink.emit("NE_MISSPELL", "${esc(inp)}\t$enc")
        }

        // Full lookupRomanized (5,000 inputs).
        val lookupInputs = LinkedHashSet<String>(5_200)
        lookupInputs.addAll(
            listOf(
                "", "namaste", "namastey", "nepal", "messi", "man", "bujhe", "gare", "kaha",
                "tapai", "bhayena", "vayena", "bhayera", "xetra", "hunxa", "garxu", "namatse",
                "kathmand", "dhanyawad", "NAMASTE", "a".repeat(80), "123",
            ),
        )
        for (inp in misspellInputs) {
            lookupInputs.add(inp)
            if (lookupInputs.size >= 5_000) break
        }
        for (inp in lookupInputs) {
            val ms = lexicon.lookupRomanized(inp)
            val enc = ms.joinToString("|") { m ->
                "${esc(m.entry.word)},${m.entry.frequency},${m.entry.flags}," +
                    "${f64Hex(m.quality)},${b01(m.explicitAlias)},${b01(m.autoExact)}," +
                    "${esc(m.romanization)},${b01(m.inCoreLexicon)},${b01(m.listedSpelling)}"
            }
            sink.emit("NE_LOOKUP_ROMANIZED", "${esc(inp)}\t$enc")
        }
    }

    private fun exportEnglish(
        sink: DualWriter,
        english: EnglishWordEngine,
        enTsv: String,
        namesTxt: String,
        rng: Random,
    ) {
        val enWords = ArrayList<String>(60_000)
        for (line in enTsv.lineSequence()) {
            if (line.isEmpty() || line[0] == '#') continue
            val w = line.substringBefore('\t').trim()
            if (w.isNotEmpty()) enWords.add(w)
        }
        val extraEn = listOf(
            "", " ", "hello", "Hello", "HELLO", "jane", "Jane", "don't", "well-known",
            "asdfghjkl", "123", "नमस्ते", "a".repeat(120),
        )
        for (w in extraEn) {
            sink.emit(
                "EN_WORD",
                "${esc(w)}\t${b01(english.isKnownEnglishWord(w))}\t${english.frequencyOf(w)}\t" +
                    "${b01(english.isPossiblyOffensive(w))}",
            )
        }
        for (w in enWords) {
            sink.emit(
                "EN_WORD",
                "${esc(w)}\t${b01(english.isKnownEnglishWord(w))}\t${english.frequencyOf(w)}\t" +
                    "${b01(english.isPossiblyOffensive(w))}",
            )
        }
        // 5,000 case & mutation probes.
        for (i in 0 until 5_000) {
            val w = enWords[rng.nextInt(enWords.size)]
            val q = when (i % 4) {
                0 -> w.lowercase()
                1 -> w.uppercase()
                2 -> w.replaceFirstChar { it.uppercaseChar() }
                else -> "${w}zq"
            }
            sink.emit(
                "EN_WORD",
                "${esc(q)}\t${b01(english.isKnownEnglishWord(q))}\t${english.frequencyOf(q)}\t" +
                    "${b01(english.isPossiblyOffensive(q))}",
            )
        }

        // MixedCaseNames: all 73k names + 20k negative / edge / sentence-initial probes.
        val edgeNames = listOf(
            "", "eSewa", "ESewa", "esewa", "YouTube", "youtube", "YOUTUBE", "McDonald",
            "iPhone", "IPhone", "GitHub", "e-Sewa", "eSewa1", "नमस्ते", "A" + "b".repeat(80) + "C",
        )
        for (t in edgeNames) {
            sink.emit("EN_NAME", "${esc(t)}\t${b01(t in english.names)}")
        }
        val listedNames = ArrayList<String>(75_000)
        for (line in namesTxt.lineSequence()) {
            if (line.isEmpty() || line[0] == '#') continue
            listedNames.add(line)
            sink.emit("EN_NAME", "${esc(line)}\t${b01(line in english.names)}")
        }
        for (i in 0 until 20_000) {
            val base = listedNames[rng.nextInt(listedNames.size)]
            val probe = when (i % 4) {
                0 -> base.replaceFirstChar { it.uppercaseChar() }
                1 -> base.lowercase()
                2 -> base + "X"
                else -> enWords[rng.nextInt(enWords.size)]
            }
            sink.emit("EN_NAME", "${esc(probe)}\t${b01(probe in english.names)}")
        }

        // English bigrams.
        val bgProbes = ArrayList<Pair<String, String>>()
        val starterPairs = listOf(
            "thank" to "you", "good" to "morning", "happy" to "birthday", "how" to "are",
            "I" to "am", "THANK" to "YOU", "good" to "night", "unknown" to "word", "" to "you",
        )
        bgProbes.addAll(starterPairs)
        for (i in 0 until 2_000) {
            bgProbes.add(enWords[rng.nextInt(enWords.size)] to enWords[rng.nextInt(enWords.size)])
        }
        for ((p, n) in bgProbes) {
            sink.emit("EN_BIGRAM", "${esc(p)}\t${esc(n)}\t${english.bigramWeight(p, n)}")
        }

        // topWords.
        for ((lim, allowOff) in listOf(200 to false, 200 to true, 4000 to false, 20000 to false)) {
            val res = english.topWords(lim, allowOff)
            val enc = res.joinToString("|") { "${esc(it.first)}:${f64Hex(it.second)}" }
            sink.emit("EN_TOP", "$lim\t${b01(allowOff)}\t$enc")
        }

        // suggest (20,000 seeded inputs without overlay).
        val alphabet = "abcdefghijklmnopqrstuvwxyz"
        val prevChoices = listOf(null, "thank", "good", "happy", "how", "i", "of", "in", "unknown")
        val fixedSuggest = listOf(
            Triple("", "thank", true),
            Triple("", "good", false),
            Triple("", null, true),
            Triple("teh", null, true),
            Triple("helo", null, true),
            Triple("recieve", null, true),
            Triple("definately", null, true),
            Triple("seperate", null, true),
            Triple("Teh", null, true),
            Triple("HELO", null, true),
            Triple("hello", null, true),
            Triple("hel", null, true),
            Triple("12345", null, true),
            Triple("a_b", null, true),
            Triple("don't", null, true),
            Triple("a".repeat(80), null, true),
        )
        for ((comp, prev, ac) in fixedSuggest) {
            val cands = english.suggest(comp, prev, 8, false, ac, null)
            sink.emit(
                "EN_SUGGEST",
                "${esc(comp)}\t${esc(prev.orEmpty())}\t8\t0\t${b01(ac)}\t${encodeCands(cands)}",
            )
        }
        val commonEn = enWords.take(5_000).filter { it.length >= 2 }
        for (i in 0 until 20_000) {
            val base = commonEn[rng.nextInt(commonEn.size)]
            val comp = when (i % 8) {
                0 -> base // exact
                1 -> base.substring(0, rng.nextInt(1, base.length)) // prefix
                2 -> { // 1 deletion
                    if (base.length > 2) {
                        val p = rng.nextInt(base.length)
                        base.removeRange(p, p + 1)
                    } else {
                        base + "q"
                    }
                }
                3 -> { // 1 transposition
                    if (base.length >= 2) {
                        val p = rng.nextInt(base.length - 1)
                        val arr = base.toCharArray()
                        val tmp = arr[p]
                        arr[p] = arr[p + 1]
                        arr[p + 1] = tmp
                        arr.concatToString()
                    } else {
                        base
                    }
                }
                4 -> { // 1 substitution
                    val p = rng.nextInt(base.length)
                    base.substring(0, p) + alphabet[rng.nextInt(alphabet.length)] + base.substring(p + 1)
                }
                5 -> { // 1 insertion
                    val p = rng.nextInt(base.length + 1)
                    base.substring(0, p) + alphabet[rng.nextInt(alphabet.length)] + base.substring(p)
                }
                6 -> { // 2 edits on longer word
                    var s = base
                    repeat(2) {
                        if (s.length >= 3) {
                            val p = rng.nextInt(1, s.length)
                            s = s.substring(0, p) + alphabet[rng.nextInt(alphabet.length)] + s.substring(p + 1)
                        }
                    }
                    s
                }
                else -> { // case variation
                    if (i % 16 == 7) base.uppercase() else base.replaceFirstChar { it.uppercaseChar() }
                }
            }
            val prev = prevChoices[rng.nextInt(prevChoices.size)]
            val maxC = 3 + (i % 6)
            val allowOff = (i % 19) == 0
            val ac = (i % 3) != 0
            val cands = english.suggest(comp, prev, maxC, allowOff, ac, null)
            sink.emit(
                "EN_SUGGEST",
                "${esc(comp)}\t${esc(prev.orEmpty())}\t$maxC\t${b01(allowOff)}\t${b01(ac)}\t${encodeCands(cands)}",
            )
        }

        // Overlay suggest parity (500 cases with deterministic overlay).
        val overlay = UserLexiconOverlay()
        overlay.addWord("akshar", frequency = 850, localeTag = "en")
        overlay.addWord("kathmandu", frequency = 700, localeTag = "en")
        overlay.addWord("florisboard", frequency = 600, localeTag = "en")
        overlay.addShortcut("omw", "on my way")
        overlay.blockWord("there")
        overlay.recordRejection("teh", "the", isPrivateSession = false)
        overlay.recordRejection("teh", "the", isPrivateSession = false)
        repeat(5) { overlay.recordCommittedWord("hello", isPrivateSession = false) }
        sink.emit("META", "ov.helloBoostHex\t${f64Hex(overlay.wordUsageBoost("hello"))}")
        val ovInputs = listOf(
            "omw", "aksh", "akshar", "teh", "ther", "helo", "kath", "flor", "good", "",
        )
        for (idx in 0 until 500) {
            val comp = if (idx < ovInputs.size) ovInputs[idx] else {
                val base = commonEn[rng.nextInt(commonEn.size)]
                if (idx % 2 == 0) base.substring(0, minOf(3, base.length)) else base + "x"
            }
            val prev = if (comp.isEmpty()) "thank" else prevChoices[idx % prevChoices.size]
            val cands = english.suggest(comp, prev, 6, false, true, overlay)
            sink.emit(
                "EN_SUGGEST_OV",
                "${esc(comp)}\t${esc(prev.orEmpty())}\t6\t0\t1\t${encodeCands(cands)}",
            )
        }

        // spell_check (5,000 inputs matching LatinLanguageProvider.spell).
        for (i in 0 until 5_000) {
            val base = commonEn[rng.nextInt(commonEn.size)]
            val word = when (i % 5) {
                0 -> base
                1 -> base.substring(0, base.length - 1) + alphabet[rng.nextInt(alphabet.length)]
                2 -> {
                    val p = rng.nextInt(base.length)
                    base.substring(0, p) + alphabet[rng.nextInt(alphabet.length)] + base.substring(p)
                }
                3 -> if (base.length > 2) base.removeRange(1, 2) else base + "z"
                else -> if (i % 10 == 4) "" else base.uppercase()
            }
            val prev = prevChoices[rng.nextInt(prevChoices.size)]
            val maxS = 1 + (i % 5)
            val allowOff = (i % 17) == 0
            val sugg = if (word.isBlank() || english.isKnownEnglishWord(word)) {
                emptyList()
            } else {
                english.suggest(word, prev, maxS + 1, allowOff, false, null)
                    .filter { !it.isVerbatim && !it.text.equals(word, ignoreCase = true) }
                    .map { it.text }
                    .take(maxS)
            }
            sink.emit(
                "EN_SPELL",
                "${esc(word)}\t${esc(prev.orEmpty())}\t$maxS\t${b01(allowOff)}\t${esc(sugg.joinToString(","))}",
            )
        }
    }

    private fun exportLanguageModels(
        sink: DualWriter,
        lmMain: AksharNgramLanguageModel,
        lmCols: AksharNgramLanguageModel,
        lmBits: AksharNgramLanguageModel,
        lmMix: AksharMixtureLanguageModel,
        allAkdWords: Array<String>,
        rng: Random,
    ) {
        // 1. Every word in main AKLM vocabulary.
        for (id in 0 until lmMain.vocabularySize) {
            val w = lmMain.wordOf(id)
            val rt = if (w != null) lmMain.wordId(w) else -1
            sink.emit("LM_VOCAB", "$id\t${if (w == null) "-" else esc(w)}\t$rt")
        }

        // 2. 20,000 wordId probes (specials, numbers, foreign, joiners, Devanagari, edge).
        val wordIdProbes = LinkedHashSet<String>(21_000)
        wordIdProbes.addAll(
            listOf(
                "", "<num>", "<foreign>", "<unk>", "<other>", "123", "१२३", "12,345.67",
                "2081/09/17", "hello", "don't", "café", "abc123", "नेपाल", "गर्\u200Dयो",
                "गर्\u200Cयो", "क\u200Dx", "अ".repeat(80), "।",
            ),
        )
        while (wordIdProbes.size < 20_000 && allAkdWords.isNotEmpty()) {
            val w = allAkdWords[rng.nextInt(allAkdWords.size)]
            wordIdProbes.add(w)
            if (wordIdProbes.size < 20_000 && w.length >= 2) {
                wordIdProbes.add(w + "\u200D")
            }
        }
        for (w in wordIdProbes) {
            sink.emit("LM_WORDID", "${esc(w)}\t${lmMain.wordId(w)}")
        }

        // 3. Transitions, logProb, logProbEnd, unknownWordLogProb, predict across main, cols, bits, mix.
        exportLmModel("main", lmMain, 20_000, 20_000, 3_000, allAkdWords, sink, rng)
        exportLmModel("cols", lmCols, 2_000, 1_000, 500, allAkdWords, sink, rng)
        exportLmModel("bits", lmBits, 2_000, 1_000, 500, allAkdWords, sink, rng)
        exportLmModel("mix", lmMix, 2_000, 1_000, 500, allAkdWords, sink, rng)

        // 4. NepaliLmText (2,000 cases).
        val textSamples = ArrayList<String>(2_050)
        textSamples.addAll(
            listOf(
                "",
                "नेपाल सुन्दर देश हो।",
                "आज २०८१/०९/१७ हो? हो! 123.45 678 hello world don't stop",
                "अाज एेतिहासिक गऱ्यो गरि्यो र्ि क\u200D।",
                "म घर जान्छु\nतिमी कहाँ जान्छौ?",
                "123 456 789 abc def नेपाली",
                "ा ि ी ु ू े ै ो ौ",
                "अ".repeat(40) + " नेपाल",
            ),
        )
        val seps = listOf(" ", "। ", "? ", "! ", "\n", " | ", ", ", " 123 ", " hello ", " २०८१ ")
        while (textSamples.size < 2_000 && allAkdWords.isNotEmpty()) {
            val sb = StringBuilder()
            val nToks = 1 + rng.nextInt(8)
            for (k in 0 until nToks) {
                if (k > 0) sb.append(seps[rng.nextInt(seps.size)])
                sb.append(allAkdWords[rng.nextInt(allAkdWords.size)])
            }
            textSamples.add(sb.toString())
        }
        for (txt in textSamples) {
            val sents = NepaliLmText.sentences(txt)
                .joinToString("||") { s -> s.joinToString(" ") { esc(it) } }
            val ctx = NepaliLmText.contextTokens(txt).joinToString(" ") { esc(it) }
            val firstTok = txt.substringBefore(' ')
            val wk = NepaliLmText.wordKey(firstTok)
            val nt = NepaliLmText.normalizeToken(firstTok)
            val imw = NepaliLmText.isModelWord(firstTok)
            sink.emit(
                "LM_TEXT",
                "${esc(txt)}\t$sents\t$ctx\t${esc(wk)}\t${esc(nt)}\t${b01(imw)}",
            )
        }
    }

    private fun exportLmModel(
        name: String,
        model: NepaliLanguageModel,
        stepCount: Int,
        unkCount: Int,
        predictCount: Int,
        allAkdWords: Array<String>,
        sink: DualWriter,
        rng: Random,
    ) {
        val vocabSize = model.vocabularySize
        val states = ArrayList<Long>(stepCount + 16)
        states.add(0L)
        states.add(model.startState)
        var cur = model.startState

        for (i in 0 until stepCount) {
            val wid = when {
                i < 10 -> i % (vocabSize + 2)
                i % 20 == 0 -> 0
                i % 20 == 1 -> vocabSize + 5 // out of range
                else -> rng.nextInt(vocabSize)
            }
            val next = model.nextState(cur, wid)
            val lp = model.logProb(cur, wid)
            val lpe = model.logProbEnd(cur)
            sink.emit("LM_STEP", "$name\t$cur\t$wid\t$next\t${f32Hex(lp)}\t${f32Hex(lpe)}")
            if (next != 0L && states.size < 4_000) states.add(next)
            cur = if (i % 7 == 0) model.startState else if (i % 13 == 0) 0L else next
        }

        val unkEdges = listOf("", "अज्ञातशब्द", "गर्\u200Dयो", "hello", "नेपाल१२३", "क".repeat(40))
        for (i in 0 until unkCount) {
            val st = states[rng.nextInt(states.size)]
            val w = if (i < unkEdges.size) {
                unkEdges[i]
            } else {
                allAkdWords[rng.nextInt(allAkdWords.size)] + "अ"
            }
            val lp = model.unknownWordLogProb(st, w)
            sink.emit("LM_UNK", "$name\t$st\t${esc(w)}\t${f32Hex(lp)}")
        }

        for (i in 0 until predictCount) {
            val st = states[rng.nextInt(states.size)]
            val lim = when (i % 5) {
                0 -> 0
                1 -> 1
                2 -> 5
                3 -> 12
                else -> 32
            }
            val preds = model.predict(st, lim)
            val enc = preds.joinToString("|") { p -> "${p.wordId},${esc(p.word)},${f32Hex(p.logProb)}" }
            sink.emit("LM_PREDICT", "$name\t$st\t$lim\t$enc")
        }
    }

    private fun encodeEntries(entries: List<NepaliCoreLexicon.Entry>): String =
        entries.joinToString("|") { e ->
            "${esc(e.word)},${e.frequency},${e.flags},${esc(e.aliases.joinToString(";"))}"
        }

    private fun encodeCands(cands: List<TransliterationCandidate>): String =
        cands.joinToString("|") { c ->
            "${esc(c.text)},${f64Hex(c.confidence)},${b01(c.isAutoCommit)},${b01(c.isVerbatim)}"
        }

    private fun b01(v: Boolean): Int = if (v) 1 else 0

    private fun f32Hex(v: Float): String = v.toRawBits().toUInt().toString(16).padStart(8, '0')

    private fun f64Hex(v: Double): String = v.toRawBits().toULong().toString(16).padStart(16, '0')

    private fun esc(s: String): String {
        val sb = StringBuilder(s.length)
        for (c in s) {
            when (c) {
                '\\' -> sb.append("\\\\")
                '\t' -> sb.append("\\t")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '|' -> sb.append("\\p")
                ',' -> sb.append("\\c")
                ':' -> sb.append("\\k")
                ';' -> sb.append("\\s")
                else -> sb.append(c)
            }
        }
        return sb.toString()
    }

    @Test
    fun benchmarkDictionaryIfEnabled() {
        val enabled = propOrEnv("akshar.rustparity.dictionary.bench", "AKSHAR_RUSTPARITY_DICTIONARY_BENCH")
        if (enabled != "1") return

        val repoRoot = generateSequence(File("").absoluteFile) { it.parentFile }
            .first { File(it, "settings.gradle.kts").isFile }
        val dictDir = repoRoot.resolve("app/src/main/assets/ime/dict")
        val lmFile = repoRoot.resolve("app/src/main/assets/ime/lm/ne_NP/open-sa/ne-open-sa-3g-p1e-6g.aklm")

        val akdRaw = dictDir.resolve("ne_NP/akshar_ne_v1.akd").readBytes()
        val aliasesTsv = dictDir.resolve("ne_NP/akshar_ne_aliases_v1.tsv").readText(StandardCharsets.UTF_8)
        val romanTsv = dictDir.resolve("ne_NP/akshar_ne_roman_v1.tsv").readText(StandardCharsets.UTF_8)
        val enTsv = dictDir.resolve("en_US/akshar_en_v1.tsv").readText(StandardCharsets.UTF_8)
        val namesTxt = dictDir.resolve("names/akshar_names_v1.txt").readText(StandardCharsets.UTF_8)
        val lmRaw = lmFile.readBytes()

        var sink = 0L
        fun measureUs(warmup: Int, iters: Int, block: () -> Unit): Double {
            repeat(warmup) { block() }
            val t0 = System.nanoTime()
            repeat(iters) { block() }
            return (System.nanoTime() - t0).toDouble() / iters.toDouble() / 1000.0
        }

        val akdLoadMs = measureUs(1, 5) {
            sink += AksharBinaryLexicon.fromBytes(akdRaw, verifyChecksum = true).wordCount
        } / 1000.0
        val enLoadMs = measureUs(1, 5) {
            sink += EnglishWordEngine.fromTsv(enTsv, namesText = namesTxt).size
        } / 1000.0
        val lmLoadMs = measureUs(1, 5) {
            sink += AksharNgramLanguageModel.load(lmRaw).vocabularySize
        } / 1000.0

        val akd = AksharBinaryLexicon.fromBytes(akdRaw, verifyChecksum = true)
        akd.warmUpIndexes()
        val lexicon = AksharDictionaryLoader.attachAliases(
            NepaliCoreLexicon.default().withBinaryIndex(akd),
            aliasesTsv,
            romanTsv,
        )
        lexicon.warmUpIndexes()
        val english = EnglishWordEngine.fromTsv(enTsv, namesText = namesTxt)
        val lm = AksharNgramLanguageModel.load(lmRaw)

        val devaWords = arrayOf(
            "नमस्ते",
            "नेपाल",
            "काठमाडौँ",
            "तपाईं",
            "गर्\u200Dयो",
            "सरकार",
            "विद्यालय",
            "नेपाली",
            "मानिस",
            "प्रयोग",
            "अज्ञातशब्द",
            "असफलता",
        )
        val devaPrefixes = arrayOf("न", "ने", "नेप", "क", "का", "ग", "त", "स", "प्र", "वि")
        val romanLoose = arrayOf(
            "namaste", "nepal", "katmandu", "tapai", "garc", "sarkar", "bidyalay", "nepali", "manis",
            "prayog",
        )
        val romanSkels = arrayOf(
            "nmst", "npl", "ktmnd", "tp", "grc", "srkr", "bdly", "npl", "mns", "pryg",
        )
        val romanPrefixes = arrayOf(
            "nam", "nep", "kat", "tap", "gar", "sar", "bid", "man", "pra", "ham",
        )
        val devaSkels = Array(devaWords.size) { AksharBinaryLexicon.devanagariSkeleton(devaWords[it]) }
        val enSuggestInputs = arrayOf(
            "teh", "helo", "recieve", "definately", "seperate", "hello", "hel", "compu", "tomorow", "nepal",
        )
        val lmSeeds = arrayOf("नेपाल", "मेरो", "तपाईं", "सरकार", "आज", "म", "घर", "यो")
        val lmStates = LongArray(lmSeeds.size) { lm.nextState(lm.startState, lm.wordId(lmSeeds[it])) }
        val lmWids = IntArray(devaWords.size) { lm.wordId(devaWords[it]) }

        val akdWordIdUs = measureUs(2_000, 50_000) {
            for (w in devaWords) sink += akd.wordId(w)
        } / devaWords.size
        val neEntryUs = measureUs(2_000, 50_000) {
            for (w in devaWords) sink += lexicon.entry(w)?.frequency ?: 0
        } / devaWords.size
        val nePrefixUs = measureUs(500, 10_000) {
            for (p in devaPrefixes) sink += lexicon.wordsWithPrefix(p, 16).size
        } / devaPrefixes.size
        val akdRomanLooseUs = measureUs(500, 20_000) {
            for (k in romanLoose) sink += akd.lookupRomanLooseKey(k, 64).size
        } / romanLoose.size
        val akdRomanSkelUs = measureUs(500, 10_000) {
            for (sk in romanSkels) sink += akd.lookupRomanSkeleton(sk, 64).size
        } / romanSkels.size
        val neRomanPrefixUs = measureUs(500, 10_000) {
            for (p in romanPrefixes) sink += lexicon.romanPrefixCompletions(p, 16).size
        } / romanPrefixes.size
        val akdDevaSkelUs = measureUs(500, 10_000) {
            for (sk in devaSkels) sink += akd.lookupDevanagariSkeleton(sk, 64).size
        } / devaSkels.size
        val neSwipeMs = measureUs(1, 5) {
            sink += lexicon.swipeEntries(32_000, allowOffensive = false, minFrequency = 5).size
        } / 1000.0
        val enKnownUs = measureUs(5_000, 100_000) {
            for (w in enSuggestInputs) if (english.isKnownEnglishWord(w)) sink++
        } / enSuggestInputs.size
        val enSuggestUs = measureUs(200, 2_000) {
            for (w in enSuggestInputs) sink += english.suggest(w, "the", 8, false, true, null).size
        } / enSuggestInputs.size
        val enTopMs = measureUs(1, 10) {
            sink += english.topWords(20_000, allowPossiblyOffensive = false).size
        } / 1000.0
        val lmWordIdUs = measureUs(5_000, 100_000) {
            for (w in devaWords) sink += lm.wordId(w)
        } / devaWords.size
        val lmLogProbUs = measureUs(5_000, 100_000) {
            for (st in lmStates) {
                for (wid in lmWids) sink += lm.logProb(st, wid).toRawBits()
            }
        } / (lmStates.size * lmWids.size)
        val lmPredictUs = measureUs(200, 5_000) {
            for (st in lmStates) sink += lm.predict(st, 8).size
        } / lmStates.size

        fun fmt(v: Double): String = String.format(Locale.US, "%.3f", v)
        println("\n=== Kotlin JVM Dictionary Timings (HotSpot C2, Pi 5 aarch64, sink=$sink) ===")
        println("akd_load_ms        = ${fmt(akdLoadMs)} ms")
        println("en_load_ms         = ${fmt(enLoadMs)} ms")
        println("lm_load_ms         = ${fmt(lmLoadMs)} ms")
        println("akd_word_id_us     = ${fmt(akdWordIdUs)} us")
        println("ne_entry_us        = ${fmt(neEntryUs)} us")
        println("ne_prefix_us       = ${fmt(nePrefixUs)} us")
        println("akd_roman_loose_us = ${fmt(akdRomanLooseUs)} us")
        println("akd_roman_skel_us  = ${fmt(akdRomanSkelUs)} us")
        println("ne_roman_prefix_us = ${fmt(neRomanPrefixUs)} us")
        println("akd_deva_skel_us   = ${fmt(akdDevaSkelUs)} us")
        println("ne_swipe_32k_ms    = ${fmt(neSwipeMs)} ms")
        println("en_known_us        = ${fmt(enKnownUs)} us")
        println("en_suggest_us      = ${fmt(enSuggestUs)} us")
        println("en_top_20k_ms      = ${fmt(enTopMs)} ms")
        println("lm_word_id_us      = ${fmt(lmWordIdUs)} us")
        println("lm_log_prob_us     = ${fmt(lmLogProbUs)} us")
        println("lm_predict_8_us    = ${fmt(lmPredictUs)} us")
    }

    private fun propOrEnv(prop: String, env: String): String =
        (System.getProperty(prop) ?: System.getenv(env))?.trim().orEmpty()
}
