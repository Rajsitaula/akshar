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
 * Consensus rules for word-level judgements. They extend the Lab's existing rule (three
 * independent confirmations with no rejection) to answers that are not yes or no.
 * Stated in prose in docs/LAB_MODERATION.md; change both together.
 */

import { choiceSpec, type VocabTask } from '../vocabTaxonomy';
import type { VocabDecision, VocabItem, VocabState, VocabTally, VocabVote } from './vocabTypes';

/** Independent agreeing reviewers needed, the same number the Lab already uses. */
export const VOCAB_AGREEMENT_THRESHOLD = 3;
/** Decisive answers from which disagreement marks an item as disputed. */
export const VOCAB_DISPUTE_MIN_VOTES = 3;
/** Agreement that all arrives inside this window is held for a maintainer (vote-ring signal). */
export const BURST_WINDOW_MS = 10 * 60 * 1000;

/** Answers that must match for two reviewers to count as agreeing. */
function agreementKey(task: VocabTask, vote: Pick<VocabVote, 'choice' | 'value'>): string {
	const kind = choiceSpec(task, vote.choice)?.value;
	const value = kind === 'optional_word' ? '' : (vote.value ?? '');
	return JSON.stringify([vote.choice, value]);
}

export interface VoteGroups {
	/** The largest group of matching decisive answers, or empty. */
	leading: VocabVote[];
	decisive: number;
	dontKnow: number;
}

export function groupVotes(task: VocabTask, votes: VocabVote[]): VoteGroups {
	const groups = new Map<string, VocabVote[]>();
	let dontKnow = 0;
	for (const vote of votes) {
		if (vote.choice === 'dont_know') {
			dontKnow += 1;
			continue;
		}
		const key = agreementKey(task, vote);
		groups.set(key, [...(groups.get(key) ?? []), vote]);
	}
	let leading: VocabVote[] = [];
	for (const group of groups.values()) {
		if (group.length > leading.length) leading = group;
	}
	return { leading, decisive: votes.length - dontKnow, dontKnow };
}

export function tally(task: VocabTask, votes: VocabVote[], decision: VocabDecision | null): VocabTally {
	const groups = groupVotes(task, votes);
	const agreeing = decision
		? votes.filter(
				(v) => v.choice !== 'dont_know' && agreementKey(task, v) === agreementKey(task, decision)
			).length
		: groups.leading.length;
	return {
		decisive: groups.decisive,
		agreeing,
		dissenting: groups.decisive - agreeing,
		dontKnow: groups.dontKnow,
		agreement: groups.decisive > 0 ? agreeing / groups.decisive : null
	};
}

export function decisionOf(task: VocabTask, votes: VocabVote[]): VocabDecision {
	const first = votes[0];
	if (choiceSpec(task, first.choice)?.value !== 'optional_word') {
		return { choice: first.choice, value: first.value };
	}
	const values = new Set(votes.map((v) => v.value).filter(Boolean));
	return { choice: first.choice, value: values.size === 1 ? [...values][0] : null };
}

export interface Transition {
	state: VocabState;
	action: string;
	reason: string;
}

function burst(group: VocabVote[]): boolean {
	const times = group.map((v) => Date.parse(v.createdAt));
	return Math.max(...times) - Math.min(...times) < BURST_WINDOW_MS;
}

/**
 * The state change that the votes of the current round call for, or null for none.
 * `votes` are the votes of `item.round` only.
 */
export function evaluate(item: VocabItem, votes: VocabVote[], now: string): Transition | null {
	if (item.status === 'rejected') return null;
	const groups = groupVotes(item.task, votes);
	const base: VocabState = stateOf(item);

	if (item.status === 'verified' || item.status === 'awaiting_signoff') {
		const current = item.decision;
		if (!current) return null;
		const dissent = tally(item.task, votes, current).dissenting;
		// Flagged offensive after the community validated it: a maintainer must look.
		if (item.status === 'verified' && item.offensive && !item.signoffBy && dissent < 2) {
			return {
				state: { ...base, status: 'awaiting_signoff', basis: null, decidedAt: null },
				action: 'awaiting_signoff',
				reason: 'Flagged offensive after validation; held for a maintainer.'
			};
		}
		// A validated item is reopened as the Lab reopens a verified entry: two dissenting reviewers.
		// An unconfirmed one is disputed by the first.
		const limit = item.status === 'verified' ? 2 : 1;
		if (dissent < limit) return null;
		return {
			state: { ...base, status: 'disputed', decision: null, basis: null, signoffBy: null, signoffAt: null, decidedAt: null },
			action: 'reopened_disputed',
			reason: `${dissent} reviewer(s) disagree with the earlier decision.`
		};
	}

	if (item.status !== 'pending') return null;

	const agreeing = groups.leading.length;
	if (agreeing >= VOCAB_AGREEMENT_THRESHOLD && agreeing === groups.decisive) {
		const decision = decisionOf(item.task, groups.leading);
		const flags = [...item.flags];
		const reasons: string[] = [];
		if (choiceSpec(item.task, decision.choice)?.needsSignoff) {
			reasons.push('the answer would remove or demote a word');
		}
		if (item.offensive) reasons.push('the item is flagged offensive');
		if (burst(groups.leading)) {
			reasons.push('all agreeing answers arrived within a few minutes');
			if (!flags.includes('burst_agreement')) flags.push('burst_agreement');
		}
		if (reasons.length > 0) {
			return {
				state: { ...base, status: 'awaiting_signoff', decision, flags },
				action: 'awaiting_signoff',
				reason: `${agreeing} reviewers agree; held for a maintainer because ${reasons.join(' and ')}.`
			};
		}
		// An unnatural sentence is closed, as a rejected sentence pair is.
		const status = decision.choice === 'unnatural' ? 'rejected' : 'verified';
		return {
			state: { ...base, status, decision, basis: 'community_consensus', decidedAt: now, flags },
			action: status === 'verified' ? 'community_verified' : 'community_rejected',
			reason: `${agreeing} independent reviewers agree, none disagrees.`
		};
	}

	if (groups.decisive >= VOCAB_DISPUTE_MIN_VOTES && agreeing < groups.decisive) {
		return {
			state: { ...base, status: 'disputed' },
			action: 'marked_disputed',
			reason: `Reviewers disagree (${groups.decisive} decisive answers, at most ${agreeing} alike).`
		};
	}

	return null;
}

export function stateOf(item: VocabState): VocabState {
	return {
		status: item.status,
		decision: item.decision ? { ...item.decision } : null,
		basis: item.basis,
		signoffBy: item.signoffBy,
		signoffAt: item.signoffAt,
		decidedAt: item.decidedAt,
		round: item.round,
		offensive: item.offensive,
		hidden: item.hidden,
		flags: [...item.flags]
	};
}
