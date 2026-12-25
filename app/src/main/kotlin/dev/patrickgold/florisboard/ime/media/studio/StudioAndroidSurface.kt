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

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path

/**
 * Draws a blend with Android's own vector drawing: every outline of the parts pack becomes a
 * [Path] that is filled with one flat colour. No picture is decoded and nothing is scaled from a
 * bitmap, so a blend is sharp at every size.
 */
class StudioAndroidSurface(private val canvas: Canvas) : StudioSurface {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val scratch = Path()

    override fun fill(path: StudioPath, argb: Int, evenOdd: Boolean, transform: StudioTransform) {
        trace(path, transform, scratch)
        scratch.fillType = if (evenOdd) Path.FillType.EVEN_ODD else Path.FillType.WINDING
        paint.color = argb
        canvas.drawPath(scratch, paint)
    }

    override fun pushClip(paths: List<StudioPath>, transform: StudioTransform) {
        val clip = Path()
        val one = Path()
        for (path in paths) {
            trace(path, transform, one)
            one.fillType = Path.FillType.WINDING
            // A union keeps the inside of every outline whichever way round it was drawn.
            if (clip.isEmpty) clip.set(one) else clip.op(one, Path.Op.UNION)
        }
        canvas.save()
        canvas.clipPath(clip)
    }

    override fun popClip() {
        canvas.restore()
    }

    private fun trace(path: StudioPath, t: StudioTransform, into: Path) {
        into.rewind()
        val c = path.coords
        var i = 0
        for (verb in path.verbs) {
            when (verb) {
                StudioPath.MOVE -> into.moveTo(t.mapX(c[i], c[i + 1]), t.mapY(c[i], c[i + 1]))
                StudioPath.LINE -> into.lineTo(t.mapX(c[i], c[i + 1]), t.mapY(c[i], c[i + 1]))
                StudioPath.QUAD -> into.quadTo(
                    t.mapX(c[i], c[i + 1]), t.mapY(c[i], c[i + 1]),
                    t.mapX(c[i + 2], c[i + 3]), t.mapY(c[i + 2], c[i + 3]),
                )
                StudioPath.CUBIC -> into.cubicTo(
                    t.mapX(c[i], c[i + 1]), t.mapY(c[i], c[i + 1]),
                    t.mapX(c[i + 2], c[i + 3]), t.mapY(c[i + 2], c[i + 3]),
                    t.mapX(c[i + 4], c[i + 5]), t.mapY(c[i + 4], c[i + 5]),
                )
                StudioPath.CLOSE -> into.close()
            }
            i += StudioPath.coordCount(verb)
        }
    }

    companion object {
        /** Free room around a blend, as a share of the side of the picture. */
        const val MARGIN_RATIO = 0.04f

        /** A new square picture of [composition] on a transparent background, [sizePx] pixels a side. */
        fun render(composition: StudioComposition, sizePx: Int): Bitmap {
            val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
            val surface = StudioAndroidSurface(Canvas(bitmap))
            composition.paint(surface, composition.fitInto(sizePx, sizePx * MARGIN_RATIO))
            return bitmap
        }
    }
}
