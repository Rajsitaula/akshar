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

package dev.patrickgold.florisboard.ime.text.gestures

import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import org.akshar.linguistics.AksharDictionaryLoader
import org.akshar.linguistics.CandidateUse
import org.akshar.linguistics.EnglishWordEngine
import org.akshar.linguistics.LexiconEligibilityPolicy
import org.akshar.linguistics.LexiconFeature
import org.akshar.linguistics.NepaliCoreLexicon
import org.akshar.linguistics.RomanizedNepaliTransliterator
import org.akshar.linguistics.TransliterationEnhancementConfig
import java.io.File
import kotlin.math.hypot
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * End-to-end pure-JVM regression suite for Romanized Nepali and English glide typing.
 *
 * Builds synthetic swipe gestures directly from the real QWERTY key-centre coordinates of
 * `nepali_romanized.json` (plus Devanagari digit row and punctuation to verify letter-only
 * filtering), runs them through [GlideGestureMatcher] and [AksharSwipeTypingPolicy] backed by
 * the real bundled `akshar_ne_v1.akd` and `akshar_en_v1.tsv` dictionaries, and asserts
 * path-to-text decoding and Roman-to-Devanagari transliteration separately via
 * [GlideEvaluationTrace].
 */
class RomanizedNepaliGlideRegressionTest {

    private companion object {
        private const val KEYBOARD_WIDTH = 1080.0f
        private const val ROW_HEIGHT = 140.0f
        private const val KEY_MARGIN_H = 8.0f
        private const val KEY_MARGIN_V = 10.0f

        private val appDir: File by lazy {
            listOf(File("."), File("app")).firstOrNull {
                File(it, "src/main/assets/ime/dict/ne_NP/akshar_ne_v1.akd").isFile
            } ?: error("Could not locate app directory from ${File(".").absolutePath}")
        }

        private val lexicon: NepaliCoreLexicon by lazy {
            val akdBytes = File(appDir, "src/main/assets/ime/dict/ne_NP/akshar_ne_v1.akd").readBytes()
            AksharDictionaryLoader.loadNepaliBinaryLexicon(
                bytes = akdBytes,
                base = NepaliCoreLexicon.default(),
                verifyChecksum = true,
            )
        }

        private val englishEngine: EnglishWordEngine by lazy {
            val enTsv = File(appDir, "src/main/assets/ime/dict/en_US/akshar_en_v1.tsv").readText()
            EnglishWordEngine.fromTsv(enTsv)
        }

        private val transliterator: RomanizedNepaliTransliterator by lazy {
            RomanizedNepaliTransliterator(
                lexicon = lexicon,
                englishEngine = englishEngine,
                enhancementConfig = TransliterationEnhancementConfig.ARCHITECTURE_A,
            )
        }

        private val romanizedLayoutKeys: List<GlideKeyGeometry> by lazy {
            loadRomanizedQwertyLayoutWithNonLetterRows()
        }

        private val keysByChar: Map<Char, GlideKeyGeometry> by lazy {
            romanizedLayoutKeys
                .filter { it.code in 'a'.code..'z'.code }
                .associateBy { it.code.toChar() }
        }

        private val romanizedVocab: Map<String, Double> by lazy {
            AksharSwipeTypingPolicy.buildRomanizedGlideVocabulary(
                lexicon = lexicon,
                englishEngine = englishEngine,
            )
        }

        private val romanizedMatcher: GlideGestureMatcher by lazy {
            GlideGestureMatcher(
                keys = romanizedLayoutKeys,
                words = romanizedVocab.keys.toList(),
                frequencyProvider = { word -> romanizedVocab[word.lowercase()] ?: 0.05 },
            )
        }

        private val englishVocab: Map<String, Double> by lazy {
            val vocab = LinkedHashMap<String, Double>(24_000)
            for ((w, weight) in englishEngine.topWords(limit = 20_000)) {
                vocab[w] = weight
            }
            val dataJsonFile = File(appDir, "src/main/assets/ime/dict/data.json")
            if (dataJsonFile.isFile) {
                val serializer = MapSerializer(String.serializer(), Int.serializer())
                val rawMap = Json.decodeFromString(serializer, dataJsonFile.readText())
                for ((rawWord, rawFreq) in rawMap) {
                    val w = rawWord.trim().lowercase()
                    if (w.length !in 2..20 || !w.all { it in 'a'..'z' }) continue
                    val weight = (rawFreq / 255.0).coerceIn(0.05, 1.0)
                    val existing = vocab[w]
                    if (existing == null || weight > existing) {
                        vocab[w] = weight
                    }
                }
            }
            vocab
        }

        private val englishMatcher: GlideGestureMatcher by lazy {
            GlideGestureMatcher(
                keys = romanizedLayoutKeys,
                words = englishVocab.keys.toList(),
                frequencyProvider = { word -> englishVocab[word.lowercase()] ?: 0.05 },
            )
        }

        /**
         * Reads the real `nepali_romanized.json` character layout and lays out its 3 QWERTY rows
         * with the same row-offset geometry as `TextKeyboard.layout()`, plus a Devanagari numeric
         * row (`१..०`) and bottom-row punctuation keys to ensure the matcher filters non-letters.
         */
        private fun loadRomanizedQwertyLayoutWithNonLetterRows(): List<GlideKeyGeometry> {
            val layoutFile = File(
                appDir,
                "src/main/assets/ime/keyboard/org.florisboard.layouts/layouts/characters/nepali_romanized.json",
            )
            val json = layoutFile.readText()
            val lowerCodeRegex = Regex(""""lower"\s*:\s*\{\s*"code"\s*:\s*(\d+)""")
            val codes = lowerCodeRegex.findAll(json).map { it.groupValues[1].toInt() }.toList()
            assertEquals(26, codes.size, "Expected 26 lowercase Latin keys in nepali_romanized.json")

            val rowSpecs = listOf(
                Triple(codes.subList(0, 10), 0.0f, 1),
                Triple(codes.subList(10, 19), 0.5f, 2),
                Triple(codes.subList(19, 26), 1.5f, 3),
            )
            val keyW = KEYBOARD_WIDTH / 10.0f
            val visW = keyW - KEY_MARGIN_H
            val visH = ROW_HEIGHT - KEY_MARGIN_V
            val result = ArrayList<GlideKeyGeometry>(40)

            // Row 0: Devanagari numeric row (१..०) which must be ignored by letter-only matching.
            val devDigits = listOf(0x0967, 0x0968, 0x0969, 0x096A, 0x096B, 0x096C, 0x096D, 0x096E, 0x096F, 0x0966)
            for ((idx, digitCode) in devDigits.withIndex()) {
                val cx = (idx + 0.5f) * keyW
                val cy = 0.5f * ROW_HEIGHT
                result.add(GlideKeyGeometry(digitCode, cx, cy, visW, visH))
            }

            // Rows 1..3: Real QWERTY character keys from nepali_romanized.json.
            for ((rowCodes, xOffsetKeys, rowIndex) in rowSpecs) {
                val cy = (rowIndex + 0.5f) * ROW_HEIGHT
                for ((colIndex, code) in rowCodes.withIndex()) {
                    val cx = (xOffsetKeys + colIndex + 0.5f) * keyW
                    result.add(GlideKeyGeometry(code, cx, cy, visW, visH))
                }
            }

            // Row 4: Punctuation keys (comma and period) which must also be ignored.
            result.add(GlideKeyGeometry(','.code, 2.0f * keyW, 4.5f * ROW_HEIGHT, visW, visH))
            result.add(GlideKeyGeometry('.'.code, 8.0f * keyW, 4.5f * ROW_HEIGHT, visW, visH))
            return result
        }

        /**
         * Builds a synthetic finger swipe path across the real key centres of [word], using
         * quadratic Bezier interpolation, dense touch sampling, optional random jitter/arc,
         * and the classifier's move-distance filter plus final lift-off preservation.
         */
        private fun buildSyntheticGesture(
            word: String,
            matcher: GlideGestureMatcher,
            jitterPx: Float = 0.0f,
            curvePx: Float = 0.0f,
            endpointJitterPx: Float = 0.0f,
            seed: Int = 17,
        ): GlideGesturePath {
            val centers = word.lowercase().mapNotNull { ch -> keysByChar[ch] }
            assertTrue(centers.size >= 2, "Need at least 2 mapped keys for '$word'")

            val rng = Random(seed)
            val rawX = ArrayList<Float>(128)
            val rawY = ArrayList<Float>(128)

            fun randOffset(mag: Float): Float {
                if (mag <= 0.0f) return 0.0f
                return rng.nextDouble(-mag.toDouble(), mag.toDouble()).toFloat()
            }

            val endX = centers.last().centerX + randOffset(endpointJitterPx)
            val endY = centers.last().centerY + randOffset(endpointJitterPx)

            for (i in 0 until centers.size - 1) {
                val x0 = if (i == 0) centers[i].centerX + randOffset(endpointJitterPx) else centers[i].centerX
                val y0 = if (i == 0) centers[i].centerY + randOffset(endpointJitterPx) else centers[i].centerY
                val x1 = if (i == centers.size - 2) endX else centers[i + 1].centerX
                val y1 = if (i == centers.size - 2) endY else centers[i + 1].centerY

                var mx = (x0 + x1) / 2.0f
                var my = (y0 + y1) / 2.0f
                val dx = x1 - x0
                val dy = y1 - y0
                val segLen = hypot(dx.toDouble(), dy.toDouble()).toFloat()
                if (curvePx > 0.0f && segLen > 1.0f) {
                    val arc = randOffset(curvePx)
                    mx += (-dy / segLen) * arc
                    my += (dx / segLen) * arc
                }

                val steps = (segLen / 12.0f).toInt().coerceAtLeast(5)
                for (s in 0 until steps) {
                    val t = s.toFloat() / steps.toFloat()
                    val omt = 1.0f - t
                    var bx = omt * omt * x0 + 2.0f * omt * t * mx + t * t * x1
                    var by = omt * omt * y0 + 2.0f * omt * t * my + t * t * y1
                    if (!(i == 0 && s == 0) && jitterPx > 0.0f) {
                        bx += randOffset(jitterPx)
                        by += randOffset(jitterPx)
                    }
                    rawX.add(bx)
                    rawY.add(by)
                }
            }
            rawX.add(endX)
            rawY.add(endY)

            val path = GlideGesturePath()
            val minDistSq = (matcher.distanceThresholdPx * matcher.distanceThresholdPx).toFloat()
            for (i in rawX.indices) {
                path.addPointFiltered(rawX[i], rawY[i], minDistSq)
            }
            path.addFinalPointIfDistinct(rawX.last(), rawY.last())
            return path
        }

        private fun collapseConsecutiveRepeats(word: String): String {
            val sb = StringBuilder(word.length)
            for (c in word.lowercase()) {
                if (sb.isEmpty() || sb[sb.length - 1] != c) {
                    sb.append(c)
                }
            }
            return sb.toString()
        }
    }

    @Test
    fun `resampling preserves exact endpoints and corner key path ignores pass-through keys`() {
        // Non-letter rows (Devanagari digits and punctuation) must be filtered out of letterKeys.
        assertEquals(26, romanizedMatcher.letterKeys.size)
        assertTrue(romanizedMatcher.letterKeys.all { it.code in 'a'.code..'z'.code })

        // Exact arc-length resampling must hit exact start and end coordinates with zero drift.
        for (word in listOf("hami", "aja", "sajha", "ghar", "farkera", "kathmandu", "dhanyabad")) {
            val path = buildSyntheticGesture(word, romanizedMatcher)
            val resampled200 = path.resample(200)
            val resampled32 = path.resample(32)
            assertEquals(200, resampled200.pointCount)
            assertEquals(32, resampled32.pointCount)
            assertTrue(
                GlideGesturePath.distance(
                    resampled200.getLastX(), resampled200.getLastY(),
                    path.getLastX(), path.getLastY(),
                ) < 0.01f,
                "resample(200) drifted from end key for $word",
            )
            assertTrue(
                GlideGesturePath.distance(
                    resampled32.getLastX(), resampled32.getLastY(),
                    path.getLastX(), path.getLastY(),
                ) < 0.01f,
                "resample(32) drifted from end key for $word",
            )
        }

        // Corner key-path extraction must ignore straight pass-through keys (e.g. 's' on a->r in ghar).
        assertEquals("hami", romanizedMatcher.extractKeyPath(buildSyntheticGesture("hami", romanizedMatcher)))
        assertEquals("aja", romanizedMatcher.extractKeyPath(buildSyntheticGesture("aja", romanizedMatcher)))
        assertEquals("ghar", romanizedMatcher.extractKeyPath(buildSyntheticGesture("ghar", romanizedMatcher)))
        assertEquals("farkera", romanizedMatcher.extractKeyPath(buildSyntheticGesture("farkera", romanizedMatcher)))
    }

    @Test
    fun `reported Romanized Nepali swipe examples decode path and transliterate accurately`() {
        data class ExampleCase(
            val swipedWord: String,
            val allowedRomanTokens: Set<String>,
            val expectedNepali: String,
        )

        val examples = listOf(
            ExampleCase("hami", setOf("hami", "haami"), "हामी"),
            ExampleCase("aja", setOf("aja", "aaja"), "आज"),
            ExampleCase("sajha", setOf("sajha"), "साझा"),
            ExampleCase("ghar", setOf("ghar"), "घर"),
            ExampleCase("farkera", setOf("farkera"), "फर्केर"),
        )

        for (case in examples) {
            // Test both clean path and multiple realistic curved + jittered human paths.
            val configs = listOf(
                Triple(0.0f, 0.0f, 0.0f),
                Triple(6.0f, 10.0f, 8.0f),
                Triple(8.0f, 14.0f, 12.0f),
                Triple(10.0f, 16.0f, 14.0f),
            )
            for ((idx, cfg) in configs.withIndex()) {
                val (jitter, curve, endJitter) = cfg
                val gesture = buildSyntheticGesture(
                    word = case.swipedWord,
                    matcher = romanizedMatcher,
                    jitterPx = jitter,
                    curvePx = curve,
                    endpointJitterPx = endJitter,
                    seed = 100 + idx,
                )
                val trace = AksharSwipeTypingPolicy.evaluateGlideGesture(
                    matcher = romanizedMatcher,
                    gesture = gesture,
                    routingMode = GlideRoutingMode.ROMANIZED_NEPALI,
                    transliterator = transliterator,
                    englishEngine = englishEngine,
                    lexicon = lexicon,
                )

                // Stage 1 assertion: path-to-text Roman selection.
                assertTrue(trace.classifierHypotheses.isNotEmpty(), "Expected hypotheses for ${case.swipedWord}")
                val chosenRoman = assertNotNull(trace.chosenRomanToken, "Expected Roman token for ${case.swipedWord}")
                assertTrue(
                    chosenRoman.lowercase() in case.allowedRomanTokens,
                    "Swipe '${case.swipedWord}' (cfg=$idx) chose Roman '$chosenRoman', " +
                        "expected ${case.allowedRomanTokens}; hyps=${trace.classifierHypotheses.take(4)}",
                )

                // Stage 2 assertion: final Nepali output and independent transliteration parity.
                assertEquals(
                    case.expectedNepali,
                    trace.finalOutput,
                    "Swipe '${case.swipedWord}' (cfg=$idx) produced '${trace.finalOutput}' from '$chosenRoman'",
                )
                val directTranslit = transliterator.transliterate(
                    romanizedWord = chosenRoman,
                    englishEngine = englishEngine,
                ).firstOrNull()?.text
                assertEquals(
                    case.expectedNepali,
                    directTranslit,
                    "Direct transliteration of '$chosenRoman' must match '${case.expectedNepali}'",
                )
            }
        }

        // Specifically verify a ghar swipe curving near 's' on a->r still commits घर, never घस्र.
        val g = keysByChar.getValue('g')
        val h = keysByChar.getValue('h')
        val a = keysByChar.getValue('a')
        val s = keysByChar.getValue('s')
        val r = keysByChar.getValue('r')
        val curvedGhar = GlideGesturePath()
        val waypoints = listOf(
            g.centerX to g.centerY,
            h.centerX to h.centerY,
            a.centerX to a.centerY,
            s.centerX to (s.centerY - 12.0f),
            r.centerX to r.centerY,
        )
        val minDistSq = (romanizedMatcher.distanceThresholdPx * romanizedMatcher.distanceThresholdPx).toFloat()
        for (i in 0 until waypoints.size - 1) {
            val (x0, y0) = waypoints[i]
            val (x1, y1) = waypoints[i + 1]
            for (step in 0 until 8) {
                val t = step / 8.0f
                curvedGhar.addPointFiltered(x0 + (x1 - x0) * t, y0 + (y1 - y0) * t, minDistSq)
            }
        }
        curvedGhar.addFinalPointIfDistinct(r.centerX, r.centerY)
        val curvedTrace = AksharSwipeTypingPolicy.evaluateGlideGesture(
            matcher = romanizedMatcher,
            gesture = curvedGhar,
            routingMode = GlideRoutingMode.ROMANIZED_NEPALI,
            transliterator = transliterator,
            englishEngine = englishEngine,
            lexicon = lexicon,
        )
        assertEquals("ghar", curvedTrace.chosenRomanToken)
        assertEquals("घर", curvedTrace.finalOutput)
        assertNotEquals("घस्र", curvedTrace.finalOutput)
    }

    @Test
    fun `diverse lexicon consonant sequences aspirates and conjuncts swipe accurately`() {
        val cases = listOf(
            // kh
            "khana" to "खाना",
            "khabar" to "खबर",
            "khushi" to "खुसी",
            // gh
            "gham" to "घाम",
            "ghatana" to "घटना",
            "ghumna" to "घुम्न",
            // jh
            "jhagada" to "झगडा",
            "jhol" to "झोल",
            "samjhera" to "सम्झेर",
            // th
            "thulo" to "ठूलो",
            "thik" to "ठीक",
            "sathi" to "साथी",
            // dh
            "dhanyabad" to "धन्यवाद",
            "dherai" to "धेरै",
            "dhoka" to "ढोका",
            // ph and f
            "pharkera" to "फर्केर",
            "feri" to "फेरि",
            "ful" to "फूल",
            "farak" to "फरक",
            "faida" to "फाइदा",
            // ch and chh
            "chhaina" to "छैन",
            "chito" to "छिटो",
            "chiya" to "चिया",
            "manche" to "मान्छे",
            // sh
            "shanti" to "शान्ति",
            "shiksha" to "शिक्षा",
            "prakash" to "प्रकाश",
            // bh
            "bhayo" to "भयो",
            "bholi" to "भोलि",
            "bhasa" to "भाषा",
            "bhetera" to "भेटेर",
            // conjuncts and clusters
            "namaste" to "नमस्ते",
            "pradesh" to "प्रदेश",
            "prashna" to "प्रश्न",
            "swasthya" to "स्वास्थ्य",
            "vidyalaya" to "विद्यालय",
            "krishi" to "कृषि",
            "gyan" to "ज्ञान",
            "kshama" to "क्षमा",
            "sarkar" to "सरकार",
            "birsera" to "बिर्सेर",
        )

        for ((index, pair) in cases.withIndex()) {
            val (romanSwipe, expectedNepali) = pair
            val gesture = buildSyntheticGesture(
                word = romanSwipe,
                matcher = romanizedMatcher,
                jitterPx = 6.0f,
                curvePx = 10.0f,
                endpointJitterPx = 8.0f,
                seed = 500 + index,
            )
            val trace = AksharSwipeTypingPolicy.evaluateGlideGesture(
                matcher = romanizedMatcher,
                gesture = gesture,
                routingMode = GlideRoutingMode.ROMANIZED_NEPALI,
                transliterator = transliterator,
                englishEngine = englishEngine,
                lexicon = lexicon,
            )
            val chosen = assertNotNull(trace.chosenRomanToken, "Expected Roman token for '$romanSwipe'")
            assertEquals(
                collapseConsecutiveRepeats(romanSwipe),
                collapseConsecutiveRepeats(chosen),
                "Path-to-text mismatch for '$romanSwipe': got '$chosen', hyps=${trace.classifierHypotheses.take(4)}",
            )
            assertEquals(
                expectedNepali,
                trace.finalOutput,
                "Nepali output mismatch for '$romanSwipe' (Roman '$chosen'): got '${trace.finalOutput}'",
            )
        }
    }

    @Test
    fun `out-of-vocabulary corner key path rescues unseen words via geometric scoring`() {
        // Build a restricted matcher missing "farkera" to prove OOV key-path fallback +
        // geometric scoring + NepaliMorphologyEngine still recovers फर्केर over bad matches.
        val vocabWithoutFarkera = romanizedVocab.filterKeys { it != "farkera" && it != "pharkera" }
        val oovMatcher = GlideGestureMatcher(
            keys = romanizedLayoutKeys,
            words = vocabWithoutFarkera.keys.toList(),
            frequencyProvider = { word -> vocabWithoutFarkera[word.lowercase()] ?: 0.05 },
        )
        val gesture = buildSyntheticGesture("farkera", oovMatcher, jitterPx = 4.0f, curvePx = 6.0f, seed = 7)
        val trace = AksharSwipeTypingPolicy.evaluateGlideGesture(
            matcher = oovMatcher,
            gesture = gesture,
            routingMode = GlideRoutingMode.ROMANIZED_NEPALI,
            transliterator = transliterator,
            englishEngine = englishEngine,
            lexicon = lexicon,
        )
        assertEquals("farkera", trace.capturedKeyPath)
        assertEquals("farkera", trace.chosenRomanToken)
        assertEquals("फर्केर", trace.finalOutput)
        assertNotEquals("दैव", trace.finalOutput)
    }

    @Test
    fun `bilingual English code-switching and English QWERTY glide typing stay accurate`() {
        // 1. Common English code-switch words on Romanized Nepali remain verbatim English.
        for ((idx, word) in listOf("office", "meeting", "morning", "college", "hospital", "photo").withIndex()) {
            val gesture = buildSyntheticGesture(
                word = word,
                matcher = romanizedMatcher,
                jitterPx = 6.0f,
                curvePx = 10.0f,
                endpointJitterPx = 8.0f,
                seed = 800 + idx,
            )
            val trace = AksharSwipeTypingPolicy.evaluateGlideGesture(
                matcher = romanizedMatcher,
                gesture = gesture,
                routingMode = GlideRoutingMode.ROMANIZED_NEPALI,
                transliterator = transliterator,
                englishEngine = englishEngine,
                lexicon = lexicon,
            )
            assertEquals(word, trace.finalOutput?.lowercase(), "Expected verbatim code-switch for '$word'")
        }

        // 2. Direct English QWERTY glide matching is preserved across short, long, and adjacent-start words.
        val englishWords = listOf(
            "hello", "world", "good", "morning", "thanks", "please", "friend", "family",
            "keyboard", "android", "language", "beautiful", "tomorrow", "together", "through",
            "people", "number", "system", "weather", "letter", "sad", "sat", "sin", "far", "hat",
        )
        for ((idx, word) in englishWords.withIndex()) {
            val gesture = buildSyntheticGesture(
                word = word,
                matcher = englishMatcher,
                jitterPx = 6.0f,
                curvePx = 10.0f,
                endpointJitterPx = 8.0f,
                seed = 900 + idx,
            )
            val trace = AksharSwipeTypingPolicy.evaluateGlideGesture(
                matcher = englishMatcher,
                gesture = gesture,
                routingMode = GlideRoutingMode.LATIN_DIRECT,
                transliterator = transliterator,
                englishEngine = englishEngine,
                lexicon = lexicon,
            )
            assertEquals(
                word,
                trace.finalOutput,
                "English glide mismatch for '$word': hyps=${trace.classifierHypotheses.take(4)}",
            )
            assertFalse(trace.resolvedResult.candidates.isEmpty())
        }
    }

    @Test
    fun `swipe vocabulary is chosen by evidence and the memory bound does not decide it`() {
        val bound = AksharSwipeTypingPolicy.DEFAULT_MAX_GLIDE_LEXICON_ENTRIES
        val selected = lexicon.swipeEntries(limit = Int.MAX_VALUE)
        // If the dictionary grows past the bound, raise the bound or the evidence floor on purpose:
        // a silent cut would again decide by rank which words can be swiped.
        assertTrue(
            selected.size < bound,
            "The bundled dictionary selects ${selected.size} swipe entries; the bound is $bound",
        )
        assertEquals(selected.map { it.word }, lexicon.swipeEntries(limit = bound).map { it.word })

        fun use(flags: Int) = LexiconEligibilityPolicy.of(LexiconFeature.GLIDE_TYPING, flags).use
        // Rare, regional and bound-marker entries that running text has shown are part of the
        // vocabulary; entries glide typing must never produce are not.
        assertTrue(selected.count { use(it.flags) == CandidateUse.PENALIZED } > 1_000)
        assertTrue(selected.all { use(it.flags) >= CandidateUse.PENALIZED })
        // A dictionary entry without evidence is in the vocabulary only as a starter word.
        val starter = NepaliCoreLexicon.default().entries.map { it.word }.toHashSet()
        assertTrue(selected.all { it.frequency >= NepaliCoreLexicon.SWIPE_MIN_FREQUENCY || it.word in starter })
        // By weight: no entry is followed by a heavier one.
        for (i in 1 until selected.size) {
            assertTrue(selected[i - 1].frequency >= selected[i].frequency, "index $i")
        }
        // Every basic spelling of a selected entry is a token of the vocabulary: the builder and
        // the rule that reads a token back as its entry use one list of spellings.
        for (entry in selected.filterIndexed { index, _ -> index % 50 == 0 }) {
            val spellings = AksharSwipeTypingPolicy.swipeSpellings(entry.word, lexicon, richVariants = false)
            assertTrue(romanizedVocab.keys.containsAll(spellings), "${entry.word}: $spellings")
        }
    }
}
