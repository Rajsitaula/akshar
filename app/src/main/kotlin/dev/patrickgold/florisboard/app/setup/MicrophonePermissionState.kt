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

package dev.patrickgold.florisboard.app.setup

/**
 * What the user answered on the microphone step of the setup wizard. The default is [NOT_SET].
 *
 * This is only what the wizard remembers. Whether the microphone may actually be used is always
 * read from the system, see [SetupWizard.microphoneStepState].
 */
enum class MicrophonePermissionState {
    NOT_SET,
    GRANTED,

    /** The user skipped the step or refused in the system dialog. Setup continues either way. */
    DENIED,
}
