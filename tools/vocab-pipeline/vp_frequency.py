#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Stage 10: frequency.

The weight is the one of contract C2 and is computed by the project's own weight model
(``tools/dict-pipeline/weighting.py``): a Lidstone-smoothed relative frequency per corpus part
with the constant fitted by leave-one-out likelihood, pooled by tokens, spread over the register
parts by Rosengren's adjusted frequency after gamma-Poisson shrinkage, and put on a log scale
from 1 to 1000. Here a part is one register of ``vp_common.DETAIL_REGISTERS``, pooled over the
running-text sources of that register, because this stage streams and cannot hold one table per
source. Talk pages and scripted tutorial subtitles are registers of their own, so they do not
speak for conversation.

How a register is weighted. In the pooled rate every register counts by its tokens, so news and
web text decide it. In the register-balanced rate every register that has text has the same say
(one share in R, whatever its size), after the shrinkage has pulled the count of a small register
towards the pool: a register of a hundred thousand tokens cannot move a word far on a handful of
occurrences. Both rates are written, in occurrences per million words. The tier rule of the
dictionary build reads the larger of the two (``weighting.WeightModel.common_rate``): a word is in
common use when it is frequent in the pool or frequent once every register has the same say.
Nothing else is derived from a comparison of registers.

Two sets of figures are written. The ``cleared`` ones use ``production`` and ``pack`` sources
only; the ``all`` ones also use ``internal`` corpora and are experimental figures until the owner
rules on shipping statistics derived from them. A weight or a rate says how common a word is. It
says nothing about whether the word is valid or correctly spelled.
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

PARTS = vc.DETAIL_REGISTERS
NREG = len(PARTS)
ATTEST_COUNTS = (21, 22)   # attest.tsv: detail_counts_all, detail_counts_cleared
SAMPLE_MODULUS = 64        # one word in 64 with enough occurrences is kept to fit the shape
TOP_WORDS = 500

COLUMNS = ("word", "w_all", "w_cleared", "pm_pooled_all", "pm_balanced_all", "pm_pooled_cleared",
           "pm_balanced_cleared", "freq_confidence", "freq_rse")


def per_million(rate: float) -> str:
    """A rate as occurrences per million words, with six significant digits. Every later stage
    reads this text, so a decision made on it is the same wherever it is made."""
    return f"{rate * 1e6:.6g}"


class PartModel:
    """The project's weight model over register parts, fed with counts instead of tables."""

    def __init__(self, tokens: Sequence[int], count_of_counts: Sequence[Dict[int, int]],
                 sample: Dict[str, Tuple[int, ...]]) -> None:
        self.corpora: List[Optional[weighting.Corpus]] = []
        self.constants: Dict[str, Dict[str, float]] = {}
        live: List[weighting.Corpus] = []
        for i, name in enumerate(PARTS):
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
        self._memo: Dict[Tuple[int, ...], Tuple[int, float, float]] = {}

    def figures(self, counts: Tuple[int, ...]) -> Tuple[int, float, float]:
        """(weight 1..1000, pooled rate, register-balanced rate) of a word with these counts per part.

        The two rates are steps 2 and 4 of ``weighting``; the larger of them is what
        ``weighting.WeightModel.common_rate`` returns. A word that no part shows has no rate.
        """
        if self.model is None or not any(counts):
            return 1, 0.0, 0.0
        small = sum(counts) <= 4
        if small and counts in self._memo:
            return self._memo[counts]
        usable = [(c, counts[i]) for i, c in enumerate(self.corpora) if c is not None]
        tokens = sum(c.word_tokens for c, _ in usable)
        pooled = sum(c.word_tokens * c.smoothed(n) for c, n in usable) / tokens
        balanced = self.model._spread(pooled, usable)
        value = (self.model.weight_of(balanced), pooled, balanced)
        if small:
            self._memo[counts] = value
        return value

    def weight(self, counts: Tuple[int, ...]) -> int:
        """The 1..1000 weight of a word with these per-register counts."""
        return self.figures(counts)[0]

    def describe(self) -> Dict[str, object]:
        if self.model is None:
            return {"parts": {}}
        d = self.model.describe()
        return {"parts": self.constants, "shape": d["shape"], "top_word": d["top_word"],
                "zero_evidence_probability": d["zero_evidence_probability"], "top_probability": d["top_probability"],
                "parts_with_text": len(self.constants),
                "share_of_a_part_in_the_balanced_rate": round(1.0 / len(self.constants), 6)}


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
        for cfg, col in enumerate(ATTEST_COUNTS):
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
            w_all, pooled_all, balanced_all = models[0].figures(_ints(r[ATTEST_COUNTS[0]]))
            w_cleared, pooled_cleared, balanced_cleared = models[1].figures(_ints(r[ATTEST_COUNTS[1]]))
            band, rse = confidence(int(r[5]), int(r[9]))
            bands[band] = bands.get(band, 0) + 1
            hist_all[min(10, w_all // 100)] += 1
            hist_cleared[min(10, w_cleared // 100)] += 1
            out.row((r[0], w_all, w_cleared, per_million(pooled_all), per_million(balanced_all),
                     per_million(pooled_cleared), per_million(balanced_cleared), band, rse))
    labels = [f"{i * 100}-{i * 100 + 99}" for i in range(10)] + ["1000"]
    stats: Dict[str, object] = {
        "model_all": models[0].describe(), "model_cleared": models[1].describe(),
        "words_by_frequency_confidence": dict(sorted(bands.items())),
        "words_by_w_all": dict(zip(labels, hist_all)), "words_by_w_cleared": dict(zip(labels, hist_cleared)),
        "method": "tools/dict-pipeline/weighting.py over register parts; see the module text",
        "parts": list(PARTS),
        "rates": "pm_pooled_*: every part counts by its tokens; pm_balanced_*: every part with text has the same "
                 "share after shrinkage towards the pool; occurrences per million words",
    }
    run.write_stats("frequency", stats)
    return stats
