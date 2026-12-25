"""Stage ``ocr``: what the words of scanned text look like, and which of them sit one misread
letter away from a far more frequent word.

A source listed under ``ocr_sources`` in ``sources_policy.json`` was read from page images by a
program. A word that only such sources show has no evidence for its spelling. This stage does not
call such a word wrong and removes nothing; it measures, and it writes ``ocr.tsv``:

* for every word attested by OCR sources only (and not supported by the engine or a list): its
  twin, if a supported word one slip away is at least RATIO times as frequent;
* the edit that turns the word into its twin, and whether that edit is in the confusion table.

The confusion table is derived from the data: an edit (one letter for another, a letter lost, a
letter added) enters it when it is at least ``MIN_PAIRS`` times among the OCR-only words with a
twin and its share there is at least ``ENRICHMENT`` times its share among the suspected words of
other sources (stage ``neighbours``). Nothing in it is written by hand.
"""
from __future__ import annotations

from typing import Dict, Iterator, List, Optional, Tuple

import vp_common as vc
import vp_morph as vm
import vp_neighbours as vnb
import vp_properties as vp
import vp_variants as vv

COLUMNS = ("word", "twin", "twin_count", "count", "edit", "in_confusion_table")
MIN_PAIRS = 5
ENRICHMENT = 3.0


def edit_of(word: str, twin: str) -> str:
    """'x>y' one letter for another, 'x>' a letter too many in the word, '>y' a letter missing, else 'other'."""
    if len(word) == len(twin):
        diff = [i for i in range(len(word)) if word[i] != twin[i]]
        return f"{word[diff[0]]}>{twin[diff[0]]}" if len(diff) == 1 else "other"
    if len(word) == len(twin) + 1:
        for i in range(len(word)):
            if word[:i] + word[i + 1:] == twin:
                return word[i] + ">"
    if len(word) + 1 == len(twin):
        for i in range(len(twin)):
            if twin[:i] + twin[i + 1:] == word:
                return ">" + twin[i]
    return "other"


def confusion_table(ocr: Dict[str, int], other: Dict[str, int]) -> Dict[str, Dict[str, object]]:
    n_ocr = sum(ocr.values())
    n_other = sum(other.values())
    table: Dict[str, Dict[str, object]] = {}
    for edit, k in ocr.items():
        if edit == "other" or k < MIN_PAIRS or not n_ocr:
            continue
        share = k / n_ocr
        base = (other.get(edit, 0) + 0.5) / (n_other + 0.5)
        if share >= ENRICHMENT * base:
            table[edit] = {"ocr_pairs": k, "share_ocr": round(share, 5), "other_pairs": other.get(edit, 0),
                           "share_other": round(other.get(edit, 0) / n_other, 5) if n_other else 0.0}
    return table


def run_stage(run: vc.Run) -> Dict[str, object]:
    morph = vc.rows(run.work / "morph.tsv")
    rules = vc.Side(run.work / "rules.tsv")
    nbs = vc.Side(run.work / "neighbours.tsv")
    info: Dict[str, Tuple[int, int, str]] = {}    # OCR-only word -> (count, docs, class)
    by_class: Dict[str, int] = {}
    by_docs: Dict[str, int] = {}
    other_edits: Dict[str, int] = {}
    with_ocr = 0
    for a in vc.rows(run.work / "attest.tsv"):
        m = next(morph)
        ru = rules.get(a[0])
        nb = nbs.get(a[0])
        n_ocr = int(a[25])
        if not n_ocr:
            if nb is not None and nb[4] == "one-edit":
                e = edit_of(a[0], nb[1])
                other_edits[e] = other_edits.get(e, 0) + 1
            continue
        with_ocr += 1
        if int(a[26]):
            continue
        flag = vm.spelling_flag(m[2])
        if flag in ("MISSPELT", "JOINED"):
            cls = "engine-names-a-mistake"
        elif vv.is_supported(m[3], m[2], m[4] == "1", int(a[11])):
            cls = "regular-form-of-a-known-root"
        elif vp.rule_violations(ru):
            cls = "breaks-a-spelling-rule"
        else:
            cls = "open"
        info[a[0]] = (int(a[5]), int(a[7]), cls)
        by_class[cls] = by_class.get(cls, 0) + 1
        d = "1 document" if int(a[7]) <= 1 else "2 and more documents"
        by_docs[d] = by_docs.get(d, 0) + 1

    def candidates() -> Iterator[Tuple[str, int]]:
        for word in sorted(info):
            if info[word][2] in ("open", "breaks-a-spelling-rule"):
                yield word, info[word][0]

    found: List[Tuple[str, str, int, int, str]] = []
    ocr_edits: Dict[str, int] = {}
    for word, twin, twin_count, count, via in vnb.twins(candidates(), run.work / "neighbours.supported-keys.tsv", run.tmp):
        e = edit_of(word, twin) if via == "one-edit" else "other"
        found.append((word, twin, twin_count, count, e))
        ocr_edits[e] = ocr_edits.get(e, 0) + 1
    table = confusion_table(ocr_edits, other_edits)
    in_table = 0
    twin_by_docs: Dict[str, int] = {}
    with vc.Writer(run.work / "ocr.tsv") as out:
        for word, twin, twin_count, count, e in found:
            hit = 1 if e in table else 0
            in_table += hit
            out.row((word, twin, twin_count, count, e, hit))
            d = "1 document" if info[word][1] <= 1 else "2 and more documents"
            twin_by_docs[d] = twin_by_docs.get(d, 0) + 1
    with vc.Writer(run.work / "ocr-confusions.tsv") as out:
        out.row(("edit", "ocr_pairs", "share_ocr", "other_pairs", "share_other"))
        for e, t in sorted(table.items(), key=lambda kv: (-int(kv[1]["ocr_pairs"]), kv[0])):  # type: ignore[call-overload]
            out.row((e, t["ocr_pairs"], t["share_ocr"], t["other_pairs"], t["share_other"]))
    top = sorted(table.items(), key=lambda kv: (-int(kv[1]["ocr_pairs"]), kv[0]))[:40]  # type: ignore[call-overload]
    stats: Dict[str, object] = {
        "words_with_an_ocr_source": with_ocr,
        "words_attested_by_ocr_sources_only": len(info),
        "ocr_only_by_documents": dict(sorted(by_docs.items())),
        "ocr_only_by_rule_check": dict(sorted(by_class.items())),
        "ocr_only_with_a_far_more_frequent_twin": len(found),
        "ocr_only_with_a_twin_by_documents": dict(sorted(twin_by_docs.items())),
        "ocr_only_twin_edits_in_the_confusion_table": in_table,
        "confusion_table_size": len(table),
        "confusion_table_top": {e: t for e, t in top},
        "twin_pairs_of_other_sources_used_as_the_baseline": sum(other_edits.values()),
        "parameters": {"ratio": vnb.RATIO, "min_pairs": MIN_PAIRS, "enrichment": ENRICHMENT},
        "note": "a twin is a supported word one slip away and at least ratio-fold as frequent; it is a suspicion, "
                "not a verdict. The rule checks cannot see a misread letter that yields another plausible string.",
    }
    run.write_stats("ocr", stats)
    return stats
