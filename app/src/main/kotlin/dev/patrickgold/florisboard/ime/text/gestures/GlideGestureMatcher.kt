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

import java.text.Normalizer
import java.util.Arrays
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Pure-Kotlin geometry snapshot for a single alphabetic key on the active keyboard layout.
 * Has no Android framework dependencies so gesture matching and key-path extraction run
 * identically on-device and in JVM unit tests.
 */
data class GlideKeyGeometry(
    val code: Int,
    val centerX: Float,
    val centerY: Float,
    val width: Float,
    val height: Float,
)

/**
 * Pure-Kotlin 2D touch polyline with exact monotonic arc-length resampling and bounding-box
 * normalization.
 */
class GlideGesturePath(
    internal val xs: FloatArray = FloatArray(MAX_SIZE),
    internal val ys: FloatArray = FloatArray(MAX_SIZE),
    internal var size: Int = 0,
) {
    companion object {
        const val MAX_SIZE: Int = 500

        fun distance(x1: Float, y1: Float, x2: Float, y2: Float): Float {
            val dx = x1 - x2
            val dy = y1 - y2
            return sqrt(dx * dx + dy * dy)
        }

        fun generateIdealPaths(
            word: String,
            keysByCode: Map<Int, GlideKeyGeometry>,
        ): List<GlideGesturePath> {
            val ideal = GlideGesturePath()
            val idealWithLoops = GlideGesturePath()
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

    val isEmpty: Boolean
        get() = size == 0

    val pointCount: Int
        get() = size

    fun addPoint(x: Float, y: Float) {
        if (size >= MAX_SIZE) return
        xs[size] = x
        ys[size] = y
        size += 1
    }

    fun addPointFiltered(x: Float, y: Float, minDistanceSquared: Float) {
        if (size == 0) {
            addPoint(x, y)
            return
        }
        val dx = xs[size - 1] - x
        val dy = ys[size - 1] - y
        if (dx * dx + dy * dy > minDistanceSquared) {
            addPoint(x, y)
        }
    }

    /**
     * Appends the final lift-off point even when it lies within the regular move threshold,
     * preventing end-key clipping when a gesture ends shortly after the previous move sample.
     */
    fun addFinalPointIfDistinct(x: Float, y: Float) {
        if (size == 0) {
            addPoint(x, y)
            return
        }
        val dx = xs[size - 1] - x
        val dy = ys[size - 1] - y
        if (dx * dx + dy * dy > 1.0f) {
            addPoint(x, y)
        }
    }

    /**
     * Resamples this polyline into [numPoints] uniformly spaced points along exact cumulative
     * arc length, preserving exact start and end coordinates with zero cumulative drift.
     */
    fun resample(numPoints: Int): GlideGesturePath {
        val out = GlideGesturePath()
        if (size == 0 || numPoints <= 0) return out

        val cumulative = FloatArray(size)
        var totalLength = 0.0f
        for (i in 1 until size) {
            totalLength += distance(xs[i - 1], ys[i - 1], xs[i], ys[i])
            cumulative[i] = totalLength
        }
        if (size == 1 || totalLength < 1e-4f) {
            for (i in 0 until numPoints) {
                out.addPoint(xs[0], ys[0])
            }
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
            while (seg + 1 < size - 1 && cumulative[seg + 1] < target) {
                seg++
            }
            val d0 = cumulative[seg]
            val segLen = cumulative[seg + 1] - d0
            val t = if (segLen < 1e-6f) 0.0f else ((target - d0) / segLen).coerceIn(0.0f, 1.0f)
            val x = xs[seg] + (xs[seg + 1] - xs[seg]) * t
            val y = ys[seg] + (ys[seg + 1] - ys[seg]) * t
            out.addPoint(x, y)
        }
        return out
    }

    fun normalizeByBoxSide(): GlideGesturePath {
        val normalized = GlideGesturePath()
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

    fun getLength(): Float {
        var length = 0f
        for (i in 1 until size) {
            length += distance(xs[i - 1], ys[i - 1], xs[i], ys[i])
        }
        return length
    }

    fun clear() {
        size = 0
    }

    fun getX(i: Int): Float = xs.getOrElse(i) { 0f }
    fun getY(i: Int): Float = ys.getOrElse(i) { 0f }

    fun clone(): GlideGesturePath = GlideGesturePath(xs.clone(), ys.clone(), size)

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false
        other as GlideGesturePath
        if (size != other.size) return false
        for (i in 0 until size) {
            if (xs[i] != other.xs[i] || ys[i] != other.ys[i]) return false
        }
        return true
    }

    override fun hashCode(): Int {
        var result = size
        for (i in 0 until size) {
            result = 31 * result + xs[i].toBits()
            result = 31 * result + ys[i].toBits()
        }
        return result
    }
}

/**
 * Pure-Kotlin statistical glide matcher combining:
 * - letter-only key filtering (ignoring digit rows and punctuation),
 * - extremity and length pruning with explicit start/end key proximity likelihood,
 * - exact arc-length resampling and calibrated shape/location/frequency log-space scoring,
 * - corner-based Ramer-Douglas-Peucker key-path extraction (ignoring straight pass-through keys)
 *   with optional OOV geometric scoring.
 */
class GlideGestureMatcher(
    keys: List<GlideKeyGeometry>,
    words: List<String>,
    private val frequencyProvider: (String) -> Double,
) {
    private class WordBucket(
        var words: Array<String>,
    ) {
        @Volatile
        var idealLengths: FloatArray? = null
        var loopLengths: FloatArray? = null
    }

    /**
     * Thread-local primitive scratch buffers reused across candidate words and swipes so
     * [match] and [extractKeyPath] allocate no path arrays on the hot path.
     * Memory cost: ~33.5 KB per calling thread (primitive arrays only). Everything derived
     * from the swipe is wiped in `finally` at the end of every call.
     */
    private class MatchScratch {
        var userCum = FloatArray(GlideGesturePath.MAX_SIZE)
        val userX = FloatArray(SAMPLING_POINTS)
        val userY = FloatArray(SAMPLING_POINTS)
        val normUserX = FloatArray(SAMPLING_POINTS)
        val normUserY = FloatArray(SAMPLING_POINTS)

        val idealX = FloatArray(GlideGesturePath.MAX_SIZE)
        val idealY = FloatArray(GlideGesturePath.MAX_SIZE)
        val loopX = FloatArray(GlideGesturePath.MAX_SIZE)
        val loopY = FloatArray(GlideGesturePath.MAX_SIZE)
        val wordCum = FloatArray(GlideGesturePath.MAX_SIZE)
        val wordX = FloatArray(SAMPLING_POINTS)
        val wordY = FloatArray(SAMPLING_POINTS)

        var smoothX = FloatArray(GlideGesturePath.MAX_SIZE)
        var smoothY = FloatArray(GlideGesturePath.MAX_SIZE)
        var rdpKeep = BooleanArray(GlideGesturePath.MAX_SIZE)
        var rdpStackLo = IntArray(GlideGesturePath.MAX_SIZE * 2)
        var rdpStackHi = IntArray(GlideGesturePath.MAX_SIZE * 2)
        var rdpIndices = IntArray(GlideGesturePath.MAX_SIZE)
        var corners = IntArray(GlideGesturePath.MAX_SIZE)
        val keyPathChars = CharArray(20)

        private val matchBuffers = arrayOf(
            userX, userY, normUserX, normUserY, idealX, idealY, loopX, loopY, wordCum, wordX, wordY,
        )

        var candWords = arrayOfNulls<String>(16)
        var candScores = DoubleArray(16)

        fun ensureUserCapacity(n: Int) {
            if (n > userCum.size) {
                userCum = FloatArray(n)
                smoothX = FloatArray(n)
                smoothY = FloatArray(n)
                rdpKeep = BooleanArray(n)
                rdpStackLo = IntArray(n * 2)
                rdpStackHi = IntArray(n * 2)
                rdpIndices = IntArray(n)
                corners = IntArray(n)
            }
        }

        /** Forgets the swipe [match] worked on, so no user input stays in memory between swipes. */
        fun wipeMatch(candCount: Int) {
            Arrays.fill(candWords, 0, candCount, null)
            Arrays.fill(candScores, 0, candCount, 0.0)
            for (buffer in matchBuffers) Arrays.fill(buffer, 0f)
            Arrays.fill(userCum, 0f)
        }

        /** Forgets the swipe [extractKeyPath] worked on. */
        fun wipeKeyPath(pointCount: Int) {
            Arrays.fill(smoothX, 0, pointCount, 0f)
            Arrays.fill(smoothY, 0, pointCount, 0f)
            Arrays.fill(keyPathChars, '\u0000')
        }

        fun ensureCandCapacity(maxSuggestions: Int) {
            if (maxSuggestions > candWords.size) {
                candWords = arrayOfNulls(maxSuggestions)
                candScores = DoubleArray(maxSuggestions)
            }
        }
    }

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
        private const val FLAT_BUCKET_MAX_KEYS = 64
        private const val EARLY_EXIT_REL_MARGIN = 1.0 + 1e-5
        private const val EARLY_EXIT_ABS_MARGIN = 1e-4

        private val matchScratch: ThreadLocal<MatchScratch> = ThreadLocal.withInitial { MatchScratch() }
    }

    val letterKeys: List<GlideKeyGeometry>
    val keysByCode: Map<Int, GlideKeyGeometry>
    val keyRadius: Float
    val distanceThresholdPx: Int

    private val keyCount: Int
    private val keyCodes: IntArray
    private val keyCentersX: FloatArray
    private val keyCentersY: FloatArray
    private val keyCodeToIndex: HashMap<Int, Int>
    private val asciiKeyIndex = IntArray(26) { -1 }
    private val asciiKeyX = FloatArray(26)
    private val asciiKeyY = FloatArray(26)
    private val asciiKeyDx = FloatArray(26)
    private val asciiKeyDy = FloatArray(26)

    private val flatBuckets: Array<WordBucket?>?
    private val sparseBuckets: HashMap<Long, WordBucket>?
    private val hasWords: Boolean

    init {
        val filtered = ArrayList<GlideKeyGeometry>(keys.size)
        val byCode = HashMap<Int, GlideKeyGeometry>(keys.size * 2)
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

        val kCount = filtered.size
        keyCount = kCount
        keyCodes = IntArray(kCount)
        keyCentersX = FloatArray(kCount)
        keyCentersY = FloatArray(kCount)
        keyCodeToIndex = HashMap(kCount * 2)
        for (idx in 0 until kCount) {
            val k = filtered[idx]
            keyCodes[idx] = k.code
            keyCentersX[idx] = k.centerX
            keyCentersY[idx] = k.centerY
            keyCodeToIndex[k.code] = idx
            if (k.code in 'a'.code..'z'.code) {
                val a = k.code - 'a'.code
                asciiKeyIndex[a] = idx
                asciiKeyX[a] = k.centerX
                asciiKeyY[a] = k.centerY
                asciiKeyDx[a] = k.width / 4.0f
                asciiKeyDy[a] = k.height / 4.0f
            }
        }

        val medianWidth = medianOf(filtered.map { it.width })
        val medianHeight = medianOf(filtered.map { it.height })
        keyRadius = min(medianWidth, medianHeight)
        distanceThresholdPx = (medianWidth / 8.0f).toInt().coerceAtLeast(1)

        val useFlat = kCount in 1..FLAT_BUCKET_MAX_KEYS
        val tempFlat = if (useFlat) arrayOfNulls<ArrayList<String>>(kCount * kCount) else null
        val tempSparse = if (!useFlat && kCount > 0) HashMap<Long, ArrayList<String>>(512) else null
        var anyWord = false

        for (word in words) {
            if (word.isEmpty()) continue
            val fIdx = baseKeyIndex(word[0])
            if (fIdx < 0) continue
            val lIdx = baseKeyIndex(word[word.length - 1])
            if (lIdx < 0) continue
            anyWord = true
            if (tempFlat != null) {
                val slot = fIdx * kCount + lIdx
                var list = tempFlat[slot]
                if (list == null) {
                    list = ArrayList()
                    tempFlat[slot] = list
                }
                list.add(word)
            } else if (tempSparse != null) {
                val packed = (fIdx.toLong() shl 32) or (lIdx.toLong() and 0xFFFFFFFFL)
                tempSparse.getOrPut(packed) { ArrayList() }.add(word)
            }
        }

        fun buildBucket(list: ArrayList<String>): WordBucket = WordBucket(list.toTypedArray())

        if (tempFlat != null) {
            val built = arrayOfNulls<WordBucket>(kCount * kCount)
            for (slot in tempFlat.indices) {
                val list = tempFlat[slot]
                if (list != null) {
                    built[slot] = buildBucket(list)
                }
            }
            flatBuckets = built
            sparseBuckets = null
        } else if (tempSparse != null) {
            val built = HashMap<Long, WordBucket>(tempSparse.size * 2)
            for ((k, list) in tempSparse) {
                built[k] = buildBucket(list)
            }
            flatBuckets = null
            sparseBuckets = built
        } else {
            flatBuckets = null
            sparseBuckets = null
        }
        hasWords = anyWord
    }

    val isReady: Boolean
        get() = letterKeys.isNotEmpty() && keyRadius > 0f && hasWords

    /**
     * Extracts a compact lowercase ASCII (`a..z`) key path anchored at the start, genuine
     * direction-change turns/reversals, and end of [gesture]. Straight pass-through keys
     * crossed between corners (such as `s` on `a -> r` in `ghar`) are excluded.
     */
    fun extractKeyPath(gesture: GlideGesturePath): String? {
        val n = gesture.size
        if (n == 0 || keyCount == 0 || keyRadius <= 0f) return null

        val scratch = matchScratch.get()
        scratch.ensureUserCapacity(n)
        try {
            return extractKeyPath(gesture, n, scratch)
        } finally {
            scratch.wipeKeyPath(n)
        }
    }

    private fun extractKeyPath(gesture: GlideGesturePath, n: Int, scratch: MatchScratch): String? {
        val gxs = gesture.xs
        val gys = gesture.ys
        val sx = scratch.smoothX
        val sy = scratch.smoothY

        sx[0] = gxs[0]
        sy[0] = gys[0]
        for (i in 1 until n - 1) {
            sx[i] = 0.2f * gxs[i - 1] + 0.6f * gxs[i] + 0.2f * gxs[i + 1]
            sy[i] = 0.2f * gys[i - 1] + 0.6f * gys[i] + 0.2f * gys[i + 1]
        }
        if (n > 1) {
            sx[n - 1] = gxs[n - 1]
            sy[n - 1] = gys[n - 1]
        }

        val rdpCount = rdpIndicesInto(sx, sy, n, RDP_EPSILON_FACTOR * keyRadius, scratch)
        if (rdpCount == 0) return null

        val rdp = scratch.rdpIndices
        val corners = scratch.corners
        var cornerCount = 0
        corners[cornerCount++] = rdp[0]
        for (k in 1 until rdpCount - 1) {
            val prevIdx = corners[cornerCount - 1]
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
            if (cosAngle <= MIN_CORNER_COS) {
                corners[cornerCount++] = curIdx
            }
        }
        if (rdpCount > 1 && corners[cornerCount - 1] != rdp[rdpCount - 1]) {
            corners[cornerCount++] = rdp[rdpCount - 1]
        }

        val chars = scratch.keyPathChars
        var len = 0
        var lastCh = '\u0000'
        for (cIdx in 0 until cornerCount) {
            val idx = corners[cIdx]
            val code = findClosestKeyCode(sx[idx], sy[idx])
            if (code !in 'a'.code..'z'.code) continue
            val ch = code.toChar()
            if (len == 0 || lastCh != ch) {
                if (len < 20) chars[len] = ch
                len++
                lastCh = ch
            }
        }
        return if (len in 2..20) String(chars, 0, len) else null
    }

    /**
     * Ranks up to [maxSuggestionCount] vocabulary hypotheses against [gesture]. When
     * [includeKeyPathFallback] is `true`, an out-of-vocabulary corner-extracted key path is
     * scored with the same geometric likelihood using a conservative OOV prior so unseen
     * words can beat poor dictionary mismatches without displacing accurate dictionary hits.
     */
    fun match(
        gesture: GlideGesturePath,
        maxSuggestionCount: Int,
        includeKeyPathFallback: Boolean = false,
        precomputedKeyPath: String? = null,
    ): List<ScoredGlideHypothesis> {
        val gSize = gesture.size
        if (gSize == 0 || maxSuggestionCount <= 0 || !isReady) return emptyList()

        val scratch = matchScratch.get()
        scratch.ensureUserCapacity(gSize)
        scratch.ensureCandCapacity(maxSuggestionCount)

        val userX = scratch.userX
        val userY = scratch.userY
        val normUserX = scratch.normUserX
        val normUserY = scratch.normUserY
        val userLength = resampleInto(
            gesture.xs, gesture.ys, gSize, scratch.userCum, userX, userY, SAMPLING_POINTS,
        )
        normalizeInto(userX, userY, SAMPLING_POINTS, normUserX, normUserY)

        val userFirstX = gesture.xs[0]
        val userFirstY = gesture.ys[0]
        val userLastX = gesture.xs[gSize - 1]
        val userLastY = gesture.ys[gSize - 1]

        // Find up to 2 closest start and end key indices without array allocations.
        var s0 = -1
        var s1 = -1
        var sDist0 = Float.POSITIVE_INFINITY
        var sDist1 = Float.POSITIVE_INFINITY
        var e0 = -1
        var e1 = -1
        var eDist0 = Float.POSITIVE_INFINITY
        var eDist1 = Float.POSITIVE_INFINITY
        for (i in 0 until keyCount) {
            val kx = keyCentersX[i]
            val ky = keyCentersY[i]
            val sdx = kx - userFirstX
            val sdy = ky - userFirstY
            val sdSq = sdx * sdx + sdy * sdy
            if (sdSq < sDist0) {
                sDist1 = sDist0
                s1 = s0
                sDist0 = sdSq
                s0 = i
            } else if (sdSq < sDist1) {
                sDist1 = sdSq
                s1 = i
            }
            val edx = kx - userLastX
            val edy = ky - userLastY
            val edSq = edx * edx + edy * edy
            if (edSq < eDist0) {
                eDist1 = eDist0
                e1 = e0
                eDist0 = edSq
                e0 = i
            } else if (edSq < eDist1) {
                eDist1 = edSq
                e1 = i
            }
        }

        val maxLenDiff = PRUNING_LENGTH_THRESHOLD * keyRadius
        val locSigma = (LOCATION_STD * keyRadius).coerceAtLeast(1.0)
        val extSigma = (EXTREMITY_STD * keyRadius).coerceAtLeast(1.0)
        val locTotalScale = locSigma * (SAMPLING_POINTS * 2.0)

        val candWords = scratch.candWords
        val candScores = scratch.candScores
        var candCount = 0

        val idealX = scratch.idealX
        val idealY = scratch.idealY
        val loopX = scratch.loopX
        val loopY = scratch.loopY
        val wordCum = scratch.wordCum
        val wordX = scratch.wordX
        val wordY = scratch.wordY

        fun insertScored(word: String, logScore: Double) {
            if (!logScore.isFinite()) return
            var insertIndex = 0
            var duplicateIndex = Int.MAX_VALUE
            while (insertIndex < candCount && candScores[insertIndex] >= logScore) {
                if (candWords[insertIndex]!!.contentEquals(word)) {
                    duplicateIndex = insertIndex
                }
                insertIndex++
            }
            if (insertIndex < maxSuggestionCount && insertIndex <= duplicateIndex) {
                var laterDup = -1
                for (k in insertIndex until candCount) {
                    if (candWords[k] == word) {
                        laterDup = k
                        break
                    }
                }
                if (laterDup >= 0) {
                    for (k in laterDup downTo insertIndex + 1) {
                        candWords[k] = candWords[k - 1]
                        candScores[k] = candScores[k - 1]
                    }
                } else {
                    val newCount = if (candCount < maxSuggestionCount) candCount + 1 else maxSuggestionCount
                    for (k in newCount - 1 downTo insertIndex + 1) {
                        candWords[k] = candWords[k - 1]
                        candScores[k] = candScores[k - 1]
                    }
                    candCount = newCount
                }
                candWords[insertIndex] = word
                candScores[insertIndex] = logScore
            }
        }

        fun evaluatePath(
            word: String,
            rawX: FloatArray,
            rawY: FloatArray,
            rawSize: Int,
            logFreq: Double,
            precomputedLogExt: Double,
            minScoreToBeat: Double,
        ) {
            if (rawSize == 0) return

            val logExt = if (precomputedLogExt.isFinite()) {
                precomputedLogExt
            } else {
                val startDist = GlideGesturePath.distance(rawX[0], rawY[0], userFirstX, userFirstY).toDouble()
                val endDist = GlideGesturePath.distance(
                    rawX[rawSize - 1], rawY[rawSize - 1], userLastX, userLastY,
                ).toDouble()
                val startNorm = startDist / extSigma
                val endNorm = endDist / extSigma
                -0.5 * startNorm * startNorm - 0.5 * endNorm * endNorm
            }
            val baseScore = logExt + logFreq
            if (!baseScore.isFinite()) return

            var effectiveCutoff = minScoreToBeat
            if (candCount == maxSuggestionCount) {
                val listCutoff = candScores[maxSuggestionCount - 1]
                if (listCutoff > effectiveCutoff) effectiveCutoff = listCutoff
            }
            val hasCutoff = effectiveCutoff > Double.NEGATIVE_INFINITY
            // Both logShape <= 0 and logLoc <= 0; by IEEE-754 monotonicity, final score <= baseScore.
            if (hasCutoff && baseScore <= effectiveCutoff) return

            val maxLocTotal = if (hasCutoff) {
                val locBudget = baseScore - effectiveCutoff
                ((locTotalScale * sqrt(2.0 * locBudget) * EARLY_EXIT_REL_MARGIN) + EARLY_EXIT_ABS_MARGIN).toFloat()
            } else {
                Float.POSITIVE_INFINITY
            }

            wordCum[0] = 0.0f
            var totalLength = 0.0f
            for (i in 1 until rawSize) {
                val dx = rawX[i - 1] - rawX[i]
                val dy = rawY[i - 1] - rawY[i]
                totalLength += sqrt(dx * dx + dy * dy)
                wordCum[i] = totalLength
            }

            var maxX = Float.NEGATIVE_INFINITY
            var maxY = Float.NEGATIVE_INFINITY
            var minX = Float.POSITIVE_INFINITY
            var minY = Float.POSITIVE_INFINITY
            var locTotal = 0.0f

            if (rawSize == 1 || totalLength < 1e-4f) {
                val x0 = rawX[0]
                val y0 = rawY[0]
                minX = x0
                maxX = x0
                minY = y0
                maxY = y0
                for (k in 0 until SAMPLING_POINTS) {
                    wordX[k] = x0
                    wordY[k] = y0
                    locTotal += abs(x0 - userX[k]) + abs(y0 - userY[k])
                    if (locTotal > maxLocTotal) return
                }
            } else {
                val step = totalLength / (SAMPLING_POINTS - 1)
                val lastSegLimit = rawSize - 2
                var seg = 0
                var d0 = wordCum[0]
                var d1 = wordCum[1]
                var segLen = d1 - d0
                var sx0 = rawX[0]
                var sy0 = rawY[0]
                var sdx = rawX[1] - sx0
                var sdy = rawY[1] - sy0
                for (k in 0 until SAMPLING_POINTS) {
                    val target = if (k == SAMPLING_POINTS - 1) totalLength else step * k
                    if (seg < lastSegLimit && d1 < target) {
                        do {
                            seg++
                            d1 = wordCum[seg + 1]
                        } while (seg < lastSegLimit && d1 < target)
                        d0 = wordCum[seg]
                        segLen = d1 - d0
                        sx0 = rawX[seg]
                        sy0 = rawY[seg]
                        sdx = rawX[seg + 1] - sx0
                        sdy = rawY[seg + 1] - sy0
                    }
                    val t = if (segLen < 1e-6f) 0.0f else ((target - d0) / segLen).coerceIn(0.0f, 1.0f)
                    val x = sx0 + sdx * t
                    val y = sy0 + sdy * t
                    wordX[k] = x
                    wordY[k] = y
                    if (x > maxX) maxX = x
                    if (x < minX) minX = x
                    if (y > maxY) maxY = y
                    if (y < minY) minY = y
                    locTotal += abs(x - userX[k]) + abs(y - userY[k])
                    if (locTotal > maxLocTotal) return
                }
            }

            val locDist = (locTotal / SAMPLING_POINTS / 2.0f).toDouble()
            if (!locDist.isFinite()) return
            val locNorm = locDist / locSigma
            val logLoc = -0.5 * locNorm * locNorm
            val afterLocScore = (logLoc + logExt) + logFreq
            if (hasCutoff && afterLocScore <= effectiveCutoff) return

            val width = maxX - minX
            val height = maxY - minY
            val longestSide = max(max(width, height), 0.00001f)
            val centroidX = (width / 2f + minX) / longestSide
            val centroidY = (height / 2f + minY) / longestSide

            val maxShapeDist = if (hasCutoff) {
                val shapeBudget = afterLocScore - effectiveCutoff
                ((SHAPE_STD * sqrt(2.0 * shapeBudget) * EARLY_EXIT_REL_MARGIN) + EARLY_EXIT_ABS_MARGIN).toFloat()
            } else {
                Float.POSITIVE_INFINITY
            }

            var shapeTotal = 0.0f
            for (i in 0 until SAMPLING_POINTS) {
                val nx = wordX[i] / longestSide - centroidX
                val ny = wordY[i] / longestSide - centroidY
                val dx = nx - normUserX[i]
                val dy = ny - normUserY[i]
                shapeTotal += sqrt(dx * dx + dy * dy)
                if (shapeTotal > maxShapeDist) return
            }

            val shapeDist = shapeTotal.toDouble()
            if (!shapeDist.isFinite()) return
            val shapeNorm = shapeDist / SHAPE_STD
            val logShape = -0.5 * shapeNorm * shapeNorm
            insertScored(word, logShape + logLoc + logExt + logFreq)
        }

        fun evaluateWord(
            word: String,
            wordWeight: Double,
            bucketLogExt: Double,
            hasNoLoop: Boolean,
        ) {
            val freq = max(255.0 * wordWeight, 0.01)
            val logFreq = FREQ_WEIGHT * ln(freq)
            val asciiEnds = word.length in 1..GlideGesturePath.MAX_SIZE &&
                word[0].code < 128 &&
                word[word.length - 1].code < 128
            val knownIdealLogExt = if (asciiEnds && bucketLogExt.isFinite()) bucketLogExt else Double.NaN
            if (hasNoLoop && knownIdealLogExt.isFinite() && candCount == maxSuggestionCount) {
                val baseScore = knownIdealLogExt + logFreq
                if (!baseScore.isFinite() || baseScore <= candScores[maxSuggestionCount - 1]) return
            }
            val packedSizes = fillIdealPaths(word, idealX, idealY, loopX, loopY)
            val idealSize = packedSizes ushr 16
            val loopSize = packedSizes and 0xFFFF
            evaluatePath(word, idealX, idealY, idealSize, logFreq, knownIdealLogExt, Double.NEGATIVE_INFINITY)
            if (loopSize > 0) {
                var existingWordScore = Double.NEGATIVE_INFINITY
                for (k in 0 until candCount) {
                    if (candWords[k] == word) {
                        existingWordScore = candScores[k]
                        break
                    }
                }
                evaluatePath(word, loopX, loopY, loopSize, logFreq, Double.NaN, existingWordScore)
            }
        }

        fun processBucket(skIdx: Int, ekIdx: Int) {
            val bucket = bucketFor(skIdx, ekIdx) ?: return
            val bLens = bucket.idealLengths ?: computeBucketLengths(bucket, scratch)
            val bWords = bucket.words
            val bLoopLens = bucket.loopLengths
            val bStartDist = GlideGesturePath.distance(
                keyCentersX[skIdx], keyCentersY[skIdx], userFirstX, userFirstY,
            ).toDouble()
            val bEndDist = GlideGesturePath.distance(
                keyCentersX[ekIdx], keyCentersY[ekIdx], userLastX, userLastY,
            ).toDouble()
            val bStartNorm = bStartDist / extSigma
            val bEndNorm = bEndDist / extSigma
            val bucketLogExt = -0.5 * bStartNorm * bStartNorm - 0.5 * bEndNorm * bEndNorm
            for (i in bWords.indices) {
                val idealLen = bLens[i]
                if (abs(userLength - idealLen) < maxLenDiff) {
                    val word = bWords[i]
                    val hasNoLoop = bLoopLens == null || bLoopLens[i] == -1f
                    evaluateWord(word, frequencyProvider(word), bucketLogExt, hasNoLoop)
                } else if (bLoopLens != null) {
                    val loopLen = bLoopLens[i]
                    if (loopLen >= 0f && abs(userLength - loopLen) < maxLenDiff) {
                        val word = bWords[i]
                        evaluateWord(word, frequencyProvider(word), bucketLogExt, hasNoLoop = false)
                    }
                }
            }
        }

        try {
            if (s0 >= 0) {
                if (e0 >= 0) processBucket(s0, e0)
                if (e1 >= 0) processBucket(s0, e1)
            }
            if (s1 >= 0) {
                if (e0 >= 0) processBucket(s1, e0)
                if (e1 >= 0) processBucket(s1, e1)
            }

            if (includeKeyPathFallback) {
                val fallback = precomputedKeyPath ?: extractKeyPath(gesture)
                if (fallback != null &&
                    !isInVisitedBuckets(fallback, s0, s1, e0, e1) &&
                    allCodesInKeys(fallback)
                ) {
                    evaluateWord(fallback, OOV_FALLBACK_PRIOR, Double.NaN, hasNoLoop = false)
                }
            }

            if (candCount == 0) return emptyList()
            val bestLog = candScores[0]
            val result = ArrayList<ScoredGlideHypothesis>(candCount)
            for (idx in 0 until candCount) {
                val rel = exp((candScores[idx] - bestLog) / SCORE_TEMPERATURE).coerceIn(0.05, 1.0)
                result.add(ScoredGlideHypothesis(word = candWords[idx]!!, geometricScore = rel))
            }
            return result
        } finally {
            scratch.wipeMatch(candCount)
        }
    }

    private fun computeBucketLengths(bucket: WordBucket, scratch: MatchScratch): FloatArray {
        synchronized(bucket) {
            bucket.idealLengths?.let { return it }
            val rawWords = bucket.words
            val words = if (rawWords.size > 1) deduplicateBucketWords(rawWords) else rawWords
            val idealX = scratch.idealX
            val idealY = scratch.idealY
            val loopX = scratch.loopX
            val loopY = scratch.loopY
            val n = words.size
            val idealLens = FloatArray(n)
            var loopLens: FloatArray? = null
            for (i in 0 until n) {
                val w = words[i]
                val packedSizes = fillIdealPaths(w, idealX, idealY, loopX, loopY)
                val idealSize = packedSizes ushr 16
                val loopSize = packedSizes and 0xFFFF
                idealLens[i] = pathLength(idealX, idealY, idealSize)
                if (loopSize > 0) {
                    if (loopLens == null) {
                        loopLens = FloatArray(n) { -1f }
                    }
                    loopLens[i] = if (hasConsecutiveDuplicate(w)) {
                        pathLength(loopX, loopY, loopSize)
                    } else {
                        -2f
                    }
                }
            }
            // Write words and loopLengths before volatile publish of idealLengths (happens-before).
            bucket.words = words
            bucket.loopLengths = loopLens
            bucket.idealLengths = idealLens
            return idealLens
        }
    }

    private fun deduplicateBucketWords(rawWords: Array<String>): Array<String> {
        val seen = HashSet<String>(rawWords.size * 2)
        var uniqueCount = 0
        for (i in rawWords.indices) {
            if (seen.add(rawWords[i])) {
                uniqueCount++
            }
        }
        if (uniqueCount == rawWords.size) return rawWords
        val compact = arrayOfNulls<String>(uniqueCount)
        seen.clear()
        var pos = 0
        for (i in rawWords.indices) {
            val w = rawWords[i]
            if (seen.add(w)) {
                compact[pos++] = w
            }
        }
        @Suppress("UNCHECKED_CAST")
        return compact as Array<String>
    }

    private fun bucketFor(skIdx: Int, ekIdx: Int): WordBucket? {
        val fb = flatBuckets
        if (fb != null) return fb[skIdx * keyCount + ekIdx]
        val sb = sparseBuckets ?: return null
        return sb[(skIdx.toLong() shl 32) or (ekIdx.toLong() and 0xFFFFFFFFL)]
    }

    private fun isInVisitedBuckets(word: String, s0: Int, s1: Int, e0: Int, e1: Int): Boolean {
        if (word.isEmpty()) return false
        val fIdx = baseKeyIndex(word[0])
        if (fIdx < 0 || (fIdx != s0 && fIdx != s1)) return false
        val lIdx = baseKeyIndex(word[word.length - 1])
        if (lIdx < 0 || (lIdx != e0 && lIdx != e1)) return false
        val bucket = bucketFor(fIdx, lIdx) ?: return false
        val bWords = bucket.words
        for (i in bWords.indices) {
            if (bWords[i] == word) return true
        }
        return false
    }

    private fun allCodesInKeys(word: String): Boolean {
        for (i in 0 until word.length) {
            val code = word[i].code
            if (code in 'a'.code..'z'.code) {
                if (asciiKeyIndex[code - 'a'.code] < 0) return false
            } else if (code !in keysByCode) {
                return false
            }
        }
        return true
    }

    private fun baseKeyIndex(c: Char): Int {
        val code = c.code
        if (code < 128) {
            val a = if (code in 'a'.code..'z'.code) {
                code - 'a'.code
            } else if (code in 'A'.code..'Z'.code) {
                code - 'A'.code
            } else {
                return -1
            }
            return asciiKeyIndex[a]
        }
        val lc = Character.toLowerCase(c)
        val baseChar = Normalizer.normalize(lc.toString(), Normalizer.Form.NFD)[0]
        return keyCodeToIndex[baseChar.code] ?: -1
    }

    private fun fillIdealPaths(
        word: String,
        idealX: FloatArray,
        idealY: FloatArray,
        loopX: FloatArray,
        loopY: FloatArray,
    ): Int {
        var idealSize = 0
        var loopSize = 0
        var hasLoops = false
        var previousLetter = '\u0000'
        val maxSize = GlideGesturePath.MAX_SIZE

        for (i in 0 until word.length) {
            val c = word[i]
            val code = c.code
            val lc: Char
            val cx: Float
            val cy: Float
            val dx: Float
            val dy: Float
            if (code in 'a'.code..'z'.code) {
                val a = code - 'a'.code
                if (asciiKeyIndex[a] < 0) continue
                lc = c
                cx = asciiKeyX[a]
                cy = asciiKeyY[a]
                dx = asciiKeyDx[a]
                dy = asciiKeyDy[a]
            } else if (code in 'A'.code..'Z'.code) {
                val a = code - 'A'.code
                if (asciiKeyIndex[a] < 0) continue
                lc = (code + 32).toChar()
                cx = asciiKeyX[a]
                cy = asciiKeyY[a]
                dx = asciiKeyDx[a]
                dy = asciiKeyDy[a]
            } else if (code < 128) {
                continue
            } else {
                lc = Character.toLowerCase(c)
                var key = keysByCode[lc.code]
                if (key == null) {
                    val baseChar = Normalizer.normalize(lc.toString(), Normalizer.Form.NFD)[0]
                    key = keysByCode[baseChar.code] ?: continue
                }
                cx = key.centerX
                cy = key.centerY
                dx = key.width / 4.0f
                dy = key.height / 4.0f
            }

            if (previousLetter == lc) {
                if (!hasLoops) {
                    System.arraycopy(idealX, 0, loopX, 0, idealSize)
                    System.arraycopy(idealY, 0, loopY, 0, idealSize)
                    loopSize = idealSize
                    hasLoops = true
                }
                if (loopSize < maxSize) {
                    loopX[loopSize] = cx + dx
                    loopY[loopSize] = cy + dy
                    loopSize++
                }
                if (loopSize < maxSize) {
                    loopX[loopSize] = cx + dx
                    loopY[loopSize] = cy - dy
                    loopSize++
                }
                if (loopSize < maxSize) {
                    loopX[loopSize] = cx - dx
                    loopY[loopSize] = cy - dy
                    loopSize++
                }
                if (loopSize < maxSize) {
                    loopX[loopSize] = cx - dx
                    loopY[loopSize] = cy + dy
                    loopSize++
                }
                if (idealSize < maxSize) {
                    idealX[idealSize] = cx
                    idealY[idealSize] = cy
                    idealSize++
                }
            } else {
                if (idealSize < maxSize) {
                    idealX[idealSize] = cx
                    idealY[idealSize] = cy
                    idealSize++
                }
                if (hasLoops && loopSize < maxSize) {
                    loopX[loopSize] = cx
                    loopY[loopSize] = cy
                    loopSize++
                }
            }
            previousLetter = lc
        }
        return (idealSize shl 16) or (if (hasLoops) loopSize else 0)
    }

    private fun pathLength(xs: FloatArray, ys: FloatArray, size: Int): Float {
        var length = 0f
        for (i in 1 until size) {
            val dx = xs[i - 1] - xs[i]
            val dy = ys[i - 1] - ys[i]
            length += sqrt(dx * dx + dy * dy)
        }
        return length
    }

    private fun resampleInto(
        srcX: FloatArray,
        srcY: FloatArray,
        srcSize: Int,
        cumulative: FloatArray,
        outX: FloatArray,
        outY: FloatArray,
        numPoints: Int,
    ): Float {
        cumulative[0] = 0.0f
        var totalLength = 0.0f
        for (i in 1 until srcSize) {
            val dx = srcX[i - 1] - srcX[i]
            val dy = srcY[i - 1] - srcY[i]
            totalLength += sqrt(dx * dx + dy * dy)
            cumulative[i] = totalLength
        }
        if (srcSize == 1 || totalLength < 1e-4f) {
            val x0 = srcX[0]
            val y0 = srcY[0]
            for (k in 0 until numPoints) {
                outX[k] = x0
                outY[k] = y0
            }
            return totalLength
        }
        val step = totalLength / (numPoints - 1)
        var seg = 0
        for (k in 0 until numPoints) {
            val target = if (k == numPoints - 1) totalLength else step * k
            while (seg + 1 < srcSize - 1 && cumulative[seg + 1] < target) {
                seg++
            }
            val d0 = cumulative[seg]
            val segLen = cumulative[seg + 1] - d0
            val t = if (segLen < 1e-6f) 0.0f else ((target - d0) / segLen).coerceIn(0.0f, 1.0f)
            outX[k] = srcX[seg] + (srcX[seg + 1] - srcX[seg]) * t
            outY[k] = srcY[seg] + (srcY[seg + 1] - srcY[seg]) * t
        }
        return totalLength
    }

    private fun normalizeInto(
        srcX: FloatArray,
        srcY: FloatArray,
        size: Int,
        outX: FloatArray,
        outY: FloatArray,
    ) {
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        for (i in 0 until size) {
            val x = srcX[i]
            val y = srcY[i]
            if (x > maxX) maxX = x
            if (y > maxY) maxY = y
            if (x < minX) minX = x
            if (y < minY) minY = y
        }
        val width = maxX - minX
        val height = maxY - minY
        val longestSide = max(max(width, height), 0.00001f)
        val centroidX = (width / 2f + minX) / longestSide
        val centroidY = (height / 2f + minY) / longestSide
        for (i in 0 until size) {
            outX[i] = srcX[i] / longestSide - centroidX
            outY[i] = srcY[i] / longestSide - centroidY
        }
    }

    private fun findClosestKeyCode(x: Float, y: Float): Int {
        var bestCode = -1
        var bestDistSq = Float.POSITIVE_INFINITY
        for (i in 0 until keyCount) {
            val dx = keyCentersX[i] - x
            val dy = keyCentersY[i] - y
            val dSq = dx * dx + dy * dy
            if (dSq < bestDistSq) {
                bestDistSq = dSq
                bestCode = keyCodes[i]
            }
        }
        return bestCode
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

    private fun rdpIndicesInto(
        xs: FloatArray,
        ys: FloatArray,
        n: Int,
        epsilon: Float,
        scratch: MatchScratch,
    ): Int {
        val result = scratch.rdpIndices
        if (n <= 2) {
            for (i in 0 until n) result[i] = i
            return n
        }
        val keep = scratch.rdpKeep
        Arrays.fill(keep, 0, n, false)
        keep[0] = true
        keep[n - 1] = true
        val stackLo = scratch.rdpStackLo
        val stackHi = scratch.rdpStackHi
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

        var pos = 0
        for (i in 0 until n) {
            if (keep[i]) result[pos++] = i
        }
        return pos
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
        if (lenSq < 1e-6f) {
            return sqrt(wx * wx + wy * wy)
        }
        val t = ((wx * vx + wy * vy) / lenSq).coerceIn(0.0f, 1.0f)
        val projX = ax + t * vx
        val projY = ay + t * vy
        val dx = px - projX
        val dy = py - projY
        return sqrt(dx * dx + dy * dy)
    }
}
