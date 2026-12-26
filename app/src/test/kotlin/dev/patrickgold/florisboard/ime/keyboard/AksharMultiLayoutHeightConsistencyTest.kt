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

package dev.patrickgold.florisboard.ime.keyboard

import android.content.Context
import dev.patrickgold.florisboard.ime.core.AksharDefaultSubtypes
import dev.patrickgold.florisboard.ime.core.AksharSubtypeDisplay
import dev.patrickgold.florisboard.ime.core.DisplayLanguageNamesIn
import dev.patrickgold.florisboard.ime.core.Subtype
import dev.patrickgold.florisboard.ime.editor.FlorisEditorInfo
import dev.patrickgold.florisboard.ime.input.InputShiftState
import dev.patrickgold.florisboard.ime.text.key.KeyCode
import dev.patrickgold.florisboard.ime.text.keyboard.TextKey
import dev.patrickgold.florisboard.ime.text.keyboard.TextKeyData
import dev.patrickgold.florisboard.ime.text.keyboard.TextKeyboard
import dev.patrickgold.florisboard.ime.window.AksharWindowConfigHelper
import dev.patrickgold.florisboard.ime.window.ImeFormFactor
import dev.patrickgold.florisboard.ime.window.ImeWindowConstraints
import dev.patrickgold.florisboard.ime.window.ImeWindowMode
import dev.patrickgold.florisboard.ime.window.ImeWindowSpec
import dev.patrickgold.florisboard.lib.io.loadJsonAsset
import org.akshar.linguistics.DevanagariUnicodeComposer as CoreDevanagariComposer
import java.io.File
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Verifies layout height invariance, vertical margin scaling, and zero key overlap across ALL 6
 * built-in Akshar keyboard layouts:
 * - `nepali_bakaman` (5 rows / 6 with number row)
 * - `nepali_bakaman_preeti` (5 rows / 6 with number row)
 * - `nepali_romanized` (4 rows / 5 with number row)
 * - `nepali_unicode_phonetic` (4 rows / 5 with number row)
 * - `nepali_alphabet` (5 rows / 6 with number row)
 * - `qwerty` (4 rows / 5 with number row)
 */
class AksharMultiLayoutHeightConsistencyTest {

    private data class LayoutFixture(
        val id: String,
        val subtype: Subtype,
        val modifierId: String,
        val numericRowId: String,
        val expectedBaseRows: Int,
    )

    private val allSixLayouts: List<LayoutFixture> = listOf(
        LayoutFixture(
            id = "nepali_bakaman",
            subtype = AksharDefaultSubtypes.TRADITIONAL_BAKAMAN,
            modifierId = "nepali_bakaman",
            numericRowId = "devanagari",
            expectedBaseRows = 5,
        ),
        LayoutFixture(
            id = "nepali_bakaman_preeti",
            subtype = AksharDefaultSubtypes.PREETI_HALF_SHIFT,
            modifierId = "nepali_bakaman_preeti",
            numericRowId = "devanagari",
            expectedBaseRows = 5,
        ),
        LayoutFixture(
            id = "nepali_romanized",
            subtype = AksharDefaultSubtypes.ROMANIZED_NEPALI,
            modifierId = "nepali_romanized",
            numericRowId = "western_arabic",
            expectedBaseRows = 4,
        ),
        LayoutFixture(
            id = "nepali_unicode_phonetic",
            subtype = AksharDefaultSubtypes.UNICODE_PHONETIC,
            modifierId = "nepali_bakaman",
            numericRowId = "devanagari",
            expectedBaseRows = 4,
        ),
        LayoutFixture(
            id = "nepali_alphabet",
            subtype = AksharDefaultSubtypes.DIRECT_NEPALI_ALPHABET,
            modifierId = "nepali_alphabet",
            numericRowId = "devanagari",
            expectedBaseRows = 5,
        ),
        LayoutFixture(
            id = "qwerty",
            subtype = AksharDefaultSubtypes.ENGLISH_QWERTY,
            modifierId = "default",
            numericRowId = "western_arabic",
            expectedBaseRows = 4,
        ),
    )

    private fun resolveAssetFile(relativePath: String): File {
        val candidates = listOf(
            File("src/main/assets/$relativePath"),
            File("app/src/main/assets/$relativePath"),
        )
        return candidates.firstOrNull { it.isFile }
            ?: error("Could not locate asset file $relativePath from ${File(".").absolutePath}")
    }

    private fun loadArrangement(subdir: String, id: String): LayoutArrangement {
        val json = resolveAssetFile(
            "ime/keyboard/org.florisboard.layouts/layouts/$subdir/$id.json"
        ).readText(Charsets.UTF_8)
        return loadJsonAsset<LayoutArrangement>(json).getOrThrow()
    }

    private fun buildMergedKeyboard(
        fixture: LayoutFixture,
        numberRowEnabled: Boolean,
        showEmojiUtilityKey: Boolean = false,
        shiftState: InputShiftState = InputShiftState.UNSHIFTED,
    ): TextKeyboard {
        val mainArrangement = loadArrangement("characters", fixture.id)
        val modArrangement = loadArrangement("charactersMod", fixture.modifierId)
        val extArrangement = if (numberRowEnabled) loadArrangement("numericRow", fixture.numericRowId) else null

        val rows = arrayListOf<Array<TextKey>>()
        if (extArrangement != null) {
            for (row in extArrangement) {
                rows.add(Array(row.size) { TextKey(row[it]) })
            }
        }
        for (mainRowIndex in mainArrangement.indices) {
            val mainRow = mainArrangement[mainRowIndex]
            if (mainRowIndex + 1 < mainArrangement.size) {
                rows.add(Array(mainRow.size) { TextKey(mainRow[it]) })
            } else {
                val mergedRow = arrayListOf<TextKey>()
                val firstModRow = modArrangement.firstOrNull().orEmpty()
                for (modKey in firstModRow) {
                    if (modKey is TextKeyData && modKey.code == 0) {
                        mergedRow.addAll(mainRow.map { TextKey(it) })
                    } else {
                        mergedRow.add(TextKey(modKey))
                    }
                }
                rows.add(Array(mergedRow.size) { mergedRow[it] })
            }
        }
        for (modRowIndex in 1 until modArrangement.size) {
            val modRow = modArrangement[modRowIndex]
            rows.add(Array(modRow.size) { TextKey(modRow[it]) })
        }

        val keyboard = TextKeyboard(
            arrangement = Array(rows.size) { rows[it] },
            mode = KeyboardMode.CHARACTERS,
            extendedPopupMapping = null,
            extendedPopupMappingDefault = null,
        )
        val evaluator = TestLayoutEvaluator(
            keyboard = keyboard,
            subtype = fixture.subtype,
            showEmojiUtilityKey = showEmojiUtilityKey,
            shiftState = shiftState,
        )
        for (key in keyboard.keys()) {
            key.compute(evaluator)
            if (key.computedData.code == KeyCode.ZERO_WIDTH_JOINER || key.computedData.code == KeyCode.HALF_SPACE) {
                key.computeLabelsAndDrawables(evaluator)
            }
        }
        return keyboard
    }

    private class TestLayoutEvaluator(
        override val keyboard: Keyboard,
        override val subtype: Subtype,
        private val showEmojiUtilityKey: Boolean = false,
        shiftState: InputShiftState = InputShiftState.UNSHIFTED,
    ) : ComputingEvaluator {
        override val version: Int = 1
        override val editorInfo: FlorisEditorInfo
            get() = error("editorInfo must not be accessed during pure-JVM layout geometry tests")
        override val state: KeyboardState = KeyboardState.new().apply {
            inputShiftState = shiftState
        }

        override fun context(): Context? = null
        override fun displayLanguageNamesIn(): DisplayLanguageNamesIn = DisplayLanguageNamesIn.NATIVE_LOCALE
        override fun evaluateEnabled(data: KeyData): Boolean = true
        override fun evaluateVisible(data: KeyData): Boolean {
            return if (data.code == KeyCode.IME_UI_MODE_MEDIA) showEmojiUtilityKey else true
        }
        override fun isSlot(data: KeyData): Boolean = false
        override fun slotData(data: KeyData): KeyData? = null
    }

    @Test
    fun `all six real layouts fit inside identical container height with zero overlap across form factors`() {
        val formFactors = listOf(
            ImeFormFactor.Type.PHONE_PORTRAIT,
            ImeFormFactor.Type.PHONE_LANDSCAPE,
            ImeFormFactor.Type.TABLET_PORTRAIT,
            ImeFormFactor.Type.TABLET_LANDSCAPE,
        )
        val density = 3.0f

        for (formFactor in formFactors) {
            val rootInsets = AksharWindowConfigHelper.baselineRootInsets(formFactor)
            val constraints = ImeWindowConstraints.of(rootInsets, ImeWindowMode.Fixed.NORMAL)
            val spec = ImeWindowSpec.Fixed(
                fixedMode = ImeWindowMode.Fixed.NORMAL,
                props = constraints.defaultProps,
                constraints = constraints,
                userPreferredOptions = ImeWindowSpec.Fallback.userPreferredOptions,
            )
            val rowBaseHeightPx = spec.calcRowHeight(spec.props.keyboardHeight).value * density
            val keyboardWidthPx = spec.props.keyboardWidth(constraints).value * density
            val baseKeyMarginHPx = spec.keyMarginH.value * density
            val baseKeyMarginVPx = spec.keyMarginV.value * density

            for (numberRowEnabled in listOf(false, true)) {
                val sizingRows = FlorisImeSizing.effectiveSizingRowCount(numberRowEnabled)
                val sharedContainerHeightPx = rowBaseHeightPx * sizingRows

                val bottomEdgesByLayout = mutableMapOf<String, Float>()
                val marginsVByLayout = mutableMapOf<String, Float>()

                for (fixture in allSixLayouts) {
                    val keyboard = buildMergedKeyboard(fixture, numberRowEnabled)
                    val expectedRows = fixture.expectedBaseRows + if (numberRowEnabled) 1 else 0
                    assertEquals(
                        expectedRows,
                        keyboard.rowCount,
                        "Unexpected row count for ${fixture.id} (numberRow=$numberRowEnabled)",
                    )

                    val desiredRowHeightPx = FlorisImeSizing.computeDesiredRowHeightPx(
                        keyboardHeightPx = sharedContainerHeightPx,
                        rowBaseHeightPx = rowBaseHeightPx,
                        keyboardRowCount = keyboard.rowCount,
                    )
                    val effectiveKeyMarginV = FlorisImeSizing.computeEffectiveKeyMarginV(
                        baseKeyMarginV = baseKeyMarginVPx,
                        keyboardHeightPx = sharedContainerHeightPx,
                        rowBaseHeightPx = rowBaseHeightPx,
                        keyboardRowCount = keyboard.rowCount,
                    )
                    marginsVByLayout[fixture.id] = effectiveKeyMarginV

                    val desiredKey = TextKey(data = TextKeyData.UNSPECIFIED).also { key ->
                        key.touchBounds.apply {
                            width = keyboardWidthPx / 10f
                            height = desiredRowHeightPx
                        }
                        key.visibleBounds
                            .applyFrom(key.touchBounds)
                            .deflateBy(baseKeyMarginHPx, effectiveKeyMarginV)
                    }
                    keyboard.layout(
                        keyboardWidth = keyboardWidthPx,
                        keyboardHeight = sharedContainerHeightPx,
                        desiredKey = desiredKey,
                        extendTouchBoundariesDownwards = false,
                    )

                    var prevRowBottom = -1f
                    for ((rowIndex, row) in keyboard.arrangement.withIndex()) {
                        assertTrue(row.isNotEmpty(), "Row $rowIndex of ${fixture.id} must not be empty")
                        val rowTop = row.first().touchBounds.top
                        val rowBottom = row.first().touchBounds.bottom
                        if (prevRowBottom >= 0f) {
                            assertTrue(
                                rowTop >= prevRowBottom - 0.5f,
                                "Vertical row overlap in ${fixture.id} ($formFactor, numberRow=$numberRowEnabled) at row $rowIndex: top=$rowTop < prevBottom=$prevRowBottom",
                            )
                        }
                        prevRowBottom = rowBottom

                        for (key in row) {
                            if (!key.isVisible) continue
                            assertTrue(
                                key.visibleBounds.width > 0f && key.visibleBounds.height > 0f,
                                "Key ${key.computedData.label} in ${fixture.id} has non-positive visible bounds",
                            )
                            assertTrue(
                                key.touchBounds.top >= -0.5f && key.touchBounds.bottom <= sharedContainerHeightPx + 0.5f,
                                "Key in ${fixture.id} escaped container height $sharedContainerHeightPx: ${key.touchBounds}",
                            )
                        }
                    }

                    bottomEdgesByLayout[fixture.id] = keyboard.arrangement.last().first().touchBounds.bottom
                }

                // Every single layout (including Unicode Phonetic, Romanized, Bakaman, Preeti, Alphabet, English)
                // must land flush on the exact same container bottom edge -> ZERO height jump on layout switch.
                for ((layoutId, bottomEdge) in bottomEdgesByLayout) {
                    assertTrue(
                        abs(bottomEdge - sharedContainerHeightPx) <= 1.0f,
                        "Layout $layoutId ($formFactor, numberRow=$numberRowEnabled) bottom=$bottomEdge != sharedContainerHeight=$sharedContainerHeightPx",
                    )
                }

                // All three 4-row layouts (Unicode Phonetic, Romanized, English QWERTY) must receive identical
                // vertical margins whether or not the optional number row is enabled.
                assertTrue(
                    abs(marginsVByLayout["qwerty"]!! - marginsVByLayout["nepali_unicode_phonetic"]!!) <= 0.001f,
                    "Unicode Phonetic must match English QWERTY vertical key margin ($formFactor, numberRow=$numberRowEnabled)",
                )
                assertTrue(
                    abs(marginsVByLayout["qwerty"]!! - marginsVByLayout["nepali_romanized"]!!) <= 0.001f,
                    "Romanized Nepali must match English QWERTY vertical key margin ($formFactor, numberRow=$numberRowEnabled)",
                )
                assertTrue(
                    abs(baseKeyMarginVPx - marginsVByLayout["nepali_unicode_phonetic"]!!) <= 0.001f,
                    "4-row layouts must not artificially shrink vertical key margins when numberRow=$numberRowEnabled",
                )
            }
        }
    }

    @Test
    fun `Unicode Phonetic badge and spacebar label stay concise alongside all five other layouts`() {
        for (fixture in allSixLayouts) {
            val badge = AksharSubtypeDisplay.flagBadge(fixture.subtype)
            assertTrue(badge.isNotBlank(), "Flag badge must not be blank for ${fixture.id}")
            val nativeLabel = AksharSubtypeDisplay.spaceBarLabel(
                fixture.subtype,
                DisplayLanguageNamesIn.NATIVE_LOCALE,
                "English (US)",
            )
            val systemLabel = AksharSubtypeDisplay.spaceBarLabel(
                fixture.subtype,
                DisplayLanguageNamesIn.SYSTEM_LOCALE,
                "English (US)",
            )
            assertTrue(nativeLabel.length <= 24, "Native spacebar label too long for ${fixture.id}: '$nativeLabel'")
            assertTrue(systemLabel.length <= 26, "System spacebar label too long for ${fixture.id}: '$systemLabel'")
        }
    }

    @Test
    fun `bottom row omits language_switch key so Spacebar stays wide across all six layouts`() {
        val keyboardWidthPx = 1080f
        val keyboardHeightPx = 780f
        val rowBaseHeightPx = 195f

        for (fixture in allSixLayouts) {
            val keyboard = buildMergedKeyboard(fixture, numberRowEnabled = false, showEmojiUtilityKey = false)
            val bottomRow = keyboard.arrangement.last()
            assertTrue(
                bottomRow.none { it.computedData.code == KeyCode.LANGUAGE_SWITCH },
                "Bottom row of ${fixture.id} should no longer contain language_switch (-227) now that it lives in Smartbar",
            )

            val desiredRowHeightPx = FlorisImeSizing.computeDesiredRowHeightPx(
                keyboardHeightPx = keyboardHeightPx,
                rowBaseHeightPx = rowBaseHeightPx,
                keyboardRowCount = keyboard.rowCount,
            )
            val desiredKey = TextKey(data = TextKeyData.UNSPECIFIED).also { key ->
                key.touchBounds.apply {
                    width = keyboardWidthPx / 10f
                    height = desiredRowHeightPx
                }
                key.visibleBounds.applyFrom(key.touchBounds).deflateBy(6f, 12f)
            }
            keyboard.layout(
                keyboardWidth = keyboardWidthPx,
                keyboardHeight = keyboardHeightPx,
                desiredKey = desiredKey,
                extendTouchBoundariesDownwards = false,
            )

            val spaceKey = bottomRow.firstOrNull { it.computedData.code == KeyCode.SPACE }
            assertTrue(spaceKey != null, "Expected a Spacebar key in ${fixture.id}")
            val spaceWidthFraction = spaceKey!!.touchBounds.width / keyboardWidthPx
            val minExpectedSpace = if (fixture.id == "qwerty" || fixture.id == "nepali_romanized") 0.45f else 0.35f
            assertTrue(
                spaceWidthFraction >= minExpectedSpace,
                "Expected Spacebar >= ${minExpectedSpace * 100}% width in ${fixture.id}, got ${spaceWidthFraction * 100}%",
            )
        }
    }

    @Test
    fun `Romanized full stop key shows danda with a period popup and English keeps the period`() {
        fun bottomRow(id: String) = buildMergedKeyboard(allSixLayouts.first { it.id == id }, numberRowEnabled = false)
            .arrangement.last()

        val danda = bottomRow("nepali_romanized").single { it.computedData.code == 2404 }
        assertEquals(46, danda.computedPopups.main?.code)
        assertTrue(bottomRow("nepali_romanized").none { it.computedData.code == 46 })

        assertTrue(bottomRow("qwerty").any { it.computedData.code == 46 })
        assertTrue(bottomRow("qwerty").none { it.computedData.code == 2404 })
    }

    @Test
    fun `direct Devanagari layouts place ZWJ-ZWNJ key left of Enter while English and Romanized omit it`() {
        val directDevanagariIds = setOf(
            "nepali_bakaman",
            "nepali_bakaman_preeti",
            "nepali_unicode_phonetic",
            "nepali_alphabet",
        )
        val excludedIds = setOf("qwerty", "nepali_romanized")

        for (fixture in allSixLayouts) {
            val normalKeyboard = buildMergedKeyboard(fixture, numberRowEnabled = false)
            val normalBottom = normalKeyboard.arrangement.last().filter { it.isVisible }
            val enterIndex = normalBottom.indexOfLast { it.computedData.code == KeyCode.ENTER }
            assertTrue(enterIndex > 0, "Expected Enter key at end of bottom row for ${fixture.id}")

            if (fixture.id in directDevanagariIds) {
                val joinerKey = normalBottom[enterIndex - 1]
                assertEquals(
                    KeyCode.ZERO_WIDTH_JOINER,
                    joinerKey.computedData.code,
                    "Expected ZWJ (8205) immediately left of Enter in ${fixture.id}",
                )
                assertEquals("▸|◂", joinerKey.label, "Expected ZWJ display label in ${fixture.id}")
                assertEquals("\u200D", joinerKey.computedData.asString(isForDisplay = false))
                assertEquals(
                    KeyCode.HALF_SPACE,
                    joinerKey.computedPopups.main?.code,
                    "Expected ZWNJ (8204) main long-press popup on ZWJ key in ${fixture.id}",
                )
                assertEquals("◂|▸", joinerKey.hintedLabel, "Expected ZWNJ corner hint on ZWJ key in ${fixture.id}")
                assertEquals("\u200C", joinerKey.computedPopups.main?.asString(isForDisplay = false))

                // Verify Danda (।) remains preserved right next to Spacebar
                assertTrue(
                    normalBottom.any { it.computedData.code == 2404 },
                    "Expected Nepali Danda (।) preserved on bottom row in ${fixture.id}",
                )

                // Verify Shift flips key to ZWNJ (8204) with ZWJ (8205) popup/hint
                val shiftedKeyboard = buildMergedKeyboard(
                    fixture,
                    numberRowEnabled = false,
                    shiftState = InputShiftState.SHIFTED_MANUAL,
                )
                val shiftedBottom = shiftedKeyboard.arrangement.last().filter { it.isVisible }
                val shiftedEnterIdx = shiftedBottom.indexOfLast { it.computedData.code == KeyCode.ENTER }
                val shiftedJoinerKey = shiftedBottom[shiftedEnterIdx - 1]
                assertEquals(
                    KeyCode.HALF_SPACE,
                    shiftedJoinerKey.computedData.code,
                    "Expected shifted key left of Enter to be ZWNJ (8204) in ${fixture.id}",
                )
                assertEquals("◂|▸", shiftedJoinerKey.label, "Expected ZWNJ display label when shifted in ${fixture.id}")
                assertEquals("\u200C", shiftedJoinerKey.computedData.asString(isForDisplay = false))
                assertEquals(
                    KeyCode.ZERO_WIDTH_JOINER,
                    shiftedJoinerKey.computedPopups.main?.code,
                    "Expected ZWJ (8205) popup on shifted ZWNJ key in ${fixture.id}",
                )
                assertEquals("▸|◂", shiftedJoinerKey.hintedLabel)
            } else {
                assertTrue(fixture.id in excludedIds, "Unexpected layout fixture: ${fixture.id}")
                assertFalse(
                    normalBottom.any {
                        it.computedData.code == KeyCode.ZERO_WIDTH_JOINER || it.computedData.code == KeyCode.HALF_SPACE
                    },
                    "Layout ${fixture.id} must NOT contain ZWJ/ZWNJ on bottom row",
                )
            }
        }

        // Verify composer handles ZWJ (eyelash-ra गर्‍यो) and ZWNJ (explicit halanta क्‌ष) cleanly
        val zwjAction = CoreDevanagariComposer.compose("गर्", "\u200D", preetiIkarReorder = false)
        assertEquals(0, zwjAction.deleteCharsBeforeCursor)
        assertEquals("\u200D", zwjAction.insertText)
        assertEquals("गर्\u200Dयो", "गर्" + zwjAction.insertText + "यो")

        val zwnjAction = CoreDevanagariComposer.compose("क्", "\u200C", preetiIkarReorder = false)
        assertEquals(0, zwnjAction.deleteCharsBeforeCursor)
        assertEquals("\u200C", zwnjAction.insertText)
        assertEquals("क्\u200Cष", "क्" + zwnjAction.insertText + "ष")
    }
}
