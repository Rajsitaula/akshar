#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Unit tests of the Akshar language model pipeline.

Run from the repository root:
    python3 -B -m unittest tools/lm/test_lm.py
"""

from __future__ import annotations

import bz2
import collections
import contextlib
import gzip
import hashlib
import io
import itertools
import json
import math
import random
import struct
import sys
import tempfile
import unittest
from pathlib import Path
from typing import Dict, List, Sequence, Tuple

TOOL_DIR = Path(__file__).resolve().parent
if str(TOOL_DIR) not in sys.path:
    sys.path.insert(0, str(TOOL_DIR))

import aklm  # noqa: E402
import corpus  # noqa: E402
import counts  # noqa: E402
import estimate  # noqa: E402
import extsort  # noqa: E402
import lmbuild  # noqa: E402
import lmeval  # noqa: E402
import lmtext  # noqa: E402
import reconstruct  # noqa: E402

ZWJ = "\u200d"
ZWNJ = "\u200c"


class TextTest(unittest.TestCase):
    def setUp(self) -> None:
        self.tokenizer = lmtext.Tokenizer()

    def test_classes_replace_numbers_and_foreign_words(self) -> None:
        tokens = self.tokenizer.tokenize("म 2026 मा WiFi router किन्छु")
        self.assertEqual(tokens, ["म", lmtext.NUM, "मा", lmtext.FOREIGN, "किन्छु"])

    def test_number_with_separators_is_one_token(self) -> None:
        self.assertEqual(self.tokenizer.tokenize("१,२३,४५६.७८ रुपैयाँ"), [lmtext.NUM, "रुपैयाँ"])

    def test_mixed_token_is_split_by_script(self) -> None:
        self.assertEqual(self.tokenizer.tokenize("५औँ"), [lmtext.NUM, "औँ"])
        self.assertEqual(self.tokenizer.tokenize("Facebookमा"), [lmtext.FOREIGN, "मा"])

    def test_sentences_end_at_danda_and_marks_not_at_latin_full_stop(self) -> None:
        text = "म घर जान्छु। तिमी आउँछौ? हो! डा. शर्मा आए॥"
        parts = [s.strip() for s in lmtext.split_sentences(text) if s.strip()]
        self.assertEqual(parts, ["म घर जान्छु", "तिमी आउँछौ", "हो", "डा. शर्मा आए"])

    def test_key_drops_joiners_and_the_written_form_keeps_them(self) -> None:
        written = self.tokenizer.tokenize("गर" + "\u094d" + ZWJ + "यो")[0]
        self.assertIn(ZWJ, written)
        self.assertEqual(lmtext.word_key(written), "गर्यो")

    def test_joiner_only_run_is_not_a_token(self) -> None:
        self.assertEqual(self.tokenizer.tokenize("घर " + ZWNJ + ZWJ + " बाटो"), ["घर", "बाटो"])

    def test_nfc_composes_nukta_letters_the_same_way_for_both_spellings(self) -> None:
        decomposed = self.tokenizer.tokenize(lmtext.nfc("क\u093cानुन"))
        composed = self.tokenizer.tokenize(lmtext.nfc("\u0958ानुन"))
        self.assertEqual(decomposed, composed)

    def test_overlong_or_markless_token_becomes_unknown(self) -> None:
        self.assertEqual(self.tokenizer.tokenize("क" * 40), [lmtext.UNK])

    def test_punctuation_is_not_a_token(self) -> None:
        self.assertEqual(self.tokenizer.tokenize("“घर”, (बाटो) - खेत;"), ["घर", "बाटो", "खेत"])


PLAIN_LETTERS = "कखगघचछजझटठडढणतथदधनपफबभमयरलवशषसह"


def distinct_lines(count: int) -> List[str]:
    """``count`` different three-word sentences."""
    size = len(PLAIN_LETTERS)
    return ["शब्द%s %sा घर जान्छ।" % (PLAIN_LETTERS[i % size], PLAIN_LETTERS[i // size]) for i in range(count)]


class CorpusTest(unittest.TestCase):
    def setUp(self) -> None:
        self.tokenizer = lmtext.Tokenizer()
        self.tmp = tempfile.TemporaryDirectory()
        self.dir = Path(self.tmp.name)

    def tearDown(self) -> None:
        self.tmp.cleanup()

    def test_sentence_sharing_eight_words_with_a_reference_is_dropped(self) -> None:
        reference = "एक दुई तीन चार पाँच छ सात आठ नौ"
        leak = corpus.build_leak_set([reference], self.tokenizer)
        lines = [
            "सुरु एक दुई तीन चार पाँच छ सात आठ अन्त।",  # shares eight in a row
            "एक दुई तीन चार पाँच छ सात फरक आठ।",  # shares only seven in a row
        ]
        stats = corpus.prepare_source("s", lines, self.dir / "s", leak, self.tokenizer)
        self.assertEqual(stats["dropped_benchmark_overlap"], 1)
        kept = "".join((self.dir / "s" / name).read_text("utf-8") for name in ("train.txt", "dev.txt", "test.txt"))
        self.assertIn("फरक", kept)
        self.assertNotIn("सुरु", kept)

    def test_overlap_is_found_across_punctuation_and_joiners(self) -> None:
        leak = corpus.build_leak_set(["एक, दुई; तीन चार पाँच छ सात आठ"], self.tokenizer)
        keys = lmtext.keys_of(self.tokenizer.tokenize("एक दुई तीन चार पाँच छ सात आठ"))
        self.assertTrue(corpus.overlaps_benchmark(keys, leak))
        self.assertFalse(corpus.overlaps_benchmark(keys[:7], leak))

    def test_split_is_stable_and_nested(self) -> None:
        for value in range(0, 1000, 7):
            small = corpus.split_of(value, 2)
            large = corpus.split_of(value, 10)
            self.assertEqual(small, corpus.split_of(value, 2))
            if small != "train":
                self.assertNotEqual(large, "train")

    def test_prepare_writes_disjoint_slices_and_removes_duplicates(self) -> None:
        lines = distinct_lines(400)
        lines += lines[:50]
        stats = corpus.prepare_source("s", lines, self.dir / "s", set(), self.tokenizer, 10)
        self.assertEqual(stats["dropped_duplicate"], 50)
        slices = {n: (self.dir / "s" / (n + ".txt")).read_text("utf-8").splitlines() for n in ("train", "dev", "test")}
        self.assertEqual(sum(len(v) for v in slices.values()), 400)
        self.assertFalse(set(slices["train"]) & set(slices["dev"]))
        self.assertFalse(set(slices["train"]) & set(slices["test"]))
        self.assertTrue(slices["dev"] and slices["test"])
        held = corpus.read_held_out(self.dir / "s" / "heldout.bin")
        self.assertEqual(len(held), len(slices["dev"]) + len(slices["test"]))

    def test_sentence_held_out_elsewhere_is_not_trained_on(self) -> None:
        lines = distinct_lines(300)
        corpus.prepare_source("small", lines, self.dir / "small", set(), self.tokenizer, 10)
        held = corpus.read_held_out(self.dir / "small" / "heldout.bin")
        stats = corpus.prepare_source("large", lines, self.dir / "large", set(), self.tokenizer, 2, held)
        self.assertGreater(stats["dropped_held_out_elsewhere"], 0)
        train = set((self.dir / "large" / "train.txt").read_text("utf-8").splitlines())
        for name in ("dev.txt", "test.txt"):
            self.assertFalse(train & set((self.dir / "small" / name).read_text("utf-8").splitlines()))

    def test_documents_file_numbers_every_training_sentence(self) -> None:
        pages = [distinct_lines(40)[i * 8 : i * 8 + 8] for i in range(5)]
        lines: List[str] = []
        for page in pages:
            lines += page + [corpus.DOC_BREAK]
        stats = corpus.prepare_source("p", lines, self.dir / "p", set(), self.tokenizer, 10, line_documents=False)
        train = (self.dir / "p" / "train.txt").read_text("utf-8").splitlines()
        docs = (self.dir / "p" / "train.docs").read_text("utf-8").splitlines()
        self.assertEqual(len(train), len(docs))
        self.assertEqual(stats["train_documents"], len(set(docs)))
        self.assertLessEqual(len(set(docs)), 5)
        self.assertEqual(docs, sorted(docs, key=int))
        page_of = {}
        for number, page in enumerate(pages):
            for line in page:
                page_of[" ".join(self.tokenizer.tokenize(next(iter(lmtext.split_sentences(lmtext.nfc(line))))))] = number
        by_document = collections.defaultdict(set)
        for sentence, document in zip(train, docs):
            by_document[document].add(page_of[sentence])
        self.assertTrue(all(len(found) == 1 for found in by_document.values()))

        stats = corpus.prepare_source("l", lines, self.dir / "l", set(), self.tokenizer, 10)
        docs = (self.dir / "l" / "train.docs").read_text("utf-8").splitlines()
        self.assertEqual(len(set(docs)), len(docs))
        self.assertEqual(stats["train_documents"], len(docs))

    def test_a_source_that_arrives_split_is_all_training_text(self) -> None:
        lines = distinct_lines(200)
        stats = corpus.prepare_source("s", lines, self.dir / "s", set(), self.tokenizer, 0)
        self.assertEqual(stats["train_sentences"], 200)
        self.assertEqual(stats["dev_sentences"] + stats["test_sentences"], 0)
        self.assertEqual((self.dir / "s" / "dev.txt").read_text("utf-8"), "")
        self.assertEqual(corpus.read_held_out(self.dir / "s" / "heldout.bin"), set())
        self.assertIn("already split", stats["split"])
        # what another source holds out is still left out of it
        corpus.prepare_source("other", lines, self.dir / "other", set(), self.tokenizer, 10)
        held = corpus.read_held_out(self.dir / "other" / "heldout.bin")
        stats = corpus.prepare_source("s", lines, self.dir / "s", set(), self.tokenizer, 0, held)
        self.assertEqual(stats["train_sentences"], 200 - len(held))
        for share in (-1, 26):
            with self.assertRaises(ValueError):
                corpus.prepare_source("s", lines, self.dir / "s", set(), self.tokenizer, share)

    def test_document_marks_can_name_the_group_of_a_document(self) -> None:
        sentences = distinct_lines(60)
        labels = ["first", "second", "first", "", "second writer", ""]
        path = self.dir / "marked.txt"
        with path.open("w", encoding="utf-8") as handle:
            for number, label in enumerate(labels):
                handle.write(corpus.DOC_BREAK + label + "\n")
                handle.write("".join(line + "\n" for line in sentences[number * 10 : number * 10 + 10]))
        lines = list(corpus.open_source({"reader": "text", "path": str(path)}))
        stats = corpus.prepare_source("g", lines, self.dir / "g", set(), self.tokenizer, 0, line_documents=False)
        docs = (self.dir / "g" / "train.docs").read_text("utf-8").splitlines()
        groups = (self.dir / "g" / "train.groups").read_text("utf-8").splitlines()
        self.assertEqual(len(docs), 60)
        self.assertEqual(len(groups), 60)
        self.assertEqual(stats["train_documents"], 6)
        # a label is one word; a document without a label is a group of its own
        self.assertEqual(
            [groups[i] for i in range(0, 60, 10)],
            ["first", "second", "first", "document-4", "secondwriter", "document-6"],
        )
        self.assertEqual(stats["train_groups"], 5)
        for document, group in zip(docs, groups):
            self.assertEqual(group, labels[int(document) - 1].replace(" ", "") or "document-" + document)
        # without any label there is no groups file, also not one left from an earlier run
        plain = [line for line in lines if not line.startswith(corpus.DOC_BREAK)]
        stats = corpus.prepare_source("g", plain, self.dir / "g", set(), self.tokenizer, 0)
        self.assertFalse((self.dir / "g" / "train.groups").exists())
        self.assertEqual(stats["train_groups"], 0)

    def test_short_and_foreign_sentences_are_dropped(self) -> None:
        lines = ["घर।", "this is an English sentence with घर।", "म घर जान्छु।"]
        stats = corpus.prepare_source("s", lines, self.dir / "s", set(), self.tokenizer)
        self.assertEqual(stats["dropped_short"], 1)
        self.assertEqual(stats["dropped_not_devanagari"], 1)
        self.assertEqual(stats["train_sentences"] + stats["dev_sentences"] + stats["test_sentences"], 1)

    def test_readers(self) -> None:
        plain = self.dir / "a.txt"
        plain.write_text("एक\nदुई\n", encoding="utf-8")
        self.assertEqual(list(corpus.read_text_file(plain)), ["एक", "दुई"])
        with gzip.open(self.dir / "a.txt.gz", "wt", encoding="utf-8") as handle:
            handle.write("तीन\n")
        self.assertEqual(list(corpus.read_text_file(self.dir / "a.txt.gz")), ["तीन"])
        with bz2.open(self.dir / "a.tsv.bz2", "wt", encoding="utf-8") as handle:
            handle.write("1\tnpi\tचार\nbroken line\n")
        self.assertEqual(list(corpus.read_text_file(self.dir / "a.tsv.bz2", 2)), ["चार"])

    def test_byte_slices_cover_a_file_exactly_once(self) -> None:
        path = self.dir / "big.txt"
        lines = ["पङ्क्ति %d %s" % (i, "क" * (i % 17)) for i in range(500)]
        path.write_text("\n".join(lines) + "\n", encoding="utf-8")
        for parts in (1, 3, 4, 7):
            joined = list(itertools.chain.from_iterable(corpus.read_text_slice(path, i, parts) for i in range(parts)))
            self.assertEqual(joined, lines)

    def test_wiki_markup_is_reduced_to_prose(self) -> None:
        text = (
            "{{Infobox|name={{nested|x}}}}\n== शीर्षक ==\n'''नेपाल''' [[एसिया|एसियाको]] देश हो।<ref>स्रोत</ref>\n"
            "{| class=wikitable\n| कोठा\n|}\n* सूचीको [[पङ्क्ति]]\n[[श्रेणी:देश]]\n"
        )
        self.assertEqual(list(corpus.wikitext_to_lines(text)), ["नेपाल एसियाको देश हो। ", "सूचीको पङ्क्ति"])

    def test_benchmark_references_are_found_in_this_repository(self) -> None:
        texts = list(itertools.islice(corpus.benchmark_reference_texts(lmbuild.REPO_ROOT, None), 50))
        self.assertTrue(texts)


class SortTest(unittest.TestCase):
    def test_count_sorter_merges_spilled_chunks(self) -> None:
        rnd = random.Random(1)
        keys = [struct.pack(">I", rnd.randrange(50)) for _ in range(3000)]
        with tempfile.TemporaryDirectory() as tmp:
            sorter = extsort.CountSorter(Path(tmp), "t", 4, chunk_keys=7)
            sorter.add_all(keys)
            got = list(sorter.sorted_counts())
        want = sorted(collections.Counter(keys).items())
        self.assertEqual(got, want)

    def test_truncate_sums_counts_of_a_prefix(self) -> None:
        stream = [(b"aaaa" + b"bbbb", 2), (b"aaaa" + b"cccc", 3), (b"bbbb" + b"aaaa", 1)]
        self.assertEqual(list(extsort.truncate_counts(stream, 4)), [(b"aaaa", 5), (b"bbbb", 1)])

    def test_record_sorter_sorts_across_chunks(self) -> None:
        rnd = random.Random(2)
        records = [struct.pack(">II", rnd.randrange(1000), i) for i in range(500)]
        with tempfile.TemporaryDirectory() as tmp:
            sorter = extsort.RecordSorter(Path(tmp), "r", 8, chunk_records=13)
            for record in records:
                sorter.add(record)
            self.assertEqual(list(sorter.sorted_records()), sorted(records))


def write_corpus(directory: Path, name: str, sentences: Sequence[Sequence[str]]) -> Path:
    path = directory / (name + ".txt")
    path.write_text("".join(" ".join(s) + "\n" for s in sentences), encoding="utf-8")
    return path


def random_sentences(rnd: random.Random, words: Sequence[str], count: int) -> List[List[str]]:
    weights = [1.0 / (i + 1) for i in range(len(words))]
    out = []
    for _ in range(count):
        length = 1 + min(int(rnd.expovariate(0.3)), 9)
        out.append(rnd.choices(words, weights, k=length))
    return out


WORDS = [chr(0x0915 + i) + "ा" + chr(0x0915 + (i * 7) % 33) for i in range(30)]


class CountTest(unittest.TestCase):
    def test_written_form_with_a_joiner_wins_only_when_it_is_the_common_one(self) -> None:
        plain = "गर्यो"
        joined = "गर" + "\u094d" + ZWJ + "यो"
        with tempfile.TemporaryDirectory() as tmp:
            a = write_corpus(Path(tmp), "a", [[joined, "घर"], [joined], [plain], ["घर"]])
            b = write_corpus(Path(tmp), "b", [[plain, "बाटो"], [plain], [joined], ["बाटो"]])
            types_a = counts.collect_types({"a": a})
            types_b = counts.collect_types({"b": b})
        self.assertEqual(types_a.surfaces[types_a.keys.index(plain)], joined)
        self.assertEqual(types_b.surfaces[types_b.keys.index(plain)], plain)
        self.assertEqual(types_a.counts[types_a.keys.index(plain)], [3])

    def test_window_counts_match_a_direct_count(self) -> None:
        rnd = random.Random(3)
        sentences = random_sentences(rnd, WORDS, 300)
        with tempfile.TemporaryDirectory() as tmp:
            tmp_dir = Path(tmp)
            train = write_corpus(tmp_dir, "train", sentences)
            types = counts.collect_types({"s": train})
            stats = counts.count_source(train, types, tmp_dir / "s.fwd", tmp_dir / "s.rev", tmp_dir / "t", chunk_keys=50)
            fwd = list(extsort.read_counts(tmp_dir / "s.fwd", 16))
            rev = list(extsort.read_counts(tmp_dir / "s.rev", 16))
            gids = counts.gid_table(types)
            unknown = counts.GID_FIRST_WORD + len(types.keys)
            want: collections.Counter = collections.Counter()
            for sentence in sentences:
                row = [0, 0, 0, 1] + [gids.get(w, unknown) for w in sentence] + [2, 0, 0, 0]
                for i in range(len(row) - 3):
                    want[struct.pack(">4I", *row[i : i + 4])] += 1
            self.assertEqual(fwd, sorted(want.items()))
            reversed_want = sorted((k[12:16] + k[8:12] + k[4:8] + k[0:4], c) for k, c in want.items())
            self.assertEqual(rev, reversed_want)
            self.assertEqual(stats["sentences"], 300)
            # Cutting the keys gives every bigram of the text.
            bigrams = dict(extsort.truncate_counts(iter(fwd), 8))
            direct: collections.Counter = collections.Counter()
            for sentence in sentences:
                row = [1] + [gids.get(w, unknown) for w in sentence] + [2]
                for pair in zip(row, row[1:]):
                    direct[struct.pack(">2I", *pair)] += 1
            for key, value in direct.items():
                self.assertEqual(bigrams[key], value)

    def test_mapping_to_a_small_vocabulary_merges_unknown_words(self) -> None:
        rnd = random.Random(4)
        sentences = random_sentences(rnd, WORDS, 300)
        with tempfile.TemporaryDirectory() as tmp:
            tmp_dir = Path(tmp)
            train = write_corpus(tmp_dir, "train", sentences)
            types = counts.collect_types({"s": train})
            counts.count_source(train, types, tmp_dir / "s.fwd", tmp_dir / "s.rev", tmp_dir / "t")
            vocabulary = counts.select_vocabulary(types, 8)
            self.assertEqual(len(vocabulary), 13)
            self.assertEqual(vocabulary.words[5:], sorted(vocabulary.words[5:]))
            table = counts.kid_table(types, vocabulary)
            stream = counts.merged_source_counts([tmp_dir / "s.fwd"], 2)
            counts.map_counts(stream, 2, table, tmp_dir / "m.fwd", tmp_dir / "t")
            got = list(extsort.read_counts(tmp_dir / "m.fwd", 8))
        want: collections.Counter = collections.Counter()
        for sentence in sentences:
            row = [0, 0, 0, 2] + [vocabulary.id_of(w) + 1 for w in sentence] + [3, 0, 0, 0]
            for i in range(len(row) - 3):
                want[struct.pack(">2I", row[i], row[i + 1])] += 1
        self.assertEqual(got, sorted(want.items()))
        self.assertTrue(any(key[:4] == counts.be(counts.KID_UNK) for key, _ in got))

    def test_vocabulary_of_one_source_ignores_the_others(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            a = write_corpus(Path(tmp), "a", [["घर", "घर", "बाटो", "बाटो"]])
            b = write_corpus(Path(tmp), "b", [["खेत", "खेत", "खेत", "घर"]])
            types = counts.collect_types({"a": a, "b": b})
        self.assertEqual(counts.select_vocabulary(types, 10, ["a"]).words[5:], ["घर", "बाटो"])
        self.assertEqual(counts.select_vocabulary(types, 1, ["b"]).words[5:], ["खेत"])
        self.assertEqual(counts.select_vocabulary(types, 10).words[5:], ["खेत", "घर", "बाटो"])


    def test_document_frequency_counts_each_document_once(self) -> None:
        rnd = random.Random(11)
        sentences = random_sentences(rnd, WORDS, 240)
        numbers = [i // 4 for i in range(len(sentences))]
        with tempfile.TemporaryDirectory() as tmp:
            tmp_dir = Path(tmp)
            train = write_corpus(tmp_dir, "train", sentences)
            docs = tmp_dir / "train.docs"
            docs.write_text("".join("%d\n" % n for n in numbers), encoding="utf-8")
            types = counts.collect_types({"s": train})
            paths = {k: tmp_dir / ("s.df%d" % k) for k in (1, 2, 3, 4)}
            stats = counts.count_document_frequency(train, docs, types, paths, tmp_dir / "t", chunk_keys=64)
            gids = counts.gid_table(types)
            unknown = counts.GID_FIRST_WORD + len(types.keys)
            self.assertEqual(stats["documents"], 60)
            for k in (1, 2, 3, 4):
                want: collections.Counter = collections.Counter()
                for document in range(60):
                    seen = set()
                    for sentence in sentences[document * 4 : document * 4 + 4]:
                        row = [counts.GID_BOS] + [gids.get(w, unknown) for w in sentence] + [counts.GID_EOS]
                        seen.update(tuple(row[i : i + k]) for i in range(len(row) - k + 1))
                    want.update(seen)
                got = {
                    tuple(int.from_bytes(key[i : i + 4], "big") for i in range(0, 4 * k, 4)): value
                    for key, value in extsort.read_counts(paths[k], 4 * k)
                }
                self.assertEqual(got, dict(want))
                self.assertEqual(stats["df%d_ngrams" % k], len(want))
            frequency = counts.read_word_document_frequency([paths[1]], types)
            word = max(frequency, key=lambda w: (frequency[w], w))
            direct = sum(1 for d in range(60) if any(word in s for s in sentences[d * 4 : d * 4 + 4]))
            self.assertEqual(frequency[word], direct)
            rare = min(frequency.values())
            everything = counts.select_vocabulary(types, 1000, min_count=1)
            limited = counts.select_vocabulary(
                types, 1000, min_count=1, document_frequency=frequency, min_documents=rare + 1
            )
            self.assertLess(len(limited), len(everything))
            self.assertTrue(all(frequency[w] > rare for w in limited.words[len(lmtext.SPECIAL_TOKENS) :]))

    def test_group_frequency_counts_a_group_once_wherever_its_sentences_are(self) -> None:
        rnd = random.Random(12)
        sentences = random_sentences(rnd, WORDS, 240)
        # documents of four sentences; the groups are scattered over the file
        labels = ["writer-%d" % ((i // 4) * 7 % 9) for i in range(len(sentences))]
        with tempfile.TemporaryDirectory() as tmp:
            tmp_dir = Path(tmp)
            train = write_corpus(tmp_dir, "train", sentences)
            groups = tmp_dir / "train.groups"
            groups.write_text("".join(label + "\n" for label in labels), encoding="utf-8")
            types = counts.collect_types({"s": train})
            paths = {k: tmp_dir / ("s.gf%d" % k) for k in (1, 2, 3, 4)}
            stats = counts.count_group_frequency(train, groups, types, paths, tmp_dir / "t", chunk_keys=64)
            gids = counts.gid_table(types)
            unknown = counts.GID_FIRST_WORD + len(types.keys)
            self.assertEqual(stats["groups"], 9)
            for k in (1, 2, 3, 4):
                found: Dict[Tuple[int, ...], set] = collections.defaultdict(set)
                for sentence, label in zip(sentences, labels):
                    row = [counts.GID_BOS] + [gids.get(w, unknown) for w in sentence] + [counts.GID_EOS]
                    for i in range(len(row) - k + 1):
                        found[tuple(row[i : i + k])].add(label)
                got = {
                    tuple(int.from_bytes(key[i : i + 4], "big") for i in range(0, 4 * k, 4)): value
                    for key, value in extsort.read_counts(paths[k], 4 * k)
                }
                self.assertEqual(got, {gram: len(names) for gram, names in found.items()})
                self.assertEqual(stats["gf%d_ngrams" % k], len(found))
                self.assertLessEqual(max(got.values()), 9)
            # a run of one group that is longer than a chunk is written in parts: the same numbers
            small = {k: tmp_dir / ("small.gf%d" % k) for k in (1, 2, 3, 4)}
            counts.count_group_frequency(train, groups, types, small, tmp_dir / "t", chunk_keys=3)
            for k in (1, 2, 3, 4):
                self.assertEqual(small[k].read_bytes(), paths[k].read_bytes())
            frequency = counts.read_word_document_frequency([paths[1]], types)
            rare = min(frequency.values())
            everything = counts.select_vocabulary(types, 1000, min_count=1)
            limited = counts.select_vocabulary(types, 1000, min_count=1, group_frequency=frequency, min_groups=rare + 1)
            self.assertLess(len(limited), len(everything))
            self.assertTrue(all(frequency[w] > rare for w in limited.words[len(lmtext.SPECIAL_TOKENS) :]))
            groups.write_text("".join(label + "\n" for label in labels[:-1]), encoding="utf-8")
            with self.assertRaises(ValueError):
                counts.count_group_frequency(train, groups, types, {1: paths[1]}, tmp_dir / "t")
            groups.write_text("".join(label + "\n" for label in labels + ["extra"]), encoding="utf-8")
            with self.assertRaises(ValueError):
                counts.count_group_frequency(train, groups, types, {1: paths[1]}, tmp_dir / "t")

    def test_documents_file_must_match_the_text(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            train = write_corpus(Path(tmp), "train", [["घर"], ["बाटो"]])
            docs = Path(tmp) / "train.docs"
            docs.write_text("1\n", encoding="utf-8")
            with self.assertRaises(ValueError):
                list(counts.read_documents(train, docs))
            docs.write_text("1\n1\n2\n", encoding="utf-8")
            with self.assertRaises(ValueError):
                list(counts.read_documents(train, docs))
            docs.write_text("1\n2\n", encoding="utf-8")
            self.assertEqual(list(counts.read_documents(train, docs)), [[["घर"]], [["बाटो"]]])


class ReferenceKneserNey:
    """A direct, slow interpolated modified Kneser-Ney estimate without cut-offs, written from
    the definition, to check the streaming estimator against."""

    def __init__(self, sentences: Sequence[Sequence[int]], order: int, vocab_size: int) -> None:
        self.order = order
        self.vocab_size = vocab_size
        raw: List[collections.Counter] = [collections.Counter() for _ in range(order + 1)]
        left: List[Dict[Tuple[int, ...], set]] = [collections.defaultdict(set) for _ in range(order + 1)]
        for sentence in sentences:
            row = [counts.ID_BOS] + list(sentence) + [counts.ID_EOS]
            for k in range(1, order + 1):
                for i in range(len(row) - k + 1):
                    gram = tuple(row[i : i + k])
                    raw[k][gram] += 1
                    if i > 0:
                        left[k][gram].add(row[i - 1])
        self.value: List[Dict[Tuple[int, ...], int]] = [{} for _ in range(order + 1)]
        for k in range(1, order + 1):
            for gram, count in raw[k].items():
                if k == order or gram[0] == counts.ID_BOS:
                    self.value[k][gram] = count
                else:
                    self.value[k][gram] = len(left[k][gram])
        self.value[1].pop((counts.ID_BOS,), None)
        self.discounts = [None] + [self._discounts(self.value[k], raw[k], k) for k in range(1, order + 1)]
        self.by_context: List[Dict[Tuple[int, ...], List[Tuple[int, int]]]] = [
            collections.defaultdict(list) for _ in range(order + 1)
        ]
        for k in range(1, order + 1):
            for gram, value in self.value[k].items():
                self.by_context[k][gram[:-1]].append((gram[-1], value))

    def _discounts(self, values: Dict[Tuple[int, ...], int], raw: collections.Counter, k: int) -> estimate.Discounts:
        counted = collections.Counter(values.values())
        if k == 1:
            # The estimator counts <s> among the unigram counts of counts with its raw count.
            counted[raw[(counts.ID_BOS,)]] += 1
        return estimate.discounts_from([0] + [counted[c] for c in (1, 2, 3, 4)], "mkn")

    def prob(self, context: Sequence[int], word: int) -> float:
        context = tuple(context)[-(self.order - 1) :] if self.order > 1 else ()
        return self._prob(context, word)

    def _prob(self, context: Tuple[int, ...], word: int) -> float:
        k = len(context) + 1
        entries = self.by_context[k].get(context)
        if k == 1:
            total = sum(value for _, value in entries)
            discount = self.discounts[1]
            gamma = sum(discount.of(value) for _, value in entries) / total
            value = self.value[1].get((word,), 0)
            if word == counts.ID_BOS:
                return 0.0
            seen = (value - discount.of(value)) / total if value else 0.0
            return seen + gamma / (self.vocab_size - 1)
        lower = self._prob(context[1:], word)
        if not entries:
            return lower
        total = sum(value for _, value in entries)
        discount = self.discounts[k]
        gamma = sum(discount.of(value) for _, value in entries) / total
        value = dict(entries).get(word, 0)
        seen = (value - discount.of(value)) / total if value else 0.0
        return seen + gamma * lower


def estimate_from(sentences: Sequence[Sequence[int]], order: int, vocab_size: int, tmp: Path, **options):
    lmbuild.write_windows(((s, 1) for s in sentences), order, tmp / "w.fwd", tmp / "w.rev", tmp / "sort")
    return estimate.estimate(tmp / "w.fwd", tmp / "w.rev", order, vocab_size, tmp / "est", **options)


def id_sentences(rnd: random.Random, vocab_size: int, count: int) -> List[List[int]]:
    ids = list(range(counts.ID_NUM, vocab_size - 2))  # two words are never seen, <unk> never seen
    weights = [1.0 / (i + 1) for i in range(len(ids))]
    return [rnd.choices(ids, weights, k=1 + min(int(rnd.expovariate(0.25)), 11)) for _ in range(count)]


class EstimateTest(unittest.TestCase):
    VOCAB = 24

    def setUp(self) -> None:
        self.tmp = tempfile.TemporaryDirectory()
        self.dir = Path(self.tmp.name)
        self.sentences = id_sentences(random.Random(5), self.VOCAB, 700)

    def tearDown(self) -> None:
        self.tmp.cleanup()

    def contexts(self, order: int) -> List[List[int]]:
        rnd = random.Random(6)
        out: List[List[int]] = [[counts.ID_BOS], []]
        for sentence in self.sentences[:60]:
            for i in range(len(sentence)):
                out.append(([counts.ID_BOS] + sentence)[max(0, i + 2 - order) : i + 1])
        out += [[rnd.randrange(3, self.VOCAB) for _ in range(order - 1)] for _ in range(60)]
        return [c[-(order - 1) :] if order > 1 else [] for c in out]

    def assert_normalised(self, model: estimate.NgramModel, order: int) -> None:
        for context in self.contexts(order):
            total = sum(model.prob(context, w) for w in range(self.VOCAB))
            self.assertAlmostEqual(total, 1.0, places=9, msg="context %s" % context)

    def test_modified_kneser_ney_matches_the_definition(self) -> None:
        for order in (1, 2, 3, 4):
            with self.subTest(order=order):
                model = estimate_from(self.sentences, order, self.VOCAB, self.dir / str(order), cutoffs=(1, 1, 1, 1))
                reference = ReferenceKneserNey(self.sentences, order, self.VOCAB)
                for k in range(1, order + 1):
                    want = reference.discounts[k].as_list()
                    for got, expected in zip(model.info["discounts"][k - 1], want):
                        self.assertAlmostEqual(got, expected, places=12)
                for context in self.contexts(order):
                    for word in range(self.VOCAB):
                        self.assertAlmostEqual(
                            model.prob(context, word), reference.prob(context, word), places=12,
                            msg="order %d context %s word %d" % (order, context, word),
                        )

    def test_every_scheme_and_cutoff_is_normalised(self) -> None:
        for order, smoothing, cutoffs in itertools.product((1, 2, 3, 4), estimate.SMOOTHINGS, ((1, 1, 1, 1), (1, 2, 2, 3))):
            with self.subTest(order=order, smoothing=smoothing, cutoffs=cutoffs):
                work = self.dir / ("%d%s%d" % (order, smoothing, cutoffs[1]))
                model = estimate_from(self.sentences, order, self.VOCAB, work, smoothing=smoothing, cutoffs=cutoffs)
                self.assert_normalised(model, order)
                self.assertEqual(model.prob([], counts.ID_BOS), 0.0)
                self.assertGreater(model.prob([], counts.ID_UNK), 0.0)

    def test_cutoffs_remove_rare_ngrams_but_keep_needed_prefixes(self) -> None:
        full = estimate_from(self.sentences, 3, self.VOCAB, self.dir / "full", cutoffs=(1, 1, 1))
        cut = estimate_from(self.sentences, 3, self.VOCAB, self.dir / "cut", cutoffs=(1, 3, 2))
        self.assertLess(cut.count(2), full.count(2))
        self.assertLess(cut.count(3), full.count(3))
        for ids, _ in cut.contexts(3):
            self.assertGreaterEqual(cut.find_node(ids[:2]), 0)

    def direct_counts(self, k: int, group: int) -> Tuple[collections.Counter, collections.Counter]:
        """Occurrences and document frequency of every k-gram; a document is ``group`` sentences."""
        raw: collections.Counter = collections.Counter()
        documents: collections.Counter = collections.Counter()
        for start in range(0, len(self.sentences), group):
            seen = set()
            for sentence in self.sentences[start : start + group]:
                row = [counts.ID_BOS] + list(sentence) + [counts.ID_EOS]
                grams = [tuple(row[i : i + k]) for i in range(len(row) - k + 1)]
                raw.update(grams)
                seen.update(grams)
            documents.update(seen)
        return raw, documents

    def write_document_counts(self, k: int, documents: collections.Counter) -> Path:
        path = self.dir / ("df%d" % k)
        rows = sorted((b"".join(counts.be(i + 1) for i in gram), value) for gram, value in documents.items())
        extsort.write_counts(path, iter(rows), 4 * k)
        return path

    def test_count_and_document_limits_decide_which_ngrams_are_stored(self) -> None:
        direct = {k: self.direct_counts(k, 20) for k in (2, 3)}
        paths = {k: self.write_document_counts(k, direct[k][1]) for k in (2, 3)}
        min_counts, min_documents = (1, 2, 2), (1, 3, 4)
        model = estimate_from(
            self.sentences, 3, self.VOCAB, self.dir / "lim", cutoffs=(1, 1, 1),
            min_counts=min_counts, document_paths=paths, min_documents=min_documents,
        )
        plain = estimate_from(self.sentences, 3, self.VOCAB, self.dir / "plain", cutoffs=(1, 1, 1))
        for k in (2, 3):
            raw, documents = direct[k]
            want = {g for g in raw if raw[g] >= min_counts[k - 1] and documents[g] >= min_documents[k - 1]}
            got = {tuple(ids) for ids, _ in model.contexts(k)}
            self.assertEqual(got, want)
            self.assertLess(len(got), plain.count(k))
            self.assertTrue(any(raw[g] >= min_counts[k - 1] and documents[g] < min_documents[k - 1] for g in raw))
        self.assert_normalised(model, 3)
        self.assertEqual(model.info["min_counts"], [1, 2, 2])
        self.assertEqual(model.info["min_documents"], [1, 3, 4])

    def test_group_limit_is_applied_together_with_the_document_limit(self) -> None:
        # documents of 20 sentences, groups of 100: a group is five documents
        by_document = {k: self.direct_counts(k, 20) for k in (2, 3)}
        by_group = {k: self.direct_counts(k, 100) for k in (2, 3)}
        (self.dir / "groups").mkdir()
        group_paths = {}
        for k in (2, 3):
            path = self.write_document_counts(k, by_group[k][1])
            group_paths[k] = path.rename(self.dir / "groups" / path.name)
        document_paths = {k: self.write_document_counts(k, by_document[k][1]) for k in (2, 3)}
        min_documents, min_groups = (1, 3, 3), (1, 3, 3)
        model = estimate_from(
            self.sentences, 3, self.VOCAB, self.dir / "both", cutoffs=(1, 1, 1),
            document_paths=document_paths, min_documents=min_documents, group_paths=group_paths, min_groups=min_groups,
        )
        only_documents = estimate_from(
            self.sentences, 3, self.VOCAB, self.dir / "docs", cutoffs=(1, 1, 1),
            document_paths=document_paths, min_documents=min_documents,
        )
        for k in (2, 3):
            documents, groups = by_document[k][1], by_group[k][1]
            want = {g for g in documents if documents[g] >= min_documents[k - 1] and groups[g] >= min_groups[k - 1]}
            self.assertEqual({tuple(ids) for ids, _ in model.contexts(k)}, want)
            # some n-gram is in enough documents, all of them in too few groups
            self.assertLess(model.count(k), only_documents.count(k))
        self.assert_normalised(model, 3)
        self.assertEqual(model.info["min_groups"], [1, 3, 3])
        with self.assertRaises(ValueError):
            estimate_from(self.sentences, 3, self.VOCAB, self.dir / "bad", min_groups=(1, 3, 2))

    def test_banned_ngrams_are_not_stored_and_the_model_stays_normalised(self) -> None:
        word = counts.be(5 + 1)

        def banned(key: bytes) -> bool:
            return any(key[i : i + 4] == word for i in range(0, len(key), 4))

        model = estimate_from(self.sentences, 3, self.VOCAB, self.dir / "ban", cutoffs=(1, 1, 1), banned=banned)
        for k in (2, 3):
            self.assertFalse(any(5 in ids for ids, _ in model.contexts(k)))
            self.assertGreater(model.count(k), 0)
        self.assert_normalised(model, 3)
        self.assertGreater(model.prob([6], 5), 0.0)

    def test_limits_that_fall_with_the_order_are_refused(self) -> None:
        for name in ("min_counts", "min_documents"):
            with self.assertRaises(ValueError):
                estimate_from(self.sentences, 3, self.VOCAB, self.dir / name, **{name: (1, 5, 3)})

    def test_entropy_pruning_shrinks_the_model_and_keeps_it_normalised(self) -> None:
        model = estimate_from(self.sentences, 3, self.VOCAB, self.dir / "p", cutoffs=(1, 1, 1))
        before = estimate.perplexity(model, self.sentences[:200])["perplexity"]
        sizes = [model.counts()]
        for threshold in (1e-5, 1e-3):
            pruned = estimate.entropy_prune(model, threshold)
            sizes.append(pruned.counts())
            self.assert_normalised(pruned, 3)
            for ids, _ in pruned.contexts(3):
                self.assertGreaterEqual(pruned.find_node(ids[:2]), 0)
            after = estimate.perplexity(pruned, self.sentences[:200])["perplexity"]
            self.assertGreater(after, before * 0.999)
        self.assertEqual(sizes[0][0], sizes[2][0])
        self.assertGreater(sum(sizes[0]), sum(sizes[1]))
        self.assertGreater(sum(sizes[1]), sum(sizes[2]))
        self.assertEqual(model.counts(), sizes[0], "pruning must not change its input")

    def test_higher_order_helps_on_text_with_structure(self) -> None:
        rnd = random.Random(7)
        cycle = list(range(5, 17))
        sentences = []
        for _ in range(500):
            start = rnd.randrange(len(cycle))
            sentences.append([cycle[(start + i) % len(cycle)] for i in range(6)])
        train, held = sentences[:400], sentences[400:]
        scores = []
        for order in (1, 2):
            model = estimate_from(train, order, self.VOCAB, self.dir / ("s%d" % order))
            scores.append(estimate.perplexity(model, held)["perplexity"])
        self.assertLess(scores[1], scores[0] / 3)

    def test_perplexity_counts_unknown_words(self) -> None:
        model = estimate_from(self.sentences, 2, self.VOCAB, self.dir / "u")
        result = estimate.perplexity(model, [[5, counts.ID_UNK, 6], [7]])
        self.assertAlmostEqual(result["oov_rate"], 0.25)
        self.assertEqual(result["events"], 6)
        self.assertTrue(math.isfinite(result["perplexity"]))


class FormatTest(unittest.TestCase):
    VOCAB = 40

    @classmethod
    def setUpClass(cls) -> None:
        cls.tmp = tempfile.TemporaryDirectory()
        cls.dir = Path(cls.tmp.name)
        rnd = random.Random(8)
        cls.sentences = id_sentences(rnd, cls.VOCAB, 900)
        cls.model = estimate_from(cls.sentences, 4, cls.VOCAB, cls.dir / "m", cutoffs=(1, 1, 1, 2))
        letters = [chr(c) for c in range(0x0915, 0x0939)]
        words = set()
        while len(words) < cls.VOCAB - 5:
            words.add("".join(rnd.choices(letters, k=rnd.randrange(1, 6))))
        cls.words = list(lmtext.SPECIAL_TOKENS) + sorted(words)
        cls.surfaces = list(cls.words)
        cls.surfaces[9] = cls.words[9][0] + ZWNJ + cls.words[9][1:] if len(cls.words[9]) > 1 else cls.words[9] + ZWJ
        cls.char_model = lmbuild.build_char_model(cls.words[5:], 3, cls.dir / "c", (1, 1, 1))

    @classmethod
    def tearDownClass(cls) -> None:
        cls.tmp.cleanup()

    def build(self, layout: int, prob_bits: int, bow_bits: int) -> bytes:
        char_table = aklm.encode_table(self.char_model, aklm.LAYOUT_COLUMNS, 8, 8)
        return aklm.write_model(
            self.model, self.words, self.surfaces, char_table, 3, layout, prob_bits, bow_bits, {"name": "t"}
        )


    def test_fewer_codebook_levels_cost_accuracy_and_keep_the_layout(self) -> None:
        full = aklm.write_model(self.model, self.words, self.words)
        errors = []
        for levels in (256, 32, 8):
            data = aklm.write_model(self.model, self.words, self.words, levels=levels)
            self.assertEqual(len(data), len(full))
            reader = aklm.AklmModel(data)
            for k in range(1, self.model.order + 1):
                codes = {reader.table._field(k, i, 1) for i in range(reader.table.count[k])}
                self.assertLessEqual(len(codes), levels)
            error = 0.0
            for k in range(1, self.model.order + 1):
                for i, p in enumerate(self.model.probs[k]):
                    if p > aklm.MIN_PROB:
                        error += abs(reader.table.log_prob_at(k, i) - math.log(p))
            errors.append(error)
        self.assertLess(errors[0], errors[1])
        self.assertLess(errors[1], errors[2])
        with self.assertRaises(ValueError):
            aklm.Quantizer([0.0, -1.0], 8, False, levels=1)

    def test_both_layouts_give_the_probabilities_of_the_model(self) -> None:
        for layout, prob_bits, bow_bits, tolerance in ((1, 8, 8, 0.25), (2, 8, 8, 0.25), (1, 16, 16, 2e-3), (2, 16, 8, 0.1)):
            with self.subTest(layout=layout, prob_bits=prob_bits, bow_bits=bow_bits):
                reader = aklm.AklmModel(self.build(layout, prob_bits, bow_bits))
                self.assertEqual(reader.order, 4)
                self.assertEqual(reader.vocab_size, self.VOCAB)
                self.assertEqual(reader.meta, {"name": "t"})
                worst = 0.0
                for sentence in self.sentences[:80]:
                    state = reader.start_state
                    context = [counts.ID_BOS]
                    for word in sentence + [counts.ID_EOS]:
                        exact = math.log(self.model.prob(context[-3:], word))
                        worst = max(worst, abs(reader.log_prob(state, word) - exact))
                        state = reader.next_state(state, word)
                        context.append(word)
                self.assertLess(worst, tolerance)

    def test_sixteen_bit_layouts_agree_with_each_other(self) -> None:
        a = aklm.AklmModel(self.build(1, 16, 16))
        b = aklm.AklmModel(self.build(2, 16, 16))
        for sentence in self.sentences[:40]:
            state_a, state_b = a.start_state, b.start_state
            for word in sentence:
                self.assertEqual(a.log_prob(state_a, word), b.log_prob(state_b, word))
                state_a, state_b = a.next_state(state_a, word), b.next_state(state_b, word)
                self.assertEqual(state_a, state_b)

    def test_bit_packed_layout_is_smaller(self) -> None:
        self.assertLess(len(self.build(2, 8, 8)), len(self.build(1, 8, 8)))

    def test_vocabulary_round_trip(self) -> None:
        reader = aklm.AklmModel(self.build(1, 8, 8))
        for public in range(5, self.VOCAB):
            self.assertEqual(reader.word_of(public), self.surfaces[public])
            self.assertEqual(reader.word_id(self.words[public]), public)
            self.assertEqual(reader.word_id(self.surfaces[public]), public)
        self.assertEqual(reader.word_id("अआइईउऊ"), 0)
        self.assertEqual(reader.word_id("१२३"), reader.NUM)
        self.assertEqual(reader.word_id("hello"), reader.FOREIGN)
        for special in range(5):
            self.assertIsNone(reader.word_of(special))
        self.assertIsNone(reader.word_of(self.VOCAB))

    def test_state_keeps_the_longest_history_with_continuations(self) -> None:
        reader = aklm.AklmModel(self.build(1, 8, 8))
        for sentence in self.sentences[:60]:
            state = reader.start_state
            history = [counts.ID_BOS]
            for word in sentence:
                state = reader.next_state(state, word)
                history.append(word)
                ids = reader.unpack_state(state)
                self.assertLessEqual(len(ids), 3)
                self.assertEqual(ids, history[len(history) - len(ids) :])
                if ids:
                    node = self.model.find_node(ids)
                    self.assertGreaterEqual(node, 0)
                    self.assertGreater(self.model.begins[len(ids)][node + 1], self.model.begins[len(ids)][node])
                longer = history[-(len(ids) + 1) :]
                if len(longer) > len(ids) and len(longer) <= 3:
                    node = self.model.find_node(longer)
                    self.assertTrue(
                        node < 0 or self.model.begins[len(longer)][node + 1] == self.model.begins[len(longer)][node]
                    )
                self.assertEqual(reader.pack_state(ids), state)

    def test_probabilities_of_a_state_sum_to_about_one(self) -> None:
        reader = aklm.AklmModel(self.build(2, 16, 16))
        state = reader.start_state
        for word in self.sentences[0][:3]:
            total = sum(math.exp(reader.log_prob(state, w)) for w in range(self.VOCAB) if w != counts.ID_BOS)
            self.assertAlmostEqual(total, 1.0, places=2)
            state = reader.next_state(state, word)

    def test_predictions_are_the_best_words_in_order(self) -> None:
        reader = aklm.AklmModel(self.build(1, 8, 8))
        state = reader.next_state(reader.start_state, self.sentences[0][0])
        top = reader.predict(state, 10)
        self.assertEqual(len(top), 10)
        scores = [score for _, score in top]
        self.assertEqual(scores, sorted(scores, reverse=True))
        self.assertTrue(all(word >= 5 for word, _ in top))
        best = max(reader.log_prob(state, w) for w in range(5, self.VOCAB))
        self.assertEqual(scores[0], best)

    def test_unknown_word_score_is_finite_and_prefers_word_like_strings(self) -> None:
        reader = aklm.AklmModel(self.build(1, 8, 8))
        state = reader.start_state
        likely = reader.unknown_word_log_prob(state, self.words[7] + self.words[8])
        for text in ("", "abc", "\u0915" * 30, "\u094d\u094d\u094d", "🙂"):
            self.assertTrue(math.isfinite(reader.unknown_word_log_prob(state, text)), text)
        self.assertLess(reader.unknown_word_log_prob(state, "\u094d\u093e\u094d\u093e\u0902\u0902\u094d"), likely)
        self.assertEqual(
            reader.unknown_word_log_prob(state, "कख"), reader.log_prob(state, 0) + reader.char_log_prob("कख")
        )

    def test_damaged_files_are_refused(self) -> None:
        data = self.build(1, 8, 8)
        rnd = random.Random(9)
        for _ in range(200):
            position = rnd.randrange(len(data))
            damaged = bytearray(data)
            damaged[position] ^= 1 << rnd.randrange(8)
            with self.assertRaises(aklm.FormatError, msg="bit flip at %d" % position):
                aklm.AklmModel(bytes(damaged))
        for cut in (0, 3, 27, 100, len(data) - 1):
            with self.assertRaises(aklm.FormatError):
                aklm.AklmModel(data[:cut])
        with self.assertRaises(aklm.FormatError):
            aklm.AklmModel(data + b"\0")

    def test_quantiser_error_is_bounded(self) -> None:
        rnd = random.Random(10)
        values = [-rnd.expovariate(0.4) for _ in range(5000)] + [0.0] * 50
        for bits, mean_bound, worst_bound in ((8, 0.02, 3.0), (16, 1e-4, 1e-3)):
            quantizer = aklm.Quantizer(values, bits, True)
            self.assertAlmostEqual(quantizer.decode(quantizer.encode(0.0)), 0.0, delta=0.0 if bits == 8 else 1e-5)
            errors = [abs(quantizer.decode(quantizer.encode(v)) - v) for v in values]
            self.assertLess(sum(errors) / len(errors), mean_bound)
            self.assertLess(max(errors), worst_bound)
            self.assertLess(max(quantizer.encode(v) for v in values), 1 << bits)


class FixtureTest(unittest.TestCase):
    """The committed fixture is what the pipeline writes today, and the Kotlin parity test reads it."""

    def test_fixture_files_are_reproduced_byte_for_byte(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            files = lmbuild.fixture_files(Path(tmp))
        for name, data in files.items():
            committed = (lmbuild.FIXTURE_DIR / name).read_bytes()
            self.assertEqual(data, committed, "%s differs: run python3 -B tools/lm/lmbuild.py fixture" % name)

    def test_expected_values_hold_for_the_committed_models(self) -> None:
        models = {name: aklm.AklmModel((lmbuild.FIXTURE_DIR / (name + ".aklm")).read_bytes())
                  for name, _, _, _ in lmbuild.FIXTURE_MODELS}
        tokenizer = lmtext.Tokenizer()
        checked = collections.Counter()
        for line in (lmbuild.FIXTURE_DIR / "tiny.expected.tsv").read_text("utf-8").split("\n"):
            if not line or line.startswith("#"):
                continue
            parts = line.split("\t")
            kind = parts[0]
            checked[kind] += 1
            if kind == "K":
                text = parts[1].replace("\\t", "\t").replace("\\n", "\n")
                sentences = [tokenizer.tokenize(s) for s in lmtext.split_sentences(lmtext.nfc(text))]
                self.assertEqual(" / ".join(" ".join(s) for s in sentences if s), parts[2])
                continue
            model = models[parts[1]]
            if kind == "W":
                self.assertEqual(model.word_id(parts[2]), int(parts[3]))
                continue
            state = model.start_state
            if parts[2] != "-":
                for token in parts[2].split(" "):
                    state = model.next_state(state, model.word_id(token))
            if kind == "P":
                word = model.EOS if parts[3] == lmtext.EOS else model.word_id(parts[3])
                self.assertAlmostEqual(model.log_prob(state, word), float(parts[4]), places=8)
                self.assertAlmostEqual(float(parts[4]), float(parts[5]), delta=0.01)
            elif kind == "U":
                self.assertAlmostEqual(model.unknown_word_log_prob(state, parts[3]), float(parts[4]), places=8)
            elif kind == "T":
                want = [(int(a), float(b)) for a, b in (item.split(":") for item in parts[3].split(" "))]
                got = model.predict(state, len(want))
                self.assertEqual([w for w, _ in got], [w for w, _ in want])
        for kind in "WPUTK":
            self.assertGreater(checked[kind], 5)

    def test_fixture_text_shares_nothing_with_a_benchmark(self) -> None:
        tokenizer = lmtext.Tokenizer()
        leak = corpus.build_leak_set(corpus.benchmark_reference_texts(lmbuild.REPO_ROOT, None), tokenizer, 4)
        text = (lmbuild.FIXTURE_DIR / "sentences.txt").read_text("utf-8")
        for sentence in lmtext.split_sentences(lmtext.nfc(text)):
            keys = lmtext.keys_of(tokenizer.tokenize(sentence))
            self.assertFalse(corpus.overlaps_benchmark(keys, leak, 4), sentence)


class SourcesTest(unittest.TestCase):
    def setUp(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            self.registry = lmbuild.load_sources(Path(tmp))

    def test_every_source_names_a_pack_class_register_and_licence(self) -> None:
        packs = lmbuild.packs()
        self.assertEqual(set(packs), {"base", "open-sa", "internal"})
        for identifier, source in self.registry.items():
            self.assertIn(source["pack"], packs, identifier)
            self.assertEqual(source["class"], packs[source["pack"]]["class"], identifier)
            for field in ("reader", "path", "register", "licence", "licence_spdx", "url", "attribution"):
                self.assertTrue(source.get(field), "%s lacks %s" % (identifier, field))
            share_alike = "SA" in str(source["licence_spdx"])
            self.assertEqual(share_alike, source["pack"] == "open-sa", identifier)

    def test_selection_by_pack_and_resource(self) -> None:
        base = lmbuild.select_sources(self.registry, ["base"])
        self.assertTrue(base)
        self.assertTrue(all(self.registry[s]["pack"] == "base" for s in base))
        with_internal = lmbuild.select_sources(self.registry, ["base", "internal"])
        self.assertEqual(len(with_internal), len(base) + 4)
        self.assertEqual(lmbuild.select_sources(self.registry, ["base", "internal"], None, ["indiccorp-v2-ne"]), base)
        self.assertEqual(len(lmbuild.select_sources(self.registry, ["all"])), len(self.registry))
        with self.assertRaises(SystemExit):
            lmbuild.select_sources(self.registry, ["no-such-pack"])

    def test_quarantined_resource_is_refused(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            survey = Path(tmp) / "reports" / "resources"
            survey.mkdir(parents=True)
            (survey / "resources.json").write_text('[{"id": "tatoeba-npi", "status": "quarantined"}]', "utf-8")
            with self.assertRaises(SystemExit):
                lmbuild.load_sources(Path(tmp))

    def test_local_sources_are_internal_whatever_the_file_says(self) -> None:
        entry = {"id": "local-text", "reader": "text", "path": "/nowhere/text.txt", "register": "literary"}
        with tempfile.TemporaryDirectory() as tmp:
            data = Path(tmp)
            path = data / lmbuild.LOCAL_SOURCES_NAME
            path.write_text(json.dumps({"sources": [entry]}), encoding="utf-8")
            registry = lmbuild.load_sources(data)
            self.assertEqual(len(registry), len(self.registry) + 1)
            self.assertEqual((registry["local-text"]["class"], registry["local-text"]["pack"]), ("internal", "internal"))
            self.assertEqual(lmbuild.raw_path(data, registry["local-text"]), Path("/nowhere/text.txt"))
            self.assertEqual(lmbuild.output_dir(data, registry, ["local-text"]), data / "lm" / "internal")
            base = lmbuild.select_sources(registry, ["base"])
            self.assertEqual(lmbuild.output_dir(data, registry, base + ["local-text"]), data / "lm" / "internal")
            summary = lmbuild.licence_summary([registry[s] for s in base + ["local-text"]])
            self.assertEqual(summary["model_licence"], "NONE")
            self.assertIn("never shipped", summary["status"])
            self.assertIn("local-text", lmbuild.select_sources(registry, ["internal"]))
            for change in ({"pack": "base"}, {"class": "production"}, {"id": "tatoeba-npi"}):
                path.write_text(json.dumps({"sources": [dict(entry, **change)]}), encoding="utf-8")
                with self.assertRaises(SystemExit):
                    lmbuild.load_sources(data)
            path.write_text(json.dumps({"sources": [entry, entry]}), encoding="utf-8")
            with self.assertRaises(SystemExit):
                lmbuild.load_sources(data)

    def test_output_folder_and_licence_follow_the_packs(self) -> None:
        data = Path("/data")
        cases = (
            (["base"], "packs/base", "CC-BY-4.0"),
            (["open-sa"], "packs/open-sa", "CC-BY-SA-4.0"),
            (["base", "open-sa"], "experiments", "NONE"),
            (["internal"], "internal", "NONE"),
            (["base", "open-sa", "internal"], "internal", "NONE"),
        )
        for packs, folder, licence in cases:
            chosen = lmbuild.select_sources(self.registry, packs)
            self.assertEqual(lmbuild.output_dir(data, self.registry, chosen), data / "lm" / folder)
            summary = lmbuild.licence_summary([self.registry[s] for s in chosen])
            self.assertEqual(summary["model_licence"], licence)
            self.assertEqual(summary["packs"], sorted(packs))
        everything = [self.registry[s] for s in lmbuild.select_sources(self.registry, ["all"])]
        self.assertEqual(len(lmbuild.licence_summary(everything)["attributions"]), 7)

    def test_a_pooled_model_or_a_low_count_needs_the_experiment_flag(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            common = ["--data-dir", tmp, "build", "--tag", "t", "--name", "n"]
            with contextlib.redirect_stderr(io.StringIO()) as errors:
                with self.assertRaises(SystemExit):
                    lmbuild.main(common + ["--pack", "base", "--pack", "open-sa"])
                with self.assertRaises(SystemExit):
                    lmbuild.main(common + ["--pack", "base", "--cutoffs", "1,1,2,2"])
            self.assertIn("--experiment", errors.getvalue())

    def test_mixture_weight_is_written_and_can_be_changed(self) -> None:
        data = (lmbuild.FIXTURE_DIR / "tiny-bits.aklm").read_bytes()
        self.assertEqual(aklm.AklmModel(data).mixture_weight, 1.0)
        weighted = aklm.with_mixture_weight(data, 0.25)
        reader = aklm.AklmModel(weighted)
        self.assertEqual(reader.mixture_weight, 0.25)
        self.assertEqual(reader.log_prob(reader.start_state, 7), aklm.AklmModel(data).log_prob(reader.start_state, 7))
        self.assertEqual(aklm.AklmModel(aklm.with_mixture_weight(weighted, 2.0)).mixture_weight, 2.0)
        self.assertEqual(len(aklm.with_mixture_weight(weighted, 2.0)), len(weighted))
        with self.assertRaises(ValueError):
            aklm.with_mixture_weight(data, 0.0)

    def test_recorded_command_hides_the_data_directory(self) -> None:
        line = lmbuild.command_line(["--data-dir", "/home/someone/data", "build", "--name", "a b", "--data-dir=/x"])
        self.assertEqual(line, "python3 -B tools/lm/lmbuild.py --data-dir DATA build --name 'a b'")
        line = lmbuild.command_line(["build", "--exclude-words", "/private/words.txt", "--remove-ngrams=/private/n.txt"])
        self.assertEqual(
            line, "python3 -B tools/lm/lmbuild.py --data-dir DATA build --exclude-words LIST --remove-ngrams=LIST"
        )

    def _pack_folder(self, root: Path, pack: str, used: Sequence[str]) -> Path:
        folder = root / "lm" / "packs" / pack
        folder.mkdir(parents=True)
        data = (lmbuild.FIXTURE_DIR / "tiny-bits.aklm").read_bytes()
        (folder / "m.aklm").write_bytes(data)
        records = [dict(self.registry[s], raw_sha256="00", raw_date="2026-12-24", raw_file="f") for s in used]
        manifest = {
            "file": "m.aklm", "sha256": hashlib.sha256(data).hexdigest(), "size_bytes": len(data), "order": 3,
            "vocab_size": 45, "ngrams": [1, 2, 3], "mixture_weight": 0.5, "sources": records,
            "licences": lmbuild.licence_summary(records), "build_commands": ["c"],
            "reconstruction_guard": {"longest_ngram_words": 3},
        }
        (folder / "m.manifest.json").write_text(json.dumps(manifest), "utf-8")
        (root / "licence.txt").write_text("licence text", "utf-8")
        return folder

    def test_pack_manifest_lists_sources_files_and_licence(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            used = lmbuild.select_sources(self.registry, ["open-sa"])
            folder = self._pack_folder(Path(tmp), "open-sa", used)
            document = lmbuild.write_pack(Path(tmp), "open-sa", "0.1.0", ["m"], Path(tmp) / "licence.txt")
            self.assertEqual(json.loads((folder / "PACK.json").read_text("utf-8")), document)
            self.assertEqual((folder / "LICENSE").read_text("utf-8"), "licence text")
            self.assertEqual(document["licence_spdx"], "CC-BY-SA-4.0")
            self.assertEqual([s["id"] for s in document["sources"]], sorted(used))
            for source in document["sources"]:
                self.assertTrue(source["url"] and source["sha256"] and source["date"] and source["attribution"])
            self.assertEqual(document["files"][0]["build_commands"], ["c"])
            self.assertIn("Wikipedia", document["attribution"])

    def test_pack_manifest_refuses_a_model_of_another_pack_or_a_changed_file(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            mixed = lmbuild.select_sources(self.registry, ["open-sa", "base"])
            folder = self._pack_folder(Path(tmp), "open-sa", mixed)
            with self.assertRaises(SystemExit):
                lmbuild.write_pack(Path(tmp), "open-sa", "0.1.0", ["m"], Path(tmp) / "licence.txt")
            self.assertFalse((folder / "PACK.json").exists())
            with self.assertRaises(SystemExit):
                lmbuild.write_pack(Path(tmp), "internal", "0.1.0", ["m"], Path(tmp) / "licence.txt")
        with tempfile.TemporaryDirectory() as tmp:
            folder = self._pack_folder(Path(tmp), "base", lmbuild.select_sources(self.registry, ["base"]))
            (folder / "m.aklm").write_bytes(b"changed")
            with self.assertRaises(SystemExit):
                lmbuild.write_pack(Path(tmp), "base", "0.1.0", ["m"], Path(tmp) / "licence.txt")


    def test_name_filter_rejects_name_pairs_and_words_after_an_honorific(self) -> None:
        words = list(lmtext.SPECIAL_TOKENS) + sorted(["घर", "राम", "श्री", "शर्मा", "गयो"])
        vocabulary = counts.Vocabulary(words, list(words))

        def key(*names: str) -> bytes:
            return b"".join(counts.be(vocabulary.index[n] + 1) for n in names)

        names = ["राम", "शर्मा", "नभएको"]
        self.assertIsNone(lmbuild.name_filter(vocabulary, names, "off"))
        pair = lmbuild.name_filter(vocabulary, names, "pair")
        self.assertTrue(pair(key("राम", "शर्मा")))
        self.assertTrue(pair(key("घर", "राम", "शर्मा")))
        self.assertTrue(pair(key("श्री", "घर")))
        self.assertTrue(pair(key("श्री", "राम", "गयो")))
        self.assertFalse(pair(key("राम", "गयो")))
        self.assertFalse(pair(key("राम", "घर", "शर्मा")))
        self.assertFalse(pair(key("घर", "श्री")))
        self.assertFalse(pair(key("घर", "गयो")))
        every = lmbuild.name_filter(vocabulary, names, "any")
        self.assertTrue(every(key("राम", "गयो")))
        self.assertTrue(every(key("घर", "शर्मा")))
        self.assertFalse(every(key("घर", "गयो")))
        with self.assertRaises(ValueError):
            lmbuild.name_filter(vocabulary, names, "some")

    def test_person_names_come_only_from_person_evidence(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "names.tsv.gz"
            rows = ["# word\tevidence", "राम\twikidata:person,wikidata:label", "पोखरा\tgeonames", "थापा\tsurnames:label"]
            with gzip.open(path, "wt", encoding="utf-8") as handle:
                handle.write("\n".join(rows) + "\n")
            self.assertEqual(lmbuild.load_person_names(path), ["राम"])


class ReconstructionTest(unittest.TestCase):
    """The reconstruction test finds memorised text and passes once the limits remove it."""

    VOCAB = 40
    SECRET = [30, 31, 32, 33, 34, 35, 36, 37, 30, 33, 31]  # eleven words of one document only

    def setUp(self) -> None:
        self.tmp = tempfile.TemporaryDirectory()
        self.dir = Path(self.tmp.name)
        rnd = random.Random(21)
        common = [w for w in range(5, 30)]
        self.sentences = [rnd.choices(common, k=rnd.randrange(2, 7)) for _ in range(400)]
        self.documents = [i // 2 for i in range(400)]
        for _ in range(4):  # the same long sentence four times, all in document 900
            self.sentences.append(list(self.SECRET))
            self.documents.append(900)
        self.words = list(lmtext.SPECIAL_TOKENS) + [chr(0x0915 + i) + "ा" for i in range(self.VOCAB - 5)]
        self.train = self.dir / "train.txt"
        self.train.write_text(
            "".join(" ".join(self.words[i] for i in s) + "\n" for s in self.sentences), encoding="utf-8"
        )
        self.docs = self.dir / "train.docs"
        self.docs.write_text("".join("%d\n" % d for d in self.documents), encoding="utf-8")

    def tearDown(self) -> None:
        self.tmp.cleanup()

    def model(self, name: str, **options) -> aklm.AklmModel:
        built = estimate_from(self.sentences, 3, self.VOCAB, self.dir / name, cutoffs=(1, 1, 1), **options)
        return aklm.AklmModel(aklm.write_model(built, self.words, self.words))

    def document_counts(self, k: int) -> Path:
        seen: Dict[Tuple[int, ...], set] = collections.defaultdict(set)
        for sentence, document in zip(self.sentences, self.documents):
            row = [counts.ID_BOS] + list(sentence) + [counts.ID_EOS]
            for i in range(len(row) - k + 1):
                seen[tuple(row[i : i + k])].add(document)
        path = self.dir / ("df%d" % k)
        rows = sorted((b"".join(counts.be(i + 1) for i in gram), len(found)) for gram, found in seen.items())
        extsort.write_counts(path, iter(rows), 4 * k)
        return path

    def test_a_memorised_sentence_of_one_document_is_found(self) -> None:
        result = reconstruct.reconstruction_test(self.model("open"), [(self.train, self.docs)])
        self.assertEqual(result["longest_run_words"], len(self.SECRET))
        self.assertEqual(result["spans_recovered"], len(self.SECRET) - 8 + 1)
        self.assertEqual(result["spans_recovered_from_one_document"], len(self.SECRET) - 8 + 1)
        # the first word is supplied: a common word is the likelier start of a sentence
        self.assertEqual(result["longest_run_of_chosen_words"], len(self.SECRET) - 1)
        self.assertEqual(result["spans_of_chosen_words_only_from_one_document"], len(self.SECRET) - 1 - 8 + 1)
        self.assertFalse(result["passed"])

    def test_a_sentence_in_several_documents_is_not_a_single_document_span(self) -> None:
        self.documents[-1] = 901
        self.docs.write_text("".join("%d\n" % d for d in self.documents), encoding="utf-8")
        result = reconstruct.reconstruction_test(self.model("two"), [(self.train, self.docs)])
        self.assertEqual(result["longest_run_words"], len(self.SECRET))
        self.assertEqual(result["spans_recovered_from_one_document"], 0)
        self.assertTrue(result["passed"])

    def test_document_limit_removes_the_memorised_sentence(self) -> None:
        paths = {k: self.document_counts(k) for k in (2, 3)}
        model = self.model("limited", document_paths=paths, min_documents=(1, 2, 2))
        result = reconstruct.reconstruction_test(model, [(self.train, self.docs)])
        self.assertLess(result["longest_run_words"], 8)
        self.assertEqual(result["spans_recovered"], 0)
        self.assertTrue(result["passed"])

    def test_a_sentence_in_several_documents_of_one_group_is_found_by_group(self) -> None:
        # the long sentence is in four documents, all by one writer
        for i in range(4):
            self.documents[-1 - i] = 900 + i
        self.docs.write_text("".join("%d\n" % d for d in self.documents), encoding="utf-8")
        groups = self.dir / "train.groups"
        groups.write_text(
            "".join("writer-%d\n" % (7 if d >= 900 else d % 5) for d in self.documents), encoding="utf-8"
        )
        model = self.model("grouped")
        by_document = reconstruct.reconstruction_test(model, [(self.train, self.docs)])
        self.assertTrue(by_document["passed"])
        self.assertEqual(by_document["unit"], "document")
        by_group = reconstruct.reconstruction_test(model, [(self.train, groups)], unit="group")
        self.assertEqual(by_group["unit"], "group")
        self.assertEqual(by_group["spans_recovered_from_one_document"], len(self.SECRET) - 8 + 1)
        self.assertFalse(by_group["passed"])
        manifest = {"sources": [{"id": "a"}]}
        self.assertEqual(
            reconstruct.model_sources(self.dir, manifest, "group"),
            [(self.dir / "corpus" / "a" / "train.txt", self.dir / "corpus" / "a" / "train.groups")],
        )
        with self.assertRaises(SystemExit):
            reconstruct.model_sources(self.dir, {"sources": [{"id": "a"}, {"id": "b"}]}, "group")

    def test_targeted_removal_reaches_a_passing_model_in_a_few_rounds(self) -> None:
        vocabulary = counts.Vocabulary(self.words, list(self.words))
        removals = self.dir / "removals.txt"
        listed: set = set()
        plain = self.model("round0")
        for rounds in range(6):
            banned = lmbuild.removal_filter(lmbuild.read_removals(removals, vocabulary))
            model = self.model("round%d" % (rounds + 1), banned=banned)
            found: List[Tuple[int, ...]] = []
            result = reconstruct.reconstruction_test(model, [(self.train, self.docs)], removals=found)
            if result["passed"]:
                break
            self.assertTrue(found)
            self.assertTrue(all(len(ngram) >= 2 and model.table.find_node(list(ngram)) >= 0 for ngram in found))
            listed.update(" ".join(self.words[i] for i in ngram) for ngram in found)
            removals.write_text("".join(line + "\n" for line in sorted(listed)), encoding="utf-8")
        self.assertTrue(result["passed"])
        self.assertLess(result["longest_run_words"], len(self.SECRET))
        self.assertLessEqual(len(listed), 8)
        kept = sum(model.table.count[k] for k in (2, 3))
        self.assertGreater(kept, 0.95 * sum(plain.table.count[k] for k in (2, 3)))

    def test_removal_list_rejects_every_ngram_that_contains_a_listed_one(self) -> None:
        vocabulary = counts.Vocabulary(self.words, list(self.words))
        path = self.dir / "list.txt"
        path.write_text(
            "%s %s\n%s %s %s\nnot-a-word %s\n\n%s\n"
            % (self.words[6], self.words[7], self.words[8], self.words[9], self.words[10], self.words[6], self.words[11]),
            encoding="utf-8",
        )
        removals = lmbuild.read_removals(path, vocabulary)
        self.assertEqual({words: len(keys) for words, keys in removals.items()}, {2: 1, 3: 1})
        banned = lmbuild.removal_filter(removals)

        def key(*ids: int) -> bytes:
            return b"".join(counts.be(i + 1) for i in ids)

        self.assertTrue(banned(key(6, 7)))
        self.assertTrue(banned(key(5, 6, 7)))
        self.assertTrue(banned(key(6, 7, 5)))
        self.assertTrue(banned(key(8, 9, 10)))
        self.assertTrue(banned(key(5, 8, 9, 10)))
        self.assertFalse(banned(key(7, 6)))
        self.assertFalse(banned(key(8, 9)))
        self.assertFalse(banned(key(6, 5, 7)))
        self.assertIsNone(lmbuild.removal_filter({}))
        self.assertIsNone(lmbuild.any_filter(None, None))
        both = lmbuild.any_filter(banned, lambda k: k == key(12, 13), None)
        self.assertTrue(both(key(12, 13)) and both(key(6, 7)) and not both(key(13, 12)))

    def test_choices_are_the_most_probable_next_words(self) -> None:
        built = estimate_from(self.sentences, 3, self.VOCAB, self.dir / "choices", cutoffs=(1, 1, 1))
        rnd = random.Random(22)
        # 4 codebook levels make most scores equal: ties must come out in id order
        for levels in (256, 4):
            model = aklm.AklmModel(aklm.write_model(built, self.words, self.words, levels=levels))
            reader = reconstruct.GreedyReader(model, top=3)
            states = [model.start_state, 0]
            for sentence in self.sentences[:40] + [self.SECRET]:
                state = model.start_state
                for word in sentence:
                    state = model.next_state(state, word)
                    states.append(state)
            states += [model.next_state(0, rnd.randrange(5, self.VOCAB)) for _ in range(20)]
            for state in set(states):
                scored = sorted(
                    (-model.log_prob(state, w), w) for w in range(self.VOCAB) if w != aklm.AklmModel.BOS
                )
                self.assertEqual(list(reader.choices(state)), [w for _, w in scored[:3]], "levels %d" % levels)

    def test_choices_look_past_the_unigram_list_when_it_runs_out(self) -> None:
        built = estimate_from(self.sentences, 2, self.VOCAB, self.dir / "short", cutoffs=(1, 1))
        model = aklm.AklmModel(aklm.write_model(built, self.words, self.words, levels=4))
        reader = reconstruct.GreedyReader(model, top=3)
        reader.top_unigrams = reader.top_unigrams[:2]
        for state in (0, model.start_state, model.next_state(0, 7)):
            scored = sorted((-model.log_prob(state, w), w) for w in range(self.VOCAB) if w != aklm.AklmModel.BOS)
            self.assertEqual(list(reader.choices(state)), [w for _, w in scored[:3]])


class EvaluationTest(unittest.TestCase):


    def test_reference_fit_finds_the_better_model_and_mixture_rows_follow_the_definition(self) -> None:
        fixture = Path(lmbuild.__file__).resolve().parent / "fixture"
        good = aklm.AklmModel((fixture / "tiny-columns.aklm").read_bytes())
        tokenizer = lmtext.Tokenizer()
        lines = []
        for raw in (fixture / "sentences.txt").read_text("utf-8").splitlines()[:60]:
            for sentence in lmtext.split_sentences(lmtext.nfc(raw)):
                tokens = tokenizer.tokenize(sentence)
                if tokens:
                    lines.append(tokens)
        # a second model that knows only half of the text, built with the same pipeline pieces
        words = sorted({lmtext.word_key(t) for tokens in lines[::2] for t in tokens if t[0] != "<"})
        vocabulary = list(lmtext.SPECIAL_TOKENS) + words
        index = {w: i for i, w in enumerate(vocabulary)}
        with tempfile.TemporaryDirectory() as tmp:
            sentences = [[index.get(lmtext.word_key(t), index.get(t, 0)) for t in tokens] for tokens in lines[::2]]
            built = estimate_from(sentences, 2, len(vocabulary), Path(tmp) / "m", cutoffs=(1, 1))
            poor = aklm.AklmModel(aklm.write_model(built, vocabulary, vocabulary))
            path = Path(tmp) / "text.txt"
            path.write_text("".join(" ".join(t) + "\n" for t in lines), encoding="utf-8")
            rows, count, unknown = lmeval.mixture_rows([good, poor], path)
            fitted = lmeval.reference_fit([good, poor], path)
        self.assertEqual(count, sum(len(t) for t in lines))
        self.assertEqual(len(rows), count + len(lines))
        direct = sum(1 for tokens in lines for t in tokens if good.word_id(t) == 0 and poor.word_id(t) == 0)
        self.assertEqual(unknown, direct)
        self.assertLess(unknown, count // 5)
        state = good.start_state
        first = lines[0][0]
        own = good.word_id(first)
        expected = good.log_prob(state, own) if own or first[0] == "<" else good.unknown_word_log_prob(state, first)
        self.assertAlmostEqual(rows[0][0], expected, places=9)
        missing = next(t for tokens in lines for t in tokens if t[0] != "<" and poor.word_id(t) == 0)
        self.assertLessEqual(poor.unknown_word_log_prob(poor.start_state, missing), poor.log_prob(poor.start_state, 0))
        weights = fitted["weights"]
        self.assertAlmostEqual(sum(weights), 1.0, places=6)
        self.assertGreater(weights[0], weights[1])
        even = lmeval.mixture_log_likelihood(rows, [0.5, 0.5])
        self.assertGreaterEqual(lmeval.mixture_log_likelihood(rows, weights), even - 1e-9)
        self.assertEqual(lmeval.spec_weights([good, poor], "a,b=1,3"), [0.25, 0.75])

    def test_weight_command_stores_the_weight_and_updates_the_manifest(self) -> None:
        fixture = Path(lmbuild.__file__).resolve().parent / "fixture"
        with tempfile.TemporaryDirectory() as tmp:
            folder = Path(tmp) / "lm" / "packs" / "base"
            folder.mkdir(parents=True)
            data = (fixture / "tiny-columns.aklm").read_bytes()
            (folder / "m.aklm").write_bytes(data)
            (folder / "m.manifest.json").write_text(json.dumps({"sha256": "x", "build_commands": ["a"]}), "utf-8")
            with contextlib.redirect_stderr(io.StringIO()):
                self.assertEqual(lmbuild.main(["--data-dir", tmp, "weight", "--model", "packs/base/m.aklm", "--weight", "0.25"]), 0)
            written = (folder / "m.aklm").read_bytes()
            manifest = json.loads((folder / "m.manifest.json").read_text("utf-8"))
        model = aklm.AklmModel(written)
        self.assertAlmostEqual(model.mixture_weight, 0.25)
        self.assertEqual(manifest["sha256"], hashlib.sha256(written).hexdigest())
        self.assertEqual(manifest["size_bytes"], len(written))
        self.assertEqual(len(manifest["build_commands"]), 2)
        plain = aklm.AklmModel(data)
        self.assertEqual(model.log_prob(model.start_state, 7), plain.log_prob(plain.start_state, 7))

    def test_reference_text_measures_what_a_direct_computation_gives(self) -> None:
        fixture = Path(lmbuild.__file__).resolve().parent / "fixture"
        model = aklm.AklmModel((fixture / "tiny-columns.aklm").read_bytes())
        tokenizer = lmtext.Tokenizer()
        lines = []
        for raw in (fixture / "sentences.txt").read_text("utf-8").splitlines()[:40]:
            for sentence in lmtext.split_sentences(lmtext.nfc(raw)):
                tokens = tokenizer.tokenize(sentence)
                if tokens:
                    lines.append(tokens + ["नभएकोशब्द"])
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "text.txt"
            path.write_text("".join(" ".join(t) + "\n" for t in lines), encoding="utf-8")
            got = lmeval.reference_text(model, path)
        total = opened = 0.0
        events = words = unknown = targets = 0
        hits = [0, 0, 0]
        for tokens in lines:
            state = model.start_state
            for token in tokens:
                word = model.word_id(token)
                score = model.log_prob(state, word)
                total += score
                if word == 0 and token[0] != "<":
                    opened += model.unknown_word_log_prob(state, token)
                else:
                    opened += score
                unknown += word == 0
                if token[0] != "<":
                    targets += 1
                    top = [w for w, _ in model.predict(state, 5)]
                    if word != 0 and word in top:
                        rank = top.index(word)
                        hits[0] += rank < 1
                        hits[1] += rank < 3
                        hits[2] += 1
                words += 1
                events += 1
                state = model.next_state(state, word)
            end = model.log_prob_end(state)
            total += end
            opened += end
            events += 1
        self.assertEqual(got["words"], words)
        self.assertEqual(got["sentences"], len(lines))
        self.assertAlmostEqual(got["oov_rate"], unknown / words, places=5)
        self.assertGreater(unknown, 0)
        self.assertAlmostEqual(got["ppl"], math.exp(-total / events), places=6)
        self.assertAlmostEqual(got["ppl_open"], math.exp(-opened / events), places=6)
        self.assertEqual([got["top1"], got["top3"], got["top5"]], [round(h / targets, 6) for h in hits])
        self.assertGreater(hits[2], 0)

    def test_auc(self) -> None:
        self.assertEqual(lmeval.auc([3.0, 4.0], [1.0, 2.0]), 1.0)
        self.assertEqual(lmeval.auc([1.0, 2.0], [3.0, 4.0]), 0.0)
        self.assertEqual(lmeval.auc([1.0, 1.0], [1.0, 1.0]), 0.5)
        self.assertAlmostEqual(lmeval.auc([1.0, 3.0], [2.0, 2.0]), 0.5)

    def test_corruption_changes_a_word_by_one_edit(self) -> None:
        rnd = random.Random(1)
        changed = 0
        for _ in range(200):
            word = "नेपालीहरू"
            other = lmeval.corrupt(word, rnd)
            self.assertLessEqual(abs(len(other) - len(word)), 1)
            changed += other != word
        self.assertGreater(changed, 150)

    def test_phrase_summary_counts_variants_that_score_lower(self) -> None:
        rows = [
            ["p0", "original", -10.0, 0, 3],
            ["p0", "scramble", -12.0, 0, 3],
            ["p0", "scramble", -9.0, 0, 3],
            ["p0", "swap", -11.0, 0, 3],
            ["p0", "substitute", -20.0, 1, 3],
        ]
        entry = lmeval.phrase_summary(rows)["p0"]
        self.assertEqual((entry["scramble_variants"], entry["scramble_lower"]), (2, 1))
        self.assertEqual((entry["swap_lower"], entry["substitute_lower"]), (1, 1))
        self.assertEqual(entry["unknown_words"], 0)

    def test_register_bias_lists_the_words_one_register_overuses(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            types = counts.TypeList(["opus-globalvoices-ne", "tatoeba-npi"])
            for key, row in (("\u0915", [900, 900]), ("\u0916", [400, 0]), ("\u0917", [0, 100]), ("\u0918", [50, 1])):
                types.keys.append(key)
                types.surfaces.append(key)
                types.counts.append(row)
            folder = lmbuild.counts_dir(Path(tmp), "t")
            folder.mkdir(parents=True)
            types.write(folder / "types.tsv")
            result = lmeval.register_bias(Path(tmp), "t", ["news"], ["conversational"], top=2)
            self.assertEqual(result["tokens_by_register"], {"conversational": 1001, "news": 1350})
            self.assertEqual([r["word"] for r in result["over_represented"]], ["\u0916", "\u0918"])
            self.assertEqual(result["over_represented"][0]["against"], 0)
            self.assertAlmostEqual(result["shares"]["focus_tokens_in_words_16x_more_frequent"], 450 / 1350)
            with self.assertRaises(SystemExit):
                lmeval.register_bias(Path(tmp), "t", ["literary"], ["news"])

    def test_model_spec_resolves_paths_and_keeps_weights(self) -> None:
        spec, paths = lmeval.model_spec(Path("/d"), "packs/base/a.aklm,/x/b.aklm=0.2,0.8")
        self.assertEqual(spec, "/d/lm/packs/base/a.aklm,/x/b.aklm=0.2,0.8")
        self.assertEqual(paths, [Path("/d/lm/packs/base/a.aklm"), Path("/x/b.aklm")])


class LocalSourceTest(unittest.TestCase):
    """The whole path for a source that exists on one machine only: listed in the data directory,
    already split, documents and their groups marked in the text."""

    SECRET = "कागज नदी पहाड बादल सपना आकाश जून तारा बिहान साँझ रात"

    def write_source(self, path: Path) -> None:
        rnd = random.Random(31)
        common = random_sentences(rnd, WORDS, 900)
        with path.open("w", encoding="utf-8") as handle:
            for document in range(90):
                handle.write(corpus.DOC_BREAK + "writer-%d\n" % (document % 6))
                for sentence in common[document * 10 : document * 10 + 10]:
                    handle.write(" ".join(sentence) + "\n")
                if document in (6, 12, 18):  # one writer, three documents, the same long passage
                    handle.write("%s %s\n" % (WORDS[document % len(WORDS)], self.SECRET))

    def build(self, data: Path, name: str, *options: str) -> Dict[str, object]:
        with contextlib.redirect_stdout(io.StringIO()):
            lmbuild.main([
                "--data-dir", str(data), "build", "--tag", "t", "--name", name, "--source", "local-text",
                "--order", "3", "--vocab", "1000", "--cutoffs", "1,2,2", "--reconstruction-test", *options,
            ])
        manifest = json.loads((data / "lm" / "internal" / (name + ".manifest.json")).read_text("utf-8"))
        return manifest

    def test_prepare_count_and_build_with_limits_in_groups(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            data = Path(tmp) / "data"
            raw = Path(tmp) / "elsewhere" / "text.txt"
            raw.parent.mkdir()
            data.mkdir()
            self.write_source(raw)
            entry = {
                "id": "local-text", "reader": "text", "path": str(raw), "documents": "marked",
                "held_out_percent": 0, "register": "literary", "licence": "none",
            }
            (data / lmbuild.LOCAL_SOURCES_NAME).write_text(json.dumps({"sources": [entry]}), encoding="utf-8")
            fleurs = Path(tmp) / "fleurs"
            fleurs.mkdir()
            with contextlib.redirect_stdout(io.StringIO()):
                lmbuild.main(["--data-dir", str(data), "prepare", "--source", "local-text", "--fleurs-dir", str(fleurs)])
                lmbuild.main(["--data-dir", str(data), "count", "--tag", "t", "--source", "local-text"])
                lmbuild.main(["--data-dir", str(data), "docfreq", "--tag", "t", "--source", "local-text"])
            stats = json.loads((data / "corpus" / "local-text" / "stats.json").read_text("utf-8"))
            self.assertEqual((stats["train_documents"], stats["train_groups"]), (90, 6))
            self.assertEqual(stats["dev_sentences"], 0)
            cdir = lmbuild.counts_dir(data, "t")
            self.assertEqual(json.loads((cdir / "local-text.gf.json").read_text("utf-8"))["groups"], 6)

            # three documents satisfy a limit of two documents: the passage comes out, and the
            # test by document does not object, the test by group does
            by_document = self.build(data, "by-document", "--min-df", "1,2,2")
            self.assertEqual(by_document["licences"]["model_licence"], "NONE")
            self.assertIsNone(by_document["dev"]["perplexity"])
            test = by_document["reconstruction_guard"]["reconstruction_test"]["top_1"]
            self.assertGreaterEqual(test["longest_run_words"], 11)
            self.assertTrue(test["passed"])
            with contextlib.redirect_stdout(io.StringIO()):
                failed = reconstruct.main([
                    "--data-dir", str(data), "--model", "lm/internal/by-document.aklm", "--unit", "group",
                ])
            self.assertEqual(failed, 1)

            by_group = self.build(data, "by-group", "--min-df", "1,2,2", "--min-groups", "1,2,2", "--guard-unit", "group")
            guard = by_group["reconstruction_guard"]
            self.assertEqual(guard["smallest_number_of_groups_by_order"], [1, 2, 2])
            self.assertEqual(guard["reconstruction_test"]["top_1"]["unit"], "group")
            self.assertLess(guard["reconstruction_test"]["top_1"]["longest_run_words"], 8)
            self.assertTrue(guard["reconstruction_test"]["top_1"]["passed"])
            self.assertLess(by_group["ngrams"][2], by_document["ngrams"][2])

            # a word only one writer uses leaves the vocabulary
            limited = self.build(data, "words", "--min-word-groups", "2")
            self.assertLess(limited["vocab_size"], by_document["vocab_size"])
            model = aklm.AklmModel((data / "lm" / "internal" / "words.aklm").read_bytes())
            self.assertEqual(model.word_id(self.SECRET.split()[3]), aklm.AklmModel.UNKNOWN)

            # lists handed in by the builder: a word that never enters the vocabulary, and n-grams
            # that are never stored, beside the list the guard rounds make
            secret = self.SECRET.split()
            words = Path(tmp) / "elsewhere" / "words.txt"
            words.write_text(secret[0] + "\n" + "two words\n", encoding="utf-8")
            ngrams = Path(tmp) / "elsewhere" / "ngrams.txt"
            ngrams.write_text("%s %s\n" % (secret[4], secret[5]), encoding="utf-8")
            plain = aklm.AklmModel((data / "lm" / "internal" / "by-document.aklm").read_bytes())
            pair = [plain.word_id(secret[4]), plain.word_id(secret[5])]
            self.assertGreaterEqual(plain.table.find_node(pair), 0)
            listed = self.build(
                data, "listed", "--min-df", "1,2,2", "--exclude-words", str(words), "--remove-ngrams", str(ngrams),
                "--guard-rounds", "2",
            )
            model = aklm.AklmModel((data / "lm" / "internal" / "listed.aklm").read_bytes())
            self.assertEqual(model.word_id(secret[0]), aklm.AklmModel.UNKNOWN)
            self.assertEqual(listed["vocab_size"], by_document["vocab_size"] - 1)
            pair = [model.word_id(secret[4]), model.word_id(secret[5])]
            self.assertNotIn(aklm.AklmModel.UNKNOWN, pair)
            self.assertLess(model.table.find_node(pair), 0)
            triple = pair + [model.word_id(secret[6])]
            self.assertLess(model.table.find_node(triple), 0)
            guard = listed["reconstruction_guard"]
            self.assertEqual(guard["of_those_listed_by_the_builder"], 1)
            self.assertEqual(guard["words_kept_out_of_the_vocabulary_by_a_list"], 1)
            self.assertNotIn(str(words), json.dumps(listed))
            self.assertNotIn(str(ngrams), json.dumps(listed))
            self.assertIn("--exclude-words LIST", listed["build_commands"][-1])


if __name__ == "__main__":
    unittest.main()
