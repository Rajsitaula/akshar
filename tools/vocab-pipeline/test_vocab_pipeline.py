#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Unit tests of the vocabulary pipeline.

    python3 -B -m unittest tools/vocab-pipeline/test_vocab_pipeline.py

The tests build a small data root in a temporary folder. They do not start the JVM: the
morphology table of the small run is written by the test, and the engine itself has its own tests
in ``core/nepali-linguistics``.
"""

from __future__ import annotations

import gzip
import hashlib
import json
import os
import sys
import tempfile
import unittest
from pathlib import Path
from typing import Dict, List, Sequence, Tuple

HERE = Path(__file__).resolve().parent
if str(HERE) not in sys.path:
    sys.path.insert(0, str(HERE))

import vp_attest  # noqa: E402
import vp_calibrate  # noqa: E402
import vp_categories  # noqa: E402
import vp_common as vc  # noqa: E402
import vp_coverage  # noqa: E402
import vp_delta  # noqa: E402
import vp_evaluate  # noqa: E402
import vp_negatives  # noqa: E402
import vp_frequency  # noqa: E402
import vp_manifest  # noqa: E402
import vp_morph  # noqa: E402
import vp_neighbours  # noqa: E402
import vp_normalize as vn  # noqa: E402
import vp_ocr  # noqa: E402
import vp_outputs  # noqa: E402
import vp_properties as vp  # noqa: E402
import vp_registry as vr  # noqa: E402
import vp_report  # noqa: E402
import vp_rules  # noqa: E402
import vp_sample  # noqa: E402
import vp_tiers as vt  # noqa: E402
import vp_variants as vv  # noqa: E402

ZWJ = "\u200d"
ZWNJ = "\u200c"


class Guard(unittest.TestCase):
    def test_excluded_places_are_refused(self) -> None:
        for bad in ("/d/quarantine/x.tsv", "/d/vocab/excluded/thar-surnames/types.tsv.gz", "/d/raw/_excluded/a",
                    "/d/benchmarks/datasets/v3_heldout/a.tsv", "/d/corpus/wiki/test.txt", "/d/corpus/wiki/heldout.bin"):
            with self.assertRaises(vc.ForbiddenPath, msg=bad):
                vc.guard(bad)

    def test_ordinary_places_pass(self) -> None:
        for good in ("/d/corpus/wiki/dev.txt", "/d/corpus/wiki/train.txt", "/d/vocab/sources/a/types.tsv.gz"):
            self.assertEqual(str(vc.guard(good)), good)

    def test_no_tracked_file_of_the_pipeline_names_a_folder_of_one_machine(self) -> None:
        here = Path(__file__).resolve().parent
        for path in sorted(here.iterdir()):
            if path.suffix in (".py", ".md", ".json"):
                text = path.read_text(encoding="utf-8")
                for part in ("/" + "home" + "/", "/" + "Users" + "/", "/" + "mnt" + "/"):
                    self.assertNotIn(part, text, path.name)

    def test_the_kotlin_tools_are_named_by_the_environment_only(self) -> None:
        old = os.environ.pop(vp_morph.KTOOLS_VARIABLE, None)
        try:
            with self.assertRaises(SystemExit):
                vp_morph.default_jar()
            os.environ[vp_morph.KTOOLS_VARIABLE] = "/tools"
            self.assertEqual(str(vp_morph.stdlib()), "/tools/kotlinc/lib/kotlin-stdlib.jar")
        finally:
            os.environ.pop(vp_morph.KTOOLS_VARIABLE, None)
            if old is not None:
                os.environ[vp_morph.KTOOLS_VARIABLE] = old

    def test_every_delivered_column_has_a_note(self) -> None:
        columns = (set(vp.COLUMNS) | set(vp_outputs.PRODUCTION_COLUMNS) | set(vp_outputs.BAND_COLUMNS)
                   | set(vp_outputs.PROPER_COLUMNS) | set(vp_outputs.UNVERIFIED_COLUMNS))
        self.assertEqual(sorted(c for c in columns if c not in vp_manifest.COLUMN_NOTES), [])
        self.assertEqual(sorted(c for c in vp_outputs.QUEUE_COLUMNS if c not in vp_manifest.COLUMN_NOTES
                                and c not in vp_manifest.FILE_NOTES["ambiguous-queue.tsv"]), [])

    def test_wilson_interval(self) -> None:
        lo, hi = vc.wilson(90, 100)
        self.assertAlmostEqual(lo, 0.8256, places=3)
        self.assertAlmostEqual(hi, 0.9448, places=3)
        self.assertEqual(vc.wilson(0, 0), (0.0, 1.0))

    def test_stable_hash_does_not_depend_on_the_process(self) -> None:
        self.assertEqual(vc.stable_hash("घर", "x"), int.from_bytes(hashlib.sha256("x\x00घर".encode()).digest()[:8], "big"))


class Normalization(unittest.TestCase):
    def test_eyelash_and_needed_joiners_are_kept(self) -> None:
        eyelash = "गर" + "\u094d" + ZWJ + "यो"
        self.assertEqual(vn.normalize(eyelash)[0], eyelash)
        self.assertFalse(vn.normalize(eyelash)[1])
        halanta_zwnj = "भविष्यत्" + ZWNJ + "को"
        self.assertEqual(vn.normalize(halanta_zwnj)[0], halanta_zwnj)

    def test_cosmetic_joiners_are_removed_and_counted(self) -> None:
        word, rules = vn.normalize("नेपा" + ZWNJ + "ल")
        self.assertEqual(word, "नेपाल")
        self.assertIn("joiner-cosmetic", rules)
        word, rules = vn.normalize("नेपाल" + ZWJ)
        self.assertEqual(word, "नेपाल")

    def test_a_clean_word_is_not_changed(self) -> None:
        for w in ("नेपाल", "राष्ट्रिय", "हुँदैन", "संसद्", "ज्ञान"):
            self.assertEqual(vn.normalize(w)[0], w)
            self.assertFalse(vn.normalize(w)[1], w)

    def test_mechanical_reasons(self) -> None:
        cases = {
            "abc": "non-devanagari", "नेpal": "mixed-script", "घर2": "digit-inside", "ाघर": "dependent-sign-initial",
            "हाहाहाहाहाहाहाहा": None, "ककककक": "repeated-run", "क्": "lone-consonant-halanta",
        }
        for raw, reason in cases.items():
            word = vn.normalize(raw)[0]
            reasons = [r.split(":")[0] for r in vn.mechanical_reasons(word, raw)]
            if reason is None:
                continue
            self.assertIn(reason, reasons, raw)
        for good in ("नेपाल", "गर्छु", "ॐ", "अ", "श्रीमान्"):
            self.assertFalse(vn.mechanical_reasons(vn.normalize(good)[0], good), good)

    def test_other_languages_in_devanagari_are_not_malformed(self) -> None:
        for w in ("है", "लड़का", "धर्मः", "छथि"):
            self.assertFalse(vn.mechanical_reasons(vn.normalize(w)[0], w), w)

    def test_too_long(self) -> None:
        w = "क" + "ा".join(["म"] * 40)
        self.assertIn("too-long", vn.mechanical_reasons(w, w))


class Registry(unittest.TestCase):
    def test_origin_groups_of_the_policy_file(self) -> None:
        policy = vr.load_policy()
        self.assertEqual(vr.origin_group({"id": "aksharantar-nep"}, policy)[0], "web-crawl")
        self.assertEqual(vr.origin_group({"id": "indiccorp-v2-ne"}, policy)[0], "web-crawl")
        self.assertEqual(vr.origin_group({"id": "wikidata-labels-ne"}, policy)[0], "wikimedia-ne")
        self.assertEqual(vr.origin_group({"id": "wikimedia-newiki-train"}, policy)[0], "wikimedia-ne")
        self.assertEqual(vr.origin_group({"id": "new-source"}, policy)[0], "new-source")
        self.assertEqual(vr.origin_group({"id": "x", "origin_group": {"id": "g"}}, policy)[0], "g")
        for gid, group in policy["origin_groups"].items():
            self.assertTrue(group["reason"], gid)

    def test_every_origin_group_has_a_written_curated_status(self) -> None:
        cur = vr.curation()
        self.assertFalse(set(cur.curated) & set(cur.uncurated))
        for table in (cur.curated, cur.uncurated, cur.uncurated_sources):
            for name, reason in table.items():
                self.assertTrue(reason.strip(), name)
        self.assertLessEqual(set(cur.first_reading), set(cur.uncurated))
        self.assertLessEqual(set(cur.undecided), set(cur.curated))
        source = lambda sid, group, status="used": vr.Source(**{**{f: "" for f in vr.Source._fields}, "id": sid,
                                                              "group": group, "status": status})
        some = sorted(cur.curated)[0], sorted(cur.uncurated)[0]
        vr.check_curation([source("a", some[0]), source("b", some[1])], cur)
        vr.check_curation([source("a", some[0]), source("n", "a-group-nobody-listed", "skipped:class-rejected")], cur)
        with self.assertRaises(RuntimeError) as failed:
            vr.check_curation([source("a", some[0]), source("n", "a-group-nobody-listed")], cur)
        self.assertIn("a-group-nobody-listed", str(failed.exception))
        both = cur._replace(uncurated={**cur.uncurated, some[0]: "listed twice"})
        with self.assertRaises(RuntimeError):
            vr.check_curation([source("a", some[0])], both)
        with self.assertRaises(RuntimeError):
            vr.check_curation([source("a", some[0])], cur._replace(undecided=("a-group-nobody-listed",)))
        # a group can be listed by the digest of its name, where a tracked file must not hold the name
        key = vr.group_digest("a-group-nobody-listed")
        self.assertRegex(key, "^sha256:[0-9a-f]{16}$")
        hidden = cur._replace(uncurated={**cur.uncurated, key: "listed by digest"}, first_reading=(key,))
        named = vr.check_curation([source("a", some[0]), source("n", "a-group-nobody-listed")], hidden)
        self.assertEqual(named.uncurated["a-group-nobody-listed"], "listed by digest")
        self.assertEqual(named.first_reading, ("a-group-nobody-listed",))
        self.assertNotIn(key, named.uncurated)
        for table in (cur.curated, cur.uncurated):
            for name in table:
                if name.startswith("sha256:"):
                    self.assertRegex(name, "^sha256:[0-9a-f]{16}$")

    def test_bulk_distribution(self) -> None:
        policy = {"bulk_distribution": {}}
        self.assertEqual(vr.bulk_distribution({"id": "a", "class": "production"}, policy)[0], "cleared")
        self.assertEqual(vr.bulk_distribution({"id": "a", "class": "internal"}, policy)[0], "unresolved")
        self.assertEqual(vr.bulk_distribution({"id": "a", "class": "internal", "licence": "CC BY-NC 4.0"}, policy)[0],
                         "restricted")
        self.assertEqual(vr.bulk_distribution({"id": "a", "class": "pack", "bulk_distribution": "restricted"}, policy)[0],
                         "restricted")

    def test_status(self) -> None:
        policy = {"held_out": ["wikimedia-newiki-test"]}
        self.assertEqual(vr.status_of({"id": "wikimedia-newiki-test", "class": "pack"}, True, policy),
                         "skipped:held-out-split")
        self.assertEqual(vr.status_of({"id": "a", "class": "quarantined"}, True, policy), "skipped:class-quarantined")
        self.assertEqual(vr.status_of({"id": "a", "class": "rejected"}, True, policy), "skipped:class-rejected")
        self.assertEqual(vr.status_of({"id": "a", "class": "internal", "kind": "generated"}, True, policy),
                         "skipped:machine-generated-text")
        self.assertEqual(vr.status_of({"id": "a", "class": "pack"}, True, policy), "used")
        self.assertTrue(vr.status_of({"id": "a", "class": "pack"}, False, policy).startswith("skipped:no-types-file"))


class Rules(unittest.TestCase):
    def verdicts(self, word: str, rule: str = "-", status: str = "unanalysed") -> Dict[str, str]:
        return dict(vp_rules.results(word, rule, status))

    def test_nasal_class(self) -> None:
        self.assertEqual(self.verdicts("गङ्गा").get("nasal-class"), "P")
        self.assertEqual(self.verdicts("गङ्जा").get("nasal-class"), "V")
        self.assertNotIn("nasal-class", self.verdicts("घर"))

    def test_plural_marker(self) -> None:
        self.assertEqual(self.verdicts("घरहरू").get("plural-haru"), "P")
        self.assertEqual(self.verdicts("घरहरु").get("plural-haru"), "V")

    def test_engine_flags(self) -> None:
        self.assertEqual(self.verdicts("गर्यो", "VERB.PAST:यो@MISSPELT").get("paradigm-spelling"), "V")
        self.assertEqual(self.verdicts("गर्दैछ", "VERB.X@JOINED").get("written-apart"), "V")

    def test_every_rule_cites_the_skill_and_unencoded_rules_say_why(self) -> None:
        for r in vp_rules.RULES:
            self.assertTrue(r.cite and r.statement, r.id)
        self.assertGreaterEqual(len(vp_rules.NOT_ENCODED), 5)
        for name, cite, why in vp_rules.NOT_ENCODED:
            self.assertTrue(name and cite and why)

    def test_encode_round_trip(self) -> None:
        res = [("nasal-class", "P"), ("plural-haru", "V")]
        self.assertEqual(vp_rules.decode(vp_rules.encode(res)), dict(res))
        self.assertEqual(vp_rules.decode("-"), {})


def member(word: str, groups: int = 2, count: int = 10, status: str = "unanalysed", rule: str = "-", stem: str = "-",
           listed: bool = False) -> vv.Member:
    return vv.Member(word, groups, count, status, rule, stem, listed)


class Variants(unittest.TestCase):
    def test_fold_joins_known_variations_only(self) -> None:
        self.assertEqual(vv.fold("ठूलो"), vv.fold("ठुलो"))
        self.assertEqual(vv.fold("शहर"), vv.fold("सहर"))
        self.assertEqual(vv.fold("संसद्"), vv.fold("संसद"))
        self.assertEqual(vv.fold("गए"), vv.fold("गये"))
        self.assertNotEqual(vv.fold("काम"), vv.fold("नाम"))
        self.assertNotEqual(vv.fold("कमल"), vv.fold("कमला"))

    def test_engine_decides_a_mistake_next_to_its_standard_form(self) -> None:
        d = {x.word: x for x in vv.decide([
            member("घरहरु", status="unanalysed", rule="NOUN.PLURAL:हरु@MISSPELT", stem="घर"),
            member("घरहरू", status="form-of-known-root", rule="NOUN.PLURAL:हरू", stem="घर"),
        ])}
        self.assertEqual(d["घरहरु"].status, "misspelling")
        self.assertEqual(d["घरहरु"].target, "घरहरू")
        self.assertEqual(d["घरहरू"].status, "preferred")

    def test_no_rule_means_undecided_and_no_target(self) -> None:
        d = {x.word: x for x in vv.decide([member("दिन", count=5000), member("दीन", count=40)])}
        self.assertEqual({x.status for x in d.values()}, {"undecided"})
        self.assertEqual({x.target for x in d.values()}, {"-"})

    def test_both_accepted_pairs_stay_both(self) -> None:
        d = {x.word: x for x in vv.decide([member("ठूलो"), member("ठुलो")])}
        self.assertEqual({x.status for x in d.values()}, {"accepted-both"})

    def test_support(self) -> None:
        self.assertTrue(vv.is_supported("root-known", "LISTED", True, 0))
        self.assertTrue(vv.is_supported("unanalysed", "-", False, 1))
        self.assertFalse(vv.is_supported("unanalysed", "-", False, 0))
        self.assertFalse(vv.is_supported("unanalysed", "VERB.PAST:यो@MISSPELT", True, 3))


def attest_row(word: str, n_sources: int = 2, n_groups: int = 2, count: int = 20, docs: int = 10, text: int = 2,
               lists: int = 0, lexical: int = 0, strings: int = 0, names: int = 0, bulk: str = "c",
               ocr: int = 0) -> List[str]:
    reg = ",".join(["0"] * len(vc.REGISTERS))
    det = ",".join(["0"] * len(vc.DETAIL_REGISTERS))
    return [word, str(n_sources), str(n_groups), ",".join(str(i) for i in range(n_sources)),
            ",".join(str(i) for i in range(n_groups)), str(count), str(count), str(docs), str(docs), str(text),
            str(lists), str(lexical), str(strings), str(names), "0", "-", "ne", bulk, str(n_groups), reg, reg,
            det, det, det, det, str(ocr), str(0 if ocr and ocr >= n_sources else n_groups)]


def variant_row(word: str, status: str, target: str, kinds: str, anchor: str, anchor_docs: int = 0,
                anchor_text_groups: int = 0, runner_up_docs: int = 0, rule: str = "-") -> List[str]:
    return [word, status, target, kinds, rule, "2", anchor, "k", str(anchor_docs), "1", str(runner_up_docs),
            str(anchor_text_groups), str(anchor_docs), "1", str(runner_up_docs), "0"]


def morph_row(word: str, stem: str = "-", rule: str = "-", status: str = "unanalysed", listed: bool = False,
              stem_groups: int = 0) -> List[str]:
    return [word, stem, rule, status, "1" if listed else "0", str(stem_groups), "0", "-", "0"]


def rec(word: str, a: Sequence[str] = (), m: Sequence[str] = (), v=None, nb=None, ru=None, cat=None, ctx=None,
        ocr=None) -> vp.Rec:
    return vp.Rec(list(a) or attest_row(word), list(m) or morph_row(word), v, nb, ru, cat, ctx, ocr)


MODEL = vp.Model(-2.0, tuple(2.0 * s for s in vp.FEATURE_SIGNS), 0.5, 0.9)


def word_facts(word: str, **kw: object) -> "vt.tiers.WordFacts":
    """The facts of a word in common use (500 occurrences, three origins, 12 per million) unless said otherwise."""
    args = dict(listed=False, count=500, groups=3, per_million=12.0, bound_marker=False, strong_name=False,
                engine_root="", engine_variant=False, starter=False)
    args.update(kw)
    return vt.facts(word, **args)


class Properties(unittest.TestCase):
    def test_features_are_in_range_and_named(self) -> None:
        ctx = ["घर", "500", "200", "180", "40", "300", "480", "5", "0", "0", "15"]
        x = vp.features(rec("घर", a=attest_row("घर", 9, 6, 90000, 50000, lexical=2, names=1, strings=1),
                            m=morph_row("घर", "घर", "LISTED", "root-known", True), ctx=ctx))
        self.assertEqual(len(x), len(vp.FEATURE_NAMES))
        for name, value in zip(vp.FEATURE_NAMES, x):
            self.assertTrue(0.0 <= value <= 1.0, name)
        self.assertEqual(x[vp.FEATURE_NAMES.index("groups")], 1.0)
        self.assertEqual(x[vp.FEATURE_NAMES.index("listed")], 1.0)

    def test_a_count_is_not_a_feature(self) -> None:
        small = vp.features(rec("क", a=attest_row("क", count=3)))
        large = vp.features(rec("क", a=attest_row("क", count=3000000)))
        self.assertEqual(small, large)

    CURATED = frozenset({0, 1})

    def band(self, r: vp.Rec) -> Tuple[str, str]:
        return vp.validity(r, MODEL, vp.spelling(r)[0], self.CURATED)[1:3]

    def test_one_source_does_not_make_a_word_invalid(self) -> None:
        one = rec("घर", a=attest_row("घर", 1, 1, 1, 1, lexical=1), m=morph_row("घर", "घर", "LISTED", "root-known", True))
        self.assertEqual(self.band(one), (vp.BAND_HIGH, "evidence:known-root"))
        hapax = rec("कखग", a=attest_row("कखग", 1, 1, 1, 1))
        self.assertEqual(self.band(hapax)[0], vp.BAND_UNVERIFIED, "kept as unverified, never called invalid")

    def test_frequency_alone_never_validates(self) -> None:
        web = attest_row("कखग", 1, 1, 5000000, 1)
        web[4] = "7"                               # one uncurated origin group
        self.assertEqual(self.band(rec("कखग", a=web))[0], vp.BAND_UNVERIFIED)
        web[7] = "900"                             # many documents, still no sentence context
        self.assertEqual(self.band(rec("कखग", a=web))[0], vp.BAND_UNVERIFIED)
        ctx = ["कखग", "400", "90", "80", "30", "200", "390", "2", "0", "0", "8"]
        self.assertEqual(self.band(rec("कखग", a=web, ctx=ctx)), (vp.BAND_VALID, "evidence:broad-web-in-context"))
        twin = ["कखग", "कखगघ", "900000", "5000000", "one-edit"]
        self.assertEqual(self.band(rec("कखग", a=web, ctx=ctx, nb=twin))[0], vp.BAND_UNVERIFIED)

    def test_curated_evidence(self) -> None:
        two = attest_row("कखग", 2, 2, 2, 2)
        self.assertEqual(self.band(rec("कखग", a=two)), (vp.BAND_HIGH, "evidence:curated-origins"))
        one = attest_row("कखग", 1, 1, 1, 1)
        self.assertEqual(self.band(rec("कखग", a=one))[0], vp.BAND_UNVERIFIED)
        one[7] = "3"
        self.assertEqual(self.band(rec("कखग", a=one)), (vp.BAND_VALID, "evidence:curated-documents"))
        mixed = attest_row("कखग", 2, 2, 2, 1)
        mixed[4] = "0,7"
        self.assertEqual(self.band(rec("कखग", a=mixed)), (vp.BAND_VALID, "evidence:curated-and-another"))
        name = attest_row("कखग", 1, 1, 1, 1, names=1)
        self.assertEqual(self.band(rec("कखग", a=name)), (vp.BAND_VALID, "evidence:name-list"))

    def test_a_known_mistake_is_not_vocabulary_whatever_its_count(self) -> None:
        r = rec("गर्यो", a=attest_row("गर्यो", 9, 6, 900000, 90000, lexical=3),
                m=morph_row("गर्यो", "गर्नु", "VERB.PAST:यो@MISSPELT", "unanalysed", True))
        self.assertEqual(self.band(r), (vp.BAND_NOT_VOCABULARY, "rule:paradigm-spelling"))
        self.assertEqual(vp.spelling(r)[0], vp.S_MISSPELLING)
        j = rec("गर्दैछ", m=morph_row("गर्दैछ", "गर्नु", "VERB.CONT@JOINED", "unanalysed"))
        self.assertEqual(self.band(j), (vp.BAND_NOT_VOCABULARY, "rule:written-apart"))
        self.assertEqual(vp.spelling(j)[0], vp.S_JOINED)

    def test_other_language_needs_a_mark(self) -> None:
        cat = ["है", "other-language", "other-language", "-", "hi", "form:hindi_function_word"]
        self.assertEqual(self.band(rec("है", cat=cat))[0], vp.BAND_OTHER_LANGUAGE)
        self.assertNotEqual(self.band(rec("है"))[0], vp.BAND_OTHER_LANGUAGE)

    def test_spelling_levels(self) -> None:
        supported = rec("राष्ट्रिय", m=morph_row("राष्ट्रिय", "राष्ट्रिय", "LISTED", "root-known", True))
        self.assertEqual(vp.spelling(supported)[0], vp.S_SUPPORTED)
        twin = rec("राष्टिय", nb=["राष्टिय", "राष्ट्रिय", "90000", "400", "one-edit"])
        self.assertEqual(vp.spelling(twin)[0], vp.S_SUSPECT)
        self.assertEqual(vp.spelling(twin)[2], "-", "a suspicion is not an alias")
        self.assertEqual(vp.spelling(rec("टिकटक"))[0], vp.S_UNCHALLENGED)
        v = variant_row("संसद", "accepted-variant", "संसद्", "final-halanta", "संसद", 9, 3, 5, rule="rule halanta-listed")
        self.assertEqual(vp.spelling(rec("संसद", v=v))[:1] + vp.spelling(rec("संसद", v=v))[2:], (vp.S_SECONDARY, "संसद्"))

    def test_the_spread_of_a_cluster_decides_where_no_rule_does(self) -> None:
        # close in documents: undecided, whoever is listed
        v = variant_row("सहर", "undecided", "-", "sibilant", "शहर", anchor_docs=500, anchor_text_groups=5)
        self.assertEqual(vp.spelling(rec("सहर", a=attest_row("सहर", docs=400), v=v))[0], vp.S_UNDECIDED)
        listed = morph_row("सहर", "सहर", "LISTED", "root-known", True)
        self.assertEqual(vp.spelling(rec("सहर", a=attest_row("सहर", docs=400), m=listed, v=v))[0], vp.S_CONTESTED,
                         "a list entry is evidence that the word exists, not of its spelling")
        import tiers
        tier, _, _, held, _ = vp.tier_for(word_facts("सहर", listed=True), vp.S_CONTESTED, False)
        self.assertEqual(tier, tiers.TIER_COMMON, "flagged and queued, but nothing is taken from it")
        self.assertEqual(held, tiers.TIER_UNVERIFIED, "the strict column is what a build that holds it back stores")
        self.assertIn(vp.S_CONTESTED, vp.CORRECT_LEVELS)
        self.assertNotIn(vp.S_CONTESTED, vp.FIRM_LEVELS)
        # far less used than the widest spelling: a weaker variant with an alias to it, listed or not
        v = variant_row("बिकास", "undecided", "-", "ba-va", "विकास", anchor_docs=90000, anchor_text_groups=6)
        for m in (morph_row("बिकास"), morph_row("बिकास", "बिकास", "LISTED", "root-known", True)):
            level, _, target = vp.spelling(rec("बिकास", a=attest_row("बिकास", docs=30), m=m, v=v))
            self.assertEqual((level, target), (vp.S_WEAKER, "विकास"))
        # ... unless the widest spelling is not spread over independent text origins
        thin = variant_row("बिकास", "undecided", "-", "ba-va", "विकास", anchor_docs=90000, anchor_text_groups=1)
        self.assertEqual(vp.spelling(rec("बिकास", a=attest_row("बिकास", docs=30), v=thin))[0], vp.S_UNDECIDED)
        # ... or two independent lists compiled by people hold the rare spelling: it may be a word of its own
        v = variant_row("दीन", "undecided", "-", "i-ii", "दिन", anchor_docs=90000, anchor_text_groups=6)
        level, _, target = vp.spelling(rec("दीन", a=attest_row("दीन", docs=30, lexical=2), v=v))
        self.assertEqual((level, target), (vp.S_CONTESTED, "-"), "a rare word is not thereby a wrong spelling")
        # the widest spelling is not declared correct by its spread; it keeps the support it has
        v = variant_row("विकास", "undecided", "-", "ba-va", "विकास", 90000, 6, runner_up_docs=30)
        self.assertEqual(vp.spelling(rec("विकास", a=attest_row("विकास", docs=90000), v=v))[0], vp.S_UNCHALLENGED)
        close = variant_row("शहर", "undecided", "-", "sibilant", "शहर", 500, 5, runner_up_docs=400)
        self.assertEqual(vp.spelling(rec("शहर", a=attest_row("शहर", docs=500), v=close))[0], vp.S_UNDECIDED)
        listed = morph_row("शहर", "शहर", "LISTED", "root-known", True)
        self.assertEqual(vp.spelling(rec("शहर", a=attest_row("शहर", docs=500), m=listed, v=close))[0], vp.S_SUPPORTED)

    def test_a_weaker_variant_is_kept_out_of_the_bands_a_dictionary_is_built_from(self) -> None:
        v = variant_row("बिकास", "undecided", "-", "ba-va", "विकास", anchor_docs=90000, anchor_text_groups=6)
        r = rec("बिकास", a=attest_row("बिकास", 1, 1, 30, 30), v=v)
        self.assertEqual(self.band(r)[0], vp.BAND_UNVERIFIED, "kept, not deleted and not called invalid")
        self.assertIn(vp.S_WEAKER, vp.UNCLEAN_LEVELS)
        self.assertNotIn(vp.S_WEAKER, vp.CORRECT_LEVELS)

    def test_scanned_text_alone_is_no_evidence_for_a_spelling(self) -> None:
        only = attest_row("कखग", 1, 1, 1, 1, ocr=1)
        self.assertEqual(vp.spelling(rec("कखग", a=only))[0], vp.S_OCR)
        self.assertEqual(self.band(rec("कखग", a=only)), (vp.BAND_UNVERIFIED, "rule:ocr-text-only"))
        many = attest_row("कखग", 2, 2, 500, 90, ocr=2)
        self.assertEqual(self.band(rec("कखग", a=many)), (vp.BAND_UNVERIFIED, "rule:ocr-text-only"),
                         "two scanned books are still scanned text")
        twin = ["कखग", "कखघ", "90000", "1", "ग>घ", "1"]
        level, evidence, target = vp.spelling(rec("कखग", a=only, ocr=twin))
        self.assertEqual((level, target), (vp.S_SUSPECT, "-"), "a suspicion is not an alias")
        self.assertIn("confusion table", evidence)
        # a word the engine knows is not made doubtful by where it was seen
        known = rec("घर", a=attest_row("घर", 1, 1, 1, 1, ocr=1), m=morph_row("घर", "घर", "LISTED", "root-known", True))
        self.assertEqual(vp.spelling(known)[0], vp.S_SUPPORTED)
        self.assertEqual(self.band(known), (vp.BAND_HIGH, "evidence:known-root"))
        # seen in scanned text and elsewhere: the other source carries it
        both = attest_row("कखग", 2, 2, 2, 2, ocr=1)
        self.assertEqual(self.band(rec("कखग", a=both)), (vp.BAND_HIGH, "evidence:curated-origins"))

    def test_the_web_crawls_are_not_a_second_origin(self) -> None:
        mixed = attest_row("कखग", 2, 2, 2, 1)
        mixed[4] = "0,7"
        band = lambda a, web: vp.validity(rec("कखग", a=a), MODEL, vp.S_UNCHALLENGED, self.CURATED, web)[1:3]
        self.assertEqual(band(mixed, 9), (vp.BAND_VALID, "evidence:curated-and-another"))
        self.assertEqual(band(mixed, 7)[0], vp.BAND_UNVERIFIED, "a crawl holds copies of text published elsewhere")
        mixed[7] = "3"
        self.assertEqual(band(mixed, 7), (vp.BAND_VALID, "evidence:curated-documents"))

    def test_an_origin_of_as_spoken_forms_counts_for_recognition_only(self) -> None:
        one = attest_row("चैँ", 2, 1, 2, 2)        # one curated origin with two documents ...
        one[3], one[4] = "0,5", "0"                # ... and source 5, a list of as-spoken forms of origin 9
        spoken = vp.Spoken.__new__(vp.Spoken)
        spoken.group = {5: 9, 6: 0}
        self.assertEqual(spoken.origins(one), 1)
        own = list(one)
        own[3] = "0,6"                             # the list belongs to an origin the word has already
        self.assertEqual(spoken.origins(own), 0)
        self.assertEqual(spoken.origins(attest_row("घर")), 0)
        nothing = vp.Spoken.__new__(vp.Spoken)
        nothing.group = {}
        self.assertEqual(nothing.origins(one), 0, "a run without such a source reads as every run before")
        r, U = rec("चैँ", a=one), vp.S_UNCHALLENGED
        self.assertEqual(vp.validity(r, MODEL, U, self.CURATED, 7)[1], vp.BAND_UNVERIFIED)
        first = vp.validity(r, MODEL, U, self.CURATED, 7, spoken.origins(one))
        self.assertEqual(first[1:3], (vp.BAND_VALID, "evidence:curated-and-another"), "the first reading: recognition")
        strict = vp.evidence_band(r, U, self.CURATED, 7, 1, 2)
        self.assertEqual(strict[0], vp.BAND_UNVERIFIED, "the strict reading is never given the origin")
        self.assertEqual(vp.eligibility(True, False, U, "-"), (vp.E_CANDIDATE, vp.E_NO, vp.K_NONE),
                         "recognised, never suggested, never what a correction names")
        import inspect
        self.assertNotIn("spoken", inspect.signature(vp.StrictReader.one).parameters)
        self.assertNotIn("spoken", inspect.getsource(vp.StrictReader))

    def test_the_strict_reading_counts_documents_inside_curated_sources(self) -> None:
        one = attest_row("कखग", 3, 3, 3, 3)
        one[4] = "0,7,8"                           # one curated origin and two that are not
        first = vp.evidence_band(rec("कखग", a=one), vp.S_UNCHALLENGED, self.CURATED, 7)
        self.assertEqual(first, (vp.BAND_VALID, "evidence:curated-and-another"))
        alone = attest_row("कखग", 2, 2, 3, 3)
        alone[4] = "0,7"                           # one curated origin and the web crawls
        band = lambda docs, n=1, a=alone, ctx=None: vp.evidence_band(
            rec("कखग", a=a, ctx=ctx), vp.S_UNCHALLENGED, self.CURATED, 7, n, docs)
        self.assertEqual(vp.evidence_band(rec("कखग", a=alone), vp.S_UNCHALLENGED, self.CURATED, 7),
                         (vp.BAND_VALID, "evidence:curated-documents"), "three documents wherever they are")
        self.assertEqual(band(1)[0], vp.BAND_UNVERIFIED, "one document in the curated origin and two in a crawl")
        self.assertEqual(band(2)[0], vp.BAND_UNVERIFIED)
        self.assertEqual(band(3), (vp.BAND_VALID, "evidence:curated-documents"), "one curated source is enough")
        self.assertEqual(band(3, 0)[0], vp.BAND_UNVERIFIED, "the origin is not curated in the strict reading")
        # a word that the curated route does not take is judged like a word of uncurated text
        wide = list(alone)
        wide[7] = "900"
        ctx = ["कखग", "400", "90", "80", "30", "200", "390", "2", "0", "0", "8"]
        self.assertEqual(band(1, 1, wide, ctx), (vp.BAND_VALID, "evidence:broad-web-in-context"))
        self.assertEqual(band(1, 1, wide)[0], vp.BAND_UNVERIFIED)
        # the strict reading never validates what the first does not, and never ranks a word higher
        order = {vp.BAND_UNVERIFIED: 0, vp.BAND_VALID: 1, vp.BAND_HIGH: 2}
        for groups in ("0", "0,1", "0,7", "7", "7,8", "0,8"):
            for docs in (1, 3, 30):
                for context in (None, ctx):
                    a = attest_row("कखग", len(groups.split(",")), len(groups.split(",")), docs, docs)
                    a[4] = groups
                    r = rec("कखग", a=a, ctx=context)
                    loose = vp.evidence_band(r, vp.S_UNCHALLENGED, self.CURATED, 7)[0]
                    curated = sum(1 for g in groups.split(",") if int(g) in self.CURATED)
                    for n in range(curated + 1):
                        for inside in range(0, docs + 1, max(1, docs // 3)):
                            tight = vp.evidence_band(r, vp.S_UNCHALLENGED, self.CURATED, 7, n, inside)[0]
                            self.assertLessEqual(order[tight], order[loose], (groups, docs, n, inside))

    def test_an_older_spelling_is_a_candidate_for_an_accepted_alternative_and_not_a_mistake(self) -> None:
        self.assertEqual(vp.alternative(vp.S_WEAKER, "vowel-length"), vp.ALT_CANDIDATE)
        self.assertEqual(vp.alternative(vp.S_WEAKER, "nasal,sibilant"), vp.ALT_CANDIDATE)
        self.assertEqual(vp.alternative(vp.S_WEAKER, "ba-va,ya-e"), vp.ALT_WEAKER, "one class is not a named one")
        self.assertEqual(vp.alternative(vp.S_WEAKER, "-"), vp.ALT_WEAKER)
        self.assertEqual(vp.alternative(vp.S_BOTH, "vowel-length"), vp.ALT_ACCEPTED)
        self.assertEqual(vp.alternative(vp.S_SECONDARY, "nasal"), vp.ALT_ACCEPTED)
        self.assertEqual(vp.alternative(vp.S_UNDECIDED, "nasal"), vp.ALT_OPEN)
        self.assertEqual(vp.alternative(vp.S_CONTESTED, "ya-e"), vp.ALT_OPEN)
        self.assertEqual(vp.alternative(vp.S_MISSPELLING, "vowel-length"), vp.ALT_MISTAKE)
        self.assertEqual(vp.alternative(vp.S_SUSPECT, "-"), vp.ALT_NONE, "a suspicion is neither")
        self.assertEqual(vp.alternative(vp.S_SUPPORTED, "-"), vp.ALT_NONE)
        import vp_variants
        self.assertLessEqual(vp.ALTERNATIVE_CLASSES, set(vp_variants.FEATURE_NAMES))

    def test_the_strict_band_of_a_form_follows_the_strict_band_of_its_stem(self) -> None:
        m = morph_row("कखगको", "कखग", "NOUN.GEN:को", "form-of-unknown-root")
        none = (vp.BAND_UNVERIFIED, "no-positive-evidence-yet")
        stem = lambda strict: ["कखग", vp.BAND_VALID, vp.S_UNCHALLENGED, strict]
        self.assertEqual(vp.with_stem_strict(m, *none, vp.S_UNCHALLENGED, stem(vp.BAND_VALID)),
                         (vp.BAND_VALID, "evidence:form-of-validated-stem"))
        self.assertEqual(vp.with_stem_strict(m, *none, vp.S_UNCHALLENGED, stem("-")), none)
        self.assertEqual(vp.with_stem_strict(m, *none, vp.S_UNDECIDED, stem(vp.BAND_VALID)), none)
        self.assertEqual(vp.with_stem_strict(m, *none, vp.S_UNCHALLENGED, None), none)

    # ----- run r3e: the strict rules for lists, the revised spelling step, the eligibilities -----

    @staticmethod
    def facts(**kw: object) -> vp.ListFacts:
        base = dict(n_lexical=1, n_names=0, second=False, open_list=False, doubted=False)
        base.update(kw)
        return vp.ListFacts(**base)        # type: ignore[arg-type]

    def test_a_list_alone_does_not_validate_in_the_strict_reading(self) -> None:
        U = vp.S_UNCHALLENGED
        only = rec("कखग", a=attest_row("कखग", 1, 1, 0, 0, text=0, lexical=1))
        listed = (vp.BAND_VALID, "evidence:lexical-list")
        self.assertEqual(vp.evidence_band(only, U, self.CURATED, 7), listed, "the first reading: a list validates")
        strict = lambda r, **kw: vp.evidence_band(r, U, self.CURATED, 7, 0, 0, self.facts(**kw))
        self.assertEqual(strict(only), listed, "no rule asked for: as before")
        self.assertEqual(strict(only, second=True), (vp.BAND_UNVERIFIED, "no-positive-evidence-yet"),
                         "kept as unverified with its evidence, never deleted")
        in_text = rec("कखग", a=attest_row("कखग", 2, 2, 1, 1, text=1, lexical=1))
        self.assertEqual(strict(in_text, second=True), listed, "one occurrence in running text is enough")
        self.assertEqual(strict(only, second=True, n_lexical=2), listed, "or a second independent list")
        self.assertEqual(strict(only, second=True, n_names=1), listed, "a name list is a list")
        entry = rec("कखग", a=attest_row("कखग", 1, 1, 0, 0, text=0, lexical=1),
                    m=morph_row("कखग", "कखग", "LISTED", "root-known", True))
        self.assertEqual(strict(entry, second=True, open_list=True)[1], "evidence:known-root",
                         "the open list and one more list are two lists")
        alone = rec("कखग", a=attest_row("कखग", 1, 1, 0, 0, text=0), m=morph_row("कखग", "कखग", "LISTED", "root-known", True))
        self.assertEqual(strict(alone, n_lexical=0)[1], "evidence:known-root")
        self.assertEqual(strict(alone, n_lexical=0, open_list=True)[0], vp.BAND_UNVERIFIED,
                         "an entry of the open list is a list entry")
        # no list validates a spelling that the revised step doubts; edited text of two origins still does
        wide = rec("बिचार", a=attest_row("बिचार", 3, 3, 900, 300, text=3, lexical=1),
                   m=morph_row("बिचार", "बिचार", "LISTED", "root-known", True))
        self.assertEqual(vp.evidence_band(wide, vp.S_WEAKER, self.CURATED, 7, 2, 300,
                                          self.facts(open_list=True, doubted=True)),
                         (vp.BAND_VALID, "evidence:curated-origins"))
        self.assertEqual(vp.evidence_band(wide, vp.S_WEAKER, self.CURATED, 7, 0, 0,
                                          self.facts(open_list=True, doubted=True))[0], vp.BAND_UNVERIFIED)

    def test_template_forms_and_bot_labels_are_not_counted_as_list_entries(self) -> None:
        source = lambda i, sid, evidence, group: vr.Source(**{**{f: "" for f in vr.Source._fields}, "index": i,
                                                              "id": sid, "status": "used", "evidence": evidence,
                                                              "group": "g%d" % group, "group_index": group})
        sources = [source(0, "dict-a", "lexical", 0), source(1, "templates", "lexical", 1),
                   source(2, "gazetteer", "names", 2), source(3, "labels", "names", 3), source(4, "news", "text", 4)]
        lists = vp.Lists(sources, vr.ListRules({"templates": "forms by templates"}, {"labels": "labels by programs"}))
        a = attest_row("कखगको", 5, 5, lexical=2, names=2)
        self.assertEqual((lists.lexical_without_templates(a), lists.names_without_bots(a)), (1, 1))
        a[3] = "1,3,4"
        a[11], a[13] = "1", "1"
        self.assertEqual((lists.lexical_without_templates(a), lists.names_without_bots(a)), (0, 0))
        rules = vr.list_rules()
        self.assertTrue(rules.template_form_sources and rules.bot_label_sources, "the policy file names them")

        class Stub:
            first = frozenset({0})

            @staticmethod
            def strict_origins(row: Sequence[str]) -> int:
                return 0

        reader = vp.StrictReader(Stub(), 7, lists)        # type: ignore[arg-type]
        form = rec("कखगको", a=a, m=morph_row("कखगको", "कखग", "NOUN.GEN:को", "form-of-unknown-root"))
        steps = dict(zip(vp.STEPS, (s[0] for s in reader.all(form, vp.S_UNCHALLENGED, vp.S_UNCHALLENGED, 0, False))))
        self.assertEqual(steps["r3d"], vp.BAND_VALID)
        self.assertEqual(steps["a"], vp.BAND_VALID, "it occurs in running text")
        self.assertEqual(steps["b"], vp.BAND_VALID, "without the template list a name list still holds it")
        self.assertEqual(steps["all"], vp.BAND_UNVERIFIED, "neither the template list nor the bot labels count")
        headword = rec("कखग", a=a, m=morph_row("कखग"))
        self.assertEqual(reader.all(headword, vp.S_UNCHALLENGED, vp.S_UNCHALLENGED, 0, False)[2][1],
                         "evidence:lexical-list", "a word the engine does not read as a form is a headword")
        # the short way through the readings gives what asking every reading gives
        levels = (vp.S_UNCHALLENGED, vp.S_SUPPORTED, vp.S_WEAKER, vp.S_SUSPECT, vp.S_UNDECIDED, vp.S_MISSPELLING,
                  vp.S_SECONDARY)
        morphs = (morph_row("क"), morph_row("क", "क", "LISTED", "root-known", True),
                  morph_row("क", "ख", "NOUN.GEN:को", "form-of-known-root"),
                  morph_row("क", "ख", "NOUN.GEN:को", "form-of-unknown-root"),
                  morph_row("क", "ख", "NOUN.PL:हरु@MISSPELT"))
        checked = 0
        for m in morphs:
            for srcs in ("0", "1", "3", "4", "0,1", "1,3", "1,4", "0,3,4", "2,3"):
                idx = [int(x) for x in srcs.split(",")]
                row = attest_row("क", len(idx), len(idx), 5, 5, text=int(4 in idx),
                                 lexical=len({i for i in idx if i < 2}), names=len({i for i in idx if i in (2, 3)}))
                row[3] = row[4] = srcs
                for level in levels:
                    for revised in levels:
                        for accepted in (False, True):
                            r = rec("क", a=row, m=m)
                            short = reader.all(r, level, revised, 0, accepted)
                            full = [reader.one(r, rules, level, revised, 0, accepted) for rules in vp.STEP_RULES]
                            self.assertEqual(short, full, (m[2], m[3], srcs, level, revised, accepted))
                            checked += 1
        self.assertGreater(checked, 4000)

    def test_the_short_u_plural_marker_is_an_accepted_alternative_by_the_owners_ruling(self) -> None:
        ruling = vp_rules.RULING_BY_RULE["plural-haru"]
        self.assertEqual((ruling.date, ruling.source), ("2026-12-25", "owner ruling 2026-12-25"))
        for word, rule, standard in (("घरहरु", "NOUN.PL:हरु@MISSPELT", "घरहरू"),
                                     ("घरहरुको", "NOUN.PL.GEN:हरु+को@MISSPELT", "घरहरूको"), ("हरु", "", "हरू")):
            self.assertEqual(vp_rules.plural_standard(word, rule), standard)
        self.assertIsNone(vp_rules.plural_standard("घरहरू"))
        self.assertIsNone(vp_rules.plural_standard("गर्यो", "VERB.PAST:यो@MISSPELT"))
        ru = lambda w, rule="": [w, vp_rules.encode(vp_rules.results(w, rule, ""))]
        r = rec("घरहरु", m=morph_row("घरहरु", "घर", "NOUN.PL:हरु@MISSPELT"), ru=ru("घरहरु", "NOUN.PL:हरु@MISSPELT"))
        first = vp.spelling(r)
        self.assertEqual(first[0], vp.S_MISSPELLING, "the first reading keeps what it said")
        level, evidence, standard, revision = vp.spelling_revised(r, first, None, {})
        self.assertEqual((level, standard, revision), (vp.S_SECONDARY, "घरहरू", vp.R_RULING))
        self.assertIn("owner ruling 2026-12-25", evidence)
        self.assertEqual(vp.orthography(level, revision), vp.O_ALTERNATIVE)
        self.assertEqual(vp.ruled(r, vp.BAND_VALID, "evidence:curated-origins")[0], vp.BAND_NOT_VOCABULARY)
        self.assertEqual(vp.ruled(r, vp.BAND_VALID, "evidence:curated-origins", True)[0], vp.BAND_VALID)
        # the engine's own label for the same forms gives the same row, in both readings
        self.assertTrue(vp_morph.engine_alternative("NOUN.PLURAL:हरु@ALTERNATIVE"))
        self.assertFalse(vp_morph.engine_alternative("NOUN.PL:हरु@MISSPELT"))
        self.assertEqual(vp_morph.spelling_flag("NOUN.PLURAL:हरु@ALTERNATIVE"), "MISSPELT")
        named = rec("घरहरु", m=morph_row("घरहरु", "घर", "NOUN.PLURAL:हरु@ALTERNATIVE"),
                    ru=ru("घरहरु", "NOUN.PLURAL:हरु@ALTERNATIVE"))
        self.assertEqual(vp.spelling(named)[0], first[0])
        self.assertEqual(vp.spelling_revised(named, vp.spelling(named), None, {})[::2], (level, standard))
        self.assertEqual(vp.ruled(named, vp.BAND_VALID, "evidence:curated-origins")[0], vp.BAND_NOT_VOCABULARY)
        self.assertEqual(vp_rules.plural_standard("ऊहरु", "PRON.PLURAL:हरु@ALTERNATIVE"), "ऊहरू", "a short stem")
        # an accepted alternative of the engine that no ruling names stops the run: it is never called a mistake
        unnamed = rec("कखग", m=morph_row("कखग", "कख", "NOUN.X:ग@ALTERNATIVE"))
        with self.assertRaises(RuntimeError):
            vp.spelling_revised(unnamed, vp.spelling(unnamed), None, {})
        # another mistake in the same word is still a mistake
        both = rec("सम्बंधहरु", ru=ru("सम्बंधहरु"))
        if "nasal-class" in vp.rule_violations(both.ru):
            self.assertEqual(vp.spelling_revised(both, vp.spelling(both), None, {})[0], vp.S_MISSPELLING)
        other = rec("गर्यो", m=morph_row("गर्यो", "गर्नु", "VERB.PAST:यो@MISSPELT"))
        self.assertEqual(vp.spelling_revised(other, vp.spelling(other), None, {})[0], vp.S_MISSPELLING)

    def test_the_revised_spelling_step_reads_lists_and_twins_and_guesses_nothing(self) -> None:
        # a member of a cluster, ten times less used, and edited lists hold the widest spelling and fewer hold it
        v = variant_row("बिचार", "undecided", "-", "ba-va", "विचार", anchor_docs=1100, anchor_text_groups=5)
        v[15] = "7"
        r = rec("बिचार", a=attest_row("बिचार", docs=100, lexical=3), v=v)
        first = vp.spelling(r)
        self.assertEqual(first[0], vp.S_CONTESTED)
        self.assertEqual(vp.spelling_revised(r, first, None, {})[:1] + vp.spelling_revised(r, first, None, {})[2:],
                         (vp.S_WEAKER, "विचार", vp.R_CLUSTER))
        v[15] = "3"
        self.assertEqual(vp.spelling_revised(r, first, None, {})[3], vp.R_NONE, "as many lists hold it: open")
        v[15], v[12] = "7", "500"
        self.assertEqual(vp.spelling_revised(r, first, None, {})[3], vp.R_NONE, "five to one is not far ahead")
        # a list entry that is no form, one sign away from a word that more lists hold
        r = rec("नया", a=attest_row("नया", lexical=1))
        first = vp.spelling(r)
        self.assertEqual(first[0], vp.S_SUPPORTED, "one list holds it, so the first reading never met its twin")
        self.assertEqual(vp_neighbours.slip_class("नया", "नयाँ", "one-edit"), vp_neighbours.SLIP_SIGN)
        twin = ["नया", "नयाँ", "90000", "400", vp_neighbours.SLIP_SIGN, "6"]
        level, _, standard, revision = vp.spelling_revised(r, first, twin, {})
        self.assertEqual((level, standard, revision), (vp.S_SUSPECT, "नयाँ", vp.R_LIST_TWIN))
        self.assertEqual(vp.orthography(level, revision), vp.O_CANDIDATE, "a candidate, not a confirmed mistake")
        self.assertEqual(vp.spelling_revised(r, first, twin[:5] + ["1"], {})[3], vp.R_NONE)
        # an entry of the open list is left alone: a headword is not a slip that lists repeat
        listed = rec("नया", a=attest_row("नया", lexical=1), m=morph_row("नया", listed=True))
        self.assertEqual(vp.spelling_revised(listed, vp.spelling(listed), twin, {})[3], vp.R_NONE)
        # a conjunct member is no slip here: the word one member away is too often another word (run r3e)
        for word, other in (("तर्क", "तर"), ("कर्म", "कम"), ("स्तर", "तर"), ("राष्टिय", "राष्ट्रिय")):
            r = rec(word, a=attest_row(word, lexical=1))
            first = vp.spelling(r)
            self.assertEqual(vp_neighbours.slip_class(word, other, "one-edit"), vp_neighbours.SLIP_CONJUNCT, word)
            away = [word, other, "900000", "400", vp_neighbours.SLIP_CONJUNCT, "6"]
            self.assertEqual(vp.spelling_revised(r, first, away, {}), first + (vp.R_NONE,), word)
        # an unsupported word whose undecided cluster hid a twin one sign away
        v = variant_row("सविधान", "undecided", "-", "nasal", "सविधान", 400, 3, runner_up_docs=100)
        r = rec("सविधान", a=attest_row("सविधान", docs=400), v=v, nb=["सविधान", "संविधान", "900000", "400", "one-edit"])
        first = vp.spelling(r)
        self.assertEqual(first[0], vp.S_UNDECIDED)
        self.assertEqual(vp.spelling_revised(r, first, None, {})[2:], ("संविधान", vp.R_HIDDEN_TWIN))
        r = rec("बयाना", a=attest_row("बयाना", docs=400), v=variant_row("बयाना", "undecided", "-", "nasal", "बयाना", 400, 3, 100),
                nb=["बयाना", "बयान", "900000", "400", "one-edit"])
        self.assertEqual(vp.spelling_revised(r, vp.spelling(r), None, {})[3], vp.R_NONE,
                         "one letter more is as often another word")
        self.assertEqual(vp_neighbours.slip_class("सविधान", "संविधान"), vp_neighbours.SLIP_SIGN)
        self.assertEqual(vp_neighbours.slip_class("परिवरतन", "परिवर्तन"), vp_neighbours.SLIP_SIGN)
        self.assertEqual(vp_neighbours.slip_class("राष्टिय", "राष्ट्रिय"), vp_neighbours.SLIP_CONJUNCT)
        self.assertEqual(vp_neighbours.slip_class("विधालय", "विद्यालय", "sound-alike"), vp_neighbours.SLIP_SOUND)
        self.assertEqual(vp_neighbours.slip_class("बयाना", "बयान"), vp_neighbours.SLIP_OTHER)
        self.assertFalse(vp_neighbours.narrow_slip("बयाना", "बयान", "बयान"))
        # an as-spoken form with the form transcribers wrote for it
        r = rec("चैँ")
        level, _, standard, revision = vp.spelling_revised(r, vp.spelling(r), None, {"चैँ": "चाहिँ"})
        self.assertEqual((level, standard, vp.orthography(level, revision)), (vp.S_SECONDARY, "चाहिँ", vp.O_COLLOQUIAL))
        written = rec("आफैँ", a=attest_row("आफैँ", lexical=2))
        self.assertEqual(vp.spelling_revised(written, vp.spelling(written), None, {"आफैँ": "आफै"})[3], vp.R_NONE,
                         "two edited lists hold it: a written word of its own")
        self.assertEqual(vp.orthography(vp.S_UNDECIDED, vp.R_NONE), vp.O_OPEN, "where the evidence cannot tell: open")
        self.assertNotIn(vp.O_HISTORICAL, set(vp._ORTHOGRAPHY_OF.values()), "no source marks an older orthography")

    def test_recognition_suggestion_and_correction_are_read_apart(self) -> None:
        e = vp.eligibility
        self.assertEqual(e(True, True, vp.S_SUPPORTED, "-"), (vp.E_YES, vp.E_YES, vp.K_TARGET))
        self.assertEqual(e(True, True, vp.S_SECONDARY, "घरहरू"), (vp.E_YES, vp.E_SECONDARY, vp.K_EXPLICIT),
                         "recognised, never preferred, never replaced unasked")
        self.assertEqual(e(False, True, vp.S_SECONDARY, "घरहरू")[0], vp.E_YES)
        self.assertEqual(e(True, True, vp.S_CONTESTED, "-"), (vp.E_YES, vp.E_DOUBTED, vp.K_NONE))
        self.assertEqual(e(True, True, vp.S_WEAKER, "विचार"), (vp.E_YES, vp.E_NO, vp.K_OFFER),
                         "a candidate stays recognisable; its standard form may be offered, not applied")
        self.assertEqual(e(True, False, vp.S_SUSPECT, "राष्ट्रिय"), (vp.E_CANDIDATE, vp.E_NO, vp.K_OFFER))
        self.assertEqual(e(True, False, vp.S_UNCHALLENGED, "-"), (vp.E_CANDIDATE, vp.E_NO, vp.K_NONE),
                         "a word only the first reading validates is recognisable and never a correction target")
        self.assertEqual(e(True, True, vp.S_MISSPELLING, "गर्‍यो"), (vp.E_NO, vp.E_NO, vp.K_AUTO),
                         "only a confirmed mistake leaves the recognition list and may be replaced unasked")
        self.assertEqual(e(False, False, vp.S_UNCHALLENGED, "-"), (vp.E_NO, vp.E_NO, vp.K_NONE))
        self.assertEqual(vp.step_keeps("vvvvv-v", vp.STEP_ALL, vp.S_WEAKER), False)
        self.assertEqual(vp.step_keeps("vvvvv-v", 0, vp.S_WEAKER), True)

    def test_a_regular_form_stands_or_falls_with_its_stem(self) -> None:
        m = morph_row("बिकासको", "बिकास", "NOUN.GEN:को", "form-of-known-root")
        self.assertTrue(vp.wants_stem(m, "बिकासको", vp.BAND_HIGH, "evidence:regular-form", vp.S_SUPPORTED))
        vrow = ["बिकासको", "0.9", vp.BAND_HIGH, "evidence:regular-form", vp.S_SUPPORTED, "form-of-listed-root", "-"]
        band, basis, level, evidence = vp.with_stem(m, vrow, ["बिकासको", "-", vp.S_WEAKER])
        self.assertEqual(level, vp.S_WEAKER)
        self.assertIn("बिकास", evidence)
        self.assertEqual(vp.with_stem(m, vrow, ["बिकासको", vp.BAND_HIGH, vp.S_SUPPORTED])[2], vp.S_SUPPORTED)
        self.assertEqual(vp.with_stem(m, vrow, None)[2], vp.S_SUPPORTED)
        # the rare form of a validated stem outside the list is still legitimate
        m = morph_row("टिकटकमा", "टिकटक", "NOUN.LOC:मा", "form-of-unknown-root")
        vrow = ["टिकटकमा", "0.2", vp.BAND_UNVERIFIED, "no-positive-evidence-yet", vp.S_UNCHALLENGED, "-", "-"]
        self.assertEqual(vp.with_stem(m, vrow, ["टिकटकमा", vp.BAND_VALID, vp.S_UNCHALLENGED])[:2],
                         (vp.BAND_VALID, "evidence:form-of-validated-stem"))

    def test_a_supported_word_is_never_suspected(self) -> None:
        r = rec("कमल", m=morph_row("कमल", "कमल", "LISTED", "root-known", True), nb=["कमल", "कमला", "900", "2", "one-edit"])
        self.assertEqual(vp.spelling(r)[0], vp.S_SUPPORTED)

    def test_distribution_is_about_sources(self) -> None:
        self.assertEqual(vp.distribution(attest_row("क", bulk="c")), vp.D_ELIGIBLE)
        self.assertEqual(vp.distribution(attest_row("क", bulk="u")), vp.D_UNRESOLVED)
        self.assertEqual(vp.distribution(attest_row("क", bulk="r")), vp.D_RESTRICTED)
        self.assertIn(vp.D_UNRESOLVED, vp.ELIGIBLE)
        self.assertNotIn(vp.D_RESTRICTED, vp.ELIGIBLE)

    def test_kind(self) -> None:
        self.assertEqual(vp.kind_of(morph_row("घरमा", "घर", "NOUN.LOC:मा", "form-of-known-root"), ""), vp.K_FORM)
        self.assertEqual(vp.kind_of(morph_row("टिकटकमा", "टिकटक", "NOUN.LOC:मा", "form-of-unknown-root"), "valid"), vp.K_FORM)
        self.assertEqual(vp.kind_of(morph_row("घर", "घर", "LISTED", "root-known", True), ""), vp.K_ROOT)
        # a word the engine could not analyse is not thereby a root
        self.assertEqual(vp.kind_of(morph_row("टिकटक"), ""), vp.K_UNANALYSED)
        self.assertEqual(vp.kind_of(morph_row("टिकटकमा", "टिकटक", "NOUN.LOC:मा", "form-of-unknown-root"), ""), vp.K_UNANALYSED)
        stem = morph_row("टिकटक")
        stem[8] = "3"                               # the stem of three attested regular forms
        self.assertEqual(vp.kind_of(stem, ""), vp.K_ROOT)

    def test_tiers_follow_contract_c1(self) -> None:
        import tiers
        tier, flags, rule, held, held_flags = vp.tier_for(word_facts("घर", listed=True), vp.S_SUPPORTED, False)
        self.assertEqual((tier, flags), (tiers.TIER_COMMON, tiers.TIER_COMMON << 4))
        self.assertEqual(rule, "attested-in-independent-groups")
        self.assertEqual((held, held_flags), (tier, flags), "a firm spelling is the same under both policies")
        tier, flags, _, _, _ = vp.tier_for(word_facts("संसद", listed=True), vp.S_SECONDARY, False)
        self.assertTrue(flags & tiers.FLAG_SECONDARY_VARIANT)
        self.assertIsNone(tiers.check_flags(flags))

    def test_the_tier_is_the_decision_of_the_dictionary_build(self) -> None:
        import tiers
        cases = [
            word_facts("घर", listed=True), word_facts("घर", listed=True, per_million=0.4),
            word_facts("घर", per_million=0.4, groups=1), word_facts("घर", listed=True, count=0, groups=0),
            word_facts("घर", listed=True, per_million=0.4, starter=True),
            word_facts("घरमा", per_million=0.4, engine_root="घर"), word_facts("घरमा", engine_root="घर"),
            word_facts("काठमाडौँ", strong_name=True), word_facts("ले", listed=True, bound_marker=True),
        ]
        for f in cases:
            for root_is_common in (False, True):
                own = tiers.assign_tier(f)
                want = tiers.form_of_common_entry(own, f, root_is_common)
                tier, _, rule, _, _ = vp.tier_for(f, vp.S_SUPPORTED, root_is_common)
                self.assertEqual((tier, rule), want, f)

    def test_a_doubted_spelling_keeps_the_tier_its_evidence_earns(self) -> None:
        import tiers
        for level in vp.DOUBTED_LEVELS:
            tier, flags, _, held, held_flags = vp.tier_for(word_facts("सहर"), level, False)
            self.assertEqual(tier, tiers.TIER_COMMON, level)
            self.assertFalse(flags & tiers.FLAG_EXTENDED)
            self.assertEqual(held, tiers.TIER_UNVERIFIED, level)
            self.assertTrue(held_flags & tiers.FLAG_EXTENDED)
            self.assertIsNone(tiers.check_flags(held_flags))
        # a closed-class marker is not a spelling to hold back
        tier, _, _, held, _ = vp.tier_for(word_facts("ले", listed=True, bound_marker=True), vp.S_UNDECIDED, False)
        self.assertEqual((tier, held), (tiers.TIER_BOUND_MARKER, tiers.TIER_BOUND_MARKER))
        self.assertEqual(sorted(vp.DOUBTED_LEVELS), sorted(set(vp.CORRECT_LEVELS) - set(vp.FIRM_LEVELS)
                                                         - {vp.S_SECONDARY}))

    def test_rate_and_spread_decide_whatever_the_validity_band(self) -> None:
        import inspect
        import tiers
        # neither the validity band nor the spelling level is a fact the rule reads
        self.assertEqual(list(inspect.signature(vt.facts).parameters),
                         ["word", "listed", "count", "groups", "per_million", "bound_marker", "strong_name",
                          "engine_root", "engine_variant", "starter"])
        self.assertEqual(vp.tier_for(word_facts("गर्छौं"), vp.S_UNCHALLENGED, False)[0], tiers.TIER_COMMON)
        # below the rate: a lexeme with little evidence, whatever the count
        low = word_facts("अदृश्य", count=40000, per_million=tiers.COMMON_MIN_PER_MILLION - 0.01)
        self.assertEqual(vp.tier_for(low, vp.S_SUPPORTED, False)[0], tiers.TIER_RARE)
        # one independent group is not spread
        one = word_facts("अदृश्य", groups=1, per_million=900.0)
        self.assertEqual(vp.tier_for(one, vp.S_SUPPORTED, False)[0], tiers.TIER_RARE)
        # a word that no text of the scope shows has no rate, whatever the table says
        self.assertEqual(word_facts("घर", listed=True, count=0, per_million=50.0).per_million, 0.0)

    def test_a_validated_word_without_a_count_is_a_listed_word_not_an_unverified_one(self) -> None:
        import tiers
        # no text of the scope shows it: the vocabulary lists it on other evidence
        bare = word_facts("अदृश्य", count=0, groups=0, per_million=0.0)
        tier, flags, rule, _, _ = vp.tier_for(bare, vp.S_SUPPORTED, False)
        self.assertEqual((tier, rule), (tiers.TIER_RARE, "lexeme-without-corpus-evidence"))
        self.assertTrue(flags & tiers.FLAG_EXTENDED, "RARE without corpus evidence carries the EXTENDED bit")
        self.assertIsNone(tiers.check_flags(flags))
        # ... and a regular form of an entry in common use is a form
        form = word_facts("घरतिर", count=0, groups=0, per_million=0.0, engine_root="घर")
        self.assertEqual(vp.tier_for(form, vp.S_SUPPORTED, True)[0], tiers.TIER_INFLECTED)
        self.assertEqual(vp.tier_for(form, vp.S_SUPPORTED, False)[0], tiers.TIER_RARE)
        # a starter word needs no count; a name without a count stays a name
        starter = word_facts("घर", count=0, groups=0, per_million=0.0, starter=True)
        self.assertEqual(vp.tier_for(starter, vp.S_SUPPORTED, False)[0], tiers.TIER_COMMON)
        name = word_facts("काठमाडौँ", count=0, groups=0, per_million=0.0, strong_name=True)
        self.assertEqual(vp.tier_for(name, vp.S_SUPPORTED, False)[0], tiers.TIER_PROPER_NOUN)
        # the rule's verdict "nothing vouches for this word" is never asked of a validated word
        for f in (bare, form, starter, name):
            self.assertNotEqual(vt.first(f)[1], "no-lexical-or-corpus-evidence")

    def test_a_form_is_stored_as_a_form_when_its_root_is_in_common_use(self) -> None:
        import tiers
        form = word_facts("घरमा", per_million=0.3, engine_root="घर")
        self.assertEqual(form.analysis_root, "", "every form reading of this pipeline is the engine's")
        self.assertEqual(vp.tier_for(form, vp.S_SUPPORTED, True)[::2][:2], (tiers.TIER_INFLECTED, tiers.FORM_OF_COMMON_RULE))
        self.assertEqual(vp.tier_for(form, vp.S_SUPPORTED, False)[0], tiers.TIER_RARE)
        # a form in common use by its own rate is an entry in common use
        frequent = word_facts("घरमा", engine_root="घर")
        self.assertEqual(vp.tier_for(frequent, vp.S_SUPPORTED, True)[0], tiers.TIER_COMMON)
        # the word itself is not its own root
        self.assertEqual(word_facts("घर", engine_root="घर").engine_root, "")
        self.assertEqual(word_facts("घर", engine_root="-").engine_root, "")
        # an accepted variant spelling of a form is offered after the standard one
        variant = word_facts("घरहरु", per_million=0.3, engine_root="घर", engine_variant=True)
        self.assertTrue(vp.tier_for(variant, vp.S_SUPPORTED, True)[1] & tiers.FLAG_SECONDARY_VARIANT)
        # which roots are in common use is the build's question too
        root = word_facts("घर", listed=True)
        self.assertTrue(vt.is_common_root(vt.first(root), root))
        rare = word_facts("घर", listed=True, per_million=0.2)
        self.assertFalse(vt.is_common_root(vt.first(rare), rare))

    def test_starter_words_are_the_ones_the_dictionary_build_reads(self) -> None:
        import nepali_lexicon
        import tiers
        words = vt.starter_words()
        found = nepali_lexicon.read_kotlin_word_lists(vt.ENGINE_LISTS_DIR)
        want = {vn.normalize(w)[0] for w, lists in found.items()
                if any(name not in nepali_lexicon.KOTLIN_PAIR_LISTS for name in lists)}
        self.assertEqual(set(words), want)
        self.assertGreater(len(words), 1000)
        self.assertEqual(vt.starter_words(Path("/nowhere/at/all")), frozenset())
        starter = word_facts("घर", listed=True, per_million=0.1, starter=True)
        self.assertEqual(vp.tier_for(starter, vp.S_SUPPORTED, False)[::2][:2], (tiers.TIER_COMMON, "engine-starter-list"))

    def test_the_cleared_scope_counts_cleared_text_origins_only(self) -> None:
        counter = vp.ClearedGroups.__new__(vp.ClearedGroups)
        counter.of = {0: ("text", 0), 1: ("text", 0), 2: ("text-derived-list", 1)}
        row = attest_row("घर")
        row[3], row[6] = "0,1,2,5", "9"
        self.assertEqual(counter.count(row), 2, "two sources of one origin are one group; source 5 is not cleared")
        row[6] = "0"
        self.assertEqual(counter.count(row), 0)


class AddSource(unittest.TestCase):
    def test_one_more_source_gives_the_row_of_a_full_merge(self) -> None:
        with tempfile.TemporaryDirectory() as d:
            root = Path(d)
            write_source(root, "news-a", {"class": "internal", "kind": "running-text", "register": "news"}, [("घर", 1, 1)])
            write_source(root, "talk-b", {"class": "production", "kind": "transcripts", "register": "conversational"},
                         [("घर", 1, 1)])
            write_source(root, "scan-c", {"class": "internal", "kind": "books-ocr", "register": "literary", "ocr": True},
                         [("घर", 1, 1)])
            sources = vr.used(vr.build(root / "vocab" / "sources"))
            hits = [("घर", 0, 5, 2), ("घर", 1, 7, 3), ("घर", 2, 4, 1)]
            full = [str(x) for x in vp_attest.aggregate("घर", hits, sources)]
            part = [str(x) for x in vp_attest.aggregate("घर", hits[:2], sources)]
            self.assertEqual([str(x) for x in vp_attest.add_hit(part, 2, 4, 1, sources)], full)
            self.assertEqual([s.id for s in sources], ["news-a", "scan-c", "talk-b"])
            self.assertEqual(full[25], "1")
            only = [str(x) for x in vp_attest.aggregate("घर", hits[1:2], sources)]
            self.assertEqual((only[25], only[26]), ("1", "0"))

    def test_a_list_of_as_spoken_forms_adds_nothing_but_its_name(self) -> None:
        """Owner decision of 2026-12-25: standard spelling is the default, spoken variants stay recognisable.
        The verbatim transcript column must never raise a spelling level, a tier or a rate."""
        with tempfile.TemporaryDirectory() as d:
            root = Path(d)
            talk = {"class": "pack", "kind": "transcripts", "register": "conversational",
                    "origin_group": {"id": "indicvoices-nepali"}}
            write_source(root, "indicvoices-nepali", talk, [("चाहिँ", 1, 1)])
            write_source(root, "indicvoices-nepali-verbatim", talk, [("चैँ", 1, 1)])
            write_source(root, "news-a", {"class": "internal", "kind": "running-text", "register": "news"}, [("घर", 1, 1)])
            sources = vr.used(vr.build(root / "vocab" / "sources"))
            text, said, news = (next(s for s in sources if s.id == i) for i in (
                "indicvoices-nepali", "indicvoices-nepali-verbatim", "news-a"))
            self.assertEqual((text.evidence, said.evidence), ("text", vr.AS_SPOKEN), "sources_policy.json names the list")
            self.assertEqual(text.group_index, said.group_index, "the same recordings: one origin")
            spoken_origin = [s for s in sources if s.group == "indicvoices-nepali"]
            self.assertEqual(len(spoken_origin), 2)
            self.assertIn("indicvoices-nepali", vr.check_curation(spoken_origin, vr.curation()).uncurated,
                          "no special trust: a word seen only there is not validated by it")
            row = lambda hits: [str(x) for x in vp_attest.aggregate("चैँ", sorted(hits, key=lambda h: h[1]), sources)]
            heard = ("चैँ", said.index, 900, 400)
            cleared = vp.ClearedGroups(sources)
            m = morph_row("चैँ")
            for others in ([("चैँ", news.index, 5, 2)], [("चैँ", text.index, 7, 3)],
                           [("चैँ", text.index, 7, 3), ("चैँ", news.index, 5, 2)]):
                without, with_it = row(others), row(others + [heard])
                self.assertEqual([i for i in range(len(without)) if without[i] != with_it[i]], [1, 3],
                                 "the number of sources and their list, nothing else")
                added = [str(x) for x in vp_attest.add_hit(without, said.index, 900, 400, sources)]
                self.assertEqual(sorted(added[3].split(",")), sorted(with_it[3].split(",")))
                self.assertEqual(added[:3] + added[4:], with_it[:3] + with_it[4:], "added to a finished run: the same row")
                self.assertFalse(vp_attest.spoken_only(with_it))
                self.assertEqual(vv.key_row(with_it, m), vv.key_row(without, m), "the clusters of spellings see no difference")
                self.assertEqual(cleared.count(with_it), cleared.count(without))
            alone = row([heard])
            self.assertTrue(vp_attest.spoken_only(alone))
            self.assertEqual(alone[1:3] + alone[5:15], ["1", "1"] + ["0"] * 10, "one source, one origin, no count of any kind")
            self.assertEqual(vv.key_row(alone, m)[2], "0", "it brings no origin to a cluster of spellings")
            self.assertEqual(vp.ruled(rec("चैँ", a=alone), vp.BAND_VALID, "evidence:curated-and-another"),
                             (vp.BAND_UNVERIFIED, "rule:as-spoken-source-only"), "kept, never validated by itself")
            later = [str(x) for x in vp_attest.add_hit(alone, news.index, 5, 2, sources)]
            self.assertEqual(later, row([heard, ("चैँ", news.index, 5, 2)]), "another source takes the row over")
            fragment = attest_row("कख", 1, 1, 3, 0, text=0)
            fragment[14] = "1"
            self.assertEqual(vp.ruled(rec("कख", a=fragment), vp.BAND_VALID, "x")[1], "rule:fragment-source-only")


TALK_PAGES = "conversational-written-discussion"


class Frequency(unittest.TestCase):
    """The rates of the frequency stage are the ones the dictionary build's weight model gives."""

    def model(self) -> Tuple[vp_frequency.PartModel, Dict[str, Tuple[int, ...]]]:
        parts = vc.DETAIL_REGISTERS
        at = {name: parts.index(name) for name in ("news", "conversational", TALK_PAGES, "literary")}
        sample: Dict[str, Tuple[int, ...]] = {}
        spec = {"र": (90000, 900, 300, 60), "छ": (60000, 1200, 200, 40), "घर": (3000, 90, 10, 9),
                "हजुर": (40, 300, 2, 1), "सम्पादन": (20, 0, 250, 0), "अदृश्य": (3, 0, 0, 2), "सरकार": (9000, 4, 1, 0)}
        for word, (news, talk, pages, lit) in spec.items():
            counts = [0] * len(parts)
            counts[at["news"]], counts[at["conversational"]] = news, talk
            counts[at[TALK_PAGES]], counts[at["literary"]] = pages, lit
            sample[word] = tuple(counts)
        tokens = [0] * len(parts)
        tokens[at["news"]], tokens[at["conversational"]] = 2_000_000, 30_000
        tokens[at[TALK_PAGES]], tokens[at["literary"]] = 20_000, 9_000
        coc: List[Dict[int, int]] = [{} for _ in parts]
        for i in at.values():
            for counts in sample.values():
                if counts[i]:
                    coc[i][counts[i]] = coc[i].get(counts[i], 0) + 1
            coc[i][1] = coc[i].get(1, 0) + 400
            coc[i][2] = coc[i].get(2, 0) + 150
        return vp_frequency.PartModel(tokens, coc, sample), sample

    def test_the_rate_the_tier_reads_is_the_common_rate_of_the_weight_model(self) -> None:
        model, sample = self.model()
        self.assertEqual(model.describe()["parts_with_text"], 4)
        for word, counts in sample.items():
            weight, pooled, balanced = model.figures(counts)
            self.assertAlmostEqual(max(pooled, balanced), model.model.common_rate(word), places=15, msg=word)
            self.assertAlmostEqual(pooled, model.model.pooled(word, None)[0], places=15, msg=word)
            self.assertEqual(weight, model.model.weight(word), word)
        self.assertEqual(model.figures(tuple([0] * len(vc.DETAIL_REGISTERS))), (1, 0.0, 0.0),
                         "a word that no text shows has no rate")

    def test_a_small_register_has_a_say_and_talk_pages_are_not_conversation(self) -> None:
        model, sample = self.model()
        _, pooled, balanced = model.figures(sample["हजुर"])
        self.assertGreater(balanced, pooled, "a word of conversation is more common once every register has the same say")
        _, pooled, balanced = model.figures(sample["सरकार"])
        self.assertGreater(pooled, balanced, "a word of one large register is less common in the balanced view")
        self.assertIn(TALK_PAGES, vp_frequency.PARTS)
        self.assertIn("conversational-scripted-instruction", vp_frequency.PARTS)
        self.assertNotIn("everyday", " ".join(vp_frequency.COLUMNS + vp.COLUMNS + vp_outputs.PRODUCTION_COLUMNS))
        self.assertEqual(vp_frequency.per_million(2.5e-6), "2.5")


class Calibration(unittest.TestCase):
    def test_fit_keeps_the_signs(self) -> None:
        k = len(vp.FEATURE_NAMES)
        xs, ys = [], []
        for i in range(200):
            x = [0.0] * k
            x[0] = (i % 5) / 4.0
            x[1] = 1.0 if i % 3 == 0 else 0.0     # evidence that, in this toy data, goes with invalid rows
            ys.append(1 if (x[0] > 0.4 and not x[1]) else 0)
            xs.append(x)
        b, w = vp_calibrate.fit_logistic(xs, ys, vp.FEATURE_SIGNS)
        self.assertGreater(w[0], 0.0)
        self.assertEqual(w[1], 0.0, "a weight may not take the sign that was ruled out")
        again = vp_calibrate.fit_logistic(xs, ys, vp.FEATURE_SIGNS)
        self.assertEqual((b, w), again)

    def test_threshold_and_measure(self) -> None:
        scored = [(0.9, 1), (0.8, 1), (0.7, 0), (0.6, 1), (0.5, 0)]
        self.assertEqual(vp_calibrate.threshold_for(scored, 0.9), 0.8)
        m = vp_calibrate.measure(scored, 0.6)
        self.assertEqual((m["true_positive"], m["false_positive"], m["false_negative"], m["true_negative"]), (3, 1, 0, 1))
        self.assertEqual(m["precision"]["value"], 0.75)

    def test_split_is_stable_and_keeps_a_held_out_part(self) -> None:
        words = [f"क{i}" for i in range(500)]
        parts = [vp_calibrate.part_of(w) for w in words]
        self.assertEqual(parts, [vp_calibrate.part_of(w) for w in words])
        self.assertTrue(150 < parts.count("held-out") < 250)

    def test_review_labels_refuse_an_unknown_judge(self) -> None:
        with tempfile.TemporaryDirectory() as d:
            p = Path(d) / "review.tsv"
            p.write_text("घर\tvalid\tverified\n", encoding="utf-8")
            with self.assertRaises(ValueError):
                vp_calibrate.review_labels(p)
            p.write_text("घर\tvalid\tai:reader\nकख\tinvalid\thuman\n", encoding="utf-8")
            self.assertEqual([r[:3] for r in vp_calibrate.review_labels(p)],
                             [("घर", "valid", "ai:reader"), ("कख", "invalid", "human")])


class Outputs(unittest.TestCase):
    def test_alias_kinds(self) -> None:
        eyelash = "गर" + "\u094d" + ZWJ + "यो"
        self.assertEqual(vp_outputs.alias_kind("गर्यो", eyelash, vp.S_MISSPELLING), "eyelash")
        self.assertEqual(vp_outputs.alias_kind("घरहरु", "घरहरू", vp.S_MISSPELLING), "misspelling")
        self.assertEqual(vp_outputs.alias_kind("संसद", "संसद्", vp.S_SECONDARY), "variant")
        self.assertEqual(vp_outputs.alias_kind("बिकास", "विकास", vp.S_WEAKER), "variant")
        self.assertEqual(vp_outputs.alias_kind("थिग्य्रान", "थिग्र्यान", vp.S_SUSPECT), "conjunct-order")

    def test_queue_keeps_the_most_frequent(self) -> None:
        q = vp_outputs.Queue(2)
        for count, word in ((5, "क"), (50, "ख"), (500, "ग"), (1, "घ")):
            q.offer(count, word, (word, "undecided-variant"))
        self.assertEqual([w for _, w, _ in q.ranked()], ["ग", "ख"])
        self.assertEqual(q.offered["undecided-variant"], 4)

    def test_neighbour_slips(self) -> None:
        self.assertTrue(vp_neighbours.conjunct_member_edit("राष्टिय", "राष्ट्रिय"))
        self.assertTrue(vp_neighbours.conjunct_member_edit("स्वास्थ", "स्वास्थ्य"))
        self.assertFalse(vp_neighbours.conjunct_member_edit("काम", "कामना"))
        self.assertEqual(vp_neighbours.sound_key("विद्यालय"), vp_neighbours.sound_key("विधालय"))
        self.assertEqual(vp_neighbours.sound_key("क्षेत्र"), vp_neighbours.sound_key("छेत्र"))
        self.assertEqual(vp_neighbours.sound_key("काम"), "")
        self.assertTrue(vp_neighbours.keys_of("राष्ट्रिय") & vp_neighbours.keys_of("राष्टिय"))
        self.assertTrue(vp_neighbours.neighbours("अध्यन", "अध्ययन", "अध्यन"))
        self.assertFalse(vp_neighbours.neighbours("काम", "नाम", "ाम"))

    def test_edit_between_a_word_and_its_twin(self) -> None:
        self.assertEqual(vp_ocr.edit_of("कखग", "कखघ"), "ग>घ")
        self.assertEqual(vp_ocr.edit_of("कखगघ", "कखघ"), "ग>")
        self.assertEqual(vp_ocr.edit_of("कघ", "कखघ"), ">ख")
        self.assertEqual(vp_ocr.edit_of("कखग", "गखक"), "other")
        self.assertEqual(vp_ocr.edit_of("क", "कखग"), "other")

    def test_the_confusion_table_comes_from_the_data(self) -> None:
        ocr = {"ब>व": 40, "म>भ": 60, "ा>": 3, "other": 50}
        other = {"ब>व": 400, "म>भ": 2, "other": 598}
        table = vp_ocr.confusion_table(ocr, other)
        self.assertIn("म>भ", table, "far more common among scanned words than elsewhere")
        self.assertNotIn("ब>व", table, "as common elsewhere: a spelling variation, not a reading error")
        self.assertNotIn("ा>", table, "too few pairs")
        self.assertNotIn("other", table)

    def test_size_cut_keeps_the_highest_weighted_rows(self) -> None:
        keys = sorted((vp_coverage.sweep_key(w, c) for w, c in ((5, 1), (5, 1), (5, 1), (4, 9), (3, 0))), reverse=True)
        self.assertEqual(vp_coverage.cut_of(keys, 2), (vp_coverage.sweep_key(5, 1), 2))
        self.assertEqual(vp_coverage.cut_of(keys, 4), (vp_coverage.sweep_key(4, 9), 1))
        self.assertEqual(vp_coverage.cut_of(keys, 9), (-1, 0), "a list shorter than the size is inside as a whole")
        self.assertGreater(vp_coverage.sweep_key(2, 0), vp_coverage.sweep_key(1, 10 ** 15))

    def test_sample_strata(self) -> None:
        self.assertEqual(vp_sample.frequency_class(1), "count 1 to 9")
        self.assertEqual(vp_sample.frequency_class(9), "count 1 to 9")
        self.assertEqual(vp_sample.frequency_class(10), "count 10 and more")

    @staticmethod
    def table_row(**values: str) -> List[str]:
        row = ["-"] * len(vp.COLUMNS)
        row[0] = "शब्द"
        defaults = {"validity_band": "valid", "validity_basis": "evidence:lexical-list", "spelling": "supported",
                    "spelling_strict": "supported", "distribution": vp.D_ELIGIBLE, "tier": "COMMON",
                    "strict_steps": "vvvvvvv", "recognition": "yes", "suggestion": "yes", "n_groups": "1",
                    "groups": "some-list", "count_all": "1", "label": "-"}
        for name, value in {**defaults, **values}.items():
            row[vp.COL[name]] = value
        return row

    def test_coverage_is_counted_for_each_reading_of_the_strict_validity(self) -> None:
        C = vp.COL
        names = [vp_coverage.FIRST_READING] + list(vp.STEPS)
        # a list row that rule a drops alone: recognised and offered by every reading but a and all
        sets = dict(zip(names, vp_coverage.step_sets(self.table_row(strict_steps="v-vvvv-"), C)))
        self.assertEqual([n for n in names if sets[n] == (True, True)], ["first", "r3d", "b", "c", "d", "spelling"])
        self.assertEqual((sets["a"], sets["all"]), ((False, False), (False, False)))
        # a validated row whose revised level is a weaker variant: the readings that read that level drop it
        sets = dict(zip(names, vp_coverage.step_sets(self.table_row(spelling_strict="weaker-variant"), C)))
        self.assertEqual([n for n in names if not sets[n][0]], ["spelling", "all"])
        # an accepted alternative the first reading called a mistake: recognised where the revised level is
        # read, offered nowhere (no tier is assigned to it)
        plural = self.table_row(validity_band="not-vocabulary", spelling="misspelling", tier="-",
                                spelling_strict="secondary-variant", strict_steps="-----vv", suggestion="secondary")
        sets = dict(zip(names, vp_coverage.step_sets(plural, C)))
        self.assertEqual([n for n in names if sets[n][0]], ["spelling", "all"])
        self.assertFalse(any(offered for _, offered in sets.values()))
        self.assertEqual(vp_coverage.eligibility_sets(plural, C), {
            "recognition_yes": True, "recognition_yes_or_candidate": True, "suggestion_yes": False,
            "suggestion_yes_or_secondary": False, "suggestion_yes_secondary_or_doubted": False})
        cover = vp_coverage.StepCoverage(["one", "two"])
        cover.add(plural, C, [3, 4])
        cover.add(self.table_row(distribution=vp.D_UNRESOLVED), C, [10, 0])
        cover.add(self.table_row(distribution=vp.D_RESTRICTED), C, [100, 100])
        stats = cover.stats([20, 10])
        self.assertEqual(stats["cleared"]["recognition/all"]["covered_tokens"], {"one": 3, "two": 4})
        self.assertEqual(stats["larger"]["recognition/all"]["covered_tokens"], {"one": 13, "two": 4})
        self.assertEqual(stats["larger"]["recognition/first"]["covered_tokens"], {"one": 10, "two": 0})
        self.assertEqual(stats["larger"]["suggestion/all"]["dev_types"], 1)
        self.assertEqual(stats["larger"]["recognition_yes"]["all_dev_text"], round(17 / 30, 6))

    def test_the_sample_of_dropped_words_gives_a_share_with_an_interval(self) -> None:
        row = self.table_row
        self.assertEqual(vp_sample.dropped_by(row()), "", "the strict reading keeps it")
        self.assertEqual(vp_sample.dropped_by(row(validity_band="unverified", strict_steps="-------")), "",
                         "the first reading never validated it")
        self.assertEqual(vp_sample.dropped_by(row(strict_steps="-------")), "r3d")
        self.assertEqual(vp_sample.dropped_by(row(strict_steps="v-vv-v-")), "a+d")
        self.assertEqual(vp_sample.dropped_by(row(strict_steps="vvvvvv-")), vp_sample.TOGETHER)
        self.assertEqual(vp_sample.dropped_stratum(row(count_all="7"), "a"),
                         ("a", "evidence:lexical-list", "one origin: some-list", "count 2 to 9"))
        self.assertEqual(vp_sample.dropped_stratum(row(n_groups="3", groups="x,y,z", count_all="70"), "a")[2:],
                         (vp_sample.SEVERAL_ORIGINS, "count 10 and more"))
        self.assertEqual(vp_sample.list_of(row(distribution=vp.D_UNRESOLVED)), "larger")
        self.assertEqual(vp_sample.list_of(row(spelling="weaker-variant")), "-")
        quota = vp_sample.allocate({"big": 9000, "small": 990, "tiny": 10, "one": 1}, 100, 2)
        self.assertEqual(quota, {"big": 90, "small": 10, "tiny": 2, "one": 1})
        # the share weights each stratum by its size: 0.5 of 100 words and 0.9 of 900 words
        est = vp_sample.stratified([(100, 10, 5), (900, 10, 9), (50, 0, 0)])
        self.assertEqual((est["share"], est["words"], est["reviewed"], est["strata"]), (0.86, 1000, 20, 2))
        lo, hi = est["interval95"]
        self.assertTrue(lo < 0.86 < hi)
        # a stratum whose reviewed words all agree is not counted as certain
        lo, hi = vp_sample.stratified([(1000, 10, 10)])["interval95"]
        self.assertTrue(lo < 1.0 and hi == 1.0)
        self.assertEqual(vp_sample.stratified([])["share"], "NOT_MEASURED")


def write_source(root: Path, sid: str, meta: Dict[str, object], types: Sequence[Tuple[str, int, int]]) -> None:
    folder = root / "vocab" / "sources" / sid
    folder.mkdir(parents=True)
    (folder / "SOURCE.json").write_text(json.dumps({"id": sid, **meta}, ensure_ascii=False), encoding="utf-8")
    with gzip.GzipFile(folder / "types.tsv.gz", "wb", mtime=0) as f:
        for word, count, docs in types:
            f.write(f"{word}\t{count}\t{docs}\n".encode("utf-8"))


def fake_morph(run: vc.Run, known: Dict[str, Tuple[str, str, str]], listed: Sequence[str]) -> None:
    with vc.Writer(run.work / "morph.tsv") as out:
        for r in vc.rows(run.work / "attest.tsv"):
            stem, rule, status = known.get(r[0], ("-", "-", "unanalysed"))
            out.row((r[0], stem, rule, status, 1 if r[0] in listed else 0, 2 if stem in listed else 0, 0, "-", 0))
    run.write_stats("morph", {"roots_file": "test", "roots_words": len(listed)})


class SmallRun(unittest.TestCase):
    """Every stage but the JVM one, on three small sources; run twice to check determinism."""

    WORDS_A = [("घर", 900, 300), ("घरमा", 300, 200), ("घरहरू", 200, 150), ("घरहरु", 40, 30), ("नेपाल", 800, 400),
               ("राष्ट्रिय", 700, 300), ("राष्टिय", 12, 10), ("र", 5000, 900), ("छ", 4000, 900), ("है", 30, 5),
               ("टिकटक", 50, 20), ("abc", 9, 9), ("घर2", 3, 3), ("गर्दैछ", 60, 40), ("काठमाडौँ", 300, 200),
               ("फुर्सद", 2, 1), ("बिहानी", 9, 5)]
    WORDS_B = [("घर", 90, 60), ("घरमा", 30, 20), ("घरहरू", 20, 15), ("नेपाल", 80, 40), ("राष्ट्रिय", 70, 30),
               ("र", 500, 90), ("छ", 400, 90), ("टिकटक", 5, 2), ("घरहरु", 4, 3), ("गर्दैछ", 6, 4)]
    NAMES = [("काठमाडौँ", 1, 1), ("नेपाल", 1, 1)]
    SCANNED = [("घर", 3, 1), ("कखगघ", 2, 1), ("राष्ट्रिथ", 1, 1)]
    # A second source of the origin news-a that the policy of the test calls uncurated: reader
    # comments under the articles. Its documents count in the first reading and not in the strict one.
    COMMENTS = [("झिल्के", 6, 4), ("फुर्सद", 3, 2)]
    LISTED = ("घर", "नेपाल", "राष्ट्रिय", "र", "छ")
    KNOWN = {
        "घर": ("घर", "LISTED", "root-known"), "नेपाल": ("नेपाल", "LISTED", "root-known"),
        "राष्ट्रिय": ("राष्ट्रिय", "LISTED", "root-known"), "र": ("र", "LISTED", "root-known"),
        "छ": ("छ", "LISTED", "root-known"), "घरमा": ("घर", "NOUN.LOC:मा", "form-of-known-root"),
        "घरहरू": ("घर", "NOUN.PLURAL:हरू", "form-of-known-root"),
        "घरहरु": ("घर", "NOUN.PLURAL:हरु@MISSPELT", "unanalysed"),
        "गर्दैछ": ("गर्नु", "VERB.CONT:दैछ@JOINED", "unanalysed"),
    }

    def setUp(self) -> None:
        """The groups of the small run are not in the policy file; the test writes a copy that has them."""
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        policy = vr.load_policy()
        policy["curated_groups"] = {"news-a": "edited news", "talk-b": "transcripts made by hand",
                                    "places": "a gazetteer", "lit-d": "edited books"}
        policy["uncurated_groups"] = {"scan-c": "read from page images by a program"}
        policy["uncurated_sources"] = {"zine-e": "reader comments under the articles"}
        policy["curated_in_the_first_reading"] = {"groups": ["scan-c"]}
        policy["curation_undecided"] = []
        path = Path(folder.name) / "sources_policy.json"
        path.write_text(json.dumps(policy, ensure_ascii=False), encoding="utf-8")
        self.addCleanup(setattr, vr, "POLICY_FILE", vr.POLICY_FILE)
        vr.POLICY_FILE = path

    def build(self, root: Path) -> vc.Run:
        write_source(root, "zine-e", {"class": "internal", "kind": "running-text", "register": "web",
                                      "origin_group": {"id": "news-a", "note": "comments under the same articles"}},
                     self.COMMENTS)
        write_source(root, "news-a", {"class": "internal", "kind": "running-text", "register": "news"}, self.WORDS_A)
        write_source(root, "talk-b", {"class": "production", "kind": "transcripts", "register": "conversational"},
                     self.WORDS_B)
        write_source(root, "places", {"class": "production", "kind": "names", "register": "names"}, self.NAMES)
        write_source(root, "scan-c", {"class": "internal", "kind": "books-ocr", "register": "literary", "ocr": True},
                     self.SCANNED)
        write_source(root, "quarantined-list", {"class": "quarantined", "kind": "dictionary"}, [("गोप्य", 1, 1)])
        verify = root / "reports" / "verify"
        verify.mkdir(parents=True)
        header = "id\tkind\tsource\titem\tdecision\twhy\tr0\ta\tb\tset\n"
        rows = [("घर", "keep", "valid-common"), ("नेपाल", "keep", "proper-noun"), ("राष्ट्रिय", "keep", "valid-common"),
                ("घरमा", "keep", "valid-inflected"), ("र", "keep", "valid-common"), ("छ", "keep", "valid-common"),
                ("घरहरू", "keep", "valid-inflected"), ("टिकटक", "demote", "foreign-other"), ("है", "demote", "foreign-other"),
                ("राष्टिय", "alias", "misspelling"), ("अदृश्य", "keep", "valid-rare"), ("काठमाडौँ", "human", "cannot-tell")]
        (verify / "consensus.tsv").write_text(header + "".join(
            f"V{i}\tword\tnot-read\t{w}\t{d}\t-\t{c}\t{c}\t{c}\tcontested\n" for i, (w, d, c) in enumerate(rows)),
            encoding="utf-8")
        corpus = root / "corpus" / "tiny"
        corpus.mkdir(parents=True)
        (corpus / "dev.txt").write_text("नेपाल राष्ट्रिय घर छ र घरमा टिकटक छ\nघरहरू 2024 abc छ\n", encoding="utf-8")
        (corpus / "test.txt").write_text("never read\n", encoding="utf-8")
        run = vc.Run(root, "t1")
        run.ensure()
        self.stages(run, root)
        return run

    def stages(self, run: vc.Run, root: Path) -> None:
        vr.run_stage(run)
        vn.run_stage(run)
        vp_attest.run_stage(run)
        fake_morph(run, self.KNOWN, self.LISTED)
        vv.run_stage(run)
        vp_neighbours.run_stage(run)
        vp_rules.run_stage(run)
        vp_ocr.run_stage(run)
        vp_categories.run_stage(run)
        vp_frequency.run_stage(run)
        vp_calibrate.run_stage(run)
        vp.run_stage(run)
        os.environ["PATH"] = os.environ.get("PATH", "")
        vp_outputs.run_stage(run, jar=str(root / "no.jar"), java=str(root / "no-java"))
        vp_evaluate.run_stage(run)
        vp_negatives.run_stage(run)
        vp_sample.run_stage(run)
        vp_coverage.run_stage(run)
        vp_manifest.run_stage(run)
        vp_report.run_stage(run)

    def test_a_list_of_as_spoken_forms_added_to_a_finished_run(self) -> None:
        """Every stage takes the rows without counts, and no word of the base run changes but in its list of sources."""
        with tempfile.TemporaryDirectory() as d:
            root = Path(d)
            base = self.build(root)
            policy = json.loads(vr.POLICY_FILE.read_text(encoding="utf-8"))
            policy["evidence"]["heard-f"] = vr.AS_SPOKEN
            vr.POLICY_FILE.write_text(json.dumps(policy, ensure_ascii=False), encoding="utf-8")
            write_source(root, "heard-f", {"class": "pack", "kind": "transcripts", "register": "conversational",
                                           "origin_group": {"id": "talk-b", "note": "the same recordings as heard"}},
                         [("घर", 50, 40), ("राष्टिय", 5000, 700), ("टिकटक", 900, 700), ("कखगघ", 300, 200), ("चैँ", 80, 60)])
            added = vc.Run(root, "t1s")
            added.ensure()
            vc.write_json(added.work / "base.json", {"base": "t1", "add_source": "heard-f"})
            self.stages(added, root)
            C = vp.COL
            before, after = self.table(base.out / "research.tsv.gz"), self.table(added.out / "research.tsv.gz")
            self.assertEqual(set(after) - set(before), {"चैँ"})
            named = (C["n_sources"], C["sources"], C["sole_source"])
            for word, row in before.items():
                self.assertEqual([x for i, x in enumerate(after[word]) if i not in named],
                                 [x for i, x in enumerate(row) if i not in named], word)
            heard = after["चैँ"]
            self.assertEqual((heard[C["validity_band"]], heard[C["validity_basis"]]),
                             (vp.BAND_UNVERIFIED, "rule:as-spoken-source-only"))
            self.assertEqual((heard[C["count_all"]], heard[C["docs"]], heard[C["text_groups"]]), ("0", "0", "0"))
            self.assertEqual((heard[C["recognition"]], heard[C["suggestion"]], heard[C["correction"]]),
                             (vp.E_NO, vp.E_NO, vp.K_NONE))
            self.assertEqual(heard[C["sole_source"]], "heard-f")
            self.assertIn("चैँ", self.table(added.out / "unverified.tsv.gz"), "kept for a reader, as every uncertain word")
            for name in ("production-cleared.tsv.gz", "validated.tsv.gz", vp_outputs.READING_RECOGNITION,
                         vp_outputs.READING_SUGGESTION):
                rows = self.table(added.out / name)
                self.assertTrue(rows, name)
                self.assertNotIn("चैँ", rows, name)
                self.assertEqual(rows.keys(), self.table(base.out / name).keys(), name)
            self.assertEqual(vr.read(added.work / "registry.tsv")[-1].evidence, vr.AS_SPOKEN)
            rates = lambda run: {k: v for k, v in run.read_stats("frequency").items() if k.startswith("model_")}
            self.assertEqual(rates(added), rates(base), "the rates are fitted on the same counts")
            self.assertEqual(added.read_stats("fit"), base.read_stats("fit"))
            stats = vp_delta.run_stage(added)
            self.assertEqual((stats["added_source"], stats["words"]["new_words"]), ("heard-f", 1))

    def test_one_source_added_to_a_finished_run(self) -> None:
        with tempfile.TemporaryDirectory() as d:
            root = Path(d)
            self.build(root)
            write_source(root, "lit-d", {"class": "internal", "kind": "running-text", "register": "literary",
                                         "bulk_distribution": "restricted"},
                         [("घर", 7, 3), ("टिकटक", 2, 2), ("अक्षर", 5, 4)])
            added = vc.Run(root, "t1b")
            added.ensure()
            vc.write_json(added.work / "base.json", {"base": "t1", "add_source": "lit-d"})
            self.stages(added, root)
            full = vc.Run(root, "t2")
            full.ensure()
            self.stages(full, root)
            # the base indices are kept; a full run numbers the sources by name
            ids = {s.id: s.index for s in vr.read(added.work / "registry.tsv") if s.used}
            base_ids = {s.id: s.index for s in vr.read(vc.Run(root, "t1").work / "registry.tsv") if s.used}
            self.assertEqual({k: v for k, v in ids.items() if k != "lit-d"}, base_ids)
            self.assertEqual(ids["lit-d"], max(base_ids.values()) + 1)
            # apart from the numbering, the merged table is the table of a full run
            keep = [0, 1, 2] + list(range(5, 27))
            a = [[r[i] for i in keep] for r in vc.rows(added.work / "attest.tsv")]
            b = [[r[i] for i in keep] for r in vc.rows(full.work / "attest.tsv")]
            self.assertEqual(a, b)
            ra, rf = self.table(added.out / "research.tsv.gz"), self.table(full.out / "research.tsv.gz")
            C = vp.COL
            for col in ("validity_band", "validity_basis", "spelling", "tier", "w_all", "w_cleared", "distribution"):
                self.assertEqual({w: r[C[col]] for w, r in ra.items()}, {w: r[C[col]] for w, r in rf.items()}, col)
            stats = vp_delta.run_stage(added)
            self.assertEqual(stats["added_source"], "lit-d")
            self.assertEqual(stats["words"]["new_words"], 1)
            self.assertEqual(stats["words"]["attested_by_the_added_source"], 3)
            self.assertEqual(stats["words"]["words_of_the_base_run_missing_in_this_run"], 0)
            delta = self.table(added.out / "delta-vs-t1.tsv.gz")
            self.assertEqual(delta["अक्षर"][2], "new")
            self.assertEqual(ra["अक्षर"][C["distribution"]], vp.D_RESTRICTED, "one restricted source alone clears nothing")
            # the same difference against a run recomputed from the base: no change of code is mixed in
            import vocab_pipeline
            again = vc.Run(root, "t1r")
            again.ensure()
            with vc.Writer(vc.Run(root, "t1").out / "generated-forms.tsv.gz") as out:
                out.row(("form", "stem", "rule"))
            vocab_pipeline.adopt(again, vc.Run(root, "t1"), "frequency")
            vc.write_json(again.work / "base.json", {"base": "t1", "from": "frequency"})
            vp_frequency.run_stage(again)
            vp_calibrate.run_stage(again)
            vp.run_stage(again)
            against = vp_delta.run_stage(added, compare="t1r")
            self.assertEqual((against["base"], against["started_from"]), ("t1r", "t1"))
            self.assertEqual({k: v for k, v in against.items() if k not in ("base", "delta_file")},
                             {k: v for k, v in stats.items() if k not in ("base", "delta_file")})
            self.assertTrue((added.out / "delta-vs-t1r.tsv.gz").exists())
            # the same after both runs were computed again from a later stage: the chain of base runs
            # says that both go back to t1 and that one of them added the source
            later, later_added = vc.Run(root, "t1d"), vc.Run(root, "t1b2")
            for new, old in ((later, again), (later_added, added)):
                new.ensure()
                if not (old.out / "generated-forms.tsv.gz").exists():
                    with vc.Writer(old.out / "generated-forms.tsv.gz") as out:
                        out.row(("form", "stem", "rule"))
                vocab_pipeline.adopt(new, old, "properties")
                vc.write_json(new.work / "base.json", {"base": old.id, "from": "properties"})
                vp.run_stage(new)
            self.assertEqual(vc.lineage(later), ("t1", None))
            self.assertEqual(vc.lineage(later_added), ("t1", "lit-d"))
            chained = vp_delta.run_stage(later_added, compare="t1d")
            self.assertEqual((chained["base"], chained["started_from"], chained["added_source"],
                              chained["recomputed_from_stage"]), ("t1d", "t1", "lit-d", "-"))
            self.assertEqual(chained["words"], against["words"])
            self.assertEqual(chained["production_by_the_strict_reading"], against["production_by_the_strict_reading"])
            newly = chained["rows_that_entered_a_production_list"]["larger"]
            self.assertEqual(newly["entered_in_the_first_reading"], chained["production"]["larger"]["entered"])
            self.assertLessEqual(newly["of_these_validated_by_the_strict_reading"], newly["entered_in_the_first_reading"])
            with self.assertRaises(SystemExit):
                vp_delta.run_stage(added, compare="t2")
            with self.assertRaises(SystemExit):
                vp_delta.run_stage(again, compare="t1b")
            stats = vp_delta.run_stage(added)
            vp_report.run_stage(added, compare="t1")
            report = (root / "vocab" / "reports" / "consolidation-t1b.md").read_text(encoding="utf-8")
            self.assertIn("Difference to run `t1`", report)
            self.assertIn("| t1 |", report)
            self.assertNotIn("अक्षर", report, "the report of an added source holds counts, not its words")
            # a source of the base run cannot be added to it a second time
            again = vc.Run(root, "t1c")
            again.ensure()
            vc.write_json(again.work / "base.json", {"base": "t1", "add_source": "news-a"})
            with self.assertRaises(ValueError):
                vr.run_stage(again)

    def test_the_later_stages_computed_again_from_a_finished_run(self) -> None:
        import vocab_pipeline
        with tempfile.TemporaryDirectory() as d:
            root = Path(d)
            base = self.build(root)
            again = vc.Run(root, "t1r")
            again.ensure()
            with vc.Writer(base.out / "generated-forms.tsv.gz") as out:   # the JVM stage writes it; the test has none
                out.row(("form", "stem", "rule"))
            taken = vocab_pipeline.adopt(again, base, "frequency")
            self.assertEqual(taken[0], "registry")
            self.assertEqual(taken[-1], "categories")
            self.assertNotIn("context", taken, "the small run has no context stage, so there is nothing to take")
            self.assertTrue((again.work / "attest.tsv").is_symlink())
            vc.write_json(again.work / "base.json", {"base": "t1", "from": "frequency"})
            self.assertIsNone(vc.base_of(again), "no source is added, so no table is merged")
            self.assertEqual(vc.recomputed_from(again), {"base": "t1", "from": "frequency"})
            vp_frequency.run_stage(again)
            vp_calibrate.run_stage(again)
            vp.run_stage(again)
            vp_outputs.run_stage(again, jar=str(root / "no.jar"), java=str(root / "no-java"))
            vp_evaluate.run_stage(again)
            vp_negatives.run_stage(again)
            vp_coverage.run_stage(again)
            vp_manifest.run_stage(again)
            # the same code over the same tables writes the same bytes, and the base is not touched
            self.assertFalse((base.work / "attest.tsv").is_symlink())
            for name in sorted(p.name for p in base.out.iterdir() if p.is_file() and p.name != "MANIFEST.json"):
                self.assertEqual(vc.sha256_file(base.out / name), vc.sha256_file(again.out / name), name)
            manifest = json.loads((again.out / "MANIFEST.json").read_text(encoding="utf-8"))
            self.assertEqual(manifest["started_from"]["base"], "t1")
            stats = vp_delta.run_stage(again)
            self.assertEqual((stats["recomputed_from_stage"], stats["added_source"]), ("frequency", "-"))
            self.assertEqual(stats["words"]["words_of_the_base_run_with_any_change"], 0)
            self.assertEqual(stats["words"]["new_words"], 0)
            by_rule = stats["tier_by_tier_rule_of_the_base_run"]["production_words"]
            self.assertEqual(sum(by_rule.values()), stats["production"]["larger"]["base"])
            for key in by_rule:
                rule, _, move = key.partition(": ")
                before, _, after = move.partition(" -> ")
                self.assertEqual(before, after, key)
            vp_report.run_stage(again, compare="t1")
            report = (root / "vocab" / "reports" / "consolidation-t1r.md").read_text(encoding="utf-8")
            self.assertIn("frequency", report)
            self.assertNotIn("\u2014", report)

    def table(self, path: Path) -> Dict[str, List[str]]:
        return {r[0]: r for r in vc.rows(path, skip_header=True)}

    def test_small_run(self) -> None:
        with tempfile.TemporaryDirectory() as d1, tempfile.TemporaryDirectory() as d2:
            run = self.build(Path(d1))
            research = self.table(run.out / "research.tsv.gz")
            C = vp.COL
            # nothing is deleted: every word that passed the mechanical filter is in the research table
            for word in ("घर", "घरहरु", "राष्टिय", "है", "टिकटक", "गर्दैछ"):
                self.assertIn(word, research)
            self.assertNotIn("abc", research)
            self.assertNotIn("गोप्य", research, "a quarantined source is never read")
            rejected = self.table(run.out / "rejected-malformed.tsv.gz")
            self.assertIn("abc", rejected)
            self.assertIn("घर2", rejected)
            # the five properties are separate columns
            for col in ("validity", "spelling", "freq_confidence", "n_groups", "distribution"):
                self.assertIn(col, C)
            self.assertEqual(research["घरहरु"][C["validity_band"]], vp.BAND_NOT_VOCABULARY)
            self.assertEqual(research["घरहरु"][C["spelling"]], vp.S_MISSPELLING)
            self.assertEqual(research["गर्दैछ"][C["spelling"]], vp.S_JOINED)
            self.assertEqual(research["राष्टिय"][C["spelling"]], vp.S_SUSPECT)
            self.assertEqual(research["घर"][C["label_judge"]], "ai-agreement")
            self.assertEqual(research["घरमा"][C["kind"]] if research["घरमा"][C["kind"]] != "-" else vp.K_FORM, vp.K_FORM)
            self.assertEqual(research["काठमाडौँ"][C["category"]], "proper-noun")
            # a word only scanned text shows: kept as unverified, never called invalid, not in production
            self.assertEqual(research["कखगघ"][C["spelling"]], vp.S_OCR)
            self.assertEqual(research["कखगघ"][C["validity_basis"]], "rule:ocr-text-only")
            self.assertEqual(research["कखगघ"][C["validity_band"]], vp.BAND_UNVERIFIED)
            self.assertIn("कखगघ", self.table(run.out / "unverified.tsv.gz"))
            self.assertEqual(research["घर"][C["n_ocr_sources"]], "1")
            self.assertNotEqual(research["घर"][C["n_groups_without_ocr"]], "0")
            self.assertEqual(research["टिकटक"][C["distribution"]], vp.D_ELIGIBLE)
            self.assertEqual(research["है"][C["distribution"]], vp.D_UNRESOLVED)
            self.assertEqual(research["है"][C["sole_source"]], "news-a")
            # the two readings of the validity: the first counts every document of a curated group,
            # the strict one the documents inside curated sources
            pair = lambda w: (research[w][C["validity_band"]], research[w][C["validity_basis"]],
                              research[w][C["validity_band_strict"]], research[w][C["validity_basis_strict"]],
                              research[w][C["curated_docs"]], research[w][C["curated_docs_strict"]])
            self.assertEqual(pair("फुर्सद"), (vp.BAND_VALID, "evidence:curated-documents", vp.BAND_UNVERIFIED,
                                               "no-positive-evidence-yet", "3", "1"),
                             "one document in the edited source and two in the comments")
            self.assertEqual(pair("झिल्के"), (vp.BAND_VALID, "evidence:curated-documents", vp.BAND_UNVERIFIED,
                                              "no-positive-evidence-yet", "4", "0"))
            self.assertEqual(pair("बिहानी"), (vp.BAND_VALID, "evidence:curated-documents", vp.BAND_VALID,
                                              "evidence:curated-documents", "5", "5"), "one curated source is enough")
            for word, row in research.items():
                if row[C["validity_band_strict"]] in vp.VALIDATED_BANDS and row[C["spelling_revision"]] != vp.R_RULING:
                    self.assertIn(row[C["validity_band"]], vp.VALIDATED_BANDS, word)
                self.assertEqual(len(row[C["strict_steps"]]), len(vp.STEPS), word)
                self.assertEqual(row[C["strict_steps"]][vp.STEP_ALL] != "-",
                                 row[C["validity_band_strict"]] in vp.VALIDATED_BANDS, word)
            # the owner's ruling: the short-u plural marker is an accepted alternative with its standard form,
            # never a mistake; the first reading keeps what it said
            haru = research["घरहरु"]
            self.assertEqual((haru[C["spelling"]], haru[C["validity_band"]]), (vp.S_MISSPELLING, vp.BAND_NOT_VOCABULARY))
            self.assertEqual((haru[C["spelling_strict"]], haru[C["standard_form"]], haru[C["spelling_revision"]]),
                             (vp.S_SECONDARY, "घरहरू", vp.R_RULING))
            self.assertEqual((haru[C["orthography"]], haru[C["recognition"]], haru[C["suggestion"]],
                              haru[C["correction"]]),
                             (vp.O_ALTERNATIVE, vp.E_YES, vp.E_SECONDARY, vp.K_EXPLICIT))
            self.assertIn(haru[C["validity_band_strict"]], vp.VALIDATED_BANDS)
            # nothing is deleted and no row set changes: the word is where the first reading puts it
            self.assertNotIn("झिल्के", self.table(run.out / "unverified.tsv.gz"))
            for name in ("validated.tsv.gz", "high-confidence.tsv.gz", "unverified.tsv.gz", "proper-nouns.tsv.gz",
                         "production-cleared.tsv.gz"):
                head = next(vc.rows(run.out / name))
                self.assertIn("validity_band_strict", head, name)
                self.assertIn("validity_basis_strict", head, name)
            rare_head = next(vc.rows(run.out / "rare-literary.tsv.gz"))
            self.assertEqual(rare_head[-4:], ["why", "validity_band_strict", "validity_basis_strict", "spelling_alternative"],
                             "the added columns come after every column a list had before")
            for name in ("validated.tsv.gz", "unverified.tsv.gz", "proper-nouns.tsv.gz"):
                self.assertEqual(next(vc.rows(run.out / name))[-3:],
                                 ["validity_band_strict", "validity_basis_strict", "spelling_alternative"], name)
            listed = self.table(run.out / "validated.tsv.gz")
            head = next(vc.rows(run.out / "validated.tsv.gz"))
            self.assertEqual(listed["झिल्के"][head.index("validity_band_strict")], vp.BAND_UNVERIFIED)
            # aliases: the misspelling points to the validated spelling; the suspicion does not
            aliases = (run.out / "aliases.tsv").read_text(encoding="utf-8").splitlines()
            self.assertEqual(aliases[0], "# akshar-aliases-v1")
            self.assertTrue(aliases[1].startswith("# columns: input, preferred, kind, source_class"), aliases[1])
            rows = [a.split("\t") for a in aliases[2:]]
            self.assertTrue(all(len(r) == 4 for r in rows), "every alias row has the class of its input")
            classes = {vp.O_MISTAKE: ("mistake",), vp.O_ALTERNATIVE: ("accepted",), vp.O_COLLOQUIAL: ("colloquial",),
                       vp.O_CANDIDATE: ("candidate", "weaker")}
            for source, preferred, kind, source_class in rows:
                self.assertIn(source_class, classes[research[source][C["orthography"]]], source)
                self.assertEqual(preferred, research[source][C["standard_form"]], source)
                if kind == "misspelling":
                    self.assertEqual(source_class, "mistake", source)
            if research["घरहरू"][C["validity_band"]] in vp.VALIDATED_BANDS:
                self.assertIn("घरहरु\tघरहरू\tvariant\taccepted", aliases,
                              "the owner's ruling: an accepted alternative, not a correction")
            self.assertFalse([a for a in aliases if a.startswith("राष्टिय\t")])
            production = self.table(run.out / "production-cleared.tsv.gz")
            for bad in ("घरहरु", "गर्दैछ", "राष्टिय", "abc", "कखगघ", "राष्ट्रिथ"):
                self.assertNotIn(bad, production)
            header = next(vc.rows(run.out / "production-cleared.tsv.gz"))
            for col in ("detail_counts_all", "detail_counts_cleared", "detail_docs_all", "detail_docs_cleared",
                        "pm_pooled_all", "pm_balanced_all", "tier", "tier_strict", "tier_cleared", "tier_cleared_strict",
                        "tier_rule", "spelling", "kind", "stem", "starter"):
                self.assertIn(col, header)
            H = {name: i for i, name in enumerate(header)}
            last = ("validity_band_strict", "validity_basis_strict", "curated_docs", "curated_docs_strict",
                    "strict_note", "spelling_alternative") + vp_outputs.PROPERTY_COLUMNS
            self.assertEqual(header[-len(last):], list(last),
                             "the columns added by later runs come last, so the columns before them keep their places")
            for word, row in production.items():
                # one row carries the properties a build reads, and they agree with the research table
                for col in vp_outputs.PROPERTY_COLUMNS:
                    self.assertEqual(row[H[col]], research[word][C[col]], word + " " + col)
                self.assertIn(row[H["recognition"]], (vp.E_YES, vp.E_CANDIDATE), word)
            self.assertEqual(production["झिल्के"][H["recognition"]], vp.E_CANDIDATE)
            self.assertEqual(production["घर"][H["recognition"]], vp.E_YES)
            self.assertEqual(production["घर"][H["correction"]], vp.K_TARGET)
            # recognisable words that are no row of the list: the accepted alternative is among them
            added = self.table(run.out / "recognition-added.tsv.gz")
            added_head = next(vc.rows(run.out / "recognition-added.tsv.gz"))
            self.assertEqual(added_head, list(vp_outputs.RECOGNITION_COLUMNS))
            self.assertIn("घरहरु", added)
            self.assertFalse(set(added) & set(production))
            self.assertEqual(run.read_stats("outputs")["recognition_added"]["rows"], len(added))
            # the two readings as files: recognition is the broader one, suggestion and corrections the strict one
            reading = self.table(run.out / vp_outputs.READING_RECOGNITION)
            RH = {name: i for i, name in enumerate(next(vc.rows(run.out / vp_outputs.READING_RECOGNITION)))}
            self.assertEqual(list(RH), list(vp_outputs.READING_RECOGNITION_COLUMNS))
            self.assertEqual(set(reading), set(production) | set(added))
            self.assertEqual({w for w, r in reading.items() if r[RH["production_row"]] == "yes"}, set(production))
            self.assertEqual(list(reading), sorted(reading))
            for word, row in reading.items():
                self.assertIn(row[RH["recognition"]], (vp.E_YES, vp.E_CANDIDATE), word)
                for col in ("recognition", "orthography", "standard_form", "distribution", "spelling_strict"):
                    self.assertEqual(row[RH[col]], research[word][C[col]], word + " " + col)
            self.assertEqual(reading["घरहरु"][RH["orthography"]], vp.O_ALTERNATIVE)
            self.assertEqual(reading["घरहरु"][RH["standard_form"]], "घरहरू", "recognised, and its standard form named")
            self.assertEqual(reading["झिल्के"][RH["recognition"]], vp.E_CANDIDATE,
                             "the strict reading drops it; the broader reading still recognises it")
            suggested = self.table(run.out / vp_outputs.READING_SUGGESTION)
            self.assertEqual(next(vc.rows(run.out / vp_outputs.READING_SUGGESTION)), list(vp_outputs.PRODUCTION_COLUMNS))
            self.assertEqual(set(suggested),
                             {w for w, r in production.items() if r[H["suggestion"]] in vp_outputs.SUGGESTED})
            for word, row in suggested.items():
                self.assertEqual(row, production[word], word)
            self.assertIn("घर", suggested)
            self.assertNotIn("झिल्के", suggested, "recognised only")
            self.assertNotIn("घरहरु", suggested, "an accepted alternative without a row is recognised, never suggested")
            corrections = self.table(run.out / vp_outputs.READING_CORRECTIONS)
            self.assertEqual(next(vc.rows(run.out / vp_outputs.READING_CORRECTIONS)), list(vp_outputs.CORRECTION_COLUMNS))
            alias_rows = {r[0]: r for r in rows}
            self.assertTrue(corrections)
            for source, row in corrections.items():
                self.assertEqual(row[:4], alias_rows[source], source)
                self.assertEqual(research[row[1]][C["correction"]], vp.K_TARGET, source)
                self.assertEqual(row[4], vp_outputs.apply_of(row[3]), source)
            for source, row in alias_rows.items():
                if research[row[1]][C["correction"]] == vp.K_TARGET:
                    self.assertIn(source, corrections)
            self.assertEqual(corrections["घरहरु"][1:], ["घरहरू", "variant", vp.ALT_ACCEPTED, vp_outputs.APPLY_EXPLICIT])
            self.assertEqual(vp_outputs.apply_of(vp.ALT_MISTAKE), vp_outputs.APPLY_AUTO)
            self.assertEqual(vp_outputs.apply_of(vp.ALT_CANDIDATE), vp_outputs.APPLY_OFFER)
            self.assertEqual(vp_outputs.apply_of(vp_outputs.CLASS_COLLOQUIAL), vp_outputs.APPLY_EXPLICIT)
            readings = run.read_stats("outputs")["readings"]
            self.assertEqual(readings["recognition"]["rows"], len(reading))
            self.assertEqual(readings["recognition"]["by_production_row"]["yes"], len(production))
            self.assertEqual(readings["recognition"]["production_rows_whose_recognition_is_no"], 0)
            self.assertEqual(readings["suggestion"]["rows"], len(suggested))
            self.assertEqual(readings["corrections"]["rows"], len(corrections))
            left = readings["corrections"]["alias_rows_left_out_because_the_strict_reading_does_not_make_the_"
                                           "preferred_form_a_target"]
            self.assertEqual(sum(left.values()), len(alias_rows) - len(corrections))
            self.assertNotIn("reading_suggestion", run.read_stats("outputs")["production"])
            # the lists of the first reading do not lose a word to that file, and every word is counted once
            unverified = self.table(run.out / "unverified.tsv.gz")
            for word, row in research.items():
                if row[C["validity_band"]] in (vp.BAND_UNVERIFIED, vp.BAND_OTHER_LANGUAGE):
                    self.assertIn(word, unverified, "unverified by the first reading")
            n = run.read_stats("outputs")["rows"]
            self.assertEqual(n["validated"] + n["unverified"] + n["not-vocabulary"], len(research))
            self.assertEqual(production["झिल्के"][H["strict_note"]], vp_outputs.NOTE_NOT_VALIDATED)
            self.assertEqual(production["बिहानी"][H["strict_note"]], vp_outputs.NOTE_NONE)
            strict = run.read_stats("outputs")["production"]["strict_reading"]
            self.assertEqual(strict["rows"]["larger"], len(production) - strict["rows_by_strict_note"]["not-in-strict"])
            import tiers
            for word, row in production.items():
                # the delivered tier is the rule of the dictionary build over the columns of the row
                for scope, count, groups in (("", "count_all", "text_groups"),
                                             ("_cleared", "count_cleared", "text_groups_cleared")):
                    what = "all" if not scope else "cleared"
                    rate = max(float(row[H[f"pm_pooled_{what}"]]), float(row[H[f"pm_balanced_{what}"]]))
                    f = vt.facts(word, listed=research[word][C["listed"]] == "1", count=int(row[H[count]]),
                                 groups=int(row[H[groups]]), per_million=rate, bound_marker=False,
                                 strong_name=row[H["category"]] == "proper-noun",
                                 engine_root=row[H["stem"]] if row[H["kind"]] == vp.K_FORM else "",
                                 engine_variant=False, starter=row[H["starter"]] == "1")
                    own = tiers.assign_tier(f)
                    self.assertIn(row[H["tier" + scope]], (tiers.TIER_NAMES[own[0]], "INFLECTED"), word)
                    if row[H["tier" + scope]] != tiers.TIER_NAMES[own[0]]:
                        self.assertEqual(row[H["tier_rule" + scope]], tiers.FORM_OF_COMMON_RULE, word)
                        self.assertIn(own[1], tiers.LIFTED_RULES, word)
                    self.assertEqual(int(row[H["flags" + scope]]) >> 4,
                                     {v: k for k, v in tiers.TIER_NAMES.items()}[row[H["tier" + scope]]], word)
            self.assertEqual(production["घर"][H["starter"]], "1")
            self.assertEqual(production["घरहरू"][H["tier_cleared"]], "INFLECTED",
                             "one cleared text origin is no spread, but the root is a starter word")
            self.assertEqual(production["टिकटक"][H["tier_cleared"]], "RARE")
            self.assertEqual(production["टिकटक"][H["tier"]], "COMMON")
            det = production["घर"][header.index("detail_counts_all")].split(",")
            self.assertEqual(len(det), len(vc.DETAIL_REGISTERS))
            self.assertEqual(int(det[vc.DETAIL_REGISTERS.index("news")]), 900)
            self.assertEqual(int(det[vc.DETAIL_REGISTERS.index("conversational")]), 90)
            for name in ("validated.tsv.gz", "high-confidence.tsv.gz", "common-everyday.tsv.gz", "rare-literary.tsv.gz",
                         "proper-nouns.tsv.gz", "unverified.tsv.gz", "generated-forms.tsv.gz", "ambiguous-queue.tsv",
                         "MANIFEST.json", "registry.tsv", "origin-groups.json"):
                self.assertTrue((run.out / name).exists() or name == "generated-forms.tsv.gz", name)
            for name in ("validated.tsv.gz", "unverified.tsv.gz", "production-cleared.tsv.gz", "research.tsv.gz"):
                words = [r[0] for r in vc.rows(run.out / name, skip_header=True)]
                self.assertEqual(words, sorted(words), name)
            manifest = json.loads((run.out / "MANIFEST.json").read_text(encoding="utf-8"))
            self.assertIn("quarantined-list", manifest["inputs"]["sources"])
            self.assertEqual(manifest["inputs"]["sources"]["quarantined-list"]["status"], "skipped:class-quarantined")
            self.assertNotIn("time", json.dumps(manifest).lower().replace("run-time", "").replace("run_time", ""))
            self.assertEqual(manifest["files"]["production-cleared.tsv.gz"]["columns"],
                             list(vp_outputs.PRODUCTION_COLUMNS))
            self.assertEqual(manifest["files"]["research.tsv.gz"]["columns"], list(vp.COLUMNS))
            self.assertNotIn("columns", manifest["files"]["aliases.tsv"])
            self.assertEqual(manifest["files"]["aliases.tsv"]["data_rows"], len(aliases) - 2)
            self.assertEqual(manifest["aliases"]["column_order"], list(vp_outputs.ALIAS_COLUMNS))
            self.assertEqual(sorted(manifest["aliases"]["columns"]), sorted(vp_outputs.ALIAS_COLUMNS))
            self.assertIn("only the rows whose source_class is mistake", manifest["aliases"]["corrections"])
            self.assertEqual(sum(manifest["aliases"]["rows_by_source_class"].values()), len(aliases) - 2)
            self.assertEqual(manifest["files"]["validated.tsv.gz"]["data_rows"], len(listed))
            self.assertNotIn("NOT_DOCUMENTED", json.dumps(manifest["columns"]))
            self.assertEqual(manifest["files"]["reading-corrections.tsv"]["columns"], list(vp_outputs.CORRECTION_COLUMNS))
            self.assertEqual(manifest["files"]["reading-corrections.tsv"]["data_rows"], len(corrections))
            self.assertEqual(manifest["readings"]["counts"]["recognition"]["rows"], len(reading))
            self.assertIn("reading-suggestion.tsv.gz", manifest["readings"]["suggestion"])
            self.assertIn("index", manifest["columns"]["in_one_file_only"]["registry.tsv"])
            registers = manifest["registers"]
            self.assertEqual(registers["detail_registers"], list(vc.DETAIL_REGISTERS))
            self.assertEqual(sorted(registers["sources_by_register"]), sorted(vc.DETAIL_REGISTERS))
            for name in registers["columns"]:
                self.assertIn("in the order of registers.detail_registers", manifest["columns"]["general"][name])
            self.assertEqual(sorted(manifest["tiers"]["columns"]),
                             sorted(", ".join(c for c in vp.COLUMNS if c in group) for group in (
                                 ("tier", "flags", "tier_rule"), ("tier_strict", "flags_strict"),
                                 ("tier_cleared", "flags_cleared", "tier_rule_cleared"),
                                 ("tier_cleared_strict", "flags_cleared_strict"))))
            self.assertIn("tools/dict-pipeline/tiers.py", manifest["tiers"]["one_rule"])
            for key in ("file", "root_or_form", "tier", "weights", "spelling", "validity", "cleared_list"):
                self.assertIn(key, manifest["production_list"])
            self.assertIn("talk pages", registers["weighting"]["sub_registers"])
            self.assertNotIn("everyday", manifest["columns"]["general"])
            self.assertNotIn("registers_all", manifest["columns"]["general"])
            self.assertEqual(manifest["started_from"], "nothing: a full run")
            readings = manifest["validity_readings"]
            self.assertEqual(sorted(readings["curation"]["curated_groups"]), ["news-a", "places", "talk-b"])
            self.assertEqual(readings["curation"]["uncurated_groups_the_first_reading_counts_as_curated"], ["scan-c"])
            self.assertIn("zine-e", readings["curation"]["uncurated_sources_inside_curated_groups"])
            properties = run.read_stats("properties")
            self.assertEqual(properties["curated_routes_of_the_first_reading"]["words_by_documents_inside_curated_sources"]
                             ["evidence:curated-documents"], {"3 or more": 3})
            seen = properties["validated_words_of_the_first_reading_in_the_other_readings"]["evidence:curated-documents"]
            self.assertEqual((seen["words"], seen["not_validated_in_the_strict_reading"],
                              seen["not_validated_when_only_the_documents_are_counted_inside_curated_sources"]),
                             (3, 2, 0), "the comments are a source of a curated group in the first reading")
            negatives = run.read_stats("negatives")["strict_reading"]["sets"]
            for name, s in run.read_stats("negatives")["sets"].items():
                for gate, r in s["passed"].items():
                    if isinstance(r, dict):
                        self.assertLessEqual(negatives[name]["passed"][gate]["k"], r["k"], (name, gate))
            cov_strict = run.read_stats("coverage")["strict_reading"]
            self.assertLessEqual(cov_strict["token_coverage"]["production_cleared"]["all_dev_text"],
                                 run.read_stats("coverage")["token_coverage"]["production_cleared"]["all_dev_text"])
            report = (Path(d1) / "vocab" / "reports" / "consolidation-t1.md").read_text(encoding="utf-8")
            self.assertIn("NOT_MEASURED", report)
            self.assertNotIn("\u2014", report)
            self.assertIn("aksharantar-nep", report)
            self.assertIn("## 21. The two readings of the validity, side by side", report)
            self.assertIn("## 22. Accepted alternative spellings, open pairs and confirmed mistakes", report)
            self.assertIn("## 23. The rules of the strict reading one at a time", report)
            self.assertIn("| recognise a typed word | `reading-recognition.tsv.gz`, every row |", report)
            self.assertIn("| correct a word unasked | `reading-corrections.tsv`, `apply` auto |", report)
            self.assertIn("Sample of the words the strict reading drops", report)
            rare = properties["rare_words_by_route"]
            self.assertEqual(sum(c["words"] for c in rare["words_by_occurrences"].values()), len(research))
            self.assertEqual(sum(n for c in rare["validated_words_of_the_strict_reading_by_basis_and_occurrences"].values()
                                 for n in c.values()),
                             sum(1 for r in research.values() if r[C["validity_band_strict"]] in vp.VALIDATED_BANDS))
            for row in research.values():
                self.assertEqual(row[C["spelling_alternative"]],
                                 vp.alternative(row[C["spelling"]], row[C["variant_kinds"]]), row[0])
            evaluate = run.read_stats("evaluate")
            self.assertIn("held-out", " ".join(evaluate["by_part_and_judge"]))
            coverage = run.read_stats("coverage")
            by_step = coverage["strict_steps"]["larger"]
            self.assertEqual(by_step["recognition/first"]["all_dev_text"],
                             coverage["token_coverage"]["production_cleared"]["all_dev_text"])
            self.assertEqual(by_step["recognition/r3d"]["all_dev_text"],
                             cov_strict["token_coverage"]["production_cleared"]["all_dev_text"])
            for name in vp.STEPS[1:5]:
                self.assertLessEqual(by_step["recognition/" + name]["dev_types"],
                                     by_step["recognition/r3d"]["dev_types"], name)
                self.assertLessEqual(by_step["suggestion/" + name]["dev_types"],
                                     by_step["recognition/" + name]["dev_types"], name)
            self.assertEqual(by_step["recognition_yes"]["dev_types"], by_step["recognition/all"]["dev_types"])
            sample = run.read_stats("sample")
            dropped = [r for r in research.values() if r[C["validity_band"]] in vp.VALIDATED_BANDS
                       and r[C["validity_band_strict"]] not in vp.VALIDATED_BANDS]
            self.assertTrue(dropped)
            self.assertEqual(sample["dropped_drawn"]["words_dropped"], len(dropped))
            drawn = list(vc.rows(run.out / "samples" / vp_sample.DROPPED_SAMPLE, skip_header=True))
            self.assertEqual(len(drawn), sample["dropped_drawn"]["words_drawn"])
            self.assertTrue(drawn and {r[1] for r in drawn} <= {r[0] for r in dropped})
            self.assertTrue(all(research[r[1]][C["label"]] == "-" for r in drawn), "labelled words are not drawn")
            self.assertIn("NOT_MEASURED", sample["dropped_review"]["review"])
            self.assertEqual(coverage["dev_files"], ["tiny"])
            self.assertGreater(coverage["token_coverage"]["research"]["all_dev_text"], 0.9)
            # determinism: a second root with the same inputs gives the same bytes
            run2 = self.build(Path(d2))
            for name in sorted(p.name for p in run.out.iterdir() if p.is_file() and p.name != "MANIFEST.json"):
                self.assertEqual(vc.sha256_file(run.out / name), vc.sha256_file(run2.out / name), name)


if __name__ == "__main__":
    unittest.main()
