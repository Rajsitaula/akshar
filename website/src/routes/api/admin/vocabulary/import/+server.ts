import { json } from '@sveltejs/kit';
import type { RequestHandler } from './$types';
import { getVocabStore } from '$lib/server/vocabDb';
import { unauthorized } from '$lib/server/vocabHttp';
import { importReviewQueue } from '$lib/server/vocabImport';

const MAX_BYTES = 512 * 1024;

/** Takes the review queue as the request body: `text/tab-separated-values`. */
export const POST: RequestHandler = async ({ request, locals }) => {
	if (!locals.isAdmin) return unauthorized();
	if (!request.headers.get('content-type')?.startsWith('text/tab-separated-values')) {
		return json(
			{ ok: false, code: 'wrong_type', errors: ['Send the file as text/tab-separated-values.'] },
			{ status: 415 }
		);
	}
	const tsv = await request.text();
	if (tsv.length > MAX_BYTES) {
		return json(
			{ ok: false, code: 'too_large', errors: ['The queue file must be under 512 KB.'] },
			{ status: 413 }
		);
	}
	const report = await importReviewQueue(getVocabStore(), tsv, 'maintainer');
	return json({ ok: true, report });
};
