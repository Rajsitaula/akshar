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
 * Dedicated Web Worker for Akshar Nepali Tools (BS Patro calendar, 67 snippets,
 * Nepali/English numeral conversion, Preeti <-> Unicode) so the full Kotlin/JS core
 * module never loads on the main browser thread.
 */

import {
	adToBs,
	bsCalendarToday,
	bsMonthGrid,
	bsToAd,
	convertNumerals,
	formatNepaliNumber,
	getSnippets,
	preetiToUnicode,
	searchSnippets,
	unicodeToPreeti,
	type BsCalendarDate,
	type BsMonthGrid,
	type CalendarDate,
	type Snippet
} from '$lib/engine/generated/akshar-core';

export type ToolsRequest =
	| { type: 'adToBs'; year: number; month: number; day: number }
	| { type: 'bsToAd'; year: number; month: number; day: number }
	| { type: 'bsCalendarToday'; adYear: number; adMonth: number; adDay: number }
	| { type: 'bsMonthGrid'; bsYear: number; bsMonth: number }
	| { type: 'preetiToUnicode'; text: string }
	| { type: 'unicodeToPreeti'; text: string }
	| { type: 'getSnippets' }
	| { type: 'searchSnippets'; query: string }
	| { type: 'convertNumerals'; text: string; toNepali: boolean }
	| { type: 'formatNepaliNumber'; value: string };

export type ToolsAnswer =
	| BsCalendarDate
	| CalendarDate
	| BsMonthGrid
	| Snippet[]
	| string
	| null
	| undefined;

export type ToolsMessage = { id: number; request: ToolsRequest };
export type ToolsReply = { id: number; answer: ToolsAnswer } | { id: number; error: string };

function run(req: ToolsRequest): ToolsAnswer {
	switch (req.type) {
		case 'adToBs':
			return adToBs(req.year, req.month, req.day);
		case 'bsToAd':
			return bsToAd(req.year, req.month, req.day);
		case 'bsCalendarToday':
			return bsCalendarToday(req.adYear, req.adMonth, req.adDay);
		case 'bsMonthGrid':
			return bsMonthGrid(req.bsYear, req.bsMonth);
		case 'preetiToUnicode':
			return preetiToUnicode(req.text);
		case 'unicodeToPreeti':
			return unicodeToPreeti(req.text);
		case 'getSnippets':
			return getSnippets();
		case 'searchSnippets':
			return searchSnippets(req.query);
		case 'convertNumerals':
			return convertNumerals(req.text, req.toNepali);
		case 'formatNepaliNumber':
			return formatNepaliNumber(req.value);
	}
}

const scope = globalThis as unknown as {
	onmessage: (event: { data: ToolsMessage }) => void;
	postMessage(reply: ToolsReply): void;
};

scope.onmessage = ({ data: { id, request } }) => {
	try {
		scope.postMessage({ id, answer: run(request) });
	} catch (error) {
		scope.postMessage({ id, error: error instanceof Error ? error.message : String(error) });
	}
};
