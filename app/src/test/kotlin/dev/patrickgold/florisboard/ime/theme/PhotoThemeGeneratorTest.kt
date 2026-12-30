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

import org.florisboard.lib.snygg.SnyggStylesheet
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PhotoThemeGeneratorTest {

    @Test
    fun `validatePhotoDimensions rejects empty huge and invalid images`() {
        assertNull(validatePhotoDimensions(width = 4000, height = 3000, fileSizeBytes = 4_000_000L))
        assertNull(validatePhotoDimensions(width = 1080, height = 720, fileSizeBytes = null))

        assertEquals(PhotoValidationError.UNREADABLE, validatePhotoDimensions(100, 100, fileSizeBytes = 0L))
        assertEquals(
            PhotoValidationError.TOO_LARGE,
            validatePhotoDimensions(100, 100, fileSizeBytes = MAX_PHOTO_FILE_BYTES + 1),
        )
        assertEquals(PhotoValidationError.UNREADABLE, validatePhotoDimensions(0, 100, fileSizeBytes = 1000L))
        assertEquals(PhotoValidationError.UNREADABLE, validatePhotoDimensions(100, -1, fileSizeBytes = 1000L))
        assertEquals(PhotoValidationError.TOO_LARGE, validatePhotoDimensions(MAX_PHOTO_INPUT_DIMENSION + 1, 100, 1000L))
        assertEquals(PhotoValidationError.TOO_LARGE, validatePhotoDimensions(12_000, 10_000, 1000L))
    }

    @Test
    fun `computePhotoSampleSize produces powers of two bounding longest edge`() {
        assertEquals(1, computePhotoSampleSize(1080, 720, maxDimension = 2160))
        assertEquals(1, computePhotoSampleSize(2160, 1440, maxDimension = 2160))
        assertEquals(2, computePhotoSampleSize(4000, 3000, maxDimension = 2160))
        assertEquals(4, computePhotoSampleSize(8000, 6000, maxDimension = 2160))
        assertEquals(8, computePhotoSampleSize(16000, 9000, maxDimension = 2160))
    }

    @Test
    fun `exifTransformForOrientation maps all 8 EXIF orientations accurately`() {
        assertEquals(ExifTransform(0, false), exifTransformForOrientation(EXIF_ORIENTATION_NORMAL))
        assertEquals(ExifTransform(0, true), exifTransformForOrientation(EXIF_ORIENTATION_FLIP_HORIZONTAL))
        assertEquals(ExifTransform(180, false), exifTransformForOrientation(EXIF_ORIENTATION_ROTATE_180))
        assertEquals(ExifTransform(180, true), exifTransformForOrientation(EXIF_ORIENTATION_FLIP_VERTICAL))
        assertEquals(ExifTransform(90, true), exifTransformForOrientation(EXIF_ORIENTATION_TRANSPOSE))
        assertEquals(ExifTransform(90, false), exifTransformForOrientation(EXIF_ORIENTATION_ROTATE_90))
        assertEquals(ExifTransform(270, true), exifTransformForOrientation(EXIF_ORIENTATION_TRANSVERSE))
        assertEquals(ExifTransform(270, false), exifTransformForOrientation(EXIF_ORIENTATION_ROTATE_270))
        assertTrue(exifTransformForOrientation(0).isIdentity)
    }

    @Test
    fun `clampPhotoTransform and computePhotoCropRect stay within image bounds`() {
        // Portrait photo (1000x2000) inside 16:10 viewport (320x200)
        val clampedZoom = clampPhotoTransform(1000, 2000, 320f, 200f, zoom = 10f, offsetX = 5000f, offsetY = -5000f)
        assertEquals(MAX_PHOTO_ZOOM, clampedZoom.zoom)

        val clampedBase = clampPhotoTransform(1000, 2000, 320f, 200f, zoom = 1f, offsetX = 100f, offsetY = 999f)
        assertEquals(0f, clampedBase.offsetX) // width fits exactly at zoom 1
        assertTrue(clampedBase.offsetY > 0f)

        // Centered crop at zoom 1 on portrait image covers full width and 625px height (1000 / 1.6)
        val centered = computePhotoCropRect(
            1000,
            2000,
            320f,
            200f,
            PhotoTransform(zoom = 1f, offsetX = 0f, offsetY = 0f),
        )
        assertEquals(0, centered.left)
        assertEquals(1000, centered.right)
        assertEquals(625, centered.height)

        // Extreme pan stays strictly inside [0..1000] x [0..2000]
        val extreme = computePhotoCropRect(
            1000,
            2000,
            320f,
            200f,
            PhotoTransform(zoom = 2.5f, offsetX = 9999f, offsetY = -9999f),
        )
        assertTrue(extreme.left >= 0 && extreme.right <= 1000 && extreme.left < extreme.right)
        assertTrue(extreme.top >= 0 && extreme.bottom <= 2000 && extreme.top < extreme.bottom)

        // NaN inputs never crash
        val safeNan = clampPhotoTransform(
            1000,
            1000,
            320f,
            200f,
            Float.NaN,
            Float.POSITIVE_INFINITY,
            Float.NEGATIVE_INFINITY,
        )
        assertEquals(MIN_PHOTO_ZOOM, safeNan.zoom)
        assertEquals(0f, safeNan.offsetX)
        assertEquals(0f, safeNan.offsetY)
    }

    @Test
    fun `computePhotoOutputSize caps width at 1080 and never upscales`() {
        assertEquals(1080 to 675, computePhotoOutputSize(2160, 1350))
        assertEquals(800 to 500, computePhotoOutputSize(800, 500))
        val (w, h) = computePhotoOutputSize(4000, 2500)
        assertTrue(w <= PHOTO_THEME_OUTPUT_WIDTH)
        assertEquals(1080, w)
        assertEquals(675, h)
    }

    @Test
    fun `extractAccentColorRgb finds dominant vivid color and falls back on monochrome`() {
        val bluePixels = IntArray(64) { 0xFF1D6CE0.toInt() }
        val extractedBlue = extractAccentColorRgb(bluePixels)
        assertEquals(0x1D6CE0, extractedBlue)

        val greyPixels = IntArray(64) { 0xFF777777.toInt() }
        assertEquals(PHOTO_THEME_DEFAULT_ACCENT_RGB, extractAccentColorRgb(greyPixels))
        assertEquals(PHOTO_THEME_DEFAULT_ACCENT_RGB, extractAccentColorRgb(IntArray(0)))
    }

    @Test
    fun `buildPhotoThemePalette guarantees WCAG AA contrast on any photo for day and night`() {
        val extremeSeeds = listOf(
            0x000000,
            0xFFFFFF,
            0x808080,
            0xFF0000,
            0x00FF00,
            0x0000FF,
            0xFFFF00,
            0x00FFFF,
            0xFF00FF,
            0xFFA500,
            0xC8102E,
            0x1F5FA8,
        )

        for (seed in extremeSeeds) {
            for (isNight in listOf(false, true)) {
                val p = buildPhotoThemePalette(seedRgb = seed, isNight = isNight)
                val label = "seed=${formatHex6(seed)} isNight=$isNight"

                assertTrue(
                    worstCaseContrastRatio(p.onSurfaceRgb, p.surfaceRgb, p.surfaceAlpha) >= 4.5,
                    "Key label failed WCAG AA ($label)",
                )
                assertTrue(
                    worstCaseContrastRatio(p.onSurfaceVariantRgb, p.surfaceRgb, p.surfaceAlpha) >= 4.5,
                    "Key hint failed WCAG AA ($label)",
                )
                assertTrue(
                    worstCaseContrastRatio(p.onSurfaceRgb, p.surfaceVariantRgb, p.surfaceVariantAlpha) >= 4.5,
                    "Pressed key failed WCAG AA ($label)",
                )
                assertTrue(
                    worstCaseContrastRatio(p.onBackgroundRgb, p.smartbarRgb, p.smartbarAlpha) >= 4.5,
                    "Smartbar text failed WCAG AA ($label)",
                )
                assertTrue(
                    contrastRatio(p.onPrimaryRgb, p.primaryRgb) >= 4.5,
                    "Primary button label failed WCAG AA ($label)",
                )
                assertTrue(
                    contrastRatio(p.onPrimaryRgb, p.primaryVariantRgb) >= 4.5,
                    "Primary pressed label failed WCAG AA ($label)",
                )
                assertTrue(
                    worstCaseContrastRatio(p.primaryRgb, p.surfaceRgb, p.surfaceAlpha) >= 4.5,
                    "Primary foreground on surface failed WCAG AA ($label)",
                )
                assertTrue(
                    contrastRatio(p.onAutoCommitSurfaceRgb, p.autoCommitSurfaceRgb) >= 4.5,
                    "Auto-commit chip failed WCAG AA ($label)",
                )
                assertTrue(
                    contrastRatio(p.onSurfaceRgb, p.popupSurfaceRgb) >= 4.5,
                    "Popup label failed WCAG AA ($label)",
                )
                assertTrue(
                    contrastRatio(p.onSurfaceRgb, p.focusedPopupSurfaceRgb) >= 4.5,
                    "Focused popup label failed WCAG AA ($label)",
                )
            }
        }
    }

    @Test
    fun `buildPhotoThemeStylesheetJson emits valid Snygg v2 stylesheets for day and night`() {
        for (isNight in listOf(false, true)) {
            val palette = buildPhotoThemePalette(seedRgb = 0x2E7D32, isNight = isNight)
            val json = buildPhotoThemeStylesheetJson(PHOTO_THEME_IMAGE_REL_PATH, palette)
            assertTrue(json.contains("uri(`flex:/images/photo.jpg`)"))
            assertTrue(json.contains("\"content-scale\": \"crop\""))
            val parsed = SnyggStylesheet.fromJson(json)
            assertTrue(
                parsed.isSuccess,
                "Failed to parse generated stylesheet (isNight=$isNight): ${parsed.exceptionOrNull()}",
            )
        }
    }

    @Test
    fun `createPhotoThemeExtensionId and suggestDefaultPhotoThemeName produce valid unique outputs`() {
        val metaIdRegex = """^[a-z][a-z0-9_]*(\.[a-z0-9][a-z0-9_]*)*$""".toRegex()
        val id = createPhotoThemeExtensionId("A1B2C3D4E5F6")
        assertEquals("local.themes.photo.pa1b2c3d4e5f6", id)
        assertTrue(metaIdRegex.matches(id))

        assertEquals("My photo", suggestDefaultPhotoThemeName("My photo", emptySet()))
        assertEquals("My photo 2", suggestDefaultPhotoThemeName("My photo", setOf("my photo")))
        assertEquals("My photo 3", suggestDefaultPhotoThemeName("My photo", setOf("My photo", "My photo 2")))
    }
}
