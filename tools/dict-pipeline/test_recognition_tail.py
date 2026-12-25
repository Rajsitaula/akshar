#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Tests of the recognition word lists of the packs and of the tail a build compiles from them.

The run folder here is written by the test: no file of a run of the vocabulary pipeline is read.
"""

from __future__ import annotations

import gzip
import json
import sys
import tempfile
import unittest
from pathlib import Path
from typing import Dict, List, Sequence

PIPELINE_DIR = Path(__file__).resolve().parent
if str(PIPELINE_DIR) not in sys.path:
    sys.path.insert(0, str(PIPELINE_DIR))

import akd_compiler as akd  # noqa: E402
import production_list as pl  # noqa: E402
import recognition_tail as rt  # noqa: E402
from test_production_list import row, write_list  # noqa: E402

ZWJ = "\u200d"
ZWNJ = "\u200c"
REGISTRY_COLUMNS = ["index", "id", "status", "class", "kind", "evidence", "licence", "bulk_distribution"]
REGISTRY = [
    ["0", "open-list", "used", "production", "word-list", "lexical", "CC BY 4.0", "cleared"],
    ["1", "open-text", "used", "production", "running-text", "text", "CC0 1.0", "cleared"],
    ["2", "wiki-text", "used", "pack", "running-text", "text", "CC BY-SA 4.0", "cleared"],
    ["3", "wiki-unsettled", "used", "pack", "running-text", "text", "CC BY-SA (not re-opened)", "unresolved"],
    ["4", "crawl", "used", "internal", "running-text", "text", "not stated", "unresolved"],
    ["5", "dropped", "skipped:held-out-split", "production", "running-text", "text", "CC0 1.0", "cleared"],
]


def write_run(folder: Path, rows: List[Dict[str, str]], shown: Dict[str, Sequence[int]]) -> None:
    """A run folder with the three files ``make`` reads."""
    write_list(folder / "production-cleared.tsv.gz", rows)
    with (folder / "registry.tsv").open("w", encoding="utf-8") as out:
        out.write("\t".join(REGISTRY_COLUMNS) + "\n")
        for cells in REGISTRY:
            out.write("\t".join(cells) + "\n")
    with gzip.open(folder / "research.tsv.gz", "wt", encoding="utf-8") as out:
        out.write("word\tcount\tsources\n")
        for word, indexes in shown.items():
            out.write(f"{word}\t1\t{','.join(str(i) for i in indexes)}\n")


class MakeListsTest(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp = tempfile.TemporaryDirectory()
        self.run = Path(self.tmp.name) / "run"
        self.packs = Path(self.tmp.name) / "packs"
        self.run.mkdir()

    def tearDown(self) -> None:
        self.tmp.cleanup()

    def make(self, rows: List[Dict[str, str]], shown: Dict[str, Sequence[int]], **choices: object) -> Dict[str, object]:
        write_run(self.run, rows, shown)
        return rt.make(self.run, self.packs, **choices)  # type: ignore[arg-type]

    def words(self, pack: str) -> Dict[str, tuple]:
        return rt.read_list(self.packs / pack / rt.LIST_FILE)

    def test_a_word_goes_to_the_pack_of_the_class_that_shows_it(self) -> None:
        self.make(
            [row("घर"), row("कलम"), row("विकि")],
            {"घर": [0, 1, 2], "कलम": [1], "विकि": [2]},
        )
        self.assertEqual(self.words("base"), {"घर": ("open-list", "open-text"), "कलम": ("open-text",)})
        self.assertEqual(self.words("open-sa"), {"विकि": ("wiki-text",)})

    def test_a_share_alike_source_does_not_keep_a_word_out_of_base(self) -> None:
        self.make([row("घर")], {"घर": [2, 0]})
        self.assertIn("घर", self.words("base"))
        self.assertEqual(self.words("open-sa"), {})

    def test_a_source_that_is_not_cleared_or_not_used_shows_nothing(self) -> None:
        summary = self.make([row("घर"), row("कलम"), row("मसी")], {"घर": [3], "कलम": [4, 5], "मसी": [3, 2]})
        self.assertEqual(self.words("base"), {})
        self.assertEqual(self.words("open-sa"), {"मसी": ("wiki-text",)})
        self.assertEqual(summary["causes"]["not stored: no cleared production or pack source"], 2)  # type: ignore[index]

    def test_a_row_the_reader_refuses_is_not_listed(self) -> None:
        self.make(
            [row("घर", distribution="eligible:unresolved-only"), row("कलम", validity_band="doubtful"), row("मसी")],
            {"घर": [0], "कलम": [0], "मसी": [0]},
        )
        self.assertEqual(list(self.words("base")), ["मसी"])

    def test_the_validity_column_is_chosen_by_name(self) -> None:
        rows = [row("घर", validity_band_strict="doubtful"), row("मसी")]
        self.make(rows, {"घर": [0], "मसी": [0]}, validity_column="validity_band_strict")
        self.assertEqual(list(self.words("base")), ["मसी"])
        record = json.loads((self.packs / "base" / rt.RECORD_FILE).read_text(encoding="utf-8"))
        self.assertEqual(record["made_from"]["validity_column"], "validity_band_strict")
        with self.assertRaises(pl.ListError):
            rt.make(self.run, self.packs, validity_column="validity_of_another_run")

    def test_a_word_is_stored_under_the_key_a_lookup_searches_for(self) -> None:
        joined = "अक्" + ZWNJ + "कल"
        summary = self.make([row(joined), row("घर")], {joined: [0], "घर": [1]})
        self.assertEqual(sorted(self.words("base")), ["अक्कल", "घर"])
        self.assertEqual(summary["causes"]["stored under its normal form"], 1)  # type: ignore[index]

    def test_two_spellings_of_one_key_share_one_row_in_base(self) -> None:
        joined = "अक्" + ZWNJ + "कल"
        self.make([row(joined), row("अक्कल")], {joined: [2], "अक्कल": [0]})
        self.assertEqual(self.words("base"), {"अक्कल": ("open-list",)})
        self.assertEqual(self.words("open-sa"), {})

    def test_the_record_names_each_source_with_its_licence_and_what_it_shows_alone(self) -> None:
        self.make([row("घर"), row("कलम"), row("मसी")], {"घर": [0, 1], "कलम": [1], "मसी": [1, 2]})
        record = json.loads((self.packs / "base" / rt.RECORD_FILE).read_text(encoding="utf-8"))
        self.assertEqual(record["words"], 3)
        by_id = {s["id"]: s for s in record["sources"]}
        self.assertEqual(by_id["open-text"]["licence"], "CC0 1.0")
        self.assertEqual(by_id["open-text"]["words"], 3)
        self.assertEqual(by_id["open-text"]["words_no_other_source_of_the_list_shows"], 2)
        self.assertEqual(by_id["open-list"]["words_no_other_source_of_the_list_shows"], 0)
        self.assertNotIn("wiki-text", by_id)
        self.assertEqual(record["sha256"], rt.sha256_file(self.packs / "base" / rt.LIST_FILE))

    def test_the_record_takes_title_address_and_doubts_from_the_source_folder(self) -> None:
        vocab = Path(self.tmp.name) / "vocab"
        (vocab / "open-list").mkdir(parents=True)
        (vocab / "open-list" / "SOURCE.json").write_text(json.dumps({
            "title": "An open list", "publisher": "Somebody", "url": ["https://example.org/list", "https://example.org/b"],
            "licence_url": "https://example.org/licence", "date": "2026-01-02", "uncertain": ["mined from web text"],
        }), encoding="utf-8")
        (vocab / "never-named").mkdir()
        (vocab / "never-named" / "SOURCE.json").write_text("not json: this folder must not be opened", encoding="utf-8")
        self.make([row("घर"), row("कलम")], {"घर": [0], "कलम": [1]}, vocab_dir=vocab)
        record = json.loads((self.packs / "base" / rt.RECORD_FILE).read_text(encoding="utf-8"))
        by_id = {s["id"]: s for s in record["sources"]}
        self.assertEqual(by_id["open-list"]["title"], "An open list")
        self.assertEqual(by_id["open-list"]["url"], "https://example.org/list")
        self.assertEqual(by_id["open-list"]["uncertain"], ["mined from web text"])
        self.assertEqual(by_id["open-text"]["title"], "")

    def test_the_same_run_gives_the_same_bytes(self) -> None:
        rows, shown = [row("घर"), row("कलम")], {"घर": [0], "कलम": [2]}
        self.make(rows, shown)
        first = {p: (self.packs / p / rt.LIST_FILE).read_bytes() for p in rt.PACK_ORDER}
        rt.make(self.run, self.packs)
        self.assertEqual(first, {p: (self.packs / p / rt.LIST_FILE).read_bytes() for p in rt.PACK_ORDER})


class EngineMarksTest(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp = tempfile.TemporaryDirectory()
        self.root = Path(self.tmp.name)
        self.run = self.root / "run"
        self.packs = self.root / "packs"
        self.run.mkdir()
        write_run(self.run, [row("घर"), row("घरमा"), row("कलम"), row("विकि")], {"घर": [0], "घरमा": [0], "कलम": [1], "विकि": [2]})
        rt.make(self.run, self.packs)
        self.lexicon = self.root / "akshar_ne_v1.tsv"
        self.lexicon.write_text("# akshar-dict-v1 locale=ne-NP\nघर\t200\t16\n", encoding="utf-8")
        self.unknown = self.root / "unrecognised.txt"
        self.unknown.write_text("कलम\nविकि\n", encoding="utf-8")

    def tearDown(self) -> None:
        self.tmp.cleanup()

    def test_a_word_the_engine_reads_is_marked_and_left_out_of_the_tail(self) -> None:
        summary = rt.mark(self.packs, rt.PACK_ORDER, self.unknown, self.lexicon)
        self.assertEqual(summary["base"], {"words": 3, "marked": 2, "not_marked": 1})
        self.assertEqual(rt.read_pack_list(self.packs / "base" / rt.LIST_FILE).engine, {"घर", "घरमा"})
        tail = rt.tail_of_packs(self.packs, ["base", "open-sa"], records=["घर"], alias_inputs=[])
        assert tail is not None
        self.assertEqual(tail.words, sorted(["कलम", "विकि"]))
        self.assertEqual(tail.left_out, {"a form the engine reads from a record": 1, "a record of the lexicon": 1})

    def test_the_record_says_which_lexicon_the_marks_were_made_for(self) -> None:
        self.assertEqual(rt.stale_marks(self.packs, ["base", "open-sa"], self.lexicon), ["base", "open-sa"])
        rt.mark(self.packs, rt.PACK_ORDER, self.unknown, self.lexicon)
        self.assertEqual(rt.stale_marks(self.packs, ["base", "open-sa"], self.lexicon), [])
        record = json.loads((self.packs / "base" / rt.RECORD_FILE).read_text(encoding="utf-8"))
        self.assertEqual(record["engine_marks"]["lexicon_sha256"], rt.sha256_file(self.lexicon))
        self.assertEqual(record["sha256"], rt.sha256_file(self.packs / "base" / rt.LIST_FILE))
        self.lexicon.write_text("# akshar-dict-v1 locale=ne-NP\nघर\t200\t16\nकलम\t90\t32\n", encoding="utf-8")
        self.assertEqual(rt.stale_marks(self.packs, ["base"], self.lexicon), ["base"])

    def test_making_the_lists_again_drops_the_marks(self) -> None:
        rt.mark(self.packs, rt.PACK_ORDER, self.unknown, self.lexicon)
        rt.make(self.run, self.packs)
        self.assertEqual(rt.read_pack_list(self.packs / "base" / rt.LIST_FILE).engine, set())
        self.assertEqual(rt.stale_marks(self.packs, ["base"], self.lexicon), ["base"])

    def test_a_list_word_that_was_never_checked_is_an_error(self) -> None:
        checked = self.root / "checked.txt"
        checked.write_text("घर\nकलम\n", encoding="utf-8")
        with self.assertRaises(pl.ListError):
            rt.mark(self.packs, ["base"], self.unknown, self.lexicon, checked)

    def test_a_row_with_an_unknown_mark_is_refused(self) -> None:
        path = self.packs / "base" / rt.LIST_FILE
        with gzip.open(path, "wt", encoding="utf-8") as out:
            out.write("घर\topen-list\tsomething\n")
        with self.assertRaises(pl.ListError):
            rt.read_pack_list(path)


class TailForBuildTest(unittest.TestCase):
    def test_records_and_alias_inputs_are_left_out(self) -> None:
        lists = {"base": {"घर": ("a",), "कलम": ("a", "b"), "गल्ति": ("b",), "मसी": ("b",)}}
        tail = rt.tail_for_build(lists, records=["घर"], alias_inputs=["गल्ति"])
        self.assertEqual(tail.words, sorted(["कलम", "मसी"]))
        self.assertEqual(tail.left_out, {"a record of the lexicon": 1, "an input of the alias table": 1})
        self.assertEqual(tail.by_pack, {"base": 2})
        self.assertEqual(tail.sources, {"a": 1, "b": 2})

    def test_a_word_of_two_packs_counts_for_base(self) -> None:
        lists = {"open-sa": {"घर": ("w",), "विकि": ("w",)}, "base": {"घर": ("a",)}}
        tail = rt.tail_for_build(lists, records=[], alias_inputs=[])
        self.assertEqual(tail.by_pack, {"base": 1, "open-sa": 1})
        self.assertEqual(tail.sources, {"a": 1, "w": 1})

    def test_a_key_that_cannot_be_found_is_left_out(self) -> None:
        lists = {"base": {"अक्" + ZWNJ + "कल": ("a",), "घर": ("a",)}}
        tail = rt.tail_for_build(lists, records=[], alias_inputs=[])
        self.assertEqual(tail.words, ["घर"])
        self.assertEqual(tail.left_out, {"no reachable key": 1})

    def test_every_tail_word_is_found_in_the_compiled_file_and_nothing_else_is(self) -> None:
        lists = {"base": {"घर": ("a",), "घरबार": ("a",), "कलम": ("a",), "कर्" + ZWJ + "यो": ("a",)}}
        tail = rt.tail_for_build(lists, records=["घर"], alias_inputs=[])
        data, stats = akd.compile_akd_bytes({"घर": (900, 16)}, {}, recognition_tail=tail.words)
        self.assertEqual(stats["recognition_tail_skipped"], 0)
        self.assertEqual(akd.AkdReader(data).tail_words(), tail.words)


if __name__ == "__main__":
    unittest.main()
