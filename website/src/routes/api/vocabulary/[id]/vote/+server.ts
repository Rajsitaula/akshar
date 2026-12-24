import { json } from '@sveltejs/kit';
import type { RequestHandler } from './$types';
import type { VocabChoice } from '$lib/vocabTaxonomy';
import { errorResponse, readPublicBody, voterFingerprint } from '$lib/server/vocabHttp';
import { getVocabularyService } from '$lib/server/vocabulary';

export const POST: RequestHandler = async (event) => {
	const read = await readPublicBody(event, 'vote', { turnstile: true });
	if (!read.ok) return read.response;
	const { choice, value, offensive, comment, cc0Consent } = read.body;
	const result = await getVocabularyService().vote(event.params.id, {
		voterFingerprint: voterFingerprint(event),
		choice: choice as VocabChoice,
		value: typeof value === 'string' ? value : null,
		offensive: offensive === true,
		comment: typeof comment === 'string' ? comment : null,
		cc0Consent: cc0Consent === true
	});
	if (!result.ok) return errorResponse(result);
	return json({ ok: true, ...result.data });
};
