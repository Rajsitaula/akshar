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
 * Pure local state and token-alignment engine for the Akshar `/transliteration` workspace.
 *
 * All text processing, candidate overrides, NFC normalization, and undo/redo history stay
 * strictly in browser memory.
 */

import { applyFullStop } from '$lib/engine/generated/akshar-typing';
import { transliterateSentence as syncTransliterateSentence } from '$lib/engine/transliterator';
import type { Candidate, SentenceResult, SentenceToken } from '$lib/engine/workerClient';

export const DEFAULT_ROMANIZED_SAMPLE = 'hamro bhasha hamro akshar';

export interface WorkspaceSample {
	id: string;
	roman: string;
	labelEn: string;
	labelNe: string;
}

export const WORKSPACE_SAMPLES: readonly WorkspaceSample[] = [
	{
		id: 'motto',
		roman: 'hamro bhasha hamro akshar',
		labelEn: 'hamro bhasha hamro akshar',
		labelNe: 'हाम्रो भाषा हाम्रो अक्षर'
	},
	{
		id: 'greeting',
		roman: 'namaste, tapailai kasto chha?',
		labelEn: 'namaste, tapailai kasto chha?',
		labelNe: 'नमस्ते, तपाईंलाई कस्तो छ?'
	},
	{
		id: 'chat',
		roman: 'bholi chiya khana aunu hunxa?',
		labelEn: 'Chat spelling (hunxa)',
		labelNe: 'च्याट हिज्जे (hunxa)'
	},
	{
		id: 'mixed',
		roman: 'bholi bihan office ma meeting chha.',
		labelEn: 'Mixed Nepali and English',
		labelNe: 'मिश्रित नेपाली र अङ्ग्रेजी'
	}
] as const;

export interface AlignedWorkspaceToken {
	tokenIndex: number;
	/** Sequential 0-based index among word tokens (`-1` for whitespace and punctuation). */
	wordIndex: number;
	raw: string;
	rawStart: number;
	rawEnd: number;
	selected: string;
	outputStart: number;
	outputEnd: number;
	isWord: boolean;
	isOverridden: boolean;
	candidates: Candidate[];
}

export interface WorkspaceHistoryEntry {
	input: string;
	overrides: Record<number, string>;
	manualOutput: string | null;
}

export interface WorkspaceState {
	input: string;
	overrides: Record<number, string>;
	/** Populated only when the user edits the raw Unicode output textarea directly. */
	manualOutput: string | null;
	tokens: AlignedWorkspaceToken[];
	output: string;
	selectedTokenIndex: number | null;
	undoStack: WorkspaceHistoryEntry[];
	redoStack: WorkspaceHistoryEntry[];
	lastInputCommitAt: number;
}

export interface WordReportDraft {
	tokenIndex: number;
	romanized: string;
	observed: string;
	candidates: string[];
	surroundingContext: string;
}

export interface TextMetrics {
	words: number;
	characters: number;
}

const MAX_HISTORY = 100;
const WORD_CHAR_RE = /[\p{L}\p{N}]/u;
const OUTER_PUNCT_RE = /^[^\p{L}\p{M}\p{N}]+|[^\p{L}\p{M}\p{N}]+$/gu;

/**
 * Normalizes Devanagari and bilingual text to canonical Unicode NFC while preserving
 * line breaks, punctuation (`।`, `॥`, ASCII marks), and valid ZWJ/ZWNJ joiners.
 */
export function normalizeUnicodeText(raw: string): string {
	if (!raw) return '';
	return raw
		.replace(/[\uFEFF\u00AD]/g, '')
		.normalize('NFC')
		.replace(/\u094D{2,}/g, '\u094D');
}

export function isNfcNormalized(text: string): boolean {
	return text === normalizeUnicodeText(text);
}

/**
 * Counts words and user-perceived characters (grapheme clusters) accurately for both
 * Latin and Devanagari script runs.
 */
export function countTextMetrics(text: string): TextMetrics {
	if (!text) return { words: 0, characters: 0 };

	const trimmed = text.trim();
	const words = trimmed
		? trimmed.split(/\s+/).filter((part) => WORD_CHAR_RE.test(part)).length
		: 0;

	let characters = 0;
	if (typeof Intl !== 'undefined' && 'Segmenter' in Intl) {
		const segmenter = new Intl.Segmenter('ne', { granularity: 'grapheme' });
		for (const _ of segmenter.segment(text)) {
			characters += 1;
		}
	} else {
		characters = Array.from(text).length;
	}

	return { words, characters };
}

function normalizeCandidates(rawCandidates: readonly Candidate[], selected: string): Candidate[] {
	const seen = new Set<string>();
	const list: Candidate[] = [];

	for (const item of rawCandidates) {
		const normText = normalizeUnicodeText(item.text);
		if (!normText || seen.has(normText)) continue;
		seen.add(normText);
		list.push({
			text: normText,
			confidence: item.confidence,
			isAutoCommit: item.isAutoCommit,
			isVerbatim: item.isVerbatim
		});
	}

	if (selected && !seen.has(selected)) {
		list.unshift({
			text: selected,
			confidence: 1,
			isAutoCommit: false,
			isVerbatim: false
		});
	}

	return list;
}

/**
 * Converts sentence-ending ASCII periods inside a punctuation separator token into the Nepali
 * Purna Biram (`।`) using Akshar's compiled `NepaliFullStopRules` (`applyFullStop`).
 * Ellipses (`..`, `...`), decimals/numbered lists (`1.`, `3.`), `www.`, and structured tokens
 * (`isWord: true`) keep their literal periods.
 */
function convertFullStopsInSeparator(input: string, rawStart: number, raw: string): string {
	if (!raw.includes('.')) return raw;
	let out = '';
	for (let k = 0; k < raw.length; k += 1) {
		const ch = raw[k];
		if (ch !== '.') {
			out += ch;
			continue;
		}
		if (raw[k - 1] === '.' || raw[k + 1] === '.') {
			out += '.';
			continue;
		}
		const before = input.slice(0, rawStart + k);
		out += applyFullStop(before, 'text', false).insert;
	}
	return out;
}

/**
 * Aligns `SentenceResult` tokens back to exact `[rawStart, rawEnd)` offsets in the
 * Romanized input and `[outputStart, outputEnd)` offsets in the NFC Nepali output.
 */
export function alignSentenceTokens(
	input: string,
	result: SentenceResult,
	overrides: Record<number, string> = {}
): { output: string; tokens: AlignedWorkspaceToken[] } {
	if (!input || result.tokens.length === 0) {
		return { output: '', tokens: [] };
	}

	const tokens: AlignedWorkspaceToken[] = [];
	let rawCursor = 0;
	let outCursor = 0;
	let wordCounter = 0;

	for (let i = 0; i < result.tokens.length; i += 1) {
		const tok: SentenceToken = result.tokens[i];
		const foundAt = tok.raw ? input.indexOf(tok.raw, rawCursor) : rawCursor;
		const rawStart = foundAt >= 0 ? foundAt : rawCursor;
		const rawEnd = rawStart + tok.raw.length;
		rawCursor = rawEnd;

		const hasOverride = tok.isWord && Object.prototype.hasOwnProperty.call(overrides, i);
		const chosenRaw = tok.isWord
			? hasOverride
				? overrides[i]
				: tok.selected
			: convertFullStopsInSeparator(input, rawStart, tok.selected);
		const selected = normalizeUnicodeText(chosenRaw);

		const outputStart = outCursor;
		const outputEnd = outputStart + selected.length;
		outCursor = outputEnd;

		const wordIndex = tok.isWord ? wordCounter++ : -1;
		const candidates = tok.isWord ? normalizeCandidates(tok.candidates, selected) : [];

		tokens.push({
			tokenIndex: i,
			wordIndex,
			raw: tok.raw,
			rawStart,
			rawEnd,
			selected,
			outputStart,
			outputEnd,
			isWord: tok.isWord,
			isOverridden: hasOverride,
			candidates
		});
	}

	const output = tokens.map((t) => t.selected).join('');
	return { output, tokens };
}

/**
 * Reconciles per-token candidate overrides across input edits by matching unchanged
 * prefix and suffix token sequences and clearing overrides on modified words.
 */
export function reconcileOverrides(
	prevTokens: readonly AlignedWorkspaceToken[],
	nextTokens: readonly Pick<SentenceToken, 'raw' | 'isWord'>[],
	prevOverrides: Record<number, string>
): Record<number, string> {
	const overrideKeys = Object.keys(prevOverrides);
	if (overrideKeys.length === 0 || prevTokens.length === 0 || nextTokens.length === 0) {
		return {};
	}

	const sameToken = (
		a: Pick<SentenceToken, 'raw' | 'isWord'>,
		b: Pick<SentenceToken, 'raw' | 'isWord'>
	): boolean => a.isWord === b.isWord && a.raw.toLowerCase() === b.raw.toLowerCase();

	if (prevTokens.length === nextTokens.length) {
		const reconciled: Record<number, string> = {};
		for (let i = 0; i < nextTokens.length; i += 1) {
			if (
				Object.prototype.hasOwnProperty.call(prevOverrides, i) &&
				nextTokens[i].isWord &&
				sameToken(prevTokens[i], nextTokens[i])
			) {
				reconciled[i] = normalizeUnicodeText(prevOverrides[i]);
			}
		}
		return reconciled;
	}

	let prefixLen = 0;
	const minLen = Math.min(prevTokens.length, nextTokens.length);
	while (prefixLen < minLen && sameToken(prevTokens[prefixLen], nextTokens[prefixLen])) {
		prefixLen += 1;
	}

	let suffixLen = 0;
	while (
		suffixLen < prevTokens.length - prefixLen &&
		suffixLen < nextTokens.length - prefixLen &&
		sameToken(
			prevTokens[prevTokens.length - 1 - suffixLen],
			nextTokens[nextTokens.length - 1 - suffixLen]
		)
	) {
		suffixLen += 1;
	}

	const reconciled: Record<number, string> = {};
	for (let i = 0; i < prefixLen; i += 1) {
		if (Object.prototype.hasOwnProperty.call(prevOverrides, i) && nextTokens[i].isWord) {
			reconciled[i] = normalizeUnicodeText(prevOverrides[i]);
		}
	}

	for (let j = 0; j < suffixLen; j += 1) {
		const prevIdx = prevTokens.length - 1 - j;
		const nextIdx = nextTokens.length - 1 - j;
		if (
			Object.prototype.hasOwnProperty.call(prevOverrides, prevIdx) &&
			nextTokens[nextIdx].isWord
		) {
			reconciled[nextIdx] = normalizeUnicodeText(prevOverrides[prevIdx]);
		}
	}

	return reconciled;
}

/**
 * Finds the aligned word token corresponding to a character caret position in the Romanized editor.
 */
export function findTokenAtRomanOffset(
	tokens: readonly AlignedWorkspaceToken[],
	caretOffset: number
): AlignedWorkspaceToken | null {
	const wordTokens = tokens.filter((t) => t.isWord);
	if (wordTokens.length === 0) return null;

	const clamped = Math.max(0, caretOffset);
	for (const tok of wordTokens) {
		if (clamped >= tok.rawStart && clamped <= tok.rawEnd) {
			return tok;
		}
	}

	let nearest = wordTokens[0];
	let bestDist = Math.min(Math.abs(clamped - nearest.rawStart), Math.abs(clamped - nearest.rawEnd));
	for (let i = 1; i < wordTokens.length; i += 1) {
		const candidate = wordTokens[i];
		const dist = Math.min(
			Math.abs(clamped - candidate.rawStart),
			Math.abs(clamped - candidate.rawEnd)
		);
		if (dist < bestDist) {
			bestDist = dist;
			nearest = candidate;
		}
	}
	return nearest;
}

function resolveSelectedTokenIndex(
	tokens: readonly AlignedWorkspaceToken[],
	preferredIndex: number | null
): number | null {
	if (
		preferredIndex !== null &&
		preferredIndex >= 0 &&
		preferredIndex < tokens.length &&
		tokens[preferredIndex].isWord
	) {
		return preferredIndex;
	}
	const firstWord = tokens.find((t) => t.isWord);
	return firstWord ? firstWord.tokenIndex : null;
}

function computeSyncAlignment(
	input: string,
	overrides: Record<number, string>
): { output: string; tokens: AlignedWorkspaceToken[] } {
	const syncResult = syncTransliterateSentence(input, overrides);
	return alignSentenceTokens(input, syncResult, overrides);
}

function pushHistory(
	stack: readonly WorkspaceHistoryEntry[],
	entry: WorkspaceHistoryEntry
): WorkspaceHistoryEntry[] {
	const next = [
		...stack,
		{
			input: entry.input,
			overrides: { ...entry.overrides },
			manualOutput: entry.manualOutput
		}
	];
	return next.length > MAX_HISTORY ? next.slice(next.length - MAX_HISTORY) : next;
}

function snapshotOf(state: WorkspaceState): WorkspaceHistoryEntry {
	return {
		input: state.input,
		overrides: { ...state.overrides },
		manualOutput: state.manualOutput
	};
}

function overridesEqual(a: Record<number, string>, b: Record<number, string>): boolean {
	const aKeys = Object.keys(a);
	const bKeys = Object.keys(b);
	if (aKeys.length !== bKeys.length) return false;
	for (const key of aKeys) {
		const num = Number(key);
		if (a[num] !== b[num]) return false;
	}
	return true;
}

export function createWorkspaceState(initialInput = DEFAULT_ROMANIZED_SAMPLE): WorkspaceState {
	const normalizedInput = initialInput.replace(/[\uFEFF\u00AD]/g, '');
	const { output, tokens } = computeSyncAlignment(normalizedInput, {});
	return {
		input: normalizedInput,
		overrides: {},
		manualOutput: null,
		tokens,
		output,
		selectedTokenIndex: resolveSelectedTokenIndex(tokens, null),
		undoStack: [],
		redoStack: [],
		lastInputCommitAt: 0
	};
}

/**
 * Integrates an asynchronous Web Worker `SentenceResult` when its input and overrides still match
 * the active state, preserving undo/redo history and active selection.
 */
export function applyEngineResult(
	state: WorkspaceState,
	forInput: string,
	forOverrides: Record<number, string>,
	engineResult: SentenceResult
): WorkspaceState {
	if (forInput !== state.input || !overridesEqual(forOverrides, state.overrides)) {
		return state;
	}
	const aligned = alignSentenceTokens(state.input, engineResult, state.overrides);
	return {
		...state,
		tokens: aligned.tokens,
		output: state.manualOutput !== null ? state.manualOutput : aligned.output,
		selectedTokenIndex: resolveSelectedTokenIndex(aligned.tokens, state.selectedTokenIndex)
	};
}

export interface EditCommitOptions {
	now?: number;
	coalesceMs?: number;
}

function crossedWordBoundary(prev: string, next: string): boolean {
	if (Math.abs(next.length - prev.length) > 4) return true;
	const addedTail = next.startsWith(prev) ? next.slice(prev.length) : '';
	if (addedTail && /[\s.,!?;:।]/.test(addedTail)) return true;
	return false;
}

/**
 * Updates Romanized input, reconciles per-word candidate overrides, and records an undo snapshot.
 */
export function updateRomanizedInput(
	state: WorkspaceState,
	nextRawInput: string,
	options: EditCommitOptions = {}
): WorkspaceState {
	const nextInput = nextRawInput.replace(/[\uFEFF\u00AD]/g, '');
	if (nextInput === state.input && state.manualOutput === null) {
		return state;
	}

	const probe = syncTransliterateSentence(nextInput, {});
	const nextOverrides = reconcileOverrides(state.tokens, probe.tokens, state.overrides);
	const aligned = computeSyncAlignment(nextInput, nextOverrides);

	const now = options.now ?? 0;
	const coalesceMs = options.coalesceMs ?? 0;
	const shouldCoalesce =
		coalesceMs > 0 &&
		state.undoStack.length > 0 &&
		state.redoStack.length === 0 &&
		state.manualOutput === null &&
		now - state.lastInputCommitAt <= coalesceMs &&
		!crossedWordBoundary(state.input, nextInput);

	const undoStack = shouldCoalesce ? state.undoStack : pushHistory(state.undoStack, snapshotOf(state));

	return {
		input: nextInput,
		overrides: nextOverrides,
		manualOutput: null,
		tokens: aligned.tokens,
		output: aligned.output,
		selectedTokenIndex: resolveSelectedTokenIndex(aligned.tokens, state.selectedTokenIndex),
		undoStack,
		redoStack: [],
		lastInputCommitAt: now
	};
}

/**
 * Overrides a specific word token with a chosen candidate and records an undo step.
 */
export function selectCandidateOverride(
	state: WorkspaceState,
	tokenIndex: number,
	candidateText: string
): WorkspaceState {
	const target = state.tokens[tokenIndex];
	if (!target || !target.isWord) return state;

	const normalized = normalizeUnicodeText(candidateText);
	if (!normalized) return state;
	if (state.manualOutput === null && target.selected === normalized && state.overrides[tokenIndex] === normalized) {
		return {
			...state,
			selectedTokenIndex: tokenIndex
		};
	}

	const nextOverrides: Record<number, string> = {
		...state.overrides,
		[tokenIndex]: normalized
	};
	const aligned = computeSyncAlignment(state.input, nextOverrides);

	return {
		input: state.input,
		overrides: nextOverrides,
		manualOutput: null,
		tokens: aligned.tokens,
		output: aligned.output,
		selectedTokenIndex: tokenIndex,
		undoStack: pushHistory(state.undoStack, snapshotOf(state)),
		redoStack: [],
		lastInputCommitAt: 0
	};
}

/**
 * Updates the output directly when the user edits inside the raw Unicode mode textarea.
 */
export function updateManualUnicodeOutput(
	state: WorkspaceState,
	nextUnicode: string,
	options: EditCommitOptions = {}
): WorkspaceState {
	if (state.output === nextUnicode && state.manualOutput === nextUnicode) {
		return state;
	}

	const now = options.now ?? 0;
	const coalesceMs = options.coalesceMs ?? 0;
	const shouldCoalesce =
		coalesceMs > 0 &&
		state.undoStack.length > 0 &&
		state.redoStack.length === 0 &&
		state.manualOutput !== null &&
		now - state.lastInputCommitAt <= coalesceMs;

	const undoStack = shouldCoalesce ? state.undoStack : pushHistory(state.undoStack, snapshotOf(state));

	return {
		...state,
		manualOutput: nextUnicode,
		output: nextUnicode,
		undoStack,
		redoStack: [],
		lastInputCommitAt: now
	};
}

/**
 * Restores live token-driven Nepali output after manual Unicode edits.
 */
export function resetManualUnicodeToTokens(state: WorkspaceState): WorkspaceState {
	if (state.manualOutput === null) return state;
	const aligned = computeSyncAlignment(state.input, state.overrides);
	return {
		...state,
		manualOutput: null,
		tokens: aligned.tokens,
		output: aligned.output,
		undoStack: pushHistory(state.undoStack, snapshotOf(state)),
		redoStack: [],
		lastInputCommitAt: 0
	};
}

/**
 * Explicitly normalizes the active Nepali output and overrides to canonical Unicode NFC.
 */
export function normalizeWorkspaceUnicode(state: WorkspaceState): WorkspaceState {
	if (state.manualOutput !== null) {
		const normalizedManual = normalizeUnicodeText(state.manualOutput);
		if (normalizedManual === state.manualOutput) return state;
		return {
			...state,
			manualOutput: normalizedManual,
			output: normalizedManual,
			undoStack: pushHistory(state.undoStack, snapshotOf(state)),
			redoStack: [],
			lastInputCommitAt: 0
		};
	}

	const normalizedOverrides: Record<number, string> = {};
	let changed = false;
	for (const [k, v] of Object.entries(state.overrides)) {
		const idx = Number(k);
		const normVal = normalizeUnicodeText(v);
		normalizedOverrides[idx] = normVal;
		if (normVal !== v) changed = true;
	}

	const aligned = computeSyncAlignment(state.input, normalizedOverrides);
	const normalizedOutput = normalizeUnicodeText(aligned.output);
	if (!changed && normalizedOutput === state.output) {
		return state;
	}

	return {
		...state,
		overrides: normalizedOverrides,
		tokens: aligned.tokens,
		output: normalizedOutput,
		undoStack: pushHistory(state.undoStack, snapshotOf(state)),
		redoStack: [],
		lastInputCommitAt: 0
	};
}

export function clearWorkspace(state: WorkspaceState): WorkspaceState {
	if (state.input === '' && state.output === '' && Object.keys(state.overrides).length === 0) {
		return state;
	}
	return {
		input: '',
		overrides: {},
		manualOutput: null,
		tokens: [],
		output: '',
		selectedTokenIndex: null,
		undoStack: pushHistory(state.undoStack, snapshotOf(state)),
		redoStack: [],
		lastInputCommitAt: 0
	};
}

export function loadWorkspaceSample(state: WorkspaceState, sampleRoman: string): WorkspaceState {
	const cleanSample = sampleRoman.trim();
	if (
		state.input === cleanSample &&
		Object.keys(state.overrides).length === 0 &&
		state.manualOutput === null
	) {
		return state;
	}
	const aligned = computeSyncAlignment(cleanSample, {});
	return {
		input: cleanSample,
		overrides: {},
		manualOutput: null,
		tokens: aligned.tokens,
		output: aligned.output,
		selectedTokenIndex: resolveSelectedTokenIndex(aligned.tokens, null),
		undoStack: pushHistory(state.undoStack, snapshotOf(state)),
		redoStack: [],
		lastInputCommitAt: 0
	};
}

function restoreEntry(
	state: WorkspaceState,
	entry: WorkspaceHistoryEntry,
	undoStack: WorkspaceHistoryEntry[],
	redoStack: WorkspaceHistoryEntry[]
): WorkspaceState {
	const aligned = computeSyncAlignment(entry.input, entry.overrides);
	return {
		input: entry.input,
		overrides: { ...entry.overrides },
		manualOutput: entry.manualOutput,
		tokens: aligned.tokens,
		output: entry.manualOutput !== null ? entry.manualOutput : aligned.output,
		selectedTokenIndex: resolveSelectedTokenIndex(aligned.tokens, state.selectedTokenIndex),
		undoStack,
		redoStack,
		lastInputCommitAt: 0
	};
}

export function undoWorkspace(state: WorkspaceState): WorkspaceState {
	if (state.undoStack.length === 0) return state;
	const previous = state.undoStack[state.undoStack.length - 1];
	const nextUndo = state.undoStack.slice(0, -1);
	const nextRedo = pushHistory(state.redoStack, snapshotOf(state));
	return restoreEntry(state, previous, nextUndo, nextRedo);
}

export function redoWorkspace(state: WorkspaceState): WorkspaceState {
	if (state.redoStack.length === 0) return state;
	const next = state.redoStack[state.redoStack.length - 1];
	const nextRedo = state.redoStack.slice(0, -1);
	const nextUndo = pushHistory(state.undoStack, snapshotOf(state));
	return restoreEntry(state, next, nextUndo, nextRedo);
}

export function selectWorkspaceToken(
	state: WorkspaceState,
	tokenIndex: number | null
): WorkspaceState {
	if (tokenIndex === null) {
		return { ...state, selectedTokenIndex: null };
	}
	const tok = state.tokens[tokenIndex];
	if (!tok || !tok.isWord) return state;
	return { ...state, selectedTokenIndex: tokenIndex };
}

/**
 * Extracts an in-memory prefill draft for the word-reporting modal.
 * Never encodes user text into URLs.
 */
export function buildWordReportDraft(
	state: WorkspaceState,
	tokenIndex?: number | null
): WordReportDraft | null {
	const resolvedIndex = resolveSelectedTokenIndex(
		state.tokens,
		tokenIndex !== undefined ? tokenIndex : state.selectedTokenIndex
	);
	if (resolvedIndex === null) return null;

	const token = state.tokens[resolvedIndex];
	if (!token || !token.isWord) return null;

	const romanized = token.raw.trim().slice(0, 80);
	const strippedObserved = normalizeUnicodeText(token.selected).replace(OUTER_PUNCT_RE, '').trim();
	const observed = (strippedObserved || normalizeUnicodeText(token.selected).trim()).slice(0, 120);

	const fullOutput = normalizeUnicodeText(state.output).replace(/\s+/g, ' ').trim();
	let surroundingContext = fullOutput;
	if (surroundingContext.length > 180) {
		const approxCenter = Math.min(token.outputStart, surroundingContext.length);
		const start = Math.max(0, approxCenter - 80);
		const end = Math.min(surroundingContext.length, start + 180);
		surroundingContext = surroundingContext.slice(start, end).trim();
	}

	return {
		tokenIndex: resolvedIndex,
		romanized,
		observed,
		candidates: token.candidates.map((c) => c.text),
		surroundingContext
	};
}
