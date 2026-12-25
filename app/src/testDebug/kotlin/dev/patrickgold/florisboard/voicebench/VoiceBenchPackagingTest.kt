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

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Guards the two promises about where the utility lives: it is in the debug build type only, and
 * nothing in the code that ships to users knows about it.
 */
class VoiceBenchPackagingTest {
    private val src = File(VoiceBenchTestFiles.repoRoot, "app/src")

    @Test
    fun `the debug manifest adds one activity and no permission`() {
        val manifest = File(src, "debug/AndroidManifest.xml").readText(Charsets.UTF_8)
        // Comments may talk about permissions; elements must not declare any.
        val elements = manifest.replace(Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL), "")
        assertFalse("<uses-permission" in elements, "the microphone permission belongs to the edition manifests")
        assertFalse("android.permission." in elements)
        assertEquals(1, Regex("<activity\\b").findAll(elements).count())
        for (tag in listOf("<service", "<receiver", "<provider", "<activity-alias", "<uses-feature", "<queries")) {
            assertFalse(tag in elements, tag)
        }
        assertTrue("dev.patrickgold.florisboard.voicebench.VoiceBenchActivity" in elements)
        // The launcher name is a resource: the neural debug build carries its own, so that the two
        // debug builds can be told apart when both are installed.
        assertTrue("android:label=\"@string/voicebench_launcher_name\"" in elements)
        val names = mapOf("plain" to "Akshar Voice Bench", "neural" to "Akshar Voice Bench Neural")
        for ((directory, name) in names) {
            val strings = File(src, "debugName/$directory/res/values/strings.xml").readText(Charsets.UTF_8)
            val item = Regex("<item name=\"voicebench_launcher_name\"[^>]*>([^<]*)</item>").find(strings)
            assertEquals(name, item?.groupValues?.get(1), directory)
        }
        assertTrue("android.intent.category.LAUNCHER" in elements)
    }

    @Test
    fun `nothing outside the debug source set refers to the utility`() {
        val shipped = listOf("main", "shrota", "offline", "voice", "full", "beta", "release", "benchmark")
            .map { File(src, it) }
            .filter { it.isDirectory }
        assertTrue(shipped.any { it.name == "main" })
        val suffixes = listOf(".kt", ".java", ".xml", ".kts")
        val offenders = shipped.flatMap { dir ->
            dir.walkTopDown()
                .filter { file -> file.isFile && suffixes.any { file.name.endsWith(it) } }
                .filter { file -> file.readText(Charsets.UTF_8).contains("voicebench", ignoreCase = true) }
                .map { it.relativeTo(src).path }
                .toList()
        }
        assertEquals(emptyList(), offenders)
    }

    @Test
    fun `every file of the utility is in the debug source sets`() {
        val owners = src.walkTopDown()
            .filter { it.isFile && it.name.startsWith("VoiceBench") && it.name.endsWith(".kt") }
            .map { it.relativeTo(src).path.replace(File.separatorChar, '/').substringBefore('/') }
            .toSet()
        assertEquals(setOf("debug", "testDebug"), owners)
    }
}
