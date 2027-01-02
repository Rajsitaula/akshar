#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Keeps every statement about the bundled transliteration model in step with the one record of it.

The record is ``model_record`` of the group ``transliteration-lm-v11`` in
``docs/ASSET_PROVENANCE.json``. It holds the licence, the upstream revision, the checksum of every
bundled file and where that checksum comes from, the credit line, what is known and not known about
the training data, and the upstream files that are deliberately not bundled. Nothing else states
those on its own authority:

    python3 tools/provenance/translit_model.py            # write every derived statement
    python3 tools/provenance/translit_model.py --check    # write nothing; fail when anything is out of step
    python3 tools/provenance/translit_model.py --fetch D  # download the recorded files into D and verify them

What is derived:

* whole files: the in-app Third-party licenses entry of the model and the licence entry it points to
  (upstream's MIT licence text, copyright line included);
* the model's section of ``NOTICE`` and of its copy inside the APK. ``tools/provenance/sync.py`` writes
  those two files; it takes the section from here, and this tool checks that they hold it;
* marked blocks in any tracked text file::

      <!-- AKSHAR:TRANSLIT-MODEL:START id="files" --> ... <!-- AKSHAR:TRANSLIT-MODEL:END id="files" -->

* single values inside a sentence or a table cell: ``<!--translit:licence-->MIT<!--/translit-->``.

The check also proves that the bundled files are the recorded ones (bytes, SHA-256, and for the small
files the git blob id), that the saved file listing of the upstream revision states the same digests,
that nothing else lies in the model folder, that no uncleared upstream file is anywhere in an asset
folder, and that the constants of ``TransliterationModelPack.kt``, the file list of the Gradle build
and the About screen's credit agree with the record.

``--fetch`` is the documented way to reproduce the files: it downloads them from the pinned revision of
the model repository and refuses every file that differs from the record. It is the only part of this
tool that uses the network, and no build or check calls it.

Python standard library only.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import re
import sys
import urllib.request
from pathlib import Path
from typing import Callable, Dict, List, Optional, Sequence, Tuple

TOOL_DIR = Path(__file__).resolve().parent
REPO_ROOT = TOOL_DIR.parent.parent
sys.path.insert(0, str(TOOL_DIR))

import voice_model  # noqa: E402

RECORD_FILE = voice_model.RECORD_FILE
MODEL_GROUP = "transliteration-lm-v11"
SCHEMA = "akshar-translit-model-record-v1"

NOTICE_TEMPLATE = voice_model.NOTICE_TEMPLATE
NOTICE_PLACEHOLDER = "@@TRANSLIT_MODEL_NOTICE@@"
NOTICE_FILES = voice_model.NOTICE_FILES

MODEL_LIBRARY = f"app/src/main/config/libraries/{MODEL_GROUP}.json"
LICENCE_ENTRY_ID = "transliteration-lm-mit"
LICENCE_ENTRY = f"app/src/main/config/licenses/{LICENCE_ENTRY_ID}.json"
MODEL_PACK_KT = (
    "app/src/main/kotlin/dev/patrickgold/florisboard/ime/nlp/nepali/neural/TransliterationModelPack.kt"
)
GRADLE_FILE = "app/build.gradle.kts"
# The reference answers of the parity self-test that debug builds carry.
SELFTEST_GROUP = "transliteration-parity-selftest"
SELFTEST_SCHEMA = "akshar-translit-parity-selftest-v1"
SELFTEST_KT = (
    "app/src/main/kotlin/dev/patrickgold/florisboard/ime/nlp/nepali/neural/NeuralParitySelfTest.kt"
)
GITATTRIBUTES = ".gitattributes"
ABOUT_STRINGS = "app/src/main/res/values/strings_dont_translate.xml"
ABOUT_CREDIT_STRING = "about__translit_model_credit__summary"

# Every build of every edition carries the model (owner decision of 2026-12-25, v0.9.0-alpha.1).
EDITIONS = ["offline", "voice", "full"]
EDITIONS_TEXT = "every edition (Strict Offline, Offline Complete and Full)"

# Upstream files that are not cleared for distribution. None of them may be in any asset folder.
UNCLEARED_NAMES: Tuple[str, ...] = (
    "lex_ne.tsv", "lex_hi.tsv", "subword_lm.tsv", "ctx_vocab.txt", "ctx.int8.onnx", "ctx.q8_0.gguf",
    "direct_ne.tsv", "freq_ne.bin",
)
ASSET_PATH_RE = re.compile(r"^app/src/[^/]+/assets/")

BLOCK_RE = re.compile(
    r"^(?P<open>(?P<lead>[ \t]*)(?P<style><!--|#) AKSHAR:TRANSLIT-MODEL:START id=\"(?P<id>[a-z0-9-]+)\"(?: -->)?[ \t]*\n)"
    r"(?P<body>.*?)"
    r"^(?P<close>(?P=lead)(?P=style) AKSHAR:TRANSLIT-MODEL:END id=\"(?P=id)\"(?: -->)?)",
    re.DOTALL | re.MULTILINE,
)
INLINE_RE = re.compile(r"<!--translit:(?P<key>[a-z0-9-]+)-->(?P<value>.*?)<!--/translit-->", re.DOTALL)
ANY_MARK_RE = re.compile(r"AKSHAR:TRANSLIT-MODEL:(START|END)|<!--/?translit[:>-]")

# Marks that must be present, so that deleting a mark cannot hide a hand-written statement.
REQUIRED_MARKS: Dict[str, Tuple[Tuple[str, ...], Tuple[str, ...]]] = {
    # file: (block ids, inline keys)
    "THIRD_PARTY_NOTICES.md": (("licence-text",), ("tpn-source", "tpn-licence", "tpn-notes")),
    "docs/architecture/NEURAL_TRANSLITERATION_RUNTIME.md": (("files", "not-bundled"), ()),
    "docs/LICENSING.md": (("separation",), ()),
    "wiki/Licensing.md": ((), ("tpn-source", "tpn-licence", "wiki-notes")),
}

sha256_file = voice_model.sha256_file


def git_blob_id(data: bytes) -> str:
    """The id git gives a file with these bytes: what a repository listing states for a small file."""
    return hashlib.sha1(b"blob %d\0" % len(data) + data).hexdigest()


class TranslitRecord:
    """The record of the bundled transliteration model with the values many statements need."""

    def __init__(self, repo_root: Path) -> None:
        self.repo_root = repo_root
        path = repo_root / RECORD_FILE
        if not path.is_file():
            raise SystemExit(f"missing {RECORD_FILE}")
        prov: Dict[str, object] = json.loads(path.read_text(encoding="utf-8"))
        self.prov = prov
        group = voice_model.find_group(prov, MODEL_GROUP)
        if group is None:
            raise SystemExit(f"{RECORD_FILE} has no group {MODEL_GROUP}")
        rec = group.get("model_record")
        if not isinstance(rec, dict) or rec.get("schema") != SCHEMA:
            raise SystemExit(f"{RECORD_FILE}: group {MODEL_GROUP} has no model_record ({SCHEMA})")
        self.group = group
        self.rec: Dict[str, object] = rec
        self.licence: Dict[str, str] = rec["licence"]  # type: ignore[assignment]
        self.checksums: Dict[str, str] = rec["checksums"]  # type: ignore[assignment]
        self.training: Dict[str, object] = rec["training_data"]  # type: ignore[assignment]
        self.files: List[Dict[str, object]] = list(rec["files"])  # type: ignore[arg-type]
        self.asset_dir: str = str(rec["asset_dir"])
        self.package_dir: str = str(rec["asset_path_in_package"])
        self.author: str = str(rec["author"])
        self.copyright: str = str(rec["copyright_notice"])
        self.code_repo: str = str(rec["code_repository"])
        self.model_repo: str = str(rec["model_repository"])
        self.revision: str = str(rec["model_repository_revision"])
        self.attribution: str = str(rec["attribution"])
        self.name: str = str(rec["display_name"])
        self.profile: str = str(rec["profile"])

    def file(self, role: str) -> Dict[str, object]:
        for entry in self.files:
            if entry["role"] == role:
                return entry
        raise SystemExit(f"{RECORD_FILE}: model_record of {MODEL_GROUP} lists no file with role {role!r}")

    def model_files(self) -> List[Dict[str, object]]:
        return [entry for entry in self.files if entry["role"] != "licence-notice"]

    def notice_bytes(self) -> bytes:
        return (self.repo_root / self.asset_dir / str(self.file("licence-notice")["name"])).read_bytes()

    def changes_sentence(self) -> str:
        return "Changes: none." if self.rec["changes"] == "none" else f"Changes: {self.rec['changes']}."

    def download_url(self, entry: Dict[str, object]) -> str:
        return f"{self.model_repo}/resolve/{self.revision}/{entry['upstream_path']}"


# ---------------------------------------------------------------------------------------------
# What the record must say, and the files against it
# ---------------------------------------------------------------------------------------------


def record_errors(r: TranslitRecord) -> List[str]:
    errors: List[str] = []
    where = f"{RECORD_FILE}: {MODEL_GROUP}"
    if r.group.get("license_spdx") != r.licence.get("spdx"):
        errors.append(f"{where}: license_spdx differs from model_record.licence.spdx")
    if r.licence.get("spdx") != "MIT":
        errors.append(f"{where}: the licence is not MIT any more; every statement about it has to be reviewed")
    for needle, what in (
        (r.author, "the author"),
        (r.model_repo, "the upstream repository"),
        (r.copyright, "the copyright line"),
        (r.licence["name"], "the name of the licence"),
        (r.changes_sentence(), "whether the files were changed"),
    ):
        if needle not in r.attribution:
            errors.append(f"{where}: the credit line does not state {what} ({needle})")
    if re.search(r"powered by", r.attribution, re.IGNORECASE):
        errors.append(f"{where}: the credit line must not be worded as a 'powered by' line")
    declared = {str(entry["changes"]) for entry in r.files}
    if declared != {str(r.rec["changes"])}:
        errors.append(f"{where}: the files disagree about 'changes': {sorted(declared)}")
    relative = r.package_dir[len("assets/"):] if r.package_dir.startswith("assets/") else r.package_dir
    names = {f"{relative}/{entry['name']}" for entry in r.files}
    globs = {str(g) for g in r.group.get("asset_globs", [])}  # type: ignore[union-attr]
    if globs != names:
        errors.append(f"{where}: asset_globs and model_record.files differ")
    if not r.asset_dir.endswith(relative):
        errors.append(f"{where}: asset_dir and asset_path_in_package name different folders")
    roles = sorted(str(entry["role"]) for entry in r.files)
    if roles != sorted(["encoder", "decoder", "vocabulary", "config", "licence-notice"]):
        errors.append(f"{where}: model_record.files must be encoder, decoder, vocabulary, config and licence text")
    if not re.fullmatch(r"[0-9a-f]{40}", r.revision):
        errors.append(f"{where}: model_repository_revision is not a full commit id")
    if r.training.get("verified") is not False or r.training.get("stated_by_upstream") is not False:
        errors.append(
            f"{where}: training_data claims more than is known; change it only with evidence and review every "
            "statement derived from it"
        )
    if "not verified" not in str(r.training.get("statement", "")):
        errors.append(f"{where}: training_data.statement must say that the training data is not verified")
    if "Akshar's own" not in str(r.checksums.get("statement", "")):
        errors.append(f"{where}: checksums.statement must say that the checksums are Akshar's own")
    for key in ("evidence_dir", "listing_file", "listing_file_sha256", "model_card_file", "model_card_file_sha256",
                "upstream_checksums_file", "upstream_checksums_file_sha256"):
        if not r.checksums.get(key):
            errors.append(f"{where}: model_record.checksums has no {key}")
    not_bundled = " ".join(str(e.get("name", "")) for e in r.rec.get("upstream_files_not_bundled", []))  # type: ignore[union-attr]
    for name in UNCLEARED_NAMES:
        if name not in not_bundled:
            errors.append(f"{where}: upstream_files_not_bundled does not name {name}")
    forbidden = {str(g) for g in r.prov.get("forbidden_asset_globs", [])}  # type: ignore[union-attr]
    for name in UNCLEARED_NAMES:
        if name.endswith(".gguf"):
            continue
        if f"**/{name}" not in forbidden:
            errors.append(f"{RECORD_FILE}: forbidden_asset_globs does not forbid **/{name}")
    if MODEL_GROUP not in r.prov.get("required_aboutlibraries_ids", []):  # type: ignore[operator]
        errors.append(f"{RECORD_FILE}: required_aboutlibraries_ids does not name {MODEL_GROUP}")
    return errors


def file_errors(r: TranslitRecord) -> List[str]:
    """The bundled bytes and the evidence files against the record."""
    errors: List[str] = []
    root = r.repo_root
    folder = root / r.asset_dir
    for entry in r.files:
        errors.extend(bytes_errors(entry, folder / str(entry["name"]), f"{r.asset_dir}/{entry['name']}"))
    recorded = {str(entry["name"]) for entry in r.files}
    if folder.is_dir():
        for extra in sorted(p.name for p in folder.iterdir() if p.name not in recorded):
            errors.append(f"{r.asset_dir}/{extra}: not a file of the record; only the recorded files may lie there")
    evidence = root / str(r.checksums["evidence_dir"])
    for key in ("listing_file", "model_card_file", "upstream_checksums_file"):
        path = evidence / str(r.checksums[key])
        if not path.is_file():
            errors.append(f"missing evidence file {path.relative_to(root).as_posix()}")
        elif sha256_file(path) != r.checksums[f"{key}_sha256"]:
            errors.append(f"{path.relative_to(root).as_posix()} differs from the recorded SHA-256")
    errors.extend(evidence_errors(r, evidence))
    return errors


def bytes_errors(entry: Dict[str, object], path: Path, label: str) -> List[str]:
    if not path.is_file():
        return [f"missing transliteration model file {label}"]
    data = path.read_bytes()
    errors: List[str] = []
    if len(data) != int(entry["bytes"]):  # type: ignore[arg-type]
        errors.append(f"{label}: size differs from the record")
    if hashlib.sha256(data).hexdigest() != entry["sha256"]:
        errors.append(f"{label}: SHA-256 differs from the record")
    if entry.get("git_blob_id") and git_blob_id(data) != entry["git_blob_id"]:
        errors.append(f"{label}: git blob id differs from the record")
    return errors


def evidence_errors(r: TranslitRecord, evidence: Path) -> List[str]:
    """The saved listing of the upstream revision must state what the record states."""
    errors: List[str] = []
    listing_path = evidence / str(r.checksums["listing_file"])
    if listing_path.is_file():
        listing = json.loads(listing_path.read_text(encoding="utf-8"))
        if listing.get("sha") != r.revision:
            errors.append("the saved file listing is not of the recorded upstream revision")
        if (listing.get("cardData") or {}).get("license") != r.licence["spdx"].lower():
            errors.append("the saved file listing does not state the recorded licence for the model repository")
        by_path = {str(s.get("rfilename")): s for s in listing.get("siblings", [])}
        for entry in r.files:
            listed = by_path.get(str(entry["upstream_path"]))
            if listed is None:
                errors.append(f"the saved file listing does not name {entry['upstream_path']}")
                continue
            if listed.get("size") != entry["bytes"]:
                errors.append(f"the saved file listing gives another size for {entry['upstream_path']}")
            if entry["checksum_source"] == "huggingface-lfs-sha256":
                if (listed.get("lfs") or {}).get("sha256") != entry["sha256"]:
                    errors.append(f"the saved file listing gives another SHA-256 for {entry['upstream_path']}")
            elif listed.get("blobId") != entry.get("git_blob_id"):
                errors.append(f"the saved file listing gives another git blob id for {entry['upstream_path']}")
    card = evidence / str(r.checksums["model_card_file"])
    if card.is_file() and not re.search(r"^license:\s*mit\s*$", card.read_text(encoding="utf-8"), re.MULTILINE):
        errors.append("the saved model card does not declare 'license: mit'")
    sums = evidence / str(r.checksums["upstream_checksums_file"])
    if sums.is_file():
        rows = [line.split() for line in sums.read_text(encoding="utf-8").splitlines() if line.strip()]
        listed = {row[-1].lstrip("*"): row[0] for row in rows}
        covered = sorted(str(e["upstream_path"]) for e in r.files if str(e["upstream_path"]) in listed)
        if covered != sorted(r.checksums.get("listed_by_upstream", [])):
            errors.append(
                "upstream's checksum list names other bundled files (" + ", ".join(covered) + ") than "
                "checksums.listed_by_upstream: compare them and rewrite checksums.statement"
            )
        for entry in r.files:
            stated = listed.get(str(entry["upstream_path"]))
            if stated is not None and stated != entry["sha256"]:
                errors.append(f"upstream's checksum list gives another SHA-256 for {entry['upstream_path']}")
    notice = (r.repo_root / r.asset_dir / str(r.file("licence-notice")["name"]))
    if notice.is_file():
        text = notice.read_text(encoding="utf-8")
        if not text.startswith("MIT License") or r.copyright not in text:
            errors.append(f"{r.asset_dir}/{notice.name} is not the MIT licence text with the recorded copyright line")
    return errors


def uncleared_errors(r: TranslitRecord) -> List[str]:
    errors: List[str] = []
    for name in voice_model.tracked_files(r.repo_root):
        if ASSET_PATH_RE.match(name) and name.rsplit("/", 1)[-1] in UNCLEARED_NAMES:
            errors.append(f"{name}: an upstream file that is not cleared for distribution lies in an asset folder")
    return errors


# ---------------------------------------------------------------------------------------------
# Derived statements
# ---------------------------------------------------------------------------------------------

wrap = voice_model.wrap


def model_names(r: TranslitRecord, code: bool = False) -> str:
    names = [f"`{entry['name']}`" if code else str(entry["name"]) for entry in r.model_files()]
    return ", ".join(names[:-1]) + " and " + names[-1]


def training_sentence(r: TranslitRecord) -> str:
    return f"Training data of the model: {str(r.training['statement'])[0].lower()}{str(r.training['statement'])[1:]}"


def notice_text(r: TranslitRecord) -> str:
    """The body of the model's section of NOTICE: plain text, wrapped like the rest of the file."""
    notice_name = r.file("licence-notice")["name"]
    paragraphs = [
        f"Model files (MIT License, not Apache-2.0). The {r.name} model files {model_names(r)} under "
        f"{r.package_dir}/ are {r.copyright} and are licensed under the MIT License. They are a separate "
        f"work from Akshar's Apache-2.0 code: Akshar's licence does not apply to them and their licence does "
        f"not apply to Akshar's code. Upstream's licence text, with its copyright line, is bundled next to "
        f"them as {notice_name} and is shown in Settings -> About -> Third-party licenses.",
        f"Credit: {r.attribution}",
        f"The files are byte-identical to {r.model_repo} at revision {r.revision}. They are provided "
        f"\"as is\", without warranty of any kind, as the MIT License sets out. This credit does not mean "
        f"that {r.author} endorses Project Akshar.",
        training_sentence(r),
        f"Every build of {EDITIONS_TEXT} contains these files. Inference runs on the device through ONNX "
        f"Runtime, Copyright (c) Microsoft Corporation, under the MIT License; the Strict Offline Edition "
        f"links it for transliteration only. Upstream's lexicons, counts and context resources are not "
        f"bundled.",
    ]
    return "\n".join(wrap(p) for p in paragraphs)


def render_model_library(r: TranslitRecord) -> str:
    entry = {
        "uniqueId": MODEL_GROUP,
        "name": f"{r.name} model (Romanized Nepali transliteration weights)",
        "artifactVersion": r.revision[:7],
        "description": (
            f"{r.attribution} Bundled in {EDITIONS_TEXT}: {model_names(r)} exactly as upstream publishes "
            f"them ({r.model_repo} at revision {r.revision}, folder {r.profile}/), with upstream's licence text "
            f"{r.file('licence-notice')['name']} next to them. {r.copyright}. The model files are a separate work "
            f"under the MIT License: Akshar's Apache-2.0 licence does not apply to them, and their licence does "
            f"not apply to Akshar's code. They come without warranty of any kind. This credit does not mean that "
            f"{r.author} endorses Akshar. {training_sentence(r)} Upstream's lexicons, counts and context "
            f"resources are not bundled. Inference runs on the device through ONNX Runtime (MIT, Microsoft)."
        ),
        "developers": [{"name": r.author, "organisationUrl": r.model_repo}],
        "website": r.model_repo,
        "licenses": [LICENCE_ENTRY_ID],
    }
    return json.dumps(entry, indent=2, ensure_ascii=False) + "\n"


def render_licence_entry(r: TranslitRecord) -> str:
    entry = {
        "hash": LICENCE_ENTRY_ID,
        "name": f"MIT License ({r.name} model files, upstream licence text)",
        "url": r.licence["upstream_notice_pinned_url"],
        "content": r.notice_bytes().decode("utf-8"),
    }
    return json.dumps(entry, indent=2, ensure_ascii=False) + "\n"


WHOLE_FILES: Dict[str, Callable[[TranslitRecord], str]] = {
    MODEL_LIBRARY: render_model_library,
    LICENCE_ENTRY: render_licence_entry,
}


def inline_values(r: TranslitRecord) -> Dict[str, str]:
    source = (
        f"{r.copyright} ([`NikitHamal/transliteration-lm`]({r.model_repo}) @ `{r.revision}`, `{r.profile}/` "
        f"and `LICENSE`)"
    )
    licence = (
        f"**MIT** (upstream's licence text is bundled as `{r.file('licence-notice')['name']}`, see "
        f"[upstream]({r.licence['upstream_notice_pinned_url']}); full text below)"
    )
    notes = (
        f"{r.attribution} Bundled byte for byte in {EDITIONS_TEXT}. A separate work from Akshar's "
        f"Apache-2.0 code: neither licence extends to the other. {training_sentence(r)} Upstream's lexicons, "
        f"counts and context resources (`lex_ne.tsv`, `lex_hi.tsv`, `subword_lm.tsv`, `freq_ne.bin`, `ctx_vocab.txt`, "
        f"`ctx.int8.onnx`, `direct_ne.tsv`) are not bundled. SHA-256 values, the upstream revision and where each "
        f"checksum comes from are in `{RECORD_FILE}` and are checked by "
        f"`tools/provenance/translit_model.py --check` and `tools/sbom/validate_compliance.py`. See "
        f"`docs/architecture/NEURAL_TRANSLITERATION_RUNTIME.md`."
    )
    wiki_notes = (
        f"{r.attribution} Bundled byte for byte in {EDITIONS_TEXT}. A separate work from the Apache-2.0 "
        f"code; neither licence extends to the other."
    )
    return {
        "licence": r.licence["short_name"],
        "attribution": r.attribution,
        "revision": r.revision,
        "tpn-source": source,
        "tpn-licence": licence,
        "tpn-notes": notes,
        "wiki-notes": wiki_notes,
    }


CHECKSUM_SOURCES = {
    "huggingface-lfs-sha256": "LFS metadata of the revision",
    "computed-from-download": "computed; git blob id matches the revision",
}


def block_files(r: TranslitRecord) -> str:
    lines = [
        f"`{r.asset_dir}/` holds five files, all exactly as upstream publishes them "
        f"({r.changes_sentence()[:-1]}), from <{r.model_repo}> at revision `{r.revision}` "
        f"({r.rec['model_repository_revision_date_utc']}), checked on {r.rec['verified_date_utc']}.",
        "",
        "| Role | File | Upstream path | Licence | Bytes | SHA-256 | Source of the checksum |",
        "| --- | --- | --- | --- | --- | --- | --- |",
    ]
    for entry in r.files:
        lines.append(
            f"| {entry['label']} | `{entry['name']}` | `{entry['upstream_path']}` | {r.licence['short_name']} | "
            f"{int(entry['bytes']):,} | `{entry['sha256']}` | "  # type: ignore[arg-type]
            f"{CHECKSUM_SOURCES[str(entry['checksum_source'])]} |"
        )
    lines.extend([
        "",
        f"{r.checksums['statement']}",
        "",
        f"The file listing, the model card and upstream's checksum list of that revision are kept in "
        f"`{r.checksums['evidence_dir']}/`. To reproduce the files: "
        f"`python3 tools/provenance/translit_model.py --fetch <empty folder>`.",
        "",
        f"{training_sentence(r)}",
    ])
    return "\n".join(lines)


def block_not_bundled(r: TranslitRecord) -> str:
    lines = ["| Upstream file | Why Akshar does not bundle it |", "| --- | --- |"]
    for entry in r.rec["upstream_files_not_bundled"]:  # type: ignore[union-attr]
        lines.append(f"| {entry['name']} | {entry['reason']} |")
    return "\n".join(lines)


def block_separation(r: TranslitRecord) -> str:
    lines = [
        "| Part | Where | Holder | Licence |",
        "| --- | --- | --- | --- |",
        "| Akshar's code that runs the model: beam search, lifecycle, row merging | `core/nepali-linguistics/`, "
        "`app/src/main/kotlin/.../ime/nlp/nepali/neural/` | The Akshar Contributors | **Apache-2.0** |",
        f"| {r.name} model files: {model_names(r, code=True)} | `{r.asset_dir}/` | {r.copyright} | **MIT** |",
        f"| Upstream's licence text `{r.file('licence-notice')['name']}` | `{r.asset_dir}/` | {r.copyright} | "
        f"**MIT** |",
        "| ONNX Runtime | Maven dependency of every edition | Microsoft Corporation | **MIT** |",
        "",
        "The model files are data that the app loads at run time. They are a separate work: the Apache-2.0 "
        "licence of the code does not apply to them, and their licence does not apply to the code. The two are "
        "kept apart in the tree as well: no Akshar source file lies in the model folder, and the model folder "
        "holds nothing but upstream's files. Anyone who redistributes a build that contains them passes on "
        f"both, each under its own licence, and keeps upstream's copyright line and licence text: \"{r.attribution}\"",
    ]
    return "\n".join(lines)


def block_licence_text(r: TranslitRecord) -> str:
    text = r.notice_bytes().decode("utf-8").rstrip("\n")
    return "```text\n" + text + "\n```"


BLOCKS: Dict[str, Callable[[TranslitRecord], str]] = {
    "files": block_files,
    "not-bundled": block_not_bundled,
    "separation": block_separation,
    "licence-text": block_licence_text,
}


# ---------------------------------------------------------------------------------------------
# Marks, derived files and the statements kept elsewhere
# ---------------------------------------------------------------------------------------------


def fill_marks(r: TranslitRecord, name: str, text: str, errors: List[str]) -> str:
    values = inline_values(r)

    def block(match: "re.Match[str]") -> str:
        maker = BLOCKS.get(match.group("id"))
        if maker is None:
            errors.append(f"{name}: unknown transliteration model block id {match.group('id')!r}")
            return match.group(0)
        lead = match.group("lead")
        body = "\n".join((lead + line) if line else line for line in maker(r).split("\n"))
        return f"{match.group('open')}{body}\n{match.group('close')}"

    def inline(match: "re.Match[str]") -> str:
        key = match.group("key")
        if key not in values:
            errors.append(f"{name}: unknown transliteration model value {key!r}")
            return match.group(0)
        return f"<!--translit:{key}-->{values[key]}<!--/translit-->"

    return INLINE_RE.sub(inline, BLOCK_RE.sub(block, text))


def planned(r: TranslitRecord) -> Tuple[Dict[str, str], List[str]]:
    """Every file this tool owns or fills, with the text it must have."""
    errors: List[str] = []
    out: Dict[str, str] = {name: maker(r) for name, maker in WHOLE_FILES.items()}
    self_names = {"tools/provenance/translit_model.py", "tools/provenance/test_translit_model.py",
                  "tools/provenance/README.md"}
    for name in voice_model.tracked_files(r.repo_root):
        if name in out or name in self_names:
            continue
        text = voice_model.read_text(r.repo_root, name)
        if text is None or not ANY_MARK_RE.search(text):
            continue
        out[name] = fill_marks(r, name, text, errors)
    return out, errors


def mark_errors(r: TranslitRecord) -> List[str]:
    errors: List[str] = []
    for name, (blocks, inlines) in REQUIRED_MARKS.items():
        text = voice_model.read_text(r.repo_root, name)
        if text is None:
            errors.append(f"missing {name}, which must carry statements about the transliteration model")
            continue
        found_blocks = {m.group("id") for m in BLOCK_RE.finditer(text)}
        found_inline = {m.group("key") for m in INLINE_RE.finditer(text)}
        for block_id in blocks:
            if block_id not in found_blocks:
                errors.append(f"{name}: the transliteration model block {block_id!r} is gone")
        for key in inlines:
            if key not in found_inline:
                errors.append(f"{name}: the transliteration model value {key!r} is gone")
    return errors


def notice_errors(r: TranslitRecord) -> List[str]:
    errors: List[str] = []
    template = r.repo_root / NOTICE_TEMPLATE
    if not template.is_file() or template.read_text(encoding="utf-8").count(NOTICE_PLACEHOLDER) != 1:
        errors.append(f"{NOTICE_TEMPLATE} must hold {NOTICE_PLACEHOLDER} exactly once")
    wanted = notice_text(r)
    for name in NOTICE_FILES:
        path = r.repo_root / name
        if not path.is_file() or wanted not in path.read_text(encoding="utf-8"):
            errors.append(
                f"{name} does not hold the transliteration model section of the record: "
                "run python3 tools/provenance/sync.py"
            )
    return errors


def kotlin_errors(r: TranslitRecord) -> List[str]:
    path = r.repo_root / MODEL_PACK_KT
    if not path.is_file():
        return [f"missing {MODEL_PACK_KT}"]
    text = path.read_text(encoding="utf-8")
    errors: List[str] = []
    relative = r.package_dir[len("assets/"):]
    wanted = [
        (f'PACK_ID = "{MODEL_GROUP}"', "the id of the record"),
        (f'DISPLAY_NAME = "{r.name}"', "the name of the model"),
        (f'PROFILE = "{r.profile}"', "the upstream profile"),
        (f'AUTHOR = "{r.author}"', "the author"),
        (f'MODEL_REPOSITORY = "{r.model_repo}"', "the upstream repository"),
        (f'MODEL_REVISION = "{r.revision}"', "the upstream revision"),
        (f'CODE_REPOSITORY = "{r.code_repo}"', "the code repository"),
        (f'LICENSE_NAME = "{r.licence["short_name"]}"', "the name of the licence"),
        (f'ASSET_DIR = "{relative}"', "the asset folder"),
    ]
    for entry in r.files:
        wanted.append((f'"{entry["name"]}"', f"the file name {entry['name']}"))
        wanted.append((f'"{entry["sha256"]}"', f"the SHA-256 of {entry['name']}"))
        wanted.append((f"{int(entry['bytes']):_}L", f"the size of {entry['name']}"))  # type: ignore[arg-type]
    for needle, what in wanted:
        if needle not in text:
            errors.append(f"{MODEL_PACK_KT} does not state {what} as the record does ({needle})")
    stated = set(re.findall(r'"([0-9a-f]{64})"', text))
    extra = stated - {str(entry["sha256"]) for entry in r.files}
    if extra:
        errors.append(f"{MODEL_PACK_KT} states a SHA-256 the record does not: {sorted(extra)}")
    return errors


def build_errors(r: TranslitRecord) -> List[str]:
    """The Gradle build names the files it requires, and git must leave their bytes alone."""
    errors: List[str] = []
    gradle = r.repo_root / GRADLE_FILE
    if not gradle.is_file():
        return [f"missing {GRADLE_FILE}"]
    text = gradle.read_text(encoding="utf-8")
    relative = r.package_dir[len("assets/"):]
    root = r.asset_dir[len("app/"): -len(relative) - 1]
    for needle, what in (
        (f'val neuralModelAssetRoot = "{root}"', "the asset root of the model"),
        (f'val neuralModelAssetDir = "{relative}"', "the folder of the model"),
    ):
        if needle not in text:
            errors.append(f"{GRADLE_FILE} does not state {what} as the record does ({needle})")
    match = re.search(r"val neuralModelFiles = listOf\((?P<names>[^)]*)\)", text)
    named = set(re.findall(r'"([^"]+)"', match.group("names"))) if match else set()
    if named != {str(entry["name"]) for entry in r.files}:
        errors.append(f"{GRADLE_FILE}: neuralModelFiles and the files of the record differ")
    # Every build of every edition carries the model and the runtime that runs it: the record says
    # so, and no build property or flavor condition decides it.
    if r.group.get("editions") != EDITIONS or "build_property" in r.group:
        errors.append(f"{RECORD_FILE}: group {MODEL_GROUP}: editions must be {EDITIONS!r}, without a build property")
    if "akshar.neural" in text or text.count("assets.directories += neuralModelAssetRoot") != 1:
        errors.append(f"{GRADLE_FILE} must add {root} to the main source set, once and without a build property")
    if not re.search(r"^    implementation\(libs\.onnxruntime\.android\)$", text, re.MULTILINE):
        errors.append(f"{GRADLE_FILE} must link ONNX Runtime into every edition (implementation, not per flavor)")
    attributes = r.repo_root / GITATTRIBUTES
    rule = f"{r.asset_dir}/* -text"
    if not attributes.is_file() or rule not in attributes.read_text(encoding="utf-8").splitlines():
        errors.append(f"{GITATTRIBUTES} must hold the line '{rule}' so that git never rewrites a byte of the files")
    return errors


def selftest_errors(r: TranslitRecord) -> List[str]:
    """The reference answers of the parity self-test belong to the recorded model files, are the bytes
    their record states and are packaged by debug builds only. A record without the group has no
    self-test and nothing to compare."""
    group = voice_model.find_group(r.prov, SELFTEST_GROUP)
    if group is None:
        return []
    entry = group.get("file_record")
    if not isinstance(entry, dict):
        return [f"{RECORD_FILE}: group {SELFTEST_GROUP} has no file_record"]
    errors: List[str] = []
    for key, wanted in (
        ("editions", EDITIONS),
        ("build_types", ["debug"]),
    ):
        if group.get(key) != wanted:
            errors.append(f"{RECORD_FILE}: group {SELFTEST_GROUP}: {key} must be {wanted!r}")
    if "build_property" in group:
        errors.append(f"{RECORD_FILE}: group {SELFTEST_GROUP}: no build property decides what is packaged")
    asset_file = str(entry.get("asset_file", ""))
    match = ASSET_PATH_RE.match(asset_file)
    relative = asset_file[match.end():] if match else ""
    if not match or group.get("asset_globs") != [relative] or relative.split("/")[-1] != entry.get("name"):
        errors.append(f"{RECORD_FILE}: group {SELFTEST_GROUP}: asset_globs, name and asset_file name different files")
        return errors
    if relative.startswith(r.package_dir[len("assets/"):] + "/"):
        errors.append(f"{RECORD_FILE}: group {SELFTEST_GROUP}: the file must not lie in the folder of the model")
    path = r.repo_root / asset_file
    if not path.is_file():
        return errors + [f"missing {asset_file}"]
    data = path.read_bytes()
    if len(data) != entry.get("bytes") or hashlib.sha256(data).hexdigest() != entry.get("sha256"):
        errors.append(f"{asset_file} is not the file its record states (size or SHA-256)")
    try:
        content = json.loads(data.decode("utf-8"))
        model = content["model"]
        vectors = content["vectors"]
        schema = content["schema"]
    except (ValueError, KeyError, TypeError):
        return errors + [f"{asset_file} is not a parity self-test file"]
    if schema != SELFTEST_SCHEMA or entry.get("schema") != SELFTEST_SCHEMA:
        errors.append(f"{asset_file}: schema is not {SELFTEST_SCHEMA}")
    if len(vectors) != entry.get("vectors"):
        errors.append(f"{asset_file} holds {len(vectors)} vectors, its record states {entry.get('vectors')}")
    wanted_model = {
        "profile": r.profile,
        "encoder_sha256": r.file("encoder")["sha256"],
        "decoder_sha256": r.file("decoder")["sha256"],
    }
    if model != wanted_model:
        errors.append(f"{asset_file} was not computed with the recorded model files: write it again")
    kotlin = r.repo_root / SELFTEST_KT
    if not kotlin.is_file() or f'ASSET_PATH = "{relative}"' not in kotlin.read_text(encoding="utf-8"):
        errors.append(f"{SELFTEST_KT} does not read {relative}")
    gradle = r.repo_root / GRADLE_FILE
    text = gradle.read_text(encoding="utf-8") if gradle.is_file() else ""
    root = asset_file[len("app/"): -len(relative) - 1]
    debug_only = re.search(
        r'maybeCreate\("debug"\)\.apply \{[^}]*\n\s*assets\.directories \+= neuralSelfTestAssetRoot',
        text,
    )
    if f'val neuralSelfTestAssetRoot = "{root}"' not in text or not debug_only:
        errors.append(f"{GRADLE_FILE} must add {root} to the debug source set")
    if text.count("assets.directories += neuralSelfTestAssetRoot") != 1:
        errors.append(f"{GRADLE_FILE} must add the self-test assets in one place only (the debug source set)")
    attributes = r.repo_root / GITATTRIBUTES
    rule = f"{asset_file} -text"
    if not attributes.is_file() or rule not in attributes.read_text(encoding="utf-8").splitlines():
        errors.append(f"{GITATTRIBUTES} must hold the line '{rule}' so that git never rewrites a byte of the file")
    return errors


def about_errors(r: TranslitRecord) -> List[str]:
    """The About screen shows the credit; its string must be the record's credit, word for word."""
    path = r.repo_root / ABOUT_STRINGS
    if not path.is_file():
        return [f"missing {ABOUT_STRINGS}, which holds the credit shown on the About screen"]
    wanted = f'<string name="{ABOUT_CREDIT_STRING}" translatable="false">{r.attribution}</string>'
    if wanted not in path.read_text(encoding="utf-8"):
        return [f"{ABOUT_STRINGS} does not state the credit ({ABOUT_CREDIT_STRING}) as the record does"]
    return []


def check(repo_root: Path) -> List[str]:
    r = TranslitRecord(repo_root)
    errors = record_errors(r) + file_errors(r) + uncleared_errors(r)
    if not (repo_root / r.asset_dir / str(r.file("licence-notice")["name"])).is_file():
        # The licence entry and one block are written from this file: without it nothing can be compared.
        return errors
    wanted, mark_problems = planned(r)
    errors.extend(mark_problems)
    for name, text in sorted(wanted.items()):
        path = repo_root / name
        if not path.is_file():
            errors.append(f"missing derived file {name}: run python3 tools/provenance/translit_model.py")
        elif path.read_text(encoding="utf-8") != text:
            errors.append(f"{name} is out of step with the record: run python3 tools/provenance/translit_model.py")
    errors.extend(mark_errors(r))
    errors.extend(notice_errors(r))
    errors.extend(kotlin_errors(r))
    errors.extend(build_errors(r))
    errors.extend(selftest_errors(r))
    errors.extend(about_errors(r))
    return errors


def write(repo_root: Path) -> List[str]:
    r = TranslitRecord(repo_root)
    problems = record_errors(r) + file_errors(r)
    if problems:
        raise SystemExit("the record or the bundled files are wrong; nothing written:\n  " + "\n  ".join(problems))
    wanted, mark_problems = planned(r)
    if mark_problems:
        raise SystemExit("nothing written:\n  " + "\n  ".join(mark_problems))
    written: List[str] = []
    for name, text in sorted(wanted.items()):
        path = repo_root / name
        if path.is_file() and path.read_text(encoding="utf-8") == text:
            continue
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(text, encoding="utf-8")
        written.append(name)
    return written


# ---------------------------------------------------------------------------------------------
# Reproducing the files
# ---------------------------------------------------------------------------------------------


def download(url: str) -> bytes:
    """One anonymous public request. No account, no token, no header that names the project."""
    request = urllib.request.Request(url, headers={"User-Agent": "python-urllib"})
    with urllib.request.urlopen(request, timeout=120) as response:  # noqa: S310 (https address of the record)
        return response.read()


def fetch(repo_root: Path, target: Path, get: Callable[[str], bytes] = download) -> List[str]:
    """Downloads the recorded files into [target] and returns what is wrong; nothing wrong, nothing returned.

    A file that differs from the record is not written.
    """
    r = TranslitRecord(repo_root)
    if not r.model_repo.startswith("https://huggingface.co/"):
        return [f"{RECORD_FILE}: the model repository is not an https address of the expected host"]
    target.mkdir(parents=True, exist_ok=True)
    if any(target.iterdir()):
        return [f"{target} is not empty: give an empty folder, so that nothing unrecorded ends up next to the files"]
    errors: List[str] = []
    for entry in r.files:
        url = r.download_url(entry)
        try:
            data = get(url)
        except Exception as error:  # noqa: BLE001 (any failure is reported with the address)
            errors.append(f"{url}: {error}")
            continue
        problems: List[str] = []
        if len(data) != int(entry["bytes"]):  # type: ignore[arg-type]
            problems.append("size differs from the record")
        if hashlib.sha256(data).hexdigest() != entry["sha256"]:
            problems.append("SHA-256 differs from the record")
        if problems:
            errors.append(f"{url}: {'; '.join(problems)}; not written")
            continue
        (target / str(entry["name"])).write_bytes(data)
    return errors


def main(argv: Optional[Sequence[str]] = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.split("\n", 1)[0])
    parser.add_argument("--repo-root", type=Path, default=REPO_ROOT)
    parser.add_argument("--check", action="store_true", help="write nothing; fail when anything is out of step")
    parser.add_argument("--fetch", type=Path, metavar="DIR",
                        help="download the recorded files from the pinned upstream revision into the empty folder DIR")
    args = parser.parse_args(argv)
    root = args.repo_root.resolve()
    if args.fetch is not None:
        errors = fetch(root, args.fetch)
        for error in errors:
            print(f"[TRANSLIT MODEL] {error}", file=sys.stderr)
        if errors:
            return 1
        print(f"The recorded files of {MODEL_GROUP} are in {args.fetch}, each with the recorded SHA-256.")
        return 0
    if args.check:
        errors = check(root)
        for error in errors:
            print(f"[TRANSLIT MODEL] {error}", file=sys.stderr)
        if errors:
            print(f"\n{len(errors)} statement(s) about the transliteration model are out of step.", file=sys.stderr)
            return 1
        print("Every statement about the bundled transliteration model agrees with its record.")
        return 0
    written = write(root)
    for name in written:
        print(f"wrote {name}")
    print(f"{len(written)} file(s) written." if written else "Nothing to write: everything agrees with the record.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
