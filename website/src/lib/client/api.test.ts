import { afterEach, describe, expect, it, vi } from 'vitest';
import {
	ApiError,
	getReviewQueue,
	getSession,
	listVoicePrompts,
	signInUrl,
	submit,
	submitVoiceVote,
	transcribeVoiceDraft,
	uploadRecording,
	voiceExportDownloadUrl
} from './api';

interface Call {
	url: string;
	init: RequestInit;
}

function stub(...replies: [number, unknown, Record<string, string>?][]) {
	const calls: Call[] = [];
	vi.stubGlobal('fetch', async (url: string, init: RequestInit) => {
		calls.push({ url, init });
		const [status, body, headers] = replies[Math.min(calls.length - 1, replies.length - 1)];
		return new Response(JSON.stringify(body), { status, headers });
	});
	return calls;
}

afterEach(() => vi.unstubAllGlobals());

const answer = {
	mode: 'transliteration' as const,
	payload: { roman: 'ghar', devanagari: 'घर' },
	cc0Consent: true,
	consentTextVersion: 'cc0-v1'
};

describe('api client', () => {
	it('sends typed text in the body, never in the URL', async () => {
		const calls = stub([201, { ok: true }]);
		await submit(answer);
		expect(calls[0].url).toBe('/api/v1/lab/submissions');
		expect(calls[0].init.method).toBe('POST');
		expect(JSON.parse(calls[0].init.body as string)).toEqual(answer);
		expect(calls[0].init.headers).toMatchObject({ 'content-type': 'application/json' });
	});

	it('refreshes an out-of-date CSRF token once and retries', async () => {
		const calls = stub(
			[403, { ok: false, code: 'csrf_failed', errors: ['old'] }],
			[200, { ok: true, user: { id: 'u' }, csrfToken: 'fresh', roles: [] }],
			[201, { ok: true }]
		);
		await submit(answer);
		expect(calls.map((c) => c.url)).toEqual([
			'/api/v1/lab/submissions',
			'/api/v1/auth/session',
			'/api/v1/lab/submissions'
		]);
		expect(calls[2].init.headers).toMatchObject({ 'x-csrf-token': 'fresh' });
	});

	it('reports the API error with its code and retry delay', async () => {
		stub([429, { ok: false, code: 'rate_limited', errors: ['Slow down.'] }, { 'retry-after': '30' }]);
		const error = await getReviewQueue('translation', 5).catch((e: unknown) => e);
		expect(error).toBeInstanceOf(ApiError);
		expect(error).toMatchObject({ status: 429, code: 'rate_limited', retryAfter: 30, message: 'Slow down.' });
	});

	it('uploads audio as audio/wav with the token', async () => {
		const calls = stub([200, { ok: true, csrfToken: 't', user: null, roles: [] }]);
		await getSession();
		await uploadRecording('abc', new Blob(['RIFF']));
		expect(calls[1].url).toBe('/api/v1/voice/recordings/abc/audio');
		expect(calls[1].init.headers).toEqual({ 'content-type': 'audio/wav', 'x-csrf-token': 't' });
	});

	it('builds sign-in links without fetching', () => {
		expect(signInUrl('google', '/lab')).toBe('/api/v1/auth/google/start?returnTo=%2Flab');
		expect(signInUrl('github', '/account', true)).toContain('link=1');
	});

	it('preserves bilingual errorsNe and reasonCode on ApiError', async () => {
		stub([
			422,
			{
				ok: false,
				code: 'audio_rejected',
				reasonCode: 'silent',
				errors: ['Recording is too quiet.'],
				errorsNe: ['रेकर्डिङ धेरै मधुरो छ।']
			}
		]);
		const err = await uploadRecording('rec1', new Blob(['RIFF'])).catch((e: unknown) => e);
		expect(err).toBeInstanceOf(ApiError);
		expect(err).toMatchObject({
			status: 422,
			code: 'audio_rejected',
			reasonCode: 'silent',
			errors: ['Recording is too quiet.'],
			errorsNe: ['रेकर्डिङ धेरै मधुरो छ।']
		});
	});

	it('sends voice prompt filters, natural-speech transcribe, verification votes, and export URLs', async () => {
		const calls = stub([200, { prompts: [] }], [200, { transcript: 'नमस्ते' }], [200, { verdict: 'exact_match' }]);
		await listVoicePrompts({ mode: 'natural_speech', category: 'regional', limit: 10 });
		expect(calls[0].url).toBe('/api/v1/voice/prompts?mode=natural_speech&category=regional&limit=10');

		await transcribeVoiceDraft(new Blob(['RIFF']));
		expect(calls[1].url).toBe('/api/v1/voice/transcribe');
		expect(calls[1].init.method).toBe('POST');
		expect(calls[1].init.headers).toMatchObject({ 'content-type': 'audio/wav' });

		await submitVoiceVote('rec-1', { verdict: 'exact_match', listenMs: 2400, reviewDurationMs: 3200 });
		expect(calls[2].url).toBe('/api/v1/voice/verify/rec-1/vote');
		expect(calls[2].init.method).toBe('POST');

		expect(voiceExportDownloadUrl('exp-1', 'hf_metadata')).toBe(
			'/api/v1/admin/voice/exports/exp-1/download?format=hf_metadata'
		);
	});
});
