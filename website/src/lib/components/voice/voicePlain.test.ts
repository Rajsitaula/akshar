import { describe, expect, it } from 'vitest';
import {
	buildVoiceVoteFields,
	NO_VERIFY_CHOICES,
	plainRecordingStatus,
	READ_SENTENCE_KINDS,
	recordingWithdrawKinds
} from './voicePlain';

const BANNED_WORDS = [
	'transliteration',
	'romanized',
	'unicode',
	'dataset',
	'verify',
	'prompt',
	'session',
	'cc0',
	'asr',
	'metadata',
	'contribute',
	'submission'
];

describe('plainRecordingStatus', () => {
	it('maps review and lifecycle states into plain words', () => {
		expect(
			plainRecordingStatus({
				state: 'stored',
				lifecycleState: 'PENDING_VERIFICATION',
				reviewStatus: 'pending'
			})
		).toMatchObject({ key: 'waiting', en: 'Waiting', ne: 'प्रतीक्षामा' });

		expect(
			plainRecordingStatus({
				state: 'stored',
				lifecycleState: 'PROCESSING',
				reviewStatus: null
			})
		).toMatchObject({ key: 'waiting', en: 'Waiting' });

		expect(
			plainRecordingStatus({
				state: 'stored',
				lifecycleState: 'QUARANTINED',
				reviewStatus: null
			})
		).toMatchObject({ key: 'waiting', en: 'Waiting' });

		expect(
			plainRecordingStatus({
				state: 'stored',
				lifecycleState: 'HUMAN_VERIFIED',
				reviewStatus: 'accepted'
			})
		).toMatchObject({ key: 'accepted', en: 'Accepted', ne: 'स्वीकृत', tone: 'success' });

		expect(
			plainRecordingStatus({
				state: 'stored',
				lifecycleState: 'TRAINING_APPROVED',
				reviewStatus: 'accepted'
			})
		).toMatchObject({ key: 'accepted', tone: 'success' });

		expect(
			plainRecordingStatus({
				state: 'stored',
				lifecycleState: 'REJECTED',
				reviewStatus: 'rejected'
			})
		).toMatchObject({ key: 'not_clear', en: 'Not clear enough', ne: 'स्पष्ट भएन', tone: 'danger' });

		expect(
			plainRecordingStatus({
				state: 'purged',
				reviewStatus: null
			})
		).toMatchObject({ key: 'deleted', en: 'Deleted' });

		expect(
			plainRecordingStatus({
				state: 'withdrawn',
				reviewStatus: 'withdrawn'
			})
		).toMatchObject({ key: 'withdrawn', en: 'Removed', tone: 'danger' });
	});

	it('falls back to reviewStatus when lifecycleState is absent', () => {
		expect(plainRecordingStatus({ state: 'stored', reviewStatus: 'accepted' }).key).toBe('accepted');
		expect(plainRecordingStatus({ state: 'stored', reviewStatus: 'rejected' }).key).toBe('not_clear');
		expect(plainRecordingStatus({ state: 'stored', reviewStatus: null }).key).toBe('waiting');
	});
});

describe('recordingWithdrawKinds', () => {
	it('returns only active permissions for stored recordings', () => {
		expect(
			recordingWithdrawKinds({
				state: 'stored',
				allowTrainingEval: true,
				allowPublicDataset: true,
				allowAttribution: false
			})
		).toEqual(['withdraw_training', 'withdraw_public']);

		expect(
			recordingWithdrawKinds({
				state: 'purged',
				allowTrainingEval: true,
				allowPublicDataset: true,
				allowAttribution: true
			})
		).toEqual([]);
	});
});

describe('buildVoiceVoteFields', () => {
	it('builds exact API payloads for Yes, No reasons, and Skip', () => {
		expect(buildVoiceVoteFields('exact_match', 'ignored text')).toEqual({
			verdict: 'exact_match',
			audioQualityOk: true,
			transcriptCorrect: true,
			proposedTranscript: undefined
		});

		expect(buildVoiceVoteFields('partial_match', '  आज   बिहान  ')).toEqual({
			verdict: 'partial_match',
			audioQualityOk: true,
			transcriptCorrect: false,
			proposedTranscript: 'आज बिहान'
		});

		expect(buildVoiceVoteFields('mismatch', '   ')).toEqual({
			verdict: 'mismatch',
			audioQualityOk: true,
			transcriptCorrect: false,
			proposedTranscript: undefined
		});

		expect(buildVoiceVoteFields('poor_audio', '')).toEqual({
			verdict: 'poor_audio',
			audioQualityOk: false,
			transcriptCorrect: undefined,
			proposedTranscript: undefined
		});

		expect(buildVoiceVoteFields('skip', '')).toEqual({
			verdict: 'skip',
			audioQualityOk: undefined,
			transcriptCorrect: undefined,
			proposedTranscript: undefined
		});
	});
});

describe('plain labels stay free of banned jargon and em dashes', () => {
	it('keeps all sentence kinds and verification labels plain', () => {
		const texts = [
			...READ_SENTENCE_KINDS.flatMap((k) => [k.en, k.ne]),
			...NO_VERIFY_CHOICES.flatMap((c) => [c.en, c.ne])
		];
		for (const text of texts) {
			expect(text).not.toContain('\u2014');
			const lower = text.toLowerCase();
			for (const word of BANNED_WORDS) {
				expect(lower).not.toMatch(new RegExp(`\\b${word}\\b`));
			}
		}
		expect(READ_SENTENCE_KINDS.map((k) => k.id)).toEqual([
			'',
			'everyday',
			'literary',
			'regional',
			'numbers_dates',
			'addresses',
			'technical',
			'names',
			'code_mixed'
		]);
	});
});
