import { json } from '@sveltejs/kit';
import type { RequestHandler } from './$types';
import { VOCAB_TASKS, type VocabTask } from '$lib/vocabTaxonomy';
import { errorResponse, readPublicBody, voterFingerprint } from '$lib/server/vocabHttp';
import { getVocabularyService, type SuggestionInput } from '$lib/server/vocabulary';

export const GET: RequestHandler = async (event) => {
	const { url } = event;
	const task = VOCAB_TASKS.find((t) => t.task === url.searchParams.get('task'))?.task as
		| VocabTask
		| undefined;
	const result = await getVocabularyService().listForReview({
		voterFingerprint: voterFingerprint(event),
		task,
		view: url.searchParams.get('view') === 'validated' ? 'validated' : 'open',
		includeOffensive: url.searchParams.get('offensive') === '1',
		limit: Number.parseInt(url.searchParams.get('limit') ?? '20', 10) || 20
	});
	return json({ ok: true, ...result }, { headers: { 'cache-control': 'no-store' } });
};

export const POST: RequestHandler = async (event) => {
	const read = await readPublicBody(event, 'submit', { turnstile: true });
	if (!read.ok) return read.response;
	const result = await getVocabularyService().suggest(
		read.body as unknown as SuggestionInput,
		voterFingerprint(event)
	);
	if (!result.ok) return errorResponse(result);
	return json({ ok: true, ...result.data }, { status: 201 });
};
