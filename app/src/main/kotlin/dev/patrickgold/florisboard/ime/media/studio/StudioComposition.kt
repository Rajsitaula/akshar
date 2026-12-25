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

import kotlin.math.min

/** One drawing step of a blended sticker. */
sealed interface StudioOp

/** Fills [path], moved by [transform], with [argb]. */
class StudioFill(
    val path: StudioPath,
    val argb: Int,
    val evenOdd: Boolean,
    val transform: StudioTransform = StudioTransform.IDENTITY,
) : StudioOp

/** From here to the matching [StudioClipEnd] only the inside of [paths] (their union) is painted. */
class StudioClipStart(
    val paths: List<StudioPath>,
    val transform: StudioTransform = StudioTransform.IDENTITY,
) : StudioOp

/** Ends the innermost [StudioClipStart]. */
data object StudioClipEnd : StudioOp

/**
 * What a drawing surface must be able to do. Android draws with `Canvas` and `Path`
 * ([StudioAndroidSurface]); the unit tests draw on a small canvas of their own.
 */
interface StudioSurface {
    fun fill(path: StudioPath, argb: Int, evenOdd: Boolean, transform: StudioTransform)

    fun pushClip(paths: List<StudioPath>, transform: StudioTransform)

    fun popClip()
}

/** A finished blend: drawing steps in canvas units, bottom first. */
class StudioComposition(val ops: List<StudioOp>) {
    /** The box around everything that is painted (clips are not taken into account, so it may be generous). */
    val bounds: StudioRect by lazy(LazyThreadSafetyMode.NONE) {
        var box = StudioRect.EMPTY
        var clipDepth = 0
        var clipBox = StudioRect.EMPTY
        for (op in ops) {
            when (op) {
                is StudioFill -> if (clipDepth == 0) box = box.union(op.transform.mapBounds(op.path.bounds))
                is StudioClipStart -> {
                    if (clipDepth == 0) {
                        clipBox = op.paths.fold(StudioRect.EMPTY) { acc, p ->
                            acc.union(op.transform.mapBounds(p.bounds))
                        }
                        box = box.union(clipBox)
                    }
                    clipDepth++
                }
                StudioClipEnd -> if (clipDepth > 0) clipDepth--
            }
        }
        box
    }

    /**
     * False for a blend that cannot be drawn: nothing would be painted, or one of its steps is moved by
     * numbers that are not finite. Such a blend is never offered.
     */
    val isDrawable: Boolean by lazy(LazyThreadSafetyMode.NONE) {
        fun finite(t: StudioTransform): Boolean =
            t.a.isFinite() && t.b.isFinite() && t.c.isFinite() && t.d.isFinite() && t.e.isFinite() && t.f.isFinite()
        val box = bounds
        val boxIsFinite = box.left.isFinite() && box.top.isFinite() && box.right.isFinite() && box.bottom.isFinite()
        boxIsFinite && !box.isEmpty && ops.any { it is StudioFill } && ops.all { op ->
            when (op) {
                is StudioFill -> finite(op.transform)
                is StudioClipStart -> finite(op.transform)
                StudioClipEnd -> true
            }
        }
    }

    /**
     * A number that is equal for two blends that paint the same shapes in the same colours at the same
     * places, in whichever order. It is used to drop a suggestion that would look like another one or
     * like one of the two emoji themselves.
     */
    val signature: Long by lazy(LazyThreadSafetyMode.NONE) {
        fun round(v: Float): Long = Math.round(v * 64f).toLong()
        fun of(t: StudioTransform): Long {
            var h = 17L
            for (v in floatArrayOf(t.a, t.b, t.c, t.d, t.e, t.f)) h = 31L * h + round(v)
            return h
        }
        var sum = 0L
        for (op in ops) {
            var h = 1125899906842597L
            when (op) {
                is StudioFill -> {
                    h = 31L * h + (op.argb and 0xFFFFFF)
                    h = 31L * h + of(op.transform)
                    h = 31L * h + op.path.coords.contentHashCode()
                    h = 31L * h + op.path.verbs.contentHashCode()
                }
                is StudioClipStart -> {
                    h = 31L * h + of(op.transform)
                    for (p in op.paths) h = 31L * h + p.coords.contentHashCode()
                }
                StudioClipEnd -> h = 3L
            }
            sum += h * -7046029254386353131L
        }
        sum
    }

    /**
     * The map from canvas units to a square picture of [sizePx] pixels that centres the blend and
     * leaves [marginPx] free on every side. A blend that stays inside the emoji canvas keeps the scale
     * of a plain emoji; one that reaches outside (a hat) is scaled down to fit.
     */
    fun fitInto(sizePx: Int, marginPx: Float): StudioTransform {
        val canvas = StudioRect(0f, 0f, CANVAS_UNITS, CANVAS_UNITS)
        val box = if (bounds.isEmpty) canvas else bounds.union(INNER_CANVAS)
        val room = sizePx - 2f * marginPx
        val scale = min(room / box.width, room / box.height)
        val dx = marginPx + (room - box.width * scale) / 2f - box.left * scale
        val dy = marginPx + (room - box.height * scale) / 2f - box.top * scale
        return StudioTransform(a = scale, d = scale, e = dx, f = dy)
    }

    /** Draws the blend on [surface], every step moved by [view] (see [fitInto]). */
    fun paint(surface: StudioSurface, view: StudioTransform) {
        var depth = 0
        for (op in ops) {
            when (op) {
                is StudioFill -> surface.fill(op.path, op.argb, op.evenOdd, view.after(op.transform))
                is StudioClipStart -> {
                    surface.pushClip(op.paths, view.after(op.transform))
                    depth++
                }
                StudioClipEnd -> if (depth > 0) {
                    surface.popClip()
                    depth--
                }
            }
        }
        while (depth-- > 0) surface.popClip()
    }

    companion object {
        /** Side of the canvas every emoji of the pack is drawn on. */
        const val CANVAS_UNITS = 32f

        /** The part of the canvas a plain emoji fills; a blend is never zoomed in beyond it. */
        private val INNER_CANVAS = StudioRect(2f, 2f, 30f, 30f)

        /** A single emoji, unchanged. */
        fun of(emoji: StudioEmoji): StudioComposition {
            return StudioComposition(emoji.parts.map { StudioFill(it.path, it.argb, it.evenOdd) })
        }
    }
}
