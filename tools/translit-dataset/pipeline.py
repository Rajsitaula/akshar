#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""Roman-Nepali transliteration dataset: generate, validate, split, export, report, import.

    python3 -B tools/translit-dataset/pipeline.py generate --phase phase1_10k

Every command may be stopped at any time and started again; README.md has the whole workflow.
"""

from __future__ import annotations

import argparse
import json
import math
import multiprocessing
import os
import random
import resource
import sys
import time
from collections import Counter
from pathlib import Path
from typing import Any, Dict, List, Optional, Sequence, Tuple

sys.path.insert(0, str(Path(__file__).resolve().parent))

import exporting  # noqa: E402
from exclusions import ExclusionIndex, load_exclusions  # noqa: E402
from exporting import PipelineError  # noqa: E402
from lexicon import Lexicon  # noqa: E402
from providers import (  # noqa: E402
    DEFAULT_OLLAMA_URL,
    AgentBatchProvider,
    LexiconGuidedProvider,
    OllamaProvider,
    OpenAICompatProvider,
    ProviderError,
    _host_kind,
    probe_hardware_and_ollama,
)
from schema import CATEGORIES, LENGTH_BUCKETS, PHASES, SentenceRecord, akshar_data_dir, stable_uuid, utc_now_iso, write_text_atomic  # noqa: E402
from store import Admission, Store, StoreBusy  # noqa: E402
from validator import DiagnosticUnavailable, Validator, run_akshar_diagnostic  # noqa: E402

CHUNK = 200  # rows per transaction of the offline generator
EXHAUSTED_AFTER = 80  # refusals in a row that mean: nothing new here under the caps
MODEL_FAILURES = 4  # answers in a row without a usable pair before a model run stops


def say(message: str) -> None:
    print(message, file=sys.stderr, flush=True)


def default_workdir() -> Path:
    return akshar_data_dir() / "translit-dataset" / "main"


def exclusions_for(args: argparse.Namespace) -> ExclusionIndex:
    index = load_exclusions(
        custom_files=args.exclude or (), include_final_heldout=not args.skip_final_heldout, include_aksharantar=not args.skip_aksharantar,
        cache_dir=args.workdir / "cache",
    )
    if not index.summary()["complete"]:
        say(f"warning: the evaluation blocklist is incomplete: {', '.join(index.summary()['missing_sources'])}")
    return index


def http_provider(kind: str, model: str, args: argparse.Namespace):
    if not model:
        raise PipelineError(f"{kind} needs a model name")
    if kind == "ollama":
        return OllamaProvider(model, args.ollama_url, license_id=args.license)
    if not args.openai_url:
        raise PipelineError("openai_compat needs --openai-url")
    return OpenAICompatProvider(args.openai_url, model, allow_paid_api=args.allow_paid_api, license_id=args.license)


class Meter:
    """Moves a provider's counters into the state of the run, together with its results."""

    def __init__(self, provider: Any):
        self.provider = provider
        self.seen: Counter = Counter()
        self.paid = _host_kind(provider.base_url) != "loopback"

    def flush(self, store: Store) -> None:
        new = self.provider.usage - self.seen
        self.seen = Counter(self.provider.usage)
        store.count(**new)
        if self.paid and self.provider.method == "openai_compat":
            store.count(paid_endpoint_requests=new["requests"])


# --- generate ----------------------------------------------------------------------------------


def _configure(store: Store, args: argparse.Namespace) -> int:
    """Settings stay as the run began, so that a resumed run is the same run."""
    target = args.target or PHASES[args.phase]
    if args.phase != "phase1_10k" and not args.pilot_approved:
        raise PipelineError("larger phases follow an approved pilot: read the report of phase1_10k, then pass --pilot-approved")
    for key in ("seed", "license"):
        asked, stored = getattr(args, key), store.get(key)
        if stored is not None and asked != stored:
            raise PipelineError(f"this run was started with {key}={stored!r}; use another --workdir for {asked!r}")
        store.put(key, asked)
    settings = [target, args.max_vocab_share_pct, args.template_share_pct, args.max_group_size]
    if store.get("settings") != settings:
        store.put("exhausted", [])  # other limits may leave room again
        store.put("settings", settings)
    store.put("phase", args.phase)
    store.put("target", target)
    return target


def _admission(store: Store, args: argparse.Namespace, index: ExclusionIndex, target: int) -> Admission:
    return Admission(
        store, index, max_vocab_share_pct=args.max_vocab_share_pct, template_cap=max(5, math.ceil(target * args.template_share_pct / 100)),
        max_group_size=args.max_group_size, phase=args.phase,
    )


def _next_category(counts: Counter, exhausted: Sequence[str]) -> Optional[str]:
    left = [c for c in CATEGORIES if c not in exhausted]
    return min(left, key=lambda c: (counts[c], CATEGORIES.index(c))) if left else None


def generate_offline(store: Store, args: argparse.Namespace, lexicon: Lexicon, index: ExclusionIndex, target: int) -> str:
    provider = LexiconGuidedProvider(lexicon, license_id=args.license)
    have, stop = store.total(), "target_reached"
    chunks = 0
    while have < target:
        if args.max_chunks and chunks >= args.max_chunks:
            return "max_chunks"
        started = time.monotonic()
        # Everything a chunk depends on is in the state, so repeating a lost chunk repeats it exactly.
        number = store.get("chunk", 0)
        rng = random.Random(f"{args.seed}:{provider.name}:{number}")
        with store.transaction():
            admission = _admission(store, args, index, target)
            counts = Counter(store.by("category"))
            exhausted = store.get("exhausted", [])
            quota = math.ceil(target / len(CATEGORIES) * 1.25)
            accepted = 0
            while accepted < min(CHUNK, target - have):
                category = _next_category(counts, exhausted)
                # Rich categories may take over a little of what poor ones cannot give, not all of it.
                if category is None or counts[category] >= quota:
                    stop = "diversity_exhausted"
                    break
                for _ in range(EXHAUSTED_AFTER):
                    if admission.offer(provider.generate_one(category, rng, admission.tracker)) == "accepted":
                        counts[category] += 1
                        accepted += 1
                        break
                else:
                    exhausted.append(category)
                    store.put("exhausted", exhausted)
            have += accepted
            store.put("chunk", number + 1)
            store.count(generate_seconds=time.monotonic() - started)
        chunks += 1
        if chunks % 10 == 1 or have >= target:
            say(f"{have:,}/{target:,} pairs")
        if stop == "diversity_exhausted":
            say(f"stopped at {have:,}: no fresh sentences left under the caps. Continue with agent shards or a model, not with looser caps.")
            break
    return stop


def generate_with_model(store: Store, args: argparse.Namespace, lexicon: Lexicon, index: ExclusionIndex, target: int) -> str:
    provider = http_provider(args.provider, args.model, args)
    meter = Meter(provider)
    failures = requests = 0
    while store.total() < target:
        if args.max_chunks and requests >= args.max_chunks:
            return "max_chunks"
        number = store.get("chunk", 0)
        rng = random.Random(f"{args.seed}:{provider.method}:{number}")
        admission = _admission(store, args, index, target)
        # What an earlier failed request did not deliver is missing here, so it is asked for again.
        category = _next_category(Counter(store.by("category")), ())
        words = [LexiconGuidedProvider._fresh_word(lexicon.nouns, rng, admission.tracker, {}) for _ in range(args.request_size)]
        started = time.monotonic()
        records: List[SentenceRecord] = []
        broken: List[Dict[str, str]] = []
        try:
            records, broken = provider.generate(category, args.request_size, words, rng.choices(LENGTH_BUCKETS, (30, 55, 15))[0])
        except ProviderError as error:
            broken = [{"reason": str(error), "item": f"request for {category}"}]
        with store.transaction():
            accepted = sum(admission.offer(r) == "accepted" for r in records)
            for item in broken:
                store.fail("generate", item["reason"], item["item"])
            store.put("chunk", number + 1)
            store.count(generate_seconds=time.monotonic() - started, unreadable_items=len(broken))
            meter.flush(store)
        requests += 1
        failures = 0 if accepted else failures + 1
        say(f"{store.total():,}/{target:,} pairs (+{accepted} {category})")
        if failures >= MODEL_FAILURES:
            say(f"stopped: {failures} answers in a row gave nothing. The log is in the failures table; start again to continue.")
            return "model_failing"
    return "target_reached"


def cmd_generate(args: argparse.Namespace) -> Dict[str, Any]:
    if args.provider == "agent_batch":
        raise PipelineError("agents work on files: use export-shards, then ingest-shards")
    with Store(args.workdir) as store:
        target = _configure(store, args)
        index = exclusions_for(args)
        store.put("exclusions", index.summary())
        run = generate_offline if args.provider == "lexicon_guided" else generate_with_model
        stopped = run(store, args, Lexicon(), index, target)
        return {"stopped": stopped, "rows": store.total(), "target": target, "categories": store.by("category"), "exhausted": store.get("exhausted", []), "counters": store.stats()}


# --- validate ----------------------------------------------------------------------------------

_worker: Optional[Validator] = None


def _start_worker(audit_rate: float) -> None:
    global _worker
    _worker = Validator(Lexicon(), audit_rate=audit_rate)


def _judge(job: Tuple[int, str, str, List[Dict[str, Any]], Optional[Dict[str, Any]], float]) -> Tuple[int, SentenceRecord]:
    seq, text, group_id, verdicts, diagnostic, share = job
    assert _worker is not None
    record = SentenceRecord.from_dict(json.loads(text))
    record.sentence_group_id = group_id
    _worker.validate(record, verdicts, diagnostic, share)
    return seq, record


def ask_model(store: Store, provider: Any, meter: Meter, records: Sequence[SentenceRecord], size: int) -> None:
    done = {i for (i,) in store.db.execute("SELECT id FROM verdicts WHERE model = ?", (provider.model,))}
    todo = [r for r in records if r.sentence_id not in done and r.generation_model != provider.model]
    for start in range(0, len(todo), size):
        part = todo[start : start + size]
        verdicts: Dict[str, Dict[str, Any]] = {}
        problem = ""
        try:
            verdicts = provider.validate(part)
        except ProviderError as error:
            problem = str(error)
        with store.transaction():
            for sentence_id, verdict in verdicts.items():
                store.db.execute("INSERT OR REPLACE INTO verdicts VALUES (?, ?, ?)", (sentence_id, provider.model, json.dumps(verdict, ensure_ascii=False)))
            meter.flush(store)
        if problem:
            raise PipelineError(f"the validating model failed: {problem}. What it judged is kept; start again to continue.")


def cmd_validate(args: argparse.Namespace) -> Dict[str, Any]:
    with Store(args.workdir) as store:
        index = exclusions_for(args)
        store.put("exclusions", index.summary())
        provider = http_provider(args.validator_provider, args.validator_model, args) if args.validator_provider else None
        meter = Meter(provider) if provider else None
        if args.revalidate:
            store.db.execute("UPDATE records SET validated = 0")
        elif provider:
            # A second opinion is worth a new verdict of the rules on rows they have seen already.
            store.db.execute("UPDATE records SET validated = 0 WHERE id NOT IN (SELECT id FROM verdicts WHERE model = ?)", (provider.model,))
        total = store.total()
        shares = {c: n / total for c, n in store.by("category").items()}
        todo = store.db.execute("SELECT COUNT(*) FROM records WHERE validated = 0").fetchone()[0]
        done = blocked = 0
        diagnostic_on = not args.no_diagnostic
        with multiprocessing.get_context("spawn").Pool(args.workers, _start_worker, (args.audit_rate,)) as pool:
            while todo and (not args.limit or done < args.limit):
                started = time.monotonic()
                size = min(args.batch_size, args.limit - done if args.limit else args.batch_size)
                batch = list(store.records("validated = 0", limit=size))
                if not batch:
                    break
                keep = []
                with store.transaction():
                    for seq, record in batch:
                        # The blocklist may have grown since the pair was made. Such a pair leaves altogether.
                        if index.check([record.roman_text, *(v.roman for v in record.alternative_roman_variants)], [record.unicode_text, *record.alternative_unicode_targets]):
                            store.remove(seq)
                            blocked += 1
                        else:
                            keep.append((seq, record))
                    store.count(blocked_eval_at_validation=len(batch) - len(keep))
                if provider and meter:
                    ask_model(store, provider, meter, [r for _, r in keep], args.request_size)
                answers: Dict[str, Dict[str, Any]] = {}
                if diagnostic_on:
                    try:
                        answers = run_akshar_diagnostic(
                            [{"id": r.sentence_id, "roman_text": r.roman_text, "unicode_text": r.unicode_text, "alternative_unicode_targets": r.alternative_unicode_targets} for _, r in keep],
                            processes=args.workers,
                        )
                    except DiagnosticUnavailable as error:
                        raise PipelineError(f"{error}. Repair it, or pass --no-diagnostic to go without.") from error
                jobs = []
                for seq, record in keep:
                    verdicts = [{**json.loads(v), "model": m} for m, v in store.db.execute("SELECT model, json FROM verdicts WHERE id = ? ORDER BY model", (record.sentence_id,))]
                    jobs.append((seq, record.to_json(), record.sentence_group_id, verdicts, answers.get(record.sentence_id), shares.get(record.category, 0)))
                judged = pool.map(_judge, jobs, chunksize=50)
                with store.transaction():
                    for seq, record in judged:
                        store.save(seq, record)
                    if answers:
                        store.put("engine_version", next(iter(answers.values()))["akshar_engine_version"])
                    store.count(validate_seconds=time.monotonic() - started, validated_rows=len(judged))
                done += len(batch)
                say(f"{done:,}/{todo:,} validated")
        return {"validated": done - blocked, "removed_by_blocklist": blocked, "statuses": store.by("status")}


# --- the other commands ------------------------------------------------------------------------


def cmd_hardware(args: argparse.Namespace) -> Dict[str, Any]:
    return probe_hardware_and_ollama(args.ollama_url, args.workdir)


def cmd_split(args: argparse.Namespace) -> Dict[str, Any]:
    with Store(args.workdir) as store:
        waiting = store.db.execute("SELECT COUNT(*) FROM records WHERE validated = 0").fetchone()[0]
        if waiting:
            raise PipelineError(f"{waiting:,} rows are not validated yet; splits are final, so validate first")
        return exporting.assign_splits(store, validation_pct=args.validation_pct, evaluation_pct=args.evaluation_pct)


def cmd_export(args: argparse.Namespace) -> Dict[str, Any]:
    with Store(args.workdir) as store:
        index = exclusions_for(args)
        folder = args.out or args.workdir / "exports" / args.version
        manifest = exporting.export_dataset(
            store, folder, version=args.version, formats=args.formats, reviewed=args.reviewed, exclusions=index,
            allow_incomplete_exclusions=args.allow_incomplete_exclusions,
        )
        return {"folder": str(folder), **{k: manifest[k] for k in ("rows", "groups", "buckets", "splits", "excluded", "leakage")}}


def cmd_report(args: argparse.Namespace) -> Dict[str, Any]:
    with Store(args.workdir, write=False) as store:
        report = exporting.build_report(store, Lexicon(), reviewed=args.reviewed)
    folder = args.out or args.workdir / "reports"
    write_text_atomic(folder / "report.json", [json.dumps(report, ensure_ascii=False, indent=2) + "\n"])
    write_text_atomic(folder / "report.md", [exporting.report_markdown(report)])
    return {"json": str(folder / "report.json"), "markdown": str(folder / "report.md"), "usable": report["usable"], "metrics": {k: v["value"] for k, v in report["metrics"].items()}}


def cmd_export_shards(args: argparse.Namespace) -> Dict[str, Any]:
    with Store(args.workdir) as store:
        agents = AgentBatchProvider(args.workdir / "shards", store.get("license") or args.license)
        number = store.get("shard_round", 0)
        if args.kind == "generation":
            paths = agents.export_generation(
                args.count, args.pairs_per_task, args.tasks_per_shard, Lexicon(), store.tracker(args.max_vocab_share_pct), store.get("seed", args.seed), f"gen{number:03d}")
        else:
            where = {
                "pending": "status = 'PENDING_HUMAN_VERIFICATION'", "audit": "status = 'SYNTHETIC_HIGH_CONFIDENCE' AND json_extract(json, '$.is_audit_sample')",
                "all": "status IN ('SYNTHETIC_VALIDATED', 'SYNTHETIC_HIGH_CONFIDENCE', 'PENDING_HUMAN_VERIFICATION')",
            }[args.select]
            unseen = " AND id NOT IN (SELECT id FROM verdicts)"
            paths = agents.export_validation([r for _, r in store.records(where + unseen, limit=args.count)], args.pairs_per_shard, f"val{number:03d}")
        store.put("shard_round", number + 1)
        return {"shards": [str(p) for p in paths], "instructions": str(args.workdir / "shards" / args.kind / "INSTRUCTIONS.md")}


def cmd_ingest_shards(args: argparse.Namespace) -> Dict[str, Any]:
    with Store(args.workdir) as store:
        license_id = store.get("license") or args.license
        agents = AgentBatchProvider(args.workdir / "shards", license_id)
        files = args.files or sorted((args.workdir / "shards" / args.kind).glob("*.completed.jsonl"))
        if not files:
            raise PipelineError(f"no *.completed.jsonl in {args.workdir / 'shards' / args.kind}")
        outcome: Dict[str, Any] = {}
        admission = None
        if args.kind == "generation":
            index = exclusions_for(args)
            store.put("exclusions", index.summary())
            args.phase = store.get("phase") or args.phase
            store.put("license", license_id)
            target = max(store.get("target") or PHASES[args.phase], store.total())
            store.put("target", target)
            store.put("phase", args.phase)
        for path in files:
            tally: Counter = Counter()
            if args.kind == "generation":
                model, records, failures = agents.read_generation(path)
                with store.transaction():
                    admission = _admission(store, args, index, target)
                    for record in records:
                        tally[admission.offer(record)] += 1
            else:
                model, verdicts, failures = agents.read_validation(path)
                made_by = {i: json.loads(j)["generation_model"] for i, j in store.db.execute("SELECT id, json FROM records")}
                with store.transaction():
                    for sentence_id, verdict in verdicts.items():
                        if sentence_id not in made_by:
                            tally["unknown_id"] += 1
                        elif made_by[sentence_id] == model:
                            tally["refused_own_work"] += 1
                        else:
                            store.db.execute("INSERT OR REPLACE INTO verdicts VALUES (?, ?, ?)", (sentence_id, model, json.dumps(verdict, ensure_ascii=False)))
                            store.db.execute("UPDATE records SET validated = 0 WHERE id = ?", (sentence_id,))
                            tally["accepted"] += 1
            with store.transaction():
                for item in failures:
                    store.fail(f"ingest_{args.kind}", item["reason"], item["item"])
            tally["unreadable"] = len(failures)
            outcome[path.name] = {"model": model, **tally}
        return {"files": outcome, "next": "validate"}


def cmd_import(args: argparse.Namespace) -> Dict[str, Any]:
    if bool(args.api_url) == bool(args.postgres):
        raise PipelineError("choose one of --api-url and --postgres")
    secret_name = "AKSHAR_ADMIN_COOKIE" if args.api_url else "DATABASE_URL"
    secret = os.environ.get(secret_name, "")
    if args.execute and not secret:
        raise PipelineError(f"set {secret_name} in the environment; it is never read from the command line")
    target = args.api_url.rstrip("/") if args.api_url else "postgres:" + stable_uuid("dsn", secret)[:8]
    with Store(args.workdir) as store:
        summary = store.get("exclusions") or {}
        if args.execute and not summary.get("complete") and not args.allow_incomplete_exclusions:
            raise PipelineError("these rows were checked against an incomplete evaluation blocklist; validate again with all sources first")
        sent: Counter = Counter()
        for body, records in exporting.import_batches(store, target, size=args.batch_size, include_evaluation=args.include_evaluation, limit=args.limit):
            sent["batches"] += 1
            sent["rows"] += len(records)
            if not args.execute:
                continue
            answer = exporting.push_api(args.api_url, body, secret) if args.api_url else exporting.push_postgres(body, records, secret)
            with store.transaction():
                store.db.executemany("INSERT OR IGNORE INTO imports VALUES (?, ?, ?, ?)", [(target, r.sentence_id, body["batchKey"], utc_now_iso()) for r in records])
            sent.update({k: v for k, v in answer.items() if isinstance(v, int) and k != "excludedEval"})
            say(f"{sent['rows']:,} rows sent")
        return {"executed": args.execute, "target": args.api_url or "postgres", **sent, **({} if args.execute else {"note": "dry run; add --execute to send"})}


# --- command line ------------------------------------------------------------------------------


def parser() -> argparse.ArgumentParser:
    top = argparse.ArgumentParser(prog="pipeline.py", description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    commands = top.add_subparsers(dest="command", required=True)

    def command(name: str, run: Any, text: str, *, blocklist: bool = False, limits: bool = False, model: bool = False) -> argparse.ArgumentParser:
        p = commands.add_parser(name, help=text, description=text)
        p.set_defaults(run=run)
        p.add_argument("--workdir", type=Path, default=default_workdir(), help="state and results (default: %(default)s)")
        p.add_argument("--license", default="CC0-1.0", help="licence of new pairs")
        p.add_argument("--seed", type=int, default=2026)
        if blocklist:
            p.add_argument("--exclude", type=Path, action="append", metavar="FILE", help="one more blocklist (.txt, .tsv or .jsonl); repeatable")
            p.add_argument("--skip-final-heldout", action="store_true", help="do not open final-heldout; the result is then not leak-free")
            p.add_argument("--skip-aksharantar", action="store_true", help="do not read Aksharantar's Roman words; the result is then not leak-free")
        if limits:
            p.add_argument("--phase", choices=PHASES, default="phase1_10k")
            p.add_argument("--max-vocab-share-pct", type=float, default=5.0, help="a content word may be in this share of the rows")
            p.add_argument("--template-share-pct", type=float, default=0.3, help="one sentence pattern may make this share of the target")
            p.add_argument("--max-group-size", type=int, default=6, help="near copies kept of one sentence")
        if model:
            p.add_argument("--openai-url", default="", help="base URL ending in /v1; the key comes from AKSHAR_LLM_API_KEY")
            p.add_argument("--allow-paid-api", action="store_true", help="allow an endpoint that is not on this machine (needs approval)")
            p.add_argument("--request-size", type=int, default=8, help="pairs per request")
        if model or name == "hardware-check":
            p.add_argument("--ollama-url", default=DEFAULT_OLLAMA_URL)
        return p

    command("hardware-check", cmd_hardware, "what this machine can do, and whether Ollama answers")

    p = command("generate", cmd_generate, "make pairs up to the target of a phase", blocklist=True, limits=True, model=True)
    p.add_argument("--provider", choices=("lexicon_guided", "ollama", "openai_compat", "agent_batch"), default="lexicon_guided")
    p.add_argument("--model", default="")
    p.add_argument("--target", type=int, default=0, help="instead of the size of the phase")
    p.add_argument("--max-chunks", type=int, default=0, help="stop after so many chunks or requests")
    p.add_argument("--pilot-approved", action="store_true", help="the report of phase1_10k was read and approved")

    p = command("validate", cmd_validate, "judge every pair that is new or has a new verdict", blocklist=True, model=True)
    p.add_argument("--workers", type=int, default=max(1, min(3, (os.cpu_count() or 2) - 1)))
    p.add_argument("--batch-size", type=int, default=2000)
    p.add_argument("--limit", type=int, default=0)
    p.add_argument("--audit-rate", type=float, default=0.05)
    p.add_argument("--no-diagnostic", action="store_true", help="without Akshar's engine")
    p.add_argument("--revalidate", action="store_true")
    p.add_argument("--validator-provider", choices=("ollama", "openai_compat"))
    p.add_argument("--validator-model", default="", help="must not be the generating model")

    p = command("dedup-split", cmd_split, "give every group of sentences its final split")
    p.add_argument("--validation-pct", type=float, default=5.0)
    p.add_argument("--evaluation-pct", type=float, default=5.0)

    p = command("export", cmd_export, "write the dataset, one file per bucket", blocklist=True)
    p.add_argument("--version", required=True)
    p.add_argument("--out", type=Path)
    p.add_argument("--formats", nargs="+", choices=exporting.FORMATS, default=list(exporting.FORMATS))
    p.add_argument("--reviewed", type=Path, help="JSONL export of the website with rows people have judged")
    p.add_argument("--allow-incomplete-exclusions", action="store_true")

    p = command("report", cmd_report, "the nine pilot measures, as JSON and Markdown")
    p.add_argument("--out", type=Path)
    p.add_argument("--reviewed", type=Path)

    p = command("export-shards", cmd_export_shards, "write work for coding agents", limits=True)
    p.add_argument("--kind", choices=("generation", "validation"), required=True)
    p.add_argument("--count", type=int, default=1000, help="pairs in all")
    p.add_argument("--pairs-per-task", type=int, default=20)
    p.add_argument("--tasks-per-shard", type=int, default=10)
    p.add_argument("--pairs-per-shard", type=int, default=200)
    p.add_argument("--select", choices=("pending", "audit", "all"), default="all", help="which pairs to have judged")

    p = command("ingest-shards", cmd_ingest_shards, "read what the agents wrote", blocklist=True, limits=True)
    p.add_argument("--kind", choices=("generation", "validation"), required=True)
    p.add_argument("files", nargs="*", type=Path)

    p = command("import-db", cmd_import, "send validated pairs to the review queue (dry run unless --execute)")
    p.add_argument("--api-url", default="", help="origin of the website; the admin session cookie comes from AKSHAR_ADMIN_COOKIE")
    p.add_argument("--postgres", action="store_true", help="use psql with DATABASE_URL from the environment")
    p.add_argument("--batch-size", type=int, default=1000)
    p.add_argument("--limit", type=int, default=0)
    p.add_argument("--include-evaluation", action="store_true", help="also send the evaluation split; the website may put it into its own training split")
    p.add_argument("--allow-incomplete-exclusions", action="store_true")
    p.add_argument("--execute", action="store_true")
    return top


def main(argv: Optional[Sequence[str]] = None) -> int:
    args = parser().parse_args(argv)
    started = time.monotonic()
    try:
        result = args.run(args)
    except (PipelineError, ProviderError, StoreBusy) as error:
        say(f"error: {error}")
        return 1
    except KeyboardInterrupt:
        say("interrupted; everything up to the last finished chunk is kept, start the same command again")
        return 130
    peak = max(resource.getrusage(who).ru_maxrss for who in (resource.RUSAGE_SELF, resource.RUSAGE_CHILDREN)) // 1024
    if args.command != "hardware-check":
        result["resources"] = {"seconds": round(time.monotonic() - started, 1), "peak_memory_mib": peak}
    print(json.dumps(result, ensure_ascii=False, indent=2))
    return 0


if __name__ == "__main__":
    sys.exit(main())
