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
import { CURRENT_RELEASE_TAG } from '../releases';
import {
	isBypassedToken,
	transliterateSentence,
	transliterateWord
} from './transliterator';
import { NepaliLexicon } from './lexicon';

describe('Akshar Romanized Nepali Engine Parity', () => {
	it('matches core chat and standard transliteration variations including full x -> छ support', () => {
		const cases: Array<[string, string]> = [
			['chha', 'छ'],
			['cha', 'छ'],
			['xa', 'छ'],
			['xu', 'छु'],
			['xan', 'छन्'],
			['chhaina', 'छैन'],
			['xaina', 'छैन'],
			['chaina', 'छैन'],
			['ramro', 'राम्रो'],
			['raamro', 'राम्रो'],
			['huncha', 'हुन्छ'],
			['hunchha', 'हुन्छ'],
			['hunxa', 'हुन्छ'],
			['janchu', 'जान्छु'],
			['janchhu', 'जान्छु'],
			['janxu', 'जान्छु'],
			['garchu', 'गर्छु'],
			['garxu', 'गर्छु'],
			['parxa', 'पर्छ'],
			['lagxa', 'लाग्छ'],
			['aauxa', 'आउँछ'],
			['dinxa', 'दिन्छ'],
			['milxa', 'मिल्छ'],
			['bhanxu', 'भन्छु'],
			['namaste', 'नमस्ते'],
			['nepal', 'नेपाल'],
			['kathmandu', 'काठमाडौँ'],
			['dhanyabad', 'धन्यवाद'],
			['dhanyawad', 'धन्यवाद'],
			['tapai', 'तपाईं'],
			['tapain', 'तपाईं']
		];

		for (const [roman, expected] of cases) {
			const candidates = transliterateWord(roman);
			expect(candidates.length, `candidates for ${roman}`).toBeGreaterThan(0);
			expect(candidates[0].text, `${roman} top candidate`).toBe(expected);
			expect(candidates[0].isAutoCommit, `${roman} auto-commit`).toBe(true);
			expect(candidates.some((c) => c.isVerbatim && c.text === roman)).toBe(true);
		}
	});

	it('resolves Sanskrit क्ष words accurately alongside chat x -> छ phrases', () => {
		const sanskritCases: Array<[string, string]> = [
			['xetra', 'क्षेत्र'],
			['xama', 'क्षमा'],
			['laxmi', 'लक्ष्मी'],
			['parikxa', 'परीक्षा'],
			['sikxa', 'शिक्षा']
		];

		for (const [roman, expected] of sanskritCases) {
			const candidates = transliterateWord(roman);
			expect(candidates[0].text, `${roman} top candidate`).toBe(expected);
			expect(candidates[0].isAutoCommit).toBe(true);
		}

		expect(transliterateSentence('thaha xaina').output).toBe('थाहा छैन');
		expect(transliterateSentence('kasto xa').output).toBe('कस्तो छ');
	});

	it('decomposes Nepali nominal vibhakti and productive verb suffixes', () => {
		const morphCases: Array<[string, string]> = [
			['kathmanduko', 'काठमाडौँको'],
			['nepalbata', 'नेपालबाट'],
			['sathiharulai', 'साथीहरूलाई'],
			['pokharama', 'पोखरामा'],
			['gharma', 'घरमा'],
			['ramle', 'रामले'],
			['garnuhos', 'गर्नुहोस्'],
			['padhdai', 'पढ्दै'],
			['khayeko', 'खाएको'],
			['lekhdai', 'लेख्दै'],
			['padhnuhos', 'पढ्नुहोस्'],
			['deshko', 'देशको'],
			['kitabharu', 'किताबहरू']
		];

		for (const [roman, expected] of morphCases) {
			const candidates = transliterateWord(roman);
			expect(candidates[0].text, `${roman} decomposed top candidate`).toBe(expected);
			expect(candidates[0].isAutoCommit).toBe(true);
		}

		const ktmKoTexts = transliterateWord('kathmanduko').map((c) => c.text);
		expect(ktmKoTexts).toContain('काठमाडौँको');
		expect(ktmKoTexts).toContain('काठमाडौंको');
	});

	it('offers both काठमाडौँ and काठमाडौं for kathmandu', () => {
		const candidates = transliterateWord('kathmandu');
		const texts = candidates.map((c) => c.text);
		expect(texts[0]).toBe('काठमाडौँ');
		expect(texts).toContain('काठमाडौं');
	});

	it('disambiguates pani, kam, and xaina/chaina using contextual bigrams', () => {
		expect(transliterateWord('pani', { previousNepaliWord: 'पिउने' })[0].text).toBe('पानी');
		expect(transliterateWord('pani', { previousNepaliWord: 'म' })[0].text).toBe('पनि');

		expect(transliterateWord('kam', { previousNepaliWord: 'मेरो' })[0].text).toBe('काम');
		expect(transliterateWord('kam', { previousNepaliWord: 'धेरै' })[0].text).toBe('कम');

		expect(transliterateWord('xaina', { previousNepaliWord: 'थाहा' })[0].text).toBe('छैन');
		expect(transliterateWord('chaina', { previousNepaliWord: 'थाहा' })[0].text).toBe('छैन');

		expect(transliterateSentence('piune pani chiso xa').output).toBe('पिउने पानी चिसो छ');
		expect(transliterateSentence('ma pani gharma janxu').output).toBe('म पनि घरमा जान्छु');
		expect(transliterateSentence('mero kam dherai kam xa').output).toBe('मेरो काम धेरै कम छ');
		expect(transliterateSentence('malai thaha xaina').output).toBe('मलाई थाहा छैन');
	});

	it('transliterates mixed Nepali-English sentences and preserves embedded tokens intact', () => {
		const mixed = transliterateSentence('aaja office jaana ali dhila hunchha');
		expect(mixed.output).toBe('आज office जान अलि ढिला हुन्छ');

		const withBypassed = transliterateSentence(
			'aaja email user@example.com ra @akshar_np, https://example.org/lab #nepal 2081.'
		);
		expect(withBypassed.output).toBe(
			'आज email user@example.com र @akshar_np, https://example.org/lab #nepal 2081.'
		);
	});

	it('bypasses URLs, emails, handles, hashtags, numbers, and identifiers verbatim', () => {
		const bypassed = [
			'https://example.org/lab',
			'www.example.com',
			'user@example.com',
			'@akshar_np',
			'#nepal',
			'2081',
			CURRENT_RELEASE_TAG,
			'snake_case',
			'नमस्ते'
		];

		for (const token of bypassed) {
			expect(isBypassedToken(token), token).toBe(true);
			const res = transliterateWord(token);
			expect(res).toEqual([
				{ text: token, confidence: 1, isAutoCommit: false, isVerbatim: true }
			]);
		}
	});

	it('reads a word the same way in every case pattern, and keeps the typed letters in the row', () => {
		const mixed = (word: string) => [...word].map((c, i) => (i % 2 ? c.toUpperCase() : c)).join('');
		for (const word of ['bidyalaya', 'sathi', 'garchhu', 'bihan', 'office', 'camelcase']) {
			const row = transliterateWord(word);
			expect(row.length, word).toBeGreaterThan(1);
			for (const typed of [word[0].toUpperCase() + word.slice(1), word.toUpperCase(), mixed(word)]) {
				expect(transliterateWord(typed), typed).toEqual(
					row.map((c) => (c.isVerbatim ? { ...c, text: typed } : c))
				);
			}
		}
		expect(transliterateSentence('mero saTHI oFfice ma chha').output).toBe(
			transliterateSentence('mero sathi office ma chha').output.replace('office', 'oFfice')
		);
	});

	it('applies bigram context boost for likely Nepali continuations', () => {
		const withContext = transliterateWord('naam', { previousNepaliWord: 'मेरो' });
		const withoutContext = transliterateWord('naam');
		expect(withContext[0].text).toBe('नाम');
		expect(withContext[0].confidence).toBeGreaterThanOrEqual(withoutContext[0].confidence);

		const goHome = transliterateWord('janchhu', { previousNepaliWord: 'घर' });
		expect(goHome[0].text).toBe('जान्छु');
	});

	it('generates canonical Devanagari via phonetic lattice even without lexicon', () => {
		const emptyLexicon = new NepaliLexicon('', '');
		const kalam = transliterateWord('kalam', { lexicon: emptyLexicon });
		expect(kalam[0].text).toBe('कलम');

		const sundar = transliterateWord('sundar', { lexicon: emptyLexicon });
		expect(sundar[0].text).toBe('सुन्दर');

		const namaste = transliterateWord('namaste', { lexicon: emptyLexicon });
		expect(namaste[0].text).toBe('नमस्ते');
	});
});
