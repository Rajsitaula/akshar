#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Automated unit & regression tests for Akshar CycloneDX 1.5 SBOM generation and compliance validation."""

from __future__ import annotations

import json
import sys
import tempfile
import unittest
import zipfile
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[2]
SBOM_DIR = Path(__file__).resolve().parent
if str(SBOM_DIR) not in sys.path:
    sys.path.insert(0, str(SBOM_DIR))

import generate_sbom as gen  # noqa: E402
import validate_compliance as val  # noqa: E402


def write_translit_model_and_runtime(zf: zipfile.ZipFile, prov: dict, abi: str = "arm64-v8a") -> None:
    """What every build carries since v0.9.0-alpha.1: the recorded transliteration model and its runtime."""
    group = next(g for g in prov["bundled_asset_groups"] if g["id"] == "transliteration-lm-v8-compact")
    record = group["model_record"]
    for entry in record["files"]:
        zf.write(REPO_ROOT / record["asset_dir"] / entry["name"], f"{record['asset_path_in_package']}/{entry['name']}")
    for library in val.INFERENCE_RUNTIME_LIBRARIES:
        zf.writestr(f"lib/{abi}/{library}", b"\x7fELFort")


class TestCycloneDxSbomAndCompliance(unittest.TestCase):
    def test_repo_assets_and_notices_pass(self) -> None:
        errors = val.validate_repo_assets_and_notices(REPO_ROOT)
        self.assertEqual(errors, [], f"Repo compliance audit failed: {errors}")

    def test_all_four_sboms_generate_valid_and_byte_reproducible(self) -> None:
        with tempfile.TemporaryDirectory() as tmp1, tempfile.TemporaryDirectory() as tmp2:
            d1, d2 = Path(tmp1), Path(tmp2)
            rc1 = gen.main(
                [
                    "--repo-root", str(REPO_ROOT),
                    "--timestamp", "2026-12-19T12:00:00Z",
                    "all",
                    "--build-type", "debug",
                    "--tag", "v0.4.0-alpha.1",
                    "--output-dir", str(d1),
                ]
            )
            rc2 = gen.main(
                [
                    "--repo-root", str(REPO_ROOT),
                    "--timestamp", "2026-12-19T12:00:00Z",
                    "all",
                    "--build-type", "debug",
                    "--tag", "v0.4.0-alpha.1",
                    "--output-dir", str(d2),
                ]
            )
            self.assertEqual(rc1, 0)
            self.assertEqual(rc2, 0)

            expected_files = [
                "akshar-v0.4.0-alpha.1-offline-debug.cdx.json",
                "akshar-v0.4.0-alpha.1-full-debug.cdx.json",
                "akshar-v0.4.0-alpha.1-rust.cdx.json",
                "akshar-v0.4.0-alpha.1-website.cdx.json",
                "SBOM_SHA256SUMS.txt",
            ]
            for name in expected_files:
                self.assertEqual(
                    (d1 / name).read_bytes(),
                    (d2 / name).read_bytes(),
                    f"SBOM output {name} is not byte-for-byte reproducible",
                )

            vrc = val.main(
                [
                    "--repo-root", str(REPO_ROOT),
                    "--offline-sbom", str(d1 / expected_files[0]),
                    "--full-sbom", str(d1 / expected_files[1]),
                    "--rust-sbom", str(d1 / expected_files[2]),
                    "--website-sbom", str(d1 / expected_files[3]),
                ]
            )
            self.assertEqual(vrc, 0)

            rust_bom = json.loads((d1 / expected_files[2]).read_text(encoding="utf-8"))
            web_bom = json.loads((d1 / expected_files[3]).read_text(encoding="utf-8"))
            off_bom = json.loads((d1 / expected_files[0]).read_text(encoding="utf-8"))
            full_bom = json.loads((d1 / expected_files[1]).read_text(encoding="utf-8"))
            # Cargo.lock has 29 non-root packages (including Android ELF + Windows target crates)
            self.assertGreaterEqual(len(rust_bom["components"]), 25)
            # website/package-lock.json deduplicates cleanly to 136 unique name@version packages
            self.assertGreaterEqual(len(web_bom["components"]), 130)

            # Verify Offline vs Full SBOMs diverge accurately on permissions & voice typing
            off_props = val.props_to_dict(off_bom["metadata"]["component"])
            full_props = val.props_to_dict(full_bom["metadata"]["component"])
            self.assertEqual(off_props["akshar:edition"], "offline")
            self.assertEqual(full_props["akshar:edition"], "full")
            self.assertNotIn("android.permission.INTERNET", off_props["akshar:manifest_permissions"])
            self.assertNotIn("android.permission.RECORD_AUDIO", off_props["akshar:manifest_permissions"])
            self.assertIn("android.permission.RECORD_AUDIO", full_props["akshar:manifest_permissions"])
            self.assertEqual(off_props["akshar:voice_typing_included"], "false")
            self.assertEqual(full_props["akshar:voice_typing_included"], "true")
            self.assertNotEqual(off_bom["serialNumber"], full_bom["serialNumber"])

            # The voice model travels with its own licence, credit and checksums, and only in voice editions.
            asset_prov = json.loads((REPO_ROOT / "docs" / "ASSET_PROVENANCE.json").read_text(encoding="utf-8"))
            model_record = next(
                g["model_record"] for g in asset_prov["bundled_asset_groups"] if g["id"] == "shrota-tiny-v9-model"
            )
            self.assertFalse(
                [c for c in off_bom["components"] if c["bom-ref"].startswith("data:shrota-")],
                "the Strict Offline SBOM must not list Shrota files",
            )
            model_comp = next(c for c in full_bom["components"] if c["bom-ref"].startswith("data:shrota-tiny-v9-model@"))
            self.assertEqual(model_comp["licenses"], [{"license": {"id": "CC-BY-4.0"}}])
            self.assertEqual(model_comp["copyright"], "Copyright (c) 2026 Nikit Hamal")
            model_props = val.props_to_dict(model_comp)
            self.assertEqual(model_props["akshar:license_status"], "verified-open")
            self.assertEqual(model_props["akshar:changes"], "none")
            self.assertEqual(model_props["akshar:attribution"], model_record["attribution"])
            self.assertEqual(
                model_props["akshar:upstream:model_revision"],
                model_record["verified_against"]["model_repository_revision"],
            )
            self.assertEqual(
                {f["name"]: f["hashes"][0]["content"] for f in model_comp["components"]},
                {f["name"]: f["sha256"] for f in model_record["files"]},
            )
            rules_comp = next(c for c in full_bom["components"] if c["bom-ref"].startswith("data:shrota-boundary-rules@"))
            self.assertEqual(rules_comp["licenses"], [{"license": {"id": "MIT"}}])
            root_licences = full_bom["metadata"]["component"].get("licenses", [])
            self.assertIn({"license": {"id": "Apache-2.0"}}, root_licences, "the app itself stays Apache-2.0")

    def test_gradle_resolved_graph_and_aboutlibraries_integration(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            tdir = Path(tmp)
            fake_graph = {
                "schema_version": "1.0.0",
                "variant": "offlineRelease",
                "flavor": "offline",
                "build_type": "release",
                "is_offline_edition": True,
                "application_id": "org.projectakshar.keyboard",
                "version_name": "0.4.0-alpha.1",
                "version_code": 4,
                "root_key": "project::app",
                "project_modules": [":app", ":core:nepali-linguistics", ":lib:native"],
                "maven_dependencies": [
                    {
                        "coordinate": "androidx.core:core-ktx:1.18.0",
                        "group": "androidx.core",
                        "artifact": "core-ktx",
                        "version": "1.18.0",
                        "file": "core-ktx-1.18.0.aar",
                        "sha256": "a" * 64,
                        "size_bytes": 12345,
                    },
                    {
                        "coordinate": "com.materialkolor:material-kolor-android:4.1.1",
                        "group": "com.materialkolor",
                        "artifact": "material-kolor-android",
                        "version": "4.1.1",
                        "file": "material-kolor-android-4.1.1.aar",
                        "sha256": "b" * 64,
                        "size_bytes": 54321,
                    },
                    {
                        "coordinate": "com.github.ajalt.colormath:colormath-jvm:3.6.1",
                        "group": "com.github.ajalt.colormath",
                        "artifact": "colormath-jvm",
                        "version": "3.6.1",
                        "file": "colormath-jvm-3.6.1.jar",
                        "sha256": "c" * 64,
                        "size_bytes": 11111,
                    },
                    {
                        "coordinate": "co.touchlab:stately-common-jvm:2.1.0",
                        "group": "co.touchlab",
                        "artifact": "stately-common-jvm",
                        "version": "2.1.0",
                        "file": "stately-common-jvm-2.1.0.jar",
                        "sha256": "d" * 64,
                        "size_bytes": 22222,
                    },
                ],
                "dependency_graph": {
                    "project::app": [
                        "project::core:nepali-linguistics",
                        "project::lib:native",
                        "maven:androidx.core:core-ktx:1.18.0",
                        "maven:com.materialkolor:material-kolor-android:4.1.1",
                        "maven:com.github.ajalt.colormath:colormath-jvm:3.6.1",
                        "maven:co.touchlab:stately-common-jvm:2.1.0",
                    ]
                },
            }
            fake_ab = {
                "libraries": [
                    {
                        "uniqueId": "com.materialkolor:material-kolor-android",
                        "name": "MaterialKolor",
                        "description": "Dynamic Material 3 color palettes",
                        "website": "https://github.com/jordond/MaterialKolor",
                        "licenses": ["MIT"],
                        "developers": [{"name": "Jordon"}],
                    },
                    {
                        "uniqueId": "com.github.ajalt.colormath:colormath",
                        "name": "Colormath",
                        "description": "Color space conversions",
                        "website": "https://github.com/ajalt/colormath",
                        "licenses": ["MIT"],
                        "developers": [{"name": "AJ Alt"}],
                    },
                ],
                "licenses": {
                    "MIT": {"hash": "MIT", "name": "MIT License", "spdxId": "MIT"}
                },
            }
            g_off = tdir / "gradle-offline.json"
            g_full = tdir / "gradle-full.json"
            ab_path = tdir / "aboutlibraries.json"
            g_off.write_text(json.dumps(fake_graph), encoding="utf-8")
            full_graph = dict(fake_graph, variant="fullRelease", flavor="full", is_offline_edition=False)
            g_full.write_text(json.dumps(full_graph), encoding="utf-8")
            ab_path.write_text(json.dumps(fake_ab), encoding="utf-8")

            off_bom = gen.generate_android_sbom(
                repo_root=REPO_ROOT,
                edition="offline",
                build_type="release",
                version="0.4.0-alpha.1",
                timestamp="2026-12-19T12:00:00Z",
                gradle_graph_path=g_off,
                aboutlibraries_path=ab_path,
            )
            full_bom = gen.generate_android_sbom(
                repo_root=REPO_ROOT,
                edition="full",
                build_type="release",
                version="0.4.0-alpha.1",
                timestamp="2026-12-19T12:00:00Z",
                gradle_graph_path=g_full,
                aboutlibraries_path=ab_path,
            )
            off_path = tdir / "off.cdx.json"
            full_path = tdir / "full.cdx.json"
            gen.write_json(off_path, off_bom)
            gen.write_json(full_path, full_bom)

            vrc = val.main(
                [
                    "--repo-root", str(REPO_ROOT),
                    "--offline-sbom", str(off_path),
                    "--full-sbom", str(full_path),
                    "--require-gradle-graph",
                ]
            )
            self.assertEqual(vrc, 0)

            mk = next(c for c in off_bom["components"] if c["name"] == "material-kolor-android")
            self.assertEqual(mk["hashes"], [{"alg": "SHA-256", "content": "b" * 64}])
            self.assertEqual(mk["licenses"], [{"license": {"id": "MIT"}}])
            cm = next(c for c in off_bom["components"] if c["name"] == "colormath-jvm")
            self.assertEqual(cm["licenses"], [{"license": {"id": "MIT"}}])
            st = next(c for c in off_bom["components"] if c["name"] == "stately-common-jvm")
            self.assertEqual(st["licenses"], [{"license": {"id": "Apache-2.0"}}])

    def test_validator_rejects_quarantined_data_and_forbidden_offline_permissions(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            tdir = Path(tmp)
            off_bom = gen.generate_android_sbom(REPO_ROOT, "offline", "debug", "0.4.0-alpha.1", "2026-12-19T12:00:00Z")
            full_bom = gen.generate_android_sbom(REPO_ROOT, "full", "debug", "0.4.0-alpha.1", "2026-12-19T12:00:00Z")

            # Tamper 1: inject INTERNET into offline permissions
            for prop in off_bom["metadata"]["component"]["properties"]:
                if prop["name"] == "akshar:manifest_permissions":
                    prop["value"] += ",android.permission.INTERNET"

            # Tamper 2: bring a quarantined dictionary list back as a component under an open label
            self.assertFalse(
                any(c["bom-ref"].startswith(val.QUARANTINED_COMPONENT_PREFIXES) for c in off_bom["components"]),
                "The clean build must not list the quarantined word lists",
            )
            off_bom["components"].append(
                {
                    "type": "data",
                    "bom-ref": "data:nepali-extended-headwords@akshar_ne_v1",
                    "name": "Extended headwords",
                    "version": "akshar_ne_v1",
                    "licenses": [{"license": {"id": "MIT"}}],
                }
            )
            # Tamper 3: strip the licence of a corpus that stands behind the lexicon weights
            for comp in off_bom["components"]:
                if comp["bom-ref"].startswith("data:tatoeba-npi@"):
                    comp["licenses"] = []

            errs = val.validate_android_sbom_pair(off_bom, full_bom)
            self.assertTrue(any("INTERNET" in e for e in errs), f"Expected INTERNET error, got {errs}")
            self.assertTrue(any("quarantined data component" in e for e in errs), f"Expected quarantine error, got {errs}")
            self.assertTrue(any("lexicon input without a licence" in e for e in errs), f"Expected licence error, got {errs}")

    def test_lexicon_packs_and_sources_come_from_the_record_of_the_build(self) -> None:
        """The SBOM carries every pack the lexicon build read, with the licence of the pack manifest."""
        prov = json.loads(
            (REPO_ROOT / "app/src/main/assets/ime/dict/ne_NP/PROVENANCE.json").read_text(encoding="utf-8")
        )
        record = prov["lexicon_manifest"]
        read_packs = {name: pack for name, pack in record["packs"].items() if pack["read_by_this_build"]}
        self.assertTrue(read_packs)
        off_bom = gen.generate_android_sbom(REPO_ROOT, "offline", "debug", "0.4.0-alpha.1", "2026-12-19T12:00:00Z")
        full_bom = gen.generate_android_sbom(REPO_ROOT, "full", "debug", "0.4.0-alpha.1", "2026-12-19T12:00:00Z")
        by_ref = {c["bom-ref"]: c for c in off_bom["components"]}
        version = prov["dictionary_version"]

        packs = {
            val.props_to_dict(c)["akshar:lexicon_pack:id"]: c
            for c in off_bom["components"]
            if val.props_to_dict(c).get("akshar:asset_category") == "lexicon-pack"
        }
        self.assertEqual(set(packs), set(read_packs))
        for name, pack in read_packs.items():
            comp = packs[name]
            self.assertEqual(comp["bom-ref"], f"data:akshar-lexicon-pack-{name}@{version}")
            self.assertEqual(comp["licenses"], gen.make_license_list(pack["licence_spdx"]))
            self.assertEqual(comp["hashes"][0]["content"], pack["pack_manifest"]["sha256"])
            self.assertEqual(
                val.props_to_dict(comp)["akshar:lexicon_pack:entries"], str(pack["entries"]["total"])
            )
        # A pack the build did not read is not part of the file and is not listed.
        for name, pack in record["packs"].items():
            if not pack["read_by_this_build"]:
                self.assertNotIn(f"data:akshar-lexicon-pack-{name}@{version}", by_ref)

        # Every source of a read pack is a component with a licence.
        source_count = sum(
            len(pack["vocabulary_sources"]) + len(pack["sources"]) + len(pack["word_evidence_sources"])
            for pack in read_packs.values()
        )
        inputs = [
            c for c in off_bom["components"]
            if val.props_to_dict(c).get("akshar:asset_category") == "compiled-lexicon-input"
        ]
        self.assertEqual(len(inputs), source_count)
        self.assertTrue(all(c.get("licenses") for c in inputs))
        for stable_ref in ("data:nepali-hunspell-mpp-component@", "data:leipzig-nep-news-2020-100k@"):
            self.assertTrue(any(ref.startswith(stable_ref) for ref in by_ref), stable_ref)

        # The lexicon itself lists the licences of its parts and its entry count from the same record.
        lexicon = by_ref[f"data:nepali-compiled-akd1-lexicon@{version}"]
        self.assertEqual(lexicon["licenses"], [{"expression": record["licence"]["spdx_expression_of_the_parts"]}])
        self.assertEqual(val.props_to_dict(lexicon)["akshar:akd1_word_count"], str(record["entries"]["total"]))
        self.assertEqual(val.validate_android_sbom_pair(off_bom, full_bom), [])

        # Tamper: a pack loses its licence, and another pack disappears.
        first, *rest = sorted(packs)
        packs[first]["licenses"] = []
        errs = val.validate_android_sbom_pair(off_bom, full_bom)
        self.assertTrue(any("lexicon pack without a licence" in e for e in errs), errs)
        off_bom["components"] = [c for c in off_bom["components"] if c is not packs[first]]
        errs = val.validate_android_sbom_pair(off_bom, full_bom)
        self.assertTrue(any("is read by the build but is not a component" in e for e in errs), errs)

    def test_validator_rejects_gpl_only_and_dangling_dependency_ref(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            p = Path(tmp) / "bad.cdx.json"
            bom = gen.generate_rust_sbom(REPO_ROOT, "0.4.0-alpha.1", "2026-12-19T12:00:00Z")
            bom["components"][0]["licenses"] = [{"license": {"id": "GPL-3.0-only"}}]
            bom["dependencies"].append({"ref": "nonexistent:ref@1.0", "dependsOn": ["also:missing@1.0"]})
            p.write_text(json.dumps(bom), encoding="utf-8")
            _, errs = val.validate_cyclonedx_sbom(p)
            self.assertTrue(any("forbidden license ID 'GPL-3.0-only'" in e for e in errs), f"Got {errs}")
            self.assertTrue(any("unknown ref" in e for e in errs), f"Got {errs}")

    def test_apk_packaging_validator_accepts_complete_and_rejects_forbidden_assets(self) -> None:
        prov = json.loads((REPO_ROOT / "docs" / "ASSET_PROVENANCE.json").read_text(encoding="utf-8"))
        with tempfile.TemporaryDirectory() as tmp:
            tdir = Path(tmp)
            good_apk = tdir / "good-offline.apk"
            bad_apk = tdir / "bad-offline.apk"

            ab_payload = json.dumps(
                {
                    "libraries": [
                        {
                            "uniqueId": uid,
                            "licenses": ["Apache-2.0"],
                        }
                        for uid in prov["required_aboutlibraries_ids"]
                    ],
                    "licenses": {},
                }
            ).encode("utf-8")

            def build_apk(
                target: Path,
                include_han: bool = False,
                include_icu: bool = False,
                include_unattributed: bool = False,
                include_unknown_meta_inf: bool = False,
            ) -> None:
                ab_ids = list(prov["required_aboutlibraries_ids"]) + (["icu4c"] if include_icu else [])
                ab_bytes = json.dumps(
                    {
                        "libraries": [
                            {
                                "uniqueId": u,
                                "licenses": ["Apache-2.0"],
                            }
                            for u in ab_ids
                        ],
                        "licenses": {},
                    }
                ).encode("utf-8")
                with zipfile.ZipFile(target, "w") as zf:
                    for rel in (
                        "license/project_license.txt",
                        "license/notice.txt",
                        "ime/dict/ne_NP/LICENSE_LGPL-2.1.txt",
                        "ime/dict/ne_NP/README_ne_NP.txt",
                        "ime/dict/ne_NP/PROVENANCE.json",
                        "ime/dict/ne_NP/akshar_ne_v1.akd",
                        "ime/dict/ne_NP/akshar_ne_v1.tsv",
                        "ime/dict/ne_NP/akshar_ne_bigrams_v1.tsv",
                        "ime/dict/ne_NP/akshar_ne_aliases_v1.tsv",
                        "ime/dict/ne_NP/akshar_ne_roman_v1.tsv",
                        "ime/dict/names/akshar_names_v1.txt",
                        "ime/dict/names/PROVENANCE.json",
                        "ime/dict/en_US/README_en_US.txt",
                        "ime/dict/en_US/PROVENANCE.json",
                        "ime/dict/en_US/akshar_en_v1.tsv",
                        "ime/dict/data.json",
                        "ime/emoji/akshar_emoji_ne.tsv",
                        "ime/emoji/PROVENANCE.json",
                        "ime/lm/ne_NP/open-sa/ne-open-sa-3g-p1e-6g.aklm",
                        "ime/lm/ne_NP/open-sa/PACK.json",
                        "ime/lm/ne_NP/open-sa/LICENSE",
                    ):
                        zf.write(REPO_ROOT / "app" / "src" / "main" / "assets" / rel, f"assets/{rel}")
                    zf.writestr("classes.dex", b"dex\n035\x00")
                    zf.writestr("lib/arm64-v8a/libfl_native.so", b"ELF")
                    write_translit_model_and_runtime(zf, prov)
                    zf.writestr("META-INF/androidx.core_core-ktx.version", b"1.18.0\n")
                    zf.writestr("META-INF/androidx.lifecycle_lifecycle-common.version", b"2.9.0\n")
                    zf.writestr("META-INF/kotlinx_coroutines_android.version", b"1.10.2\n")
                    zf.writestr("META-INF/kotlinx_coroutines_core.version", b"1.10.2\n")
                    if include_unknown_meta_inf:
                        zf.writestr("META-INF/com.mystery_hidden-sdk.version", b"9.9.9\n")
                        zf.writestr("META-INF/mystery_hidden_sdk.version", b"1.0.0\n")
                    zf.writestr("res/raw/aboutlibraries.json", ab_bytes if include_icu else ab_payload)
                    if include_han:
                        zf.writestr("assets/ime/languagepack/org.florisboard.hanshapebasedbasicpack/han.sqlite3", b"SQLite")
                    if include_unattributed:
                        zf.writestr("assets/ime/mystery/unattributed_blob.bin", b"secret")

            build_apk(good_apk)
            aapt2_off = tdir / "off-perms.txt"
            aapt2_off.write_text(
                "package: org.projectakshar.keyboard.debug\n"
                "uses-permission: name='android.permission.VIBRATE'\n"
                "uses-permission: name='android.permission.POST_NOTIFICATIONS'\n",
                encoding="utf-8",
            )
            fake_graph = {
                "schema_version": "1.0.0",
                "variant": "offlineDebug",
                "flavor": "offline",
                "build_type": "debug",
                "is_offline_edition": True,
                "application_id": "org.projectakshar.keyboard.debug",
                "version_name": "0.4.0-alpha.1",
                "version_code": 4,
                "root_key": "project::app",
                "project_modules": [":app", ":lib:native"],
                "maven_dependencies": [
                    {
                        "coordinate": "androidx.core:core-ktx:1.18.0",
                        "group": "androidx.core",
                        "artifact": "core-ktx",
                        "version": "1.18.0",
                        "file": "core-ktx-1.18.0.aar",
                        "sha256": "a" * 64,
                        "size_bytes": 12345,
                    },
                    {
                        "coordinate": "androidx.lifecycle:lifecycle-common-jvm:2.9.0",
                        "group": "androidx.lifecycle",
                        "artifact": "lifecycle-common-jvm",
                        "version": "2.9.0",
                        "file": "lifecycle-common-jvm-2.9.0.jar",
                        "sha256": "c" * 64,
                        "size_bytes": 23456,
                    },
                    {
                        "coordinate": "org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2",
                        "group": "org.jetbrains.kotlinx",
                        "artifact": "kotlinx-coroutines-android",
                        "version": "1.10.2",
                        "file": "kotlinx-coroutines-android-1.10.2.jar",
                        "sha256": "d" * 64,
                        "size_bytes": 34567,
                    },
                    {
                        "coordinate": "org.jetbrains.kotlinx:kotlinx-coroutines-core-jvm:1.10.2",
                        "group": "org.jetbrains.kotlinx",
                        "artifact": "kotlinx-coroutines-core-jvm",
                        "version": "1.10.2",
                        "file": "kotlinx-coroutines-core-jvm-1.10.2.jar",
                        "sha256": "e" * 64,
                        "size_bytes": 45678,
                    },
                ],
                "dependency_graph": {
                    "project::app": [
                        "project::lib:native",
                        "maven:androidx.core:core-ktx:1.18.0",
                        "maven:androidx.lifecycle:lifecycle-common-jvm:2.9.0",
                        "maven:org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2",
                        "maven:org.jetbrains.kotlinx:kotlinx-coroutines-core-jvm:1.10.2",
                    ]
                },
            }
            g_off = tdir / "graph-off.json"
            g_off.write_text(json.dumps(fake_graph), encoding="utf-8")

            good_bom = gen.generate_android_sbom(
                repo_root=REPO_ROOT,
                edition="offline",
                build_type="debug",
                version="0.4.0-alpha.1",
                timestamp="2026-12-19T12:00:00Z",
                gradle_graph_path=g_off,
                aapt2_permissions_path=aapt2_off,
                apk_path=good_apk,
            )
            rprops = val.props_to_dict(good_bom["metadata"]["component"])
            self.assertEqual(rprops["akshar:apk_contents_verified"], "true")
            self.assertEqual(rprops["akshar:manifest_permission_source"], "apk-aapt2-dump-permissions")
            self.assertEqual(rprops["akshar:apk_native_abis"], "arm64-v8a")
            self.assertEqual(rprops["akshar:apk_font_file_count"], "0")
            self.assertEqual(rprops["akshar:apk_sticker_file_count"], "0")
            self.assertEqual(val.validate_apk_packaging(good_apk, "offline", REPO_ROOT, sbom=good_bom), [])

            build_apk(bad_apk, include_han=True, include_icu=True, include_unattributed=True, include_unknown_meta_inf=True)
            errs = val.validate_apk_packaging(bad_apk, "offline", REPO_ROOT, sbom=good_bom)
            self.assertTrue(any("han.sqlite3" in e for e in errs), f"Expected han.sqlite3 failure: {errs}")
            self.assertTrue(any("icu4c" in e for e in errs), f"Expected stale icu4c failure: {errs}")
            self.assertTrue(any("unattributed asset" in e for e in errs), f"Expected unattributed asset failure: {errs}")
            self.assertTrue(any("com.mystery:hidden-sdk" in e for e in errs), f"Expected META-INF mismatch failure: {errs}")
            self.assertTrue(any("mystery_hidden_sdk" in e for e in errs), f"Expected underscore META-INF mismatch failure: {errs}")

            # Release APK with AGP-generated ART baseline profiles and path-shortened AboutLibraries JSON must pass
            release_apk = tdir / "release.apk"
            with zipfile.ZipFile(release_apk, "w") as zf:
                zf.writestr("classes.dex", b"dex\n035\x00")
                zf.writestr("lib/arm64-v8a/libfl_native.so", b"\x7fELFrelease")
                write_translit_model_and_runtime(zf, prov)
                zf.writestr("assets/dexopt/baseline.prof", b"prof")
                zf.writestr("assets/dexopt/baseline.profm", b"profm")
                zf.writestr("res/aB", ab_payload)
                assets_root = REPO_ROOT / "app" / "src" / "main" / "assets"
                for asset in sorted(assets_root.rglob("*")):
                    if asset.is_file():
                        rel = asset.relative_to(assets_root).as_posix()
                        zf.write(asset, f"assets/{rel}")
            rel_errs = val.validate_apk_packaging(release_apk, "offline", REPO_ROOT, sbom=None)
            self.assertEqual(rel_errs, [], f"Expected release APK with baseline.prof & shortened res/aB to pass, got: {rel_errs}")
            extracted_ab = gen.extract_aboutlibraries_from_apk(release_apk)
            self.assertIsNotNone(extracted_ab, "Expected shortened AboutLibraries JSON to be extracted from release APK")

    def test_every_build_carries_the_whole_transliteration_model_and_its_runtime_and_the_sbom_lists_it(self) -> None:
        prov = json.loads((REPO_ROOT / "docs" / "ASSET_PROVENANCE.json").read_text(encoding="utf-8"))
        group = next(g for g in prov["bundled_asset_groups"] if g["id"] == "transliteration-lm-v8-compact")
        record = group["model_record"]
        model_dir = REPO_ROOT / record["asset_dir"]
        ab_payload = json.dumps({
            "libraries": [{"uniqueId": uid, "licenses": ["Apache-2.0"]} for uid in prov["required_aboutlibraries_ids"]],
            "licenses": {},
        }).encode("utf-8")

        selftest_group = next(g for g in prov["bundled_asset_groups"] if g["id"] == "transliteration-parity-selftest")
        selftest_entry = f"assets/{selftest_group['asset_globs'][0]}"
        selftest_bytes = (REPO_ROOT / selftest_group["file_record"]["asset_file"]).read_bytes()

        def build_apk(
            target: Path, model: bool = True, runtime: tuple = ("arm64-v8a",), drop: str = "", extra: str = "",
            selftest: bytes = b"", selftest_extra: str = "", drop_library: str = "", other_abis: tuple = (),
            edit: str = "",
        ) -> None:
            with zipfile.ZipFile(target, "w") as zf:
                if selftest:
                    zf.writestr(selftest_entry, selftest)
                if selftest_extra:
                    zf.writestr(f"assets/ime/translit-selftest/{selftest_extra}", b"{}")
                zf.writestr("classes.dex", b"dex\n035\x00")
                zf.writestr("lib/arm64-v8a/libfl_native.so", b"\x7fELF")
                for abi in other_abis:
                    zf.writestr(f"lib/{abi}/libfl_native.so", b"\x7fELF")
                for abi in runtime:
                    for library in val.INFERENCE_RUNTIME_LIBRARIES:
                        if library != drop_library:
                            zf.writestr(f"lib/{abi}/{library}", b"\x7fELFort")
                zf.writestr("res/raw/aboutlibraries.json", ab_payload)
                assets_root = REPO_ROOT / "app" / "src" / "main" / "assets"
                for asset in sorted(assets_root.rglob("*")):
                    if asset.is_file():
                        zf.write(asset, f"assets/{asset.relative_to(assets_root).as_posix()}")
                if model:
                    for entry in record["files"]:
                        name = f"{record['asset_path_in_package']}/{entry['name']}"
                        if entry["name"] == edit:
                            zf.writestr(name, (model_dir / entry["name"]).read_bytes() + b" ")
                        elif entry["name"] != drop:
                            zf.write(model_dir / entry["name"], name)
                if extra:
                    zf.writestr(f"{record['asset_path_in_package']}/{extra}", b"x")

        self.assertEqual(group["editions"], ["offline", "voice", "full"])
        self.assertNotIn("build_property", group)
        self.assertNotIn("build_property", selftest_group)

        with tempfile.TemporaryDirectory() as tmp:
            tdir = Path(tmp)
            release = tdir / "release.apk"
            build_apk(release)
            self.assertEqual(val.validate_apk_packaging(release, "offline", REPO_ROOT, sbom=None), [])
            for edition in ("voice", "full"):
                # This package has no voice assets, which is the only thing wrong with it there.
                errs = val.validate_apk_packaging(release, edition, REPO_ROOT, sbom=None)
                self.assertTrue(errs and all("Shrota voice asset" in e for e in errs), (edition, errs))

            # A package without the model, or without the runtime that runs it, is not a build of
            # Akshar: in every edition, the Strict Offline Edition included.
            plain = tdir / "plain.apk"
            build_apk(plain, model=False, runtime=())
            for edition in ("offline", "voice", "full"):
                errs = val.validate_apk_packaging(plain, edition, REPO_ROOT, sbom=None)
                for entry in record["files"]:
                    self.assertTrue(
                        any("without its recorded file" in e and e.endswith(f"/{entry['name']}") for e in errs),
                        (edition, entry["name"], errs),
                    )
                for library in val.INFERENCE_RUNTIME_LIBRARIES:
                    self.assertTrue(
                        any("missing the inference runtime library" in e and e.endswith(f"/arm64-v8a/{library}") for e in errs),
                        (edition, library, errs),
                    )

            model_only = tdir / "model-only.apk"
            build_apk(model_only, runtime=())
            errs = val.validate_apk_packaging(model_only, "offline", REPO_ROOT, sbom=None)
            self.assertEqual(len(errs), 2, errs)
            self.assertTrue(all("missing the inference runtime library" in e for e in errs), errs)

            half_runtime = tdir / "half-runtime.apk"
            build_apk(half_runtime, drop_library="libonnxruntime4j_jni.so")
            errs = val.validate_apk_packaging(half_runtime, "offline", REPO_ROOT, sbom=None)
            self.assertEqual(len(errs), 1, errs)
            self.assertIn("lib/arm64-v8a/libonnxruntime4j_jni.so", errs[0])

            # Both ARM ABIs of a universal package need the runtime; x86 may lack it (the keyboard
            # then uses its rule engine).
            one_arm = tdir / "one-arm.apk"
            build_apk(one_arm, other_abis=("armeabi-v7a", "x86_64"))
            errs = val.validate_apk_packaging(one_arm, "offline", REPO_ROOT, sbom=None)
            self.assertEqual(len(errs), 2, errs)
            self.assertTrue(all("lib/armeabi-v7a/libonnxruntime" in e for e in errs), errs)
            both_arm = tdir / "both-arm.apk"
            build_apk(both_arm, runtime=("arm64-v8a", "armeabi-v7a"), other_abis=("armeabi-v7a", "x86_64"))
            self.assertEqual(val.validate_apk_packaging(both_arm, "offline", REPO_ROOT, sbom=None), [])

            runtime_only = tdir / "runtime-only.apk"
            build_apk(runtime_only, model=False)
            errs = val.validate_apk_packaging(runtime_only, "offline", REPO_ROOT, sbom=None)
            self.assertEqual(len(errs), len(record["files"]), errs)
            self.assertTrue(all("without its recorded file" in e for e in errs), errs)

            no_licence = tdir / "no-licence.apk"
            build_apk(no_licence, drop="LICENSE")
            errs = val.validate_apk_packaging(no_licence, "offline", REPO_ROOT, sbom=None)
            self.assertEqual(len(errs), 1, errs)
            self.assertTrue("without its recorded file" in errs[0] and errs[0].endswith("/LICENSE"), errs)

            edited_model = tdir / "edited-model.apk"
            build_apk(edited_model, edit="vocab.json")
            errs = val.validate_apk_packaging(edited_model, "offline", REPO_ROOT, sbom=None)
            self.assertEqual(len(errs), 1, errs)
            self.assertTrue("vocab.json does not match the pinned upstream SHA-256" in errs[0], errs)

            uncleared = tdir / "uncleared.apk"
            build_apk(uncleared, extra="lex_ne.tsv")
            errs = val.validate_apk_packaging(uncleared, "offline", REPO_ROOT, sbom=None)
            self.assertTrue(any("forbidden asset" in e and "lex_ne.tsv" in e for e in errs), errs)
            self.assertTrue(any("without a record" in e and "lex_ne.tsv" in e for e in errs), errs)

            def sbom_of(apk: Path, edition: str = "offline", build_type: str = "release") -> dict:
                return gen.generate_android_sbom(
                    repo_root=REPO_ROOT, edition=edition, build_type=build_type, version="0.9.0-alpha.1",
                    timestamp="2026-12-25T12:00:00Z", apk_path=apk,
                )

            def model_components(bom: dict) -> list:
                return [c for c in bom["components"] if c["bom-ref"].startswith("data:transliteration-lm-v8-compact@")]

            for edition in ("offline", "voice", "full"):
                for build_type in ("debug", "release"):
                    comps = model_components(sbom_of(release, edition, build_type))
                    self.assertEqual(len(comps), 1, (edition, build_type))
            comp = model_components(sbom_of(release))[0]
            self.assertEqual(comp["licenses"], [{"license": {"id": "MIT"}}])
            self.assertEqual(comp["copyright"], "Copyright (c) 2026 Nikit Hamal")
            props = val.props_to_dict(comp)
            self.assertEqual(props["akshar:attribution"], record["attribution"])
            self.assertEqual(props["akshar:changes"], "none")
            self.assertEqual(props["akshar:editions"], "offline,voice,full")
            self.assertNotIn("akshar:build_property", props)
            self.assertEqual(props["akshar:upstream:model_revision"], record["model_repository_revision"])
            self.assertEqual(props["akshar:training_data_verified"], "false")
            self.assertEqual(
                {f["name"]: f["hashes"][0]["content"] for f in comp["components"]},
                {f["name"]: f["sha256"] for f in record["files"]},
            )

            # The reference answers of the parity self-test (debug builds only): the recorded file,
            # byte for byte, and only next to the complete model.
            def selftest_components(bom: dict) -> list:
                return [c for c in bom["components"] if c["bom-ref"].startswith("data:transliteration-parity-selftest@")]

            self.assertEqual(selftest_group["build_types"], ["debug"])
            self.assertEqual(selftest_group["editions"], ["offline", "voice", "full"])
            self.assertEqual(selftest_components(sbom_of(release)), [], "a release build must not list it")
            debug = tdir / "debug.apk"
            build_apk(debug, selftest=selftest_bytes)
            self.assertEqual(val.validate_apk_packaging(debug, "offline", REPO_ROOT, sbom=None), [])
            comps = selftest_components(sbom_of(debug, build_type="debug"))
            self.assertEqual(len(comps), 1)
            self.assertEqual(comps[0]["licenses"], [{"license": {"id": "Apache-2.0"}}])
            self.assertEqual(len(model_components(sbom_of(debug, build_type="debug"))), 1)

            alone = tdir / "selftest-alone.apk"
            build_apk(alone, model=False, selftest=selftest_bytes)
            errs = val.validate_apk_packaging(alone, "offline", REPO_ROOT, sbom=None)
            self.assertTrue(any("parity self-test without the complete transliteration model" in e for e in errs), errs)

            edited = tdir / "selftest-edited.apk"
            build_apk(edited, selftest=selftest_bytes + b" ")
            errs = val.validate_apk_packaging(edited, "offline", REPO_ROOT, sbom=None)
            self.assertTrue(any("does not match the SHA-256 of its record" in e for e in errs), errs)

            unrecorded = tdir / "selftest-unrecorded.apk"
            build_apk(unrecorded, selftest=selftest_bytes, selftest_extra="other.json")
            errs = val.validate_apk_packaging(unrecorded, "offline", REPO_ROOT, sbom=None)
            self.assertTrue(any("parity self-test file without a record" in e and "other.json" in e for e in errs), errs)

    def test_every_build_carries_the_bundled_language_model_pack_and_sbom_lists_it(self) -> None:
        prov = json.loads((REPO_ROOT / "docs" / "ASSET_PROVENANCE.json").read_text(encoding="utf-8"))
        group = next(g for g in prov["bundled_asset_groups"] if g["id"] == "akshar-nepali-lm-open-sa")
        record = group["model_record"]
        ab_payload = json.dumps({
            "libraries": [{"uniqueId": uid, "licenses": ["Apache-2.0"]} for uid in prov["required_aboutlibraries_ids"]],
            "licenses": {},
        }).encode("utf-8")

        def build_apk(target: Path, drop_lm: str = "", edit_lm: str = "", extra_lm: str = "") -> None:
            with zipfile.ZipFile(target, "w") as zf:
                zf.writestr("classes.dex", b"dex\n035\x00")
                zf.writestr("lib/arm64-v8a/libfl_native.so", b"\x7fELF")
                write_translit_model_and_runtime(zf, prov)
                zf.writestr("res/raw/aboutlibraries.json", ab_payload)
                assets_root = REPO_ROOT / "app" / "src" / "main" / "assets"
                for asset in sorted(assets_root.rglob("*")):
                    if not asset.is_file():
                        continue
                    rel = asset.relative_to(assets_root).as_posix()
                    if drop_lm and rel == f"ime/lm/ne_NP/open-sa/{drop_lm}":
                        continue
                    if edit_lm and rel == f"ime/lm/ne_NP/open-sa/{edit_lm}":
                        zf.writestr(f"assets/{rel}", asset.read_bytes() + b"x")
                    else:
                        zf.write(asset, f"assets/{rel}")
                if extra_lm:
                    zf.writestr(f"assets/ime/lm/ne_NP/open-sa/{extra_lm}", b"unrecorded")

        with tempfile.TemporaryDirectory() as tmp:
            tdir = Path(tmp)
            good = tdir / "good.apk"
            build_apk(good)
            self.assertEqual(val.validate_apk_packaging(good, "offline", REPO_ROOT, sbom=None), [])

            no_lic = tdir / "no-lic.apk"
            build_apk(no_lic, drop_lm="LICENSE")
            errs = val.validate_apk_packaging(no_lic, "offline", REPO_ROOT, sbom=None)
            self.assertTrue(any("missing bundled language model pack file" in e and e.endswith("/LICENSE") for e in errs), errs)

            edited = tdir / "edited.apk"
            build_apk(edited, edit_lm="ne-open-sa-3g-p1e-6g.aklm")
            errs = val.validate_apk_packaging(edited, "offline", REPO_ROOT, sbom=None)
            self.assertTrue(any("does not match the pinned SHA-256" in e and "ne-open-sa-3g-p1e-6g.aklm" in e for e in errs), errs)

            extra = tdir / "extra.apk"
            build_apk(extra, extra_lm="stray.aklm")
            errs = val.validate_apk_packaging(extra, "offline", REPO_ROOT, sbom=None)
            self.assertTrue(any("language model pack file without a record" in e and "stray.aklm" in e for e in errs), errs)

            for edition in ("offline", "voice", "full"):
                bom = gen.generate_android_sbom(
                    repo_root=REPO_ROOT, edition=edition, build_type="release", version="0.9.0-alpha.6",
                    timestamp="2026-12-30T12:00:00Z", apk_path=good,
                )
                comps = [c for c in bom["components"] if c["bom-ref"].startswith("data:akshar-nepali-lm-open-sa@")]
                self.assertEqual(len(comps), 1, edition)
                comp = comps[0]
                self.assertEqual(comp["licenses"], [{"license": {"id": "CC-BY-SA-4.0"}}])
                self.assertEqual(comp["version"], record["version"])
                self.assertEqual(
                    {f["name"]: f["hashes"][0]["content"] for f in comp["components"]},
                    {f["name"]: f["sha256"] for f in record["files"]},
                )


if __name__ == "__main__":
    unittest.main()
