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
 * The export gate: validated decisions only, as a file of candidates for the dictionary
 * maintainers to read. The dictionary build never reads it.
 * Record schema: corpus/schemas/community_vocabulary_decision.schema.json.
 */

import { choiceSpec } from '../vocabTaxonomy';
import type { ContributionStore } from './db';
import { checkNepaliEntry, nearDuplicateKey } from './devanagari';
import type { VocabStore } from './vocabDb';
import { tally, VOCAB_AGREEMENT_THRESHOLD } from './vocabRules';
import type { VocabItem, VocabTally } from './vocabTypes';
import { sha256 } from './vocabulary';

export const EXPORT_SCHEMA_VERSION = '1.0';
export const EXPORT_SCHEMA_REF = 'corpus/schemas/community_vocabulary_decision.schema.json';

export interface DecisionRow {
	schema_version: string;
	record_type: 'community_vocabulary_decision';
	item_id: string;
	task: string;
	unit: string;
	item: {
		word: string;
		candidates: string[];
		roman: string | null;
		stem: string | null;
		sentence: string | null;
		region_proposed: string | null;
		variety: string | null;
		note: string | null;
	};
	decision: { choice: string; value: string | null };
	basis: string;
	reviewers: {
		decisive: number;
		agreeing: number;
		dissenting: number;
		dont_know: number;
		agreement: number | null;
	};
	maintainer_signoff: { by: string; at: string } | null;
	offensive: boolean;
	flags: string[];
	origin: string;
	import_id: string | null;
	item_source: string | null;
	contributor: string | null;
	license_grant: { item_text: 'CC0-1.0' | 'not_granted'; judgements: 'CC0-1.0' | 'none_recorded' };
	created_at: string;
	decided_at: string;
}

const reviewers = (t: VocabTally): DecisionRow['reviewers'] => ({
	decisive: t.decisive,
	agreeing: t.agreeing,
	dissenting: t.dissenting,
	dont_know: t.dontKnow,
	agreement: t.agreement === null ? null : Math.round(t.agreement * 1000) / 1000
});

/** Whether a stored item may leave the Lab. Checked here again, not only when it was decided. */
export function isExportable(item: VocabItem, count: VocabTally): boolean {
	if (item.status !== 'verified' || item.hidden || !item.decision || !item.basis) return false;
	if (!item.decidedAt) return false;
	if (item.origin === 'community' && !item.cc0Consent) return false;
	const needsSignoff =
		choiceSpec(item.task, item.decision.choice)?.needsSignoff ||
		item.offensive ||
		item.flags.includes('burst_agreement');
	if (needsSignoff && !item.signoffBy) return false;
	if (item.basis === 'community_consensus') return count.agreeing >= VOCAB_AGREEMENT_THRESHOLD;
	return Boolean(item.signoffBy);
}

async function reviewRows(store: VocabStore): Promise<DecisionRow[]> {
	const rows: DecisionRow[] = [];
	for (const item of await store.listItems({ statuses: ['verified'] })) {
		const votes = (await store.listVotes(item.id)).filter((v) => v.round === item.round);
		const count = tally(item.task, votes, item.decision);
		if (!isExportable(item, count)) continue;
		rows.push({
			schema_version: EXPORT_SCHEMA_VERSION,
			record_type: 'community_vocabulary_decision',
			item_id: item.id,
			task: item.task,
			unit: item.unit,
			item: {
				word: item.word,
				candidates: item.candidates,
				roman: item.roman,
				stem: item.stem,
				sentence: item.sentence,
				region_proposed: item.region,
				variety: item.variety,
				note: item.note
			},
			decision: item.decision!,
			basis: item.basis!,
			reviewers: reviewers(count),
			maintainer_signoff: item.signoffBy ? { by: item.signoffBy, at: item.signoffAt! } : null,
			offensive: item.offensive,
			flags: item.flags,
			origin: item.origin,
			import_id: item.importData?.id ?? null,
			item_source: item.importData?.source ?? null,
			contributor:
				item.origin === 'community' ? (item.isAnonymous ? 'anonymous' : item.contributorHandle) : null,
			license_grant: {
				item_text: item.origin === 'community' ? 'CC0-1.0' : 'not_granted',
				judgements: votes.length > 0 ? 'CC0-1.0' : 'none_recorded'
			},
			created_at: item.createdAt,
			decided_at: item.decidedAt!
		});
	}
	return rows;
}

/** Missing words already have a home in the Lab: verified dictionary contributions. */
async function missingWordRows(store: ContributionStore): Promise<DecisionRow[]> {
	const rows: DecisionRow[] = [];
	for (const entry of await store.listVerifiedForExport('dictionary')) {
		if (entry.status !== 'verified' || !entry.cc0Consent || !entry.verifiedAt) continue;
		const votes = await store.listVotes(entry.id);
		const signoff = (await store.listModerationEvents(200, entry.id)).find(
			(e) => e.action === 'admin_verify'
		);
		const agreeing = entry.confirmCount;
		const dissenting = entry.rejectCount;
		if (!signoff && (agreeing < VOCAB_AGREEMENT_THRESHOLD || dissenting > 0)) continue;
		const decisive = agreeing + dissenting;
		rows.push({
			schema_version: EXPORT_SCHEMA_VERSION,
			record_type: 'community_vocabulary_decision',
			item_id: entry.id,
			task: 'missing_word',
			unit: entry.devanagariText.includes(' ') ? 'phrase' : 'word',
			item: {
				word: entry.devanagariText,
				candidates: entry.alternativeSpellings,
				roman: entry.romanizedInput,
				stem: null,
				sentence: entry.usageExample,
				region_proposed: null,
				variety: null,
				note: entry.contextNote
			},
			decision: { choice: 'valid', value: null },
			basis: !signoff
				? 'community_consensus'
				: agreeing >= VOCAB_AGREEMENT_THRESHOLD
					? 'maintainer_signed_off'
					: 'maintainer_decision',
			reviewers: {
				decisive,
				agreeing,
				dissenting,
				dont_know: votes.filter((v) => v.voteType === 'unsure').length,
				agreement: decisive > 0 ? Math.round((agreeing / decisive) * 1000) / 1000 : null
			},
			maintainer_signoff: signoff ? { by: signoff.actor, at: signoff.createdAt } : null,
			offensive: false,
			flags: checkNepaliEntry(entry.devanagariText) ? ['malformed'] : [],
			origin: 'community',
			import_id: null,
			item_source: null,
			contributor: entry.isAnonymous ? 'anonymous' : entry.contributorHandle,
			// The existing verify queue asks reviewers for no licence grant.
			license_grant: { item_text: 'CC0-1.0', judgements: 'none_recorded' },
			created_at: entry.createdAt,
			decided_at: entry.verifiedAt
		});
	}
	const seen = new Map<string, number>();
	for (const row of rows) {
		const key = nearDuplicateKey(row.item.word);
		seen.set(key, (seen.get(key) ?? 0) + 1);
	}
	for (const row of rows) {
		if (seen.get(nearDuplicateKey(row.item.word))! > 1) row.flags.push('near_duplicate');
	}
	return rows;
}

export async function exportDecisions(
	vocabStore: VocabStore,
	contributionStore: ContributionStore
): Promise<{ rows: DecisionRow[]; jsonl: string }> {
	const rows = [
		...(await reviewRows(vocabStore)),
		...(await missingWordRows(contributionStore))
	].sort((a, b) => a.decided_at.localeCompare(b.decided_at) || a.item_id.localeCompare(b.item_id));
	return { rows, jsonl: rows.map((r) => `${JSON.stringify(r)}\n`).join('') };
}

/** A manifest in the shape of `corpus/schemas/dataset_manifest.schema.json` for an export. */
export function exportManifest(rows: DecisionRow[], jsonl: string, now: Date = new Date()) {
	const stamp = now.toISOString().replace(/\.\d{3}Z$/, 'Z');
	const day = stamp.slice(0, 10);
	const granted = rows.every((r) => r.license_grant.item_text === 'CC0-1.0');
	const id = `community-vocabulary-decisions-${day.replaceAll('-', '')}`;
	return {
		schema_version: '1.0',
		dataset_id: id,
		name: 'Akshar Community Vocabulary Decisions (reviewed candidates)',
		description:
			'Validated community decisions for dictionary maintainers to review by hand. Not an input of the dictionary build.',
		dataset_type: 'mixed',
		locale: 'ne-NP',
		version: day.replaceAll('-', '.'),
		verification_tier: 'experimental',
		verification_status: 'experimental-draft',
		license: 'CC0-1.0',
		license_spdx: 'CC0-1.0',
		license_boundary: granted
			? 'Community submissions and judgements dedicated under CC0-1.0.'
			: 'CC0-1.0 covers the community judgements only. Rows with license_grant.item_text "not_granted" quote imported items whose licence this export does not grant.',
		redistribution_allowed: granted,
		provenance: {
			origin: 'Akshar Language Lab community vocabulary validation',
			attribution: 'The Akshar Community Contributors.',
			upstream_url: null,
			reference_path: null,
			provenance_file: null,
			collected_date_utc: day,
			provisional_frequencies: false,
			notes: 'See docs/linguistics/COMMUNITY_VALIDATION.md.'
		},
		data_file: rows.length > 0 ? `${id}.jsonl` : null,
		schema_ref: EXPORT_SCHEMA_REF,
		sha256: rows.length > 0 ? sha256(jsonl) : null,
		record_count: rows.length,
		contains_provisional: true,
		tiers_included: ['experimental'],
		pii_scrubbed: true,
		created_at_utc: stamp,
		updated_at_utc: stamp
	};
}
