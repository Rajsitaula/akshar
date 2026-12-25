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


package dev.patrickgold.florisboard.ime.nlp.nepali.neural

import kotlinx.coroutines.runBlocking
import org.akshar.linguistics.EnglishWordEngine
import org.akshar.linguistics.NepaliCoreLexicon
import org.akshar.linguistics.RomanizedNepaliTransliterator
import org.akshar.linguistics.TransliterationEnhancementConfig
import org.akshar.linguistics.neural.Seq2SeqStepRuntime
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Nothing about the model may ever reach the user as a failure. Every edition carries the model
 * and switches it on by default, and no phone has run it yet, so each way in which the files or
 * the runtime can let the keyboard down is walked through here with the committed model files:
 *
 * 1. the loader answers with a reason and never throws ([NeuralModelLoader]);
 * 2. with that loader behind the controller and the ranker, the row the keyboard shows is the
 *    rule engine's row, word for word what it shows with the setting switched off, typing goes on,
 *    and the status text of the developer tools names the reason.
 *
 * What cannot be reached on the JVM: the Android asset reader (three lines around
 * `AssetManager.open`), ONNX Runtime itself, and a crash inside its native code. The last one is
 * what `NeuralLoadGuard` is for (`NeuralLoadGuardTest`).
 */
class NeuralModelLoaderTest {
    /** A runtime provider that does what the test says when the loader opens the model. */
    private class Runtime(
        private val supported: Boolean = true,
        private val failure: (() -> Throwable)? = null,
    ) : NeuralRuntimeProvider {
        val opened = AtomicInteger()

        override val isSupported: Boolean get() = supported
        override val runtimeName: String get() = "Test Runtime"

        override fun open(files: VerifiedModelFiles, threads: Int): Seq2SeqStepRuntime {
            opened.incrementAndGet()
            failure?.let { throw it() }
            return FakeSeq2SeqRuntime()
        }
    }

    /**
     * @property expected the reason the loader must give.
     * @property permanent the model must be given up at once, without a second try.
     * @property mayOpen the runtime may be asked to open the model in this case.
     */
    private class Case(
        val name: String,
        val expected: NeuralUnavailable,
        val permanent: Boolean,
        val mayOpen: Boolean,
        val runtime: Runtime = Runtime(),
        val read: (String) -> ByteArray?,
    )

    private val files: Map<String, ByteArray> by lazy {
        val assets = File(repoRoot(), "app/src/neuralModel/assets")
        TransliterationModelPack.ENTRIES.associate { it.assetPath to File(assets, it.assetPath).readBytes() }
    }

    private fun path(role: TransliterationModelPack.Role): String = TransliterationModelPack.entry(role).assetPath

    private fun cases(): List<Case> {
        val whole: (String) -> ByteArray? = { files[it] }
        val list = ArrayList<Case>()
        val none = Runtime(supported = false)
        list += Case("a build without a runtime", NeuralUnavailable.NO_RUNTIME, true, false, none) {
            throw AssertionError("no file may be read when there is no runtime")
        }
        list += Case("a package without any model file", NeuralUnavailable.NOT_BUNDLED, true, false) { null }
        list += Case("a package whose assets cannot be opened", NeuralUnavailable.NOT_BUNDLED, true, false) {
            throw IOException("made for the test")
        }
        for (role in TransliterationModelPack.Role.entries) {
            list += Case("without $role", NeuralUnavailable.INCOMPLETE, true, false) {
                if (it == path(role)) null else files[it]
            }
            list += Case("$role cannot be opened", NeuralUnavailable.INCOMPLETE, true, false) {
                if (it == path(role)) throw IOException("made for the test") else files[it]
            }
            list += Case("one changed byte in $role", NeuralUnavailable.CHECKSUM_MISMATCH, true, false) { asset ->
                val bytes = files.getValue(asset)
                val middle = bytes.size / 2
                if (asset != path(role)) bytes else bytes.copyOf().also { it[middle] = (it[middle] + 1).toByte() }
            }
            list += Case("$role cut short", NeuralUnavailable.CHECKSUM_MISMATCH, true, false) { asset ->
                val bytes = files.getValue(asset)
                if (asset == path(role)) bytes.copyOf(bytes.size - 1) else bytes
            }
            list += Case("$role is empty", NeuralUnavailable.CHECKSUM_MISMATCH, true, false) { asset ->
                if (asset == path(role)) ByteArray(0) else files.getValue(asset)
            }
        }
        list += Case("reading fails in an unplanned way", NeuralUnavailable.LOAD_FAILED, false, false) {
            throw IllegalStateException("made for the test")
        }
        list += Case("no memory to read the files", NeuralUnavailable.LOAD_FAILED, false, false) {
            throw OutOfMemoryError("made for the test")
        }
        // The device has no native library of the runtime (an x86 phone or emulator, a stripped
        // package): the first use fails to link, and every later use finds the class unusable.
        val linkFailures = listOf<() -> Throwable>(
            { UnsatisfiedLinkError("made for the test") },
            { NoClassDefFoundError("made for the test") },
            { ExceptionInInitializerError("made for the test") },
            { UnsupportedOperationException("made for the test") },
        )
        for (failure in linkFailures) {
            val name = "the runtime cannot be linked: ${failure().javaClass.simpleName}"
            list += Case(name, NeuralUnavailable.NO_RUNTIME, true, true, Runtime(failure = failure), whole)
        }
        val openFailures = listOf<() -> Throwable>(
            { IllegalStateException("made for the test") },
            { OutOfMemoryError("made for the test") },
            { StackOverflowError("made for the test") },
        )
        for (failure in openFailures) {
            val name = "the runtime refuses the model: ${failure().javaClass.simpleName}"
            list += Case(name, NeuralUnavailable.LOAD_FAILED, false, true, Runtime(failure = failure), whole)
        }
        return list
    }

    @Test
    fun `the committed files and a working runtime load`() {
        val runtime = Runtime()
        val loaded = assertIs<NeuralLoad.Loaded>(NeuralModelLoader.load({ files[it] }, runtime, threads = 1))
        assertEquals(1, runtime.opened.get())
        assertEquals(34, loaded.model.maxSourceLength)
        assertFalse(loaded.model.reverseTarget)
        val weights = files.getValue(path(TransliterationModelPack.Role.ENCODER)).size.toLong() +
            files.getValue(path(TransliterationModelPack.Role.DECODER)).size.toLong()
        assertEquals(weights, loaded.model.memoryBytes)
    }

    @Test
    fun `every way the files or the runtime can fail is answered with a reason and never thrown`() {
        val all = cases()
        assertEquals(NeuralUnavailable.entries.toSet() - LIFECYCLE_REASONS, all.map { it.expected }.toSet())
        for (case in all) {
            val load = NeuralModelLoader.load(case.read, case.runtime, threads = 1)
            val failed = assertIs<NeuralLoad.Failed>(load, case.name)
            assertEquals(case.expected, failed.reason, case.name)
            assertEquals(case.permanent, failed.permanent, case.name)
            assertTrue(failed.detail.isNotBlank(), case.name)
            assertFalse("made for the test" in failed.detail, "${case.name}: a detail names a class, not a message")
            assertEquals(if (case.mayOpen) 1 else 0, case.runtime.opened.get(), case.name)
        }
    }

    @Test
    fun `with every one of these failures the keyboard shows the rule engine's row and goes on typing`() {
        for (case in cases()) {
            val reads = AtomicInteger()
            val controller = NeuralTransliterationController(
                load = {
                    reads.incrementAndGet()
                    NeuralModelLoader.load(case.read, case.runtime, threads = 1)
                },
                config = NeuralControllerConfig(idleReleaseMillis = 0L),
            )
            val rows = NeuralPrimaryRows(LEXICON, ENGLISH, softProperNouns = false, controller)
            try {
                for (word in WORDS) {
                    // What NepaliRomanizedProvider does for one key press.
                    val token = controller.newRequest()
                    val stage1 = rows.coordinator.stage1Immediate(romanizedWord = word, maxCandidates = ROW)
                    val off = RULES.transliterate(romanizedWord = word, maxCandidates = ROW)
                    assertEquals(off, stage1.candidates, "${case.name}, $word: the row is the rule engine's row")
                    assertFalse(stage1.servedFromCache, "${case.name}, $word")
                    if (!stage1.shouldRunNeural || !controller.isUsable) continue
                    val answer = runBlocking {
                        controller.refine(token, mayRecord = true) {
                            rows.coordinator.stage2Refine(
                                romanizedWord = word,
                                stage1 = stage1,
                                maxCandidates = ROW,
                                cancelGen = token,
                            )
                        }
                    }
                    assertNull(answer.value, "${case.name}, $word: no row may come from a model that did not load")
                    assertFalse(answer.cancelled, "${case.name}, $word")
                    assertEquals(case.expected, answer.unavailable?.reason, "${case.name}, $word")
                    assertEquals(NeuralPrimaryRows.RowVerdict.KEEP, rows.verdict(stage1, answer.value), case.name)
                }
                controller.awaitIdle()
                // Given up for the process: the provider asks `isUsable` and then calls the rule engine itself.
                assertFalse(controller.isUsable, case.name)
                assertEquals(NeuralState.UNAVAILABLE, controller.state, case.name)
                assertEquals(if (case.permanent) 1 else controller.config.maxLoadAttempts, reads.get(), case.name)
                assertEquals(0, rows.size(), case.name)
                // And the developer tools say why.
                val status = controller.status()
                assertEquals(case.expected, status.unavailable, case.name)
                val text = NeuralDeviceReport.formatStatus(status, controller.config, case.runtime.runtimeName)
                val reason = case.expected.name.lowercase().replace('_', ' ')
                assertTrue("state: unavailable: $reason (" in text, "${case.name}: $text")
                for (word in WORDS) {
                    val typed = Regex("\\b" + Regex.escape(word) + "\\b")
                    assertFalse(typed.containsMatchIn(text), "${case.name}: the status holds no typed word ($word)")
                }
            } finally {
                controller.shutdown()
            }
        }
    }

    private fun repoRoot(): File {
        var dir: File? = File("").absoluteFile
        while (dir != null) {
            if (File(dir, "docs/ASSET_PROVENANCE.json").isFile) return dir
            dir = dir.parentFile
        }
        error("repository root not found from ${File("").absolutePath}")
    }

    private companion object {
        const val ROW = 8
        val WORDS = listOf("namaste", "ghar", "mero", "kathmandu", "meeting", "pani", "k", "dhanyabad")

        /** Reasons that do not come from a load: the ranker around the model, and the start guard. */
        val LIFECYCLE_REASONS = setOf(NeuralUnavailable.RANKER_FAILED, NeuralUnavailable.UNSTABLE)
        val LEXICON: NepaliCoreLexicon = NepaliCoreLexicon.default()
        val ENGLISH: EnglishWordEngine = EnglishWordEngine.builtIn()

        /** The rule engine as `AksharLinguisticsStore` builds it: what types when the setting is off. */
        val RULES = RomanizedNepaliTransliterator(
            lexicon = LEXICON,
            englishEngine = ENGLISH,
            enhancementConfig = TransliterationEnhancementConfig.ARCHITECTURE_A,
        )
    }
}
