#!/usr/bin/env python3
# Copyright 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""The two diagnostic tools: per-edit verdicts of a stage, and the gap analysis."""

from __future__ import annotations

import contextlib
import io
import json
import tempfile
import unittest
from pathlib import Path
from typing import List

import voice_gap_analysis as gap
import voice_score as vs
import voice_stage_edits as edits
from test_voice_score import row

ZWJ = "\u200d"


def write(folder: str, name: str, rows: List[dict]) -> str:
    path = Path(folder, name)
    path.write_text("".join(json.dumps(r, ensure_ascii=False) + "\n" for r in rows),
                    encoding="utf-8")
    return str(path)


class StageOrderTests(unittest.TestCase):
    def test_stages_are_in_pipeline_order(self) -> None:
        self.assertEqual(vs.STAGES, ("upstream", "raw", "boundary", "decoder", "live", "grammar",
                                     "punct"))

    def test_contributions_follow_the_pipeline(self) -> None:
        stages = {"raw": "क ख", "decoder": "क ख", "live": "क ख", "grammar": "क ग", "punct": "क ग।"}
        with tempfile.TemporaryDirectory() as folder:
            report = vs.build_report([write(folder, "h.jsonl", [row("1", "क ग।", stages)])])
        steps = [(s["from"], s["to"]) for s in report["contributions"]]
        # Consecutive stages in pipeline order, then the whole pipeline.
        self.assertEqual(steps, [("raw", "decoder"), ("decoder", "live"), ("live", "grammar"),
                                 ("grammar", "punct"), ("raw", "punct")])
        by_step = {(s["from"], s["to"]): s["profiles"] for s in report["contributions"]}
        self.assertEqual(by_step[("live", "grammar")]["normalized"]["net_error_change"], -1)
        # Punctuation is only visible to the strict profile.
        self.assertEqual(by_step[("grammar", "punct")]["normalized"]["net_error_change"], 0)
        self.assertEqual(by_step[("grammar", "punct")]["strict"]["net_error_change"], -1)


class StageEditTests(unittest.TestCase):
    def collect(self, ref: str, live: str, grammar: str) -> List[dict]:
        rows = {"t/dev/1": row("1", ref, {"live": live, "grammar": grammar})}
        return edits.collect(rows, "live", "grammar")

    def test_each_edit_is_judged_alone(self) -> None:
        found = self.collect("आजको कार्यक्रम राम्रो भयो", "आजको कायक्रम राम्रा भयो",
                             "आजको कार्यक्रम राम्री भयो")
        self.assertEqual([(e["before"], e["after"]) for e in found],
                         [("कायक्रम", "कार्यक्रम"), ("राम्रा", "राम्री")])
        self.assertEqual([e["verdict"]["normalized"] for e in found], ["fixed", "neutral"])
        self.assertEqual([e["reference_words"] for e in found], ["कार्यक्रम", "राम्रो"])
        self.assertEqual({e["kind"] for e in found}, {"respelling"})

    def test_an_edit_that_breaks_a_correct_word(self) -> None:
        found = self.collect("उनीहरू त्यहाँ थिए", "उनीहरू त्यहाँ थिए", "उनीहरू त्यहाँ थिएँ")
        self.assertEqual(set(found[0]["verdict"].values()), {"broke"})
        self.assertEqual(set(found[0]["verdict"]), set(edits.PROFILES))
        self.assertEqual(found[0]["delta"]["normalized"], 1)

    def test_joins_and_splits(self) -> None:
        join = self.collect("घरमा मान्छेहरू छन्", "घर मा मान्छे हरू छन्", "घरमा मान्छेहरू छन्")
        self.assertEqual([(e["kind"], e["verdict"]["normalized"]) for e in join],
                         [("join", "fixed"), ("join", "fixed")])
        self.assertEqual(join[0]["delta"]["normalized"], -2)
        split = self.collect("ऊ गीत गाउँदैछ", "ऊ गीत गाउँदैछ", "ऊ गीत गाउँदै छ")
        self.assertEqual((split[0]["kind"], split[0]["verdict"]["normalized"]), ("split", "broke"))

    def test_joiner_edits_need_the_third_lens(self) -> None:
        found = self.collect(f"उसले काम गर्{ZWJ}यो।", "उसले काम गर्यो", f"उसले काम गर्{ZWJ}यो")
        self.assertEqual(found[0]["kind"], "zero_width_only")
        # Strict still sees the full stop on the reference word; normalised drops the joiner.
        self.assertEqual(found[0]["verdict"],
                         {"strict": "neutral", "normalized": "neutral",
                          edits.KEEP_JOINERS: "fixed", edits.LENIENT: "neutral"})

    def test_the_lenient_lens_sees_through_a_second_spelling_in_the_reference(self) -> None:
        # The reference writes the nasal with anusvara. A repair to the other valid spelling is
        # a fix, and dropping a letter from the other valid spelling is a break.
        fixed = self.collect("ऊ संक्रमित भयो", "ऊ सङ्क्रामित भयो", "ऊ सङ्क्रमित भयो")
        self.assertEqual((fixed[0]["verdict"]["normalized"], fixed[0]["verdict"][edits.LENIENT]),
                         ("neutral", "fixed"))
        broke = self.collect("बंगलादेशी र भारतीय", "बङ्गलादेशी र भारतीय", "बङ्गलादेश र भारतीय")
        self.assertEqual((broke[0]["verdict"]["normalized"], broke[0]["verdict"][edits.LENIENT]),
                         ("neutral", "broke"))

    def test_attribution_by_leaving_one_family_out(self) -> None:
        ref, live, done = "घरमा कार्यक्रम भयो", "घर मा कायक्रम भयो", "घरमा कार्यक्रम भयो"
        found = self.collect(ref, live, done)
        no_join = edits.collect({"t/dev/1": row("1", ref, {
            "live": live, "grammar": "घर मा कार्यक्रम भयो"})}, "live", "grammar")
        no_fix = edits.collect({"t/dev/1": row("1", ref, {
            "live": live, "grammar": "घरमा कायक्रम भयो"})}, "live", "grammar")
        edits.attribute(found, {"joining": no_join, "correction": no_fix})
        self.assertEqual([e["family"] for e in found], ["joining", "correction"])
        rows = {"t/dev/1": row("1", ref, {"live": live, "grammar": done})}
        summary = edits.summary(found, rows, "live", "grammar")
        self.assertEqual(summary["edits"], 2)
        self.assertEqual(summary["normalized"]["net_word_errors_stage"], -3)
        self.assertEqual(summary["by_family"]["joining"]["normalized"]["net_word_errors"], -2)
        self.assertEqual(summary["normalized"]["harmful_edit_rate"], 0)

    def test_command_line_refuses_a_different_earlier_stage(self) -> None:
        with tempfile.TemporaryDirectory() as folder:
            main = write(folder, "a.jsonl", [row("1", "क ख", {"live": "क ख", "grammar": "क ख"})])
            other = write(folder, "b.jsonl", [row("1", "क ख", {"live": "क", "grammar": "क"})])
            with contextlib.redirect_stderr(io.StringIO()) as err, \
                    contextlib.redirect_stdout(io.StringIO()):
                self.assertEqual(edits.main([main, "--without", f"x={other}"]), 2)
            self.assertIn("stage live differs", err.getvalue())


class GapAnalysisTests(unittest.TestCase):
    def utt(self, ref: str, hyp: str, info: gap.WordInfo = gap.WordInfo(None)) -> gap.Utt:
        return gap.Utt(row("1", ref, {"live": hyp}), "live", info)

    def info(self, folder: str, known: str, unknown: str = "") -> gap.WordInfo:
        lines = ["word\tknown\tranked"]
        lines += [f"{w}\t1\t1" for w in known.split()] + [f"{w}\t0\t0" for w in unknown.split()]
        path = Path(folder, "info.tsv")
        path.write_text("\n".join(lines) + "\n", encoding="utf-8")
        return gap.WordInfo(str(path))

    def test_words_right_and_wer_differ_by_insertions(self) -> None:
        # Ten reference words, all present, two extra words: nothing is "wrong" to a reader who
        # ticks reference words, and WER is 20%.
        ref = "क ख ग घ ङ च छ ज झ ञ"
        result = gap.distribution([self.utt(ref, "क ख ग घ ङ ट ठ च छ ज झ ञ")])
        self.assertEqual(result["corpus_words_right"], 1.0)
        self.assertAlmostEqual(result["corpus_wer"], 0.2)
        self.assertAlmostEqual(result["inserted_words_per_100_reference_words"], 20.0)
        # A split word costs two errors and one word that is not right.
        result = gap.distribution([self.utt(ref, "क ख ग घ ङ च छ ज झ ञ्")])
        self.assertAlmostEqual(result["corpus_words_right"], 0.9)
        self.assertAlmostEqual(result["corpus_wer"], 0.1)

    def test_distribution_shares(self) -> None:
        ref = "क ख ग घ ङ च छ ज झ ञ"
        utts = [self.utt(ref, ref), self.utt(ref, "क ख ग घ ङ च छ ज झ ट"),
                self.utt(ref, "ट ठ ड ढ ण त छ ज झ ञ"), self.utt("क ख", "ट ठ ड")]
        shares = gap.distribution(utts)["share_of_utterances"]
        self.assertEqual(shares["wer_0"], 0.25)
        self.assertEqual(shares["wer_under_10"], 0.25)
        self.assertEqual(shares["wer_under_20"], 0.5)
        self.assertEqual(shares["wer_over_50"], 0.5)
        self.assertEqual(shares["wer_over_100"], 0.25)
        self.assertEqual(shares["words_right_at_least_90"], 0.5)

    def test_discount_classes(self) -> None:
        with tempfile.TemporaryDirectory() as folder:
            info = self.info(folder, "घरमा मान्छे छन् ठूलो ठुलो कानून कानुन वर्ष भयो राम्रो", "ओबामाले")
            utts = [
                self.utt("घरमा मान्छे छन्", "घर मा मान्छे छन्", info),          # boundary only
                self.utt("ठूलो कानून भयो", "ठुलो कानुन भयो", info),            # listed variants
                self.utt("2015 वर्ष भयो", "दुई हजार पन्ध्र वर्ष भयो", info),     # number form
                self.utt("ओबामाले NASA राम्रो भयो", "ओबामा नासा राम्रा भयो", info),
            ]
            result = gap.discounts(utts, info)
        classes = result["classes"]
        self.assertEqual(result["errors"], 2 + 2 + 3 + 3)
        self.assertEqual(classes["word_boundaries_only"]["errors_removed"], 2)
        self.assertEqual(classes["listed_accepted_variant"]["errors_removed"], 2)
        self.assertEqual(classes["orthography_fold"]["errors_removed"], 2)
        self.assertEqual(classes["number_form"]["errors_removed"], 3)
        self.assertEqual(classes["latin_script_reference"]["errors_removed"], 1)
        self.assertEqual(classes["reference_word_unknown_to_keyboard"]["errors_removed"], 1)
        # Only राम्रो -> राम्रा is left when every class is discounted.
        self.assertEqual(result["all_classes_together"]["errors_left"], 1)

    def test_listed_variant_keeps_the_suffix_and_rejects_other_words(self) -> None:
        self.assertEqual(gap._listed_key("कानूनद्वारा"), gap._listed_key("कानुनद्वारा"))
        self.assertNotEqual(gap._listed_key("ठूलो"), gap._listed_key("ठूली"))

    def test_unknown_words_need_word_info(self) -> None:
        blank = gap.WordInfo(None)
        self.assertFalse(blank.unknown("जथाभाबी"))
        result = gap.discounts([self.utt("क ख", "क ग")], blank)
        self.assertIn("NOT_MEASURED", result["classes"]["reference_word_unknown_to_keyboard"])
        with tempfile.TemporaryDirectory() as folder:
            info = self.info(folder, "घर")
            with self.assertRaises(KeyError):
                info.unknown("बाहिर")
            self.assertFalse(info.unknown("NASA"))
            self.assertFalse(info.unknown("2015"))

    def test_buckets_cover_every_utterance(self) -> None:
        with tempfile.TemporaryDirectory() as folder:
            info = self.info(folder, "घर जान्छु म", "ओबामा")
            utts = [self.utt("म घर जान्छु", "म घर जान्छु", info),
                    self.utt("ओबामा घर 2015", "म घर", info)]
            result = gap.buckets(utts, info)
        for table in result.values():
            self.assertEqual(sum(b["utterances"] for b in table.values()), 2)
        self.assertEqual(result["by_digits_in_reference"]["digits"]["utterances"], 1)
        plain = "A: up to 15 words, no digits, no Latin, every word known"
        self.assertEqual(result["everyday_like"][plain]["wer"], 0)

    def test_text_profile(self) -> None:
        with tempfile.TemporaryDirectory() as folder:
            info = self.info(folder, "म घर जान्छु", "ओबामा")
            result = gap.text_profile(["म घर जान्छु।", "ओबामा घर 2015 NASA"], info)
        self.assertEqual((result["texts"], result["words"]), (2, 7))
        self.assertEqual(result["texts_with_digits"], 0.5)
        self.assertEqual(result["texts_with_latin"], 0.5)
        self.assertAlmostEqual(result["unknown_word_share"], 1 / 5)

    def test_word_list_command(self) -> None:
        with tempfile.TemporaryDirectory() as folder:
            hyp = write(folder, "h.jsonl", [row("1", f"गर्{ZWJ}यो घर।", {"live": "गर्यो घरमा"})])
            out = str(Path(folder, "w.txt"))
            with contextlib.redirect_stdout(io.StringIO()):
                self.assertEqual(gap.main(["words", hyp, "--out", out]), 0)
            self.assertEqual(Path(out).read_text(encoding="utf-8").split(),
                             sorted(["गर्यो", f"गर्{ZWJ}यो", "घर", "घरमा"]))


if __name__ == "__main__":
    unittest.main()
