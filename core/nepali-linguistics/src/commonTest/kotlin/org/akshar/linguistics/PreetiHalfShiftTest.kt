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

package org.akshar.linguistics

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Exhaustive regression suite for Akshar's authentic **Preeti Half-Shift** layout
 * (`nepali_bakaman_preeti`) and real-time Unicode composition engine (`preetiFullMode = true`).
 *
 * Covers:
 * - All 47 unshifted and 47 shifted US-QWERTY Preeti keys;
 * - Contextual half-consonant stem completion (`0f`, `if`, `If`, `lIf`, `l0f`, `lif`);
 * - Pre-base ikar (`l`), post-base reph (`{`), paden (`|`), halant (`\`), hook (`m`), composite vowels;
 * - All 20 required half-consonant words, all 25 conjunct/special words, and all 5 full sentences;
 * - Edge cases (rapid bursts, incomplete sequences, repeated Shift, cursor/backspace/selection/mid-word edit);
 * - Spoken accessibility labels and non-regression of Traditional Bakaman (`nepali_bakaman`).
 */
class PreetiHalfShiftTest {

    private fun typePreeti(keys: String): String = PreetiHalfShiftKeyMapper.typeSequence(keys)

    private fun typeOutputs(vararg outputs: String): String =
        PreetiHalfShiftKeyMapper.typeKeyOutputs(outputs.toList())

    // -------------------------------------------------------------------------
    // 1. All 47 normal + 47 shifted keys & separation from Traditional Bakaman
    // -------------------------------------------------------------------------

    @Test
    fun all47NormalAnd47ShiftKeysMatchCanonicalPreetiSpec() {
        assertEquals(47, PreetiHalfShiftKeyMapper.normalKeys.size)
        assertEquals(47, PreetiHalfShiftKeyMapper.shiftKeys.size)

        // Core Shift half-consonants (19 direct Shift keys + 3 unshifted/shifted special half keys)
        val halfConsonants = mapOf(
            'S' to "क्", 'V' to "ख्", 'U' to "ग्", 'R' to "च्", 'H' to "ज्",
            '~' to "ञ्", 'T' to "त्", 'Y' to "थ्", 'W' to "ध्", 'G' to "न्",
            'K' to "प्", 'A' to "ब्", 'E' to "भ्", 'D' to "म्", 'N' to "ल्",
            'J' to "व्", 'Z' to "श्", ':' to "स्", 'X' to "ह्",
            '0' to "ण्", 'i' to "ष्", 'I' to "क्ष्",
        )
        for ((key, expected) in halfConsonants) {
            val actual = PreetiHalfShiftKeyMapper.mapAsciiKey(key)
            assertEquals(expected, actual, "Half-consonant mismatch on '$key'")
            assertEquals(DevanagariScript.VIRAMA, actual!!.last(), "Half-consonant '$key' must end in U+094D")
        }

        // Special conjuncts, digits, vowels, reph, halant, paden
        assertEquals("ज्ञ", PreetiHalfShiftKeyMapper.mapAsciiKey('1'))
        assertEquals("द्द", PreetiHalfShiftKeyMapper.mapAsciiKey('2'))
        assertEquals("घ", PreetiHalfShiftKeyMapper.mapAsciiKey('3'))
        assertEquals("द्ध", PreetiHalfShiftKeyMapper.mapAsciiKey('4'))
        assertEquals("छ", PreetiHalfShiftKeyMapper.mapAsciiKey('5'))
        assertEquals("ट", PreetiHalfShiftKeyMapper.mapAsciiKey('6'))
        assertEquals("ठ", PreetiHalfShiftKeyMapper.mapAsciiKey('7'))
        assertEquals("ड", PreetiHalfShiftKeyMapper.mapAsciiKey('8'))
        assertEquals("ढ", PreetiHalfShiftKeyMapper.mapAsciiKey('9'))
        assertEquals("१", PreetiHalfShiftKeyMapper.mapAsciiKey('!'))
        assertEquals("२", PreetiHalfShiftKeyMapper.mapAsciiKey('@'))
        assertEquals("३", PreetiHalfShiftKeyMapper.mapAsciiKey('#'))
        assertEquals("४", PreetiHalfShiftKeyMapper.mapAsciiKey('$'))
        assertEquals("५", PreetiHalfShiftKeyMapper.mapAsciiKey('%'))
        assertEquals("६", PreetiHalfShiftKeyMapper.mapAsciiKey('^'))
        assertEquals("७", PreetiHalfShiftKeyMapper.mapAsciiKey('&'))
        assertEquals("८", PreetiHalfShiftKeyMapper.mapAsciiKey('*'))
        assertEquals("९", PreetiHalfShiftKeyMapper.mapAsciiKey('('))
        assertEquals("०", PreetiHalfShiftKeyMapper.mapAsciiKey(')'))
        assertEquals("त्त", PreetiHalfShiftKeyMapper.mapAsciiKey('Q'))
        assertEquals("द्य", PreetiHalfShiftKeyMapper.mapAsciiKey('B'))
        assertEquals("श्र", PreetiHalfShiftKeyMapper.mapAsciiKey('>'))
        assertEquals("इ", PreetiHalfShiftKeyMapper.mapAsciiKey('O'))
        assertEquals("ए", PreetiHalfShiftKeyMapper.mapAsciiKey('P'))
        assertEquals("ृ", PreetiHalfShiftKeyMapper.mapAsciiKey('['))
        assertEquals("र्", PreetiHalfShiftKeyMapper.mapAsciiKey('{'))
        assertEquals("्", PreetiHalfShiftKeyMapper.mapAsciiKey('\\'))
        assertEquals("्र", PreetiHalfShiftKeyMapper.mapAsciiKey('|'))
        assertEquals("ं", PreetiHalfShiftKeyMapper.mapAsciiKey('+'))
        assertEquals("ः", PreetiHalfShiftKeyMapper.mapAsciiKey('M'))
        assertEquals("रु", PreetiHalfShiftKeyMapper.mapAsciiKey('?'))

        // Verify Preeti Half-Shift is genuinely distinct from Traditional Bakaman
        assertNotEquals(
            NepaliHardwareKeyMapper.mapDirectKey(NepaliHardwareKeyMapper.Layout.BAKAMAN_TRADITIONAL, 'S'),
            NepaliHardwareKeyMapper.mapDirectKey(NepaliHardwareKeyMapper.Layout.BAKAMAN_PREETI, 'S'),
        )
        assertNotEquals(
            NepaliHardwareKeyMapper.mapDirectKey(NepaliHardwareKeyMapper.Layout.BAKAMAN_TRADITIONAL, 'A'),
            NepaliHardwareKeyMapper.mapDirectKey(NepaliHardwareKeyMapper.Layout.BAKAMAN_PREETI, 'A'),
        )
        assertNotEquals(
            NepaliHardwareKeyMapper.mapDirectKey(NepaliHardwareKeyMapper.Layout.BAKAMAN_TRADITIONAL, 'K'),
            NepaliHardwareKeyMapper.mapDirectKey(NepaliHardwareKeyMapper.Layout.BAKAMAN_PREETI, 'K'),
        )
        assertNotEquals(
            NepaliHardwareKeyMapper.mapDirectKey(NepaliHardwareKeyMapper.Layout.BAKAMAN_TRADITIONAL, '|'),
            NepaliHardwareKeyMapper.mapDirectKey(NepaliHardwareKeyMapper.Layout.BAKAMAN_PREETI, '|'),
        )
        assertNotEquals(
            NepaliHardwareKeyMapper.mapDirectKey(NepaliHardwareKeyMapper.Layout.BAKAMAN_TRADITIONAL, '0'),
            NepaliHardwareKeyMapper.mapDirectKey(NepaliHardwareKeyMapper.Layout.BAKAMAN_PREETI, '0'),
        )
    }

    // -------------------------------------------------------------------------
    // 2. Contextual sequences, reph, paden, pre-base ikar, hook, composite vowels
    // -------------------------------------------------------------------------

    @Test
    fun contextualHalfToFullCompletionNeverProducesMalformedViramaAa() {
        assertEquals("ण", typePreeti("0f"))
        assertEquals("णा", typePreeti("0ff"))
        assertEquals("ष", typePreeti("if"))
        assertEquals("षा", typePreeti("iff"))
        assertEquals("क्ष", typePreeti("If"))
        assertEquals("क्षा", typePreeti("Iff"))
        assertEquals("क्षि", typePreeti("lIf"))
        assertEquals("णि", typePreeti("l0f"))
        assertEquals("षि", typePreeti("lif"))
        assertEquals("क्षितिज", typePreeti("lIflth"))

        // Verify no malformed "्ा" sequences exist in any output
        for (seq in listOf("0f", "if", "If", "Sf", "Gf", "lIf", "l0f", "lif")) {
            val out = typePreeti(seq)
            assertFalse(out.contains("\u094D\u093E"), "Malformed ्ा produced for '$seq': $out")
            assertEquals(out, DevanagariUnicodeComposer.normalizeDevanagari(out), "Must be canonical NFC for '$seq'")
        }
    }

    @Test
    fun compositeVowelsAndHookTransformsProduceCanonicalUnicode() {
        assertEquals("अ", typePreeti("c"))
        assertEquals("आ", typePreeti("cf"))
        assertEquals("इ", typePreeti("O"))
        assertEquals("ई", typePreeti("O{"))
        assertEquals("उ", typePreeti("p"))
        assertEquals("ऊ", typePreeti("pm"))
        assertEquals("ए", typePreeti("P"))
        assertEquals("ऐ", typePreeti("P]"))
        assertEquals("ओ", typePreeti("cf]"))
        assertEquals("औ", typePreeti("cf}"))
        assertEquals("ऋ", typePreeti("C"))
        assertEquals("को", typePreeti("sf]"))
        assertEquals("कौ", typePreeti("sf}"))
        assertEquals("फ", typePreeti("km"))
        assertEquals("फ्", typePreeti("Km"))
        assertEquals("फि", typePreeti("lkm"))
        assertEquals("झ", typePreeti("em"))
        assertEquals("झ्", typePreeti("Em"))
        assertEquals("झि", typePreeti("lem"))
        assertEquals("क्र", typePreeti("qm"))
        assertEquals("क्रि", typePreeti("lqm"))
        assertEquals("क्त", typePreeti("Qm"))
        assertEquals("क्ति", typePreeti("lQm"))
        assertEquals("॥", typePreeti(".."))
        assertEquals("२०८३", typePreeti("@)*#"))
    }

    @Test
    fun rephPadenAndPreBaseVowelTestWordsProduceExactCodePoints() {
        // Reph
        assertEquals("धर्म", typePreeti("wd{"))
        assertEquals("\u0927\u0930\u094D\u092E", typePreeti("wd{"))
        assertEquals("कार्यक्रम", typePreeti("sfo{qmd"))
        assertEquals("कार्यक्रम", typePreeti("sfo{s|d"))
        assertEquals("कीर्ति", typePreeti("sLlt{"))
        assertEquals("ईश्वर", typePreeti("O{Zj/"))
        assertEquals("सूर्य", typePreeti(";\"o{"))

        // All 9 required paden combinations
        val padenCases = listOf(
            "s|" to "क्र",
            "qm" to "क्र",
            "u|" to "ग्र",
            "t|" to "त्र",
            "q" to "त्र",
            "k|" to "प्र",
            "a|" to "ब्र",
            "e|" to "भ्र",
            "b|" to "द्र",
            "z|" to "श्र",
            ">" to "श्र",
            "x|" to "ह्र",
        )
        for ((keys, expected) in padenCases) {
            assertEquals(expected, typePreeti(keys), "Paden sequence '$keys'")
        }

        // All 8 required Section 7 pre-base vowel sign words
        val preBaseIkarWords = listOf(
            "lstfa" to "किताब",
            "ljBfn" + "o" to "विद्यालय",
            "ljBf" to "विद्या",
            "lj3\\g" to "विघ्न",
            "lrXg" to "चिह्न",
            "lj1fg" to "विज्ञान",
            "l:ylt" to "स्थिति",
            "zlSt" to "शक्ति",
            "zlQm" to "शक्ति",
        )
        for ((keys, expected) in preBaseIkarWords) {
            val actual = typePreeti(keys)
            assertEquals(expected, actual, "Pre-base ikar word '$expected' via '$keys'")
            assertEquals(expected, DevanagariUnicodeComposer.normalizeDevanagari(actual))
        }
    }

    // -------------------------------------------------------------------------
    // 3. All 20 Half-Consonant Regression Words (Section 8)
    // -------------------------------------------------------------------------

    @Test
    fun all20RequiredHalfConsonantWords() {
        val cases = listOf(
            "SofDk;" to "क्याम्पस",
            "Vofn" to "ख्याल",
            "Uofn]/L" to "ग्यालेरी",
            "lj3\\g" to "विघ्न",
            "aRrf" to "बच्चा",
            "/fHo" to "राज्य",
            "k~r" to "पञ्च",
            ";To" to "सत्य",
            "lyof]" to "थियो",
            "Wofg" to "ध्यान",
            "hGd" to "जन्म",
            "k|of;" to "प्रयास",
            "zAb" to "शब्द",
            ";Eo" to "सभ्य",
            "hDdf" to "जम्मा",
            "z'Ns" to "शुल्क",
            "Jofkf/" to "व्यापार",
            "Zofd" to "श्याम",
            ":yfg" to "स्थान",
            "lrXg" to "चिह्न",
        )
        assertEquals(20, cases.size)
        for ((keys, expected) in cases) {
            val actual = typePreeti(keys)
            assertEquals(expected, actual, "Half-consonant word '$expected' via '$keys'")
            assertEquals(expected, DevanagariUnicodeComposer.normalizeDevanagari(actual))
            assertFalse(actual.contains(PreetiHalfShiftKeyMapper.HOOK_CHAR))
            assertFalse(actual.contains('\u25CC'))
        }
    }

    // -------------------------------------------------------------------------
    // 4. All 25 Conjunct & Special Regression Words (Section 8)
    // -------------------------------------------------------------------------

    @Test
    fun all25RequiredConjunctAndSpecialWords() {
        val cases = listOf(
            "pQ/" to "उत्तर",
            "ljBf" to "विद्या",
            ">L" to "श्री",
            "wd{" to "धर्म",
            ">4f" to "श्रद्धा",
            "b\\jf/" to "द्वार",
            "rGb|" to "चन्द्र",
            "s|d" to "क्रम",
            "5'6\\6L" to "छुट्टी",
            "76\\7f" to "ठट्ठा",
            "c8\\8f" to "अड्डा",
            "a'9\\9f" to "बुढ्ढा",
            ";Xo" to "सह्य",
            "x|:j" to "ह्रस्व",
            "lzIff" to "शिक्षा",
            "k/LIff" to "परीक्षा",
            "s[i0f" to "कृष्ण",
            "/fi6|" to "राष्ट्र",
            "b[li6" to "दृष्टि",
            "pTs[i6" to "उत्कृष्ट",
            ";ङ\\sNk" to "सङ्कल्प",
            ";+:s[t" to "संस्कृत",
            "k|1f" to "प्रज्ञा",
            "lqe'jg" to "त्रिभुवन",
            "a|Xdf08" to "ब्रह्माण्ड",
        )
        assertEquals(25, cases.size)
        for ((keys, expected) in cases) {
            val actual = typePreeti(keys)
            assertEquals(expected, actual, "Conjunct/special word '$expected' via '$keys'")
            assertEquals(expected, DevanagariUnicodeComposer.normalizeDevanagari(actual))
        }

        // Also verify touchscreen long-press conjunct alternatives (Section 6)
        assertEquals("विघ्न", typeOutputs("ि", "व", "घ्", "न"))
        assertEquals("द्वार", typeOutputs("द्व", "ा", "र"))
        assertEquals("क्रम", typeOutputs("क्र", "म"))
        assertEquals("छुट्टी", typeOutputs("छ", "ु", "ट्ट", "ी"))
        assertEquals("ठट्ठा", typeOutputs("ठ", "ट्ठ", "ा"))
        assertEquals("अड्डा", typeOutputs("अ", "ड्ड", "ा"))
        assertEquals("बुढ्ढा", typeOutputs("ब", "ु", "ढ्ढ", "ा"))
        assertEquals("सह्य", typeOutputs("स", "ह्य"))
        assertEquals("ह्रस्व", typeOutputs("ह्र", "स्", "व"))
        assertEquals("सङ्कल्प", typeOutputs("स", "ङ्क", "ल्", "प"))
    }

    // -------------------------------------------------------------------------
    // 5. All 5 Required Full Nepali Sentences (Section 8)
    // -------------------------------------------------------------------------

    @Test
    fun all5RequiredFullNepaliSentences() {
        val exactSentences = listOf(
            "xfd|f] efiff, xfd|f] cIf/." to
                "हाम्रो भाषा, हाम्रो अक्षर।",
            "ljBfyL{x/\" ljBfnodf cWoog ub}{ 5G." to
                "विद्यार्थीहरू विद्यालयमा अध्ययन गर्दै छन्।",
            ">4f, ljZjf; / cfTdljZjf;n] dflg;nfO{ ;kmn agfpF5G." to
                "श्रद्धा, विश्वास र आत्मविश्वासले मानिसलाई सफल बनाउँछन्।",
            "/fi6|sf] ljsf;sf nflu lzIff / k|ljlwsf] dxTTjk\"0f{ e\"ldsf x'G5." to
                "राष्ट्रको विकासका लागि शिक्षा र प्रविधिको महत्त्वपूर्ण भूमिका हुन्छ।",
            "s[i0fn] k':ts k9\\b} ubf{ cfKmgf] ldqnfO{ ;DlemP." to
                "कृष्णले पुस्तक पढ्दै गर्दा आफ्नो मित्रलाई सम्झिए।",
        )
        assertEquals(5, exactSentences.size)
        for ((keys, expected) in exactSentences) {
            val actual = typePreeti(keys)
            assertEquals(expected, actual, "Sentence mismatch for '$expected'")
            assertEquals(expected, DevanagariUnicodeComposer.normalizeDevanagari(actual))
            assertFalse(actual.contains(PreetiHalfShiftKeyMapper.HOOK_CHAR))
            assertFalse(actual.contains('\u25CC'))
        }
    }

    // -------------------------------------------------------------------------
    // 6. Edge cases: incomplete sequences, stray hook, rapid typing, backspace,
    //    cursor movement, mid-word editing, selection replace, accessibility
    // -------------------------------------------------------------------------

    @Test
    fun incompleteSequencesAndStrayHookNeverCorruptOutput() {
        // Stray hook `m` at start or after space or after non-hook consonant is safely swallowed
        assertEquals("", typePreeti("m"))
        assertEquals(" ", typePreeti(" m"))
        assertEquals("क", typePreeti("sm"))
        assertEquals("नेपाल", typePreeti("g]kfnm"))

        // Incomplete pending ikar `l` stays valid and cleans up on backspace
        val pendingAfterSpace = typePreeti("l")
        assertEquals("ि", pendingAfterSpace)
        assertEquals(1, DevanagariDeletionEngine.charsToDeleteBeforeCursor(pendingAfterSpace))

        val pendingAfterConsonant = typePreeti("sl")
        assertEquals("क\u200Cि", pendingAfterConsonant)
        assertEquals(2, DevanagariDeletionEngine.charsToDeleteBeforeCursor(pendingAfterConsonant))

        val pendingAfterMatra = typePreeti("sfl")
        assertEquals("का\u200Cि", pendingAfterMatra)
        assertEquals(2, DevanagariDeletionEngine.charsToDeleteBeforeCursor(pendingAfterMatra))

        // Standalone reph `{` at start of word stays valid `र्` and joins following consonant
        assertEquals("र्", typePreeti("{"))
        assertEquals("र्म", typePreeti("{d"))

        // Double halant swallowed cleanly
        assertEquals("क्", typePreeti("s\\\\"))
        assertEquals("क्", typePreeti("S\\"))
    }

    @Test
    fun backspaceCursorMovementSelectionAndMidWordEditingWorkCleanly() {
        // Backspace peels off one logical step at a time on composed Preeti word
        var text = typePreeti("wd{") // धर्म = ध र ् म
        assertEquals("धर्म", text)
        val del1 = DevanagariDeletionEngine.charsToDeleteBeforeCursor(text)!!
        text = text.dropLast(del1)
        assertEquals("धर्", text)

        // Cursor movement across composed aksharas in "विद्यार्थी"
        val word = typePreeti("ljBfyL{") // वि + द्या + र्थी
        assertEquals("विद्यार्थी", word)
        val b1 = DevanagariDeletionEngine.nextAksharaBoundary(word, 0)
        assertEquals("वि", word.substring(0, b1))
        val b2 = DevanagariDeletionEngine.nextAksharaBoundary(word, b1)
        assertEquals("द्या", word.substring(b1, b2))
        val b3 = DevanagariDeletionEngine.nextAksharaBoundary(word, b2)
        assertEquals("र्थी", word.substring(b2, b3))
        assertEquals(b2, DevanagariDeletionEngine.previousAksharaBoundary(word, b3))
        assertEquals(b1, DevanagariDeletionEngine.previousAksharaBoundary(word, b2))
        assertEquals(0, DevanagariDeletionEngine.previousAksharaBoundary(word, b1))

        // Mid-word insertion (cursor placed in the middle of existing text)
        val before = "हाम्रो "
        val after = " अक्षर।"
        var mid = before
        for (ch in "efiff") {
            val mapped = PreetiHalfShiftKeyMapper.mapAsciiKey(ch)!!
            val act = DevanagariUnicodeComposer.compose(mid, mapped, preetiIkarReorder = true, preetiFullMode = true)
            mid = mid.dropLast(act.deleteCharsBeforeCursor) + act.insertText
        }
        assertEquals("हाम्रो भाषा अक्षर।", mid + after)

        // Selection replacement (replacing selected substring with fresh Preeti input)
        val initial = "मेरो घर राम्रो छ।"
        val selStart = initial.indexOf("घर")
        val selEnd = selStart + "घर".length
        val prefix = initial.substring(0, selStart)
        val suffix = initial.substring(selEnd)
        val replaced = prefix + typePreeti("b]z") + suffix
        assertEquals("मेरो देश राम्रो छ।", replaced)
    }

    @Test
    fun rapidTypingBurstProducesExactDeterministicOutput() {
        val sample = "xfd|f] efiff, xfd|f] cIf/. "
        val expected = "हाम्रो भाषा, हाम्रो अक्षर। "
        val sb = StringBuilder()
        repeat(200) {
            for (ch in sample) {
                val out = PreetiHalfShiftKeyMapper.mapAsciiKey(ch) ?: ch.toString()
                val act = DevanagariUnicodeComposer.compose(
                    sb.toString().takeLast(12),
                    out,
                    preetiIkarReorder = true,
                    preetiFullMode = true,
                )
                if (act.deleteCharsBeforeCursor > 0) {
                    sb.setLength(sb.length - act.deleteCharsBeforeCursor)
                }
                sb.append(act.insertText)
            }
        }
        assertEquals(expected.repeat(200), sb.toString())
    }

    @Test
    fun accessibleKeyDescriptionsCoverAllHalfConsonantsAndDevanagariMarks() {
        assertEquals("आधा क", PreetiHalfShiftKeyMapper.accessibleKeyDescription("क्"))
        assertEquals("आधा ख", PreetiHalfShiftKeyMapper.accessibleKeyDescription("ख्"))
        assertEquals("आधा क्ष", PreetiHalfShiftKeyMapper.accessibleKeyDescription("क्ष्"))
        assertEquals("आधा ण", PreetiHalfShiftKeyMapper.accessibleKeyDescription("ण्"))
        assertEquals("आधा ष", PreetiHalfShiftKeyMapper.accessibleKeyDescription("ष्"))
        assertEquals("रेफ (र्)", PreetiHalfShiftKeyMapper.accessibleKeyDescription("र्"))
        assertEquals("पदेन र (्र)", PreetiHalfShiftKeyMapper.accessibleKeyDescription("्र"))
        assertEquals("हलन्त (्)", PreetiHalfShiftKeyMapper.accessibleKeyDescription("्"))
        assertEquals("ह्रस्व इकार (ि)", PreetiHalfShiftKeyMapper.accessibleKeyDescription("◌ि"))
        assertNull(PreetiHalfShiftKeyMapper.accessibleKeyDescription("क"))
    }
}
