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

/** What an emoji of the pack is, which decides how it can be blended. */
enum class StudioKind(val code: String) {
    /** A round smiley whose head, eyes and mouth are separate parts. */
    FACE("face"),

    /** A cat smiley: taken apart like a round smiley, with its own head. */
    CREATURE("creature"),

    /** An animal face whose dot eyes and small mouth can be replaced by those of a smiley. */
    ANIMAL("animal"),

    /** A plain heart. */
    HEART("heart"),

    /** Anything else without a face: kept whole, with a place where a face fits. */
    THING("thing"),

    /** Kept whole and has a face of its own, so it never gets a second one. */
    BEING("being");

    /** `true` when this emoji has an expression worth giving to another one. */
    val givesFeatures: Boolean get() = this == FACE || this == CREATURE

    /** `true` when the eyes and mouth of this emoji can be replaced. */
    val takesFeatures: Boolean get() = this == FACE || this == CREATURE || this == ANIMAL

    /** `true` when a face can simply be put on this emoji. */
    val takesFace: Boolean get() = this == HEART || this == THING

    companion object {
        fun fromCode(code: String): StudioKind? = entries.firstOrNull { it.code == code }
    }
}

/** The role an outline plays in its emoji (see `tools/emoji-studio/studio_rules.py`). */
enum class StudioRole(val code: String) {
    HEAD("head"),
    CHEEKS("cheeks"),
    MOUTH("mouth"),
    EYES("eyes"),
    EXTRA("extra"),
    TOP("top"),
    BODY("body");

    companion object {
        fun fromCode(code: String): StudioRole? = entries.firstOrNull { it.code == code }
    }
}

/** The groups of the picker, in the order of the pack. */
enum class StudioGroup(val code: Char) {
    SMILEYS('S'),
    ANIMALS('A'),
    FOOD('F'),
    ACTIVITIES('C'),
    TRAVEL('T'),
    OBJECTS('O'),
    SYMBOLS('Y');

    companion object {
        fun fromCode(code: Char): StudioGroup? = entries.firstOrNull { it.code == code }
    }
}

/** Where a wearable emoji goes on a face. */
enum class StudioWearSlot(val code: String) {
    /** On top of the head: hats and crowns. */
    HEAD_TOP("top"),

    /** Over the eyes: glasses. */
    EYES("eyes"),

    /** Beside the head: a bow, a flower behind the ear. */
    SIDE("side");

    companion object {
        fun fromCode(code: String): StudioWearSlot? = entries.firstOrNull { it.code == code }
    }
}

/**
 * How an emoji is worn on a face: its width against the width of the head ([scale]) and the offset of
 * its centre from the centre of the head in head radii ([dx], [dy]; negative [dy] is up).
 */
data class StudioWear(val slot: StudioWearSlot, val scale: Float, val dx: Float, val dy: Float)

/** One filled outline of an emoji. [argb] carries the opacity of the fill in its top byte. */
class StudioPart(
    val role: StudioRole,
    val argb: Int,
    val evenOdd: Boolean,
    val path: StudioPath,
)

/** One line of the pack index: everything known about an emoji without its outlines. */
data class StudioEntry(
    /** Lower-case hexadecimal code points joined by `-`, as Fluent Emoji writes them. */
    val id: String,
    val glyph: String,
    val shard: Int,
    val group: StudioGroup,
    val kind: StudioKind,
    /** The face of an emoji whose features can be replaced; otherwise the largest circle inside the emoji. */
    val anchor: StudioCircle,
    /** Main colours as `0xRRGGBB`, strongest first; never empty. */
    val palette: List<Int>,
    val wear: StudioWear?,
    /** English name (Unicode CLDR short name as carried by the artwork's metadata). */
    val name: String,
    val keywords: List<String>,
)

/** An emoji with its outlines, in drawing order. */
class StudioEmoji(val entry: StudioEntry, val parts: List<StudioPart>) {
    fun parts(role: StudioRole): List<StudioPart> = parts.filter { it.role == role }

    fun has(role: StudioRole): Boolean = parts.any { it.role == role }

    /** The box around every outline. */
    val bounds: StudioRect by lazy(LazyThreadSafetyMode.NONE) {
        parts.fold(StudioRect.EMPTY) { acc, part -> acc.union(part.path.bounds) }
    }
}

/** The pack index: which emoji exist, in picker order. */
class StudioIndex(val entries: List<StudioEntry>) {
    private val byId: Map<String, StudioEntry> = entries.associateBy { it.id }
    private val byGlyph: Map<String, StudioEntry> = HashMap<String, StudioEntry>(entries.size * 2).also { map ->
        for (entry in entries) {
            map.putIfAbsent(entry.glyph, entry)
            map.putIfAbsent(stripVariationSelectors(entry.glyph), entry)
        }
    }

    val size: Int get() = entries.size

    fun byId(id: String): StudioEntry? = byId[id]

    /** The entry for an emoji as text; an emoji presentation selector (U+FE0F) more or less does not matter. */
    fun byGlyph(glyph: String): StudioEntry? = byGlyph[glyph] ?: byGlyph[stripVariationSelectors(glyph)]

    fun inGroup(group: StudioGroup): List<StudioEntry> = entries.filter { it.group == group }

    companion object {
        const val FILE_NAME = "index.tsv"
        val EMPTY = StudioIndex(emptyList())
        private const val COLUMNS = 10

        fun stripVariationSelectors(text: String): String = text.replace("\uFE0F", "")

        /**
         * Reads `index.tsv`. Lines that do not parse are skipped, so one bad line never empties the picker,
         * and so is a second line with an id or an emoji that was already read: lists are keyed by them.
         */
        fun parse(text: String): StudioIndex {
            val out = ArrayList<StudioEntry>(1400)
            val ids = HashSet<String>()
            val glyphs = HashSet<String>()
            for (line in text.lineSequence()) {
                if (line.isEmpty() || line[0] == '#') continue
                val entry = parseLine(line) ?: continue
                if (ids.add(entry.id) && glyphs.add(entry.glyph)) out.add(entry)
            }
            return StudioIndex(out)
        }

        private fun parseLine(line: String): StudioEntry? {
            val cols = line.split('\t')
            if (cols.size < COLUMNS) return null
            val group = cols[3].singleOrNull()?.let { StudioGroup.fromCode(it) } ?: return null
            val kind = StudioKind.fromCode(cols[4]) ?: return null
            val anchor = cols[5].split(',').mapNotNull { it.toIntOrNull() }
            // A place for a face without a size would turn every blend with this emoji into nonsense.
            if (anchor.size != 3 || anchor[2] <= 0) return null
            val palette = cols[6].split(',').mapNotNull { it.toIntOrNull(16) }
            if (palette.isEmpty() || cols[0].isEmpty() || cols[1].isEmpty()) return null
            val shard = cols[2].toIntOrNull() ?: return null
            val unit = StudioPath.UNITS_PER_CANVAS_UNIT
            return StudioEntry(
                id = cols[0],
                glyph = cols[1],
                shard = shard,
                group = group,
                kind = kind,
                anchor = StudioCircle(anchor[0] / unit, anchor[1] / unit, anchor[2] / unit),
                palette = palette,
                wear = parseWear(cols[7]),
                name = cols[8],
                keywords = if (cols[9].isEmpty()) emptyList() else cols[9].split('|'),
            )
        }

        private fun parseWear(field: String): StudioWear? {
            if (field == "-" || field.isEmpty()) return null
            val cols = field.split(',')
            if (cols.size != 4) return null
            val slot = StudioWearSlot.fromCode(cols[0]) ?: return null
            val numbers = cols.drop(1).map { it.toIntOrNull() ?: return null }
            return StudioWear(slot, numbers[0] / 100f, numbers[1] / 100f, numbers[2] / 100f)
        }
    }
}

/** Reads the outlines of the emoji of one shard file (`parts-NN.tsv`). */
object StudioShard {
    fun fileName(shard: Int): String = "parts-" + shard.toString().padStart(2, '0') + ".tsv"

    /**
     * The outlines of every emoji in [text] by emoji id. An outline that does not parse is dropped
     * together with its whole emoji: a sticker with a missing eye is worse than no sticker.
     */
    fun parse(text: String): Map<String, List<StudioPart>> {
        val out = HashMap<String, List<StudioPart>>(96)
        var id: String? = null
        var parts = ArrayList<StudioPart>()
        var broken = false
        fun flush() {
            val key = id
            if (key != null && !broken && parts.isNotEmpty()) out[key] = parts
        }
        for (line in text.lineSequence()) {
            if (line.length < 3) continue
            when (line[0]) {
                'E' -> {
                    flush()
                    id = line.substring(2)
                    parts = ArrayList()
                    broken = false
                }
                'P' -> {
                    val part = parsePart(line)
                    if (part == null) broken = true else parts.add(part)
                }
            }
        }
        flush()
        return out
    }

    private fun parsePart(line: String): StudioPart? {
        // P <tab> role <tab> fill <tab> flags <tab> path
        val a = line.indexOf('\t', 2)
        val b = if (a < 0) -1 else line.indexOf('\t', a + 1)
        val c = if (b < 0) -1 else line.indexOf('\t', b + 1)
        if (c < 0) return null
        val role = StudioRole.fromCode(line.substring(2, a)) ?: return null
        val fill = line.substring(a + 1, b)
        val colour = fill.toLongOrNull(16) ?: return null
        val argb = when (fill.length) {
            6 -> (0xFF000000L or colour).toInt()
            8 -> colour.toInt()
            else -> return null
        }
        val path = StudioPath.parse(line.substring(c + 1)) ?: return null
        return StudioPart(role, argb, evenOdd = line.substring(b + 1, c) == "e", path = path)
    }
}

/** Where the files of the pack come from: the app's assets on a phone, a folder in tests. */
fun interface StudioPackSource {
    /** The text of the pack file [name], or `null` when it cannot be read. */
    fun readText(name: String): String?
}

/**
 * The parts pack: the index, and the outlines of single emoji read on demand, one shard file at a time.
 *
 * At most [maxShards] parsed shards are kept, the least recently used one goes first. All methods may be
 * called from any thread; reading happens under one lock, so call them off the main thread.
 */
class StudioPack(private val source: StudioPackSource, private val maxShards: Int = 3) {
    private val lock = Any()
    private val shards = object : LinkedHashMap<Int, Map<String, List<StudioPart>>>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, Map<String, List<StudioPart>>>): Boolean {
            return size > maxShards
        }
    }

    @Volatile
    private var loadedIndex: StudioIndex? = null

    /**
     * The index, read on first use. Empty when the pack is missing or cannot be read; a read that
     * failed is not remembered, so the next request tries again.
     */
    val index: StudioIndex
        get() = loadedIndex ?: synchronized(lock) {
            loadedIndex ?: (readIndex()?.also { loadedIndex = it } ?: StudioIndex.EMPTY)
        }

    private fun readIndex(): StudioIndex? = try {
        source.readText(StudioIndex.FILE_NAME)?.let { StudioIndex.parse(it) }
    } catch (_: Exception) {
        null
    }

    /** The emoji with its outlines, or `null` when the pack does not hold it or its file cannot be read. */
    fun emoji(entry: StudioEntry): StudioEmoji? {
        val parts = synchronized(lock) {
            val shard = shards[entry.shard] ?: run {
                val read = try {
                    source.readText(StudioShard.fileName(entry.shard))?.let { StudioShard.parse(it) }
                } catch (_: Exception) {
                    null
                }
                // A file that could not be read is not remembered: the next request tries again.
                read?.also { shards[entry.shard] = it } ?: return null
            }
            shard[entry.id]
        } ?: return null
        return StudioEmoji(entry, parts)
    }

    fun emoji(id: String): StudioEmoji? = index.byId(id)?.let { emoji(it) }

    /** Lets go of the parsed outlines; a shard is read again when one of its emoji is asked for. */
    fun trim() {
        synchronized(lock) { shards.clear() }
    }

    /** Parsed shards held at the moment. */
    val shardsInMemory: Int
        get() = synchronized(lock) { shards.size }
}
