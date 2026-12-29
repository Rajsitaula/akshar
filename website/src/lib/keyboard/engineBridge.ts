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
 * Clean bridge between the native keyboard UI components and the Kotlin/JS linguistic engine.
 *
 * - Synchronous typing operations (`composeDevanagari`, `deleteDevanagari`, `applyFullStop`,
 *   `repairFullStop`, `applyDoubleSpace`, `mapHardwareKey`) come from the tiny 15 KB brotli
 *   `akshar-typing.mjs` module (re-exported by `workerClient.ts`) for 0ms main-thread typing.
 * - Romanized candidate generation and full 165k dictionary run in `engineWorker.ts` via `EngineClient`.
 * - Calendar (BS/AD), 67 snippets, numerals, and Preeti <-> Unicode tools run in a dedicated
 *   lazy-spawned `toolsWorker.ts` Web Worker so `akshar-core.mjs` is NEVER imported on the main thread.
 * - Nothing typed ever leaves the browser.
 */

import {
	EngineClient,
	accessibleKeyDescription,
	applyDoubleSpace,
	applyFullStop,
	composeDevanagari,
	deleteDevanagari,
	mapHardwareKey,
	repairFullStop,
	type Candidate,
	type EngineInfo,
	type FullStopEdit,
	type SentenceResult,
	type TextEdit,
	type WordOptions
} from '$lib/engine/workerClient';

import type {
	BsCalendarDate,
	BsMonthDay,
	BsMonthGrid,
	CalendarDate,
	Snippet
} from '$lib/engine/generated/akshar-core';

import type { ToolsAnswer, ToolsMessage, ToolsReply, ToolsRequest } from './toolsWorker';

export {
	EngineClient,
	accessibleKeyDescription,
	applyDoubleSpace,
	applyFullStop,
	composeDevanagari,
	deleteDevanagari,
	mapHardwareKey,
	repairFullStop
};
export type {
	BsCalendarDate,
	BsMonthDay,
	BsMonthGrid,
	CalendarDate,
	Candidate,
	EngineInfo,
	FullStopEdit,
	SentenceResult,
	Snippet,
	TextEdit,
	WordOptions
};

export interface AksharCoreToolsClient {
	adToBs(year: number, month: number, day: number): Promise<BsCalendarDate | null>;
	bsToAd(year: number, month: number, day: number): Promise<CalendarDate | null>;
	bsCalendarToday(adYear: number, adMonth: number, adDay: number): Promise<BsCalendarDate | null>;
	bsMonthGrid(bsYear: number, bsMonth: number): Promise<BsMonthGrid | null>;
	preetiToUnicode(text: string): Promise<string>;
	unicodeToPreeti(text: string): Promise<string>;
	getSnippets(): Promise<Snippet[]>;
	searchSnippets(query: string): Promise<Snippet[]>;
	convertNumerals(text: string, toNepali: boolean): Promise<string>;
	formatNepaliNumber(value: string): Promise<string | null>;
	dispose(): void;
}

class ToolsWorkerClient implements AksharCoreToolsClient {
	private worker: Worker | null = null;
	private seq = 0;
	private readonly open = new Map<
		number,
		{ resolve: (val: ToolsAnswer) => void; reject: (err: Error) => void }
	>();

	private ensureWorker(): Worker {
		if (!this.worker) {
			this.worker = new Worker(new URL('./toolsWorker.ts', import.meta.url), {
				type: 'module',
				name: 'akshar-tools'
			});
			this.worker.onmessage = ({ data }: MessageEvent<ToolsReply>) => {
				const pending = this.open.get(data.id);
				this.open.delete(data.id);
				if (!pending) return;
				if ('error' in data) pending.reject(new Error(data.error));
				else pending.resolve(data.answer);
			};
			this.worker.onerror = (ev) => {
				const err = new Error(ev.message || 'Akshar tools worker failed');
				for (const p of this.open.values()) p.reject(err);
				this.open.clear();
				this.worker?.terminate();
				this.worker = null;
			};
		}
		return this.worker;
	}

	private ask<T extends ToolsAnswer>(request: ToolsRequest): Promise<T> {
		return new Promise((resolve, reject) => {
			const id = ++this.seq;
			this.open.set(id, { resolve: resolve as (v: ToolsAnswer) => void, reject });
			this.ensureWorker().postMessage({ id, request } satisfies ToolsMessage);
		});
	}

	async adToBs(year: number, month: number, day: number) {
		return (await this.ask<BsCalendarDate | null | undefined>({ type: 'adToBs', year, month, day })) ?? null;
	}
	async bsToAd(year: number, month: number, day: number) {
		return (await this.ask<CalendarDate | null | undefined>({ type: 'bsToAd', year, month, day })) ?? null;
	}
	async bsCalendarToday(adYear: number, adMonth: number, adDay: number) {
		return (
			(await this.ask<BsCalendarDate | null | undefined>({
				type: 'bsCalendarToday',
				adYear,
				adMonth,
				adDay
			})) ?? null
		);
	}
	async bsMonthGrid(bsYear: number, bsMonth: number) {
		return (await this.ask<BsMonthGrid | null | undefined>({ type: 'bsMonthGrid', bsYear, bsMonth })) ?? null;
	}
	async preetiToUnicode(text: string) {
		return (await this.ask<string>({ type: 'preetiToUnicode', text })) ?? '';
	}
	async unicodeToPreeti(text: string) {
		return (await this.ask<string>({ type: 'unicodeToPreeti', text })) ?? '';
	}
	async getSnippets() {
		return (await this.ask<Snippet[]>({ type: 'getSnippets' })) ?? [];
	}
	async searchSnippets(query: string) {
		return (await this.ask<Snippet[]>({ type: 'searchSnippets', query })) ?? [];
	}
	async convertNumerals(text: string, toNepali: boolean) {
		return (await this.ask<string>({ type: 'convertNumerals', text, toNepali })) ?? '';
	}
	async formatNepaliNumber(value: string) {
		return (await this.ask<string | null | undefined>({ type: 'formatNepaliNumber', value })) ?? null;
	}

	dispose(): void {
		for (const p of this.open.values()) p.reject(new Error('Tools worker closed'));
		this.open.clear();
		this.worker?.terminate();
		this.worker = null;
	}
}

let sharedToolsClient: ToolsWorkerClient | null = null;

/**
 * Returns the lazy Web Worker client for Akshar Nepali Tools (BS calendar, 67 snippets,
 * numerals, Preeti <-> Unicode). Never loads `akshar-core.mjs` on the main thread.
 */
export function getCoreToolsClient(): AksharCoreToolsClient {
	sharedToolsClient ??= new ToolsWorkerClient();
	return sharedToolsClient;
}

/**
 * Deletes one grapheme cluster from the end of `textBefore` when Devanagari deletion returns null.
 * Uses `Intl.Segmenter` when available, falling back to Unicode code-point deletion.
 */
export function deleteGraphemeLength(textBefore: string): number {
	if (!textBefore) return 0;
	if (typeof Intl !== 'undefined' && 'Segmenter' in Intl) {
		const segmenter = new Intl.Segmenter('en', { granularity: 'grapheme' });
		let lastLen = 1;
		for (const seg of segmenter.segment(textBefore)) {
			lastLen = seg.segment.length;
		}
		return lastLen;
	}
	const chars = Array.from(textBefore);
	return chars[chars.length - 1]?.length ?? 1;
}

/**
 * Smart backspace: uses Akshar's DevanagariDeletionEngine for Devanagari text,
 * falling back to grapheme-safe deletion for Latin, emoji, and punctuation.
 */
export function computeDeleteCount(textBefore: string, preetiReorder = false): number {
	if (!textBefore) return 0;
	const devaCount = deleteDevanagari(textBefore, preetiReorder);
	if (typeof devaCount === 'number' && devaCount > 0) {
		return devaCount;
	}
	return deleteGraphemeLength(textBefore);
}

/**
 * Browser engine controller wrapping `EngineClient` (Web Worker).
 */
export class KeyboardEngineBridge {
	private client: EngineClient | null = null;
	private cancelSchedule: (() => void) | null = null;
	info: EngineInfo | null = null;
	fullDictStatus: 'idle' | 'loading' | 'ready' | 'error' = 'idle';

	ensureStarted(): Promise<EngineInfo> {
		if (!this.client) {
			this.client = new EngineClient();
		}
		return this.client.start().then((info) => {
			this.info = info;
			if (info.fullDictLoaded) this.fullDictStatus = 'ready';
			return info;
		});
	}

	scheduleFullDictionary(): void {
		if (!this.client) this.client = new EngineClient();
		if (this.fullDictStatus === 'ready' || this.fullDictStatus === 'loading') return;
		this.cancelSchedule?.();
		this.cancelSchedule = this.client.scheduleFullDictionary();
	}

	async loadFullDictionaryNow(): Promise<EngineInfo> {
		if (!this.client) this.client = new EngineClient();
		this.fullDictStatus = 'loading';
		try {
			const info = await this.client.loadFullDictionary();
			this.info = info;
			this.fullDictStatus = info.fullDictLoaded ? 'ready' : 'idle';
			return info;
		} catch (error) {
			this.fullDictStatus = 'error';
			throw error;
		}
	}

	transliterateWord(input: string, options: WordOptions = {}): Promise<Candidate[] | null> {
		if (!this.client) this.client = new EngineClient();
		return this.client.transliterateWord(input, options);
	}

	async transliterateFinishedWord(input: string, options: WordOptions = {}): Promise<Candidate[]> {
		if (!this.client) this.client = new EngineClient();
		return this.client.transliterateFinishedWord(input, options);
	}

	transliterateSentence(
		input: string,
		overrides: Record<number, string> = {},
		maxCandidates = 5
	): Promise<SentenceResult | null> {
		if (!this.client) this.client = new EngineClient();
		return this.client.transliterateSentence(input, overrides, maxCandidates);
	}

	async endSession(): Promise<void> {
		if (this.client) {
			await this.client.endInputSession().catch(() => {});
		}
	}

	dispose(): void {
		this.cancelSchedule?.();
		this.cancelSchedule = null;
		this.client?.dispose();
		this.client = null;
	}
}

// ---------------------------------------------------------------------------------------------
// Stylish Text (8 Latin Unicode styles with screen-reader warning, mirroring Android Akshar)
// ---------------------------------------------------------------------------------------------

export interface StylishTextStyle {
	id: string;
	name: string;
	sample: string;
	transform: (text: string) => string;
}

function mapAsciiRanges(
	text: string,
	upperStart: number,
	lowerStart: number,
	digitStart?: number,
	overrides?: Record<string, string>
): string {
	let out = '';
	for (const ch of text) {
		if (overrides?.[ch]) {
			out += overrides[ch];
			continue;
		}
		const code = ch.charCodeAt(0);
		if (code >= 65 && code <= 90) {
			out += String.fromCodePoint(upperStart + (code - 65));
		} else if (code >= 97 && code <= 122) {
			out += String.fromCodePoint(lowerStart + (code - 97));
		} else if (digitStart !== undefined && code >= 48 && code <= 57) {
			out += String.fromCodePoint(digitStart + (code - 48));
		} else {
			out += ch;
		}
	}
	return out;
}

export const STYLISH_TEXT_STYLES: StylishTextStyle[] = [
	{
		id: 'bold',
		name: 'Bold',
		sample: '𝐀𝐤𝐬𝐡𝐚𝐫',
		transform: (t) => mapAsciiRanges(t, 0x1d400, 0x1d41a, 0x1d7ce)
	},
	{
		id: 'italic',
		name: 'Italic',
		sample: '𝐴𝑘𝑠ℎ𝑎𝑟',
		transform: (t) => mapAsciiRanges(t, 0x1d434, 0x1d44e, undefined, { h: 'ℎ' })
	},
	{
		id: 'bold_italic',
		name: 'Bold Italic',
		sample: '𝑨𝒌𝒔𝒉𝒂𝒓',
		transform: (t) => mapAsciiRanges(t, 0x1d468, 0x1d482)
	},
	{
		id: 'script',
		name: 'Script',
		sample: '𝒜𝓀𝓈𝒽𝒶𝓇',
		transform: (t) =>
			mapAsciiRanges(t, 0x1d49c, 0x1d4b6, undefined, {
				B: 'ℬ',
				E: 'ℰ',
				F: 'ℱ',
				H: 'ℋ',
				I: 'ℐ',
				L: 'ℒ',
				M: 'ℳ',
				R: 'ℛ',
				e: 'ℯ',
				g: 'ℊ',
				o: 'ℴ'
			})
	},
	{
		id: 'fraktur',
		name: 'Fraktur',
		sample: '𝔄𝔨𝔰𝔥𝔞𝔯',
		transform: (t) =>
			mapAsciiRanges(t, 0x1d504, 0x1d51e, undefined, {
				C: 'ℭ',
				H: 'ℌ',
				I: 'ℑ',
				R: 'ℜ',
				Z: 'ℨ'
			})
	},
	{
		id: 'double_struck',
		name: 'Double-Struck',
		sample: '𝔸𝕜𝕤𝕙𝕒𝕣',
		transform: (t) =>
			mapAsciiRanges(t, 0x1d538, 0x1d552, 0x1d7d8, {
				C: 'ℂ',
				H: 'ℍ',
				N: 'ℕ',
				P: 'ℙ',
				Q: 'ℚ',
				R: 'ℝ',
				Z: 'ℤ'
			})
	},
	{
		id: 'sans_bold',
		name: 'Sans Bold',
		sample: '𝗔𝗸𝘀𝗵𝗮𝗿',
		transform: (t) => mapAsciiRanges(t, 0x1d5d4, 0x1d5ee, 0x1d7ec)
	},
	{
		id: 'monospace',
		name: 'Monospace',
		sample: '𝙰𝚔𝚜𝚑𝚊𝚛',
		transform: (t) => mapAsciiRanges(t, 0x1d670, 0x1d68a, 0x1d7f6)
	}
];
