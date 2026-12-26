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

import type { TextMode } from '$lib/client/api';
import type { GameTask } from './modes';

export const STARTER_ENGINE_VERSION = 'akshar-engine-preview-1';
export const STARTER_DATASET_VERSION = 'starter-pack-v1';

function task(
	id: string,
	mode: TextMode,
	payload: Record<string, unknown>,
	variety: string | null = null
): GameTask {
	return {
		id,
		mode,
		payload,
		variety,
		engineVersion: STARTER_ENGINE_VERSION,
		datasetVersion: STARTER_DATASET_VERSION,
		isStarter: true
	};
}

/**
 * Versioned practice tasks used only when `/api/v1/lab/tasks` is unavailable (for example,
 * 503 in single-container preview mode). Every one of the 7 text modes ships playable starter
 * prompts so visitors can explore the full Language Lab experience immediately.
 */
export const STARTER_TASKS: Readonly<Record<TextMode, readonly GameTask[]>> = {
	transliteration: [
		task('starter-trans-1', 'transliteration', {
			roman: 'ma ghar janchu',
			hintEn: 'Everyday sentence',
			hintNe: 'दैनिक वाक्य'
		}),
		task('starter-trans-2', 'transliteration', {
			roman: 'aaja mausam ramro chha',
			hintEn: 'Weather phrase',
			hintNe: 'मौसमसम्बन्धी वाक्य'
		}),
		task('starter-trans-3', 'transliteration', {
			roman: 'tapai kaha janu hunchha',
			hintEn: 'Polite question',
			hintNe: 'आदरार्थी प्रश्न'
		}),
		task('starter-trans-4', 'transliteration', {
			roman: 'kathmandu sahar sundar chha',
			hintEn: 'Place name',
			hintNe: 'स्थाननाम वाक्य'
		})
	],

	reverse_transliteration: [
		task('starter-rev-1', 'reverse_transliteration', {
			devanagari: 'म घर जान्छु।',
			hintEn: 'Common spoken form',
			hintNe: 'सामान्य बोलिचाली'
		}),
		task('starter-rev-2', 'reverse_transliteration', {
			devanagari: 'तपाईंलाई कस्तो छ?',
			hintEn: 'Greeting',
			hintNe: 'अभिवादन'
		}),
		task('starter-rev-3', 'reverse_transliteration', {
			devanagari: 'आज काम अलि धेरै छ।',
			hintEn: 'Workday phrase',
			hintNe: 'दैनिक कामकाज'
		}),
		task('starter-rev-4', 'reverse_transliteration', {
			devanagari: 'धन्यवाद, फेरि भेटौंला।',
			hintEn: 'Polite farewell',
			hintNe: 'आदरार्थी बिदाइ'
		})
	],

	translation: [
		task('starter-tr-1', 'translation', {
			sourceLang: 'ne',
			sourceText: 'आज मौसम राम्रो छ।',
			hintEn: 'Nepali to English',
			hintNe: 'नेपालीबाट अङ्ग्रेजी'
		}),
		task('starter-tr-2', 'translation', {
			sourceLang: 'en',
			sourceText: 'Where are you going today?',
			hintEn: 'English to Nepali',
			hintNe: 'अङ्ग्रेजीबाट नेपाली'
		}),
		task('starter-tr-3', 'translation', {
			sourceLang: 'ne',
			sourceText: 'मलाई एक कप चिया दिनुहोस्।',
			hintEn: 'Nepali to English',
			hintNe: 'नेपालीबाट अङ्ग्रेजी'
		}),
		task('starter-tr-4', 'translation', {
			sourceLang: 'en',
			sourceText: 'This keyboard works without the internet.',
			hintEn: 'English to Nepali',
			hintNe: 'अङ्ग्रेजीबाट नेपाली'
		})
	],

	word_correction: [
		task('starter-wc-1', 'word_correction', {
			roman: 'pariksha',
			observed: 'परिक्शा',
			context: 'हिजोको परिक्शा राम्रो भयो।'
		}),
		task('starter-wc-2', 'word_correction', {
			roman: 'dhanyabad',
			observed: 'धन्यबाद',
			context: 'तपाईंको सहयोगको लागि धन्यबाद।'
		}),
		task('starter-wc-3', 'word_correction', {
			roman: 'swagat',
			observed: 'सुवागत',
			context: 'हाम्रो विद्यालयमा सुवागत छ।'
		}),
		task('starter-wc-4', 'word_correction', {
			roman: 'vidyalaya',
			observed: 'बिधालय',
			context: 'बच्चाहरू बिहानै बिधालय गए।'
		})
	],

	best_suggestion: [
		task('starter-bs-1', 'best_suggestion', {
			input: 'chha',
			offered: ['छ', 'क्ष', 'छा', 'चा']
		}),
		task('starter-bs-2', 'best_suggestion', {
			input: 'sathiharu',
			offered: ['साथीहरू', 'साथिहरु', 'सतीहरू', 'साथीहर']
		}),
		task('starter-bs-3', 'best_suggestion', {
			input: 'kathmanduma',
			offered: ['काठमाडौंमा', 'काठमान्डुमा', 'कठमाण्डुमा', 'काठमांडुमा']
		}),
		task('starter-bs-4', 'best_suggestion', {
			input: 'ramro',
			offered: ['राम्रो', 'रामरो', 'रम्रो', 'राम्हरो']
		})
	],

	sentence_improvement: [
		task('starter-si-1', 'sentence_improvement', {
			original: 'म हिजो बजार गयो र तरकारी किने।',
			hintEn: 'Check verb agreement',
			hintNe: 'क्रियापदको सङ्गति हेर्नुहोस्'
		}),
		task('starter-si-2', 'sentence_improvement', {
			original: 'तपाइको नाम के हो ।',
			hintEn: 'Check spelling and punctuation',
			hintNe: 'हिज्जे र विरामचिह्न हेर्नुहोस्'
		}),
		task('starter-si-3', 'sentence_improvement', {
			original: 'आज मौसम धेरै राम्रो छ म घुम्न जान्छु',
			hintEn: 'Check punctuation and flow',
			hintNe: 'विरामचिह्न र वाक्य प्रवाह हेर्नुहोस्'
		}),
		task('starter-si-4', 'sentence_improvement', {
			original: 'हामीहरु स्कुलमा पढन जान्छौ।',
			hintEn: 'Check spelling and nasalization',
			hintNe: 'हिज्जे र चन्द्रबिन्दु हेर्नुहोस्'
		})
	],

	vocabulary_verify: [
		task('starter-vv-1', 'vocabulary_verify', {
			word: 'बिसौनी',
			hintEn: 'Resting place along a trail',
			hintNe: 'बाटोमा आराम गर्ने ठाउँ'
		}),
		task('starter-vv-2', 'vocabulary_verify', {
			word: 'गैह्री',
			hintEn: 'May be regional or general usage',
			hintNe: 'क्षेत्रीय वा सामान्य प्रयोग हुन सक्छ'
		}),
		task('starter-vv-3', 'vocabulary_verify', {
			word: 'परिक्शा',
			hintEn: 'Check spelling carefully',
			hintNe: 'हिज्जे ध्यानपूर्वक जाँच गर्नुहोस्'
		}),
		task('starter-vv-4', 'vocabulary_verify', {
			word: 'अक्षर',
			hintEn: 'Common Nepali noun',
			hintNe: 'प्रचलित नेपाली शब्द'
		})
	]
};

export const VOICE_SAMPLE_PROMPTS: readonly { id: string; text: string; noteEn: string; noteNe: string }[] = [
	{
		id: 'voice-preview-1',
		text: 'आज बिहानैदेखि आकाश सफा छ।',
		noteEn: 'Short everyday sentence',
		noteNe: 'छोटो दैनिक वाक्य'
	},
	{
		id: 'voice-preview-2',
		text: 'नेपाली भाषामा टाइप गर्न अक्षर सजिलो छ।',
		noteEn: 'Clear natural pace',
		noteNe: 'स्पष्ट स्वाभाविक गति'
	}
];

export function getStarterTasksForMode(mode: TextMode): GameTask[] {
	return STARTER_TASKS[mode].map((item) => ({
		...item,
		payload: { ...item.payload }
	}));
}
