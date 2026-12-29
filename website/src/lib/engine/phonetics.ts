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
 * Clean-room Devanagari normalization and phonetic key utilities for
 * Akshar's browser Romanized Nepali playground.
 */

export const VIRAMA = '\u094D';
export const NUKTA = '\u093C';
export const ZWJ = '\u200D';
export const ZWNJ = '\u200C';
export const ANUSVARA = '\u0902';
export const CHANDRABINDU = '\u0901';
export const VOWEL_SIGN_VOCALIC_R = '\u0943';

const EMAIL_RE = /^[^@\s]+@[^@\s]+\.[^@\s]+$/;
const DOMAIN_RE = /^[A-Za-z0-9-]+(\.[A-Za-z0-9-]+)+(\/\S*)?$/;

const CONSONANT_MAP: Record<string, string> = {
	'\u0915': 'k',
	'\u0916': 'kh',
	'\u0917': 'g',
	'\u0918': 'gh',
	'\u0919': 'ng',
	'\u091A': 'ch',
	'\u091B': 'chh',
	'\u091C': 'j',
	'\u091D': 'jh',
	'\u091E': 'n',
	'\u091F': 't',
	'\u0920': 'th',
	'\u0921': 'd',
	'\u0922': 'dh',
	'\u0923': 'n',
	'\u0924': 't',
	'\u0925': 'th',
	'\u0926': 'd',
	'\u0927': 'dh',
	'\u0928': 'n',
	'\u0929': 'n',
	'\u092A': 'p',
	'\u092B': 'ph',
	'\u092C': 'b',
	'\u092D': 'bh',
	'\u092E': 'm',
	'\u092F': 'y',
	'\u0930': 'r',
	'\u0931': 'r',
	'\u0932': 'l',
	'\u0933': 'l',
	'\u0934': 'l',
	'\u0935': 'w',
	'\u0936': 'sh',
	'\u0937': 'sh',
	'\u0938': 's',
	'\u0939': 'h',
	'\u0958': 'k',
	'\u0959': 'kh',
	'\u095A': 'g',
	'\u095B': 'z',
	'\u095C': 'r',
	'\u095D': 'rh',
	'\u095E': 'f',
	'\u095F': 'y'
};

const MATRA_MAP: Record<string, string> = {
	'\u093E': 'aa',
	'\u093F': 'i',
	'\u0940': 'ii',
	'\u0941': 'u',
	'\u0942': 'uu',
	'\u0943': 'ri',
	'\u0944': 'rii',
	'\u0945': 'e',
	'\u0946': 'e',
	'\u0947': 'e',
	'\u0948': 'ai',
	'\u0949': 'o',
	'\u094A': 'o',
	'\u094B': 'o',
	'\u094C': 'au'
};

const INDEPENDENT_VOWEL_MAP: Record<string, string> = {
	'\u0905': 'a',
	'\u0906': 'aa',
	'\u0907': 'i',
	'\u0908': 'ii',
	'\u0909': 'u',
	'\u090A': 'uu',
	'\u090B': 'ri',
	'\u090D': 'e',
	'\u090E': 'e',
	'\u090F': 'e',
	'\u0910': 'ai',
	'\u0911': 'o',
	'\u0912': 'o',
	'\u0913': 'o',
	'\u0914': 'au',
	'\u0950': 'om'
};

const LOOSE_RULES: Array<[string, string]> = [
	['chh', 'c'],
	['ch', 'c'],
	['ksh', 'ks'],
	['x', 'ks'],
	['sh', 's'],
	['ph', 'p'],
	['f', 'p'],
	['kh', 'k'],
	['gh', 'g'],
	['jh', 'j'],
	['th', 't'],
	['dh', 'd'],
	['bh', 'b'],
	['rh', 'r'],
	['w', 'b'],
	['v', 'b'],
	['q', 'k'],
	['z', 'j'],
	['jn', 'gy'],
	['ee', 'i'],
	['oo', 'u'],
	['ou', 'au']
];

export function isDevanagariChar(ch: string): boolean {
	if (!ch) return false;
	const code = ch.charCodeAt(0);
	return (code >= 0x0900 && code <= 0x097f) || (code >= 0xa8e0 && code <= 0xa8ff);
}

export function isDevanagariConsonant(ch: string): boolean {
	return Object.prototype.hasOwnProperty.call(CONSONANT_MAP, ch);
}

export function isDependentVowel(ch: string): boolean {
	return Object.prototype.hasOwnProperty.call(MATRA_MAP, ch);
}

export function isJoiner(ch: string): boolean {
	return ch === ZWJ || ch === ZWNJ;
}

export function normalizeDevanagari(text: string): string {
	// NFC canonicalization + collapse accidental double virama.
	return text.normalize('NFC').replace(/\u094D{2,}/g, VIRAMA);
}

export function isBypassedToken(token: string): boolean {
	const t = token.trim();
	if (!t) return true;
	if (t[0] === '@' || t[0] === '#') return true;
	if (t.includes('://') || t.toLowerCase().startsWith('www.')) return true;
	if (EMAIL_RE.test(t) || DOMAIN_RE.test(t)) return true;
	if (/\d/.test(t)) return true;
	if (t.includes('_')) return true;
	return !/^[A-Za-z]+$/.test(t);
}

export function romanizeDevanagari(devanagari: string): string {
	const s = normalizeDevanagari(devanagari);
	let out = '';
	let i = 0;

	while (i < s.length) {
		const c = s[i];
		if (isDevanagariConsonant(c)) {
			if (c === '\u091C' && i + 2 < s.length && s[i + 1] === VIRAMA && s[i + 2] === '\u091E') {
				out += 'gy';
				i += 3;
			} else {
				out += CONSONANT_MAP[c];
				i += 1;
				if (i < s.length && s[i] === NUKTA) {
					i += 1;
				}
			}

			if (i < s.length && s[i] === VIRAMA) {
				i += 1;
				while (i < s.length && isJoiner(s[i])) i += 1;
			} else if (i < s.length && isDependentVowel(s[i])) {
				out += MATRA_MAP[s[i]];
				i += 1;
			} else {
				out += 'a';
			}
			continue;
		}

		if (c === ANUSVARA || c === CHANDRABINDU) {
			out += 'n';
		} else if (c === '\u0903') {
			out += 'h';
		} else if (isDependentVowel(c)) {
			out += MATRA_MAP[c];
		} else if (c === NUKTA || c === VIRAMA || isJoiner(c)) {
			// skip
		} else if (Object.prototype.hasOwnProperty.call(INDEPENDENT_VOWEL_MAP, c)) {
			out += INDEPENDENT_VOWEL_MAP[c];
		} else if (c >= '\u0966' && c <= '\u096F') {
			out += String(c.charCodeAt(0) - 0x0966);
		} else if (/[A-Za-z]/.test(c)) {
			out += c.toLowerCase();
		}
		i += 1;
	}

	return out;
}

export function looseKey(latin: string): string {
	let s = latin.toLowerCase().replace(/[^a-z]/g, '');
	for (const [from, to] of LOOSE_RULES) {
		if (s.includes(from)) {
			s = s.split(from).join(to);
		}
	}
	let collapsed = '';
	for (let i = 0; i < s.length; i += 1) {
		if (i === 0 || s[i] !== s[i - 1]) {
			collapsed += s[i];
		}
	}
	if (collapsed.length > 1 && collapsed.endsWith('a')) {
		collapsed = collapsed.slice(0, -1);
	}
	return collapsed;
}

/**
 * Returns one or more phonetic lookup keys for a Romanized query.
 * Handles dual Nepali usage of `x`: everyday chat `x -> छ` (e.g. xa, hunxa, janxu)
 * alongside Sanskrit `x` / `kx -> क्ष` (e.g. xetra, laxmi, parikxa).
 */
export function looseKeysForQuery(latin: string): string[] {
	const lower = latin.toLowerCase().replace(/[^a-z]/g, '');
	if (!lower) return [];

	const keys = new Set<string>();
	const base = looseKey(lower);
	if (base) keys.add(base);

	if (lower.includes('x')) {
		const chatVariant = looseKey(lower.replace(/x/g, 'chh'));
		if (chatVariant) keys.add(chatVariant);

		const sanskritVariant = looseKey(lower.replace(/kx/g, 'ksh').replace(/x/g, 'ksh'));
		if (sanskritVariant) keys.add(sanskritVariant);
	}

	return [...keys];
}

export function skeleton(key: string): string {
	const cons = key.replace(/[aeiou]/g, '');
	return cons.length > 0 ? cons : key;
}

export function levenshtein(a: string, b: string): number {
	if (a === b) return 0;
	if (!a.length) return b.length;
	if (!b.length) return a.length;

	let prev = Array.from({ length: b.length + 1 }, (_, i) => i);
	let cur = new Array<number>(b.length + 1).fill(0);

	for (let i = 1; i <= a.length; i += 1) {
		cur[0] = i;
		for (let j = 1; j <= b.length; j += 1) {
			const cost = a[i - 1] === b[j - 1] ? 0 : 1;
			cur[j] = Math.min(cur[j - 1] + 1, prev[j] + 1, prev[j - 1] + cost);
		}
		const tmp = prev;
		prev = cur;
		cur = tmp;
	}

	return prev[b.length];
}

export function similarity(a: string, b: string): number {
	if (a === b) return 1;
	const maxLen = Math.max(a.length, b.length);
	if (maxLen === 0) return 1;
	return 1 - levenshtein(a, b) / maxLen;
}
