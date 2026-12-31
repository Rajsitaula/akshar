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

package dev.patrickgold.florisboard.ime.smartphrase

import android.app.Application
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import dev.patrickgold.florisboard.R
import dev.patrickgold.florisboard.app.AppTheme
import dev.patrickgold.florisboard.app.apptheme.Shapes
import dev.patrickgold.florisboard.app.apptheme.Typography
import dev.patrickgold.florisboard.app.apptheme.resolveAksharAppColorScheme
import dev.patrickgold.florisboard.ime.utilities.UtilitiesPalette
import dev.patrickgold.florisboard.ime.utilities.rememberUtilitiesPalette
import org.florisboard.lib.color.AKSHAR_CRIMSON
import org.florisboard.lib.compose.ProvideLocalizedResources
import org.florisboard.lib.snygg.SnyggStylesheet
import org.florisboard.lib.snygg.ui.ProvideSnyggTheme
import org.florisboard.lib.snygg.ui.rememberSnyggTheme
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
 * Renders the real Smart Phrase composables (list, empty state, undo banner and form) with the
 * bundled day and night keyboard themes into `build/reports/m3e-screenshots/`.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(
    sdk = [35],
    application = Application::class,
    qualifiers = "w412dp-h915dp-xxhdpi",
)
class SmartPhraseScreenshotTest {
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

    private val phrases = listOf(
        SmartPhrase(
            id = 1,
            text = "नमस्ते, म अहिले बैठकमा छु। केही समयपछि फोन गर्छु।",
            nepaliShortcut = "बैठक",
            romanShortcut = "mtg",
        ),
        SmartPhrase(id = 2, text = "Thank you for your message.", romanShortcut = "ty"),
        SmartPhrase(id = 3, text = "धेरै धेरै धन्यवाद!", nepaliShortcut = "धध"),
    )

    private fun stylesheet(fileName: String): SnyggStylesheet {
        val path = "src/main/assets/ime/theme/org.projectakshar.themes.my/stylesheets/$fileName"
        val file = listOf(File(path), File("app/$path")).first { it.isFile }
        return SnyggStylesheet.fromJson(file.readText(Charsets.UTF_8)).getOrThrow()
    }

    private fun capturePng(name: String, content: @Composable () -> Unit) {
        composeRule.setContent {
            ProvideLocalizedResources(
                resourcesContext = composeRule.activity,
                appName = R.string.floris_app_name,
                content = content,
            )
        }
        composeRule.waitForIdle()
        val outFile = File("build/reports/m3e-screenshots").apply { mkdirs() }.resolve("$name.png")
        composeRule.runOnIdle {
            // Drawing the decor view also includes the form's EditText views.
            val decor = composeRule.activity.window.decorView
            val bitmap = Bitmap.createBitmap(decor.width, decor.height, Bitmap.Config.ARGB_8888)
            decor.draw(Canvas(bitmap))
            FileOutputStream(outFile).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        assertTrue("Screenshot $name should be non-empty", outFile.length() > 1024)
    }

    private fun capturePanel(name: String, isNight: Boolean, content: @Composable (UtilitiesPalette) -> Unit) {
        val sheet = stylesheet(if (isNight) "akshar_night_my.json" else "akshar_day_my.json")
        capturePng(name) {
            AppColors(isNight) {
                ProvideSnyggTheme(snyggTheme = rememberSnyggTheme(sheet), dynamicAccentColor = AKSHAR_CRIMSON) {
                    val palette = rememberUtilitiesPalette()
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                        Column(Modifier.fillMaxWidth().height(320.dp).background(palette.windowBg)) {
                            SmartPhraseHeaderRow(
                                deviceLocked = false,
                                canSearch = true,
                                onBack = {},
                                onSearch = {},
                                onAdd = {},
                            )
                            content(palette)
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun AppColors(isNight: Boolean, content: @Composable () -> Unit) {
        MaterialTheme(
            colorScheme = resolveAksharAppColorScheme(
                theme = if (isNight) AppTheme.DARK else AppTheme.LIGHT,
                seedColor = AKSHAR_CRIMSON,
                systemDark = isNight,
                useBrandHarmony = true,
            ),
            shapes = Shapes,
            typography = Typography,
            content = content,
        )
    }

    @Composable
    private fun PhraseList(palette: UtilitiesPalette, shown: List<SmartPhrase> = phrases) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            shown.forEach { phrase ->
                SmartPhraseRow(phrase = phrase, palette = palette, onInsert = {}, onEdit = {}, onDelete = {})
            }
        }
    }

    private fun captureForm(name: String, isNight: Boolean, draft: SmartPhraseDraft, error: SmartPhraseError?) {
        capturePng(name) {
            AppColors(isNight) {
                SmartPhraseEditorSheet(
                    isEditing = false,
                    draft = draft,
                    error = error,
                    isSaving = false,
                    focusGeneration = 1,
                    onTextChange = {},
                    onNepaliShortcutChange = {},
                    onRomanShortcutChange = {},
                    onSave = {},
                    onCancel = {},
                )
            }
        }
    }

    @Test
    fun captureListLight() = capturePanel("smart-phrase-list-light", isNight = false) { PhraseList(it) }

    @Test
    fun captureListDark() = capturePanel("smart-phrase-list-dark", isNight = true) { PhraseList(it) }

    @Test
    fun captureEmptyLight() = capturePanel("smart-phrase-empty-light", isNight = false) {
        SmartPhraseEmptyView(palette = it, hasBottomBanner = false, onAdd = {})
    }

    @Test
    fun captureUndoLight() = capturePanel("smart-phrase-undo-light", isNight = false) {
        // As in SmartPhrasePanel: the banner floats over the bottom of the list.
        Box(Modifier.fillMaxSize()) {
            PhraseList(it, phrases - phrases[1])
            Box(Modifier.align(Alignment.BottomCenter).padding(horizontal = 10.dp, vertical = 6.dp)) {
                SmartPhraseUndoBanner(deletedPhrase = phrases[1], palette = it, onUndo = {}, onDismiss = {})
            }
        }
    }

    @Test
    fun captureFormLight() = captureForm(
        name = "smart-phrase-form-light",
        isNight = false,
        draft = SmartPhraseDraft(phrases[0].text, "बैठक", "mtg"),
        error = null,
    )

    @Test
    fun captureFormShortcutTakenDark() = captureForm(
        name = "smart-phrase-form-taken-dark",
        isNight = true,
        draft = SmartPhraseDraft("Thanks a lot!", "", "ty"),
        error = SmartPhraseError.ShortcutTaken(SmartPhraseField.ROMAN_SHORTCUT, phrases[1]),
    )
}
