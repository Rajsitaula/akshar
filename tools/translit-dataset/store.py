#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""The state of a run: one SQLite file, one writer.

Everything that counts towards a decision (records, near-duplicate index, vocabulary, templates,
splits) changes in the same transaction. A run that is killed therefore continues from the last
finished chunk, and nothing is half counted.
"""

from __future__ import annotations

import fcntl
import json
import sqlite3
from pathlib import Path
from typing import Any, Dict, Iterator, List, Optional, Sequence, Tuple

from exclusions import ExclusionIndex
from lexicon import VocabularyTracker
from schema import SentenceRecord, roman_dedup_key, stable_hash64, unicode_dedup_key, utc_now_iso
from validator import char_grams, content_overlap, jaccard, lsh_bands

NEAR_DUPLICATE = 0.70

_SCHEMA = """
CREATE TABLE IF NOT EXISTS meta (key TEXT PRIMARY KEY, value TEXT NOT NULL) WITHOUT ROWID;
CREATE TABLE IF NOT EXISTS records (
    seq INTEGER PRIMARY KEY, id TEXT NOT NULL UNIQUE, group_id TEXT NOT NULL, category TEXT NOT NULL,
    status TEXT NOT NULL, validated INTEGER NOT NULL DEFAULT 0, split TEXT NOT NULL DEFAULT 'unassigned',
    template TEXT NOT NULL, phase TEXT NOT NULL, unicode_text TEXT NOT NULL, json TEXT NOT NULL);
CREATE INDEX IF NOT EXISTS records_group ON records (group_id);
CREATE INDEX IF NOT EXISTS records_todo ON records (validated, seq);
CREATE TABLE IF NOT EXISTS text_keys (key INTEGER NOT NULL, seq INTEGER NOT NULL, PRIMARY KEY (key, seq)) WITHOUT ROWID;
CREATE INDEX IF NOT EXISTS text_keys_seq ON text_keys (seq);
CREATE TABLE IF NOT EXISTS bands (band INTEGER NOT NULL, seq INTEGER NOT NULL, PRIMARY KEY (band, seq)) WITHOUT ROWID;
CREATE INDEX IF NOT EXISTS bands_seq ON bands (seq);
CREATE TABLE IF NOT EXISTS group_splits (
    group_id TEXT PRIMARY KEY, split TEXT NOT NULL CHECK (split IN ('train', 'validation', 'evaluation')), assigned_at TEXT NOT NULL) WITHOUT ROWID;
CREATE TRIGGER IF NOT EXISTS group_splits_fixed BEFORE UPDATE ON group_splits BEGIN SELECT RAISE(ABORT, 'the split of a group is final'); END;
CREATE TRIGGER IF NOT EXISTS group_splits_kept BEFORE DELETE ON group_splits BEGIN SELECT RAISE(ABORT, 'the split of a group is final'); END;
CREATE TABLE IF NOT EXISTS templates (template TEXT PRIMARY KEY, uses INTEGER NOT NULL) WITHOUT ROWID;
CREATE TABLE IF NOT EXISTS vocabulary (word TEXT PRIMARY KEY, uses INTEGER NOT NULL) WITHOUT ROWID;
CREATE TABLE IF NOT EXISTS stats (key TEXT PRIMARY KEY, value REAL NOT NULL) WITHOUT ROWID;
CREATE TABLE IF NOT EXISTS verdicts (id TEXT NOT NULL, model TEXT NOT NULL, json TEXT NOT NULL, PRIMARY KEY (id, model)) WITHOUT ROWID;
CREATE TABLE IF NOT EXISTS failures (id INTEGER PRIMARY KEY, stage TEXT NOT NULL, reason TEXT NOT NULL, payload TEXT NOT NULL, at TEXT NOT NULL,
    UNIQUE (stage, reason, payload));
CREATE TABLE IF NOT EXISTS imports (target TEXT NOT NULL, id TEXT NOT NULL, batch_key TEXT NOT NULL, at TEXT NOT NULL, PRIMARY KEY (target, id)) WITHOUT ROWID;
"""


class StoreBusy(RuntimeError):
    pass


def _signed(value: int) -> int:
    return value - (1 << 64) if value >= 1 << 63 else value


def _text_keys(record: SentenceRecord) -> List[int]:
    romans = [record.roman_text, *(v.roman for v in record.alternative_roman_variants if not v.isIntentionalTypo)]
    targets = [record.unicode_text, *record.alternative_unicode_targets]
    keys = {"r:" + roman_dedup_key(r) for r in romans} | {"u:" + unicode_dedup_key(u) for u in targets}
    return sorted(_signed(stable_hash64(k)) for k in keys)


class Store:
    def __init__(self, workdir: Path, *, write: bool = True):
        self.workdir = workdir
        workdir.mkdir(parents=True, exist_ok=True)
        self._lock = None
        if write:
            self._lock = (workdir / ".lock").open("w")
            try:
                fcntl.flock(self._lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
            except OSError as error:
                self._lock.close()
                raise StoreBusy(f"another process is working in {workdir}") from error
        self.db = sqlite3.connect(workdir / "state.sqlite", isolation_level=None)
        self.db.execute("PRAGMA journal_mode=WAL")
        self.db.execute("PRAGMA synchronous=NORMAL")
        self.db.executescript(_SCHEMA)

    def close(self) -> None:
        self.db.close()
        if self._lock:
            self._lock.close()

    def __enter__(self) -> "Store":
        return self

    def __exit__(self, *_: Any) -> None:
        self.close()

    def transaction(self) -> "_Transaction":
        return _Transaction(self.db)

    # --- small values ---

    def get(self, key: str, default: Any = None) -> Any:
        row = self.db.execute("SELECT value FROM meta WHERE key = ?", (key,)).fetchone()
        return json.loads(row[0]) if row else default

    def put(self, key: str, value: Any) -> None:
        self.db.execute("INSERT OR REPLACE INTO meta VALUES (?, ?)", (key, json.dumps(value, ensure_ascii=False, sort_keys=True)))

    def count(self, **amounts: float) -> None:
        for key, amount in amounts.items():
            if amount:
                self.db.execute("INSERT INTO stats VALUES (?, ?) ON CONFLICT (key) DO UPDATE SET value = value + excluded.value", (key, amount))

    def stats(self) -> Dict[str, float]:
        return {k: int(v) if v == int(v) else round(v, 3) for k, v in self.db.execute("SELECT key, value FROM stats ORDER BY key")}

    def fail(self, stage: str, reason: str, payload: str) -> None:
        self.db.execute("INSERT OR IGNORE INTO failures (stage, reason, payload, at) VALUES (?, ?, ?, ?)", (stage, reason[:500], payload[:2000], utc_now_iso()))

    # --- records ---

    def total(self) -> int:
        return self.db.execute("SELECT COUNT(*) FROM records").fetchone()[0]

    def by(self, column: str) -> Dict[str, int]:
        assert column in ("category", "status", "split", "phase")
        return dict(self.db.execute(f"SELECT {column}, COUNT(*) FROM records GROUP BY 1 ORDER BY 1"))

    def records(self, where: str = "1", args: Sequence[Any] = (), after: int = 0, limit: int = -1) -> Iterator[Tuple[int, SentenceRecord]]:
        """In the order of admission, read in pages so that writes in between are fine."""
        while limit:
            page = 1000 if limit < 0 else min(limit, 1000)
            rows = self.db.execute(
                f"SELECT seq, json, group_id, split FROM records WHERE seq > ? AND ({where}) ORDER BY seq LIMIT ?", (after, *args, page)).fetchall()
            for seq, text, group_id, split in rows:
                record = SentenceRecord.from_dict(json.loads(text))
                # The columns are what grouping and splitting maintain.
                record.sentence_group_id, record.dataset_split = group_id, split
                yield seq, record
            if len(rows) < page:
                return
            after = rows[-1][0]
            limit -= page if limit > 0 else 0

    def save(self, seq: int, record: SentenceRecord) -> None:
        self.db.execute("UPDATE records SET status = ?, validated = 1, json = ? WHERE seq = ?", (record.verification_status, record.to_json(), seq))

    def remove(self, seq: int) -> None:
        for table in ("text_keys", "bands", "records"):
            self.db.execute(f"DELETE FROM {table} WHERE seq = ?", (seq,))

    def tracker(self, max_share_pct: float) -> VocabularyTracker:
        return VocabularyTracker(max_share_pct, counts=dict(self.db.execute("SELECT word, uses FROM vocabulary")), total=self.total())


class _Transaction:
    def __init__(self, db: sqlite3.Connection):
        self.db = db

    def __enter__(self) -> None:
        self.db.execute("BEGIN IMMEDIATE")

    def __exit__(self, kind: Any, *_: Any) -> None:
        self.db.execute("ROLLBACK" if kind else "COMMIT")


class Admission:
    """The one door into the dataset. Every provider's pairs pass the same rules."""

    def __init__(self, store: Store, exclusions: ExclusionIndex, *, max_vocab_share_pct: float, template_cap: int, max_group_size: int, phase: str):
        self.store = store
        self.exclusions = exclusions
        self.tracker = store.tracker(max_vocab_share_pct)
        self.templates = dict(store.db.execute("SELECT template, uses FROM templates"))
        self.template_cap = template_cap
        self.max_group_size = max_group_size
        self.phase = phase

    def offer(self, record: SentenceRecord) -> str:
        """``accepted``, or why not. The caller holds the transaction."""
        reason = self._refusal(record)
        self.store.count(**{f"offered_{record.generation_method}": 1, reason or "accepted": 1})
        return reason or "accepted"

    def _refusal(self, record: SentenceRecord) -> Optional[str]:
        db = self.store.db
        # Held-out text is refused first, and only counted: it must not reach the disk.
        leak = self.exclusions.check(
            [record.roman_text, *(v.roman for v in record.alternative_roman_variants)],
            [record.unicode_text, *record.alternative_unicode_targets, record.corrected_grammar_text or ""],
        )
        if leak:
            return f"blocked_eval_{leak}"
        problems = record.check()
        if problems:
            self.store.fail("schema", "; ".join(problems), record.to_json())
            return "refused_schema"
        if db.execute("SELECT 1 FROM records WHERE id = ?", (record.sentence_id,)).fetchone():
            return "duplicate_exact"
        template = record.provenance.get("template_id") or ""
        if template and self.templates.get(template, 0) >= self.template_cap:
            return "refused_template_cap"
        words = VocabularyTracker.content_words(record.unicode_text)
        if self.tracker.blocking_word(words):
            return "refused_vocabulary_cap"

        # Same Roman or same Devanagari as another record, whichever variant: one group.
        keys = _text_keys(record)
        same = {s for k in keys for (s,) in db.execute("SELECT seq FROM text_keys WHERE key = ? LIMIT 50", (k,))}
        grams = char_grams(record.unicode_text)
        bands = lsh_bands(grams)
        near = {s for b in bands for (s,) in db.execute("SELECT seq FROM bands WHERE band = ? LIMIT 50", (b,))} - same
        groups: Dict[str, None] = {}
        for seq in sorted(same | near):
            group_id, text = db.execute("SELECT group_id, unicode_text FROM records WHERE seq = ?", (seq,)).fetchone()
            if seq in same:
                if unicode_dedup_key(text) == unicode_dedup_key(record.unicode_text) and record.generation_method == "lexicon_guided":
                    return "duplicate_unicode"  # its other spellings are variants of the first one already
                groups[group_id] = None
            elif jaccard(grams, char_grams(text)) >= NEAR_DUPLICATE or content_overlap(text, record.unicode_text) >= 0.99:
                groups[group_id] = None
        if groups:
            fixed = [g for g in groups if db.execute("SELECT 1 FROM group_splits WHERE group_id = ?", (g,)).fetchone()]
            if len(fixed) > 1:
                return "refused_joins_fixed_groups"
            marks = ",".join("?" * len(groups))
            size = db.execute(f"SELECT COUNT(*) FROM records WHERE group_id IN ({marks})", tuple(groups)).fetchone()[0]
            if size >= self.max_group_size:
                return "duplicate_near"
            keep = fixed[0] if fixed else min(groups)
            db.execute(f"UPDATE records SET group_id = ? WHERE group_id IN ({marks})", (keep, *groups))
            record.sentence_group_id = keep
            self.store.count(grouped_near_duplicate=1)

        seq = db.execute(
            "INSERT INTO records (id, group_id, category, status, template, phase, unicode_text, json) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
            (record.sentence_id, record.sentence_group_id, record.category, record.verification_status, template, self.phase, record.unicode_text, record.to_json()),
        ).lastrowid
        db.executemany("INSERT INTO text_keys VALUES (?, ?)", [(k, seq) for k in keys])
        db.executemany("INSERT OR IGNORE INTO bands VALUES (?, ?)", [(b, seq) for b in bands])
        if template:
            self.templates[template] = self.templates.get(template, 0) + 1
            db.execute("INSERT INTO templates VALUES (?, 1) ON CONFLICT (template) DO UPDATE SET uses = uses + 1", (template,))
        self.tracker.add(words)
        db.executemany("INSERT INTO vocabulary VALUES (?, 1) ON CONFLICT (word) DO UPDATE SET uses = uses + 1", [(w,) for w in sorted(words)])
        return None
