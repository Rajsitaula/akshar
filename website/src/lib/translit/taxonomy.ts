import type {
	TranslitCategory,
	TranslitDifficulty,
	TranslitExportBucket,
	TranslitVerificationStatus
} from '$lib/client/api';
import { pickText, type Locale } from '$lib/i18n';

export interface TranslitCategoryOption {
	id: TranslitCategory;
	labelEn: string;
	labelNe: string;
}

export const TRANSLIT_CATEGORIES: readonly TranslitCategoryOption[] = [
	{ id: 'everyday_conversation', labelEn: 'Everyday conversation', labelNe: 'दैनिक कुराकानी' },
	{ id: 'family_relationships', labelEn: 'Family & relationships', labelNe: 'परिवार र सम्बन्ध' },
	{ id: 'social_media', labelEn: 'Social media', labelNe: 'सामाजिक सञ्जाल' },
	{ id: 'messenger_chat', labelEn: 'Messenger & chat', labelNe: 'मेसेन्जर र च्याट' },
	{ id: 'education_exams', labelEn: 'Education & exams', labelNe: 'शिक्षा र परीक्षा' },
	{ id: 'business_office', labelEn: 'Business & office', labelNe: 'व्यवसाय र कार्यालय' },
	{ id: 'shopping_finance', labelEn: 'Shopping & finance', labelNe: 'किनमेल र वित्त' },
	{ id: 'technology_programming', labelEn: 'Technology & programming', labelNe: 'प्रविधि र प्रोग्रामिङ' },
	{ id: 'agriculture_rural', labelEn: 'Agriculture & rural life', labelNe: 'कृषि र ग्रामीण जीवन' },
	{ id: 'health_fitness', labelEn: 'Health & fitness', labelNe: 'स्वास्थ्य र तन्दुरुस्ती' },
	{ id: 'travel_transport', labelEn: 'Travel & transport', labelNe: 'यात्रा र यातायात' },
	{ id: 'nepali_literature', labelEn: 'Nepali literature', labelNe: 'नेपाली साहित्य' },
	{ id: 'news_journalism', labelEn: 'News & journalism', labelNe: 'समाचार र पत्रकारिता' },
	{ id: 'government_admin', labelEn: 'Government & admin', labelNe: 'सरकार र प्रशासन' },
	{ id: 'festivals_culture', labelEn: 'Festivals & culture', labelNe: 'चाडपर्व र संस्कृति' },
	{ id: 'regional_expressions', labelEn: 'Regional expressions', labelNe: 'क्षेत्रीय अभिव्यक्ति' },
	{ id: 'colloquial_nepali', labelEn: 'Colloquial Nepali', labelNe: 'बोलचालको नेपाली' },
	{ id: 'formal_informal', labelEn: 'Formal & informal', labelNe: 'औपचारिक र अनौपचारिक' },
	{ id: 'questions_commands', labelEn: 'Questions & commands', labelNe: 'प्रश्न र आदेश' },
	{ id: 'humour_idioms', labelEn: 'Humour & idioms', labelNe: 'हास्यव्यङ्ग्य र उखानटुक्का' },
	{ id: 'numbers_dates_units', labelEn: 'Numbers, dates & units', labelNe: 'अङ्क, मिति र एकाइ' },
	{ id: 'names_places', labelEn: 'Names & places', labelNe: 'नाम र स्थान' },
	{ id: 'mixed_nepali_english', labelEn: 'Mixed Nepali-English', labelNe: 'मिश्रित नेपाली-अङ्ग्रेजी' }
] as const;

export const TRANSLIT_VERIFICATION_STATUSES: readonly TranslitVerificationStatus[] = [
	'SYNTHETIC_RAW',
	'SYNTHETIC_VALIDATED',
	'SYNTHETIC_HIGH_CONFIDENCE',
	'PENDING_HUMAN_VERIFICATION',
	'HUMAN_CORRECTED',
	'HUMAN_VERIFIED',
	'MULTIPLE_VALID_TARGETS',
	'QUARANTINED',
	'REJECTED',
	'TRAINING_APPROVED',
	'EVALUATION_RESERVED'
] as const;

export const TRANSLIT_DIFFICULTIES: readonly TranslitDifficulty[] = [
	'easy',
	'medium',
	'hard',
	'ambiguous'
] as const;

export interface TranslitExportBucketOption {
	id: TranslitExportBucket;
	labelEn: string;
	labelNe: string;
}

export const TRANSLIT_EXPORT_BUCKETS: readonly TranslitExportBucketOption[] = [
	{ id: 'human_verified', labelEn: 'Human-verified (Training approved)', labelNe: 'मानव-प्रमाणित (तालिम स्वीकृत)' },
	{ id: 'human_corrected', labelEn: 'Human-corrected pairs', labelNe: 'मानव-सुधारिएको जोडी' },
	{ id: 'synthetic_validated', labelEn: 'Synthetic validated', labelNe: 'कृत्रिम प्रमाणित' },
	{ id: 'synthetic_train', labelEn: 'Synthetic training pool', labelNe: 'कृत्रिम तालिम सङ्ग्रह' },
	{ id: 'validation', labelEn: 'Validation split only', labelNe: 'प्रमाणीकरण विभाजन मात्र' },
	{ id: 'evaluation', labelEn: 'Evaluation reserved only', labelNe: 'मूल्याङ्कन सुरक्षित मात्र' },
	{ id: 'all_separated', labelEn: 'All buckets (strictly separated)', labelNe: 'सबै वर्ग (कडाइका साथ पृथक्)' }
] as const;

export function translitCategoryLabel(category: string, locale: Locale): string {
	const found = TRANSLIT_CATEGORIES.find((c) => c.id === category);
	return found ? pickText(locale, found.labelEn, found.labelNe) : category;
}
