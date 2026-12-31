#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
#
# Licensed under the Apache License, Version 2.0 (the "License");
# you may not use this file except in compliance with the License.
# You may obtain a copy of the License at
#
# http://www.apache.org/licenses/LICENSE-2.0
#
# Unless required by applicable law or agreed to in writing, software
# distributed under the License is distributed on an "AS IS" BASIS,
# WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
# See the License for the specific language governing permissions and
# limitations under the License.

"""Comprehensive unit & integration tests for Akshar Wiki automation."""

from __future__ import annotations

import io
import json
import os
import shutil
import subprocess
import sys
import tempfile
import unittest
import urllib.error
from pathlib import Path
from typing import Any
from unittest import mock

SCRIPT_DIR = Path(__file__).resolve().parent
REPO_ROOT = SCRIPT_DIR.parent.parent
if str(SCRIPT_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPT_DIR))

import check_docs_impact  # noqa: E402
import generate  # noqa: E402
import validate  # noqa: E402


def build_valid_fixture_wiki(wiki_dir: Path, manifest: dict[str, Any]) -> None:
    """Populate a complete 41-page valid canonical wiki directory with markers."""
    wiki_dir.mkdir(parents=True, exist_ok=True)

    page_blocks: dict[str, list[str]] = {
        "Home": ["home-status"],
        "Home-ne": ["home-status-ne"],
        "Installation": ["installation-releases"],
        "Installation-ne": ["installation-releases-ne"],
        "Keyboard-Layouts": ["layouts-matrix"],
        "Offline-Privacy": ["permissions-matrix"],
        "Akshar-Engine": ["engine-apis"],
        "Akshar-Corpus": ["corpus-catalog"],
        "Akshar-Benchmark": ["benchmark-datasets"],
        "Akshar-SDK": ["sdk-apis"],
        "Android-Development": ["android-toolchain"],
        "iOS-Development": ["ios-targets"],
        "Testing": ["test-suites"],
        "Releases": ["releases-table"],
        "Development-Progress": ["development-progress-snapshot"],
        "Changelog": ["changelog-recent"],
    }

    for page in manifest["pages"]:
        slug = page["slug"]
        title = page["title"]
        lang = page["lang"]
        counterpart = page.get("counterpart")
        lines = [f"# {title}", ""]

        if lang == "ne":
            lines.append(f"> स्थिति: नेपाली अनुवाद समीक्षाधीन छ। अंग्रेजी संस्करण: [{counterpart}]({counterpart})")
            lines.append("")
            lines.append("अक्षर एक खुला स्रोत नेपाली किबोर्ड हो।")
        else:
            if counterpart:
                lines.append(f"Nepali version: [{counterpart}]({counterpart})")
                lines.append("")
            lines.append(f"Human-authored intro prose for **{title}** (see [Home](Home)).")

        if slug in ("Home", "Upstream-FlorisBoard"):
            lines.append("")
            lines.append(
                "Akshar is independently derived from [FlorisBoard](https://github.com/florisboard/florisboard) "
                "under Apache License 2.0. It is an early alpha pre-release and is not yet production-ready."
            )
            lines.append(
                "Akshar uses public benchmarks and does not claim to outperform Gboard."
            )
        elif slug == "Licensing":
            lines.append("")
            lines.append("Akshar source code is licensed under Apache License 2.0.")
        elif slug == "AI-Assisted-Development":
            lines.append("")
            lines.append("Built with AI. Maintained by humans. Open to everyone.")
        elif slug == "Contributing":
            lines.append("")
            lines.append("Example marker syntax inside a fenced code block (must remain untouched):")
            lines.append("```markdown")
            lines.append('<!-- AKSHAR:GENERATED:START id="home-status" -->')
            lines.append("placeholder inside code block")
            lines.append('<!-- AKSHAR:GENERATED:END id="home-status" -->')
            lines.append("```")

        for block_id in page_blocks.get(slug, []):
            lines.extend(
                [
                    "",
                    f'<!-- AKSHAR:GENERATED:START id="{block_id}" -->',
                    "STALE PLACEHOLDER",
                    f'<!-- AKSHAR:GENERATED:END id="{block_id}" -->',
                ]
            )

        lines.extend(["", f"Human-authored closing notes for {slug}."])
        (wiki_dir / f"{slug}.md").write_text("\n".join(lines) + "\n", encoding="utf-8")


class TestManifestAndExclude(unittest.TestCase):
    def test_manifest_integrity(self) -> None:
        manifest = generate.load_json(REPO_ROOT / "wiki" / "manifest.json")
        self.assertEqual(manifest["repo_url"], "https://github.com/Rajsitaula/akshar")
        self.assertEqual(manifest["wiki_url"], "https://github.com/Rajsitaula/akshar/wiki")
        self.assertEqual(len(manifest["pages"]), 41)
        self.assertEqual(len(manifest["bilingual_pairs"]), 9)
        self.assertEqual(len(manifest["generated_blocks"]), 16)
        self.assertEqual(len(manifest["sidebar"]), 6)

        slugs = [p["slug"] for p in manifest["pages"]]
        self.assertEqual(len(slugs), len({s.lower() for s in slugs}))
        slug_set = set(slugs)

        for section in manifest["sidebar"]:
            for item in section["items"]:
                self.assertIn(item["slug"], slug_set)

        for item in manifest["nepali_quick_links"]:
            self.assertIn(item["slug"], slug_set)

        for pair in manifest["bilingual_pairs"]:
            self.assertIn(pair["en"], slug_set)
            self.assertIn(pair["ne"], slug_set)

    def test_publish_exclude_schema(self) -> None:
        excl = generate.load_json(REPO_ROOT / "wiki" / "publish-exclude.json")
        self.assertEqual(excl["excluded_pages"], [])
        self.assertIn("*.draft.md", excl["excluded_patterns"])
        self.assertIn("PRIVATE-*", excl["excluded_patterns"])


class TestGenerateWiki(unittest.TestCase):
    def setUp(self) -> None:
        self.manifest = generate.load_json(REPO_ROOT / "wiki" / "manifest.json")

    def test_real_repo_extraction_and_all_16_blocks(self) -> None:
        facts = generate.collect_repo_facts(REPO_ROOT, self.manifest, fetch_github_api=False)
        blocks = generate.render_blocks(facts, REPO_ROOT)

        expected_ids = set(self.manifest["generated_blocks"])
        self.assertEqual(set(blocks.keys()), expected_ids)
        for block_id, body in blocks.items():
            self.assertTrue(body.strip(), f"Block {block_id} rendered empty")

        # Spot-check real extracted repository facts
        expected_version = generate.parse_properties(REPO_ROOT / "gradle.properties")["projectVersionName"]
        self.assertIn(expected_version, blocks["home-status"])
        self.assertIn("org.projectakshar.keyboard", blocks["home-status"])
        # The Nepali entry count is not written here: the block must state the count of the record
        # of the lexicon (lexicon_manifest in PROVENANCE.json), inside the marker that
        # tools/provenance/sync.py keeps in step after a rebuild.
        ne_prov = generate.load_json(REPO_ROOT / "app/src/main/assets/ime/dict/ne_NP/PROVENANCE.json")
        ne_entries = f"{ne_prov['lexicon_manifest']['entries']['total']:,}"
        self.assertIn(f"<!--lex:entries-->196,585<!--/lex-->", blocks["home-status"])
        self.assertIn(f"<!--lex:entries-->196,585<!--/lex-->", blocks["home-status-ne"])
        self.assertNotIn("MPP LGPL-2.1 base", blocks["home-status"])
        self.assertIn("58,000", blocks["home-status"])
        self.assertIn("android.permission.VIBRATE", blocks["permissions-matrix"])
        self.assertIn("android.permission.POST_NOTIFICATIONS", blocks["permissions-matrix"])
        self.assertIn("android.permission.RECORD_AUDIO", blocks["permissions-matrix"])
        self.assertIn("Not declared (CI-verified)", blocks["permissions-matrix"])
        self.assertIn("TRADITIONAL_BAKAMAN", blocks["layouts-matrix"])
        self.assertIn("nepali_bakaman", blocks["layouts-matrix"])
        self.assertIn("RomanizedNepaliTransliterator", blocks["engine-apis"])
        self.assertIn("NepaliLinguisticsKit", blocks["ios-targets"])
        self.assertIn("iosSimulatorArm64", blocks["ios-targets"])
        self.assertIn("215", blocks["benchmark-datasets"])
        catalog = generate.load_json(REPO_ROOT / "corpus" / "manifests" / "catalog.json")
        for dataset in catalog["datasets"]:
            self.assertIn(f"`{dataset['dataset_id']}`", blocks["corpus-catalog"])
        for dataset in catalog.get("retired_datasets", []):
            self.assertNotIn(f"`{dataset['dataset_id']}`", blocks["corpus-catalog"])
        self.assertIn(f"<!--lex:entries-->196,585<!--/lex-->", blocks["corpus-catalog"])
        self.assertNotEqual(facts["gradle_version"], "unknown")
        self.assertIn(facts["gradle_version"], blocks["android-toolchain"])
        self.assertIn(facts["libs_versions"]["kotlin"], blocks["android-toolchain"])
        self.assertIn("v0.2.0-alpha.1", blocks["releases-table"])
        self.assertIn("Akshar Engine", blocks["test-suites"])
        self.assertIn("Unreleased", blocks["changelog-recent"])

    def test_prose_preservation_code_fence_safety_and_strict_idempotency(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            tmp_path = Path(tmp)
            src_wiki = tmp_path / "src-wiki"
            out1 = tmp_path / "out1"
            out2 = tmp_path / "out2"
            build_valid_fixture_wiki(src_wiki, self.manifest)

            res1 = generate.generate_wiki(
                repo_root=REPO_ROOT,
                wiki_dir=src_wiki,
                output_dir=out1,
                manifest_path=REPO_ROOT / "wiki" / "manifest.json",
                exclude_path=REPO_ROOT / "wiki" / "publish-exclude.json",
            )
            res2 = generate.generate_wiki(
                repo_root=REPO_ROOT,
                wiki_dir=src_wiki,
                output_dir=out2,
                manifest_path=REPO_ROOT / "wiki" / "manifest.json",
                exclude_path=REPO_ROOT / "wiki" / "publish-exclude.json",
            )

            self.assertEqual(res1["rendered_count"], 41)
            self.assertEqual(res1["content_hash"], res2["content_hash"])

            # Every single generated file must be byte-identical across runs
            files1 = sorted(p.name for p in out1.iterdir())
            files2 = sorted(p.name for p in out2.iterdir())
            self.assertEqual(files1, files2)
            for fname in files1:
                self.assertEqual(
                    (out1 / fname).read_bytes(),
                    (out2 / fname).read_bytes(),
                    f"Non-deterministic output detected in {fname}",
                )

            # Human prose preserved and stale placeholder replaced
            home_text = (out1 / "Home.md").read_text(encoding="utf-8")
            expected_version = generate.parse_properties(REPO_ROOT / "gradle.properties")["projectVersionName"]
            self.assertIn("Human-authored intro prose for **Akshar (अक्षर) Wiki**", home_text)
            self.assertIn("Human-authored closing notes for Home.", home_text)
            self.assertNotIn("STALE PLACEHOLDER", home_text)
            self.assertIn(expected_version, home_text)

            # Fenced code block example in Contributing.md must remain untouched
            contrib_text = (out1 / "Contributing.md").read_text(encoding="utf-8")
            self.assertIn("placeholder inside code block", contrib_text)

            # --in-place idempotency check on temp copy
            generate.generate_wiki(
                repo_root=REPO_ROOT,
                wiki_dir=src_wiki,
                output_dir=None,
                in_place=True,
                manifest_path=REPO_ROOT / "wiki" / "manifest.json",
                exclude_path=REPO_ROOT / "wiki" / "publish-exclude.json",
            )
            snapshot_after_first = {p.name: p.read_bytes() for p in sorted(src_wiki.glob("*.md"))}
            generate.generate_wiki(
                repo_root=REPO_ROOT,
                wiki_dir=src_wiki,
                output_dir=None,
                in_place=True,
                manifest_path=REPO_ROOT / "wiki" / "manifest.json",
                exclude_path=REPO_ROOT / "wiki" / "publish-exclude.json",
            )
            snapshot_after_second = {p.name: p.read_bytes() for p in sorted(src_wiki.glob("*.md"))}
            self.assertEqual(snapshot_after_first, snapshot_after_second)

    def test_exclusions_omit_pages_and_sidebar_entries(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            tmp_path = Path(tmp)
            src_wiki = tmp_path / "src-wiki"
            out_dir = tmp_path / "out"
            build_valid_fixture_wiki(src_wiki, self.manifest)
            (src_wiki / "Notes.draft.md").write_text("# Draft\n", encoding="utf-8")
            (src_wiki / "PRIVATE-Internal.md").write_text("# Private\n", encoding="utf-8")

            custom_exclude = tmp_path / "exclude.json"
            custom_exclude.write_text(
                json.dumps(
                    {
                        "excluded_pages": ["Troubleshooting"],
                        "excluded_patterns": ["*.draft.md", "PRIVATE-*"],
                    }
                ),
                encoding="utf-8",
            )

            res = generate.generate_wiki(
                repo_root=REPO_ROOT,
                wiki_dir=src_wiki,
                output_dir=out_dir,
                manifest_path=REPO_ROOT / "wiki" / "manifest.json",
                exclude_path=custom_exclude,
            )
            self.assertEqual(res["rendered_count"], 40)
            self.assertFalse((out_dir / "Troubleshooting.md").exists())
            self.assertFalse((out_dir / "Notes.draft.md").exists())
            self.assertFalse((out_dir / "PRIVATE-Internal.md").exists())
            sidebar = (out_dir / "_Sidebar.md").read_text(encoding="utf-8")
            self.assertNotIn("(Troubleshooting)", sidebar)

    def test_github_api_filters_drafts_and_unuploaded_assets_and_falls_back(self) -> None:
        fake_releases = [
            {
                "tag_name": "v9.9.9-draft",
                "name": "Secret Draft",
                "draft": True,
                "prerelease": True,
                "published_at": "2026-12-19T00:00:00Z",
                "html_url": "https://github.com/Rajsitaula/akshar/releases/tag/v9.9.9-draft",
                "assets": [
                    {
                        "name": "akshar-draft.apk",
                        "state": "uploaded",
                        "size": 123456,
                        "browser_download_url": "https://github.com/Rajsitaula/akshar/releases/download/v9.9.9-draft/akshar-draft.apk",
                    }
                ],
            },
            {
                "tag_name": "v0.2.0-alpha.1",
                "name": "Akshar v0.2.0-alpha.1",
                "draft": False,
                "prerelease": True,
                "published_at": "2026-12-19T00:00:00Z",
                "html_url": "https://github.com/Rajsitaula/akshar/releases/tag/v0.2.0-alpha.1",
                "assets": [
                    {
                        "name": "akshar-v0.2.0-alpha.1-offline-debug.apk",
                        "state": "uploaded",
                        "size": 10485760,
                        "browser_download_url": "https://github.com/Rajsitaula/akshar/releases/download/v0.2.0-alpha.1/akshar-v0.2.0-alpha.1-offline-debug.apk",
                    },
                    {
                        "name": "broken-starter.apk",
                        "state": "starter",
                        "size": 0,
                        "browser_download_url": "https://github.com/Rajsitaula/akshar/releases/download/v0.2.0-alpha.1/broken-starter.apk",
                    },
                ],
            },
        ]

        class _FakeResp(io.BytesIO):
            status = 200

            def __enter__(self) -> "_FakeResp":
                return self

            def __exit__(self, *args: Any) -> None:
                self.close()

        def _fake_urlopen(req: Any, timeout: int = 10) -> _FakeResp:
            if "/graphql" in req.full_url:
                return _FakeResp(
                    json.dumps(
                        {
                            "data": {
                                "user": {
                                    "projectsV2": {
                                        "nodes": [
                                            {
                                                "id": "PVT_test_1",
                                                "number": 1,
                                                "title": "Akshar - Development & Ecosystem",
                                                "url": "https://github.com/users/Rajsitaula/projects/1",
                                                "public": True,
                                                "items": {
                                                    "totalCount": 2,
                                                    "nodes": [
                                                        {
                                                            "content": {"number": 1, "state": "OPEN"},
                                                            "fieldValueByName": {"name": "Ready"},
                                                        },
                                                        {
                                                            "content": {"number": 2, "state": "OPEN"},
                                                            "fieldValueByName": {"name": "Blocked"},
                                                        },
                                                    ],
                                                },
                                            }
                                        ]
                                    }
                                }
                            }
                        }
                    ).encode("utf-8")
                )
            if "/releases" in req.full_url:
                return _FakeResp(json.dumps(fake_releases).encode("utf-8"))
            if "/milestones" in req.full_url:
                return _FakeResp(
                    json.dumps(
                        [
                            {
                                "number": 1,
                                "title": "Milestone 1 - Foundation",
                                "state": "open",
                                "open_issues": 1,
                                "closed_issues": 3,
                                "html_url": "https://github.com/Rajsitaula/akshar/milestone/1",
                            }
                        ]
                    ).encode("utf-8")
                )
            if "/issues" in req.full_url:
                return _FakeResp(
                    json.dumps(
                        [
                            {"number": 10, "labels": [{"name": "release-blocker"}]},
                            {"number": 11, "labels": [{"name": "good first issue"}, {"name": "help wanted"}]},
                            {"number": 12, "pull_request": {"url": "https://api.github.com/..."}, "labels": []},
                        ]
                    ).encode("utf-8")
                )
            return _FakeResp(json.dumps({"workflow_runs": []}).encode("utf-8"))

        with mock.patch.dict(os.environ, {"PROJECT_TOKEN": "test_project_token"}, clear=False):
            with mock.patch("urllib.request.urlopen", side_effect=_fake_urlopen):
                live = generate.fetch_github_live_data("Rajsitaula/akshar")
                self.assertTrue(live["fetched"])
                self.assertEqual(len(live["releases"]), 1)
                self.assertEqual(live["releases"][0]["tag"], "v0.2.0-alpha.1")
                asset_names = [a["name"] for a in live["releases"][0]["assets"]]
                self.assertEqual(asset_names, ["akshar-v0.2.0-alpha.1-offline-debug.apk"])
                self.assertEqual(len(live["milestones"]), 1)
                self.assertEqual(live["milestones"][0]["title"], "Milestone 1 - Foundation")
                self.assertEqual(live["issue_stats"]["open_issues_total"], 2)
                self.assertEqual(live["issue_stats"]["release_blockers"], 1)
                self.assertEqual(live["issue_stats"]["good_first_issues"], 1)
                self.assertIsNotNone(live["project_v2"])
                self.assertEqual(live["project_v2"]["url"], "https://github.com/users/Rajsitaula/projects/1")
                self.assertEqual(live["project_v2"]["status_counts"], {"Ready": 1, "Blocked": 1})

                facts = generate.collect_repo_facts(REPO_ROOT, self.manifest, fetch_github_api=True)
                blocks = generate.render_blocks(facts, REPO_ROOT)
                self.assertIn("https://github.com/users/Rajsitaula/projects/1", blocks["home-status"])
                self.assertIn("GitHub Project Board Snapshot", blocks["development-progress-snapshot"])
                self.assertIn("Milestone 1 - Foundation", blocks["development-progress-snapshot"])
                self.assertIn("not overall product quality or release readiness", blocks["development-progress-snapshot"])
                self.assertIn("1 `release-blocker`", blocks["development-progress-snapshot"])

        # Offline / error fallback
        with mock.patch("urllib.request.urlopen", side_effect=urllib.error.URLError("offline")):
            offline = generate.fetch_github_live_data("Rajsitaula/akshar")
            self.assertFalse(offline["fetched"])
            self.assertEqual(offline["releases"], [])
            self.assertEqual(offline["milestones"], [])
            self.assertIsNone(offline["issue_stats"])
            self.assertIsNone(offline["project_v2"])


class TestValidateWiki(unittest.TestCase):
    def setUp(self) -> None:
        self.manifest = generate.load_json(REPO_ROOT / "wiki" / "manifest.json")
        self._tmpdir = tempfile.TemporaryDirectory()
        self.tmp = Path(self._tmpdir.name)
        self.src_wiki = self.tmp / "src-wiki"
        self.gen_wiki = self.tmp / "gen-wiki"
        build_valid_fixture_wiki(self.src_wiki, self.manifest)
        generate.generate_wiki(
            repo_root=REPO_ROOT,
            wiki_dir=self.src_wiki,
            output_dir=self.gen_wiki,
            manifest_path=REPO_ROOT / "wiki" / "manifest.json",
            exclude_path=REPO_ROOT / "wiki" / "publish-exclude.json",
        )

    def tearDown(self) -> None:
        self._tmpdir.cleanup()

    def _run_validate(self, wiki_dir: Path | None = None, compare_dir: Path | None = None) -> dict[str, Any]:
        return validate.validate_wiki(
            repo_root=REPO_ROOT,
            wiki_dir=wiki_dir or self.gen_wiki,
            manifest_path=REPO_ROOT / "wiki" / "manifest.json",
            exclude_path=REPO_ROOT / "wiki" / "publish-exclude.json",
            compare_dir=compare_dir,
        )

    def test_valid_generated_wiki_passes_all_checks_and_compare_dir(self) -> None:
        copy_dir = self.tmp / "published-copy"
        shutil.copytree(self.gen_wiki, copy_dir)
        report = self._run_validate(compare_dir=copy_dir)
        self.assertTrue(report["ok"], f"Unexpected errors: {report['errors']}")
        self.assertEqual(report["error_count"], 0)

    def test_catches_broken_internal_link_and_wikilink(self) -> None:
        p = self.gen_wiki / "Features.md"
        p.write_text(
            p.read_text(encoding="utf-8") + "\nSee [Missing](No-Such-Page) and [[Ghost-Page]].\n",
            encoding="utf-8",
        )
        report = self._run_validate()
        self.assertFalse(report["ok"])
        check_ids = {e["check_id"] for e in report["errors"]}
        self.assertIn(4, check_ids)

    def test_catches_broken_sidebar_target(self) -> None:
        sb = self.gen_wiki / "_Sidebar.md"
        sb.write_text(sb.read_text(encoding="utf-8") + "\n- [Phantom](Phantom-Page)\n", encoding="utf-8")
        report = self._run_validate()
        self.assertFalse(report["ok"])
        self.assertTrue(any(e["check_id"] == 3 for e in report["errors"]))

    def test_catches_relative_source_link_and_broken_github_blob_link(self) -> None:
        p = self.gen_wiki / "Architecture.md"
        p.write_text(
            p.read_text(encoding="utf-8")
            + "\nBad relative: [Readme](../README.md) and bad blob: "
            + "[Missing](https://github.com/Rajsitaula/akshar/blob/main/does/not/exist.kt)\n",
            encoding="utf-8",
        )
        report = self._run_validate()
        self.assertFalse(report["ok"])
        c5_msgs = [e["message"] for e in report["errors"] if e["check_id"] == 5]
        self.assertTrue(any("../README.md" in m for m in c5_msgs))
        self.assertTrue(any("does/not/exist.kt" in m for m in c5_msgs))

    def test_catches_unclosed_and_empty_generated_markers(self) -> None:
        p = self.gen_wiki / "Features.md"
        p.write_text(
            p.read_text(encoding="utf-8") + '\n<!-- AKSHAR:GENERATED:START id="home-status" -->\nNo end tag\n',
            encoding="utf-8",
        )
        report = self._run_validate()
        self.assertFalse(report["ok"])
        self.assertTrue(any(e["check_id"] == 6 for e in report["errors"]))

    def test_catches_case_insensitive_slug_collision(self) -> None:
        (self.gen_wiki / "faq.md").write_text("# Duplicate lowercase FAQ\n", encoding="utf-8")
        report = self._run_validate()
        self.assertFalse(report["ok"])
        self.assertTrue(any(e["check_id"] == 2 for e in report["errors"]))

    def test_catches_secret_and_local_username_leaks_even_in_code_blocks(self) -> None:
        p = self.gen_wiki / "Security.md"
        p.write_text(
            p.read_text(encoding="utf-8")
            + "\n```\nTOKEN=ghp_1234567890abcdefghij\nPATH=/home/blackkspydo/secret\n```\n",
            encoding="utf-8",
        )
        report = self._run_validate()
        self.assertFalse(report["ok"])
        c11 = [e["message"] for e in report["errors"] if e["check_id"] == 11]
        self.assertGreaterEqual(len(c11), 2)

    def test_catches_missing_florisboard_attribution_and_policy_phrases(self) -> None:
        (self.gen_wiki / "Upstream-FlorisBoard.md").write_text("# Upstream\nGeneric note.\n", encoding="utf-8")
        (self.gen_wiki / "Licensing.md").write_text("# Licensing\nOpen source.\n", encoding="utf-8")
        (self.gen_wiki / "AI-Assisted-Development.md").write_text("# AI\nPolicy.\n", encoding="utf-8")
        report = self._run_validate()
        self.assertFalse(report["ok"])
        c8_files = {e["file"] for e in report["errors"] if e["check_id"] == 8}
        self.assertEqual(c8_files, {"Upstream-FlorisBoard.md", "Licensing.md", "AI-Assisted-Development.md"})

    def test_catches_unsupported_unhedged_claims(self) -> None:
        # Hedged FAQ question & Nepali SOV negation should pass cleanly
        faq = self.gen_wiki / "FAQ.md"
        faq.write_text(
            faq.read_text(encoding="utf-8")
            + "\n### Is Akshar production-ready?\nNot yet.\nअक्षर अझै production-ready छैन।\n",
            encoding="utf-8",
        )
        ok_report = self._run_validate()
        self.assertTrue(ok_report["ok"], f"False positive on hedged claim: {ok_report['errors']}")

        # Unhedged claims must fail
        p = self.gen_wiki / "Features.md"
        p.write_text(
            p.read_text(encoding="utf-8")
            + "\nAkshar is production-ready today and beats Gboard on every metric.\n",
            encoding="utf-8",
        )
        report = self._run_validate()
        self.assertFalse(report["ok"])
        c10 = [e["message"] for e in report["errors"] if e["check_id"] == 10]
        self.assertEqual(len(c10), 2)

    def test_catches_non_nfc_devanagari_and_invalid_utf8(self) -> None:
        p = self.gen_wiki / "Home-ne.md"
        # U+095C (precomposed ड़, a Unicode composition exclusion) and U+0928 U+093C (न + ़) are both non-NFC
        p.write_text(p.read_text(encoding="utf-8") + "\nग\u095cबड \u0928\u093c\n", encoding="utf-8")
        report = self._run_validate()
        self.assertFalse(report["ok"])
        self.assertTrue(any(e["check_id"] == 7 for e in report["errors"]))

        bad_utf8 = self.gen_wiki / "Troubleshooting.md"
        bad_utf8.write_bytes(b"# Broken\n\xff\xfe\n")
        report2 = self._run_validate()
        self.assertFalse(report2["ok"])
        self.assertTrue(any(e["check_id"] == 7 and e["file"] == "Troubleshooting.md" for e in report2["errors"]))

    def test_catches_missing_required_page_and_version_drift(self) -> None:
        (self.gen_wiki / "Roadmap.md").unlink()
        (self.gen_wiki / "Installation.md").write_text(
            "# Installation\nOutdated version 0.0.1 without minSdk.\n",
            encoding="utf-8",
        )
        report = self._run_validate()
        self.assertFalse(report["ok"])
        self.assertTrue(any(e["check_id"] == 1 and e["file"] == "Roadmap.md" for e in report["errors"]))
        c9 = [e for e in report["errors"] if e["check_id"] == 9 and e["file"] == "Installation.md"]
        self.assertEqual(len(c9), 2)

    def test_published_version_may_only_trail_an_unreleased_version(self) -> None:
        props = generate.parse_properties(REPO_ROOT / "gradle.properties")
        with mock.patch.object(validate, "parse_properties", return_value={**props, "projectPublishedVersionName": "0.0.1"}):
            errors = self._run_validate()["errors"]
        # README and website must offer the published version, whatever version the source has.
        self.assertTrue(any(e["file"] == "README.md" and "0.0.1" in e["message"] for e in errors))
        self.assertTrue(any(e["file"] == "website/src/lib/releases.ts" for e in errors))
        # Release notes exist for this version, so it cannot be left behind as unpublished.
        released = {**props, "projectVersionName": "0.9.0-alpha.5", "projectPublishedVersionName": "0.9.0-alpha.4"}
        with mock.patch.object(validate, "parse_properties", return_value=released):
            errors = self._run_validate()["errors"]
        self.assertTrue(any(e["check_id"] == 9 and e["file"] == "gradle.properties" for e in errors))

    def test_catches_bilingual_hygiene_violations(self) -> None:
        p = self.gen_wiki / "FAQ-ne.md"
        p.write_text("# प्रश्नहरू\nयो नेपाली पृष्ठ हो।\n", encoding="utf-8")
        report = self._run_validate()
        self.assertFalse(report["ok"])
        c12 = [e for e in report["errors"] if e["check_id"] == 12 and e["file"] == "FAQ-ne.md"]
        self.assertEqual(len(c12), 2)

    def test_compare_dir_catches_drift(self) -> None:
        copy_dir = self.tmp / "published-drift"
        shutil.copytree(self.gen_wiki, copy_dir)
        (copy_dir / "Home.md").write_text("# Drifted\n", encoding="utf-8")
        report = self._run_validate(compare_dir=copy_dir)
        self.assertFalse(report["ok"])
        self.assertTrue(any(e["check_id"] == 13 and e["file"] == "Home.md" for e in report["errors"]))

    def test_catches_em_dash_usage(self) -> None:
        p = self.gen_wiki / "Features.md"
        p.write_text(p.read_text(encoding="utf-8") + "\nAvoid em dash \u2014 use normal dash.\n", encoding="utf-8")
        report = self._run_validate()
        self.assertFalse(report["ok"])
        self.assertTrue(any(e["check_id"] == 14 and e["file"] == "Features.md" for e in report["errors"]))

    def test_catches_stale_kmp_test_count_and_feature_status_drift(self) -> None:
        eng = self.gen_wiki / "Akshar-Engine.md"
        eng.write_text(
            eng.read_text(encoding="utf-8")
            + "\nAkshar Engine runs 104 unit tests on iOS simulator.\n",
            encoding="utf-8",
        )
        feat = self.gen_wiki / "Features.md"
        feat.write_text(
            feat.read_text(encoding="utf-8")
            + "\n| **Nepali Emoji Search** | Planned | Phase 4 |\n",
            encoding="utf-8",
        )
        report = self._run_validate()
        self.assertFalse(report["ok"])
        c15 = [e for e in report["errors"] if e["check_id"] == 15]
        self.assertTrue(any(e["file"] == "Akshar-Engine.md" and "104" in e["message"] for e in c15))
        self.assertTrue(any(e["file"] == "Features.md" and "nepali_emoji_search" in e["message"] for e in c15))

    def test_catches_broken_raw_github_screenshot_link(self) -> None:
        home = self.gen_wiki / "Home.md"
        home.write_text(
            home.read_text(encoding="utf-8")
            + "\n![Missing](https://raw.githubusercontent.com/Rajsitaula/akshar/main/docs/assets/screenshots/nonexistent.png)\n",
            encoding="utf-8",
        )
        report = self._run_validate()
        self.assertFalse(report["ok"])
        self.assertTrue(any(e["check_id"] == 5 and "nonexistent.png" in e["message"] for e in report["errors"]))


class TestPublishScript(unittest.TestCase):
    def setUp(self) -> None:
        self.manifest = generate.load_json(REPO_ROOT / "wiki" / "manifest.json")
        self._tmpdir = tempfile.TemporaryDirectory()
        self.tmp = Path(self._tmpdir.name)
        self.src_wiki = self.tmp / "src-wiki"
        self.gen_wiki = self.tmp / "gen-wiki"
        build_valid_fixture_wiki(self.src_wiki, self.manifest)
        generate.generate_wiki(
            repo_root=REPO_ROOT,
            wiki_dir=self.src_wiki,
            output_dir=self.gen_wiki,
            manifest_path=REPO_ROOT / "wiki" / "manifest.json",
            exclude_path=REPO_ROOT / "wiki" / "publish-exclude.json",
        )

        # Create a real local bare Git repository simulating akshar.wiki.git
        self.bare_remote = self.tmp / "akshar.wiki.git"
        subprocess.run(["git", "init", "--bare", str(self.bare_remote)], check=True, capture_output=True)

        # Seed remote with an unmanaged manual Wiki file + an excluded draft file
        seed_clone = self.tmp / "seed-clone"
        subprocess.run(["git", "clone", str(self.bare_remote), str(seed_clone)], check=True, capture_output=True)
        subprocess.run(["git", "-C", str(seed_clone), "config", "user.name", "Seed User"], check=True)
        subprocess.run(["git", "-C", str(seed_clone), "config", "user.email", "seed@example.com"], check=True)
        (seed_clone / "Manual-Community-Notes.md").write_text("# Manual Unmanaged Page\n", encoding="utf-8")
        (seed_clone / "PRIVATE-OldDraft.md").write_text("# Should be removed\n", encoding="utf-8")
        subprocess.run(["git", "-C", str(seed_clone), "add", "-A"], check=True)
        subprocess.run(["git", "-C", str(seed_clone), "commit", "-m", "Initial manual wiki seed"], check=True, capture_output=True)
        subprocess.run(["git", "-C", str(seed_clone), "push", "origin", "HEAD"], check=True, capture_output=True)

    def tearDown(self) -> None:
        self._tmpdir.cleanup()

    def _remote_commit_count(self) -> int:
        proc = subprocess.run(
            ["git", "--git-dir", str(self.bare_remote), "rev-list", "--count", "HEAD"],
            check=True,
            capture_output=True,
            text=True,
        )
        return int(proc.stdout.strip())

    def _run_publish(self, extra_args: list[str] | None = None, env_override: dict[str, str] | None = None) -> subprocess.CompletedProcess[str]:
        cmd = [
            "bash",
            str(REPO_ROOT / "scripts" / "wiki" / "publish.sh"),
            "--repo-root",
            str(REPO_ROOT),
            "--source-dir",
            str(self.gen_wiki),
            "--remote",
            str(self.bare_remote),
            "--manifest",
            str(REPO_ROOT / "wiki" / "manifest.json"),
            "--exclude",
            str(REPO_ROOT / "wiki" / "publish-exclude.json"),
        ]
        if extra_args:
            cmd.extend(extra_args)
        env = os.environ.copy()
        if env_override:
            env.update(env_override)
        return subprocess.run(cmd, capture_output=True, text=True, env=env)

    def test_end_to_end_publish_idempotency_update_and_failure(self) -> None:
        initial_commits = self._remote_commit_count()
        self.assertEqual(initial_commits, 1)

        # (a) Initial publish succeeds, preserves manual page, removes excluded file
        r1 = self._run_publish()
        self.assertEqual(r1.returncode, 0, f"publish failed:\nSTDOUT:\n{r1.stdout}\nSTDERR:\n{r1.stderr}")
        self.assertEqual(self._remote_commit_count(), 2)

        inspect_clone = self.tmp / "inspect-after-r1"
        subprocess.run(["git", "clone", str(self.bare_remote), str(inspect_clone)], check=True, capture_output=True)
        self.assertTrue((inspect_clone / "Manual-Community-Notes.md").is_file())
        self.assertEqual(
            (inspect_clone / "Manual-Community-Notes.md").read_text(encoding="utf-8"),
            "# Manual Unmanaged Page\n",
        )
        self.assertFalse((inspect_clone / "PRIVATE-OldDraft.md").exists())
        self.assertTrue((inspect_clone / "Home.md").is_file())
        self.assertTrue((inspect_clone / "_Sidebar.md").is_file())
        self.assertTrue((inspect_clone / "_Footer.md").is_file())

        # (b) Second run is a strict 0-commit NO-OP
        r2 = self._run_publish()
        self.assertEqual(r2.returncode, 0, f"second publish failed:\n{r2.stdout}\n{r2.stderr}")
        self.assertIn("[NO-OP]", r2.stdout)
        self.assertEqual(self._remote_commit_count(), 2)

        # (c) Harmless source change triggers automatic commit & push
        faq_src = self.src_wiki / "FAQ.md"
        faq_src.write_text(faq_src.read_text(encoding="utf-8") + "\nAdditional community FAQ answer.\n", encoding="utf-8")
        generate.generate_wiki(
            repo_root=REPO_ROOT,
            wiki_dir=self.src_wiki,
            output_dir=self.gen_wiki,
            manifest_path=REPO_ROOT / "wiki" / "manifest.json",
            exclude_path=REPO_ROOT / "wiki" / "publish-exclude.json",
        )

        # First verify --dry-run does not create a commit
        r_dry = self._run_publish(["--dry-run"])
        self.assertEqual(r_dry.returncode, 0, f"dry-run failed:\n{r_dry.stdout}\n{r_dry.stderr}")
        self.assertIn("[DRY-RUN]", r_dry.stdout)
        self.assertEqual(self._remote_commit_count(), 2)

        # Now real publish pushes 1 commit
        r3 = self._run_publish(["--commit-message", "docs(wiki): test FAQ update"])
        self.assertEqual(r3.returncode, 0, f"third publish failed:\n{r3.stdout}\n{r3.stderr}")
        self.assertEqual(self._remote_commit_count(), 3)

        inspect_r3 = self.tmp / "inspect-after-r3"
        subprocess.run(["git", "clone", str(self.bare_remote), str(inspect_r3)], check=True, capture_output=True)
        self.assertIn("Additional community FAQ answer.", (inspect_r3 / "FAQ.md").read_text(encoding="utf-8"))
        self.assertTrue((inspect_r3 / "Manual-Community-Notes.md").is_file())

        # (d) Unreachable remote fails loudly and NEVER leaks secret tokens
        fake_secret = "ghp_SUPERSECRETTOKEN9876543210"
        bad_remote = str(self.tmp / "nonexistent-akshar.wiki.git")
        r_fail = subprocess.run(
            [
                "bash",
                str(REPO_ROOT / "scripts" / "wiki" / "publish.sh"),
                "--repo-root",
                str(REPO_ROOT),
                "--source-dir",
                str(self.gen_wiki),
                "--remote",
                bad_remote,
            ],
            capture_output=True,
            text=True,
            env={**os.environ, "WIKI_PUSH_TOKEN": fake_secret},
        )
        self.assertNotEqual(r_fail.returncode, 0)
        combined = r_fail.stdout + r_fail.stderr
        self.assertIn("Failed to clone Wiki repository", combined)
        self.assertNotIn(fake_secret, combined)


class TestCheckDocsImpact(unittest.TestCase):
    def test_flags_undocumented_significant_changes(self) -> None:
        res = check_docs_impact.evaluate_docs_impact(
            ["core/nepali-linguistics/src/commonMain/kotlin/org/akshar/linguistics/RomanizedNepaliTransliterator.kt"]
        )
        self.assertFalse(res["ok"])
        self.assertEqual(res["status"], "fail_docs_missing")
        self.assertIn("wiki/Akshar-Engine.md", res["suggested_docs"])

    def test_passes_when_docs_updated(self) -> None:
        res = check_docs_impact.evaluate_docs_impact(
            [
                "app/src/main/kotlin/dev/patrickgold/florisboard/ime/core/AksharDefaultSubtypes.kt",
                "wiki/Keyboard-Layouts.md",
            ]
        )
        self.assertTrue(res["ok"])
        self.assertEqual(res["status"], "pass_docs_updated")

    def test_passes_when_only_non_significant_files_changed(self) -> None:
        res = check_docs_impact.evaluate_docs_impact(["scripts/wiki/test_wiki.py"])
        self.assertTrue(res["ok"])
        self.assertEqual(res["status"], "pass_no_significant_changes")

    def test_honors_explicit_override_and_rejects_empty_override(self) -> None:
        ok_res = check_docs_impact.evaluate_docs_impact(
            ["benchmarks/datasets/romanized_words.jsonl"],
            metadata_text="chore: whitespace cleanup [docs-not-needed: formatting only, no item counts changed]",
        )
        self.assertTrue(ok_res["ok"])
        self.assertEqual(ok_res["status"], "pass_override")
        self.assertIn("formatting only", ok_res["override_reason"])

        bad_res = check_docs_impact.evaluate_docs_impact(
            ["corpus/manifests/catalog.json"],
            metadata_text="chore: tweak [docs-not-needed:   ]",
        )
        self.assertFalse(bad_res["ok"])
        self.assertEqual(bad_res["status"], "fail_docs_missing")

    def test_cli_with_real_git_diff(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            repo = Path(tmp)
            subprocess.run(["git", "init", str(repo)], check=True, capture_output=True)
            subprocess.run(["git", "-C", str(repo), "config", "user.name", "Tester"], check=True)
            subprocess.run(["git", "-C", str(repo), "config", "user.email", "tester@example.com"], check=True)

            target = repo / "app/src/main/kotlin/Example.kt"
            target.parent.mkdir(parents=True, exist_ok=True)
            target.write_text("class Example\n", encoding="utf-8")
            subprocess.run(["git", "-C", str(repo), "add", "-A"], check=True)
            subprocess.run(["git", "-C", str(repo), "commit", "-m", "initial"], check=True, capture_output=True)

            # Commit 2: significant change with no docs and no override -> must fail
            target.write_text("class Example { fun a() = 1 }\n", encoding="utf-8")
            subprocess.run(["git", "-C", str(repo), "add", "-A"], check=True)
            subprocess.run(["git", "-C", str(repo), "commit", "-m", "feat: update behavior"], check=True, capture_output=True)

            rc_fail = check_docs_impact.main(["--repo-root", str(repo), "--base", "HEAD~1", "--head", "HEAD"])
            self.assertEqual(rc_fail, 1)

            # Commit 3: significant change with explicit override -> must pass
            target.write_text("class Example { fun a() = 2 }\n", encoding="utf-8")
            subprocess.run(["git", "-C", str(repo), "add", "-A"], check=True)
            subprocess.run(
                [
                    "git",
                    "-C",
                    str(repo),
                    "commit",
                    "-m",
                    "refactor: internal constant [docs-not-needed: internal tuning only]",
                ],
                check=True,
                capture_output=True,
            )
            rc_pass = check_docs_impact.main(["--repo-root", str(repo), "--base", "HEAD~1", "--head", "HEAD"])
            self.assertEqual(rc_pass, 0)


if __name__ == "__main__":
    unittest.main()
