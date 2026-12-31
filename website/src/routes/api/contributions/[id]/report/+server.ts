import { json } from '@sveltejs/kit';
import type { RequestHandler } from './$types';
import { getContributionService, toPublicOutcome } from '$lib/server/contributions';
import type { AbuseReason } from '$lib/server/types';
import { errorResponse, readPublicBody, voterFingerprint } from '$lib/server/vocabHttp';

export const POST: RequestHandler = async (event) => {
	const read = await readPublicBody(event, 'report');
	if (!read.ok) return read.response;
	const { reason, details } = read.body;
	const result = await getContributionService().reportContribution(event.params.id, {
		reporterFingerprint: voterFingerprint(event),
		reason: reason as AbuseReason,
		details: typeof details === 'string' ? details : null
	});
	if (!result.ok) return errorResponse(result);

	const { reporterFingerprint: _private, ...report } = result.data.report;
	return json({ ok: true, contribution: toPublicOutcome(result.data.contribution), report });
};
