#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Deterministic CycloneDX 1.5 JSON SBOM generator for Akshar (अक्षर).

Generates reproducible, schema-compliant CycloneDX 1.5 SBOMs using only the
Python 3 standard library:
  1. Android Strict Offline variant (`offline`)
  2. Android Offline Complete variant (Gradle flavor `voice`)
  3. Android Full variant (`full`)
  3. Rust native JNI library (`lib/native/src/main/rust/Cargo.lock`)
  4. Official Website & Akshar Lab (`website/package-lock.json`)

Reproducibility guarantees:
  - Fixed timestamp derived from --timestamp, SOURCE_DATE_EPOCH, or HEAD commit
    time (never wall-clock time unless explicitly requested).
  - Deterministic UUIDv5 serialNumber computed from canonical BOM content.
  - Lexicographically sorted components, hashes, properties, and dependency edges.
"""

from __future__ import annotations

import argparse
import base64
import datetime
import hashlib
import json
import os
import re
import subprocess
import sys
import urllib.parse
import uuid
import xml.etree.ElementTree as ET
import zipfile
from pathlib import Path
from typing import Any, Dict, Iterable, List, Optional, Sequence, Set, Tuple

AKSHAR_SBOM_NAMESPACE = uuid.UUID("7f3b5c1a-4b92-5d47-9d40-7c4d0f11a035")
CYCLONEDX_SCHEMA_URI = "http://cyclonedx.org/schema/bom-1.5.schema.json"
CYCLONEDX_SPEC_VERSION = "1.5"
TOOL_NAME = "akshar-sbom-generator"
TOOL_VERSION = "1.0.0"

# Verified SPDX licenses for crates pinned in lib/native/src/main/rust/Cargo.lock.
# Any new crate added to Cargo.lock must be explicitly audited here before release.
VERIFIED_CARGO_CRATE_LICENSES: Dict[str, Dict[str, Any]] = {
    "bytes": {"license": "MIT", "android_elf": True, "url": "https://crates.io/crates/bytes"},
    "cesu8": {"license": "Apache-2.0 OR MIT", "android_elf": True, "url": "https://crates.io/crates/cesu8"},
    "cfg-if": {"license": "MIT OR Apache-2.0", "android_elf": True, "url": "https://crates.io/crates/cfg-if"},
    "combine": {"license": "MIT", "android_elf": True, "url": "https://crates.io/crates/combine"},
    "dummy": {"license": "Apache-2.0", "android_elf": True, "local": True, "url": "https://github.com/Rajsitaula/akshar"},
    "fl_native_rust": {"license": "Apache-2.0", "android_elf": True, "local": True, "url": "https://github.com/Rajsitaula/akshar"},
    "jni": {"license": "MIT OR Apache-2.0", "android_elf": True, "url": "https://crates.io/crates/jni"},
    "jni-sys": {"license": "MIT OR Apache-2.0", "android_elf": True, "url": "https://crates.io/crates/jni-sys"},
    "log": {"license": "MIT OR Apache-2.0", "android_elf": True, "url": "https://crates.io/crates/log"},
    "memchr": {"license": "Unlicense OR MIT", "android_elf": True, "url": "https://crates.io/crates/memchr"},
    "proc-macro2": {"license": "MIT OR Apache-2.0", "android_elf": True, "url": "https://crates.io/crates/proc-macro2"},
    "quote": {"license": "MIT OR Apache-2.0", "android_elf": True, "url": "https://crates.io/crates/quote"},
    "same-file": {"license": "Unlicense OR MIT", "android_elf": True, "url": "https://crates.io/crates/same-file"},
    "syn": {"license": "MIT OR Apache-2.0", "android_elf": True, "url": "https://crates.io/crates/syn"},
    "thiserror": {"license": "MIT OR Apache-2.0", "android_elf": True, "url": "https://crates.io/crates/thiserror"},
    "thiserror-impl": {"license": "MIT OR Apache-2.0", "android_elf": True, "url": "https://crates.io/crates/thiserror-impl"},
    "unicode-ident": {"license": "(MIT OR Apache-2.0) AND Unicode-3.0", "android_elf": True, "url": "https://crates.io/crates/unicode-ident"},
    "walkdir": {"license": "Unlicense OR MIT", "android_elf": True, "url": "https://crates.io/crates/walkdir"},
    "winapi-util": {"license": "Unlicense OR MIT", "android_elf": False, "url": "https://crates.io/crates/winapi-util"},
    "windows-link": {"license": "MIT OR Apache-2.0", "android_elf": False, "url": "https://crates.io/crates/windows-link"},
    "windows-sys": {"license": "MIT OR Apache-2.0", "android_elf": False, "url": "https://crates.io/crates/windows-sys"},
    "windows-targets": {"license": "MIT OR Apache-2.0", "android_elf": False, "url": "https://crates.io/crates/windows-targets"},
    "windows_aarch64_gnullvm": {"license": "MIT OR Apache-2.0", "android_elf": False, "url": "https://crates.io/crates/windows_aarch64_gnullvm"},
    "windows_aarch64_msvc": {"license": "MIT OR Apache-2.0", "android_elf": False, "url": "https://crates.io/crates/windows_aarch64_msvc"},
    "windows_i686_gnu": {"license": "MIT OR Apache-2.0", "android_elf": False, "url": "https://crates.io/crates/windows_i686_gnu"},
    "windows_i686_msvc": {"license": "MIT OR Apache-2.0", "android_elf": False, "url": "https://crates.io/crates/windows_i686_msvc"},
    "windows_x86_64_gnu": {"license": "MIT OR Apache-2.0", "android_elf": False, "url": "https://crates.io/crates/windows_x86_64_gnu"},
    "windows_x86_64_gnullvm": {"license": "MIT OR Apache-2.0", "android_elf": False, "url": "https://crates.io/crates/windows_x86_64_gnullvm"},
    "windows_x86_64_msvc": {"license": "MIT OR Apache-2.0", "android_elf": False, "url": "https://crates.io/crates/windows_x86_64_msvc"},
}

# Verified SPDX licenses for direct Maven group prefixes when AboutLibraries metadata is absent.
DEFAULT_MAVEN_LICENSE_BY_GROUP: List[Tuple[str, str]] = [
    ("androidx.", "Apache-2.0"),
    ("com.google.android.", "Apache-2.0"),
    ("com.google.guava", "Apache-2.0"),
    ("org.jetbrains.kotlin", "Apache-2.0"),
    ("org.jetbrains.kotlinx", "Apache-2.0"),
    ("org.jetbrains:annotations", "Apache-2.0"),
    ("io.coil-kt.coil3", "Apache-2.0"),
    ("io.github.reactivecircus.cache4k", "Apache-2.0"),
    ("com.mikepenz", "Apache-2.0"),
    ("dev.patrickgold", "Apache-2.0"),
    ("com.materialkolor", "MIT"),
    ("com.microsoft.onnxruntime", "MIT"),
    ("com.squareup.", "Apache-2.0"),
    ("co.touchlab:stately-", "Apache-2.0"),
    ("org.jetbrains.compose.", "Apache-2.0"),
]

VALID_SIMPLE_SPDX_IDS: Set[str] = {
    "0BSD",
    "Apache-2.0",
    "BSD-2-Clause",
    "BSD-3-Clause",
    "BlueOak-1.0.0",
    "CC-BY-4.0",
    "CC-BY-SA-4.0",
    "CC0-1.0",
    "EPL-2.0",
    "ISC",
    "LGPL-2.1-only",
    "LGPL-2.1-or-later",
    "MIT",
    "MPL-2.0",
    "OFL-1.1",
    "Python-2.0",
    "Unicode-3.0",
    "Unlicense",
    "Zlib",
}

ABOUTLIBRARIES_SPDX_NORMALIZE: Dict[str, str] = {
    "apache-2.0": "Apache-2.0",
    "the apache software license, version 2.0": "Apache-2.0",
    "apache license 2.0": "Apache-2.0",
    "mit": "MIT",
    "mit license": "MIT",
    "bsd-2-clause": "BSD-2-Clause",
    "bsd-3-clause": "BSD-3-Clause",
    "isc": "ISC",
    "lgpl-2.1": "LGPL-2.1-only",
    "lgpl-2.1-only": "LGPL-2.1-only",
    "cc-by-4.0": "CC-BY-4.0",
    "unicode-3.0": "Unicode-3.0",
    "cc0-1.0": "CC0-1.0",
    "epl-2.0": "EPL-2.0",
    "mpl-2.0": "MPL-2.0",
    "unlicense": "Unlicense",
}


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as fh:
        for chunk in iter(lambda: fh.read(65536), b""):
            h.update(chunk)
    return h.hexdigest()


def parse_gradle_properties(repo_root: Path) -> Dict[str, str]:
    props: Dict[str, str] = {}
    gp = repo_root / "gradle.properties"
    if gp.is_file():
        for raw in gp.read_text(encoding="utf-8").splitlines():
            line = raw.strip()
            if not line or line.startswith("#") or "=" not in line:
                continue
            k, v = line.split("=", 1)
            props[k.strip()] = v.strip()
    return props


def resolve_deterministic_timestamp(repo_root: Path, explicit: Optional[str]) -> str:
    if explicit:
        return explicit
    sde = os.environ.get("SOURCE_DATE_EPOCH")
    if sde and sde.isdigit():
        dt = datetime.datetime.fromtimestamp(int(sde), tz=datetime.timezone.utc)
        return dt.strftime("%Y-%m-%dT%H:%M:%SZ")
    try:
        out = subprocess.check_output(
            ["git", "log", "-1", "--format=%ct"],
            cwd=repo_root,
            stderr=subprocess.DEVNULL,
            text=True,
        ).strip()
        if out.isdigit():
            dt = datetime.datetime.fromtimestamp(int(out), tz=datetime.timezone.utc)
            return dt.strftime("%Y-%m-%dT%H:%M:%SZ")
    except Exception:
        pass
    return "2026-12-19T00:00:00Z"


def resolve_git_sha(repo_root: Path) -> str:
    try:
        return subprocess.check_output(
            ["git", "rev-parse", "HEAD"],
            cwd=repo_root,
            stderr=subprocess.DEVNULL,
            text=True,
        ).strip()
    except Exception:
        return "unknown"


def make_license_list(license_str: Optional[str], fallback_name: Optional[str] = None) -> List[Dict[str, Any]]:
    """Encodes a license string into CycloneDX 1.5 `licenses` format."""
    if license_str:
        trimmed = license_str.strip()
        norm = ABOUTLIBRARIES_SPDX_NORMALIZE.get(trimmed.lower())
        if norm and norm in VALID_SIMPLE_SPDX_IDS:
            return [{"license": {"id": norm}}]
        if trimmed in VALID_SIMPLE_SPDX_IDS:
            return [{"license": {"id": trimmed}}]
        if " OR " in trimmed or " AND " in trimmed:
            return [{"expression": trimmed}]
        return [{"license": {"name": trimmed}}]
    if fallback_name:
        return [{"license": {"name": fallback_name}}]
    return []


# Ids that earlier SBOMs gave to two inputs of the Nepali lexicon; kept so that references stay stable.
LEXICON_INPUT_REF_IDS = {
    "mpp-ne-np": "nepali-hunspell-mpp-component",
    "leipzig-nep_news_2020_100K": "leipzig-nep-news-2020-100k",
}
LEXICON_INPUT_ABOUTLIBRARIES_IDS = {
    "mpp-ne-np": "nepali-hunspell-mpp",
    "leipzig-nep_news_2020_100K": "leipzig-nepali-corpora",
}
LEXICON_SOURCES_ABOUTLIBRARIES_ID = "akshar-nepali-lexicon-sources"


def lexicon_inputs_from_manifest(ne_prov: Dict[str, Any]) -> Optional[List[Dict[str, Any]]]:
    """The packs and sources of the shipped Nepali lexicon as its build recorded them.

    Read from ``lexicon_manifest`` in the Nepali PROVENANCE.json, the one record every statement about the
    lexicon is written from (tools/provenance/sync.py). One entry per pack the build read and one per source
    of such a pack, each with the licence the pack manifest gives it. A pack the build did not read is not
    part of the file and gets no entry. Returns None when the record has no manifest.
    """
    manifest = ne_prov.get("lexicon_manifest")
    if not isinstance(manifest, dict):
        return None
    counts = ne_prov.get("corpora_used_for_weights_tiers_and_pairs", {})
    legacy = ne_prov.get("extended_akd_sources", {}).get("independent_corpus_calibration", {}).get("files", {})
    out: List[Dict[str, Any]] = []
    seen: Set[str] = set()
    for pack_id, pack in manifest.get("packs", {}).items():
        if not pack.get("read_by_this_build"):
            continue
        open_class = pack.get("source_class") == "production"
        out.append({
            "id": f"akshar-lexicon-pack-{pack_id}",
            "name": f"{pack.get('title', pack_id)} (pack '{pack_id}' of the Nepali lexicon)",
            "category": "lexicon-pack",
            "license_spdx": pack.get("licence_spdx"),
            "license_status": "verified-open" if open_class else f"not-production:{pack.get('source_class', '')}",
            "source_url": "",
            "aboutlibraries_id": LEXICON_SOURCES_ABOUTLIBRARIES_ID,
            "hash": pack.get("pack_manifest", {}).get("sha256", ""),
            "properties": {
                "akshar:lexicon_pack:id": pack_id,
                "akshar:lexicon_pack:role": str(pack.get("role", "")),
                "akshar:lexicon_pack:entries": str(pack.get("entries", {}).get("total", 0)),
                "akshar:lexicon_pack:source_class": str(pack.get("source_class", "")),
                "akshar:lexicon_pack:manifest": str(pack.get("pack_manifest", {}).get("file", "")),
            },
        })
        groups = (
            ("vocabulary", pack.get("vocabulary_sources", [])),
            ("weights-word-pairs-or-name-marks", pack.get("sources", [])),
            ("evidence-for-admitted-words", pack.get("word_evidence_sources", [])),
        )
        for role, sources in groups:
            for source in sources:
                source_id = str(source.get("id", ""))
                ref_id = LEXICON_INPUT_REF_IDS.get(source_id, source_id)
                if ref_id in seen:
                    ref_id = f"{ref_id}-{pack_id}"
                seen.add(ref_id)
                spdx = source.get("licence_spdx")
                source_class = source.get("class", pack.get("source_class"))
                used = counts.get(source_id, {})
                digest = used.get("unigram_table_sha256", "")
                if not digest and ref_id == "leipzig-nep-news-2020-100k":
                    digest = legacy.get("leipzig_freq", {}).get("sha256", "")
                if not digest and source_id == "mpp-ne-np":
                    digest = ne_prov.get("outputs", {}).get("akshar_ne_v1.tsv", {}).get("sha256", "")
                properties = {
                    "akshar:provenance:pack": pack_id,
                    "akshar:provenance:role": role,
                    "akshar:provenance:licence_basis": (
                        "SPDX id in the pack manifest" if spdx else "licence as the source states it (pack manifest)"
                    ),
                }
                if role != "vocabulary":
                    properties["akshar:provenance:contents"] = (
                        "single-words-only" if role == "evidence-for-admitted-words" else "aggregate-counts-or-single-name-words-only"
                    )
                if source.get("attribution") or used.get("attribution"):
                    properties["akshar:provenance:attribution"] = str(source.get("attribution") or used.get("attribution"))
                out.append({
                    "id": ref_id,
                    "name": str(source.get("title", source_id)),
                    "category": "compiled-lexicon-input",
                    "license_spdx": spdx,
                    "license_name": None if spdx else source.get("licence_as_stated"),
                    "license_status": (
                        "verified-open" if source_class == "production" else f"not-production:{source_class}"
                    ),
                    "source_url": source.get("url", ""),
                    "aboutlibraries_id": LEXICON_INPUT_ABOUTLIBRARIES_IDS.get(source_id, LEXICON_SOURCES_ABOUTLIBRARIES_ID),
                    "hash": digest,
                    "properties": properties,
                })
    return out


def finalize_bom(bom: Dict[str, Any]) -> Dict[str, Any]:
    """Sorts lists deterministically and computes a reproducible UUIDv5 serialNumber."""
    bom["components"] = sorted(
        bom.get("components", []),
        key=lambda c: (c.get("type", ""), c.get("bom-ref", "")),
    )
    deps = bom.get("dependencies", [])
    cleaned_deps: List[Dict[str, Any]] = []
    for d in sorted(deps, key=lambda x: x["ref"]):
        entry: Dict[str, Any] = {"ref": d["ref"]}
        on = sorted(set(d.get("dependsOn", [])))
        if on:
            entry["dependsOn"] = on
        cleaned_deps.append(entry)
    bom["dependencies"] = cleaned_deps

    payload_for_uuid = json.dumps(
        {k: v for k, v in bom.items() if k != "serialNumber"},
        sort_keys=True,
        ensure_ascii=False,
        separators=(",", ":"),
    )
    serial = f"urn:uuid:{uuid.uuid5(AKSHAR_SBOM_NAMESPACE, payload_for_uuid)}"

    ordered: Dict[str, Any] = {
        "$schema": CYCLONEDX_SCHEMA_URI,
        "bomFormat": "CycloneDX",
        "specVersion": CYCLONEDX_SPEC_VERSION,
        "serialNumber": serial,
        "version": 1,
        "metadata": bom["metadata"],
        "components": bom["components"],
        "dependencies": bom["dependencies"],
    }
    return ordered


def write_json(path: Path, data: Dict[str, Any]) -> str:
    path.parent.mkdir(parents=True, exist_ok=True)
    text = json.dumps(data, indent=2, ensure_ascii=False) + "\n"
    path.write_text(text, encoding="utf-8")
    return sha256_file(path)


# ---------------------------------------------------------------------------
# Cargo.lock parser & Rust SBOM builder
# ---------------------------------------------------------------------------


def parse_cargo_lock(lock_path: Path) -> List[Dict[str, Any]]:
    """Minimal stdlib parser for Cargo.lock (v3/v4 [[package]] blocks)."""
    packages: List[Dict[str, Any]] = []
    current: Optional[Dict[str, Any]] = None
    in_deps = False

    for raw in lock_path.read_text(encoding="utf-8").splitlines():
        line = raw.strip()
        if not line or line.startswith("#"):
            continue
        if line == "[[package]]":
            if current is not None:
                packages.append(current)
            current = {"dependencies": []}
            in_deps = False
            continue
        if current is None:
            continue
        if in_deps:
            if line == "]":
                in_deps = False
                continue
            m = re.match(r'^"([^"]+)"', line)
            if m:
                current["dependencies"].append(m.group(1))
            continue
        if line.startswith("dependencies = ["):
            if line.endswith("]"):
                inner = line[len("dependencies = [") : -1]
                for m in re.finditer(r'"([^"]+)"', inner):
                    current["dependencies"].append(m.group(1))
            else:
                in_deps = True
            continue
        m_kv = re.match(r'^([a-zA-Z0-9_-]+)\s*=\s*"([^"]*)"$', line)
        if m_kv:
            current[m_kv.group(1)] = m_kv.group(2)

    if current is not None:
        packages.append(current)
    return packages


def cargo_purl(name: str, version: str) -> str:
    return f"pkg:cargo/{urllib.parse.quote(name, safe='')}@{urllib.parse.quote(version, safe='')}"


def build_rust_components(
    repo_root: Path,
    android_elf_only: bool,
) -> Tuple[List[Dict[str, Any]], Dict[str, List[str]], str]:
    lock_path = repo_root / "lib" / "native" / "src" / "main" / "rust" / "Cargo.lock"
    pkgs = parse_cargo_lock(lock_path)

    by_name: Dict[str, List[Dict[str, Any]]] = {}
    for p in pkgs:
        by_name.setdefault(p["name"], []).append(p)

    components: List[Dict[str, Any]] = []
    included_refs: Set[str] = set()
    ref_by_pkg_id: Dict[Tuple[str, str], str] = {}
    root_ref = ""

    for p in pkgs:
        name = p["name"]
        version = p["version"]
        meta = VERIFIED_CARGO_CRATE_LICENSES.get(name)
        if meta is None:
            raise ValueError(
                f"Unaudited Rust crate in Cargo.lock: {name} {version}. "
                "Audit its license and add it to VERIFIED_CARGO_CRATE_LICENSES in tools/sbom/generate_sbom.py."
            )
        if android_elf_only and not meta.get("android_elf", True):
            continue
        is_local = bool(meta.get("local", False))
        bom_ref = f"rust:{name}@{version}"
        ref_by_pkg_id[(name, version)] = bom_ref
        if name == "fl_native_rust":
            root_ref = bom_ref
            if not android_elf_only:
                # Root component is emitted under metadata.component for standalone Rust SBOM
                included_refs.add(bom_ref)
                continue

        comp: Dict[str, Any] = {
            "type": "library",
            "bom-ref": bom_ref,
            "name": name,
            "version": version,
            "scope": "required" if meta.get("android_elf", True) else "optional",
            "licenses": make_license_list(meta["license"]),
            "properties": [
                {"name": "akshar:ecosystem", "value": "cargo"},
                {"name": "akshar:android_elf_linked", "value": "true" if meta.get("android_elf", True) else "false"},
                {"name": "akshar:local_crate", "value": "true" if is_local else "false"},
            ],
        }
        if not is_local:
            comp["purl"] = cargo_purl(name, version)
        if p.get("checksum"):
            comp["hashes"] = [{"alg": "SHA-256", "content": p["checksum"]}]
        if meta.get("url"):
            comp["externalReferences"] = [{"type": "website", "url": meta["url"]}]
        components.append(comp)
        included_refs.add(bom_ref)

    dep_map: Dict[str, List[str]] = {}
    for p in pkgs:
        src_ref = ref_by_pkg_id.get((p["name"], p["version"]))
        if not src_ref or src_ref not in included_refs:
            continue
        targets: List[str] = []
        for dep_spec in p.get("dependencies", []):
            parts = dep_spec.split()
            dep_name = parts[0]
            dep_ver = parts[1] if len(parts) > 1 else None
            candidates = by_name.get(dep_name, [])
            chosen = None
            if dep_ver:
                for c in candidates:
                    if c["version"] == dep_ver:
                        chosen = c
                        break
            elif candidates:
                chosen = candidates[0]
            if chosen:
                tgt_ref = ref_by_pkg_id.get((chosen["name"], chosen["version"]))
                if tgt_ref and tgt_ref in included_refs:
                    targets.append(tgt_ref)
        dep_map[src_ref] = sorted(set(targets))

    return components, dep_map, root_ref


def generate_rust_sbom(repo_root: Path, version: str, timestamp: str) -> Dict[str, Any]:
    git_sha = resolve_git_sha(repo_root)
    components, dep_map, root_ref = build_rust_components(repo_root, android_elf_only=False)
    lock_path = repo_root / "lib" / "native" / "src" / "main" / "rust" / "Cargo.lock"
    root_comp: Dict[str, Any] = {
        "type": "library",
        "bom-ref": root_ref,
        "group": "org.akshar",
        "name": "fl_native_rust",
        "version": version,
        "description": "Akshar native Rust JNI library (:lib:native) pinned by lib/native/src/main/rust/Cargo.lock.",
        "licenses": [{"license": {"id": "Apache-2.0"}}],
        "properties": [
            {"name": "akshar:git_commit", "value": git_sha},
            {"name": "akshar:lockfile", "value": "lib/native/src/main/rust/Cargo.lock"},
            {"name": "akshar:lockfile_sha256", "value": sha256_file(lock_path)},
        ],
    }
    deps = [{"ref": ref, "dependsOn": targets} for ref, targets in sorted(dep_map.items())]
    return finalize_bom(
        {
            "metadata": {
                "timestamp": timestamp,
                "tools": {
                    "components": [
                        {
                            "type": "application",
                            "name": TOOL_NAME,
                            "version": TOOL_VERSION,
                            "author": "The Akshar Contributors",
                        }
                    ]
                },
                "component": root_comp,
                "licenses": [{"license": {"id": "Apache-2.0"}}],
            },
            "components": components,
            "dependencies": deps,
        }
    )


# ---------------------------------------------------------------------------
# Website npm package-lock.json SBOM builder
# ---------------------------------------------------------------------------


def npm_purl(name: str, version: str) -> str:
    if name.startswith("@") and "/" in name:
        scope, pkg = name.split("/", 1)
        encoded = f"{urllib.parse.quote(scope, safe='')}/{urllib.parse.quote(pkg, safe='')}"
    else:
        encoded = urllib.parse.quote(name, safe="")
    return f"pkg:npm/{encoded}@{urllib.parse.quote(version, safe='')}"


def parse_npm_integrity(integrity: Optional[str]) -> List[Dict[str, str]]:
    if not integrity or "-" not in integrity:
        return []
    alg, b64 = integrity.split("-", 1)
    alg_map = {"sha512": "SHA-512", "sha256": "SHA-256", "sha384": "SHA-384"}
    cdx_alg = alg_map.get(alg.lower())
    if not cdx_alg:
        return []
    try:
        raw = base64.b64decode(b64)
        return [{"alg": cdx_alg, "content": raw.hex()}]
    except Exception:
        return []


def extract_npm_pkg_name(lock_key: str) -> str:
    parts = lock_key.split("node_modules/")
    return parts[-1]


def generate_website_sbom(repo_root: Path, version: str, timestamp: str) -> Dict[str, Any]:
    git_sha = resolve_git_sha(repo_root)
    pkg_json_path = repo_root / "website" / "package.json"
    lock_path = repo_root / "website" / "package-lock.json"
    pkg_json = json.loads(pkg_json_path.read_text(encoding="utf-8"))
    lock = json.loads(lock_path.read_text(encoding="utf-8"))
    packages: Dict[str, Any] = lock.get("packages", {})

    root_ref = f"npm:akshar-website@{version}"
    root_comp: Dict[str, Any] = {
        "type": "application",
        "bom-ref": root_ref,
        "group": "org.akshar",
        "name": pkg_json.get("name", "akshar-website"),
        "version": version,
        "description": pkg_json.get("description", "Akshar official website and Akshar Language Lab"),
        "licenses": make_license_list(pkg_json.get("license", "Apache-2.0")),
        "properties": [
            {"name": "akshar:git_commit", "value": git_sha},
            {"name": "akshar:lockfile", "value": "website/package-lock.json"},
            {"name": "akshar:lockfile_sha256", "value": sha256_file(lock_path)},
            {"name": "akshar:bundled_in_android_apk", "value": "false"},
        ],
    }

    components_by_ref: Dict[str, Dict[str, Any]] = {}
    ref_by_lock_key: Dict[str, str] = {}

    for lock_key, meta in sorted(packages.items()):
        if not lock_key:
            continue
        name = meta.get("name") or extract_npm_pkg_name(lock_key)
        ver = meta.get("version", "0.0.0")
        bom_ref = f"npm:{name}@{ver}"
        ref_by_lock_key[lock_key] = bom_ref
        is_dev = bool(meta.get("dev", False))
        is_opt = bool(meta.get("optional", False))
        scope = "optional" if (is_dev or is_opt) else "required"

        if bom_ref in components_by_ref:
            # If the same name@version is required in any tree path, promote scope to required.
            if scope == "required":
                components_by_ref[bom_ref]["scope"] = "required"
                for prop in components_by_ref[bom_ref]["properties"]:
                    if prop["name"] == "akshar:npm_dev":
                        prop["value"] = "false"
            continue

        comp: Dict[str, Any] = {
            "type": "library",
            "bom-ref": bom_ref,
            "name": name,
            "version": ver,
            "scope": scope,
            "purl": npm_purl(name, ver),
            "licenses": make_license_list(meta.get("license"), fallback_name="Unknown"),
            "properties": [
                {"name": "akshar:ecosystem", "value": "npm"},
                {"name": "akshar:npm_dev", "value": "true" if is_dev else "false"},
                {"name": "akshar:npm_optional", "value": "true" if is_opt else "false"},
            ],
        }
        hashes = parse_npm_integrity(meta.get("integrity"))
        if hashes:
            comp["hashes"] = hashes
        if meta.get("resolved"):
            comp["externalReferences"] = [{"type": "distribution", "url": meta["resolved"]}]
        components_by_ref[bom_ref] = comp

    def resolve_npm_dep_ref(parent_lock_key: str, dep_name: str) -> Optional[str]:
        if parent_lock_key:
            candidate = f"{parent_lock_key}/node_modules/{dep_name}"
            if candidate in ref_by_lock_key:
                return ref_by_lock_key[candidate]
            # Walk up ancestor node_modules
            cur = parent_lock_key
            while "node_modules/" in cur:
                idx = cur.rfind("node_modules/")
                prefix = cur[:idx]
                cand = f"{prefix}node_modules/{dep_name}"
                if cand in ref_by_lock_key:
                    return ref_by_lock_key[cand]
                cur = prefix.rstrip("/")
        top = f"node_modules/{dep_name}"
        return ref_by_lock_key.get(top)

    dep_map: Dict[str, Set[str]] = {root_ref: set()}
    root_meta = packages.get("", {})
    for dep_name in list(root_meta.get("dependencies", {}).keys()) + list(root_meta.get("devDependencies", {}).keys()):
        tgt = resolve_npm_dep_ref("", dep_name)
        if tgt:
            dep_map[root_ref].add(tgt)

    for lock_key, meta in sorted(packages.items()):
        if not lock_key:
            continue
        src_ref = ref_by_lock_key[lock_key]
        dep_map.setdefault(src_ref, set())
        for dep_name in list(meta.get("dependencies", {}).keys()) + list(meta.get("optionalDependencies", {}).keys()):
            tgt = resolve_npm_dep_ref(lock_key, dep_name)
            if tgt and tgt != src_ref:
                dep_map[src_ref].add(tgt)

    deps = [{"ref": ref, "dependsOn": sorted(targets)} for ref, targets in sorted(dep_map.items())]
    return finalize_bom(
        {
            "metadata": {
                "timestamp": timestamp,
                "tools": {
                    "components": [
                        {
                            "type": "application",
                            "name": TOOL_NAME,
                            "version": TOOL_VERSION,
                            "author": "The Akshar Contributors",
                        }
                    ]
                },
                "component": root_comp,
                "licenses": [{"license": {"id": "Apache-2.0"}}],
            },
            "components": list(components_by_ref.values()),
            "dependencies": deps,
        }
    )


# ---------------------------------------------------------------------------
# Android Variant (Offline / Full) SBOM builder
# ---------------------------------------------------------------------------


def parse_manifest_permissions(manifest_paths: Sequence[Path]) -> List[str]:
    perms: Set[str] = set()
    android_ns = "{http://schemas.android.com/apk/res/android}"
    for mp in manifest_paths:
        if not mp.is_file():
            continue
        root = ET.parse(mp).getroot()
        for elem in root.findall("uses-permission") + root.findall("uses-permission-sdk-23"):
            name = elem.attrib.get(f"{android_ns}name") or elem.attrib.get("name")
            if name:
                perms.add(name)
    return sorted(perms)


def parse_aapt2_permissions(aapt2_path: Path) -> List[str]:
    """Parses `aapt2 dump permissions <apk>` output into sorted permission names."""
    perms: Set[str] = set()
    if not aapt2_path.is_file():
        return []
    for raw in aapt2_path.read_text(encoding="utf-8", errors="ignore").splitlines():
        m = re.search(r"uses-permission:\s+name='([^']+)'", raw)
        if m:
            perms.add(m.group(1))
    return sorted(perms)


def inspect_apk_actual_contents(apk_path: Path) -> Dict[str, Any]:
    """Reads actual shipped files inside the compiled APK ZIP archive."""
    native_libs_by_abi: Dict[str, Dict[str, str]] = {}
    asset_hashes: Dict[str, str] = {}
    meta_inf_versions: Dict[str, str] = {}
    dex_files: List[str] = []
    font_files: List[str] = []
    sticker_files: List[str] = []
    total_assets = 0

    with zipfile.ZipFile(apk_path, "r") as zf:
        for name in sorted(zf.namelist()):
            if name.endswith("/"):
                continue
            if re.match(r"^classes\d*\.dex$", name):
                dex_files.append(name)
            elif name.startswith("lib/") and name.endswith(".so"):
                parts = name.split("/")
                if len(parts) == 3:
                    abi, lib_name = parts[1], parts[2]
                    digest = hashlib.sha256(zf.read(name)).hexdigest()
                    native_libs_by_abi.setdefault(abi, {})[lib_name] = digest
            elif name.startswith("assets/"):
                total_assets += 1
                rel = name[len("assets/") :]
                lower = rel.lower()
                if lower.endswith((".ttf", ".otf", ".woff", ".woff2")):
                    font_files.append(rel)
                if "sticker" in lower and lower.endswith((".png", ".webp", ".gif", ".svg")):
                    sticker_files.append(rel)
                if rel in (
                    "license/project_license.txt",
                    "license/notice.txt",
                    "ime/dict/ne_NP/akshar_ne_v1.akd",
                    "ime/dict/ne_NP/akshar_ne_v1.tsv",
                    "ime/dict/ne_NP/akshar_ne_roman_v1.tsv",
                    "ime/dict/ne_NP/LICENSE_LGPL-2.1.txt",
                    "ime/dict/ne_NP/README_ne_NP.txt",
                    "ime/dict/ne_NP/PROVENANCE.json",
                    "ime/dict/en_US/akshar_en_v1.tsv",
                    "ime/dict/en_US/README_en_US.txt",
                    "ime/dict/en_US/PROVENANCE.json",
                    "ime/dict/names/akshar_names_v1.txt",
                    "ime/dict/names/PROVENANCE.json",
                    "ime/dict/data.json",
                    "ime/emoji/akshar_emoji_ne.tsv",
                    "ime/emoji/PROVENANCE.json",
                ) or rel.startswith(("ime/translit/", "ime/translit-selftest/")):
                    # The transliteration model that every build carries is hashed too, and so are
                    # the reference answers of the parity self-test of a debug build.
                    asset_hashes[rel] = hashlib.sha256(zf.read(name)).hexdigest()
            elif name.startswith("META-INF/") and name.endswith(".version"):
                coord_key = name[len("META-INF/") : -len(".version")]
                ver_text = zf.read(name).decode("utf-8", errors="ignore").strip()
                if ver_text:
                    meta_inf_versions[coord_key] = ver_text

    return {
        "apk_sha256": sha256_file(apk_path),
        "apk_size_bytes": apk_path.stat().st_size,
        "dex_count": len(dex_files),
        "native_abis": sorted(native_libs_by_abi.keys()),
        "native_libs": {abi: dict(sorted(libs.items())) for abi, libs in sorted(native_libs_by_abi.items())},
        "total_asset_files": total_assets,
        "asset_hashes": dict(sorted(asset_hashes.items())),
        "font_files": sorted(font_files),
        "sticker_files": sorted(sticker_files),
        "meta_inf_versions": dict(sorted(meta_inf_versions.items())),
    }


def extract_aboutlibraries_from_apk(apk_path: Path) -> Optional[Dict[str, Any]]:
    with zipfile.ZipFile(apk_path, "r") as zf:
        names = sorted(zf.namelist())
        primary = [n for n in names if n == "res/raw/aboutlibraries.json"]
        secondary = [
            n for n in names
            if n != "res/raw/aboutlibraries.json"
            and ((n.startswith("res/") and n.endswith(".json")) or n.startswith("res/raw/"))
        ]
        # AGP release resource path shortening can rename res/raw/aboutlibraries.json
        # to a shortened entry such as res/aB (with or without .json extension).
        shortened = [
            n for n in names
            if n.startswith("res/")
            and not n.endswith("/")
            and n not in primary
            and n not in secondary
            and not n.endswith((".xml", ".png", ".webp", ".jpg", ".jpeg", ".9.png", ".ogg", ".ttf", ".otf"))
        ]
        for name in primary + secondary + shortened:
            try:
                info = zf.getinfo(name)
                if info.file_size < 32 or info.file_size > 10 * 1024 * 1024:
                    continue
                raw = zf.read(name)
                if not raw.lstrip().startswith(b"{"):
                    continue
                data = json.loads(raw.decode("utf-8"))
                if isinstance(data, dict) and "libraries" in data and "licenses" in data:
                    return data
            except Exception:
                continue
    return None


def index_aboutlibraries(ab_data: Optional[Dict[str, Any]]) -> Dict[str, Dict[str, Any]]:
    if not ab_data:
        return {}
    licenses_by_hash: Dict[str, Dict[str, Any]] = {}
    for lic in ab_data.get("licenses", {}).values() if isinstance(ab_data.get("licenses"), dict) else ab_data.get("licenses", []):
        if isinstance(lic, dict) and lic.get("hash"):
            licenses_by_hash[lic["hash"]] = lic

    by_id: Dict[str, Dict[str, Any]] = {}
    for lib in ab_data.get("libraries", []):
        uid = lib.get("uniqueId")
        if not uid:
            continue
        lic_names: List[str] = []
        for lref in lib.get("licenses", []):
            lobj = licenses_by_hash.get(lref)
            if lobj:
                spdx = lobj.get("spdxId") or lobj.get("name") or lref
                lic_names.append(spdx)
            else:
                lic_names.append(lref)
        by_id[uid] = {
            "name": lib.get("name"),
            "description": lib.get("description"),
            "website": lib.get("website"),
            "licenses": lic_names,
            "developers": [d.get("name") for d in lib.get("developers", []) if isinstance(d, dict) and d.get("name")],
        }
    return by_id


def parse_libs_versions_toml_fallback(repo_root: Path) -> List[Dict[str, Any]]:
    """Fallback Maven inventory parsed from gradle/libs.versions.toml when Gradle output is absent."""
    toml_path = repo_root / "gradle" / "libs.versions.toml"
    versions: Dict[str, str] = {}
    section = ""
    modules: List[Dict[str, Any]] = []
    excluded_test_aliases = {
        "androidx-benchmark-macro",
        "androidx-compose-ui-test-junit4",
        "androidx-test-ext",
        "androidx-test-espresso-core",
        "androidx-test-uiautomator",
        "junit4",
        "junit-vintage-engine",
        "kotest-assertions-core",
        "kotest-property",
        "kotest-runner-junit5",
        "kotlin-test",
        "kotlin-test-junit5",
        "kotlinx-coroutines-test",
        "robolectric",
        "turbine",
        "androidx-room-compiler",
        "patrickgold-jetpref-datastore-model-processor",
    }

    for raw in toml_path.read_text(encoding="utf-8").splitlines():
        line = raw.strip()
        if not line or line.startswith("#"):
            continue
        if line.startswith("[") and line.endswith("]"):
            section = line[1:-1].strip()
            continue
        if section == "versions":
            m = re.match(r'^([a-zA-Z0-9_-]+)\s*=\s*"([^"]+)"', line)
            if m:
                versions[m.group(1)] = m.group(2)
        elif section == "libraries":
            m = re.match(r"^([a-zA-Z0-9_-]+)\s*=\s*\{(.+)\}$", line)
            if not m:
                continue
            alias, body = m.group(1), m.group(2)
            if alias in excluded_test_aliases:
                continue
            mod_m = re.search(r'module\s*=\s*"([^"]+)"', body)
            grp_m = re.search(r'group\s*=\s*"([^"]+)"', body)
            nam_m = re.search(r'name\s*=\s*"([^"]+)"', body)
            vref_m = re.search(r'version\.ref\s*=\s*"([^"]+)"', body)
            vlit_m = re.search(r'version\s*=\s*"([^"]+)"', body)
            if mod_m and ":" in mod_m.group(1):
                group, artifact = mod_m.group(1).split(":", 1)
            elif grp_m and nam_m:
                group, artifact = grp_m.group(1), nam_m.group(1)
            else:
                continue
            ver = versions.get(vref_m.group(1), "bom-managed") if vref_m else (vlit_m.group(1) if vlit_m else "bom-managed")
            modules.append(
                {
                    "coordinate": f"{group}:{artifact}:{ver}",
                    "group": group,
                    "artifact": artifact,
                    "version": ver,
                    "file": None,
                    "sha256": None,
                    "size_bytes": 0,
                }
            )
    return sorted(modules, key=lambda x: x["coordinate"])


def lookup_aboutlibraries_entry(
    ab_index: Dict[str, Dict[str, Any]],
    group: str,
    artifact: str,
) -> Optional[Dict[str, Any]]:
    """Looks up AboutLibraries metadata for exact or KMP-suffixed Maven artifacts."""
    exact = ab_index.get(f"{group}:{artifact}")
    if exact is not None:
        return exact
    for suffix in ("-android-debug", "-android-release", "-android", "-jvm"):
        if artifact.endswith(suffix):
            base = artifact[: -len(suffix)]
            found = ab_index.get(f"{group}:{base}")
            if found is not None:
                return found
    return None


def infer_maven_license(group: str, artifact: str, ab_entry: Optional[Dict[str, Any]]) -> List[Dict[str, Any]]:
    if ab_entry and ab_entry.get("licenses"):
        lics: List[Dict[str, Any]] = []
        seen: Set[str] = set()
        for raw_lic in ab_entry["licenses"]:
            if raw_lic not in seen:
                seen.add(raw_lic)
                lics.extend(make_license_list(raw_lic))
        if lics:
            return lics
    coord = f"{group}:{artifact}"
    for prefix, spdx in DEFAULT_MAVEN_LICENSE_BY_GROUP:
        if coord.startswith(prefix) or group.startswith(prefix):
            return [{"license": {"id": spdx}}]
    return [{"license": {"name": "See Maven POM metadata"}}]


def maven_purl(group: str, artifact: str, version: str) -> str:
    return (
        f"pkg:maven/{urllib.parse.quote(group, safe='')}/"
        f"{urllib.parse.quote(artifact, safe='')}@{urllib.parse.quote(version, safe='')}"
    )


ANDROID_EDITIONS = ("offline", "voice", "full")
ANDROID_EDITION_DESCRIPTIONS = {
    "offline": "Akshar (अक्षर) Strict Offline Edition Android IME (zero INTERNET, zero RECORD_AUDIO)",
    "voice": (
        "Akshar (अक्षर) Offline Complete Edition Android IME "
        "(zero INTERNET; RECORD_AUDIO for on-device Nepali voice typing only)"
    ),
    "full": "Akshar (अक्षर) Full Edition Android IME (includes opt-in Voice Typing RECORD_AUDIO)",
}


def generate_android_sbom(
    repo_root: Path,
    edition: str,
    build_type: str,
    version: str,
    timestamp: str,
    gradle_graph_path: Optional[Path] = None,
    aboutlibraries_path: Optional[Path] = None,
    merged_manifest_path: Optional[Path] = None,
    aapt2_permissions_path: Optional[Path] = None,
    apk_path: Optional[Path] = None,
) -> Dict[str, Any]:
    if edition not in ANDROID_EDITIONS:
        raise ValueError(f"Unsupported edition: {edition}")
    if build_type not in ("debug", "release"):
        raise ValueError(f"Unsupported build_type: {build_type}")

    props = parse_gradle_properties(repo_root)
    git_sha = resolve_git_sha(repo_root)
    base_app_id = props.get("projectApplicationId", "org.projectakshar.keyboard")
    app_id = f"{base_app_id}.debug" if build_type == "debug" else base_app_id
    version_code = int(props.get("projectVersionCode", "1"))

    gradle_graph = json.loads(gradle_graph_path.read_text(encoding="utf-8")) if (gradle_graph_path and gradle_graph_path.is_file()) else None
    if gradle_graph:
        app_id = gradle_graph.get("application_id", app_id)

    ab_data: Optional[Dict[str, Any]] = None
    if aboutlibraries_path and aboutlibraries_path.is_file():
        ab_data = json.loads(aboutlibraries_path.read_text(encoding="utf-8"))
    elif apk_path and apk_path.is_file():
        ab_data = extract_aboutlibraries_from_apk(apk_path)
    ab_index = index_aboutlibraries(ab_data)

    apk_info = inspect_apk_actual_contents(apk_path) if (apk_path and apk_path.is_file()) else None

    if aapt2_permissions_path and aapt2_permissions_path.is_file():
        manifest_perms = parse_aapt2_permissions(aapt2_permissions_path)
        perm_source = "apk-aapt2-dump-permissions"
    elif merged_manifest_path and merged_manifest_path.is_file():
        manifest_perms = parse_manifest_permissions([merged_manifest_path])
        perm_source = str(merged_manifest_path.relative_to(repo_root)) if merged_manifest_path.is_relative_to(repo_root) else merged_manifest_path.name
    else:
        manifests = [repo_root / "app" / "src" / "main" / "AndroidManifest.xml"]
        if edition in ("voice", "full"):
            manifests.append(repo_root / "app" / "src" / edition / "AndroidManifest.xml")
        manifest_perms = parse_manifest_permissions(manifests)
        perm_source = "source-manifests"

    has_internet = "android.permission.INTERNET" in manifest_perms
    has_record_audio = "android.permission.RECORD_AUDIO" in manifest_perms

    root_ref = f"akshar:android:{edition}:{build_type}@{version}"
    apk_purl = (
        f"pkg:apk/{urllib.parse.quote(app_id, safe='.')}@{urllib.parse.quote(version, safe='')}"
        f"?edition={edition}&build_type={build_type}"
    )

    root_props = [
        {"name": "akshar:edition", "value": edition},
        {"name": "akshar:build_type", "value": build_type},
        {"name": "akshar:application_id", "value": app_id},
        {"name": "akshar:version_code", "value": str(version_code)},
        {"name": "akshar:git_commit", "value": git_sha},
        {"name": "akshar:dependency_source", "value": "gradle-resolved-runtime-classpath" if gradle_graph else "static-catalog-fallback"},
        {"name": "akshar:manifest_permission_source", "value": perm_source},
        {"name": "akshar:manifest_permissions", "value": ",".join(manifest_perms)},
        {"name": "akshar:offline_zero_internet", "value": "true" if not has_internet else "false"},
        {"name": "akshar:offline_zero_record_audio", "value": "true" if not has_record_audio else "false"},
        {"name": "akshar:voice_typing_included", "value": "true" if edition in ("voice", "full") else "false"},
        {"name": "akshar:aboutlibraries_bundled", "value": "true" if ab_data else "false"},
    ]

    root_comp: Dict[str, Any] = {
        "type": "application",
        "bom-ref": root_ref,
        "group": "org.akshar",
        "name": f"akshar-keyboard-{edition}",
        "version": version,
        "description": (
            ANDROID_EDITION_DESCRIPTIONS[edition]
        ),
        "purl": apk_purl,
        "licenses": [{"license": {"id": "Apache-2.0"}}],
        "properties": root_props,
    }
    if apk_path and apk_path.is_file() and apk_info is not None:
        root_comp["hashes"] = [{"alg": "SHA-256", "content": apk_info["apk_sha256"]}]
        unique_so = sorted({lib for libs in apk_info["native_libs"].values() for lib in libs.keys()})
        root_props.extend(
            [
                {"name": "akshar:apk_contents_verified", "value": "true"},
                {"name": "akshar:apk_filename", "value": apk_path.name},
                {"name": "akshar:apk_size_bytes", "value": str(apk_info["apk_size_bytes"])},
                {"name": "akshar:apk_dex_count", "value": str(apk_info["dex_count"])},
                {"name": "akshar:apk_native_abis", "value": ",".join(apk_info["native_abis"])},
                {"name": "akshar:apk_native_libs", "value": ",".join(unique_so)},
                {"name": "akshar:apk_asset_file_count", "value": str(apk_info["total_asset_files"])},
                {"name": "akshar:apk_font_file_count", "value": str(len(apk_info["font_files"]))},
                {"name": "akshar:apk_sticker_file_count", "value": str(len(apk_info["sticker_files"]))},
                {"name": "akshar:apk_meta_inf_version_count", "value": str(len(apk_info["meta_inf_versions"]))},
                {"name": "akshar:apk_aboutlibraries_count", "value": str(len(ab_index))},
            ]
        )
    else:
        root_props.append({"name": "akshar:apk_contents_verified", "value": "false"})

    components: List[Dict[str, Any]] = []
    dep_map: Dict[str, Set[str]] = {root_ref: set()}
    key_to_ref: Dict[str, str] = {}

    # 1. Internal Gradle project modules
    project_modules = (
        gradle_graph.get("project_modules", [])
        if gradle_graph
        else [":app", ":core:nepali-linguistics", ":lib:android", ":lib:color", ":lib:compose", ":lib:kotlin", ":lib:native", ":lib:snygg"]
    )
    root_gradle_key = gradle_graph.get("root_key", "project::app") if gradle_graph else "project::app"
    key_to_ref[root_gradle_key] = root_ref

    for mod_path in sorted(set(project_modules)):
        gkey = f"project:{mod_path}"
        if gkey == root_gradle_key:
            continue
        mod_ref = f"akshar:module:{mod_path.lstrip(':').replace(':', '-')}@{version}"
        key_to_ref[gkey] = mod_ref
        components.append(
            {
                "type": "library",
                "bom-ref": mod_ref,
                "group": "org.akshar",
                "name": mod_path,
                "version": version,
                "scope": "required",
                "licenses": [{"license": {"id": "Apache-2.0"}}],
                "properties": [
                    {"name": "akshar:ecosystem", "value": "gradle-project"},
                    {"name": "akshar:edition", "value": edition},
                ],
            }
        )
        dep_map.setdefault(mod_ref, set())
        if not gradle_graph:
            dep_map[root_ref].add(mod_ref)

    # 2. Resolved Maven runtime dependencies (or static fallback)
    maven_deps = gradle_graph.get("maven_dependencies", []) if gradle_graph else parse_libs_versions_toml_fallback(repo_root)
    for m in maven_deps:
        group = m["group"]
        artifact = m["artifact"]
        ver = m["version"]
        coord = f"{group}:{artifact}:{ver}"
        gkey = f"maven:{coord}"
        bom_ref = f"maven:{coord}"
        key_to_ref[gkey] = bom_ref
        ab_entry = lookup_aboutlibraries_entry(ab_index, group, artifact)

        comp: Dict[str, Any] = {
            "type": "library",
            "bom-ref": bom_ref,
            "group": group,
            "name": artifact,
            "version": ver,
            "scope": "required",
            "purl": maven_purl(group, artifact, ver),
            "licenses": infer_maven_license(group, artifact, ab_entry),
            "properties": [
                {"name": "akshar:ecosystem", "value": "maven"},
                {"name": "akshar:edition", "value": edition},
            ],
        }
        if apk_info is not None and group == "androidx.graphics" and artifact == "graphics-path":
            comp["properties"].extend(
                {
                    "name": f"akshar:apk_so_sha256:{abi}:libandroidx.graphics.path.so",
                    "value": libs["libandroidx.graphics.path.so"],
                }
                for abi, libs in sorted(apk_info["native_libs"].items())
                if "libandroidx.graphics.path.so" in libs
            )
        if ab_entry and ab_entry.get("description"):
            comp["description"] = ab_entry["description"]
        if m.get("sha256"):
            comp["hashes"] = [{"alg": "SHA-256", "content": m["sha256"]}]
        if ab_entry and ab_entry.get("website"):
            comp["externalReferences"] = [{"type": "website", "url": ab_entry["website"]}]
        components.append(comp)
        dep_map.setdefault(bom_ref, set())
        if not gradle_graph:
            dep_map[root_ref].add(bom_ref)

    if gradle_graph:
        for src_key, tgt_keys in gradle_graph.get("dependency_graph", {}).items():
            src_ref = key_to_ref.get(src_key)
            if not src_ref:
                continue
            dep_map.setdefault(src_ref, set())
            for tk in tgt_keys:
                tgt_ref = key_to_ref.get(tk)
                if tgt_ref and tgt_ref != src_ref:
                    dep_map[src_ref].add(tgt_ref)

    # 3. Android-ELF-linked Rust crates compiled into libfl_native.so
    rust_components, rust_dep_map, rust_root_ref = build_rust_components(repo_root, android_elf_only=True)
    if apk_info is not None:
        so_props = [
            {"name": f"akshar:apk_so_sha256:{abi}:libfl_native.so", "value": libs["libfl_native.so"]}
            for abi, libs in sorted(apk_info["native_libs"].items())
            if "libfl_native.so" in libs
        ]
        for rc in rust_components:
            if rc["bom-ref"] == rust_root_ref:
                rc.setdefault("properties", []).extend(so_props)
    components.extend(rust_components)
    for rref, rtargets in rust_dep_map.items():
        dep_map.setdefault(rref, set()).update(rtargets)
    native_mod_ref = key_to_ref.get("project::lib:native")
    if rust_root_ref:
        dep_map.setdefault(native_mod_ref or root_ref, set()).add(rust_root_ref)

    # 4. Bundled linguistic dictionaries, datasets, emojis, upstream FlorisBoard & asset attributions
    asset_prov_path = repo_root / "docs" / "ASSET_PROVENANCE.json"
    asset_prov = json.loads(asset_prov_path.read_text(encoding="utf-8"))
    ne_prov = json.loads((repo_root / "app" / "src" / "main" / "assets" / "ime" / "dict" / "ne_NP" / "PROVENANCE.json").read_text(encoding="utf-8"))
    en_prov = json.loads((repo_root / "app" / "src" / "main" / "assets" / "ime" / "dict" / "en_US" / "PROVENANCE.json").read_text(encoding="utf-8"))
    names_prov = json.loads((repo_root / "app" / "src" / "main" / "assets" / "ime" / "dict" / "names" / "PROVENANCE.json").read_text(encoding="utf-8"))
    emoji_prov = json.loads((repo_root / "app" / "src" / "main" / "assets" / "ime" / "emoji" / "PROVENANCE.json").read_text(encoding="utf-8"))

    # Upstream FlorisBoard derivative notice component
    floris_ref = "asset:florisboard-upstream@2a44855c"
    components.append(
        {
            "type": "framework",
            "bom-ref": floris_ref,
            "name": "FlorisBoard (Upstream Android IME Foundation)",
            "version": "2a44855c",
            "scope": "required",
            "description": "Independent Apache-2.0 upstream foundation (Copyright 2020-2026 The FlorisBoard Contributors); full Git history and headers preserved.",
            "licenses": [{"license": {"id": "Apache-2.0"}}],
            "externalReferences": [{"type": "vcs", "url": "https://github.com/florisboard/florisboard"}],
            "properties": [
                {"name": "akshar:asset_category", "value": "upstream-foundation"},
                {"name": "akshar:aboutlibraries_id", "value": "florisboard-upstream"},
            ],
        }
    )
    dep_map[root_ref].add(floris_ref)

    # Bundled asset groups from docs/ASSET_PROVENANCE.json
    akd_ref = f"data:nepali-compiled-akd1-lexicon@{ne_prov['dictionary_version']}"
    for grp in asset_prov.get("bundled_asset_groups", []):
        if edition not in grp.get("editions", list(ANDROID_EDITIONS)):
            continue
        # A group that only some build types package (the reference answers of the parity self-test:
        # debug builds) is part of the SBOM of those build types only.
        if "build_types" in grp and build_type not in grp["build_types"]:
            continue
        gid = grp["id"]
        if gid == "akshar-project-license-and-notice":
            continue
        bom_ref = akd_ref if gid == "nepali-compiled-akd1-lexicon" else f"data:{gid}@{version}"
        lic_list = make_license_list(grp.get("license_spdx"), fallback_name=grp.get("license_name"))
        props_list = [
            {"name": "akshar:asset_category", "value": "bundled-asset"},
            {"name": "akshar:license_status", "value": grp.get("license_status", "verified-open")},
            {"name": "akshar:aboutlibraries_id", "value": grp.get("aboutlibraries_id", "")},
            {"name": "akshar:asset_globs", "value": ",".join(grp.get("asset_globs", []))},
        ]
        model_record = grp.get("model_record")
        comp_version = (
            str(model_record["version"])
            if isinstance(model_record, dict) and model_record.get("schema") == "akshar-language-model-pack-record-v1"
            else (
                ne_prov["dictionary_version"] if "nepali" in gid else (
                    en_prov["dictionary_version"] if "scowl" in gid else (
                        emoji_prov["dataset_version"] if "emoji-annotations" in gid else version
                    )
                )
            )
        )
        comp = {
            "type": "data",
            "bom-ref": bom_ref,
            "name": grp["name"],
            "version": comp_version,
            "scope": "required",
            "description": grp.get("copyright", ""),
            "licenses": lic_list,
            "externalReferences": [{"type": "website", "url": grp["source_url"]}] if grp.get("source_url") else [],
            "properties": props_list,
        }
        if isinstance(model_record, dict) and model_record.get("schema") == "akshar-language-model-pack-record-v1":
            # Bundled Nepali word language model pack (tools/provenance/language_model.py).
            model_entry = next(f for f in model_record["files"] if f["role"] == "model")
            lic_entry = next(f for f in model_record["files"] if f["role"] == "licence-notice")
            apk_assets = apk_info["asset_hashes"] if apk_info is not None else {}
            model_rel = f"{model_record['asset_path_in_package'][len('assets/'):]}/{model_entry['name']}"
            comp["hashes"] = [{"alg": "SHA-256", "content": apk_assets.get(model_rel, model_entry["sha256"])}]
            comp["copyright"] = model_record["attribution"]
            comp["externalReferences"] = [
                {"type": "documentation", "url": grp["source_url"]},
                {"type": "license", "url": model_record["licence"]["url"]},
            ]
            props_list.extend([
                {"name": "akshar:attribution", "value": model_record["attribution"]},
                {"name": "akshar:changes", "value": model_record["changes"]},
                {"name": "akshar:editions", "value": ",".join(grp.get("editions", []))},
                {"name": "akshar:distribution_class", "value": str(grp.get("distribution_class", "pack"))},
                {"name": "akshar:pack_id", "value": str(model_record["pack_id"])},
                {"name": "akshar:lm:vocab_size", "value": str(model_record["model_stats"]["vocab_size"])},
                {"name": "akshar:lm:order", "value": str(model_record["model_stats"]["order"])},
                {"name": "akshar:lm:sources", "value": ",".join(s["id"] for s in model_record["sources"])},
                {"name": "akshar:licence:notice_sha256", "value": lic_entry["sha256"]},
            ])
            comp["components"] = [
                {
                    "type": "file",
                    "bom-ref": f"file:{gid}/{entry['name']}@{comp_version}",
                    "name": entry["name"],
                    "hashes": [{"alg": "SHA-256", "content": entry["sha256"]}],
                    "licenses": lic_list,
                    "properties": [
                        {"name": "akshar:role", "value": entry["role"]},
                        {"name": "akshar:changes", "value": entry["changes"]},
                    ],
                }
                for entry in model_record["files"]
            ]
        elif isinstance(model_record, dict) and model_record.get("schema") == "akshar-translit-model-record-v1":
            # The transliteration model (tools/provenance/translit_model.py): the same idea, its own record.
            comp["copyright"] = model_record["copyright_notice"]
            comp["externalReferences"] = [
                {"type": "vcs", "url": model_record["code_repository"]},
                {"type": "distribution", "url": model_record["model_repository"]},
                {"type": "license", "url": model_record["licence"]["url"]},
            ]
            props_list.extend([
                {"name": "akshar:attribution", "value": model_record["attribution"]},
                {"name": "akshar:changes", "value": model_record["changes"]},
                {"name": "akshar:editions", "value": ",".join(grp.get("editions", []))},
                {"name": "akshar:upstream:model_revision", "value": model_record["model_repository_revision"]},
                {"name": "akshar:upstream:model_revision_date_utc", "value": model_record["model_repository_revision_date_utc"]},
                {"name": "akshar:training_data_verified", "value": "true" if model_record["training_data"]["verified"] else "false"},
                {"name": "akshar:licence:notice_sha256", "value": next(f["sha256"] for f in model_record["files"] if f["role"] == "licence-notice")},
            ])
            comp["components"] = [
                {
                    "type": "file",
                    "bom-ref": f"file:{gid}/{entry['name']}@{version}",
                    "name": entry["name"],
                    "hashes": [{"alg": "SHA-256", "content": entry["sha256"]}],
                    "licenses": lic_list,
                    "properties": [
                        {"name": "akshar:role", "value": entry["role"]},
                        {"name": "akshar:changes", "value": entry["changes"]},
                    ],
                }
                for entry in model_record["files"]
            ]
        elif isinstance(model_record, dict):
            # A bundled model with a record of its own: the credit, the upstream revision and the
            # evidence of its licence travel with the component (tools/provenance/voice_model.py).
            comp["copyright"] = model_record["copyright_notice"]
            comp["externalReferences"] = [
                {"type": "vcs", "url": model_record["code_repository"]},
                {"type": "distribution", "url": model_record["model_repository"]},
                {"type": "license", "url": model_record["licence"]["url"]},
            ]
            props_list.extend([
                {"name": "akshar:attribution", "value": model_record["attribution"]},
                {"name": "akshar:changes", "value": model_record["changes"]},
                {"name": "akshar:upstream:bundled_from_commit", "value": model_record["bundled_from"]["commit"]},
                {"name": "akshar:upstream:model_revision", "value": model_record["verified_against"]["model_repository_revision"]},
                {"name": "akshar:upstream:model_revision_date_utc", "value": model_record["verified_against"]["model_repository_revision_date_utc"]},
                {"name": "akshar:licence:relicensing_commit", "value": model_record["relicensing"]["code_repository_commit"]},
                {"name": "akshar:licence:relicensing_date_utc", "value": model_record["relicensing"]["code_repository_commit_date_utc"]},
                {"name": "akshar:licence:notice_sha256", "value": next(f["sha256"] for f in model_record["files"] if f["role"] == "licence-notice")},
            ])
            comp["components"] = [
                {
                    "type": "file",
                    "bom-ref": f"file:{gid}/{entry['name']}@{version}",
                    "name": entry["name"],
                    "hashes": [{"alg": "SHA-256", "content": entry["sha256"]}],
                    "licenses": lic_list,
                    "properties": [
                        {"name": "akshar:role", "value": entry["role"]},
                        {"name": "akshar:changes", "value": entry["changes"]},
                    ],
                }
                for entry in model_record["files"]
            ]
        # Attach cryptographic SHA-256 directly from built APK bytes when available (else PROVENANCE.json)
        apk_assets = apk_info["asset_hashes"] if apk_info is not None else {}
        if gid == "nepali-hunspell-mpp-base":
            comp["hashes"] = [{"alg": "SHA-256", "content": apk_assets.get("ime/dict/ne_NP/akshar_ne_v1.tsv", ne_prov["outputs"]["akshar_ne_v1.tsv"]["sha256"])}]
            if isinstance(ne_prov.get("lexicon_manifest"), dict):
                # The text form holds the same entries as the binary: the same parts, the same licences.
                comp["licenses"] = make_license_list(ne_prov["lexicon_manifest"]["licence"]["spdx_expression_of_the_parts"])
                props_list.append({"name": "akshar:lexicon:entries", "value": str(ne_prov["lexicon_manifest"]["entries"]["total"])})
        elif gid == "nepali-compiled-akd1-lexicon":
            comp["hashes"] = [{"alg": "SHA-256", "content": apk_assets.get("ime/dict/ne_NP/akshar_ne_v1.akd", ne_prov["outputs"]["akshar_ne_v1.akd"]["sha256"])}]
            props_list.append({"name": "akshar:akd1_word_count", "value": str(ne_prov["outputs"]["akshar_ne_v1.akd"]["entries"])})
            props_list.append({"name": "akshar:akd1_payload_crc32", "value": str(ne_prov["outputs"]["akshar_ne_v1.akd"]["payload_crc32"])})
        elif gid == "scowl-en-us-dictionary":
            comp["hashes"] = [{"alg": "SHA-256", "content": apk_assets.get("ime/dict/en_US/akshar_en_v1.tsv", en_prov["outputs"]["akshar_en_v1.tsv"]["sha256"])}]
        elif gid == "akshar-mixed-case-names":
            comp["hashes"] = [{"alg": "SHA-256", "content": apk_assets.get("ime/dict/names/akshar_names_v1.txt", names_prov["outputs"]["akshar_names_v1.txt"]["sha256"])}]
        elif gid == "unicode-cldr-nepali-emoji-annotations":
            comp["hashes"] = [{"alg": "SHA-256", "content": apk_assets.get("ime/emoji/akshar_emoji_ne.tsv", emoji_prov["outputs"]["akshar_emoji_ne.tsv"]["sha256"])}]

        components.append(comp)
        dep_map[root_ref].add(bom_ref)
        dep_map.setdefault(bom_ref, set())

        # Expand the packs and sources inside the Nepali lexicon. They come from the record of the build
        # (lexicon_manifest); the list in ASSET_PROVENANCE.json is only read when a record has no manifest.
        sub_datasets = grp.get("component_datasets", [])
        if gid == "nepali-compiled-akd1-lexicon":
            from_manifest = lexicon_inputs_from_manifest(ne_prov)
            if from_manifest is not None:
                sub_datasets = from_manifest
                manifest = ne_prov["lexicon_manifest"]
                comp["licenses"] = make_license_list(manifest["licence"]["spdx_expression_of_the_parts"])
                comp["description"] = str(manifest["licence"]["meaning_of_the_expression"])
                props_list.append({"name": "akshar:lexicon:configuration", "value": str(manifest.get("configuration", ""))})
                props_list.append({"name": "akshar:lexicon:packs_in_file", "value": ",".join(manifest.get("packs_in_this_build", []))})
                props_list.append({
                    "name": "akshar:lexicon:packs_read_for_marks_only",
                    "value": ",".join(manifest.get("packs_read_for_marks_only", [])),
                })
                props_list.append({
                    "name": "akshar:lexicon:share_alike_packs_in_file",
                    "value": ",".join(manifest["licence"].get("share_alike_packs_in_the_file", [])),
                })
        for sub in sub_datasets:
            sub_id = sub["id"]
            sub_ref = f"data:{sub_id}@{ne_prov['dictionary_version']}"
            sub_props = [
                {"name": "akshar:asset_category", "value": sub.get("category", "compiled-lexicon-input")},
                {"name": "akshar:provenance:status", "value": sub["license_status"]},
                {"name": "akshar:aboutlibraries_id", "value": sub.get("aboutlibraries_id", "")},
            ]
            sub_props.extend({"name": key, "value": value} for key, value in sub.get("properties", {}).items())
            sub_hashes: List[Dict[str, str]] = []
            if sub.get("hash"):
                sub_hashes.append({"alg": "SHA-256", "content": sub["hash"]})
            elif "hash" in sub:
                pass
            elif sub_id == "leipzig-nep-news-2020-100k":
                leipzig_files = ne_prov["extended_akd_sources"]["independent_corpus_calibration"]["files"]
                sub_hashes.append({"alg": "SHA-256", "content": leipzig_files["leipzig_freq"]["sha256"]})
                sub_props.append({"name": "akshar:provenance:contents", "value": "aggregate-word-frequencies-and-bigrams-only"})
            elif sub.get("count_table_corpus_id"):
                # A corpus that enters the lexicon only as aggregate counts: pin the committed count table.
                used = ne_prov["corpora_used_for_weights_tiers_and_pairs"][sub["count_table_corpus_id"]]
                sub_hashes.append({"alg": "SHA-256", "content": used["unigram_table_sha256"]})
                sub_props.append({"name": "akshar:provenance:contents", "value": "aggregate-word-and-word-pair-counts-only"})
                sub_props.append({"name": "akshar:provenance:attribution", "value": str(used.get("attribution", ""))})
            elif sub_id == "nepali-hunspell-mpp-component":
                sub_hashes.append({"alg": "SHA-256", "content": ne_prov["outputs"]["akshar_ne_v1.tsv"]["sha256"]})

            sub_comp: Dict[str, Any] = {
                "type": "data",
                "bom-ref": sub_ref,
                "name": sub["name"],
                "version": ne_prov["dictionary_version"],
                "scope": "required",
                "licenses": make_license_list(sub.get("license_spdx"), fallback_name=sub.get("license_name")),
                "externalReferences": [{"type": "website", "url": sub["source_url"]}] if sub.get("source_url") else [],
                "properties": sub_props,
            }
            if sub_hashes:
                sub_comp["hashes"] = sub_hashes
            components.append(sub_comp)
            dep_map[bom_ref].add(sub_ref)
            dep_map.setdefault(sub_ref, set())

    # Non-asset icon/code attributions (AOSP, Google Material Icons, Pictogrammers)
    for attr in asset_prov.get("non_asset_bundled_attributions", []):
        if edition not in attr.get("editions", list(ANDROID_EDITIONS)):
            continue
        aref = f"asset:{attr['id']}@{version}"
        components.append(
            {
                "type": "library",
                "bom-ref": aref,
                "name": attr["name"],
                "version": version,
                "scope": "required",
                "description": attr.get("copyright", ""),
                "licenses": make_license_list(attr.get("license_spdx")),
                "externalReferences": [{"type": "website", "url": attr["source_url"]}] if attr.get("source_url") else [],
                "properties": [
                    {"name": "akshar:asset_category", "value": "icon-or-code-attribution"},
                    {"name": "akshar:aboutlibraries_id", "value": attr.get("aboutlibraries_id", "")},
                ],
            }
        )
        dep_map[root_ref].add(aref)
        dep_map.setdefault(aref, set())

    deps = [{"ref": ref, "dependsOn": sorted(targets)} for ref, targets in sorted(dep_map.items())]
    return finalize_bom(
        {
            "metadata": {
                "timestamp": timestamp,
                "tools": {
                    "components": [
                        {
                            "type": "application",
                            "name": TOOL_NAME,
                            "version": TOOL_VERSION,
                            "author": "The Akshar Contributors",
                        }
                    ]
                },
                "component": root_comp,
                "licenses": [{"license": {"id": "Apache-2.0"}}],
            },
            "components": components,
            "dependencies": deps,
        }
    )


def main(argv: Optional[Sequence[str]] = None) -> int:
    parser = argparse.ArgumentParser(description="Generate reproducible CycloneDX 1.5 SBOMs for Akshar.")
    parser.add_argument("--repo-root", type=Path, default=Path("."), help="Path to repository root")
    parser.add_argument("--version", default=None, help="Release/version label (defaults to gradle.properties projectVersionName)")
    parser.add_argument("--timestamp", default=None, help="Override deterministic UTC ISO-8601 timestamp")

    sub = parser.add_subparsers(dest="command", required=True)

    p_android = sub.add_parser("android", help="Generate Android variant CycloneDX 1.5 SBOM")
    p_android.add_argument("--edition", choices=ANDROID_EDITIONS, required=True)
    p_android.add_argument("--build-type", choices=("debug", "release"), default="debug")
    p_android.add_argument("--gradle-graph", type=Path, default=None)
    p_android.add_argument("--aboutlibraries-json", type=Path, default=None)
    p_android.add_argument("--merged-manifest", type=Path, default=None)
    p_android.add_argument("--aapt2-permissions", type=Path, default=None)
    p_android.add_argument("--apk", type=Path, default=None)
    p_android.add_argument("--output", type=Path, required=True)

    p_rust = sub.add_parser("rust", help="Generate Rust Cargo CycloneDX 1.5 SBOM")
    p_rust.add_argument("--output", type=Path, required=True)

    p_web = sub.add_parser("website", help="Generate Website npm CycloneDX 1.5 SBOM")
    p_web.add_argument("--output", type=Path, required=True)

    p_all = sub.add_parser("all", help="Generate Offline, Full, Rust, and Website SBOMs plus checksums")
    p_all.add_argument("--build-type", choices=("debug", "release"), default="debug")
    p_all.add_argument("--tag", default=None, help="Artifact filename tag (defaults to v<version>)")
    p_all.add_argument("--offline-gradle-graph", type=Path, default=None)
    p_all.add_argument("--full-gradle-graph", type=Path, default=None)
    p_all.add_argument("--voice-gradle-graph", type=Path, default=None)
    p_all.add_argument("--offline-manifest", type=Path, default=None)
    p_all.add_argument("--full-manifest", type=Path, default=None)
    p_all.add_argument("--voice-manifest", type=Path, default=None)
    p_all.add_argument("--offline-aapt2-permissions", type=Path, default=None)
    p_all.add_argument("--full-aapt2-permissions", type=Path, default=None)
    p_all.add_argument("--voice-aapt2-permissions", type=Path, default=None)
    p_all.add_argument("--offline-apk", type=Path, default=None)
    p_all.add_argument("--full-apk", type=Path, default=None)
    p_all.add_argument("--voice-apk", type=Path, default=None)
    p_all.add_argument("--output-dir", type=Path, required=True)

    args = parser.parse_args(argv)
    repo_root = args.repo_root.resolve()
    props = parse_gradle_properties(repo_root)
    version = args.version or props.get("projectVersionName", "0.4.0-alpha.1")
    timestamp = resolve_deterministic_timestamp(repo_root, args.timestamp)

    if args.command == "android":
        bom = generate_android_sbom(
            repo_root=repo_root,
            edition=args.edition,
            build_type=args.build_type,
            version=version,
            timestamp=timestamp,
            gradle_graph_path=args.gradle_graph,
            aboutlibraries_path=args.aboutlibraries_json,
            merged_manifest_path=args.merged_manifest,
            aapt2_permissions_path=args.aapt2_permissions,
            apk_path=args.apk,
        )
        digest = write_json(args.output, bom)
        print(f"[SBOM OK] {args.output} ({len(bom['components'])} components, sha256={digest[:16]}...)")
        return 0

    if args.command == "rust":
        bom = generate_rust_sbom(repo_root=repo_root, version=version, timestamp=timestamp)
        digest = write_json(args.output, bom)
        print(f"[SBOM OK] {args.output} ({len(bom['components'])} components, sha256={digest[:16]}...)")
        return 0

    if args.command == "website":
        bom = generate_website_sbom(repo_root=repo_root, version=version, timestamp=timestamp)
        digest = write_json(args.output, bom)
        print(f"[SBOM OK] {args.output} ({len(bom['components'])} components, sha256={digest[:16]}...)")
        return 0

    if args.command == "all":
        tag = args.tag or (version if version.startswith("v") else f"v{version}")
        out_dir: Path = args.output_dir
        out_dir.mkdir(parents=True, exist_ok=True)

        targets = [
            (
                out_dir / f"akshar-{tag}-offline-{args.build_type}.cdx.json",
                generate_android_sbom(
                    repo_root=repo_root,
                    edition="offline",
                    build_type=args.build_type,
                    version=version,
                    timestamp=timestamp,
                    gradle_graph_path=args.offline_gradle_graph,
                    merged_manifest_path=args.offline_manifest,
                    aapt2_permissions_path=args.offline_aapt2_permissions,
                    apk_path=args.offline_apk,
                ),
            ),
            (
                out_dir / f"akshar-{tag}-voice-{args.build_type}.cdx.json",
                generate_android_sbom(
                    repo_root=repo_root,
                    edition="voice",
                    build_type=args.build_type,
                    version=version,
                    timestamp=timestamp,
                    gradle_graph_path=args.voice_gradle_graph,
                    merged_manifest_path=args.voice_manifest,
                    aapt2_permissions_path=args.voice_aapt2_permissions,
                    apk_path=args.voice_apk,
                ),
            ),
            (
                out_dir / f"akshar-{tag}-full-{args.build_type}.cdx.json",
                generate_android_sbom(
                    repo_root=repo_root,
                    edition="full",
                    build_type=args.build_type,
                    version=version,
                    timestamp=timestamp,
                    gradle_graph_path=args.full_gradle_graph,
                    merged_manifest_path=args.full_manifest,
                    aapt2_permissions_path=args.full_aapt2_permissions,
                    apk_path=args.full_apk,
                ),
            ),
            (
                out_dir / f"akshar-{tag}-rust.cdx.json",
                generate_rust_sbom(repo_root=repo_root, version=version, timestamp=timestamp),
            ),
            (
                out_dir / f"akshar-{tag}-website.cdx.json",
                generate_website_sbom(repo_root=repo_root, version=version, timestamp=timestamp),
            ),
        ]

        checksum_lines: List[str] = []
        for out_path, bom in targets:
            digest = write_json(out_path, bom)
            checksum_lines.append(f"{digest}  {out_path.name}")
            print(f"[SBOM OK] {out_path.name} ({len(bom['components'])} components, sha256={digest[:16]}...)")

        checksum_lines.sort(key=lambda line: line.split("  ", 1)[1])
        (out_dir / "SBOM_SHA256SUMS.txt").write_text("\n".join(checksum_lines) + "\n", encoding="utf-8")
        return 0

    return 2


if __name__ == "__main__":
    raise SystemExit(main())
