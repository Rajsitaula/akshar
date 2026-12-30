#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Keeps every statement about the bundled Nepali word language model pack in step with one record.

The record is ``model_record`` of the group ``akshar-nepali-lm-open-sa`` in
``docs/ASSET_PROVENANCE.json`` (cross-checked against ``PACK.json`` inside the pack folder).
Nothing else states its licence, checksums, attribution or source list on its own authority:

    python3 tools/provenance/language_model.py          # write every derived statement
    python3 tools/provenance/language_model.py --check  # write nothing; fail when anything is out of step

What is derived:

* whole files: the in-app Third-party licenses entry of the pack and the CC BY-SA 4.0 licence entry
  it points to (written from the bundled ``LICENSE`` file);
* the pack's section of ``NOTICE`` and of its copy inside the APK (``tools/provenance/sync.py``
  writes those two files using ``notice_text`` from here, and this tool checks that they hold it);
* marked blocks in any tracked text file::

      <!-- AKSHAR:LANGUAGE-MODEL:START id="separation" --> ... <!-- AKSHAR:LANGUAGE-MODEL:END id="separation" -->

* single values inside a sentence or a table cell: ``<!--lm:licence-->CC BY-SA 4.0<!--/lm-->``.

The check also proves that the bundled bytes match the record (model, manifest and licence text),
that ``PACK.json`` agrees with ``docs/ASSET_PROVENANCE.json``, that every source of the pack is
CC BY-SA 4.0 (no internal or quarantined source), that the model vocabulary meets
``ShrotaDecoderConfig.MIN_LANGUAGE_MODEL_WORDS`` (50_000 words), that the reconstruction check passed
with zero single-document spans, that no stray file
lies in the pack folder, that ``.gitattributes`` pins the pack files as ``-text``, and that
``app/build.gradle.kts`` keeps ``aklm`` uncompressed (``noCompress += "aklm"``).

Python standard library only.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import re
import sys
from pathlib import Path
from typing import Callable, Dict, List, Optional, Sequence, Tuple

TOOL_DIR = Path(__file__).resolve().parent
REPO_ROOT = TOOL_DIR.parent.parent
sys.path.insert(0, str(TOOL_DIR))

import voice_model  # noqa: E402

RECORD_FILE = voice_model.RECORD_FILE
MODEL_GROUP = "akshar-nepali-lm-open-sa"
SCHEMA = "akshar-language-model-pack-record-v1"
MIN_VOCAB_SIZE = 50_000

NOTICE_TEMPLATE = voice_model.NOTICE_TEMPLATE
NOTICE_PLACEHOLDER = "@@LANGUAGE_MODEL_NOTICE@@"
NOTICE_FILES = voice_model.NOTICE_FILES

MODEL_LIBRARY = f"app/src/main/config/libraries/{MODEL_GROUP}.json"
LICENCE_ENTRY_ID = "lm-open-sa-cc-by-sa-4.0"
LICENCE_ENTRY = f"app/src/main/config/licenses/{LICENCE_ENTRY_ID}.json"
GRADLE_FILE = "app/build.gradle.kts"
GITATTRIBUTES = ".gitattributes"

EDITIONS = ["offline", "voice", "full"]
EDITIONS_TEXT = "every edition (Strict Offline, Offline Complete and Full)"

BLOCK_RE = re.compile(
    r"^(?P<open>(?P<lead>[ \t]*)(?P<style><!--|#) AKSHAR:LANGUAGE-MODEL:START id=\"(?P<id>[a-z0-9-]+)\"(?: -->)?[ \t]*\n)"
    r"(?P<body>.*?)"
    r"^(?P<close>(?P=lead)(?P=style) AKSHAR:LANGUAGE-MODEL:END id=\"(?P=id)\"(?: -->)?)",
    re.DOTALL | re.MULTILINE,
)
INLINE_RE = re.compile(r"<!--lm:(?P<key>[a-z0-9-]+)-->(?P<value>.*?)<!--/lm-->", re.DOTALL)
ANY_MARK_RE = re.compile(r"AKSHAR:LANGUAGE-MODEL:(START|END)|<!--/?lm[:>-]")

REQUIRED_MARKS: Dict[str, Tuple[Tuple[str, ...], Tuple[str, ...]]] = {
    "THIRD_PARTY_NOTICES.md": (("sources",), ("tpn-source", "tpn-licence", "tpn-notes")),
    "docs/LICENSING.md": (("separation",), ()),
    "wiki/Licensing.md": ((), ("tpn-source", "tpn-licence", "wiki-notes")),
}

sha256_file = voice_model.sha256_file
wrap = voice_model.wrap


class LanguageModelRecord:
    """The record of the bundled Nepali word language model pack."""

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
        self.pack_id: str = str(rec["pack_id"])
        self.name: str = str(rec["display_name"])
        self.version: str = str(rec["version"])
        self.asset_dir: str = str(rec["asset_dir"])
        self.package_dir: str = str(rec["asset_path_in_package"])
        self.licence: Dict[str, str] = rec["licence"]  # type: ignore[assignment]
        self.attribution: str = str(rec["attribution"])
        self.changes: str = str(rec["changes"])
        self.separation: str = str(rec["separation"])
        self.files: List[Dict[str, object]] = list(rec["files"])  # type: ignore[arg-type]
        self.sources: List[Dict[str, object]] = list(rec["sources"])  # type: ignore[arg-type]
        self.stats: Dict[str, object] = rec["model_stats"]  # type: ignore[assignment]
        self.privacy: Dict[str, object] = rec["privacy_audit"]  # type: ignore[assignment]

    def file(self, role: str) -> Dict[str, object]:
        for entry in self.files:
            if entry["role"] == role:
                return entry
        raise SystemExit(f"{RECORD_FILE}: model_record of {MODEL_GROUP} lists no file with role {role!r}")

    def licence_bytes(self) -> bytes:
        return (self.repo_root / self.asset_dir / str(self.file("licence-notice")["name"])).read_bytes()

    def pack_manifest(self) -> Optional[Dict[str, object]]:
        path = self.repo_root / self.asset_dir / str(self.file("manifest")["name"])
        if not path.is_file():
            return None
        return json.loads(path.read_text(encoding="utf-8"))


# ---------------------------------------------------------------------------------------------
# Record and file checks
# ---------------------------------------------------------------------------------------------


def record_errors(r: LanguageModelRecord) -> List[str]:
    errors: List[str] = []
    where = f"{RECORD_FILE}: {MODEL_GROUP}"
    if r.group.get("license_spdx") != r.licence.get("spdx"):
        errors.append(f"{where}: license_spdx differs from model_record.licence.spdx")
    if r.licence.get("spdx") != "CC-BY-SA-4.0":
        errors.append(f"{where}: expected CC-BY-SA-4.0 for the open-sa pack")
    if r.group.get("distribution_class") != "pack":
        errors.append(f"{where}: distribution_class must be 'pack'")
    if r.group.get("editions") != EDITIONS:
        errors.append(f"{where}: editions must be {EDITIONS}")
    relative = r.package_dir[len("assets/"):] if r.package_dir.startswith("assets/") else r.package_dir
    names = {f"{relative}/{entry['name']}" for entry in r.files}
    globs = {str(g) for g in r.group.get("asset_globs", [])}  # type: ignore[union-attr]
    if globs != names:
        errors.append(f"{where}: asset_globs and model_record.files differ")
    if not r.asset_dir.endswith(relative):
        errors.append(f"{where}: asset_dir and asset_path_in_package name different folders")
    roles = sorted(str(entry["role"]) for entry in r.files)
    if roles != ["licence-notice", "manifest", "model"]:
        errors.append(f"{where}: model_record.files must hold model, manifest and licence-notice")
    if int(r.stats.get("vocab_size", 0)) < MIN_VOCAB_SIZE:  # type: ignore[arg-type]
        errors.append(f"{where}: vocab_size is below {MIN_VOCAB_SIZE}")
    if not r.sources:
        errors.append(f"{where}: model_record.sources is empty")
    for src in r.sources:
        if src.get("licence_spdx") != "CC-BY-SA-4.0":
            errors.append(f"{where}: source {src.get('id')!r} is not CC-BY-SA-4.0")
        if str(src.get("id", "")).startswith(("indiccorp", "sabdakosh", "wiktionary")):
            errors.append(f"{where}: internal or quarantined source {src.get('id')!r} in pack")
        credit = str(src.get("attribution", "")).strip()
        if not credit or credit not in r.attribution:
            errors.append(f"{where}: attribution does not credit source {src.get('id')!r}")
    if MODEL_GROUP not in r.prov.get("required_aboutlibraries_ids", []):  # type: ignore[operator]
        errors.append(f"{RECORD_FILE}: required_aboutlibraries_ids does not name {MODEL_GROUP}")
    if r.privacy.get("reconstruction_test_passed") is not True:
        errors.append(f"{where}: privacy_audit.reconstruction_test_passed must be true")
    if int(r.privacy.get("reconstruction_spans_from_one_document", -1)) != 0:  # type: ignore[arg-type]
        errors.append(f"{where}: privacy_audit.reconstruction_spans_from_one_document must be 0")
    for zero_key in (
        "vocabulary_words_with_digits",
        "vocabulary_words_with_latin_or_url_or_email",
        "meta_emails_or_phones",
        "stored_person_name_pair_ngrams",
        "stored_honorific_followed_ngrams",
        "stored_unigrams_count_le_1",
        "stored_bigrams_count_le_1",
        "stored_trigrams_count_le_1",
    ):
        if int(r.privacy.get(zero_key, -1)) != 0:  # type: ignore[arg-type]
            errors.append(f"{where}: privacy_audit.{zero_key} must be 0")
    return errors


def file_errors(r: LanguageModelRecord) -> List[str]:
    errors: List[str] = []
    folder = r.repo_root / r.asset_dir
    for entry in r.files:
        path = folder / str(entry["name"])
        label = f"{r.asset_dir}/{entry['name']}"
        if not path.is_file():
            errors.append(f"missing language model pack file {label}")
            continue
        data = path.read_bytes()
        if len(data) != int(entry["bytes"]):  # type: ignore[arg-type]
            errors.append(f"{label}: size differs from the record")
        if hashlib.sha256(data).hexdigest() != entry["sha256"]:
            errors.append(f"{label}: SHA-256 differs from the record")
    recorded = {str(entry["name"]) for entry in r.files}
    if folder.is_dir():
        for extra in sorted(p.name for p in folder.iterdir() if p.name not in recorded):
            errors.append(f"{r.asset_dir}/{extra}: not a file of the record; only the recorded files may lie there")

    # Cross-check PACK.json against docs/ASSET_PROVENANCE.json
    manifest = r.pack_manifest()
    if manifest is None:
        errors.append(f"missing {r.asset_dir}/PACK.json")
        return errors
    if manifest.get("id") != r.pack_id:
        errors.append("PACK.json id differs from model_record.pack_id")
    if manifest.get("component") != "language-model":
        errors.append("PACK.json component must be 'language-model'")
    if manifest.get("class") != "pack":
        errors.append("PACK.json class must be 'pack'")
    if manifest.get("licence_spdx") != r.licence["spdx"]:
        errors.append("PACK.json licence_spdx differs from the record")
    if manifest.get("licence_file") != r.file("licence-notice")["name"]:
        errors.append("PACK.json licence_file differs from the record")
    if manifest.get("licence_file_sha256") != r.file("licence-notice")["sha256"]:
        errors.append("PACK.json licence_file_sha256 differs from the record")
    if manifest.get("attribution") != r.attribution:
        errors.append("PACK.json attribution differs from the record")
    files_list = manifest.get("files")
    model_entry = r.file("model")
    if not isinstance(files_list, list) or len(files_list) != 1:
        errors.append("PACK.json files must describe exactly one bundled model file")
    else:
        mf = files_list[0]
        if mf.get("file") != model_entry["name"]:
            errors.append("PACK.json model filename differs from the record")
        if mf.get("sha256") != model_entry["sha256"]:
            errors.append("PACK.json model SHA-256 differs from the record")
        if mf.get("size_bytes") != model_entry["bytes"]:
            errors.append("PACK.json model size_bytes differs from the record")
        if mf.get("vocab_size") != r.stats["vocab_size"]:
            errors.append("PACK.json vocab_size differs from the record")
        if mf.get("order") != r.stats["order"]:
            errors.append("PACK.json order differs from the record")
        if mf.get("ngrams") != r.stats["ngrams"]:
            errors.append("PACK.json ngrams differs from the record")
        top1 = ((mf.get("reconstruction_guard") or {}).get("reconstruction_test") or {}).get("top_1") or {}
        if top1.get("passed") is not True or top1.get("spans_recovered_from_one_document") != 0:
            errors.append("PACK.json reconstruction_guard did not pass with 0 single-document spans")
    manifest_sources = [s.get("id") for s in (manifest.get("sources") or []) if isinstance(s, dict)]
    record_sources = [s.get("id") for s in r.sources]
    if manifest_sources != record_sources:
        errors.append("PACK.json sources differ from the record")
    lic_path = folder / str(r.file("licence-notice")["name"])
    if lic_path.is_file():
        ltext = lic_path.read_text(encoding="utf-8")
        if "Attribution-ShareAlike 4.0 International" not in ltext:
            errors.append(f"{r.asset_dir}/{lic_path.name} is not the CC BY-SA 4.0 legal code")
    return errors


# ---------------------------------------------------------------------------------------------
# Derived statements
# ---------------------------------------------------------------------------------------------


def notice_text(r: LanguageModelRecord) -> str:
    """The body of the language model pack section of NOTICE."""
    model_file = r.file("model")
    lic_file = r.file("licence-notice")
    manifest_file = r.file("manifest")
    vocab = f"{int(r.stats['vocab_size']):,}"  # type: ignore[arg-type]
    size_bytes = f"{int(model_file['bytes']):,}"  # type: ignore[arg-type]
    paragraphs = [
        f"Data pack ({r.licence['short_name']}, not Apache-2.0). The bundled Nepali word language "
        f"model pack ({r.pack_id}, version {r.version}) under {r.package_dir}/ holds "
        f"{model_file['name']} ({size_bytes} bytes, {vocab} words, order {r.stats['order']}), "
        f"{manifest_file['name']} and the full {r.licence['short_name']} legal code in "
        f"{lic_file['name']}. It is a separate work from Akshar's Apache-2.0 source code and from "
        f"the Nepali lexicon (akshar_ne_v1.akd): Akshar's Apache-2.0 licence does not apply to this "
        f"pack, and {r.licence['short_name']} does not extend to Akshar's source code or to other "
        f"data packs.",
        f"Attribution: {r.attribution}",
        f"Licence: {r.licence['name']} ({r.licence['url']}). {r.changes}",
        f"Every build of {EDITIONS_TEXT} bundles this pack offline without runtime downloads; voice "
        f"dictation and typing share one read-only memory-mapped model instance in memory. Full "
        f"licence text is bundled in {r.package_dir}/{lic_file['name']} and shown in Settings -> "
        f"About -> Third-party licenses.",
    ]
    return "\n".join(wrap(p) for p in paragraphs)


def render_model_library(r: LanguageModelRecord) -> str:
    model_file = r.file("model")
    lic_file = r.file("licence-notice")
    vocab = f"{int(r.stats['vocab_size']):,}"  # type: ignore[arg-type]
    size_bytes = f"{int(model_file['bytes']):,}"  # type: ignore[arg-type]
    entry = {
        "uniqueId": MODEL_GROUP,
        "name": f"{r.name} ({r.licence['short_name']})",
        "artifactVersion": r.version,
        "description": (
            f"{r.attribution} Bundled offline in {EDITIONS_TEXT} under {r.package_dir}/ as a "
            f"separately licensed {r.licence['short_name']} pack: {model_file['name']} "
            f"({size_bytes} bytes, SHA-256 {model_file['sha256']}, {vocab} words, order "
            f"{r.stats['order']}), PACK.json, and {lic_file['name']}. {r.changes} {r.separation} "
            f"The licence ({r.licence['url']}) applies to this pack and does not extend to Akshar's "
            f"Apache-2.0 source code or to the separate Nepali lexicon."
        ),
        "developers": [
            {
                "name": "The Akshar Contributors (derived from OpenSLR 54, Nepali Wikipedia and Nepali Wikibooks)",
                "organisationUrl": "https://projectakshar.org",
            }
        ],
        "website": "https://github.com/Rajsitaula/akshar/blob/main/docs/linguistics/LANGUAGE_MODEL.md",
        "licenses": [LICENCE_ENTRY_ID],
    }
    return json.dumps(entry, indent=2, ensure_ascii=False) + "\n"


def render_licence_entry(r: LanguageModelRecord) -> str:
    entry = {
        "hash": LICENCE_ENTRY_ID,
        "name": f"{r.licence['name']} ({r.name})",
        "url": r.licence["legal_code_url"],
        "content": r.licence_bytes().decode("utf-8"),
    }
    return json.dumps(entry, indent=2, ensure_ascii=False) + "\n"


WHOLE_FILES: Dict[str, Callable[[LanguageModelRecord], str]] = {
    MODEL_LIBRARY: render_model_library,
    LICENCE_ENTRY: render_licence_entry,
}


def inline_values(r: LanguageModelRecord) -> Dict[str, str]:
    model_file = r.file("model")
    vocab = f"{int(r.stats['vocab_size']):,}"  # type: ignore[arg-type]
    size_mb = int(model_file["bytes"]) / 1_000_000  # type: ignore[arg-type]
    source = (
        "Google / OpenSLR 54 contributors (transcripts only), Nepali Wikipedia contributors, and "
        "Nepali Wikibooks contributors; built offline by `tools/lm/lmbuild.py`"
    )
    licence = (
        f"**{r.licence['short_name']}** ([`{r.licence['spdx']}`]({r.licence['url']}); full legal code "
        f"bundled as `{r.file('licence-notice')['name']}`)"
    )
    notes = (
        f"{r.attribution} Bundled offline in {EDITIONS_TEXT} as `{model_file['name']}` "
        f"({size_mb:.2f} MB, {vocab} words, order {r.stats['order']}). {r.separation} "
        f"SHA-256 values, sources and privacy-audit results are pinned in `{RECORD_FILE}` and "
        f"`{r.asset_dir}/PACK.json` and checked by `tools/provenance/language_model.py --check` "
        f"and `tools/sbom/validate_compliance.py`. See `docs/linguistics/LANGUAGE_MODEL.md`."
    )
    wiki_notes = (
        f"{r.attribution} Bundled offline in {EDITIONS_TEXT} ({size_mb:.2f} MB, {vocab} words) as a "
        f"separately licensed `{r.licence['spdx']}` data pack for voice dictation and typing; "
        f"separate from Akshar's Apache-2.0 source code and from the Nepali lexicon."
    )
    return {
        "licence": r.licence["short_name"],
        "spdx": r.licence["spdx"],
        "attribution": r.attribution,
        "version": r.version,
        "tpn-source": source,
        "tpn-licence": licence,
        "tpn-notes": notes,
        "wiki-notes": wiki_notes,
    }


def block_sources(r: LanguageModelRecord) -> str:
    model_file = r.file("model")
    lines = [
        f"**Attribution.** {r.attribution}",
        "",
        f"**Pack files (`{r.asset_dir}/`).** `{model_file['name']}` ({int(model_file['bytes']):,} bytes, "  # type: ignore[arg-type]
        f"SHA-256 `{model_file['sha256']}`), `PACK.json` (manifest and reconstruction-guard record), "
        f"and `LICENSE` (full {r.licence['short_name']} legal code). {r.separation}",
        "",
        "| Source id | Attribution | Licence | Upstream URL | Raw SHA-256 |",
        "| --- | --- | --- | --- | --- |",
    ]
    for src in r.sources:
        lines.append(
            f"| `{src['id']}` | {src['attribution']} | `{src['licence_spdx']}` | "
            f"<{src['url']}> | `{src['sha256']}` |"
        )
    return "\n".join(lines)


def block_separation(r: LanguageModelRecord) -> str:
    model_file = r.file("model")
    lines = [
        "| Part | Where | Holder / Sources | Licence |",
        "| --- | --- | --- | --- |",
        "| Akshar's language-model reader, pack loader, voice decoder and typing integration | "
        "`core/nepali-linguistics/`, `app/src/main/kotlin/.../ime/nlp/`, "
        "`app/src/main/kotlin/.../ime/voice/shrota/` | The Akshar Contributors | **Apache-2.0** |",
        f"| Pruned Nepali word language model `{model_file['name']}` and manifest `PACK.json` | "
        f"`{r.asset_dir}/` | Derived from OpenSLR 54 (Google), Nepali Wikipedia and Nepali Wikibooks | "
        f"**{r.licence['short_name']}** (`{r.licence['spdx']}`) |",
        f"| Full licence legal code `{r.file('licence-notice')['name']}` | `{r.asset_dir}/` | "
        f"Creative Commons | **{r.licence['short_name']}** (`{r.licence['spdx']}`) |",
        "",
        f"The language model pack is statistical data that the app memory-maps at run time "
        f"(`LanguageModelPacks`, `AksharLanguageModels`), with no native library and no network access. "
        f"It is a separate work under {r.licence['short_name']}: Akshar's Apache-2.0 licence does not "
        f"apply to the pack, and {r.licence['short_name']} does not extend to Akshar's source code or "
        f"to the separate Nepali lexicon (`akshar_ne_v1.akd`). No raw sentences or audio are included, "
        f"and no internal or quarantined source was read. Anyone who redistributes a build passes on "
        f"both under their respective licences and keeps the pack manifest, licence text and "
        f"attribution: \"{r.attribution}\"",
    ]
    return "\n".join(lines)


BLOCKS: Dict[str, Callable[[LanguageModelRecord], str]] = {
    "sources": block_sources,
    "separation": block_separation,
}


# ---------------------------------------------------------------------------------------------
# Marks, derived files and checks
# ---------------------------------------------------------------------------------------------


def fill_marks(r: LanguageModelRecord, name: str, text: str, errors: List[str]) -> str:
    values = inline_values(r)

    def block(match: "re.Match[str]") -> str:
        maker = BLOCKS.get(match.group("id"))
        if maker is None:
            errors.append(f"{name}: unknown language model block id {match.group('id')!r}")
            return match.group(0)
        lead = match.group("lead")
        body = "\n".join((lead + line) if line else line for line in maker(r).split("\n"))
        return f"{match.group('open')}{body}\n{match.group('close')}"

    def inline(match: "re.Match[str]") -> str:
        key = match.group("key")
        if key not in values:
            errors.append(f"{name}: unknown language model value {key!r}")
            return match.group(0)
        return f"<!--lm:{key}-->{values[key]}<!--/lm-->"

    return INLINE_RE.sub(inline, BLOCK_RE.sub(block, text))


def planned(r: LanguageModelRecord) -> Tuple[Dict[str, str], List[str]]:
    errors: List[str] = []
    out: Dict[str, str] = {name: maker(r) for name, maker in WHOLE_FILES.items()}
    self_names = {
        "tools/provenance/language_model.py",
        "tools/provenance/test_language_model.py",
        "tools/provenance/README.md",
    }
    for name in voice_model.tracked_files(r.repo_root):
        if name in out or name in self_names:
            continue
        text = voice_model.read_text(r.repo_root, name)
        if text is None or not ANY_MARK_RE.search(text):
            continue
        out[name] = fill_marks(r, name, text, errors)
    return out, errors


def mark_errors(r: LanguageModelRecord) -> List[str]:
    errors: List[str] = []
    for name, (blocks, inlines) in REQUIRED_MARKS.items():
        text = voice_model.read_text(r.repo_root, name)
        if text is None:
            errors.append(f"missing {name}, which must carry statements about the language model pack")
            continue
        found_blocks = {m.group("id") for m in BLOCK_RE.finditer(text)}
        found_inline = {m.group("key") for m in INLINE_RE.finditer(text)}
        for block_id in blocks:
            if block_id not in found_blocks:
                errors.append(f"{name}: the language model block {block_id!r} is gone")
        for key in inlines:
            if key not in found_inline:
                errors.append(f"{name}: the language model value {key!r} is gone")
    return errors


def notice_errors(r: LanguageModelRecord) -> List[str]:
    errors: List[str] = []
    template = r.repo_root / NOTICE_TEMPLATE
    if not template.is_file() or template.read_text(encoding="utf-8").count(NOTICE_PLACEHOLDER) != 1:
        errors.append(f"{NOTICE_TEMPLATE} must hold {NOTICE_PLACEHOLDER} exactly once")
    wanted = notice_text(r)
    for name in NOTICE_FILES:
        path = r.repo_root / name
        if not path.is_file() or wanted not in path.read_text(encoding="utf-8"):
            errors.append(
                f"{name} does not hold the language model section of the record: "
                "run python3 tools/provenance/sync.py"
            )
    return errors


def build_and_git_errors(r: LanguageModelRecord) -> List[str]:
    errors: List[str] = []
    gradle = r.repo_root / GRADLE_FILE
    if not gradle.is_file() or 'noCompress += "aklm"' not in gradle.read_text(encoding="utf-8"):
        errors.append(f"{GRADLE_FILE} must keep noCompress += \"aklm\" so the model maps in place")
    attrs = r.repo_root / GITATTRIBUTES
    wanted_attr = f"{r.asset_dir}/* -text"
    if not attrs.is_file() or wanted_attr not in attrs.read_text(encoding="utf-8").splitlines():
        errors.append(f"{GITATTRIBUTES} must pin {wanted_attr!r} so git does not alter bytes")
    return errors


def check(repo_root: Path) -> List[str]:
    r = LanguageModelRecord(repo_root)
    errors = record_errors(r)
    errors.extend(file_errors(r))
    errors.extend(mark_errors(r))
    errors.extend(notice_errors(r))
    errors.extend(build_and_git_errors(r))
    writes, mark_errs = planned(r)
    errors.extend(mark_errs)
    for name, expected in sorted(writes.items()):
        actual = voice_model.read_text(repo_root, name)
        if actual != expected:
            errors.append(f"{name} is out of step with the language model record: run python3 tools/provenance/language_model.py")
    return errors


def run(repo_root: Path, check_only: bool, out: Callable[[str], None] = print) -> int:
    r = LanguageModelRecord(repo_root)
    if not check_only:
        writes, mark_errs = planned(r)
        if mark_errs:
            for err in mark_errs:
                out(f"[LANGUAGE-MODEL FAIL] {err}")
            return 1
        for name, expected in sorted(writes.items()):
            path = repo_root / name
            if voice_model.read_text(repo_root, name) != expected:
                path.parent.mkdir(parents=True, exist_ok=True)
                path.write_text(expected, encoding="utf-8")
                out(f"[written] {name}")
    errors = check(repo_root)
    if errors:
        for err in errors:
            out(f"[LANGUAGE-MODEL FAIL] {err}")
        out(
            f"[LANGUAGE-MODEL FAIL] {len(errors)} problem(s). Run: "
            "python3 tools/provenance/language_model.py && python3 tools/provenance/sync.py"
        )
        return 1
    model_file = r.file("model")
    out(
        f"[LANGUAGE-MODEL OK] {r.name} ({r.licence['short_name']}, {model_file['name']}, "
        f"{int(r.stats['vocab_size']):,} words, {int(model_file['bytes']):,} bytes)"  # type: ignore[arg-type]
    )
    return 0


def main(argv: Optional[Sequence[str]] = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    parser.add_argument("--check", action="store_true", help="Write nothing; fail when anything is out of step.")
    parser.add_argument("--repo-root", type=Path, default=REPO_ROOT)
    args = parser.parse_args(argv)
    return run(args.repo_root.resolve(), check_only=args.check)


if __name__ == "__main__":
    raise SystemExit(main())
