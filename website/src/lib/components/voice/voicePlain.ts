/*
 * Plain-language helpers for the Voice Lab and "Listen to others" flows.
 * Keeps status labels, sentence kinds, and verification payloads consistent and testable.
 */

import type { VoiceLifecycleState, VoiceVerifyVerdict } from '$lib/client/api';

export type PlainStatusKey = 'waiting' | 'accepted' | 'not_clear' | 'withdrawn' | 'deleted';

export interface PlainStatus {
	key: PlainStatusKey;
	en: string;
	ne: string;
	tone: 'neutral' | 'success' | 'danger';
}

export interface RecordingStatusInput {
	state: 'awaiting_upload' | 'stored' | 'invalid' | 'withdrawn' | 'purged';
	lifecycleState?: VoiceLifecycleState;
	reviewStatus: string | null;
}

export function plainRecordingStatus(row: RecordingStatusInput): PlainStatus {
	if (row.state === 'purged') {
		return { key: 'deleted', en: 'Deleted', ne: 'मेटाइएको', tone: 'neutral' };
	}
	if (
		row.state === 'withdrawn' ||
		row.reviewStatus === 'withdrawn' ||
		row.lifecycleState === 'WITHDRAWN'
	) {
		return { key: 'withdrawn', en: 'Removed', ne: 'हटाइएको', tone: 'danger' };
	}
	switch (row.lifecycleState) {
		case 'HUMAN_VERIFIED':
		case 'TRAINING_APPROVED':
		case 'EVALUATION_RESERVED':
			return { key: 'accepted', en: 'Accepted', ne: 'स्वीकृत', tone: 'success' };
		case 'REJECTED':
			return { key: 'not_clear', en: 'Not clear enough', ne: 'स्पष्ट भएन', tone: 'danger' };
		case 'RAW':
		case 'PROCESSING':
		case 'PENDING_VERIFICATION':
		case 'NEEDS_ADDITIONAL_REVIEW':
		case 'TRANSCRIPT_CORRECTION_REQUIRED':
		case 'QUARANTINED':
			return { key: 'waiting', en: 'Waiting', ne: 'प्रतीक्षामा', tone: 'neutral' };
		default:
			if (row.reviewStatus === 'accepted') {
				return { key: 'accepted', en: 'Accepted', ne: 'स्वीकृत', tone: 'success' };
			}
			if (row.reviewStatus === 'rejected') {
				return { key: 'not_clear', en: 'Not clear enough', ne: 'स्पष्ट भएन', tone: 'danger' };
			}
			return { key: 'waiting', en: 'Waiting', ne: 'प्रतीक्षामा', tone: 'neutral' };
	}
}

export type RecordingWithdrawKind = 'withdraw_training' | 'withdraw_public' | 'withdraw_attribution';

export interface RecordingPermissionsInput {
	state: 'awaiting_upload' | 'stored' | 'invalid' | 'withdrawn' | 'purged';
	allowTrainingEval: boolean;
	allowPublicDataset: boolean;
	allowAttribution: boolean;
}

/** Withdrawal actions tucked behind a recording's quiet More menu (Delete stays visible directly). */
export function recordingWithdrawKinds(row: RecordingPermissionsInput): RecordingWithdrawKind[] {
	if (row.state !== 'stored') return [];
	const kinds: RecordingWithdrawKind[] = [];
	if (row.allowTrainingEval) kinds.push('withdraw_training');
	if (row.allowPublicDataset) kinds.push('withdraw_public');
	if (row.allowAttribution) kinds.push('withdraw_attribution');
	return kinds;
}

export interface SentenceKindOption {
	id: string;
	en: string;
	ne: string;
}

/** Sentence categories kept under More; API category IDs stay unchanged. */
export const READ_SENTENCE_KINDS: readonly SentenceKindOption[] = [
	{ id: '', en: 'All', ne: 'सबै' },
	{ id: 'everyday', en: 'Everyday', ne: 'दैनिक' },
	{ id: 'literary', en: 'Stories', ne: 'कथा र कविता' },
	{ id: 'regional', en: 'Regional', ne: 'क्षेत्रीय' },
	{ id: 'numbers_dates', en: 'Numbers and dates', ne: 'अङ्क र मिति' },
	{ id: 'addresses', en: 'Places', ne: 'ठाउँ र ठेगाना' },
	{ id: 'technical', en: 'Work and tech', ne: 'काम र प्रविधि' },
	{ id: 'names', en: 'Names', ne: 'नाम' },
	{ id: 'code_mixed', en: 'Nepali and English', ne: 'नेपाली र अङ्ग्रेजी' }
] as const;

export interface NoReasonChoice {
	verdict: Exclude<VoiceVerifyVerdict, 'exact_match' | 'skip'>;
	key: string;
	en: string;
	ne: string;
	needsTextBox: boolean;
	needsConfirm: boolean;
	tone: 'caution' | 'neutral' | 'danger';
}

/** Choices shown only after the listener taps No. */
export const NO_VERIFY_CHOICES: readonly NoReasonChoice[] = [
	{
		verdict: 'partial_match',
		key: '2',
		en: 'Almost right, small mistake',
		ne: 'लगभग मिल्यो, सानो गल्ती छ',
		needsTextBox: true,
		needsConfirm: false,
		tone: 'caution'
	},
	{
		verdict: 'mismatch',
		key: '3',
		en: 'Different words',
		ne: 'अर्कै कुरा बोलिएको छ',
		needsTextBox: true,
		needsConfirm: false,
		tone: 'caution'
	},
	{
		verdict: 'poor_audio',
		key: '4',
		en: 'Not clear or too noisy',
		ne: 'आवाज स्पष्ट छैन वा हल्ला छ',
		needsTextBox: false,
		needsConfirm: false,
		tone: 'neutral'
	},
	{
		verdict: 'personal_info',
		key: '6',
		en: 'Has private info (name, phone, address)',
		ne: 'व्यक्तिगत जानकारी छ (नाम, फोन, ठेगाना)',
		needsTextBox: false,
		needsConfirm: true,
		tone: 'danger'
	},
	{
		verdict: 'inappropriate',
		key: '5',
		en: 'Rude or harmful',
		ne: 'आपत्तिजनक वा नराम्रो कुरा छ',
		needsTextBox: false,
		needsConfirm: true,
		tone: 'danger'
	}
] as const;

/** Build the vote fields expected by POST /api/v1/voice/verify/:id/vote. */
export function buildVoiceVoteFields(
	verdict: VoiceVerifyVerdict,
	proposedTranscript: string
): {
	verdict: VoiceVerifyVerdict;
	audioQualityOk: boolean | undefined;
	transcriptCorrect: boolean | undefined;
	proposedTranscript: string | undefined;
} {
	const cleaned = proposedTranscript.normalize('NFC').replace(/\s+/g, ' ').trim();
	const audioQualityOk =
		verdict === 'poor_audio' ? false : verdict === 'skip' ? undefined : true;
	const transcriptCorrect =
		verdict === 'exact_match'
			? true
			: verdict === 'partial_match' || verdict === 'mismatch'
				? false
				: undefined;
	return {
		verdict,
		audioQualityOk,
		transcriptCorrect,
		proposedTranscript:
			(verdict === 'partial_match' || verdict === 'mismatch') && cleaned ? cleaned : undefined
	};
}

/** Real everyday Nepali sentence used as an example on the signed-out Voice Lab screen. */
export const VOICE_EXAMPLE_SENTENCE = 'ओहो, आज त बिहानैदेखि कस्तो चिसो हावा चलेको छ है!';
