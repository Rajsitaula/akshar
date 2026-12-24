/*
 * Copyright (C) 2026 The Akshar Contributors
 * Licensed under the Apache License, Version 2.0
 */

/** The guards behind the service: each must hold even if the step before it were wrong. */

import { describe, expect, it } from 'vitest';
import type { VocabChoice } from '../vocabTaxonomy';
import { isExportable } from './vocabExport';
import { evaluate } from './vocabRules';
import type { VocabItem, VocabStatus, VocabTally, VocabVote } from './vocabTypes';

const item = (over: Partial<VocabItem> = {}): VocabItem => ({
	id: 'voc_1',
	task: 'validity',
	unit: 'word',
	word: 'किताब',
	candidates: [],
	roman: null,
	stem: null,
	sentence: null,
	region: null,
	variety: null,
	note: null,
	origin: 'community',
	importData: null,
	contributorHandle: null,
	isAnonymous: true,
	cc0Consent: true,
	contentHash: 'h',
	nearKey: 'n',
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
	flags: [],
	createdAt: '2026-01-01T00:00:00.000Z',
	updatedAt: '2026-01-01T00:00:00.000Z',
	...over
});

const votes = (...choices: VocabChoice[]): VocabVote[] =>
	choices.map((choice, index) => ({
		id: `vvt_${index}`,
		itemId: 'voc_1',
		round: 1,
		voterFingerprint: `v${index}`,
		choice,
		value: null,
		offensive: false,
		comment: null,
		createdAt: new Date(Date.UTC(2026, 0, 1 + index)).toISOString()
	}));

describe('evaluate', () => {
	it('does not validate three matching answers when a fourth disagrees', () => {
		// The service disputes at the third answer; a reverted state can still arrive here.
		expect(evaluate(item(), votes('valid', 'valid', 'valid', 'not_a_word'), 'now')?.state.status).toBe(
			'disputed'
		);
	});
});

describe('isExportable', () => {
	const count: VocabTally = { decisive: 3, agreeing: 3, dissenting: 0, dontKnow: 0, agreement: 1 };
	const verified = (over: Partial<VocabItem> = {}) =>
		item({
			status: 'verified',
			decision: { choice: 'valid', value: null },
			basis: 'community_consensus',
			decidedAt: '2026-01-02T00:00:00.000Z',
			...over
		});

	it('passes a validated decision', () => {
		expect(isExportable(verified(), count)).toBe(true);
	});

	it('refuses every other status, whatever else the record says', () => {
		const others: VocabStatus[] = ['pending', 'awaiting_signoff', 'disputed', 'rejected'];
		for (const status of others) expect(isExportable(verified({ status }), count)).toBe(false);
	});

	it('refuses a decision that needs a sign-off and has none', () => {
		const demotions: Array<Partial<VocabItem>> = [
			{ decision: { choice: 'not_a_word', value: null } },
			{ offensive: true },
			{ flags: ['burst_agreement'] }
		];
		for (const over of demotions) {
			expect(isExportable(verified(over), count)).toBe(false);
			expect(
				isExportable(
					verified({ ...over, signoffBy: 'maintainer', basis: 'maintainer_signed_off' }),
					count
				)
			).toBe(true);
		}
	});

	it('refuses hidden items, missing consent and too few agreeing reviewers', () => {
		expect(isExportable(verified({ hidden: true }), count)).toBe(false);
		expect(isExportable(verified({ cc0Consent: false }), count)).toBe(false);
		expect(isExportable(verified(), { ...count, agreeing: 2 })).toBe(false);
		expect(isExportable(verified({ basis: 'maintainer_decision' }), count)).toBe(false);
	});
});
