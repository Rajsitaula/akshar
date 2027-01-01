import { describe, expect, it } from 'vitest';
import { answerRequest, checkKey, toQuestion, type CheckItem } from './checkQuestion';
import type { ContributionRecord } from './server/types';
import type { PublicVocabItem } from './server/vocabTypes';
import { VOCAB_TASKS, choiceSpec } from './vocabTaxonomy';

const word = (over: Partial<PublicVocabItem> = {}): CheckItem => ({
	source: 'word',
	item: {
		id: 'w 1', task: 'validity', unit: 'word', status: 'pending', word: 'घर', candidates: [], roman: null, stem: null,
		sentence: null, region: null, variety: null, note: null, offensive: false, decision: null, ...over
	}
});
const entry = (over: Partial<ContributionRecord> = {}): CheckItem => ({
	source: 'entry',
	item: { id: 'e/1', kind: 'transliteration', romanizedInput: 'ghar', devanagariText: 'घर', ...over } as ContributionRecord
});
const extra = { cc0Consent: true, turnstileToken: 'tok', offensive: false, comment: '' };

describe('one question for every waiting item', () => {
	it.each(VOCAB_TASKS.map((t) => t.task))('%s always offers "I don\'t know" and only answers the server knows', (task) => {
		const answers = toQuestion(word({ task, candidates: ['हरू', 'हरु'] }), 'en').answers;
		expect(answers.at(-1)).toMatchObject({ id: 'dont_know', needs: 'nothing' });
		for (const a of answers) expect(choiceSpec(task, a.id as never)).toBeDefined();
	});

	it('lets people tap the better spelling itself', () => {
		const q = toQuestion(word({ task: 'preferred_spelling', candidates: ['हरू', 'हरु'] }), 'ne');
		expect(q.word).toBe('');
		expect(q.answers.slice(0, 2)).toMatchObject([
			{ id: 'prefer', value: 'हरू', isWord: true },
			{ id: 'prefer', value: 'हरु', isWord: true }
		]);
	});

	it('asks for the right word only when it is needed', () => {
		const needs = Object.fromEntries(toQuestion(word(), 'en').answers.map((a) => [a.id, a.needs]));
		expect(needs).toEqual({ valid: 'nothing', misspelling: 'word', not_a_word: 'nothing', dont_know: 'nothing' });
		expect(toQuestion(word({ task: 'regional' }), 'en').answers[0].needs).toBe('region');
		expect(toQuestion(entry(), 'en').answers.map((a) => a.id)).toEqual(['verify', 'correction', 'unsure']);
	});

	it('sends each answer to its own list', () => {
		expect(answerRequest(entry(), { id: 'correction' }, 'घर', extra)).toEqual({
			url: '/api/contributions/e%2F1/vote',
			body: { voteType: 'correction', suggestedCorrection: 'घर' }
		});
		expect(answerRequest(word(), { id: 'misspelling' }, 'घर', extra)).toEqual({
			url: '/api/vocabulary/w%201/vote',
			body: { choice: 'misspelling', value: 'घर', ...extra }
		});
		expect(checkKey(entry())).not.toBe(checkKey(word()));
	});
});
