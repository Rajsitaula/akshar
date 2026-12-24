#!/usr/bin/env python3
"""Tests for standin_lm_counts.py. Run: python3 -B -m unittest benchmarks/shrota/tools/test_standin_lm_counts.py"""
import bz2
import json
import os
import sys
import tempfile
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import standin_lm_counts as counts  # noqa: E402

PAGE = """<page><title>t</title><ns>0</ns><revision><text xml:space="preserve">%s</text></revision></page>
"""
OTHER = """<page><title>talk</title><ns>1</ns><revision><text xml:space="preserve">%s</text></revision></page>
"""


def dump(path, articles, talk=()):
    with bz2.open(path, "wt", encoding="utf-8") as out:
        out.write("<mediawiki>\n")
        for text in articles:
            out.write(PAGE % text)
        for text in talk:
            out.write(OTHER % text)
        out.write("</mediawiki>\n")


class NormalizeTest(unittest.TestCase):
    def test_words_are_what_the_speech_model_can_write(self):
        self.assertEqual(
            counts.sentences("\u0930\u093e\u092e\u094d\u200d\u0930\u094b Wifi 12 \u0968\u0966\u096e\u0968\u0964"),
            [["\u0930\u093e\u092e\u094d\u0930\u094b", "wifi", "\u0968\u0966\u096e\u0968"]],
        )

    def test_sentences_end_at_danda_question_mark_and_newline(self):
        text = "\u0915 \u0916\u0964 \u0917 \u0918? \u0919\n\u091a"
        self.assertEqual([len(s) for s in counts.sentences(text)], [2, 2, 1, 1])

    def test_markup_is_removed_from_articles_only(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = os.path.join(tmp, "d.xml.bz2")
            dump(path, ["{{box|x}} [[\u0915|\u0916]] [[File:a.png|thumb]] &lt;ref&gt;z&lt;/ref&gt; \u0917"],
                 talk=["\u0918"])
            pages = list(counts.wiki_pages(path))
        self.assertEqual(len(pages), 1)
        self.assertEqual(counts.sentences(pages[0]), [["\u0916", "\u0917"]])


class CountTest(unittest.TestCase):
    def build(self, tmp, articles, exclude=(), extra=()):
        path = os.path.join(tmp, "d.xml.bz2")
        dump(path, articles)
        out = os.path.join(tmp, "out")
        args = ["--wiki", path, "--out", out, *extra]
        if exclude:
            args += ["--exclude", *exclude]
        self.assertEqual(counts.main(args), 0)
        with open(os.path.join(out, "meta.json"), encoding="utf-8") as handle:
            return out, json.load(handle)

    def read(self, out, name):
        with open(os.path.join(out, name), encoding="utf-8") as handle:
            return [line.rstrip("\n").split("\t") for line in handle]

    def test_counts_ids_and_pruning(self):
        with tempfile.TemporaryDirectory() as tmp:
            sentence = "\u0915 \u0916 \u0917\u0964 "
            out, meta = self.build(tmp, [sentence * 3 + "\u0915 \u0918\u0964"])
            vocab = self.read(out, "vocab.tsv")
            bigrams = self.read(out, "bigrams.tsv")
            trigrams = self.read(out, "trigrams.tsv")
        # The word seen once is the unknown word; id 0 holds its count.
        self.assertEqual(vocab[0], ["<unk>", "1"])
        self.assertEqual(vocab[1], ["\u0915", "4"])
        self.assertEqual(meta["sentences"], 4)
        self.assertEqual(meta["vocabulary"], 4)
        begin, end = str(meta["begin_id"]), str(meta["end_id"])
        ids = {row[0]: str(i) for i, row in enumerate(vocab)}
        self.assertIn([begin, ids["\u0915"], "4"], bigrams)
        self.assertIn([ids["\u0917"], end, "3"], bigrams)
        self.assertIn([begin, begin, ids["\u0915"], "4"], trigrams)
        # Seen once: dropped.
        self.assertNotIn([ids["\u0915"], "0", "1"], bigrams)

    def test_sentences_sharing_eight_words_with_a_benchmark_are_dropped(self):
        words = ["\u0915", "\u0916", "\u0917", "\u0918", "\u091a", "\u091b", "\u091c", "\u091d", "\u091f"]
        with tempfile.TemporaryDirectory() as tmp:
            reference = os.path.join(tmp, "ref.tsv")
            with open(reference, "w", encoding="utf-8") as handle:
                handle.write("1\ta.wav\t" + " ".join(words[:8]) + "\n")
            leaking = "\u0920 " + " ".join(words[:8]) + "\u0964 "
            clean = " ".join(words[1:9]) + "\u0964 "
            out, meta = self.build(tmp, [leaking + clean], exclude=[reference])
            with open(os.path.join(out, "sentences.txt"), encoding="utf-8") as handle:
                kept = handle.read().splitlines()
        self.assertEqual(meta["sentences_dropped_for_benchmark_overlap"], 1)
        self.assertEqual(kept, [" ".join(words[1:9])])


if __name__ == "__main__":
    unittest.main()
