#!/usr/bin/env python3
"""Writes the parity self-test vectors of the experimental neural debug build.

The debug build made with ``-Pakshar.neural=true`` carries a small file of reference answers
(``app/src/neuralSelfTest/assets/ime/translit-selftest/parity.v1.json``). The developer tools run the
bundled model over its words on the device and compare source ids, the first decoder step, the five
beam candidates with their scores and the teacher-forced scores of those candidates
(``NeuralParitySelfTest``).

This script selects the vectors from a full reference file of the transliteration parity study
(``vectors.jsonl`` written by the unmodified upstream JavaScript class under ONNX Runtime, model
alone, with its ``meta.json`` next to it). The selection is fixed: ``--count`` vectors, evenly spaced
over the file, so every group of inputs (everyday words, inflected forms, colloquial spellings,
names, places, foreign words, edge cases) is represented in proportion.

The words of the reference were written by hand for the parity study; none is taken from a benchmark
or evaluation file. The answers are what the recorded model files computed for them.

After writing the file, put its size and SHA-256 (printed here) into ``file_record`` of the group
``transliteration-parity-selftest`` in ``docs/ASSET_PROVENANCE.json``.

usage: make_selftest_vectors.py <reference dir with vectors.jsonl and meta.json> [--count 40]
                                [--out <file>]

Python standard library only.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import sys
from pathlib import Path
from typing import Dict, List

REPO_ROOT = Path(__file__).resolve().parent.parent.parent
RECORD_FILE = "docs/ASSET_PROVENANCE.json"
MODEL_SCHEMA = "akshar-translit-model-record-v1"
SCHEMA = "akshar-translit-parity-selftest-v1"
DEFAULT_OUT = "app/src/neuralSelfTest/assets/ime/translit-selftest/parity.v1.json"
BEAM = 5


def model_record(repo_root: Path) -> Dict[str, object]:
    record = json.loads((repo_root / RECORD_FILE).read_text(encoding="utf-8"))
    for group in record["bundled_asset_groups"]:
        found = group.get("model_record")
        if isinstance(found, dict) and found.get("schema") == MODEL_SCHEMA:
            return found
    raise SystemExit(f"{RECORD_FILE}: no transliteration model record")


def sha256_of(record: Dict[str, object], role: str) -> str:
    return next(str(f["sha256"]) for f in record["files"] if f["role"] == role)  # type: ignore[union-attr]


def compact(value: object) -> str:
    return json.dumps(value, ensure_ascii=False, separators=(",", ":"))


def render(reference_dir: Path, count: int, repo_root: Path) -> str:
    vectors_file = reference_dir / "vectors.jsonl"
    raw = vectors_file.read_bytes()
    meta = json.loads((reference_dir / "meta.json").read_text(encoding="utf-8"))
    lines = [json.loads(line) for line in raw.decode("utf-8").splitlines() if line.strip()]
    if count < 1 or count > len(lines):
        raise SystemExit(f"--count must be between 1 and {len(lines)}")
    model = model_record(repo_root)
    if meta["profile"] != model["profile"]:
        raise SystemExit(f"the reference is for {meta['profile']}, the recorded model is {model['profile']}")
    chosen = [lines[(k * len(lines)) // count] for k in range(count)]
    for vector in chosen:
        key = f"score{BEAM}"
        if vector[key]["candidates"] != [text for text, _ in vector[f"beam{BEAM}"]]:
            raise SystemExit(f"{vector['id']}: the teacher-forced candidates are not the beam candidates")
        if vector[key]["batch"] != vector[key]["candidates"]:
            raise SystemExit(f"{vector['id']}: the reference scored the candidates in another batch")
    head: List[str] = [
        f'"schema":{compact(SCHEMA)}',
        '"model":' + compact({
            "profile": model["profile"],
            "encoder_sha256": sha256_of(model, "encoder"),
            "decoder_sha256": sha256_of(model, "decoder"),
        }),
        '"reference":' + compact({
            "engine": meta["tool"],
            "runtime": f"{meta['runtime']['ort']} {meta['runtime']['ortVersion']}",
            "platform": f"{meta['runtime']['platform']}, {meta['host']}",
            "vectors_sha256": hashlib.sha256(raw).hexdigest(),
            "vectors_in_reference": len(lines),
            "selection": f"{count} of {len(lines)}, evenly spaced",
            "inputs": "written by hand for the parity study, not taken from any benchmark or evaluation file",
        }),
        '"decoding":' + compact({
            "language": meta["decoding"]["language"],
            "beam": BEAM,
            "max_steps": meta["decoding"]["maxSteps"],
        }),
    ]
    rows = [
        compact({
            "id": vector["id"],
            "roman": vector["roman"],
            "sourceIds": vector["sourceIds"],
            "firstStepLogp": vector["firstStepLogp"],
            "beam": vector[f"beam{BEAM}"],
            "teacherForced": vector[f"score{BEAM}"]["scores"],
        })
        for vector in chosen
    ]
    return "{\n" + ",\n".join(head) + ',\n"vectors":[\n' + ",\n".join(rows) + "\n]\n}\n"


def main(argv: List[str]) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("reference_dir", type=Path)
    parser.add_argument("--count", type=int, default=40)
    parser.add_argument("--out", type=Path, default=REPO_ROOT / DEFAULT_OUT)
    args = parser.parse_args(argv)
    text = render(args.reference_dir, args.count, REPO_ROOT)
    data = text.encode("utf-8")
    args.out.parent.mkdir(parents=True, exist_ok=True)
    args.out.write_bytes(data)
    print(f"{args.out}: {len(data)} bytes, sha256 {hashlib.sha256(data).hexdigest()}")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
