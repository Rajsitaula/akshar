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
 * The page's side of the engine.
 *
 * - A key press never waits: the functions for Devanagari composition, backspace, full stop and
 *   physical keys are exported from here and run on the page's own thread. They are a small module
 *   without a dictionary.
 * - Romanized typing runs in a Web Worker, first with the lexicon built into the engine and, after
 *   `loadFullDictionary` or `scheduleFullDictionary`, with the app's full dictionaries.
 *
 * Nothing typed leaves the browser. Do not send the text of password fields here at all.
 */

import { prefersReducedData } from './assetLoader';
import type { EngineAnswer, EngineMessage, EngineReply, EngineRequest } from './engineWorker';
import type { Candidate, EngineInfo, SentenceResult } from './generated/akshar-core';

export {
	accessibleKeyDescription,
	applyDoubleSpace,
	applyFullStop,
	composeDevanagari,
	deleteDevanagari,
	mapHardwareKey,
	repairFullStop
} from './generated/akshar-typing';
export type { FullStopEdit, TextEdit } from './generated/akshar-typing';
export type { Candidate, EngineInfo, SentenceResult, SentenceToken } from './generated/akshar-core';

export type EngineWorker = Pick<Worker, 'postMessage' | 'terminate' | 'onmessage' | 'onerror'>;

export interface WordOptions {
	previousWord?: string | null;
	/** The word before `previousWord`. */
	beforePreviousWord?: string | null;
	maxCandidates?: number;
	/** The visitor's day. When given, words such as `today` and `aaja` also offer the date. */
	today?: Day;
}

/** A Gregorian day by the visitor's own clock; January is month 1. */
export interface Day {
	year: number;
	month: number;
	day: number;
}

interface Call {
	request: EngineRequest;
	resolve: (answer: EngineAnswer) => void;
	reject: (error: Error) => void;
}

/** One worker and the calls it has not answered yet. */
class Connection {
	/** The worker failed as a whole and will not answer again. */
	broken = false;
	private lastId = 0;
	private readonly open = new Map<number, Call>();

	constructor(private readonly worker: EngineWorker) {
		worker.onmessage = ({ data }: MessageEvent<EngineReply>) => {
			const call = this.open.get(data.id);
			this.open.delete(data.id);
			if ('error' in data) call?.reject(new Error(data.error));
			else call?.resolve(data.answer);
		};
		worker.onerror = (event) => {
			this.broken = true;
			for (const call of this.close()) call.reject(new Error(event.message || 'the engine stopped'));
		};
	}

	send(call: Call): void {
		const id = ++this.lastId;
		this.open.set(id, call);
		this.worker.postMessage({ id, request: call.request } satisfies EngineMessage);
	}

	ask<Answer extends EngineAnswer>(request: EngineRequest): Promise<Answer> {
		return new Promise((resolve, reject) => {
			this.send({ request, resolve: resolve as Call['resolve'], reject });
		});
	}

	/** Stops the worker and returns the calls it leaves open. */
	close(): Call[] {
		this.worker.terminate();
		const calls = [...this.open.values()];
		this.open.clear();
		return calls;
	}
}

/**
 * Keeps one kind of question current. While the worker is busy with one, only the newest later one
 * waits, so a slow phone never works through a queue of half-typed words. A question that is no
 * longer the newest is answered with `null`.
 */
class LatestOnly<Answer extends EngineAnswer> {
	private newest = 0;
	private busy = false;
	private waiting: (() => void) | null = null;

	ask(run: () => Promise<Answer>): Promise<Answer | null> {
		const sequence = ++this.newest;
		return new Promise((resolve, reject) => {
			const start = () => {
				if (sequence !== this.newest) return resolve(null);
				this.busy = true;
				(async () => run())()
					.then((answer) => resolve(sequence === this.newest ? answer : null), reject)
					.finally(() => {
						this.busy = false;
						const next = this.waiting;
						this.waiting = null;
						next?.();
					});
			};
			if (!this.busy) return start();
			this.waiting?.();
			this.waiting = start;
		});
	}
}

const spawnWorker = (): EngineWorker =>
	new Worker(new URL('./engineWorker.ts', import.meta.url), { type: 'module', name: 'akshar-engine' });

export class EngineClient {
	private connection: Connection | null = null;
	private loading: Promise<EngineInfo> | null = null;
	private spare: Connection | null = null;
	private readonly words = new LatestOnly<Candidate[]>();
	private readonly sentences = new LatestOnly<SentenceResult>();

	constructor(private readonly spawn: () => EngineWorker = spawnWorker) {}

	/** Starts the engine with its built-in lexicon. Asking for a word starts it too. */
	start(): Promise<EngineInfo> {
		return this.current().ask<EngineInfo>({ type: 'start' });
	}

	/** The candidate row for one word, or `null` when a newer word was asked for meanwhile. */
	transliterateWord(input: string, options: WordOptions = {}): Promise<Candidate[] | null> {
		return this.words.ask(() => this.word(input, options));
	}

	/** As `transliterateWord`, for a word that is finished: it gets its answer whatever is typed after it. */
	transliterateFinishedWord(input: string, options: WordOptions = {}): Promise<Candidate[]> {
		return this.word(input, options);
	}

	/**
	 * Running text, or `null` when a newer text was asked for meanwhile.
	 * @param overrides the visitor's own choices, by token index
	 */
	transliterateSentence(
		input: string,
		overrides: Record<number, string> = {},
		maxCandidates = 5
	): Promise<SentenceResult | null> {
		return this.sentences.ask(() =>
			this.current().ask<SentenceResult>({
				type: 'sentence',
				input,
				overridesJson: JSON.stringify(overrides),
				maxCandidates
			})
		);
	}

	/**
	 * Loads the app's dictionaries into a second worker and changes over when it is ready, so typing
	 * goes on with the built-in lexicon meanwhile. On failure typing stays as it was, the promise is
	 * rejected, and the next call tries again.
	 */
	loadFullDictionary(): Promise<EngineInfo> {
		this.loading ??= this.changeOver().catch((error) => {
			this.loading = null;
			throw error;
		});
		return this.loading;
	}

	/**
	 * Loads the dictionaries when the browser is idle. Does nothing for a visitor who asked their
	 * browser to save data: offer them a button that calls `loadFullDictionary`.
	 * @returns cancels a load that has not begun
	 */
	scheduleFullDictionary(): () => void {
		if (prefersReducedData()) return () => {};
		// Without the full dictionaries the built-in lexicon goes on answering.
		const load = () => void this.loadFullDictionary().catch(() => {});
		if (typeof requestIdleCallback === 'function') {
			const handle = requestIdleCallback(load, { timeout: 10_000 });
			return () => cancelIdleCallback(handle);
		}
		const handle = setTimeout(load, 1_000);
		return () => clearTimeout(handle);
	}

	/** Call when the visitor leaves the field: the engine forgets the words it looked at. */
	async endInputSession(): Promise<void> {
		await this.connection?.ask({ type: 'endSession' });
	}

	/** Stops the engine. Open questions are rejected. */
	dispose(): void {
		const calls = [...(this.connection?.close() ?? []), ...(this.spare?.close() ?? [])];
		this.connection = this.spare = this.loading = null;
		for (const call of calls) call.reject(new Error('the engine was stopped'));
	}

	private word(input: string, options: WordOptions): Promise<Candidate[]> {
		return this.current().ask<Candidate[]>({
			type: 'word',
			input,
			previousWord: options.previousWord ?? null,
			beforePreviousWord: options.beforePreviousWord ?? null,
			maxCandidates: options.maxCandidates ?? 8,
			...(options.today && { today: options.today })
		});
	}

	private current(): Connection {
		if (this.connection?.broken) {
			// Start again with the built-in lexicon; the dictionaries can be asked for again.
			this.connection = null;
			if (!this.spare) this.loading = null;
		}
		return (this.connection ??= new Connection(this.spawn()));
	}

	private async changeOver(): Promise<EngineInfo> {
		const next = (this.spare = new Connection(this.spawn()));
		try {
			const info = await next.ask<EngineInfo>({ type: 'loadDictionaries' });
			// What the old worker had not answered is asked again: the question is still open.
			for (const call of this.connection?.close() ?? []) next.send(call);
			this.connection = next;
			return info;
		} catch (error) {
			next.close();
			throw error;
		} finally {
			if (this.spare === next) this.spare = null;
		}
	}
}
