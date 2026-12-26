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
import {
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

async function answer(request: EngineRequest): Promise<EngineAnswer> {
	switch (request.type) {
		case 'start':
			return warmUp();
		case 'loadDictionaries': {
			const { nepali, aliases, english } = await loadDictionaryAssets();
			loadDictionaries(nepali, aliases, english);
			return warmUp();
		}
		case 'word':
			return transliterateWord(
				request.input,
				request.previousWord,
				request.maxCandidates,
				request.beforePreviousWord
			);
		case 'sentence':
			return transliterateSentence(request.input, request.overridesJson, request.maxCandidates);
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
