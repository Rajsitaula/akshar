#!/usr/bin/env python3
# Copyright 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Markdown rendering of voice benchmark reports and the cross-dataset comparison."""

from __future__ import annotations

from typing import Any, Iterable, List, Optional, Sequence

NOT_MEASURED = "NOT_MEASURED"
NO_DATA = "NO_DATA (n=0)"


def pct(value: Any) -> str:
    if value is None or isinstance(value, str):
        return NOT_MEASURED
    return f"{100 * value:.2f}%"


def points(value: Any) -> str:
    return NOT_MEASURED if value is None else f"{100 * value:+.2f}"


def interval(ci: Optional[dict], signed: bool = False) -> str:
    if not ci:
        return "n/a"
    form = points if signed else pct
    return f"{form(ci['low'])} to {form(ci['high'])}"


def cell(value: Any) -> str:
    return str(value).replace("|", "\\|").replace("\n", " ")


def table(header: Sequence[str], rows: Iterable[Sequence[Any]]) -> List[str]:
    lines = ["| " + " | ".join(header) + " |", "|" + " --- |" * len(header)]
    lines += ["| " + " | ".join(cell(v) for v in row) + " |" for row in rows]
    return lines + [""]


def view_wer(stage: dict, name: str) -> str:
    view = stage["views"][name]
    return "n/a" if isinstance(view, str) else pct(view["wer"]["wer"])


def view_sections(stages: dict) -> List[str]:
    def applicable(name: str) -> dict:
        return {n: s["views"][name] for n, s in stages.items()
                if not isinstance(s["views"][name], str)}

    def rescues(views: dict) -> List[str]:
        rows = [(n, r["reference"], r["hypothesis"], r["matches"], r["word_errors_removed"])
                for n, v in views.items() for r in v["by_variant"]]
        return table(("Stage", "Reference", "Hypothesis", "Matches", "Errors removed"), rows) \
            if rows else []

    out: List[str] = []
    variants = applicable("normalized+variants")
    if variants:
        out += ["## Accepted spelling variants", "",
                "What `normalized+variants` counted as correct, per utterance variant.", ""]
        out += table(("Stage", "WER", "95% CI", "CER", "Variant matches", "Word errors removed"),
                     [(n, pct(v["wer"]["wer"]), interval(v["wer"]["ci95"]), pct(v["cer"]["cer"]),
                       v["variant_matches"], v["word_errors_removed"])
                      for n, v in variants.items()])
        out += rescues(variants)
    won = ("Text won", "Spoken won", "Tie (text used)", "No spoken reference")
    spoken = applicable("normalized+spoken")
    if spoken:
        out += ["## Spoken references", "",
                "`normalized+spoken` uses the reference (written or read aloud) with fewer word "
                "errors. It is not a headline view.", ""]
        out += table(("Stage", "WER", "CER", *won),
                     [(n, pct(v["wer"]["wer"]), pct(v["cer"]["cer"]),
                       *v["reference_used"].values()) for n, v in spoken.items()])
    combined = applicable("normalized+variants+spoken")
    if combined:
        out += ["## Variants and spoken references combined", "",
                "`normalized+variants+spoken` accepts the utterance's variants against both "
                "references. It is not a headline view.", ""]
        out += table(("Stage", "WER", "95% CI", "CER", "Variant matches", "Word errors removed",
                      *won),
                     [(n, pct(v["wer"]["wer"]), interval(v["wer"]["ci95"]), pct(v["cer"]["cer"]),
                       v["variant_matches"], v["word_errors_removed"],
                       *v["reference_used"].values()) for n, v in combined.items()])
        out += rescues(combined)
    return out


def markdown(report: dict) -> str:
    scorer, corpus, stages = report["scorer"], report["corpus"], report["stages"]
    out = ["# Voice typing benchmark report", ""]
    out += [f"Scorer {scorer['version']}, normalisation {scorer['normalization_version']} "
            f"(fingerprint `{scorer['normalization_fingerprint'][:12]}`), bootstrap seed "
            f"{scorer['bootstrap']['seed']}, {scorer['bootstrap']['resamples']} resamples.", ""]
    out += table(("Input file", "Utterances", "SHA-256"),
                 [(i["file"], i["utterances"], f"`{i['sha256'][:12]}`") for i in report["inputs"]])
    words = corpus["reference_words"]
    excluded = ", ".join(f"{k}: {v}" for k, v in corpus["excluded"].items()) or "none"
    out += ["## What was scored", ""]
    out += table(("Item", "Value"), [
        ("Utterances scored", corpus["utterances"]),
        ("Distinct prompts", corpus["distinct_prompts"]),
        ("Excluded", f"{corpus['excluded_total']} ({excluded})"),
        ("Reference words (strict / normalised)", f"{words['strict']} / {words['normalized']}"),
        ("Speakers", corpus["speakers"]),
        ("Audio seconds", corpus["audio_sec"]),
        ("Datasets and splits", ", ".join(corpus["splits"])),
        ("References containing digits", corpus["number_bearing_references"]),
        ("Reference set SHA-256", f"`{corpus['reference_sha256'][:12]}`"),
    ])
    if corpus["number_bearing_references"]:
        out += ["Known limitation: digits and number words are not equated. A correct spoken "
                "number written the other way counts as an error. See the view without "
                "number-bearing references below.", ""]

    out += ["## Headline: all views side by side", "",
            f"Headline view for this set: `{report['headline_view']}`. Strict is always shown.", ""]
    rows = []
    for name, stage in stages.items():
        strict = stage["profiles"]["strict"]
        normal = stage["profiles"]["normalized"]
        rows.append((name, stage["utterances"], stage["missing"],
                     pct(strict["wer"]["wer"]), pct(normal["wer"]["wer"]),
                     view_wer(stage, "normalized+variants"), view_wer(stage, "normalized+spoken"),
                     view_wer(stage, "normalized+variants+spoken"),
                     interval(normal["wer"]["ci95"]), pct(strict["cer"]["cer"]),
                     pct(normal["cer"]["cer"]), interval(normal["cer"]["ci95"]),
                     pct(normal["sentence_exact"]["rate"])))
    out += table(("Stage", "n", "Missing", "WER strict", "WER norm.", "WER norm.+variants",
                  "WER norm.+spoken", "WER norm.+variants+spoken", "WER norm. 95% CI",
                  "CER strict", "CER norm.", "CER norm. 95% CI", "Exact sentence norm."), rows)
    out += ["CER is computed with all spaces removed.", ""]

    out += view_sections(stages)

    out += ["## Error counts", ""]
    rows = []
    for name, stage in stages.items():
        for profile in ("strict", "normalized"):
            wer = stage["profiles"][profile]["wer"]
            cer = stage["profiles"][profile]["cer"]
            rows.append((name, profile, wer["substitutions"], wer["insertions"],
                         wer["deletions"], wer["reference_units"],
                         pct(wer["mean_utterance_wer"]), cer["substitutions"],
                         cer["insertions"], cer["deletions"], cer["reference_units"]))
    out += table(("Stage", "Profile", "Word S", "Word I", "Word D", "Words",
                  "Mean per-utterance WER", "Char S", "Char I", "Char D", "Chars"), rows)

    out += ["## Other views (none of these is the headline)", ""]
    rows = []
    for name, stage in stages.items():
        view = stage["dataset_reference_view"]
        plain = stage["excluding_number_references"]
        rows.append((
            name, pct(stage["profiles"]["lenient_orthography"]["wer"]["wer"]),
            pct(view["wer"]["wer"]) if view != NOT_MEASURED else NOT_MEASURED,
            pct(plain["profile"]["wer"]["wer"]) if plain["profile"] != NOT_MEASURED
            else NOT_MEASURED, plain["excluded"], stage["empty_hypotheses"]))
    out += table(("Stage", "Lenient orthography WER (diagnosis only)",
                  "Strict WER against the dataset's normalised reference",
                  "Norm. WER without number references", "Number references left out",
                  "Empty hypotheses"), rows)
    audit = corpus["dataset_reference_audit"]
    if audit != NOT_MEASURED:
        out += [f"Reference audit: our normalisation of the raw reference differs from our "
                f"normalisation of the dataset's normalised reference in "
                f"{audit['disagreements']} of {audit['compared']} utterances.", ""]

    out += ["## Word boundaries", ""]
    out += table(
        ("Stage", "Boundary accuracy", "Joins", "Splits", "Only spaces differ",
         "WER norm.", "WER if boundaries free", "Points due to boundaries"),
        [(name, pct(b["word_boundary_accuracy"]), b["join_events"], b["split_events"],
          b["utterances_differing_only_in_spaces"],
          pct(stage["profiles"]["normalized"]["wer"]["wer"]), pct(b["wer_if_boundaries_free"]),
          points(b["wer_points_due_to_boundaries"]))
         for name, stage in stages.items() for b in [stage["word_boundaries"]]])

    out += ["## Spelling proxies", "",
            "These are proxies. Grammatical correctness is NOT_MEASURED (needs human rating).", ""]
    rows = []
    for name, stage in stages.items():
        spelling = stage["spelling"]
        listed = spelling["word_list"]
        if listed == NOT_MEASURED:
            rows.append((name, NOT_MEASURED, NOT_MEASURED, NOT_MEASURED, NOT_MEASURED))
        else:
            kinds = listed["substitutions_by_kind"]
            rows.append((name, pct(listed["non_word_rate"]), pct(listed["reference_words_in_list"]),
                         pct(kinds["non_word_error"]["share"]),
                         pct(kinds["real_word_error"]["share"])))
    out += table(("Stage", "Non-word rate", "Reference words in list",
                  "Substitutions that are non-words", "Substitutions that are real words"), rows)
    categories = sorted({c for s in stages.values() for c in s["spelling"]["near_miss_proxies"]})
    out += table(("Near-miss category (share of substitutions)", *stages), [
        (c, *[f"{s['spelling']['near_miss_proxies'].get(c, {}).get('count', 0)} "
              f"({pct(s['spelling']['near_miss_proxies'].get(c, {}).get('share', 0.0))})"
              for s in stages.values()]) for c in categories])

    out += ["## Unicode", ""]
    out += table(
        ("Stage", "Unicode accuracy", "NFC only", "Zero width only", "Mark order",
         "Hypothesis words not NFC"),
        [(name, pct(u["unicode_accuracy"]), *u["code_point_only_differences"].values(),
          u["hypothesis_words_not_nfc"])
         for name, stage in stages.items() for u in [stage["unicode"]]])

    out += ["## Punctuation (scored apart from words)", ""]
    rows = []
    for name, stage in stages.items():
        block = stage["punctuation"]
        if isinstance(block, str):
            continue
        if block["marks"] != NOT_MEASURED:
            for mark, score in (*block["marks"].items(), ("all", block["all_marks"])):
                rows.append((name, mark, score["reference"], pct(score["precision"]),
                             pct(score["recall"]), pct(score["f1"])))
        out += [f"Stage `{name}`: {block['utterances_scored']} utterances with punctuated "
                f"references, {block['utterances_with_unpunctuated_reference']} without "
                f"({block['marks_added_to_unpunctuated_references']} marks added to those), "
                f"{block['doubled_punctuation_runs']} doubled-punctuation runs.", ""]
    out += table(("Stage", "Mark", "In reference", "Precision", "Recall", "F1"), rows) \
        if rows else [NOT_MEASURED, ""]

    out += ["## Capture, repetition, names and code switching", ""]
    rows = []
    for name, stage in stages.items():
        capture, repeat = stage["capture"], stage["repetition"]
        nouns, code = stage["proper_nouns"], stage["code_switching"]
        rows.append((
            name, pct(capture["first_word"]["capture_rate"]), capture["first_word"]["deleted"],
            pct(capture["last_word"]["capture_rate"]), capture["last_word"]["deleted"],
            f"{repeat['per_100_utterances']:.2f} / {repeat['per_1000_words'] or 0:.2f}",
            NOT_MEASURED if nouns == NOT_MEASURED
            else f"{pct(nouns['recall'])} of {nouns['total']}",
            NOT_MEASURED if code == NOT_MEASURED else
            f"{pct(code['recall'])} of {code['total']} "
            f"(Devanagari instead: {code['devanagari_word_at_that_position']})"))
    out += table(("Stage", "First word", "First deleted", "Last word", "Last deleted",
                  "Repeats per 100 utt / 1000 words", "Proper nouns", "Latin tokens"), rows)
    last = list(stages)[-1]
    failures = [(where.replace("_", " "), f["utterance"], f["expected"], f["got"], f["outcome"])
                for where in ("first_word", "last_word")
                for f in stages[last]["capture"][where]["failures"][:10]]
    if failures:
        out += [f"Capture failures in stage `{last}` (first 10 of each):", ""]
        out += table(("Position", "Utterance", "Expected", "Got", "Outcome"), failures)

    out += ["## What each stage contributes", "",
            "Change in WER is in percentage points; negative is better.", ""]
    rows = []
    for step in report["contributions"]:
        for profile, c in step["profiles"].items():
            u, w = c["utterances"], c["reference_words"]
            rows.append((f"{step['from']} to {step['to']}", profile, c["paired_utterances"],
                         u["improved"], u["worsened"], u["unchanged"], w["fixed"], w["broken"],
                         points(c["wer_change"]), interval(c["wer_change_ci95"], signed=True)))
    out += table(("Step", "Profile", "n", "Improved", "Worsened", "Unchanged", "Words fixed",
                  "Words broken", "WER change", "95% CI"), rows)
    for step in report["contributions"]:
        c = step["profiles"]["normalized"]
        for title, key, columns in (
                ("Harmful edits", "harmful_edits", ("correct_before", "after")),
                ("Fixes", "fixes", ("before", "correct_after"))):
            if c[key]:
                out += [f"{title}, {step['from']} to {step['to']} (normalised, top 10):", ""]
                out += table((*columns, "count", "example"),
                             [(*(row[k] for k in columns), row["count"], row["example"])
                              for row in c[key][:10]])

    out += ["## Breakdowns (normalised WER)", ""]
    for group in ("category", "speaker", "utterance_length", "dataset", "split"):
        title = group.replace("_", " ").capitalize()
        values = sorted({v for s in stages.values() if s["breakdowns"][group] != NOT_MEASURED
                         for v in s["breakdowns"][group]})
        if not values:
            out += [f"{title}: {NOT_MEASURED}", ""]
            continue
        rows = []
        for value in values:
            cells: List[str] = []
            sizes = []
            for stage in stages.values():
                entry = stage["breakdowns"][group].get(value, {}).get("normalized")
                cells.append(pct(entry["wer"]) if entry else NOT_MEASURED)
                sizes.append(entry["utterances"] if entry else 0)
            rows.append((value, max(sizes), *cells))
        out += table((title, "n", *stages), rows)

    out += ["## Timing and resources", ""]
    rows = []
    for key, value in report["timing"].items():
        if isinstance(value, dict) and "p50" in value:
            value = f"p50 {value['p50']:.1f}, p95 {value['p95']:.1f} (n={value['n']})"
        elif isinstance(value, list):
            value = "; ".join(map(str, value))
        rows.append((key, value))
    out += table(("Measure", "Value"), rows)
    out += ["## Normalisation rules", ""]
    out += table(("Rule", "Profiles", "What it does"),
                 [(r["name"], ", ".join(r["profiles"]), r["description"])
                  for r in scorer["rules"]])
    return "\n".join(out)


def _corrected(report: dict) -> Optional[str]:
    return next((s for s in ("punct", "grammar", "boundary") if s in report["stages"]), None)


def _wer(report: dict, stage: Optional[str]) -> str:
    if stage is None or stage not in report["stages"]:
        return NOT_MEASURED
    block = report["stages"][stage]
    profiles = block["profiles"]
    parts = [f"{pct(profiles['normalized']['wer']['wer'])} norm."]
    for name, label in (("normalized+variants", "norm.+variants"),
                        ("normalized+spoken", "norm.+spoken"),
                        ("normalized+variants+spoken", "norm.+variants+spoken")):
        if not isinstance(block["views"][name], str):
            parts.append(f"{pct(block['views'][name]['wer']['wer'])} {label}")
    parts.append(f"{pct(profiles['strict']['wer']['wer'])} strict")
    return f"{' / '.join(parts)} ({stage})"


def _column(report: Optional[dict]) -> List[str]:
    if report is None:
        return [NO_DATA] * 12
    stages, corpus = report["stages"], report["corpus"]
    corrected = _corrected(report)
    final = corrected or ("raw" if "raw" in stages else list(stages)[0])
    block = stages[final]
    cer = block["profiles"]["normalized"]["cer"]["cer"]
    punct_stage = next((s for s in ("punct", "live") if s in stages), None)
    punctuation = NOT_MEASURED
    if punct_stage:
        marks = stages[punct_stage]["punctuation"]["marks"]
        if marks != NOT_MEASURED:
            punctuation = ", ".join(
                f"{m} F1 {pct(v['f1']) if v['reference'] else 'n=0'}" for m, v in marks.items())
            punctuation += f" ({punct_stage})"
    timing = report["timing"]
    latency = NOT_MEASURED
    for key, label in (("offline_compute_ms", "whole clip"), ("live_total_compute_ms", "live")):
        if timing[key] != NOT_MEASURED:
            machine = timing["machine"]
            where = "; ".join(map(str, machine)) if machine != NOT_MEASURED else "machine unknown"
            latency = (f"{label} compute p50 {timing[key]['p50']:.0f} ms, "
                       f"p95 {timing[key]['p95']:.0f} ms ({where})")
            break
    return [
        str(corpus["utterances"]), str(corpus["speakers"]), ", ".join(corpus["splits"]),
        report["headline_view"],
        _wer(report, "raw"), _wer(report, corrected), _wer(report, list(stages)[-1]),
        f"{pct(cer)} ({final})", pct(block["word_boundaries"]["word_boundary_accuracy"]),
        punctuation, latency,
        str(corpus["excluded_total"]),
    ]


def comparison(reports: Sequence[Optional[dict]]) -> str:
    """The table of SPEC-BENCH section 11 for FLEURS, real-world and Android live reports."""
    versions = {r["scorer"]["normalization_fingerprint"] for r in reports if r}
    if len(versions) > 1:
        raise ValueError("reports were scored with different normalisation rules; score again")
    labels = ("Sample count", "Speaker count", "Datasets and splits", "Headline view",
              "Raw model WER",
              "Corrected WER", "Production pipeline WER", "CER", "Word-boundary accuracy",
              "Punctuation accuracy", "Inference latency", "Excluded utterances")
    columns = [_column(r) for r in reports]
    lines = ["# Voice typing comparison", ""]
    lines += table(("Metric", "FLEURS", "Real-world Nepali", "Android live testing"),
                   [(label, *(c[i] for c in columns)) for i, label in enumerate(labels)])
    lines += ["CER and word-boundary accuracy are normalised-profile values of the corrected "
              "stage. Latency from different machines cannot be compared.", ""]
    return "\n".join(lines)
