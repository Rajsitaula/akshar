#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Admits words into the licence-separated packs on independent evidence.

Evidence comes from two places and from nowhere else:

* the count tables of the corpora of ``corpora.json`` (train slices only), and
* a research vocabulary folder with one folder per source: ``SOURCE.json`` (class, licence, kind,
  register) and ``types.tsv.gz`` (``word<TAB>count<TAB>documents``, sorted by word; a word list has
  count 0). Every folder present when the tool runs is read, so a new source is picked up by
  running the tool again. ``sources/packs/admission_sources.json`` says which sources share text
  (independence groups) and which are left out, each with its reason.

No dictionary of unknown licence is read, here or anywhere in the build: a word is admitted
because independent open sources show it, never because some list contains it.

A word that is not yet an entry is admitted when its spelling passes the orthography checks and
one of these grounds holds, tried in this order:

``affix-grammar``           the affix grammar of the base dictionary generates it from one of its
                            roots, and at least one source shows it;
``joined-ending-on-entry``  it is an entry or an admitted word with a joined case or plural
                            ending, seen ADMIT_MIN_COUNT times in ADMIT_MIN_DOCUMENTS documents;
``name-list``               a whole label or a person-name token of the names pack, with the
                            same counts;
``open-word-list``          two word lists made by people, from different independence groups,
                            hold it;
``second-corpus-group``     the same counts, and two independence groups show it.

Not admitted, whatever the evidence: a word that is already an entry, a word that fails the
orthography checks or starts with a reph, a word with a nukta sign, a participle and its auxiliary
written as one, endings written apart from their word, and a word a repair rule would spell
differently.

Spelling twins. Frequent misspellings pass any attestation threshold, so a second check compares
each candidate with the entries and the other candidates that share a ``confusion_key`` with it (short
and long i and u, the sibilants, ब and व, the nasal signs, a final halanta, a left-out
chandrabindu). A candidate stands
beside a twin only where it is strictly more frequent than every twin that already stands; when
nothing separates two candidates neither stands. A held candidate is tried again in the next wider
scope with that scope's counts. A corpus word without grammar analysis or list support is also
held when a standing word one edit away is NEIGHBOUR_RATIO times more frequent in its scope
(one sign or letter left out, added or exchanged with its neighbour, a changed sign, or a letter
changed to one that sounds alike). A form whose stem is held, or whose stem is an unadmitted twin of
an entry, is held with it. Forms the affix grammar generates are spelled by the grammar and are
never held. Every twin, held or admitted, is listed with its counts in ``spelling_twins.tsv.gz``
in the work folder for a person to read: the key cannot say which spelling is right.

The grounds are tried three times with a growing set of source classes, and the first that
succeeds decides where the word goes:

1. ``production`` sources only                  -> ``packs/base/admitted_words.tsv.gz``
2. ``production`` and CC BY-SA ``pack`` sources -> ``packs/open-sa/words.tsv.gz``
3. every class, ``internal`` included           -> ``<work>/internal_only_words.tsv.gz``

So no word of the base list depends on share-alike text, and no committed list depends on an
internal source: the third list stays in the work folder and enters a build only when it is
named with ``--extra-admitted``. The third column of each list names the source classes, inside
the scope of that list, that show the word.

The sources are merged as sorted streams; no type table is held in memory.

Python standard library only.
"""

from __future__ import annotations

import argparse
import fnmatch
import gzip
import heapq
import io
import itertools
import json
import sys
from pathlib import Path
from typing import Callable, Dict, FrozenSet, Iterable, Iterator, List, NamedTuple, Optional, Sequence, Set, Tuple

_PIPELINE_DIR = Path(__file__).resolve().parent
if str(_PIPELINE_DIR) not in sys.path:
    sys.path.insert(0, str(_PIPELINE_DIR))

import corpus_counts  # noqa: E402
import morphology  # noqa: E402
import nepali_lexicon as lexicon  # noqa: E402
import orthography_repairs as ortho  # noqa: E402
import prepare_name_lists  # noqa: E402

SOURCES_FILE = "admission_sources.json"
SUMMARY_FILE = "admission.json"
BASE_LIST = "admitted_words.tsv.gz"
PACK_LIST = "words.tsv.gz"
INTERNAL_LIST = "internal_only_words.tsv.gz"
DETAIL_FILE = "admission_detail.tsv.gz"
TWINS_FILE = "spelling_twins.tsv.gz"
REPORT_FILE = "admission_report.json"

CLASSES = ("production", "pack", "internal")
# (name of the scope, classes whose sources may be used, pack folder or "" for the work folder)
SCOPES: Tuple[Tuple[str, Tuple[str, ...], str], ...] = (
    ("base", ("production",), "base"),
    ("open-sa", ("production", "pack"), "open-sa"),
    ("internal", ("production", "pack", "internal"), ""),
)
# Two lists made by people, from different groups, are enough without running text.
OPEN_LIST_MIN_GROUPS = 2
# Two independence groups must show a word that has no grammar analysis.
SECOND_GROUP_MIN_GROUPS = 2
# Nepali spelling has no nukta letters; a corpus word with the sign is foreign-script spelling.
FOREIGN_SIGNS = (ortho.NUKTA,)
# A corpus word without grammar analysis or list support is held when a standing word one edit
# away is at least this many times more frequent. One slip in twenty occurrences is far above the
# rate at which edited or web text misspells a word, so a spelling this rare beside its neighbour
# is explained by slips alone; a real word of its own is rarely that close to a frequent one.
NEIGHBOUR_RATIO = 20
NEIGHBOUR_GROUNDS = ("second-corpus-group",)
# What "one edit away" means is defined in orthography_repairs (within_one_edit), which the
# lexicon build shares.
SHARE_ALIKE_MARKS = ("BY-SA", "ShareAlike", "Share-Alike", "Share Alike")


_ENDINGS = frozenset(morphology.NOMINAL_SUFFIXES) | frozenset(morphology.BOUND_MARKERS)


class Source(NamedTuple):
    id: str
    klass: str          # production, pack or internal
    group: str          # independence group
    kind: str           # the kind of SOURCE.json, or "running-text" for a count table
    mined: bool         # a frequency list cut from running text by a program
    path: Path
    sha256: str         # of the table, taken before it is read
    origin: str         # "count table" or "research vocabulary"
    title: str
    licence: str
    record: Dict[str, object]


class Evidence(NamedTuple):
    count: int                       # occurrences in running text
    documents: int
    groups: FrozenSet[str]           # every independence group that shows the word
    curated_list_groups: FrozenSet[str]
    classes: Tuple[str, ...]
    any: bool


class Candidate(NamedTuple):
    scope: int                                   # index of the first scope whose evidence admits the word
    ground: str
    evidence: Tuple[Tuple[int, int, int], ...]   # per scope: count, documents, independence groups
    classes: Tuple[str, ...]                     # every class that shows the word
    sources: int                                 # bit set over the indexes of the sources that show it
    beyond_mined_lists: bool                     # a production source other than a mined list shows it


class Twin(NamedTuple):
    word: str
    scope: int                  # first scope in which the word can stand
    counts: Tuple[int, ...]     # occurrences per scope
    fixed: bool                 # an entry or a form the grammar generates: never held


within_one_edit = ortho.within_one_edit
_edit_keys = ortho.edit_keys


def resolve_twins(members: Sequence[Twin]) -> Dict[str, Optional[int]]:
    """The scope in which each candidate of one confusion key stands, or None when it is held."""
    final: Dict[str, Optional[int]] = {m.word: None for m in members if not m.fixed}
    for scope in range(len(SCOPES)):
        standing = [m for m in members if (m.scope <= scope if m.fixed else final[m.word] is not None)]
        best = max((m.counts[scope] for m in standing), default=-1)
        waiting = sorted(
            (m for m in members if not m.fixed and final[m.word] is None and m.scope <= scope),
            key=lambda m: (-m.counts[scope], m.word),
        )
        if not standing and len(waiting) > 1 and waiting[0].counts[scope] == waiting[1].counts[scope]:
            continue  # nothing separates the leading spellings in this scope
        for m in waiting:
            if m.counts[scope] > best:
                final[m.word] = scope
                best = m.counts[scope]
    return final


def _match(source_id: str, patterns: Iterable[str]) -> bool:
    return any(fnmatch.fnmatchcase(source_id, pattern) for pattern in patterns)


def load_config(packs_dir: Path) -> Dict[str, object]:
    return json.loads((packs_dir / SOURCES_FILE).read_text(encoding="utf-8"))


def group_of(source_id: str, record: Dict[str, object], config: Dict[str, object]) -> str:
    for group, patterns in sorted(config["independence_groups"].items()):  # type: ignore[union-attr]
        if _match(source_id, patterns):
            return group
    if record.get("kind") == "running-text":
        by_register = config.get("default_group_by_register", {})
        register = str(record.get("register", ""))
        if register in by_register:  # type: ignore[operator]
            return str(by_register[register])  # type: ignore[index]
    return source_id


def exclusion_reason(source_id: str, record: Dict[str, object], config: Dict[str, object], corpus_ids: Set[str]) -> str:
    """Why a research source is not read, or "" when it is read."""
    excluded = config.get("excluded", {})
    if source_id in excluded:  # type: ignore[operator]
        return str(excluded[source_id])  # type: ignore[index]
    for pattern, reason in sorted(config.get("excluded_patterns", {}).items()):  # type: ignore[union-attr]
        if fnmatch.fnmatchcase(source_id, pattern):
            return str(reason)
    superseded = config.get("superseded", {})
    if source_id in superseded:  # type: ignore[operator]
        return "superseded: " + str(superseded[source_id])  # type: ignore[index]
    if source_id in corpus_ids:
        return "superseded: counted from the project's own train slice"
    klass = str(record.get("class", ""))
    if klass not in CLASSES:
        return f"class '{klass}' is not read"
    licence = " ".join(str(record.get(key, "")) for key in ("licence", "licence_spdx"))
    if klass == "pack" and not any(mark in licence for mark in SHARE_ALIKE_MARKS):
        return "pack class with a licence other than CC BY-SA: no pack is built for it"
    if "quarantine" in json.dumps(record.get("also_read", ""), ensure_ascii=False):
        return "its record says a quarantined file was read to make it"
    if record.get("kind") == "generated":
        return "text written by a program"
    if "regional" in str(record.get("register", "")):
        return "another language variety (register marked regional)"
    return ""


def _digest(path: Optional[Path]) -> str:
    """sha256 of a table, or "" when it is not there (source folders change while others work)."""
    try:
        return corpus_counts.sha256_file(path) if path is not None else ""
    except OSError:
        return ""


def discover_sources(
    vocab_dir: Optional[Path], packs_dir: Path, internal_dir: Optional[Path], config: Dict[str, object]
) -> Tuple[List[Source], List[Dict[str, str]]]:
    """Every source that can be read now, and every one left out with its reason."""
    sources: List[Source] = []
    skipped: List[Dict[str, str]] = []
    registry = json.loads((packs_dir / corpus_counts.CORPORA_FILE).read_text(encoding="utf-8"))
    corpus_ids: Set[str] = set()
    for spec in registry["corpora"]:
        corpus_id = str(spec["id"])
        corpus_ids.add(corpus_id)
        folder = corpus_counts.table_folder(spec, packs_dir, internal_dir)
        path = folder / "unigrams" / f"{corpus_id}.tsv.gz" if folder is not None else None
        digest = _digest(path)
        if path is None or not digest:
            skipped.append({"id": corpus_id, "class": str(spec["class"]), "reason": "count table not present"})
            continue
        sources.append(Source(
            corpus_id, str(spec["class"]), str(spec["independence_group"]), "running-text", False, path, digest,
            "count table", str(spec["title"]), str(spec["licence_spdx"]), {},
        ))
    if vocab_dir is not None and vocab_dir.is_dir():
        for folder in sorted(p for p in vocab_dir.iterdir() if p.is_dir()):
            record_path, table = folder / "SOURCE.json", folder / "types.tsv.gz"
            try:
                record = json.loads(record_path.read_text(encoding="utf-8"))
            except (OSError, ValueError):  # the folder is being written by someone else right now
                skipped.append({"id": folder.name, "class": "", "reason": "no readable SOURCE.json"})
                continue
            reason = exclusion_reason(folder.name, record, config, corpus_ids)
            digest = "" if reason else _digest(table)
            if not reason and not digest:
                reason = "no types.tsv.gz"
            if reason:
                skipped.append({"id": folder.name, "class": str(record.get("class", "")), "reason": reason})
                continue
            sources.append(Source(
                folder.name, str(record["class"]), group_of(folder.name, record, config), str(record.get("kind", "")),
                _match(folder.name, config.get("mined_lists", ())), table, digest, "research vocabulary",  # type: ignore[arg-type]
                str(record.get("title", "")), str(record.get("licence_spdx") or record.get("licence", "")), record,
            ))
    return sources, skipped


def iter_rows(source_index: int, source: Source, stats: Dict[str, int]) -> Iterator[Tuple[str, int, int, int]]:
    """``(word, source index, count, documents)`` in the order of the file, which must be sorted."""
    previous = ""
    with gzip.open(source.path, "rt", encoding="utf-8") as fh:
        for line in fh:
            if line.startswith("#"):
                continue
            cols = line.rstrip("\n").split("\t")
            word = cols[0]
            if not word:
                continue
            if word < previous:
                raise SystemExit(f"{source.path}: not sorted by word at '{word}'")
            previous = word
            stats["rows"] += 1
            if ortho.lexicon_form(word) != word:
                stats["rows_not_in_normal_form"] += 1
                continue
            count = int(cols[1]) if len(cols) > 1 and cols[1] else 0
            documents = int(cols[2]) if len(cols) > 2 and cols[2] else 0
            yield word, source_index, count, max(documents, 1 if count else 0)


def evidence_in_scope(rows: Sequence[Tuple[Source, int, int]], classes: Tuple[str, ...]) -> Evidence:
    count = documents = 0
    groups: Set[str] = set()
    curated: Set[str] = set()
    seen: Set[str] = set()
    for source, row_count, row_documents in rows:
        if source.klass not in classes:
            continue
        seen.add(source.klass)
        groups.add(source.group)
        if row_count > 0:
            count += row_count
            documents += row_documents
        elif not source.mined and source.kind != "names":
            curated.add(source.group)
    return Evidence(count, documents, frozenset(groups), frozenset(curated), tuple(c for c in CLASSES if c in seen), bool(seen))


class Admission:
    """Decides word by word. Words must come in sorted order: a stem is decided before its forms."""

    def __init__(
        self,
        entries: FrozenSet[str],
        analyse: Callable[[str], bool],
        canonical: Callable[[str], str],
        strong_names: FrozenSet[str],
    ) -> None:
        self.entries = entries
        self.analyse = analyse
        self.canonical = canonical
        self.strong_names = strong_names
        self.admitted_scope: Dict[str, int] = {}
        self.rejected: Dict[str, int] = {}

    def _reject(self, reason: str) -> None:
        self.rejected[reason] = self.rejected.get(reason, 0) + 1

    def spelling_ok(self, word: str) -> bool:
        if word in self.entries:
            self._reject("already an entry")
            return False
        if not lexicon.is_admissible_spelling(word):
            self._reject("fails the orthography checks")
            return False
        if any(sign in word for sign in FOREIGN_SIGNS):
            self._reject("nukta sign")
            return False
        if ortho.starts_with_reph(word):
            self._reject("starts with a reph")
            return False
        split = morphology.split_nominal(word)
        if split is not None and split[0] in _ENDINGS:
            self._reject("endings written apart from their word")
            return False
        if morphology.split_glued_auxiliary(word) is not None:
            self._reject("participle and auxiliary written as one")
            return False
        if self.canonical(word) != word:
            self._reject("a repair rule gives another spelling")
            return False
        return True

    def ground(self, word: str, ev: Evidence, scope_index: int, grammar_form: bool) -> str:
        if not ev.any:
            return ""
        counted = ev.count >= lexicon.ADMIT_MIN_COUNT and ev.documents >= lexicon.ADMIT_MIN_DOCUMENTS
        if grammar_form:
            return "affix-grammar"
        if counted:
            split = morphology.split_nominal(word)
            if split is not None:
                stem = split[0]
                if stem in self.entries or self.admitted_scope.get(stem, len(SCOPES)) <= scope_index:
                    return "joined-ending-on-entry"
            if word in self.strong_names:
                return "name-list"
        if len(ev.curated_list_groups) >= OPEN_LIST_MIN_GROUPS:
            return "open-word-list"
        if counted and len(ev.groups) >= SECOND_GROUP_MIN_GROUPS:
            return "second-corpus-group"
        return ""

    def decide(self, word: str, rows: Sequence[Tuple[Source, int, int]], source_bits: int = 0) -> Optional[Candidate]:
        """The first scope whose evidence admits ``word``; the twin check comes after all words are seen."""
        if not self.spelling_ok(word):
            return None
        grammar_form = self.analyse(word)
        evidence = [evidence_in_scope(rows, classes) for _scope, classes, _pack in SCOPES]
        for scope_index, ev in enumerate(evidence):
            ground = self.ground(word, ev, scope_index, grammar_form)
            if ground:
                self.admitted_scope[word] = scope_index
                return Candidate(
                    scope_index, ground, tuple((e.count, e.documents, len(e.groups)) for e in evidence),
                    evidence[-1].classes, source_bits,
                    any(source.klass == "production" and not source.mined for source, _c, _d in rows),
                )
        self._reject("evidence below the thresholds")
        return None


def merged_words(
    sources: Sequence[Source], stats: List[Dict[str, int]]
) -> Iterator[Tuple[str, List[Tuple[Source, int, int]], int]]:
    """Every word with its rows and the bit set of the sources that show it, in sorted order."""
    streams = [iter_rows(index, source, stats[index]) for index, source in enumerate(sources)]
    for word, group in itertools.groupby(heapq.merge(*streams), key=lambda row: row[0]):
        rows: List[Tuple[Source, int, int]] = []
        bits = 0
        for _word, index, count, documents in group:
            rows.append((sources[index], count, documents))
            bits |= 1 << index
        yield word, rows, bits


def settle(
    candidates: Dict[str, Candidate], entries: FrozenSet[str], entry_counts: Dict[str, Tuple[int, ...]]
) -> Tuple[Dict[str, int], Dict[str, str], List[Tuple[str, List[Twin], Dict[str, Optional[int]]]]]:
    """The final scope of every candidate, the held ones with their reason, and the twin groups."""
    zero = tuple(0 for _ in SCOPES)
    parent: Dict[str, str] = {}  # union-find over keys: the two keys of one word name one group

    def find(key: str) -> str:
        root = key
        while parent.setdefault(root, root) != root:
            root = parent[root]
        while parent[key] != root:
            parent[key], key = root, parent[key]
        return root

    def joined(word: str) -> str:
        first, second = ortho.confusion_keys(word)
        a, b = find(first), find(second)
        if a != b:
            parent[max(a, b)] = min(a, b)
        return first

    entry_keys: Set[str] = set()
    keyed: List[Tuple[str, Twin]] = []
    for word in sorted(entries):
        entry_keys.update(ortho.confusion_keys(word))
        keyed.append((joined(word), Twin(word, 0, entry_counts.get(word, zero), True)))
    for word, cand in candidates.items():
        counts = tuple(e[0] for e in cand.evidence)
        keyed.append((joined(word), Twin(word, cand.scope, counts, cand.ground == "affix-grammar")))
    by_key: Dict[str, List[Twin]] = {}
    for key, twin in keyed:
        by_key.setdefault(find(key), []).append(twin)
    del keyed
    twin_scope: Dict[str, Optional[int]] = {}
    groups: List[Tuple[str, List[Twin], Dict[str, Optional[int]]]] = []
    for key in sorted(by_key):
        members = by_key[key]
        if len(members) > 1 and not all(m.fixed for m in members):
            members.sort(key=lambda m: m.word)
            resolved = resolve_twins(members)
            twin_scope.update(resolved)
            groups.append((key, members, resolved))
    del by_key

    # Frequency neighbours: the standing words frequent enough to outweigh a counted candidate.
    widest = len(SCOPES) - 1
    floor = NEIGHBOUR_RATIO * lexicon.ADMIT_MIN_COUNT
    standing: Dict[str, Tuple[int, Tuple[int, ...]]] = {
        word: (0, counts) for word, counts in entry_counts.items() if counts[widest] >= floor
    }
    for word, cand in candidates.items():
        scope = twin_scope.get(word, cand.scope)
        if scope is not None and cand.evidence[widest][0] >= floor:
            standing[word] = (scope, tuple(e[0] for e in cand.evidence))
    index: Dict[str, List[str]] = {}
    for word in sorted(standing):
        for key in _edit_keys(word):
            index.setdefault(key, []).append(word)
    outweighed: Set[str] = set()
    for word, cand in candidates.items():
        scope = twin_scope.get(word, cand.scope)
        if scope is None or cand.ground not in NEIGHBOUR_GROUNDS:
            continue
        own = cand.evidence[scope][0]
        for key in _edit_keys(word):
            for other in index.get(key, ()):
                other_scope, other_counts = standing[other]
                if other_scope <= scope and other_counts[scope] >= NEIGHBOUR_RATIO * own and within_one_edit(word, other):
                    outweighed.add(word)
                    break
            if word in outweighed:
                break
    del index, standing

    final: Dict[str, int] = {}
    held: Dict[str, str] = {}
    for word, cand in candidates.items():  # sorted: a stem comes before its forms
        scope = twin_scope.get(word, cand.scope)
        if scope is None:
            held[word] = "a spelling twin stands and this spelling is not more frequent"
            continue
        if word in outweighed:
            held[word] = f"a word one edit away is {NEIGHBOUR_RATIO} times more frequent"
            continue
        split = morphology.split_nominal(word)
        if split is not None and cand.ground != "affix-grammar":
            stem = split[0]
            if stem in held:
                held[word] = "its stem is held"
                continue
            if stem in final:
                if cand.ground == "joined-ending-on-entry":
                    scope = max(scope, final[stem])
            elif stem not in entries and not entry_keys.isdisjoint(ortho.confusion_keys(stem)):
                held[word] = "its stem is an unadmitted spelling twin of an entry"
                continue
        final[word] = scope
    return final, held, groups


class _GzipLines:
    """A gzip text file with fixed bytes for fixed content (no name, no time stamp)."""

    def __init__(self, path: Path, header: Sequence[str]) -> None:
        self.path = path
        self.rows = 0
        path.parent.mkdir(parents=True, exist_ok=True)
        self._raw = path.open("wb")
        self._gz = gzip.GzipFile(filename="", fileobj=self._raw, mode="wb", compresslevel=9, mtime=0)
        self._text = io.TextIOWrapper(self._gz, encoding="utf-8", newline="\n")
        for line in header:
            self._text.write(line + "\n")

    def write(self, *cols: object) -> None:
        self._text.write("\t".join(str(c) for c in cols) + "\n")
        self.rows += 1

    def close(self) -> None:
        self._text.close()
        self._raw.close()


def grammar_tools(cache_dir: Path, sources_path: Path) -> Tuple[FrozenSet[str], Callable[[str], bool], Callable[[str], str]]:
    """The entries of the base vocabulary and the grammar look-ups, exactly as the build makes them."""
    import build_dictionaries as bd

    pinned = json.loads(sources_path.read_text(encoding="utf-8"))["locales"]["ne_NP"]["files"]
    dic_path, aff_path = cache_dir / pinned["dic"]["filename"], cache_dir / pinned["aff"]["filename"]
    for path, meta in ((dic_path, pinned["dic"]), (aff_path, pinned["aff"])):
        if not path.is_file() or corpus_counts.sha256_file(path) != meta["sha256"]:
            raise SystemExit(f"{path}: pinned Hunspell file missing or changed; run build_dictionaries.py once to fetch it")
    inputs = bd.nepali_build_inputs(dic_path, aff_path, bd.DEFAULT_MAX_NEPALI, (), set())
    grammar, _stats = morphology.load_affix_grammar(
        inputs.dic_lines, inputs.sfx_rules, ortho.lexicon_form, ortho.is_valid_devanagari_word
    )
    base = lexicon.base_vocabulary(grammar, inputs.essentials, inputs.expansion, inputs.kotlin_words, inputs.extra_words)
    rules = lexicon.SpellingRules(grammar, base.generated)
    entries = frozenset(base.sources) | frozenset(base.generator_faults)

    def analyse(word: str) -> bool:
        return any(g.root != word for g in grammar.analyse(word))

    def canonical(word: str) -> str:
        return rules.canonical(word)[0]

    return entries, analyse, canonical


def source_record(source: Source, stats: Dict[str, int]) -> Dict[str, object]:
    record = source.record
    return {
        "id": source.id,
        "title": source.title,
        "class": source.klass,
        "licence": source.licence,
        "licence_url": record.get("licence_url", ""),
        "url": record.get("url", ""),
        "date": record.get("date", ""),
        "kind": source.kind,
        "independence_group": source.group,
        "mined_list": source.mined,
        "origin": source.origin,
        "table_sha256": source.sha256,
        "rows": stats["rows"],
        "uncertain": record.get("uncertain", []),
    }


def run(
    vocab_dir: Optional[Path],
    packs_dir: Path,
    internal_dir: Optional[Path],
    work_dir: Path,
    entries: FrozenSet[str],
    analyse: Callable[[str], bool],
    canonical: Callable[[str], str],
    write_packs: bool = True,
    log: Callable[[str], None] = lambda _m: None,
) -> Dict[str, object]:
    config = load_config(packs_dir)
    sources, skipped = discover_sources(vocab_dir, packs_dir, internal_dir, config)
    names_path = packs_dir / "names" / "names.tsv.gz"
    names = prepare_name_lists.read_names_table(names_path) if names_path.is_file() else {}
    strong = frozenset(w for w, kinds in names.items() if prepare_name_lists.is_strong_name(kinds))
    admission = Admission(entries, analyse, canonical, strong)
    stats = [{"rows": 0, "rows_not_in_normal_form": 0} for _ in sources]
    log(f"{len(sources)} sources read, {len(skipped)} left out")

    # Pass 1: every word once, in sorted order. Kept in memory: the candidates and the counts of the
    # entries, never a type table.
    candidates: Dict[str, Candidate] = {}
    entry_counts: Dict[str, Tuple[int, ...]] = {}
    words_seen = 0
    for word, rows, bits in merged_words(sources, stats):
        words_seen += 1
        if word in entries:
            entry_counts[word] = tuple(evidence_in_scope(rows, classes).count for _s, classes, _p in SCOPES)
        candidate = admission.decide(word, rows, bits)
        if candidate is not None:
            candidates[word] = candidate
    log(f"{words_seen} distinct words, {len(candidates)} pass the grounds")

    # Pass 2: spelling twins, then the lists.
    final, held, twin_groups = settle(candidates, entries, entry_counts)
    header = ["# akshar-admitted-words-v1", "# word\tground\tsource classes that show the word"]
    work_dir.mkdir(parents=True, exist_ok=True)
    targets: Dict[str, _GzipLines] = {}
    for scope, _classes, pack in SCOPES:
        if pack:
            folder = packs_dir / pack if write_packs else work_dir / "packs" / pack
            targets[scope] = _GzipLines(folder / (BASE_LIST if scope == "base" else PACK_LIST), header)
        else:
            targets[scope] = _GzipLines(work_dir / INTERNAL_LIST, header)
    detail = _GzipLines(work_dir / DETAIL_FILE, ["# word\tscope\tground\tclasses\tcount\tdocuments\tgroups\tsources"])
    twins = _GzipLines(work_dir / TWINS_FILE, ["# key\tword\tstatus\tfirst scope\tcounts per scope\tground"])
    by_scope: Dict[str, Dict[str, int]] = {scope: {} for scope, _c, _p in SCOPES}
    mined_only: Dict[str, int] = {}
    held_reasons: Dict[str, int] = {}
    try:
        for word, cand in candidates.items():
            if word in held:
                held_reasons[held[word]] = held_reasons.get(held[word], 0) + 1
                continue
            scope, scope_classes, _pack = SCOPES[final[word]]
            classes = ",".join(c for c in cand.classes if c in scope_classes)
            count, documents, groups = cand.evidence[final[word]]
            targets[scope].write(word, cand.ground, classes)
            detail.write(
                word, scope, cand.ground, classes, count, documents, groups,
                ",".join(source.id for index, source in enumerate(sources) if cand.sources >> index & 1),
            )
            cell = by_scope[scope]
            cell[cand.ground] = cell.get(cand.ground, 0) + 1
            if scope == "base" and not cand.beyond_mined_lists:
                mined_only[cand.ground] = mined_only.get(cand.ground, 0) + 1
        for key, members, resolved in twin_groups:
            for m in members:
                if m.fixed:
                    status = "entry" if m.word in entries else "grammar form"
                elif m.word in held:
                    status = "held"
                else:
                    status = "admitted to " + SCOPES[final[m.word]][0]
                ground = candidates[m.word].ground if m.word in candidates else ""
                twins.write(key, m.word, status, SCOPES[m.scope][0], "/".join(str(c) for c in m.counts), ground)
    finally:
        for target in list(targets.values()) + [detail, twins]:
            target.close()

    thresholds = {
        "min_count": lexicon.ADMIT_MIN_COUNT,
        "min_documents": lexicon.ADMIT_MIN_DOCUMENTS,
        "any_attestation_for_a_grammar_form": lexicon.ADMIT_PARADIGM_MIN_COUNT,
        "open_list_min_groups": OPEN_LIST_MIN_GROUPS,
        "second_group_min_groups": SECOND_GROUP_MIN_GROUPS,
        "neighbour_ratio": NEIGHBOUR_RATIO,
        "max_length": lexicon.ADMIT_MAX_LENGTH,
    }
    used = [source_record(source, stats[index]) for index, source in enumerate(sources)]
    report: Dict[str, object] = {
        "schema": "akshar-admission-report-v1",
        "thresholds": thresholds,
        "distinct_words_seen": words_seen,
        "candidates_passing_the_grounds": len(candidates),
        "admitted": {scope: dict(sorted(cell.items()), total=sum(cell.values())) for scope, cell in by_scope.items()},
        "base_words_shown_by_mined_lists_only": dict(sorted(mined_only.items()), total=sum(mined_only.values())),
        "held_after_the_grounds": dict(sorted(held_reasons.items()), total=sum(held_reasons.values())),
        "spelling_twin_groups": len(twin_groups),
        "not_admitted": dict(sorted(admission.rejected.items())),
        "sources_read": used,
        "sources_left_out": skipped,
    }
    (work_dir / REPORT_FILE).write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    if write_packs:
        for scope, classes, pack in SCOPES:
            if not pack:
                continue
            summary = {
                "schema": "akshar-admission-v1",
                "pack": pack,
                "list": BASE_LIST if scope == "base" else PACK_LIST,
                "classes_read": list(classes),
                "command": "python3 tools/dict-pipeline/vocabulary_admission.py --vocab-dir <data>/vocab/sources --cache-dir <cache> --work-dir <work>/admission",
                "thresholds": thresholds,
                "admitted": report["admitted"][scope],  # type: ignore[index]
                "shown_by_mined_lists_only": report["base_words_shown_by_mined_lists_only"] if scope == "base" else None,
                "sources": [record for record in used if record["class"] in classes],
            }
            (packs_dir / pack / SUMMARY_FILE).write_text(json.dumps(summary, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    return report


def parse_args(argv: Optional[Sequence[str]] = None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    parser.add_argument("--vocab-dir", type=Path, required=True, help="Research vocabulary: one folder per source.")
    parser.add_argument("--packs-dir", type=Path, default=corpus_counts.PACKS_DIR)
    parser.add_argument("--internal-dir", type=Path, default=None, help="Tables of internal corpora (outside the repository).")
    parser.add_argument("--work-dir", type=Path, required=True, help="Folder outside the repository for the internal-only list and the report.")
    parser.add_argument("--cache-dir", type=Path, required=True, help="Cache of build_dictionaries.py with the pinned Hunspell files.")
    parser.add_argument("--sources", type=Path, default=_PIPELINE_DIR / "sources.json")
    parser.add_argument("--dry-run", action="store_true", help="Write every list under --work-dir; leave the pack folders alone.")
    return parser.parse_args(argv)


NAME_GROUND = "name-list"
ADMITTED_HEADER = ["# akshar-admitted-words-v1", "# word\tground\tsource classes that show the word"]


def unsupported_name_words(packs_dir: Path) -> Dict[str, List[str]]:
    """Per pack: the words its list admits on the ground ``name-list`` that are no strong name of
    the names pack as it stands. Empty lists when every such word is still supported."""
    names = prepare_name_lists.read_names_table(packs_dir / "names" / "names.tsv.gz")
    strong = {word for word, kinds in names.items() if prepare_name_lists.is_strong_name(kinds)}
    out: Dict[str, List[str]] = {}
    for _scope, _classes, pack in SCOPES:
        if not pack:
            continue
        path = packs_dir / pack / (BASE_LIST if pack == "base" else PACK_LIST)
        rows = lexicon.read_admitted_words(path)
        out[pack] = sorted(word for word, (ground, _c) in rows.items() if ground == NAME_GROUND and word not in strong)
    return out


def drop_unsupported_name_words(packs_dir: Path) -> Dict[str, List[str]]:
    """Takes the words of :func:`unsupported_name_words` out of the pack lists and their counts.

    For the time after a source of the names pack is withdrawn: a word that only that source made
    a name has no ground left. The rest of a list is not decided again (that is a full run with
    the research vocabulary); rows keep their order and the file its fixed bytes.
    """
    dropped = unsupported_name_words(packs_dir)
    for pack, words in dropped.items():
        if not words:
            continue
        gone = set(words)
        path = packs_dir / pack / (BASE_LIST if pack == "base" else PACK_LIST)
        with gzip.open(path, "rt", encoding="utf-8") as handle:
            rows = [line.rstrip("\n").split("\t") for line in handle if not line.startswith("#")]
        target = _GzipLines(path, ADMITTED_HEADER)
        try:
            for cols in rows:
                if cols[0] not in gone:
                    target.write(*cols)
        finally:
            target.close()
        record_path = packs_dir / pack / SUMMARY_FILE
        record = json.loads(record_path.read_text(encoding="utf-8"))
        record["admitted"][NAME_GROUND] -= len(words)
        record["admitted"]["total"] -= len(words)
        withdrawn = record.setdefault("withdrawn_after_the_run", {})
        withdrawn[NAME_GROUND] = withdrawn.get(NAME_GROUND, 0) + len(words)
        record["withdrawn_note"] = (
            "Words admitted on the ground name-list whose only name evidence was a source since taken out of the "
            "names pack. Removed by vocabulary_admission.py --drop-unsupported-names; the other rows are as the run "
            "wrote them."
        )
        record_path.write_text(json.dumps(record, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    return dropped


def main(argv: Optional[Sequence[str]] = None) -> int:
    arguments = list(sys.argv[1:] if argv is None else argv)
    if "--drop-unsupported-names" in arguments:
        parser = argparse.ArgumentParser(description="Drop name-list words the names pack no longer supports.")
        parser.add_argument("--drop-unsupported-names", action="store_true")
        parser.add_argument("--packs-dir", type=Path, default=corpus_counts.PACKS_DIR)
        chosen = parser.parse_args(arguments)
        for pack, words in drop_unsupported_name_words(chosen.packs_dir).items():
            print(f"[admission] {pack}: {len(words)} name-list words without a name source left")
        return 0
    args = parse_args(argv)
    entries, analyse, canonical = grammar_tools(args.cache_dir, args.sources)
    report = run(
        args.vocab_dir, args.packs_dir, args.internal_dir, args.work_dir, entries, analyse, canonical,
        write_packs=not args.dry_run, log=lambda m: print(f"[admission] {m}", flush=True),
    )
    for scope, cell in report["admitted"].items():  # type: ignore[union-attr]
        print(f"[admission] {scope}: {cell}")
    print(f"[admission] base words shown by mined lists only: {report['base_words_shown_by_mined_lists_only']}")
    print(f"[admission] held: {report['held_after_the_grounds']}")
    print(f"[admission] not admitted: {report['not_admitted']}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
