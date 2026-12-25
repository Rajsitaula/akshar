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

package org.akshar.linguistics.lm

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel

/**
 * [AklmBytes] over a [ByteBuffer], normally a read-only mapping of a model file. Byte 0 is the
 * buffer's position when this object is made; the buffer's own position and limit are not used
 * afterwards. Only absolute reads are made, which are safe from several threads.
 */
class AklmBuffer(buffer: ByteBuffer) : AklmBytes {
    private val bytes: ByteBuffer = buffer.slice()

    override val size: Int = bytes.remaining()

    override fun get(index: Int): Byte = bytes.get(index)
}

/** Loading AKLM models from files on the JVM and Android without copying them into the heap. */
object AklmFiles {
    /**
     * Maps [file] read-only and reads the model in place. The pages belong to the page cache of
     * the system: they are shared between processes, can be dropped under memory pressure and
     * read again, and do not count against the managed heap.
     *
     * @throws AksharLmFormatException when the file is not an undamaged AKLM file.
     */
    fun map(file: File, verifyChecksum: Boolean = true): AksharNgramLanguageModel =
        RandomAccessFile(file, "r").use { opened ->
            map(opened.channel, 0L, opened.channel.size(), verifyChecksum)
        }

    /**
     * Maps [length] bytes at [offset] of [channel], for a model stored uncompressed inside a
     * larger file such as an Android asset (the offset and length of its file descriptor). The
     * mapping stays valid after the channel is closed.
     */
    fun map(
        channel: FileChannel,
        offset: Long,
        length: Long,
        verifyChecksum: Boolean = true,
    ): AksharNgramLanguageModel {
        if (length < 0 || length > Int.MAX_VALUE) throw AksharLmFormatException("file too large")
        val mapped = channel.map(FileChannel.MapMode.READ_ONLY, offset, length)
        return AksharNgramLanguageModel.load(AklmBuffer(mapped), verifyChecksum)
    }
}
