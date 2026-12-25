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

import java.io.File
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Emoji Studio against the parts pack that ships in the app: these tests read the real files under
 * `app/src/main/assets/ime/emojistudio`, so a pack that the keyboard cannot blend fails here.
 */
class EmojiStudioTest {
    private val packDir: File = run {
        val relative = "src/main/assets/ime/emojistudio"
        val module = listOf(File("."), File("app")).firstOrNull { File(it, relative).isDirectory }
            ?: error("Could not locate the app module directory from ${File(".").absolutePath}")
        File(module, relative)
    }
    private val pack = StudioPack(
        StudioPackSource { name -> File(packDir, name).takeIf { it.isFile }?.readText(Charsets.UTF_8) },
        maxShards = 64,
    )

    private fun emoji(name: String): StudioEmoji {
        val entry = pack.index.entries.firstOrNull { it.name == name } ?: error("No emoji named '$name' in the pack")
        return assertNotNull(pack.emoji(entry), "outlines of '$name'")
    }

    // ----- the pack

    @Test
    fun `every emoji of the index has outlines and a place for a face`() {
        val index = pack.index
        val record = File(packDir, "PROVENANCE.json").readText()
        val stated = Regex("\"emoji\": (\\d+)").find(record)!!.groupValues[1].toInt()
        assertEquals(stated, index.size, "PROVENANCE.json states how many emoji the pack holds")
        assertTrue(index.size > 900)
        for (entry in index.entries) {
            val emoji = assertNotNull(pack.emoji(entry), entry.name)
            assertTrue(emoji.parts.isNotEmpty(), entry.name)
            assertFalse(emoji.bounds.isEmpty, entry.name)
            assertTrue(StudioComposition.of(emoji).isDrawable, "${entry.name} can be drawn")
            assertTrue(entry.anchor.r > 0f && entry.palette.isNotEmpty(), entry.name)
            if (entry.kind.givesFeatures) assertTrue(emoji.has(StudioRole.HEAD), "${entry.name} has a head")
            if (entry.kind.takesFeatures) assertTrue(emoji.has(StudioRole.EYES), "${entry.name} has eyes")
            if (!entry.kind.takesFeatures) assertTrue(emoji.parts.all { it.role == StudioRole.BODY }, entry.name)
        }
    }

    @Test
    fun `an emoji is found by its character with or without the variation selector`() {
        val index = pack.index
        assertEquals("grinning face", index.byGlyph("\uD83D\uDE00")?.name)
        assertEquals("red heart", index.byGlyph("\u2764\uFE0F")?.name)
        assertEquals("red heart", index.byGlyph("\u2764")?.name)
        assertNull(index.byGlyph("x"))
        assertEquals(index.entries.size, index.entries.map { it.id }.toSet().size, "ids are unique")
        assertTrue(index.entries.all { StudioMixSpec.parse("eyes_${it.id}_${it.id}") != null }, "ids fit a file name")
    }

    @Test
    fun `a pack that cannot be read gives an empty index instead of a crash`() {
        val missing = StudioPack(StudioPackSource { null })
        assertEquals(0, missing.index.size)
        assertNull(missing.emoji("1f600"))
        val damaged = StudioPack(StudioPackSource { "not\ta\tpack\n\u0000\n" })
        assertEquals(0, damaged.index.size)
    }

    @Test
    fun `a pack that fails while it is read gives nothing and is read again the next time`() {
        var isBroken = true
        var indexReads = 0
        val flaky = StudioPack(
            StudioPackSource { name ->
                if (name == StudioIndex.FILE_NAME) indexReads++
                if (isBroken) throw java.io.IOException("the storage is not there")
                File(packDir, name).takeIf { it.isFile }?.readText(Charsets.UTF_8)
            },
        )
        assertEquals(0, flaky.index.size)
        assertNull(flaky.emoji("1f600"))
        isBroken = false
        val entry = assertNotNull(flaky.index.byId("1f600"), "the index is read again once it can be")
        val readsSoFar = indexReads
        assertTrue(flaky.index.size > 900)
        assertEquals(readsSoFar, indexReads, "a good index is read once")
        isBroken = true
        assertNull(flaky.emoji(entry), "the file of the outlines cannot be read")
        assertEquals(0, flaky.shardsInMemory, "nothing is remembered of a failed read")
        isBroken = false
        assertNotNull(flaky.emoji(entry), "and the next request reads it")
    }

    @Test
    fun `a damaged line of the index costs one emoji and never a second entry with the same id`() {
        val lines = File(packDir, StudioIndex.FILE_NAME).readLines().filter { it.isNotEmpty() && it[0] != '#' }
        val good = lines.take(3)
        val noSize = good[2].split('\t').toMutableList().also { cols ->
            cols[0] = "1f9ff"
            cols[1] = "\uD83E\uDDFF"
            cols[5] = cols[5].substringBeforeLast(',') + ",0"
        }.joinToString("\t")
        val text = (good + good[0] + noSize + "1f600\tbroken" + "").joinToString("\n")
        val index = StudioIndex.parse(text)
        assertEquals(3, index.size, "three good lines; the repeated, the sizeless and the short one are dropped")
        assertEquals(good.map { it.substringBefore('\t') }, index.entries.map { it.id })
        assertNull(index.byId("1f9ff"), "a place for a face without a size is no place")
    }

    @Test
    fun `only a few pack files are held at a time and all are let go on request`() {
        var reads = 0
        val small = StudioPack(
            StudioPackSource { name ->
                if (name != StudioIndex.FILE_NAME) reads++
                File(packDir, name).takeIf { it.isFile }?.readText(Charsets.UTF_8)
            },
            maxShards = 2,
        )
        val oneOfEach = small.index.entries.distinctBy { it.shard }
        assertTrue(oneOfEach.size > 4, "the pack has several files")
        for (entry in oneOfEach) {
            assertNotNull(small.emoji(entry))
            assertTrue(small.shardsInMemory <= 2)
        }
        assertEquals(oneOfEach.size, reads)
        // The one used last is still there and is not read again.
        assertNotNull(small.emoji(oneOfEach.last()))
        assertEquals(oneOfEach.size, reads)
        small.trim()
        assertEquals(0, small.shardsInMemory)
        assertNotNull(small.emoji(oneOfEach.last()), "read again after a trim")
        assertEquals(oneOfEach.size + 1, reads)
    }

    // ----- outlines and geometry

    @Test
    fun `the path text form is read strictly`() {
        val square = assertNotNull(StudioPath.parse("M0 0L1000 0L1000 1000L0 1000Z"))
        assertEquals(StudioRect(0f, 0f, 10f, 10f), square.bounds)
        assertTrue(square.contains(5f, 5f))
        assertFalse(square.contains(11f, 5f))
        assertFalse(square.contains(-0.1f, 5f))
        val curve = assertNotNull(StudioPath.parse("M0 0C0 1000 1000 1000 1000 0Q500 -500 0 0Z"))
        assertTrue(curve.contains(5f, 4f))
        for (bad in listOf("", "L1 1", "M1", "M1 2 3", "M1 2X", "M1.5 2", "M1 2L", "m1 2")) {
            assertNull(StudioPath.parse(bad), "'$bad' is not a path")
        }
    }

    @Test
    fun `a circle is mapped onto another circle`() {
        val map = StudioTransform.circleToCircle(StudioCircle(16f, 16f, 14f), StudioCircle(10f, 20f, 7f))
        assertEquals(10f, map.mapX(16f, 16f), 1e-4f)
        assertEquals(20f, map.mapY(16f, 16f), 1e-4f)
        assertEquals(17f, map.mapX(30f, 16f), 1e-4f)
        val both = StudioTransform.translate(1f, 2f).after(StudioTransform.scale(2f, 2f))
        assertEquals(7f, both.mapX(3f, 0f), 1e-4f)
        assertEquals(2f, both.mapY(3f, 0f), 1e-4f)
    }

    // ----- colour

    @Test
    fun `a repaint changes the colour family of the main colour and nothing else`() {
        val red = 0xF8312F
        val yellow = 0xFFB02E
        val green = 0x00D26A
        val repaint = StudioColor.repaint(from = red, to = yellow)
        val painted = repaint(0xFF000000.toInt() or red)
        assertEquals(0xFF, painted ushr 24, "the opacity stays")
        assertTrue(StudioColor.hueDistance(StudioColor.toHsl(painted).h, StudioColor.toHsl(yellow).h) < 4f)
        assertEquals(0xFF000000.toInt() or green, repaint(0xFF000000.toInt() or green), "a leaf stays green")
        assertEquals(0xFFFFFFFF.toInt(), repaint(0xFFFFFFFF.toInt()), "white stays white")
        for (rgb in listOf(red, yellow, green, 0x402A32, 0x5092FF)) {
            val back = StudioColor.fromHsl(StudioColor.toHsl(rgb))
            for (shift in listOf(16, 8, 0)) {
                val drift = abs(((rgb shr shift) and 0xFF) - ((back shr shift) and 0xFF))
                assertTrue(drift <= 1, "round trip of %06X".format(rgb))
            }
        }
        assertTrue(StudioColor.isNeutral(0xFFFFFF) && StudioColor.isNeutral(0x9B9B9B) && !StudioColor.isNeutral(red))
    }

    // ----- blending

    @Test
    fun `two faces swap eyes mouths and whole expressions in both orders`() {
        val a = emoji("face with tears of joy")
        val b = emoji("pouting face")
        val mixes = StudioComposer.suggest(a, b, limit = 12)
        val styles = mixes.map { it.spec.style to it.spec.baseId }.toSet()
        for (style in listOf(StudioStyle.FACE, StudioStyle.EYES, StudioStyle.MOUTH)) {
            assertTrue(style to a.entry.id in styles, "$style on the first face")
            assertTrue(style to b.entry.id in styles, "$style on the second face")
        }
        assertTrue(mixes.any { it.spec.style == StudioStyle.TINT }, "the red of the pouting face is handed on")
        assertValid(a, b, mixes)
    }

    @Test
    fun `a blend that would equal one of the two emoji is not offered`() {
        // Both share one head, so the whole expression of one on the head of the other is that other emoji.
        val a = emoji("grinning face")
        val b = emoji("winking face")
        val mixes = StudioComposer.suggest(a, b, limit = 12)
        assertTrue(mixes.none { it.spec.style == StudioStyle.FACE })
        assertTrue(mixes.any { it.spec.style == StudioStyle.EYES })
        assertValid(a, b, mixes)
    }

    @Test
    fun `a face wears a crown and a crown never wears a face`() {
        val face = emoji("grinning face")
        val crown = emoji("crown")
        val mixes = StudioComposer.suggest(face, crown)
        assertEquals(StudioStyle.WEAR, mixes.first().spec.style)
        assertEquals(face.entry.id, mixes.first().spec.baseId)
        assertNull(StudioComposer.compose(StudioStyle.WEAR, crown, face))
        assertTrue(mixes.first().composition.bounds.top < 2f, "the crown stands above the head")
        assertValid(face, crown, mixes)
    }

    @Test
    fun `a fruit gets the expression of a face and a face is never given a second face`() {
        val face = emoji("smiling face with heart-eyes")
        val apple = emoji("red apple")
        val mixes = StudioComposer.suggest(face, apple)
        val given = mixes.first { it.spec.style == StudioStyle.GIVE_FACE }
        assertEquals(apple.entry.id, given.spec.baseId)
        assertEquals(mixes.first().spec, given.spec, "the face on the fruit is the first blend offered")
        assertNull(StudioComposer.compose(StudioStyle.GIVE_FACE, face, apple))
        assertNull(StudioComposer.compose(StudioStyle.GIVE_FACE, emoji("ghost"), face), "a ghost has its own face")
        assertValid(face, apple, mixes)
    }

    @Test
    fun `an animal face takes the features of a face and gives none`() {
        val panda = emoji("panda")
        val face = emoji("crying face")
        val mixes = StudioComposer.suggest(panda, face, limit = 12)
        assertTrue(mixes.any { it.spec.style == StudioStyle.EYES && it.spec.baseId == panda.entry.id })
        assertTrue(mixes.none { it.spec.style in FEATURE_STYLES && it.spec.baseId == face.entry.id })
        assertValid(panda, face, mixes)
    }

    @Test
    fun `two things take each other's colour and pattern`() {
        val apple = emoji("red apple")
        val star = emoji("star")
        val mixes = StudioComposer.suggest(apple, star, limit = 12)
        assertEquals(
            setOf(StudioStyle.TINT to apple.entry.id, StudioStyle.TINT to star.entry.id,
                StudioStyle.PATTERN to apple.entry.id, StudioStyle.PATTERN to star.entry.id),
            mixes.map { it.spec.style to it.spec.baseId }.toSet(),
        )
        val pattern = mixes.first { it.spec.style == StudioStyle.PATTERN }.composition
        assertTrue(pattern.ops.any { it is StudioClipStart } && pattern.ops.any { it is StudioClipEnd })
        assertValid(apple, star, mixes)
    }

    @Test
    fun `the same emoji twice and a pair without a blend give nothing`() {
        val face = emoji("grinning face")
        assertTrue(StudioComposer.suggest(face, face).isEmpty())
        for (style in StudioStyle.entries) assertNull(StudioComposer.compose(style, face, face))
        // Two white beings with faces of their own: no feature to hand on, no colour, no pattern.
        assertTrue(StudioComposer.suggest(emoji("ghost"), emoji("skull")).isEmpty())
    }

    @Test
    fun `a blend is made again from its name and only from its own two emoji`() {
        val a = emoji("smiling face with sunglasses")
        val b = emoji("dog face")
        for (mix in StudioComposer.suggest(a, b, limit = 12)) {
            val spec = assertNotNull(StudioMixSpec.parse(mix.spec.key), mix.spec.key)
            assertEquals(mix.spec, spec)
            val base = assertNotNull(pack.emoji(spec.baseId))
            val donor = assertNotNull(pack.emoji(spec.donorId))
            assertEquals(mix.composition.signature, StudioComposer.compose(spec, base, donor)?.signature)
            assertNull(StudioComposer.compose(spec, donor, base), "the order is part of the name")
        }
        val bad = listOf(
            "", "eyes_1f600", "eyes_1f600_1f60e_x", "nope_1f600_1f60e", "eyes_../x_1f600", "eyes_1F600_1f60e",
        )
        for (key in bad) assertNull(StudioMixSpec.parse(key), "'$key' names no blend")
    }

    @Test
    fun `no rule fails on any emoji of the pack`() {
        // Every emoji against a face, an animal face, a heart, a thing, a wearable and a being, both ways.
        val partners = listOf(
            "grinning face", "pouting face", "frog", "red heart", "red apple", "crown", "glasses", "ghost",
        ).map { emoji(it) }
        var blends = 0
        for (entry in pack.index.entries) {
            val one = assertNotNull(pack.emoji(entry))
            for (other in partners) {
                val mixes = StudioComposer.suggest(one, other, limit = 14)
                blends += mixes.size
                assertValid(one, other, mixes)
            }
        }
        assertTrue(blends > 10_000, "the pack blends: $blends blends")
    }

    /** What must hold for every list of blends that is offered for [a] and [b]. */
    private fun assertValid(a: StudioEmoji, b: StudioEmoji, mixes: List<StudioMix>) {
        val label = "${a.entry.name} + ${b.entry.name}"
        val plain = setOf(StudioComposition.of(a).signature, StudioComposition.of(b).signature)
        assertEquals(mixes.size, mixes.map { it.composition.signature }.toSet().size, "$label: no blend twice")
        assertEquals(mixes.size, mixes.map { it.spec }.toSet().size, "$label: no name twice")
        for (mix in mixes) {
            val which = "$label, ${mix.spec.key}"
            assertTrue(mix.composition.signature !in plain, "$which: differs from both emoji")
            assertEquals(setOf(a.entry.id, b.entry.id), setOf(mix.spec.baseId, mix.spec.donorId), which)
            val box = mix.composition.bounds
            assertFalse(box.isEmpty, which)
            // One picture, never two emoji next to each other: that would be two canvases wide.
            assertTrue(box.width <= 1.5f * StudioComposition.CANVAS_UNITS, "$which: ${box.width} wide")
            assertTrue(box.height <= 2f * StudioComposition.CANVAS_UNITS, "$which: ${box.height} high")
            var depth = 0
            for (op in mix.composition.ops) {
                if (op is StudioClipStart) depth++
                if (op is StudioClipEnd) depth--
                assertTrue(depth >= 0, which)
            }
            assertEquals(0, depth, "$which: every clip is closed")
        }
    }

    @Test
    fun `every ready-made Nepali blend can be made from the pack and is offered for its pair`() {
        assertEquals(10, StudioPresets.NEPALI.size, "a name that cannot be read would be dropped silently")
        assertEquals(StudioPresets.NEPALI.size, StudioPresets.NEPALI.map { it.key }.toSet().size)
        assertNotNull(pack.index.byId(StudioPresets.NEPALI_TAB_EMOJI))
        val pictures = HashSet<Long>()
        for (spec in StudioPresets.NEPALI) {
            val base = assertNotNull(pack.emoji(spec.baseId), spec.key)
            val donor = assertNotNull(pack.emoji(spec.donorId), spec.key)
            val made = assertNotNull(StudioComposer.compose(spec, base, donor), spec.key)
            assertTrue(made.ops.isNotEmpty(), spec.key)
            pictures.add(made.signature)
            // The same blend is what the two pickers give for this pair, so a preset is no special case.
            val offered = StudioComposer.suggest(base, donor, limit = 12).map { it.spec }
            assertTrue(spec in offered, "${spec.key} is among $offered")
        }
        assertEquals(StudioPresets.NEPALI.size, pictures.size, "no two presets look the same")
    }

    @Test
    fun `a blend that cannot be drawn is not a blend`() {
        val face = emoji("grinning face")
        val whole = StudioComposition.of(face)
        assertTrue(whole.isDrawable)
        assertFalse(StudioComposition(emptyList()).isDrawable, "nothing to paint")
        val fill = whole.ops.filterIsInstance<StudioFill>().first()
        val astray = StudioFill(fill.path, fill.argb, fill.evenOdd, StudioTransform(a = Float.NaN))
        assertFalse(StudioComposition(listOf(astray)).isDrawable, "moved by a number that is none")
        val endless = StudioFill(fill.path, fill.argb, fill.evenOdd, StudioTransform(e = Float.POSITIVE_INFINITY))
        assertFalse(StudioComposition(listOf(endless)).isDrawable, "moved out of every picture")
        val onlyClip = listOf(StudioClipStart(listOf(fill.path), fill.transform), StudioClipEnd)
        assertFalse(StudioComposition(onlyClip).isDrawable, "a clip paints nothing")
    }

    // ----- drawing

    @Test
    fun `a blend is drawn on a transparent background and the same way every time`() {
        val mixes = StudioComposer.suggest(emoji("grinning face"), emoji("crown"))
        val size = 128
        val image = StudioTestRaster.render(mixes.first().composition, size, size * 0.04f)
        for ((x, y) in listOf(0 to 0, size - 1 to 0, 0 to size - 1, size - 1 to size - 1)) {
            assertEquals(0, image.alpha(x, y), "corner $x,$y is transparent")
        }
        assertEquals(0xFF, image.alpha(size / 2, size * 2 / 3), "the face is painted")
        var painted = 0
        for (y in 0 until size) for (x in 0 until size) if (image.alpha(x, y) != 0) painted++
        assertTrue(painted > size * size / 5, "$painted pixels painted")
        for (edge in 0 until size) {
            assertEquals(0, image.alpha(edge, 0), "nothing touches the upper edge")
            assertEquals(0, image.alpha(0, edge), "nothing touches the left edge")
        }
        val again = StudioTestRaster.render(mixes.first().composition, size, size * 0.04f)
        for (y in 0 until size) for (x in 0 until size) assertEquals(image.argb(x, y), again.argb(x, y))
    }

    @Test
    fun `a half transparent colour lets the colour below show through`() {
        assertEquals(0xFF112233.toInt(), StudioTestRaster.over(0xFF112233.toInt(), 0xFF445566.toInt()))
        assertEquals(0xFF445566.toInt(), StudioTestRaster.over(0x00112233, 0xFF445566.toInt()))
        assertEquals(0x80FFFFFF.toInt(), StudioTestRaster.over(0x80FFFFFF.toInt(), 0))
        val mixed = StudioTestRaster.over(0x80FFFFFF.toInt(), 0xFF000000.toInt())
        assertEquals(0xFF, mixed ushr 24)
        assertEquals(0x80, mixed and 0xFF)
    }

    @Test
    fun `a pattern stays inside the shape it fills`() {
        val heart = emoji("red heart")
        val pattern = assertNotNull(StudioComposer.compose(StudioStyle.PATTERN, heart, emoji("star")))
        val plain = StudioTestRaster.render(StudioComposition.of(heart), 96, 4f)
        // Drawn with the view of the plain heart, so that the two pictures can be laid over each other.
        val image = StudioTestRaster(96, 96)
        pattern.paint(image, StudioComposition.of(heart).fitInto(96, 4f))
        var outside = 0
        var inside = 0
        val colours = HashSet<Int>()
        for (y in 0 until 96) for (x in 0 until 96) {
            if (image.alpha(x, y) != 0 && plain.alpha(x, y) == 0) outside++
            if (image.alpha(x, y) != 0) {
                inside++
                colours.add(image.argb(x, y))
            }
        }
        assertEquals(0, outside, "pixels of the pattern outside the heart")
        assertTrue(inside > 96 * 96 / 4, "$inside pixels painted")
        assertTrue(colours.size >= 2, "the stars are seen on the heart")
    }

    // ----- history, cache, search

    @Test
    fun `recent blends keep their order and their limit and favourites are toggled`() {
        val specs = (0 until StudioHistory.MAX_RECENT + 5).map {
            StudioMixSpec(StudioStyle.EYES, "1f600", "1f%03x".format(it))
        }
        var history = StudioHistory.EMPTY
        for (spec in specs) history = history.used(spec)
        assertEquals(StudioHistory.MAX_RECENT, history.recent.size)
        assertEquals(specs.last(), history.recent.first())
        history = history.used(specs[10])
        assertEquals(specs[10], history.recent.first())
        assertEquals(StudioHistory.MAX_RECENT, history.recent.toSet().size, "no blend twice")

        history = history.toggleFavourite(specs[3]).toggleFavourite(specs[4])
        assertTrue(history.isFavourite(specs[3]) && history.isFavourite(specs[4]))
        assertEquals(specs[4], history.favourites.first())
        history = history.toggleFavourite(specs[3])
        assertFalse(history.isFavourite(specs[3]))

        assertEquals(history, StudioHistory.decode(history.encode()))
        assertEquals(listOf(specs[4]), history.withoutRecent().favourites)
        assertTrue(history.withoutRecent().recent.isEmpty())
        for (damaged in listOf("", "r=;f=", "garbage", "r=eyes_1f600;f=,,", "r=eyes_../../x_1f600")) {
            assertTrue(StudioHistory.decode(damaged).isEmpty, "'$damaged' is read as an empty history")
        }
        val half = StudioHistory.decode("r=eyes_1f600_1f60e,broken,eyes_1f600_1f60e;x=1")
        assertEquals(listOf(StudioMixSpec(StudioStyle.EYES, "1f600", "1f60e")), half.recent)
    }

    @Test
    fun `a sent blend is filed under its pair order style size and format and old files go first`() {
        val spec = StudioMixSpec(StudioStyle.WEAR, "1f600", "1f451")
        val name = StudioCachePolicy.fileName(spec, 512, "png")
        assertEquals("mix_v${StudioCachePolicy.RENDER_VERSION}_wear_1f600_1f451_512.png", name)
        val names = setOf(
            name,
            StudioCachePolicy.fileName(spec.copy(baseId = "1f451", donorId = "1f600"), 512, "png"),
            StudioCachePolicy.fileName(spec.copy(style = StudioStyle.TINT), 512, "png"),
            StudioCachePolicy.fileName(spec, 256, "png"),
            StudioCachePolicy.fileName(spec, 512, "webp", "wa"),
        )
        assertEquals(5, names.size)
        assertTrue(names.all { Regex("[a-z0-9_.-]+").matches(it) && StudioCachePolicy.isCurrent(it) })

        val entries = listOf(
            StudioCachePolicy.Entry("mix_v0_old.png", 10, lastUsed = 900),
            StudioCachePolicy.Entry("mix_v${StudioCachePolicy.RENDER_VERSION}_a.png", 400, lastUsed = 100),
            StudioCachePolicy.Entry("mix_v${StudioCachePolicy.RENDER_VERSION}_b.png", 400, lastUsed = 300),
            StudioCachePolicy.Entry("mix_v${StudioCachePolicy.RENDER_VERSION}_c.png", 400, lastUsed = 200),
        )
        assertEquals(listOf("mix_v0_old.png"), StudioCachePolicy.toDelete(entries))
        assertEquals(
            setOf("mix_v0_old.png", "mix_v${StudioCachePolicy.RENDER_VERSION}_a.png"),
            StudioCachePolicy.toDelete(entries, maxFiles = 2).toSet(),
        )
        assertEquals(
            setOf("mix_v0_old.png", "mix_v${StudioCachePolicy.RENDER_VERSION}_a.png",
                "mix_v${StudioCachePolicy.RENDER_VERSION}_c.png"),
            StudioCachePolicy.toDelete(entries, maxBytes = 500).toSet(),
        )
    }

    @Test
    fun `search answers Nepali words through the keyboard's search and English words from the pack`() {
        val asked = ArrayList<String>()
        val search = StudioSearch(pack.index) { query, _ ->
            asked.add(query)
            // What the keyboard's own search would answer: emoji characters, some of them not in the pack.
            if (query == "खुसी" || query == "khusi") {
                listOf("\uD83D\uDE00", "\uD83C\uDDF3\uD83C\uDDF5", "\u2764\uFE0F")
            } else {
                emptyList()
            }
        }
        assertEquals(listOf("grinning face", "red heart"), search.search("खुसी").map { it.name })
        assertEquals("grinning face", search.search(" Khusi ").first().name)
        assertEquals(listOf("खुसी", "khusi"), asked)

        val apples = search.search("apple").map { it.name }
        assertTrue(apples.containsAll(listOf("red apple", "green apple")), apples.toString())
        assertEquals("crown", search.search("crown").first().name)
        assertTrue(search.search("zzzzqq").isEmpty())
        assertTrue(search.search("   ").isEmpty())
        assertEquals(3, search.search("a", limit = 3).size)
    }

    private companion object {
        val FEATURE_STYLES = setOf(StudioStyle.FACE, StudioStyle.EYES, StudioStyle.MOUTH)
    }
}
