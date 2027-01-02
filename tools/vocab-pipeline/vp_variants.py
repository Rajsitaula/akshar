#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Stage 6: spelling variants.

Words are put in one cluster when they differ only by a known variation: vowel length, the nasal
sign, श/ष/स, ब/व, न/ण, the final halanta, य/ए, joiners. A cluster is a list of candidates and
nothing more. Two members are the same word only when a rule says so:

* the morphology engine reads one member as a standard form and the other as a known mistake or
  an accepted alternative of the same form of the same root;
* a rule of ``vp_rules`` is violated by one member and passed by the other, and that is their
  only difference;
* the grammar skill lists the pair as two accepted spellings (both stay, none is preferred).

Every other member is ``undecided``: nothing is preferred and nothing is merged, because similar
forms can be different words (दियो and दीयो, फेरि and फेरी). Counts never decide.
"""

from __future__ import annotations

import functools
import re
from typing import Callable, Dict, Iterator, List, NamedTuple, Optional, Sequence, Tuple

import vp_attest
import vp_common as vc
import vp_morph as vm
import vp_rules as vrules

VIRAMA = "\u094d"
ZWJ = "\u200d"
ZWNJ = "\u200c"

# ---------------------------------------------------------------------------------------------
# Folding: each feature is one function; the key applies all of them.
# ---------------------------------------------------------------------------------------------

_JOINERS = re.compile(f"[{ZWJ}{ZWNJ}]")
_LENGTH = str.maketrans({"ी": "ि", "ू": "ु", "ई": "इ", "ऊ": "उ"})
_NASAL_CONS = re.compile(f"[ङञणनम]{VIRAMA}(?=[कखगघचछजझटठडढतथदधपफबभ])")
_SIBILANT = str.maketrans({"श": "स", "ष": "स"})
_BA_VA = str.maketrans({"व": "ब"})
_NA_NNA = str.maketrans({"ण": "न"})
_YA_E = re.compile(f"(?<!{VIRAMA})य([ेिी])")
_YA_MAP = {"े": "ए", "ि": "इ", "ी": "ई"}


def _nasal(w: str) -> str:
    return _NASAL_CONS.sub("ं", w.replace("ँ", "ं"))


def _halanta(w: str) -> str:
    return w[:-1] if w.endswith(VIRAMA) else w


FEATURES: Tuple[Tuple[str, Callable[[str], str]], ...] = (
    ("joiner", lambda w: _JOINERS.sub("", w)),
    ("ya-e", lambda w: _YA_E.sub(lambda m: _YA_MAP[m.group(1)], w)),
    ("nasal", _nasal),
    ("vowel-length", lambda w: w.translate(_LENGTH)),
    ("sibilant", lambda w: w.translate(_SIBILANT)),
    ("ba-va", lambda w: w.translate(_BA_VA)),
    ("na-nna", lambda w: w.translate(_NA_NNA)),
    ("final-halanta", _halanta),
)
FEATURE_NAMES = tuple(name for name, _ in FEATURES)


def fold(word: str, skip: str = "") -> str:
    """The cluster key; ``skip`` leaves one feature out."""
    for name, fn in FEATURES:
        if name != skip:
            word = fn(word)
    return word


@functools.lru_cache(maxsize=8192)
def _folds_without(word: str) -> Tuple[str, ...]:
    """The fold of ``word`` with each feature left out in turn (cached: clusters ask many times).

    A feature that changes nothing on the way cannot matter, so only the others are folded again.
    """
    before: List[str] = []
    active: List[int] = []
    cur = word
    for i, (_, fn) in enumerate(FEATURES):
        before.append(cur)
        nxt = fn(cur)
        if nxt != cur:
            active.append(i)
        cur = nxt
    out = [cur] * len(FEATURES)
    for i in active:
        w = before[i]
        for _, fn in FEATURES[i + 1:]:
            w = fn(w)
        out[i] = w
    return tuple(out)


def kinds(a: str, b: str) -> Tuple[str, ...]:
    """The features by which two words of one cluster differ."""
    if a == b:
        return ()
    fa, fb = _folds_without(a), _folds_without(b)
    return tuple(name for i, name in enumerate(FEATURE_NAMES) if fa[i] != fb[i])


# ---------------------------------------------------------------------------------------------
# Pairs the grammar skill accepts in both spellings (varnavinyas.md section 6, SKILL.md section 5)
# ---------------------------------------------------------------------------------------------

ACCEPTED_PAIRS_TEXT = """
ठूलो/ठुलो मीठो/मिठो धूलो/धुलो रूख/रुख दूध/दुध बूढो/बुढो ठीक/ठिक बीच/बिच झूटो/झुटो
बीस/बिस चालीस/चालिस पच्चीस/पच्चिस उन्नाईस/उन्नाइस
स्कुल/स्कूल कानुन/कानून गरिब/गरीब जागिर/जागीर बन्दुक/बन्दूक तरिका/तरीका सहर/शहर
अण्डा/अन्डा झण्डा/झन्डा गुण्डा/गुन्डा एजेण्ट/एजेन्ट पोष्ट/पोस्ट रजिष्ट्रार/रजिस्ट्रार
पढुञ्जेल/पढुन्जेल लिम्बू/लिम्बु थारू/थारु भाञ्जा/भान्जा इञ्जिनियर/इन्जिनियर सेयर/शेयर
अंक/अङ्क संघ/सङ्घ संज्ञा/सञ्ज्ञा सधैं/सधैँ कहीं/कहीँ
"""
ACCEPTED_PAIRS = frozenset(frozenset(p.split("/")) for p in ACCEPTED_PAIRS_TEXT.split())
ACCEPTED_CITE = "varnavinyas.md section 6 (दुवै रूप चल्ने शब्द); SKILL.md section 5"

_KAVARGA_A = re.compile("ं(?=[कखगघ])")
_KAVARGA_B = re.compile(f"ङ{VIRAMA}(?=[कखगघ])")
_FINAL_UPPER = re.compile("([िीेैोौ])[ँं]$")


def accepted_both(a: str, b: str) -> Optional[str]:
    """The citation when the skill accepts both spellings, else ``None``."""
    if frozenset((a, b)) in ACCEPTED_PAIRS:
        return ACCEPTED_CITE
    # अंक/अङ्क, संघ/सङ्घ: before the क class both the anusvara and ङ् are in use.
    if _KAVARGA_B.sub("ं", a) == _KAVARGA_B.sub("ं", b) and (_KAVARGA_A.search(a) or _KAVARGA_A.search(b)):
        return "SKILL.md section 5 (कवर्गअघि अंक/अङ्क, संघ/सङ्घ दुवै रूप)"
    # सधैं/सधैँ, कहीं/कहीँ, गर्छौं/गर्छौँ: a final nasal sign over an upper vowel sign.
    if a[:-1] == b[:-1] and _FINAL_UPPER.search(a) and _FINAL_UPPER.search(b):
        return "SKILL.md section 5 (सधैं/सधैँ, कहीं/कहीँ, गर्छौं/गर्छौँ)"
    return None


# ---------------------------------------------------------------------------------------------
# Decisions inside one cluster
# ---------------------------------------------------------------------------------------------


class Member(NamedTuple):
    word: str
    groups: int
    count: int
    status: str     # morphology status
    rule: str       # morphology rule-id
    stem: str
    listed: bool
    tgroups: int = 0    # independent origin groups that show the spelling in running text
    docs: int = 0       # documents (or lines) that show it
    lexical: int = 0    # independent lists compiled by people that hold it


def spread(m: "Member") -> Tuple[int, int, int]:
    """How widely a spelling is used: independent text origins first, then documents, then occurrences.
    It ranks the spellings of a cluster for a reader and for the distribution check; it is never by
    itself a statement that the widest spelling is the correct one."""
    return (m.tgroups, m.docs if m.docs else m.count, m.count)


class Decision(NamedTuple):
    word: str
    status: str     # preferred, misspelling, accepted-variant, accepted-both, undecided
    target: str     # the preferred form for misspelling and accepted-variant; the partner for accepted-both
    kinds: str      # features that differ from the target, or from the cluster's anchor when undecided
    rule: str       # citation of the deciding rule, '-' when undecided
    size: int       # members in the cluster
    anchor: str     # member with the widest spread (evidence for a reader, not a preference)


STATUS_RANK = {"misspelling": 4, "accepted-variant": 3, "preferred": 2, "accepted-both": 1, "undecided": 0}
ENGINE_CITE = "morphology engine: {rule} (kriya-vakya.md sections 1-2; varnavinyas.md sections 1 ga, 2, 4; SKILL.md section 8)"
YA_E_CITE = "varnavinyas.md section 3 (ए र य: गए, गयो, गएछ, आएर)"
PAIR_RULES = ("plural-haru", "nasal-class", "halanta-listed", "candrabindu-place")
# A rule whose loser is still an established spelling stays valid as a secondary variant.
SOFT_RULES = ("halanta-listed",)


def _is_standard_form(m: Member) -> bool:
    return m.status in ("form-of-known-root", "root-known") and vm.spelling_flag(m.rule) in ("STANDARD", "")


def decide(members: Sequence[Member]) -> List[Decision]:
    """One decision per member of a cluster (two or more words with the same fold key)."""
    n = len(members)
    anchor = max(members, key=lambda m: (spread(m), m.groups, m.listed, m.word)).word
    best: Dict[str, Decision] = {}

    def put(d: Decision) -> None:
        old = best.get(d.word)
        if old is None or STATUS_RANK[d.status] > STATUS_RANK[old.status]:
            best[d.word] = d

    by_cell: Dict[Tuple[str, str], List[Member]] = {}
    for m in members:
        if m.stem != "-" and m.rule != "-":
            by_cell.setdefault((m.stem, vm.rule_base(m.rule)), []).append(m)

    # 1. the engine: a mistake or an alternative next to the standard form of the same cell
    for cell in by_cell.values():
        standard = [m for m in cell if vm.spelling_flag(m.rule) == "STANDARD" and m.status == "form-of-known-root"]
        if len(standard) != 1:
            continue
        good = standard[0]
        for m in cell:
            flag = vm.spelling_flag(m.rule)
            if flag in ("MISSPELT", "VARIANT"):
                status = "misspelling" if flag == "MISSPELT" else "accepted-variant"
                put(Decision(m.word, status, good.word, ",".join(kinds(m.word, good.word)), ENGINE_CITE.format(rule=m.rule), n, anchor))
                put(Decision(good.word, "preferred", good.word, "", ENGINE_CITE.format(rule=good.rule), n, anchor))

    if n <= 64:
        words = {m.word: m for m in members}
        # 2. a rule of the skill that one member violates and its twin passes
        for m in members:
            for rid in PAIR_RULES:
                fn = next(r for r in vrules.RULES if r.id == rid)
                if fn.fn(m.word, m.rule, m.status) != vrules.VIOLATES:
                    continue
                twins = [o for o in members if o.word != m.word and fn.fn(o.word, o.rule, o.status) == vrules.PASS
                         and len(kinds(m.word, o.word)) == 1]
                if len(twins) == 1:
                    cite = f"rule {rid}: {fn.cite}"
                    status = "accepted-variant" if rid in SOFT_RULES else "misspelling"
                    put(Decision(m.word, status, twins[0].word, ",".join(kinds(m.word, twins[0].word)), cite, n, anchor))
                    put(Decision(twins[0].word, "preferred", twins[0].word, "", cite, n, anchor))
        # 3. य for ए in a verb form whose ए spelling is the standard form of a listed verb
        for m in members:
            if m.word in best or _is_standard_form(m):
                continue
            for o in members:
                if o.word != m.word and kinds(m.word, o.word) == ("ya-e",) and "य" in m.word and o.rule.startswith("VERB") \
                        and vm.spelling_flag(o.rule) == "STANDARD" and o.status == "form-of-known-root":
                    put(Decision(m.word, "accepted-variant", o.word, "ya-e", YA_E_CITE, n, anchor))
                    put(Decision(o.word, "preferred", o.word, "", YA_E_CITE, n, anchor))
                    break
        # 4. pairs the skill accepts in both spellings
        ordered = sorted(words)
        for i, a in enumerate(ordered):
            for b in ordered[i + 1:]:
                cite = accepted_both(a, b)
                if cite:
                    k = ",".join(kinds(a, b))
                    put(Decision(a, "accepted-both", b, k, cite, n, anchor))
                    put(Decision(b, "accepted-both", a, k, cite, n, anchor))

    out: List[Decision] = []
    for m in members:
        d = best.get(m.word)
        if d is None:
            other = anchor if m.word != anchor else max((x for x in members if x.word != anchor),
                                                        key=lambda x: (spread(x), x.groups, x.word)).word
            d = Decision(m.word, "undecided", "-", ",".join(kinds(m.word, other)), "-", n, anchor)
        out.append(d)
    return out


COLUMNS = ("word", "variant_status", "variant_target", "variant_kinds", "variant_rule", "cluster_size", "cluster_anchor",
           "cluster_key", "anchor_count", "anchor_supported", "runner_up_count",
           "anchor_text_groups", "anchor_docs", "runner_up_text_groups", "runner_up_docs", "anchor_lexical")
KEY_COLUMNS = ("key", "word", "groups", "count", "status", "rule", "stem", "listed", "lexical", "text_groups", "docs")


def is_supported(status: str, rule: str, listed: bool, n_lexical: int) -> bool:
    """Support for a spelling that does not come from counting it: the open list, a standard form
    of a listed root, or a list compiled by people. A known mistake of the engine is never supported."""
    if vm.spelling_flag(rule) in ("MISSPELT", "JOINED"):
        return False
    return listed or status in ("root-known", "form-of-known-root") or n_lexical > 0


def key_row(a: Sequence[str], m: Sequence[str]) -> Tuple[object, ...]:
    """One row of the key table from an attestation row and its morphology row."""
    groups = "0" if vp_attest.spoken_only(a) else a[2]     # as-spoken forms never decide which spelling is the widest
    return (fold(a[0]), a[0], groups, a[5], m[3], m[2], m[1], m[4], a[11], a[9], a[7])


def _members(run: vc.Run) -> Iterator[Tuple[object, ...]]:
    """A key row for every word: the attestation and morphology tables read in step."""
    morph = vc.rows(run.work / "morph.tsv")
    for a in vc.rows(run.work / "attest.tsv"):
        m = next(morph)
        if m[0] != a[0]:
            raise RuntimeError("attest.tsv and morph.tsv are not aligned; run 'morph' again")
        yield key_row(a, m)


def member_of(r: Sequence[str]) -> Member:
    return Member(r[1], int(r[2]), int(r[3]), r[4], r[5], r[6], r[7] == "1", int(r[9]), int(r[10]), int(r[8]))


def cluster_rows(key: str, bucket: Sequence[Sequence[str]]) -> Tuple[List[Tuple[object, ...]], List[Decision], List[Member]]:
    """The rows of ``variants.tsv`` for one cluster (two or more key rows with the same key)."""
    members = [member_of(r) for r in bucket]
    decisions = decide(members)
    anchor = next(m for m in members if m.word == decisions[0].anchor)
    anchor_ok = 1 if is_supported(anchor.status, anchor.rule, anchor.listed, anchor.lexical) else 0
    others = [m for m in members if m.word != anchor.word]
    runner = max(others, key=lambda m: (spread(m), m.word))
    runner_up = max(m.count for m in others)
    rows = [(d.word, d.status, d.target, d.kinds or "-", d.rule, d.size, d.anchor, key, anchor.count, anchor_ok,
             runner_up, anchor.tgroups, spread(anchor)[1], runner.tgroups, spread(runner)[1], anchor.lexical)
            for d in decisions]
    return rows, decisions, members


def run_stage(run: vc.Run) -> Dict[str, object]:
    sink = vc.SortSink(run.tmp, memory="500M", stable=False)
    words = 0
    for row in _members(run):
        sink.row(row)
        words += 1
    back = vc.SortSink(run.tmp, memory="300M")
    clusters = clustered_words = 0
    by_status: Dict[str, int] = {}
    cluster_kinds: Dict[str, int] = {}
    cluster_decided: Dict[str, int] = {}
    size_hist: Dict[str, int] = {}
    unresolved: List[Tuple[str, str, str]] = []
    # The key table is kept: adding one source to a finished run joins the new words against it.
    with vc.Writer(run.work / "variants.keys.tsv") as keys_out:
        for key, bucket in vc.groups(_tee(sink.sorted_rows(), keys_out)):
            if len(bucket) < 2:
                r = bucket[0]
                if vm.spelling_flag(r[5]) in ("MISSPELT", "VARIANT"):
                    unresolved.append((r[6] + "|" + vm.rule_base(r[5]), r[1], r[5]))
                continue
            rows, decisions, members = cluster_rows(key, bucket)
            clusters += 1
            clustered_words += len(members)
            size = "2" if len(members) == 2 else "3-4" if len(members) <= 4 else "5-16" if len(members) <= 16 else "17+"
            size_hist[size] = size_hist.get(size, 0) + 1
            ck = set()
            decided = False
            for row, d, m in zip(rows, decisions, members):
                back.row(row)
                by_status[d.status] = by_status.get(d.status, 0) + 1
                ck.update(k for k in d.kinds.split(",") if k)
                decided = decided or d.status != "undecided"
                if d.status == "undecided" and vm.spelling_flag(m.rule) in ("MISSPELT", "VARIANT"):
                    unresolved.append((m.stem + "|" + vm.rule_base(m.rule), m.word, m.rule))
            name = "+".join(sorted(ck)) or "none"
            cluster_kinds[name] = cluster_kinds.get(name, 0) + 1
            if decided:
                cluster_decided[name] = cluster_decided.get(name, 0) + 1
    with vc.Writer(run.work / "variants.tsv") as out:
        for r in back.sorted_rows():
            out.row(r)
    with vc.Writer(run.work / "variants-engine-unresolved.tsv") as out:
        for row in sorted(unresolved):
            out.row(row)
    top = sorted(cluster_kinds.items(), key=lambda kv: (-kv[1], kv[0]))
    stats: Dict[str, object] = {
        "words": words, "clusters": clusters, "words_in_clusters": clustered_words,
        "clusters_by_size": dict(sorted(size_hist.items())),
        "members_by_status": dict(sorted(by_status.items())),
        "clusters_by_kind": dict(top[:40]),
        "clusters_with_a_rule_decision_by_kind": {k: cluster_decided.get(k, 0) for k, _ in top[:40]},
        "clusters_with_a_rule_decision": sum(cluster_decided.values()),
        "engine_flagged_words_without_a_twin_in_their_cluster": len(unresolved),
        "features": list(FEATURE_NAMES),
    }
    run.write_stats("variants", stats)
    return stats


def _tee(rows: Iterator[List[str]], out: vc.Writer) -> Iterator[List[str]]:
    for r in rows:
        out.row(r)
        yield r
