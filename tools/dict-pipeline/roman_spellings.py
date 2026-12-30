#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Words the lexicon lacks, and the Roman spellings that lead to a word its letters do not give.

The engine reads `sathi` as साथी by sound. It cannot read `stadium` as स्टेडियम or `messi` as मेस्सी
that way: loanwords and names keep the spelling of their own language. This tool takes such pairs
from open data and writes two lists of the base pack:

    admitted_modern.tsv.gz   words (stems, no inflected forms) the lexicon lacks
    roman_spellings.tsv.gz   roman<TAB>word<TAB>sources, only where the engine alone misses the word

Three steps; the engine (Kotlin) answers the second:

    python3 tools/dict-pipeline/roman_spellings.py select --raw DIR --validated FILE --context FILE --pairs PAIRS
    (build the lexicon with the new words, then) AksharBenchmarkCli roman-rank --pairs PAIRS --out RANKS
    python3 tools/dict-pipeline/roman_spellings.py finish --pairs PAIRS --ranks RANKS

Then build again: build_dictionaries.py writes akshar_ne_roman_v1.tsv next to the lexicon.

`--raw` holds the downloads: `aksharantar-nep/nep.zip` (only its train part is read),
`ne-en-label.csv` and `ne-en-mul.csv` (Wikidata labels), `gh-nepali-transliteration/names.json`.
`--validated` is the project's table of checked words (docs/linguistics/VOCABULARY_PIPELINE.md). It is
used to refuse words, never as the source of one: each word is shown by an open source above.
`--context` counts the Nepali and Hindi sentences a word stands in (tools/vocab-pipeline/vp_context.py);
it too only refuses words.
"""
from __future__ import annotations

import argparse
import collections
import csv
import functools
import gzip
import io
import json
import re
import sys
import unicodedata
import zipfile
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import akd_compiler  # noqa: E402
import audit_lexicon  # noqa: E402
import orthography_repairs as ortho  # noqa: E402

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "scripts" / "ci"))
import check_private_corpus as guard  # noqa: E402

ROOT = Path(__file__).resolve().parents[2]
BASE = Path(__file__).resolve().parent / "sources/packs/base"
LEXICON = ROOT / "app/src/main/assets/ime/dict/ne_NP/akshar_ne_v1.tsv"
MIN_COUNT, MIN_COUNT_ROOT, MIN_COUNT_OTHER, MIN_GROUPS = 20, 50, 200, 3
MIN_SAME, MIN_SAME_LABEL = 0.65, 0.75
SHORT_LINKS, SHORT_COUNT = 10, 2000
PACK_FILE = "roman_spellings.tsv.gz"
WORDS_FILE = "admitted_modern.tsv.gz"
ENGINE_PLACES = 2
MAX_WORDS = 3
ENDINGS = tuple(sorted((
    "ले", "मा", "को", "का", "की", "लाई", "बाट", "सँग", "संग", "देखि", "सम्म", "हरू", "हरु", "तिर", "भित्र", "नै", "मै", "कै",
    "सहित", "समेत", "लगायत", "अन्तर्गत", "विरुद्ध", "स्थित", "पछि", "अघि", "अनुसार", "निकट", "द्वय", "मात्र", "माथि", "पनि",
    "बारे", "सम्बन्धी", "मध्ये", "प्रति", "समक्ष", "तर्फ", "द्वारा", "साथ", "चाहिँ", "मार्फत", "मात्रै", "भन्दा", "बाहेक", "भर",
    "बमोजिम", "जस्तो", "जस्ता", "जस्तै", "बीच", "ताका", "वटा", "सँगै", "हरूले", "हरूको", "हरूका", "हरूलाई", "हरूमा",
), key=len, reverse=True))
# Traces of a broken font conversion (अन्र्तराष्ट्रिय, फस्र्योट) and of Hindi (पौधे is not caught, रोगजनकों is).
BROKEN = re.compile(r"्र्(?!य)|[^टडकगपबफतद]्र्य|व्र(?![तजण])|द्धार|[^ह]ों$|ॉ|ऑ|ॅ|[क-ह]़|ियाँ$|ः$|(?:ेगा|ेगी|ेंगे|में)$")
# The sources are Nepali by label, and their text holds some Hindi. Words both languages use stay.
HINDI = frozenset(root + ending for root in (
    "मिल बोल चल जा हो रह दे ले आ सक कह कर देख लग बन सुन पढ लिख खा सोच समझ मान जान पा बैठ रख निकल मार पूछ सीख भूल").split()
    for ending in "ता ती ते ना ने नी कर ो ें ेगा ेगी ेंगे एगा एगी ूं ूँ".split()) | frozenset(
    "कहीं यहीं वहीं जहीं आपके उन्होंने इन्होंने जिसके जिसकी जिसका इस्तेमाल चूहों मोहब्बतें हुआ हूँ कैसा जैसा जैसी वैसा तेरे तेरा मेरी "
    "तुम पौधे पौधा चौथे खेलो चाहो घोडे कयौं".split())
HINDI_SENTENCES = 2
# A nasal sign left out (आउदै for आउँदै, गरेझै for गरेझैं, महिनौ for महिनौं), or a halanta (रहयौ for रह्यौ).
UNFINISHED = re.compile(
    "[^्ँं]दै(?:$|न|छ)|ाउद(?:ै|ा|ो|छ|ि)|(?:झै|संगै|सिंगै)$|(?:महिन|घण्ट|दर्जन|सय|वर्ष|हजार|लाख)ौ$|[क-ह]यौ$")
# Read by hand: fragments, slips, and Hindi words that the counts above let through.
REFUSED = frozenset(
    "म्याटल्याब माई बिच कर्ट कार्थक पुलसी न्योचित हम नक नको होवे दौ दौसा त्रि प्र क्ल स्नो ध्यू नउ बब रक यौटै ओटै अनैकौ मृतु धैरे धैरै गैरे "
    "घैँटो घैटो जिटां सैयौं कोसौं बेटि बोंनी बुरा बुरे बचा मोरा मोरी मोरे मारा टे पे मे था खो लो कौर अलौ हैसे तिते".split())
# Never offered from a spelling table.
EXPLICIT = re.compile(r"porn|xvideo|xnxx|xhamster|sex|fuck")

_CLASS = {}
for letters, sound in (("कखक़", "K"), ("गघ", "G"), ("चछजझ", "C"), ("टठतथ", "T"), ("डढदध", "D"), ("नणङञंँ", "N"), ("प", "P"),
                       ("फ", "F"), ("बभव", "B"), ("म", "M"), ("र", "R"), ("ल", "L"), ("सशष", "S"), ("ऋृ", "R")):
    for letter in letters:
        _CLASS[letter] = sound
_LATIN = (("tion", "SN"), ("sch", "S"), ("ck", "K"), ("ph", "F"), ("sh", "S"), ("ch", "C"), ("gh", "G"), ("x", "KS"), ("q", "K"),
          ("c", "K"), ("k", "K"), ("g", "G"), ("j", "C"), ("z", "C"), ("t", "T"), ("d", "D"), ("n", "N"), ("p", "P"), ("f", "F"),
          ("b", "B"), ("v", "B"), ("w", "B"), ("m", "M"), ("r", "R"), ("l", "L"), ("s", "S"))
_NEAR = {frozenset(p) for p in ("CS", "CG", "KS", "KC", "TD", "PF", "KG", "TC", "TS", "FB", "MN", "PB", "DC")}


def sounds(text: str) -> str:
    if text.isascii():
        out, i = "", 0
        while i < len(text):
            for part, sound in _LATIN:
                if text.startswith(part, i):
                    out += sound
                    i += len(part)
                    break
            else:
                i += 1
    else:
        out = "".join(_CLASS.get(c, "") for c in text.replace("क्स", "कस"))
    return re.sub(r"(.)\1+", r"\1", out)


def same_sounds(roman: str, word: str) -> float:
    """1.0 when the consonants agree. A translation (`communism`, साम्यवाद) comes out low."""
    a, b = sounds(roman), sounds(word)
    row = list(range(len(b) + 1))
    for i, x in enumerate(a, 1):
        last, row[0] = row[0], i
        for j, y in enumerate(b, 1):
            cost = 0 if x == y else 0.35 if frozenset((x, y)) in _NEAR else 1.2
            drop = 0.5 if x in "NBR" else 1.2
            skip = 0.5 if y in "NBR" else 1.2
            last, row[j] = row[j], min(last + cost, row[j] + drop, row[j - 1] + skip)
    return 1 - row[-1] / max(len(a), len(b), 1)


def letters(word: str) -> int:
    return sum("क" <= c <= "ह" or "अ" <= c <= "औ" for c in word)


def plain(text: str) -> str:
    return "".join(c for c in unicodedata.normalize("NFD", text) if not unicodedata.combining(c)).lower()


def usable(roman: str, word: str) -> bool:
    return roman.isascii() and roman.isalpha() and 3 <= len(roman) <= 24 and 2 <= len(word) <= 30 and \
        not EXPLICIT.search(roman)


def pairs(raw: Path):
    """(roman, word, source, links) from every source."""
    with zipfile.ZipFile(raw / "aksharantar-nep/nep.zip") as z:
        for line in z.open("nep_train.json"):
            row = json.loads(line)
            yield row["english word"].lower(), row["native word"], "aksharantar", 0
    for name in ("ne-en-label.csv", "ne-en-mul.csv"):
        with open(raw / name, encoding="utf-8", newline="") as f:
            for row in csv.DictReader(f):
                if ":" in row["en"] or ":" in row["ne"]:
                    continue
                en = re.findall(r"[a-z]+", plain(row["en"]).replace("'", ""))
                ne = re.findall(r"[\u0900-\u0963\u0970-\u097f\u200d]+", row["ne"])
                if en and len(en) == len(ne):
                    for a, b in zip(en, ne):
                        yield a, b, "wikidata", int(row["s"] or 0)
    for row in json.loads((raw / "gh-nepali-transliteration/names.json").read_text("utf-8")):
        for roman in row["roman"]:
            yield roman.lower(), row["devanagari"], "nepali_transliteration", 0


def select(raw: Path, validated: Path, context: Path, out: Path) -> None:
    lexicon = {line.split("\t")[0] for line in LEXICON.read_text("utf-8").splitlines() if line[0] != "#"}
    if (BASE / WORDS_FILE).is_file():  # what an earlier run of this tool added is decided again
        with gzip.open(BASE / WORDS_FILE, "rt", encoding="utf-8") as f:
            lexicon -= {line.split("\t")[0] for line in f if line[0] != "#"}
    checked: dict[str, tuple[str, bool, int]] = {}
    known_strings = set()
    with gzip.open(validated, "rt", encoding="utf-8") as f:
        index = {k: i for i, k in enumerate(f.readline().rstrip("\n").split("\t"))}
        for line in f:
            row = line.rstrip("\n").split("\t")
            known_strings.add(row[0])
            if row[index["suggestion"]] == "yes" and row[index["distribution"]] == "eligible":
                kind, count, groups = row[index["stored"]].split(":")[0], int(row[index["count_all"]]), int(row[index["n_groups"]])
                # A spelling another source confirms needs little; one that nothing contradicts needs several sources.
                strong = count >= MIN_COUNT if row[index["spelling"]] == "supported" else \
                    groups >= MIN_GROUPS and count >= (MIN_COUNT_ROOT if kind == "root" else MIN_COUNT_OTHER)
                checked[row[0]] = (kind, strong, count)
    hindi = set()
    with open(context, encoding="utf-8") as f:  # vp_context.COLUMNS
        for line in f:
            cols = line.split("\t", 9)
            if int(cols[7]) >= HINDI_SENTENCES and int(cols[7]) * 2 >= int(cols[6]):
                hindi.add(cols[0])
    twins = {ortho.confusion_key(word) for word in lexicon}
    nasals = str.maketrans("", "", "ँं")
    bare = {key.translate(nasals) for key in twins}
    # What the repository guard refuses is not taken either. Without a local list nothing is refused.
    refused = [needle for _, needle, _ in guard.load_identifiers().entries]

    def is_refused(word: str) -> bool:
        forms = guard.fold(word) + "\n" + akd_compiler.romanize(word)  # both are stored in the lexicon file
        return any(needle in forms for needle in refused)

    read: dict[tuple[str, str], list] = {}
    by_word = collections.defaultdict(lambda: [set(), 0, 0])
    form = functools.lru_cache(maxsize=None)(ortho.lexicon_form)
    for roman, word, source, links in pairs(raw):
        word = form(word)
        if not usable(roman, word):
            continue
        for entry in (read.setdefault((roman, word), [set(), 0, 0]), by_word[word]):
            entry[0].add(source)
            entry[1] = max(entry[1], links)
            entry[2] += 1

    def inflected(word: str) -> bool:
        return any(word.endswith(e) and len(word) - len(e) >= 2 and
                   (word[:-len(e)] in lexicon or word[:-len(e)] in known_strings or word[:-len(e)] in by_word)
                   for e in ENDINGS)

    why = collections.Counter()
    old, new = set(), {}
    for word, (sources, links, times) in by_word.items():
        kind, strong, count = checked.get(word, ("", False, 0))
        named = "wikidata" in sources and (links >= 5 or (times >= 2 and links >= 1)) or \
            "nepali_transliteration" in sources
        if word not in lexicon and not named and not kind:
            why["not in the checked words"] += 1
        elif kind == "form" or inflected(word):
            why["inflected form"] += 1
        elif word in lexicon:
            old.add(word)
        elif BROKEN.search(word) or not ortho.is_valid_devanagari_word(word) or ortho.starts_with_reph(word):
            why["spelling"] += 1
        elif word in REFUSED or UNFINISHED.search(word):
            why["read by hand, or a sign left out"] += 1
        elif word in HINDI or word in hindi or audit_lexicon.foreign_indicators(word):
            why["Hindi"] += 1
        elif ortho.confusion_key(word) in twins or (
            links < SHORT_LINKS and ortho.confusion_key(word).translate(nasals) in bare
        ):
            why["another spelling of an entry"] += 1
        elif letters(word) <= 2 and links < SHORT_LINKS and not (strong and kind == "root" and count >= SHORT_COUNT):
            why["short and little known"] += 1
        elif not named and not strong:
            why["too little evidence"] += 1
        elif word not in checked and word in known_strings:
            why["checked and doubted"] += 1
        elif is_refused(word):
            why["refused by the repository guard"] += 1
        else:
            new[word] = (links, count)
    best = {}
    for word, weight in new.items():
        key = ortho.confusion_key(word)
        best[key] = max(best.get(key, (-1, -1, "")), (weight[1], weight[0], word))
    why["another spelling of a new word"] = len(new) - len(best)
    new = {word: "" for _, _, word in best.values()}
    near, best_near = {}, collections.Counter()
    for roman, word in read:
        if word in new or word in old:
            near[roman, word] = same = same_sounds(roman, word)
            best_near[roman] = max(best_near[roman], same)
    rows = []
    for (roman, word), same in near.items():
        sources = read[roman, word][0]
        # The words of two labels are paired by place, so a label pair alone has to sound right and
        # not be worse than the other words of that spelling (`nagar`: नागर, not मुगु).
        least = max(MIN_SAME_LABEL, best_near[roman] - 0.1) if sources == {"wikidata"} else MIN_SAME
        if "nepali_transliteration" in sources or same >= least:
            rows.append((roman, word, "+".join(sorted(sources))))
    spelled = {word for _, word, _ in rows}
    new = {word: sources for word, sources in new.items() if word in spelled}
    print(dict(why), "new words", len(new))
    BASE.mkdir(parents=True, exist_ok=True)
    write(BASE / WORDS_FILE, "# akshar-admitted-words-v1\n# word\tground\tsource classes that show the word\n",
          ((w, "modern-word-or-name", "production") for w in sorted(new)))
    out.write_text("".join(f"{r}\t{w}\n" for r, w, _ in sorted(rows)), "utf-8")
    out.with_suffix(".sources").write_text("".join(f"{s}\n" for _, _, s in sorted(rows)), "utf-8")
    print("pairs", len(rows))


def finish(pairs_file: Path, ranks: Path) -> None:
    """Keeps the pairs whose word the engine does not put among its first ENGINE_PLACES."""
    rows, first = [], collections.Counter()
    sources = pairs_file.with_suffix(".sources").read_text("utf-8").splitlines()
    for line, shown_by in zip(ranks.read_text("utf-8").splitlines(), sources, strict=True):
        roman, word, place, _ = line.split("\t")
        if not 1 <= int(place) <= ENGINE_PLACES:
            rows.append((roman, word, shown_by))
        else:
            first["the engine has it"] += 1
    write(BASE / PACK_FILE, "# akshar-roman-spellings-v1\n# roman\tword\tsources\n", rows)
    print("kept", len(rows), dict(first))


def write_asset(packs, words, target: Path) -> int:
    """The file of the app: one line per Roman form, at most MAX_WORDS words, the best shown first."""
    listed = collections.defaultdict(list)
    for path in packs:
        if path.is_file():
            with gzip.open(path, "rt", encoding="utf-8") as f:
                for line in f:
                    if line[0] != "#":
                        roman, word, sources = line.rstrip("\n").split("\t")
                        if word in words:
                            listed[roman].append((-len(sources.split("+")), -same_sounds(roman, word), len(word), word))
    lines = [roman + "\t" + " ".join(w[-1] for w in sorted(found)[:MAX_WORDS]) for roman, found in sorted(listed.items())]
    target.write_text("# akshar-roman-spellings-v1 license=per-source record=PROVENANCE.json\n" +
                      "".join(line + "\n" for line in lines), "utf-8")
    return len(lines)


def write(path: Path, header: str, rows) -> None:
    text = header + "".join("\t".join(r) + "\n" for r in rows)
    with open(path, "wb") as f, gzip.GzipFile(fileobj=f, mode="wb", mtime=0, filename="") as z:
        z.write(text.encode("utf-8"))


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("command", choices=("select", "finish"))
    parser.add_argument("--raw", type=Path)
    parser.add_argument("--validated", type=Path)
    parser.add_argument("--context", type=Path)
    parser.add_argument("--pairs", type=Path, required=True)
    parser.add_argument("--ranks", type=Path)
    args = parser.parse_args()
    if args.command == "select":
        select(args.raw, args.validated, args.context, args.pairs)
    else:
        finish(args.pairs, args.ranks)
    return 0


if __name__ == "__main__":
    sys.exit(main())
