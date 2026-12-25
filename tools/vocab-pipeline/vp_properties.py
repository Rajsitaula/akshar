#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Stage 9: five separate properties of a word, each in its own columns.

1. Linguistic validity   ``validity`` (0..1), ``validity_band``, ``validity_basis``.
2. Spelling confidence   ``spelling``, ``spelling_evidence``, ``spelling_target``.
3. Frequency confidence  ``freq_confidence``, ``freq_rse`` (next to the weights and the rates).
4. Source provenance     ``n_sources``, ``n_groups``, ``sources``, ``groups``: a record, not a gate.
5. Distribution          ``distribution``: about source terms, not about the word.

None is computed from another. The only places where two meet are stated here: a word that a
rule names as a known mistake is not vocabulary (its band says which rule), and the files of
stage 11 combine the columns by rules written in ``vp_outputs.py``.

The tier is written beside them and is none of them. It is asked only for a validated word whose
spelling level a keyboard may treat as a word, and it is decided by the rules of the dictionary
build from counts, rates and the engine's readings (``vp_tiers``). The validity band and the
spelling level do not change it: a doubted spelling keeps the tier its evidence earns and carries
its marking, and the columns ``tier_strict`` give the tier of a build that wants such a word
recognized and never offered.

The validity band is decided by named evidence, not by a fitted threshold (``evidence_band``):
a word is validated only when something positive speaks for it, and everything else that is
plausible stays ``unverified``, kept and never called invalid. How often a word occurs never
validates it. The fitted logistic score of ``vp_calibrate.py`` is still written in the column
``validity`` as a diagnostic; on the labelled words available it did not separate valid from
invalid words, so it decides nothing.

The stage writes ``research.tsv.gz``, one row for every word that passed the mechanical filter.
"""

from __future__ import annotations

import json
import math
import sys
from pathlib import Path
from typing import Dict, Iterator, List, NamedTuple, Optional, Sequence, Tuple

import vp_attest
import vp_common as vc
import vp_morph as vm
import vp_normalize as vn
import vp_registry as vr
import vp_rules as vrules
import vp_tiers as vt
import vp_variants as vv

_DICT_PIPELINE = Path(__file__).resolve().parents[1] / "dict-pipeline"
if str(_DICT_PIPELINE) not in sys.path:
    sys.path.insert(0, str(_DICT_PIPELINE))

import orthography_repairs as repairs  # noqa: E402

# ---------------------------------------------------------------------------------------------
# The joined view of the stage tables
# ---------------------------------------------------------------------------------------------


class Rec(NamedTuple):
    a: List[str]                    # attest.tsv row
    m: List[str]                    # morph.tsv row
    v: Optional[List[str]]          # variants.tsv row
    nb: Optional[List[str]]         # neighbours.tsv row
    ru: Optional[List[str]]         # rules.tsv row
    cat: Optional[List[str]]        # categories.tsv row
    ctx: Optional[List[str]]        # context.tsv row
    ocr: Optional[List[str]] = None  # ocr.tsv row


def joined(run: vc.Run) -> Iterator[Rec]:
    """Every word with the rows the earlier stages wrote for it (all tables are sorted by word)."""
    morph = vc.rows(run.work / "morph.tsv")
    variants = vc.Side(run.work / "variants.tsv")
    neighbours = vc.Side(run.work / "neighbours.tsv")
    rules = vc.Side(run.work / "rules.tsv")
    cats = vc.Side(run.work / "categories.tsv")
    context = vc.Side(run.work / "context.tsv")
    ocr = vc.Side(run.work / "ocr.tsv")
    for a in vc.rows(run.work / "attest.tsv"):
        m = next(morph)
        w = a[0]
        if m[0] != w:
            raise RuntimeError("attest.tsv and morph.tsv are not aligned; run 'morph' again")
        yield Rec(a, m, variants.get(w), neighbours.get(w), rules.get(w), cats.get(w), context.get(w), ocr.get(w))


# ---------------------------------------------------------------------------------------------
# Property 1: validity
# ---------------------------------------------------------------------------------------------

# (name, sign, what it measures). The sign is fixed before fitting.
FEATURES: Tuple[Tuple[str, int, str], ...] = (
    ("groups", 1, "independent origin groups that show the word, 1 to 5 and more, scaled to 0..1"),
    ("lexical", 1, "a list compiled by people holds it (a dictionary or a hand-made word list)"),
    ("listed", 1, "it is a word of the project's open list (already verified vocabulary)"),
    ("form_of_listed_root", 1, "the engine reads it as a standard form of a listed root"),
    ("stem_attested", 1, "the engine reads it as a form of a stem that two or more groups show as a word"),
    ("strings", 1, "it occurs in software translations or terminology written by translators"),
    ("names", 1, "a name list or gazetteer holds it"),
    ("documents", 1, "log10 of the documents it occurs in, scaled so that 10,000 documents give 1"),
    ("context_nepali", 1, "log10 of the Nepali sentences it occurs in, scaled so that 1,000 give 1"),
    ("context_purity", 1, "share of its sentences that are Nepali (0 when it is in no prepared corpus)"),
    ("context_function", 1, "share of its occurrences next to a Nepali function word"),
    ("context_neighbours", 1, "log10 of its distinct neighbours on the poorer side, scaled so that 1,000 give 1"),
    ("rule_violation", -1, "it breaks an encoded rule of the grammar skill"),
)
FEATURE_NAMES = tuple(f[0] for f in FEATURES)
FEATURE_SIGNS = tuple(f[1] for f in FEATURES)

ENGINE_RULES = ("paradigm-spelling", "written-apart")

BAND_HIGH = "high"
BAND_VALID = "valid"
BAND_UNVERIFIED = "unverified"
BAND_NOT_VOCABULARY = "not-vocabulary"
BAND_OTHER_LANGUAGE = "other-language"
VALIDATED_BANDS = (BAND_HIGH, BAND_VALID)


def _log_scaled(n: int, full: float) -> float:
    return min(1.0, math.log10(1 + n) / full) if n > 0 else 0.0


def rule_violations(ru: Optional[Sequence[str]]) -> List[str]:
    """Ids of the skill rules the word breaks (the two rules that only repeat the engine are left out)."""
    if ru is None:
        return []
    return [rid for rid, verdict in vrules.decode(ru[1]).items() if verdict == vrules.VIOLATES and rid not in ENGINE_RULES]


def features(rec: Rec) -> List[float]:
    a, m, ctx = rec.a, rec.m, rec.ctx
    flag = vm.spelling_flag(m[2])
    bad = flag in ("MISSPELT", "JOINED")
    n_groups = int(a[2])
    c_n = int(ctx[1]) if ctx else 0
    c_nep = int(ctx[6]) if ctx else 0
    return [
        (min(n_groups, 5) - 1) / 4.0,
        1.0 if int(a[11]) > 0 else 0.0,
        1.0 if (m[4] == "1" or m[3] == "root-known") and not bad else 0.0,
        1.0 if m[3] == "form-of-known-root" and not bad else 0.0,
        1.0 if m[3] == "form-of-unknown-root" and int(m[5]) >= 2 else 0.0,
        1.0 if int(a[12]) > 0 else 0.0,
        1.0 if int(a[13]) > 0 else 0.0,
        _log_scaled(int(a[7]), 4.0),
        _log_scaled(c_nep, 3.0),
        (c_nep / c_n) if c_n else 0.0,
        (int(ctx[5]) / c_n) if c_n else 0.0,
        _log_scaled(min(int(ctx[2]), int(ctx[3])), 3.0) if ctx else 0.0,
        1.0 if rule_violations(rec.ru) else 0.0,
    ]


class Model(NamedTuple):
    intercept: float
    weights: Tuple[float, ...]
    t_valid: float
    t_high: float

    def score(self, x: Sequence[float]) -> float:
        z = self.intercept + sum(w * v for w, v in zip(self.weights, x))
        if z < -30:
            return 0.0
        if z > 30:
            return 1.0
        return 1.0 / (1.0 + math.exp(-z))


def load_model(path: Path) -> Model:
    d = json.loads(path.read_text(encoding="utf-8"))
    if tuple(d["features"]) != FEATURE_NAMES:
        raise RuntimeError(f"{path}: the model was fitted for other features; run 'fit' again")
    return Model(d["intercept"], tuple(d["weights"]), d["thresholds"]["valid"], d["thresholds"]["high"])


# The two routes on which one curated origin validates a word; a run reports how many documents
# inside curated sources stand behind each.
CURATED_ROUTES_MEASURED = ("evidence:curated-documents", "evidence:curated-and-another")

# Cut-offs of the evidence bands. Each is a statement about evidence, not about a word; the
# report of a run shows what each route let through.
CURATED_ALONE_MIN_DOCS = 3      # one curated origin and nothing else: this many documents
WEB_MIN_DOCS = 20               # uncurated text only: this many documents ...
WEB_MIN_NEPALI_SENTENCES = 3    # ... this many Nepali sentences in prepared running text ...
WEB_MIN_PURITY = 0.9            # ... and this share of its sentences Nepali
HIGH_MIN_CURATED = 2            # independent curated origins for the stricter band
ROOT_MIN_FORMS = 2              # attested regular forms that make an unlisted word a root


class Curated:
    """Which origins count as curated, in each of the two readings (``sources_policy.json: _curation``).

    The first reading is the one of every run up to r3c: a group counts as curated when the policy
    lists it as curated or names it in ``curated_in_the_first_reading``, and every source of such a
    group counts. The strict reading takes the lists as written and leaves out the sources of
    ``uncurated_sources``, so it asks source by source.
    """

    def __init__(self, sources: Sequence[vr.Source], cur: Optional[vr.Curation] = None) -> None:
        cur = vr.check_curation(sources, cur or vr.curation())
        used = [s for s in sources if s.used]
        self.first = frozenset(s.group_index for s in used if s.group in cur.curated or s.group in cur.first_reading)
        self.first_sources = frozenset(s.index for s in used if s.group_index in self.first)
        self.strict_group = {s.index: s.group_index for s in used
                             if s.group in cur.curated and s.id not in cur.uncurated_sources}
        self.group_names = {s.group_index: s.group for s in used}
        self.cur = cur

    def strict_origins(self, a: Sequence[str]) -> int:
        """Independent origins of a word that are curated in the strict reading."""
        return len({self.strict_group[i] for i in map(int, a[3].split(",")) if i in self.strict_group})

    def described(self) -> Dict[str, object]:
        """The lists of the policy file as this run used them, for the statistics and the manifest."""
        names = set(self.group_names.values())
        cur = self.cur
        return {
            "curated_groups": {g: r for g, r in sorted(cur.curated.items()) if g in names},
            "uncurated_groups": {g: r for g, r in sorted(cur.uncurated.items()) if g in names},
            "uncurated_sources_inside_curated_groups": dict(sorted(cur.uncurated_sources.items())),
            "uncurated_groups_the_first_reading_counts_as_curated": sorted(g for g in cur.first_reading if g in names),
            "curated_groups_whose_status_nobody_decided": sorted(g for g in cur.undecided if g in names),
            "first_reading": "validity_band, validity_basis: curated groups as every run up to r3c counted them; "
                             "the route curated-documents counts the documents of all sources",
            "strict_reading": "validity_band_strict, validity_basis_strict: the lists as written, source by source; "
                              "the route curated-documents counts documents inside curated sources only",
        }


def curated_groups(run: vc.Run) -> frozenset:
    """Indexes of the origin groups that count as curated in the first reading."""
    return Curated(vr.read(run.work / "registry.tsv")).first


CURATED_DOCS_FILE = "curated-docs.tsv"


def write_curated_docs(run: vc.Run, curated: Curated) -> int:
    """``curated-docs.tsv``: word, documents inside the sources that are curated in the first reading,
    the same for the strict reading. A word without any is left out. Counted from the normalized
    lists of the curated sources: the attestation table holds the documents of all sources together,
    and which source is curated is a matter of the policy, not of the attestation."""
    dirs = [d for d in vn.norm_dirs(run) if d[0] in curated.first_sources or d[0] in curated.strict_group]
    rows = 0
    with vc.Writer(run.work / CURATED_DOCS_FILE) as out:
        word, first, strict = "", 0, 0
        for w, idx, _, ndocs in vp_attest.merged_hits(dirs, run.tmp):
            if w != word:
                if first or strict:
                    out.row((word, first, strict))
                    rows += 1
                word, first, strict = w, 0, 0
            if idx in curated.first_sources:
                first += ndocs
            if idx in curated.strict_group:
                strict += ndocs
        if first or strict:
            out.row((word, first, strict))
            rows += 1
    return rows


WEB_GROUP = "web-crawl"


def web_group_index(run: vc.Run) -> int:
    """Index of the origin group of the web crawls, -1 when no used source is in it."""
    return next((s.group_index for s in vr.read(run.work / "registry.tsv") if s.used and s.group == WEB_GROUP), -1)


def evidence_band(rec: Rec, level: str, curated: frozenset, web: int = -1, n_curated: Optional[int] = None,
                  curated_docs: Optional[int] = None) -> Tuple[str, str]:
    """(band, basis) from positive evidence alone; rules that exclude a word are applied by ``validity``.

    ``n_curated`` and ``curated_docs`` are given by the strict reading: the curated origins counted
    source by source, and the documents inside curated sources. Without them the curated origins
    are the groups of ``curated`` and the route ``curated-documents`` counts every document.

    Routes, the first that applies:

    known-root            a word of the open list, or a root the engine knows           high
    regular-form          a standard form of a listed root (an accepted variant: valid) high
    lexical-list          a list compiled by people holds it                            valid, high with
                                                                                        two curated origins
    name-list             a name list or gazetteer holds it                             valid, high with
                                                                                        two curated origins
    curated-origins       two or more independent curated origins                       high
    curated-and-another   one curated origin and another origin that is not the web crawls
                          (the crawls hold copies of text published elsewhere, so next to
                          another origin they are not a second one), spelling not suspected  valid
    curated-documents     one curated origin, several documents, spelling not suspected     valid
                          (the strict reading: several documents inside curated sources)
    broad-web-in-context  no curated route applies: many documents, Nepali sentence context,
                          spelling neither suspected nor undecided                      valid

    Anything else is unverified. A count of occurrences is not evidence on any route.
    """
    a, m, ctx = rec.a, rec.m, rec.ctx
    group_ids = [int(g) for g in a[4].split(",")]
    if n_curated is None:
        n_curated = sum(1 for g in group_ids if g in curated)
    n_groups = len(group_ids) - (1 if web in group_ids and len(group_ids) > 1 else 0)
    docs = int(a[7])
    route_docs = docs if curated_docs is None else curated_docs
    clean = level not in UNCLEAN_LEVELS
    if m[4] == "1" or m[3] == "root-known":
        return BAND_HIGH, "evidence:known-root"
    if m[3] == "form-of-known-root":
        return (BAND_HIGH if vm.spelling_flag(m[2]) == "STANDARD" else BAND_VALID), "evidence:regular-form"
    if int(a[11]) > 0:
        return (BAND_HIGH if n_curated >= HIGH_MIN_CURATED else BAND_VALID), "evidence:lexical-list"
    if int(a[13]) > 0:
        return (BAND_HIGH if n_curated >= HIGH_MIN_CURATED else BAND_VALID), "evidence:name-list"
    if n_curated >= HIGH_MIN_CURATED:
        return (BAND_HIGH if clean else BAND_VALID), "evidence:curated-origins"
    if n_curated == 1 and clean:
        if n_groups >= 2:
            return BAND_VALID, "evidence:curated-and-another"
        if route_docs >= CURATED_ALONE_MIN_DOCS:
            return BAND_VALID, "evidence:curated-documents"
    # A word with one curated origin that no curated route takes is judged like a word without one:
    # more evidence never leaves a word worse off. (In the first reading such a word has fewer than
    # three documents, so the line below never applies to it there.)
    if clean and level != S_UNDECIDED and docs >= WEB_MIN_DOCS and ctx is not None:
        nepali, seen = int(ctx[6]), int(ctx[1])
        if nepali >= WEB_MIN_NEPALI_SENTENCES and nepali >= WEB_MIN_PURITY * seen:
            return BAND_VALID, "evidence:broad-web-in-context"
    return BAND_UNVERIFIED, "no-positive-evidence-yet"


def validity(rec: Rec, model: Model, level: str, curated: frozenset, web: int = -1) -> Tuple[float, str, str, str]:
    """(diagnostic score, band, basis, band by evidence alone).

    A rule can only take a word out of the vocabulary, never put it in. The last value is what the
    evidence routes say before the rules, so that a run can report how many known mistakes the
    evidence alone would have let through.
    """
    p = model.score(features(rec))
    band, basis = evidence_band(rec, level, curated, web)
    return (p,) + ruled(rec, band, basis) + (band,)


def ruled(rec: Rec, band: str, basis: str) -> Tuple[str, str]:
    """(band, basis) after the rules that take a word out whatever its evidence."""
    a, m = rec.a, rec.m
    flag = vm.spelling_flag(m[2])
    if flag == "MISSPELT":
        return BAND_NOT_VOCABULARY, "rule:paradigm-spelling"
    if flag == "JOINED":
        return BAND_NOT_VOCABULARY, "rule:written-apart"
    if rec.cat is not None and rec.cat[4] != "-":
        return BAND_OTHER_LANGUAGE, "rule:other-language:" + rec.cat[4]
    if int(a[9]) + int(a[10]) + int(a[11]) + int(a[12]) + int(a[13]) == 0:
        return BAND_UNVERIFIED, "rule:fragment-source-only"
    if ocr_only(a) and basis not in ("evidence:known-root", "evidence:regular-form"):
        # Only scanned text shows it: nothing vouches for the spelling. Kept, never called invalid.
        return BAND_UNVERIFIED, "rule:ocr-text-only"
    return band, basis


def ocr_only(a: Sequence[str]) -> bool:
    return int(a[25]) > 0 and int(a[26]) == 0


# ---------------------------------------------------------------------------------------------
# Property 2: spelling confidence
# ---------------------------------------------------------------------------------------------

S_PREFERRED = "rule-preferred"       # a rule names this spelling as the preferred one of its cluster
S_SUPPORTED = "supported"            # a standard form of a known root, or a list holds it and no wider spelling competes
S_BOTH = "accepted-both"             # the skill accepts both spellings
S_SECONDARY = "secondary-variant"    # accepted, but a rule prefers the other spelling
S_UNCHALLENGED = "unchallenged"      # nothing speaks against it and nothing but counts speaks for it
S_UNDECIDED = "undecided"            # a variant cluster without a rule and without a clear majority
S_CONTESTED = "contested"            # a list or the engine supports it, but it is not the most widely used spelling
#                                      of its cluster and no rule decides: a misspelling that lists repeat, a word
#                                      of its own, or the standard spelling of a word mostly written otherwise
S_WEAKER = "weaker-variant"          # no rule decides; another spelling of its cluster is far more widely used
S_OCR = "ocr-only"                   # only scanned text shows it: no evidence for the spelling
S_SUSPECT = "suspect"                # one edit or one variation away from a supported, far more frequent word
S_MISSPELLING = "misspelling"        # a rule decides against it
S_JOINED = "joined"                  # the engine reads it as two words written as one

# What the keyboard may treat as a correctly spelled word.
CORRECT_LEVELS = (S_PREFERRED, S_SUPPORTED, S_BOTH, S_SECONDARY, S_UNCHALLENGED, S_UNDECIDED, S_CONTESTED)
# What it may offer on its own (prediction, correction target).
FIRM_LEVELS = (S_PREFERRED, S_SUPPORTED, S_BOTH, S_UNCHALLENGED)
# Levels that block the evidence routes which need a spelling nobody doubts.
UNCLEAN_LEVELS = (S_SUSPECT, S_MISSPELLING, S_JOINED, S_WEAKER, S_OCR)
# A stem at one of these levels passes its level on to its regular forms.
WEAK_STEM_LEVELS = (S_WEAKER, S_MISSPELLING, S_SUSPECT)

# Between an accepted alternative spelling and a confirmed mistake (column ``spelling_alternative``).
# The variation classes in which older, literary and regional spellings differ from the common
# one (names of ``vp_variants.FEATURES``): the nasal sign, vowel length, ब/व, the sibilants and a
# final halanta.
ALTERNATIVE_CLASSES = frozenset({"nasal", "vowel-length", "ba-va", "sibilant", "final-halanta"})
ALT_ACCEPTED = "accepted"       # a rule accepts the spelling beside another one
ALT_CANDIDATE = "candidate"     # no rule decides; less used than another spelling, and different in those classes only
ALT_WEAKER = "weaker"           # no rule decides; less used than another spelling, and different in another class
ALT_OPEN = "open"               # no rule decides and no spelling of the cluster is far ahead
ALT_MISTAKE = "mistake"         # a rule or the engine names the mistake
ALT_NONE = "-"


def alternative(level: str, kinds: str) -> str:
    """Where a spelling stands between an accepted alternative and a confirmed mistake.

    The spread of a cluster cannot tell an older, literary or regional spelling from a slip: both are
    rare beside the common spelling. A word the spread calls weaker is therefore a candidate for an
    accepted alternative when it differs from the widest spelling only in the classes in which such
    spellings differ; it is no mistake until a rule or a reader says so. ``kinds`` is the column
    ``variant_kinds``."""
    if level in (S_BOTH, S_SECONDARY):
        return ALT_ACCEPTED
    if level in (S_MISSPELLING, S_JOINED):
        return ALT_MISTAKE
    if level in (S_UNDECIDED, S_CONTESTED):
        return ALT_OPEN
    if level == S_WEAKER:
        named = kinds not in ("", "-") and set(kinds.split(",")) <= ALTERNATIVE_CLASSES
        return ALT_CANDIDATE if named else ALT_WEAKER
    return ALT_NONE


def occurrences_bucket(n: int) -> str:
    return str(n) if n < 3 else "3 to 9" if n < 10 else "10 to 99" if n < 100 else "100 or more"


OCCURRENCE_BUCKETS = ("0", "1", "2", "3 to 9", "10 to 99", "100 or more")
SUSPECT_RATIO = 20      # the ratio of tools/dict-pipeline/vocabulary_admission.NEIGHBOUR_RATIO
WEAKER_RATIO = SUSPECT_RATIO    # documents of the widest spelling against documents of this one
WEAKER_MIN_TEXT_ORIGINS = 3     # independent text origins the widest spelling must have
LISTS_THAT_KEEP_A_SPELLING = 2  # independent lists compiled by people: the spelling is a word of its own


def distribution_verdict(a: Sequence[str], v: Sequence[str]) -> Optional[Tuple[str, str, str]]:
    """What the spread of the spellings of a cluster says about a member no rule decided.

    The widest spelling is never declared correct by this. A member that the widest spelling
    outnumbers ``WEAKER_RATIO`` to one in documents, over at least ``WEAKER_MIN_TEXT_ORIGINS``
    independent text origins, becomes a weaker variant with an alias to it, unless two independent
    lists compiled by people hold the member: then it may be a word of its own (दीन beside दिन)
    and stays undecided for a reader. Anything closer than the ratio is undecided. List membership
    protects no spelling here: a list entry is evidence that the word exists, not of how it is spelled.

    ``spelling`` turns an undecided verdict about a word that a list or the engine supports into the
    level ``contested``. The spread cannot tell a misspelling that lists repeat (रुपमा beside रूपमा)
    from a word of its own (हुन् beside हुन) or from a standard spelling that is the less common one
    (विपरीत beside विपरित), so such a word is flagged and queued, and nothing is taken from it.
    """
    word = a[0]
    own = int(a[7]) or int(a[5])
    anchor, a_tg, a_docs, r_docs = v[6], int(v[11]), int(v[12]), int(v[14])
    if anchor != word:
        if a_tg >= WEAKER_MIN_TEXT_ORIGINS and a_docs >= WEAKER_RATIO * max(1, own):
            text = f"{anchor}: {a_docs} documents in {a_tg} text origins against {own} ({v[3]})"
            if int(a[11]) >= LISTS_THAT_KEEP_A_SPELLING:
                return S_UNDECIDED, "far less used than " + text + "; " + a[11] + " lists hold this spelling", "-"
            return S_WEAKER, "far less used than " + text, anchor
        return S_UNDECIDED, f"cluster of {anchor} ({v[3]})", "-"
    if own < WEAKER_RATIO * max(1, r_docs):
        return S_UNDECIDED, f"widest of its cluster, the next spelling has {r_docs} documents against {own}", "-"
    return None


def spelling(rec: Rec) -> Tuple[str, str, str]:
    """(level, evidence, target). The target is the spelling an alias would point to, or '-'."""
    a, m, v, nb = rec.a, rec.m, rec.v, rec.nb
    word = a[0]
    flag = vm.spelling_flag(m[2])
    supported = vv.is_supported(m[3], m[2], m[4] == "1", int(a[11]))
    if v is not None and v[1] == "misspelling":
        return S_MISSPELLING, v[4], v[2]
    if flag == "MISSPELT":
        return S_MISSPELLING, "rule paradigm-spelling: " + m[2] + " (standard form not attested)", "-"
    if flag == "JOINED":
        return S_JOINED, "rule written-apart: " + m[2], "-"
    if v is not None:
        if v[1] == "preferred":
            return S_PREFERRED, v[4], "-"
        if v[1] == "accepted-variant":
            return S_SECONDARY, v[4], v[2]
        if v[1] == "accepted-both":
            return S_BOTH, v[4], "-"
    broken = rule_violations(rec.ru)
    if broken:
        return S_MISSPELLING, "rule " + "+".join(broken), "-"
    if repairs.has_plain_rya(word) and word.endswith("नु"):
        # the dictionary build's rule verb-form-ra-halanta-ya: a verb is written with the eyelash र
        return S_MISSPELLING, "rule eyelash: an infinitive written with र्य (orthography_repairs: verb-form-ra-halanta-ya)", \
            repairs.with_eyelash(word)
    if repairs.has_wrong_conjunct_order(word) and not supported:
        return S_SUSPECT, "conjunct-order", repairs.with_conjunct_order_fixed(word)
    if ocr_only(a) and m[3] not in ("root-known", "form-of-known-root") and m[4] != "1":
        if rec.ocr is not None:
            table = ", an edit of the confusion table" if rec.ocr[5] == "1" else ""
            return S_SUSPECT, f"scanned text only; twin {rec.ocr[1]} ({rec.ocr[2]} against {rec.ocr[3]}; {rec.ocr[4]}{table})", "-"
        return S_OCR, "scanned text only", "-"
    leads = False
    if v is not None:   # a member of a variant cluster that no rule decided
        verdict = distribution_verdict(a, v)
        if verdict is not None and (verdict[0] == S_WEAKER or v[6] != word or not supported):
            # the widest spelling of a cluster keeps the support a list or the engine gives it
            if verdict[0] == S_UNDECIDED and supported:
                return S_CONTESTED, _support_text(m, a) + "; " + verdict[1], "-"
            return verdict
        leads = v[6] == word
    if supported:
        return S_SUPPORTED, _support_text(m, a) + ("+widest-of-its-cluster" if leads else ""), "-"
    if nb is not None:
        return S_SUSPECT, f"twin {nb[1]} ({nb[2]} against {nb[3]}; {nb[4]})", "-"
    return S_UNCHALLENGED, "-", "-"


def _support_text(m: Sequence[str], a: Sequence[str]) -> str:
    parts = []
    if m[4] == "1":
        parts.append("open-list")
    if m[3] == "form-of-known-root":
        parts.append("form-of-listed-root")
    if int(a[11]) > 0:
        parts.append("lexical-list")
    return "+".join(parts) or "root-known"


# ---------------------------------------------------------------------------------------------
# Property 5: distribution eligibility
# ---------------------------------------------------------------------------------------------

D_ELIGIBLE = "eligible"
D_UNRESOLVED = "eligible:unresolved-only"
D_RESTRICTED = "not-eligible:restricted-only"
ELIGIBLE = (D_ELIGIBLE, D_UNRESOLVED)


def distribution(a: Sequence[str]) -> str:
    """A validated word of our own selection is eligible. A word that only sources with terms
    against redistribution show would make the list an image of those sources: not eligible.
    A word that only sources with unresolved terms show is eligible and flagged."""
    return {"c": D_ELIGIBLE, "u": D_UNRESOLVED, "r": D_RESTRICTED}[a[17]]


# ---------------------------------------------------------------------------------------------
# Roots and forms, tiers
# ---------------------------------------------------------------------------------------------

K_ROOT = "root"
K_FORM = "observed-form"
K_UNANALYSED = "unanalysed"


def kind_of(m: Sequence[str], stem_band: str) -> str:
    """root, observed-form or unanalysed.

    A root is a word the engine knows as one, or a word that is the stem of several attested
    regular forms. A word the engine could not analyse is not thereby a root: it keeps the kind
    ``unanalysed``. A form of a stem outside the open list is a form only when that stem is
    itself validated; otherwise the split is a guess.
    """
    if m[3] == "root-known":
        return K_ROOT
    if m[3] == "form-of-known-root":
        return K_FORM
    if m[3] == "form-of-unknown-root" and stem_band in VALIDATED_BANDS:
        return K_FORM
    if int(m[8]) >= ROOT_MIN_FORMS:
        return K_ROOT
    return K_UNANALYSED


# Spelling levels that a strict build holds back: recognized, never offered.
DOUBTED_LEVELS = (S_CONTESTED, S_UNDECIDED)


class Scope(NamedTuple):
    """The evidence of one scope (all sources, or cleared sources) that the tier rule reads."""

    count: int
    groups: int
    per_million: float


def scopes_of(a: Sequence[str], f: Sequence[str], cleared_text_groups: int) -> Tuple[Scope, Scope]:
    """(all sources, cleared sources) from a row of ``attest.tsv`` and its row of ``freq.tsv``."""
    return (
        Scope(int(a[5]), int(a[9]) + int(a[10]), max(float(f[3]), float(f[4]))),
        Scope(int(a[6]), cleared_text_groups, max(float(f[5]), float(f[6]))),
    )


class ClearedGroups:
    """Independent text origins among the cleared sources that show a word, counted like the
    ``n_text_groups`` and ``n_list_groups`` of the attestation stage."""

    def __init__(self, sources: Sequence[vr.Source]) -> None:
        self.of = {s.index: (s.evidence, s.group_index) for s in sources
                   if s.used and s.cleared and s.evidence in ("text", "text-derived-list")}

    def count(self, a: Sequence[str]) -> int:
        if a[6] == "0":
            return 0
        seen = set()
        for s in a[3].split(","):
            hit = self.of.get(int(s))
            if hit is not None:
                seen.add(hit)
        return len(seen)


def tier_facts(word: str, m: Sequence[str], cat: Optional[Sequence[str]], n_lexical: int, scope: Scope,
               kind: str, starter: bool) -> "vt.tiers.WordFacts":
    """The facts of one word in one scope, as ``vp_tiers`` describes them. ``kind`` may be empty
    when only the word's own evidence is asked for (the first seven rules do not read the root)."""
    marks = cat[2].split(",") if cat is not None else []
    return vt.facts(
        word, listed=m[4] == "1" or n_lexical > 0, count=scope.count, groups=scope.groups,
        per_million=scope.per_million, bound_marker="bound-marker" in marks,
        strong_name=cat is not None and cat[1] == "proper-noun",
        engine_root=m[1] if kind == K_FORM else "", engine_variant=vm.spelling_flag(m[2]) == "VARIANT",
        starter=starter,
    )


def tier_for(facts: "vt.tiers.WordFacts", level: str, root_is_common: bool) -> Tuple[int, int, str, int, int]:
    """(tier, flags, rule, strict tier, strict flags) by contract C1.

    The decision is the dictionary build's (``vp_tiers``). Nothing is added to it here: the
    validity band and the spelling level are columns of their own. The strict pair is what a
    build stores when it holds back a doubted spelling (``DOUBTED_LEVELS``).
    """
    decision = vt.final(vt.first(facts), facts, root_is_common)
    tier, rule = decision
    bits = vt.low_bits(decision, facts, level == S_SECONDARY)
    held = vt.strict(tier) if level in DOUBTED_LEVELS else tier
    return tier, vt.flags(tier, bits, facts.count), rule, held, vt.flags(held, bits, facts.count)


# ---------------------------------------------------------------------------------------------
# The stage
# ---------------------------------------------------------------------------------------------

COLUMNS = (
    "word",
    "validity", "validity_band", "validity_basis",
    "spelling", "spelling_evidence", "spelling_target",
    "freq_confidence", "freq_rse", "w_all", "w_cleared",
    "pm_pooled_all", "pm_balanced_all", "pm_pooled_cleared", "pm_balanced_cleared",
    "n_sources", "n_groups", "sources", "groups", "count_all", "count_cleared", "docs", "text_groups",
    "text_groups_cleared",
    "detail_counts_all", "detail_counts_cleared", "detail_docs_all", "detail_docs_cleared",
    "n_ocr_sources", "n_groups_without_ocr",
    "distribution", "sole_source",
    "kind", "stem", "rule", "morph_status", "listed", "stem_groups", "n_forms", "generated_rule",
    "category", "marks", "name_kinds", "language",
    "ctx_n", "ctx_nepali", "ctx_left", "ctx_right", "ctx_chunks", "ctx_function",
    "rules", "variant_status", "variant_kinds", "cluster_anchor", "twin",
    "starter",
    "tier", "flags", "tier_rule", "tier_strict", "flags_strict",
    "tier_cleared", "flags_cleared", "tier_rule_cleared", "tier_cleared_strict", "flags_cleared_strict",
    "label", "label_judge",
    # the strict reading of the validity (added after the columns of run r3c, which keep their places)
    "validity_band_strict", "validity_basis_strict", "curated_docs", "curated_docs_strict",
    "spelling_alternative",
)
# The four tiers of a word: the scope of the evidence, and whether a doubted spelling is held back.
TIER_VARIANTS = {
    "all": ("tier", "flags"), "all/strict": ("tier_strict", "flags_strict"),
    "cleared": ("tier_cleared", "flags_cleared"), "cleared/strict": ("tier_cleared_strict", "flags_cleared_strict"),
}
COL = {name: i for i, name in enumerate(COLUMNS)}


def wants_stem(m: Sequence[str], word: str, band: str, basis: str, level: str) -> bool:
    """Whether the stem of this form has to be looked up: a form of a stem outside the list that has no
    evidence of its own, or a regular form whose spelling stands or falls with its listed stem."""
    if m[1] in ("-", word):
        return False
    if m[3] == "form-of-unknown-root":
        return band in VALIDATED_BANDS or (band == BAND_UNVERIFIED and basis == "no-positive-evidence-yet")
    return m[3] == "form-of-known-root" and level in (S_SUPPORTED, S_UNCHALLENGED)


def with_stem(m: Sequence[str], vrow: Sequence[str], sb: Optional[Sequence[str]]) -> Tuple[str, str, str, str]:
    """(band, basis, level, spelling evidence) of a word once the band and level of its stem are known."""
    band, basis, level, evidence = vrow[2], vrow[3], vrow[4], vrow[5]
    if sb is None:
        return band, basis, level, evidence
    if m[3] == "form-of-known-root":
        if level in (S_SUPPORTED, S_UNCHALLENGED) and sb[2] in WEAK_STEM_LEVELS:
            # the stem carries the spelling of its regular forms
            return band, basis, sb[2], f"its stem {m[1]} is {sb[2]}"
        return band, basis, level, evidence
    if sb[1] in VALIDATED_BANDS and band == BAND_UNVERIFIED and basis == "no-positive-evidence-yet" \
            and level not in UNCLEAN_LEVELS and level != S_UNDECIDED:
        # a regular form of a validated stem: the rare form of a known word is legitimate
        return BAND_VALID, "evidence:form-of-validated-stem", level, evidence
    return band, basis, level, evidence


def with_stem_strict(m: Sequence[str], band: str, basis: str, level: str, sb: Optional[Sequence[str]]) -> Tuple[str, str]:
    """(band, basis) of the strict reading once the strict band of the stem is known (``with_stem``,
    for the band alone: the spelling level is the same in both readings)."""
    if sb is None or m[3] == "form-of-known-root":
        return band, basis
    if sb[3] in VALIDATED_BANDS and band == BAND_UNVERIFIED and basis == "no-positive-evidence-yet" \
            and level not in UNCLEAN_LEVELS and level != S_UNDECIDED:
        return BAND_VALID, "evidence:form-of-validated-stem"
    return band, basis


def docs_bucket(n: int) -> str:
    return str(n) if n < 3 else "3 or more"


def run_stage(run: vc.Run, model: Optional[str] = None) -> Dict[str, object]:
    model_path = Path(model) if model else run.work / "validity-model.json"
    mdl = load_model(model_path)
    sources = vr.read(run.work / "registry.tsv")
    source_ids = {s.index: s.id for s in sources}

    curation = Curated(sources)
    curated = curation.first
    web = web_group_index(run)
    starters = vt.starter_words()
    cleared_groups = ClearedGroups(sources)
    words_with_curated_docs = write_curated_docs(run, curation)

    # Pass 1: spelling and validity of every word; (stem, word) for forms of stems outside the list
    # that have no evidence of their own yet; and the words whose own evidence makes them an entry
    # in common use, which the tier of their regular forms asks for (rule 8 of the tier rules).
    stem_sink = vc.SortSink(run.tmp, memory="300M")
    freq1 = vc.rows(run.work / "freq.tsv")
    mistakes: Dict[str, int] = {}
    cluster_decided: Dict[str, int] = {}
    web_route = {"outside_the_context_sample": 0, "in_the_sample_but_not_in_enough_nepali_sentences": 0}
    curated_docs = vc.Side(run.work / CURATED_DOCS_FILE)
    route_docs: Dict[str, Dict[str, int]] = {}      # curated route -> documents inside curated sources -> words
    sole_origin: Dict[str, Dict[str, int]] = {}     # the one curated origin of such a word -> route -> words
    readings: Dict[str, Dict[str, int]] = {}        # basis of the first reading -> what the other readings say
    with vc.Writer(run.work / "validity.tsv") as out, vc.Writer(run.work / "bands.tsv") as bands, \
            vc.Writer(run.work / "common-root-candidates.tsv") as roots_out:
        for rec in joined(run):
            f = next(freq1)
            if f[0] != rec.a[0]:
                raise RuntimeError("freq.tsv is not aligned with attest.tsv; run 'frequency' again")
            level, evidence, target = spelling(rec)
            if rec.v is not None and level in (S_WEAKER, S_CONTESTED) \
                    and vv.is_supported(rec.m[3], rec.m[2], rec.m[4] == "1", int(rec.a[11])):
                cluster_decided[level] = cluster_decided.get(level, 0) + 1
            p, band, basis, by_evidence = validity(rec, mdl, level, curated, web)
            cd = curated_docs.get(rec.a[0])
            docs_first, docs_strict = (int(cd[1]), int(cd[2])) if cd is not None else (0, 0)
            band_s, basis_s = ruled(rec, *evidence_band(
                rec, level, curated, web, curation.strict_origins(rec.a), docs_strict))
            if band in VALIDATED_BANDS:
                seen = readings.setdefault(basis, {"words": 0, "not_validated_when_only_the_documents_are_counted_"
                                                   "inside_curated_sources": 0, "not_validated_in_the_strict_reading": 0,
                                                   "valid_instead_of_high_in_the_strict_reading": 0})
                seen["words"] += 1
                if band_s not in VALIDATED_BANDS:
                    seen["not_validated_in_the_strict_reading"] += 1
                elif band_s != band:
                    seen["valid_instead_of_high_in_the_strict_reading"] += 1
                if basis in CURATED_ROUTES_MEASURED:
                    by_docs = route_docs.setdefault(basis, {})
                    bucket = docs_bucket(docs_first)
                    by_docs[bucket] = by_docs.get(bucket, 0) + 1
                    origin = next((curation.group_names[int(g)] for g in rec.a[4].split(",") if int(g) in curated), "-")
                    by_route = sole_origin.setdefault(origin, {})
                    by_route[basis] = by_route.get(basis, 0) + 1
                    if basis == "evidence:curated-documents" and ruled(rec, *evidence_band(
                            rec, level, curated, web, None, docs_first))[0] not in VALIDATED_BANDS:
                        seen["not_validated_when_only_the_documents_are_counted_inside_curated_sources"] += 1
            out.row((rec.a[0], f"{p:.3f}", band, basis, level, evidence, target, band_s, basis_s, docs_first, docs_strict))
            if band == BAND_UNVERIFIED and basis == "no-positive-evidence-yet" and level not in UNCLEAN_LEVELS \
                    and level != S_UNDECIDED and int(rec.a[7]) >= WEB_MIN_DOCS \
                    and not any(int(g) in curated for g in rec.a[4].split(",")):
                # everything the broad-web route asks for but the sentence context
                web_route["outside_the_context_sample" if rec.ctx is None
                          else "in_the_sample_but_not_in_enough_nepali_sentences"] += 1
            if band == BAND_NOT_VOCABULARY:
                key = basis + " / evidence alone would say " + by_evidence
                mistakes[key] = mistakes.get(key, 0) + 1
            if band in VALIDATED_BANDS or level in WEAK_STEM_LEVELS:
                bands.row((rec.a[0], band if band in VALIDATED_BANDS else "-", level,
                           band_s if band_s in VALIDATED_BANDS else "-"))
            looks_up_stem = wants_stem(rec.m, rec.a[0], band, basis, level)
            if looks_up_stem:
                stem_sink.row((rec.m[1], rec.a[0]))
            if level in CORRECT_LEVELS and (band in VALIDATED_BANDS or looks_up_stem):
                # band and level can still change with the stem (pass 2); the candidates are settled after it
                word = rec.a[0]
                starter = word in starters
                common = ""
                for name, scope in zip(vt.SCOPES, scopes_of(rec.a, f, cleared_groups.count(rec.a))):
                    own_facts = tier_facts(word, rec.m, rec.cat, int(rec.a[11]), scope, "", starter)
                    if vt.is_common_root(vt.first(own_facts), own_facts):
                        common += name[0]
                if common:
                    roots_out.row((word, common, band, basis, level, rec.m[3], band_s, basis_s))

    # Pass 2: the band of each such stem.
    back = vc.SortSink(run.tmp, memory="300M")
    side = vc.Side(run.work / "bands.tsv")
    for stem, bucket in vc.groups(stem_sink.sorted_rows()):
        hit = side.get(stem)
        if hit is not None:
            for _, word in bucket:
                back.row((word, hit[1], hit[2], hit[3]))
    with vc.Writer(run.work / "stem-bands.tsv") as out:
        for r in back.sorted_rows():
            out.row(r)
    # The entries in common use: a candidate of pass 1 that is still a validated word with an
    # acceptable spelling once its stem is known. Held in memory: a word at the common rate takes
    # 2.5 of a million occurrences, so the pooled rate alone allows at most 400,000 of them.
    common_roots: Dict[str, set] = {name: set() for name in vt.SCOPES}
    common_not_strict: set = set()      # entries in common use that the strict reading does not validate
    stem_side = vc.Side(run.work / "stem-bands.tsv")
    for word, common, band, basis, own_level, status, band_s, basis_s in vc.rows(run.work / "common-root-candidates.tsv"):
        sb = stem_side.get(word)
        band, _, level, _ = with_stem(("", "", "", status), (word, "", band, basis, own_level, ""), sb)
        if band in VALIDATED_BANDS and level in CORRECT_LEVELS:
            for name in vt.SCOPES:
                if name[0] in common:
                    common_roots[name].add(word)
            if with_stem_strict(("", "", "", status), band_s, basis_s, own_level, sb)[0] not in VALIDATED_BANDS:
                common_not_strict.add(word)
    (run.work / "common-root-candidates.tsv").unlink()

    # Pass 3: the research table.
    val = vc.rows(run.work / "validity.tsv")
    freq = vc.rows(run.work / "freq.tsv")
    stem_bands = vc.Side(run.work / "stem-bands.tsv")
    labels = vc.Side(run.work / "labels.tsv")
    by_band: Dict[str, int] = {}
    by_basis: Dict[str, int] = {}
    by_level: Dict[str, int] = {}
    by_dist: Dict[str, int] = {}
    by_kind: Dict[str, int] = {}
    by_tier: Dict[str, Dict[str, int]] = {v: {} for v in TIER_VARIANTS}
    by_rule: Dict[str, Dict[str, int]] = {name: {} for name in vt.SCOPES}
    doubted: Dict[str, int] = {}
    cross: Dict[str, int] = {}
    kind_band: Dict[str, int] = {}
    by_band_s: Dict[str, int] = {}
    by_basis_s: Dict[str, int] = {}
    band_moves: Dict[str, int] = {}
    basis_moves: Dict[str, int] = {}
    by_tier_s: Dict[str, Dict[str, int]] = {v: {} for v in TIER_VARIANTS}
    leaning = {"forms_whose_stem_the_strict_reading_does_not_validate": 0,
               "forms_stored_as_inflected_for_an_entry_in_common_use_that_the_strict_reading_does_not_validate": 0}
    # Rare words by route: validated words of each reading by basis and occurrences in running text.
    rare: Dict[str, Dict[str, Dict[str, int]]] = {"first": {}, "strict": {}, "first_only": {}}
    by_occurrences: Dict[str, Dict[str, int]] = {
        b: {"words": 0, "validated_first": 0, "validated_strict": 0} for b in OCCURRENCE_BUCKETS}
    by_alt: Dict[str, Dict[str, int]] = {}
    alt_kinds: Dict[str, int] = {}
    words = 0
    with vc.Writer(run.out / "research.tsv.gz") as out:
        out.row(COLUMNS)
        for rec in joined(run):
            a, m, v, nb, cat, ctx = rec.a, rec.m, rec.v, rec.nb, rec.cat, rec.ctx
            word = a[0]
            vrow = next(val)
            f = next(freq)
            if vrow[0] != word or f[0] != word:
                raise RuntimeError("validity.tsv or freq.tsv is not aligned with attest.tsv; run the stages again")
            sb = stem_bands.get(word)
            band, basis, level, level_evidence = with_stem(m, vrow, sb)
            band_s, basis_s = with_stem_strict(m, vrow[7], vrow[8], vrow[4], sb)
            validated = band in VALIDATED_BANDS
            validated_s = band_s in VALIDATED_BANDS
            kind = kind_of(m, sb[1] if sb else "") if validated else "-"
            dist = distribution(a)
            n_cleared_groups = cleared_groups.count(a)
            starter = word in starters
            tier_cols = ["-"] * 10
            if validated and level in CORRECT_LEVELS:
                for i, (name, scope) in enumerate(zip(vt.SCOPES, scopes_of(a, f, n_cleared_groups))):
                    facts = tier_facts(word, m, cat, int(a[11]), scope, kind, starter)
                    tier, fl, rule, held, held_fl = tier_for(facts, level, bool(facts.engine_root)
                                                             and facts.engine_root in common_roots[name])
                    tier_cols[5 * i: 5 * i + 5] = [vt.name(tier), str(fl), rule, vt.name(held), str(held_fl)]
                    for variant, text in ((name, vt.name(tier)), (name + "/strict", vt.name(held))):
                        by_tier[variant][text] = by_tier[variant].get(text, 0) + 1
                        if validated_s:
                            by_tier_s[variant][text] = by_tier_s[variant].get(text, 0) + 1
                    by_rule[name][rule] = by_rule[name].get(rule, 0) + 1
                    if validated_s and i == 0 and rule == vt.tiers.FORM_OF_COMMON_RULE \
                            and facts.engine_root in common_not_strict:
                        leaning["forms_stored_as_inflected_for_an_entry_in_common_use_that_the_strict_reading_"
                                "does_not_validate"] += 1
                if validated_s and kind == K_FORM and m[3] == "form-of-unknown-root" \
                        and (sb is None or sb[3] not in VALIDATED_BANDS):
                    leaning["forms_whose_stem_the_strict_reading_does_not_validate"] += 1
                if level in DOUBTED_LEVELS:
                    key = level + " / " + tier_cols[0]
                    doubted[key] = doubted.get(key, 0) + 1
            lab = labels.get(word)
            src = a[3].split(",")
            alt = alternative(level, v[3] if v else "-")
            bucket = occurrences_bucket(int(a[5]))
            out.row((
                word,
                vrow[1], band, basis,
                level, level_evidence, vrow[6],
                f[7], f[8], f[1], f[2], f[3], f[4], f[5], f[6],
                a[1], a[2], a[3], a[4], a[5], a[6], a[7], int(a[9]) + int(a[10]),
                n_cleared_groups,
                a[21], a[22], a[23], a[24], a[25], a[26],
                dist, source_ids[int(src[0])] if len(src) == 1 else "-",
                kind, m[1], m[2], m[3], m[4], m[5], m[8], m[7],
                cat[1] if cat else "-", cat[2] if cat else "-", cat[3] if cat else "-", cat[4] if cat else "-",
                ctx[1] if ctx else 0, ctx[6] if ctx else 0, ctx[2] if ctx else 0, ctx[3] if ctx else 0,
                ctx[4] if ctx else 0, ctx[5] if ctx else 0,
                rec.ru[1] if rec.ru else "-", v[1] if v else "-", v[3] if v else "-", v[6] if v else "-",
                nb[1] if nb else (rec.ocr[1] if rec.ocr else "-"),
                1 if starter else 0,
                tier_cols[0], tier_cols[1], tier_cols[2], tier_cols[3], tier_cols[4],
                tier_cols[5], tier_cols[6], tier_cols[7], tier_cols[8], tier_cols[9],
                lab[1] if lab else "-", lab[2] if lab else "-",
                band_s, basis_s, vrow[9], vrow[10],
                alt,
            ))
            words += 1
            seen = by_occurrences[bucket]
            seen["words"] += 1
            for reading, yes, route in (("first", validated, basis), ("strict", validated_s, basis_s),
                                        ("first_only", validated and not validated_s, basis)):
                if yes:
                    per = rare[reading].setdefault(route, {})
                    per[bucket] = per.get(bucket, 0) + 1
            seen["validated_first"] += validated
            seen["validated_strict"] += validated_s
            if alt != ALT_NONE:
                per = by_alt.setdefault(alt, {"words": 0, "validated_first": 0, "validated_strict": 0})
                per["words"] += 1
                per["validated_first"] += validated
                per["validated_strict"] += validated_s
                per[level] = per.get(level, 0) + 1
                if alt in (ALT_CANDIDATE, ALT_WEAKER):
                    key = alt + ": " + (v[3] if v else "-")
                    alt_kinds[key] = alt_kinds.get(key, 0) + 1
            by_band[band] = by_band.get(band, 0) + 1
            by_basis[basis] = by_basis.get(basis, 0) + 1
            by_band_s[band_s] = by_band_s.get(band_s, 0) + 1
            by_basis_s[basis_s] = by_basis_s.get(basis_s, 0) + 1
            if band_s != band:
                key = f"{band} -> {band_s}"
                band_moves[key] = band_moves.get(key, 0) + 1
                key = f"{basis} -> {basis_s}"
                basis_moves[key] = basis_moves.get(key, 0) + 1
            if validated:
                kb = kind + " / " + band
                kind_band[kb] = kind_band.get(kb, 0) + 1
            by_level[level] = by_level.get(level, 0) + 1
            by_dist[dist] = by_dist.get(dist, 0) + 1
            if validated:
                by_kind[kind] = by_kind.get(kind, 0) + 1
            key = band + " / " + level
            cross[key] = cross.get(key, 0) + 1
    stats: Dict[str, object] = {
        "words": words, "diagnostic_score_model": str(model_path),
        "evidence_cutoffs": {
            "curated_alone_min_docs": CURATED_ALONE_MIN_DOCS, "web_min_docs": WEB_MIN_DOCS,
            "web_min_nepali_sentences": WEB_MIN_NEPALI_SENTENCES, "web_min_purity": WEB_MIN_PURITY,
            "high_min_curated_origins": HIGH_MIN_CURATED, "root_min_attested_forms": ROOT_MIN_FORMS,
        },
        "curated_origin_groups": len(curated),
        "curation": curation.described(),
        "strict_reading": {
            "words_by_validity_band": dict(sorted(by_band_s.items())),
            "words_by_validity_basis": dict(sorted(by_basis_s.items())),
            "band_of_the_first_reading_to_band_of_the_strict_reading": dict(sorted(band_moves.items())),
            "basis_of_the_first_reading_to_basis_of_the_strict_reading_where_the_band_differs":
                dict(sorted(basis_moves.items())),
            "words_by_tier_variant_among_the_words_it_validates": {
                v: dict(sorted(c.items())) for v, c in by_tier_s.items()},
            "rows_that_lean_on_a_row_it_does_not_validate": leaning,
            "entries_in_common_use_it_does_not_validate": len(common_not_strict),
            "note": "the row sets, the kinds and the tiers are those of the first reading; a build that reads the "
                    "strict band keeps the rows whose validity_band_strict is high or valid",
        },
        "rare_words_by_route": {
            "occurrences": "occurrences of the word in running text of all sources (count_all); 0 is a word that "
                           "only lists hold",
            "words_by_occurrences": by_occurrences,
            "validated_words_of_the_first_reading_by_basis_and_occurrences": {
                b: dict(sorted(c.items())) for b, c in sorted(rare["first"].items())},
            "validated_words_of_the_strict_reading_by_basis_and_occurrences": {
                b: dict(sorted(c.items())) for b, c in sorted(rare["strict"].items())},
            "words_only_the_first_reading_validates_by_its_basis_and_occurrences": {
                b: dict(sorted(c.items())) for b, c in sorted(rare["first_only"].items())},
            "note": "no route asks for a number of occurrences: a word seen once is validated when a list, the "
                    "engine, a validated stem or two origins carry it, and a frequent word is not validated by its "
                    "count",
        },
        "spelling_alternatives": {
            "classes": sorted(ALTERNATIVE_CLASSES),
            "words": {k: dict(sorted(c.items())) for k, c in sorted(by_alt.items())},
            "weaker_spellings_by_the_classes_that_separate_them_from_the_widest_spelling":
                dict(sorted(alt_kinds.items(), key=lambda kv: (-kv[1], kv[0]))),
            "values": {
                ALT_ACCEPTED: "a rule accepts the spelling beside another (levels accepted-both, secondary-variant)",
                ALT_CANDIDATE: "level weaker-variant, different from the widest spelling of its cluster only in "
                               "the classes above: a candidate for an accepted alternative (older, literary or "
                               "regional spelling), not a mistake",
                ALT_WEAKER: "level weaker-variant, different in another class too (joiner, ya-e, na-nna)",
                ALT_OPEN: "no rule decides and no spelling is far ahead (levels undecided, contested)",
                ALT_MISTAKE: "a rule or the engine names the mistake (levels misspelling, joined)",
            },
            "what_would_decide": "the present evidence cannot tell an accepted alternative from an undecided pair "
                                 "or from a repeated slip: all three are a rarer spelling beside a common one. A "
                                 "rule of the grammar skill that names the pair or its class, both spellings as "
                                 "headwords of independent dictionaries compiled by people, the spelling kept "
                                 "through whole documents or by whole registers, or a reader would decide",
        },
        "curated_routes_of_the_first_reading": {
            "words_by_documents_inside_curated_sources": {
                b: dict(sorted(c.items())) for b, c in sorted(route_docs.items())},
            "words_by_their_one_curated_origin": {
                g: dict(sorted(c.items())) for g, c in sorted(sole_origin.items())},
            "note": "counted before the step that lets a form follow its stem; the curated origins and the "
                    "documents are those of the first reading",
        },
        "validated_words_of_the_first_reading_in_the_other_readings": {
            b: c for b, c in sorted(readings.items())},
        "words_with_documents_inside_curated_sources": words_with_curated_docs,
        "known_mistakes_by_what_evidence_alone_would_say": dict(sorted(mistakes.items())),
        "validated_words_by_kind_and_band": dict(sorted(kind_band.items())),
        "words_by_validity_band": dict(sorted(by_band.items())),
        "words_by_validity_basis": dict(sorted(by_basis.items())),
        "words_by_spelling_level": dict(sorted(by_level.items())),
        "words_by_distribution": dict(sorted(by_dist.items())),
        "validated_words_by_kind": dict(sorted(by_kind.items())),
        "words_by_tier": dict(sorted(by_tier["all"].items())),
        "words_by_tier_variant": {v: dict(sorted(c.items())) for v, c in by_tier.items()},
        "words_by_tier_rule": {name: dict(sorted(c.items())) for name, c in by_rule.items()},
        "doubted_spellings_by_tier": dict(sorted(doubted.items())),
        "tier_rule": {
            "decided_by": "tools/dict-pipeline/tiers.py (assign_tier, is_common_root, form_of_common_entry)",
            "common_min_per_million": vt.tiers.COMMON_MIN_PER_MILLION, "common_min_groups": vt.tiers.COMMON_MIN_GROUPS,
            "rate_read": "the larger of the pooled and the register-balanced rate of the frequency stage",
            "scopes": {"all": "every source", "cleared": "sources whose class is production or pack"},
            "strict": "a spelling at one of the doubted levels is stored as UNVERIFIED",
            "doubted_levels": list(DOUBTED_LEVELS),
            "starter_words": len(starters),
            "entries_in_common_use": {name: len(common_roots[name]) for name in vt.SCOPES},
        },
        "words_by_band_and_spelling": dict(sorted(cross.items())),
        "suspect_ratio": SUSPECT_RATIO,
        "uncurated_words_with_enough_documents_stopped_at_the_context_check": web_route,
        "list_words_whose_spelling_the_cluster_decided": dict(sorted(cluster_decided.items())),
        "weaker_variant": {"ratio_in_documents": WEAKER_RATIO, "min_text_origins_of_the_widest": WEAKER_MIN_TEXT_ORIGINS,
                           "lists_that_keep_a_spelling": LISTS_THAT_KEEP_A_SPELLING},
        "detail_registers": list(vc.DETAIL_REGISTERS),
        "correct_levels": list(CORRECT_LEVELS), "firm_levels": list(FIRM_LEVELS),
    }
    run.write_stats("properties", stats)
    return stats
