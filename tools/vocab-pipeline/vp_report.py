#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""The Markdown report of a run, written from the stage statistics only.

Every number in the report is read from ``work/vocab-pipeline/runs/<id>/stats/<stage>.json``
(the same numbers are in ``MANIFEST.json``). A figure that no stage measured is printed as
``NOT_MEASURED``. Text that is a judgement and not a count is read from ``report-notes.md`` in
the run's work folder, when the person or model that made the run wrote one.

With ``--compare <run id>`` every table gets the numbers of that earlier run beside its own: the
report is built a second time from the statistics of the earlier run and the tables are joined by
their first column. A figure the earlier run did not measure is printed as ``NOT_MEASURED``.
"""

from __future__ import annotations

import json
from typing import Dict, List, Optional, Sequence, Tuple

import vp_common as vc
import vp_delta as vd
import vp_negatives as vneg
import vp_registry as vr

NM = "NOT_MEASURED"


def n(value: object) -> str:
    if isinstance(value, bool):
        return str(value)
    if isinstance(value, int):
        return f"{value:,}"
    if isinstance(value, float):
        return f"{value:.4f}".rstrip("0").rstrip(".") if abs(value) < 10 else f"{value:,.1f}"
    return NM if value is None else str(value)


def pct(value: object) -> str:
    return f"{100 * value:.2f}%" if isinstance(value, (int, float)) else NM


class Table:
    def __init__(self, headers: Sequence[str], rows: Sequence[Sequence[object]], right: Sequence[int], keys: int,
                 compare: bool) -> None:
        self.headers = list(headers)
        self.rows = [list(r) for r in rows]
        self.right = tuple(right)
        self.keys = keys
        self.compare = compare


_TABLES: List[Table] = []
MARK = "\x00table:"
WIDE = 4     # a table with more columns than this gets the earlier run as a second row, not as more columns


def cell(c: object) -> str:
    return c if isinstance(c, str) else n(c)


def table(headers: Sequence[str], rows: Sequence[Sequence[object]], right: Sequence[int] = (), keys: int = 1,
          compare: bool = True) -> List[str]:
    """Registers a table and returns the one line that stands for it until the report is rendered.

    ``keys`` is the number of leading columns that name a row; ``compare`` says whether an earlier
    run's numbers belong beside this table (not for tables of fixed text)."""
    _TABLES.append(Table(headers, rows, right, keys, compare))
    return [MARK + str(len(_TABLES) - 1)]


def render(t: Table, old: Optional[Table], old_name: str) -> List[str]:
    headers, right, rows = list(t.headers), set(t.right), []
    if old is None or not t.compare:
        rows = [[cell(c) for c in r] for r in t.rows]
    else:
        k = t.keys
        before = {tuple(cell(c) for c in r[:k]): r for r in old.rows}
        seen = set()
        wide = len(headers) > WIDE
        if not wide:
            headers = headers[:k]
            right = {i for i in t.right if i < k}
            for i in range(k, len(t.headers)):
                headers += [t.headers[i], old_name]
                if i in t.right:
                    right |= {len(headers) - 2, len(headers) - 1}
        for r in t.rows:
            key = tuple(cell(c) for c in r[:k])
            seen.add(key)
            o = before.get(key)
            if wide:
                rows.append([cell(c) for c in r])
                rows.append([f"({old_name})"] + [""] * (k - 1) + ([cell(c) for c in o[k:]] if o else [NM] * (len(r) - k)))
            else:
                line = [cell(c) for c in r[:k]]
                for i in range(k, len(r)):
                    line += [cell(r[i]), cell(o[i]) if o and i < len(o) else NM]
                rows.append(line)
        for key, o in before.items():          # rows only the earlier run has
            if key in seen:
                continue
            if wide:
                rows.append(list(key) + ["not in this run"] * (len(o) - k))
                rows.append([f"({old_name})"] + [""] * (k - 1) + [cell(c) for c in o[k:]])
            else:
                line = list(key)
                for i in range(k, len(o)):
                    line += ["not in this run", cell(o[i])]
                rows.append(line)
    out = ["| " + " | ".join(headers) + " |",
           "|" + "|".join("---:" if i in right else "---" for i in range(len(headers))) + "|"]
    for r in rows:
        out.append("| " + " | ".join(r) + " |")
    out.append("")
    return out


def rate(d: object) -> str:
    """'0.93 (0.88 to 0.96, n=120)' from a measured rate, else NOT_MEASURED."""
    if not isinstance(d, dict) or "value" not in d:
        return NM
    lo, hi = d["wilson95"]
    return f"{d['value']:.3f} ({lo:.3f} to {hi:.3f}, n={d['n']})"


def get(d: object, *path: str) -> object:
    for key in path:
        if not isinstance(d, dict) or key not in d:
            return None
        d = d[key]
    return d


STAT_NAMES = ("registry", "normalize", "attest", "morph", "variants", "neighbours", "rules", "ocr", "context",
              "categories", "frequency", "fit", "properties", "outputs", "evaluate", "negatives", "sample", "overlap",
              "coverage", "delta")


def build(run: vc.Run) -> Tuple[List[str], List[Table]]:
    """The lines of the report of one run, tables as marks, and the tables."""
    del _TABLES[:]
    lines = body(run)
    return lines, list(_TABLES)


def run_stage(run: vc.Run, compare: Optional[str] = None) -> Dict[str, object]:
    old_tables: Dict[Tuple[Tuple[str, ...], int], Table] = {}
    if compare:
        seen: Dict[Tuple[str, ...], int] = {}
        for t in build(vc.Run(run.root, compare))[1]:
            h = tuple(t.headers)
            seen[h] = seen.get(h, 0) + 1
            old_tables[(h, seen[h])] = t
    lines, tables = build(run)
    L: List[str] = []
    seen = {}
    for line in lines:
        if not line.startswith(MARK):
            L.append(line)
            continue
        t = tables[int(line[len(MARK):])]
        h = tuple(t.headers)
        seen[h] = seen.get(h, 0) + 1
        L.extend(render(t, old_tables.get((h, seen[h])) if compare else None, compare or ""))
    if compare:
        L.insert(4, f"Beside each number of this run stands the number of run `{compare}`, read from that run's "
                    "statistics in the same way. `NOT_MEASURED` in that column means the earlier run did not measure "
                    "the figure, not that it was zero.")
        L.insert(5, "")
    notes = run.work / "report-notes.md"
    if notes.exists():
        L.append(notes.read_text(encoding="utf-8").rstrip("\n"))
        L.append("")
    text = "\n".join(L)
    if "\u2014" in text:
        raise RuntimeError("the report must not contain an em dash")
    path = run.root / "vocab" / "reports" / f"consolidation-{run.id}.md"
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(text, encoding="utf-8")
    return {"report": str(path), "lines": len(L), "compared_with": compare or "-"}


def body(run: vc.Run) -> List[str]:
    st = {name: run.read_stats(name) for name in STAT_NAMES}
    L: List[str] = []
    add = L.append
    add(f"# Vocabulary consolidation, run `{run.id}`")
    add("")
    add(f"Code commit `{vc.git_commit()}` (code fingerprint `{vc.code_fingerprint()}`). Files: "
        f"`{run.out}`. Every number below is read from the stage statistics of this run, which are also in "
        "`MANIFEST.json`. Anything not measured is written `NOT_MEASURED`. Labels and reviews named here are "
        "judgements of language models unless a judge is called `human`; none is a linguist's verification. "
        "The machine is a Raspberry Pi 5: its wall times and memory figures say nothing about a phone.")
    add("")

    # 1 inputs
    add("## 1. Sources")
    add("")
    reg = st["registry"]
    by_status = get(reg, "by_status") or {}
    L.extend(table(["status", "source folders"], sorted(by_status.items()), right=(1,)))
    add(f"Source folders: {n(get(reg, 'source_folders'))}. Used: {n(by_status.get('used'))}. Origin groups "
        f"(sources from the same underlying text count as one): {n(get(reg, 'origin_groups'))}. The grouping and "
        "its reasons are in `origin-groups.json`.")
    add("")
    L.extend(table(["class of a used source", "sources"], sorted((get(reg, "used_by_class") or {}).items()), right=(1,)))
    L.extend(table(["terms of the source's own list (bulk distribution)", "sources used"],
                   sorted((get(reg, "used_by_bulk_distribution") or {}).items()), right=(1,)))
    L.extend(table(["kind of evidence a source gives", "sources used"],
                   sorted((get(reg, "used_by_evidence") or {}).items()), right=(1,)))

    # 2 candidates, normalization, filter
    add("## 2. Candidates, normalization and the mechanical filter")
    add("")
    norm, att = st["normalize"], st["attest"]
    L.extend(table(["measure", "count"], [
        ("rows read from all type lists (a word counts once per source)", get(norm, "rows_in")),
        ("rows changed by normalization", get(norm, "rows_changed_by_normalization")),
        ("rows rejected as malformed", get(norm, "rows_rejected")),
        ("rows merged with another row of the same source after normalization", get(norm, "rows_merged_after_normalization")),
        ("distinct raw tokens rejected", get(att, "distinct_rejected_raw_tokens")),
        ("distinct words after normalization and filter", get(att, "distinct_words_after_normalization")),
    ], right=(1,)))
    add("Rows changed, by normalization rule:")
    add("")
    L.extend(table(["rule", "rows"], sorted((get(norm, "changed_by_rule") or {}).items()), right=(1,)))
    add("Distinct rejected tokens, by first reason code (`rejected-malformed.tsv.gz`):")
    add("")
    L.extend(table(["reason", "distinct tokens"], sorted((get(att, "rejected_tokens_by_first_reason") or {}).items(),
                                                         key=lambda kv: -kv[1]), right=(1,)))
    add("Distinct words by the number of independent origin groups that show them:")
    add("")
    L.extend(table(["groups", "words"], sorted((get(att, "words_by_independent_groups") or {}).items()), right=(1,)))

    # 3 outputs
    add("## 3. Words in each output")
    add("")
    out = st["outputs"]
    rows = get(out, "rows") or {}
    prop = st["properties"]
    L.extend(table(["file", "words"], [
        ("`research.tsv.gz`", get(prop, "words")),
        ("`validated.tsv.gz`", rows.get("validated")),
        ("`high-confidence.tsv.gz`", rows.get("high-confidence")),
        ("`common-everyday.tsv.gz`", rows.get("common-everyday")),
        ("`rare-literary.tsv.gz`", rows.get("rare-literary")),
        ("`proper-nouns.tsv.gz`", rows.get("proper-nouns")),
        ("`unverified.tsv.gz`", rows.get("unverified")),
        ("`production-cleared.tsv.gz`", rows.get("production-cleared")),
        ("`generated-forms.tsv.gz` (distinct forms)", get(st["morph"], "generated_distinct_forms")),
        ("`rejected-malformed.tsv.gz` (distinct tokens)", get(att, "distinct_rejected_raw_tokens")),
        ("`aliases.tsv`", get(out, "aliases", "rows")),
        ("`ambiguous-queue.tsv`", get(out, "queue", "rows")),
        ("in no band file: a rule names it a mistake (kept in the research table)", rows.get("not-vocabulary")),
        ("validated with an acceptable spelling but not eligible for distribution", rows.get("validated_correct_but_not_eligible")),
    ], right=(1,)))
    add("Validity band and spelling level are separate columns. Words by band:")
    add("")
    L.extend(table(["validity band", "words"], sorted((get(prop, "words_by_validity_band") or {}).items()), right=(1,)))
    add("The band is decided by named evidence, the first route that applies (`vp_properties.evidence_band`); a rule "
        "can only take a word out. Occurrence counts are not evidence on any route. Words by what decided the band:")
    add("")
    L.extend(table(["what decided the band", "words"], sorted((get(prop, "words_by_validity_basis") or {}).items()), right=(1,)))
    add(f"Cut-offs of the routes: {n(get(prop, 'evidence_cutoffs'))}. Curated origin groups: "
        f"{n(get(prop, 'curated_origin_groups'))} (the others are listed with reasons in `sources_policy.json`).")
    add("")
    add("Words by spelling level:")
    add("")
    L.extend(table(["spelling level", "words"], sorted((get(prop, "words_by_spelling_level") or {}).items()), right=(1,)))
    add("Band by spelling level:")
    add("")
    L.extend(table(["band / spelling", "words"], sorted((get(prop, "words_by_band_and_spelling") or {}).items()), right=(1,)))
    add("Words by frequency confidence:")
    add("")
    L.extend(table(["frequency confidence", "words"],
                   sorted((get(st["frequency"], "words_by_frequency_confidence") or {}).items()), right=(1,)))
    add("Words by distribution eligibility:")
    add("")
    L.extend(table(["distribution", "words"], sorted((get(prop, "words_by_distribution") or {}).items()), right=(1,)))

    # 4 roots and forms
    add("## 4. Roots, observed forms and generated forms")
    add("")
    morph = st["morph"]
    kinds = get(prop, "validated_words_by_kind") or {}
    L.extend(table(["measure", "count"], [
        ("validated words marked `root`", kinds.get("root")),
        ("validated words marked `observed-form`", kinds.get("observed-form")),
        ("validated words marked `unanalysed` (the engine has no analysis; not called a root)", kinds.get("unanalysed")),
        ("generated forms (distinct)", get(morph, "generated_distinct_forms")),
        ("generated forms that a source attests", get(morph, "generated_forms_attested_by_a_source")),
        ("generated forms that no source attests (`generated-form`, only in `generated-forms.tsv.gz`)", get(morph, "generated_forms_not_attested")),
    ], right=(1,)))
    L.extend(table(["kind / band", "validated words"], sorted((get(prop, "validated_words_by_kind_and_band") or {}).items()), right=(1,)))
    add("All words by the engine's answer (roots = the pinned 50,000-row open list):")
    add("")
    L.extend(table(["status", "words"], sorted((get(morph, "by_status") or {}).items()), right=(1,)))
    L.extend(table(["spelling level of the engine's rule", "words"], sorted((get(morph, "by_spelling_level") or {}).items()), right=(1,)))
    prod = get(out, "production") or {}
    storage = get(prod, "storage") or {}
    add("Storage of the production list, measured by running the engine with the production roots as its only "
        "known words (a form counts as recognised only when that run reads it as a standard form of a stored root):")
    add("")
    a, b, c = get(storage, "a_full_forms"), get(storage, "b_roots_and_run_time_recognition"), get(storage, "c_roots_and_frequent_forms")
    srows: List[Sequence[object]] = [("(a) all forms stored", get(a, "entries"), get(a, "bytes_of_words"), "0")]
    if isinstance(b, dict):
        srows.append(("(b) roots and unanalysed entries, and forms the engine does not recognise", b.get("entries"), b.get("bytes_of_words"),
                      n(b.get("forms_the_engine_recognises_from_a_stored_root"))))
    else:
        srows.append(("(b) roots plus run-time recognition", NM, NM, NM))
    if isinstance(c, dict):
        for t in sorted(c, key=int):
            srows.append((f"(c) as (b), plus recognised forms with w_cleared >= {t}", c[t]["entries"], c[t]["bytes_of_words"],
                          n(c[t]["forms_left_to_the_engine"])))
    else:
        srows.append(("(c) roots plus frequent forms", NM, NM, NM))
    L.extend(table(["choice", "entries", "bytes of the words", "forms left to the engine"], srows, right=(1, 2, 3)))
    add(f"Memory: {get(storage, 'memory') or NM}. Lookup cost: {get(storage, 'lookup_cost') or NM}. Typing accuracy of "
        f"each choice: {get(storage, 'accuracy') or NM}. Coverage of each choice is in section 9.")
    add("")
    L.extend(table(["storage mark in `production-cleared.tsv.gz`", "words"], sorted((get(prod, "by_stored") or {}).items()), right=(1,)))

    # 5 names and categories
    add("## 5. Categories and proper nouns")
    add("")
    cat = st["categories"]
    L.extend(table(["category (first mark)", "words"], sorted((get(cat, "words_by_category") or {}).items()), right=(1,)))
    add("Proper nouns by the kind their source gives (a word in two lists carries both kinds). No source in the "
        "registry marks person or organisation names, so those two kinds are " + NM + ".")
    add("")
    L.extend(table(["kind", "words"], sorted((get(out, "proper_nouns_by_kind") or {}).items()), right=(1,)))
    add("Words marked as another language, by code (positive evidence only):")
    add("")
    L.extend(table(["language", "words"], sorted((get(cat, "other_language_by_code") or {}).items()), right=(1,)))

    # 6 variants
    add("## 6. Spelling variants")
    add("")
    var = st["variants"]
    L.extend(table(["measure", "count"], [
        ("clusters (two or more words that differ only by a known variation)", get(var, "clusters")),
        ("words in clusters", get(var, "words_in_clusters")),
        ("clusters in which a rule decided at least one member", get(var, "clusters_with_a_rule_decision")),
    ], right=(1,)))
    kinds_v = get(var, "clusters_by_kind") or {}
    decided = get(var, "clusters_with_a_rule_decision_by_kind") or {}
    L.extend(table(["kind of variation", "clusters", "with a rule decision"],
                   [(k, v, decided.get(k, 0)) for k, v in sorted(kinds_v.items(), key=lambda kv: -kv[1])[:25]], right=(1, 2)))
    L.extend(table(["decision for a cluster member", "words"], sorted((get(var, "members_by_status") or {}).items()), right=(1,)))
    nb = st["neighbours"]
    add(f"Near twins (one slip away from a supported word at least {n(get(nb, 'ratio'))} times more frequent): "
        f"{n(get(nb, 'suspected_by_one_edit'))} words suspected directly, {n(get(nb, 'suspected_through_their_stem'))} "
        "through their stem. A suspicion keeps a word out of the production list and puts it in the review queue; "
        "it never creates an alias.")
    add("")
    al = get(out, "aliases") or {}
    L.extend(table(["alias kind", "rows"], sorted((al.get("by_kind") or {}).items()), right=(1,)))
    add(f"Alias candidates dropped because their target is not itself a validated spelling: "
        f"{n(al.get('candidates_dropped_because_the_target_is_not_a_validated_spelling'))}.")
    add("")

    # 7 rules
    add("## 7. Grammar-skill rules")
    add("")
    rules = st["rules"]
    by_rule = get(rules, "by_rule") or {}
    L.extend(table(["rule", "skill section", "passes", "violates"],
                   [(r["id"], r["cite"], by_rule.get(r["id"], {}).get("P"), by_rule.get(r["id"], {}).get("V"))
                    for r in (get(rules, "rules") or [])], right=(2, 3)))
    add("Rules of the skill that are not encoded, and why:")
    add("")
    L.extend(table(["rule", "skill section", "why not"], [(r["rule"], r["cite"], r["why"]) for r in (get(rules, "not_encoded") or [])],
                   compare=False))

    # 8 validity on labelled rows
    add("## 8. Validity checked on labelled words")
    add("")
    fit = st["fit"]
    add(f"Labelled words: {n(get(fit, 'labelled_words'))} ({n(get(fit, 'labels'))}); judges: {n(get(fit, 'judges'))}. "
        f"Found in the attestation table: {n(get(fit, 'labelled_words_found_in_the_attestation_table'))}. "
        f"Fit part: {n(get(fit, 'fit_rows'))}. Held-out part: {n(get(fit, 'held_out_rows'))}. "
        f"Labelled valid or invalid words that no source attests: {n(get(fit, 'labelled_words_not_attested_by_any_source'))}.")
    add("")
    model = get(fit, "model") or {}
    feats = model.get("features") or []
    weights = model.get("weights") or []
    what = model.get("what_each_feature_measures") or {}
    add("The fitted score below is a diagnostic only. It does not decide the band: the figures show that it does "
        "not separate the labelled invalid words from the valid ones. The gates that follow it are the ones in use.")
    add("")
    km = get(prop, "known_mistakes_by_what_evidence_alone_would_say") or {}
    if km:
        add("A larger negative set: the forms the engine names as known mistakes. A rule keeps every one of them out "
            "of the vocabulary. The table shows what the evidence routes alone would have said about them, that is, "
            "how many known mistakes pass as words on attestation evidence when no rule stops them:")
        add("")
        L.extend(table(["rule / what evidence alone would say", "words"], sorted(km.items()), right=(1,)))
    add(f"Model: logistic, intercept {n(model.get('intercept'))}, signs fixed before the fit. Thresholds: valid "
        f"{n(get(model, 'thresholds', 'valid'))}, high {n(get(model, 'thresholds', 'high'))} (the lowest scores at which "
        f"the fit part reaches precision {n(get(model, 'parameters', 'precision_wanted_valid'))} and "
        f"{n(get(model, 'parameters', 'precision_wanted_high'))}; chosen on {n(model.get('thresholds_chosen_on'))}).")
    add("")
    L.extend(table(["evidence", "weight", "what it measures"], [(f, w, what.get(f, "")) for f, w in zip(feats, weights)], right=(1,),
                   compare=False))
    add("The score alone, on the two parts (precision and recall with 95% Wilson intervals):")
    add("")
    srows = []
    for part in ("fit_part", "held_out_part", "fit_part_sampled_rows", "held_out_part_sampled_rows"):
        for t in ("valid", "high"):
            m = get(fit, part, t) or {}
            srows.append((part.replace("_", " "), t, m.get("threshold"), rate(m.get("precision")), rate(m.get("recall")),
                          rate(m.get("specificity"))))
    L.extend(table(["part", "threshold", "score", "precision", "recall", "invalid words left out"], srows, keys=2))
    ev = get(st["evaluate"], "by_part_and_judge") or {}
    add("The finished gates on the labelled words. A labelled word that no source attests counts as left out. "
        "For the correct-word and high-confidence gates a labelled misspelling is a negative.")
    add("")
    grows = []
    for name in sorted(ev):
        e = ev[name]
        for gate in ("validated_gate", "correct_word_gate", "high_confidence_gate"):
            g = e.get(gate) or {}
            grows.append((name, gate.replace("_", " "), rate(g.get("precision")), rate(g.get("recall")), rate(g.get("negatives_left_out"))))
    L.extend(table(["labelled words", "gate", "precision", "recall", "negatives left out"], grows, keys=2))
    add("The spelling column on the labelled words:")
    add("")
    L.extend(table(["labelled words", "labelled misspellings flagged", "valid words flagged"],
                   [(name, rate(get(ev[name], "spelling_column", "labelled_misspellings_flagged")),
                     rate(get(ev[name], "spelling_column", "valid_words_flagged"))) for name in sorted(ev)]))

    neg = st["negatives"]
    add("### Larger sets of words known or believed to be wrong")
    add("")
    add("The labelled words hold too few invalid words to measure a gate, so the gates are also measured on larger "
        "sets that no cut-off was fitted on. `engine-misspelt` and `engine-joined` are forms the engine names as a "
        "known mistake; `shipped-alias-inputs` are the inputs of the alias table shipped with the app; the labelled "
        "sets take both parts. The engine's flags are rules and the labels are agreements of language models: none "
        "of this is a linguist's judgement. The share is the part of each set that passes a gate.")
    add("")
    sets = get(neg, "sets") or {}
    measured = set()
    for name in sets:
        measured |= set(get(sets[name], "passed") or {})
    gates = tuple(g for g in vneg.GATES if g in measured) or vneg.GATES[:5]
    add("The gates whose name starts with `suggestion` are suggestion policies: the tiers a keyboard offers, with "
        "nothing held back (`suggestion`), with contested or with undecided spellings held back, with both "
        "(`suggestion strict`), and the same by the tier decided from cleared sources only.")
    add("")
    L.extend(table(["set", "candidates"] + [g.replace("_", " ") for g in gates],
                   [[name, get(sets[name], "candidates")] + [rate(get(sets[name], "passed", g)) for g in gates]
                    for name in sorted(sets)]))
    add("All sets but `labelled-valid` pooled (a word in two sets counts in each). Precision depends on the mix of "
        "the sets and is not an estimate for the vocabulary:")
    add("")
    pooled = get(neg, "pooled") or {}
    L.extend(table(["gate", "recall on labelled valid", "negatives let through", "negatives kept out",
                    "precision on this mix"],
                   [(g.replace("_", " "), rate(get(pooled, g, "recall_on_labelled_valid")),
                     rate(get(pooled, g, "negatives_let_through")), rate(get(pooled, g, "negatives_kept_out")),
                     rate(get(pooled, g, "precision_on_this_mix"))) for g in gates]))
    add(f"Inputs of the shipped alias table by kind: {get(neg, 'shipped_alias_inputs_listed_by_kind') or NM}; of "
        f"these, candidates after normalization: {get(neg, 'shipped_alias_inputs_that_are_candidates_by_kind') or NM}. "
        "An input that normalization repairs never becomes a candidate.")
    add("")

    # 9 sample review
    add("## 9. Review of a fresh stratified sample")
    add("")
    sample = st["sample"]
    review = get(sample, "review") or {}
    add(f"Sample: {n(get(sample, 'drawn', 'words_drawn'))} words, {n(get(sample, 'drawn', 'per_stratum'))} per stratum "
        "(band crossed with frequency class), taken by hash, words that already had a label left out. "
        f"Judges of the review: {n(review.get('judges')) if review.get('judges') else NM}. "
        "A judge whose name starts with `ai` is a language model: the shares below are that model's judgement, "
        "not a linguist's, and are not stored as verified anywhere.")
    add("")
    bands = review.get("by_band") or {}
    if bands:
        L.extend(table(["band", "words in band", "reviewed", "valid", "misspelling", "invalid", "undecided"],
                       [(b, v["words_in_band"], v["reviewed"], pct(v["estimated_share"]["valid"]),
                         pct(v["estimated_share"]["misspelling"]), pct(v["estimated_share"]["invalid"]),
                         pct(v["estimated_share"]["undecided"])) for b, v in sorted(bands.items())], right=(1, 2, 3, 4, 5, 6)))
        add("Band shares are stratum shares weighted by stratum size (point estimates). Per stratum, with the 95% "
            "Wilson interval of the valid share:")
        add("")
        strata = review.get("by_stratum") or {}
        L.extend(table(["stratum", "words in stratum", "reviewed", "labels", "valid share"],
                       [(s, v["words_in_stratum"], v["reviewed"], n(v["labels"]),
                         f"{v['valid_share']:.3f} ({v['valid_share_wilson95'][0]:.3f} to {v['valid_share_wilson95'][1]:.3f})")
                        for s, v in sorted(strata.items())], right=(1, 2)))
    else:
        add("Review: " + NM + " (no review file beside the sample).")
        add("")

    # 10 coverage
    add("## 10. Coverage of development text")
    add("")
    cov = st["coverage"]
    names = get(cov, "dev_files") or []
    add(f"Development files only (`dev.txt`); word tokens: {n(get(cov, 'word_tokens'))}; tokens left out as not "
        f"Nepali words: {n(get(cov, 'tokens_left_out_as_not_nepali_words'))}.")
    add("")
    tc = get(cov, "token_coverage") or {}
    L.extend(table(["set", "types found"] + list(names) + ["all dev text"],
                   [[s, v.get("types_found_in_dev_text")] + [pct(v.get(c)) for c in names] + [pct(v.get("all_dev_text"))]
                    for s, v in tc.items()], right=tuple(range(1, len(names) + 3))))
    for k, v in (get(cov, "notes") or {}).items():
        add(f"- {k}: {v}")
    add("")

    # 11 production list
    add("## 11. The production list: tiers, recognition and suggestion, provenance")
    add("")
    L.extend(table(["tier (contract C1)", "words"], sorted((get(prod, "by_tier") or {}).items()), right=(1,)))
    variants = get(prod, "by_tier_variant") or {}
    if variants:
        add("The tier is decided by the rules of the dictionary build (`tools/dict-pipeline/tiers.py`) and by "
            "nothing else. Four tiers are written per word: by the evidence of all sources or of cleared sources "
            "only, and with a doubted spelling (contested or undecided) left as it is or stored as UNVERIFIED "
            "(`strict`). `offered` is COMMON, INFLECTED and PROPER_NOUN together. The table above is the first "
            "column of the larger list.")
        add("")
        order = ("all", "all/strict", "cleared", "cleared/strict")
        for lst, title in (("larger", "larger list"), ("cleared", "cleared list")):
            per = variants.get(lst) or {}
            names = sorted({k for v in per.values() for k in (v.get("by_tier") or {})})
            L.extend(table([f"tier ({title})", "all sources", "all sources, strict", "cleared sources",
                            "cleared sources, strict"],
                           [[k] + [(per.get(v, {}).get("by_tier") or {}).get(k, 0) for v in order] for k in names]
                           + [["offered"] + [per.get(v, {}).get("offered") for v in order]], right=(1, 2, 3, 4)))
        rules = get(prop, "words_by_tier_rule") or {}
        names = sorted({k for v in rules.values() for k in v})
        L.extend(table(["statement of the tier rules that decided", "words, all sources", "words, cleared sources"],
                       [(k, (rules.get("all") or {}).get(k, 0), (rules.get("cleared") or {}).get(k, 0)) for k in names],
                       right=(1, 2)))
        L.extend(table(["doubted spelling level / tier by all sources", "validated words"],
                       sorted((get(prop, "doubted_spellings_by_tier") or {}).items()), right=(1,)))
    L.extend(table(["set", "words"], [
        ("recognition set (every row of `production-cleared.tsv.gz`)", get(prod, "recognition_set")),
        ("suggestion set (COMMON, INFLECTED, PROPER_NOUN by the column `tier`)", get(prod, "suggestion_set_trusted_everywhere")),
        ("of these, COMMON only", get(prod, "suggestion_set_common_only")),
        ("offered with a penalty, never predicted (RARE)", get(prod, "suggestion_set_penalized_never_predicted")),
        ("recognized only, never offered (UNVERIFIED, BOUND_MARKER)", get(prod, "recognized_only_never_offered")),
        ("rows with the EXTENDED bit", get(prod, "rows_with_the_extended_bit")),
    ], right=(1,)))
    L.extend(table(["distribution", "words"], sorted((get(prod, "by_distribution") or {}).items()), right=(1,)))
    add("Words of the production list that one source alone attests, per source, with the terms of that source's "
        "own list. A high share would make the list look like a copy of that source.")
    add("")
    sole = get(prod, "attested_by_one_source_only") or {}
    L.extend(table(["source", "bulk distribution", "words only there", "share of the production list"],
                   [(k, v["bulk_distribution"], v["words"], pct(v["share_of_production_list"])) for k, v in list(sole.items())[:30]],
                   right=(2, 3)))
    aks = sole.get("aksharantar-nep")
    add("Aksharantar (`aksharantar-nep`): " + (f"{n(aks['words'])} words of the production list are attested by it alone, "
        f"{pct(aks['share_of_production_list'])} of the list." if aks else "no word of the production list is attested by it alone."))
    add("")
    add("Words that one origin group alone attests (sources from the same underlying text count as one):")
    add("")
    grp = get(prod, "attested_by_one_origin_group_only") or {}
    L.extend(table(["origin group", "words only there", "share of the production list"],
                   [(k, v["words"], pct(v["share_of_production_list"])) for k, v in list(grp.items())[:20]], right=(1, 2)))

    # 12 frequency
    add("## 12. Frequency")
    add("")
    fr = st["frequency"]
    for cfg, title in (("model_cleared", "`w_cleared` (production and pack sources)"), ("model_all", "`w_all` (internal corpora included)")):
        parts = get(fr, cfg, "parts") or {}
        add(f"{title}: register parts, with the fitted Lidstone constant of each.")
        add("")
        L.extend(table(["register", "tokens", "types", "estimated vocabulary", "Lidstone constant"],
                       [(k, v["tokens"], v["types"], v["estimated_vocabulary"], v["lidstone"]) for k, v in sorted(parts.items())],
                       right=(1, 2, 3, 4)))
    L.extend(table(["weight", "words by w_all", "words by w_cleared"],
                   [(k, v, (get(fr, "words_by_w_cleared") or {}).get(k)) for k, v in (get(fr, "words_by_w_all") or {}).items()],
                   right=(1, 2)))
    ctx = st["context"]
    add(f"Context: {n(get(ctx, 'tokens'))} tokens of prepared running text (train and dev files) gave neighbours and "
        f"sentence language for {n(get(ctx, 'words'))} words.")
    add("")

    # 13 queue
    add("## 13. The review queue")
    add("")
    q = get(out, "queue") or {}
    found = q.get("cases_found_by_reason") or {}
    inq = q.get("rows_by_reason") or {}
    L.extend(table(["reason", "cases found", "in the queue"], [(k, v, inq.get(k, 0)) for k, v in sorted(found.items())], right=(1, 2)))
    add(f"The queue holds the {n(q.get('rows'))} most frequent cases (cap {n(q.get('cap'))}).")
    add("")

    more(run, st, L)
    return L


TIMED = ("registry", "normalize", "attest", "morph", "variants", "neighbours", "rules", "ocr", "context", "categories",
         "frequency", "fit", "properties", "outputs", "manifest", "evaluate", "sample", "negatives", "overlap",
         "coverage", "delta")
OVERLAP_ROWS = 60


def more(run: vc.Run, st: Dict[str, Dict[str, object]], L: List[str]) -> None:
    """Sections added with run r3: register evidence, scanned text, overlaps of sources, the routes of
    labelled wrong words, the size sweep, timing, and the difference to a base run."""
    add = L.append
    att, prop, out = st["attest"], st["properties"], st["outputs"]

    add("## 14. Registers: evidence carried to the production list")
    add("")
    add("`research.tsv.gz` and `production-cleared.tsv.gz` carry, per word, the count and the number of documents "
        "in each register below, over all sources and over cleared sources (`detail_counts_all`, "
        "`detail_counts_cleared`, `detail_docs_all`, `detail_docs_cleared`, comma separated in this order). Only "
        "running text has a register. " + (
            "Each register with text is one part of the weight model. The pooled rate counts a register by its "
            "tokens; the register-balanced rate gives every part the same share after shrinking a small part's "
            "count towards the pool; the weights are the balanced rate on a log scale, and the tier rule reads the "
            "larger of the two rates. No column compares one register with another."
            if get(st["frequency"], "parts") else
            "In this run the weights and tiers were computed from an older, coarser set of registers, and the "
            "column `everyday` compared the conversational one with news and web."))
    add("")
    names = get(prop, "detail_registers") or list(vc.DETAIL_REGISTERS)
    ta, tc = get(att, "detail_register_tokens_all") or {}, get(att, "detail_register_tokens_cleared") or {}
    ya, yc = get(att, "detail_register_types_all") or {}, get(att, "detail_register_types_cleared") or {}
    L.extend(table(["register", "tokens, all sources", "tokens, cleared sources", "words, all sources",
                    "words, cleared sources"],
                   [(r, ta.get(r), tc.get(r), ya.get(r), yc.get(r)) for r in names] if ta else [], right=(1, 2, 3, 4)))
    add("`conversational-written-discussion` is talk-page text and `conversational-scripted-instruction` is "
        "tutorial subtitles: written discussion and scripted instruction, not speech. `conversational` is what is left.")
    add("")

    add("## 15. Words of scanned text")
    add("")
    ocr = st["ocr"]
    L.extend(table(["measure", "words"], [
        ("words with at least one scanned source", get(ocr, "words_with_an_ocr_source")),
        ("words that only scanned sources show", get(ocr, "words_attested_by_ocr_sources_only")),
        ("of these, with a far more frequent supported word one slip away", get(ocr, "ocr_only_with_a_far_more_frequent_twin")),
        ("of these twins, the edit is in the confusion table", get(ocr, "ocr_only_twin_edits_in_the_confusion_table")),
        ("edits in the confusion table", get(ocr, "confusion_table_size")),
        ("twin pairs of other sources used as the baseline", get(ocr, "twin_pairs_of_other_sources_used_as_the_baseline")),
    ], right=(1,)))
    L.extend(table(["words only scanned sources show, by documents", "words", "with a twin"],
                   [(k, v, (get(ocr, "ocr_only_with_a_twin_by_documents") or {}).get(k, 0))
                    for k, v in sorted((get(ocr, "ocr_only_by_documents") or {}).items())], right=(1, 2)))
    L.extend(table(["words only scanned sources show, by rule check", "words"],
                   sorted((get(ocr, "ocr_only_by_rule_check") or {}).items()), right=(1,)))
    add("The rule checks see a broken conjunct or a form the engine names as a mistake. They cannot see a misread "
        "letter that yields another plausible string, so the share they flag is a lower bound, not a measure of "
        "reading errors. The reviewed sample of these words is in section 9 (bands `scanned-only` and "
        "`scanned-confusion`), judged by a language model.")
    add("")
    top = get(ocr, "confusion_table_top") or {}
    if top:
        add(f"The confusion table, derived from the data (parameters {n(get(ocr, 'parameters'))}): an edit is in it "
            "when its share among the twins of scanned-only words is several times its share among the suspected "
            "words of other sources. The most frequent entries (`x>y`: the scanned word has x where the frequent "
            "word has y; `x>`: a letter too many; `>y`: a letter missing):")
        add("")
        L.extend(table(["edit", "pairs in scanned text", "share there", "pairs elsewhere", "share elsewhere"],
                       [(e, t["ocr_pairs"], pct(t["share_ocr"]), t["other_pairs"], pct(t["share_other"]))
                        for e, t in sorted(top.items(), key=lambda kv: (-kv[1]["ocr_pairs"], kv[0]))],
                       right=(1, 2, 3, 4), compare=False))

    add("## 16. Overlap of text sources")
    add("")
    ov = st["overlap"]
    pairs = get(ov, "share_of_rare_long_words_found_in") or {}
    if pairs:
        registry = run.work / "registry.tsv"
        group = {s.id: s.group for s in vr.read(registry)} if registry.exists() else {}
        add(f"For every text source with enough words a sample of its rare long words was taken (parameters "
            f"{n(get(ov, 'parameters'))}) and looked up in every other such source ({n(len(pairs))} sources). "
            "`found` is the share of the sample the other source holds at all; `rare in both` is the share it holds "
            "as a rare word too. A common word is in every large source; a word that is rare on both sides points to "
            "the same documents. The pairs with the highest `rare in both`:")
        add("")
        flat = [(a, b, v[0], v[1]) for a, row in pairs.items() for b, v in row.items()]
        flat.sort(key=lambda x: (-x[3], x[0], x[1]))
        L.extend(table(["sample of", "looked up in", "found", "rare in both", "same origin group in this run"],
                       [(a, b, pct(f), pct(r), "yes" if group.get(a) and group.get(a) == group.get(b) else "no")
                        for a, b, f, r in flat[:OVERLAP_ROWS]], right=(2, 3), keys=2, compare=False))
        same = sorted(r for a, b, f, r in flat if group.get(a) and group.get(a) == group.get(b))
        apart = sorted(r for a, b, f, r in flat if not (group.get(a) and group.get(a) == group.get(b)))

        def spread(xs: List[float]) -> Tuple[object, ...]:
            if not xs:
                return (0, NM, NM, NM)
            return (len(xs), pct(xs[0]), pct(xs[len(xs) // 2]), pct(xs[-1]))

        L.extend(table(["pairs", "number", "lowest rare in both", "median", "highest"],
                       [("in one origin group",) + spread(same), ("in different origin groups",) + spread(apart)],
                       right=(1, 2, 3, 4), compare=False))
        add("All pairs are in `overlap.tsv` in the run's work folder.")
        add("")
    else:
        add("Overlap of sources: " + NM + ".")
        add("")

    add("## 17. Labelled wrong words: how many reach the production list, and by which route")
    add("")
    routes = get(st["negatives"], "labelled_wrong_words_by_route") or {}
    names = sorted(k for k in routes if k != "parts")
    add("The labelled words are agreements of language models, not a linguist's list. `not-looked-at` is the part "
        "of them that was never printed while the mechanisms of this run were written (the list of the words that "
        "were is kept with the data). No rule names a labelled word.")
    add("")
    L.extend(table(["label / part", "candidates", "in the larger production list", "in the cleared production list",
                    "offered as a suggestion"],
                   [(k, routes[k]["candidates"], routes[k]["in_the_larger_production_list"],
                     routes[k]["in_the_cleared_production_list"], routes[k]["offered_as_a_suggestion"]) for k in names],
                   right=(1, 2, 3, 4)))
    policies = sorted({p for k in names for p in (routes[k].get("offered_by_policy") or {})})
    if policies:
        add("Offered under each suggestion policy (the policies of section 8; `by cleared evidence` reads the tier "
            "decided from cleared sources only):")
        add("")
        L.extend(table(["label / part", "candidates"] + [p.replace("_", " ") for p in policies],
                       [[k, routes[k]["candidates"]] + [(routes[k].get("offered_by_policy") or {}).get(p, 0)
                                                        for p in policies] for k in names],
                       right=tuple(range(1, len(policies) + 2))))
    L.extend(table(["label / part: basis of validity / spelling level / tier", "words in the production list"],
                   [(f"{k}: {route}", c) for k in names for route, c in routes[k]["by_route"].items()], right=(1,)))
    L.extend(table(["label / part: band / spelling level", "words kept out of the production list"],
                   [(f"{k}: {why}", c) for k in names for why, c in routes[k]["kept_out_by_spelling_level"].items()],
                   right=(1,)))
    decided = get(prop, "list_words_whose_spelling_the_cluster_decided") or {}
    L.extend(table(["words a list or the engine supports, whose cluster decided the spelling level", "words"],
                   sorted(decided.items()), right=(1,)))

    add("## 18. Development-text coverage at fixed list sizes")
    add("")
    sweep = get(st["coverage"], "size_sweep") or {}
    add("The share of development-text word tokens that are words of the N highest-weighted rows of a list. "
        f"Order: {get(sweep, 'order') or NM}. The cleared list uses the weight and count over cleared sources, the "
        "larger list (cleared, plus words only sources with unresolved bulk terms attest) those over all sources. "
        f"Suggestion vocabulary: tiers {n(get(sweep, 'offered_tiers'))}; `suggestion_without_undecided` and "
        "`suggestion_strict` hold back undecided, or contested and undecided, spellings; `by_cleared_evidence` "
        "reads the tier decided from cleared sources only. This is coverage of a word list measured on "
        "text the list has partly seen. It is not typing accuracy and it is not voice accuracy.")
    add("")
    for name in get(sweep, "lists") or ("cleared/recognition", "cleared/suggestion", "larger/recognition",
                                        "larger/suggestion"):
        t = get(sweep, name) or {}
        L.extend(table([f"size ({name})", "rows", "share of development tokens", "development words found"],
                       [(str(k), t[str(k)].get("rows"), pct(t[str(k)].get("token_coverage")), t[str(k)].get("dev_types"))
                        for k in (get(sweep, "sizes") or []) if isinstance(t.get(str(k)), dict)], right=(1, 2, 3)))

    add("## 19. Wall time and peak memory per stage (Raspberry Pi 5, shared with other jobs)")
    add("")
    rows = []
    for stage in TIMED:
        p = run.work / "timing" / f"{stage}.json"
        if p.exists():
            t = json.loads(p.read_text(encoding="utf-8"))
            taken = t.get("taken_from_run")
            rows.append((stage + (f" (not run here: the table of run {taken}, with that run's time)" if taken else ""),
                         t.get("wall_seconds"), t.get("peak_rss_mb_python"), t.get("peak_rss_mb_largest_child")))
    L.extend(table(["stage", "wall seconds", "peak memory of the stage, MB", "peak memory of its largest child, MB"],
                   rows, right=(1, 2, 3), compare=False))
    add("A stage that reused a cache shows the time of the reuse. A child is `sort`, `gzip` or the JVM. A stage "
        "missing from the table was not timed in this run.")
    add("")

    delta = st["delta"]
    if delta:
        again = get(delta, "recomputed_from_stage")
        if again and again != "-":
            add(f"## 20. Difference to run `{get(delta, 'base')}`, whose tables this run started from")
            add("")
            add(f"This run took the tables of the stages before `{again}` from the base run as they are and computed "
                "the later stages again with the code of its commit. The sources and their words are the same, so "
                "every difference is a difference of the later stages.")
            add("")
            by_rule = get(delta, "tier_by_tier_rule_of_the_base_run") or {}
            for key, title in (("production_words", "every word"),
                               (f"production_words_with_{vd.FREQUENT_MIN_COUNT}_or_more_occurrences",
                                f"words with {vd.FREQUENT_MIN_COUNT} or more occurrences")):
                L.extend(table([f"tier rule of the base run: tier there -> tier here ({title} of the larger "
                                "production list of the base run)", "words"],
                               sorted((by_rule.get(key) or {}).items()), right=(1,), compare=False))
        else:
            add(f"## 20. Difference to run `{get(delta, 'base')}` after adding one source")
            add("")
            add(f"Added source: `{get(delta, 'added_source')}`. This run reused the normalized lists and the "
                "morphology cache of the base run and merged the new source into the base attestation table; every "
                "later stage ran again. Counts only: no word of the added source is printed here.")
            add("")
            started = get(delta, "started_from")
            if started and started != get(delta, "base"):
                add(f"The run goes back to `{started}` with the source added. It is compared with `{get(delta, 'base')}`, which holds the "
                    f"words and sources of `{started}` with the later stages computed again, so that the difference is "
                    "the added source alone and not a change of code.")
                add("")
        L.extend(table(["measure", "words"], sorted((get(delta, "words") or {}).items()), right=(1,), compare=False))
        ch, rest = get(delta, "changed") or {}, get(delta, "changed_among_words_the_added_source_does_not_attest") or {}
        L.extend(table(["what changed for a word of the base run", "words", "of these, not attested by the added source"],
                       [(k, v, rest.get(k, 0)) for k, v in sorted(ch.items())], right=(1, 2), compare=False))
        for key, title in (("band_transitions", "validity band, base -> this run"),
                           ("spelling_transitions", "spelling level, base -> this run"),
                           ("tier_transitions", "tier, base -> this run"),
                           ("tier_cleared_transitions", "tier from cleared sources only, base -> this run")):
            L.extend(table([title, "words"], sorted((get(delta, key) or {}).items()), right=(1,), compare=False))
        size = get(delta, "weight_change_size") or {}
        L.extend(table(["size of the weight change", "w_all", "w_cleared"],
                       [(k, (size.get("w_all") or {}).get(k, 0), (size.get("w_cleared") or {}).get(k, 0))
                        for k in ("1", "2 to 9", "10 and more")], right=(1, 2), compare=False))
        pr = get(delta, "production") or {}
        L.extend(table(["production list", "rows in the base run", "rows in this run", "entered", "left"],
                       [(k, v.get("base"), v.get("this_run"), v.get("entered"), v.get("left")) for k, v in sorted(pr.items())],
                       right=(1, 2, 3, 4), compare=False))
        prs = get(delta, "production_by_the_strict_reading")
        if isinstance(prs, dict):
            L.extend(table(["production list, rows the strict reading validates", "rows in the base run",
                            "rows in this run", "entered", "left"],
                           [(k, v.get("base"), v.get("this_run"), v.get("entered"), v.get("left"))
                            for k, v in sorted(prs.items())], right=(1, 2, 3, 4), compare=False))
            L.extend(table(["validity band of the strict reading, base -> this run", "words"],
                           sorted((get(delta, "band_strict_transitions") or {}).items()), right=(1,), compare=False))
        ent = get(delta, "rows_that_entered_a_production_list")
        if isinstance(ent, dict):
            keys = sorted({k for v in ent.values() for k in v})
            L.extend(table(["rows that entered a production list in the first reading", "larger", "cleared"],
                           [(k.replace("_", " "), ent["larger"].get(k), ent["cleared"].get(k)) for k in keys],
                           right=(1, 2), compare=False))
        newly = get(delta, "words_of_the_base_run_that_the_added_source_attests_and_the_first_reading_newly_validates")
        if isinstance(newly, dict):
            add(f"Words of the base run that the added source attests and the first reading newly validates: "
                f"{n(newly.get('words'))}. What the strict reading says of them:")
            add("")
            for key, title in (("by_band_of_the_strict_reading", "band of the strict reading"),
                               ("by_basis_of_the_strict_reading", "basis of the strict reading"),
                               ("by_basis_of_the_first_reading_and_band_of_the_strict_reading",
                                "basis of the first reading -> band of the strict reading")):
                L.extend(table([title, "newly validated words"], sorted((newly.get(key) or {}).items()),
                               right=(1,), compare=False))
        weaker = get(delta, "spelling_levels_that_became_weaker_variant")
        if isinstance(weaker, dict):
            L.extend(table(["spelling level, base -> this run: spelling_alternative in this run", "words"],
                           sorted((weaker.get("by_spelling_alternative") or {}).items()), right=(1,), compare=False))
            by_class = weaker.get("by_the_classes_that_separate_the_word_from_the_widest_spelling") or {}
            L.extend(table(["spelling level, base -> this run: classes that separate the word from the widest spelling "
                            f"(the {min(len(by_class), ALT_KIND_ROWS)} largest of {len(by_class)} rows)", "words"],
                           sorted(by_class.items(), key=lambda kv: (-kv[1], kv[0]))[:ALT_KIND_ROWS],
                           right=(1,), compare=False))
            add(f"{weaker.get('note')}.")
            add("")
        L.extend(table(["new words (not in the base run), by validity band", "words"],
                       sorted((get(delta, "new_words_by_band") or {}).items()), right=(1,), compare=False))
        add(f"The changed words are in `{get(delta, 'delta_file')}` ({n(get(delta, 'delta_rows'))} rows: "
            f"{get(delta, 'delta_table_rows') or 'every changed word'}).")
        add("")
    readings(st, L)


READINGS_ROUTES = ("evidence:curated-documents", "evidence:curated-and-another")
READINGS_BUCKETS = ("0", "1", "2", "3 or more")
READINGS_LABELS = ("labelled-invalid", "labelled-misspelling", "labelled-valid")


def readings(st: Dict[str, Dict[str, object]], L: List[str]) -> None:
    """Section 21: the two readings of the validity side by side (run r3d and later)."""
    prop, out, cov, neg = st["properties"], st["outputs"], st["coverage"], st["negatives"]
    strict = get(prop, "strict_reading")
    if not isinstance(strict, dict):
        return
    add = L.append
    add("## 21. The two readings of the validity, side by side")
    add("")
    add("Every list carries two pairs of columns. `validity_band` and `validity_basis` are the first reading, the "
        "one of every run up to r3c: an origin group counts as curated unless the policy listed it as uncurated "
        "before run r3d, and the route `curated-documents` asks for three documents in all sources together, so one "
        "occurrence in a curated origin and two documents anywhere else validated a word. `validity_band_strict` and "
        "`validity_basis_strict` are the strict reading: the status of every origin as `sources_policy.json` writes "
        "it, counted source by source, and three documents inside curated sources. One curated origin with three "
        "documents still validates a word. The rows, kinds, stored marks, weights and tiers of every list are those "
        "of the first reading; a word the strict reading does not validate stays in every table, with its evidence "
        "and the strict band `unverified`. Neither reading is a clearance, and which of them serves typing better is "
        "NOT_MEASURED.")
    add("")
    cur = get(prop, "curation") or {}
    first_only = set(cur.get("uncurated_groups_the_first_reading_counts_as_curated") or ())
    undecided = set(cur.get("curated_groups_whose_status_nobody_decided") or ())
    rows = [(g, "curated", "curated, not decided: " + r if g in undecided else "curated: " + r)
            for g, r in (cur.get("curated_groups") or {}).items()]
    rows += [(g, "curated" if g in first_only else "uncurated", "uncurated: " + r)
             for g, r in (cur.get("uncurated_groups") or {}).items()]
    L.extend(table(["origin group", "first reading", "strict reading, with the reason of the policy file"],
                   sorted(rows), compare=False))
    L.extend(table(["source inside a curated group that the strict reading does not count", "reason"],
                   sorted((cur.get("uncurated_sources_inside_curated_groups") or {}).items()), compare=False))
    routes = get(prop, "curated_routes_of_the_first_reading", "words_by_documents_inside_curated_sources") or {}
    add("Words that one curated origin validated in the first reading, by the documents inside curated sources that "
        "show them (counted before a form follows its stem; a list has no documents, so `0` is a word whose one "
        "curated origin is a list):")
    add("")
    L.extend(table(["route of the first reading"] + [f"documents: {b}" for b in READINGS_BUCKETS],
                   [[r] + [(routes.get(r) or {}).get(b, 0) for b in READINGS_BUCKETS] for r in READINGS_ROUTES],
                   right=(1, 2, 3, 4), compare=False))
    origin = get(prop, "curated_routes_of_the_first_reading", "words_by_their_one_curated_origin") or {}
    L.extend(table(["the one curated origin of such a word"] + list(READINGS_ROUTES),
                   [[g] + [c.get(r, 0) for r in READINGS_ROUTES]
                    for g, c in sorted(origin.items(), key=lambda kv: -sum(kv[1].values()))],
                   right=(1, 2), compare=False))
    other = get(prop, "validated_words_of_the_first_reading_in_the_other_readings") or {}
    L.extend(table(["basis of the first reading (before a form follows its stem)", "validated words",
                    "not validated when only the documents are counted inside curated sources",
                    "not validated in the strict reading", "valid instead of high in the strict reading"],
                   [(b, c.get("words"),
                     c.get("not_validated_when_only_the_documents_are_counted_inside_curated_sources"),
                     c.get("not_validated_in_the_strict_reading"), c.get("valid_instead_of_high_in_the_strict_reading"))
                    for b, c in sorted(other.items())], right=(1, 2, 3, 4), compare=False))
    add("The third column changes the document rule alone and keeps the curated groups of the first reading; it is "
        "measured for the route `curated-documents` only.")
    add("")
    first_bands, strict_bands = get(prop, "words_by_validity_band") or {}, strict.get("words_by_validity_band") or {}
    L.extend(table(["validity band", "words, first reading", "words, strict reading"],
                   [(b, first_bands.get(b, 0), strict_bands.get(b, 0)) for b in sorted(set(first_bands) | set(strict_bands))],
                   right=(1, 2), compare=False))
    first_basis, strict_basis = get(prop, "words_by_validity_basis") or {}, strict.get("words_by_validity_basis") or {}
    L.extend(table(["validity basis", "words, first reading", "words, strict reading"],
                   [(b, first_basis.get(b, 0), strict_basis.get(b, 0)) for b in sorted(set(first_basis) | set(strict_basis))],
                   right=(1, 2), compare=False))
    rare = get(prop, "rare_words_by_route") or {}
    if rare:
        buckets = [b for b in ("0", "1", "2", "3 to 9", "10 to 99", "100 or more")]
        add("Rare words by route. No route of either reading asks for a number of occurrences: the columns are the "
            "occurrences of a word in running text of all sources (`0`: only lists hold it). A word seen once is "
            "validated when a list, the engine, a validated stem or two origins carry it; a frequent word is not "
            "validated by its count.")
        add("")
        occ = rare.get("words_by_occurrences") or {}
        L.extend(table(["occurrences", "words", "validated, first reading", "validated, strict reading"],
                       [(b, (occ.get(b) or {}).get("words"), (occ.get(b) or {}).get("validated_first"),
                         (occ.get(b) or {}).get("validated_strict")) for b in buckets], right=(1, 2, 3), compare=False))
        for key, title in (("validated_words_of_the_strict_reading_by_basis_and_occurrences",
                            "basis of the strict reading (validated words)"),
                           ("validated_words_of_the_first_reading_by_basis_and_occurrences",
                            "basis of the first reading (validated words)"),
                           ("words_only_the_first_reading_validates_by_its_basis_and_occurrences",
                            "basis of the first reading (words the strict reading does not validate)")):
            per = rare.get(key) or {}
            L.extend(table([title] + [f"occurrences: {b}" for b in buckets],
                           [[basis] + [c.get(b, 0) for b in buckets] for basis, c in sorted(per.items())],
                           right=tuple(range(1, len(buckets) + 1)), compare=False))
    L.extend(table(["band of the first reading -> band of the strict reading", "words"],
                   sorted((strict.get("band_of_the_first_reading_to_band_of_the_strict_reading") or {}).items()),
                   right=(1,), compare=False))
    kept = get(out, "rows_the_strict_reading_would_keep") or {}
    L.extend(table(["list", "rows", "of these, rows the strict reading validates"],
                   [(k, (get(out, "rows") or {}).get(k), v) for k, v in kept.items()], right=(1, 2), compare=False))
    prod = get(out, "production") or {}
    ps = prod.get("strict_reading") or {}
    add("The production list (`production-cleared.tsv.gz`): the larger list is every row, the cleared list the rows "
        "whose distribution is `eligible`.")
    add("")
    first_rows = {"larger": get(prod, "rows"), "cleared": get(prod, "by_distribution", "eligible")}
    L.extend(table(["production list", "rows, first reading", "rows, strict reading"],
                   [(k, first_rows[k], (ps.get("rows") or {}).get(k)) for k in ("larger", "cleared")],
                   right=(1, 2), compare=False))
    L.extend(table(["strict_note of a row of the production list", "rows"],
                   sorted((ps.get("rows_by_strict_note") or {}).items()), right=(1,), compare=False))
    for k, v in sorted((ps.get("strict_note") or {}).items()):
        add(f"- `{k}`: {v}")
    add("")
    L.extend(table(["rows the strict reading validates that lean on a row it does not", "rows"],
                   sorted((ps.get("rows_that_lean_on_a_row_outside_it") or {}).items()), right=(1,), compare=False))
    order = ("all", "all/strict", "cleared", "cleared/strict")
    for lst in ("larger", "cleared"):
        a, b = (prod.get("by_tier_variant") or {}).get(lst) or {}, (ps.get("by_tier_variant") or {}).get(lst) or {}
        names = sorted({k for per in (a, b) for v in per.values() for k in (v.get("by_tier") or {})})
        for title, per in (("first reading", a), ("strict reading", b)):
            L.extend(table([f"tier ({lst} list, {title})", "all sources", "all sources, strict", "cleared sources",
                            "cleared sources, strict"],
                           [[k] + [(per.get(v, {}).get("by_tier") or {}).get(k, 0) for v in order] for k in names]
                           + [["offered"] + [per.get(v, {}).get("offered") for v in order]],
                           right=(1, 2, 3, 4), compare=False))
    add("In the tier tables `strict` is the tier column that stores a doubted spelling as UNVERIFIED; it is not the "
        "strict reading of the validity.")
    add("")
    cs = get(cov, "strict_reading")
    if isinstance(cs, dict):
        tc, ts = get(cov, "token_coverage") or {}, cs.get("token_coverage") or {}
        add("Coverage of development text (word tokens; text the lists have partly seen; not typing accuracy and "
            "not voice accuracy):")
        add("")
        L.extend(table(["set", "words found, first reading", "share of tokens, first reading",
                        "words found, strict reading", "share of tokens, strict reading"],
                       [(s, (tc.get(s) or {}).get("types_found_in_dev_text"), pct((tc.get(s) or {}).get("all_dev_text")),
                         v.get("types_found_in_dev_text"), pct(v.get("all_dev_text"))) for s, v in ts.items()],
                       right=(1, 2, 3, 4), compare=False))
        sw, ss = get(cov, "size_sweep") or {}, cs.get("size_sweep") or {}
        sizes = [str(k) for k in (sw.get("sizes") or [])]
        for name in sw.get("lists") or []:
            a, b = sw.get(name) or {}, ss.get(name) or {}
            L.extend(table([f"size ({name})", "rows, first reading", "share of tokens, first reading",
                            "rows, strict reading", "share of tokens, strict reading"],
                           [(k, (a.get(k) or {}).get("rows"), pct((a.get(k) or {}).get("token_coverage")),
                             (b.get(k) or {}).get("rows"), pct((b.get(k) or {}).get("token_coverage")))
                            for k in sizes if isinstance(a.get(k), dict)], right=(1, 2, 3, 4), compare=False))
    ns = get(neg, "strict_reading")
    if isinstance(ns, dict):
        sets, sets_s = get(neg, "sets") or {}, ns.get("sets") or {}
        gates = sorted({g for name in READINGS_LABELS for g in ((sets.get(name) or {}).get("passed") or {})})
        add("Labelled words (agreements of language models, not a linguist's list) that pass each gate, first "
            "reading / strict reading. `production` is the larger production list.")
        add("")
        def both(name: str, g: str) -> str:
            a = ((sets.get(name) or {}).get("passed") or {}).get(g)
            b = ((sets_s.get(name) or {}).get("passed") or {}).get(g)
            return f"{n(a.get('k')) if isinstance(a, dict) else NM} / {n(b.get('k')) if isinstance(b, dict) else NM}"
        L.extend(table(["gate"] + [f"{name} (of {n((sets.get(name) or {}).get('candidates'))})"
                                   for name in READINGS_LABELS],
                       [[g] + [both(name, g) for name in READINGS_LABELS] for g in gates],
                       right=(1, 2, 3), compare=False))
        behind = ns.get("labelled_words_in_the_production_list_by_route_and_curated_documents") or {}
        L.extend(table(["label: basis of the first reading / documents inside curated sources",
                        "labelled words in the larger production list"],
                       [(f"{name}: {k}", c) for name in READINGS_LABELS for k, c in sorted((behind.get(name) or {}).items())],
                       right=(1,), compare=False))
    alternatives(st, L)
    steps(st, L)


ALT_ROWS = (("accepted", "accepted alternative: a rule accepts the spelling beside another"),
            ("candidate", "candidate for an accepted alternative: the rarer spelling, different in a named class only"),
            ("weaker", "rarer spelling, different in another class too"),
            ("open", "open pair: no rule decides and no spelling is far ahead"),
            ("mistake", "confirmed mistake: a rule or the engine names it"))


ALT_KIND_ROWS = 40


def alternatives(st: Dict[str, Dict[str, object]], L: List[str]) -> None:
    """Section 22: accepted alternatives, open pairs and confirmed mistakes (run r3d and later)."""
    alt = get(st["properties"], "spelling_alternatives")
    if not isinstance(alt, dict):
        return
    add = L.append
    add("## 22. Accepted alternative spellings, open pairs and confirmed mistakes")
    add("")
    add("The column `spelling_alternative` says where a spelling stands. Named classes: "
        f"{', '.join(alt.get('classes') or [])} (the nasal sign, vowel length, ba/va, the sibilants, a final "
        "halanta). The column `spelling` is unchanged: a candidate still has the level `weaker-variant` there, "
        "so it is not a row of the production list and `aliases.tsv` still points from it to the most used "
        "spelling. Whether it should be recognised and left uncorrected is a decision for the build.")
    add("")
    words = alt.get("words") or {}
    levels = sorted({k for c in words.values() for k in c if k not in ("words", "validated_first", "validated_strict")})
    L.extend(table(["spelling_alternative", "words", "validated, first reading", "validated, strict reading"]
                   + [f"level {k}" for k in levels],
                   [[f"{key}: {title}", (words.get(key) or {}).get("words", 0), (words.get(key) or {}).get("validated_first", 0),
                     (words.get(key) or {}).get("validated_strict", 0)] + [(words.get(key) or {}).get(k, 0) for k in levels]
                    for key, title in ALT_ROWS], right=tuple(range(1, 4 + len(levels))), compare=False))
    kinds = alt.get("weaker_spellings_by_the_classes_that_separate_them_from_the_widest_spelling") or {}
    L.extend(table([f"weaker spelling: classes that separate it from the widest spelling of its cluster (the "
                    f"{min(len(kinds), ALT_KIND_ROWS)} largest of {len(kinds)} rows)", "words"],
                   sorted(kinds.items(), key=lambda kv: (-kv[1], kv[0]))[:ALT_KIND_ROWS], right=(1,), compare=False))
    by = get(st["outputs"], "aliases", "by_kind_spelling_level_and_spelling_alternative") or {}
    L.extend(table(["alias rows: kind / spelling level of the input / spelling_alternative of the input", "rows"],
                   sorted(by.items()), right=(1,), compare=False))
    add(f"What would decide: {alt.get('what_would_decide') or NM}.")
    add("")


LEVEL_MOVE_ROWS = 30
ELIGIBLE_ROWS = 30


def share(d: object) -> str:
    """'41.2% (33.0% to 49.4%, n=120)' from a stratified estimate, else NOT_MEASURED."""
    if not isinstance(d, dict) or not isinstance(d.get("share"), (int, float)):
        return NM
    lo, hi = d["interval95"]
    return f"{100 * d['share']:.1f}% ({100 * lo:.1f}% to {100 * hi:.1f}%, n={d['reviewed']})"


def steps(st: Dict[str, Dict[str, object]], L: List[str]) -> None:
    """Section 23: the rules of the strict reading one at a time, the revised spelling step and the
    eligibilities (run r3e and later)."""
    prop, cov, sample = st["properties"], st["coverage"], st["sample"]
    by = get(prop, "strict_steps")
    if not isinstance(by, dict):
        return
    add = L.append
    add("## 23. The rules of the strict reading one at a time, the revised spelling and what a build may do with a word")
    add("")
    add("The column `strict_steps` holds one letter per reading (h high, v valid, - neither), in the order of the "
        "table below; the last reading is the strict reading of this run (`validity_band_strict`). The first reading "
        "and its columns did not change. A word a reading does not validate keeps its row and its evidence.")
    add("")
    names = by.get("steps") or []
    L.extend(table(["reading", "what it asks"], [(s, (by.get("what") or {}).get(s, NM)) for s in names], compare=False))
    per = by.get("by_step") or {}
    L.extend(table(["reading", "validated words", "of them with one occurrence", "words that lose the band of r3d",
                    "rows of the larger list kept", "rows of the cleared list kept", "offered rows of the larger list kept",
                    "words kept that are no row of the list"],
                   [(s, (per.get(s) or {}).get("validated_words", 0),
                     (per.get(s) or {}).get("validated_words_with_one_occurrence", 0),
                     (per.get(s) or {}).get("words_that_lose_the_band_of_r3d", 0),
                     (per.get(s) or {}).get("rows_of_the_larger_list_kept", 0),
                     (per.get(s) or {}).get("rows_of_the_cleared_list_kept", 0),
                     (per.get(s) or {}).get("offered_rows_of_the_larger_list_kept", 0),
                     (per.get(s) or {}).get("words_kept_that_are_no_row_of_the_list", 0)) for s in names],
                   right=tuple(range(1, 8))))
    lost = by.get("words_that_lose_the_band_of_r3d_by_their_basis_in_the_first_reading") or {}
    routes = sorted({r for c in lost.values() for r in c})
    if routes:
        L.extend(table(["words that lose the band of r3d, by their route in the first reading"] + list(lost),
                       [[r] + [(lost.get(s) or {}).get(r, 0) for s in lost] for r in routes],
                       right=tuple(range(1, 1 + len(lost)))))
    labelled = by.get("labelled_words_by_step") or {}
    labels = sorted({lab for c in labelled.values() for lab in c})
    add(f"Labelled words. {by.get('labels') or NM}. The cut-offs of the revised spelling step were set on counts over "
        "these words, so every number of this table is in-sample. Each cell: rows of the larger list the reading "
        "keeps / of them offered.")
    add("")
    L.extend(table(["reading"] + [f"label {lab} ({(labelled.get(names[0]) or {}).get(lab, {}).get('words', 0)} words)"
                                  for lab in labels] if names else ["reading"],
                   [[s] + [f"{(labelled.get(s) or {}).get(lab, {}).get('in_the_larger_list', 0)} / "
                           f"{(labelled.get(s) or {}).get(lab, {}).get('offered', 0)}" for lab in labels] for s in names],
                   right=tuple(range(1, 1 + len(labels)))))
    steps_cov = get(cov, "strict_steps")
    if isinstance(steps_cov, dict):
        order = steps_cov.get("order_of_readings") or []
        add("Development-text coverage under each reading (a share of development tokens that are words of the "
            "list; not typing accuracy and not voice accuracy). Exact token counts per file are in the coverage "
            "statistics.")
        add("")
        L.extend(table(["reading", "recognition, cleared list", "suggestion, cleared list", "recognition, larger list",
                        "suggestion, larger list"],
                       [(s, pct(get(steps_cov, "cleared", "recognition/" + s, "all_dev_text")),
                         pct(get(steps_cov, "cleared", "suggestion/" + s, "all_dev_text")),
                         pct(get(steps_cov, "larger", "recognition/" + s, "all_dev_text")),
                         pct(get(steps_cov, "larger", "suggestion/" + s, "all_dev_text"))) for s in order],
                       right=(1, 2, 3, 4)))
        sets = [x for x in steps_cov.get("order_of_sets") or [] if "/" not in x]
        L.extend(table(["set read from the eligibility columns", "dev types, cleared", "coverage, cleared",
                        "dev types, larger", "coverage, larger"],
                       [(x, get(steps_cov, "cleared", x, "dev_types"), pct(get(steps_cov, "cleared", x, "all_dev_text")),
                         get(steps_cov, "larger", x, "dev_types"), pct(get(steps_cov, "larger", x, "all_dev_text")))
                        for x in sets], right=(1, 2, 3, 4)))
    else:
        add("Development-text coverage under each reading: " + NM + ".")
        add("")
    rev = get(prop, "revised_spelling") or {}
    add("The revised spelling step (`spelling_strict`, `standard_form`, `spelling_revision`). Rulings read: "
        + ("; ".join(f"{r.get('rule')} ({r.get('source')})" for r in rev.get("rulings") or []) or NM)
        + f". Cut-offs: {n(rev.get('cutoffs')) if rev.get('cutoffs') else NM}.")
    add("")
    by_rev = rev.get("words_by_revision") or {}
    L.extend(table(["revision", "words", "validated, first reading", "validated, strict reading",
                    "rows of the larger list", "labels of the labelled words among them"],
                   [(k, v.get("words", 0), v.get("validated_first", 0), v.get("validated_strict", 0),
                     v.get("rows_of_the_larger_list", 0),
                     ", ".join(f"{x[6:]} {v[x]}" for x in sorted(v) if x.startswith("label ")) or "-")
                    for k, v in sorted(by_rev.items())], right=(1, 2, 3, 4)))
    moves = rev.get("level_of_the_first_reading_to_revised_level") or {}
    L.extend(table([f"level of the first reading -> revised level (the {min(len(moves), LEVEL_MOVE_ROWS)} largest of "
                    f"{len(moves)} rows)", "words"], list(moves.items())[:LEVEL_MOVE_ROWS], right=(1,)))
    pairs = rev.get("colloquial_pairs")
    add(f"Pairs of as-spoken and standard form: {n(pairs) if pairs else NM}.")
    add("")
    orth = get(prop, "orthography", "words") or {}
    L.extend(table(["orthography", "words", "validated, strict reading", "rows of the larger list", "with a standard form"],
                   [(k, v.get("words", 0), v.get("validated_strict", 0), v.get("rows_of_the_larger_list", 0),
                     v.get("with_a_standard_form", 0)) for k, v in orth.items()], right=(1, 2, 3, 4)))
    without = get(prop, "orthography", "kinds_without_a_source") or {}
    for kind, why in sorted(without.items()):
        add(f"`{kind}`: {why}.")
        add("")
    elig = get(prop, "eligibility") or {}
    words = elig.get("words") or {}
    L.extend(table(["property / value", "words"],
                   [(f"{k} / {value}", c) for k in ("recognition", "suggestion", "correction")
                    for value, c in sorted((words.get(k) or {}).items())], right=(1,)))
    rows = elig.get("eligible_rows_by_recognition_suggestion_and_correction") or {}
    L.extend(table([f"eligible words by list membership, recognition, suggestion and correction (the "
                    f"{min(len(rows), ELIGIBLE_ROWS)} largest of {len(rows)} rows)", "words"],
                   list(rows.items())[:ELIGIBLE_ROWS], right=(1,)))
    added = get(st["outputs"], "recognition_added") or {}
    add(f"`recognition-added.tsv.gz`: {n(added.get('rows')) if added else NM} words a build may recognise that are no "
        f"row of the production list. {n(added.get('by_recognition_and_orthography')) if added else ''}")
    add("")
    readings = get(st["outputs"], "readings")
    if isinstance(readings, dict):
        rec, sug, cor = (readings.get(k) or {} for k in ("recognition", "suggestion", "corrections"))
        offered = sug.get("rows_with_an_offered_tier_by_suggestion") or {}
        apply = cor.get("by_apply") or {}

        def cover(lst: str, key: str) -> str:
            return pct(get(cov, "strict_steps", lst, key, "all_dev_text"))

        def upto(*values: str) -> int:
            return sum(int(offered.get(v, 0)) for v in values)

        add("The two readings as files. A build recognises by the broader reading and suggests and corrects by the "
            "strict one (owner decision of 2026-12-25). Coverage is the share of development tokens that are words "
            "of the set; it is not typing accuracy and not voice accuracy. The rows counted are those of the "
            "larger list; the cleared list is the rows whose `distribution` is `eligible`.")
        add("")
        L.extend(table(["purpose", "file and rows", "rows", "coverage, cleared list", "coverage, larger list"], [
            ("recognise a typed word", "`reading-recognition.tsv.gz`, every row", rec.get("rows", NM),
             cover("cleared", "recognition_yes_or_candidate"), cover("larger", "recognition_yes_or_candidate")),
            ("suggest a word", "`reading-suggestion.tsv.gz`, `suggestion` yes and an offered tier", upto("yes"),
             cover("cleared", "suggestion_yes"), cover("larger", "suggestion_yes")),
            ("the same, accepted alternatives after their standard form", "the same file, `suggestion` yes or secondary",
             upto("yes", "secondary"), cover("cleared", "suggestion_yes_or_secondary"),
             cover("larger", "suggestion_yes_or_secondary")),
            ("the same, open spellings as well", "the same file, every row with an offered tier",
             upto("yes", "secondary", "doubted"), cover("cleared", "suggestion_yes_secondary_or_doubted"),
             cover("larger", "suggestion_yes_secondary_or_doubted")),
            ("correct a word unasked", "`reading-corrections.tsv`, `apply` auto", apply.get("auto", 0), "-", "-"),
            ("name the standard form in an explicit check", "`reading-corrections.tsv`, `apply` explicit",
             apply.get("explicit", 0), "-", "-"),
            ("show another spelling beside a candidate, never applied", "`reading-corrections.tsv`, `apply` offer",
             apply.get("offer", 0), "-", "-"),
        ], right=(2, 3, 4), compare=False))
        add(f"`reading-recognition.tsv.gz` by recognition: {n(rec.get('by_recognition'))}; by orthography: "
            f"{n(rec.get('by_orthography'))}; rows with a standard form, by orthography: "
            f"{n(rec.get('with_a_standard_form_by_orthography'))}. `reading-suggestion.tsv.gz` by suggestion: "
            f"{n(sug.get('by_suggestion'))}. Alias rows left out of `reading-corrections.tsv` because the strict "
            "reading does not make their preferred form a target: "
            f"{n(cor.get('alias_rows_left_out_because_the_strict_reading_does_not_make_the_preferred_form_a_target'))}.")
        add("")
    drawn, review = get(sample, "dropped_drawn"), get(sample, "dropped_review") or {}
    if not isinstance(drawn, dict):
        add("Sample of the words the strict reading drops: " + NM + ".")
        add("")
        return
    add(f"Sample of the words the strict reading drops. {n(drawn.get('words_dropped'))} words are validated by the "
        f"first reading and not by the strict reading; {n(drawn.get('words_drawn'))} were drawn by hash from "
        f"{len(drawn.get('stratum_sizes') or {})} strata ({drawn.get('strata')}), a stratum's share of "
        f"{n(drawn.get('target'))} words and never fewer than {n(drawn.get('floor_per_stratum'))}. Judges: "
        f"{n(review.get('judges')) if review.get('judges') else NM}. A judge whose name starts with `ai` is a language "
        "model: the shares are that model's judgement, not a linguist's, and no label of it is stored as verified. "
        "The sample is `samples/dropped-sample.tsv`, the review `samples/dropped-review.tsv`; a person can review the "
        "same file.")
    add("")
    if "all_dropped_words" not in review:
        add("Review: " + NM + " (no review file beside the sample).")
        add("")
        return
    add(f"Estimator: {review.get('estimator')}.")
    add("")

    def rows_of(title: str, parts: Dict[str, object]) -> List[List[object]]:
        return [[f"{title}: {k}", v.get("words", 0), share(v.get("valid")), share(v.get("misspelling")),
                 share(v.get("invalid")), share(v.get("undecided"))] for k, v in parts.items()]

    body_rows = rows_of("all", {"dropped words": review["all_dropped_words"]})
    for title, key in (("dropped by", "by_reading_that_drops"), ("route", "by_route_of_the_first_reading"),
                       ("frequency", "by_frequency")):
        body_rows += rows_of(title, review.get(key) or {})
    L.extend(table(["dropped words", "words", "valid", "misspelling", "invalid", "undecided"], body_rows, right=(1,),
                   compare=False))
    lists = review.get("valid_share_by_list_of_the_first_reading") or {}
    L.extend(table(["list of the first reading the dropped word is a row of", "dropped words of the list", "valid"],
                   [(k, v.get("words_of_the_list_among_the_dropped", 0), share(v)) for k, v in lists.items()],
                   right=(1,), compare=False))
