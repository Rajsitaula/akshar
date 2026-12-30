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
 * The engine in its Web Worker. Answers one message at a time and keeps nothing that was typed
 * beyond the engine's own in-memory analyses, which `endSession` drops. Has no way to send anything
 * anywhere but back to the page.
 */

import { loadDictionaryAssets } from './assetLoader';
import type { Day } from './workerClient';
import {
	dateSuggestions,
	endInputSession,
	engineInfo,
	loadDictionaries,
	transliterateSentence,
	transliterateWord,
	type Candidate,
	type EngineInfo,
	type SentenceResult
} from './generated/akshar-core';

export type EngineRequest =
	| { type: 'start' }
	| { type: 'loadDictionaries' }
	| {
			type: 'word';
			input: string;
			previousWord: string | null;
			beforePreviousWord: string | null;
			maxCandidates: number;
			today?: Day;
	  }
	| { type: 'sentence'; input: string; overridesJson: string | null; maxCandidates: number }
	| { type: 'endSession' };

export type EngineAnswer = EngineInfo | Candidate[] | SentenceResult | null;

/** Every request has a number, and its answer carries the same one. */
export type EngineMessage = { id: number; request: EngineRequest };
export type EngineReply = { id: number; answer: EngineAnswer } | { id: number; error: string };

/** The indexes are built on first use: do that now, not on the visitor's first key. */
function warmUp(): EngineInfo {
	for (const word of ['namaste', 'mero', 'office']) transliterateWord(word);
	endInputSession();
	return engineInfo();
}

/**
 * A plain Latin word with a capital after a small letter (`saTHI`, `GitHub`). The engine keeps such a
 * token as it is and offers nothing else, so it is asked for the same letters in small ones instead.
 */
const isMixedCase = (word: string) => /^[A-Za-z]*[a-z][A-Z][A-Za-z]*$/.test(word);

/** Nothing but the typed letters came back. */
const isVerbatimOnly = (row: Candidate[]) => row.every((candidate) => candidate.isVerbatim);

const withTypedCase = (row: Candidate[], typed: string): Candidate[] =>
	row.map((candidate) => (candidate.isVerbatim ? { ...candidate, text: typed } : candidate));

function wordRow(
	input: string,
	previousWord: string | null,
	maxCandidates: number,
	beforePreviousWord: string | null
): Candidate[] {
	const ask = (word: string) => transliterateWord(word, previousWord, maxCandidates, beforePreviousWord);
	const row = ask(input);
	const typed = input.trim();
	if (!isMixedCase(typed) || !isVerbatimOnly(row)) return row;
	return withTypedCase(ask(typed.toLowerCase()), typed);
}

/** Puts the date behind the first word of the row, when `input` is a word that asks for it. */
function withDates(row: Candidate[], input: string, today: Day | undefined): Candidate[] {
	if (!today) return row;
	const dates = dateSuggestions(input, today.year, today.month, today.day, row[0]?.text).map((text) => ({
		text,
		confidence: 0,
		isAutoCommit: false,
		isVerbatim: false
	}));
	return [...row.slice(0, 1), ...dates, ...row.slice(1)];
}

function sentence(input: string, overridesJson: string | null, maxCandidates: number): SentenceResult {
	const result = transliterateSentence(input, overridesJson, maxCandidates);
	const folded = result.tokens.map(({ raw, isWord, candidates }) =>
		isWord && isMixedCase(raw) && isVerbatimOnly(candidates) ? raw.toLowerCase() : raw
	);
	if (result.tokens.every(({ raw }, index) => raw === folded[index])) return result;

	// Only the case of letters differs, so the pieces are the same ones, and the words after a folded
	// one get its Nepali form as their context.
	const overrides = JSON.parse(overridesJson ?? '{}') as Record<number, string>;
	const tokens = transliterateSentence(folded.join(''), overridesJson, maxCandidates).tokens.map((token, index) => {
		const { raw } = result.tokens[index];
		if (raw === token.raw) return token;
		return {
			...token,
			raw,
			selected: index in overrides || token.selected !== token.raw ? token.selected : raw,
			candidates: withTypedCase(token.candidates, raw)
		};
	});
	return { output: tokens.map(({ selected }) => selected).join(''), tokens };
}

async function answer(request: EngineRequest): Promise<EngineAnswer> {
	switch (request.type) {
		case 'start':
			return warmUp();
		case 'loadDictionaries': {
			const { nepali, aliases, roman, english, names } = await loadDictionaryAssets();
			loadDictionaries(nepali, aliases, roman, english, names);
			return warmUp();
		}
		case 'word':
			return withDates(
				wordRow(
					request.input,
					request.previousWord,
					request.maxCandidates,
					request.beforePreviousWord
				),
				request.input,
				request.today
			);
		case 'sentence':
			return sentence(request.input, request.overridesJson, request.maxCandidates);
		case 'endSession':
			endInputSession();
			return null;
	}
}

const scope = globalThis as unknown as {
	onmessage: (event: { data: EngineMessage }) => void;
	postMessage(reply: EngineReply): void;
};

scope.onmessage = async ({ data: { id, request } }) => {
	try {
		scope.postMessage({ id, answer: await answer(request) });
	} catch (error) {
		scope.postMessage({ id, error: error instanceof Error ? error.message : String(error) });
	}
};
