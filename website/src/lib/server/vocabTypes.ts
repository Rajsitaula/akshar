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

import type { VocabChoice, VocabTask } from '../vocabTaxonomy';

/** `verified` is a validated decision. Only those leave the Lab through the export. */
export type VocabStatus = 'pending' | 'awaiting_signoff' | 'disputed' | 'verified' | 'rejected';
export type VocabUnit = 'word' | 'phrase' | 'pair';
export type VocabOrigin = 'community' | 'maintainer_import';
export type DecisionBasis = 'community_consensus' | 'maintainer_signed_off' | 'maintainer_decision';
export type VocabFlag = 'burst_agreement' | 'near_duplicate' | 'malformed' | 'word_not_in_sentence';

/** Maintainer-only context of an imported queue row. Never sent to voters. */
export interface VocabImportData {
	id: string;
	kind: string;
	source: string;
	question: string;
	readerLabels: string;
	proposedForms: string;
	notes: string;
}

export interface VocabDecision {
	choice: VocabChoice;
	value: string | null;
}

/** The part of an item that changes; every change is recorded with its value before and after. */
export interface VocabState {
	status: VocabStatus;
	decision: VocabDecision | null;
	basis: DecisionBasis | null;
	signoffBy: string | null;
	signoffAt: string | null;
	decidedAt: string | null;
	round: number;
	offensive: boolean;
	hidden: boolean;
	flags: VocabFlag[];
}

export interface VocabItem extends VocabState {
	id: string;
	task: VocabTask;
	unit: VocabUnit;
	word: string;
	candidates: string[];
	roman: string | null;
	stem: string | null;
	sentence: string | null;
	region: string | null;
	variety: string | null;
	note: string | null;
	origin: VocabOrigin;
	importData: VocabImportData | null;
	contributorHandle: string | null;
	isAnonymous: boolean;
	cc0Consent: boolean;
	contentHash: string;
	nearKey: string;
	reportCount: number;
	createdAt: string;
	updatedAt: string;
}

export interface VocabVote {
	id: string;
	itemId: string;
	round: number;
	voterFingerprint: string;
	choice: VocabChoice;
	value: string | null;
	offensive: boolean;
	comment: string | null;
	createdAt: string;
}

/** Append-only revision history of an item. */
export interface VocabEvent {
	id: string;
	itemId: string;
	/** Voter or reporter fingerprint, maintainer label, or a system rule name. */
	actor: string;
	action: string;
	before: VocabState | null;
	after: VocabState;
	detail: Record<string, unknown>;
	reason: string | null;
	createdAt: string;
}

export interface VocabTally {
	decisive: number;
	agreeing: number;
	dissenting: number;
	dontKnow: number;
	/** agreeing / decisive, or null when nobody gave a decisive answer. */
	agreement: number | null;
}

/** What a voter may see: no origin, no model labels, no tallies, no voter data. */
export interface PublicVocabItem {
	id: string;
	task: VocabTask;
	unit: VocabUnit;
	status: VocabStatus;
	word: string;
	candidates: string[];
	roman: string | null;
	stem: string | null;
	sentence: string | null;
	region: string | null;
	variety: string | null;
	note: string | null;
	offensive: boolean;
	decision: VocabDecision | null;
}

export type VocabAdminAction =
	| 'sign_off'
	| 'decide'
	| 'reject'
	| 'dispute'
	| 'reopen'
	| 'revert'
	| 'hide'
	| 'unhide'
	| 'clear_offensive';
