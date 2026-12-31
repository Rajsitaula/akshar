import {
	generateRecordId,
	getStore,
	type ContributionStore
} from './db';
import type {
	AbuseReason,
	AbuseReportRecord,
	AdminModerationAction,
	ContributionCreateInput,
	ContributionFilter,
	ContributionKind,
	ContributionRecord,
	ContributionStatus,
	ContributionVoteRecord,
	LabStats,
	ModerationEventRecord,
	PublicContribution,
	VoteType
} from './types';
import {
	VALID_ABUSE_REASONS,
	detectPii,
	detectSpam,
	normalizePlainText,
	validateContributionInput
} from './validation';

export const COMMUNITY_VERIFY_THRESHOLD = 3;
export const COMMUNITY_REJECT_THRESHOLD = 3;
export const ABUSE_DISPUTE_THRESHOLD = 2;

/** The only states an unauthenticated visitor may read. `disputed` can hold quarantined PII. */
export const PUBLIC_STATUSES: readonly ContributionStatus[] = ['pending', 'verified'];

export function isPublicStatus(status: ContributionStatus): boolean {
	return PUBLIC_STATUSES.includes(status);
}

export function toPublicContribution(record: ContributionRecord): PublicContribution {
	const { moderatorNote: _moderatorNote, contentHash: _contentHash, ...visible } = record;
	return visible;
}

/**
 * The response to a public vote or report. An entry that is no longer public is reduced to its
 * state, so that knowing an id is not enough to read quarantined text back.
 */
export function toPublicOutcome(
	record: ContributionRecord
): PublicContribution | Pick<ContributionRecord, 'id' | 'kind' | 'status'> {
	if (!isPublicStatus(record.status)) {
		return { id: record.id, kind: record.kind, status: record.status };
	}
	return toPublicContribution(record);
}

export type ServiceError = {
	ok: false;
	status: number;
	code: string;
	errors: string[];
	existingId?: string;
};

export type ServiceResult<T> = { ok: true; data: T } | ServiceError;

export class ContributionService {
	constructor(private readonly store: ContributionStore) {}

	get storageMode(): 'postgres' | 'memory' {
		return this.store.mode;
	}

	async submitContribution(input: ContributionCreateInput): Promise<ServiceResult<ContributionRecord>> {
		const validated = validateContributionInput(input);
		if (!validated.ok) {
			return {
				ok: false,
				status: validated.code === 'pii_detected' ? 422 : 400,
				code: validated.code,
				errors: validated.errors
			};
		}

		const existing = await this.store.findByContentHash(validated.data.contentHash);
		if (existing) {
			return {
				ok: false,
				status: 409,
				code: 'duplicate_contribution',
				errors: [
					`An identical ${existing.kind} entry already exists in Akshar Lab (status: ${existing.status}). You can help verify it in the review queue instead.`
				],
				existingId: existing.id
			};
		}

		const id = generateRecordId('ctr');
		const created = await this.store.insertContribution({
			id,
			kind: validated.data.kind,
			romanizedInput: validated.data.romanizedInput,
			devanagariText: validated.data.devanagariText,
			alternativeSpellings: validated.data.alternativeSpellings,
			meaningPos: validated.data.meaningPos,
			usageExample: validated.data.usageExample,
			sentenceTag: validated.data.sentenceTag,
			contextNote: validated.data.contextNote,
			contributorHandle: validated.data.contributorHandle,
			isAnonymous: validated.data.isAnonymous,
			cc0Consent: validated.data.cc0Consent,
			contentHash: validated.data.contentHash
		});

		await this.store.insertModerationEvent({
			id: generateRecordId('evt'),
			contributionId: created.id,
			actor: created.isAnonymous ? 'anonymous' : (created.contributorHandle ?? 'contributor'),
			action: 'submitted',
			previousStatus: null,
			newStatus: 'pending',
			reason: 'Community submission entered pending verification queue'
		});

		return { ok: true, data: created };
	}

	async listContributions(filter: ContributionFilter = {}): Promise<ContributionRecord[]> {
		return this.store.listContributions(filter);
	}

	/**
	 * Listing for a caller without an administrator session. `disputed` and `rejected` yield
	 * nothing, and `all` means every public status.
	 */
	async listPublicContributions(filter: ContributionFilter = {}): Promise<PublicContribution[]> {
		if (filter.status && filter.status !== 'all' && !isPublicStatus(filter.status)) return [];
		const rows = await this.store.listContributions({ ...filter, statuses: PUBLIC_STATUSES });
		return rows.map(toPublicContribution);
	}

	async getContribution(id: string): Promise<ContributionRecord | null> {
		return this.store.findById(id);
	}

	async voteOnContribution(
		id: string,
		params: {
			voterFingerprint: string;
			voteType: VoteType;
			suggestedCorrection?: string | null;
			comment?: string | null;
		}
	): Promise<ServiceResult<{ contribution: ContributionRecord; vote: ContributionVoteRecord }>> {
		if (!['verify', 'reject', 'correction', 'unsure'].includes(params.voteType)) {
			return {
				ok: false,
				status: 400,
				code: 'invalid_vote_type',
				errors: ['Vote type must be verify, reject, correction, or unsure.']
			};
		}

		const contribution = await this.store.findById(id);
		if (!contribution) {
			return {
				ok: false,
				status: 404,
				code: 'not_found',
				errors: ['Contribution not found.']
			};
		}

		if (contribution.status === 'rejected') {
			return {
				ok: false,
				status: 409,
				code: 'already_rejected',
				errors: ['This contribution has already been rejected and is closed for community voting.']
			};
		}

		const prior = await this.store.findVoteByVoter(id, params.voterFingerprint);
		if (prior) {
			return {
				ok: false,
				status: 409,
				code: 'already_voted',
				errors: ['You have already submitted a review vote for this entry.']
			};
		}

		const suggestedCorrection = normalizePlainText(params.suggestedCorrection);
		const comment = normalizePlainText(params.comment);

		if (params.voteType === 'correction' && !suggestedCorrection) {
			return {
				ok: false,
				status: 400,
				code: 'missing_correction',
				errors: ['Please provide your suggested Nepali or Romanized correction.']
			};
		}

		for (const field of [suggestedCorrection, comment]) {
			if (!field) continue;
			if (field.length > 300) {
				return {
					ok: false,
					status: 400,
					code: 'too_long',
					errors: ['Correction and review comments must be 300 characters or fewer.']
				};
			}
			const pii = detectPii(field);
			if (pii.hasPii) {
				return {
					ok: false,
					status: 422,
					code: 'pii_detected',
					errors: [
						`Review text blocked for privacy protection (${pii.reasons.join(', ')}). Never include personal data.`
					]
				};
			}
			const spam = detectSpam(field);
			if (spam) {
				return { ok: false, status: 400, code: 'spam_detected', errors: [spam] };
			}
		}

		const vote = await this.store.insertVote({
			id: generateRecordId('vot'),
			contributionId: id,
			voterFingerprint: params.voterFingerprint,
			voteType: params.voteType,
			suggestedCorrection,
			comment
		});

		const nextConfirm =
			contribution.confirmCount + (params.voteType === 'verify' ? 1 : 0);
		const nextReject =
			contribution.rejectCount + (params.voteType === 'reject' ? 1 : 0);

		let nextStatus: ContributionStatus = contribution.status;
		let verifiedAt = contribution.verifiedAt;
		let transitionAction: string | null = null;
		let transitionReason: string | null = null;

		// "I do not know" is recorded so it is not asked again, and changes nothing.
		if (contribution.status === 'pending' && params.voteType !== 'unsure') {
			if (params.voteType === 'correction') {
				nextStatus = 'disputed';
				transitionAction = 'marked_disputed';
				transitionReason = `Community correction suggested: ${suggestedCorrection}`;
			} else if (nextConfirm >= COMMUNITY_VERIFY_THRESHOLD && nextReject === 0) {
				nextStatus = 'verified';
				verifiedAt = new Date().toISOString();
				transitionAction = 'community_verified';
				transitionReason = `Reached ${nextConfirm} independent community confirmations with 0 rejections.`;
			} else if (nextReject >= COMMUNITY_REJECT_THRESHOLD && nextConfirm === 0) {
				nextStatus = 'rejected';
				transitionAction = 'community_rejected';
				transitionReason = `Reached ${nextReject} independent community rejections with 0 confirmations.`;
			} else if (
				(nextConfirm >= 1 && nextReject >= 2) ||
				(nextConfirm >= 2 && nextReject >= 1)
			) {
				nextStatus = 'disputed';
				transitionAction = 'marked_disputed';
				transitionReason = `Conflicting community reviews (${nextConfirm} confirm / ${nextReject} reject); escalated for maintainer review.`;
			}
		} else if (contribution.status === 'verified' && (params.voteType === 'reject' || params.voteType === 'correction')) {
			if (nextReject >= 2 || params.voteType === 'correction') {
				nextStatus = 'disputed';
				verifiedAt = null;
				transitionAction = 'reopened_disputed';
				transitionReason = 'Verified entry contested by community review; escalated for maintainer adjudication.';
			}
		}

		const updated = await this.store.updateContributionState(id, {
			status: nextStatus,
			confirmCount: nextConfirm,
			rejectCount: nextReject,
			verifiedAt
		});

		if (!updated) {
			return { ok: false, status: 404, code: 'not_found', errors: ['Contribution not found.'] };
		}

		if (transitionAction && nextStatus !== contribution.status) {
			await this.store.insertModerationEvent({
				id: generateRecordId('evt'),
				contributionId: id,
				actor: 'community-consensus',
				action: transitionAction,
				previousStatus: contribution.status,
				newStatus: nextStatus,
				reason: transitionReason
			});
		}

		return { ok: true, data: { contribution: updated, vote } };
	}

	async reportContribution(
		id: string,
		params: {
			reporterFingerprint: string;
			reason: AbuseReason;
			details?: string | null;
		}
	): Promise<ServiceResult<{ contribution: ContributionRecord; report: AbuseReportRecord }>> {
		if (!VALID_ABUSE_REASONS.has(params.reason)) {
			return {
				ok: false,
				status: 400,
				code: 'invalid_reason',
				errors: ['Abuse report reason must be spam, pii, abusive, wrong_language, copyright, or other.']
			};
		}

		const contribution = await this.store.findById(id);
		if (!contribution) {
			return { ok: false, status: 404, code: 'not_found', errors: ['Contribution not found.'] };
		}

		const details = normalizePlainText(params.details);
		if (details && details.length > 400) {
			return {
				ok: false,
				status: 400,
				code: 'too_long',
				errors: ['Report details must be 400 characters or fewer.']
			};
		}
		if (details) {
			const pii = detectPii(details);
			if (pii.hasPii) {
				return {
					ok: false,
					status: 422,
					code: 'pii_detected',
					errors: [
						`Report text blocked for privacy protection (${pii.reasons.join(', ')}). Say what is wrong without repeating the personal data.`
					]
				};
			}
			const spam = detectSpam(details);
			if (spam) {
				return { ok: false, status: 400, code: 'spam_detected', errors: [spam] };
			}
		}

		const report = await this.store.insertReport({
			id: generateRecordId('rpt'),
			contributionId: id,
			reporterFingerprint: params.reporterFingerprint,
			reason: params.reason,
			details
		});
		if (!report) {
			return {
				ok: false,
				status: 409,
				code: 'already_reported',
				errors: ['You have already reported this entry.']
			};
		}

		const nextReportCount = contribution.reportCount + 1;
		let nextStatus: ContributionStatus = contribution.status;
		let verifiedAt = contribution.verifiedAt;

		// PII reports immediately quarantine to disputed; other reports escalate at threshold.
		if (
			(params.reason === 'pii' || nextReportCount >= ABUSE_DISPUTE_THRESHOLD) &&
			(contribution.status === 'pending' || contribution.status === 'verified')
		) {
			nextStatus = 'disputed';
			verifiedAt = null;
		}

		const updated = await this.store.updateContributionState(id, {
			status: nextStatus,
			reportCount: nextReportCount,
			verifiedAt
		});

		if (!updated) {
			return { ok: false, status: 404, code: 'not_found', errors: ['Contribution not found.'] };
		}

		if (nextStatus !== contribution.status) {
			await this.store.insertModerationEvent({
				id: generateRecordId('evt'),
				contributionId: id,
				actor: 'abuse-guard',
				action: 'quarantined_disputed',
				previousStatus: contribution.status,
				newStatus: nextStatus,
				reason: `Flagged for ${params.reason} (${nextReportCount} report(s)); quarantined for admin review.`
			});
		}

		return { ok: true, data: { contribution: updated, report } };
	}

	async adminModerate(
		id: string,
		params: {
			actor: string;
			action: AdminModerationAction;
			reason?: string | null;
		}
	): Promise<ServiceResult<ContributionRecord>> {
		const validActions: AdminModerationAction[] = [
			'verify',
			'reject',
			'dispute',
			'restore_pending'
		];
		if (!validActions.includes(params.action)) {
			return {
				ok: false,
				status: 400,
				code: 'invalid_action',
				errors: ['Moderation action must be verify, reject, dispute, or restore_pending.']
			};
		}

		const contribution = await this.store.findById(id);
		if (!contribution) {
			return { ok: false, status: 404, code: 'not_found', errors: ['Contribution not found.'] };
		}

		const reason = normalizePlainText(params.reason);
		let nextStatus: ContributionStatus;
		let verifiedAt: string | null = contribution.verifiedAt;

		switch (params.action) {
			case 'verify':
				nextStatus = 'verified';
				verifiedAt = new Date().toISOString();
				break;
			case 'reject':
				nextStatus = 'rejected';
				verifiedAt = null;
				break;
			case 'dispute':
				nextStatus = 'disputed';
				verifiedAt = null;
				break;
			case 'restore_pending':
				nextStatus = 'pending';
				verifiedAt = null;
				break;
		}

		const updated = await this.store.updateContributionState(id, {
			status: nextStatus,
			verifiedAt,
			moderatorNote: reason ?? contribution.moderatorNote
		});

		if (!updated) {
			return { ok: false, status: 404, code: 'not_found', errors: ['Contribution not found.'] };
		}

		if (params.action === 'verify' || params.action === 'reject') {
			await this.store.resolveReportsForContribution(id);
		}

		await this.store.insertModerationEvent({
			id: generateRecordId('evt'),
			contributionId: id,
			actor: params.actor || 'admin',
			action: `admin_${params.action}`,
			previousStatus: contribution.status,
			newStatus: nextStatus,
			reason
		});

		return { ok: true, data: updated };
	}

	async getAdminOverview(): Promise<{
		stats: LabStats;
		queue: ContributionRecord[];
		reports: AbuseReportRecord[];
		events: ModerationEventRecord[];
	}> {
		const [stats, pending, disputed, reports, events] = await Promise.all([
			this.store.getStats(),
			this.store.listContributions({ status: 'pending', limit: 100 }),
			this.store.listContributions({ status: 'disputed', limit: 100 }),
			this.store.listReports({ onlyOpen: true, limit: 100 }),
			this.store.listModerationEvents(60)
		]);

		// Disputed items appear first so maintainers triage conflicts & abuse reports immediately.
		const queue = [...disputed, ...pending];
		return { stats, queue, reports, events };
	}

	/**
	 * Export ONLY verified CC0-1.0 contributions as clean JSONL for ingestion into Akshar Corpus.
	 * Unverified (pending / rejected / disputed) entries are NEVER exported.
	 */
	async exportVerifiedJsonl(kind?: ContributionKind): Promise<{ count: number; jsonl: string }> {
		const verifiedRows = await this.store.listVerifiedForExport(kind);
		const lines = verifiedRows
			.filter((row) => row.status === 'verified' && row.cc0Consent === true)
			.map((row) =>
				JSON.stringify({
					id: row.id,
					kind: row.kind,
					romanized_input: row.romanizedInput,
					devanagari_text: row.devanagariText,
					alternative_spellings: row.alternativeSpellings,
					meaning_pos: row.meaningPos,
					usage_example: row.usageExample,
					sentence_tag: row.sentenceTag,
					context_note: row.contextNote,
					contributor: row.isAnonymous ? 'anonymous' : row.contributorHandle,
					license: 'CC0-1.0',
					confirm_count: row.confirmCount,
					verified_at: row.verifiedAt
				})
			);

		return {
			count: lines.length,
			jsonl: lines.join('\n') + (lines.length > 0 ? '\n' : '')
		};
	}

	async getStats(): Promise<LabStats> {
		return this.store.getStats();
	}
}

let defaultService: ContributionService | null = null;

export function getContributionService(): ContributionService {
	if (!defaultService) {
		defaultService = new ContributionService(getStore());
	}
	return defaultService;
}
