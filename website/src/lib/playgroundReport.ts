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
 * Helpers for the 1-click "Report Incorrect Transliteration" Playground -> Akshar Lab flow.
 *
 * Privacy & safety guarantees:
 * - Only builds a client navigation URL when the user explicitly clicks Report.
 * - Never auto-submits or pre-checks CC0 consent.
 * - Keeps `observed` distinct from the corrected Devanagari target so a human must review and
 *   explicitly enter the desired Nepali spelling.
 */

export interface PlaygroundReportPayload {
	romanized: string;
	observed?: string;
	context?: string;
}

export interface ParsedPlaygroundReport {
	fromPlayground: boolean;
	romanized: string;
	observed: string;
	context: string;
	/** Only populated for legacy `?suggested=...` links, never from `?observed=...`. */
	legacySuggested: string;
	initialContextNote: string;
}

const MAX_ROMANIZED_LEN = 80;
const MAX_OBSERVED_LEN = 120;
const MAX_CONTEXT_LEN = 240;
const MAX_CONTEXT_NOTE_LEN = 400;

function trimToMax(raw: string | null | undefined, max: number): string {
	if (!raw) return '';
	const cleaned = raw.replace(/\s+/g, ' ').trim();
	return cleaned.length > max ? cleaned.slice(0, max) : cleaned;
}

export function buildPlaygroundReportUrl(payload: PlaygroundReportPayload): string {
	const params = new URLSearchParams();
	const romanized = trimToMax(payload.romanized, MAX_ROMANIZED_LEN);
	const observed = trimToMax(payload.observed, MAX_OBSERVED_LEN);
	const context = trimToMax(payload.context, MAX_CONTEXT_LEN);

	if (romanized) params.set('romanized', romanized);
	if (observed) params.set('observed', observed);
	if (context && context !== romanized) params.set('context', context);

	const query = params.toString();
	return query ? `/lab/transliteration?${query}` : '/lab/transliteration';
}

export function parsePlaygroundReportParams(
	searchParams: Pick<URLSearchParams, 'get'>
): ParsedPlaygroundReport {
	const romanized = trimToMax(
		searchParams.get('romanized') ?? searchParams.get('roman'),
		MAX_ROMANIZED_LEN
	);
	const observed = trimToMax(searchParams.get('observed'), MAX_OBSERVED_LEN);
	const context = trimToMax(searchParams.get('context'), MAX_CONTEXT_LEN);
	const legacySuggested = observed ? '' : trimToMax(searchParams.get('suggested'), MAX_OBSERVED_LEN);

	const fromPlayground = Boolean(romanized && (observed || context));

	const noteParts: string[] = [];
	if (observed) {
		noteParts.push(`Observed in Playground: ${observed}`);
	}
	if (context) {
		noteParts.push(`Context: ${context}`);
	}

	const initialContextNote = trimToMax(noteParts.join(' | '), MAX_CONTEXT_NOTE_LEN);

	return {
		fromPlayground,
		romanized,
		observed,
		context,
		legacySuggested,
		initialContextNote
	};
}
