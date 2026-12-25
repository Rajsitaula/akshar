import { json } from '@sveltejs/kit';
import type { RequestHandler } from './$types';
import { getStore } from '$lib/server/db';
import { getVocabStore } from '$lib/server/vocabDb';
import { exportDecisions, exportManifest } from '$lib/server/vocabExport';
import { unauthorized } from '$lib/server/vocabHttp';

/** Validated decisions as JSONL, or with `?format=manifest` the manifest that describes them. */
export const GET: RequestHandler = async ({ locals, url }) => {
	if (!locals.isAdmin) return unauthorized();
	const { rows, jsonl } = await exportDecisions(getVocabStore(), getStore());
	if (url.searchParams.get('format') === 'manifest') {
		return json(exportManifest(rows, jsonl), { headers: { 'cache-control': 'no-store' } });
	}
	return new Response(jsonl, {
		headers: {
			'Content-Type': 'application/x-ndjson; charset=utf-8',
			'Content-Disposition': 'attachment; filename="community-vocabulary-decisions.jsonl"',
			'X-Akshar-Verified-Count': String(rows.length),
			'Cache-Control': 'no-store'
		}
	});
};
