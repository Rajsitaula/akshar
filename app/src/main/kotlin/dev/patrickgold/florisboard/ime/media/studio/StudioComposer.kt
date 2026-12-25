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

/** The ways two emojis can be blended. Each takes a base, which keeps its shape, and a donor. */
enum class StudioStyle(val id: String) {
    /** The base keeps its head and mouth and gets the donor's eyes. */
    EYES("eyes"),

    /** The base keeps its head and eyes and gets the donor's mouth. */
    MOUTH("mouth"),

    /** The base keeps its head only and gets the donor's whole expression. */
    FACE("face"),

    /** A base without a face gets the donor's expression. */
    GIVE_FACE("giveface"),

    /** The base wears the donor: a hat, a crown, glasses. */
    WEAR("wear"),

    /** The base is repainted in the donor's colours. */
    TINT("tint"),

    /** The shape of the base is filled with small copies of the donor. */
    PATTERN("pattern");

    companion object {
        fun fromId(id: String): StudioStyle? = entries.firstOrNull { it.id == id }
    }
}

/** Names one blend: enough to make it again, to cache it and to keep it in the history. */
data class StudioMixSpec(val style: StudioStyle, val baseId: String, val donorId: String) {
    /** A stable text form: `style_base_donor`. Ids hold only hexadecimal digits and `-`. */
    val key: String get() = style.id + "_" + baseId + "_" + donorId

    companion object {
        private val ID_REGEX = Regex("[0-9a-f]+(-[0-9a-f]+)*")

        /** Reads [key] back; `null` for anything [StudioMixSpec.key] did not write. */
        fun parse(key: String): StudioMixSpec? {
            val cols = key.split('_')
            if (cols.size != 3) return null
            val style = StudioStyle.fromId(cols[0]) ?: return null
            if (!ID_REGEX.matches(cols[1]) || !ID_REGEX.matches(cols[2])) return null
            return StudioMixSpec(style, cols[1], cols[2])
        }
    }
}

/** A blend that was made. */
class StudioMix(val spec: StudioMixSpec, val composition: StudioComposition)

/**
 * Makes blended stickers out of two emojis of the parts pack.
 *
 * Nothing here is a lookup of finished pictures. Every blend is put together from the outlines of the
 * two emojis: the head of one with the eyes or the mouth of the other, a face on a fruit, a crown on a
 * head, one emoji in the colours of the other, a shape filled with the other. A blend is offered only
 * where its rule applies and only when it differs from both emojis; [suggest] returns nothing when no
 * rule gives such a result, and the keyboard then says so instead of showing the two side by side.
 */
object StudioComposer {
    /** A thing smaller than this (radius of the circle inside it, canvas units) is too small for a face. */
    const val MIN_FACE_RADIUS = 4.2f

    /** A thing must be at least this round and large (radius, canvas units) to wear a hat. */
    const val MIN_WEAR_RADIUS = 8f

    /** The largest face circle used on an animal, whose eye dots may stand wider apart than a face fits. */
    const val MAX_ANIMAL_FACE_RADIUS = 11.5f

    /** How much smaller than the circle inside a thing its new face is drawn. */
    private const val GIVE_FACE_ZOOM = 0.92f

    private const val LIGHT_FEATURE = 0xFFF4F4F4.toInt()
    private const val SOFT_WHITE = 0xFFE4E4EC.toInt()
    private const val DARK_LUMA = 0.30f

    /** Darker than this a feature is a line (the brown of eyes and brows), not a coloured shape. */
    private const val LINE_LUMA = 0.22f
    private const val VERY_LIGHT_LUMA = 0.90f
    private const val MIN_TINT_HUE_DISTANCE = 24f
    private const val MIN_TINT_SHARE = 0.35f
    private const val MIN_PATTERN_HUE_DISTANCE = 12f
    private const val MIN_PATTERN_LUMA_DISTANCE = 0.15f
    private const val FACE_YELLOW = 0xFFB02E
    private const val PATTERN_TILE = 6.6f
    private const val PATTERN_STEP = 7.6f

    private val FEATURE_ORDER = listOf(StudioRole.CHEEKS, StudioRole.MOUTH, StudioRole.EYES, StudioRole.EXTRA)

    /**
     * The blends of [first] and [second], best first, at most [limit]. Both directions are tried.
     * Empty when the two are the same emoji or no rule gives a result that differs from both.
     */
    fun suggest(first: StudioEmoji, second: StudioEmoji, limit: Int = 6): List<StudioMix> {
        if (first.entry.id == second.entry.id) return emptyList()
        val seen = HashSet<Long>()
        seen.add(StudioComposition.of(first).signature)
        seen.add(StudioComposition.of(second).signature)
        val out = ArrayList<StudioMix>(limit)
        for ((style, base, donor) in candidates(first, second)) {
            if (out.size >= limit) break
            val composition = composeOrNull(style, base, donor) ?: continue
            if (!seen.add(composition.signature)) continue
            out.add(StudioMix(StudioMixSpec(style, base.entry.id, donor.entry.id), composition))
        }
        return out
    }

    /** The order in which the styles are tried for a pair: the most telling blends first. */
    private fun candidates(a: StudioEmoji, b: StudioEmoji): List<Triple<StudioStyle, StudioEmoji, StudioEmoji>> {
        val out = ArrayList<Triple<StudioStyle, StudioEmoji, StudioEmoji>>(14)
        fun both(style: StudioStyle) {
            out.add(Triple(style, a, b))
            out.add(Triple(style, b, a))
        }
        both(StudioStyle.WEAR)
        both(StudioStyle.GIVE_FACE)
        both(StudioStyle.FACE)
        both(StudioStyle.EYES)
        both(StudioStyle.MOUTH)
        both(StudioStyle.TINT)
        both(StudioStyle.PATTERN)
        return out
    }

    /** The blend [spec] names, or `null` when its rule does not apply to [base] and [donor]. */
    fun compose(spec: StudioMixSpec, base: StudioEmoji, donor: StudioEmoji): StudioComposition? {
        if (base.entry.id != spec.baseId || donor.entry.id != spec.donorId) return null
        return composeOrNull(spec.style, base, donor)
    }

    /**
     * [compose], with every failure turned into "no blend": a rule that cannot cope with the outlines of
     * one emoji must not take the other blends of the pair with it, and never the keyboard.
     */
    private fun composeOrNull(style: StudioStyle, base: StudioEmoji, donor: StudioEmoji): StudioComposition? {
        val made = try {
            compose(style, base, donor)
        } catch (_: RuntimeException) {
            null
        }
        return made?.takeIf { it.isDrawable }
    }

    /** The blend of [base] and [donor] in [style], or `null` when the rule of that style does not apply. */
    fun compose(style: StudioStyle, base: StudioEmoji, donor: StudioEmoji): StudioComposition? {
        if (base.entry.id == donor.entry.id) return null
        val ops = when (style) {
            StudioStyle.EYES -> swapEyes(base, donor)
            StudioStyle.MOUTH -> swapMouth(base, donor)
            StudioStyle.FACE -> swapFace(base, donor)
            StudioStyle.GIVE_FACE -> giveFace(base, donor)
            StudioStyle.WEAR -> wear(base, donor)
            StudioStyle.TINT -> tint(base, donor)
            StudioStyle.PATTERN -> pattern(base, donor)
        } ?: return null
        return if (ops.isEmpty()) null else StudioComposition(ops)
    }

    /** The circle a donor's face is mapped onto on [base]. */
    private fun faceCircle(base: StudioEmoji): StudioCircle {
        val anchor = base.entry.anchor
        return if (base.entry.kind == StudioKind.ANIMAL && anchor.r > MAX_ANIMAL_FACE_RADIUS) {
            anchor.copy(r = MAX_ANIMAL_FACE_RADIUS)
        } else {
            anchor
        }
    }

    private fun swapEyes(base: StudioEmoji, donor: StudioEmoji): List<StudioOp>? {
        if (!base.entry.kind.takesFeatures || !donor.entry.kind.givesFeatures) return null
        if (!donor.has(StudioRole.EYES)) return null
        val map = StudioTransform.circleToCircle(donor.entry.anchor, faceCircle(base))
        val out = ArrayList<StudioOp>()
        out.addAll(plain(base, StudioRole.HEAD))
        out.addAll(plain(base, StudioRole.CHEEKS))
        // A donor without a mouth carries its whole expression in its eyes, so the base's mouth goes too.
        if (donor.has(StudioRole.MOUTH)) out.addAll(plain(base, StudioRole.MOUTH))
        out.addAll(features(donor, listOf(StudioRole.EYES), map, base))
        out.addAll(plain(base, StudioRole.EXTRA))
        out.addAll(plain(base, StudioRole.TOP))
        return out
    }

    private fun swapMouth(base: StudioEmoji, donor: StudioEmoji): List<StudioOp>? {
        if (!base.entry.kind.takesFeatures || !donor.entry.kind.givesFeatures) return null
        if (!donor.has(StudioRole.MOUTH) || !base.has(StudioRole.EYES)) return null
        val map = StudioTransform.circleToCircle(donor.entry.anchor, faceCircle(base))
        val out = ArrayList<StudioOp>()
        out.addAll(plain(base, StudioRole.HEAD))
        out.addAll(plain(base, StudioRole.CHEEKS))
        out.addAll(features(donor, listOf(StudioRole.MOUTH), map, base))
        out.addAll(plain(base, StudioRole.EYES))
        out.addAll(plain(base, StudioRole.EXTRA))
        out.addAll(plain(base, StudioRole.TOP))
        return out
    }

    private fun swapFace(base: StudioEmoji, donor: StudioEmoji): List<StudioOp>? {
        if (!base.entry.kind.takesFeatures || !donor.entry.kind.givesFeatures) return null
        val map = StudioTransform.circleToCircle(donor.entry.anchor, faceCircle(base))
        val out = ArrayList<StudioOp>()
        out.addAll(plain(base, StudioRole.HEAD))
        out.addAll(features(donor, FEATURE_ORDER, map, base))
        out.addAll(plain(base, StudioRole.TOP))
        return out
    }

    private fun giveFace(base: StudioEmoji, donor: StudioEmoji): List<StudioOp>? {
        if (!base.entry.kind.takesFace || !donor.entry.kind.givesFeatures) return null
        if (base.entry.anchor.r < MIN_FACE_RADIUS) return null
        // Glasses have two holes and no body: a face would sit inside one lens.
        if (base.entry.wear?.slot == StudioWearSlot.EYES) return null
        val map = StudioTransform.circleToCircle(donor.entry.anchor, base.entry.anchor, GIVE_FACE_ZOOM)
        val out = ArrayList<StudioOp>()
        out.addAll(plain(base))
        out.addAll(features(donor, FEATURE_ORDER, map, base))
        return out
    }

    private fun wear(base: StudioEmoji, donor: StudioEmoji): List<StudioOp>? {
        val wear = donor.entry.wear ?: return null
        if (base.entry.wear != null) return null
        val kind = base.entry.kind
        val head = faceCircle(base)
        if (!kind.takesFeatures && head.r < MIN_WEAR_RADIUS) return null
        val box = donor.bounds
        if (box.isEmpty) return null
        val scale = wear.scale * 2f * head.r / box.width
        val cx = head.cx + wear.dx * head.r
        val edge = head.cy + wear.dy * head.r
        // A hat is placed by its lower edge, so that hats of every height sit on the head alike.
        val cy = if (wear.slot == StudioWearSlot.HEAD_TOP) edge - scale * box.height / 2f else edge
        val map = StudioTransform(a = scale, d = scale, e = cx - scale * box.centerX, f = cy - scale * box.centerY)
        val out = ArrayList<StudioOp>()
        out.addAll(inRoleOrder(base))
        for (part in donor.parts) out.add(StudioFill(part.path, part.argb, part.evenOdd, map))
        return out
    }

    private fun tint(base: StudioEmoji, donor: StudioEmoji): List<StudioOp>? {
        val from = base.entry.palette.firstOrNull() ?: return null
        val to = donor.entry.palette.firstOrNull() ?: return null
        if (!coloursDiffer(from, to)) return null
        // The yellow of a plain face says nothing about that face, so it is not handed on.
        if (donor.entry.kind.givesFeatures && !coloursDiffer(to, FACE_YELLOW)) return null
        val repaint = StudioColor.repaint(from, to)
        val whole = !base.entry.kind.takesFeatures
        var changed = 0f
        var all = 0f
        val ops = inRoleOrder(base) { part ->
            val mine = whole || part.role == StudioRole.HEAD || part.role == StudioRole.TOP
            val argb = if (mine) repaint(part.argb) else part.argb
            val size = part.path.bounds.width * part.path.bounds.height
            all += size
            if (argb != part.argb) changed += size
            argb
        }
        // A new colour on a small detail only (the tongue of a white ghost) is not a blend worth showing.
        return if (all > 0f && changed / all >= MIN_TINT_SHARE) ops else null
    }

    private fun pattern(base: StudioEmoji, donor: StudioEmoji): List<StudioOp>? {
        // Small faces as a pattern turn into noise, so only plain things and hearts are repeated.
        if (donor.entry.kind != StudioKind.THING && donor.entry.kind != StudioKind.HEART) return null
        val mine = base.entry.palette.firstOrNull()
        val theirs = donor.entry.palette.firstOrNull()
        if (mine != null && theirs != null && !standsOut(theirs, mine)) return null
        val shapeRoles = if (base.entry.kind.takesFeatures) setOf(StudioRole.HEAD) else setOf(StudioRole.BODY)
        val shape = base.parts.filter { it.role in shapeRoles && (it.argb ushr 24) >= 0x80 }
        val box = shape.fold(StudioRect.EMPTY) { acc, part -> acc.union(part.path.bounds) }
        val tile = donor.bounds
        if (shape.isEmpty() || box.isEmpty || tile.isEmpty) return null
        val ground = StudioColor.withRgb(0xFF shl 24, base.entry.palette.firstOrNull() ?: shape.first().argb)
        val out = ArrayList<StudioOp>()
        for (part in shape) out.add(StudioFill(part.path, ground, evenOdd = false))
        out.add(StudioClipStart(shape.map { it.path }))
        val scale = PATTERN_TILE / max(tile.width, tile.height)
        var row = 0
        var y = box.top - PATTERN_STEP / 2f
        while (y < box.bottom + PATTERN_STEP) {
            var x = box.left - PATTERN_STEP / 2f + if (row % 2 == 1) PATTERN_STEP / 2f else 0f
            while (x < box.right + PATTERN_STEP) {
                val map = StudioTransform(
                    a = scale, d = scale, e = x - scale * tile.centerX, f = y - scale * tile.centerY,
                )
                for (part in donor.parts) out.add(StudioFill(part.path, part.argb, part.evenOdd, map))
                x += PATTERN_STEP
            }
            y += PATTERN_STEP
            row++
        }
        out.add(StudioClipEnd)
        if (base.entry.kind.takesFeatures) {
            for (role in FEATURE_ORDER) out.addAll(plain(base, role))
            out.addAll(plain(base, StudioRole.TOP))
        }
        return out
    }

    /** False for two greys and for two colours of one family, which would not tell a blend from its base. */
    private fun coloursDiffer(first: Int, second: Int): Boolean {
        val firstNeutral = StudioColor.isNeutral(first)
        val secondNeutral = StudioColor.isNeutral(second)
        return when {
            firstNeutral && secondNeutral -> false
            firstNeutral != secondNeutral -> true
            else -> {
                val distance = StudioColor.hueDistance(StudioColor.toHsl(first).h, StudioColor.toHsl(second).h)
                distance >= MIN_TINT_HUE_DISTANCE
            }
        }
    }

    /** True when small shapes in [colour] can be told from a ground in [ground]. */
    private fun standsOut(colour: Int, ground: Int): Boolean {
        if (abs(StudioColor.luma(colour) - StudioColor.luma(ground)) >= MIN_PATTERN_LUMA_DISTANCE) return true
        if (StudioColor.isNeutral(colour) || StudioColor.isNeutral(ground)) return false
        val distance = StudioColor.hueDistance(StudioColor.toHsl(colour).h, StudioColor.toHsl(ground).h)
        return distance >= MIN_PATTERN_HUE_DISTANCE
    }

    private fun plain(emoji: StudioEmoji, role: StudioRole? = null): List<StudioFill> {
        return emoji.parts.filter { role == null || it.role == role }.map { StudioFill(it.path, it.argb, it.evenOdd) }
    }

    /** All parts of [emoji] in the order they are stacked: head, cheeks, mouth, eyes, extras, top, body. */
    private fun inRoleOrder(emoji: StudioEmoji, colour: (StudioPart) -> Int = { it.argb }): List<StudioOp> {
        val order = listOf(StudioRole.BODY, StudioRole.HEAD) + FEATURE_ORDER + StudioRole.TOP
        val out = ArrayList<StudioOp>(emoji.parts.size)
        for (role in order) {
            for (part in emoji.parts) if (part.role == role) out.add(StudioFill(part.path, colour(part), part.evenOdd))
        }
        return out
    }

    /**
     * The parts of [donor] with [roles], moved by [map] onto [base], repainted where they would not show:
     * a dark line on a dark body turns light, and the white of an eye on a white body turns soft grey.
     */
    private fun features(
        donor: StudioEmoji,
        roles: List<StudioRole>,
        map: StudioTransform,
        base: StudioEmoji,
    ): List<StudioFill> {
        val out = ArrayList<StudioFill>()
        val lights = donor.parts.filter { it.role in roles && StudioColor.luma(it.argb) > 0.8f }
        for (role in roles) {
            for (part in donor.parts) {
                if (part.role != role) continue
                val box = part.path.bounds
                val under = colourUnder(base, map.mapX(box.centerX, box.centerY), map.mapY(box.centerX, box.centerY))
                val luma = StudioColor.luma(part.argb)
                val onLightPart = lights.any { it !== part && it.path.contains(box.centerX, box.centerY) }
                val argb = when {
                    luma < LINE_LUMA && !onLightPart && under != null && StudioColor.luma(under) < DARK_LUMA ->
                        StudioColor.withRgb(part.argb, LIGHT_FEATURE)
                    luma > 0.97f && under != null && StudioColor.luma(under) > VERY_LIGHT_LUMA ->
                        StudioColor.withRgb(part.argb, SOFT_WHITE)
                    else -> part.argb
                }
                out.add(StudioFill(part.path, argb, part.evenOdd, map))
            }
        }
        return out
    }

    /** The colour of the topmost head or body part of [emoji] that covers the point, if any. */
    private fun colourUnder(emoji: StudioEmoji, x: Float, y: Float): Int? {
        for (i in emoji.parts.indices.reversed()) {
            val part = emoji.parts[i]
            if (part.role != StudioRole.HEAD && part.role != StudioRole.BODY) continue
            if ((part.argb ushr 24) < 0x80) continue
            if (part.path.contains(x, y)) return part.argb
        }
        return null
    }
}
