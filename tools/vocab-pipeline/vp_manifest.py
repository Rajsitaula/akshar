#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""``MANIFEST.json`` of a run: inputs with checksums, the code, the counts of every stage, the files.

The manifest holds no time stamp, so a second run over the same inputs with the same code writes
the same bytes. Wall time and peak memory of the stages are measurements of one machine at one
moment; they stay in the run's work folder (``timing/``) and are printed in the report.
"""

from __future__ import annotations

import subprocess
from pathlib import Path
from typing import Dict, List

import vp_common as vc
import vp_registry as vr

STAGE_ORDER = ("registry", "normalize", "attest", "morph", "variants", "neighbours", "rules", "ocr", "context",
               "categories", "frequency", "fit", "properties", "outputs", "evaluate", "sample", "negatives", "overlap",
               "coverage")


def _dirty() -> List[str]:
    try:
        out = subprocess.run(["git", "-C", str(vc.repo_root()), "status", "--porcelain", "--", "tools/vocab-pipeline",
                              "tools/dict-pipeline"], capture_output=True, text=True, check=True)
        return [line[3:] for line in out.stdout.splitlines() if line.strip()]
    except Exception:
        return ["unknown"]


def _gz_rows(path: Path) -> int:
    n = 0
    with vc.open_read(path) as f:
        for _ in f:
            n += 1
    return n


def run_stage(run: vc.Run) -> Dict[str, object]:
    sources = vr.read(run.work / "registry.tsv")
    inputs: Dict[str, object] = {
        "sources": {s.id: {"status": s.status, "class": s.cls, "bulk_distribution": s.bulk, "origin_group": s.group,
                           "types_sha256": s.sha256 or None} for s in sources},
    }
    generated = sorted(run.generated.glob("*/forms.tsv.gz")) if run.generated.exists() else []
    inputs["generated_forms"] = {p.parent.name: vc.sha256_file(p) for p in generated}
    morph = run.read_stats("morph")
    inputs["morphology"] = {k: morph.get(k) for k in ("jar_sha256", "roots_file", "roots_sha256", "roots_words")}
    inputs["label_files"] = run.read_stats("fit").get("label_files", {})
    inputs["context_corpora"] = run.read_stats("context").get("files", "see stages.context")
    files: Dict[str, object] = {}
    for p in sorted(run.out.iterdir()):
        if p.is_file() and p.name != "MANIFEST.json" and not p.name.endswith(".part"):
            rows = _gz_rows(p) if p.suffix in (".gz", ".tsv") else None
            files[p.name] = {"sha256": vc.sha256_file(p), "bytes": p.stat().st_size,
                             "data_rows": (rows - 1 if rows else rows)}
    manifest: Dict[str, object] = {
        "run_id": run.id, "pipeline_version": vc.PIPELINE_VERSION,
        "code": {"commit": vc.git_commit(), "uncommitted_changes": _dirty(), "fingerprint": vc.code_fingerprint()},
        "inputs": inputs,
        "stages": {name: run.read_stats(name) for name in STAGE_ORDER if run.stats_path(name).exists()},
        "files": files,
        "rules": {
            "never_read": list(vc.FORBIDDEN_PARTS) + list(vc.FORBIDDEN_NAMES),
            "labels": "judgements of language models unless the judge column says human; none is stored as verified",
        },
    }
    vc.write_json(run.out / "MANIFEST.json", manifest)
    return {"files": len(files), "stages": len(manifest["stages"])}  # type: ignore[arg-type]
