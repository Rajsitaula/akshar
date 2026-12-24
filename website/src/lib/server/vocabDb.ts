/*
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

/**
 * Storage for word-level review, with the same two back ends as `db.ts`. Votes and history can
 * only be added: neither store offers a way to change or delete them.
 */

import pg from 'pg';
import { getServerConfig } from './config';
import type { VocabTask } from '../vocabTaxonomy';
import type { VocabEvent, VocabItem, VocabStatus, VocabVote } from './vocabTypes';

export interface VocabFilter {
	task?: VocabTask;
	statuses?: VocabStatus[];
}

export interface VocabChange {
	/** The item with its new state. Only state, report count and update time are written. */
	item: VocabItem;
	vote?: VocabVote;
	events: VocabEvent[];
}

export class DuplicateVoteError extends Error {}
export class DuplicateItemError extends Error {}

export interface VocabStore {
	readonly mode: 'postgres' | 'memory';
	findItem(id: string): Promise<VocabItem | null>;
	findByContentHash(hash: string): Promise<VocabItem | null>;
	findByImportId(importId: string): Promise<VocabItem | null>;
	findByNearKey(task: VocabTask, nearKey: string): Promise<VocabItem[]>;
	listItems(filter?: VocabFilter): Promise<VocabItem[]>;
	insertItem(item: VocabItem, event: VocabEvent): Promise<void>;
	commit(change: VocabChange): Promise<void>;
	listVotes(itemId?: string): Promise<VocabVote[]>;
	listVotesByVoter(voterFingerprint: string): Promise<VocabVote[]>;
	/** Oldest first. */
	listEvents(itemId: string): Promise<VocabEvent[]>;
}

export class InMemoryVocabStore implements VocabStore {
	readonly mode = 'memory' as const;
	private readonly items = new Map<string, VocabItem>();
	private readonly votes: VocabVote[] = [];
	private readonly events: VocabEvent[] = [];

	async findItem(id: string): Promise<VocabItem | null> {
		const item = this.items.get(id);
		return item ? structuredClone(item) : null;
	}

	private find(match: (item: VocabItem) => boolean): VocabItem | null {
		const item = [...this.items.values()].find(match);
		return item ? structuredClone(item) : null;
	}

	async findByContentHash(hash: string): Promise<VocabItem | null> {
		return this.find((i) => i.contentHash === hash);
	}

	async findByImportId(importId: string): Promise<VocabItem | null> {
		return this.find((i) => i.importData?.id === importId);
	}

	async findByNearKey(task: VocabTask, nearKey: string): Promise<VocabItem[]> {
		return structuredClone(
			[...this.items.values()].filter((i) => i.task === task && i.nearKey === nearKey)
		);
	}

	async listItems(filter: VocabFilter = {}): Promise<VocabItem[]> {
		return structuredClone(
			[...this.items.values()].filter(
				(i) =>
					(!filter.task || i.task === filter.task) &&
					(!filter.statuses || filter.statuses.includes(i.status))
			)
		);
	}

	async insertItem(item: VocabItem, event: VocabEvent): Promise<void> {
		if (await this.findByContentHash(item.contentHash)) throw new DuplicateItemError();
		this.items.set(item.id, structuredClone(item));
		this.events.push(structuredClone(event));
	}

	async commit({ item, vote, events }: VocabChange): Promise<void> {
		if (
			vote &&
			this.votes.some(
				(v) =>
					v.itemId === vote.itemId &&
					v.round === vote.round &&
					v.voterFingerprint === vote.voterFingerprint
			)
		) {
			throw new DuplicateVoteError();
		}
		if (vote) this.votes.push(structuredClone(vote));
		this.items.set(item.id, structuredClone(item));
		this.events.push(...structuredClone(events));
	}

	async listVotes(itemId?: string): Promise<VocabVote[]> {
		return structuredClone(this.votes.filter((v) => !itemId || v.itemId === itemId));
	}

	async listVotesByVoter(voterFingerprint: string): Promise<VocabVote[]> {
		return structuredClone(this.votes.filter((v) => v.voterFingerprint === voterFingerprint));
	}

	async listEvents(itemId: string): Promise<VocabEvent[]> {
		return structuredClone(this.events.filter((e) => e.itemId === itemId));
	}
}

type Row = Record<string, unknown>;

const iso = (value: unknown) => (value ? new Date(value as string | Date).toISOString() : null);
const text = (value: unknown) => (value === null || value === undefined ? null : String(value));
/** `pg` parses JSONB itself; other drivers may hand back the string. */
const parsed = <T>(value: unknown): T =>
	(typeof value === 'string' ? JSON.parse(value) : value) as T;

function mapItem(row: Row): VocabItem {
	return {
		id: String(row.id),
		task: row.task as VocabItem['task'],
		unit: row.unit as VocabItem['unit'],
		word: String(row.word),
		candidates: parsed<string[]>(row.candidates) ?? [],
		roman: text(row.roman),
		stem: text(row.stem),
		sentence: text(row.sentence),
		region: text(row.region),
		variety: text(row.variety),
		note: text(row.note),
		origin: row.origin as VocabItem['origin'],
		importData: row.import_data ? parsed<VocabItem['importData']>(row.import_data) : null,
		contributorHandle: text(row.contributor_handle),
		isAnonymous: Boolean(row.is_anonymous),
		cc0Consent: Boolean(row.cc0_consent),
		contentHash: String(row.content_hash),
		nearKey: String(row.near_key),
		reportCount: Number(row.report_count),
		status: row.status as VocabStatus,
		decision: row.decision ? parsed<VocabItem['decision']>(row.decision) : null,
		basis: (row.basis as VocabItem['basis']) ?? null,
		signoffBy: text(row.signoff_by),
		signoffAt: iso(row.signoff_at),
		decidedAt: iso(row.decided_at),
		round: Number(row.round),
		offensive: Boolean(row.offensive),
		hidden: Boolean(row.hidden),
		flags: parsed<VocabItem['flags']>(row.flags) ?? [],
		createdAt: iso(row.created_at) as string,
		updatedAt: iso(row.updated_at) as string
	};
}

function mapVote(row: Row): VocabVote {
	return {
		id: String(row.id),
		itemId: String(row.item_id),
		round: Number(row.round),
		voterFingerprint: String(row.voter_fingerprint),
		choice: row.choice as VocabVote['choice'],
		value: text(row.value),
		offensive: Boolean(row.offensive),
		comment: text(row.comment),
		createdAt: iso(row.created_at) as string
	};
}

function mapEvent(row: Row): VocabEvent {
	return {
		id: String(row.id),
		itemId: String(row.item_id),
		actor: String(row.actor),
		action: String(row.action),
		before: row.before_state ? parsed<VocabEvent['before']>(row.before_state) : null,
		after: parsed<VocabEvent['after']>(row.after_state),
		detail: parsed<Record<string, unknown>>(row.detail) ?? {},
		reason: text(row.reason),
		createdAt: iso(row.created_at) as string
	};
}

const UNIQUE_VIOLATION = '23505';

export class PostgresVocabStore implements VocabStore {
	readonly mode = 'postgres' as const;
	private readonly pool: pg.Pool;

	constructor(connectionString: string, max = 5) {
		this.pool = new pg.Pool({
			connectionString,
			max,
			connectionTimeoutMillis: 3000,
			query_timeout: 10_000
		});
		this.pool.on('error', () => {
			console.error('PostgreSQL idle connection failed');
		});
	}

	async close(): Promise<void> {
		await this.pool.end();
	}

	private async items(sql: string, values: unknown[]): Promise<VocabItem[]> {
		return (await this.pool.query(sql, values)).rows.map(mapItem);
	}

	async findItem(id: string): Promise<VocabItem | null> {
		return (await this.items('SELECT * FROM vocab_items WHERE id = $1', [id]))[0] ?? null;
	}

	async findByContentHash(hash: string): Promise<VocabItem | null> {
		return (
			(await this.items('SELECT * FROM vocab_items WHERE content_hash = $1', [hash]))[0] ?? null
		);
	}

	async findByImportId(importId: string): Promise<VocabItem | null> {
		return (
			(await this.items('SELECT * FROM vocab_items WHERE import_id = $1', [importId]))[0] ?? null
		);
	}

	async findByNearKey(task: VocabTask, nearKey: string): Promise<VocabItem[]> {
		return this.items('SELECT * FROM vocab_items WHERE task = $1 AND near_key = $2', [
			task,
			nearKey
		]);
	}

	async listItems(filter: VocabFilter = {}): Promise<VocabItem[]> {
		return this.items(
			`SELECT * FROM vocab_items
			 WHERE ($1::text IS NULL OR task = $1)
			   AND ($2::text[] IS NULL OR status = ANY($2))
			 ORDER BY created_at, id`,
			[filter.task ?? null, filter.statuses ?? null]
		);
	}

	private async insertEvent(client: pg.PoolClient, event: VocabEvent): Promise<void> {
		await client.query(
			`INSERT INTO vocab_events
				(id, item_id, actor, action, before_state, after_state, detail, reason, created_at)
			 VALUES ($1, $2, $3, $4, $5::jsonb, $6::jsonb, $7::jsonb, $8, $9)`,
			[
				event.id,
				event.itemId,
				event.actor,
				event.action,
				event.before ? JSON.stringify(event.before) : null,
				JSON.stringify(event.after),
				JSON.stringify(event.detail),
				event.reason,
				event.createdAt
			]
		);
	}

	private async transaction(work: (client: pg.PoolClient) => Promise<void>): Promise<void> {
		const client = await this.pool.connect();
		try {
			await client.query('BEGIN');
			await work(client);
			await client.query('COMMIT');
		} catch (error) {
			await client.query('ROLLBACK');
			throw error;
		} finally {
			client.release();
		}
	}

	async insertItem(item: VocabItem, event: VocabEvent): Promise<void> {
		try {
			await this.transaction(async (client) => {
				await client.query(
					`INSERT INTO vocab_items (
						id, task, unit, word, candidates, roman, stem, sentence, region, variety, note,
						origin, import_id, import_data, contributor_handle, is_anonymous, cc0_consent,
						content_hash, near_key, report_count, status, decision, basis, signoff_by,
						signoff_at, decided_at, round, offensive, hidden, flags, created_at, updated_at
					) VALUES (
						$1, $2, $3, $4, $5::jsonb, $6, $7, $8, $9, $10, $11,
						$12, $13, $14::jsonb, $15, $16, $17,
						$18, $19, $20, $21, $22::jsonb, $23, $24,
						$25, $26, $27, $28, $29, $30::jsonb, $31, $32
					)`,
					[
						item.id,
						item.task,
						item.unit,
						item.word,
						JSON.stringify(item.candidates),
						item.roman,
						item.stem,
						item.sentence,
						item.region,
						item.variety,
						item.note,
						item.origin,
						item.importData?.id ?? null,
						item.importData ? JSON.stringify(item.importData) : null,
						item.contributorHandle,
						item.isAnonymous,
						item.cc0Consent,
						item.contentHash,
						item.nearKey,
						item.reportCount,
						item.status,
						item.decision ? JSON.stringify(item.decision) : null,
						item.basis,
						item.signoffBy,
						item.signoffAt,
						item.decidedAt,
						item.round,
						item.offensive,
						item.hidden,
						JSON.stringify(item.flags),
						item.createdAt,
						item.updatedAt
					]
				);
				await this.insertEvent(client, event);
			});
		} catch (error) {
			if ((error as { code?: string }).code === UNIQUE_VIOLATION) throw new DuplicateItemError();
			throw error;
		}
	}

	async commit({ item, vote, events }: VocabChange): Promise<void> {
		try {
			await this.transaction(async (client) => {
				if (vote) {
					await client.query(
						`INSERT INTO vocab_votes
							(id, item_id, round, voter_fingerprint, choice, value, offensive, comment, created_at)
						 VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9)`,
						[
							vote.id,
							vote.itemId,
							vote.round,
							vote.voterFingerprint,
							vote.choice,
							vote.value,
							vote.offensive,
							vote.comment,
							vote.createdAt
						]
					);
				}
				await client.query(
					`UPDATE vocab_items SET
						status = $2, decision = $3::jsonb, basis = $4, signoff_by = $5, signoff_at = $6,
						decided_at = $7, round = $8, offensive = $9, hidden = $10, flags = $11::jsonb,
						report_count = $12, updated_at = $13
					 WHERE id = $1`,
					[
						item.id,
						item.status,
						item.decision ? JSON.stringify(item.decision) : null,
						item.basis,
						item.signoffBy,
						item.signoffAt,
						item.decidedAt,
						item.round,
						item.offensive,
						item.hidden,
						JSON.stringify(item.flags),
						item.reportCount,
						item.updatedAt
					]
				);
				for (const event of events) await this.insertEvent(client, event);
			});
		} catch (error) {
			if (vote && (error as { code?: string }).code === UNIQUE_VIOLATION) {
				throw new DuplicateVoteError();
			}
			throw error;
		}
	}

	async listVotes(itemId?: string): Promise<VocabVote[]> {
		const res = await this.pool.query(
			'SELECT * FROM vocab_votes WHERE ($1::text IS NULL OR item_id = $1) ORDER BY created_at, id',
			[itemId ?? null]
		);
		return res.rows.map(mapVote);
	}

	async listVotesByVoter(voterFingerprint: string): Promise<VocabVote[]> {
		const res = await this.pool.query('SELECT * FROM vocab_votes WHERE voter_fingerprint = $1', [
			voterFingerprint
		]);
		return res.rows.map(mapVote);
	}

	async listEvents(itemId: string): Promise<VocabEvent[]> {
		const res = await this.pool.query(
			'SELECT * FROM vocab_events WHERE item_id = $1 ORDER BY seq',
			[itemId]
		);
		return res.rows.map(mapEvent);
	}
}

let singleton: VocabStore | null = null;

export function getVocabStore(): VocabStore {
	if (singleton) return singleton;
	const { databaseUrl } = getServerConfig();
	singleton = databaseUrl ? new PostgresVocabStore(databaseUrl) : new InMemoryVocabStore();
	return singleton;
}
