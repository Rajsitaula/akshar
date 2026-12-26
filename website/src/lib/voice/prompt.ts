/**
 * How a Voice Lab prompt is to be read, so the page can label it. A task declares `kind` (and a
 * Romanized one its Nepali `reference`); without it, Devanagari is classified from its shape and
 * Latin text is not guessed to be Romanized Nepali or English.
 */

export type PromptKind = 'nepali_sentence' | 'numbers_words' | 'romanized' | 'english' | 'latin';

export interface VoicePromptView {
	kind: PromptKind;
	text: string;
	/** The Nepali to say, for a Romanized prompt. */
	reference: string | null;
	minSeconds: number;
	maxSeconds: number;
}

const DEVANAGARI = /[\u0900-\u097F]/;

function classify(text: string): PromptKind {
	if (!DEVANAGARI.test(text)) return /\p{L}/u.test(text) ? 'latin' : 'numbers_words';
	const words = text.split(/[\s,;]+/).filter(Boolean);
	const digits = words.filter((word) => /^[\d०-९.:/%-]+$/.test(word)).length;
	const sentence = /[।॥?!]/.test(text);
	return digits * 2 >= words.length || (!sentence && words.length <= 3)
		? 'numbers_words'
		: 'nepali_sentence';
}

export function describePrompt(payload: Record<string, unknown>): VoicePromptView {
	const string = (value: unknown) => (typeof value === 'string' ? value.trim() : '');
	const number = (value: unknown) => (typeof value === 'number' && value > 0 ? value : 0);
	const text = string(payload.text);
	const declared = string(payload.kind);
	const kind: PromptKind =
		declared === 'romanized' ||
		declared === 'english' ||
		declared === 'nepali_sentence' ||
		declared === 'numbers_words'
			? declared
			: declared === 'vocabulary' || declared === 'numbers'
				? 'numbers_words'
				: classify(text);
	return {
		kind,
		text,
		reference: string(payload.reference) || null,
		minSeconds: number(payload.minSeconds),
		maxSeconds: number(payload.maxSeconds)
	};
}
