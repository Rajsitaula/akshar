#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Lexicon weights from corpus counts (contract C2): one scale, one function, no hand values.

Model, in the order it is computed for a word w:

1. Per corpus c, a smoothed relative frequency
       p_c(w) = (count_c(w) + k_c) / (N_c + k_c * V_c)
   with N_c the word tokens, V_c the seen word types plus Chao's estimate of the unseen ones, and
   k_c the additive constant that maximises the leave-one-out likelihood of that corpus
   (``corpus_counts.fit_lidstone``). All three are in the manifest of the count tables.
2. The pooled estimate over the corpora that can say something about w
       p(w) = sum_c N_c p_c(w) / sum_c N_c.
   A corpus that cannot observe w (an older table cut down to a word list) is left out. A word
   that no corpus shows gets the pooled value of count zero over all corpora; if it belongs to an
   attested paradigm it may start higher, from the stem-times-ending estimate of
   ``MorphologyPrior``, capped at one occurrence in the largest corpus.
3. Per register part r (corpora grouped by register), the posterior mean of a gamma-Poisson model:
       p_r(w) = (count_r(w) + a) / (N_r + a / p(w)).
   A part that shows w about as often as the pool expects keeps its own rate; a small part cannot
   move a word far on one or two occurrences. The shape a is fitted by maximum likelihood of the
   negative-binomial distribution of the part counts around the pool (``fit_shape``).
4. Rosengren's adjusted frequency over the parts with equal shares, which rewards dispersion:
       U(w) = ( (1/R) * sum_r sqrt(p_r(w)) ) ** 2.
   A word spread evenly keeps U = p; a word that lives in one register of R falls towards p / R**2.
5. The stored weight, a log scale between the value of a word without any evidence and the value
   of the most frequent word of the corpora:
       weight(w) = 1 + round( 999 * (ln U(w) - ln U_0) / (ln U_max - ln U_0) ),  in 1..1000.

6. A word that the keyboard supplies after a number (a classifier, a unit) is weighed by its
   uses that do not stand directly after a number: U(w) is multiplied by a factor of at most 1
   from ``number_context`` before step 5, where the group has corpora with word order. The
   stored weight then never falls below the weight of an attested word, and never by more than
   the keyboard gives the word back after a number (``covered_min_weight``), so after a number
   the word scores at least what it scored with all its uses. Tiers do not read the discounted
   value.

Nothing here depends on which words a lexicon holds, so two builds give a shared word the same
weight (the paradigm estimate of step 2 is the one exception and only moves unattested forms).

Python standard library only.
"""

from __future__ import annotations

import functools
import gzip
import math
from pathlib import Path
from typing import Callable, Dict, Iterable, List, Optional, Sequence, Tuple

import corpus_counts
import orthography_repairs as ortho

MAX_WEIGHT = 1000
# Step 6, the keyboard's side, mirrored from the Kotlin engine: what a Romanized candidate that
# the number engine lists as a follower gains after a number, and how a stored weight enters a
# candidate's score. ``test_lexicon_build.NumberContextTest`` reads the Kotlin sources and fails
# when one of these differs from them.
RUNTIME_FOLLOWER_BOOST = 0.1           # RomanContextConfig.DEFAULT_NUMBER_FOLLOWER_BOOST
RUNTIME_FREQUENCY_SCORE_WEIGHT = 1.2   # RomanizedNepaliTransliterator: 1.2 * frequencyNorm(frequency)
RUNTIME_STORED_MAX = 255               # AksharDictionaryLoader.AKSHAR_DICT_V1_SCALE_MAX
# Words used to fit the shape: those with at least this many occurrences over the corpora, so that
# the pooled rate is known well and the count threshold of a table does not hide part of it.
SHAPE_FIT_MIN_COUNT = 50
SHAPE_FIT_MAX_WORDS = 20000
# Words used to estimate the size of a corpus that is only known as a filtered table.
LEGACY_SIZE_WORDS = 100
LEGACY_SIZE_MIN_REFERENCE = 20


class Corpus:
    """One count table with the constants of step 1."""

    def __init__(
        self,
        corpus_id: str,
        part: str,
        counts: Dict[str, Tuple[int, int]],
        word_tokens: float,
        lidstone: float,
        vocabulary: float,
        min_count: int = 1,
        independence_group: str = "",
        doc_kind: str = "sentence",
        documents: int = 0,
        observable: Optional[Callable[[str], bool]] = None,
    ) -> None:
        self.id = corpus_id
        self.part = part
        self.counts = counts
        self.word_tokens = float(word_tokens)
        self.lidstone = float(lidstone)
        self.vocabulary = float(vocabulary)
        self.min_count = min_count
        self.independence_group = independence_group or corpus_id
        self.doc_kind = doc_kind
        self.documents = documents
        self._observable = observable
        self._denominator = self.word_tokens + self.lidstone * self.vocabulary

    def count(self, word: str) -> int:
        row = self.counts.get(word)
        return row[0] if row else 0

    def documents_with(self, word: str) -> int:
        row = self.counts.get(word)
        return row[1] if row else 0

    def can_observe(self, word: str) -> bool:
        return True if self._observable is None else (word in self.counts or self._observable(word))

    def smoothed(self, count: float) -> float:
        return (count + self.lidstone) / self._denominator


def load_corpus(corpus_id: str, entry: Dict[str, object], tables_dir: Path) -> Corpus:
    """A corpus of the manifest written by ``corpus_counts``."""
    table = corpus_counts.read_unigram_table(tables_dir / str(entry["unigram_table"]["file"]))  # type: ignore[index]
    return Corpus(
        corpus_id,
        str(entry["part"]),
        table,
        float(entry["word_tokens"]),  # type: ignore[arg-type]
        float(entry["lidstone"]),  # type: ignore[arg-type]
        float(entry["estimated_vocabulary"]),  # type: ignore[arg-type]
        int(entry["unigram_min_count"]),  # type: ignore[arg-type]
        str(entry.get("independence_group", corpus_id)),
        str(entry.get("doc_kind", "sentence")),
        int(entry.get("documents", 0)),  # type: ignore[arg-type]
    )


def read_legacy_counts(path: Path) -> Dict[str, Tuple[int, int]]:
    """An older ``word<TAB>count`` table (plain or gzip); document counts are unknown (0)."""
    opener = gzip.open if path.suffix == ".gz" else open
    table: Dict[str, Tuple[int, int]] = {}
    with opener(path, "rt", encoding="utf-8") as f:  # type: ignore[operator]
        for line in f:
            if line.startswith("#"):
                continue
            cols = line.rstrip("\n").split("\t")
            if len(cols) < 2 or not cols[1].strip().isdigit():
                continue
            word = ortho.lexicon_form(cols[0])
            if word:
                table[word] = (table.get(word, (0, 0))[0] + int(cols[1]), 0)
    return table


def estimate_legacy_size(legacy: Dict[str, Tuple[int, int]], reference: Corpus) -> Tuple[float, int]:
    """Word tokens of a corpus known only through a filtered table.

    The LEGACY_SIZE_WORDS most frequent words of the table that the reference corpus has at least
    LEGACY_SIZE_MIN_REFERENCE times are taken; the size is their summed count divided by their
    summed relative frequency in the reference. Returns the size and the number of words used.
    """
    ranked = sorted(legacy.items(), key=lambda item: (-item[1][0], item[0]))
    total = 0
    share = 0.0
    used = 0
    for word, (count, _docs) in ranked:
        ref = reference.count(word)
        if ref < LEGACY_SIZE_MIN_REFERENCE:
            continue
        total += count
        share += ref / reference.word_tokens
        used += 1
        if used >= LEGACY_SIZE_WORDS:
            break
    if share <= 0.0:
        return float(sum(c for c, _ in legacy.values())), 0
    return total / share, used


class Evidence:
    """The corpora of one build, grouped in parts."""

    def __init__(self, corpora: Sequence[Corpus]) -> None:
        self.corpora = list(corpora)
        self.parts: List[str] = sorted({c.part for c in self.corpora})
        self.by_part: Dict[str, List[Corpus]] = {p: [c for c in self.corpora if c.part == p] for p in self.parts}
        self.aliases: Dict[str, List[str]] = {}

    def set_aliases(self, alias_to_preferred: Dict[str, str]) -> None:
        """A confirmed misspelling gives its counts to the correct form."""
        merged: Dict[str, List[str]] = {}
        for source, preferred in alias_to_preferred.items():
            merged.setdefault(preferred, []).append(source)
        self.aliases = {k: sorted(v) for k, v in merged.items()}

    def spellings(self, word: str) -> List[str]:
        return [word] + self.aliases.get(word, [])

    def count_in(self, corpus: Corpus, word: str) -> int:
        return sum(corpus.count(s) for s in self.spellings(word))

    def total(self, word: str) -> int:
        return sum(self.count_in(c, word) for c in self.corpora)

    def exact_total(self, word: str) -> int:
        """Occurrences of this exact spelling, without its aliases."""
        return sum(c.count(word) for c in self.corpora)

    def per_corpus(self, word: str) -> Dict[str, int]:
        return {c.id: self.count_in(c, word) for c in self.corpora if self.count_in(c, word)}

    def groups_with(self, word: str) -> List[str]:
        """Independence groups in which the word occurs."""
        return sorted({c.independence_group for c in self.corpora if self.count_in(c, word) > 0})

    def all_words(self) -> Iterable[str]:
        seen = set()
        for corpus in self.corpora:
            for word in corpus.counts:
                if word not in seen:
                    seen.add(word)
                    yield word


class WeightModel:
    """Steps 2 to 5 of the module description.

    A corpus that cannot say anything about a word (an older table that was cut down to a word
    list) is left out of that word's pool and parts. A word that no corpus shows always gets the
    value of a word without evidence, computed over every corpus, so that no evidence can never
    rank above some evidence.
    """

    def __init__(self, evidence: Evidence, shape: Optional[float] = None, context: Optional[object] = None) -> None:
        self.evidence = evidence
        # ``number_context.GroupContext`` of this group, or None: step 6 then changes nothing.
        self.context = context
        self.shape = fit_shape(evidence) if shape is None else shape
        self.one_occurrence_cap = self._one_occurrence()
        self._zero = self._spread(self._pooled_zero(), None)
        top = self._zero
        self.top_word = ""
        for word in evidence.all_words():
            value = self.dispersed_probability(word, None)
            if value > top:
                top, self.top_word = value, word
        self._top = top
        self._span = math.log(self._top) - math.log(self._zero) if self._top > self._zero else 1.0

    def _usable(self, word: str) -> List[Tuple[Corpus, int]]:
        """(corpus, count) for the corpora that can say something about the word."""
        ev = self.evidence
        out: List[Tuple[Corpus, int]] = []
        for corpus in ev.corpora:
            count = ev.count_in(corpus, word)
            if count == 0 and not all(corpus.can_observe(s) for s in ev.spellings(word)):
                continue
            out.append((corpus, count))
        return out

    def pooled(self, word: str, prior: Optional[float]) -> Tuple[float, float]:
        """(pooled probability, total count). ``prior`` lifts a word without any occurrence."""
        usable = self._usable(word)
        total = sum(count for _c, count in usable)
        if total == 0:
            p = self._pooled_zero()
            if prior is not None and prior > p:
                p = min(prior, self.one_occurrence_cap)
            return p, 0.0
        weight = sum(c.word_tokens for c, _n in usable)
        mass = sum(c.word_tokens * c.smoothed(n) for c, n in usable)
        return mass / weight, float(total)

    def _pooled_zero(self) -> float:
        ev = self.evidence
        weight = sum(c.word_tokens for c in ev.corpora)
        if weight <= 0.0:
            return 1.0
        return sum(c.word_tokens * c.smoothed(0) for c in ev.corpora) / weight

    def _one_occurrence(self) -> float:
        """Pooled probability of a word seen once, in the largest corpus."""
        ev = self.evidence
        if not ev.corpora:
            return 1.0
        largest = max(ev.corpora, key=lambda c: (c.word_tokens, c.id))
        weight = sum(c.word_tokens for c in ev.corpora)
        mass = sum(c.word_tokens * c.smoothed(1 if c is largest else 0) for c in ev.corpora)
        return mass / weight

    def _spread(self, p: float, usable: Optional[List[Tuple[Corpus, int]]]) -> float:
        """Rosengren's adjusted frequency of a pooled probability over the register parts.
        ``usable`` None stands for a word that no corpus shows: every corpus, count zero."""
        a = self.shape
        if a is None or p <= 0.0:
            return p
        exposure: Dict[str, float] = {}
        count: Dict[str, int] = {}
        pairs = [(c, 0) for c in self.evidence.corpora] if usable is None else usable
        for corpus, n in pairs:
            exposure[corpus.part] = exposure.get(corpus.part, 0.0) + corpus.word_tokens
            count[corpus.part] = count.get(corpus.part, 0) + n
        if not exposure:
            return p
        roots = sum(math.sqrt((count[part] + a) / (exposure[part] + a / p)) for part in sorted(exposure))
        return (roots / len(exposure)) ** 2

    def dispersed_probability(self, word: str, prior: Optional[float]) -> float:
        if not self.evidence.corpora:
            return 1.0
        p, total = self.pooled(word, prior)
        if total == 0:
            return self._zero if prior is None or p <= self._pooled_zero() else self._spread(p, None)
        return self._spread(p, self._usable(word))

    def context_factor(self, word: str) -> float:
        """The factor of step 6 for a word, 1.0 without a context table or for a word it leaves alone."""
        if self.context is None:
            return 1.0
        return self.context.factor(self.evidence.spellings(word))  # type: ignore[attr-defined]

    def context_free_probability(self, word: str, prior: Optional[float]) -> float:
        """The dispersed probability of the uses that are not bound to a number before the word."""
        return self.dispersed_probability(word, prior) * self.context_factor(word)

    def common_rate(self, word: str) -> float:
        """The rate the tier rule reads (``tiers.COMMON_MIN_PER_MILLION``): the larger of the pooled
        probability of step 2 and the register-balanced value of step 4; 0.0 for a word that no
        corpus shows.

        The pool is dominated by its largest corpus, so a word of a small register (everyday
        speech in a pool of news) has a low pooled rate however often that register uses it. Step
        4 gives every register the same say, after the shrinkage of step 3 has pulled the count
        of a small part towards the pool. The larger of the two is taken because the
        tier asks whether the word is in common use in the pool or in the balanced view; how
        evenly it is spread is what the weight is for.
        """
        if not self.evidence.corpora:
            return 0.0
        p, total = self.pooled(word, None)
        if total == 0:
            return 0.0
        return max(p, self._spread(p, self._usable(word)))

    def weight_of(self, probability: float) -> int:
        if probability <= self._zero:
            return 1
        value = 1 + int(round((MAX_WEIGHT - 1) * (math.log(probability) - math.log(self._zero)) / self._span))
        return max(1, min(MAX_WEIGHT, value))

    def weight(self, word: str, prior: Optional[float] = None) -> int:
        full = self.dispersed_probability(word, prior)
        return context_free_weight(self.weight_of, full, full * self.context_factor(word))

    def describe(self) -> Dict[str, object]:
        return {
            "number_context": self.context.describe() if self.context is not None else None,  # type: ignore[attr-defined]
            "shape": self.shape,
            "zero_evidence_probability": self._zero,
            "top_probability": self._top,
            "top_word": self.top_word,
            "parts": {p: [c.id for c in self.evidence.by_part[p]] for p in self.evidence.parts},
            "corpus_word_tokens": {c.id: c.word_tokens for c in self.evidence.corpora},
            "lidstone": {c.id: c.lidstone for c in self.evidence.corpora},
        }


def fit_shape(evidence: Evidence) -> Optional[float]:
    """Maximum-likelihood shape of the negative-binomial spread of part counts around the pool.

    For a word with pooled rate q and a part with N tokens the count is taken as negative binomial
    with mean m = N q and shape a. The log likelihood, summed over the fitting words and the parts,
    is maximised by golden-section search on ln a between 0.01 and 1000. With one part there is
    nothing to fit and None is returned (the parts step then leaves the pooled value unchanged).
    """
    if len(evidence.parts) < 2:
        return None
    words = sorted(w for w in evidence.all_words() if evidence.exact_total(w) >= SHAPE_FIT_MIN_COUNT)
    if not words:
        return None
    step = max(1, len(words) // SHAPE_FIT_MAX_WORDS)
    words = words[::step]
    cells: List[Tuple[int, float]] = []
    for word in words:
        exposure_all = 0.0
        count_all = 0
        per_part: List[Tuple[int, float]] = []
        for part in evidence.parts:
            exposure = 0.0
            count = 0
            for corpus in evidence.by_part[part]:
                c = corpus.count(word)
                if c == 0 and not corpus.can_observe(word):
                    continue
                exposure += corpus.word_tokens
                count += c
            if exposure > 0.0:
                per_part.append((count, exposure))
                exposure_all += exposure
                count_all += count
        if len(per_part) < 2 or count_all == 0:
            continue
        rate = count_all / exposure_all
        cells.extend((count, exposure * rate) for count, exposure in per_part)
    if not cells:
        return None

    def score(log_a: float) -> float:
        a = math.exp(log_a)
        lg_a = math.lgamma(a)
        total = 0.0
        for count, mean in cells:
            total += math.lgamma(count + a) - lg_a + a * math.log(a / (a + mean))
            if count:
                total += count * math.log(mean / (a + mean))
        return total

    lo, hi = math.log(0.01), math.log(1000.0)
    ratio = (math.sqrt(5.0) - 1.0) / 2.0
    c = hi - ratio * (hi - lo)
    d = lo + ratio * (hi - lo)
    fc, fd = score(c), score(d)
    for _ in range(40):
        if fc < fd:
            lo, c, fc = c, d, fd
            d = lo + ratio * (hi - lo)
            fd = score(d)
        else:
            hi, d, fd = d, c, fc
            c = hi - ratio * (hi - lo)
            fc = score(c)
    return round(math.exp((lo + hi) / 2.0), 4)


class MixtureModel:
    """Several group models (one per licence-separated pack) combined as a linear mixture.

        U(w) = sum_g share_g * U_g(w),      sum_g share_g = 1

    Each U_g is the dispersed probability of one :class:`WeightModel`, computed from the corpora
    of that group alone, so no group needs the counts of another (contract C5). The shares are
    fitted on development text by :func:`fit_mixture`. With one group this is that group's model.
    The stored weight uses the same log scale as a single model, between the mixture value of a
    word without evidence and the largest mixture value.
    """

    def __init__(self, models: Dict[str, WeightModel], shares: Optional[Dict[str, float]] = None) -> None:
        if not models:
            raise ValueError("a mixture needs at least one group")
        self.models = dict(models)
        raw = {g: float((shares or {}).get(g, 1.0)) for g in self.models}
        total = sum(raw.values())
        self.shares = {g: raw[g] / total for g in sorted(raw)}
        self._zero = sum(self.shares[g] * m._zero for g, m in self.models.items())
        top, self.top_word = self._zero, ""
        seen = set()
        for model in self.models.values():
            for word in model.evidence.all_words():
                if word in seen:
                    continue
                seen.add(word)
                value = self.probability(word)
                if value > top:
                    top, self.top_word = value, word
        self._top = top
        self._span = math.log(self._top) - math.log(self._zero) if self._top > self._zero else 1.0

    def probability(self, word: str, prior: Optional[float] = None) -> float:
        return sum(self.shares[g] * m.dispersed_probability(word, prior) for g, m in self.models.items())

    def common_rate(self, word: str) -> float:
        """The mixture of the groups' :meth:`WeightModel.common_rate`, with the shares of the weights."""
        return sum(self.shares[g] * m.common_rate(word) for g, m in self.models.items())

    def weight_of(self, probability: float) -> int:
        if probability <= self._zero:
            return 1
        value = 1 + int(round((MAX_WEIGHT - 1) * (math.log(probability) - math.log(self._zero)) / self._span))
        return max(1, min(MAX_WEIGHT, value))

    def context_free_probability(self, word: str, prior: Optional[float] = None) -> float:
        """The mixture of the groups' probabilities without the uses bound to a number (step 6)."""
        return sum(self.shares[g] * m.context_free_probability(word, prior) for g, m in self.models.items())

    def weights(self, word: str, prior: Optional[float] = None) -> Tuple[int, int]:
        """(the weight of step 5 alone, the stored weight after step 6)."""
        full = free = 0.0
        for group, model in self.models.items():
            value = self.shares[group] * model.dispersed_probability(word, prior)
            full += value
            free += value * model.context_factor(word)
        return self.weight_of(full), context_free_weight(self.weight_of, full, free)

    def weight(self, word: str, prior: Optional[float] = None) -> int:
        return self.weights(word, prior)[1]

    def describe(self) -> Dict[str, object]:
        return {
            "shares": self.shares,
            "zero_evidence_probability": self._zero,
            "top_probability": self._top,
            "top_word": self.top_word,
            "groups": {g: m.describe() for g, m in sorted(self.models.items())},
        }


def fit_mixture(
    models: Dict[str, WeightModel], development: Dict[str, Dict[str, int]], iterations: int = 200
) -> Dict[str, float]:
    """Mixture shares that maximise the likelihood of development text (expectation maximisation).

    ``development``: per development corpus, word -> count. Every corpus has the same total say,
    whatever its size, so that a large slice of one register does not decide the shares. With one
    group, or without development text, the shares are equal.
    """
    groups = sorted(models)
    shares = {g: 1.0 / len(groups) for g in groups}
    if len(groups) < 2 or not development:
        return shares
    cells: List[Tuple[float, Tuple[float, ...]]] = []
    for corpus in sorted(development):
        table = development[corpus]
        total = float(sum(table.values()))
        if total <= 0.0:
            continue
        for word in sorted(table):
            values = tuple(models[g].dispersed_probability(word, None) for g in groups)
            cells.append((table[word] / total, values))
    if not cells:
        return shares
    current = [shares[g] for g in groups]
    for _ in range(iterations):
        gained = [0.0] * len(groups)
        for mass, values in cells:
            mix = sum(c * v for c, v in zip(current, values))
            if mix <= 0.0:
                continue
            for i, value in enumerate(values):
                gained[i] += mass * current[i] * value / mix
        total = sum(gained)
        if total <= 0.0:
            break
        updated = [g / total for g in gained]
        moved = max(abs(a - b) for a, b in zip(updated, current))
        current = updated
        if moved < 1e-7:
            break
    return {g: round(current[i], 6) for i, g in enumerate(groups)}


class MorphologyPrior:
    """Stem-times-ending estimate for a form that no corpus shows.

    For every ending e (one rule of the affix grammar, or one joined nominal ending) the share
        s(e) = (occurrences of all attested forms with that ending + 0.5)
               / (occurrences of all forms of the stems that could take it + 1)
    is taken over the vocabulary of the build. An unattested form stem + e then starts from
        family(stem) * s(e),
    where family(stem) is the pooled probability mass of the attested forms of that stem. The
    estimate is only a starting point for step 2 and is capped below one corpus occurrence.
    """

    def __init__(self) -> None:
        self._ending_hits: Dict[str, float] = {}
        self._ending_base: Dict[str, float] = {}
        self._family: Dict[str, float] = {}

    def add_family(self, stem: str, forms: Sequence[Tuple[str, str, float, float]]) -> None:
        """``forms``: (form, ending key, occurrences, pooled probability) for one stem."""
        occurrences = sum(f[2] for f in forms)
        self._family[stem] = self._family.get(stem, 0.0) + sum(f[3] for f in forms if f[2] > 0)
        for _form, ending, count, _p in forms:
            self._ending_hits[ending] = self._ending_hits.get(ending, 0.0) + count
            self._ending_base[ending] = self._ending_base.get(ending, 0.0) + occurrences

    def share(self, ending: str) -> float:
        return (self._ending_hits.get(ending, 0.0) + 0.5) / (self._ending_base.get(ending, 0.0) + 1.0)

    def estimate(self, stem: str, ending: str) -> Optional[float]:
        family = self._family.get(stem, 0.0)
        if family <= 0.0:
            return None
        return family * min(1.0, self.share(ending))


def attested_min_weight() -> int:
    """The smallest weight that the stored 1..255 scale does not show as 1 (no evidence).

    The floor of step 6: taking away the uses of one context never makes an attested word look
    like a word that no corpus shows. Derived from the rounding of ``quantize_to_tsv``."""
    weight = 1
    while quantize_to_tsv(weight) < 2:
        weight += 1
    return weight


def runtime_frequency(weight: int) -> int:
    """The frequency the keyboard reads for ``weight``: stored as 1..255, scaled back to 1..1000."""
    stored = quantize_to_tsv(weight)
    return max(1, min(MAX_WEIGHT, int(math.floor(stored * float(MAX_WEIGHT) / RUNTIME_STORED_MAX + 0.5))))


def runtime_frequency_score(weight: int) -> float:
    """The part of a Romanized candidate's score that comes from ``weight`` (``frequencyNorm``)."""
    return RUNTIME_FREQUENCY_SCORE_WEIGHT * math.log(1.0 + runtime_frequency(weight)) / math.log(1.0 + MAX_WEIGHT)


@functools.lru_cache(maxsize=None)
def covered_min_weight(weight: int) -> int:
    """The smallest weight whose candidate score is within the follower boost of the score of ``weight``.

    A follower stored at that weight or above scores after a number, with the boost, at least
    what it scored at ``weight`` without one: the discount is never larger than what the
    keyboard gives back where the bound uses are."""
    score = runtime_frequency_score(weight)
    low = weight
    while low > 1 and score - runtime_frequency_score(low - 1) <= RUNTIME_FOLLOWER_BOOST + 1e-12:
        low -= 1
    return low


def context_free_weight(weight_of: Callable[[float], int], full: float, free: float) -> int:
    """The stored weight of a word whose probability is ``full`` and ``free`` without its bound uses.

    Without a discount it is the weight of ``full``. With one it is the weight of ``free``, but
    never below the floor of an attested word, never below what the keyboard gives back after a
    number, and never above the weight of ``full``."""
    weight = weight_of(full)
    if free >= full:
        return weight
    return min(weight, max(weight_of(free), attested_min_weight(), covered_min_weight(weight)))


def quantize_to_tsv(weight: int) -> int:
    """The 1..255 value whose loader scaling (x 1000 / 255, rounded) is closest to ``weight``."""
    return max(1, min(255, int(math.floor(weight * 255.0 / MAX_WEIGHT + 0.5))))
