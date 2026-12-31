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

package org.akshar.bench

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.akshar.linguistics.CandidateUse
import org.akshar.linguistics.DevanagariScript
import org.akshar.linguistics.EnglishWordEngine
import org.akshar.linguistics.LexiconFeature
import org.akshar.linguistics.NepaliCoreLexicon
import org.akshar.linguistics.RomanizedNepaliTransliterator
import org.akshar.linguistics.TransliterationCandidate
import org.akshar.linguistics.UserLexiconOverlay
import org.akshar.linguistics.morph.NepaliMorphology
import java.io.File
import java.text.Normalizer
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Pure-Kotlin mirror of Akshar's glide matcher and swipe typing policy from
 * `app/src/main/kotlin/dev/patrickgold/florisboard/ime/text/gestures/GlideGestureMatcher.kt` and
 * `AksharSwipeTypingPolicy.kt`, stripped only of Android UI/Subtype imports so it runs under
 * `-Pakshar.kmpOnly=true` without the Android SDK.
 */
data class BenchGlideKeyGeometry(
    val code: Int,
    val centerX: Float,
    val centerY: Float,
    val width: Float,
    val height: Float,
)

data class BenchScoredGlideHypothesis(
    val word: String,
    val geometricScore: Double,
)

data class BenchResolvedGlideCandidate(
    val text: String,
    val confidence: Double,
    val isAutoCommit: Boolean,
    val isVerbatim: Boolean,
)

data class BenchGlideTrace(
    val capturedKeyPath: String?,
    val chosenRomanToken: String?,
    val primaryCommitText: String?,
    val candidates: List<BenchResolvedGlideCandidate>,
)

class BenchGlideGesturePath(
    private val xs: FloatArray = FloatArray(MAX_SIZE),
    private val ys: FloatArray = FloatArray(MAX_SIZE),
    private var size: Int = 0,
) {
    companion object {
        const val MAX_SIZE: Int = 500

        fun distance(x1: Float, y1: Float, x2: Float, y2: Float): Float {
            return sqrt((x1 - x2).pow(2) + (y1 - y2).pow(2))
        }

        fun generateIdealPaths(
            word: String,
            keysByCode: Map<Int, BenchGlideKeyGeometry>,
        ): List<BenchGlideGesturePath> {
            val ideal = BenchGlideGesturePath()
            val idealWithLoops = BenchGlideGesturePath()
            var previousLetter = '\u0000'
            var hasLoops = false

            for (c in word) {
                val lc = Character.toLowerCase(c)
                var key = keysByCode[lc.code]
                if (key == null) {
                    val baseChar = Normalizer.normalize(lc.toString(), Normalizer.Form.NFD)[0]
                    key = keysByCode[baseChar.code] ?: continue
                }
                if (previousLetter == lc) {
                    val dx = key.width / 4.0f
                    val dy = key.height / 4.0f
                    idealWithLoops.addPoint(key.centerX + dx, key.centerY + dy)
                    idealWithLoops.addPoint(key.centerX + dx, key.centerY - dy)
                    idealWithLoops.addPoint(key.centerX - dx, key.centerY - dy)
                    idealWithLoops.addPoint(key.centerX - dx, key.centerY + dy)
                    hasLoops = true
                    ideal.addPoint(key.centerX, key.centerY)
                } else {
                    ideal.addPoint(key.centerX, key.centerY)
                    idealWithLoops.addPoint(key.centerX, key.centerY)
                }
                previousLetter = lc
            }
            return if (hasLoops) listOf(ideal, idealWithLoops) else listOf(ideal)
        }
    }

    val isEmpty: Boolean get() = size == 0
    val pointCount: Int get() = size

    fun addPoint(x: Float, y: Float) {
        if (size >= MAX_SIZE) return
        xs[size] = x
        ys[size] = y
        size += 1
    }

    fun resample(numPoints: Int): BenchGlideGesturePath {
        val out = BenchGlideGesturePath()
        if (size == 0 || numPoints <= 0) return out
        val cumulative = FloatArray(size)
        var totalLength = 0.0f
        for (i in 1 until size) {
            totalLength += distance(xs[i - 1], ys[i - 1], xs[i], ys[i])
            cumulative[i] = totalLength
        }
        if (size == 1 || totalLength < 1e-4f) {
            for (i in 0 until numPoints) out.addPoint(xs[0], ys[0])
            return out
        }
        if (numPoints == 1) {
            out.addPoint(xs[0], ys[0])
            return out
        }
        val step = totalLength / (numPoints - 1)
        var seg = 0
        for (k in 0 until numPoints) {
            val target = if (k == numPoints - 1) totalLength else step * k
            while (seg + 1 < size - 1 && cumulative[seg + 1] < target) seg++
            val d0 = cumulative[seg]
            val segLen = cumulative[seg + 1] - d0
            val t = if (segLen < 1e-6f) 0.0f else ((target - d0) / segLen).coerceIn(0.0f, 1.0f)
            val x = xs[seg] + (xs[seg + 1] - xs[seg]) * t
            val y = ys[seg] + (ys[seg + 1] - ys[seg]) * t
            out.addPoint(x, y)
        }
        return out
    }

    fun normalizeByBoxSide(): BenchGlideGesturePath {
        val normalized = BenchGlideGesturePath()
        if (size == 0) return normalized
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        for (i in 0 until size) {
            maxX = max(xs[i], maxX)
            maxY = max(ys[i], maxY)
            minX = min(xs[i], minX)
            minY = min(ys[i], minY)
        }
        val width = maxX - minX
        val height = maxY - minY
        val longestSide = max(max(width, height), 0.00001f)
        val centroidX = (width / 2f + minX) / longestSide
        val centroidY = (height / 2f + minY) / longestSide
        for (i in 0 until size) {
            normalized.addPoint(xs[i] / longestSide - centroidX, ys[i] / longestSide - centroidY)
        }
        return normalized
    }

    fun getFirstX(): Float = xs.getOrElse(0) { 0f }
    fun getFirstY(): Float = ys.getOrElse(0) { 0f }
    fun getLastX(): Float = xs.getOrElse(size - 1) { 0f }
    fun getLastY(): Float = ys.getOrElse(size - 1) { 0f }
    fun getX(i: Int): Float = xs.getOrElse(i) { 0f }
    fun getY(i: Int): Float = ys.getOrElse(i) { 0f }

    fun getLength(): Float {
        var length = 0f
        for (i in 1 until size) {
            length += distance(xs[i - 1], ys[i - 1], xs[i], ys[i])
        }
        return length
    }
}

class BenchGlideGestureMatcher(
    keys: List<BenchGlideKeyGeometry>,
    words: List<String>,
    private val frequencyProvider: (String) -> Double,
) {
    companion object {
        private const val PRUNING_LENGTH_THRESHOLD = 8.42
        private const val SAMPLING_POINTS = 200
        private const val SHAPE_STD = 16.0
        private const val LOCATION_STD = 0.38
        private const val EXTREMITY_STD = 0.55
        private const val FREQ_WEIGHT = 0.45
        private const val SCORE_TEMPERATURE = 3.0
        private const val OOV_FALLBACK_PRIOR = 0.06
        private const val RDP_EPSILON_FACTOR = 0.42f
        private const val MIN_CORNER_COS = 0.85f
    }

    val letterKeys: List<BenchGlideKeyGeometry>
    val keysByCode: Map<Int, BenchGlideKeyGeometry>
    val keyRadius: Float
    private val wordTree: Map<Pair<Int, Int>, List<String>>
    private val cachedIdealLength = ConcurrentHashMap<String, Float>()

    init {
        val filtered = ArrayList<BenchGlideKeyGeometry>(keys.size)
        val byCode = HashMap<Int, BenchGlideKeyGeometry>(keys.size * 2)
        for (k in keys) {
            if (k.width <= 0f || k.height <= 0f) continue
            val lc = Character.toLowerCase(k.code)
            if (!Character.isLetter(lc)) continue
            val normalized = if (lc == k.code) k else k.copy(code = lc)
            if (lc !in byCode) {
                byCode[lc] = normalized
                filtered.add(normalized)
            }
        }
        letterKeys = filtered
        keysByCode = byCode
        val medianWidth = medianOf(filtered.map { it.width })
        val medianHeight = medianOf(filtered.map { it.height })
        keyRadius = min(medianWidth, medianHeight)

        val tree = HashMap<Pair<Int, Int>, ArrayList<String>>(512)
        for (word in words) {
            val pair = firstLastKeyPair(word, byCode) ?: continue
            tree.getOrPut(pair) { ArrayList() }.add(word)
        }
        wordTree = tree
    }

    val isReady: Boolean get() = letterKeys.isNotEmpty() && keyRadius > 0f && wordTree.isNotEmpty()

    fun extractKeyPath(gesture: BenchGlideGesturePath): String? {
        val n = gesture.pointCount
        if (n == 0 || letterKeys.isEmpty() || keyRadius <= 0f) return null
        val sx = FloatArray(n)
        val sy = FloatArray(n)
        sx[0] = gesture.getX(0)
        sy[0] = gesture.getY(0)
        for (i in 1 until n - 1) {
            sx[i] = 0.2f * gesture.getX(i - 1) + 0.6f * gesture.getX(i) + 0.2f * gesture.getX(i + 1)
            sy[i] = 0.2f * gesture.getY(i - 1) + 0.6f * gesture.getY(i) + 0.2f * gesture.getY(i + 1)
        }
        if (n > 1) {
            sx[n - 1] = gesture.getX(n - 1)
            sy[n - 1] = gesture.getY(n - 1)
        }
        val rdp = rdpIndices(sx, sy, n, epsilon = RDP_EPSILON_FACTOR * keyRadius)
        if (rdp.isEmpty()) return null

        val corners = ArrayList<Int>(rdp.size)
        corners.add(rdp[0])
        for (k in 1 until rdp.size - 1) {
            val prevIdx = corners[corners.lastIndex]
            val curIdx = rdp[k]
            val nextIdx = rdp[k + 1]
            val v1x = sx[curIdx] - sx[prevIdx]
            val v1y = sy[curIdx] - sy[prevIdx]
            val v2x = sx[nextIdx] - sx[curIdx]
            val v2y = sy[nextIdx] - sy[curIdx]
            val l1 = sqrt(v1x * v1x + v1y * v1y)
            val l2 = sqrt(v2x * v2x + v2y * v2y)
            if (l1 < 1e-4f || l2 < 1e-4f) continue
            val cosAngle = ((v1x * v2x + v1y * v2y) / (l1 * l2)).coerceIn(-1.0f, 1.0f)
            if (cosAngle <= MIN_CORNER_COS) corners.add(curIdx)
        }
        if (rdp.size > 1 && corners[corners.lastIndex] != rdp[rdp.lastIndex]) {
            corners.add(rdp[rdp.lastIndex])
        }

        val sb = StringBuilder(corners.size)
        for (idx in corners) {
            val code = findClosestKeyCode(sx[idx], sy[idx]) ?: continue
            if (code !in 'a'.code..'z'.code) continue
            val ch = code.toChar()
            if (sb.isEmpty() || sb[sb.length - 1] != ch) sb.append(ch)
        }
        val token = sb.toString()
        return token.takeIf { it.length in 2..20 }
    }

    fun match(
        gesture: BenchGlideGesturePath,
        maxSuggestionCount: Int,
        includeKeyPathFallback: Boolean = false,
        precomputedKeyPath: String? = null,
    ): List<BenchScoredGlideHypothesis> {
        if (gesture.isEmpty || maxSuggestionCount <= 0 || !isReady) return emptyList()
        val userGesture = gesture.resample(SAMPLING_POINTS)
        if (userGesture.isEmpty) return emptyList()
        val normalizedUser = userGesture.normalizeByBoxSide()
        val userFirstX = gesture.getFirstX()
        val userFirstY = gesture.getFirstY()
        val userLastX = gesture.getLastX()
        val userLastY = gesture.getLastY()
        val userLength = gesture.getLength()

        val startKeys = findNClosestKeyCodes(userFirstX, userFirstY, 2)
        val endKeys = findNClosestKeyCodes(userLastX, userLastY, 2)

        val seenWords = HashSet<String>(256)
        val remainingWords = ArrayList<String>(256)
        val maxLenDiff = PRUNING_LENGTH_THRESHOLD * keyRadius

        for (sk in startKeys) {
            for (ek in endKeys) {
                val bucket = wordTree[sk to ek] ?: continue
                for (word in bucket) {
                    if (!seenWords.add(word)) continue
                    val idealLen = cachedIdealLength.getOrPut(word) {
                        val paths = BenchGlideGesturePath.generateIdealPaths(word, keysByCode)
                        paths.firstOrNull()?.getLength() ?: 0f
                    }
                    if (abs(userLength - idealLen) < maxLenDiff) {
                        remainingWords.add(word)
                    } else if (hasConsecutiveDuplicate(word)) {
                        val paths = BenchGlideGesturePath.generateIdealPaths(word, keysByCode)
                        if (paths.size > 1 && abs(userLength - paths[1].getLength()) < maxLenDiff) {
                            remainingWords.add(word)
                        }
                    }
                }
            }
        }

        val locSigma = (LOCATION_STD * keyRadius).coerceAtLeast(1.0)
        val extSigma = (EXTREMITY_STD * keyRadius).coerceAtLeast(1.0)
        val candidates = ArrayList<String>(maxSuggestionCount + 1)
        val candidateLogScores = ArrayList<Double>(maxSuggestionCount + 1)

        fun insertScored(word: String, logScore: Double) {
            if (!logScore.isFinite()) return
            var insertIndex = 0
            var duplicateIndex = Int.MAX_VALUE
            while (insertIndex < candidateLogScores.size && candidateLogScores[insertIndex] >= logScore) {
                if (candidates[insertIndex].contentEquals(word)) duplicateIndex = insertIndex
                insertIndex++
            }
            if (insertIndex < maxSuggestionCount && insertIndex <= duplicateIndex) {
                if (duplicateIndex < Int.MAX_VALUE) {
                    candidateLogScores.removeAt(duplicateIndex)
                    candidates.removeAt(duplicateIndex)
                } else {
                    val laterDup = candidates.indexOf(word)
                    if (laterDup >= 0) {
                        candidateLogScores.removeAt(laterDup)
                        candidates.removeAt(laterDup)
                    }
                }
                candidateLogScores.add(insertIndex, logScore)
                candidates.add(insertIndex, word)
                if (candidateLogScores.size > maxSuggestionCount) {
                    candidateLogScores.removeAt(maxSuggestionCount)
                    candidates.removeAt(maxSuggestionCount)
                }
            }
        }

        fun evaluateWord(word: String, wordWeight: Double) {
            val idealPaths = BenchGlideGesturePath.generateIdealPaths(word, keysByCode)
            val freq = max(255.0 * wordWeight, 0.01)
            val logFreq = FREQ_WEIGHT * ln(freq)
            for (ideal in idealPaths) {
                if (ideal.isEmpty) continue
                val wordGesture = ideal.resample(SAMPLING_POINTS)
                if (wordGesture.isEmpty) continue
                val normalizedIdeal = wordGesture.normalizeByBoxSide()
                val shapeDist = calcShapeDistance(normalizedIdeal, normalizedUser).toDouble()
                val locDist = calcLocationDistance(wordGesture, userGesture).toDouble()
                if (!shapeDist.isFinite() || !locDist.isFinite()) continue
                val startDist = BenchGlideGesturePath.distance(
                    ideal.getFirstX(), ideal.getFirstY(), userFirstX, userFirstY,
                ).toDouble()
                val endDist = BenchGlideGesturePath.distance(
                    ideal.getLastX(), ideal.getLastY(), userLastX, userLastY,
                ).toDouble()
                val logShape = -0.5 * (shapeDist / SHAPE_STD).pow(2.0)
                val logLoc = -0.5 * (locDist / locSigma).pow(2.0)
                val logExt = -0.5 * (startDist / extSigma).pow(2.0) -
                    0.5 * (endDist / extSigma).pow(2.0)
                insertScored(word, logShape + logLoc + logExt + logFreq)
            }
        }

        for (i in remainingWords.indices) {
            val word = remainingWords[i]
            evaluateWord(word, frequencyProvider(word))
        }
        if (includeKeyPathFallback) {
            val fallback = precomputedKeyPath ?: extractKeyPath(gesture)
            if (fallback != null && fallback !in seenWords && fallback.all { it.code in keysByCode }) {
                evaluateWord(fallback, OOV_FALLBACK_PRIOR)
            }
        }
        if (candidates.isEmpty()) return emptyList()
        val bestLog = candidateLogScores.first()
        return candidates.indices.map { idx ->
            val rel = exp((candidateLogScores[idx] - bestLog) / SCORE_TEMPERATURE).coerceIn(0.05, 1.0)
            BenchScoredGlideHypothesis(word = candidates[idx], geometricScore = rel)
        }
    }

    private fun findClosestKeyCode(x: Float, y: Float): Int? {
        var bestCode: Int? = null
        var bestDistSq = Float.POSITIVE_INFINITY
        for (key in letterKeys) {
            val dx = key.centerX - x
            val dy = key.centerY - y
            val dSq = dx * dx + dy * dy
            if (dSq < bestDistSq) {
                bestDistSq = dSq
                bestCode = key.code
            }
        }
        return bestCode
    }

    private fun findNClosestKeyCodes(x: Float, y: Float, n: Int): IntArray {
        val count = min(n, letterKeys.size)
        if (count <= 0) return IntArray(0)
        val bestCodes = IntArray(count)
        val bestDists = FloatArray(count) { Float.POSITIVE_INFINITY }
        for (key in letterKeys) {
            val dx = key.centerX - x
            val dy = key.centerY - y
            val dSq = dx * dx + dy * dy
            var pos = -1
            for (j in 0 until count) {
                if (dSq < bestDists[j]) {
                    pos = j
                    break
                }
            }
            if (pos >= 0) {
                for (j in count - 1 downTo pos + 1) {
                    bestDists[j] = bestDists[j - 1]
                    bestCodes[j] = bestCodes[j - 1]
                }
                bestDists[pos] = dSq
                bestCodes[pos] = key.code
            }
        }
        return bestCodes
    }

    private fun calcLocationDistance(g1: BenchGlideGesturePath, g2: BenchGlideGesturePath): Float {
        var total = 0.0f
        for (i in 0 until SAMPLING_POINTS) {
            total += abs(g1.getX(i) - g2.getX(i)) + abs(g1.getY(i) - g2.getY(i))
        }
        return total / SAMPLING_POINTS / 2.0f
    }

    private fun calcShapeDistance(g1: BenchGlideGesturePath, g2: BenchGlideGesturePath): Float {
        var total = 0.0f
        for (i in 0 until SAMPLING_POINTS) {
            total += BenchGlideGesturePath.distance(g1.getX(i), g1.getY(i), g2.getX(i), g2.getY(i))
        }
        return total
    }

    private fun firstLastKeyPair(word: String, byCode: Map<Int, BenchGlideKeyGeometry>): Pair<Int, Int>? {
        if (word.isEmpty()) return null
        val firstBase = Normalizer.normalize(Character.toLowerCase(word[0]).toString(), Normalizer.Form.NFD)[0]
        val lastBase = Normalizer.normalize(
            Character.toLowerCase(word[word.length - 1]).toString(),
            Normalizer.Form.NFD,
        )[0]
        val firstKey = byCode[firstBase.code] ?: return null
        val lastKey = byCode[lastBase.code] ?: return null
        return firstKey.code to lastKey.code
    }

    private fun hasConsecutiveDuplicate(word: String): Boolean {
        for (i in 1 until word.length) {
            if (word[i] == word[i - 1]) return true
        }
        return false
    }

    private fun medianOf(values: List<Float>): Float {
        if (values.isEmpty()) return 0f
        val sorted = values.sorted()
        return sorted[sorted.size / 2]
    }

    private fun rdpIndices(xs: FloatArray, ys: FloatArray, n: Int, epsilon: Float): IntArray {
        if (n <= 2) return IntArray(n) { it }
        val keep = BooleanArray(n)
        keep[0] = true
        keep[n - 1] = true
        val stackLo = IntArray(n * 2)
        val stackHi = IntArray(n * 2)
        var top = 0
        stackLo[top] = 0
        stackHi[top] = n - 1
        top++
        while (top > 0) {
            top--
            val lo = stackLo[top]
            val hi = stackHi[top]
            if (hi <= lo + 1) continue
            val ax = xs[lo]
            val ay = ys[lo]
            val bx = xs[hi]
            val by = ys[hi]
            var maxDist = -1.0f
            var maxIdx = -1
            for (i in lo + 1 until hi) {
                val d = pointToSegmentDistance(xs[i], ys[i], ax, ay, bx, by)
                if (d > maxDist) {
                    maxDist = d
                    maxIdx = i
                }
            }
            if (maxDist > epsilon && maxIdx > lo) {
                keep[maxIdx] = true
                stackLo[top] = lo
                stackHi[top] = maxIdx
                top++
                stackLo[top] = maxIdx
                stackHi[top] = hi
                top++
            }
        }
        var count = 0
        for (i in 0 until n) if (keep[i]) count++
        val result = IntArray(count)
        var pos = 0
        for (i in 0 until n) if (keep[i]) result[pos++] = i
        return result
    }

    private fun pointToSegmentDistance(
        px: Float,
        py: Float,
        ax: Float,
        ay: Float,
        bx: Float,
        by: Float,
    ): Float {
        val vx = bx - ax
        val vy = by - ay
        val wx = px - ax
        val wy = py - ay
        val lenSq = vx * vx + vy * vy
        if (lenSq < 1e-6f) return sqrt(wx * wx + wy * wy)
        val t = ((wx * vx + wy * vy) / lenSq).coerceIn(0.0f, 1.0f)
        val projX = ax + t * vx
        val projY = ay + t * vy
        val dx = px - projX
        val dy = py - projY
        return sqrt(dx * dx + dy * dy)
    }
}

object BenchSwipePolicy {
    private const val KEYBOARD_WIDTH = 1080.0f
    private const val ROW_HEIGHT = 140.0f
    private const val KEY_MARGIN_H = 8.0f
    private const val KEY_MARGIN_V = 10.0f
    const val DEFAULT_MAX_GLIDE_LEXICON_ENTRIES: Int = 32_000

    private val COMMON_CODE_SWITCH_GLIDE_WORDS: List<String> = listOf(
        "office", "meeting", "phone", "message", "school", "college", "hospital", "photo",
        "video", "time", "sorry", "thanks", "thank", "please", "hello", "good", "morning",
        "night", "today", "tomorrow", "friend", "family", "work", "call", "send", "email",
        "bank", "taxi", "hotel", "room", "water", "tea", "coffee", "food", "happy",
        "birthday", "love", "okay", "wait", "come", "home", "market", "doctor", "police",
        "mobile", "internet", "wifi", "charge", "battery", "ticket", "flight", "airport",
        "number", "address", "check", "confirm", "update", "project", "report", "exam",
        "class", "sir", "madam", "brother", "sister", "uncle", "aunty", "best", "congrats",
        "welcome", "bye", "later", "nepal", "kathmandu", "pokhara", "lalitpur", "bhaktapur",
    )

    private val NON_VERB_INFINITIVES: Set<String> = setOf(
        "प्रश्न", "साउन", "रत्न", "यत्न", "प्रयत्न", "विघ्न", "मग्न", "लग्न",
    )

    private val PRODUCTIVE_VERB_SUFFIXES: List<Pair<String, Double>> = listOf(
        "era" to 0.94, "eko" to 0.95, "eki" to 0.88, "eka" to 0.90,
        "dai" to 0.92, "yo" to 0.92, "ne" to 0.92, "nu" to 0.92, "na" to 0.90,
        "chha" to 0.92, "chhu" to 0.92, "xa" to 0.90, "xu" to 0.90,
        "nus" to 0.88, "nuhos" to 0.88, "ena" to 0.88, "daina" to 0.88,
    )

    fun loadQwertyLayout(layoutFile: File): List<BenchGlideKeyGeometry> {
        val rows = Json.parseToJsonElement(layoutFile.readText(Charsets.UTF_8)).jsonArray
        val keys = ArrayList<BenchGlideKeyGeometry>(40)
        val unitW = KEYBOARD_WIDTH / 10.0f
        // Include a digit row at y=0..ROW_HEIGHT to match RomanizedNepaliGlideRegressionTest
        for (col in 0 until 10) {
            keys.add(
                BenchGlideKeyGeometry(
                    code = '0'.code + col,
                    centerX = (col + 0.5f) * unitW,
                    centerY = ROW_HEIGHT / 2.0f,
                    width = unitW - KEY_MARGIN_H,
                    height = ROW_HEIGHT - KEY_MARGIN_V,
                ),
            )
        }
        val rowOffsets = floatArrayOf(0.0f, 0.5f, 1.5f)
        for (rowIdx in 0 until min(3, rows.size)) {
            val row = rows[rowIdx].jsonArray
            val yCenter = (rowIdx + 1) * ROW_HEIGHT + ROW_HEIGHT / 2.0f
            val offset = rowOffsets[rowIdx]
            for (colIdx in row.indices) {
                val lower = row[colIdx].jsonObject["lower"]?.jsonObject ?: continue
                val code = lower["code"]?.jsonPrimitive?.intOrNull ?: continue
                keys.add(
                    BenchGlideKeyGeometry(
                        code = code,
                        centerX = (offset + colIdx + 0.5f) * unitW,
                        centerY = yCenter,
                        width = unitW - KEY_MARGIN_H,
                        height = ROW_HEIGHT - KEY_MARGIN_V,
                    ),
                )
            }
        }
        return keys
    }

    fun buildRomanizedGlideVocabulary(
        lexicon: NepaliCoreLexicon,
        englishEngine: EnglishWordEngine,
        maxLexiconEntries: Int = DEFAULT_MAX_GLIDE_LEXICON_ENTRIES,
        maxEnglishWords: Int = 4_000,
    ): Map<String, Double> {
        val vocab = LinkedHashMap<String, Double>(32_000)

        fun putIfBetter(rawToken: String, weight: Double) {
            val token = rawToken.trim().lowercase()
            if (token.length !in 2..20) return
            for (i in token.indices) {
                if (token[i] !in 'a'..'z') return
            }
            val clamped = weight.coerceIn(0.05, 1.0)
            val existing = vocab[token]
            if (existing == null || clamped > existing) vocab[token] = clamped
        }

        val starterWords = HashSet<String>(lexicon.entries.size * 2)
        for (entry in lexicon.entries) {
            if (entry.isPossiblyOffensive) continue
            starterWords.add(entry.word)
            val mergedFreq = maxOf(entry.frequency, lexicon.frequencyOf(entry.word))
            val baseWeight = calibrateWeight(mergedFreq, isStarterCore = true)
            for (alias in entry.aliases) {
                putIfBetter(alias, baseWeight)
                val single = collapseLongVowels(alias)
                if (single != alias) putIfBetter(single, baseWeight)
            }
            val roman = lexicon.romanizationOf(entry.word)
            if (!roman.isNullOrEmpty()) {
                forEachSwipeSpelling(roman, baseWeight * 0.96, entry.word, richVariants = true, ::putIfBetter)
            }
            val verbStem = extractCuratedVerbStem(entry.word)
            if (verbStem != null) {
                val stemRoman = collapseLongVowels(RomanizedNepaliTransliterator.romanizeDevanagari(verbStem))
                    .let { r ->
                        if (r.length >= 3 && r.endsWith('a') && !verbStem.endsWith(DevanagariScript.VOWEL_SIGN_AA)) {
                            r.dropLast(1)
                        } else {
                            r
                        }
                    }
                if (stemRoman.length >= 2 && stemRoman.all { it in 'a'..'z' }) {
                    val inflBase = baseWeight * 0.92
                    val stems = ArrayList<String>(3)
                    stems.add(stemRoman)
                    if (stemRoman.contains("ph")) stems.add(stemRoman.replace("ph", "f"))
                    if (stemRoman.contains("chh")) {
                        stems.add(stemRoman.replace("chh", "ch"))
                        stems.add(stemRoman.replace("chh", "x"))
                    }
                    if (stemRoman.startsWith("bh") && stemRoman.length >= 3) stems.add("v" + stemRoman.substring(2))
                    for (sf in stems) {
                        for ((suffix, mult) in PRODUCTIVE_VERB_SUFFIXES) {
                            putIfBetter(sf + suffix, inflBase * mult)
                        }
                    }
                }
            }
        }

        val topEntries = if (maxLexiconEntries > 0) lexicon.swipeEntries(maxLexiconEntries) else emptyList()
        for (entry in topEntries) {
            if (entry.isPossiblyOffensive) continue
            val isStarter = entry.word in starterWords
            val baseWeight = calibrateWeight(entry.frequency, isStarterCore = isStarter)
            for (alias in entry.aliases) {
                putIfBetter(alias, baseWeight)
                val single = collapseLongVowels(alias)
                if (single != alias) putIfBetter(single, baseWeight)
            }
            val roman = lexicon.romanizationOf(entry.word)
            if (!roman.isNullOrEmpty()) {
                forEachSwipeSpelling(
                    roman,
                    baseWeight * 0.95,
                    entry.word,
                    richVariants = isStarter || entry.frequency >= 596,
                    emit = ::putIfBetter,
                )
            }
        }

        for (alias in RomanizedNepaliTransliterator.curatedRomanizedAliases()) {
            putIfBetter(alias, 0.78)
            val single = collapseLongVowels(alias)
            if (single != alias) putIfBetter(single, 0.78)
        }
        if (maxEnglishWords > 0) {
            for ((enWord, enWeight) in englishEngine.topWords(limit = maxEnglishWords)) {
                putIfBetter(enWord, (enWeight * 0.55).coerceIn(0.08, 0.55))
            }
        }
        for (csWord in COMMON_CODE_SWITCH_GLIDE_WORDS) {
            putIfBetter(csWord, 0.54)
        }
        return vocab
    }

    fun buildEnglishGlideVocabulary(englishEngine: EnglishWordEngine): Map<String, Double> {
        val vocab = LinkedHashMap<String, Double>(24_000)
        for ((w, weight) in englishEngine.topWords(limit = 20_000)) {
            vocab[w] = weight
        }
        return vocab
    }

    fun evaluateGlideGesture(
        matcher: BenchGlideGestureMatcher,
        gesture: BenchGlideGesturePath,
        isRomanizedNepali: Boolean,
        transliterator: RomanizedNepaliTransliterator,
        lexicon: NepaliCoreLexicon,
        englishEngine: EnglishWordEngine,
        previousWord: String?,
        previousPreviousWord: String?,
        maxCandidates: Int,
        overlay: UserLexiconOverlay?,
    ): BenchGlideTrace {
        val keyPath = if (isRomanizedNepali) matcher.extractKeyPath(gesture) else null
        val scored = matcher.match(
            gesture = gesture,
            maxSuggestionCount = maxCandidates,
            includeKeyPathFallback = isRomanizedNepali,
            precomputedKeyPath = keyPath,
        )
        if (!isRomanizedNepali) {
            val prev = previousWord?.trim()?.takeIf { it.isNotEmpty() }
            val reranked = scored.map { h ->
                val bgBonus = if (prev != null) {
                    val bg = englishEngine.bigramWeight(prev, h.word)
                    if (bg > 0) (bg / 1000.0).coerceIn(0.04, 0.18) else 0.0
                } else {
                    0.0
                }
                h.word to (h.geometricScore + bgBonus).coerceIn(0.05, 1.18)
            }.sortedByDescending { it.second }
            val topScore = reranked.firstOrNull()?.second?.coerceAtLeast(1e-6) ?: 1.0
            val cands = reranked.take(maxCandidates).mapIndexed { i, (w, s) ->
                BenchResolvedGlideCandidate(
                    text = w,
                    confidence = (s / topScore).coerceIn(0.1, 1.0),
                    isAutoCommit = i == 0,
                    isVerbatim = false,
                )
            }
            return BenchGlideTrace(
                capturedKeyPath = null,
                chosenRomanToken = cands.firstOrNull()?.text,
                primaryCommitText = cands.firstOrNull()?.text,
                candidates = cands,
            )
        }
        return resolveRomanizedNepaliGlide(
            hypotheses = scored,
            keyPathFallback = keyPath,
            transliterator = transliterator,
            lexicon = lexicon,
            englishEngine = englishEngine,
            previousNepaliWord = previousWord,
            previousPreviousNepaliWord = previousPreviousWord,
            maxCandidates = maxCandidates,
            overlay = overlay,
        )
    }

    private fun resolveRomanizedNepaliGlide(
        hypotheses: List<BenchScoredGlideHypothesis>,
        keyPathFallback: String?,
        transliterator: RomanizedNepaliTransliterator,
        lexicon: NepaliCoreLexicon,
        englishEngine: EnglishWordEngine,
        previousNepaliWord: String?,
        previousPreviousNepaliWord: String?,
        maxCandidates: Int,
        overlay: UserLexiconOverlay?,
    ): BenchGlideTrace {
        val evalList = ArrayList<BenchScoredGlideHypothesis>(9)
        evalList.addAll(hypotheses.take(8))
        val fb = keyPathFallback?.trim()?.lowercase()
            ?.takeIf { it.length in 2..20 && it.all { ch -> ch in 'a'..'z' } }
        if (fb != null && evalList.none { it.word.equals(fb, ignoreCase = true) }) {
            evalList.add(BenchScoredGlideHypothesis(fb, if (evalList.isEmpty()) 0.70 else 0.42))
        }
        if (evalList.isEmpty()) return BenchGlideTrace(fb, null, null, emptyList())

        val primaryRaw = evalList.first().word

        class Scored(
            val text: String,
            val sourceRaw: String,
            val fusedScore: Double,
            val isAutoCommit: Boolean,
            val isVerbatim: Boolean,
        )

        val bestByText = LinkedHashMap<String, Scored>()
        var primaryVerbatim: BenchResolvedGlideCandidate? = null
        var preservePrimaryEnglish = false
        val maxPerHyp = maxCandidates.coerceAtLeast(6)

        for ((hypIndex, hyp) in evalList.withIndex()) {
            val transliterated = transliterator.transliterate(
                romanizedWord = hyp.word,
                previousNepaliWord = previousNepaliWord,
                maxCandidates = maxPerHyp,
                overlay = overlay,
                allowPossiblyOffensive = false,
                englishEngine = englishEngine,
                previousPreviousNepaliWord = previousPreviousNepaliWord,
            )
            if (transliterated.isEmpty()) continue
            val firstCand = transliterated.first()
            if (hypIndex == 0 && firstCand.isVerbatim && firstCand.text.equals(hyp.word, ignoreCase = true)) {
                preservePrimaryEnglish = true
            }
            val topDevaConf = transliterated.firstOrNull { !it.isVerbatim }
                ?.confidence?.coerceAtLeast(1e-6) ?: 1.0
            var devaRank = 0
            for (cand in transliterated) {
                val conf = cand.confidence.coerceIn(0.05, 1.0)
                if (cand.isVerbatim) {
                    if (hypIndex == 0 && primaryVerbatim == null) {
                        primaryVerbatim = BenchResolvedGlideCandidate(cand.text, conf, cand.isAutoCommit, true)
                    }
                    if (hypIndex == 0 && preservePrimaryEnglish && cand.text.equals(hyp.word, ignoreCase = true)) {
                        val englishScore = hyp.geometricScore * 1.15 + 0.15
                        val existing = bestByText[cand.text]
                        if (existing == null || englishScore > existing.fusedScore) {
                            bestByText[cand.text] = Scored(cand.text, hyp.word, englishScore, false, true)
                        }
                    }
                    continue
                }
                val rankInHyp = devaRank++
                val relConf = (conf / topDevaConf).coerceIn(0.05, 1.0)
                val rankDecay = 1.0 - (rankInHyp * 0.10).coerceAtMost(0.35)
                val known = NepaliMorphology.recognise(cand.text, lexicon, overlay)
                val glideUse = known.eligibility(LexiconFeature.GLIDE_TYPING, allowOffensive = true)?.use
                val directAliases = RomanizedNepaliTransliterator.directAliasCandidates(hyp.word.lowercase())
                val isDirectAlias = directAliases != null && cand.text in directAliases
                val isPersonal = overlay?.isPersonalWord(cand.text) == true
                val attestationBonus = when {
                    isPersonal -> 0.25
                    isDirectAlias -> 0.23
                    known.isListed && glideUse == CandidateUse.NORMAL -> {
                        val excess = (known.weight.coerceIn(1, 1000) - 500).coerceAtLeast(0) / 500.0
                        0.18 + 0.05 * excess
                    }
                    known.isForm && glideUse == CandidateUse.NORMAL -> 0.17
                    glideUse == CandidateUse.PENALIZED -> 0.08
                    else -> 0.0
                }
                val contextBonus = if (!previousNepaliWord.isNullOrBlank()) {
                    val bg = lexicon.bigramWeight(previousNepaliWord, cand.text)
                    val tg = if (!previousPreviousNepaliWord.isNullOrBlank()) {
                        lexicon.trigramWeight(previousPreviousNepaliWord, previousNepaliWord, cand.text)
                    } else {
                        0
                    }
                    ((bg + tg * 1.5) / 1000.0).coerceIn(0.0, 0.14)
                } else {
                    0.0
                }
                val primaryTie = if (hypIndex == 0) 0.03 else 0.0
                val fused = (hyp.geometricScore * (0.72 + 0.28 * relConf) * rankDecay) +
                    attestationBonus + contextBonus + primaryTie
                val existing = bestByText[cand.text]
                if (existing == null || fused > existing.fusedScore) {
                    bestByText[cand.text] = Scored(cand.text, hyp.word, fused, cand.isAutoCommit, false)
                }
            }
        }
        val ranked = bestByText.values.sortedByDescending { it.fusedScore }
        val topFused = ranked.firstOrNull()?.fusedScore?.coerceAtLeast(1e-6) ?: 1.0
        val finalCands = ranked.take(maxCandidates).mapIndexed { idx, item ->
            BenchResolvedGlideCandidate(
                text = item.text,
                confidence = (item.fusedScore / topFused).coerceIn(0.05, 1.0),
                isAutoCommit = idx == 0 && item.isAutoCommit,
                isVerbatim = item.isVerbatim,
            )
        }.toMutableList()
        val verbatim = primaryVerbatim ?: BenchResolvedGlideCandidate(primaryRaw, 0.1, false, true)
        if (finalCands.none { it.text == verbatim.text }) {
            if (finalCands.size >= maxCandidates && maxCandidates >= 2) {
                finalCands[finalCands.lastIndex] = verbatim
            } else if (finalCands.size < maxCandidates) {
                finalCands.add(verbatim)
            }
        }
        return BenchGlideTrace(
            capturedKeyPath = fb,
            chosenRomanToken = ranked.firstOrNull()?.sourceRaw ?: primaryRaw,
            primaryCommitText = finalCands.firstOrNull()?.text ?: primaryRaw,
            candidates = finalCands,
        )
    }

    private fun forEachSwipeSpelling(
        roman: String,
        baseWeight: Double,
        devanagariWord: String,
        richVariants: Boolean,
        emit: (String, Double) -> Unit,
    ) {
        val single = collapseLongVowels(roman)
        val endsWithAa = devanagariWord.endsWith(DevanagariScript.VOWEL_SIGN_AA)
        fun emitForm(form: String, weight: Double) {
            emit(form, weight)
            if (form.length >= 3 && form.endsWith('a') && !endsWithAa) {
                emit(form.dropLast(1), weight * 0.98)
            }
        }
        emitForm(single, baseWeight)
        if (single.contains("ph")) emitForm(single.replace("ph", "f"), baseWeight * 0.98)
        if (richVariants) {
            if (single.contains("chh")) {
                emitForm(single.replace("chh", "x"), baseWeight * 0.94)
                emitForm(single.replace("chh", "ch"), baseWeight * 0.95)
            }
            if (single.startsWith("bh") && single.length >= 4) {
                emitForm("v" + single.substring(2), baseWeight * 0.93)
            }
            if (single.contains('w')) {
                emitForm(single.replace('w', 'v'), baseWeight * 0.95)
                emitForm(single.replace('w', 'b'), baseWeight * 0.93)
            }
            if (single.contains("sh")) emitForm(single.replace("sh", "s"), baseWeight * 0.90)
        } else if (single.contains('w')) {
            emitForm(single.replace('w', 'v'), baseWeight * 0.94)
        }
        if (devanagariWord.contains(DevanagariScript.CANDRABINDU)) {
            val stripped = devanagariWord.replace(DevanagariScript.CANDRABINDU.toString(), "")
            val noNasal = RomanizedNepaliTransliterator.romanizeDevanagari(stripped)
            if (noNasal.isNotEmpty()) emitForm(collapseLongVowels(noNasal), baseWeight * 0.94)
        }
    }

    private fun calibrateWeight(frequency: Int, isStarterCore: Boolean): Double {
        val f = frequency.coerceIn(1, 1000)
        if (isStarterCore) return (0.40 + 0.60 * (f / 1000.0)).coerceIn(0.50, 1.0)
        if (f > 600) return (0.45 + 0.55 * ((f - 600) / 400.0)).coerceIn(0.45, 1.0)
        return (0.12 + 0.26 * (f / 600.0)).coerceIn(0.12, 0.38)
    }

    private fun collapseLongVowels(roman: String): String {
        val sb = StringBuilder(roman.length)
        var i = 0
        while (i < roman.length) {
            val c = roman[i]
            if (i + 1 < roman.length && roman[i + 1] == c && (c == 'a' || c == 'i' || c == 'u')) {
                sb.append(c)
                i += 2
            } else {
                sb.append(c)
                i++
            }
        }
        return sb.toString()
    }

    private fun extractCuratedVerbStem(word: String): String? {
        if (word.length < 3 || word in NON_VERB_INFINITIVES || word == "हुनु") return null
        return when {
            word.endsWith("नु") -> word.removeSuffix("नु")
            word.endsWith("\u094D\u0928") -> word.removeSuffix("\u094D\u0928")
            word.endsWith("\u0909\u0928") -> word.removeSuffix("\u0928")
            word.length >= 4 && word.endsWith("\u0947\u0915\u094B") -> word.removeSuffix("\u0947\u0915\u094B")
            else -> null
        }?.takeIf { it.length >= 2 }
    }
}
