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
 *
 * ---
 * Phonetic normalization (`normalizeElongation`, `chatAltRoman`), orthographic skeleton snapping
 * (`orthographicKey`, `canonicalizeOrthography`), and compound splitting (`decomposeCompound`)
 * adapt linguistic concepts from NikitHamal/transliteration
 * (`desktop/crates/tlm-core/src/{keys.rs,hybrid.rs}`, commit `a555f6d3eb253aa35449f85121d07bf9aeda4722`,
 * MIT License, Copyright (c) 2026 Nikit Hamal).
 */

package org.akshar.linguistics

/**
 * Typing language mode for Romanized Nepali transliteration.
 *
 * - [BILINGUAL_MIXED]: Default Akshar mode. Preserves intentional English words (`office`,
 *   `meeting`, `github`) verbatim at rank #1 unless the token has an explicit Nepali alias or
 *   exact Nepali reading, enabling natural mixed English/Nepali typing.
 * - [NEPALI_ONLY]: Dedicated Nepali-only mode. Keeps Devanagari candidates ranked #1 even when
 *   a Romanized Nepali token collides with an English dictionary word, while still protecting
 *   URLs, email addresses, `@handles`, `#hashtags`, numbers, and offering verbatim fallback.
 */
enum class TransliterationMode {
    BILINGUAL_MIXED,
    NEPALI_ONLY,
}

/**
 * Feature-flagged configuration for opt-in Architecture A (model-free) transliteration
 * enhancements derived from the NikitHamal/transliteration feasibility study.
 *
 * Defaults to [DISABLED] so existing production behavior and regression baselines remain
 * completely untouched until explicitly enabled.
 */
data class TransliterationEnhancementConfig(
    val enabled: Boolean = false,
    val enableChatNormalization: Boolean = true,
    val enableDirectNepaliAliases: Boolean = true,
    val enableOrthographicSnap: Boolean = true,
    val enableEnhancedMorphology: Boolean = true,
    val enableCompoundSplit: Boolean = true,
    val enableEnhancedLattice: Boolean = true,
    val enableAspirationFidelity: Boolean = true,
    val mode: TransliterationMode = TransliterationMode.BILINGUAL_MIXED,
) {
    companion object {
        val DISABLED: TransliterationEnhancementConfig = TransliterationEnhancementConfig(enabled = false)

        val ARCHITECTURE_A: TransliterationEnhancementConfig = TransliterationEnhancementConfig(enabled = true)

        val ARCHITECTURE_A_NEPALI_ONLY: TransliterationEnhancementConfig = TransliterationEnhancementConfig(
            enabled = true,
            mode = TransliterationMode.NEPALI_ONLY,
        )
    }
}

/**
 * Pure Kotlin Multiplatform linguistic utilities implementing Architecture A (model-free)
 * Romanized Nepali transliteration improvements.
 */
internal object NikitInspiredEnhancements {

    private val VERB_CHHU_SUFFIXES: List<String> = listOf("छौं", "छौँ", "छौ", "छु", "छ")
    private val HARU_POSTPOSITIONS: Set<String> = setOf(
        "लाई", "मा", "को", "का", "की", "ले", "बाट", "सँग", "सित", "देखि", "सम्म", "प्रति", "मध्ये", "द्वारा",
    )

    /**
     * Collapses expressive key elongation (`paraaaaa` -> `paraa`, `ramroooo` -> `ramro`,
     * `hunxaaaa` -> `hunxa`) while keeping standard two-letter vowel pairs (`aa`, `ee`, `ii`,
     * `oo`, `uu`) intact.
     */
    fun normalizeElongation(lowerRoman: String): String {
        if (lowerRoman.length < 3) return lowerRoman
        val sb = StringBuilder(lowerRoman.length)
        var i = 0
        val n = lowerRoman.length
        while (i < n) {
            val ch = lowerRoman[i]
            var j = i + 1
            while (j < n && lowerRoman[j] == ch) j++
            val run = j - i
            val isVowel = ch == 'a' || ch == 'e' || ch == 'i' || ch == 'o' || ch == 'u'
            val keep = when {
                run >= 3 && isVowel && j == n && ch == 'o' -> 1 // ramroooo -> ramro (not ramroo -> रामरू)
                run >= 3 && isVowel -> if (ch == 'a' || ch == 'i' || ch == 'u') 2 else 1
                run >= 3 -> 1
                else -> run
            }
            repeat(keep) { sb.append(ch) }
            i = j
        }
        return sb.toString()
    }

    /**
     * Rewrites informal Nepali chat spellings (`yesto` -> `yasto`, `testo` -> `tyasto`,
     * `vayo` -> `bhayo`, `garirakheko` -> `gariraheko`) into a secondary probe string so standard
     * lexicon entries can be recalled cleanly without replacing the literal probe.
     */
    fun chatAltRoman(lowerRoman: String): String {
        if (lowerRoman.length < 4) return lowerRoman
        var a = lowerRoman
        if (a.startsWith("ye") && a[2] in 'a'..'z' && a[3] in 'a'..'z') {
            a = "ya" + a.substring(2)
        } else if (a.startsWith("te") && (a[2] == 's' || a[2] == 'h' || a[2] == 't')) {
            a = "tya" + a.substring(2)
        }
        if ('v' in a) {
            a = a.replace("v", "bh")
        }
        val irakheIdx = a.indexOf("irakhe")
        if (irakheIdx >= 0) {
            a = a.substring(0, irakheIdx) + "irahe" + a.substring(irakheIdx + 6)
        }
        return a
    }

    /**
     * Curated non-English-colliding Nepali direct candidates for common conversational spellings
     * (e.g. `testo` -> `त्यस्तो`, `aayesi` -> `आएपछि`, `gardina` -> `गर्दिन`).
     */
    fun directCandidates(lowerRoman: String): List<String>? = DirectNepaliAliasesData.aliases[lowerRoman]

    /**
     * All curated Romanized Nepali alias keys from [DirectNepaliAliasesData], suitable for
     * enriching offline Romanized swipe/glide typing vocabularies.
     */
    fun directRomanizedAliases(): Set<String> = DirectNepaliAliasesData.aliases.keys

    /**
     * Orthographic-variant equivalence key (`hdkey`): folds short/long `i`/`u`, sibilants
     * `श`/`ष` -> `स`, `ँ` -> `ं`, and homorganic nasal halants `[ङञणन]्` -> `ं` so spelling
     * variants (`रुपरेखा`/`रूपरेखा`, `व्यक्तिहरुमध्ये`/`व्यक्तिहरूमध्ये`) collapse to one key.
     */
    fun orthographicKey(devanagari: String): String {
        if (devanagari.isEmpty()) return ""
        return orthographicKeyNormalized(DevanagariUnicodeComposer.normalizeDevanagari(devanagari))
    }

    /** Fast path for lexicon entries that are already NFC-normalized. */
    private fun orthographicKeyNormalized(nfc: String): String {
        if (nfc.isEmpty()) return ""
        val n = nfc.length
        val sb = StringBuilder(n)
        var i = 0
        while (i < n) {
            val raw = nfc[i]
            val c = when (raw) {
                'ी' -> 'ि'
                'ू' -> 'ु'
                'ई' -> 'इ'
                'ऊ' -> 'उ'
                'ँ' -> 'ं'
                'श', 'ष' -> 'स'
                else -> raw
            }
            if ((c == 'ङ' || c == 'ञ' || c == 'ण' || c == 'न') &&
                i + 1 < n &&
                nfc[i + 1] == DevanagariScript.VIRAMA
            ) {
                sb.append('ं')
                i += 2
            } else {
                sb.append(c)
                i++
            }
        }
        return sb.toString()
    }

    /**
     * Applies lightweight Nepal Academy orthographic normalization (e.g. `हरु` -> `हरू`,
     * `उन्छु` -> `उँछु`, `तपाई` -> `तपाईं`, and dominant-frequency `hdkey` variant snapping)
     * while respecting explicit user vowel/sibilant markers (`ee`/`ii`/`oo`/`uu`/`sh`).
     */
    fun canonicalizeOrthography(
        candidate: String,
        lowerRoman: String,
        lexicon: NepaliCoreLexicon,
    ): String {
        if (candidate.isEmpty()) return candidate
        var w = candidate

        // `गर्यो` -> `गर्‍यो`: the eyelash-ra of a verb stem in `र्` before a `य` ending.
        if (NepaliOrthography.hasPlainRaYa(w)) w = NepaliOrthography.normalizeEyelashRa(w, lexicon)

        if (w.endsWith("उन्छु")) {
            w = w.dropLast(4) + "उँछु"
        }
        if (w.startsWith("तपाईँ")) {
            return "तपाईं" + w.removePrefix("तपाईँ")
        }
        if (w.startsWith("तपाई") && !w.startsWith("तपाईं")) {
            return "तपाईं" + w.removePrefix("तपाई")
        }
        if (lowerRoman.contains("irahechh") || lowerRoman.contains("irahex")) {
            for (suf in VERB_CHHU_SUFFIXES) {
                if (w.endsWith(suf)) {
                    val rest = w.removeSuffix(suf)
                    if (rest.endsWith("िरहे")) {
                        return "${rest}को $suf"
                    }
                    break
                }
            }
        }

        // Normalize plural suffix `हरु` -> Nepal Academy standard `हरू` when not mid-root.
        if (w.length >= 5 && w.contains("हरु")) {
            var from = 0
            while (true) {
                val pos = w.indexOf("हरु", from)
                if (pos < 0) break
                val rest = w.substring(pos + 3)
                if (pos >= 2 && (rest.isEmpty() || rest in HARU_POSTPOSITIONS || rest.startsWith("मध्ये"))) {
                    w = w.substring(0, pos) + "हरू" + rest
                    break
                }
                from = pos + 3
            }
        }

        // Do not snap vowel lengths or sibilants when the user explicitly specified them.
        if (lowerRoman.contains("ii") || lowerRoman.contains("ee") ||
            lowerRoman.contains("oo") || lowerRoman.contains("uu")
        ) {
            return w
        }
        if (lowerRoman.contains("sh") && (w.contains('श') || w.contains('ष'))) {
            return w
        }

        // Check Devanagari skeleton neighbors in the existing lexicon for a dominant hdkey canonical form.
        val curFreq = lexicon.frequencyOf(w)
        // Dominant high-frequency core entries cannot be outranked 4x by a skeleton neighbor.
        if (curFreq >= SNAP_DOMINANT_SHORT_CIRCUIT_FREQ) {
            return w
        }
        val targetHdKey = orthographicKey(w)
        var bestWord = w
        var bestFreq = curFreq
        for (entry in lexicon.devaSkeletonCandidates(w, limit = 12)) {
            if (entry.word == w || entry.isExtendedVocabulary) continue
            if (entry.frequency <= bestFreq) continue
            if (entry.frequency < SNAP_MIN_FREQ || curFreq * SNAP_DOMINANCE_RATIO > entry.frequency) continue
            if (orthographicKeyNormalized(entry.word) == targetHdKey) {
                bestWord = entry.word
                bestFreq = entry.frequency
            }
        }
        return bestWord
    }

    /**
     * Splits long unseen Romanized tokens (`len >= 9`, e.g. `kathmandubasi`, `prithvinarayan`)
     * into two known lexicon words when both halves have high-quality exact/loose lexicon matches.
     */
    fun decomposeCompound(
        lowerRoman: String,
        lexicon: NepaliCoreLexicon,
    ): List<Pair<String, Double>> {
        if (lowerRoman.length < 9 || !lowerRoman.all { it in 'a'..'z' }) return emptyList()
        val best = LinkedHashMap<String, Double>()
        for (split in 3..(lowerRoman.length - 3)) {
            val leftRoman = lowerRoman.substring(0, split)
            val rightRoman = lowerRoman.substring(split)
            val leftHits = topExactLexiconHalves(leftRoman, lexicon, maxCount = 2)
            if (leftHits.isEmpty()) continue
            val rightHits = topExactLexiconHalves(rightRoman, lexicon, maxCount = 2)
            if (rightHits.isEmpty()) continue

            for ((lw, lf, lq) in leftHits) {
                for ((rw, rf, rq) in rightHits) {
                    val combined = lw + rw
                    val minFreq = minOf(lf, rf)
                    val score = 3.1 + 0.85 * minOf(lq, rq) + 0.55 * frequencyNorm(minFreq)
                    val old = best[combined]
                    if (old == null || score > old) best[combined] = score
                }
            }
        }
        if (best.isEmpty()) return emptyList()
        return best.entries
            .sortedWith(compareByDescending<Map.Entry<String, Double>> { it.value }.thenBy { it.key })
            .take(MAX_COMPOUND_CANDIDATES)
            .map { it.key to it.value }
    }

    private fun topExactLexiconHalves(
        part: String,
        lexicon: NepaliCoreLexicon,
        maxCount: Int,
    ): List<Triple<String, Int, Double>> {
        val matches = lexicon.lookupRomanized(part)
        if (matches.isEmpty()) return emptyList()
        val out = ArrayList<Triple<String, Int, Double>>(maxCount + 1)
        for (m in matches) {
            if (m.quality < 0.95) continue
            if (m.entry.word.length < 2) continue
            if (m.entry.isExtendedVocabulary && !m.autoExact) continue
            if (m.entry.word.endsWith(DevanagariScript.VIRAMA)) continue
            val fidelity = if (m.explicitAlias) 1.0 else NepaliPhonetics.phoneticFidelity(part, m.entry.word, m.romanization)
            if (fidelity < 0.82) continue
            out.add(Triple(m.entry.word, m.entry.frequency, fidelity))
        }
        if (out.isEmpty()) return emptyList()
        out.sortWith(
            compareByDescending<Triple<String, Int, Double>> { it.third + 0.35 * frequencyNorm(it.second) }
                .thenBy { it.first },
        )
        return out.take(maxCount)
    }

    private const val SNAP_MIN_FREQ: Int = 80
    private const val SNAP_DOMINANCE_RATIO: Int = 4
    private const val SNAP_DOMINANT_SHORT_CIRCUIT_FREQ: Int = 260
    private const val MAX_COMPOUND_CANDIDATES: Int = 4
}
