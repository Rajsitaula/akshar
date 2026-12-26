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

package dev.patrickgold.florisboard.ime.voice

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.patrickgold.florisboard.FlorisImeService
import dev.patrickgold.florisboard.editorInstance
import dev.patrickgold.florisboard.ime.ImeUiMode
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaPlatform
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaVoice
import dev.patrickgold.florisboard.ime.voice.shrota.ShrotaVoiceController
import dev.patrickgold.florisboard.keyboardManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Everything one opening of the voice panel owns: both recognizers and the little state that must
 * survive recomposition but not the panel. The panel remembers one instance, registers it in
 * [VoiceSessionRegistry], and the registry releases it when the panel leaves composition.
 *
 * Use from the main thread only.
 */
class VoicePanelSession(context: Context, openedByTap: Boolean = true) {
    /** Android's recognizer. Creates nothing until a dictation starts. */
    val system = VoiceInputController(context)

    /** The bundled on-device engine. Loads nothing until a dictation starts. */
    val shrota = ShrotaVoiceController(context, ShrotaPlatform)

    /**
     * True after an explicit tap that asks for listening, until that listening has started. A new
     * session starts with it set when the microphone key opened the panel.
     */
    var startRequested by mutableStateOf(openedByTap)

    /** The user pressed Stop: return to the keyboard once the last words are committed. */
    var closeWhenFinished by mutableStateOf(false)

    /** The engine and language picked in the chooser, for this opening of the panel only. */
    var choice by mutableStateOf<VoiceChoice?>(null)

    /** The consent notice was accepted during this opening, before the preference is stored. */
    var consentAcceptedNow by mutableStateOf(false)

    /**
     * Identity of the text field the running dictation belongs to, or null when no dictation may
     * write text any more. Checked by the panel right before every commit.
     */
    var startFieldIdentity: String? = null
        private set

    /**
     * The end of what the running dictation wrote into the field, or empty when it wrote nothing
     * yet. Lets the IME service tell an app that restarts input after a commit from one that
     * moved the input connection to different text.
     */
    var writtenTail: String = ""
        private set

    var isReleased: Boolean = false
        private set

    /** Marks a dictation as started in [fieldIdentity]. Returns false once the session is released. */
    fun begin(fieldIdentity: String): Boolean {
        if (isReleased) return false
        startRequested = false
        startFieldIdentity = fieldIdentity
        writtenTail = ""
        return true
    }

    /** Records [text] as written into the field by the running dictation. */
    fun noteWritten(text: String) {
        writtenTail = (writtenTail + text).takeLast(VoicePanelModel.WRITTEN_TAIL_CHARS)
    }

    /** Stops recording and lets the engine commit what was said so far. */
    fun stop() {
        startRequested = false
        system.stopListening()
        shrota.stopListening()
    }

    /**
     * Stops capture at once, releases the microphone and Android's recognizer, and discards what
     * was not committed yet. Also forgets every pending wish to start, so nothing can start again
     * without a new tap.
     */
    fun cancel() {
        startRequested = false
        closeWhenFinished = false
        startFieldIdentity = null
        writtenTail = ""
        system.cancel()
        shrota.cancel()
    }

    /** [cancel], and also unloads the on-device model. The session cannot be used afterwards. */
    fun release() {
        if (isReleased) return
        isReleased = true
        startRequested = false
        closeWhenFinished = false
        startFieldIdentity = null
        writtenTail = ""
        system.destroy()
        shrota.destroy()
    }
}

/**
 * The single place that knows which voice panel session is alive, so the IME service can end
 * capture from its lifecycle callbacks without knowing anything about the panel.
 *
 * Also keeps the two pieces of state that outlive one panel but not the process: the languages
 * Android's on-device recognizer refused, and the wish to reopen the panel after a permission
 * grant that was started from inside it.
 */
object VoiceSessionRegistry {
    private const val RESUME_POLL_MS = 100L

    /** How long the panel may take to appear after this registry reopened it. */
    private const val IDLE_REOPEN_WINDOW_MS = 2_000L

    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private val scope by lazy { CoroutineScope(SupervisorJob() + Dispatchers.Main) }

    // Main-thread state.
    private var active: VoicePanelSession? = null
    private var recreationPending = false
    private var idleReopenDeadline = 0L
    private var resumeRequest: VoiceResumeRequest? = null
    private var resumeJob: Job? = null

    private val _systemOnDeviceFailedLanguages = MutableStateFlow<Set<VoiceLanguage>>(emptySet())

    /** Languages Android's on-device recognizer refused since the process started. */
    val systemOnDeviceFailedLanguages: StateFlow<Set<VoiceLanguage>> = _systemOnDeviceFailedLanguages.asStateFlow()

    /**
     * Creates the session for a voice panel that is entering composition and makes it the active
     * one. An older session is released first, so two can never hold a recognizer at once.
     *
     * The new session asks for listening only when the panel was opened by a tap. A panel that
     * comes back because the keyboard view was rebuilt while it was showing stays idle, and so
     * does one that this registry reopened after a permission grant.
     */
    fun createSession(context: Context): VoicePanelSession {
        val previous = active
        val reopenedHere = SystemClock.elapsedRealtime() <= idleReopenDeadline
        val recreated = recreationPending || reopenedHere || previous != null
        recreationPending = false
        idleReopenDeadline = 0L
        previous?.release()
        val session = VoicePanelSession(context, openedByTap = VoicePanelModel.startsOnOpen(recreated))
        active = session
        return session
    }

    /**
     * Releases the session of a panel that left composition. [panelStillSelected] is true when the
     * keyboard is still in voice mode, which means the view was torn down, not closed.
     */
    fun detach(session: VoicePanelSession, panelStillSelected: Boolean) {
        if (active === session) {
            active = null
            recreationPending = panelStillSelected
        }
        session.release()
    }

    /**
     * Ends any capture at once and releases the microphone. Safe to call from any thread, at any
     * time, any number of times; it does nothing when no voice panel is open. Meant for the IME
     * lifecycle: the input view finished, the window was hidden, the subtype changed.
     */
    fun stopActive() {
        runOnMain { active?.cancel() }
    }

    /** [stopActive], and also unloads the on-device model. For the destruction of the IME service. */
    fun releaseActive() {
        runOnMain {
            val session = active
            active = null
            recreationPending = false
            idleReopenDeadline = 0L
            session?.release()
            resumeRequest = null
            resumeJob?.cancel()
        }
    }

    /**
     * Whether the voice panel stays up when the app restarts input, which is decided by the IME
     * service before it applies the new field. Only a dictation that is running and has already
     * written into this very text continues; see [VoicePanelModel.keepsPanelOnRestart]. Main
     * thread only.
     */
    fun continuesAfterRestart(fieldIdentity: String, blockedField: Boolean, textBeforeCursor: () -> String?): Boolean {
        val session = active?.takeUnless { it.isReleased } ?: return false
        val start = session.startFieldIdentity
        val tail = session.writtenTail
        // No call into the app when the answer is already no.
        val text = if (start == null || tail.isEmpty()) null else textBeforeCursor()
        return VoicePanelModel.keepsPanelOnRestart(start, fieldIdentity, blockedField, tail, text)
    }

    fun markSystemOnDeviceFailed(language: VoiceLanguage) {
        _systemOnDeviceFailedLanguages.value = _systemOnDeviceFailedLanguages.value + language
    }

    fun clearSystemOnDeviceFailed(language: VoiceLanguage) {
        _systemOnDeviceFailedLanguages.value = _systemOnDeviceFailedLanguages.value - language
    }

    /**
     * Called by the panel right before it opens the permission request, with the identity of the
     * field the microphone key was tapped in.
     */
    fun armResume(fieldIdentity: String) {
        resumeJob?.cancel()
        resumeRequest = VoiceResumeRequest(fieldIdentity)
    }

    /**
     * Called by [VoicePermissionActivity] with the answer. A grant reopens the voice panel once the
     * keyboard is visible again on the same field, ready and idle: the grant is not a tap on the
     * microphone, so recording waits for one. Without an armed request (a grant from onboarding or
     * from system settings) nothing happens at all.
     */
    fun onPermissionResult(context: Context, granted: Boolean) {
        val appContext = context.applicationContext
        runOnMain {
            val request = resumeRequest
            resumeRequest = null
            resumeJob?.cancel()
            if (granted && request != null) {
                resumeJob = scope.launch { reopenPanelWhenKeyboardReturns(appContext, request) }
            }
        }
    }

    private suspend fun reopenPanelWhenKeyboardReturns(appContext: Context, request: VoiceResumeRequest) {
        val keyboardManager by appContext.keyboardManager()
        val editorInstance by appContext.editorInstance()
        val grantedAt = SystemClock.elapsedRealtime()
        while (true) {
            val elapsed = SystemClock.elapsedRealtime() - grantedAt
            if (elapsed > VoicePermissionPolicy.RESUME_WINDOW_MS) return
            val info = editorInstance.activeInfo
            val reopen = VoicePermissionPolicy.shouldReopenPanel(
                request = request,
                elapsedSinceGrantMs = elapsed,
                keyboardShown = FlorisImeService.windowControllerOrNull()?.isWindowShown?.value == true,
                currentFieldIdentity = ShrotaVoice.fieldIdentity(info),
                blockedField = ShrotaVoice.isBlockedField(info, keyboardManager.activeState.keyVariation),
            )
            if (reopen) {
                // A panel that never went away only has to re-read the permission, which it does
                // from the outcome flow. Either way it shows Speak and waits for a tap.
                if (keyboardManager.activeState.imeUiMode != ImeUiMode.VOICE) {
                    idleReopenDeadline = SystemClock.elapsedRealtime() + IDLE_REOPEN_WINDOW_MS
                    keyboardManager.activeState.imeUiMode = ImeUiMode.VOICE
                }
                return
            }
            delay(RESUME_POLL_MS)
        }
    }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else mainHandler.post(block)
    }
}
