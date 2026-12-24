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
            # website/package-lock.json deduplicates cleanly to 195 unique name@version packages
            self.assertGreaterEqual(len(web_bom["components"]), 190)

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
                        "ime/dict/en_US/README_en_US.txt",
                        "ime/dict/en_US/PROVENANCE.json",
                        "ime/dict/en_US/akshar_en_v1.tsv",
                        "ime/dict/data.json",
                        "ime/emoji/akshar_emoji_ne.tsv",
                        "ime/emoji/PROVENANCE.json",
                    ):
                        zf.write(REPO_ROOT / "app" / "src" / "main" / "assets" / rel, f"assets/{rel}")
                    zf.writestr("classes.dex", b"dex\n035\x00")
                    zf.writestr("lib/arm64-v8a/libfl_native.so", b"ELF")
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


if __name__ == "__main__":
    unittest.main()
