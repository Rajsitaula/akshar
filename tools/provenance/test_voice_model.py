#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Tests of the record of the bundled voice model and of every statement derived from it.

    python3 -B -m unittest -v tools/provenance/test_voice_model.py

The first class checks this repository. The second builds a small tree in a temporary folder
(a few bytes stand in for the model) and proves that the check notices each kind of drift.
"""

from __future__ import annotations

import hashlib
import json
import sys
import tempfile
import unittest
from pathlib import Path
from typing import Dict

TOOL_DIR = Path(__file__).resolve().parent
REPO_ROOT = TOOL_DIR.parent.parent
if str(TOOL_DIR) not in sys.path:
    sys.path.insert(0, str(TOOL_DIR))
SBOM_DIR = REPO_ROOT / "tools" / "sbom"
if str(SBOM_DIR) not in sys.path:
    sys.path.insert(0, str(SBOM_DIR))

import voice_model as vm  # noqa: E402
import validate_compliance as val  # noqa: E402


def sha(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


class TestRepositoryVoiceModelRecord(unittest.TestCase):
    @classmethod
    def setUpClass(cls) -> None:
        cls.record = vm.VoiceRecord(REPO_ROOT)

    def test_every_statement_is_in_step_with_the_record(self) -> None:
        self.assertEqual(vm.check(REPO_ROOT), [])

    def test_licence_is_cc_by_4_and_the_files_are_unchanged(self) -> None:
        r = self.record
        self.assertEqual(r.licence["spdx"], "CC-BY-4.0")
        self.assertEqual(r.group["license_spdx"], "CC-BY-4.0")
        self.assertEqual(r.group["license_status"], "verified-open")
        self.assertEqual(r.rec["changes"], "none")
        self.assertTrue(all(entry["changes"] == "none" for entry in r.files))

    def test_credit_names_author_repository_licence_and_changes(self) -> None:
        credit = self.record.attribution
        for needle in (
            "Nikit Hamal",
            "https://github.com/NikitHamal/asr",
            "CC BY 4.0",
            "https://creativecommons.org/licenses/by/4.0/",
            "Changes: none.",
        ):
            self.assertIn(needle, credit)

    def test_credit_reaches_every_notice(self) -> None:
        credit = self.record.attribution
        flat = " ".join((REPO_ROOT / "NOTICE").read_text(encoding="utf-8").split())
        self.assertIn(credit, flat)
        self.assertEqual(
            (REPO_ROOT / "NOTICE").read_bytes(),
            (REPO_ROOT / "app/src/main/assets/license/notice.txt").read_bytes(),
        )
        self.assertIn(credit, (REPO_ROOT / "THIRD_PARTY_NOTICES.md").read_text(encoding="utf-8"))
        library = json.loads((REPO_ROOT / vm.MODEL_LIBRARY).read_text(encoding="utf-8"))
        self.assertIn(credit, library["description"])
        self.assertEqual(library["licenses"], [vm.LICENCE_ENTRY_ID])

    def test_in_app_licence_entry_is_the_bundled_upstream_notice(self) -> None:
        entry = json.loads((REPO_ROOT / vm.LICENCE_ENTRY).read_text(encoding="utf-8"))
        self.assertEqual(entry["hash"], vm.LICENCE_ENTRY_ID)
        self.assertEqual(entry["content"].encode("utf-8"), self.record.notice_bytes())
        self.assertIn("Creative Commons Attribution 4.0 International License", entry["content"])
        self.assertFalse((REPO_ROOT / vm.SUPERSEDED_LICENCE_ENTRY).exists())

    def test_code_and_model_are_told_apart(self) -> None:
        notice = " ".join(vm.notice_text(self.record).split())
        self.assertIn("Model files (CC BY 4.0, not Apache-2.0)", notice)
        self.assertIn("separate work from Akshar's Apache-2.0 code", notice)
        self.assertIn("Code (MIT License)", notice)
        self.assertIn("Apache-2.0", vm.block_separation(self.record))
        root_licence = json.loads((REPO_ROOT / vm.RECORD_FILE).read_text(encoding="utf-8"))["project_license_spdx"]
        self.assertEqual(root_licence, "Apache-2.0")

    def test_training_data_is_credited_with_its_licences(self) -> None:
        notice = " ".join(vm.notice_text(self.record).split())
        for needle in ("OpenSLR 54", "CC BY-SA 4.0", "FLEURS", "IndicVoices", "Google", "AI4Bharat"):
            self.assertIn(needle, notice)
        self.assertTrue((REPO_ROOT / str(self.record.rec["training_data_analysis"])).is_file())

    def test_relicensing_evidence_is_recorded(self) -> None:
        rel = self.record.relicensing
        self.assertEqual(len(str(rel["code_repository_commit"])), 40)
        self.assertEqual(len(str(rel["model_repository_commit"])), 40)
        self.assertRegex(str(rel["code_repository_commit_date_utc"]), r"^2026-12-23T\d\d:\d\d:\d\dZ$")
        self.assertIn("CC BY 4.0", str(rel["statement_on_earlier_copies"]))
        listing = json.loads(
            (REPO_ROOT / str(rel["evidence_dir"]) / "huggingface-revisions.json").read_text(encoding="utf-8")
        )
        model = self.record.file("model")
        digests = {rev["files"][str(model["name"])]["sha256"] for rev in listing["revisions"].values()}
        self.assertEqual(digests, {model["sha256"]}, "the weights must be the same file at every recorded revision")
        self.assertEqual(listing["revisions"]["licence_tag"]["licence_tag"], "cc-by-4.0")
        self.assertEqual(
            listing["revisions"]["relicensing"]["revision"], rel["model_repository_commit"],
        )

    def test_compliance_validator_reads_the_same_checksums(self) -> None:
        prov = json.loads((REPO_ROOT / vm.RECORD_FILE).read_text(encoding="utf-8"))
        pinned = val.shrota_pinned_sha256(prov)
        self.assertEqual(pinned, vm.pinned_sha256(prov))
        self.assertEqual(
            sorted(pinned),
            ["LICENSE-MODELS.md", "boundary-rules.v1.json", "cmvn.json", "model.int8.onnx", "tokenizer.json"],
        )


FIXTURE_MARKED = """# Notes

| a | b | c |
| --- | --- | --- |
| <!--voice:tpn-source-->x<!--/voice--> | <!--voice:tpn-licence-->x<!--/voice--> | <!--voice:tpn-notes-->x<!--/voice--> |

<!-- AKSHAR:VOICE-MODEL:START id="training-data" -->
<!-- AKSHAR:VOICE-MODEL:END id="training-data" -->
"""


class TestDriftIsNoticed(unittest.TestCase):
    """A small tree with the same shape as the repository; every test breaks one thing."""

    def setUp(self) -> None:
        self._tmp = tempfile.TemporaryDirectory()
        self.root = Path(self._tmp.name)
        files: Dict[str, bytes] = {
            "model.int8.onnx": b"weights",
            "tokenizer.json": b"{\"pieces\": []}",
            "cmvn.json": b"{\"mean\": []}",
            "LICENSE-MODELS.md": b"# Shrota model license: CC BY 4.0\n",
            "boundary-rules.v1.json": b"{\"schema_version\": \"boundary-rules.v1\"}",
        }
        real = json.loads((REPO_ROOT / vm.RECORD_FILE).read_text(encoding="utf-8"))
        model = json.loads(json.dumps(vm.find_group(real, vm.MODEL_GROUP)))
        rules = json.loads(json.dumps(vm.find_group(real, vm.RULES_GROUP)))
        asset_dir = model["model_record"]["asset_dir"]
        for entry in model["model_record"]["files"]:
            entry["bytes"] = len(files[entry["name"]])
            entry["sha256"] = sha(files[entry["name"]])
        rules["file_record"]["bytes"] = len(files["boundary-rules.v1.json"])
        rules["file_record"]["sha256"] = sha(files["boundary-rules.v1.json"])
        for name, data in files.items():
            self.put(f"{asset_dir}/{name}", data)
        evidence = model["model_record"]["relicensing"]["evidence_dir"]
        previous = b"# Earlier notice\n"
        self.put(model["model_record"]["relicensing"]["previous_notice_copy"], previous)
        model["model_record"]["relicensing"]["previous_notice_sha256"] = sha(previous)
        sums = "".join(
            f"{entry['sha256']}  {entry['name']}\n" for entry in model["model_record"]["files"]
        ).encode("utf-8")
        self.put(f"{evidence}/SHA256SUMS.txt", sums)
        model["model_record"]["verified_against"]["checksums_file_sha256"] = sha(sums)
        self.put(vm.RECORD_FILE, json.dumps(
            {"project_license_spdx": "Apache-2.0", "bundled_asset_groups": [rules, model]}, indent=2,
        ).encode("utf-8"))
        self.put(vm.NOTICE_TEMPLATE, f"8. Voice\n{vm.NOTICE_PLACEHOLDER}\n".encode("utf-8"))
        for name in vm.REQUIRED_MARKS:
            self.put(name, self.marked_for(name).encode("utf-8"))
        record = vm.VoiceRecord(self.root)
        for name in vm.NOTICE_FILES:
            self.put(name, f"8. Voice\n{vm.notice_text(record)}\n".encode("utf-8"))
        kotlin = [
            f'const val UPSTREAM_COMMIT = "{record.bundled_from["commit"]}"',
            f'const val LICENSE_URL = "{record.licence["upstream_notice_url"]}"',
            f'const val LICENSE_NAME = "{record.licence["short_name"]}"',
            f'const val AUTHOR = "{record.author}"',
        ]
        for entry in record.weight_files():
            kotlin.append(f'Entry("{entry["sha256"]}", {int(entry["bytes"]):_}L)')
        self.put(vm.MODEL_PACK_KT, "\n".join(kotlin).encode("utf-8"))
        self.put(vm.ABOUT_STRINGS, (
            f'<resources><string name="{vm.ABOUT_CREDIT_STRING}" translatable="false">'
            f"{record.attribution}</string></resources>"
        ).encode("utf-8"))
        vm.write(self.root)
        self.assertEqual(vm.check(self.root), [], "the fixture must start clean")

    def tearDown(self) -> None:
        self._tmp.cleanup()

    @staticmethod
    def marked_for(name: str) -> str:
        blocks, inlines = vm.REQUIRED_MARKS[name]
        lines = ["# Page", ""]
        lines.extend(f"<!--voice:{key}-->x<!--/voice-->" for key in inlines)
        for block_id in blocks:
            lines.extend([
                "", f'<!-- AKSHAR:VOICE-MODEL:START id="{block_id}" -->',
                f'<!-- AKSHAR:VOICE-MODEL:END id="{block_id}" -->',
            ])
        return "\n".join(lines) + "\n"

    def put(self, name: str, data: bytes) -> None:
        path = self.root / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(data)

    def edit(self, name: str, old: str, new: str) -> None:
        path = self.root / name
        text = path.read_text(encoding="utf-8")
        self.assertIn(old, text)
        path.write_text(text.replace(old, new, 1), encoding="utf-8")

    def assertFails(self, fragment: str) -> None:
        errors = vm.check(self.root)
        self.assertTrue(any(fragment in e for e in errors), f"expected {fragment!r} in {errors}")

    def test_changed_weights_are_noticed(self) -> None:
        record = vm.VoiceRecord(self.root)
        self.put(f"{record.asset_dir}/model.int8.onnx", b"WEIGHTS")
        self.assertFails("model.int8.onnx: SHA-256 differs from the record")

    def test_changed_licence_notice_is_noticed(self) -> None:
        record = vm.VoiceRecord(self.root)
        self.put(f"{record.asset_dir}/LICENSE-MODELS.md", b"# Some other licence, longer than before\n")
        self.assertFails("LICENSE-MODELS.md: size differs from the record")

    def test_hand_edited_library_entry_is_noticed(self) -> None:
        self.edit(vm.MODEL_LIBRARY, "Changes: none.", "Changes: quantised.")
        self.assertFails(f"{vm.MODEL_LIBRARY} is out of step with the record")

    def test_hand_edited_value_in_a_table_is_noticed(self) -> None:
        self.edit("THIRD_PARTY_NOTICES.md", "**CC BY 4.0**", "**MIT**")
        self.assertFails("THIRD_PARTY_NOTICES.md is out of step with the record")

    def test_removed_mark_is_noticed(self) -> None:
        self.put("docs/LICENSING.md", b"# Page without the block\n")
        self.assertFails("docs/LICENSING.md: the voice model block 'separation' is gone")

    def test_notice_without_the_voice_section_is_noticed(self) -> None:
        self.put("NOTICE", b"8. Voice\n   hand-written\n")
        self.assertFails("NOTICE does not hold the voice section of the record")

    def test_statement_of_the_superseded_licence_is_noticed(self) -> None:
        self.put("docs/OTHER.md", b"The model is under the Shrota Model " + b"License 1.0.\n")
        self.assertFails("docs/OTHER.md:1: still states the superseded licence name")
        self.put("docs/OTHER.md", b"The model files are not " + b"open source.\n")
        self.assertFails("docs/OTHER.md:1: still states 'not open source' said of the model files")

    def test_superseded_licence_entry_is_noticed(self) -> None:
        self.put(vm.SUPERSEDED_LICENCE_ENTRY, b"{}")
        self.assertFails("is the entry of the superseded licence")

    def test_kotlin_constant_that_differs_is_noticed(self) -> None:
        self.edit(vm.MODEL_PACK_KT, 'LICENSE_NAME = "CC BY 4.0"', 'LICENSE_NAME = "Other"')
        self.assertFails("does not state the name of the licence as the record does")

    def test_about_screen_credit_that_differs_is_noticed(self) -> None:
        self.edit(vm.ABOUT_STRINGS, "Nikit Hamal", "Someone Else")
        self.assertFails("does not state the credit")

    def test_record_that_claims_a_change_without_the_credit_saying_so_is_noticed(self) -> None:
        path = self.root / vm.RECORD_FILE
        prov = json.loads(path.read_text(encoding="utf-8"))
        vm.find_group(prov, vm.MODEL_GROUP)["model_record"]["changes"] = "fine-tuned"  # type: ignore[index]
        path.write_text(json.dumps(prov, indent=2), encoding="utf-8")
        errors = vm.check(self.root)
        self.assertTrue(any("does not state whether the files were changed" in e for e in errors), errors)
        self.assertTrue(any("disagree about 'changes'" in e for e in errors), errors)

    def test_record_with_a_licence_that_differs_from_the_group_is_noticed(self) -> None:
        path = self.root / vm.RECORD_FILE
        prov = json.loads(path.read_text(encoding="utf-8"))
        vm.find_group(prov, vm.MODEL_GROUP)["license_spdx"] = "MIT"  # type: ignore[index]
        path.write_text(json.dumps(prov, indent=2), encoding="utf-8")
        self.assertFails("license_spdx of shrota-tiny-v9-model differs")

    def test_upstream_checksum_list_that_disagrees_is_noticed(self) -> None:
        record = vm.VoiceRecord(self.root)
        self.put(f"{record.relicensing['evidence_dir']}/SHA256SUMS.txt", b"00  model.int8.onnx\n")
        self.assertFails("the upstream checksum list differs from the recorded SHA-256")
        self.assertFails("upstream's checksum list does not give the recorded SHA-256 for model.int8.onnx")

    def test_write_refuses_when_the_bytes_are_wrong(self) -> None:
        record = vm.VoiceRecord(self.root)
        self.put(f"{record.asset_dir}/cmvn.json", b"other")
        with self.assertRaises(SystemExit):
            vm.write(self.root)


if __name__ == "__main__":
    unittest.main()
