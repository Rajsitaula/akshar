#!/usr/bin/env python3
"""Counts word n-grams for the benchmark harness's stand-in language model.

The stand-in exists so that decoder experiments do not wait for the real Akshar language model.
It is benchmark data only: nothing this script writes is ever shipped in the app.

usage: standin_lm_counts.py --wiki DUMP.xml.bz2 --out DIR [--exclude FILE_OR_DIR ...]
                            [--min-count 2] [--min-ngram 2]

The text is reduced to what the speech model can write: Unicode NFC, lower case, no ZWJ or ZWNJ,
words made of Devanagari letters and digits or of Latin letters; everything else separates words.
A sentence that shares 8 or more consecutive words with any text found under --exclude (benchmark
references) is dropped, and the number of dropped sentences is written to DIR/meta.json.

Output: DIR/vocab.tsv (word, count; line number is the word id, id 0 is the unknown word),
DIR/bigrams.tsv and DIR/trigrams.tsv (ids and count), DIR/meta.json. Standard library only; the
n-grams are counted with sort(1) on disk, not in memory.
"""
import argparse
import bz2
import collections
import json
import os
import re
import subprocess
import sys
import unicodedata

WORD = re.compile(r"[\u0900-\u0963\u0966-\u097f]+|[a-z]+")
SENTENCE_END = re.compile(r"[\u0964\u0965?!|\n]+|\.(?=\s)")
STRIP = [re.compile(p, re.S) for p in (
    r"&lt;!--.*?--&gt;", r"&lt;ref[^/]*?/&gt;", r"&lt;ref.*?&lt;/ref&gt;", r"&lt;math.*?&lt;/math&gt;")]
BRACES = re.compile(r"\{\{[^{}]*\}\}|\{\|[^{}]*?\|\}", re.S)
FILE_LINK = re.compile(r"\[\[(?:File|Image|Category|\u091a\u093f\u0924\u094d\u0930|"
                       r"\u0936\u094d\u0930\u0947\u0923\u0940|\u092b\u093e\u0907\u0932)[^\[\]]*\]\]", re.I)
LINK = re.compile(r"\[\[(?:[^|\]]*\|)?([^\]]*)\]\]")
TAG = re.compile(r"&lt;.*?&gt;|https?://\S+|&[a-z]+;", re.S)
OVERLAP = 8
UNKNOWN = "<unk>"


def normalize(text):
    """NFC, lower case, without the joiners the speech model cannot write."""
    text = unicodedata.normalize("NFC", text).lower()
    return text.replace("\u200c", "").replace("\u200d", "")


def sentences(text):
    """Word lists of the sentences of running text."""
    out = []
    for part in SENTENCE_END.split(normalize(text)):
        words = WORD.findall(part)
        if words:
            out.append(words)
    return out


def wiki_pages(path):
    """Plain text of every article (namespace 0) of a MediaWiki dump, one page at a time."""
    buf = None
    ns0 = False
    with bz2.open(path, "rt", encoding="utf-8") as handle:
        for line in handle:
            if buf is None:
                if "<ns>" in line:
                    ns0 = "<ns>0</ns>" in line
                if "<text" in line and ns0:
                    buf = [line[line.index("<text"):].split(">", 1)[-1]]
                    if "</text>" not in line:
                        continue
                else:
                    continue
            else:
                buf.append(line)
            if "</text>" not in line:
                continue
            text = "".join(buf).split("</text>")[0]
            buf = None
            for pattern in STRIP:
                text = pattern.sub(" ", text)
            for _ in range(4):
                reduced = BRACES.sub(" ", text)
                if reduced == text:
                    break
                text = reduced
            yield TAG.sub(" ", LINK.sub(r"\1", FILE_LINK.sub(" ", text)))


def strings_in(value):
    if isinstance(value, str):
        yield value
    elif isinstance(value, dict):
        for item in value.values():
            yield from strings_in(item)
    elif isinstance(value, list):
        for item in value:
            yield from strings_in(item)


def excluded_ngrams(paths):
    """Every run of OVERLAP words found in any text of the given files (tsv, jsonl, json, md, txt)."""
    grams = set()
    files = []
    for path in paths:
        if os.path.isdir(path):
            for root, _, names in os.walk(path):
                files += [os.path.join(root, name) for name in sorted(names)]
        else:
            files.append(path)
    for path in files:
        if not path.endswith((".tsv", ".jsonl", ".json", ".md", ".txt")):
            continue
        with open(path, encoding="utf-8", errors="replace") as handle:
            content = handle.read()
        texts = []
        if path.endswith(".jsonl"):
            for line in content.splitlines():
                try:
                    texts += list(strings_in(json.loads(line)))
                except ValueError:
                    texts.append(line)
        elif path.endswith(".json"):
            try:
                texts += list(strings_in(json.loads(content)))
            except ValueError:
                texts.append(content)
        else:
            for line in content.splitlines():
                texts += line.split("\t")
        for text in texts:
            # Sentence marks are ignored here so that a reference spanning two sentences still counts.
            words = WORD.findall(normalize(text))
            for i in range(len(words) - OVERLAP + 1):
                grams.add(hash(tuple(words[i:i + OVERLAP])))
    return grams


def overlaps(words, grams):
    return any(hash(tuple(words[i:i + OVERLAP])) in grams for i in range(len(words) - OVERLAP + 1))


def count_sorted(lines_path, out_path, min_count, memory="300M"):
    """Counts identical lines of a file with sort(1) and uniq(1); keeps those seen min_count times."""
    env = dict(os.environ, LC_ALL="C")
    kept = 0
    with subprocess.Popen(["sort", "-S", memory, lines_path], stdout=subprocess.PIPE, env=env) as sort, \
            subprocess.Popen(["uniq", "-c"], stdin=sort.stdout, stdout=subprocess.PIPE, env=env, text=True) as uniq, \
            open(out_path, "w", encoding="utf-8") as out:
        sort.stdout.close()
        for line in uniq.stdout:
            count, gram = line.strip().split(" ", 1)
            if int(count) >= min_count:
                out.write(gram.replace(" ", "\t") + "\t" + count + "\n")
                kept += 1
    if sort.returncode != 0 or uniq.returncode != 0:
        raise RuntimeError("sort or uniq failed")
    return kept


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--wiki", required=True)
    parser.add_argument("--out", required=True)
    parser.add_argument("--exclude", nargs="*", default=[])
    parser.add_argument("--min-count", type=int, default=2, help="words seen less often are the unknown word")
    parser.add_argument("--min-ngram", type=int, default=2, help="bigrams and trigrams seen less often are dropped")
    args = parser.parse_args(argv)
    os.makedirs(args.out, exist_ok=True)
    grams = excluded_ngrams(args.exclude)
    text_path = os.path.join(args.out, "sentences.txt")
    counts = collections.Counter()
    pages = kept = dropped = 0
    with open(text_path, "w", encoding="utf-8") as text:
        for page in wiki_pages(args.wiki):
            pages += 1
            for words in sentences(page):
                if len(words) >= OVERLAP and overlaps(words, grams):
                    dropped += 1
                    continue
                kept += 1
                counts.update(words)
                text.write(" ".join(words) + "\n")
    vocab = [UNKNOWN] + [w for w, c in sorted(counts.items(), key=lambda x: (-x[1], x[0])) if c >= args.min_count]
    ids = {word: i for i, word in enumerate(vocab)}
    unknown_tokens = sum(c for w, c in counts.items() if c < args.min_count)
    with open(os.path.join(args.out, "vocab.tsv"), "w", encoding="utf-8") as out:
        out.write("%s\t%d\n" % (UNKNOWN, unknown_tokens))
        for word in vocab[1:]:
            out.write("%s\t%d\n" % (word, counts[word]))
    # Rare words (the kind the unknown word stands for), for the stand-in's spelling model.
    with open(os.path.join(args.out, "rare.tsv"), "w", encoding="utf-8") as out:
        for word, count in sorted(counts.items()):
            if count < args.min_count:
                out.write("%s\t%d\n" % (word, count))
    begin, end = len(vocab), len(vocab) + 1
    bi_path = os.path.join(args.out, "bigrams.lines")
    tri_path = os.path.join(args.out, "trigrams.lines")
    with open(text_path, encoding="utf-8") as text, open(bi_path, "w") as bi, open(tri_path, "w") as tri:
        for line in text:
            seq = [begin, begin] + [ids.get(w, 0) for w in line.split()] + [end]
            for i in range(2, len(seq)):
                bi.write("%d %d\n" % (seq[i - 1], seq[i]))
                tri.write("%d %d %d\n" % (seq[i - 2], seq[i - 1], seq[i]))
    bigrams = count_sorted(bi_path, os.path.join(args.out, "bigrams.tsv"), args.min_ngram)
    trigrams = count_sorted(tri_path, os.path.join(args.out, "trigrams.tsv"), args.min_ngram)
    os.remove(bi_path)
    os.remove(tri_path)
    meta = {
        "source": os.path.basename(args.wiki), "pages": pages, "sentences": kept,
        "sentences_dropped_for_benchmark_overlap": dropped, "overlap_words": OVERLAP,
        "excluded_ngrams": len(grams), "tokens": sum(counts.values()), "types": len(counts),
        "vocabulary": len(vocab), "unknown_tokens": unknown_tokens, "bigrams": bigrams, "trigrams": trigrams,
        "min_count": args.min_count, "min_ngram": args.min_ngram, "begin_id": begin, "end_id": end,
    }
    with open(os.path.join(args.out, "meta.json"), "w", encoding="utf-8") as out:
        json.dump(meta, out, ensure_ascii=False, indent=1)
    print(json.dumps(meta, ensure_ascii=False))
    return 0


if __name__ == "__main__":
    sys.exit(main())
