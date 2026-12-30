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

import { readFileSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { gunzipSync } from 'node:zlib';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { DICTIONARY_DOWNLOAD_BYTES, loadAsset, loadDictionaryAssets, prefersReducedData } from './assetLoader';
import type { EngineMessage, EngineReply } from './engineWorker';
import manifest from './generated/akshar-core.manifest.json';
import { EngineClient, type EngineWorker } from './workerClient';

const staticDir = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '../../../static');
const { aliases, nepali } = manifest.dictionaries;

afterEach(() => {
	vi.unstubAllGlobals();
	vi.useRealTimers();
});

describe('assetLoader', () => {
	let requests: Array<{ url: string; init: RequestInit }>;

	/** A server for website/static. `unpacks`: like the site's own, whose .gz files the browser unpacks. */
	function serve({ unpacks = false, damage = (_cache?: RequestCache): boolean => false } = {}) {
		requests = [];
		vi.stubGlobal('location', { origin: 'https://akshar.example' });
		vi.stubGlobal('fetch', async (url: URL, init: RequestInit) => {
			requests.push({ url: url.href, init });
			if (damage(init.cache)) return new Response(new Uint8Array([1, 2, 3]));
			const file = readFileSync(path.join(staticDir, url.pathname));
			return new Response(new Uint8Array(unpacks ? gunzipSync(file) : file));
		});
	}

	it.each([false, true])('loads and verifies every dictionary (unpacked by the browser: %s)', async (unpacks) => {
		serve({ unpacks });
		const loaded = await loadDictionaryAssets();
		expect(loaded.nepali.length).toBe(nepali.bytes);
		expect(loaded.aliases).toContain('\t');
		expect(loaded.english.length).toBeGreaterThan(500_000);
		expect(requests.map(({ url }) => url).sort()).toEqual(
			Object.values(manifest.dictionaries).map(({ url }) => `https://akshar.example${url}`).sort()
		);
		for (const { init } of requests) {
			expect(init).toMatchObject({ mode: 'same-origin', credentials: 'omit', redirect: 'error' });
			expect(init.body).toBeUndefined();
		}
	});

	it('replaces a damaged stored copy, and refuses a damaged file', async () => {
		serve({ damage: (cache) => cache === 'force-cache' });
		expect((await loadAsset(aliases)).length).toBe(aliases.bytes);
		expect(requests.map(({ init }) => init.cache)).toEqual(['force-cache', 'reload']);
		serve({ damage: () => true });
		await expect(loadAsset(aliases)).rejects.toThrow('damaged');
	});

	it.each([
		'https://evil.example/engine/akshar_ne_v1.337ac706.akd.gz',
		'//evil.example/engine/akshar_ne_v1.337ac706.akd.gz',
		'/engine/../api/report.337ac706.akd.gz',
		'/api/lab?text=x',
		'/engine/akshar_ne_v1.akd.gz?q=x'
	])('asks for nothing else: %s', async (url) => {
		serve();
		await expect(loadAsset({ url, sha256: '' })).rejects.toThrow('not an engine asset');
		expect(requests).toEqual([]);
	});

	it('knows the size of the download and respects data saving', () => {
		expect(DICTIONARY_DOWNLOAD_BYTES).toBeGreaterThan(2_000_000);
		vi.stubGlobal('navigator', {});
		expect(prefersReducedData()).toBe(false);
		vi.stubGlobal('navigator', { connection: { saveData: true } });
		expect(prefersReducedData()).toBe(true);
	});
});

/** A worker that answers when the test says so. */
class ManualWorker implements EngineWorker {
	static all: ManualWorker[] = [];
	onmessage: EngineWorker['onmessage'] = null;
	onerror: EngineWorker['onerror'] = null;
	terminated = false;
	readonly received: EngineMessage[] = [];

	constructor() {
		ManualWorker.all.push(this);
	}
	postMessage(message: EngineMessage) {
		this.received.push(message);
	}
	terminate() {
		this.terminated = true;
	}
	async reply(index: number, reply: { answer: unknown } | { error: string }) {
		const data = { id: this.received[index].id, ...reply } as EngineReply;
		this.onmessage!.call(this as unknown as Worker, { data } as MessageEvent);
		await new Promise((resolve) => setTimeout(resolve));
	}
}

const typed = (worker: ManualWorker) =>
	worker.received.map(({ request }) => ('input' in request ? request.input : request.type));

describe('EngineClient', () => {
	let client: EngineClient;
	const row = (text: string) => [{ text, confidence: 1, isAutoCommit: true, isVerbatim: false }];
	const settle = () => new Promise((resolve) => setTimeout(resolve));

	beforeEach(() => {
		ManualWorker.all = [];
		client = new EngineClient(() => new ManualWorker());
	});

	it('drops stale answers and never queues more than the newest word', async () => {
		const asked = ['n', 'ne', 'nep', 'nepa'].map((word) => client.transliterateWord(word));
		await settle();
		const [worker] = ManualWorker.all;
		expect(typed(worker)).toEqual(['n']);
		await worker.reply(0, { answer: row('न') });
		expect(typed(worker)).toEqual(['n', 'nepa']);
		await worker.reply(1, { answer: row('नेपा') });
		expect(await Promise.all(asked)).toEqual([null, null, null, row('नेपा')]);
	});

	it('keeps words and sentences apart', async () => {
		const word = client.transliterateWord('ma', { previousWord: 'घर', beforePreviousWord: 'मेरो' });
		const sentence = client.transliterateSentence('ma ghar', { 0: 'म' });
		await settle();
		const [worker] = ManualWorker.all;
		expect(worker.received.map(({ request }) => request)).toEqual([
			{ type: 'word', input: 'ma', previousWord: 'घर', beforePreviousWord: 'मेरो', maxCandidates: 8 },
			{ type: 'sentence', input: 'ma ghar', overridesJson: '{"0":"म"}', maxCandidates: 5 }
		]);
		await worker.reply(1, { answer: { output: 'म घर', tokens: [] } });
		await worker.reply(0, { answer: row('मा') });
		expect(await word).toEqual(row('मा'));
		expect((await sentence)?.output).toBe('म घर');
	});

	it('goes on typing while the dictionaries load, then changes over without losing a question', async () => {
		const loading = client.loadFullDictionary();
		expect(client.loadFullDictionary()).toBe(loading);
		const [next] = ManualWorker.all;
		const first = client.transliterateWord('bato');
		await settle();
		const old = ManualWorker.all[1];
		await old.reply(0, { answer: row('बाटो') });
		expect(await first).toEqual(row('बाटो'));

		const open = client.transliterateWord('himal');
		await settle();
		const info = { engineVersion: 'x', fullDictLoaded: true, lexiconEntryCount: 1 };
		await next.reply(0, { answer: info });
		expect(await loading).toEqual(info);
		expect([old.terminated, next.terminated]).toEqual([true, false]);
		expect(typed(next)).toEqual(['loadDictionaries', 'himal']);
		await next.reply(1, { answer: row('हिमाल') });
		expect(await open).toEqual(row('हिमाल'));
	});

	it('stays with the built-in lexicon when loading fails, and can try again', async () => {
		const loading = client.loadFullDictionary();
		const failed = expect(loading).rejects.toThrow('HTTP 404');
		await ManualWorker.all[0].reply(0, { error: 'HTTP 404' });
		await failed;
		expect(ManualWorker.all[0].terminated).toBe(true);
		void client.loadFullDictionary().catch(() => {});
		expect(ManualWorker.all).toHaveLength(2);
		client.dispose();
	});

	it('starts a new worker after a crash', async () => {
		const asked = client.transliterateWord('ma');
		await settle();
		const failed = expect(asked).rejects.toThrow('boom');
		ManualWorker.all[0].onerror!.call(null as never, { message: 'boom' } as ErrorEvent);
		await failed;
		await settle();
		const again = client.transliterateWord('ma');
		await settle();
		await ManualWorker.all[1].reply(0, { answer: row('म') });
		expect(await again).toEqual(row('म'));
	});

	it('loads in idle time, but not for a visitor who saves data', () => {
		vi.useFakeTimers();
		vi.stubGlobal('navigator', { connection: { saveData: true } });
		client.scheduleFullDictionary();
		vi.runAllTimers();
		expect(ManualWorker.all).toHaveLength(0);

		vi.stubGlobal('navigator', {});
		client.scheduleFullDictionary()();
		vi.runAllTimers();
		expect(ManualWorker.all).toHaveLength(0);

		client.scheduleFullDictionary();
		vi.runAllTimers();
		expect(typed(ManualWorker.all[0])).toEqual(['loadDictionaries']);
		void client.loadFullDictionary().catch(() => {});
		client.dispose();
	});

	it('answers a finished word whatever is typed after it', async () => {
		const finished = client.transliterateFinishedWord('ghar');
		const asked = ['m', 'ma'].map((word) => client.transliterateWord(word));
		await settle();
		const [worker] = ManualWorker.all;
		expect(typed(worker)).toEqual(['ghar', 'm']);
		await worker.reply(0, { answer: row('घर') });
		await worker.reply(1, { answer: row('म') });
		await worker.reply(2, { answer: row('मा') });
		expect(await finished).toEqual(row('घर'));
		expect(await Promise.all(asked)).toEqual([null, row('मा')]);
	});

	/** A client whose worker is the real one, on this thread. */
	async function realClient() {
		await import('./engineWorker');
		const answerMessage = (
			globalThis as unknown as { onmessage: (event: { data: EngineMessage }) => void }
		).onmessage;
		return new EngineClient(() => {
			const worker: EngineWorker = {
				onmessage: null,
				onerror: null,
				terminate() {},
				postMessage(message: EngineMessage) {
					answerMessage({ data: message });
				}
			};
			vi.stubGlobal('postMessage', (data: EngineReply) =>
				worker.onmessage!.call(worker as Worker, { data } as MessageEvent)
			);
			return worker;
		});
	}

	const CASED_WORDS = [
		'pokhara', 'bidyalaya', 'sathi', 'khana', 'samaya', 'garchhu', 'hunxa', 'gyan', 'ma', 'chha',
		'swasthya', 'kathmandu', 'office', 'school', 'computer'
	];
	const casePatterns = (word: string) => [
		word[0].toUpperCase() + word.slice(1),
		word.toUpperCase(),
		[...word].map((c, i) => (i % 2 ? c.toUpperCase() : c)).join(''),
		[...word].map((c, i) => (i % 2 ? c : c.toUpperCase())).join(''),
		word.slice(0, -1) + word.at(-1)!.toUpperCase()
	];

	it.each(CASED_WORDS)('gives %s the same row in every case pattern, with the letters as typed', async (word) => {
		const real = await realClient();
		for (const previousWord of [null, 'मेरो']) {
			const row = (await real.transliterateWord(word, { previousWord }))!;
			expect(row.some((c) => !c.isVerbatim)).toBe(true);
			for (const typed of casePatterns(word)) {
				expect(await real.transliterateWord(typed, { previousWord }), typed).toEqual(
					row.map((c) => (c.isVerbatim ? { ...c, text: typed } : c))
				);
			}
		}
	});

	it('gives a sentence the same words in every case pattern', async () => {
		const real = await realClient();
		const plain = (await real.transliterateSentence('mero sathi office ma chha, ramro.'))!;
		const cased = (await real.transliterateSentence('mERo saTHI oFFice mA chHA, rAmRo.'))!;
		expect(cased.output).toBe(plain.output.replace('office', 'oFFice'));
		expect(cased.tokens.map((t) => t.raw).join('')).toBe('mERo saTHI oFFice mA chHA, rAmRo.');
		const chosen = (await real.transliterateSentence('saTHI ghar', { 0: 'saTHI' }))!;
		expect(chosen.output).toBe('saTHI घर');
		expect(chosen.tokens[0].candidates.map((c) => c.text)).toContain('साथी');
	});

	it('keeps English spellings, addresses and identifiers as they are typed', async () => {
		const real = await realClient();
		const text = 'GitHub YouTube https://Example.org/aBc user@eXample.com @someOne snake_Case v1.2.3-rcA';
		expect((await real.transliterateSentence(text))!.output).toBe(text);
		for (const token of ['aB@eXample.com', 'snake_Case', 'aB2cD', '#neWs']) {
			expect(await real.transliterateWord(token)).toEqual([
				{ text: token, confidence: 1, isAutoCommit: false, isVerbatim: true }
			]);
		}
	});

	it('offers the visitor\'s own day behind the words that ask for a date', async () => {
		const real = await realClient();
		const today = { year: 2026, month: 12, day: 30 };
		const texts = async (word: string) => (await real.transliterateWord(word, { today }))!.map((c) => c.text);
		for (const word of ['aaja', 'aja', 'aaj', 'aj', 'Aaj', 'aajaa', 'ajaa']) {
			expect((await texts(word)).slice(0, 2), word).toEqual(['आज', '२०८३ पुस १५']);
		}
		expect((await texts('aajako')).some((text) => /[०-९]/.test(text))).toBe(false);
		expect((await texts('miti')).slice(0, 2)).toEqual(['मिति', '२०८३ पुस १५']);
		expect((await texts('gate'))[1]).toBe('२०८३ पुस १५');
		expect((await texts('gatey')).slice(0, 2)).toEqual(['गते', '२०८३ पुस १५']);
		expect((await texts('Today')).slice(0, 2)).toEqual(['Today', '2026-12-30']);
		expect((await texts('Date')).slice(0, 2)).toEqual(['Date', '2026-12-30']);
		const row = (await real.transliterateWord('aaja', { today }))!;
		expect(row.filter((c) => c.isAutoCommit).map((c) => c.text)).toEqual(['आज']);
		expect(await real.transliterateWord('aaja')).toEqual(row.filter((c) => !/[०-९0-9]/.test(c.text)));
	});

	it('answers with the real engine behind the worker', async () => {
		const real = await realClient();
		expect(await real.start()).toMatchObject({ fullDictLoaded: false });
		expect((await real.transliterateWord('nepal'))![0]).toMatchObject({ text: 'नेपाल', isAutoCommit: true });
		expect((await real.transliterateSentence('mero ghar'))!.output).toBe('मेरो घर');
		await real.endInputSession();
	});
});
