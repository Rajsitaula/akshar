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

package dev.patrickgold.florisboard.ime.theme

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.net.Uri
import android.provider.OpenableColumns
import androidx.exifinterface.media.ExifInterface
import dev.patrickgold.florisboard.lib.ext.ExtensionComponentName
import dev.patrickgold.florisboard.lib.ext.ExtensionMaintainer
import dev.patrickgold.florisboard.lib.ext.ExtensionManager
import dev.patrickgold.florisboard.lib.ext.ExtensionMeta
import dev.patrickgold.florisboard.lib.io.ZipUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.florisboard.lib.kotlin.io.subDir
import org.florisboard.lib.kotlin.io.subFile
import java.io.FileOutputStream
import java.security.SecureRandom
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToInt

private const val PHOTO_JPEG_QUALITY = 88

sealed interface PhotoDecodeResult {
    data class Success(
        val bitmap: Bitmap,
        val accentSeedRgb: Int,
        val sampleGrid: PhotoSampleGrid,
    ) : PhotoDecodeResult

    data class Failure(
        val error: PhotoValidationError,
    ) : PhotoDecodeResult
}

data class PhotoThemeSavedIds(
    val dayId: ExtensionComponentName,
    val nightId: ExtensionComponentName,
)

/**
 * Decodes a user-picked photo off the main thread with bounded sampling, honours EXIF orientation,
 * rejects unreadable or huge files, and never logs photo URIs or file paths.
 */
suspend fun decodePhotoForEditor(
    context: Context,
    uri: Uri,
): PhotoDecodeResult = withContext(Dispatchers.IO) {
    val resolver = context.contentResolver ?: return@withContext PhotoDecodeResult.Failure(
        PhotoValidationError.UNREADABLE,
    )
    try {
        val fileSize = queryUriSizeBytes(context, uri)
        if (fileSize != null) {
            if (fileSize == 0L) return@withContext PhotoDecodeResult.Failure(PhotoValidationError.UNREADABLE)
            if (fileSize > MAX_PHOTO_FILE_BYTES) {
                return@withContext PhotoDecodeResult.Failure(PhotoValidationError.TOO_LARGE)
            }
        }

        val boundsOptions = BitmapFactory.Options().apply {
            inJustDecodeBounds = true
        }
        val boundsDecoded = resolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, boundsOptions)
            true
        } ?: false
        if (!boundsDecoded) {
            return@withContext PhotoDecodeResult.Failure(PhotoValidationError.UNREADABLE)
        }

        val validationError = validatePhotoDimensions(
            width = boundsOptions.outWidth,
            height = boundsOptions.outHeight,
            fileSizeBytes = fileSize,
        )
        if (validationError != null) {
            return@withContext PhotoDecodeResult.Failure(validationError)
        }

        val exifOrientation = runCatching {
            resolver.openInputStream(uri)?.use { stream ->
                ExifInterface(stream).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL,
                )
            }
        }.getOrNull() ?: ExifInterface.ORIENTATION_NORMAL

        val sampleSize = computePhotoSampleSize(
            srcWidth = boundsOptions.outWidth,
            srcHeight = boundsOptions.outHeight,
            maxDimension = MAX_PHOTO_DECODE_DIMENSION,
        )
        val decodeOptions = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val rawBitmap = resolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, decodeOptions)
        } ?: return@withContext PhotoDecodeResult.Failure(PhotoValidationError.UNREADABLE)

        val orientedBitmap = applyExifTransform(rawBitmap, exifTransformForOrientation(exifOrientation))
        val sampleGrid = buildPhotoSampleGrid(orientedBitmap)
        val accentSeed = extractAccentColorRgb(sampleGrid.pixels)
        PhotoDecodeResult.Success(
            bitmap = orientedBitmap,
            accentSeedRgb = accentSeed,
            sampleGrid = sampleGrid,
        )
    } catch (ce: CancellationException) {
        throw ce
    } catch (_: OutOfMemoryError) {
        PhotoDecodeResult.Failure(PhotoValidationError.TOO_LARGE)
    } catch (_: Throwable) {
        PhotoDecodeResult.Failure(PhotoValidationError.UNREADABLE)
    }
}

private fun queryUriSizeBytes(context: Context, uri: Uri): Long? {
    val resolver = context.contentResolver ?: return null
    val queried = runCatching {
        resolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            val index = cursor.getColumnIndex(OpenableColumns.SIZE)
            if (index >= 0 && cursor.moveToFirst() && !cursor.isNull(index)) {
                cursor.getLong(index)
            } else {
                null
            }
        }
    }.getOrNull()
    if (queried != null && queried >= 0L) return queried

    return runCatching {
        resolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
            val len = afd.length
            if (len >= 0L) len else null
        }
    }.getOrNull()
}

private fun applyExifTransform(source: Bitmap, transform: ExifTransform): Bitmap {
    if (transform.isIdentity) return source
    val matrix = Matrix()
    if (transform.rotationDegrees != 0) {
        matrix.postRotate(transform.rotationDegrees.toFloat())
    }
    if (transform.flipHorizontal) {
        matrix.postScale(-1f, 1f)
    }
    val rotated = Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
    if (rotated !== source) {
        source.recycle()
    }
    return rotated
}

internal fun buildPhotoSampleGrid(bitmap: Bitmap): PhotoSampleGrid {
    val width = bitmap.width.coerceAtLeast(1)
    val height = bitmap.height.coerceAtLeast(1)
    val gridW = width.coerceAtMost(PHOTO_LUMINANCE_GRID_MAX_DIM)
    val gridH = height.coerceAtMost(PHOTO_LUMINANCE_GRID_MAX_DIM)
    val scaled = if (gridW == width && gridH == height) {
        bitmap
    } else {
        Bitmap.createScaledBitmap(bitmap, gridW, gridH, true)
    }
    val pixels = IntArray(gridW * gridH)
    try {
        scaled.getPixels(pixels, 0, gridW, 0, 0, gridW, gridH)
    } finally {
        if (scaled !== bitmap) {
            scaled.recycle()
        }
    }
    return PhotoSampleGrid(width = gridW, height = gridH, pixels = pixels)
}

/**
 * Renders the cropped region of [source] at most [PHOTO_THEME_OUTPUT_WIDTH] pixels wide with the
 * requested [dim] black scrim baked into the pixels.
 */
internal fun renderCroppedDimmedBitmap(
    source: Bitmap,
    cropRect: PhotoCropRect,
    dim: Float,
): Bitmap {
    val (outW, outH) = computePhotoOutputSize(
        cropWidth = cropRect.width,
        cropHeight = cropRect.height,
        maxWidth = PHOTO_THEME_OUTPUT_WIDTH,
    )
    val output = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(output)
    val srcRect = Rect(cropRect.left, cropRect.top, cropRect.right, cropRect.bottom)
    val dstRect = Rect(0, 0, outW, outH)
    val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
    canvas.drawBitmap(source, srcRect, dstRect, paint)
    val dimAlpha = (dim.coerceIn(0f, MAX_PHOTO_DIM) * 255f).roundToInt()
    if (dimAlpha > 0) {
        canvas.drawColor(Color.argb(dimAlpha, 0, 0, 0))
    }
    return output
}

/**
 * Re-encodes the cropped/dimmed photo (dropping all original EXIF metadata), generates paired
 * day and night stylesheets, saves the extension via [ExtensionManager.import], and refreshes the
 * extension index off the main thread.
 */
suspend fun savePhotoThemeExtension(
    context: Context,
    extensionManager: ExtensionManager,
    source: Bitmap,
    cropRect: PhotoCropRect,
    dim: Float,
    themeName: String,
    accentSeedRgb: Int,
    sampleGrid: PhotoSampleGrid? = null,
): Result<PhotoThemeSavedIds> = withContext(Dispatchers.IO) {
    runCatching {
        val cleanName = themeName.trim()
        require(cleanName.isNotEmpty()) { "Theme name cannot be blank" }

        val extId = createPhotoThemeExtensionId(randomHexBytes(6))
        val stagingDir = context.cacheDir
            .subDir("photo_theme_staging")
            .subDir(UUID.randomUUID().toString())
        try {
            stagingDir.mkdirs()

            val grid = sampleGrid ?: buildPhotoSampleGrid(source)
            val luminanceRange = sampleCroppedLuminanceRange(
                grid = grid,
                imageWidth = source.width,
                imageHeight = source.height,
                cropRect = cropRect,
                dim = dim,
            )

            val croppedBitmap = renderCroppedDimmedBitmap(
                source = source,
                cropRect = cropRect,
                dim = dim,
            )
            try {
                val imageFile = stagingDir.subFile(PHOTO_THEME_IMAGE_REL_PATH)
                imageFile.parentFile?.mkdirs()
                FileOutputStream(imageFile).use { out ->
                    check(croppedBitmap.compress(Bitmap.CompressFormat.JPEG, PHOTO_JPEG_QUALITY, out)) {
                        "Failed to encode photo theme image"
                    }
                }
            } finally {
                croppedBitmap.recycle()
            }

            val dayPalette = buildPhotoThemePalette(
                seedRgb = accentSeedRgb,
                isNight = false,
                luminanceRange = luminanceRange,
            )
            val nightPalette = buildPhotoThemePalette(
                seedRgb = accentSeedRgb,
                isNight = true,
                luminanceRange = luminanceRange,
            )
            val daySheetJson = buildPhotoThemeStylesheetJson(PHOTO_THEME_IMAGE_REL_PATH, dayPalette)
            val nightSheetJson = buildPhotoThemeStylesheetJson(PHOTO_THEME_IMAGE_REL_PATH, nightPalette)

            val daySheetRelPath = ThemeExtensionComponent.defaultStylesheetPath(PHOTO_THEME_DAY_ID)
            val nightSheetRelPath = ThemeExtensionComponent.defaultStylesheetPath(PHOTO_THEME_NIGHT_ID)
            stagingDir.subFile(daySheetRelPath).apply {
                parentFile?.mkdirs()
                writeText(daySheetJson)
            }
            stagingDir.subFile(nightSheetRelPath).apply {
                parentFile?.mkdirs()
                writeText(nightSheetJson)
            }

            val dayComponent = ThemeExtensionComponentImpl(
                id = PHOTO_THEME_DAY_ID,
                label = "$cleanName (Day)",
                authors = listOf("Local"),
                isNightTheme = false,
                stylesheetPath = daySheetRelPath,
                counterpart = PHOTO_THEME_NIGHT_ID,
                name = cleanName,
                nameNe = null,
            )
            val nightComponent = ThemeExtensionComponentImpl(
                id = PHOTO_THEME_NIGHT_ID,
                label = "$cleanName (Night)",
                authors = listOf("Local"),
                isNightTheme = true,
                stylesheetPath = nightSheetRelPath,
                counterpart = PHOTO_THEME_DAY_ID,
                name = cleanName,
                nameNe = null,
            )
            val extension = ThemeExtension(
                meta = ExtensionMeta(
                    id = extId,
                    version = "1.0.0",
                    title = cleanName,
                    maintainers = listOf(ExtensionMaintainer(name = "Local")),
                    license = "(none specified)",
                ),
                dependencies = null,
                themes = listOf(dayComponent, nightComponent),
            ).apply {
                workingDir = stagingDir
            }

            extensionManager.import(extension)
            extensionManager.themes.refreshNow()

            PhotoThemeSavedIds(
                dayId = ExtensionComponentName(extId, PHOTO_THEME_DAY_ID),
                nightId = ExtensionComponentName(extId, PHOTO_THEME_NIGHT_ID),
            )
        } finally {
            stagingDir.deleteRecursively()
        }
    }.onFailure { if (it is CancellationException) throw it }
}

/**
 * Renames a user-owned [family] inside [extension] off the main thread and refreshes the index.
 */
suspend fun renameUserThemeFamily(
    context: Context,
    extensionManager: ExtensionManager,
    extension: ThemeExtension,
    family: ThemeFamily,
    newName: String,
): Result<Unit> = withContext(Dispatchers.IO) {
    runCatching {
        val cleanName = newName.trim()
        require(cleanName.isNotEmpty()) { "Theme name cannot be blank" }
        check(extensionManager.canDelete(extension)) { "Cannot rename bundled theme" }
        val sourceRef = checkNotNull(extension.sourceRef) { "Missing extension source" }

        val targetComponentIds = setOf(family.dayId.componentId, family.nightId.componentId)
        val isSingleFamilyExtension = extension.themes.all { it.id in targetComponentIds }
        val isPaired = family.dayId != family.nightId

        val updatedComponents = extension.themes.map { comp ->
            if (comp.id in targetComponentIds) {
                val updatedLabel = when {
                    !isPaired -> cleanName
                    comp.isNightTheme -> "$cleanName (Night)"
                    else -> "$cleanName (Day)"
                }
                comp.copy(
                    label = updatedLabel,
                    name = cleanName,
                    nameNe = null,
                )
            } else {
                comp
            }
        }
        val updatedMeta = if (isSingleFamilyExtension) {
            extension.meta.copy(title = cleanName)
        } else {
            extension.meta
        }

        val stagingDir = context.cacheDir
            .subDir("theme_rename_staging")
            .subDir(UUID.randomUUID().toString())
        try {
            stagingDir.mkdirs()
            ZipUtils.unzip(context, sourceRef, stagingDir).getOrThrow()
            val updatedExt = ThemeExtension(
                meta = updatedMeta,
                dependencies = extension.dependencies,
                themes = updatedComponents,
            ).apply {
                workingDir = stagingDir
            }
            extensionManager.import(updatedExt)
            extensionManager.themes.refreshNow()
        } finally {
            stagingDir.deleteRecursively()
        }
    }.onFailure { if (it is CancellationException) throw it }
}

/**
 * Deletes a user-owned [family] inside [extension] off the main thread and returns the set of
 * deleted [ExtensionComponentName]s so callers can reset active prefs if needed.
 */
suspend fun deleteUserThemeFamily(
    context: Context,
    extensionManager: ExtensionManager,
    extension: ThemeExtension,
    family: ThemeFamily,
): Result<Set<ExtensionComponentName>> = withContext(Dispatchers.IO) {
    runCatching {
        check(extensionManager.canDelete(extension)) { "Cannot delete bundled theme" }
        val sourceRef = checkNotNull(extension.sourceRef) { "Missing extension source" }

        val targetComponentIds = setOf(family.dayId.componentId, family.nightId.componentId)
        val remainingComponents = extension.themes.filterNot { it.id in targetComponentIds }
        val deletedIds = extension.themes
            .filter { it.id in targetComponentIds }
            .map { ExtensionComponentName(extension.meta.id, it.id) }
            .toSet()

        if (remainingComponents.isEmpty()) {
            extensionManager.delete(extension)
            extensionManager.themes.refreshNow()
        } else {
            val stagingDir = context.cacheDir
                .subDir("theme_delete_staging")
                .subDir(UUID.randomUUID().toString())
            try {
                stagingDir.mkdirs()
                ZipUtils.unzip(context, sourceRef, stagingDir).getOrThrow()
                val updatedExt = ThemeExtension(
                    meta = extension.meta,
                    dependencies = extension.dependencies,
                    themes = remainingComponents,
                ).apply {
                    workingDir = stagingDir
                }
                extensionManager.import(updatedExt)
                extensionManager.themes.refreshNow()
            } finally {
                stagingDir.deleteRecursively()
            }
        }
        deletedIds
    }.onFailure { if (it is CancellationException) throw it }
}

private fun randomHexBytes(byteCount: Int): String {
    val bytes = ByteArray(byteCount)
    SecureRandom().nextBytes(bytes)
    return bytes.joinToString("") { String.format(Locale.ROOT, "%02x", it) }
}
