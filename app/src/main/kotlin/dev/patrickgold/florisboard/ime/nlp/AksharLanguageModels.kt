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

package dev.patrickgold.florisboard.ime.nlp

import android.content.Context
import android.content.res.AssetManager
import dev.patrickgold.florisboard.ime.editor.InputAttributes
import dev.patrickgold.florisboard.ime.text.key.KeyVariation
import org.akshar.linguistics.lm.AklmFiles
import org.akshar.linguistics.lm.AksharNgramLanguageModel
import org.akshar.linguistics.lm.LanguageModelHolder
import org.akshar.linguistics.lm.LanguageModelPack
import org.akshar.linguistics.lm.LanguageModelPackFiles
import org.akshar.linguistics.lm.LanguageModelPacks
import org.akshar.linguistics.lm.NepaliLanguageModel
import org.akshar.linguistics.lm.NepaliTypingLanguageModel
import java.io.FileInputStream
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Language model packs in the APK's own assets. A model file is mapped in place, which needs the
 * asset to be stored uncompressed (`noCompress` for `aklm` in `app/build.gradle.kts`); `openFd`
 * refuses a compressed asset, and the pack is then not used.
 */
class AssetLanguageModelPackFiles(private val assets: AssetManager) : LanguageModelPackFiles {
    override fun list(dir: String): List<String> = assets.list(dir)?.toList().orEmpty()

    override fun read(path: String): ByteArray? = try {
        assets.open(path).use { it.readBytes() }
    } catch (_: Exception) {
        null
    }

    override fun openModel(path: String): AksharNgramLanguageModel =
        assets.openFd(path).use { descriptor ->
            // The mapping stays valid after the stream and the descriptor are closed.
            FileInputStream(descriptor.fileDescriptor).use { stream ->
                AklmFiles.map(stream.channel, descriptor.startOffset, descriptor.length)
            }
        }
}

/**
 * The one language model of the keyboard process. Typing (next-word prediction and Romanized
 * candidates) and voice dictation ask this object, so the installed packs are opened once and
 * the same mapped model serves both; nothing is loaded twice.
 *
 * - The pruned `open-sa` pack (CC BY-SA 4.0) is bundled under `ime/lm/ne_NP/open-sa/`. If no
 *   usable pack is present or a pack cannot be read, [current] and [typingModelFor] are null and
 *   every feature behaves as it does without a model.
 * - The model is read-only. Nothing the user types reaches it, and nothing is learned or written.
 * - Nothing is downloaded. Any failure while loading means no model, never a crash.
 */
object AksharLanguageModels {
    private val holder = LanguageModelHolder()
    private val loading = AtomicBoolean(false)

    @Volatile
    private var typing: NepaliTypingLanguageModel? = null

    /** The model, or null when none is installed, none could be loaded, or none was looked for yet. */
    val current: NepaliLanguageModel? get() = holder.current

    /** The packs the current model was built from, for the licences screen. */
    val packs: List<LanguageModelPack> get() = holder.packs

    /**
     * Looks for the installed packs unless that was done already. Blocks while the files are
     * mapped and checked, so it belongs on a worker thread (the voice engine loader calls it).
     */
    fun ensureLoaded(context: Context) {
        val assets = (context.applicationContext ?: context).assets
        holder.ensureLoaded { LanguageModelPacks.load(AssetLanguageModelPackFiles(assets)) }
    }

    /**
     * The same, without waiting: typing calls this before it asks for candidates. Until the load
     * has finished [typingModelFor] is null and candidates are what they are without a model, so
     * no key waits for a file.
     */
    fun ensureLoadedInBackground(context: Context) {
        if (holder.isAttempted || !loading.compareAndSet(false, true)) return
        val appContext = context.applicationContext ?: context
        val worker = Thread(
            {
                try {
                    ensureLoaded(appContext)
                } catch (_: Throwable) {
                    // No model.
                } finally {
                    loading.set(false)
                }
            },
            "akshar-lm-load",
        )
        worker.isDaemon = true
        try {
            worker.start()
        } catch (_: Throwable) {
            loading.set(false)
        }
    }

    /**
     * The model for candidates in the field that is being edited, or null. It is null in every
     * field where [isAllowedForField] says no, so a password or other sensitive field never sees
     * a word from the model, and null while no model is loaded. Never blocks and never loads.
     */
    fun typingModelFor(
        keyVariation: KeyVariation,
        inputVariation: InputAttributes.Variation,
        inputType: InputAttributes.Type,
    ): NepaliTypingLanguageModel? {
        if (!isAllowedForField(keyVariation, inputVariation, inputType)) return null
        val model = holder.current ?: return null
        val cached = typing
        if (cached != null && cached.model === model) return cached
        return NepaliTypingLanguageModel(model).also { typing = it }
    }

    /**
     * `false` for password and PIN fields, email address fields and fields that are not text
     * (numbers, phone numbers, dates): the fields in which the keyboard offers no suggestions.
     */
    fun isAllowedForField(
        keyVariation: KeyVariation,
        inputVariation: InputAttributes.Variation,
        inputType: InputAttributes.Type,
    ): Boolean = !AksharInputPolicy.isPasswordField(keyVariation, inputVariation) &&
        !AksharInputPolicy.isEmailField(keyVariation, inputVariation) &&
        !AksharInputPolicy.isNonTextField(inputType)

    /**
     * Lets go of the model when the system asks for memory. A feature that is using it keeps its
     * own reference; the next [ensureLoaded] or [ensureLoadedInBackground] maps the packs again.
     */
    fun release() {
        typing = null
        holder.release()
    }
}
