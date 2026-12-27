/*
 * Copyright (C) 2021-2025 The FlorisBoard Contributors
 * Modified 2026 by The Akshar Contributors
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

package dev.patrickgold.florisboard.app.settings.localization

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.patrickgold.florisboard.R
import dev.patrickgold.florisboard.app.LocalNavController
import dev.patrickgold.florisboard.app.Routes
import dev.patrickgold.florisboard.app.enumDisplayEntriesOf
import dev.patrickgold.florisboard.ime.core.AksharDefaultSubtypes
import dev.patrickgold.florisboard.ime.core.AksharSubtypeDisplay
import dev.patrickgold.florisboard.ime.core.DisplayLanguageNamesIn
import dev.patrickgold.florisboard.ime.core.Subtype
import dev.patrickgold.florisboard.ime.keyboard.LayoutType
import dev.patrickgold.florisboard.keyboardManager
import dev.patrickgold.florisboard.lib.compose.FlorisScreen
import dev.patrickgold.florisboard.subtypeManager
import dev.patrickgold.jetpref.datastore.ui.ListPreference
import dev.patrickgold.jetpref.datastore.ui.Preference
import dev.patrickgold.jetpref.datastore.ui.PreferenceGroup
import dev.patrickgold.jetpref.datastore.ui.SwitchPreference
import dev.patrickgold.jetpref.material.ui.JetPrefAlertDialog
import kotlinx.serialization.json.Json
import org.florisboard.lib.android.showShortToastSync
import org.florisboard.lib.compose.AksharTonalSectionCard
import org.florisboard.lib.compose.FlorisInfoCard
import org.florisboard.lib.compose.FlorisWarningCard
import org.florisboard.lib.compose.stringRes

internal val SubtypeSaver = Saver<MutableState<Subtype?>, String>(
    save = {
        Json.encodeToString<Subtype?>(it.value)
    },
    restore = {
        mutableStateOf(Json.decodeFromString(it))
    },
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LocalizationScreen() = FlorisScreen {
    title = stringRes(R.string.settings__localization__title)
    previewFieldVisible = true
    iconSpaceReserved = false

    val navController = LocalNavController.current
    val context = LocalContext.current
    val keyboardManager by context.keyboardManager()
    val subtypeManager by context.subtypeManager()
    var chosenSubtypeToDelete: Subtype? by rememberSaveable(saver = SubtypeSaver) { mutableStateOf(null) }

    floatingActionButton {
        ExtendedFloatingActionButton(
            icon = {
                Icon(
                    imageVector = Icons.Default.Add,
                    contentDescription = stringRes(R.string.settings__localization__subtype_add_title),
                )
            },
            text = {
                Text(
                    text = stringRes(R.string.settings__localization__subtype_add_title),
                    style = MaterialTheme.typography.labelLargeEmphasized,
                )
            },
            shape = MaterialTheme.shapes.large,
            onClick = { navController.navigate(Routes.Settings.SubtypeAdd) },
        )
    }

    content {
        val subtypes by subtypeManager.subtypesFlow.collectAsState()

        PreferenceGroup(title = stringRes(R.string.akshar__localization__layouts_group__title)) {
            FlorisInfoCard(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                text = stringRes(R.string.akshar__localization__unicode_note),
            )
            AksharLayoutPresetChecklist(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                compact = false,
                showEnabledToast = true,
            )
        }

        ListPreference(
            prefs.localization.displayLanguageNamesIn,
            title = stringRes(R.string.settings__localization__display_language_names_in__label),
            entries = enumDisplayEntriesOf(DisplayLanguageNamesIn::class),
        )
        SwitchPreference(
            prefs.localization.displayKeyboardLabelsInSubtypeLanguage,
            title = stringRes(R.string.settings__localization__display_keyboard_labels_in_subtype_language),
        )
        SwitchPreference(
            prefs.localization.preetiIkarReorder,
            title = stringRes(R.string.settings__localization__preeti_ikar_reorder__label),
            summary = stringRes(R.string.settings__localization__preeti_ikar_reorder__summary),
        )
        Preference(
            title = stringRes(R.string.settings__localization__language_pack_title),
            summary = stringRes(R.string.settings__localization__language_pack_summary),
            onClick = {
                navController.navigate(Routes.Settings.LanguagePackManager(LanguagePackManagerScreenAction.MANAGE))
            },
        )
        PreferenceGroup(title = stringRes(R.string.settings__localization__group_subtypes__label)) {
            val colorScheme = MaterialTheme.colorScheme
            val cardColor = colorScheme.surfaceContainerLow
            if (subtypes.isEmpty()) {
                FlorisWarningCard(
                    modifier = Modifier.padding(all = 8.dp),
                    text = stringRes(R.string.settings__localization__subtype_no_subtypes_configured_warning),
                )
            } else {
                val currencySets by keyboardManager.resources.currencySets.collectAsState()
                val layouts by keyboardManager.resources.layouts.collectAsState()
                AksharTonalSectionCard(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                    containerColor = cardColor,
                ) {
                    MaterialTheme(
                        colorScheme = colorScheme.copy(surface = cardColor),
                        shapes = MaterialTheme.shapes,
                        typography = MaterialTheme.typography,
                    ) {
                        subtypes.forEachIndexed { index, subtype ->
                            val cMeta = layouts[LayoutType.CHARACTERS]?.get(subtype.layoutMap.characters)
                            val sMeta = layouts[LayoutType.SYMBOLS]?.get(subtype.layoutMap.symbols)
                            val currMeta = currencySets[subtype.currencySet]
                            val summary = stringRes(
                                id = R.string.settings__localization__subtype_summary,
                                "characters_name" to (cMeta?.label ?: "null"),
                                "symbols_name" to (sMeta?.label ?: "null"),
                                "currency_set_name" to (currMeta?.label ?: "null"),
                            )
                            Preference(
                                title = AksharSubtypeDisplay.pickerDisplayName(subtype),
                                summary = summary,
                                modifier = Modifier.combinedClickable(
                                    onClick = {
                                        navController.navigate(
                                            Routes.Settings.SubtypeEdit(subtype.id)
                                        )
                                    },
                                    onLongClick = {
                                        chosenSubtypeToDelete = subtype
                                    },
                                ),
                            )
                            if (index < subtypes.lastIndex) {
                                HorizontalDivider(
                                    modifier = Modifier.padding(horizontal = 16.dp),
                                    color = colorScheme.outlineVariant.copy(alpha = 0.45f),
                                )
                            }
                        }
                    }
                }
            }
            Preference(
                title = stringRes(R.string.akshar__localization__restore_defaults__label),
                summary = stringRes(R.string.akshar__localization__restore_defaults__summary),
                onClick = {
                    subtypeManager.addSubtypesIfMissing(AksharDefaultSubtypes.ALL)
                    context.showShortToastSync(R.string.akshar__localization__restore_defaults__toast)
                },
            )
            Spacer(modifier = Modifier.height(72.dp))
        }
    }

    DeleteSubtypeConfirmationDialog(
        subtypeToDelete = chosenSubtypeToDelete,
        onDismiss = {
            chosenSubtypeToDelete = null
        },
        onConfirm = {
            chosenSubtypeToDelete?.let { subtypeManager.removeSubtype(subtypeToRemove = it) }
            chosenSubtypeToDelete = null
        }
    )
}

@Composable
fun DeleteSubtypeConfirmationDialog(
    subtypeToDelete: Subtype?,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    subtypeToDelete?.let {
        JetPrefAlertDialog(
            title = stringRes(R.string.settings__localization__subtype_delete_confirmation_title),
            confirmLabel = stringRes(R.string.action__yes),
            dismissLabel = stringRes(R.string.action__no),
            onDismiss = onDismiss,
            onConfirm = onConfirm,
        ) {
            Text(stringRes(R.string.settings__localization__subtype_delete_confirmation_warning))
        }
    }
}
