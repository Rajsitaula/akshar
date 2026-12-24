import { beforeEach, describe, expect, it } from 'vitest';
import type { VocabChoice } from '../vocabTaxonomy';
import { ContributionService } from './contributions';
import { createInMemoryStore } from './db';
import { InMemoryVocabStore } from './vocabDb';
import { BURST_WINDOW_MS } from './vocabRules';
import { VocabularyService, type SuggestionInput } from './vocabulary';

/** A clock that moves on by `step` every time it is read. */
function clock(step: number) {
	let time = Date.parse('2026-01-01T00:00:00Z');
	return () => new Date((time += step));
}

/** Answers spread far enough apart not to look like a vote ring. */
const SPREAD = BURST_WINDOW_MS;

let store: InMemoryVocabStore;
let service: VocabularyService;

beforeEach(() => {
	store = new InMemoryVocabStore();
	service = new VocabularyService(store, { now: clock(SPREAD) });
});

async function suggest(input: Partial<SuggestionInput> & Pick<SuggestionInput, 'task'>, on = service) {
	const result = await on.suggest({ cc0Consent: true, ...input }, 'author');
	if (!result.ok) throw new Error(result.errors.join(' '));
	return result.data.item.id;
}

const romanization = (roman = 'kitab', word = 'किताब') => suggest({ task: 'romanization', roman, word });

async function answer(
	id: string,
	voter: string,
	choice: VocabChoice,
	extra: { value?: string; offensive?: boolean } = {},
	on = service
) {
	return on.vote(id, { voterFingerprint: voter, choice, cc0Consent: true, ...extra });
}

async function answers(id: string, choice: VocabChoice, value?: string, voters = ['a', 'b', 'c']) {
	for (const voter of voters) {
		const result = await answer(id, voter, choice, { value });
		expect(result.ok).toBe(true);
	}
}

const item = async (id: string) => (await store.findItem(id))!;

describe('community suggestions', () => {
	it('accepts each kind of suggestion and keeps the eyelash ra', async () => {
		await suggest({ task: 'spelling_report', word: 'गर्यो', candidates: ['गर्\u200Dयो'] });
		await suggest({ task: 'regional', word: 'भान्टा', region: 'koshi', variety: 'धरान' });
		await suggest({ task: 'preferred_spelling', candidates: ['सङ्ग्रह', 'संग्रह'] });
		await suggest({ task: 'example_sentence', word: 'किताब', sentence: 'मेरो किताब टेबलमा छ।' });
		await suggest({ task: 'romanization', roman: 'ramro', word: 'राम्रो' });
		await suggest({ task: 'morph_form', stem: 'जानु', word: 'जान्छु' });

		const items = await store.listItems();
		expect(items).toHaveLength(6);
		expect(items.every((i) => i.status === 'pending' && i.origin === 'community')).toBe(true);
		expect(items.find((i) => i.task === 'spelling_report')!.candidates).toEqual(['गर्\u200Dयो']);
	});

	it('refuses missing consent, other scripts, broken Devanagari and personal data', async () => {
		const refused = async (input: Partial<SuggestionInput>) => {
			const result = await service.suggest(
				{ task: 'romanization', roman: 'ghar', word: 'घर', cc0Consent: true, ...input } as SuggestionInput,
				'author'
			);
			expect(result.ok).toBe(false);
			return result.ok ? '' : result.code;
		};
		expect(await refused({ cc0Consent: false })).toBe('consent_required');
		expect(await refused({ task: 'validity' })).toBe('invalid_task');
		expect(await refused({ word: 'ghar' })).toBe('invalid_word');
		expect(await refused({ word: 'ाघर' })).toBe('invalid_word');
		expect(await refused({ word: 'घ'.repeat(41) })).toBe('invalid_word');
		expect(await refused({ note: 'call 9812345678' })).toBe('pii_detected');
		expect(await refused({ note: 'फोन ९८१२३४५६७८' })).toBe('pii_detected');
		expect(await refused({ note: 'see https://example.org now' })).toBe('spam_detected');
		expect(await refused({ task: 'regional', region: 'atlantis' })).toBe('invalid_region');
		expect(await refused({ task: 'preferred_spelling', candidates: ['घर'] })).toBe('validation_failed');
		expect(await refused({ task: 'example_sentence', sentence: 'घर' })).toBe('validation_failed');
		expect(await store.listItems()).toHaveLength(0);
	});

	it('refuses an exact duplicate and flags a near duplicate without blocking it', async () => {
		const first = await suggest({ task: 'romanization', roman: 'nadi', word: 'नदी' });
		const again = await service.suggest(
			{ task: 'romanization', roman: 'NADI', word: 'नदी', cc0Consent: true },
			'other'
		);
		expect(again).toMatchObject({ ok: false, status: 409, existingId: first });

		const near = await suggest({ task: 'romanization', roman: 'nadi', word: 'नदि' });
		expect((await item(near)).flags).toContain('near_duplicate');
	});
});

describe('consensus', () => {
	it('validates an affirming answer after three independent reviewers', async () => {
		const id = await romanization();
		await answers(id, 'right', undefined, ['a', 'b']);
		expect((await item(id)).status).toBe('pending');
		await answers(id, 'right', undefined, ['c']);
		expect(await item(id)).toMatchObject({
			status: 'verified',
			basis: 'community_consensus',
			decision: { choice: 'right', value: null },
			signoffBy: null
		});
	});

	it('records "I do not know" without counting it either way', async () => {
		const id = await romanization();
		await answers(id, 'dont_know', undefined, ['a', 'b', 'c', 'd']);
		expect((await item(id)).status).toBe('pending');
		await answers(id, 'right', undefined, ['e', 'f', 'g']);
		expect((await item(id)).status).toBe('verified');
		expect(await store.listVotes(id)).toHaveLength(7);
	});

	it('takes one answer per reviewer', async () => {
		const id = await romanization();
		await answers(id, 'right', undefined, ['a']);
		expect(await answer(id, 'a', 'right')).toMatchObject({ ok: false, code: 'already_voted' });
		expect(await store.listVotes(id)).toHaveLength(1);
	});

	it('holds anything that removes or demotes a word for a maintainer', async () => {
		const id = await romanization('pani', 'पनी');
		await answers(id, 'wrong', 'पानी');
		expect(await item(id)).toMatchObject({
			status: 'awaiting_signoff',
			decision: { choice: 'wrong', value: 'पानी' },
			basis: null
		});

		const signed = await service.adminAct(id, { actor: 'maintainer-1', action: 'sign_off' });
		expect(signed.ok).toBe(true);
		expect(await item(id)).toMatchObject({
			status: 'verified',
			basis: 'maintainer_signed_off',
			signoffBy: 'maintainer-1'
		});
	});

	it('does not count two different corrections as agreement', async () => {
		const id = await romanization('pani', 'पनी');
		await answer(id, 'a', 'wrong', { value: 'पानी' });
		await answer(id, 'b', 'wrong', { value: 'पानी' });
		await answer(id, 'c', 'wrong', { value: 'पाणि' });
		expect((await item(id)).status).toBe('disputed');
	});

	it('keeps a disagreement open for more answers and leaves the decision to a maintainer', async () => {
		const id = await romanization();
		await answers(id, 'right', undefined, ['a', 'b']);
		await answer(id, 'c', 'wrong', { value: 'कितब' });
		expect((await item(id)).status).toBe('disputed');
		await answers(id, 'right', undefined, ['d', 'e', 'f', 'g']);
		expect((await item(id)).status).toBe('disputed');

		await service.adminAct(id, { actor: 'm', action: 'decide', choice: 'right' });
		expect(await item(id)).toMatchObject({ status: 'verified', basis: 'maintainer_signed_off' });
	});

	it('records a maintainer decision without community backing as exactly that', async () => {
		const id = await romanization();
		await service.adminAct(id, { actor: 'm', action: 'decide', choice: 'right' });
		expect(await item(id)).toMatchObject({ status: 'verified', basis: 'maintainer_decision' });
	});

	it('holds agreement that arrives within minutes as a possible vote ring', async () => {
		const fast = new VocabularyService(store, { now: clock(1000) });
		const id = await suggest({ task: 'romanization', roman: 'ghar', word: 'घर' }, fast);
		for (const voter of ['a', 'b', 'c']) await answer(id, voter, 'right', {}, fast);
		expect(await item(id)).toMatchObject({ status: 'awaiting_signoff', flags: ['burst_agreement'] });
	});

	it('closes a sentence the reviewers find unnatural', async () => {
		const id = await suggest({ task: 'example_sentence', word: 'घर', sentence: 'घर खाना घर जान्छ' });
		await answers(id, 'unnatural');
		expect((await item(id)).status).toBe('rejected');
		expect(await answer(id, 'd', 'natural')).toMatchObject({ ok: false, code: 'closed' });
	});

	it('reopens a validated item when two reviewers disagree', async () => {
		const id = await romanization();
		await answers(id, 'right');
		await answer(id, 'd', 'wrong', { value: 'कितब' });
		expect((await item(id)).status).toBe('verified');
		await answer(id, 'e', 'wrong', { value: 'कितब' });
		expect(await item(id)).toMatchObject({ status: 'disputed', decision: null, basis: null });
	});

	it('takes only the answers and values that belong to the question', async () => {
		const id = await suggest({ task: 'preferred_spelling', candidates: ['सङ्ग्रह', 'संग्रह'] });
		expect(await answer(id, 'a', 'right')).toMatchObject({ code: 'invalid_choice' });
		expect(await answer(id, 'a', 'prefer', { value: 'घर' })).toMatchObject({ code: 'invalid_variant' });
		expect(
			await service.vote(id, { voterFingerprint: 'a', choice: 'no_preference', cc0Consent: false })
		).toMatchObject({ code: 'consent_required' });
		expect(await store.listVotes(id)).toHaveLength(0);
	});
});

describe('offensive and abusive content', () => {
	it('keeps an offensive word, flagged, out of the default list and unvalidated', async () => {
		const id = await romanization();
		await answer(id, 'a', 'right', { offensive: true });
		await answers(id, 'right', undefined, ['b', 'c']);
		expect(await item(id)).toMatchObject({ offensive: true, status: 'awaiting_signoff', hidden: false });

		const open = await suggest({ task: 'romanization', roman: 'x', word: 'घर', offensive: true });
		const usual = await service.listForReview({ voterFingerprint: 'z' });
		expect(usual.items.map((i) => i.id)).not.toContain(open);
		const asked = await service.listForReview({ voterFingerprint: 'z', includeOffensive: true });
		expect(asked.items.map((i) => i.id)).toContain(open);
	});

	it('does not publish a sentence marked offensive', async () => {
		const id = await suggest({
			task: 'example_sentence',
			word: 'घर',
			sentence: 'मेरो घर टाढा छ',
			offensive: true
		});
		const listed = await service.listForReview({ voterFingerprint: 'z', includeOffensive: true });
		expect(listed.items.map((i) => i.id)).not.toContain(id);
		expect(await answer(id, 'a', 'natural')).toMatchObject({ status: 404 });
	});

	it('takes abuse down at the first report and anything else at the second', async () => {
		const abusive = await romanization();
		await service.report(abusive, { reporterFingerprint: 'r1', reason: 'abusive' });
		expect(await item(abusive)).toMatchObject({ hidden: true, status: 'disputed' });

		const spam = await romanization('ghar', 'घर');
		await service.report(spam, { reporterFingerprint: 'r1', reason: 'spam' });
		expect((await item(spam)).hidden).toBe(false);
		expect(await service.report(spam, { reporterFingerprint: 'r1', reason: 'spam' })).toMatchObject({
			code: 'already_reported'
		});
		await service.report(spam, { reporterFingerprint: 'r2', reason: 'other' });
		expect((await item(spam)).hidden).toBe(true);
	});
});

describe('revision history', () => {
	it('records every answer and state change with who, what, when and why', async () => {
		const id = await romanization();
		await answers(id, 'right');
		await service.adminAct(id, { actor: 'm', action: 'reject', reason: 'duplicate of another' });
		const { events } = (await service.adminDetail(id))!;
		expect(events.map((e) => [e.action, e.actor])).toEqual([
			['submitted', 'author'],
			['voted', 'a'],
			['voted', 'b'],
			['voted', 'c'],
			['community_verified', 'community-consensus'],
			['admin_reject', 'm']
		]);
		expect(events.at(-1)).toMatchObject({
			reason: 'duplicate of another',
			before: { status: 'verified' },
			after: { status: 'rejected' }
		});
		expect(events.every((e) => !Number.isNaN(Date.parse(e.createdAt)))).toBe(true);
	});

	it('lets a maintainer revert a change, with a reason, and keeps both in the history', async () => {
		const id = await romanization();
		await answers(id, 'right');
		await service.adminAct(id, { actor: 'm', action: 'reject' });
		const rejection = (await service.adminDetail(id))!.events.at(-1)!;

		expect(await service.adminAct(id, { actor: 'm', action: 'revert', eventId: rejection.id })).toMatchObject({
			code: 'reason_required'
		});
		await service.adminAct(id, { actor: 'm', action: 'revert', eventId: rejection.id, reason: 'mistake' });
		expect(await item(id)).toMatchObject({ status: 'verified', basis: 'community_consensus' });
		const { events } = (await service.adminDetail(id))!;
		expect(events.at(-1)).toMatchObject({ action: 'admin_revert', detail: { revertedEventId: rejection.id } });
		expect(events.map((e) => e.id)).toContain(rejection.id);
	});

	it('reopens in a new round, keeping the earlier answers', async () => {
		const id = await romanization();
		await answers(id, 'right');
		await service.adminAct(id, { actor: 'm', action: 'reopen' });
		expect(await item(id)).toMatchObject({ status: 'pending', round: 2, decision: null });
		await answers(id, 'right', undefined, ['a']);
		expect((await item(id)).status).toBe('pending');
		expect((await store.listVotes(id)).map((v) => v.round)).toEqual([1, 1, 1, 2]);
	});
});

describe('what a voter is shown', () => {
	it('omits items already answered and everything that would sway the answer', async () => {
		const first = await romanization();
		const second = await romanization('ghar', 'घर');
		await answer(first, 'a', 'right');

		const mine = await service.listForReview({ voterFingerprint: 'a' });
		expect(mine.items.map((i) => i.id)).toEqual([second]);
		const theirs = await service.listForReview({ voterFingerprint: 'b' });
		// Least answered first.
		expect(theirs.items.map((i) => i.id)).toEqual([second, first]);
		expect(Object.keys(theirs.items[0]).sort()).toEqual(
			['candidates', 'decision', 'id', 'note', 'offensive', 'region', 'roman', 'sentence', 'stem', 'status', 'task', 'unit', 'variety', 'word'].sort()
		);
		expect(theirs.items.every((i) => i.decision === null)).toBe(true);
	});
});

describe('existing verify queue', () => {
	it('accepts "unsure" without moving the entry', async () => {
		const lab = new ContributionService(createInMemoryStore({ seed: false }));
		const created = await lab.submitContribution({ kind: 'dictionary', devanagariText: 'घर', cc0Consent: true });
		if (!created.ok) throw new Error('not created');
		for (const voterFingerprint of ['a', 'b', 'c']) {
			const result = await lab.voteOnContribution(created.data.id, { voterFingerprint, voteType: 'unsure' });
			expect(result.ok && result.data.contribution).toMatchObject({
				status: 'pending',
				confirmCount: 0,
				rejectCount: 0
			});
		}
	});

	it('applies the engine word rules to a missing word', async () => {
		const lab = new ContributionService(createInMemoryStore({ seed: false }));
		const submit = (devanagariText: string) =>
			lab.submitContribution({ kind: 'dictionary', devanagariText, cc0Consent: true });
		expect((await submit('घर््ा')).ok).toBe(false);
		expect((await submit('घर१')).ok).toBe(false);
		expect(await submit('भर्\u200Dयाङ')).toMatchObject({
			ok: true,
			data: { devanagariText: 'भर्\u200Dयाङ' }
		});
	});
});
