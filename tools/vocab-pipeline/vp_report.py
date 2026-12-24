#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""The Markdown report of a run, written from the stage statistics only.

Every number in the report is read from ``work/vocab-pipeline/runs/<id>/stats/<stage>.json``
(the same numbers are in ``MANIFEST.json``). A figure that no stage measured is printed as
``NOT_MEASURED``. Text that is a judgement and not a count is read from ``report-notes.md`` in
the run's work folder, when the person or model that made the run wrote one.
"""

from __future__ import annotations

from typing import Dict, List, Sequence

import vp_common as vc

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


def table(headers: Sequence[str], rows: Sequence[Sequence[object]], right: Sequence[int] = ()) -> List[str]:
    out = ["| " + " | ".join(headers) + " |",
           "|" + "|".join("---:" if i in right else "---" for i in range(len(headers))) + "|"]
    for r in rows:
        out.append("| " + " | ".join(n(c) if not isinstance(c, str) else c for c in r) + " |")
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


def run_stage(run: vc.Run) -> Dict[str, object]:
    st = {name: run.read_stats(name) for name in (
        "registry", "normalize", "attest", "morph", "variants", "neighbours", "rules", "context", "categories",
        "frequency", "fit", "properties", "outputs", "evaluate", "negatives", "sample", "coverage")}
    L: List[str] = []
    add = L.append
    add(f"# Vocabulary consolidation, run `{run.id}`")
    add("")
    add(f"Code commit `{vc.git_commit()}` (code fingerprint `{vc.code_fingerprint()}`). Files: "
        f"`{run.out}`. Every number below is read from the stage statistics of this run, which are also in "
        "`MANIFEST.json`. Anything not measured is written `NOT_MEASURED`. Labels and reviews named here are "
        "judgements of language models unless a judge is called `human`; none is a linguist's verification.")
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
    L.extend(table(["rule", "skill section", "why not"], [(r["rule"], r["cite"], r["why"]) for r in (get(rules, "not_encoded") or [])]))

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
    L.extend(table(["evidence", "weight", "what it measures"], [(f, w, what.get(f, "")) for f, w in zip(feats, weights)], right=(1,)))
    add("The score alone, on the two parts (precision and recall with 95% Wilson intervals):")
    add("")
    srows = []
    for part in ("fit_part", "held_out_part", "fit_part_sampled_rows", "held_out_part_sampled_rows"):
        for t in ("valid", "high"):
            m = get(fit, part, t) or {}
            srows.append((part.replace("_", " "), t, m.get("threshold"), rate(m.get("precision")), rate(m.get("recall")),
                          rate(m.get("specificity"))))
    L.extend(table(["part", "threshold", "score", "precision", "recall", "invalid words left out"], srows))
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
    L.extend(table(["labelled words", "gate", "precision", "recall", "negatives left out"], grows))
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
    gates = ("validated", "validated_spelling_not_flagged", "production", "suggestion", "suggestion_common_only")
    sets = get(neg, "sets") or {}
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
    L.extend(table(["set", "words"], [
        ("recognition set (every row of `production-cleared.tsv.gz`)", get(prod, "recognition_set")),
        ("suggestion set, trusted everywhere (COMMON, INFLECTED, PROPER_NOUN; all in the stricter band)", get(prod, "suggestion_set_trusted_everywhere")),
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
    return {"report": str(path), "lines": len(L)}
