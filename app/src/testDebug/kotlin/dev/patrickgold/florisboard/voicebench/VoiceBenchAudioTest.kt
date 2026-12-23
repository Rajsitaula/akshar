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

import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaAcousticModel
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaAudioSource
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaLogProbs
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class VoiceBenchAudioTest {
    private fun ramp(count: Int) = ShortArray(count) { (it * 7 - 12000).toShort() }

    /** Hands out [pcm] in whatever size is asked for and counts the calls it receives. */
    private class ArraySource(private val pcm: ShortArray) : ShrotaAudioSource {
        var position = 0
        var stops = 0
        var closes = 0

        override fun read(buffer: ShortArray): Int {
            val count = minOf(buffer.size, pcm.size - position)
            System.arraycopy(pcm, position, buffer, 0, count)
            position += count
            return count
        }

        override fun stop() {
            stops++
        }

        override fun close() {
            closes++
        }
    }

    private fun readAll(source: ShrotaAudioSource, chunk: Int): Pair<ShortArray, List<Int>> {
        val out = ArrayList<Short>()
        val sizes = ArrayList<Int>()
        val buffer = ShortArray(chunk)
        while (true) {
            val read = source.read(buffer)
            if (read <= 0) break
            sizes.add(read)
            for (i in 0 until read) out.add(buffer[i])
        }
        return out.toShortArray() to sizes
    }

    // WAV ---------------------------------------------------------------------------------------

    @Test
    fun `the header is the canonical 44 bytes of 16 kHz mono 16-bit PCM`() {
        val header = VoiceBenchWav.header(16_000)
        assertEquals(44, header.size)
        val buffer = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals("RIFF", String(header, 0, 4, Charsets.US_ASCII))
        assertEquals(36 + 32_000, buffer.getInt(4))
        assertEquals("WAVEfmt ", String(header, 8, 8, Charsets.US_ASCII))
        assertEquals(16, buffer.getInt(16))
        assertEquals(1, buffer.getShort(20).toInt(), "PCM")
        assertEquals(1, buffer.getShort(22).toInt(), "channels")
        assertEquals(16_000, buffer.getInt(24), "sample rate")
        assertEquals(32_000, buffer.getInt(28), "bytes per second")
        assertEquals(2, buffer.getShort(32).toInt(), "block align")
        assertEquals(16, buffer.getShort(34).toInt(), "bits per sample")
        assertEquals("data", String(header, 36, 4, Charsets.US_ASCII))
        assertEquals(32_000, buffer.getInt(40))
    }

    @Test
    fun `samples are written little endian and unchanged`() {
        val wav = VoiceBenchWav.encode(shortArrayOf(1, -2, 0x1234, Short.MIN_VALUE, Short.MAX_VALUE))
        assertEquals(44 + 10, wav.size)
        assertContentEquals(
            byteArrayOf(1, 0, -2, -1, 0x34, 0x12, 0, -128, -1, 127),
            wav.copyOfRange(44, wav.size),
        )
        assertContentEquals(shortArrayOf(1, -2), VoiceBenchWav.decode(VoiceBenchWav.encode(shortArrayOf(1, -2, 3), 2)))
    }

    @Test
    fun `a file decodes to the samples it was made from`() {
        val pcm = ramp(4001)
        assertContentEquals(pcm, VoiceBenchWav.decode(VoiceBenchWav.encode(pcm)))
        assertContentEquals(ShortArray(0), VoiceBenchWav.decode(VoiceBenchWav.encode(ShortArray(0))))
    }

    private fun wav(rate: Int, channels: Int, bits: Int, extraChunk: Boolean, data: ByteArray): ByteArray {
        val extra = if (extraChunk) 8 + 6 else 0 // a "LIST" chunk of 5 bytes plus its padding byte
        val buffer = ByteBuffer.allocate(12 + 24 + extra + 8 + data.size).order(ByteOrder.LITTLE_ENDIAN)
        buffer.put("RIFF".toByteArray()).putInt(4 + 24 + extra + 8 + data.size).put("WAVE".toByteArray())
        buffer.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(channels.toShort()).putInt(rate)
        buffer.putInt(rate * channels * bits / 8).putShort((channels * bits / 8).toShort()).putShort(bits.toShort())
        if (extraChunk) buffer.put("LIST".toByteArray()).putInt(5).put(ByteArray(6))
        buffer.put("data".toByteArray()).putInt(data.size).put(data)
        return buffer.array()
    }

    @Test
    fun `other chunks before the audio are skipped`() {
        assertContentEquals(
            shortArrayOf(258, -1),
            VoiceBenchWav.decode(wav(16_000, 1, 16, extraChunk = true, data = byteArrayOf(2, 1, -1, -1))),
        )
    }

    @Test
    fun `audio in another format is refused instead of being played at the wrong speed`() {
        val data = ByteArray(8)
        assertFailsWith<IllegalArgumentException> { VoiceBenchWav.decode(wav(44_100, 1, 16, false, data)) }
        assertFailsWith<IllegalArgumentException> { VoiceBenchWav.decode(wav(16_000, 2, 16, false, data)) }
        assertFailsWith<IllegalArgumentException> { VoiceBenchWav.decode(wav(16_000, 1, 8, false, data)) }
        assertFailsWith<IllegalArgumentException> { VoiceBenchWav.decode("not a wav file at all".toByteArray()) }
        assertFailsWith<IllegalArgumentException> { VoiceBenchWav.decode(VoiceBenchWav.header(0).copyOf(36)) }
    }

    @Test
    fun `sha256 is the usual lowercase hex`() {
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            VoiceBenchWav.sha256Hex("abc".toByteArray()),
        )
    }

    // Buffer ------------------------------------------------------------------------------------

    @Test
    fun `the buffer grows and keeps every sample in order`() {
        val pcm = ramp(700_000)
        val buffer = PcmBuffer(1_000_000)
        var offset = 0
        while (offset < pcm.size) {
            val count = minOf(800, pcm.size - offset)
            buffer.append(pcm.copyOfRange(offset, offset + count), count)
            offset += count
        }
        assertEquals(pcm.size, buffer.size)
        assertFalse(buffer.truncated)
        assertContentEquals(pcm, buffer.toShortArray())
    }

    @Test
    fun `the buffer stops at its limit and says so`() {
        val buffer = PcmBuffer(1000)
        buffer.append(ramp(800), 800)
        assertFalse(buffer.truncated)
        buffer.append(ramp(800), 800)
        assertTrue(buffer.truncated)
        assertEquals(1000, buffer.size)
        assertContentEquals(ramp(800) + ramp(200), buffer.toShortArray())
        buffer.append(ramp(10), 10)
        assertEquals(1000, buffer.size)
    }

    @Test
    fun `only the count given is appended`() {
        val buffer = PcmBuffer(100)
        buffer.append(shortArrayOf(1, 2, 3, 4), 2)
        assertContentEquals(shortArrayOf(1, 2), buffer.toShortArray())
    }

    // Tee ---------------------------------------------------------------------------------------

    @Test
    fun `the tee shows the tap exactly what the pipeline read and changes nothing`() {
        val pcm = ramp(2050)
        val inner = ArraySource(pcm)
        val seen = PcmBuffer(10_000)
        val tapSizes = ArrayList<Int>()
        var closed = 0
        val tee = TeeAudioSource(
            inner,
            tap = { buffer, count ->
                tapSizes.add(count)
                seen.append(buffer, count)
            },
            onClose = { closed++ },
        )
        val (read, sizes) = readAll(tee, 800)
        assertContentEquals(pcm, read)
        assertContentEquals(pcm, seen.toShortArray())
        assertEquals(listOf(800, 800, 450), sizes)
        assertEquals(sizes, tapSizes)
        tee.stop()
        assertEquals(1, inner.stops)
        assertEquals(0, closed)
        tee.close()
        assertEquals(1, inner.closes)
        assertEquals(1, closed)
    }

    @Test
    fun `the tee reports the close even when the microphone fails to close`() {
        val failing = object : ShrotaAudioSource {
            override fun read(buffer: ShortArray) = 0

            override fun stop() = Unit

            override fun close() = error("already released")
        }
        var closed = false
        val tee = TeeAudioSource(failing, tap = { _, _ -> }, onClose = { closed = true })
        assertFailsWith<IllegalStateException> { tee.close() }
        assertTrue(closed)
    }

    // Replay ------------------------------------------------------------------------------------

    @Test
    fun `a replay hands out the saved samples in the chunks asked for and then ends`() {
        val pcm = ramp(2050)
        val replay = ReplayAudioSource(pcm, realTime = false)
        val (read, sizes) = readAll(replay, 800)
        assertContentEquals(pcm, read)
        assertEquals(listOf(800, 800, 450), sizes)
        assertEquals(0, replay.read(ShortArray(800)))
    }

    @Test
    fun `a stopped replay gives no more audio`() {
        val replay = ReplayAudioSource(ramp(4000), realTime = false)
        assertEquals(800, replay.read(ShortArray(800)))
        replay.stop()
        assertEquals(0, replay.read(ShortArray(800)))
    }

    @Test
    fun `a replay runs at the speed of the recording`() {
        var clock = 5_000_000_000L
        var pauses = 0
        var longestPause = 0L
        val replay = ReplayAudioSource(
            ramp(16_000),
            realTime = true,
            nanoTime = { clock },
            pause = { nanos ->
                pauses++
                longestPause = maxOf(longestPause, nanos)
                clock += nanos
            },
        )
        val started = clock
        val buffer = ShortArray(800)
        // Each 50 ms chunk becomes available 50 ms after the one before, like a microphone.
        assertEquals(800, replay.read(buffer))
        assertEquals(50_000_000L, clock - started)
        var total = 800
        while (true) {
            val read = replay.read(buffer)
            if (read <= 0) break
            total += read
        }
        assertEquals(16_000, total)
        assertEquals(1_000_000_000L, clock - started)
        assertTrue(longestPause <= 20_000_000L, "waits are short so that stop is noticed quickly")
        assertTrue(pauses >= 50)
    }

    @Test
    fun `a replay that has fallen behind does not wait`() {
        var clock = 0L
        var pauses = 0
        val replay = ReplayAudioSource(
            ramp(1600),
            realTime = true,
            nanoTime = { clock },
            pause = { nanos ->
                pauses++
                clock += nanos
            },
        )
        val buffer = ShortArray(800)
        replay.read(buffer)
        val before = pauses
        clock += 10_000_000_000L
        assertEquals(800, replay.read(buffer))
        assertEquals(before, pauses)
    }

    // Tap ---------------------------------------------------------------------------------------

    private class CountingModel : ShrotaAcousticModel {
        var calls = 0
        var closed = false

        override fun logProbs(features: FloatArray, frames: Int): ShrotaLogProbs {
            calls++
            return ShrotaLogProbs(FloatArray(frames * 2), frames, 2)
        }

        override fun close() {
            closed = true
        }
    }

    @Test
    fun `no audio source is opened unless an attempt is waiting for it`() {
        val tap = VoiceBenchTap(replayRealTime = false)
        var opened = 0
        assertFailsWith<IllegalStateException> { tap.openSource { opened++; ArraySource(ramp(10)) } }
        assertEquals(0, opened)

        val probe = VoiceBenchProbe(System::nanoTime)
        tap.current = probe
        tap.openSource { opened++; ArraySource(ramp(10)) }
        assertEquals(1, opened)
        // One attempt, one audio source: a second request for the same attempt is refused.
        assertFailsWith<IllegalStateException> { tap.openSource { opened++; ArraySource(ramp(10)) } }
        assertEquals(1, opened)
    }

    @Test
    fun `a live attempt is counted and copied only when asked to keep audio`() {
        val pcm = ramp(2000)
        val tap = VoiceBenchTap(replayRealTime = false)

        val discard = VoiceBenchProbe(System::nanoTime, keepAudio = false)
        tap.current = discard
        val first = tap.openSource { ArraySource(pcm) }
        assertContentEquals(pcm, readAll(first, 800).first)
        first.close()
        assertNull(discard.audio, "nothing is copied while the switch is off")
        assertEquals(2000L, discard.samples)
        assertTrue(discard.sourceClosed)
        assertTrue(discard.sourceOpenedNanos >= discard.sourceOpenStartNanos)
        assertTrue(discard.firstSamplesNanos >= discard.sourceOpenedNanos)

        val keep = VoiceBenchProbe(System::nanoTime, keepAudio = true)
        tap.current = keep
        val second = tap.openSource { ArraySource(pcm) }
        assertFalse(keep.sourceClosed)
        assertEquals(VoiceBenchProbe.NOT_SET, keep.firstSamplesNanos)
        readAll(second, 800)
        assertContentEquals(pcm, keep.audio!!.toShortArray())
    }

    @Test
    fun `a replay never opens the microphone`() {
        val pcm = ramp(2000)
        val tap = VoiceBenchTap(replayRealTime = false)
        val probe = VoiceBenchProbe(System::nanoTime, replay = pcm)
        tap.current = probe
        var opened = 0
        val source = tap.openSource { opened++; ArraySource(ShortArray(5)) }
        assertContentEquals(pcm, readAll(source, 800).first)
        assertEquals(0, opened)
        assertEquals(2000L, probe.samples)
    }

    @Test
    fun `model time goes to the attempt that is running and the model is otherwise untouched`() {
        var clock = 0L
        val tap = VoiceBenchTap(nanoTime = { clock.also { clock += 1_000_000L } }, replayRealTime = false)
        val inner = CountingModel()

        val cold = VoiceBenchProbe({ clock })
        tap.current = cold
        val model = tap.openModel { inner }
        assertTrue(cold.modelOpened)
        assertEquals(1_000_000L, cold.modelOpenNanos)

        val logProbs = model.logProbs(FloatArray(8), 4)
        assertEquals(4, logProbs.frames)
        model.logProbs(FloatArray(8), 4)
        assertEquals(2, inner.calls)
        assertEquals(2, cold.inferCalls)
        assertEquals(2_000_000L, cold.inferNanos)

        // The same loaded model serves the next attempt, which is then a warm one.
        val warm = VoiceBenchProbe({ clock })
        tap.current = warm
        model.logProbs(FloatArray(8), 4)
        assertFalse(warm.modelOpened)
        assertEquals(1, warm.inferCalls)
        assertEquals(2, cold.inferCalls)

        // Between attempts nothing is attributed, and the call still goes through.
        tap.current = null
        model.logProbs(FloatArray(8), 4)
        assertEquals(4, inner.calls)
        assertEquals(1, warm.inferCalls)

        model.close()
        assertTrue(inner.closed)
    }

    @Test
    fun `a model that fails to open is not reported as opened`() {
        val tap = VoiceBenchTap(replayRealTime = false)
        val probe = VoiceBenchProbe(System::nanoTime)
        tap.current = probe
        val failure = UnsupportedOperationException("no runtime")
        val thrown = assertFailsWith<UnsupportedOperationException> { tap.openModel { throw failure } }
        assertSame(failure, thrown)
        assertFalse(probe.modelOpened)
    }
}
