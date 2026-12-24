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

/**
 * Word-level Devanagari rules for Akshar Lab.
 *
 * These mirror the rules the dictionary build applies to vocabulary
 * (`tools/dict-pipeline/process_vocabulary.py`: `normalize_entry`, `validate_devanagari_token`)
 * so that the Lab does not accept a spelling the engine would refuse. Keep them in step when the
 * pipeline rules change.
 */

/** Longest single word, in code units (the engine's `NepaliVerbForms` bound). */
export const MAX_WORD_LENGTH = 40;
/** Longest headword or phrase, matching the Lab's existing dictionary limit. */
export const MAX_PHRASE_LENGTH = 80;

const ZWNJ = '\u200C';
const ZWJ = '\u200D';
const HALANTA = 0x094d;
const NUKTA = 0x093c;
const LETTER_A = 0x0905;

const FAKE_VOWELS: ReadonlyArray<readonly [string, string]> = [
	['\u0905\u093E', '\u0906'],
	['\u0905\u094B', '\u0913'],
	['\u0905\u094C', '\u0914'],
	['\u0905\u0947', '\u090F'],
	['\u0905\u0948', '\u0910'],
	['\u090F\u0947', '\u0910']
];

const between = (cp: number, lo: number, hi: number) => cp >= lo && cp <= hi;
const isConsonant = (cp: number) =>
	between(cp, 0x0915, 0x0939) || between(cp, 0x0958, 0x095f) || between(cp, 0x0979, 0x097f);
const isLetter = (cp: number) =>
	isConsonant(cp) ||
	between(cp, 0x0904, 0x0914) ||
	cp === 0x0960 ||
	cp === 0x0961 ||
	between(cp, 0x0972, 0x0977) ||
	cp === 0x0950;
const isMatra = (cp: number) =>
	cp === 0x093a ||
	cp === 0x093b ||
	between(cp, 0x093e, 0x094c) ||
	cp === 0x094e ||
	cp === 0x094f ||
	between(cp, 0x0955, 0x0957) ||
	cp === 0x0962 ||
	cp === 0x0963;
const isSign = (cp: number) => between(cp, 0x0900, 0x0903);
const isVedic = (cp: number) => between(cp, 0x0951, 0x0954) || between(cp, 0xa8e0, 0xa8f1);
const isCombining = (cp: number) =>
	isSign(cp) || cp === NUKTA || isMatra(cp) || cp === HALANTA || isVedic(cp);
const isDigit = (cp: number) => between(cp, 0x30, 0x39) || between(cp, 0x0966, 0x096f);

const markRank = (ch: string) => {
	const cp = ch.charCodeAt(0);
	if (cp === NUKTA) return 0;
	if (cp === HALANTA || isMatra(cp)) return 1;
	if (isSign(cp)) return 2;
	if (isVedic(cp)) return 3;
	return 1;
};

function reorderMarks(text: string): string {
	const chars = [...text];
	let i = 0;
	while (i < chars.length) {
		if (!isCombining(chars[i].charCodeAt(0))) {
			i += 1;
			continue;
		}
		let j = i;
		while (j < chars.length && isCombining(chars[j].charCodeAt(0))) j += 1;
		if (j - i > 1) {
			const run = chars.slice(i, j).sort((a, b) => markRank(a) - markRank(b));
			chars.splice(i, run.length, ...run);
		}
		i = j;
	}
	return chars.join('');
}

/** Keeps a joiner only when it is inside a word and next to a halanta (eyelash-ra stays). */
function cleanJoiners(token: string): string {
	if (!token.includes(ZWJ) && !token.includes(ZWNJ)) return token;
	const collapsed = [...token].filter(
		(ch, i, all) => !((ch === ZWJ || ch === ZWNJ) && (all[i - 1] === ZWJ || all[i - 1] === ZWNJ))
	);
	return collapsed
		.filter((ch, i) => {
			if (ch !== ZWJ && ch !== ZWNJ) return true;
			if (i === 0 || i === collapsed.length - 1) return false;
			return (
				collapsed[i - 1].charCodeAt(0) === HALANTA || collapsed[i + 1].charCodeAt(0) === HALANTA
			);
		})
		.join('');
}

/** Canonical form of a word or phrase, as the dictionary pipeline would store it. */
export function normalizeNepali(raw: string): string {
	let text = String(raw ?? '')
		.replace(/[\uFEFF\u200B\u00AD]/g, '')
		.replace(/\s+/g, ' ')
		.trim()
		.normalize('NFC');
	for (const [bad, good] of FAKE_VOWELS) text = text.replaceAll(bad, good);
	if (/[\u0900-\u097F]/.test(text)) {
		text = text.replaceAll('\u2013', '-').replaceAll(':', '\u0903');
		text = reorderMarks(text);
	}
	return text
		.split(' ')
		.map((word) => word.split('-').map(cleanJoiners).join('-'))
		.join(' ');
}

/** `null` when the single word is well formed, otherwise the pipeline's rejection reason. */
export function checkToken(token: string): string | null {
	if (!token) return 'empty';
	if (token.length > MAX_WORD_LENGTH) return 'too_long';
	const cps = [...token].map((ch) => ch.codePointAt(0) as number);
	let hasLetter = false;
	let prev = -1;
	for (let i = 0; i < cps.length; i += 1) {
		const cp = cps[i];
		if (isDigit(cp)) return 'contains_digit';
		if (cp === 0x200c || cp === 0x200d) {
			if (i === 0 || i === cps.length - 1) return 'dangling_joiner';
			if (cps[i - 1] !== HALANTA && cps[i + 1] !== HALANTA) return 'dangling_joiner';
			prev = cp;
			continue;
		}
		if (between(cp, 0x0964, 0x0965) || cp === 0x0970 || cp === 0x0971) return 'contains_punctuation';
		if (!between(cp, 0x0900, 0x097f)) return 'non_devanagari';
		if (isLetter(cp)) hasLetter = true;
		if (i === 0 && (isMatra(cp) || isSign(cp) || isVedic(cp) || cp === HALANTA || cp === NUKTA || cp === 0x093d)) {
			return 'leading_combining_mark';
		}
		if (cp === HALANTA) {
			if (prev === HALANTA) return 'double_halant';
			if (isMatra(prev)) return 'matra_plus_halant';
			if (!isConsonant(prev) && prev !== NUKTA && prev !== LETTER_A) return 'invalid_halant_sequence';
		} else if (isMatra(cp)) {
			if (prev === HALANTA) return 'halant_plus_matra';
			if (!isConsonant(prev) && prev !== NUKTA) return 'invalid_matra_sequence';
		} else if (cp === NUKTA && !isConsonant(prev)) {
			return 'invalid_nukta_sequence';
		}
		prev = cp;
	}
	return hasLetter ? null : 'no_devanagari_letter';
}

/** Strict check for a normalized word, hyphen compound or space-separated phrase. */
export function checkNepaliEntry(entry: string): string | null {
	if (!entry) return 'empty';
	if (entry.length > MAX_PHRASE_LENGTH) return 'too_long';
	for (const word of entry.split(' ')) {
		for (const part of word.split('-')) {
			const reason = checkToken(part);
			if (reason) return reason;
		}
	}
	return null;
}

/**
 * Lenient check for text that is itself under judgement (a reported misspelling or an imported
 * queue item): it may be badly formed, but it must be Devanagari and of word length.
 */
export function checkJudgedText(entry: string): string | null {
	if (!entry) return 'empty';
	if (entry.length > MAX_PHRASE_LENGTH) return 'too_long';
	if (!/^[\u0900-\u097F\uA8E0-\uA8FF\u200C\u200D -]+$/.test(entry)) return 'non_devanagari';
	if (/[\u0964-\u096F]/.test(entry)) return 'contains_punctuation_or_digit';
	return null;
}

/**
 * Key under which spellings that Nepali writers commonly confuse collide: joiners, hyphens and
 * spaces, chandrabindu and anusvara, short and long i and u, ब and व, and the three sibilants.
 * Used only to flag near-duplicates for a person to look at; never to merge or block them.
 */
export function nearDuplicateKey(entry: string): string {
	return normalizeNepali(entry)
		.replace(/[\u200C\u200D -]/g, '')
		.replaceAll('\u0901', '\u0902')
		.replaceAll('\u0940', '\u093F')
		.replaceAll('\u0942', '\u0941')
		.replaceAll('\u0908', '\u0907')
		.replaceAll('\u090A', '\u0909')
		.replaceAll('\u0935', '\u092C')
		.replace(/[\u0936\u0937]/g, '\u0938');
}
