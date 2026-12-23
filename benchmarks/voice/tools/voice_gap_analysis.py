#!/usr/bin/env python3
# Copyright 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Diagnostics that explain a word error rate. None of them is a score.

  voice_gap_analysis.py words HYP.jsonl [...] [--manifest PROMPTS.jsonl] --out words.txt
  voice_gap_analysis.py analyse HYP.jsonl [...] [--stage punct] [--word-info INFO.tsv]
                        [--manifest PROMPTS.jsonl] [--json-out gap.json]

`words` lists every distinct word of the references, hypotheses and manifest prompts. The Kotlin
harness turns that list into INFO.tsv (`ShrotaBench --word-info words.txt --word-info-out
INFO.tsv --lexicon ...`): for each word, whether the keyboard's own lexicon and morphology know
it, and whether it is ranked vocabulary.

`analyse` reports, for one stage and the scorer's `normalized` profile:

- the distribution of the error rate over utterances (a few very bad clips can dominate a corpus
  rate);
- "words right" (reference words matched) next to WER (which also counts inserted words);
- labelled discounts: what WER would be if one class of difference were not counted. They show
  how much of the error a keyboard user would see as something other than a wrong word. They are
  upper bounds for that class, because a discounted difference can also hide a real mistake;
- WER by properties of the reference text (length, digits, Latin script, words the keyboard's
  lexicon does not know);
- the same text properties for a recording manifest, to compare what is being read.

No utterance is dropped anywhere. Buckets always carry their utterance and word counts.
"""

from __future__ import annotations

import argparse
import json
import sys
from collections import Counter
from pathlib import Path
from typing import Any, Callable, Dict, Iterable, List, Optional, Sequence, Tuple

import voice_metrics as vm
import voice_normalize as vn

SCHEMA = "akshar.voice.gap/1"
# Words as the keyboard would look them up: the normalised profile, but joiners are kept.
LOOKUP_RULES = tuple(r for r in vn.PROFILES["normalized"] if r != "remove_zero_width")
FOLDS = ("fold_vowel_length", "fold_sibilants", "fold_ba_va", "fold_nasals")
# docs/skills/nepali-byakaran/references/varnavinyas.md, section 6: pairs that are both correct.
LISTED_VARIANTS = (
    ("ठूलो", "ठुलो"), ("मीठो", "मिठो"), ("धूलो", "धुलो"), ("रूख", "रुख"), ("दूध", "दुध"),
    ("बूढो", "बुढो"), ("ठीक", "ठिक"), ("बीच", "बिच"), ("झूटो", "झुटो"), ("बीस", "बिस"),
    ("चालीस", "चालिस"), ("पच्चीस", "पच्चिस"), ("उन्नाईस", "उन्नाइस"), ("स्कुल", "स्कूल"),
    ("कानुन", "कानून"), ("गरिब", "गरीब"), ("जागिर", "जागीर"), ("बन्दुक", "बन्दूक"),
    ("तरिका", "तरीका"), ("सहर", "शहर"), ("अण्डा", "अन्डा"), ("झण्डा", "झन्डा"),
    ("गुण्डा", "गुन्डा"), ("एजेण्ट", "एजेन्ट"), ("पोष्ट", "पोस्ट"), ("रजिष्ट्रार", "रजिस्ट्रार"),
    ("लिम्बू", "लिम्बु"), ("थारू", "थारु"),
)
LENGTH_BUCKETS = ((10, "01-10 words"), (20, "11-20 words"), (30, "21-30 words"),
                  (10 ** 9, "31+ words"))
UNKNOWN_BUCKETS = ((0.0, "none unknown"), (0.10, "up to 10% unknown"),
                   (0.20, "10 to 20% unknown"), (1.0, "over 20% unknown"))


def read_hyp(paths: Sequence[str]) -> List[dict]:
    rows: List[dict] = []
    for path in paths:
        for line in Path(path).read_text(encoding="utf-8").split("\n"):
            if line.strip():
                rows.append(json.loads(line))
    return rows


def read_manifest(path: Optional[str]) -> List[dict]:
    if not path:
        return []
    return [json.loads(line) for line in Path(path).read_text(encoding="utf-8").split("\n")
            if line.strip()]


def lookup_words(text: str) -> List[str]:
    return vn.apply_rules(text, LOOKUP_RULES).split()


def has_digit(word: str) -> bool:
    return any(c.isdigit() for c in word)


def is_plain_devanagari(word: str) -> bool:
    return vm.is_checkable_word(word.translate({ord(c): None for c in vn.ZERO_WIDTH}))


class WordInfo:
    """Known and ranked flags from the harness; without them nothing is called unknown."""

    def __init__(self, path: Optional[str]):
        self.known: Dict[str, bool] = {}
        self.ranked: Dict[str, bool] = {}
        self.available = bool(path)
        if not path:
            return
        for number, line in enumerate(Path(path).read_text(encoding="utf-8").split("\n")):
            parts = line.split("\t")
            if number == 0 or len(parts) < 3:
                continue
            self.known[parts[0]] = parts[1] == "1"
            self.ranked[parts[0]] = parts[2] == "1"

    def unknown(self, word: str) -> bool:
        """A Devanagari word the keyboard's lexicon and morphology do not know."""
        if not self.available or not is_plain_devanagari(word):
            return False
        if word not in self.known:
            raise KeyError(f"word-info has no entry for {word!r}; regenerate it with `words`")
        return not self.known[word]

    def unranked(self, word: str) -> bool:
        if not self.available or not is_plain_devanagari(word):
            return False
        return not self.ranked[word]


def percentile(ordered: Sequence[float], p: float) -> float:
    rank = (len(ordered) - 1) * p
    low = int(rank)
    high = min(low + 1, len(ordered) - 1)
    return ordered[low] + (ordered[high] - ordered[low]) * (rank - low)


def text_profile(texts: Sequence[str], info: WordInfo) -> dict:
    """Properties of a set of reference texts or prompts. Describes the text, not recognition."""
    lengths = sorted(len(lookup_words(t)) for t in texts)
    tokens = [w for t in texts for w in lookup_words(t)]
    deva = [w for w in tokens if is_plain_devanagari(w)]
    out: Dict[str, Any] = {
        "texts": len(texts),
        "words": len(tokens),
        "words_per_text": {"mean": sum(lengths) / len(lengths), "median": percentile(lengths, 0.5),
                           "p90": percentile(lengths, 0.9), "max": lengths[-1]},
        "texts_up_to_10_words": sum(n <= 10 for n in lengths) / len(lengths),
        "texts_over_20_words": sum(n > 20 for n in lengths) / len(lengths),
        "texts_with_digits": sum(any(has_digit(w) for w in lookup_words(t)) for t in texts)
        / len(texts),
        "texts_with_latin": sum(any(vm.is_latin(w) for w in lookup_words(t)) for t in texts)
        / len(texts),
        "digit_tokens_share": sum(has_digit(w) for w in tokens) / len(tokens),
        "latin_tokens_share": sum(vm.is_latin(w) for w in tokens) / len(tokens),
    }
    if info.available:
        out["unknown_word_share"] = sum(info.unknown(w) for w in deva) / len(deva)
        out["not_ranked_word_share"] = sum(info.unranked(w) for w in deva) / len(deva)
        out["texts_with_an_unknown_word"] = sum(
            any(info.unknown(w) for w in lookup_words(t)) for t in texts) / len(texts)
    else:
        out["unknown_word_share"] = out["not_ranked_word_share"] = "NOT_MEASURED (no word-info)"
    return out


class Utt:
    def __init__(self, row: dict, stage: str, info: WordInfo):
        self.row = row
        self.ref = vn.normalize(row["ref_raw"]).split()
        self.hyp = vn.normalize(row["stages"][stage]).split()
        lookup = lookup_words(row["ref_raw"])
        self.ref_lookup = lookup if len(lookup) == len(self.ref) else list(self.ref)
        self.ops = vm.align(self.ref, self.hyp) if self.ref != self.hyp else \
            [vm.Op("ok", i, i, 1, 1) for i in range(len(self.ref))]
        self.counts = vm.count_ops(self.ops, len(self.ref))
        self.digits = any(has_digit(w) for w in self.ref)
        self.latin = any(vm.is_latin(w) for w in self.ref)
        checkable = [w for w in self.ref_lookup if is_plain_devanagari(w)]
        self.unknown_share = (sum(info.unknown(w) for w in checkable) / len(checkable)
                              if checkable and info.available else 0.0)

    @property
    def wer(self) -> float:
        return self.counts.errors / len(self.ref)

    @property
    def words_right(self) -> float:
        return 1 - (self.counts.sub + self.counts.delete) / len(self.ref)


def distribution(utts: Sequence[Utt]) -> dict:
    rates = sorted(u.wer for u in utts)
    right = sorted(u.words_right for u in utts)
    errors = sorted((u.counts.errors for u in utts), reverse=True)
    total = sum(errors)
    tenth = max(1, round(len(utts) / 10))

    def share(test: Callable[[float], bool], values: Sequence[float]) -> float:
        return sum(test(v) for v in values) / len(values)

    refs = sum(len(u.ref) for u in utts)
    subs = sum(u.counts.sub for u in utts)
    dels = sum(u.counts.delete for u in utts)
    ins = sum(u.counts.ins for u in utts)
    return {
        "utterances": len(utts), "reference_words": refs,
        "corpus_wer": (subs + dels + ins) / refs,
        "corpus_words_right": 1 - (subs + dels) / refs,
        "inserted_words_per_100_reference_words": 100 * ins / refs,
        "utterance_wer": {"mean": sum(rates) / len(rates), "median": percentile(rates, 0.5),
                          "p25": percentile(rates, 0.25), "p75": percentile(rates, 0.75),
                          "p90": percentile(rates, 0.9), "max": rates[-1]},
        "share_of_utterances": {
            "wer_0": share(lambda v: v == 0, rates),
            "wer_under_10": share(lambda v: v < 0.10, rates),
            "wer_under_20": share(lambda v: v < 0.20, rates),
            "wer_20_to_50": share(lambda v: 0.20 <= v <= 0.50, rates),
            "wer_over_50": share(lambda v: v > 0.50, rates),
            "wer_over_100": share(lambda v: v > 1.0, rates),
            "words_right_at_least_80": share(lambda v: v >= 0.80, right),
            "words_right_at_least_90": share(lambda v: v >= 0.90, right),
            "words_right_at_least_97": share(lambda v: v >= 0.97, right),
        },
        "utterance_words_right": {"mean": sum(right) / len(right),
                                  "median": percentile(right, 0.5),
                                  "p25": percentile(right, 0.25), "p75": percentile(right, 0.75)},
        "share_of_all_errors_in_worst_tenth_of_utterances": sum(errors[:tenth]) / total
        if total else None,
        "wer_without_worst_tenth_DIAGNOSTIC_ONLY": _wer(
            sorted(utts, key=lambda u: -u.wer)[tenth:]),
    }


def _wer(utts: Iterable[Utt]) -> Optional[float]:
    utts = list(utts)
    return vm.rate(sum(u.counts.errors for u in utts), sum(len(u.ref) for u in utts))


def _fold(words: Sequence[str], rules: Sequence[str]) -> List[str]:
    return [vn.apply_rules(w, rules) for w in words]


def _listed_variant_table() -> Dict[str, str]:
    table = {}
    for a, b in LISTED_VARIANTS:
        table[a] = table[b] = a
    return table


_LISTED = _listed_variant_table()


def _listed_key(word: str) -> str:
    """The word with a listed variant stem written one way; suffixes are kept."""
    for form, canonical in _LISTED.items():
        if word.startswith(form):
            return canonical + word[len(form):]
    return word


def number_ops(ops: Sequence[vm.Op], ref: Sequence[str], hyp: Sequence[str]) -> List[bool]:
    """For each alignment step, whether it is part of a number written another way.

    That is an error on a word with a digit, and any word inserted or deleted right beside it in
    the same run of errors: `2015` against `दुई हजार पन्ध्र` is one substitution and two insertions.
    """
    digit = [op.kind != "ok" and (any(has_digit(w) for w in ref[op.i:op.i + op.n]) or
                                  any(has_digit(w) for w in hyp[op.j:op.j + op.m])) for op in ops]
    out = list(digit)
    start = 0
    while start < len(ops):
        if ops[start].kind == "ok":
            start += 1
            continue
        end = start
        while end < len(ops) and ops[end].kind != "ok":
            end += 1
        if any(digit[start:end]):
            for k in range(start, end):
                out[k] = out[k] or ops[k].n == 0 or ops[k].m == 0
        start = end
    return out


def discounts(utts: Sequence[Utt], info: WordInfo) -> dict:
    refs = sum(len(u.ref) for u in utts)
    base = sum(u.counts.errors for u in utts)
    tags: Counter = Counter()
    union = 0
    examples: Dict[str, Counter] = {}
    fold_removed: Counter = Counter()
    boundary_free = lenient_free = 0
    for u in utts:
        # Per-class tags on the alignment WER is computed on.
        for op, number in zip(u.ops, number_ops(u.ops, u.ref, u.hyp)):
            if op.kind == "ok":
                continue
            ref = u.ref[op.i] if op.n else ""
            hyp = u.hyp[op.j] if op.m else ""
            found = set()
            if number:
                found.add("number_form")
            if vm.is_latin(ref):
                found.add("latin_script_reference")
            if op.n and info.unknown(u.ref_lookup[op.i]):
                found.add("reference_word_unknown_to_keyboard")
            if op.kind == "sub":
                if _listed_key(ref) == _listed_key(hyp):
                    found.add("listed_accepted_variant")
                for fold in FOLDS:
                    if vn.apply_rules(ref, (fold,)) == vn.apply_rules(hyp, (fold,)):
                        fold_removed[fold] += 1
                if vn.apply_rules(ref, FOLDS) == vn.apply_rules(hyp, FOLDS):
                    found.add("orthography_fold")
            for tag in found:
                tags[tag] += 1
                examples.setdefault(tag, Counter())[(ref, hyp)] += 1
        if u.ref != u.hyp:
            boundary_free += vm.count_ops(vm.align(u.ref, u.hyp, boundaries=True),
                                          len(u.ref)).errors
        # Everything together: folded spelling, free boundaries, and the tagged classes.
        ref_f, hyp_f = _fold(u.ref, FOLDS), _fold(u.hyp, FOLDS)
        if ref_f == hyp_f:
            continue
        ops = vm.align(ref_f, hyp_f, boundaries=True)
        lenient_free += vm.count_ops(ops, len(ref_f)).errors
        for op, number in zip(ops, number_ops(ops, u.ref, u.hyp)):
            if op.kind in ("ok", "join", "split"):
                continue
            ref = u.ref[op.i] if op.n else ""
            forgiven = number or vm.is_latin(ref) or (op.n and info.unknown(u.ref_lookup[op.i]))
            union += not forgiven

    def row(removed: int, note: str) -> dict:
        return {"errors_removed": removed, "share_of_errors": vm.rate(removed, base),
                "wer_if_not_counted": (base - removed) / refs, "note": note}

    out = {
        "reference_words": refs, "errors": base, "wer": base / refs,
        "classes": {
            "word_boundaries_only": row(
                base - boundary_free, "joins and splits of otherwise identical words cost nothing"),
            "orthography_fold": row(
                tags["orthography_fold"],
                "substitutions equal after folding vowel length, sibilants, ba/va and nasal "
                "signs; a mix of accepted variants and real spelling errors"),
            "listed_accepted_variant": row(
                tags["listed_accepted_variant"],
                "substitutions between two forms the grammar reference lists as both correct "
                "(varnavinyas.md section 6); a lower bound for accepted variants"),
            "number_form": row(
                tags["number_form"],
                "errors on a word that contains a digit, and words inserted or deleted right "
                "beside it (a number written out in words); includes numbers that were misheard"),
            "latin_script_reference": row(
                tags["latin_script_reference"], "errors on reference words written in Latin"),
            "reference_word_unknown_to_keyboard": row(
                tags["reference_word_unknown_to_keyboard"],
                "substituted or deleted reference words the keyboard's lexicon and morphology "
                "do not know: mostly foreign names, transliterated English and rare words"
            ) if info.available else "NOT_MEASURED (no word-info)",
        },
        "orthography_fold_by_rule": {fold: fold_removed[fold] for fold in FOLDS},
        "all_classes_together": {
            "errors_left": union, "wer_if_not_counted": union / refs,
            "note": "folded spelling, free boundaries, and no error counted on number, Latin or "
                    "unknown reference words. A floor for diagnosis, never a result"},
        "examples": {tag: [{"reference": a, "hypothesis": b, "count": n}
                           for (a, b), n in counter.most_common(12)]
                     for tag, counter in sorted(examples.items())},
    }
    return out


def buckets(utts: Sequence[Utt], info: WordInfo) -> dict:
    def table(group_of: Callable[[Utt], str]) -> dict:
        groups: Dict[str, List[Utt]] = {}
        for u in utts:
            groups.setdefault(group_of(u), []).append(u)
        return {name: {"utterances": len(items),
                       "reference_words": sum(len(u.ref) for u in items),
                       "wer": _wer(items),
                       "words_right": 1 - sum(u.counts.sub + u.counts.delete for u in items)
                       / sum(len(u.ref) for u in items),
                       "median_utterance_wer": percentile(sorted(u.wer for u in items), 0.5)}
                for name, items in sorted(groups.items())}

    def length(u: Utt) -> str:
        return next(name for limit, name in LENGTH_BUCKETS if len(u.ref) <= limit)

    def unknown(u: Utt) -> str:
        return next(name for limit, name in UNKNOWN_BUCKETS if u.unknown_share <= limit)

    def everyday(u: Utt) -> str:
        plain = not u.digits and not u.latin and u.unknown_share == 0
        if plain and len(u.ref) <= 15:
            return "A: up to 15 words, no digits, no Latin, every word known"
        if plain:
            return "B: over 15 words, no digits, no Latin, every word known"
        return "C: has digits, Latin or a word the keyboard does not know"

    out = {"by_length": table(length),
           "by_digits_in_reference": table(lambda u: "digits" if u.digits else "no digits"),
           "by_latin_in_reference": table(lambda u: "Latin" if u.latin else "no Latin")}
    if info.available:
        out["by_unknown_reference_words"] = table(unknown)
        out["everyday_like"] = table(everyday)
    return out


def main(argv: Optional[Sequence[str]] = None) -> int:
    parser = argparse.ArgumentParser(description=(__doc__ or "").split("\n")[0])
    commands = parser.add_subparsers(dest="command", required=True)
    words = commands.add_parser("words")
    words.add_argument("hypotheses", nargs="+")
    words.add_argument("--manifest")
    words.add_argument("--out", required=True)
    analyse = commands.add_parser("analyse")
    analyse.add_argument("hypotheses", nargs="+")
    analyse.add_argument("--stage")
    analyse.add_argument("--word-info")
    analyse.add_argument("--manifest")
    analyse.add_argument("--json-out")
    args = parser.parse_args(argv)
    try:
        rows = read_hyp(args.hypotheses)
        prompts = read_manifest(args.manifest)
        if args.command == "words":
            found = set()
            for row in rows:
                found.update(lookup_words(row["ref_raw"]))
                for text in row["stages"].values():
                    found.update(lookup_words(text))
            for prompt in prompts:
                found.update(lookup_words(prompt["text"]))
                found.update(lookup_words(prompt.get("spoken") or ""))
            Path(args.out).write_text("\n".join(sorted(found)) + "\n", encoding="utf-8")
            print(f"{len(found)} distinct words")
            return 0
        stage = args.stage or next(s for s in ("punct", "grammar", "live", "decoder", "raw")
                                   if s in rows[0]["stages"])
        info = WordInfo(args.word_info)
        utts = [Utt(row, stage, info) for row in rows if stage in row["stages"]]
        if len(utts) != len(rows):
            raise ValueError(f"stage {stage} is missing in {len(rows) - len(utts)} utterances")
        sentences = sorted({row["ref_raw"] for row in rows})
        report: Dict[str, Any] = {
            "schema": SCHEMA, "inputs": [Path(p).name for p in args.hypotheses], "stage": stage,
            "profile": "normalized", "word_info": Path(args.word_info).name
            if args.word_info else "NOT_MEASURED",
            "distribution": distribution(utts),
            "discounts": discounts(utts, info),
            "buckets": buckets(utts, info),
            "reference_text": {"all_utterances": text_profile([r["ref_raw"] for r in rows], info),
                               "distinct_sentences": text_profile(sentences, info)},
        }
        if prompts:
            report["manifest_text"] = {
                "file": Path(args.manifest).name,
                "all_prompts": text_profile([p["text"] for p in prompts], info),
                "without_paragraph_category": text_profile(
                    [p["text"] for p in prompts if p.get("category") != "paragraph"], info),
                "owner_manual_test_prompts": text_profile(
                    [p["text"] for p in prompts if p.get("source") == "owner_manual_test"], info)
                if any(p.get("source") == "owner_manual_test" for p in prompts) else "none",
            }
    except (OSError, ValueError, KeyError, json.JSONDecodeError) as error:
        print(f"error: {error}", file=sys.stderr)
        return 2
    text = json.dumps(report, ensure_ascii=False, indent=1) + "\n"
    if args.json_out:
        Path(args.json_out).write_text(text, encoding="utf-8")
    else:
        sys.stdout.write(text)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
