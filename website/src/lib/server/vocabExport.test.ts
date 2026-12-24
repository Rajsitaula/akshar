import { readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { beforeEach, describe, expect, it } from 'vitest';
import type { VocabChoice } from '../vocabTaxonomy';
import { ContributionService } from './contributions';
import { createInMemoryStore, type InMemoryContributionStore } from './db';
import { InMemoryVocabStore } from './vocabDb';
import { exportDecisions, exportManifest } from './vocabExport';
import { IMPORT_COLUMNS, importReviewQueue } from './vocabImport';
import { BURST_WINDOW_MS } from './vocabRules';
import { VocabularyService } from './vocabulary';

const schema = (name: string) =>
	JSON.parse(
		readFileSync(fileURLToPath(new URL(`../../../../corpus/schemas/${name}`, import.meta.url)), 'utf8')
	);

type Schema = {
	type?: string | string[];
	const?: unknown;
	enum?: unknown[];
	required?: string[];
	properties?: Record<string, Schema>;
	additionalProperties?: boolean;
	items?: Schema;
};

/** The subset of JSON Schema these two schema files use for shape. */
function violations(value: unknown, rule: Schema, path = '$'): string[] {
	const kind = value === null ? 'null' : Array.isArray(value) ? 'array' : typeof value;
	const types = rule.type ? [rule.type].flat() : [];
	const fits = types.some((t) => t === kind || (t === 'integer' && Number.isInteger(value)));
	if (types.length > 0 && !fits) return [`${path}: ${kind} is not ${types.join('|')}`];
	if (rule.const !== undefined && value !== rule.const) return [`${path}: not ${rule.const}`];
	if (rule.enum && !rule.enum.includes(value)) return [`${path}: ${value} not allowed`];
	if (kind === 'array') {
		return (value as unknown[]).flatMap((v, i) => violations(v, rule.items ?? {}, `${path}[${i}]`));
	}
	if (kind !== 'object') return [];
	const object = value as Record<string, unknown>;
	return [
		...(rule.required ?? []).filter((k) => !(k in object)).map((k) => `${path}.${k}: missing`),
		...Object.entries(object).flatMap(([k, v]) => {
			const child = rule.properties?.[k];
			if (child) return violations(v, child, `${path}.${k}`);
			return rule.additionalProperties === false ? [`${path}.${k}: unexpected`] : [];
		})
	];
}

const row = (cells: Partial<Record<(typeof IMPORT_COLUMNS)[number], string>>) =>
	IMPORT_COLUMNS.map((c) => cells[c] ?? '').join('\t');
const tsv = (...rows: string[]) => [IMPORT_COLUMNS.join('\t'), ...rows, ''].join('\n');

const QUEUE = tsv(
	row({
		id: 'T1',
		kind: 'word',
		source: 'made-up-source',
		item: 'किताव',
		question: 'Is this a word?',
		reader_labels: 'misspelling / misspelling / misspelling',
		proposed_forms: 'किताब',
		notes: 'PRIVATE-NOTE'
	}),
	row({ id: 'T2', kind: 'bigram', source: 'made-up-source', item: 'घर जान्छु' }),
	row({ id: 'T3', kind: 'phrase', source: 'made-up-source', item: 'ािघर' })
);

function clock(step: number) {
	let time = Date.parse('2026-01-01T00:00:00Z');
	return () => new Date((time += step));
}

let store: InMemoryVocabStore;
let lab: InMemoryContributionStore;
let service: VocabularyService;

beforeEach(() => {
	store = new InMemoryVocabStore();
	lab = createInMemoryStore({ seed: false });
	service = new VocabularyService(store, { now: clock(BURST_WINDOW_MS) });
});

async function suggest(word: string, offensive = false) {
	const result = await service.suggest(
		{ task: 'romanization', roman: 'a', word, offensive, cc0Consent: true },
		'author'
	);
	if (!result.ok) throw new Error(result.errors.join(' '));
	return result.data.item.id;
}

async function answers(id: string, choice: VocabChoice, voters: string[], value?: string) {
	for (const voterFingerprint of voters) {
		const result = await service.vote(id, { voterFingerprint, choice, value, cc0Consent: true });
		if (!result.ok) throw new Error(result.errors.join(' '));
	}
}

const exported = async () => (await exportDecisions(store, lab)).rows;

describe('maintainer import', () => {
	it('loads a queue once, keeping items as written and flagging broken ones', async () => {
		const first = await importReviewQueue(store, QUEUE, 'maintainer');
		expect(first).toEqual({ created: 3, unchanged: 0, skipped: [] });
		expect(await importReviewQueue(store, QUEUE, 'maintainer')).toMatchObject({ created: 0, unchanged: 3 });

		const items = await store.listItems();
		expect(items.map((i) => [i.word, i.unit, i.status, i.origin])).toEqual([
			['किताव', 'word', 'pending', 'maintainer_import'],
			['घर जान्छु', 'pair', 'pending', 'maintainer_import'],
			['ािघर', 'phrase', 'pending', 'maintainer_import']
		]);
		expect(items[0].candidates).toEqual(['किताब']);
		expect(items[2].flags).toEqual(['malformed']);
	});

	it('never shows a voter the model labels, notes or source', async () => {
		await importReviewQueue(store, QUEUE, 'maintainer');
		const listed = await service.listForReview({ voterFingerprint: 'a' });
		const shown = JSON.stringify(listed);
		for (const secret of ['misspelling', 'PRIVATE-NOTE', 'made-up-source', 'T1', 'importData']) {
			expect(shown).not.toContain(secret);
		}
		const vote = await service.vote(listed.items[0].id, { voterFingerprint: 'a', choice: 'valid', cc0Consent: true });
		expect(JSON.stringify(vote)).not.toContain('PRIVATE-NOTE');
	});

	it('rejects a wrong header, foreign text and personal data row by row', async () => {
		expect((await importReviewQueue(store, 'id\titem\nx\ty', 'm')).skipped[0].reason).toContain('header');
		const report = await importReviewQueue(
			store,
			tsv(
				row({ id: 'B1', kind: 'word', item: 'hello' }),
				row({ id: 'B2', kind: 'word', item: 'घर', notes: 'mail a@b.com' }),
				row({ id: 'B3', kind: 'poem', item: 'घर' }),
				'only\ttwo'
			),
			'm'
		);
		expect(report.created).toBe(0);
		expect(report.skipped.map((s) => s.line)).toEqual([2, 3, 4, 5]);
	});
});

describe('export gate', () => {
	it('lets nothing through that is not validated', async () => {
		const open = await suggest('आकाश');
		const twoVotes = await suggest('खोला');
		await answers(twoVotes, 'right', ['a', 'b']);
		const disputed = await suggest('पहाड');
		await answers(disputed, 'right', ['a', 'b']);
		await answers(disputed, 'wrong', ['c'], 'पहाड़');
		const awaiting = await suggest('माछा');
		await answers(awaiting, 'wrong', ['a', 'b', 'c'], 'मासु');
		const offensive = await suggest('ढुङ्गा', true);
		await answers(offensive, 'right', ['a', 'b', 'c']);
		const rejected = await suggest('बाटो');
		await service.adminAct(rejected, { actor: 'm', action: 'reject' });
		const hidden = await suggest('जंगल');
		await answers(hidden, 'right', ['a', 'b', 'c']);
		await service.adminAct(hidden, { actor: 'm', action: 'hide' });
		const reopened = await suggest('बिहान');
		await answers(reopened, 'right', ['a', 'b', 'c']);
		await service.adminAct(reopened, { actor: 'm', action: 'reopen' });
		await importReviewQueue(store, QUEUE, 'm');

		const contributions = new ContributionService(lab);
		await contributions.submitContribution({ kind: 'dictionary', devanagariText: 'रुख', cc0Consent: true });

		expect((await store.listItems()).length).toBeGreaterThan(8);
		expect(open).toBeTruthy();
		expect(await exported()).toEqual([]);
		const manifest = exportManifest([], '');
		expect(manifest).toMatchObject({ record_count: 0, sha256: null, data_file: null });
	});

	it('refuses a stored item whose state claims more than its votes and sign-off support', async () => {
		const id = await suggest('आकाश');
		const forged = (await store.findItem(id))!;
		const decided = { status: 'verified' as const, decidedAt: forged.createdAt };

		await store.commit({
			item: { ...forged, ...decided, decision: { choice: 'right', value: null }, basis: 'community_consensus' },
			events: []
		});
		expect(await exported()).toEqual([]);

		await store.commit({
			item: { ...forged, ...decided, decision: { choice: 'wrong', value: 'घर' }, basis: 'maintainer_decision' },
			events: []
		});
		expect(await exported()).toEqual([]);
	});

	it('exports validated decisions with full provenance, matching the schema', async () => {
		const byCommunity = await suggest('आकाश');
		await answers(byCommunity, 'right', ['a', 'b', 'c']);
		await answers(byCommunity, 'dont_know', ['d']);

		await importReviewQueue(store, QUEUE, 'm');
		const imported = (await store.findByImportId('T1'))!.id;
		await answers(imported, 'misspelling', ['a', 'b', 'c'], 'किताब');
		await service.adminAct(imported, { actor: 'maintainer-1', action: 'sign_off' });

		const contributions = new ContributionService(lab);
		const word = await contributions.submitContribution({
			kind: 'dictionary',
			devanagariText: 'रुख',
			contributorHandle: 'linguist_np',
			cc0Consent: true
		});
		if (!word.ok) throw new Error('not created');
		for (const voterFingerprint of ['a', 'b', 'c']) {
			await contributions.voteOnContribution(word.data.id, { voterFingerprint, voteType: 'verify' });
		}

		const { rows, jsonl } = await exportDecisions(store, lab);
		expect(rows).toHaveLength(3);
		const byTask = Object.fromEntries(rows.map((r) => [r.task, r]));
		expect(byTask.romanization).toMatchObject({
			basis: 'community_consensus',
			reviewers: { decisive: 3, agreeing: 3, dissenting: 0, dont_know: 1, agreement: 1 },
			maintainer_signoff: null,
			contributor: 'anonymous',
			license_grant: { item_text: 'CC0-1.0', judgements: 'CC0-1.0' }
		});
		expect(byTask.validity).toMatchObject({
			basis: 'maintainer_signed_off',
			decision: { choice: 'misspelling', value: 'किताब' },
			maintainer_signoff: { by: 'maintainer-1' },
			import_id: 'T1',
			item_source: 'made-up-source',
			contributor: null,
			license_grant: { item_text: 'not_granted', judgements: 'CC0-1.0' }
		});
		expect(byTask.missing_word).toMatchObject({
			contributor: 'linguist_np',
			license_grant: { item_text: 'CC0-1.0', judgements: 'none_recorded' }
		});
		expect(jsonl).not.toContain('PRIVATE-NOTE');
		expect(jsonl).not.toContain('misspelling / misspelling');
		expect(jsonl).not.toContain('voterFingerprint');

		const decisionSchema = schema('community_vocabulary_decision.schema.json');
		for (const line of jsonl.trim().split('\n')) {
			expect(violations(JSON.parse(line), decisionSchema)).toEqual([]);
		}

		const manifest = exportManifest(rows, jsonl);
		expect(violations(manifest, schema('dataset_manifest.schema.json'))).toEqual([]);
		expect(manifest).toMatchObject({
			record_count: 3,
			redistribution_allowed: false,
			verification_tier: 'experimental'
		});
		expect(manifest.sha256).toMatch(/^[0-9a-f]{64}$/);
	});
});
