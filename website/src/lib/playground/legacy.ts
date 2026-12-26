/*
 * Copyright (C) 2026 The Akshar Contributors
 * Licensed under the Apache License, Version 2.0
 */

/**
 * Where a Playground answer goes when the Language Lab API is not deployed but the website's own
 * PostgreSQL endpoints are. Only four modes fit those endpoints; nothing is sent here, this module
 * only builds the request the person then submits.
 */
import type { TextMode } from '$lib/client/api';
import { cleanText, hasLatin } from './modes';

export const LEGACY_MODES: ReadonlySet<TextMode> = new Set<TextMode>([
	'transliteration',
	'word_correction',
	'sentence_improvement',
	'vocabulary_verify'
]);

export const LEGACY_SENTENCE_TAGS = [
	{ id: 'everyday', labelEn: 'Everyday', labelNe: 'दैनिक बोलचाल' },
	{ id: 'colloquial', labelEn: 'Colloquial', labelNe: 'अनौपचारिक' },
	{ id: 'formal', labelEn: 'Formal', labelNe: 'औपचारिक' },
	{ id: 'mixed_nepali_english', labelEn: 'Mixed Nepali and English', labelNe: 'नेपाली-अङ्ग्रेजी मिश्रित' },
	{ id: 'geography', labelEn: 'Places and geography', labelNe: 'स्थान र भूगोल' }
] as const;

/** The older endpoints file a sentence by its Romanized form, and a correction by what was typed. */
export function needsRomanizedForm(mode: TextMode, payload: Record<string, unknown>): boolean {
	if (mode === 'sentence_improvement') return true;
	return mode === 'word_correction' && !text(payload.roman);
}

export type LegacyResult =
	| { ok: true; url: '/api/contributions' | '/api/vocabulary'; body: Record<string, unknown> }
	| { ok: false; errorEn: string; errorNe: string };

const text = (value: unknown) => (typeof value === 'string' ? cleanText(value) : '');

const refuse = (errorEn: string, errorNe: string): LegacyResult => ({ ok: false, errorEn, errorNe });

export function buildLegacySubmission(input: {
	mode: TextMode;
	/** As built by buildSubmissionPayload. */
	payload: Record<string, unknown>;
	romanizedForm?: string;
	sentenceTag?: string;
	turnstileToken?: string;
}): LegacyResult {
	const { mode, payload } = input;
	const shared = {
		cc0Consent: true,
		isAnonymous: true,
		...(input.turnstileToken ? { turnstileToken: input.turnstileToken } : {})
	};
	const contribution = (body: Record<string, unknown>): LegacyResult => ({
		ok: true,
		url: '/api/contributions',
		body: { ...body, ...shared }
	});

	if (mode === 'transliteration') {
		return contribution({
			kind: 'transliteration',
			romanizedInput: text(payload.roman),
			devanagariText: text(payload.devanagari)
		});
	}

	const roman = text(payload.roman) || cleanText(input.romanizedForm ?? '');
	if ((mode === 'word_correction' || mode === 'sentence_improvement') && !hasLatin(roman)) {
		return refuse(
			'Also write it in Romanized letters: the current server files it by that.',
			'रोमन अक्षरमा पनि लेख्नुहोस्: हालको सर्भरले त्यसैका आधारमा दर्ता गर्छ।'
		);
	}
	if (mode === 'word_correction') {
		return contribution({
			kind: 'transliteration',
			romanizedInput: roman,
			devanagariText: text(payload.corrected),
			contextNote: `Observed: ${text(payload.observed)}`.slice(0, 400)
		});
	}
	if (mode === 'sentence_improvement') {
		return contribution({
			kind: 'sentence',
			romanizedInput: roman,
			devanagariText: text(payload.improved),
			sentenceTag: input.sentenceTag || 'everyday',
			contextNote: `Original: ${text(payload.original)}`.slice(0, 400)
		});
	}

	if (mode === 'vocabulary_verify') {
		const word = text(payload.word);
		if (payload.verdict === 'valid') {
			return contribution({ kind: 'dictionary', devanagariText: word });
		}
		if (payload.verdict === 'misspelling') {
			const correct = text(payload.correction);
			if (!correct) {
				return refuse('Write the correct spelling.', 'सही हिज्जे लेख्नुहोस्।');
			}
			return {
				ok: true,
				url: '/api/vocabulary',
				body: { task: 'spelling_report', word, candidates: [correct], ...shared }
			};
		}
		if (payload.verdict === 'regional') {
			const region = text(payload.region);
			if (!region || region === 'other') {
				return refuse('Choose a listed region or variety.', 'सूचीबाट क्षेत्र वा भाषिका छान्नुहोस्।');
			}
			return { ok: true, url: '/api/vocabulary', body: { task: 'regional', word, region, ...shared } };
		}
		return refuse(
			'"Not a word" answers can only be recorded by the Language Lab API.',
			'"शब्द होइन" भन्ने उत्तर भाषा ल्याब API ले मात्र दर्ता गर्न सक्छ।'
		);
	}

	return refuse(
		'This mode needs the Language Lab API.',
		'यो विधाका लागि भाषा ल्याब API चाहिन्छ।'
	);
}
