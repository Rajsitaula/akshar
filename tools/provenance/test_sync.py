#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Tests of tools/provenance/sync.py.

No expected entry count is written in this file: every test reads the record of the lexicon
(``lexicon_manifest`` in the Nepali PROVENANCE.json) or changes a copy of it in memory, so a
rebuild of the lexicon needs no edit here.
"""

from __future__ import annotations

import copy
import json
import sys
import unittest
from pathlib import Path

TOOL_DIR = Path(__file__).resolve().parent
REPO_ROOT = TOOL_DIR.parent.parent
if str(TOOL_DIR) not in sys.path:
    sys.path.insert(0, str(TOOL_DIR))

import sync  # noqa: E402

import lexicon_manifest  # noqa: E402  (sync puts the pipeline folder on the path)


def rebuilt(record: sync.Record, added: int) -> sync.Record:
    """A copy of the record as a rebuild with [added] more admitted words would leave it."""
    other = copy.copy(record)
    other.prov = copy.deepcopy(record.prov)
    other.manifest = other.prov["lexicon_manifest"]  # type: ignore[assignment]
    other.outputs = other.prov["outputs"]  # type: ignore[assignment]
    other.packs = other.manifest["packs"]  # type: ignore[assignment]
    other.licence = other.manifest["licence"]  # type: ignore[assignment]
    other.history = copy.deepcopy(record.history)
    entries = other.manifest["entries"]  # type: ignore[index]
    entries["total"] += added
    entries["per_origin"][lexicon_manifest.ORIGIN_ADMITTED] += added
    first_pack = other.in_build[0]
    entries["per_pack"][first_pack]["total"] += added
    entries["per_pack"][first_pack]["per_origin"][lexicon_manifest.ORIGIN_ADMITTED] += added
    other.packs[first_pack]["entries"]["total"] += added  # type: ignore[index]
    for name in (sync.LEXICON_TSV, sync.LEXICON_AKD):
        other.outputs[name]["entries"] = entries["total"]
    other.entries = entries["total"]
    other.per_origin = dict(entries["per_origin"])
    return other


class RepositoryTest(unittest.TestCase):
    def test_the_repository_is_in_step_with_the_record(self) -> None:
        lines: list = []
        self.assertEqual(sync.run(REPO_ROOT, check=True, out=lines.append), 0, "\n".join(lines))
        self.assertTrue(lines[-1].startswith("[PROVENANCE OK]"), lines[-1])

    def test_the_record_matches_the_shipped_files(self) -> None:
        record = sync.Record(REPO_ROOT)
        errors, _notes = sync.record_errors(record, strict_code=False)
        self.assertEqual(errors, [])
        rows = sync.count_tsv_rows(REPO_ROOT / sync.DICT_DIR / "ne_NP" / sync.LEXICON_TSV)
        self.assertEqual(record.entries, rows)
        self.assertEqual(sum(record.per_origin.values()), rows)

    def test_no_hand_written_line_states_the_present_count(self) -> None:
        """What a rebuild will ask: would any line outside markers and records keep the old number?"""
        record = sync.Record(REPO_ROOT)
        generated = list(sync.WHOLE_FILES) + list(sync.generated_licence_files(record)) + list(sync.JSON_PATCHES)
        found = [
            line for line in sync.stale_mentions(record, generated, as_if_superseded=[record.entries])
            if not line.startswith(sync.KNOWN_MENTIONS)
        ]
        self.assertEqual(found, [])


class RebuildTest(unittest.TestCase):
    """A rebuild changes the record; every derived text must follow, and the old count must be caught."""

    @classmethod
    def setUpClass(cls) -> None:
        cls.before = sync.Record(REPO_ROOT)
        cls.after = rebuilt(cls.before, added=1234)

    def test_whole_files_follow_the_record(self) -> None:
        old, new = sync.fmt(self.before.entries), sync.fmt(self.after.entries)
        for name, renderer in sync.WHOLE_FILES.items():
            text = renderer(self.after)
            if name == sync.WEBSITE_FACTS:
                self.assertEqual(json.loads(text)["entries"], self.after.entries)
            self.assertIn(new, text, name)
            self.assertNotIn(old, text, name)

    def test_marked_text_follows_the_record(self) -> None:
        values_before = sync.inline_values(self.before)
        text = (
            "Intro <!--lex:entries-->0<!--/lex--> words.\n"
            '<!-- AKSHAR:LEXICON:START id="summary-short" -->\nold body\n<!-- AKSHAR:LEXICON:END id="summary-short" -->\n'
            '  # AKSHAR:LEXICON:START id="fdroid-notes"\n  # old\n  # AKSHAR:LEXICON:END id="fdroid-notes"\n'
        )
        problems: list = []
        first = sync.fill_markers(text, "sample.md", self.before, values_before, problems)
        second = sync.fill_markers(first, "sample.md", self.after, sync.inline_values(self.after), problems)
        self.assertEqual(problems, [])
        self.assertIn(f"<!--lex:entries-->{sync.fmt(self.before.entries)}<!--/lex-->", first)
        self.assertIn(f"<!--lex:entries-->{sync.fmt(self.after.entries)}<!--/lex-->", second)
        self.assertNotIn(sync.fmt(self.before.entries), second)
        self.assertNotIn("old body", second)
        self.assertTrue(all(line.startswith("  #") for line in second.split("\n")[4:-2]), second)
        # Filling twice changes nothing.
        self.assertEqual(sync.fill_markers(second, "sample.md", self.after, sync.inline_values(self.after), problems), second)

    def test_unknown_marker_is_a_problem_not_a_silent_skip(self) -> None:
        problems: list = []
        sync.fill_markers("<!--lex:no-such-key-->1<!--/lex-->", "x.md", self.before, sync.inline_values(self.before), problems)
        sync.fill_markers(
            '<!-- AKSHAR:LEXICON:START id="no-such-block" -->\n<!-- AKSHAR:LEXICON:END id="no-such-block" -->',
            "x.md", self.before, {}, problems,
        )
        self.assertEqual(len(problems), 2)
        self.assertTrue(sync.unmatched_markers('<!-- AKSHAR:LEXICON:START id="summary" -->\nnever closed', "x.md"))

    def test_the_old_count_moves_to_the_superseded_list(self) -> None:
        history = sync.patch_history(self.after, self.before.history)
        self.assertEqual(history["current"]["entries"], self.after.entries)
        self.assertIn(self.before.entries, [row["entries"] for row in history["superseded_entry_counts"]])
        # A rebuild that changes nothing adds nothing.
        same = sync.patch_history(self.before, self.before.history)
        self.assertEqual(same["superseded_entry_counts"], self.before.history["superseded_entry_counts"])

    def test_catalog_and_corpus_manifest_follow_the_record(self) -> None:
        catalog = json.loads((REPO_ROOT / sync.CORPUS_CATALOG).read_text(encoding="utf-8"))
        patched = sync.patch_catalog(self.after, catalog)
        entry = [d for d in patched["datasets"] if d["dataset_id"] == sync.CORPUS_DATASET_ID][0]
        self.assertEqual(entry["record_count"], self.after.entries)
        words = patched["collection_targets"]["unique_nepali_words"]
        self.assertEqual(words["current_imported"] + words["current_generated_provisional"], self.after.entries)
        retired = {d["dataset_id"] for d in patched.get("retired_datasets", [])}
        self.assertFalse(retired & {d["dataset_id"] for d in patched["datasets"]})


class LicenceTest(unittest.TestCase):
    def setUp(self) -> None:
        self.record = sync.Record(REPO_ROOT)

    def test_every_source_of_a_read_pack_is_credited_in_the_notice(self) -> None:
        notice = " ".join(sync.notice_text(self.record).split())
        rows = self.record.sources()
        self.assertTrue(rows)
        for row in rows:
            self.assertTrue(row["licence"], row["title"])
            self.assertIn(" ".join((row["attribution"] or row["title"]).rstrip(".").split()), notice)
        packs = {row["pack"] for row in rows}
        self.assertEqual(packs, set(self.record.read))

    def test_a_share_alike_pack_in_the_file_needs_a_recorded_owner_decision(self) -> None:
        packs = copy.deepcopy(self.record.packs)
        share_alike = [name for name, pack in packs.items() if "SA" in str(pack.get("licence_spdx"))]
        if not share_alike:
            self.skipTest("no share-alike pack is registered")
        merged = lexicon_manifest.licence_record(self.record.in_build + share_alike, self.record.marks_only, packs)
        self.assertEqual(merged["share_alike_packs_in_the_file"], share_alike)
        other = copy.copy(self.record)
        other.licence = merged
        other.decisions = {"combined_file_licence": None, "share_alike_in_one_file": []}
        self.assertIn("open decision for the owner", sync.share_alike_sentence(other))
        self.assertIsNone(other.share_alike_decision())
        other.decisions = {"share_alike_in_one_file": [
            {"packs": share_alike, "date": "2099-01-01", "statement": "A recorded decision."},
        ]}
        self.assertIsNotNone(other.share_alike_decision())
        self.assertIn("A recorded decision.", sync.share_alike_sentence(other))

    def test_no_single_licence_is_claimed_without_a_decision(self) -> None:
        other = copy.copy(self.record)
        other.decisions = {"combined_file_licence": None, "own_part_licence": None, "share_alike_in_one_file": []}
        text = sync.combined_licence_sentence(other)
        self.assertIn("has not been decided by the owner", text)
        self.assertIn(str(self.record.licence["spdx_expression_of_the_parts"]), text)
        self.assertTrue(sync.open_decisions(other))

    def test_each_question_is_closed_by_its_own_decision_only(self) -> None:
        other = copy.copy(self.record)
        packs = copy.deepcopy(self.record.packs)
        other.licence = lexicon_manifest.licence_record(self.record.in_build, self.record.marks_only, packs)
        questions = list(other.licence["decisions_for_the_owner"])
        own = [q for q in questions if lexicon_manifest.OWN_PART_MARK in q]
        self.assertEqual(len(questions), 2)
        self.assertEqual(len(own), 1)
        decided = {"date": "2099-01-01", "statement": "A recorded decision."}
        other.decisions = {"combined_file_licence": None, "own_part_licence": None}
        self.assertEqual(sync.open_decisions(other), questions)
        other.decisions = {"combined_file_licence": decided, "own_part_licence": None}
        self.assertEqual(sync.open_decisions(other), own)
        self.assertIn("A recorded decision.", sync.combined_licence_sentence(other))
        other.decisions = {"combined_file_licence": None, "own_part_licence": decided}
        self.assertEqual(sync.open_decisions(other), [q for q in questions if q not in own])
        other.decisions = {"combined_file_licence": decided, "own_part_licence": decided}
        self.assertEqual(sync.open_decisions(other), [])
        self.assertIn("The project's own part", sync.block_licence_status(other))

    def test_the_recorded_decision_claims_no_single_licence(self) -> None:
        decision = self.record.combined_licence_decision()
        if not decision:
            self.skipTest("no decision on the combined file is recorded")
        self.assertIn("no single licence", str(decision["statement"]))
        self.assertIn(str(decision["statement"]), sync.combined_licence_sentence(self.record))


def with_tail(record: sync.Record, words: int = 1200) -> sync.Record:
    """The record as a build that compiled a recognition list of its first pack would write it."""
    other = rebuilt(record, 0)
    pack = other.in_build[0]
    other.packs[pack]["recognition_words"] = {  # type: ignore[index]
        "list": "tools/dict-pipeline/sources/packs/" + pack + "/recognition_words.tsv.gz",
        "sha256": "ab" * 32,
        "words": words + 300,
        "what_the_list_holds": "single words; no count, no sentence, no definition",
        "sources": [{
            "id": "open-list", "title": "An Open Word List", "publisher": "A Group", "licence_url": "https://example.org/l",
            "class": other.packs[pack]["source_class"], "licence_as_stated": "CC BY 4.0",  # type: ignore[index]
            "url": "https://example.org/list", "taken": "that a word occurs in it", "words": words,
        }],
    }
    other.manifest["recognition_words"] = lexicon_manifest.recognition_record([pack], other.packs)  # type: ignore[index]
    other.outputs[sync.LEXICON_AKD]["recognition_tail"] = {  # type: ignore[index]
        "packs": [pack], "lists": {pack: {"file": "x", "sha256": "ab" * 32}}, "words": words,
        "left_out_of_the_lists": {sync.recognition_tail.LEFT_OUT_ENGINE: 250, sync.recognition_tail.LEFT_OUT_RECORD: 50},
    }
    return other


class RecognitionTailTest(unittest.TestCase):
    def setUp(self) -> None:
        self.record = sync.Record(REPO_ROOT)

    def test_a_file_without_a_tail_says_nothing_about_one(self) -> None:
        record = rebuilt(self.record, 0)
        record.manifest.pop("recognition_words", None)
        record.outputs[sync.LEXICON_AKD].pop("recognition_tail", None)  # type: ignore[union-attr]
        self.assertEqual(sync.recognition_sentence(record), "")
        self.assertNotIn(sync.RECOGNITION_ROLE, {row["role"] for row in record.sources()})
        self.assertNotIn("recognition tail", sync.notice_text(record))

    def test_the_tail_is_stated_with_its_sources_and_their_licences(self) -> None:
        record = with_tail(self.record)
        sentence = sync.recognition_sentence(record)
        self.assertIn("1,200 single words", sentence)
        self.assertIn("250 further words", sentence)
        self.assertIn(sentence, sync.summary_sentences(record))
        rows = [row for row in record.sources() if row["role"] == sync.RECOGNITION_ROLE]
        self.assertEqual([(row["id"], row["licence"], row["licence_is_spdx"]) for row in rows], [("open-list", "CC BY 4.0", "no")])
        notice = " ".join(sync.notice_text(record).split())
        self.assertIn("An Open Word List (A Group). License: CC BY 4.0. https://example.org/list", notice)
        self.assertIn("An Open Word List", sync.block_sources_table(record))

    def test_the_record_the_binary_and_the_pack_must_name_the_same_list(self) -> None:
        def problems(record: sync.Record) -> list:
            errors, _notes = sync.record_errors(record, strict_code=False)
            return [e for e in errors if "recognition" in e]

        self.assertEqual(problems(rebuilt(self.record, 0)), [])
        other = with_tail(self.record)
        pack = other.in_build[0]
        other.outputs[sync.LEXICON_AKD]["recognition_tail"]["lists"][pack]["sha256"] = "cd" * 32  # type: ignore[index]
        self.assertTrue(any("is not the one compiled into the binary" in e for e in problems(other)))
        other = with_tail(self.record)
        other.outputs[sync.LEXICON_AKD].pop("recognition_tail")  # type: ignore[union-attr]
        self.assertTrue(any("name different packs" in e for e in problems(other)))
        other = with_tail(self.record)
        other.packs[pack]["recognition_words"]["sources"][0]["class"] = "internal"  # type: ignore[index]
        self.assertTrue(any("has class 'internal'" in e for e in problems(other)))


class NumberPatternTest(unittest.TestCase):
    def test_forms_that_state_the_count(self) -> None:
        pattern = sync.number_pattern([70000, 234567])
        for text in (
            "70,000 words", "70000 words", "the 70k list", "(234,567)", "`234,567`-word",
            "\u096d\u0966,\u0966\u0966\u0966 \u0936\u092c\u094d\u0926",
            "\u0968,\u0969\u096a,\u096b\u096c\u096d \u0936\u092c\u094d\u0926",
        ):
            self.assertTrue(pattern.search(text), text)

    def test_other_numbers_are_left_alone(self) -> None:
        pattern = sync.number_pattern([70000, 234567])
        for text in (
            "170,000", "70,0001", "2,70,000", "1.70000", "x70000", "70000px", "70,000,000",
            "\u0968,\u096d\u0966,\u0966\u0966\u0966",
        ):
            self.assertIsNone(pattern.search(text), text)

    def test_indian_grouping(self) -> None:
        self.assertEqual(sync.indian_grouping(1234567), "12,34,567")
        self.assertEqual(sync.indian_grouping(70000), "70,000")
        self.assertEqual(sync.indian_grouping(999), "999")


if __name__ == "__main__":
    unittest.main()
