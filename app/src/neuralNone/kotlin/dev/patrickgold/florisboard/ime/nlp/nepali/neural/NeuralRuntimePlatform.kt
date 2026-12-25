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

import org.akshar.linguistics.neural.Seq2SeqStepRuntime

/**
 * Strict Offline Edition in a build without neural transliteration: there is no inference runtime
 * in the package, so no model can run and the keyboard uses its rule-based engine alone.
 */
object NeuralRuntimePlatform : NeuralRuntimeProvider {
    override val isSupported: Boolean = false

    override val runtimeName: String = "none"

    override fun open(files: VerifiedModelFiles, threads: Int): Seq2SeqStepRuntime =
        throw UnsupportedOperationException("This build has no inference runtime for transliteration")
}
