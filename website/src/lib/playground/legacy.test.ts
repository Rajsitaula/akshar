import { describe, expect, it } from 'vitest';
import { validateContributionInput } from '$lib/server/validation';
import { buildLegacySubmission, LEGACY_MODES, needsRomanizedForm } from './legacy';

const built = (input: Parameters<typeof buildLegacySubmission>[0]) => {
	const result = buildLegacySubmission(input);
	if (!result.ok) throw new Error(result.errorEn);
	return result;
};

describe('legacy submission of Playground answers', () => {
	it('covers only the four modes the older endpoints can hold', () => {
		expect([...LEGACY_MODES].sort()).toEqual([
			'sentence_improvement',
			'transliteration',
			'vocabulary_verify',
			'word_correction'
		]);
		expect(buildLegacySubmission({ mode: 'translation', payload: {} }).ok).toBe(false);
		expect(buildLegacySubmission({ mode: 'best_suggestion', payload: {} }).ok).toBe(false);
	});

	it('builds bodies that the contribution endpoint accepts', () => {
		const bodies = [
			built({ mode: 'transliteration', payload: { roman: 'mero ghar', devanagari: 'मेरो घर' } }),
			built({
				mode: 'word_correction',
				payload: { observed: 'पानि', corrected: 'पानी' },
				romanizedForm: 'pani'
			}),
			built({
				mode: 'sentence_improvement',
				payload: { original: 'म घर जान्छ', improved: 'म घर जान्छु' },
				romanizedForm: 'ma ghar janchhu'
			}),
			built({ mode: 'vocabulary_verify', payload: { word: 'आँगन', verdict: 'valid' } })
		];
		for (const { url, body } of bodies) {
			expect(url).toBe('/api/contributions');
			expect(body.cc0Consent).toBe(true);
			expect(validateContributionInput(body as never)).toMatchObject({ ok: true });
		}
	});

	it('asks for the Romanized form only where the server needs it', () => {
		expect(needsRomanizedForm('sentence_improvement', {})).toBe(true);
		expect(needsRomanizedForm('word_correction', {})).toBe(true);
		expect(needsRomanizedForm('word_correction', { roman: 'pani' })).toBe(false);
		expect(needsRomanizedForm('transliteration', {})).toBe(false);
		expect(
			buildLegacySubmission({ mode: 'sentence_improvement', payload: { improved: 'म' } }).ok
		).toBe(false);
	});

	it('sends spelling and region answers to the vocabulary queue', () => {
		expect(
			built({
				mode: 'vocabulary_verify',
				payload: { word: 'पानि', verdict: 'misspelling', correction: 'पानी' }
			})
		).toMatchObject({
			url: '/api/vocabulary',
			body: { task: 'spelling_report', word: 'पानि', candidates: ['पानी'] }
		});
		expect(
			built({
				mode: 'vocabulary_verify',
				payload: { word: 'ढिकी', verdict: 'regional', region: 'gandaki' }
			})
		).toMatchObject({ url: '/api/vocabulary', body: { task: 'regional', region: 'gandaki' } });
		expect(
			buildLegacySubmission({
				mode: 'vocabulary_verify',
				payload: { word: 'कखग', verdict: 'not_a_word' }
			}).ok
		).toBe(false);
	});
});
