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

/** Where the microphone permission stands for the voice panel. */
enum class VoicePermissionStatus {
    GRANTED,

    /** Not granted and not refused in this process. The system dialog can be shown. */
    NOT_REQUESTED,

    /** Refused once. The system dialog can be shown again. */
    DENIED,

    /** Refused with "don't ask again" or by policy. Only the system settings page can change it. */
    PERMANENTLY_DENIED,
}

/** The one button the permission notice offers. */
enum class VoicePermissionAction {
    NONE,
    REQUEST,
    OPEN_APP_SETTINGS,
}

/** Result of one permission request started from the voice panel. */
data class VoicePermissionOutcome(
    /** Increases with every request, so two equal results in a row are still two events. */
    val requestId: Int,
    val status: VoicePermissionStatus,
)

/**
 * A wish to reopen the voice panel after the user granted the microphone from inside it. It is the
 * only way a permission grant leads to listening, and it exists only after two explicit taps: the
 * microphone key and the "allow" button of the panel. A grant from onboarding or from system
 * settings never creates one.
 */
data class VoiceResumeRequest(val fieldIdentity: String)

object VoicePermissionPolicy {
    /**
     * A refusal that comes back faster than this was answered by the system without showing its
     * dialog, which is how "don't ask again" behaves. Nobody reads and answers a dialog this fast.
     */
    const val INSTANT_DENIAL_MS = 600L

    /** How long after a grant the keyboard may take to come back for the panel to reopen. */
    const val RESUME_WINDOW_MS = 10_000L

    /**
     * Tells a plain refusal from a permanent one. [rationaleBefore] and [rationaleAfter] are
     * `shouldShowRequestPermissionRationale` right before the request and right after the refusal.
     *
     * - false then true: first refusal. The dialog can be shown again.
     * - true then false: second refusal, the system will not ask again.
     * - true then true: the dialog was dismissed without an answer.
     * - false then false: the system gives no hint. A refusal without any dialog comes back at
     *   once and is permanent. A slower one is a dismissed dialog, unless the same thing already
     *   happened ([earlierUnexplainedDenials]): then the settings page is the more useful offer,
     *   and it is correct in both cases.
     */
    fun classifyDenial(
        rationaleBefore: Boolean,
        rationaleAfter: Boolean,
        elapsedMs: Long,
        earlierUnexplainedDenials: Int = 0,
    ): VoicePermissionStatus = when {
        rationaleAfter -> VoicePermissionStatus.DENIED
        rationaleBefore -> VoicePermissionStatus.PERMANENTLY_DENIED
        elapsedMs in 0 until INSTANT_DENIAL_MS -> VoicePermissionStatus.PERMANENTLY_DENIED
        earlierUnexplainedDenials > 0 -> VoicePermissionStatus.PERMANENTLY_DENIED
        else -> VoicePermissionStatus.DENIED
    }

    /** A refusal for which the system gave no rationale hint before or after. */
    fun isUnexplainedDenial(rationaleBefore: Boolean, rationaleAfter: Boolean): Boolean =
        !rationaleBefore && !rationaleAfter

    /** The system's answer always wins over what an earlier request reported. */
    fun status(systemGranted: Boolean, lastOutcome: VoicePermissionStatus?): VoicePermissionStatus = when {
        systemGranted -> VoicePermissionStatus.GRANTED
        lastOutcome == VoicePermissionStatus.DENIED -> VoicePermissionStatus.DENIED
        lastOutcome == VoicePermissionStatus.PERMANENTLY_DENIED -> VoicePermissionStatus.PERMANENTLY_DENIED
        else -> VoicePermissionStatus.NOT_REQUESTED
    }

    fun action(status: VoicePermissionStatus): VoicePermissionAction = when (status) {
        VoicePermissionStatus.GRANTED -> VoicePermissionAction.NONE
        VoicePermissionStatus.NOT_REQUESTED, VoicePermissionStatus.DENIED -> VoicePermissionAction.REQUEST
        VoicePermissionStatus.PERMANENTLY_DENIED -> VoicePermissionAction.OPEN_APP_SETTINGS
    }

    /**
     * Whether the voice panel may reopen (and so start listening) after a grant. Only for the same
     * text field the microphone key was tapped in, only while the keyboard is visible again, never
     * in a sensitive field, and only shortly after the grant.
     */
    fun shouldReopenPanel(
        request: VoiceResumeRequest?,
        elapsedSinceGrantMs: Long,
        keyboardShown: Boolean,
        currentFieldIdentity: String,
        blockedField: Boolean,
    ): Boolean {
        if (request == null || !keyboardShown || blockedField) return false
        if (elapsedSinceGrantMs !in 0..RESUME_WINDOW_MS) return false
        return request.fieldIdentity == currentFieldIdentity
    }
}
