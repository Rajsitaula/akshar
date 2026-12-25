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

/** Word-level review tasks, their possible answers and the region list. Safe for the browser. */

export type VocabTask =
	| 'validity'
	| 'spelling_report'
	| 'regional'
	| 'preferred_spelling'
	| 'example_sentence'
	| 'romanization'
	| 'morph_form';

export type VocabChoice =
	| 'valid'
	| 'not_a_word'
	| 'misspelling'
	| 'regional'
	| 'not_regional'
	| 'prefer'
	| 'no_preference'
	| 'not_all_valid'
	| 'natural'
	| 'unnatural'
	| 'right'
	| 'wrong'
	| 'real_form'
	| 'not_real_form'
	| 'dont_know';

/**
 * What an answer carries besides the choice itself:
 * `word` a corrected Devanagari form, `region` an id from {@link REGION_OPTIONS},
 * `variant` one of the offered spellings, `optional_word` a suggestion that does not have to
 * match between reviewers.
 */
export type ChoiceValueKind = 'none' | 'word' | 'region' | 'variant' | 'optional_word';

export interface ChoiceSpec {
	choice: VocabChoice;
	value: ChoiceValueKind;
	/** The answer would remove or demote something, so a maintainer must sign it off. */
	needsSignoff: boolean;
	labelEn: string;
	labelNe: string;
}

const spec = (
	choice: VocabChoice,
	labelEn: string,
	labelNe: string,
	needsSignoff = false,
	value: ChoiceValueKind = 'none'
): ChoiceSpec => ({ choice, value, needsSignoff, labelEn, labelNe });

const DONT_KNOW = spec('dont_know', 'I do not know', 'मलाई थाहा छैन');

const VALIDITY_CHOICES: ChoiceSpec[] = [
	spec('valid', 'It is a valid word as written', 'लेखिएकै रूपमा सही शब्द हो'),
	spec('misspelling', 'It is a misspelling of…', 'यो गलत हिज्जे हो, सही रूप…', true, 'word'),
	spec('not_a_word', 'It is not a word', 'यो शब्द होइन', true),
	DONT_KNOW
];

export interface TaskSpec {
	task: VocabTask;
	labelEn: string;
	labelNe: string;
	questionEn: string;
	questionNe: string;
	choices: ChoiceSpec[];
}

export const VOCAB_TASKS: TaskSpec[] = [
	{
		task: 'validity',
		labelEn: 'Is it a word?',
		labelNe: 'शब्द हो कि होइन?',
		questionEn: 'Is this a valid Nepali word as written?',
		questionNe: 'के यो लेखिएकै रूपमा सही नेपाली शब्द हो?',
		choices: VALIDITY_CHOICES
	},
	{
		task: 'spelling_report',
		labelEn: 'Spelling report',
		labelNe: 'हिज्जे रिपोर्ट',
		questionEn: 'Someone says this spelling is wrong. What do you think?',
		questionNe: 'कसैले यो हिज्जे गलत भन्नुभएको छ। तपाईंलाई के लाग्छ?',
		choices: VALIDITY_CHOICES
	},
	{
		task: 'regional',
		labelEn: 'Regional word',
		labelNe: 'क्षेत्रीय शब्द',
		questionEn: 'Is this word used mainly in a particular region or variety?',
		questionNe: 'के यो शब्द कुनै खास क्षेत्र वा भाषिकामा मात्र बढी प्रयोग हुन्छ?',
		choices: [
			spec('regional', 'Yes, mainly in…', 'हो, मुख्यतः यहाँ…', true, 'region'),
			spec('not_regional', 'No, it is general Nepali', 'होइन, सामान्य नेपाली शब्द हो'),
			DONT_KNOW
		]
	},
	{
		task: 'preferred_spelling',
		labelEn: 'Preferred spelling',
		labelNe: 'रुचाइएको हिज्जे',
		questionEn: 'These spellings are in use. Which one should be suggested first?',
		questionNe: 'यी हिज्जेहरू प्रचलनमा छन्। पहिले कुन सुझाउनुपर्छ?',
		choices: [
			spec('prefer', 'This one first', 'यसलाई पहिले', true, 'variant'),
			spec('no_preference', 'Both are equally good', 'सबै उत्तिकै राम्रा छन्'),
			spec('not_all_valid', 'At least one of them is wrong', 'कम्तीमा एउटा गलत छ', true),
			DONT_KNOW
		]
	},
	{
		task: 'example_sentence',
		labelEn: 'Example sentence',
		labelNe: 'उदाहरण वाक्य',
		questionEn: 'Is this a natural Nepali sentence that uses the word correctly?',
		questionNe: 'के यो शब्द ठीकसँग प्रयोग भएको स्वाभाविक नेपाली वाक्य हो?',
		choices: [
			spec('natural', 'Yes, it sounds natural', 'हो, स्वाभाविक लाग्छ'),
			spec('unnatural', 'No, it does not', 'होइन'),
			DONT_KNOW
		]
	},
	{
		task: 'romanization',
		labelEn: 'Romanized mapping',
		labelNe: 'रोमनाइज्ड जोडी',
		questionEn: 'Would someone typing this in Latin letters mean this Nepali word?',
		questionNe: 'अङ्ग्रेजी अक्षरमा यो टाइप गर्ने व्यक्तिले यही नेपाली शब्द खोजेको हो?',
		choices: [
			spec('right', 'Yes, that is right', 'हो, ठीक छ'),
			spec('wrong', 'No, it should be…', 'होइन, यस्तो हुनुपर्छ…', true, 'word'),
			DONT_KNOW
		]
	},
	{
		task: 'morph_form',
		labelEn: 'Word form',
		labelNe: 'शब्द रूप',
		questionEn: 'Is this a real form of the given stem?',
		questionNe: 'के यो दिइएको मूल शब्दको साँच्चै प्रयोग हुने रूप हो?',
		choices: [
			spec('real_form', 'Yes, it is a real form', 'हो, प्रयोग हुने रूप हो'),
			spec('not_real_form', 'No, it is not', 'होइन', true, 'optional_word'),
			DONT_KNOW
		]
	}
];

export function taskSpec(task: VocabTask): TaskSpec {
	const found = VOCAB_TASKS.find((t) => t.task === task);
	if (!found) throw new Error(`Unknown vocabulary task: ${task}`);
	return found;
}

export function choiceSpec(task: VocabTask, choice: VocabChoice): ChoiceSpec | undefined {
	return taskSpec(task).choices.find((c) => c.choice === choice);
}

export interface RegionOption {
	id: string;
	group: 'variety' | 'province';
	labelEn: string;
	labelNe: string;
}

/**
 * Where the fixed list comes from.
 * Varieties: the dialects that Glottolog 5.4 lists under Nepali (nepa1254), and its two sister
 * languages in Eastern Pahari (east1436), Dotyali and Jumli. https://glottolog.org, CC BY 4.0.
 * Provinces: the seven provinces formed by Schedule 4 of the Constitution of Nepal (2015), under
 * the names their Provincial Assemblies adopted.
 */
export const REGION_SOURCES = [
	'Glottolog 5.4, Nepali (nepa1254) and Eastern Pahari (east1436), CC BY 4.0, https://glottolog.org',
	'Constitution of Nepal (2015), Schedule 4: the seven provinces'
] as const;

const variety = (id: string, labelEn: string, labelNe: string): RegionOption => ({
	id,
	group: 'variety',
	labelEn,
	labelNe
});
const province = (id: string, labelEn: string, labelNe: string): RegionOption => ({
	id,
	group: 'province',
	labelEn,
	labelNe
});

export const REGION_OPTIONS: RegionOption[] = [
	variety('acch1238', 'Acchami', 'अछामी'),
	variety('bait1246', 'Baitadi', 'बैतडेली'),
	variety('bajh1238', 'Bajhangi', 'बझाङी'),
	variety('baju1244', 'Bajurali', 'बाजुराली'),
	variety('darj1238', 'Darjula', 'दार्चुलेली'),
	variety('dote1238', 'Doteli', 'डोटेली'),
	variety('gork1241', 'Gorkhali', 'गोर्खाली'),
	variety('sora1251', 'Soradi', 'सोराडी'),
	variety('doty1234', 'Dotyali', 'डोट्याली'),
	variety('juml1238', 'Jumli', 'जुम्ली'),
	province('koshi', 'Koshi Province', 'कोशी प्रदेश'),
	province('madhesh', 'Madhesh Province', 'मधेश प्रदेश'),
	province('bagmati', 'Bagmati Province', 'बागमती प्रदेश'),
	province('gandaki', 'Gandaki Province', 'गण्डकी प्रदेश'),
	province('lumbini', 'Lumbini Province', 'लुम्बिनी प्रदेश'),
	province('karnali', 'Karnali Province', 'कर्णाली प्रदेश'),
	province('sudurpashchim', 'Sudurpashchim Province', 'सुदूरपश्चिम प्रदेश'),
	{ id: 'other', group: 'variety', labelEn: 'Somewhere else (say where)', labelNe: 'अन्यत्र (कहाँ, लेख्नुहोस्)' }
];

export const REGION_IDS: ReadonlySet<string> = new Set(REGION_OPTIONS.map((r) => r.id));

export function regionLabel(id: string, locale: 'en' | 'ne' = 'en'): string {
	const found = REGION_OPTIONS.find((r) => r.id === id);
	if (!found) return id;
	return locale === 'ne' ? found.labelNe : found.labelEn;
}
