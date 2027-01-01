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

import type { TextMode } from '$lib/client/api';
import { isTextGameMode, type AnswerDraft, type GameTask } from './modes';
import { getStarterTasksForMode } from './starterTasks';

/**
 * Varied order for mixed rounds: alternates typing, quick taps, fixing, and checking so
 * a round feels light and lively on a phone.
 */
export const MIXED_MODE_ORDER: readonly TextMode[] = [
	'transliteration',
	'best_suggestion',
	'word_correction',
	'vocabulary_verify',
	'reverse_transliteration',
	'translation',
	'sentence_improvement'
] as const;

/**
 * Round-robin interleaves tasks across the text kinds that have tasks, removing duplicate IDs
 * and ignoring non-text items.
 */
export function interleaveTasksByMode(
	tasks: readonly GameTask[],
	order: readonly TextMode[] = MIXED_MODE_ORDER
): GameTask[] {
	const buckets = new Map<TextMode, GameTask[]>();
	const seenIds = new Set<string>();

	for (const item of tasks) {
		if (!isTextGameMode(item.mode)) continue;
		if (item.id && seenIds.has(item.id)) continue;
		if (item.id) seenIds.add(item.id);

		const list = buckets.get(item.mode);
		if (list) {
			list.push(item);
		} else {
			buckets.set(item.mode, [item]);
		}
	}

	const orderedModes: TextMode[] = [];
	for (const mode of order) {
		if ((buckets.get(mode)?.length ?? 0) > 0) {
			orderedModes.push(mode);
		}
	}
	for (const mode of buckets.keys()) {
		if (!orderedModes.includes(mode)) {
			orderedModes.push(mode);
		}
	}

	const result: GameTask[] = [];
	let round = 0;
	let added = true;
	while (added) {
		added = false;
		for (const mode of orderedModes) {
			const item = buckets.get(mode)?.[round];
			if (item) {
				result.push(item);
				added = true;
			}
		}
		round += 1;
	}
	return result;
}

/** Builds an interleaved starter round covering the requested text modes. */
export function buildMixedStarterTasks(modes: readonly TextMode[] = MIXED_MODE_ORDER): GameTask[] {
	const all: GameTask[] = [];
	for (const mode of modes) {
		all.push(...getStarterTasksForMode(mode));
	}
	return interleaveTasksByMode(all, modes);
}

/**
 * When the server returned a full page of mixed tasks but only a few kinds appeared (because one
 * kind has many unanswered items), returns the unrepresented text modes worth topping up.
 */
export function missingTextModesForMix(
	tasks: readonly GameTask[],
	requestedLimit: number,
	minKinds = 4
): TextMode[] {
	if (tasks.length < requestedLimit) return [];
	const present = new Set<TextMode>();
	for (const item of tasks) {
		if (isTextGameMode(item.mode)) present.add(item.mode);
	}
	if (present.size >= minKinds) return [];
	return MIXED_MODE_ORDER.filter((mode) => !present.has(mode));
}

/** True once the visitor has started typing or picked an option for the current text task. */
export function hasDraftAnswer(mode: TextMode, draft: AnswerDraft): boolean {
	switch (mode) {
		case 'transliteration':
		case 'reverse_transliteration':
		case 'translation':
		case 'word_correction':
		case 'sentence_improvement':
			return draft.text.trim().length > 0;
		case 'best_suggestion':
			return draft.noneFit || Boolean(draft.selectedSuggestion);
		case 'vocabulary_verify':
			return draft.verdict !== null;
	}
}
