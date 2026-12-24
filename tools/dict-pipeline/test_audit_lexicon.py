#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Tests for the Nepali lexicon audit.

Run via:
    python3 -m unittest tools/dict-pipeline/test_audit_lexicon.py
"""

from __future__ import annotations

import contextlib
import io
import sys
import tempfile
import unittest
from pathlib import Path

PIPELINE_DIR = Path(__file__).resolve().parent
REPO_ROOT = PIPELINE_DIR.parent.parent

if str(PIPELINE_DIR) not in sys.path:
    sys.path.insert(0, str(PIPELINE_DIR))

import audit_lexicon as al  # noqa: E402


class VariantKeyTest(unittest.TestCase):
    def test_cosmetic_joiner_is_a_variant(self) -> None:
        self.assertEqual(al.variant_key("अश्लील"), al.variant_key("अश्\u200cलील"))
        self.assertEqual(al.variant_types("अश्लील", "अश्\u200cलील"), ["zwj_zwnj"])

    def test_eyelash_joiner_is_not_a_variant(self) -> None:
        self.assertNotEqual(al.variant_key("गर्यो"), al.variant_key("गर्\u200dयो"))

    def test_precomposed_and_decomposed_nukta(self) -> None:
        self.assertEqual(al.variant_key("\u095c"), al.variant_key("\u0921\u093c"))
        self.assertEqual(al.variant_types("\u095c", "\u0921\u093c"), ["nfc_nfd_or_precomposed_nukta"])

    def test_lookalike_vowels(self) -> None:
        self.assertEqual(al.variant_key("अाज"), al.variant_key("आज"))
        self.assertEqual(al.variant_key("का\u0947"), al.variant_key("को"))
        self.assertIn("lookalike_vowel_sequence", al.variant_types("का\u0947", "को"))

    def test_mark_order(self) -> None:
        self.assertEqual(al.variant_key("क\u0902\u093e"), al.variant_key("क\u093e\u0902"))
        self.assertIn("mark_order_or_doubled_mark", al.variant_types("क\u0902\u093e", "क\u093e\u0902"))


class MalformedTest(unittest.TestCase):
    def assert_reason(self, word: str, reason: str) -> None:
        self.assertIn(reason, al.malformed_reasons(word), repr(word))

    def test_structural_faults(self) -> None:
        self.assert_reason("\u093eउनु", "leading_combining_mark")
        self.assert_reason("\u094dक", "leading_combining_mark")
        self.assert_reason("अ\u093f", "vowel_sign_after_independent_vowel")
        self.assert_reason("का\u093f", "vowel_sign_after_vowel_sign")
        self.assert_reason("क\u094d\u094dक", "doubled_virama")
        self.assert_reason("का\u094d", "virama_after_vowel_sign")
        self.assert_reason("क\u0902\u0902", "doubled_nasal_or_visarga")
        self.assert_reason("क्", "lone_consonant_with_virama")
        self.assert_reason("घर१", "digit")
        self.assert_reason("वि.सं.", "punctuation")
        self.assert_reason("घरa", "non_devanagari")
        self.assert_reason("घर\u200d", "joiner_at_word_edge")
        self.assert_reason("घ\u200dर", "joiner_without_virama")

    def test_ordinary_words_pass(self) -> None:
        for word in ("नेपाल", "क्षेत्र", "गर्\u200dयो", "आँखा", "दुःख", "इ-मतदान", "ॐ", "गर्", "अ\u094d"):
            self.assertEqual(al.malformed_reasons(word), [], repr(word))


class ForeignIndicatorTest(unittest.TestCase):
    def test_indicators(self) -> None:
        self.assertIn("hindi_function_word", al.foreign_indicators("नहीं"))
        self.assertIn("hindi_plural_ending", al.foreign_indicators("लोगों"))
        self.assertIn("visarga_final_sanskrit_form", al.foreign_indicators("अन्ततः"))
        self.assertIn("nukta_letter", al.foreign_indicators("झाड़ु"))

    def test_nepali_words_are_not_flagged(self) -> None:
        for word in ("दायाँ", "चिनियाँ", "नेगी", "पाँचौँ", "घरहरू", "था"):
            self.assertEqual(al.foreign_indicators(word), [], word)

    def test_m_stem_imperative_is_not_sanskrit(self) -> None:
        self.assertEqual(al.foreign_indicators("थाम्", {"थाम्नु"}), [])
        self.assertIn("m_virama_final_sanskrit_form", al.foreign_indicators("पत्रम्", {"थाम्नु"}))


class VerbAndRedundancyTest(unittest.TestCase):
    def test_consonant_stem_forms(self) -> None:
        forms = al.verb_forms("गर्नु")
        for form in ("गर्छु", "गर्छन्", "गर्ने", "गरेको", "गरेर", "गर्\u200dयो", "गर्नेछ", "गर्नुपर्छ",
                     "गर्दैन", "गरिन्छ", "गरौँ"):
            self.assertIn(form, forms)

    def test_vowel_stem_forms(self) -> None:
        for form in ("खान्छ", "खाँदै", "खाएको", "खायो", "खाइन्छ"):
            self.assertIn(form, al.verb_forms("खानु"))
        self.assertIn("आउँछ", al.verb_forms("आउनु"))
        self.assertIn("गयो", al.verb_forms("जानु"))

    def test_nominal_chain(self) -> None:
        roots = {"घर", "घरहरू"}
        self.assertEqual(al.nominal_analysis("घरहरूको", roots), ("घरहरू", ["को"]))
        self.assertEqual(al.nominal_analysis("घरमा", roots), ("घर", ["मा"]))
        # A one-letter remainder is not a root: आमा is not आ + मा.
        self.assertIsNone(al.nominal_analysis("आमा", {"आ"}))

    def test_redundant_entries(self) -> None:
        words = {"घर", "घरहरू", "घरहरूको", "गर्नु", "गर्छ", "आमा"}
        rows = {r[0]: r for r in al.redundant_entries(words, {"गर्नु"}, {"घर", "गर्नु", "आमा"})}
        self.assertEqual(rows["घरहरूको"][1:4], ("घर", "हरू+को", "nominal"))
        self.assertEqual(rows["गर्छ"][1:4], ("गर्नु", "गर्छ", "verb"))
        self.assertNotIn("आमा", rows)
        self.assertNotIn("घर", rows)


class SpellingDecisionTest(unittest.TestCase):
    INFINITIVES = {"पढ्नु", "गर्नु", "पिउनु", "मल्नु"}

    def check(self, kind: str, a: str, b: str, preferred: str, status: str) -> None:
        for first, second in ((a, b), (b, a)):
            decision = al.decide(kind, first, second, self.INFINITIVES)
            self.assertEqual((decision.preferred, decision.status), (preferred, status), f"{first} {second}")

    def test_skill_lists(self) -> None:
        self.check("hrasva_dirgha_u", "ठूलो", "ठुलो", "", "both_valid")
        self.check("hrasva_dirgha_i", "तिर", "तीर", "", "distinct_words")
        # A written example is weaker evidence than a rule: the neighbour may be another word.
        self.check("ba_va", "वचन", "बचन", "वचन", "conditional")
        self.check("nasal_sign_presence", "कहाँ", "कहा", "", "distinct_words")

    def test_rules(self) -> None:
        self.check("hrasva_dirgha_i", "झुकाइ", "झुकाई", "", "undecided")
        self.check("hrasva_dirgha_i", "पढ़ाइ", "पढ़ाई", "", "undecided")
        self.check("sibilant", "निश्चल", "निस्चल", "निश्चल", "rule")
        self.check("ba_va", "अवलम्बन", "अवलम्वन", "अवलम्बन", "rule")
        self.check("reph_eyelash", "गर्\u200dयो", "गर्यो", "गर्\u200dयो", "rule")
        self.check("nasal_conjunct_or_sign", "सम्भावित", "संभावित", "सम्भावित", "rule")
        self.check("nasal_conjunct_or_sign", "रंक", "रङ्क", "", "both_valid")
        self.check("anusvara_candrabindu", "गर्छौं", "गर्छौँ", "", "both_valid")

    def test_no_over_reach(self) -> None:
        # दृश्य keeps श, बान्ता is not a वान् derivative, विद्यमान is not a मान् derivative.
        self.check("sibilant", "दृश्य", "दृष्य", "", "undecided")
        self.check("ba_va", "बान्ता", "वान्ता", "", "undecided")
        self.check("halanta_final", "विद्यमान", "विद्यमान्", "", "undecided")
        self.check("hrasva_dirgha_i", "मलाइ", "मलाई", "", "distinct_words")

    def test_pairs_keep_their_class(self) -> None:
        pairs = al.spelling_pairs({"दिन", "दीन", "घर", "महान", "महान्"}, set())
        found = {(kind, frozenset((a, b))) for kind, a, b, _ in pairs}
        self.assertEqual(found, {
            ("hrasva_dirgha_i", frozenset(("दिन", "दीन"))),
            ("halanta_final", frozenset(("महान", "महान्"))),
        })


class BoundaryTest(unittest.TestCase):
    def test_glued_words(self) -> None:
        words = {"घर", "गर्", "बिहान", "जाँदै", "गर्न"}
        self.assertEqual(al.glued_word("घरमात्र", words), ("particle_written_joined", "घर मात्र"))
        self.assertEqual(al.glued_word("जाँदैछ", words)[1], "जाँदै छ")
        self.assertEqual(al.glued_word("घरकालागि", words), ("second_postposition_written_joined", "घरका लागि"))
        self.assertIsNone(al.glued_word("गर्नै", words))
        self.assertIsNone(al.glued_word("बिहानै", words))

    def test_split_phrases(self) -> None:
        self.assertEqual(al.split_phrase(["गर्नु", "पर्ने"])[0][0], "obligation_verb_written_apart")
        self.assertEqual(al.split_phrase(["घर", "मा"])[0][0], "case_marker_written_apart")
        self.assertEqual(al.split_phrase(["जाँदै", "छ"]), [])


class ParsingTest(unittest.TestCase):
    def test_kotlin_literals_skip_comments_and_decode_escapes(self) -> None:
        text = '/* "टिप्पणी" */\nval a = "\\u0928\\u0947" // "होइन"\nval b = "घर"\n'
        self.assertEqual(al.kotlin_literals(text), ["ने", "घर"])

    def test_lexicon_blocks(self) -> None:
        blocks = al.kotlin_string_blocks('const val A: String = """\n# x\nगर्~यो 750 garyo\n"""\n')
        entries = al.lexicon_block_entries(blocks["A"], "A")
        self.assertEqual((entries[0].text, entries[0].freq), ("गर्\u200dयो", 750))


class RepositoryAuditTest(unittest.TestCase):
    """One full run over the committed resources, checked for stability and shape."""

    @classmethod
    def setUpClass(cls) -> None:
        cls.first = tempfile.TemporaryDirectory()
        cls.second = tempfile.TemporaryDirectory()
        cls.report = al.run_audit(REPO_ROOT, Path(cls.first.name), sample_size=5)
        al.run_audit(REPO_ROOT, Path(cls.second.name), sample_size=5)

    @classmethod
    def tearDownClass(cls) -> None:
        cls.first.cleanup()
        cls.second.cleanup()

    def test_output_is_deterministic(self) -> None:
        first = sorted(p.relative_to(self.first.name) for p in Path(self.first.name).rglob("*") if p.is_file())
        second = sorted(p.relative_to(self.second.name) for p in Path(self.second.name).rglob("*") if p.is_file())
        self.assertEqual(first, second)
        for relative in first:
            self.assertEqual((Path(self.first.name) / relative).read_bytes(),
                             (Path(self.second.name) / relative).read_bytes(), str(relative))

    def test_report_shape(self) -> None:
        for key in ("schema_version", "sources", "overall", "overlap", "unicode_variants", "spelling_pairs",
                    "foreign_indicators", "redundancy", "frequency", "conflicts", "boundaries", "missing_basics",
                    "samples", "inputs_sha256"):
            self.assertIn(key, self.report)
        for name in ("variant_pairs.tsv", "unicode_variants.tsv", "malformed.tsv", "foreign_indicators.tsv",
                     "redundant_inflections.tsv", "no_evidence.tsv", "conflicts.tsv", "boundaries.tsv",
                     "missing_basics.tsv", "words.tsv", "duplicates.tsv", "audit.json"):
            self.assertTrue((Path(self.first.name) / name).is_file(), name)

    def test_every_tsv_row_matches_its_header(self) -> None:
        for path in Path(self.first.name).glob("*.tsv"):
            lines = path.read_text(encoding="utf-8").split("\n")[:-1]
            width = lines[0].count("\t")
            self.assertTrue(all(line.count("\t") == width for line in lines), path.name)

    def test_counts_are_consistent(self) -> None:
        overall = self.report["overall"]
        self.assertEqual(overall["unique_words_vocabulary_sources"],
                         overall["structurally_valid_words"] + overall["malformed_words"])
        frequency = self.report["frequency"]
        self.assertEqual(frequency["shipped_words"],
                         frequency["with_corpus_count"] + frequency["without_corpus_count"])
        self.assertEqual(sum(frequency["akd_frequency_histogram"].values()), frequency["shipped_words"])
        names = self.report["overlap"]["sources"]
        matrix = self.report["overlap"]["shared_words"]
        for i, name in enumerate(names):
            self.assertEqual(matrix[i][i], self.report["sources"][name]["unique_words"])
            for j in range(len(names)):
                self.assertEqual(matrix[i][j], matrix[j][i])

    def test_output_inside_the_repository_is_refused(self) -> None:
        with contextlib.redirect_stderr(io.StringIO()):
            self.assertEqual(al.main(["--output-dir", str(REPO_ROOT / "build" / "audit")]), 2)


if __name__ == "__main__":
    unittest.main()
