/**
 * Request body caps for the whole site, applied in hooks.server.ts before anything reads or
 * forwards a body. adapter-node's BODY_SIZE_LIMIT is one number for every route and has to be
 * 4M for audio uploads, so the smaller cap on every other write lives here.
 */

const KIB = 1024;

export const MAX_BODY_BYTES = 512 * KIB;
export const MAX_AUDIO_BODY_BYTES = 4 * KIB * KIB;

const AUDIO_UPLOAD = /^\/api\/v1\/voice\/recordings\/[^/]+\/audio$/;
const AUDIO_TRANSCRIBE = '/api/v1/voice/transcribe';
const TRANSLIT_BATCH_UPLOAD = '/api/v1/admin/translit/batches';

export function bodyCapFor(method: string, pathname: string): number {
	if (method === 'PUT' && AUDIO_UPLOAD.test(pathname)) return MAX_AUDIO_BODY_BYTES;
	if (method === 'POST' && pathname === AUDIO_TRANSCRIBE) return MAX_AUDIO_BODY_BYTES;
	if (method === 'POST' && pathname === TRANSLIT_BATCH_UPLOAD) return MAX_AUDIO_BODY_BYTES;
	return MAX_BODY_BYTES;
}

function failure(status: number, code: string, message: string): Response {
	return new Response(JSON.stringify({ ok: false, code, errors: [message], existingId: null }), {
		status,
		headers: { 'content-type': 'application/json', 'cache-control': 'no-store' }
	});
}

/**
 * The refusal to send, or null when the request may go on. A body with no declared length is
 * refused: its size cannot be checked without reading it.
 */
export function bodyLimitFailure(request: Request, pathname: string): Response | null {
	const declared = request.headers.get('content-length');
	if (declared === null) {
		return request.body === null
			? null
			: failure(411, 'length_required', 'Content-Length is required.');
	}
	if (!/^\d+$/.test(declared)) {
		return failure(400, 'validation_failed', 'Content-Length is not valid.');
	}
	if (Number(declared) > bodyCapFor(request.method, pathname)) {
		return failure(413, 'too_large', 'The request is too large.');
	}
	return null;
}
