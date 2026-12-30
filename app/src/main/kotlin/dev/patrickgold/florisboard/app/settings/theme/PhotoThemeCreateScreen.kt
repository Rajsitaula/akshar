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

package dev.patrickgold.florisboard.app.settings.theme

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import dev.patrickgold.florisboard.R
import dev.patrickgold.florisboard.extensionManager
import dev.patrickgold.florisboard.ime.theme.DEFAULT_PHOTO_DIM
import dev.patrickgold.florisboard.ime.theme.FlorisImeThemeBaseStyle
import dev.patrickgold.florisboard.ime.theme.MAX_PHOTO_DIM
import dev.patrickgold.florisboard.ime.theme.MAX_PHOTO_ZOOM
import dev.patrickgold.florisboard.ime.theme.MIN_PHOTO_ZOOM
import dev.patrickgold.florisboard.ime.theme.PHOTO_THEME_ASPECT_RATIO
import dev.patrickgold.florisboard.ime.theme.PHOTO_THEME_DEFAULT_ACCENT_RGB
import dev.patrickgold.florisboard.ime.theme.PHOTO_THEME_IMAGE_REL_PATH
import dev.patrickgold.florisboard.ime.theme.PhotoDecodeResult
import dev.patrickgold.florisboard.ime.theme.PhotoSampleGrid
import dev.patrickgold.florisboard.ime.theme.PhotoThemePalette
import dev.patrickgold.florisboard.ime.theme.PhotoThemeSavedIds
import dev.patrickgold.florisboard.ime.theme.PhotoTransform
import dev.patrickgold.florisboard.ime.theme.PhotoValidationError
import dev.patrickgold.florisboard.ime.theme.buildPhotoThemePalette
import dev.patrickgold.florisboard.ime.theme.buildPhotoThemeStylesheetJson
import dev.patrickgold.florisboard.ime.theme.clampPhotoTransform
import dev.patrickgold.florisboard.ime.theme.computePhotoCropRect
import dev.patrickgold.florisboard.ime.theme.decodePhotoForEditor
import dev.patrickgold.florisboard.ime.theme.sampleCroppedLuminanceRange
import dev.patrickgold.florisboard.ime.theme.savePhotoThemeExtension
import dev.patrickgold.florisboard.lib.compose.FlorisScreen
import dev.patrickgold.jetpref.material.ui.JetPrefTextField
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.florisboard.lib.android.showLongToast
import org.florisboard.lib.color.MaterialYouFlags
import org.florisboard.lib.compose.AksharContainedLoadingIndicator
import org.florisboard.lib.compose.AksharLoadingIndicator
import org.florisboard.lib.compose.AksharTonalSectionCard
import org.florisboard.lib.compose.FlorisIconButton
import org.florisboard.lib.compose.autoMirrorForRtl
import org.florisboard.lib.compose.stringRes
import org.florisboard.lib.snygg.SnyggStylesheet
import kotlin.math.roundToInt

private data class PhotoPreviewInput(
    val imageWidth: Int,
    val imageHeight: Int,
    val grid: PhotoSampleGrid,
    val accentSeedRgb: Int,
    val useNightNow: Boolean,
    val dim: Float,
    val zoom: Float,
    val offsetX: Float,
    val offsetY: Float,
    val viewportWidth: Float,
    val viewportHeight: Float,
)

/**
 * Simple photo theme creator: drag and pinch the picked photo inside a live keyboard preview,
 * adjust the Dim slider, enter a name, and save.
 */
@Composable
internal fun PhotoThemeCreateScreen(
    photoUri: Uri,
    defaultName: String,
    useNightNow: Boolean,
    onSaved: (PhotoThemeSavedIds) -> Unit,
    onDecodeError: (PhotoValidationError) -> Unit,
    onCancel: () -> Unit,
) = FlorisScreen {
    title = stringRes(R.string.akshar__theme__your_photo)
    previewFieldVisible = false

    val context = LocalContext.current
    val extensionManager by context.extensionManager()
    val scope = rememberCoroutineScope()
    val saveErrorText = stringRes(R.string.akshar__theme__photo_error_save_failed)

    var decodedBitmap by remember(photoUri) { mutableStateOf<Bitmap?>(null) }
    var sampleGrid by remember(photoUri) { mutableStateOf<PhotoSampleGrid?>(null) }
    var accentSeedRgb by remember(photoUri) { mutableIntStateOf(PHOTO_THEME_DEFAULT_ACCENT_RGB) }
    var isLoading by remember(photoUri) { mutableStateOf(true) }
    var isSaving by remember { mutableStateOf(false) }

    var zoom by rememberSaveable(photoUri.toString()) { mutableFloatStateOf(MIN_PHOTO_ZOOM) }
    var offsetX by rememberSaveable(photoUri.toString()) { mutableFloatStateOf(0f) }
    var offsetY by rememberSaveable(photoUri.toString()) { mutableFloatStateOf(0f) }
    var dim by rememberSaveable(photoUri.toString()) { mutableFloatStateOf(DEFAULT_PHOTO_DIM) }
    var themeName by rememberSaveable(photoUri.toString()) { mutableStateOf(defaultName) }
    var viewportSize by remember { mutableStateOf(IntSize.Zero) }
    var appliedPalette by remember(photoUri) { mutableStateOf<PhotoThemePalette?>(null) }
    var previewStylesheet by remember(photoUri) { mutableStateOf<SnyggStylesheet?>(null) }

    LaunchedEffect(photoUri) {
        isLoading = true
        when (val result = decodePhotoForEditor(context, photoUri)) {
            is PhotoDecodeResult.Success -> {
                val vpW = if (viewportSize.width > 0) {
                    viewportSize.width.toFloat()
                } else {
                    PHOTO_THEME_ASPECT_RATIO * 100f
                }
                val vpH = if (viewportSize.height > 0) {
                    viewportSize.height.toFloat()
                } else {
                    100f
                }
                val (initialPalette, initialSheet) = withContext(Dispatchers.Default) {
                    val cropRect = computePhotoCropRect(
                        imageWidth = result.bitmap.width,
                        imageHeight = result.bitmap.height,
                        viewportWidth = vpW,
                        viewportHeight = vpH,
                        transform = PhotoTransform(zoom = zoom, offsetX = offsetX, offsetY = offsetY),
                    )
                    val range = sampleCroppedLuminanceRange(
                        grid = result.sampleGrid,
                        imageWidth = result.bitmap.width,
                        imageHeight = result.bitmap.height,
                        cropRect = cropRect,
                        dim = dim,
                    )
                    val palette = buildPhotoThemePalette(
                        seedRgb = result.accentSeedRgb,
                        isNight = useNightNow,
                        luminanceRange = range,
                    )
                    val json = buildPhotoThemeStylesheetJson(PHOTO_THEME_IMAGE_REL_PATH, palette)
                    val sheet = SnyggStylesheet.fromJson(json).getOrNull() ?: FlorisImeThemeBaseStyle
                    palette to sheet
                }
                decodedBitmap = result.bitmap
                sampleGrid = result.sampleGrid
                accentSeedRgb = result.accentSeedRgb
                appliedPalette = initialPalette
                previewStylesheet = initialSheet
                isLoading = false
            }
            is PhotoDecodeResult.Failure -> {
                isLoading = false
                onDecodeError(result.error)
            }
        }
    }

    LaunchedEffect(decodedBitmap, viewportSize) {
        val bitmap = decodedBitmap ?: return@LaunchedEffect
        if (viewportSize.width <= 0 || viewportSize.height <= 0) return@LaunchedEffect
        val clamped = clampPhotoTransform(
            imageWidth = bitmap.width,
            imageHeight = bitmap.height,
            viewportWidth = viewportSize.width.toFloat(),
            viewportHeight = viewportSize.height.toFloat(),
            zoom = zoom,
            offsetX = offsetX,
            offsetY = offsetY,
        )
        zoom = clamped.zoom
        offsetX = clamped.offsetX
        offsetY = clamped.offsetY
    }

    LaunchedEffect(photoUri, useNightNow) {
        snapshotFlow {
            val bitmap = decodedBitmap ?: return@snapshotFlow null
            val grid = sampleGrid ?: return@snapshotFlow null
            val vpW = if (viewportSize.width > 0) {
                viewportSize.width.toFloat()
            } else {
                PHOTO_THEME_ASPECT_RATIO * 100f
            }
            val vpH = if (viewportSize.height > 0) {
                viewportSize.height.toFloat()
            } else {
                100f
            }
            PhotoPreviewInput(
                imageWidth = bitmap.width,
                imageHeight = bitmap.height,
                grid = grid,
                accentSeedRgb = accentSeedRgb,
                useNightNow = useNightNow,
                dim = dim,
                zoom = zoom,
                offsetX = offsetX,
                offsetY = offsetY,
                viewportWidth = vpW,
                viewportHeight = vpH,
            )
        }
            .conflate()
            .collect { input ->
                if (input == null) return@collect
                val nextPalette = withContext(Dispatchers.Default) {
                    val cropRect = computePhotoCropRect(
                        imageWidth = input.imageWidth,
                        imageHeight = input.imageHeight,
                        viewportWidth = input.viewportWidth,
                        viewportHeight = input.viewportHeight,
                        transform = PhotoTransform(
                            zoom = input.zoom,
                            offsetX = input.offsetX,
                            offsetY = input.offsetY,
                        ),
                    )
                    val range = sampleCroppedLuminanceRange(
                        grid = input.grid,
                        imageWidth = input.imageWidth,
                        imageHeight = input.imageHeight,
                        cropRect = cropRect,
                        dim = input.dim,
                    )
                    buildPhotoThemePalette(
                        seedRgb = input.accentSeedRgb,
                        isNight = input.useNightNow,
                        luminanceRange = range,
                    )
                }
                if (nextPalette != appliedPalette) {
                    val parsed = withContext(Dispatchers.Default) {
                        val json = buildPhotoThemeStylesheetJson(PHOTO_THEME_IMAGE_REL_PATH, nextPalette)
                        SnyggStylesheet.fromJson(json).getOrNull()
                    }
                    if (parsed != null) {
                        appliedPalette = nextPalette
                        previewStylesheet = parsed
                    }
                }
            }
    }

    fun handleBack() {
        if (!isSaving) {
            onCancel()
        }
    }

    navigationIcon {
        FlorisIconButton(
            onClick = { handleBack() },
            enabled = !isSaving,
            modifier = Modifier.autoMirrorForRtl(),
            icon = Icons.AutoMirrored.Filled.ArrowBack,
            contentDescription = stringRes(R.string.akshar__a11y__navigate_back),
        )
    }

    content {
        BackHandler {
            handleBack()
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            val bitmap = decodedBitmap
            val imageBitmap = remember(bitmap) { bitmap?.asImageBitmap() }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(PHOTO_THEME_ASPECT_RATIO)
                    .clip(MaterialTheme.shapes.small)
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                    .onSizeChanged { newSize ->
                        viewportSize = newSize
                    }
                    .then(
                        if (bitmap != null && !isSaving) {
                            Modifier.pointerInput(bitmap.width, bitmap.height, viewportSize) {
                                detectTransformGestures { _, pan, gestureZoom, _ ->
                                    if (viewportSize.width <= 0 || viewportSize.height <= 0) {
                                        return@detectTransformGestures
                                    }
                                    val nextZoom = (zoom * gestureZoom).coerceIn(MIN_PHOTO_ZOOM, MAX_PHOTO_ZOOM)
                                    val factor = if (zoom > 0f) nextZoom / zoom else 1f
                                    val clamped = clampPhotoTransform(
                                        imageWidth = bitmap.width,
                                        imageHeight = bitmap.height,
                                        viewportWidth = viewportSize.width.toFloat(),
                                        viewportHeight = viewportSize.height.toFloat(),
                                        zoom = nextZoom,
                                        offsetX = offsetX * factor + pan.x,
                                        offsetY = offsetY * factor + pan.y,
                                    )
                                    zoom = clamped.zoom
                                    offsetX = clamped.offsetX
                                    offsetY = clamped.offsetY
                                }
                            }
                        } else {
                            Modifier
                        }
                    ),
                contentAlignment = Alignment.Center,
            ) {
                if (isLoading || imageBitmap == null) {
                    AksharContainedLoadingIndicator()
                } else {
                    Image(
                        bitmap = imageBitmap,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                scaleX = zoom
                                scaleY = zoom
                                translationX = offsetX
                                translationY = offsetY
                            },
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = dim)),
                    )
                    KeyboardThemeMiniPreview(
                        stylesheet = previewStylesheet ?: FlorisImeThemeBaseStyle,
                        materialYouFlags = MaterialYouFlags(),
                        dynamicAccentColor = Color.Unspecified,
                        isNightTheme = useNightNow,
                        showWindowBackground = false,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }

            Text(
                text = stringRes(R.string.akshar__theme__photo_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            val dimLabel = stringRes(R.string.akshar__theme__dim)
            val dimPercentLabel = stringRes(
                R.string.unit__percent__symbol,
                "v" to (dim * 100f).roundToInt(),
            )
            AksharTonalSectionCard {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = dimLabel,
                                style = MaterialTheme.typography.titleSmallEmphasized,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.secondaryContainer,
                                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                            ) {
                                Text(
                                    text = dimPercentLabel,
                                    style = MaterialTheme.typography.labelLargeEmphasized,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                )
                            }
                        }
                        Slider(
                            value = dim,
                            onValueChange = { dim = it.coerceIn(0f, MAX_PHOTO_DIM) },
                            valueRange = 0f..MAX_PHOTO_DIM,
                            enabled = !isLoading && !isSaving,
                            modifier = Modifier.semantics {
                                contentDescription = dimLabel
                                stateDescription = dimPercentLabel
                            },
                        )
                    }

                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = stringRes(R.string.akshar__theme__photo_name_label),
                            style = MaterialTheme.typography.titleSmallEmphasized,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        JetPrefTextField(
                            modifier = Modifier.fillMaxWidth(),
                            value = themeName,
                            onValueChange = { themeName = it },
                            singleLine = true,
                            enabled = !isSaving,
                        )
                    }
                }
            }

            Button(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp),
                shape = CircleShape,
                enabled = bitmap != null && !isLoading && !isSaving && themeName.trim().isNotEmpty(),
                onClick = {
                    val srcBitmap = bitmap ?: return@Button
                    val cleanName = themeName.trim()
                    if (cleanName.isEmpty()) return@Button
                    val vpW = if (viewportSize.width > 0) {
                        viewportSize.width.toFloat()
                    } else {
                        PHOTO_THEME_ASPECT_RATIO * 100f
                    }
                    val vpH = if (viewportSize.height > 0) {
                        viewportSize.height.toFloat()
                    } else {
                        100f
                    }
                    val cropRect = computePhotoCropRect(
                        imageWidth = srcBitmap.width,
                        imageHeight = srcBitmap.height,
                        viewportWidth = vpW,
                        viewportHeight = vpH,
                        transform = PhotoTransform(zoom = zoom, offsetX = offsetX, offsetY = offsetY),
                    )
                    isSaving = true
                    scope.launch {
                        savePhotoThemeExtension(
                            context = context,
                            extensionManager = extensionManager,
                            source = srcBitmap,
                            cropRect = cropRect,
                            dim = dim,
                            themeName = cleanName,
                            accentSeedRgb = accentSeedRgb,
                            sampleGrid = sampleGrid,
                        ).fold(
                            onSuccess = { savedIds ->
                                isSaving = false
                                onSaved(savedIds)
                            },
                            onFailure = {
                                isSaving = false
                                context.showLongToast(saveErrorText)
                            },
                        )
                    }
                },
            ) {
                if (isSaving) {
                    AksharLoadingIndicator(
                        modifier = Modifier.size(18.dp),
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                }
                Text(
                    text = stringRes(R.string.action__save),
                    style = MaterialTheme.typography.labelLargeEmphasized,
                )
            }
        }
    }
}
