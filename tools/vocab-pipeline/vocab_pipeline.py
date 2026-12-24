#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Vocabulary validation and consolidation pipeline: one command per stage.

    . /home/blackkspydo/data/raj-projects/akshar-data/env.sh
    python3 -B tools/vocab-pipeline/vocab_pipeline.py <stage> --run-id <id>

Stages, in order: registry, normalize, attest, morph, variants, neighbours, rules, context,
categories, frequency, fit, properties, outputs, manifest. Afterwards: evaluate, sample, coverage,
report.
``all`` runs the stages from ``--from`` to ``--to``. See README.md in this folder.
"""

from __future__ import annotations

import argparse
import importlib
import json
import sys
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
    p.add_argument("--model", help="validity model JSON to apply instead of the one fitted in this run (stage properties)")
    return p.parse_args(argv)


def run_one(stage: str, run: vc.Run, args: argparse.Namespace) -> Dict[str, object]:
    module = importlib.import_module({**STAGES, **EXTRA}[stage])
    fn: Callable[..., Dict[str, object]] = module.run_stage
    options = {}
    code = fn.__code__
    for name in ("force", "jar", "java", "model", "roots", "labels"):
        if name in code.co_varnames[: code.co_argcount + code.co_kwonlyargcount]:
            options[name] = getattr(args, name)
    started = time.time()
    stats = fn(run, **options)
    vc.log(f"[{stage}] done in {time.time() - started:.0f} s")
    return stats


def main(argv: Optional[Sequence[str]] = None) -> int:
    args = parse_args(argv)
    run = vc.Run(vc.data_root(args.data_root), args.run_id)
    run.ensure()
    if args.stage == "all":
        names: List[str] = list(STAGES)
        todo = names[names.index(args.first): names.index(args.last) + 1]
    else:
        todo = [args.stage]
    for stage in todo:
        stats = run_one(stage, run, args)
        brief = {k: v for k, v in stats.items() if not isinstance(v, (dict, list))}
        sys.stdout.write(json.dumps({stage: brief}, ensure_ascii=False) + "\n")
    return 0


if __name__ == "__main__":
    sys.exit(main())
