#!/usr/bin/env python3
# Copyright 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Print the values the Kotlin port of the voice scorer is tested against.

The Android developer utility (app/src/debug, "Akshar Voice Bench") shows WER and CER on the
phone with a Kotlin port of ``benchmarks/voice/tools/voice_normalize.py`` and of the alignment in
``voice_metrics.py``. ``VoiceBenchParityTest.kt`` runs that port over every prompt of the bundled
recording manifest and compares SHA-256 digests with the ones this script prints, so the two
implementations cannot drift apart silently.

  python3 -B tools/voicebench/parity_hashes.py

Run it again and paste the output into the test whenever the manifest copy in
``app/src/debug/res/raw/voicebench_prompts.jsonl`` or the scorer's rules change.
"""

from __future__ import annotations

import hashlib
import json
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "benchmarks" / "voice" / "tools"))

import voice_metrics as vm  # noqa: E402
import voice_normalize as vn  # noqa: E402
import voice_score as vs  # noqa: E402

MANIFEST = ROOT / "app" / "src" / "debug" / "res" / "raw" / "voicebench_prompts.jsonl"


def perturb(words: list, other: list) -> list:
    """A hypothesis with deletions, substitutions and repeats. Mirrored in the Kotlin test."""
    out = []
    for k, word in enumerate(words):
        if k % 4 == 3:
            continue
        if k % 5 == 2 and other:
            out.append(other[k % len(other)])
            continue
        out.append(word)
        if k % 7 == 6:
            out.append(word)
    return out


def main() -> int:
    prompts = [json.loads(line) for line in MANIFEST.read_text(encoding="utf-8").split("\n") if line.strip()]
    print(f"// {len(prompts)} prompts, normalisation {vn.NORMALIZATION_VERSION}, scorer {vs.SCORER_VERSION}")
    for profile in ("strict", "normalized", "lenient_orthography"):
        digest = hashlib.sha256()
        for prompt in prompts:
            for text in (prompt["text"], prompt.get("spoken") or ""):
                digest.update(vn.normalize(text, profile).encode() + b"\n")
        print(f'"{profile}" to "{digest.hexdigest()}",')
    for profile in ("strict", "normalized"):
        digest = hashlib.sha256()
        totals = [0] * 8
        for index, prompt in enumerate(prompts):
            ref = vn.words(prompt["text"], profile)
            other = vn.words(prompts[(index + 1) % len(prompts)]["text"], profile)
            hyp = perturb(ref, other)
            words = vm.count_ops(vm.align(ref, hyp), len(ref))
            chars = vs._char_counts("".join(ref), "".join(hyp))
            row = [words.sub, words.ins, words.delete, words.ref, chars.sub, chars.ins, chars.delete, chars.ref]
            totals = [a + b for a, b in zip(totals, row)]
            digest.update((" ".join(map(str, row)) + "\n").encode())
        print(f'// {profile}: word S/I/D/N and character S/I/D/N totals {totals}')
        print(f'"{profile}" to "{digest.hexdigest()}",')
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
