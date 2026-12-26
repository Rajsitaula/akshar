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

export type ContributionKind = 'transliteration' | 'dictionary' | 'sentence';
export type ContributionStatus = 'pending' | 'verified' | 'rejected' | 'disputed';
export type SentenceTag =
	| 'everyday'
	| 'colloquial'
	| 'formal'
	| 'mixed_nepali_english'
	| 'geography'
	| 'standard'
	| 'mixed-nepali-english'
	| 'regional'
	| 'literary';
export type VoteType = 'verify' | 'reject' | 'correction' | 'unsure';
export type AbuseReason = 'spam' | 'pii' | 'abusive' | 'wrong_language' | 'copyright' | 'other';
export type AdminModerationAction = 'verify' | 'reject' | 'dispute' | 'restore_pending';

export interface ContributionRecord {
	id: string;
	kind: ContributionKind;
	status: ContributionStatus;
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
	confirmCount: number;
	rejectCount: number;
	reportCount: number;
	moderatorNote: string | null;
	createdAt: string;
	updatedAt: string;
	verifiedAt: string | null;
}

export interface ContributionVoteRecord {
	id: string;
	contributionId: string;
	voterFingerprint: string;
	voteType: VoteType;
	suggestedCorrection: string | null;
	comment: string | null;
	createdAt: string;
}

export interface AbuseReportRecord {
	id: string;
	contributionId: string;
	reporterFingerprint: string;
	reason: AbuseReason;
	details: string | null;
	resolved: boolean;
	createdAt: string;
}

export interface ModerationEventRecord {
	id: string;
	contributionId: string;
	actor: string;
	action: string;
	previousStatus: ContributionStatus | null;
	newStatus: ContributionStatus;
	reason: string | null;
	createdAt: string;
}

export interface ContributionCreateInput {
	kind: ContributionKind;
	romanizedInput?: string | null;
	devanagariText: string;
	alternativeSpellings?: string[] | string;
	meaningPos?: string | null;
	usageExample?: string | null;
	sentenceTag?: SentenceTag | null;
	contextNote?: string | null;
	contributorHandle?: string | null;
	isAnonymous?: boolean;
	cc0Consent: boolean;
}

/**
 * A contribution as a caller without an administrator session may see it: never the maintainer's
 * note, never the content hash.
 */
export type PublicContribution = Omit<ContributionRecord, 'moderatorNote' | 'contentHash'>;

export interface ContributionFilter {
	status?: ContributionStatus | 'all';
	/** Restricts the result to these statuses; applied together with `status`. */
	statuses?: readonly ContributionStatus[];
	kind?: ContributionKind | 'all';
	search?: string;
	limit?: number;
	offset?: number;
}

export interface LeaderboardEntry {
	handle: string;
	verifiedCount: number;
	transliterationCount: number;
	dictionaryCount: number;
	sentenceCount: number;
}

export interface LabStats {
	storageMode: 'postgres' | 'memory';
	total: number;
	pending: number;
	verified: number;
	rejected: number;
	disputed: number;
	openAbuseReports: number;
	byKind: Record<ContributionKind, number>;
	leaderboard: LeaderboardEntry[];
}
