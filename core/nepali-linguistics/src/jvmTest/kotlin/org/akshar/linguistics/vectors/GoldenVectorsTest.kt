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

package org.akshar.linguistics.vectors

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Fails when the engine no longer gives the committed reference answers. */
class GoldenVectorsTest {

    private val root = generateSequence(File("").absoluteFile) { it.parentFile }
        .first { File(it, "settings.gradle.kts").isFile }

    @Test
    fun committedVectorsAreTheAnswersOfThisEngine() {
        val directory = File(root, GoldenVectors.DIRECTORY)
        val generated = GoldenVectors.generate(root)
        assertEquals(generated.keys, directory.list().orEmpty().toSet())
        for ((name, content) in generated) {
            val expected = content.lines()
            val committed = File(directory, name).readText().lines()
            val line = expected.indices.firstOrNull { committed.getOrNull(it) != expected[it] }
            assertTrue(
                line == null && committed.size == expected.size,
                "$name is out of date from line ${(line ?: expected.size) + 1}. If the change is meant, run " +
                    "./gradlew :core:nepali-linguistics:writeGoldenVectors and scripts/web/build-core-js.sh.",
            )
        }
    }

    @Test
    fun onlyPublicDevelopmentSetsAreRead() {
        for (path in GoldenVectors.INPUT_FILES) {
            assertTrue(path.startsWith("benchmarks/datasets/"), path)
            assertTrue("heldout" !in path && "private" !in path, path)
        }
    }
}
