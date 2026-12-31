/*
 * Copyright (C) 2026 The Akshar Contributors
 * Licensed under the Apache License, Version 2.0
 */

/**
 * The migrations and the PostgreSQL store against a real server. Skipped unless
 * AKSHAR_TEST_DATABASE_URL names a **throwaway** database: the test migrates it and leaves rows
 * behind, which the append-only tables do not let it delete.
 */

import { execFileSync } from 'node:child_process';
import { readFileSync } from 'node:fs';
import path from 'node:path';
import pg from 'pg';
import { afterAll, beforeAll, describe, expect, it } from 'vitest';
import { ContributionService } from './contributions';
import { getStore } from './db';
import { PostgresVocabStore } from './vocabDb';
import { exportDecisions } from './vocabExport';
import { importReviewQueue, IMPORT_COLUMNS } from './vocabImport';
import { BURST_WINDOW_MS } from './vocabRules';
import { VocabularyService } from './vocabulary';

const url = process.env.AKSHAR_TEST_DATABASE_URL;

describe.skipIf(!url)('PostgreSQL', () => {
	// Latin letters that differ from run to run, so that a second run is not refused as a repeat.
	const run = Math.random().toString(36).slice(2, 8).replace(/[0-9]/g, 'q');
	let store: PostgresVocabStore;
	let sql: pg.Pool;
	let time = Date.parse('2026-01-01T00:00:00Z');
	let service: VocabularyService;

	const migrate = () =>
		execFileSync('node', [path.resolve('db/migrate.mjs')], {
			env: { ...process.env, DATABASE_URL: url },
			encoding: 'utf8'
		});

	beforeAll(() => {
		migrate();
		expect(migrate()).toContain('Already applied: 003_vocabulary_validation.sql');
		process.env.DATABASE_URL = url;
		store = new PostgresVocabStore(url as string);
		sql = new pg.Pool({ connectionString: url, max: 1 });
		service = new VocabularyService(store, { now: () => new Date((time += BURST_WINDOW_MS)) });
	});

	afterAll(async () => {
		await store?.close();
		await sql?.end();
	});

	const vote = (id: string, voter: string, choice: 'right' | 'dont_know') =>
		service.vote(id, { voterFingerprint: voter, choice, cc0Consent: true });

	it('keeps one abuse report per reporter, also when they arrive together', async () => {
		const contributions = new ContributionService(getStore());
		const made = await contributions.submitContribution({
			kind: 'transliteration',
			romanizedInput: `${run}report`,
			devanagariText: 'प्रतिवेदन',
			cc0Consent: true
		});
		if (!made.ok) throw new Error(made.errors.join(' '));
		const id = made.data.id;
		const report = (reporterFingerprint: string) =>
			contributions.reportContribution(id, { reporterFingerprint, reason: 'spam' });
		const results = await Promise.all([report('one'), report('one'), report('one')]);
		expect(results.filter((r) => r.ok)).toHaveLength(1);
		expect((await contributions.getContribution(id))?.reportCount).toBe(1);

		// Reports from before the rule: migration 013 keeps the first and corrects the counter.
		const file = path.resolve('db/migrations/013_abuse_report_identity.sql');
		await sql.query('DROP INDEX idx_abuse_reports_one_per_reporter');
		await sql.query(
			`INSERT INTO abuse_reports (id, contribution_id, reporter_fingerprint, reason)
			 VALUES ($1 || 'x', $1, 'one', 'other'), ($1 || 'y', $1, 'two', 'other')`,
			[id]
		);
		await sql.query('UPDATE contributions SET report_count = 3 WHERE id = $1', [id]);
		await sql.query(readFileSync(file, 'utf8'));
		const kept = await sql.query(
			'SELECT reporter_fingerprint AS who, reason FROM abuse_reports WHERE contribution_id = $1 ORDER BY 1',
			[id]
		);
		expect(kept.rows).toEqual([
			{ who: 'one', reason: 'spam' },
			{ who: 'two', reason: 'other' }
		]);
		expect((await contributions.getContribution(id))?.reportCount).toBe(2);
	});

	it('stores a suggestion, its answers, its history and the validated export', async () => {
		const input = { task: 'romanization' as const, roman: run, word: 'किताब', cc0Consent: true };
		const created = await service.suggest(input, 'author');
		if (!created.ok) throw new Error(created.errors.join(' '));
		const id = created.data.item.id;
		expect(await service.suggest(input, 'author')).toMatchObject({ ok: false, status: 409 });

		expect((await vote(id, `${run}-a`, 'dont_know')).ok).toBe(true);
		expect(await vote(id, `${run}-a`, 'right')).toMatchObject({ ok: false, status: 409 });
		for (const voter of ['b', 'c', 'd']) expect((await vote(id, `${run}-${voter}`, 'right')).ok).toBe(true);

		const stored = await store.findItem(id);
		expect(stored).toMatchObject({
			status: 'verified',
			basis: 'community_consensus',
			decision: { choice: 'right', value: null },
			roman: run
		});

		const hidden = await service.adminAct(id, { actor: 'tester', action: 'hide' });
		expect(hidden.ok).toBe(true);
		const events = await store.listEvents(id);
		expect(events.map((e) => e.action)).toEqual([
			'submitted',
			'voted',
			'voted',
			'voted',
			'voted',
			'community_verified',
			'admin_hide'
		]);
		const reverted = await service.adminAct(id, {
			actor: 'tester',
			action: 'revert',
			eventId: events.at(-1)!.id,
			reason: 'test'
		});
		expect(reverted).toMatchObject({ ok: true, data: { hidden: false, status: 'verified' } });

		const { rows } = await exportDecisions(store, getStore());
		expect(rows.find((r) => r.item_id === id)?.reviewers).toMatchObject({ agreeing: 3, dont_know: 1 });
	});

	it('refuses to change or delete votes and history', async () => {
		for (const statement of [
			"UPDATE vocab_votes SET choice = 'right'",
			'DELETE FROM vocab_votes',
			"UPDATE vocab_events SET reason = 'x'",
			'DELETE FROM vocab_events'
		]) {
			await expect(sql.query(statement)).rejects.toThrow(/append-only/);
		}
	});

	it('imports a queue row once', async () => {
		// A made-up row. The import id changes with each run; so must the item's proposed form.
		const form = [...run].map((c) => String.fromCodePoint(0x0915 + (c.charCodeAt(0) % 20))).join('');
		const tsv = `${IMPORT_COLUMNS.join('\t')}\n${run}\tword\ttest\t${form}\tq\t\t\tn\n`;
		const clock = () => new Date();
		expect(await importReviewQueue(store, tsv, 'tester', clock)).toMatchObject({ created: 1 });
		expect(await importReviewQueue(store, tsv, 'tester', clock)).toMatchObject({ unchanged: 1 });
		expect(await store.findByImportId(run)).toMatchObject({ word: form, origin: 'maintainer_import' });
	});

	it('records an "I do not know" answer on the contribution queue', async () => {
		const contributions = new ContributionService(getStore());
		const created = await contributions.submitContribution({
			kind: 'transliteration',
			romanizedInput: `unsure ${run}`,
			devanagariText: 'नमस्ते',
			cc0Consent: true
		});
		if (!created.ok) throw new Error(created.errors.join(' '));
		const answered = await contributions.voteOnContribution(created.data.id, {
			voterFingerprint: `${run}-u`,
			voteType: 'unsure'
		});
		expect(answered).toMatchObject({ ok: true, data: { contribution: { status: 'pending' } } });
		expect((await getStore().listModerationEvents(10, created.data.id)).length).toBeGreaterThan(0);
	});
});
