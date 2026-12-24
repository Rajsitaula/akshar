#!/usr/bin/env python3
# Copyright 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Fill references and metadata in a hypothesis file from a recording manifest, by prompt id.

  voice_manifest_join.py HYP.jsonl --manifest PROMPTS.jsonl --out JOINED.jsonl

A producer only has to write ``id`` and ``stages`` (plus speaker, audio and timing when it has
them). The manifest is the authority for the reference, split, category and ``meta``.
"""

from __future__ import annotations

import argparse
import json
import sys
import unicodedata
from pathlib import Path
from typing import Any, Dict, List, Optional, Sequence, Tuple

import voice_normalize as vn
from voice_score import HYP_SCHEMA, REALWORLD_DATASET, InputError

PROMPT_SCHEMA = "akshar.voice.prompt/1"


def parse_variants(notes: str, text: str,
                   spoken: str = "") -> Tuple[List[List[str]], List[str], List[str]]:
    """Read ``variant:A=B|C`` entries from ``notes``.

    Returns the groups (form in the prompt first), a message for every entry that mentions a
    variant but cannot be used, and the entries whose form occurs only in the read-aloud form.
    Those are kept in the groups and count only in ``normalized+variants+spoken``. Free-text
    entries are ignored.
    """
    groups: List[List[str]] = []
    problems: List[str] = []
    words = f" {vn.normalize(text)} "
    aloud = f" {vn.normalize(spoken)} "
    spoken_only: List[str] = []
    for entry in (part.strip() for part in notes.split(";")):
        if not entry.startswith("variant:"):
            if "variant:" in entry:
                problems.append(f"'variant:' inside free text: {entry}")
            continue
        preferred, separator, rest = entry[len("variant:"):].partition("=")
        forms = [preferred.strip()] + [form.strip() for form in rest.split("|")]
        if not separator or any(not vn.words(form) or "=" in form for form in forms):
            problems.append(f"cannot parse: {entry}")
        elif f" {vn.normalize(forms[0])} " in words:
            groups.append(forms)
        elif f" {vn.normalize(forms[0])} " in aloud:
            groups.append(forms)
            spoken_only.append(entry)
        else:
            problems.append(f"form is not in the prompt text: {entry}")
    return groups, problems, spoken_only


def load_manifest(path: str) -> Dict[str, dict]:
    prompts: Dict[str, dict] = {}
    for number, line in enumerate(Path(path).read_text(encoding="utf-8").split("\n"), 1):
        if not line.strip():
            continue
        prompt = json.loads(line)
        if prompt.get("schema") != PROMPT_SCHEMA:
            raise InputError(f"{path}:{number}: schema must be {PROMPT_SCHEMA}")
        if prompt["id"] in prompts:
            raise InputError(f"{path}:{number}: duplicate prompt id {prompt['id']}")
        prompts[prompt["id"]] = prompt
    return prompts


def join_row(row: Dict[str, Any],
             prompt: dict) -> Tuple[Dict[str, Any], List[str], List[str]]:
    if row.get("schema", HYP_SCHEMA) != HYP_SCHEMA:
        raise InputError(f"schema must be {HYP_SCHEMA}")
    theirs = row.get("ref_raw")
    if theirs is not None and unicodedata.normalize("NFC", theirs) != \
            unicodedata.normalize("NFC", prompt["text"]):
        raise InputError(f"{prompt['id']}: ref_raw differs from the manifest text; "
                         "is this the manifest version that was recorded?")
    groups, problems, spoken_only = parse_variants(
        prompt.get("notes") or "", prompt["text"], prompt.get("spoken") or "")
    meta = dict(row.get("meta") or {})
    for name in ("variants", "ref_spoken"):
        meta.pop(name, None)
    for name in ("proper_nouns", "latin_tokens", "tags"):
        meta[name] = prompt.get(name) or []
    if groups:
        meta["variants"] = groups
    if prompt.get("spoken"):
        meta["ref_spoken"] = prompt["spoken"]
    joined = {**row, "schema": HYP_SCHEMA, "dataset": row.get("dataset") or REALWORLD_DATASET,
              "split": prompt["split"], "category": prompt["category"],
              "ref_raw": prompt["text"], "meta": meta}
    return (joined, [f"{prompt['id']}: {problem}" for problem in problems],
            [f"{prompt['id']}: {entry}" for entry in spoken_only])


def main(argv: Optional[Sequence[str]] = None) -> int:
    parser = argparse.ArgumentParser(description=(__doc__ or "").split("\n")[0])
    parser.add_argument("hypotheses")
    parser.add_argument("--manifest", required=True)
    parser.add_argument("--out", required=True)
    args = parser.parse_args(argv)
    try:
        prompts = load_manifest(args.manifest)
        output: List[str] = []
        problems: List[str] = []
        aloud: List[str] = []
        for number, line in enumerate(
                Path(args.hypotheses).read_text(encoding="utf-8").split("\n"), 1):
            if not line.strip():
                continue
            row = json.loads(line)
            prompt = prompts.get(row.get("id"))
            if prompt is None:
                raise InputError(f"{args.hypotheses}:{number}: id {row.get('id')!r} is not in "
                                 "the manifest")
            joined, found, spoken_only = join_row(row, prompt)
            aloud.extend(spoken_only)
            output.append(json.dumps(joined, ensure_ascii=False) + "\n")
            problems.extend(found)
        Path(args.out).write_text("".join(output), encoding="utf-8")
    except (InputError, KeyError, OSError, json.JSONDecodeError) as error:
        print(f"error: {error}", file=sys.stderr)
        return 2
    for problem in problems:
        print(f"warning: {problem}", file=sys.stderr)
    print(f"joined {len(output)} utterances, {len(problems)} unusable variant entries, "
          f"{len(aloud)} entries for the read-aloud form only "
          "(counted only in normalized+variants+spoken)")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
