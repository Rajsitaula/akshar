#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Extra stage ``delta``: what a run changed against the run it was started from.

A run made with ``--base <run id> --add-source <source id>`` reuses the normalized lists and the
morphology cache of the base run and merges the new source into the base attestation table; the
later stages run again. A run made with ``--base <run id> --from <stage>`` takes the tables of
the earlier stages as they are and computes the later stages again with the code of the day. This
stage reads the research tables of both runs side by side and writes the words whose validity,
spelling level, tier (from all sources and from cleared sources), weights or distribution
eligibility differ, and the words that are new.
Both tables are read by their headers, so the base may have other columns.

For a run of the second kind the weights of most words move a little when the weight model
changes, so the delta table lists only the words with another change; the statistics still count
every weight change. They also say where the words of each tier rule of the base run went, for
all production words and for those with at least ``FREQUENT_MIN_COUNT`` occurrences.

With ``--compare <run id>`` a run that added a source is read against a run recomputed from the
same base instead of the base itself. Both then hold the base's words under the same code, and
the difference is the added source alone.

The delta table may hold words of an added source. It stays with the data, like every table of
the research vocabulary. The statistics hold counts only.
"""

from __future__ import annotations

from typing import Dict, Iterator, List, Optional, Sequence, Tuple

import vp_common as vc
import vp_properties as vp
import vp_registry as vr

WATCHED = ("validity_band", "validity_basis", "spelling", "tier", "tier_cleared", "w_all", "w_cleared",
           "distribution", "n_groups", "freq_confidence", "validity_band_strict", "validity_basis_strict")
STRICT_BAND = "validity_band_strict"
DELTA_COLUMNS = ("word", "in_added_source", "changed") + tuple(
    f"{side}_{name}" for name in WATCHED for side in ("base", "new"))
WEIGHTS = ("w_all", "w_cleared")
FREQUENT_MIN_COUNT = 1000


def _table(path) -> Tuple[Dict[str, int], Iterator[List[str]]]:
    header = next(vc.rows(path))
    return {name: i for i, name in enumerate(header)}, vc.rows(path, skip_header=True)


def _in_production(row: Sequence[str], col: Dict[str, int]) -> Tuple[bool, bool]:
    """(in the larger production list, in the cleared one)."""
    if row[col["tier"]] == "-":
        return False, False
    dist = row[col["distribution"]]
    return dist in vp.ELIGIBLE, dist == vp.D_ELIGIBLE


def _size(delta: int) -> str:
    return "1" if delta == 1 else ("2 to 9" if delta < 10 else "10 and more")


def run_stage(run: vc.Run, compare: Optional[str] = None) -> Dict[str, object]:
    base = vc.compared_base(run)
    if base is None:
        raise SystemExit("delta: this run has no base run (it was not made with --base)")
    base_run = vc.Run(run.root, base["base"])
    recomputed = "add_source" not in base
    added_id = base.get("add_source")
    started_from = base["base"]
    if compare and compare != base_run.id:
        # A run that goes back to the same full run and added no source holds the words of that run
        # from its sources, so it can stand in for the base: the difference is then what the added
        # source changes under the code of that run, with no change of code mixed in. Either run
        # may have been recomputed on the way (``vc.lineage``).
        other = vc.Run(run.root, compare)
        root, added_id = vc.lineage(run)
        other_root, other_added = vc.lineage(other)
        if added_id is None or other_added is not None or other_root != root or vc.compared_base(other) is None:
            raise SystemExit(f"delta: run {compare} is not a run recomputed from {root}, the run to which this "
                             "one added a source")
        base_run = other
        recomputed = False
        started_from = root
    added = None
    if not recomputed:
        added = next((s.index for s in vr.read(run.work / "registry.tsv") if s.id == added_id and s.used), None)
        if added is None:
            raise SystemExit(f"delta: {added_id} is not a used source of this run")
    ocol, old_rows = _table(base_run.out / "research.tsv.gz")
    ncol, new_rows = _table(run.out / "research.tsv.gz")
    watched = [w for w in WATCHED if w in ocol and w in ncol]
    changed = {w: 0 for w in watched}
    changed_elsewhere = {w: 0 for w in watched}
    transitions: Dict[str, Dict[str, int]] = {"validity_band": {}, "spelling": {}, "tier": {}, "tier_cleared": {},
                                              STRICT_BAND: {}}
    both_strict = STRICT_BAND in ocol and STRICT_BAND in ncol
    production_strict = {k: {"base": 0, "this_run": 0, "entered": 0, "left": 0} for k in ("larger", "cleared")}

    def strict(row: Sequence[str], col: Dict[str, int], larger: bool, cleared: bool) -> Tuple[bool, bool]:
        """The same two lists when only the rows the strict reading validates are kept."""
        keep = both_strict and row[col[STRICT_BAND]] in vp.VALIDATED_BANDS
        return larger and keep, cleared and keep
    # What the strict reading says of the words and rows that the added source brought into the
    # first reading (counts only).
    newly: Dict[str, object] = {"words": 0, "by_band_of_the_strict_reading": {}, "by_basis_of_the_strict_reading": {},
                                "by_basis_of_the_first_reading_and_band_of_the_strict_reading": {}}
    entered_kept = {k: {"entered_in_the_first_reading": 0, "of_these_validated_by_the_strict_reading": 0,
                        "of_these_attested_by_the_added_source": 0,
                        "of_these_attested_by_it_and_validated_by_the_strict_reading": 0}
                    for k in ("larger", "cleared")}

    def tally(d: object, key: str) -> None:
        d[key] = d.get(key, 0) + 1  # type: ignore[index,attr-defined]

    def entered(key: str, row: Sequence[str], attested: bool) -> None:
        kept = both_strict and row[ncol[STRICT_BAND]] in vp.VALIDATED_BANDS
        e = entered_kept[key]
        e["entered_in_the_first_reading"] += 1
        e["of_these_validated_by_the_strict_reading"] += kept
        e["of_these_attested_by_the_added_source"] += attested
        e["of_these_attested_by_it_and_validated_by_the_strict_reading"] += (attested and kept)
    to_weaker: Dict[str, int] = {}
    to_weaker_kinds: Dict[str, int] = {}
    by_base_rule: Dict[str, Dict[str, int]] = {"words": {}, "frequent_words": {}}
    rule_at = ocol.get("tier_rule")
    weight_size: Dict[str, Dict[str, int]] = {"w_all": {}, "w_cleared": {}}
    production = {k: {"base": 0, "this_run": 0, "entered": 0, "left": 0} for k in ("larger", "cleared")}
    new_by_band: Dict[str, int] = {}
    words = {"in_the_base_run": 0, "in_this_run": 0, "new_words": 0, "attested_by_the_added_source": 0,
             "attested_by_the_added_source_and_already_in_the_base_run": 0,
             "words_of_the_base_run_with_any_change": 0, "words_of_the_base_run_missing_in_this_run": 0}
    rows_out = 0
    name = f"delta-vs-{base_run.id}.tsv.gz"
    old: Optional[List[str]] = next(old_rows, None)
    with vc.Writer(run.out / name) as out:
        out.row(DELTA_COLUMNS)
        for new in new_rows:
            words["in_this_run"] += 1
            while old is not None and old[0] < new[0]:
                words["in_the_base_run"] += 1
                words["words_of_the_base_run_missing_in_this_run"] += 1
                old = next(old_rows, None)
            here = added is not None and str(added) in new[ncol["sources"]].split(",")
            if here:
                words["attested_by_the_added_source"] += 1
            larger, cleared = _in_production(new, ncol)
            production["larger"]["this_run"] += larger
            production["cleared"]["this_run"] += cleared
            larger_s, cleared_s = strict(new, ncol, larger, cleared)
            production_strict["larger"]["this_run"] += larger_s
            production_strict["cleared"]["this_run"] += cleared_s
            if old is None or old[0] != new[0]:
                words["new_words"] += 1
                band = new[ncol["validity_band"]]
                new_by_band[band] = new_by_band.get(band, 0) + 1
                production["larger"]["entered"] += larger
                production["cleared"]["entered"] += cleared
                for key, now in (("larger", larger), ("cleared", cleared)):
                    if now:
                        entered(key, new, here)
                production_strict["larger"]["entered"] += larger_s
                production_strict["cleared"]["entered"] += cleared_s
                out.row([new[0], 1 if here else 0, "new"] + [
                    x for w in WATCHED for x in ("-", new[ncol[w]] if w in ncol else "-")])
                rows_out += 1
                continue
            words["in_the_base_run"] += 1
            if here:
                words["attested_by_the_added_source_and_already_in_the_base_run"] += 1
            was_larger, was_cleared = _in_production(old, ocol)
            for key, was, now in (("larger", was_larger, larger), ("cleared", was_cleared, cleared)):
                production[key]["base"] += was
                production[key]["entered"] += (now and not was)
                production[key]["left"] += (was and not now)
                if now and not was:
                    entered(key, new, here)
            if here and both_strict and old[ocol["validity_band"]] not in vp.VALIDATED_BANDS \
                    and new[ncol["validity_band"]] in vp.VALIDATED_BANDS:
                newly["words"] += 1  # type: ignore[operator]
                band_s = new[ncol[STRICT_BAND]]
                tally(newly["by_band_of_the_strict_reading"], band_s)
                tally(newly["by_basis_of_the_strict_reading"], new[ncol["validity_basis_strict"]])
                tally(newly["by_basis_of_the_first_reading_and_band_of_the_strict_reading"],
                      f"{new[ncol['validity_basis']]} -> {band_s}")
            was_larger_s, was_cleared_s = strict(old, ocol, was_larger, was_cleared)
            for key, was, now in (("larger", was_larger_s, larger_s), ("cleared", was_cleared_s, cleared_s)):
                production_strict[key]["base"] += was
                production_strict[key]["entered"] += (now and not was)
                production_strict[key]["left"] += (was and not now)
            diff = [w for w in watched if old[ocol[w]] != new[ncol[w]]]
            old_row, old = old, next(old_rows, None)
            if rule_at is not None and was_larger:
                # where the production words of each tier rule of the base run went
                key = f"{old_row[rule_at]}: {old_row[ocol['tier']]} -> {new[ncol['tier']] if larger else 'not in the list'}"
                by_base_rule["words"][key] = by_base_rule["words"].get(key, 0) + 1
                if int(old_row[ocol["count_all"]]) >= FREQUENT_MIN_COUNT:
                    by_base_rule["frequent_words"][key] = by_base_rule["frequent_words"].get(key, 0) + 1
            if not diff:
                continue
            words["words_of_the_base_run_with_any_change"] += 1
            if "spelling" in diff and new[ncol["spelling"]] == vp.S_WEAKER and "spelling_alternative" in ncol:
                # a spelling the added text made the rarer one: by what separates it from the widest spelling
                tally(to_weaker, f"{old_row[ocol['spelling']]} -> {vp.S_WEAKER}: spelling_alternative "
                                 f"{new[ncol['spelling_alternative']]}")
                tally(to_weaker_kinds, f"{old_row[ocol['spelling']]} -> {vp.S_WEAKER}: {new[ncol['variant_kinds']]}")
            for w in diff:
                changed[w] += 1
                if not here:
                    changed_elsewhere[w] += 1
                if w in transitions:
                    key = f"{old_row[ocol[w]]} -> {new[ncol[w]]}"
                    transitions[w][key] = transitions[w].get(key, 0) + 1
                if w in weight_size:
                    size = _size(abs(int(new[ncol[w]]) - int(old_row[ocol[w]])))
                    weight_size[w][size] = weight_size[w].get(size, 0) + 1
            if recomputed and all(w in WEIGHTS for w in diff):
                continue
            out.row([new[0], 1 if here else 0, ",".join(diff)] + [
                x for w in WATCHED for x in (old_row[ocol[w]] if w in ocol else "-", new[ncol[w]] if w in ncol else "-")])
            rows_out += 1
        while old is not None:
            words["in_the_base_run"] += 1
            words["words_of_the_base_run_missing_in_this_run"] += 1
            old = next(old_rows, None)
    stats: Dict[str, object] = {
        "base": base_run.id, "started_from": started_from, "added_source": added_id or "-",
        "recomputed_from_stage": base.get("from", "-") if recomputed else "-",
        "tier_by_tier_rule_of_the_base_run": {
            "production_words": dict(sorted(by_base_rule["words"].items())),
            f"production_words_with_{FREQUENT_MIN_COUNT}_or_more_occurrences":
                dict(sorted(by_base_rule["frequent_words"].items())),
            "list": "the larger production list of the base run",
        },
        "delta_table_rows": "words with a change other than a weight" if recomputed else "every changed word",
        "words": words, "changed": changed,
        "changed_among_words_the_added_source_does_not_attest": changed_elsewhere,
        "band_transitions": dict(sorted(transitions["validity_band"].items())),
        "spelling_transitions": dict(sorted(transitions["spelling"].items())),
        "tier_transitions": dict(sorted(transitions["tier"].items())),
        "tier_cleared_transitions": dict(sorted(transitions["tier_cleared"].items())),
        "weight_change_size": weight_size,
        "production": production,
        "production_by_the_strict_reading": production_strict if both_strict
        else "NOT_MEASURED: one of the two tables has no strict reading",
        "band_strict_transitions": dict(sorted(transitions[STRICT_BAND].items())),
        "words_of_the_base_run_that_the_added_source_attests_and_the_first_reading_newly_validates":
            {k: (dict(sorted(v.items())) if isinstance(v, dict) else v) for k, v in newly.items()}
            if both_strict and added is not None else "NOT_MEASURED",
        "rows_that_entered_a_production_list": entered_kept if both_strict else "NOT_MEASURED",
        "spelling_levels_that_became_weaker_variant": {
            "by_spelling_alternative": dict(sorted(to_weaker.items())),
            "by_the_classes_that_separate_the_word_from_the_widest_spelling":
                dict(sorted(to_weaker_kinds.items(), key=lambda kv: (-kv[1], kv[0]))),
            "note": "candidate: the word differs from the widest spelling only by the nasal sign, vowel length, "
                    "ba/va, a sibilant or a final halanta, as older, literary and regional spellings do",
        },
        "new_words_by_band": dict(sorted(new_by_band.items())),
        "delta_file": name, "delta_rows": rows_out,
        "note": "a word the added source does not attest can change too: the weights are shares of register totals, "
                "a spelling cluster can get a wider member, and a stem can become validated",
    }
    run.write_stats("delta", stats)
    return stats
