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
 * One way to ask about everything that waits for a second opinion: words from the word review
 * (`/api/vocabulary`) and entries that visitors added (`/api/contributions`). The page shows a
 * question and a few answers and does not need to know which list the item came from.
 */

import { pickText, type Locale } from '$lib/i18n';
import type { ContributionRecord } from '$lib/server/types';
import type { PublicVocabItem } from '$lib/server/vocabTypes';
import { regionLabel, taskSpec } from '$lib/vocabTaxonomy';

export type CheckItem =
	| { source: 'word'; item: PublicVocabItem }
	| { source: 'entry'; item: ContributionRecord };

/** What an answer still needs before it can be sent. */
export type Needs = 'nothing' | 'word' | 'optional_word' | 'region';

export interface Answer {
	id: string;
	label: string;
	tone: 'yes' | 'no' | 'plain' | 'unsure';
	needs: Needs;
	/** Set when the answer already names its word, as in "this spelling is best". */
	value?: string;
	/** The label is a Nepali word, not text of the page. */
	isWord?: boolean;
}

export interface Question {
	key: string;
	ask: string;
	/** The word or sentence in question, empty when the answers themselves are the words. */
	word: string;
	roman: string;
	sentence: string;
	/** A small line that helps to decide, such as the word it comes from. */
	help: string;
	suggestions: string[];
	answers: Answer[];
}

const NO = new Set(['not_a_word', 'misspelling', 'unnatural', 'wrong', 'not_real_form', 'not_all_valid']);

export function checkKey({ source, item }: CheckItem): string {
	return `${source}:${item.id}`;
}

export function toQuestion(entry: CheckItem, locale: Locale): Question {
	const t = (en: string, ne: string) => pickText(locale, en, ne);
	const key = checkKey(entry);

	if (entry.source === 'entry') {
		const item = entry.item;
		const ask =
			item.kind === 'sentence'
				? t('Does this sentence sound right?', 'यो वाक्य सुन्दा ठीक लाग्छ?')
				: item.romanizedInput
					? t('Do these two match?', 'यी दुई मिल्छन्?')
					: t('Is this Nepali word right?', 'यो नेपाली शब्द ठीक छ?');
		return {
			key,
			ask,
			word: item.devanagariText,
			roman: item.romanizedInput ?? '',
			sentence: item.usageExample ?? '',
			help: item.meaningPos ?? '',
			suggestions: [],
			answers: [
				{ id: 'verify', label: t('Yes, it is right', 'हो, ठीक छ'), tone: 'yes', needs: 'nothing' },
				{ id: 'correction', label: t('No, I will fix it', 'होइन, म सच्याउँछु'), tone: 'no', needs: 'word' },
				{ id: 'unsure', label: t("I don't know", 'थाहा छैन'), tone: 'unsure', needs: 'nothing' }
			]
		};
	}

	const item = entry.item;
	const spec = taskSpec(item.task);
	const pair = item.unit === 'pair';
	const answers = spec.choices.flatMap((choice): Answer[] => {
		if (choice.value === 'variant') {
			return item.candidates.map((candidate) => ({
				id: choice.choice,
				label: candidate,
				tone: 'plain',
				needs: 'nothing',
				value: candidate,
				isWord: true
			}));
		}
		let label = t(choice.labelEn, choice.labelNe);
		if (pair && choice.choice === 'valid') label = t('Yes, often', 'हो, धेरैजसो');
		if (pair && choice.choice === 'not_a_word') label = t('No', 'आउँदैनन्');
		return [
			{
				id: choice.choice,
				label,
				tone: choice.choice === 'dont_know' ? 'unsure' : NO.has(choice.choice) ? 'no' : 'yes',
				needs: choice.value === 'none' ? 'nothing' : choice.value
			}
		];
	});
	const pickOne = item.task === 'preferred_spelling';
	return {
		key,
		ask: pair ? t('Do these two words go together?', 'यी दुई शब्द सँगै आउँछन्?') : t(spec.questionEn, spec.questionNe),
		word: pickOne ? '' : item.word,
		roman: item.roman ?? '',
		sentence: item.sentence ?? '',
		help: [
			item.stem ? `${t('From', 'मूल')}: ${item.stem}` : '',
			item.region ? `${regionLabel(item.region, locale)}${item.variety ? ` (${item.variety})` : ''}` : '',
			item.note ?? ''
		]
			.filter(Boolean)
			.join(' · '),
		suggestions: pickOne ? [] : item.candidates,
		answers
	};
}

/** Where an answer goes and what it carries. */
export function answerRequest(
	entry: CheckItem,
	answer: Pick<Answer, 'id'>,
	value: string | null,
	extra: { cc0Consent: boolean; turnstileToken: string; offensive: boolean; comment: string }
): { url: string; body: Record<string, unknown> } {
	const id = encodeURIComponent(entry.item.id);
	if (entry.source === 'entry') {
		return {
			url: `/api/contributions/${id}/vote`,
			body: {
				voteType: answer.id,
				...(answer.id === 'correction' ? { suggestedCorrection: value } : {}),
				...(extra.comment.trim() ? { comment: extra.comment.trim() } : {})
			}
		};
	}
	return { url: `/api/vocabulary/${id}/vote`, body: { choice: answer.id, value, ...extra } };
}
