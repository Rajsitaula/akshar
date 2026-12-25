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

For the two labelled sets the route is written down as well: the basis of the validity, the
spelling level and the tier of every labelled wrong word that reaches the production list, for
all of them and for the part that was never looked at while the mechanisms were written. That
part is defined by a file of words, kept with the data and not in the repository; no rule names a
labelled word.

``labelled-valid`` is the positive set. Nothing here is a linguist's judgement: the engine's
flags are rules and the labels are agreements of language models.
"""
from __future__ import annotations

from pathlib import Path
from typing import Dict, List, Optional, Set, Tuple

import vp_common as vc
import vp_coverage as vcov
import vp_properties as vp

C = vp.COL
ALIASES = Path(__file__).resolve().parents[2] / "app/src/main/assets/ime/dict/ne_NP/akshar_ne_aliases_v1.tsv"
VALIDATED = ("high", "valid")
SUGGESTED = ("COMMON", "INFLECTED", "PROPER_NOUN")
GATES = ("validated", "validated_spelling_not_flagged", "production", "suggestion", "suggestion_common_only") + tuple(
    name for name in vcov.POLICIES if name != "suggestion") + vcov.CLEARED_EVIDENCE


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


def policies_of(production: List[str], col: Dict[str, int]) -> Set[str]:
    """The suggestion policies (``vp_coverage.POLICIES``, and the two by cleared evidence) that offer a row."""
    offered = {name for name, yes in vcov.offered_by(production, col).items() if yes}
    by_cleared = vcov.offered_by(production, col, "tier_cleared")
    for name in ("suggestion", "suggestion_strict"):
        if by_cleared.get(name):
            offered.add(name + "_by_cleared_evidence")
    return offered


STRICT_BAND = "validity_band_strict"


def gates_of(row: List[str], production: Optional[List[str]], col: Dict[str, int], strict: bool = False) -> Set[str]:
    """The gates a row passes. With ``strict`` the validity is the strict reading's: a row it does not
    validate passes none, whatever list of the first reading holds it."""
    passed: Set[str] = set()
    if strict and row[C[STRICT_BAND]] not in VALIDATED:
        return passed
    if row[C["validity_band"]] in VALIDATED:
        passed.add("validated")
        if row[C["spelling"]] in vp.CORRECT_LEVELS:
            passed.add("validated_spelling_not_flagged")
    if production is not None:
        passed.add("production")
        passed |= policies_of(production, col)
        if production[col["tier"]] == "COMMON":
            passed.add("suggestion_common_only")
    return passed


SEEN_FILE = "labelled-negatives-seen.txt"
PARTS = ("all", "not-looked-at")


def seen_words(run: vc.Run) -> Optional[Set[str]]:
    """The labelled wrong words somebody looked at while writing the mechanisms, or None without the file."""
    path = run.base / "inputs" / SEEN_FILE
    if not path.exists():
        return None
    return {r[0] for r in vc.rows(path) if r and r[0] and not r[0].startswith("#")}


class Routes:
    """How the labelled wrong words fall: by label and part, the routes of those in the production list."""

    def __init__(self, seen: Optional[Set[str]]) -> None:
        self.seen = seen
        self.table: Dict[str, Dict[str, object]] = {}

    def add(self, row: List[str], production: Optional[List[str]], col: Dict[str, int]) -> None:
        label = row[C["label"]]
        parts = ["all"]
        if self.seen is not None and row[0] not in self.seen:
            parts.append("not-looked-at")
        for part in parts:
            t = self.table.setdefault(label + " / " + part, {
                "candidates": 0, "in_the_larger_production_list": 0, "in_the_cleared_production_list": 0,
                "offered_as_a_suggestion": 0, "offered_by_policy": {}, "by_route": {},
                "kept_out_by_spelling_level": {}})
            t["candidates"] += 1                                             # type: ignore[operator]
            level = row[C["spelling"]]
            if production is None:
                kept = t["kept_out_by_spelling_level"]
                key = row[C["validity_band"]] + " / " + level
                kept[key] = kept.get(key, 0) + 1                             # type: ignore[union-attr]
                continue
            t["in_the_larger_production_list"] += 1                          # type: ignore[operator]
            if production[col["distribution"]] == vp.D_ELIGIBLE:
                t["in_the_cleared_production_list"] += 1                     # type: ignore[operator]
            if production[col["tier"]] in SUGGESTED:
                t["offered_as_a_suggestion"] += 1                            # type: ignore[operator]
            by_policy = t["offered_by_policy"]
            for policy in policies_of(production, col):
                by_policy[policy] = by_policy.get(policy, 0) + 1             # type: ignore[union-attr]
            route = t["by_route"]
            key = row[C["validity_basis"]] + " / " + level + " / " + production[col["tier"]]
            route[key] = route.get(key, 0) + 1                               # type: ignore[union-attr]

    def result(self) -> Dict[str, object]:
        out: Dict[str, object] = {}
        for name in sorted(self.table):
            t = dict(self.table[name])
            t["by_route"] = dict(sorted(t["by_route"].items()))              # type: ignore[union-attr]
            t["offered_by_policy"] = dict(sorted(t["offered_by_policy"].items()))  # type: ignore[union-attr]
            t["kept_out_by_spelling_level"] = dict(sorted(t["kept_out_by_spelling_level"].items()))  # type: ignore
            out[name] = t
        out["parts"] = "all, and not-looked-at: the labelled words outside the file " + SEEN_FILE + (
            "" if self.seen is not None else " (file not found: that part is NOT_MEASURED)")
        return out


def run_stage(run: vc.Run) -> Dict[str, object]:
    global C
    # by the header of the file, so that the table of an earlier run with other columns can be measured too
    C = {name: i for i, name in enumerate(next(vc.rows(run.out / "research.tsv.gz")))}
    aliases = alias_inputs()
    routes = Routes(seen_words(run))
    prod_path = run.out / "production-cleared.tsv.gz"
    header = next(vc.rows(prod_path))
    prod_col = {name: i for i, name in enumerate(header)}
    production = vc.Side(prod_path, skip_header=True)
    gates = [g for g in GATES if "tier_cleared" in prod_col or not g.endswith("_by_cleared_evidence")]
    counts: Dict[str, Dict[str, int]] = {}
    counts_s: Dict[str, Dict[str, int]] = {}
    with_strict = STRICT_BAND in C
    bands_s: Dict[str, Dict[str, int]] = {}
    docs_behind: Dict[str, Dict[str, int]] = {}
    bands: Dict[str, Dict[str, int]] = {}
    seen_alias: Dict[str, int] = {}
    for row in vc.rows(run.out / "research.tsv.gz", skip_header=True):
        prod = production.get(row[0])
        kind = aliases.get(row[0])
        names = sets_of(row, kind)
        if not names:
            continue
        if row[C["label"]] in ("misspelling", "invalid"):
            routes.add(row, prod, prod_col)
        if kind is not None:
            seen_alias[kind] = seen_alias.get(kind, 0) + 1
        passed = gates_of(row, prod, prod_col)
        for name in names:
            c = counts.setdefault(name, {"n": 0})
            c["n"] += 1
            for g in passed:
                c[g] = c.get(g, 0) + 1
            b = bands.setdefault(name, {})
            b[row[C["validity_band"]]] = b.get(row[C["validity_band"]], 0) + 1
        if with_strict:
            passed_s = gates_of(row, prod, prod_col, True)
            for name in names:
                c = counts_s.setdefault(name, {"n": 0})
                c["n"] += 1
                for g in passed_s:
                    c[g] = c.get(g, 0) + 1
                b = bands_s.setdefault(name, {})
                b[row[C[STRICT_BAND]]] = b.get(row[C[STRICT_BAND]], 0) + 1
                if prod is not None and name.startswith("labelled-"):
                    # the labelled words in the production list: their route and the curated documents behind it
                    key = row[C["validity_basis"]] + " / curated documents " + vp.docs_bucket(int(row[C["curated_docs"]]))
                    d = docs_behind.setdefault(name, {})
                    d[key] = d.get(key, 0) + 1
    sets: Dict[str, object] = {}
    for name in sorted(counts):
        c = counts[name]
        sets[name] = {
            "candidates": c["n"],
            "by_validity_band": dict(sorted(bands[name].items())),
            "passed": {g: _rate(c.get(g, 0), c["n"]) for g in gates},
        }
    listed: Dict[str, int] = {}
    for kind in aliases.values():
        listed[kind] = listed.get(kind, 0) + 1

    def pooled(names: Tuple[str, ...], gate: str) -> Tuple[int, int]:
        return (sum(counts.get(n, {}).get(gate, 0) for n in names), sum(counts.get(n, {}).get("n", 0) for n in names))

    negative_sets = tuple(n for n in sorted(counts) if n != "labelled-valid")
    summary: Dict[str, object] = {}
    for gate in gates:
        fp, n_neg = pooled(negative_sets, gate)
        tp, n_pos = pooled(("labelled-valid",), gate)
        summary[gate] = {
            "recall_on_labelled_valid": _rate(tp, n_pos),
            "negatives_let_through": _rate(fp, n_neg),
            "negatives_kept_out": _rate(n_neg - fp, n_neg),
            "precision_on_this_mix": _rate(tp, tp + fp),
        }
    props = run.read_stats("properties")
    sets_s: Dict[str, object] = {}
    for name in sorted(counts_s):
        c = counts_s[name]
        sets_s[name] = {
            "candidates": c["n"],
            "by_validity_band_strict": dict(sorted(bands_s[name].items())),
            "passed": {g: _rate(c.get(g, 0), c["n"]) for g in gates},
        }
    stats = {
        "sets": sets,
        "strict_reading": {
            "what": "the same gates when a row counts only if its validity_band_strict is high or valid",
            "sets": sets_s,
            "labelled_words_in_the_production_list_by_route_and_curated_documents": {
                name: dict(sorted(d.items())) for name, d in sorted(docs_behind.items())},
        } if with_strict else "NOT_MEASURED: the table has no strict reading",
        "labelled_wrong_words_by_route": routes.result(),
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
