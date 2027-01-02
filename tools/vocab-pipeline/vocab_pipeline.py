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
and ``--from`` and no ``--add-source`` a new run takes the tables of the stages before ``--from``
from a finished run and computes the rest again (a change of a later stage measured against the
same inputs, without a full run). With ``--base``
and ``--add-source`` a run adds one source to a finished run. See README.md in this folder.
"""

from __future__ import annotations

import argparse
import importlib
import json
import resource
import shutil
import subprocess
import sys
from pathlib import Path
import time
from typing import Callable, Dict, List, Optional, Sequence, Tuple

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
# What a stage leaves for later stages, in the work folder and among the delivered files. A run made
# with --base and --from links the work files of the earlier stages and copies their delivered ones.
STAGE_FILES: Dict[str, Tuple[Tuple[str, ...], Tuple[str, ...]]] = {
    "registry": (("registry.tsv",), ("registry.tsv", "origin-groups.json")),
    "normalize": (("norm-dirs.tsv",), ()),
    "attest": (("attest.tsv", "normalization-changes.tsv"), ("rejected-malformed.tsv.gz",)),
    "morph": (("morph.tsv",), ("generated-forms.tsv.gz",)),
    "variants": (("variants.keys.tsv", "variants.tsv", "variants-engine-unresolved.tsv"), ()),
    "neighbours": (("neighbours.supported-keys.tsv", "neighbours.tsv"), ()),
    "rules": (("rules.tsv",), ()),
    "ocr": (("ocr.tsv", "ocr-confusions.tsv"), ()),
    "context": (("context.tsv",), ()),
    "categories": (("categories.tsv",), ()),
    "frequency": (("freq.tsv",), ()),
    "fit": (("labels.tsv", "validity-model.json", "labels.scored.tsv"), ()),
    "properties": (("validity.tsv", "bands.tsv", "stem-bands.tsv", "standard-bands.tsv", "list-twins.tsv"),
                   ("research.tsv.gz",)),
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
    p.add_argument("--base", help="a finished run this run starts from. With --add-source: one source is added, and "
                                  "the normalized lists, the attestation table and the morphology cache of the base "
                                  "are reused. With --from and no --add-source: the tables of the stages before "
                                  "--from are taken from the base and the later stages are computed again")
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


def adopt(run: vc.Run, base: vc.Run, first: str) -> List[str]:
    """Gives ``run`` the tables of the stages before ``first`` of the finished run ``base``.

    Work files are linked (they are read, never rewritten: a stage writes a new file and renames
    it), delivered files and statistics are copied, and the copied timing of a stage says that it
    was not run here. A stage the base never ran (no statistics and none of its tables) is left
    out, as it was there. Returns the stages taken over.
    """
    names = list(STAGES)
    if first not in names:
        raise SystemExit(f"--from {first}: not a stage")
    taken = []
    for stage in [s for s in names[: names.index(first)] if s in STAGE_FILES]:
        work_files, out_files = STAGE_FILES[stage]
        if not base.stats_path(stage).exists() and not any((base.work / name).exists() for name in work_files):
            continue
        taken.append(stage)
        for name in work_files:
            source, target = (base.work / name).resolve(), run.work / name
            if not source.exists():
                raise SystemExit(f"run {base.id} has no {name}: it is not a finished run")
            if target.is_symlink() or target.exists():
                target.unlink()
            target.symlink_to(source)
        for name in out_files:
            if not (base.out / name).exists():
                raise SystemExit(f"run {base.id} has no delivered {name}: it is not a finished run")
            shutil.copyfile(base.out / name, run.out / name)
        stats = base.stats_path(stage)
        if stats.exists():
            shutil.copyfile(stats, run.stats_path(stage))
        timing = base.work / "timing" / f"{stage}.json"
        if timing.exists():
            t = json.loads(timing.read_text(encoding="utf-8"))
            t["taken_from_run"] = base.id
            vc.write_json(run.work / "timing" / f"{stage}.json", t)
    return taken


def main(argv: Optional[Sequence[str]] = None) -> int:
    args = parse_args(argv)
    run = vc.Run(vc.data_root(args.data_root), args.run_id)
    run.ensure()
    if args.add_source and not args.base:
        raise SystemExit("--add-source needs --base")
    if args.base:
        if args.base == args.run_id:
            raise SystemExit("--base must name another run: a run is never changed in place")
        if args.add_source:
            wanted = {"base": args.base, "add_source": args.add_source}
        elif args.stage == "all" and args.first != "registry":
            wanted = {"base": args.base, "from": args.first}
        else:
            raise SystemExit("--base goes with --add-source, or with 'all' and --from (see --help)")
        if vc.compared_base(run) not in (None, wanted):
            raise SystemExit(f"run {args.run_id} was started as {vc.compared_base(run)}; use another run id")
        if "from" in wanted and vc.compared_base(run) is None:
            taken = adopt(run, vc.Run(run.root, args.base), args.first)
            vc.log(f"run {args.run_id}: the tables of {', '.join(taken)} are those of run {args.base}")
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
        for flag in ("--from", "--to") + (() if args.add_source else ("--base",)):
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
