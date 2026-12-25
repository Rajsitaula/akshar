/*
 * Copyright (C) 2021-2025 The FlorisBoard Contributors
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

package dev.patrickgold.florisboard.app.devtools

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import dev.patrickgold.florisboard.BuildConfig
import dev.patrickgold.florisboard.R
import dev.patrickgold.florisboard.app.LocalNavController
import dev.patrickgold.florisboard.app.Routes
import dev.patrickgold.florisboard.extensionManager
import dev.patrickgold.florisboard.ime.dictionary.DictionaryManager
import dev.patrickgold.florisboard.ime.dictionary.FlorisUserDictionaryDatabase
import dev.patrickgold.florisboard.ime.nlp.nepali.neural.NeuralDeviceReport
import dev.patrickgold.florisboard.ime.nlp.nepali.neural.NeuralParitySelfTest
import dev.patrickgold.florisboard.ime.nlp.nepali.neural.NeuralTransliteration
import dev.patrickgold.florisboard.ime.nlp.nepali.neural.TransliterationDiagnostics
import dev.patrickgold.florisboard.ime.smartbar.quickaction.QuickActionArrangement
import dev.patrickgold.florisboard.lib.compose.FlorisConfirmDeleteDialog
import dev.patrickgold.florisboard.lib.compose.FlorisScreen
import dev.patrickgold.jetpref.datastore.model.collectAsState
import dev.patrickgold.jetpref.datastore.ui.Preference
import dev.patrickgold.jetpref.datastore.ui.PreferenceGroup
import dev.patrickgold.jetpref.datastore.ui.SwitchPreference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.florisboard.lib.android.AndroidSettings
import org.florisboard.lib.android.AndroidVersion
import org.florisboard.lib.android.showLongToast
import org.florisboard.lib.compose.stringRes

class DebugOnPurposeCrashException : Exception(
    "Success! The app crashed purposely to display this beautiful screen we all love :)"
)

@Composable
fun DevtoolsScreen() = FlorisScreen {
    title = stringRes(R.string.devtools__title)
    previewFieldVisible = true

    val context = LocalContext.current
    val navController = LocalNavController.current
    val extensionManager by context.extensionManager()
    val scope = rememberCoroutineScope()

    val (showDialog, setShowDialog) = remember { mutableStateOf(false) }

    val (neuralStatus, setNeuralStatus) = remember { mutableStateOf(NeuralTransliteration.statusText()) }
    // The last result of the parity self-test in this process, or null before the first run.
    val (neuralParity, setNeuralParity) = remember {
        mutableStateOf(NeuralTransliteration.lastParity?.let { NeuralParitySelfTest.format(it) })
    }
    // The export is started by the user and goes to the place the user picks. Nothing else in the
    // app sends the diagnostics anywhere.
    val exportDiagnostics = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain"),
    ) { uri ->
        if (uri != null) {
            scope.launch(Dispatchers.IO) {
                val written = runCatching {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        // First the device report (timings and memory, no typed text), as comment
                        // lines; then the diagnostics log, which is empty unless it was switched on.
                        val report = NeuralTransliteration.deviceReport(context, neuralBuildLabel())
                        out.write(NeuralDeviceReport.asExportHeader(report).toByteArray(Charsets.UTF_8))
                        TransliterationDiagnostics.log(context).exportTo(out)
                    }
                }.getOrNull()
                if (written != null) {
                    context.showLongToast(R.string.devtools__neural__export__toast_success)
                } else {
                    context.showLongToast(R.string.devtools__neural__export__toast_failure)
                }
            }
        }
    }

    content {
        SwitchPreference(
            prefs.devtools.enabled,
            title = stringRes(R.string.devtools__enabled__label),
            summary = stringRes(R.string.devtools__enabled__summary),
        )

        PreferenceGroup(title = stringRes(R.string.devtools__title)) {
            SwitchPreference(
                prefs.devtools.showPrimaryClip,
                title = stringRes(R.string.devtools__show_primary_clip__label),
                summary = stringRes(R.string.devtools__show_primary_clip__summary),
                enabledIf = { prefs.devtools.enabled isEqualTo true },
            )
            SwitchPreference(
                prefs.devtools.showInputStateOverlay,
                title = stringRes(R.string.devtools__show_input_state_overlay__label),
                summary = stringRes(R.string.devtools__show_input_state_overlay__summary),
                enabledIf = { prefs.devtools.enabled isEqualTo true },
            )
            SwitchPreference(
                prefs.devtools.showSpellingOverlay,
                title = stringRes(R.string.devtools__show_spelling_overlay__label),
                summary = stringRes(R.string.devtools__show_spelling_overlay__summary),
                enabledIf = { prefs.devtools.enabled isEqualTo true },
            )
            SwitchPreference(
                prefs.devtools.showInlineAutofillOverlay,
                title = stringRes(R.string.devtools__show_inline_autofill_overlay__label),
                summary = stringRes(R.string.devtools__show_inline_autofill_overlay__summary),
                enabledIf = { prefs.devtools.enabled isEqualTo true },
                visibleIf = { AndroidVersion.ATLEAST_API30_R },
            )
            SwitchPreference(
                prefs.devtools.showKeyTouchBoundaries,
                title = stringRes(R.string.devtools__show_key_touch_boundaries__label),
                summary = stringRes(R.string.devtools__show_key_touch_boundaries__summary),
                enabledIf = { prefs.devtools.enabled isEqualTo true },
            )
            SwitchPreference(
                prefs.devtools.showDragAndDropHelpers,
                title = stringRes(R.string.devtools__show_drag_and_drop_helpers__label),
                summary = stringRes(R.string.devtools__show_drag_and_drop_helpers__summary),
                enabledIf = { prefs.devtools.enabled isEqualTo true },
            )
            Preference(
                title = stringRes(R.string.devtools__clear_udm_internal_database__label),
                summary = stringRes(R.string.devtools__clear_udm_internal_database__summary),
                onClick = { setShowDialog(true) },
                enabledIf = { prefs.devtools.enabled isEqualTo true },
            )
            Preference(
                title = stringRes(R.string.devtools__reset_quick_actions_to_default__label),
                summary = stringRes(R.string.devtools__reset_quick_actions_to_default__summary),
                onClick = {
                    scope.launch {
                        prefs.smartbar.actionArrangement.set(QuickActionArrangement.Default)
                        context.showLongToast(R.string.devtools__reset_quick_actions_to_default__toast_success)
                    }
                },
                enabledIf = { prefs.devtools.enabled isEqualTo true },
            )
            Preference(
                title = stringRes(R.string.devtools__reset_flag__label, "flag_name" to "isImeSetUp"),
                summary = stringRes(R.string.devtools__reset_flag_is_ime_set_up__summary),
                onClick = { scope.launch { prefs.internal.isImeSetUp.set(false) } },
                enabledIf = { prefs.devtools.enabled isEqualTo true },
            )
            Preference(
                title = stringRes(R.string.devtools__test_crash_report__label),
                summary = stringRes(R.string.devtools__test_crash_report__summary),
                onClick = { throw DebugOnPurposeCrashException() },
                enabledIf = { prefs.devtools.enabled isEqualTo true },
            )
            Preference(
                title = "Debug log",
                summary = "View and export the debug log",
                onClick = { navController.navigate(Routes.Devtools.ExportDebugLog) },
                enabledIf = { prefs.devtools.enabled isEqualTo true },
            )
            SwitchPreference(
                prefs.glide.enabled,
                title = "prefs.glide.enabled (debug)",
                summaryOn = "This impacts your performance and may trigger the all keys invisible bug!",
                summaryOff = "Recommended to keep this off!",
                enabledIf = { prefs.devtools.enabled isEqualTo true },
            )
        }

        // Not tied to "Enable developer tools": these are the controls of an experimental feature
        // of the build, and the switch for it has to be reachable in every build that carries it.
        PreferenceGroup(title = stringRes(R.string.devtools__group_neural__title)) {
            SwitchPreference(
                prefs.suggestion.neuralTransliteration,
                title = stringRes(R.string.devtools__neural__enabled__label),
                summary = stringRes(R.string.devtools__neural__enabled__summary),
            )
            Preference(
                title = stringRes(R.string.devtools__neural__status__label),
                summary = neuralStatus,
                onClick = { setNeuralStatus(NeuralTransliteration.statusText()) },
            )
            SwitchPreference(
                prefs.devtools.neuralSoftProperNouns,
                title = stringRes(R.string.devtools__neural__soft_proper_nouns__label),
                summary = stringRes(R.string.devtools__neural__soft_proper_nouns__summary),
            )
            SwitchPreference(
                prefs.devtools.transliterationDiagnostics,
                title = stringRes(R.string.devtools__neural__diagnostics__label),
                summary = stringRes(R.string.devtools__neural__diagnostics__summary),
            )
            Preference(
                title = stringRes(R.string.devtools__neural__export__label),
                summary = stringRes(R.string.devtools__neural__export__summary),
                onClick = { exportDiagnostics.launch("akshar-transliteration-diagnostics.txt") },
            )
            Preference(
                title = stringRes(R.string.devtools__neural__parity__label),
                summary = neuralParity ?: stringRes(R.string.devtools__neural__parity__summary),
                onClick = {
                    // A few seconds of model work on bundled test words: never on the main thread.
                    scope.launch(Dispatchers.IO) {
                        val result = NeuralTransliteration.runParitySelfTest(context)
                        setNeuralParity(NeuralParitySelfTest.format(result))
                    }
                },
            )
            Preference(
                title = stringRes(R.string.devtools__neural__clear__label),
                summary = stringRes(R.string.devtools__neural__clear__summary),
                onClick = {
                    scope.launch(Dispatchers.IO) {
                        TransliterationDiagnostics.log(context).clear()
                        NeuralTransliteration.resetMeasurements()
                        context.showLongToast(R.string.devtools__neural__clear__toast_success)
                    }
                },
            )
        }

        PreferenceGroup(title = stringRes(R.string.devtools__group_ime_window_tools__title)) {
            SwitchPreference(
                prefs.devtools.showWindowResizeHandleBoundaries,
                title = stringRes(R.string.devtools__show_window_resize_handle_boundaries__label),
                summary = stringRes(R.string.devtools__show_window_resize_handle_boundaries__summary),
                enabledIf = { prefs.devtools.enabled isEqualTo true },
            )
            Preference(
                title = stringRes(R.string.devtools__reset_window_config__label),
                summary = stringRes(R.string.devtools__reset_window_config__summary),
                onClick = {
                    scope.launch {
                        prefs.keyboard.windowConfig.reset().fold(
                            onSuccess = {
                                context.showLongToast(R.string.devtools__reset_window_config__toast_success)
                            },
                            onFailure = { error ->
                                context.showLongToast(
                                    R.string.devtools__reset_window_config__toast_failure,
                                    "message" to "${error.localizedMessage}",
                                )
                            },
                        )
                    }
                },
                enabledIf = { prefs.devtools.enabled isEqualTo true },
            )
        }

        PreferenceGroup(title = stringRes(R.string.devtools__group_android__title)) {
            Preference(
                title = stringRes(R.string.devtools__android_settings_global__title),
                onClick = {
                    navController.navigate(
                        Routes.Devtools.AndroidSettings(AndroidSettings.Global.groupId)
                    )
                },
                enabledIf = { prefs.devtools.enabled isEqualTo true },
            )
            Preference(
                title = stringRes(R.string.devtools__android_settings_secure__title),
                onClick = {
                    navController.navigate(
                        Routes.Devtools.AndroidSettings(AndroidSettings.Secure.groupId)
                    )
                },
                enabledIf = { prefs.devtools.enabled isEqualTo true },
            )
            Preference(
                title = stringRes(R.string.devtools__android_settings_system__title),
                onClick = {
                    navController.navigate(
                        Routes.Devtools.AndroidSettings(AndroidSettings.System.groupId)
                    )
                },
                enabledIf = { prefs.devtools.enabled isEqualTo true },
            )
            Preference(
                title = stringRes(R.string.devtools__android_locales__title),
                onClick = { navController.navigate(Routes.Devtools.AndroidLocales) },
                enabledIf = { prefs.devtools.enabled isEqualTo true },
            )
        }

        PreferenceGroup(title = "prefs.internal.version*") {
            val versionOnInstall by prefs.internal.versionOnInstall.collectAsState()
            Preference(
                title = "prefs.internal.versionOnInstall",
                summary = versionOnInstall,
            )
            val versionLastUse by prefs.internal.versionLastUse.collectAsState()
            Preference(
                title = "prefs.internal.versionLastUse",
                summary = versionLastUse,
            )
            val versionLastChangelog by prefs.internal.versionLastChangelog.collectAsState()
            Preference(
                title = "prefs.internal.versionLastChangelog",
                summary = versionLastChangelog,
            )
        }

        PreferenceGroup(title = "ExtensionManager index paths") {
            Preference(
                title = "keyboardExtensions",
                summary = extensionManager.keyboardExtensions.internalModuleDir.absolutePath,
                onClick = {
                    scope.launch {
                        context.showLongToast(extensionManager.keyboardExtensions.internalModuleDir.absolutePath)
                    }
                },
            )
            Preference(
                title = "themes",
                summary = extensionManager.themes.internalModuleDir.absolutePath,
                onClick = {
                    scope.launch {
                        context.showLongToast(extensionManager.themes.internalModuleDir.absolutePath)
                    }
                },
            )
        }

        if (showDialog) {
            FlorisConfirmDeleteDialog(
                onConfirm = {
                    DictionaryManager.default().let {
                        it.loadUserDictionariesIfNecessary()
                        it.florisUserDictionaryDao()?.deleteAll()
                    }
                    setShowDialog(false)
                },
                onDismiss = { setShowDialog(false) },
                what = FlorisUserDictionaryDatabase.DB_FILE_NAME,
            )
        }
    }
}

/** The edition and build type of this build, for the device report of neural transliteration. */
private fun neuralBuildLabel(): String {
    val edition = when {
        !BuildConfig.IS_OFFLINE_EDITION -> "full edition"
        BuildConfig.HAS_ONDEVICE_VOICE -> "offline voice edition"
        else -> "strict offline edition"
    }
    val neural = if (BuildConfig.HAS_NEURAL_TRANSLITERATION) "neural build" else "build without the model"
    return "$edition, ${BuildConfig.BUILD_TYPE}, $neural"
}
