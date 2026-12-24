#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
"""Measures a built Nepali lexicon: tiers, weights, ranking of near pairs, coverage of running text.

Reads the compiled ``akshar_ne_v1.akd`` (what the engine reads), so an old and a new asset are
measured the same way. Everything else is optional and only adds tables:

    python3 tools/dict-pipeline/measure_lexicon.py --label base \
        --dict-dir app/src/main/assets/ime/dict/ne_NP --entries <report>/entries.tsv.gz \
        --prepared <work>/prep --out <reports>/base.json
    python3 tools/dict-pipeline/measure_lexicon.py --combine a.json b.json > tables.md

The ranking key is the one the engine's posting lists use: entries without the EXTENDED bit first,
then by falling weight. A "fault" in a pair is the less wanted form ranking at or above the wanted
one. Labels in the pair files come from an audit and from readers; they are leads, not facts.
"""

from __future__ import annotations

import argparse
import collections
import csv
import gzip
import json
import sys
from pathlib import Path
from typing import Dict, Iterable, List, Optional, Sequence, Tuple

_HERE = Path(__file__).resolve().parent
if str(_HERE) not in sys.path:
    sys.path.insert(0, str(_HERE))

import akd_compiler  # noqa: E402
import corpus_counts  # noqa: E402
import orthography_repairs as ortho  # noqa: E402
import tiers  # noqa: E402

FLAG_EXTENDED = 4
FLAG_VARIANT = 2
WEIGHT_BANDS = ((1, 1), (2, 100), (101, 200), (201, 300), (301, 400), (401, 500), (501, 600), (601, 700), (701, 800), (801, 1000))


def read_tsv(path: Path) -> List[Dict[str, str]]:
    opener = gzip.open if path.suffix == ".gz" else open
    with opener(path, "rt", encoding="utf-8", newline="") as fh:
        return list(csv.DictReader(fh, delimiter="\t", quoting=csv.QUOTE_NONE))


def read_lexicon(akd_path: Path) -> Dict[str, Tuple[int, int]]:
    reader = akd_compiler.AkdReader(akd_path.read_bytes())
    return {word: (freq, flags) for word, freq, flags in reader.iter_words()}


def read_aliases(path: Optional[Path]) -> Dict[str, Tuple[str, str]]:
    out: Dict[str, Tuple[str, str]] = {}
    if path is None or not path.is_file():
        return out
    for line in path.read_text(encoding="utf-8").splitlines():
        if line and not line.startswith("#"):
            source, preferred, kind = line.split("\t")
            out[source] = (preferred, kind)
    return out


def rank_key(entry: Tuple[int, int]) -> Tuple[int, int]:
    freq, flags = entry
    return (1 if flags & FLAG_EXTENDED else 0, -freq)


def label_of(word: str, lexicon: Dict[str, Tuple[int, int]], aliases: Dict[str, Tuple[str, str]]) -> str:
    """Tier name of an entry, ``ALIAS:<kind>`` of an alias input, else ``absent``."""
    form = ortho.lexicon_form(word)
    if form in lexicon:
        return tiers.tier_name(lexicon[form][1])
    if form in aliases:
        return "ALIAS:" + aliases[form][1]
    return "absent"


def tier_table(lexicon: Dict[str, Tuple[int, int]]) -> Dict[str, Dict[str, int]]:
    table: Dict[str, Dict[str, int]] = {}
    for _word, (_freq, flags) in lexicon.items():
        row = table.setdefault(tiers.tier_name(flags), {"entries": 0, "extended_bit": 0, "offensive_bit": 0, "variant_bit": 0})
        row["entries"] += 1
        row["extended_bit"] += 1 if flags & 4 else 0
        row["offensive_bit"] += 1 if flags & 1 else 0
        row["variant_bit"] += 1 if flags & 2 else 0
    return table


def source_table(entries_path: Optional[Path]) -> Dict[str, Dict[str, int]]:
    """Entries per source tag and tier, from the build-side provenance table."""
    table: Dict[str, Dict[str, int]] = {}
    if entries_path is None or not entries_path.is_file():
        return table
    for row in read_tsv(entries_path):
        cell = table.setdefault(row["sources"], collections.Counter())
        cell[row["tier"]] += 1
        cell["all"] += 1
        cell["no_corpus_count"] += 1 if row["count"] == "0" else 0
    return {source: dict(cell) for source, cell in table.items()}


def weight_table(lexicon: Dict[str, Tuple[int, int]]) -> Dict[str, object]:
    weights = sorted(freq for freq, _flags in lexicon.values())
    histogram = collections.Counter(weights)
    size = len(weights)

    def quantile(q: float) -> int:
        return weights[min(size - 1, int(q * size))]

    bands = {f"{lo}..{hi}" if lo != hi else str(lo): sum(c for w, c in histogram.items() if lo <= w <= hi) for lo, hi in WEIGHT_BANDS}
    ties = histogram.most_common(5)
    above_floor = [(w, c) for w, c in histogram.most_common() if w > weights[0]][:5]
    return {
        "entries": size,
        "distinct_weights": len(histogram),
        "min": weights[0],
        "max": weights[-1],
        "quantiles": {name: quantile(q) for name, q in (("p10", 0.10), ("p25", 0.25), ("p50", 0.50), ("p75", 0.75), ("p90", 0.90), ("p99", 0.99))},
        "bands": bands,
        "band_order": list(bands),
        "at_lowest_weight": histogram[weights[0]],
        "largest_ties": [{"weight": w, "entries": c, "share": round(c / size, 4)} for w, c in ties],
        "largest_ties_above_floor": [{"weight": w, "entries": c, "share": round(c / size, 4)} for w, c in above_floor],
    }


def pair_verdict(wanted: str, other: str, lexicon: Dict[str, Tuple[int, int]]) -> str:
    """How a pair is ranked: ``ok``, ``fault`` (other at or above wanted), or which side is missing.

    ``fault_other_marked_secondary`` is a fault by weight where the other form carries the
    SECONDARY_VARIANT bit, which the engine's transliteration ranking penalizes.
    """
    w, o = lexicon.get(ortho.lexicon_form(wanted)), lexicon.get(ortho.lexicon_form(other))
    if w is None and o is None:
        return "both_absent"
    if o is None:
        return "other_not_an_entry"
    if w is None:
        return "wanted_absent_other_present"
    if rank_key(o) > rank_key(w):
        return "ok"
    return "fault_other_marked_secondary" if o[1] & FLAG_VARIANT and not w[1] & FLAG_VARIANT else "fault"


def near_pair_table(path: Optional[Path], lexicon: Dict[str, Tuple[int, int]]) -> Dict[str, object]:
    if path is None or not path.is_file():
        return {}
    by_label: Dict[str, collections.Counter] = {}
    total: collections.Counter = collections.Counter()
    faults: List[str] = []
    for row in read_tsv(path):
        verdict = pair_verdict(row["everyday_word"], row["neighbour"], lexicon)
        by_label.setdefault(row["neighbour_label"], collections.Counter())[verdict] += 1
        total[verdict] += 1
        if verdict.startswith("fault") or verdict == "wanted_absent_other_present":
            faults.append(f"{row['everyday_word']}|{row['neighbour']}|{row['neighbour_label']}|{verdict}")
    return {"pairs": sum(total.values()), "verdicts": dict(total), "by_label": {k: dict(v) for k, v in by_label.items()}, "fault_rows": faults}


def variant_pair_table(path: Optional[Path], lexicon: Dict[str, Tuple[int, int]]) -> Dict[str, object]:
    if path is None or not path.is_file():
        return {}
    named: collections.Counter = collections.Counter()
    open_pairs: collections.Counter = collections.Counter()
    rows = read_tsv(path)
    for row in rows:
        a, b = ortho.lexicon_form(row["a"]), ortho.lexicon_form(row["b"])
        if row["preferred"]:
            wanted = ortho.lexicon_form(row["preferred"])
            other = b if wanted == a else a
            named[pair_verdict(wanted, other, lexicon)] += 1
            continue
        ea, eb = lexicon.get(a), lexicon.get(b)
        if ea is None or eb is None:
            open_pairs["not_both_entries"] += 1
        elif rank_key(ea) == rank_key(eb):
            open_pairs["both_entries_tied"] += 1
        else:
            open_pairs["both_entries_ordered"] += 1
    return {"pairs": len(rows), "with_named_preference": dict(named), "without_named_preference": dict(open_pairs)}


def coverage_of(dev_path: Path, lexicon: Dict[str, Tuple[int, int]], aliases: Dict[str, Tuple[str, str]]) -> Dict[str, object]:
    normalizer = corpus_counts.TokenNormalizer()
    counts: collections.Counter = collections.Counter()
    with dev_path.open("r", encoding="utf-8") as fh:
        for line in fh:
            for token in line.split():
                word = normalizer(token)
                if word:
                    counts[word] += 1
    tokens, types = sum(counts.values()), len(counts)
    plain = [w for w in counts if w in lexicon and not lexicon[w][1] & FLAG_EXTENDED]
    extended = [w for w in counts if w in lexicon and lexicon[w][1] & FLAG_EXTENDED]
    alias = [w for w in counts if w not in lexicon and w in aliases]

    def share(words: Iterable[str]) -> Tuple[float, float]:
        words = list(words)
        return (round(100.0 * sum(counts[w] for w in words) / tokens, 2) if tokens else 0.0, round(100.0 * len(words) / types, 2) if types else 0.0)

    entry_tokens, entry_types = share(plain + extended)
    plain_tokens, plain_types = share(plain)
    alias_tokens, alias_types = share(alias)
    return {
        "tokens": tokens,
        "types": types,
        "token_coverage": entry_tokens,
        "type_coverage": entry_types,
        "token_coverage_without_extended": plain_tokens,
        "type_coverage_without_extended": plain_types,
        "token_share_alias_inputs": alias_tokens,
        "type_share_alias_inputs": alias_types,
    }


def coverage_table(prepared: Optional[Path], corpora_path: Path, lexicon, aliases) -> Dict[str, Dict[str, object]]:
    if prepared is None or not prepared.is_dir():
        return {}
    specs = {str(spec["id"]): spec for spec in corpus_counts.load_corpora(corpora_path)}
    out: Dict[str, Dict[str, object]] = {}
    for folder in sorted(p for p in prepared.iterdir() if (p / "dev.txt").is_file()):
        spec = specs.get(folder.name, {})
        row = coverage_of(folder / "dev.txt", lexicon, aliases)
        row["register"] = spec.get("register", "")
        row["class"] = spec.get("class", "")
        out[folder.name] = row
    return out


def consensus_table(path: Optional[Path], lexicon, aliases) -> Dict[str, object]:
    """My label for each word of the readers' sample against the readers' decision."""
    if path is None or not path.is_file():
        return {}
    table: Dict[str, collections.Counter] = {}
    watch: Dict[str, List[str]] = {"keep_but_fragment_or_misspelling": [], "alias_or_demote_but_common": []}
    for row in read_tsv(path):
        if row["kind"] != "word":
            continue
        label = label_of(row["item"], lexicon, aliases)
        table.setdefault(row["decision"], collections.Counter())[label] += 1
        if row["decision"] == "keep" and (label in ("FRAGMENT", "MISSPELLING") or label.startswith("ALIAS:")):
            watch["keep_but_fragment_or_misspelling"].append(f"{row['item']}={label}")
        if row["decision"] in ("alias", "demote") and label == "COMMON":
            watch["alias_or_demote_but_common"].append(f"{row['item']}={label}")
    return {"by_decision": {k: dict(v) for k, v in table.items()}, "watch": watch}


def size_table(dict_dir: Path) -> Dict[str, Dict[str, int]]:
    out: Dict[str, Dict[str, int]] = {}
    for path in sorted(dict_dir.iterdir()):
        if path.suffix in (".akd", ".tsv"):
            data = path.read_bytes()
            out[path.name] = {"bytes": len(data), "gzip9_bytes": len(gzip.compress(data, compresslevel=9, mtime=0))}
    return out


def measure(args: argparse.Namespace) -> Dict[str, object]:
    dict_dir: Path = args.dict_dir
    lexicon = read_lexicon(dict_dir / "akshar_ne_v1.akd")
    aliases = read_aliases(dict_dir / "akshar_ne_aliases_v1.tsv")
    pair_heads = akd_compiler.verify_akd(dict_dir / "akshar_ne_v1.akd")["mwe_key_count"]
    return {
        "label": args.label,
        "entries": len(lexicon),
        "alias_inputs": len(aliases),
        "pair_heads": pair_heads,
        "tiers": tier_table(lexicon),
        "sources": source_table(args.entries),
        "weights": weight_table(lexicon),
        "near_pairs": near_pair_table(args.near_pairs, lexicon),
        "variant_pairs": variant_pair_table(args.variant_pairs, lexicon),
        "coverage": coverage_table(args.prepared, args.corpora, lexicon, aliases),
        "consensus": consensus_table(args.consensus, lexicon, aliases),
        "sizes": size_table(dict_dir),
    }


def _cells(values: Sequence[object]) -> str:
    return "| " + " | ".join(str(v) for v in values) + " |"


def combine(paths: Sequence[Path]) -> str:
    runs = [json.loads(p.read_text(encoding="utf-8")) for p in paths]
    labels = [str(r["label"]) for r in runs]
    lines: List[str] = []

    def table(title: str, first: str, rows: Sequence[Tuple[str, Sequence[object]]]) -> None:
        lines.extend(["", f"### {title}", "", _cells([first] + labels), _cells(["---"] + ["---:"] * len(labels))])
        lines.extend(_cells([name] + list(values)) for name, values in rows)

    def pick(run: Dict[str, object], *keys: str, default: object = "") -> object:
        node: object = run
        for key in keys:
            if not isinstance(node, dict) or key not in node:
                return default
            node = node[key]
        return node

    table("Entries", "measure", [
        ("entries", [r["entries"] for r in runs]),
        ("alias inputs (not offered)", [r["alias_inputs"] for r in runs]),
        ("pair heads", [r["pair_heads"] for r in runs]),
    ])
    names = sorted({name for r in runs for name in r["tiers"]}, key=lambda n: (n == "UNCLASSIFIED", n))
    table("Entries per tier", "tier", [(n, [pick(r, "tiers", n, "entries", default=0) for r in runs]) for n in names]
          + [("with EXTENDED bit", [sum(t["extended_bit"] for t in r["tiers"].values()) for r in runs]),
             ("with OFFENSIVE bit", [sum(t["offensive_bit"] for t in r["tiers"].values()) for r in runs]),
             ("with SECONDARY_VARIANT bit", [sum(t["variant_bit"] for t in r["tiers"].values()) for r in runs])])
    bands = list(runs[0]["weights"]["band_order"])
    table("Weights (1..1000 as the engine reads them)", "measure",
          [("distinct weights", [r["weights"]["distinct_weights"] for r in runs])]
          + [(q, [r["weights"]["quantiles"][q] for r in runs]) for q in ("p10", "p25", "p50", "p75", "p90", "p99")]
          + [("entries at weight " + b, [r["weights"]["bands"][b] for r in runs]) for b in bands]
          + [("entries at the lowest weight", [f"{r['weights']['at_lowest_weight']} at {r['weights']['min']}" for r in runs]),
             ("largest tie", [f"{r['weights']['largest_ties'][0]['entries']} at {r['weights']['largest_ties'][0]['weight']}" for r in runs]),
             ("largest tie above the lowest weight", [
                 f"{r['weights']['largest_ties_above_floor'][0]['entries']} at {r['weights']['largest_ties_above_floor'][0]['weight']}"
                 for r in runs])])
    verdicts = ("ok", "fault", "fault_other_marked_secondary", "wanted_absent_other_present", "other_not_an_entry", "both_absent")
    table("Near pairs (everyday word against its neighbour)", "verdict",
          [(v, [pick(r, "near_pairs", "verdicts", v, default=0) for r in runs]) for v in verdicts])
    table("Variant pairs with a named preference", "verdict",
          [(v, [pick(r, "variant_pairs", "with_named_preference", v, default=0) for r in runs]) for v in verdicts])
    table("Variant pairs without a named preference", "state",
          [(v, [pick(r, "variant_pairs", "without_named_preference", v, default=0) for r in runs])
           for v in ("both_entries_tied", "both_entries_ordered", "not_both_entries")])
    corpora = sorted({c for r in runs for c in r["coverage"]})
    for measure_name, title in (("token_coverage", "Token coverage of dev text, percent"), ("type_coverage", "Type coverage of dev text, percent"),
                                ("token_coverage_without_extended", "Token coverage by entries without the EXTENDED bit, percent")):
        table(title, "corpus (register, dev word tokens)", [
            (f"{c} ({pick(runs[0], 'coverage', c, 'register')}, {pick(runs[0], 'coverage', c, 'tokens')})",
             [pick(r, "coverage", c, measure_name) for r in runs]) for c in corpora])
    files = sorted({f for r in runs for f in r["sizes"]})
    table("Asset size in bytes (raw / gzip -9)", "file",
          [(f, [f"{pick(r, 'sizes', f, 'bytes', default='absent')} / {pick(r, 'sizes', f, 'gzip9_bytes', default='')}" for r in runs]) for f in files])
    decisions = sorted({d for r in runs for d in pick(r, "consensus", "by_decision", default={})})
    for decision in decisions:
        labels_seen = sorted({lab for r in runs for lab in pick(r, "consensus", "by_decision", decision, default={})})
        table(f"Readers' sample, decision '{decision}': where the words are", "label here",
              [(lab, [pick(r, "consensus", "by_decision", decision, lab, default=0) for r in runs]) for lab in labels_seen])
    return "\n".join(lines) + "\n"


def parse_args(argv: Optional[Sequence[str]] = None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--label", default="lexicon")
    parser.add_argument("--dict-dir", type=Path, help="Folder with akshar_ne_v1.akd and, when present, the alias table.")
    parser.add_argument("--entries", type=Path, help="entries.tsv.gz of the build report (per-entry provenance).")
    parser.add_argument("--prepared", type=Path, help="Folder of prepared corpora; dev.txt of each is measured.")
    parser.add_argument("--corpora", type=Path, default=corpus_counts.PACKS_DIR / corpus_counts.CORPORA_FILE)
    parser.add_argument("--near-pairs", type=Path)
    parser.add_argument("--variant-pairs", type=Path)
    parser.add_argument("--consensus", type=Path)
    parser.add_argument("--out", type=Path)
    parser.add_argument("--combine", type=Path, nargs="+", help="Print one markdown table set from several --out files.")
    return parser.parse_args(argv)


def main(argv: Optional[Sequence[str]] = None) -> int:
    args = parse_args(argv)
    if args.combine:
        sys.stdout.write(combine(args.combine))
        return 0
    if args.dict_dir is None:
        raise SystemExit("--dict-dir is required")
    result = measure(args)
    text = json.dumps(result, ensure_ascii=False, indent=1, sort_keys=True) + "\n"
    if args.out:
        args.out.parent.mkdir(parents=True, exist_ok=True)
        args.out.write_text(text, encoding="utf-8")
    else:
        sys.stdout.write(text)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
