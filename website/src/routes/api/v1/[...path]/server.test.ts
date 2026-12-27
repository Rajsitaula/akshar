import { createServer, type IncomingMessage, type Server } from 'node:http';
import type { AddressInfo } from 'node:net';
import { afterAll, beforeAll, beforeEach, describe, expect, it } from 'vitest';
import { _bodyCap, fallback, _timeoutFor } from './+server';

interface Seen {
	method?: string;
	url?: string;
	headers: IncomingMessage['headers'];
	body: string;
}

let upstream: Server;
let origin = '';
let seen: Seen[] = [];

beforeAll(async () => {
	upstream = createServer((request, response) => {
		const chunks: Buffer[] = [];
		request.on('data', (chunk: Buffer) => chunks.push(chunk));
		request.on('end', () => {
			seen.push({
				method: request.method,
				url: request.url,
				headers: request.headers,
				body: Buffer.concat(chunks).toString()
			});
			if (request.url?.includes('/start')) {
				response.writeHead(303, {
					location: 'https://provider.example/authorize',
					'set-cookie': ['a=1; Path=/', 'b=2; Path=/']
				});
				return response.end();
			}
			response.writeHead(201, { 'content-type': 'application/json' });
			response.end('{"ok":true}');
		});
	});
	await new Promise<void>((resolve) => upstream.listen(0, '127.0.0.1', resolve));
	origin = `http://127.0.0.1:${(upstream.address() as AddressInfo).port}`;
});

afterAll(() => {
	upstream.close();
	delete process.env.AKSHAR_API_ORIGIN;
});

beforeEach(() => {
	seen = [];
	process.env.AKSHAR_API_ORIGIN = origin;
});

function call(path: string, init: RequestInit & { duplex?: 'half' } = {}, address?: () => string) {
	const url = new URL(path, 'https://projectakshar.org');
	const event = {
		request: new Request(url, init),
		url,
		getClientAddress: address ?? (() => '198.51.100.7')
	};
	return fallback(event as unknown as Parameters<typeof fallback>[0]) as Promise<Response>;
}

function post(path: string, body: string, headers: Record<string, string> = {}) {
	return call(path, {
		method: 'POST',
		body,
		headers: { 'content-type': 'application/json', 'content-length': String(Buffer.byteLength(body)), ...headers }
	});
}

describe('api forwarder', () => {
	it('answers 503 when the API is not configured', async () => {
		delete process.env.AKSHAR_API_ORIGIN;
		const response = await call('/api/v1/features');
		expect(response.status).toBe(503);
		expect(await response.json()).toMatchObject({ ok: false, code: 'feature_unavailable' });
	});

	it('answers 503 when the API cannot be reached', async () => {
		process.env.AKSHAR_API_ORIGIN = 'http://127.0.0.1:1';
		expect((await call('/api/v1/features')).status).toBe(503);
	});

	it('forwards the body and only the allowed headers, with the real client address', async () => {
		const response = await post('/api/v1/lab/submissions?x=1', '{"mode":"translation"}', {
			cookie: 'akshar_session=t',
			'x-csrf-token': 'c',
			'x-akshar-client-ip': '6.6.6.6',
			'x-akshar-anything': 'spoofed',
			'x-forwarded-for': '6.6.6.6',
			authorization: 'Bearer secret'
		});
		expect(response.status).toBe(201);
		expect(seen).toHaveLength(1);
		expect(seen[0]).toMatchObject({ method: 'POST', url: '/api/v1/lab/submissions?x=1', body: '{"mode":"translation"}' });
		expect(seen[0].headers['x-akshar-client-ip']).toBe('198.51.100.7');
		expect(seen[0].headers.cookie).toBe('akshar_session=t');
		expect(seen[0].headers['x-csrf-token']).toBe('c');
		for (const dropped of ['x-akshar-anything', 'x-forwarded-for', 'authorization']) {
			expect(seen[0].headers[dropped]).toBeUndefined();
		}
	});

	it('still forwards when the client address is unknown', async () => {
		await call('/api/v1/features', {}, () => {
			throw new Error('no address header');
		});
		expect(seen[0].headers['x-akshar-client-ip']).toBe('127.0.0.1');
	});

	it('passes redirects and every cookie through, with mutable headers', async () => {
		const response = await call('/api/v1/auth/google/start');
		expect(response.status).toBe(303);
		expect(response.headers.get('location')).toBe('https://provider.example/authorize');
		expect(response.headers.getSetCookie()).toEqual(['a=1; Path=/', 'b=2; Path=/']);
		expect(() => response.headers.set('x-frame-options', 'DENY')).not.toThrow();
	});

	it('refuses oversized and unmeasured bodies without calling the API', async () => {
		expect((await post('/api/v1/lab/submissions', 'x'.repeat(16 * 1024 + 1))).status).toBe(413);
		const unmeasured = await call('/api/v1/lab/submissions', {
			method: 'POST',
			body: '{}',
			headers: { 'content-type': 'application/json' }
		});
		expect(unmeasured.status).toBe(411);
		expect(seen).toHaveLength(0);
	});

	it('gives audio and long operations their own limits', () => {
		expect(_bodyCap('PUT', '/api/v1/voice/recordings/abc/audio')).toBe(3 * 1024 * 1024);
		expect(_bodyCap('POST', '/api/v1/voice/transcribe')).toBe(3 * 1024 * 1024);
		expect(_bodyCap('POST', '/api/v1/admin/translit/batches')).toBe(4 * 1024 * 1024);
		expect(_bodyCap('GET', '/api/v1/admin/translit/batches')).toBe(16 * 1024);
		expect(_bodyCap('POST', '/api/v1/voice/recordings/abc/audio')).toBe(16 * 1024);
		expect(_bodyCap('POST', '/api/v1/admin/tasks')).toBe(64 * 1024);
		expect(_timeoutFor('/api/v1/voice/recordings/abc/audio')).toBe(65_000);
		expect(_timeoutFor('/api/v1/voice/transcribe')).toBe(65_000);
		expect(_timeoutFor('/api/v1/admin/translit/batches')).toBe(65_000);
		expect(_timeoutFor('/api/v1/admin/snapshots')).toBe(125_000);
		expect(_timeoutFor('/api/v1/admin/voice/exports')).toBe(125_000);
		expect(_timeoutFor('/api/v1/admin/translit/exports')).toBe(125_000);
		expect(_timeoutFor('/api/v1/admin/translit/exports/exp-1/download')).toBe(125_000);
		expect(_timeoutFor('/api/v1/me/export')).toBe(35_000);
		expect(_timeoutFor('/api/v1/features')).toBe(10_000);
	});
});
