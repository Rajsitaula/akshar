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
import {
	buildMixedStarterTasks,
	hasDraftAnswer,
	interleaveTasksByMode,
	missingTextModesForMix,
	MIXED_MODE_ORDER
} from './mixed';
import {
	createEmptyDraft,
	GAME_MODES,
	resolvePlaygroundSelectionFromUrl,
	SENTENCE_ISSUE_CATEGORIES,
	VOCAB_VERDICT_OPTIONS,
	type GameTask
} from './modes';

const BANNED_FIRST_SCREEN_WORDS =
	/\b(transliteration|romanized|unicode|dataset|verify|prompt|session|cc0|asr|metadata|contribute|submission)\b/i;

function makeTask(id: string, mode: GameTask['mode'], isStarter = false): GameTask {
	return {
		id,
		mode,
		payload: {},
		variety: null,
		engineVersion: null,
		datasetVersion: null,
		isStarter
	};
}

describe('Mixed round queue helpers', () => {
	it('interleaves tasks across only the text modes that have tasks and deduplicates IDs', () => {
		const input: GameTask[] = [
			makeTask('t1', 'transliteration'),
			makeTask('t2', 'transliteration'),
			makeTask('t2', 'transliteration'),
			makeTask('w1', 'word_correction'),
			makeTask('b1', 'best_suggestion'),
			makeTask('b2', 'best_suggestion')
		];

		const mixed = interleaveTasksByMode(input);
		expect(mixed.map((t) => `${t.mode}:${t.id}`)).toEqual([
			'transliteration:t1',
			'best_suggestion:b1',
			'word_correction:w1',
			'transliteration:t2',
			'best_suggestion:b2'
		]);
	});

	it('handles empty and single-mode lists cleanly', () => {
		expect(interleaveTasksByMode([])).toEqual([]);
		const onlyOne = interleaveTasksByMode([
			makeTask('a', 'translation'),
			makeTask('b', 'translation')
		]);
		expect(onlyOne.map((t) => t.id)).toEqual(['a', 'b']);
	});

	it('builds an interleaved starter pack covering all seven text modes', () => {
		const starter = buildMixedStarterTasks();
		expect(starter.length).toBeGreaterThanOrEqual(21);
		expect(starter.slice(0, MIXED_MODE_ORDER.length).map((t) => t.mode)).toEqual([
			...MIXED_MODE_ORDER
		]);
		expect(starter.every((t) => t.isStarter)).toBe(true);
	});

	it('requests missing modes only when the server filled the page with too few kinds', () => {
		const smallPool = [makeTask('a', 'transliteration'), makeTask('b', 'word_correction')];
		expect(missingTextModesForMix(smallPool, 24)).toEqual([]);

		const dominated = Array.from({ length: 24 }, (_, idx) =>
			makeTask(`t-${idx}`, 'transliteration')
		);
		const missing = missingTextModesForMix(dominated, 24);
		expect(missing).toHaveLength(6);
		expect(missing).not.toContain('transliteration');

		const alreadyDiverse = [
			...Array.from({ length: 6 }, (_, i) => makeTask(`a-${i}`, 'transliteration')),
			...Array.from({ length: 6 }, (_, i) => makeTask(`b-${i}`, 'best_suggestion')),
			...Array.from({ length: 6 }, (_, i) => makeTask(`c-${i}`, 'word_correction')),
			...Array.from({ length: 6 }, (_, i) => makeTask(`d-${i}`, 'vocabulary_verify'))
		];
		expect(missingTextModesForMix(alreadyDiverse, 24)).toEqual([]);
	});
});

describe('Playground URL selection and answer draft detection', () => {
	it('defaults to mixed on plain /playground and preserves all ?mode=... deep links', () => {
		expect(resolvePlaygroundSelectionFromUrl(new URLSearchParams(''))).toBe('mixed');
		expect(resolvePlaygroundSelectionFromUrl(new URLSearchParams('mode=mixed'))).toBe('mixed');
		expect(resolvePlaygroundSelectionFromUrl(new URLSearchParams('mode=all'))).toBe('mixed');
		expect(resolvePlaygroundSelectionFromUrl(new URLSearchParams('mode=unknown'))).toBe('mixed');

		expect(resolvePlaygroundSelectionFromUrl(new URLSearchParams('mode=transliteration'))).toBe(
			'transliteration'
		);
		expect(resolvePlaygroundSelectionFromUrl(new URLSearchParams('mode=translation'))).toBe(
			'translation'
		);
		expect(resolvePlaygroundSelectionFromUrl(new URLSearchParams('mode=voice'))).toBe(
			'voice_prompt'
		);
		expect(resolvePlaygroundSelectionFromUrl(new URLSearchParams('mode=voice_verify'))).toBe(
			'voice_verify'
		);
		expect(resolvePlaygroundSelectionFromUrl(new URLSearchParams('mode=roman_nepali_verify'))).toBe(
			'roman_nepali_verify'
		);
	});

	it('detects whether the visitor has started answering each text mode', () => {
		const empty = createEmptyDraft();
		expect(hasDraftAnswer('transliteration', empty)).toBe(false);
		expect(hasDraftAnswer('transliteration', { ...empty, text: '   ' })).toBe(false);
		expect(hasDraftAnswer('transliteration', { ...empty, text: 'म' })).toBe(true);

		expect(hasDraftAnswer('best_suggestion', empty)).toBe(false);
		expect(hasDraftAnswer('best_suggestion', { ...empty, selectedSuggestion: 'छ' })).toBe(true);
		expect(hasDraftAnswer('best_suggestion', { ...empty, noneFit: true })).toBe(true);

		expect(hasDraftAnswer('vocabulary_verify', empty)).toBe(false);
		expect(hasDraftAnswer('vocabulary_verify', { ...empty, verdict: 'valid' })).toBe(true);
	});

	it('keeps plain mode names and choices free of banned jargon and em dashes', () => {
		for (const mode of GAME_MODES) {
			for (const copy of [
				mode.titleEn,
				mode.titleNe,
				mode.shortEn,
				mode.shortNe,
				mode.instructionEn,
				mode.instructionNe
			]) {
				expect(copy).not.toMatch(BANNED_FIRST_SCREEN_WORDS);
				expect(copy).not.toMatch(/[—–]/);
			}
		}
		for (const option of VOCAB_VERDICT_OPTIONS) {
			for (const copy of [option.labelEn, option.labelNe, option.hintEn, option.hintNe]) {
				expect(copy).not.toMatch(BANNED_FIRST_SCREEN_WORDS);
				expect(copy).not.toMatch(/[—–]/);
			}
		}
		for (const cat of SENTENCE_ISSUE_CATEGORIES) {
			for (const copy of [cat.labelEn, cat.labelNe]) {
				expect(copy).not.toMatch(BANNED_FIRST_SCREEN_WORDS);
				expect(copy).not.toMatch(/[—–]/);
			}
		}
	});
});
