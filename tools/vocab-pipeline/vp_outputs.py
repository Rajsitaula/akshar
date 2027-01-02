#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Stage 11: the delivered files, cut from ``research.tsv.gz`` by rules written here.

    validated            validity band ``valid`` or ``high`` (property 1 only; the spelling column
                         is beside it, so a suspected spelling is visible, not hidden)
    high-confidence      band ``high`` and a spelling nothing speaks against
    common-everyday      high-confidence words that the tier rule calls COMMON: in two independent
                         text origins at the common rate, by the larger of the pooled and the
                         register-balanced rate, or a starter word of the engine
    rare-literary        validated with an acceptable spelling, and rare or mostly literary
    proper-nouns         every word whose category is a name, with the kind its source gives
    unverified           not enough evidence either way, and words marked as another language
    production-cleared   validated, acceptable spelling, eligible for distribution; the column
                         ``distribution`` separates the cleared list (``eligible``) from the larger one
                         that also counts words only sources with unresolved bulk terms attest
    aliases              a misspelling, a secondary variant or a far weaker spelling of a cluster, and
                         the validated spelling a rule or the cluster's widest member points to; the
                         fourth column says what the input is, and only ``mistake`` is a correction
    ambiguous-queue      the undecided cases, the most frequent first

Two readings, each a file a build reads for one purpose (owner decision of 2026-12-25: "Use the
broader validated vocabulary for recognition and stricter evidence requirements for suggestions and
corrections."):

    reading-recognition  the broader reading: every eligible word whose ``recognition`` is ``yes``
                         or ``candidate``, a row of the production list or not, with its orthography
                         and, for an accepted alternative, its standard form
    reading-suggestion   the strict reading: the rows of the production list whose ``suggestion`` is
                         ``yes``, ``secondary`` or ``doubted``, with every column of that list
    reading-corrections  the strict reading of the alias table: the rows whose preferred form the
                         strict reading validates with a firm spelling, and what a build may do with
                         each (``apply``: ``auto``, ``explicit`` or ``offer``)

The production list carries the evidence the ranking work needs: the count and the document count
of every register of ``vp_common.DETAIL_REGISTERS`` (all sources and cleared sources), the pooled
and the register-balanced rate, and four tiers per word: by the evidence of all sources or of
cleared sources only, each with a doubted spelling left as it is or held back (``vp_tiers``).

A word a rule names as a mistake (band ``not-vocabulary``) is in ``research.tsv.gz`` and, when the
right spelling is validated, in ``aliases.tsv``. Nothing is deleted.

Roots and forms. The production list marks each word ``root`` or ``observed-form``. Whether a
form must be stored is measured, not assumed: the engine is run once more with the production
roots as its only known words, and a form is marked as recognised at run time only when that
run reads it as a standard form of one of those roots.
"""

from __future__ import annotations

import heapq
import sys
from pathlib import Path
from typing import Dict, List, Optional, Sequence, Tuple

import vp_common as vc
import vp_morph as vm
import vp_properties as vp
import vp_registry as vr
import vp_tiers as vt

_DICT_PIPELINE = Path(__file__).resolve().parents[1] / "dict-pipeline"
if str(_DICT_PIPELINE) not in sys.path:
    sys.path.insert(0, str(_DICT_PIPELINE))

import orthography_repairs as repairs  # noqa: E402

C = vp.COL

# Parameters of the cuts. Each is reported in the manifest; none is fitted on held-out data.
RARE_MAX_WEIGHT = 150          # w_all on the 1..1000 scale
LITERARY_SHARE = 0.5
KEEP_FORM_MIN_WEIGHT = 400     # a form at or above this w_cleared keeps its own entry and weight
QUEUE_CAP = 20000
STORAGE_LEVELS = (300, 400, 500, 600)

# The strict reading of the validity, written last in every list so that the columns of run r3c
# keep their places. The rows of every list are those of the first reading.
STRICT_PAIR = ("validity_band_strict", "validity_basis_strict")
ALTERNATIVE = "spelling_alternative"
ADDED = STRICT_PAIR + (ALTERNATIVE,)
# In the production list: why a row that the strict reading validates still leans on one it does not.
STRICT_NOTE = "strict_note"
NOTE_NONE = "-"
NOTE_NOT_VALIDATED = "not-in-strict"
NOTE_ROOT = "root-not-in-strict"
# Run r3e: the readings of the strict validity side by side, the revised spelling step and the
# eligibilities, after every column the production list had before. With validity (validity_band,
# validity_band_strict) and distribution these are the properties a build reads from one row.
PROPERTY_COLUMNS = ("strict_steps", "spelling_strict", "standard_form", "orthography", "recognition", "suggestion",
                    "correction")

BAND_COLUMNS = (
    "word", "validity", "validity_band", "validity_basis", "spelling", "kind", "stem", "rule", "category", "w_all",
    "w_cleared", "pm_pooled_all", "pm_balanced_all", "freq_confidence", "n_sources", "n_groups", "count_all",
    "distribution", "tier", "flags",
) + ADDED
# rare-literary.tsv.gz: its own column ``why`` stays where run r3c had it, before the added columns.
RARE_COLUMNS = BAND_COLUMNS[:-len(ADDED)] + ("why",) + ADDED
PROPER_COLUMNS = (
    "word", "name_kinds", "validity", "validity_band", "spelling", "n_sources", "n_groups", "count_all", "w_all",
    "w_cleared", "distribution", "tier",
) + ADDED
UNVERIFIED_COLUMNS = (
    "word", "validity", "validity_band", "validity_basis", "spelling", "spelling_evidence", "category", "language",
    "morph_status", "stem", "n_sources", "n_groups", "count_all", "docs", "w_all", "distribution",
) + ADDED
PRODUCTION_COLUMNS = (
    "word", "kind", "stored", "stem", "rule", "w_cleared", "w_all",
    "tier", "flags", "tier_rule", "tier_strict", "flags_strict",
    "tier_cleared", "flags_cleared", "tier_rule_cleared", "tier_cleared_strict", "flags_cleared_strict",
    "validity", "validity_band", "validity_basis", "spelling", "category", "starter", "distribution",
    "n_sources", "n_groups", "sole_source",
    "count_all", "count_cleared", "docs", "text_groups", "text_groups_cleared", "freq_confidence",
    "pm_pooled_all", "pm_balanced_all", "pm_pooled_cleared", "pm_balanced_cleared",
    "detail_counts_all", "detail_counts_cleared", "detail_docs_all", "detail_docs_cleared",
) + STRICT_PAIR + ("curated_docs", "curated_docs_strict", STRICT_NOTE, ALTERNATIVE) + PROPERTY_COLUMNS
# recognition-added.tsv.gz: the words a build may recognise that are no row of the production list.
RECOGNITION_COLUMNS = (
    "word", "stem", "rule", "w_cleared", "w_all", "validity_band", "validity_basis", "spelling", "category",
    "distribution", "n_sources", "n_groups", "count_all", "count_cleared", "docs",
) + STRICT_PAIR + PROPERTY_COLUMNS
# The two readings as files (run r3f). Recognition is the broader reading, suggestion and correction the strict one.
READING_RECOGNITION = "reading-recognition.tsv.gz"
READING_SUGGESTION = "reading-suggestion.tsv.gz"
READING_CORRECTIONS = "reading-corrections.tsv"
PRODUCTION_ROW = "production_row"
READING_RECOGNITION_COLUMNS = (
    "word", "recognition", "orthography", "standard_form", "distribution", PRODUCTION_ROW, "validity_band",
    "validity_band_strict", "spelling", "spelling_strict", "category", "kind", "stem", "w_cleared", "w_all",
)
SUGGESTED = (vp.E_YES, vp.E_SECONDARY, vp.E_DOUBTED)
CORRECTION_COLUMNS = ("input", "preferred", "kind", "source_class", "apply")
APPLY_AUTO, APPLY_EXPLICIT, APPLY_OFFER = "auto", "explicit", "offer"
QUEUE_COLUMNS = (
    "rank", "word", "reason", "question", "candidate", "count_all", "n_groups", "validity", "validity_band",
    "spelling", "w_all", "evidence",
)

LIT = vc.DETAIL_REGISTERS.index("literary")


def pick(row: Sequence[str], columns: Sequence[str]) -> List[str]:
    return [row[C[c]] for c in columns]


def literary_share(row: Sequence[str]) -> float:
    counts = [int(x) for x in row[C["detail_counts_all"]].split(",")]
    total = sum(counts)
    return counts[LIT] / total if total else 0.0


ALIAS_HEADER = "# akshar-aliases-v1"
ALIAS_COLUMNS = ("input", "preferred", "kind", "source_class")
ALIAS_COLUMNS_LINE = ("# columns: " + ", ".join(ALIAS_COLUMNS) + ". Only a row whose source_class is mistake is a "
                      "correction; every other row says which spelling of a cluster is the most used one")


def write_aliases(path: Path, rows: Sequence[Tuple[str, str, str, str]]) -> int:
    """The alias table with the class of its input as a fourth column.

    The first three columns and the first line are those of the three-column table of
    ``orthography_repairs.write_alias_table``; the second line is a comment that names the columns.
    The class is the value of ``spelling_alternative`` of the input: ``mistake`` when a rule or the
    engine names the mistake, else ``candidate``, ``weaker``, ``accepted``, ``open`` or ``-``.
    """
    seen = set()
    with open(path, "w", encoding="utf-8", newline="\n") as f:
        f.write(ALIAS_HEADER + "\n" + ALIAS_COLUMNS_LINE + "\n")
        for source, preferred, kind, source_class in sorted(rows):
            if kind not in repairs.ALIAS_KINDS:
                raise ValueError("unknown alias kind: " + kind)
            if source in seen:
                raise ValueError("two preferred forms for one alias input: " + source)
            seen.add(source)
            f.write(f"{source}\t{preferred}\t{kind}\t{source_class}\n")
    return len(seen)


def alias_kind(source: str, target: str, level: str) -> str:
    if repairs.strip_joiners(source) == repairs.strip_joiners(target):
        return "eyelash" if repairs.with_eyelash(source) == target else "joiner"
    if repairs.has_wrong_conjunct_order(source) and repairs.with_conjunct_order_fixed(source) == target:
        return "conjunct-order"
    # only a confirmed mistake is called a misspelling; a suspected spelling is a variant until someone decides
    return "misspelling" if level in (vp.S_MISSPELLING, vp.S_JOINED) else "variant"


ALIAS_ORTHOGRAPHY = (vp.O_MISTAKE, vp.O_ALTERNATIVE, vp.O_COLLOQUIAL, vp.O_CANDIDATE)
CLASS_COLLOQUIAL = "colloquial"


def alias_of(row: Sequence[str]) -> Optional[Tuple[str, str, str]]:
    """(standard form, revised level, source class) when the word is the input of an alias row, else None.

    The revised spelling step decides (``spelling_strict``, ``standard_form``, ``orthography``)."""
    target, kind, level = row[C["standard_form"]], row[C["orthography"]], row[C["spelling_strict"]]
    if target == "-" or kind not in ALIAS_ORTHOGRAPHY:
        return None
    if kind == vp.O_MISTAKE:
        return target, level, vp.ALT_MISTAKE
    if kind == vp.O_ALTERNATIVE:
        return target, level, vp.ALT_ACCEPTED
    if kind == vp.O_COLLOQUIAL:
        return target, level, CLASS_COLLOQUIAL
    weaker = level == vp.S_WEAKER and vp.alternative(level, row[C["variant_kinds"]]) == vp.ALT_WEAKER
    return target, level, vp.ALT_WEAKER if weaker else vp.ALT_CANDIDATE


def apply_of(source_class: str) -> str:
    """What a build may do with a row of the alias table, by the class of its input.

    ``auto``: a confirmed mistake, may be corrected unasked. ``explicit``: an accepted alternative or
    a colloquial form, recognised as typed; only an explicit grammar or spelling check names the
    standard form. ``offer``: a candidate, the other spelling may be shown beside it, never applied."""
    if source_class == vp.ALT_MISTAKE:
        return APPLY_AUTO
    if source_class in (vp.ALT_ACCEPTED, CLASS_COLLOQUIAL):
        return APPLY_EXPLICIT
    return APPLY_OFFER


def write_corrections(path: Path, rows: Sequence[Tuple[str, str, str, str]], strict_targets: set) -> Dict[str, object]:
    """``reading-corrections.tsv``: the alias rows whose preferred form is a target in the strict reading."""
    by_apply: Dict[str, int] = {}
    left_out: Dict[str, int] = {}
    with vc.Writer(path) as out:
        out.row(CORRECTION_COLUMNS)
        for source, preferred, kind, source_class in sorted(rows):
            apply = apply_of(source_class)
            if preferred not in strict_targets:
                left_out[apply] = left_out.get(apply, 0) + 1
                continue
            out.row((source, preferred, kind, source_class, apply))
            by_apply[apply] = by_apply.get(apply, 0) + 1
    return {
        "file": READING_CORRECTIONS, "rows": sum(by_apply.values()), "by_apply": dict(sorted(by_apply.items())),
        "alias_rows_left_out_because_the_strict_reading_does_not_make_the_preferred_form_a_target":
            dict(sorted(left_out.items())),
        "what": "the rows of aliases.tsv whose preferred form has correction = target (the strict reading validates "
                "it and its revised spelling level is firm). apply auto: a confirmed mistake, the only rows a "
                "keyboard may apply unasked. explicit: an accepted alternative or a colloquial form, recognised as "
                "typed, never replaced; an explicit check may name the standard form. offer: a candidate, never "
                "applied",
    }


class Queue:
    """Keeps the ``cap`` most frequent rows offered to it."""

    def __init__(self, cap: int) -> None:
        self.cap = cap
        self.heap: List[Tuple[int, str, Tuple[str, ...]]] = []
        self.offered: Dict[str, int] = {}

    def offer(self, count: int, word: str, row: Tuple[str, ...]) -> None:
        self.offered[row[1]] = self.offered.get(row[1], 0) + 1
        item = (count, word, row)
        if len(self.heap) < self.cap:
            heapq.heappush(self.heap, item)
        elif item > self.heap[0]:
            heapq.heapreplace(self.heap, item)

    def ranked(self) -> List[Tuple[int, str, Tuple[str, ...]]]:
        return sorted(self.heap, key=lambda x: (-x[0], x[1]))


def queue_row(row: Sequence[str]) -> Optional[Tuple[str, ...]]:
    """(word, reason, question, candidate, evidence) when the word is worth a review, else None."""
    word, band, level = row[0], row[C["validity_band"]], row[C["spelling"]]
    evidence = row[C["spelling_evidence"]]
    if level == vp.S_SUSPECT and band in vp.VALIDATED_BANDS:
        if row[C["spelling_target"]] != "-":
            cand = row[C["spelling_target"]]
        elif row[C["twin"]] != "-":
            cand = row[C["twin"]]
        else:
            cand = row[C["cluster_anchor"]]
        return (word, "suspected-spelling", "a word of its own, or a misspelling of the candidate?", cand, evidence)
    if level == vp.S_WEAKER:
        return (word, "weaker-variant", "an accepted variant of the candidate, a word of its own, or a misspelling?",
                row[C["spelling_target"]], evidence)
    if level == vp.S_SUSPECT and row[C["n_ocr_sources"]] != "0" and row[C["n_groups_without_ocr"]] == "0" \
            and row[C["twin"]] != "-":
        return (word, "scanned-text-confusion", "a reading error of the candidate, or a word of its own?",
                row[C["twin"]], evidence)
    if level == vp.S_CONTESTED and band in vp.VALIDATED_BANDS:
        return (word, "contested-spelling", "a misspelling that lists repeat, a word of its own, or the standard "
                "spelling beside a more common one?", row[C["cluster_anchor"]], evidence)
    if level == vp.S_UNDECIDED and band in vp.VALIDATED_BANDS:
        return (word, "undecided-variant", "which spelling is preferred, or are both accepted, or are they two words?",
                row[C["cluster_anchor"]], evidence)
    if level == vp.S_MISSPELLING and row[C["spelling_target"]] == "-" and band == vp.BAND_NOT_VOCABULARY:
        return (word, "mistake-without-a-target", "what is the standard spelling?", "-", evidence)
    if band == vp.BAND_OTHER_LANGUAGE and row[C["language"]] in ("hi", "mai", "sa") and row[C["listed"]] == "0":
        return (word, "other-language", "is this also a Nepali word?", row[C["language"]], row[C["validity_basis"]])
    if band == vp.BAND_UNVERIFIED and row[C["validity_basis"]] == "no-positive-evidence-yet" and level in vp.FIRM_LEVELS:
        return (word, "unverified-frequent", "is this a Nepali word?", "-",
                f"{row[C['n_groups']]} origin groups, {row[C['docs']]} documents")
    return None


def _write_roots(path: Path, words: Sequence[str]) -> None:
    with vc.Writer(path) as out:
        out.write("# akshar-dict-v1 locale=ne-NP\n")
        for w in words:
            out.row((w, 100, 0))


def run_stage(run: vc.Run, jar: Optional[str] = None, java: Optional[str] = None) -> Dict[str, object]:
    research = run.out / "research.tsv.gz"
    sources = vr.read(run.work / "registry.tsv")
    counts: Dict[str, int] = {}
    alias_candidates: Dict[str, Tuple[str, str]] = {}
    alias_alternatives: Dict[str, str] = {}     # alias input -> its value of the column spelling_alternative
    queue = Queue(QUEUE_CAP)
    names_by_kind: Dict[str, int] = {}
    rare_why: Dict[str, int] = {}

    strict_counts: Dict[str, int] = {}

    def bump(name: str, strict: bool = False) -> None:
        counts[name] = counts.get(name, 0) + 1
        if strict:
            strict_counts[name] = strict_counts.get(name, 0) + 1

    writers = {
        "validated": (vc.Writer(run.out / "validated.tsv.gz"), BAND_COLUMNS),
        "high-confidence": (vc.Writer(run.out / "high-confidence.tsv.gz"), BAND_COLUMNS),
        "common-everyday": (vc.Writer(run.out / "common-everyday.tsv.gz"), BAND_COLUMNS),
        "rare-literary": (vc.Writer(run.out / "rare-literary.tsv.gz"), RARE_COLUMNS),
        "proper-nouns": (vc.Writer(run.out / "proper-nouns.tsv.gz"), PROPER_COLUMNS),
        "unverified": (vc.Writer(run.out / "unverified.tsv.gz"), UNVERIFIED_COLUMNS),
    }
    for w, cols in writers.values():
        w.row(cols)
    candidates = vc.Writer(run.work / "production.candidates.tsv")
    added = vc.Writer(run.out / "recognition-added.tsv.gz")
    added_by: Dict[str, int] = {}
    added.row(RECOGNITION_COLUMNS)
    recognised = vc.Writer(run.out / READING_RECOGNITION)
    recognised.row(READING_RECOGNITION_COLUMNS)
    recognised_by: Dict[str, Dict[str, int]] = {k: {} for k in (
        "recognition", "orthography", "production_row", "list", "with_a_standard_form_by_orthography")}
    production_rows_not_recognised = 0
    strict_targets: set = set()      # words a correction may name in the strict reading
    for row in vc.rows(research, skip_header=True):
        band, level = row[C["validity_band"]], row[C["spelling"]]
        band_s = row[C["validity_band_strict"]]
        validated = band in vp.VALIDATED_BANDS
        in_strict = band_s in vp.VALIDATED_BANDS
        correct = level in vp.CORRECT_LEVELS
        firm = level in vp.FIRM_LEVELS
        category = row[C["category"]]
        if validated:
            writers["validated"][0].row(pick(row, BAND_COLUMNS))
            bump("validated", in_strict)
            if band == vp.BAND_HIGH and (firm or level == vp.S_SECONDARY):
                writers["high-confidence"][0].row(pick(row, BAND_COLUMNS))
                bump("high-confidence", band_s == vp.BAND_HIGH)
                if firm and category not in ("proper-noun", "other-language") and row[C["tier"]] == "COMMON":
                    writers["common-everyday"][0].row(pick(row, BAND_COLUMNS))
                    bump("common-everyday", band_s == vp.BAND_HIGH)
            if correct:
                why = []
                if int(row[C["w_all"]]) < RARE_MAX_WEIGHT or row[C["freq_confidence"]] in ("none", "low"):
                    why.append("rare")
                if literary_share(row) >= LITERARY_SHARE:
                    why.append("literary")
                if why:
                    writers["rare-literary"][0].row([
                        "+".join(why) if c == "why" else row[C[c]] for c in RARE_COLUMNS])
                    bump("rare-literary", in_strict)
                    rare_why["+".join(why)] = rare_why.get("+".join(why), 0) + 1
                if row[C["distribution"]] in vp.ELIGIBLE:
                    candidates.row(row)
                    bump("production-cleared", in_strict)
                else:
                    bump("validated_correct_but_not_eligible", in_strict)
        if row[C["correction"]] == vp.K_TARGET:
            strict_targets.add(row[0])
        if row[C["distribution"]] in vp.ELIGIBLE:
            in_list = validated and correct
            if row[C["recognition"]] != vp.E_NO:
                # the broader reading as one file: the rows of the production list and the words added to them
                vals = {PRODUCTION_ROW: "yes" if in_list else "no"}
                recognised.row([vals.get(c) or row[C[c]] for c in READING_RECOGNITION_COLUMNS])
                for key, value in (("recognition", row[C["recognition"]]), ("orthography", row[C["orthography"]]),
                                   ("production_row", vals[PRODUCTION_ROW])):
                    recognised_by[key][value] = recognised_by[key].get(value, 0) + 1
                for lst in ("larger", "cleared") if row[C["distribution"]] == vp.D_ELIGIBLE else ("larger",):
                    recognised_by["list"][lst] = recognised_by["list"].get(lst, 0) + 1
                if row[C["standard_form"]] != "-":
                    by = recognised_by["with_a_standard_form_by_orthography"]
                    by[row[C["orthography"]]] = by.get(row[C["orthography"]], 0) + 1
            elif in_list:
                production_rows_not_recognised += 1
        if row[C["recognition"]] != vp.E_NO and row[C["distribution"]] in vp.ELIGIBLE \
                and not (validated and correct):
            # recognisable and no row of the production list: an accepted alternative that the first
            # reading called a mistake, or a candidate spelling of a validated word
            added.row(pick(row, RECOGNITION_COLUMNS))
            key = f"recognition {row[C['recognition']]} / {row[C['orthography']]}"
            added_by[key] = added_by.get(key, 0) + 1
        # the lists of the first reading do not depend on the file above: a word the first reading
        # leaves unverified stays in its list when the strict reading recognises it
        if validated:
            pass
        elif band in (vp.BAND_UNVERIFIED, vp.BAND_OTHER_LANGUAGE):
            writers["unverified"][0].row(pick(row, UNVERIFIED_COLUMNS))
            bump("unverified")
        else:
            bump("not-vocabulary")
        if category == "proper-noun":
            writers["proper-nouns"][0].row(pick(row, PROPER_COLUMNS))
            bump("proper-nouns")
            kinds = row[C["name_kinds"]]
            names_by_kind[kinds] = names_by_kind.get(kinds, 0) + 1
        alias = alias_of(row)
        if alias is not None:
            alias_candidates[row[0]] = (alias[0], alias[1])
            alias_alternatives[row[0]] = alias[2]
        q = queue_row(row)
        if q is not None:
            queue.offer(int(row[C["count_all"]]), row[0], (
                q[0], q[1], q[2], q[3], row[C["count_all"]], row[C["n_groups"]], row[C["validity"]], band, level,
                row[C["w_all"]], q[4]))
    for w, _ in writers.values():
        w.close()
    candidates.close()
    added.close()
    recognised.close()

    # Aliases: the target must itself be a validated word with an acceptable spelling.
    targets = {t for t, _ in alias_candidates.values()}
    good = set()
    for row in vc.rows(run.out / "validated.tsv.gz", skip_header=True):
        if row[0] in targets and row[4] in vp.CORRECT_LEVELS and row[0] not in alias_candidates:
            good.add(row[0])
    alias_rows: List[Tuple[str, str, str, str]] = []
    alias_by_kind: Dict[str, int] = {}
    alias_by_alternative: Dict[str, int] = {}
    alias_by_class: Dict[str, int] = {}
    dropped = 0
    for source in sorted(alias_candidates):
        target, level = alias_candidates[source]
        seen = {source}
        while target in alias_candidates and target not in seen:   # a secondary variant of a secondary variant
            seen.add(target)
            target = alias_candidates[target][0]
        if target not in good:
            dropped += 1
            continue
        kind = alias_kind(source, target, level)
        alias_rows.append((source, target, kind, alias_alternatives[source]))
        alias_by_kind[kind] = alias_by_kind.get(kind, 0) + 1
        alias_by_class[alias_alternatives[source]] = alias_by_class.get(alias_alternatives[source], 0) + 1
        key = f"{kind} / {level} / {alias_alternatives[source]}"
        alias_by_alternative[key] = alias_by_alternative.get(key, 0) + 1
    part = run.out / "aliases.tsv.part"
    write_aliases(part, alias_rows)
    part.replace(run.out / "aliases.tsv")
    corrections = write_corrections(run.out / READING_CORRECTIONS, alias_rows, strict_targets)
    del targets, good, alias_candidates, strict_targets

    # The review queue.
    with vc.Writer(run.out / "ambiguous-queue.tsv") as out:
        out.row(QUEUE_COLUMNS)
        for rank, (_, _, r) in enumerate(queue.ranked(), 1):
            out.row((rank,) + r)
    queue_reasons: Dict[str, int] = {}
    for _, _, r in queue.heap:
        queue_reasons[r[1]] = queue_reasons.get(r[1], 0) + 1

    storage = _production(run, sources, Path(jar) if jar else vm.default_jar(), Path(java) if java else vm.default_java())

    stats: Dict[str, object] = {
        "rows": {k: counts.get(k, 0) for k in (
            "validated", "high-confidence", "common-everyday", "rare-literary", "proper-nouns", "unverified",
            "production-cleared", "not-vocabulary", "validated_correct_but_not_eligible")},
        "rows_the_strict_reading_would_keep": {k: strict_counts.get(k, 0) for k in (
            "validated", "high-confidence", "common-everyday", "rare-literary", "production-cleared",
            "validated_correct_but_not_eligible")},
        "proper_nouns_by_kind": dict(sorted(names_by_kind.items())),
        "rare_literary_by_reason": dict(sorted(rare_why.items())),
        "aliases": {"rows": len(alias_rows), "by_kind": dict(sorted(alias_by_kind.items())),
                    "columns": list(ALIAS_COLUMNS),
                    "by_source_class": dict(sorted(alias_by_class.items())),
                    "corrections": alias_by_class.get(vp.ALT_MISTAKE, 0),
                    "by_kind_spelling_level_and_spelling_alternative": dict(sorted(alias_by_alternative.items())),
                    "note": "only a row whose source_class is mistake is a correction: a rule or the engine names "
                            "the input as a mistake and the target as its spelling. accepted: a rule or a ruling of "
                            "the owner accepts the input, and the target is its standard form. colloquial: an "
                            "as-spoken form and the form transcribers wrote for it. candidate and weaker: a rarer "
                            "spelling and a far more used one, nothing confirmed. None of these is a correction a "
                            "keyboard applies; they are facts for recognition, for an explicit check and for review",
                    "candidates_dropped_because_the_target_is_not_a_validated_spelling": dropped},
        "queue": {"rows": len(queue.heap), "cap": QUEUE_CAP, "cases_found_by_reason": dict(sorted(queue.offered.items())),
                  "rows_by_reason": dict(sorted(queue_reasons.items()))},
        "production": storage,
        "recognition_added": {
            "file": "recognition-added.tsv.gz",
            "rows": sum(added_by.values()), "by_recognition_and_orthography": dict(sorted(added_by.items())),
            "what": "eligible words whose recognition is yes or candidate and that are no row of the production "
                    "list: the first reading did not validate them or held their spelling level back. No tier is "
                    "assigned to them and nothing offers them; a build that recognises them reads recognition, "
                    "orthography and standard_form",
        },
        "readings": {
            "recognition": {
                "file": READING_RECOGNITION, "rows": sum(recognised_by["recognition"].values()),
                "by_recognition": dict(sorted(recognised_by["recognition"].items())),
                "by_orthography": dict(sorted(recognised_by["orthography"].items())),
                "by_production_row": dict(sorted(recognised_by["production_row"].items())),
                "by_list": dict(sorted(recognised_by["list"].items())),
                "with_a_standard_form_by_orthography": dict(sorted(
                    recognised_by["with_a_standard_form_by_orthography"].items())),
                "production_rows_whose_recognition_is_no": production_rows_not_recognised,
                "what": "the broader reading: every eligible word whose recognition is yes or candidate, that is "
                        "the rows of the production list and the words of recognition-added.tsv.gz in one file. A "
                        "build recognises every row. An accepted alternative or a colloquial form is recognised "
                        "as typed and standard_form names its standard form; a candidate is recognised and never "
                        "preferred. The cleared list is the rows whose distribution is eligible",
            },
            "suggestion": storage.pop("reading_suggestion"),
            "corrections": corrections,
            "purposes": {
                "recognise a typed word": READING_RECOGNITION,
                "suggest, complete or predict a word": READING_SUGGESTION + ": suggestion yes, with the tier "
                                                       "columns; secondary only after its standard form; doubted "
                                                       "is an open spelling that a strict build holds back",
                "correct a word": READING_CORRECTIONS + ": apply auto only",
                "name the standard form in an explicit check": READING_CORRECTIONS + ": apply explicit, and "
                                                               "standard_form in " + READING_RECOGNITION,
            },
        },
        "parameters": {
            "common_everyday": "high-confidence, a firm spelling, not a name, tier COMMON by the evidence of all sources",
            "rare_max_weight": RARE_MAX_WEIGHT, "literary_share": LITERARY_SHARE,
            "keep_form_min_weight": KEEP_FORM_MIN_WEIGHT, "queue_cap": QUEUE_CAP,
        },
        "not_assigned": "regional and archaic words: no source in the registry marks them",
    }
    run.write_stats("outputs", stats)
    return stats


def _production(run: vc.Run, sources: Sequence[vr.Source], jar: Path, java: Path) -> Dict[str, object]:
    """Writes ``production-cleared.tsv.gz`` and measures what storing roots instead of forms saves."""
    work = run.work / "storage"
    work.mkdir(parents=True, exist_ok=True)
    cand = run.work / "production.candidates.tsv"
    roots: List[str] = []
    not_in_strict: set = set()      # rows of the list that the strict reading does not validate
    with vc.Writer(work / "forms.txt") as forms:
        for row in vc.rows(cand):
            if row[C["validity_band_strict"]] not in vp.VALIDATED_BANDS:
                not_in_strict.add(row[0])
            if row[C["kind"]] != vp.K_FORM:
                roots.append(row[0])
            else:
                forms.row((row[0],))
    _write_roots(work / "roots.tsv", roots)
    n_roots = len(roots)
    del roots
    analysed = work / "forms.analysed.tsv"
    engine_ran = True
    try:
        vm.analyse_file(work / "forms.txt", analysed, jar, java, work / "roots.tsv", heap="1300m")
    except (RuntimeError, OSError) as e:
        vc.log(f"outputs: the engine run over the production forms failed: {e}")
        engine_ran = False

    group_names = {s.group_index: s.group for s in sources}
    bulk_of = {s.id: s.bulk for s in sources}
    by_tier: Dict[str, int] = {}
    variants: Dict[str, Dict[str, Dict[str, int]]] = {
        lst: {v: {} for v in vp.TIER_VARIANTS} for lst in ("larger", "cleared")}
    by_stored: Dict[str, int] = {}
    by_dist: Dict[str, int] = {}
    sole_source: Dict[str, int] = {}
    sole_group: Dict[str, int] = {}
    extended = 0
    total = 0
    strict_variants: Dict[str, Dict[str, Dict[str, int]]] = {
        lst: {v: {} for v in vp.TIER_VARIANTS} for lst in ("larger", "cleared")}
    strict_rows = {"larger": 0, "cleared": 0}
    strict_stored: Dict[str, int] = {}
    notes: Dict[str, int] = {}
    leaning = {"recognised_at_run_time_from_a_root_that_is_not_in_strict": 0,
               "inflected_for_an_entry_in_common_use_that_is_not_in_strict": 0}
    bytes_all = bytes_roots = 0
    recognised_at = {t: 0 for t in STORAGE_LEVELS}
    kept_at = {t: 0 for t in STORAGE_LEVELS}
    bytes_kept_at = {t: 0 for t in STORAGE_LEVELS}
    unrecognised = bytes_unrecognised = 0
    engine = vc.rows(analysed) if engine_ran else iter(())
    suggested_by: Dict[str, Dict[str, int]] = {k: {} for k in ("suggestion", "list", "offered_by_suggestion", "strict_note")}
    with vc.Writer(run.out / "production-cleared.tsv.gz") as out, \
            vc.Writer(run.out / READING_SUGGESTION) as suggested:
        out.row(PRODUCTION_COLUMNS)
        suggested.row(PRODUCTION_COLUMNS)
        for row in vc.rows(cand):
            word = row[0]
            size = len(word.encode("utf-8")) + 1
            total += 1
            bytes_all += size
            w_cleared = int(row[C["w_cleared"]])
            if row[C["kind"]] != vp.K_FORM:
                stored = "root" if row[C["kind"]] == vp.K_ROOT else "entry:unanalysed"
                bytes_roots += size
            else:
                e = next(engine, None) if engine_ran else None
                if e is not None and e[0] != word:
                    raise RuntimeError("the engine's answers are not aligned with the production forms")
                recognised = e is not None and e[3] == "form-of-known-root" and vm.spelling_flag(e[2]) == "STANDARD"
                engine_root = e[1] if recognised and e is not None else ""
                if not engine_ran:
                    stored = "form:stored-engine-not-run"
                elif not recognised:
                    stored = "form:stored-not-recognised"
                    unrecognised += 1
                    bytes_unrecognised += size
                else:
                    stored = "form:stored-frequent" if w_cleared >= KEEP_FORM_MIN_WEIGHT else "form:recognised-at-run-time"
                    for t in STORAGE_LEVELS:
                        if w_cleared >= t:
                            kept_at[t] += 1
                            bytes_kept_at[t] += size
                        else:
                            recognised_at[t] += 1
            # What a build that reads the strict band has to know about this row.
            note = NOTE_NONE
            if word in not_in_strict:
                note = NOTE_NOT_VALIDATED
            elif row[C["kind"]] == vp.K_FORM:
                by_root = stored == "form:recognised-at-run-time" and engine_root in not_in_strict
                by_tier_rule = row[C["tier_rule"]] == vt.tiers.FORM_OF_COMMON_RULE and row[C["stem"]] in not_in_strict
                if by_root:
                    leaning["recognised_at_run_time_from_a_root_that_is_not_in_strict"] += 1
                if by_tier_rule:
                    leaning["inflected_for_an_entry_in_common_use_that_is_not_in_strict"] += 1
                if by_root or by_tier_rule:
                    note = NOTE_ROOT
            notes[note] = notes.get(note, 0) + 1
            vals = {"stored": stored, STRICT_NOTE: note}
            cells = [vals.get(c) or row[C[c]] for c in PRODUCTION_COLUMNS]
            out.row(cells)
            tier = row[C["tier"]]
            if row[C["suggestion"]] in SUGGESTED:
                # the strict reading as a file: the same row, when the strict reading lets it be suggested
                suggested.row(cells)
                sug = row[C["suggestion"]]
                suggested_by["suggestion"][sug] = suggested_by["suggestion"].get(sug, 0) + 1
                suggested_by["strict_note"][note] = suggested_by["strict_note"].get(note, 0) + 1
                for lst in ("larger", "cleared") if row[C["distribution"]] == vp.D_ELIGIBLE else ("larger",):
                    suggested_by["list"][lst] = suggested_by["list"].get(lst, 0) + 1
                if tier in vt.OFFERED_NAMES:
                    suggested_by["offered_by_suggestion"][sug] = suggested_by["offered_by_suggestion"].get(sug, 0) + 1
            by_tier[tier] = by_tier.get(tier, 0) + 1
            by_stored[stored] = by_stored.get(stored, 0) + 1
            dist = row[C["distribution"]]
            by_dist[dist] = by_dist.get(dist, 0) + 1
            for lst in ("larger", "cleared") if dist == vp.D_ELIGIBLE else ("larger",):
                for v, (tier_column, _) in vp.TIER_VARIANTS.items():
                    seen = variants[lst][v]
                    seen[row[C[tier_column]]] = seen.get(row[C[tier_column]], 0) + 1
                    if note != NOTE_NOT_VALIDATED:
                        seen = strict_variants[lst][v]
                        seen[row[C[tier_column]]] = seen.get(row[C[tier_column]], 0) + 1
                if note != NOTE_NOT_VALIDATED:
                    strict_rows[lst] += 1
            if note != NOTE_NOT_VALIDATED:
                strict_stored[stored] = strict_stored.get(stored, 0) + 1
            if int(row[C["flags"]]) & 4:
                extended += 1
            if row[C["sole_source"]] != "-":
                sole_source[row[C["sole_source"]]] = sole_source.get(row[C["sole_source"]], 0) + 1
            if row[C["n_groups"]] == "1":
                g = group_names[int(row[C["groups"]])]
                sole_group[g] = sole_group.get(g, 0) + 1

    def share(n: int) -> float:
        return round(n / total, 6) if total else 0.0

    offered = sum(by_tier.get(t, 0) for t in vt.OFFERED_NAMES)
    penalized = by_tier.get("RARE", 0) + by_tier.get("REGIONAL", 0)
    n_forms = total - n_roots
    result: Dict[str, object] = {
        "rows": total, "by_tier": dict(sorted(by_tier.items())), "rows_with_the_extended_bit": extended,
        "by_distribution": dict(sorted(by_dist.items())),
        "by_tier_variant": {
            lst: {v: {"by_tier": dict(sorted(c.items())), "offered": sum(c.get(t, 0) for t in vt.OFFERED_NAMES)}
                  for v, c in per.items()} for lst, per in variants.items()},
        "tier_variants": {
            "all": "evidence of every source; a doubted spelling keeps its tier (columns tier, flags)",
            "all/strict": "the same, a contested or undecided spelling stored as UNVERIFIED (tier_strict, flags_strict)",
            "cleared": "evidence of cleared sources only (tier_cleared, flags_cleared)",
            "cleared/strict": "the same, a doubted spelling stored as UNVERIFIED (tier_cleared_strict, "
                              "flags_cleared_strict)",
            "lists": "larger: every row; cleared: the rows whose distribution is eligible",
        },
        "strict_reading": {
            "rows": strict_rows,
            "by_tier_variant": {
                lst: {v: {"by_tier": dict(sorted(c.items())), "offered": sum(c.get(t, 0) for t in vt.OFFERED_NAMES)}
                      for v, c in per.items()} for lst, per in strict_variants.items()},
            "by_stored": dict(sorted(strict_stored.items())),
            "rows_by_strict_note": dict(sorted(notes.items())),
            "rows_that_lean_on_a_row_outside_it": leaning,
            "strict_note": {
                NOTE_NONE: "the strict reading validates the row and every row it leans on",
                NOTE_NOT_VALIDATED: "the strict reading does not validate the row: a build that reads the strict "
                                    "band leaves it out, or keeps it as recognised only",
                NOTE_ROOT: "the strict reading validates the row, but not the root the engine recognises it from "
                           "on the device, or not the entry in common use that makes it INFLECTED: such a build "
                           "stores the form itself, and its tier without that entry was not computed",
            },
            "note": "the rows, kinds, stored marks and tiers of the list are those of the first reading; these "
                    "counts say what is left when only rows with validity_band_strict high or valid are kept",
        },
        "reading_suggestion": {
            "file": READING_SUGGESTION, "rows": sum(suggested_by["suggestion"].values()),
            "by_suggestion": dict(sorted(suggested_by["suggestion"].items())),
            "by_list": dict(sorted(suggested_by["list"].items())),
            "rows_with_an_offered_tier_by_suggestion": dict(sorted(suggested_by["offered_by_suggestion"].items())),
            "by_strict_note": dict(sorted(suggested_by["strict_note"].items())),
            "what": "the strict reading: the rows of the production list whose suggestion is yes (the strict "
                    "reading validates the word and its revised spelling level is firm), secondary (an accepted "
                    "alternative or a colloquial form: after its standard form, never preferred) or doubted (an "
                    "open spelling). Every column of the production list; the tier columns still decide whether a "
                    "word is offered at all. A row with strict_note root-not-in-strict leans on a row that is "
                    "not in this file",
        },
        "recognition_set": total,
        "suggestion_set_trusted_everywhere": offered,
        "suggestion_set_common_only": by_tier.get("COMMON", 0),
        "suggestion_set_penalized_never_predicted": penalized,
        "recognized_only_never_offered": by_tier.get("UNVERIFIED", 0) + by_tier.get("BOUND_MARKER", 0),
        "roots": n_roots, "observed_forms": n_forms, "by_stored": dict(sorted(by_stored.items())),
        "attested_by_one_source_only": {
            k: {"words": v, "share_of_production_list": share(v), "bulk_distribution": bulk_of.get(k, "?")}
            for k, v in sorted(sole_source.items(), key=lambda kv: (-kv[1], kv[0]))},
        "attested_by_one_origin_group_only": {
            k: {"words": v, "share_of_production_list": share(v)}
            for k, v in sorted(sole_group.items(), key=lambda kv: (-kv[1], kv[0]))},
        "storage": {
            "engine_run": engine_ran,
            "a_full_forms": {"entries": total, "bytes_of_words": bytes_all},
            "b_roots_and_run_time_recognition": {
                "entries": n_roots + unrecognised, "bytes_of_words": bytes_roots + bytes_unrecognised,
                "forms_the_engine_recognises_from_a_stored_root": n_forms - unrecognised,
                "forms_stored_because_the_engine_does_not_recognise_them": unrecognised,
            } if engine_ran else "NOT_MEASURED",
            "c_roots_and_frequent_forms": {
                str(t): {"entries": n_roots + unrecognised + kept_at[t],
                         "bytes_of_words": bytes_roots + bytes_unrecognised + bytes_kept_at[t],
                         "frequent_forms_stored": kept_at[t], "forms_left_to_the_engine": recognised_at[t]}
                for t in STORAGE_LEVELS} if engine_ran else "NOT_MEASURED",
            "memory": "NOT_MEASURED", "lookup_cost": "NOT_MEASURED", "accuracy": "NOT_MEASURED",
            "note": "bytes_of_words is the UTF-8 length of the words plus one separator each, not a dictionary file",
        },
    }
    return result
