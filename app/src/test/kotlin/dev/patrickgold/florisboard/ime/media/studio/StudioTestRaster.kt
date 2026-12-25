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

import kotlin.math.ceil

/**
 * A small software canvas for the unit tests: one sample in the middle of every pixel, no smoothing of
 * edges. It takes the same drawing steps as `StudioAndroidSurface` and uses neither Android nor desktop
 * graphics classes, so these tests run wherever the unit tests of the app run.
 */
class StudioTestRaster(val width: Int, val height: Int) : StudioSurface {
    private val pixels = IntArray(width * height)
    private val clips = ArrayList<BooleanArray?>()
    private var clip: BooleanArray? = null

    fun argb(x: Int, y: Int): Int = pixels[y * width + x]

    fun alpha(x: Int, y: Int): Int = argb(x, y) ushr 24

    override fun fill(path: StudioPath, argb: Int, evenOdd: Boolean, transform: StudioTransform) {
        val inside = coverage(path, evenOdd, transform)
        val limit = clip
        for (i in pixels.indices) {
            if (inside[i] && (limit == null || limit[i])) pixels[i] = over(argb, pixels[i])
        }
    }

    override fun pushClip(paths: List<StudioPath>, transform: StudioTransform) {
        clips.add(clip)
        val mask = BooleanArray(width * height)
        for (path in paths) {
            val inside = coverage(path, evenOdd = false, transform = transform)
            for (i in mask.indices) if (inside[i]) mask[i] = true
        }
        val outer = clip
        if (outer != null) for (i in mask.indices) mask[i] = mask[i] && outer[i]
        clip = mask
    }

    override fun popClip() {
        if (clips.isNotEmpty()) clip = clips.removeAt(clips.size - 1)
    }

    /** The pixels whose middle lies inside [path] after [transform]. */
    private fun coverage(path: StudioPath, evenOdd: Boolean, transform: StudioTransform): BooleanArray {
        val edges = edges(path, transform)
        val out = BooleanArray(width * height)
        val crossings = ArrayList<Pair<Float, Int>>()
        for (row in 0 until height) {
            val y = row + 0.5f
            crossings.clear()
            var i = 0
            while (i < edges.size) {
                val x0 = edges[i]
                val y0 = edges[i + 1]
                val x1 = edges[i + 2]
                val y1 = edges[i + 3]
                i += 4
                val direction = if (y0 <= y && y1 > y) 1 else if (y1 <= y && y0 > y) -1 else 0
                if (direction != 0) crossings.add((x0 + (y - y0) * (x1 - x0) / (y1 - y0)) to direction)
            }
            crossings.sortBy { it.first }
            var winding = 0
            for (k in 0 until crossings.size - 1) {
                winding += crossings[k].second
                val filled = if (evenOdd) winding % 2 != 0 else winding != 0
                if (!filled) continue
                val from = ceil(crossings[k].first - 0.5f).toInt().coerceAtLeast(0)
                val until = ceil(crossings[k + 1].first - 0.5f).toInt().coerceAtMost(width)
                for (x in from until until) out[row * width + x] = true
            }
        }
        return out
    }

    /** The outline as straight pieces in pixels: x0, y0, x1, y1 for each. Open outlines are closed. */
    private fun edges(path: StudioPath, t: StudioTransform): FloatArray {
        val out = ArrayList<Float>()
        var startX = 0f
        var startY = 0f
        var curX = 0f
        var curY = 0f
        fun lineTo(x: Float, y: Float) {
            out.add(t.mapX(curX, curY))
            out.add(t.mapY(curX, curY))
            out.add(t.mapX(x, y))
            out.add(t.mapY(x, y))
            curX = x
            curY = y
        }
        val c = path.coords
        var i = 0
        for (verb in path.verbs) {
            when (verb) {
                StudioPath.MOVE -> {
                    lineTo(startX, startY)
                    startX = c[i]
                    startY = c[i + 1]
                    curX = startX
                    curY = startY
                }
                StudioPath.LINE -> lineTo(c[i], c[i + 1])
                StudioPath.QUAD -> {
                    val x0 = curX
                    val y0 = curY
                    for (step in 1..CURVE_STEPS) {
                        val s = step / CURVE_STEPS.toFloat()
                        val u = 1f - s
                        lineTo(
                            u * u * x0 + 2f * u * s * c[i] + s * s * c[i + 2],
                            u * u * y0 + 2f * u * s * c[i + 1] + s * s * c[i + 3],
                        )
                    }
                }
                StudioPath.CUBIC -> {
                    val x0 = curX
                    val y0 = curY
                    for (step in 1..CURVE_STEPS) {
                        val s = step / CURVE_STEPS.toFloat()
                        val u = 1f - s
                        lineTo(
                            u * u * u * x0 + 3f * u * u * s * c[i] + 3f * u * s * s * c[i + 2] + s * s * s * c[i + 4],
                            u * u * u * y0 + 3f * u * u * s * c[i + 1] + 3f * u * s * s * c[i + 3] +
                                s * s * s * c[i + 5],
                        )
                    }
                }
                StudioPath.CLOSE -> lineTo(startX, startY)
            }
            i += StudioPath.coordCount(verb)
        }
        lineTo(startX, startY)
        return out.toFloatArray()
    }

    companion object {
        private const val CURVE_STEPS = 16

        /** A transparent square picture of [composition], [sizePx] pixels wide. */
        fun render(composition: StudioComposition, sizePx: Int, marginPx: Float): StudioTestRaster {
            val raster = StudioTestRaster(sizePx, sizePx)
            composition.paint(raster, composition.fitInto(sizePx, marginPx))
            return raster
        }

        /** Colour [src] laid over [dst], both with straight (not premultiplied) alpha. */
        fun over(src: Int, dst: Int): Int {
            val sa = src ushr 24
            if (sa == 0xFF) return src
            if (sa == 0) return dst
            val da = (dst ushr 24) * (0xFF - sa) / 0xFF
            val alpha = sa + da
            fun channel(shift: Int): Int {
                val s = (src ushr shift) and 0xFF
                val d = (dst ushr shift) and 0xFF
                return (s * sa + d * da) / alpha
            }
            return (alpha shl 24) or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
        }
    }
}
