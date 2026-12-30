#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Automated CycloneDX 1.5 SBOM, provenance, notice, and APK compliance validator.

Validates:
  1. CycloneDX 1.5 JSON structure, purls, hashes, SPDX licenses, and dependency
     graph referential integrity for every supplied SBOM.
  2. Strict Offline vs Full SBOM variant differentiation and zero INTERNET /
     RECORD_AUDIO guarantees in Strict Offline Edition.
  3. Accurate non-misleading representation of owner-authorized headword-only
     vocabulary (unknown data license, zero definitions, never mislabeled MIT).
  4. 100% coverage of app/src/main/assets/ against docs/ASSET_PROVENANCE.json
     with zero forbidden files (han.sqlite3, unattributed fonts/stickers, etc.).
  5. AboutLibraries config completeness (zero stale entries like icu4c, zero
     broken license refs) and root LICENSE / NOTICE / THIRD_PARTY_NOTICES.md sync.
  6. Optional built Offline & Full APK packaging inspection (verifying in-app
     aboutlibraries.json, license/notice assets, LGPL/SCOWL notices, and zero
     forbidden files inside the shipped ZIP archive).
"""

from __future__ import annotations

import argparse
import fnmatch
import hashlib
import json
import re
import sys
import zipfile
from pathlib import Path
from typing import Any, Dict, List, Optional, Sequence, Set, Tuple

UUID_URN_RE = re.compile(
    r"^urn:uuid:[0-9a-f]{8}-[0-9a-f]{4}-[1-5][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$"
)
ISO8601_RE = re.compile(r"^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(?:\.\d+)?(?:Z|[+-]\d{2}:\d{2})$")
PURL_RE = re.compile(r"^pkg:[a-z0-9.+-]+/.+@.+$")
HEX_RE = re.compile(r"^[0-9a-f]+$")

VALID_COMPONENT_TYPES: Set[str] = {
    "application",
    "framework",
    "library",
    "container",
    "platform",
    "device",
    "device-driver",
    "firmware",
    "file",
    "machine-learning-model",
    "data",
}

HASH_HEX_LENGTHS: Dict[str, int] = {
    "SHA-256": 64,
    "SHA-384": 96,
    "SHA-512": 128,
}

# Components of the word lists quarantined on 2026-12-24 (see docs/DATA_SOURCES.md).
QUARANTINED_COMPONENT_PREFIXES: Tuple[str, ...] = (
    "data:nepali-extended-headwords@",
    "data:nepali-extended-definition-words@",
)

FORBIDDEN_LICENSE_IDS: Set[str] = {
    "GPL-2.0",
    "GPL-2.0-only",
    "GPL-2.0-or-later",
    "GPL-3.0",
    "GPL-3.0-only",
    "GPL-3.0-or-later",
    "AGPL-3.0",
    "AGPL-3.0-only",
    "AGPL-3.0-or-later",
    "SSPL-1.0",
    "CC-BY-NC-4.0",
    "CC-BY-NC-SA-4.0",
    "CC-BY-ND-4.0",
}

STANDARD_ABOUTLIBRARIES_LICENSES: Set[str] = {
    "Apache-2.0",
    "MIT",
    "BSD-2-Clause",
    "BSD-3-Clause",
    "ISC",
    "EPL-2.0",
    "MPL-2.0",
    "Unlicense",
}


def sha256_bytes(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def sha256_file(path: Path) -> str:
    return sha256_bytes(path.read_bytes())


def props_to_dict(component: Dict[str, Any]) -> Dict[str, str]:
    out: Dict[str, str] = {}
    for prop in component.get("properties", []):
        if isinstance(prop, dict) and "name" in prop and "value" in prop:
            out[str(prop["name"])] = str(prop["value"])
    return out


def validate_license_entries(licenses: Any, context: str, errors: List[str]) -> None:
    if not isinstance(licenses, list) or not licenses:
        errors.append(f"{context}: missing or empty licenses array")
        return
    for idx, entry in enumerate(licenses):
        if not isinstance(entry, dict):
            errors.append(f"{context}.licenses[{idx}]: must be an object")
            continue
        has_lic = "license" in entry
        has_expr = "expression" in entry
        if has_lic == has_expr:
            errors.append(f"{context}.licenses[{idx}]: must declare exactly one of 'license' or 'expression'")
            continue
        if has_lic:
            lic = entry["license"]
            if not isinstance(lic, dict):
                errors.append(f"{context}.licenses[{idx}].license: must be an object")
                continue
            has_id = bool(lic.get("id"))
            has_name = bool(lic.get("name"))
            if has_id == has_name:
                errors.append(f"{context}.licenses[{idx}].license: must declare exactly one of 'id' or 'name'")
            if has_id and lic["id"] in FORBIDDEN_LICENSE_IDS:
                errors.append(f"{context}: forbidden license ID {lic['id']!r}")
        if has_expr:
            expr = str(entry["expression"]).strip()
            if not expr:
                errors.append(f"{context}.licenses[{idx}].expression: empty SPDX expression")
            for forbidden in FORBIDDEN_LICENSE_IDS:
                if re.search(rf"\b{re.escape(forbidden)}\b", expr):
                    errors.append(f"{context}: forbidden license {forbidden!r} in expression {expr!r}")


def validate_cyclonedx_sbom(sbom_path: Path) -> Tuple[Optional[Dict[str, Any]], List[str]]:
    errors: List[str] = []
    if not sbom_path.is_file():
        return None, [f"SBOM file not found: {sbom_path}"]
    try:
        bom = json.loads(sbom_path.read_text(encoding="utf-8"))
    except Exception as exc:
        return None, [f"{sbom_path.name}: invalid JSON ({exc})"]

    label = sbom_path.name
    if bom.get("bomFormat") != "CycloneDX":
        errors.append(f"{label}: bomFormat must be 'CycloneDX'")
    if bom.get("specVersion") != "1.5":
        errors.append(f"{label}: specVersion must be '1.5'")
    serial = str(bom.get("serialNumber", ""))
    if not UUID_URN_RE.match(serial):
        errors.append(f"{label}: invalid RFC-4122 serialNumber {serial!r}")
    if not isinstance(bom.get("version"), int) or bom["version"] < 1:
        errors.append(f"{label}: version must be integer >= 1")

    meta = bom.get("metadata")
    if not isinstance(meta, dict):
        errors.append(f"{label}: missing metadata object")
        return bom, errors

    ts = str(meta.get("timestamp", ""))
    if not ISO8601_RE.match(ts):
        errors.append(f"{label}: invalid metadata.timestamp {ts!r}")
    root_comp = meta.get("component")
    if not isinstance(root_comp, dict) or not root_comp.get("bom-ref") or not root_comp.get("name"):
        errors.append(f"{label}: metadata.component must have bom-ref and name")
        return bom, errors

    all_refs: Set[str] = {root_comp["bom-ref"]}
    validate_license_entries(root_comp.get("licenses"), f"{label}:metadata.component", errors)

    components = bom.get("components")
    if not isinstance(components, list) or not components:
        errors.append(f"{label}: components must be a non-empty list")
        return bom, errors

    for idx, comp in enumerate(components):
        ctx = f"{label}:components[{idx}]"
        if not isinstance(comp, dict):
            errors.append(f"{ctx}: must be object")
            continue
        bref = comp.get("bom-ref")
        if not bref:
            errors.append(f"{ctx}: missing bom-ref")
        elif bref in all_refs:
            errors.append(f"{ctx}: duplicate bom-ref {bref!r}")
        else:
            all_refs.add(bref)

        ctype = comp.get("type")
        if ctype not in VALID_COMPONENT_TYPES:
            errors.append(f"{ctx} ({bref}): invalid component type {ctype!r}")
        if not comp.get("name"):
            errors.append(f"{ctx} ({bref}): missing name")
        if not comp.get("version"):
            errors.append(f"{ctx} ({bref}): missing version")

        purl = comp.get("purl")
        if purl is not None and not PURL_RE.match(str(purl)):
            errors.append(f"{ctx} ({bref}): invalid purl {purl!r}")

        for hidx, h in enumerate(comp.get("hashes", [])):
            alg = h.get("alg")
            content = str(h.get("content", ""))
            expected_len = HASH_HEX_LENGTHS.get(alg)
            if not expected_len or len(content) != expected_len or not HEX_RE.match(content):
                errors.append(f"{ctx} ({bref}).hashes[{hidx}]: invalid hash {alg}:{content[:16]}")

        validate_license_entries(comp.get("licenses"), f"{ctx}({bref})", errors)

    deps = bom.get("dependencies")
    if not isinstance(deps, list) or not deps:
        errors.append(f"{label}: dependencies must be a non-empty list")
    else:
        seen_dep_refs: Set[str] = set()
        for didx, dep in enumerate(deps):
            ref = dep.get("ref")
            if ref not in all_refs:
                errors.append(f"{label}:dependencies[{didx}]: unknown ref {ref!r}")
            if ref in seen_dep_refs:
                errors.append(f"{label}:dependencies[{didx}]: duplicate ref {ref!r}")
            seen_dep_refs.add(ref)
            for tgt in dep.get("dependsOn", []):
                if tgt not in all_refs:
                    errors.append(f"{label}:dependencies[{didx}]: dangling dependsOn {tgt!r} from {ref!r}")

    return bom, errors


def validate_android_sbom_pair(
    offline_bom: Dict[str, Any],
    full_bom: Dict[str, Any],
    require_gradle_graph: bool = False,
    voice_bom: Optional[Dict[str, Any]] = None,
) -> List[str]:
    errors: List[str] = []

    boms = [("offline", offline_bom), ("full", full_bom)]
    if voice_bom is not None:
        boms.insert(1, ("voice", voice_bom))
    for expected_edition, bom in boms:
        root = bom["metadata"]["component"]
        rprops = props_to_dict(root)
        if rprops.get("akshar:edition") != expected_edition:
            errors.append(f"Android {expected_edition} SBOM: akshar:edition={rprops.get('akshar:edition')!r}")
        if require_gradle_graph and rprops.get("akshar:dependency_source") != "gradle-resolved-runtime-classpath":
            errors.append(f"Android {expected_edition} SBOM: expected Gradle resolved runtime classpath, got {rprops.get('akshar:dependency_source')!r}")

        perms = {p for p in rprops.get("akshar:manifest_permissions", "").split(",") if p}
        if expected_edition == "offline":
            if "android.permission.INTERNET" in perms:
                errors.append("Offline SBOM declares forbidden android.permission.INTERNET")
            if "android.permission.RECORD_AUDIO" in perms:
                errors.append("Offline SBOM declares forbidden android.permission.RECORD_AUDIO")
            if rprops.get("akshar:offline_zero_internet") != "true":
                errors.append("Offline SBOM akshar:offline_zero_internet must be 'true'")
            if rprops.get("akshar:offline_zero_record_audio") != "true":
                errors.append("Offline SBOM akshar:offline_zero_record_audio must be 'true'")
        elif expected_edition == "voice":
            # Offline Complete: the microphone is allowed, the network never is.
            if "android.permission.INTERNET" in perms:
                errors.append("Offline Complete SBOM declares forbidden android.permission.INTERNET")
            if rprops.get("akshar:offline_zero_internet") != "true":
                errors.append("Offline Complete SBOM akshar:offline_zero_internet must be 'true'")
            if "android.permission.RECORD_AUDIO" not in perms:
                errors.append("Offline Complete SBOM must reflect android.permission.RECORD_AUDIO")
            if rprops.get("akshar:voice_typing_included") != "true":
                errors.append("Offline Complete SBOM akshar:voice_typing_included must be 'true'")
        else:
            if "android.permission.RECORD_AUDIO" not in perms:
                errors.append("Full SBOM must reflect android.permission.RECORD_AUDIO")
            if rprops.get("akshar:voice_typing_included") != "true":
                errors.append("Full SBOM akshar:voice_typing_included must be 'true'")

        comps_by_ref = {c["bom-ref"]: c for c in bom["components"]}

        # Ensure key non-Maven shipped components are present
        required_prefixes = (
            "asset:florisboard-upstream@",
            "data:nepali-hunspell-mpp-base@",
            "data:nepali-compiled-akd1-lexicon@",
            "data:leipzig-nep-news-2020-100k@",
            "data:scowl-en-us-dictionary@",
            "data:akshar-mixed-case-names@",
            "data:unicode-cldr-emoji-data@",
            "data:unicode-cldr-nepali-emoji-annotations@",
            "rust:jni@",
        )
        for pref in required_prefixes:
            if not any(ref.startswith(pref) for ref in comps_by_ref):
                errors.append(f"Android {expected_edition} SBOM missing component starting with {pref!r}")

        # Verify Windows-only Rust crates are NOT claimed as linked into Android ELF binaries
        for ref, comp in comps_by_ref.items():
            if ref.startswith("rust:windows") or ref.startswith("rust:winapi-util"):
                errors.append(f"Android {expected_edition} SBOM should not include Windows-only Rust crate {ref}")

        # The quarantined dictionary lists (no licence found for the data; owner decision of
        # 2026-12-24) must not come back as a component, under any licence label.
        for ref in comps_by_ref:
            if ref.startswith(QUARANTINED_COMPONENT_PREFIXES):
                errors.append(f"Android {expected_edition} SBOM lists quarantined data component {ref}")

        # Every dataset compiled into the Nepali lexicon must carry a licence and an open status.
        for ref, comp in comps_by_ref.items():
            cprops = props_to_dict(comp)
            if cprops.get("akshar:asset_category") != "compiled-lexicon-input":
                continue
            if not comp.get("licenses"):
                errors.append(f"{ref}: lexicon input without a licence")
            if not str(cprops.get("akshar:provenance:status", "")).startswith("verified-open"):
                errors.append(f"{ref}: lexicon input must have a verified open licence status")

        # The lexicon names the packs its build read (from lexicon_manifest in PROVENANCE.json). Each of
        # them must be a component with its own licence and an open status, and no pack component may
        # stand in the SBOM that the lexicon does not name.
        pack_refs = {
            ref: comp for ref, comp in comps_by_ref.items()
            if props_to_dict(comp).get("akshar:asset_category") == "lexicon-pack"
        }
        for ref, comp in pack_refs.items():
            cprops = props_to_dict(comp)
            if not comp.get("licenses"):
                errors.append(f"{ref}: lexicon pack without a licence")
            if not str(cprops.get("akshar:provenance:status", "")).startswith("verified-open"):
                errors.append(f"{ref}: lexicon pack must have a verified open licence status")
        for ref, comp in comps_by_ref.items():
            if not ref.startswith("data:nepali-compiled-akd1-lexicon@"):
                continue
            cprops = props_to_dict(comp)
            if "akshar:lexicon:packs_in_file" not in cprops:
                continue
            named = {
                pack
                for key in ("akshar:lexicon:packs_in_file", "akshar:lexicon:packs_read_for_marks_only")
                for pack in cprops.get(key, "").split(",") if pack
            }
            listed = {props_to_dict(c).get("akshar:lexicon_pack:id", "") for c in pack_refs.values()}
            for pack in sorted(named - listed):
                errors.append(f"{ref}: lexicon pack '{pack}' is read by the build but is not a component")
            for pack in sorted(listed - named):
                errors.append(f"{ref}: lexicon pack '{pack}' is a component but the build did not read it")
            if not comp.get("licenses"):
                errors.append(f"{ref}: the Nepali lexicon must list the licences of its parts")

    serials = [bom["serialNumber"] for _, bom in boms]
    if len(set(serials)) != len(serials):
        errors.append("Android edition SBOMs must have distinct serialNumbers reflecting variant differences")

    return errors


def match_any_glob(rel_posix: str, globs: Sequence[str]) -> bool:
    for pattern in globs:
        if fnmatch.fnmatch(rel_posix, pattern):
            return True
        # Handle ** matching zero or more path segments cleanly
        if "**/" in pattern:
            alt = pattern.replace("**/", "")
            if fnmatch.fnmatch(rel_posix, alt):
                return True
        if pattern.endswith("/**"):
            prefix = pattern[:-3]
            if rel_posix == prefix or rel_posix.startswith(prefix + "/"):
                return True
    return False


def shrota_pinned_sha256(prov: Dict[str, Any]) -> Dict[str, str]:
    """SHA-256 of every Shrota file under assets/voice/shrota/, from docs/ASSET_PROVENANCE.json.

    The record is the only place that states them (``model_record.files`` of the model group and
    ``file_record`` of the word-boundary rules); ``tools/provenance/voice_model.py`` keeps every other
    statement in step with it.
    """
    pinned: Dict[str, str] = {}
    for grp in prov.get("bundled_asset_groups", []):
        record = grp.get("model_record") or {}
        # Other bundled models (the transliteration model) have records of their own and other folders.
        if record.get("schema", VOICE_MODEL_SCHEMA) == VOICE_MODEL_SCHEMA:
            for entry in record.get("files", []):
                pinned[entry["name"]] = entry["sha256"]
        if grp.get("id") == "shrota-boundary-rules" and isinstance(grp.get("file_record"), dict):
            pinned[grp["file_record"]["name"]] = grp["file_record"]["sha256"]
    return pinned


VOICE_MODEL_SCHEMA = "akshar-voice-model-record-v1"
TRANSLIT_MODEL_SCHEMA = "akshar-translit-model-record-v1"
TRANSLIT_APK_PREFIX = "assets/ime/translit/"
LANGUAGE_MODEL_SCHEMA = "akshar-language-model-pack-record-v1"
LANGUAGE_MODEL_APK_PREFIX = "assets/ime/lm/"


def language_model_records(prov: Dict[str, Any]) -> List[Dict[str, Any]]:
    """The records of the bundled Nepali word language model packs (``tools/provenance/language_model.py``)."""
    return [
        grp["model_record"]
        for grp in prov.get("bundled_asset_groups", [])
        if isinstance(grp.get("model_record"), dict) and grp["model_record"].get("schema") == LANGUAGE_MODEL_SCHEMA
    ]


def language_model_apk_entries(prov: Dict[str, Any]) -> Dict[str, str]:
    """APK entry -> SHA-256 of every recorded language model pack file (model, PACK.json, LICENSE)."""
    pinned: Dict[str, str] = {}
    for record in language_model_records(prov):
        for entry in record.get("files", []):
            pinned[f"{record['asset_path_in_package']}/{entry['name']}"] = entry["sha256"]
    return pinned


def validate_language_model_in_apk(edition: str, names: Set[str], read: Any, prov: Dict[str, Any]) -> List[str]:
    """Every build of every edition carries the recorded language model pack byte for byte, with
    its PACK.json and CC BY-SA 4.0 LICENSE file, and nothing unrecorded under assets/ime/lm/."""
    errors: List[str] = []
    pinned = language_model_apk_entries(prov)
    present = sorted(n for n in names if n.startswith(LANGUAGE_MODEL_APK_PREFIX) and not n.endswith("/"))
    for extra in (n for n in present if n not in pinned):
        errors.append(f"{edition} APK contains a language model pack file without a record: {extra}")
    for entry, expected in sorted(pinned.items()):
        if entry not in names:
            errors.append(f"{edition} APK is missing bundled language model pack file: {entry}")
        elif sha256_bytes(read(entry)) != expected:
            errors.append(f"{edition} APK {entry} does not match the pinned SHA-256")
    return errors


def translit_model_records(prov: Dict[str, Any]) -> List[Dict[str, Any]]:
    """The records of the bundled transliteration models (``tools/provenance/translit_model.py`` keeps them)."""
    return [
        grp["model_record"]
        for grp in prov.get("bundled_asset_groups", [])
        if isinstance(grp.get("model_record"), dict) and grp["model_record"].get("schema") == TRANSLIT_MODEL_SCHEMA
    ]


def translit_apk_entries(prov: Dict[str, Any]) -> Dict[str, str]:
    """APK entry -> SHA-256 of every recorded transliteration model file (licence text included)."""
    pinned: Dict[str, str] = {}
    for record in translit_model_records(prov):
        for entry in record.get("files", []):
            pinned[f"{record['asset_path_in_package']}/{entry['name']}"] = entry["sha256"]
    return pinned


def validate_translit_model_in_apk(edition: str, names: Set[str], read: Any, prov: Dict[str, Any]) -> List[str]:
    """Every build of every edition carries the whole recorded transliteration model, byte for byte, with
    upstream's licence text, and nothing else in its folder."""
    errors: List[str] = []
    pinned = translit_apk_entries(prov)
    present = sorted(n for n in names if n.startswith(TRANSLIT_APK_PREFIX) and not n.endswith("/"))
    for extra in (n for n in present if n not in pinned):
        errors.append(f"{edition} APK contains a transliteration model file without a record: {extra}")
    for entry, expected in sorted(pinned.items()):
        if entry not in names:
            errors.append(f"{edition} APK carries the transliteration model without its recorded file: {entry}")
        elif sha256_bytes(read(entry)) != expected:
            errors.append(f"{edition} APK {entry} does not match the pinned upstream SHA-256")
    errors.extend(validate_translit_selftest_in_apk(edition, names, read, prov, pinned))
    return errors


INFERENCE_RUNTIME_LIBRARIES = ("libonnxruntime.so", "libonnxruntime4j_jni.so")
ARM_ABIS = ("arm64-v8a", "armeabi-v7a")


def validate_inference_runtime_in_apk(edition: str, so_files: List[str]) -> List[str]:
    """The transliteration model needs its runtime: every ARM ABI the package is built for holds both
    native libraries of ONNX Runtime. Other ABIs may lack them; the keyboard then uses its rule engine."""
    errors: List[str] = []
    abis = sorted({so.split("/")[1] for so in so_files if so.count("/") == 2})
    arm = [abi for abi in abis if abi in ARM_ABIS]
    if not arm:
        errors.append(f"{edition} APK holds no native libraries for an ARM ABI ({', '.join(ARM_ABIS)})")
    for abi in arm:
        for library in INFERENCE_RUNTIME_LIBRARIES:
            if f"lib/{abi}/{library}" not in so_files:
                errors.append(f"{edition} APK is missing the inference runtime library lib/{abi}/{library}")
    return errors


TRANSLIT_SELFTEST_GROUP = "transliteration-parity-selftest"
TRANSLIT_SELFTEST_APK_PREFIX = "assets/ime/translit-selftest/"


def validate_translit_selftest_in_apk(
    edition: str, names: Set[str], read: Any, prov: Dict[str, Any], model_entries: Dict[str, str]
) -> List[str]:
    """The reference answers of the parity self-test (debug builds) are in a package only as the
    recorded file, byte for byte, and only next to the complete recorded model."""
    errors: List[str] = []
    present = sorted(n for n in names if n.startswith(TRANSLIT_SELFTEST_APK_PREFIX) and not n.endswith("/"))
    if not present:
        return errors
    pinned: Dict[str, str] = {}
    for grp in prov.get("bundled_asset_groups", []):
        if grp.get("id") == TRANSLIT_SELFTEST_GROUP and isinstance(grp.get("file_record"), dict):
            for glob in grp.get("asset_globs", []):
                if glob.split("/")[-1] == grp["file_record"]["name"]:
                    pinned[f"assets/{glob}"] = grp["file_record"]["sha256"]
    for entry in present:
        if entry not in pinned:
            errors.append(f"{edition} APK contains a parity self-test file without a record: {entry}")
        elif sha256_bytes(read(entry)) != pinned[entry]:
            errors.append(f"{edition} APK {entry} does not match the SHA-256 of its record")
    if not (model_entries and all(n in names for n in model_entries)):
        errors.append(f"{edition} APK carries the parity self-test without the complete transliteration model")
    return errors


def validate_repo_assets_and_notices(repo_root: Path) -> List[str]:
    errors: List[str] = []

    # The Shrota files are credited as unchanged ("Changes: none", CC BY 4.0 and MIT), so every byte
    # is pinned to the record. Changing a file means changing the record and the credit with it.
    asset_prov_file = repo_root / "docs" / "ASSET_PROVENANCE.json"
    if not asset_prov_file.is_file():
        return ["Missing docs/ASSET_PROVENANCE.json"]
    shrota_pinned = shrota_pinned_sha256(json.loads(asset_prov_file.read_text(encoding="utf-8")))
    shrota_dir = repo_root / "app" / "src" / "shrota" / "assets" / "voice" / "shrota"
    if len(shrota_pinned) < 5:
        errors.append("docs/ASSET_PROVENANCE.json does not pin all five Shrota voice files")
    for fname, expected in shrota_pinned.items():
        fpath = shrota_dir / fname
        if not fpath.is_file():
            errors.append(f"Missing bundled Shrota voice asset: app/src/shrota/assets/voice/shrota/{fname}")
        elif sha256_file(fpath) != expected:
            errors.append(f"Bundled Shrota voice asset {fname} does not match the pinned upstream SHA-256")
    for extra in sorted(p.name for p in shrota_dir.glob("*") if p.is_file() and p.name not in shrota_pinned):
        errors.append(f"Shrota voice asset without a pinned SHA-256 in docs/ASSET_PROVENANCE.json: {extra}")

    # The transliteration model files are credited as unchanged (MIT, "Changes: none"): the same rule.
    for record in translit_model_records(json.loads(asset_prov_file.read_text(encoding="utf-8"))):
        model_dir = repo_root / record["asset_dir"]
        recorded = {entry["name"]: entry["sha256"] for entry in record.get("files", [])}
        if "licence-notice" not in {entry.get("role") for entry in record.get("files", [])}:
            errors.append(f"docs/ASSET_PROVENANCE.json does not pin the licence text of {record['display_name']}")
        for fname, expected in recorded.items():
            fpath = model_dir / fname
            if not fpath.is_file():
                errors.append(f"Missing bundled transliteration model file: {record['asset_dir']}/{fname}")
            elif sha256_file(fpath) != expected:
                errors.append(f"Bundled transliteration model file {fname} does not match the pinned upstream SHA-256")
        if model_dir.is_dir():
            for extra in sorted(p.name for p in model_dir.glob("*") if p.is_file() and p.name not in recorded):
                errors.append(
                    f"Transliteration model file without a pinned SHA-256 in docs/ASSET_PROVENANCE.json: {extra}"
                )

    # Separately licensed Nepali word language model pack (CC BY-SA 4.0): every file pinned by SHA-256.
    for record in language_model_records(json.loads(asset_prov_file.read_text(encoding="utf-8"))):
        lm_dir = repo_root / record["asset_dir"]
        recorded = {entry["name"]: entry["sha256"] for entry in record.get("files", [])}
        roles = {entry.get("role") for entry in record.get("files", [])}
        if not {"model", "manifest", "licence-notice"}.issubset(roles):
            errors.append(
                f"docs/ASSET_PROVENANCE.json must pin model, manifest and licence-notice for {record['display_name']}"
            )
        for fname, expected in recorded.items():
            fpath = lm_dir / fname
            if not fpath.is_file():
                errors.append(f"Missing bundled language model pack file: {record['asset_dir']}/{fname}")
            elif sha256_file(fpath) != expected:
                errors.append(f"Bundled language model pack file {fname} does not match the pinned SHA-256")
        if lm_dir.is_dir():
            for extra in sorted(p.name for p in lm_dir.glob("*") if p.is_file() and p.name not in recorded):
                errors.append(
                    f"Language model pack file without a pinned SHA-256 in docs/ASSET_PROVENANCE.json: {extra}"
                )

    # Edition permission guarantees, checked on the source manifests so a mistake fails before a build.
    main_manifest = repo_root / "app" / "src" / "main" / "AndroidManifest.xml"
    voice_manifest = repo_root / "app" / "src" / "voice" / "AndroidManifest.xml"
    if main_manifest.is_file():
        mtext = main_manifest.read_text(encoding="utf-8")
        for forbidden in ("android.permission.INTERNET", "android.permission.RECORD_AUDIO", "android.speech.RecognitionService"):
            if forbidden in mtext:
                errors.append(f"app/src/main/AndroidManifest.xml must not declare {forbidden}")
    if (repo_root / "app" / "src" / "offline" / "AndroidManifest.xml").is_file():
        errors.append("Strict Offline Edition must not have its own manifest (no extra permissions)")
    if not voice_manifest.is_file():
        errors.append("Missing app/src/voice/AndroidManifest.xml (Offline Complete Edition)")
    else:
        vtext = voice_manifest.read_text(encoding="utf-8")
        if "android.permission.RECORD_AUDIO" not in vtext:
            errors.append("Offline Complete manifest must declare android.permission.RECORD_AUDIO")
        if "android.permission.INTERNET" in vtext:
            errors.append("Offline Complete manifest must not declare android.permission.INTERNET")
        if "android.speech.RecognitionService" not in vtext:
            errors.append(
                "Offline Complete manifest must declare android.speech.RecognitionService visibility for on-device English speech"
            )

    prov_path = repo_root / "docs" / "ASSET_PROVENANCE.json"
    if not prov_path.is_file():
        return ["Missing docs/ASSET_PROVENANCE.json"]
    prov = json.loads(prov_path.read_text(encoding="utf-8"))

    # 1. Root LICENSE, NOTICE, THIRD_PARTY_NOTICES.md checks
    license_file = repo_root / "LICENSE"
    notice_file = repo_root / "NOTICE"
    tpn_file = repo_root / "THIRD_PARTY_NOTICES.md"
    for req in (license_file, notice_file, tpn_file):
        if not req.is_file():
            errors.append(f"Missing required compliance file: {req.name}")
    if license_file.is_file() and "Apache License" not in license_file.read_text(encoding="utf-8"):
        errors.append("LICENSE must retain Apache License 2.0 text")
    if notice_file.is_file():
        ntext = notice_file.read_text(encoding="utf-8")
        for token in ("FlorisBoard", "Android Open Source Project", "Unicode", "Madan Puraskar Pustakalaya", "Leipzig", "SCOWL"):
            if token not in ntext:
                errors.append(f"NOTICE missing required attribution for {token!r}")
    if tpn_file.is_file():
        ttext = tpn_file.read_text(encoding="utf-8")
        for token in ("FlorisBoard", "LGPL-2.1", "Leipzig", "CC-BY-4.0", "SCOWL", "Unicode-3.0", "jni"):
            if token not in ttext:
                errors.append(f"THIRD_PARTY_NOTICES.md missing required section/token {token!r}")

    # 2. Walk 100% of app/src/main/assets/
    assets_root = repo_root / "app" / "src" / "main" / "assets"
    forbidden_globs = prov.get("forbidden_asset_globs", [])
    all_declared_globs: List[str] = []
    for grp in prov.get("bundled_asset_groups", []):
        all_declared_globs.extend(grp.get("asset_globs", []))
        for asset_rel, root_rel in grp.get("sync_checks", {}).items():
            a_path = assets_root / asset_rel
            r_path = repo_root / root_rel
            if not a_path.is_file():
                errors.append(f"Missing synced asset: app/src/main/assets/{asset_rel}")
            elif not r_path.is_file():
                errors.append(f"Missing root file for sync check: {root_rel}")
            elif sha256_file(a_path) != sha256_file(r_path):
                errors.append(f"Out-of-sync notice/license: app/src/main/assets/{asset_rel} != {root_rel}")

    unattributed: List[str] = []
    for path in sorted(assets_root.rglob("*")):
        if not path.is_file():
            continue
        rel = path.relative_to(assets_root).as_posix()
        if match_any_glob(rel, forbidden_globs):
            errors.append(f"Forbidden asset detected in app/src/main/assets/: {rel}")
        if not match_any_glob(rel, all_declared_globs):
            unattributed.append(rel)
    if unattributed:
        errors.append(f"Unattributed asset(s) not covered by docs/ASSET_PROVENANCE.json: {unattributed[:10]}")

    # 3. Verify no font files exist under app/src/main/res/font
    res_font_dir = repo_root / "app" / "src" / "main" / "res" / "font"
    if res_font_dir.is_dir() and any(res_font_dir.rglob("*")):
        if not prov.get("fonts_audit", {}).get("bundled_in_apk", False):
            errors.append("Font files found under app/src/main/res/font/ but docs/ASSET_PROVENANCE.json reports bundled_in_apk=false")

    # 4. Verify AboutLibraries configs under app/src/main/config/
    lib_dir = repo_root / "app" / "src" / "main" / "config" / "libraries"
    lic_dir = repo_root / "app" / "src" / "main" / "config" / "licenses"
    custom_license_hashes: Set[str] = set()
    for lpath in sorted(lic_dir.glob("*.json")):
        try:
            ldata = json.loads(lpath.read_text(encoding="utf-8"))
        except Exception as exc:
            errors.append(f"Invalid AboutLibraries license JSON {lpath.name}: {exc}")
            continue
        lhash = ldata.get("hash")
        if not lhash or not ldata.get("name") or not ldata.get("content"):
            errors.append(f"AboutLibraries license {lpath.name} missing required hash/name/content")
        else:
            custom_license_hashes.add(lhash)

    found_lib_ids: Set[str] = set()
    for lpath in sorted(lib_dir.glob("*.json")):
        try:
            ldata = json.loads(lpath.read_text(encoding="utf-8"))
        except Exception as exc:
            errors.append(f"Invalid AboutLibraries library JSON {lpath.name}: {exc}")
            continue
        uid = ldata.get("uniqueId")
        if not uid:
            errors.append(f"AboutLibraries library {lpath.name} missing uniqueId")
            continue
        found_lib_ids.add(uid)
        lic_refs = ldata.get("licenses", [])
        if not lic_refs:
            errors.append(f"AboutLibraries library {uid} has empty licenses list")
        for lref in lic_refs:
            if lref not in custom_license_hashes and lref not in STANDARD_ABOUTLIBRARIES_LICENSES:
                errors.append(f"AboutLibraries library {uid} references unknown license {lref!r}")

    for req_id in prov.get("required_aboutlibraries_ids", []):
        if req_id not in found_lib_ids:
            errors.append(f"Missing required AboutLibraries library config: {req_id}")
    for forb_id in prov.get("forbidden_aboutlibraries_ids", []):
        if forb_id in found_lib_ids:
            errors.append(f"Stale/forbidden AboutLibraries library config still present: {forb_id}")

    # 5. Verify bundled dictionary & emoji PROVENANCE.json SHA-256 integrity
    emoji_prov_path = assets_root / "ime" / "emoji" / "PROVENANCE.json"
    emoji_prov = json.loads(emoji_prov_path.read_text(encoding="utf-8"))
    emoji_tsv = assets_root / "ime" / "emoji" / "akshar_emoji_ne.tsv"
    if sha256_file(emoji_tsv) != emoji_prov["outputs"]["akshar_emoji_ne.tsv"]["sha256"]:
        errors.append("akshar_emoji_ne.tsv SHA-256 does not match app/src/main/assets/ime/emoji/PROVENANCE.json")

    for locale_dir in ("ne_NP", "en_US", "names"):
        pfile = assets_root / "ime" / "dict" / locale_dir / "PROVENANCE.json"
        pdata = json.loads(pfile.read_text(encoding="utf-8"))
        for rel_out, meta in pdata.get("outputs", {}).items():
            target = (pfile.parent / rel_out).resolve()
            if not target.is_file():
                errors.append(f"Missing output file declared in {locale_dir}/PROVENANCE.json: {rel_out}")
            elif sha256_file(target) != meta.get("sha256"):
                errors.append(f"SHA-256 mismatch for {locale_dir}/{rel_out}")

    return errors


def _match_meta_inf_version_stem(
    stem: str,
    sbom_maven_coords: Set[str],
    sbom_maven_artifacts: Set[str],
) -> Tuple[bool, str]:
    """Matches an APK META-INF/<stem>.version entry against resolved SBOM Maven components.

    Supports both standard AndroidX/Google `<group>_<artifact>.version` naming
    (e.g., `androidx.core_core-ktx.version`, including KMP `-jvm`/`-android` variants)
    and artifact-only underscore naming used by JetBrains kotlinx libraries
    (e.g., `kotlinx_coroutines_core.version` -> `kotlinx-coroutines-core-jvm`).
    """
    if "_" in stem:
        prefix, rest = stem.split("_", 1)
        if "." in prefix:
            grp = prefix.lower()
            art = rest.lower()
            candidates = (f"{grp}:{art}", f"{grp}:{art}-jvm", f"{grp}:{art}-android")
            if any(c in sbom_maven_coords for c in candidates):
                return True, f"{prefix}:{rest}"
            return False, f"{prefix}:{rest}"
    hyp_art = stem.replace("_", "-").lower()
    art_candidates = (hyp_art, f"{hyp_art}-jvm", f"{hyp_art}-android")
    if any(a in sbom_maven_artifacts for a in art_candidates):
        return True, hyp_art
    return False, stem


def validate_apk_packaging(
    apk_path: Path,
    edition: str,
    repo_root: Path,
    sbom: Optional[Dict[str, Any]] = None,
) -> List[str]:
    errors: List[str] = []
    if not apk_path.is_file():
        return [f"{edition} APK not found: {apk_path}"]

    prov = json.loads((repo_root / "docs" / "ASSET_PROVENANCE.json").read_text(encoding="utf-8"))
    all_declared_globs: List[str] = []
    for grp in prov.get("bundled_asset_groups", []):
        all_declared_globs.extend(grp.get("asset_globs", []))

    required_asset_entries = [
        "assets/license/project_license.txt",
        "assets/license/notice.txt",
        "assets/ime/dict/ne_NP/LICENSE_LGPL-2.1.txt",
        "assets/ime/dict/ne_NP/README_ne_NP.txt",
        "assets/ime/dict/ne_NP/PROVENANCE.json",
        "assets/ime/dict/ne_NP/akshar_ne_v1.akd",
        "assets/ime/dict/ne_NP/akshar_ne_v1.tsv",
        "assets/ime/dict/ne_NP/akshar_ne_roman_v1.tsv",
        "assets/ime/dict/en_US/README_en_US.txt",
        "assets/ime/dict/en_US/PROVENANCE.json",
        "assets/ime/dict/en_US/akshar_en_v1.tsv",
        "assets/ime/dict/names/akshar_names_v1.txt",
        "assets/ime/dict/names/PROVENANCE.json",
        "assets/ime/dict/data.json",
        "assets/ime/emoji/akshar_emoji_ne.tsv",
        "assets/ime/emoji/PROVENANCE.json",
    ]
    with zipfile.ZipFile(apk_path, "r") as zf:
        names = set(zf.namelist())
        for req in required_asset_entries:
            if req not in names:
                errors.append(f"{edition} APK missing required bundled notice/asset: {req}")

        # Verify license, NOTICE, and primary dictionary/emoji files byte-for-byte match source repo
        if "assets/license/project_license.txt" in names:
            if sha256_bytes(zf.read("assets/license/project_license.txt")) != sha256_file(repo_root / "LICENSE"):
                errors.append(f"{edition} APK assets/license/project_license.txt does not match root LICENSE")
        if "assets/license/notice.txt" in names:
            if sha256_bytes(zf.read("assets/license/notice.txt")) != sha256_file(repo_root / "NOTICE"):
                errors.append(f"{edition} APK assets/license/notice.txt does not match root NOTICE")
        for checked_asset in (
            "ime/dict/ne_NP/akshar_ne_v1.akd",
            "ime/dict/ne_NP/akshar_ne_v1.tsv",
            "ime/dict/ne_NP/akshar_ne_roman_v1.tsv",
            "ime/dict/en_US/akshar_en_v1.tsv",
            "ime/dict/names/akshar_names_v1.txt",
            "ime/dict/data.json",
            "ime/emoji/akshar_emoji_ne.tsv",
        ):
            apk_entry = f"assets/{checked_asset}"
            repo_file = repo_root / "app" / "src" / "main" / "assets" / checked_asset
            if apk_entry in names and repo_file.is_file():
                if sha256_bytes(zf.read(apk_entry)) != sha256_file(repo_file):
                    errors.append(f"{edition} APK {apk_entry} SHA-256 differs from source asset")

        # Verify 100% of files under assets/ inside the built APK are covered & zero forbidden assets exist.
        # AGP release builds also emit ART Baseline Profile binaries under assets/dexopt/baseline.prof{,m}.
        agp_release_generated_assets = {"dexopt/baseline.prof", "dexopt/baseline.profm"}
        forbidden_globs = prov.get("forbidden_asset_globs", [])
        unattributed_apk_assets: List[str] = []
        for name in sorted(names):
            if name.startswith("assets/") and not name.endswith("/"):
                rel_asset = name[len("assets/") :]
                if match_any_glob(rel_asset, forbidden_globs):
                    errors.append(f"{edition} APK contains forbidden asset: {name}")
                if rel_asset in agp_release_generated_assets:
                    continue
                if not match_any_glob(rel_asset, all_declared_globs):
                    unattributed_apk_assets.append(rel_asset)
        if unattributed_apk_assets:
            errors.append(f"{edition} APK contains unattributed asset(s): {unattributed_apk_assets[:10]}")

        # Verify shipped native .so libraries match expected allowlist (libfl_native.so + androidx graphics path / datastore if any)
        so_files = sorted(n for n in names if n.startswith("lib/") and n.endswith(".so"))
        if not any(n.endswith("/libfl_native.so") for n in so_files):
            errors.append(f"{edition} APK missing expected native library lib/*/libfl_native.so")
        for so in so_files:
            if "icu" in so.lower() or "han" in so.lower():
                errors.append(f"{edition} APK contains unexpected native library: {so}")
        # The transliteration model and the runtime that runs it are in every build of every edition.
        errors.extend(validate_translit_model_in_apk(edition, names, zf.read, prov))
        errors.extend(validate_language_model_in_apk(edition, names, zf.read, prov))
        errors.extend(validate_inference_runtime_in_apk(edition, so_files))
        # On-device voice typing (the Shrota assets) ships in the Offline Complete and Full Editions
        # only. The Strict Offline Edition links the inference runtime for one purpose: to run the
        # recorded transliteration model. Voice assets are never in it.
        if edition == "offline":
            voice_assets = sorted(n for n in names if n.startswith("assets/voice/"))
            if voice_assets:
                errors.append(f"offline APK must not contain voice assets: {voice_assets[:5]}")
        else:
            for fname, expected in shrota_pinned_sha256(prov).items():
                entry = f"assets/voice/shrota/{fname}"
                if entry not in names:
                    errors.append(f"{edition} APK missing bundled Shrota voice asset: {entry}")
                elif sha256_bytes(zf.read(entry)) != expected:
                    errors.append(f"{edition} APK {entry} does not match the pinned upstream SHA-256")

        # Cross-check built APK contents against SBOM when provided
        if sbom is not None:
            root = sbom["metadata"]["component"]
            rprops = props_to_dict(root)
            apk_sha = sha256_file(apk_path)
            sbom_hashes = [h.get("content") for h in root.get("hashes", []) if h.get("alg") == "SHA-256"]
            if apk_sha not in sbom_hashes:
                errors.append(f"{edition} SBOM root SHA-256 {sbom_hashes} does not match built APK {apk_sha}")
            if rprops.get("akshar:apk_contents_verified") != "true":
                errors.append(f"{edition} SBOM must record akshar:apk_contents_verified=true when built with APK")
            # Cross-check META-INF/*.version shipped Maven artifacts against SBOM Maven components
            sbom_maven_coords = {
                f"{c.get('group')}:{c.get('name')}".lower()
                for c in sbom.get("components", [])
                if c.get("purl", "").startswith("pkg:maven/")
            }
            sbom_maven_artifacts = {
                str(c.get("name", "")).lower()
                for c in sbom.get("components", [])
                if c.get("purl", "").startswith("pkg:maven/")
            }
            if sbom_maven_coords and rprops.get("akshar:dependency_source") == "gradle-resolved-runtime-classpath":
                missing_meta_inf: List[str] = []
                for name in sorted(names):
                    if name.startswith("META-INF/") and name.endswith(".version"):
                        stem = name[len("META-INF/") : -len(".version")]
                        matched, label = _match_meta_inf_version_stem(
                            stem, sbom_maven_coords, sbom_maven_artifacts
                        )
                        if not matched:
                            missing_meta_inf.append(label)
                if missing_meta_inf:
                    errors.append(
                        f"{edition} APK ships META-INF/*.version artifacts missing from SBOM: {missing_meta_inf[:10]}"
                    )

        # Verify bundled AboutLibraries JSON inside APK contains every required in-app acknowledgement
        # (including release APKs where AGP resource path shortening renames res/raw/aboutlibraries.json).
        ab_json = None
        ab_primary = [n for n in sorted(names) if n == "res/raw/aboutlibraries.json"]
        ab_secondary = [
            n for n in sorted(names)
            if n != "res/raw/aboutlibraries.json"
            and ((n.startswith("res/") and n.endswith(".json")) or n.startswith("res/raw/"))
        ]
        ab_shortened = [
            n for n in sorted(names)
            if n.startswith("res/")
            and not n.endswith("/")
            and n not in ab_primary
            and n not in ab_secondary
            and not n.endswith((".xml", ".png", ".webp", ".jpg", ".jpeg", ".9.png", ".ogg", ".ttf", ".otf"))
        ]
        for cand in ab_primary + ab_secondary + ab_shortened:
            try:
                info = zf.getinfo(cand)
                if info.file_size < 32 or info.file_size > 10 * 1024 * 1024:
                    continue
                raw = zf.read(cand)
                if not raw.lstrip().startswith(b"{"):
                    continue
                parsed = json.loads(raw.decode("utf-8"))
                if isinstance(parsed, dict) and "libraries" in parsed and "licenses" in parsed:
                    ab_json = parsed
                    break
            except Exception:
                continue
        if ab_json is None:
            errors.append(f"{edition} APK missing compiled AboutLibraries JSON resource (res/raw/aboutlibraries.json)")
        else:
            libs_by_id = {
                lib.get("uniqueId"): lib
                for lib in ab_json.get("libraries", [])
                if isinstance(lib, dict) and lib.get("uniqueId")
            }
            for req_id in prov.get("required_aboutlibraries_ids", []):
                if req_id not in libs_by_id:
                    errors.append(f"{edition} APK in-app AboutLibraries JSON missing required entry: {req_id}")
            for forb_id in prov.get("forbidden_aboutlibraries_ids", []):
                if forb_id in libs_by_id:
                    errors.append(f"{edition} APK in-app AboutLibraries JSON still contains stale entry: {forb_id}")

    return errors


def main(argv: Optional[Sequence[str]] = None) -> int:
    parser = argparse.ArgumentParser(description="Validate Akshar CycloneDX 1.5 SBOMs, notices, provenance, and APK packaging.")
    parser.add_argument("--repo-root", type=Path, default=Path("."))
    parser.add_argument("--offline-sbom", type=Path, default=None)
    parser.add_argument("--full-sbom", type=Path, default=None)
    parser.add_argument("--voice-sbom", type=Path, default=None)
    parser.add_argument("--rust-sbom", type=Path, default=None)
    parser.add_argument("--website-sbom", type=Path, default=None)
    parser.add_argument("--offline-apk", type=Path, default=None)
    parser.add_argument("--full-apk", type=Path, default=None)
    parser.add_argument("--voice-apk", type=Path, default=None)
    parser.add_argument("--require-gradle-graph", action="store_true")
    args = parser.parse_args(argv)

    repo_root = args.repo_root.resolve()
    all_errors: List[str] = []

    all_errors.extend(validate_repo_assets_and_notices(repo_root))

    offline_bom = None
    full_bom = None
    if args.offline_sbom:
        offline_bom, errs = validate_cyclonedx_sbom(args.offline_sbom)
        all_errors.extend(errs)
    if args.full_sbom:
        full_bom, errs = validate_cyclonedx_sbom(args.full_sbom)
        all_errors.extend(errs)
    voice_bom = None
    if args.voice_sbom:
        voice_bom, errs = validate_cyclonedx_sbom(args.voice_sbom)
        all_errors.extend(errs)
    if offline_bom and full_bom:
        all_errors.extend(
            validate_android_sbom_pair(
                offline_bom,
                full_bom,
                require_gradle_graph=args.require_gradle_graph,
                voice_bom=voice_bom,
            )
        )

    if args.rust_sbom:
        rbom, errs = validate_cyclonedx_sbom(args.rust_sbom)
        all_errors.extend(errs)
        if rbom and not any(c["bom-ref"].startswith("rust:jni@") for c in rbom.get("components", [])):
            all_errors.append("Rust SBOM missing direct dependency rust:jni")

    if args.website_sbom:
        wbom, errs = validate_cyclonedx_sbom(args.website_sbom)
        all_errors.extend(errs)
        if wbom and not any(c["name"] == "pg" and c.get("scope") == "required" for c in wbom.get("components", [])):
            all_errors.append("Website SBOM missing required runtime dependency 'pg'")

    if args.offline_apk:
        all_errors.extend(validate_apk_packaging(args.offline_apk, "offline", repo_root, sbom=offline_bom))
    if args.voice_apk:
        all_errors.extend(validate_apk_packaging(args.voice_apk, "voice", repo_root, sbom=voice_bom))
    if args.full_apk:
        all_errors.extend(validate_apk_packaging(args.full_apk, "full", repo_root, sbom=full_bom))

    if all_errors:
        print(f"[COMPLIANCE FAILED] {len(all_errors)} issue(s) found:", file=sys.stderr)
        for err in all_errors:
            print(f"  - {err}", file=sys.stderr)
        return 1

    print("[COMPLIANCE OK] All CycloneDX 1.5 SBOM, provenance, notice, and packaging checks passed.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
