#!/usr/bin/env python3
# Copyright 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Every normalisation rule, with Nepali examples."""

from __future__ import annotations

import unicodedata
import unittest

import voice_normalize as vn

ZWJ, ZWNJ = "\u200d", "\u200c"
EYELASH = "गर्" + ZWJ + "यो"
REPH = "गर्यो"
PINNED_FINGERPRINT = "d9cc8b224e3bebe3b07e1f850a1c9b9242b73bbadd249f4ff5034ce155a462e0"


def one(text: str, rule: str) -> str:
    return vn.apply_rules(text, (rule,))


class RuleTests(unittest.TestCase):
    def test_nfc_composes_and_uses_one_nukta_form(self) -> None:
        self.assertEqual(one("\u0928\u093c", "nfc"), "\u0929")
        self.assertEqual(one("\u0958", "nfc"), "\u0915\u093c")

    def test_nfc_reorders_nukta_and_virama_but_not_matras(self) -> None:
        self.assertEqual(one("क\u094d\u093c", "nfc"), "क\u093c\u094d")
        self.assertNotEqual(one("का\u0902", "nfc"), one("कां"[0] + "\u0902\u093e", "nfc"))

    def test_nukta_form_never_drops_nukta(self) -> None:
        self.assertEqual(vn.normalize("\u0929"), "\u0928\u093c")
        self.assertNotEqual(vn.normalize("क़"), vn.normalize("क"))

    def test_zero_width_and_eyelash_ra(self) -> None:
        self.assertEqual(one(EYELASH, "remove_zero_width"), REPH)
        self.assertEqual(one("क्" + ZWNJ + "ष", "remove_zero_width"), "क्ष")
        self.assertNotEqual(vn.normalize(EYELASH, "strict"), vn.normalize(REPH, "strict"))
        self.assertEqual(vn.normalize(EYELASH), vn.normalize(REPH))

    def test_digits(self) -> None:
        self.assertEqual(one("२०२६ साल", "unify_digits"), "2026 साल")

    def test_digit_grouping_keeps_decimals_times_and_lists(self) -> None:
        self.assertEqual(vn.normalize("रु. १,००,००० र 100,000"), "रु 100000 र 100000")
        self.assertEqual(vn.normalize("3.5 बजे 10:30"), "3.5 बजे 10:30")
        self.assertEqual(vn.normalize("१,२"), "1 2")
        self.assertNotEqual(vn.normalize("3.5"), vn.normalize("35"))

    def test_hyphen_splits_words(self) -> None:
        self.assertEqual(vn.words("आमा-बुबा"), ["आमा", "बुबा"])
        self.assertEqual(vn.words("आमा–बुबा"), ["आमा", "बुबा"])
        self.assertEqual(one("आमा-बुबा", "remove_punctuation"), "आमा-बुबा")

    def test_punctuation(self) -> None:
        self.assertEqual(vn.normalize("“हो”, भन्यो। के? वाह! (अनि) ॥ a|b"),
                         "हो भन्यो के वाह अनि a b")
        self.assertEqual(vn.normalize("हो,तर डा.राम it's"), "हो तर डा राम its")
        self.assertEqual(vn.normalize("५०% & @ #"), "50% & @ #")

    def test_suffix_after_closing_bracket_stays_attached(self) -> None:
        self.assertEqual(vn.words("(FTIR)मार्फत"), ["ftirमार्फत"])
        self.assertEqual(vn.words("“सगरमाथा”को"), ["सगरमाथाको"])
        self.assertEqual(vn.words("हो(अनि)"), ["हो", "अनि"])

    def test_lowercase(self) -> None:
        self.assertEqual(one("WiFi छ", "lowercase_latin"), "wifi छ")

    def test_real_spelling_differences_survive_normalisation(self) -> None:
        for a, b in (("आँ", "आं"), ("दिन", "दीन"), ("शेष", "सेस"), ("वन", "बन"),
                     ("संघ", "सङ्घ"), ("दुःख", "दुख")):
            self.assertNotEqual(vn.normalize(a), vn.normalize(b), a)

    def test_lenient_folds(self) -> None:
        for a, b in (("आँ", "आं"), ("दीन", "दिन"), ("ऊन", "उन"), ("शेष", "सेस"), ("वन", "बन"),
                     ("सङ्घ", "संघ"), ("हिन्दी", "हिंदि")):
            self.assertEqual(vn.normalize(a, "lenient_orthography"),
                             vn.normalize(b, "lenient_orthography"), a)
        self.assertEqual(one("साम्य", "fold_nasals"), "साम्य")

    def test_whitespace(self) -> None:
        self.assertEqual(vn.normalize("  क \t\n ख\u00a0ग ", "strict"), "क ख ग")

    def test_strict_is_nfc_and_whitespace_only(self) -> None:
        text = "“हो”, २ WiFi" + ZWJ + " ।"
        self.assertEqual(vn.normalize(text, "strict"), unicodedata.normalize("NFC", text))

    def test_words_are_not_merged_or_split_without_a_rule(self) -> None:
        text = "सबैजना सँगै जाऔँला हिमशृङ्खला मातृभाषाको गर्" + ZWJ + "यौँ २०७८ सालमा"
        for profile in vn.PROFILES:
            self.assertEqual(len(vn.words(text, profile)), len(text.split()), profile)

    def test_combining_marks_alone_are_preserved(self) -> None:
        for mark in "\u0901\u0902\u0903\u093c\u093e\u093f\u094d":
            self.assertIn(vn.normalize("क" + mark + "ख")[1], mark)

    def test_idempotent(self) -> None:
        for line in vn._PROBE:
            for profile in vn.PROFILES:
                once = vn.normalize(line, profile)
                self.assertEqual(vn.normalize(once, profile), once, (profile, line))

    def test_unknown_rule_is_an_error(self) -> None:
        with self.assertRaises(ValueError):
            vn.apply_rules("क", ("drop_hard_words",))

    def test_every_rule_is_documented(self) -> None:
        for rule in vn.RULES:
            self.assertTrue(rule.description and rule.justification, rule.name)

    def test_behaviour_is_pinned(self) -> None:
        # If this fails you changed scoring. Bump NORMALIZATION_VERSION, update the pin here and
        # the README, and re-pin every baseline in a reviewed commit that says why.
        self.assertEqual((vn.NORMALIZATION_VERSION, vn.fingerprint()),
                         ("1.0.0", PINNED_FINGERPRINT))


class MarkTests(unittest.TestCase):
    def test_words_match_the_normalised_profile(self) -> None:
        text = "हो, तर आमा-बुबा? रु. 1,500 ॥ वाह!"
        words, leading, after = vn.words_and_marks(text)
        self.assertEqual(words, vn.words(text))
        self.assertEqual(leading, [])
        marks = {w: a for w, a in zip(words, after) if a}
        self.assertEqual(marks, {"हो": [","], "बुबा": ["?"], "1500": ["।"], "वाह": ["!"]})


if __name__ == "__main__":
    unittest.main()
