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

/** The request handling the word review routes share: rate limit, body, Turnstile, identity. */

import { json, type RequestEvent } from '@sveltejs/kit';
import { deriveClientFingerprint } from './auth';
import type { ServiceError } from './contributions';
import { rateLimiter } from './rateLimit';
import { verifyTurnstileToken } from './turnstile';

export function clientIp(event: Pick<RequestEvent, 'getClientAddress'>): string {
	try {
		return event.getClientAddress();
	} catch {
		return '127.0.0.1';
	}
}

export function voterFingerprint(event: Pick<RequestEvent, 'getClientAddress' | 'request'>): string {
	return deriveClientFingerprint(clientIp(event), event.request.headers.get('user-agent'));
}

export function errorResponse(error: ServiceError): Response {
	return json(
		{ ok: false, code: error.code, errors: error.errors, existingId: error.existingId },
		{ status: error.status }
	);
}

const refuse = (status: number, code: string, message: string, headers?: Record<string, string>) =>
	json({ ok: false, code, errors: [message] }, { status, headers });

export function unauthorized(): Response {
	return refuse(401, 'unauthorized', 'Administrator authentication required.');
}

/** A rate-limited, parsed JSON body; `turnstile` also demands a passed human check. */
export async function readPublicBody(
	event: Pick<RequestEvent, 'getClientAddress' | 'request'>,
	bucket: 'submit' | 'vote' | 'report',
	options: { turnstile?: boolean } = {}
): Promise<{ ok: true; body: Record<string, unknown> } | { ok: false; response: Response }> {
	const ip = clientIp(event);
	const limit = rateLimiter.check(ip, bucket);
	if (!limit.allowed) {
		return {
			ok: false,
			response: refuse(429, 'rate_limited', `Rate limit exceeded. Retry in ${limit.retryAfterSeconds} seconds.`, {
				'Retry-After': String(limit.retryAfterSeconds)
			})
		};
	}

	let body: unknown;
	try {
		body = await event.request.json();
	} catch {
		body = null;
	}
	if (!body || typeof body !== 'object' || Array.isArray(body)) {
		return { ok: false, response: refuse(400, 'invalid_json', 'Request body must be a JSON object.') };
	}
	const fields = body as Record<string, unknown>;

	if (options.turnstile) {
		const token = typeof fields.turnstileToken === 'string' ? fields.turnstileToken : '';
		const check = await verifyTurnstileToken(token, ip);
		if (!check.ok) {
			return {
				ok: false,
				response: refuse(400, 'turnstile_failed', check.message ?? 'Human verification failed.')
			};
		}
	}
	return { ok: true, body: fields };
}
