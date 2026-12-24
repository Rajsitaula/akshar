#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Stage 10: frequency.

The weight is the one of contract C2 and is computed by the project's own weight model
(``tools/dict-pipeline/weighting.py``): a Lidstone-smoothed relative frequency per corpus part
with the constant fitted by leave-one-out likelihood, pooled by tokens, spread over the register
parts by Rosengren's adjusted frequency after gamma-Poisson shrinkage, and put on a log scale
from 1 to 1000. Here a part is one register, pooled over the running-text sources of that
register, because this stage streams and cannot hold one table per source.

Two weights are written. ``w_cleared`` uses ``production`` and ``pack`` sources only; ``w_all``
also uses ``internal`` corpora and is an experimental figure until the owner rules on shipping
statistics derived from them. A weight says how common a word is. It says nothing about whether
the word is valid or correctly spelled.
"""

from __future__ import annotations

import heapq
import math
import sys
from pathlib import Path
from typing import Dict, List, Optional, Sequence, Tuple

import vp_common as vc

_DICT_PIPELINE = Path(__file__).resolve().parents[1] / "dict-pipeline"
if str(_DICT_PIPELINE) not in sys.path:
    sys.path.insert(0, str(_DICT_PIPELINE))

import corpus_counts  # noqa: E402
import weighting  # noqa: E402

NREG = len(vc.REGISTERS)
CONVERSATIONAL = vc.REGISTERS.index("conversational")
NEWS_WEB = (vc.REGISTERS.index("news"), vc.REGISTERS.index("web"))
SAMPLE_MODULUS = 64        # one word in 64 with enough occurrences is kept to fit the shape
TOP_WORDS = 500

COLUMNS = ("word", "w_all", "w_cleared", "everyday", "freq_confidence", "freq_rse")


class PartModel:
    """The project's weight model over register parts, fed with counts instead of tables."""

    def __init__(self, tokens: Sequence[int], count_of_counts: Sequence[Dict[int, int]],
                 sample: Dict[str, Tuple[int, ...]]) -> None:
        self.corpora: List[Optional[weighting.Corpus]] = []
        self.constants: Dict[str, Dict[str, float]] = {}
        live: List[weighting.Corpus] = []
        for i, name in enumerate(vc.REGISTERS):
            coc = count_of_counts[i]
            if tokens[i] <= 0 or not coc:
                self.corpora.append(None)
                continue
            types = sum(coc.values())
            vocabulary = types + corpus_counts.chao1_unseen_types(coc.get(1, 0), coc.get(2, 0))
            k = corpus_counts.fit_lidstone(coc, vocabulary)
            counts = {w: (c[i], 0) for w, c in sample.items() if c[i]}
            corpus = weighting.Corpus(name, name, counts, tokens[i], k, vocabulary)
            self.corpora.append(corpus)
            live.append(corpus)
            self.constants[name] = {"tokens": tokens[i], "types": types, "estimated_vocabulary": round(vocabulary, 1),
                                    "lidstone": k}
        self.model = weighting.WeightModel(weighting.Evidence(live)) if live else None
        self._memo: Dict[Tuple[int, ...], int] = {}

    def weight(self, counts: Tuple[int, ...]) -> int:
        """The 1..1000 weight of a word with these per-register counts."""
        if self.model is None or not any(counts):
            return 1
        small = sum(counts) <= 4
        if small and counts in self._memo:
            return self._memo[counts]
        usable = [(c, counts[i]) for i, c in enumerate(self.corpora) if c is not None]
        tokens = sum(c.word_tokens for c, _ in usable)
        pooled = sum(c.word_tokens * c.smoothed(n) for c, n in usable) / tokens
        value = self.model.weight_of(self.model._spread(pooled, usable))
        if small:
            self._memo[counts] = value
        return value

    def describe(self) -> Dict[str, object]:
        if self.model is None:
            return {"parts": {}}
        d = self.model.describe()
        return {"parts": self.constants, "shape": d["shape"], "top_word": d["top_word"],
                "zero_evidence_probability": d["zero_evidence_probability"], "top_probability": d["top_probability"]}

    def everyday(self, counts: Tuple[int, ...]) -> Optional[float]:
        """log2 of the conversational rate over the news and web rate; None without any of the three."""
        conv = self.corpora[CONVERSATIONAL]
        others = [(self.corpora[i], counts[i]) for i in NEWS_WEB if self.corpora[i] is not None]
        if conv is None or not others or not (counts[CONVERSATIONAL] or any(n for _, n in others)):
            return None
        tokens = sum(c.word_tokens for c, _ in others)
        rate = sum(c.word_tokens * c.smoothed(n) for c, n in others) / tokens
        return math.log2(conv.smoothed(counts[CONVERSATIONAL]) / rate)


def confidence(count: int, text_groups: int) -> Tuple[str, float]:
    """How well the frequency is known: a band and the relative standard error of the count."""
    if count <= 0:
        return "none", 1.0
    rse = round(1.0 / math.sqrt(count), 4)
    if count >= 100 and text_groups >= 2:
        return "high", rse
    if count >= 5:
        return "medium", rse
    return "low", rse


def _ints(text: str) -> Tuple[int, ...]:
    return tuple(int(x) for x in text.split(","))


def run_stage(run: vc.Run) -> Dict[str, object]:
    attest = run.work / "attest.tsv"
    tokens = [[0] * NREG, [0] * NREG]
    coc: List[List[Dict[int, int]]] = [[{} for _ in range(NREG)], [{} for _ in range(NREG)]]
    sample: List[Dict[str, Tuple[int, ...]]] = [{}, {}]
    top: List[List[Tuple[int, str, Tuple[int, ...]]]] = [[], []]
    for r in vc.rows(attest):
        for cfg, col in ((0, 19), (1, 20)):
            if r[col].strip("0,") == "":
                continue
            counts = _ints(r[col])
            total = 0
            for i, n in enumerate(counts):
                if n:
                    tokens[cfg][i] += n
                    coc[cfg][i][n] = coc[cfg][i].get(n, 0) + 1
                    total += n
            if total >= weighting.SHAPE_FIT_MIN_COUNT and vc.stable_hash(r[0], "freq") % SAMPLE_MODULUS == 0:
                sample[cfg][r[0]] = counts
            if len(top[cfg]) < TOP_WORDS:
                heapq.heappush(top[cfg], (total, r[0], counts))
            elif total > top[cfg][0][0]:
                heapq.heapreplace(top[cfg], (total, r[0], counts))
    for cfg in (0, 1):
        for _, word, counts in top[cfg]:
            sample[cfg][word] = counts
    models = [PartModel(tokens[cfg], coc[cfg], sample[cfg]) for cfg in (0, 1)]
    del coc, sample, top

    bands: Dict[str, int] = {}
    hist_all = [0] * 11
    hist_cleared = [0] * 11
    with vc.Writer(run.work / "freq.tsv") as out:
        for r in vc.rows(attest):
            all_counts = _ints(r[19])
            cleared_counts = _ints(r[20])
            w_all = models[0].weight(all_counts)
            w_cleared = models[1].weight(cleared_counts)
            ev = models[0].everyday(all_counts)
            band, rse = confidence(int(r[5]), int(r[9]))
            bands[band] = bands.get(band, 0) + 1
            hist_all[min(10, w_all // 100)] += 1
            hist_cleared[min(10, w_cleared // 100)] += 1
            out.row((r[0], w_all, w_cleared, "-" if ev is None else f"{ev:.2f}", band, rse))
    labels = [f"{i * 100}-{i * 100 + 99}" for i in range(10)] + ["1000"]
    stats: Dict[str, object] = {
        "model_all": models[0].describe(), "model_cleared": models[1].describe(),
        "words_by_frequency_confidence": dict(sorted(bands.items())),
        "words_by_w_all": dict(zip(labels, hist_all)), "words_by_w_cleared": dict(zip(labels, hist_cleared)),
        "method": "tools/dict-pipeline/weighting.py over register parts; see the module text",
    }
    run.write_stats("frequency", stats)
    return stats
