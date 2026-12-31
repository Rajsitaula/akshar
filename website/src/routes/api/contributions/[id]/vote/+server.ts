import { json } from '@sveltejs/kit';
import type { RequestHandler } from './$types';
import { getContributionService, toPublicOutcome } from '$lib/server/contributions';
import type { VoteType } from '$lib/server/types';
import { errorResponse, readPublicBody, voterFingerprint } from '$lib/server/vocabHttp';

export const POST: RequestHandler = async (event) => {
	const read = await readPublicBody(event, 'vote');
	if (!read.ok) return read.response;
	const { voteType, suggestedCorrection, comment } = read.body;
	const result = await getContributionService().voteOnContribution(event.params.id, {
		voterFingerprint: voterFingerprint(event),
		voteType: voteType as VoteType,
		suggestedCorrection: typeof suggestedCorrection === 'string' ? suggestedCorrection : null,
		comment: typeof comment === 'string' ? comment : null
	});
	if (!result.ok) return errorResponse(result);

	const { voterFingerprint: _private, ...vote } = result.data.vote;
	return json({ ok: true, contribution: toPublicOutcome(result.data.contribution), vote });
};
