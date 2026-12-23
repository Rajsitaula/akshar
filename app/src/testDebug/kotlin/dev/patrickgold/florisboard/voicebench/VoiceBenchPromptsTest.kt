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

package dev.patrickgold.florisboard.voicebench

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VoiceBenchPromptsTest {
    private val prompts = VoiceBenchTestFiles.prompts

    @Test
    fun `the bundled manifest is the 668 prompts of version 0 1 0`() {
        assertEquals(668, prompts.size)
        val perSplit = prompts.groupingBy { it.split }.eachCount()
        assertEquals(mapOf("test" to 328, "dev" to 202, "validation" to 138), perSplit)
        assertEquals(13, VoiceBenchPrompts.categories(prompts).size)
        assertTrue(prompts.all { it.fromManifest && it.dataset == "akshar-realworld" && it.text.isNotBlank() })
        assertEquals(prompts.size, prompts.map { it.id }.toSet().size)
        assertTrue(VoiceBenchTestFiles.bundledManifest.name.endsWith(".jsonl"))
        assertTrue(VoiceBenchPrompts.MANIFEST_FILE.contains(VoiceBenchPrompts.MANIFEST_VERSION))
        // A reading-aloud form is kept only where the manifest gives one.
        assertEquals(122, prompts.count { it.spoken != null })
    }

    @Test
    fun `the split and category filters keep manifest order`() {
        val dev = VoiceBenchPrompts.filter(prompts, "dev", null)
        assertEquals(202, dev.size)
        assertEquals(prompts.filter { it.split == "dev" }, dev)
        val category = VoiceBenchPrompts.categories(prompts).first()
        val both = VoiceBenchPrompts.filter(prompts, "test", category)
        assertTrue(both.isNotEmpty() && both.all { it.split == "test" && it.category == category })
        assertEquals(prompts, VoiceBenchPrompts.filter(prompts, null, null))
    }

    @Test
    fun `reading sheets are the ones of the recording protocol`() {
        // Sizes from section 3 of benchmarks/voice/recording/PROTOCOL.md.
        val expected = mapOf(
            "test" to listOf(84, 81, 77, 73),
            "dev" to listOf(68, 62, 59),
            "validation" to listOf(64, 61),
        )
        for ((split, sizes) in expected) {
            assertEquals(sizes.size, VoiceBenchPrompts.sheetCount(split))
            val sheets = sizes.indices.map { VoiceBenchPrompts.sheet(prompts, split, it + 1) }
            assertEquals(sizes, sheets.map { it.size }, split)
            val core = VoiceBenchPrompts.corePrompts(prompts, split)
            assertEquals(13, core.size, "$split core prompts")
            assertEquals(13, core.map { it.category }.toSet().size, "one core prompt per category")
            // Core prompts and sheets together are the split, each prompt exactly once.
            val all = core + sheets.flatten()
            assertEquals(prompts.count { it.split == split }, all.size)
            assertEquals(all.size, all.map { it.id }.toSet().size)
        }
        assertFailsWith<IllegalArgumentException> { VoiceBenchPrompts.sheet(prompts, "dev", 4) }
        assertFailsWith<IllegalArgumentException> { VoiceBenchPrompts.sheet(prompts, "dev", 0) }
    }

    @Test
    fun `the reading order is a repeatable shuffle with the paragraphs spread out`() {
        val list = VoiceBenchPrompts.corePrompts(prompts, "test") + VoiceBenchPrompts.sheet(prompts, "test", 1)
        val order = VoiceBenchPrompts.readingOrder(list, "spk-0007/test/1")
        assertEquals(list.map { it.id }.sorted(), order.map { it.id }.sorted())
        assertEquals(order, VoiceBenchPrompts.readingOrder(list.reversed(), "spk-0007/test/1"))
        assertNotEquals(order, VoiceBenchPrompts.readingOrder(list, "spk-0008/test/1"))
        assertNotEquals(list.sortedBy { it.id }, order)

        val positions = order.withIndex().filter { it.value.category == "paragraph" }.map { it.index }
        assertTrue(positions.size >= 2, "the sheet has paragraphs")
        // No two paragraphs in a row, and none in the first or last places.
        assertTrue(positions.zipWithNext().all { (a, b) -> b - a > 1 })
        assertTrue(positions.first() > 0 && positions.last() < order.size - 1)
        val gaps = positions.zipWithNext().map { (a, b) -> b - a }
        assertTrue(gaps.max() - gaps.min() <= 1, "even spacing: $gaps")
    }

    @Test
    fun `a list without paragraphs is simply shuffled`() {
        val list = prompts.filter { it.category != "paragraph" }.take(20)
        val order = VoiceBenchPrompts.readingOrder(list, "x")
        assertEquals(list.map { it.id }.sorted(), order.map { it.id }.sorted())
        assertTrue(VoiceBenchPrompts.readingOrder(emptyList(), "x").isEmpty())
    }

    @Test
    fun `free text gets an id from its text alone`() {
        val first = VoiceBenchPrompts.freeText("  म घर जान्छु।\n")!!
        assertEquals("म घर जान्छु।", first.text)
        assertTrue(Regex("free-[0-9a-f]{10}").matches(first.id))
        assertEquals(first.id, VoiceBenchPrompts.freeText("म घर जान्छु।")!!.id)
        assertNotEquals(first.id, VoiceBenchPrompts.freeText("म घर जान्छु")!!.id)
        // Composed and decomposed spellings of one text are one prompt.
        assertEquals(VoiceBenchPrompts.freeText("\u0915\u093c")!!.id, VoiceBenchPrompts.freeText("\u0958")!!.id)
        assertFalse(first.fromManifest)
        assertEquals(VoiceBenchPrompts.FREE_TEXT_DATASET, first.dataset)
        assertNull(first.spoken)
        assertNull(VoiceBenchPrompts.freeText("   \n"))
    }

    @Test
    fun `manifest lines that are not prompts are refused`() {
        val line = "{\"schema\":\"akshar.voice.prompt/1\",\"id\":\"a\",\"split\":\"dev\"," +
            "\"category\":\"c\",\"text\":\"क\"}"
        assertEquals(1, VoiceBenchPrompts.parseManifest("$line\n\n").size)
        assertFailsWith<IllegalArgumentException> { VoiceBenchPrompts.parseManifest("$line\n$line\n") }
        assertFailsWith<IllegalArgumentException> {
            VoiceBenchPrompts.parseManifest(line.replace("akshar.voice.prompt/1", "akshar.voice.hyp/1"))
        }
        assertFailsWith<IllegalArgumentException> { VoiceBenchPrompts.parseManifest(line.replace("\"text\"", "\"t\"")) }
    }

    @Test
    fun `speaker codes are codes and nothing else`() {
        assertTrue(VoiceBenchPrompts.isSpeakerId("spk-0007"))
        assertFalse(VoiceBenchPrompts.isSpeakerId("spk-7"))
        assertFalse(VoiceBenchPrompts.isSpeakerId("S07"))
        assertEquals("S07", VoiceBenchPrompts.cleanSpeakerCode(" S 07 "))
        assertEquals("spk-0007", VoiceBenchPrompts.cleanSpeakerCode("spk-0007"))
        assertEquals("ab_c", VoiceBenchPrompts.cleanSpeakerCode("a/b_c..\n"))
        assertEquals("", VoiceBenchPrompts.cleanSpeakerCode("राम"))
        assertEquals(16, VoiceBenchPrompts.cleanSpeakerCode("a".repeat(40)).length)
    }

    @Test
    fun `conditions carry the values of the protocol table`() {
        assertEquals(listOf("c0", "c1", "c2", "c3", "c4", "c5", "c6"), BenchCondition.entries.map { it.id })
        assertEquals(listOf("quiet", "near", "normal", "none"), BenchCondition.C0.tags)
        assertEquals(listOf("traffic", "arm_length", "fast", "none"), BenchCondition.C6.tags)
        assertEquals(listOf("low", "mid", "flag"), BenchDeviceClass.entries.map { it.code })
    }
}
