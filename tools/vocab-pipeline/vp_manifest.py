#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""``MANIFEST.json`` of a run: inputs with checksums, the code, the counts of every stage, the files.

The manifest holds no time stamp, so a second run over the same inputs with the same code writes
the same bytes. Wall time and peak memory of the stages are measurements of one machine at one
moment; they stay in the run's work folder (``timing/``) and are printed in the report.
"""

from __future__ import annotations

import subprocess
from pathlib import Path
from typing import Dict, List, Sequence, Tuple

import vp_common as vc
import vp_registry as vr

STAGE_ORDER = ("registry", "normalize", "attest", "morph", "variants", "neighbours", "rules", "ocr", "context",
               "categories", "frequency", "fit", "properties", "outputs", "evaluate", "sample", "negatives", "overlap",
               "coverage")


# What each column of the delivered files holds. A consumer reads a file by its header, never by
# position; the manifest prints the header of every file and these notes beside it.
_REGISTER_LIST = ("comma-separated integers, one per register in the order of registers.detail_registers of this "
                  "manifest; only running-text sources have a register")
COLUMN_NOTES: Dict[str, str] = {
    "word": "the word after normalization (NFC, joiners kept only where they change the shape)",
    "validity": "diagnostic score of a fit on labelled words, 0 to 1; no band and no list depends on it",
    "validity_band": "high, valid, unverified, not-vocabulary or other-language; decided by validity_basis",
    "validity_basis": "the evidence route (evidence:...) or the rule (rule:...) that decided the band",
    "validity_band_strict": "the band by the strict reading (validity_readings of this manifest): the curated status "
                            "of every origin as the policy file writes it, source by source, the route "
                            "curated-documents counting documents inside curated sources only, the rules a to d "
                            "for lists and the revised spelling level; never above validity_band, except for a "
                            "form that a ruling of the owner accepts (the short-u plural marker)",
    "validity_basis_strict": "the route or rule that decided validity_band_strict",
    "curated_docs": "documents that show the word inside the sources that the first reading counts as curated "
                    "(summed over those sources, so an upper bound like docs)",
    "curated_docs_strict": "the same inside the sources that the strict reading counts as curated",
    "spelling_alternative": "where the spelling stands between an accepted alternative and a confirmed mistake: "
                            "accepted (a rule accepts it beside another spelling), candidate (level weaker-variant, "
                            "different from the widest spelling of its cluster only by the nasal sign, vowel length, "
                            "ba/va, a sibilant or a final halanta: a candidate for an accepted alternative, not a "
                            "mistake), weaker (level weaker-variant, different in another class), open (no rule "
                            "decides and no spelling is far ahead), mistake (a rule or the engine names it); - for "
                            "a word outside these cases",
    "strict_steps": "the strict validity read seven ways, one letter each (h high, v valid, - neither), in the order "
                    "of stages.properties.strict_steps.steps: the strict reading of run r3d, the rules a, b, c and d "
                    "for lists each alone, the revised spelling level alone, and all together; the last letter is "
                    "validity_band_strict",
    "spelling_strict": "the spelling level by the revised spelling step (the values of spelling): the owner's "
                       "ruling on the short-u plural marker, as-spoken forms, list asymmetry in a variant cluster "
                       "and far more frequent twins one hand slip away are read on top of the first reading; the "
                       "column spelling is unchanged",
    "spelling_strict_evidence": "what the revised level rests on, in words",
    "standard_form": "the spelling a correction or a suggestion would name instead of this one (the standard form "
                     "of an accepted alternative or an as-spoken form, the target of a mistake, the far more used "
                     "spelling or twin of a candidate), else -; recorded, never applied by the pipeline",
    "spelling_revision": "the fact that changed the level in the revised step: ruling:plural-haru, as-spoken-pair, "
                         "cluster-list-asymmetry, list-entry-with-a-twin, twin-behind-an-undecided-cluster, stem; "
                         "- when the level is that of the first reading",
    "orthography": "orthographic confidence, the kind of spelling by the revised step: rule-standard, supported, "
                   "accepted (beside another, neither preferred), accepted-alternative (accepted, standard_form is "
                   "the standard), colloquial (an as-spoken form with its standard form), historical (no source "
                   "marks one: no row), unchallenged, open (nothing decides), candidate (a far more used spelling "
                   "exists; not confirmed as a mistake), mistake (a rule or the engine names it), unknown (scanned "
                   "text only)",
    "recognition": "recognition eligibility: yes (the strict reading validates the word and no rule calls it a "
                   "mistake), candidate (only the first reading validates it: recognisable, never preferred), no",
    "suggestion": "suggestion eligibility by validity and spelling: yes (recognition yes and a firm spelling), "
                  "secondary (an accepted alternative or colloquial form: after its standard form), doubted (an "
                  "open spelling), no; the tier still decides whether a word is offered at all",
    "correction": "correction confidence, the side of a correction the word may stand on: target (a firm spelling), "
                  "source:auto (a confirmed mistake with its standard form: the only kind to replace unasked), "
                  "source:explicit (an accepted alternative or colloquial form: only an explicit check names the "
                  "standard), source:offer (a candidate: the standard form may be offered beside it), none",
    "production_row": "yes when the word is a row of production-cleared.tsv.gz (the first reading validates it with "
                      "an acceptable spelling), no when only the revised spelling step or the candidate status "
                      "makes it recognisable (the words of recognition-added.tsv.gz)",
    "strict_note": "- when the strict reading validates the row and every row it leans on; not-in-strict when it "
                   "does not validate the row; root-not-in-strict when it validates the row but not the root the "
                   "engine recognises it from, or not the entry in common use that makes it INFLECTED",
    "spelling": "spelling level: rule-preferred, supported, accepted-both, secondary-variant, unchallenged, "
                "undecided, contested, weaker-variant, ocr-only, suspect, misspelling, joined",
    "spelling_evidence": "what the spelling level rests on, in words",
    "spelling_target": "the spelling a mistake or variant points to when one is known, else -",
    "freq_confidence": "how well the frequency is known: high (count at least 100 in two or more text groups), medium "
                       "(count at least 5), low, none",
    "freq_rse": "relative standard error of the count, the figure behind freq_confidence",
    "w_all": "weight 1 to 1000 from all running-text sources (experimental until statistics of internal sources "
             "are cleared)",
    "w_cleared": "weight 1 to 1000 from cleared sources (class production or pack): the weight for a shipped "
                 "dictionary",
    "pm_pooled_all": "occurrences per million words over all sources, every register counted by its tokens "
                     "(smoothed; 0 for a word that no text shows)",
    "pm_balanced_all": "occurrences per million words over all sources with every register given the same share "
                       "(registers.weighting of this manifest)",
    "pm_pooled_cleared": "the pooled rate over cleared sources only",
    "pm_balanced_cleared": "the register-balanced rate over cleared sources only",
    "n_sources": "sources that attest the word",
    "n_groups": "independent origin groups among them (sources of one origin count once)",
    "sources": "indices of the attesting sources in registry.tsv, comma-separated",
    "groups": "indices of the attesting origin groups (group_index of registry.tsv), comma-separated",
    "count_all": "occurrences summed over all sources that carry counts",
    "count_cleared": "occurrences summed over cleared sources (class production or pack)",
    "docs": "documents summed over the sources that count documents; sources of one origin can repeat a "
            "document, so this is an upper bound of distinct documents",
    "text_groups": "independent origin groups that show the word in running text",
    "text_groups_cleared": "the same among cleared sources (class production or pack)",
    "detail_counts_all": "occurrences per register over all sources; " + _REGISTER_LIST,
    "detail_counts_cleared": "occurrences per register over cleared sources (class production or pack); "
                             + _REGISTER_LIST,
    "detail_docs_all": "documents per register over all sources (summed over sources, see docs); " + _REGISTER_LIST,
    "detail_docs_cleared": "documents per register over cleared sources (class production or pack); " + _REGISTER_LIST,
    "n_ocr_sources": "attesting sources whose text a program read from page images",
    "n_groups_without_ocr": "independent origin groups left when those sources are set aside",
    "distribution": "eligible (the cleared production list), eligible:unresolved-only (attested only by sources "
                    "with unresolved bulk terms: the larger list alone) or not-eligible:restricted-only",
    "sole_source": "id of the only attesting source, - when there are several",
    "kind": "root, observed-form or unanalysed",
    "stored": "how the production list keeps the word: root, entry:unanalysed, form:stored-frequent, "
              "form:stored-not-recognised or form:recognised-at-run-time",
    "stem": "the stem the engine reads the word from, - without a reading",
    "rule": "the engine's rule id of that reading (a suffix after @ names a variant or a known mistake)",
    "morph_status": "root-known, form-of-known-root, form-of-unknown-root or unanalysed",
    "listed": "1 when the word is in the pinned open list",
    "stem_groups": "independent origin groups that attest the word when other words are regular forms of it, else 0",
    "n_forms": "attested regular forms that have this word as their stem",
    "generated_rule": "rule id under which a generator produced the form, - when none did",
    "category": "loanword, proper-noun, other-language, number, unit or bound-marker; - when none",
    "marks": "every mark of that kind the word has (a word has one category and can have several marks)",
    "name_kinds": "place, person, organisation, other: kinds of name lists that hold the word",
    "language": "code of another language (hi, dty, mai, sa) when there is positive evidence that the word is used as "
                "that language only; - otherwise",
    "ctx_n": "occurrences in the context sample of running text",
    "ctx_nepali": "of those, occurrences in sentences called Nepali by their function words",
    "ctx_left": "distinct left neighbours in the context sample",
    "ctx_right": "distinct right neighbours in the context sample",
    "ctx_chunks": "corpus chunks of the context sample that show the word",
    "ctx_function": "occurrences next to a Nepali function word",
    "rules": "spelling rules the word breaks or that decide its cluster, comma-separated",
    "variant_status": "what the rules say inside the variant cluster: preferred, accepted-both, accepted-variant, misspelling, "
                      "undecided; - outside a cluster",
    "variant_kinds": "the variations that join the cluster (vowel length, nasal, sibilant, ba/va, ...)",
    "cluster_anchor": "the most widely used spelling of the cluster; a fact about use, not a judgement",
    "twin": "the far more frequent word one slip away, - when there is none",
    "starter": "1 when the word is in a starter word list of the engine",
    "tier": "tier name by the rules of the dictionary build (COMMON, INFLECTED, PROPER_NOUN, RARE, UNVERIFIED, "
            "BOUND_MARKER) from the evidence of all sources; - for a word that is not validated or whose spelling "
            "level keeps it out; the validity band and the spelling level do not change it (tiers of this manifest)",
    "flags": "the flags byte of the dictionary build for tier (tier in the high four bits)",
    "tier_rule": "the statement of the tier rules that decided tier",
    "tier_strict": "tier, with a contested or undecided spelling stored as UNVERIFIED (recognized, never offered)",
    "flags_strict": "the flags byte for tier_strict",
    "tier_cleared": "the tier by the same rules from the evidence of cleared sources only (count_cleared, "
                    "text_groups_cleared, the cleared rates)",
    "flags_cleared": "the flags byte for tier_cleared",
    "tier_rule_cleared": "the statement that decided tier_cleared",
    "tier_cleared_strict": "tier_cleared, with a contested or undecided spelling stored as UNVERIFIED",
    "flags_cleared_strict": "the flags byte for tier_cleared_strict",
    "label": "label of an earlier review round (valid, invalid, misspelling), - when none",
    "label_judge": "who gave it: rule, ai:<reader>, ai-agreement or human",
    "why": "rare, literary or both: why the word is in rare-literary.tsv.gz",
}
# Columns of the tables that are not word tables, and columns whose name means something else there.
FILE_NOTES: Dict[str, Dict[str, str]] = {
    "reading-corrections.tsv": {
        "input": "a spelling that is not a row of the production list",
        "preferred": "the spelling it points to: a word the strict reading validates with a firm spelling",
        "kind": "misspelling, joiner, conjunct-order, eyelash or variant: how the two differ",
        "source_class": "what the input is by the revised spelling step: mistake, accepted, colloquial, candidate "
                        "or weaker",
        "apply": "auto (a confirmed mistake: the only rows a keyboard may apply unasked), explicit (an accepted "
                 "alternative or colloquial form: recognised as typed, never replaced; an explicit grammar or "
                 "spelling check may name the standard form), offer (a candidate: never applied)",
    },
    "ambiguous-queue.tsv": {
        "rank": "position in the review queue, by reach",
        "reason": "why the case is in the review queue",
        "question": "what a reviewer is asked to decide",
        "candidate": "the other spelling the question is about",
        "evidence": "the evidence of the queued word, in words",
    },
    "generated-forms.tsv.gz": {
        "form": "a form a generator produced",
        "rule": "rule id under which the generator produced it",
        "generator": "which generator produced it",
        "attested": "1 when a source also shows the form",
    },
    "rejected-malformed.tsv.gz": {
        "token": "a raw token that normalization rejected",
        "normalized": "what normalization made of it",
        "reasons": "why it was rejected, comma-separated",
        "sources": "ids of the sources that show it, comma-separated",
        "count": "its occurrences",
    },
    "registry.tsv": {
        "index": "position among the used sources (the numbers of the column sources), -1 when skipped",
        "id": "source id (the folder name)",
        "status": "used, or skipped with the reason",
        "class": "production, pack or internal; production and pack are the cleared sources",
        "kind": "what the source is (running text, word list, dictionary, ...)",
        "register": "an older, coarser register of the source; read by nothing since the weights use register_detail",
        "evidence": "text, text-derived-list, lexical, fragments, strings, names or as-spoken: what an entry is evidence of "
                    "(as-spoken: a transcript column that spells speech as heard; next to another source it adds "
                    "nothing to a word but its name in the list of sources)",
        "language": "ne, or the code of another variety",
        "names_kind": "kind of name list, empty for other sources",
        "bulk_distribution": "cleared, unresolved or restricted: the terms for redistributing the source's list",
        "bulk_reason": "where that statement comes from",
        "origin_group": "sources of one origin share a group and count as one attestation",
        "group_index": "index of the origin group (the numbers of the column groups)",
        "tokens": "word tokens of the source when it carries counts",
        "types_declared": "distinct words the source declares",
        "types_sha256": "checksum of the source's word table",
        "licence": "the licence as the source states it",
        "register_detail": "register of the source (registers.detail_registers): the evidence columns and the "
                           "parts of the weights and rates",
        "ocr": "1 when a program read the text from page images",
    },
}
HEADER_STARTS = ("word", "rank", "form", "token", "index", "input")


def header_of(first_line: str) -> List[str]:
    """The header of a delivered table from its first line that is not a comment; empty when it has none."""
    cells = first_line.rstrip("\n").split("\t")
    return cells if cells[0] in HEADER_STARTS else []


def registers(sources: Sequence[vr.Source], attest: Dict[str, object]) -> Dict[str, object]:
    """Which registers the evidence columns have, in which order, and which sources feed each."""
    by_register: Dict[str, Dict[str, List[str]]] = {
        name: {"sources": [], "cleared_sources": []} for name in vc.DETAIL_REGISTERS}
    for s in sources:
        if s.used and s.evidence == "text":
            by_register[s.detail]["sources"].append(s.id)
            if s.cleared:
                by_register[s.detail]["cleared_sources"].append(s.id)
    return {
        "detail_registers": list(vc.DETAIL_REGISTERS),
        "columns": ["detail_counts_all", "detail_counts_cleared", "detail_docs_all", "detail_docs_cleared"],
        "files": ["production-cleared.tsv.gz", "research.tsv.gz"],
        "how_to_read": "each of the four columns is a comma-separated list of integers, one per entry of "
                       "detail_registers in that order; counts are occurrences, docs are documents summed over the "
                       "sources of the register; all is every running-text source, cleared only the sources of class "
                       "production or pack; a word list, a dictionary or a list of names has no register",
        "registers_are_exclusive": "a source belongs to one register; conversational-written-discussion (talk "
                                   "pages) and conversational-scripted-instruction (tutorial subtitles) are not "
                                   "part of conversational; mixed is running text of no single register",
        "sources_by_register": by_register,
        "tokens_all": attest.get("detail_register_tokens_all", "NOT_MEASURED"),
        "tokens_cleared": attest.get("detail_register_tokens_cleared", "NOT_MEASURED"),
        "words_all": attest.get("detail_register_types_all", "NOT_MEASURED"),
        "words_cleared": attest.get("detail_register_types_cleared", "NOT_MEASURED"),
        "weighting": {
            "parts": "every register of detail_registers that has text is one part of the weight model "
                     "(tools/dict-pipeline/weighting.py); the constants of each part are in stages.frequency",
            "pooled_rate": "pm_pooled_*: the smoothed rates of the parts averaged by their tokens, so the largest "
                           "registers (news, web, mixed) decide it",
            "balanced_rate": "pm_balanced_*: Rosengren's adjusted frequency over the parts with equal shares, after "
                             "each part's count was shrunk towards the pooled rate (gamma-Poisson, shape fitted on "
                             "the data); a part has one share in the number of parts with text, whatever its size, "
                             "and a small part cannot move a word far on a few occurrences",
            "weights": "w_all and w_cleared are the balanced rate on a log scale from 1 to 1000",
            "tier_rate": "the tier rule reads the larger of the pooled and the balanced rate",
            "sub_registers": "talk pages and scripted tutorial subtitles are parts of their own, so neither speaks "
                             "for conversation; no column compares one register with another",
            "to_recompute": "the counts per part of a word are detail_counts_all and detail_counts_cleared; the "
                            "tokens per part are tokens_all and tokens_cleared",
        },
    }


def tiers_section(properties: Dict[str, object], outputs: Dict[str, object]) -> Dict[str, object]:
    """How the tier columns were decided and how a build chooses among them."""
    production = outputs.get("production", {}) if isinstance(outputs.get("production"), dict) else {}
    return {
        "rule": properties.get("tier_rule", "NOT_MEASURED"),
        "one_rule": "the tier is decided by tools/dict-pipeline/tiers.py and by nothing else; vp_tiers.py of this "
                    "pipeline says which of its facts fills which field of that rule",
        "not_inputs": "validity_band and spelling are columns of their own and change no tier",
        "columns": {
            "tier, flags, tier_rule": "evidence of all sources; a doubted spelling keeps its tier",
            "tier_strict, flags_strict": "the same; spelling contested or undecided stored as UNVERIFIED",
            "tier_cleared, flags_cleared, tier_rule_cleared": "evidence of cleared sources only",
            "tier_cleared_strict, flags_cleared_strict": "the same; a doubted spelling stored as UNVERIFIED",
        },
        "choosing": "a build picks one pair of columns; nothing has to be computed again. A third policy, holding "
                    "back undecided spellings only (what run r3 delivered), is tier_strict where spelling is "
                    "undecided and tier elsewhere. Which policy serves typing best is NOT_MEASURED",
        "offered_tiers": "COMMON, INFLECTED, PROPER_NOUN; RARE is offered with a penalty and never predicted; "
                         "UNVERIFIED is recognized and never offered",
        "rows_by_tier": production.get("by_tier_variant", "NOT_MEASURED"),
        "doubted_spellings_by_tier": properties.get("doubted_spellings_by_tier", "NOT_MEASURED"),
    }


def readings_section(properties: Dict[str, object], outputs: Dict[str, object]) -> Dict[str, object]:
    """The two readings of the validity: what each column pair means and which origins each counts as curated."""
    production = outputs.get("production", {}) if isinstance(outputs.get("production"), dict) else {}
    return {
        "columns": {
            "validity_band, validity_basis": "the first reading, the one of every run up to r3c: an origin group "
                                             "counts as curated unless the policy listed it as uncurated before run "
                                             "r3d, every source of a curated group counts, and the route "
                                             "curated-documents asks for three documents in all sources together",
            "validity_band_strict, validity_basis_strict": "the strict reading: the status of every origin group "
                                                           "as sources_policy.json writes it (curated_groups, "
                                                           "uncurated_groups, uncurated_sources), counted source "
                                                           "by source, and the route curated-documents asks for "
                                                           "three documents inside curated sources; since run r3e "
                                                           "also the rules a to d for lists and the revised "
                                                           "spelling level (strict_steps of this manifest shows "
                                                           "each step alone)",
        },
        "row_sets": "every list holds the rows of the first reading, and the kinds, the stored marks, the weights "
                    "and the tiers are those of the first reading. A build that wants the strict reading keeps the "
                    "rows whose validity_band_strict is high or valid and reads strict_note of the production list",
        "nothing_is_deleted": "a word the strict reading does not validate stays in every table with its evidence; "
                              "its strict band is unverified",
        "one_source_is_enough": "one curated origin with three documents inside its curated sources validates a "
                                "word in both readings",
        "what_it_is_not": "neither reading is a clearance: distribution is a column of its own. Which reading "
                          "serves typing better is NOT_MEASURED",
        "curation": properties.get("curation", "NOT_MEASURED"),
        "words_by_strict_band": (properties.get("strict_reading") or {}).get(  # type: ignore[union-attr]
            "words_by_validity_band", "NOT_MEASURED") if isinstance(properties.get("strict_reading"), dict)
        else "NOT_MEASURED",
        "production_list_by_the_strict_reading": production.get("strict_reading", "NOT_MEASURED"),
        "rare_words": "no route of either reading asks for a number of occurrences or of documents of the word as "
                      "such: the cut-off of the route curated-documents says how much edited text must show a word "
                      "that nothing else vouches for. stages.properties.rare_words_by_route counts the validated "
                      "words of both readings by route and occurrences",
    }


PRODUCTION_GUIDE: Dict[str, str] = {
    "file": "production-cleared.tsv.gz: one row per validated word with an acceptable spelling that may be distributed",
    "cleared_list": "the rows whose distribution is eligible; the rows with eligible:unresolved-only belong to the "
                    "larger list alone and wait for the owner's ruling",
    "root_or_form": "kind (root, observed-form, unanalysed), stem and rule (the engine's reading), stored (whether "
                    "the engine recognises the form from its root on the device)",
    "tier": "four pairs of tier and flags columns, see tiers of this manifest",
    "weights": "w_cleared and w_all; their inputs per register are detail_counts_cleared and detail_counts_all with "
               "registers.tokens_cleared and registers.tokens_all; the rates are the pm_ columns",
    "spelling": "the spelling level; contested and undecided are the doubted levels that the strict tier holds back. "
                "spelling_alternative tells an accepted alternative (accepted) from an open pair (open); candidates "
                "for accepted alternatives have the level weaker-variant and are not rows of this file: they are in "
                "research.tsv.gz and validated.tsv.gz with spelling_alternative candidate",
    "validity": "validity_band (high or valid) and validity_basis (the evidence route); validity_band_strict, "
                "validity_basis_strict and strict_note for a build that reads the strict reading "
                "(validity_readings of this manifest)",
    "five_properties": "one row carries them all: lexical validity (validity_band, validity_band_strict, "
                       "strict_steps), orthographic confidence (orthography, spelling_strict, standard_form), "
                       "recognition eligibility (recognition), suggestion eligibility (suggestion, beside the tier "
                       "columns) and correction confidence (correction); distribution is a sixth column of its own. "
                       "The rows are those of the first reading: recognition says what the strict reading and the "
                       "revised spelling step make of each, and recognition-added.tsv.gz holds the recognisable "
                       "words that are no row here",
    "not_in_the_file": "words whose spelling level is weaker-variant, ocr-only, suspect, misspelling or joined, and "
                       "words that are not validated; they are in research.tsv.gz, and aliases.tsv points from a "
                       "mistake or a weaker spelling to its target",
}


def _dirty() -> List[str]:
    try:
        out = subprocess.run(["git", "-C", str(vc.repo_root()), "status", "--porcelain", "--", "tools/vocab-pipeline",
                              "tools/dict-pipeline"], capture_output=True, text=True, check=True)
        return [line[3:] for line in out.stdout.splitlines() if line.strip()]
    except Exception:
        return ["unknown"]


def _rows_and_header(path: Path) -> Tuple[int, List[str]]:
    """(lines that are data, the header): leading comment lines and the header line are not data."""
    n = 0
    lead = 0
    header: List[str] = []
    with vc.open_read(path) as f:
        for line in f:
            if n == lead and line.startswith("#"):
                lead += 1
            elif n == lead:
                header = header_of(line)
            n += 1
    return n - lead - (1 if header else 0), header


def aliases_section(outputs: Dict[str, object]) -> Dict[str, object]:
    """What a row of aliases.tsv is, and which rows are corrections."""
    stats = outputs.get("aliases", {}) if isinstance(outputs.get("aliases"), dict) else {}
    return {
        "file": "aliases.tsv: a first line # akshar-aliases-v1, a comment line that names the columns, then one row "
                "per input, sorted by input, without a header row",
        "column_order": ["input", "preferred", "kind", "source_class"],
        "columns": {
            "input": "a spelling that is not a row of the production list",
            "preferred": "the validated spelling it points to",
            "kind": "misspelling, joiner, conjunct-order, eyelash or variant: how the two differ",
            "source_class": "what the input is by the revised spelling step (orthography of the input in "
                            "research.tsv.gz): mistake, accepted (an accepted alternative and its standard form), "
                            "colloquial (an as-spoken form and its standard form), candidate or weaker (a rarer "
                            "spelling and a far more used one, nothing confirmed)",
        },
        "corrections": "only the rows whose source_class is mistake are corrections: a rule or the engine names the "
                       "input as a mistake and the target as its spelling. Every other row is a fact for "
                       "recognition, for an explicit grammar or spelling check and for review, and is not to be "
                       "applied as a correction. The short-u plural marker is accepted by the owner's ruling of "
                       "2026-12-25: its rows are accepted, never mistake",
        "three_column_readers": "the first three columns are those of the three-column table of tools/dict-pipeline; "
                                "its reader takes exactly three fields and refuses this file, so a build cuts the "
                                "mistake rows to three columns first",
        "rows_by_source_class": stats.get("by_source_class", "NOT_MEASURED"),
        "rows": stats.get("rows", "NOT_MEASURED"),
    }


def readings_as_files(outputs: Dict[str, object]) -> Dict[str, object]:
    """Which file a build reads for which purpose, with the counts of the run."""
    readings = outputs.get("readings")
    return {
        "decision": "owner decision of 2026-12-25: the broader validated vocabulary for recognition, stricter "
                    "evidence for suggestions and corrections; the accepted short-u plural stays recognised and "
                    "its standard long-u form is the one to prefer",
        "recognition": "reading-recognition.tsv.gz: every eligible word whose recognition is yes or candidate. "
                       "The first reading decides what is recognised; nothing in this file is thereby suggested",
        "suggestion": "reading-suggestion.tsv.gz: the rows of the production list that the strict reading lets a "
                      "keyboard suggest (suggestion yes; secondary only after the standard form; doubted is an "
                      "open spelling), with the tier columns that decide whether a word is offered",
        "correction": "reading-corrections.tsv: the alias rows whose preferred form is a target of the strict "
                      "reading; only apply auto is a correction a keyboard applies",
        "other_files": "production-cleared.tsv.gz, recognition-added.tsv.gz and aliases.tsv hold the same words "
                       "with every column and stay as they were; the reading files are cut from them",
        "counts": readings if isinstance(readings, dict) else "NOT_MEASURED",
        "not_decided_here": "whether a file enters an application: these are build data",
    }


def column_notes(headers: Dict[str, List[str]]) -> Dict[str, object]:
    """The notes of every column that a delivered file has: the general ones, then those of single files."""
    general: Dict[str, str] = {}
    by_file: Dict[str, Dict[str, str]] = {}
    for name, header in sorted(headers.items()):
        own = FILE_NOTES.get(name, {})
        for column in header:
            if column in own:
                by_file.setdefault(name, {})[column] = own[column]
            else:
                general[column] = COLUMN_NOTES.get(column, "NOT_DOCUMENTED")
    return {"read_by": "the header of the file, never the position of a column",
            "general": dict(sorted(general.items())), "in_one_file_only": by_file}


def run_stage(run: vc.Run) -> Dict[str, object]:
    sources = vr.read(run.work / "registry.tsv")
    inputs: Dict[str, object] = {
        "sources": {s.id: {"status": s.status, "class": s.cls, "bulk_distribution": s.bulk, "origin_group": s.group,
                           "types_sha256": s.sha256 or None} for s in sources},
    }
    generated = sorted(run.generated.glob("*/forms.tsv.gz")) if run.generated.exists() else []
    inputs["generated_forms"] = {p.parent.name: vc.sha256_file(p) for p in generated}
    morph = run.read_stats("morph")
    inputs["morphology"] = {k: morph.get(k) for k in ("jar_sha256", "roots_file", "roots_sha256", "roots_words")}
    inputs["label_files"] = run.read_stats("fit").get("label_files", {})
    inputs["context_corpora"] = run.read_stats("context").get("files", "see stages.context")
    files: Dict[str, object] = {}
    headers: Dict[str, List[str]] = {}
    for p in sorted(run.out.iterdir()):
        if p.is_file() and p.name != "MANIFEST.json" and not p.name.endswith(".part"):
            rows, header = _rows_and_header(p) if p.suffix in (".gz", ".tsv") else (None, [])
            files[p.name] = {"sha256": vc.sha256_file(p), "bytes": p.stat().st_size, "data_rows": rows}
            if header:
                files[p.name]["columns"] = header  # type: ignore[index]
                headers[p.name] = header
    manifest: Dict[str, object] = {
        "run_id": run.id, "pipeline_version": vc.PIPELINE_VERSION,
        "code": {"commit": vc.git_commit(), "uncommitted_changes": _dirty(), "fingerprint": vc.code_fingerprint()},
        "inputs": inputs,
        "stages": {name: run.read_stats(name) for name in STAGE_ORDER if run.stats_path(name).exists()},
        "files": files,
        "columns": column_notes(headers),
        "registers": registers(sources, run.read_stats("attest")),
        "tiers": tiers_section(run.read_stats("properties"), run.read_stats("outputs")),
        "validity_readings": readings_section(run.read_stats("properties"), run.read_stats("outputs")),
        "aliases": aliases_section(run.read_stats("outputs")),
        "readings": readings_as_files(run.read_stats("outputs")),
        "production_list": PRODUCTION_GUIDE,
        "strict_steps": (run.read_stats("properties").get("strict_steps") or "NOT_MEASURED"),
        "revised_spelling": (run.read_stats("properties").get("revised_spelling") or "NOT_MEASURED"),
        "eligibility": (run.read_stats("properties").get("eligibility") or "NOT_MEASURED"),
        "started_from": vc.compared_base(run) or "nothing: a full run",
        "rules": {
            "never_read": list(vc.FORBIDDEN_PARTS) + list(vc.FORBIDDEN_NAMES),
            "labels": "judgements of language models unless the judge column says human; none is stored as verified",
        },
    }
    vc.write_json(run.out / "MANIFEST.json", manifest)
    return {"files": len(files), "stages": len(manifest["stages"])}  # type: ignore[arg-type]
