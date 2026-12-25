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

"""Generate deterministic, source-verified Akshar GitHub Wiki artifacts.

Extracts live project facts directly from repository source files (and
optionally GitHub Releases / Actions APIs with graceful offline fallback),
refreshes delimited ``AKSHAR:GENERATED`` blocks while preserving 100% of
human-authored prose, generates ``_Sidebar.md`` and ``_Footer.md``, and
computes a deterministic SHA-256 content hash for zero-diff idempotency.
"""

from __future__ import annotations

import argparse
import fnmatch
import hashlib
import json
import os
import re
import shutil
import subprocess
import sys
import unicodedata
import urllib.error
import urllib.request
import xml.etree.ElementTree as ET
from dataclasses import dataclass
from pathlib import Path
from typing import Any

try:
    import tomllib  # Python 3.11+
except ImportError:  # pragma: no cover - fallback for older Python 3
    tomllib = None  # type: ignore[assignment]

ANDROID_NS = "{http://schemas.android.com/apk/res/android}"

MARKER_RE = re.compile(
    r"(<!--\s*AKSHAR:GENERATED:START\s+id=\"([a-z0-9-]+)\"\s*-->)"
    r"(.*?)"
    r"(<!--\s*AKSHAR:GENERATED:END\s+id=\"\2\"\s*-->)",
    re.DOTALL,
)

FOOTER_HASH_RE = re.compile(
    r"\n?<!--\s*akshar-wiki-hash:\s*[0-9a-f]{64}\s*-->\s*$"
)


@dataclass(frozen=True)
class GitMeta:
    full_sha: str
    short_sha: str
    commit_date: str


def nfc(text: str) -> str:
    return unicodedata.normalize("NFC", text).replace("\r\n", "\n").replace("\r", "\n")


def read_text(path: Path) -> str:
    return path.read_text(encoding="utf-8")


def write_text_lf(path: Path, content: str) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    normalized = nfc(content)
    if not normalized.endswith("\n"):
        normalized += "\n"
    path.write_bytes(normalized.encode("utf-8"))


def load_json(path: Path) -> dict[str, Any]:
    with path.open("r", encoding="utf-8") as fh:
        return json.load(fh)


def parse_properties(path: Path) -> dict[str, str]:
    props: dict[str, str] = {}
    if not path.is_file():
        return props
    for raw_line in read_text(path).splitlines():
        line = raw_line.strip()
        if not line or line.startswith("#") or "=" not in line:
            continue
        key, value = line.split("=", 1)
        props[key.strip()] = value.strip().replace("\\:", ":")
    return props


def parse_toml_versions(path: Path) -> dict[str, str]:
    if not path.is_file():
        return {}
    text = read_text(path)
    if tomllib is not None:
        parsed = tomllib.loads(text)
        versions = parsed.get("versions", {})
        return {str(k): str(v) for k, v in versions.items()}

    # Minimal fallback parser for [versions] table if tomllib is unavailable.
    versions_out: dict[str, str] = {}
    in_versions = False
    for raw_line in text.splitlines():
        line = raw_line.strip()
        if not line or line.startswith("#"):
            continue
        if line.startswith("["):
            in_versions = line == "[versions]"
            continue
        if in_versions and "=" in line:
            k, v = line.split("=", 1)
            versions_out[k.strip()] = v.strip().strip('"').strip("'")
    return versions_out


def read_git_meta(repo_root: Path) -> GitMeta:
    try:
        proc = subprocess.run(
            ["git", "-C", str(repo_root), "log", "-1", "--format=%H%n%h%n%cs"],
            check=True,
            capture_output=True,
            text=True,
            timeout=10,
        )
        lines = [ln.strip() for ln in proc.stdout.splitlines() if ln.strip()]
        if len(lines) >= 3:
            return GitMeta(full_sha=lines[0], short_sha=lines[1], commit_date=lines[2])
    except (subprocess.SubprocessError, OSError):
        pass
    return GitMeta(full_sha="unknown", short_sha="unknown", commit_date="unknown")


def semver_sort_key(tag: str) -> tuple[int, int, int, int, str]:
    cleaned = tag.lstrip("vV")
    m = re.match(r"^(\d+)\.(\d+)\.(\d+)(?:-(.+))?$", cleaned)
    if not m:
        return (0, 0, 0, 0, tag)
    major, minor, patch = int(m.group(1)), int(m.group(2)), int(m.group(3))
    prerelease = m.group(4)
    # Stable release sorts above prerelease for same major.minor.patch
    is_stable = 1 if prerelease is None else 0
    return (major, minor, patch, is_stable, prerelease or "")


def blob_link(repo_url: str, branch: str, repo_root: Path, rel_path: str, label: str | None = None) -> str:
    clean_rel = rel_path.lstrip("/")
    display = label or f"`{clean_rel}`"
    target = repo_root / clean_rel
    if target.is_dir():
        return f"[{display}]({repo_url}/tree/{branch}/{clean_rel})"
    if target.is_file():
        return f"[{display}]({repo_url}/blob/{branch}/{clean_rel})"
    return display


def extract_manifest_permissions(manifest_path: Path) -> list[str]:
    if not manifest_path.is_file():
        return []
    tree = ET.parse(manifest_path)
    root = tree.getroot()
    perms: list[str] = []
    for elem in root.findall("uses-permission"):
        name = elem.attrib.get(f"{ANDROID_NS}name")
        if name:
            perms.append(name)
    return sorted(set(perms))


def extract_subtypes(subtypes_kt: Path) -> list[dict[str, str]]:
    if not subtypes_kt.is_file():
        return []
    text = read_text(subtypes_kt)
    # Extract LOCALE_* constants
    locales: dict[str, str] = {}
    for m in re.finditer(r'val\s+(LOCALE_[A-Z_]+)\s*=\s*FlorisLocale\.from\("([^"]+)",\s*"([^"]+)"\)', text):
        locales[m.group(1)] = f"{m.group(2)}-{m.group(3)}"

    results: list[dict[str, str]] = []
    start_re = re.compile(r"val\s+([A-Z0-9_]+)\s*=\s*Subtype\(")
    for m in start_re.finditer(text):
        name = m.group(1)
        pos = m.end()
        depth = 1
        while pos < len(text) and depth > 0:
            ch = text[pos]
            if ch == "(":
                depth += 1
            elif ch == ")":
                depth -= 1
            pos += 1
        body = text[m.end() : pos - 1]

        def _find(pattern: str, default: str = " - ") -> str:
            hit = re.search(pattern, body)
            return hit.group(1) if hit else default

        primary_raw = _find(r"primaryLocale\s*=\s*([A-Z0-9_]+)")
        primary = locales.get(primary_raw, primary_raw)
        secondary_hits = re.findall(r"(LOCALE_[A-Z_]+)", _find(r"secondaryLocales\s*=\s*([^\n]+)", ""))
        secondary = ", ".join(locales.get(s, s) for s in secondary_hits) if secondary_hits else "None"

        results.append(
            {
                "name": name,
                "id": _find(r"id\s*=\s*(\d+)L"),
                "primary_locale": primary,
                "secondary_locales": secondary,
                "characters": _find(r'characters\s*=\s*extCoreLayout\("([^"]+)"\)'),
                "symbols": _find(r'symbols\s*=\s*extCoreLayout\("([^"]+)"\)', "default"),
                "numeric_row": _find(r'numericRow\s*=\s*extCoreLayout\("([^"]+)"\)', "default"),
                "composer": _find(r'composer\s*=\s*extCoreComposer\("([^"]+)"\)'),
                "currency": _find(r'currencySet\s*=\s*extCoreCurrencySet\("([^"]+)"\)'),
                "popup_mapping": _find(r'popupMapping\s*=\s*extCorePopupMapping\("([^"]+)"\)'),
                "nlp": _find(r"suggestion\s*=\s*([A-Za-z0-9_]+)\.ProviderId"),
            }
        )
    return results


def extract_nepali_layouts(layouts_ext_json: Path, repo_root: Path) -> list[dict[str, Any]]:
    if not layouts_ext_json.is_file():
        return []
    data = load_json(layouts_ext_json)
    layouts_root = layouts_ext_json.parent / "layouts"
    entries: list[dict[str, Any]] = []
    interesting_tokens = ("nepali", "devanagari", "bakaman")
    for group_name, items in data.get("layouts", {}).items():
        if not isinstance(items, list):
            continue
        for item in items:
            layout_id = str(item.get("id", ""))
            if any(tok in layout_id.lower() for tok in interesting_tokens) or (
                group_name == "characters" and layout_id == "qwerty"
            ):
                json_rel = f"app/src/main/assets/ime/keyboard/org.florisboard.layouts/layouts/{group_name}/{layout_id}.json"
                exists = (layouts_root / group_name / f"{layout_id}.json").is_file()
                entries.append(
                    {
                        "group": group_name,
                        "id": layout_id,
                        "label": str(item.get("label", layout_id)),
                        "authors": ", ".join(str(a) for a in item.get("authors", [])),
                        "direction": str(item.get("direction", "ltr")),
                        "rel_path": json_rel if exists else "",
                    }
                )
    return entries


def extract_kmp_targets(kmp_gradle: Path, repo_root: Path) -> dict[str, Any]:
    info: dict[str, Any] = {
        "jvm_target": "JVM_11",
        "xcframework_name": "NepaliLinguisticsKit",
        "apple_targets": [],
        "is_static": False,
        "swift_files": [],
    }
    if kmp_gradle.is_file():
        text = read_text(kmp_gradle)
        m_jvm = re.search(r"JvmTarget\.([A-Z0-9_]+)", text)
        if m_jvm:
            info["jvm_target"] = m_jvm.group(1)
        m_xcf = re.search(r'XCFramework\("([^"]+)"\)', text)
        if m_xcf:
            info["xcframework_name"] = m_xcf.group(1)
        apple_targets = re.findall(r"\b(iosX64|iosArm64|iosSimulatorArm64|macosArm64|macosX64)\s*\(\)", text)
        info["apple_targets"] = sorted(set(apple_targets), key=lambda x: ["iosArm64", "iosSimulatorArm64", "iosX64"].index(x) if x in ["iosArm64", "iosSimulatorArm64", "iosX64"] else 99)
        info["is_static"] = "isStatic = true" in text

    ios_sources = repo_root / "ios" / "AksharKeyboard" / "Sources"
    if ios_sources.is_dir():
        info["swift_files"] = sorted(
            str(p.relative_to(repo_root)).replace(os.sep, "/")
            for p in ios_sources.glob("*.swift")
        )
    return info


def extract_kmp_public_apis(linguistics_dir: Path, repo_root: Path) -> list[dict[str, str]]:
    if not linguistics_dir.is_dir():
        return []
    decl_re = re.compile(
        r"^(?P<mods>(?:(?:public|sealed|data|enum|value|annotation|abstract|open)\s+)*)"
        r"(?P<kind>class|object|interface)\s+"
        r"(?P<name>[A-Z][A-Za-z0-9_]*)\b"
    )
    apis: list[dict[str, str]] = []
    for kt_file in sorted(linguistics_dir.glob("*.kt")):
        rel_path = str(kt_file.relative_to(repo_root)).replace(os.sep, "/")
        lines = read_text(kt_file).splitlines()
        for idx, line in enumerate(lines):
            # Only top-level declarations (zero indentation) and never private/internal
            if not line or line[0].isspace():
                continue
            if re.match(r"^(?:private|internal|protected)\b", line):
                continue
            m = decl_re.match(line)
            if not m:
                continue
            mods = " ".join(m.group("mods").split())
            kind = f"{mods} {m.group('kind')}".strip()
            name = m.group("name")
            # Extract preceding KDoc first sentence if available
            summary = _extract_preceding_kdoc(lines, idx)
            apis.append(
                {
                    "name": name,
                    "kind": kind,
                    "file": kt_file.name,
                    "rel_path": rel_path,
                    "summary": summary,
                }
            )
    return apis


def _extract_preceding_kdoc(lines: list[str], decl_idx: int) -> str:
    i = decl_idx - 1
    while i >= 0 and (lines[i].strip() == "" or lines[i].strip().startswith("@")):
        i -= 1
    if i < 0 or not lines[i].strip().endswith("*/"):
        return "Public API declaration"
    doc_lines: list[str] = []
    while i >= 0:
        doc_lines.append(lines[i])
        if lines[i].strip().startswith("/**"):
            break
        i -= 1
    doc_lines.reverse()
    cleaned: list[str] = []
    for raw in doc_lines:
        s = raw.strip()
        if s.startswith("/**"):
            s = s[3:].strip()
        if s.endswith("*/"):
            s = s[:-2].strip()
        if s.startswith("*"):
            s = s[1:].strip()
        if s.startswith("@"):
            break
        if s:
            cleaned.append(s)
        elif cleaned:
            break
    joined = " ".join(cleaned)
    joined = re.sub(r"\s+", " ", joined).strip()
    if not joined:
        return "Public API declaration"
    # Keep first sentence concise for Markdown tables
    sentence = re.split(r"(?<=[.!?])\s+", joined, maxsplit=1)[0]
    if len(sentence) > 140:
        sentence = sentence[:137].rstrip() + "..."
    return sentence.replace("|", "\\|")


def extract_dict_provenances(repo_root: Path) -> list[dict[str, Any]]:
    dict_root = repo_root / "app" / "src" / "main" / "assets" / "ime" / "dict"
    if not dict_root.is_dir():
        return []
    entries: list[dict[str, Any]] = []
    for prov_file in sorted(dict_root.glob("*/PROVENANCE.json")):
        data = load_json(prov_file)
        data["_rel_path"] = str(prov_file.relative_to(repo_root)).replace(os.sep, "/")
        entries.append(data)
    return entries


LEXICON_DATASET_ID = "akshar-ne-lexicon-v1"
LEXICON_PAGE = "docs/LEXICON_PROVENANCE.md"


def lexicon_marks(repo_root: Path) -> dict[str, str]:
    """Facts of the shipped Nepali lexicon, each inside the marker ``tools/provenance/sync.py`` keeps in step.

    The numbers come from ``lexicon_manifest`` in the Nepali ``PROVENANCE.json``. Because every value is
    written inside its marker, ``python3 tools/provenance/sync.py`` refreshes the committed wiki pages after
    a rebuild of the lexicon without running this generator. Empty when the record has no manifest.
    """
    tool = repo_root / "tools" / "provenance" / "sync.py"
    if not tool.is_file():
        return {}
    import importlib.util

    spec = importlib.util.spec_from_file_location("akshar_provenance_sync", tool)
    if spec is None or spec.loader is None:
        return {}
    module = importlib.util.module_from_spec(spec)
    sys.modules.setdefault("akshar_provenance_sync", module)
    try:
        spec.loader.exec_module(module)
        return dict(module.marked_values(repo_root))
    except SystemExit:
        return {}


def _lex(facts: dict[str, Any], key: str, plain: Any) -> str:
    """The marked value when it states the same number as [plain], else [plain] itself."""
    marked = facts.get("lexicon_marks", {}).get(key)
    shown = plain if isinstance(plain, str) else _fmt_int(plain)
    if marked and re.sub(r"<!--.*?-->", "", marked) == shown:
        return marked
    return shown


def count_tests_in_file(path: Path) -> int:
    text = read_text(path)
    if path.suffix == ".kt":
        at_tests = len(re.findall(r"@Test\b", text))
        kotest_cases = len(re.findall(r'\b(?:test|should|it)\s*\(\s*"', text))
        return max(at_tests, kotest_cases)
    if path.suffix == ".py":
        return len(re.findall(r"^\s*def\s+test_[A-Za-z0-9_]+\s*\(", text, flags=re.MULTILINE))
    if path.suffix in (".ts", ".js"):
        return len(re.findall(r"\b(?:it|test)\s*\(\s*['\"`]", text))
    return 0


def extract_test_suites(repo_root: Path) -> list[dict[str, Any]]:
    specs = [
        (
            "Akshar Engine (KMP `commonTest`)",
            "core/nepali-linguistics/src/commonTest",
            "*Test*.kt",
            "`./gradlew :core:nepali-linguistics:jvmTest`",
        ),
        (
            "Android App Unit Tests",
            "app/src/test",
            "*Test*.kt",
            "`./gradlew :app:testOfflineDebugUnitTest :app:testFullDebugUnitTest`",
        ),
        (
            "Dictionary Pipeline Tests",
            "tools/dict-pipeline",
            "test_*.py",
            "`python3 -B -m unittest -v tools/dict-pipeline/test_pipeline.py`",
        ),
        (
            "CycloneDX SBOM & Compliance Tests",
            "tools/sbom",
            "test_*.py",
            "`python3 -B -m unittest -v tools/sbom/test_sbom.py`",
        ),
        (
            "Akshar Corpus CLI Tests",
            "tools/corpus",
            "test_*.py",
            "`python3 -B -m unittest -v tools/corpus/test_corpus.py`",
        ),
        (
            "Akshar Benchmark Tests",
            "benchmarks/tools",
            "test_*.py",
            "`python3 -B -m unittest discover -v -s benchmarks/tools -p 'test_*.py'`",
        ),
        (
            "Website & Akshar Lab Tests",
            "website/src",
            "*.test.ts",
            "`cd website && npm test`",
        ),
        (
            "Wiki Automation Tests",
            "scripts/wiki",
            "test_*.py",
            "`python3 -B -m unittest -v scripts/wiki/test_wiki.py`",
        ),
        (
            "Project Automation Tests",
            "scripts/project",
            "test_*.py",
            "`python3 -B -m unittest -v scripts/project/test_project_automation.py`",
        ),
    ]
    suites: list[dict[str, Any]] = []
    for label, rel_dir, glob_pattern, command in specs:
        base = repo_root / rel_dir
        files = sorted(base.rglob(glob_pattern)) if base.is_dir() else []
        if glob_pattern == "*.test.ts" and base.is_dir():
            files = sorted(set(files) | set(base.rglob("*.spec.ts")))
        test_count = sum(count_tests_in_file(f) for f in files)
        suites.append(
            {
                "label": label,
                "rel_dir": rel_dir,
                "file_count": len(files),
                "test_count": test_count,
                "command": command,
                "files": [str(f.relative_to(repo_root)).replace(os.sep, "/") for f in files],
            }
        )
    return suites


def extract_local_release_notes(repo_root: Path) -> list[dict[str, Any]]:
    notes_dir = repo_root / ".github" / "release-notes"
    if not notes_dir.is_dir():
        return []
    releases: list[dict[str, Any]] = []
    for md_file in notes_dir.glob("*.md"):
        tag = md_file.stem
        text = read_text(md_file)
        title = tag
        for line in text.splitlines():
            if line.startswith("# "):
                title = line[2:].strip()
                break
        is_prerelease = bool(re.search(r"-(alpha|beta|rc)", tag, flags=re.IGNORECASE))
        apk_names = sorted(set(re.findall(r"\b(akshar-[A-Za-z0-9._-]+\.apk)\b", text)))
        releases.append(
            {
                "tag": tag,
                "title": title,
                "prerelease": is_prerelease,
                "notes_rel_path": str(md_file.relative_to(repo_root)).replace(os.sep, "/"),
                "expected_apks": apk_names,
            }
        )
    releases.sort(key=lambda r: semver_sort_key(r["tag"]), reverse=True)
    return releases


def extract_changelog_sections(changelog_path: Path, max_sections: int = 2) -> list[dict[str, Any]]:
    if not changelog_path.is_file():
        return []
    text = read_text(changelog_path)
    matches = list(re.finditer(r"^##\s+(.+)$", text, flags=re.MULTILINE))
    sections: list[dict[str, Any]] = []
    for idx, m in enumerate(matches[:max_sections]):
        heading = m.group(1).strip()
        start = m.end()
        end = matches[idx + 1].start() if idx + 1 < len(matches) else len(text)
        body = text[start:end].strip()
        # Extract top-level bullet points cleanly (capped to stay concise)
        bullets: list[str] = []
        for ln in body.splitlines():
            stripped = ln.strip()
            if stripped.startswith("- "):
                bullets.append(stripped)
        sections.append(
            {
                "heading": heading,
                "bullets": bullets[:10],
                "total_bullets": len(bullets),
            }
        )
    return sections


def fetch_github_json(url: str, token: str | None) -> Any | None:
    headers = {
        "Accept": "application/vnd.github+json",
        "User-Agent": "Akshar-Wiki-Generator/1.0",
        "X-GitHub-Api-Version": "2022-11-28",
    }
    if token:
        headers["Authorization"] = f"Bearer {token}"
    req = urllib.request.Request(url, headers=headers, method="GET")
    try:
        with urllib.request.urlopen(req, timeout=10) as resp:
            if getattr(resp, "status", 200) != 200:
                return None
            return json.loads(resp.read().decode("utf-8"))
    except (urllib.error.URLError, urllib.error.HTTPError, TimeoutError, json.JSONDecodeError, OSError):
        return None


def fetch_github_project_v2(
    owner: str,
    project_title: str,
    token: str | None,
) -> dict[str, Any] | None:
    if not token:
        return None
    query = """
    query($login: String!) {
      user(login: $login) {
        projectsV2(first: 20) {
          nodes {
            id
            number
            title
            url
            public
            items(first: 100) {
              totalCount
              nodes {
                content {
                  ... on Issue {
                    number
                    state
                  }
                }
                fieldValueByName(name: "Status") {
                  ... on ProjectV2ItemFieldSingleSelectValue {
                    name
                  }
                }
              }
            }
          }
        }
      }
    }
    """
    payload = json.dumps({"query": query, "variables": {"login": owner}}).encode("utf-8")
    headers = {
        "Accept": "application/vnd.github+json",
        "Authorization": f"Bearer {token}",
        "Content-Type": "application/json; charset=utf-8",
        "User-Agent": "Akshar-Wiki-Generator/1.0",
    }
    req = urllib.request.Request("https://api.github.com/graphql", data=payload, headers=headers, method="POST")
    try:
        with urllib.request.urlopen(req, timeout=15) as resp:
            if getattr(resp, "status", 200) != 200:
                return None
            parsed = json.loads(resp.read().decode("utf-8"))
    except (urllib.error.URLError, urllib.error.HTTPError, TimeoutError, json.JSONDecodeError, OSError):
        return None

    if not isinstance(parsed, dict) or parsed.get("errors"):
        return None
    nodes = (((parsed.get("data") or {}).get("user") or {}).get("projectsV2") or {}).get("nodes") or []
    matched = next(
        (n for n in nodes if isinstance(n, dict) and str(n.get("title") or "") == project_title),
        None,
    )
    if not matched:
        return None

    items_conn = matched.get("items") or {}
    item_nodes = items_conn.get("nodes") or []
    status_counts: dict[str, int] = {}
    for node in item_nodes:
        if not isinstance(node, dict):
            continue
        fv = node.get("fieldValueByName") or {}
        st_name = str(fv.get("name") or "Unassigned")
        status_counts[st_name] = status_counts.get(st_name, 0) + 1

    return {
        "number": int(matched.get("number") or 0),
        "title": str(matched.get("title") or project_title),
        "url": str(matched.get("url") or f"https://github.com/users/{owner}/projects"),
        "public": bool(matched.get("public", False)),
        "total_items": int(items_conn.get("totalCount") or len(item_nodes)),
        "status_counts": status_counts,
    }


def fetch_github_live_data(repository: str, project_title: str = "Akshar - Development & Ecosystem") -> dict[str, Any]:
    token = os.environ.get("GITHUB_TOKEN") or os.environ.get("WIKI_PUSH_TOKEN") or None
    project_token = os.environ.get("PROJECT_TOKEN") or None
    live: dict[str, Any] = {
        "fetched": False,
        "releases": [],
        "latest_ci": None,
        "milestones": [],
        "issue_stats": None,
        "project_v2": None,
    }

    releases_raw = fetch_github_json(
        f"https://api.github.com/repos/{repository}/releases?per_page=10",
        token,
    )
    if isinstance(releases_raw, list):
        live["fetched"] = True
        verified_releases: list[dict[str, Any]] = []
        expected_prefix = f"https://github.com/{repository}/releases/download/"
        for rel in releases_raw:
            if not isinstance(rel, dict):
                continue
            # NEVER mark draft releases as downloadable
            if rel.get("draft", False):
                continue
            tag = str(rel.get("tag_name") or "").strip()
            html_url = str(rel.get("html_url") or "").strip()
            if not tag or not html_url.startswith(f"https://github.com/{repository}/"):
                continue
            assets_verified: list[dict[str, Any]] = []
            for asset in rel.get("assets", []) or []:
                if not isinstance(asset, dict):
                    continue
                state = str(asset.get("state") or "uploaded")
                size = int(asset.get("size") or 0)
                dl_url = str(asset.get("browser_download_url") or "")
                name = str(asset.get("name") or "")
                # Strict check: only uploaded, non-empty assets on canonical release download URL
                if state == "uploaded" and size > 0 and dl_url.startswith(expected_prefix) and name:
                    assets_verified.append(
                        {
                            "name": name,
                            "size": size,
                            "download_url": dl_url,
                        }
                    )
            assets_verified.sort(key=lambda a: a["name"])
            verified_releases.append(
                {
                    "tag": tag,
                    "name": str(rel.get("name") or tag),
                    "prerelease": bool(rel.get("prerelease", False)),
                    "published_at": str(rel.get("published_at") or "")[:10],
                    "html_url": html_url,
                    "assets": assets_verified,
                }
            )
        verified_releases.sort(key=lambda r: semver_sort_key(r["tag"]), reverse=True)
        live["releases"] = verified_releases

    runs_raw = fetch_github_json(
        f"https://api.github.com/repos/{repository}/actions/workflows/android.yml/runs?branch=main&status=completed&per_page=1",
        token,
    )
    if isinstance(runs_raw, dict):
        runs = runs_raw.get("workflow_runs")
        if isinstance(runs, list) and runs:
            run = runs[0]
            if isinstance(run, dict):
                live["latest_ci"] = {
                    "conclusion": str(run.get("conclusion") or "unknown"),
                    "head_sha": str(run.get("head_sha") or "")[:8],
                    "html_url": str(run.get("html_url") or ""),
                    "created_at": str(run.get("created_at") or "")[:10],
                }

    milestones_raw = fetch_github_json(
        f"https://api.github.com/repos/{repository}/milestones?state=all&per_page=30",
        token,
    )
    if isinstance(milestones_raw, list):
        parsed_milestones: list[dict[str, Any]] = []
        for ms in milestones_raw:
            if not isinstance(ms, dict):
                continue
            title = str(ms.get("title") or "").strip()
            if not title:
                continue
            parsed_milestones.append(
                {
                    "number": int(ms.get("number") or 0),
                    "title": title,
                    "state": str(ms.get("state") or "open"),
                    "open_issues": int(ms.get("open_issues") or 0),
                    "closed_issues": int(ms.get("closed_issues") or 0),
                    "html_url": str(ms.get("html_url") or f"https://github.com/{repository}/milestones"),
                }
            )
        parsed_milestones.sort(key=lambda m: m["number"])
        live["milestones"] = parsed_milestones

    issues_raw = fetch_github_json(
        f"https://api.github.com/repos/{repository}/issues?state=open&per_page=100",
        token,
    )
    if isinstance(issues_raw, list):
        open_issues = [item for item in issues_raw if isinstance(item, dict) and "pull_request" not in item]
        blockers = 0
        good_first = 0
        help_wanted = 0
        for item in open_issues:
            label_names = {
                str(lbl.get("name") or "").lower()
                for lbl in (item.get("labels") or [])
                if isinstance(lbl, dict)
            }
            if "release-blocker" in label_names:
                blockers += 1
            if "good first issue" in label_names:
                good_first += 1
            if "help wanted" in label_names:
                help_wanted += 1
        live["issue_stats"] = {
            "open_issues_total": len(open_issues),
            "truncated": len(issues_raw) >= 100,
            "release_blockers": blockers,
            "good_first_issues": good_first,
            "help_wanted": help_wanted,
        }

    owner = repository.split("/", 1)[0] if "/" in repository else "Rajsitaula"
    live["project_v2"] = fetch_github_project_v2(owner, project_title, project_token)
    return live


def collect_repo_facts(
    repo_root: Path,
    manifest: dict[str, Any],
    fetch_github_api: bool = False,
) -> dict[str, Any]:
    gradle_props = parse_properties(repo_root / "gradle.properties")
    tools_versions = parse_toml_versions(repo_root / "gradle" / "tools.versions.toml")
    libs_versions = parse_toml_versions(repo_root / "gradle" / "libs.versions.toml")
    wrapper_props = parse_properties(repo_root / "gradle" / "wrapper" / "gradle-wrapper.properties")

    dist_url = wrapper_props.get("distributionUrl", "")
    m_gradle = re.search(r"gradle-([0-9.]+)-", dist_url)
    gradle_version = m_gradle.group(1) if m_gradle else "unknown"

    base_perms = extract_manifest_permissions(repo_root / "app" / "src" / "main" / "AndroidManifest.xml")
    full_only_perms = extract_manifest_permissions(repo_root / "app" / "src" / "full" / "AndroidManifest.xml")
    # `voice` is the build name of the Offline Complete Edition.
    voice_only_perms = extract_manifest_permissions(repo_root / "app" / "src" / "voice" / "AndroidManifest.xml")

    subtypes = extract_subtypes(
        repo_root / "app" / "src" / "main" / "kotlin" / "dev" / "patrickgold" / "florisboard" / "ime" / "core" / "AksharDefaultSubtypes.kt"
    )
    layouts = extract_nepali_layouts(
        repo_root / "app" / "src" / "main" / "assets" / "ime" / "keyboard" / "org.florisboard.layouts" / "extension.json",
        repo_root,
    )
    kmp_targets = extract_kmp_targets(repo_root / "core" / "nepali-linguistics" / "build.gradle.kts", repo_root)
    kmp_apis = extract_kmp_public_apis(
        repo_root / "core" / "nepali-linguistics" / "src" / "commonMain" / "kotlin" / "org" / "akshar" / "linguistics",
        repo_root,
    )

    corpus_catalog_path = repo_root / "corpus" / "manifests" / "catalog.json"
    corpus_catalog = load_json(corpus_catalog_path) if corpus_catalog_path.is_file() else {}
    dict_provenances = extract_dict_provenances(repo_root)

    bench_manifest_path = repo_root / "benchmarks" / "datasets" / "MANIFEST.json"
    bench_manifest = load_json(bench_manifest_path) if bench_manifest_path.is_file() else {}

    test_suites = extract_test_suites(repo_root)
    local_releases = extract_local_release_notes(repo_root)
    changelog_sections = extract_changelog_sections(repo_root / "CHANGELOG.md", max_sections=2)
    git_meta = read_git_meta(repo_root)

    project_cfg_path = repo_root / "scripts" / "project" / "config.json"
    project_cfg = load_json(project_cfg_path) if project_cfg_path.is_file() else {}
    project_title = str((project_cfg.get("project") or {}).get("name") or "Akshar - Development & Ecosystem")

    github_live = (
        fetch_github_live_data(
            str(manifest.get("repository", "Rajsitaula/akshar")),
            project_title=project_title,
        )
        if fetch_github_api
        else {
            "fetched": False,
            "releases": [],
            "latest_ci": None,
            "milestones": [],
            "issue_stats": None,
            "project_v2": None,
        }
    )

    return {
        "repo_url": str(manifest.get("repo_url", "https://github.com/Rajsitaula/akshar")),
        "wiki_url": str(manifest.get("wiki_url", "https://github.com/Rajsitaula/akshar/wiki")),
        "branch": str(manifest.get("default_branch", "main")),
        "git": git_meta,
        "gradle": gradle_props,
        "gradle_version": gradle_version,
        "tools_versions": tools_versions,
        "libs_versions": libs_versions,
        "base_permissions": base_perms,
        "full_only_permissions": full_only_perms,
        "voice_only_permissions": voice_only_perms,
        "subtypes": subtypes,
        "layouts": layouts,
        "kmp_targets": kmp_targets,
        "kmp_apis": kmp_apis,
        "corpus_catalog": corpus_catalog,
        "dict_provenances": dict_provenances,
        "lexicon_marks": lexicon_marks(repo_root),
        "bench_manifest": bench_manifest,
        "test_suites": test_suites,
        "local_releases": local_releases,
        "changelog_sections": changelog_sections,
        "github_live": github_live,
    }


def _fmt_int(value: Any) -> str:
    try:
        return f"{int(value):,}"
    except (TypeError, ValueError):
        return str(value)


def _fmt_bytes(size: int) -> str:
    if size >= 1024 * 1024:
        return f"{size / (1024 * 1024):.1f} MB"
    if size >= 1024:
        return f"{size / 1024:.1f} KB"
    return f"{size} B"


def _nepali_origins(facts: dict[str, Any]) -> tuple[int, int, int]:
    """Entries by origin as the build recorded them: Hunspell vocabulary, own lists, admitted words."""
    for prov in facts["dict_provenances"]:
        if str(prov.get("locale", "")).startswith("ne"):
            per_origin = prov.get("lexicon_manifest", {}).get("entries", {}).get("per_origin", {})
            return (
                int(per_origin.get("mpp-hunspell", 0)),
                int(per_origin.get("akshar-own-lists", 0)),
                int(per_origin.get("admitted-words", 0)),
            )
    return 0, 0, 0


def _nepali_lexicon_cell(facts: dict[str, Any], ne_words: int, nepali: bool, link: Any) -> str:
    hunspell, own, admitted = _nepali_origins(facts)
    total = _lex(facts, "entries", ne_words)
    page = link(LEXICON_PAGE, "नेपाली शब्दभण्डारको स्रोत" if nepali else "Lexicon provenance")
    if not (hunspell or own or admitted):
        return f"{total} नेपाली ({page})" if nepali else f"{total} Nepali entries ({page})"
    h, o, a = _lex(facts, "from-hunspell", hunspell), _lex(facts, "from-own-lists", own), _lex(facts, "from-admitted", admitted)
    if nepali:
        return (
            f"{total} नेपाली ({h} MPP Hunspell शब्दकोशबाट, LGPL-2.1-only; {o} परियोजनाका आफ्नै सूचीबाट; "
            f"{a} खुला स्रोतको प्रमाणका आधारमा थपिएका; स्रोत र लाइसेन्स: {page})"
        )
    return (
        f"{total} Nepali entries ({h} from the MPP Hunspell dictionary, LGPL-2.1-only; {o} from the project's own "
        f"lists; {a} admitted on the evidence of open sources; sources and licences of the parts: {page})"
    )


def _dict_word_counts(facts: dict[str, Any]) -> tuple[int, int, int]:
    ne_words = 0
    ne_base_words = 0
    en_words = 0
    for prov in facts["dict_provenances"]:
        locale = str(prov.get("locale", ""))
        total = int(prov.get("counts", {}).get("total_words", 0))
        if locale.startswith("ne"):
            ne_base_words = total
            akd_entries = int(prov.get("outputs", {}).get("akshar_ne_v1.akd", {}).get("entries", 0))
            ne_words = akd_entries if akd_entries > 0 else total
        elif locale.startswith("en"):
            en_words = total
    return ne_words, ne_base_words, en_words


def render_blocks(facts: dict[str, Any], repo_root: Path) -> dict[str, str]:
    repo_url = facts["repo_url"]
    branch = facts["branch"]
    g = facts["gradle"]
    version = g.get("projectVersionName", "unknown")
    app_id = g.get("projectApplicationId", "org.projectakshar.keyboard")
    min_sdk = g.get("projectMinSdk", "26")
    target_sdk = g.get("projectTargetSdk", "36")
    compile_sdk = g.get("projectCompileSdk", "36")
    version_code = g.get("projectVersionCode", "unknown")

    ne_words, ne_base_words, en_words = _dict_word_counts(facts)
    kmp_api_count = len(facts["kmp_apis"])
    bench_total = facts["bench_manifest"].get("total_seed_items", 0)
    bench_target = facts["bench_manifest"].get("target_full_benchmark_size", 5000)
    total_test_files = sum(s["file_count"] for s in facts["test_suites"])
    total_test_cases = sum(s["test_count"] for s in facts["test_suites"])

    base_perms = facts["base_permissions"]
    full_perms = sorted(set(base_perms) | set(facts["full_only_permissions"]))
    voice_perms = sorted(set(base_perms) | set(facts.get("voice_only_permissions", [])))
    offline_has_internet = "android.permission.INTERNET" in base_perms
    offline_has_mic = "android.permission.RECORD_AUDIO" in base_perms

    link = lambda rel, lbl=None: blob_link(repo_url, branch, repo_root, rel, lbl)

    blocks: dict[str, str] = {}

    # 1. home-status
    offline_perm_note = (
        "Zero `INTERNET`, zero `RECORD_AUDIO`"
        if (not offline_has_internet and not offline_has_mic)
        else "Check AndroidManifest.xml"
    )
    live_releases = facts["github_live"].get("releases", []) if facts["github_live"].get("fetched") else []
    latest_ci = facts["github_live"].get("latest_ci")
    home_rows = [
        "| Metric | Current Verified Value | Source |",
        "| :--- | :--- | :--- |",
        f"| **Current Version** | `{version}` (versionCode `{version_code}`, Early Alpha - not yet production-ready) | {link('gradle.properties')} |",
    ]
    if live_releases:
        top_rel = live_releases[0]
        home_rows.append(
            f"| **Latest Published Release** | [`{top_rel['tag']}`]({top_rel['html_url']}) ({top_rel['published_at'] or 'published'}, {len(top_rel['assets'])} verified asset(s)) | [GitHub Releases]({repo_url}/releases) |"
        )
    if latest_ci:
        ci_url = latest_ci["html_url"] or f"{repo_url}/actions/workflows/android.yml"
        home_rows.append(
            f"| **Latest `Akshar CI` (`main`)** | [`{latest_ci['conclusion']}`]({ci_url}) at `{latest_ci['head_sha']}` ({latest_ci['created_at']}) | {link('.github/workflows/android.yml', '`Akshar CI`')} |"
        )
    project_v2 = facts["github_live"].get("project_v2")
    if isinstance(project_v2, dict) and project_v2.get("url"):
        vis_label = "Public" if project_v2.get("public") else "Private"
        home_rows.append(
            f"| **GitHub Project Board** | [{project_v2['title']}]({project_v2['url']}) ({vis_label}, {project_v2['total_items']} tracked item(s)) | {link('docs/PROJECT_MANAGEMENT.md', '`PROJECT_MANAGEMENT.md`')} |"
        )
    home_rows.extend(
        [
            f"| **Application ID** | `{app_id}` (`.debug` suffix on debug builds) | {link('gradle.properties')} |",
            f"| **Android Support** | Android 8.0+ (`minSdk` `{min_sdk}`, `targetSdk` `{target_sdk}`, `compileSdk` `{compile_sdk}`) | {link('gradle.properties')} |",
            f"| **Strict Offline Permissions** | {offline_perm_note} (`{len(base_perms)}` manifest permissions) | {link('app/src/main/AndroidManifest.xml')} |",
            f"| **Bundled Offline Dictionaries** | {_nepali_lexicon_cell(facts, ne_words, False, link)} + {_fmt_int(en_words)} English words (SCOWL Permissive) | {link('app/src/main/assets/ime/dict/ne_NP/PROVENANCE.json', '`PROVENANCE.json`')} |",
            f"| **Shared KMP Engine API** | {kmp_api_count} public declarations (`JVM` + `{facts['kmp_targets']['xcframework_name']}` XCFramework) | {link('core/nepali-linguistics/build.gradle.kts')} |",
            f"| **Benchmark Seed Suite** | {_fmt_int(bench_total)} provisional seed items (target: {_fmt_int(bench_target)}) | {link('benchmarks/datasets/MANIFEST.json')} |",
            f"| **Automated Test Suites** | {total_test_files} test files ({_fmt_int(total_test_cases)} test cases across KMP, Android, Python, Website) | {link('.github/workflows/android.yml', '`Akshar CI`')} |",
            f"| **Source Snapshot** | Commit `{facts['git'].short_sha}` ({facts['git'].commit_date}) | [{facts['git'].short_sha}]({repo_url}/commit/{facts['git'].full_sha}) |"
            if facts["git"].full_sha != "unknown"
            else "| **Source Snapshot** | Local workspace snapshot | - |",
        ]
    )
    blocks["home-status"] = "\n".join(home_rows)

    # 2. home-status-ne
    blocks["home-status-ne"] = "\n".join(
        [
            "| विवरण | प्रमाणित वर्तमान अवस्था | स्रोत |",
            "| :--- | :--- | :--- |",
            f"| **हालको संस्करण** | `{version}` (प्रारम्भिक अल्फा - अझै उत्पादन-तयार होइन) | {link('gradle.properties')} |",
            f"| **एप्लिकेसन आईडी** | `{app_id}` (डिबग बिल्डमा `.debug`) | {link('gradle.properties')} |",
            f"| **एन्ड्रोइड समर्थन** | Android 8.0+ (`minSdk` `{min_sdk}`, `targetSdk` `{target_sdk}`) | {link('gradle.properties')} |",
            f"| **कठोर अफलाइन अनुमति** | `INTERNET` र `RECORD_AUDIO` शून्य ({len(base_perms)} अनुमति मात्र) | {link('app/src/main/AndroidManifest.xml')} |",
            f"| **अफलाइन शब्दकोश** | {_nepali_lexicon_cell(facts, ne_words, True, link)} + {_fmt_int(en_words)} अंग्रेजी (SCOWL) | {link('app/src/main/assets/ime/dict/ne_NP/PROVENANCE.json', '`PROVENANCE.json`')} |",
            f"| **साझा KMP इन्जिन** | {kmp_api_count} सार्वजनिक API (`JVM` + `{facts['kmp_targets']['xcframework_name']}`) | {link('core/nepali-linguistics/build.gradle.kts')} |",
            f"| **बेन्चमार्क बीज सेट** | {_fmt_int(bench_total)} बीज परीक्षण उदाहरण (लक्ष्य: {_fmt_int(bench_target)}) | {link('benchmarks/datasets/MANIFEST.json')} |",
            f"| **स्वचालित परीक्षणहरू** | {total_test_files} परीक्षण फाइलहरू ({_fmt_int(total_test_cases)} परीक्षण केसहरू) | {link('.github/workflows/android.yml', '`Akshar CI`')} |",
        ]
    )

    # 3 & 4. installation-releases & installation-releases-ne
    blocks["installation-releases"] = _render_installation_releases(facts, repo_root, nepali=False)
    blocks["installation-releases-ne"] = _render_installation_releases(facts, repo_root, nepali=True)

    # 5. layouts-matrix
    subtype_rows = [
        "### Default First-Launch Subtypes",
        "",
        "| ID | Subtype | Locale(s) | Character Layout | Numeric Row | Composer | Popup Mapping | NLP Provider |",
        "| :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- |",
    ]
    for st in facts["subtypes"]:
        loc = st["primary_locale"] if st["secondary_locales"] == "None" else f"{st['primary_locale']} + {st['secondary_locales']}"
        subtype_rows.append(
            f"| `{st['id']}` | `{st['name']}` | `{loc}` | `{st['characters']}` | `{st['numeric_row']}` | `{st['composer']}` | `{st['popup_mapping']}` | `{st['nlp']}` |"
        )
    subtype_rows.extend(
        [
            "",
            f"*Source: {link('app/src/main/kotlin/dev/patrickgold/florisboard/ime/core/AksharDefaultSubtypes.kt')}*",
            "",
            "### Registered Nepali & QWERTY Layout Files",
            "",
            "| Group | Layout ID | Display Label | Direction | File |",
            "| :--- | :--- | :--- | :--- | :--- |",
        ]
    )
    for lay in facts["layouts"]:
        file_cell = link(lay["rel_path"], f"`{lay['id']}.json`") if lay["rel_path"] else f"`{lay['id']}.json`"
        subtype_rows.append(
            f"| `{lay['group']}` | `{lay['id']}` | {lay['label']} | `{lay['direction']}` | {file_cell} |"
        )
    subtype_rows.append("")
    subtype_rows.append(
        f"*Registry: {link('app/src/main/assets/ime/keyboard/org.florisboard.layouts/extension.json')}*"
    )
    blocks["layouts-matrix"] = "\n".join(subtype_rows)

    # 6. permissions-matrix
    perm_descriptions = {
        "android.permission.VIBRATE": "Optional haptic feedback on keypress",
        "android.permission.POST_NOTIFICATIONS": "Android 13+ system notifications (e.g., crash diagnostics dialog)",
        "android.permission.RECORD_AUDIO": "In-IME voice typing microphone input, only after a tap on the microphone key (blocked in password fields)",
        "android.permission.INTERNET": "Network / internet access",
    }
    all_checked_perms = sorted(
        set(full_perms) | set(voice_perms) | {"android.permission.INTERNET", "android.permission.RECORD_AUDIO"}
    )
    perm_rows = [
        "| Android Permission | Strict Offline Edition (`offline`) | Offline Complete Edition (`voice`) "
        "| Full Edition (`full`) | Purpose |",
        "| :--- | :--- | :--- | :--- | :--- |",
    ]
    for perm in all_checked_perms:
        in_offline = perm in base_perms
        in_voice = perm in voice_perms
        in_full = perm in full_perms
        off_str = "Declared" if in_offline else "**Not declared (CI-verified)**"
        voice_str = "Declared" if in_voice else "**Not declared**"
        full_str = "Declared" if in_full else "**Not declared**"
        purpose = perm_descriptions.get(perm, "Declared in Android manifest")
        perm_rows.append(f"| `{perm}` | {off_str} | {voice_str} | {full_str} | {purpose} |")
    perm_rows.append("")
    perm_rows.append(
        f"*Sources: {link('app/src/main/AndroidManifest.xml')} (base/offline), {link('app/src/voice/AndroidManifest.xml')} (Offline Complete edition overlay; `voice` is its build name) and {link('app/src/full/AndroidManifest.xml')} (full edition overlay); enforced in {link('.github/workflows/android.yml', '`Akshar CI`')}.*"
    )
    blocks["permissions-matrix"] = "\n".join(perm_rows)

    # 7. engine-apis
    kmp = facts["kmp_targets"]
    apple_str = ", ".join(f"`{t}`" for t in kmp["apple_targets"]) or "None"
    engine_lines = [
        f"- **Module:** `:core:nepali-linguistics` ({link('core/nepali-linguistics/build.gradle.kts')})",
        f"- **JVM Target:** `{kmp['jvm_target']}`",
        f"- **Apple XCFramework:** `{kmp['xcframework_name']}.xcframework` (`isStatic = {str(kmp['is_static']).lower()}`), targets: {apple_str}",
        f"- **Public API Count:** {kmp_api_count} top-level declarations in `org.akshar.linguistics`",
        "",
        "| Declaration | Kind | Source File | Summary |",
        "| :--- | :--- | :--- | :--- |",
    ]
    for api in facts["kmp_apis"]:
        api_file_lbl = f"`{api['file']}`"
        engine_lines.append(
            f"| `{api['name']}` | `{api['kind']}` | {link(api['rel_path'], api_file_lbl)} | {api['summary']} |"
        )
    blocks["engine-apis"] = "\n".join(engine_lines)

    # 8. corpus-catalog
    blocks["corpus-catalog"] = _render_corpus_catalog(facts, repo_root)

    # 9. benchmark-datasets
    blocks["benchmark-datasets"] = _render_benchmark_datasets(facts, repo_root)

    # 10. sdk-apis
    sdk_lines = [
        f"- **Current SDK Version:** `{version}` (pre-`1.0` alpha - see {link('sdk/API_STABILITY.md')})",
        f"- **Package:** `org.akshar.linguistics.*` ({kmp_api_count} public declarations)",
        f"- **Artifacts:** Gradle module `:core:nepali-linguistics` (`{kmp['jvm_target']}`) & Apple `{kmp['xcframework_name']}.xcframework` ({apple_str})",
        f"- **SDK Documentation:** {link('sdk/README.md')} · {link('sdk/API_STABILITY.md')} · {link('sdk/LICENSING.md')}",
        "",
        "| Public Type | Kind | Source |",
        "| :--- | :--- | :--- |",
    ]
    for api in facts["kmp_apis"]:
        api_file_lbl = f"`{api['file']}`"
        sdk_lines.append(f"| `{api['name']}` | `{api['kind']}` | {link(api['rel_path'], api_file_lbl)} |")
    blocks["sdk-apis"] = "\n".join(sdk_lines)

    # 11. android-toolchain
    tv = facts["tools_versions"]
    lv = facts["libs_versions"]
    blocks["android-toolchain"] = "\n".join(
        [
            "| Component | Version / Value | Source |",
            "| :--- | :--- | :--- |",
            f"| **Version Name / Code** | `{version}` (`{version_code}`) | {link('gradle.properties')} |",
            f"| **Application ID** | `{app_id}` (`.debug` on debug builds) | {link('gradle.properties')} |",
            f"| **Android SDK Levels** | `minSdk` `{min_sdk}` · `targetSdk` `{target_sdk}` · `compileSdk` `{compile_sdk}` | {link('gradle.properties')} |",
            f"| **Gradle Wrapper** | `{facts['gradle_version']}` | {link('gradle/wrapper/gradle-wrapper.properties')} |",
            f"| **Android Gradle Plugin (AGP)** | `{lv.get('android-gradle-plugin', 'unknown')}` | {link('gradle/libs.versions.toml')} |",
            f"| **Kotlin** | `{lv.get('kotlin', 'unknown')}` | {link('gradle/libs.versions.toml')} |",
            f"| **JDK** | `{tv.get('jdk', 'unknown')}` | {link('gradle/tools.versions.toml')} |",
            f"| **Android Build Tools** | `{tv.get('buildTools', 'unknown')}` | {link('gradle/tools.versions.toml')} |",
            f"| **CMake / NDK** | CMake `{tv.get('cmake', 'unknown')}` · NDK `{tv.get('ndk', 'unknown')}` | {link('gradle/tools.versions.toml')} |",
            f"| **Rust Toolchain** | `{tv.get('rustToolchain', 'unknown')}` (rustup `{tv.get('rustup', 'unknown')}`) | {link('gradle/tools.versions.toml')} |",
            f"| **Jetpack Compose BOM** | `{lv.get('androidx-compose-bom', 'unknown')}` | {link('gradle/libs.versions.toml')} |",
            f"| **Room / KSP / Kotest** | Room `{lv.get('androidx-room', 'unknown')}` · KSP `{lv.get('ksp', 'unknown')}` · Kotest `{lv.get('kotest', 'unknown')}` | {link('gradle/libs.versions.toml')} |",
        ]
    )

    # 12. ios-targets
    swift_links = (
        ", ".join(link(sf, f"`{Path(sf).name}`") for sf in kmp["swift_files"])
        if kmp["swift_files"]
        else "None detected"
    )
    blocks["ios-targets"] = "\n".join(
        [
            "| Property | Verified Configuration | Source |",
            "| :--- | :--- | :--- |",
            f"| **XCFramework Name** | `{kmp['xcframework_name']}.xcframework` | {link('core/nepali-linguistics/build.gradle.kts')} |",
            f"| **Linkage** | `isStatic = {str(kmp['is_static']).lower()}` | {link('core/nepali-linguistics/build.gradle.kts')} |",
            f"| **Apple Targets** | {apple_str} | {link('core/nepali-linguistics/build.gradle.kts')} |",
            f"| **KMP-Only Gradle Flag** | `-Pakshar.kmpOnly=true` (skips Android modules on macOS CI) | {link('settings.gradle.kts')} |",
            f"| **Swift Sources** | {swift_links} | {link('ios/README.md')} |",
            f"| **macOS CI Job** | `ios-kmp-verify` (`compileKotlinIosArm64`, `iosSimulatorArm64Test`, `linkDebugFrameworkIosSimulatorArm64`, then `xcodebuild` of the app for the iOS Simulator) | {link('.github/workflows/android.yml')} |",
        ]
    )

    # 13. test-suites
    test_lines = [
        "| Suite | Directory | Test Files | Test Cases | Command |",
        "| :--- | :--- | ---: | ---: | :--- |",
    ]
    for suite in facts["test_suites"]:
        dir_link = link(suite["rel_dir"], f"`{suite['rel_dir']}`")
        test_lines.append(
            f"| {suite['label']} | {dir_link} | {suite['file_count']} | {_fmt_int(suite['test_count'])} | {suite['command']} |"
        )
    test_lines.append(
        f"| **Total** | - | **{total_test_files}** | **{_fmt_int(total_test_cases)}** | See {link('.github/workflows/android.yml', '`Akshar CI`')} |"
    )
    latest_ci = facts["github_live"].get("latest_ci")
    if latest_ci:
        ci_url = latest_ci["html_url"] or f"{repo_url}/actions/workflows/android.yml"
        test_lines.append("")
        test_lines.append(
            f"*Latest completed `Akshar CI` run on `main`: [`{latest_ci['conclusion']}`]({ci_url}) at commit `{latest_ci['head_sha']}` ({latest_ci['created_at']}).*"
        )
    blocks["test-suites"] = "\n".join(test_lines)

    # 14. releases-table
    blocks["releases-table"] = _render_releases_table(facts, repo_root)

    # 15. development-progress-snapshot
    corpus_targets = facts["corpus_catalog"].get("collection_targets", {})
    unique_ne = corpus_targets.get("unique_nepali_words", {})
    subtype_chars_md = ", ".join(f"`{s['characters']}`" for s in facts["subtypes"])
    dp_lines = [
        "| Area | Current Verified State | Source |",
        "| :--- | :--- | :--- |",
        f"| **App Version & Editions** | `{version}` (`offline` Strict Offline + `voice` Offline Complete + `full` Full Edition, `minSdk` `{min_sdk}`) | {link('gradle.properties')} |",
        f"| **Default Keyboard Modes** | {len(facts['subtypes'])} default subtypes ({subtype_chars_md}) | {link('app/src/main/kotlin/dev/patrickgold/florisboard/ime/core/AksharDefaultSubtypes.kt', '`AksharDefaultSubtypes.kt`')} |",
        f"| **Shared KMP Engine** | {kmp_api_count} public APIs (`JVM` + `{kmp['xcframework_name']}` Apple XCFramework) | {link('core/nepali-linguistics/build.gradle.kts')} |",
        f"| **Bundled Dictionaries** | {_nepali_lexicon_cell(facts, ne_words, False, link)} + {_fmt_int(en_words)} English (SCOWL) | {link('app/src/main/assets/ime/dict/ne_NP/PROVENANCE.json', '`PROVENANCE.json`')} |",
        f"| **Corpus Human-Verified Nepali Words** | {_fmt_int(unique_ne.get('current_human_verified', 0))} / {_fmt_int(unique_ne.get('target', 100000))} target (imported: {_lex(facts, 'from-hunspell', unique_ne.get('current_imported', 0))}) | {link('corpus/manifests/catalog.json')} |",
        f"| **Benchmark Seed Dataset** | {_fmt_int(bench_total)} / {_fmt_int(bench_target)} target (`{facts['bench_manifest'].get('seed_label', 'seed-v1')}`, provisional awaiting linguist review) | {link('benchmarks/datasets/MANIFEST.json')} |",
        f"| **Automated Tests** | {total_test_files} test files ({_fmt_int(total_test_cases)} test cases) | {link('.github/workflows/android.yml', '`Akshar CI`')} |",
    ]
    if latest_ci:
        ci_url = latest_ci["html_url"] or f"{repo_url}/actions/workflows/android.yml"
        dp_lines.append(
            f"| **Last Completed `Akshar CI` (`main`)** | [`{latest_ci['conclusion']}`]({ci_url}) at `{latest_ci['head_sha']}` ({latest_ci['created_at']}) | {link('.github/workflows/android.yml', '`Akshar CI`')} |"
        )
    issue_stats = facts["github_live"].get("issue_stats")
    if isinstance(issue_stats, dict):
        plus = "+" if issue_stats.get("truncated") else ""
        dp_lines.append(
            f"| **Tracked Open Issues** | {issue_stats['open_issues_total']}{plus} open ({issue_stats['release_blockers']} `release-blocker`, {issue_stats['good_first_issues']} `good first issue`, {issue_stats['help_wanted']} `help wanted`) | [GitHub Issues]({repo_url}/issues) |"
        )
    if isinstance(project_v2, dict) and project_v2.get("url"):
        vis_label = "Public" if project_v2.get("public") else "Private"
        dp_lines.append(
            f"| **Central GitHub Project** | [{project_v2['title']}]({project_v2['url']}) ({vis_label}, {project_v2['total_items']} enrolled items) | {link('docs/PROJECT_MANAGEMENT.md', '`PROJECT_MANAGEMENT.md`')} |"
        )
        status_order = ["Backlog", "Ready", "In Progress", "Review", "Testing", "Blocked", "Done", "Deferred"]
        counts = project_v2.get("status_counts") or {}
        ordered_statuses = [s for s in status_order if s in counts] + sorted(
            s for s in counts if s not in status_order
        )
        if ordered_statuses:
            dp_lines.extend(
                [
                    "",
                    f"### GitHub Project Board Snapshot ([{project_v2['title']}]({project_v2['url']}))",
                    "",
                    "| Project Status | Items |",
                    "| :--- | ---: |",
                ]
            )
            for st in ordered_statuses:
                dp_lines.append(f"| `{st}` | {counts[st]} |")
            dp_lines.append("")
            dp_lines.append(
                "*Note: Project status counts reflect tracked GitHub work items and never replace physical-device QA or human linguistic sign-off.*"
            )
    milestones = facts["github_live"].get("milestones") or []
    if milestones:
        dp_lines.extend(
            [
                "",
                "### GitHub Milestones Snapshot",
                "",
                "| Milestone | State | Open | Closed | Tracked Progress |",
                "| :--- | :--- | ---: | ---: | ---: |",
            ]
        )
        for ms in milestones:
            total_ms = ms["open_issues"] + ms["closed_issues"]
            pct = f"{round((ms['closed_issues'] / total_ms) * 100)}%" if total_ms > 0 else "0%"
            dp_lines.append(
                f"| [{ms['title']}]({ms['html_url']}) | `{ms['state']}` | {ms['open_issues']} | {ms['closed_issues']} | {pct} |"
            )
        dp_lines.append("")
        dp_lines.append(
            "*Note: Milestone issue completion percentages reflect tracked GitHub issue completion, not overall product quality or release readiness.*"
        )
    blocks["development-progress-snapshot"] = "\n".join(dp_lines)

    # 16. changelog-recent
    rel_link_re = re.compile(r"\[([^\]]+)\]\(([^)\s]+)\)")

    def _rewrite_changelog_line(line: str) -> str:
        def _repl(m: re.Match[str]) -> str:
            lbl, target = m.group(1), m.group(2)
            if target.startswith(("http://", "https://", "mailto:", "#")):
                return m.group(0)
            clean_target = target.split("#", 1)[0].lstrip("./")
            target_path = repo_root / clean_target
            if target_path.is_dir():
                return f"[{lbl}]({repo_url}/tree/{branch}/{clean_target})"
            if target_path.is_file():
                return f"[{lbl}]({repo_url}/blob/{branch}/{clean_target})"
            return m.group(0)

        return rel_link_re.sub(_repl, line)

    cl_lines: list[str] = []
    for sec in facts["changelog_sections"]:
        cl_lines.append(f"### {sec['heading']}")
        cl_lines.append("")
        if sec["bullets"]:
            cl_lines.extend(_rewrite_changelog_line(b) for b in sec["bullets"])
            if sec["total_bullets"] > len(sec["bullets"]):
                remaining = sec["total_bullets"] - len(sec["bullets"])
                cl_lines.append(f"- *…and {remaining} additional entries in {link('CHANGELOG.md')}.*")
        else:
            cl_lines.append(f"See {link('CHANGELOG.md')} for complete details.")
        cl_lines.append("")
    if not cl_lines:
        cl_lines.append(f"See {link('CHANGELOG.md')} for full release history.")
    else:
        cl_lines.append(f"*Full history: {link('CHANGELOG.md')}*")
    blocks["changelog-recent"] = "\n".join(cl_lines).strip()

    return {k: nfc(v) for k, v in blocks.items()}


def _render_installation_releases(facts: dict[str, Any], repo_root: Path, nepali: bool) -> str:
    repo_url = facts["repo_url"]
    branch = facts["branch"]
    min_sdk = facts["gradle"].get("projectMinSdk", "26")
    version = facts["gradle"].get("projectVersionName", "unknown")
    link = lambda rel, lbl=None: blob_link(repo_url, branch, repo_root, rel, lbl)

    live_releases = facts["github_live"].get("releases", []) if facts["github_live"].get("fetched") else []

    if nepali:
        lines = [
            f"- **न्यूनतम आवश्यकता:** Android 8.0+ (API `{min_sdk}`+), वर्तमान स्रोत संस्करण `{version}` (प्रारम्भिक अल्फा - अझै उत्पादन-तयार होइन)।",
            f"- **आधिकारिक रिलिज पृष्ठ:** [GitHub Releases]({repo_url}/releases) (रिलिज नोट्स: {link('CHANGELOG.md')})।",
            "",
        ]
        if live_releases:
            latest = live_releases[0]
            lines.append(f"**नवीनतम प्रकाशित प्रि-रिलिज:** [`{latest['tag']}`]({latest['html_url']}) ({latest['published_at'] or 'प्रकाशित'})")
            lines.append("")
            if latest["assets"]:
                lines.append("| फाइल | आकार | डाउनलोड |")
                lines.append("| :--- | ---: | :--- |")
                for asset in latest["assets"]:
                    lines.append(
                        f"| `{asset['name']}` | {_fmt_bytes(asset['size'])} | [डाउनलोड]({asset['download_url']}) |"
                    )
            else:
                lines.append(f"कृपया [GitHub Releases]({latest['html_url']}) मा गएर प्रमाणित APK फाइलहरू जाँच गर्नुहोस्।")
        else:
            lines.append("| ट्याग | च्यानल | रिलिज नोट्स |")
            lines.append("| :--- | :--- | :--- |")
            for rel in facts["local_releases"]:
                channel = "अल्फा प्रि-रिलिज" if rel["prerelease"] else "स्थिर रिलिज"
                notes_lbl = f"`{rel['tag']}.md`"
                lines.append(
                    f"| `{rel['tag']}` | {channel} | {link(rel['notes_rel_path'], notes_lbl)} |"
                )
            lines.append("")
            lines.append(
                f"*प्रमाणित APK र `SHA256SUMS.txt` सधैं आधिकारिक [GitHub Releases]({repo_url}/releases) पृष्ठबाट मात्र डाउनलोड गर्नुहोस्।*"
            )
        return "\n".join(lines)

    lines = [
        f"- **Minimum Android Version:** Android 8.0+ (`minSdk` `{min_sdk}`) · Current repository version: `{version}` *(Early Alpha - not yet production-ready)*.",
        f"- **Official Releases Page:** [GitHub Releases]({repo_url}/releases) · Release workflow: {link('.github/workflows/release.yml')}.",
        "",
    ]
    if live_releases:
        latest = live_releases[0]
        channel = "Pre-Release" if latest["prerelease"] else "Release"
        lines.append(f"**Latest Published {channel}:** [`{latest['tag']}`]({latest['html_url']}) ({latest['published_at'] or 'published'})")
        lines.append("")
        if latest["assets"]:
            lines.append("| Verified Asset | Size | Direct Download |")
            lines.append("| :--- | ---: | :--- |")
            for asset in latest["assets"]:
                lines.append(
                    f"| `{asset['name']}` | {_fmt_bytes(asset['size'])} | [Download]({asset['download_url']}) |"
                )
        else:
            lines.append(f"No uploaded APK assets were reported for `{latest['tag']}` yet - check [GitHub Releases]({latest['html_url']}).")
    else:
        lines.append("| Tag | Channel | Release Notes (Repository) | Releases Index |")
        lines.append("| :--- | :--- | :--- | :--- |")
        for rel in facts["local_releases"]:
            channel = "Pre-Release" if rel["prerelease"] else "Release"
            notes_lbl = f"`{rel['tag']}.md`"
            lines.append(
                f"| `{rel['tag']}` | {channel} | {link(rel['notes_rel_path'], notes_lbl)} | [GitHub Releases]({repo_url}/releases) |"
            )
        lines.append("")
        lines.append(
            f"*Verify APK checksums with `sha256sum -c SHA256SUMS.txt` after downloading from [GitHub Releases]({repo_url}/releases).*"
        )
    return "\n".join(lines)


def _render_releases_table(facts: dict[str, Any], repo_root: Path) -> str:
    repo_url = facts["repo_url"]
    branch = facts["branch"]
    link = lambda rel, lbl=None: blob_link(repo_url, branch, repo_root, rel, lbl)

    live_releases = facts["github_live"].get("releases", []) if facts["github_live"].get("fetched") else []
    notes_by_tag = {r["tag"]: r["notes_rel_path"] for r in facts["local_releases"]}

    if live_releases:
        lines = [
            "| Tag | Channel | Published | Verified Assets | Release Notes |",
            "| :--- | :--- | :--- | :--- | :--- |",
        ]
        for rel in live_releases:
            channel = "Pre-Release" if rel["prerelease"] else "Release"
            if rel["assets"]:
                assets_md = "<br>".join(
                    f"[`{a['name']}`]({a['download_url']}) ({_fmt_bytes(a['size'])})"
                    for a in rel["assets"]
                )
            else:
                assets_md = "No uploaded assets"
            notes_rel = notes_by_tag.get(rel["tag"])
            notes_md = link(notes_rel, f"`{rel['tag']}.md`") if notes_rel else f"[GitHub Release]({rel['html_url']})"
            lines.append(
                f"| [`{rel['tag']}`]({rel['html_url']}) | {channel} | {rel['published_at'] or ' - '} | {assets_md} | {notes_md} |"
            )
        lines.append("")
        lines.append(f"*Data fetched from GitHub Releases API (drafts excluded; only uploaded non-empty assets linked). Full index: [GitHub Releases]({repo_url}/releases).*")
        return "\n".join(lines)

    lines = [
        "| Tag | Channel | Expected Artifacts (per release notes) | Release Notes |",
        "| :--- | :--- | :--- | :--- |",
    ]
    for rel in facts["local_releases"]:
        channel = "Pre-Release" if rel["prerelease"] else "Release"
        apks = ", ".join(f"`{a}`" for a in rel["expected_apks"]) or "See release notes"
        notes_lbl = f"`{rel['tag']}.md`"
        lines.append(
            f"| `{rel['tag']}` | {channel} | {apks} | {link(rel['notes_rel_path'], notes_lbl)} |"
        )
    lines.append("")
    lines.append(
        f"*Generated from local repository release notes (offline mode). Check live published binaries on [GitHub Releases]({repo_url}/releases).*"
    )
    return "\n".join(lines)


def _render_corpus_catalog(facts: dict[str, Any], repo_root: Path) -> str:
    repo_url = facts["repo_url"]
    branch = facts["branch"]
    link = lambda rel, lbl=None: blob_link(repo_url, branch, repo_root, rel, lbl)
    catalog = facts["corpus_catalog"]
    lines: list[str] = []

    truth_notice = catalog.get("truth_policy_notice")
    if truth_notice:
        lines.append(f"> {truth_notice}")
        lines.append("")

    targets = catalog.get("collection_targets", {})
    if targets:
        lines.extend(
            [
                "### Collection Targets vs. Verified Counts",
                "",
                "| Metric | Long-Term Target | Human-Verified | Imported | Provisional Generated |",
                "| :--- | ---: | ---: | ---: | ---: |",
            ]
        )
        for key, item in targets.items():
            label = key.replace("_", " ").title()
            imported: Any = _fmt_int(item.get("current_imported", 0))
            generated: Any = _fmt_int(item.get("current_generated_provisional", 0))
            if key == "unique_nepali_words":
                imported = _lex(facts, "from-hunspell", imported)
                generated = _lex(facts, "generated-entries", generated)
            lines.append(
                f"| {label} | {_fmt_int(item.get('target', 0))} | {_fmt_int(item.get('current_human_verified', 0))} | {imported} | {generated} |"
            )
        lines.append("")

    datasets = catalog.get("datasets", [])
    if datasets:
        lines.extend(
            [
                "### Registered Datasets",
                "",
                "| Dataset ID | Locale | Tier | License | Records | Manifest |",
                "| :--- | :--- | :--- | :--- | ---: | :--- |",
            ]
        )
        for ds in datasets:
            manifest_rel = str(ds.get("manifest_path") or "")
            manifest_cell = link(manifest_rel, f"`{Path(manifest_rel).name}`") if manifest_rel else " - "
            records: Any = _fmt_int(ds.get("record_count", 0))
            licence_cell = f"`{ds.get('license', '')}`"
            if ds.get("dataset_id") == LEXICON_DATASET_ID:
                records = _lex(facts, "entries", records)
                licence_cell = "parts: " + _lex(facts, "licence-parts", str(ds.get("license_spdx") or ds.get("license", "")))
            lines.append(
                f"| `{ds.get('dataset_id', '')}` | `{ds.get('locale', '')}` | `{ds.get('verification_tier', '')}` | {licence_cell} | {records} | {manifest_cell} |"
            )
        lines.append("")

    if facts["dict_provenances"]:
        lines.extend(
            [
                "### Bundled Keyboard Dictionary Packs",
                "",
                "| Locale | Dictionary Version | Words | License | Provisional Frequencies | Provenance |",
                "| :--- | :--- | ---: | :--- | :--- | :--- |",
            ]
        )
        for prov in facts["dict_provenances"]:
            base_words = prov.get("counts", {}).get("total_words", 0)
            akd_entries = prov.get("outputs", {}).get("akshar_ne_v1.akd", {}).get("entries", 0)
            is_nepali = str(prov.get("locale", "")).startswith("ne")
            words_cell: Any = (
                f"{_fmt_int(akd_entries)} (`AKD1`; {_fmt_int(base_words)} rows in the TSV)"
                if akd_entries and akd_entries != base_words
                else _fmt_int(base_words)
            )
            licence_cell = f"`{prov.get('license_spdx') or prov.get('license', '')}`"
            if is_nepali and prov.get("lexicon_manifest"):
                words_cell = _lex(facts, "entries", words_cell)
                licence_cell = "parts: " + _lex(facts, "licence-parts", str(prov.get("license_spdx") or ""))
            provisional = "Yes" if prov.get("provisional_frequencies", True) else "No (counts of open corpora)"
            lines.append(
                f"| `{prov.get('locale', '')}` | `{prov.get('dictionary_version', '')}` | {words_cell} | {licence_cell} | {provisional} | {link(prov['_rel_path'], '`PROVENANCE.json`')} |"
            )
        lines.append("")

    lines.append(f"*Catalog source: {link('corpus/manifests/catalog.json')}*")
    return "\n".join(lines).strip()


def _render_benchmark_datasets(facts: dict[str, Any], repo_root: Path) -> str:
    repo_url = facts["repo_url"]
    branch = facts["branch"]
    link = lambda rel, lbl=None: blob_link(repo_url, branch, repo_root, rel, lbl)
    bm = facts["bench_manifest"]
    if not bm:
        return "Benchmark manifest not found."

    lines = [
        f"- **Suite:** `{bm.get('benchmark_suite', 'akshar-nepali-benchmark')}` (`{bm.get('dataset_version', 'unknown')}` / `{bm.get('seed_label', 'seed')}`)",
        f"- **Status:** `{bm.get('status', 'provisional')}` · License: `{bm.get('license', 'CC0-1.0')}`",
        f"- **Seed Size vs. Target:** **{_fmt_int(bm.get('total_seed_items', 0))}** curated seed items toward **{_fmt_int(bm.get('target_full_benchmark_size', 5000))}** full human-verified target",
        "",
        "| Dataset | Items | Categories | SHA-256 (prefix) | File |",
        "| :--- | ---: | :--- | :--- | :--- |",
    ]
    for entry in bm.get("files", []):
        entry_path = str(entry.get("path", ""))
        rel_path = f"benchmarks/datasets/{entry_path}"
        cats = ", ".join(f"{k}: {v}" for k, v in (entry.get("category_counts") or {}).items())
        sha_short = str(entry.get("sha256", ""))[:12]
        path_lbl = f"`{entry_path}`"
        lines.append(
            f"| `{entry.get('name', '')}` | {_fmt_int(entry.get('item_count', 0))} | {cats} | `{sha_short}` | {link(rel_path, path_lbl)} |"
        )
    lines.append("")
    lines.append(f"*Source: {link('benchmarks/datasets/MANIFEST.json')}*")
    return "\n".join(lines)


def is_excluded(slug_or_filename: str, exclude_cfg: dict[str, Any]) -> bool:
    slug = slug_or_filename[:-3] if slug_or_filename.endswith(".md") else slug_or_filename
    filename = f"{slug}.md"
    excluded_pages = {str(p).removesuffix(".md") for p in exclude_cfg.get("excluded_pages", [])}
    if slug in excluded_pages:
        return True
    for pat in exclude_cfg.get("excluded_patterns", []):
        if fnmatch.fnmatch(filename, pat) or fnmatch.fnmatch(slug, pat):
            return True
    return False


def _split_fenced_code(markdown: str) -> list[tuple[bool, str]]:
    """Split markdown into (is_code_fence, chunk) segments."""
    segments: list[tuple[bool, str]] = []
    buf: list[str] = []
    in_fence = False
    fence_char = ""
    fence_len = 0

    for line in markdown.splitlines(keepends=True):
        stripped = line.lstrip()
        m = re.match(r"^(`{3,}|~{3,})", stripped)
        if not in_fence and m:
            if buf:
                segments.append((False, "".join(buf)))
                buf = []
            in_fence = True
            fence_char = m.group(1)[0]
            fence_len = len(m.group(1))
            buf.append(line)
        elif in_fence:
            buf.append(line)
            if m and m.group(1)[0] == fence_char and len(m.group(1)) >= fence_len and stripped[len(m.group(1)):].strip() == "":
                segments.append((True, "".join(buf)))
                buf = []
                in_fence = False
        else:
            buf.append(line)

    if buf:
        segments.append((in_fence, "".join(buf)))
    return segments


def replace_generated_blocks(
    markdown: str,
    blocks: dict[str, str],
    page_name: str,
) -> str:
    def _sub(match: re.Match[str]) -> str:
        start_tag = match.group(1)
        block_id = match.group(2)
        end_tag = match.group(4)
        if block_id not in blocks:
            raise ValueError(f"Unknown generated block id '{block_id}' in {page_name}")
        return f"{start_tag}\n{blocks[block_id]}\n{end_tag}"

    out_chunks: list[str] = []
    for is_code, chunk in _split_fenced_code(nfc(markdown)):
        if is_code:
            out_chunks.append(chunk)
        else:
            out_chunks.append(MARKER_RE.sub(_sub, chunk))
    return "".join(out_chunks)


def render_sidebar(manifest: dict[str, Any], exclude_cfg: dict[str, Any]) -> str:
    lines = [
        f"### {manifest.get('project', 'Akshar (अक्षर)')}",
        "",
    ]
    for section in manifest.get("sidebar", []):
        group_name = str(section.get("group", ""))
        items = [
            item
            for item in section.get("items", [])
            if not is_excluded(str(item.get("slug", "")), exclude_cfg)
        ]
        if not items:
            continue
        lines.append(f"#### {group_name}")
        for item in items:
            lines.append(f"- [{item['label']}]({item['slug']})")
        lines.append("")

    ne_links = [
        item
        for item in manifest.get("nepali_quick_links", [])
        if not is_excluded(str(item.get("slug", "")), exclude_cfg)
    ]
    if ne_links:
        lines.append("#### नेपाली पृष्ठहरू (Nepali)")
        for item in ne_links:
            lines.append(f"- [{item['label']}]({item['slug']})")
        lines.append("")

    return nfc("\n".join(lines).rstrip() + "\n")


def render_footer_body(manifest: dict[str, Any], facts: dict[str, Any], repo_root: Path) -> str:
    repo_url = facts["repo_url"]
    branch = facts["branch"]
    git = facts["git"]
    link = lambda rel, lbl: blob_link(repo_url, branch, repo_root, rel, lbl)

    commit_part = (
        f"[`{git.short_sha}`]({repo_url}/commit/{git.full_sha}) ({git.commit_date})"
        if git.full_sha != "unknown"
        else "local workspace"
    )
    project_v2 = facts["github_live"].get("project_v2")
    project_link = (
        f"[Project Board]({project_v2['url']})"
        if isinstance(project_v2, dict) and project_v2.get("url")
        else f"[Projects]({repo_url}/projects)"
    )
    lines = [
        "---",
        f"**{manifest.get('project', 'Akshar (अक्षर)')}** - *{manifest.get('tagline', 'Your language. Your keyboard. Your privacy.')}*",
        "",
        " · ".join(
            [
                f"[GitHub Repository]({repo_url})",
                f"[Releases]({repo_url}/releases)",
                project_link,
                f"[Milestones]({repo_url}/milestones)",
                f"[Issues]({repo_url}/issues)",
                f"[Discussions]({repo_url}/discussions)",
                link("LICENSE", "Apache-2.0 License"),
                link("PRIVACY.md", "Privacy Policy"),
                link("NOTICE", "FlorisBoard Attribution"),
            ]
        ),
        "",
        f"<sub>Synced from source commit {commit_part} · Independently derived from [FlorisBoard](https://github.com/florisboard/florisboard) under Apache License 2.0.</sub>",
    ]
    return nfc("\n".join(lines) + "\n")


def compute_content_hash(rendered_files: dict[str, str]) -> str:
    hasher = hashlib.sha256()
    for name in sorted(rendered_files.keys()):
        body = rendered_files[name]
        if name == "_Footer.md":
            body = FOOTER_HASH_RE.sub("", body)
        normalized = nfc(body)
        if not normalized.endswith("\n"):
            normalized += "\n"
        hasher.update(name.encode("utf-8"))
        hasher.update(b"\0")
        hasher.update(normalized.encode("utf-8"))
        hasher.update(b"\0")
    return hasher.hexdigest()


def generate_wiki(
    repo_root: Path,
    wiki_dir: Path,
    output_dir: Path | None,
    in_place: bool = False,
    fetch_github_api: bool = False,
    manifest_path: Path | None = None,
    exclude_path: Path | None = None,
) -> dict[str, Any]:
    manifest_file = manifest_path or (wiki_dir / "manifest.json")
    if not manifest_file.is_file():
        manifest_file = repo_root / "wiki" / "manifest.json"
    if not manifest_file.is_file():
        raise FileNotFoundError(f"Wiki manifest not found: {manifest_file}")

    exclude_file = exclude_path or (wiki_dir / "publish-exclude.json")
    if not exclude_file.is_file():
        fallback_exclude = repo_root / "wiki" / "publish-exclude.json"
        exclude_file = fallback_exclude if fallback_exclude.is_file() else exclude_file

    manifest = load_json(manifest_file)
    exclude_cfg = load_json(exclude_file) if exclude_file.is_file() else {"excluded_pages": [], "excluded_patterns": []}

    facts = collect_repo_facts(repo_root, manifest, fetch_github_api=fetch_github_api)
    blocks = render_blocks(facts, repo_root)

    rendered_pages: dict[str, str] = {}
    excluded_skipped: list[str] = []
    missing_pages: list[str] = []

    for page in manifest.get("pages", []):
        slug = str(page["slug"])
        filename = str(page.get("file", f"{slug}.md"))
        if is_excluded(filename, exclude_cfg):
            excluded_skipped.append(filename)
            continue
        src_path = wiki_dir / filename
        if not src_path.is_file():
            missing_pages.append(filename)
            continue
        original = read_text(src_path)
        updated = replace_generated_blocks(original, blocks, filename)
        rendered_pages[filename] = updated

    sidebar_md = render_sidebar(manifest, exclude_cfg)
    footer_base = render_footer_body(manifest, facts, repo_root)

    all_for_hash = dict(rendered_pages)
    all_for_hash["_Sidebar.md"] = sidebar_md
    all_for_hash["_Footer.md"] = footer_base
    content_hash = compute_content_hash(all_for_hash)
    footer_md = f"{footer_base.rstrip()}\n<!-- akshar-wiki-hash: {content_hash} -->\n"

    all_output = dict(rendered_pages)
    all_output["_Sidebar.md"] = sidebar_md
    all_output["_Footer.md"] = footer_md

    if output_dir is not None:
        if output_dir.exists():
            shutil.rmtree(output_dir)
        output_dir.mkdir(parents=True, exist_ok=True)
        for filename, content in sorted(all_output.items()):
            write_text_lf(output_dir / filename, content)
        write_text_lf(output_dir / "wiki-content-hash.txt", f"{content_hash}\n")

    if in_place:
        for filename, content in sorted(all_output.items()):
            target = wiki_dir / filename
            desired_bytes = (nfc(content).rstrip("\n") + "\n").encode("utf-8")
            if not target.is_file() or target.read_bytes() != desired_bytes:
                write_text_lf(target, content)

    return {
        "content_hash": content_hash,
        "rendered_count": len(rendered_pages),
        "excluded_skipped": excluded_skipped,
        "missing_pages": missing_pages,
        "blocks_count": len(blocks),
        "github_api_fetched": facts["github_live"]["fetched"],
    }


def resolve_path(repo_root: Path, raw: str) -> Path:
    p = Path(raw)
    return p if p.is_absolute() else (repo_root / p)


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description="Generate Akshar GitHub Wiki pages, sidebar, footer, and content hash."
    )
    parser.add_argument("--repo-root", default=".", help="Path to Akshar repository root (default: .)")
    parser.add_argument("--wiki-dir", default="wiki", help="Path to canonical wiki source directory (default: wiki)")
    parser.add_argument(
        "--output-dir",
        default=".wiki-build",
        help="Staging output directory for publishable Wiki tree (default: .wiki-build)",
    )
    parser.add_argument(
        "--in-place",
        action="store_true",
        help="Also refresh generated blocks, _Sidebar.md, and _Footer.md in --wiki-dir",
    )
    parser.add_argument(
        "--fetch-github-api",
        action="store_true",
        help="Query GitHub Releases & Akshar CI APIs (falls back gracefully if offline/rate-limited)",
    )
    parser.add_argument("--manifest", default=None, help="Optional explicit path to manifest.json")
    parser.add_argument("--exclude", default=None, help="Optional explicit path to publish-exclude.json")
    args = parser.parse_args(argv)

    repo_root = Path(args.repo_root).resolve()
    wiki_dir = resolve_path(repo_root, args.wiki_dir).resolve()
    output_dir = resolve_path(repo_root, args.output_dir).resolve() if args.output_dir else None
    manifest_path = resolve_path(repo_root, args.manifest).resolve() if args.manifest else None
    exclude_path = resolve_path(repo_root, args.exclude).resolve() if args.exclude else None

    try:
        summary = generate_wiki(
            repo_root=repo_root,
            wiki_dir=wiki_dir,
            output_dir=output_dir,
            in_place=args.in_place,
            fetch_github_api=args.fetch_github_api,
            manifest_path=manifest_path,
            exclude_path=exclude_path,
        )
    except Exception as exc:
        print(f"ERROR: Wiki generation failed: {exc}", file=sys.stderr)
        return 1

    print(
        f"Generated {summary['rendered_count']} wiki page(s) + _Sidebar.md + _Footer.md "
        f"(hash={summary['content_hash'][:12]}, github_api={summary['github_api_fetched']})"
    )
    if summary["excluded_skipped"]:
        print(f"Excluded {len(summary['excluded_skipped'])} page(s): {', '.join(summary['excluded_skipped'])}")
    if summary["missing_pages"]:
        print(
            f"WARNING: {len(summary['missing_pages'])} manifest page(s) missing in {wiki_dir}: "
            f"{', '.join(summary['missing_pages'])}",
            file=sys.stderr,
        )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
