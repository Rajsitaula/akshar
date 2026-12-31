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
 * Typing, deleting and retyping Romanized words in the composer, against the real engine. A test
 * decides when the engine answers, because Space may come before the answer.
 */

import { describe, expect, it } from 'vitest';
import { transliterateWord } from '$lib/engine/generated/akshar-core';
import type { Candidate, WordOptions } from '$lib/engine/workerClient';
import { computeDeleteCount } from './engineBridge';
import { RomanComposer } from './romanComposer';

const WORDS = [
	'pokhara', 'bidyalaya', 'sathi', 'khana', 'samaya', 'kitab', 'garchhu', 'hunxa', 'bihan',
	'ramro', 'gyan', 'sarkar', 'aaunuhos', 'kathmandu', 'dherai', 'swasthya'
];

const row = (word: string, context: WordOptions = {}): Candidate[] =>
	transliterateWord(word, context.previousWord, 8, context.beforePreviousWord);

/** What Space gives for a word typed in one go into an empty field. */
const nepali = (word: string) => row(word).find((c) => c.isAutoCommit)?.text ?? word;

/** A text field and an engine behind a worker. `slow`: answers wait for `answerAll`. */
class Field {
	text = '';
	start = 0;
	end = 0;
	slow = false;
	asked: Array<{ word: string; context: WordOptions }> = [];
	private waiting: Array<() => void> = [];
	private newest = 0;
	readonly composer: RomanComposer;

	constructor() {
		const ask = (word: string, context: WordOptions) =>
			new Promise<Candidate[]>((resolve) => {
				this.asked.push({ word, context });
				const answer = () => resolve(row(word, context));
				if (this.slow) this.waiting.push(answer);
				else answer();
			});
		this.composer = new RomanComposer({
			read: () => ({ text: this.text, start: this.start, end: this.end }),
			write: (text, caret) => {
				this.text = text;
				this.start = this.end = caret;
			},
			// As EngineClient does: an answer that a newer question overtook is dropped.
			lookup: async (word, context) => {
				const mine = ++this.newest;
				const answer = await ask(word, context);
				return mine === this.newest ? answer : null;
			},
			resolve: ask,
			deleteCount: (before) => computeDeleteCount(before),
			snapshot: () => {},
			changed: () => {}
		});
	}

	async settle() {
		await new Promise((resolve) => setTimeout(resolve));
	}
	async answerAll() {
		for (const answer of this.waiting.splice(0)) answer();
		await this.settle();
	}
	/** Types letters and spaces, with the engine keeping up unless `slow`. */
	async type(keys: string) {
		for (const key of keys) {
			if (key === ' ') this.space();
			else this.composer.typeLetter(key);
			if (!this.slow) await this.settle();
		}
	}
	space() {
		if (this.composer.commit(true, ' ')) return;
		this.composer.forgetLastCommit();
		this.text = `${this.text.slice(0, this.start)} ${this.text.slice(this.end)}`;
		this.start = this.end = this.start + 1;
	}
	async backspace(times: number) {
		for (let i = 0; i < times; i += 1) {
			this.composer.backspace();
			if (!this.slow) await this.settle();
		}
	}
	async moveTo(start: number, end = start) {
		this.start = start;
		this.end = end;
		this.composer.caretMoved();
		await this.settle();
	}
	/** An edit the browser makes itself, such as Ctrl+Backspace, Delete or Cut. */
	async browserDeletes(from: number, to: number) {
		const before = this.text;
		this.text = before.slice(0, from) + before.slice(to);
		this.start = this.end = from;
		this.composer.nativeEdit(before);
		await this.settle();
	}
}

const cut = (word: string) => Math.max(1, Math.floor(word.length / 2));

describe('Space gives the Nepali word', () => {
	it('uses words that the engine writes in Nepali', () => {
		for (const word of WORDS) expect(nepali(word), word).toMatch(/^[\u0900-\u097F]+$/);
	});

	it.each(WORDS)('%s, typed in one go', async (word) => {
		const field = new Field();
		await field.type(`${word} `);
		expect(field.text).toBe(`${nepali(word)} `);
	});

	it.each(WORDS)('%s, half deleted while composing and typed again', async (word) => {
		const field = new Field();
		await field.type(word);
		await field.backspace(word.length - cut(word));
		await field.type(`${word.slice(cut(word))} `);
		expect(field.text).toBe(`${nepali(word)} `);
	});

	it.each(WORDS)('%s, committed, deleted completely and typed again', async (word) => {
		const field = new Field();
		await field.type(`${word} `);
		while (field.text) await field.backspace(1);
		await field.type(`${word} `);
		expect(field.text).toBe(`${nepali(word)} `);
	});

	it.each(WORDS)('%s, taken back to Roman, half deleted and typed again', async (word) => {
		const field = new Field();
		await field.type(`${word} `);
		field.composer.undoLast();
		expect(field.text).toBe(`${word} `);
		await field.backspace(1 + word.length - cut(word));
		await field.type(`${word.slice(cut(word))} `);
		expect(field.text).toBe(`${nepali(word)} `);
	});

	it.each(WORDS)('%s, with a letter in the middle deleted and typed again', async (word) => {
		const field = new Field();
		await field.type(word);
		await field.moveTo(cut(word));
		await field.backspace(1);
		await field.type(word[cut(word) - 1]);
		field.space();
		expect(field.text).toBe(`${nepali(word)} `);
	});

	it.each(WORDS)('%s, after the cursor left it and came back', async (word) => {
		const field = new Field();
		await field.type(`${WORDS[0]} ${word}`);
		const end = field.text.length;
		await field.moveTo(0);
		await field.moveTo(end);
		await field.type(' ');
		const context = { previousWord: nepali(WORDS[0]) };
		const expected = row(word, context).find((c) => c.isAutoCommit)!.text;
		expect(field.text).toBe(`${nepali(WORDS[0])} ${expected} `);
	});

	it.each(WORDS)('%s, with a selected part replaced', async (word) => {
		const field = new Field();
		await field.type(`${word[0]}zz${word.slice(1)}`);
		await field.moveTo(1, 3);
		await field.backspace(1);
		field.space();
		expect(field.text).toBe(`${nepali(word)} `);
	});

	it.each(WORDS)('%s, after the browser deleted its end', async (word) => {
		const field = new Field();
		await field.type(`${word}zz`);
		await field.browserDeletes(word.length, word.length + 2);
		await field.type(' ');
		expect(field.text).toBe(`${nepali(word)} `);
	});

	it('for every word of a text that is edited again and again', async () => {
		const field = new Field();
		for (const word of WORDS) {
			for (let round = 0; round < 3; round += 1) {
				await field.type(word);
				await field.backspace(word.length - round);
				await field.type(`${word.slice(round)} `);
				expect(field.text, `${word}, round ${round}`).toBe(`${nepali(word)} `);
				while (field.text) await field.backspace(1);
			}
		}
	});
});

describe('Space before the engine has answered', () => {
	it.each(WORDS)('%s is written in Nepali when the answer comes', async (word) => {
		const field = new Field();
		field.slow = true;
		await field.type(`${word} `);
		expect(field.text).toBe(`${word} `);
		await field.answerAll();
		expect(field.text).toBe(`${nepali(word)} `);
		expect(field.start).toBe(field.text.length);
	});

	it.each(WORDS)('%s never takes the row of a shorter or longer spelling', async (word) => {
		const field = new Field();
		await field.type(word.slice(0, -1));
		field.slow = true;
		await field.type(`${word.at(-1)} `);
		await field.answerAll();
		expect(field.text).toBe(`${nepali(word)} `);

		const other = new Field();
		await other.type(`${word}n`);
		other.slow = true;
		other.composer.backspace();
		other.space();
		await other.answerAll();
		expect(other.text).toBe(`${nepali(word)} `);
	});

	it('gives every word of fast typing its own answer', async () => {
		const field = new Field();
		field.slow = true;
		await field.type('sathi khana kitab bihan');
		await field.answerAll();
		await field.answerAll();
		expect(field.text).toBe(`${nepali('sathi')} ${nepali('khana')} ${nepali('kitab')} bihan`);
		expect(field.composer.roman).toBe('bihan');
		field.slow = false;
		await field.type(' ');
		expect(field.text).not.toMatch(/[a-z]/);
	});

	it('leaves a word alone that was edited, taken away or replaced meanwhile', async () => {
		const field = new Field();
		field.slow = true;
		await field.type('kitab ');
		await field.backspace(2);
		await field.type('n');
		await field.answerAll();
		expect(field.text).toBe('kitan');

		const reset = new Field();
		reset.slow = true;
		await reset.type('kitab ');
		reset.composer.reset();
		await reset.answerAll();
		expect(reset.text).toBe('kitab ');
	});
});

describe('the choices of the visitor', () => {
	it('keeps a word that was taken back to Roman, also when Space is typed again', async () => {
		const field = new Field();
		await field.type('kitab ');
		field.composer.undoLast();
		await field.backspace(1);
		await field.type(' ');
		expect(field.text).toBe('kitab ');
	});

	it('keeps English words and the typed letters when they are picked', async () => {
		const field = new Field();
		await field.type('office ');
		expect(field.text).toBe('office ');
		await field.type('Kitab');
		field.composer.pick(field.composer.candidates.find((c) => c.isVerbatim)!);
		expect(field.text).toBe('office Kitab ');
	});

	it('puts a Smart Phrase in place of its shortcut only, and ends the word', async () => {
		const field = new Field();
		await field.type('sathi (ias');
		field.composer.replaceTyped(3, 'Hello there');
		expect(field.text).toBe(`${nepali('sathi')} (Hello there`);
		expect(field.composer.roman).toBe('');
		await field.type(' ');
		expect(field.text).toBe(`${nepali('sathi')} (Hello there `);
	});

	it('does not compose Latin text the cursor only passes', async () => {
		const field = new Field();
		field.text = 'kitab sathi';
		await field.moveTo(5);
		expect(field.composer.roman).toBe('');
	});

	it('does not take the rest of a half deleted word for the word before', async () => {
		const field = new Field();
		await field.type('sathi pokhara ');
		await field.backspace(2);
		await field.type('r');
		expect(field.asked.at(-1)!.context.previousWord).toBe(nepali('sathi'));
	});
});
