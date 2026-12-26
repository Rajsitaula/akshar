import { json } from '@sveltejs/kit';
import type { RequestHandler } from './$types';
import {
	getContributionService,
	isPublicStatus,
	toPublicContribution
} from '$lib/server/contributions';
import { rateLimiter } from '$lib/server/rateLimit';
import { verifyTurnstileToken } from '$lib/server/turnstile';
import type { ContributionCreateInput, ContributionKind, ContributionStatus } from '$lib/server/types';

function safeClientIp(getAddress: () => string): string {
	try {
		return getAddress();
	} catch {
		return '127.0.0.1';
	}
}

export const GET: RequestHandler = async ({ url, locals }) => {
	const service = getContributionService();
	const rawStatus = url.searchParams.get('status') ?? 'pending';
	const rawKind = url.searchParams.get('kind') ?? 'all';
	const search = url.searchParams.get('q') ?? undefined;
	const limit = Number.parseInt(url.searchParams.get('limit') ?? '50', 10) || 50;
	const offset = Number.parseInt(url.searchParams.get('offset') ?? '0', 10) || 0;

	const allowedStatuses = new Set(['pending', 'verified', 'rejected', 'disputed', 'all']);
	const allowedKinds = new Set(['transliteration', 'dictionary', 'sentence', 'all']);

	const status = (allowedStatuses.has(rawStatus) ? rawStatus : 'pending') as
		| ContributionStatus
		| 'all';
	const kind = (allowedKinds.has(rawKind) ? rawKind : 'all') as ContributionKind | 'all';

	// Anything but an authenticated administrator reads only the public states and fields.
	const isAdmin = locals.isAdmin === true;
	const filter = { status, kind, search, limit, offset };
	const [items, stats] = await Promise.all([
		isAdmin ? service.listContributions(filter) : service.listPublicContributions(filter),
		service.getStats()
	]);
	const restricted = !isAdmin && status !== 'all' && !isPublicStatus(status);

	return json({ ok: true, items, stats, ...(restricted ? { restricted } : {}) });
};

export const POST: RequestHandler = async ({ request, getClientAddress }) => {
	const ip = safeClientIp(getClientAddress);
	const limit = rateLimiter.check(ip, 'submit');
	if (!limit.allowed) {
		return json(
			{
				ok: false,
				code: 'rate_limited',
				errors: [
					`Too many submissions from your network. Please wait ${limit.retryAfterSeconds} seconds and try again.`
				]
			},
			{
				status: 429,
				headers: { 'Retry-After': String(limit.retryAfterSeconds) }
			}
		);
	}

	let body: (ContributionCreateInput & { turnstileToken?: string }) | null = null;
	try {
		body = (await request.json()) as ContributionCreateInput & { turnstileToken?: string };
	} catch {
		return json(
			{ ok: false, code: 'invalid_json', errors: ['Request body must be valid JSON.'] },
			{ status: 400 }
		);
	}

	const turnstile = await verifyTurnstileToken(body?.turnstileToken, ip);
	if (!turnstile.ok) {
		return json(
			{
				ok: false,
				code: 'turnstile_failed',
				errors: [turnstile.message ?? 'Human verification failed.']
			},
			{ status: 400 }
		);
	}

	const service = getContributionService();
	const result = await service.submitContribution({
		kind: body.kind,
		romanizedInput: body.romanizedInput,
		devanagariText: body.devanagariText,
		alternativeSpellings: body.alternativeSpellings,
		meaningPos: body.meaningPos,
		usageExample: body.usageExample,
		sentenceTag: body.sentenceTag,
		contextNote: body.contextNote,
		contributorHandle: body.contributorHandle,
		isAnonymous: body.isAnonymous,
		cc0Consent: body.cc0Consent
	});

	if (!result.ok) {
		return json(
			{
				ok: false,
				code: result.code,
				errors: result.errors,
				existingId: result.existingId
			},
			{ status: result.status }
		);
	}

	return json({ ok: true, contribution: toPublicContribution(result.data) }, { status: 201 });
};
