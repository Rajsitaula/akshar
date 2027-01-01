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

import type { LabTask, SubmissionInput, TextMode } from '$lib/client/api';
import type { Locale } from '$lib/i18n';
import { REGION_IDS } from '$lib/vocabTaxonomy';

export type GameModeId = TextMode | 'voice_prompt' | 'voice_verify' | 'roman_nepali_verify';
export type PlaygroundSelection = 'mixed' | GameModeId;

export type SentenceIssueCategory =
	| 'spelling'
	| 'grammar'
	| 'word_choice'
	| 'punctuation'
	| 'naturalness';

export type VocabVerdict = 'valid' | 'regional' | 'misspelling' | 'not_a_word';

export const CONSENT_TEXT_VERSION = 'cc0-1.0-v1';
export const CLIENT_BUILD = 'web-playground-v1';
export const SESSION_GOAL_DEFAULT = 8;

export interface GameModeSpec {
	id: GameModeId;
	code: 'A' | 'B' | 'C' | 'D' | 'E' | 'F' | 'G' | 'H' | 'I' | 'J';
	kind: 'text' | 'voice';
	basePoints: number;
	titleEn: string;
	titleNe: string;
	shortEn: string;
	shortNe: string;
	instructionEn: string;
	instructionNe: string;
	noteEn?: string;
	noteNe?: string;
	icon:
		| 'transliteration'
		| 'reverse'
		| 'translation'
		| 'correction'
		| 'suggestion'
		| 'sentence'
		| 'vocabulary'
		| 'voice'
		| 'voice_verify'
		| 'roman_nepali_verify';
}

export const GAME_MODES: readonly GameModeSpec[] = [
	{
		id: 'transliteration',
		code: 'A',
		kind: 'text',
		basePoints: 5,
		titleEn: 'Write in Nepali',
		titleNe: 'नेपालीमा लेख्नुहोस्',
		shortEn: 'Write in Nepali',
		shortNe: 'नेपालीमा लेख्नुहोस्',
		instructionEn: 'Write this in Nepali.',
		instructionNe: 'यसलाई नेपालीमा लेख्नुहोस्।',
		icon: 'transliteration'
	},
	{
		id: 'reverse_transliteration',
		code: 'B',
		kind: 'text',
		basePoints: 5,
		titleEn: 'Write in English letters',
		titleNe: 'अङ्ग्रेजी अक्षरमा लेख्नुहोस्',
		shortEn: 'Write in English letters',
		shortNe: 'अङ्ग्रेजी अक्षरमा लेख्नुहोस्',
		instructionEn: 'Write this in English letters.',
		instructionNe: 'यसलाई अङ्ग्रेजी अक्षरमा लेख्नुहोस्।',
		icon: 'reverse'
	},
	{
		id: 'translation',
		code: 'C',
		kind: 'text',
		basePoints: 10,
		titleEn: 'Translate',
		titleNe: 'अनुवाद गर्नुहोस्',
		shortEn: 'Translate',
		shortNe: 'अनुवाद गर्नुहोस्',
		instructionEn: 'Write this sentence in the other language.',
		instructionNe: 'यो वाक्यलाई अर्को भाषामा लेख्नुहोस्।',
		icon: 'translation'
	},
	{
		id: 'word_correction',
		code: 'D',
		kind: 'text',
		basePoints: 5,
		titleEn: 'Fix the spelling',
		titleNe: 'हिज्जे सच्याउनुहोस्',
		shortEn: 'Fix the spelling',
		shortNe: 'हिज्जे सच्याउनुहोस्',
		instructionEn: 'Fix the spelling of this Nepali word.',
		instructionNe: 'यो नेपाली शब्दको हिज्जे सच्याउनुहोस्।',
		icon: 'correction'
	},
	{
		id: 'best_suggestion',
		code: 'E',
		kind: 'text',
		basePoints: 2,
		titleEn: 'Pick the best word',
		titleNe: 'सही शब्द छान्नुहोस्',
		shortEn: 'Pick the best word',
		shortNe: 'सही शब्द छान्नुहोस्',
		instructionEn: 'Pick the Nepali word that fits best.',
		instructionNe: 'सबैभन्दा मिल्ने नेपाली शब्द छान्नुहोस्।',
		icon: 'suggestion'
	},
	{
		id: 'sentence_improvement',
		code: 'F',
		kind: 'text',
		basePoints: 10,
		titleEn: 'Fix the sentence',
		titleNe: 'वाक्य मिलाउनुहोस्',
		shortEn: 'Fix the sentence',
		shortNe: 'वाक्य मिलाउनुहोस्',
		instructionEn: 'Make this Nepali sentence sound right.',
		instructionNe: 'यो नेपाली वाक्य मिलाएर लेख्नुहोस्।',
		icon: 'sentence'
	},
	{
		id: 'vocabulary_verify',
		code: 'G',
		kind: 'text',
		basePoints: 2,
		titleEn: 'Is it a word?',
		titleNe: 'यो शब्द हो?',
		shortEn: 'Is it a word?',
		shortNe: 'यो शब्द हो?',
		instructionEn: 'Tell us if this is a real Nepali word.',
		instructionNe: 'यो साँच्चिकै नेपाली शब्द हो कि होइन छान्नुहोस्।',
		icon: 'vocabulary'
	},
	{
		id: 'voice_prompt',
		code: 'H',
		kind: 'voice',
		basePoints: 8,
		titleEn: 'Read aloud',
		titleNe: 'पढेर सुनाउनुहोस्',
		shortEn: 'Read aloud',
		shortNe: 'पढेर सुनाउनुहोस्',
		instructionEn: 'Read Nepali sentences aloud.',
		instructionNe: 'नेपाली वाक्य पढेर सुनाउनुहोस्।',
		icon: 'voice'
	},
	{
		id: 'voice_verify',
		code: 'I',
		kind: 'voice',
		basePoints: 3,
		titleEn: 'Listen and check',
		titleNe: 'सुनेर जाँच्नुहोस्',
		shortEn: 'Listen and check',
		shortNe: 'सुनेर जाँच्नुहोस्',
		instructionEn: 'Listen and check if the voice matches.',
		instructionNe: 'सुन्नुहोस् र आवाज मिल्छ कि जाँच्नुहोस्।',
		icon: 'voice_verify'
	},
	{
		id: 'roman_nepali_verify',
		code: 'J',
		kind: 'text',
		basePoints: 3,
		titleEn: 'Check Nepali writing',
		titleNe: 'नेपाली लेखाइ जाँच्नुहोस्',
		shortEn: 'Check Nepali writing',
		shortNe: 'नेपाली लेखाइ जाँच्नुहोस्',
		instructionEn: 'Check if the Nepali writing is right.',
		instructionNe: 'नेपाली लेखाइ ठीक छ कि जाँच्नुहोस्।',
		icon: 'roman_nepali_verify'
	}
] as const;

export const TEXT_GAME_MODES: readonly GameModeSpec[] = GAME_MODES.filter((m) => isTextGameMode(m.id));

export interface SentenceCategoryOption {
	id: SentenceIssueCategory;
	labelEn: string;
	labelNe: string;
}

export const SENTENCE_ISSUE_CATEGORIES: readonly SentenceCategoryOption[] = [
	{ id: 'spelling', labelEn: 'Spelling', labelNe: 'हिज्जे' },
	{ id: 'grammar', labelEn: 'Grammar', labelNe: 'व्याकरण' },
	{ id: 'word_choice', labelEn: 'Better word', labelNe: 'राम्रो शब्द' },
	{ id: 'punctuation', labelEn: 'Punctuation', labelNe: 'विरामचिह्न' },
	{ id: 'naturalness', labelEn: 'Sounds smoother', labelNe: 'अझ स्वाभाविक' }
] as const;

const VALID_SENTENCE_CATEGORY_IDS: ReadonlySet<string> = new Set(
	SENTENCE_ISSUE_CATEGORIES.map((c) => c.id)
);

export interface VocabVerdictOption {
	id: VocabVerdict;
	labelEn: string;
	labelNe: string;
	hintEn: string;
	hintNe: string;
}

export const VOCAB_VERDICT_OPTIONS: readonly VocabVerdictOption[] = [
	{
		id: 'valid',
		labelEn: 'Yes, real word',
		labelNe: 'हो, सही शब्द हो',
		hintEn: 'Used in everyday Nepali.',
		hintNe: 'सामान्य नेपालीमा चल्छ।'
	},
	{
		id: 'regional',
		labelEn: 'Local or regional',
		labelNe: 'स्थानीय वा क्षेत्रीय',
		hintEn: 'Used in one part of Nepal.',
		hintNe: 'कुनै खास ठाउँमा बोलिन्छ।'
	},
	{
		id: 'misspelling',
		labelEn: 'Wrong spelling',
		labelNe: 'हिज्जे गलत छ',
		hintEn: 'Real word, spelled wrong.',
		hintNe: 'शब्द ठीक हो, हिज्जे मिलेन।'
	},
	{
		id: 'not_a_word',
		labelEn: 'Not a word',
		labelNe: 'शब्द होइन',
		hintEn: 'Not a real Nepali word.',
		hintNe: 'नेपाली शब्द होइन।'
	}
] as const;

export function isTextGameMode(mode: GameModeId): mode is TextMode {
	return mode !== 'voice_prompt' && mode !== 'voice_verify' && mode !== 'roman_nepali_verify';
}

export function getModeSpec(id: GameModeId): GameModeSpec {
	const found = GAME_MODES.find((m) => m.id === id);
	if (!found) {
		throw new Error(`Unknown Language Lab mode: ${id}`);
	}
	return found;
}

export function isPhoneticQueryParam(params: Pick<URLSearchParams, 'get'>): boolean {
	const raw = (params.get('tab') ?? params.get('mode') ?? '').toLowerCase();
	return raw === 'phonetic' || raw === 'unicode-phonetic' || raw === 'nepali_unicode_phonetic';
}

export function resolveInitialModeFromUrl(params: Pick<URLSearchParams, 'get'>): GameModeId {
	const raw = (params.get('mode') ?? '').toLowerCase().trim();
	if (raw === 'voice_verify' || raw === 'verify_voice' || raw === 'voice-verify') {
		return 'voice_verify';
	}
	if (raw === 'voice' || raw === 'voice_prompt' || raw === 'voice-prompt') {
		return 'voice_prompt';
	}
	if (
		raw === 'roman_nepali_verify' ||
		raw === 'roman-nepali-verify' ||
		raw === 'roman_verify' ||
		raw === 'translit_verify' ||
		raw === 'translit-verify'
	) {
		return 'roman_nepali_verify';
	}
	const found = GAME_MODES.find((m) => m.id === raw);
	return found ? found.id : 'transliteration';
}

/**
 * Resolves the initial playground selection from URL parameters.
 * Plain `/playground` (and `?mode=mixed`) opens a mixed round; explicit `?mode=...` links
 * open that game directly.
 */
export function resolvePlaygroundSelectionFromUrl(
	params: Pick<URLSearchParams, 'get'>
): PlaygroundSelection {
	const raw = (params.get('mode') ?? '').toLowerCase().trim();
	if (!raw || raw === 'mixed' || raw === 'all') {
		return 'mixed';
	}
	if (raw === 'voice_verify' || raw === 'verify_voice' || raw === 'voice-verify') {
		return 'voice_verify';
	}
	if (raw === 'voice' || raw === 'voice_prompt' || raw === 'voice-prompt') {
		return 'voice_prompt';
	}
	if (
		raw === 'roman_nepali_verify' ||
		raw === 'roman-nepali-verify' ||
		raw === 'roman_verify' ||
		raw === 'translit_verify' ||
		raw === 'translit-verify'
	) {
		return 'roman_nepali_verify';
	}
	const found = GAME_MODES.find((m) => m.id === raw);
	return found ? found.id : 'mixed';
}

// Mirrors website/api/internal/nepali helpers for immediate client-side validation.
export function cleanText(raw: string): string {
	return raw.normalize('NFC').replace(/\s+/g, ' ').trim();
}

export function hasDevanagari(text: string): boolean {
	return /[\u0900-\u097F]/.test(text);
}

export function hasLatin(text: string): boolean {
	return /[A-Za-z]/.test(text);
}

export interface GameTask extends LabTask {
	isStarter: boolean;
}

export interface ParsedTaskPayload {
	roman: string;
	devanagari: string;
	sourceLang: 'en' | 'ne';
	sourceText: string;
	observed: string;
	context: string;
	input: string;
	offered: string[];
	original: string;
	word: string;
	hintEn: string;
	hintNe: string;
}

function asString(value: unknown): string {
	return typeof value === 'string' ? value : '';
}

function asStringArray(value: unknown): string[] {
	if (!Array.isArray(value)) return [];
	return value.filter((item): item is string => typeof item === 'string' && item.trim().length > 0);
}

export function parseTaskPayload(task: Pick<LabTask, 'mode' | 'payload'>): ParsedTaskPayload {
	const p = task.payload ?? {};
	const sourceLangRaw = asString(p.sourceLang).toLowerCase();
	const sourceLang: 'en' | 'ne' = sourceLangRaw === 'en' ? 'en' : 'ne';

	return {
		roman: asString(p.roman),
		devanagari: asString(p.devanagari),
		sourceLang,
		sourceText: asString(p.sourceText),
		observed: asString(p.observed),
		context: asString(p.context),
		input: asString(p.input),
		offered: asStringArray(p.offered),
		original: asString(p.original),
		word: asString(p.word),
		hintEn: asString(p.hintEn),
		hintNe: asString(p.hintNe)
	};
}

export interface AnswerDraft {
	text: string;
	selectedSuggestion: string | null;
	noneFit: boolean;
	categories: SentenceIssueCategory[];
	verdict: VocabVerdict | null;
	correction: string;
	region: string;
}

export function createEmptyDraft(): AnswerDraft {
	return {
		text: '',
		selectedSuggestion: null,
		noneFit: false,
		categories: [],
		verdict: null,
		correction: '',
		region: ''
	};
}

export type PayloadBuildResult =
	| { ok: true; payload: Record<string, unknown> }
	| { ok: false; errorEn: string; errorNe: string };

/**
 * Builds the exact payload expected by Go API `website/api/internal/lab/modes.go`.
 * Strictly emits only fields listed in the server's `allowedFields[mode]`.
 */
export function buildSubmissionPayload(
	mode: TextMode,
	task: Pick<LabTask, 'mode' | 'payload'>,
	draft: AnswerDraft
): PayloadBuildResult {
	const parsed = parseTaskPayload(task);

	switch (mode) {
		case 'transliteration': {
			const roman = cleanText(parsed.roman);
			const devanagari = cleanText(draft.text);
			if (!roman || !hasLatin(roman)) {
				return {
					ok: false,
					errorEn: 'Write the English-letter phrase first.',
					errorNe: 'पहिले अङ्ग्रेजी अक्षरको पाठ लेख्नुहोस्।'
				};
			}
			if (!devanagari) {
				return {
					ok: false,
					errorEn: 'Write your answer in Nepali first.',
					errorNe: 'पहिले आफ्नो उत्तर नेपालीमा लेख्नुहोस्।'
				};
			}
			if (!hasDevanagari(devanagari)) {
				return {
					ok: false,
					errorEn: 'Please write your answer in Nepali letters.',
					errorNe: 'कृपया आफ्नो उत्तर नेपाली अक्षरमा लेख्नुहोस्।'
				};
			}
			return { ok: true, payload: { roman, devanagari } };
		}

		case 'reverse_transliteration': {
			const devanagari = cleanText(parsed.devanagari);
			const roman = cleanText(draft.text);
			if (!devanagari || !hasDevanagari(devanagari)) {
				return {
					ok: false,
					errorEn: 'Write the Nepali text first.',
					errorNe: 'पहिले नेपाली पाठ लेख्नुहोस्।'
				};
			}
			if (!roman) {
				return {
					ok: false,
					errorEn: 'Write your answer in English letters first.',
					errorNe: 'पहिले अङ्ग्रेजी अक्षरमा उत्तर लेख्नुहोस्।'
				};
			}
			if (!hasLatin(roman)) {
				return {
					ok: false,
					errorEn: 'Please use English letters for your answer.',
					errorNe: 'कृपया अङ्ग्रेजी अक्षरमा उत्तर लेख्नुहोस्।'
				};
			}
			return { ok: true, payload: { devanagari, roman } };
		}

		case 'translation': {
			const sourceLang = parsed.sourceLang;
			const sourceText = cleanText(parsed.sourceText);
			const targetText = cleanText(draft.text);
			if (!sourceText) {
				return {
					ok: false,
					errorEn: 'Write the sentence to translate first.',
					errorNe: 'पहिले अनुवाद गर्ने वाक्य लेख्नुहोस्।'
				};
			}
			if (!targetText) {
				return {
					ok: false,
					errorEn: 'Write your translation first.',
					errorNe: 'पहिले आफ्नो अनुवाद लेख्नुहोस्।'
				};
			}
			if (sourceLang === 'en' && !hasDevanagari(targetText)) {
				return {
					ok: false,
					errorEn: 'Please write the Nepali translation in Nepali letters.',
					errorNe: 'कृपया नेपाली अनुवाद नेपाली अक्षरमा लेख्नुहोस्।'
				};
			}
			if (sourceLang === 'ne' && !hasLatin(targetText)) {
				return {
					ok: false,
					errorEn: 'Please write the English translation in English letters.',
					errorNe: 'कृपया अङ्ग्रेजी अनुवाद अङ्ग्रेजी अक्षरमा लेख्नुहोस्।'
				};
			}
			return { ok: true, payload: { sourceLang, sourceText, targetText } };
		}

		case 'word_correction': {
			const observed = cleanText(parsed.observed);
			const corrected = cleanText(draft.text);
			if (!observed) {
				return {
					ok: false,
					errorEn: 'Write the wrong word first.',
					errorNe: 'पहिले गलत शब्द लेख्नुहोस्।'
				};
			}
			if (!corrected) {
				return {
					ok: false,
					errorEn: 'Write the right Nepali spelling first.',
					errorNe: 'पहिले सही नेपाली हिज्जे लेख्नुहोस्।'
				};
			}
			if (!hasDevanagari(corrected)) {
				return {
					ok: false,
					errorEn: 'Please write the right spelling in Nepali letters.',
					errorNe: 'कृपया सही हिज्जे नेपाली अक्षरमा लेख्नुहोस्।'
				};
			}
			if (corrected === observed) {
				return {
					ok: false,
					errorEn: 'Change the word to fix the spelling.',
					errorNe: 'हिज्जे सच्याउन शब्द बदल्नुहोस्।'
				};
			}
			const payload: Record<string, unknown> = { observed, corrected };
			const roman = cleanText(parsed.roman);
			const context = cleanText(parsed.context);
			if (roman) payload.roman = roman;
			if (context) payload.context = context;
			return { ok: true, payload };
		}

		case 'best_suggestion': {
			const input = cleanText(parsed.input);
			const offered = parsed.offered.map((item) => cleanText(item)).filter(Boolean);
			if (!input || offered.length === 0) {
				return {
					ok: false,
					errorEn: 'Add the typed word and choices first.',
					errorNe: 'पहिले टाइप गरिएको शब्द र विकल्पहरू लेख्नुहोस्।'
				};
			}
			if (draft.noneFit) {
				return { ok: true, payload: { input, offered, noneFit: true } };
			}
			const chosen = draft.selectedSuggestion ? cleanText(draft.selectedSuggestion) : '';
			if (!chosen || !offered.includes(chosen)) {
				return {
					ok: false,
					errorEn: 'Pick one word or "None of these".',
					errorNe: 'एउटा शब्द छान्नुहोस् वा "यीमध्ये कुनै होइन" थिच्नुहोस्।'
				};
			}
			return { ok: true, payload: { input, offered, chosen } };
		}

		case 'sentence_improvement': {
			const original = cleanText(parsed.original);
			const improved = cleanText(draft.text);
			if (!original) {
				return {
					ok: false,
					errorEn: 'Write the sentence to fix first.',
					errorNe: 'पहिले मिलाउनुपर्ने वाक्य लेख्नुहोस्।'
				};
			}
			if (!improved || Array.from(improved).length < 3) {
				return {
					ok: false,
					errorEn: 'Write the fixed Nepali sentence first.',
					errorNe: 'पहिले मिलाइएको नेपाली वाक्य लेख्नुहोस्।'
				};
			}
			if (!hasDevanagari(improved)) {
				return {
					ok: false,
					errorEn: 'Please write the sentence in Nepali letters.',
					errorNe: 'कृपया वाक्य नेपाली अक्षरमा लेख्नुहोस्।'
				};
			}
			if (improved === original) {
				return {
					ok: false,
					errorEn: 'Change the sentence to make it better.',
					errorNe: 'वाक्य सुधार्न केही बदल्नुहोस्।'
				};
			}
			const categories = Array.from(
				new Set(draft.categories.filter((cat) => VALID_SENTENCE_CATEGORY_IDS.has(cat)))
			);
			return { ok: true, payload: { original, improved, categories } };
		}

		case 'vocabulary_verify': {
			const word = cleanText(parsed.word);
			if (!word || !hasDevanagari(word)) {
				return {
					ok: false,
					errorEn: 'Write the Nepali word first.',
					errorNe: 'पहिले नेपाली शब्द लेख्नुहोस्।'
				};
			}
			if (!draft.verdict) {
				return {
					ok: false,
					errorEn: 'Pick one choice first.',
					errorNe: 'पहिले एउटा विकल्प छान्नुहोस्।'
				};
			}
			const payload: Record<string, unknown> = { word, verdict: draft.verdict };
			if (draft.verdict === 'misspelling') {
				const correction = cleanText(draft.correction);
				if (!correction || !hasDevanagari(correction)) {
					return {
						ok: false,
						errorEn: 'Write the right Nepali spelling.',
						errorNe: 'सही नेपाली हिज्जे लेख्नुहोस्।'
					};
				}
				payload.correction = correction;
			}
			if (draft.verdict === 'regional') {
				const region = draft.region.trim();
				if (!region || !REGION_IDS.has(region)) {
					return {
						ok: false,
						errorEn: 'Pick where this word is used.',
						errorNe: 'यो शब्द बोलिने ठाउँ छान्नुहोस्।'
					};
				}
				payload.region = region;
			}
			return { ok: true, payload };
		}
	}
}

export function buildSubmissionInput(params: {
	mode: TextMode;
	task: GameTask;
	payload: Record<string, unknown>;
	cc0Consent: boolean;
	/** The engine this site runs, recorded when the task does not name one. */
	engineVersion?: string;
	turnstileToken?: string;
}): SubmissionInput {
	const input: SubmissionInput = {
		mode: params.mode,
		payload: params.payload,
		cc0Consent: params.cc0Consent,
		consentTextVersion: CONSENT_TEXT_VERSION,
		clientBuild: CLIENT_BUILD
	};

	if (!params.task.isStarter && params.task.id) {
		input.taskId = params.task.id;
	}
	if (params.task.variety && REGION_IDS.has(params.task.variety)) {
		input.variety = params.task.variety;
	}
	const engineVersion = params.task.engineVersion || params.engineVersion;
	if (engineVersion) {
		input.engineVersion = engineVersion.slice(0, 40);
	}
	if (params.task.datasetVersion) {
		input.datasetVersion = params.task.datasetVersion;
	}
	if (params.turnstileToken) {
		input.turnstileToken = params.turnstileToken;
	}
	return input;
}

export function formatSubmissionFeedback(
	locale: Locale,
	result: { merged: boolean; pointsPending: number; isPractice?: boolean }
): string {
	if (result.isPractice) {
		return locale === 'ne'
			? 'राम्रो! अभ्यास मात्र हो, केही पठाइएन।'
			: 'Nice! Practice only, nothing was sent.';
	}
	if (result.merged) {
		return locale === 'ne'
			? 'धन्यवाद! अरूले पनि यही उत्तर दिएका थिए।'
			: 'Thanks! Others gave the same answer.';
	}
	if (result.pointsPending > 0) {
		return locale === 'ne'
			? `पठाइयो! +${result.pointsPending} अङ्क प्रतीक्षामा।`
			: `Sent! +${result.pointsPending} points waiting.`;
	}
	return locale === 'ne'
		? 'धन्यवाद! तपाईंको उत्तर पठाइयो।'
		: 'Thanks! Your answer was sent.';
}
