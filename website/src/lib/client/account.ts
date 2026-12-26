/**
 * Account logic without any Svelte state, so it can be tested on its own: response shapes of the
 * account and moderation endpoints, safe redirects, badge progress and error wording.
 */
import {
	ApiError,
	getFeatures,
	getSession,
	type Features,
	type SessionUser,
	type SubmissionStatus,
	type TextMode
} from './api';

export type Locale = 'en' | 'ne';
export type Mode = TextMode | 'voice_prompt';
export type Bilingual = readonly [en: string, ne: string];

export const say = (locale: Locale, text: Bilingual): string => (locale === 'ne' ? text[1] : text[0]);

// ---------------------------------------------------------------- Response shapes

export interface Me {
	id: string;
	status: string;
	email: string | null;
	displayName: string | null;
	locale: Locale;
	leaderboardOptIn: boolean;
	leaderboardName: string | null;
	createdAt: string;
	deletionDue: string | null;
}

export interface MySubmission {
	id: string;
	mode: Mode;
	status: SubmissionStatus;
	revision: number;
	/** Null once the typed row has been purged. */
	payload: Record<string, unknown> | null;
	createdAt: string;
	updatedAt: string;
	decidedAt: string | null;
	canAppeal: boolean;
	decisionReason: string | null;
}

export interface LedgerRow {
	id: string;
	bucket: 'pending' | 'verified';
	delta: number;
	reason: string;
	sourceType: string;
	sourceId: string;
	createdAt: string;
	/** Stored on every row and in the data export; GET /me/points does not return it yet. */
	ruleVersion?: string;
}

export interface EarnedBadge {
	key: string;
	nameNe: string;
	nameEn: string;
	awardedAt: string;
}

export interface MyRecording {
	id: string;
	state: 'awaiting_upload' | 'stored' | 'invalid' | 'purged';
	promptText: string | null;
	durationMs: number | null;
	variety: string | null;
	createdAt: string;
	reviewStatus: SubmissionStatus | null;
	consentVersion: string;
	allowTrainingEval: boolean;
	allowPublicDataset: boolean;
	allowAttribution: boolean;
}

export interface Identity {
	id: string;
	provider: Provider;
	email: string | null;
	createdAt: string;
	lastUsedAt: string | null;
}

export interface ActiveSession {
	id: string;
	authMethod: string;
	createdAt: string;
	lastSeenAt: string;
	current: boolean;
}

export interface QueueItem {
	id: string;
	mode: Mode;
	status: SubmissionStatus;
	revision: number;
	payload: Record<string, unknown> | null;
	createdAt: string;
	reports: number;
	pii: boolean;
	agree: number;
	disagree: number;
}

export interface ModerationDetail {
	submission: {
		id: string;
		mode: Mode;
		status: SubmissionStatus;
		revision: number;
		payload: Record<string, unknown> | null;
		taskId: string | null;
		authorUserId: string | null;
		variety: string | null;
		engineVersion: string | null;
		datasetVersion: string | null;
		sourceId: string;
		createdAt: string;
		decidedAt: string | null;
	};
	events: {
		actorKind: string;
		actorUserId: string | null;
		from: SubmissionStatus | null;
		to: SubmissionStatus;
		reason: string | null;
		createdAt: string;
	}[];
	reviews: { revision: number; verdict: string; comment: string | null; signedIn: boolean; createdAt: string }[];
	reports: { reason: string; details: string | null; resolvedAt: string | null; createdAt: string }[];
	appeals: {
		revision: number;
		statement: string | null;
		outcome: string | null;
		createdAt: string;
		resolvedAt: string | null;
	}[];
}

export interface Snapshot {
	id: string;
	name: string;
	version: number;
	status: string;
	itemCount: number | null;
	manifestSha256: string | null;
	createdAt: string;
	sealedAt: string | null;
}

export interface BuiltSnapshot {
	id: string;
	manifest: {
		name: string;
		version: number;
		itemCount: number;
		splits: Record<string, number>;
		itemsSha256: string;
		sealedAt: string;
		note: string;
	};
	manifestSha256: string;
	heldOutExcluded: number;
}

// ---------------------------------------------------------------- Session loading

/**
 * unavailable: the site runs without accounts (no API, no database or no secret), an expected state.
 * failed: the API is there but could not answer.
 */
export type Availability = 'available' | 'unavailable' | 'failed';

export interface AccountSnapshot {
	availability: Availability;
	features: Features | null;
	user: SessionUser | null;
	roles: string[];
	error: unknown;
}

export async function loadAccount(): Promise<AccountSnapshot> {
	const state: AccountSnapshot = {
		availability: 'unavailable',
		features: null,
		user: null,
		roles: [],
		error: null
	};
	try {
		state.features = await getFeatures();
		// Without accounts the session endpoint has nothing to say, so it is not asked.
		if (!state.features.accounts) return state;
		const session = await getSession();
		return { ...state, availability: 'available', user: session.user, roles: session.roles };
	} catch (error) {
		if (error instanceof ApiError && error.status === 503) return state;
		return { ...state, availability: 'failed', error };
	}
}

// ---------------------------------------------------------------- Redirects

/** The API's own limit for returnTo, in bytes. */
const MAX_RETURN_TO = 200;

/**
 * Accepts only a page path on this site. Everything else, including a path that would loop back
 * into signing in, becomes the fallback.
 */
export function safeReturnTo(raw: string | null | undefined, fallback = '/profile'): string {
	if (!raw || raw.length > MAX_RETURN_TO || !raw.startsWith('/') || raw.startsWith('//')) return fallback;
	// Browsers read a backslash as a slash and drop tabs and line breaks.
	if (/[\\\u0000-\u0020\u007f]/.test(raw)) return fallback;
	let url: URL;
	try {
		url = new URL(raw, 'https://akshar.invalid');
	} catch {
		return fallback;
	}
	if (url.origin !== 'https://akshar.invalid' || url.pathname.startsWith('//')) return fallback;
	if (/^\/(signin|auth|api)(\/|$)/.test(url.pathname)) return fallback;
	return raw;
}

/** Link to the sign-in page. `reauth` asks someone who is signed in to confirm it is them. */
export function signInPath(returnTo: string, reauth = false): string {
	const params = new URLSearchParams({ returnTo: safeReturnTo(returnTo) });
	if (reauth) params.set('reauth', '1');
	return `/signin?${params}`;
}

/**
 * Where a provider should send the browser back to: the sign-in page, which can explain a failure
 * and otherwise moves on to the target.
 */
export function signInReturn(target: string): string {
	const wrapped = signInPath(target);
	return new TextEncoder().encode(wrapped).length <= MAX_RETURN_TO ? wrapped : signInPath('/profile');
}

/**
 * The sign-in token from a mail link. It is normally in the fragment (`#t=`), which never reaches
 * a server log; `?token=` is accepted too.
 */
export function linkToken(url: URL): string | null {
	const token = new URLSearchParams(url.hash.slice(1)).get('t') ?? url.searchParams.get('token');
	return token && /^[\w-]{16,200}$/.test(token) ? token : null;
}

/** Six digits from pasted text: spaces and hyphens go, Devanagari digits become ASCII. */
export function normalizeCode(raw: string): string {
	return raw
		.replace(/[०-९]/g, (digit) => String(digit.charCodeAt(0) - 0x0966))
		.replace(/\D/g, '')
		.slice(0, 6);
}

// ---------------------------------------------------------------- Labels

export type Provider = 'google' | 'github' | 'email';

export const PROVIDER_LABELS: Record<Provider, Bilingual> = {
	google: ['Google', 'Google'],
	github: ['GitHub', 'GitHub'],
	email: ['Email', 'इमेल']
};

export function providerLabel(provider: string, locale: Locale): string {
	return provider in PROVIDER_LABELS ? say(locale, PROVIDER_LABELS[provider as Provider]) : provider;
}

export const MODE_LABELS: Record<Mode, Bilingual> = {
	transliteration: ['Romanized to Nepali', 'रोमनबाट नेपाली'],
	reverse_transliteration: ['Nepali to Romanized', 'नेपालीबाट रोमन'],
	vocabulary_verify: ['Word check', 'शब्द जाँच'],
	word_correction: ['Word correction', 'शब्द सुधार'],
	best_suggestion: ['Best suggestion', 'उत्तम सुझाव'],
	translation: ['Translation', 'अनुवाद'],
	sentence_improvement: ['Sentence improvement', 'वाक्य सुधार'],
	voice_prompt: ['Voice recording', 'स्वर रेकर्ड']
};
export const MODES = Object.keys(MODE_LABELS) as Mode[];

export const STATUS_LABELS: Record<SubmissionStatus, Bilingual> = {
	pending: ['Waiting for review', 'समीक्षाको पर्खाइमा'],
	validated: ['Community agreed', 'समुदाय सहमत'],
	moderated: ['With a moderator', 'मोडरेटरकहाँ'],
	accepted: ['Accepted', 'स्वीकृत'],
	rejected: ['Rejected', 'अस्वीकृत'],
	appealed: ['Appealed', 'पुनरावेदन गरिएको'],
	withdrawn: ['Withdrawn', 'फिर्ता लिइएको']
};
export const STATUSES = Object.keys(STATUS_LABELS) as SubmissionStatus[];

export const REASON_LABELS: Record<string, Bilingual> = {
	submission_pending: ['Contribution sent', 'योगदान पठाइयो'],
	pending_released: ['Moved out of pending', 'पर्खाइबाट हटाइयो'],
	submission_accepted: ['Contribution accepted', 'योगदान स्वीकृत'],
	review_confirmed: ['Your review matched the decision', 'तपाईंको समीक्षा निर्णयसँग मिल्यो'],
	daily_challenge: ['Daily challenge completed', 'दैनिक चुनौती पूरा'],
	streak_milestone: ['Streak milestone', 'निरन्तरता उपलब्धि'],
	moderator_reversal: ['Verified points reversed', 'प्रमाणित अंक फिर्ता']
};

export type ContributionFilter = 'all' | 'words' | 'corrections' | 'sentences';

const FILTER_MODES: Record<Exclude<ContributionFilter, 'all'>, Mode[]> = {
	words: ['transliteration', 'reverse_transliteration', 'vocabulary_verify'],
	corrections: ['word_correction', 'best_suggestion'],
	sentences: ['translation', 'sentence_improvement']
};

export const inFilter = (mode: Mode, filter: ContributionFilter): boolean =>
	filter === 'all' || FILTER_MODES[filter].includes(mode);

// ---------------------------------------------------------------- Badges

interface BadgeRule {
	key: string;
	name: Bilingual;
	hint: Bilingual;
	accepted: number;
	modes?: Mode[];
	distinctModes?: number;
	accountAgeDays?: number;
}

/** Mirrors the rows of db/migrations/007_points.sql. The server alone awards and revokes. */
export const BADGES: readonly BadgeRule[] = [
	{
		key: 'first_letter',
		name: ['First Letter', 'पहिलो अक्षर'],
		hint: ['1 accepted contribution', '१ स्वीकृत योगदान'],
		accepted: 1
	},
	{
		key: 'word_friend',
		name: ['Word Friend', 'शब्द साथी'],
		hint: ['25 accepted word tasks', '२५ स्वीकृत शब्द कार्य'],
		accepted: 25,
		modes: ['word_correction', 'vocabulary_verify', 'best_suggestion']
	},
	{
		key: 'language_helper',
		name: ['Language Helper', 'भाषा सहयोगी'],
		hint: ['50 accepted across 3 task types', '३ प्रकारका कार्यमा ५० स्वीकृत योगदान'],
		accepted: 50,
		distinctModes: 3
	},
	{
		key: 'voice_friend',
		name: ['Voice Friend', 'स्वर साथी'],
		hint: ['10 accepted recordings', '१० स्वीकृत रेकर्ड'],
		accepted: 10,
		modes: ['voice_prompt']
	},
	{
		key: 'sentence_adept',
		name: ['Sentence Adept', 'वाक्य साधक'],
		hint: ['25 accepted sentences or translations', '२५ स्वीकृत वाक्य वा अनुवाद'],
		accepted: 25,
		modes: ['sentence_improvement', 'translation']
	},
	{
		key: 'akshar_guardian',
		name: ['Akshar Guardian', 'अक्षर संरक्षक'],
		hint: [
			'200 accepted across 4 task types, account 90 days old',
			'४ प्रकारका कार्यमा २०० स्वीकृत योगदान, ९० दिन पुरानो खाता'
		],
		accepted: 200,
		distinctModes: 4,
		accountAgeDays: 90
	}
];

export interface BadgeProgress {
	key: string;
	name: Bilingual;
	hint: Bilingual;
	/** ISO time, or null while it is not earned. */
	awardedAt: string | null;
	/** Accepted contributions that count, never above `target`. */
	count: number;
	target: number;
}

export function badgeProgress(
	earned: readonly EarnedBadge[],
	submissions: readonly Pick<MySubmission, 'mode' | 'status'>[]
): BadgeProgress[] {
	const accepted = submissions.filter((s) => s.status === 'accepted');
	return BADGES.map((rule) => {
		const badge = earned.find((b) => b.key === rule.key);
		const count = accepted.filter((s) => !rule.modes || rule.modes.includes(s.mode)).length;
		return {
			key: rule.key,
			name: rule.name,
			hint: rule.hint,
			awardedAt: badge?.awardedAt ?? null,
			count: badge ? rule.accepted : Math.min(count, rule.accepted),
			target: rule.accepted
		};
	});
}

// ---------------------------------------------------------------- Moderation

export type Decision = 'accept' | 'reject' | 'reopen' | 'release';

/** The decisions the server's state machine allows from a status. */
export function allowedDecisions(status: SubmissionStatus): Decision[] {
	switch (status) {
		case 'pending':
		case 'validated':
		case 'appealed':
			return ['accept', 'reject'];
		case 'moderated':
			return ['accept', 'reject', 'release'];
		case 'accepted':
			return ['reopen'];
		default:
			return [];
	}
}

// ---------------------------------------------------------------- Formatting

// Chrome ships no Nepali locale data: `ne-NP` silently formats as English there. So Nepali output
// is built from parts every browser has.
const MONTHS_NE = [
	'जनवरी',
	'फेब्रुअरी',
	'मार्च',
	'अप्रिल',
	'मे',
	'जुन',
	'जुलाई',
	'अगस्ट',
	'सेप्टेम्बर',
	'अक्टोबर',
	'नोभेम्बर',
	'डिसेम्बर'
];

const digits = (text: string, locale: Locale): string =>
	locale === 'ne' ? text.replace(/[0-9]/g, (digit) => '०१२३४५६७८९'[Number(digit)]) : text;

/** Nepali groups digits as 12,34,567, like `en-IN`. */
const numberTag = (locale: Locale) => (locale === 'ne' ? 'en-IN' : 'en-GB');

export const formatNumber = (value: number, locale: Locale): string =>
	digits(new Intl.NumberFormat(numberTag(locale)).format(value), locale);

export const formatDelta = (value: number, locale: Locale): string =>
	digits(new Intl.NumberFormat(numberTag(locale), { signDisplay: 'always' }).format(value), locale);

/** Nepal time, the same clock streaks and daily challenges use. */
export function formatDate(iso: string, locale: Locale, withTime = false): string {
	const date = new Date(iso);
	const timeZone = 'Asia/Kathmandu';
	const time = withTime ? { timeStyle: 'short' as const } : {};
	if (locale !== 'ne') {
		return new Intl.DateTimeFormat('en-GB', { timeZone, dateStyle: 'medium', ...time }).format(date);
	}
	const parts = Object.fromEntries(
		new Intl.DateTimeFormat('en-GB', {
			timeZone,
			year: 'numeric',
			month: 'numeric',
			day: 'numeric',
			hour: '2-digit',
			minute: '2-digit',
			hourCycle: 'h23'
		})
			.formatToParts(date)
			.map((part) => [part.type, part.value])
	);
	const day = `${Number(parts.day)} ${MONTHS_NE[Number(parts.month) - 1]} ${parts.year}`;
	return digits(withTime ? `${day}, ${parts.hour}:${parts.minute}` : day, locale);
}

// ---------------------------------------------------------------- Errors

export const isCode = (error: unknown, code: string): boolean =>
	error instanceof ApiError && error.code === code;

/** API codes, and the reasons an OAuth callback puts in `?auth=`. */
const ERRORS: Record<string, Bilingual> = {
	network_error: ['You appear to be offline.', 'तपाईं अफलाइन हुनुहुन्छ जस्तो छ।'],
	feature_unavailable: ['This is not available right now.', 'यो सुविधा अहिले उपलब्ध छैन।'],
	unauthorized: ['Your session has ended. Sign in again.', 'तपाईंको सत्र सकियो। फेरि साइन इन गर्नुहोस्।'],
	recent_sign_in_required: [
		'Confirm it is you: sign in again, then come back to this step.',
		'तपाईं नै हो भनी पुष्टि गर्नुहोस्: फेरि साइन इन गरेर यही चरणमा फर्कनुहोस्।'
	],
	deletion_pending: [
		'This account is scheduled for deletion. Keep the account to continue.',
		'यो खाता मेटाउने तालिकामा छ। जारी राख्न खाता कायम राख्नुहोस्।'
	],
	forbidden: ['You do not have access to this.', 'तपाईंलाई यसमा पहुँच छैन।'],
	csrf_failed: ['The page is out of date. Reload it and try again.', 'पृष्ठ पुरानो भयो। फेरि लोड गरेर प्रयास गर्नुहोस्।'],
	turnstile_failed: ['Complete the human check and try again.', 'मानव जाँच पूरा गरेर फेरि प्रयास गर्नुहोस्।'],
	turnstile_unreachable: [
		'The human check cannot be reached. Try again shortly.',
		'मानव जाँच सेवामा पुग्न सकिएन। केही बेरमा प्रयास गर्नुहोस्।'
	],
	invalid_code: [
		'That link or code is wrong or has expired. Ask for a new one.',
		'त्यो लिङ्क वा कोड मिलेन वा म्याद सकियो। नयाँ माग्नुहोस्।'
	],
	too_many_attempts: ['Too many wrong codes. Ask for a new one.', 'धेरै पटक गलत कोड परियो। नयाँ कोड माग्नुहोस्।'],
	name_taken: ['That leaderboard name is taken.', 'त्यो अग्रसूची नाम अरूले लिइसकेका छन्।'],
	last_identity: [
		'This is your only sign-in method, so it cannot be removed.',
		'यो तपाईंको एक मात्र साइन इन माध्यम हो, त्यसैले हटाउन मिल्दैन।'
	],
	state_conflict: [
		'This has changed since you opened it. Reload and check it again.',
		'तपाईंले खोलेपछि यो बदलिएको छ। फेरि लोड गरेर हेर्नुहोस्।'
	],
	stale_revision: [
		'This entry changed since you opened it. The latest version is now shown.',
		'तपाईंले खोलेपछि यो प्रविष्टि बदलियो। अब नयाँ रूप देखाइएको छ।'
	],
	self_moderation: ['You cannot decide your own entry.', 'आफ्नै प्रविष्टिमा निर्णय गर्न मिल्दैन।'],
	other_moderator_required: [
		'You rejected this entry, so another moderator must decide the appeal.',
		'यो तपाईंले अस्वीकार गर्नुभएको हो, त्यसैले पुनरावेदन अर्को मोडरेटरले हेर्नुपर्छ।'
	],
	already_appealed: ['This entry has already been appealed once.', 'यो प्रविष्टिमा एक पटक पुनरावेदन भइसकेको छ।'],
	duplicate: ['The same entry already exists.', 'उस्तै प्रविष्टि पहिल्यै छ।'],
	pii_detected: [
		'This looks like it contains personal information. Remove it and try again.',
		'यसमा व्यक्तिगत जानकारी भए जस्तो छ। हटाएर फेरि प्रयास गर्नुहोस्।'
	],
	licence_not_cleared: [
		'The source of this task has no cleared licence, so it cannot be published.',
		'यो कार्यको स्रोतको इजाजत स्पष्ट छैन, त्यसैले प्रकाशित गर्न मिल्दैन।'
	],
	not_found: ['It could not be found.', 'फेला परेन।'],
	// OAuth callback results.
	expired: ['That sign-in took too long. Start again.', 'साइन इनको समय सकियो। फेरि सुरु गर्नुहोस्।'],
	cancelled: ['Sign-in was cancelled.', 'साइन इन रद्द गरियो।'],
	failed: ['The provider did not complete the sign-in. Try again.', 'साइन इन पूरा भएन। फेरि प्रयास गर्नुहोस्।'],
	email_unverified: [
		'That account has no verified email address. Verify it with the provider first.',
		'त्यो खातामा प्रमाणित इमेल छैन। पहिले सम्बन्धित सेवामा प्रमाणित गर्नुहोस्।'
	],
	link_required: [
		'An Akshar account with this address already exists. Sign in the way you did before, then link this method from your profile.',
		'यो ठेगानाको अक्षर खाता पहिल्यै छ। पहिलेकै माध्यमबाट साइन इन गरी प्रोफाइलबाट यो माध्यम जोड्नुहोस्।'
	],
	identity_in_use: [
		'That sign-in method belongs to another Akshar account.',
		'त्यो साइन इन माध्यम अर्को अक्षर खातासँग जोडिएको छ।'
	],
	provider_already_linked: [
		'A sign-in method of that kind is already linked.',
		'त्यस्तै प्रकारको साइन इन माध्यम पहिल्यै जोडिएको छ।'
	],
	account_disabled: ['This account is disabled.', 'यो खाता बन्द गरिएको छ।']
};

const GENERIC: Bilingual = ['Something went wrong. Try again.', 'केही गडबड भयो। फेरि प्रयास गर्नुहोस्।'];

/** Wording for an `?auth=` reason, or null when there is none. Unknown values are never echoed. */
export function authResultMessage(code: string | null, locale: Locale): string | null {
	return code ? say(locale, Object.hasOwn(ERRORS, code) ? ERRORS[code] : ERRORS.failed) : null;
}

export function describeError(error: unknown, locale: Locale): string {
	if (!(error instanceof ApiError)) return say(locale, GENERIC);
	if (error.code === 'rate_limited') {
		const minutes = formatNumber(Math.max(1, Math.ceil((error.retryAfter ?? 60) / 60)), locale);
		return say(locale, [
			`Too many requests. Try again in about ${minutes} min.`,
			`धेरै अनुरोध भयो। करिब ${minutes} मिनेटपछि प्रयास गर्नुहोस्।`
		]);
	}
	if (error.code === 'validation_failed' || error.code === 'spam_detected') {
		// The server says which field; it speaks English only.
		return locale === 'ne' ? `सर्भरले स्वीकार गरेन: ${error.errors.join(' ')}` : error.errors.join(' ');
	}
	return say(locale, Object.hasOwn(ERRORS, error.code) ? ERRORS[error.code] : GENERIC);
}
