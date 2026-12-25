#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Unit tests for Akshar F-Droid compliance validator, pure-FOSS dict mode, and repo builder."""

from __future__ import annotations

import json
import shutil
import sys
import tempfile
import unittest
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(REPO_ROOT / "tools" / "fdroid"))
sys.path.insert(0, str(REPO_ROOT / "tools" / "dict-pipeline"))

import build_dictionaries  # noqa: E402
import build_pages_repo  # noqa: E402
import validate_fdroid  # noqa: E402


class TestFdroidComplianceAndRepoBuilder(unittest.TestCase):
    def test_real_repository_passes_all_fdroid_compliance_checks(self) -> None:
        errors = validate_fdroid.validate_repo(REPO_ROOT)
        self.assertEqual(errors, [], f"F-Droid compliance errors: {errors}")

    def test_validator_catches_missing_dependencies_info_and_floris_fastlane_leak(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "app" / "src" / "main").mkdir(parents=True)
            (root / "gradle").mkdir(parents=True)
            (root / "fdroid" / "metadata").mkdir(parents=True)
            (root / ".github" / "workflows").mkdir(parents=True)
            (root / "fastlane" / "obtainium").mkdir(parents=True)

            (root / "app" / "build.gradle.kts").write_text("configure<ApplicationExtension> {}\n", encoding="utf-8")
            (root / "gradle" / "libs.versions.toml").write_text("gms = \"com.google.android.gms:play-services\"\n", encoding="utf-8")
            (root / "app" / "src" / "main" / "AndroidManifest.xml").write_text(
                '<manifest><uses-permission android:name="android.permission.INTERNET" /></manifest>',
                encoding="utf-8",
            )
            for loc in ("en-US", "ne-NP"):
                ldir = root / "fastlane" / "metadata" / "android" / loc
                (ldir / "changelogs").mkdir(parents=True)
                (ldir / "images" / "phoneScreenshots").mkdir(parents=True)
                (ldir / "title.txt").write_text("FlorisBoard\n", encoding="utf-8")
                (ldir / "short_description.txt").write_text("Has trailing dot.\n", encoding="utf-8")
                (ldir / "full_description.txt").write_text("Short", encoding="utf-8")
                (ldir / "changelogs" / "7.txt").write_text("No channel tag", encoding="utf-8")
            (root / "fastlane" / "obtainium" / "stable.json").write_text(
                '{"id":"dev.patrickgold.florisboard","url":"https://github.com/florisboard/florisboard"}',
                encoding="utf-8",
            )
            (root / "fastlane" / "obtainium" / "preview.json").write_text(
                '{"id":"org.projectakshar.keyboard","url":"https://github.com/Rajsitaula/akshar"}',
                encoding="utf-8",
            )
            (root / "fdroid" / "metadata" / "org.projectakshar.keyboard.yml").write_text("License: MIT\n", encoding="utf-8")
            (root / ".github" / "workflows" / "fdroid-repo.yml").write_text("run: fdroid init\n", encoding="utf-8")

            errs = validate_fdroid.validate_repo(root)
            joined = "\n".join(errs)
            self.assertIn("includeInApk", joined)
            self.assertIn("com.google.android.gms", joined)
            self.assertIn("android.permission.INTERNET", joined)
            self.assertIn("legacy Floris branding", joined)
            self.assertIn("must not end with punctuation", joined)
            self.assertIn("ephemeral keystore", joined)

    def test_foss_only_dictionary_mode_excludes_unknown_license_headwords_and_is_reproducible(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            tmp_path = Path(tmp)
            d1 = tmp_path / "run1"
            d2 = tmp_path / "run2"
            src_dict = REPO_ROOT / "app" / "src" / "main" / "assets" / "ime" / "dict"
            shutil.copytree(src_dict, d1)
            shutil.copytree(src_dict, d2)

            rc1 = build_dictionaries.main(["--rebuild-akd-only", "--foss-only", "--output-dir", str(d1)])
            rc2 = build_dictionaries.main(["--rebuild-akd-only", "--foss-only", "--output-dir", str(d2)])
            self.assertEqual(rc1, 0)
            self.assertEqual(rc2, 0)

            akd1 = (d1 / "ne_NP" / "akshar_ne_v1.akd").read_bytes()
            akd2 = (d2 / "ne_NP" / "akshar_ne_v1.akd").read_bytes()
            self.assertEqual(akd1, akd2, "Pure-FOSS AKD1 build must be byte-for-byte reproducible")

            prov = json.loads((d1 / "ne_NP" / "PROVENANCE.json").read_text(encoding="utf-8"))
            # What this guards: the pure-FOSS binary holds the rows of the open list and nothing else. The
            # expected number is not written here; it is read from the record of the committed lexicon
            # (lexicon_manifest in PROVENANCE.json), so a rebuild of the lexicon needs no edit of this test.
            committed = json.loads((src_dict / "ne_NP" / "PROVENANCE.json").read_text(encoding="utf-8"))
            expected_entries = committed["lexicon_manifest"]["entries"]["total"]
            open_rows = sum(
                1
                for line in (d1 / "ne_NP" / "akshar_ne_v1.tsv").read_text(encoding="utf-8").split("\n")
                if line and not line.startswith("#")
            )
            self.assertEqual(open_rows, expected_entries)
            self.assertEqual(prov["outputs"]["akshar_ne_v1.akd"]["entries"], open_rows)
            self.assertEqual(
                akd1,
                (src_dict / "ne_NP" / "akshar_ne_v1.akd").read_bytes(),
                "The committed binary lexicon must be the pure-FOSS build, byte for byte",
            )
            self.assertTrue(prov["outputs"]["akshar_ne_v1.akd"]["foss_only"])
            self.assertNotIn("headword_only_vocabulary", prov["extended_akd_sources"])
            self.assertTrue(prov["extended_akd_sources"]["foss_only"])
            self.assertIn(
                "extended_definition_words.txt.gz",
                prov["extended_akd_sources"]["excluded_unknown_license_sources"],
            )
            self.assertEqual(prov["extended_akd_sources"]["independent_corpus_calibration"]["license"], "CC-BY-4.0")

    def test_release_channel_classification_and_landing_page_rendering(self) -> None:
        self.assertEqual(build_pages_repo.classify_release_channel("0.7.0-alpha.1"), "Alpha")
        self.assertEqual(build_pages_repo.classify_release_channel("0.8.0-beta.2"), "Beta")
        self.assertEqual(build_pages_repo.classify_release_channel("1.0.0-rc.1"), "Beta")
        self.assertEqual(build_pages_repo.classify_release_channel("1.0.0"), "Stable")

        fp = "AB" * 32
        html_doc = build_pages_repo.render_landing_html(
            repo_url="https://rajsitaula.github.io/akshar/fdroid/repo",
            fingerprint_hex=fp,
            releases=[
                {
                    "tag": "v0.7.0-alpha.1",
                    "version": "0.7.0-alpha.1",
                    "channel": "Alpha",
                    "filename": "akshar-v0.7.0-alpha.1-offline-release.apk",
                    "sha256": "3b0444b711404f13be0af859d0b9a381a424ac168e4809c4bf4253b288d3c01f",
                }
            ],
        )
        self.assertIn("fdroidrepos://rajsitaula.github.io/akshar/fdroid/repo?fingerprint=" + fp, html_doc)
        self.assertIn("AB:AB:AB", html_doc)
        self.assertIn("Alpha", html_doc)
        self.assertIn("org.projectakshar.keyboard", html_doc)

    def test_strict_offline_asset_is_found_under_both_naming_schemes_and_nothing_else_is(self) -> None:
        pattern = build_pages_repo.OFFLINE_RELEASE_APK_RE
        # Releases up to v0.8.0-alpha.1 and releases from v0.9.0-alpha.1: the version is read from the name.
        accepted = {
            "akshar-v0.7.0-alpha.1-offline-release.apk": "0.7.0-alpha.1",
            "akshar-v0.8.0-alpha.1-offline-release.apk": "0.8.0-alpha.1",
            "akshar-v0.9.0-alpha.1-offline.apk": "0.9.0-alpha.1",
            "akshar-v0.9.0-beta.2-offline.apk": "0.9.0-beta.2",
            "akshar-v1.0.0-rc.1-offline.apk": "1.0.0-rc.1",
            "akshar-v1.0.0-offline.apk": "1.0.0",
            "akshar-v1.0.0-offline-release.apk": "1.0.0",
        }
        for name, version in accepted.items():
            match = pattern.match(name)
            self.assertIsNotNone(match, name)
            self.assertEqual(match.group(1), version, name)
        # The other editions, debug fallbacks, SBOMs and near misses are never indexed.
        refused = [
            "akshar-v0.9.0-alpha.1-offline-complete.apk",
            "akshar-v0.9.0-alpha.1-full.apk",
            "akshar-v0.8.0-alpha.1-full-release.apk",
            "akshar-v0.9.0-alpha.1-voice-release.apk",
            "akshar-v0.9.0-alpha.1-offline-debug.apk",
            "akshar-v0.9.0-alpha.1-offline-complete-debug.apk",
            "akshar-v1.0.0-offline-complete.apk",
            "akshar-v1.0.0-offline-foss-release.apk",
            "akshar-v0.9.0-alpha.1-offline-release.cdx.json",
            "akshar-v0.9.0-alpha.1-offline.apk.idsig",
            "akshar-0.9.0-alpha.1-offline.apk",
            "xakshar-v0.9.0-alpha.1-offline.apk",
        ]
        for name in refused:
            self.assertIsNone(pattern.match(name), name)
        # One release carries exactly one Strict Offline asset under either scheme.
        new_release = [
            "akshar-v0.9.0-alpha.1-offline.apk",
            "akshar-v0.9.0-alpha.1-offline-complete.apk",
            "akshar-v0.9.0-alpha.1-full.apk",
            "SHA256SUMS.txt",
        ]
        old_release = [
            "akshar-v0.8.0-alpha.1-offline-release.apk",
            "akshar-v0.8.0-alpha.1-full-release.apk",
            "SHA256SUMS.txt",
        ]
        self.assertEqual([n for n in new_release if pattern.match(n)], ["akshar-v0.9.0-alpha.1-offline.apk"])
        self.assertEqual([n for n in old_release if pattern.match(n)], ["akshar-v0.8.0-alpha.1-offline-release.apk"])

    def test_signer_and_keytool_fingerprint_extractors_and_config_generation(self) -> None:
        digest = "9898bf7225c766e4cc0a8e6ee5557b43e86a564c469210f85fdc2e2f271b7db9"
        std_out = (
            "Verifies\n"
            "Number of signers: 1\n"
            f"Signer #1 certificate SHA-256 digest: {digest}\n"
            "Signer #1 public key SHA-256 digest: 72f2df4424ec7ddea5fbee976647c583b09a28537155bc76fc9a77dd4f544783\n"
        )
        self.assertEqual(build_pages_repo.extract_signer_cert_sha256(std_out), digest)

        # Build-tools 37+ hybrid/classical prefix variant and colon-separated digest
        colon_digest = build_pages_repo.format_colon_fingerprint(digest)
        v37_out = f"Signer #1 (classical) certificate SHA-256 digest: {colon_digest}\n"
        self.assertEqual(build_pages_repo.extract_signer_cert_sha256(v37_out), digest)

        # Must never mistakenly match public key SHA-256 digest alone
        pubkey_only = "Signer #1 public key SHA-256 digest: 72f2df4424ec7ddea5fbee976647c583b09a28537155bc76fc9a77dd4f544783\n"
        self.assertIsNone(build_pages_repo.extract_signer_cert_sha256(pubkey_only))

        keytool_out = f"Certificate fingerprints:\n\t SHA1: 00\n\t SHA256: {colon_digest}\n"
        self.assertEqual(build_pages_repo.extract_keytool_sha256(keytool_out), digest.upper())
        keytool_dash = f"\t SHA-256: {colon_digest}\n"
        self.assertEqual(build_pages_repo.extract_keytool_sha256(keytool_dash), digest.upper())

        with tempfile.TemporaryDirectory() as tmp:
            work = Path(tmp)
            cfg = build_pages_repo.write_fdroid_config(
                work_dir=work,
                repo_url="https://rajsitaula.github.io/akshar/fdroid/repo",
                keystore_path=work / "repo.p12",
                key_alias="akshar-fdroid-repo",
                store_pass='p@ss:"word',
                key_pass="key:pass",
                apksigner_bin="/sdk/build-tools/36.0.0/apksigner",
            )
            txt = cfg.read_text(encoding="utf-8")
            self.assertIn("archive_older: 0", txt)
            self.assertIn("make_current_version_link: false", txt)
            self.assertIn('apksigner: "/sdk/build-tools/36.0.0/apksigner"', txt)
            self.assertEqual(cfg.stat().st_mode & 0o777, 0o600)

    def test_keystore_classification_and_secret_redaction(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            t = Path(tmp)
            p12 = t / "test.p12"
            p12.write_bytes(b"\x30\x82\x0a\x00" + b"\x00" * 40)
            self.assertEqual(build_pages_repo.classify_keystore_file(p12), "PKCS12/DER")

            jks = t / "test.jks"
            jks.write_bytes(b"\xfe\xed\xfe\xed" + b"\x00" * 40)
            self.assertEqual(build_pages_repo.classify_keystore_file(jks), "JKS")

            txt = t / "bad.p12"
            txt.write_text("base64: invalid option -- w\n", encoding="utf-8")
            self.assertIn("ASCII text", build_pages_repo.classify_keystore_file(txt))

            self.assertEqual(
                build_pages_repo._redact_secrets("bad pass secret123 for myalias", ["secret123", "myalias"]),
                "bad pass *** for ***",
            )

    def test_resolve_store_password_falls_back_to_key_password_and_trims(self) -> None:
        import os
        from unittest import mock

        with tempfile.TemporaryDirectory() as tmp:
            t = Path(tmp)
            fake = t / "keytool"
            # Fake keytool: succeeds only when the env password equals "right-pass".
            fake.write_text(
                '#!/bin/sh\n[ "$AKSHAR_FDROID_STOREPASS" = "right-pass" ] && exit 0\n'
                'echo "keytool error: java.io.IOException: keystore password was incorrect" >&2; exit 1\n',
                encoding="utf-8",
            )
            fake.chmod(0o755)
            ks = t / "ks.p12"
            ks.write_bytes(b"\x30" + b"\x00" * 64)
            with mock.patch.dict(os.environ, {"PATH": f"{t}:{os.environ.get('PATH', '')}"}):
                resolve = build_pages_repo.resolve_store_password
                self.assertEqual(resolve(ks, "right-pass", "other"), "right-pass")
                # Swapped / PKCS12-ignored keypass: key password is the real store password.
                self.assertEqual(resolve(ks, "wrong", "right-pass"), "right-pass")
                # Pasted with surrounding whitespace.
                self.assertEqual(resolve(ks, "  right-pass ", "wrong"), "right-pass")
                self.assertIsNone(resolve(ks, "wrong", "also-wrong"))


if __name__ == "__main__":
    unittest.main()
