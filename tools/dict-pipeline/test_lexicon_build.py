#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Unit tests of the Nepali lexicon build: repairs, grammar, tiers, weights, counting.

Every text here was written for these tests. Nothing is taken from a benchmark file.

Run via:
    python3 -B -m unittest tools/dict-pipeline/test_lexicon_build.py
(``test_pipeline.py`` imports these cases, so the usual command runs them too.)
"""

from __future__ import annotations

import gzip
import hashlib
import json
import re
import shutil
import sys
import tempfile
import types
import unittest
from pathlib import Path
from typing import Dict, FrozenSet, List, Tuple

PIPELINE_DIR = Path(__file__).resolve().parent
if str(PIPELINE_DIR) not in sys.path:
    sys.path.insert(0, str(PIPELINE_DIR))

import akd_compiler as akd  # noqa: E402
import build_dictionaries as bd  # noqa: E402
import corpus_counts as cc  # noqa: E402
import engine_forms  # noqa: E402
import morphology  # noqa: E402
import nepali_lexicon as lexicon  # noqa: E402
import number_context  # noqa: E402
import orthography_repairs as repairs  # noqa: E402
import pack_manifests  # noqa: E402
import prepare_name_lists as names  # noqa: E402
import prepare_open_corpora as prep  # noqa: E402
import tiers  # noqa: E402
import vocabulary_admission as admission  # noqa: E402
import weighting  # noqa: E402

ZWJ = "\u200d"
ZWNJ = "\u200c"
EYELASH_GARYO = "गर्" + ZWJ + "यो"


class OrthographyRepairTest(unittest.TestCase):
    def test_lexicon_form_is_the_engine_normal_form(self) -> None:
        samples = [
            "\ufeffनेपाल ", "अाज", "एेन", "दु:ख", ZWNJ + "घर" + ZWJ, "गर्" + ZWJ + "यो", "छुट्" + ZWNJ + "टी",
            "सँग", "कार्य", "हिंँसा",
        ]
        for raw in samples:
            expected = akd.normalize_devanagari(bd.normalize_nepali_word(raw))
            self.assertEqual(repairs.lexicon_form(raw), expected, repr(raw))
        self.assertEqual(repairs.lexicon_form("अाज"), "आज")
        self.assertEqual(repairs.lexicon_form("दु:ख"), "दुःख")

    def test_validity_check_agrees_with_the_build(self) -> None:
        samples = [
            "नेपाल", "गर्" + ZWJ + "यो", "", "ा", "्क", "क्", "क़", "abc", "क१", "क।", ZWJ + "क", "क" + ZWJ, "काा",
            "अँ", "ँ", "कं", "क्ष", "श्री", "इ-शासन",
        ]
        for word in samples:
            self.assertEqual(repairs.is_valid_devanagari_word(word), bd.is_valid_devanagari_word(word), repr(word))

    def plan(self, words, verb_forms=(), verb_stems=(), counts=None):
        counts = counts or {}
        return repairs.plan_repairs(
            words, lambda w: w in verb_forms, lambda s: s in verb_stems, lambda w: counts.get(w, 0)
        )

    def test_eyelash_is_written_in_verb_forms_only(self) -> None:
        words = {"गर्यो", "पर्यौ", "थर्यो", "कार्य", "सूर्य", "पुर्याउनु", "आर्य"}
        plan = {r.input: r for r in self.plan(words, verb_forms={"गर्यो", "पुर्याउनु"}, verb_stems={"पर्"})}
        self.assertEqual(plan["गर्यो"].preferred, EYELASH_GARYO)
        self.assertEqual((plan["गर्यो"].kind, plan["गर्यो"].certain), ("eyelash", True))
        self.assertEqual(plan["पुर्याउनु"].preferred, "पुर्" + ZWJ + "याउनु")
        self.assertEqual(plan["पर्यौ"].rule, "past-of-verb-stem-in-ra")
        self.assertTrue(plan["पर्यौ"].certain)
        # A past ending after an unknown stem is only listed.
        self.assertFalse(plan["थर्यो"].certain)
        for noun in ("कार्य", "सूर्य", "आर्य"):
            self.assertNotIn(noun, plan)

    def test_eyelash_replaces_a_non_joiner_between_ra_and_ya(self) -> None:
        word = "गर्" + ZWNJ + "यो"
        plan = self.plan({word}, verb_forms={word})
        self.assertEqual(plan[0].preferred, EYELASH_GARYO)

    def test_conjunct_order_is_repaired_only_with_an_attested_target(self) -> None:
        wrong, right = "ट्य्राक", "ट्र्याक"
        self.assertTrue(repairs.has_wrong_conjunct_order(wrong))
        self.assertFalse(repairs.has_wrong_conjunct_order(right))
        self.assertEqual(repairs.with_conjunct_order_fixed(wrong), right)
        certain = {r.input: r for r in self.plan({wrong, right})}
        self.assertEqual((certain[wrong].preferred, certain[wrong].kind, certain[wrong].certain), (right, "conjunct-order", True))
        from_corpus = self.plan({wrong}, counts={right: 4})
        self.assertTrue(from_corpus[0].certain)
        unknown = self.plan({wrong})
        self.assertFalse(unknown[0].certain)

    def test_joiners_are_merged_by_rule_or_evidence_and_never_stripped_wholesale(self) -> None:
        misplaced = "श्री" + ZWJ + "मान"
        twin_a, twin_b = "छुट्" + ZWNJ + "टी", "छुट्टी"
        weak_a, weak_b = "अड्" + ZWJ + "डा", "अड्डा"
        alone = "हर्" + ZWNJ + "ष"
        words = {misplaced, twin_a, twin_b, weak_a, weak_b, alone}
        plan = {r.input: r for r in self.plan(words, counts={twin_b: 30, twin_a: 2, weak_b: 2, weak_a: 1})}
        self.assertEqual((plan[misplaced].preferred, plan[misplaced].certain), ("श्रीमान", True))
        self.assertEqual((plan[twin_a].preferred, plan[twin_a].rule, plan[twin_a].certain), (twin_b, "joiner-twin-corpus-evidence", True))
        # Too little evidence: listed, nothing changes.
        self.assertEqual((plan[weak_a].rule, plan[weak_a].certain), ("joiner-twin-undecided", False))
        # A joiner after a halanta without a twin is part of the spelling.
        self.assertNotIn(alone, plan)
        self.assertEqual(set(repairs.resolve_chains(list(plan.values()))), {misplaced, twin_a})

    def test_chains_end_at_the_last_spelling(self) -> None:
        chain = [
            repairs.Repair("a", "b", "joiner", "r1", True),
            repairs.Repair("b", "c", "eyelash", "r2", True),
            repairs.Repair("x", "y", "joiner", "r3", False),
        ]
        resolved = repairs.resolve_chains(chain)
        self.assertEqual(resolved["a"].preferred, "c")
        self.assertEqual(resolved["b"].preferred, "c")
        self.assertNotIn("x", resolved)

    def test_alias_table_round_trip_and_contract_checks(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "aliases.tsv"
            rows = [("गर्यो", EYELASH_GARYO, "eyelash"), ("घरहरु", "घरहरू", "misspelling"), ("गर्यो", EYELASH_GARYO, "eyelash")]
            self.assertEqual(repairs.write_alias_table(path, rows), 2)
            self.assertEqual(path.read_text(encoding="utf-8").splitlines()[0], "# akshar-aliases-v1")
            self.assertEqual(repairs.read_alias_table(path), sorted(set(rows)))
            with self.assertRaises(ValueError):
                repairs.write_alias_table(path, [("क", "ख", "guess")])
            with self.assertRaises(ValueError):
                repairs.write_alias_table(path, [("क", "ख", "joiner"), ("क", "ग", "joiner")])
            path.write_text("word\tother\n", encoding="utf-8")
            with self.assertRaises(ValueError):
                repairs.read_alias_table(path)


def small_grammar() -> morphology.AffixGrammar:
    dic = ["9", "यो/13", "को/13", "ऊ/13", "घर/15,18", "पढ्/1", "छो/1", "भन/15"]
    rules = {
        "13": [("", "बाट", "."), ("", "लाई", "."), ("", "सँग", "."), ("", "सँगै", ".")],
        "15": [("", "मा", "."), ("", "को", "."), ("", "इछस्", ".")],
        "18": [("", "हरू", ".")],
        "1": [("", "नु", "."), ("्", "िछस्", "."), ("", "इछस्", "[ोा]")],
    }
    grammar, stats = morphology.load_affix_grammar(dic, rules, repairs.lexicon_form, repairs.is_valid_devanagari_word)
    assert stats == {"raw_dic_entries": 7, "rejected_dic_entries": 0}
    return grammar


class MorphologyTest(unittest.TestCase):
    def test_case_marker_goes_on_the_oblique_stem(self) -> None:
        g = small_grammar()
        forms = {x.form: x for x in g.expand("यो")}
        self.assertIn("यसबाट", forms)
        self.assertIn("यसलाई", forms)
        self.assertNotIn("योबाट", forms)
        self.assertNotIn("योलाई", forms)
        self.assertEqual((forms["यसबाट"].correction, forms["यसबाट"].replaced), ("pronoun-oblique", "योबाट"))
        who = {x.form for x in g.expand("को")}
        self.assertIn("कसलाई", who)
        self.assertNotIn("कोलाई", who)

    def test_comitative_endings_keep_both_stems(self) -> None:
        g = small_grammar()
        for root, oblique in (("यो", "यस"), ("को", "कस"), ("ऊ", "उस")):
            forms = {x.form: x for x in g.expand(root)}
            for ending in ("सँग", "सँगै"):
                self.assertIn(oblique + ending, forms)
                self.assertIn(root + ending, forms)
                # Neither is recorded as the fault of the other.
                self.assertEqual(forms[oblique + ending].replaced, "")
                self.assertEqual(forms[root + ending].correction, "")

    def test_unknown_past_second_person(self) -> None:
        g = small_grammar()
        forms = {x.form: x for x in g.expand("पढ्")}
        self.assertIn("पढेछस्", forms)
        self.assertIn("पढिछेस्", forms)
        self.assertNotIn("पढिछस्", forms)
        self.assertEqual(forms["पढेछस्"].replaced, "पढिछस्")
        vowel_stem = {x.form for x in g.expand("छो")}
        self.assertEqual(vowel_stem & {"छोएछस्", "छोइछेस्", "छोइछस्"}, {"छोएछस्", "छोइछेस्"})
        # The same letters after a noun flag are not a verb ending and stay as the file gives them.
        self.assertIn("भनइछस्", {x.form for x in g.expand("भन")})

    def test_analysis_finds_the_root_of_corrected_and_plain_forms(self) -> None:
        g = small_grammar()
        self.assertEqual({(a.root, a.flag) for a in g.analyse("यसबाट")}, {("यो", "13")})
        self.assertEqual({(a.root, a.flag) for a in g.analyse("पढेछस्")}, {("पढ्", "1")})
        self.assertEqual({(a.root, a.flag) for a in g.analyse("घरहरू")}, {("घर", "18")})
        self.assertEqual(g.analyse("योबाट"), [])
        self.assertEqual(g.analyse("किताबमा"), [])
        self.assertTrue(g.is_verb_root("पढ्"))
        self.assertFalse(g.is_verb_root("घर"))

    def test_nominal_split_and_glued_auxiliary(self) -> None:
        self.assertEqual(morphology.split_nominal("घरहरूमा"), ("घर", "हरूमा"))
        self.assertEqual(morphology.split_nominal("किताबबाट"), ("किताब", "बाट"))
        self.assertIsNone(morphology.split_nominal("मा"))
        self.assertIsNone(morphology.split_nominal("नेपाल"))
        self.assertEqual(morphology.split_glued_auxiliary("पढ्दैछ"), ("पढ्दै", "छ"))
        self.assertEqual(morphology.split_glued_auxiliary("जाँदैथियो"), ("जाँदै", "थियो"))
        self.assertEqual(morphology.split_glued_auxiliary("लेख्दैछौँ"), ("लेख्दै", "छौँ"))
        for whole in ("पढ्छ", "दैछ", "गर्दै", "बाछ", "पढेको"):
            self.assertIsNone(morphology.split_glued_auxiliary(whole), whole)
        self.assertIn("हरू", morphology.BOUND_MARKERS)
        self.assertIn("लाई", morphology.BOUND_MARKERS)


class TierRuleTest(unittest.TestCase):
    def facts(self, **kw) -> tiers.WordFacts:
        kw.setdefault("word", "शब्द")
        kw.setdefault("sources", frozenset({"mpp-root"}))
        return tiers.WordFacts(**kw)

    def test_rule_order(self) -> None:
        t = tiers.assign_tier
        self.assertEqual(t(self.facts(is_misspelling=True, is_bound_marker=True, count=90, groups=3))[0], tiers.TIER_MISSPELLING)
        self.assertEqual(t(self.facts(is_bound_marker=True, count=900, groups=4))[0], tiers.TIER_BOUND_MARKER)
        self.assertEqual(t(self.facts(is_bare_stem=True))[0], tiers.TIER_FRAGMENT)
        self.assertEqual(t(self.facts(sources=frozenset({"corpus-admitted"}), stray_halanta_base="विकास"))[0], tiers.TIER_FRAGMENT)
        self.assertEqual(
            t(self.facts(glued_auxiliary=("गर्दै", "छ"), count=500, groups=4)),
            (tiers.TIER_UNVERIFIED, "participle-and-auxiliary-written-as-one"),
        )
        self.assertEqual(t(self.facts(sources=frozenset({"corpus-admitted"}), glued_parts=("घर", "बार")))[0], tiers.TIER_UNVERIFIED)
        self.assertEqual(t(self.facts(sources=frozenset({"names-pack"}), strong_name=True))[0], tiers.TIER_PROPER_NOUN)
        self.assertEqual(t(self.facts(sources=frozenset({"mpp-form"}), analysis_root="घर"))[0], tiers.TIER_INFLECTED)
        self.assertEqual(
            t(self.facts(sources=frozenset({"corpus-admitted"}), thin_admission=True, count=7, groups=2))[0], tiers.TIER_UNVERIFIED
        )
        self.assertEqual(t(self.facts(sources=frozenset({"mpp-form"})))[0], tiers.TIER_UNVERIFIED)
        self.assertEqual(t(self.facts(count=5, groups=2))[0], tiers.TIER_COMMON)
        self.assertEqual(t(self.facts(count=40, groups=1)), (tiers.TIER_RARE, "lexeme-with-little-evidence"))
        self.assertEqual(t(self.facts()), (tiers.TIER_RARE, "lexeme-without-corpus-evidence"))

    def test_an_attested_word_is_never_a_fragment(self) -> None:
        # A real word that has the shape of a stem (पनि, पछि) is kept when the corpora show it.
        self.assertEqual(tiers.assign_tier(self.facts(is_bare_stem=True, count=5, groups=1))[0], tiers.TIER_RARE)
        self.assertEqual(tiers.assign_tier(self.facts(is_bare_stem=True, count=2, groups=2))[0], tiers.TIER_RARE)
        self.assertEqual(tiers.assign_tier(self.facts(is_bare_stem=True, count=900, groups=3))[0], tiers.TIER_COMMON)
        self.assertEqual(tiers.assign_tier(self.facts(is_bare_stem=True, count=4, groups=1))[0], tiers.TIER_FRAGMENT)

    def test_a_dictionary_lexeme_that_is_also_a_name_stays_a_lexeme(self) -> None:
        self.assertEqual(tiers.assign_tier(self.facts(strong_name=True, count=0))[0], tiers.TIER_RARE)

    def test_flags_byte_follows_the_contract(self) -> None:
        for tier in (tiers.TIER_UNVERIFIED, tiers.TIER_FRAGMENT, tiers.TIER_MISSPELLING):
            flags = tiers.pack_flags(tier, 0, 500)
            self.assertTrue(flags & tiers.FLAG_EXTENDED)
            self.assertEqual(tiers.tier_of(flags), tier)
            self.assertIsNone(tiers.check_flags(flags))
            self.assertIsNotNone(tiers.check_flags(flags & ~tiers.FLAG_EXTENDED))
        self.assertTrue(tiers.pack_flags(tiers.TIER_RARE, 0, 0) & tiers.FLAG_EXTENDED)
        self.assertFalse(tiers.pack_flags(tiers.TIER_RARE, tiers.FLAG_EXTENDED, 1) & tiers.FLAG_EXTENDED)
        self.assertFalse(tiers.pack_flags(tiers.TIER_COMMON, 0, 0) & tiers.FLAG_EXTENDED)
        self.assertFalse(tiers.pack_flags(tiers.TIER_INFLECTED, 0, 0) & tiers.FLAG_EXTENDED)
        flags = tiers.pack_flags(tiers.TIER_COMMON, tiers.FLAG_OFFENSIVE | tiers.FLAG_SECONDARY_VARIANT | tiers.FLAG_COMPOUND, 9)
        self.assertEqual(flags, (1 << 4) | 1 | 2 | 8)
        self.assertEqual(tiers.tier_name(flags), "COMMON")
        self.assertIsNotNone(tiers.check_flags(0x100))
        self.assertIsNotNone(tiers.check_flags(0xF0))
        self.assertEqual(sorted(tiers.TIER_NAMES), list(range(10)))


def corpus(cid: str, part: str, counts: Dict[str, int], tokens: int = 1000, **kw) -> weighting.Corpus:
    table = {w: (c, max(1, c // 2)) for w, c in counts.items()}
    return weighting.Corpus(cid, part, table, tokens, kw.pop("lidstone", 0.5), kw.pop("vocabulary", 200.0), **kw)


class WeightingTest(unittest.TestCase):
    def model(self, *corpora: weighting.Corpus, shape: float = 1.0) -> weighting.WeightModel:
        return weighting.WeightModel(weighting.Evidence(list(corpora)), shape=shape)

    def test_scale_ends_and_order_by_count(self) -> None:
        a = corpus("a", "news", {"क": 60, "ख": 12, "ग": 3, "घ": 1})
        b = corpus("b", "general", {"क": 50, "ख": 10, "ग": 2})
        m = self.model(a, b)
        self.assertEqual(m.weight("क"), 1000)
        self.assertEqual(m.top_word, "क")
        self.assertEqual(m.weight("देखिएन"), 1)
        self.assertEqual(m.weight_of(0.0), 1)
        weights = [m.weight(w) for w in ("क", "ख", "ग", "घ", "देखिएन")]
        self.assertEqual(weights, sorted(weights, reverse=True))
        self.assertEqual(len(set(weights)), 5)

    def test_dispersion_is_rewarded(self) -> None:
        a = corpus("a", "news", {"शीर्ष": 100, "फैलिएको": 10, "एकतिर": 20})
        b = corpus("b", "general", {"शीर्ष": 100, "फैलिएको": 10})
        m = self.model(a, b)
        # The same twenty occurrences: spread over both registers against all in one.
        self.assertGreater(m.weight("फैलिएको"), m.weight("एकतिर"))
        self.assertGreater(m.dispersed_probability("फैलिएको", None), m.dispersed_probability("एकतिर", None))

    def test_one_part_leaves_the_pooled_value(self) -> None:
        a = corpus("a", "news", {"क": 30, "ख": 5})
        ev = weighting.Evidence([a])
        self.assertIsNone(weighting.fit_shape(ev))
        m = weighting.WeightModel(ev)
        self.assertAlmostEqual(m.dispersed_probability("ख", None), m.pooled("ख", None)[0])

    def test_shape_is_fitted_when_there_are_two_parts(self) -> None:
        a = corpus("a", "news", {f"श{i}": 40 + i for i in range(30)}, tokens=5000)
        b = corpus("b", "general", {f"श{i}": 20 + 3 * (i % 7) for i in range(30)}, tokens=4000)
        shape = weighting.fit_shape(weighting.Evidence([a, b]))
        self.assertIsNotNone(shape)
        self.assertTrue(0.01 <= shape <= 1000.0)
        self.assertEqual(shape, weighting.fit_shape(weighting.Evidence([a, b])))

    def test_a_misspelling_gives_its_counts_to_the_correct_form(self) -> None:
        a = corpus("a", "news", {"शीर्ष": 100, "घरहरू": 4, "घरहरु": 30})
        b = corpus("b", "general", {"शीर्ष": 90, "घरहरू": 3})
        ev = weighting.Evidence([a, b])
        before = weighting.WeightModel(ev, shape=1.0).weight("घरहरू")
        ev.set_aliases({"घरहरु": "घरहरू"})
        after = weighting.WeightModel(ev, shape=1.0)
        self.assertEqual(ev.total("घरहरू"), 37)
        self.assertEqual(ev.exact_total("घरहरू"), 7)
        self.assertGreater(after.weight("घरहरू"), before)

    def test_a_cut_down_table_does_not_count_against_words_it_cannot_show(self) -> None:
        a = corpus("a", "news", {"शीर्ष": 50, "सूचीमा": 4, "बाहिरको": 4})
        listed = {"शीर्ष", "सूचीमा", "नदेखिएको"}
        old = corpus("old", "news", {"शीर्ष": 600, "सूचीमा": 2}, tokens=10000, observable=lambda w: w in listed)
        m = self.model(a, old)
        alone = self.model(a)
        self.assertTrue(old.can_observe("नदेखिएको"))
        self.assertFalse(old.can_observe("बाहिरको"))
        # Outside the list: the older table is silent, the value is that of the other corpus alone.
        self.assertAlmostEqual(m.pooled("बाहिरको", None)[0], alone.pooled("बाहिरको", None)[0])
        # Inside the list a small count in the big table lowers the pooled rate.
        self.assertLess(m.pooled("सूचीमा", None)[0], alone.pooled("सूचीमा", None)[0])
        # No evidence is never worth more than some evidence.
        for word in ("सूचीमा", "बाहिरको"):
            self.assertGreater(m.dispersed_probability(word, None), m.dispersed_probability("कतै-छैन", None))
        self.assertEqual(m.weight("नदेखिएको"), 1)

    def test_paradigm_estimate_lifts_an_unseen_form_but_stays_below_seen_forms(self) -> None:
        a = corpus("a", "news", {"शीर्ष": 30000, "घरमा": 400, "कामको": 150, "काममा": 60, "एकपटक": 1}, tokens=500000, vocabulary=20000.0)
        b = corpus("b", "general", {"शीर्ष": 20000, "घरमा": 300, "कामको": 50, "काममा": 40}, tokens=200000, vocabulary=9000.0)
        m = self.model(a, b)
        p = lambda w: m.dispersed_probability(w, None)  # noqa: E731
        prior = weighting.MorphologyPrior()
        prior.add_family("घर", [("घरमा", "15:मा", 700.0, p("घरमा")), ("घरको", "15:को", 0.0, 0.0)])
        prior.add_family("काम", [("कामको", "15:को", 200.0, p("कामको")), ("काममा", "15:मा", 100.0, p("काममा"))])
        self.assertAlmostEqual(prior.share("15:को"), 200.5 / 1001.0)
        self.assertIsNone(prior.estimate("किताब", "15:को"))
        estimate = prior.estimate("घर", "15:को")
        self.assertIsNotNone(estimate)
        self.assertLess(estimate, m.dispersed_probability("घरमा", None))
        lifted = m.weight("घरको", estimate)
        self.assertGreater(lifted, 1)
        self.assertLess(lifted, m.weight("घरमा"))
        # However large the estimate, the form stays at or below one seen occurrence.
        self.assertLessEqual(m.pooled("घरको", 0.9)[0], m.one_occurrence_cap)
        self.assertLessEqual(m.weight("घरको", 0.9), m.weight("घरमा"))

    def test_mixture_of_groups(self) -> None:
        base = self.model(corpus("a", "news", {"क": 60, "ख": 6}), corpus("b", "general", {"क": 50, "ग": 9}))
        pack = self.model(corpus("w", "encyclopedic", {"क": 40, "ख": 30, "घ": 12}))
        single = weighting.MixtureModel({"base": base})
        for word in ("क", "ख", "ग", "नभएको"):
            self.assertEqual(single.weight(word), base.weight(word))
        mix = weighting.MixtureModel({"base": base, "open-sa": pack}, {"base": 3.0, "open-sa": 1.0})
        self.assertEqual(mix.shares, {"base": 0.75, "open-sa": 0.25})
        self.assertAlmostEqual(
            mix.probability("ख"),
            0.75 * base.dispersed_probability("ख", None) + 0.25 * pack.dispersed_probability("ख", None),
        )
        self.assertEqual(mix.weight("नभएको"), 1)
        self.assertEqual(mix.weight(mix.top_word), 1000)
        # A word only the pack shows gains weight from the pack and keeps the base floor.
        self.assertGreater(mix.weight("घ"), 1)
        with self.assertRaises(ValueError):
            weighting.MixtureModel({})

    def test_mixture_shares_follow_the_development_text(self) -> None:
        base = self.model(corpus("a", "news", {"समाचार": 80, "सरकार": 60, "र": 100}))
        pack = self.model(corpus("w", "encyclopedic", {"इतिहास": 80, "जन्म": 60, "र": 100}))
        models = {"base": base, "open-sa": pack}
        like_base = weighting.fit_mixture(models, {"dev": {"समाचार": 30, "सरकार": 20, "र": 25}})
        like_pack = weighting.fit_mixture(models, {"dev": {"इतिहास": 30, "जन्म": 20, "र": 25}})
        self.assertGreater(like_base["base"], 0.9)
        self.assertGreater(like_pack["open-sa"], 0.9)
        self.assertAlmostEqual(sum(like_base.values()), 1.0, places=5)
        # Each development corpus has the same say, whatever its size.
        both = weighting.fit_mixture(models, {"n": {"समाचार": 3, "सरकार": 2}, "w": {"इतिहास": 3000, "जन्म": 2000}})
        self.assertAlmostEqual(both["base"], 0.5, places=2)
        self.assertEqual(weighting.fit_mixture({"base": base}, {"dev": {"र": 1}}), {"base": 1.0})
        self.assertEqual(weighting.fit_mixture(models, {}), {"base": 0.5, "open-sa": 0.5})

    def test_size_of_a_filtered_table_is_estimated_from_shared_words(self) -> None:
        reference = corpus("ref", "news", {"र": 50, "छ": 25, "दुर्लभ": 3}, tokens=1000)
        size, used = weighting.estimate_legacy_size({"र": (500, 0), "छ": (250, 0), "दुर्लभ": (900, 0)}, reference)
        self.assertEqual(used, 2)
        self.assertAlmostEqual(size, 750 / 0.075)
        size, used = weighting.estimate_legacy_size({"अर्कै": (40, 0)}, reference)
        self.assertEqual((size, used), (40.0, 0))

    def test_file_scale_keeps_the_weight_within_two_steps(self) -> None:
        previous = 0
        for weight in range(1, 1001):
            stored = weighting.quantize_to_tsv(weight)
            self.assertTrue(1 <= stored <= 255)
            self.assertGreaterEqual(stored, previous)
            previous = stored
            self.assertLessEqual(abs(akd.scale_tsv_frequency(stored, 255) - weight), 3)
        self.assertEqual(weighting.quantize_to_tsv(1), 1)
        self.assertEqual(akd.scale_tsv_frequency(weighting.quantize_to_tsv(1000), 255), 1000)

    def test_older_table_reader(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "old.tsv.gz"
            with gzip.open(path, "wt", encoding="utf-8") as f:
                f.write("# word\tcount\nघर\t7\nअाज\t3\nआज\t2\nखराब\tx\n")
            self.assertEqual(weighting.read_legacy_counts(path), {"घर": (7, 0), "आज": (5, 0)})


class CorpusCountsTest(unittest.TestCase):
    def test_tokens_are_counted_in_lexicon_form(self) -> None:
        normal = cc.TokenNormalizer()
        self.assertEqual(normal("अाज"), "आज")
        self.assertEqual(normal("<num>"), "")
        self.assertEqual(normal("hello"), "")
        self.assertEqual(normal("घर।"), "")
        documents = [["घर मा अाज <num> छ\n", "घर राम्रो छ\n"], ["आज घर\n"]]
        counted = cc.count_documents(documents, normal)
        self.assertEqual(counted.counts, {"घर": 3, "मा": 1, "आज": 2, "छ": 2, "राम्रो": 1})
        self.assertEqual(counted.docs["घर"], 2)
        self.assertEqual(counted.docs["छ"], 1)
        self.assertEqual((counted.documents, counted.sentences, counted.tokens, counted.word_tokens), (2, 3, 10, 9))
        with tempfile.TemporaryDirectory() as tmp:
            on_disk = cc.count_documents_on_disk(documents, normal, Path(tmp))
            self.assertEqual((on_disk.counts, on_disk.docs, on_disk.word_tokens), (counted.counts, counted.docs, 9))
            self.assertEqual(list(Path(tmp).iterdir()), [])

    def test_unseen_types_and_smoothing_constant(self) -> None:
        self.assertEqual(cc.chao1_unseen_types(10, 5), 10.0)
        self.assertEqual(cc.chao1_unseen_types(3, 0), 3.0)
        self.assertEqual(cc.chao1_unseen_types(0, 4), 0.0)
        many_rare = {1: 900, 2: 200, 3: 80, 10: 20, 100: 3}
        k = cc.fit_lidstone(many_rare, 1203 + cc.chao1_unseen_types(900, 200))
        self.assertTrue(1e-6 < k < 10.0)
        self.assertEqual(k, cc.fit_lidstone(many_rare, 1203 + cc.chao1_unseen_types(900, 200)))
        # Leave-one-out likelihood is highest near the fitted constant.
        vocabulary = 1203 + cc.chao1_unseen_types(900, 200)
        total = sum(r * n for r, n in many_rare.items())

        def score(value: float) -> float:
            import math

            return sum(n * r * (math.log(r - 1 + value) - math.log(total - 1 + value * vocabulary)) for r, n in many_rare.items())

        self.assertGreater(score(k), score(k * 3))
        self.assertGreater(score(k), score(k / 3))
        self.assertEqual(cc.fit_lidstone({1: 1}, 5.0), 1.0)

    def test_pairs_exact_and_two_pass_agree(self) -> None:
        lines = ["घर मा काम छ\n"] * 4 + ["काम <num> छ\n"] * 5 + ["घर मा पानी छ\n"] * 3 + ["पानी छ hello घर मा\n"] * 2
        with tempfile.TemporaryDirectory() as tmp:
            train = Path(tmp) / "train.txt"
            train.write_text("".join(lines), encoding="utf-8")
            normal = cc.TokenNormalizer()
            counted = cc.count_documents(cc.iter_documents(train, None), normal)
            exact = cc.count_bigrams(train, counted.counts, normal, 3, True)
            self.assertEqual(exact[("घर", "मा")], 9)
            self.assertEqual(exact[("मा", "काम")], 4)
            self.assertEqual(exact[("काम", "छ")], 4)   # a class token breaks adjacency
            self.assertEqual(exact[("पानी", "छ")], 5)
            self.assertNotIn(("छ", "घर"), exact)       # a Latin word breaks adjacency
            saved = cc._SKETCH_BITS
            cc._SKETCH_BITS = 6                        # force collisions in the first pass
            try:
                self.assertEqual(cc.count_bigrams(train, counted.counts, normal, 3, False), exact)
            finally:
                cc._SKETCH_BITS = saved
        self.assertEqual(cc.bigram_min_count(1000), 3)
        self.assertEqual(cc.bigram_min_count(60_000_000), 18)
        capped = cc.cap_per_head({("क", f"ख{i}"): i + 1 for i in range(40)}, limit=32)
        self.assertEqual(len(capped), 32)
        self.assertNotIn(("क", "ख0"), capped)
        self.assertIn(("क", "ख39"), capped)

    def test_tables_are_deterministic_and_internal_corpora_stay_outside(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            prepared, packs, internal = root / "prep", root / "repo" / "packs", root / "work" / "internal"
            specs = []
            for cid, klass, pack in (("open-a", "production", "base"), ("crawl-b", "internal", "internal")):
                (prepared / cid).mkdir(parents=True)
                (prepared / cid / "train.txt").write_text("घर मा काम छ\n" * 4 + "आज पानी छ\n" * 3, encoding="utf-8")
                specs.append({
                    "id": cid, "class": klass, "pack": pack, "part": "general", "register": "other",
                    "licence_spdx": "CC0-1.0", "independence_group": cid, "attribution": "test", "doc_kind": "sentence",
                })
            cc.build_tables(prepared, packs, specs)
            self.assertTrue((packs / "base" / "unigrams" / "open-a.tsv.gz").is_file())
            self.assertFalse((packs / "internal").exists(), "an internal corpus is skipped without a work folder")
            with self.assertRaises(ValueError):
                cc.build_tables(prepared, packs, specs, internal_dir=packs / "internal")
            cc.build_tables(prepared, packs, specs, internal_dir=internal)
            self.assertTrue((internal / "unigrams" / "crawl-b.tsv.gz").is_file())
            self.assertEqual(sorted(p.name for p in packs.iterdir()), ["base"])
            manifest = cc.load_manifest(packs / "base" / "manifest.json")
            entry = manifest["corpora"]["open-a"]
            self.assertEqual((entry["word_tokens"], entry["types"], entry["documents"]), (25, 6, 7))
            table_path = packs / "base" / entry["unigram_table"]["file"]
            first = table_path.read_bytes()
            self.assertEqual(hashlib.sha256(first).hexdigest(), entry["unigram_table"]["sha256"])
            self.assertEqual(cc.read_unigram_table(table_path)["घर"], (4, 4))
            self.assertEqual(cc.read_bigram_table(packs / "base" / entry["bigram_table"]["file"])[("घर", "मा")], 4)
            cc.build_tables(prepared, packs, specs)
            self.assertEqual(table_path.read_bytes(), first)
            self.assertEqual(cc.load_manifest(root / "missing.json")["corpora"], {})


class PreparationTest(unittest.TestCase):
    def test_benchmark_overlap_and_duplicates_are_dropped_before_counting(self) -> None:
        lmtext = types.SimpleNamespace(
            nfc=lambda s: s, split_sentences=lambda s: [p.strip() for p in s.split("।") if p.strip()],
            keys_of=lambda tokens: tuple(tokens),
        )
        held_out = {"यो वाक्य परीक्षणमा छ"}
        corpus_tools = types.SimpleNamespace(
            MIN_TOKENS=2, MAX_TOKENS=8, MIN_DEVANAGARI_SHARE=0.5, LEAK_WINDOW=8,
            overlaps_benchmark=lambda keys, leak: " ".join(keys) in leak,
            sentence_hash=lambda keys: int(hashlib.sha256(" ".join(keys).encode("utf-8")).hexdigest()[:16], 16),
            split_of=lambda digest: "train",
        )
        tokenizer = types.SimpleNamespace(tokenize=lambda s: s.split())
        documents = [
            ["घर राम्रो छ। यो वाक्य परीक्षणमा छ। घर राम्रो छ"],
            ["एक"],
            ["<en> <en> <en> घर", "पानी चिसो छ"],
            ["एक दुई तीन चार पाँच छ सात आठ नौ"],
        ]
        with tempfile.TemporaryDirectory() as tmp:
            out = Path(tmp) / "src"
            stats = prep.prepare_documents("src", documents, out, held_out, tokenizer, lmtext, corpus_tools)
            self.assertEqual((out / "train.txt").read_text(encoding="utf-8").splitlines(), ["घर राम्रो छ", "पानी चिसो छ"])
            self.assertEqual((out / "train.docs").read_text(encoding="utf-8").split(), ["1", "1"])
            self.assertEqual(stats["dropped_benchmark_overlap"], 1)
            self.assertEqual(stats["dropped_duplicate"], 1)
            self.assertEqual(stats["dropped_short"], 1)
            self.assertEqual(stats["dropped_long"], 1)
            self.assertEqual(stats["dropped_not_devanagari"], 1)
            self.assertEqual(json.loads((out / "stats.json").read_text(encoding="utf-8"))["train_sentences"], 2)

    def test_duplicate_filters(self) -> None:
        for flt in (prep.ExactDuplicateFilter(), prep.BloomDuplicateFilter(log2_bits=16)):
            self.assertFalse(flt.seen_then_add(123456789))
            self.assertTrue(flt.seen_then_add(123456789))
            self.assertFalse(flt.seen_then_add(987654321012345))

    def test_name_words_and_their_strength(self) -> None:
        table: Dict[str, set] = {}
        names.add_label(table, "wikidata", "पोखरा")
        names.add_label(table, "wikidata", "पोखरा महानगरपालिका")
        names.add_label(table, "geonames", "Kathmandu काठमाडौँ")
        names.add_label(table, "wikidata", "हरि बहादुर", person=True)
        names.add_label(table, "wikidata", "क")
        self.assertEqual(table["पोखरा"], {"wikidata:label", "wikidata:part"})
        self.assertEqual(table["महानगरपालिका"], {"wikidata:part"})
        self.assertEqual(table["काठमाडौँ"], {"geonames:label"})
        self.assertEqual(table["बहादुर"], {"wikidata:person"})
        self.assertNotIn("क", table)
        self.assertTrue(names.is_strong_name(table["पोखरा"]))
        self.assertFalse(names.is_strong_name(table["महानगरपालिका"]))
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "names.tsv.gz"
            names.write_names_table(path, table)
            first = path.read_bytes()
            names.write_names_table(path, table)
            self.assertEqual(path.read_bytes(), first)
            self.assertEqual(names.read_names_table(path)["पोखरा"], ("wikidata:label", "wikidata:part"))

    def test_the_names_pack_reads_no_list_compiled_from_voter_rolls(self) -> None:
        """Owner decision of 2026-12-24: the surname list of that origin was removed and must not come back."""
        self.assertNotIn("surnames", names.SOURCES)
        pack = bd.PACKS_DIR / "names"
        recorded = json.loads((pack / "sources.json").read_text(encoding="utf-8"))
        self.assertEqual(set(recorded["sources"]), set(names.SOURCES))
        table = names.read_names_table(pack / "names.tsv.gz")
        self.assertLessEqual({kind.split(":")[0] for kinds in table.values() for kind in kinds}, set(names.SOURCES))
        for name in ("PACK.json", "ATTRIBUTION.md", "sources.json", "LICENSES/MIT.txt"):
            self.assertNotIn("amitness", (pack / name).read_text(encoding="utf-8"), name)


SMALL_DIC = [
    "20", "गर्/1", "घर/15,18", "यो/13", "कार्य", "सूर्य", "डाकि/8", "पढाइ/8", "पनि", "मा", "काम", "छ", "उसले", "हो",
    "घरहरु", "सधैं", "सधैँ", "छन्", "म", "पानी/15",
]
SMALL_RULES = {
    "1": [("", "नु", "."), ("", "यो", "."), ("", "दै", "."), ("्", "िछस्", ".")],
    "13": [("", "बाट", "."), ("", "सँग", ".")],
    "15": [("", "मा", "."), ("", "को", "."), ("", "बाट", ".")],
    "18": [("", "हरू", ".")],
    "8": [("", "नु", ".")],
}
CORPUS_A = (
    ["उसले काम गर्यो\n"] * 6 + ["घरमा काम छ\n"] * 5 + ["घर मा काम छ\n"] * 3 + ["घरहरु छन्\n"] * 3
    + ["म पनि घर\n"] * 4 + ["उसले गर्दैछ\n"] * 3
)
CORPUS_B = (
    ["उसले काम " + EYELASH_GARYO + "\n"] * 3 + ["घरमा काम छ\n"] * 4 + ["घर मा काम छ\n"] * 3 + ["यो काम हो\n"] * 3
    + ["म पनि घर\n"] * 3
)


def small_build(
    root: Path,
    more_news: Tuple[str, ...] = (),
    bound: Dict[str, Dict[str, Tuple[int, bool]]] = {},
    **overrides,
) -> lexicon.LexiconBuild:
    """``bound``: corpus id -> word -> (uses after a number, follower), written as that corpus's table."""
    prepared, packs = root / "prep", root / "packs"
    specs = []
    for cid, part, text in (("news-a", "news", CORPUS_A + list(more_news)), ("talk-b", "general", CORPUS_B)):
        (prepared / cid).mkdir(parents=True, exist_ok=True)
        (prepared / cid / "train.txt").write_text("".join(text), encoding="utf-8")
        specs.append({
            "id": cid, "class": "production", "pack": "base", "part": part, "register": part,
            "licence_spdx": "CC0-1.0", "independence_group": cid, "attribution": "written for the test",
            "doc_kind": "sentence",
        })
    cc.build_tables(prepared, packs, specs)
    counted = cc.load_manifest(packs / "base" / cc.MANIFEST_FILE)["corpora"]
    for cid, rows in bound.items():
        table = number_context.Table(cid, str(counted[cid]["train_sha256"]), sum(n for n, _f in rows.values()), dict(rows))
        number_context.write_table(number_context.table_path(packs / "base", cid), table)
    expansion = lexicon.LegacyExpansion(
        closed_class_flags=frozenset({"13"}),
        priority_suffixes=frozenset(),
        flag1_core_suffixes=frozenset({"नु", "यो", "दै", "िछस्"}),
        verb89_base_suffixes=frozenset({"नु"}),
        verb89_extra_suffixes=frozenset(),
        noun_tier4_suffixes=("हरू", "मा", "को", "बाट"),
        core_roots=frozenset(),
        max_words=1000,
    )
    inputs = lexicon.BuildInputs(
        dic_lines=SMALL_DIC,
        sfx_rules=SMALL_RULES,
        essentials=(),
        expansion=expansion,
        kotlin_words={"गर्दैछ": ("LexiconCoreWords",), "काम": ("LexiconCoreWords",), "किताब": ("LexiconEverydayWords",)},
        groups=(lexicon.EvidenceGroup("base", packs / "base", ("news-a", "talk-b")),),
        shares=None,
        admitted={},
        names_path=None,
        offensive=frozenset({"सूर्य"}),
    )
    return lexicon.build_lexicon(inputs._replace(**overrides))


KOTLIN_MAIN = (
    Path(__file__).resolve().parents[2]
    / "core" / "nepali-linguistics" / "src" / "commonMain" / "kotlin" / "org" / "akshar" / "linguistics"
)


def group_context(uses: Dict[str, int], bound: Dict[str, Tuple[int, bool]]) -> number_context.GroupContext:
    table = number_context.Table("c", "0" * 64, sum(n for n, _f in bound.values()), dict(bound))
    return number_context.GroupContext([("c", {w: (n, 1) for w, n in uses.items()}, table)])


class NumberContextTest(unittest.TestCase):
    """The weight of a follower of numbers comes from its uses that do not stand after a number."""

    # Forty ordinary words in three bands of use, a few of their uses after a number, and two
    # words that stand almost only after one. Only one of the two is a follower for the engine.
    USES = dict(
        [(f"w{i}", 40 + i) for i in range(40)] + [("classifier", 400), ("counted", 400), ("rare", 3), ("plain", 300)]
    )
    BOUND = dict(
        [(f"w{i}", (i % 3, False)) for i in range(40)]
        + [("classifier", (360, True)), ("counted", (360, False)), ("rare", (2, True)), ("plain", (0, True))]
    )

    def test_table_round_trip_and_the_text_it_was_counted_on(self) -> None:
        unigrams = {"जना": (10, 4), "घर": (5, 3)}
        header = {"train_sha256": "a" * 64}
        raw = [("जना", 7, True), ("घर", 1, False), ("अर्को", 2, False)]
        table = number_context.make_table("c", header, raw, unigrams, "a" * 64, normalizer=lambda t: t)
        self.assertEqual(table.after_number, 10, "a word below the table's minimum count still counts in the total")
        self.assertEqual(table.rows, {"जना": (7, True), "घर": (1, False)})
        with tempfile.TemporaryDirectory() as tmp:
            path = number_context.table_path(Path(tmp), "c")
            number_context.write_table(path, table)
            first = path.read_bytes()
            self.assertEqual(number_context.read_table(path), table)
            number_context.write_table(path, table)
            self.assertEqual(path.read_bytes(), first, "the table is deterministic")
            self.assertIsNone(number_context.read_table(Path(tmp) / "absent.tsv.gz"))
        with self.assertRaises(ValueError):
            number_context.make_table("c", header, raw, unigrams, "b" * 64, normalizer=lambda t: t)
        with self.assertRaises(ValueError):
            number_context.make_table("c", header, [("घर", 6, False)], unigrams, "a" * 64, normalizer=lambda t: t)

    def test_concentration_is_fitted_from_the_spread_of_shares(self) -> None:
        self.assertIsNone(number_context.fit_concentration({}, 0.1))
        alike = {(100, 10): 200}
        apart = {(100, 0): 180, (100, 100): 20}
        self.assertGreater(
            number_context.fit_concentration(alike, 0.1), 100 * number_context.fit_concentration(apart, 0.1)
        )

    def test_only_a_follower_with_bound_uses_is_discounted(self) -> None:
        ctx = group_context(self.USES, self.BOUND)
        self.assertIsNotNone(ctx.concentration)
        self.assertLess(ctx.factor(["classifier"]), 0.2)
        self.assertEqual(ctx.factor(["counted"]), 1.0, "no follower for the engine: the keyboard gives nothing back")
        self.assertEqual(ctx.factor(["plain"]), 1.0, "a follower that stands after numbers less than words do")
        self.assertEqual(ctx.factor(["unseen"]), 1.0, "no use in a text with word order")
        self.assertEqual(ctx.factor(["w5"]), 1.0)
        # Two of three uses say little: the share stays nearer the share of all words than 2/3.
        self.assertLess(ctx.share(["rare"]), 2.0 / 3.0)
        self.assertGreater(ctx.factor(["rare"]), ctx.factor(["classifier"]))
        self.assertEqual(ctx.describe()["word_tokens_with_order"], sum(self.USES.values()))

    def test_the_discount_reaches_the_weight_and_a_table_without_order(self) -> None:
        ordered = corpus("ordered", "news", self.USES, tokens=sum(self.USES.values()))
        legacy = corpus("legacy", "news", {"classifier": 900, "counted": 900, "w1": 100}, tokens=5000)
        evidence = weighting.Evidence([ordered, legacy])
        plain = weighting.WeightModel(evidence, shape=1.0)
        model = weighting.WeightModel(evidence, shape=1.0, context=group_context(self.USES, self.BOUND))
        self.assertLess(model.weight("classifier"), plain.weight("classifier"))
        for word in ("counted", "plain", "w1", "w7", "unseen"):
            self.assertEqual(model.weight(word), plain.weight(word), word)
        self.assertEqual(
            model.dispersed_probability("classifier", None), plain.dispersed_probability("classifier", None)
        )
        self.assertEqual(model.common_rate("classifier"), plain.common_rate("classifier"), "tiers read the full rate")
        mixture = weighting.MixtureModel({"base": model}, {"base": 1.0})
        before, after = mixture.weights("classifier")
        self.assertEqual((before, after), (plain.weight("classifier"), model.weight("classifier")))
        self.assertEqual(mixture.weights("counted")[0], mixture.weights("counted")[1])
        self.assertEqual(model.describe()["number_context"]["ordered_corpora"], ["c"])
        self.assertIsNone(plain.describe()["number_context"])

    def test_the_discount_is_bounded_by_the_floor_and_by_what_the_keyboard_gives_back(self) -> None:
        floor = weighting.attested_min_weight()
        self.assertEqual(weighting.quantize_to_tsv(floor), 2)
        self.assertEqual(weighting.quantize_to_tsv(floor - 1), 1)
        scale = lambda p: max(1, min(1000, int(round(p))))  # noqa: E731
        for full in (1000.0, 700.0, 300.0, 90.0, 30.0, 9.0, 6.0, 3.0):
            stored = weighting.context_free_weight(scale, full, full * 1e-6)
            self.assertLessEqual(stored, scale(full))
            self.assertGreaterEqual(stored, min(scale(full), floor))
            lost = weighting.runtime_frequency_score(scale(full)) - weighting.runtime_frequency_score(stored)
            self.assertLessEqual(lost, weighting.RUNTIME_FOLLOWER_BOOST + 1e-12, full)
            self.assertEqual(weighting.context_free_weight(scale, full, full), scale(full))
            self.assertEqual(weighting.context_free_weight(scale, full, full * 0.999999), scale(full))
        # A small discount is taken as it is: the bounds only limit it.
        self.assertEqual(weighting.context_free_weight(scale, 700.0, 690.0), 690)
        self.assertLess(weighting.covered_min_weight(700), 690)

    def test_the_keyboard_side_of_the_rule_is_the_one_in_the_engine(self) -> None:
        """The bound uses the engine's own numbers: this fails when a Kotlin constant moves alone."""
        rule = (KOTLIN_MAIN / "context" / "RomanContextRule.kt").read_text(encoding="utf-8")
        boost = re.search(r"const val DEFAULT_NUMBER_FOLLOWER_BOOST: Double = ([0-9.]+)", rule)
        self.assertIsNotNone(boost)
        self.assertEqual(float(boost.group(1)), weighting.RUNTIME_FOLLOWER_BOOST)
        scale = re.search(r"const val FREQUENCY_SCORE_WEIGHT: Double = ([0-9.]+)", rule)
        self.assertIsNotNone(scale)
        self.assertEqual(float(scale.group(1)), weighting.RUNTIME_FREQUENCY_SCORE_WEIGHT)
        self.assertIn("NepaliNumberEngine.isFollower(", rule)
        self.assertIn("PreviousWordKinds.isNumber(", rule)
        scoring = (KOTLIN_MAIN / "RomanizedNepaliTransliterator.kt").read_text(encoding="utf-8")
        weights = set(re.findall(r"([0-9.]+) \* frequencyNorm\(m\.entry\.frequency\)", scoring))
        self.assertEqual(weights, {repr(weighting.RUNTIME_FREQUENCY_SCORE_WEIGHT)})
        norm = (KOTLIN_MAIN / "NepaliCoreLexicon.kt").read_text(encoding="utf-8")
        self.assertIn("fun frequencyNorm(frequency: Int): Double = ln(1.0 + frequency.coerceAtLeast(0)) / ln(1001.0)", norm)
        loader = (KOTLIN_MAIN / "AksharDictionaryLoader.kt").read_text(encoding="utf-8")
        self.assertIn(f"const val AKSHAR_DICT_V1_SCALE_MAX: Int = {weighting.RUNTIME_STORED_MAX}", loader)
        self.assertIn("const val MAX_FREQUENCY: Int = 1000", loader)
        self.assertIn("(r.frequency.toDouble() * MAX_FREQUENCY / linearMax).roundToInt()", loader)
        self.assertEqual([weighting.runtime_frequency(w) for w in (1, 500, 729, 1000)], [4, 502, 729, 1000])
        self.assertAlmostEqual(weighting.runtime_frequency_score(1000), 1.2)

    def test_every_table_of_the_packs_was_counted_on_the_text_of_its_word_counts(self) -> None:
        for pack in sorted(p for p in bd.PACKS_DIR.iterdir() if (p / number_context.TABLE_DIR).is_dir()):
            counted = cc.load_manifest(pack / cc.MANIFEST_FILE)["corpora"]
            for path in sorted((pack / number_context.TABLE_DIR).glob("*.tsv.gz")):
                table = number_context.read_table(path)
                self.assertIn(table.corpus, counted, path)
                self.assertEqual(path.name, table.corpus + ".tsv.gz")
                self.assertEqual(table.train_sha256, counted[table.corpus]["train_sha256"], path)
                uses = cc.read_unigram_table(pack / str(counted[table.corpus]["unigram_table"]["file"]))
                for word, (bound, _follower) in table.rows.items():
                    self.assertLessEqual(bound, uses[word][0], (path, word))

    def test_the_follower_flags_of_the_tables_are_the_engine_list_of_today(self) -> None:
        """The tables are counted by the engine's tool; this fails when the engine's list moves without a recount."""
        engine = (KOTLIN_MAIN / "numbers" / "NepaliNumberEngine.kt").read_text(encoding="utf-8")
        markers = (KOTLIN_MAIN / "numbers" / "NepaliNumberMarkers.kt").read_text(encoding="utf-8")
        offered = re.search(r"private val FOLLOWERS: List<String> = listOf\((.*?)\n    \)", engine, re.S)
        classifiers = re.search(r"internal val CLASSIFIERS: List<String> = listOf\((.*?)\)", markers)
        self.assertIsNotNone(offered)
        self.assertIsNotNone(classifiers)
        followers = set(re.findall(r'"([^"]+)"', offered.group(1) + classifiers.group(1)))
        followers.update(re.findall(r'private const val [A-Z]+_FOLLOWER = "([^"]+)"', engine))
        self.assertGreater(len(followers), 20)
        normalize = cc.TokenNormalizer()
        followers = {normalize(w) for w in followers}
        tables = 0
        for pack in sorted(p for p in bd.PACKS_DIR.iterdir() if (p / number_context.TABLE_DIR).is_dir()):
            for path in sorted((pack / number_context.TABLE_DIR).glob("*.tsv.gz")):
                tables += 1
                table = number_context.read_table(path)
                flagged = {w for w, (_n, follower) in table.rows.items() if follower}
                self.assertEqual(flagged, followers & set(table.rows), path)
        self.assertGreaterEqual(tables, 3, "the shipped build has a table for each base corpus with word order")

    def test_a_build_with_a_table_moves_only_the_weight_of_the_follower(self) -> None:
        with tempfile.TemporaryDirectory() as plain_dir, tempfile.TemporaryDirectory() as bound_dir:
            plain = small_build(Path(plain_dir))
            word = "पनि"
            rows = {"news-a": {word: (4, True), "घर": (1, False)}, "talk-b": {word: (3, True), "काम": (2, False)}}
            build = small_build(Path(bound_dir), bound=rows)
        self.assertEqual(set(build.entries), set(plain.entries))
        moved = [w for w in plain.entries if build.entries[w].weight != plain.entries[w].weight]
        self.assertEqual(moved, [word])
        self.assertLess(build.entries[word].weight, plain.entries[word].weight)
        self.assertGreaterEqual(build.entries[word].weight, weighting.covered_min_weight(plain.entries[word].weight))
        for w, e in plain.entries.items():
            self.assertEqual((build.entries[w].tier, build.entries[w].flags), (e.tier, e.flags), w)
        review = build.review["number_context_weights"]
        self.assertEqual([r[0] for r in review], [word])
        self.assertEqual(review[0][1:3], (str(plain.entries[word].weight), str(build.entries[word].weight)))
        self.assertEqual(build.stats["number_context_discounted_entries"], 1)
        self.assertEqual(plain.stats["number_context_discounted_entries"], 0)
        self.assertIn("number_context_table_sha256", build.stats["corpora_used"]["news-a"])
        self.assertNotIn("number_context_table_sha256", plain.stats["corpora_used"]["news-a"])
        self.assertEqual(build.pairs, plain.pairs)


class LexiconBuildTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls) -> None:
        cls._tmp = tempfile.TemporaryDirectory()
        cls.root = Path(cls._tmp.name)
        cls.build = small_build(cls.root)
        cls.entries = cls.build.entries
        cls.alias = {source: (preferred, kind) for source, preferred, kind in cls.build.aliases}

    @classmethod
    def tearDownClass(cls) -> None:
        cls._tmp.cleanup()

    def tier(self, word: str) -> int:
        return self.entries[word].tier

    def test_every_entry_has_a_tier_and_legal_flags(self) -> None:
        for entry in self.entries.values():
            self.assertIsNone(tiers.check_flags(entry.flags), entry.word)
            self.assertNotEqual(tiers.tier_of(entry.flags), tiers.TIER_UNCLASSIFIED, entry.word)
            self.assertEqual(tiers.tier_of(entry.flags), entry.tier)
            self.assertTrue(1 <= entry.weight <= 1000)
            self.assertEqual(entry.word, akd.normalize_devanagari(entry.word))

    def test_past_form_is_stored_with_the_eyelash_and_keeps_its_counts(self) -> None:
        self.assertIn(EYELASH_GARYO, self.entries)
        self.assertNotIn("गर्यो", self.entries)
        self.assertEqual(self.alias["गर्यो"], (EYELASH_GARYO, "eyelash"))
        entry = self.entries[EYELASH_GARYO]
        self.assertEqual((entry.count, entry.groups, entry.tier, entry.root), (9, 2, tiers.TIER_INFLECTED, "गर्"))
        self.assertGreater(entry.weight, self.entries["गर्नु"].weight)
        for noun in ("कार्य", "सूर्य"):
            self.assertIn(noun, self.entries)
            self.assertNotIn(noun, self.alias)

    def test_affix_rule_faults_become_aliases_of_the_corrected_forms(self) -> None:
        self.assertIn("यसबाट", self.entries)
        self.assertEqual(self.alias["योबाट"], ("यसबाट", "misspelling"))
        self.assertIn("यससँग", self.entries)
        self.assertIn("योसँग", self.entries)
        self.assertNotIn("योसँग", self.alias)
        self.assertIn("गरेछस्", self.entries)
        self.assertEqual(self.alias["गरिछस्"], ("गरेछस्", "misspelling"))
        for source, (preferred, _kind) in self.alias.items():
            self.assertIn(preferred, self.entries)
            if source in self.entries:
                self.assertEqual(self.tier(source), tiers.TIER_MISSPELLING)

    def test_stems_real_words_and_markers(self) -> None:
        self.assertEqual(self.tier("डाकि"), tiers.TIER_FRAGMENT)
        self.assertTrue(self.entries["डाकि"].flags & tiers.FLAG_EXTENDED)
        self.assertEqual(self.entries["डाकि"].weight, 1)
        self.assertEqual(self.tier("डाकिनु"), tiers.TIER_INFLECTED)
        # The noun of an action in -आइ and an attested word with the shape of a stem are words.
        self.assertEqual(self.tier("पढाइ"), tiers.TIER_RARE)
        self.assertEqual(self.tier("पनि"), tiers.TIER_COMMON)
        # A verb stem with final halanta is also the low-grade imperative: kept, not a fragment.
        self.assertEqual(self.tier("गर्"), tiers.TIER_RARE)
        self.assertEqual(self.tier("मा"), tiers.TIER_BOUND_MARKER)
        self.assertFalse(self.entries["मा"].flags & tiers.FLAG_EXTENDED)

    def test_plural_marker_misspelling_and_variant_bit(self) -> None:
        wrong = self.entries["घरहरु"]
        self.assertEqual(wrong.tier, tiers.TIER_MISSPELLING)
        self.assertEqual((wrong.weight, wrong.count), (1, 0))
        self.assertEqual(self.alias["घरहरु"], ("घरहरू", "misspelling"))
        right = self.entries["घरहरू"]
        self.assertEqual((right.count, right.tier), (3, tiers.TIER_INFLECTED))
        self.assertGreater(right.weight, 1)
        self.assertTrue(self.entries["सधैं"].flags & tiers.FLAG_SECONDARY_VARIANT)
        self.assertFalse(self.entries["सधैँ"].flags & tiers.FLAG_SECONDARY_VARIANT)
        self.assertEqual(lexicon.haru_correction("घरहरुमा"), "घरहरूमा")
        self.assertIsNone(lexicon.haru_correction("हरु"))
        self.assertIsNone(lexicon.haru_correction("गुरु"))

    def test_glued_auxiliary_is_demoted_whatever_its_count(self) -> None:
        entry = self.entries["गर्दैछ"]
        self.assertEqual((entry.tier, entry.rule), (tiers.TIER_UNVERIFIED, "participle-and-auxiliary-written-as-one"))
        self.assertTrue(entry.flags & tiers.FLAG_EXTENDED)
        self.assertEqual(entry.count, 3)
        self.assertIn(("गर्दैछ", "participle-and-auxiliary-written-as-one", "गर्दै छ"), [row[:3] for row in self.build.review["glued_forms"]])

    def test_offensive_bit_keeps_the_word(self) -> None:
        self.assertTrue(self.entries["सूर्य"].flags & tiers.FLAG_OFFENSIVE)
        self.assertFalse(self.entries["कार्य"].flags & tiers.FLAG_OFFENSIVE)

    def test_kotlin_list_words_are_taken_in(self) -> None:
        intake = {row[0]: row[1] for row in self.build.review["kotlin_intake"]}
        self.assertEqual(intake, {"गर्दैछ": "entry", "काम": "entry", "किताब": "entry"})
        self.assertIn("akshar-kotlin", self.entries["किताब"].sources)
        self.assertEqual(self.entries["किताब"].weight, 1, "no hand weight comes with a list word")

    def test_weights_follow_the_counts(self) -> None:
        self.assertEqual(self.entries["काम"].weight, 1000)
        self.assertEqual(self.build.model.top_word, "काम")
        self.assertEqual(self.entries["घरबाट"].count, 0)
        self.assertLess(self.entries["घरबाट"].weight, self.entries["घरमा"].weight)
        self.assertEqual(self.entries["कार्य"].weight, 1)
        self.assertEqual(self.build.stats["zero_evidence_weight"], 1)
        self.assertTrue(self.entries["कार्य"].flags & tiers.FLAG_EXTENDED)

    def test_pair_filters(self) -> None:
        pairs = self.build.pairs
        self.assertIn("छ", pairs["काम"])
        self.assertIn("काम", pairs["घरमा"])
        self.assertIn(EYELASH_GARYO, pairs["काम"], "a pair with the plain spelling is counted under the stored one")
        self.assertNotIn("घर", pairs, "a case marker written apart heads no pair")
        self.assertNotIn("यो", pairs, "a pair seen in one corpus group is dropped")
        self.assertNotIn("घरहरु", pairs)
        stats = self.build.stats["pairs"]
        self.assertEqual(stats["removed_by_filter"]["detached_bound_marker"], 2)
        self.assertGreaterEqual(stats["removed_by_filter"]["single_corpus_group"], 2)
        self.assertGreaterEqual(stats["mapped_from_misspelling_or_encoding"], 1)
        for targets in pairs.values():
            self.assertLessEqual(len(targets), lexicon.PAIR_MAX_TARGETS)
            for weight in targets.values():
                self.assertTrue(1 <= weight <= lexicon.PAIR_MAX_WEIGHT)

    def test_same_inputs_same_build(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            again = small_build(Path(tmp))
        self.assertEqual(again.entries, self.entries)
        self.assertEqual(again.aliases, self.build.aliases)
        self.assertEqual(again.pairs, self.build.pairs)

    def test_an_attested_form_of_a_corrected_rule_stays_an_entry(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            first = small_build(root)
            self.assertIn("योबाट", {source for source, _p, _k in first.aliases})
            second = small_build(root, more_news=("योबाट काम छ\n",) * 5)
        self.assertIn("योबाट", second.entries)
        self.assertNotIn("योबाट", {source for source, _p, _k in second.aliases})
        self.assertEqual(second.entries["योबाट"].tier, tiers.TIER_INFLECTED)
        self.assertEqual(second.review["attested_forms_of_corrected_rules"], [("योबाट", "यसबाट", "5", "0")])

    def test_admitted_words_and_names(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            names_path = root / "names.tsv.gz"
            names.write_names_table(names_path, {"पोखरा": {"wikidata:label"}, "काम": {"wikidata:label"}, "नगर": {"wikidata:part"}})
            build = small_build(
                root,
                admitted={
                    "उसले": ("second-corpus-group", "production"),
                    "बलियो": ("open-word-list", "production"),
                    "कमजोर": ("second-corpus-group", "production,pack"),
                    "bad": ("affix-grammar", "production"),
                    "घरहरुमा": ("second-corpus-group", "internal"),
                },
                names_path=names_path,
                name_words_as_entries=True,
            )
        entries = build.entries
        self.assertEqual(entries["पोखरा"].tier, tiers.TIER_PROPER_NOUN)
        self.assertEqual(entries["काम"].tier, tiers.TIER_COMMON, "a lexeme that is also a name stays a lexeme")
        self.assertNotIn("नगर", entries, "a piece of a longer label is not admitted as a name")
        self.assertEqual(entries["बलियो"].tier, tiers.TIER_RARE)
        self.assertEqual((entries["कमजोर"].tier, entries["कमजोर"].rule), (tiers.TIER_UNVERIFIED, "corpus-word-thin-evidence"))
        self.assertIn("attested-in:pack", entries["कमजोर"].sources)
        self.assertNotIn("bad", entries)
        self.assertNotIn("घरहरुमा", entries, "an admitted spelling that the rules would rewrite is not taken")
        self.assertNotIn("काम", build.pairs, "a pair with a name is dropped")
        self.assertGreaterEqual(build.stats["pairs"]["removed_by_filter"]["name_piece"], 1)

    def test_admitted_word_list_reader(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "admitted_words.tsv.gz"
            with gzip.open(path, "wt", encoding="utf-8") as f:
                f.write("# word\tground\tclasses\nकिताब\tsecond-corpus-group\tproduction\nकलम\tguess\tproduction\nछोटो\n")
            self.assertEqual(lexicon.read_admitted_words(path), {"किताब": ("second-corpus-group", "production")})
            self.assertEqual(lexicon.read_admitted_words(Path(tmp) / "none.tsv.gz"), {})

    def test_kotlin_list_reader(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            source = Path(tmp) / "LexiconSample.kt"
            source.write_text(
                'internal val SAMPLE: String = """\n# comment\nघर 900 ghar\nअाज 800 aaja\nम घर 40\n""".trimIndent()\n'
                "val other = 1 // काम\n",
                encoding="utf-8",
            )
            (Path(tmp) / "Other.kt").write_text('val x = """\nपानी 1\n"""\n', encoding="utf-8")
            found = lexicon.read_kotlin_word_lists(Path(tmp))
            self.assertEqual(found, {"घर": ("LexiconSample",), "आज": ("LexiconSample",), "म": ("LexiconSample",)})


class RankMechanismTest(unittest.TestCase):
    """Rules over evidence that decide COMMON, RARE, INFLECTED and UNVERIFIED. No rule names a word."""

    def facts(self, **kw) -> tiers.WordFacts:
        kw.setdefault("word", "शब्द")
        kw.setdefault("sources", frozenset({"mpp-root"}))
        return tiers.WordFacts(**kw)

    def test_common_is_a_rate_in_independent_groups_not_a_raw_count(self) -> None:
        t = tiers.assign_tier
        # Many occurrences that are a low rate (a very large corpus) are not common use.
        self.assertEqual(t(self.facts(count=40, groups=3, per_million=0.4))[0], tiers.TIER_RARE)
        # Few occurrences that are a high rate (a small register) are, when two groups agree.
        self.assertEqual(t(self.facts(count=3, groups=2, per_million=30.0))[0], tiers.TIER_COMMON)
        self.assertEqual(t(self.facts(count=3, groups=1, per_million=30.0))[0], tiers.TIER_RARE)
        self.assertEqual(t(self.facts(count=6, groups=2, per_million=tiers.COMMON_MIN_PER_MILLION))[0], tiers.TIER_COMMON)
        # A caller that has counts only keeps the older test.
        self.assertEqual(t(self.facts(count=5, groups=2))[0], tiers.TIER_COMMON)
        self.assertEqual(t(self.facts(count=4, groups=2))[0], tiers.TIER_RARE)

    def test_register_balance_lifts_the_rate_of_a_word_of_a_small_register(self) -> None:
        news = corpus("news", "news", {"समाचार": 900, "हजुर": 1, "दुर्लभ": 1}, tokens=1_000_000, vocabulary=5000.0)
        talk = corpus("talk", "general", {"समाचार": 2, "हजुर": 4}, tokens=20_000, vocabulary=2000.0)
        m = weighting.WeightModel(weighting.Evidence([news, talk]), shape=1.0)
        pooled = m.pooled("हजुर", None)[0]
        self.assertLess(pooled * 1e6, 10.0)
        self.assertGreater(m.common_rate("हजुर"), 1.5 * pooled)
        # One occurrence in the large corpus alone stays a low rate; an unseen word has none.
        self.assertLess(m.common_rate("दुर्लभ") * 1e6, tiers.COMMON_MIN_PER_MILLION)
        self.assertEqual(m.common_rate("कतै-छैन"), 0.0)
        # The balanced view never lowers the rate the tier reads.
        self.assertGreaterEqual(m.common_rate("समाचार"), m.pooled("समाचार", None)[0])
        mix = weighting.MixtureModel({"a": m, "b": weighting.WeightModel(weighting.Evidence([talk]))}, {"a": 0.5, "b": 0.5})
        self.assertAlmostEqual(
            mix.common_rate("हजुर"), 0.5 * m.common_rate("हजुर") + 0.5 * mix.models["b"].common_rate("हजुर")
        )

    def test_starter_list_word_is_common_unless_a_specific_rule_applies(self) -> None:
        t = tiers.assign_tier
        self.assertEqual(t(self.facts(starter_word=True)), (tiers.TIER_COMMON, "engine-starter-list"))
        self.assertEqual(
            t(self.facts(starter_word=True, count=9, groups=2, per_million=40.0))[1], "attested-in-independent-groups"
        )
        self.assertEqual(t(self.facts(starter_word=True, is_misspelling=True))[0], tiers.TIER_MISSPELLING)
        self.assertEqual(t(self.facts(starter_word=True, is_bound_marker=True))[0], tiers.TIER_BOUND_MARKER)
        self.assertEqual(t(self.facts(starter_word=True, glued_auxiliary=("गर्दै", "छ")))[0], tiers.TIER_UNVERIFIED)

    def test_a_frequent_spelling_neighbour_alone_changes_no_tier(self) -> None:
        t = tiers.assign_tier
        admitted = frozenset({"corpus-admitted"})
        for facts in (
            dict(sources=admitted, count=25, groups=2, per_million=1.0),
            dict(sources=admitted, count=105, groups=2, per_million=60.0),
            dict(count=1, groups=1, per_million=0.2),
        ):
            self.assertEqual(
                t(self.facts(outweighed_by="राष्ट्रिय", **facts)), t(self.facts(**facts)),
                "a count ratio and one edit are no evidence of a slip; the entry is only listed",
            )

    def test_spelling_neighbours(self) -> None:
        near = repairs.is_spelling_neighbour
        self.assertTrue(near("राष्टिय", "राष्ट्रिय"), "a conjunct member left out")
        self.assertTrue(near("पुरूष", "पुरुष"), "a sign changed")
        self.assertFalse(near("गरिरहेको", "परिरहेको"), "another letter makes another word")
        self.assertFalse(near("राष्ट्रिय", "राष्ट्रिय"))
        totals = {"राष्ट्रिय": 400, "राष्टिय": 3, "राष्ट्रीय": 30, "पुरुष": 90, "पुरूष": 1, "घर": 5000}
        found = lexicon.frequent_neighbours(totals)
        self.assertEqual(found, {"राष्टिय": "राष्ट्रिय"})   # 30 is not twenty times rarer; 90 is below the floor

    def test_a_form_of_an_entry_in_common_use_takes_the_tier_of_a_form(self) -> None:
        lift = tiers.form_of_common_entry
        rare = (tiers.TIER_RARE, "lexeme-without-corpus-evidence")
        thin = (tiers.TIER_UNVERIFIED, "corpus-word-thin-evidence")
        form = self.facts(analysis_root="खानु")
        engine_form = self.facts(sources=frozenset({"corpus-admitted"}), engine_root="हुनु")
        self.assertEqual(lift(rare, form, True), (tiers.TIER_INFLECTED, tiers.FORM_OF_COMMON_RULE))
        self.assertEqual(lift(thin, engine_form, True), (tiers.TIER_INFLECTED, tiers.FORM_OF_COMMON_RULE))
        self.assertEqual(lift(rare, form, False), rare, "the root is not in common use")
        self.assertEqual(lift(rare, self.facts(), True), rare, "no grammar reads it as a form")
        for kept in ((tiers.TIER_FRAGMENT, "bare-verb-stem-unattested"), (tiers.TIER_UNVERIFIED, "glued-form-unattested"),
                     (tiers.TIER_MISSPELLING, "confirmed-misspelling"), (tiers.TIER_COMMON, "engine-starter-list")):
            self.assertEqual(lift(kept, form, True), kept)
        root = self.facts(count=30, groups=2, per_million=12.0)
        self.assertTrue(tiers.is_common_root((tiers.TIER_COMMON, ""), self.facts()))
        self.assertTrue(tiers.is_common_root((tiers.TIER_INFLECTED, "form-of-entry"), root))
        self.assertFalse(tiers.is_common_root((tiers.TIER_INFLECTED, "form-of-entry"), self.facts(count=1, groups=1, per_million=0.3)))
        self.assertFalse(tiers.is_common_root((tiers.TIER_RARE, ""), root))

    def test_engine_form_table(self) -> None:
        analysis = [
            "खानुभयो\tखानु\tVERB.HONORIFIC:खानु+भयो\tform-of-known-root\n",
            "भेटौंला\tभेट्नु\tVERB.PROBABLE.FIRST_PLURAL:ौंला@VARIANT\tform-of-known-root\n",
            "हजुर\tहजुर\tLISTED\troot-known\n",
            "गल्ति\tगल्ती\tNOUN.CASE:@MISSPELT\tform-of-known-root\n",
            "घरबार\tघर\tNOUN.COMPOUND:@JOINED\tform-of-known-root\n",
            "अज्ञात\t-\t-\tunanalysed\n",
        ]
        rows = engine_forms.table_rows(analysis)
        self.assertEqual([r[0] for r in rows], ["खानुभयो", "भेटौंला"])
        self.assertTrue(engine_forms.is_variant(rows[1][2]))
        self.assertEqual(engine_forms.rule_class(rows[0][2]), "VERB.HONORIFIC")
        self.assertEqual(engine_forms.rule_class(rows[1][2]), "VERB.PROBABLE.FIRST_PLURAL")
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / engine_forms.TABLE_FILE
            engine_forms.write_table(path, rows)
            first = path.read_bytes()
            engine_forms.write_table(path, rows)
            self.assertEqual(path.read_bytes(), first)
            self.assertEqual(engine_forms.read_table(path)["खानुभयो"], ("खानु", "VERB.HONORIFIC:खानु+भयो"))
            self.assertEqual(engine_forms.read_table(Path(tmp) / "absent.tsv.gz"), {})

    def test_build_starter_words_engine_forms_and_reasons(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            plain = small_build(Path(tmp) / "a")
            # किताब is in a starter word list and in no corpus: ordinary vocabulary, by the list.
            self.assertEqual((plain.entries["किताब"].tier, plain.entries["किताब"].rule), (tiers.TIER_COMMON, "engine-starter-list"))
            # A word that only a pair list of the engine holds is not a starter word.
            pair_only = small_build(Path(tmp) / "b", kotlin_words={"किताब": ("LexiconBigrams",)})
            self.assertEqual(pair_only.entries["किताब"].tier, tiers.TIER_RARE)
            # सूर्य is a root without counts. The engine reads it as a form of काम here (a made-up
            # table): काम is COMMON, so the entry takes the tier of a form; with a variant mark it
            # also takes the secondary-variant bit. Without the table nothing changes.
            self.assertEqual(plain.entries["सूर्य"].tier, tiers.TIER_RARE)
            lifted = small_build(Path(tmp) / "c", engine_forms={"सूर्य": ("काम", "NOUN.TEST:x@VARIANT"), "कार्य": ("पढाइ", "NOUN.TEST:y")})
            self.assertEqual((lifted.entries["सूर्य"].tier, lifted.entries["सूर्य"].rule), (tiers.TIER_INFLECTED, tiers.FORM_OF_COMMON_RULE))
            self.assertTrue(lifted.entries["सूर्य"].flags & tiers.FLAG_SECONDARY_VARIANT)
            self.assertEqual(lifted.entries["सूर्य"].root, "काम")
            # कार्य is read as a form of a root that is not in common use: it keeps RARE.
            self.assertEqual(lifted.entries["कार्य"].tier, tiers.TIER_RARE)
            self.assertEqual(set(lifted.entries), set(plain.entries), "no entry is added or removed")
            self.assertEqual(sum(lifted.stats["entries_per_rule"].values()), len(lifted.entries))

    def test_an_older_table_speaks_about_listed_words_without_moving_the_scale(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            small_build(root)       # writes the two count tables of the test pack
            legacy_path = root / "old.tsv"
            legacy_path.write_text("काम\t500\nघर\t300\nकिताब\t40\nअपरिचित\t70\n", encoding="utf-8")
            group = lexicon.EvidenceGroup(
                "base", root / "packs" / "base", ("news-a", "talk-b"),
                ({"id": "old", "part": "news", "unigram_table": str(legacy_path), "independence_group": "old-news",
                  "class": "production", "licence_spdx": "CC0-1.0", "register": "news", "attribution": "test",
                  "limits": "", "duty": "", "licence_url": "", "url": "", "title": "an older table"},),
            )
            base = lambda w: w in {"काम", "घर", "पानी"}          # noqa: E731
            listed = lambda w: w in {"किताब", "चिया"}            # noqa: E731
            without, _ = lexicon.load_group(group, base)
            with_rows, used = lexicon.load_group(group, base, listed)
            old_a, old_b = without[-1], with_rows[-1]
            self.assertEqual(old_a.count("किताब"), 0)
            self.assertEqual(old_b.count("किताब"), 40)
            self.assertEqual(old_b.count("अपरिचित"), 0, "a row never brings in a word nobody listed")
            self.assertTrue(old_b.can_observe("किताब"))
            self.assertFalse(old_b.can_observe("चिया"), "a missing row of a listed word is unknown, not zero")
            self.assertTrue(old_b.can_observe("पानी"), "a missing row of a base word is a count of zero")
            self.assertEqual((old_a.word_tokens, old_a.vocabulary, old_a.lidstone), (old_b.word_tokens, old_b.vocabulary, old_b.lidstone))
            self.assertEqual(used["old"]["rows_of_listed_words"], 1)


class PackTest(unittest.TestCase):
    """The licence-separated packs of contract C5, as they are committed."""

    def setUp(self) -> None:
        self.packs_dir = cc.PACKS_DIR
        self.registry = json.loads((self.packs_dir / cc.CORPORA_FILE).read_text(encoding="utf-8"))

    def test_manifests_match_their_folders(self) -> None:
        self.assertEqual(pack_manifests.stale_files(self.packs_dir), [])

    def test_every_table_sits_in_the_pack_of_its_licence_group(self) -> None:
        by_id = {c["id"]: c for c in self.registry["corpora"]}
        for pack in self.registry["packs"]:
            for kind in ("unigrams", "bigrams"):
                for table in sorted((self.packs_dir / pack / kind).glob("*.tsv.gz")):
                    corpus = by_id[table.name[: -len(".tsv.gz")]]
                    self.assertEqual(corpus["pack"], pack, table)
                    self.assertNotEqual(corpus["class"], "internal", table)

    def test_no_share_alike_source_feeds_the_base_or_the_names_pack(self) -> None:
        for pack in ("base", "names"):
            manifest = json.loads((self.packs_dir / pack / pack_manifests.PACK_FILE).read_text(encoding="utf-8"))
            for source in manifest["sources"]:
                self.assertNotIn("SA", source["licence_spdx"].split("-"), source["id"])
                self.assertNotIn("ODbL", source["licence_spdx"], source["id"])

    def test_a_pack_names_licence_text_attribution_sources_and_commands(self) -> None:
        for pack in self.registry["packs"]:
            folder = self.packs_dir / pack
            manifest = json.loads((folder / pack_manifests.PACK_FILE).read_text(encoding="utf-8"))
            self.assertEqual(manifest["id"], pack)
            self.assertTrue(manifest["licence_spdx"] and manifest["version"] and manifest["build"])
            for name in manifest["licence_files"]:
                self.assertGreater((folder / name).stat().st_size, 100, name)
            self.assertTrue((folder / pack_manifests.ATTRIBUTION_FILE).is_file())
            for source in manifest["sources"]:
                self.assertTrue(source["url"].startswith("https://"), source["id"])
                self.assertTrue(source["licence_spdx"] and source["attribution"], source["id"])
                self.assertTrue(
                    source.get("input_sha256") or source.get("inputs_sha256") or source.get("tables"), source["id"]
                )

    def test_recorded_shares_cover_the_packs_of_each_configuration_and_sum_to_one(self) -> None:
        for name, configuration in self.registry["configurations"].items():
            if configuration["internal"]:
                self.assertIsNone(bd.committed_mixture_shares(name, self.packs_dir), name)  # never committed
                continue
            shares = bd.committed_mixture_shares(name, self.packs_dir)
            self.assertEqual(sorted(shares), sorted(configuration["packs"]), name)
            self.assertAlmostEqual(sum(shares.values()), 1.0, places=5)

    def test_development_counts_read_dev_text_only(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            folder = Path(tmp) / "c1"
            folder.mkdir()
            (folder / "dev.txt").write_text("घर छ\nघर <num> ठुलो\n", encoding="utf-8")
            (folder / "train.txt").write_text("पानी पानी पानी\n", encoding="utf-8")
            counts = bd.development_counts(Path(tmp), ["c1", "absent"])
        self.assertEqual(counts, {"c1": {"घर": 2, "छ": 1, "ठुलो": 1}})

    def test_recognition_words_are_recorded_with_their_sources(self) -> None:
        source = {
            "id": "open-list", "title": "An open list", "publisher": "A group", "class": "production",
            "kind": "word-list", "licence": "CC BY 4.0", "licence_url": "https://example.org/l",
            "url": "https://example.org/list", "date": "2026-01-01", "taken": "that a word occurs in it",
            "words": 1200, "words_no_other_source_of_the_list_shows": 7, "uncertain": ["who mined the words"],
            "evidence": "left out of the manifest",
        }
        with tempfile.TemporaryDirectory() as tmp:
            folder = Path(tmp)
            self.assertEqual(pack_manifests.recognition_sources(folder), {})
            (folder / "recognition.json").write_text(json.dumps({
                "list": "recognition_words.tsv.gz", "sha256": "ab", "words": 1200, "rule": "r",
                "what_the_list_holds": "single words", "sources": [source],
            }), encoding="utf-8")
            got = pack_manifests.recognition_sources(folder)
        self.assertEqual((got["list"], got["sha256"], got["words"]), ("recognition_words.tsv.gz", "ab", 1200))
        self.assertNotIn("evidence", got["sources"][0])
        text = pack_manifests.attribution_text({
            "title": "T", "licence_spdx": "X", "licence_note": "n", "vocabulary_sources": [], "sources": [],
            "licence_files": ["L"], "recognition_words": got,
        })
        self.assertIn("## Sources that show the recognition words", text)
        self.assertIn("**An open list** (`open-list`, A group): CC BY 4.0. 1,200 words. <https://example.org/list>", text)
        self.assertIn("who mined the words", text)

    def test_a_recognition_list_names_only_sources_its_pack_may_use(self) -> None:
        allowed = {"base": {"production"}, "open-sa": {"pack"}}
        for pack, classes in allowed.items():
            manifest = json.loads((self.packs_dir / pack / pack_manifests.PACK_FILE).read_text(encoding="utf-8"))
            recognition = manifest.get("recognition_words") or {}
            for source in recognition.get("sources", []):
                self.assertIn(source["class"], classes, (pack, source["id"]))
                if pack == "base":
                    self.assertNotRegex(source["licence"], r"(?i)share.?alike|\bSA\b|ODbL", source["id"])

    def test_a_stale_manifest_is_reported(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            shutil.copytree(self.packs_dir.parent, Path(tmp) / "sources")  # the base pack names a table beside packs/
            copy = Path(tmp) / "sources" / self.packs_dir.name
            self.assertEqual(pack_manifests.stale_files(copy), [])
            with (copy / "names" / "names.tsv.gz").open("ab") as fh:
                fh.write(b"x")
            self.assertEqual(pack_manifests.stale_files(copy), ["names/PACK.json"])


def write_types(path: Path, rows: List[Tuple[str, int, int]], sort: bool = True) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    rows = sorted(rows) if sort else rows
    with gzip.open(path, "wt", encoding="utf-8") as fh:
        for word, count, documents in rows:
            fh.write(f"{word}\t{count}\t{documents}\n")


class AdmissionTest(unittest.TestCase):
    """vocabulary_admission: which sources are read, and where a word goes on which evidence."""

    ENTRIES = frozenset({"घर", "पानी"})
    GRAMMAR_FORMS = frozenset({"घरहरू", "पानीले"})

    def world(self, root: Path, vocab: Dict[str, Tuple[Dict[str, object], List[Tuple[str, int, int]]]]) -> Tuple[Path, Path]:
        packs, vocab_dir = root / "packs", root / "vocab"
        corpora = [
            {"id": "prod-text", "title": "t", "class": "production", "pack": "base", "independence_group": "prod-text",
             "licence_spdx": "CC0-1.0"},
            {"id": "sa-text", "title": "t", "class": "pack", "pack": "open-sa", "independence_group": "wikipedia-web",
             "licence_spdx": "CC-BY-SA-4.0"},
            {"id": "crawl", "title": "t", "class": "internal", "pack": "internal", "independence_group": "wikipedia-web",
             "licence_spdx": "CC0-1.0"},
        ]
        packs.mkdir(parents=True)
        (packs / cc.CORPORA_FILE).write_text(json.dumps({"corpora": corpora}), encoding="utf-8")
        (packs / admission.SOURCES_FILE).write_text(json.dumps({
            "independence_groups": {"wikipedia-web": ["mined-*", "news-*"], "social-media": ["tweets-*"]},
            "default_group_by_register": {"web": "wikipedia-web"},
            "mined_lists": ["mined-*"],
            "excluded": {"left-out": "said so"},
            "excluded_patterns": {"*-dty": "another variety", "*-dev": "evaluation slice"},
            "superseded": {},
        }), encoding="utf-8")
        for source_id, (record, rows) in vocab.items():
            folder = vocab_dir / source_id
            folder.mkdir(parents=True)
            (folder / "SOURCE.json").write_text(json.dumps(dict(record, id=source_id)), encoding="utf-8")
            write_types(folder / "types.tsv.gz", rows)
        return packs, vocab_dir

    def table(self, packs: Path, corpus: str, pack: str, rows: List[Tuple[str, int, int]], internal: Path = None) -> None:
        folder = internal if internal is not None else packs / pack
        write_types(folder / "unigrams" / f"{corpus}.tsv.gz", rows)

    def run_admission(
        self, root: Path, packs: Path, vocab_dir: Path, internal: Path = None, entries: FrozenSet[str] = None
    ) -> Dict[str, Dict[str, Tuple[str, str]]]:
        admission.run(
            vocab_dir, packs, internal, root / "work", self.ENTRIES if entries is None else entries,
            analyse=lambda w: w in self.GRAMMAR_FORMS, canonical=lambda w: w.replace("हरु", "हरू"),
        )
        return {
            "base": lexicon.read_admitted_words(packs / "base" / admission.BASE_LIST),
            "open-sa": lexicon.read_admitted_words(packs / "open-sa" / admission.PACK_LIST),
            "internal": lexicon.read_admitted_words(root / "work" / admission.INTERNAL_LIST),
        }

    LIST = {"class": "production", "kind": "dictionary", "licence": "CC0 1.0"}

    def test_sources_are_read_or_left_out_by_their_record(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            row = [("किताब", 0, 0)]
            packs, vocab_dir = self.world(Path(tmp), {
                "good-list": (self.LIST, row),
                "new-crawl": ({"class": "internal", "kind": "running-text", "register": "web", "licence": "none"}, row),
                "tweets-x": ({"class": "internal", "kind": "running-text", "register": "conversational", "licence": "none"}, row),
                "odbl-names": ({"class": "pack", "kind": "names", "licence": "ODbL 1.0"}, row),
                "sa-list": ({"class": "pack", "kind": "dictionary", "licence": "CC BY-SA 4.0"}, row),
                "bad-class": ({"class": "quarantined", "kind": "dictionary", "licence": "none"}, row),
                "from-quarantine": (dict(self.LIST, also_read="quarantine/some-dump.xml"), row),
                "robot-text": ({"class": "internal", "kind": "generated", "licence": "x"}, row),
                "wiki-dty": (self.LIST, row),
                "wiki-dev": (self.LIST, row),
                "left-out": (self.LIST, row),
                "prod-text": (self.LIST, row),
            })
            self.table(packs, "prod-text", "base", [("किताब", 1, 1)])
            sources, skipped = admission.discover_sources(vocab_dir, packs, None, admission.load_config(packs))
            read = {s.id: s for s in sources}
            self.assertEqual(sorted(read), ["good-list", "new-crawl", "prod-text", "sa-list", "tweets-x"])
            self.assertEqual(read["prod-text"].origin, "count table")
            self.assertEqual(read["good-list"].group, "good-list")          # a group of its own
            self.assertEqual(read["new-crawl"].group, "wikipedia-web")      # web text is one group
            self.assertEqual(read["tweets-x"].group, "social-media")
            reasons = {s["id"]: s["reason"] for s in skipped}
            self.assertIn("no pack is built", reasons["odbl-names"])
            self.assertIn("class 'quarantined'", reasons["bad-class"])
            self.assertIn("quarantined file", reasons["from-quarantine"])
            self.assertIn("program", reasons["robot-text"])
            self.assertEqual(reasons["wiki-dty"], "another variety")
            self.assertEqual(reasons["wiki-dev"], "evaluation slice")
            self.assertEqual(reasons["left-out"], "said so")
            self.assertIn("superseded", reasons["prod-text"])
            self.assertIn("count table not present", reasons["sa-text"])

    def test_a_word_goes_to_the_narrowest_class_scope_that_admits_it(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            crawl = {"class": "internal", "kind": "running-text", "register": "web", "licence": "none"}
            packs, vocab_dir = self.world(root, {
                "list-a": (self.LIST, [("किताब", 0, 0), ("कलम", 0, 0)]),
                "list-b": (self.LIST, [("किताब", 0, 0)]),
                "sa-list": ({"class": "pack", "kind": "dictionary", "licence": "CC BY-SA 4.0"}, [("कलम", 0, 0), ("मेच", 0, 0)]),
                "tweets-x": ({"class": "internal", "kind": "running-text", "register": "conversational", "licence": "none"},
                             [("झ्याप्प", 9, 9), ("ह्याकर", 1, 1)]),
                "news-y": (crawl, [("ह्याकर", 9, 9), ("फुर्सद", 3, 3)]),
            })
            self.table(packs, "prod-text", "base", [("मेच", 6, 3), ("सडक", 6, 3), ("टेबुल", 9, 2)])
            self.table(packs, "sa-text", "open-sa", [("सडक", 2, 2), ("टेबुल", 1, 1)])
            self.table(packs, "crawl", "", [("झ्याप्प", 30, 20), ("फुर्सद", 30, 20), ("ह्याकर", 5, 5)], internal=root / "internal")
            got = self.run_admission(root, packs, vocab_dir, internal=root / "internal")
            self.assertEqual(got["base"], {"किताब": ("open-word-list", "production")})
            self.assertEqual(got["open-sa"], {
                "कलम": ("open-word-list", "production,pack"),          # one production list, one share-alike list
                "मेच": ("second-corpus-group", "production,pack"),     # production text and a share-alike list
                "सडक": ("second-corpus-group", "production,pack"),     # two text groups, one of them share-alike
                "टेबुल": ("second-corpus-group", "production,pack"),   # documents add up over the two corpora
            })
            # Two independent internal groups admit; a crawl and a news collection are one group (फुर्सद).
            self.assertEqual(got["internal"], {
                "झ्याप्प": ("second-corpus-group", "internal"),
                "ह्याकर": ("second-corpus-group", "internal"),
            })

    def test_groups_that_share_text_do_not_confirm_each_other(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            crawl = {"class": "internal", "kind": "running-text", "register": "web", "licence": "none"}
            packs, vocab_dir = self.world(root, {
                "news-y": (crawl, [("ह्याकर", 9, 9)]),
                "mined-a": ({"class": "production", "kind": "word-list", "licence": "CC0"}, [("ह्याकर", 0, 0), ("डाटा", 0, 0)]),
                "mined-b": ({"class": "production", "kind": "word-list", "licence": "CC0"}, [("डाटा", 0, 0)]),
            })
            self.table(packs, "crawl", "", [("ह्याकर", 50, 40)], internal=root / "internal")
            got = self.run_admission(root, packs, vocab_dir, internal=root / "internal")
            self.assertEqual(got, {"base": {}, "open-sa": {}, "internal": {}})

    def test_grammar_forms_joined_endings_and_names(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            packs, vocab_dir = self.world(root, {
                "list-a": (self.LIST, [("घरहरू", 0, 0), ("कलम", 0, 0)]),
                "sa-list": ({"class": "pack", "kind": "dictionary", "licence": "CC BY-SA 4.0"}, [("कलम", 0, 0)]),
            })
            (packs / "names").mkdir()
            with gzip.open(packs / "names" / "names.tsv.gz", "wt", encoding="utf-8") as fh:
                fh.write("पोखरा\twikidata:label\nमहानगर\twikidata:part\n")
            self.table(packs, "prod-text", "base", [
                ("घरमा", 7, 4), ("घरबाट", 2, 2), ("कलमले", 8, 5), ("पोखरा", 5, 3), ("महानगर", 9, 9), ("पानीले", 1, 1),
            ])
            got = self.run_admission(root, packs, vocab_dir)
            self.assertEqual(got["base"], {
                "घरहरू": ("affix-grammar", "production"),             # in a list, generated by the grammar
                "पानीले": ("affix-grammar", "production"),            # one occurrence is enough for a grammar form
                "घरमा": ("joined-ending-on-entry", "production"),     # entry + case ending, counted
                "पोखरा": ("name-list", "production"),                 # a whole label of the names pack
            })
            self.assertNotIn("घरबाट", got["base"])                    # below the count threshold
            self.assertNotIn("महानगर", got["base"])                   # a part of a longer label is not a name
            # कलम is admitted to the share-alike pack, so its form cannot enter the base list on it.
            self.assertEqual(got["open-sa"], {
                "कलम": ("open-word-list", "production,pack"),
                "कलमले": ("joined-ending-on-entry", "production"),
            })

    def test_spellings_that_are_never_admitted(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            words = ["घर", "ज़मीन", "केटाहरु", "क", "गर्दैछ", "किताब"]
            packs, vocab_dir = self.world(root, {
                "list-a": (self.LIST, [(w, 0, 0) for w in words]),
                "list-b": (self.LIST, [(w, 0, 0) for w in words]),
            })
            got = self.run_admission(root, packs, vocab_dir)
            self.assertEqual(sorted(got["base"]), ["किताब"])
            report = json.loads((root / "work" / admission.REPORT_FILE).read_text(encoding="utf-8"))
            self.assertEqual(report["not_admitted"], {
                "already an entry": 1,
                "nukta sign": 1,
                "a repair rule gives another spelling": 1,
                "fails the orthography checks": 1,
                "participle and auxiliary written as one": 1,
            })
            self.assertEqual(report["admitted"]["base"], {"open-word-list": 1, "total": 1})

    def test_a_spelling_twin_stands_only_where_it_is_more_frequent(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            listed = ["पानि", "शीशा", "किताब", "कीताब", "फुल", "फूल", "पानिको", "शिसाले", "र्याली", "आखा", "हरूलाई"]
            packs, vocab_dir = self.world(root, {
                "list-a": (self.LIST, [(w, 0, 0) for w in listed]),
                "list-b": (self.LIST, [(w, 0, 0) for w in ("किताब", "कीताब", "फुल", "फूल", "र्याली", "आखा", "हरूलाई")]),
            })
            self.table(packs, "prod-text", "base", [
                ("पानी", 9, 9), ("पानि", 6, 3), ("पानिको", 8, 4),      # rarer than the entry: held, and its form with it
                ("सिसा", 2, 2), ("शीशा", 20, 5),                      # more frequent than the entry: both stand
                ("शिसाले", 6, 3),                                    # its stem is a twin of an entry and not admitted
                ("किताब", 7, 3), ("कीताब", 6, 3),                    # two new spellings: the more frequent one
            ])
            self.table(packs, "sa-text", "open-sa", [("फूल", 5, 3), ("फुल", 3, 3)])
            got = self.run_admission(root, packs, vocab_dir, entries=frozenset({"पानी", "सिसा", "आँखा"}))
            self.assertEqual(sorted(got["base"]), ["किताब", "शीशा"])
            # फुल and फूल are in the same two lists: nothing separates them until the share-alike counts are read.
            self.assertEqual(sorted(got["open-sa"]), ["फूल"])
            report = json.loads((root / "work" / admission.REPORT_FILE).read_text(encoding="utf-8"))
            self.assertEqual(report["held_after_the_grounds"], {
                # पानि, कीताब, फुल, and आखा: the entry आँखा without its chandrabindu
                "a spelling twin stands and this spelling is not more frequent": 4,
                "its stem is held": 1,
                "its stem is an unadmitted spelling twin of an entry": 1,
                "total": 6,
            })
            self.assertEqual(report["not_admitted"]["starts with a reph"], 1)
            self.assertEqual(report["not_admitted"]["endings written apart from their word"], 1)
            with gzip.open(root / "work" / admission.TWINS_FILE, "rt", encoding="utf-8") as fh:
                status = {cols[1]: cols[2] for cols in (line.rstrip("\n").split("\t") for line in fh) if not cols[0].startswith("#")}
            self.assertEqual(status["पानी"], "entry")
            self.assertEqual(status["पानि"], "held")
            self.assertEqual(status["शीशा"], "admitted to base")
            self.assertEqual(status["फूल"], "admitted to open-sa")

    def test_a_rare_spelling_one_edit_from_a_frequent_word_is_held(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            packs, vocab_dir = self.world(root, {"list-a": (self.LIST, [("अध्यन", 0, 0), ("कलम", 0, 0), ("कमल", 0, 0)])})
            self.table(packs, "prod-text", "base", [
                ("अध्ययन", 400, 90), ("अध्यन", 9, 6),      # one letter left out, 44 times rarer
                ("कलम", 60, 20), ("कमल", 30, 12),          # neighbours of similar frequency: both are words
            ])
            got = self.run_admission(root, packs, vocab_dir, entries=frozenset({"अध्ययन"}))
            self.assertEqual(sorted(got["base"]), ["कमल", "कलम"])
            report = json.loads((root / "work" / admission.REPORT_FILE).read_text(encoding="utf-8"))
            self.assertEqual(report["held_after_the_grounds"], {"a word one edit away is 20 times more frequent": 1, "total": 1})
        one = admission.within_one_edit
        self.assertTrue(one("सरकर", "सरकार") and one("कार्यायल", "कार्यालय") and one("धेरे", "धेरै"))
        self.assertFalse(one("घर", "घर") or one("घर", "घरमा") or one("कलम", "कमला"))
        # Another letter in the same place is another word, unless the two letters sound alike.
        self.assertFalse(one("परिरहेको", "गरिरहेको"))
        self.assertTrue(one("विधालय", "विदालय") and one("घन्टा", "घण्टा"))

    def test_committed_lists_do_not_change_with_internal_sources(self) -> None:
        def lists(root: Path, with_internal: bool) -> Tuple[bytes, bytes]:
            crawl = {"class": "internal", "kind": "running-text", "register": "web", "licence": "none"}
            vocab = {
                "list-a": (self.LIST, [("किताब", 0, 0), ("कीताब", 0, 0), ("अध्यन", 0, 0), ("कलम", 0, 0)]),
                "list-b": (self.LIST, [("किताब", 0, 0), ("कीताब", 0, 0)]),
                "sa-list": ({"class": "pack", "kind": "dictionary", "licence": "CC BY-SA 4.0"}, [("कलम", 0, 0), ("मेच", 0, 0)]),
            }
            if with_internal:
                # Counts that would turn every decision round if they were read for the committed lists.
                vocab["tweets-x"] = (dict(crawl, register="conversational"), [("कीताब", 900, 90), ("अध्यन", 9000, 900), ("मेच", 1, 1)])
            packs, vocab_dir = self.world(root, vocab)
            self.table(packs, "prod-text", "base", [("किताब", 7, 3), ("कीताब", 6, 3), ("अध्ययन", 400, 90), ("अध्यन", 9, 6), ("मेच", 6, 3)])
            self.table(packs, "sa-text", "open-sa", [("मेच", 2, 2)])
            if with_internal:
                self.table(packs, "crawl", "", [("कीताब", 5000, 400), ("अध्यन", 50000, 4000)], internal=root / "internal")
            self.run_admission(root, packs, vocab_dir, internal=root / "internal" if with_internal else None, entries=frozenset({"अध्ययन"}))
            return (packs / "base" / admission.BASE_LIST).read_bytes(), (packs / "open-sa" / admission.PACK_LIST).read_bytes()

        with tempfile.TemporaryDirectory() as one, tempfile.TemporaryDirectory() as two:
            without, with_internal = lists(Path(one), False), lists(Path(two), True)
            self.assertEqual(without, with_internal)
            self.assertEqual(sorted(lexicon.read_admitted_words(Path(one) / "packs" / "base" / admission.BASE_LIST)), ["किताब"])

    def test_twins_are_settled_scope_by_scope(self) -> None:
        twin = admission.Twin
        # An entry with 5 occurrences in the widest scope; the candidate overtakes it only there.
        self.assertEqual(
            admission.resolve_twins([twin("क", 0, (3, 4, 5), True), twin("ख", 0, (3, 4, 9), False)]), {"ख": 2}
        )
        # A grammar form of a wider scope does not hold back a candidate of a narrower one.
        self.assertEqual(
            admission.resolve_twins([twin("क", 1, (0, 9, 9), True), twin("ख", 0, (2, 2, 2), False)]), {"ख": 0}
        )
        self.assertEqual(
            admission.resolve_twins([twin("क", 0, (2, 2, 2), False), twin("ख", 0, (2, 2, 2), False)]), {"क": None, "ख": None}
        )

    def test_same_input_gives_the_same_bytes_and_an_unsorted_table_is_refused(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            packs, vocab_dir = self.world(root, {
                "list-a": (self.LIST, [("किताब", 0, 0), ("कलम", 0, 0)]),
                "list-b": (self.LIST, [("किताब", 0, 0), ("कलम", 0, 0)]),
            })
            self.run_admission(root, packs, vocab_dir)
            first = (packs / "base" / admission.BASE_LIST).read_bytes()
            summary = json.loads((packs / "base" / admission.SUMMARY_FILE).read_text(encoding="utf-8"))
            self.assertEqual([s["id"] for s in summary["sources"]], ["list-a", "list-b"])
            self.assertEqual(summary["classes_read"], ["production"])
            self.run_admission(root, packs, vocab_dir)
            self.assertEqual((packs / "base" / admission.BASE_LIST).read_bytes(), first)
            write_types(vocab_dir / "list-a" / "types.tsv.gz", [("किताब", 0, 0), ("कलम", 0, 0)], sort=False)
            with self.assertRaises(SystemExit):
                self.run_admission(root, packs, vocab_dir)


class VerifierTest(unittest.TestCase):
    """The checks that tie the text lexicon, the binary lexicon, the pairs and the aliases together."""

    def write(self, ne_dir: Path, rows: List[Tuple[str, int, int]], pairs: List[Tuple[str, str, int]], aliases) -> None:
        ne_dir.mkdir(parents=True, exist_ok=True)
        bd.write_tsv(ne_dir / "akshar_ne_v1.tsv", bd.NEPALI_TSV_HEADER, rows)
        bd.write_bigram_tsv(ne_dir / bd.NEPALI_PAIRS_FILE, bd.NEPALI_PAIRS_HEADER, pairs)
        repairs.write_alias_table(ne_dir / bd.NEPALI_ALIASES_FILE, aliases)
        bd.compile_public_nepali_akd(ne_dir)

    def test_consistent_files_pass_and_each_fault_is_reported(self) -> None:
        common = tiers.pack_flags(tiers.TIER_COMMON, 0, 9)
        wrong = tiers.pack_flags(tiers.TIER_MISSPELLING, 0, 0)
        rows = [("घर", 200, common), ("घरहरू", 90, common), (EYELASH_GARYO, 80, common), ("घरहरु", 1, wrong)]
        pairs = [("घर", "घरहरू", 40)]
        aliases = [("गर्यो", EYELASH_GARYO, "eyelash"), ("घरहरु", "घरहरू", "misspelling")]
        with tempfile.TemporaryDirectory() as tmp:
            ne = Path(tmp) / "ne_NP"
            self.write(ne, rows, pairs, aliases)
            self.assertEqual(bd.verify_nepali_side_files(ne), [])
            reader = akd.AkdReader.from_path(ne / "akshar_ne_v1.akd")
            self.assertEqual(reader.lookup_word("घर")[1:], (akd.scale_tsv_frequency(200, 255), common))
            self.assertEqual(reader.lookup_mwe("घर"), [("घरहरू", 40)])

            first = (ne / "akshar_ne_v1.akd").read_bytes()
            bd.compile_public_nepali_akd(ne)
            self.assertEqual((ne / "akshar_ne_v1.akd").read_bytes(), first, "same text files, same binary")

            repairs.write_alias_table(ne / bd.NEPALI_ALIASES_FILE, [("गर्यो", "छैन", "eyelash")])
            self.assertTrue(any("is not an entry" in e for e in bd.verify_nepali_side_files(ne)))
            repairs.write_alias_table(ne / bd.NEPALI_ALIASES_FILE, [("घर", "घरहरू", "variant")])
            self.assertTrue(any("also offered as an entry" in e for e in bd.verify_nepali_side_files(ne)))
            repairs.write_alias_table(ne / bd.NEPALI_ALIASES_FILE, aliases)

            bd.write_bigram_tsv(ne / bd.NEPALI_PAIRS_FILE, bd.NEPALI_PAIRS_HEADER, [("घर", "छैन", 5)])
            self.assertTrue(any("not an entry" in e for e in bd.verify_nepali_side_files(ne)))
            bd.write_bigram_tsv(ne / bd.NEPALI_PAIRS_FILE, bd.NEPALI_PAIRS_HEADER, pairs)

            bd.write_tsv(ne / "akshar_ne_v1.tsv", bd.NEPALI_TSV_HEADER, rows[:2] + [(EYELASH_GARYO, 81, common), rows[3]])
            self.assertTrue(any("does not hold the rows" in e for e in bd.verify_nepali_side_files(ne)))

    def test_flags_outside_the_contract_are_rejected(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            ne = Path(tmp) / "ne_NP"
            self.write(ne, [("घर", 200, tiers.TIER_FRAGMENT << 4)], [], [])
            self.assertTrue(any("without the EXTENDED bit" in e for e in bd.verify_nepali_side_files(ne)))

    def test_foss_only_flag_is_accepted_and_changes_nothing(self) -> None:
        plain = bd.parse_args(["--rebuild-akd-only"])
        flagged = bd.parse_args(["--rebuild-akd-only", "--foss-only"])
        self.assertTrue(flagged.rebuild_akd_only)
        self.assertEqual({k: v for k, v in vars(plain).items() if k != "foss_only"},
                         {k: v for k, v in vars(flagged).items() if k != "foss_only"})
        for name in bd.QUARANTINED_LISTS:
            self.assertFalse((PIPELINE_DIR / "sources" / "nepali_extended" / name).exists())
        source = (PIPELINE_DIR / "build_dictionaries.py").read_text(encoding="utf-8")
        self.assertNotIn("extended_headwords.txt.gz\")", source.replace("QUARANTINED_LISTS", ""))

    def test_mixture_shares_argument(self) -> None:
        self.assertIsNone(bd.parse_mixture_shares(""))
        self.assertEqual(bd.parse_mixture_shares("base=0.7, open-sa=0.3"), {"base": 0.7, "open-sa": 0.3})



class WithdrawnNameSourceTest(unittest.TestCase):
    """A word admitted as a name loses its place when the names pack no longer holds it as a name."""

    def world(self, root: Path) -> Path:
        packs = root / "packs"
        (packs / "names").mkdir(parents=True)
        with gzip.open(packs / "names" / "names.tsv.gz", "wt", encoding="utf-8") as fh:
            fh.write("# akshar-name-words-v1\tword\tevidence kinds\n")
            fh.write("अंसारी\twikidata:person\nअंगिका\twikidata:part\n")
        for pack, name in (("base", admission.BASE_LIST), ("open-sa", admission.PACK_LIST)):
            (packs / pack).mkdir()
            with gzip.open(packs / pack / name, "wt", encoding="utf-8") as fh:
                fh.write("# akshar-admitted-words-v1\n# word\tground\tsource classes that show the word\n")
                fh.write("अंसारी\tname-list\tproduction\n")
                if pack == "open-sa":
                    fh.write("अंगिका\tname-list\tpack\nघलान\tname-list\tpack\nघरमै\taffix-grammar\tpack\n")
            counts = {"name-list": 3, "affix-grammar": 1, "total": 4} if pack == "open-sa" else {"name-list": 1, "total": 1}
            (packs / pack / admission.SUMMARY_FILE).write_text(json.dumps({"admitted": counts}), encoding="utf-8")
        return packs

    def test_a_name_without_a_name_source_is_dropped_and_counted(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            packs = self.world(Path(tmp))
            self.assertEqual(admission.unsupported_name_words(packs), {"base": [], "open-sa": ["अंगिका", "घलान"]})
            dropped = admission.drop_unsupported_name_words(packs)
            self.assertEqual(dropped["open-sa"], ["अंगिका", "घलान"])
            kept = lexicon.read_admitted_words(packs / "open-sa" / admission.PACK_LIST)
            self.assertEqual(sorted(kept), ["अंसारी", "घरमै"])
            record = json.loads((packs / "open-sa" / admission.SUMMARY_FILE).read_text(encoding="utf-8"))
            self.assertEqual(record["admitted"], {"name-list": 1, "affix-grammar": 1, "total": 2})
            self.assertEqual(record["withdrawn_after_the_run"], {"name-list": 2})
            base = json.loads((packs / "base" / admission.SUMMARY_FILE).read_text(encoding="utf-8"))
            self.assertNotIn("withdrawn_after_the_run", base)

    def test_a_second_run_changes_nothing(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            packs = self.world(Path(tmp))
            admission.drop_unsupported_name_words(packs)
            before = (packs / "open-sa" / admission.PACK_LIST).read_bytes()
            self.assertEqual(admission.drop_unsupported_name_words(packs), {"base": [], "open-sa": []})
            self.assertEqual((packs / "open-sa" / admission.PACK_LIST).read_bytes(), before)

    def test_the_committed_lists_hold_no_name_without_a_name_source(self) -> None:
        self.assertEqual(admission.unsupported_name_words(cc.PACKS_DIR), {"base": [], "open-sa": []})

if __name__ == "__main__":
    unittest.main()
