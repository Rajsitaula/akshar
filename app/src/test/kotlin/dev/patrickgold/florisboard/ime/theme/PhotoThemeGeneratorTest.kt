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

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.florisboard.lib.snygg.SnyggStylesheet
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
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
        val ranges = listOf(
            PhotoLuminanceRange.FULL,
            PhotoLuminanceRange(0.0, 0.0),
            PhotoLuminanceRange(1.0, 1.0),
            PhotoLuminanceRange(0.215, 0.215),
        )

        for (seed in extremeSeeds) {
            for (range in ranges) {
                for (isNight in listOf(false, true)) {
                    val p = buildPhotoThemePalette(seedRgb = seed, isNight = isNight, luminanceRange = range)
                    val label = "seed=${formatHex6(seed)} isNight=$isNight range=$range"

                    assertTrue(
                        p.surfaceAlpha in PHOTO_MIN_SURFACE_ALPHA..PHOTO_HARD_MAX_SURFACE_ALPHA,
                        "Surface alpha out of bounds ($label): ${p.surfaceAlpha}",
                    )
                    assertTrue(
                        p.smartbarAlpha in PHOTO_MIN_SURFACE_ALPHA..PHOTO_HARD_MAX_SURFACE_ALPHA,
                        "Smartbar alpha out of bounds ($label): ${p.smartbarAlpha}",
                    )
                    assertTrue(
                        worstCaseContrastOverLuminanceRange(
                            p.onSurfaceRgb,
                            p.surfaceRgb,
                            p.surfaceAlpha,
                            range,
                        ) >= PHOTO_WCAG_AA_CONTRAST,
                        "Key label failed WCAG AA ($label)",
                    )
                    assertTrue(
                        worstCaseContrastOverLuminanceRange(
                            p.onSurfaceVariantRgb,
                            p.surfaceRgb,
                            p.surfaceAlpha,
                            range,
                        ) >= PHOTO_WCAG_AA_CONTRAST,
                        "Key hint failed WCAG AA ($label)",
                    )
                    assertTrue(
                        worstCaseContrastOverLuminanceRange(
                            p.onSurfaceRgb,
                            p.surfaceVariantRgb,
                            p.surfaceVariantAlpha,
                            range,
                        ) >= PHOTO_WCAG_AA_CONTRAST,
                        "Pressed key failed WCAG AA ($label)",
                    )
                    assertTrue(
                        worstCaseContrastOverLuminanceRange(
                            p.onBackgroundRgb,
                            p.smartbarRgb,
                            p.smartbarAlpha,
                            range,
                        ) >= PHOTO_WCAG_AA_CONTRAST,
                        "Smartbar text failed WCAG AA ($label)",
                    )
                    assertTrue(
                        contrastRatio(p.onPrimaryRgb, p.primaryRgb) >= PHOTO_WCAG_AA_CONTRAST,
                        "Enter key / primary label failed WCAG AA ($label)",
                    )
                    assertTrue(
                        contrastRatio(p.onPrimaryRgb, p.primaryVariantRgb) >= PHOTO_WCAG_AA_CONTRAST,
                        "Pressed Enter key label failed WCAG AA ($label)",
                    )
                    assertTrue(
                        contrastRatio(p.primaryRgb, p.panelSurfaceRgb) >= PHOTO_WCAG_AA_CONTRAST,
                        "Primary accent on opaque panel surface failed WCAG AA ($label)",
                    )
                    assertTrue(
                        contrastRatio(p.primaryRgb, p.backgroundRgb) >= PHOTO_WCAG_AA_CONTRAST,
                        "Primary accent on opaque background failed WCAG AA ($label)",
                    )
                    assertTrue(
                        worstCaseContrastOverLuminanceRange(
                            p.secondaryRgb,
                            p.surfaceRgb,
                            p.surfaceAlpha,
                            range,
                        ) >= PHOTO_WCAG_AA_CONTRAST,
                        "Secondary caps-lock indicator on key failed WCAG AA ($label)",
                    )
                    assertTrue(
                        contrastRatio(p.onAutoCommitSurfaceRgb, p.autoCommitSurfaceRgb) >= PHOTO_WCAG_AA_CONTRAST,
                        "Auto-commit chip failed WCAG AA ($label)",
                    )
                    assertTrue(
                        contrastRatio(p.onSurfaceRgb, p.panelSurfaceRgb) >= PHOTO_WCAG_AA_CONTRAST,
                        "Opaque panel surface text failed WCAG AA ($label)",
                    )
                    assertTrue(
                        contrastRatio(p.onSurfaceRgb, p.popupSurfaceRgb) >= PHOTO_WCAG_AA_CONTRAST,
                        "Popup label failed WCAG AA ($label)",
                    )
                    assertTrue(
                        contrastRatio(p.onSurfaceRgb, p.focusedPopupSurfaceRgb) >= PHOTO_WCAG_AA_CONTRAST,
                        "Focused popup label failed WCAG AA ($label)",
                    )
                }
            }
        }
    }

    @Test
    fun `adaptive opacity adapts to black white half-and-half and mid-grey photos`() {
        val blackPixels = IntArray(200) { 0xFF000000.toInt() }
        val whitePixels = IntArray(200) { 0xFFFFFFFF.toInt() }
        val halfPixels = IntArray(200) { i -> if (i < 100) 0xFF000000.toInt() else 0xFFFFFFFF.toInt() }
        val midGreyPixels = IntArray(200) { 0xFF808080.toInt() }

        val blackRange = computeLuminanceRange(blackPixels, dim = 0f)
        val whiteRange = computeLuminanceRange(whitePixels, dim = 0f)
        val halfRange = computeLuminanceRange(halfPixels, dim = 0f)
        val greyRange = computeLuminanceRange(midGreyPixels, dim = 0f)

        val dayBlack = buildPhotoThemePalette(PHOTO_THEME_DEFAULT_ACCENT_RGB, isNight = false, blackRange)
        val nightBlack = buildPhotoThemePalette(PHOTO_THEME_DEFAULT_ACCENT_RGB, isNight = true, blackRange)
        assertEquals(PHOTO_MIN_SURFACE_ALPHA, nightBlack.surfaceAlpha)
        assertEquals(PHOTO_MIN_SURFACE_ALPHA, nightBlack.smartbarAlpha)
        assertTrue(dayBlack.surfaceAlpha > PHOTO_MIN_SURFACE_ALPHA)
        assertTrue(dayBlack.surfaceAlpha <= PHOTO_PREFERRED_MAX_SURFACE_ALPHA)

        val dayWhite = buildPhotoThemePalette(PHOTO_THEME_DEFAULT_ACCENT_RGB, isNight = false, whiteRange)
        val nightWhite = buildPhotoThemePalette(PHOTO_THEME_DEFAULT_ACCENT_RGB, isNight = true, whiteRange)
        assertEquals(PHOTO_MIN_SURFACE_ALPHA, dayWhite.surfaceAlpha)
        assertEquals(PHOTO_MIN_SURFACE_ALPHA, dayWhite.smartbarAlpha)
        assertTrue(nightWhite.surfaceAlpha > PHOTO_MIN_SURFACE_ALPHA)
        assertTrue(nightWhite.surfaceAlpha <= PHOTO_PREFERRED_MAX_SURFACE_ALPHA)

        val dayHalf = buildPhotoThemePalette(PHOTO_THEME_DEFAULT_ACCENT_RGB, isNight = false, halfRange)
        val nightHalf = buildPhotoThemePalette(PHOTO_THEME_DEFAULT_ACCENT_RGB, isNight = true, halfRange)
        assertEquals(dayBlack.surfaceAlpha, dayHalf.surfaceAlpha)
        assertEquals(nightWhite.surfaceAlpha, nightHalf.surfaceAlpha)

        val dayGrey = buildPhotoThemePalette(PHOTO_THEME_DEFAULT_ACCENT_RGB, isNight = false, greyRange)
        val nightGrey = buildPhotoThemePalette(PHOTO_THEME_DEFAULT_ACCENT_RGB, isNight = true, greyRange)
        assertTrue(dayGrey.surfaceAlpha < dayBlack.surfaceAlpha)
        assertEquals(PHOTO_MIN_SURFACE_ALPHA, nightGrey.surfaceAlpha)

        // Verify exact WCAG AA on actual pixel colors (including saturated primaries)
        val saturatedColors = listOf(0xFF0000, 0x00FF00, 0x0000FF, 0xFFFF00, 0x808080, 0x000000, 0xFFFFFF)
        for (color in saturatedColors) {
            val singlePixelRange = computeLuminanceRange(IntArray(64) { (0xFF shl 24) or color }, dim = 0f)
            for (isNight in listOf(false, true)) {
                val p = buildPhotoThemePalette(PHOTO_THEME_DEFAULT_ACCENT_RGB, isNight, singlePixelRange)
                val keyBg = compositeOver(p.surfaceRgb, p.surfaceAlpha, color)
                val sbBg = compositeOver(p.smartbarRgb, p.smartbarAlpha, color)
                assertTrue(
                    contrastRatio(p.onSurfaceRgb, keyBg) >= PHOTO_WCAG_AA_CONTRAST,
                    "Key label failed actual-pixel WCAG AA on ${formatHex6(color)} isNight=$isNight",
                )
                assertTrue(
                    contrastRatio(p.onSurfaceVariantRgb, keyBg) >= PHOTO_WCAG_AA_CONTRAST,
                    "Key hint failed actual-pixel WCAG AA on ${formatHex6(color)} isNight=$isNight",
                )
                assertTrue(
                    contrastRatio(p.onBackgroundRgb, sbBg) >= PHOTO_WCAG_AA_CONTRAST,
                    "Smartbar text failed actual-pixel WCAG AA on ${formatHex6(color)} isNight=$isNight",
                )
            }
        }
    }

    @Test
    fun `higher dim never increases night key or smartbar opacity`() {
        val photos = mapOf(
            "black" to IntArray(200) { 0xFF000000.toInt() },
            "white" to IntArray(200) { 0xFFFFFFFF.toInt() },
            "half" to IntArray(200) { i -> if (i < 100) 0xFF000000.toInt() else 0xFFFFFFFF.toInt() },
            "midGrey" to IntArray(200) { 0xFF808080.toInt() },
            "brightCyan" to IntArray(200) { 0xFF33E6FF.toInt() },
        )
        val dims = listOf(0.0f, 0.15f, 0.30f, 0.45f, 0.60f, 0.75f, 0.85f)

        for ((name, pixels) in photos) {
            var prevKeyAlpha = Float.POSITIVE_INFINITY
            var prevSmartbarAlpha = Float.POSITIVE_INFINITY
            for (dim in dims) {
                val range = computeLuminanceRange(pixels, dim = dim)
                val night = buildPhotoThemePalette(PHOTO_THEME_DEFAULT_ACCENT_RGB, isNight = true, range)
                assertTrue(
                    night.surfaceAlpha <= prevKeyAlpha,
                    "Night key opacity increased on $name at dim=$dim (${night.surfaceAlpha} > $prevKeyAlpha)",
                )
                assertTrue(
                    night.smartbarAlpha <= prevSmartbarAlpha,
                    "Night smartbar opacity increased on $name at dim=$dim " +
                        "(${night.smartbarAlpha} > $prevSmartbarAlpha)",
                )
                prevKeyAlpha = night.surfaceAlpha
                prevSmartbarAlpha = night.smartbarAlpha

                // Also verify WCAG AA still holds on the dimmed photo for both day and night
                val day = buildPhotoThemePalette(PHOTO_THEME_DEFAULT_ACCENT_RGB, isNight = false, range)
                for (palette in listOf(day, night)) {
                    assertTrue(
                        worstCaseContrastOverLuminanceRange(
                            palette.onSurfaceRgb,
                            palette.surfaceRgb,
                            palette.surfaceAlpha,
                            range,
                        ) >= PHOTO_WCAG_AA_CONTRAST,
                    )
                    assertTrue(
                        worstCaseContrastOverLuminanceRange(
                            palette.onSurfaceVariantRgb,
                            palette.surfaceRgb,
                            palette.surfaceAlpha,
                            range,
                        ) >= PHOTO_WCAG_AA_CONTRAST,
                    )
                    assertTrue(
                        worstCaseContrastOverLuminanceRange(
                            palette.onBackgroundRgb,
                            palette.smartbarRgb,
                            palette.smartbarAlpha,
                            range,
                        ) >= PHOTO_WCAG_AA_CONTRAST,
                    )
                }
            }
        }

        // Specifically verify dimming a bright white photo actually lowers night key opacity
        val nightWhite0 = buildPhotoThemePalette(
            PHOTO_THEME_DEFAULT_ACCENT_RGB,
            isNight = true,
            computeLuminanceRange(photos.getValue("white"), dim = 0.0f),
        )
        val nightWhite35 = buildPhotoThemePalette(
            PHOTO_THEME_DEFAULT_ACCENT_RGB,
            isNight = true,
            computeLuminanceRange(photos.getValue("white"), dim = 0.35f),
        )
        val nightWhite50 = buildPhotoThemePalette(
            PHOTO_THEME_DEFAULT_ACCENT_RGB,
            isNight = true,
            computeLuminanceRange(photos.getValue("white"), dim = 0.50f),
        )
        assertTrue(nightWhite35.surfaceAlpha < nightWhite0.surfaceAlpha)
        assertTrue(nightWhite50.surfaceAlpha <= nightWhite35.surfaceAlpha)
        assertEquals(PHOTO_MIN_SURFACE_ALPHA, nightWhite50.surfaceAlpha)
    }

    @Test
    fun `chooseAdaptiveSurfaceAlpha allows headroom up to 0_92 and ignores 1 percent outlier`() {
        // Muted foreground needing > 0.86 opacity over black reaches into (0.86, 0.92]
        val neededAlpha = chooseAdaptiveSurfaceAlpha(
            surfaceRgb = 0xFFFFFF,
            foregroundRgbs = listOf(0x5E6676),
            luminanceRange = PhotoLuminanceRange(0.0, 0.0),
        )
        assertTrue(neededAlpha > PHOTO_PREFERRED_MAX_SURFACE_ALPHA, "Expected > 0.86, got $neededAlpha")
        assertTrue(neededAlpha <= PHOTO_HARD_MAX_SURFACE_ALPHA, "Expected <= 0.92, got $neededAlpha")

        // Impossible contrast still caps cleanly at hard max 0.92
        val capped = chooseAdaptiveSurfaceAlpha(
            surfaceRgb = 0xFFFFFF,
            foregroundRgbs = listOf(0xCCCCCC),
            luminanceRange = PhotoLuminanceRange(0.0, 0.0),
        )
        assertEquals(PHOTO_HARD_MAX_SURFACE_ALPHA, capped)

        // 1% hot white pixel on a black photo is trimmed by 2nd-98th percentile
        val mostlyBlack = IntArray(100) { i -> if (i == 0) 0xFFFFFFFF.toInt() else 0xFF000000.toInt() }
        val trimmedRange = computeLuminanceRange(mostlyBlack, dim = 0f)
        assertEquals(0.0, trimmedRange.maxLuminance)

        // Crop panning across a split grid updates sampled luminance range
        val gridW = 20
        val gridH = 10
        val splitPixels = IntArray(gridW * gridH) { idx ->
            val x = idx % gridW
            if (x < gridW / 2) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
        }
        val grid = PhotoSampleGrid(gridW, gridH, splitPixels)
        val leftRange = sampleCroppedLuminanceRange(
            grid = grid,
            imageWidth = 2000,
            imageHeight = 1000,
            cropRect = PhotoCropRect(0, 0, 900, 1000),
            dim = 0f,
        )
        val rightRange = sampleCroppedLuminanceRange(
            grid = grid,
            imageWidth = 2000,
            imageHeight = 1000,
            cropRect = PhotoCropRect(1100, 0, 2000, 1000),
            dim = 0f,
        )
        assertEquals(0.0, leftRange.maxLuminance)
        assertEquals(1.0, rightRange.minLuminance)
    }

    @Test
    fun `buildPhotoThemeStylesheetJson emits valid Snygg v2 with zero key shadows and opaque panels`() {
        val allowedTranslucentSurfaceRules = setOf(
            "key",
            "key[code=32]",
            "smartbar-shared-actions-toggle",
            "smartbar-action-key:pressed",
            "smartbar-candidate-word:pressed",
            "smartbar-candidate-clip:pressed",
        )
        val expectedOpaquePanelSurfaceRules = setOf(
            "window-move-handle[windowmode=`fixed`]",
            "window-resize-action[windowmode=`floating`]",
            "smartbar-actions-editor-header",
            "clipboard-header",
            "clipboard-filter-chip",
            "clipboard-item",
            "clipboard-item-popup",
            "clipboard-item-actions",
            "clipboard-clear-all-dialog",
            "inline-autofill-chip",
            "media-emoji-key:pressed",
            "one-handed-panel-button",
            "subtype-panel-header",
        )

        for (isNight in listOf(false, true)) {
            val range = if (isNight) PhotoLuminanceRange(0.0, 0.2) else PhotoLuminanceRange(0.8, 1.0)
            val palette = buildPhotoThemePalette(seedRgb = 0x2E7D32, isNight = isNight, luminanceRange = range)
            val json = buildPhotoThemeStylesheetJson(PHOTO_THEME_IMAGE_REL_PATH, palette)
            assertTrue(json.contains("uri(`flex:/images/photo.jpg`)"))
            assertTrue(json.contains("\"content-scale\": \"crop\""))

            val parsed = SnyggStylesheet.fromJson(json)
            assertTrue(
                parsed.isSuccess,
                "Failed to parse generated stylesheet (isNight=$isNight): ${parsed.exceptionOrNull()}",
            )

            val root = Json.parseToJsonElement(json).jsonObject
            val defines = root["@defines"]!!.jsonObject
            val panelSurfaceDef = defines["--panel-surface"]!!.jsonPrimitive.content
            assertTrue(
                panelSurfaceDef.matches(Regex("^#[0-9A-F]{6}$")),
                "Expected opaque 6-digit hex --panel-surface, got $panelSurfaceDef",
            )
            assertTrue(defines.containsKey("--key-border"))

            // Translucent keys and shared-actions toggle must disable elevation shadows and draw a subtle border
            val keyRule = root["key"]!!.jsonObject
            assertEquals("0dp", keyRule["shadow-elevation"]!!.jsonPrimitive.content)
            assertEquals("var(--key-border)", keyRule["border-color"]!!.jsonPrimitive.content)
            assertEquals("0.75dp", keyRule["border-width"]!!.jsonPrimitive.content)

            val enterRule = root["key[code=10]"]!!.jsonObject
            assertEquals("var(--primary)", enterRule["background"]!!.jsonPrimitive.content)
            assertEquals("var(--on-primary)", enterRule["foreground"]!!.jsonPrimitive.content)
            assertEquals("0dp", enterRule["border-width"]!!.jsonPrimitive.content)

            val toggleRule = root["smartbar-shared-actions-toggle"]!!.jsonObject
            assertEquals("0dp", toggleRule["shadow-elevation"]!!.jsonPrimitive.content)
            assertEquals("var(--key-border)", toggleRule["border-color"]!!.jsonPrimitive.content)
            assertEquals("0.75dp", toggleRule["border-width"]!!.jsonPrimitive.content)

            // Every panel/popup/control uses opaque --panel-surface instead of translucent --surface
            for (ruleName in expectedOpaquePanelSurfaceRules) {
                val bg = root[ruleName]!!.jsonObject["background"]!!.jsonPrimitive.content
                assertEquals("var(--panel-surface)", bg, "Rule $ruleName must use opaque --panel-surface")
            }

            // Opaque containers for panels & popups
            assertEquals(
                "var(--background)",
                root["clipboard-content"]!!.jsonObject["background"]!!.jsonPrimitive.content,
            )
            assertEquals(
                "var(--background)",
                root["media"]!!.jsonObject["background"]!!.jsonPrimitive.content,
            )
            assertEquals(
                "var(--background)",
                root["smartbar-actions-overflow"]!!.jsonObject["background"]!!.jsonPrimitive.content,
            )
            assertEquals(
                "var(--popup-surface)",
                root["key-popup-box"]!!.jsonObject["background"]!!.jsonPrimitive.content,
            )
            assertEquals(
                "var(--popup-surface)",
                root["media-emoji-key-popup-box"]!!.jsonObject["background"]!!.jsonPrimitive.content,
            )

            // Verify no unexpected rule still references translucent var(--surface)
            for ((ruleName, elem) in root) {
                if (ruleName == "\$schema" || ruleName == "@defines") continue
                val bg = elem.jsonObject["background"]?.jsonPrimitive?.content
                if (bg == "var(--surface)") {
                    assertTrue(
                        ruleName in allowedTranslucentSurfaceRules,
                        "Unexpected rule using translucent var(--surface): $ruleName",
                    )
                }
                assertFalse(
                    bg == "var(--surface)" && ruleName in expectedOpaquePanelSurfaceRules,
                    "Panel rule $ruleName must not use translucent var(--surface)",
                )
            }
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
