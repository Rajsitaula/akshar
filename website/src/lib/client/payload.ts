/** Turns a Lab payload into labelled lines, for the author's list and the moderation console. */
import { regionLabel } from '$lib/vocabTaxonomy';
import type { Bilingual, Locale, Mode } from './account';

export interface PayloadLine {
	label: Bilingual;
	value: string;
	/** Language of the value, or null for a value in the interface language. */
	lang: string | null;
}

type Kind = 'ne' | 'roman' | 'side' | 'text';
const FIELDS: Record<Mode, [field: string, kind: Kind, en: string, ne: string][]> = {
	transliteration: [
		['roman', 'roman', 'Romanized', 'रोमन'],
		['devanagari', 'ne', 'Nepali', 'नेपाली'],
		['alternatives', 'roman', 'Also written', 'अन्य हिज्जे']
	],
	reverse_transliteration: [
		['devanagari', 'ne', 'Nepali', 'नेपाली'],
		['roman', 'roman', 'Romanized', 'रोमन'],
		['alternatives', 'roman', 'Also written', 'अन्य हिज्जे']
	],
	translation: [
		['sourceText', 'side', 'Original', 'मूल पाठ'],
		['targetText', 'side', 'Translation', 'अनुवाद']
	],
	word_correction: [
		['observed', 'ne', 'Seen', 'देखिएको'],
		['corrected', 'ne', 'Corrected', 'सुधारिएको'],
		['roman', 'roman', 'Typed as', 'टाइप गरिएको'],
		['context', 'ne', 'Context', 'सन्दर्भ']
	],
	best_suggestion: [
		['input', 'roman', 'Typed', 'टाइप गरिएको'],
		['chosen', 'ne', 'Chosen', 'रोजिएको'],
		['offered', 'ne', 'Offered', 'प्रस्तावित']
	],
	sentence_improvement: [
		['original', 'ne', 'Original', 'मूल वाक्य'],
		['improved', 'ne', 'Improved', 'सुधारिएको वाक्य'],
		['categories', 'text', 'Kind of change', 'सुधारको प्रकार']
	],
	vocabulary_verify: [
		['word', 'ne', 'Word', 'शब्द'],
		['verdict', 'text', 'Answer', 'उत्तर'],
		['correction', 'ne', 'Correction', 'सुधार'],
		['region', 'text', 'Region', 'क्षेत्र']
	],
	voice_prompt: [
		['promptText', 'ne', 'Prompt', 'पढ्ने वाक्य'],
		['reference', 'ne', 'Spoken Nepali', 'बोलिने नेपाली']
	]
};

export function payloadLines(mode: Mode, payload: Record<string, unknown> | null, locale: Locale): PayloadLine[] {
	if (!payload) return [];
	const lines: PayloadLine[] = [];
	for (const [field, kind, en, ne] of FIELDS[mode] ?? []) {
		const raw = payload[field];
		let value = Array.isArray(raw) ? raw.join(', ') : typeof raw === 'string' ? raw : '';
		if (field === 'chosen' && payload.noneFit === true) value = locale === 'ne' ? 'कुनै पनि मिलेन' : 'None of them fit';
		if (!value) continue;
		if (field === 'region') value = regionLabel(value, locale);
		else if (kind === 'text') value = value.replaceAll('_', ' ');
		let lang: string | null = null;
		if (kind === 'ne') lang = field === 'chosen' && payload.noneFit === true ? null : 'ne';
		else if (kind === 'roman') lang = 'ne-Latn';
		else if (kind === 'side') lang = String(payload[field === 'sourceText' ? 'sourceLang' : 'targetLang'] ?? '') || null;
		lines.push({ label: [en, ne], value, lang });
	}
	return lines;
}
