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

package dev.patrickgold.florisboard.app

import android.app.Application
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.materialkolor.Contrast
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamiccolor.ColorSpec
import dev.patrickgold.florisboard.R
import dev.patrickgold.florisboard.app.apptheme.Shapes
import dev.patrickgold.florisboard.app.apptheme.Typography
import dev.patrickgold.florisboard.app.apptheme.resolveAksharAppColorScheme
import dev.patrickgold.florisboard.app.settings.theme.KeyboardThemeMiniPreview
import dev.patrickgold.florisboard.app.setup.AksharHero
import dev.patrickgold.florisboard.ime.theme.FlorisImeThemeBaseStyle
import dev.patrickgold.florisboard.ime.utilities.BsCalendarColors
import dev.patrickgold.florisboard.ime.utilities.BsMonthCalendar
import dev.patrickgold.florisboard.ime.utilities.BsYearMonth
import dev.patrickgold.florisboard.ime.utilities.weekendRedFor
import org.florisboard.lib.color.AKSHAR_CRIMSON
import org.florisboard.lib.color.MaterialYouFlags
import org.florisboard.lib.color.neutralDynamicColorScheme
import org.florisboard.lib.compose.AksharButtonGroupOption
import org.florisboard.lib.compose.AksharConnectedButtonGroup
import org.florisboard.lib.compose.AksharContainedLoadingIndicator
import org.florisboard.lib.compose.AksharExpressiveSelectableCard
import org.florisboard.lib.compose.AksharFloatingToolbar
import org.florisboard.lib.compose.AksharLoadingIndicator
import org.florisboard.lib.compose.AksharSplitActionButton
import org.florisboard.lib.compose.AksharSplitMenuItem
import org.florisboard.lib.compose.AksharTonalSectionCard
import org.florisboard.lib.compose.FlorisButton
import org.florisboard.lib.compose.FlorisInfoCard
import org.florisboard.lib.compose.FlorisOutlinedButton
import org.florisboard.lib.compose.FlorisSimpleCard
import org.florisboard.lib.compose.FlorisWarningCard
import org.florisboard.lib.compose.LocalReducedMotion
import org.florisboard.lib.compose.ProvideLocalizedResources
import org.florisboard.lib.snygg.SnyggStylesheet
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.junit.runners.model.Statement
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

/**
 * Renders genuine BEFORE (baseline MaterialTheme + Neutral DEFAULT_GREEN) and AFTER (real
 * MaterialExpressiveTheme + SPEC_2025 + PaletteStyle.Expressive + Akshar brand palette +
 * connected button groups, split buttons, floating toolbars, morphing loading indicators,
 * emphasized typography, and tonal surface hierarchy) Android Compose screenshots via
 * Robolectric Native Graphics into `build/reports/m3e-screenshots/`.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(
    sdk = [35],
    application = Application::class,
    qualifiers = "w412dp-h915dp-xxhdpi",
)
class M3ExpressiveScreenshotTest {

    private val registerActivityRule = TestRule { base, _ ->
        object : Statement() {
            override fun evaluate() {
                val app = RuntimeEnvironment.getApplication()
                val info = ActivityInfo().apply {
                    name = ComponentActivity::class.java.name
                    packageName = app.packageName
                    applicationInfo = app.applicationInfo
                }
                Shadows.shadowOf(app.packageManager).addOrUpdateActivity(info)
                base.evaluate()
            }
        }
    }

    private val composeRule = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private val outputDir: File by lazy {
        File("build/reports/m3e-screenshots").apply { mkdirs() }
    }

    @Suppress("DEPRECATION")
    @Composable
    private fun BeforeBaselineTheme(
        isDark: Boolean,
        content: @Composable () -> Unit,
    ) {
        val colors = neutralDynamicColorScheme(
            primary = org.florisboard.lib.color.DEFAULT_GREEN,
            isDark = isDark,
            style = PaletteStyle.Neutral,
            specVersion = ColorSpec.SpecVersion.Default,
        )
        MaterialTheme(
            colorScheme = colors,
            shapes = Shapes,
            typography = Typography,
        ) {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = MaterialTheme.colorScheme.background,
                content = content,
            )
        }
    }

    @Composable
    private fun AfterExpressiveTheme(
        isDark: Boolean,
        content: @Composable () -> Unit,
    ) {
        val colors = resolveAksharAppColorScheme(
            theme = if (isDark) AppTheme.DARK else AppTheme.LIGHT,
            seedColor = AKSHAR_CRIMSON,
            systemDark = isDark,
            useBrandHarmony = true,
        )
        CompositionLocalProvider(LocalReducedMotion provides true) {
            MaterialExpressiveTheme(
                colorScheme = colors,
                motionScheme = MotionScheme.expressive(),
                shapes = Shapes,
                typography = Typography,
            ) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                    content = content,
                )
            }
        }
    }

    private fun capturePng(name: String, content: @Composable () -> Unit) {
        composeRule.setContent {
            ProvideLocalizedResources(
                resourcesContext = composeRule.activity,
                appName = R.string.floris_app_name,
            ) {
                content()
            }
        }
        composeRule.waitForIdle()
        val bitmap = runCatching {
            composeRule.onRoot().captureToImage().asAndroidBitmap()
        }.getOrElse {
            val decor = composeRule.activity.window.decorView
            val w = decor.width.coerceAtLeast(1)
            val h = decor.height.coerceAtLeast(1)
            Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { bmp ->
                decor.draw(Canvas(bmp))
            }
        }
        val outFile = File(outputDir, "$name.png")
        FileOutputStream(outFile).use { fos ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, fos)
        }
        assertTrue("Screenshot $name should be non-empty", outFile.length() > 1024)
    }

    private fun loadBundledStylesheet(fileName: String): SnyggStylesheet {
        val candidate = listOf(
            File("src/main/assets/ime/theme/org.projectakshar.themes.my/stylesheets/$fileName"),
            File("app/src/main/assets/ime/theme/org.projectakshar.themes.my/stylesheets/$fileName"),
        ).firstOrNull { it.isFile }
        return candidate?.readText(Charsets.UTF_8)
            ?.let { SnyggStylesheet.fromJson(it).getOrNull() }
            ?: FlorisImeThemeBaseStyle
    }

    // -------------------------------------------------------------------------
    // BEFORE (Baseline MaterialTheme + Neutral DEFAULT_GREEN)
    // -------------------------------------------------------------------------
    @Test
    fun captureBeforeHomeLight() = capturePng("android-before-home-light") {
        BeforeBaselineTheme(isDark = false) { BeforeHomeShowcase() }
    }

    @Test
    fun captureBeforeHomeDark() = capturePng("android-before-home-dark") {
        BeforeBaselineTheme(isDark = true) { BeforeHomeShowcase() }
    }

    private fun loadLegacySnapshotStylesheet(fileName: String, isNight: Boolean): SnyggStylesheet {
        val candidate = listOf(
            File("src/main/assets/ime/theme/org.projectakshar.themes.my/stylesheets/$fileName"),
            File("app/src/main/assets/ime/theme/org.projectakshar.themes.my/stylesheets/$fileName"),
        ).firstOrNull { it.isFile }
        val fn = if (isNight) "dynamic-dark-color" else "dynamic-light-color"
        val legacyJson = candidate?.readText(Charsets.UTF_8)
            ?.replace("\"--primary\": \"$fn(primary)\"", "\"--primary\": \"$fn(inversePrimary)\"")
            ?.replace("\"--background\": \"$fn(surfaceContainer)\"", "\"--background\": \"$fn(background)\"")
            ?.replace("\"--background\": \"$fn(surfaceContainerLowest)\"", "\"--background\": \"$fn(background)\"")
            ?.replace("\"--surface\": \"$fn(surfaceContainerLowest)\"", "\"--surface\": \"$fn(surfaceDim)\"")
            ?.replace("\"--surface\": \"$fn(surfaceContainerHigh)\"", "\"--surface\": \"$fn(surfaceBright)\"")
        return legacyJson?.let { SnyggStylesheet.fromJson(it).getOrNull() } ?: FlorisImeThemeBaseStyle
    }

    @Test
    fun captureBeforeThemesCalendarLight() {
        val daySheet = loadLegacySnapshotStylesheet("akshar_day_my.json", isNight = false)
        val nightSheet = loadLegacySnapshotStylesheet("akshar_night_my.json", isNight = true)
        capturePng("android-before-themes-calendar-light") {
            BeforeBaselineTheme(isDark = false) {
                BeforeThemesCalendarShowcase(daySheet, nightSheet)
            }
        }
    }

    @Test
    fun captureBeforeComponentsLight() = capturePng("android-before-components-light") {
        BeforeBaselineTheme(isDark = false) { BeforeComponentsShowcase() }
    }

    // -------------------------------------------------------------------------
    // AFTER (Genuine Material 3 Expressive + SPEC_2025 + Akshar Brand Palette)
    // -------------------------------------------------------------------------
    @Test
    fun captureAfterHomeLight() = capturePng("android-after-home-light") {
        AfterExpressiveTheme(isDark = false) { AfterHomeShowcase() }
    }

    @Test
    fun captureAfterHomeDark() = capturePng("android-after-home-dark") {
        AfterExpressiveTheme(isDark = true) { AfterHomeShowcase() }
    }

    @Test
    fun captureAfterThemesCalendarLight() {
        val daySheet = loadBundledStylesheet("akshar_day_my.json")
        val nightSheet = loadBundledStylesheet("akshar_night_my.json")
        capturePng("android-after-themes-calendar-light") {
            AfterExpressiveTheme(isDark = false) {
                AfterThemesCalendarShowcase(daySheet, nightSheet)
            }
        }
    }

    @Test
    fun captureAfterThemesCalendarDark() {
        val daySheet = loadBundledStylesheet("akshar_day_my.json")
        val nightSheet = loadBundledStylesheet("akshar_night_my.json")
        capturePng("android-after-themes-calendar-dark") {
            AfterExpressiveTheme(isDark = true) {
                AfterThemesCalendarShowcase(daySheet, nightSheet)
            }
        }
    }

    @Test
    fun captureAfterComponentsLight() = capturePng("android-after-components-light") {
        AfterExpressiveTheme(isDark = false) { AfterComponentsShowcase() }
    }

    @Test
    fun captureAfterComponentsDark() = capturePng("android-after-components-dark") {
        AfterExpressiveTheme(isDark = true) { AfterComponentsShowcase() }
    }

    // -------------------------------------------------------------------------
    // Showcase Composables
    // -------------------------------------------------------------------------
    @Composable
    private fun BeforeHomeShowcase() {
        val cs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Akshar", style = MaterialTheme.typography.titleLarge)
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = cs.surfaceContainerHigh,
                    border = BorderStroke(1.dp, cs.outlineVariant),
                ) {
                    Row(modifier = Modifier.padding(3.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(cs.primary)
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                        ) {
                            Text("EN", style = MaterialTheme.typography.labelMedium, color = cs.onPrimary)
                        }
                        Box(modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)) {
                            Text("ने", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                        }
                    }
                }
            }

            AksharHero(
                subtitle = "Your language. Your keyboard. Your expression.",
                trailing = {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = cs.secondaryContainer,
                        contentColor = cs.onSecondaryContainer,
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                            Text("Ready", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                        }
                    }
                },
            )

            ElevatedCard(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.elevatedCardColors(containerColor = cs.surfaceContainerLow),
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Quick Guide", style = MaterialTheme.typography.titleMedium)
                    FilledTonalButton(onClick = {}, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.AutoMirrored.Filled.HelpOutline, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                        Text("Take a quick tour")
                    }
                }
            }

            Text("Typing", style = MaterialTheme.typography.titleSmall, color = cs.primary)
            ElevatedCard(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.elevatedCardColors(containerColor = cs.surfaceContainerLow),
            ) {
                Column {
                    ShowcasePrefRow(Icons.Default.Language, "Languages & Layouts", "Romanized, Bakaman, Phonetic, Preeti")
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = cs.outlineVariant.copy(alpha = 0.55f))
                    ShowcasePrefRow(Icons.Outlined.Keyboard, "Keyboard", "Height, number row, key popup & feedback")
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = cs.outlineVariant.copy(alpha = 0.55f))
                    ShowcasePrefRow(Icons.Outlined.Palette, "Theme", "Day & night themes, Material You & key borders")
                }
            }

            FlorisInfoCard(text = "Runs 100% offline on your device. Typing never leaves your phone.")
            FlorisWarningCard(text = "Legacy Material You (Neutral + FlorisBoard Green).")
        }
    }

    @Composable
    private fun AfterHomeShowcase() {
        val cs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Akshar", style = MaterialTheme.typography.titleLargeEmphasized)
                Surface(
                    shape = CircleShape,
                    color = cs.surfaceContainerHigh,
                ) {
                    Row(modifier = Modifier.padding(3.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(cs.primary)
                                .padding(horizontal = 11.dp, vertical = 5.dp),
                        ) {
                            Text("EN", style = MaterialTheme.typography.labelMediumEmphasized, color = cs.onPrimary)
                        }
                        Box(modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp)) {
                            Text("ने", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                        }
                    }
                }
            }

            AksharHero(
                subtitle = "Your language. Your keyboard. Your expression.",
                trailing = {
                    Surface(
                        shape = CircleShape,
                        color = cs.secondaryContainer,
                        contentColor = cs.onSecondaryContainer,
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                            Text("Ready", style = MaterialTheme.typography.labelMediumEmphasized)
                        }
                    }
                },
            )

            AksharTonalSectionCard {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Quick Guide & Shortcuts", style = MaterialTheme.typography.titleMediumEmphasized)
                    AksharSplitActionButton(
                        primaryLabel = "Take a quick tour",
                        primaryIcon = Icons.AutoMirrored.Filled.HelpOutline,
                        onPrimaryClick = {},
                        tonal = true,
                        menuItems = listOf(
                            AksharSplitMenuItem("Themes", Icons.Outlined.Palette) {},
                            AksharSplitMenuItem("Languages & Layouts", Icons.Default.Language) {},
                            AksharSplitMenuItem("Nepali Patro", Icons.Default.CalendarMonth) {},
                        ),
                    )
                }
            }

            Text(
                "Typing",
                style = MaterialTheme.typography.titleSmallEmphasized,
                color = cs.primary,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
            AksharTonalSectionCard {
                ShowcasePrefRow(Icons.Default.Language, "Languages & Layouts", "Romanized, Bakaman, Phonetic, Preeti")
                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = cs.outlineVariant.copy(alpha = 0.45f))
                ShowcasePrefRow(Icons.Outlined.Keyboard, "Keyboard", "Height, number row, key popup & feedback")
                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = cs.outlineVariant.copy(alpha = 0.45f))
                ShowcasePrefRow(Icons.Outlined.Palette, "Theme", "Day & night themes, dynamic M3 Expressive & key borders")
            }

            FlorisInfoCard(text = "Runs 100% offline on your device. Typing never leaves your phone.")
            FlorisWarningCard(text = "Akshar M3 Expressive (SPEC_2025 + Crimson/Indigo/Gold harmony).")
        }
    }

    @Composable
    private fun ShowcasePrefRow(icon: ImageVector, title: String, summary: String) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMediumEmphasized)
                Text(summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }

    @Suppress("DEPRECATION")
    @Composable
    private fun BeforeThemesCalendarShowcase(daySheet: SnyggStylesheet, nightSheet: SnyggStylesheet) {
        val cs = MaterialTheme.colorScheme
        val legacyFlags = MaterialYouFlags(
            paletteStyle = PaletteStyle.Neutral,
            contrastLevel = Contrast.Default,
            specVersion = ColorSpec.SpecVersion.Default,
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("Theme & Nepali Patro", style = MaterialTheme.typography.headlineSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = true, onClick = {}, label = { Text("All") }, leadingIcon = { Icon(Icons.Default.Palette, null, Modifier.size(16.dp)) })
                FilterChip(selected = false, onClick = {}, label = { Text("Day") }, leadingIcon = { Icon(Icons.Default.LightMode, null, Modifier.size(16.dp)) })
                FilterChip(selected = false, onClick = {}, label = { Text("Night") }, leadingIcon = { Icon(Icons.Default.DarkMode, null, Modifier.size(16.dp)) })
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = cs.surfaceContainerLow,
                    border = BorderStroke(1.dp, cs.outlineVariant),
                    modifier = Modifier.weight(1f),
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Akshar Day (Material You)", style = MaterialTheme.typography.labelMedium)
                        KeyboardThemeMiniPreview(
                            stylesheet = daySheet,
                            materialYouFlags = legacyFlags,
                            dynamicAccentColor = org.florisboard.lib.color.DEFAULT_GREEN,
                            isNightTheme = false,
                            modifier = Modifier.fillMaxWidth().height(86.dp),
                        )
                    }
                }
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = cs.surfaceContainerLow,
                    border = BorderStroke(1.dp, cs.outlineVariant),
                    modifier = Modifier.weight(1f),
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Akshar Night (Material You)", style = MaterialTheme.typography.labelMedium)
                        KeyboardThemeMiniPreview(
                            stylesheet = nightSheet,
                            materialYouFlags = legacyFlags,
                            dynamicAccentColor = org.florisboard.lib.color.DEFAULT_GREEN,
                            isNightTheme = true,
                            modifier = Modifier.fillMaxWidth().height(86.dp),
                        )
                    }
                }
            }
            ElevatedCard(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.elevatedCardColors(containerColor = cs.surfaceContainerLow),
            ) {
                BsMonthCalendar(
                    yearMonth = BsYearMonth(2083, 9),
                    todayEpochDay = 20_812L,
                    selectedEpochDay = 20_812L,
                    colors = BsCalendarColors(
                        content = cs.onSurface,
                        muted = cs.onSurfaceVariant,
                        accent = cs.primary,
                        onAccent = cs.onPrimary,
                        weekend = weekendRedFor(cs.surfaceContainerLow),
                        controlBackground = cs.secondaryContainer,
                    ),
                    onYearMonthChange = {},
                    onDayClick = {},
                    modifier = Modifier.fillMaxWidth().padding(10.dp),
                )
            }
        }
    }

    @Composable
    private fun AfterThemesCalendarShowcase(daySheet: SnyggStylesheet, nightSheet: SnyggStylesheet) {
        val cs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("Theme & Nepali Patro", style = MaterialTheme.typography.headlineSmallEmphasized)
            AksharConnectedButtonGroup(
                options = listOf(
                    AksharButtonGroupOption("all", "All", Icons.Default.Palette),
                    AksharButtonGroupOption("day", "Day", Icons.Default.LightMode),
                    AksharButtonGroupOption("night", "Night", Icons.Default.DarkMode),
                ),
                selectedValue = "all",
                onSelect = {},
                modifier = Modifier.fillMaxWidth(),
                equalWidth = true,
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                AksharTonalSectionCard(
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(20.dp),
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Akshar Day (M3E)", style = MaterialTheme.typography.labelMediumEmphasized)
                        KeyboardThemeMiniPreview(
                            stylesheet = daySheet,
                            materialYouFlags = MaterialYouFlags(),
                            dynamicAccentColor = AKSHAR_CRIMSON,
                            isNightTheme = false,
                            modifier = Modifier.fillMaxWidth().height(86.dp),
                        )
                    }
                }
                AksharTonalSectionCard(
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(20.dp),
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Akshar Night (M3E)", style = MaterialTheme.typography.labelMediumEmphasized)
                        KeyboardThemeMiniPreview(
                            stylesheet = nightSheet,
                            materialYouFlags = MaterialYouFlags(),
                            dynamicAccentColor = AKSHAR_CRIMSON,
                            isNightTheme = true,
                            modifier = Modifier.fillMaxWidth().height(86.dp),
                        )
                    }
                }
            }
            AksharTonalSectionCard(shape = RoundedCornerShape(24.dp)) {
                BsMonthCalendar(
                    yearMonth = BsYearMonth(2083, 9),
                    todayEpochDay = 20_812L,
                    selectedEpochDay = 20_812L,
                    colors = BsCalendarColors(
                        content = cs.onSurface,
                        muted = cs.onSurfaceVariant,
                        accent = cs.primary,
                        onAccent = cs.onPrimary,
                        weekend = weekendRedFor(cs.surfaceContainerLow),
                        controlBackground = cs.secondaryContainer,
                    ),
                    onYearMonthChange = {},
                    onDayClick = {},
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                )
            }
        }
    }

    @Composable
    private fun BeforeComponentsShowcase() {
        val cs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Design System Baseline", style = MaterialTheme.typography.displaySmall)
            Text("Baseline MaterialTheme · PaletteStyle.Neutral · DEFAULT_GREEN", style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)

            PaletteSwatches(cs)

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                FlorisButton(onClick = {}, text = "Primary")
                FlorisOutlinedButton(onClick = {}, text = "Outlined")
                Switch(checked = true, onCheckedChange = {})
                Switch(checked = false, onCheckedChange = {})
            }

            FlorisSimpleCard(text = "Simple Preference Card", secondaryText = "Baseline card shape & tonal hierarchy")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {}, modifier = Modifier.weight(1f)) { Text("Continue") }
                OutlinedButton(onClick = {}, modifier = Modifier.weight(1f)) { Text("Skip") }
            }
        }
    }

    @Composable
    private fun AfterComponentsShowcase() {
        val cs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Material 3 Expressive", style = MaterialTheme.typography.displaySmallEmphasized)
            Text("MaterialExpressiveTheme · SPEC_2025 · Expressive · Akshar Brand", style = MaterialTheme.typography.bodyMediumEmphasized, color = cs.onSurfaceVariant)

            PaletteSwatches(cs)

            AksharConnectedButtonGroup(
                options = listOf(
                    AksharButtonGroupOption("roman", "Romanized"),
                    AksharButtonGroupOption("bakaman", "बकमान"),
                    AksharButtonGroupOption("phonetic", "Phonetic"),
                ),
                selectedValue = "roman",
                onSelect = {},
                modifier = Modifier.fillMaxWidth(),
                equalWidth = true,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AksharSplitActionButton(
                    primaryLabel = "Copy Date",
                    primaryIcon = Icons.Default.ContentCopy,
                    onPrimaryClick = {},
                    menuItems = listOf(AksharSplitMenuItem("ISO Date") {}),
                )
                AksharLoadingIndicator(modifier = Modifier.size(40.dp))
                AksharContainedLoadingIndicator(modifier = Modifier.size(44.dp))
            }

            AksharFloatingToolbar(vibrant = true) {
                IconButton(onClick = {}) { Icon(Icons.Default.ContentCopy, contentDescription = "Copy") }
                IconButton(onClick = {}) { Icon(Icons.Default.Share, contentDescription = "Share") }
                IconButton(onClick = {}) { Icon(Icons.Default.Palette, contentDescription = "Theme") }
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                AksharExpressiveSelectableCard(
                    selected = true,
                    onClick = {},
                    modifier = Modifier.weight(1f),
                ) {
                    Text("नेपाली", style = MaterialTheme.typography.titleMediumEmphasized)
                    Text("Selected morph", style = MaterialTheme.typography.bodySmall)
                }
                AksharExpressiveSelectableCard(
                    selected = false,
                    onClick = {},
                    modifier = Modifier.weight(1f),
                ) {
                    Text("English", style = MaterialTheme.typography.titleMediumEmphasized)
                    Text("Unselected", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }

    @Composable
    private fun PaletteSwatches(cs: androidx.compose.material3.ColorScheme) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SwatchTile("Primary", cs.primary, cs.onPrimary, Modifier.weight(1f))
            SwatchTile("PrimCont", cs.primaryContainer, cs.onPrimaryContainer, Modifier.weight(1f))
            SwatchTile("Secondary", cs.secondaryContainer, cs.onSecondaryContainer, Modifier.weight(1f))
            SwatchTile("Tertiary", cs.tertiaryContainer, cs.onTertiaryContainer, Modifier.weight(1f))
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            SwatchTile("Lowest", cs.surfaceContainerLowest, cs.onSurface, Modifier.weight(1f))
            SwatchTile("Low", cs.surfaceContainerLow, cs.onSurface, Modifier.weight(1f))
            SwatchTile("Mid", cs.surfaceContainer, cs.onSurface, Modifier.weight(1f))
            SwatchTile("High", cs.surfaceContainerHigh, cs.onSurface, Modifier.weight(1f))
            SwatchTile("Highest", cs.surfaceContainerHighest, cs.onSurface, Modifier.weight(1f))
        }
    }

    @Composable
    private fun SwatchTile(label: String, bg: Color, fg: Color, modifier: Modifier = Modifier) {
        Surface(
            modifier = modifier.height(52.dp),
            shape = RoundedCornerShape(14.dp),
            color = bg,
            contentColor = fg,
            border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        ) {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(4.dp)) {
                Text(label, style = MaterialTheme.typography.labelSmallEmphasized, maxLines = 1)
            }
        }
    }
}
