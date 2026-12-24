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

import crypto from 'node:crypto';
import { checkNepaliEntry, normalizeNepali } from './devanagari';
import type {
	AbuseReason,
	ContributionCreateInput,
	ContributionKind,
	SentenceTag
} from './types';

export const VALID_KINDS: ReadonlySet<ContributionKind> = new Set([
	'transliteration',
	'dictionary',
	'sentence'
]);

export const VALID_SENTENCE_TAGS: ReadonlySet<SentenceTag> = new Set([
	'everyday',
	'colloquial',
	'formal',
	'mixed_nepali_english',
	'geography',
	'standard',
	'mixed-nepali-english',
	'regional',
	'literary'
]);

export const VALID_ABUSE_REASONS: ReadonlySet<AbuseReason> = new Set([
	'spam',
	'pii',
	'abusive',
	'wrong_language',
	'copyright',
	'other'
]);

export interface PiiDetectionResult {
	hasPii: boolean;
	reasons: string[];
}

export interface NormalizedContributionInput {
	kind: ContributionKind;
	romanizedInput: string | null;
	devanagariText: string;
	alternativeSpellings: string[];
	meaningPos: string | null;
	usageExample: string | null;
	sentenceTag: SentenceTag | null;
	contextNote: string | null;
	contributorHandle: string | null;
	isAnonymous: boolean;
	cc0Consent: true;
	contentHash: string;
}

export type ValidationResult =
	| { ok: true; data: NormalizedContributionInput }
	| { ok: false; code: string; errors: string[] };

const CONTROL_CHARS_RE = /[\u0000-\u0008\u000B\u000C\u000E-\u001F\u007F]/;
const DEVANAGARI_RE = /[\u0900-\u097F]/;
const LATIN_WORD_RE = /[A-Za-z]/;
export const HANDLE_RE = /^[A-Za-z0-9][A-Za-z0-9._-]{1,38}$/;

// PII patterns
const EMAIL_PII_RE = /\b[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}\b/i;
const PHONE_NEPAL_RE = /(?:\+977[\s-]?|00977[\s-]?|0)?(?:9[678]\d[\s-]?\d{3}[\s-]?\d{4})\b/;
const PHONE_INTL_RE = /\+\d{1,3}[\s.-]?(?:\(?\d{2,4}\)?[\s.-]?){2,4}\d{2,4}\b/;
const PHONE_GENERIC_RE = /\b\d{3}[\s.-]\d{3}[\s.-]\d{4}\b/;
const CARD_DIGITS_RE = /(?:\d[\s-]?){13,19}/g;
const SECRET_TOKEN_RE =
	/\b(?:password|passwd|pwd|secret|api[_-]?key|access[_-]?token|otp|pin)\s*[:=]\s*\S+/i;
const KNOWN_TOKEN_PREFIX_RE =
	/\b(?:ghp_[A-Za-z0-9]{20,}|github_pat_[A-Za-z0-9_]{20,}|sk-[A-Za-z0-9]{16,}|AKIA[0-9A-Z]{16}|Bearer\s+[A-Za-z0-9._-]{20,}|eyJ[A-Za-z0-9_-]{10,}\.[A-Za-z0-9_-]{10,}\.[A-Za-z0-9_-]{10,})\b/;

// Spam patterns
const REPEATED_CHAR_RE = /(.)\1{7,}/u;
const URL_RE = /https?:\/\/\S+|www\.\S+/gi;

export function normalizeDevanagariText(raw: string): string {
	return raw
		.normalize('NFC')
		.replace(/\u094D{2,}/g, '\u094D')
		.replace(/\s+/g, ' ')
		.trim();
}

export function normalizePlainText(raw: string | null | undefined): string | null {
	if (raw === null || raw === undefined) return null;
	const cleaned = raw.normalize('NFC').replace(/\s+/g, ' ').trim();
	return cleaned.length > 0 ? cleaned : null;
}

export function containsDevanagari(text: string): boolean {
	return DEVANAGARI_RE.test(text);
}

export function detectPii(text: string): PiiDetectionResult {
	const reasons: string[] = [];
	if (!text) return { hasPii: false, reasons };
	// Phone and card numbers are as readable in Nepali digits as in ASCII ones.
	text = text.replace(/[\u0966-\u096F]/g, (digit) => String(digit.charCodeAt(0) - 0x0966));

	if (EMAIL_PII_RE.test(text)) {
		reasons.push('email address');
	}

	if (PHONE_NEPAL_RE.test(text) || PHONE_INTL_RE.test(text) || PHONE_GENERIC_RE.test(text)) {
		reasons.push('phone number');
	}

	const cardMatches = text.match(CARD_DIGITS_RE) ?? [];
	for (const candidate of cardMatches) {
		const digits = candidate.replace(/\D/g, '');
		if (digits.length >= 13 && digits.length <= 19) {
			reasons.push('payment card or long numeric identifier');
			break;
		}
	}

	if (SECRET_TOKEN_RE.test(text) || KNOWN_TOKEN_PREFIX_RE.test(text)) {
		reasons.push('password, secret, or API token');
	}

	return {
		hasPii: reasons.length > 0,
		reasons
	};
}

export function detectSpam(text: string): string | null {
	if (!text) return null;
	if (CONTROL_CHARS_RE.test(text)) {
		return 'Contains unsupported control characters.';
	}
	if (REPEATED_CHAR_RE.test(text)) {
		return 'Contains excessive repeated characters.';
	}
	const urls = text.match(URL_RE) ?? [];
	if (urls.length >= 2) {
		return 'Multiple URLs are not permitted in language submissions.';
	}
	if (urls.length === 1 && text.length < 40) {
		return 'Standalone links are not permitted as linguistic submissions.';
	}
	return null;
}

export function parseAlternativeSpellings(raw: string[] | string | undefined): string[] {
	const items = Array.isArray(raw)
		? raw
		: typeof raw === 'string'
			? raw.split(/[,\n;|]+/)
			: [];

	const seen = new Set<string>();
	const result: string[] = [];
	for (const item of items) {
		const normalized = item.normalize('NFC').replace(/\s+/g, ' ').trim();
		if (!normalized) continue;
		const key = normalized.toLowerCase();
		if (seen.has(key)) continue;
		seen.add(key);
		result.push(normalized);
	}
	return result;
}

export function computeContentHash(params: {
	kind: ContributionKind;
	romanizedInput: string | null;
	devanagariText: string;
	sentenceTag: SentenceTag | null;
}): string {
	const canonical = JSON.stringify({
		kind: params.kind,
		roman: params.romanizedInput ? params.romanizedInput.toLowerCase().trim() : '',
		deva: normalizeDevanagariText(params.devanagariText),
		tag: params.sentenceTag ?? ''
	});
	return crypto.createHash('sha256').update(canonical, 'utf8').digest('hex');
}

export function validateContributionInput(raw: ContributionCreateInput): ValidationResult {
	const errors: string[] = [];

	if (!raw || typeof raw !== 'object') {
		return { ok: false, code: 'invalid_payload', errors: ['Invalid submission payload.'] };
	}

	if (!VALID_KINDS.has(raw.kind)) {
		errors.push('Contribution kind must be transliteration, dictionary, or sentence.');
	}

	if (raw.cc0Consent !== true) {
		errors.push('Explicit CC0-1.0 public domain dedication consent is required.');
	}

	const devanagariText =
		raw.kind === 'dictionary'
			? normalizeNepali(normalizeDevanagariText(String(raw.devanagariText ?? '')))
			: normalizeDevanagariText(String(raw.devanagariText ?? ''));
	const romanizedInput = normalizePlainText(raw.romanizedInput);
	const meaningPos = normalizePlainText(raw.meaningPos);
	const usageExample = normalizePlainText(raw.usageExample);
	const contextNote = normalizePlainText(raw.contextNote);
	const alternativeSpellings = parseAlternativeSpellings(raw.alternativeSpellings);
	const isAnonymous = raw.isAnonymous === true || !normalizePlainText(raw.contributorHandle);
	const contributorHandle = isAnonymous ? null : normalizePlainText(raw.contributorHandle);
	const sentenceTag = raw.sentenceTag ?? null;

	// Devanagari script sanity check
	if (!devanagariText) {
		errors.push('Nepali Devanagari text is required.');
	} else if (!containsDevanagari(devanagariText)) {
		errors.push('Nepali text must include Devanagari characters (e.g. नमस्ते, राम्रो, हुन्छ).');
	}

	// Kind-specific rules
	if (raw.kind === 'transliteration') {
		if (!romanizedInput) {
			errors.push('Romanized Nepali input is required.');
		} else {
			if (romanizedInput.length > 80) {
				errors.push('Romanized input must be 80 characters or fewer.');
			}
			if (!LATIN_WORD_RE.test(romanizedInput)) {
				errors.push('Romanized input must contain Latin letters.');
			}
		}
		if (devanagariText.length > 120) {
			errors.push('Devanagari equivalent must be 120 characters or fewer.');
		}
		if (alternativeSpellings.length > 12) {
			errors.push('Please provide at most 12 alternative Romanized spellings.');
		}
		for (const alt of alternativeSpellings) {
			if (alt.length > 80) {
				errors.push(`Alternative spelling "${alt.slice(0, 24)}..." exceeds 80 characters.`);
			}
		}
	} else if (raw.kind === 'dictionary') {
		if (devanagariText.length > 80) {
			errors.push('Dictionary word must be 80 characters or fewer.');
		} else if (containsDevanagari(devanagariText) && checkNepaliEntry(devanagariText)) {
			errors.push(
				`Dictionary word is not well-formed Nepali (${checkNepaliEntry(devanagariText)?.replaceAll('_', ' ')}). Use Devanagari letters and signs only.`
			);
		}
		if (alternativeSpellings.length > 10) {
			errors.push('Please provide at most 10 alternative spellings.');
		}
		for (const alt of alternativeSpellings) {
			if (alt.length > 80) {
				errors.push(`Alternative spelling "${alt.slice(0, 24)}..." exceeds 80 characters.`);
			}
		}
		if (meaningPos && meaningPos.length > 240) {
			errors.push('Meaning / part-of-speech must be 240 characters or fewer.');
		}
		if (usageExample && usageExample.length > 320) {
			errors.push('Usage example must be 320 characters or fewer.');
		}
		if (sentenceTag && !VALID_SENTENCE_TAGS.has(sentenceTag)) {
			errors.push(
				'Domain tag must be one of: everyday, colloquial, formal, mixed_nepali_english, geography.'
			);
		}
	} else if (raw.kind === 'sentence') {
		if (!romanizedInput || romanizedInput.length < 3) {
			errors.push('Natural Romanized sentence (at least 3 characters) is required.');
		} else if (romanizedInput.length > 400) {
			errors.push('Romanized sentence must be 400 characters or fewer.');
		} else if (!LATIN_WORD_RE.test(romanizedInput)) {
			errors.push('Romanized sentence must contain Latin letters.');
		}
		if (devanagariText.length < 3) {
			errors.push('Nepali Devanagari sentence must be at least 3 characters.');
		} else if (devanagariText.length > 500) {
			errors.push('Nepali Devanagari sentence must be 500 characters or fewer.');
		}
		if (alternativeSpellings.length > 8) {
			errors.push('Please provide at most 8 alternative sentence spellings.');
		}
		for (const alt of alternativeSpellings) {
			if (alt.length > 400) {
				errors.push(`Alternative spelling "${alt.slice(0, 24)}..." exceeds 400 characters.`);
			}
		}
		if (!sentenceTag || !VALID_SENTENCE_TAGS.has(sentenceTag)) {
			errors.push(
				'Domain tag must be one of: everyday, colloquial, formal, mixed_nepali_english, geography.'
			);
		}
	}

	if (contextNote && contextNote.length > 400) {
		errors.push('Context / correction note must be 400 characters or fewer.');
	}

	if (contributorHandle && !HANDLE_RE.test(contributorHandle)) {
		errors.push(
			'Contributor handle must be 2-39 characters using letters, numbers, dots, underscores, or hyphens.'
		);
	}

	// PII & Spam checks across every text field
	const fieldsToScan: Array<[string, string | null]> = [
		['Romanized input', romanizedInput],
		['Devanagari text', devanagariText],
		['Alternative spellings', alternativeSpellings.join(', ') || null],
		['Meaning / part of speech', meaningPos],
		['Usage example', usageExample],
		['Context note', contextNote],
		['Contributor handle', contributorHandle]
	];

	for (const [label, value] of fieldsToScan) {
		if (!value) continue;
		const pii = detectPii(value);
		if (pii.hasPii) {
			return {
				ok: false,
				code: 'pii_detected',
				errors: [
					`Submission blocked for privacy protection: ${label} appears to contain personal or sensitive data (${pii.reasons.join(', ')}). Never submit emails, phone numbers, card numbers, or credentials.`
				]
			};
		}
		const spam = detectSpam(value);
		if (spam) {
			errors.push(`${label}: ${spam}`);
		}
	}

	if (errors.length > 0) {
		return { ok: false, code: 'validation_failed', errors };
	}

	const normalizedSentenceTag =
		raw.kind === 'sentence' || raw.kind === 'dictionary' ? (sentenceTag as SentenceTag | null) : null;
	const contentHash = computeContentHash({
		kind: raw.kind,
		romanizedInput,
		devanagariText,
		sentenceTag: normalizedSentenceTag
	});

	return {
		ok: true,
		data: {
			kind: raw.kind,
			romanizedInput,
			devanagariText,
			alternativeSpellings,
			meaningPos: raw.kind === 'dictionary' ? meaningPos : null,
			usageExample: raw.kind === 'dictionary' ? usageExample : null,
			sentenceTag: normalizedSentenceTag,
			contextNote,
			contributorHandle,
			isAnonymous,
			cc0Consent: true,
			contentHash
		}
	};
}
