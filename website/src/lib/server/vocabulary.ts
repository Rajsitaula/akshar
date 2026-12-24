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
 * Word-level review: community suggestions, answers, reports and maintainer actions.
 * Nothing here reaches the dictionary. A maintainer downloads the export and decides by hand.
 */

import crypto from 'node:crypto';
import {
	REGION_IDS,
	choiceSpec,
	type VocabChoice,
	type VocabTask
} from '../vocabTaxonomy';
import type { ServiceError, ServiceResult } from './contributions';
import { generateRecordId } from './db';
import {
	checkJudgedText,
	checkNepaliEntry,
	nearDuplicateKey,
	normalizeNepali
} from './devanagari';
import type { AbuseReason } from './types';
import {
	HANDLE_RE,
	VALID_ABUSE_REASONS,
	detectPii,
	detectSpam,
	normalizePlainText
} from './validation';
import {
	DuplicateItemError,
	DuplicateVoteError,
	getVocabStore,
	type VocabStore
} from './vocabDb';
import { evaluate, stateOf, tally, VOCAB_AGREEMENT_THRESHOLD } from './vocabRules';
import type {
	PublicVocabItem,
	VocabAdminAction,
	VocabDecision,
	VocabEvent,
	VocabFlag,
	VocabItem,
	VocabState,
	VocabStatus,
	VocabTally,
	VocabVote
} from './vocabTypes';

/** Tasks a visitor can open. Plain validity questions come from the maintainers' queue. */
export const SUGGESTABLE_TASKS: ReadonlySet<VocabTask> = new Set<VocabTask>([
	'spelling_report',
	'regional',
	'preferred_spelling',
	'example_sentence',
	'romanization',
	'morph_form'
]);

const OPEN_STATUSES: VocabStatus[] = ['pending', 'disputed'];
const ROMAN_RE = /^(?=.*[A-Za-z])[A-Za-z0-9' -]+$/;
const URL_RE = /https?:\/\/|www\./i;

export interface SuggestionInput {
	task: VocabTask;
	word?: string | null;
	candidates?: string[] | null;
	roman?: string | null;
	stem?: string | null;
	sentence?: string | null;
	region?: string | null;
	variety?: string | null;
	note?: string | null;
	offensive?: boolean;
	contributorHandle?: string | null;
	isAnonymous?: boolean;
	cc0Consent: boolean;
}

export interface VoteInput {
	voterFingerprint: string;
	choice: VocabChoice;
	value?: string | null;
	offensive?: boolean;
	comment?: string | null;
	cc0Consent: boolean;
}

export interface AdminInput {
	actor: string;
	action: VocabAdminAction;
	reason?: string | null;
	choice?: VocabChoice | null;
	value?: string | null;
	eventId?: string | null;
}

export function fail(status: number, code: string, message: string, existingId?: string): ServiceError {
	return { ok: false, status, code, errors: [message], existingId };
}

/** PII and spam screening for text a person typed, with the Lab's existing filters. */
export function screenText(label: string, value: string | null, maxLength: number): ServiceError | null {
	if (!value) return null;
	if (value.length > maxLength) {
		return fail(400, 'too_long', `${label} must be ${maxLength} characters or fewer.`);
	}
	const pii = detectPii(value);
	if (pii.hasPii) {
		return fail(
			422,
			'pii_detected',
			`${label} blocked for privacy protection (${pii.reasons.join(', ')}). Never include personal data.`
		);
	}
	const spam = detectSpam(value) ?? (URL_RE.test(value) ? 'Links are not permitted here.' : null);
	return spam ? fail(400, 'spam_detected', `${label}: ${spam}`) : null;
}

export function sha256(value: string): string {
	return crypto.createHash('sha256').update(value, 'utf8').digest('hex');
}

const unpunctuated = (value: string) => value.replace(/[\s\p{P}\u0964\u0965]/gu, '');

export function contentHashOf(item: {
	task: VocabTask;
	word: string;
	candidates: string[];
	roman: string | null;
	stem: string | null;
	sentence: string | null;
}): string {
	return sha256(
		JSON.stringify([
			item.task,
			item.word,
			[...item.candidates].sort(),
			item.roman?.toLowerCase() ?? '',
			item.stem ?? '',
			item.sentence ? unpunctuated(item.sentence) : ''
		])
	);
}

export function nearKeyOf(item: {
	task: VocabTask;
	word: string;
	roman: string | null;
	stem: string | null;
	sentence: string | null;
}): string {
	const main = item.sentence ? unpunctuated(item.sentence) : item.word;
	return [nearDuplicateKey(main), item.roman?.toLowerCase() ?? '', item.stem ? nearDuplicateKey(item.stem) : ''].join('|');
}

export function toPublicItem(item: VocabItem): PublicVocabItem {
	return {
		id: item.id,
		task: item.task,
		unit: item.unit,
		status: item.status,
		word: item.word,
		// Sorted, so that the order does not tell which form somebody else preferred.
		candidates: [...item.candidates].sort(),
		roman: item.roman,
		stem: item.stem,
		sentence: item.sentence,
		region: item.region,
		variety: item.variety,
		note: item.note,
		offensive: item.offensive,
		decision: item.status === 'verified' ? item.decision : null
	};
}

export function newEvent(
	item: VocabItem,
	before: VocabState | null,
	actor: string,
	action: string,
	at: string,
	reason: string | null = null,
	detail: Record<string, unknown> = {}
): VocabEvent {
	return {
		id: generateRecordId('vev'),
		itemId: item.id,
		actor,
		action,
		before,
		after: stateOf(item),
		detail,
		reason,
		createdAt: at
	};
}

export type CleanValue = { ok: true; value: string | null } | ServiceError;

/** Checks an answer against its task and puts any corrected form in canonical shape. */
export function cleanAnswerValue(item: VocabItem, choice: VocabChoice, raw: unknown): CleanValue {
	const spec = choiceSpec(item.task, choice);
	if (!spec) return fail(400, 'invalid_choice', 'That answer does not belong to this question.');
	const given = typeof raw === 'string' ? raw.trim() : '';

	switch (spec.value) {
		case 'none':
			return { ok: true, value: null };
		case 'region':
			return REGION_IDS.has(given)
				? { ok: true, value: given }
				: fail(400, 'invalid_region', 'Choose a region from the list.');
		case 'variant':
			return item.candidates.includes(given)
				? { ok: true, value: given }
				: fail(400, 'invalid_variant', 'Choose one of the offered spellings.');
		case 'word':
		case 'optional_word': {
			if (!given) {
				return spec.value === 'optional_word'
					? { ok: true, value: null }
					: fail(400, 'missing_correction', 'Please type the correct form.');
			}
			const value = normalizeNepali(given);
			const problem = checkNepaliEntry(value);
			if (problem) {
				return fail(400, 'invalid_word', `The correct form is not well-formed Nepali (${problem.replaceAll('_', ' ')}).`);
			}
			if (value === item.word) {
				return fail(400, 'same_word', 'The correct form is the same as the word shown.');
			}
			return screenText('Correct form', value, 80) ?? { ok: true, value };
		}
	}
}

export class VocabularyService {
	private readonly locks = new Map<string, Promise<unknown>>();
	private readonly now: () => Date;

	constructor(
		private readonly store: VocabStore,
		options: { now?: () => Date } = {}
	) {
		this.now = options.now ?? (() => new Date());
	}

	private stamp(): string {
		return this.now().toISOString();
	}

	/** One change to an item at a time, so two answers cannot both be weighed against old state. */
	private async locked<T>(id: string, work: () => Promise<T>): Promise<T> {
		const run = (this.locks.get(id) ?? Promise.resolve()).then(work, work);
		this.locks.set(id, run);
		try {
			return await run;
		} finally {
			if (this.locks.get(id) === run) this.locks.delete(id);
		}
	}

	async suggest(input: SuggestionInput, actor: string): Promise<ServiceResult<{ item: PublicVocabItem; similar: string[] }>> {
		if (!input || !SUGGESTABLE_TASKS.has(input.task)) {
			return fail(400, 'invalid_task', 'Unknown kind of suggestion.');
		}
		if (input.cc0Consent !== true) {
			return fail(400, 'consent_required', 'Explicit CC0-1.0 public domain dedication consent is required.');
		}
		const built = this.buildSuggestion(input);
		if (!built.ok) return built;
		const item = built.data;

		const duplicate = await this.store.findByContentHash(item.contentHash);
		if (duplicate) {
			return fail(409, 'duplicate_contribution', 'This is already in the review queue. You can answer it there.', duplicate.id);
		}
		const similar = (await this.store.findByNearKey(item.task, item.nearKey)).map((i) => i.id);
		if (similar.length > 0) item.flags.push('near_duplicate');

		try {
			await this.store.insertItem(
				item,
				newEvent(item, null, actor, 'submitted', item.createdAt, null, { similar })
			);
		} catch (error) {
			if (!(error instanceof DuplicateItemError)) throw error;
			return fail(409, 'duplicate_contribution', 'This is already in the review queue.');
		}
		return { ok: true, data: { item: toPublicItem(item), similar } };
	}

	private buildSuggestion(input: SuggestionInput): ServiceResult<VocabItem> {
		const task = input.task;
		const strict = (label: string, raw: unknown): ServiceResult<string> => {
			const value = normalizeNepali(typeof raw === 'string' ? raw : '');
			if (!value) return fail(400, 'validation_failed', `${label} is required.`);
			const problem = checkNepaliEntry(value);
			if (problem) {
				return fail(400, 'invalid_word', `${label} is not well-formed Nepali (${problem.replaceAll('_', ' ')}).`);
			}
			return screenText(label, value, 80) ?? { ok: true, data: value };
		};

		let word = '';
		let candidates: string[] = [];
		let roman: string | null = null;
		let stem: string | null = null;
		let sentence: string | null = null;
		let region: string | null = null;
		let variety: string | null = null;
		const flags: VocabFlag[] = [];

		if (task === 'preferred_spelling') {
			for (const raw of Array.isArray(input.candidates) ? input.candidates : []) {
				if (typeof raw !== 'string' || !raw.trim()) continue;
				const checked = strict('Spelling', raw);
				if (!checked.ok) return checked;
				if (!candidates.includes(checked.data)) candidates.push(checked.data);
			}
			if (candidates.length < 2 || candidates.length > 4) {
				return fail(400, 'validation_failed', 'Give two to four different spellings.');
			}
			candidates.sort();
			word = candidates[0];
		} else if (task === 'spelling_report') {
			// The reported form may well be badly formed; that can be the point of the report.
			word = String(input.word ?? '').normalize('NFC').replace(/\s+/g, ' ').trim();
			if (checkJudgedText(word)) {
				return fail(400, 'invalid_word', 'The wrong spelling must be a Devanagari word or short phrase.');
			}
			const screened = screenText('Wrong spelling', word, 80);
			if (screened) return screened;
			const correct = strict('Correct spelling', input.candidates?.[0]);
			if (!correct.ok) return correct;
			if (correct.data === word) {
				return fail(400, 'same_word', 'The correct spelling is the same as the wrong one.');
			}
			candidates = [correct.data];
		} else {
			const checked = strict(task === 'morph_form' ? 'Word form' : 'Word', input.word);
			if (!checked.ok) return checked;
			word = checked.data;
		}

		if (task === 'regional') {
			region = String(input.region ?? '');
			if (!REGION_IDS.has(region)) return fail(400, 'invalid_region', 'Choose a region from the list.');
			variety = normalizePlainText(input.variety);
			if (region === 'other' && !variety) {
				return fail(400, 'validation_failed', 'Say where the word is used.');
			}
			const screened = screenText('Place or variety', variety, 80);
			if (screened) return screened;
		}
		if (task === 'romanization') {
			roman = normalizePlainText(input.roman);
			if (!roman || roman.length > 80 || !ROMAN_RE.test(roman)) {
				return fail(400, 'validation_failed', 'Type the Latin-letter input (letters, digits, spaces and apostrophes, up to 80).');
			}
			const screened = screenText('Romanized input', roman, 80);
			if (screened) return screened;
		}
		if (task === 'morph_form') {
			const checked = strict('Stem', input.stem);
			if (!checked.ok) return checked;
			stem = checked.data;
		}
		if (task === 'example_sentence') {
			sentence = normalizePlainText(input.sentence);
			if (!sentence || !/[\u0900-\u097F]/.test(sentence) || sentence.split(' ').length < 3) {
				return fail(400, 'validation_failed', 'Write a Devanagari sentence of at least three words.');
			}
			const screened = screenText('Example sentence', sentence, 320);
			if (screened) return screened;
			if (!sentence.includes(word)) flags.push('word_not_in_sentence');
		}

		const note = normalizePlainText(input.note);
		const handle = input.isAnonymous === true ? null : normalizePlainText(input.contributorHandle);
		const screened = screenText('Note', note, 300) ?? screenText('Contributor handle', handle, 39);
		if (screened) return screened;
		if (handle && !HANDLE_RE.test(handle)) {
			return fail(400, 'validation_failed', 'Contributor handle must be 2-39 letters, numbers, dots, underscores, or hyphens.');
		}

		const offensive = input.offensive === true;
		const at = this.stamp();
		const shape = { task, word, candidates, roman, stem, sentence };
		return {
			ok: true,
			data: {
				...shape,
				id: generateRecordId('voc'),
				unit: word.includes(' ') ? 'phrase' : 'word',
				region,
				variety,
				note,
				origin: 'community',
				importData: null,
				contributorHandle: handle,
				isAnonymous: handle === null,
				cc0Consent: true,
				contentHash: contentHashOf(shape),
				nearKey: nearKeyOf(shape),
				reportCount: 0,
				status: 'pending',
				decision: null,
				basis: null,
				signoffBy: null,
				signoffAt: null,
				decidedAt: null,
				round: 1,
				offensive,
				// A sentence its own author calls offensive is kept for maintainers and not published.
				hidden: offensive && sentence !== null,
				flags,
				createdAt: at,
				updatedAt: at
			}
		};
	}

	async vote(itemId: string, input: VoteInput): Promise<ServiceResult<{ item: PublicVocabItem }>> {
		if (input.cc0Consent !== true) {
			return fail(400, 'consent_required', 'Explicit CC0-1.0 public domain dedication consent is required.');
		}
		const comment = normalizePlainText(input.comment);
		const screened = screenText('Comment', comment, 300);
		if (screened) return screened;

		return this.locked(itemId, async () => {
			const item = await this.store.findItem(itemId);
			if (!item || item.hidden) return fail(404, 'not_found', 'This item is not open for review.');
			if (item.status === 'rejected') return fail(409, 'closed', 'This item is closed.');
			const clean = cleanAnswerValue(item, input.choice, input.value);
			if (!clean.ok) return clean;

			const at = this.stamp();
			const vote: VocabVote = {
				id: generateRecordId('vvt'),
				itemId,
				round: item.round,
				voterFingerprint: input.voterFingerprint,
				choice: input.choice,
				value: clean.value,
				offensive: input.offensive === true,
				comment,
				createdAt: at
			};
			const earlier = (await this.store.listVotes(itemId)).filter((v) => v.round === item.round);
			if (earlier.some((v) => v.voterFingerprint === vote.voterFingerprint)) {
				return fail(409, 'already_voted', 'You have already answered this item.');
			}

			const before = stateOf(item);
			if (vote.offensive) {
				item.offensive = true;
				if (item.sentence) item.hidden = true;
			}
			item.updatedAt = at;
			const events = [
				newEvent(item, before, vote.voterFingerprint, 'voted', at, comment, {
					choice: vote.choice,
					value: vote.value,
					round: vote.round
				})
			];
			const transition = evaluate(item, [...earlier, vote], at);
			if (transition) {
				const previous = stateOf(item);
				Object.assign(item, transition.state);
				events.push(newEvent(item, previous, 'community-consensus', transition.action, at, transition.reason));
			}

			try {
				await this.store.commit({ item, vote, events });
			} catch (error) {
				if (!(error instanceof DuplicateVoteError)) throw error;
				return fail(409, 'already_voted', 'You have already answered this item.');
			}
			return { ok: true, data: { item: toPublicItem(item) } };
		});
	}

	async report(
		itemId: string,
		input: { reporterFingerprint: string; reason: AbuseReason; details?: string | null }
	): Promise<ServiceResult<{ hidden: boolean }>> {
		if (!VALID_ABUSE_REASONS.has(input.reason)) {
			return fail(400, 'invalid_reason', 'Report reason must be spam, pii, abusive, wrong_language, copyright, or other.');
		}
		const details = normalizePlainText(input.details);
		if (details && details.length > 400) {
			return fail(400, 'too_long', 'Report details must be 400 characters or fewer.');
		}
		return this.locked(itemId, async () => {
			const item = await this.store.findItem(itemId);
			if (!item) return fail(404, 'not_found', 'Item not found.');
			const history = await this.store.listEvents(itemId);
			if (history.some((e) => e.action === 'reported' && e.actor === input.reporterFingerprint)) {
				return fail(409, 'already_reported', 'You have already reported this item.');
			}

			const at = this.stamp();
			const before = stateOf(item);
			item.reportCount += 1;
			item.updatedAt = at;
			// Personal data and abuse come down at once; other reports need a second person.
			if (input.reason === 'pii' || input.reason === 'abusive' || item.reportCount >= 2) {
				item.hidden = true;
				if (item.status !== 'rejected') {
					Object.assign(item, { status: 'disputed', decision: null, basis: null, signoffBy: null, signoffAt: null, decidedAt: null });
				}
			}
			await this.store.commit({
				item,
				events: [
					newEvent(item, before, input.reporterFingerprint, 'reported', at, details, {
						reason: input.reason
					})
				]
			});
			return { ok: true, data: { hidden: item.hidden } };
		});
	}

	/** Items to show a visitor. Open items they have not answered, or validated decisions. */
	async listForReview(options: {
		voterFingerprint: string;
		task?: VocabTask;
		view?: 'open' | 'validated';
		includeOffensive?: boolean;
		limit?: number;
	}): Promise<{ items: PublicVocabItem[]; total: number }> {
		const validated = options.view === 'validated';
		const items = (
			await this.store.listItems({
				task: options.task,
				statuses: validated ? ['verified'] : OPEN_STATUSES
			})
		).filter((i) => !i.hidden && (options.includeOffensive || !i.offensive));

		let listed = items;
		const answers = new Map<string, number>();
		if (!validated) {
			const own = new Set(
				(await this.store.listVotesByVoter(options.voterFingerprint)).map((v) => `${v.itemId}:${v.round}`)
			);
			listed = items.filter((i) => !own.has(`${i.id}:${i.round}`));
			for (const vote of await this.store.listVotes()) {
				answers.set(vote.itemId, (answers.get(vote.itemId) ?? 0) + 1);
			}
		}
		// Items with the fewest answers first, so that effort spreads over the queue.
		listed.sort(
			(a, b) =>
				(answers.get(a.id) ?? 0) - (answers.get(b.id) ?? 0) ||
				a.createdAt.localeCompare(b.createdAt) ||
				a.id.localeCompare(b.id)
		);
		const limit = Math.min(100, Math.max(1, options.limit ?? 20));
		return { items: listed.slice(0, limit).map(toPublicItem), total: listed.length };
	}

	async adminOverview(filter: { statuses?: VocabStatus[]; limit?: number } = {}): Promise<{
		counts: Record<VocabStatus, number>;
		queue: Array<{ item: VocabItem; tally: VocabTally; votes: VocabVote[] }>;
	}> {
		const [items, votes] = await Promise.all([this.store.listItems(), this.store.listVotes()]);
		const counts: Record<VocabStatus, number> = {
			pending: 0,
			awaiting_signoff: 0,
			disputed: 0,
			verified: 0,
			rejected: 0
		};
		for (const item of items) counts[item.status] += 1;

		const byItem = new Map<string, VocabVote[]>();
		for (const vote of votes) byItem.set(vote.itemId, [...(byItem.get(vote.itemId) ?? []), vote]);

		const rank: Record<VocabStatus, number> = {
			awaiting_signoff: 0,
			disputed: 1,
			pending: 2,
			verified: 3,
			rejected: 4
		};
		const wanted = filter.statuses ?? ['awaiting_signoff', 'disputed', 'pending'];
		const queue = items
			.filter((i) => wanted.includes(i.status))
			.sort(
				(a, b) =>
					rank[a.status] - rank[b.status] ||
					b.reportCount - a.reportCount ||
					(byItem.get(b.id)?.length ?? 0) - (byItem.get(a.id)?.length ?? 0) ||
					a.createdAt.localeCompare(b.createdAt)
			)
			.slice(0, Math.min(500, Math.max(1, filter.limit ?? 100)))
			.map((item) => {
				const current = (byItem.get(item.id) ?? []).filter((v) => v.round === item.round);
				return { item, tally: tally(item.task, current, item.decision), votes: current };
			});
		return { counts, queue };
	}

	async adminDetail(id: string): Promise<{ item: VocabItem; votes: VocabVote[]; events: VocabEvent[] } | null> {
		const item = await this.store.findItem(id);
		if (!item) return null;
		const [votes, events] = await Promise.all([this.store.listVotes(id), this.store.listEvents(id)]);
		return { item, votes, events };
	}

	async adminAct(id: string, input: AdminInput): Promise<ServiceResult<VocabItem>> {
		const reason = normalizePlainText(input.reason);
		const actor = normalizePlainText(input.actor) ?? 'maintainer';

		return this.locked(id, async () => {
			const item = await this.store.findItem(id);
			if (!item) return fail(404, 'not_found', 'Item not found.');
			const at = this.stamp();
			const before = stateOf(item);
			const undecided = { decision: null, basis: null, signoffBy: null, signoffAt: null, decidedAt: null };
			const detail: Record<string, unknown> = {};

			const validate = (decision: VocabDecision, basis: VocabItem['basis']) =>
				Object.assign(item, {
					status: decision.choice === 'unnatural' ? 'rejected' : 'verified',
					decision,
					basis,
					signoffBy: actor,
					signoffAt: at,
					decidedAt: at
				});

			switch (input.action) {
				case 'sign_off':
					if (item.status !== 'awaiting_signoff' || !item.decision) {
						return fail(409, 'nothing_to_sign', 'This item is not awaiting a sign-off.');
					}
					validate(item.decision, 'maintainer_signed_off');
					break;
				case 'decide': {
					if (!input.choice || input.choice === 'dont_know') {
						return fail(400, 'invalid_choice', 'Choose the decision to record.');
					}
					const clean = cleanAnswerValue(item, input.choice, input.value);
					if (!clean.ok) return clean;
					const decision = { choice: input.choice, value: clean.value };
					const votes = (await this.store.listVotes(id)).filter((v) => v.round === item.round);
					const backed = tally(item.task, votes, decision).agreeing >= VOCAB_AGREEMENT_THRESHOLD;
					validate(decision, backed ? 'maintainer_signed_off' : 'maintainer_decision');
					break;
				}
				case 'reject':
					Object.assign(item, undecided, { status: 'rejected' });
					break;
				case 'dispute':
					Object.assign(item, undecided, { status: 'disputed' });
					break;
				case 'reopen':
					Object.assign(item, undecided, {
						status: 'pending',
						round: item.round + 1,
						flags: item.flags.filter((f) => f !== 'burst_agreement')
					});
					break;
				case 'revert': {
					const target = (await this.store.listEvents(id)).find((e) => e.id === input.eventId);
					if (!target?.before) {
						return fail(400, 'invalid_event', 'Choose a change in this item’s history to undo.');
					}
					if (!reason) return fail(400, 'reason_required', 'Say why the change is reverted.');
					Object.assign(item, structuredClone(target.before));
					detail.revertedEventId = target.id;
					break;
				}
				case 'hide':
					item.hidden = true;
					break;
				case 'unhide':
					item.hidden = false;
					break;
				case 'clear_offensive':
					item.offensive = false;
					break;
				default:
					return fail(400, 'invalid_action', 'Unknown moderation action.');
			}

			item.updatedAt = at;
			await this.store.commit({
				item,
				events: [newEvent(item, before, actor, `admin_${input.action}`, at, reason, detail)]
			});
			return { ok: true, data: item };
		});
	}
}

let defaultService: VocabularyService | null = null;

export function getVocabularyService(): VocabularyService {
	defaultService ??= new VocabularyService(getVocabStore());
	return defaultService;
}
