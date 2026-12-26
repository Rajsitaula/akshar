import { json } from '@sveltejs/kit';
import type { RequestHandler } from './$types';
import { deriveClientFingerprint } from '$lib/server/auth';
import { getContributionService, toPublicOutcome } from '$lib/server/contributions';
import { rateLimiter } from '$lib/server/rateLimit';
import type { VoteType } from '$lib/server/types';

function safeClientIp(getAddress: () => string): string {
	try {
		return getAddress();
	} catch {
		return '127.0.0.1';
	}
}

export const POST: RequestHandler = async ({ params, request, getClientAddress }) => {
	const ip = safeClientIp(getClientAddress);
	const limit = rateLimiter.check(ip, 'vote');
	if (!limit.allowed) {
		return json(
			{
				ok: false,
				code: 'rate_limited',
				errors: [`Rate limit exceeded. Retry in ${limit.retryAfterSeconds} seconds.`]
			},
			{
				status: 429,
				headers: { 'Retry-After': String(limit.retryAfterSeconds) }
			}
		);
	}

	let body: { voteType?: VoteType; suggestedCorrection?: string; comment?: string } | null = null;
	try {
		body = (await request.json()) as {
			voteType?: VoteType;
			suggestedCorrection?: string;
			comment?: string;
		};
	} catch {
		return json(
			{ ok: false, code: 'invalid_json', errors: ['Request body must be valid JSON.'] },
			{ status: 400 }
		);
	}

	const voterFingerprint = deriveClientFingerprint(ip, request.headers.get('user-agent'));
	const service = getContributionService();
	const result = await service.voteOnContribution(params.id, {
		voterFingerprint,
		voteType: body.voteType as VoteType,
		suggestedCorrection: body.suggestedCorrection,
		comment: body.comment
	});

	if (!result.ok) {
		return json(
			{ ok: false, code: result.code, errors: result.errors },
			{ status: result.status }
		);
	}

	return json({
		ok: true,
		contribution: toPublicOutcome(result.data.contribution),
		vote: result.data.vote
	});
};
