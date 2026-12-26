import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { ApiError } from './api';
import {
	allowedDecisions,
	authResultMessage,
	BADGES,
	badgeProgress,
	describeError,
	formatDate,
	formatDelta,
	formatNumber,
	inFilter,
	linkToken,
	loadAccount,
	normalizeCode,
	safeReturnTo,
	signInPath,
	signInReturn
} from './account';

const features = (accounts: boolean) => ({
	ok: true,
	accounts,
	signIn: { google: false, github: true, email: true },
	voice: { collection: false },
	turnstileSiteKey: null
});

function stub(replies: Record<string, [number, unknown]>) {
	const calls: string[] = [];
	vi.stubGlobal('fetch', async (url: string) => {
		calls.push(url);
		const [status, body] = replies[url];
		return new Response(JSON.stringify(body), { status });
	});
	return calls;
}

afterEach(() => vi.unstubAllGlobals());

describe('safeReturnTo', () => {
	it('keeps a path on this site', () => {
		for (const path of ['/', '/profile?tab=points', '/voice', '/lab/words#top', '/authors']) {
			expect(safeReturnTo(path)).toBe(path);
		}
	});

	it('refuses anything that could leave the site', () => {
		for (const raw of [
			null,
			'',
			'profile',
			'https://evil.example/',
			'javascript:alert(1)',
			'//evil.example',
			'/\\evil.example',
			'/\t/evil.example',
			'/\n/evil.example',
			'/.//evil.example',
			'/' + 'a'.repeat(200)
		]) {
			expect(safeReturnTo(raw), String(raw)).toBe('/profile');
		}
	});

	it('refuses to loop back into signing in or into the API', () => {
		for (const raw of ['/signin', '/signin?returnTo=/x', '/auth/confirm', '/api/v1/auth/logout', '/x/../api/v1/me']) {
			expect(safeReturnTo(raw), raw).toBe('/profile');
		}
	});

	it('cleans the target of every link it builds', () => {
		expect(signInPath('//evil.example', true)).toBe('/signin?returnTo=%2Fprofile&reauth=1');
		expect(signInReturn('/playground')).toBe('/signin?returnTo=%2Fplayground');
	});

	it('stays inside the length the API accepts', () => {
		expect(signInReturn('/x?q=' + 'é'.repeat(150))).toBe('/signin?returnTo=%2Fprofile');
	});
});

describe('email sign-in input', () => {
	const token = 'A1b2-C3d4_E5f6g7H8i9J0k1L2m3N4o5P6q7R8s9T0u';

	it('reads the link token from the fragment, or from ?token=', () => {
		expect(linkToken(new URL(`https://a.test/auth/confirm#t=${token}`))).toBe(token);
		expect(linkToken(new URL(`https://a.test/auth/confirm?token=${token}`))).toBe(token);
	});

	it('ignores a missing or malformed token', () => {
		expect(linkToken(new URL('https://a.test/auth/confirm'))).toBeNull();
		expect(linkToken(new URL('https://a.test/auth/confirm#t=<script>'))).toBeNull();
	});

	it('accepts pasted codes and Devanagari digits', () => {
		expect(normalizeCode(' 123 456 ')).toBe('123456');
		expect(normalizeCode('०१२-३४५')).toBe('012345');
		expect(normalizeCode('१२३४५६७८')).toBe('123456');
	});
});

describe('badges', () => {
	const entries = (mode: 'word_correction' | 'translation', status: 'accepted' | 'pending', count: number) =>
		Array.from({ length: count }, () => ({ mode, status }));

	it('names all six in Nepali', () => {
		expect(BADGES.map((badge) => badge.name[1])).toEqual([
			'पहिलो अक्षर',
			'शब्द साथी',
			'भाषा सहयोगी',
			'स्वर साथी',
			'वाक्य साधक',
			'अक्षर संरक्षक'
		]);
	});

	it('counts accepted entries of the right kind only', () => {
		const progress = badgeProgress([], [
			...entries('word_correction', 'accepted', 7),
			...entries('word_correction', 'pending', 5),
			...entries('translation', 'accepted', 2)
		]);
		const of = (key: string) => progress.find((badge) => badge.key === key)!;
		expect(of('word_friend')).toMatchObject({ count: 7, target: 25, awardedAt: null });
		expect(of('sentence_adept').count).toBe(2);
		expect(of('language_helper').count).toBe(9);
		expect(of('voice_friend').count).toBe(0);
	});

	it('leaves earning to the server', () => {
		// The count is reached, but only an award from the server makes it earned.
		const [first] = badgeProgress([], entries('translation', 'accepted', 3));
		expect(first).toMatchObject({ count: 1, target: 1, awardedAt: null });
		const [earned] = badgeProgress(
			[{ key: 'first_letter', nameEn: 'First Letter', nameNe: 'पहिलो अक्षर', awardedAt: '2026-12-25T00:00:00Z' }],
			[]
		);
		expect(earned).toMatchObject({ count: 1, awardedAt: '2026-12-25T00:00:00Z' });
	});
});

describe('loadAccount', () => {
	let logged: ReturnType<typeof vi.spyOn>;
	beforeEach(() => {
		logged = vi.spyOn(console, 'error').mockImplementation(() => {});
	});
	afterEach(() => logged.mockRestore());

	it('treats 503 as "no accounts here", without an error or a second request', async () => {
		const calls = stub({ '/api/v1/features': [503, { ok: false, code: 'feature_unavailable', errors: ['x'] }] });
		expect(await loadAccount()).toEqual({
			availability: 'unavailable',
			features: null,
			user: null,
			roles: [],
			error: null
		});
		expect(calls).toEqual(['/api/v1/features']);
		expect(logged).not.toHaveBeenCalled();
	});

	it('does not ask for a session when accounts are off', async () => {
		const calls = stub({ '/api/v1/features': [200, features(false)] });
		expect((await loadAccount()).availability).toBe('unavailable');
		expect(calls).toEqual(['/api/v1/features']);
	});

	it('returns the signed-in person and roles', async () => {
		stub({
			'/api/v1/features': [200, features(true)],
			'/api/v1/auth/session': [200, { ok: true, user: { id: 'u1' }, csrfToken: 't', roles: ['moderator'] }]
		});
		expect(await loadAccount()).toMatchObject({ availability: 'available', user: { id: 'u1' }, roles: ['moderator'] });
	});

	it('tells a failure apart from an absent feature', async () => {
		stub({ '/api/v1/features': [500, { ok: false, code: 'internal_error', errors: ['x'] }] });
		expect((await loadAccount()).availability).toBe('failed');
	});
});

describe('wording', () => {
	it('explains known codes in both languages and never echoes an unknown one', () => {
		const error = new ApiError(403, 'recent_sign_in_required', ['Sign in again to continue.']);
		expect(describeError(error, 'en')).toContain('sign in again');
		expect(describeError(error, 'ne')).toMatch(/[\u0900-\u097f]/);
		expect(authResultMessage('<b>x</b>', 'en')).toBe(authResultMessage('failed', 'en'));
		expect(authResultMessage('constructor', 'en')).toBe(authResultMessage('failed', 'en'));
		expect(authResultMessage(null, 'en')).toBeNull();
	});

	it('gives the waiting time of a rate limit', () => {
		expect(describeError(new ApiError(429, 'rate_limited', ['x'], null, 900), 'en')).toContain('15 min');
		expect(describeError(new ApiError(429, 'rate_limited', ['x'], null, 900), 'ne')).toContain('१५');
	});
});

describe('filters and decisions', () => {
	it('sorts task types into the contribution filters', () => {
		expect(inFilter('voice_prompt', 'all')).toBe(true);
		expect(inFilter('vocabulary_verify', 'words')).toBe(true);
		expect(inFilter('best_suggestion', 'corrections')).toBe(true);
		expect(inFilter('translation', 'sentences')).toBe(true);
		expect(inFilter('translation', 'words')).toBe(false);
	});

	it('offers only decisions the state machine allows', () => {
		expect(allowedDecisions('pending')).toEqual(['accept', 'reject']);
		expect(allowedDecisions('moderated')).toEqual(['accept', 'reject', 'release']);
		expect(allowedDecisions('accepted')).toEqual(['reopen']);
		expect(allowedDecisions('rejected')).toEqual([]);
		expect(allowedDecisions('withdrawn')).toEqual([]);
	});
});

describe('numbers and dates', () => {
	it('writes Nepali digits and months without help from the browser', () => {
		expect(formatNumber(1234567, 'ne')).toBe('१२,३४,५६७');
		expect(formatDelta(5, 'ne')).toBe('+५');
		expect(formatDelta(-5, 'ne')).toBe('-५');
		expect(formatDate('2026-12-25T18:24:00Z', 'ne', true)).toBe('२६ डिसेम्बर २०२६, ००:०९');
	});

	it('uses the Kathmandu day in both languages', () => {
		expect(formatDate('2026-12-25T18:14:59Z', 'en')).toBe('25 Dec 2026');
		expect(formatDate('2026-12-25T18:15:00Z', 'en')).toBe('26 Dec 2026');
		expect(formatDate('2026-12-25T18:15:00Z', 'ne')).toBe('२६ डिसेम्बर २०२६');
	});

	it('does not depend on Nepali locale data, which Chrome lacks', () => {
		const requested: unknown[] = [];
		const { NumberFormat, DateTimeFormat } = Intl;
		const watch = <T extends object>(target: T): T =>
			new Proxy(target, {
				construct(real, args) {
					requested.push(args[0]);
					return Reflect.construct(real as unknown as new () => object, args);
				}
			});
		vi.stubGlobal('Intl', { NumberFormat: watch(NumberFormat), DateTimeFormat: watch(DateTimeFormat) });
		formatNumber(1, 'ne');
		formatDelta(1, 'ne');
		formatDate('2026-12-25T18:15:00Z', 'ne', true);
		vi.unstubAllGlobals();
		expect(requested).toHaveLength(3);
		expect(requested.every((locale) => String(locale).startsWith('en-'))).toBe(true);
	});
});
