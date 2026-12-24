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
 * Keeps the language model of a process: loaded at most once, handed out without waiting. One
 * holder serves every feature of the keyboard (next-word prediction, Romanized candidates and
 * voice), so the installed packs are opened once and no model is held twice.
 *
 * [ensureLoaded] runs on a worker thread. [current] never blocks and never loads. A load that
 * fails is remembered, so a keyboard without a pack does not look for one again before every key
 * or dictation; [release] forgets both the model and the failure.
 */
class LanguageModelHolder {
    @Volatile
    private var loaded: LoadedLanguageModel? = null

    @Volatile
    private var attempted = false

    /** The model, or null when none is installed, none could be loaded, or none was looked for yet. */
    val current: NepaliLanguageModel? get() = loaded?.model

    /** The packs the current model was built from. */
    val packs: List<LanguageModelPack> get() = loaded?.packs.orEmpty()

    /** `true` once a load has run, whatever it found, until [release]. */
    val isAttempted: Boolean get() = attempted

    /** Runs [load] unless an earlier call already did. Never throws. */
    @Synchronized
    fun ensureLoaded(load: () -> LoadedLanguageModel?) {
        if (attempted) return
        loaded = try {
            load()
        } catch (_: Throwable) {
            null
        }
        attempted = true
    }

    /** Drops the model (a caller that is using it keeps its own reference) so the next load starts afresh. */
    @Synchronized
    fun release() {
        loaded = null
        attempted = false
    }
}
