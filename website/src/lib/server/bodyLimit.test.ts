import { describe, expect, it } from 'vitest';
import { handle } from '../../hooks.server';
import { bodyLimitFailure, MAX_AUDIO_BODY_BYTES, MAX_BODY_BYTES } from './bodyLimit';

const AUDIO = '/api/v1/voice/recordings/0b7c/audio';

function request(method: string, path: string, length?: number | string, body = true): Request {
	const headers: Record<string, string> = {};
	if (length !== undefined) headers['content-length'] = String(length);
	return new Request(`http://localhost${path}`, {
		method,
		headers,
		body: body && method !== 'GET' ? 'x' : undefined
	});
}

const status = (method: string, path: string, length?: number | string, body = true) =>
	bodyLimitFailure(request(method, path, length, body), path)?.status ?? null;

describe('request body caps', () => {
	it('caps ordinary writes at 512 KiB', () => {
		for (const path of ['/api/contributions', '/api/v1/lab/submissions', '/admin']) {
			expect(status('POST', path, MAX_BODY_BYTES)).toBeNull();
			expect(status('POST', path, MAX_BODY_BYTES + 1)).toBe(413);
		}
	});

	it('allows 4 MiB only for audio uploads, natural-speech draft transcription, and admin translit batches', () => {
		expect(status('PUT', AUDIO, MAX_AUDIO_BODY_BYTES)).toBeNull();
		expect(status('PUT', AUDIO, MAX_AUDIO_BODY_BYTES + 1)).toBe(413);
		expect(status('POST', '/api/v1/voice/transcribe', MAX_AUDIO_BODY_BYTES)).toBeNull();
		expect(status('POST', '/api/v1/voice/transcribe', MAX_AUDIO_BODY_BYTES + 1)).toBe(413);
		expect(status('POST', '/api/v1/admin/translit/batches', MAX_AUDIO_BODY_BYTES)).toBeNull();
		expect(status('POST', '/api/v1/admin/translit/batches', MAX_AUDIO_BODY_BYTES + 1)).toBe(413);
		expect(status('PUT', '/api/v1/admin/translit/batches', MAX_BODY_BYTES + 1)).toBe(413);
		expect(status('POST', AUDIO, MAX_BODY_BYTES + 1)).toBe(413);
		expect(status('PUT', `${AUDIO}/extra`, MAX_BODY_BYTES + 1)).toBe(413);
		expect(status('PUT', '/api/v1/voice/recordings/a/b/audio', MAX_BODY_BYTES + 1)).toBe(413);
	});

	it('refuses a body whose length is missing or malformed', () => {
		expect(status('POST', '/api/contributions')).toBe(411);
		expect(status('POST', '/api/contributions', '1e3')).toBe(400);
		expect(status('GET', '/voice')).toBeNull();
		expect(status('DELETE', '/api/v1/me/recordings/a', undefined, false)).toBeNull();
	});
});

async function run(input: Request) {
	let resolved = false;
	const event = {
		request: input,
		url: new URL(input.url),
		cookies: { get: () => undefined },
		locals: {}
	};
	const response = await handle({
		event: event as never,
		resolve: async () => {
			resolved = true;
			return new Response('ok');
		}
	});
	return { response, resolved };
}

describe('hooks', () => {
	it('refuses an oversized write before the route runs, with the security headers', async () => {
		const { response, resolved } = await run(request('POST', '/api/contributions', MAX_BODY_BYTES + 1));
		expect(response.status).toBe(413);
		expect(resolved).toBe(false);
		expect(response.headers.get('x-content-type-options')).toBe('nosniff');
	});

	it('lets the microphone be asked for on /voice and /playground routes only', async () => {
		const policy = async (path: string) =>
			(await run(request('GET', path))).response.headers.get('permissions-policy');
		for (const path of ['/voice', '/voice/recordings', '/playground', '/playground/voice']) {
			expect(await policy(path)).toBe('camera=(), microphone=(self), geolocation=()');
		}
		for (const path of ['/', '/voicemail', '/playgroundx', '/keyboard', '/api/v1/features']) {
			expect(await policy(path)).toBe('camera=(), microphone=(), geolocation=()');
		}
	});
});
