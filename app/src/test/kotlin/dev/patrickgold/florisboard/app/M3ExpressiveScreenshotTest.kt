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
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Palette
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.patrickgold.florisboard.app.apptheme.Shapes
import dev.patrickgold.florisboard.app.apptheme.Typography
import dev.patrickgold.florisboard.app.settings.theme.KeyboardThemeMiniPreview
import dev.patrickgold.florisboard.app.setup.AksharHero
import dev.patrickgold.florisboard.ime.theme.FlorisImeThemeBaseStyle
import dev.patrickgold.florisboard.ime.utilities.BsCalendarColors
import dev.patrickgold.florisboard.ime.utilities.BsMonthCalendar
import dev.patrickgold.florisboard.ime.utilities.BsYearMonth
import dev.patrickgold.florisboard.ime.utilities.weekendRedFor
import org.florisboard.lib.color.DEFAULT_GREEN
import org.florisboard.lib.color.MaterialYouFlags
import org.florisboard.lib.color.neutralDynamicColorScheme
import org.florisboard.lib.compose.FlorisButton
import org.florisboard.lib.compose.FlorisInfoCard
import org.florisboard.lib.compose.FlorisOutlinedButton
import org.florisboard.lib.compose.FlorisSimpleCard
import org.florisboard.lib.compose.FlorisWarningCard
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
 * Renders real Akshar Android Compose surfaces with Robolectric Native Graphics and writes PNGs
 * to `build/reports/m3e-screenshots/` so CI produces objective before-and-after Android visual proof.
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

    @Composable
    private fun BaselineAksharTheme(
        isDark: Boolean,
        content: @Composable () -> Unit,
    ) {
        val colors = neutralDynamicColorScheme(primary = DEFAULT_GREEN, isDark = isDark)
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

    private fun capturePng(name: String, content: @Composable () -> Unit) {
        composeRule.setContent(content)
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

    @Test
    fun captureHomeLight() {
        capturePng("android-before-home-light") {
            BaselineAksharTheme(isDark = false) {
                HomeShowcaseContent()
            }
        }
    }

    @Test
    fun captureHomeDark() {
        capturePng("android-before-home-dark") {
            BaselineAksharTheme(isDark = true) {
                HomeShowcaseContent()
            }
        }
    }

    @Test
    fun captureThemesAndCalendarLight() {
        val daySheet = loadBundledStylesheet("akshar_day_my.json")
        val nightSheet = loadBundledStylesheet("akshar_night_my.json")
        capturePng("android-before-themes-calendar-light") {
            BaselineAksharTheme(isDark = false) {
                ThemesAndCalendarShowcase(daySheet = daySheet, nightSheet = nightSheet)
            }
        }
    }

    @Test
    fun captureThemesAndCalendarDark() {
        val daySheet = loadBundledStylesheet("akshar_day_my.json")
        val nightSheet = loadBundledStylesheet("akshar_night_my.json")
        capturePng("android-before-themes-calendar-dark") {
            BaselineAksharTheme(isDark = true) {
                ThemesAndCalendarShowcase(daySheet = daySheet, nightSheet = nightSheet)
            }
        }
    }

    @Test
    fun captureDesignSystemLight() {
        capturePng("android-before-components-light") {
            BaselineAksharTheme(isDark = false) {
                ComponentsAndPaletteShowcase()
            }
        }
    }

    @Composable
    private fun HomeShowcaseContent() {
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
            FlorisWarningCard(text = "Sample warning card showing tertiary container contrast.")
        }
    }

    @Composable
    private fun ShowcasePrefRow(
        icon: androidx.compose.ui.graphics.vector.ImageVector,
        title: String,
        summary: String,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(22.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }

    @Composable
    private fun ThemesAndCalendarShowcase(
        daySheet: SnyggStylesheet,
        nightSheet: SnyggStylesheet,
    ) {
        val cs = MaterialTheme.colorScheme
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
                            materialYouFlags = MaterialYouFlags(),
                            dynamicAccentColor = Color.Unspecified,
                            isNightTheme = false,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(86.dp),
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
                            materialYouFlags = MaterialYouFlags(),
                            dynamicAccentColor = Color.Unspecified,
                            isNightTheme = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(86.dp),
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
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(10.dp),
                )
            }
        }
    }

    @Composable
    private fun ComponentsAndPaletteShowcase() {
        val cs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Design System Baseline", style = MaterialTheme.typography.displaySmall)
            Text("Baseline MaterialTheme · PaletteStyle.Neutral · DEFAULT_GREEN", style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)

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
    private fun SwatchTile(label: String, bg: Color, fg: Color, modifier: Modifier = Modifier) {
        Surface(
            modifier = modifier.height(56.dp),
            shape = RoundedCornerShape(12.dp),
            color = bg,
            contentColor = fg,
            border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(4.dp)) {
                Text(label, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, maxLines = 1)
            }
        }
    }
}
