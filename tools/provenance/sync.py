#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Keeps every statement about the Nepali lexicon in step with the one record of it.

The record is ``lexicon_manifest`` in ``app/src/main/assets/ime/dict/ne_NP/PROVENANCE.json``,
written by ``tools/dict-pipeline/build_dictionaries.py`` (see ``lexicon_manifest.py`` there).
Nothing else in the repository may state an entry count, a checksum, a pack licence or a source of
the lexicon on its own authority. This tool writes those statements, and checks them:

    python3 tools/provenance/sync.py            # write every derived statement
    python3 tools/provenance/sync.py --check    # write nothing; fail when anything is out of step

What is derived (docs/LEXICON_PROVENANCE.md lists every file):

* whole files: the readable provenance page, the corpus manifest of the lexicon, ``NOTICE`` and its
  copy inside the APK (from a template), the facts file of the website, the AboutLibraries entry;
* fields of JSON files: the corpus catalog;
* marked blocks in any tracked text file::

      <!-- AKSHAR:LEXICON:START id="summary" --> ... <!-- AKSHAR:LEXICON:END id="summary" -->
      # AKSHAR:LEXICON:START id="fdroid-notes"   ...   # AKSHAR:LEXICON:END id="fdroid-notes"

* single values inside a sentence: ``<!--lex:entries-->123,456<!--/lex-->``.

The check also proves that the record matches the shipped files (checksums, sizes, entry counts),
that the pack manifests it was built from are the ones in the tree, that no quarantined file is in
the tree, that a share-alike pack is not merged into the shipped file without a recorded owner
decision, and that no entry count of an earlier lexicon is still written anywhere outside the
historical records listed in ``known_mentions.json``.

Python standard library only.
"""

from __future__ import annotations

import argparse
import fnmatch
import json
import os
import re
import subprocess
import sys
from pathlib import Path
from typing import Callable, Dict, Iterable, List, Mapping, Optional, Sequence, Tuple

TOOL_DIR = Path(__file__).resolve().parent
REPO_ROOT = TOOL_DIR.parent.parent
PIPELINE_DIR = REPO_ROOT / "tools" / "dict-pipeline"
if str(PIPELINE_DIR) not in sys.path:
    sys.path.insert(0, str(PIPELINE_DIR))

import lexicon_manifest  # noqa: E402
import recognition_tail  # noqa: E402

if str(TOOL_DIR) not in sys.path:
    sys.path.insert(0, str(TOOL_DIR))
import language_model  # noqa: E402
import translit_model  # noqa: E402
import voice_model  # noqa: E402

DICT_DIR = "app/src/main/assets/ime/dict"
# What the sources of the recognition tail were used for, in the tables and the notice.
RECOGNITION_ROLE = "recognition words (the word only, no count)"
PROVENANCE = DICT_DIR + "/ne_NP/PROVENANCE.json"
EN_PROVENANCE = DICT_DIR + "/en_US/PROVENANCE.json"
LEXICON_TSV = "akshar_ne_v1.tsv"
LEXICON_AKD = "akshar_ne_v1.akd"
HISTORY = "tools/provenance/history.json"
DECISIONS = "tools/provenance/owner_decisions.json"
KNOWN_MENTIONS = "tools/provenance/known_mentions.json"
NOTICE_TEMPLATE = "tools/provenance/templates/NOTICE.template"
NOTICE_PLACEHOLDER = "@@NEPALI_LEXICON_NOTICE@@"

PAGE = "docs/LEXICON_PROVENANCE.md"
CORPUS_MANIFEST = "corpus/manifests/akshar-ne-lexicon-v1.manifest.json"
CORPUS_CATALOG = "corpus/manifests/catalog.json"
CORPUS_DATASET_ID = "akshar-ne-lexicon-v1"
WEBSITE_FACTS = "website/src/lib/lexiconFacts.json"
ABOUT_LIBRARY = "app/src/main/config/libraries/akshar-nepali-lexicon-sources.json"
ABOUT_LIBRARY_ID = "akshar-nepali-lexicon-sources"

BLOCK_RE = re.compile(
    r"^(?P<open>(?P<lead>[ \t]*)(?P<style><!--|#) AKSHAR:LEXICON:START id=\"(?P<id>[a-z0-9-]+)\"(?: -->)?[ \t]*\n)"
    r"(?P<body>.*?)"
    r"^(?P<close>(?P=lead)(?P=style) AKSHAR:LEXICON:END id=\"(?P=id)\"(?: -->)?)",
    re.DOTALL | re.MULTILINE,
)
INLINE_RE = re.compile(r"<!--lex:(?P<key>[a-z0-9-]+)-->(?P<value>.*?)<!--/lex-->", re.DOTALL)
ANY_MARK_RE = re.compile(r"AKSHAR:LEXICON:(START|END)|<!--/?lex[:>-]")

TEXT_SUFFIXES = {
    ".md", ".txt", ".json", ".yml", ".yaml", ".py", ".kt", ".kts", ".svelte", ".ts", ".js", ".mjs", ".toml",
    ".properties", ".sh", ".xml", ".swift", ".html", ".css", ".template", ".gradle", ".pro", ".rs", ".sql",
}
TEXT_NAMES = {"NOTICE", "LICENSE", "README", "AUTHORS"}
MAX_TEXT_BYTES = 3_000_000


class Record:
    """The provenance file of the lexicon with the few values many statements need."""

    def __init__(self, repo_root: Path) -> None:
        self.repo_root = repo_root
        path = repo_root / PROVENANCE
        if not path.is_file():
            raise SystemExit(f"missing {PROVENANCE}")
        self.prov: Dict[str, object] = json.loads(path.read_text(encoding="utf-8"))
        manifest = self.prov.get("lexicon_manifest")
        if not isinstance(manifest, dict) or manifest.get("schema") != lexicon_manifest.SCHEMA:
            raise SystemExit(
                f"{PROVENANCE} has no lexicon_manifest ({lexicon_manifest.SCHEMA}). "
                "Run python3 tools/dict-pipeline/build_dictionaries.py first."
            )
        self.manifest: Dict[str, object] = manifest
        self.outputs: Dict[str, Dict[str, object]] = self.prov["outputs"]  # type: ignore[assignment]
        self.entries: int = int(manifest["entries"]["total"])  # type: ignore[index]
        self.per_origin: Dict[str, int] = dict(manifest["entries"]["per_origin"])  # type: ignore[index]
        self.packs: Dict[str, Dict[str, object]] = manifest["packs"]  # type: ignore[assignment]
        self.in_build: List[str] = list(manifest["packs_in_this_build"])  # type: ignore[arg-type]
        self.marks_only: List[str] = list(manifest["packs_read_for_marks_only"])  # type: ignore[arg-type]
        self.read: List[str] = self.in_build + self.marks_only
        self.not_read: List[str] = [p for p in sorted(self.packs) if p not in self.read]
        self.licence: Dict[str, object] = manifest["licence"]  # type: ignore[assignment]
        en_path = repo_root / EN_PROVENANCE
        self.english: Dict[str, object] = json.loads(en_path.read_text(encoding="utf-8")) if en_path.is_file() else {}
        self.history: Dict[str, object] = _load_json(repo_root / HISTORY, {})
        self.decisions: Dict[str, object] = _load_json(repo_root / DECISIONS, {})

    # -- values -------------------------------------------------------------------------------

    def origin(self, key: str) -> int:
        return int(self.per_origin.get(key, 0))

    def akd(self) -> Dict[str, object]:
        return self.outputs[LEXICON_AKD]

    def tsv(self) -> Dict[str, object]:
        return self.outputs[LEXICON_TSV]

    def release_with_quarantined(self) -> Dict[str, object]:
        return dict(self.history.get("last_release_with_quarantined_lists") or {})  # type: ignore[arg-type]

    def combined_licence_decision(self) -> Optional[Dict[str, object]]:
        decision = self.decisions.get("combined_file_licence")
        return decision if isinstance(decision, dict) and decision.get("statement") else None

    def own_part_decision(self) -> Optional[Dict[str, object]]:
        decision = self.decisions.get("own_part_licence")
        return decision if isinstance(decision, dict) and decision.get("statement") else None

    def share_alike_decision(self) -> Optional[Dict[str, object]]:
        merged = sorted(self.licence.get("share_alike_packs_in_the_file") or [])  # type: ignore[arg-type]
        for decision in self.decisions.get("share_alike_in_one_file") or []:  # type: ignore[union-attr]
            if isinstance(decision, dict) and sorted(decision.get("packs") or []) == merged and decision.get("statement"):
                return decision
        return None

    def sources(self) -> List[Dict[str, str]]:
        """Every source of the packs this build read, in one flat list, in a fixed order."""
        rows: List[Dict[str, str]] = []
        hunspell: Dict[str, object] = self.manifest["hunspell_vocabulary"]  # type: ignore[assignment]
        for pack in self.read:
            record = self.packs[pack]
            marks = pack in self.marks_only
            for item in record.get("vocabulary_sources", []):  # type: ignore[union-attr]
                is_hunspell = str(item.get("licence_spdx")) == str(hunspell.get("licence_spdx")) and pack == hunspell.get("pack")
                rows.append({
                    "id": str(item.get("id", "")),
                    "pack": pack,
                    "role": "vocabulary",
                    "title": str(item.get("title", "")),
                    "licence": str(item.get("licence_spdx", "")),
                    "licence_is_spdx": "yes",
                    "attribution": str(hunspell.get("attribution", "")) if is_hunspell else "The Akshar Contributors.",
                    "url": str(hunspell.get("upstream_homepage", "")) if is_hunspell else "",
                    "duty": "",
                    "class": str(record.get("source_class", "")),
                })
            for item in record.get("sources", []):  # type: ignore[union-attr]
                rows.append({
                    "id": str(item.get("id", "")),
                    "pack": pack,
                    "role": "name marks" if marks else ("weights and word pairs (aggregate counts)"),
                    "title": str(item.get("title", "")),
                    "licence": str(item.get("licence_spdx", "")),
                    "licence_is_spdx": "yes",
                    "attribution": str(item.get("attribution", "")),
                    "url": str(item.get("url", "")),
                    "duty": str(item.get("duty", "")),
                    "class": str(record.get("source_class", "")),
                })
            for item in record.get("word_evidence_sources", []):  # type: ignore[union-attr]
                rows.append({
                    "id": str(item.get("id", "")),
                    "pack": pack,
                    "role": "evidence for admitted words",
                    "title": str(item.get("title", "")) or str(item.get("id", "")),
                    "licence": str(item.get("licence_as_stated", "")),
                    "licence_is_spdx": "no",
                    "attribution": str(item.get("title", "")) or str(item.get("id", "")),
                    "url": str(item.get("url", "")),
                    "duty": "",
                    "class": str(item.get("class", "")),
                })
            if pack not in self.recognition_packs():
                continue
            for item in (record.get("recognition_words") or {}).get("sources", []):  # type: ignore[union-attr]
                title = str(item.get("title", "")) or str(item.get("id", ""))
                publisher = str(item.get("publisher", ""))
                rows.append({
                    "id": str(item.get("id", "")),
                    "pack": pack,
                    "role": RECOGNITION_ROLE,
                    "title": title,
                    "licence": str(item.get("licence_as_stated", "")),
                    "licence_is_spdx": "no",
                    "attribution": title + (f" ({publisher})" if publisher and publisher not in title else ""),
                    "url": str(item.get("url", "")),
                    "duty": "",
                    "class": str(item.get("class", "")),
                })
        return rows

    def recognition_packs(self) -> List[str]:
        """The packs whose recognition word lists are compiled into the file (none: no tail)."""
        return [str(p) for p in (self.manifest.get("recognition_words") or {}).get("packs", [])]  # type: ignore[union-attr]

    def recognition_tail(self) -> Dict[str, object]:
        return dict(self.akd().get("recognition_tail") or {})  # type: ignore[arg-type]


def _load_json(path: Path, default: object) -> Dict[str, object]:
    if not path.is_file():
        return default  # type: ignore[return-value]
    return json.loads(path.read_text(encoding="utf-8"))


def fmt(number: object) -> str:
    return f"{int(number):,}"  # type: ignore[call-overload]


def mib(size: object) -> str:
    return f"{int(size) / (1024 * 1024):.2f} MiB"  # type: ignore[call-overload]


def dump_json(obj: object) -> str:
    return json.dumps(obj, ensure_ascii=False, indent=2) + "\n"


# ---------------------------------------------------------------------------------------------
# Single values
# ---------------------------------------------------------------------------------------------


def inline_values(r: Record) -> Dict[str, str]:
    akd = r.akd()
    values = {
        "entries": fmt(r.entries),
        "pairs": fmt(r.manifest["pairs"]),
        "pair-heads": fmt(akd.get("mwe_and_bigram_heads", 0)),
        "aliases": fmt(r.manifest["aliases"]),
        "akd-bytes": fmt(akd["bytes"]),
        "akd-size": mib(akd["bytes"]),
        "akd-gzip-size": mib(akd.get("gzip_bytes", 0)),
        "from-hunspell": fmt(r.origin(lexicon_manifest.ORIGIN_MPP)),
        "from-own-lists": fmt(r.origin(lexicon_manifest.ORIGIN_OWN)),
        "from-admitted": fmt(r.origin(lexicon_manifest.ORIGIN_ADMITTED)),
        "packs": ", ".join(r.in_build),
        "configuration": str(r.manifest["configuration"]),
        "licence-parts": str(r.licence["spdx_expression_of_the_parts"]),
        "built": str(r.prov.get("generated_date_utc", "")),
        "generated-entries": fmt(r.entries - r.origin(lexicon_manifest.ORIGIN_MPP)),
    }
    release = r.release_with_quarantined()
    if release:
        values["released-tag"] = str(release.get("tag", ""))
        values["released-entries"] = fmt(release.get("entries", 0))
    if r.english:
        values["english-entries"] = fmt(r.english.get("counts", {}).get("total_words", 0))  # type: ignore[union-attr]
    return values


def mark(key: str, value: str) -> str:
    return f"<!--lex:{key}-->{value}<!--/lex-->"


def marked_values(repo_root: Path) -> Dict[str, str]:
    """Every inline value inside its marker, for generators that write lexicon facts into other pages.

    A page that carries these strings is kept in step by this tool, whoever wrote it first.
    """
    return {key: mark(key, value) for key, value in inline_values(Record(repo_root)).items()}


# ---------------------------------------------------------------------------------------------
# Texts
# ---------------------------------------------------------------------------------------------


def recognition_sentence(r: Record) -> str:
    """One sentence on the recognition tail, or nothing when the file has none."""
    tail = r.recognition_tail()
    if not tail:
        return ""
    left: Dict[str, object] = tail.get("left_out_of_the_lists") or {}  # type: ignore[assignment]
    by_engine = int(left.get(recognition_tail.LEFT_OUT_ENGINE, 0))  # type: ignore[arg-type]
    text = (
        f"Beyond its entries the file holds a recognition tail of {fmt(tail.get('words', 0))} single words (pack "
        + ", ".join(r.recognition_packs()) + "): words the keyboard knows when they are typed and never offers, "
        "stored exactly and without a weight; each is shown by at least one of the sources listed for the pack, "
        "whose licence and attribution are in the record."
    )
    if by_engine:
        text += f" {fmt(by_engine)} further words of the list are not stored because the grammar rules already read them."
    return text


def origin_sentence(r: Record) -> str:
    hunspell: Dict[str, object] = r.manifest["hunspell_vocabulary"]  # type: ignore[assignment]
    parts = [
        f"{fmt(r.origin(lexicon_manifest.ORIGIN_MPP))} from the Madan Puraskar Pustakalaya Hunspell dictionary "
        f"(its roots and the forms its affix rules make, {hunspell.get('licence_spdx', '')})",
        f"{fmt(r.origin(lexicon_manifest.ORIGIN_OWN))} from the project's own lists (Apache-2.0)",
        f"{fmt(r.origin(lexicon_manifest.ORIGIN_ADMITTED))} words admitted by the project's pipeline on the evidence "
        "of the open sources listed for the pack",
    ]
    for key in (lexicon_manifest.ORIGIN_NAMES, lexicon_manifest.ORIGIN_EXTRA, lexicon_manifest.ORIGIN_OTHER):
        if r.origin(key):
            parts.append(f"{fmt(r.origin(key))} {lexicon_manifest.ORIGIN_MEANING[key]}")
    return "; ".join(parts)


def pack_sentence(r: Record) -> str:
    out = ["Packs in the file: " + ", ".join(f"{p} ({r.packs[p].get('licence_spdx', '')})" for p in r.in_build) + "."]
    if r.marks_only:
        out.append(
            "Read for name marks only, adding no entry: "
            + ", ".join(f"{p} ({r.packs[p].get('licence_spdx', '')})" for p in r.marks_only) + "."
        )
    if r.not_read:
        out.append(
            "Not read by this build: "
            + ", ".join(f"{p} ({r.packs[p].get('licence_spdx', '')})" for p in r.not_read) + "."
        )
    return " ".join(out)


def share_alike_sentence(r: Record) -> str:
    merged = list(r.licence.get("share_alike_packs_in_the_file") or [])  # type: ignore[arg-type]
    if not merged:
        return "No share-alike source (CC BY-SA, ODbL) is in the file."
    decision = r.share_alike_decision()
    text = "The file holds entries of the share-alike pack(s) " + ", ".join(merged) + "."
    if decision:
        return text + " Owner decision of " + str(decision.get("date", "")) + ": " + str(decision["statement"])
    return text + " What that means for the licence of the file is an open decision for the owner."


def combined_licence_sentence(r: Record) -> str:
    decision = r.combined_licence_decision()
    if decision:
        return "Licence of the combined file (owner decision of " + str(decision.get("date", "")) + "): " + str(decision["statement"])
    return (
        "Each part keeps its own licence and attribution (" + str(r.licence["spdx_expression_of_the_parts"]) + "). "
        "Under which single licence the combined file is offered has not been decided by the owner."
    )


def quarantine_sentence(r: Record) -> str:
    release = r.release_with_quarantined()
    text = (
        "The Academy-derived word lists (a third-party dump of the Nepali Brihat Shabdakosh, no licence found for "
        "the data) are quarantined: they are not in the source tree and no build step reads them."
    )
    if release:
        text += (
            f" Releases {release.get('first_tag')} to {release.get('tag')} shipped older lexicons that contained "
            f"them ({release.get('tag')}: {fmt(release.get('entries', 0))} entries); those releases were not changed."
        )
    return text


def summary_sentences(r: Record) -> List[str]:
    return [
        f"The Nepali lexicon in this source tree (akshar_ne_v1, configuration {r.manifest['configuration']}, built "
        f"{r.prov.get('generated_date_utc', '')}) holds {fmt(r.entries)} entries, {fmt(r.manifest['pairs'])} word pairs "
        f"and {fmt(r.manifest['aliases'])} aliases.",
        "Origin of the entries: " + origin_sentence(r) + ".",
        "Weights and word pairs are computed from aggregate counts of the corpora of the same pack; no sentence of "
        "any source is shipped.",
        *([recognition_sentence(r)] if recognition_sentence(r) else []),
        pack_sentence(r),
        share_alike_sentence(r),
        combined_licence_sentence(r),
        quarantine_sentence(r),
    ]


def wrap(text: str, width: int, indent: str = "") -> List[str]:
    lines: List[str] = []
    line = ""
    for word in text.split():
        if line and len(indent) + len(line) + 1 + len(word) > width:
            lines.append(indent + line)
            line = word
        else:
            line = word if not line else line + " " + word
    if line:
        lines.append(indent + line)
    return lines


def md_cell(text: str) -> str:
    return str(text).replace("|", "\\|").replace("\n", " ")


def block_summary(r: Record) -> str:
    return (
        " ".join(summary_sentences(r))
        + f" Full record: `{PROVENANCE}` (`lexicon_manifest`); readable form: `{PAGE}`."
    )


def block_summary_short(r: Record) -> str:
    return (
        f"The Nepali lexicon in this source tree holds **{fmt(r.entries)} entries**: "
        + origin_sentence(r) + ". " + share_alike_sentence(r) + " " + quarantine_sentence(r)
        + f" Sources, licences and attribution: `{PAGE}`."
    )


def block_packs_table(r: Record) -> str:
    lines = [
        "| Pack | Role in this build | Entries | Licence of the parts (SPDX) | Class |",
        "| :--- | :--- | ---: | :--- | :--- |",
    ]
    for pack in r.in_build + r.marks_only + r.not_read:
        record = r.packs[pack]
        lines.append(
            f"| `{pack}` | {md_cell(record.get('role', ''))} | {fmt(record['entries']['total'])} | "  # type: ignore[index]
            f"`{md_cell(record.get('licence_spdx', ''))}` | `{md_cell(record.get('source_class', ''))}` |"
        )
    return "\n".join(lines)


def block_sources_table(r: Record) -> str:
    lines = [
        "| Source | Pack | Used for | Licence | Attribution and duty |",
        "| :--- | :--- | :--- | :--- | :--- |",
    ]
    for row in r.sources():
        licence = f"`{row['licence']}`" if row["licence_is_spdx"] == "yes" else md_cell(row["licence"]) + " (as stated by the source)"
        credit = row["attribution"]
        if row["duty"]:
            credit += " " + row["duty"]
        if row["url"]:
            credit += f" <{row['url']}>"
        lines.append(
            f"| {md_cell(row['title'])} | `{row['pack']}` | {row['role']} | {licence} | {md_cell(credit)} |"
        )
    return "\n".join(lines)


def block_licence_status(r: Record) -> str:
    lines = [
        "- Licence ids of the parts: `" + str(r.licence["spdx_expression_of_the_parts"]) + "`. "
        + str(r.licence["meaning_of_the_expression"]),
        "- " + share_alike_sentence(r),
        "- " + combined_licence_sentence(r),
    ]
    own_part = r.own_part_decision()
    if own_part:
        lines.append(
            "- The project's own part (owner decision of " + str(own_part.get("date", "")) + "): "
            + str(own_part["statement"])
        )
    open_questions = open_decisions(r)
    if open_questions:
        lines.append("- Open decisions for the owner:")
        lines.extend(f"  {i}. {text}" for i, text in enumerate(open_questions, start=1))
    return "\n".join(lines)


def open_decisions(r: Record) -> List[str]:
    """The questions of the record that no recorded owner decision has answered."""
    questions = list(r.licence.get("decisions_for_the_owner") or [])  # type: ignore[arg-type]
    out: List[str] = []
    for text in questions:
        if "share-alike pack" in text:
            answered = r.share_alike_decision()
        elif lexicon_manifest.OWN_PART_MARK in text:
            answered = r.own_part_decision()
        else:
            answered = r.combined_licence_decision()
        if not answered:
            out.append(str(text))
    return out


def block_fdroid_notes(r: Record) -> str:
    lines = [
        "State of the lexicon in the source tree (written by tools/provenance/sync.py):",
    ]
    for sentence in summary_sentences(r):
        lines.extend(wrap(sentence, 88, "  "))
    return "\n".join(lines)


BLOCKS: Dict[str, Callable[[Record], str]] = {
    "summary": block_summary,
    "summary-short": block_summary_short,
    "packs-table": block_packs_table,
    "sources-table": block_sources_table,
    "licence-status": block_licence_status,
    "fdroid-notes": block_fdroid_notes,
}


def notice_text(r: Record) -> str:
    """The lexicon section of NOTICE: plain text, every credited source of the packs this build read."""
    lines: List[str] = []
    lines.extend(wrap(
        f"The Nepali lexicon under {DICT_DIR}/ne_NP/ holds {fmt(r.entries)} entries. Its parts keep their own "
        "licences and attribution:", 77, "   "))
    lines.append("")
    hunspell: Dict[str, object] = r.manifest["hunspell_vocabulary"]  # type: ignore[assignment]
    lines.extend(wrap(
        f"a) Madan Puraskar Pustakalaya (MPP) Nepali Hunspell Dictionary (ne_NP, {hunspell.get('version', '')}), "
        f"from LibreOffice Dictionaries (ne_NP.dic / ne_NP.aff): {fmt(r.origin(lexicon_manifest.ORIGIN_MPP))} "
        "entries are its roots and the forms its affix rules make. Compiled by Madan Puraskar Pustakalaya, Patan "
        "Dhoka, Lalitpur, Nepal, under the GNU Lesser General Public License v2.1 (LGPL-2.1-only). Credit: "
        f"{hunspell.get('attribution', '')} Full license text: {DICT_DIR}/ne_NP/LICENSE_LGPL-2.1.txt.", 77, "   "))
    lines.append("")
    lines.extend(wrap(
        f"b) {fmt(r.origin(lexicon_manifest.ORIGIN_OWN))} entries from the project's own lists (The Akshar "
        "Contributors, Apache-2.0) and "
        f"{fmt(r.origin(lexicon_manifest.ORIGIN_ADMITTED))} single words admitted by the project's pipeline on the "
        "evidence of the open sources listed in " + PROVENANCE + " (lexicon_manifest). No definition, sentence or "
        "other text of any source is included.", 77, "   "))
    lines.append("")
    lines.extend(wrap(
        "c) Weights, word pairs and name marks are computed from aggregate counts and single name words of "
        "(aggregate statistics only; zero raw sentences):", 77, "   "))
    for row in r.sources():
        if row["role"] in ("vocabulary", "evidence for admitted words", RECOGNITION_ROLE):
            continue
        licence = row["licence"]
        lines.extend(wrap(f"- {row['attribution']} License: {licence}. {row['duty']}".strip(), 77, "     "))
    evidence = [row for row in r.sources() if row["role"] == "evidence for admitted words"]
    if evidence:
        lines.append("")
        lines.extend(wrap(
            "d) Sources that show the admitted words (single words only; license as each source states it):",
            77, "   "))
        for row in evidence:
            lines.extend(wrap(f"- {row['title']}. License: {row['licence']}.", 77, "     "))
    shown = [row for row in r.sources() if row["role"] == RECOGNITION_ROLE]
    if shown:
        lines.append("")
        lines.extend(wrap(
            ("e) " if evidence else "d) ") + recognition_sentence(r) + " Sources (license as each source states it):",
            77, "   "))
        for row in shown:
            lines.extend(wrap(f"- {row['attribution']}. License: {row['licence']}. {row['url']}".rstrip(), 77, "     "))
    lines.append("")
    lines.extend(wrap(share_alike_sentence(r) + " " + combined_licence_sentence(r), 77, "   "))
    lines.append("")
    lines.extend(wrap(quarantine_sentence(r), 77, "   "))
    return "\n".join(line.rstrip() for line in lines)


# ---------------------------------------------------------------------------------------------
# Whole files
# ---------------------------------------------------------------------------------------------


def render_notice(r: Record) -> str:
    template = (r.repo_root / NOTICE_TEMPLATE).read_text(encoding="utf-8")
    if template.count(NOTICE_PLACEHOLDER) != 1:
        raise SystemExit(f"{NOTICE_TEMPLATE} must hold {NOTICE_PLACEHOLDER} exactly once")
    text = template.replace(NOTICE_PLACEHOLDER, notice_text(r))
    # The voice section comes from the record of the bundled voice model (tools/provenance/voice_model.py).
    if text.count(voice_model.NOTICE_PLACEHOLDER) != 1:
        raise SystemExit(f"{NOTICE_TEMPLATE} must hold {voice_model.NOTICE_PLACEHOLDER} exactly once")
    text = text.replace(voice_model.NOTICE_PLACEHOLDER, voice_model.notice_text(voice_model.VoiceRecord(r.repo_root)))
    # The transliteration model section comes from that model's record (tools/provenance/translit_model.py).
    if text.count(translit_model.NOTICE_PLACEHOLDER) != 1:
        raise SystemExit(f"{NOTICE_TEMPLATE} must hold {translit_model.NOTICE_PLACEHOLDER} exactly once")
    text = text.replace(
        translit_model.NOTICE_PLACEHOLDER, translit_model.notice_text(translit_model.TranslitRecord(r.repo_root))
    )
    # The language model pack section comes from that pack's record (tools/provenance/language_model.py).
    if text.count(language_model.NOTICE_PLACEHOLDER) != 1:
        raise SystemExit(f"{NOTICE_TEMPLATE} must hold {language_model.NOTICE_PLACEHOLDER} exactly once")
    return text.replace(
        language_model.NOTICE_PLACEHOLDER,
        language_model.notice_text(language_model.LanguageModelRecord(r.repo_root)),
    )


def render_page(r: Record) -> str:
    akd, tsv = r.akd(), r.tsv()
    fingerprints: Dict[str, object] = r.manifest["fingerprints"]  # type: ignore[assignment]
    lines = [
        "# Nepali lexicon: provenance, licences and attribution",
        "",
        "<!-- Written by tools/provenance/sync.py from " + PROVENANCE + ". Do not edit: run the tool. -->",
        "",
        "This page is written by `python3 tools/provenance/sync.py` from the record the dictionary build leaves in",
        f"`{PROVENANCE}` (`lexicon_manifest`). That record is the one source of truth for every statement about the",
        "Nepali lexicon in this repository. `python3 tools/provenance/sync.py --check` fails when any derived",
        "statement, checksum or count is out of step with it.",
        "",
        "## What the lexicon is",
        "",
        " ".join(summary_sentences(r)),
        "",
        "| Fact | Value |",
        "| :--- | :--- |",
        f"| Dictionary version | `{r.prov.get('dictionary_version', '')}` |",
        f"| Build configuration | `{r.manifest['configuration']}` |",
        f"| Built (UTC) | {r.prov.get('generated_date_utc', '')} |",
        f"| Entries | {fmt(r.entries)} |",
        f"| Word pairs (heads) | {fmt(r.manifest['pairs'])} ({fmt(akd.get('mwe_and_bigram_heads', 0))}) |",
        f"| Aliases | {fmt(r.manifest['aliases'])} |",
        f"| `{LEXICON_TSV}` | {fmt(tsv['bytes'])} bytes, sha256 `{tsv['sha256']}` |",
        f"| `{LEXICON_AKD}` | {fmt(akd['bytes'])} bytes ({mib(akd['bytes'])}), sha256 `{akd['sha256']}` |",
        f"| Internal-class statistics used | {'yes' if r.manifest.get('internal_statistics_used') else 'no'} |",
        "",
        "## Entries by origin",
        "",
        "| Origin | Entries | Meaning |",
        "| :--- | ---: | :--- |",
    ]
    meaning: Dict[str, str] = r.manifest["entries"]["origin_meaning"]  # type: ignore[index]
    for key in sorted(r.per_origin):
        lines.append(f"| `{key}` | {fmt(r.per_origin[key])} | {md_cell(meaning.get(key, ''))} |")
    lines.extend([
        "",
        "## Packs",
        "",
        "A pack is a folder under `tools/dict-pipeline/sources/packs/` built only from sources of one licence group,",
        "with a manifest (`PACK.json`), an attribution file and the licence texts.",
        "",
        block_packs_table(r),
        "",
    ])
    for pack in r.in_build + r.marks_only + r.not_read:
        record = r.packs[pack]
        manifest = record.get("pack_manifest") or {}
        lines.extend([
            f"### Pack `{pack}`",
            "",
            f"- Title: {record.get('title', '')} (version {record.get('version', '')}).",
            f"- Role in this build: {record.get('role', '')}.",
            f"- Licence of the parts: `{record.get('licence_spdx', '')}`. {record.get('licence_note', '')}",
            f"- Manifest: `{manifest.get('file', '')}` (sha256 `{manifest.get('sha256', '')}`).",  # type: ignore[union-attr]
            f"- Attribution file: `{record.get('attribution_file', '')}`.",
            "- Licence texts: " + ", ".join(f"`{name}`" for name in record.get("licence_files", [])) + ".",  # type: ignore[union-attr]
        ])
        if record.get("licence_files_elsewhere"):
            lines.append(f"- {record['licence_files_elsewhere']}")
        lines.append("")
    lines.extend([
        "## Sources of the packs this build read",
        "",
        "Licence ids are SPDX ids taken from the pack manifests. For the sources that only show admitted words the",
        "pack manifests hold the licence as the source states it, and that wording is repeated here unchanged.",
        "",
        block_sources_table(r),
        "",
        "## Licence of the combined file",
        "",
        block_licence_status(r),
        "",
        "## Quarantined material",
        "",
        quarantine_sentence(r),
        "",
        "Quarantined file names (none may be in the tree): "
        + ", ".join(f"`{name}`" for name in r.manifest["quarantined_and_not_read"]["files"]) + ".",  # type: ignore[index]
        "",
        "## Fingerprints of the build",
        "",
        f"- Code digest: `{fingerprints['code_digest']}` over {len(fingerprints['code'])} pipeline modules.",  # type: ignore[arg-type]
        f"- Input digest: `{fingerprints['inputs_digest']}` (Hunspell files, pack manifests, pack registry, the",
        "  project's own lists).",
        "",
        "| Pipeline module | sha256 |",
        "| :--- | :--- |",
    ])
    for name, digest in fingerprints["code"].items():  # type: ignore[union-attr]
        lines.append(f"| `{name}` | `{digest}` |")
    lines.extend([
        "",
        "## After the lexicon is rebuilt",
        "",
        "```bash",
        "python3 tools/dict-pipeline/pack_manifests.py     # only when a pack folder changed",
        "python3 tools/dict-pipeline/build_dictionaries.py # builds the lexicon, writes the record, runs the sync",
        "python3 tools/provenance/sync.py --check          # proves every statement is in step",
        "```",
        "",
        "`build_dictionaries.py` runs `tools/provenance/sync.py` itself when it writes the app's dictionary folder.",
        "Files the sync writes or fills:",
        "",
    ])
    for path, what in derived_files_list():
        lines.append(f"- `{path}`: {what}")
    lines.append("")
    return "\n".join(lines)


def derived_files_list() -> List[Tuple[str, str]]:
    return [
        (PAGE, "this page (whole file)"),
        ("NOTICE", "the lexicon section, from `" + NOTICE_TEMPLATE + "` (whole file)"),
        ("app/src/main/assets/license/notice.txt", "copy of `NOTICE` inside the APK (whole file)"),
        (CORPUS_MANIFEST, "corpus manifest of the lexicon (whole file)"),
        (CORPUS_CATALOG, "the lexicon's catalog entry, the word counts and the notice (fields)"),
        (WEBSITE_FACTS, "facts the website pages read (whole file)"),
        (ABOUT_LIBRARY, "in-app Third-party licenses entry for the lexicon's sources (whole file)"),
        (HISTORY, "current entry count and the superseded ones (fields)"),
        ("any tracked text file", "blocks between `AKSHAR:LEXICON:START` and `END`, and `<!--lex:key-->` values"),
    ]


def effective_single_licence(r: Record) -> str:
    """The strictest licence id among the parts, as the corpus tool ranks them for a merged pack."""
    corpus_dir = r.repo_root / "tools" / "corpus"
    if str(corpus_dir) not in sys.path:
        sys.path.insert(0, str(corpus_dir))
    import akshar_corpus  # noqa: E402  (standard library only)

    known = [i for i in lexicon_manifest.split_expression(str(r.licence["spdx_expression_of_the_parts"])) if i in akshar_corpus.ALLOWED_LICENSES]
    if not known:
        raise SystemExit("no licence id of the lexicon is in the corpus tool's registry")
    return max(known, key=lambda i: (akshar_corpus.ALLOWED_LICENSES[i]["rank"], i))


def render_corpus_manifest(r: Record) -> str:
    tsv = r.tsv()
    hunspell: Dict[str, object] = r.manifest["hunspell_vocabulary"]  # type: ignore[assignment]
    built = str(r.prov.get("generated_date_utc", ""))
    single = effective_single_licence(r)
    manifest = {
        "schema_version": "1.0",
        "dataset_id": CORPUS_DATASET_ID,
        "name": "Akshar Nepali Lexicon (akshar_ne_v1), as shipped",
        "description": (
            "The Nepali lexicon the keyboard ships, built by tools/dict-pipeline/build_dictionaries.py "
            f"(configuration {r.manifest['configuration']}). Written by tools/provenance/sync.py from "
            f"{PROVENANCE}; do not edit. Origin of the entries: " + origin_sentence(r) + ". "
            "It is compiled by a program and is not human-verified as a whole, hence the generated tier."
        ),
        "dataset_type": "vocabulary",
        "locale": "ne-NP",
        "version": f"{r.prov.get('dictionary_version', '')}+{built}",
        "verification_tier": "generated",
        "verification_status": "provisional-generated",
        "license": single,
        "license_spdx": str(r.licence["spdx_expression_of_the_parts"]),
        "license_boundary": (
            f"The field 'license' takes one id; it holds {single}, the strictest id among the parts as "
            "tools/corpus/akshar_corpus.py ranks licences for a merged pack. It is not a decision on the licence of "
            "the combined file. " + combined_licence_sentence(r) + " " + share_alike_sentence(r)
        ),
        "redistribution_allowed": True,
        "provenance": {
            "origin": "tools/dict-pipeline/build_dictionaries.py from the packs " + ", ".join(r.read) + " and the pinned Hunspell files",
            "attribution": str(r.prov.get("attribution", "")),
            "upstream_url": str(hunspell.get("upstream_homepage", "")),
            "reference_path": f"{DICT_DIR}/ne_NP/{LEXICON_TSV}",
            "provenance_file": PROVENANCE,
            "collected_date_utc": built,
            "provisional_frequencies": bool(r.prov.get("provisional_frequencies", False)),
            "notes": " ".join(summary_sentences(r)),
        },
        "data_file": f"{DICT_DIR}/ne_NP/{LEXICON_TSV}",
        "schema_ref": "corpus/schemas/vocabulary.schema.json",
        "sha256": tsv["sha256"],
        "record_count": r.entries,
        "contains_provisional": True,
        "tiers_included": ["generated"],
        "pii_scrubbed": True,
        "created_at_utc": f"{built}T00:00:00Z",
        "updated_at_utc": f"{built}T00:00:00Z",
    }
    return dump_json(manifest)


def render_website_facts(r: Record) -> str:
    akd = r.akd()
    release = r.release_with_quarantined()
    facts = {
        "_comment": "Written by tools/provenance/sync.py from " + PROVENANCE + ". Do not edit.",
        "dictionaryVersion": r.prov.get("dictionary_version", ""),
        "configuration": r.manifest["configuration"],
        "builtUtc": r.prov.get("generated_date_utc", ""),
        "entries": r.entries,
        "entriesText": fmt(r.entries),
        "pairs": r.manifest["pairs"],
        "pairHeads": akd.get("mwe_and_bigram_heads", 0),
        "aliases": r.manifest["aliases"],
        "akdBytes": akd["bytes"],
        "akdSizeText": mib(akd["bytes"]),
        "fromHunspell": r.origin(lexicon_manifest.ORIGIN_MPP),
        "fromOwnLists": r.origin(lexicon_manifest.ORIGIN_OWN),
        "fromAdmittedWords": r.origin(lexicon_manifest.ORIGIN_ADMITTED),
        "packsInFile": r.in_build,
        "packsForMarksOnly": r.marks_only,
        "packsNotRead": r.not_read,
        "licenceParts": lexicon_manifest.split_expression(str(r.licence["spdx_expression_of_the_parts"])),
        "licenceExpression": r.licence["spdx_expression_of_the_parts"],
        "shareAlikePacksInFile": list(r.licence.get("share_alike_packs_in_the_file") or []),  # type: ignore[arg-type]
        "originText": origin_sentence(r),
        "shareAlikeText": share_alike_sentence(r),
        "combinedLicenceText": combined_licence_sentence(r),
        "quarantineText": quarantine_sentence(r),
        "summaryText": " ".join(summary_sentences(r)),
        "lastReleaseWithQuarantinedLists": (
            dict(release, entriesText=fmt(release.get("entries", 0))) if release else None
        ),
        "englishEntries": r.english.get("counts", {}).get("total_words", 0) if r.english else 0,  # type: ignore[union-attr]
        "sources": [
            {key: row[key] for key in ("title", "pack", "role", "licence", "attribution", "url")}
            for row in r.sources()
        ],
    }
    return dump_json(facts)


def render_about_library(r: Record) -> str:
    """One in-app entry that credits every source of the lexicon beyond the two with their own entry."""
    parts: List[str] = [
        f"The Nepali lexicon ({fmt(r.entries)} entries) is compiled by the project from open sources; each keeps its "
        "own licence. Weights, word pairs and name marks use aggregate counts and single words only (no sentence "
        "of any source is included). Sources:"
    ]
    for row in r.sources():
        credit = row["attribution"] if row["role"] != "evidence for admitted words" else row["title"]
        parts.append(f"- {credit} [{row['role']}; {row['licence']}]")
    parts.append(share_alike_sentence(r))
    parts.append(combined_licence_sentence(r))
    library = {
        "uniqueId": ABOUT_LIBRARY_ID,
        "name": "Akshar Nepali Lexicon: sources, licences and attribution",
        "description": "\n".join(parts),
        "developers": [{"name": "The Akshar Contributors and the listed sources", "organisationUrl": "https://projectakshar.org"}],
        "website": "https://github.com/Rajsitaula/akshar/blob/main/" + PAGE,
        "licenses": about_library_licences(r),
    }
    return dump_json(library)


# In-app licence entries. The LGPL text and the Apache licence have entries of their own; every
# licence text of the packs this build read becomes an entry written by this tool, so that the
# notices a licence asks to keep (the MIT copyright lines, the Creative Commons legal code) are in
# the app and follow the packs.
ABOUT_LICENCES_DIR = "app/src/main/config/licenses"
ABOUT_LICENCE_PREFIX = "lexicon-"
ABOUT_LICENCE_FIXED = {"LGPL-2.1-only": "lgpl-2.1", "Apache-2.0": "Apache-2.0"}
LICENCE_URLS = {
    "CC-BY-4.0": "https://creativecommons.org/licenses/by/4.0/legalcode",
    "CC-BY-3.0": "https://creativecommons.org/licenses/by/3.0/legalcode",
    "CC-BY-2.0-FR": "https://creativecommons.org/licenses/by/2.0/fr/legalcode",
    "CC-BY-SA-4.0": "https://creativecommons.org/licenses/by-sa/4.0/legalcode",
    "CC0-1.0": "https://creativecommons.org/publicdomain/zero/1.0/legalcode",
    "ODbL-1.0": "https://opendatacommons.org/licenses/odbl/1-0/",
    "MIT": "https://opensource.org/license/mit",
}


def pack_licence_texts(r: Record) -> Dict[str, Dict[str, str]]:
    """hash -> {name, url, content} for every licence text of the packs this build read."""
    by_stem: Dict[str, Dict[str, str]] = {}
    for pack in r.read:
        for name in r.packs[pack].get("licence_files", []):  # type: ignore[union-attr]
            path = r.repo_root / str(name)
            if not path.is_file():
                continue
            stem = path.stem
            content = path.read_text(encoding="utf-8")
            key = ABOUT_LICENCE_PREFIX + stem.lower()
            if key in by_stem and by_stem[key]["content"] != content:
                key = f"{ABOUT_LICENCE_PREFIX}{pack}-{stem.lower()}"
            by_stem[key] = {
                "name": f"{stem} (licence text of the Nepali lexicon packs)",
                "url": LICENCE_URLS.get(stem, ""),
                "content": content,
            }
    return {key: by_stem[key] for key in sorted(by_stem)}


def render_about_licence(key: str, entry: Mapping[str, str]) -> str:
    return dump_json({"hash": key, "name": entry["name"], "url": entry["url"], "content": entry["content"]})


def about_library_licences(r: Record) -> List[str]:
    out: List[str] = []
    for licence_id in lexicon_manifest.split_expression(str(r.licence["spdx_expression_of_the_parts"])):
        ref = ABOUT_LICENCE_FIXED.get(licence_id)
        if ref and ref not in out:
            out.append(ref)
    return out + list(pack_licence_texts(r))


def generated_licence_files(r: Record) -> Dict[str, str]:
    return {
        f"{ABOUT_LICENCES_DIR}/{key}.json": render_about_licence(key, entry)
        for key, entry in pack_licence_texts(r).items()
    }


def orphan_licence_files(r: Record) -> List[str]:
    """Licence entries this tool wrote for a pack that the build no longer reads."""
    wanted = set(generated_licence_files(r))
    folder = r.repo_root / ABOUT_LICENCES_DIR
    if not folder.is_dir():
        return []
    return sorted(
        f"{ABOUT_LICENCES_DIR}/{path.name}" for path in folder.glob(ABOUT_LICENCE_PREFIX + "*.json")
        if f"{ABOUT_LICENCES_DIR}/{path.name}" not in wanted
    )


WHOLE_FILES: Dict[str, Callable[[Record], str]] = {
    PAGE: render_page,
    "NOTICE": render_notice,
    "app/src/main/assets/license/notice.txt": render_notice,
    CORPUS_MANIFEST: render_corpus_manifest,
    WEBSITE_FACTS: render_website_facts,
    ABOUT_LIBRARY: render_about_library,
}


# ---------------------------------------------------------------------------------------------
# Fields of JSON files
# ---------------------------------------------------------------------------------------------


def patch_catalog(r: Record, catalog: Dict[str, object]) -> Dict[str, object]:
    manifest = json.loads(render_corpus_manifest(r))
    entry = {
        "dataset_id": CORPUS_DATASET_ID,
        "manifest_path": CORPUS_MANIFEST,
        "dataset_type": manifest["dataset_type"],
        "locale": manifest["locale"],
        "verification_tier": manifest["verification_tier"],
        "verification_status": manifest["verification_status"],
        "license": manifest["license"],
        "license_spdx": manifest["license_spdx"],
        "redistribution_allowed": manifest["redistribution_allowed"],
        "record_count": manifest["record_count"],
        "sha256": manifest["sha256"],
        "provisional_frequencies": manifest["provenance"]["provisional_frequencies"],
        "reference_path": manifest["provenance"]["reference_path"],
    }
    datasets: List[Dict[str, object]] = list(catalog.get("datasets", []))  # type: ignore[arg-type]
    retired = {str(d.get("dataset_id")) for d in catalog.get("retired_datasets", [])}  # type: ignore[union-attr]
    datasets = [d for d in datasets if d.get("dataset_id") not in retired]
    if any(d.get("dataset_id") == CORPUS_DATASET_ID for d in datasets):
        datasets = [entry if d.get("dataset_id") == CORPUS_DATASET_ID else d for d in datasets]
    else:
        datasets.insert(0, entry)
    out = dict(catalog)
    out["datasets"] = datasets
    out["updated_at_utc"] = f"{r.prov.get('generated_date_utc', '')}T00:00:00Z"
    out["truth_policy_notice"] = (
        "This catalog reports exact, verifiable counts and provenance. The record of the shipped Nepali lexicon ("
        + CORPUS_DATASET_ID + ") is written by tools/provenance/sync.py from " + PROVENANCE + "; its sources, "
        "licences and attribution are listed in " + PAGE + ". The Academy-derived word lists are quarantined and "
        "are in no dataset of this catalog."
    )
    targets = dict(out.get("collection_targets", {}))  # type: ignore[arg-type]
    words = dict(targets.get("unique_nepali_words", {}))  # type: ignore[arg-type]
    words["current_imported"] = r.origin(lexicon_manifest.ORIGIN_MPP)
    words["current_generated_provisional"] = r.entries - r.origin(lexicon_manifest.ORIGIN_MPP)
    words["notes"] = (
        "Entries of the shipped lexicon (" + CORPUS_DATASET_ID + "). Imported: entries that are roots of the MPP "
        "Hunspell dictionary or forms made by its affix rules. Generated: words admitted by the pipeline on the "
        "evidence of open sources and the project's own lists (the engine's starter lists are among them and are "
        "not counted a second time). None is human-verified as a set."
    )
    targets["unique_nepali_words"] = words
    out["collection_targets"] = targets
    return out


JSON_PATCHES: Dict[str, Callable[[Record, Dict[str, object]], Dict[str, object]]] = {
    CORPUS_CATALOG: patch_catalog,
}


def patch_history(r: Record, history: Dict[str, object]) -> Dict[str, object]:
    """Moves the count of the lexicon that was current before a rebuild to the superseded list."""
    out = dict(history)
    current = dict(out.get("current") or {})  # type: ignore[arg-type]
    superseded: List[Dict[str, object]] = [dict(x) for x in out.get("superseded_entry_counts", [])]  # type: ignore[union-attr]
    previous = current.get("entries")
    if isinstance(previous, int) and previous != r.entries and all(x.get("entries") != previous for x in superseded):
        superseded.append({
            "entries": previous,
            "what": f"lexicon built {current.get('built', '')} (configuration {current.get('configuration', '')}), replaced by a rebuild",
        })
    superseded = [x for x in superseded if x.get("entries") != r.entries]
    out["current"] = {
        "entries": r.entries,
        "built": r.prov.get("generated_date_utc", ""),
        "configuration": r.manifest["configuration"],
        "tsv_sha256": r.tsv()["sha256"],
    }
    out["superseded_entry_counts"] = superseded
    return out


# ---------------------------------------------------------------------------------------------
# Files of the tree
# ---------------------------------------------------------------------------------------------


def tracked_files(repo_root: Path) -> List[str]:
    try:
        raw = subprocess.run(
            ["git", "-C", str(repo_root), "ls-files", "-z", "--cached", "--others", "--exclude-standard"],
            check=True, capture_output=True,
        ).stdout
        names = [n for n in raw.decode("utf-8").split("\0") if n]
        if names:
            return sorted(set(names))
    except (OSError, subprocess.CalledProcessError):
        pass
    skip = {".git", "build", "node_modules", ".gradle", ".svelte-kit", "__pycache__"}
    names = []
    for folder, dirs, files in os.walk(repo_root):
        dirs[:] = [d for d in dirs if d not in skip]
        for name in files:
            names.append((Path(folder) / name).relative_to(repo_root).as_posix())
    return sorted(names)


def is_text_name(name: str) -> bool:
    path = Path(name)
    return path.suffix.lower() in TEXT_SUFFIXES or path.name in TEXT_NAMES


def read_text(repo_root: Path, name: str) -> Optional[str]:
    path = repo_root / name
    try:
        if not path.is_file() or path.stat().st_size > MAX_TEXT_BYTES:
            return None
        return path.read_text(encoding="utf-8")
    except (OSError, UnicodeDecodeError):
        return None


def fill_markers(text: str, name: str, r: Record, values: Mapping[str, str], problems: List[str]) -> str:
    def block(match: "re.Match[str]") -> str:
        block_id = match.group("id")
        renderer = BLOCKS.get(block_id)
        if renderer is None:
            problems.append(f"{name}: unknown block id {block_id!r} (known: {', '.join(sorted(BLOCKS))})")
            return match.group(0)
        body = renderer(r)
        lead = match.group("lead")
        if match.group("style") == "#":
            body = "\n".join((lead + "# " + line).rstrip() if line else lead + "#" for line in body.split("\n"))
        elif lead:
            body = "\n".join((lead + line).rstrip() for line in body.split("\n"))
        return match.group("open") + body + "\n" + match.group("close")

    def inline(match: "re.Match[str]") -> str:
        key = match.group("key")
        if key not in values:
            problems.append(f"{name}: unknown value key {key!r} (known: {', '.join(sorted(values))})")
            return match.group(0)
        return mark(key, values[key])

    out = BLOCK_RE.sub(block, text)
    out = INLINE_RE.sub(inline, out)
    return out


def unmatched_markers(text: str, name: str) -> List[str]:
    """Marker text that the patterns did not consume (a typo would otherwise leave a block stale for ever)."""
    rest = INLINE_RE.sub("", BLOCK_RE.sub("", text))
    return [f"{name}: malformed lexicon marker"] if ANY_MARK_RE.search(rest) else []


# Files that describe the marker syntax itself and so hold marker text that is not a marker.
MARKER_DOC_FILES = {"tools/provenance/sync.py", "tools/provenance/test_sync.py", "tools/provenance/README.md"}


def planned_writes(r: Record, problems: List[str]) -> Dict[str, str]:
    """Every file the tool owns or fills, with the text it must have."""
    repo_root = r.repo_root
    out: Dict[str, str] = {}
    for name, renderer in WHOLE_FILES.items():
        out[name] = renderer(r)
    out.update(generated_licence_files(r))
    for name, patcher in JSON_PATCHES.items():
        path = repo_root / name
        if not path.is_file():
            problems.append(f"missing {name}")
            continue
        out[name] = dump_json(patcher(r, json.loads(path.read_text(encoding="utf-8"))))
    out[HISTORY] = dump_json(patch_history(r, r.history))
    values = inline_values(r)
    for name in tracked_files(repo_root):
        if name in out or name in MARKER_DOC_FILES or not is_text_name(name):
            continue
        text = read_text(repo_root, name)
        if text is None or not ANY_MARK_RE.search(text):
            continue
        problems.extend(unmatched_markers(text, name))
        out[name] = fill_markers(text, name, r, values, problems)
    return out


# ---------------------------------------------------------------------------------------------
# The record against the tree
# ---------------------------------------------------------------------------------------------


def count_tsv_rows(path: Path) -> int:
    with path.open("r", encoding="utf-8") as fh:
        return sum(1 for line in fh if line.strip() and not line.startswith("#"))


def record_errors(r: Record, strict_code: bool) -> Tuple[List[str], List[str]]:
    """(errors, notes): the record against the shipped files, the pack manifests and the inputs."""
    errors: List[str] = []
    notes: List[str] = []
    repo_root = r.repo_root
    ne_dir = repo_root / DICT_DIR / "ne_NP"

    for name, meta in r.outputs.items():
        path = (ne_dir / name).resolve()
        if not path.is_file():
            errors.append(f"record names an output that is missing: {name}")
            continue
        if lexicon_manifest.sha256_file(path) != meta.get("sha256"):
            errors.append(f"{name}: sha256 differs from the record (rebuild, or the file was changed by hand)")
        if "bytes" in meta and path.stat().st_size != meta["bytes"]:
            errors.append(f"{name}: size differs from the record")
    tsv_path = ne_dir / LEXICON_TSV
    if tsv_path.is_file():
        rows = count_tsv_rows(tsv_path)
        stated = {
            "lexicon_manifest.entries.total": r.entries,
            f"outputs[{LEXICON_TSV}].entries": r.tsv().get("entries"),
            f"outputs[{LEXICON_AKD}].entries": r.akd().get("entries"),
            "counts.entries": r.prov.get("counts", {}).get("entries"),  # type: ignore[union-attr]
            "counts.total_words": r.prov.get("counts", {}).get("total_words"),  # type: ignore[union-attr]
        }
        for where, value in stated.items():
            if value != rows:
                errors.append(f"{where} is {value}, the lexicon file holds {rows} rows")
    if sum(r.per_origin.values()) != r.entries:
        errors.append("entries per origin do not add up to the total")
    per_pack: Dict[str, Dict[str, object]] = r.manifest["entries"]["per_pack"]  # type: ignore[index]
    if sum(int(p["total"]) for p in per_pack.values()) != r.entries:  # type: ignore[call-overload]
        errors.append("entries per pack do not add up to the total")
    for pack in per_pack:
        if pack not in r.in_build:
            errors.append(f"entries are counted for {pack!r}, which is not a pack of this build")

    packs_dir = repo_root / "tools" / "dict-pipeline" / "sources" / "packs"
    for pack in r.read:
        record = r.packs.get(pack, {})
        stated_manifest = record.get("pack_manifest")
        current = lexicon_manifest.load_pack(pack, packs_dir)
        if not stated_manifest or current is None:
            errors.append(f"pack {pack}: no PACK.json; the shipped lexicon must be built from packs with a manifest")
            continue
        path = packs_dir / pack / lexicon_manifest.PACK_FILE
        if lexicon_manifest.sha256_file(path) != stated_manifest.get("sha256"):  # type: ignore[union-attr]
            errors.append(f"pack {pack}: PACK.json changed since the lexicon was built (rebuild the lexicon)")
        fresh = lexicon_manifest.pack_record(pack, packs_dir, repo_root)
        for key in (
            "licence_spdx", "source_class", "sources", "word_evidence_sources", "vocabulary_sources", "licence_files",
            "recognition_words",
        ):
            if fresh.get(key) != record.get(key):
                errors.append(f"pack {pack}: {key} in the record differs from PACK.json")
        if not record.get("licence_spdx"):
            errors.append(f"pack {pack}: no licence")
        for name in record.get("licence_files", []):  # type: ignore[union-attr]
            if not (repo_root / str(name)).is_file():
                errors.append(f"pack {pack}: licence text missing: {name}")
        for source in record.get("sources", []):  # type: ignore[union-attr]
            if not source.get("licence_spdx") or not source.get("attribution"):
                errors.append(f"pack {pack}: source {source.get('id')!r} has no licence or no attribution")
        for source in record.get("word_evidence_sources", []):  # type: ignore[union-attr]
            if not source.get("licence_as_stated"):
                errors.append(f"pack {pack}: word-evidence source {source.get('id')!r} has no licence")
            if source.get("class") not in ("production", "pack"):
                errors.append(f"pack {pack}: word-evidence source {source.get('id')!r} has class {source.get('class')!r}")
        if pack in r.in_build and record.get("source_class") == "pack" and not r.share_alike_decision():
            pass  # reported below with the licence ids
    if r.manifest.get("internal_statistics_used"):
        errors.append("the record says internal-class statistics were used: such a build must not be the shipped lexicon")
    if str(r.manifest.get("configuration")) != str(r.prov.get("configuration")):
        errors.append("configuration differs between the record and the provenance file")

    # The recognition tail: the binary's record, the manifest and the packs must name the same lists.
    tail = r.recognition_tail()
    if sorted(str(p) for p in tail.get("packs", [])) != sorted(r.recognition_packs()):  # type: ignore[union-attr]
        errors.append("the recognition tail of the binary and lexicon_manifest.recognition_words name different packs")
    for pack in r.recognition_packs():
        stated = r.packs.get(pack, {}).get("recognition_words") or {}
        compiled = (tail.get("lists") or {}).get(pack) or {}  # type: ignore[union-attr]
        if pack not in r.in_build:
            errors.append(f"recognition words of pack {pack}, which is not a pack of this build")
        if not stated or stated.get("sha256") != compiled.get("sha256"):  # type: ignore[union-attr]
            errors.append(f"pack {pack}: the recognition list in the record is not the one compiled into the binary")
        for source in stated.get("sources", []):  # type: ignore[union-attr]
            if not source.get("licence_as_stated") or not source.get("url"):
                errors.append(f"pack {pack}: recognition source {source.get('id')!r} has no licence or no address")
            if source.get("class") != r.packs.get(pack, {}).get("source_class"):
                errors.append(
                    f"pack {pack}: recognition source {source.get('id')!r} has class {source.get('class')!r}"
                )
    if lexicon_manifest.recognition_record(r.recognition_packs(), r.packs) != (r.manifest.get("recognition_words") or {}):
        errors.append("lexicon_manifest.recognition_words differs from what the pack records give")

    # Licence fields of the provenance file must be the ones the packs give.
    fresh_licence = lexicon_manifest.licence_record(r.in_build, r.marks_only, r.packs)
    if fresh_licence != r.licence:
        errors.append("lexicon_manifest.licence differs from what the pack records give")
    source = json.loads((repo_root / "tools" / "dict-pipeline" / "sources.json").read_text(encoding="utf-8"))["locales"]["ne_NP"]
    for key, value in lexicon_manifest.top_level_licence_fields(r.manifest, source).items():
        if r.prov.get(key) != value:
            errors.append(f"{PROVENANCE}: field {key!r} is not the one the pack manifests give")
    merged = list(r.licence.get("share_alike_packs_in_the_file") or [])  # type: ignore[arg-type]
    if merged and not r.share_alike_decision():
        errors.append(
            "the shipped file holds entries of the share-alike pack(s) " + ", ".join(merged)
            + ": this needs an owner decision recorded in " + DECISIONS + " (share_alike_in_one_file)"
        )

    # Inputs of the build against the tree.
    inputs: Dict[str, object] = r.manifest["fingerprints"]["inputs"]  # type: ignore[index]
    for key in ("dic", "aff"):
        meta = source["files"][key]
        if inputs["hunspell"].get(meta["filename"]) != meta["sha256"]:  # type: ignore[union-attr]
            errors.append(f"Hunspell file {meta['filename']}: the lexicon was built from another file than sources.json pins")
    for name, digest in inputs.get("pack_registry", {}).items():  # type: ignore[union-attr]
        path = packs_dir / name
        if not path.is_file() or lexicon_manifest.sha256_file(path) != digest:
            errors.append(f"{name} of the packs folder changed since the lexicon was built (rebuild the lexicon)")
    for key, meta in inputs.get("own_files", {}).items():  # type: ignore[union-attr]
        path = repo_root / str(meta["file"])
        if not path.is_file() or lexicon_manifest.sha256_file(path) != meta["sha256"]:
            errors.append(f"{meta['file']} changed since the lexicon was built (rebuild the lexicon)")
    kotlin_dir = repo_root / "core" / "nepali-linguistics" / "src" / "commonMain" / "kotlin" / "org" / "akshar" / "linguistics"
    if kotlin_dir.is_dir():
        import nepali_lexicon  # noqa: E402

        now = lexicon_manifest.kotlin_lists_fingerprint(nepali_lexicon.read_kotlin_word_lists(kotlin_dir))
        if now != inputs.get("kotlin_lists"):
            errors.append("the words of the engine's Lexicon*.kt lists changed since the lexicon was built (rebuild the lexicon)")
    if inputs.get("extra_inputs"):
        errors.append(f"the shipped lexicon was built with extra inputs that are not in the tree: {inputs['extra_inputs']}")

    code: Dict[str, str] = r.manifest["fingerprints"]["code"]  # type: ignore[index]
    changed = [
        name for name, digest in code.items()
        if not (repo_root / name).is_file() or lexicon_manifest.sha256_file(repo_root / name) != digest
    ]
    if changed:
        text = (
            "pipeline code changed since the lexicon was built: " + ", ".join(changed)
            + ". The shipped files are not proven to be what this code builds until build_dictionaries.py is run again."
        )
        (errors if strict_code else notes).append(text)

    # Credit: every source of a pack the build read is named in the notice that ships in the APK.
    notice = " ".join(notice_text(r).split())
    for row in r.sources():
        credit = (row["attribution"] or row["title"]).rstrip(".")
        if " ".join(credit.split()) not in notice:
            errors.append(f"NOTICE does not credit a source of pack {row['pack']}: {row['title']}")

    # Quarantine: none of the named files anywhere in the tree.
    quarantined = set(r.manifest["quarantined_and_not_read"]["files"])  # type: ignore[index]
    for name in tracked_files(repo_root):
        if Path(name).name in quarantined:
            errors.append(f"quarantined file is in the tree: {name}")
    return errors, notes


# ---------------------------------------------------------------------------------------------
# Counts of earlier lexicons
# ---------------------------------------------------------------------------------------------


DEVANAGARI_DIGITS = str.maketrans("0123456789", "\u0966\u0967\u0968\u0969\u096A\u096B\u096C\u096D\u096E\u096F")


def indian_grouping(number: int) -> str:
    """12,34,567 for 1234567: the grouping Nepali text uses."""
    text = str(number)
    if len(text) <= 3:
        return text
    head, tail = text[:-3], text[-3:]
    groups: List[str] = []
    while len(head) > 2:
        groups.insert(0, head[-2:])
        head = head[:-2]
    if head:
        groups.insert(0, head)
    return ",".join(groups + [tail])


def number_pattern(numbers: Iterable[int]) -> "re.Pattern[str]":
    forms: List[str] = []
    for number in sorted(set(numbers), reverse=True):
        forms.append(re.escape(f"{number:,}"))
        forms.append(str(number))
        if number % 1000 == 0 and number >= 10000:
            forms.append(f"{number // 1000}k")
        for grouped in (f"{number:,}", indian_grouping(number), str(number)):
            forms.append(re.escape(grouped.translate(DEVANAGARI_DIGITS)))
    return re.compile(
        r"(?<![0-9A-Za-z,.\u0966-\u096F])(" + "|".join(dict.fromkeys(forms)) + r")(?![0-9A-Za-z\u0966-\u096F]|,[0-9\u0966-\u096F])"
    )


def strip_generated(text: str) -> str:
    """The text without the parts this tool writes, keeping line numbers."""
    def blank(match: "re.Match[str]") -> str:
        return "\n" * match.group(0).count("\n")

    return INLINE_RE.sub(blank, BLOCK_RE.sub(blank, text))


def stale_mentions(r: Record, generated: Iterable[str], as_if_superseded: Sequence[int] = ()) -> List[str]:
    """Lines that still state the entry count of an earlier lexicon, outside the known records.

    [as_if_superseded] adds counts to look for. With the present count it answers the question a
    rebuild will ask: which hand-written line would be left stating the old number?
    """
    superseded = [int(x["entries"]) for x in r.history.get("superseded_entry_counts", [])]  # type: ignore[union-attr,call-overload]
    superseded = [n for n in superseded if n != r.entries] + list(as_if_superseded)
    if not superseded:
        return []
    pattern = number_pattern(superseded)
    known = _load_json(r.repo_root / KNOWN_MENTIONS, {})
    record_globs: List[str] = [str(x["path"]) for x in known.get("records", [])]  # type: ignore[union-attr,index]
    lines_ok: List[Dict[str, str]] = list(known.get("lines", []))  # type: ignore[arg-type]
    skip = set(generated) | {HISTORY, KNOWN_MENTIONS, PROVENANCE}
    found: List[str] = []
    used = [False] * len(lines_ok)
    for name in tracked_files(r.repo_root):
        if name in skip or not is_text_name(name) or any(fnmatch.fnmatch(name, g) for g in record_globs):
            continue
        text = read_text(r.repo_root, name)
        if text is None or not pattern.search(text):
            continue
        for number, line in enumerate(strip_generated(text).split("\n"), start=1):
            if not pattern.search(line):
                continue
            allowed = False
            for index, rule in enumerate(lines_ok):
                if fnmatch.fnmatch(name, rule["path"]) and rule["contains"] in line:
                    allowed = used[index] = True
            if not allowed:
                found.append(f"{name}:{number}: states the entry count of an earlier lexicon: {line.strip()[:160]}")
    for index, rule in enumerate(lines_ok):
        if not used[index]:
            found.append(f"{KNOWN_MENTIONS}: entry no longer matches any line: {rule['path']} / {rule['contains']!r}")
    return found


# ---------------------------------------------------------------------------------------------
# Command
# ---------------------------------------------------------------------------------------------


def run(repo_root: Path, check: bool, strict_code: bool = False, out: Callable[[str], None] = print) -> int:
    r = Record(repo_root)
    problems: List[str] = []
    errors, notes = record_errors(r, strict_code)
    writes = planned_writes(r, problems)
    stale = [name for name, text in sorted(writes.items()) if read_text(repo_root, name) != text]
    orphans = orphan_licence_files(r)
    if not check:
        for name in stale:
            path = repo_root / name
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(writes[name], encoding="utf-8")
            out(f"[written] {name}")
        for name in orphans:
            (repo_root / name).unlink()
            out(f"[removed] {name}")
        r = Record(repo_root)  # the history file may have changed
        stale, orphans = [], []
    problems.extend(f"licence entry of a pack that is no longer read: {name}" for name in orphans)
    mentions = stale_mentions(r, list(WHOLE_FILES) + list(generated_licence_files(r)))
    for text in notes:
        out(f"[NOTE] {text}")
    failures = errors + problems + [f"out of step with the record: {name}" for name in stale] + mentions
    if failures:
        for text in failures:
            out(f"[PROVENANCE FAIL] {text}")
        out(
            f"[PROVENANCE FAIL] {len(failures)} problem(s). After a rebuild of the lexicon run: "
            "python3 tools/provenance/sync.py"
        )
        return 1
    open_questions = open_decisions(r)
    out(
        f"[PROVENANCE OK] {fmt(r.entries)} entries, packs in the file: {', '.join(r.in_build)}; "
        f"{len(writes)} derived files in step with {PROVENANCE}; "
        f"{len(open_questions)} licence decision(s) open for the owner"
    )
    return 0


def main(argv: Optional[Sequence[str]] = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    parser.add_argument("--check", action="store_true", help="Write nothing; fail when anything is out of step.")
    parser.add_argument(
        "--strict-code", action="store_true",
        help="Also fail when a pipeline module changed since the lexicon was built (default: a note).",
    )
    parser.add_argument("--repo-root", type=Path, default=REPO_ROOT)
    args = parser.parse_args(argv)
    return run(args.repo_root.resolve(), check=args.check, strict_code=args.strict_code)


if __name__ == "__main__":
    raise SystemExit(main())
