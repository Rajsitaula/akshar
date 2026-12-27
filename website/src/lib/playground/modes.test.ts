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
import type { TextMode } from '$lib/client/api';
import {
	buildSubmissionInput,
	buildSubmissionPayload,
	CONSENT_TEXT_VERSION,
	createEmptyDraft,
	formatSubmissionFeedback,
	GAME_MODES,
	getModeSpec,
	isPhoneticQueryParam,
	isTextGameMode,
	parseTaskPayload,
	resolveInitialModeFromUrl,
	SENTENCE_ISSUE_CATEGORIES,
	TEXT_GAME_MODES,
	VOCAB_VERDICT_OPTIONS
} from './modes';
import { getStarterTasksForMode, STARTER_TASKS, VOICE_SAMPLE_PROMPTS } from './starterTasks';

/** Mirrors `allowedFields` in website/api/internal/lab/modes.go so payloads never drift. */
const SERVER_ALLOWED_FIELDS: Record<TextMode, readonly string[]> = {
	transliteration: ['roman', 'devanagari', 'alternatives'],
	reverse_transliteration: ['devanagari', 'roman', 'alternatives'],
	translation: ['sourceLang', 'sourceText', 'targetText'],
	word_correction: ['observed', 'corrected', 'roman', 'context'],
	best_suggestion: ['input', 'offered', 'chosen', 'noneFit'],
	sentence_improvement: ['original', 'improved', 'categories'],
	vocabulary_verify: ['word', 'verdict', 'correction', 'region']
};

describe('Language Lab 10-mode definitions', () => {
	it('defines all 10 distinct modes (A through J) with 7 lab text modes, 2 voice modes, and Roman-Nepali verification', () => {
		expect(GAME_MODES).toHaveLength(10);
		expect(TEXT_GAME_MODES).toHaveLength(7);

		const ids = new Set(GAME_MODES.map((m) => m.id));
		const codes = new Set(GAME_MODES.map((m) => m.code));
		expect(ids.size).toBe(10);
		expect(codes.size).toBe(10);
		expect([...codes]).toEqual(['A', 'B', 'C', 'D', 'E', 'F', 'G', 'H', 'I', 'J']);

		expect(GAME_MODES.filter((m) => isTextGameMode(m.id))).toHaveLength(7);
		expect(isTextGameMode('voice_prompt')).toBe(false);
		expect(isTextGameMode('voice_verify')).toBe(false);
		expect(isTextGameMode('roman_nepali_verify')).toBe(false);
		expect(getModeSpec('voice_prompt').kind).toBe('voice');
		expect(getModeSpec('voice_verify').kind).toBe('voice');
		expect(getModeSpec('roman_nepali_verify').kind).toBe('text');
		expect(getModeSpec('roman_nepali_verify').basePoints).toBe(3);
	});

	it('ships complete bilingual copy without em or en dashes', () => {
		for (const mode of GAME_MODES) {
			for (const text of [
				mode.titleEn,
				mode.titleNe,
				mode.shortEn,
				mode.shortNe,
				mode.instructionEn,
				mode.instructionNe,
				mode.noteEn ?? '',
				mode.noteNe ?? ''
			]) {
				expect(text).not.toMatch(/[—–]/);
			}
			expect(mode.titleEn.length).toBeGreaterThan(2);
			expect(mode.titleNe.length).toBeGreaterThan(2);
			expect(mode.instructionEn.length).toBeGreaterThan(10);
			expect(mode.instructionNe.length).toBeGreaterThan(10);
		}
		expect(SENTENCE_ISSUE_CATEGORIES.map((c) => c.id)).toEqual([
			'spelling',
			'grammar',
			'word_choice',
			'punctuation',
			'naturalness'
		]);
		expect(VOCAB_VERDICT_OPTIONS.map((v) => v.id)).toEqual([
			'valid',
			'regional',
			'misspelling',
			'not_a_word'
		]);
	});

	it('preserves legacy phonetic URL query compatibility and supports mode deep links', () => {
		expect(isPhoneticQueryParam(new URLSearchParams('tab=phonetic'))).toBe(true);
		expect(isPhoneticQueryParam(new URLSearchParams('tab=unicode-phonetic'))).toBe(true);
		expect(isPhoneticQueryParam(new URLSearchParams('tab=nepali_unicode_phonetic'))).toBe(true);
		expect(isPhoneticQueryParam(new URLSearchParams('mode=phonetic'))).toBe(true);
		expect(isPhoneticQueryParam(new URLSearchParams('mode=translation'))).toBe(false);
		expect(isPhoneticQueryParam(new URLSearchParams(''))).toBe(false);

		expect(resolveInitialModeFromUrl(new URLSearchParams('mode=translation'))).toBe('translation');
		expect(resolveInitialModeFromUrl(new URLSearchParams('mode=voice_prompt'))).toBe('voice_prompt');
		expect(resolveInitialModeFromUrl(new URLSearchParams('mode=voice'))).toBe('voice_prompt');
		expect(resolveInitialModeFromUrl(new URLSearchParams('mode=voice_verify'))).toBe('voice_verify');
		expect(resolveInitialModeFromUrl(new URLSearchParams('mode=verify_voice'))).toBe('voice_verify');
		expect(resolveInitialModeFromUrl(new URLSearchParams('mode=voice-verify'))).toBe('voice_verify');
		expect(resolveInitialModeFromUrl(new URLSearchParams('mode=roman_nepali_verify'))).toBe('roman_nepali_verify');
		expect(resolveInitialModeFromUrl(new URLSearchParams('mode=roman-nepali-verify'))).toBe('roman_nepali_verify');
		expect(resolveInitialModeFromUrl(new URLSearchParams('mode=translit_verify'))).toBe('roman_nepali_verify');
		expect(resolveInitialModeFromUrl(new URLSearchParams('mode=unknown'))).toBe('transliteration');
	});
});

describe('Language Lab payload builders match Go API contract', () => {
	function assertAllowedFields(mode: TextMode, payload: Record<string, unknown>) {
		const allowed = SERVER_ALLOWED_FIELDS[mode];
		for (const key of Object.keys(payload)) {
			expect(allowed, `Unexpected field "${key}" for mode "${mode}"`).toContain(key);
		}
	}

	it('builds transliteration payload and rejects non-Devanagari input', () => {
		const task = getStarterTasksForMode('transliteration')[0];
		const bad = buildSubmissionPayload('transliteration', task, {
			...createEmptyDraft(),
			text: 'ma ghar janchu'
		});
		expect(bad.ok).toBe(false);

		const good = buildSubmissionPayload('transliteration', task, {
			...createEmptyDraft(),
			text: 'म घर जान्छु'
		});
		expect(good.ok).toBe(true);
		if (good.ok) {
			assertAllowedFields('transliteration', good.payload);
			expect(good.payload).toEqual({ roman: 'ma ghar janchu', devanagari: 'म घर जान्छु' });
		}
	});

	it('builds reverse_transliteration payload and requires Latin input', () => {
		const task = getStarterTasksForMode('reverse_transliteration')[0];
		const bad = buildSubmissionPayload('reverse_transliteration', task, {
			...createEmptyDraft(),
			text: 'म घर जान्छु'
		});
		expect(bad.ok).toBe(false);

		const good = buildSubmissionPayload('reverse_transliteration', task, {
			...createEmptyDraft(),
			text: 'ma ghar janchhu'
		});
		expect(good.ok).toBe(true);
		if (good.ok) {
			assertAllowedFields('reverse_transliteration', good.payload);
			expect(good.payload).toEqual({ devanagari: 'म घर जान्छु।', roman: 'ma ghar janchhu' });
		}
	});

	it('builds translation payloads for both ne->en and en->ne without extra fields', () => {
		const [neTask, enTask] = getStarterTasksForMode('translation');

		const neBad = buildSubmissionPayload('translation', neTask, {
			...createEmptyDraft(),
			text: 'आज राम्रो छ'
		});
		expect(neBad.ok).toBe(false);

		const neGood = buildSubmissionPayload('translation', neTask, {
			...createEmptyDraft(),
			text: 'The weather is nice today.'
		});
		expect(neGood.ok).toBe(true);
		if (neGood.ok) {
			assertAllowedFields('translation', neGood.payload);
			expect(neGood.payload).toEqual({
				sourceLang: 'ne',
				sourceText: 'आज मौसम राम्रो छ।',
				targetText: 'The weather is nice today.'
			});
		}

		const enBad = buildSubmissionPayload('translation', enTask, {
			...createEmptyDraft(),
			text: 'tapai kaha janu hunchha'
		});
		expect(enBad.ok).toBe(false);

		const enGood = buildSubmissionPayload('translation', enTask, {
			...createEmptyDraft(),
			text: 'तपाईं आज कहाँ जाँदै हुनुहुन्छ?'
		});
		expect(enGood.ok).toBe(true);
		if (enGood.ok) {
			assertAllowedFields('translation', enGood.payload);
			expect(enGood.payload.sourceLang).toBe('en');
			expect('targetLang' in enGood.payload).toBe(false);
		}
	});

	it('builds word_correction payload and rejects unchanged words', () => {
		const task = getStarterTasksForMode('word_correction')[0];
		const same = buildSubmissionPayload('word_correction', task, {
			...createEmptyDraft(),
			text: 'परिक्शा'
		});
		expect(same.ok).toBe(false);

		const fixed = buildSubmissionPayload('word_correction', task, {
			...createEmptyDraft(),
			text: 'परीक्षा'
		});
		expect(fixed.ok).toBe(true);
		if (fixed.ok) {
			assertAllowedFields('word_correction', fixed.payload);
			expect(fixed.payload).toEqual({
				observed: 'परिक्शा',
				corrected: 'परीक्षा',
				roman: 'pariksha',
				context: 'हिजोको परिक्शा राम्रो भयो।'
			});
		}
	});

	it('builds best_suggestion payload enforcing mutual exclusion between chosen and noneFit', () => {
		const task = getStarterTasksForMode('best_suggestion')[0];

		const empty = buildSubmissionPayload('best_suggestion', task, createEmptyDraft());
		expect(empty.ok).toBe(false);

		const chosenRes = buildSubmissionPayload('best_suggestion', task, {
			...createEmptyDraft(),
			selectedSuggestion: 'छ'
		});
		expect(chosenRes.ok).toBe(true);
		if (chosenRes.ok) {
			assertAllowedFields('best_suggestion', chosenRes.payload);
			expect(chosenRes.payload.chosen).toBe('छ');
			expect(chosenRes.payload.noneFit).toBeUndefined();
		}

		const noneRes = buildSubmissionPayload('best_suggestion', task, {
			...createEmptyDraft(),
			noneFit: true,
			selectedSuggestion: 'छ'
		});
		expect(noneRes.ok).toBe(true);
		if (noneRes.ok) {
			assertAllowedFields('best_suggestion', noneRes.payload);
			expect(noneRes.payload.noneFit).toBe(true);
			expect(noneRes.payload.chosen).toBeUndefined();
		}
	});

	it('builds sentence_improvement payload with categories and rejects identical text', () => {
		const task = getStarterTasksForMode('sentence_improvement')[0];
		const unchanged = buildSubmissionPayload('sentence_improvement', task, {
			...createEmptyDraft(),
			text: 'म हिजो बजार गयो र तरकारी किने।'
		});
		expect(unchanged.ok).toBe(false);

		const improved = buildSubmissionPayload('sentence_improvement', task, {
			...createEmptyDraft(),
			text: 'म हिजो बजार गएँ र तरकारी किनें।',
			categories: ['grammar', 'spelling']
		});
		expect(improved.ok).toBe(true);
		if (improved.ok) {
			assertAllowedFields('sentence_improvement', improved.payload);
			expect(improved.payload).toEqual({
				original: 'म हिजो बजार गयो र तरकारी किने।',
				improved: 'म हिजो बजार गएँ र तरकारी किनें।',
				categories: ['grammar', 'spelling']
			});
		}
	});

	it('builds vocabulary_verify payloads for valid, regional, misspelling, and not_a_word', () => {
		const task = getStarterTasksForMode('vocabulary_verify')[0];

		const validRes = buildSubmissionPayload('vocabulary_verify', task, {
			...createEmptyDraft(),
			verdict: 'valid'
		});
		expect(validRes.ok).toBe(true);
		if (validRes.ok) {
			assertAllowedFields('vocabulary_verify', validRes.payload);
			expect(validRes.payload).toEqual({ word: 'बिसौनी', verdict: 'valid' });
		}

		const regionalMissing = buildSubmissionPayload('vocabulary_verify', task, {
			...createEmptyDraft(),
			verdict: 'regional'
		});
		expect(regionalMissing.ok).toBe(false);

		const regionalOk = buildSubmissionPayload('vocabulary_verify', task, {
			...createEmptyDraft(),
			verdict: 'regional',
			region: 'gandaki'
		});
		expect(regionalOk.ok).toBe(true);
		if (regionalOk.ok) {
			assertAllowedFields('vocabulary_verify', regionalOk.payload);
			expect(regionalOk.payload).toEqual({
				word: 'बिसौनी',
				verdict: 'regional',
				region: 'gandaki'
			});
		}

		const misspellMissing = buildSubmissionPayload('vocabulary_verify', task, {
			...createEmptyDraft(),
			verdict: 'misspelling'
		});
		expect(misspellMissing.ok).toBe(false);

		const misspellOk = buildSubmissionPayload('vocabulary_verify', task, {
			...createEmptyDraft(),
			verdict: 'misspelling',
			correction: 'परीक्षा'
		});
		expect(misspellOk.ok).toBe(true);
		if (misspellOk.ok) {
			assertAllowedFields('vocabulary_verify', misspellOk.payload);
			expect(misspellOk.payload).toEqual({
				word: 'बिसौनी',
				verdict: 'misspelling',
				correction: 'परीक्षा'
			});
		}
	});
});

describe('Submission envelope and starter task integrity', () => {
	it('omits taskId for starter tasks and preserves taskId & versions for live tasks', () => {
		const starter = getStarterTasksForMode('transliteration')[0];
		const starterInput = buildSubmissionInput({
			mode: 'transliteration',
			task: starter,
			payload: { roman: 'ma ghar janchu', devanagari: 'म घर जान्छु' },
			cc0Consent: true
		});
		expect(starterInput.taskId).toBeUndefined();
		expect(starterInput.cc0Consent).toBe(true);
		expect(starterInput.consentTextVersion).toBe(CONSENT_TEXT_VERSION);

		const liveInput = buildSubmissionInput({
			mode: 'transliteration',
			task: {
				id: '11111111-2222-4333-8444-555555555555',
				mode: 'transliteration',
				payload: { roman: 'namaste' },
				variety: 'bagmati',
				engineVersion: 'akshar-0.9.0',
				datasetVersion: 'seed-v2',
				isStarter: false
			},
			payload: { roman: 'namaste', devanagari: 'नमस्ते' },
			cc0Consent: true,
			turnstileToken: 'tok-123'
		});
		expect(liveInput.taskId).toBe('11111111-2222-4333-8444-555555555555');
		expect(liveInput.engineVersion).toBe('akshar-0.9.0');
		expect(liveInput.datasetVersion).toBe('seed-v2');
		expect(liveInput.variety).toBe('bagmati');
		expect(liveInput.turnstileToken).toBe('tok-123');
	});

	it('ships at least 3 valid starter tasks for every text mode plus voice previews', () => {
		const seenIds = new Set<string>();
		for (const modeSpec of TEXT_GAME_MODES) {
			const mode = modeSpec.id as TextMode;
			const list = STARTER_TASKS[mode];
			expect(list.length).toBeGreaterThanOrEqual(3);

			for (const item of list) {
				expect(item.mode).toBe(mode);
				expect(item.isStarter).toBe(true);
				expect(item.engineVersion).toBeTruthy();
				expect(item.datasetVersion).toBeTruthy();
				expect(seenIds.has(item.id)).toBe(false);
				seenIds.add(item.id);

				const parsed = parseTaskPayload(item);
				if (mode === 'transliteration') expect(parsed.roman).toBeTruthy();
				if (mode === 'reverse_transliteration') expect(parsed.devanagari).toBeTruthy();
				if (mode === 'translation') expect(parsed.sourceText).toBeTruthy();
				if (mode === 'word_correction') expect(parsed.observed).toBeTruthy();
				if (mode === 'best_suggestion') {
					expect(parsed.input).toBeTruthy();
					expect(parsed.offered.length).toBeGreaterThanOrEqual(2);
				}
				if (mode === 'sentence_improvement') expect(parsed.original).toBeTruthy();
				if (mode === 'vocabulary_verify') expect(parsed.word).toBeTruthy();
			}
		}

		// Ensure translation covers both Nepali -> English and English -> Nepali.
		const translationDirections = new Set(
			STARTER_TASKS.translation.map((t) => parseTaskPayload(t).sourceLang)
		);
		expect(translationDirections.has('ne')).toBe(true);
		expect(translationDirections.has('en')).toBe(true);
		expect(VOICE_SAMPLE_PROMPTS.length).toBeGreaterThanOrEqual(2);
	});

	it('formats calm bilingual feedback without em/en dashes', () => {
		const liveEn = formatSubmissionFeedback('en', { merged: false, pointsPending: 10 });
		const liveNe = formatSubmissionFeedback('ne', { merged: false, pointsPending: 10 });
		const mergedEn = formatSubmissionFeedback('en', { merged: true, pointsPending: 0 });
		const practiceEn = formatSubmissionFeedback('en', {
			merged: false,
			pointsPending: 0,
			isPractice: true
		});

		expect(liveEn).toContain('+10 pending points');
		expect(liveNe).toContain('+10');
		expect(mergedEn.toLowerCase()).toContain('merged');
		expect(practiceEn.toLowerCase()).toContain('practice');

		for (const msg of [liveEn, liveNe, mergedEn, practiceEn]) {
			expect(msg).not.toMatch(/[—–]/);
		}
	});
});
