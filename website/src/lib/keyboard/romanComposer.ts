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
 * The Romanized word that is being typed: which letters of the text it is, its candidate row, and
 * what Space writes for it.
 *
 * The word is always read from the text itself (the Latin letters around the cursor), never kept as
 * a second copy that is only appended to. So it stays right after deleting, retyping, moving the
 * cursor and edits by the browser. The candidate row belongs to one exact question: when Space
 * comes before the answer, the letters are written and replaced as soon as the answer is there.
 *
 * Everything is in memory and is gone with the page. Nothing is learned from what is typed.
 */

import type { Candidate, WordOptions } from '$lib/engine/workerClient';

export interface ComposerHost {
	read(): { text: string; start: number; end: number };
	/** Must take effect at once: the next `read` gives this text and cursor. */
	write(text: string, caret: number): void;
	/** The row for the word being typed, or `null` when a newer question overtook it. */
	lookup(word: string, context: WordOptions): Promise<Candidate[] | null>;
	/** The row for a word that is already followed by a space. Never dropped for a newer question. */
	resolve(word: string, context: WordOptions): Promise<Candidate[] | null>;
	/** How many characters Backspace takes from the end of a text that is not a Romanized word. */
	deleteCount(textBefore: string): number;
	/** Called before a change that Undo should take back. */
	snapshot(): void;
	/** `roman`, `candidates` or `lastCommit` changed. */
	changed(): void;
}

export interface LastCommit {
	start: number;
	committed: string;
	original: string;
	trailing: string;
}

/** Letters that Space left in the text, waiting for the engine. */
interface OpenCommit {
	start: number;
	roman: string;
	trailing: string;
}

const LATIN = /[A-Za-z]/;

/** The Latin letters around `caret`. Empty when there are none on either side. */
function latinRun(text: string, caret: number): { start: number; roman: string } {
	let start = caret;
	let end = caret;
	while (start > 0 && LATIN.test(text[start - 1])) start -= 1;
	while (end < text.length && LATIN.test(text[end])) end += 1;
	return { start, roman: text.slice(start, end) };
}

/** The two words before `start`. Letters that touch it are part of the same word, not of the context. */
function contextOf(text: string, start: number): WordOptions {
	const words = text.slice(0, start).replace(/[\p{L}\p{M}\u200C\u200D]+$/u, '').trim().split(/\s+/);
	return {
		previousWord: words.at(-1) || null,
		beforePreviousWord: words.at(-2) || null,
		maxCandidates: 8
	};
}

export class RomanComposer {
	/** The word being typed, or an empty string. */
	roman = '';
	/** The latest row, which can be that of the previous spelling until the engine answers. */
	candidates: Candidate[] = [];
	/** What Space or a pick last wrote, for taking it back. */
	lastCommit: LastCommit | null = null;

	private start = 0;
	/** Counts the questions; `answered` is the one that `candidates` answers. */
	private question = 0;
	private answered = -1;
	private open: OpenCommit[] = [];
	/** Words the cursor left before they were finished. Going back to one goes on with it. */
	private readonly unfinished = new Set<string>();

	constructor(private readonly host: ComposerHost) {}

	/** The text was replaced as a whole, or the word is no longer to be composed. */
	reset(): void {
		this.open = [];
		this.unfinished.clear();
		this.lastCommit = null;
		this.stop();
	}

	/** The visitor went on typing: the last word can no longer be taken back. */
	forgetLastCommit(): void {
		if (!this.lastCommit) return;
		this.lastCommit = null;
		this.host.changed();
	}

	typeLetter(letter: string): void {
		this.lastCommit = null;
		const { start, end } = this.host.read();
		if (!this.roman || start !== end) this.host.snapshot();
		this.replace(start, end, letter);
		this.compose();
	}

	backspace(): void {
		this.lastCommit = null;
		const { text, start, end } = this.host.read();
		if (start === end && start === 0) return;
		let from = start;
		if (start === end) {
			from -= LATIN.test(text[start - 1]) ? 1 : Math.max(1, this.host.deleteCount(text.slice(0, start)));
		}
		if (!this.roman || start !== end) this.host.snapshot();
		this.replace(from, end, '');
		this.afterDeletion(text.slice(from, end));
	}

	/** The browser changed the text itself; `before` is the text it changed. */
	nativeEdit(before: string): void {
		this.lastCommit = null;
		const { text } = this.host.read();
		let from = 0;
		const shorter = Math.min(before.length, text.length);
		while (from < shorter && before[from] === text[from]) from += 1;
		let same = 0;
		while (same < shorter - from && before.at(-1 - same) === text.at(-1 - same)) same += 1;
		const removedTo = before.length - same;
		this.moveOpen(from, removedTo, text.length - before.length);
		if (text.length < before.length) this.afterDeletion(before.slice(from, removedTo));
		else this.stop();
	}

	/** The cursor or the selection changed without an edit. */
	caretMoved(): void {
		const { text, start, end } = this.host.read();
		if (this.roman) {
			if (start === end && start >= this.start && start <= this.start + this.roman.length) return;
			this.unfinished.add(this.roman);
			this.stop();
		}
		if (start === end && this.unfinished.has(latinRun(text, start).roman)) this.compose();
	}

	/**
	 * Finishes the word, as Space, Enter and punctuation do.
	 * @param autoPick `false` keeps the typed letters
	 * @returns `false` when no word was being typed; nothing is written then
	 */
	commit(autoPick = true, trailing = ''): boolean {
		const { text } = this.host.read();
		const { start, roman } = this;
		if (!roman || text.slice(start, start + roman.length) !== roman) {
			this.stop();
			return false;
		}
		const known = this.answered === this.question;
		const chosen = autoPick && known ? (this.candidates.find((c) => c.isAutoCommit)?.text ?? roman) : roman;
		const context = contextOf(text, start);
		this.finish(chosen, trailing);
		if (autoPick && !known) void this.commitLater({ start, roman, trailing }, context);
		return true;
	}

	/** Writes the candidate the visitor chose. */
	pick(candidate: Candidate, addSpace = true): void {
		if (this.roman) this.finish(candidate.text, addSpace ? ' ' : '');
	}

	/** Writes `text` in place of the `length` characters before the cursor, and ends the word there. */
	replaceTyped(length: number, text: string): void {
		const { start } = this.host.read();
		this.lastCommit = null;
		this.unfinished.delete(this.roman);
		this.host.snapshot();
		this.replace(start - length, start, text);
		this.stop();
	}

	/** Puts the typed letters back in place of what Space or a pick wrote. */
	undoLast(): void {
		const last = this.lastCommit;
		if (!last) return;
		this.lastCommit = null;
		const written = last.committed + last.trailing;
		if (this.host.read().text.startsWith(written, last.start)) {
			this.host.snapshot();
			this.replace(last.start, last.start + written.length, last.original + last.trailing);
		}
		this.host.changed();
	}

	private finish(chosen: string, trailing: string): void {
		const { start, roman } = this;
		this.host.snapshot();
		this.replace(start, start + roman.length, chosen + trailing);
		this.unfinished.delete(roman);
		this.lastCommit = chosen === roman ? null : { start, committed: chosen, original: roman, trailing };
		this.stop();
	}

	private async commitLater(commit: OpenCommit, context: WordOptions): Promise<void> {
		this.open.push(commit);
		const row = await this.host.resolve(commit.roman, context).catch(() => null);
		if (!this.open.includes(commit)) return;
		this.open = this.open.filter((other) => other !== commit);

		const { text, start: caret } = this.host.read();
		const { start, roman, trailing } = commit;
		const chosen = row?.find((c) => c.isAutoCommit)?.text;
		if (!chosen || text.slice(start, start + roman.length) !== roman) return;

		const grown = chosen.length - roman.length;
		const end = start + roman.length;
		this.moveOpen(start, end, grown);
		this.host.write(text.slice(0, start) + chosen + text.slice(end), caret >= end ? caret + grown : caret);
		if (this.roman) {
			if (this.start >= end) this.start += grown;
			// The word being typed now has a Nepali word before it.
			this.ask();
		} else if (caret === end + trailing.length) {
			this.lastCommit = { start, committed: chosen, original: roman, trailing };
		}
		this.host.changed();
	}

	private afterDeletion(removed: string): void {
		const { text, start } = this.host.read();
		const { roman } = latinRun(text, start);
		// Deleting a letter edits the word. Deleting the space after a finished word does not.
		if (roman && (LATIN.test(removed) || this.unfinished.has(roman))) this.compose();
		else this.stop();
	}

	/** Takes the letters around the cursor as the word being typed. */
	private compose(): void {
		const { text, start: caret } = this.host.read();
		const { start, roman } = latinRun(text, caret);
		if (!this.roman) this.candidates = [];
		this.start = start;
		this.roman = roman;
		this.open = this.open.filter((c) => c.start + c.roman.length < start || c.start > start + roman.length);
		this.ask();
		this.host.changed();
	}

	private ask(): void {
		const question = ++this.question;
		const { text } = this.host.read();
		this.host.lookup(this.roman, contextOf(text, this.start)).then(
			(row) => {
				if (!row || question !== this.question) return;
				this.candidates = row;
				this.answered = question;
				this.host.changed();
			},
			// The engine starts again with the next question; until then the letters stay.
			() => {}
		);
	}

	private stop(): void {
		this.question += 1;
		this.roman = '';
		this.candidates = [];
		this.host.changed();
	}

	private replace(start: number, end: number, insert: string): void {
		const { text } = this.host.read();
		this.moveOpen(start, end, insert.length - (end - start));
		this.host.write(text.slice(0, start) + insert + text.slice(end), start + insert.length);
	}

	/** Text from `start` to `end` was replaced: open commits after it move, and those inside it are over. */
	private moveOpen(start: number, end: number, by: number): void {
		this.open = this.open.filter((commit) => {
			if (commit.start + commit.roman.length <= start) return true;
			if (commit.start < end) return false;
			commit.start += by;
			return true;
		});
	}
}
