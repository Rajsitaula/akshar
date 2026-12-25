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

package dev.patrickgold.florisboard.ime.media.studio

import kotlin.math.max
import kotlin.math.min

/** An axis-aligned box in canvas units (an emoji is drawn on a 32 x 32 canvas). */
data class StudioRect(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
    val centerX: Float get() = (left + right) / 2f
    val centerY: Float get() = (top + bottom) / 2f
    val isEmpty: Boolean get() = right <= left || bottom <= top

    fun union(other: StudioRect): StudioRect = when {
        isEmpty -> other
        other.isEmpty -> this
        else -> StudioRect(
            min(left, other.left), min(top, other.top), max(right, other.right), max(bottom, other.bottom),
        )
    }

    fun intersects(other: StudioRect): Boolean {
        return left < other.right && other.left < right && top < other.bottom && other.top < bottom
    }

    companion object {
        val EMPTY = StudioRect(0f, 0f, 0f, 0f)
    }
}

/** A circle in canvas units: the place where a face sits on an emoji. */
data class StudioCircle(val cx: Float, val cy: Float, val r: Float)

/**
 * An affine map of the canvas: `x' = a*x + c*y + e`, `y' = b*x + d*y + f` (the order of an SVG matrix).
 */
data class StudioTransform(
    val a: Float = 1f,
    val b: Float = 0f,
    val c: Float = 0f,
    val d: Float = 1f,
    val e: Float = 0f,
    val f: Float = 0f,
) {
    val isIdentity: Boolean get() = this == IDENTITY

    fun mapX(x: Float, y: Float): Float = a * x + c * y + e

    fun mapY(x: Float, y: Float): Float = b * x + d * y + f

    /** The map that applies [first] and then this one. */
    fun after(first: StudioTransform): StudioTransform = StudioTransform(
        a = a * first.a + c * first.b,
        b = b * first.a + d * first.b,
        c = a * first.c + c * first.d,
        d = b * first.c + d * first.d,
        e = a * first.e + c * first.f + e,
        f = b * first.e + d * first.f + f,
    )

    /** The box that holds the four mapped corners of [rect]. */
    fun mapBounds(rect: StudioRect): StudioRect {
        if (rect.isEmpty || isIdentity) return rect
        val xs = floatArrayOf(
            mapX(rect.left, rect.top), mapX(rect.right, rect.top),
            mapX(rect.left, rect.bottom), mapX(rect.right, rect.bottom),
        )
        val ys = floatArrayOf(
            mapY(rect.left, rect.top), mapY(rect.right, rect.top),
            mapY(rect.left, rect.bottom), mapY(rect.right, rect.bottom),
        )
        return StudioRect(xs.min(), ys.min(), xs.max(), ys.max())
    }

    companion object {
        val IDENTITY = StudioTransform()

        fun translate(dx: Float, dy: Float) = StudioTransform(e = dx, f = dy)

        /** Scales by [sx] and [sy] around the point ([px], [py]). */
        fun scale(sx: Float, sy: Float, px: Float = 0f, py: Float = 0f) =
            StudioTransform(a = sx, d = sy, e = px - sx * px, f = py - sy * py)

        /** Moves and scales the circle [from] onto the circle [to]; [zoom] scales further around the centre. */
        fun circleToCircle(from: StudioCircle, to: StudioCircle, zoom: Float = 1f): StudioTransform {
            val s = if (from.r > 0f) to.r / from.r * zoom else zoom
            return StudioTransform(a = s, d = s, e = to.cx - s * from.cx, f = to.cy - s * from.cy)
        }
    }
}

/**
 * A filled outline in the pack's own form: sub-paths of straight lines and curves in canvas units.
 *
 * The text form is what `tools/emoji-studio/build_pack.py` writes: a command letter (`M` move, `L` line,
 * `C` cubic curve, `Q` quadratic curve, `Z` close) followed by whole numbers in hundredths of a canvas
 * unit, separated by single spaces, all coordinates absolute. `M600 600L1066 367Z` is a valid path.
 */
class StudioPath private constructor(
    /** One of [MOVE], [LINE], [CUBIC], [QUAD], [CLOSE] per segment. */
    val verbs: ByteArray,
    /** The coordinates of all segments in order: 2 for a move or line, 6 for a cubic, 4 for a quadratic curve. */
    val coords: FloatArray,
) {
    /** The box around all points of the path, control points included (never smaller than the outline). */
    val bounds: StudioRect by lazy(LazyThreadSafetyMode.NONE) {
        if (coords.isEmpty()) {
            StudioRect.EMPTY
        } else {
            var l = Float.MAX_VALUE
            var t = Float.MAX_VALUE
            var r = -Float.MAX_VALUE
            var b = -Float.MAX_VALUE
            var i = 0
            while (i + 1 < coords.size) {
                val x = coords[i]
                val y = coords[i + 1]
                if (x < l) l = x
                if (x > r) r = x
                if (y < t) t = y
                if (y > b) b = y
                i += 2
            }
            StudioRect(l, t, r, b)
        }
    }

    val isEmpty: Boolean get() = verbs.isEmpty()

    /**
     * True when the point lies inside the outline, by the non-zero winding rule. Curves are followed
     * as [CURVE_STEPS] straight pieces each, which is exact enough to tell which colour lies under a point.
     */
    fun contains(x: Float, y: Float): Boolean {
        if (!bounds.let { x >= it.left && x <= it.right && y >= it.top && y <= it.bottom }) return false
        var winding = 0
        var startX = 0f
        var startY = 0f
        var curX = 0f
        var curY = 0f
        fun edge(x1: Float, y1: Float) {
            val side = (x1 - curX) * (y - curY) - (x - curX) * (y1 - curY)
            if (curY <= y) {
                if (y1 > y && side > 0f) winding++
            } else if (y1 <= y && side < 0f) {
                winding--
            }
            curX = x1
            curY = y1
        }
        var i = 0
        for (verb in verbs) {
            when (verb) {
                MOVE -> {
                    edge(startX, startY)
                    startX = coords[i]
                    startY = coords[i + 1]
                    curX = startX
                    curY = startY
                }
                LINE -> edge(coords[i], coords[i + 1])
                QUAD -> {
                    val x0 = curX
                    val y0 = curY
                    for (step in 1..CURVE_STEPS) {
                        val t = step / CURVE_STEPS.toFloat()
                        val u = 1f - t
                        edge(
                            u * u * x0 + 2f * u * t * coords[i] + t * t * coords[i + 2],
                            u * u * y0 + 2f * u * t * coords[i + 1] + t * t * coords[i + 3],
                        )
                    }
                }
                CUBIC -> {
                    val x0 = curX
                    val y0 = curY
                    for (step in 1..CURVE_STEPS) {
                        val t = step / CURVE_STEPS.toFloat()
                        val u = 1f - t
                        val b0 = u * u * u
                        val b1 = 3f * u * u * t
                        val b2 = 3f * u * t * t
                        val b3 = t * t * t
                        edge(
                            b0 * x0 + b1 * coords[i] + b2 * coords[i + 2] + b3 * coords[i + 4],
                            b0 * y0 + b1 * coords[i + 1] + b2 * coords[i + 3] + b3 * coords[i + 5],
                        )
                    }
                }
                CLOSE -> edge(startX, startY)
            }
            i += coordCount(verb)
        }
        edge(startX, startY)
        return winding != 0
    }

    companion object {
        const val MOVE: Byte = 0
        const val LINE: Byte = 1
        const val CUBIC: Byte = 2
        const val QUAD: Byte = 3
        const val CLOSE: Byte = 4

        /** Hundredths of a canvas unit per whole number of the text form. */
        const val UNITS_PER_CANVAS_UNIT = 100f

        private const val CURVE_STEPS = 8

        val EMPTY = StudioPath(ByteArray(0), FloatArray(0))

        /** Coordinates a segment of kind [verb] carries. */
        fun coordCount(verb: Byte): Int = when (verb) {
            MOVE, LINE -> 2
            CUBIC -> 6
            QUAD -> 4
            else -> 0
        }

        /**
         * Reads the text form. Returns `null` for anything that is not a well-formed path: an unknown
         * letter, a segment with too few or too many numbers, a path that does not start with a move.
         */
        fun parse(text: String): StudioPath? {
            val n = text.length
            if (n == 0) return null
            var verbCount = 0
            for (ch in text) if (ch in 'A'..'Z') verbCount++
            if (verbCount == 0) return null
            val verbs = ByteArray(verbCount)
            var coords = FloatArray(max(8, n / 4))
            var coordSize = 0
            var verbSize = 0
            var i = 0
            while (i < n) {
                val verb: Byte = when (text[i]) {
                    'M' -> MOVE
                    'L' -> LINE
                    'C' -> CUBIC
                    'Q' -> QUAD
                    'Z' -> CLOSE
                    else -> return null
                }
                if (verbSize == 0 && verb != MOVE) return null
                i++
                val want = coordCount(verb)
                var got = 0
                while (got < want) {
                    if (got > 0) {
                        if (i >= n || text[i] != ' ') return null
                        i++
                    }
                    var negative = false
                    if (i < n && text[i] == '-') {
                        negative = true
                        i++
                    }
                    val start = i
                    var value = 0
                    while (i < n) {
                        val digit = text[i] - '0'
                        if (digit < 0 || digit > 9) break
                        value = value * 10 + digit
                        i++
                    }
                    if (i == start || i - start > 7) return null
                    if (coordSize == coords.size) coords = coords.copyOf(coords.size * 2)
                    coords[coordSize++] = (if (negative) -value else value) / UNITS_PER_CANVAS_UNIT
                    got++
                }
                verbs[verbSize++] = verb
            }
            return StudioPath(verbs, coords.copyOf(coordSize))
        }
    }
}
