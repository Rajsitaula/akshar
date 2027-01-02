#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Stage 5: morphology.

Every word goes through the engine's ``MorphologyAnalyseCli`` (see docs/linguistics/MORPHOLOGY.md,
section 6), with the project's open word list as the known roots. The answer per word is a stem,
a rule-id and a status. This stage then looks the stem up in the attestation table, so that a
form of a stem the list does not have is told apart from a form of a stem nobody has seen.

The engine never says that a word is correct. A rule-id ending in ``@MISSPELT`` or ``@JOINED``
names a known mistake: such a word is not vocabulary, whatever its count. A rule-id ending in
``@ALTERNATIVE`` names an accepted alternative (the short-u plural marker). The engine wrote
``@MISSPELT`` for those forms before it had that label, and ``spelling_flag`` still reads them
so: the first reading of a run keeps the columns it had, and the revised spelling step accepts
the form by the ruling that gave the engine its label (``vp_rules.RULINGS``).

Analyses are kept in a cache keyed by the jar and the root list, so a later run only sends new
words to the JVM. The JVM runs in chunks, each under its own ``akshar-heavy`` slot.
"""

from __future__ import annotations

import os
import shutil
import subprocess
from pathlib import Path
from typing import Dict, Iterator, List, Optional, Tuple

import vp_common as vc
import vp_normalize as vn

KTOOLS_VARIABLE = "AKSHAR_KTOOLS"
OPEN_LIST = vc.repo_root() / "app" / "src" / "main" / "assets" / "ime" / "dict" / "ne_NP" / "akshar_ne_v1.tsv"
CLI = "org.akshar.linguistics.benchmark.MorphologyAnalyseCli"
CHUNK = 1500000

STATUSES = ("root-known", "form-of-known-root", "form-of-unknown-root", "unanalysed")
COLUMNS = ("word", "stem", "rule", "status", "listed", "stem_groups", "stem_count", "generated_rule", "n_forms")


def ktools() -> Path:
    """The folder of the Kotlin tools (a JDK, the Kotlin standard library, the built engine jar).

    It is outside the repository and differs per machine, so only the environment names it.
    """
    root = os.environ.get(KTOOLS_VARIABLE)
    if not root:
        raise SystemExit(f"set {KTOOLS_VARIABLE} to the folder of the Kotlin tools (see README.md of this folder)")
    return Path(root)


def default_jar() -> Path:
    return ktools() / "agents" / "vocab-pipeline" / "out" / "core.jar"


def default_java() -> Path:
    return ktools() / "jdk-17.0.21.1+2" / "bin" / "java"


def stdlib() -> Path:
    return ktools() / "kotlinc" / "lib" / "kotlin-stdlib.jar"


def open_list_words(path: Path = OPEN_LIST) -> set:
    """Words of the project's open list (50,000 rows), normalized like every other token."""
    words = set()
    for r in vc.rows(path):
        if r and r[0]:
            words.add(vn.normalize(r[0])[0])
    return words


ALTERNATIVE = "ALTERNATIVE"


def engine_alternative(rule: str) -> bool:
    """Whether the engine names the form an accepted alternative of a standard form."""
    return bool(rule) and rule.endswith("@" + ALTERNATIVE)


def spelling_flag(rule: str) -> str:
    """STANDARD, VARIANT, JOINED or MISSPELT from a rule-id; '' when there is no rule.

    ``@ALTERNATIVE`` is read as MISSPELT, the flag the same forms had before the engine had the
    label; ``engine_alternative`` tells the two apart."""
    if not rule or rule == "-":
        return ""
    if "@" in rule:
        flag = rule.rsplit("@", 1)[1]
        return "MISSPELT" if flag == ALTERNATIVE else flag
    return "STANDARD"


def rule_base(rule: str) -> str:
    """The paradigm cell without the letters and the spelling flag: joins a mistake to its standard twin."""
    return rule.split("@", 1)[0].split(":", 1)[0]


def analyse_file(words_path: Path, out_path: Path, jar: Path, java: Path, roots: Path, heap: str = "700m") -> None:
    """Runs the CLI over one file of words under the machine's single heavy slot."""
    for needed in (java, jar):
        if not Path(needed).is_file():  # checked before queueing for the slot, which may be held for minutes
            raise FileNotFoundError(f"MorphologyAnalyseCli cannot run: {needed} is missing")
    cmd = [str(java), "-Xmx" + heap, "-cp", f"{jar}:{stdlib()}", CLI, "--roots", str(roots)]
    if shutil.which("akshar-heavy"):
        cmd = ["akshar-heavy"] + cmd
    part = out_path.with_name(out_path.name + ".part")
    with open(words_path, "rb") as fin, open(part, "wb") as fout:
        proc = subprocess.run(cmd, stdin=fin, stdout=fout, stderr=subprocess.PIPE)
    if proc.returncode != 0:
        raise RuntimeError(f"MorphologyAnalyseCli failed: {proc.stderr.decode('utf-8', 'replace')[-2000:]}")
    part.replace(out_path)


def _cache_path(run: vc.Run, jar: Path, roots: Path) -> Path:
    key = vc.sha256_file(jar)[:12] + "." + vc.sha256_file(roots)[:12]
    return run.cache / "morph" / f"analysed.{key}.tsv"


def update_cache(run: vc.Run, words: Iterator[str], jar: Path, java: Path, roots: Path) -> Tuple[Path, int]:
    """Analyses the words the cache does not have yet. Returns the cache file and how many were new."""
    cache = _cache_path(run, jar, roots)
    cache.parent.mkdir(parents=True, exist_ok=True)
    work = run.work / "morph"
    work.mkdir(parents=True, exist_ok=True)
    known = vc.Side(cache if cache.exists() else None)
    chunks: List[Path] = []
    new = 0
    out: Optional[vc.Writer] = None
    for word in words:
        if known.get(word) is not None:
            continue
        if out is None or out.rows >= CHUNK:
            if out is not None:
                out.close()
            chunks.append(work / f"todo-{len(chunks):04d}.txt")
            out = vc.Writer(chunks[-1])
        out.row((word,))
        new += 1
    if out is not None:
        out.close()
    if not chunks:
        return cache, 0
    done: List[Path] = []
    for i, chunk in enumerate(chunks):
        result = work / f"new-{i:04d}.tsv"
        vc.log(f"morph: chunk {i + 1}/{len(chunks)}")
        analyse_file(chunk, result, jar, java, roots)
        if sum(1 for _ in open(result, "rb")) != sum(1 for _ in open(chunk, "rb")):
            raise RuntimeError(f"{result}: the CLI did not answer one line per word")
        done.append(result)
    merged = cache.with_name(cache.name + ".part")
    with vc.Writer(merged) as w:
        for r in vc.merge_sorted(([cache] if cache.exists() else []) + done, run.tmp):
            w.row(r)
    merged.replace(cache)
    for p in chunks + done:
        p.unlink()
    return cache, new


def generated_rows(run: vc.Run) -> Iterator[List[str]]:
    """Rows (form, stem, rule-id, attested-by-generator, generator id) of every generated list, sorted by form."""
    files = sorted(run.generated.glob("*/forms.tsv.gz")) if run.generated.exists() else []
    if not files:
        return
    work = run.work / "morph"
    work.mkdir(parents=True, exist_ok=True)
    plain: List[Path] = []
    for f in files:
        target = work / f"generated-{f.parent.name}.tsv"
        with vc.Writer(target) as w:
            for r in vc.rows(f):
                if len(r) >= 3:
                    form = vn.normalize(r[0])[0]
                    w.row((form, r[1], r[2], r[3] if len(r) > 3 else "", f.parent.name))
        vc.sort_file(target, target, run.tmp)
        plain.append(target)
    yield from vc.merge_sorted(plain, run.tmp)
    for p in plain:
        p.unlink()


PINNED_ROOTS = "open-list-50k.fe17ca60.tsv"


def roots_file(run: vc.Run, explicit: Optional[str] = None) -> Path:
    """The list of known roots: ``--roots``, else the pinned open list, else the app's dictionary asset.

    The pinned file is the 50,000-row open list of commit fe17ca60
    (``git show fe17ca60:app/src/main/assets/ime/dict/ne_NP/akshar_ne_v1.tsv``). The asset in the
    working tree changes with every dictionary build, so a run names the list it used in its statistics.
    """
    if explicit:
        return Path(explicit)
    pinned = run.base / "inputs" / PINNED_ROOTS
    return pinned if pinned.exists() else OPEN_LIST


def run_stage(run: vc.Run, jar: Optional[str] = None, java: Optional[str] = None,
              roots: Optional[str] = None) -> Dict[str, object]:
    jar_path = Path(jar) if jar else default_jar()
    java_path = Path(java) if java else default_java()
    roots = roots_file(run, roots)
    attest = run.work / "attest.tsv"
    words = (r[0] for r in vc.rows(attest))
    cache, new = update_cache(run, words, jar_path, java_path, roots)
    listed = open_list_words(roots)

    # Pass 1: the analysis of every word; (stem, word) pairs for the stem lookup.
    by_status = {s: 0 for s in STATUSES}
    by_spelling: Dict[str, int] = {}
    stem_sink = vc.SortSink(run.tmp, memory="300M")
    side = vc.Side(cache)
    with vc.Writer(run.work / "morph.raw.tsv") as raw:
        for r in vc.rows(attest):
            word = r[0]
            a = side.get(word)
            if a is None:
                raise RuntimeError(f"morphology cache has no row for {word!r}")
            stem, rule, status = a[1], a[2], a[3]
            by_status[status] = by_status.get(status, 0) + 1
            flag = spelling_flag(rule)
            if flag:
                by_spelling[flag] = by_spelling.get(flag, 0) + 1
            raw.row((word, stem, rule, status, 1 if word in listed else 0))
            if stem != "-" and stem != word:
                stem_sink.row((stem, word))

    # Pass 2: is the stem itself in the attestation table? Sorted by stem, joined, sorted back by word.
    back = vc.SortSink(run.tmp, memory="300M")
    table = vc.Side(attest)
    stems_with_forms = 0
    for stem, bucket in vc.groups(stem_sink.sorted_rows()):
        row = table.get(stem)
        groups, count = (row[2], row[5]) if row is not None else ("0", "0")
        for _, word in bucket:
            back.row((word, "S", groups, count))
        if row is not None:
            back.row((stem, "N", len(bucket), 0))
            stems_with_forms += 1

    # Pass 3: which words the generator also makes (first rule only; the full list is its own output).
    gen = vc.Side(None)
    gen_rows = generated_rows(run)
    gen_groups = vc.groups(gen_rows)
    gen_cur = next(gen_groups, None)
    table2 = vc.Side(attest)
    generated_total = generated_attested = generated_rows_total = 0
    stem_side = vc.groups(back.sorted_rows())
    stem_cur = next(stem_side, None)
    with vc.Writer(run.work / "morph.tsv") as out, vc.Writer(run.out / "generated-forms.tsv.gz") as gout:
        gout.row(("form", "stem", "rule", "generator", "attested", "n_sources", "n_groups", "count_all"))
        for r in vc.rows(run.work / "morph.raw.tsv"):
            word = r[0]
            # generated forms that sort before this word are not attested by any source
            while gen_cur is not None and gen_cur[0] < word:
                generated_total += 1
                for g in gen_cur[1]:
                    gout.row((g[0], g[1], g[2], g[4], 0, 0, 0, 0))
                    generated_rows_total += 1
                gen_cur = next(gen_groups, None)
            gen_rule = "-"
            if gen_cur is not None and gen_cur[0] == word:
                att = table2.get(word)
                generated_total += 1
                generated_attested += 1
                for g in gen_cur[1]:
                    gout.row((g[0], g[1], g[2], g[4], 1, att[1] if att else 0, att[2] if att else 0, att[5] if att else 0))
                    generated_rows_total += 1
                gen_rule = gen_cur[1][0][2]
                gen_cur = next(gen_groups, None)
            groups, count, n_forms = "0", "0", "0"
            while stem_cur is not None and stem_cur[0] < word:
                stem_cur = next(stem_side, None)
            if stem_cur is not None and stem_cur[0] == word:
                for info in stem_cur[1]:
                    if info[1] == "S":
                        groups, count = info[2], info[3]
                    else:
                        n_forms = info[2]
            out.row((word, r[1], r[2], r[3], r[4], groups, count, gen_rule, n_forms))
        while gen_cur is not None:
            generated_total += 1
            for g in gen_cur[1]:
                gout.row((g[0], g[1], g[2], g[4], 0, 0, 0, 0))
                generated_rows_total += 1
            gen_cur = next(gen_groups, None)
    del gen
    (run.work / "morph.raw.tsv").unlink()
    stats: Dict[str, object] = {
        "jar_sha256": vc.sha256_file(jar_path), "roots_file": str(roots),
        "roots_sha256": vc.sha256_file(roots), "roots_words": len(listed), "words_sent_to_engine": new,
        "by_status": by_status, "by_spelling_level": dict(sorted(by_spelling.items())),
        "generated_distinct_forms": generated_total, "generated_rows": generated_rows_total,
        "generated_forms_attested_by_a_source": generated_attested,
        "generated_forms_not_attested": generated_total - generated_attested,
        "attested_words_that_are_the_stem_of_other_attested_words": stems_with_forms,
    }
    run.write_stats("morph", stats)
    return stats
