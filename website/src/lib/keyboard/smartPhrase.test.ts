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
	MAX_SHORTCUT_CHARS,
	STORAGE_KEY,
	SmartPhraseStore,
	matchPhrase,
	searchPhrases,
	type SmartPhraseDraft,
	type SmartPhraseResult
} from './smartPhrase';

class FakeStorage {
	items = new Map<string, string>();
	full = false;
	getItem = (key: string) => this.items.get(key) ?? null;
	setItem = (key: string, value: string) => {
		if (this.full) throw new Error('QuotaExceededError');
		this.items.set(key, value);
	};
}

const draft = (text: string, romanShortcut = '', nepaliShortcut = ''): SmartPhraseDraft => ({
	text,
	romanShortcut,
	nepaliShortcut
});
const errorOf = (result: SmartPhraseResult) => ('error' in result ? result.error.kind : null);

function open(storage = new FakeStorage()) {
	const store = new SmartPhraseStore(() => storage as unknown as Storage);
	store.load();
	return { store, storage };
}

describe('saving', () => {
	it('keeps the text exactly and is there again after a reload', () => {
		const { store, storage } = open();
		const text = '  म घरमा छु।\n\n🙏 ok ';
		expect(errorOf(store.save(draft(text, ' Mgc ', 'मघछ')))).toBeNull();
		const again = open(storage).store.phrases;
		expect(again).toEqual([{ id: 1, text, romanShortcut: 'Mgc', nepaliShortcut: 'मघछ' }]);
	});

	it('refuses what cannot work and changes nothing', () => {
		const { store } = open();
		store.save(draft('first', 'ias'));
		expect(errorOf(store.save(draft('  ', 'a')))).toBe('emptyText');
		expect(errorOf(store.save(draft('x')))).toBe('noShortcut');
		expect(errorOf(store.save(draft('x', 'a b')))).toBe('shortcutHasSpace');
		expect(errorOf(store.save(draft('x', 'a'.repeat(MAX_SHORTCUT_CHARS + 1))))).toBe('shortcutTooLong');
		expect(errorOf(store.save(draft('x', 'IAS')))).toBe('shortcutTaken');
		expect(errorOf(store.save(draft('x', 'b'), 99))).toBe('notFound');
		expect(store.phrases.map((p) => p.text)).toEqual(['first']);
	});

	it('edits in place, and lets a phrase keep its own shortcut', () => {
		const { store } = open();
		store.save(draft('one', 'a'));
		store.save(draft('two', 'b'));
		expect(errorOf(store.save(draft('ONE', 'a'), 1))).toBeNull();
		expect(store.phrases.map((p) => p.text)).toEqual(['two', 'ONE']);
	});

	it('deletes and puts back at the same place, unless the shortcut was given away', () => {
		const { store } = open();
		for (const s of ['a', 'b', 'c']) store.save(draft(s, s));
		const gone = store.delete(2)!;
		expect(errorOf(store.restore(gone))).toBeNull();
		expect(store.phrases.map((p) => p.text)).toEqual(['c', 'b', 'a']);
		store.delete(2);
		store.save(draft('new', 'b'));
		expect(errorOf(store.restore(gone))).toBe('shortcutTaken');
	});

	it('does not lose a phrase that another tab saved', () => {
		const storage = new FakeStorage();
		const [one, two] = [open(storage).store, open(storage).store];
		one.save(draft('from one', 'a'));
		two.save(draft('from two', 'b'));
		expect(open(storage).store.phrases.map((p) => p.text)).toEqual(['from two', 'from one']);
	});

	it('says so when the browser has no room, and shows nothing unsaved', () => {
		const { store, storage } = open();
		storage.full = true;
		expect(errorOf(store.save(draft('x', 'a')))).toBe('notSaved');
		expect(store.phrases).toEqual([]);
	});

	it('keeps a copy of data it cannot read', () => {
		const storage = new FakeStorage();
		storage.setItem(STORAGE_KEY, '{"phrases":[{"id":"x"}]}');
		const { store } = open(storage);
		store.save(draft('x', 'a'));
		expect(storage.getItem(`${STORAGE_KEY}.damaged`)).toContain('"id":"x"');
	});
});

describe('finding', () => {
	const { store } = open();
	store.save(draft('म अहिले सुत्दैछु', 'ias', 'मसछ'));
	store.save(draft('Kathmandu, Nepal', '/home'));
	const typed = (before: string, after = '') => matchPhrase(store.phrases, before, after)?.typed ?? null;

	it('offers a phrase for its shortcut before the cursor, in any case', () => {
		expect(typed('ias')).toBe('ias');
		expect(typed('hello IAS')).toBe('IAS');
		expect(typed('नमस्ते मसछ')).toBe('मसछ');
		expect(typed('(ias')).toBe('ias');
		expect(typed('go /home', ' now')).toBe('/home');
	});

	it('stays quiet inside words, after a space and for other words', () => {
		for (const text of ['ias ', 'iasx', 'bias', 'ia', '']) expect(typed(text), text).toBeNull();
		expect(typed('ias', 'x')).toBeNull();
		expect(typed('मसछ', 'ु')).toBeNull();
	});

	it('searches shortcuts first, then texts, also by the Nepali reading', () => {
		const texts = (...queries: string[]) => searchPhrases(store.phrases, queries).map((p) => p.id);
		expect(texts('')).toEqual([2, 1]);
		expect(texts('ia')).toEqual([1]);
		expect(texts('nepal')).toEqual([2]);
		expect(texts('ahile', 'अहिले')).toEqual([1]);
		expect(texts('zzz')).toEqual([]);
	});
});
