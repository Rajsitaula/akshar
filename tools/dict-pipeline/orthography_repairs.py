#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""General Unicode and orthography repair rules for the Nepali lexicon build.

Every rule here is stated over character sequences and grammar classes, never over a list of
example words. A rule produces a :class:`Repair` (the entry as found, the preferred spelling, the
kind of the alias and the rule that fired). Whether a repair is applied or only listed for a person
is decided by ``certain``:

* certain repairs replace the entry and keep the old spelling as an alias (contract C3);
* uncertain repairs change nothing; the entry is listed for review.

Rules

``eyelash``         In a verb form, र followed by halanta and य is written with the eyelash
                    (र + ् + ZWJ + य): गर्‍यो, पर्‍यौ, पुर्‍याउनु. Tatsam nouns such as कार्य and
                    सूर्य are not verb forms and are never touched.
``joiner``          Two entries that differ only in ZWJ or ZWNJ are one word. The spelling is
                    chosen by rule (the eyelash) or by clear corpus evidence; otherwise both stay.
                    Joiners are never stripped from the vocabulary as a whole.
``conjunct-order``  Consonant + halanta + य + halanta + र is a storage-order fault for
                    consonant + halanta + र + halanta + य (ट्य्राक for ट्र्याक); a य्र cluster does
                    not occur in Nepali.

Python standard library only.
"""

from __future__ import annotations

import re
import unicodedata
from typing import Callable, Dict, Iterable, List, NamedTuple, Optional, Sequence, Set, Tuple

import akd_compiler

ZWJ = "\u200d"
ZWNJ = "\u200c"
HALANTA = "\u094d"
NUKTA = "\u093c"
RA = "\u0930"
YA = "\u092f"
CHANDRABINDU = "\u0901"
ANUSVARA = "\u0902"

ALIAS_KINDS = ("misspelling", "joiner", "conjunct-order", "eyelash", "variant")

_FAKE_VOWELS: Tuple[Tuple[str, str], ...] = (
    ("अा", "आ"), ("अो", "ओ"), ("अौ", "औ"), ("अे", "ए"), ("अै", "ऐ"), ("एे", "ऐ"),
)
_CONSONANTS: Set[int] = set(range(0x0915, 0x093A)) | set(range(0x0958, 0x0960))
_LETTERS: Set[int] = set(range(0x0904, 0x093A)) | set(range(0x0958, 0x0962))
_MATRAS: Set[int] = set(range(0x093E, 0x094D)) | {0x094E, 0x094F, 0x0955, 0x0956, 0x0957, 0x0962, 0x0963}
_SIGNS: Set[int] = {0x0900, 0x0901, 0x0902, 0x0903}
_DISALLOWED: Set[int] = set(range(0x0964, 0x0971))

_CONS = "[\u0915-\u0939\u0958-\u095f]"
_PLAIN_RYA = RA + HALANTA + YA
_EYELASH_RYA = RA + HALANTA + ZWJ + YA
_ZWNJ_RYA = RA + HALANTA + ZWNJ + YA
_WRONG_ORDER_RE = re.compile("(" + _CONS + NUKTA + "?)" + HALANTA + YA + HALANTA + RA)
# Finite endings that follow a verb stem in र्: simple past and its persons.
_PAST_AFTER_RYA_RE = re.compile(_PLAIN_RYA + "(?:ो|ौ|ौँ|ौं)$")
_CONS_RE = re.compile(_CONS)
_CONFUSION_TABLE = str.maketrans({
    "\u0940": "\u093f", "\u0942": "\u0941", "\u0908": "\u0907", "\u090a": "\u0909",  # long to short i, u
    "\u0936": "\u0938", "\u0937": "\u0938",  # sibilants
    "\u0935": "\u092c",  # va to ba
    CHANDRABINDU: ANUSVARA, ZWJ: None, ZWNJ: None,
})
_NASAL_BEFORE_CONSONANT_RE = re.compile("[\u0919\u091e\u0923\u0928\u092e]" + HALANTA + "(?=" + _CONS + ")")


def lookup_form(word: str) -> str:
    """The key the keyboard looks a word up under: every ZWNJ and every ZWJ is removed, except the
    ZWJ of the eyelash (after र + halanta), which changes the spelling. The same rule as
    ``NepaliWordForms.lookupKey`` in the engine; the two must stay equal."""
    if ZWJ not in word and ZWNJ not in word:
        return word
    out: List[str] = []
    for i, ch in enumerate(word):
        if ch == ZWNJ:
            continue
        if ch == ZWJ and not (i >= 2 and word[i - 1] == HALANTA and word[i - 2] == RA):
            continue
        out.append(ch)
    return "".join(out)


def runtime_key(word: str) -> str:
    """What the engine turns ``word`` into before it searches the lexicon: its Devanagari normal
    form (``DevanagariUnicodeComposer.normalizeDevanagari``), then ``lookup_form``."""
    return lookup_form(akd_compiler.normalize_devanagari(word))


def is_reachable_key(word: str) -> bool:
    """True when a stored key equals what a lookup of that same key searches for. A key for which
    this is false is in the file and can never be found."""
    return runtime_key(word) == word


def unreachable_keys(keys: Iterable[str], limit: int = 8) -> Tuple[int, List[str]]:
    """How many of ``keys`` can never be found, and the first few of them with the joiners shown."""
    count, examples = 0, []
    for key in keys:
        if is_reachable_key(key):
            continue
        count += 1
        if len(examples) < limit:
            examples.append(key.replace(ZWJ, "<ZWJ>").replace(ZWNJ, "<ZWNJ>"))
    return count, examples


def lexicon_form(word: str) -> str:
    """The normal form of a lexicon key: the same steps as ``build_dictionaries.normalize_nepali_word``,
    then ``akd_compiler.normalize_devanagari`` and ``lookup_form``. The result is a key the engine
    can reach (``is_reachable_key``): a joiner that only changes the shape of a conjunct is not part
    of a key, because every lookup of the engine removes it."""
    w = unicodedata.normalize("NFC", word.replace("\ufeff", "").strip())
    for bad, good in _FAKE_VOWELS:
        if bad in w:
            w = w.replace(bad, good)
    if ":" in w:
        w = w.replace(":", "ः")
    w = w.strip(ZWNJ + ZWJ)
    return lookup_form(akd_compiler.normalize_devanagari(w))


def is_valid_devanagari_word(word: str) -> bool:
    """Same test as ``build_dictionaries.is_valid_devanagari_word``."""
    if not word:
        return False
    has_letter = False
    prev: Optional[int] = None
    last = len(word) - 1
    for i, ch in enumerate(word):
        cp = ord(ch)
        if cp in (0x200C, 0x200D):
            if i == 0 or i == last:
                return False
            prev = cp
            continue
        if not (0x0900 <= cp <= 0x097F) or cp in _DISALLOWED:
            return False
        if cp in _LETTERS:
            has_letter = True
        if i == 0 and (cp in _MATRAS or cp in _SIGNS or cp in (0x094D, 0x093C)):
            return False
        if cp in _MATRAS or cp == 0x094D:
            if prev not in _CONSONANTS and prev != 0x093C:
                return False
        elif cp == 0x093C:
            if prev not in _CONSONANTS:
                return False
        prev = cp
    return has_letter


def strip_joiners(word: str) -> str:
    if ZWJ in word or ZWNJ in word:
        return word.replace(ZWJ, "").replace(ZWNJ, "")
    return word


def has_misplaced_joiner(word: str) -> bool:
    """True when a joiner does not follow a halanta. Such a joiner has no effect on the letters."""
    for i, ch in enumerate(word):
        if ch in (ZWJ, ZWNJ) and (i == 0 or word[i - 1] != HALANTA):
            return True
    return False


def drop_misplaced_joiners(word: str) -> str:
    out: List[str] = []
    for ch in word:
        if ch in (ZWJ, ZWNJ) and (not out or out[-1] != HALANTA):
            continue
        out.append(ch)
    return "".join(out)


def has_plain_rya(word: str) -> bool:
    return _PLAIN_RYA in word or _ZWNJ_RYA in word


def with_eyelash(word: str) -> str:
    """Writes every र + halanta (+ ZWNJ) + य of ``word`` with the eyelash."""
    return word.replace(_ZWNJ_RYA, _EYELASH_RYA).replace(_PLAIN_RYA, _EYELASH_RYA)


def past_stem_of_rya_form(word: str) -> Optional[str]:
    """For a form ending in र्यो, र्यौ or र्यौँ: the verb stem it would belong to (ending in र्)."""
    plain = word.replace(_ZWNJ_RYA, _PLAIN_RYA)
    m = _PAST_AFTER_RYA_RE.search(plain)
    if not m:
        return None
    return plain[: m.start()] + RA + HALANTA


def starts_with_reph(word: str) -> bool:
    """True for a word that begins with र + halanta + consonant without a joiner.

    Such a र would be drawn as a reph on the next letter, which no Nepali word has at its start;
    the intended spelling is the eyelash form (र + halanta + ZWJ).
    """
    return len(word) > 2 and word[0] == RA and word[1] == HALANTA and _CONS_RE.match(word[2]) is not None


def confusion_key(word: str) -> str:
    """A key shared by spellings that differ only in the classic confusions of Nepali spelling.

    Short and long i and u, the three sibilants, ब and व, chandrabindu, anusvara and a nasal letter
    with halanta before a consonant, joiners, and a final halanta. Two words with one key are
    spelling twins: either two spellings of one word or, less often, two different words. The key
    says nothing about which of them is right.
    """
    key = _NASAL_BEFORE_CONSONANT_RE.sub(ANUSVARA, word.translate(_CONFUSION_TABLE))
    return key[:-1] if key.endswith(HALANTA) else key


def confusion_keys(word: str) -> Tuple[str, str]:
    """``confusion_key`` of the word as written and of the word without its chandrabindu.

    A left-out chandrabindu is the most frequent nasal slip, so a word and its spelling without
    the sign are twins too; an anusvara or a nasal letter is not treated as optional.
    """
    key = confusion_key(word)
    return key, (confusion_key(word.replace(CHANDRABINDU, "")) if CHANDRABINDU in word else key)


# One letter in place of another is a slip only for letters that sound alike: the aspirated and the
# plain letter of one row, and the dental and the retroflex letter of one column. Any other letter
# in the same place makes another word far more often than a slip (गरिरहेको and परिरहेको are
# forms of two verbs), so it does not make two words neighbours.
_CLOSE_LETTERS = frozenset(
    frozenset(pair) for pair in (
        "कख", "गघ", "चछ", "जझ", "टठ", "डढ", "तथ", "दध", "पफ", "बभ",   # aspiration
        "तट", "थठ", "दड", "धढ", "नण",                                  # dental and retroflex
    )
)


def is_sign(ch: str) -> bool:
    """A dependent sign: a vowel sign, the halanta, a nasal sign or the visarga."""
    return "\u0900" <= ch <= "\u0903" or "\u093a" <= ch <= "\u094f"


def within_one_edit(a: str, b: str) -> bool:
    """One inserted or left-out code point, two neighbouring ones exchanged, or one changed.

    A change counts when a sign is involved or the two letters sound alike (``_CLOSE_LETTERS``).
    """
    if a == b or abs(len(a) - len(b)) > 1:
        return False
    if len(a) > len(b):
        a, b = b, a
    i = 0
    while i < len(a) and a[i] == b[i]:
        i += 1
    if len(a) == len(b):
        if a[i:i + 2] == b[i:i + 2][::-1] and a[i + 2:] == b[i + 2:]:
            return True
        if a[i + 1:] != b[i + 1:]:
            return False
        return is_sign(a[i]) or is_sign(b[i]) or frozenset((a[i], b[i])) in _CLOSE_LETTERS
    return a[i:] == b[i + 1:]


def edit_keys(word: str) -> Set[str]:
    """The word and every string made by leaving out one code point: two words within one edit
    share a key (the reverse does not hold, so :func:`within_one_edit` decides)."""
    return {word} | {word[:i] + word[i + 1:] for i in range(len(word))}


def conjunct_keys(word: str) -> Set[str]:
    """The word with one member of a conjunct left out (a consonant with its halanta), every way."""
    out: Set[str] = set()
    for i, ch in enumerate(word):
        if ch == HALANTA:
            if i >= 1:
                out.add(word[:i - 1] + word[i + 1:])     # the consonant before the halanta
            if i + 1 < len(word):
                out.add(word[:i] + word[i + 2:])         # the consonant after it
    out.discard("")
    return out


def is_spelling_neighbour(a: str, b: str) -> bool:
    """:func:`within_one_edit`, or one word is the other with one conjunct member left out
    (two code points: a consonant and its halanta), the slip that writes three letters of a
    cluster as two."""
    if within_one_edit(a, b):
        return True
    if abs(len(a) - len(b)) != 2:
        return False
    short, long_ = (a, b) if len(a) < len(b) else (b, a)
    return short in conjunct_keys(long_)


def neighbour_keys(word: str) -> Set[str]:
    """Keys under which two spelling neighbours meet (:func:`is_spelling_neighbour` decides)."""
    return edit_keys(word) | conjunct_keys(word)


def has_wrong_conjunct_order(word: str) -> bool:
    return _WRONG_ORDER_RE.search(word) is not None


def with_conjunct_order_fixed(word: str) -> str:
    return _WRONG_ORDER_RE.sub(lambda m: m.group(1) + HALANTA + RA + HALANTA + YA, word)


class Repair(NamedTuple):
    input: str
    preferred: str
    kind: str
    rule: str
    certain: bool
    note: str = ""


def plan_repairs(
    words: Iterable[str],
    is_verb_form: Callable[[str], bool],
    is_verb_stem: Callable[[str], bool],
    evidence: Callable[[str], int],
    joiner_min_count: int = 5,
    joiner_ratio: float = 3.0,
) -> List[Repair]:
    """Plans every repair for a vocabulary. Nothing is changed here.

    ``is_verb_form(word)``  the build knows the word as a verb root or a form generated from one;
    ``is_verb_stem(stem)``  ``stem`` (ending in halanta) is a verb stem of the vocabulary;
    ``evidence(word)``      occurrences of the exact spelling in the open corpora.

    ``joiner_min_count`` and ``joiner_ratio``: a joiner twin is merged on corpus evidence only when
    the leading spelling has at least ``joiner_min_count`` occurrences and at least
    ``joiner_ratio`` times those of the other. Below that the pair is left alone and listed.
    """
    vocabulary = set(words)
    repairs: List[Repair] = []
    handled: Set[str] = set()

    def add(word: str, preferred: str, kind: str, rule: str, certain: bool, note: str = "") -> None:
        if word != preferred:
            repairs.append(Repair(word, preferred, kind, rule, certain, note))
            if certain:
                handled.add(word)

    # 1. Storage order of ्य्र.
    for word in sorted(vocabulary):
        if not has_wrong_conjunct_order(word):
            continue
        fixed = with_conjunct_order_fixed(word)
        attested = fixed in vocabulary or evidence(fixed) > 0
        add(
            word, fixed, "conjunct-order", "ya-before-ra-in-one-conjunct", attested,
            "target attested" if attested else "target not attested anywhere: listed, entry kept",
        )

    # 2. Eyelash in verb forms.
    for word in sorted(vocabulary):
        if word in handled or not has_plain_rya(word):
            continue
        fixed = with_eyelash(word)
        stem = past_stem_of_rya_form(word)
        if is_verb_form(word):
            add(word, fixed, "eyelash", "verb-form-ra-halanta-ya", True, "verb root or generated verb form")
        elif stem is not None and is_verb_stem(stem):
            add(word, fixed, "eyelash", "past-of-verb-stem-in-ra", True, "stem " + stem)
        elif fixed in vocabulary:
            add(word, fixed, "eyelash", "eyelash-twin-present", True, "the eyelash spelling is an entry")
        elif stem is not None:
            add(word, fixed, "eyelash", "past-ending-without-known-stem", False, "no verb stem " + stem)

    # 3. Joiners that follow no halanta do nothing; the same word without them is the entry.
    for word in sorted(vocabulary):
        if word in handled or not has_misplaced_joiner(word):
            continue
        add(word, drop_misplaced_joiners(word), "joiner", "joiner-not-after-halanta", True)

    # 4. Remaining joiner twins: decided by corpus evidence or left alone.
    groups: Dict[str, List[str]] = {}
    for word in vocabulary:
        if word in handled:
            continue
        groups.setdefault(strip_joiners(word), []).append(word)
    for key in sorted(groups):
        members = sorted(groups[key])
        if len(members) < 2:
            continue
        counts = {w: evidence(w) for w in members}
        ranked = sorted(members, key=lambda w: (-counts[w], w))
        lead, second = ranked[0], ranked[1]
        decided = counts[lead] >= joiner_min_count and counts[lead] >= joiner_ratio * max(counts[second], 1)
        note = ", ".join(f"{w.replace(ZWJ, '<ZWJ>').replace(ZWNJ, '<ZWNJ>')}={counts[w]}" for w in ranked)
        for other in ranked[1:]:
            add(other, lead, "joiner", "joiner-twin-corpus-evidence" if decided else "joiner-twin-undecided", decided, note)
    return repairs


def resolve_chains(repairs: Sequence[Repair]) -> Dict[str, Repair]:
    """Certain repairs keyed by input, with chains followed to the final spelling (a → b → c)."""
    direct = {r.input: r for r in repairs if r.certain}
    out: Dict[str, Repair] = {}
    for word, repair in direct.items():
        target = repair.preferred
        seen = {word}
        while target in direct and target not in seen:
            seen.add(target)
            target = direct[target].preferred
        out[word] = repair._replace(preferred=target)
    return out


def write_alias_table(path, rows: Iterable[Tuple[str, str, str]]) -> int:
    """Writes the contract C3 asset: header, then ``input<TAB>preferred<TAB>kind`` sorted by input."""
    unique = sorted(set(rows))
    seen: Set[str] = set()
    with open(path, "w", encoding="utf-8", newline="\n") as f:
        f.write("# akshar-aliases-v1\n")
        for source, preferred, kind in unique:
            if kind not in ALIAS_KINDS:
                raise ValueError("unknown alias kind: " + kind)
            if source in seen:
                raise ValueError("two preferred forms for one alias input: " + source)
            seen.add(source)
            f.write(f"{source}\t{preferred}\t{kind}\n")
    return len(unique)


def read_alias_table(path) -> List[Tuple[str, str, str]]:
    rows: List[Tuple[str, str, str]] = []
    with open(path, "r", encoding="utf-8") as f:
        header = f.readline().rstrip("\n")
        if header != "# akshar-aliases-v1":
            raise ValueError("not an alias table: " + header)
        for line in f:
            line = line.rstrip("\n")
            if not line or line.startswith("#"):
                continue
            source, preferred, kind = line.split("\t")
            rows.append((source, preferred, kind))
    return rows
