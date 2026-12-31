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

import dev.patrickgold.florisboard.ime.text.key.KeyCode
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

const val PHOTO_THEME_OUTPUT_WIDTH = 1080
const val PHOTO_THEME_OUTPUT_HEIGHT = 675
const val PHOTO_THEME_ASPECT_RATIO = PHOTO_THEME_OUTPUT_WIDTH.toFloat() / PHOTO_THEME_OUTPUT_HEIGHT.toFloat()

const val MAX_PHOTO_FILE_BYTES = 25L * 1024L * 1024L
const val MAX_PHOTO_DECODE_DIMENSION = 2160
const val MAX_PHOTO_INPUT_DIMENSION = 16_384
const val MAX_PHOTO_INPUT_PIXELS = 100_000_000L

const val MIN_PHOTO_ZOOM = 1.0f
const val MAX_PHOTO_ZOOM = 4.0f
const val DEFAULT_PHOTO_DIM = 0.35f
const val MAX_PHOTO_DIM = 0.85f

const val PHOTO_MIN_SURFACE_ALPHA = 0.50f
const val PHOTO_PREFERRED_MAX_SURFACE_ALPHA = 0.86f
const val PHOTO_HARD_MAX_SURFACE_ALPHA = 0.92f
const val PHOTO_WCAG_AA_CONTRAST = 4.5
const val PHOTO_LUMINANCE_GRID_MAX_DIM = 96
const val PHOTO_LUMINANCE_LOW_PERCENTILE = 0.02
const val PHOTO_LUMINANCE_HIGH_PERCENTILE = 0.98
private const val PHOTO_CROP_SAMPLE_MAX_COLS = 36
private const val PHOTO_CROP_SAMPLE_MAX_ROWS = 24

// Material 3 Expressive keyboard shape scale (SPEC-THEMES.md addendum)
const val M3E_SHAPE_LETTER = "rounded-corner(12dp, 12dp, 12dp, 12dp)"
const val M3E_SHAPE_LETTER_PRESSED = "rounded-corner(20dp, 20dp, 20dp, 20dp)"
const val M3E_SHAPE_VARIANT = "rounded-corner(16dp, 16dp, 16dp, 16dp)"
const val M3E_SHAPE_LARGE = "rounded-corner(28dp, 28dp, 28dp, 28dp)"
const val M3E_SHAPE_LARGE_TOP = "rounded-corner(28dp, 28dp, 0dp, 0dp)"
const val M3E_SHAPE_FULL = "rounded-corner(50%, 50%, 50%, 50%)"

/**
 * Function key codes styled with the Material 3 Expressive `secondary-container` role and
 * 16dp -> 50% pressed shape morph (Shift, Delete, view switchers, Emoji/Media, Language, Comma,
 * Full stop, Nepali danda, and Nepali joiners). Excludes Enter (`10`) and Space (`32`).
 */
val M3E_FUNCTION_KEY_CODES: List<Int> = listOf(
    KeyCode.CAPS_LOCK,
    KeyCode.SHIFT,
    KeyCode.FORWARD_DELETE,
    KeyCode.DELETE_WORD,
    KeyCode.DELETE,
    KeyCode.VIEW_PHONE2,
    KeyCode.VIEW_PHONE,
    KeyCode.VIEW_NUMERIC_ADVANCED,
    KeyCode.VIEW_NUMERIC,
    KeyCode.VIEW_SYMBOLS2,
    KeyCode.VIEW_SYMBOLS,
    KeyCode.VIEW_CHARACTERS,
    KeyCode.IME_UI_MODE_SMART_PHRASE,
    KeyCode.IME_UI_MODE_STICKERS,
    KeyCode.IME_UI_MODE_NEPALI_UTILITIES,
    KeyCode.IME_UI_MODE_TEXT_EDITING,
    KeyCode.IME_UI_MODE_HANDWRITING,
    KeyCode.IME_UI_MODE_CLIPBOARD,
    KeyCode.IME_UI_MODE_MEDIA,
    KeyCode.IME_UI_MODE_TEXT,
    KeyCode.SHOW_SUBTYPE_PICKER,
    KeyCode.LANGUAGE_SWITCH,
    KeyCode.IME_NEXT_SUBTYPE,
    KeyCode.IME_PREV_SUBTYPE,
    KeyCode.IME_SUBTYPE_PICKER,
    KeyCode.SYSTEM_NEXT_INPUT_METHOD,
    KeyCode.SYSTEM_PREV_INPUT_METHOD,
    KeyCode.SYSTEM_INPUT_METHOD_PICKER,
    KeyCode.VOICE_INPUT,
    KeyCode.SETTINGS,
    KeyCode.PHONE_PAUSE, // ',' (44)
    46, // '.'
    2404, // '।' (Devanagari danda full stop)
    KeyCode.HALF_SPACE,
    KeyCode.ZERO_WIDTH_JOINER,
)

/**
 * Scales a stylesheet corner radius (in dp) down proportionally for miniature keyboard previews.
 */
fun scalePreviewCornerDp(
    cornerDp: Float,
    scaleFactor: Float = 0.42f,
    maxCornerDp: Float = 10f,
): Float {
    if (!cornerDp.isFinite() || cornerDp <= 0f) return 0f
    return (cornerDp * scaleFactor).coerceIn(0f, maxCornerDp)
}

const val PHOTO_THEME_IMAGE_REL_PATH = "images/photo.jpg"
const val PHOTO_THEME_DAY_ID = "photo_day"
const val PHOTO_THEME_NIGHT_ID = "photo_night"
const val PHOTO_THEME_DEFAULT_ACCENT_RGB = 0xC8102E

// EXIF orientation constants matching androidx.exifinterface.media.ExifInterface
const val EXIF_ORIENTATION_NORMAL = 1
const val EXIF_ORIENTATION_FLIP_HORIZONTAL = 2
const val EXIF_ORIENTATION_ROTATE_180 = 3
const val EXIF_ORIENTATION_FLIP_VERTICAL = 4
const val EXIF_ORIENTATION_TRANSPOSE = 5
const val EXIF_ORIENTATION_ROTATE_90 = 6
const val EXIF_ORIENTATION_TRANSVERSE = 7
const val EXIF_ORIENTATION_ROTATE_270 = 8

enum class PhotoValidationError {
    UNREADABLE,
    TOO_LARGE,
}

data class ExifTransform(
    val rotationDegrees: Int,
    val flipHorizontal: Boolean,
) {
    val isIdentity: Boolean get() = rotationDegrees == 0 && !flipHorizontal
}

data class PhotoTransform(
    val zoom: Float = MIN_PHOTO_ZOOM,
    val offsetX: Float = 0f,
    val offsetY: Float = 0f,
)

data class PhotoCropRect(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
) {
    val width: Int get() = (right - left).coerceAtLeast(1)
    val height: Int get() = (bottom - top).coerceAtLeast(1)
}

/**
 * Robust relative luminance range (`0.0..1.0`) sampled from a cropped and dimmed photo
 * (default 2nd to 98th percentile so isolated outlier pixels do not skew key opacity).
 */
data class PhotoLuminanceRange(
    val minLuminance: Double,
    val maxLuminance: Double,
) {
    init {
        require(minLuminance in 0.0..1.0) { "minLuminance must be in 0.0..1.0" }
        require(maxLuminance in 0.0..1.0) { "maxLuminance must be in 0.0..1.0" }
        require(minLuminance <= maxLuminance) { "minLuminance must be <= maxLuminance" }
    }

    companion object {
        val FULL = PhotoLuminanceRange(minLuminance = 0.0, maxLuminance = 1.0)
    }
}

/**
 * Compact downsampled sRGB grid computed once per decoded photo so crop luminance ranges can be
 * recomputed cheaply while dragging or moving the Dim slider.
 */
class PhotoSampleGrid(
    val width: Int,
    val height: Int,
    val pixels: IntArray,
) {
    init {
        require(width > 0 && height > 0) { "Grid dimensions must be positive" }
        require(pixels.size >= width * height) { "Pixel array smaller than width * height" }
    }
}

/**
 * Resolved day or night Material 3 Expressive color palette for a user photo theme.
 * All RGB values are opaque 24-bit `0xRRGGBB` integers; surface opacities are in `0f..1f`.
 */
data class PhotoThemePalette(
    val isNight: Boolean,
    val primaryRgb: Int,
    val primaryVariantRgb: Int,
    val onPrimaryRgb: Int,
    val primaryContainerRgb: Int,
    val onPrimaryContainerRgb: Int,
    val secondaryRgb: Int,
    val secondaryVariantRgb: Int,
    val secondaryContainerRgb: Int,
    val secondaryContainerAlpha: Float,
    val onSecondaryContainerRgb: Int,
    val tertiaryContainerRgb: Int,
    val onTertiaryContainerRgb: Int,
    val backgroundRgb: Int,
    val backgroundVariantRgb: Int,
    val smartbarRgb: Int,
    val smartbarAlpha: Float,
    val surfaceRgb: Int,
    val surfaceAlpha: Float,
    val surfaceVariantRgb: Int,
    val surfaceVariantAlpha: Float,
    val spaceSurfaceRgb: Int,
    val spaceSurfaceAlpha: Float,
    val panelSurfaceRgb: Int,
    val keyBorderRgb: Int,
    val keyBorderAlpha: Float,
    val autoCommitSurfaceRgb: Int,
    val onAutoCommitSurfaceRgb: Int,
    val popupSurfaceRgb: Int,
    val focusedPopupSurfaceRgb: Int,
    val onBackgroundRgb: Int,
    val onSurfaceRgb: Int,
    val onSurfaceVariantRgb: Int,
)

/**
 * Validates input photo file size and decoded header dimensions before allocating pixel memory.
 * Returns `null` when valid, or the reason the image should be rejected.
 */
fun validatePhotoDimensions(
    width: Int,
    height: Int,
    fileSizeBytes: Long?,
): PhotoValidationError? {
    if (fileSizeBytes != null) {
        if (fileSizeBytes == 0L) return PhotoValidationError.UNREADABLE
        if (fileSizeBytes > MAX_PHOTO_FILE_BYTES) return PhotoValidationError.TOO_LARGE
    }
    if (width <= 0 || height <= 0) return PhotoValidationError.UNREADABLE
    val totalPixels = width.toLong() * height.toLong()
    if (width > MAX_PHOTO_INPUT_DIMENSION ||
        height > MAX_PHOTO_INPUT_DIMENSION ||
        totalPixels > MAX_PHOTO_INPUT_PIXELS
    ) {
        return PhotoValidationError.TOO_LARGE
    }
    return null
}

/**
 * Computes a power-of-two `BitmapFactory.Options.inSampleSize` so the decoded bitmap fits within
 * [maxDimension] on its longest edge while preserving crispness for zoom and cropping.
 */
fun computePhotoSampleSize(
    srcWidth: Int,
    srcHeight: Int,
    maxDimension: Int = MAX_PHOTO_DECODE_DIMENSION,
): Int {
    if (srcWidth <= 0 || srcHeight <= 0 || maxDimension <= 0) return 1
    var sampleSize = 1
    while (srcWidth / sampleSize > maxDimension || srcHeight / sampleSize > maxDimension) {
        sampleSize *= 2
    }
    return sampleSize
}

/**
 * Maps an EXIF orientation tag to the rotation (clockwise degrees) and post-rotation horizontal
 * mirror needed to orient pixels upright.
 */
fun exifTransformForOrientation(orientation: Int): ExifTransform = when (orientation) {
    EXIF_ORIENTATION_FLIP_HORIZONTAL -> ExifTransform(rotationDegrees = 0, flipHorizontal = true)
    EXIF_ORIENTATION_ROTATE_180 -> ExifTransform(rotationDegrees = 180, flipHorizontal = false)
    EXIF_ORIENTATION_FLIP_VERTICAL -> ExifTransform(rotationDegrees = 180, flipHorizontal = true)
    EXIF_ORIENTATION_TRANSPOSE -> ExifTransform(rotationDegrees = 90, flipHorizontal = true)
    EXIF_ORIENTATION_ROTATE_90 -> ExifTransform(rotationDegrees = 90, flipHorizontal = false)
    EXIF_ORIENTATION_TRANSVERSE -> ExifTransform(rotationDegrees = 270, flipHorizontal = true)
    EXIF_ORIENTATION_ROTATE_270 -> ExifTransform(rotationDegrees = 270, flipHorizontal = false)
    else -> ExifTransform(rotationDegrees = 0, flipHorizontal = false)
}

/**
 * Clamps [zoom], [offsetX], and [offsetY] so a `ContentScale.Crop` photo always fills the entire
 * viewport without exposing empty margins.
 */
fun clampPhotoTransform(
    imageWidth: Int,
    imageHeight: Int,
    viewportWidth: Float,
    viewportHeight: Float,
    zoom: Float,
    offsetX: Float,
    offsetY: Float,
): PhotoTransform {
    val safeZoom = if (zoom.isFinite()) zoom.coerceIn(MIN_PHOTO_ZOOM, MAX_PHOTO_ZOOM) else MIN_PHOTO_ZOOM
    if (imageWidth <= 0 || imageHeight <= 0 || viewportWidth <= 0f || viewportHeight <= 0f) {
        return PhotoTransform(zoom = safeZoom, offsetX = 0f, offsetY = 0f)
    }
    val baseScale = max(viewportWidth / imageWidth.toFloat(), viewportHeight / imageHeight.toFloat())
    val scaledW = imageWidth.toFloat() * baseScale * safeZoom
    val scaledH = imageHeight.toFloat() * baseScale * safeZoom
    val maxOffsetX = ((scaledW - viewportWidth) / 2f).coerceAtLeast(0f)
    val maxOffsetY = ((scaledH - viewportHeight) / 2f).coerceAtLeast(0f)
    val safeX = if (offsetX.isFinite()) offsetX.coerceIn(-maxOffsetX, maxOffsetX) else 0f
    val safeY = if (offsetY.isFinite()) offsetY.coerceIn(-maxOffsetY, maxOffsetY) else 0f
    return PhotoTransform(zoom = safeZoom, offsetX = safeX, offsetY = safeY)
}

/**
 * Computes the exact source image crop rectangle corresponding to a centered `ContentScale.Crop`
 * viewport with the given [transform].
 */
fun computePhotoCropRect(
    imageWidth: Int,
    imageHeight: Int,
    viewportWidth: Float,
    viewportHeight: Float,
    transform: PhotoTransform,
): PhotoCropRect {
    if (imageWidth <= 0 || imageHeight <= 0) {
        return PhotoCropRect(0, 0, 1, 1)
    }
    if (viewportWidth <= 0f || viewportHeight <= 0f) {
        return PhotoCropRect(0, 0, imageWidth, imageHeight)
    }
    val clamped = clampPhotoTransform(
        imageWidth = imageWidth,
        imageHeight = imageHeight,
        viewportWidth = viewportWidth,
        viewportHeight = viewportHeight,
        zoom = transform.zoom,
        offsetX = transform.offsetX,
        offsetY = transform.offsetY,
    )
    val baseScale = max(viewportWidth / imageWidth.toFloat(), viewportHeight / imageHeight.toFloat())
    val totalScale = baseScale * clamped.zoom
    val visibleW = viewportWidth / totalScale
    val visibleH = viewportHeight / totalScale
    val centerX = imageWidth / 2f - clamped.offsetX / totalScale
    val centerY = imageHeight / 2f - clamped.offsetY / totalScale

    val left = floor(centerX - visibleW / 2f).toInt().coerceIn(0, imageWidth - 1)
    val top = floor(centerY - visibleH / 2f).toInt().coerceIn(0, imageHeight - 1)
    val right = (left + visibleW.roundToInt().coerceAtLeast(1)).coerceIn(left + 1, imageWidth)
    val bottom = (top + visibleH.roundToInt().coerceAtLeast(1)).coerceIn(top + 1, imageHeight)
    return PhotoCropRect(left = left, top = top, right = right, bottom = bottom)
}

/**
 * Computes the saved image dimensions from a crop size, never exceeding [maxWidth] pixels wide
 * and never upscaling beyond the crop's own pixel width.
 */
fun computePhotoOutputSize(
    cropWidth: Int,
    cropHeight: Int,
    maxWidth: Int = PHOTO_THEME_OUTPUT_WIDTH,
): Pair<Int, Int> {
    val safeW = cropWidth.coerceAtLeast(1)
    val safeH = cropHeight.coerceAtLeast(1)
    val targetW = min(safeW, maxWidth.coerceAtLeast(1))
    val targetH = ((targetW.toDouble() * safeH.toDouble()) / safeW.toDouble())
        .roundToInt()
        .coerceAtLeast(1)
    return targetW to targetH
}

private val SRGB_LINEAR_LUT: DoubleArray = DoubleArray(256) { i ->
    linearizeChannel(i / 255.0)
}

/**
 * Computes the WCAG 2.1 relative luminance of a 24-bit `0xRRGGBB` sRGB color.
 */
fun relativeLuminance(rgb: Int): Double {
    val r = SRGB_LINEAR_LUT[(rgb ushr 16) and 0xFF]
    val g = SRGB_LINEAR_LUT[(rgb ushr 8) and 0xFF]
    val b = SRGB_LINEAR_LUT[rgb and 0xFF]
    return 0.2126 * r + 0.7152 * g + 0.0722 * b
}

private fun linearizeChannel(channel: Double): Double {
    return if (channel <= 0.04045) {
        channel / 12.92
    } else {
        ((channel + 0.055) / 1.055).pow(2.4)
    }
}

private fun greyRgbForLuminance(luminance: Double): Int {
    val l = luminance.coerceIn(0.0, 1.0)
    val srgb = if (l <= 0.0031308) {
        l * 12.92
    } else {
        1.055 * l.pow(1.0 / 2.4) - 0.055
    }
    val ch = (srgb * 255.0).roundToInt().coerceIn(0, 255)
    return (ch shl 16) or (ch shl 8) or ch
}

private fun contrastFromLuminances(l1: Double, l2: Double): Double {
    val lighter = max(l1, l2)
    val darker = min(l1, l2)
    return (lighter + 0.05) / (darker + 0.05)
}

/**
 * Computes the WCAG 2.1 contrast ratio (`1.0..21.0`) between two opaque 24-bit `0xRRGGBB` colors.
 */
fun contrastRatio(fgRgb: Int, bgRgb: Int): Double {
    return contrastFromLuminances(relativeLuminance(fgRgb), relativeLuminance(bgRgb))
}

/**
 * Alpha-composites [fgRgb] at [fgAlpha] over opaque [bgRgb], returning an opaque `0xRRGGBB` color.
 */
fun compositeOver(fgRgb: Int, fgAlpha: Float, bgRgb: Int): Int {
    val a = fgAlpha.coerceIn(0f, 1f)
    val inv = 1f - a
    val r = (((fgRgb ushr 16) and 0xFF) * a + ((bgRgb ushr 16) and 0xFF) * inv).roundToInt().coerceIn(0, 255)
    val g = (((fgRgb ushr 8) and 0xFF) * a + ((bgRgb ushr 8) and 0xFF) * inv).roundToInt().coerceIn(0, 255)
    val b = ((fgRgb and 0xFF) * a + (bgRgb and 0xFF) * inv).roundToInt().coerceIn(0, 255)
    return (r shl 16) or (g shl 8) or b
}

/**
 * Applies a black scrim of opacity [dim] (`0f..1f`) to an sRGB pixel, matching Android's `SRC_OVER`
 * black scrim compositing.
 */
fun dimPixelRgb(rgb: Int, dim: Float): Int {
    val safeDim = if (dim.isFinite()) dim.coerceIn(0f, 1f) else 0f
    val keep = 1f - safeDim
    val r = (((rgb ushr 16) and 0xFF) * keep).roundToInt().coerceIn(0, 255)
    val g = (((rgb ushr 8) and 0xFF) * keep).roundToInt().coerceIn(0, 255)
    val b = ((rgb and 0xFF) * keep).roundToInt().coerceIn(0, 255)
    return (r shl 16) or (g shl 8) or b
}

/**
 * Computes the robust relative luminance range (default 2nd to 98th percentile) of [argbPixels]
 * after applying a black scrim of opacity [dim]. Returns [PhotoLuminanceRange.FULL] if empty.
 */
fun computeLuminanceRange(
    argbPixels: IntArray,
    dim: Float = 0f,
    lowPercentile: Double = PHOTO_LUMINANCE_LOW_PERCENTILE,
    highPercentile: Double = PHOTO_LUMINANCE_HIGH_PERCENTILE,
): PhotoLuminanceRange {
    if (argbPixels.isEmpty()) return PhotoLuminanceRange.FULL
    val safeDim = if (dim.isFinite()) dim.coerceIn(0f, 1f) else 0f
    val luminances = DoubleArray(argbPixels.size) { i ->
        relativeLuminance(dimPixelRgb(argbPixels[i], safeDim))
    }
    return luminanceRangeFromSamples(luminances, lowPercentile, highPercentile)
}

/**
 * Samples the robust relative luminance range of [cropRect] inside a downsampled [grid] with black
 * scrim opacity [dim]. Designed to be cheap enough for interactive dragging and slider changes.
 */
fun sampleCroppedLuminanceRange(
    grid: PhotoSampleGrid,
    imageWidth: Int,
    imageHeight: Int,
    cropRect: PhotoCropRect,
    dim: Float = 0f,
    lowPercentile: Double = PHOTO_LUMINANCE_LOW_PERCENTILE,
    highPercentile: Double = PHOTO_LUMINANCE_HIGH_PERCENTILE,
): PhotoLuminanceRange {
    val safeImgW = imageWidth.coerceAtLeast(1)
    val safeImgH = imageHeight.coerceAtLeast(1)
    val u0 = (cropRect.left.toFloat() / safeImgW.toFloat()).coerceIn(0f, 1f)
    val u1 = (cropRect.right.toFloat() / safeImgW.toFloat()).coerceIn(u0, 1f)
    val v0 = (cropRect.top.toFloat() / safeImgH.toFloat()).coerceIn(0f, 1f)
    val v1 = (cropRect.bottom.toFloat() / safeImgH.toFloat()).coerceIn(v0, 1f)

    val gxStart = floor(u0 * grid.width).toInt().coerceIn(0, grid.width - 1)
    val gxEnd = (ceil(u1 * grid.width).toInt() - 1).coerceIn(gxStart, grid.width - 1)
    val gyStart = floor(v0 * grid.height).toInt().coerceIn(0, grid.height - 1)
    val gyEnd = (ceil(v1 * grid.height).toInt() - 1).coerceIn(gyStart, grid.height - 1)

    val spanX = gxEnd - gxStart + 1
    val spanY = gyEnd - gyStart + 1
    val cols = min(spanX, PHOTO_CROP_SAMPLE_MAX_COLS)
    val rows = min(spanY, PHOTO_CROP_SAMPLE_MAX_ROWS)

    val safeDim = if (dim.isFinite()) dim.coerceIn(0f, 1f) else 0f
    val luminances = DoubleArray(cols * rows)
    var idx = 0
    for (r in 0 until rows) {
        val gy = if (rows == 1) gyStart else gyStart + ((r * (spanY - 1)) / (rows - 1))
        val rowOffset = gy * grid.width
        for (c in 0 until cols) {
            val gx = if (cols == 1) gxStart else gxStart + ((c * (spanX - 1)) / (cols - 1))
            luminances[idx++] = relativeLuminance(dimPixelRgb(grid.pixels[rowOffset + gx], safeDim))
        }
    }
    return luminanceRangeFromSamples(luminances, lowPercentile, highPercentile)
}

private fun luminanceRangeFromSamples(
    luminances: DoubleArray,
    lowPercentile: Double,
    highPercentile: Double,
): PhotoLuminanceRange {
    if (luminances.isEmpty()) return PhotoLuminanceRange.FULL
    luminances.sort()
    val last = luminances.size - 1
    val lowP = lowPercentile.coerceIn(0.0, 1.0)
    val highP = highPercentile.coerceIn(lowP, 1.0)
    val lowIdx = (last * lowP).roundToInt().coerceIn(0, last)
    val highIdx = (last * highP).roundToInt().coerceIn(lowIdx, last)
    return PhotoLuminanceRange(
        minLuminance = luminances[lowIdx].coerceIn(0.0, 1.0),
        maxLuminance = luminances[highIdx].coerceIn(0.0, 1.0),
    )
}

private fun compositedLuminanceBounds(
    surfaceRgb: Int,
    surfaceAlpha: Float,
    luminanceRange: PhotoLuminanceRange,
): Pair<Double, Double> {
    val lumOverBlack = relativeLuminance(compositeOver(surfaceRgb, surfaceAlpha, 0x000000))
    val lumOverWhite = relativeLuminance(compositeOver(surfaceRgb, surfaceAlpha, 0xFFFFFF))
    val minL = luminanceRange.minLuminance
    val maxL = luminanceRange.maxLuminance

    // Because channel compositing over sRGB luminance is concave, the linear chord lower-bounds
    // every color (including saturated primaries) of luminance minL, while neutral grey upper-bounds
    // every color of luminance maxL.
    val chordMin = (1.0 - minL) * lumOverBlack + minL * lumOverWhite
    val greyMin = relativeLuminance(compositeOver(surfaceRgb, surfaceAlpha, greyRgbForLuminance(minL)))
    val minComp = min(chordMin, greyMin)

    val chordMax = (1.0 - maxL) * lumOverBlack + maxL * lumOverWhite
    val greyMax = relativeLuminance(compositeOver(surfaceRgb, surfaceAlpha, greyRgbForLuminance(maxL)))
    val maxComp = max(chordMax, greyMax)
    return minComp to maxComp
}

/**
 * Returns the minimum WCAG contrast ratio of [fgRgb] on a semi-transparent
 * [surfaceRgb]/[surfaceAlpha] over any background color whose luminance lies in [luminanceRange].
 */
fun worstCaseContrastOverLuminanceRange(
    fgRgb: Int,
    surfaceRgb: Int,
    surfaceAlpha: Float,
    luminanceRange: PhotoLuminanceRange,
): Double {
    val fgLum = relativeLuminance(fgRgb)
    val (minComp, maxComp) = compositedLuminanceBounds(surfaceRgb, surfaceAlpha, luminanceRange)
    if (fgLum >= minComp && fgLum <= maxComp) return 1.0
    val cMin = contrastFromLuminances(fgLum, minComp)
    val cMax = contrastFromLuminances(fgLum, maxComp)
    return min(cMin, cMax)
}

/**
 * Returns the minimum WCAG contrast ratio of [fgRgb] on a semi-transparent [surfaceRgb]/[surfaceAlpha]
 * across the full extreme range of possible photo backgrounds (pure black and pure white).
 */
fun worstCaseContrastRatio(fgRgb: Int, surfaceRgb: Int, surfaceAlpha: Float): Double {
    return worstCaseContrastOverLuminanceRange(fgRgb, surfaceRgb, surfaceAlpha, PhotoLuminanceRange.FULL)
}

/**
 * Picks the lowest surface opacity in `[minAlpha, maxAlpha]` (preferring `[minAlpha, preferredMaxAlpha]`
 * and allowing up to [maxAlpha] if contrast requires more) at which every color in [foregroundRgbs]
 * maintains at least [minContrast] WCAG contrast over [luminanceRange].
 */
fun chooseAdaptiveSurfaceAlpha(
    surfaceRgb: Int,
    foregroundRgbs: List<Int>,
    luminanceRange: PhotoLuminanceRange,
    minAlpha: Float = PHOTO_MIN_SURFACE_ALPHA,
    preferredMaxAlpha: Float = PHOTO_PREFERRED_MAX_SURFACE_ALPHA,
    maxAlpha: Float = PHOTO_HARD_MAX_SURFACE_ALPHA,
    minContrast: Double = PHOTO_WCAG_AA_CONTRAST,
): Float {
    val lowPct = (minAlpha.coerceIn(0f, 1f) * 100f).roundToInt()
    val prefPct = (preferredMaxAlpha.coerceIn(minAlpha, 1f) * 100f).roundToInt()
    val hardPct = (maxAlpha.coerceIn(preferredMaxAlpha, 1f) * 100f).roundToInt()
    if (foregroundRgbs.isEmpty()) return lowPct / 100f

    for (pct in lowPct..prefPct) {
        val alpha = pct / 100f
        if (foregroundRgbs.all { fg ->
                worstCaseContrastOverLuminanceRange(fg, surfaceRgb, alpha, luminanceRange) >= minContrast
            }
        ) {
            return alpha
        }
    }
    for (pct in (prefPct + 1)..hardPct) {
        val alpha = pct / 100f
        if (foregroundRgbs.all { fg ->
                worstCaseContrastOverLuminanceRange(fg, surfaceRgb, alpha, luminanceRange) >= minContrast
            }
        ) {
            return alpha
        }
    }
    return hardPct / 100f
}

/**
 * Extracts a vivid representative `0xRRGGBB` accent color from sampled ARGB pixels, falling back
 * to [PHOTO_THEME_DEFAULT_ACCENT_RGB] for empty or near-monochrome photos.
 */
fun extractAccentColorRgb(argbPixels: IntArray): Int {
    if (argbPixels.isEmpty()) return PHOTO_THEME_DEFAULT_ACCENT_RGB
    val binCount = 24
    val binWeight = DoubleArray(binCount)
    val binR = DoubleArray(binCount)
    val binG = DoubleArray(binCount)
    val binB = DoubleArray(binCount)
    var totalWeight = 0.0

    for (pixel in argbPixels) {
        val alpha = (pixel ushr 24) and 0xFF
        if (alpha < 128) continue
        val r = (pixel ushr 16) and 0xFF
        val g = (pixel ushr 8) and 0xFF
        val b = pixel and 0xFF
        val (h, s, v) = rgbToHsv(r, g, b)
        if (s < 0.18f || v < 0.12f || v > 0.96f) continue
        val weight = (s * s * (1.0 - abs(v - 0.55))).coerceAtLeast(0.0)
        if (weight <= 0.0) continue
        val bin = ((h / 360f) * binCount).toInt().coerceIn(0, binCount - 1)
        binWeight[bin] += weight
        binR[bin] += r * weight
        binG[bin] += g * weight
        binB[bin] += b * weight
        totalWeight += weight
    }

    if (totalWeight < 0.25) return PHOTO_THEME_DEFAULT_ACCENT_RGB

    var bestBin = 0
    for (i in 1 until binCount) {
        if (binWeight[i] > binWeight[bestBin]) {
            bestBin = i
        }
    }
    val w = binWeight[bestBin]
    if (w <= 0.0) return PHOTO_THEME_DEFAULT_ACCENT_RGB

    val avgR = (binR[bestBin] / w).roundToInt().coerceIn(0, 255)
    val avgG = (binG[bestBin] / w).roundToInt().coerceIn(0, 255)
    val avgB = (binB[bestBin] / w).roundToInt().coerceIn(0, 255)
    return (avgR shl 16) or (avgG shl 8) or avgB
}

/**
 * Builds a complete Material 3 Expressive, WCAG AA compliant [PhotoThemePalette] for either day
 * (`isNight = false`) or night (`isNight = true`) from an extracted [seedRgb] accent color and the
 * cropped, dimmed photo's [luminanceRange].
 *
 * Letter keys, function keys (`secondary-container`), Space (`surface-container-high`), and
 * smartbar (`surface-container-low`) each compute the lowest adaptive opacity in `0.50..0.86` (up
 * to `0.92` if contrast requires it) that preserves WCAG AA >= 4.5:1 over [luminanceRange]. Active
 * states (`primary-container`, `tertiary-container`), Enter (`primary`), popups, and panels stay
 * opaque.
 */
fun buildPhotoThemePalette(
    seedRgb: Int,
    isNight: Boolean,
    luminanceRange: PhotoLuminanceRange = PhotoLuminanceRange.FULL,
): PhotoThemePalette {
    val cleanSeed = seedRgb and 0xFFFFFF
    val (seedH, seedS, _) = rgbToHsl(cleanSeed)
    val accentS = if (seedS < 0.12f) seedS else seedS.coerceIn(0.45f, 0.85f)
    val secondaryH = (seedH + 28f) % 360f
    val tertiaryH = (seedH + 68f) % 360f

    if (!isNight) {
        val neutralS = min(accentS * 0.16f, 0.12f)
        val backgroundRgb = rgbAtTargetLuminance(seedH, neutralS, 0.85)
        val backgroundVariantRgb = rgbAtTargetLuminance(seedH, neutralS, 0.79)
        val panelSurfaceRgb = rgbAtTargetLuminance(seedH, min(accentS * 0.12f, 0.08f), 0.95)
        val popupSurfaceRgb = rgbAtTargetLuminance(seedH, neutralS, 0.92)
        val smartbarRgb = rgbAtTargetLuminance(seedH, neutralS, 0.88)
        val surfaceRgb = rgbAtTargetLuminance(seedH, min(accentS * 0.12f, 0.08f), 0.96)
        val surfaceVariantRgb = rgbAtTargetLuminance(seedH, neutralS, 0.82)
        val spaceSurfaceRgb = rgbAtTargetLuminance(seedH, min(accentS * 0.18f, 0.14f), 0.80)
        val secondaryContainerRgb = rgbAtTargetLuminance(
            hue = secondaryH,
            saturation = (accentS * 0.48f).coerceIn(0.20f, 0.44f),
            targetLuminance = 0.72,
        )
        val onSecondaryContainerRgb = rgbAtTargetLuminance(
            hue = secondaryH,
            saturation = min(accentS * 0.42f, 0.35f),
            targetLuminance = 0.015,
        )
        val onBackgroundRgb = 0x14181F
        val onSurfaceRgb = 0x14181F
        val onSurfaceVariantRgb = 0x384152
        val onPrimary = 0xFFFFFF

        val surfaceAlpha = chooseAdaptiveSurfaceAlpha(
            surfaceRgb = surfaceRgb,
            foregroundRgbs = listOf(onSurfaceRgb, onSurfaceVariantRgb),
            luminanceRange = luminanceRange,
        )
        val secondaryContainerAlpha = chooseAdaptiveSurfaceAlpha(
            surfaceRgb = secondaryContainerRgb,
            foregroundRgbs = listOf(onSecondaryContainerRgb),
            luminanceRange = luminanceRange,
        )
        val spaceSurfaceAlpha = chooseAdaptiveSurfaceAlpha(
            surfaceRgb = spaceSurfaceRgb,
            foregroundRgbs = listOf(onSurfaceVariantRgb),
            luminanceRange = luminanceRange,
        )
        val pressedMinAlpha = chooseAdaptiveSurfaceAlpha(
            surfaceRgb = surfaceVariantRgb,
            foregroundRgbs = listOf(onSurfaceRgb),
            luminanceRange = luminanceRange,
            maxAlpha = 0.95f,
        )
        val surfaceVariantAlpha = max((surfaceAlpha + 0.08f).coerceAtMost(0.95f), pressedMinAlpha)
        val smartbarAlpha = chooseAdaptiveSurfaceAlpha(
            surfaceRgb = smartbarRgb,
            foregroundRgbs = listOf(onBackgroundRgb),
            luminanceRange = luminanceRange,
        )

        val primary = findDayAccentRgb(
            hue = seedH,
            saturation = accentS,
            panelSurfaceRgb = panelSurfaceRgb,
            backgroundRgb = backgroundRgb,
        )
        val (pH, pS, pL) = rgbToHsl(primary)
        val primaryVariant = hslToRgb(pH, pS, (pL - 0.07f).coerceAtLeast(0.08f))
        val primaryContainerRgb = rgbAtTargetLuminance(
            hue = pH,
            saturation = (pS * 0.65f).coerceIn(0.24f, 0.58f),
            targetLuminance = 0.76,
        )
        val onPrimaryContainerRgb = rgbAtTargetLuminance(
            hue = pH,
            saturation = min(pS * 0.45f, 0.35f),
            targetLuminance = 0.014,
        )
        val tertiaryContainerRgb = rgbAtTargetLuminance(
            hue = tertiaryH,
            saturation = (accentS * 0.60f).coerceIn(0.24f, 0.55f),
            targetLuminance = 0.74,
        )
        val onTertiaryContainerRgb = rgbAtTargetLuminance(
            hue = tertiaryH,
            saturation = min(accentS * 0.45f, 0.35f),
            targetLuminance = 0.014,
        )
        val secondary = findDayAccentRgb(
            hue = secondaryH,
            saturation = (accentS * 0.85f).coerceIn(0f, 0.8f),
            panelSurfaceRgb = panelSurfaceRgb,
            backgroundRgb = backgroundRgb,
        )
        val (sH, sS, sL) = rgbToHsl(secondary)
        val secondaryVariant = hslToRgb(sH, sS, (sL - 0.07f).coerceAtLeast(0.08f))
        return PhotoThemePalette(
            isNight = false,
            primaryRgb = primary,
            primaryVariantRgb = primaryVariant,
            onPrimaryRgb = onPrimary,
            primaryContainerRgb = primaryContainerRgb,
            onPrimaryContainerRgb = onPrimaryContainerRgb,
            secondaryRgb = secondary,
            secondaryVariantRgb = secondaryVariant,
            secondaryContainerRgb = secondaryContainerRgb,
            secondaryContainerAlpha = secondaryContainerAlpha,
            onSecondaryContainerRgb = onSecondaryContainerRgb,
            tertiaryContainerRgb = tertiaryContainerRgb,
            onTertiaryContainerRgb = onTertiaryContainerRgb,
            backgroundRgb = backgroundRgb,
            backgroundVariantRgb = backgroundVariantRgb,
            smartbarRgb = smartbarRgb,
            smartbarAlpha = smartbarAlpha,
            surfaceRgb = surfaceRgb,
            surfaceAlpha = surfaceAlpha,
            surfaceVariantRgb = surfaceVariantRgb,
            surfaceVariantAlpha = surfaceVariantAlpha,
            spaceSurfaceRgb = spaceSurfaceRgb,
            spaceSurfaceAlpha = spaceSurfaceAlpha,
            panelSurfaceRgb = panelSurfaceRgb,
            keyBorderRgb = 0x14181F,
            keyBorderAlpha = 0.16f,
            autoCommitSurfaceRgb = primaryContainerRgb,
            onAutoCommitSurfaceRgb = onPrimaryContainerRgb,
            popupSurfaceRgb = popupSurfaceRgb,
            focusedPopupSurfaceRgb = primaryContainerRgb,
            onBackgroundRgb = onBackgroundRgb,
            onSurfaceRgb = onSurfaceRgb,
            onSurfaceVariantRgb = onSurfaceVariantRgb,
        )
    } else {
        val neutralS = min(accentS * 0.20f, 0.16f)
        val backgroundRgb = rgbAtTargetLuminance(seedH, neutralS, 0.014)
        val backgroundVariantRgb = rgbAtTargetLuminance(seedH, neutralS, 0.020)
        val panelSurfaceRgb = rgbAtTargetLuminance(seedH, neutralS, 0.024)
        val popupSurfaceRgb = rgbAtTargetLuminance(seedH, neutralS, 0.036)
        val smartbarRgb = rgbAtTargetLuminance(seedH, neutralS, 0.012)
        val surfaceRgb = rgbAtTargetLuminance(seedH, neutralS, 0.022)
        val surfaceVariantRgb = rgbAtTargetLuminance(seedH, neutralS, 0.034)
        val spaceSurfaceRgb = rgbAtTargetLuminance(seedH, neutralS, 0.032)
        val secondaryContainerRgb = rgbAtTargetLuminance(
            hue = secondaryH,
            saturation = (accentS * 0.48f).coerceIn(0.22f, 0.44f),
            targetLuminance = 0.052,
        )
        val onSecondaryContainerRgb = rgbAtTargetLuminance(
            hue = secondaryH,
            saturation = min(accentS * 0.35f, 0.28f),
            targetLuminance = 0.82,
        )
        val onBackgroundRgb = 0xF5F7FA
        val onSurfaceRgb = 0xF5F7FA
        val onSurfaceVariantRgb = 0xC8D1DF
        val onPrimary = 0x111418

        val surfaceAlpha = chooseAdaptiveSurfaceAlpha(
            surfaceRgb = surfaceRgb,
            foregroundRgbs = listOf(onSurfaceRgb, onSurfaceVariantRgb),
            luminanceRange = luminanceRange,
        )
        val secondaryContainerAlpha = chooseAdaptiveSurfaceAlpha(
            surfaceRgb = secondaryContainerRgb,
            foregroundRgbs = listOf(onSecondaryContainerRgb),
            luminanceRange = luminanceRange,
        )
        val spaceSurfaceAlpha = chooseAdaptiveSurfaceAlpha(
            surfaceRgb = spaceSurfaceRgb,
            foregroundRgbs = listOf(onSurfaceVariantRgb),
            luminanceRange = luminanceRange,
        )
        val pressedMinAlpha = chooseAdaptiveSurfaceAlpha(
            surfaceRgb = surfaceVariantRgb,
            foregroundRgbs = listOf(onSurfaceRgb),
            luminanceRange = luminanceRange,
            maxAlpha = 0.95f,
        )
        val surfaceVariantAlpha = max((surfaceAlpha + 0.08f).coerceAtMost(0.95f), pressedMinAlpha)
        val smartbarAlpha = chooseAdaptiveSurfaceAlpha(
            surfaceRgb = smartbarRgb,
            foregroundRgbs = listOf(onBackgroundRgb),
            luminanceRange = luminanceRange,
        )

        val primary = findNightAccentRgb(
            hue = seedH,
            saturation = accentS,
            panelSurfaceRgb = panelSurfaceRgb,
        )
        val (pH, pS, pL) = rgbToHsl(primary)
        val primaryVariant = findNightVariantRgb(pH, pS, pL, onPrimary)
        val primaryContainerRgb = rgbAtTargetLuminance(
            hue = pH,
            saturation = (pS * 0.58f).coerceIn(0.26f, 0.55f),
            targetLuminance = 0.060,
        )
        val onPrimaryContainerRgb = rgbAtTargetLuminance(
            hue = pH,
            saturation = min(pS * 0.30f, 0.24f),
            targetLuminance = 0.86,
        )
        val tertiaryContainerRgb = rgbAtTargetLuminance(
            hue = tertiaryH,
            saturation = (accentS * 0.55f).coerceIn(0.26f, 0.52f),
            targetLuminance = 0.060,
        )
        val onTertiaryContainerRgb = rgbAtTargetLuminance(
            hue = tertiaryH,
            saturation = min(accentS * 0.30f, 0.24f),
            targetLuminance = 0.86,
        )
        val secondary = findNightAccentRgb(
            hue = secondaryH,
            saturation = (accentS * 0.85f).coerceIn(0f, 0.8f),
            panelSurfaceRgb = panelSurfaceRgb,
        )
        val (sH, sS, sL) = rgbToHsl(secondary)
        val secondaryVariant = findNightVariantRgb(sH, sS, sL, onPrimary)
        return PhotoThemePalette(
            isNight = true,
            primaryRgb = primary,
            primaryVariantRgb = primaryVariant,
            onPrimaryRgb = onPrimary,
            primaryContainerRgb = primaryContainerRgb,
            onPrimaryContainerRgb = onPrimaryContainerRgb,
            secondaryRgb = secondary,
            secondaryVariantRgb = secondaryVariant,
            secondaryContainerRgb = secondaryContainerRgb,
            secondaryContainerAlpha = secondaryContainerAlpha,
            onSecondaryContainerRgb = onSecondaryContainerRgb,
            tertiaryContainerRgb = tertiaryContainerRgb,
            onTertiaryContainerRgb = onTertiaryContainerRgb,
            backgroundRgb = backgroundRgb,
            backgroundVariantRgb = backgroundVariantRgb,
            smartbarRgb = smartbarRgb,
            smartbarAlpha = smartbarAlpha,
            surfaceRgb = surfaceRgb,
            surfaceAlpha = surfaceAlpha,
            surfaceVariantRgb = surfaceVariantRgb,
            surfaceVariantAlpha = surfaceVariantAlpha,
            spaceSurfaceRgb = spaceSurfaceRgb,
            spaceSurfaceAlpha = spaceSurfaceAlpha,
            panelSurfaceRgb = panelSurfaceRgb,
            keyBorderRgb = 0xFFFFFF,
            keyBorderAlpha = 0.18f,
            autoCommitSurfaceRgb = primaryContainerRgb,
            onAutoCommitSurfaceRgb = onPrimaryContainerRgb,
            popupSurfaceRgb = popupSurfaceRgb,
            focusedPopupSurfaceRgb = primaryContainerRgb,
            onBackgroundRgb = onBackgroundRgb,
            onSurfaceRgb = onSurfaceRgb,
            onSurfaceVariantRgb = onSurfaceVariantRgb,
        )
    }
}

private fun rgbAtTargetLuminance(hue: Float, saturation: Float, targetLuminance: Double): Int {
    val target = targetLuminance.coerceIn(0.0, 1.0)
    var lo = 0f
    var hi = 1f
    var best = hslToRgb(hue, saturation, 0.5f)
    var bestErr = Double.POSITIVE_INFINITY
    repeat(20) {
        val mid = (lo + hi) * 0.5f
        val candidate = hslToRgb(hue, saturation, mid)
        val lum = relativeLuminance(candidate)
        val err = abs(lum - target)
        if (err < bestErr) {
            bestErr = err
            best = candidate
        }
        if (lum < target) {
            lo = mid
        } else {
            hi = mid
        }
    }
    return best
}

private fun findDayAccentRgb(
    hue: Float,
    saturation: Float,
    panelSurfaceRgb: Int,
    backgroundRgb: Int,
): Int {
    // Search for the brightest lightness that keeps >= 4.8:1 against white (Enter key label)
    // and opaque panel surfaces, and >= 4.5:1 against opaque panel backgrounds.
    var lo = 0.06f
    var hi = 0.60f
    var best = hslToRgb(hue, saturation, lo)
    repeat(18) {
        val mid = (lo + hi) * 0.5f
        val candidate = hslToRgb(hue, saturation, mid)
        val vsWhite = contrastRatio(0xFFFFFF, candidate)
        val vsPanel = contrastRatio(candidate, panelSurfaceRgb)
        val vsBackground = contrastRatio(candidate, backgroundRgb)
        if (vsWhite >= 4.8 && vsPanel >= 4.8 && vsBackground >= 4.5) {
            best = candidate
            lo = mid
        } else {
            hi = mid
        }
    }
    return best
}

private fun findNightAccentRgb(
    hue: Float,
    saturation: Float,
    panelSurfaceRgb: Int,
): Int {
    // Search for the richest (lowest lightness) bright accent that keeps >= 4.8:1 against dark ink
    // (#111418, Enter key label) and opaque dark panel surfaces.
    var lo = 0.35f
    var hi = 0.90f
    var best = hslToRgb(hue, saturation, hi)
    repeat(18) {
        val mid = (lo + hi) * 0.5f
        val candidate = hslToRgb(hue, saturation, mid)
        val vsInk = contrastRatio(0x111418, candidate)
        val vsPanel = contrastRatio(candidate, panelSurfaceRgb)
        if (vsInk >= 4.8 && vsPanel >= 4.8) {
            best = candidate
            hi = mid
        } else {
            lo = mid
        }
    }
    return best
}

private fun findNightVariantRgb(hue: Float, saturation: Float, baseL: Float, onPrimary: Int): Int {
    val targetL = (baseL - 0.07f).coerceAtLeast(0.40f)
    val candidate = hslToRgb(hue, saturation, targetL)
    return if (contrastRatio(onPrimary, candidate) >= 4.8) {
        candidate
    } else {
        hslToRgb(hue, saturation, baseL)
    }
}

/**
 * Generates a unique, valid Akshar extension ID for a user photo theme from [randomHex].
 */
fun createPhotoThemeExtensionId(randomHex: String): String {
    val sanitized = randomHex.lowercase(Locale.ROOT).filter { it in '0'..'9' || it in 'a'..'f' }
    val suffix = if (sanitized.isEmpty()) "0" else sanitized.take(16)
    return "local.themes.photo.p$suffix"
}

/**
 * Picks a sensible default theme name that does not collide with [existingNames].
 */
fun suggestDefaultPhotoThemeName(baseName: String, existingNames: Set<String>): String {
    val trimmed = baseName.trim().ifEmpty { "My photo" }
    val normalizedExisting = existingNames.map { it.trim().lowercase(Locale.ROOT) }.toSet()
    if (trimmed.lowercase(Locale.ROOT) !in normalizedExisting) return trimmed
    var index = 2
    while ("$trimmed $index".lowercase(Locale.ROOT) in normalizedExisting) {
        index++
    }
    return "$trimmed $index"
}

@OptIn(ExperimentalSerializationApi::class)
private val PhotoStylesheetJson = Json {
    prettyPrint = true
    prettyPrintIndent = "  "
}

/**
 * Builds a complete Material 3 Expressive Snygg v2 stylesheet JSON string for a user photo theme.
 */
fun buildPhotoThemeStylesheetJson(
    imageRelativePath: String,
    palette: PhotoThemePalette,
): String {
    val normalizedRelPath = imageRelativePath.trimStart('/')
    val spacerRgba = formatRgba(palette.onBackgroundRgb, 0.22f)
    val incognitoRgba = formatRgba(palette.onBackgroundRgb, 0.08f)
    val disabledRgba = formatRgba(palette.onSurfaceVariantRgb, 0.35f)
    val functionCodesExpr = M3E_FUNCTION_KEY_CODES.joinToString(",")

    val root = buildJsonObject {
        put("\$schema", "https://schemas.florisboard.org/snygg/v2/stylesheet")
        putJsonObject("@defines") {
            put("--primary", formatHex6(palette.primaryRgb))
            put("--primary-variant", formatHex6(palette.primaryVariantRgb))
            put("--primary-container", formatHex6(palette.primaryContainerRgb))
            put("--on-primary-container", formatHex6(palette.onPrimaryContainerRgb))
            put("--secondary", formatHex6(palette.secondaryRgb))
            put("--secondary-variant", formatHex6(palette.secondaryVariantRgb))
            put(
                "--secondary-container",
                formatRgba(palette.secondaryContainerRgb, palette.secondaryContainerAlpha),
            )
            put("--on-secondary-container", formatHex6(palette.onSecondaryContainerRgb))
            put("--tertiary-container", formatHex6(palette.tertiaryContainerRgb))
            put("--on-tertiary-container", formatHex6(palette.onTertiaryContainerRgb))
            put("--background", formatHex6(palette.backgroundRgb))
            put("--background-variant", formatHex6(palette.backgroundVariantRgb))
            put("--smartbar-background", formatRgba(palette.smartbarRgb, palette.smartbarAlpha))
            put("--surface", formatRgba(palette.surfaceRgb, palette.surfaceAlpha))
            put("--surface-variant", formatRgba(palette.surfaceVariantRgb, palette.surfaceVariantAlpha))
            put("--space-surface", formatRgba(palette.spaceSurfaceRgb, palette.spaceSurfaceAlpha))
            put("--panel-surface", formatHex6(palette.panelSurfaceRgb))
            put("--key-border", formatRgba(palette.keyBorderRgb, palette.keyBorderAlpha))
            put("--auto-commit-surface", formatHex6(palette.autoCommitSurfaceRgb))
            put("--on-auto-commit-surface", formatHex6(palette.onAutoCommitSurfaceRgb))
            put("--popup-surface", formatHex6(palette.popupSurfaceRgb))
            put("--focused-popup-surface", formatHex6(palette.focusedPopupSurfaceRgb))
            put("--drag-marker", formatHex6(palette.primaryRgb))
            put("--spacer-color", spacerRgba)
            put("--one-hand-background", formatHex6(palette.backgroundVariantRgb))
            put("--one-hand-foreground", formatHex6(palette.onBackgroundRgb))
            put("--incognito-icon-color", incognitoRgba)
            put("--on-primary", formatHex6(palette.onPrimaryRgb))
            put("--on-background", formatHex6(palette.onBackgroundRgb))
            put("--on-background-disabled", disabledRgba)
            put("--on-surface", formatHex6(palette.onSurfaceRgb))
            put("--on-surface-variant", formatHex6(palette.onSurfaceVariantRgb))
            put("--shape", M3E_SHAPE_LETTER)
            put("--shape-variant", M3E_SHAPE_VARIANT)
            put("--shape-large", M3E_SHAPE_LARGE)
            put("--shape-full", M3E_SHAPE_FULL)
        }
        putJsonObject("window") {
            put("background", "var(--background)")
            put("foreground", "var(--on-background)")
            put("background-image", "uri(`flex:/$normalizedRelPath`)")
            put("content-scale", "crop")
        }
        putJsonObject("window[windowmode=`floating`]") {
            put("shadow-elevation", "8dp")
            put("shape", "var(--shape-large)")
        }
        putJsonObject("window-move-handle[windowmode=`fixed`]") {
            put("background", "var(--panel-surface)")
            put("foreground", "var(--primary)")
            put("font-size", "24sp")
            put("margin", "16dp 0dp")
            put("padding", "8dp")
            put("shape", "var(--shape-full)")
        }
        putJsonObject("window-resize-handle") {
            put("background", "var(--primary)")
        }
        putJsonObject("window-resize-action[windowmode=`fixed`]") {
            put("background", "var(--primary)")
            put("foreground", "var(--on-primary)")
            put("font-size", "24sp")
            put("padding", "8dp")
            put("shape", "var(--shape-full)")
        }
        putJsonObject("window-resize-action[windowmode=`floating`]") {
            put("background", "var(--panel-surface)")
            put("foreground", "var(--primary)")
            put("shape", "var(--shape-full)")
        }
        putJsonObject("floating-dock-to-fixed-indicator") {
            put("background", "var(--primary)")
        }
        putJsonObject("key") {
            put("background", "var(--surface)")
            put("foreground", "var(--on-surface)")
            put("font-size", "22sp")
            put("shape", "var(--shape)")
            put("clip", "no")
            put("border-color", "var(--key-border)")
            put("border-width", "0.75dp")
            put("shadow-elevation", "0dp")
            put("text-max-lines", "1")
        }
        putJsonObject("key:pressed") {
            put("background", "var(--primary-container)")
            put("foreground", "var(--on-primary-container)")
            put("shape", M3E_SHAPE_LETTER_PRESSED)
            put("border-width", "0dp")
        }
        putJsonObject("key[code=$functionCodesExpr]") {
            put("background", "var(--secondary-container)")
            put("foreground", "var(--on-secondary-container)")
            put("shape", "var(--shape-variant)")
        }
        putJsonObject("key[code=$functionCodesExpr]:pressed") {
            put("background", "var(--primary-container)")
            put("foreground", "var(--on-primary-container)")
            put("shape", "var(--shape-full)")
            put("border-width", "0dp")
        }
        putJsonObject("key[code=10]") {
            put("background", "var(--primary)")
            put("foreground", "var(--on-primary)")
            put("font-weight", "bold")
            put("shape", "var(--shape-full)")
            put("border-width", "0dp")
        }
        putJsonObject("key[code=10]:pressed") {
            put("background", "var(--primary-variant)")
            put("foreground", "var(--on-primary)")
            put("shape", "var(--shape-variant)")
            put("border-width", "0dp")
        }
        putJsonObject("key[code=32]") {
            put("background", "var(--space-surface)")
            put("foreground", "var(--on-surface-variant)")
            put("font-size", "12sp")
            put("shape", "var(--shape-full)")
            put("text-overflow", "ellipsis")
        }
        putJsonObject("key[code=32]:pressed") {
            put("background", "var(--primary-container)")
            put("foreground", "var(--on-primary-container)")
            put("shape", "var(--shape-variant)")
            put("border-width", "0dp")
        }
        putJsonObject("key[code=-201,-202,-203]") {
            put("font-size", "18sp")
        }
        putJsonObject("key[code=-204,-205]") {
            put("font-size", "12sp")
        }
        putJsonObject("key[code=-205]") {
            put("text-max-lines", "2")
        }
        putJsonObject("key[code=-11][shiftstate=`caps_lock`]") {
            put("background", "var(--tertiary-container)")
            put("foreground", "var(--on-tertiary-container)")
            put("shape", "var(--shape-full)")
            put("border-width", "0dp")
        }
        putJsonObject("key-hint") {
            put("background", "transparent")
            put("foreground", "var(--on-surface-variant)")
            put("font-family", "monospace")
            put("font-size", "12sp")
            put("padding", "2dp 2dp 3dp 1dp")
            put("text-max-lines", "1")
        }
        putJsonObject("key-popup-box") {
            put("background", "var(--popup-surface)")
            put("foreground", "var(--on-surface)")
            put("font-size", "22sp")
            put("shape", "var(--shape-variant)")
            put("clip", "no")
            put("shadow-elevation", "2dp")
        }
        putJsonObject("key-popup-element:focus") {
            put("background", "var(--primary-container)")
            put("foreground", "var(--on-primary-container)")
            put("shape", "var(--shape)")
        }
        putJsonObject("key-popup-element[code=-255]") {
            put("font-size", "18sp")
            put("text-max-lines", "1")
        }
        putJsonObject("key-popup-extended-indicator") {
            put("font-size", "16sp")
        }
        putJsonObject("smartbar") {
            put("background", "var(--smartbar-background)")
            put("font-size", "18sp")
        }
        putJsonObject("smartbar-shared-actions-toggle") {
            put("background", "var(--secondary-container)")
            put("foreground", "var(--on-secondary-container)")
            put("margin", "6dp")
            put("shape", "var(--shape-full)")
            put("border-color", "var(--key-border)")
            put("border-width", "0.75dp")
            put("shadow-elevation", "0dp")
        }
        putJsonObject("smartbar-extended-actions-toggle") {
            put("background", "transparent")
            put("foreground", "var(--on-background)")
            put("margin", "6dp")
            put("shape", "var(--shape-full)")
            put("shadow-elevation", "0dp")
        }
        putJsonObject("smartbar-action-key") {
            put("background", "transparent")
            put("foreground", "var(--on-background)")
            put("shape", "var(--shape-full)")
        }
        putJsonObject("smartbar-action-key:pressed") {
            put("background", "var(--primary-container)")
            put("foreground", "var(--on-primary-container)")
            put("shape", "var(--shape-full)")
        }
        putJsonObject("smartbar-action-key:disabled") {
            put("foreground", "var(--on-background-disabled)")
        }
        putJsonObject("smartbar-actions-overflow") {
            put("background", "var(--background)")
            put("foreground", "var(--on-background)")
            put("margin", "4dp")
        }
        putJsonObject("smartbar-actions-overflow-customize-button") {
            put("background", "var(--primary)")
            put("foreground", "var(--on-primary)")
            put("font-size", "14sp")
            put("font-weight", "bold")
            put("margin", "0dp 8dp 0dp 0dp")
            put("shape", "var(--shape-full)")
        }
        putJsonObject("smartbar-action-tile") {
            put("background", "var(--background-variant)")
            put("foreground", "var(--on-background)")
            put("font-size", "14sp")
            put("margin", "4dp")
            put("padding", "4dp")
            put("shape", "var(--shape-variant)")
            put("text-align", "center")
            put("text-max-lines", "2")
            put("text-overflow", "ellipsis")
        }
        putJsonObject("smartbar-action-tile:disabled") {
            put("foreground", "var(--on-background-disabled)")
        }
        putJsonObject("smartbar-action-tile-icon") {
            put("font-size", "24sp")
            put("margin", "0dp 0dp 0dp 8dp")
        }
        putJsonObject("smartbar-actions-editor") {
            put("background", "var(--background)")
            put("foreground", "var(--on-background)")
            put("shape", M3E_SHAPE_LARGE_TOP)
        }
        putJsonObject("smartbar-actions-editor-header") {
            put("background", "var(--panel-surface)")
            put("foreground", "var(--on-surface)")
            put("font-size", "16sp")
            put("text-max-lines", "1")
            put("text-overflow", "ellipsis")
        }
        putJsonObject("smartbar-actions-editor-header-button") {
            put("margin", "4dp")
            put("shape", "var(--shape-full)")
        }
        putJsonObject("smartbar-actions-editor-subheader") {
            put("foreground", "var(--secondary)")
            put("font-size", "16sp")
            put("font-weight", "bold")
            put("padding", "12dp 16dp 12dp 8dp")
            put("text-max-lines", "1")
            put("text-overflow", "ellipsis")
        }
        putJsonObject("smartbar-actions-editor-tile-grid") {
            put("margin", "4dp 0dp")
        }
        putJsonObject("smartbar-actions-editor-tile") {
            put("margin", "4dp")
            put("padding", "8dp")
            put("text-align", "center")
            put("text-max-lines", "2")
            put("text-overflow", "ellipsis")
        }
        putJsonObject("smartbar-actions-editor-tile[code=-999]") {
            put("foreground", "var(--on-background-disabled)")
        }
        putJsonObject("smartbar-actions-editor-tile[code=-991]") {
            put("foreground", "var(--drag-marker)")
        }
        putJsonObject("smartbar-candidate-word") {
            put("background", "transparent")
            put("foreground", "var(--on-background)")
            put("font-size", "15sp")
            put("margin", "4dp")
            put("padding", "8dp 0dp")
            put("shape", "var(--shape-full)")
            put("text-max-lines", "1")
            put("text-overflow", "ellipsis")
        }
        putJsonObject("smartbar-candidate-word:pressed") {
            put("background", "var(--primary-container)")
            put("foreground", "var(--on-primary-container)")
            put("shape", "var(--shape-full)")
        }
        putJsonObject("smartbar-candidate-word[auto-commit=1]") {
            put("background", "var(--primary-container)")
            put("foreground", "var(--on-primary-container)")
            put("font-weight", "bold")
            put("shape", "var(--shape-full)")
        }
        putJsonObject("smartbar-candidate-word[auto-commit=1]:pressed") {
            put("background", "var(--primary)")
            put("foreground", "var(--on-primary)")
            put("font-weight", "bold")
            put("shape", "var(--shape-full)")
        }
        putJsonObject("smartbar-candidate-word-secondary-text") {
            put("font-size", "8sp")
            put("margin", "0dp 2dp 0dp 0dp")
        }
        putJsonObject("smartbar-candidate-clip") {
            put("background", "transparent")
            put("foreground", "var(--on-background)")
            put("font-size", "14sp")
            put("margin", "4dp")
            put("padding", "8dp 0dp")
            put("shape", "var(--shape-full)")
            put("text-max-lines", "1")
            put("text-overflow", "ellipsis")
        }
        putJsonObject("smartbar-candidate-clip:pressed") {
            put("background", "var(--primary-container)")
            put("foreground", "var(--on-primary-container)")
            put("shape", "var(--shape-full)")
        }
        putJsonObject("smartbar-candidate-clip-icon") {
            put("margin", "0dp 0dp 4dp 0dp")
        }
        putJsonObject("smartbar-candidate-spacer") {
            put("foreground", "var(--spacer-color)")
        }
        putJsonObject("clipboard-header") {
            put("background", "var(--panel-surface)")
            put("foreground", "var(--on-surface)")
            put("font-size", "16sp")
        }
        putJsonObject("clipboard-header-button") {
            put("margin", "4dp")
            put("shape", "var(--shape-full)")
        }
        putJsonObject("clipboard-header-button:disabled") {
            put("foreground", "var(--on-background-disabled)")
        }
        putJsonObject("clipboard-header-text") {
            put("text-max-lines", "1")
            put("text-overflow", "ellipsis")
        }
        putJsonObject("clipboard-subheader") {
            put("font-size", "14sp")
            put("margin", "6dp 10dp 6dp 6dp")
        }
        putJsonObject("clipboard-content") {
            put("background", "var(--background)")
            put("foreground", "var(--on-background)")
            put("padding", "10dp 0dp")
        }
        putJsonObject("clipboard-filter-row") {
            put("background", "var(--background-variant)")
            put("foreground", "var(--on-background)")
            put("padding", "0dp 0dp 4dp 0dp")
            put("shape", "var(--shape-variant)")
        }
        putJsonObject("clipboard-filter-chip") {
            put("background", "var(--panel-surface)")
            put("foreground", "var(--on-surface)")
            put("margin", "4dp 4dp 0dp 4dp")
            put("padding", "8dp 4dp")
            put("shape", "var(--shape-full)")
        }
        putJsonObject("clipboard-filter-chip[state=`active`]") {
            put("background", "var(--primary-container)")
            put("foreground", "var(--on-primary-container)")
            put("font-weight", "bold")
            put("shape", "var(--shape-full)")
        }
        putJsonObject("clipboard-filter-chip-text") {
            put("margin", "4dp 0dp 0dp 0dp")
        }
        putJsonObject("clipboard-grid") {
            put("shape", "var(--shape-variant)")
        }
        putJsonObject("clipboard-item") {
            put("background", "var(--panel-surface)")
            put("foreground", "var(--on-surface)")
            put("font-size", "14sp")
            put("margin", "4dp")
            put("shape", "var(--shape-variant)")
            put("shadow-elevation", "0dp")
            put("text-max-lines", "10")
            put("text-overflow", "ellipsis")
        }
        putJsonObject("clipboard-item[type=`text`]") {
            put("padding", "12dp 8dp")
        }
        putJsonObject("clipboard-item-description") {
            put("font-size", "12sp")
            put("font-style", "italic")
        }
        putJsonObject("clipboard-item-popup") {
            put("background", "var(--panel-surface)")
            put("foreground", "var(--on-surface)")
            put("font-size", "14sp")
            put("margin", "4dp")
            put("shape", "var(--shape-variant)")
            put("shadow-elevation", "2dp")
        }
        putJsonObject("clipboard-item-popup[type=`text`]") {
            put("padding", "12dp 8dp")
        }
        putJsonObject("clipboard-item-timestamp") {
            put("font-size", "11sp")
            put("padding", "16dp 8dp")
        }
        putJsonObject("clipboard-item-actions") {
            put("background", "var(--panel-surface)")
            put("foreground", "var(--on-surface)")
            put("margin", "4dp")
            put("shape", "var(--shape-variant)")
            put("shadow-elevation", "2dp")
        }
        putJsonObject("clipboard-item-action") {
            put("font-size", "16sp")
            put("padding", "12dp")
        }
        putJsonObject("clipboard-item-action-text") {
            put("margin", "4dp 0dp 0dp 0dp")
        }
        putJsonObject("clipboard-clear-all-dialog") {
            put("background", "var(--panel-surface)")
            put("foreground", "var(--on-surface)")
            put("shape", "var(--shape-large)")
            put("shadow-elevation", "2dp")
        }
        putJsonObject("clipboard-clear-all-dialog-message") {
            put("padding", "16dp")
        }
        putJsonObject("clipboard-clear-all-dialog-buttons") {
            put("padding", "4dp")
        }
        putJsonObject("clipboard-clear-all-dialog-button") {
            put("background", "transparent")
            put("foreground", "var(--on-surface)")
            put("shape", "var(--shape-full)")
        }
        putJsonObject("clipboard-history-disabled-title") {
            put("font-weight", "bold")
        }
        putJsonObject("clipboard-history-disabled-message") {
            put("padding", "0dp 4dp 0dp 8dp")
        }
        putJsonObject("clipboard-history-disabled-button") {
            put("background", "var(--primary)")
            put("foreground", "var(--on-primary)")
            put("font-weight", "bold")
            put("shape", "var(--shape-full)")
        }
        putJsonObject("clipboard-history-locked-title") {
            put("font-weight", "bold")
            put("text-align", "center")
        }
        putJsonObject("clipboard-history-locked-message") {
            put("padding", "0dp 4dp 0dp 0dp")
            put("text-align", "center")
        }
        putJsonObject("extracted-landscape-input-layout") {
            put("background", "var(--background)")
        }
        putJsonObject("extracted-landscape-input-field") {
            put("background", "transparent")
            put("foreground", "var(--on-background)")
            put("font-size", "16sp")
            put("shape", "var(--shape-variant)")
            put("border-color", "var(--secondary)")
            put("border-width", "2dp")
        }
        putJsonObject("extracted-landscape-input-action") {
            put("background", "var(--primary)")
            put("foreground", "var(--on-primary)")
            put("font-weight", "bold")
            put("shape", "var(--shape-full)")
        }
        putJsonObject("glide-trail") {
            put("foreground", "var(--primary)")
        }
        putJsonObject("incognito-mode-indicator") {
            put("foreground", "var(--incognito-icon-color)")
        }
        putJsonObject("inline-autofill-chip") {
            put("background", "var(--panel-surface)")
            put("foreground", "var(--on-surface)")
            put("shape", "var(--shape-full)")
        }
        putJsonObject("media") {
            put("background", "var(--background)")
            put("foreground", "var(--on-background)")
        }
        putJsonObject("media-emoji-subheader") {
            put("font-weight", "bold")
            put("margin", "4dp")
        }
        putJsonObject("media-emoji-key") {
            put("background", "transparent")
            put("foreground", "var(--on-background)")
            put("font-size", "22sp")
            put("shape", "var(--shape)")
        }
        putJsonObject("media-emoji-key:pressed") {
            put("background", "var(--primary-container)")
            put("foreground", "var(--on-primary-container)")
            put("shape", "var(--shape-full)")
        }
        putJsonObject("media-emoji-key-popup-box") {
            put("background", "var(--popup-surface)")
            put("foreground", "var(--on-surface)")
            put("font-size", "22sp")
            put("shape", "var(--shape-variant)")
            put("clip", "no")
            put("shadow-elevation", "2dp")
        }
        putJsonObject("media-emoji-key-popup-element:focus") {
            put("background", "var(--primary-container)")
            put("foreground", "var(--on-primary-container)")
            put("shape", "var(--shape)")
        }
        putJsonObject("media-emoji-tab") {
            put("foreground", "var(--on-background)")
            put("shape", "var(--shape-full)")
        }
        putJsonObject("media-emoji-tab:focus") {
            put("background", "var(--primary-container)")
            put("foreground", "var(--on-primary-container)")
            put("shape", "var(--shape-full)")
        }
        putJsonObject("media-bottom-row-button") {
            put("padding", "16dp 0dp")
            put("shape", "var(--shape-full)")
        }
        putJsonObject("media-emoji-key-popup-extended-indicator") {
            put("foreground", "inherit")
        }
        putJsonObject("one-handed-panel") {
            put("background", "var(--one-hand-background)")
            put("foreground", "var(--one-hand-foreground)")
        }
        putJsonObject("one-handed-panel-button") {
            put("padding", "8dp")
            put("font-size", "24sp")
            put("background", "var(--panel-surface)")
            put("foreground", "var(--on-surface)")
            put("shape", "var(--shape-full)")
        }
        putJsonObject("subtype-panel") {
            put("background", "var(--background)")
            put("foreground", "var(--on-background)")
            put("shape", M3E_SHAPE_LARGE_TOP)
        }
        putJsonObject("subtype-panel-header") {
            put("background", "var(--panel-surface)")
            put("foreground", "var(--on-surface)")
            put("font-size", "18sp")
            put("padding", "12dp")
            put("text-align", "center")
            put("text-max-lines", "1")
            put("text-overflow", "ellipsis")
        }
        putJsonObject("subtype-panel-list-item") {
            put("font-size", "16sp")
            put("padding", "16dp")
        }
        putJsonObject("subtype-panel-list-item-icon-leading") {
            put("font-size", "24sp")
            put("padding", "0dp 0dp 16dp 0dp")
        }
        putJsonObject("subtype-panel-list-item-text") {
            put("text-max-lines", "1")
            put("text-overflow", "ellipsis")
        }
    }
    return PhotoStylesheetJson.encodeToString(root)
}

internal fun formatHex6(rgb: Int): String {
    return String.format(Locale.ROOT, "#%06X", rgb and 0xFFFFFF)
}

internal fun formatRgba(rgb: Int, alpha: Float): String {
    val r = (rgb ushr 16) and 0xFF
    val g = (rgb ushr 8) and 0xFF
    val b = rgb and 0xFF
    val clamped = alpha.coerceIn(0f, 1f)
    val aStr = if (clamped >= 0.995f) {
        "1.0"
    } else if (clamped <= 0.005f) {
        "0.0"
    } else {
        String.format(Locale.ROOT, "%.2f", clamped)
    }
    return "rgba($r, $g, $b, $aStr)"
}

private fun rgbToHsv(r: Int, g: Int, b: Int): Triple<Float, Float, Float> {
    val rf = r / 255f
    val gf = g / 255f
    val bf = b / 255f
    val maxC = max(rf, max(gf, bf))
    val minC = min(rf, min(gf, bf))
    val delta = maxC - minC
    val h = when {
        delta == 0f -> 0f
        maxC == rf -> 60f * (((gf - bf) / delta) % 6f)
        maxC == gf -> 60f * (((bf - rf) / delta) + 2f)
        else -> 60f * (((rf - gf) / delta) + 4f)
    }.let { if (it < 0f) it + 360f else it }
    val s = if (maxC == 0f) 0f else delta / maxC
    return Triple(h, s, maxC)
}

private fun rgbToHsl(rgb: Int): Triple<Float, Float, Float> {
    val rf = ((rgb ushr 16) and 0xFF) / 255f
    val gf = ((rgb ushr 8) and 0xFF) / 255f
    val bf = (rgb and 0xFF) / 255f
    val maxC = max(rf, max(gf, bf))
    val minC = min(rf, min(gf, bf))
    val delta = maxC - minC
    val l = (maxC + minC) * 0.5f
    val s = if (delta == 0f) 0f else delta / (1f - abs(2f * l - 1f))
    val h = when {
        delta == 0f -> 0f
        maxC == rf -> 60f * (((gf - bf) / delta) % 6f)
        maxC == gf -> 60f * (((bf - rf) / delta) + 2f)
        else -> 60f * (((rf - gf) / delta) + 4f)
    }.let { if (it < 0f) it + 360f else it }
    return Triple(h, s.coerceIn(0f, 1f), l.coerceIn(0f, 1f))
}

private fun hslToRgb(h: Float, s: Float, l: Float): Int {
    val hue = ((h % 360f) + 360f) % 360f
    val sat = s.coerceIn(0f, 1f)
    val light = l.coerceIn(0f, 1f)
    val c = (1f - abs(2f * light - 1f)) * sat
    val x = c * (1f - abs((hue / 60f) % 2f - 1f))
    val m = light - c * 0.5f
    val (r1, g1, b1) = when {
        hue < 60f -> Triple(c, x, 0f)
        hue < 120f -> Triple(x, c, 0f)
        hue < 180f -> Triple(0f, c, x)
        hue < 240f -> Triple(0f, x, c)
        hue < 300f -> Triple(x, 0f, c)
        else -> Triple(c, 0f, x)
    }
    val r = ((r1 + m) * 255f).roundToInt().coerceIn(0, 255)
    val g = ((g1 + m) * 255f).roundToInt().coerceIn(0, 255)
    val b = ((b1 + m) * 255f).roundToInt().coerceIn(0, 255)
    return (r shl 16) or (g shl 8) or b
}
