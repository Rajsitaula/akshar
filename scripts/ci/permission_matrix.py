#!/usr/bin/env python3
"""The permission matrix: every edition declares exactly the permissions the record lists.

``scripts/ci/permission_matrix.json`` is the one place that says which ``uses-permission`` entries
each edition has, and which feature needs each of them. This script compares that table with what a
built package really declares and fails on any permission that is missing or extra:

    permission_matrix.py --aapt2 <aapt2> --offline-apk a.apk --voice-apk b.apk --full-apk c.apk
        runs ``aapt2 dump permissions`` on each APK (debug APKs in CI, release APKs in a release)
    permission_matrix.py --offline-dump a.txt ...
        reads the saved output of ``aapt2 dump permissions`` instead
    permission_matrix.py --voice-manifest AndroidManifest.xml
        reads a merged manifest (the Play bundle: its manifest inside the bundle is not text)
    permission_matrix.py --table
        prints the table as Markdown

A permission named ``<application id>.<suffix>`` with a suffix of ``app_scoped_permissions`` is the
app's own (declared by a library under the app's package name). It is accepted and reported, never
required, and never accepted under another package name.

Python standard library only.
"""

from __future__ import annotations

import argparse
import json
import re
import subprocess
import sys
import xml.etree.ElementTree as ET
from pathlib import Path
from typing import Any, Dict, List, NamedTuple, Optional, Sequence

MATRIX_PATH = Path(__file__).resolve().parent / "permission_matrix.json"
EDITIONS = ("offline", "voice", "full")
ANDROID_NS = "{http://schemas.android.com/apk/res/android}"

_PACKAGE_RE = re.compile(r"^package:\s*(?:name=')?([A-Za-z0-9_.]+)'?")
_USES_RE = re.compile(r"^uses-permission(?:-sdk-23)?:\s+name='([^']+)'")


class Declared(NamedTuple):
    """What one package declares: its application ID and its uses-permission names, sorted."""

    package: str
    permissions: List[str]


def load_matrix(path: Path = MATRIX_PATH) -> Dict[str, Any]:
    return json.loads(path.read_text(encoding="utf-8"))


def parse_aapt2_permissions(text: str) -> Declared:
    """Reads the output of ``aapt2 dump permissions <apk>``."""
    package = ""
    permissions = set()
    for raw in text.splitlines():
        line = raw.strip()
        found = _PACKAGE_RE.match(line)
        if found and not package:
            package = found.group(1)
            continue
        found = _USES_RE.match(line)
        if found:
            permissions.add(found.group(1))
    return Declared(package, sorted(permissions))


def parse_manifest_permissions(text: str) -> Declared:
    """Reads a merged ``AndroidManifest.xml`` (text form)."""
    root = ET.fromstring(text)
    permissions = set()
    for tag in ("uses-permission", "uses-permission-sdk-23"):
        for element in root.iter(tag):
            name = element.get(f"{ANDROID_NS}name")
            if name:
                permissions.add(name)
    return Declared(root.get("package", ""), sorted(permissions))


def check(edition: str, declared: Declared, matrix: Dict[str, Any]) -> List[str]:
    """The differences between what [declared] holds and the table's row of [edition]; empty when equal."""
    row = matrix["editions"][edition]
    label = f"{row['name']} ({edition})"
    errors: List[str] = []
    if not declared.package:
        return [f"{label}: the application ID could not be read, so nothing was compared"]
    own = {f"{declared.package}.{suffix}" for suffix in matrix.get("app_scoped_permissions", {})}
    actual = {p for p in declared.permissions if p not in own}
    expected = set(row["permissions"])
    never = set(matrix.get("never", {}).get(edition, []))
    for name in sorted(expected - actual):
        errors.append(f"{label}: missing {name} ({row['permissions'][name]})")
    for name in sorted(actual - expected):
        if name in never:
            errors.append(f"{label}: declares {name}, which this edition must never have")
        else:
            errors.append(f"{label}: declares {name}, which the permission matrix does not list")
    return errors


def describe(edition: str, declared: Declared, matrix: Dict[str, Any]) -> str:
    row = matrix["editions"][edition]
    own = {f"{declared.package}.{suffix}" for suffix in matrix.get("app_scoped_permissions", {})}
    lines = [f"{row['name']} ({edition}), {declared.package}:"]
    for name in declared.permissions:
        if name in own:
            lines.append(f"  {name}  [the app's own, not a system permission]")
        else:
            lines.append(f"  {name}  [{row['permissions'].get(name, 'NOT IN THE MATRIX')}]")
    if not declared.permissions:
        lines.append("  (none)")
    return "\n".join(lines)


def table(matrix: Dict[str, Any]) -> str:
    """The matrix as a Markdown table: one row per permission, one column per edition."""
    names: List[str] = []
    for edition in EDITIONS:
        for name in matrix["editions"][edition]["permissions"]:
            if name not in names:
                names.append(name)
    for edition in EDITIONS:
        for name in matrix.get("never", {}).get(edition, []):
            if name not in names:
                names.append(name)
    header = ["Permission"] + [matrix["editions"][e]["name"] for e in EDITIONS] + ["Needed for"]
    out = ["| " + " | ".join(header) + " |", "| " + " | ".join("---" for _ in header) + " |"]
    for name in names:
        cells = [f"`{name}`"]
        reasons: List[str] = []
        for edition in EDITIONS:
            reason = matrix["editions"][edition]["permissions"].get(name)
            if reason is not None:
                cells.append("declared")
                if reason not in reasons:
                    reasons.append(reason)
            elif name in matrix.get("never", {}).get(edition, []):
                cells.append("never")
            else:
                cells.append("absent")
        cells.append("; ".join(reasons) if reasons else "not used")
        out.append("| " + " | ".join(cells) + " |")
    return "\n".join(out)


def _dump(aapt2: str, apk: Path) -> str:
    done = subprocess.run([aapt2, "dump", "permissions", str(apk)], capture_output=True, text=True, check=False)
    if done.returncode != 0:
        raise RuntimeError(f"aapt2 dump permissions {apk} failed: {done.stderr.strip()[:400]}")
    return done.stdout


def main(argv: Optional[Sequence[str]] = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--matrix", type=Path, default=MATRIX_PATH)
    parser.add_argument("--aapt2", default=None, help="path of aapt2, needed with --<edition>-apk")
    parser.add_argument("--table", action="store_true", help="print the matrix as Markdown and stop")
    for edition in EDITIONS:
        parser.add_argument(f"--{edition}-apk", type=Path, default=None)
        parser.add_argument(f"--{edition}-dump", type=Path, default=None)
        parser.add_argument(f"--{edition}-manifest", type=Path, default=None)
    args = parser.parse_args(argv)
    matrix = load_matrix(args.matrix)
    if args.table:
        print(table(matrix))
        return 0

    errors: List[str] = []
    compared = 0
    for edition in EDITIONS:
        sources: List[Declared] = []
        try:
            apk = getattr(args, f"{edition}_apk")
            if apk is not None:
                if not args.aapt2:
                    parser.error("--aapt2 is needed to read an APK")
                sources.append(parse_aapt2_permissions(_dump(args.aapt2, apk)))
            dump = getattr(args, f"{edition}_dump")
            if dump is not None:
                sources.append(parse_aapt2_permissions(dump.read_text(encoding="utf-8", errors="replace")))
            manifest = getattr(args, f"{edition}_manifest")
            if manifest is not None:
                sources.append(parse_manifest_permissions(manifest.read_text(encoding="utf-8")))
        except (OSError, RuntimeError, ET.ParseError) as problem:
            errors.append(f"{edition}: {problem}")
            continue
        for declared in sources:
            compared += 1
            print(describe(edition, declared, matrix))
            errors.extend(check(edition, declared, matrix))

    if compared == 0 and not errors:
        parser.error("nothing to compare: give an APK, a saved dump or a merged manifest")
    if errors:
        print(f"[PERMISSION MATRIX FAILED] {len(errors)} difference(s):", file=sys.stderr)
        for error in errors:
            print(f"  - {error}", file=sys.stderr)
        return 1
    print(f"[PERMISSION MATRIX OK] {compared} package(s) declare exactly the permissions of the matrix.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
