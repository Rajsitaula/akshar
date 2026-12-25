import { json } from '@sveltejs/kit';
import type { RequestHandler } from './$types';
import type { AbuseReason } from '$lib/server/types';
import { errorResponse, readPublicBody, voterFingerprint } from '$lib/server/vocabHttp';
import { getVocabularyService } from '$lib/server/vocabulary';

export const POST: RequestHandler = async (event) => {
	const read = await readPublicBody(event, 'report');
	if (!read.ok) return read.response;
	const { reason, details } = read.body;
	const result = await getVocabularyService().report(event.params.id, {
		reporterFingerprint: voterFingerprint(event),
		reason: reason as AbuseReason,
		details: typeof details === 'string' ? details : null
	});
	if (!result.ok) return errorResponse(result);
	return json({ ok: true, ...result.data });
};
