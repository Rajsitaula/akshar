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

package dev.patrickgold.florisboard.app.settings.theme

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Brightness2
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.WbTwilight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.patrickgold.florisboard.R
import dev.patrickgold.florisboard.app.FlorisPreferenceStore
import dev.patrickgold.florisboard.app.settings.AksharAppLanguage
import dev.patrickgold.florisboard.app.settings.AksharAppLanguagePolicy
import dev.patrickgold.florisboard.extensionManager
import dev.patrickgold.florisboard.ime.theme.PhotoValidationError
import dev.patrickgold.florisboard.ime.theme.ThemeExtension
import dev.patrickgold.florisboard.ime.theme.ThemeFamily
import dev.patrickgold.florisboard.ime.theme.ThemeMode
import dev.patrickgold.florisboard.ime.theme.buildThemeFamiliesFromExtensions
import dev.patrickgold.florisboard.ime.theme.deleteUserThemeFamily
import dev.patrickgold.florisboard.ime.theme.findSelectedThemeFamily
import dev.patrickgold.florisboard.ime.theme.millisUntilNextBoundary
import dev.patrickgold.florisboard.ime.theme.renameUserThemeFamily
import dev.patrickgold.florisboard.ime.theme.shouldFallbackToDefaultAfterDelete
import dev.patrickgold.florisboard.ime.theme.shouldUseNightTheme
import dev.patrickgold.florisboard.ime.theme.suggestDefaultPhotoThemeName
import dev.patrickgold.florisboard.lib.compose.FlorisConfirmDeleteDialog
import dev.patrickgold.florisboard.lib.compose.FlorisScreen
import dev.patrickgold.florisboard.lib.util.TimeUtils.javaLocalTime
import dev.patrickgold.florisboard.themeManager
import dev.patrickgold.jetpref.datastore.model.collectAsState
import dev.patrickgold.jetpref.datastore.ui.LocalTimePickerPreference
import dev.patrickgold.jetpref.datastore.ui.PreferenceLayout
import dev.patrickgold.jetpref.material.ui.JetPrefAlertDialog
import dev.patrickgold.jetpref.material.ui.JetPrefTextField
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.florisboard.lib.android.showLongToast
import org.florisboard.lib.compose.AksharExpressiveSelectableCard
import org.florisboard.lib.compose.AksharMotionSpecs
import org.florisboard.lib.compose.AksharTonalSectionCard
import org.florisboard.lib.compose.FlorisIconButton
import org.florisboard.lib.compose.LocalReducedMotion
import org.florisboard.lib.compose.florisScrollbar
import org.florisboard.lib.compose.stringRes
import java.time.LocalTime
import java.util.Locale

private const val THEME_TILE_PREVIEW_HEIGHT_DP = 96
private const val THEME_BOUNDARY_MARGIN_MS = 50L

@Composable
fun ThemeScreen() {
    val prefs by FlorisPreferenceStore
    val context = LocalContext.current
    val extensionManager by context.extensionManager()
    val scope = rememberCoroutineScope()

    val indexedThemeExtensions by extensionManager.themes.collectAsState()
    val families = remember(indexedThemeExtensions) {
        buildThemeFamiliesFromExtensions(indexedThemeExtensions)
    }
    val themeMode by prefs.theme.mode.collectAsState()
    val sunriseTime by prefs.theme.sunriseTime.collectAsState()
    val sunsetTime by prefs.theme.sunsetTime.collectAsState()
    val isSystemDark = isSystemInDarkTheme()
    val storedSettingsLanguage by prefs.other.settingsLanguage.collectAsState()
    val isNepali = AksharAppLanguagePolicy.resolveActiveLanguage(
        storedTag = storedSettingsLanguage,
        systemLanguage = Locale.getDefault().language,
    ) == AksharAppLanguage.NEPALI

    var timeTick by remember { mutableIntStateOf(0) }
    LaunchedEffect(themeMode, sunriseTime, sunsetTime, timeTick) {
        if (themeMode != ThemeMode.FOLLOW_TIME) return@LaunchedEffect
        val delayMs = millisUntilNextBoundary(
            now = LocalTime.now(),
            sunrise = sunriseTime.javaLocalTime,
            sunset = sunsetTime.javaLocalTime,
        ) ?: return@LaunchedEffect
        delay(delayMs + THEME_BOUNDARY_MARGIN_MS)
        timeTick++
    }
    val useNightNow = remember(themeMode, isSystemDark, sunriseTime, sunsetTime, timeTick) {
        shouldUseNightTheme(
            mode = themeMode,
            isSystemNight = isSystemDark,
            now = LocalTime.now(),
            sunrise = sunriseTime.javaLocalTime,
            sunset = sunsetTime.javaLocalTime,
        )
    }

    var pendingPhotoUriString by rememberSaveable { mutableStateOf<String?>(null) }
    val pendingPhotoUri = remember(pendingPhotoUriString) {
        pendingPhotoUriString?.let { runCatching { Uri.parse(it) }.getOrNull() }
    }
    val photoBaseName = stringRes(R.string.akshar__theme__photo_default_name)
    val unreadableErrorText = stringRes(R.string.akshar__theme__photo_error_unreadable)
    val tooLargeErrorText = stringRes(R.string.akshar__theme__photo_error_too_large)

    if (pendingPhotoUri != null) {
        val suggestedName = remember(families, isNepali, photoBaseName) {
            val existing = families.mapTo(hashSetOf()) { it.displayName(isNepali) }
            suggestDefaultPhotoThemeName(photoBaseName, existing)
        }
        PhotoThemeCreateScreen(
            photoUri = pendingPhotoUri,
            defaultName = suggestedName,
            useNightNow = useNightNow,
            onSaved = { savedIds ->
                pendingPhotoUriString = null
                scope.launch {
                    prefs.theme.dayThemeId.set(savedIds.dayId)
                    prefs.theme.nightThemeId.set(savedIds.nightId)
                }
            },
            onDecodeError = { error ->
                pendingPhotoUriString = null
                val message = when (error) {
                    PhotoValidationError.TOO_LARGE -> tooLargeErrorText
                    PhotoValidationError.UNREADABLE -> unreadableErrorText
                }
                scope.launch {
                    context.showLongToast(message)
                }
            },
            onCancel = {
                pendingPhotoUriString = null
            },
        )
        return
    }

    ThemeGridScreen(
        indexedThemeExtensions = indexedThemeExtensions,
        families = families,
        themeMode = themeMode,
        useNightNow = useNightNow,
        isNepali = isNepali,
        onPhotoPicked = { uri ->
            pendingPhotoUriString = uri.toString()
        },
    )
}

@Composable
private fun ThemeGridScreen(
    indexedThemeExtensions: List<ThemeExtension>,
    families: List<ThemeFamily>,
    themeMode: ThemeMode,
    useNightNow: Boolean,
    isNepali: Boolean,
    onPhotoPicked: (Uri) -> Unit,
) = FlorisScreen {
    title = stringRes(R.string.settings__theme__title)
    previewFieldVisible = true
    scrollable = false

    val prefs by FlorisPreferenceStore
    val context = LocalContext.current
    val themeManager by context.themeManager()
    val extensionManager by context.extensionManager()
    val scope = rememberCoroutineScope()

    val dayThemeId by prefs.theme.dayThemeId.collectAsState()
    val nightThemeId by prefs.theme.nightThemeId.collectAsState()
    val accentColor by prefs.theme.accentColor.collectAsState()
    val activeThemeInfo by themeManager.activeThemeInfo.collectAsState()

    val extensionsById = remember(indexedThemeExtensions) {
        indexedThemeExtensions.associateBy { it.meta.id }
    }
    val selectedFamily = remember(families, dayThemeId, nightThemeId) {
        findSelectedThemeFamily(families, dayThemeId, nightThemeId)
    }

    var showDayNightDialog by rememberSaveable { mutableStateOf(false) }
    var optionsFamilyId by rememberSaveable { mutableStateOf<String?>(null) }
    var renameFamilyId by rememberSaveable { mutableStateOf<String?>(null) }
    var deleteFamilyId by rememberSaveable { mutableStateOf<String?>(null) }

    val optionsFamily = remember(families, optionsFamilyId) {
        optionsFamilyId?.let { id -> families.firstOrNull { it.id == id } }
    }
    val renameFamily = remember(families, renameFamilyId) {
        renameFamilyId?.let { id -> families.firstOrNull { it.id == id } }
    }
    val deleteFamily = remember(families, deleteFamilyId) {
        deleteFamilyId?.let { id -> families.firstOrNull { it.id == id } }
    }

    val unreadableErrorText = stringRes(R.string.akshar__theme__photo_error_unreadable)
    val renameFailedText = stringRes(R.string.akshar__theme__rename_failed)
    val deleteFailedText = stringRes(R.string.akshar__theme__delete_failed)
    val renameLabel = stringRes(R.string.akshar__theme__rename)
    val deleteLabel = stringRes(R.string.action__delete)

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) {
            onPhotoPicked(uri)
        }
    }

    actions {
        FlorisIconButton(
            onClick = { showDayNightDialog = true },
            icon = if (useNightNow) Icons.Default.DarkMode else Icons.Default.LightMode,
            contentDescription = stringRes(R.string.akshar__theme__day_night_title),
        )
    }

    content {
        val gridState = rememberLazyGridState()
        val previewCache = rememberThemePreviewCache()

        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            state = gridState,
            modifier = Modifier
                .fillMaxSize()
                .florisScrollbar(state = gridState),
            contentPadding = PaddingValues(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "create_photo_theme") {
                YourPhotoTile(
                    title = stringRes(R.string.akshar__theme__your_photo),
                    onClick = {
                        runCatching {
                            photoPickerLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                            )
                        }.onFailure {
                            scope.launch {
                                context.showLongToast(unreadableErrorText)
                            }
                        }
                    },
                )
            }

            items(
                items = families,
                key = { it.id },
            ) { family ->
                val activeCompId = family.activeComponentId(useNight = useNightNow)
                val extension = extensionsById[activeCompId.extensionId]
                val config = remember(extension, activeCompId) {
                    extension?.themes?.firstOrNull { it.id == activeCompId.componentId }
                }
                if (extension != null && config != null) {
                    val previewData = rememberLazyThemePreview(
                        extension = extension,
                        config = config,
                        activeThemeInfo = activeThemeInfo,
                        cache = previewCache,
                    )
                    val displayName = family.displayName(isNepali = isNepali)
                    val optionsCd = stringRes(R.string.akshar__theme__options_cd, "name" to displayName)

                    ThemeFamilyTile(
                        title = displayName,
                        config = config,
                        previewData = previewData,
                        dynamicAccentColor = accentColor,
                        selected = selectedFamily?.id == family.id,
                        previewHeight = THEME_TILE_PREVIEW_HEIGHT_DP.dp,
                        onClick = {
                            scope.launch {
                                prefs.theme.dayThemeId.set(family.dayId)
                                prefs.theme.nightThemeId.set(family.nightId)
                            }
                        },
                        onLongClick = if (family.isDeletable) {
                            { optionsFamilyId = family.id }
                        } else {
                            null
                        },
                        optionsContentDescription = if (family.isDeletable) optionsCd else null,
                        renameActionLabel = if (family.isDeletable) renameLabel else null,
                        deleteActionLabel = if (family.isDeletable) deleteLabel else null,
                        onRenameAction = if (family.isDeletable) {
                            { renameFamilyId = family.id }
                        } else {
                            null
                        },
                        onDeleteAction = if (family.isDeletable) {
                            { deleteFamilyId = family.id }
                        } else {
                            null
                        },
                    )
                }
            }
        }

        if (showDayNightDialog) {
            ThemeDayNightDialog(
                selectedMode = themeMode,
                onSelectMode = { mode ->
                    scope.launch {
                        prefs.theme.mode.set(mode)
                    }
                },
                onDismiss = { showDayNightDialog = false },
            )
        }

        if (optionsFamily != null) {
            UserThemeOptionsDialog(
                title = optionsFamily.displayName(isNepali = isNepali),
                onRename = {
                    optionsFamilyId = null
                    renameFamilyId = optionsFamily.id
                },
                onDelete = {
                    optionsFamilyId = null
                    deleteFamilyId = optionsFamily.id
                },
                onDismiss = { optionsFamilyId = null },
            )
        }

        if (renameFamily != null) {
            RenameThemeDialog(
                initialName = renameFamily.displayName(isNepali = isNepali),
                onConfirm = { newName ->
                    val ext = extensionsById[renameFamily.extensionId]
                    renameFamilyId = null
                    if (ext != null) {
                        scope.launch {
                            renameUserThemeFamily(
                                context = context,
                                extensionManager = extensionManager,
                                extension = ext,
                                family = renameFamily,
                                newName = newName,
                            ).onFailure {
                                context.showLongToast(renameFailedText)
                            }
                        }
                    }
                },
                onDismiss = { renameFamilyId = null },
            )
        }

        if (deleteFamily != null) {
            FlorisConfirmDeleteDialog(
                what = deleteFamily.displayName(isNepali = isNepali),
                onConfirm = {
                    val ext = extensionsById[deleteFamily.extensionId]
                    deleteFamilyId = null
                    if (ext != null) {
                        scope.launch {
                            deleteUserThemeFamily(
                                context = context,
                                extensionManager = extensionManager,
                                extension = ext,
                                family = deleteFamily,
                            ).fold(
                                onSuccess = { deletedIds ->
                                    val curDay = prefs.theme.dayThemeId.get()
                                    val curNight = prefs.theme.nightThemeId.get()
                                    if (shouldFallbackToDefaultAfterDelete(curDay, curNight, deletedIds)) {
                                        prefs.theme.dayThemeId.reset()
                                        prefs.theme.nightThemeId.reset()
                                    }
                                },
                                onFailure = {
                                    context.showLongToast(deleteFailedText)
                                },
                            )
                        }
                    }
                },
                onDismiss = { deleteFamilyId = null },
            )
        }
    }
}

@Composable
private fun YourPhotoTile(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colorScheme = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        shape = MaterialTheme.shapes.medium,
        color = colorScheme.surfaceContainerLow,
        modifier = modifier.semantics(mergeDescendants = true) {
            role = Role.Button
            contentDescription = title
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(THEME_TILE_PREVIEW_HEIGHT_DP.dp)
                    .clip(MaterialTheme.shapes.small)
                    .background(colorScheme.secondaryContainer.copy(alpha = 0.65f)),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = null,
                        tint = colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(26.dp),
                    )
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 32.dp)
                    .padding(horizontal = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = title,
                    color = colorScheme.onSurface,
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun ThemeDayNightDialog(
    selectedMode: ThemeMode,
    onSelectMode: (ThemeMode) -> Unit,
    onDismiss: () -> Unit,
) {
    val reducedMotion = LocalReducedMotion.current
    val options = listOf(
        Triple(ThemeMode.FOLLOW_SYSTEM, R.string.enum__theme_mode__follow_system, Icons.Default.PhoneAndroid),
        Triple(ThemeMode.FOLLOW_TIME, R.string.enum__theme_mode__follow_time, Icons.Default.Schedule),
        Triple(ThemeMode.ALWAYS_DAY, R.string.enum__theme_mode__always_day, Icons.Default.LightMode),
        Triple(ThemeMode.ALWAYS_NIGHT, R.string.enum__theme_mode__always_night, Icons.Default.DarkMode),
    )
    JetPrefAlertDialog(
        title = stringRes(R.string.akshar__theme__day_night_title),
        confirmLabel = stringRes(R.string.action__done),
        onConfirm = onDismiss,
        onDismiss = onDismiss,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .selectableGroup(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for ((mode, labelRes, icon) in options) {
                    val isSelected = mode == selectedMode
                    AksharExpressiveSelectableCard(
                        selected = isSelected,
                        onClick = { onSelectMode(mode) },
                        unselectedRadius = 14.dp,
                        selectedRadius = 22.dp,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Icon(
                                imageVector = icon,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp),
                            )
                            Text(
                                text = stringRes(labelRes),
                                style = if (isSelected) {
                                    MaterialTheme.typography.titleSmallEmphasized
                                } else {
                                    MaterialTheme.typography.bodyLarge
                                },
                                modifier = Modifier.weight(1f),
                            )
                            if (isSelected) {
                                Icon(
                                    imageVector = Icons.Default.Check,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }
            }
            AnimatedVisibility(
                visible = selectedMode == ThemeMode.FOLLOW_TIME,
                enter = fadeIn(AksharMotionSpecs.fastEffects(reducedMotion)) +
                    expandVertically(AksharMotionSpecs.defaultSpatial(reducedMotion)),
                exit = fadeOut(AksharMotionSpecs.fastEffects(reducedMotion)) +
                    shrinkVertically(AksharMotionSpecs.defaultSpatial(reducedMotion)),
            ) {
                AksharTonalSectionCard(
                    shape = RoundedCornerShape(20.dp),
                ) {
                    PreferenceLayout(FlorisPreferenceStore, iconSpaceReserved = false) {
                        LocalTimePickerPreference(
                            pref = prefs.theme.sunriseTime,
                            title = stringRes(R.string.pref__theme__sunrise_time__label),
                            icon = Icons.Default.WbTwilight,
                        )
                        LocalTimePickerPreference(
                            pref = prefs.theme.sunsetTime,
                            title = stringRes(R.string.pref__theme__sunset_time__label),
                            icon = Icons.Default.Brightness2,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun UserThemeOptionsDialog(
    title: String,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    JetPrefAlertDialog(
        title = title,
        dismissLabel = stringRes(R.string.action__cancel),
        onDismiss = onDismiss,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
    ) {
        AksharTonalSectionCard(
            shape = RoundedCornerShape(20.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(role = Role.Button, onClick = onRename)
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Icon(
                    imageVector = Icons.Default.Edit,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = stringRes(R.string.akshar__theme__rename),
                    style = MaterialTheme.typography.bodyLargeEmphasized,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(role = Role.Button, onClick = onDelete)
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Icon(
                    imageVector = Icons.Default.Delete,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                )
                Text(
                    text = stringRes(R.string.action__delete),
                    style = MaterialTheme.typography.bodyLargeEmphasized,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

@Composable
private fun RenameThemeDialog(
    initialName: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by rememberSaveable(initialName) { mutableStateOf(initialName) }
    JetPrefAlertDialog(
        title = stringRes(R.string.akshar__theme__rename),
        confirmLabel = stringRes(R.string.action__save),
        onConfirm = {
            val trimmed = name.trim()
            if (trimmed.isNotEmpty()) {
                onConfirm(trimmed)
            }
        },
        dismissLabel = stringRes(R.string.action__cancel),
        onDismiss = onDismiss,
    ) {
        JetPrefTextField(
            modifier = Modifier.fillMaxWidth(),
            value = name,
            onValueChange = { name = it },
            singleLine = true,
        )
    }
}
