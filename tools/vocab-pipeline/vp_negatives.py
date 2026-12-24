"""Extra stage ``negatives``: how the gates treat words that are known or believed to be wrong.

The labelled words of earlier review rounds hold too few invalid words to measure anything. This
stage measures the gates on larger sets that no cut-off was fitted on:

* ``engine-misspelt`` and ``engine-joined``: forms the morphology engine names as a known mistake.
  A rule keeps them out whatever their evidence, so the informative figure is what the evidence
  alone would have said (taken from the statistics of the ``properties`` stage).
* ``shipped-alias-inputs``: the inputs of the alias table shipped with the app, by kind. Most of
  them are repaired by normalization and never become a candidate; that is counted too.
* ``labelled-misspelling`` and ``labelled-invalid``: the labelled words, both parts, since no
  band depends on a fitted value.

``labelled-valid`` is the positive set. Nothing here is a linguist's judgement: the engine's
flags are rules and the labels are agreements of language models.
"""
from __future__ import annotations

from pathlib import Path
from typing import Dict, List, Optional, Set, Tuple

import vp_common as vc
import vp_properties as vp

C = vp.COL
ALIASES = Path(__file__).resolve().parents[2] / "app/src/main/assets/ime/dict/ne_NP/akshar_ne_aliases_v1.tsv"
VALIDATED = ("high", "valid")
SUGGESTED = ("COMMON", "INFLECTED", "PROPER_NOUN")
GATES = ("validated", "validated_spelling_not_flagged", "production", "suggestion", "suggestion_common_only")


def _rate(k: int, n: int) -> object:
    if n == 0:
        return "NOT_MEASURED"
    lo, hi = vc.wilson(k, n)
    return {"value": round(k / n, 4), "k": k, "n": n, "wilson95": [round(lo, 4), round(hi, 4)]}


def alias_inputs(path: Path = ALIASES) -> Dict[str, str]:
    found: Dict[str, str] = {}
    if path.exists():
        for row in vc.rows(path):
            if len(row) >= 3 and not row[0].startswith("#"):
                found[row[0]] = row[2]
    return found


def sets_of(row: List[str], alias_kind: Optional[str]) -> List[str]:
    """The measured sets one research row belongs to."""
    names: List[str] = []
    rule = row[C["rule"]]
    if rule.endswith("@MISSPELT"):
        names.append("engine-misspelt")
    elif rule.endswith("@JOINED"):
        names.append("engine-joined")
    if alias_kind is not None:
        names.append("shipped-alias-inputs:" + alias_kind)
    label = row[C["label"]]
    if label in ("valid", "misspelling", "invalid"):
        names.append("labelled-" + label)
    return names


def gates_of(row: List[str], production: Optional[List[str]], tier_col: int) -> Set[str]:
    passed: Set[str] = set()
    if row[C["validity_band"]] in VALIDATED:
        passed.add("validated")
        if row[C["spelling"]] in vp.CORRECT_LEVELS:
            passed.add("validated_spelling_not_flagged")
    if production is not None:
        passed.add("production")
        if production[tier_col] in SUGGESTED:
            passed.add("suggestion")
        if production[tier_col] == "COMMON":
            passed.add("suggestion_common_only")
    return passed


def run_stage(run: vc.Run) -> Dict[str, object]:
    aliases = alias_inputs()
    prod_path = run.out / "production-cleared.tsv.gz"
    header = next(vc.rows(prod_path))
    tier_col = header.index("tier")
    production = vc.Side(prod_path, skip_header=True)
    counts: Dict[str, Dict[str, int]] = {}
    bands: Dict[str, Dict[str, int]] = {}
    seen_alias: Dict[str, int] = {}
    for row in vc.rows(run.out / "research.tsv.gz", skip_header=True):
        prod = production.get(row[0])
        kind = aliases.get(row[0])
        names = sets_of(row, kind)
        if not names:
            continue
        if kind is not None:
            seen_alias[kind] = seen_alias.get(kind, 0) + 1
        passed = gates_of(row, prod, tier_col)
        for name in names:
            c = counts.setdefault(name, {"n": 0})
            c["n"] += 1
            for g in passed:
                c[g] = c.get(g, 0) + 1
            b = bands.setdefault(name, {})
            b[row[C["validity_band"]]] = b.get(row[C["validity_band"]], 0) + 1
    sets: Dict[str, object] = {}
    for name in sorted(counts):
        c = counts[name]
        sets[name] = {
            "candidates": c["n"],
            "by_validity_band": dict(sorted(bands[name].items())),
            "passed": {g: _rate(c.get(g, 0), c["n"]) for g in GATES},
        }
    listed: Dict[str, int] = {}
    for kind in aliases.values():
        listed[kind] = listed.get(kind, 0) + 1

    def pooled(names: Tuple[str, ...], gate: str) -> Tuple[int, int]:
        return (sum(counts.get(n, {}).get(gate, 0) for n in names), sum(counts.get(n, {}).get("n", 0) for n in names))

    negative_sets = tuple(n for n in sorted(counts) if n != "labelled-valid")
    summary: Dict[str, object] = {}
    for gate in GATES:
        fp, n_neg = pooled(negative_sets, gate)
        tp, n_pos = pooled(("labelled-valid",), gate)
        summary[gate] = {
            "recall_on_labelled_valid": _rate(tp, n_pos),
            "negatives_let_through": _rate(fp, n_neg),
            "negatives_kept_out": _rate(n_neg - fp, n_neg),
            "precision_on_this_mix": _rate(tp, tp + fp),
        }
    props = run.read_stats("properties")
    stats = {
        "sets": sets,
        "negative_sets_pooled": list(negative_sets),
        "pooled": summary,
        "note_pooled": "a word in two sets is counted in each; precision depends on the mix of the sets and is not"
                       " an estimate for the vocabulary",
        "shipped_alias_inputs_listed_by_kind": dict(sorted(listed.items())),
        "shipped_alias_inputs_that_are_candidates_by_kind": dict(sorted(seen_alias.items())),
        "engine_known_mistakes_by_what_evidence_alone_would_say":
            props.get("known_mistakes_by_what_evidence_alone_would_say", "NOT_MEASURED"),
    }
    run.write_stats("negatives", stats)
    return stats
