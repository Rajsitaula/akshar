import { describe, expect, it } from 'vitest';
import { MODES, type Mode } from '$lib/client/account';
import {
	ACTOR_LABELS,
	buildDecisionReason,
	buildStageContent,
	canSkipItem,
	computeDecisionControls,
	DEFAULT_REASONS,
	extractRecordingId,
	isVoiceSubmission,
	moreToolChoices,
	nextAfterDecide,
	nextAfterSkip,
	OLDER_TOOL_LINKS,
	pickBuddyMood,
	questionForMode,
	QUICK_REJECT_REASONS,
	rejectReasonsFor,
	REPORT_LABELS,
	summarizeUrgentContext,
	VERDICT_LABELS
} from './moderateLogic';

describe('questionForMode', () => {
	it('returns a short plain bilingual question for every mode', () => {
		for (const mode of MODES) {
			const [en, ne] = questionForMode(mode);
			expect(en.endsWith('?')).toBe(true);
			expect(ne.endsWith('?')).toBe(true);
			expect(en.length).toBeLessThan(48);
			expect(ne.length).toBeLessThan(60);
		}
		expect(questionForMode('vocabulary_verify')[0]).toBe('Is this answer right?');
		expect(questionForMode('voice_prompt')[0]).toBe('Does the voice match the sentence?');
	});
});

describe('rejectReasonsFor and exact API reason strings', () => {
	it('preserves the exact reason strings sent to the API', () => {
		expect(QUICK_REJECT_REASONS.map((r) => r.reason)).toEqual([
			'Incorrect or inaccurate Nepali submission',
			'Audio is unclear, noisy, or cut off',
			'Spam or nonsensical content',
			'Contains personal or private information (PII)',
			'Does not match the requested language or prompt'
		]);
		expect(DEFAULT_REASONS).toEqual({
			accept: 'Approved by moderator',
			reject: 'Rejected by moderator',
			release: 'Released back to queue',
			reopen: 'Reopened for fresh review'
		});
	});

	it('includes Unclear audio only for voice items', () => {
		const textReasons = rejectReasonsFor(false);
		const voiceReasons = rejectReasonsFor(true);
		expect(textReasons.some((r) => r.voiceOnly)).toBe(false);
		expect(voiceReasons.some((r) => r.voiceOnly)).toBe(true);
		expect(voiceReasons.length).toBe(textReasons.length + 1);
	});
});

describe('voice audio detection and Good button gating', () => {
	it('detects voice submissions by mode or recordingId', () => {
		expect(extractRecordingId({ recordingId: 'rec-1' })).toBe('rec-1');
		expect(extractRecordingId({ recordingId: '   ' })).toBeNull();
		expect(extractRecordingId(null)).toBeNull();

		expect(isVoiceSubmission('voice_prompt', null)).toBe(true);
		expect(isVoiceSubmission('transliteration', { recordingId: 'rec-2' })).toBe(true);
		expect(isVoiceSubmission('vocabulary_verify', { word: 'नमस्ते' })).toBe(false);
	});

	it('blocks Good until voice playback has started while keeping Not good and Skip enabled', () => {
		const beforePlay = computeDecisionControls({
			status: 'pending',
			mode: 'voice_prompt',
			payload: { promptText: 'नमस्ते', recordingId: 'rec-1' },
			authorUserId: 'author-1',
			viewerUserId: 'mod-1',
			audioPlayed: false,
			busy: false,
			canSkip: true
		});
		expect(beforePlay.isVoice).toBe(true);
		expect(beforePlay.audioBlocksGood).toBe(true);
		expect(beforePlay.showGood).toBe(true);
		expect(beforePlay.goodEnabled).toBe(false);
		expect(beforePlay.notGoodEnabled).toBe(true);
		expect(beforePlay.skipEnabled).toBe(true);

		const afterPlay = computeDecisionControls({
			status: 'pending',
			mode: 'voice_prompt',
			payload: { promptText: 'नमस्ते', recordingId: 'rec-1' },
			authorUserId: 'author-1',
			viewerUserId: 'mod-1',
			audioPlayed: true,
			busy: false,
			canSkip: true
		});
		expect(afterPlay.audioBlocksGood).toBe(false);
		expect(afterPlay.goodEnabled).toBe(true);
		expect(afterPlay.notGoodEnabled).toBe(true);
	});

	it('never blocks Good on text items even when audioPlayed is false', () => {
		const controls = computeDecisionControls({
			status: 'validated',
			mode: 'vocabulary_verify',
			payload: { word: 'अक्षर', verdict: 'valid' },
			authorUserId: 'author-1',
			viewerUserId: 'mod-1',
			audioPlayed: false,
			busy: false,
			canSkip: true
		});
		expect(controls.audioBlocksGood).toBe(false);
		expect(controls.goodEnabled).toBe(true);
		expect(controls.notGoodEnabled).toBe(true);
	});

	it('prevents deciding own entries and hides Good/Not good/secondary actions', () => {
		const controls = computeDecisionControls({
			status: 'moderated',
			mode: 'transliteration',
			payload: { roman: 'namaste', devanagari: 'नमस्ते' },
			authorUserId: 'user-7',
			viewerUserId: 'user-7',
			audioPlayed: false,
			busy: false,
			canSkip: true
		});
		expect(controls.own).toBe(true);
		expect(controls.showGood).toBe(false);
		expect(controls.showNotGood).toBe(false);
		expect(controls.secondaryDecisions).toEqual([]);
		expect(controls.skipEnabled).toBe(true);
	});

	it('respects allowedDecisions for moderated, accepted, rejected, and withdrawn statuses', () => {
		const moderated = computeDecisionControls({
			status: 'moderated',
			mode: 'translation',
			payload: {},
			authorUserId: null,
			viewerUserId: 'mod-1',
			audioPlayed: false,
			busy: false,
			canSkip: false
		});
		expect(moderated.showGood).toBe(true);
		expect(moderated.showNotGood).toBe(true);
		expect(moderated.secondaryDecisions).toEqual(['release']);

		const accepted = computeDecisionControls({
			status: 'accepted',
			mode: 'translation',
			payload: {},
			authorUserId: null,
			viewerUserId: 'mod-1',
			audioPlayed: false,
			busy: false,
			canSkip: false
		});
		expect(accepted.showGood).toBe(false);
		expect(accepted.showNotGood).toBe(false);
		expect(accepted.secondaryDecisions).toEqual(['reopen']);
		expect(accepted.finalized).toBe(false);

		const rejected = computeDecisionControls({
			status: 'rejected',
			mode: 'translation',
			payload: {},
			authorUserId: null,
			viewerUserId: 'mod-1',
			audioPlayed: false,
			busy: false,
			canSkip: false
		});
		expect(rejected.finalized).toBe(true);
		expect(rejected.decisions).toEqual([]);
	});

	it('disables all interactive buttons while busy', () => {
		const controls = computeDecisionControls({
			status: 'pending',
			mode: 'vocabulary_verify',
			payload: { word: 'नेपाल' },
			authorUserId: 'a',
			viewerUserId: 'b',
			audioPlayed: true,
			busy: true,
			canSkip: true
		});
		expect(controls.goodEnabled).toBe(false);
		expect(controls.notGoodEnabled).toBe(false);
		expect(controls.skipEnabled).toBe(false);
	});
});

describe('buildDecisionReason', () => {
	it('prefers explicit overrideReason, then custom note of >= 3 chars, then default reason', () => {
		expect(buildDecisionReason('reject', 'some note', 'Spam or nonsensical content')).toBe(
			'Spam or nonsensical content'
		);
		expect(buildDecisionReason('accept', '  Looks great  ')).toBe('Looks great');
		expect(buildDecisionReason('accept', 'ok')).toBe('Approved by moderator');
		expect(buildDecisionReason('reject', '')).toBe('Rejected by moderator');
		expect(buildDecisionReason('release', ' ')).toBe('Released back to queue');
		expect(buildDecisionReason('reopen', '   ')).toBe('Reopened for fresh review');
	});
});

describe('summarizeUrgentContext', () => {
	it('flags unresolved personal-data reports, other open reports, and appeals', () => {
		const none = summarizeUrgentContext({
			reports: [{ reason: 'pii', details: 'old', resolvedAt: '2026-01-01', createdAt: '2026-01-01' }],
			appeals: []
		});
		expect(none.hasUrgent).toBe(false);

		const urgent = summarizeUrgentContext({
			reports: [
				{ reason: 'pii', details: 'Phone number', resolvedAt: null, createdAt: '2026-01-02' },
				{ reason: 'spam', details: null, resolvedAt: null, createdAt: '2026-01-02' }
			],
			appeals: [
				{ revision: 1, statement: 'This is a common dialect word.', outcome: null, createdAt: '2026-01-03', resolvedAt: null }
			]
		});
		expect(urgent.hasUrgent).toBe(true);
		expect(urgent.openPersonalDataReports).toHaveLength(1);
		expect(urgent.openOtherReports).toHaveLength(1);
		expect(urgent.appeals).toHaveLength(1);
	});
});

describe('nextAfterDecide and nextAfterSkip paging logic', () => {
	it('advances smoothly in default mode and loads more when page empties with cursor', () => {
		expect(
			nextAfterDecide({ ids: ['a', 'b', 'c'], decidedId: 'a', statusFilter: '', hasCursor: false })
		).toEqual({ action: 'select', nextId: 'b', removeDecided: true });

		expect(
			nextAfterDecide({ ids: ['a', 'b'], decidedId: 'b', statusFilter: '', hasCursor: false })
		).toEqual({ action: 'select', nextId: 'a', removeDecided: true });

		expect(
			nextAfterDecide({ ids: ['a'], decidedId: 'a', statusFilter: '', hasCursor: true })
		).toEqual({ action: 'load_more', removeDecided: true });

		expect(
			nextAfterDecide({ ids: ['a'], decidedId: 'a', statusFilter: '', hasCursor: false })
		).toEqual({ action: 'empty', removeDecided: true });
	});

	it('keeps items in filtered status mode and moves forward or stays', () => {
		expect(
			nextAfterDecide({ ids: ['a', 'b'], decidedId: 'a', statusFilter: 'appealed', hasCursor: false })
		).toEqual({ action: 'select', nextId: 'b', removeDecided: false });

		expect(
			nextAfterDecide({ ids: ['a', 'b'], decidedId: 'b', statusFilter: 'appealed', hasCursor: true })
		).toEqual({ action: 'load_more', removeDecided: false });

		expect(
			nextAfterDecide({ ids: ['a', 'b'], decidedId: 'b', statusFilter: 'appealed', hasCursor: false })
		).toEqual({ action: 'stay', nextId: 'b', removeDecided: false });
	});

	it('handles skip across loaded items, cursor pages, wrap-around, and single item', () => {
		expect(canSkipItem(0, false)).toBe(false);
		expect(canSkipItem(1, false)).toBe(false);
		expect(canSkipItem(1, true)).toBe(true);
		expect(canSkipItem(2, false)).toBe(true);

		expect(nextAfterSkip({ ids: ['a', 'b', 'c'], currentId: 'a', hasCursor: false })).toEqual({
			action: 'select',
			nextId: 'b'
		});
		expect(nextAfterSkip({ ids: ['a', 'b'], currentId: 'b', hasCursor: true })).toEqual({
			action: 'load_more'
		});
		expect(nextAfterSkip({ ids: ['a', 'b'], currentId: 'b', hasCursor: false })).toEqual({
			action: 'select',
			nextId: 'a'
		});
		expect(nextAfterSkip({ ids: ['a'], currentId: 'a', hasCursor: true })).toEqual({
			action: 'load_more'
		});
		expect(nextAfterSkip({ ids: ['a'], currentId: 'a', hasCursor: false })).toEqual({
			action: 'none'
		});
	});
});

describe('pickBuddyMood', () => {
	const base = {
		loading: false,
		busy: false,
		hasError: false,
		empty: false,
		playingAudio: false,
		choosingReason: false,
		ownEntry: false,
		justDecided: false
	};

	it('makes the buddy happy when empty or right after deciding, listen while playing, think while busy/loading/error', () => {
		expect(pickBuddyMood({ ...base, empty: true })).toBe('happy');
		expect(pickBuddyMood({ ...base, loading: true })).toBe('think');
		expect(pickBuddyMood({ ...base, busy: true })).toBe('think');
		expect(pickBuddyMood({ ...base, hasError: true })).toBe('think');
		expect(pickBuddyMood({ ...base, playingAudio: true })).toBe('listen');
		expect(pickBuddyMood({ ...base, choosingReason: true })).toBe('think');
		expect(pickBuddyMood({ ...base, ownEntry: true })).toBe('rest');
		expect(pickBuddyMood({ ...base, justDecided: true })).toBe('happy');
		expect(pickBuddyMood(base)).toBe('idle');
	});
});

describe('moreToolChoices', () => {
	it('keeps admin-only panels strictly admin-only', () => {
		const modChoices = moreToolChoices(false).map((c) => c.id);
		const adminChoices = moreToolChoices(true).map((c) => c.id);
		expect(modChoices).toEqual(['list', 'voice_dashboard', 'translit_dashboard']);
		expect(adminChoices).toEqual([
			'list',
			'voice_dashboard',
			'translit_dashboard',
			'voice_config',
			'tasks',
			'snapshots'
		]);
	});
});

describe('buildStageContent', () => {
	it('formats each mode cleanly and handles erased payloads', () => {
		expect(buildStageContent('vocabulary_verify', null, 'en').erased).toBe(true);

		const misspelled = buildStageContent(
			'vocabulary_verify',
			{ word: 'परिक्षा', verdict: 'misspelling', correction: 'परीक्षा' },
			'en'
		);
		expect(misspelled.extras.map((x) => [x.value, x.strong])).toEqual([
			['Wrong spelling', true],
			['परीक्षा', true]
		]);

		const vocab = buildStageContent(
			'vocabulary_verify',
			{ word: 'नमस्ते', verdict: 'valid' },
			'en'
		);
		expect(vocab.main?.value).toBe('नमस्ते');
		expect(vocab.extras[0]?.value).toBe('Yes, real word');

		const voice = buildStageContent(
			'voice_prompt',
			{ promptText: 'आज मौसम सफा छ।', recordingId: 'r1' },
			'ne'
		);
		expect(voice.main?.value).toBe('आज मौसम सफा छ।');
		expect(voice.main?.lang).toBe('ne');

		const correction = buildStageContent(
			'word_correction',
			{ observed: 'परीक्छा', corrected: 'परीक्षा', roman: 'pariksha' },
			'en'
		);
		expect(correction.prompt?.value).toBe('परीक्छा');
		expect(correction.prompt?.struck).toBe(true);
		expect(correction.main?.value).toBe('परीक्षा');
	});
});

describe('plain user-facing labels', () => {
	it('avoid em dashes and banned jargon across all visible labels', () => {
		const visibleStrings: string[] = [
			...MODES.flatMap((m: Mode) => [...questionForMode(m)]),
			...QUICK_REJECT_REASONS.flatMap((r) => [...r.label]),
			...moreToolChoices(true).flatMap((c) => [...c.title, ...c.purpose]),
			...OLDER_TOOL_LINKS.flatMap((l) => [...l.title, ...l.purpose]),
			...Object.values(ACTOR_LABELS).flatMap((b) => [...b]),
			...Object.values(VERDICT_LABELS).flatMap((b) => [...b]),
			...Object.values(REPORT_LABELS).flatMap((b) => [...b])
		];

		for (const text of visibleStrings) {
			expect(text).not.toContain('\u2014');
			expect(text).not.toContain('\u2013');
			expect(text.toLowerCase()).not.toMatch(/\b(queue|pii|console)\b/);
		}
	});
});
