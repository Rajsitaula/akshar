#!/usr/bin/env python3
# Copyright 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Compare a voice benchmark report with a pinned baseline, and append to metric history.

  voice_regression.py check REPORT.json --baseline BASE.json
  voice_regression.py pin REPORT.json --name NAME --source TEXT --out BASE.json
  voice_regression.py check REPORT.json --baseline BASE.json --append-history H.jsonl \
      --commit SHA

Exit codes: 0 no regression, 1 regression, 2 the report cannot be compared with the baseline.
"""

from __future__ import annotations

import argparse
import datetime
import json
import math
import sys
from pathlib import Path
from typing import Any, Dict, List, Optional, Sequence, Tuple

NOT_MEASURED = "NOT_MEASURED"
BASELINE_SCHEMA = "akshar.voice.baseline/1"
HISTORY_SCHEMA = "akshar.voice.history/1"
RATE_FLOOR = 0.002
CI_FRACTION = 0.25


class Incomparable(ValueError):
    """The report measures something different from what the baseline pinned."""


def lookup(report: dict, path: str) -> Any:
    node: Any = report
    for key in path.split("."):
        if not isinstance(node, dict) or key not in node:
            return NOT_MEASURED
        node = node[key]
    return node


def identity(report: dict) -> dict:
    """What must be identical for two runs to be comparable."""
    lexicon = report["scorer"]["lexicon"]
    return {
        "normalization_version": report["scorer"]["normalization_version"],
        "normalization_fingerprint": report["scorer"]["normalization_fingerprint"],
        "reference_sha256": report["corpus"]["reference_sha256"],
        "utterances": report["corpus"]["utterances"],
        "excluded_total": report["corpus"]["excluded_total"],
        "stage_utterances": {s: v["utterances"] for s, v in report["stages"].items()},
        "lexicon_sha256": NOT_MEASURED if lexicon == NOT_MEASURED else lexicon["sha256"],
    }


def compare(report: dict, baseline: dict) -> Tuple[str, List[str]]:
    if baseline.get("schema") != BASELINE_SCHEMA or not baseline.get("metrics"):
        raise Incomparable(f"baseline must be a non-empty {BASELINE_SCHEMA} file")
    current_identity = identity(report)
    for key, pinned in baseline["identity"].items():
        if current_identity.get(key) != pinned:
            raise Incomparable(
                f"{key} differs: baseline {pinned}, report {current_identity.get(key)}. "
                "The two runs did not score the same thing in the same way.")
    lines = [f"## Voice benchmark: {baseline['name']}", "",
             f"Baseline source: {baseline['source']}", "",
             "| Metric | Baseline | Current | Change | Allowed worsening | Result |",
             "| --- | ---: | ---: | ---: | ---: | --- |"]
    failures: List[str] = []
    for path, rule in baseline["metrics"].items():
        value, tolerance, direction = rule["value"], rule["tolerance"], rule["direction"]
        if direction not in ("lower", "higher") or tolerance < 0:
            raise Incomparable(f"invalid baseline rule for {path}")
        current = lookup(report, path)
        if type(current) not in (int, float) or not math.isfinite(current):
            raise Incomparable(f"{path} is pinned but the report has {current!r}")
        worse = current - value if direction == "lower" else value - current
        # The margin absorbs floating-point error at the edge of the tolerance.
        passed = worse <= tolerance + 1e-9
        if not passed:
            failures.append(f"{path}: {value} to {current} (allowed worsening {tolerance})")
        lines.append(f"| {path} ({direction} is better) | {value:g} | {current:g} | "
                     f"{current - value:+g} | {tolerance:g} | {'pass' if passed else 'FAIL'} |")
    lines.append("")
    return "\n".join(lines), failures


def default_metrics(report: dict, exact: bool = False) -> Dict[str, dict]:
    """Headline metrics of every stage. Tolerance is a quarter of the 95% CI half-width.

    Re-scoring the same audio with the same model and code gives the same numbers, so the
    interval (which describes sampling another set of speakers) is much wider than the noise
    between two runs. ``exact=True`` pins fixtures with no tolerance.
    """
    metrics: Dict[str, dict] = {}

    def add(path: str, direction: str, ci_path: Optional[str] = None) -> None:
        value = lookup(report, path)
        if type(value) not in (int, float):
            return
        tolerance = 0.0
        if not exact:
            interval = lookup(report, ci_path) if ci_path else None
            half = (interval["high"] - interval["low"]) / 2 if isinstance(interval, dict) else 0
            tolerance = round(max(RATE_FLOOR, CI_FRACTION * half), 4)
        metrics[path] = {"value": value, "tolerance": tolerance, "direction": direction}

    for stage in report["stages"]:
        base = f"stages.{stage}"
        for profile in ("strict", "normalized"):
            for unit, name in (("wer", "wer"), ("cer", "cer")):
                block = f"{base}.profiles.{profile}.{unit}"
                add(f"{block}.{name}", "lower", f"{block}.ci95")
        for view in ("normalized+variants", "normalized+variants+spoken"):
            block = f"{base}.views.{view}"
            add(f"{block}.wer.wer", "lower", f"{block}.wer.ci95")
            add(f"{block}.cer.cer", "lower", f"{block}.cer.ci95")
        add(f"{base}.word_boundaries.word_boundary_accuracy", "higher")
        add(f"{base}.capture.first_word.capture_rate", "higher")
        add(f"{base}.capture.last_word.capture_rate", "higher")
        add(f"{base}.repetition.per_1000_words", "lower")
        add(f"{base}.punctuation.all_marks.f1", "higher")
        add(f"{base}.proper_nouns.recall", "higher")
        add(f"{base}.code_switching.recall", "higher")
    # A rate floor of 0.002 is meaningless for a count per 1000 words.
    for path, rule in metrics.items():
        if path.endswith("per_1000_words") and not exact:
            rule["tolerance"] = 1.0
    return metrics


def history_record(report: dict, commit: str, date: str) -> dict:
    infos = report["run_info"] if report["run_info"] != NOT_MEASURED else []

    def from_run(*names: str) -> Any:
        found = sorted({str(i[n]) for i in infos for n in names if n in i})
        return ", ".join(found) if found else NOT_MEASURED

    headline = {
        stage: {f"{unit}_{profile}": block["profiles"][profile][unit][unit]
                for profile in ("strict", "normalized") for unit in ("wer", "cer")}
        for stage, block in report["stages"].items()}
    for stage, block in report["stages"].items():
        for view, values in block.get("views", {}).items():
            if isinstance(values, dict):
                for unit in ("wer", "cer"):
                    headline[stage][f"{unit}_{view}"] = values[unit][unit]
    return {
        "schema": HISTORY_SCHEMA,
        "date": date,
        "commit": commit,
        "datasets": report["corpus"]["splits"],
        "utterances": report["corpus"]["utterances"],
        "dataset_version": from_run("dataset_version"),
        "manifest_version": from_run("manifest_version"),
        "normalization_version": report["scorer"]["normalization_version"],
        "reference_sha256": report["corpus"]["reference_sha256"],
        "model_sha256": from_run("model_sha256"),
        "machine": from_run("machine"),
        "metrics": headline,
    }


def main(argv: Optional[Sequence[str]] = None) -> int:
    parser = argparse.ArgumentParser(description=(__doc__ or "").split("\n")[0])
    commands = parser.add_subparsers(dest="command", required=True)
    check = commands.add_parser("check")
    check.add_argument("report")
    check.add_argument("--baseline", required=True)
    check.add_argument("--append-history", metavar="FILE",
                       help="only for deliberate benchmark runs, never routine CI")
    check.add_argument("--commit")
    check.add_argument("--date")
    pin = commands.add_parser("pin")
    pin.add_argument("report")
    pin.add_argument("--name", required=True)
    pin.add_argument("--source", required=True)
    pin.add_argument("--out", required=True)
    pin.add_argument("--exact", action="store_true", help="zero tolerance, for fixtures")
    args = parser.parse_args(argv)
    try:
        report = json.loads(Path(args.report).read_text(encoding="utf-8"))
        if args.command == "pin":
            baseline = {"schema": BASELINE_SCHEMA, "name": args.name, "source": args.source,
                        "identity": identity(report),
                        "metrics": default_metrics(report, args.exact)}
            Path(args.out).write_text(
                json.dumps(baseline, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
            return 0
        if args.append_history and not args.commit:
            raise Incomparable("--append-history needs --commit")
        baseline = json.loads(Path(args.baseline).read_text(encoding="utf-8"))
        table, failures = compare(report, baseline)
        print(table)
        if args.append_history:
            date = args.date or datetime.datetime.now(datetime.timezone.utc).date().isoformat()
            record = history_record(report, args.commit, date)
            history = Path(args.append_history)
            history.parent.mkdir(parents=True, exist_ok=True)
            with history.open("a", encoding="utf-8") as handle:
                handle.write(json.dumps(record, ensure_ascii=False) + "\n")
    except (Incomparable, KeyError, TypeError, OSError, json.JSONDecodeError) as error:
        print(f"error: {error}", file=sys.stderr)
        return 2
    for failure in failures:
        print(f"REGRESSION {failure}", file=sys.stderr)
    return 1 if failures else 0


if __name__ == "__main__":
    raise SystemExit(main())
