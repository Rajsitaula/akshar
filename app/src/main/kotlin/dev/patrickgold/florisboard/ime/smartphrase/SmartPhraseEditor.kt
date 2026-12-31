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

package dev.patrickgold.florisboard.ime.smartphrase

import android.app.KeyguardManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.widget.Toast
import androidx.core.os.UserManagerCompat
import dev.patrickgold.florisboard.R

/**
 * Request handed in memory to [SmartPhraseEditorActivity]; phrases are private and never put in
 * intent extras or saved instance bundles.
 */
sealed interface SmartPhraseEditRequest {
    data class New(val text: String = "") : SmartPhraseEditRequest
    data class Edit(val phraseId: Long) : SmartPhraseEditRequest
}

/** InputType and EditorInfo flags for the three `EditText` fields of [SmartPhraseEditorActivity]. */
internal object SmartPhraseEditorFieldSpecs {
    const val PHRASE_INPUT_TYPE: Int =
        InputType.TYPE_CLASS_TEXT or
            InputType.TYPE_TEXT_FLAG_MULTI_LINE or
            InputType.TYPE_TEXT_FLAG_CAP_SENTENCES

    const val PHRASE_IME_OPTIONS: Int =
        EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING

    const val NEPALI_SHORTCUT_INPUT_TYPE: Int =
        InputType.TYPE_CLASS_TEXT or
            InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS

    const val NEPALI_SHORTCUT_IME_OPTIONS: Int =
        EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING or
            EditorInfo.IME_ACTION_NEXT

    /**
     * `TYPE_TEXT_VARIATION_VISIBLE_PASSWORD` keeps typed characters visible while reporting
     * `KeyVariation.PASSWORD` to Akshar. In `AksharInputPolicy` this disables composing, shadow
     * composing, auto-commit, transliteration, suggestions, swipe and hardware remapping across
     * every layout so Latin shortcuts stay verbatim on Save, Enter, Space or focus change.
     */
    const val ROMAN_SHORTCUT_INPUT_TYPE: Int =
        InputType.TYPE_CLASS_TEXT or
            InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or
            InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS

    const val ROMAN_SHORTCUT_IME_OPTIONS: Int =
        EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING or
            EditorInfo.IME_FLAG_FORCE_ASCII or
            EditorInfo.IME_ACTION_DONE
}

internal data class SmartPhraseEditorSessionState(
    val sessionId: Long,
    val request: SmartPhraseEditRequest,
    val draft: SmartPhraseDraft,
    val error: SmartPhraseError? = null,
)

internal sealed interface SmartPhraseAttachResult {
    data class Ready(val state: SmartPhraseEditorSessionState) : SmartPhraseAttachResult
    data object PhraseNotFound : SmartPhraseAttachResult
    data object MissingSession : SmartPhraseAttachResult
}

/**
 * In-memory handoff and rotation store for [SmartPhraseEditorActivity]. Drafts survive screen
 * rotation inside the live process without ever serialising private text to a Bundle or Intent,
 * and after process death [attach] returns [SmartPhraseAttachResult.MissingSession] so the
 * activity finishes cleanly.
 */
internal class SmartPhraseEditorSessionManager {
    private val lock = Any()
    private var nextSessionId = 1L
    private var pendingRequest: SmartPhraseEditRequest? = null
    private val activeSessions = HashMap<Long, SmartPhraseEditorSessionState>()

    fun stagePending(request: SmartPhraseEditRequest) = synchronized(lock) {
        pendingRequest = request
    }

    fun clearPending(request: SmartPhraseEditRequest) = synchronized(lock) {
        if (pendingRequest === request) {
            pendingRequest = null
        }
    }

    fun attach(
        savedSessionId: Long?,
        resolvePhrase: (Long) -> SmartPhrase?,
    ): SmartPhraseAttachResult = synchronized(lock) {
        if (savedSessionId != null) {
            val retained = activeSessions[savedSessionId]
            return if (retained != null) {
                SmartPhraseAttachResult.Ready(retained)
            } else {
                SmartPhraseAttachResult.MissingSession
            }
        }
        val request = pendingRequest ?: return SmartPhraseAttachResult.MissingSession
        pendingRequest = null
        return createSessionLocked(request, resolvePhrase)
    }

    fun replaceFromPending(
        previousSessionId: Long?,
        resolvePhrase: (Long) -> SmartPhrase?,
    ): SmartPhraseAttachResult = synchronized(lock) {
        val request = pendingRequest ?: return SmartPhraseAttachResult.MissingSession
        pendingRequest = null
        if (previousSessionId != null) {
            activeSessions.remove(previousSessionId)
        }
        return createSessionLocked(request, resolvePhrase)
    }

    fun updateDraft(sessionId: Long, draft: SmartPhraseDraft, error: SmartPhraseError?) {
        synchronized(lock) {
            val existing = activeSessions[sessionId] ?: return
            activeSessions[sessionId] = existing.copy(draft = draft, error = error)
        }
    }

    fun close(sessionId: Long) {
        synchronized(lock) {
            activeSessions.remove(sessionId)
        }
    }

    private fun createSessionLocked(
        request: SmartPhraseEditRequest,
        resolvePhrase: (Long) -> SmartPhrase?,
    ): SmartPhraseAttachResult {
        val draft = when (request) {
            is SmartPhraseEditRequest.New -> SmartPhraseDraft(text = request.text)
            is SmartPhraseEditRequest.Edit -> {
                val phrase = resolvePhrase(request.phraseId) ?: return SmartPhraseAttachResult.PhraseNotFound
                SmartPhraseDraft(
                    text = phrase.text,
                    nepaliShortcut = phrase.nepaliShortcut.orEmpty(),
                    romanShortcut = phrase.romanShortcut.orEmpty(),
                )
            }
        }
        val id = nextSessionId++
        val state = SmartPhraseEditorSessionState(sessionId = id, request = request, draft = draft)
        activeSessions[id] = state
        return SmartPhraseAttachResult.Ready(state)
    }
}

object SmartPhraseEditor {
    internal val sessions = SmartPhraseEditorSessionManager()

    /**
     * Opens [SmartPhraseEditorActivity] for [request]. Never blocked by incognito mode; when the
     * device is locked, shows a short toast instead of attempting to launch.
     */
    fun open(context: Context, request: SmartPhraseEditRequest) {
        if (isDeviceLocked(context)) {
            showToast(context, R.string.akshar__smart_phrase__locked_toast)
            return
        }
        sessions.stagePending(request)
        val intent = Intent(context, SmartPhraseEditorActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
        }
        try {
            context.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            sessions.clearPending(request)
            showToast(context, R.string.akshar__smart_phrase__open_failed)
        } catch (_: SecurityException) {
            sessions.clearPending(request)
            showToast(context, R.string.akshar__smart_phrase__locked_toast)
        }
    }

    private fun isDeviceLocked(context: Context): Boolean {
        if (!UserManagerCompat.isUserUnlocked(context)) return true
        val keyguard = context.getSystemService(KeyguardManager::class.java)
        return keyguard != null && (keyguard.isDeviceLocked || keyguard.isKeyguardLocked)
    }

    private fun showToast(context: Context, resId: Int) {
        val appContext = context.applicationContext ?: context
        val message = context.getString(resId)
        if (Looper.myLooper() == Looper.getMainLooper()) {
            Toast.makeText(appContext, message, Toast.LENGTH_SHORT).show()
        } else {
            Handler(Looper.getMainLooper()).post {
                Toast.makeText(appContext, message, Toast.LENGTH_SHORT).show()
            }
        }
    }
}
