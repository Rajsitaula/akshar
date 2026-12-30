#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Tests of the record of the bundled Nepali word language model pack and derived statements.

    python3 -B -m unittest -v tools/provenance/test_language_model.py
"""

from __future__ import annotations

import hashlib
import json
import sys
import tempfile
import unittest
from pathlib import Path

TOOL_DIR = Path(__file__).resolve().parent
REPO_ROOT = TOOL_DIR.parent.parent
if str(TOOL_DIR) not in sys.path:
    sys.path.insert(0, str(TOOL_DIR))
SBOM_DIR = REPO_ROOT / "tools" / "sbom"
if str(SBOM_DIR) not in sys.path:
    sys.path.insert(0, str(SBOM_DIR))

import language_model as lm  # noqa: E402
import validate_compliance as val  # noqa: E402


def sha(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


class TestRepositoryLanguageModelRecord(unittest.TestCase):
    @classmethod
    def setUpClass(cls) -> None:
        cls.record = lm.LanguageModelRecord(REPO_ROOT)

    def test_every_statement_is_in_step_with_the_record(self) -> None:
        self.assertEqual(lm.check(REPO_ROOT), [])

    def test_pack_is_separately_licensed_cc_by_sa_4_0_with_valid_vocab_and_sources(self) -> None:
        r = self.record
        self.assertEqual(r.pack_id, "open-sa")
        self.assertEqual(r.licence["spdx"], "CC-BY-SA-4.0")
        self.assertEqual(r.group["license_spdx"], "CC-BY-SA-4.0")
        self.assertEqual(r.group["distribution_class"], "pack")
        self.assertEqual(r.group["editions"], ["offline", "voice", "full"])
        self.assertGreaterEqual(int(r.stats["vocab_size"]), lm.MIN_VOCAB_SIZE)
        self.assertEqual(
            sorted(str(s["id"]) for s in r.sources),
            ["openslr54-transcripts", "wikimedia-newiki", "wikimedia-newikibooks"],
        )
        for src in r.sources:
            self.assertEqual(src["licence_spdx"], "CC-BY-SA-4.0")

    def test_only_recorded_files_lie_in_pack_folder(self) -> None:
        r = self.record
        folder = REPO_ROOT / r.asset_dir
        self.assertEqual(
            sorted(p.name for p in folder.iterdir()),
            ["LICENSE", "PACK.json", "ne-open-sa-3g-p1e-6g.aklm"],
        )

    def test_attribution_reaches_notice_and_aboutlibraries(self) -> None:
        credit = self.record.attribution
        flat_notice = " ".join((REPO_ROOT / "NOTICE").read_text(encoding="utf-8").split())
        self.assertIn(credit, flat_notice)
        self.assertEqual(
            (REPO_ROOT / "NOTICE").read_bytes(),
            (REPO_ROOT / "app/src/main/assets/license/notice.txt").read_bytes(),
        )
        self.assertIn(credit, (REPO_ROOT / "THIRD_PARTY_NOTICES.md").read_text(encoding="utf-8"))
        lib = json.loads((REPO_ROOT / lm.MODEL_LIBRARY).read_text(encoding="utf-8"))
        self.assertIn(credit, lib["description"])
        self.assertEqual(lib["licenses"], [lm.LICENCE_ENTRY_ID])
        lic = json.loads((REPO_ROOT / lm.LICENCE_ENTRY).read_text(encoding="utf-8"))
        self.assertEqual(lic["content"], (REPO_ROOT / self.record.asset_dir / "LICENSE").read_text(encoding="utf-8"))


class TestLanguageModelDriftDetection(unittest.TestCase):
    """Builds a minimal synthetic tree and proves check() detects every kind of drift."""

    def _build_tree(self, root: Path) -> None:
        pack_dir = root / "app/src/main/assets/ime/lm/ne_NP/open-sa"
        pack_dir.mkdir(parents=True, exist_ok=True)
        model_bytes = b"AKLM-synthetic-test-model-bytes"
        lic_bytes = b"Creative Commons Attribution-ShareAlike 4.0 International Public License\n"
        sources = [
            {
                "id": "wikimedia-newiki",
                "url": "https://dumps.wikimedia.org/newiki/",
                "licence": "CC BY-SA 4.0",
                "licence_spdx": "CC-BY-SA-4.0",
                "attribution": "Nepali Wikipedia contributors (CC BY-SA 4.0).",
                "file": "newiki.xml.bz2",
                "sha256": "a" * 64,
                "date": "2026-12-24",
            }
        ]
        attribution = "Akshar Nepali language model, pack open-sa. Derived from: Nepali Wikipedia contributors (CC BY-SA 4.0)."
        pack_json = {
            "id": "open-sa",
            "component": "language-model",
            "version": "0.1.0",
            "class": "pack",
            "licence_spdx": "CC-BY-SA-4.0",
            "licence_file": "LICENSE",
            "licence_file_sha256": sha(lic_bytes),
            "attribution": attribution,
            "sources": sources,
            "files": [
                {
                    "file": "test.aklm",
                    "sha256": sha(model_bytes),
                    "size_bytes": len(model_bytes),
                    "order": 3,
                    "vocab_size": 60000,
                    "ngrams": [60000, 10000, 2000],
                    "reconstruction_guard": {
                        "reconstruction_test": {
                            "top_1": {"passed": True, "spans_recovered_from_one_document": 0}
                        }
                    },
                }
            ],
        }
        pack_bytes = (json.dumps(pack_json, indent=2) + "\n").encode("utf-8")
        (pack_dir / "test.aklm").write_bytes(model_bytes)
        (pack_dir / "LICENSE").write_bytes(lic_bytes)
        (pack_dir / "PACK.json").write_bytes(pack_bytes)

        prov = {
            "required_aboutlibraries_ids": [lm.MODEL_GROUP],
            "bundled_asset_groups": [
                {
                    "id": lm.MODEL_GROUP,
                    "name": "Test LM",
                    "asset_globs": [
                        "ime/lm/ne_NP/open-sa/test.aklm",
                        "ime/lm/ne_NP/open-sa/PACK.json",
                        "ime/lm/ne_NP/open-sa/LICENSE",
                    ],
                    "license_spdx": "CC-BY-SA-4.0",
                    "distribution_class": "pack",
                    "editions": ["offline", "voice", "full"],
                    "aboutlibraries_id": lm.MODEL_GROUP,
                    "model_record": {
                        "schema": lm.SCHEMA,
                        "pack_id": "open-sa",
                        "display_name": "Akshar Nepali Word Language Model (open-sa pack)",
                        "version": "0.1.0",
                        "asset_dir": "app/src/main/assets/ime/lm/ne_NP/open-sa",
                        "asset_path_in_package": "assets/ime/lm/ne_NP/open-sa",
                        "licence": {
                            "spdx": "CC-BY-SA-4.0",
                            "name": "Creative Commons Attribution-ShareAlike 4.0 International License",
                            "short_name": "CC BY-SA 4.0",
                            "url": "https://creativecommons.org/licenses/by-sa/4.0/",
                            "legal_code_url": "https://creativecommons.org/licenses/by-sa/4.0/legalcode",
                            "licence_file": "LICENSE",
                        },
                        "attribution": attribution,
                        "changes": "Statistical model.",
                        "separation": "Separate pack.",
                        "model_stats": {"order": 3, "vocab_size": 60000, "ngrams": [60000, 10000, 2000]},
                        "sources": sources,
                        "files": [
                            {"name": "test.aklm", "role": "model", "label": "Model", "bytes": len(model_bytes), "sha256": sha(model_bytes), "changes": "derived"},
                            {"name": "PACK.json", "role": "manifest", "label": "Manifest", "bytes": len(pack_bytes), "sha256": sha(pack_bytes), "changes": "generated"},
                            {"name": "LICENSE", "role": "licence-notice", "label": "Licence", "bytes": len(lic_bytes), "sha256": sha(lic_bytes), "changes": "none"},
                        ],
                        "privacy_audit": {
                            "vocabulary_words_with_digits": 0,
                            "vocabulary_words_with_latin_or_url_or_email": 0,
                            "meta_emails_or_phones": 0,
                            "stored_person_name_pair_ngrams": 0,
                            "stored_honorific_followed_ngrams": 0,
                            "stored_unigrams_count_le_1": 0,
                            "stored_bigrams_count_le_1": 0,
                            "stored_trigrams_count_le_1": 0,
                            "reconstruction_test_passed": True,
                            "reconstruction_spans_from_one_document": 0,
                        },
                    },
                }
            ],
        }
        (root / "docs").mkdir(parents=True, exist_ok=True)
        (root / lm.RECORD_FILE).write_text(json.dumps(prov, indent=2) + "\n", encoding="utf-8")
        (root / "tools/provenance/templates").mkdir(parents=True, exist_ok=True)
        (root / lm.NOTICE_TEMPLATE).write_text(f"Header\n{lm.NOTICE_PLACEHOLDER}\n", encoding="utf-8")
        (root / "app").mkdir(parents=True, exist_ok=True)
        (root / lm.GRADLE_FILE).write_text('androidResources { noCompress += "aklm" }\n', encoding="utf-8")
        (root / lm.GITATTRIBUTES).write_text("app/src/main/assets/ime/lm/ne_NP/open-sa/* -text\n", encoding="utf-8")
        (root / "THIRD_PARTY_NOTICES.md").write_text(
            "<!--lm:tpn-source-->x<!--/lm--> <!--lm:tpn-licence-->x<!--/lm--> <!--lm:tpn-notes-->x<!--/lm-->\n"
            '<!-- AKSHAR:LANGUAGE-MODEL:START id="sources" -->\nx\n<!-- AKSHAR:LANGUAGE-MODEL:END id="sources" -->\n',
            encoding="utf-8",
        )
        (root / "docs/LICENSING.md").write_text(
            '<!-- AKSHAR:LANGUAGE-MODEL:START id="separation" -->\nx\n<!-- AKSHAR:LANGUAGE-MODEL:END id="separation" -->\n',
            encoding="utf-8",
        )
        (root / "wiki").mkdir(parents=True, exist_ok=True)
        (root / "wiki/Licensing.md").write_text(
            "<!--lm:tpn-source-->x<!--/lm--> <!--lm:tpn-licence-->x<!--/lm--> <!--lm:wiki-notes-->x<!--/lm-->\n",
            encoding="utf-8",
        )

        # Write derived files and NOTICE
        rec = lm.LanguageModelRecord(root)
        notice_body = f"Header\n{lm.notice_text(rec)}\n"
        (root / "NOTICE").write_text(notice_body, encoding="utf-8")
        (root / "app/src/main/assets/license").mkdir(parents=True, exist_ok=True)
        (root / "app/src/main/assets/license/notice.txt").write_text(notice_body, encoding="utf-8")
        rc = lm.run(root, check_only=False, out=lambda _: None)
        self.assertEqual(rc, 0)

    def test_detects_modified_model_and_stray_file_and_missing_nocompress(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            self._build_tree(root)
            self.assertEqual(lm.check(root), [])

            # Tamper with model bytes
            model_path = root / "app/src/main/assets/ime/lm/ne_NP/open-sa/test.aklm"
            orig = model_path.read_bytes()
            model_path.write_bytes(orig + b"!")
            errs = lm.check(root)
            self.assertTrue(any("size differs" in e for e in errs), errs)
            self.assertTrue(any("SHA-256 differs" in e for e in errs), errs)
            model_path.write_bytes(orig)

            # Stray file in pack dir
            stray = root / "app/src/main/assets/ime/lm/ne_NP/open-sa/extra.bin"
            stray.write_bytes(b"oops")
            errs = lm.check(root)
            self.assertTrue(any("not a file of the record" in e for e in errs), errs)
            stray.unlink()

            # Missing noCompress
            (root / lm.GRADLE_FILE).write_text("androidResources {}\n", encoding="utf-8")
            errs = lm.check(root)
            self.assertTrue(any('noCompress += "aklm"' in e for e in errs), errs)


if __name__ == "__main__":
    unittest.main()
