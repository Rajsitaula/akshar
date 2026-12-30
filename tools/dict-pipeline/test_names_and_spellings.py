# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Tests of build_names.py and roman_spellings.py, and of the two files the app ships from them."""
from __future__ import annotations

import gzip
import sys
import tempfile
import unittest
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))

import build_names  # noqa: E402
import roman_spellings as rs  # noqa: E402

ASSET = HERE.parents[1] / "app/src/main/assets/ime/dict/ne_NP/akshar_ne_roman_v1.tsv"
LEXICON = ASSET.with_name("akshar_ne_v1.tsv")


class NamesTest(unittest.TestCase):
    def test_what_is_a_mixed_case_name(self) -> None:
        for name in ("eSewa", "YouTube", "iPhone", "connectIPS"):
            self.assertTrue(build_names.is_name(name), name)
        for word in ("Nepal", "NTC", "esewa", "e-Sewa", "नेPal", "aB"):
            self.assertFalse(build_names.is_name(word), word)

    def test_short_and_chemical_forms_need_a_known_item(self) -> None:
        self.assertFalse(build_names.keep("NaCl", 2, wide_only=False))
        self.assertFalse(build_names.keep("abCde", 2, wide_only=False))
        self.assertTrue(build_names.keep("YouTube", 0, wide_only=False))
        self.assertFalse(build_names.keep("YouTube", 0, wide_only=True))

    def test_the_shipped_list_matches_its_record(self) -> None:
        self.assertEqual(build_names.verify(), [])


class SpellingRulesTest(unittest.TestCase):
    def test_a_transliteration_sounds_the_same_and_a_translation_does_not(self) -> None:
        self.assertGreaterEqual(rs.same_sounds("stadium", "स्टेडियम"), rs.MIN_SAME_LABEL)
        self.assertGreaterEqual(rs.same_sounds("messi", "मेस्सी"), rs.MIN_SAME_LABEL)
        self.assertLess(rs.same_sounds("communism", "साम्यवाद"), rs.MIN_SAME)

    def test_a_left_out_sign_is_found(self) -> None:
        for wrong in ("आउदै", "गराउदछौ", "गरेझै", "महिनौ", "रहयौ", "लुकाउदा"):
            self.assertTrue(rs.UNFINISHED.search(wrong), wrong)
        for right in ("आउँदै", "गर्दै", "गरेझैं", "महिनौं", "रह्यौ", "लुकाउँदा", "सधैं"):
            self.assertFalse(rs.UNFINISHED.search(right), right)

    def test_the_asset_holds_words_of_the_lexicon_best_source_first(self) -> None:
        with tempfile.TemporaryDirectory() as folder:
            pack, out = Path(folder) / rs.PACK_FILE, Path(folder) / "out.tsv"
            rs.write(pack, "# header\n", [
                ("messi", "मेसी", "wikidata"), ("messi", "मेस्सी", "aksharantar+wikidata"), ("messi", "मिस", "wikidata"),
                ("abel", "एबल", "wikidata"),
            ])
            self.assertEqual(rs.write_asset([pack], {"मेसी", "मेस्सी"}, out), 1)
            self.assertEqual(out.read_text("utf-8").splitlines()[1:], ["messi\tमेस्सी मेसी"])


class ShippedSpellingsTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls) -> None:
        cls.rows = [line.split("\t") for line in ASSET.read_text("utf-8").splitlines()[1:]]
        cls.words = {line.split("\t")[0] for line in LEXICON.read_text("utf-8").splitlines()}
        with gzip.open(rs.BASE / "admitted_modern.tsv.gz", "rt", encoding="utf-8") as f:
            cls.new = {line.split("\t")[0] for line in f if line[0] != "#"}

    def test_form(self) -> None:
        keys = [roman for roman, _ in self.rows]
        self.assertEqual(keys, sorted(set(keys)))
        self.assertTrue(all(k.isascii() and k.isalpha() and k == k.lower() for k in keys))
        self.assertLessEqual({w for _, words in self.rows for w in words.split(" ")}, self.words)

    def test_the_new_words_are_nepali(self) -> None:
        self.assertGreater(len(self.new), 25_000)
        self.assertFalse(self.new & (rs.HINDI | rs.REFUSED))
        self.assertFalse(self.new & {"और", "हैं", "लेकिन", "क्योंकि", "नहीं", "करना", "आपके", "उन्होंने"})
        # Indian names stay: Nepali writes them too.
        self.assertLessEqual({"दिल्ली", "कोहली", "मेस्सी", "स्टेडियम"}, self.words)


if __name__ == "__main__":
    unittest.main()
