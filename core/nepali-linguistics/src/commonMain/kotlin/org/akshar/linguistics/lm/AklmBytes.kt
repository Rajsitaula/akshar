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

/**
 * The read-only bytes an AKLM model is read from in place. A model never copies them: an
 * implementation backed by a memory-mapped file keeps the model out of the managed heap, and the
 * same bytes serve every user of the loaded model.
 *
 * Implementations must return the same value for the same index for as long as a model uses
 * them, and must be safe to read from several threads.
 */
interface AklmBytes {
    /** Number of bytes. */
    val size: Int

    /** The byte at [index], `0 <= index < size`. */
    operator fun get(index: Int): Byte
}

/** [AklmBytes] over an array that is used as it is. */
internal class AklmByteArray(private val array: ByteArray) : AklmBytes {
    override val size: Int get() = array.size

    override fun get(index: Int): Byte = array[index]
}
