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
 * Holds the website's build of the engine to the JVM's answers, row for row, and checks that no
 * module that sees typed text can send it anywhere.
 */

import { existsSync, readFileSync, readdirSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { gunzipSync } from 'node:zlib';
import { createHash } from 'node:crypto';
import { describe, expect, it } from 'vitest';
import * as core from './generated/akshar-core';
import manifest from './generated/akshar-core.manifest.json';
import * as typing from './generated/akshar-typing';

const engineDir = path.dirname(fileURLToPath(import.meta.url));
const root = path.resolve(engineDir, '../../../..');
const vectorDir = path.join(root, 'core/nepali-linguistics/testvectors/v1');
const staticDir = path.join(root, 'website/static');
const sha256 = (data: string | Uint8Array) => createHash('sha256').update(data).digest('hex');

// eslint-disable-next-line @typescript-eslint/no-explicit-any
type Row = Record<string, any>;

const vectors = (name: string): Row[] =>
	readFileSync(path.join(vectorDir, `${name}.jsonl`), 'utf8')
		.split('\n')
		.filter(Boolean)
		.map((line) => JSON.parse(line));

/** Compares every row and reports the first differences, not only that there is one. */
function expectEveryRow(rows: Row[], answer: (row: Row) => unknown) {
	expect(rows.length).toBeGreaterThan(0);
	const different = rows
		.map((row) => ({ id: row.id, expected: row.expect, actual: answer(row) }))
		.filter(({ expected, actual }) => JSON.stringify(expected) !== JSON.stringify(actual));
	expect({ count: different.length, first: different.slice(0, 5) }).toEqual({ count: 0, first: [] });
}

const plainEdit = (edit: core.TextEdit | null | undefined) =>
	edit ? { deleteBefore: edit.deleteBefore, insert: edit.insert } : null;

describe('golden vectors of the JVM engine', () => {
	const romanized = vectors('romanized');

	function romanizedAnswer(row: Row) {
		if (row.op === 'sentence') {
			const result = core.transliterateSentence(row.input);
			return {
				output: result.output,
				raw: result.tokens.map((token) => token.raw),
				selected: result.tokens.map((token) => token.selected),
				isWord: result.tokens.map((token) => token.isWord)
			};
		}
		return core
			.transliterateWord(row.input, row.previous, row.max, row.beforePrevious)
			.map((candidate) => ({
				text: candidate.text,
				auto: candidate.isAutoCommit,
				verbatim: candidate.isVerbatim,
				confidence: Math.round(candidate.confidence * 1e6) / 1e6
			}));
	}

	// In this order: the engine starts with its built-in lexicon and then loads the dictionaries.
	for (const profile of ['builtin', 'full']) {
		const rows = romanized.filter((row) => row.profile === profile);
		it(`gives all ${rows.length} romanized rows with the ${profile} lexicon`, { timeout: 60_000 }, () => {
			if (profile === 'full') {
				const read = (asset: { url: string }) =>
					gunzipSync(readFileSync(path.join(staticDir, asset.url)));
				const { nepali, ...texts } = manifest.dictionaries;
				const { aliases, roman, english, names } = texts;
				const [first, second, third, fourth] = [aliases, roman, english, names].map((asset) => read(asset).toString());
				core.loadDictionaries(read(nepali), first, second, third, fourth);
			}
			expect(core.engineInfo().fullDictLoaded).toBe(profile === 'full');
			expectEveryRow(rows, romanizedAnswer);
		});
	}

	it('knows its version and the size of its lexicon', () => {
		expect(core.engineInfo()).toEqual({
			engineVersion: manifest.engineVersion,
			fullDictLoaded: true,
			lexiconEntryCount: 196_585
		});
	});

	it('refuses a damaged dictionary and keeps the one it has', () => {
		expect(() => core.loadDictionaries(new Uint8Array(100), '', '', '', '')).toThrow();
		expect(core.engineInfo().fullDictLoaded).toBe(true);
	});

	it('takes the choices of the visitor as context, and nothing but texts by index', () => {
		const result = core.transliterateSentence('mero ghar', '{"0":"तिम्रो"}');
		expect(result.output).toBe('तिम्रो घर');
		for (const bad of ['[]', '1', '{"a":"b"}', '{"0":1}', '{']) {
			expect(() => core.transliterateSentence('mero', bad)).toThrow();
		}
	});

	// The page uses the small module, the worker and the tools the whole one: both must agree.
	for (const [module, { composeDevanagari, deleteDevanagari, ...rest }] of [
		['akshar-core', core],
		['akshar-typing', typing]
	] as const) {
		const compose = vectors('compose');
		it(`${module}: composes all ${compose.length} edits`, () => {
			expectEveryRow(compose, (row) => plainEdit(composeDevanagari(row.before, row.insert, row.preeti)));
		});

		const deletions = vectors('delete');
		it(`${module}: deletes all ${deletions.length} endings`, () => {
			expectEveryRow(deletions, (row) => deleteDevanagari(row.before) ?? null);
			expectEveryRow(deletions, (row) => deleteDevanagari(row.before, true) ?? null);
		});

		const fullStops = vectors('full_stop');
		it(`${module}: types all ${fullStops.length} full stop sequences`, () => {
			expectEveryRow(fullStops, (row) => typeFullStops(row, rest));
		});

		const keys = vectors('hardware_keys');
		it(`${module}: maps every physical key of ${keys.length} layouts`, () => {
			expectEveryRow(keys, (row) =>
				Object.fromEntries(
					Object.keys(row.expect).map((ascii) => {
						const [code, shift] = US_KEYS[ascii];
						return [ascii, rest.mapHardwareKey(row.layout, code, shift) ?? null];
					})
				)
			);
			expect(rest.mapHardwareKey('nepali_bakaman', 'ArrowLeft', false) ?? null).toBeNull();
		});
	}

	const calendar = vectors('calendar');
	it(`gives all ${calendar.length} calendar rows`, () => {
		const ymd = (date: core.CalendarDate) => [date.year, date.month, date.day];
		expectEveryRow(calendar, ({ op, input: [a, b, c] }) => {
			if (op === 'month') {
				const grid = core.bsMonthGrid(a, b)!;
				grid.days.forEach((day, i) => {
					if (day.day !== i + 1 || day.weekday !== (grid.firstWeekday + i) % 7 || day.weekday !== day.ad.weekday) {
						throw new Error(`${a}-${b}: day ${i + 1}`);
					}
				});
				return {
					days: grid.days.length,
					firstWeekday: grid.firstWeekday,
					firstAd: ymd(grid.days[0].ad),
					name: grid.monthNepali
				};
			}
			if (op === 'bsToAd') {
				const ad = core.bsToAd(a, b, c);
				return ad ? ymd(ad) : null;
			}
			const bs = core.adToBs(a, b, c);
			expect(core.bsCalendarToday(a, b, c)).toEqual(bs);
			return bs
				? {
						bs: ymd(bs),
						weekday: bs.weekday,
						weekdayNepali: bs.weekdayNepali,
						nepali: bs.formattedNepali,
						numeric: bs.formattedNepaliNumeric,
						english: bs.formattedEnglish
					}
				: null;
		});
	});

	const preeti = vectors('preeti');
	it(`converts all ${preeti.length} Preeti rows`, () => {
		expectEveryRow(preeti, (row) =>
			row.op === 'preetiToUnicode' ? core.preetiToUnicode(row.input) : core.unicodeToPreeti(row.input)
		);
	});

	const numbers = vectors('numbers');
	it(`writes all ${numbers.length} number rows`, () => {
		expectEveryRow(numbers, (row) =>
			row.op === 'format'
				? (core.formatNepaliNumber(row.input) ?? null)
				: core.convertNumerals(row.input, row.op === 'toNepali')
		);
	});

	const snippets = vectors('snippets');
	it(`finds the snippets of all ${snippets.length} queries`, () => {
		const plain = (list: core.Snippet[]) => list.map(({ text, hint, category }) => [text, hint, category]);
		expectEveryRow(snippets, (row) => plain(core.searchSnippets(row.query)));
		expect(plain(core.getSnippets())).toEqual(snippets[0].expect);
	});

	it('are complete, and come from public development data only', () => {
		const recorded = JSON.parse(readFileSync(path.join(vectorDir, 'manifest.json'), 'utf8'));
		expect(Object.keys(recorded.files).sort()).toEqual(
			readdirSync(vectorDir).filter((name) => name !== 'manifest.json').sort()
		);
		for (const [name, { sha256: hash }] of Object.entries<{ sha256: string }>(recorded.files)) {
			expect(sha256(readFileSync(path.join(vectorDir, name))), name).toBe(hash);
		}
		expect(Object.keys(recorded.inputs).join(' ')).not.toMatch(/held|private/i);
		// Made with the very dictionaries the website serves.
		expect(Object.values(recorded.dictionaries).sort()).toEqual(
			Object.values(manifest.dictionaries).map((asset) => asset.sha256).sort()
		);
	});
});

/** The keys of a US keyboard by the character they type: `KeyboardEvent.code` and Shift. */
const US_KEYS: Record<string, [string, boolean]> = Object.fromEntries([
	...[...'abcdefghijklmnopqrstuvwxyz'].flatMap((key) => [
		[key, [`Key${key.toUpperCase()}`, false]],
		[key.toUpperCase(), [`Key${key.toUpperCase()}`, true]]
	]),
	...[...')!@#$%^&*('].flatMap((shifted, digit) => [
		[String(digit), [`Digit${digit}`, false]],
		[shifted, [`Digit${digit}`, true]]
	]),
	...Object.entries({
		Backquote: '`~', Minus: '-_', Equal: '=+', BracketLeft: '[{', BracketRight: ']}', Backslash: '\\|',
		Semicolon: ';:', Quote: '\'"', Comma: ',<', Period: '.>', Slash: '/?'
	}).flatMap(([code, [plain, shifted]]) => [
		[plain, [code, false]],
		[shifted, [code, true]]
	])
]);

/** Types the keys of a `full_stop` row the way a page does: see `GoldenVectors.FULL_STOP_KEYS`. */
function typeFullStops(
	{ start, keys, field, language }: Row,
	{ applyFullStop, repairFullStop, applyDoubleSpace }: Pick<typeof typing, 'applyFullStop' | 'repairFullStop' | 'applyDoubleSpace'>
): string[] {
	let text: string = start;
	// The last key was the full stop key, it did not swap, and the cursor has not moved.
	let afterFullStop = false;
	const apply = (edit: typing.TextEdit) => {
		text = text.slice(0, text.length - edit.deleteBefore) + edit.insert;
	};
	return [...keys].map((key) => {
		if (key === '।' || key === '‥') {
			const edit = applyFullStop(text, field, key === '‥' && afterFullStop);
			apply(edit);
			afterFullStop = !edit.isSwap;
		} else {
			if (key === '␣') {
				apply(applyDoubleSpace(text, language, field) ?? { deleteBefore: 0, insert: ' ' });
			} else if (key !== '←') {
				const repair = repairFullStop(text, key, afterFullStop);
				if (repair) apply(repair);
				text += key;
			}
			afterFullStop = false;
		}
		return text;
	});
}

describe('the committed build', () => {
	it('is the one its manifest describes', () => {
		for (const [name, { sha256: hash, bytes }] of Object.entries(manifest.modules)) {
			const content = readFileSync(path.join(engineDir, 'generated', name));
			expect([name, sha256(content), content.length]).toEqual([name, hash, bytes]);
		}
		for (const { url, sha256: hash, bytes } of Object.values(manifest.dictionaries)) {
			const content = gunzipSync(readFileSync(path.join(staticDir, url)));
			expect([url, sha256(content), content.length]).toEqual([url, hash, bytes]);
			expect(url).toContain(`.${hash.slice(0, 8)}.`);
		}
	});

	it('was built from the engine sources of this checkout', async () => {
		const { coreHashes } = await import(/* @vite-ignore */ path.join(root, 'scripts/web/core-hash.mjs'));
		const { commonMainSha256, jsMainSha256 } = manifest;
		expect({ commonMainSha256, jsMainSha256 }, 'run scripts/web/build-core-js.sh').toEqual(coreHashes(root));
	});

	it('serves the licences and the provenance next to the dictionaries', () => {
		const served = (name: string) => readFileSync(path.join(staticDir, 'engine', name), 'utf8');
		expect(served('LICENSE-LGPL-2.1.txt')).toContain('GNU LESSER GENERAL PUBLIC LICENSE');
		expect(served('LICENSE-SCOWL.txt')).toContain('Kevin Atkinson');
		expect(served('NOTICE.txt')).toContain('Madan Puraskar Pustakalaya');
		const provenance = JSON.parse(served('PROVENANCE.json'));
		expect(provenance.configuration).toBe('base');
		expect(provenance.outputs['akshar_ne_v1.akd'].sha256).toBe(manifest.dictionaries.nepali.sha256);
	});
});

describe('privacy of typed text', () => {
	const NETWORK =
		/\b(?:fetch|XMLHttpRequest|sendBeacon|WebSocket|WebSocketStream|EventSource|WebTransport|RTCPeerConnection|importScripts)\b/;
	const source = (file: string) => readFileSync(path.join(engineDir, file), 'utf8');

	/** The local modules a file reaches, itself included. Anything imported from elsewhere fails. */
	function reach(file: string, seen = new Set<string>()): Set<string> {
		if (seen.has(file)) return seen;
		seen.add(file);
		if (file.endsWith('.json')) return seen;
		for (const [, target] of source(file).matchAll(/\bfrom\s*['"]([^'"]+)['"]|\bimport\s*['"]([^'"]+)['"]/g)) {
			expect(target, `${file} imports ${target}`).toMatch(/^\.\//);
			const base = path.join(path.dirname(file), target);
			const found = ['', '.ts', '.mjs'].map((ending) => base + ending)
				.find((name) => path.extname(name) && existsSync(path.join(engineDir, name)) && /\.(ts|mjs|json)$/.test(name));
			expect(found, `${file} imports ${target}`).toBeDefined();
			reach(found!, seen);
		}
		return seen;
	}

	const modules = [...reach('workerClient.ts'), ...reach('engineWorker.ts')].filter((file) => !file.endsWith('.json'));

	it('covers the client, the worker and the engine itself', () => {
		expect([...new Set(modules)].sort()).toEqual([
			'assetLoader.ts',
			'engineWorker.ts',
			'generated/akshar-core.mjs',
			'generated/akshar-typing.mjs',
			'workerClient.ts'
		]);
	});

	it.each([...new Set(modules)].filter((file) => file !== 'assetLoader.ts'))('%s has no way to the network', (file) => {
		expect(source(file)).not.toMatch(NETWORK);
	});

	it.each(['generated/akshar-core.mjs', 'generated/akshar-typing.mjs'])('%s needs no eval', (file) => {
		expect(source(file)).not.toMatch(/\beval\s*\(|\bnew\s+Function\b|(?<![\w$.])Function\s*\(|\bimport\s*\(/);
	});

	it('assetLoader.ts asks for the static files of the manifest only', () => {
		const code = source('assetLoader.ts').replace(/\/\*[\s\S]*?\*\/|\/\/.*$/gm, '');
		// One request, after the path check, to the page's own origin, without a body or cookies.
		expect(code.match(new RegExp(NETWORK, 'g'))).toEqual(['fetch']);
		expect(code).toMatch(/if \(!ASSET_PATH\.test\(path\)\) throw[^\n]+\n\s*const response = await fetch\(new URL\(path, globalThis\.location\.origin\), \{/);
		expect(code).toContain("mode: 'same-origin'");
		expect(code).toContain("credentials: 'omit'");
		expect(code).toContain("redirect: 'error'");
		expect(code).not.toMatch(/\bbody:|\bmethod:|https?:/);
		for (const { url } of Object.values(manifest.dictionaries)) expect(url).toMatch(/^\/engine\/[a-z0-9_.]+\.gz$/);
	});
});
