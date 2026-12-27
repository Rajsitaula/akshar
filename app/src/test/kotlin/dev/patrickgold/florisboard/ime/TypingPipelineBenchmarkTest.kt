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

package dev.patrickgold.florisboard.ime

import com.materialkolor.PaletteStyle
import com.materialkolor.dynamiccolor.ColorSpec
import org.akshar.linguistics.BikramSambatCalendar
import org.akshar.linguistics.DevanagariUnicodeComposer
import org.akshar.linguistics.PreetiHalfShiftKeyMapper
import org.akshar.linguistics.RomanizedNepaliTransliterator
import org.florisboard.lib.color.AKSHAR_CRIMSON
import org.florisboard.lib.color.expressiveDynamicColorScheme
import org.florisboard.lib.color.neutralDynamicColorScheme
import org.florisboard.lib.snygg.SnyggStylesheet
import org.junit.jupiter.api.Test
import java.io.File
import java.util.Locale
import kotlin.test.assertTrue

/**
 * JVM hot-path microbenchmark profiling Akshar's keyboard typing, transliteration, Devanagari
 * composition, Preeti Half-Shift, BS calendar, Snygg stylesheet parsing, and Material 3 Expressive
 * vs legacy Material You dynamic color generation on the exact same runner CPU.
 *
 * Writes structured JSON to `build/reports/m3e-benchmarks/typing-perf.json`.
 */
class TypingPipelineBenchmarkTest {

    @Suppress("DEPRECATION")
    @Test
    fun profileKeyboardTypingAndThemeHotPaths() {
        val sampleWords = listOf(
            "namaste", "nepal", "hamro", "bhasha", "akshar",
            "kathmandu", "tapailai", "kasto", "chha", "dhanyabad",
            "sanchai", "ma", "timi", "ghar", "pani",
            "bholi", "aaja", "samaya", "kitab", "vidyalaya",
        )
        val transliterator = RomanizedNepaliTransliterator()
        val legacyGreenSeed = org.florisboard.lib.color.DEFAULT_GREEN

        // Warmup JIT across both baseline and expressive paths
        repeat(100) { idx ->
            transliterator.transliterate(sampleWords[idx % sampleWords.size])
            DevanagariUnicodeComposer.compose("क", "ि")
            PreetiHalfShiftKeyMapper.typeSequence("gd:t]")
            neutralDynamicColorScheme(primary = legacyGreenSeed, isDark = (idx % 2 == 0))
            expressiveDynamicColorScheme(primary = AKSHAR_CRIMSON, isDark = (idx % 2 == 0))
        }

        // 1a. BEFORE: Legacy Material You Neutral ColorScheme generation (500 iterations)
        val beforeColorTimesNs = LongArray(500)
        var sink = 0
        for (i in beforeColorTimesNs.indices) {
            val t0 = System.nanoTime()
            val scheme = neutralDynamicColorScheme(
                primary = legacyGreenSeed,
                isDark = (i % 2 == 0),
                style = PaletteStyle.Neutral,
                specVersion = ColorSpec.SpecVersion.Default,
            )
            beforeColorTimesNs[i] = System.nanoTime() - t0
            sink += scheme.primary.hashCode()
        }

        // 1b. AFTER: Material 3 Expressive SPEC_2025 ColorScheme generation (500 iterations)
        val afterColorTimesNs = LongArray(500)
        for (i in afterColorTimesNs.indices) {
            val t0 = System.nanoTime()
            val scheme = expressiveDynamicColorScheme(
                primary = AKSHAR_CRIMSON,
                isDark = (i % 2 == 0),
                style = PaletteStyle.Expressive,
                specVersion = ColorSpec.SpecVersion.SPEC_2025,
            )
            afterColorTimesNs[i] = System.nanoTime() - t0
            sink += scheme.primary.hashCode()
        }

        // 2. Snygg M3E stylesheet JSON parsing (100 iterations)
        val sheetFile = listOf(
            File("src/main/assets/ime/theme/org.projectakshar.themes.my/stylesheets/akshar_day_my.json"),
            File("app/src/main/assets/ime/theme/org.projectakshar.themes.my/stylesheets/akshar_day_my.json"),
        ).firstOrNull { it.isFile }
        val sheetJson = sheetFile?.readText(Charsets.UTF_8) ?: "{}"
        val parseTimesNs = LongArray(100)
        for (i in parseTimesNs.indices) {
            val t0 = System.nanoTime()
            val parsed = SnyggStylesheet.fromJson(sheetJson).getOrNull()
            parseTimesNs[i] = System.nanoTime() - t0
            sink += parsed?.rules?.size ?: 0
        }

        // 3. Romanized Nepali transliteration hot path (2,000 word lookups)
        val translitTimesNs = LongArray(2_000)
        for (i in translitTimesNs.indices) {
            val word = sampleWords[i % sampleWords.size]
            val t0 = System.nanoTime()
            val cands = transliterator.transliterate(word)
            translitTimesNs[i] = System.nanoTime() - t0
            sink += cands.size
        }

        // 4. Devanagari Unicode composition hot path (10,000 keystrokes)
        val composePairs = listOf(
            "" to "क",
            "क" to "्",
            "क्" to "ष",
            "क्ष" to "ि",
            "न" to "म",
            "नम" to "स्",
            "नमस्" to "ते",
            "हा" to "म",
            "हाम" to "्",
            "हाम्" to "रो",
        )
        val composeCount = 10_000
        val c0 = System.nanoTime()
        for (i in 0 until composeCount) {
            val (before, insert) = composePairs[i % composePairs.size]
            val act = DevanagariUnicodeComposer.compose(before, insert)
            sink += act.insertText.length
        }
        val composeAvgNs = (System.nanoTime() - c0).toDouble() / composeCount

        // 5. Preeti Half-Shift sequence typing (1,000 words)
        val preetiInputs = listOf("gd:t]", "g]kfn", "xfd|f]", "efiff", "cIf/")
        val p0 = System.nanoTime()
        for (i in 0 until 1_000) {
            sink += PreetiHalfShiftKeyMapper.typeSequence(preetiInputs[i % preetiInputs.size]).length
        }
        val preetiAvgUs = (System.nanoTime() - p0).toDouble() / 1_000.0 / 1_000.0

        // 6. Bikram Sambat calendar lookup (2,000 days)
        val bs0 = System.nanoTime()
        for (i in 0 until 2_000) {
            val bs = BikramSambatCalendar.bsFromEpochDay(20_400L + (i % 365))
            sink += bs.day
        }
        val bsAvgUs = (System.nanoTime() - bs0).toDouble() / 2_000.0 / 1_000.0

        beforeColorTimesNs.sort()
        afterColorTimesNs.sort()
        parseTimesNs.sort()
        translitTimesNs.sort()

        val beforeColorP50Us = beforeColorTimesNs[beforeColorTimesNs.size / 2] / 1_000.0
        val beforeColorP95Us = beforeColorTimesNs[(beforeColorTimesNs.size * 95) / 100] / 1_000.0
        val afterColorP50Us = afterColorTimesNs[afterColorTimesNs.size / 2] / 1_000.0
        val afterColorP95Us = afterColorTimesNs[(afterColorTimesNs.size * 95) / 100] / 1_000.0
        val parseP50Us = parseTimesNs[parseTimesNs.size / 2] / 1_000.0
        val translitP50Us = translitTimesNs[translitTimesNs.size / 2] / 1_000.0
        val translitP95Us = translitTimesNs[(translitTimesNs.size * 95) / 100] / 1_000.0

        val outDir = File("build/reports/m3e-benchmarks").apply { mkdirs() }
        val json = String.format(
            Locale.US,
            """
            {
              "phase": "after",
              "themeEngineBefore": "MaterialTheme + neutralDynamicColorScheme(PaletteStyle.Neutral, Default, DEFAULT_GREEN)",
              "themeEngineAfter": "MaterialExpressiveTheme + MotionScheme.expressive() + expressiveDynamicColorScheme(PaletteStyle.Expressive, SPEC_2025, AKSHAR_CRIMSON)",
              "beforeColorSchemeGenP50Us": %.2f,
              "beforeColorSchemeGenP95Us": %.2f,
              "afterColorSchemeGenP50Us": %.2f,
              "afterColorSchemeGenP95Us": %.2f,
              "snyggStylesheetParseP50Us": %.2f,
              "romanizedTranslitP50Us": %.2f,
              "romanizedTranslitP95Us": %.2f,
              "devanagariComposeAvgNs": %.2f,
              "preetiHalfShiftWordAvgUs": %.2f,
              "bsCalendarDayAvgUs": %.2f,
              "sink": %d
            }
            """.trimIndent(),
            beforeColorP50Us,
            beforeColorP95Us,
            afterColorP50Us,
            afterColorP95Us,
            parseP50Us,
            translitP50Us,
            translitP95Us,
            composeAvgNs,
            preetiAvgUs,
            bsAvgUs,
            sink,
        )
        File(outDir, "typing-perf.json").writeText(json, Charsets.UTF_8)
        println("AKSHAR_M3E_BENCHMARK: $json")
        assertTrue(translitP50Us >= 0.0)
        assertTrue(afterColorP50Us >= 0.0)
    }
}
