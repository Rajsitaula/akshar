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

package dev.patrickgold.florisboard.ime.editor

import android.content.Context
import android.view.inputmethod.InputConnection
import dev.patrickgold.florisboard.FlorisImeService
import dev.patrickgold.florisboard.ime.core.Subtype
import dev.patrickgold.florisboard.ime.nlp.AksharInputPolicy
import dev.patrickgold.florisboard.ime.nlp.BreakIteratorGroup
import dev.patrickgold.florisboard.keyboardManager
import dev.patrickgold.florisboard.nlpManager
import dev.patrickgold.florisboard.subtypeManager

/**
 * What [AbstractEditorInstance] needs from the rest of the keyboard. Kept this small so that the
 * real editing code can be tested against a simulated editor without starting the application.
 */
interface EditorHost {
    val activeSubtype: Subtype

    fun currentInputConnection(): InputConnection?

    fun reevaluateInputShiftState()

    fun determineLocalComposing(
        textBeforeSelection: CharSequence,
        breakIterators: BreakIteratorGroup,
        localLastCommitPosition: Int,
    ): EditorRange
}

/** The [EditorHost] of the running keyboard. */
internal class FlorisEditorHost(context: Context) : EditorHost {
    private val keyboardManager by context.keyboardManager()
    private val subtypeManager by context.subtypeManager()
    private val nlpManager by context.nlpManager()

    override val activeSubtype: Subtype
        get() = subtypeManager.activeSubtype

    override fun currentInputConnection(): InputConnection? = FlorisImeService.currentInputConnection()

    override fun reevaluateInputShiftState() = keyboardManager.reevaluateInputShiftState()

    override fun determineLocalComposing(
        textBeforeSelection: CharSequence,
        breakIterators: BreakIteratorGroup,
        localLastCommitPosition: Int,
    ): EditorRange = nlpManager.determineLocalComposing(textBeforeSelection, breakIterators, localLastCommitPosition)
}

/**
 * `true` when deleting into committed text makes the rest of that word editable again. Romanized
 * Nepali: what is left of a Latin word plus the letters typed next are one word to transliterate.
 */
internal val Subtype.reopensWordOnDelete: Boolean
    get() = AksharInputPolicy.isTransliterationInputMethod(nlpProviders.suggestion)
