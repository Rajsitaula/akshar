#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Evaluation of Akshar language model files with the Kotlin runtime reader.

``sets`` writes the evaluation inputs once, under ``<data-dir>/work/ling-lm/eval/``:

    <register>.txt     held-out dev sentences of the sources of one register (prepared tokens):
                       every second sentence of the dev slices
    fit.txt            the other dev sentences of the registers of shippable packs, the same
                       number from each: the text mixture weights are fitted on
    fleurs-dev.txt     the FLEURS dev references (out of domain; never the test split)
    pairs.tsv          benchmarks/datasets/v2_realworld/contextual_prediction.jsonl as rows
    real.txt, near.txt, random.txt   words for the unknown-word test (see ``unknown_word_files``)

``run`` measures one model, or several mixed at run time, with ``tools/lm/eval/LmEval.kt``
(compiled to a jar, see docs/linguistics/LANGUAGE_MODEL.md) and writes
``<data-dir>/lm/eval/<label>.json``. ``fit`` prints the mixture weights that fit ``fit.txt``.
``shipped`` measures the next-word predictor that ships today on the same inputs.

Only dev data is read here. The FLEURS test split and benchmarks/datasets/v3_heldout are never
opened by this tool.
"""

from __future__ import annotations

import argparse
import gzip
import itertools
import json
import math
import os
import random
import subprocess
import sys
import time
from pathlib import Path
from typing import Dict, Iterable, List, Optional, Sequence, Tuple

TOOL_DIR = Path(__file__).resolve().parent
if str(TOOL_DIR) not in sys.path:
    sys.path.insert(0, str(TOOL_DIR))

import aklm  # noqa: E402
import counts  # noqa: E402
import lmbuild  # noqa: E402
import lmtext  # noqa: E402
import reconstruct  # noqa: E402

MAX_SENTENCES = 6000
FIT_SENTENCES = 400
SPELLING_WORDS = 3000
PHRASE_VARIANTS = 60


def eval_dir(data_dir: Path) -> Path:
    return data_dir / "work" / "ling-lm" / "eval"


def register_sets(data_dir: Path) -> Dict[str, List[str]]:
    """Register name to the sources whose dev slices form its evaluation set."""
    registry = lmbuild.load_sources(data_dir)
    by_register: Dict[str, List[str]] = {}
    for identifier in sorted(registry):
        by_register.setdefault(str(registry[identifier]["register"]), []).append(identifier)
    return by_register


def write_sets(data_dir: Path, fleurs_dir: Path, tag: str) -> Dict[str, object]:
    out = eval_dir(data_dir)
    out.mkdir(parents=True, exist_ok=True)
    summary: Dict[str, object] = {}
    dev_types: Dict[str, int] = {}
    registry = lmbuild.load_sources(data_dir)
    fit_lines: List[str] = []
    fit_registers: List[str] = []
    for register, sources in register_sets(data_dir).items():
        lines: List[str] = []
        held_back: List[str] = []
        for source in sources:
            path = data_dir / "corpus" / source / "dev.txt"
            if not path.is_file():
                continue
            with path.open(encoding="utf-8") as handle:
                share = 2 * MAX_SENTENCES // len(sources)
                taken = list(itertools.islice(handle, share))
            lines += taken[1::2]
            held_back += taken[0::2]
        (out / (register + ".txt")).write_text("".join(lines), encoding="utf-8")
        if all(registry[s]["pack"] != "internal" for s in sources):
            fit_lines += held_back[:FIT_SENTENCES]
            fit_registers.append(register)
        tokens = 0
        for line in lines:
            for token in line.split():
                tokens += 1
                if token[0] != "<":
                    key = lmtext.word_key(token)
                    dev_types[key] = dev_types.get(key, 0) + 1
        summary[register] = {"sources": sources, "sentences": len(lines), "tokens": tokens}
    # FLEURS dev references: unique sentences, normalised like any other text.
    tokenizer = lmtext.Tokenizer()
    seen = set()
    lines = []
    with (fleurs_dir / "dev.tsv").open(encoding="utf-8") as handle:
        for row in handle:
            columns = row.rstrip("\n").split("\t")
            if len(columns) < 3:
                continue
            for sentence in lmtext.split_sentences(lmtext.nfc(columns[2])):
                tokens_of = tokenizer.tokenize(sentence)
                if len(tokens_of) < 2:
                    continue
                line = " ".join(tokens_of)
                if line not in seen:
                    seen.add(line)
                    lines.append(line + "\n")
    (out / "fit.txt").write_text("".join(fit_lines), encoding="utf-8")
    summary["fit"] = {"registers": fit_registers, "sentences": len(fit_lines)}
    (out / "fleurs-dev.txt").write_text("".join(lines), encoding="utf-8")
    summary["fleurs-dev"] = {"sentences": len(lines), "tokens": sum(len(line.split()) for line in lines)}
    # Contextual prediction rows.
    rows = []
    source = lmbuild.REPO_ROOT / "benchmarks" / "datasets" / "v2_realworld" / "contextual_prediction.jsonl"
    with source.open(encoding="utf-8") as handle:
        for row in handle:
            if not row.strip():
                continue
            item = json.loads(row)
            context: List[str] = []
            if item.get("previous_previous"):
                context += tokenizer.tokenize(lmtext.nfc(item["previous_previous"]))
            else:
                context.append(lmtext.BOS)
            context += tokenizer.tokenize(lmtext.nfc(item.get("previous") or ""))
            expected = tokenizer.tokenize(lmtext.nfc(item["expected"]))
            if len(expected) != 1:
                continue
            others = []
            for alternative in item.get("acceptable_alternatives") or []:
                tokens_of = tokenizer.tokenize(lmtext.nfc(alternative))
                if len(tokens_of) == 1:
                    others.append(tokens_of[0])
            rows.append("%s\t%s\t%s\n" % (" ".join(context), expected[0], "|".join(others)))
    (out / "pairs.tsv").write_text("".join(rows), encoding="utf-8")
    summary["pairs"] = {"rows": len(rows)}
    summary["spelling"] = unknown_word_files(data_dir, tag, dev_types, out)
    (out / "sets.json").write_text(json.dumps(summary, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    return summary


_LETTERS = [chr(c) for c in range(0x0905, 0x093A)]
_MARKS = [chr(c) for c in list(range(0x093E, 0x094E)) + [0x0901, 0x0902, 0x0903]]


def corrupt(word: str, rnd: random.Random) -> str:
    """One random edit: a changed, inserted, removed or swapped character."""
    chars = list(word)
    kind = rnd.randrange(4)
    position = rnd.randrange(len(chars))
    pool = _MARKS if rnd.random() < 0.5 else _LETTERS
    if kind == 0:
        chars[position] = rnd.choice(pool)
    elif kind == 1:
        chars.insert(position, rnd.choice(pool))
    elif kind == 2 and len(chars) > 2:
        del chars[position]
    elif len(chars) > 1:
        other = position - 1 if position else 1
        chars[position], chars[other] = chars[other], chars[position]
    return "".join(chars)


def unknown_word_files(data_dir: Path, tag: str, dev_types: Dict[str, int], out: Path) -> Dict[str, int]:
    """Words for the unknown-word test.

    ``real.txt``: word types of the dev sets that no training slice holds twice or more, so no
    vocabulary and no character model has seen them. ``near.txt``: the same words with one
    random edit each (kept only when the result is not a word of any slice). ``random.txt``:
    random Devanagari strings of the same lengths.
    """
    types = counts.TypeList.read(lmbuild.counts_dir(data_dir, tag) / "types.tsv")
    known = set(types.keys)
    rnd = random.Random(20261224)
    real = sorted(w for w in dev_types if w not in known and 3 <= len(w) <= 20)
    rnd.shuffle(real)
    real = real[:SPELLING_WORDS]
    near: List[str] = []
    noise: List[str] = []
    for word in real:
        for _ in range(20):
            candidate = corrupt(word, rnd)
            if candidate != word and candidate not in known and candidate not in dev_types:
                near.append(candidate)
                break
        noise.append("".join(rnd.choice(_LETTERS + _MARKS) for _ in word))
    for name, words in (("real", real), ("near", near), ("random", noise)):
        (out / (name + ".txt")).write_text("\n".join(words) + "\n", encoding="utf-8")
    return {"real": len(real), "near": len(near), "random": len(noise)}


def auc(positive: Sequence[float], negative: Sequence[float]) -> float:
    """Probability that a positive scores above a negative (ties count half)."""
    ranked = sorted([(v, 1) for v in positive] + [(v, 0) for v in negative])
    rank_sum = 0.0
    i = 0
    while i < len(ranked):
        j = i
        while j < len(ranked) and ranked[j][0] == ranked[i][0]:
            j += 1
        average = (i + j + 1) / 2.0
        rank_sum += average * sum(label for _, label in ranked[i:j])
        i = j
    n_pos = len(positive)
    n_neg = len(negative)
    return (rank_sum - n_pos * (n_pos + 1) / 2.0) / (n_pos * n_neg) if n_pos and n_neg else float("nan")


def phrase_rows(phrases: Sequence[str], data_dir: Path, tag: str) -> List[str]:
    """Rows for the phrase check: each phrase, its other word orders, its adjacent swaps and
    versions with one word replaced by a random frequent word."""
    tokenizer = lmtext.Tokenizer()
    types = counts.TypeList.read(lmbuild.counts_dir(data_dir, tag) / "types.tsv")
    order = sorted(range(len(types.keys)), key=lambda i: -types.total(i))[:20000]
    frequent = [types.keys[i] for i in order]
    rnd = random.Random(7)
    rows: List[str] = []
    for number, phrase in enumerate(phrases):
        tokens = tokenizer.tokenize(lmtext.nfc(phrase))
        if len(tokens) < 2:
            continue
        group = "p%d" % number
        rows.append("%s\toriginal\t%s" % (group, " ".join(tokens)))
        seen = {tuple(tokens)}
        permutations = list(itertools.islice(itertools.permutations(tokens), 5000))
        rnd.shuffle(permutations)
        for variant in permutations:
            if variant not in seen and len(seen) <= PHRASE_VARIANTS:
                seen.add(variant)
                rows.append("%s\tscramble\t%s" % (group, " ".join(variant)))
        for i in range(len(tokens) - 1):
            variant = list(tokens)
            variant[i], variant[i + 1] = variant[i + 1], variant[i]
            if variant != tokens:
                rows.append("%s\tswap\t%s" % (group, " ".join(variant)))
        for i in range(len(tokens)):
            for _ in range(10):
                variant = list(tokens)
                variant[i] = rnd.choice(frequent)
                if variant != tokens:
                    rows.append("%s\tsubstitute\t%s" % (group, " ".join(variant)))
    return rows


def java_command(class_path: str, main_class: str = "LmEval", mapped: bool = False) -> List[str]:
    java = os.environ.get("AKSHAR_JAVA", "java")
    options = ["-Daklm.map=true"] if mapped else []
    return [java, "-Xmx1g", "-Dfile.encoding=UTF-8"] + options + ["-cp", class_path, main_class]


TEXT_SKIP = ("pairs", "spelling", "fit")


def model_spec(data_dir: Path, spec: str) -> Tuple[str, List[Path]]:
    """``a.aklm,b.aklm=0.3,0.7`` with paths relative to ``<data-dir>/lm`` made absolute."""
    names, _, weights = spec.partition("=")
    paths = []
    for name in names.split(","):
        path = Path(name)
        paths.append(path if path.is_absolute() else data_dir / "lm" / path)
    joined = ",".join(str(p) for p in paths)
    return (joined + "=" + weights if weights else joined), paths


def fit_weights(data_dir: Path, spec: str, class_path: str, text: Optional[Path] = None) -> Dict[str, object]:
    resolved, _ = model_spec(data_dir, spec)
    path = text or (eval_dir(data_dir) / "fit.txt")
    arguments = java_command(class_path) + [resolved, "fit", str(path)]
    return json.loads(subprocess.run(arguments, check=True, capture_output=True, text=True).stdout.strip())


def run_shipped(data_dir: Path, akd: str, class_path: str) -> Dict[str, object]:
    sets = eval_dir(data_dir)
    summary = json.loads((sets / "sets.json").read_text(encoding="utf-8"))
    names = [name for name in summary if name not in TEXT_SKIP]
    arguments = java_command(class_path, "ShippedEval") + [akd]
    for name in names:
        arguments += ["text", str(sets / (name + ".txt"))]
    arguments += ["pairs", str(sets / "pairs.tsv")]
    output = subprocess.run(arguments, check=True, capture_output=True, text=True).stdout.strip().split("\n")
    results: Dict[str, object] = {name: json.loads(line) for name, line in zip(names + ["pairs"], output)}
    results["what"] = "NepaliWordPredictor.predictNextWords with " + ("built-in data" if akd == "-" else Path(akd).name)
    results["machine"] = "Raspberry Pi 5, JVM 17 (not an Android measurement)"
    return results


def run_model(
    data_dir: Path,
    spec: str,
    class_path: str,
    with_speed: bool = True,
    phrases_file: Optional[Path] = None,
    tag: str = "all",
    mapped: bool = False,
) -> Dict[str, object]:
    sets = eval_dir(data_dir)
    resolved, paths = model_spec(data_dir, spec)
    summary = json.loads((sets / "sets.json").read_text(encoding="utf-8"))
    text_sets = [name for name in summary if name not in TEXT_SKIP]
    commands: List[Tuple[str, str, str]] = [("text", name, str(sets / (name + ".txt"))) for name in text_sets]
    commands.append(("pairs", "pairs", str(sets / "pairs.tsv")))
    if len(paths) == 1:
        for name in ("real", "near", "random"):
            commands.append(("spell", name, str(sets / (name + ".txt"))))
    if phrases_file is not None:
        phrases = [line.strip() for line in phrases_file.read_text(encoding="utf-8").split("\n") if line.strip()]
        path = sets / "phrases.tsv"
        path.write_text("\n".join(phrase_rows(phrases, data_dir, tag)) + "\n", encoding="utf-8")
        commands.append(("phrases", "phrases", str(path)))
    if with_speed:
        speed_set = "encyclopedic" if "encyclopedic" in text_sets else text_sets[0]
        commands.append(("speed", "speed", str(sets / (speed_set + ".txt"))))
    arguments = java_command(class_path, mapped=mapped) + [resolved]
    for command, _, path in commands:
        arguments += [command, path]
    started = time.time()
    output = subprocess.run(arguments, check=True, capture_output=True, text=True).stdout.strip().split("\n")
    results: Dict[str, object] = {"model": spec}
    spelling: Dict[str, List[float]] = {}
    for (command, name, _), line in zip(commands, output):
        value = json.loads(line)
        if command == "spell":
            spelling[name] = value["scores"]
        elif command == "phrases":
            results["phrases"] = phrase_summary(value["rows"])
        else:
            results[name] = value
    if spelling.get("real"):
        results["unknown_words"] = {
            "real_words": len(spelling["real"]),
            "auc_real_vs_one_edit": auc(spelling["real"], spelling["near"]),
            "auc_real_vs_random": auc(spelling["real"], spelling["random"]),
            "mean_score_real": sum(spelling["real"]) / len(spelling["real"]),
            "mean_score_one_edit": sum(spelling["near"]) / max(1, len(spelling["near"])),
            "mean_score_random": sum(spelling["random"]) / len(spelling["random"]),
            "score": "ln P(spelling) per symbol, end of word included",
        }
    if with_speed:
        memory = subprocess.run(
            java_command(class_path, "LmRss", mapped) + [resolved], check=True, capture_output=True, text=True
        ).stdout.strip()
        results["memory"] = json.loads(memory)
    sizes = [path.read_bytes() for path in paths]
    results["file"] = {
        "bytes": sum(len(d) for d in sizes),
        "gzip_bytes": sum(len(gzip.compress(d, 9)) for d in sizes),
        "files": len(sizes),
    }
    results["machine"] = "Raspberry Pi 5, JVM 17 (not an Android measurement)"
    results["seconds"] = round(time.time() - started, 1)
    return results


def reference_text(model: aklm.AklmModel, path: Path) -> Dict[str, object]:
    """What ``LmEval text`` measures, computed with the Python reference reader: perplexity with
    unknown words as ``<unk>``, with their spelling scored, and over known words only, and how
    often the word that follows is among the first 1, 3 and 5 predictions."""
    ranked = reconstruct.GreedyReader(model, top=5 + len(reconstruct.END_AND_CLASSES))
    best: Dict[int, List[int]] = {}
    ids: Dict[str, int] = {}
    events = words = unknown = known_events = targets = sentences = 0
    closed = opened = known = 0.0
    hits = [0, 0, 0]
    for line in path.read_text(encoding="utf-8").split("\n"):
        tokens = line.split()
        if not tokens:
            continue
        sentences += 1
        state = model.start_state
        for token in tokens:
            word = ids.get(token)
            if word is None:
                word = ids[token] = model.word_id(token)
            score = model.log_prob(state, word)
            closed += score
            is_class = token[0] == "<"
            if word == aklm.AklmModel.UNKNOWN:
                unknown += 1
                opened += score if is_class else model.unknown_word_log_prob(state, token)
            else:
                opened += score
                known += score
                known_events += 1
            if not is_class:
                targets += 1
                if word != aklm.AklmModel.UNKNOWN:
                    top = best.get(state)
                    if top is None:
                        top = best[state] = [w for w in ranked.choices(state) if w >= aklm.SPECIAL_COUNT][:5]
                    if word in top:
                        rank = top.index(word)
                        hits[0] += rank < 1
                        hits[1] += rank < 3
                        hits[2] += 1
            words += 1
            events += 1
            state = ranked.next_state(state, word)
        end = model.log_prob_end(state)
        closed += end
        opened += end
        known += end
        known_events += 1
        events += 1
    return {
        "sentences": sentences,
        "words": words,
        "oov_rate": round(unknown / words, 6) if words else 0.0,
        "ppl": math.exp(-closed / events),
        "ppl_open": math.exp(-opened / events),
        "ppl_known": math.exp(-known / known_events),
        "targets": targets,
        "top1": round(hits[0] / targets, 6) if targets else 0.0,
        "top3": round(hits[1] / targets, 6) if targets else 0.0,
        "top5": round(hits[2] / targets, 6) if targets else 0.0,
    }


def mixture_rows(models: Sequence[aklm.AklmModel], path: Path) -> Tuple[List[List[float]], int, int]:
    """For every event of the text (each token, and the end of each sentence): ln P of every
    model, as ``AksharMixtureLanguageModel`` defines it. A word a model does not have is that
    model's unknown word with its spelling scored. Also returns the number of words and of words
    no model has."""
    rows: List[List[float]] = []
    readers = [reconstruct.GreedyReader(model) for model in models]
    ids: List[Dict[str, int]] = [{} for _ in models]
    words = unknown = 0
    for line in path.read_text(encoding="utf-8").split("\n"):
        tokens = line.split()
        if not tokens:
            continue
        states = [model.start_state for model in models]
        for token in tokens:
            row = []
            known = False
            for m, model in enumerate(models):
                word = ids[m].get(token)
                if word is None:
                    word = ids[m][token] = model.word_id(token)
                if word != aklm.AklmModel.UNKNOWN or token[0] == "<":
                    row.append(model.log_prob(states[m], word))
                    known = known or word != aklm.AklmModel.UNKNOWN
                else:
                    row.append(model.unknown_word_log_prob(states[m], token))
                states[m] = readers[m].next_state(states[m], word)
            rows.append(row)
            words += 1
            unknown += not known
        rows.append([model.log_prob_end(states[m]) for m, model in enumerate(models)])
    return rows, words, unknown


def mixture_log_likelihood(rows: Sequence[Sequence[float]], weights: Sequence[float]) -> float:
    total = 0.0
    for row in rows:
        best = max(row)
        total += best + math.log(sum(w * math.exp(value - best) for w, value in zip(weights, row)))
    return total


def reference_fit(models: Sequence[aklm.AklmModel], path: Path, rounds: int = 60) -> Dict[str, object]:
    """Mixture weights by expectation maximisation on prepared text, as ``LmEval fit`` does."""
    rows, _, _ = mixture_rows(models, path)
    count = len(models)
    weights = [1.0 / count] * count
    for _ in range(rounds):
        sums = [0.0] * count
        for row in rows:
            best = max(row)
            parts = [w * math.exp(value - best) for w, value in zip(weights, row)]
            total = sum(parts)
            for m in range(count):
                sums[m] += parts[m] / total
        weights = [max(value / len(rows), 1e-6) for value in sums]
    return {
        "weights": weights,
        "events": len(rows),
        "ppl_open": math.exp(-mixture_log_likelihood(rows, weights) / len(rows)),
        "reader": "Python reference reader of tools/lm/aklm.py",
    }


def spec_weights(models: Sequence[aklm.AklmModel], spec: str) -> List[float]:
    """Weights of ``a,b=w,w`` or, without them, the weights stored in the files; normalised."""
    _, _, given = spec.partition("=")
    weights = [float(w) for w in given.split(",")] if given else [model.mixture_weight for model in models]
    if len(weights) != len(models):
        raise ValueError("one weight a model is needed")
    return [w / sum(weights) for w in weights]


def run_reference(data_dir: Path, spec: str) -> Dict[str, object]:
    """Text measurements with the Python reference reader (no JVM): everything ``LmEval text``
    measures for one model file, perplexity and unknown words for a mixture of several."""
    sets = eval_dir(data_dir)
    _, paths = model_spec(data_dir, spec)
    files = [path.read_bytes() for path in paths]
    models = [aklm.AklmModel(data) for data in files]
    summary = json.loads((sets / "sets.json").read_text(encoding="utf-8"))
    results: Dict[str, object] = {"model": spec}
    if len(models) > 1:
        weights = spec_weights(models, spec)
        results["weights"] = weights
        for name in summary:
            if name not in TEXT_SKIP:
                rows, words, unknown = mixture_rows(models, sets / (name + ".txt"))
                results[name] = {
                    "words": words,
                    "oov_rate": round(unknown / words, 6) if words else 0.0,
                    "ppl_open": math.exp(-mixture_log_likelihood(rows, weights) / len(rows)),
                }
        results["file"] = {
            "bytes": sum(len(d) for d in files),
            "gzip_bytes": sum(len(gzip.compress(d, 9)) for d in files),
            "files": len(files),
        }
        results["reader"] = "Python reference reader of tools/lm/aklm.py"
        results["machine"] = "Raspberry Pi 5, Python 3 (not an Android measurement)"
        return results
    data, model = files[0], models[0]
    for name in summary:
        if name not in TEXT_SKIP:
            results[name] = reference_text(model, sets / (name + ".txt"))
    results["file"] = {"bytes": len(data), "gzip_bytes": len(gzip.compress(data, 9)), "files": 1}
    results["ngrams"] = [model.table.count[k] for k in range(1, model.order + 1)]
    results["reader"] = "Python reference reader of tools/lm/aklm.py"
    results["machine"] = "Raspberry Pi 5, Python 3 (not an Android measurement)"
    return results


def phrase_summary(rows: Iterable[Sequence[object]]) -> Dict[str, object]:
    groups: Dict[str, Dict[str, List[float]]] = {}
    unknown: Dict[str, int] = {}
    for group, label, score, unknown_words, _ in rows:
        groups.setdefault(str(group), {}).setdefault(str(label), []).append(float(score))  # type: ignore[arg-type]
        if label == "original":
            unknown[str(group)] = int(unknown_words)  # type: ignore[arg-type]
    out: Dict[str, object] = {}
    for group, labels in sorted(groups.items()):
        original = labels["original"][0]
        entry: Dict[str, object] = {"score": original, "unknown_words": unknown.get(group, 0)}
        for label in ("scramble", "swap", "substitute"):
            scores = labels.get(label, [])
            entry[label + "_variants"] = len(scores)
            entry[label + "_lower"] = sum(1 for s in scores if s < original)
        out[group] = entry
    return out


def register_bias(
    data_dir: Path, tag: str, focus: Sequence[str], against: Sequence[str], top: int = 300, min_count: int = 40
) -> Dict[str, object]:
    """Which words the registers ``focus`` use much more than the registers ``against``.

    Works on the word counts of the training slices (``types.tsv``), so it costs nothing and reads no sentence.
    The score of a word is the logarithm of (its rate in focus) / (its rate in against), with half a count added
    to both. The result lists the words with the highest score, and says how much of the focus text is made of
    words that the other registers hardly use."""
    types = counts.TypeList.read(lmbuild.counts_dir(data_dir, tag) / "types.tsv")
    registry = lmbuild.load_sources(data_dir)
    register_of = [str(registry[s]["register"]) for s in types.sources]
    registers = sorted(set(register_of))
    for name in list(focus) + list(against):
        if name not in registers:
            raise SystemExit("no counted source has the register %s (have: %s)" % (name, ", ".join(registers)))
    focus_columns = [i for i, name in enumerate(register_of) if name in focus]
    against_columns = [i for i, name in enumerate(register_of) if name in against]
    tokens = {name: 0 for name in registers}
    focus_total = 0
    against_total = 0
    rows: List[Tuple[float, str, int, int]] = []
    for surface, row in zip(types.surfaces, types.counts):
        for i, value in enumerate(row):
            tokens[register_of[i]] += value
        a = sum(row[i] for i in focus_columns)
        b = sum(row[i] for i in against_columns)
        focus_total += a
        against_total += b
        rows.append((0.0, surface, a, b))
    scored: List[Tuple[float, str, int, int]] = []
    for _, surface, a, b in rows:
        score = math.log((a + 0.5) / focus_total) - math.log((b + 0.5) / against_total)
        scored.append((score, surface, a, b))
    listed = sorted((r for r in scored if r[2] >= min_count), key=lambda r: (-r[0], r[1]))
    by_frequency = sorted(scored, key=lambda r: (-r[2], r[1]))
    shares: Dict[str, object] = {}
    for ratio in (4.0, 16.0):
        limit = math.log(ratio)
        shares["focus_tokens_in_words_%dx_more_frequent" % ratio] = (
            sum(r[2] for r in scored if r[0] >= limit) / focus_total
        )
    for size in (1000, 5000, 20000):
        head = by_frequency[:size]
        shares["top_%d_focus_words_never_seen_in_against" % size] = sum(1 for r in head if r[3] == 0) / len(head)
        shares["top_%d_focus_words_16x_more_frequent" % size] = sum(1 for r in head if r[0] >= math.log(16.0)) / len(head)
    return {
        "counts_tag": tag,
        "focus": list(focus),
        "against": list(against),
        "tokens_by_register": tokens,
        "focus_tokens": focus_total,
        "against_tokens": against_total,
        "shares": shares,
        "over_represented": [
            {"word": w, "focus": a, "against": b, "ratio": round(math.exp(score), 1)} for score, w, a, b in listed[:top]
        ],
    }


def main(argv: Optional[List[str]] = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawTextHelpFormatter)
    parser.add_argument("--data-dir", type=Path, default=os.environ.get("AKSHAR_LING_DATA"))
    sub = parser.add_subparsers(dest="command", required=True)
    p = sub.add_parser("sets", help="write the evaluation inputs")
    p.add_argument("--fleurs-dir", type=Path, default=os.environ.get("AKSHAR_FLEURS_DIR"), required=False)
    p.add_argument("--tag", default="all")
    for command, text in (("run", "measure a model or a run-time mixture"), ("fit", "fit mixture weights"),
                          ("shipped", "measure the predictor that ships today")):
        p = sub.add_parser(command, help=text)
        p.add_argument("--class-path", default=os.environ.get("AKSHAR_LMEVAL_CP"), help="lmeval.jar and the core jar")
        if command == "shipped":
            p.add_argument("--akd", default="-", help="binary lexicon file, or - for the built-in data")
            p.add_argument("--label", default="shipped")
            continue
        p.add_argument("--model", required=True, help="FILE[,FILE...][=w,w...], relative to <data-dir>/lm")
        if command == "fit":
            p.add_argument("--text", type=Path, help="prepared text to fit on (default: the fit set)")
            continue
        p.add_argument("--label", required=True, help="name of the result file")
        p.add_argument("--no-speed", action="store_true")
        p.add_argument("--map", action="store_true", help="read the models through a memory mapping")
        p.add_argument("--phrases", type=Path, help="a file of phrases, one a line (never committed)")
        p.add_argument("--tag", default="all")
    p = sub.add_parser("reference", help="text measurements with the Python reference reader (no JVM)")
    p.add_argument("--model", required=True, help="FILE[,FILE...][=w,w...], relative to <data-dir>/lm")
    p.add_argument("--label", required=True, help="name of the result file")
    p = sub.add_parser("reference-fit", help="mixture weights with the Python reference reader (no JVM)")
    p.add_argument("--model", required=True, help="FILE,FILE[,FILE...], relative to <data-dir>/lm")
    p.add_argument("--text", type=Path, help="prepared text to fit on (default: the fit set)")
    p = sub.add_parser("bias", help="words one register uses far more than others (from the type counts)")
    p.add_argument("--tag", default="all")
    p.add_argument("--focus", action="append", required=True, help="a register, for example news-web")
    p.add_argument("--against", action="append", required=True, help="a register to compare with")
    p.add_argument("--label", required=True)
    p.add_argument("--top", type=int, default=300)
    args = parser.parse_args(argv)
    if args.data_dir is None:
        parser.error("--data-dir (or AKSHAR_LING_DATA) is required")
    data_dir = Path(args.data_dir)
    if args.command == "bias":
        results = register_bias(data_dir, args.tag, args.focus, args.against, args.top)
        out = data_dir / "lm" / "eval"
        out.mkdir(parents=True, exist_ok=True)
        (out / (args.label + ".json")).write_text(json.dumps(results, ensure_ascii=False, indent=2) + "\n", "utf-8")
        print(json.dumps({k: v for k, v in results.items() if k != "over_represented"}, ensure_ascii=False))
        return 0
    if args.command == "sets":
        if args.fleurs_dir is None:
            parser.error("--fleurs-dir (or AKSHAR_FLEURS_DIR) is required")
        print(json.dumps(write_sets(data_dir, Path(args.fleurs_dir), args.tag), ensure_ascii=False, indent=2))
        return 0
    if args.command == "reference-fit":
        _, paths = model_spec(data_dir, args.model)
        text = args.text or (eval_dir(data_dir) / "fit.txt")
        print(json.dumps(reference_fit([aklm.AklmModel(path.read_bytes()) for path in paths], text)))
        return 0
    if args.command == "reference":
        results = run_reference(data_dir, args.model)
        out = data_dir / "lm" / "eval"
        out.mkdir(parents=True, exist_ok=True)
        (out / (args.label + ".json")).write_text(json.dumps(results, ensure_ascii=False, indent=2) + "\n", "utf-8")
        print(json.dumps(results, ensure_ascii=False))
        return 0
    if not args.class_path:
        parser.error("--class-path (or AKSHAR_LMEVAL_CP) is required")
    if args.command == "fit":
        print(json.dumps(fit_weights(data_dir, args.model, args.class_path, args.text)))
        return 0
    if args.command == "shipped":
        results = run_shipped(data_dir, args.akd, args.class_path)
    else:
        results = run_model(data_dir, args.model, args.class_path, not args.no_speed, args.phrases, args.tag, args.map)
    out = data_dir / "lm" / "eval"
    out.mkdir(parents=True, exist_ok=True)
    (out / (args.label + ".json")).write_text(json.dumps(results, ensure_ascii=False, indent=2) + "\n", "utf-8")
    print(json.dumps({k: v for k, v in results.items() if k != "phrases"}, ensure_ascii=False))
    return 0


if __name__ == "__main__":
    sys.exit(main())
