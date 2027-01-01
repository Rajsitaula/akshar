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
import org.akshar.linguistics.BakamanKeyMapper
import org.akshar.linguistics.DevanagariUnicodeComposer
import org.akshar.linguistics.LexiconFeature
import org.akshar.linguistics.NepaliAutocorrectEngine
import org.akshar.linguistics.NepaliCoreLexicon
import org.akshar.linguistics.NepaliMorphologyEngine
import org.akshar.linguistics.NepaliVerbForms
import org.akshar.linguistics.NepaliWordForms
import org.akshar.linguistics.NepaliWordPredictor
import org.akshar.linguistics.PersonalizationNormalizer
import org.akshar.linguistics.SensitiveTokenFilter
import org.akshar.linguistics.TransliterationCandidate
import org.akshar.linguistics.UserLexiconOverlay
import org.akshar.linguistics.context.PreviousWordKind
import org.akshar.linguistics.context.PreviousWordKinds
import org.akshar.linguistics.context.RomanContextClassTable
import org.akshar.linguistics.context.RomanContextConfig
import org.akshar.linguistics.context.RomanContextRule
import org.akshar.linguistics.lm.AksharNgramLanguageModel
import org.akshar.linguistics.lm.NepaliTypingLanguageModel
import org.akshar.linguistics.lm.TypingLanguageModelConfig
import org.akshar.linguistics.morph.MorphAnalysis
import org.akshar.linguistics.morph.NepaliFormGenerator
import org.akshar.linguistics.morph.NepaliMorphology
import org.akshar.linguistics.morph.Spelling
import org.akshar.linguistics.morph.WordRecognition
import java.io.BufferedWriter
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStreamWriter
import java.nio.charset.StandardCharsets
import java.util.Locale
import kotlin.random.Random
import kotlin.test.Test

/**
 * Opt-in parity fixture exporter and benchmark harness for Part 4 (`intelligence`, without voice)
 * of `rust/akshar-core`.
 *
 * Does nothing unless `akshar.rustparity.intelligence.out` (or env
 * `AKSHAR_RUSTPARITY_INTELLIGENCE_OUT`) is set. Optionally writes a small CI sample (< 180 KB)
 * when `akshar.rustparity.intelligence.sample` (or env `AKSHAR_RUSTPARITY_INTELLIGENCE_SAMPLE`)
 * is set.
 */
class IntelligenceParityDump {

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
    fun exportIntelligenceParityIfEnabled() {
        val outPath = propOrEnv("akshar.rustparity.intelligence.out", "AKSHAR_RUSTPARITY_INTELLIGENCE_OUT")
        if (outPath.isEmpty()) return
        val samplePath = propOrEnv(
            "akshar.rustparity.intelligence.sample",
            "AKSHAR_RUSTPARITY_INTELLIGENCE_SAMPLE",
        )

        val repoRoot = findRepoRoot()
        val dictDir = repoRoot.resolve("app/src/main/assets/ime/dict")
        val lmFile = repoRoot.resolve("app/src/main/assets/ime/lm/ne_NP/open-sa/ne-open-sa-3g-p1e-6g.aklm")

        val akd = AksharBinaryLexicon.fromBytes(
            dictDir.resolve("ne_NP/akshar_ne_v1.akd").readBytes(),
            verifyChecksum = true,
        )
        val lexicon = AksharDictionaryLoader.attachAliases(
            NepaliCoreLexicon.default().withBinaryIndex(akd),
            dictDir.resolve("ne_NP/akshar_ne_aliases_v1.tsv").readText(Charsets.UTF_8),
            dictDir.resolve("ne_NP/akshar_ne_roman_v1.tsv").readText(Charsets.UTF_8),
        )
        val lm = AksharNgramLanguageModel.load(lmFile.readBytes())
        val typingLm = NepaliTypingLanguageModel(lm)

        val tsvWords = loadTsvWords(dictDir.resolve("ne_NP/akshar_ne_v1.tsv"))
        val aliasInputs = loadAliasInputs(dictDir.resolve("ne_NP/akshar_ne_aliases_v1.tsv"))
        val romanKeys = loadRomanKeys(dictDir.resolve("ne_NP/akshar_ne_roman_v1.tsv"))
        val rng = Random(0x414B_5348_4152_494EL)

        val sampleCaps = mapOf(
            "NORM" to 30,
            "SENS" to 40,
            "OV_STEP" to 80,
            "MORPH_REC" to 70,
            "MORPH_STD" to 40,
            "MORPH_GUESS" to 40,
            "MORPH_CLASS" to 40,
            "MORPH_GEN" to 8,
            "FORM_GEN" to 8,
            "VFORM" to 45,
            "WFORM" to 45,
            "ME_DEVA" to 45,
            "ME_ROM" to 40,
            "ME_EROM" to 30,
            "BAKAMAN" to 130,
            "EDIT_COST" to 45,
            "AC_VALID" to 45,
            "AC_CORR" to 30,
            "AC_SUG" to 40,
            "PRED_COMP" to 40,
            "PRED_NEXT" to 40,
            "PWK" to 40,
            "AKCC_HASH" to 35,
            "AKCC_TBL" to 45,
            "CTX_RULE" to 36,
            "TLM_EVID" to 40,
        )

        val outFile = File(outPath).also { it.parentFile?.mkdirs() }
        val sampleFile = samplePath.takeIf { it.isNotEmpty() }?.let { File(it).also { f -> f.parentFile?.mkdirs() } }

        BufferedWriter(OutputStreamWriter(FileOutputStream(outFile), StandardCharsets.UTF_8)).use { fullW ->
            val sampleW = sampleFile?.let {
                BufferedWriter(OutputStreamWriter(FileOutputStream(it), StandardCharsets.UTF_8))
            }
            try {
                val w = DualWriter(fullW, sampleW, sampleCaps)
                val sharedOverlay = buildSharedOverlay()

                emitNormalizer(w)
                emitSensitiveFilter(w, rng)
                emitOverlayScript(w)
                emitMorphology(w, lexicon, sharedOverlay, tsvWords, rng)
                emitFormGenerator(w, lexicon)
                emitVerbAndWordForms(w, lexicon, sharedOverlay, tsvWords, rng)
                emitMorphologyEngine(w, lexicon, sharedOverlay, tsvWords, romanKeys, rng)
                emitBakaman(w)
                emitAutocorrect(w, lexicon, sharedOverlay, typingLm, tsvWords, aliasInputs, rng)
                emitPredictor(w, lexicon, sharedOverlay, typingLm, tsvWords, rng)
                emitContext(w, lexicon, tsvWords, rng)
                emitTypingLmEvidence(w, lm)

                fullW.flush()
                sampleW?.flush()
                println("IntelligenceParityDump: wrote ${w.fullLines} full lines to ${outFile.path}")
                if (sampleFile != null) {
                    println(
                        "IntelligenceParityDump: wrote ${w.sampleLines} sample lines " +
                            "(${sampleFile.length()} bytes) to ${sampleFile.path}",
                    )
                }
            } finally {
                sampleW?.close()
            }
        }
    }

    private fun buildSharedOverlay(): UserLexiconOverlay {
        val ov = UserLexiconOverlay()
        ov.addWord("अक्षरकीबोर्ड", 600, "ne-NP")
        ov.addWord("मेस्सीपुर", 450, "ne-NP")
        ov.addWord("गर्\u200Dयो", 500, "ne-NP")
        ov.addWord("अन्जुला", 300, "ne-NP")
        ov.addWord("कोठावारी", 420, "ne-NP")
        ov.addLearnedWord("काठमाण्डू", frequency = 350, localeTag = "ne-NP", lastUsedEpochDay = 20000L)
        ov.addShortcut("धन्य", "धन्यवाद हजुर")
        ov.addShortcut("नम", "नमस्कार")
        ov.addShortcut("addr", "काठमाडौँ, नेपाल")
        ov.blockWord("बकवास")
        ov.blockWord("असफल")
        ov.recordCommittedBigram("मेरो", "अक्षरकीबोर्ड", isPrivateSession = false)
        ov.recordCommittedBigram("मेरो", "अक्षरकीबोर्ड", isPrivateSession = false)
        ov.recordCommittedBigram("आज", "बैठक", isPrivateSession = false)
        ov.recordCommittedBigram("तपाईं", "नमस्ते", isPrivateSession = false)
        ov.recordCommittedWord("अक्षरकीबोर्ड", isPrivateSession = false)
        ov.recordCommittedWord("नेपाल", isPrivateSession = false)
        ov.recordCommittedWord("नेपाल", isPrivateSession = false)
        ov.recordRejection("नमते", "नमस्ते", isPrivateSession = false)
        ov.recordRejection("नमते", "नमस्ते", isPrivateSession = false)
        ov.recordRomanizedPreference("k", "के", epochDay = 20000L)
        ov.recordRomanizedPreference("k", "के", epochDay = 20000L)
        ov.recordRomanizedPreference("ghar", "घर", epochDay = 20000L)
        return ov
    }

    private fun emitNormalizer(w: DualWriter) {
        val inputs = listOf(
            "", " ", "   ", "\t\n", "\u00A0नमस्ते\u00A0",
            "नमस्ते", "  नमस्ते  ", "गर्\u200Dयो", "गऱ्यो", "गर्\u200Cयो",
            "\u200Dनमस्ते\u200D", "\u200Cनमस्ते\u200C", "क\u200Dख", "र\u200Dय", "र्\u200Dय",
            "र्\u200D\u200Dय", "र्\u200Cय", "क\u094D\u200Dष", "क\u094D\u200Cष",
            "क\u094D\u200D", "र\u094D\u200D", "क\u093C", "क़", "ख़", "ग़", "ज़", "ड़", "ढ़", "फ़",
            "क\u093E\u0902", "क\u0902\u093E", "क\u093F\u0901", "क\u0901\u093F",
            "Hello", "  Hello  World  ", "HELLO", "MiXeD-CaSe_123", "don't", "user@example.com",
            "नमस्ते!", "«नेपाल»", "।नमस्ते।", "१२३४५", "12345",
            "a\u200Db", "a\u200Cb", "\u200Bhello\uFEFF", "काठमाडौँ", "काठमाण्डौं",
            "सँस्कृति", "संस्कृति", "तपाईं", "तपाईँ", "हजुरबुबा",
            "ग\u094D\u200D\u092F", "त्र\u200D", "श्र\u200C", "र\u094D\u200D\u092F", "ऱ\u094D",
            "RAMA", "raMa", "  Ktm123!!  ", "a---b", "na'maste",
            "a".repeat(200), "न".repeat(120),
            "\u001C\u001D\u001E\u001Fhello\u001F", "\u0085hello\u0085",
        )
        for (s in inputs) {
            val disp = PersonalizationNormalizer.normalizeDisplay(s)
            val key = PersonalizationNormalizer.lookupKey(s)
            val rom = PersonalizationNormalizer.romanInputKey(s)
            val strip = PersonalizationNormalizer.stripOrphanJoiners(s)
            w.emit("NORM", listOf(esc(s), esc(disp), esc(key), esc(rom), esc(strip)).joinToString("\t"))
        }
    }

    private fun emitSensitiveFilter(w: DualWriter, rng: Random) {
        val fixed = listOf(
            "", " ", "a", "न", "म", "हो", "घर", "नेपाल", "नमस्ते", "काठमाडौँ",
            "अक्षरकीबोर्ड", "hello", "world", "Kathmandu", "eSewa", "WorldLink",
            "user@example.com", "a@b.co", "https://example.com", "http://nepal.gov.np",
            "www.akshar.org", "ftp://files.net", "9841234567", "+9779841234567",
            "01-4412345", "१२३४५६", "९८४१२३४५६७", "1234", "123456", "0000", "2026", "2082",
            "4111-1111-1111-1111", "4111111111111111", "550e8400-e29b-41d4-a716-446655440000",
            "P@ssw0rd!", "Abc123!@#", "ghp_1234567890abcdef1234567890abcdef1234",
            "sk-live-1234567890abcdefghij", "eyJhbGciOiJIUzI1NiJ9.abc.def",
            "Bearer", "token123", "abc123def456", "a1b2c3d4e5", "192.168.1.1", "255.255.255.0",
            "12/04/2026", "2026-01-01", "10:30", "Rs.500", "रु.५००",
            "C:\\Users\\admin", "/home/user/file.txt", "SELECT", "admin123",
            "ख१२३", "घर२", "वडा१०", "धारा३५", "२०८२साल", "राम-सीता", "राम/सीता",
            "राम_सीता", "अ".repeat(25), "अ".repeat(35), "अ".repeat(50),
            "a".repeat(25), "a".repeat(35), "a".repeat(50),
            "AKSHAR", "NEPAL", "USA", "NASA", "COVID19", "COVID-19", "4G", "5G", "WiFi",
            "don't", "can't", "rock'n'roll", "o'clock", "co-op", "mother-in-law",
            "न-म", "न_म", "न.म", "नमस्ते!", "नमस्ते?", "(नेपाल)", "\"नेपाल\"",
            "१२३", "१२", "१", "12", "1", "0", "99", "100", "999",
            "a1", "ab1", "abc1", "abcd1", "abcde12", "abcdef123", "abcdef1234",
            "ABCDEF123456", "deadbeef01234567", "AA:BB:CC:DD:EE:FF",
            "user+tag@domain.io", "foo.bar", "foo.bar.baz", "example.com", "akshar.app",
            "app.kt", "test.rs", "v1.2.3", "3.14", "1,000", "1,00,000", "१,००,०००",
        )
        val seen = LinkedHashSet<String>(fixed)
        val alphabet = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789@#_-./:!+?"
        val devaChars = "अआइईउऊएऐओऔकखगघङचछजझञटठडढणतथदधनपफबभमयरलवशषसह्ािीुूेैोौंप०१२३४५६७८९"
        repeat(900) { i ->
            val len = rng.nextInt(1, 36)
            val sb = StringBuilder(len)
            when (i % 4) {
                0 -> repeat(len) { sb.append(alphabet[rng.nextInt(alphabet.length)]) }
                1 -> repeat(len) { sb.append(devaChars[rng.nextInt(devaChars.length)]) }
                2 -> repeat(len) {
                    val src = if (rng.nextBoolean()) alphabet else devaChars
                    sb.append(src[rng.nextInt(src.length)])
                }
                else -> {
                    val letters = "abcdefghijklmnopqrstuvwxyz"
                    repeat(len) { sb.append(letters[rng.nextInt(letters.length)]) }
                }
            }
            seen.add(sb.toString())
        }
        for (tok in seen) {
            w.emit("SENS", "${esc(tok)}\t${SensitiveTokenFilter.isLearnable(tok)}")
        }
    }

    private fun emitOverlayScript(w: DualWriter) {
        val ov = UserLexiconOverlay()
        fun snap(step: String) {
            val s = ov.snapshot
            val summary = listOf(
                "w=${s.personalWords.size}",
                "st=${s.stagedWordList.size}",
                "sc=${s.shortcutList.size}",
                "bl=${s.blockedWords.size}",
                "rp=${s.romanPreferenceList.size}",
                "rj=${s.rejectionList.size}",
                "bg=${s.userBigramList.size}",
                "us=${s.userWordUsageList.size}",
                "act=${s.hasActiveOverlayData}",
                "hpw=${ov.hasPersonalWords}",
            ).joinToString(",")
            w.emit("OV_STEP", "$step\t$summary")
        }

        snap("00_init")

        // Confirmed words: staging, promotion, explicit vs implicit, rollback
        val c1 = ov.recordConfirmedWord(
            "सिटौला",
            isExplicitTap = false,
            knownInStaticLexicon = false,
            epochDay = 100L,
            isPrivateSession = false,
        )
        val c2 = ov.recordConfirmedWord(
            "सिटौला",
            isExplicitTap = false,
            knownInStaticLexicon = false,
            epochDay = 100L,
            isPrivateSession = false,
        )
        val c3 = ov.recordConfirmedWord(
            "सिटौला",
            isExplicitTap = false,
            knownInStaticLexicon = false,
            epochDay = 101L,
            isPrivateSession = false,
        )
        val c4 = ov.recordConfirmedWord(
            "सिटौला",
            isExplicitTap = false,
            knownInStaticLexicon = false,
            epochDay = 102L,
            isPrivateSession = false,
        )
        w.emit("OV_STEP", "01_confirm_sitaula\t$c1,$c2,$c3,$c4")

        val e1 = ov.recordConfirmedWord(
            "पुल्चोक",
            isExplicitTap = true,
            knownInStaticLexicon = false,
            epochDay = 100L,
            isPrivateSession = false,
        )
        val e2 = ov.recordConfirmedWord(
            "पुल्चोक",
            isExplicitTap = true,
            knownInStaticLexicon = false,
            epochDay = 100L,
            isPrivateSession = false,
        )
        w.emit("OV_STEP", "02_explicit_pulchowk\t$e1,$e2")

        val k1 = ov.recordConfirmedWord(
            "नेपाल",
            isExplicitTap = false,
            knownInStaticLexicon = true,
            epochDay = 100L,
            isPrivateSession = false,
        )
        val bad = ov.recordConfirmedWord(
            "user@test.com",
            isExplicitTap = true,
            knownInStaticLexicon = false,
            epochDay = 100L,
            isPrivateSession = false,
        )
        w.emit("OV_STEP", "03_known_and_sensitive\t$k1,$bad")

        val rb1 = ov.recordConfirmedWord(
            "पाटनढोका",
            isExplicitTap = false,
            knownInStaticLexicon = false,
            epochDay = 100L,
            isPrivateSession = false,
        )
        val rb2 = ov.rollbackWordConfirmation("पाटनढोका", wasExplicitTap = false)
        val rb3 = ov.rollbackWordConfirmation("पाटनढोका", wasExplicitTap = false)
        val rb4 = ov.rollbackWordConfirmation("पुल्चोक", wasExplicitTap = true)
        w.emit("OV_STEP", "04_rollback\t$rb1,$rb2,$rb3,$rb4")
        snap("04_after_rollback")

        // Explicit words, shortcuts, blocks
        ov.addWord("अक्षरकीबोर्ड", 700, "ne-NP")
        ov.addWord("अक्षरनेपाल", 500, "ne-NP")
        ov.addWord("aksharApp", 400, "en-US")
        ov.addWord("बदनाम", 300, "ne-NP")
        ov.blockWord("बदनाम")
        ov.blockWord("असफल")
        ov.unblockWord("असफल")
        ov.addShortcut("धन्य", "धन्यवाद")
        ov.addShortcut("नम", "नमस्कार")
        ov.removeShortcut("नम")
        ov.removeWord("aksharApp")
        snap("05_explicit_and_block")

        // Romanized preferences, recency, rejection, choice, applyRomanizedChoice
        ov.recordRomanizedPreference("k", "के", epochDay = 100L)
        ov.recordRomanizedPreference("k", "के", epochDay = 101L)
        ov.recordRomanizedPreference("k", "को", epochDay = 100L)
        ov.recordRomanizedPreference("ma", "म", epochDay = 100L)
        ov.recordRomanizedPreference("ma", "मा", epochDay = 100L)
        ov.recordRomanizedPreference("ma", "मा", epochDay = 100L)
        ov.recordRomanizedPreference("ok", "ok", epochDay = 100L)
        ov.recordRomanizedPreference("ok", "ok", epochDay = 100L)
        ov.refreshRomanizedPreferenceRecency("k", "को", epochDay = 105L)
        ov.recordRomanizedPreferenceRejection("ma", "मा", epochDay = 106L)

        val choiceK = ov.romanizedChoice("k")
        val choiceMa = ov.romanizedChoice("ma")
        val choiceOk = ov.romanizedChoice("ok")
        w.emit(
            "OV_STEP",
            "06_roman_choices\t${fmtChoice(choiceK)}|${fmtChoice(choiceMa)}|${fmtChoice(choiceOk)}|" +
                "${ov.prefersVerbatimRoman("ok")}|${ov.prefersNepaliRoman("k")}|" +
                "${fmtD(ov.romanizedPreferenceBoost("k", "के"))}|${fmtD(ov.romanizedPreferenceBoost("k", "को"))}",
        )

        val scores1 = linkedMapOf("के" to 1.0, "को" to 1.2, "कि" to 0.5)
        ov.applyRomanizedChoice("k", scores1, 1.0)
        val scores2 = linkedMapOf("के" to 1.0, "को" to 1.2, "कि" to 0.5)
        ov.applyRomanizedChoice("k", scores2, 0.5)
        // Single-pick tiebreak demotion test
        ov.recordRomanizedPreference("t", "त", epochDay = 100L)
        ov.recordCommittedWord("त", isPrivateSession = false)
        val scores3 = linkedMapOf("त" to 1.05, "ता" to 1.04, "ति" to 0.8)
        ov.applyRomanizedChoice("t", scores3, 1.0)
        w.emit(
            "OV_STEP",
            "07_apply_choice\t${fmtScoreMap(scores1)}||${fmtScoreMap(scores2)}||${fmtScoreMap(scores3)}",
        )

        // Rejections, bigrams, usage
        val rj1 = ov.recordRejection("नमते", "नमस्ते", isPrivateSession = false)
        val rj2 = ov.recordRejection("नमते", "नमस्ते", isPrivateSession = false)
        val rjPriv = ov.recordRejection("नमते", "नमस्कार", isPrivateSession = true)
        ov.recordCommittedBigram("मेरो", "सिटौला", isPrivateSession = false)
        ov.recordCommittedBigram("मेरो", "सिटौला", isPrivateSession = false)
        ov.recordCommittedBigram("मेरो", "अक्षरकीबोर्ड", isPrivateSession = false)
        ov.recordCommittedBigram("मेरो", "बदनाम", isPrivateSession = false)
        ov.recordCommittedWord("सिटौला", isPrivateSession = false)
        ov.recordCommittedWord("सिटौला", isPrivateSession = false)
        ov.recordCommittedWord("सिटौला", isPrivateSession = false)
        val nextWords = ov.userNextWords("मेरो", 5).joinToString(",") { "${esc(it.first)}:${it.second}" }
        val prefWords = ov.personalWordsWithPrefix("अक्ष", limit = 10).joinToString(",") {
            "${esc(it.word)}:${it.frequency}:${it.isExplicit}"
        }
        val romMatch = ov.personalWordsMatchingRoman("sitaula").joinToString(",") {
            "${esc(it.first.word)}:${fmtD(it.second)}"
        }
        val romPref = ov.personalWordsWithRomanPrefix("aksh", 10).joinToString(",") {
            "${esc(it.word)}:${it.frequency}"
        }
        w.emit(
            "OV_STEP",
            "08_queries\t$rj1,$rj2,$rjPriv|${ov.rejectionCount("नमते", "नमस्ते")}|" +
                "${ov.isCorrectionSuppressed("नमते", "नमस्ते")}|${ov.userBigramWeight("मेरो", "सिटौला")}|" +
                "${fmtD(ov.wordUsageBoost("सिटौला"))}|$nextWords|$prefWords|$romMatch|$romPref|" +
                "${esc(ov.expansionFor("धन्य") ?: "")}|${ov.isBlocked("बदनाम")}",
        )

        // TSV export/import round-trips BEFORE decay
        val learnedTsv1 = ov.exportLearnedStateTsv(includeUsageHistory = true)
        val ovReload1 = UserLexiconOverlay()
        val imp1 = ovReload1.importLearnedStateTsv(learnedTsv1)
        val learnedTsv2 = ovReload1.exportLearnedStateTsv(includeUsageHistory = true)
        w.emit("OV_STEP", "09_learned_tsv\t$imp1\t${esc(learnedTsv1)}\t${esc(learnedTsv2)}")

        val userTsv1 = ov.exportToTsv()
        val ovReload2 = UserLexiconOverlay()
        val imp2 = ovReload2.importFromTsv(userTsv1, replace = true)
        val userTsv2 = ovReload2.exportToTsv()
        w.emit("OV_STEP", "10_user_tsv\t$imp2\t${esc(userTsv1)}\t${esc(userTsv2)}")

        // Decay & eviction
        val dec1 = ov.applyDecay(nowEpochDay = 135L)
        val dec2 = ov.applyDecay(nowEpochDay = 250L)
        val ev1 = ov.evictLearnedOverCap(
            nowEpochDay = 250L,
            maxLearnedNepali = 1,
            maxLearnedEnglish = 1,
            maxRomanPreferences = 2,
        )
        val learnedAfterDecay = ov.exportLearnedStateTsv(includeUsageHistory = true)
        w.emit("OV_STEP", "11_decay_evict\t$dec1,$dec2,$ev1\t${esc(learnedAfterDecay)}")
        snap("11_after_decay")

        // clearLearnedHistory preserves explicit words/shortcuts/blocks
        ov.clearLearnedHistory()
        snap("12_after_clear_learned")
        w.emit("OV_STEP", "12_after_clear_learned_tsv\t${esc(ov.exportToTsv())}")

        // Rejection cap eviction (> 500 entries)
        val ovCap = UserLexiconOverlay()
        for (i in 0 until 520) {
            ovCap.recordRejection("raw$i", "tgt$i", isPrivateSession = false)
        }
        val keptFirst = ovCap.rejectionCount("raw0", "tgt0")
        val keptCut = ovCap.rejectionCount("raw19", "tgt19")
        val keptEdge = ovCap.rejectionCount("raw20", "tgt20")
        val keptLast = ovCap.rejectionCount("raw519", "tgt519")
        w.emit(
            "OV_STEP",
            "13_rejection_cap\t${ovCap.snapshot.rejectionList.size},$keptFirst,$keptCut,$keptEdge,$keptLast",
        )
    }

    private fun emitTypingLmEvidence(w: DualWriter, lm: AksharNgramLanguageModel) {
        val tlm = NepaliTypingLanguageModel(
            lm,
            TypingLanguageModelConfig(romanContextWeight = 0.5, romanContextCap = 3.5),
        )
        val histories = listOf(
            null to "नेपाल",
            "मेरो" to "नाम",
            null to "मेरो",
            "नेपाल" to "सरकार",
            null to "आज",
            null to "अज्ञातशब्द",
            null to null,
        )
        val scoreMaps = listOf(
            linkedMapOf("सरकार" to 1.2, "देश" to 1.1, "राष्ट्र" to 1.0, "hello" to 2.0, "अज्ञात" to 0.9),
            linkedMapOf("घर" to 1.0, "नाम" to 0.95, "देश" to 0.9, "काम" to 0.85, "किताब" to 0.8),
            linkedMapOf("छ" to 1.0, "थियो" to 0.9, "हुन्छ" to 0.85, "पर्छ" to 0.8),
        )
        for ((hi, hist) in histories.withIndex()) {
            val (pp, prev) = hist
            for ((si, base) in scoreMaps.withIndex()) {
                val m = LinkedHashMap(base)
                tlm.addContextEvidence(m, prev, pp)
                val stands1 = tlm.replacementStands("नेपला", "नेपाल", prev, pp)
                val stands2 = tlm.replacementStands("सरकर", "सरकार", prev, pp)
                w.emit(
                    "TLM_EVID",
                    listOf(
                        esc(pp ?: "<NONE>"),
                        esc(prev ?: "<NONE>"),
                        fmtScoreMap(base),
                        fmtScoreMap(m),
                        "$stands1,$stands2",
                    ).joinToString("\t"),
                )
            }
        }
    }

    private fun emitMorphology(
        w: DualWriter,
        lexicon: NepaliCoreLexicon,
        overlay: UserLexiconOverlay,
        tsvWords: List<String>,
        rng: Random,
    ) {
        val pool = buildMorphWordPool(tsvWords, rng)
        for ((idx, word) in pool.withIndex()) {
            val weakRoots = (idx % 3 == 0)
            val analyseListed = (idx % 4 == 0)
            val useOv = (idx % 5 == 0)
            val ov = if (useOv) overlay else null
            val rec = NepaliMorphology.recognise(
                word,
                lexicon,
                ov,
                weakRoots = weakRoots,
                analyseListed = analyseListed,
            )
            w.emit(
                "MORPH_REC",
                listOf(
                    esc(word),
                    if (useOv) "1" else "0",
                    if (weakRoots) "1" else "0",
                    if (analyseListed) "1" else "0",
                    fmtRecognition(rec),
                ).joinToString("\t"),
            )
        }

        val stdPool = pool.take(1800) + listOf(
            "घरहरु", "घरहरुको", "घरहरुलाई", "मानिसहरुमा", "नेपालहरु", "गर्छौं", "गर्दैछ",
            "गरेकोछ", "घरनै", "उनीको", "र्यो", "गर्यो", "गर्\u200Dयो", "हरु", "हरू",
            "गरुन्", "गरून्", "किताबहरुबाट", "विद्यार्थीहरुले", "अक्षरकीबोर्डहरु",
        )
        for ((idx, word) in stdPool.distinct().withIndex()) {
            val useOv = (idx % 6 == 0)
            val ov = if (useOv) overlay else null
            val std = NepaliMorphology.standardForm(word, lexicon, ov)
            w.emit("MORPH_STD", "${esc(word)}\t${if (useOv) "1" else "0"}\t${esc(std ?: "<NONE>")}")
        }

        for ((idx, word) in pool.take(1800).withIndex()) {
            val anySuffix = (idx % 2 == 1)
            val guess = NepaliMorphology.guessRoot(word, lexicon, anySuffix = anySuffix)
            w.emit("MORPH_GUESS", "${esc(word)}\t${if (anySuffix) "1" else "0"}\t${fmtAnalysis(guess)}")
        }

        for (word in pool.take(1800)) {
            val cls = NepaliMorphology.classOf(word, lexicon)
            w.emit("MORPH_CLASS", "${esc(word)}\t${cls?.name ?: "<NONE>"}")
        }

        val genRoots = listOf(
            "घर", "मानिस", "किताब", "विद्यार्थी", "नेपाल", "काठमाडौँ", "राम्रो", "केटो", "सस्तो",
            "म", "तिमी", "तपाईं", "ऊ", "हामी", "उनी", "यो", "त्यो", "को", "मा", "ले", "एक", "दुई", "पाँच",
            "गर्नु", "बस्नु", "पढ्नु", "लेख्नु", "फर्कनु", "सम्झनु", "रहनु", "दौडनु", "सुन्नु",
            "गरिनु", "खाइनु", "उम्लिनु", "आउनु", "बनाउनु", "पिउनु", "जानु", "हुनु", "दिनु", "खानु",
            "लिनु", "रुनु", "धुनु", "सक्नु", "पर्नु", "राख्नु", "हेर्नु", "बोल्नु", "भन्नु", "चल्नु",
            "परिषद्", "उस्", "अज्ञातमूल", "", "hello",
        ) + tsvWords.filter { it.length in 2..8 }.shuffled(rng).take(220)
        for ((idx, root) in genRoots.distinct().withIndex()) {
            val maxRarity = if (idx % 3 == 0) 2 else 1
            val forms = NepaliMorphology.generate(root, lexicon, maxRarity = maxRarity)
            val encoded = forms.joinToString(";") { f ->
                val ms = f.morphs.joinToString(",") { m -> "${esc(m.surface)}/${m.tag.name}" }
                "${esc(f.surface)}:${f.rarity}:$ms"
            }
            w.emit("MORPH_GEN", "${esc(root)}\t$maxRarity\t$encoded")
        }
    }

    private fun emitFormGenerator(w: DualWriter, lexicon: NepaliCoreLexicon) {
        val cases = listOf(
            "घर" to NepaliFormGenerator.LemmaClass.NOUN,
            "विद्यार्थी" to NepaliFormGenerator.LemmaClass.NOUN,
            "केटो" to NepaliFormGenerator.LemmaClass.NOUN,
            "परिषद्" to NepaliFormGenerator.LemmaClass.NOUN,
            "उस्" to NepaliFormGenerator.LemmaClass.NOUN,
            "घरहरू" to NepaliFormGenerator.LemmaClass.NOUN,
            "को" to NepaliFormGenerator.LemmaClass.NOUN,
            "काठमाडौँ" to NepaliFormGenerator.LemmaClass.PROPER_NOUN,
            "राम" to NepaliFormGenerator.LemmaClass.PROPER_NOUN,
            "राम्रो" to NepaliFormGenerator.LemmaClass.ADJECTIVE,
            "सुन्दर" to NepaliFormGenerator.LemmaClass.ADJECTIVE,
            "म" to NepaliFormGenerator.LemmaClass.PRONOUN,
            "तिमी" to NepaliFormGenerator.LemmaClass.PRONOUN,
            "तपाईं" to NepaliFormGenerator.LemmaClass.PRONOUN,
            "ऊ" to NepaliFormGenerator.LemmaClass.PRONOUN,
            "यो" to NepaliFormGenerator.LemmaClass.PRONOUN,
            "को" to NepaliFormGenerator.LemmaClass.PRONOUN,
            "एक" to NepaliFormGenerator.LemmaClass.NUMERAL,
            "दश" to NepaliFormGenerator.LemmaClass.NUMERAL,
            "तर" to NepaliFormGenerator.LemmaClass.INDECLINABLE,
            "गर्नु" to NepaliFormGenerator.LemmaClass.VERB,
            "बस्नु" to NepaliFormGenerator.LemmaClass.VERB,
            "फर्कनु" to NepaliFormGenerator.LemmaClass.VERB,
            "दौडनु" to NepaliFormGenerator.LemmaClass.VERB,
            "दौडनु" to NepaliFormGenerator.LemmaClass.VERB_KEEPS_VOWEL,
            "उघारनु" to NepaliFormGenerator.LemmaClass.VERB,
            "उघारनु" to NepaliFormGenerator.LemmaClass.VERB_KEEPS_VOWEL,
            "आउनु" to NepaliFormGenerator.LemmaClass.VERB,
            "जानु" to NepaliFormGenerator.LemmaClass.VERB,
            "हुनु" to NepaliFormGenerator.LemmaClass.VERB,
            "दिनु" to NepaliFormGenerator.LemmaClass.VERB,
            "खानु" to NepaliFormGenerator.LemmaClass.VERB,
            "लिनु" to NepaliFormGenerator.LemmaClass.VERB,
            "गरिनु" to NepaliFormGenerator.LemmaClass.VERB,
            "घर" to NepaliFormGenerator.LemmaClass.VERB,
            "" to NepaliFormGenerator.LemmaClass.NOUN,
            "abc" to NepaliFormGenerator.LemmaClass.NOUN,
            "घर घर" to NepaliFormGenerator.LemmaClass.NOUN,
            "राष्ट्र" to NepaliFormGenerator.LemmaClass.NOUN,
            "नेपाल" to NepaliFormGenerator.LemmaClass.PROPER_NOUN,
        )
        for ((idx, pair) in cases.withIndex()) {
            val (lemma, cls) = pair
            val variants = (idx % 2 == 1)
            val maxRarity = if (idx % 3 == 0) 2 else 1
            val withAttested = (idx % 4 == 0)
            val emitted = ArrayList<String>()
            val withheld = ArrayList<String>()
            val opts = NepaliFormGenerator.Options(
                maxRarity = maxRarity,
                variants = variants,
                attested = if (withAttested) { s -> lexicon.contains(s) } else null,
                withheld = if (withAttested) {
                    NepaliFormGenerator.Sink { surf, cell ->
                        withheld.add("${esc(surf)}:${cell.label}:${cell.spelling.name}:${cell.rarity}")
                    }
                } else {
                    null
                },
            )
            val refusal = NepaliFormGenerator.forms(lemma, cls, opts) { surf, cell ->
                emitted.add("${esc(surf)}:${cell.label}:${cell.spelling.name}:${cell.rarity}")
            }
            w.emit(
                "FORM_GEN",
                listOf(
                    esc(lemma),
                    cls.name,
                    maxRarity.toString(),
                    if (variants) "1" else "0",
                    if (withAttested) "1" else "0",
                    refusal?.name ?: "<OK>",
                    emitted.joinToString(";"),
                    withheld.joinToString(";"),
                ).joinToString("\t"),
            )
        }
    }

    private fun emitVerbAndWordForms(
        w: DualWriter,
        lexicon: NepaliCoreLexicon,
        overlay: UserLexiconOverlay,
        tsvWords: List<String>,
        rng: Random,
    ) {
        val pool = buildMorphWordPool(tsvWords, rng).take(2200)
        val stems = listOf(
            "गर्", "गर", "जा", "ग", "हु", "भ", "खा", "दि", "लि", "आउ", "बनाउ", "पढ्", "बस्",
            "सुन्", "लेख्", "फर्क", "उम्लि", "गरि", "सक्", "पर्", "राख्", "हेर्", "बोल्", "अज्ञात", "",
        )
        for ((idx, word) in pool.withIndex()) {
            val a = NepaliVerbForms.analyze(word, lexicon)
            val fin = NepaliVerbForms.isFinite(word, lexicon)
            val stem = stems[idx % stems.size]
            val inf = NepaliVerbForms.infinitiveOfStem(stem, lexicon)
            val aStr = if (a == null) {
                "<NONE>"
            } else {
                "${esc(a.infinitive)}|${a.finiteness.name}|${a.person.name}|${a.isImperative}|${a.isNegative}"
            }
            w.emit("VFORM", "${esc(word)}\t$aStr\t$fin\t${esc(stem)}\t${esc(inf ?: "<NONE>")}")
        }

        for ((idx, word) in pool.withIndex()) {
            val useOv = (idx % 5 == 0)
            val ov = if (useOv) overlay else null
            val info = NepaliWordForms.describe(word, lexicon, ov)
            val known = NepaliWordForms.isKnown(word, lexicon, ov)
            val core = NepaliWordForms.isCoreWord(word, lexicon, ov)
            val lk = NepaliWordForms.lookupKey(word)
            val isNum = NepaliWordForms.isNumber(word)
            val bl = NepaliWordForms.baseLetters(word)
            val isDeva = NepaliWordForms.isDevanagariWord(word)
            val vStr = info.verb?.let {
                "${esc(it.infinitive)}:${it.finiteness.name}:${it.person.name}:${it.isImperative}:${it.isNegative}"
            } ?: "<NONE>"
            w.emit(
                "WFORM",
                listOf(
                    esc(word),
                    if (useOv) "1" else "0",
                    info.support.name,
                    esc(info.lemma ?: "<NONE>"),
                    vStr,
                    known.toString(),
                    core.toString(),
                    esc(lk),
                    isNum.toString(),
                    bl.toString(),
                    isDeva.toString(),
                ).joinToString("\t"),
            )
        }
    }

    private fun emitMorphologyEngine(
        w: DualWriter,
        lexicon: NepaliCoreLexicon,
        overlay: UserLexiconOverlay,
        tsvWords: List<String>,
        romanKeys: List<String>,
        rng: Random,
    ) {
        val devaPool = buildMorphWordPool(tsvWords, rng).take(1800)
        for ((idx, word) in devaPool.withIndex()) {
            val useOv = (idx % 5 == 0)
            val ov = if (useOv) overlay else null
            val valid = NepaliMorphologyEngine.isValidInflectedDevanagari(word, lexicon, ov)
            val dec = NepaliMorphologyEngine.decomposeDevanagari(word, lexicon)
            val decStr = dec?.let { "${esc(it.first)}|${esc(it.second)}" } ?: "<NONE>"
            w.emit("ME_DEVA", "${esc(word)}\t${if (useOv) "1" else "0"}\t$valid\t$decStr")
        }

        val suffixes = listOf(
            "ko", "ka", "ki", "le", "lai", "laai", "ma", "maa", "bata", "baata", "haru", "haruko",
            "harule", "harulai", "haruma", "sanga", "dekhi", "pachi", "agi", "mathi", "tala", "bhitra",
            "bahira", "samet", "nai", "pan", "chhu", "chha", "chhan", "chhau", "chhaun", "eko", "eka",
            "eki", "era", "dai", "nu", "nuhos", "na", "ne", "yo", "ye", "yi", "the", "thiyo", "hola",
        )
        val romInputs = LinkedHashSet<String>(
            listOf(
                "", "a", "ko", "mako", "male", "malai", "gharko", "gharma", "gharharu", "gharharuko",
                "gharharulai", "gharaharuulaaii", "nepalko", "nepalma", "manisharu", "manisharule",
                "kathmanduma", "kathmandubata", "garchhu", "garchha", "gardai", "gareko", "garera",
                "garnuhos", "janchhu", "gayeko", "aayeko", "khanuhos", "padhchhu", "lekhdai",
                "bajarma", "schoolma", "hospitalma", "officema", "messiko", "messile",
                "sitaulako", "sitaulale", "aksharkeyboardko", "GHARKO", "GharHaruLai",
                "unknownwordko", "xyzharu", "123ko", "a".repeat(60),
            ),
        )
        val romBases = romanKeys.filter { it.length in 3..10 && it.all { c -> c in 'a'..'z' } }
            .shuffled(rng).take(200)
        for (base in romBases) {
            repeat(6) {
                romInputs.add(base + suffixes[rng.nextInt(suffixes.size)])
            }
        }
        val romList = romInputs.toList()
        for ((idx, rom) in romList.withIndex()) {
            val useOv = (idx % 4 == 0)
            val ov = if (useOv) overlay else null
            val res = NepaliMorphologyEngine.decomposeRomanizedInflection(rom, lexicon, ov)
            val encoded = res.joinToString(";") { "${esc(it.first)}:${fmtD(it.second)}" }
            w.emit("ME_ROM", "${esc(rom)}\t${if (useOv) "1" else "0"}\t$encoded")
        }

        val curatedMap = mapOf(
            "ghar" to listOf("घर"),
            "nepal" to listOf("नेपाल"),
            "gar" to listOf("गर्"),
            "bajar" to listOf("बजार"),
            "manis" to listOf("मानिस"),
            "ramro" to listOf("राम्रो"),
            "kitab" to listOf("किताब"),
            "kathmandu" to listOf("काठमाडौँ"),
            "school" to listOf("स्कुल"),
            "messi" to listOf("मेस्सी"),
        )
        val eromInputs = romList.take(550)
        for ((idx, rom) in eromInputs.withIndex()) {
            val useOv = (idx % 3 == 0)
            val useCur = (idx % 2 == 0)
            val ov = if (useOv) overlay else null
            val cur: ((String) -> List<String>?)? = if (useCur) { k -> curatedMap[k] } else null
            val res = NepaliMorphologyEngine.decomposeEnhancedRomanizedInflection(rom, lexicon, ov, cur)
            val encoded = res.joinToString(";") { "${esc(it.first)}:${fmtD(it.second)}" }
            w.emit(
                "ME_EROM",
                "${esc(rom)}\t${if (useOv) "1" else "0"}\t${if (useCur) "1" else "0"}\t$encoded",
            )
        }
    }

    private fun emitBakaman(w: DualWriter) {
        w.emit(
            "BAKAMAN",
            "KEYS\t${esc(BakamanKeyMapper.normalKeys.joinToString(""))}\t" +
                "${esc(BakamanKeyMapper.shiftKeys.joinToString(""))}",
        )
        for (code in 0..127) {
            val c = code.toChar()
            val mpp = BakamanKeyMapper.mapAsciiKey(c, BakamanKeyMapper.Variant.MPP_TRADITIONAL)
            val preeti = BakamanKeyMapper.mapAsciiKey(c, BakamanKeyMapper.Variant.PREETI_HALF_CONSONANT)
            w.emit(
                "BAKAMAN",
                "MAP\t$code\t${esc(mpp ?: "<NONE>")}\t${esc(preeti ?: "<NONE>")}",
            )
        }
    }

    private fun emitAutocorrect(
        w: DualWriter,
        lexicon: NepaliCoreLexicon,
        overlay: UserLexiconOverlay,
        typingLm: NepaliTypingLanguageModel,
        tsvWords: List<String>,
        aliasInputs: List<String>,
        rng: Random,
    ) {
        val ac = NepaliAutocorrectEngine(lexicon)

        // editCost pairs
        val editPairs = ArrayList<Triple<String, String, Double>>()
        val fixedPairs = listOf(
            Triple("नमस्ते", "नमस्ते", 2.0),
            Triple("शब", "सब", 2.0),
            Triple("षब", "सब", 2.0),
            Triple("नमसते", "नमस्ते", 2.0),
            Triple("नमते", "नमस्ते", 2.0),
            Triple("गर्यो", "गर्\u200Dयो", 2.0),
            Triple("कम्प्युटर", "कम्पुटर", 2.0),
            Triple("विध्यालय", "विद्यालय", 2.0),
            Triple("सम्बन्ध", "संबन्ध", 2.0),
            Triple("अंक", "अङ्क", 2.0),
            Triple("अन्त", "अंत", 2.0),
            Triple("ज्ञान", "ग्यान", 2.0),
            Triple("क्षमा", "छमा", 2.0),
            Triple("ऋषि", "रिषि", 2.0),
            Triple("बिकास", "विकास", 2.0),
            Triple("नेपाल", "नेपला", 1.5),
            Triple("नेपाल", "नेपला", 0.5),
            Triple("", "", 1.0),
            Triple("", "क", 1.0),
            Triple("क", "", 0.5),
            Triple("काठमाडौँ", "काठमाण्डौ", 2.0),
            Triple("तपाईं", "तपाई", 1.0),
        )
        editPairs.addAll(fixedPairs)
        val sampleWords = tsvWords.filter { it.length in 2..10 }.shuffled(rng).take(600)
        val caps = doubleArrayOf(0.5, 1.0, 1.5, 2.0, 3.0)
        for ((i, word) in sampleWords.withIndex()) {
            val mutated = mutateDevanagari(word, rng)
            editPairs.add(Triple(mutated, word, caps[i % caps.size]))
            if (i % 2 == 0) {
                editPairs.add(Triple(word, mutated, caps[(i + 1) % caps.size]))
            }
        }
        for ((a, b, cap) in editPairs) {
            val d = ac.editCost(a, b, cap)
            w.emit("EDIT_COST", "${esc(a)}\t${esc(b)}\t${fmtD(cap)}\t${fmtD(d)}")
        }

        // isValidWord, standardSpelling, spellingConfidence
        val validPool = (
            buildMorphWordPool(tsvWords, rng).take(1200) +
                aliasInputs.shuffled(rng).take(200) +
                sampleWords.take(400).map { mutateDevanagari(it, rng) }
            ).distinct()
        for ((idx, word) in validPool.withIndex()) {
            val useOv = (idx % 4 == 0)
            val ov = if (useOv) overlay else null
            val valid = ac.isValidWord(word, ov)
            val std = ac.standardSpelling(word, ov)
            val conf = ac.spellingConfidence(word, ov)
            w.emit(
                "AC_VALID",
                "${esc(word)}\t${if (useOv) "1" else "0"}\t$valid\t${esc(std ?: "<NONE>")}\t${conf.name}",
            )
        }

        // corrections
        val corrInputs = (
            listOf(
                "नमते", "नमसते", "नेपला", "काठमान्डु", "विध्यालय", "सरकर", "मानिश", "किताव",
                "अक्षरकीबोर्ड", "अक्षरकीबोड", "सम्बन्ध", "संबन्ध", "घरहरु", "नेपाल", "१२३",
                "hello", "", "क", "असफल", "बदनाम", "पचास", "बजेट", "गर्\u200Dयो", "गर्यो",
                "तपाईं", "तपाई", "अत्यन्त", "अत्यंत", "कम्प्युटर", "कम्पुटर",
            ) +
                aliasInputs.shuffled(rng).take(150) +
                sampleWords.take(450).map { mutateDevanagari(it, rng) } +
                sampleWords.take(150)
            ).distinct()
        for ((idx, word) in corrInputs.withIndex()) {
            val useOv = (idx % 4 == 0)
            val allowOff = (idx % 7 == 0)
            val maxCand = if (idx % 3 == 0) 3 else 5
            val ov = if (useOv) overlay else null
            val res = ac.corrections(
                typed = word,
                maxCandidates = maxCand,
                allowPossiblyOffensive = allowOff,
                overlay = ov,
            )
            val encoded = res.joinToString(";") { c ->
                "${esc(c.word)}:${fmtD(c.cost)}:${fmtD(c.confidence)}:${c.frequency}:${c.isPersonal}:${c.isRecorded}"
            }
            w.emit(
                "AC_CORR",
                listOf(
                    esc(word),
                    maxCand.toString(),
                    if (allowOff) "1" else "0",
                    if (useOv) "1" else "0",
                    encoded,
                ).joinToString("\t"),
            )
        }

        // suggest (with and without LM, opt-in, overlay, context, properNoun)
        val prevWords = listOf(null, "मेरो", "नेपाल", "आज", "तपाईं", "म", "सरकार", "पाँच", "गरेको", "घर")
        val prevPrevs = listOf(null, "यो", "हाम्रो", "नेपाल", "आज")
        for ((idx, word) in corrInputs.take(700).withIndex()) {
            val prev = prevWords[idx % prevWords.size]
            val prevPrev = if (prev != null && idx % 3 == 0) prevPrevs[idx % prevPrevs.size] else null
            val optIn = (idx % 2 == 0)
            val useLm = (idx % 3 != 0)
            val useOv = (idx % 4 == 0)
            val allowOff = (idx % 9 == 0)
            val proper = (idx % 11 == 0)
            val maxCand = if (idx % 5 == 0) 3 else 5
            val threshold = if (idx % 6 == 0) 0.72 else NepaliAutocorrectEngine.DEFAULT_AUTO_COMMIT_THRESHOLD
            val res = ac.suggest(
                typed = word,
                previousWord = prev,
                maxCandidates = maxCand,
                conservativeAutocorrectOptIn = optIn,
                autoCommitThreshold = threshold,
                allowPossiblyOffensive = allowOff,
                overlay = if (useOv) overlay else null,
                isLikelyProperNoun = proper,
                previousPreviousWord = prevPrev,
                languageModel = if (useLm) typingLm else null,
            )
            w.emit(
                "AC_SUG",
                listOf(
                    esc(word),
                    esc(prev ?: "<NONE>"),
                    esc(prevPrev ?: "<NONE>"),
                    maxCand.toString(),
                    if (optIn) "1" else "0",
                    fmtD(threshold),
                    if (allowOff) "1" else "0",
                    if (useOv) "1" else "0",
                    if (proper) "1" else "0",
                    if (useLm) "1" else "0",
                    fmtCandidates(res),
                ).joinToString("\t"),
            )
        }
    }

    private fun emitPredictor(
        w: DualWriter,
        lexicon: NepaliCoreLexicon,
        overlay: UserLexiconOverlay,
        typingLm: NepaliTypingLanguageModel,
        tsvWords: List<String>,
        rng: Random,
    ) {
        val pred = NepaliWordPredictor(lexicon)
        val prevWords = listOf(
            null, "मेरो", "नेपाल", "आज", "तपाईं", "म", "सरकार", "पाँच", "१०", "पचास",
            "गरेको", "गर्दै", "खाएर", "बस्न", "धन्यवाद", "नमस्ते", "यो", "अज्ञातशब्द",
        )
        val prevPrevs = listOf(null, "यो", "मेरो", "नेपाल", "हाम्रो", "आज", "तिमी")

        val prefixes = LinkedHashSet<String>(
            listOf(
                "", " ", "न", "ने", "नेप", "नेपाल", "क", "का", "काठ", "ग", "गर", "गर्",
                "म", "मे", "मेरो", "स", "सर", "प्र", "वि", "अक्ष", "धन्य", "नम", "बद",
                "रुप", "बज", "वट", "जन", "hello", "addr", "१२", "क".repeat(25),
            ),
        )
        for (word in tsvWords.shuffled(rng).take(400)) {
            if (word.length >= 2) prefixes.add(word.substring(0, rng.nextInt(1, minOf(word.length, 5) + 1)))
        }
        val prefList = prefixes.toList()
        for ((idx, pref) in prefList.withIndex()) {
            val prev = prevWords[idx % prevWords.size]
            val prevPrev = if (prev != null && idx % 3 == 0) prevPrevs[idx % prevPrevs.size] else null
            val useOv = (idx % 3 == 0)
            val allowOff = (idx % 8 == 0)
            val useLm = (idx % 2 == 0)
            val maxCand = when (idx % 4) {
                0 -> 5
                1 -> 3
                2 -> 8
                else -> 1
            }
            val res = pred.predictCompletions(
                devanagariPrefix = pref,
                previousNepaliWord = prev,
                maxCandidates = maxCand,
                overlay = if (useOv) overlay else null,
                allowPossiblyOffensive = allowOff,
                previousPreviousNepaliWord = prevPrev,
                languageModel = if (useLm) typingLm else null,
            )
            w.emit(
                "PRED_COMP",
                listOf(
                    esc(pref),
                    esc(prev ?: "<NONE>"),
                    esc(prevPrev ?: "<NONE>"),
                    maxCand.toString(),
                    if (useOv) "1" else "0",
                    if (allowOff) "1" else "0",
                    if (useLm) "1" else "0",
                    fmtCandidates(res),
                ).joinToString("\t"),
            )
        }

        val nextPrevPool = LinkedHashSet<String>(
            listOf(
                "", " ", "मेरो", "नेपाल", "नेपालको", "आज", "तपाईं", "म", "हामी", "उनी",
                "सरकार", "सरकारले", "यो", "त्यो", "एक", "दुई", "पाँच", "१०", "२०८२", "पचास",
                "सय", "हजार", "गरेको", "गर्दै", "खाएर", "बस्न", "पढ्दै", "हिँडेको", "गएर",
                "काठमाडौँ", "विद्यालय", "नमस्ते", "धन्यवाद", "प्रधानमन्त्री", "संयुक्त",
                "अक्षरकीबोर्ड", "बकवास", "अज्ञातशब्द", "hello", "100", "25",
            ),
        )
        nextPrevPool.addAll(tsvWords.shuffled(rng).take(750))
        val nextList = nextPrevPool.toList()
        for ((idx, prev) in nextList.withIndex()) {
            val prevPrev = if (idx % 3 == 0) prevPrevs[idx % prevPrevs.size] else null
            val useOv = (idx % 4 == 0)
            val allowOff = (idx % 9 == 0)
            val useLm = (idx % 2 == 0)
            val maxCand = if (idx % 5 == 0) 8 else 5
            val res = pred.predictNextWords(
                previousNepaliWord = prev,
                maxCandidates = maxCand,
                overlay = if (useOv) overlay else null,
                allowPossiblyOffensive = allowOff,
                previousPreviousNepaliWord = prevPrev,
                languageModel = if (useLm) typingLm else null,
            )
            w.emit(
                "PRED_NEXT",
                listOf(
                    esc(prev),
                    esc(prevPrev ?: "<NONE>"),
                    maxCand.toString(),
                    if (useOv) "1" else "0",
                    if (allowOff) "1" else "0",
                    if (useLm) "1" else "0",
                    fmtCandidates(res),
                ).joinToString("\t"),
            )
        }
    }

    private fun emitContext(
        w: DualWriter,
        lexicon: NepaliCoreLexicon,
        tsvWords: List<String>,
        rng: Random,
    ) {
        val pwkPool = LinkedHashSet<String>(
            listOf(
                "", " ", "म", "तिमी", "तपाईं", "ऊ", "हामी", "उनी", "यो", "त्यो", "मेरो", "हाम्रो",
                "एक", "दुई", "पाँच", "पचास", "सय", "१२३", "123", "२०८२", "३.१४",
                "को", "ले", "मा", "लाई", "बाट", "सँग", "देखि", "र", "तर", "पनि", "नै", "कि",
                "गर्छ", "गयो", "गर्नु", "गरेको", "गर्दै", "खाएर", "छ", "थियो", "हुनु",
                "राम्रो", "ठूलो", "सानो", "नयाँ", "घर", "मानिस", "नेपाल", "काठमाडौँ",
                "घरको", "घरमा", "मानिसहरू", "hello", "।", "?", "अज्ञातशब्द",
            ),
        )
        pwkPool.addAll(tsvWords.shuffled(rng).take(900))
        val pwkList = pwkPool.toList()
        for (word in pwkList) {
            val kind = PreviousWordKinds.of(word, lexicon)
            val isNum = PreviousWordKinds.isNumber(word)
            val tok = PreviousWordKinds.contextToken(word)
            w.emit("PWK", "${esc(word)}\t${kind.name}\t$isNum\t${esc(tok ?: "<NONE>")}")
        }

        // AKCC hashes
        for (i in 0 until 400) {
            val a = pwkList[i % pwkList.size]
            val b = pwkList[(i * 7 + 3) % pwkList.size]
            val h1 = RomanContextClassTable.hashOf(a)
            val h2 = RomanContextClassTable.hashOfPair(a, b)
            w.emit("AKCC_HASH", "${esc(a)}\t${esc(b)}\t$h1\t$h2")
        }

        // Build deterministic AKCC tables (single and pair), write bytes, reload, query
        val kindsCount = PreviousWordKind.entries.size
        val singleWords = listOf(
            "घर", "मन", "राम्रो", "बजे", "रुपैयाँ", "जना", "वटा", "वर्ष", "दिन", "महिना",
            "काम", "नेपाल", "मानिस", "गर्छ", "छ", "छु", "छन्", "थियो", "हुन्छ", "पर्छ",
            "किताब", "पानी", "खाना", "देश", "सरकार", "स्कुल", "काठमाडौँ", "नमस्ते", "गर्\u200Dयो",
        )
        val singleRows = LinkedHashMap<String, DoubleArray>()
        for ((wi, word) in singleWords.withIndex()) {
            singleRows[word] = DoubleArray(kindsCount) { k ->
                // Values spanning negative, zero, positive, half-step boundaries (.5/16 = 0.03125), clamps
                val raw = ((wi * 13 + k * 7) % 41 - 20) * 0.25 + if ((wi + k) % 5 == 0) 0.03125 else 0.0
                if (wi == 0 && k == 0) 12.0 else if (wi == 1 && k == 1) -12.0 else raw
            }
        }
        val singleBytes = RomanContextClassTable.write(singleRows)
        val singleTable = RomanContextClassTable.load(singleBytes)

        val pairRows = LinkedHashMap<Pair<String, String>, Double>()
        val pairSpecs = listOf(
            ("मेरो" to "घर") to 2.5,
            ("मेरो" to "नाम") to 3.125,
            ("मेरो" to "देश") to -1.25,
            ("नेपाल" to "सरकार") to 4.0,
            ("नेपाल" to "राष्ट्र") to 1.75,
            ("<num>" to "बजे") to 3.5,
            ("<num>" to "रुपैयाँ") to 2.875,
            ("<num>" to "जना") to 2.25,
            ("म" to "छु") to 2.0,
            ("म" to "गर्छु") to 1.5,
            ("आज" to "दिन") to 0.5,
            ("राम्रो" to "मानिस") to -0.53125,
            ("हाम्रो" to "नेपाल") to 9.5,
            ("तिमी" to "घर") to -9.5,
        )
        for ((p, v) in pairSpecs) pairRows[p] = v
        val pairBytes = RomanContextClassTable.writePairs(pairRows)
        val pairTable = RomanContextClassTable.load(pairBytes)

        w.emit("AKCC_TBL", "SINGLE_BYTES\t${toHex(singleBytes)}")
        w.emit("AKCC_TBL", "PAIR_BYTES\t${toHex(pairBytes)}")

        val queryWords = singleWords + listOf("अज्ञात", "गर्यो", "घर\u200D", "", "१२३")
        for (word in queryWords) {
            val prefs = PreviousWordKind.entries.joinToString(",") { k ->
                fmtD(singleTable.preference(word, k))
            }
            w.emit("AKCC_TBL", "SINGLE_Q\t${esc(word)}\t$prefs")
        }
        val pairQueries = pairSpecs.map { it.first } + listOf(
            "१०" to "बजे",
            "पाँच" to "रुपैयाँ",
            "मेरो" to "अज्ञात",
            "अज्ञात" to "घर",
            "" to "घर",
        )
        for ((prev, word) in pairQueries) {
            w.emit("AKCC_TBL", "PAIR_Q\t${esc(prev)}\t${esc(word)}\t${fmtD(pairTable.pairPreference(prev, word))}")
        }

        // RomanContextRule apply + shiftOf
        val configs = listOf(
            RomanContextConfig.DEFAULT,
            RomanContextConfig(
                weight = 0.45,
                cap = 2.0,
                numberFollowerBoost = 0.8,
                pairWeight = 0.6,
                pairCap = 2.5,
            ),
            RomanContextConfig(
                weight = 0.3,
                cap = 1.5,
                kinds = setOf(PreviousWordKind.NUMBER, PreviousWordKind.MARKED, PreviousWordKind.VERB),
                numberFollowerBoost = 0.5,
                pairWeight = 0.0,
                pairCap = 1.0,
            ),
        )
        val rulePrevs = listOf(
            null, "", "मेरो", "म", "नेपाल", "१०", "पाँच", "पचास", "आज", "राम्रो", "गरेको", "अज्ञात",
        )
        val candSets = listOf(
            linkedMapOf("घर" to 1.0, "मन" to 0.9, "नाम" to 0.8, "अज्ञात" to 0.5),
            linkedMapOf("बजे" to 0.5, "रुपैयाँ" to 0.6, "जना" to 0.4, "घर" to 1.1, "वटा" to 0.3),
            linkedMapOf("छु" to 0.8, "छ" to 0.9, "छन्" to 0.7, "गर्छु" to 0.6),
            linkedMapOf("सरकार" to 1.2, "राष्ट्र" to 0.9, "देश" to 1.0, "मानिस" to 0.7),
            linkedMapOf("नेपाल" to 0.5),
        )
        for ((ci, cfg) in configs.withIndex()) {
            val rule = RomanContextRule(singleTable, cfg, pairTable)
            for ((pi, prev) in rulePrevs.withIndex()) {
                val base = candSets[(ci + pi) % candSets.size]
                val scores = LinkedHashMap(base)
                rule.apply(scores, prev, lexicon)
                val shifts = if (prev != null) {
                    base.keys.joinToString(",") { "${esc(it)}:${fmtD(rule.shiftOf(it, prev, lexicon))}" }
                } else {
                    ""
                }
                w.emit(
                    "CTX_RULE",
                    listOf(
                        ci.toString(),
                        esc(prev ?: "<NONE>"),
                        fmtScoreMap(base),
                        fmtScoreMap(scores),
                        shifts,
                    ).joinToString("\t"),
                )
            }
        }
    }

    @Test
    fun benchmarkIntelligenceIfEnabled() {
        val enabled = propOrEnv("akshar.rustparity.intelligence.bench", "AKSHAR_RUSTPARITY_INTELLIGENCE_BENCH")
        if (enabled != "true") return

        val repoRoot = findRepoRoot()
        val dictDir = repoRoot.resolve("app/src/main/assets/ime/dict")
        val lmFile = repoRoot.resolve("app/src/main/assets/ime/lm/ne_NP/open-sa/ne-open-sa-3g-p1e-6g.aklm")

        val akd = AksharBinaryLexicon.fromBytes(
            dictDir.resolve("ne_NP/akshar_ne_v1.akd").readBytes(),
            verifyChecksum = true,
        )
        akd.warmUpIndexes()
        val lexicon = AksharDictionaryLoader.attachAliases(
            NepaliCoreLexicon.default().withBinaryIndex(akd),
            dictDir.resolve("ne_NP/akshar_ne_aliases_v1.tsv").readText(Charsets.UTF_8),
            dictDir.resolve("ne_NP/akshar_ne_roman_v1.tsv").readText(Charsets.UTF_8),
        )
        lexicon.warmUpIndexes()
        val lm = AksharNgramLanguageModel.load(lmFile.readBytes())
        val typingLm = NepaliTypingLanguageModel(lm)
        val ac = NepaliAutocorrectEngine(lexicon)
        val pred = NepaliWordPredictor(lexicon)
        val overlay = buildSharedOverlay()

        val morphWords = arrayOf(
            "नमस्ते", "घरहरूको", "विद्यार्थीहरूले", "गरिरहेका", "गर्नुपर्छ", "काठमाडौँबाट",
            "नेपालीहरूमा", "आउनुहोस्", "पढ्दै", "नगरेको", "अक्षरकीबोर्डमा", "अज्ञातशब्दहरू",
        )
        val romWords = arrayOf(
            "gharharuko", "nepalko", "kathmandubata", "garchhu", "garnuhos",
            "manisharule", "padhdai", "aayeko", "messiko", "sitaulale",
        )
        val acWords = arrayOf(
            "नमते", "नेपला", "काठमान्डु", "विध्यालय", "सरकर", "मानिश", "कम्पुटर", "सम्बन्ध",
            "नमस्ते", "घरहरु",
        )
        val prefixes = arrayOf("न", "ने", "नेप", "क", "का", "ग", "म", "स", "प्र", "वि")
        val prevWords = arrayOf("मेरो", "नेपाल", "आज", "तपाईं", "पाँच", "गरेको", "सरकार", "म")

        // Warm caches once before timing
        for (w in morphWords) NepaliMorphology.recognise(w, lexicon, overlay)
        for (w in acWords) ac.suggest(w, "मेरो", 5, true, overlay = overlay, languageModel = typingLm)

        var sink = 0L
        fun measureUs(warmup: Int, iters: Int, block: () -> Unit): Double {
            repeat(warmup) { block() }
            val t0 = System.nanoTime()
            repeat(iters) { block() }
            val elapsedNs = System.nanoTime() - t0
            return (elapsedNs.toDouble() / iters.toDouble()) / 1000.0
        }

        val morphCachedUs = measureUs(500, 10_000) {
            for (w in morphWords) sink += NepaliMorphology.recognise(w, lexicon, null).weight
        } / morphWords.size
        val morphUncachedUs = measureUs(100, 1_000) {
            for (w in morphWords) sink += NepaliMorphology.analyze(w, lexicon, null)?.morphs?.size ?: 0
        } / morphWords.size
        val verbFormUs = measureUs(500, 5_000) {
            for (w in morphWords) sink += if (NepaliVerbForms.isFinite(w, lexicon)) 1 else 0
        } / morphWords.size
        val meRomUs = measureUs(200, 2_000) {
            for (r in romWords) sink += NepaliMorphologyEngine.decomposeRomanizedInflection(r, lexicon, overlay).size
        } / romWords.size
        val acEditCostUs = measureUs(2_000, 20_000) {
            for (w in acWords) sink += ac.editCost(w, "नमस्ते", 2.0).toRawBits()
        } / acWords.size
        val acCorrUs = measureUs(50, 500) {
            for (w in acWords) sink += ac.corrections(w, 5, false, overlay).size
        } / acWords.size
        val acSugLmUs = measureUs(50, 500) {
            for (w in acWords) {
                sink += ac.suggest(w, "मेरो", 5, true, overlay = overlay, languageModel = typingLm).size
            }
        } / acWords.size
        val predCompUs = measureUs(200, 2_000) {
            for (p in prefixes) {
                sink += pred.predictCompletions(p, "मेरो", 5, overlay, false, null, typingLm).size
            }
        } / prefixes.size
        val predNextLmUs = measureUs(200, 2_000) {
            for (p in prevWords) {
                sink += pred.predictNextWords(p, 5, overlay, false, null, typingLm).size
            }
        } / prevWords.size
        val ovLookupUs = measureUs(2_000, 20_000) {
            for (w in morphWords) sink += overlay.personalWord(w)?.frequency ?: 0
        } / morphWords.size
        val sensUs = measureUs(2_000, 20_000) {
            for (w in romWords) sink += if (SensitiveTokenFilter.isLearnable(w)) 1 else 0
        } / romWords.size

        fun fmt(v: Double): String = String.format(Locale.US, "%.3f", v)
        println("\n=== Kotlin JVM Intelligence Timings (HotSpot C2, Pi 5 aarch64, sink=$sink) ===")
        println("morph_recognise_cached_us   = ${fmt(morphCachedUs)} us")
        println("morph_analyze_uncached_us   = ${fmt(morphUncachedUs)} us")
        println("verb_forms_is_finite_us     = ${fmt(verbFormUs)} us")
        println("me_decompose_romanized_us   = ${fmt(meRomUs)} us")
        println("ac_edit_cost_us             = ${fmt(acEditCostUs)} us")
        println("ac_corrections_us           = ${fmt(acCorrUs)} us")
        println("ac_suggest_with_lm_us       = ${fmt(acSugLmUs)} us")
        println("pred_completions_us         = ${fmt(predCompUs)} us")
        println("pred_next_words_with_lm_us  = ${fmt(predNextLmUs)} us")
        println("overlay_personal_word_us    = ${fmt(ovLookupUs)} us")
        println("sensitive_is_learnable_us   = ${fmt(sensUs)} us")
    }

    private fun buildMorphWordPool(tsvWords: List<String>, rng: Random): List<String> {
        val out = LinkedHashSet<String>(
            listOf(
                "", " ", "क", "म", "हो", "छ", "छु", "छन्", "छैन", "छैनन्", "थियो", "थिए",
                "घर", "घरको", "घरमा", "घरले", "घरलाई", "घरबाट", "घरहरू", "घरहरूको", "घरहरूमा",
                "घरहरु", "घरहरुको", "घरनै", "घरै", "घरसम्म", "घरतिर", "घरभित्र", "घरबाहिर",
                "मानिस", "मानिसहरू", "मानिसहरूले", "विद्यार्थी", "विद्यार्थीहरूको",
                "नेपाल", "नेपालको", "नेपालमा", "नेपाली", "नेपालीहरू", "काठमाडौँ", "काठमाडौँबाट",
                "राम्रो", "राम्रा", "राम्री", "केटो", "केटा", "केटी", "केटाहरू",
                "गर्नु", "गर्छ", "गर्छु", "गर्छन्", "गर्छौं", "गर्छौँ", "गरे", "गर्यो", "गर्\u200Dयो",
                "गरेको", "गरेका", "गरेकी", "गरेकाहरूले", "गर्दै", "गर्दैछ", "गरेर", "गर्न", "गर्नुहोस्",
                "नगर्नु", "नगरेको", "नगर्नुहोस्", "गरिन्छ", "गरियो", "गराउनु", "गरायो",
                "जानु", "जान्छ", "गयो", "गए", "गइन", "गएका", "जाँदै", "नजानु", "जानुहोस्",
                "हुनु", "हुन्छ", "भयो", "भए", "भएको", "भएर", "हुँदै", "नहुनु", "हुनुहोस्",
                "आउनु", "आउँछ", "आयो", "आएका", "आउनुहोस्", "खानु", "खान्छ", "खायो", "खाएर",
                "दिनु", "दिन्छ", "दियो", "लिनु", "लिन्छ", "लियो", "दौडनु", "दौडन्छ", "फर्कनु", "फर्कन्छ",
                "उनीको", "उनको", "मेरो", "तिम्रो", "हाम्रो", "उसको", "यसको", "त्यसको",
                "अक्षरकीबोर्ड", "अक्षरकीबोर्डको", "अक्षरकीबोर्डहरूमा", "मेस्सीपुरको", "बकवास", "बकवासको",
                "राष्ट्रवाद", "महाविहार", "असफलता", "पचास", "१२३", "१०औँ", "पहिलो", "दोस्रो",
                "hello", "nepal123", "क\u200Dख", "गर्\u200Cयो", "अ".repeat(45),
            ),
        )
        val sampled = tsvWords.shuffled(rng).take(2800)
        out.addAll(sampled)
        val suffixes = listOf("को", "मा", "ले", "लाई", "बाट", "हरू", "हरूको", "हरु", "हरूमा", "सँग", "मै", "नै")
        for (base in sampled.take(900)) {
            out.add(base + suffixes[rng.nextInt(suffixes.size)])
        }
        for (base in sampled.take(400)) {
            out.add(mutateDevanagari(base, rng))
        }
        return out.toList()
    }

    private fun mutateDevanagari(word: String, rng: Random): String {
        if (word.isEmpty()) return word
        val chars = word.toCharArray()
        val pos = rng.nextInt(chars.size)
        return when (rng.nextInt(5)) {
            0 -> word.substring(0, pos) + word.substring(pos + 1)
            1 -> {
                val replacements = "सशषबवतदटडनणकखगघपफमयरलहिीुूेैोौं्"
                chars[pos] = replacements[rng.nextInt(replacements.length)]
                String(chars)
            }
            2 -> {
                if (chars.size >= 2) {
                    val i = rng.nextInt(chars.size - 1)
                    val tmp = chars[i]
                    chars[i] = chars[i + 1]
                    chars[i + 1] = tmp
                    String(chars)
                } else {
                    word + "क"
                }
            }
            3 -> word.substring(0, pos) + "्" + word.substring(pos)
            else -> word.substring(0, pos) + "ा" + word.substring(pos)
        }
    }

    private fun fmtRecognition(rec: WordRecognition): String {
        val tiers = listOf(
            LexiconFeature.TRANSLITERATION,
            LexiconFeature.WORD_COMPLETION,
            LexiconFeature.AUTOCORRECTION,
            LexiconFeature.NEXT_WORD_PREDICTION,
        ).joinToString(",") { f -> rec.eligibility(f, false)?.use?.name ?: "-" }
        return listOf(
            esc(rec.word),
            if (rec.isListed) "1" else "0",
            if (rec.isPersonal) "1" else "0",
            if (rec.isForm) "1" else "0",
            if (rec.isWeakForm) "1" else "0",
            rec.flags.toString(),
            rec.weight.toString(),
            esc(rec.root ?: "<NONE>"),
            rec.tier?.name ?: "<NONE>",
            fmtAnalysis(rec.analysis),
            fmtAnalysis(rec.weakAnalysis),
            tiers,
        ).joinToString("|")
    }

    private fun fmtAnalysis(a: MorphAnalysis?): String {
        if (a == null) return "<NONE>"
        val morphs = a.morphs.joinToString(",") { "${esc(it.surface)}/${it.tag.name}" }
        val verb = a.verb?.let {
            "${it.tense.name}:${it.person.name}:${it.finiteness.name}:" +
                "${it.isNegative}:${it.isImperative}:${it.isFeminine}"
        } ?: "-"
        val part = a.participle?.let {
            "${it.tense.name}:${it.person.name}:${it.finiteness.name}:" +
                "${it.isNegative}:${it.isImperative}:${it.isFeminine}"
        } ?: "-"
        return "${esc(a.root)}@${a.rootClass.name}@${a.spelling.name}@${fmtD(a.confidence)}@$morphs@$verb@$part"
    }

    private fun fmtCandidates(list: List<TransliterationCandidate>): String =
        list.joinToString(";") { c ->
            "${esc(c.text)}:${fmtD(c.confidence)}:${c.isAutoCommit}:${c.isVerbatim}"
        }

    private fun fmtChoice(c: UserLexiconOverlay.RomanizedChoice?): String {
        if (c == null) return "<NONE>"
        return "${esc(c.targetWord)}:${c.isVerbatim}:${c.evidence}:${c.lead}:${fmtD(c.strength)}"
    }

    private fun fmtScoreMap(m: Map<String, Double>): String =
        m.entries.joinToString(",") { "${esc(it.key)}:${fmtD(it.value)}" }

    private fun fmtD(v: Double): String = when {
        v.isNaN() -> "NaN"
        v == Double.POSITIVE_INFINITY -> "Inf"
        v == Double.NEGATIVE_INFINITY -> "-Inf"
        else -> java.lang.Double.toString(if (v == 0.0) 0.0 else v)
    }

    private fun toHex(bytes: ByteArray): String {
        val sb = StringBuilder(bytes.size * 2)
        val hex = "0123456789abcdef"
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            sb.append(hex[v ushr 4])
            sb.append(hex[v and 0xF])
        }
        return sb.toString()
    }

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
                '@' -> sb.append("\\a")
                '/' -> sb.append("\\f")
                else -> sb.append(c)
            }
        }
        return sb.toString()
    }

    private fun loadTsvWords(file: File): List<String> =
        file.useLines(Charsets.UTF_8) { lines ->
            lines.drop(1).mapNotNull { line ->
                val tab = line.indexOf('\t')
                if (tab > 0) line.substring(0, tab) else null
            }.toList()
        }

    private fun loadAliasInputs(file: File): List<String> =
        file.useLines(Charsets.UTF_8) { lines ->
            lines.filter { it.isNotEmpty() && !it.startsWith("#") }.mapNotNull { line ->
                val tab = line.indexOf('\t')
                if (tab > 0) line.substring(0, tab) else null
            }.toList()
        }

    private fun loadRomanKeys(file: File): List<String> =
        file.useLines(Charsets.UTF_8) { lines ->
            lines.drop(1).mapNotNull { line ->
                val tab = line.indexOf('\t')
                if (tab > 0) line.substring(0, tab) else null
            }.toList()
        }

    private fun findRepoRoot(): File =
        generateSequence(File("").absoluteFile) { it.parentFile }
            .first { File(it, "settings.gradle.kts").isFile }

    private fun propOrEnv(prop: String, env: String): String =
        (System.getProperty(prop) ?: System.getenv(env))?.trim().orEmpty()
}
