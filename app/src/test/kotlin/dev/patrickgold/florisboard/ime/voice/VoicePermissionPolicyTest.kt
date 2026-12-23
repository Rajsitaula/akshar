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

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class VoicePermissionPolicyTest {
    @Test
    fun `a first refusal can be asked again`() {
        assertEquals(
            VoicePermissionStatus.DENIED,
            VoicePermissionPolicy.classifyDenial(rationaleBefore = false, rationaleAfter = true, elapsedMs = 2_000),
        )
        // A dismissed dialog after one refusal.
        assertEquals(
            VoicePermissionStatus.DENIED,
            VoicePermissionPolicy.classifyDenial(rationaleBefore = true, rationaleAfter = true, elapsedMs = 50),
        )
    }

    @Test
    fun `a second refusal is permanent`() {
        assertEquals(
            VoicePermissionStatus.PERMANENTLY_DENIED,
            VoicePermissionPolicy.classifyDenial(rationaleBefore = true, rationaleAfter = false, elapsedMs = 3_000),
        )
    }

    @Test
    fun `a refusal without a dialog is permanent and a slow one is not`() {
        val instant = VoicePermissionPolicy.INSTANT_DENIAL_MS
        assertEquals(
            VoicePermissionStatus.PERMANENTLY_DENIED,
            VoicePermissionPolicy.classifyDenial(rationaleBefore = false, rationaleAfter = false, elapsedMs = 0),
        )
        assertEquals(
            VoicePermissionStatus.PERMANENTLY_DENIED,
            VoicePermissionPolicy.classifyDenial(false, false, elapsedMs = instant - 1),
        )
        assertEquals(
            VoicePermissionStatus.DENIED,
            VoicePermissionPolicy.classifyDenial(false, false, elapsedMs = instant),
        )
        // A clock that went backwards proves nothing, so it is not treated as instant.
        assertEquals(
            VoicePermissionStatus.DENIED,
            VoicePermissionPolicy.classifyDenial(false, false, elapsedMs = -5),
        )
        // The same unexplained refusal twice: the settings page is the useful offer.
        assertEquals(
            VoicePermissionStatus.PERMANENTLY_DENIED,
            VoicePermissionPolicy.classifyDenial(false, false, elapsedMs = 4_000, earlierUnexplainedDenials = 1),
        )
    }

    @Test
    fun `unexplained means no rationale hint on either side`() {
        assertTrue(VoicePermissionPolicy.isUnexplainedDenial(rationaleBefore = false, rationaleAfter = false))
        assertFalse(VoicePermissionPolicy.isUnexplainedDenial(rationaleBefore = true, rationaleAfter = false))
        assertFalse(VoicePermissionPolicy.isUnexplainedDenial(rationaleBefore = false, rationaleAfter = true))
        assertFalse(VoicePermissionPolicy.isUnexplainedDenial(rationaleBefore = true, rationaleAfter = true))
    }

    @Test
    fun `the system answer wins over an earlier refusal`() {
        for (last in listOf(null) + VoicePermissionStatus.entries) {
            assertEquals(VoicePermissionStatus.GRANTED, VoicePermissionPolicy.status(systemGranted = true, last))
        }
        assertEquals(VoicePermissionStatus.NOT_REQUESTED, VoicePermissionPolicy.status(false, null))
        assertEquals(VoicePermissionStatus.DENIED, VoicePermissionPolicy.status(false, VoicePermissionStatus.DENIED))
        assertEquals(
            VoicePermissionStatus.PERMANENTLY_DENIED,
            VoicePermissionPolicy.status(false, VoicePermissionStatus.PERMANENTLY_DENIED),
        )
        // A grant that was revoked in system settings is asked for again.
        assertEquals(
            VoicePermissionStatus.NOT_REQUESTED,
            VoicePermissionPolicy.status(false, VoicePermissionStatus.GRANTED),
        )
    }

    @Test
    fun `each status offers exactly one action`() {
        assertEquals(VoicePermissionAction.NONE, VoicePermissionPolicy.action(VoicePermissionStatus.GRANTED))
        assertEquals(VoicePermissionAction.REQUEST, VoicePermissionPolicy.action(VoicePermissionStatus.NOT_REQUESTED))
        assertEquals(VoicePermissionAction.REQUEST, VoicePermissionPolicy.action(VoicePermissionStatus.DENIED))
        assertEquals(
            VoicePermissionAction.OPEN_APP_SETTINGS,
            VoicePermissionPolicy.action(VoicePermissionStatus.PERMANENTLY_DENIED),
        )
    }

    @Test
    fun `a grant reopens the panel only for the same visible field soon after`() {
        val request = VoiceResumeRequest("app:1:field")
        fun reopen(
            req: VoiceResumeRequest? = request,
            elapsed: Long = 300,
            shown: Boolean = true,
            field: String = "app:1:field",
            blocked: Boolean = false,
        ) = VoicePermissionPolicy.shouldReopenPanel(req, elapsed, shown, field, blocked)

        assertTrue(reopen())
        assertTrue(reopen(elapsed = 0))
        assertTrue(reopen(elapsed = VoicePermissionPolicy.RESUME_WINDOW_MS))
        // A grant from onboarding or system settings never armed a request.
        assertFalse(reopen(req = null))
        assertFalse(reopen(shown = false))
        assertFalse(reopen(field = "app:1:other"))
        assertFalse(reopen(field = "other:1:field"))
        assertFalse(reopen(blocked = true))
        assertFalse(reopen(elapsed = VoicePermissionPolicy.RESUME_WINDOW_MS + 1))
        assertFalse(reopen(elapsed = -1))
    }
}
