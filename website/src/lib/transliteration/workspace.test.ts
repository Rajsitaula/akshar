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

import { existsSync, readFileSync, statSync } from 'node:fs';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { describe, expect, it } from 'vitest';
import {
	DEFAULT_ROMANIZED_SAMPLE,
	alignSentenceTokens,
	applyEngineResult,
	buildWordReportDraft,
	clearWorkspace,
	countTextMetrics,
	createWorkspaceState,
	findTokenAtRomanOffset,
	isNfcNormalized,
	loadWorkspaceSample,
	normalizeUnicodeText,
	normalizeWorkspaceUnicode,
	redoWorkspace,
	selectCandidateOverride,
	undoWorkspace,
	updateManualUnicodeOutput,
	updateRomanizedInput
} from './workspace';

const here = dirname(fileURLToPath(import.meta.url));
const srcRoot = resolve(here, '../..');
const workspaceFile = join(here, 'workspace.ts');
const apiClientFile = join(srcRoot, 'lib/client/api.ts');

describe('transliteration workspace: token alignment & preloaded example', () => {
	it('preloads "hamro bhasha hamro akshar" -> "हाम्रो भाषा हाम्रो अक्षर" with exact word offsets', () => {
		const state = createWorkspaceState();
		expect(state.input).toBe(DEFAULT_ROMANIZED_SAMPLE);
		expect(state.output).toBe('हाम्रो भाषा हाम्रो अक्षर');

		const words = state.tokens.filter((t) => t.isWord);
		expect(words.map((w) => w.raw)).toEqual(['hamro', 'bhasha', 'hamro', 'akshar']);
		expect(words.map((w) => w.selected)).toEqual(['हाम्रो', 'भाषा', 'हाम्रो', 'अक्षर']);
		expect(words.map((w) => w.wordIndex)).toEqual([0, 1, 2, 3]);

		for (const tok of state.tokens) {
			expect(state.input.slice(tok.rawStart, tok.rawEnd)).toBe(tok.raw);
			expect(state.output.slice(tok.outputStart, tok.outputEnd)).toBe(tok.selected);
		}
	});

	it('aligns Romanized words, whitespace, punctuation, and caret positions accurately', () => {
		let state = createWorkspaceState('namaste, tapailai kasto chha? bholi office ma bhetum।');
		const words = state.tokens.filter((t) => t.isWord);
		expect(words.map((w) => w.raw)).toEqual([
			'namaste',
			'tapailai',
			'kasto',
			'chha',
			'bholi',
			'office',
			'ma',
			'bhetum'
		]);

		for (const tok of state.tokens) {
			expect(state.input.slice(tok.rawStart, tok.rawEnd)).toBe(tok.raw);
			expect(state.output.slice(tok.outputStart, tok.outputEnd)).toBe(tok.selected);
		}

		// Caret inside "tapailai" resolves to that exact word token
		const tapailaiOffset = state.input.indexOf('tapailai') + 3;
		const located = findTokenAtRomanOffset(state.tokens, tapailaiOffset);
		expect(located?.raw).toBe('tapailai');
		expect(located?.selected).toBe('तपाईंलाई');

		// Builds clean in-memory word report draft without punctuation contamination
		state = createWorkspaceState('namaste, chha?');
		const chhaToken = state.tokens.find((t) => t.isWord && t.raw === 'chha');
		expect(chhaToken).toBeDefined();
		const draft = buildWordReportDraft(state, chhaToken!.tokenIndex);
		expect(draft).not.toBeNull();
		expect(draft?.romanized).toBe('chha');
		expect(draft?.observed).toBe('छ');
		expect(draft?.surroundingContext).toContain('छ?');
	});

	it('counts words and Devanagari grapheme clusters accurately', () => {
		const romanMetrics = countTextMetrics('hamro bhasha hamro akshar');
		expect(romanMetrics.words).toBe(4);
		expect(romanMetrics.characters).toBe(25);

		const nepaliMetrics = countTextMetrics('हाम्रो भाषा, हाम्रो अक्षर ।');
		expect(nepaliMetrics.words).toBe(4);
		expect(nepaliMetrics.characters).toBeGreaterThan(10);
	});

	it('converts prose full stops (.) into Nepali Purna Biram (।) while preserving ellipses, decimals, URLs, and numbered lists', () => {
		expect(createWorkspaceState('hamro bhasha hamro akshar.').output).toBe(
			'हाम्रो भाषा हाम्रो अक्षर।'
		);
		expect(createWorkspaceState('bholi bihan office ma meeting chha.').output).toMatch(
			/^भोलि बिहान office .+ meeting छ।$/
		);
		expect(createWorkspaceState('ma ghar janchhu. timi kaha chhau? thik chha.').output).toBe(
			'म घर जान्छु। तिमी कहाँ छौ? ठिक छ।'
		);
		expect(createWorkspaceState('usle bhanyo "namaste."').output).toMatch(/"नमस्ते।"$/);
		expect(createWorkspaceState('ma sochdai chhu...').output).toMatch(/\.\.\.$/);
		expect(createWorkspaceState('thik chha..').output).toMatch(/\.\.$/);
		expect(createWorkspaceState('mol 10.50 ra v0.9.0 ho.').output).toContain('10.50');
		expect(createWorkspaceState('mol 10.50 ra v0.9.0 ho.').output).toContain('v0.9.0');
		expect(createWorkspaceState('mol 10.50 ra v0.9.0 ho.').output.endsWith('हो।')).toBe(true);
		expect(createWorkspaceState('mero https://projectakshar.org/lab ho.').output).toBe(
			'मेरो https://projectakshar.org/lab हो।'
		);
		expect(createWorkspaceState('1. namaste.').output).toBe('1. नमस्ते।');
		expect(createWorkspaceState('www.').output.endsWith('.')).toBe(true);

		// Async worker results also convert trailing prose full stop to Purna Biram
		const state = createWorkspaceState('mero ghar.');
		const updated = applyEngineResult(state, 'mero ghar.', {}, {
			output: 'मेरो घर.',
			tokens: [
				{
					raw: 'mero',
					isWord: true,
					selected: 'मेरो',
					candidates: [{ text: 'मेरो', confidence: 0.95, isAutoCommit: true, isVerbatim: false }]
				},
				{ raw: ' ', isWord: false, selected: ' ', candidates: [] },
				{
					raw: 'ghar',
					isWord: true,
					selected: 'घर',
					candidates: [{ text: 'घर', confidence: 0.98, isAutoCommit: true, isVerbatim: false }]
				},
				{ raw: '.', isWord: false, selected: '.', candidates: [] }
			]
		});
		expect(updated.output).toBe('मेरो घर।');
		const dotTok = updated.tokens[updated.tokens.length - 1];
		expect(updated.input.slice(dotTok.rawStart, dotTok.rawEnd)).toBe('.');
		expect(updated.output.slice(dotTok.outputStart, dotTok.outputEnd)).toBe('।');
	});
});

describe('transliteration workspace: candidate overrides & undo/redo stack', () => {
	it('overrides a specific word token and reconciles overrides across surrounding edits', () => {
		let state = createWorkspaceState('mero ghar ramro chha');
		const firstWord = state.tokens.find((t) => t.isWord && t.raw === 'mero')!;
		const lastWord = state.tokens.find((t) => t.isWord && t.raw === 'chha')!;

		// Override first and last word tokens
		state = selectCandidateOverride(state, firstWord.tokenIndex, 'मेरा');
		state = selectCandidateOverride(state, lastWord.tokenIndex, 'छन्');
		expect(state.output).toBe('मेरा घर राम्रो छन्');

		// Insert a word in the middle: unchanged prefix ("mero") and suffix ("chha") keep overrides
		state = updateRomanizedInput(state, 'mero naya ghar ramro chha');
		expect(state.output).toContain('मेरा ');
		expect(state.output.endsWith('छन्')).toBe(true);

		// Editing the overridden word itself drops its stale override cleanly
		state = updateRomanizedInput(state, 'hamro naya ghar ramro chha');
		expect(state.output.startsWith('हाम्रो ')).toBe(true);
		expect(state.output.endsWith('छन्')).toBe(true);
	});

	it('supports multi-step undo and redo across typing, candidate overrides, samples, and clear', () => {
		const s0 = createWorkspaceState('hamro bhasha');
		expect(s0.output).toBe('हाम्रो भाषा');
		expect(s0.undoStack).toHaveLength(0);

		const s1 = updateRomanizedInput(s0, 'hamro bhasha hamro akshar');
		expect(s1.output).toBe('हाम्रो भाषा हाम्रो अक्षर');

		const aksharTok = s1.tokens.find((t) => t.isWord && t.raw === 'akshar')!;
		const s2 = selectCandidateOverride(s1, aksharTok.tokenIndex, 'अक्षरहरू');
		expect(s2.output).toBe('हाम्रो भाषा हाम्रो अक्षरहरू');

		const s3 = clearWorkspace(s2);
		expect(s3.output).toBe('');
		expect(s3.input).toBe('');

		const s4 = loadWorkspaceSample(s3, 'namaste');
		expect(s4.output).toBe('नमस्ते');

		// Undo step by step back to initial state
		const u1 = undoWorkspace(s4);
		expect(u1.output).toBe('');

		const u2 = undoWorkspace(u1);
		expect(u2.output).toBe('हाम्रो भाषा हाम्रो अक्षरहरू');

		const u3 = undoWorkspace(u2);
		expect(u3.output).toBe('हाम्रो भाषा हाम्रो अक्षर');

		const u4 = undoWorkspace(u3);
		expect(u4.output).toBe('हाम्रो भाषा');
		expect(u4.undoStack).toHaveLength(0);

		// Redo forward again
		const r1 = redoWorkspace(u4);
		expect(r1.output).toBe('हाम्रो भाषा हाम्रो अक्षर');

		const r2 = redoWorkspace(r1);
		expect(r2.output).toBe('हाम्रो भाषा हाम्रो अक्षरहरू');
	});

	it('integrates asynchronous worker SentenceResult only when input and overrides still match', () => {
		const state = createWorkspaceState('mero ghar');
		const staleApplied = applyEngineResult(state, 'mero', {}, { output: 'मेरो', tokens: [] });
		expect(staleApplied).toBe(state);

		const matchingApplied = applyEngineResult(state, 'mero ghar', {}, {
			output: 'मेरो घर',
			tokens: [
				{
					raw: 'mero',
					isWord: true,
					selected: 'मेरो',
					candidates: [{ text: 'मेरो', confidence: 0.95, isAutoCommit: true, isVerbatim: false }]
				},
				{ raw: ' ', isWord: false, selected: ' ', candidates: [] },
				{
					raw: 'ghar',
					isWord: true,
					selected: 'घर',
					candidates: [{ text: 'घर', confidence: 0.98, isAutoCommit: true, isVerbatim: false }]
				}
			]
		});
		expect(matchingApplied.output).toBe('मेरो घर');
		expect(matchingApplied.tokens).toHaveLength(3);
	});
});

describe('transliteration workspace: NFC normalization & punctuation preservation', () => {
	it('normalizes decomposed Unicode sequences to NFC and preserves Nepali punctuation and joiners', () => {
		// NFD decomposed sequence: 'क' + nukta ('क़' = U+0915 U+093C vs U+0958) + eyelash Ra ZWJ + Purna Biram
		const unnormalized = 'नमस्ते, आज मौसम कस्तो छ? गर्\u094D\u200Dयो। काम पूरा भयो॥\nधन्यवाद!';
		const withDoubleHalant = 'अक्\u094Dषर\uFEFF, ठीक छ।';

		const norm1 = normalizeUnicodeText(unnormalized);
		expect(isNfcNormalized(norm1)).toBe(true);
		expect(norm1).toContain('गर्\u200Dयो।');
		expect(norm1).toContain('भयो॥\nधन्यवाद!');
		expect(norm1).toContain('?');
		expect(norm1).toContain(',');

		const norm2 = normalizeUnicodeText(withDoubleHalant);
		expect(isNfcNormalized(norm2)).toBe(true);
		expect(norm2).toBe('अक्षर, ठीक छ।');

		// Explicit workspace NFC action normalizes manual Unicode edits and supports undo
		let state = createWorkspaceState('akshar');
		state = updateManualUnicodeOutput(state, 'अक्\u094Dषर।');
		const normalizedState = normalizeWorkspaceUnicode(state);
		expect(normalizedState.output).toBe('अक्षर।');
		expect(isNfcNormalized(normalizedState.output)).toBe(true);

		const undone = undoWorkspace(normalizedState);
		expect(undone.output).toBe('अक्\u094Dषर।');
	});
});

describe('transliteration workspace: static privacy & import-graph boundary', () => {
	const FORBIDDEN_PATTERNS =
		/\b(?:fetch|XMLHttpRequest|sendBeacon|WebSocket|WebSocketStream|EventSource)\b|\/api\//;
	const IMPORT_RE = /(?:\bfrom\s*|\bimport\s*\(\s*|\bimport\s+)['"]([^'"]+)['"]/g;

	function stripTypeImports(code: string): string {
		return code.replace(/\bimport\s+type\s+[\s\S]*?from\s+['"][^'"]+['"];?/g, '');
	}

	function resolveModule(fromFile: string, specifier: string): string | null {
		const clean = specifier.split('?')[0];
		let base: string;
		if (clean.startsWith('$lib/')) base = join(srcRoot, 'lib', clean.slice(5));
		else if (clean.startsWith('.')) base = resolve(dirname(fromFile), clean);
		else return null;

		for (const candidate of [
			base,
			`${base}.ts`,
			`${base}.js`,
			`${base}.mjs`,
			base.replace(/\.js$/, '.ts'),
			join(base, 'index.ts')
		]) {
			if (existsSync(candidate) && statSync(candidate).isFile()) return candidate;
		}
		return null;
	}

	function collectRuntimeImportGraph(entryFile: string): string[] {
		const visited = new Set<string>([entryFile]);
		const queue = [entryFile];
		while (queue.length > 0) {
			const current = queue.pop()!;
			const runtimeCode = stripTypeImports(readFileSync(current, 'utf8'));
			for (const match of runtimeCode.matchAll(IMPORT_RE)) {
				const resolved = resolveModule(current, match[1]);
				if (resolved && !resolved.endsWith('.d.ts') && !visited.has(resolved)) {
					visited.add(resolved);
					queue.push(resolved);
				}
			}
		}
		return [...visited];
	}

	it('workspace.ts contains zero fetch, XMLHttpRequest, sendBeacon, WebSocket, or /api/ references', () => {
		const rawSource = readFileSync(workspaceFile, 'utf8');
		expect(rawSource).not.toMatch(FORBIDDEN_PATTERNS);
	});

	it('entire runtime import graph of workspace.ts never reaches api.ts or any network API', () => {
		const reachable = collectRuntimeImportGraph(workspaceFile);
		expect(reachable.length).toBeGreaterThan(1);
		expect(reachable).not.toContain(apiClientFile);

		for (const file of reachable) {
			const content = readFileSync(file, 'utf8');
			expect(content, `${file} must contain zero network primitives`).not.toMatch(
				FORBIDDEN_PATTERNS
			);
		}
	});

	it('transliteration route page has zero direct network or /api/ calls and never puts typing in URLs', () => {
		const routePage = join(srcRoot, 'routes/transliteration/+page.svelte');
		const routeSource = readFileSync(routePage, 'utf8');
		expect(routeSource).not.toMatch(FORBIDDEN_PATTERNS);
		expect(routeSource).not.toContain('$lib/client/api');
		expect(routeSource).not.toContain('URLSearchParams');
		expect(routeSource).not.toContain('challenges.cloudflare.com');
	});
});
