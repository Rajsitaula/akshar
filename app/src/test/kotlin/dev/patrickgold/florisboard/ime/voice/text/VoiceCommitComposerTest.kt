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

package dev.patrickgold.florisboard.ime.voice.text

import dev.patrickgold.florisboard.ime.voice.text.VoiceTextTestSupport.Segment
import dev.patrickgold.florisboard.ime.voice.text.VoiceTextTestSupport.dictate
import dev.patrickgold.florisboard.ime.voice.text.VoiceTextTestSupport.dictateText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The live commit model: append-only output, punctuation decided when the next segment arrives or
 * dictation ends, no duplicated marks and no stray spaces.
 */
class VoiceCommitComposerTest {

    private val danda = "\u0964"

    @Test
    fun `a mark is committed with the following segment and never with its own`() {
        val commits = dictate("", Segment("म बिहान छ बजे उठ्छु"), Segment("त्यसपछि चिया खान्छु"))
        assertEquals("म बिहान छ बजे उठ्छु", commits[0])
        assertEquals("$danda त्यसपछि चिया खान्छु", commits[1])
        assertEquals(danda, commits[2])
    }

    @Test
    fun `what was committed is a prefix of everything committed later`() {
        val segments = listOf(
            "आज पानी परिरहेको छ",
            "त्यसैले म घरमै बसेको छु",
            "तिमी कहाँ जाँदै छौ",
            "म बजार जाँदै छु",
            "ओहो",
            "कति राम्रो फूल फुलेको रहेछ",
        )
        var previous = ""
        for (count in 1..segments.size) {
            val composer = VoiceCommitComposer(VoiceTextTestSupport.processor, "")
            val text = StringBuilder()
            for (i in 0 until count) text.append(composer.onSegment(segments[i], 900, false))
            assertTrue(text.startsWith(previous), "segment $count rewrote earlier text: '$previous' vs '$text'")
            previous = text.toString()
        }
    }

    @Test
    fun `a pause alone never produces a full stop`() {
        assertEquals("हामी भोलि बिहान पोखरा जान्छौँ$danda", dictateText("हामी भोलि बिहान", "पोखरा जान्छौँ"))
        assertEquals(
            "उनी गीत गाउँदै भान्सामा काम गर्दै थिइन्$danda",
            dictateText("उनी गीत गाउँदै", "भान्सामा काम गर्दै थिइन्"),
        )
        // No finite verb at the end of dictation: nothing is added.
        assertEquals("भोलि बिहान सात बजे", dictateText("भोलि बिहान सात बजे"))
    }

    @Test
    fun `a finite verb without a real pause does not end the sentence`() {
        val commits = dictate("", Segment("म घर गएँ"), Segment("खाना खाएँ", silenceBeforeMs = 100))
        assertEquals(" खाना खाएँ", commits[1])
    }

    @Test
    fun `a clause that continues the sentence is not cut off`() {
        assertEquals("म घर गएँ र खाना खाएँ$danda", dictateText("म घर गएँ", "र खाना खाएँ"))
        assertEquals("उसले भोलि आउँछु भन्यो$danda", dictateText("उसले भोलि आउँछु", "भन्यो"))
        assertEquals(
            "म विद्यालय जान्छु किनभने मलाई पढ्न मन लाग्छ$danda",
            dictateText("म विद्यालय जान्छु", "किनभने मलाई पढ्न मन लाग्छ"),
        )
    }

    @Test
    fun `questions need a question signal`() {
        assertEquals("तिमी कहाँ जाँदै छौ? म बजार जाँदै छु$danda", dictateText("तिमी कहाँ जाँदै छौ", "म बजार जाँदै छु"))
        assertEquals("तिमी आउँछौ कि आउँदैनौ?", dictateText("तिमी आउँछौ कि आउँदैनौ"))
        assertEquals("ऊ आयो र?", dictateText("ऊ आयो र"))
        // An embedded question is a statement.
        assertEquals("ऊ कहाँ गयो मलाई थाहा छैन$danda", dictateText("ऊ कहाँ गयो मलाई थाहा छैन"))
        // `कहिले पनि` is not an interrogative.
        assertEquals("म त्यहाँ कहिले पनि जान्नँ$danda", dictateText("म त्यहाँ कहिले पनि जान्नँ"))
    }

    @Test
    fun `an interrogative word far from the end does not make a long statement a question`() {
        // The clause with the interrogative word is closed by its own finite verb.
        assertEquals(
            "यो कति ठूलो थियो र अब के हुनेछ हामी अझै पनि बुझ्ने कोसिस गर्दै छौँ$danda",
            dictateText("यो कति ठूलो थियो र अब के हुनेछ हामी अझै पनि बुझ्ने कोसिस गर्दै छौँ"),
        )
        // Mid-sentence and more than seven words from the end.
        assertEquals(
            "हामी भोलि कुन बाटो भएर गाउँको पुरानो घरमा बिहानै सबै जना सँगै जानेछौँ$danda",
            dictateText("हामी भोलि कुन बाटो भएर गाउँको पुरानो घरमा बिहानै सबै जना सँगै जानेछौँ"),
        )
        // After the complementizer the question is reported, not asked.
        assertFalse(dictateText("उसले मलाई सोध्यो कि के यो काम आज नै सकिन्छ").contains('?'))
    }

    @Test
    fun `real questions keep their mark whatever their length`() {
        assertEquals("के तिमी भोलि बिहान हामीसँग पोखरा जान सक्छौ?", dictateText("के तिमी भोलि बिहान हामीसँग पोखरा जान सक्छौ"))
        assertEquals(
            "हिजो किन तिमीले मलाई फोन गर्दा पनि जवाफ दिएनौ?",
            dictateText("हिजो किन तिमीले मलाई फोन गर्दा पनि जवाफ दिएनौ"),
        )
        assertEquals(
            "तपाईंले यो फोन कहाँबाट कति रुपैयाँमा किन्नुभएको हो?",
            dictateText("तपाईंले यो फोन कहाँबाट कति रुपैयाँमा किन्नुभएको हो"),
        )
        assertEquals("तिमीले खाना खायौ र अब कहाँ जाँदै छौ?", dictateText("तिमीले खाना खायौ र अब कहाँ जाँदै छौ"))
    }

    @Test
    fun `exclamation only for interjections`() {
        assertEquals("ओहो! कति राम्रो फूल फुलेको रहेछ!", dictateText("ओहो", "कति राम्रो फूल फुलेको रहेछ"))
        assertEquals(
            "स्याबास! तिमीले राम्रो काम गर्\u200Dयौ$danda",
            dictateText("स्याबास", "तिमीले राम्रो काम गर्\u200Dयौ"),
        )
        assertEquals("आज धेरै गर्मी छ$danda", dictateText("आज धेरै गर्मी छ"))
    }

    @Test
    fun `commas only in the defined places`() {
        assertEquals(
            "आज पानी परिरहेको छ, त्यसैले म घरमै बसेको छु$danda",
            dictateText("आज पानी परिरहेको छ", "त्यसैले म घरमै बसेको छु"),
        )
        assertEquals("मैले फोन गरेँ, तर उसले उठाएन$danda", dictateText("मैले फोन गरेँ", "तर उसले उठाएन"))
        assertEquals("हो, म भोलि आउँछु$danda", dictateText("हो", "म भोलि आउँछु"))
        assertEquals("आमा, तपाईं कहिले आउनुहुन्छ?", dictateText("आमा", "तपाईं कहिले आउनुहुन्छ"))
        assertEquals(
            "जब म घर पुगेँ, आमा सुतिसक्नुभएको थियो$danda",
            dictateText("जब म घर पुगेँ", "आमा सुतिसक्नुभएको थियो"),
        )
        // A pause after a noun phrase or a converb gets nothing.
        assertEquals("बिहान उठेर दाँत माझ्नुपर्छ$danda", dictateText("बिहान उठेर", "दाँत माझ्नुपर्छ"))
        // A kinship term that is the subject, not an address, gets nothing.
        assertEquals("आमा बजार जानुभयो$danda", dictateText("आमा", "बजार जानुभयो"))
    }

    @Test
    fun `the first segment follows the text before the cursor`() {
        assertEquals("म आएँ", dictate("", Segment("म आएँ"))[0])
        assertEquals(" म आएँ", dictate("नमस्ते", Segment("म आएँ"))[0])
        assertEquals("म आएँ", dictate("नमस्ते ", Segment("म आएँ"))[0])
        assertEquals("म आएँ", dictate("पहिलो हरफ\n", Segment("म आएँ"))[0])
        assertEquals("म आएँ", dictate("(", Segment("म आएँ"))[0])
        // After a full stop: one space, and no second full stop.
        assertEquals(" म आएँ", dictate("म गएँ$danda", Segment("म आएँ"))[0])
    }

    @Test
    fun `text typed before dictation is context but is never punctuated`() {
        // The field already holds the subject; the dictated verb agrees with it.
        val commits = dictate("हामी भोलि", Segment("पोखरा जान्छौ"))
        assertEquals(" पोखरा जान्छौँ", commits[0])
        assertEquals(danda, commits[1])
    }

    @Test
    fun `marks are never duplicated`() {
        // The recogniser (or a later model) already produced the mark.
        val commits = dictate("", Segment("म घर गएँ$danda"), Segment("अनि सुतेँ"))
        assertEquals("म घर गएँ$danda", commits[0])
        assertEquals(" अनि सुतेँ", commits[1])
        val closed = dictate("", Segment("तिमी कहाँ छौ?"))
        assertEquals("", closed[1])
        for (commit in dictate("", Segment("हो"), Segment("म आउँछु"), Segment("तिमी पनि आऊ"))) {
            assertFalse(commit.contains("$danda$danda") || commit.contains(",,") || commit.contains("  "), commit)
        }
    }

    @Test
    fun `a forced split is a continuation`() {
        val commits = dictate(
            "",
            Segment("हामी हरेक दिन बिहान सबेरै उठ्छौँ"),
            Segment("अनि सँगै विद्यालय जान्छौँ", forcedSplit = true),
        )
        assertEquals(" अनि सँगै विद्यालय जान्छौँ", commits[1])
        assertEquals(danda, commits[2])
    }

    @Test
    fun `a word cut by a forced split is written as one word`() {
        val commits = dictate("", Segment("म त्रिभुवन विश्ववि"), Segment("द्यालयमा पढ्छु", forcedSplit = true))
        assertEquals("म त्रिभुवन विश्वविद्यालयमा पढ्छु$danda", commits.joinToString(""))
        // Two whole words on both sides of the cut stay two words.
        val whole = dictate("", Segment("म नयाँ"), Segment("घर जान्छु", forcedSplit = true))
        assertEquals("म नयाँ घर जान्छु$danda", whole.joinToString(""))
    }

    @Test
    fun `cancelled and empty sessions commit nothing at the end`() {
        assertEquals("", dictate("", Segment("म घर गएँ"), cancelled = true).last())
        assertEquals(listOf(""), dictate("म घर गएँ"))
        val commits = dictate("", Segment("   "), Segment("म घर गएँ"), Segment(""))
        assertEquals(listOf("", "म घर गएँ", "", danda), commits)
    }

    @Test
    fun `english words and digits pass through`() {
        assertEquals("म computer मा काम गर्छु$danda", dictateText("म computer मा काम गर्छु"))
        assertEquals("हामीले 2015 मा घर बनायौँ$danda", dictateText("हामीले 2015 मा घर बनायौँ"))
    }
}
