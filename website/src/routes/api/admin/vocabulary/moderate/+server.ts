import { json } from '@sveltejs/kit';
import type { RequestHandler } from './$types';
import { errorResponse, unauthorized } from '$lib/server/vocabHttp';
import { getVocabularyService, type AdminInput } from '$lib/server/vocabulary';

export const POST: RequestHandler = async ({ request, locals }) => {
	if (!locals.isAdmin) return unauthorized();
	let body: (AdminInput & { id?: string }) | null = null;
	try {
		body = (await request.json()) as AdminInput & { id?: string };
	} catch {
		body = null;
	}
	if (!body?.id || !body.action) {
		return json(
			{ ok: false, code: 'missing_fields', errors: ['Item id and moderation action are required.'] },
			{ status: 400 }
		);
	}
	const result = await getVocabularyService().adminAct(body.id, body);
	if (!result.ok) return errorResponse(result);
	return json({ ok: true, item: result.data });
};
