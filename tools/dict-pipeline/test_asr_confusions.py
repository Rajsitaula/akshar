#!/usr/bin/env python3
# Copyright 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Tests of the recogniser confusion counter, on made-up words. No JVM is needed.

Run via:
    python3 -m unittest tools/dict-pipeline/test_asr_confusions.py
"""

from __future__ import annotations

import contextlib
import io
import json
import sys
import tempfile
import unittest
from pathlib import Path

PIPELINE_DIR = Path(__file__).resolve().parent
if str(PIPELINE_DIR) not in sys.path:
    sys.path.insert(0, str(PIPELINE_DIR))

import asr_confusions as ac  # noqa: E402


def diffs(ref: str, hyp: str):
    """The character differences of a single word pair."""
    groups = ac.group_region([ref], [hyp])
    return [(d.category, d.ref, d.hyp) for g in groups for d in g.diffs]


def analyse(ref: str, hyp: str, unknown=()):
    rows = [{"ref_raw": ref, "stages": {"raw": hyp}}]
    utterances = ac.read_utterances(rows, "raw")
    known = {w: w not in unknown for w in ac.lookup_vocabulary(utterances)}
    return ac.analyse(utterances, known)


class ConsonantTest(unittest.TestCase):

    def test_families_are_named_with_their_direction(self):
        cases = {
            ("शहर", "सहर"): ("sibilant", "श", "स"),
            ("विषय", "बिषय"): ("ba_va", "व", "ब"),
            ("गुण", "गुन"): ("na_nna", "ण", "न"),
            ("खाना", "काना"): ("aspiration", "ख", "क"),
            ("टोली", "तोली"): ("dental_retroflex", "ट", "त"),
            ("गति", "कति"): ("voicing", "ग", "क"),
        }
        for (ref, hyp), expected in cases.items():
            self.assertEqual(diffs(ref, hyp), [expected], (ref, hyp))


class SignTest(unittest.TestCase):

    def test_vowel_length_and_vowel_quality(self):
        self.assertEqual(diffs("पानी", "पानि")[0], ("vowel_length", "ी", "ि"))
        self.assertEqual(diffs("ऊन", "उन"), [("vowel_length", "ऊ", "उ")])
        self.assertEqual(diffs("मेरो", "मैरो"), [("vowel_quality", "े", "ै")])
        self.assertEqual(diffs("कान", "कन"), [("a_aa_dropped", "ा", "")])

    def test_nasal_marks_and_the_homorganic_nasal(self):
        self.assertEqual(diffs("गाउँ", "गाउ"), [("nasal_mark_dropped", "ँ", "")])
        self.assertEqual(diffs("अङ्क", "अंक"), [("nasal_spelling", "ङ्", "ं")])
        self.assertEqual(diffs("संघ", "सङ्घ"), [("nasal_spelling", "ं", "ङ्")])

    def test_a_nasal_written_as_the_wrong_letter_or_without_its_halanta(self):
        # न् before a retroflex stop is a spelling of the nasal, not a lost halanta.
        self.assertEqual(diffs("घण्टा", "घन्टा"), [("na_nna", "ण", "न")])
        self.assertEqual(diffs("घन्टा", "घण्टा"), [("na_nna", "न", "ण")])
        self.assertEqual(diffs("कम्प", "कमप"), [("halanta_dropped", "्", "")])
        self.assertEqual(diffs("कमप", "कम्प"), [("halanta_added", "", "्")])

    def test_halanta_and_reph(self):
        self.assertEqual(diffs("खुल्ला", "खुलला"), [("halanta_dropped", "्", "")])
        self.assertEqual(diffs("खुलला", "खुल्ला"), [("halanta_added", "", "्")])
        self.assertEqual(diffs("आर्थिक", "आथिक"), [("reph_dropped", "र्", "")])
        self.assertEqual(diffs("धम", "धर्म"), [("reph_added", "", "र्")])

    def test_endings(self):
        self.assertIn(("suffix_dropped", "ले", ""), diffs("रामले", "राम"))
        self.assertIn(("suffix_added", "", "मा"), diffs("घर", "घरमा"))
        self.assertIn(("final_vowel_changed", "ा", "ो"), diffs("गरेका", "गरेको"))
        self.assertIn(("final_vowel_dropped", "ि", ""), diffs("संस्कृति", "संस्कृत"))


class GroupTest(unittest.TestCase):

    def test_merged_and_split_words(self):
        merged = ac.group_region(["सबै", "जना"], ["सबैजना"])
        split = ac.group_region(["सबैजना"], ["सबै", "जना"])

        self.assertEqual([g.shape for g in merged], ["words_merged_exact"])
        self.assertEqual([g.shape for g in split], ["word_split_exact"])
        self.assertEqual(merged[0].errors, 2)

    def test_a_merge_with_a_sound_confusion_counts_both(self):
        group = ac.group_region(["सबै", "शहर"], ["सबैसहर"])[0]

        self.assertEqual(group.shape, "words_merged")
        self.assertEqual([d.category for d in group.diffs], ["sibilant"])

    def test_unrelated_words_say_nothing_about_sounds(self):
        groups = ac.group_region(["पुस्तकालय"], ["झिमिक्क"])

        self.assertEqual(sum(g.errors for g in groups), 1)
        self.assertEqual([g.shape for g in groups], ["different_word"])
        self.assertEqual(groups[0].diffs, ())


class AnalyseTest(unittest.TestCase):

    def test_counts_shares_and_lexicon_membership(self):
        result = analyse("शहर राम्रो छ", "सहर राम्रो", unknown=("सहर",))

        self.assertEqual((result["word_errors"], result["substitutions"], result["deletions"]),
                         (2, 1, 1))
        self.assertEqual(result["lexicon"]["substitutions"], {"ref_in__hyp_out": 1})
        self.assertEqual(result["lexicon"]["deletions"], {"ref_in": 1})
        sibilant = result["confusions"][0]
        self.assertEqual((sibilant["category"], sibilant["ref"], sibilant["hyp"]),
                         ("sibilant", "श", "स"))
        self.assertEqual(sibilant["share_of_word_errors"], 0.5)
        self.assertEqual(sibilant["sole_difference_groups"], 1)
        self.assertEqual(sibilant["lexicon"], {"ref_in__hyp_out": 1})
        self.assertEqual(result["examples"]["sibilant|श|स"], [["शहर", "सहर"]])

    def test_boundary_errors_are_categories_of_their_own(self):
        result = analyse("सबै जना आए", "सबैजना आए")
        merged = result["categories"][0]

        self.assertEqual(result["word_errors"], 2)
        self.assertEqual((merged["category"], merged["occurrences"], merged["word_errors"]),
                         ("words_merged", 1, 2))
        self.assertEqual(merged["sole_difference_groups"], 1)
        self.assertEqual(result["confusions"], [])

    def test_the_data_file_holds_no_words(self):
        result = analyse("शहर", "सहर")
        document = ac.data_document({"file": "x"}, {"raw": result})
        written = json.dumps(document, ensure_ascii=False)

        self.assertNotIn("शहर", written)
        self.assertNotIn("examples", written)
        self.assertIn("FLEURS dev", document["note"])

    def test_the_compact_data_file_is_the_same_json_with_one_row_per_line(self):
        document = ac.data_document({"file": "x"}, {"raw": analyse("शहर पानी", "सहर पानि")})
        written = ac.compact_json(document)

        self.assertEqual(json.loads(written), document)
        rows = [line for line in written.splitlines() if '"category":"sibilant","ref":"श"' in line]
        self.assertEqual(len(rows), 1)
        self.assertTrue(rows[0].strip().startswith('{"category"') and rows[0].rstrip(",").endswith("}"))

    def test_latin_words_and_digits_are_not_judged_by_the_lexicon(self):
        result = analyse("WiFi चल्छ", "वाइफाई चल्छ")

        self.assertEqual(result["lexicon"]["substitutions"], {"ref_not_checkable__hyp_in": 1})

    def test_a_test_split_is_refused(self):
        with tempfile.TemporaryDirectory() as folder:
            path = Path(folder, "hyp.jsonl")
            path.write_text(json.dumps({"split": "test", "ref_raw": "घर", "stages": {}}) + "\n",
                            encoding="utf-8")
            errors = io.StringIO()
            with self.assertRaises(SystemExit), contextlib.redirect_stderr(errors):
                ac.main([str(path), "--classpath", "unused"])
            self.assertIn("held out", errors.getvalue())


if __name__ == "__main__":
    unittest.main()
