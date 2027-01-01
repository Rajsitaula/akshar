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
		titleEn: 'Transliteration Challenge',
		titleNe: 'रोमनाइज्ड रूपान्तरण चुनौती',
		shortEn: 'Transliteration',
		shortNe: 'रूपान्तरण',
		instructionEn: 'Write the Nepali Unicode Devanagari for this Romanized phrase.',
		instructionNe: 'दिइएको रोमनाइज्ड वाक्यांशलाई नेपाली युनिकोड देवनागरीमा लेख्नुहोस्।',
		noteEn: 'Use natural Nepali spelling. The Devanagari helper below works without a Nepali keyboard.',
		noteNe: 'स्वाभाविक नेपाली हिज्जे प्रयोग गर्नुहोस्। नेपाली किबोर्ड नभए तलको देवनागरी सहयोगी प्रयोग गर्न सक्नुहुन्छ।',
		icon: 'transliteration'
	},
	{
		id: 'reverse_transliteration',
		code: 'B',
		kind: 'text',
		basePoints: 5,
		titleEn: 'Reverse Challenge',
		titleNe: 'उल्टो रूपान्तरण चुनौती',
		shortEn: 'Reverse',
		shortNe: 'रोमन लेखन',
		instructionEn: 'Write how you would type this Nepali text in Romanized Latin letters.',
		instructionNe: 'यो नेपाली पाठ रोमनाइज्ड अङ्ग्रेजी अक्षरमा तपाईं कसरी टाइप गर्नुहुन्छ लेख्नुहोस्।',
		noteEn: 'Reasonable Romanized spelling variants are accepted (for example, chha, cha, or xa).',
		noteNe: 'चलनचल्तीका रोमनाइज्ड हिज्जे भिन्नताहरू स्वीकार गरिन्छन् (जस्तै: chha, cha वा xa)।',
		icon: 'reverse'
	},
	{
		id: 'translation',
		code: 'C',
		kind: 'text',
		basePoints: 10,
		titleEn: 'Translation Challenge',
		titleNe: 'अनुवाद चुनौती',
		shortEn: 'Translation',
		shortNe: 'अनुवाद',
		instructionEn: 'Translate the sentence naturally into the target language.',
		instructionNe: 'दिइएको वाक्यलाई लक्षित भाषामा स्वाभाविक रूपमा अनुवाद गर्नुहोस्।',
		noteEn: 'Multiple valid translations exist. Submissions go through human review rather than matching one fixed answer.',
		noteNe: 'एउटै वाक्यका धेरै सही अनुवाद हुन सक्छन्। सबै योगदान मानव समीक्षाबाट मूल्याङ्कन हुन्छन्, कुनै एक उत्तरसँग मात्र दाँजिँदैन।',
		icon: 'translation'
	},
	{
		id: 'word_correction',
		code: 'D',
		kind: 'text',
		basePoints: 5,
		titleEn: 'Correct the Word',
		titleNe: 'शब्द सच्याउनुहोस्',
		shortEn: 'Correct Word',
		shortNe: 'शब्द सुधार',
		instructionEn: 'Fix the incorrect Nepali transliteration or spelling below.',
		instructionNe: 'तल देखाइएको गलत नेपाली रूपान्तरण वा हिज्जे सच्याएर लेख्नुहोस्।',
		noteEn: 'Enter the clean Nepali Unicode spelling that should replace the observed word.',
		noteNe: 'गलत देखिएको शब्दको सट्टा हुनुपर्ने शुद्ध नेपाली युनिकोड हिज्जे लेख्नुहोस्।',
		icon: 'correction'
	},
	{
		id: 'best_suggestion',
		code: 'E',
		kind: 'text',
		basePoints: 2,
		titleEn: 'Choose the Best Suggestion',
		titleNe: 'उत्कृष्ट सुझाव छान्नुहोस्',
		shortEn: 'Best Suggestion',
		shortNe: 'उत्कृष्ट सुझाव',
		instructionEn: 'Pick the best Nepali output for this typed input, or choose None of these.',
		instructionNe: 'यस इनपुटका लागि सबैभन्दा उपयुक्त नेपाली शब्द छान्नुहोस्, वा कुनै पनि होइन रोज्नुहोस्।',
		noteEn: 'Use arrow keys or tap a card to choose. Select None of these if every option is wrong.',
		noteNe: 'छान्नका लागि कार्ड थिच्नुहोस् वा एरो कुञ्जी चलाउनुहोस्। सबै विकल्प गलत भए "यीमध्ये कुनै होइन" छान्नुहोस्।',
		icon: 'suggestion'
	},
	{
		id: 'sentence_improvement',
		code: 'F',
		kind: 'text',
		basePoints: 10,
		titleEn: 'Sentence Improvement',
		titleNe: 'वाक्य सुधार',
		shortEn: 'Sentence Polish',
		shortNe: 'वाक्य सुधार',
		instructionEn: 'Improve the Nepali sentence and tag the issues you fixed.',
		instructionNe: 'नेपाली वाक्यलाई अझ शुद्ध र स्वाभाविक बनाउनुहोस् र सुधार गरिएका पक्ष छान्नुहोस्।',
		noteEn: 'Fix spelling, grammar, word choice, punctuation, or naturalness while keeping the meaning.',
		noteNe: 'अर्थ नबदलिने गरी हिज्जे, व्याकरण, शब्द छनोट, विरामचिह्न वा स्वाभाविकता सुधार्नुहोस्।',
		icon: 'sentence'
	},
	{
		id: 'vocabulary_verify',
		code: 'G',
		kind: 'text',
		basePoints: 2,
		titleEn: 'Verify Vocabulary',
		titleNe: 'शब्द प्रमाणीकरण',
		shortEn: 'Verify Word',
		shortNe: 'शब्द जाँच',
		instructionEn: 'Review this candidate Nepali word and choose the best classification.',
		instructionNe: 'यो प्रस्तावित नेपाली शब्द जाँच गरी उपयुक्त वर्गीकरण छान्नुहोस्।',
		noteEn: 'Not being in a dictionary never makes a Nepali word invalid. Regional and dialectal words are welcome.',
		noteNe: 'शब्दकोशमा नहुँदैमा कुनै नेपाली शब्द गलत हुँदैन। क्षेत्रीय तथा भाषिकाका शब्दहरू पनि मान्य हुन्छन्।',
		icon: 'vocabulary'
	},
	{
		id: 'voice_prompt',
		code: 'H',
		kind: 'voice',
		basePoints: 8,
		titleEn: 'Voice Recording',
		titleNe: 'आवाज रेकर्डिङ',
		shortEn: 'Voice Recording',
		shortNe: 'आवाज रेकर्डिङ',
		instructionEn: 'Read Nepali sentences aloud or record natural conversational speech right here with explicit audio consent.',
		instructionNe: 'स्पष्ट अडियो सहमतिसहित यहीँ नेपाली वाक्य पढेर वा स्वाभाविक बोली रेकर्ड गरेर योगदान गर्नुहोस्।',
		noteEn: 'Prefer not to speak? Modes A through G remain completely text-based and available right here.',
		noteNe: 'बोल्न नचाहेमा माथिका A देखि G सम्मका सबै पाठ-आधारित अभ्यासहरू यहीँ पूर्ण रूपमा उपलब्ध छन्।',
		icon: 'voice'
	},
	{
		id: 'voice_verify',
		code: 'I',
		kind: 'voice',
		basePoints: 3,
		titleEn: 'Voice Verification',
		titleNe: 'आवाज प्रमाणीकरण',
		shortEn: 'Voice Verify',
		shortNe: 'आवाज प्रमाणीकरण',
		instructionEn: 'Listen to community Nepali recordings and verify whether the spoken audio matches the written transcript.',
		instructionNe: 'सामुदायिक नेपाली आवाज रेकर्डिङ सुन्नुहोस् र बोलिएको आवाज लिखित पाठसँग मिल्छ कि मिल्दैन प्रमाणित गर्नुहोस्।',
		noteEn: 'Reviews are blind and independent. Judge what was actually spoken, not what you think was intended.',
		noteNe: 'समीक्षा स्वतन्त्र र निष्पक्ष हुन्छ। वक्ताले के भन्न खोज्नुभएको होइन, वास्तवमा के बोल्नुभयो सो आधारमा जाँच्नुहोस्।',
		icon: 'voice_verify'
	},
	{
		id: 'roman_nepali_verify',
		code: 'J',
		kind: 'text',
		basePoints: 3,
		titleEn: 'Roman-Nepali Verification',
		titleNe: 'रोमन-नेपाली प्रमाणीकरण',
		shortEn: 'Roman Verify',
		shortNe: 'रोमन जाँच',
		instructionEn: 'Verify Roman-Nepali transliteration pairs, write blind Unicode conversions, contribute mobile Roman spellings, and validate alternatives.',
		instructionNe: 'रोमन-नेपाली लिप्यान्तरण जोडी जाँच्नुहोस्, स्वतन्त्र युनिकोड रूपान्तरण लेख्नुहोस्, मोबाइल रोमन रूप थप्नुहोस् र वैकल्पिक रूप प्रमाणित गर्नुहोस्।',
		noteEn: 'Reviews are blind and independent. Preserve spoken colloquial wording and intended English terms rather than rewriting grammar.',
		noteNe: 'समीक्षा स्वतन्त्र र निष्पक्ष हुन्छ। व्याकरण बदल्नुको सट्टा बोलचालको भाषा र आवश्यक अङ्ग्रेजी शब्द जस्ताको तस्तै राख्नुहोस्।',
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
	{ id: 'word_choice', labelEn: 'Word choice', labelNe: 'शब्द छनोट' },
	{ id: 'punctuation', labelEn: 'Punctuation', labelNe: 'विरामचिह्न' },
	{ id: 'naturalness', labelEn: 'Naturalness', labelNe: 'स्वाभाविकता' }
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
		labelEn: 'Valid',
		labelNe: 'मान्य शब्द',
		hintEn: 'Used in standard or everyday Nepali as written.',
		hintNe: 'लेखिएकै रूपमा सामान्य वा दैनिक नेपालीमा प्रयोग हुन्छ।'
	},
	{
		id: 'regional',
		labelEn: 'Regional / Dialectal',
		labelNe: 'क्षेत्रीय / भाषिका',
		hintEn: 'Valid word used in a specific Nepali region or dialect.',
		hintNe: 'कुनै खास क्षेत्र वा भाषिकामा प्रयोग हुने मान्य नेपाली शब्द।'
	},
	{
		id: 'misspelling',
		labelEn: 'Misspelling',
		labelNe: 'गलत हिज्जे',
		hintEn: 'Real Nepali word, but written with a spelling error.',
		hintNe: 'वास्तविक शब्द हो, तर हिज्जेमा त्रुटि छ।'
	},
	{
		id: 'not_a_word',
		labelEn: 'Not a word',
		labelNe: 'शब्द होइन',
		hintEn: 'Random characters, garbled output, or not a Nepali word.',
		hintNe: 'अर्थहीन अक्षर, बिग्रिएको रूप वा नेपाली शब्द होइन।'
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
					errorEn: 'Prompt Romanized text is missing.',
					errorNe: 'प्रश्नको रोमनाइज्ड पाठ उपलब्ध छैन।'
				};
			}
			if (!devanagari) {
				return {
					ok: false,
					errorEn: 'Write the Nepali Unicode answer before submitting.',
					errorNe: 'पठाउनुअघि नेपाली युनिकोड उत्तर लेख्नुहोस्।'
				};
			}
			if (!hasDevanagari(devanagari)) {
				return {
					ok: false,
					errorEn: 'Please write your answer in Devanagari script.',
					errorNe: 'कृपया आफ्नो उत्तर देवनागरी लिपिमा लेख्नुहोस्।'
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
					errorEn: 'Prompt Nepali text is missing.',
					errorNe: 'प्रश्नको नेपाली पाठ उपलब्ध छैन।'
				};
			}
			if (!roman) {
				return {
					ok: false,
					errorEn: 'Write the Romanized Nepali answer before submitting.',
					errorNe: 'पठाउनुअघि रोमनाइज्ड नेपाली उत्तर लेख्नुहोस्।'
				};
			}
			if (!hasLatin(roman)) {
				return {
					ok: false,
					errorEn: 'Please use Latin letters for the Romanized Nepali answer.',
					errorNe: 'कृपया रोमनाइज्ड उत्तर अङ्ग्रेजी अक्षरमा लेख्नुहोस्।'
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
					errorEn: 'Prompt source sentence is missing.',
					errorNe: 'अनुवाद गर्ने मूल वाक्य उपलब्ध छैन।'
				};
			}
			if (!targetText) {
				return {
					ok: false,
					errorEn: 'Write your translation before submitting.',
					errorNe: 'पठाउनुअघि आफ्नो अनुवाद लेख्नुहोस्।'
				};
			}
			if (sourceLang === 'en' && !hasDevanagari(targetText)) {
				return {
					ok: false,
					errorEn: 'Please write the Nepali translation in Devanagari script.',
					errorNe: 'कृपया नेपाली अनुवाद देवनागरी लिपिमा लेख्नुहोस्।'
				};
			}
			if (sourceLang === 'ne' && !hasLatin(targetText)) {
				return {
					ok: false,
					errorEn: 'Please write the English translation using Latin letters.',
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
					errorEn: 'Prompt observed word is missing.',
					errorNe: 'सुधार्नुपर्ने शब्द उपलब्ध छैन।'
				};
			}
			if (!corrected) {
				return {
					ok: false,
					errorEn: 'Enter the corrected Nepali spelling before submitting.',
					errorNe: 'पठाउनुअघि शुद्ध नेपाली हिज्जे लेख्नुहोस्।'
				};
			}
			if (!hasDevanagari(corrected)) {
				return {
					ok: false,
					errorEn: 'Corrected spelling must be written in Devanagari.',
					errorNe: 'सुधारिएको हिज्जे देवनागरीमा लेख्नुपर्छ।'
				};
			}
			if (corrected === observed) {
				return {
					ok: false,
					errorEn: 'Your correction must differ from the observed word.',
					errorNe: 'सुधारिएको हिज्जे देखाइएको शब्दभन्दा फरक हुनुपर्छ।'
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
					errorEn: 'Prompt suggestions are missing.',
					errorNe: 'सुझाव विकल्पहरू उपलब्ध छैनन्।'
				};
			}
			if (draft.noneFit) {
				return { ok: true, payload: { input, offered, noneFit: true } };
			}
			const chosen = draft.selectedSuggestion ? cleanText(draft.selectedSuggestion) : '';
			if (!chosen || !offered.includes(chosen)) {
				return {
					ok: false,
					errorEn: 'Select one suggestion or choose None of these.',
					errorNe: 'कुनै एक सुझाव छान्नुहोस् वा "यीमध्ये कुनै होइन" रोज्नुहोस्।'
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
					errorEn: 'Prompt sentence is missing.',
					errorNe: 'मूल वाक्य उपलब्ध छैन।'
				};
			}
			if (!improved || Array.from(improved).length < 3) {
				return {
					ok: false,
					errorEn: 'Write the improved Nepali sentence (at least 3 characters).',
					errorNe: 'सुधारिएको नेपाली वाक्य लेख्नुहोस् (कम्तीमा ३ अक्षर)।'
				};
			}
			if (!hasDevanagari(improved)) {
				return {
					ok: false,
					errorEn: 'Improved sentence must be written in Devanagari.',
					errorNe: 'सुधारिएको वाक्य देवनागरीमा लेख्नुपर्छ।'
				};
			}
			if (improved === original) {
				return {
					ok: false,
					errorEn: 'Edit the sentence so it improves on the original.',
					errorNe: 'मूल वाक्यभन्दा सुधारिएको रूप लेख्नुहोस्।'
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
					errorEn: 'Candidate word is missing.',
					errorNe: 'जाँच गर्ने शब्द उपलब्ध छैन।'
				};
			}
			if (!draft.verdict) {
				return {
					ok: false,
					errorEn: 'Select a classification for this word.',
					errorNe: 'यस शब्दका लागि उपयुक्त विकल्प छान्नुहोस्।'
				};
			}
			const payload: Record<string, unknown> = { word, verdict: draft.verdict };
			if (draft.verdict === 'misspelling') {
				const correction = cleanText(draft.correction);
				if (!correction || !hasDevanagari(correction)) {
					return {
						ok: false,
						errorEn: 'Enter the correct Nepali spelling for this misspelling.',
						errorNe: 'गलत हिज्जेका लागि शुद्ध नेपाली रूप लेख्नुहोस्।'
					};
				}
				payload.correction = correction;
			}
			if (draft.verdict === 'regional') {
				const region = draft.region.trim();
				if (!region || !REGION_IDS.has(region)) {
					return {
						ok: false,
						errorEn: 'Choose the region or dialect where this word is used.',
						errorNe: 'यो शब्द प्रयोग हुने क्षेत्र वा भाषिका छान्नुहोस्।'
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
			? 'स्थानीय अभ्यासमा पूरा भयो। वास्तविक योगदान र अङ्कका लागि प्रत्यक्ष भाषा ल्याब API चाहिन्छ।'
			: 'Completed in local practice mode. Connect the live Language Lab API to submit for moderation.';
	}
	if (result.merged) {
		return locale === 'ne'
			? 'पहिले नै रहेको सामुदायिक उत्तरसँग मिलान गरियो। सहमतिका लागि धन्यवाद।'
			: 'Merged with existing community answer. Thanks for confirming.';
	}
	if (result.pointsPending > 0) {
		return locale === 'ne'
			? `समीक्षाका लागि पठाइयो (+${result.pointsPending} प्रतीक्षारत अङ्क)`
			: `Submitted for moderation (+${result.pointsPending} pending points)`;
	}
	return locale === 'ne'
		? 'समीक्षाका लागि पठाइयो। सामुदायिक योगदानका लागि धन्यवाद।'
		: 'Submitted for moderation. Thanks for contributing to open Nepali.';
}
