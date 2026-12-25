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

/*
 * The acoustic store of the decoder lab: everything the live recognizer hands to its decoder, kept
 * on disk so that a decoder experiment replays in seconds instead of running the acoustic model.
 * Benchmark only. Nothing here is compiled into the app.
 */

package shrotabench

import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaBoundaryRules
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaDecodeRequest
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaLogProbs
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaSegment
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaSegmentDecoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

/**
 * One final decode request of the live recognizer: the log-probability frames it handed to the
 * decoder and what it knew about the segment. [rawEmpty] records whether the shipped decoder
 * wrote nothing for it when the store was made.
 */
class StoredSegment(
    val logProbs: ShrotaLogProbs,
    val continuation: Boolean,
    val silenceBeforeMs: Int,
    val endsWithPause: Boolean,
    val rawEmpty: Boolean,
) {
    val frames: Int get() = logProbs.frames
}

/**
 * One recording. [liveText] is the `live` stage text of the run that made the store (segments
 * joined by spaces); it is only stored for a development split. [liveSha256] is stored always, so
 * a replay can be checked without anybody reading held-out text.
 */
class StoredClip(
    val id: String,
    val sentenceId: String?,
    val audioFile: String,
    val audioSec: Double,
    val liveText: String?,
    val liveSha256: String,
    val segments: List<StoredSegment>,
)

/**
 * Layout of a store directory:
 * - `meta.json`: what was run (dataset, split, model digests, recognizer settings, commit, machine).
 * - `index.jsonl`: one line per recording with its segments (frame offset into `frames.f32`, frame
 *   count, continuation flag, pause before, whether it ended with a pause).
 * - `frames.f32`: little-endian float32 log-probabilities, `vocab` values per frame, all segments
 *   one after another, exactly as the model returned them.
 */
object AsrStore {
    const val SCHEMA = "akshar.shrota.asr-store/1"

    fun sha256(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    fun meta(dir: File): JsonObject = Json.parseToJsonElement(File(dir, "meta.json").readText()).jsonObject

    /** Reads every recording of the store into memory (about 2 KB per frame). */
    fun read(dir: File, vocab: Int, limit: Int = Int.MAX_VALUE): List<StoredClip> {
        val meta = meta(dir)
        require(meta.getValue("schema").jsonPrimitive.content == SCHEMA) { "$dir is not an acoustic store" }
        require(meta.getValue("vocab").jsonPrimitive.int == vocab) { "store vocabulary differs from the tokenizer" }
        val clips = ArrayList<StoredClip>()
        RandomAccessFile(File(dir, "frames.f32"), "r").use { frames ->
            val channel = frames.channel
            for (line in File(dir, "index.jsonl").readLines()) {
                if (line.isBlank() || clips.size >= limit) continue
                val item = Json.parseToJsonElement(line).jsonObject
                val segments = item.getValue("segments").jsonArray.map { element ->
                    val segment = element.jsonObject
                    val count = segment.getValue("frames").jsonPrimitive.int
                    val bytes = ByteBuffer.allocate(count * vocab * 4).order(ByteOrder.LITTLE_ENDIAN)
                    channel.position(segment.getValue("offset").jsonPrimitive.long * vocab * 4)
                    while (bytes.hasRemaining()) {
                        check(channel.read(bytes) > 0) { "frames.f32 is shorter than its index" }
                    }
                    bytes.flip()
                    val data = FloatArray(count * vocab)
                    bytes.asFloatBuffer().get(data)
                    StoredSegment(
                        ShrotaLogProbs(data, count, vocab),
                        segment.getValue("continuation").jsonPrimitive.boolean,
                        segment.getValue("silence_before_ms").jsonPrimitive.int,
                        segment.getValue("ends_with_pause").jsonPrimitive.boolean,
                        segment.getValue("raw_empty").jsonPrimitive.boolean,
                    )
                }
                clips.add(
                    StoredClip(
                        item.getValue("id").jsonPrimitive.content,
                        item["sentence_id"]?.jsonPrimitive?.content,
                        item.getValue("audio_file").jsonPrimitive.content,
                        item.getValue("audio_sec").jsonPrimitive.double,
                        item["live"]?.jsonPrimitive?.content,
                        item.getValue("live_sha256").jsonPrimitive.content,
                        segments,
                    ),
                )
            }
        }
        return clips
    }

    /**
     * Decodes the stored segments of one recording the way the recognizer does: every segment
     * through [decoder] with the text of the segment before it as context, then the boundary
     * rules; empty results are dropped. Returns what the recognizer would have emitted.
     */
    fun replay(clip: StoredClip, decoder: ShrotaSegmentDecoder, rules: ShrotaBoundaryRules): List<ShrotaSegment> {
        val out = ArrayList<ShrotaSegment>(clip.segments.size)
        var previousText = ""
        for (segment in clip.segments) {
            val raw = decoder.decode(
                ShrotaDecodeRequest(
                    segment.logProbs, segment.frames, isFinal = true, continuation = segment.continuation,
                    silenceBeforeMs = segment.silenceBeforeMs, previousText = previousText,
                    endsWithPause = segment.endsWithPause,
                ),
            )
            val text = rules.apply(raw)
            if (text.isEmpty()) continue
            out.add(ShrotaSegment(text, segment.silenceBeforeMs, segment.continuation))
            previousText = text
        }
        return out
    }
}

/** Wraps the shipped decoder and keeps a copy of every final request the recognizer makes. */
class CapturingDecoder(private val inner: ShrotaSegmentDecoder) : ShrotaSegmentDecoder {
    val captured = ArrayList<StoredSegment>()

    override fun decode(request: ShrotaDecodeRequest): String {
        val text = inner.decode(request)
        if (request.isFinal) {
            val vocab = request.logProbs.vocab
            val copy = ShrotaLogProbs(request.logProbs.data.copyOf(request.frames * vocab), request.frames, vocab)
            captured.add(
                StoredSegment(
                    copy, request.continuation, request.silenceBeforeMs, request.endsWithPause, text.isEmpty(),
                ),
            )
        }
        return text
    }
}

/** Writes a store. Call [add] once per recording in dataset order, then [close] with the metadata. */
class AsrStoreWriter(private val dir: File, private val vocab: Int, private val storeText: Boolean) : AutoCloseable {
    private val frames: RandomAccessFile
    private val index = File(dir, "index.jsonl.part").also { dir.mkdirs() }.bufferedWriter()
    private var frameOffset = 0L
    var clips = 0
        private set
    var segments = 0
        private set

    init {
        require(!File(dir, "meta.json").exists()) { "$dir already holds a finished store" }
        frames = RandomAccessFile(File(dir, "frames.f32.part"), "rw")
        frames.setLength(0)
    }

    val totalFrames: Long get() = frameOffset

    fun add(clip: Clip, audioSec: Double, liveText: String, captured: List<StoredSegment>) {
        val line = buildJsonObject {
            put("id", clip.id)
            clip.sentenceId?.let { put("sentence_id", it) }
            put("audio_file", clip.file.name)
            put("audio_sec", Math.round(audioSec * 1000) / 1000.0)
            if (storeText) put("live", liveText)
            put("live_sha256", AsrStore.sha256(liveText))
            putJsonArray("segments") {
                for (segment in captured) {
                    add(buildJsonObject {
                        put("offset", frameOffset)
                        put("frames", segment.frames)
                        put("continuation", segment.continuation)
                        put("silence_before_ms", segment.silenceBeforeMs)
                        put("ends_with_pause", segment.endsWithPause)
                        put("raw_empty", segment.rawEmpty)
                    })
                    val bytes = ByteBuffer.allocate(segment.frames * vocab * 4).order(ByteOrder.LITTLE_ENDIAN)
                    bytes.asFloatBuffer().put(segment.logProbs.data, 0, segment.frames * vocab)
                    while (bytes.hasRemaining()) frames.channel.write(bytes)
                    frameOffset += segment.frames
                    segments++
                }
            }
        }
        index.write(line.toString())
        index.newLine()
        clips++
    }

    /** Finishes the store: the two data files get their final names and `meta.json` is written last. */
    fun finish(meta: JsonObject) {
        index.close()
        frames.close()
        check(File(dir, "frames.f32.part").renameTo(File(dir, "frames.f32"))) { "could not finish frames.f32" }
        check(File(dir, "index.jsonl.part").renameTo(File(dir, "index.jsonl"))) { "could not finish index.jsonl" }
        File(dir, "meta.json").writeText(meta.toString() + "\n")
    }

    override fun close() {
        runCatching { index.close() }
        runCatching { frames.close() }
    }
}
