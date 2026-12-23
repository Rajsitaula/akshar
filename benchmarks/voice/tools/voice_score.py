#!/usr/bin/env python3
# Copyright 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Score voice-typing hypothesis files and write JSON and Markdown reports.

Usage:
  voice_score.py score HYP.jsonl [HYP.jsonl ...] [--run-info RUN.json] [--lexicon WORDS]
                 [--json-out report.json] [--summary-json-out summary.json]
                 [--markdown-out report.md]
  voice_score.py compare [--fleurs A.json] [--real-world B.json] [--android C.json]

There is deliberately no option to drop utterances by error rate or by any other property of a
hypothesis. The only exclusion is a missing reference, and it is counted in the report.
"""

from __future__ import annotations

import argparse
import functools
import hashlib
import json
import sys
import unicodedata
from collections import Counter
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any, Callable, Dict, List, Optional, Sequence, Set, Tuple

import voice_metrics as vm
import voice_normalize as vn
import voice_report

SCORER_VERSION = "1.3.1"
REALWORLD_DATASET = "akshar-realworld"
VARIANT_VIEW = "normalized+variants"
SPOKEN_VIEW = "normalized+spoken"
COMBINED_VIEW = "normalized+variants+spoken"
HYP_SCHEMA = "akshar.voice.hyp/1"
REPORT_SCHEMA = "akshar.voice.report/1"
# Pipeline order: each stage is the input of the next one from `raw` on, so the contribution of
# a stage is the step from its predecessor. `upstream` is a different implementation of `raw`.
#   upstream  the original upstream implementation
#   raw       Akshar inference, whole clip, greedy CTC, nothing else
#   boundary  raw + word-boundary rules
#   decoder   whole clip, lexicon-aware decoder + word-boundary rules
#   live      what the recogniser emits: audio streamed through its segmentation, the decoder and
#             the boundary rules, segments joined by spaces, before any text stage
#   grammar   live + the text stage's word-level processing, without the marks it adds
#   punct     the text exactly as the keyboard commits it: grammar + punctuation
STAGES = ("upstream", "raw", "boundary", "decoder", "live", "grammar", "punct")
# `live` is scored for punctuation too: a producer that follows an older contract may put the
# final text there, and for a recogniser without punctuation the block shows recall 0.
PUNCT_STAGES = ("punct", "live")
NOT_MEASURED = "NOT_MEASURED"
EXAMPLES = 20
FAILURES = 50
LENGTH_BUCKETS = ((5, "01-05 words"), (10, "06-10 words"), (20, "11-20 words"),
                  (10 ** 9, "21+ words"))


class InputError(ValueError):
    """A hypothesis or report file that cannot be scored honestly."""


@dataclass
class Utterance:
    key: str
    cluster: str
    data: Dict[str, Any]
    ref_raw: str
    stages: Dict[str, str]
    meta: Dict[str, Any] = field(default_factory=dict)


@dataclass
class Scored:
    """Alignment of one utterance for one stage and profile."""

    utt: Utterance
    ref: List[str]
    hyp: List[str]
    ops: List[vm.Op]
    words: vm.Counts
    chars: vm.Counts


_cache: Dict[Tuple[Tuple[str, ...], Tuple[str, ...]], List[vm.Op]] = {}


def _align(ref: Sequence[str], hyp: Sequence[str]) -> List[vm.Op]:
    key = (tuple(ref), tuple(hyp))
    if key not in _cache:
        if key[0] == key[1]:
            _cache[key] = [vm.Op("ok", i, i, 1, 1) for i in range(len(ref))]
        else:
            _cache[key] = vm.align(ref, hyp)
    return _cache[key]


@functools.lru_cache(maxsize=None)
def _char_counts(ref: str, hyp: str) -> vm.Counts:
    ops = [] if ref == hyp else vm.align(ref, hyp)
    return vm.count_ops(ops, len(ref))


def score_text(utt: Utterance, reference: str, hypothesis: str) -> Scored:
    """Score two already normalised strings. CER ignores spaces."""
    ref, hyp = reference.split(), hypothesis.split()
    ops = _align(ref, hyp)
    return Scored(utt, ref, hyp, ops, vm.count_ops(ops, len(ref)),
                  _char_counts("".join(ref), "".join(hyp)))


# Loading ------------------------------------------------------------------------------------

def load(paths: Sequence[str]) -> Tuple[List[Utterance], List[dict], Counter]:
    utterances: List[Utterance] = []
    inputs: List[dict] = []
    excluded: Counter = Counter()
    for path in paths:
        content = Path(path).read_bytes()
        lines = 0
        for number, line in enumerate(content.decode("utf-8").split("\n"), 1):
            if not line.strip():
                continue
            where = f"{path}:{number}"
            try:
                data = json.loads(line)
            except json.JSONDecodeError as error:
                raise InputError(f"{where}: not JSON ({error})") from None
            if not isinstance(data, dict) or data.get("schema") != HYP_SCHEMA:
                raise InputError(f"{where}: schema must be {HYP_SCHEMA}")
            for name in ("dataset", "split", "id", "stages"):
                if name not in data:
                    raise InputError(f"{where}: missing field {name}")
            stages = data["stages"]
            unknown = set(stages) - set(STAGES)
            if unknown:
                raise InputError(f"{where}: unknown stages {sorted(unknown)}")
            if not all(isinstance(text, str) for text in stages.values()):
                raise InputError(f"{where}: stage values must be strings (omit unrun stages)")
            lines += 1
            ref_raw = data.get("ref_raw")
            if not isinstance(ref_raw, str) or not vn.words(ref_raw):
                excluded["reference_empty"] += 1
                continue
            _check_meta(data.get("meta") or {}, where)
            meta = data.get("meta") or {}
            prefix = f"{data['dataset']}/{data['split']}"
            # Several recordings of one sentence are one cluster for the confidence intervals. A
            # producer whose ids are per recording (the harness on FLEURS) names the sentence.
            prompt = meta.get("sentence_id")
            cluster = f"{prefix}/{data['id'] if prompt in (None, '') else prompt}"
            utterances.append(Utterance(f"{prefix}/{data['id']}#{len(utterances) + 1}", cluster,
                                        data, ref_raw, stages, meta))
        inputs.append({"file": Path(path).name, "sha256": hashlib.sha256(content).hexdigest(),
                       "utterances": lines})
    return utterances, inputs, excluded


def _check_meta(meta: Any, where: str) -> None:
    if not isinstance(meta, dict):
        raise InputError(f"{where}: meta must be an object")
    groups = meta.get("variants")
    if groups is not None and not (isinstance(groups, list) and all(
            isinstance(g, list) and len(g) >= 2 and all(isinstance(f, str) and f for f in g)
            for g in groups)):
        raise InputError(f"{where}: meta.variants must be a list of lists of two or more forms")
    if not isinstance(meta.get("ref_spoken", ""), (str, type(None))):
        raise InputError(f"{where}: meta.ref_spoken must be a string")


def reference_sha256(utterances: Sequence[Utterance]) -> str:
    """Identity of the scored set: ids, references and metadata, independent of order."""
    def row(u: Utterance) -> str:
        fields = [u.data["dataset"], u.data["split"], str(u.data["id"]),
                  unicodedata.normalize("NFC", u.ref_raw), u.data.get("ref_norm"),
                  u.meta.get("proper_nouns") or [], u.meta.get("latin_tokens") or []]
        # Appended only when present, so sets without them keep their earlier hash.
        extra = {k: u.meta[k] for k in ("variants", "ref_spoken") if u.meta.get(k)}
        return json.dumps(fields + ([extra] if extra else []), ensure_ascii=False, sort_keys=True)

    rows = sorted(row(u) for u in utterances)
    return hashlib.sha256("\n".join(rows).encode()).hexdigest()


# Aggregates ---------------------------------------------------------------------------------

def error_block(items: Sequence[Scored], unit: str, ci: bool = True) -> dict:
    counts = [s.words if unit == "word" else s.chars for s in items]
    errors = sum(c.errors for c in counts)
    total = sum(c.ref for c in counts)
    name = "wer" if unit == "word" else "cer"
    block = {
        "substitutions": sum(c.sub for c in counts),
        "insertions": sum(c.ins for c in counts),
        "deletions": sum(c.delete for c in counts),
        "errors": errors,
        "reference_units": total,
        name: vm.rate(errors, total),
    }
    # An empty normalised reference (possible only in side views) has no per-utterance rate.
    rated = [c.errors / c.ref for c in counts if c.ref]
    block[f"mean_utterance_{name}"] = vm.rate(sum(rated), len(rated)) if rated else None
    if ci:
        block["ci95"] = vm.bootstrap_ci([(c.errors, c.ref) for c in counts],
                                        [s.utt.cluster for s in items])
    return block


def profile_block(items: Sequence[Scored]) -> dict:
    exact = sum(s.ref == s.hyp for s in items)
    return {"utterances": len(items), "wer": error_block(items, "word"),
            "cer": error_block(items, "char"),
            "sentence_exact": {"count": exact, "rate": vm.rate(exact, len(items))}}


@dataclass
class Rescued:
    """One utterance with its variants applied, and what they changed."""

    scored: Scored
    matches: Counter
    saved: Counter
    removed: int


def apply_variants(s: Scored) -> Rescued:
    """Rescore against ``s.ref`` accepting the utterance's own variant forms."""
    table = vm.variant_table(s.utt.meta.get("variants") or [])
    matches: Counter = Counter()
    saved: Counter = Counter()
    if not table or s.ref == s.hyp:
        return Rescued(s, matches, saved, 0)
    ops = vm.align(s.ref, s.hyp, variants=table)
    best_form = list(s.ref)
    for op in reversed(ops):
        if op.kind != "var":
            continue
        ref_span, hyp_span = s.ref[op.i:op.i + op.n], s.hyp[op.j:op.j + op.m]
        best_form[op.i:op.i + op.n] = hyp_span
        pair = (" ".join(ref_span), " ".join(hyp_span))
        matches[pair] += 1
        saved[pair] += vm.count_ops(vm.align(ref_span, hyp_span), op.n).errors
    words = vm.count_ops(ops, len(s.ref))
    chars = _char_counts("".join(best_form), "".join(s.hyp))
    if chars.errors > s.chars.errors:
        chars = s.chars
    # Denominators stay those of the reference as written.
    scored = Scored(s.utt, s.ref, s.hyp, ops, words, chars._replace(ref=s.chars.ref))
    return Rescued(scored, matches, saved, s.words.errors - words.errors)


def _rescue_block(items: Sequence[Rescued]) -> dict:
    matches: Counter = Counter()
    saved: Counter = Counter()
    for item in items:
        matches.update(item.matches)
        saved.update(item.saved)
    block = profile_block([item.scored for item in items])
    # Exact here means no word error, since an accepted variant differs as text.
    exact = sum(item.scored.words.errors == 0 for item in items)
    block["sentence_exact"] = {"count": exact, "rate": vm.rate(exact, len(items))}
    block.update({
        "utterances_with_variants": sum(bool(i.scored.utt.meta.get("variants")) for i in items),
        "variant_matches": sum(matches.values()),
        "word_errors_removed": sum(item.removed for item in items),
        "by_variant": [{"reference": a, "hypothesis": b, "matches": count,
                        "word_errors_removed": saved[(a, b)]}
                       for (a, b), count in sorted(matches.items(),
                                                   key=lambda x: (-x[1], x[0]))],
    })
    return block


def variant_view(items: Sequence[Scored]) -> Any:
    """``normalized`` with each utterance's own accepted variants counted as correct."""
    if not any(s.utt.meta.get("variants") for s in items):
        return "NOT_APPLICABLE (no accepted variants in this set)"
    return _rescue_block([apply_variants(s) for s in items])


def _spoken_score(s: Scored, stage: str) -> Optional[Scored]:
    spoken = s.utt.meta.get("ref_spoken")
    if not spoken or not vn.words(spoken):
        return None
    return score_text(s.utt, vn.normalize(spoken), vn.normalize(s.utt.stages[stage]))


def _winner(written: Scored, spoken: Optional[Scored]) -> str:
    if spoken is None:
        return "no_spoken_reference"
    if spoken.words.errors < written.words.errors:
        return "spoken"
    return "text" if written.words.errors < spoken.words.errors else "tie_text_used"


def _used(winners: Counter) -> dict:
    return {name: winners[name]
            for name in ("text", "spoken", "tie_text_used", "no_spoken_reference")}


def spoken_view(items: Sequence[Scored], stage: str) -> Any:
    """Per utterance, the written or the read-aloud reference, whichever has fewer word errors."""
    if not any(s.utt.meta.get("ref_spoken") for s in items):
        return "NOT_APPLICABLE (no spoken references in this set)"
    chosen: List[Scored] = []
    winners: Counter = Counter()
    for s in items:
        other = _spoken_score(s, stage)
        winner = _winner(s, other)
        winners[winner] += 1
        chosen.append(other if winner == "spoken" and other else s)
    block = profile_block(chosen)
    block["reference_used"] = _used(winners)
    return block


def combined_view(items: Sequence[Scored], stage: str) -> Any:
    """Both references with the utterance's variants, then the one with fewer word errors."""
    if not any(s.utt.meta.get("variants") or s.utt.meta.get("ref_spoken") for s in items):
        return "NOT_APPLICABLE (no accepted variants or spoken references in this set)"
    chosen: List[Rescued] = []
    winners: Counter = Counter()
    for s in items:
        written = apply_variants(s)
        other = _spoken_score(s, stage)
        aloud = apply_variants(other) if other else None
        winner = _winner(written.scored, aloud.scored if aloud else None)
        winners[winner] += 1
        chosen.append(aloud if winner == "spoken" and aloud else written)
    block = _rescue_block(chosen)
    block["reference_used"] = _used(winners)
    return block


def boundary_block(items: Sequence[Scored]) -> dict:
    only = joins = splits = missed = spurious = preserved = free_errors = errors = total = 0
    examples: Counter = Counter()
    for s in items:
        ops = vm.align(s.ref, s.hyp, boundaries=True) if s.ref != s.hyp else s.ops
        only += s.ref != s.hyp and "".join(s.ref) == "".join(s.hyp)
        free_errors += vm.count_ops(ops, len(s.ref)).errors
        errors += s.words.errors
        total += len(s.ref)
        previous_good = False
        for op in ops:
            good = op.kind in ("ok", "join", "split")
            preserved += good and previous_good
            previous_good = good
            if op.kind in ("join", "split"):
                pair = (" ".join(s.ref[op.i:op.i + op.n]), " ".join(s.hyp[op.j:op.j + op.m]))
                examples[pair] += 1
                if op.kind == "join":
                    joins += 1
                    missed += op.n - 1
                else:
                    splits += 1
                    spurious += op.m - 1
    free = vm.rate(free_errors, total)
    return {
        "utterances_differing_only_in_spaces": only,
        "join_events": joins,
        "split_events": splits,
        "boundaries_preserved": preserved,
        "boundaries_missed": missed,
        "boundaries_spurious": spurious,
        "word_boundary_accuracy": vm.rate(preserved, preserved + missed + spurious),
        "wer_if_boundaries_free": free,
        "wer_points_due_to_boundaries": None if free is None else errors / total - free,
        "examples": _top(examples, ("reference", "hypothesis")),
    }


def _top(counter: Counter, names: Sequence[str], limit: int = EXAMPLES) -> List[dict]:
    ordered = sorted(counter.items(), key=lambda item: (-item[1], item[0]))[:limit]
    return [{**dict(zip(names, key)), "count": count} for key, count in ordered]


def spelling_block(items: Sequence[Scored], lexicon: Optional[Set[str]]) -> dict:
    categories: Counter = Counter()
    examples: Dict[str, Counter] = {}
    kinds: Counter = Counter()
    hyp_words = hyp_known = ref_words = ref_known = 0
    for s in items:
        if lexicon is not None:
            checked = [w for w in s.hyp if vm.is_checkable_word(w)]
            hyp_words += len(checked)
            hyp_known += sum(w in lexicon for w in checked)
            checked = [w for w in s.ref if vm.is_checkable_word(w)]
            ref_words += len(checked)
            ref_known += sum(w in lexicon for w in checked)
        for op in s.ops:
            if op.kind != "sub":
                continue
            ref, hyp = s.ref[op.i], s.hyp[op.j]
            category = vm.near_miss(ref, hyp)
            categories[category] += 1
            examples.setdefault(category, Counter())[(ref, hyp)] += 1
            if lexicon is None:
                continue
            if not (vm.is_checkable_word(ref) and vm.is_checkable_word(hyp)):
                kinds["not_checkable"] += 1
            elif ref not in lexicon:
                kinds["reference_not_in_list"] += 1
            elif hyp in lexicon:
                kinds["real_word_error"] += 1
            else:
                kinds["non_word_error"] += 1
    total = sum(categories.values())
    block: Dict[str, Any] = {
        "substitutions": total,
        "near_miss_proxies": {
            name: {"count": count, "share": vm.rate(count, total),
                   "examples": _top(examples[name], ("reference", "hypothesis"), 5)}
            for name, count in sorted(categories.items())},
    }
    if lexicon is None:
        block["word_list"] = NOT_MEASURED
        return block
    block["word_list"] = {
        "hypothesis_words_checked": hyp_words,
        "hypothesis_words_in_list": vm.rate(hyp_known, hyp_words),
        "non_word_rate": vm.rate(hyp_words - hyp_known, hyp_words),
        "reference_words_in_list": vm.rate(ref_known, ref_words),
        "substitutions_by_kind": {
            name: {"count": kinds[name], "share": vm.rate(kinds[name], total)}
            for name in ("non_word_error", "real_word_error", "reference_not_in_list",
                         "not_checkable")},
    }
    return block


def unicode_block(utterances: Sequence[Utterance], stage: str) -> dict:
    rules = ("hyphen_as_space", "remove_punctuation", "collapse_whitespace")
    reasons: Counter = Counter()
    matched = ref_not_nfc = hyp_not_nfc = 0
    for u in utterances:
        ref = vn.apply_rules(u.ref_raw, rules).split()
        hyp = vn.apply_rules(u.stages[stage], rules).split()
        ref_not_nfc += sum(unicodedata.normalize("NFC", w) != w for w in ref)
        hyp_not_nfc += sum(unicodedata.normalize("NFC", w) != w for w in hyp)
        for op in _align([vm.code_point_key(w) for w in ref], [vm.code_point_key(w) for w in hyp]):
            if op.kind == "ok":
                matched += 1
                reason = vm.unicode_difference(ref[op.i], hyp[op.j])
                if reason:
                    reasons[reason] += 1
    return {
        "matched_words": matched,
        "code_point_only_differences": {
            name: reasons[name] for name in ("nfc_only", "zero_width_only", "mark_order")},
        "unicode_accuracy": vm.rate(matched - sum(reasons.values()), matched),
        "reference_words_not_nfc": ref_not_nfc,
        "hypothesis_words_not_nfc": hyp_not_nfc,
    }


def punctuation_block(utterances: Sequence[Utterance], stage: str) -> Any:
    if stage not in PUNCT_STAGES:
        return "NOT_APPLICABLE (stage does not restore punctuation)"
    totals = {mark: vm.MarkCount() for mark in vn.PUNCT_MARKS}
    eligible = unmarked = spurious = doubled = 0
    for u in utterances:
        doubled += vm.doubled_punctuation(u.stages[stage])
        _, leading, after = vn.words_and_marks(u.ref_raw)
        if not leading and not any(after):
            unmarked += 1
            _, hyp_lead, hyp_after = vn.words_and_marks(u.stages[stage])
            spurious += len(hyp_lead) + sum(map(len, hyp_after))
            continue
        eligible += 1
        vm.punctuation_counts(u.ref_raw, u.stages[stage], totals)
    micro = vm.MarkCount(*(sum(getattr(c, a) for c in totals.values()) for a in ("tp", "fp", "fn")))
    return {
        "utterances_scored": eligible,
        "utterances_with_unpunctuated_reference": unmarked,
        "marks_added_to_unpunctuated_references": spurious,
        "doubled_punctuation_runs": doubled,
        "doubled_per_100_utterances": vm.rate(100 * doubled, len(utterances)),
        "marks": ({mark: count.scores() for mark, count in totals.items()}
                  if eligible else NOT_MEASURED),
        "all_marks": micro.scores() if eligible else NOT_MEASURED,
    }


def capture_block(items: Sequence[Scored]) -> dict:
    block = {}
    for name, position in (("first_word", 0), ("last_word", -1)):
        outcomes: Counter = Counter()
        failures: List[dict] = []
        for s in items:
            ops = vm.align(s.ref, s.hyp, boundaries=True) if s.ref != s.hyp else s.ops
            target = position % len(s.ref)
            op = next(o for o in ops if o.n and o.i <= target < o.i + o.n)
            if op.kind in ("ok", "join", "split"):
                outcomes["captured"] += 1
                continue
            outcome = "deleted" if op.kind == "del" else "substituted"
            outcomes[outcome] += 1
            failures.append({"utterance": s.utt.key, "expected": s.ref[target],
                             "got": s.hyp[op.j] if op.m else "", "outcome": outcome})
        block[name] = {
            "captured": outcomes["captured"],
            "substituted": outcomes["substituted"],
            "deleted": outcomes["deleted"],
            "capture_rate": vm.rate(outcomes["captured"], len(items)),
            "failures": failures[:FAILURES],
        }
    return block


def repetition_block(items: Sequence[Scored]) -> dict:
    found: Counter = Counter()
    for s in items:
        for unit in vm.hallucinated_repeats(s.ref, s.hyp):
            found[(unit,)] += 1
    total = sum(found.values())
    words = sum(len(s.hyp) for s in items)
    return {"count": total, "per_100_utterances": vm.rate(100 * total, len(items)),
            "per_1000_words": vm.rate(1000 * total, words),
            "examples": _top(found, ("repeated",))}


def entity_blocks(items: Sequence[Scored]) -> Tuple[Any, Any]:
    nouns = noun_hits = noun_utts = 0
    tokens: Counter = Counter()
    missed: Counter = Counter()
    code_utts = 0
    for s in items:
        listed = Counter(" ".join(vn.words(n)) for n in s.utt.meta.get("proper_nouns") or [])
        noun_utts += bool(listed)
        for noun, count in listed.items():
            hits = min(count, vm.phrase_count(noun.split(), s.hyp))
            nouns += count
            noun_hits += hits
            if hits < count:
                missed[(noun,)] += count - hits
        latin = Counter(w for t in s.utt.meta.get("latin_tokens") or [] for w in vn.words(t))
        code_utts += bool(latin)
        for token, count in latin.items():
            hits = min(count, s.hyp.count(token))
            tokens["total"] += count
            tokens["latin"] += hits
            instead = sum(op.kind == "sub" and s.ref[op.i] == token
                          and vm.is_devanagari(s.hyp[op.j]) for op in s.ops)
            instead = min(instead, count - hits)
            tokens["devanagari"] += instead
            tokens["missing"] += count - hits - instead
    proper: Any = NOT_MEASURED
    if nouns:
        proper = {"utterances": noun_utts, "total": nouns, "recalled": noun_hits,
                  "recall": noun_hits / nouns, "missed": _top(missed, ("proper_noun",))}
    code: Any = NOT_MEASURED
    if tokens["total"]:
        code = {"utterances": code_utts, "total": tokens["total"],
                "recalled_in_latin": tokens["latin"],
                "recall": tokens["latin"] / tokens["total"],
                "devanagari_word_at_that_position": tokens["devanagari"],
                "otherwise_missing": tokens["missing"]}
    return proper, code


def _length_bucket(utt: Utterance) -> str:
    size = len(vn.words(utt.ref_raw))
    return next(name for limit, name in LENGTH_BUCKETS if size <= limit)


def breakdown_block(by_profile: Dict[str, List[Scored]]) -> dict:
    groupers: Dict[str, Callable[[Utterance], Any]] = {
        "category": lambda u: u.data.get("category"),
        "speaker": lambda u: u.data.get("speaker"),
        "utterance_length": _length_bucket,
        "dataset": lambda u: u.data["dataset"],
        "split": lambda u: u.data["split"],
    }
    result: Dict[str, Any] = {}
    for name, group_of in groupers.items():
        groups: Dict[str, Dict[str, List[Scored]]] = {}
        for profile, items in by_profile.items():
            for s in items:
                value = group_of(s.utt)
                if value is not None:
                    groups.setdefault(str(value), {}).setdefault(profile, []).append(s)
        if not groups:
            result[name] = NOT_MEASURED
            continue
        result[name] = {
            value: {profile: {"utterances": len(items),
                              "reference_words": sum(s.words.ref for s in items),
                              "wer": error_block(items, "word", ci=False)["wer"],
                              "cer": error_block(items, "char", ci=False)["cer"]}
                    for profile, items in profiles.items()}
            for value, profiles in sorted(groups.items())}
    speakers = result["speaker"]
    if speakers != NOT_MEASURED:
        for profile in by_profile:
            values = sorted(g[profile]["wer"] for g in speakers.values()
                            if g.get(profile, {}).get("wer") is not None)
            if values:
                middle = len(values) // 2
                median = values[middle] if len(values) % 2 else sum(values[middle - 1:middle + 1]) / 2
                result.setdefault("speaker_wer_spread", {})[profile] = {
                    "speakers": len(values), "min": values[0], "median": median,
                    "max": values[-1]}
    return result


# Stage contribution -------------------------------------------------------------------------

def _word_status(s: Scored) -> Dict[int, Tuple[bool, str]]:
    return {op.i: (op.kind == "ok", s.hyp[op.j] if op.m else "(deleted)")
            for op in s.ops if op.n}


def contribution(before: List[Scored], after: List[Scored]) -> dict:
    """Effect of a later stage on the utterances that have both stages."""
    earlier = {s.utt.key: s for s in before}
    pairs = [(earlier[s.utt.key], s) for s in after if s.utt.key in earlier]
    tally: Counter = Counter()
    harmful: Counter = Counter()
    fixes: Counter = Counter()
    where: Dict[Tuple[str, ...], str] = {}
    for a, b in pairs:
        delta = b.words.errors - a.words.errors
        tally["improved" if delta < 0 else "worsened" if delta > 0 else "unchanged"] += 1
        status_a, status_b = _word_status(a), _word_status(b)
        for index, word in enumerate(a.ref):
            ok_a, got_a = status_a[index]
            ok_b, got_b = status_b[index]
            if ok_a and not ok_b:
                tally["broken"] += 1
                harmful[(word, got_b)] += 1
                where.setdefault(("h", word, got_b), a.utt.key)
            elif ok_b and not ok_a:
                tally["fixed"] += 1
                fixes[(got_a, word)] += 1
                where.setdefault(("f", got_a, word), a.utt.key)
            elif ok_a:
                tally["kept_correct"] += 1
            else:
                tally["kept_wrong"] += 1
    words = sum(a.words.ref for a, _ in pairs)
    change = sum(b.words.errors - a.words.errors for a, b in pairs)
    harmful_top = _top(harmful, ("correct_before", "after"))
    for row in harmful_top:
        row["example"] = where[("h", row["correct_before"], row["after"])]
    fixes_top = _top(fixes, ("before", "correct_after"))
    for row in fixes_top:
        row["example"] = where[("f", row["before"], row["correct_after"])]
    return {
        "paired_utterances": len(pairs),
        "utterances": {k: tally[k] for k in ("improved", "worsened", "unchanged")},
        "reference_words": {k: tally[k] for k in ("fixed", "broken", "kept_correct", "kept_wrong")},
        "net_error_change": change,
        "wer_change": vm.rate(change, words),
        "wer_change_ci95": vm.bootstrap_ci(
            [(b.words.errors - a.words.errors, a.words.ref) for a, b in pairs],
            [a.utt.cluster for a, _ in pairs]),
        "harmful_edits": harmful_top,
        "fixes": fixes_top,
    }


# Timing -------------------------------------------------------------------------------------

def _distribution(values: List[float]) -> Any:
    if not values:
        return NOT_MEASURED
    ordered = sorted(values)

    def at(p: float) -> float:
        rank = (len(ordered) - 1) * p
        low = int(rank)
        high = min(low + 1, len(ordered) - 1)
        return ordered[low] + (ordered[high] - ordered[low]) * (rank - low)

    return {"n": len(ordered), "p50": at(0.5), "p95": at(0.95)}


RUN_INFO_KEYS = {
    "cold_load_ms": ("cold_load_ms", "cold_load_time_ms", "model_load_ms"),
    "peak_rss_mb": ("peak_rss_mb", "peak_rss_mib"),
    "cpu_seconds": ("cpu_seconds", "cpu_time_sec"),
    "cpu_percent": ("cpu_percent",),
    "mic_startup_ms": ("mic_startup_ms", "microphone_startup_ms"),
    "real_time_factor_reported": ("real_time_factor", "rtf"),
}


def timing_block(utterances: Sequence[Utterance], run_infos: Sequence[dict]) -> dict:
    offline: List[Tuple[float, Any]] = []
    live: List[Tuple[float, Any]] = []
    for u in utterances:
        timing = u.data.get("timing") or {}
        parts = [timing.get(k) for k in ("features_ms", "decode_ms", "post_ms")]
        # A total of zero is an unfilled field, not a measurement.
        if parts[1] is not None and sum(p or 0 for p in parts) > 0:
            offline.append((sum(p or 0 for p in parts), u.data.get("audio_sec")))
        if (timing.get("live_total_ms") or 0) > 0:
            live.append((timing["live_total_ms"], u.data.get("audio_sec")))

    def factor(rows: List[Tuple[float, Any]]) -> Any:
        usable = [(ms, sec) for ms, sec in rows if sec]
        total = sum(sec for _, sec in usable)
        return sum(ms for ms, _ in usable) / 1000 / total if total else NOT_MEASURED

    block = {
        "offline_compute_ms": _distribution([ms for ms, _ in offline]),
        "offline_real_time_factor": factor(offline),
        "live_total_compute_ms": _distribution([ms for ms, _ in live]),
        "live_real_time_factor": factor(live),
    }
    for name, aliases in RUN_INFO_KEYS.items():
        values = [info[a] for info in run_infos for a in aliases[:] if a in info]
        block[name] = values[0] if len(values) == 1 else values or NOT_MEASURED
    block["machine"] = [i["machine"] for i in run_infos if "machine" in i] or NOT_MEASURED
    return block


# Report -------------------------------------------------------------------------------------

def _rounded(value: Any) -> Any:
    if isinstance(value, float):
        return round(value, 6)
    if isinstance(value, dict):
        return {k: _rounded(v) for k, v in value.items()}
    if isinstance(value, list):
        return [_rounded(v) for v in value]
    return value


def corpus_block(utterances: Sequence[Utterance], excluded: Counter) -> dict:
    ids = Counter(u.cluster for u in utterances)
    speakers = {str(u.data["speaker"]) for u in utterances if u.data.get("speaker") is not None}
    disagreements: List[dict] = []
    compared = 0
    for u in utterances:
        theirs = u.data.get("ref_norm")
        if theirs is None:
            continue
        compared += 1
        ours, dataset = vn.normalize(u.ref_raw), vn.normalize(theirs)
        if ours != dataset:
            disagreements.append({"utterance": u.key, "from_ref_raw": ours,
                                  "from_ref_norm": dataset})
    return {
        "utterances": len(utterances),
        "distinct_prompts": len(ids),
        "utterances_sharing_a_prompt_id": sum(c for c in ids.values() if c > 1),
        "excluded": dict(sorted(excluded.items())),
        "excluded_total": sum(excluded.values()),
        "reference_words": {
            p: sum(len(vn.words(u.ref_raw, p)) for u in utterances) for p in vn.HEADLINE_PROFILES},
        "number_bearing_references": sum(
            any(c.isdigit() for c in u.ref_raw) for u in utterances),
        "reference_sha256": reference_sha256(utterances),
        "datasets": sorted({str(u.data["dataset"]) for u in utterances}),
        "splits": sorted({f"{u.data['dataset']}/{u.data['split']}" for u in utterances}),
        "speakers": len(speakers) if speakers else NOT_MEASURED,
        "utterances_without_speaker": sum(u.data.get("speaker") is None for u in utterances),
        "audio_sec": sum(u.data.get("audio_sec") or 0 for u in utterances) or NOT_MEASURED,
        "dataset_reference_audit": {
            "compared": compared, "disagreements": len(disagreements),
            "examples": disagreements[:10]} if compared else NOT_MEASURED,
    }


def build_report(paths: Sequence[str], run_info_paths: Sequence[str] = (),
                 lexicon_path: Optional[str] = None) -> dict:
    utterances, inputs, excluded = load(paths)
    if not utterances:
        raise InputError("no scorable utterance")
    run_infos = [json.loads(Path(p).read_text(encoding="utf-8")) for p in run_info_paths]
    lexicon = vm.load_lexicon(lexicon_path) if lexicon_path else None
    stages: Dict[str, Any] = {}
    scored: Dict[str, Dict[str, List[Scored]]] = {}
    for stage in STAGES:
        present = [u for u in utterances if stage in u.stages]
        if not present:
            continue
        scored[stage] = {
            profile: [score_text(u, vn.normalize(u.ref_raw, profile),
                                 vn.normalize(u.stages[stage], profile)) for u in present]
            for profile in vn.PROFILES}
        items = scored[stage]["normalized"]
        plain = [s for s in items if not any(c.isdigit() for c in s.utt.ref_raw)]
        dataset_ref = [score_text(u, vn.normalize(u.data["ref_norm"], "strict"),
                                  vn.normalize(u.stages[stage], "strict"))
                       for u in present if u.data.get("ref_norm") is not None]
        proper, code = entity_blocks(items)
        stages[stage] = {
            "utterances": len(present),
            "missing": len(utterances) - len(present),
            "empty_hypotheses": sum(not u.stages[stage].strip() for u in present),
            "profiles": {p: profile_block(v) for p, v in scored[stage].items()},
            "views": {VARIANT_VIEW: variant_view(items), SPOKEN_VIEW: spoken_view(items, stage),
                      COMBINED_VIEW: combined_view(items, stage)},
            "dataset_reference_view": profile_block(dataset_ref) if dataset_ref else NOT_MEASURED,
            "excluding_number_references": {
                "excluded": len(items) - len(plain),
                "profile": profile_block(plain) if plain else NOT_MEASURED},
            "word_boundaries": boundary_block(items),
            "unicode": unicode_block(present, stage),
            "spelling": spelling_block(items, lexicon),
            "punctuation": punctuation_block(present, stage),
            "capture": capture_block(items),
            "repetition": repetition_block(items),
            "proper_nouns": proper,
            "code_switching": code,
            "breakdowns": breakdown_block(
                {p: scored[stage][p] for p in vn.HEADLINE_PROFILES}),
        }
    names = list(scored)
    steps = list(zip(names, names[1:]))
    if len(names) > 2:
        steps.append((names[0], names[-1]))
    contributions = [
        {"from": a, "to": b,
         "profiles": {p: contribution(scored[a][p], scored[b][p]) for p in vn.HEADLINE_PROFILES}}
        for a, b in steps]
    lexicon_info: Any = NOT_MEASURED
    if lexicon_path:
        lexicon_info = {"file": Path(lexicon_path).name, "entries": len(lexicon or ()),
                        "sha256": hashlib.sha256(Path(lexicon_path).read_bytes()).hexdigest()}
    real_world = all(str(u.data["dataset"]).startswith(REALWORLD_DATASET) for u in utterances)
    has_variants = any(u.meta.get("variants") for u in utterances)
    return _rounded({
        "schema": REPORT_SCHEMA,
        "headline_view": VARIANT_VIEW if real_world and has_variants else "normalized",
        "scorer": {
            "version": SCORER_VERSION,
            "normalization_version": vn.NORMALIZATION_VERSION,
            "normalization_fingerprint": vn.fingerprint(),
            "profiles": {k: list(v) for k, v in vn.PROFILES.items()},
            "rules": vn.rule_table(),
            "bootstrap": {"seed": vm.BOOTSTRAP_SEED, "resamples": vm.BOOTSTRAP_RESAMPLES},
            "lexicon": lexicon_info,
        },
        "inputs": inputs,
        "corpus": corpus_block(utterances, excluded),
        "stages": stages,
        "contributions": contributions,
        "timing": timing_block(utterances, run_infos),
        "grammatical_correctness": "NOT_MEASURED (needs human rating)",
        "run_info": run_infos or NOT_MEASURED,
    })


def dump_json(report: dict) -> str:
    return json.dumps(report, ensure_ascii=False, indent=1) + "\n"


SUMMARY_OMITS = ("examples", "failures", "fixes", "harmful_edits")


def summary_report(report: dict) -> dict:
    """The report without its example lists: every number is kept, so it is small enough to commit.

    The regression check and the comparison table read a summary the same way as a full report.
    """
    def strip(node: Any) -> Any:
        if isinstance(node, dict):
            return {key: strip(value) for key, value in node.items()
                    if not (key in SUMMARY_OMITS and isinstance(value, list))}
        if isinstance(node, list):
            return [strip(value) for value in node]
        return node

    summary = strip(report)
    summary["omitted_lists"] = list(SUMMARY_OMITS)
    return summary


def main(argv: Optional[Sequence[str]] = None) -> int:
    parser = argparse.ArgumentParser(description=(__doc__ or "").split("\n")[0])
    commands = parser.add_subparsers(dest="command", required=True)
    score = commands.add_parser("score", help="score hypothesis files")
    score.add_argument("hypotheses", nargs="+")
    score.add_argument("--run-info", action="append", default=[])
    score.add_argument("--lexicon")
    score.add_argument("--json-out")
    score.add_argument("--summary-json-out",
                       help="the same report without example lists (small enough to commit)")
    score.add_argument("--markdown-out")
    compare = commands.add_parser("compare", help="render the comparison table")
    for name in ("fleurs", "real-world", "android"):
        compare.add_argument(f"--{name}")
    compare.add_argument("--markdown-out")
    args = parser.parse_args(argv)
    try:
        if args.command == "score":
            report = build_report(args.hypotheses, args.run_info, args.lexicon)
            markdown = voice_report.markdown(report)
            if args.json_out:
                Path(args.json_out).write_text(dump_json(report), encoding="utf-8")
            if args.summary_json_out:
                Path(args.summary_json_out).write_text(dump_json(summary_report(report)),
                                                       encoding="utf-8")
        else:
            reports = [
                json.loads(Path(p).read_text(encoding="utf-8")) if p else None
                for p in (args.fleurs, args.real_world, args.android)]
            markdown = voice_report.comparison(reports)
    except (InputError, ValueError, OSError) as error:
        print(f"error: {error}", file=sys.stderr)
        return 2
    if args.markdown_out:
        Path(args.markdown_out).write_text(markdown, encoding="utf-8")
    else:
        sys.stdout.write(markdown)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
