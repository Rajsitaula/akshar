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
 * Smart Phrases of the web keyboard: texts the visitor saved with a Nepali shortcut, a Roman
 * shortcut or both. The rules are those of `ime/smartphrase` in the Android app.
 *
 * They are kept in this browser only and are never sent anywhere.
 */

export interface SmartPhrase {
	id: number;
	/** Inserted exactly as saved. */
	text: string;
	nepaliShortcut: string | null;
	romanShortcut: string | null;
}

export interface SmartPhraseDraft {
	text: string;
	nepaliShortcut: string;
	romanShortcut: string;
}

export type SmartPhraseField = 'text' | 'nepaliShortcut' | 'romanShortcut';

export type SmartPhraseError =
	| { kind: 'emptyText' | 'textTooLong'; field: 'text' }
	| { kind: 'shortcutHasSpace' | 'shortcutTooLong'; field: SmartPhraseField }
	| { kind: 'shortcutTaken'; field: SmartPhraseField; owner: SmartPhrase }
	| { kind: 'noShortcut' | 'tooMany' | 'notSaved' | 'notFound'; field: null };

export type SmartPhraseResult = { phrase: SmartPhrase } | { error: SmartPhraseError };

/** `typed` is the text before the cursor that the phrase replaces, exactly as it stands there. */
export interface SmartPhraseMatch {
	phrase: SmartPhrase;
	typed: string;
}

export const MAX_TEXT_CHARS = 10_000;
export const MAX_SHORTCUT_CHARS = 32;
export const MAX_PHRASES = 2_000;
export const STORAGE_KEY = 'akshar_smart_phrases_v1';

const JOINERS = /[\u200C\u200D]/g;
const WORD_START = /^[\p{L}\p{Nd}\p{Mn}\p{Mc}\u200C\u200D]/u;

/** The form under which a shortcut is looked up: NFC, no joiners, no difference in case. */
export function shortcutKey(shortcut: string): string {
	return shortcut.replace(JOINERS, '').normalize('NFC').toLowerCase();
}

function cleanShortcut(shortcut: string): string | null {
	const clean = shortcut.trim().normalize('NFC');
	return shortcutKey(clean) ? clean : null;
}

function shortcutsOf(phrase: SmartPhrase): string[] {
	return [phrase.nepaliShortcut, phrase.romanShortcut].filter((s): s is string => s !== null);
}

function byShortcut(phrases: readonly SmartPhrase[], shortcut: string): SmartPhrase | undefined {
	const key = shortcutKey(shortcut);
	return key ? phrases.find((p) => shortcutsOf(p).some((s) => shortcutKey(s) === key)) : undefined;
}

/** The first problem of `draft` on its own, without looking at other phrases. */
function check(draft: SmartPhraseDraft): SmartPhraseError | null {
	if (!draft.text.trim()) return { kind: 'emptyText', field: 'text' };
	if (draft.text.length > MAX_TEXT_CHARS) return { kind: 'textTooLong', field: 'text' };
	let any = false;
	for (const field of ['nepaliShortcut', 'romanShortcut'] as const) {
		const shortcut = cleanShortcut(draft[field]);
		if (shortcut === null) continue;
		any = true;
		if (/\s/.test(shortcut)) return { kind: 'shortcutHasSpace', field };
		if (shortcut.length > MAX_SHORTCUT_CHARS) return { kind: 'shortcutTooLong', field };
	}
	return any ? null : { kind: 'noShortcut', field: null };
}

/**
 * The phrase whose shortcut stands directly before the cursor. The whole run up to the last white
 * space is tried first, so `/home` works as a shortcut, then the word being typed, so `(ias` offers
 * the phrase of `ias` and keeps the bracket. Nothing matches while the cursor is inside a word.
 */
export function matchPhrase(
	phrases: readonly SmartPhrase[],
	before: string,
	after: string
): SmartPhraseMatch | null {
	if (phrases.length === 0 || WORD_START.test(after)) return null;
	const run = /\S+$/.exec(before.slice(-MAX_SHORTCUT_CHARS * 2 - 1))?.[0] ?? '';
	const word = /[\p{L}\p{Nd}\p{M}\u200C\u200D]+$/u.exec(run)?.[0] ?? '';
	for (const typed of [run, word]) {
		if (!typed || typed.length > MAX_SHORTCUT_CHARS * 2) continue;
		const phrase = byShortcut(phrases, typed);
		if (phrase) return { phrase, typed };
	}
	return null;
}

/**
 * Phrases whose text or shortcut contains one of the `queries` (the search as typed, then its
 * Nepali reading). Shortcuts that start with it come first.
 */
export function searchPhrases(phrases: readonly SmartPhrase[], queries: readonly string[]): SmartPhrase[] {
	const keys = queries.map((q) => shortcutKey(q.trim())).filter(Boolean);
	if (keys.length === 0) return [...phrases];
	const found = new Set<SmartPhrase>();
	for (const key of keys) {
		for (const p of phrases) if (shortcutsOf(p).some((s) => shortcutKey(s).startsWith(key))) found.add(p);
		for (const p of phrases) {
			if ([p.text, ...shortcutsOf(p)].some((s) => shortcutKey(s).includes(key))) found.add(p);
		}
	}
	return [...found];
}

function isPhrase(value: unknown): value is SmartPhrase {
	const p = value as SmartPhrase | null;
	const shortcut = (s: unknown) => s === null || typeof s === 'string';
	return (
		typeof p === 'object' &&
		p !== null &&
		Number.isSafeInteger(p.id) &&
		typeof p.text === 'string' &&
		shortcut(p.nepaliShortcut) &&
		shortcut(p.romanShortcut)
	);
}

/**
 * The saved phrases, newest first. Every change starts from what the browser holds at that moment,
 * so two open tabs do not overwrite each other, and is shown only once it has been written.
 */
export class SmartPhraseStore {
	phrases: readonly SmartPhrase[] = [];
	private nextId = 1;

	constructor(private readonly storage: () => Storage) {}

	load(): void {
		let raw: string | null;
		try {
			raw = this.storage().getItem(STORAGE_KEY);
		} catch {
			return; // The browser blocks storage: nothing is saved, and changes are refused.
		}
		this.phrases = [];
		if (raw === null) return;
		try {
			const saved = JSON.parse(raw) as { nextId: number; phrases: unknown[] };
			if (!Array.isArray(saved.phrases) || !saved.phrases.every(isPhrase)) throw new Error('damaged');
			this.phrases = saved.phrases;
			this.nextId = Math.max(Number(saved.nextId) || 1, ...saved.phrases.map((p) => p.id + 1));
		} catch {
			// Kept under another name, so that the next change does not destroy it.
			try {
				this.storage().setItem(`${STORAGE_KEY}.damaged`, raw);
			} catch {
				// No room for a copy.
			}
		}
	}

	/** Adds `draft`, or replaces the phrase `id` with it. A refused draft changes nothing. */
	save(draft: SmartPhraseDraft, id: number | null = null): SmartPhraseResult {
		const problem = check(draft);
		if (problem) return { error: problem };
		this.load();
		if (id !== null && !this.phrases.some((p) => p.id === id)) return { error: { kind: 'notFound', field: null } };
		if (id === null && this.phrases.length >= MAX_PHRASES) return { error: { kind: 'tooMany', field: null } };
		const phrase: SmartPhrase = {
			id: id ?? this.nextId,
			text: draft.text,
			nepaliShortcut: cleanShortcut(draft.nepaliShortcut),
			romanShortcut: cleanShortcut(draft.romanShortcut)
		};
		return this.put(
			phrase,
			id === null ? [phrase, ...this.phrases] : this.phrases.map((p) => (p.id === id ? phrase : p))
		);
	}

	/** Returns the deleted phrase, which `restore` can put back. */
	delete(id: number): SmartPhrase | null {
		this.load();
		const phrase = this.phrases.find((p) => p.id === id);
		return phrase && this.write(this.phrases.filter((p) => p !== phrase)) ? phrase : null;
	}

	/** Undoes a deletion. Refused when one of the shortcuts now belongs to another phrase. */
	restore(phrase: SmartPhrase): SmartPhraseResult {
		this.load();
		if (this.phrases.some((p) => p.id === phrase.id)) return { phrase };
		return this.put(phrase, [...this.phrases, phrase].sort((a, b) => b.id - a.id));
	}

	private put(phrase: SmartPhrase, phrases: SmartPhrase[]): SmartPhraseResult {
		for (const field of ['nepaliShortcut', 'romanShortcut'] as const) {
			const owner = byShortcut(this.phrases, phrase[field] ?? '');
			if (owner && owner.id !== phrase.id) return { error: { kind: 'shortcutTaken', field, owner } };
		}
		this.nextId = Math.max(this.nextId, phrase.id + 1);
		return this.write(phrases) ? { phrase } : { error: { kind: 'notSaved', field: null } };
	}

	private write(phrases: SmartPhrase[]): boolean {
		try {
			this.storage().setItem(STORAGE_KEY, JSON.stringify({ version: 1, nextId: this.nextId, phrases }));
		} catch {
			return false;
		}
		this.phrases = phrases;
		return true;
	}
}
