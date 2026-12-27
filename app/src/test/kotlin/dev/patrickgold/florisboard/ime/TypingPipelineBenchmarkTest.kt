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

import dev.patrickgold.florisboard.ime.text.key.KeyCode
import dev.patrickgold.florisboard.ime.theme.FlorisImeUi
import org.akshar.linguistics.BikramSambatCalendar
import org.akshar.linguistics.DevanagariUnicodeComposer
import org.akshar.linguistics.PreetiHalfShiftKeyMapper
import org.akshar.linguistics.RomanizedNepaliTransliterator
import org.florisboard.lib.color.DEFAULT_GREEN
import org.florisboard.lib.color.neutralDynamicColorScheme
import org.florisboard.lib.snygg.SnyggSelector
import org.florisboard.lib.snygg.SnyggSinglePropertySet
import org.florisboard.lib.snygg.SnyggStylesheet
import org.florisboard.lib.snygg.SnyggTheme
import org.junit.jupiter.api.Test
import java.io.File
import java.util.Locale
import kotlin.test.assertTrue

/**
 * JVM hot-path microbenchmark profiling Akshar's keyboard typing, transliteration, Devanagari
 * composition, Preeti Half-Shift, BS calendar, Snygg keycap theme lookup, and dynamic color
 * scheme generation. Writes structured JSON to `build/reports/m3e-benchmarks/typing-perf.json`
 * so CI can compare before and after Material 3 Expressive changes objectively.
 */
class TypingPipelineBenchmarkTest {

    @Test
    fun profileKeyboardTypingAndThemeHotPaths() {
        val sampleWords = listOf(
            "namaste", "nepal", "hamro", "bhasha", "akshar",
            "kathmandu", "tapailai", "kasto", "chha", "dhanyabad",
            "sanchai", "ma", "timi", "ghar", "pani",
            "bholi", "aaja", "samaya", "kitab", "vidyalaya",
        )
        val transliterator = RomanizedNepaliTransliterator()

        // Warmup JIT
        repeat(100) { idx ->
            transliterator.transliterate(sampleWords[idx % sampleWords.size])
            DevanagariUnicodeComposer.compose("क", "ि")
            PreetiHalfShiftKeyMapper.typeSequence("gd:t]")
        }

        // 1. Dynamic ColorScheme generation (500 iterations)
        val colorTimesNs = LongArray(500)
        var sink = 0
        for (i in colorTimesNs.indices) {
            val t0 = System.nanoTime()
            val scheme = neutralDynamicColorScheme(primary = DEFAULT_GREEN, isDark = (i % 2 == 0))
            colorTimesNs[i] = System.nanoTime() - t0
            sink += scheme.primary.hashCode()
        }

        // 2. Snygg theme stylesheet compile + hot-path keycap lookup (20,000 lookups)
        val sheetFile = listOf(
            File("src/main/assets/ime/theme/org.projectakshar.themes.my/stylesheets/akshar_day_my.json"),
            File("app/src/main/assets/ime/theme/org.projectakshar.themes.my/stylesheets/akshar_day_my.json"),
        ).firstOrNull { it.isFile }
        val sheetJson = sheetFile?.readText(Charsets.UTF_8)
        val stylesheet = sheetJson?.let { SnyggStylesheet.fromJson(it).getOrNull() }
            ?: SnyggStylesheet.v2 { "key" {} }

        val compileTimesNs = LongArray(100)
        var compiled = SnyggTheme.compileFrom(stylesheet)
        for (i in compileTimesNs.indices) {
            val t0 = System.nanoTime()
            compiled = SnyggTheme.compileFrom(stylesheet)
            compileTimesNs[i] = System.nanoTime() - t0
        }

        val lightScheme = neutralDynamicColorScheme(primary = DEFAULT_GREEN, isDark = false)
        val darkScheme = neutralDynamicColorScheme(primary = DEFAULT_GREEN, isDark = true)
        val parentStyle = SnyggSinglePropertySet()
        val keyAttrs = listOf(
            mapOf(FlorisImeUi.Attr.Code to 'a'.code),
            mapOf(FlorisImeUi.Attr.Code to 'k'.code),
            mapOf(FlorisImeUi.Attr.Code to KeyCode.SPACE),
            mapOf(FlorisImeUi.Attr.Code to KeyCode.ENTER),
            mapOf(FlorisImeUi.Attr.Code to KeyCode.DELETE),
        )
        val keyQueryCount = 20_000
        val q0 = System.nanoTime()
        for (i in 0 until keyQueryCount) {
            val selector = if (i % 7 == 0) SnyggSelector.PRESSED else SnyggSelector.NONE
            val res = compiled.query(
                elementName = FlorisImeUi.Key.elementName,
                attributes = keyAttrs[i % keyAttrs.size],
                selector = selector,
                parentStyle = parentStyle,
                dynamicLightColorScheme = lightScheme,
                dynamicDarkColorScheme = darkScheme,
                fontSizeMultiplier = 1.0f,
            )
            sink += res.background.hashCode()
        }
        val keyQueryAvgNs = (System.nanoTime() - q0).toDouble() / keyQueryCount

        // 3. Romanized Nepali transliteration (2,000 word lookups)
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

        colorTimesNs.sort()
        compileTimesNs.sort()
        translitTimesNs.sort()

        val colorP50Us = colorTimesNs[colorTimesNs.size / 2] / 1_000.0
        val colorP95Us = colorTimesNs[(colorTimesNs.size * 95) / 100] / 1_000.0
        val compileP50Us = compileTimesNs[compileTimesNs.size / 2] / 1_000.0
        val translitP50Us = translitTimesNs[translitTimesNs.size / 2] / 1_000.0
        val translitP95Us = translitTimesNs[(translitTimesNs.size * 95) / 100] / 1_000.0

        val outDir = File("build/reports/m3e-benchmarks").apply { mkdirs() }
        val json = String.format(
            Locale.US,
            """
            {
              "phase": "before",
              "themeEngine": "MaterialTheme + neutralDynamicColorScheme(PaletteStyle.Neutral, Default)",
              "colorSchemeGenP50Us": %.2f,
              "colorSchemeGenP95Us": %.2f,
              "snyggCompileP50Us": %.2f,
              "snyggKeyQueryAvgNs": %.2f,
              "romanizedTranslitP50Us": %.2f,
              "romanizedTranslitP95Us": %.2f,
              "devanagariComposeAvgNs": %.2f,
              "preetiHalfShiftWordAvgUs": %.2f,
              "bsCalendarDayAvgUs": %.2f,
              "sink": %d
            }
            """.trimIndent(),
            colorP50Us,
            colorP95Us,
            compileP50Us,
            keyQueryAvgNs,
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
        assertTrue(keyQueryAvgNs >= 0.0)
    }
}
