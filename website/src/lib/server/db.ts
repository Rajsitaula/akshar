import crypto from 'node:crypto';
import pg from 'pg';
import { getServerConfig } from './config';
import type {
	AbuseReason,
	AbuseReportRecord,
	ContributionFilter,
	ContributionKind,
	ContributionRecord,
	ContributionStatus,
	ContributionVoteRecord,
	LabStats,
	LeaderboardEntry,
	ModerationEventRecord,
	SentenceTag,
	VoteType
} from './types';
import { computeContentHash } from './validation';

const { Pool } = pg;

export interface InsertContributionParams {
	id: string;
	kind: ContributionKind;
	romanizedInput: string | null;
	devanagariText: string;
	alternativeSpellings: string[];
	meaningPos: string | null;
	usageExample: string | null;
	sentenceTag: SentenceTag | null;
	contextNote: string | null;
	contributorHandle: string | null;
	isAnonymous: boolean;
	cc0Consent: boolean;
	contentHash: string;
}

export interface InsertVoteParams {
	id: string;
	contributionId: string;
	voterFingerprint: string;
	voteType: VoteType;
	suggestedCorrection: string | null;
	comment: string | null;
}

export interface InsertReportParams {
	id: string;
	contributionId: string;
	reporterFingerprint: string;
	reason: AbuseReason;
	details: string | null;
}

export interface InsertModerationEventParams {
	id: string;
	contributionId: string;
	actor: string;
	action: string;
	previousStatus: ContributionStatus | null;
	newStatus: ContributionStatus;
	reason: string | null;
}

export interface ContributionStore {
	checkHealth(): Promise<void>;
	readonly mode: 'postgres' | 'memory';
	findByContentHash(hash: string): Promise<ContributionRecord | null>;
	findById(id: string): Promise<ContributionRecord | null>;
	insertContribution(params: InsertContributionParams): Promise<ContributionRecord>;
	listContributions(filter: ContributionFilter): Promise<ContributionRecord[]>;
	findVoteByVoter(contributionId: string, voterFingerprint: string): Promise<ContributionVoteRecord | null>;
	listVotes(contributionId: string): Promise<ContributionVoteRecord[]>;
	insertVote(params: InsertVoteParams): Promise<ContributionVoteRecord>;
	/** Null when this reporter has already reported the entry. */
	insertReport(params: InsertReportParams): Promise<AbuseReportRecord | null>;
	listReports(options?: { onlyOpen?: boolean; limit?: number }): Promise<AbuseReportRecord[]>;
	resolveReportsForContribution(contributionId: string): Promise<void>;
	insertModerationEvent(params: InsertModerationEventParams): Promise<ModerationEventRecord>;
	listModerationEvents(limit?: number, contributionId?: string): Promise<ModerationEventRecord[]>;
	updateContributionState(
		id: string,
		patch: Partial<
			Pick<
				ContributionRecord,
				'status' | 'confirmCount' | 'rejectCount' | 'reportCount' | 'moderatorNote' | 'verifiedAt'
			>
		>
	): Promise<ContributionRecord | null>;
	listVerifiedForExport(kind?: ContributionKind): Promise<ContributionRecord[]>;
	getStats(): Promise<LabStats>;
}

function mapContributionRow(row: Record<string, unknown>): ContributionRecord {
	const alt = Array.isArray(row.alternative_spellings)
		? row.alternative_spellings.map(String)
		: typeof row.alternative_spellings === 'string'
			? (JSON.parse(row.alternative_spellings) as string[])
			: [];

	return {
		id: String(row.id),
		kind: row.kind as ContributionKind,
		status: row.status as ContributionStatus,
		romanizedInput: row.romanized_input ? String(row.romanized_input) : null,
		devanagariText: String(row.devanagari_text),
		alternativeSpellings: alt,
		meaningPos: row.meaning_pos ? String(row.meaning_pos) : null,
		usageExample: row.usage_example ? String(row.usage_example) : null,
		sentenceTag: (row.sentence_tag as SentenceTag | null) ?? null,
		contextNote: row.context_note ? String(row.context_note) : null,
		contributorHandle: row.contributor_handle ? String(row.contributor_handle) : null,
		isAnonymous: Boolean(row.is_anonymous),
		cc0Consent: Boolean(row.cc0_consent),
		contentHash: String(row.content_hash),
		confirmCount: Number(row.confirm_count ?? 0),
		rejectCount: Number(row.reject_count ?? 0),
		reportCount: Number(row.report_count ?? 0),
		moderatorNote: row.moderator_note ? String(row.moderator_note) : null,
		createdAt: new Date(String(row.created_at)).toISOString(),
		updatedAt: new Date(String(row.updated_at)).toISOString(),
		verifiedAt: row.verified_at ? new Date(String(row.verified_at)).toISOString() : null
	};
}

class PostgresContributionStore implements ContributionStore {
	readonly mode = 'postgres' as const;
	private readonly pool: pg.Pool;

	constructor(connectionString: string) {
		this.pool = new Pool({ connectionString, max: 10, connectionTimeoutMillis: 3000, query_timeout: 3000 });
		// pg emits errors on idle pool clients when PostgreSQL is unavailable.
		// Handle that event so readiness can return 503 instead of crashing Node.
		this.pool.on('error', () => {
			console.error('PostgreSQL idle connection failed');
		});
	}

	async checkHealth(): Promise<void> {
		await this.pool.query("SELECT 1 FROM contributions LIMIT 0");
	}

	async findByContentHash(hash: string): Promise<ContributionRecord | null> {
		const res = await this.pool.query('SELECT * FROM contributions WHERE content_hash = $1 LIMIT 1', [
			hash
		]);
		return res.rows[0] ? mapContributionRow(res.rows[0]) : null;
	}

	async findById(id: string): Promise<ContributionRecord | null> {
		const res = await this.pool.query('SELECT * FROM contributions WHERE id = $1 LIMIT 1', [id]);
		return res.rows[0] ? mapContributionRow(res.rows[0]) : null;
	}

	async insertContribution(params: InsertContributionParams): Promise<ContributionRecord> {
		const res = await this.pool.query(
			`INSERT INTO contributions (
				id, kind, status, romanized_input, devanagari_text, alternative_spellings,
				meaning_pos, usage_example, sentence_tag, context_note,
				contributor_handle, is_anonymous, cc0_consent, content_hash
			) VALUES (
				$1, $2, 'pending', $3, $4, $5::jsonb,
				$6, $7, $8, $9,
				$10, $11, $12, $13
			) RETURNING *`,
			[
				params.id,
				params.kind,
				params.romanizedInput,
				params.devanagariText,
				JSON.stringify(params.alternativeSpellings),
				params.meaningPos,
				params.usageExample,
				params.sentenceTag,
				params.contextNote,
				params.contributorHandle,
				params.isAnonymous,
				params.cc0Consent,
				params.contentHash
			]
		);
		return mapContributionRow(res.rows[0]);
	}

	async listContributions(filter: ContributionFilter): Promise<ContributionRecord[]> {
		const where: string[] = [];
		const values: unknown[] = [];

		if (filter.status && filter.status !== 'all') {
			values.push(filter.status);
			where.push(`status = $${values.length}`);
		}
		if (filter.statuses) {
			values.push([...filter.statuses]);
			where.push(`status = ANY($${values.length}::text[])`);
		}
		if (filter.kind && filter.kind !== 'all') {
			values.push(filter.kind);
			where.push(`kind = $${values.length}`);
		}
		if (filter.search && filter.search.trim()) {
			values.push(`%${filter.search.trim()}%`);
			where.push(
				`(devanagari_text ILIKE $${values.length} OR COALESCE(romanized_input, '') ILIKE $${values.length} OR COALESCE(context_note, '') ILIKE $${values.length})`
			);
		}

		const limit = Math.min(200, Math.max(1, filter.limit ?? 50));
		const offset = Math.max(0, filter.offset ?? 0);
		values.push(limit, offset);

		const clause = where.length > 0 ? `WHERE ${where.join(' AND ')}` : '';
		const sql = `SELECT * FROM contributions ${clause} ORDER BY created_at DESC LIMIT $${values.length - 1} OFFSET $${values.length}`;
		const res = await this.pool.query(sql, values);
		return res.rows.map(mapContributionRow);
	}

	async findVoteByVoter(
		contributionId: string,
		voterFingerprint: string
	): Promise<ContributionVoteRecord | null> {
		const res = await this.pool.query(
			'SELECT * FROM contribution_votes WHERE contribution_id = $1 AND voter_fingerprint = $2 LIMIT 1',
			[contributionId, voterFingerprint]
		);
		const row = res.rows[0];
		if (!row) return null;
		return {
			id: String(row.id),
			contributionId: String(row.contribution_id),
			voterFingerprint: String(row.voter_fingerprint),
			voteType: row.vote_type as VoteType,
			suggestedCorrection: row.suggested_correction ? String(row.suggested_correction) : null,
			comment: row.comment ? String(row.comment) : null,
			createdAt: new Date(String(row.created_at)).toISOString()
		};
	}

	async listVotes(contributionId: string): Promise<ContributionVoteRecord[]> {
		const res = await this.pool.query(
			'SELECT * FROM contribution_votes WHERE contribution_id = $1 ORDER BY created_at DESC',
			[contributionId]
		);
		return res.rows.map((row) => ({
			id: String(row.id),
			contributionId: String(row.contribution_id),
			voterFingerprint: String(row.voter_fingerprint),
			voteType: row.vote_type as VoteType,
			suggestedCorrection: row.suggested_correction ? String(row.suggested_correction) : null,
			comment: row.comment ? String(row.comment) : null,
			createdAt: new Date(String(row.created_at)).toISOString()
		}));
	}

	async insertVote(params: InsertVoteParams): Promise<ContributionVoteRecord> {
		const res = await this.pool.query(
			`INSERT INTO contribution_votes (
				id, contribution_id, voter_fingerprint, vote_type, suggested_correction, comment
			) VALUES ($1, $2, $3, $4, $5, $6) RETURNING *`,
			[
				params.id,
				params.contributionId,
				params.voterFingerprint,
				params.voteType,
				params.suggestedCorrection,
				params.comment
			]
		);
		const row = res.rows[0];
		return {
			id: String(row.id),
			contributionId: String(row.contribution_id),
			voterFingerprint: String(row.voter_fingerprint),
			voteType: row.vote_type as VoteType,
			suggestedCorrection: row.suggested_correction ? String(row.suggested_correction) : null,
			comment: row.comment ? String(row.comment) : null,
			createdAt: new Date(String(row.created_at)).toISOString()
		};
	}

	async insertReport(params: InsertReportParams): Promise<AbuseReportRecord | null> {
		const res = await this.pool.query(
			`INSERT INTO abuse_reports (
				id, contribution_id, reporter_fingerprint, reason, details
			) VALUES ($1, $2, $3, $4, $5)
			ON CONFLICT (contribution_id, reporter_fingerprint) DO NOTHING RETURNING *`,
			[params.id, params.contributionId, params.reporterFingerprint, params.reason, params.details]
		);
		const row = res.rows[0];
		if (!row) return null;
		return {
			id: String(row.id),
			contributionId: String(row.contribution_id),
			reporterFingerprint: String(row.reporter_fingerprint),
			reason: row.reason as AbuseReason,
			details: row.details ? String(row.details) : null,
			resolved: Boolean(row.resolved),
			createdAt: new Date(String(row.created_at)).toISOString()
		};
	}

	async listReports(options: { onlyOpen?: boolean; limit?: number } = {}): Promise<AbuseReportRecord[]> {
		const limit = Math.min(200, Math.max(1, options.limit ?? 50));
		const sql = options.onlyOpen
			? 'SELECT * FROM abuse_reports WHERE resolved = FALSE ORDER BY created_at DESC LIMIT $1'
			: 'SELECT * FROM abuse_reports ORDER BY created_at DESC LIMIT $1';
		const res = await this.pool.query(sql, [limit]);
		return res.rows.map((row) => ({
			id: String(row.id),
			contributionId: String(row.contribution_id),
			reporterFingerprint: String(row.reporter_fingerprint),
			reason: row.reason as AbuseReason,
			details: row.details ? String(row.details) : null,
			resolved: Boolean(row.resolved),
			createdAt: new Date(String(row.created_at)).toISOString()
		}));
	}

	async resolveReportsForContribution(contributionId: string): Promise<void> {
		await this.pool.query('UPDATE abuse_reports SET resolved = TRUE WHERE contribution_id = $1', [
			contributionId
		]);
	}

	async insertModerationEvent(params: InsertModerationEventParams): Promise<ModerationEventRecord> {
		const res = await this.pool.query(
			`INSERT INTO moderation_events (
				id, contribution_id, actor, action, previous_status, new_status, reason
			) VALUES ($1, $2, $3, $4, $5, $6, $7) RETURNING *`,
			[
				params.id,
				params.contributionId,
				params.actor,
				params.action,
				params.previousStatus,
				params.newStatus,
				params.reason
			]
		);
		const row = res.rows[0];
		return {
			id: String(row.id),
			contributionId: String(row.contribution_id),
			actor: String(row.actor),
			action: String(row.action),
			previousStatus: (row.previous_status as ContributionStatus | null) ?? null,
			newStatus: row.new_status as ContributionStatus,
			reason: row.reason ? String(row.reason) : null,
			createdAt: new Date(String(row.created_at)).toISOString()
		};
	}

	async listModerationEvents(limit = 50, contributionId?: string): Promise<ModerationEventRecord[]> {
		const res = await this.pool.query(
			'SELECT * FROM moderation_events WHERE ($2::text IS NULL OR contribution_id = $2) ORDER BY created_at DESC LIMIT $1',
			[Math.min(200, Math.max(1, limit)), contributionId ?? null]
		);
		return res.rows.map((row) => ({
			id: String(row.id),
			contributionId: String(row.contribution_id),
			actor: String(row.actor),
			action: String(row.action),
			previousStatus: (row.previous_status as ContributionStatus | null) ?? null,
			newStatus: row.new_status as ContributionStatus,
			reason: row.reason ? String(row.reason) : null,
			createdAt: new Date(String(row.created_at)).toISOString()
		}));
	}

	async updateContributionState(
		id: string,
		patch: Partial<
			Pick<
				ContributionRecord,
				'status' | 'confirmCount' | 'rejectCount' | 'reportCount' | 'moderatorNote' | 'verifiedAt'
			>
		>
	): Promise<ContributionRecord | null> {
		const sets: string[] = ['updated_at = NOW()'];
		const values: unknown[] = [];

		if (patch.status !== undefined) {
			values.push(patch.status);
			sets.push(`status = $${values.length}`);
		}
		if (patch.confirmCount !== undefined) {
			values.push(patch.confirmCount);
			sets.push(`confirm_count = $${values.length}`);
		}
		if (patch.rejectCount !== undefined) {
			values.push(patch.rejectCount);
			sets.push(`reject_count = $${values.length}`);
		}
		if (patch.reportCount !== undefined) {
			values.push(patch.reportCount);
			sets.push(`report_count = $${values.length}`);
		}
		if (patch.moderatorNote !== undefined) {
			values.push(patch.moderatorNote);
			sets.push(`moderator_note = $${values.length}`);
		}
		if (patch.verifiedAt !== undefined) {
			values.push(patch.verifiedAt);
			sets.push(`verified_at = $${values.length}`);
		}

		values.push(id);
		const res = await this.pool.query(
			`UPDATE contributions SET ${sets.join(', ')} WHERE id = $${values.length} RETURNING *`,
			values
		);
		return res.rows[0] ? mapContributionRow(res.rows[0]) : null;
	}

	async listVerifiedForExport(kind?: ContributionKind): Promise<ContributionRecord[]> {
		const res = kind
			? await this.pool.query(
					`SELECT * FROM contributions WHERE status = 'verified' AND cc0_consent = TRUE AND kind = $1 ORDER BY verified_at ASC, created_at ASC`,
					[kind]
				)
			: await this.pool.query(
					`SELECT * FROM contributions WHERE status = 'verified' AND cc0_consent = TRUE ORDER BY verified_at ASC, created_at ASC`
				);
		return res.rows.map(mapContributionRow);
	}

	async getStats(): Promise<LabStats> {
		const [statusRes, kindRes, reportRes, boardRes] = await Promise.all([
			this.pool.query('SELECT status, COUNT(*)::int AS count FROM contributions GROUP BY status'),
			this.pool.query('SELECT kind, COUNT(*)::int AS count FROM contributions GROUP BY kind'),
			this.pool.query('SELECT COUNT(*)::int AS count FROM abuse_reports WHERE resolved = FALSE'),
			this.pool.query(`
				SELECT
					contributor_handle AS handle,
					COUNT(*)::int AS verified_count,
					COUNT(*) FILTER (WHERE kind = 'transliteration')::int AS transliteration_count,
					COUNT(*) FILTER (WHERE kind = 'dictionary')::int AS dictionary_count,
					COUNT(*) FILTER (WHERE kind = 'sentence')::int AS sentence_count
				FROM contributions
				WHERE status = 'verified' AND contributor_handle IS NOT NULL AND is_anonymous = FALSE
				GROUP BY contributor_handle
				ORDER BY verified_count DESC, contributor_handle ASC
				LIMIT 25
			`)
		]);

		const counts: Record<ContributionStatus, number> = {
			pending: 0,
			verified: 0,
			rejected: 0,
			disputed: 0
		};
		for (const row of statusRes.rows) {
			counts[row.status as ContributionStatus] = Number(row.count);
		}

		const byKind: Record<ContributionKind, number> = {
			transliteration: 0,
			dictionary: 0,
			sentence: 0
		};
		for (const row of kindRes.rows) {
			byKind[row.kind as ContributionKind] = Number(row.count);
		}

		const leaderboard: LeaderboardEntry[] = boardRes.rows.map((row) => ({
			handle: String(row.handle),
			verifiedCount: Number(row.verified_count),
			transliterationCount: Number(row.transliteration_count),
			dictionaryCount: Number(row.dictionary_count),
			sentenceCount: Number(row.sentence_count)
		}));

		return {
			storageMode: 'postgres',
			total: counts.pending + counts.verified + counts.rejected + counts.disputed,
			pending: counts.pending,
			verified: counts.verified,
			rejected: counts.rejected,
			disputed: counts.disputed,
			openAbuseReports: Number(reportRes.rows[0]?.count ?? 0),
			byKind,
			leaderboard
		};
	}
}

export class InMemoryContributionStore implements ContributionStore {
	readonly mode = 'memory' as const;
	private readonly contributions = new Map<string, ContributionRecord>();
	private readonly hashIndex = new Map<string, string>();
	private readonly votes: ContributionVoteRecord[] = [];
	private readonly reports: AbuseReportRecord[] = [];
	private readonly events: ModerationEventRecord[] = [];

	constructor(options: { seed?: boolean } = {}) {
		if (options.seed) {
			this.seedInitialEntries();
		}
	}

	private seedInitialEntries(): void {
		const now = Date.now();
		const mkTime = (hoursAgo: number) => new Date(now - hoursAgo * 3600_000).toISOString();

		const samples: Array<Omit<ContributionRecord, 'contentHash'>> = [
			{
				id: 'seed_tr_01',
				kind: 'transliteration',
				status: 'verified',
				romanizedInput: 'chha',
				devanagariText: 'छ',
				alternativeSpellings: ['cha', 'xa'],
				meaningPos: null,
				usageExample: null,
				sentenceTag: null,
				contextNote: 'Everyday Nepali copula with common chat variant "xa".',
				contributorHandle: 'akshar-seed',
				isAnonymous: false,
				cc0Consent: true,
				confirmCount: 3,
				rejectCount: 0,
				reportCount: 0,
				moderatorNote: 'Seeded baseline reference example.',
				createdAt: mkTime(48),
				updatedAt: mkTime(36),
				verifiedAt: mkTime(36)
			},
			{
				id: 'seed_tr_02',
				kind: 'transliteration',
				status: 'verified',
				romanizedInput: 'hunchha',
				devanagariText: 'हुन्छ',
				alternativeSpellings: ['huncha', 'hunxa'],
				meaningPos: null,
				usageExample: null,
				sentenceTag: null,
				contextNote: 'High-frequency verb form used across formal and chat Nepali.',
				contributorHandle: 'akshar-seed',
				isAnonymous: false,
				cc0Consent: true,
				confirmCount: 3,
				rejectCount: 0,
				reportCount: 0,
				moderatorNote: 'Seeded baseline reference example.',
				createdAt: mkTime(44),
				updatedAt: mkTime(30),
				verifiedAt: mkTime(30)
			},
			{
				id: 'seed_tr_03',
				kind: 'transliteration',
				status: 'pending',
				romanizedInput: 'chhaina',
				devanagariText: 'छैन',
				alternativeSpellings: ['chaina', 'xaina'],
				meaningPos: null,
				usageExample: null,
				sentenceTag: null,
				contextNote: 'Negative copula; awaiting community confirmation.',
				contributorHandle: 'nepal-typist',
				isAnonymous: false,
				cc0Consent: true,
				confirmCount: 1,
				rejectCount: 0,
				reportCount: 0,
				moderatorNote: null,
				createdAt: mkTime(18),
				updatedAt: mkTime(18),
				verifiedAt: null
			},
			{
				id: 'seed_dict_01',
				kind: 'dictionary',
				status: 'pending',
				romanizedInput: 'sajilo',
				devanagariText: 'सजिलो',
				alternativeSpellings: ['सजिलै'],
				meaningPos: 'adjective - easy, simple, convenient',
				usageExample: 'यो किबोर्ड चलाउन धेरै सजिलो छ।',
				sentenceTag: null,
				contextNote: 'Common everyday Nepali adjective.',
				contributorHandle: 'nepal-typist',
				isAnonymous: false,
				cc0Consent: true,
				confirmCount: 2,
				rejectCount: 0,
				reportCount: 0,
				moderatorNote: null,
				createdAt: mkTime(12),
				updatedAt: mkTime(12),
				verifiedAt: null
			},
			{
				id: 'seed_sent_01',
				kind: 'sentence',
				status: 'verified',
				romanizedInput: 'aaja office jaana ali dhila hunchha',
				devanagariText: 'आज office जान अलि ढिला हुन्छ',
				alternativeSpellings: [],
				meaningPos: null,
				usageExample: null,
				sentenceTag: 'mixed-nepali-english',
				contextNote: 'Natural Nepali-English workplace code-switching example.',
				contributorHandle: 'akshar-seed',
				isAnonymous: false,
				cc0Consent: true,
				confirmCount: 4,
				rejectCount: 0,
				reportCount: 0,
				moderatorNote: 'Verified code-switching benchmark sample.',
				createdAt: mkTime(32),
				updatedAt: mkTime(24),
				verifiedAt: mkTime(24)
			},
			{
				id: 'seed_sent_02',
				kind: 'sentence',
				status: 'pending',
				romanizedInput: 'tapai lai kasto chha, bholi bhetaunla hai',
				devanagariText: 'तपाईंलाई कस्तो छ, भोलि भेटौंला है',
				alternativeSpellings: [],
				meaningPos: null,
				usageExample: null,
				sentenceTag: 'colloquial',
				contextNote: 'Natural everyday greeting and farewell.',
				contributorHandle: null,
				isAnonymous: true,
				cc0Consent: true,
				confirmCount: 1,
				rejectCount: 0,
				reportCount: 0,
				moderatorNote: null,
				createdAt: mkTime(6),
				updatedAt: mkTime(6),
				verifiedAt: null
			}
		];

		for (const item of samples) {
			const contentHash = computeContentHash({
				kind: item.kind,
				romanizedInput: item.romanizedInput,
				devanagariText: item.devanagariText,
				sentenceTag: item.sentenceTag
			});
			const record: ContributionRecord = { ...item, contentHash };
			this.contributions.set(record.id, record);
			this.hashIndex.set(contentHash, record.id);
			this.events.push({
				id: `evt_${record.id}`,
				contributionId: record.id,
				actor: record.status === 'verified' ? 'system-seed' : 'community',
				action: record.status === 'verified' ? 'verified' : 'submitted',
				previousStatus: null,
				newStatus: record.status,
				reason: record.moderatorNote ?? 'Initial sample contribution (in-memory store)',
				createdAt: record.updatedAt
			});
		}
	}

	async checkHealth(): Promise<void> {}

	async findByContentHash(hash: string): Promise<ContributionRecord | null> {
		const id = this.hashIndex.get(hash);
		return id ? (this.contributions.get(id) ?? null) : null;
	}

	async findById(id: string): Promise<ContributionRecord | null> {
		return this.contributions.get(id) ?? null;
	}

	async insertContribution(params: InsertContributionParams): Promise<ContributionRecord> {
		const now = new Date().toISOString();
		const record: ContributionRecord = {
			id: params.id,
			kind: params.kind,
			status: 'pending',
			romanizedInput: params.romanizedInput,
			devanagariText: params.devanagariText,
			alternativeSpellings: [...params.alternativeSpellings],
			meaningPos: params.meaningPos,
			usageExample: params.usageExample,
			sentenceTag: params.sentenceTag,
			contextNote: params.contextNote,
			contributorHandle: params.contributorHandle,
			isAnonymous: params.isAnonymous,
			cc0Consent: params.cc0Consent,
			contentHash: params.contentHash,
			confirmCount: 0,
			rejectCount: 0,
			reportCount: 0,
			moderatorNote: null,
			createdAt: now,
			updatedAt: now,
			verifiedAt: null
		};
		this.contributions.set(record.id, record);
		this.hashIndex.set(record.contentHash, record.id);
		return { ...record };
	}

	async listContributions(filter: ContributionFilter): Promise<ContributionRecord[]> {
		const search = filter.search?.trim().toLowerCase() ?? '';
		const filtered = [...this.contributions.values()].filter((c) => {
			if (filter.status && filter.status !== 'all' && c.status !== filter.status) return false;
			if (filter.statuses && !filter.statuses.includes(c.status)) return false;
			if (filter.kind && filter.kind !== 'all' && c.kind !== filter.kind) return false;
			if (search) {
				const haystack = [
					c.devanagariText,
					c.romanizedInput ?? '',
					c.alternativeSpellings.join(' '),
					c.contextNote ?? '',
					c.meaningPos ?? ''
				]
					.join(' ')
					.toLowerCase();
				if (!haystack.includes(search)) return false;
			}
			return true;
		});

		filtered.sort((a, b) => b.createdAt.localeCompare(a.createdAt));
		const offset = Math.max(0, filter.offset ?? 0);
		const limit = Math.min(200, Math.max(1, filter.limit ?? 50));
		return filtered.slice(offset, offset + limit).map((r) => ({ ...r }));
	}

	async findVoteByVoter(
		contributionId: string,
		voterFingerprint: string
	): Promise<ContributionVoteRecord | null> {
		return (
			this.votes.find(
				(v) => v.contributionId === contributionId && v.voterFingerprint === voterFingerprint
			) ?? null
		);
	}

	async listVotes(contributionId: string): Promise<ContributionVoteRecord[]> {
		return this.votes
			.filter((v) => v.contributionId === contributionId)
			.sort((a, b) => b.createdAt.localeCompare(a.createdAt));
	}

	async insertVote(params: InsertVoteParams): Promise<ContributionVoteRecord> {
		const record: ContributionVoteRecord = {
			...params,
			createdAt: new Date().toISOString()
		};
		this.votes.push(record);
		return { ...record };
	}

	async insertReport(params: InsertReportParams): Promise<AbuseReportRecord | null> {
		const repeated = this.reports.some(
			(r) =>
				r.contributionId === params.contributionId &&
				r.reporterFingerprint === params.reporterFingerprint
		);
		if (repeated) return null;
		const record: AbuseReportRecord = {
			...params,
			resolved: false,
			createdAt: new Date().toISOString()
		};
		this.reports.push(record);
		return { ...record };
	}

	async listReports(options: { onlyOpen?: boolean; limit?: number } = {}): Promise<AbuseReportRecord[]> {
		const limit = Math.min(200, Math.max(1, options.limit ?? 50));
		return this.reports
			.filter((r) => (!options.onlyOpen ? true : !r.resolved))
			.sort((a, b) => b.createdAt.localeCompare(a.createdAt))
			.slice(0, limit);
	}

	async resolveReportsForContribution(contributionId: string): Promise<void> {
		for (const report of this.reports) {
			if (report.contributionId === contributionId) {
				report.resolved = true;
			}
		}
	}

	async insertModerationEvent(params: InsertModerationEventParams): Promise<ModerationEventRecord> {
		const record: ModerationEventRecord = {
			...params,
			createdAt: new Date().toISOString()
		};
		this.events.push(record);
		return { ...record };
	}

	async listModerationEvents(limit = 50, contributionId?: string): Promise<ModerationEventRecord[]> {
		return this.events
			.filter((e) => !contributionId || e.contributionId === contributionId)
			.sort((a, b) => b.createdAt.localeCompare(a.createdAt))
			.slice(0, Math.min(200, Math.max(1, limit)));
	}

	async updateContributionState(
		id: string,
		patch: Partial<
			Pick<
				ContributionRecord,
				'status' | 'confirmCount' | 'rejectCount' | 'reportCount' | 'moderatorNote' | 'verifiedAt'
			>
		>
	): Promise<ContributionRecord | null> {
		const existing = this.contributions.get(id);
		if (!existing) return null;
		const updated: ContributionRecord = {
			...existing,
			...patch,
			updatedAt: new Date().toISOString()
		};
		this.contributions.set(id, updated);
		return { ...updated };
	}

	async listVerifiedForExport(kind?: ContributionKind): Promise<ContributionRecord[]> {
		return [...this.contributions.values()]
			.filter((c) => c.status === 'verified' && c.cc0Consent && (!kind || c.kind === kind))
			.sort((a, b) => (a.verifiedAt ?? a.createdAt).localeCompare(b.verifiedAt ?? b.createdAt))
			.map((r) => ({ ...r }));
	}

	async getStats(): Promise<LabStats> {
		let pending = 0;
		let verified = 0;
		let rejected = 0;
		let disputed = 0;
		const byKind: Record<ContributionKind, number> = {
			transliteration: 0,
			dictionary: 0,
			sentence: 0
		};
		const board = new Map<string, LeaderboardEntry>();

		for (const c of this.contributions.values()) {
			if (c.status === 'pending') pending += 1;
			else if (c.status === 'verified') verified += 1;
			else if (c.status === 'rejected') rejected += 1;
			else if (c.status === 'disputed') disputed += 1;

			byKind[c.kind] += 1;

			if (c.status === 'verified' && !c.isAnonymous && c.contributorHandle) {
				const entry = board.get(c.contributorHandle) ?? {
					handle: c.contributorHandle,
					verifiedCount: 0,
					transliterationCount: 0,
					dictionaryCount: 0,
					sentenceCount: 0
				};
				entry.verifiedCount += 1;
				if (c.kind === 'transliteration') entry.transliterationCount += 1;
				if (c.kind === 'dictionary') entry.dictionaryCount += 1;
				if (c.kind === 'sentence') entry.sentenceCount += 1;
				board.set(c.contributorHandle, entry);
			}
		}

		const leaderboard = [...board.values()]
			.sort((a, b) => b.verifiedCount - a.verifiedCount || a.handle.localeCompare(b.handle))
			.slice(0, 25);

		return {
			storageMode: 'memory',
			total: this.contributions.size,
			pending,
			verified,
			rejected,
			disputed,
			openAbuseReports: this.reports.filter((r) => !r.resolved).length,
			byKind,
			leaderboard
		};
	}
}

export function createInMemoryStore(options: { seed?: boolean } = {}): InMemoryContributionStore {
	return new InMemoryContributionStore(options);
}

export function generateRecordId(prefix: string): string {
	return `${prefix}_${crypto.randomUUID().replaceAll('-', '').slice(0, 16)}`;
}

let singletonStore: ContributionStore | null = null;
let warnedProductionMemory = false;

export function getStore(): ContributionStore {
	if (singletonStore) return singletonStore;

	const cfg = getServerConfig();
	if (cfg.databaseUrl) {
		singletonStore = new PostgresContributionStore(cfg.databaseUrl);
		return singletonStore;
	}

	if (cfg.nodeEnv === 'production' && !warnedProductionMemory) {
		warnedProductionMemory = true;
		console.warn(
			'[akshar-lab] WARNING: Running in production without DATABASE_URL. Falling back to ephemeral in-memory storage! Set DATABASE_URL to persist Akshar Lab contributions in PostgreSQL.'
		);
	}

	singletonStore = new InMemoryContributionStore({ seed: true });
	return singletonStore;
}
