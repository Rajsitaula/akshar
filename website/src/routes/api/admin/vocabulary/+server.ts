import { json } from '@sveltejs/kit';
import type { RequestHandler } from './$types';
import { unauthorized } from '$lib/server/vocabHttp';
import { getVocabularyService } from '$lib/server/vocabulary';
import type { VocabStatus } from '$lib/server/vocabTypes';

const STATUSES: VocabStatus[] = ['awaiting_signoff', 'disputed', 'pending', 'verified', 'rejected'];

export const GET: RequestHandler = async ({ locals, url }) => {
	if (!locals.isAdmin) return unauthorized();
	const service = getVocabularyService();
	const id = url.searchParams.get('id');
	if (id) {
		const detail = await service.adminDetail(id);
		return detail
			? json({ ok: true, ...detail }, { headers: { 'cache-control': 'no-store' } })
			: json({ ok: false, code: 'not_found', errors: ['Item not found.'] }, { status: 404 });
	}
	const status = STATUSES.find((s) => s === url.searchParams.get('status'));
	const overview = await service.adminOverview({ statuses: status ? [status] : undefined });
	return json({ ok: true, ...overview }, { headers: { 'cache-control': 'no-store' } });
};
