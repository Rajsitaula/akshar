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

import { describe, expect, it } from 'vitest';
import { payloadLines } from './payload';

describe('payloadLines', () => {
	it('returns no lines for a missing payload', () => {
		expect(payloadLines('transliteration', null, 'en')).toEqual([]);
	});

	it('labels transliteration fields and tags each value with its language', () => {
		const lines = payloadLines(
			'transliteration',
			{ roman: 'mero desh', devanagari: 'मेरो देश', alternatives: ['mero desha'] },
			'en'
		);
		expect(lines).toEqual([
			{ label: ['Romanized', 'रोमन'], value: 'mero desh', lang: 'ne-Latn' },
			{ label: ['Nepali', 'नेपाली'], value: 'मेरो देश', lang: 'ne' },
			{ label: ['Also written', 'अन्य हिज्जे'], value: 'mero desha', lang: 'ne-Latn' }
		]);
	});

	it('skips empty and non-string fields instead of rendering blanks', () => {
		const lines = payloadLines(
			'word_correction',
			{ observed: 'गल्ति', corrected: '', roman: 42, context: null },
			'ne'
		);
		expect(lines).toEqual([{ label: ['Seen', 'देखिएको'], value: 'गल्ति', lang: 'ne' }]);
	});

	it('joins list values and spaces out coded text values', () => {
		const lines = payloadLines(
			'sentence_improvement',
			{ original: 'म जान्छु।', improved: 'म जान्छु।', categories: ['word_choice', 'punctuation'] },
			'en'
		);
		expect(lines.at(-1)).toEqual({
			label: ['Kind of change', 'सुधारको प्रकार'],
			value: 'word choice, punctuation',
			lang: null
		});
	});

	it('shows "none of them fit" in the interface language, untagged', () => {
		const payload = { input: 'kathmandu', chosen: '', offered: ['काठमाडौं'], noneFit: true };
		expect(payloadLines('best_suggestion', payload, 'en')[1]).toEqual({
			label: ['Chosen', 'रोजिएको'],
			value: 'None of them fit',
			lang: null
		});
		expect(payloadLines('best_suggestion', payload, 'ne')[1].value).toBe('कुनै पनि मिलेन');
	});

	it('resolves a region id to its label in the interface language', () => {
		const payload = { word: 'हजुर', verdict: 'regional', region: 'koshi' };
		expect(payloadLines('vocabulary_verify', payload, 'en').at(-1)?.value).toBe('Koshi Province');
		expect(payloadLines('vocabulary_verify', payload, 'ne').at(-1)?.value).toBe('कोशी प्रदेश');
	});

	it('takes translation languages from the payload sides', () => {
		const lines = payloadLines(
			'translation',
			{ sourceText: 'नमस्ते', targetText: 'Hello', sourceLang: 'ne', targetLang: 'en' },
			'en'
		);
		expect(lines.map((line) => line.lang)).toEqual(['ne', 'en']);
	});
});
