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
 * Maintainer import of a review queue into the Lab, from a tab-separated file the maintainer
 * supplies. No queue or word list is kept in this repository.
 */

import { generateRecordId } from './db';
import { checkJudgedText, checkNepaliEntry, normalizeNepali } from './devanagari';
import { detectPii } from './validation';
import { DuplicateItemError, type VocabStore } from './vocabDb';
import type { VocabItem, VocabUnit } from './vocabTypes';
import { contentHashOf, nearKeyOf, newEvent } from './vocabulary';

export const IMPORT_COLUMNS = [
	'id',
	'kind',
	'source',
	'item',
	'question',
	'reader_labels',
	'proposed_forms',
	'notes'
] as const;

export const MAX_IMPORT_ROWS = 2000;

const UNITS: Record<string, VocabUnit> = { word: 'word', phrase: 'phrase', bigram: 'pair' };

export interface ImportReport {
	created: number;
	/** Rows already imported earlier with the same content. */
	unchanged: number;
	skipped: Array<{ line: number; reason: string }>;
}

export async function importReviewQueue(
	store: VocabStore,
	tsv: string,
	actor: string,
	now: () => Date = () => new Date()
): Promise<ImportReport> {
	const report: ImportReport = { created: 0, unchanged: 0, skipped: [] };
	const lines = tsv.replace(/^\uFEFF/, '').split(/\r?\n/);
	if (lines[0] !== IMPORT_COLUMNS.join('\t')) {
		report.skipped.push({ line: 1, reason: `the header must be: ${IMPORT_COLUMNS.join(', ')}` });
		return report;
	}
	const rows = lines.slice(1).filter((l) => l.trim() !== '');
	if (rows.length > MAX_IMPORT_ROWS) {
		report.skipped.push({ line: 1, reason: `more than ${MAX_IMPORT_ROWS} rows; split the file` });
		return report;
	}

	for (let index = 1; index < lines.length; index += 1) {
		if (lines[index].trim() === '') continue;
		const skip = (reason: string) => report.skipped.push({ line: index + 1, reason });
		const cells = lines[index].split('\t');
		if (cells.length !== IMPORT_COLUMNS.length) {
			skip(`expected ${IMPORT_COLUMNS.length} columns, found ${cells.length}`);
			continue;
		}
		const [id, kind, source, rawItem, question, readerLabels, proposedForms, notes] = cells.map(
			(c) => c.trim()
		);
		const unit = UNITS[kind];
		if (!id || id.length > 60 || !unit) {
			skip('missing id, or kind is not word, phrase or bigram');
			continue;
		}
		// The item is what people are asked to judge: it is kept as it is, joiners and all.
		const word = rawItem.normalize('NFC');
		const problem = checkJudgedText(word);
		if (problem) {
			skip(`item is not a Devanagari word or phrase (${problem})`);
			continue;
		}
		const pii = [word, question, proposedForms, notes, source].flatMap((v) => detectPii(v).reasons);
		if (pii.length > 0) {
			skip(`possible personal data (${[...new Set(pii)].join(', ')})`);
			continue;
		}

		// A proposed form becomes a choice only if it could be accepted as an answer.
		const candidates = [
			...new Set(
				proposedForms
					.split('|')
					.map((f) => normalizeNepali(f))
					.filter((f) => f && f !== word && !checkNepaliEntry(f))
			)
		];

		const existing = await store.findByImportId(id);
		if (existing) {
			if (existing.word === word) report.unchanged += 1;
			else skip(`id ${id} was imported before with a different item`);
			continue;
		}

		const at = now().toISOString();
		const shape = {
			task: 'validity' as const,
			word,
			candidates,
			roman: null,
			stem: null,
			sentence: null
		};
		const item: VocabItem = {
			...shape,
			id: generateRecordId('voc'),
			unit,
			region: null,
			variety: null,
			note: null,
			origin: 'maintainer_import',
			importData: { id, kind, source, question, readerLabels, proposedForms, notes },
			contributorHandle: null,
			isAnonymous: true,
			// Imported text is the maintainer's data, not a contribution under the Lab's grant.
			cc0Consent: false,
			contentHash: contentHashOf(shape),
			nearKey: nearKeyOf(shape),
			reportCount: 0,
			status: 'pending',
			decision: null,
			basis: null,
			signoffBy: null,
			signoffAt: null,
			decidedAt: null,
			round: 1,
			offensive: false,
			hidden: false,
			flags: checkNepaliEntry(word) ? ['malformed'] : [],
			createdAt: at,
			updatedAt: at
		};

		if (await store.findByContentHash(item.contentHash)) {
			skip('the same item and proposed forms are already in the queue');
			continue;
		}
		try {
			await store.insertItem(
				item,
				newEvent(item, null, actor, 'imported', at, null, { importId: id })
			);
			report.created += 1;
		} catch (error) {
			if (!(error instanceof DuplicateItemError)) throw error;
			skip('the same item is already in the queue');
		}
	}
	return report;
}
