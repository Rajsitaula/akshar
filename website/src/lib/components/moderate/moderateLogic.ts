/**
 * Pure decision, wording, safety, and paging helpers for /moderate.
 * Kept free of Svelte state so every rule can be tested on its own.
 */
import type { SubmissionStatus } from '$lib/client/api';
import {
	allowedDecisions,
	say,
	type Bilingual,
	type Decision,
	type Locale,
	type Mode,
	type ModerationDetail
} from '$lib/client/account';
import { payloadLines } from '$lib/client/payload';
import type { BuddyMood } from '$lib/components/play/KeyBuddy.svelte';
import { regionLabel } from '$lib/vocabTaxonomy';

export const DEFAULT_REASONS: Record<Decision, string> = {
	accept: 'Approved by moderator',
	reject: 'Rejected by moderator',
	release: 'Released back to queue',
	reopen: 'Reopened for fresh review'
};

export interface QuickRejectReason {
	label: Bilingual;
	/** Exact string sent to POST /api/v1/mod/submissions/:id/decision. */
	reason: string;
	voiceOnly?: boolean;
	tone?: 'danger' | 'neutral';
}

export const QUICK_REJECT_REASONS: readonly QuickRejectReason[] = [
	{
		label: ['Wrong or inaccurate', 'गलत वा अशुद्ध'],
		reason: 'Incorrect or inaccurate Nepali submission'
	},
	{
		label: ['Unclear audio', 'अस्पष्ट आवाज'],
		reason: 'Audio is unclear, noisy, or cut off',
		voiceOnly: true
	},
	{
		label: ['Spam or nonsense', 'स्प्याम वा अर्थहीन'],
		reason: 'Spam or nonsensical content'
	},
	{
		label: ['Personal info', 'व्यक्तिगत विवरण'],
		reason: 'Contains personal or private information (PII)',
		tone: 'danger'
	},
	{
		label: ['Wrong language', 'गलत भाषा'],
		reason: 'Does not match the requested language or prompt'
	}
];

export function rejectReasonsFor(isVoice: boolean): QuickRejectReason[] {
	return QUICK_REJECT_REASONS.filter((preset) => !preset.voiceOnly || isVoice);
}

const MODE_QUESTIONS: Record<Mode, Bilingual> = {
	transliteration: ['Does the Nepali match?', 'के यो नेपाली मिल्छ?'],
	reverse_transliteration: ['Does the English spelling match?', 'के यो अङ्ग्रेजी हिज्जे मिल्छ?'],
	// The entry is someone's answer about a word, and that answer can be "Wrong spelling".
	vocabulary_verify: ['Is this answer right?', 'के यो उत्तर सही छ?'],
	word_correction: ['Is this fix right?', 'के यो सुधार सही छ?'],
	best_suggestion: ['Is this the right pick?', 'के यो छनोट सही छ?'],
	translation: ['Does this translation match?', 'के यो अनुवाद मिल्छ?'],
	sentence_improvement: ['Is this sentence better?', 'के यो वाक्य अझ राम्रो छ?'],
	voice_prompt: ['Does the voice match the sentence?', 'के आवाज यो वाक्यसँग मिल्छ?']
};

export function questionForMode(mode: Mode): Bilingual {
	return MODE_QUESTIONS[mode] ?? ['Does this look right?', 'के यो ठीक छ?'];
}

export function extractRecordingId(payload: Record<string, unknown> | null | undefined): string | null {
	const raw = payload?.recordingId;
	return typeof raw === 'string' && raw.trim().length > 0 ? raw : null;
}

export function isVoiceSubmission(
	mode: Mode,
	payload: Record<string, unknown> | null | undefined
): boolean {
	return mode === 'voice_prompt' || extractRecordingId(payload) !== null;
}

export interface DecisionControlsInput {
	status: SubmissionStatus;
	mode: Mode;
	payload: Record<string, unknown> | null | undefined;
	authorUserId: string | null | undefined;
	viewerUserId: string | null | undefined;
	audioPlayed: boolean;
	busy: boolean;
	canSkip: boolean;
}

export interface DecisionControls {
	own: boolean;
	decisions: Decision[];
	isVoice: boolean;
	recordingId: string | null;
	/** True when Good is blocked because this recording has not started playing yet. */
	audioBlocksGood: boolean;
	showGood: boolean;
	goodEnabled: boolean;
	showNotGood: boolean;
	notGoodEnabled: boolean;
	showSkip: boolean;
	skipEnabled: boolean;
	secondaryDecisions: Decision[];
	finalized: boolean;
}

export function computeDecisionControls(input: DecisionControlsInput): DecisionControls {
	const own =
		input.authorUserId != null &&
		input.viewerUserId != null &&
		input.authorUserId === input.viewerUserId;
	const decisions = allowedDecisions(input.status);
	const recordingId = extractRecordingId(input.payload);
	const isVoice = isVoiceSubmission(input.mode, input.payload);
	const audioBlocksGood = isVoice && !input.audioPlayed;

	const showGood = !own && decisions.includes('accept');
	const showNotGood = !own && decisions.includes('reject');
	const secondaryDecisions = own ? [] : decisions.filter((d) => d !== 'accept' && d !== 'reject');

	return {
		own,
		decisions,
		isVoice,
		recordingId,
		audioBlocksGood,
		showGood,
		goodEnabled: showGood && !input.busy && !audioBlocksGood,
		showNotGood,
		notGoodEnabled: showNotGood && !input.busy,
		showSkip: input.canSkip,
		skipEnabled: input.canSkip && !input.busy,
		secondaryDecisions,
		finalized: !own && decisions.length === 0
	};
}

/** Exact reason-resolution rule used when sending a moderation decision. */
export function buildDecisionReason(
	decision: Decision,
	customNote: string,
	overrideReason?: string
): string {
	if (overrideReason !== undefined) return overrideReason;
	const custom = customNote.trim();
	return [...custom].length >= 3 ? custom : DEFAULT_REASONS[decision];
}

export interface UrgentContext {
	openPersonalDataReports: ModerationDetail['reports'];
	openOtherReports: ModerationDetail['reports'];
	appeals: ModerationDetail['appeals'];
	hasUrgent: boolean;
}

export function summarizeUrgentContext(
	detail: Pick<ModerationDetail, 'reports' | 'appeals'> | null | undefined
): UrgentContext {
	if (!detail) {
		return {
			openPersonalDataReports: [],
			openOtherReports: [],
			appeals: [],
			hasUrgent: false
		};
	}
	const openReports = detail.reports.filter((r) => !r.resolvedAt);
	const openPersonalDataReports = openReports.filter((r) => r.reason === 'pii');
	const openOtherReports = openReports.filter((r) => r.reason !== 'pii');
	const appeals = detail.appeals;
	return {
		openPersonalDataReports,
		openOtherReports,
		appeals,
		hasUrgent:
			openPersonalDataReports.length > 0 || openOtherReports.length > 0 || appeals.length > 0
	};
}

export type NextAfterDecideResult =
	| { action: 'select'; nextId: string; removeDecided: boolean }
	| { action: 'load_more'; removeDecided: boolean }
	| { action: 'empty'; removeDecided: boolean }
	| { action: 'stay'; nextId: string; removeDecided: false };

export function nextAfterDecide(input: {
	ids: readonly string[];
	decidedId: string;
	statusFilter: SubmissionStatus | '';
	hasCursor: boolean;
}): NextAfterDecideResult {
	const idx = input.ids.indexOf(input.decidedId);
	if (input.statusFilter === '') {
		const remaining = input.ids.filter((id) => id !== input.decidedId);
		if (remaining.length > 0) {
			const nextIdx = Math.min(Math.max(idx, 0), remaining.length - 1);
			return { action: 'select', nextId: remaining[nextIdx], removeDecided: true };
		}
		if (input.hasCursor) {
			return { action: 'load_more', removeDecided: true };
		}
		return { action: 'empty', removeDecided: true };
	}

	if (idx >= 0 && idx + 1 < input.ids.length) {
		return { action: 'select', nextId: input.ids[idx + 1], removeDecided: false };
	}
	if (input.hasCursor) {
		return { action: 'load_more', removeDecided: false };
	}
	return { action: 'stay', nextId: input.decidedId, removeDecided: false };
}

export type NextAfterSkipResult =
	| { action: 'select'; nextId: string }
	| { action: 'load_more' }
	| { action: 'none' };

export function canSkipItem(itemCount: number, hasCursor: boolean): boolean {
	return itemCount > 1 || (itemCount >= 1 && hasCursor);
}

export function nextAfterSkip(input: {
	ids: readonly string[];
	currentId: string | null;
	hasCursor: boolean;
}): NextAfterSkipResult {
	const { ids, currentId, hasCursor } = input;
	if (ids.length === 0) return { action: 'none' };
	const idx = currentId ? ids.indexOf(currentId) : -1;
	if (idx >= 0 && idx + 1 < ids.length) {
		return { action: 'select', nextId: ids[idx + 1] };
	}
	if (hasCursor) {
		return { action: 'load_more' };
	}
	if (ids.length > 1) {
		return { action: 'select', nextId: ids[0] };
	}
	return { action: 'none' };
}

export interface BuddyMoodInput {
	loading: boolean;
	busy: boolean;
	hasError: boolean;
	empty: boolean;
	playingAudio: boolean;
	choosingReason: boolean;
	ownEntry: boolean;
	justDecided: boolean;
}

export function pickBuddyMood(input: BuddyMoodInput): BuddyMood {
	if (input.empty) return 'happy';
	if (input.loading || input.busy || input.hasError) return 'think';
	if (input.playingAudio) return 'listen';
	if (input.choosingReason) return 'think';
	if (input.ownEntry) return 'rest';
	if (input.justDecided) return 'happy';
	return 'idle';
}

export type ModerateSectionId =
	| 'check'
	| 'list'
	| 'voice_dashboard'
	| 'translit_dashboard'
	| 'voice_config'
	| 'tasks'
	| 'snapshots';

export interface MoreToolChoice {
	id: Exclude<ModerateSectionId, 'check'>;
	title: Bilingual;
	purpose: Bilingual;
	adminOnly: boolean;
}

const ALL_MORE_TOOL_CHOICES: readonly MoreToolChoice[] = [
	{
		id: 'list',
		title: ['List and filters', 'सूची र छनोट'],
		purpose: ['Filter by status or type, or pick any entry.', 'अवस्था वा प्रकार छान्नुहोस् वा सूचीबाट हेर्नुहोस्।'],
		adminOnly: false
	},
	{
		id: 'voice_dashboard',
		title: ['Voice Lab tools', 'स्वर प्रयोगशाला उपकरण'],
		purpose: ['Check voice recordings, stats, and bulk tools.', 'आवाज रेकर्डिङ, तथ्याङ्क र समूह कार्य हेर्नुहोस्।'],
		adminOnly: false
	},
	{
		id: 'translit_dashboard',
		title: ['Roman-Nepali dataset', 'रोमन-नेपाली डेटासेट'],
		purpose: ['Check sentence pairs, edits, and dataset stats.', 'वाक्य जोडी, सुधार र डेटासेट तथ्याङ्क हेर्नुहोस्।'],
		adminOnly: false
	},
	{
		id: 'voice_config',
		title: ['Limits and blocked words', 'सीमा र रोकिएका शब्द'],
		purpose: ['Change voice limits and the blocked word list.', 'आवाज सीमा र रोकिएका शब्दको सूची बदल्नुहोस्।'],
		adminOnly: true
	},
	{
		id: 'tasks',
		title: ['Tasks', 'कार्यहरू'],
		purpose: ['Create, publish, or retire practice tasks.', 'अभ्यास कार्य बनाउनुहोस्, प्रकाशित गर्नुहोस् वा हटाउनुहोस्।'],
		adminOnly: true
	},
	{
		id: 'snapshots',
		title: ['Snapshots', 'स्न्यापसट'],
		purpose: ['Freeze and download approved data.', 'स्वीकृत डेटा बन्द गरेर डाउनलोड गर्नुहोस्।'],
		adminOnly: true
	}
];

export function moreToolChoices(isAdmin: boolean): MoreToolChoice[] {
	return ALL_MORE_TOOL_CHOICES.filter((choice) => !choice.adminOnly || isAdmin);
}

export interface OlderToolLink {
	href: string;
	title: Bilingual;
	purpose: Bilingual;
}

export const OLDER_TOOL_LINKS: readonly OlderToolLink[] = [
	{
		href: '/admin',
		title: ['Older Lab list', 'पुरानो ल्याब सूची'],
		purpose: ['Open the older review page and admin sign-in.', 'पुरानो समीक्षा पृष्ठ र प्रशासक साइन इन खोल्नुहोस्।']
	},
	{
		href: '/admin/vocabulary',
		title: ['Word list tool', 'शब्दावली उपकरण'],
		purpose: ['Check and edit older word suggestions.', 'पुराना शब्द सुझाव हेर्नुहोस् र सच्याउनुहोस्।']
	}
];

// Plain labels for details/history and stage display.
export const ACTOR_LABELS: Record<string, Bilingual> = {
	system: ['Automatic check', 'स्वचालित जाँच'],
	community: ['Community review', 'सामुदायिक समीक्षा'],
	moderator: ['Moderator', 'मोडरेटर'],
	user: ['Author', 'योगदानकर्ता']
};

export const VERDICT_LABELS: Record<string, Bilingual> = {
	agree: ['Agree', 'सहमत'],
	disagree: ['Disagree', 'असहमत'],
	unsure: ['Unsure', 'निश्चित छैन']
};

export const REPORT_LABELS: Record<string, Bilingual> = {
	spam: ['Spam', 'स्प्याम'],
	pii: ['Personal info', 'व्यक्तिगत विवरण'],
	abusive: ['Rude or harmful', 'अपमानजनक'],
	wrong_language: ['Wrong language', 'गलत भाषा'],
	copyright: ['Copyright', 'प्रतिलिपि अधिकार'],
	other: ['Other', 'अन्य']
};

const VOCAB_VERDICT_LABELS: Record<string, Bilingual> = {
	valid: ['Yes, real word', 'हो, सही शब्द हो'],
	regional: ['Local or regional', 'स्थानीय वा क्षेत्रीय'],
	misspelling: ['Wrong spelling', 'हिज्जे गलत छ'],
	not_a_word: ['Not a word', 'शब्द होइन']
};

const SENTENCE_CATEGORY_LABELS: Record<string, Bilingual> = {
	spelling: ['Spelling', 'हिज्जे'],
	grammar: ['Grammar', 'व्याकरण'],
	word_choice: ['Better word', 'राम्रो शब्द'],
	punctuation: ['Punctuation', 'विरामचिह्न'],
	naturalness: ['Sounds smoother', 'अझ स्वाभाविक']
};

export interface StagePiece {
	label?: string;
	value: string;
	lang: string | null;
	struck?: boolean;
	/** Part of what is being judged, so it is shown large. */
	strong?: boolean;
}

export interface StageContent {
	erased: boolean;
	/** Optional prompt/original text shown above the main answer. */
	prompt: StagePiece | null;
	/** The main large text the volunteer is judging. */
	main: StagePiece | null;
	/** Short supporting lines (e.g. verdict, alternatives, context). */
	extras: StagePiece[];
}

function str(payload: Record<string, unknown>, key: string): string {
	const v = payload[key];
	return typeof v === 'string' ? v.trim() : '';
}

function strList(payload: Record<string, unknown>, key: string): string[] {
	const v = payload[key];
	if (!Array.isArray(v)) return [];
	return v.filter((x): x is string => typeof x === 'string' && x.trim().length > 0).map((x) => x.trim());
}

/** Builds clean, large-text stage pieces for each submission mode. */
export function buildStageContent(
	mode: Mode,
	payload: Record<string, unknown> | null,
	locale: Locale
): StageContent {
	if (!payload) {
		return { erased: true, prompt: null, main: null, extras: [] };
	}

	const t = (en: string, ne: string) => say(locale, [en, ne]);
	const extras: StagePiece[] = [];

	switch (mode) {
		case 'voice_prompt': {
			const promptText = str(payload, 'promptText');
			const reference = str(payload, 'reference');
			if (!promptText && !reference) break;
			if (reference) {
				extras.push({ label: t('Spoken Nepali', 'बोलिने नेपाली'), value: reference, lang: 'ne' });
			}
			return {
				erased: false,
				prompt: null,
				main: { value: promptText || reference, lang: 'ne' },
				extras
			};
		}
		case 'vocabulary_verify': {
			const word = str(payload, 'word');
			const verdictKey = str(payload, 'verdict');
			const correction = str(payload, 'correction');
			const region = str(payload, 'region');
			if (!word) break;
			if (verdictKey) {
				const verdictText = Object.hasOwn(VOCAB_VERDICT_LABELS, verdictKey)
					? say(locale, VOCAB_VERDICT_LABELS[verdictKey])
					: verdictKey.replaceAll('_', ' ');
				extras.push({ label: t('Answer', 'उत्तर'), value: verdictText, lang: null, strong: true });
			}
			if (correction) {
				extras.push({ label: t('Right spelling', 'सही हिज्जे'), value: correction, lang: 'ne', strong: true });
			}
			if (region) {
				extras.push({ label: t('Place', 'ठाउँ'), value: regionLabel(region, locale), lang: null });
			}
			return { erased: false, prompt: null, main: { label: t('Word', 'शब्द'), value: word, lang: 'ne' }, extras };
		}
		case 'transliteration': {
			const roman = str(payload, 'roman');
			const devanagari = str(payload, 'devanagari');
			const alts = strList(payload, 'alternatives');
			if (!roman && !devanagari) break;
			if (alts.length > 0) {
				extras.push({ label: t('Also written', 'अन्य हिज्जे'), value: alts.join(', '), lang: 'ne-Latn' });
			}
			return {
				erased: false,
				prompt: roman ? { label: t('English letters', 'अङ्ग्रेजी अक्षर'), value: roman, lang: 'ne-Latn' } : null,
				main: devanagari
					? { label: t('Nepali', 'नेपाली'), value: devanagari, lang: 'ne' }
					: { value: roman, lang: 'ne-Latn' },
				extras
			};
		}
		case 'reverse_transliteration': {
			const devanagari = str(payload, 'devanagari');
			const roman = str(payload, 'roman');
			const alts = strList(payload, 'alternatives');
			if (!roman && !devanagari) break;
			if (alts.length > 0) {
				extras.push({ label: t('Also written', 'अन्य हिज्जे'), value: alts.join(', '), lang: 'ne-Latn' });
			}
			return {
				erased: false,
				prompt: devanagari ? { label: t('Nepali', 'नेपाली'), value: devanagari, lang: 'ne' } : null,
				main: roman
					? { label: t('English letters', 'अङ्ग्रेजी अक्षर'), value: roman, lang: 'ne-Latn' }
					: { value: devanagari, lang: 'ne' },
				extras
			};
		}
		case 'word_correction': {
			const observed = str(payload, 'observed');
			const corrected = str(payload, 'corrected');
			const roman = str(payload, 'roman');
			const context = str(payload, 'context');
			if (!observed && !corrected) break;
			if (roman) extras.push({ label: t('Typed as', 'टाइप गरिएको'), value: roman, lang: 'ne-Latn' });
			if (context) extras.push({ label: t('Sentence', 'वाक्य'), value: context, lang: 'ne' });
			return {
				erased: false,
				prompt: observed ? { label: t('Before', 'पहिले'), value: observed, lang: 'ne', struck: true } : null,
				main: corrected
					? { label: t('Fix', 'सुधार'), value: corrected, lang: 'ne' }
					: { value: observed, lang: 'ne' },
				extras
			};
		}
		case 'best_suggestion': {
			const input = str(payload, 'input');
			const noneFit = payload.noneFit === true;
			const chosen = noneFit ? t('None of these', 'यीमध्ये कुनै होइन') : str(payload, 'chosen');
			const offered = strList(payload, 'offered');
			if (!input && !chosen) break;
			if (offered.length > 0) {
				extras.push({ label: t('Choices', 'विकल्पहरू'), value: offered.join(', '), lang: 'ne' });
			}
			return {
				erased: false,
				prompt: input ? { label: t('Typed', 'टाइप गरिएको'), value: input, lang: 'ne-Latn' } : null,
				main: chosen
					? { label: t('Picked', 'रोजिएको'), value: chosen, lang: noneFit ? null : 'ne' }
					: { value: input, lang: 'ne-Latn' },
				extras
			};
		}
		case 'translation': {
			const sourceText = str(payload, 'sourceText');
			const targetText = str(payload, 'targetText');
			const sourceLang = str(payload, 'sourceLang') || null;
			const targetLang = str(payload, 'targetLang') || null;
			if (!sourceText && !targetText) break;
			return {
				erased: false,
				prompt: sourceText ? { label: t('Original', 'मूल पाठ'), value: sourceText, lang: sourceLang } : null,
				main: targetText
					? { label: t('Translation', 'अनुवाद'), value: targetText, lang: targetLang }
					: { value: sourceText, lang: sourceLang },
				extras
			};
		}
		case 'sentence_improvement': {
			const original = str(payload, 'original');
			const improved = str(payload, 'improved');
			const categories = strList(payload, 'categories');
			if (!original && !improved) break;
			if (categories.length > 0) {
				const mapped = categories.map((c) =>
					Object.hasOwn(SENTENCE_CATEGORY_LABELS, c)
						? say(locale, SENTENCE_CATEGORY_LABELS[c])
						: c.replaceAll('_', ' ')
				);
				extras.push({ label: t('Changed', 'सुधार'), value: mapped.join(', '), lang: null });
			}
			return {
				erased: false,
				prompt: original ? { label: t('Original', 'मूल वाक्य'), value: original, lang: 'ne' } : null,
				main: improved
					? { label: t('Improved', 'सुधारिएको वाक्य'), value: improved, lang: 'ne' }
					: { value: original, lang: 'ne' },
				extras
			};
		}
	}

	// Fallback for unexpected/partial payloads.
	const lines = payloadLines(mode, payload, locale);
	if (lines.length === 0) {
		return { erased: true, prompt: null, main: null, extras: [] };
	}
	const [first, ...rest] = lines;
	return {
		erased: false,
		prompt: null,
		main: { label: say(locale, first.label), value: first.value, lang: first.lang },
		extras: rest.map((line) => ({ label: say(locale, line.label), value: line.value, lang: line.lang }))
	};
}
