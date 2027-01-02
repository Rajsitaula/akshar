#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Tests of the record of the bundled transliteration model and of every statement derived from it.

    python3 -B -m unittest -v tools/provenance/test_translit_model.py

The first class checks this repository. The second builds a small tree in a temporary folder
(a few bytes stand in for the model) and proves that the check notices each kind of drift.
No test uses the network: the download of ``--fetch`` is replaced by a function.
"""

from __future__ import annotations

import hashlib
import json
import sys
import tempfile
import unittest
from pathlib import Path
from typing import Dict, List

TOOL_DIR = Path(__file__).resolve().parent
REPO_ROOT = TOOL_DIR.parent.parent
if str(TOOL_DIR) not in sys.path:
    sys.path.insert(0, str(TOOL_DIR))
SBOM_DIR = REPO_ROOT / "tools" / "sbom"
if str(SBOM_DIR) not in sys.path:
    sys.path.insert(0, str(SBOM_DIR))

import translit_model as tm  # noqa: E402
import validate_compliance as val  # noqa: E402
import voice_model as vm  # noqa: E402


def sha(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


class TestRepositoryTranslitModelRecord(unittest.TestCase):
    @classmethod
    def setUpClass(cls) -> None:
        cls.record = tm.TranslitRecord(REPO_ROOT)

    def test_every_statement_is_in_step_with_the_record(self) -> None:
        self.assertEqual(tm.check(REPO_ROOT), [])

    def test_licence_is_mit_and_the_files_are_unchanged(self) -> None:
        r = self.record
        self.assertEqual(r.licence["spdx"], "MIT")
        self.assertEqual(r.group["license_spdx"], "MIT")
        self.assertEqual(r.group["distribution_class"], "production")
        self.assertEqual(r.rec["changes"], "none")
        self.assertTrue(all(entry["changes"] == "none" for entry in r.files))

    def test_only_the_default_profile_and_the_licence_text_are_bundled(self) -> None:
        r = self.record
        self.assertEqual(
            sorted(str(entry["name"]) for entry in r.files),
            ["LICENSE", "config.json", "decoder.int8.onnx", "encoder.int8.onnx", "vocab.json"],
        )
        folder = REPO_ROOT / r.asset_dir
        self.assertEqual(sorted(p.name for p in folder.iterdir()), sorted(str(e["name"]) for e in r.files))
        for entry in r.model_files():
            self.assertTrue(str(entry["upstream_path"]).startswith(f"{r.profile}/"), entry["upstream_path"])

    def test_the_group_is_in_every_edition_and_no_build_property_decides_it(self) -> None:
        group = self.record.group
        self.assertEqual(group["editions"], ["offline", "voice", "full"])
        self.assertNotIn("build_property", group)
        self.assertNotIn("editions_with_build_property", group)
        for text in (tm.notice_text(self.record), tm.render_model_library(self.record)):
            self.assertIn("every edition (Strict Offline, Offline Complete and Full)", " ".join(text.split()))
            self.assertNotIn("akshar.neural", text)
            self.assertNotIn("neural builds only", text)

    def test_credit_names_author_repository_copyright_licence_and_changes(self) -> None:
        credit = self.record.attribution
        for needle in (
            "Nikit Hamal",
            "https://huggingface.co/NikitHamal/transliteration-lm",
            "Copyright (c) 2026 Nikit Hamal",
            "MIT License",
            "Changes: none.",
        ):
            self.assertIn(needle, credit)
        self.assertNotIn("powered by", credit.lower())

    def test_credit_reaches_every_notice_and_the_about_screen(self) -> None:
        credit = self.record.attribution
        flat = " ".join((REPO_ROOT / "NOTICE").read_text(encoding="utf-8").split())
        self.assertIn(credit, flat)
        self.assertEqual(
            (REPO_ROOT / "NOTICE").read_bytes(),
            (REPO_ROOT / "app/src/main/assets/license/notice.txt").read_bytes(),
        )
        self.assertIn(credit, (REPO_ROOT / "THIRD_PARTY_NOTICES.md").read_text(encoding="utf-8"))
        library = json.loads((REPO_ROOT / tm.MODEL_LIBRARY).read_text(encoding="utf-8"))
        self.assertIn(credit, library["description"])
        self.assertIn(credit, (REPO_ROOT / tm.ABOUT_STRINGS).read_text(encoding="utf-8"))

    def test_in_app_licence_entry_is_the_bundled_upstream_licence_text(self) -> None:
        entry = json.loads((REPO_ROOT / tm.LICENCE_ENTRY).read_text(encoding="utf-8"))
        library = json.loads((REPO_ROOT / tm.MODEL_LIBRARY).read_text(encoding="utf-8"))
        self.assertEqual(library["licenses"], [entry["hash"]])
        self.assertEqual(entry["content"].encode("utf-8"), self.record.notice_bytes())
        self.assertIn("Copyright (c) 2026 Nikit Hamal", entry["content"])
        self.assertIn("Permission is hereby granted, free of charge", entry["content"])

    def test_the_licence_text_is_written_into_the_third_party_notices(self) -> None:
        text = (REPO_ROOT / "THIRD_PARTY_NOTICES.md").read_text(encoding="utf-8")
        self.assertIn(self.record.notice_bytes().decode("utf-8").rstrip("\n"), text)

    def test_training_data_is_stated_as_unknown(self) -> None:
        training = self.record.training
        self.assertIs(training["verified"], False)
        self.assertIs(training["stated_by_upstream"], False)
        notice = " ".join((REPO_ROOT / "NOTICE").read_text(encoding="utf-8").split())
        self.assertIn("not stated by upstream (not verified)", notice)

    def test_the_checksums_match_the_saved_listing_and_upstreams_own_list(self) -> None:
        r = self.record
        self.assertIn("Akshar's own", str(r.checksums["statement"]))
        self.assertEqual(r.checksums["listed_by_upstream"], [e["upstream_path"] for e in r.model_files()])
        sums = REPO_ROOT / str(r.checksums["evidence_dir"]) / str(r.checksums["upstream_checksums_file"])
        rows = dict(reversed(line.split()) for line in sums.read_text("utf-8").splitlines() if line.strip())
        for entry in r.model_files():
            self.assertEqual(rows[str(entry["upstream_path"])], entry["sha256"], entry["name"])
        listing = json.loads(
            (REPO_ROOT / str(r.checksums["evidence_dir"]) / str(r.checksums["listing_file"])).read_text("utf-8")
        )
        self.assertEqual(listing["sha"], r.revision)
        by_path = {s["rfilename"]: s for s in listing["siblings"]}
        for entry in r.files:
            listed = by_path[str(entry["upstream_path"])]
            if "lfs" in listed:
                self.assertEqual(listed["lfs"]["sha256"], entry["sha256"], entry["name"])
            else:
                self.assertEqual(listed["blobId"], entry["git_blob_id"], entry["name"])

    def test_uncleared_upstream_files_are_named_forbidden_and_absent(self) -> None:
        prov = self.record.prov
        for name in ("lex_ne.tsv", "lex_hi.tsv", "subword_lm.tsv", "ctx_vocab.txt", "ctx.int8.onnx", "direct_ne.tsv",
                     "freq_ne.bin"):
            self.assertIn(f"**/{name}", prov["forbidden_asset_globs"])
            self.assertTrue(val.match_any_glob(f"ime/translit/tlm-v11/{name}", prov["forbidden_asset_globs"]))
        self.assertTrue(val.match_any_glob("ime/translit/x/model.q8_0.gguf", prov["forbidden_asset_globs"]))
        self.assertEqual(tm.uncleared_errors(self.record), [])

    def test_compliance_validator_reads_the_same_checksums_and_keeps_the_models_apart(self) -> None:
        prov = self.record.prov
        pinned = val.translit_apk_entries(prov)
        self.assertEqual(
            pinned,
            {f"{self.record.package_dir}/{entry['name']}": entry["sha256"] for entry in self.record.files},
        )
        self.assertEqual(val.shrota_pinned_sha256(prov), vm.pinned_sha256(prov))
        self.assertFalse(set(val.shrota_pinned_sha256(prov)) & {str(e["name"]) for e in self.record.files})

    def test_download_addresses_are_pinned_to_the_revision(self) -> None:
        r = self.record
        for entry in r.files:
            url = r.download_url(entry)
            self.assertTrue(url.startswith(f"{r.model_repo}/resolve/{r.revision}/"), url)
        self.assertEqual(
            r.download_url(r.file("encoder")),
            f"https://huggingface.co/NikitHamal/transliteration-lm/resolve/{r.revision}/standard/encoder.int8.onnx",
        )


class TestApkRuleOfTheComplianceValidator(unittest.TestCase):
    """The rule for built packages, with made-up bytes: every package holds the whole recorded model."""

    def setUp(self) -> None:
        self.files = {"a.onnx": b"encoder", "LICENSE": b"MIT License\n"}
        self.prov = {"bundled_asset_groups": [{
            "id": "m",
            "model_record": {
                "schema": val.TRANSLIT_MODEL_SCHEMA,
                "asset_path_in_package": "assets/ime/translit/m",
                "files": [{"name": name, "sha256": sha(data)} for name, data in self.files.items()],
            },
        }]}

    def run_rule(self, edition: str, package: Dict[str, bytes]) -> List[str]:
        return val.validate_translit_model_in_apk(edition, set(package), lambda name: package[name], self.prov)

    def whole(self) -> Dict[str, bytes]:
        return {f"assets/ime/translit/m/{name}": data for name, data in self.files.items()}

    def test_a_package_without_the_model_is_refused_in_every_edition(self) -> None:
        for edition in ("offline", "voice", "full"):
            errors = self.run_rule(edition, {"assets/license/notice.txt": b"n"})
            self.assertEqual(len(errors), len(self.files), edition)
            self.assertTrue(all("without its recorded file" in error for error in errors), errors)

    def test_a_package_with_the_whole_model_is_clean(self) -> None:
        self.assertEqual(self.run_rule("voice", self.whole()), [])

    def test_a_model_without_its_licence_text_is_refused(self) -> None:
        package = self.whole()
        del package["assets/ime/translit/m/LICENSE"]
        errors = self.run_rule("voice", package)
        self.assertEqual(len(errors), 1)
        self.assertIn("without its recorded file: assets/ime/translit/m/LICENSE", errors[0])

    def test_a_changed_byte_is_refused(self) -> None:
        package = self.whole()
        package["assets/ime/translit/m/a.onnx"] += b"\0"
        errors = self.run_rule("offline", package)
        self.assertEqual(len(errors), 1)
        self.assertIn("does not match the pinned upstream SHA-256", errors[0])

    def test_a_file_without_a_record_is_refused(self) -> None:
        package = self.whole()
        package["assets/ime/translit/m/lex_ne.tsv"] = b"x"
        package["assets/ime/translit/other/encoder.int8.onnx"] = b"y"
        errors = self.run_rule("full", package)
        self.assertEqual(len(errors), 2)
        self.assertTrue(all("without a record" in error for error in errors))


FIXTURE_MARKED = """# Notes

| a | b | c |
| --- | --- | --- |
| <!--translit:tpn-source-->x<!--/translit--> | <!--translit:tpn-licence-->x<!--/translit--> | <!--translit:KEY-->x<!--/translit--> |

<!-- AKSHAR:TRANSLIT-MODEL:START id="files" -->
<!-- AKSHAR:TRANSLIT-MODEL:END id="files" -->

<!-- AKSHAR:TRANSLIT-MODEL:START id="not-bundled" -->
<!-- AKSHAR:TRANSLIT-MODEL:END id="not-bundled" -->

<!-- AKSHAR:TRANSLIT-MODEL:START id="separation" -->
<!-- AKSHAR:TRANSLIT-MODEL:END id="separation" -->

<!-- AKSHAR:TRANSLIT-MODEL:START id="licence-text" -->
<!-- AKSHAR:TRANSLIT-MODEL:END id="licence-text" -->
"""


class TestDriftIsNoticed(unittest.TestCase):
    """A small tree with the same shape as the repository; every test breaks one thing."""

    def setUp(self) -> None:
        self._tmp = tempfile.TemporaryDirectory()
        self.root = Path(self._tmp.name)
        self.files: Dict[str, bytes] = {
            "encoder.int8.onnx": b"encoder weights",
            "decoder.int8.onnx": b"decoder weights",
            "vocab.json": b"{\"src\": [], \"tgt\": []}",
            "config.json": b"{\"max_src\": 34}",
            "LICENSE": b"MIT License\n\nCopyright (c) 2026 Nikit Hamal\n\nPermission is hereby granted.\n",
        }
        real = json.loads((REPO_ROOT / tm.RECORD_FILE).read_text(encoding="utf-8"))
        group = json.loads(json.dumps(tm.voice_model.find_group(real, tm.MODEL_GROUP)))
        rec = group["model_record"]
        self.asset_dir = rec["asset_dir"]
        siblings = []
        for entry in rec["files"]:
            data = self.files[entry["name"]]
            entry["bytes"] = len(data)
            entry["sha256"] = sha(data)
            sibling = {"rfilename": entry["upstream_path"], "size": len(data)}
            if entry["checksum_source"] == "huggingface-lfs-sha256":
                sibling["lfs"] = {"sha256": sha(data), "size": len(data)}
                sibling["blobId"] = "0" * 40
            else:
                entry["git_blob_id"] = tm.git_blob_id(data)
                sibling["blobId"] = tm.git_blob_id(data)
            siblings.append(sibling)
            self.put(f"{self.asset_dir}/{entry['name']}", data)
        evidence = rec["checksums"]["evidence_dir"]
        listing = json.dumps({
            "sha": rec["model_repository_revision"], "cardData": {"license": "mit"}, "siblings": siblings,
        }).encode("utf-8")
        card = b"---\nlicense: mit\n---\n# TransliterationLM\n"
        sums = "".join(f"{e['sha256']}  {e['upstream_path']}\n" for e in rec["files"] if e["name"] != "LICENSE")
        sums = f"{'a' * 64}  standard/model.q8_0.gguf\n{sums}".encode("utf-8")
        for key, data in (("listing_file", listing), ("model_card_file", card), ("upstream_checksums_file", sums)):
            self.put(f"{evidence}/{rec['checksums'][key]}", data)
            rec["checksums"][f"{key}_sha256"] = sha(data)
        self.put(tm.RECORD_FILE, json.dumps({
            "project_license_spdx": "Apache-2.0",
            "required_aboutlibraries_ids": real["required_aboutlibraries_ids"],
            "forbidden_asset_globs": real["forbidden_asset_globs"],
            "bundled_asset_groups": [group],
        }, indent=2).encode("utf-8"))
        self.put(tm.NOTICE_TEMPLATE, f"9. Transliteration\n{tm.NOTICE_PLACEHOLDER}\n".encode("utf-8"))
        for name in tm.REQUIRED_MARKS:
            self.put(name, self.marked_for(name).encode("utf-8"))
        record = tm.TranslitRecord(self.root)
        for name in tm.NOTICE_FILES:
            self.put(name, f"9. Transliteration\n{tm.notice_text(record)}\n".encode("utf-8"))
        kotlin = [
            f'const val PACK_ID = "{tm.MODEL_GROUP}"',
            f'const val DISPLAY_NAME = "{record.name}"',
            f'const val PROFILE = "{record.profile}"',
            f'const val AUTHOR = "{record.author}"',
            f'const val MODEL_REPOSITORY = "{record.model_repo}"',
            f'const val MODEL_REVISION = "{record.revision}"',
            f'const val CODE_REPOSITORY = "{record.code_repo}"',
            f'const val LICENSE_NAME = "{record.licence["short_name"]}"',
            'const val ASSET_DIR = "ime/translit/tlm-v11"',
        ]
        for entry in record.files:
            kotlin.append(f'Entry("{entry["name"]}", "{entry["sha256"]}", {int(entry["bytes"]):_}L)')
        self.put(tm.MODEL_PACK_KT, "\n".join(kotlin).encode("utf-8"))
        names = ", ".join(f'"{entry["name"]}"' for entry in record.files)
        self.put(tm.GRADLE_FILE, (
            'val neuralModelAssetRoot = "src/neuralModel/assets"\n'
            'val neuralModelAssetDir = "ime/translit/tlm-v11"\n'
            f"val neuralModelFiles = listOf({names})\n"
            "                assets.directories += neuralModelAssetRoot\n"
            "dependencies {\n"
            "    implementation(libs.onnxruntime.android)\n"
            "}\n"
        ).encode("utf-8"))
        self.put(tm.GITATTRIBUTES, f"* text=auto eol=lf\n{self.asset_dir}/* -text\n".encode("utf-8"))
        self.put(tm.ABOUT_STRINGS, (
            f'<resources><string name="{tm.ABOUT_CREDIT_STRING}" translatable="false">'
            f"{record.attribution}</string></resources>"
        ).encode("utf-8"))
        tm.write(self.root)
        self.assertEqual(tm.check(self.root), [], "the fixture must start clean")

    def tearDown(self) -> None:
        self._tmp.cleanup()

    @staticmethod
    def marked_for(name: str) -> str:
        return FIXTURE_MARKED.replace("KEY", "wiki-notes" if name.startswith("wiki/") else "tpn-notes")

    def put(self, name: str, data: bytes) -> None:
        path = self.root / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(data)

    def edit(self, name: str, old: str, new: str) -> None:
        path = self.root / name
        text = path.read_text(encoding="utf-8")
        self.assertIn(old, text)
        path.write_text(text.replace(old, new), encoding="utf-8")

    def edit_record(self, change) -> None:
        path = self.root / tm.RECORD_FILE
        prov = json.loads(path.read_text(encoding="utf-8"))
        change(prov, prov["bundled_asset_groups"][0])
        path.write_text(json.dumps(prov, indent=2), encoding="utf-8")

    def problems(self) -> str:
        return "\n".join(tm.check(self.root))

    def test_changed_weights_are_noticed(self) -> None:
        self.put(f"{self.asset_dir}/encoder.int8.onnx", b"other weights!!")
        self.assertIn("encoder.int8.onnx: SHA-256 differs from the record", self.problems())

    def test_changed_licence_text_is_noticed(self) -> None:
        self.put(f"{self.asset_dir}/LICENSE", b"MIT License\n\nCopyright (c) 2026 Somebody Else\n")
        problems = self.problems()
        self.assertIn("LICENSE: SHA-256 differs from the record", problems)
        self.assertIn("git blob id differs", problems)
        self.assertIn("is not the MIT licence text with the recorded copyright line", problems)

    def test_missing_licence_text_is_noticed(self) -> None:
        (self.root / self.asset_dir / "LICENSE").unlink()
        self.assertIn("missing transliteration model file", self.problems())

    def test_an_extra_file_in_the_model_folder_is_noticed(self) -> None:
        self.put(f"{self.asset_dir}/model.q8_0.gguf", b"gguf")
        self.assertIn("model.q8_0.gguf: not a file of the record", self.problems())

    def test_an_uncleared_upstream_file_in_any_asset_folder_is_noticed(self) -> None:
        self.put("app/src/main/assets/ime/dict/lex_ne.tsv", b"word\t1\n")
        self.assertIn("lex_ne.tsv: an upstream file that is not cleared for distribution", self.problems())

    def test_a_listing_of_another_revision_is_noticed(self) -> None:
        self.edit_record(lambda prov, group: group["model_record"].__setitem__("model_repository_revision", "b" * 40))
        self.assertIn("the saved file listing is not of the recorded upstream revision", self.problems())

    def test_a_changed_evidence_file_is_noticed(self) -> None:
        record = tm.TranslitRecord(self.root)
        self.put(f"{record.checksums['evidence_dir']}/{record.checksums['model_card_file']}", b"license: other\n")
        problems = self.problems()
        self.assertIn("differs from the recorded SHA-256", problems)
        self.assertIn("does not declare 'license: mit'", problems)

    def test_an_upstream_checksum_list_that_covers_other_files_or_gives_other_values_is_noticed(self) -> None:
        record = tm.TranslitRecord(self.root)
        sums = f"{'a' * 64}  standard/encoder.int8.onnx\n".encode("utf-8")
        self.put(f"{record.checksums['evidence_dir']}/{record.checksums['upstream_checksums_file']}", sums)
        self.edit_record(
            lambda prov, group: group["model_record"]["checksums"].__setitem__(
                "upstream_checksums_file_sha256", sha(sums)
            )
        )
        problems = self.problems()
        self.assertIn("upstream's checksum list names other bundled files", problems)
        self.assertIn("gives another SHA-256 for standard/encoder.int8.onnx", problems)

    def test_hand_edited_library_entry_is_noticed(self) -> None:
        self.edit(tm.MODEL_LIBRARY, "Nikit Hamal", "Somebody Else")
        self.assertIn(f"{tm.MODEL_LIBRARY} is out of step with the record", self.problems())

    def test_hand_edited_value_in_a_table_is_noticed(self) -> None:
        self.edit("THIRD_PARTY_NOTICES.md", "**MIT**", "**Apache-2.0**")
        self.assertIn("THIRD_PARTY_NOTICES.md is out of step with the record", self.problems())

    def test_removed_mark_is_noticed(self) -> None:
        self.put("docs/LICENSING.md", b"# Licensing\n")
        self.assertIn("docs/LICENSING.md: the transliteration model block 'separation' is gone", self.problems())

    def test_notice_without_the_model_section_is_noticed(self) -> None:
        self.put("NOTICE", b"9. Transliteration\n")
        self.assertIn("NOTICE does not hold the transliteration model section", self.problems())

    def test_kotlin_constant_that_differs_is_noticed(self) -> None:
        record = tm.TranslitRecord(self.root)
        self.edit(tm.MODEL_PACK_KT, str(record.file("decoder")["sha256"]), "0" * 64)
        problems = self.problems()
        self.assertIn("does not state the SHA-256 of decoder.int8.onnx", problems)
        self.assertIn("states a SHA-256 the record does not", problems)

    def test_gradle_file_list_that_differs_is_noticed(self) -> None:
        self.edit(tm.GRADLE_FILE, '"LICENSE"', '"NOTICE"')
        self.assertIn("neuralModelFiles and the files of the record differ", self.problems())

    def test_a_build_property_that_decides_about_the_model_is_noticed(self) -> None:
        self.edit(
            tm.GRADLE_FILE,
            "                assets.directories += neuralModelAssetRoot\n",
            'val aksharNeural = providers.gradleProperty("akshar.neural").orNull == "true"\n'
            "                if (aksharNeural) assets.directories += neuralModelAssetRoot\n",
        )
        self.assertIn("to the main source set, once and without a build property", self.problems())

    def test_a_build_that_does_not_package_the_model_is_noticed(self) -> None:
        self.edit(tm.GRADLE_FILE, "                assets.directories += neuralModelAssetRoot\n", "")
        self.assertIn("to the main source set, once and without a build property", self.problems())

    def test_a_runtime_that_only_some_editions_link_is_noticed(self) -> None:
        self.edit(
            tm.GRADLE_FILE,
            "    implementation(libs.onnxruntime.android)\n",
            '    "voiceImplementation"(libs.onnxruntime.android)\n    "fullImplementation"(libs.onnxruntime.android)\n',
        )
        self.assertIn("must link ONNX Runtime into every edition", self.problems())

    def test_a_record_that_leaves_an_edition_out_or_names_a_build_property_is_noticed(self) -> None:
        self.edit_record(lambda prov, group: group.__setitem__("editions", ["voice", "full"]))
        self.assertIn("editions must be ['offline', 'voice', 'full'], without a build property", self.problems())
        self.edit_record(lambda prov, group: group.__setitem__("editions", ["offline", "voice", "full"]))
        self.assertEqual(self.problems(), "")
        self.edit_record(lambda prov, group: group.__setitem__("build_property", "akshar.neural"))
        self.assertIn("without a build property", self.problems())

    def test_missing_gitattributes_rule_is_noticed(self) -> None:
        self.put(tm.GITATTRIBUTES, b"* text=auto eol=lf\n")
        self.assertIn("so that git never rewrites a byte of the files", self.problems())

    def test_about_screen_credit_that_differs_is_noticed(self) -> None:
        self.edit(tm.ABOUT_STRINGS, "Changes: none.", "")
        self.assertIn("does not state the credit", self.problems())

    def test_credit_worded_as_powered_by_is_noticed(self) -> None:
        self.edit_record(
            lambda prov, group: group["model_record"].__setitem__(
                "attribution", "Powered by " + group["model_record"]["attribution"]
            )
        )
        self.assertIn("must not be worded as a 'powered by' line", self.problems())

    def test_record_that_claims_training_data_is_verified_is_noticed(self) -> None:
        self.edit_record(lambda prov, group: group["model_record"]["training_data"].__setitem__("verified", True))
        self.assertIn("training_data claims more than is known", self.problems())

    def test_record_with_a_licence_that_differs_from_the_group_is_noticed(self) -> None:
        self.edit_record(lambda prov, group: group.__setitem__("license_spdx", "Apache-2.0"))
        self.assertIn("license_spdx differs from model_record.licence.spdx", self.problems())

    def test_record_that_no_longer_forbids_an_uncleared_file_is_noticed(self) -> None:
        self.edit_record(lambda prov, group: prov["forbidden_asset_globs"].remove("**/lex_ne.tsv"))
        self.assertIn("forbidden_asset_globs does not forbid **/lex_ne.tsv", self.problems())

    def test_write_refuses_when_the_bytes_are_wrong(self) -> None:
        self.put(f"{self.asset_dir}/vocab.json", b"{}")
        with self.assertRaises(SystemExit):
            tm.write(self.root)

    def test_fetch_writes_only_files_that_match_the_record(self) -> None:
        record = tm.TranslitRecord(self.root)
        served = {record.download_url(entry): self.files[str(entry["name"])] for entry in record.files}
        asked: List[str] = []

        def get(url: str) -> bytes:
            asked.append(url)
            return served[url]

        target = self.root / "fetched"
        self.assertEqual(tm.fetch(self.root, target, get), [])
        self.assertEqual(sorted(asked), sorted(served))
        self.assertEqual({p.name: p.read_bytes() for p in target.iterdir()}, self.files)

        served[record.download_url(record.file("decoder"))] = b"something else"
        second = self.root / "fetched-again"
        errors = tm.fetch(self.root, second, get)
        self.assertEqual(len(errors), 1)
        self.assertIn("not written", errors[0])
        self.assertFalse((second / "decoder.int8.onnx").exists())
        self.assertEqual(len(tm.fetch(self.root, target, get)), 1, "a folder that is not empty is refused")


class TestParitySelfTestRecord(unittest.TestCase):
    """The reference answers of the parity self-test: a copy of the five files the check reads, in a
    temporary folder, and one kind of drift per test."""

    FILES = (tm.RECORD_FILE, tm.GRADLE_FILE, tm.GITATTRIBUTES, tm.SELFTEST_KT)

    def setUp(self) -> None:
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = Path(self.tmp.name)
        group = vm.find_group(json.loads((REPO_ROOT / tm.RECORD_FILE).read_text(encoding="utf-8")), tm.SELFTEST_GROUP)
        assert group is not None
        self.asset_file = str(group["file_record"]["asset_file"])
        for name in self.FILES + (self.asset_file,):
            target = self.root / name
            target.parent.mkdir(parents=True, exist_ok=True)
            target.write_bytes((REPO_ROOT / name).read_bytes())

    def problems(self) -> str:
        return "\n".join(tm.selftest_errors(tm.TranslitRecord(self.root)))

    def edit(self, name: str, old: str, new: str) -> None:
        path = self.root / name
        text = path.read_text(encoding="utf-8")
        self.assertIn(old, text)
        path.write_text(text.replace(old, new), encoding="utf-8")

    def edit_group(self, change) -> None:  # type: ignore[no-untyped-def]
        path = self.root / tm.RECORD_FILE
        prov = json.loads(path.read_text(encoding="utf-8"))
        change(vm.find_group(prov, tm.SELFTEST_GROUP), prov)
        path.write_text(json.dumps(prov, ensure_ascii=False, indent=2), encoding="utf-8")

    def test_the_repository_is_in_step(self) -> None:
        self.assertEqual(self.problems(), "")
        record = tm.TranslitRecord(REPO_ROOT)
        group = vm.find_group(record.prov, tm.SELFTEST_GROUP)
        self.assertEqual(group["license_spdx"], "Apache-2.0")
        self.assertEqual(group["file_record"]["vectors"], 40)
        self.assertFalse(group["asset_globs"][0].startswith("ime/translit/"), "not in the folder of the model")
        content = json.loads((REPO_ROOT / self.asset_file).read_text(encoding="utf-8"))
        self.assertEqual(len({v["roman"] for v in content["vectors"]}), 40)
        for vector in content["vectors"]:
            self.assertEqual(len(vector["beam"]), content["decoding"]["beam"])
            self.assertEqual(len(vector["teacherForced"]), len(vector["beam"]))

    def test_a_record_without_the_group_has_nothing_to_compare(self) -> None:
        self.edit_group(lambda group, prov: prov["bundled_asset_groups"].remove(group))
        self.assertEqual(self.problems(), "")

    def test_changed_bytes_are_noticed(self) -> None:
        self.edit(self.asset_file, '"roman":"ma"', '"roman":"me"')
        self.assertIn("is not the file its record states", self.problems())

    def test_answers_of_another_model_are_noticed(self) -> None:
        path = self.root / tm.RECORD_FILE
        prov = json.loads(path.read_text(encoding="utf-8"))
        model = vm.find_group(prov, tm.MODEL_GROUP)["model_record"]
        next(f for f in model["files"] if f["role"] == "encoder")["sha256"] = "0" * 64
        path.write_text(json.dumps(prov, ensure_ascii=False, indent=2), encoding="utf-8")
        self.assertIn("was not computed with the recorded model files", self.problems())

    def test_a_group_that_leaves_an_edition_out_or_is_part_of_release_builds_is_noticed(self) -> None:
        self.edit_group(lambda group, prov: group.__setitem__("editions", ["voice"]))
        self.assertIn("editions must be ['offline', 'voice', 'full']", self.problems())
        self.edit_group(lambda group, prov: group.__setitem__("build_types", ["debug", "release"]))
        self.assertIn("build_types must be ['debug']", self.problems())
        self.edit_group(lambda group, prov: group.__setitem__("build_property", "akshar.neural"))
        self.assertIn("no build property decides what is packaged", self.problems())

    def test_a_file_in_the_folder_of_the_model_is_noticed(self) -> None:
        def move(group, prov) -> None:  # type: ignore[no-untyped-def]
            group["asset_globs"] = ["ime/translit/tlm-v11/parity.v1.json"]
            group["file_record"]["asset_file"] = "app/src/neuralModel/assets/ime/translit/tlm-v11/parity.v1.json"

        self.edit_group(move)
        self.assertIn("must not lie in the folder of the model", self.problems())

    def test_a_build_that_adds_the_file_outside_the_debug_source_set_is_noticed(self) -> None:
        self.edit(
            tm.GRADLE_FILE,
            "            assets.directories += neuralSelfTestAssetRoot\n",
            "",
        )
        self.assertIn("to the debug source set", self.problems())
        self.edit(
            tm.GRADLE_FILE,
            "                assets.directories += neuralModelAssetRoot\n",
            "                assets.directories += neuralModelAssetRoot\n"
            "                assets.directories += neuralSelfTestAssetRoot\n",
        )
        self.assertIn("to the debug source set", self.problems())

    def test_a_second_place_that_adds_the_file_is_noticed(self) -> None:
        self.edit(
            tm.GRADLE_FILE,
            "                assets.directories += neuralModelAssetRoot\n",
            "                assets.directories += neuralModelAssetRoot\n"
            "                assets.directories += neuralSelfTestAssetRoot\n",
        )
        self.assertIn("in one place only", self.problems())

    def test_code_that_reads_another_path_and_missing_git_rule_are_noticed(self) -> None:
        self.edit(tm.SELFTEST_KT, "ime/translit-selftest/parity.v1.json", "ime/translit-selftest/other.json")
        self.assertIn("does not read ime/translit-selftest/parity.v1.json", self.problems())
        self.edit(tm.GITATTRIBUTES, f"{self.asset_file} -text\n", "")
        self.assertIn("so that git never rewrites a byte of the file", self.problems())


if __name__ == "__main__":
    unittest.main()
