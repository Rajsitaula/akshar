#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Vocabulary validation and consolidation pipeline: one command per stage.

    export AKSHAR_LING_DATA=<data root>  AKSHAR_KTOOLS=<folder of the Kotlin tools>
    python3 -B tools/vocab-pipeline/vocab_pipeline.py <stage> --run-id <id>

Stages, in order: registry, normalize, attest, morph, variants, neighbours, rules, ocr, context,
categories, frequency, fit, properties, outputs, manifest. Afterwards: evaluate, negatives,
sample, overlap, coverage, delta, report.
``all`` runs the stages from ``--from`` to ``--to``, each in a process of its own. With ``--base``
and ``--add-source`` a run adds one source to a finished run. See README.md in this folder.
"""

from __future__ import annotations

import argparse
import importlib
import json
import resource
import subprocess
import sys
from pathlib import Path
import time
from typing import Callable, Dict, List, Optional, Sequence

import vp_common as vc

# stage name -> module (each has run_stage(run, **options) -> stats dict)
STAGES: Dict[str, str] = {
    "registry": "vp_registry",
    "normalize": "vp_normalize",
    "attest": "vp_attest",
    "morph": "vp_morph",
    "variants": "vp_variants",
    "neighbours": "vp_neighbours",
    "rules": "vp_rules",
    "ocr": "vp_ocr",
    "context": "vp_context",
    "categories": "vp_categories",
    "frequency": "vp_frequency",
    "fit": "vp_calibrate",
    "properties": "vp_properties",
    "outputs": "vp_outputs",
    "manifest": "vp_manifest",
}
EXTRA: Dict[str, str] = {
    "evaluate": "vp_evaluate",
    "sample": "vp_sample",
    "negatives": "vp_negatives",
    "overlap": "vp_overlap",
    "delta": "vp_delta",
    "coverage": "vp_coverage",
    "report": "vp_report",
}


def parse_args(argv: Optional[Sequence[str]] = None) -> argparse.Namespace:
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("stage", choices=list(STAGES) + list(EXTRA) + ["all"])
    p.add_argument("--run-id", required=True, help="name of the run folder under vocab/consolidated/")
    p.add_argument("--data-root", help="data root (default: $AKSHAR_LING_DATA)")
    p.add_argument("--force", action="store_true", help="recompute cached per-source tables")
    p.add_argument("--from", dest="first", default="registry", help="first stage of 'all'")
    p.add_argument("--to", dest="last", default="manifest", help="last stage of 'all'")
    p.add_argument("--jar", help="core jar with MorphologyAnalyseCli (stage morph)")
    p.add_argument("--java", help="java binary (stage morph)")
    p.add_argument("--roots", help="list of known roots for the morphology engine (stage morph; default: the pinned "
                                   "open list under work/vocab-pipeline/inputs, else the app's dictionary asset)")
    p.add_argument("--labels", help="extra label files, comma separated (stages fit and evaluate)")
    p.add_argument("--compare", help="an earlier run id whose numbers the report prints beside its own (stage report)")
    p.add_argument("--base", help="a finished run to which this run adds one source: its normalized lists, its "
                                  "attestation table and the morphology cache are reused (give --add-source too)")
    p.add_argument("--add-source", dest="add_source", help="the id of the one source folder a run with --base adds")
    p.add_argument("--model", help="validity model JSON to apply instead of the one fitted in this run (stage properties)")
    return p.parse_args(argv)


def run_one(stage: str, run: vc.Run, args: argparse.Namespace) -> Dict[str, object]:
    module = importlib.import_module({**STAGES, **EXTRA}[stage])
    fn: Callable[..., Dict[str, object]] = module.run_stage
    options = {}
    code = fn.__code__
    for name in ("force", "jar", "java", "model", "roots", "labels", "compare"):
        if name in code.co_varnames[: code.co_argcount + code.co_kwonlyargcount]:
            options[name] = getattr(args, name)
    started = time.time()
    stats = fn(run, **options)
    wall = time.time() - started
    own = resource.getrusage(resource.RUSAGE_SELF).ru_maxrss // 1024
    child = resource.getrusage(resource.RUSAGE_CHILDREN).ru_maxrss // 1024
    (run.work / "timing").mkdir(exist_ok=True)
    vc.write_json(run.work / "timing" / f"{stage}.json", {
        "stage": stage, "wall_seconds": round(wall), "peak_rss_mb_python": own,
        "peak_rss_mb_largest_child": child,
        "note": "measured in the process that ran this stage alone; a child is sort, gzip or the JVM",
    })
    vc.log(f"[{stage}] done in {wall:.0f} s, peak {own} MB (largest child {child} MB)")
    return stats


def main(argv: Optional[Sequence[str]] = None) -> int:
    args = parse_args(argv)
    run = vc.Run(vc.data_root(args.data_root), args.run_id)
    run.ensure()
    if bool(args.base) != bool(args.add_source):
        raise SystemExit("--base and --add-source go together")
    if args.base:
        if args.base == args.run_id:
            raise SystemExit("--base must name another run: a run is never changed in place")
        wanted = {"base": args.base, "add_source": args.add_source}
        if vc.base_of(run) not in (None, wanted):
            raise SystemExit(f"run {args.run_id} was started as {vc.base_of(run)}; use another run id")
        vc.write_json(run.work / "base.json", wanted)
    if args.stage == "all":
        names: List[str] = list(STAGES)
        todo = names[names.index(args.first): names.index(args.last) + 1]
    else:
        todo = [args.stage]
    if len(todo) > 1:
        # One process per stage, so that the peak memory written for a stage is that stage's own.
        base = [sys.executable, "-B", str(Path(__file__).resolve())]
        passed = [a for a in (argv if argv is not None else sys.argv[1:]) if a != "all"]
        for flag in ("--from", "--to"):
            if flag in passed:
                i = passed.index(flag)
                del passed[i:i + 2]
        for stage in todo:
            rc = subprocess.run(base + [stage] + passed).returncode
            if rc != 0:
                sys.stderr.write(f"stage {stage} failed with exit code {rc}\n")
                return rc
        return 0
    for stage in todo:
        stats = run_one(stage, run, args)
        brief = {k: v for k, v in stats.items() if not isinstance(v, (dict, list))}
        sys.stdout.write(json.dumps({stage: brief}, ensure_ascii=False) + "\n")
    return 0


if __name__ == "__main__":
    sys.exit(main())
