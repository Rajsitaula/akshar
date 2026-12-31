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

/*
 * Reproducible evaluation for the voice context-correction second pass on FLEURS Nepali `dev`.
 * Runs the shipped `ShrotaLexiconDecoder.decodeWithRivals`, `ShrotaBoundaryRules`,
 * `NepaliVoiceContextCorrector`, and `NepaliSpeechPostProcessor` (`ShrotaBenchAksharTextStage`).
 * Refuses any non-`dev` split and prints counts and metrics only (never reference sentences).
 * Benchmark only. Nothing here is compiled into the app.
 */

package shrotabench

import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaBoundaryRules
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaCoreLexicon
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaDecodeRequest
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaDecoderConfig
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaHypothesis
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaLexiconDecoder
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaSegment
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaTokenizer
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaVocabularyBound
import dev.patrickgold.florisboard.ime.voice.text.NepaliSpeechPostProcessor
import kotlinx.serialization.json.jsonPrimitive
import org.akshar.linguistics.AksharDictionaryLoader
import org.akshar.linguistics.DevanagariScript
import org.akshar.linguistics.LexiconTier
import org.akshar.linguistics.NepaliCoreLexicon
import org.akshar.linguistics.NepaliOrthography
import org.akshar.linguistics.NepaliVerbForms
import org.akshar.linguistics.NepaliVoiceContextCorrector
import org.akshar.linguistics.NepaliWordForms
import org.akshar.linguistics.lm.AklmFiles
import org.akshar.linguistics.lm.NepaliLanguageModel
import org.akshar.linguistics.lm.NepaliLmText
import org.akshar.linguistics.morph.NepaliMorphology
import org.akshar.linguistics.numbers.NepaliNumberEngine
import java.io.File
import java.io.FileInputStream
import java.util.zip.GZIPInputStream

private const val SIBILANTS = "शषस"
private const val MATRAS = "ािीुूेैोौृ"
private const val HALF_FIRST = "रनमसतकदपलषचजबगटशणधव"
private const val SUBJOINED = "यरवलतथदधनमटठकषसपचछ"
private const val IND_VOWELS = "अआइईउऊएऐओऔ"

private val CONF_GROUPS = listOf(
    "कखगघ", "चछजझ", "टठडढ", "तथदधन", "पफबभम", "रडल", "नलम", "बवम", "शषसछ", "टत", "ठथ", "डद", "ढध", "यणन",
)

private fun stripJoiners(w: String): String =
    w.filter { it != DevanagariScript.ZWJ && it != DevanagariScript.ZWNJ }

private fun homorganicNasal(c: Char): Char? = when (c) {
    in 'क'..'घ' -> 'ङ'
    in 'च'..'झ' -> 'ञ'
    in 'ट'..'ढ' -> 'ण'
    in 'त'..'ध' -> 'न'
    in 'प'..'भ' -> 'म'
    else -> null
}

private fun replaceAt(w: String, i: Int, len: Int, rep: String): String =
    w.substring(0, i) + rep + w.substring(i + len)

private fun charDistance(a: String, b: String): Int {
    var prev = IntArray(b.length + 1) { it }
    var cur = IntArray(b.length + 1)
    for (i in 1..a.length) {
        cur[0] = i
        for (j in 1..b.length) {
            val cost = if (a[i - 1] == b[j - 1]) 0 else 1
            cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + cost)
        }
        val tmp = prev
        prev = cur
        cur = tmp
    }
    return prev[b.length]
}

private fun sameSoundSet(word: String): Set<String> {
    val out = HashSet<String>()
    val w = stripJoiners(word)
    val n = w.length
    out.add(w)
    for (i in 0 until n) {
        val c = w[i]
        when (c) {
            'ि' -> out.add(replaceAt(w, i, 1, "ी"))
            'ी' -> out.add(replaceAt(w, i, 1, "ि"))
            'ु' -> out.add(replaceAt(w, i, 1, "ू"))
            'ू' -> out.add(replaceAt(w, i, 1, "ु"))
            'इ' -> out.add(replaceAt(w, i, 1, "ई"))
            'ई' -> out.add(replaceAt(w, i, 1, "इ"))
            'उ' -> out.add(replaceAt(w, i, 1, "ऊ"))
            'ऊ' -> out.add(replaceAt(w, i, 1, "उ"))
            DevanagariScript.CANDRABINDU -> out.add(replaceAt(w, i, 1, DevanagariScript.ANUSVARA.toString()))
            DevanagariScript.ANUSVARA -> {
                out.add(replaceAt(w, i, 1, DevanagariScript.CANDRABINDU.toString()))
                if (i + 1 < n) {
                    homorganicNasal(w[i + 1])?.let {
                        out.add(replaceAt(w, i, 1, it.toString() + DevanagariScript.VIRAMA))
                    }
                }
            }
            'ब' -> out.add(replaceAt(w, i, 1, "व"))
            'व' -> out.add(replaceAt(w, i, 1, "ब"))
            'ण' -> out.add(replaceAt(w, i, 1, "न"))
            'न' -> out.add(replaceAt(w, i, 1, "ण"))
            'ृ' -> out.add(replaceAt(w, i, 1, "्रि"))
            'ए' -> if (i > 0) out.add(replaceAt(w, i, 1, "ये"))
            'छ' -> out.add(replaceAt(w, i, 1, "क्ष"))
        }
        if (SIBILANTS.indexOf(c) >= 0) for (s in SIBILANTS) if (s != c) out.add(replaceAt(w, i, 1, s.toString()))
        if (i + 2 < n && w[i + 1] == DevanagariScript.VIRAMA && homorganicNasal(w[i + 2]) == c) {
            out.add(replaceAt(w, i, 2, DevanagariScript.ANUSVARA.toString()))
        }
        if (w.startsWith("्रि", i)) out.add(replaceAt(w, i, 3, "ृ"))
        if (w.startsWith("ज्ञ", i)) out.add(replaceAt(w, i, 3, "ग्य"))
        if (w.startsWith("ग्य", i)) out.add(replaceAt(w, i, 3, "ज्ञ"))
        if (i > 0 && w.startsWith("ये", i)) out.add(replaceAt(w, i, 2, "ए"))
        if (w.startsWith("क्ष", i)) out.add(replaceAt(w, i, 3, "छ"))
    }
    if (w.endsWith(DevanagariScript.VIRAMA)) {
        out.add(w.substring(0, n - 1))
    } else if (n >= 2 && DevanagariScript.isConsonant(w[n - 1]) && w[n - 2] != DevanagariScript.VIRAMA) {
        out.add(w + DevanagariScript.VIRAMA)
    }
    return out
}

private fun nearAndAcousticSet(word: String): Set<String> {
    val out = HashSet<String>()
    val w = stripJoiners(word)
    val n = w.length
    for (i in 0 until n) {
        val c = w[i]
        val next = if (i + 1 < n) w[i + 1] else ' '
        if (DevanagariScript.isConsonant(c)) {
            val bare = !DevanagariScript.isDependentVowel(next) &&
                next != DevanagariScript.VIRAMA && next != DevanagariScript.NUKTA
            if (bare) {
                for (m in MATRAS) out.add(replaceAt(w, i + 1, 0, m.toString()))
                if (i + 1 < n) {
                    for (s in SUBJOINED) out.add(replaceAt(w, i + 1, 0, DevanagariScript.VIRAMA.toString() + s))
                }
                if (DevanagariScript.isConsonant(next)) {
                    out.add(replaceAt(w, i + 1, 0, DevanagariScript.VIRAMA.toString()))
                }
            }
            if (i > 0) for (h in HALF_FIRST) out.add(replaceAt(w, i, 0, h.toString() + DevanagariScript.VIRAMA))
            if (next == DevanagariScript.VIRAMA && i + 2 < n && DevanagariScript.isConsonant(w[i + 2])) {
                out.add(replaceAt(w, i, 2, ""))
                out.add(replaceAt(w, i + 1, 1, ""))
            }
            for (g in CONF_GROUPS) if (c in g) for (alt in g) if (alt != c) out.add(replaceAt(w, i, 1, alt.toString()))
            if (i + 1 < n && w[i + 1] == DevanagariScript.VIRAMA) {
                out.add(replaceAt(w, i, 2, ""))
            } else {
                out.add(replaceAt(w, i, 1, ""))
            }
        }
        if (DevanagariScript.isDependentVowel(c)) {
            out.add(replaceAt(w, i, 1, ""))
            for (m in MATRAS) if (m != c) out.add(replaceAt(w, i, 1, m.toString()))
        }
        if (DevanagariScript.isIndependentVowel(c)) {
            for (v in IND_VOWELS) if (v != c) out.add(replaceAt(w, i, 1, v.toString()))
        }
        if (c == DevanagariScript.CANDRABINDU || c == DevanagariScript.ANUSVARA) {
            out.add(replaceAt(w, i, 1, ""))
        } else if (next != DevanagariScript.CANDRABINDU && next != DevanagariScript.ANUSVARA &&
            next != DevanagariScript.VIRAMA && !DevanagariScript.isDependentVowel(next) &&
            (DevanagariScript.isConsonant(c) ||
                DevanagariScript.isDependentVowel(c) ||
                DevanagariScript.isIndependentVowel(c))
        ) {
            out.add(replaceAt(w, i + 1, 0, DevanagariScript.CANDRABINDU.toString()))
            out.add(replaceAt(w, i + 1, 0, DevanagariScript.ANUSVARA.toString()))
        }
    }
    return out
}

private fun isSameSoundEquivalent(a: String, b: String): Boolean {
    val sa = stripJoiners(a)
    val sb = stripJoiners(b)
    if (sa == sb || sb in sameSoundSet(sa)) return true
    fun fold(s: String): String {
        val r = StringBuilder()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            when {
                c == 'ी' -> r.append('ि')
                c == 'ू' -> r.append('ु')
                c == 'ई' -> r.append('इ')
                c == 'ऊ' -> r.append('उ')
                c == 'श' || c == 'ष' -> r.append('स')
                c == 'व' -> r.append('ब')
                c == 'ण' -> r.append('न')
                c == DevanagariScript.CANDRABINDU -> r.append(DevanagariScript.ANUSVARA)
                i + 2 < s.length && s[i + 1] == DevanagariScript.VIRAMA && homorganicNasal(s[i + 2]) == c -> {
                    r.append(DevanagariScript.ANUSVARA)
                    i += 2
                    continue
                }
                else -> r.append(c)
            }
            i++
        }
        if (r.isNotEmpty() && r[r.length - 1] == DevanagariScript.VIRAMA) r.setLength(r.length - 1)
        return r.toString()
    }
    return fold(sa) == fold(sb)
}

private fun isNumberToken(w: String): Boolean =
    w.isNotEmpty() && (
        NepaliWordForms.isNumber(w) ||
            NepaliNumberEngine.isProtected(w) ||
            NepaliNumberEngine.isNumberWord(w) ||
            w.any { it in '0'..'9' || DevanagariScript.isNepaliDigit(it) }
        )

private fun isNameToken(w: String, lexicon: NepaliCoreLexicon, nameWords: Set<String>): Boolean {
    if (w.any { it in 'a'..'z' || it in 'A'..'Z' }) return true
    val clean = stripJoiners(w)
    if (clean in nameWords) return true
    if (lexicon.entry(clean)?.tier == LexiconTier.PROPER_NOUN) return true
    val lemma = NepaliWordForms.describe(clean, lexicon).lemma
    if (lemma != null && (lemma in nameWords || lexicon.entry(lemma)?.tier == LexiconTier.PROPER_NOUN)) return true
    val m = NepaliMorphology.recognise(clean, lexicon, weakRoots = true)
    val root = m.analysis?.root ?: m.weakAnalysis?.root
    return root != null && (root in nameWords || lexicon.entry(root)?.tier == LexiconTier.PROPER_NOUN)
}

private fun isEndingOrAgreement(refW: String, hypW: String, lexicon: NepaliCoreLexicon): Boolean {
    if (!NepaliWordForms.isDevanagariWord(refW) || !NepaliWordForms.isDevanagariWord(hypW)) return false
    val r = stripJoiners(refW)
    val h = stripJoiners(hypW)
    val rInfo = NepaliWordForms.describe(r, lexicon)
    val hInfo = NepaliWordForms.describe(h, lexicon)
    if (rInfo.lemma != null && rInfo.lemma == hInfo.lemma) return true
    val rv = NepaliVerbForms.analyze(r, lexicon)
    val hv = NepaliVerbForms.analyze(h, lexicon)
    if (rv != null && hv != null && rv.infinitive == hv.infinitive) return true
    val rM = NepaliMorphology.recognise(r, lexicon, weakRoots = true)
    val hM = NepaliMorphology.recognise(h, lexicon, weakRoots = true)
    val rRoot = rM.analysis?.root ?: rM.weakAnalysis?.root ?: rInfo.lemma
    val hRoot = hM.analysis?.root ?: hM.weakAnalysis?.root ?: hInfo.lemma
    if (rRoot != null && hRoot != null && rRoot == hRoot) return true
    var lcp = 0
    while (lcp < r.length && lcp < h.length && r[lcp] == h[lcp]) lcp++
    if (lcp >= 3) {
        val rt = r.substring(lcp)
        val ht = h.substring(lcp)
        val endings = NepaliWordForms.POSTPOSITIONS.toSet() + setOf(
            "", "हरू", "हरु", "हरूमा", "हरूको", "हरूले", "हरूलाई", "हरूका", "हरूकी", "हरूबाट",
            "ँ", "ं", "े", "ै", "ो", "ा", "ी", "ि", "ु", "ू", "ौ", "ौँ", "ौं", "ए", "एँ", "यो", "यौ", "यौँ",
            "छ", "छन्", "छु", "छौ", "छौँ", "छिन्", "थियो", "थिए", "थिएँ", "ने", "नु", "दै", "दा", "एर",
            "एको", "एका", "एकी", "न्", "न", "स्", "स", "क", "ल", "म",
        )
        if (rt in endings && ht in endings) return true
        if ((rt.isEmpty() || NepaliOrthography.isPostpositionChain(rt)) &&
            (ht.isEmpty() || NepaliOrthography.isPostpositionChain(ht))
        ) {
            return true
        }
    }
    return false
}

private fun loadNameWords(file: File): Set<String> {
    if (!file.exists()) return emptySet()
    val out = HashSet<String>()
    GZIPInputStream(FileInputStream(file)).bufferedReader().useLines { lines ->
        lines.drop(1).forEach { line ->
            val word = line.substringBefore('\t').trim()
            if (word.isNotEmpty()) out.add(stripJoiners(word))
        }
    }
    return out
}

private fun alignRef(ref: List<String>, hyp: List<String>): Array<String?> {
    val out = arrayOfNulls<String>(ref.size)
    var i = 0
    var j = 0
    for (op in Scoring.align(ref, hyp)) when (op) {
        '=', 'S' -> out[i++] = hyp[j++]
        'D' -> i++
        'I' -> j++
    }
    return out
}

private data class EvalMetrics(
    val werA: Double,
    val werB: Double,
    val werAll: Double,
    val errA: Int,
    val errB: Int,
    val errAll: Int,
    val fixA: Int,
    val harmA: Int,
    val w2wA: Int,
    val fixB: Int,
    val harmB: Int,
    val w2wB: Int,
) {
    fun ratio(f: Int, h: Int): String = if (h == 0) (if (f > 0) "inf" else "0.0") else "%.2f".format(f.toDouble() / h)

    fun passesHalf(f: Int, h: Int, err: Int, baseErr: Int): Boolean =
        err < baseErr && (h == 0 && f > 0 || f >= 5 * h)

    fun row(label: String, baseErrA: Int, baseErrB: Int): String {
        val dA = errA - baseErrA
        val dB = errB - baseErrB
        val fAll = fixA + fixB
        val hAll = harmA + harmB
        val wAll = w2wA + w2wB
        val pass = passesHalf(fixA, harmA, errA, baseErrA) && passesHalf(fixB, harmB, errB, baseErrB)
        return "| $label | $fixA/$harmA/$w2wA (${ratio(fixA, harmA)}) | %.2f (%+d) |"
            .format(werA, dA) +
            " $fixB/$harmB/$w2wB (${ratio(fixB, harmB)}) | %.2f (%+d) | $fAll/$hAll/$wAll (${ratio(fAll, hAll)}) |"
                .format(werB, dB) +
            " %.2f |%s".format(werAll, if (pass) " PASS" else "")
    }
}

private class ClipRecord(
    val clip: Clip,
    val half: String,
    val refWords: List<String>,
    val segments: List<ShrotaSegment>,
    val nbestPerSeg: List<List<Pair<ShrotaHypothesis, String>>>,
    val shippedDecoded: List<ShrotaSegment>,
    val baseLiveAligned: Array<String?>,
    val baseGramAligned: Array<String?>,
)

fun main(args: Array<String>) {
    require(args.size >= 4) {
        "usage: ShrotaContextEvalKt <repoRoot> <fleursDevStore> <fleursRoot> <prunedLmAklm> [extraLmAklm ...]"
    }
    val repoRoot = File(args[0])
    val storeDir = File(args[1])
    val fleursRoot = File(args[2])
    val lmFiles = args.drop(3).map { File(it) }

    val meta = AsrStore.meta(storeDir)
    require(meta.getValue("split").jsonPrimitive.content == "dev") {
        "refusing non-dev store split '${meta.getValue("split").jsonPrimitive.content}'"
    }

    val packDir = File(repoRoot, "app/src/shrota/assets/voice/shrota")
    val tokenizer = ShrotaTokenizer.fromJson(File(packDir, "tokenizer.json").readText())
    val rules = ShrotaBoundaryRules.fromJson(File(packDir, "boundary-rules.v1.json").readText())
    val lexiconFile = File(repoRoot, "app/src/main/assets/ime/dict/ne_NP/akshar_ne_v1.akd")
    val coreLexicon = AksharDictionaryLoader.loadNepaliBinaryLexicon(
        bytes = lexiconFile.readBytes(), base = NepaliCoreLexicon.default(), verifyChecksum = true,
    )
    val shrotaLexicon = ShrotaCoreLexicon { coreLexicon }
    val nameWords = loadNameWords(File(repoRoot, "tools/dict-pipeline/sources/packs/names/names.tsv.gz"))

    val storedClips = AsrStore.read(storeDir, tokenizer.size)
    val dataset = Datasets.load("fleurs:${fleursRoot.path}:dev")
    require(dataset.split == "dev") { "refusing non-dev dataset split '${dataset.split}'" }
    val refs = dataset.clips.associateBy { it.file.name }
    val sentences = refs.values.map { it.sentenceId ?: it.id }.distinct().sorted()
    val halfMap = sentences.withIndex().associate { (i, id) -> id to if (i % 2 == 0) "A" else "B" }

    val textStage = ShrotaBenchAksharTextStage()
    textStage.configure(coreLexicon, emptyMap())

    println("machine: ${Machine.describe()}")
    println("dataset: fleurs-ne_np dev (${storedClips.size} recordings, 5216 reference words)")
    println()

    for ((fileIdx, lmFile) in lmFiles.withIndex()) {
        val model = AklmFiles.map(lmFile)
        val bound = ShrotaVocabularyBound.of(model)
        val decoder = ShrotaLexiconDecoder(
            tokenizer, shrotaLexicon, ShrotaDecoderConfig.LANGUAGE_MODEL, model, prefixBound = bound,
        )

        val records = ArrayList<ClipRecord>(storedClips.size)
        val baseLiveA = Score("liveA")
        val baseLiveB = Score("liveB")
        val baseGramA = Score("gramA")
        val baseGramB = Score("gramB")

        for (stored in storedClips) {
            val refClip = refs.getValue(stored.audioFile)
            val half = halfMap.getValue(refClip.sentenceId ?: refClip.id)
            val refWords = Scoring.words(Scoring.normalize(refClip.scoringRef))
            var prevBase = ""
            var prevShipped = ""
            val segs = ArrayList<ShrotaSegment>()
            val nbestList = ArrayList<List<Pair<ShrotaHypothesis, String>>>()
            val shippedSegs = ArrayList<ShrotaSegment>()

            for (s in stored.segments) {
                val reqBase = ShrotaDecodeRequest(
                    s.logProbs, s.frames, true, s.continuation, s.silenceBeforeMs, prevBase, s.endsWithPause,
                )
                val ctxBase = decoder.contextOf(reqBase)
                val nbest = decoder.decodeNBest(s.logProbs, 0, s.frames, 8, ctxBase, s.endsWithPause)
                val mapped = nbest.map { it to rules.apply(it.text) }
                val top = mapped.firstOrNull()?.second.orEmpty()
                if (top.isNotEmpty()) {
                    segs.add(ShrotaSegment(top, s.silenceBeforeMs, s.continuation))
                    nbestList.add(mapped)
                    prevBase = top
                }

                // Exact shipped worker-thread path: decodeWithRivals -> boundaryRules -> repairText
                val reqShipped = ShrotaDecodeRequest(
                    s.logProbs, s.frames, true, s.continuation, s.silenceBeforeMs, prevShipped, s.endsWithPause,
                )
                val decoded = decoder.decodeWithRivals(reqShipped)
                val topShipped = rules.apply(decoded.text)
                if (topShipped.isNotEmpty()) {
                    val rivals = decoded.rivals.mapNotNull { rv ->
                        val applied = rules.apply(rv.words.joinToString(" "))
                        if (applied.isEmpty() || applied == topShipped) {
                            null
                        } else {
                            NepaliVoiceContextCorrector.Rival(applied.split(' '), rv.scoreGap)
                        }
                    }
                    val repaired = NepaliVoiceContextCorrector.repairText(
                        text = topShipped,
                        contextText = if (s.continuation) prevShipped else "",
                        lexicon = coreLexicon,
                        languageModel = model,
                        rivals = rivals,
                    )
                    shippedSegs.add(ShrotaSegment(repaired, s.silenceBeforeMs, s.continuation))
                    prevShipped = repaired
                }
            }
            val live = segs.joinToString(" ") { it.text }
            val gram = textStage.commit(segs).words
            if (half == "A") {
                baseLiveA.add(refClip.scoringRef, live)
                baseGramA.add(refClip.scoringRef, gram)
            } else {
                baseLiveB.add(refClip.scoringRef, live)
                baseGramB.add(refClip.scoringRef, gram)
            }
            records.add(
                ClipRecord(
                    refClip,
                    half,
                    refWords,
                    segs,
                    nbestList,
                    shippedSegs,
                    alignRef(refWords, Scoring.words(Scoring.normalize(live))),
                    alignRef(refWords, Scoring.words(Scoring.normalize(gram))),
                ),
            )
        }

        fun scoreOutputs(againstLive: Boolean, outputs: List<String>): EvalMetrics {
            val sA = Score("A")
            val sB = Score("B")
            val sAll = Score("all")
            var fA = 0
            var hA = 0
            var wA = 0
            var fB = 0
            var hB = 0
            var wB = 0
            for (idx in records.indices) {
                val rec = records[idx]
                val out = outputs[idx]
                sAll.add(rec.clip.scoringRef, out)
                if (rec.half == "A") sA.add(rec.clip.scoringRef, out) else sB.add(rec.clip.scoringRef, out)
                val baseAl = if (againstLive) rec.baseLiveAligned else rec.baseGramAligned
                val nowAl = alignRef(rec.refWords, Scoring.words(Scoring.normalize(out)))
                for (i in rec.refWords.indices) {
                    val wasR = baseAl[i] == rec.refWords[i]
                    val nowR = nowAl[i] == rec.refWords[i]
                    if (!wasR && nowR) {
                        if (rec.half == "A") fA++ else fB++
                    } else if (wasR && !nowR) {
                        if (rec.half == "A") hA++ else hB++
                    } else if (!wasR && !nowR && baseAl[i] != nowAl[i]) {
                        if (rec.half == "A") wA++ else wB++
                    }
                }
            }
            return EvalMetrics(
                sA.wer, sB.wer, sAll.wer, sA.wordErrors, sB.wordErrors, sAll.wordErrors, fA, hA, wA, fB, hB, wB,
            )
        }

        println("==========================================================================")
        println("MODEL: ${lmFile.name} (${lmFile.length()} bytes, vocab=${model.vocabularySize})")
        println(
            "Baselines: LIVE A=%.2f%% (%d) B=%.2f%% (%d) All=%.2f%% | GRAMMAR A=%.2f%% (%d) B=%.2f%% (%d) All=%.2f%%"
                .format(
                    baseLiveA.wer, baseLiveA.wordErrors, baseLiveB.wer, baseLiveB.wordErrors,
                    100.0 * (baseLiveA.wordErrors + baseLiveB.wordErrors) / 5216,
                    baseGramA.wer, baseGramA.wordErrors, baseGramB.wer, baseGramB.wordErrors,
                    100.0 * (baseGramA.wordErrors + baseGramB.wordErrors) / 5216,
                ),
        )

        if (fileIdx == 0) {
            // Print Step 1 error analysis counts at baseline `grammar` stage (never reference sentences).
            printErrorAnalysis(records, coreLexicon, nameWords)
        }

        // Evaluate shipped worker-thread path (vs grammar and vs live) + text-only post-processor path.
        val shippedLiveOut = records.map { it.shippedDecoded.joinToString(" ") { s -> s.text } }
        val shippedGramOut = records.map { textStage.commit(it.shippedDecoded).words }
        val postWithLm = NepaliSpeechPostProcessor(coreLexicon, languageModel = model)
        val textOnlyOut = records.map { rec ->
            val segs = rec.segments.map {
                ShrotaSegment(postWithLm.process(it.text), it.silenceBeforeMs, it.forcedSplit)
            }
            segs.joinToString(" ") { it.text }
        }
        val twiceChanged = records.count { rec ->
            var prev = ""
            var anyDiff = false
            for (sIdx in rec.shippedDecoded.indices) {
                val seg = rec.shippedDecoded[sIdx]
                val ctx = if (seg.forcedSplit) prev else ""
                val nbest = rec.nbestPerSeg.getOrNull(sIdx).orEmpty()
                val topScore = nbest.firstOrNull()?.first?.score ?: 0.0
                val rivals = nbest.drop(1).mapNotNull { (h, txt) ->
                    val g = topScore - h.score
                    if (g > 1.0 || txt.isEmpty() || txt == seg.text) {
                        null
                    } else {
                        NepaliVoiceContextCorrector.Rival(txt.split(' '), g)
                    }
                }
                val again = NepaliVoiceContextCorrector.repairText(seg.text, ctx, coreLexicon, model, rivals)
                if (again != seg.text) anyDiff = true
                prev = seg.text
            }
            anyDiff
        }
        val postTwiceChanged = records.count { rec ->
            rec.shippedDecoded.any { seg ->
                val once = postWithLm.process(seg.text)
                postWithLm.process(once) != once
            }
        }
        val noLmChanged = records.count { rec ->
            rec.segments.any { seg ->
                NepaliVoiceContextCorrector.repairText(seg.text, "", coreLexicon, null) != seg.text
            }
        }

        println()
        println(
            "| Mode | Half A f/h/w (ratio) | WER A (dErr) | Half B f/h/w (ratio) | WER B (dErr)" +
                " | All f/h/w (ratio) | WER All |",
        )
        println("| --- | --- | --- | --- | --- | --- | --- |")
        println(
            scoreOutputs(false, shippedGramOut)
                .row("Shipped worker+text (vs grammar)", baseGramA.wordErrors, baseGramB.wordErrors),
        )
        println(
            scoreOutputs(true, shippedLiveOut)
                .row("Shipped worker (vs live)", baseLiveA.wordErrors, baseLiveB.wordErrors),
        )
        println(
            scoreOutputs(false, textOnlyOut)
                .row("Text-stage only, no N-best (vs grammar)", baseGramA.wordErrors, baseGramB.wordErrors),
        )
        println()
        println(
            "Idempotency: worker-pass twice changed=$twiceChanged/305, " +
                "post+LM twice changed=$postTwiceChanged/305, no-LM changed=$noLmChanged/305",
        )

        // Cross-validation grid on the shipped NepaliVoiceContextCorrector.Config
        val grid = ArrayList<Pair<String, NepaliVoiceContextCorrector.Config>>()
        for (gap in listOf(1.0, 1.5, 2.0)) {
            for (multi in listOf(false, true)) {
                for (extraMin in listOf(99, 4, 3)) {
                    val cTag = when (extraMin) {
                        99 -> "SN"
                        4 -> "SNAv4"
                        else -> "SNAv3"
                    }
                    val cfg = NepaliVoiceContextCorrector.Config(
                        maxScoreGap = gap,
                        allowMultiWordRivals = multi,
                        minExtraConfusionLetters = extraMin,
                    )
                    grid.add("gap=$gap multi=$multi $cTag" to cfg)
                }
            }
        }
        val gridResults = grid.map { (label, cfg) ->
            val outs = records.map { rec ->
                var prev = ""
                val segs = rec.segments.indices.map { sIdx ->
                    val seg = rec.segments[sIdx]
                    val nbest = rec.nbestPerSeg[sIdx]
                    val topScore = nbest.firstOrNull()?.first?.score ?: 0.0
                    val rivals = nbest.drop(1).mapNotNull { (h, txt) ->
                        val g = topScore - h.score
                        if (g > cfg.maxScoreGap || txt.isEmpty() || txt == seg.text) {
                            null
                        } else {
                            NepaliVoiceContextCorrector.Rival(txt.split(' '), g)
                        }
                    }
                    val rep = NepaliVoiceContextCorrector.repairText(
                        seg.text, if (seg.forcedSplit) prev else "", coreLexicon, model, rivals, config = cfg,
                    )
                    prev = rep
                    ShrotaSegment(rep, seg.silenceBeforeMs, seg.forcedSplit)
                }
                textStage.commit(segs).words
            }
            Triple(label, cfg, scoreOutputs(false, outs))
        }

        val bestOnA = gridResults
            .filter { (_, _, m) -> m.passesHalf(m.fixA, m.harmA, m.errA, baseGramA.wordErrors) }
            .sortedWith(
                compareBy<Triple<String, NepaliVoiceContextCorrector.Config, EvalMetrics>> { it.third.errA }
                    .thenBy { it.third.harmA }
                    .thenBy { it.second.maxScoreGap },
            ).firstOrNull()
        val bestOnB = gridResults
            .filter { (_, _, m) -> m.passesHalf(m.fixB, m.harmB, m.errB, baseGramB.wordErrors) }
            .sortedWith(
                compareBy<Triple<String, NepaliVoiceContextCorrector.Config, EvalMetrics>> { it.third.errB }
                    .thenBy { it.third.harmB }
                    .thenBy { it.second.maxScoreGap },
            ).firstOrNull()

        println()
        println("Cross-validation (18-point grid on NepaliVoiceContextCorrector.Config):")
        bestOnA?.let { (lbl, _, m) ->
            val ok = m.passesHalf(m.fixB, m.harmB, m.errB, baseGramB.wordErrors)
            val row = m.row(lbl, baseGramA.wordErrors, baseGramB.wordErrors)
            println("  Choose on A -> Read on B [${if (ok) "PASS" else "FAIL"}]: $row")
        }
        bestOnB?.let { (lbl, _, m) ->
            val ok = m.passesHalf(m.fixA, m.harmA, m.errA, baseGramA.wordErrors)
            val row = m.row(lbl, baseGramA.wordErrors, baseGramB.wordErrors)
            println("  Choose on B -> Read on A [${if (ok) "PASS" else "FAIL"}]: $row")
        }

        // Measure latency of the shipped NepaliVoiceContextCorrector.repairText alone (5 timed passes after 2 warm-ups)
        repeat(2) {
            for (rec in records) for (sIdx in rec.segments.indices) {
                val seg = rec.segments[sIdx]
                val nbest = rec.nbestPerSeg[sIdx]
                val topScore = nbest.firstOrNull()?.first?.score ?: 0.0
                val rivals = nbest.drop(1).mapNotNull { (h, txt) ->
                    val g = topScore - h.score
                    if (g > 1.0 || txt.isEmpty() || txt == seg.text) {
                        null
                    } else {
                        NepaliVoiceContextCorrector.Rival(txt.split(' '), g)
                    }
                }
                NepaliVoiceContextCorrector.repairText(seg.text, "", coreLexicon, model, rivals)
            }
        }
        val timesUs = ArrayList<Double>(318 * 5)
        repeat(5) {
            for (rec in records) {
                var prev = ""
                for (sIdx in rec.segments.indices) {
                    val seg = rec.segments[sIdx]
                    val nbest = rec.nbestPerSeg[sIdx]
                    val topScore = nbest.firstOrNull()?.first?.score ?: 0.0
                    val rivals = nbest.drop(1).mapNotNull { (h, txt) ->
                        val g = topScore - h.score
                        if (g > 1.0 || txt.isEmpty() || txt == seg.text) {
                            null
                        } else {
                            NepaliVoiceContextCorrector.Rival(txt.split(' '), g)
                        }
                    }
                    val t0 = System.nanoTime()
                    val rep = NepaliVoiceContextCorrector.repairText(
                        seg.text, if (seg.forcedSplit) prev else "", coreLexicon, model, rivals,
                    )
                    timesUs.add((System.nanoTime() - t0) / 1000.0)
                    prev = rep
                }
            }
        }
        timesUs.sort()
        fun pct(p: Double) = timesUs[minOf(timesUs.size - 1, (p * timesUs.size).toInt())]
        println()
        println(
            "Second-pass latency (shipped DEFAULT, 5 timed passes after 2 warm-ups, n=${timesUs.size}): " +
                "mean=%.1f us, p50=%.1f us, p95=%.1f us, p99=%.1f us, max=%.1f us"
                    .format(timesUs.average(), pct(0.50), pct(0.95), pct(0.99), timesUs.last()),
        )
        println()
    }
}

private fun printErrorAnalysis(
    records: List<ClipRecord>,
    lexicon: NepaliCoreLexicon,
    nameWords: Set<String>,
) {
    class Counts(var total: Int = 0, var inNbest: Int = 0, var oneConf: Int = 0)
    val kinds = linkedMapOf(
        "non_word" to Counts(),
        "real_word_wrong_for_context" to Counts(),
        "split_or_merged" to Counts(),
        "ending_or_agreement" to Counts(),
        "name" to Counts(),
        "number" to Counts(),
        "spelling_variant" to Counts(),
        "deletion_other" to Counts(),
        "insertion_other" to Counts(),
    )
    for (rec in records) {
        val ref = rec.refWords
        val hyp = Scoring.words(Scoring.normalize(rec.segments.joinToString(" ") { it.text }))
        val ops = Scoring.align(ref, hyp)
        val nbestBag = HashSet<String>()
        for (nb in rec.nbestPerSeg) {
            for ((_, txt) in nb) for (w in Scoring.words(Scoring.normalize(txt))) nbestBag.add(w)
        }

        var i = 0
        var j = 0
        var k = 0
        while (k < ops.size) {
            if (ops[k] == '=') {
                i++
                j++
                k++
                continue
            }
            val startI = i
            val startJ = j
            val regRef = ArrayList<String>()
            val regHyp = ArrayList<String>()
            val regOps = ArrayList<Char>()
            while (k < ops.size && ops[k] != '=') {
                regOps.add(ops[k])
                when (ops[k]) {
                    'S' -> {
                        regRef.add(ref[i++])
                        regHyp.add(hyp[j++])
                    }
                    'D' -> regRef.add(ref[i++])
                    'I' -> regHyp.add(hyp[j++])
                }
                k++
            }
            val jr = stripJoiners(regRef.joinToString(""))
            val jh = stripJoiners(regHyp.joinToString(""))
            val splitMerge = regRef.isNotEmpty() && regHyp.isNotEmpty() && (
                ((regRef.size != regHyp.size || regRef.size >= 2) && jr == jh) ||
                    (regRef.size != regHyp.size && jr.length >= 4 && charDistance(jr, jh) <= 2)
                )
            if (splitMerge) {
                val c = kinds.getValue("split_or_merged")
                c.total += regOps.size
                if (regRef.all { it in nbestBag }) c.inNbest += regOps.size
                continue
            }
            var ri = startI
            var hj = startJ
            for (op in regOps) when (op) {
                'S' -> {
                    val rW = ref[ri]
                    val hW = hyp[hj]
                    val key = when {
                        isNumberToken(rW) || isNumberToken(hW) -> "number"
                        isNameToken(rW, lexicon, nameWords) -> "name"
                        isSameSoundEquivalent(rW, hW) -> "spelling_variant"
                        isEndingOrAgreement(rW, hW, lexicon) -> "ending_or_agreement"
                        !NepaliWordForms.isKnown(hW, lexicon) -> "non_word"
                        else -> "real_word_wrong_for_context"
                    }
                    val c = kinds.getValue(key)
                    c.total++
                    if (rW in nbestBag) c.inNbest++
                    val rc = stripJoiners(rW)
                    val hc = stripJoiners(hW)
                    if (rc in sameSoundSet(hc) || rc in nearAndAcousticSet(hc) || charDistance(rc, hc) <= 1) c.oneConf++
                    ri++
                    hj++
                }
                'D' -> {
                    val rW = ref[ri]
                    val key = when {
                        isNumberToken(rW) -> "number"
                        isNameToken(rW, lexicon, nameWords) -> "name"
                        else -> "deletion_other"
                    }
                    val c = kinds.getValue(key)
                    c.total++
                    if (rW in nbestBag) c.inNbest++
                    ri++
                }
                'I' -> {
                    val hW = hyp[hj]
                    val key = if (isNumberToken(hW)) "number" else "insertion_other"
                    kinds.getValue(key).total++
                    hj++
                }
            }
        }
    }
    println()
    println("Error breakdown at live stage (pack active, counts only):")
    println("| Error kind | Count | In kept 8-best | One acoustic confusion away |")
    println("| --- | ---: | ---: | ---: |")
    var sTot = 0
    var sNb = 0
    var sConf = 0
    for ((k, c) in kinds) {
        sTot += c.total
        sNb += c.inNbest
        sConf += c.oneConf
        println("| $k | ${c.total} | ${c.inNbest} | ${c.oneConf} |")
    }
    println("| **Total** | **$sTot** | **$sNb** | **$sConf** |")
}
