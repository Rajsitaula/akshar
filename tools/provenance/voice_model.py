#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Keeps every statement about the bundled voice model in step with the one record of it.

The record is ``model_record`` of the group ``shrota-tiny-v9-model`` in ``docs/ASSET_PROVENANCE.json``
(the word-boundary rules have ``file_record`` in the group ``shrota-boundary-rules``). It holds the
licence, the upstream revisions and dates, the checksum of every bundled file, the credit line and
the evidence of the relicensing. Nothing else states those on its own authority:

    python3 tools/provenance/voice_model.py            # write every derived statement
    python3 tools/provenance/voice_model.py --check    # write nothing; fail when anything is out of step

What is derived:

* whole files: the two in-app Third-party licenses entries and the licence entry they point to;
* the voice section of ``NOTICE`` and of its copy inside the APK. ``tools/provenance/sync.py`` writes
  those two files; it takes the section from here, and this tool checks that they hold it;
* marked blocks in any tracked text file::

      <!-- AKSHAR:VOICE-MODEL:START id="files" --> ... <!-- AKSHAR:VOICE-MODEL:END id="files" -->

* single values inside a sentence or a table cell: ``<!--voice:licence-->CC BY 4.0<!--/voice-->``.

The check also proves that the bundled files are the recorded ones (bytes and SHA-256), that the
evidence files are the recorded ones, that upstream's checksum list names the same digests, that the
constants of ``ShrotaModelPack.kt`` agree with the record, and that no statement of the superseded
licence is left outside the historical records listed in ``HISTORY_FILES``.

``tools/sbom/generate_sbom.py`` and ``tools/sbom/validate_compliance.py`` read the same record.

Python standard library only.
"""

from __future__ import annotations

import argparse
import fnmatch
import hashlib
import json
import re
import subprocess
import sys
import textwrap
from pathlib import Path
from typing import Callable, Dict, List, Mapping, Optional, Sequence, Tuple

TOOL_DIR = Path(__file__).resolve().parent
REPO_ROOT = TOOL_DIR.parent.parent

RECORD_FILE = "docs/ASSET_PROVENANCE.json"
MODEL_GROUP = "shrota-tiny-v9-model"
RULES_GROUP = "shrota-boundary-rules"
SCHEMA = "akshar-voice-model-record-v1"

NOTICE_TEMPLATE = "tools/provenance/templates/NOTICE.template"
NOTICE_PLACEHOLDER = "@@VOICE_MODEL_NOTICE@@"
NOTICE_FILES = ("NOTICE", "app/src/main/assets/license/notice.txt")

MODEL_LIBRARY = "app/src/main/config/libraries/shrota-tiny-v9-model.json"
CODE_LIBRARY = "app/src/main/config/libraries/shrota-asr.json"
LICENCE_ENTRY = "app/src/main/config/licenses/shrota-model-cc-by-4.0.json"
LICENCE_ENTRY_ID = "shrota-model-cc-by-4.0"
SUPERSEDED_LICENCE_ENTRY = "app/src/main/config/licenses/shrota-model-license-1.0.json"
MODEL_PACK_KT = "app/src/main/kotlin/dev/patrickgold/florisboard/ime/voice/shrota/ShrotaModelPack.kt"
ABOUT_STRINGS = "app/src/main/res/values/strings_dont_translate.xml"
ABOUT_CREDIT_STRING = "about__voice_model_credit__summary"

# "Offline Complete" is the public name of the Gradle flavor `voice` (called Offline Voice before v0.9.0-alpha.1).
EDITIONS_TEXT = "Offline Complete and Full Editions"

BLOCK_RE = re.compile(
    r"^(?P<open>(?P<lead>[ \t]*)(?P<style><!--|#) AKSHAR:VOICE-MODEL:START id=\"(?P<id>[a-z0-9-]+)\"(?: -->)?[ \t]*\n)"
    r"(?P<body>.*?)"
    r"^(?P<close>(?P=lead)(?P=style) AKSHAR:VOICE-MODEL:END id=\"(?P=id)\"(?: -->)?)",
    re.DOTALL | re.MULTILINE,
)
INLINE_RE = re.compile(r"<!--voice:(?P<key>[a-z0-9-]+)-->(?P<value>.*?)<!--/voice-->", re.DOTALL)
ANY_MARK_RE = re.compile(r"AKSHAR:VOICE-MODEL:(START|END)|<!--/?voice[:>-]")

TEXT_SUFFIXES = {
    ".md", ".txt", ".json", ".yml", ".yaml", ".py", ".kt", ".kts", ".svelte", ".ts", ".js", ".mjs", ".toml",
    ".properties", ".sh", ".xml", ".swift", ".html", ".css", ".template", ".gradle",
}
TEXT_NAMES = {"NOTICE", "LICENSE", "README", "AUTHORS"}
MAX_TEXT_BYTES = 3_000_000

# Marks that must be present, so that deleting a mark cannot hide a hand-written statement.
REQUIRED_MARKS: Dict[str, Tuple[Tuple[str, ...], Tuple[str, ...]]] = {
    # file: (block ids, inline keys)
    "THIRD_PARTY_NOTICES.md": (("training-data",), ("tpn-source", "tpn-licence", "tpn-notes")),
    "docs/architecture/VOICE_MODEL_DISTRIBUTION.md": (("files", "licence"), ()),
    "docs/LICENSING.md": (("separation",), ()),
    "wiki/Licensing.md": ((), ("tpn-source", "tpn-licence", "wiki-notes")),
}

# Statements of the licence the model files had until 2026-12-23. Outside the records below they
# are stale and the check fails on them.
STALE_PATTERNS: Tuple[Tuple[str, "re.Pattern[str]"], ...] = (
    ("the superseded licence name", re.compile(r"Shrota Model License", re.IGNORECASE)),
    ("the superseded licence id", re.compile(r"shrota-model-license")),
    ("the checksum of the superseded licence notice", re.compile(r"6d3224bf3120abf7")),
    ("the superseded licence status", re.compile(r"source-available-redistributable-unmodified")),
    ("'not open source' said of the model files", re.compile(
        r"model (files|weights) are not open source|files are NOT open source|not an open-source licen[cs]e",
        re.IGNORECASE,
    )),
)
# Records of what was true before, and the upstream texts that name the earlier licence themselves.
HISTORY_FILES: Tuple[str, ...] = (
    RECORD_FILE,
    "CHANGELOG.md",
    ".github/release-notes/*",
    "fastlane/metadata/android/*/changelogs/*",
    "tools/provenance/voice_model.py",
    "tools/provenance/test_voice_model.py",
    "tools/provenance/evidence/shrota-tiny-v9/*",
    "app/src/shrota/assets/voice/shrota/LICENSE-MODELS.md",
    LICENCE_ENTRY,
    "docs/architecture/VOICE_MODEL_DISTRIBUTION.md",
    "docs/research/SHROTA_TRAINING_DATA_LICENCES.md",
    "docs/research/SHROTA_ASR_FEASIBILITY.md",
    "benchmarks/voice/DATASET_RESEARCH.md",
    "benchmarks/reports/shrota-model-optimization.md",
    "benchmarks/reports/shrota-numbers.md",
)


def sha256_file(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as handle:
        for chunk in iter(lambda: handle.read(1 << 20), b""):
            digest.update(chunk)
    return digest.hexdigest()


def find_group(prov: Mapping[str, object], group_id: str) -> Optional[Dict[str, object]]:
    for group in prov.get("bundled_asset_groups", []):  # type: ignore[union-attr]
        if isinstance(group, dict) and group.get("id") == group_id:
            return group
    return None


def pinned_sha256(prov: Mapping[str, object]) -> Dict[str, str]:
    """File name to SHA-256 for every file under ``assets/voice/shrota/``, from the record alone."""
    out: Dict[str, str] = {}
    model = find_group(prov, MODEL_GROUP)
    if model and isinstance(model.get("model_record"), dict):
        for entry in model["model_record"].get("files", []):  # type: ignore[union-attr]
            out[str(entry["name"])] = str(entry["sha256"])
    rules = find_group(prov, RULES_GROUP)
    if rules and isinstance(rules.get("file_record"), dict):
        entry = rules["file_record"]
        out[str(entry["name"])] = str(entry["sha256"])  # type: ignore[index]
    return out


class VoiceRecord:
    """The record of the bundled voice model with the few values many statements need."""

    def __init__(self, repo_root: Path) -> None:
        self.repo_root = repo_root
        path = repo_root / RECORD_FILE
        if not path.is_file():
            raise SystemExit(f"missing {RECORD_FILE}")
        prov: Dict[str, object] = json.loads(path.read_text(encoding="utf-8"))
        self.prov = prov
        group = find_group(prov, MODEL_GROUP)
        rules = find_group(prov, RULES_GROUP)
        if group is None or rules is None:
            raise SystemExit(f"{RECORD_FILE} has no group {MODEL_GROUP} or {RULES_GROUP}")
        rec = group.get("model_record")
        if not isinstance(rec, dict) or rec.get("schema") != SCHEMA:
            raise SystemExit(f"{RECORD_FILE}: group {MODEL_GROUP} has no model_record ({SCHEMA})")
        if not isinstance(rules.get("file_record"), dict):
            raise SystemExit(f"{RECORD_FILE}: group {RULES_GROUP} has no file_record")
        self.group = group
        self.rules_group = rules
        self.rec: Dict[str, object] = rec
        self.rules: Dict[str, object] = rules["file_record"]  # type: ignore[assignment]
        self.licence: Dict[str, str] = rec["licence"]  # type: ignore[assignment]
        self.relicensing: Dict[str, object] = rec["relicensing"]  # type: ignore[assignment]
        self.verified: Dict[str, str] = rec["verified_against"]  # type: ignore[assignment]
        self.bundled_from: Dict[str, str] = rec["bundled_from"]  # type: ignore[assignment]
        self.files: List[Dict[str, object]] = list(rec["files"])  # type: ignore[arg-type]
        self.asset_dir: str = str(rec["asset_dir"])
        self.author: str = str(rec["author"])
        self.copyright: str = str(rec["copyright_notice"])
        self.code_repo: str = str(rec["code_repository"])
        self.model_repo: str = str(rec["model_repository"])
        self.attribution: str = str(rec["attribution"])
        self.name: str = str(rec["display_name"])

    def file(self, role: str) -> Dict[str, object]:
        for entry in self.files:
            if entry["role"] == role:
                return entry
        raise SystemExit(f"{RECORD_FILE}: model_record lists no file with role {role!r}")

    def weight_files(self) -> List[Dict[str, object]]:
        return [entry for entry in self.files if entry["role"] != "licence-notice"]

    def notice_bytes(self) -> bytes:
        return (self.repo_root / self.asset_dir / str(self.file("licence-notice")["name"])).read_bytes()

    def changes_sentence(self) -> str:
        return "Changes: none." if self.rec["changes"] == "none" else f"Changes: {self.rec['changes']}."


# ---------------------------------------------------------------------------------------------
# What the record must say
# ---------------------------------------------------------------------------------------------


def record_errors(r: VoiceRecord) -> List[str]:
    errors: List[str] = []
    spdx = r.licence.get("spdx")
    if r.group.get("license_spdx") != spdx:
        errors.append(f"{RECORD_FILE}: license_spdx of {MODEL_GROUP} differs from model_record.licence.spdx")
    if "license_name" in r.group:
        errors.append(f"{RECORD_FILE}: {MODEL_GROUP} must state its licence as license_spdx only")
    for needle, what in (
        (r.author, "the author"),
        (r.code_repo, "the upstream repository"),
        (r.licence["url"], "the address of the licence"),
        (r.licence["short_name"], "the name of the licence"),
        (r.changes_sentence(), "whether the files were changed"),
    ):
        if needle not in r.attribution:
            errors.append(f"{RECORD_FILE}: the credit line of the voice model does not state {what} ({needle})")
    declared = {str(entry["changes"]) for entry in r.files} | {str(r.rules["changes"])}
    if declared != {str(r.rec["changes"])}:
        errors.append(f"{RECORD_FILE}: the files of the voice model disagree about 'changes': {sorted(declared)}")
    globs = {str(g) for g in r.group.get("asset_globs", [])}  # type: ignore[union-attr]
    names = {f"voice/shrota/{entry['name']}" for entry in r.files}
    if globs != names:
        errors.append(f"{RECORD_FILE}: asset_globs of {MODEL_GROUP} and model_record.files differ")
    for key in ("code_repository_commit", "model_repository_commit", "statement_on_earlier_copies",
                "previous_licence_name", "previous_notice_sha256", "evidence_dir"):
        if not r.relicensing.get(key):
            errors.append(f"{RECORD_FILE}: model_record.relicensing has no {key}")
    for key in ("model_repository_revision", "model_repository_revision_date_utc", "verified_date_utc",
                "checksums_file_sha256"):
        if not r.verified.get(key):
            errors.append(f"{RECORD_FILE}: model_record.verified_against has no {key}")
    return errors


def file_errors(r: VoiceRecord) -> List[str]:
    """The bundled bytes, the evidence files and upstream's checksum list against the record."""
    errors: List[str] = []
    root = r.repo_root
    for entry in r.files + [r.rules]:
        path = root / r.asset_dir / str(entry["name"])
        if not path.is_file():
            errors.append(f"missing bundled voice file {r.asset_dir}/{entry['name']}")
            continue
        if path.stat().st_size != int(entry["bytes"]):  # type: ignore[arg-type]
            errors.append(f"{r.asset_dir}/{entry['name']}: size differs from the record")
        if sha256_file(path) != entry["sha256"]:
            errors.append(f"{r.asset_dir}/{entry['name']}: SHA-256 differs from the record")
    evidence = root / str(r.relicensing["evidence_dir"])
    previous = root / str(r.relicensing.get("previous_notice_copy", ""))
    if not previous.is_file():
        errors.append(f"missing copy of the superseded licence notice: {r.relicensing.get('previous_notice_copy')}")
    elif sha256_file(previous) != r.relicensing["previous_notice_sha256"]:
        errors.append("the copy of the superseded licence notice differs from the recorded SHA-256")
    sums = evidence / str(r.verified["checksums_file"])
    if not sums.is_file():
        errors.append(f"missing upstream checksum list: {sums.relative_to(root).as_posix()}")
    else:
        if sha256_file(sums) != r.verified["checksums_file_sha256"]:
            errors.append("the upstream checksum list differs from the recorded SHA-256")
        listed: Dict[str, str] = {}
        for line in sums.read_text(encoding="utf-8").splitlines():
            parts = line.split()
            if len(parts) == 2:
                listed[parts[1].lstrip("*")] = parts[0]
        for entry in r.files:
            if listed.get(str(entry["name"])) != entry["sha256"]:
                errors.append(f"upstream's checksum list does not give the recorded SHA-256 for {entry['name']}")
    return errors


# ---------------------------------------------------------------------------------------------
# Derived statements
# ---------------------------------------------------------------------------------------------


def wrap(text: str, indent: str = "   ", width: int = 79) -> str:
    return textwrap.fill(
        text, width=width, initial_indent=indent, subsequent_indent=indent,
        break_long_words=False, break_on_hyphens=False,
    )


def weight_names(r: VoiceRecord, code: bool = False) -> str:
    names = [f"`{entry['name']}`" if code else str(entry["name"]) for entry in r.weight_files()]
    return ", ".join(names[:-1]) + " and " + names[-1]


def training_sets(r: VoiceRecord) -> List[Dict[str, str]]:
    return list(r.rec["training_data_stated_by_upstream"])  # type: ignore[arg-type]


def training_sentence(r: VoiceRecord) -> str:
    """One sentence that credits the datasets upstream names, each with its holder, licence and address."""
    parts = [f"{d['name']}, {d['credit']}, {d['licence']} ({d['url']})" for d in training_sets(r)]
    return (
        "Training data, as upstream states it: " + "; ".join(parts) + ". The datasets are not part of the "
        "model files or of Akshar and keep their own licences."
    )


def notice_text(r: VoiceRecord) -> str:
    """The body of the voice section of NOTICE: plain text, wrapped like the rest of the file."""
    notice_name = r.file("licence-notice")["name"]
    paragraphs = [
        f"Code (MIT License). These editions port Shrota's feature extraction, greedy CTC decoding and "
        f"word-boundary post-processing to Kotlin and bundle its unmodified {r.rules['path']}, from "
        f"{r.code_repo} at commit {r.bundled_from['commit']}, {r.copyright}, under the MIT License.",
        f"Model files ({r.licence['short_name']}, not Apache-2.0). The {r.name} model files "
        f"{weight_names(r)} under assets/voice/shrota/ are {r.copyright} and are licensed under the "
        f"{r.licence['name']} ({r.licence['url']}). They are a separate work from Akshar's Apache-2.0 "
        f"code: Akshar's licence does not apply to them and their licence does not apply to Akshar's code. "
        f"Upstream's licence notice is bundled next to them as {notice_name}.",
        f"Credit: {r.attribution}",
        f"The files are byte-identical to {r.model_repo} at revision "
        f"{r.verified['model_repository_revision']}. They come without warranties, as section 5 of the "
        f"licence sets out. This credit does not mean that Shrota or {r.author} endorses Project Akshar.",
        training_sentence(r),
        "Inference uses ONNX Runtime, Copyright (c) Microsoft Corporation, under the MIT License. The Strict "
        "Offline Edition contains no voice typing code, no voice model and no microphone permission; the ONNX "
        "Runtime it links runs the transliteration model only.",
    ]
    return "\n".join(wrap(p) for p in paragraphs)


def render_model_library(r: VoiceRecord) -> str:
    model = r.file("model")
    others = [str(entry["name"]) for entry in r.weight_files() if entry["role"] != "model"]
    entry = {
        "uniqueId": MODEL_GROUP,
        "name": f"{r.name} model (Nepali speech recognition weights, {EDITIONS_TEXT})",
        "artifactVersion": r.bundled_from["commit"][:7],
        "description": (
            f"{r.attribution} The {EDITIONS_TEXT} bundle the {r.name} model files {model['name']} "
            f"(SHA-256 {model['sha256']}), {' and '.join(others)} exactly as upstream publishes them "
            f"({r.model_repo} at revision {r.verified['model_repository_revision']}), with upstream's licence "
            f"notice {r.file('licence-notice')['name']} next to them. {r.copyright}. The model files are a "
            f"separate work under {r.licence['short_name']}: Akshar's Apache-2.0 licence does not apply to them, "
            f"and their licence does not apply to Akshar's code. They come without warranties (section 5 of the "
            f"licence). This credit does not mean that Shrota or {r.author} endorses Akshar. The Strict Offline "
            f"Edition does not contain the model."
        ),
        "developers": [{"name": r.author, "organisationUrl": r.code_repo}],
        "website": r.code_repo,
        "licenses": [LICENCE_ENTRY_ID],
    }
    return json.dumps(entry, indent=2, ensure_ascii=False) + "\n"


def render_code_library(r: VoiceRecord) -> str:
    entry = {
        "uniqueId": "shrota-asr",
        "name": f"Shrota ASR (on-device Nepali voice typing, {EDITIONS_TEXT})",
        "artifactVersion": r.bundled_from["commit"][:7],
        "description": (
            f"Powered by Shrota ASR by {r.author} ({r.code_repo}, commit {r.bundled_from['commit']}). Akshar's "
            f"{EDITIONS_TEXT} port Shrota's MIT-licensed feature extraction, greedy CTC decoding and "
            f"word-boundary post-processing to Kotlin and bundle its unmodified MIT-licensed {r.rules['name']}. "
            f"The {r.name} model files are bundled separately under {r.licence['short_name']} (see the "
            f"'{r.name} model' entry). Inference runs through ONNX Runtime (MIT, Microsoft). The Strict Offline "
            f"Edition contains no voice typing code and no voice model; the ONNX Runtime it links runs the "
            f"transliteration model only."
        ),
        "developers": [{"name": r.author, "organisationUrl": r.code_repo}],
        "website": r.code_repo,
        "licenses": ["MIT"],
    }
    return json.dumps(entry, indent=2, ensure_ascii=False) + "\n"


def render_licence_entry(r: VoiceRecord) -> str:
    entry = {
        "hash": LICENCE_ENTRY_ID,
        "name": f"{r.licence['short_name']} ({r.name} model files, upstream notice)",
        "url": r.licence["legal_code_url"],
        "content": r.notice_bytes().decode("utf-8"),
    }
    return json.dumps(entry, indent=2, ensure_ascii=False) + "\n"


WHOLE_FILES: Dict[str, Callable[[VoiceRecord], str]] = {
    MODEL_LIBRARY: render_model_library,
    CODE_LIBRARY: render_code_library,
    LICENCE_ENTRY: render_licence_entry,
}


def inline_values(r: VoiceRecord) -> Dict[str, str]:
    source = (
        f"{r.copyright} ([`NikitHamal/asr`]({r.code_repo}) @ `{r.bundled_from['commit']}`, "
        f"`{r.bundled_from['path']}`; identical to [`NikitHamal/shrota-tiny-v9`]({r.model_repo}) @ "
        f"`{r.verified['model_repository_revision']}`)"
    )
    licence = (
        f"**{r.licence['short_name']}** ([`{r.licence['spdx']}`]({r.licence['url']}); upstream's notice is "
        f"bundled as `{r.file('licence-notice')['name']}`, see [upstream]({r.licence['upstream_notice_pinned_url']}))"
    )
    notes = (
        f"{r.attribution} Bundled byte for byte in the {EDITIONS_TEXT}. A separate work from Akshar's "
        f"Apache-2.0 code: neither licence extends to the other. SHA-256 values, the upstream revisions and "
        f"the evidence of the relicensing are in `{RECORD_FILE}` and are checked by "
        f"`tools/provenance/voice_model.py --check` and `tools/sbom/validate_compliance.py`. Not present in "
        f"the Strict Offline Edition. See `docs/architecture/VOICE_MODEL_DISTRIBUTION.md`."
    )
    wiki_notes = (
        f"{r.attribution} Bundled byte for byte in the {EDITIONS_TEXT} only. A separate work from the "
        f"Apache-2.0 code; neither licence extends to the other."
    )
    return {
        "licence": r.licence["short_name"],
        "licence-spdx": r.licence["spdx"],
        "attribution": r.attribution,
        "model-revision": r.verified["model_repository_revision"],
        "tpn-source": source,
        "tpn-licence": licence,
        "tpn-notes": notes,
        "wiki-notes": wiki_notes,
    }


def block_files(r: VoiceRecord) -> str:
    lines = [
        f"`{r.asset_dir}/` holds five files, all exactly as upstream publishes them ({r.changes_sentence()[:-1]}). "
        f"They were taken from <{r.code_repo}> at commit `{r.bundled_from['commit']}`. The model files are also "
        f"byte-identical to <{r.model_repo}> at revision `{r.verified['model_repository_revision']}` "
        f"({r.verified['model_repository_revision_date_utc']}), checked on {r.verified['verified_date_utc']}.",
        "",
        "| Role | File | Licence | Bytes | SHA-256 |",
        "| --- | --- | --- | --- | --- |",
    ]
    for entry in r.files:
        lines.append(
            f"| {entry['label']} | `{entry['name']}` | {r.licence['short_name']} | {int(entry['bytes']):,} | "  # type: ignore[arg-type]
            f"`{entry['sha256']}` |"
        )
    lines.append(
        f"| Word-boundary rules | `{r.rules['name']}` | MIT | {int(r.rules['bytes']):,} | `{r.rules['sha256']}` |"  # type: ignore[arg-type]
    )
    return "\n".join(lines)


def block_licence(r: VoiceRecord) -> str:
    rel = r.relicensing
    lines = [
        f"The model files ({weight_names(r, code=True)}) are {r.copyright} and are licensed under the "
        f"**{r.licence['name']}** ([{r.licence['short_name']}]({r.licence['url']}), "
        f"[legal code]({r.licence['legal_code_url']})). Upstream's notice is bundled next to them as "
        f"`{r.file('licence-notice')['name']}` and shown in the in-app third-party licences list.",
        "",
        "What Akshar does to meet the licence:",
        "",
        f"- **Credit.** \"{r.attribution}\" This line is in `NOTICE`, in its copy inside the APK, in "
        f"`THIRD_PARTY_NOTICES.md`, in the in-app list and on the About screen of the editions that carry the "
        f"model. The voice panel itself shows no credit line.",
        f"- **Changes.** None. Every file is byte-identical to upstream; the build fails if one byte differs.",
        "- **No endorsement.** Nothing in the app or its listings says that Shrota or its author endorses Akshar.",
        "- **No added restrictions.** Akshar puts no further terms on the model files.",
        "",
        "Evidence of the licence, kept in the record:",
        "",
        "| What | Value |",
        "| --- | --- |",
        f"| Licence notice in force | [`{r.file('licence-notice')['name']}`]({r.licence['upstream_notice_pinned_url']}), "
        f"SHA-256 `{r.file('licence-notice')['sha256']}` |",
        f"| Relicensing commit, code repository | `{rel['code_repository_commit']}` "
        f"({rel['code_repository_commit_date_utc']}) |",
        f"| Relicensing commit, model repository | `{rel['model_repository_commit']}` "
        f"({rel['model_repository_commit_date_utc']}) |",
        f"| Model card licence tag set | `{rel['model_card_licence_tag_commit']}` "
        f"({rel['model_card_licence_tag_commit_date_utc']}) |",
        f"| Revision the bundled files were checked against | `{r.verified['model_repository_revision']}` "
        f"({r.verified['model_repository_revision_date_utc']}) |",
        f"| Licence before | {rel['previous_licence_name']}, notice SHA-256 `{rel['previous_notice_sha256']}`, "
        f"copy in `{rel['previous_notice_copy']}` |",
        f"| Upstream on earlier copies | \"{rel['statement_on_earlier_copies']}\" |",
        f"| Files the licence covers, in upstream's words | \"{r.licence['upstream_scope_statement']}\" |",
        f"| Stored evidence | `{rel['evidence_dir']}/` (upstream's checksum list, the earlier notice, the file "
        f"listings of the model repository at the four revisions) |",
        "",
        f"Akshar's copy was taken from commit `{r.bundled_from['commit']}`, which still carried the earlier "
        f"notice. The weights, the tokenizer and the CMVN file did not change in the relicensing: they have the same "
        f"SHA-256 at the first publication, at the relicensing commit and at the checked revision. Upstream's "
        f"statement on earlier copies covers them in any case.",
    ]
    return "\n".join(lines)


def block_separation(r: VoiceRecord) -> str:
    lines = [
        "| Part | Where | Holder | Licence |",
        "| --- | --- | --- | --- |",
        "| Akshar's code, including the Kotlin port of Shrota's feature extraction, decoding and word-boundary "
        "post-processing | `app/`, `core/`, `sdk/`, `tools/` | The Akshar Contributors (FlorisBoard Contributors "
        "in derived files; the ported algorithms are Copyright (c) 2026 Nikit Hamal, MIT) | **Apache-2.0** "
        "(ported parts keep their MIT notice) |",
        f"| {r.name} model files: {weight_names(r, code=True)} | `{r.asset_dir}/` | {r.copyright} | "
        f"**{r.licence['short_name']}** (`{r.licence['spdx']}`) |",
        f"| Word-boundary rules `{r.rules['name']}` | `{r.asset_dir}/` | {r.copyright} | **MIT** |",
        "| ONNX Runtime | Maven dependency of every edition (in the Strict Offline Edition for transliteration "
        "only) | Microsoft Corporation | **MIT** |",
        "",
        "The model files are data that the app loads at run time. They are a separate work: the Apache-2.0 "
        "licence of the code does not apply to them, and their licence does not apply to the code. "
        "Anyone who redistributes an Akshar voice APK passes on both, each under its own licence, and must keep "
        f"the credit for the model files: \"{r.attribution}\"",
    ]
    return "\n".join(lines)


def block_training_data(r: VoiceRecord) -> str:
    lines = [
        f"**Credit for the model files.** {r.attribution} {r.copyright}. The files come without warranties "
        f"(section 5 of the licence). The credit does not mean that Shrota or {r.author} endorses Akshar.",
        "",
        "**Training data of the model.** Upstream states that the acoustic model was trained on the public "
        "datasets below and that they are not included in the model files. Akshar ships none of them. They are "
        "credited here so that every credit their licences could ask for is given, whichever way the open "
        f"question about models and training data is answered (see `{r.rec['training_data_analysis']}`).",
        "",
        "| Dataset | Holder as credited | Licence | Source |",
        "| --- | --- | --- | --- |",
    ]
    for d in training_sets(r):
        lines.append(f"| {d['name']} | {d['credit']} | {d['licence']} | <{d['url']}> |")
    return "\n".join(lines)


BLOCKS: Dict[str, Callable[[VoiceRecord], str]] = {
    "training-data": block_training_data,
    "files": block_files,
    "licence": block_licence,
    "separation": block_separation,
}


# ---------------------------------------------------------------------------------------------
# Tracked text files and the marks in them
# ---------------------------------------------------------------------------------------------


def tracked_files(repo_root: Path) -> List[str]:
    try:
        raw = subprocess.run(
            ["git", "-C", str(repo_root), "ls-files", "-z", "--cached", "--others", "--exclude-standard"],
            check=True, capture_output=True,
        ).stdout.decode("utf-8")
        names = [name for name in raw.split("\0") if name]
    except (OSError, subprocess.CalledProcessError):
        names = []
    if not names:
        names = [
            p.relative_to(repo_root).as_posix() for p in sorted(repo_root.rglob("*"))
            if p.is_file() and ".git" not in p.relative_to(repo_root).parts
        ]
    return sorted(names)


def read_text(repo_root: Path, name: str) -> Optional[str]:
    path = repo_root / name
    if path.suffix.lower() not in TEXT_SUFFIXES and path.name not in TEXT_NAMES:
        return None
    try:
        if not path.is_file() or path.stat().st_size > MAX_TEXT_BYTES:
            return None
        return path.read_text(encoding="utf-8")
    except (OSError, UnicodeDecodeError):
        return None


def fill_marks(r: VoiceRecord, name: str, text: str, errors: List[str]) -> str:
    values = inline_values(r)

    def block(match: "re.Match[str]") -> str:
        maker = BLOCKS.get(match.group("id"))
        if maker is None:
            errors.append(f"{name}: unknown voice model block id {match.group('id')!r}")
            return match.group(0)
        lead = match.group("lead")
        body = "\n".join((lead + line) if line else line for line in maker(r).split("\n"))
        return f"{match.group('open')}{body}\n{match.group('close')}"

    def inline(match: "re.Match[str]") -> str:
        key = match.group("key")
        if key not in values:
            errors.append(f"{name}: unknown voice model value {key!r}")
            return match.group(0)
        return f"<!--voice:{key}-->{values[key]}<!--/voice-->"

    return INLINE_RE.sub(inline, BLOCK_RE.sub(block, text))


def planned(r: VoiceRecord) -> Tuple[Dict[str, str], List[str]]:
    """Every file this tool owns or fills, with the text it must have."""
    errors: List[str] = []
    out: Dict[str, str] = {name: maker(r) for name, maker in WHOLE_FILES.items()}
    self_names = {"tools/provenance/voice_model.py", "tools/provenance/test_voice_model.py",
                  "tools/provenance/README.md"}
    for name in tracked_files(r.repo_root):
        if name in out or name in self_names:
            continue
        text = read_text(r.repo_root, name)
        if text is None or not ANY_MARK_RE.search(text):
            continue
        out[name] = fill_marks(r, name, text, errors)
    return out, errors


def mark_errors(r: VoiceRecord) -> List[str]:
    errors: List[str] = []
    for name, (blocks, inlines) in REQUIRED_MARKS.items():
        text = read_text(r.repo_root, name)
        if text is None:
            errors.append(f"missing {name}, which must carry statements about the voice model")
            continue
        found_blocks = {m.group("id") for m in BLOCK_RE.finditer(text)}
        found_inline = {m.group("key") for m in INLINE_RE.finditer(text)}
        for block_id in blocks:
            if block_id not in found_blocks:
                errors.append(f"{name}: the voice model block {block_id!r} is gone")
        for key in inlines:
            if key not in found_inline:
                errors.append(f"{name}: the voice model value {key!r} is gone")
    return errors


def notice_errors(r: VoiceRecord) -> List[str]:
    errors: List[str] = []
    template = r.repo_root / NOTICE_TEMPLATE
    if not template.is_file() or template.read_text(encoding="utf-8").count(NOTICE_PLACEHOLDER) != 1:
        errors.append(f"{NOTICE_TEMPLATE} must hold {NOTICE_PLACEHOLDER} exactly once")
    wanted = notice_text(r)
    for name in NOTICE_FILES:
        path = r.repo_root / name
        if not path.is_file() or wanted not in path.read_text(encoding="utf-8"):
            errors.append(f"{name} does not hold the voice section of the record: run python3 tools/provenance/sync.py")
    return errors


def kotlin_errors(r: VoiceRecord) -> List[str]:
    path = r.repo_root / MODEL_PACK_KT
    if not path.is_file():
        return [f"missing {MODEL_PACK_KT}"]
    text = path.read_text(encoding="utf-8")
    errors: List[str] = []
    wanted = [
        (f'UPSTREAM_COMMIT = "{r.bundled_from["commit"]}"', "the commit the files were taken from"),
        (f'LICENSE_URL = "{r.licence["upstream_notice_url"]}"', "the address of upstream's licence notice"),
        (f'LICENSE_NAME = "{r.licence["short_name"]}"', "the name of the licence"),
        (f'AUTHOR = "{r.author}"', "the author"),
    ]
    for entry in r.weight_files():
        wanted.append((f'"{entry["sha256"]}"', f"the SHA-256 of {entry['name']}"))
        wanted.append((f"{int(entry['bytes']):_}L", f"the size of {entry['name']}"))  # type: ignore[arg-type]
    for needle, what in wanted:
        if needle not in text:
            errors.append(f"{MODEL_PACK_KT} does not state {what} as the record does ({needle})")
    return errors


def about_errors(r: VoiceRecord) -> List[str]:
    """The About screen shows the credit; its string must be the record's credit, word for word."""
    path = r.repo_root / ABOUT_STRINGS
    if not path.is_file():
        return [f"missing {ABOUT_STRINGS}, which holds the credit shown on the About screen"]
    wanted = f'<string name="{ABOUT_CREDIT_STRING}" translatable="false">{r.attribution}</string>'
    if wanted not in path.read_text(encoding="utf-8"):
        return [f"{ABOUT_STRINGS} does not state the credit ({ABOUT_CREDIT_STRING}) as the record does"]
    return []


def stale_errors(r: VoiceRecord) -> List[str]:
    errors: List[str] = []
    if (r.repo_root / SUPERSEDED_LICENCE_ENTRY).exists():
        errors.append(f"{SUPERSEDED_LICENCE_ENTRY} is the entry of the superseded licence: delete it")
    for name in tracked_files(r.repo_root):
        if any(fnmatch.fnmatch(name, pattern) for pattern in HISTORY_FILES):
            continue
        text = read_text(r.repo_root, name)
        if text is None:
            continue
        for what, pattern in STALE_PATTERNS:
            match = pattern.search(text)
            if match:
                line = text.count("\n", 0, match.start()) + 1
                errors.append(f"{name}:{line}: still states {what} ({match.group(0)!r})")
    return errors


def check(repo_root: Path) -> List[str]:
    r = VoiceRecord(repo_root)
    errors = record_errors(r) + file_errors(r)
    wanted, mark_problems = planned(r)
    errors.extend(mark_problems)
    for name, text in sorted(wanted.items()):
        path = repo_root / name
        if not path.is_file():
            errors.append(f"missing derived file {name}: run python3 tools/provenance/voice_model.py")
        elif path.read_text(encoding="utf-8") != text:
            errors.append(f"{name} is out of step with the record: run python3 tools/provenance/voice_model.py")
    errors.extend(mark_errors(r))
    errors.extend(notice_errors(r))
    errors.extend(kotlin_errors(r))
    errors.extend(about_errors(r))
    errors.extend(stale_errors(r))
    return errors


def write(repo_root: Path) -> List[str]:
    r = VoiceRecord(repo_root)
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


def main(argv: Optional[Sequence[str]] = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.split("\n", 1)[0])
    parser.add_argument("--repo-root", type=Path, default=REPO_ROOT)
    parser.add_argument("--check", action="store_true", help="write nothing; fail when anything is out of step")
    args = parser.parse_args(argv)
    root = args.repo_root.resolve()
    if args.check:
        errors = check(root)
        for error in errors:
            print(f"[VOICE MODEL] {error}", file=sys.stderr)
        if errors:
            print(f"[VOICE MODEL FAIL] {len(errors)} statement(s) out of step with {RECORD_FILE}", file=sys.stderr)
            return 1
        print(f"[VOICE MODEL OK] every statement about the voice model matches {RECORD_FILE}")
        return 0
    for name in write(root):
        print(f"wrote {name}")
    remaining = [e for e in notice_errors(VoiceRecord(root)) if "sync.py" in e]
    if remaining:
        print("NOTICE and its copy are written by tools/provenance/sync.py: run it now.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
