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

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Colour arithmetic for recolouring emoji parts. Colours are `0xAARRGGBB` or `0xRRGGBB` integers. */
object StudioColor {
    /** Hue in degrees `[0, 360)`, saturation and lightness in `[0, 1]`. */
    data class Hsl(val h: Float, val s: Float, val l: Float)

    /** Below this saturation a colour counts as a grey: it has no hue worth carrying over. */
    const val NEUTRAL_SATURATION = 0.14f

    /** Hues at most this far from the main colour of an emoji belong to its colour family. */
    const val SAME_FAMILY_DEGREES = 42f

    private const val LIGHT_GREY = 0.55f

    fun toHsl(rgb: Int): Hsl {
        val r = ((rgb shr 16) and 0xFF) / 255f
        val g = ((rgb shr 8) and 0xFF) / 255f
        val b = (rgb and 0xFF) / 255f
        val hi = max(r, max(g, b))
        val lo = min(r, min(g, b))
        val l = (hi + lo) / 2f
        val d = hi - lo
        if (d < 1e-6f) return Hsl(0f, 0f, l)
        val s = d / (1f - abs(2f * l - 1f))
        val h = when (hi) {
            r -> 60f * (((g - b) / d) % 6f)
            g -> 60f * ((b - r) / d + 2f)
            else -> 60f * ((r - g) / d + 4f)
        }
        return Hsl(if (h < 0f) h + 360f else h, min(1f, s), l)
    }

    /** The opaque colour `0xFFRRGGBB` of [hsl]. */
    fun fromHsl(hsl: Hsl): Int {
        val h = ((hsl.h % 360f) + 360f) % 360f
        val s = hsl.s.coerceIn(0f, 1f)
        val l = hsl.l.coerceIn(0f, 1f)
        val c = (1f - abs(2f * l - 1f)) * s
        val x = c * (1f - abs((h / 60f) % 2f - 1f))
        val m = l - c / 2f
        val (r, g, b) = when {
            h < 60f -> Triple(c, x, 0f)
            h < 120f -> Triple(x, c, 0f)
            h < 180f -> Triple(0f, c, x)
            h < 240f -> Triple(0f, x, c)
            h < 300f -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        fun channel(v: Float): Int = ((v + m) * 255f + 0.5f).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (channel(r) shl 16) or (channel(g) shl 8) or channel(b)
    }

    /** White, black and greys. */
    fun isNeutral(rgb: Int): Boolean {
        val hsl = toHsl(rgb)
        return hsl.s < NEUTRAL_SATURATION || hsl.l < 0.07f || hsl.l > 0.95f
    }

    /** Perceived brightness in `[0, 1]` (Rec. 709 weights on the stored values: good enough to pick a contrast). */
    fun luma(rgb: Int): Float {
        val r = ((rgb shr 16) and 0xFF) / 255f
        val g = ((rgb shr 8) and 0xFF) / 255f
        val b = (rgb and 0xFF) / 255f
        return 0.2126f * r + 0.7152f * g + 0.0722f * b
    }

    /** The smaller angle between two hues, in degrees. */
    fun hueDistance(a: Float, b: Float): Float {
        val d = abs(a - b) % 360f
        return if (d > 180f) 360f - d else d
    }

    /** [argb] with its colour replaced by [rgb]; the opacity stays. */
    fun withRgb(argb: Int, rgb: Int): Int = (argb and (0xFF shl 24)) or (rgb and 0xFFFFFF)

    /**
     * A function that repaints the colours of an emoji whose main colour is [from] so that the main colour
     * becomes [to]. Only the colour family of [from] changes (its lighter and darker shades stay lighter
     * and darker); a green leaf on a red apple stays green. When the emoji itself is white or grey, its
     * light greys take the colour of [to]; when [to] is white or grey, the family of [from] loses its colour.
     */
    fun repaint(from: Int, to: Int): (Int) -> Int {
        val a = toHsl(from)
        val b = toHsl(to)
        val fromNeutral = isNeutral(from)
        val toNeutral = isNeutral(to)
        return { argb ->
            val c = toHsl(argb)
            val neutral = c.s < NEUTRAL_SATURATION
            val out = when {
                fromNeutral && toNeutral -> c
                fromNeutral && neutral && c.l >= LIGHT_GREY -> Hsl(b.h, b.s * 0.9f, b.l + (c.l - a.l) * 0.5f)
                fromNeutral || neutral -> c
                hueDistance(c.h, a.h) > SAME_FAMILY_DEGREES -> c
                toNeutral -> Hsl(c.h, c.s * 0.06f, (b.l + (c.l - a.l) * 0.6f).coerceIn(0.04f, 0.97f))
                else -> Hsl(
                    h = c.h + (b.h - a.h),
                    s = (c.s * (if (a.s > 0.05f) b.s / a.s else 1f)).coerceIn(0f, 1f),
                    l = (c.l + (b.l - a.l) * 0.5f).coerceIn(0.05f, 0.95f),
                )
            }
            withRgb(argb, fromHsl(out))
        }
    }
}
