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

import dev.patrickgold.florisboard.voicebench.VoiceBenchNormalizer.Profile
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

/**
 * Holds the Kotlin port to the Python scorer on real text: every prompt of the bundled recording
 * manifest is normalised and aligned here, and the results are compared with digests printed by
 * `tools/voicebench/parity_hashes.py`, which runs the scorer's own code on the same file.
 */
class VoiceBenchParityTest {
    private val normalizedDigests = mapOf(
        "strict" to "0a81a5f9ed8f253dc0edc757e6753103205661dd9405419b2463573f6625d1af",
        "normalized" to "ee9d162542cf7940f251f4eab1c9e115331a09440a257a3cb3af3f95501645a1",
        "lenient_orthography" to "a68d2e704d89bedbe67f968b08c1ad3faa4ab569c33b84cf4be5a419c6350040",
    )

    // strict: word S/I/D/N and character S/I/D/N totals [1256, 88, 832, 5805, 5132, 1154, 4941, 30384]
    // normalized: word S/I/D/N and character S/I/D/N totals [1256, 90, 832, 5809, 4903, 1137, 4796, 29209]
    private val alignmentDigests = mapOf(
        "strict" to "6697221e024a4a93cc815179c1da8afeada1777042993955deed581a08ee7960",
        "normalized" to "aa5dba83b8bc69e651e654ab8aa32596985f86c7eb3a72c11c3502f96faaf55e",
    )

    private fun hex(digest: MessageDigest) = digest.digest().joinToString("") { "%02x".format(it) }

    @Test
    fun `the bundled prompt list is the benchmark manifest byte for byte`() {
        // If this fails, copy the manifest again (see docs/development/VOICE_BENCH_UTILITY.md),
        // update VoiceBenchPrompts.MANIFEST_VERSION and run tools/voicebench/parity_hashes.py.
        val source = VoiceBenchTestFiles.repoFile("benchmarks/voice/manifests/${VoiceBenchPrompts.MANIFEST_FILE}")
        assertContentEquals(source.readBytes(), VoiceBenchTestFiles.bundledManifest.readBytes())
    }

    @Test
    fun `every prompt normalises exactly as in the Python scorer`() {
        for (profile in Profile.entries) {
            val digest = MessageDigest.getInstance("SHA-256")
            for (prompt in VoiceBenchTestFiles.prompts) {
                for (text in listOf(prompt.text, prompt.spoken.orEmpty())) {
                    digest.update((VoiceBenchNormalizer.normalize(text, profile) + "\n").toByteArray(Charsets.UTF_8))
                }
            }
            assertEquals(normalizedDigests.getValue(profile.id), hex(digest), profile.id)
        }
    }

    /** The same damage `parity_hashes.py` does to a reference: deletions, substitutions, repeats. */
    private fun perturb(words: List<String>, other: List<String>): List<String> {
        val out = ArrayList<String>()
        for ((k, word) in words.withIndex()) {
            if (k % 4 == 3) continue
            if (k % 5 == 2 && other.isNotEmpty()) {
                out.add(other[k % other.size])
                continue
            }
            out.add(word)
            if (k % 7 == 6) out.add(word)
        }
        return out
    }

    @Test
    fun `word and character error counts are those of the scorer on every prompt`() {
        val prompts = VoiceBenchTestFiles.prompts
        for (profile in listOf(Profile.STRICT, Profile.NORMALIZED)) {
            val digest = MessageDigest.getInstance("SHA-256")
            for ((index, prompt) in prompts.withIndex()) {
                val ref = VoiceBenchNormalizer.words(prompt.text, profile)
                val other = VoiceBenchNormalizer.words(prompts[(index + 1) % prompts.size].text, profile)
                val hyp = perturb(ref, other)
                // Already normalised words joined by a space score the same in either profile's STRICT pass.
                val score = VoiceBenchMetrics.score(ref.joinToString(" "), hyp.joinToString(" "), Profile.STRICT)
                assertEquals(ref, score.refWords)
                val w = score.words
                val c = score.chars!!
                val row = listOf(
                    w.substitutions, w.insertions, w.deletions, w.reference,
                    c.substitutions, c.insertions, c.deletions, c.reference,
                )
                digest.update((row.joinToString(" ") + "\n").toByteArray(Charsets.UTF_8))
            }
            assertEquals(alignmentDigests.getValue(profile.id), hex(digest), profile.id)
        }
    }
}
