#!/usr/bin/env python3
# Copyright 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Tests of the vocabulary coverage tool. No JVM is needed: the app's answers are faked.

Run via:
    python3 -m unittest tools/dict-pipeline/test_coverage_report.py
"""

from __future__ import annotations

import bz2
import io
import json
import sys
import tarfile
import tempfile
import unittest
from pathlib import Path

PIPELINE_DIR = Path(__file__).resolve().parent
if str(PIPELINE_DIR) not in sys.path:
    sys.path.insert(0, str(PIPELINE_DIR))

import coverage_report as cr  # noqa: E402

HEADER = "word\tknown\thow\tflags\tfrequency\ttier\troot\tsuffix\ttyping_known\tranked"


def row(known: bool, how: str = "lexicon", typing: bool = True) -> cr.WordRow:
    return cr.WordRow(known, how, "", 500, "mid", "", "", typing, typing)


def texts(tokens):
    return [t.text for t in tokens]


class TokenizeTest(unittest.TestCase):

    def test_punctuation_danda_hyphen_and_abbreviation_sign_separate_words(self):
        self.assertEqual(texts(cr.tokenize("आमा-बुबा, घर। डा॰ राम?")),
                         ["आमा", "बुबा", "घर", "डा", "राम"])

    def test_numbers_and_latin_are_their_own_kinds(self):
        tokens = cr.tokenize("२०७७ सालको १२औँ WiFi 5")

        self.assertEqual([(t.kind, t.text) for t in tokens],
                         [("number", "२०७७"), ("word", "सालको"), ("number", "१२औँ"),
                          ("latin", "WiFi"), ("number", "5")])

    def test_joiners_are_removed_except_the_eyelash_ra(self):
        self.assertEqual(cr.lookup_key("गर्\u200dयो"), "गर्\u200dयो")
        self.assertEqual(cr.lookup_key("क्\u200dष"), "क्ष")
        self.assertEqual(cr.lookup_key("सक्\u200cछ"), "सक्छ")
        self.assertEqual(cr.lookup_key("घर\u200c"), "घर")

    def test_text_is_nfc_and_invisible_characters_are_deleted(self):
        self.assertEqual(texts(cr.tokenize("\ufeffघ\u200bर \u0958लम")), ["घर", "\u0915\u093cलम"])


class SourceTest(unittest.TestCase):

    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.folder = Path(self.temp.name)

    def write(self, name: str, content: str) -> str:
        path = self.folder / name
        path.write_text(content, encoding="utf-8")
        return str(path)

    def units(self, spec: str):
        return list(cr.read_units(cr.parse_source(spec)))

    def test_text_tsv_and_jsonl_sources(self):
        self.assertEqual(self.units("a=text:" + self.write("a.txt", "घर\n\nबाटो\n")), ["घर", "बाटो"])
        self.assertEqual(self.units("b=tsv:1:" + self.write("b.tsv", "x\tघर जाऊ\ty\n")), ["घर जाऊ"])
        path = self.write("c.jsonl", json.dumps({"text": "घर"}, ensure_ascii=False) + "\n{}\n")
        self.assertEqual(self.units("c=jsonl:text:" + path), ["घर"])

    def test_leipzig_sentences_from_a_file_and_from_the_archive(self):
        content = "1\tघर राम्रो छ।\n2\tबाटो लामो छ।\n"
        archive = self.folder / "corpus.tar.gz"
        with tarfile.open(archive, "w:gz") as tar:
            data = content.encode()
            info = tarfile.TarInfo("corpus/corpus-sentences.txt")
            info.size = len(data)
            tar.addfile(info, io.BytesIO(data))

        expected = ["घर राम्रो छ।", "बाटो लामो छ।"]
        self.assertEqual(self.units("a=leipzig:" + self.write("s.txt", content)), expected)
        self.assertEqual(self.units(f"b=leipzig:{archive}"), expected)

    def test_wiki_dump_keeps_prose_of_main_pages_only(self):
        page = "<page><ns>{ns}</ns>{extra}<revision><text>{text}</text></revision></page>"
        body = "== शीर्षक ==\n{{Infobox|x={{y}}}}'''नेपाल''' [[हिमालय|हिमाली]] देश हो।&lt;ref&gt;अ&lt;/ref&gt; सुन्दर छ।"
        xml = "<mediawiki>" + page.format(ns=0, extra="", text=body) \
            + page.format(ns=1, extra="", text="वार्ता") \
            + page.format(ns=0, extra='<redirect title="x" />', text="अनुप्रेषण") + "</mediawiki>"
        path = self.folder / "dump.xml.bz2"
        path.write_bytes(bz2.compress(xml.encode()))

        self.assertEqual(self.units(f"w=wiki:{path}"),
                         ["शीर्षक", "नेपाल हिमाली देश हो।", "सुन्दर छ।"])

    def test_bad_source_specifications_are_refused(self):
        for spec in ("x", "a=pdf:file", "a=tsv:x:file", "a=jsonl:file", "a=text:"):
            with self.assertRaises(ValueError, msg=spec):
                cr.parse_source(spec)


class ReportTest(unittest.TestCase):

    ANSWERS = {
        "old": {"घर": row(True), "घरमा": row(True, "morphology"), "झ्याप": row(False, "unknown", False),
                "गरिहाल्यो": row(False, "unknown", True), "छ": row(True)},
        "new": {"घर": row(True), "घरमा": row(True), "झ्याप": row(True),
                "गरिहाल्यो": row(False, "unknown", True), "छ": row(False, "unknown", False)},
    }

    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.folder = Path(self.temp.name)
        corpus = self.folder / "corpus.txt"
        corpus.write_text("घर छ\nघरमा झ्याप छ\nघरमा झ्याप छ\nगरिहाल्यो 5 ok\n", encoding="utf-8")
        for name in self.ANSWERS:
            (self.folder / name).write_bytes(name.encode())
        self.source = cr.parse_source(f"dev=text:{corpus}")

    def describe(self, words, akd):
        answers = self.ANSWERS[Path(akd).name]
        return {w: answers[w] for w in words}

    def test_coverage_unknown_rate_and_units_with_an_unknown_word(self):
        report, _, _ = cr.build_report([self.source], [str(self.folder / "old")], self.describe)
        figures = report["sources"]["dev"]["lexicons"][0]

        self.assertEqual(figures["units"], 4)
        self.assertEqual(figures["unique_units"], 3)
        self.assertEqual(figures["word_tokens"], 9)
        self.assertEqual(figures["word_types"], 5)
        self.assertEqual(figures["number_tokens"], 1)
        self.assertEqual(figures["latin_tokens"], 1)
        self.assertAlmostEqual(figures["decoder"]["token_coverage"], 6 / 9)
        self.assertAlmostEqual(figures["decoder"]["type_coverage"], 3 / 5)
        self.assertAlmostEqual(figures["decoder"]["unknown_word_rate"], 3 / 9)
        self.assertAlmostEqual(figures["decoder"]["units_with_unknown"], 3 / 4)
        self.assertAlmostEqual(figures["decoder"]["unique_units_with_unknown"], 2 / 3)
        self.assertAlmostEqual(figures["typing"]["units_with_unknown"], 2 / 4)
        self.assertEqual(figures["how"]["morphology"], {"tokens": 2, "types": 1})

    def test_two_lexicon_builds_are_compared_on_the_same_text(self):
        akds = [str(self.folder / "old"), str(self.folder / "new")]
        report, counted, infos = cr.build_report([self.source], akds, self.describe)
        change = report["sources"]["dev"]["comparison"]

        self.assertEqual(change["newly_known"], [("झ्याप", 2)])
        self.assertEqual(change["newly_unknown"], [("छ", 3)])
        cr.write_outputs(self.folder / "out", report, counted, infos)
        self.assertIn("Lexicon 2 against lexicon 1", (self.folder / "out" / "coverage.md").read_text("utf-8"))
        self.assertTrue((self.folder / "out" / "unknown_dev.lexicon2.tsv").is_file())

    def test_diagnostic_words_are_marked_and_unknown_words_are_ranked(self):
        source = self.source._replace(diagnostic=True)
        report, counted, infos = cr.build_report([source], [str(self.folder / "old")], self.describe)
        cr.write_outputs(self.folder / "out", report, counted, infos)
        lines = (self.folder / "out" / "unknown_dev.tsv").read_text("utf-8").splitlines()

        self.assertTrue(lines[0].startswith("# DIAGNOSTIC ONLY"))
        self.assertEqual([line.split("\t")[0] for line in lines[2:]], ["झ्याप", "गरिहाल्यो"])
        self.assertEqual(cr.ranked_unknown(counted["dev"], infos[0]),
                         [("झ्याप", 2), ("गरिहाल्यो", 1)])


class SpellingNeighbourTest(unittest.TestCase):

    def neighbours(self, word):
        return set(cr.spelling_neighbours(word))

    def test_one_spelling_feature_is_changed_at_a_time(self):
        self.assertIn(("nasal_letter", "अङ्क"), self.neighbours("अंक"))
        self.assertIn(("nasal_letter", "अंक"), self.neighbours("अङ्क"))
        self.assertIn(("chandrabindu", "सँग"), self.neighbours("संग"))
        self.assertIn(("vowel_length", "सुरू"), self.neighbours("सुरु"))
        self.assertIn(("ba_va", "बिषय"), self.neighbours("विषय"))
        self.assertIn(("sibilant", "सुरु"), self.neighbours("शुरु"))
        self.assertIn(("final_halanta", "गर्छन्"), self.neighbours("गर्छन"))
        self.assertIn(("final_halanta", "विधिवत"), self.neighbours("विधिवत्"))
        self.assertNotIn(("vowel_length", "सूरू"), self.neighbours("सुरु"))

    def test_a_word_is_never_its_own_neighbour_and_a_vowel_takes_no_halanta(self):
        self.assertNotIn("घर", [variant for _, variant in cr.spelling_neighbours("घर")])
        self.assertFalse([v for r, v in cr.spelling_neighbours("पानी") if r == "final_halanta"])

    def test_a_lone_halanta_has_no_empty_neighbour(self):
        self.assertNotIn("", [variant for _, variant in cr.spelling_neighbours("\u094d")])

    def test_unknown_words_with_a_known_neighbour_are_counted(self):
        answers = {"घर": row(True), "अंक": row(False, "unknown", False), "अङ्क": row(True),
                   "झ्याप": row(False, "unknown", False), "संग": row(False, "unknown", False),
                   "सँग": row(True)}
        asked = []

        def describe(words, akd):
            asked.append(list(words))
            return {w: answers.get(w, row(False, "unknown", False)) for w in words}

        with tempfile.TemporaryDirectory() as folder:
            corpus = Path(folder, "c.txt")
            corpus.write_text("घर अंक अंक\nझ्याप झ्याप संग\n", encoding="utf-8")
            akd = Path(folder, "old")
            akd.write_bytes(b"x")
            source = cr.parse_source(f"dev=text:{corpus}")
            report, counted, infos = cr.build_report([source], [str(akd)], describe,
                                                     variants_min_count=2)
            cr.write_outputs(Path(folder, "out"), report, counted, infos)
            listed = Path(folder, "out", "variants_dev.tsv").read_text("utf-8").splitlines()

        found = report["sources"]["dev"]["lexicons"][0]["variants"]
        # संग occurs once, so it is below the count limit and is not looked at.
        self.assertEqual(found["examined"], {"types": 2, "tokens": 4})
        self.assertEqual(found["any"], {"types": 1, "tokens": 2})
        self.assertEqual(found["rules"]["nasal_letter"], {"types": 1, "tokens": 2})
        self.assertEqual(listed[1:], ["अंक\t2\tnasal_letter\tअङ्क"])
        self.assertNotIn("घर", asked[1])


class WordInfoTest(unittest.TestCase):

    def test_rows_of_the_kotlin_command_are_parsed(self):
        rows = cr.parse_word_info([HEADER, "घरमा\t1\tmorphology\t\t0\t\tघर\tमा\t1\t1\n"])

        self.assertEqual(rows["घरमा"],
                         cr.WordRow(True, "morphology", "", 0, "", "घर", "मा", True, True))

    def test_an_unexpected_header_or_row_is_an_error(self):
        with self.assertRaises(ValueError):
            cr.parse_word_info(["word\tknown"])
        with self.assertRaises(ValueError):
            cr.parse_word_info([HEADER, "घर\t1"])


if __name__ == "__main__":
    unittest.main()
