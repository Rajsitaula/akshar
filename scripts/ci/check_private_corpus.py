#!/usr/bin/env python3
"""Repository guard: fail when private corpus material is about to enter the repository.

Akshar may use privately contributed corpora that are kept outside the repository, on local
storage only. Nothing of such a corpus (raw export, extracted text, private manifests, private
paths, identifying strings of its origin) may be committed, packaged or uploaded. This check
looks at tracked files (default), at staged files (``--staged``, for a pre-commit hook), at a
commit message (``--commit-msg-file``, for a commit-msg hook), at explicit paths (``--paths``) or
at every file inside built app packages (``--archives``, for APK and AAB files in CI).

Rules (documented in ``docs/CORPUS_GOVERNANCE.md``, section 8):

``path``         a path inside a private corpus folder, an export file extension, or one of the
                 private artifact file names
``export``       markers of a site export (extended RSS items, author records) in file content
``private-path`` a private corpus folder path written inside a file
``fingerprint``  a file, or a checksum or byte size written in a file, that matches a registered
                 raw archive (``scripts/ci/private_corpus_fingerprints.json`` stores only hashes
                 of the checksum and of the size, never the values themselves)
``identifier``   a string from the local private identifier list, when that list exists on this
                 machine (it is never committed, and matched text is never printed)

The packaging rules of ``packaged_assets.py`` (``unexpected-asset``, ``forbidden-asset``,
``raw-resource``, ``data-file``, ``recorded-file``) are applied to the asset folders of the tracked
tree in the default mode and to the packaged files in ``--archives`` mode: nothing is packaged that
the asset record (``docs/ASSET_PROVENANCE.json``) does not declare, a model, count or table file is
packaged only with a manifest whose distribution class may ship, and a file whose checksum the record
states (the voice model, its tokenizer, statistics and licence notice, the boundary rules) is packaged
only with exactly those bytes.

Python standard library only. Exit status 0: clean, 1: findings, 2: usage or environment error.
"""

from __future__ import annotations

import argparse
import fnmatch
import glob
import gzip
import hashlib
import io
import json
import os
import re
import subprocess
import sys
import unicodedata
import zipfile
from pathlib import Path
from typing import Dict, Iterable, Iterator, List, NamedTuple, Optional, Sequence, Set, Tuple

sys.path.insert(0, str(Path(__file__).resolve().parent))
import packaged_assets  # noqa: E402

REPO_ROOT = Path(__file__).resolve().parents[2]
FINGERPRINTS_FILE = Path(__file__).with_name("private_corpus_fingerprints.json")

# The strings this check hunts for are assembled from pieces, so that this file, its tests and
# the documentation never contain them and never trip the check themselves.
_PRIVATE_DIR_NAMES = ("private-" + "corpora", "private-" + "corpus")
_PRIVATE_PATH_RE = re.compile(
    ("(?:" + "|".join(re.escape(n) for n in _PRIVATE_DIR_NAMES) + r")/[A-Za-z0-9]").encode("ascii")
)

EXPORT_MARKERS: Tuple[bytes, ...] = tuple(
    "".join(parts).encode("ascii")
    for parts in (
        ("<wp", ":wxr_version"),
        ("<wp", ":author_login"),
        ("<wp", ":author_email"),
        ("<wp", ":post_id>"),
        ("<wp", ":post_date"),
        ("<wp", ":comment_author"),
        ("xmlns:wp", "=", '"http'),
        ("wordpress.org", "/export/"),
        ("<content", ":encoded>"),
        ("<excerpt", ":encoded>"),
        ("WordPress eXtended", " RSS"),
    )
)

# File names of the private deliverables. None of them is a file of this repository.
PRIVATE_ARTIFACT_NAMES: Set[str] = {
    "archive.wxr.xml",
    "archive-inventory.json",
    "benchmark-partitions.json",
    "corpus-quality-report.md",
    "document-frequencies.tsv.gz",
    "extraction-report.md",
    "genre-distribution.tsv",
    "genre-word-frequencies.tsv.gz",
    "language-model-training-manifest.json",
    "morphological-attestation.tsv.gz",
    "normalized-documents.jsonl.gz",
    "owner-authorization.md",
    "privacy-audit.md",
    "private-identifiers.txt",
    "private-provenance.json",
    "publication-date-audit.md",
    "source-manifest.json",
    "spelling-variants.tsv.gz",
    "word-frequencies.tsv.gz",
    "word-types.tsv.gz",
}
PRIVATE_NAME_PATTERNS: Tuple[re.Pattern, ...] = (
    re.compile(r"\.wxr(\.[a-z0-9]+)*$"),
    re.compile(r"^normalized-documents.*\.jsonl(\.gz|\.zst|\.xz|\.bz2)?$"),
    re.compile(r"^cleaned-documents.*\.jsonl(\.gz|\.zst|\.xz|\.bz2)?$"),
)

MAX_SCAN_BYTES = 256 * 1024 * 1024  # per file or per decompressed stream
CHUNK = 1 << 20
MIN_IDENTIFIER_LENGTH = 4
_HEX64_RE = re.compile(rb"(?<![0-9A-Fa-f])[0-9A-Fa-f]{64}(?![0-9A-Fa-f])")
_DIGITS_RE = re.compile(rb"(?<![0-9,])(?:[0-9]{7,12}|[0-9]{1,3}(?:,[0-9]{3}){2,3})(?![0-9,])")


class Finding(NamedTuple):
    rule: str
    where: str
    detail: str

    def render(self) -> str:
        return f"{self.rule}: {self.where}: {self.detail}"


class Fingerprints(NamedTuple):
    checksum_hashes: Set[str]
    size_hashes: Set[str]


class Identifiers(NamedTuple):
    """Entries of the local private identifier list: (line number, folded text, tolerated path globs)."""

    entries: List[Tuple[int, str, Tuple[str, ...]]]
    source: Optional[str]


def _sha256_text(text: str) -> str:
    return hashlib.sha256(text.encode("utf-8")).hexdigest()


def fingerprint_of(checksum_hex: str, size_bytes: int) -> Dict[str, str]:
    """The two hashes that register a raw archive without storing its checksum or its size."""
    return {
        "sha256_of_sha256": _sha256_text(checksum_hex.strip().lower()),
        "sha256_of_size": _sha256_text(str(int(size_bytes))),
    }


def load_fingerprints(path: Path = FINGERPRINTS_FILE) -> Fingerprints:
    if not path.is_file():
        return Fingerprints(set(), set())
    data = json.loads(path.read_text(encoding="utf-8"))
    archives = data.get("archives", [])
    return Fingerprints(
        {a["sha256_of_sha256"] for a in archives if a.get("sha256_of_sha256")},
        {a["sha256_of_size"] for a in archives if a.get("sha256_of_size")},
    )


def fold(text: str) -> str:
    """Comparison form: NFC, case folded, runs of white space as one space."""
    return " ".join(unicodedata.normalize("NFC", text).casefold().split())


def parse_identifiers(lines: Iterable[str], source: Optional[str] = None) -> Identifiers:
    """One identifier a line. ``text<TAB>allow=glob,glob`` leaves the entry unreported in files whose
    path matches a glob; it is still reported in every other file, message and name."""
    entries: List[Tuple[int, str, Tuple[str, ...]]] = []
    seen: Set[str] = set()
    for number, line in enumerate(lines, 1):
        text = line.strip()
        if not text or text.startswith("#"):
            continue
        allow: Tuple[str, ...] = ()
        if "\t" in text:
            text, _, option = text.partition("\t")
            if option.strip().startswith("allow="):
                allow = tuple(g.strip() for g in option.strip()[len("allow="):].split(",") if g.strip())
        folded = fold(text)
        if len(folded) < MIN_IDENTIFIER_LENGTH or folded in seen:
            continue
        seen.add(folded)
        entries.append((number, folded, allow))
    return Identifiers(entries, source)


def _tolerated(path: Optional[str], allow: Sequence[str]) -> bool:
    return bool(path) and any(fnmatch.fnmatch(path, pattern) for pattern in allow)


def find_identifier_files(env: Optional[Dict[str, str]] = None) -> List[Path]:
    """Local identifier lists. They live with the private corpora, never in the repository."""
    env = dict(os.environ if env is None else env)
    found: List[Path] = []
    explicit = env.get("AKSHAR_PRIVATE_IDENTIFIERS", "")
    for item in explicit.split(os.pathsep):
        if item and Path(item).is_file():
            found.append(Path(item))
    roots = [env.get("AKSHAR_PRIVATE_CORPUS_DIR", "")]
    data_root = env.get("AKSHAR_DATA", "")
    if data_root:
        roots.extend(sorted(glob.glob(os.path.join(data_root, _PRIVATE_DIR_NAMES[0], "*"))))
    for root in roots:
        candidate = Path(root) / "manifests" / "private-identifiers.txt" if root else None
        if candidate is not None and candidate.is_file() and candidate not in found:
            found.append(candidate)
    return found


def load_identifiers(env: Optional[Dict[str, str]] = None) -> Identifiers:
    lines: List[str] = []
    files = find_identifier_files(env)
    for path in files:
        lines.extend(path.read_text(encoding="utf-8", errors="replace").splitlines())
    return parse_identifiers(lines, source=f"{len(files)} local list(s)" if files else None)


def check_path(rel_path: str) -> List[Finding]:
    findings: List[Finding] = []
    parts = [p for p in rel_path.replace("\\", "/").split("/") if p]
    lowered = [p.lower() for p in parts]
    for part in lowered[:-1]:
        if part in _PRIVATE_DIR_NAMES:
            findings.append(Finding("path", rel_path, "file inside a private corpus folder"))
            break
    if lowered:
        name = lowered[-1]
        if name in _PRIVATE_DIR_NAMES:
            findings.append(Finding("path", rel_path, "private corpus folder name"))
        elif name in PRIVATE_ARTIFACT_NAMES:
            findings.append(Finding("path", rel_path, "file name of a private corpus artifact"))
        elif any(p.search(name) for p in PRIVATE_NAME_PATTERNS):
            findings.append(Finding("path", rel_path, "file name pattern of a private corpus artifact"))
    return findings


def _line_of(data: bytes, offset: int) -> int:
    return data.count(b"\n", 0, offset) + 1


def scan_bytes(
    where: str,
    data: bytes,
    fingerprints: Fingerprints,
    identifiers: Identifiers,
    allow_private_dir_names: bool = False,
    path: Optional[str] = None,
) -> List[Finding]:
    """Content rules over one buffer. Matched identifier text is never put into a finding."""
    findings: List[Finding] = []
    for marker in EXPORT_MARKERS:
        at = data.find(marker)
        if at >= 0:
            findings.append(Finding("export", where, f"site export marker at line {_line_of(data, at)}"))
            break
    if not allow_private_dir_names:
        match = _PRIVATE_PATH_RE.search(data)
        if match:
            findings.append(
                Finding("private-path", where, f"private corpus path at line {_line_of(data, match.start())}")
            )
    if fingerprints.checksum_hashes:
        for match in _HEX64_RE.finditer(data):
            if _sha256_text(match.group().decode("ascii").lower()) in fingerprints.checksum_hashes:
                findings.append(
                    Finding("fingerprint", where, f"checksum of a raw archive at line {_line_of(data, match.start())}")
                )
                break
    if fingerprints.size_hashes:
        for match in _DIGITS_RE.finditer(data):
            digits = match.group().decode("ascii").replace(",", "").lstrip("0") or "0"
            if _sha256_text(digits) in fingerprints.size_hashes:
                findings.append(
                    Finding("fingerprint", where, f"byte size of a raw archive at line {_line_of(data, match.start())}")
                )
                break
    if identifiers.entries:
        text = fold(data.decode("utf-8", errors="ignore"))
        for number, needle, allow in identifiers.entries:
            if needle in text and not _tolerated(path, allow):
                findings.append(
                    Finding("identifier", where, f"entry of line {number} of the private identifier list")
                )
    return findings


def _read_capped(stream: io.BufferedIOBase) -> bytes:
    out = bytearray()
    while len(out) < MAX_SCAN_BYTES:
        block = stream.read(CHUNK)
        if not block:
            break
        out.extend(block)
    return bytes(out)


def _inner_streams(name: str, data: bytes) -> Iterator[Tuple[str, bytes]]:
    """Text hidden one level inside gzip and zip containers."""
    lowered = name.lower()
    if data[:2] == b"\x1f\x8b":
        try:
            with gzip.GzipFile(fileobj=io.BytesIO(data)) as stream:
                yield f"{name} (gunzipped)", _read_capped(stream)
        except (OSError, EOFError):
            return
    elif data[:4] == b"PK\x03\x04" and not lowered.endswith((".png", ".jpg")):
        try:
            with zipfile.ZipFile(io.BytesIO(data)) as archive:
                for info in archive.infolist():
                    if info.is_dir() or info.file_size > MAX_SCAN_BYTES:
                        continue
                    yield f"{name}!{info.filename}", archive.read(info)
        except (zipfile.BadZipFile, OSError, RuntimeError):
            return


def check_file(
    rel_path: str,
    data: bytes,
    fingerprints: Fingerprints,
    identifiers: Identifiers,
) -> List[Finding]:
    findings = check_path(rel_path)
    if fingerprints.size_hashes and _sha256_text(str(len(data))) in fingerprints.size_hashes:
        findings.append(Finding("fingerprint", rel_path, "file has the byte size of a raw archive"))
    if fingerprints.checksum_hashes:
        digest = hashlib.sha256(data).hexdigest()
        if _sha256_text(digest) in fingerprints.checksum_hashes:
            findings.append(Finding("fingerprint", rel_path, "file is a registered raw archive"))
    # Ignore files have to name the private folder in order to exclude it.
    ignore_file = Path(rel_path).name in (".gitignore", ".dockerignore", ".fdroidignore")
    findings.extend(
        scan_bytes(rel_path, data, fingerprints, identifiers, allow_private_dir_names=ignore_file, path=rel_path)
    )
    if identifiers.entries:
        folded_path = fold(rel_path)
        for number, needle, _allow in identifiers.entries:
            if needle in folded_path:
                findings.append(
                    Finding("identifier", rel_path, f"path holds the entry of line {number} of the private list")
                )
    for inner_name, inner in _inner_streams(rel_path, data):
        for inner_path in check_path(inner_name.split("!", 1)[1]) if "!" in inner_name else []:
            findings.append(Finding(inner_path.rule, inner_name, inner_path.detail))
        findings.extend(scan_bytes(inner_name, inner, fingerprints, identifiers, path=rel_path))
    return findings


def _git(args: Sequence[str], cwd: Path) -> bytes:
    return subprocess.check_output(["git", *args], cwd=str(cwd))


def tracked_paths(repo: Path) -> List[str]:
    raw = _git(["ls-files", "-z"], repo).decode("utf-8", errors="surrogateescape")
    return [p for p in raw.split("\0") if p]


def staged_paths(repo: Path) -> List[str]:
    raw = _git(["diff", "--cached", "--name-only", "--diff-filter=ACMR", "-z"], repo)
    return [p for p in raw.decode("utf-8", errors="surrogateescape").split("\0") if p]


def read_worktree(repo: Path, rel_path: str) -> Optional[bytes]:
    path = repo / rel_path
    if path.is_symlink():
        return os.readlink(path).encode("utf-8", errors="surrogateescape")
    if not path.is_file():
        return None
    with open(path, "rb") as handle:
        return handle.read(MAX_SCAN_BYTES + 1)


def read_staged(repo: Path, rel_path: str) -> Optional[bytes]:
    try:
        return _git(["show", f":{rel_path}"], repo)
    except subprocess.CalledProcessError:
        return None


def check_paths(
    repo: Path,
    rel_paths: Sequence[str],
    fingerprints: Fingerprints,
    identifiers: Identifiers,
    staged: bool = False,
) -> List[Finding]:
    findings: List[Finding] = []
    for rel_path in rel_paths:
        data = read_staged(repo, rel_path) if staged else read_worktree(repo, rel_path)
        if data is None:
            findings.extend(check_path(rel_path))
            continue
        findings.extend(check_file(rel_path, data, fingerprints, identifiers))
    return findings


def check_packaging_tree(repo: Path, rel_paths: Sequence[str]) -> List[Finding]:
    """The packaging rules over the asset folders of the tree (``packaged_assets.check_tree``)."""
    record = packaged_assets.load_record(repo)
    if record is None:
        return []

    def read_repo_file(rel_path: str) -> Optional[bytes]:
        path = repo / rel_path
        return path.read_bytes() if path.is_file() else None

    return [
        Finding(problem.rule, rel_path, problem.detail)
        for rel_path, problem in packaged_assets.check_tree(rel_paths, record, read_repo_file)
    ]


def check_archive(
    archive_path: Path,
    repo: Path,
    fingerprints: Fingerprints,
    identifiers: Identifiers,
) -> Tuple[List[Finding], int]:
    """Every file inside a built APK or AAB: the content rules of this guard (export markers, private
    paths, registered archives, private identifiers where the list exists) and the packaging rules."""
    label = archive_path.name
    findings: List[Finding] = []
    record = packaged_assets.load_record(repo)
    if record is None:
        findings.append(Finding("unexpected-asset", label, f"{packaged_assets.RECORD_PATH} not found: assets cannot be checked"))

    def read_repo_file(rel_path: str) -> Optional[bytes]:
        path = repo / rel_path
        return path.read_bytes() if path.is_file() else None

    entries = 0
    assets: Set[str] = set()
    try:
        archive = zipfile.ZipFile(archive_path)
    except (zipfile.BadZipFile, OSError) as error:
        return [Finding("path", label, f"not a readable package: {error}")], 0
    with archive:
        for info in archive.infolist():
            if info.is_dir():
                continue
            entries += 1
            where = f"{label}!{info.filename}"
            if info.file_size > MAX_SCAN_BYTES:
                findings.append(Finding("path", where, "file too large to scan"))
                continue
            data = archive.read(info)
            for finding in check_file(info.filename, data, fingerprints, identifiers):
                findings.append(Finding(finding.rule, f"{label}!{finding.where}", finding.detail))
            if record is not None:
                asset = packaged_assets.archive_asset(info.filename)
                if asset is not None:
                    assets.add(asset)
                for problem in packaged_assets.check_archive_entry(info.filename, lambda: data, record, read_repo_file):
                    findings.append(Finding(problem.rule, where, problem.detail))
    if record is not None:
        for rel, problem in packaged_assets.check_complete(assets, record):
            findings.append(Finding(problem.rule, f"{label}!assets/{rel}", problem.detail))
    return findings, entries


def check_message(
    text: str,
    fingerprints: Fingerprints,
    identifiers: Identifiers,
    where: str = "commit message",
) -> List[Finding]:
    return scan_bytes(where, text.encode("utf-8"), fingerprints, identifiers)


def check_refs(repo: Path, identifiers: Identifiers) -> List[Finding]:
    """Branch and tag names are published with a push, so they are checked as well."""
    findings: List[Finding] = []
    raw = _git(["for-each-ref", "--format=%(refname:short)", "refs/heads", "refs/tags"], repo)
    for ref in raw.decode("utf-8", errors="replace").splitlines():
        folded = fold(ref)
        for number, needle, _allow in identifiers.entries:
            if needle in folded:
                findings.append(
                    Finding("identifier", "a branch or tag name", f"entry of line {number} of the private list")
                )
    return findings


def main(argv: Optional[Sequence[str]] = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    parser.add_argument("--repo-root", type=Path, default=REPO_ROOT)
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--staged", action="store_true", help="check the staged version of staged files")
    mode.add_argument("--paths", nargs="+", help="check these files (relative to the repository root)")
    mode.add_argument("--commit-msg-file", type=Path, help="check the text of a commit message")
    mode.add_argument(
        "--archives",
        nargs="+",
        type=Path,
        metavar="PACKAGE",
        help="check every file inside these built APK or AAB files, and the packaging rules",
    )
    mode.add_argument(
        "--print-fingerprint",
        type=Path,
        metavar="RAW_FILE",
        help="print the registry entry for a raw archive (reads the file, prints two hashes)",
    )
    parser.add_argument("--refs", action="store_true", help="also check local branch and tag names")
    parser.add_argument("--quiet", action="store_true")
    args = parser.parse_args(argv)

    if args.print_fingerprint:
        digest = hashlib.sha256()
        size = 0
        with open(args.print_fingerprint, "rb") as handle:
            for block in iter(lambda: handle.read(CHUNK), b""):
                digest.update(block)
                size += len(block)
        print(json.dumps(fingerprint_of(digest.hexdigest(), size), indent=2))
        return 0

    repo = args.repo_root.resolve()
    fingerprints = load_fingerprints()
    identifiers = load_identifiers()
    try:
        if args.commit_msg_file:
            text = args.commit_msg_file.read_text(encoding="utf-8", errors="replace")
            findings = check_message(text, fingerprints, identifiers)
            scope = "commit message"
        elif args.archives:
            findings = []
            entries = 0
            for archive_path in args.archives:
                found, count = check_archive(archive_path, repo, fingerprints, identifiers)
                findings.extend(found)
                entries += count
            scope = f"{entries} file(s) inside {len(args.archives)} package(s)"
        elif args.paths:
            findings = check_paths(repo, args.paths, fingerprints, identifiers)
            scope = f"{len(args.paths)} given path(s)"
        elif args.staged:
            paths = staged_paths(repo)
            findings = check_paths(repo, paths, fingerprints, identifiers, staged=True)
            scope = f"{len(paths)} staged file(s)"
        else:
            paths = tracked_paths(repo)
            findings = check_paths(repo, paths, fingerprints, identifiers)
            findings.extend(check_packaging_tree(repo, paths))
            scope = f"{len(paths)} tracked file(s)"
        if args.refs:
            findings.extend(check_refs(repo, identifiers))
    except (subprocess.CalledProcessError, FileNotFoundError) as error:
        print(f"check_private_corpus: cannot read the repository: {error}", file=sys.stderr)
        return 2

    if findings:
        print(f"Private corpus guard: {len(findings)} finding(s) in {scope}:", file=sys.stderr)
        for finding in findings:
            print("  " + finding.render(), file=sys.stderr)
        print(
            "Private corpus material stays outside the repository and outside every package. Remove the "
            "file or the text, or declare a new asset in docs/ASSET_PROVENANCE.json with its manifest. "
            "See docs/CORPUS_GOVERNANCE.md, section 8.",
            file=sys.stderr,
        )
        return 1
    if not args.quiet:
        listed = (
            f"{len(identifiers.entries)} private identifier(s) from {identifiers.source}"
            if identifiers.source
            else "no local identifier list on this machine (identifier rule not applied)"
        )
        registered = len(fingerprints.checksum_hashes)
        print(f"Private corpus guard: clean ({scope}; {registered} registered archive(s); {listed}).")
    return 0


if __name__ == "__main__":
    sys.exit(main())
