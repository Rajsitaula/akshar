#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# Licensed under the Apache License, Version 2.0
"""Fits the per-rule priors of derived form weights and measures how well they reproduce stored weights.

A form that the lexicon does not store gets its ranking weight from its root:

    weight(form) = weight(root) - steps(rule) * STEP,   kept between FLOOR and MAX_DERIVED

Lexicon weights are a linear scale of the logarithm of a word's probability (``weighting.py``,
step 5), so a fixed number of steps is a fixed ratio "this rule's form is so many times rarer than
its root": the share of the rule among the uses of a root. ``steps`` is a whole number from
MIN_STEPS to MAX_STEPS (five bits) per rule; it is negative for a form that is more frequent than
the dictionary form of its root (``गरेको`` beside ``गर्नु``). A rule is the label the engine gives an
analysis, for example ``NOUN.CASE:को`` or ``VERB.PRESENT.THIRD:्छ``; a rule with few examples falls
back to its category (``NOUN.CASE``) and then to one default.

Input: ``plan.tsv`` written by ``MorphologyStorageCli split`` from a lexicon that stores its forms
(columns form, weight, flags, root, root_weight, root_flags, rule, derived_weight, needs_listing).
The stored weights come from the corpus counts of the dictionary build, so the priors are corpus
estimates of how often each rule is used. The fit uses the roots whose hash is even and is
measured on the others, which it has not seen.

    python3 tools/dict-pipeline/fit_rule_priors.py plan.tsv --kotlin RulePriorTable.kt --report report.json
"""
from __future__ import annotations

import argparse
import collections
import hashlib
import json
import math
from typing import Dict, Iterable, List, Sequence, Tuple

STEP = 20            # weight units per step; must equal RulePriors.STEP in the engine
MIN_STEPS = -8
MAX_STEPS = 23
FLOOR = 4            # the smallest stored weight (file weight 1 on the 1..1000 scale)
MAX_DERIVED = 700    # must equal MorphWeights.MAX_DERIVED
UNLISTED_ROOT = 400  # must equal MorphWeights.UNLISTED_ROOT_WEIGHT
MIN_RULE_ROWS = 40   # a rule with fewer examples uses its category
MIN_CATEGORY_ROWS = 20

Row = Tuple[str, int, str, int, str]  # form, weight, root, root weight, rule


def read_plan(path: str) -> List[Row]:
    rows: List[Row] = []
    with open(path, encoding="utf-8") as f:
        next(f)
        for line in f:
            c = line.rstrip("\n").split("\t")
            rows.append((c[0], int(c[1]), c[3], int(c[4]), c[6]))
    return rows


def derive(root_weight: int, steps: int) -> int:
    root = root_weight if root_weight > 0 else UNLISTED_ROOT
    return max(FLOOR, min(MAX_DERIVED, root - steps * STEP))


def loss(rows: Sequence[Row], steps: int) -> float:
    return sum(abs(derive(r[3], steps) - r[1]) for r in rows)


def best_steps(rows: Sequence[Row]) -> int:
    return min(range(MIN_STEPS, MAX_STEPS + 1), key=lambda s: (loss(rows, s), abs(s)))


def in_fit_half(root: str) -> bool:
    return hashlib.sha1(root.encode("utf-8")).digest()[0] % 2 == 0


def fit(rows: Sequence[Row]) -> Tuple[Dict[str, int], Dict[str, int], int]:
    by_rule: Dict[str, List[Row]] = collections.defaultdict(list)
    by_category: Dict[str, List[Row]] = collections.defaultdict(list)
    for r in rows:
        by_rule[r[4]].append(r)
        by_category[r[4].split(":", 1)[0]].append(r)
    default = best_steps(rows)
    categories = {c: best_steps(v) for c, v in by_category.items() if len(v) >= MIN_CATEGORY_ROWS}
    rules = {}
    for rule, v in by_rule.items():
        if len(v) < MIN_RULE_ROWS:
            continue
        steps = best_steps(v)
        if steps != categories.get(rule.split(":", 1)[0], default):
            rules[rule] = steps
    return rules, categories, default


def steps_of(rule: str, table: Tuple[Dict[str, int], Dict[str, int], int]) -> int:
    rules, categories, default = table
    if rule in rules:
        return rules[rule]
    return categories.get(rule.split(":", 1)[0], default)


def ranks(values: Sequence[float]) -> List[float]:
    order = sorted(range(len(values)), key=lambda i: values[i])
    out = [0.0] * len(values)
    i = 0
    while i < len(order):
        j = i
        while j + 1 < len(order) and values[order[j + 1]] == values[order[i]]:
            j += 1
        for k in range(i, j + 1):
            out[order[k]] = (i + j) / 2.0 + 1.0
        i = j + 1
    return out


def spearman(a: Sequence[float], b: Sequence[float]) -> float:
    ra, rb = ranks(a), ranks(b)
    ma, mb = sum(ra) / len(ra), sum(rb) / len(rb)
    cov = sum((x - ma) * (y - mb) for x, y in zip(ra, rb))
    va = math.sqrt(sum((x - ma) ** 2 for x in ra))
    vb = math.sqrt(sum((y - mb) ** 2 for y in rb))
    return cov / (va * vb) if va > 0 and vb > 0 else float("nan")


def pair_agreement(stored: Sequence[int], derived: Sequence[int], limit: int = 400_000) -> Tuple[float, int]:
    """Share of pairs with different stored weights that the derived weights order the same way
    (a derived tie counts as half). Pairs are taken at fixed strides, not at random."""
    n = len(stored)
    agree, total = 0.0, 0
    stride = max(1, (n * (n - 1) // 2) // limit)
    k = 0
    for i in range(n):
        for j in range(i + 1 + (k % stride), n, stride):
            if stored[i] == stored[j]:
                continue
            total += 1
            d = (derived[i] - derived[j]) * (stored[i] - stored[j])
            agree += 1.0 if d > 0 else 0.5 if d == 0 else 0.0
        k += 1
    return (agree / total if total else float("nan")), total


def measure(rows: Sequence[Row], table: Tuple[Dict[str, int], Dict[str, int], int]) -> Dict[str, object]:
    stored = [r[1] for r in rows]
    derived = [derive(r[3], steps_of(r[4], table)) for r in rows]
    diff = [abs(d - s) for d, s in zip(derived, stored)]
    attested = [i for i, s in enumerate(stored) if s > FLOOR]
    agreement, pairs = pair_agreement([stored[i] for i in attested], [derived[i] for i in attested])
    return {
        "forms": len(rows),
        "forms_above_floor": len(attested),
        "spearman_all": round(spearman(stored, derived), 4),
        "spearman_above_floor": round(spearman([stored[i] for i in attested], [derived[i] for i in attested]), 4),
        "pair_agreement_above_floor": round(agreement, 4),
        "pairs_compared": pairs,
        "within_one_step": round(sum(1 for x in diff if x <= STEP) / len(diff), 4),
        "within_five_steps": round(sum(1 for x in diff if x <= 5 * STEP) / len(diff), 4),
        "floor_forms_derived_at_floor": round(
            sum(1 for s, d in zip(stored, derived) if s == FLOOR and d == FLOOR) / max(1, len(rows) - len(attested)), 4),
        "mean_abs_difference": round(sum(diff) / len(diff), 2),
        "mean_abs_difference_above_floor": round(sum(diff[i] for i in attested) / max(1, len(attested)), 2),
    }


def kotlin(table: Tuple[Dict[str, int], Dict[str, int], int], source: str) -> str:
    rules, categories, default = table

    def block(name: str, mapping: Dict[str, int]) -> str:
        by_steps: Dict[int, List[str]] = collections.defaultdict(list)
        for key, steps in mapping.items():
            by_steps[steps].append(key)
        lines = [f"    val {name}: Map<String, Int> = HashMap<String, Int>({max(16, len(mapping) * 2)}).apply {{"]
        for steps in sorted(by_steps):
            lines.append(f"        put({steps},")
            row = "           "
            for key in sorted(by_steps[steps]):
                item = f' "{key}",'
                if len(row) + len(item) > 116:
                    lines.append(row)
                    row = "           "
                row += item
            lines.append(row)
            lines.append("        )")
        lines.append("    }")
        return "\n".join(lines)

    return f'''/*
 * Copyright (C) 2026 The Akshar Contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package org.akshar.linguistics.morph

/**
 * Generated by `tools/dict-pipeline/fit_rule_priors.py` from {source}. Do not edit by hand: fit
 * again and replace the file. Each number is how many steps of [RulePriors.STEP] a form made by
 * that rule lies below its root on the weight scale, {MIN_STEPS} to {MAX_STEPS} (five bits); a
 * negative number is a form that is more frequent than the dictionary form of its root.
 */
internal object RulePriorTable {{
    /** Steps for a rule that is in neither table. */
    const val DEFAULT_STEPS: Int = {default}

{block("BY_CATEGORY", categories)}

{block("BY_RULE", rules)}

    private fun HashMap<String, Int>.put(steps: Int, vararg keys: String) {{
        for (key in keys) this[key] = steps
    }}
}}
'''


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    parser.add_argument("plan")
    parser.add_argument("--kotlin", default="")
    parser.add_argument("--report", default="")
    parser.add_argument("--source", default="the committed Nepali dictionary")
    args = parser.parse_args()
    rows = read_plan(args.plan)
    fit_rows = [r for r in rows if in_fit_half(r[2])]
    held_rows = [r for r in rows if not in_fit_half(r[2])]
    half_table = fit(fit_rows)
    full_table = fit(rows)
    flat = ({}, {}, half_table[2])
    report = {
        "plan": args.plan,
        "step": STEP,
        "rules_in_table": len(full_table[0]),
        "categories_in_table": len(full_table[1]),
        "default_steps": full_table[2],
        "held_out_roots__fit_on_other_half": measure(held_rows, half_table),
        "held_out_roots__one_prior_for_all_rules": measure(held_rows, flat),
        "all_forms__fit_on_all": measure(rows, full_table),
    }
    print(json.dumps(report, ensure_ascii=False, indent=1))
    if args.report:
        with open(args.report, "w", encoding="utf-8") as f:
            json.dump(report, f, ensure_ascii=False, indent=1)
    if args.kotlin:
        with open(args.kotlin, "w", encoding="utf-8") as f:
            f.write(kotlin(full_table, args.source))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
