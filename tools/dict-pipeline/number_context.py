#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Uses of a word directly after a number, and the weight a word keeps without them.

Nepali counts things with classifiers and units: a word that stands directly after a numeral or a
quantifier. Such a word is frequent in running text, but almost only in that one place, and there
the keyboard already supplies it: the number engine offers its followers as next words, and
Romanized candidates and Devanagari completions lift a follower after a number
(``RomanContextConfig.numberFollowerBoost``, ``numberFollowerBoostFor``).
Counting those uses into the word's weight as well makes it outrank an everyday word of the same
Roman key where no number stands before it. So the weight of a follower is taken from its uses
that are not bound to that context.

The rule, with no word named here:

1. A use of a word directly after a number or a quantifier is a context-bound use. What counts as
   a number is decided by the keyboard engine (``PreviousWordKinds.isNumber``), not by this file:
   the engine's tool counts the bound uses per corpus and this module only reads its tables.
2. Only a word that the engine lists as a follower of numbers (``NepaliNumberEngine.isFollower``)
   is discounted, because only for those does the keyboard give the weight back after a number.
   The engine's tool writes that flag into the same table. Every other word is unchanged, however
   often it follows a number (a postposition written after digits, a noun that is being counted).
3. The bound share of a word is estimated per licence group from the corpora that have word order
   (a table of bound uses), with shrinkage towards the share of all words:
       s(w) = (B(w) + a * p0) / (O(w) + a)
   B: bound uses, O: all uses in those corpora, p0 = sum B / sum O over all words, and a the
   concentration that maximises the beta-binomial likelihood of (O, B) over all words of the
   group (``fit_concentration``); no value is set by hand. A word seen a few times stays near
   p0, that is near no discount.
4. The context-free probability is the probability of ``weighting`` times
       f(w) = min(1, (1 - s(w)) / (1 - p0)),
   so a word that follows numbers no more often than words do on average keeps its weight
   exactly. The factor is applied to the whole estimate of the group, also to the part that comes
   from a count table without word order: the share is a property of the word. A word without
   any use in an ordered corpus has O = 0 and f = 1: unchanged.
5. ``weighting.context_free_weight`` bounds the discount twice. The stored weight never falls
   below the smallest weight that the stored scale shows as attested, and never by more than
   the keyboard gives a follower back after a number (``weighting.covered_min_weight``, from the
   engine's boost): after a number a follower scores at least what it scored with all its uses,
   so the rule cannot make a candidate after a number worse. Tiers do not read the discounted
   value: the tier rules see the full counts and rates as before.

Tables: ``sources/packs/<pack>/number_context/<corpus>.tsv.gz``, one per corpus, in the folder of
the pack the corpus belongs to (contract C5). They are made in two steps, because the engine is
Kotlin and the build is Python:

    java -cp <core jar>:... org.akshar.linguistics.benchmark.AksharBenchmarkCli typing-context \\
        --mode number-context --train <prepared>/<corpus>/train.txt --out <work>/<corpus>.tsv
    python3 tools/dict-pipeline/number_context.py table <work>/<corpus>.tsv <corpus> \\
        --pack-dir tools/dict-pipeline/sources/packs/<pack>

``table`` refuses a raw table whose text is not the text the pack's word counts were made from
(the SHA-256 of ``train.txt`` in the count manifest), maps every token to the lexicon's normal
form as the count tables do, and keeps the words of the corpus's word table. A table holds words
and counts only, no text. An absent table means "no word order known for this corpus".

Python standard library only.
"""

from __future__ import annotations

import argparse
import collections
import gzip
import math
import sys
from pathlib import Path
from typing import Callable, Dict, Iterable, List, NamedTuple, Optional, Sequence, Tuple

_PIPELINE_DIR = Path(__file__).resolve().parent
if str(_PIPELINE_DIR) not in sys.path:
    sys.path.insert(0, str(_PIPELINE_DIR))

import corpus_counts  # noqa: E402

TABLE_DIR = "number_context"
SCHEMA = "akshar-number-context-v1"
RAW_SCHEMA = "akshar-number-context-raw-v1"
# Search range of the concentration, as wide as the one of ``weighting.fit_shape``.
CONCENTRATION_MIN = 0.01
CONCENTRATION_MAX = 100000.0


class Table(NamedTuple):
    """The bound uses of one corpus."""

    corpus: str
    train_sha256: str
    after_number: int                      # bound uses of all countable words of the text
    rows: Dict[str, Tuple[int, bool]]      # word -> (bound uses, the engine lists it as a follower)


def table_path(tables_dir: Path, corpus_id: str) -> Path:
    return tables_dir / TABLE_DIR / f"{corpus_id}.tsv.gz"


def read_raw(path: Path) -> Tuple[Dict[str, str], List[Tuple[str, int, bool]]]:
    """Header fields and rows (token, bound uses, follower) of the engine tool's output."""
    header: Dict[str, str] = {}
    rows: List[Tuple[str, int, bool]] = []
    with path.open("r", encoding="utf-8") as f:
        first = f.readline().strip()
        if first != "# " + RAW_SCHEMA:
            raise ValueError(f"{path}: not a {RAW_SCHEMA} table")
        for line in f:
            if line.startswith("#"):
                key, _, value = line[1:].strip().partition("=")
                if value:
                    header[key] = value
                continue
            cols = line.rstrip("\n").split("\t")
            if len(cols) == 3 and cols[1].isdigit():
                rows.append((cols[0], int(cols[1]), cols[2] == "1"))
    return header, rows


def make_table(
    corpus_id: str,
    raw_header: Dict[str, str],
    raw_rows: Iterable[Tuple[str, int, bool]],
    unigrams: Dict[str, Tuple[int, int]],
    expected_train_sha256: str,
    normalizer: Optional[Callable[[str], str]] = None,
) -> Table:
    """The table of a corpus from the engine tool's rows.

    Tokens are mapped to the lexicon's normal form and merged, exactly as the word table of the
    corpus was made. A word that the word table does not hold (below its minimum count) is left
    out; its bound uses still count in the total. Bound uses can never exceed the uses."""
    if raw_header.get("train_sha256", "") != expected_train_sha256:
        raise ValueError(
            f"{corpus_id}: the raw table was counted on another text "
            f"({raw_header.get('train_sha256', '')[:12]} against {expected_train_sha256[:12]} in the count manifest)"
        )
    normalize = normalizer or corpus_counts.TokenNormalizer()
    bound: Dict[str, int] = collections.Counter()
    follower: Dict[str, bool] = {}
    total = 0
    for token, count, is_follower in raw_rows:
        word = normalize(token)
        if not word:
            continue
        total += count
        bound[word] += count
        follower[word] = follower.get(word, False) or is_follower
    rows: Dict[str, Tuple[int, bool]] = {}
    for word in sorted(bound):
        uses = unigrams.get(word, (0, 0))[0]
        if uses <= 0:
            continue
        if bound[word] > uses:
            raise ValueError(f"{corpus_id}: {bound[word]} bound uses of a word with {uses} uses")
        rows[word] = (bound[word], follower[word])
    return Table(corpus_id, expected_train_sha256, total, rows)


def write_table(path: Path, table: Table) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    lines = [
        "# " + SCHEMA,
        f"# corpus={table.corpus}",
        f"# train_sha256={table.train_sha256}",
        f"# after_number={table.after_number}",
        "# word\tuses directly after a number or a quantifier\tfollower (1: the number engine lists the word)",
    ]
    lines.extend(f"{word}\t{count}\t{1 if is_follower else 0}" for word, (count, is_follower) in sorted(table.rows.items()))
    with path.open("wb") as raw:
        with gzip.GzipFile(filename="", mode="wb", fileobj=raw, compresslevel=9, mtime=0) as gz:
            gz.write(("\n".join(lines) + "\n").encode("utf-8"))


def read_table(path: Path) -> Optional[Table]:
    """The table at ``path``, or None when there is none (no word order known for that corpus)."""
    if not path.is_file():
        return None
    header: Dict[str, str] = {}
    rows: Dict[str, Tuple[int, bool]] = {}
    with gzip.open(path, "rt", encoding="utf-8") as f:
        first = f.readline().strip()
        if first != "# " + SCHEMA:
            raise ValueError(f"{path}: not a {SCHEMA} table")
        for line in f:
            if line.startswith("#"):
                key, _, value = line[1:].strip().partition("=")
                if value and "\t" not in key:
                    header[key] = value
                continue
            cols = line.rstrip("\n").split("\t")
            if len(cols) == 3 and cols[1].isdigit():
                rows[cols[0]] = (int(cols[1]), cols[2] == "1")
    return Table(header.get("corpus", ""), header.get("train_sha256", ""), int(header.get("after_number", "0")), rows)


def fit_concentration(cells: Dict[Tuple[int, int], int], p0: float) -> Optional[float]:
    """Maximum-likelihood concentration of a beta-binomial spread of bound shares around ``p0``.

    ``cells``: (uses, bound uses) -> number of words. For a word with n uses the bound uses are
    taken as beta-binomial with mean share p0 and concentration a (alpha = a * p0, beta =
    a * (1 - p0)). The log likelihood is maximised by golden-section search on ln a. A small a
    says that words differ much in their share (the data decide quickly), a large a that they are
    alike (a word needs many uses to move away from p0). None when there is nothing to fit."""
    if not cells or not 0.0 < p0 < 1.0:
        return None

    def score(log_a: float) -> float:
        a = math.exp(log_a)
        alpha, beta = a * p0, a * (1.0 - p0)
        base = math.lgamma(a) - math.lgamma(alpha) - math.lgamma(beta)
        total = 0.0
        for (uses, bound), words in cells.items():
            total += words * (
                base + math.lgamma(bound + alpha) + math.lgamma(uses - bound + beta) - math.lgamma(uses + a)
            )
        return total

    lo, hi = math.log(CONCENTRATION_MIN), math.log(CONCENTRATION_MAX)
    ratio = (math.sqrt(5.0) - 1.0) / 2.0
    c = hi - ratio * (hi - lo)
    d = lo + ratio * (hi - lo)
    fc, fd = score(c), score(d)
    for _ in range(60):
        if fc < fd:
            lo, c, fc = c, d, fd
            d = lo + ratio * (hi - lo)
            fd = score(d)
        else:
            hi, d, fd = d, c, fc
            c = hi - ratio * (hi - lo)
            fc = score(c)
    return round(math.exp((lo + hi) / 2.0), 4)


class GroupContext:
    """The bound shares of one licence group: the corpora of the group that have a table.

    ``corpora``: (corpus id, word -> uses in that corpus, table). The uses come from the word
    table of the same corpus, so shares are ratios of counts of one text."""

    def __init__(self, corpora: Sequence[Tuple[str, Dict[str, Tuple[int, int]], Table]]) -> None:
        self.corpus_ids = tuple(c[0] for c in corpora)
        self._uses = [c[1] for c in corpora]
        self._tables = [c[2] for c in corpora]
        self.followers = frozenset(w for t in self._tables for w, (_n, is_follower) in t.rows.items() if is_follower)
        self.bound_total = sum(sum(n for n, _f in t.rows.values()) for t in self._tables)
        self.uses_total = sum(sum(n for n, _d in u.values()) for u in self._uses)
        self.base_share = self.bound_total / self.uses_total if self.uses_total else 0.0
        cells: Dict[Tuple[int, int], int] = collections.Counter()
        words = set()
        for uses in self._uses:
            words.update(uses)
        for word in words:
            cells[(self.uses([word]), self.bound([word]))] += 1
        self.words = len(words)
        self.concentration = fit_concentration(cells, self.base_share)

    def uses(self, spellings: Sequence[str]) -> int:
        return sum(u.get(s, (0, 0))[0] for u in self._uses for s in spellings)

    def bound(self, spellings: Sequence[str]) -> int:
        return sum(t.rows.get(s, (0, False))[0] for t in self._tables for s in spellings)

    def is_follower(self, spellings: Sequence[str]) -> bool:
        return any(s in self.followers for s in spellings)

    def share(self, spellings: Sequence[str]) -> float:
        """The shrunk bound share of a word (step 3). The share of all words when nothing is known."""
        a = self.concentration
        if a is None:
            return self.base_share
        return (self.bound(spellings) + a * self.base_share) / (self.uses(spellings) + a)

    def factor(self, spellings: Sequence[str]) -> float:
        """The factor of step 4: 1.0 for a word that is no follower or has no use in an ordered corpus."""
        if self.concentration is None or not self.is_follower(spellings) or self.uses(spellings) <= 0:
            return 1.0
        return min(1.0, (1.0 - self.share(spellings)) / (1.0 - self.base_share))

    def describe(self) -> Dict[str, object]:
        return {
            "rule": "weight of a number follower from its uses that do not stand directly after a number (number_context.py)",
            "ordered_corpora": list(self.corpus_ids),
            "word_tokens_with_order": self.uses_total,
            "bound_uses": self.bound_total,
            "base_share": round(self.base_share, 6),
            "concentration": self.concentration,
            "words_in_fit": self.words,
            "follower_words_with_bound_uses": len(self.followers),
        }


def load_group_context(tables_dir: Path, corpora: Sequence[Tuple[str, Dict[str, Tuple[int, int]]]]) -> Optional[GroupContext]:
    """The context of a group from the tables that exist beside its word tables; None without any."""
    found: List[Tuple[str, Dict[str, Tuple[int, int]], Table]] = []
    for corpus_id, uses in corpora:
        table = read_table(table_path(tables_dir, corpus_id))
        if table is not None:
            found.append((corpus_id, uses, table))
    return GroupContext(found) if found else None


def main(argv: Optional[Sequence[str]] = None) -> int:
    p = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    sub = p.add_subparsers(dest="command", required=True)
    t = sub.add_parser("table", help="Write the table of one corpus from the engine tool's raw output.")
    t.add_argument("raw", type=Path)
    t.add_argument("corpus")
    t.add_argument("--pack-dir", type=Path, required=True, help="Folder of the pack with manifest.json and unigrams/.")
    t.add_argument("--out", type=Path, default=None, help="Default: <pack-dir>/number_context/<corpus>.tsv.gz")
    args = p.parse_args(argv)
    manifest = corpus_counts.load_manifest(args.pack_dir / corpus_counts.MANIFEST_FILE)["corpora"]
    entry = manifest[args.corpus]  # type: ignore[index]
    unigrams = corpus_counts.read_unigram_table(args.pack_dir / str(entry["unigram_table"]["file"]))  # type: ignore[index]
    header, rows = read_raw(args.raw)
    table = make_table(args.corpus, header, rows, unigrams, str(entry["train_sha256"]))  # type: ignore[index]
    out = args.out or table_path(args.pack_dir, args.corpus)
    write_table(out, table)
    kept = sum(n for n, _f in table.rows.values())
    print(
        f"[number-context] {args.corpus}: {table.after_number:,} bound uses, {kept:,} of them in {len(table.rows):,} rows, "
        f"{sum(1 for _n, f in table.rows.values() if f):,} follower words -> {out}",
        file=sys.stderr,
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
