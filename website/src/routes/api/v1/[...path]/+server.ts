/**
 * Streaming forwarder from /api/v1/* to the Go API. The browser only ever talks to this origin;
 * the API is reachable on the internal network alone. When AKSHAR_API_ORIGIN is unset the site
 * keeps working and every /api/v1 route answers 503.
 */
import type { RequestHandler } from './$types';

/** The only request headers that reach the API. Anything else, including X-Forwarded-*, is dropped. */
const REQUEST_HEADERS = [
	'content-type',
	'content-length',
	'cookie',
	'origin',
	'sec-fetch-site',
	'x-csrf-token',
	'user-agent'
];

const KIB = 1024;
const AUDIO_UPLOAD = /^\/api\/v1\/voice\/recordings\/[^/]+\/audio$/;
const AUDIO_TRANSCRIBE = '/api/v1/voice/transcribe';
const TRANSLIT_BATCH_UPLOAD = '/api/v1/admin/translit/batches';

/** Request body cap per route, matching the limits the API enforces itself. */
export function _bodyCap(method: string, path: string): number {
	if (method === 'PUT' && AUDIO_UPLOAD.test(path)) return 3 * KIB * KIB;
	if (method === 'POST' && path === AUDIO_TRANSCRIBE) return 3 * KIB * KIB;
	if (method === 'POST' && path === TRANSLIT_BATCH_UPLOAD) return 4 * KIB * KIB;
	if (method === 'POST' && path === '/api/v1/admin/tasks') return 64 * KIB;
	return 16 * KIB;
}

/** How long to wait for the whole exchange, in milliseconds. */
export function _timeoutFor(path: string): number {
	if (
		path.startsWith('/api/v1/admin/snapshots') ||
		path.startsWith('/api/v1/admin/voice/exports') ||
		path.startsWith('/api/v1/admin/translit/exports')
	) {
		return 125_000;
	}
	if (path.endsWith('/audio') || path === AUDIO_TRANSCRIBE || path === TRANSLIT_BATCH_UPLOAD) return 65_000;
	// Export, account deletion and voice withdrawal may take up to 30 s in the API.
	if (path === '/api/v1/me/export' || path === '/api/v1/me/deletion' || path.includes('/voice/') || path.includes('/recordings/')) {
		return 35_000;
	}
	return 10_000;
}

function failure(status: number, code: string, message: string): Response {
	return new Response(JSON.stringify({ ok: false, code, errors: [message], existingId: null }), {
		status,
		headers: { 'content-type': 'application/json', 'cache-control': 'no-store' }
	});
}

const unavailable = () => failure(503, 'feature_unavailable', 'This feature is not available right now.');

export const fallback: RequestHandler = async ({ request, url, getClientAddress }) => {
	// Read per request, as the other server modules read their settings from process.env.
	const origin = process.env.AKSHAR_API_ORIGIN?.trim();
	if (!origin) return unavailable();

	const headers = new Headers();
	for (const name of REQUEST_HEADERS) {
		const value = request.headers.get(name);
		if (value !== null) headers.set(name, value);
	}
	try {
		headers.set('x-akshar-client-ip', getClientAddress());
	} catch {
		// No trusted proxy header; the API then treats all such callers as one address.
		headers.set('x-akshar-client-ip', '127.0.0.1');
	}

	const hasBody = request.body !== null && request.method !== 'GET' && request.method !== 'HEAD';
	if (hasBody) {
		const declared = request.headers.get('content-length');
		if (declared === null || !/^\d+$/.test(declared)) {
			return failure(411, 'length_required', 'Content-Length is required.');
		}
		if (Number(declared) > _bodyCap(request.method, url.pathname)) {
			return failure(413, 'too_large', 'The request is too large.');
		}
	} else {
		headers.delete('content-length');
	}

	let upstream: Response;
	try {
		upstream = await fetch(new URL(url.pathname + url.search, origin), {
			method: request.method,
			headers,
			body: hasBody ? request.body : undefined,
			// OAuth answers are redirects the browser must follow itself.
			redirect: 'manual',
			signal: AbortSignal.timeout(_timeoutFor(url.pathname)),
			...(hasBody ? { duplex: 'half' } : {})
		} as RequestInit);
	} catch (error) {
		// The error name only: a message could carry the request URL.
		console.error('api forwarder: upstream request failed:', error instanceof Error ? error.name : 'unknown');
		return unavailable();
	}

	// A copy, because fetch's response headers cannot be changed and hooks.server.ts sets some.
	const responseHeaders = new Headers(upstream.headers);
	if (responseHeaders.has('content-encoding')) {
		// fetch has already decoded the body.
		responseHeaders.delete('content-encoding');
		responseHeaders.delete('content-length');
	}
	for (const name of ['transfer-encoding', 'connection', 'keep-alive']) responseHeaders.delete(name);

	return new Response(upstream.body, { status: upstream.status, headers: responseHeaders });
};
