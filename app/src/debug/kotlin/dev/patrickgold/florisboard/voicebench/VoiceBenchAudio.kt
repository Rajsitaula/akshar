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

package dev.patrickgold.florisboard.voicebench

import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaAudioSource
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.concurrent.locks.LockSupport
import kotlin.math.min

/** 16 kHz mono 16-bit PCM in a plain WAV container, the format of the recording protocol. */
object VoiceBenchWav {
    const val SAMPLE_RATE = 16_000
    const val CHANNELS = 1
    const val BITS_PER_SAMPLE = 16
    const val HEADER_BYTES = 44

    /** The 44-byte header of a file that holds [sampleCount] samples. */
    fun header(sampleCount: Int): ByteArray {
        require(sampleCount >= 0) { "negative sample count" }
        val dataBytes = sampleCount * 2
        val blockAlign = CHANNELS * BITS_PER_SAMPLE / 8
        val buffer = ByteBuffer.allocate(HEADER_BYTES).order(ByteOrder.LITTLE_ENDIAN)
        buffer.put("RIFF".toByteArray(Charsets.US_ASCII))
        buffer.putInt(36 + dataBytes)
        buffer.put("WAVE".toByteArray(Charsets.US_ASCII))
        buffer.put("fmt ".toByteArray(Charsets.US_ASCII))
        buffer.putInt(16)
        buffer.putShort(1) // PCM
        buffer.putShort(CHANNELS.toShort())
        buffer.putInt(SAMPLE_RATE)
        buffer.putInt(SAMPLE_RATE * blockAlign)
        buffer.putShort(blockAlign.toShort())
        buffer.putShort(BITS_PER_SAMPLE.toShort())
        buffer.put("data".toByteArray(Charsets.US_ASCII))
        buffer.putInt(dataBytes)
        return buffer.array()
    }

    /** A complete WAV file. The samples are written as they are: no trimming, gain or filtering. */
    fun encode(samples: ShortArray, count: Int = samples.size): ByteArray {
        require(count in 0..samples.size) { "count out of range" }
        val buffer = ByteBuffer.allocate(HEADER_BYTES + count * 2).order(ByteOrder.LITTLE_ENDIAN)
        buffer.put(header(count))
        buffer.asShortBuffer().put(samples, 0, count)
        return buffer.array()
    }

    /**
     * Reads a WAV file. Anything that is not 16 kHz mono 16-bit PCM is refused, because the
     * pipeline would hear it at the wrong speed; nothing is resampled here.
     */
    fun decode(bytes: ByteArray): ShortArray {
        require(bytes.size >= 12 && tag(bytes, 0) == "RIFF" && tag(bytes, 8) == "WAVE") { "not a WAV file" }
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        var offset = 12
        var formatOk = false
        while (offset + 8 <= bytes.size) {
            val name = tag(bytes, offset)
            val size = buffer.getInt(offset + 4)
            val body = offset + 8
            require(size >= 0) { "damaged WAV file" }
            if (name == "fmt ") {
                require(size >= 16 && body + 16 <= bytes.size) { "damaged WAV file" }
                val format = buffer.getShort(body).toInt()
                val channels = buffer.getShort(body + 2).toInt()
                val rate = buffer.getInt(body + 4)
                val bits = buffer.getShort(body + 14).toInt()
                require(format == 1 && channels == CHANNELS && rate == SAMPLE_RATE && bits == BITS_PER_SAMPLE) {
                    "the file must be 16 kHz mono 16-bit PCM " +
                        "(it is format $format, $channels channel(s), $rate Hz, $bits bit)"
                }
                formatOk = true
            } else if (name == "data") {
                require(formatOk) { "WAV data before its format" }
                val length = min(size.toLong(), (bytes.size - body).toLong()).toInt() / 2
                val samples = ShortArray(length)
                ByteBuffer.wrap(bytes, body, length * 2).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(samples)
                return samples
            }
            // Chunks are padded to an even length.
            offset = body + size + (size and 1)
        }
        throw IllegalArgumentException("the WAV file has no audio data")
    }

    private fun tag(bytes: ByteArray, offset: Int): String = String(bytes, offset, 4, Charsets.US_ASCII)

    fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}

/** Collects the samples of one attempt in memory, up to [maxSamples]. Used from one thread at a time. */
class PcmBuffer(private val maxSamples: Int) {
    private var data = ShortArray(min(maxSamples, 16 * VoiceBenchWav.SAMPLE_RATE))

    @Volatile
    var size: Int = 0
        private set

    /** True when audio beyond [maxSamples] arrived and was not kept. */
    @Volatile
    var truncated: Boolean = false
        private set

    @Synchronized
    fun append(buffer: ShortArray, count: Int) {
        val room = maxSamples - size
        val take = min(count, room)
        if (take < count) truncated = true
        if (take <= 0) return
        if (size + take > data.size) {
            val wanted = maxOf(data.size * 2L, size + take.toLong())
            data = data.copyOf(min(maxSamples.toLong(), wanted).toInt())
        }
        System.arraycopy(buffer, 0, data, size, take)
        size += take
    }

    @Synchronized
    fun toShortArray(): ShortArray = data.copyOf(size)
}

/**
 * Passes every call through to [delegate] and shows [tap] exactly the samples the pipeline was
 * given, in the same order and chunking. It never changes, delays or drops a sample.
 */
class TeeAudioSource(
    private val delegate: ShrotaAudioSource,
    private val tap: (buffer: ShortArray, count: Int) -> Unit,
    private val onClose: () -> Unit = {},
) : ShrotaAudioSource {
    override fun read(buffer: ShortArray): Int {
        val read = delegate.read(buffer)
        if (read > 0) tap(buffer, read)
        return read
    }

    override fun stop() = delegate.stop()

    override fun close() {
        try {
            delegate.close()
        } finally {
            onClose()
        }
    }
}

/**
 * Plays saved samples to the pipeline as if they came from the microphone. No microphone is
 * opened. Like the microphone, [read] blocks until the requested samples "have been spoken", so
 * the pipeline sees the audio at the speed it was recorded: its queue never overflows, previews
 * are produced as in a live dictation, and the silence timeout behaves the same. At the end of
 * the audio [read] returns 0, which the pipeline treats like a tap on Stop.
 *
 * @param realTime false delivers the samples without waiting (unit tests only)
 */
class ReplayAudioSource(
    private val samples: ShortArray,
    private val realTime: Boolean = true,
    private val nanoTime: () -> Long = System::nanoTime,
    private val pause: (nanos: Long) -> Unit = { LockSupport.parkNanos(it) },
) : ShrotaAudioSource {
    @Volatile
    private var stopped = false
    private var position = 0
    private var startNanos = Long.MIN_VALUE

    override fun read(buffer: ShortArray): Int {
        if (stopped || position >= samples.size || buffer.isEmpty()) return 0
        val count = min(buffer.size, samples.size - position)
        if (realTime) {
            if (startNanos == Long.MIN_VALUE) startNanos = nanoTime()
            val due = startNanos + (position + count) * NANOS_PER_SECOND / VoiceBenchWav.SAMPLE_RATE
            while (!stopped) {
                val wait = due - nanoTime()
                if (wait <= 0) break
                pause(min(wait, MAX_PAUSE_NANOS))
            }
            if (stopped) return 0
        }
        System.arraycopy(samples, position, buffer, 0, count)
        position += count
        return count
    }

    override fun stop() {
        stopped = true
    }

    override fun close() = stop()

    private companion object {
        const val NANOS_PER_SECOND = 1_000_000_000L

        /** Upper bound on one wait, so that [stop] is noticed quickly. */
        const val MAX_PAUSE_NANOS = 20_000_000L
    }
}
