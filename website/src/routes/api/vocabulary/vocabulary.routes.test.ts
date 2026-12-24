import { describe, expect, it } from 'vitest';
import { GET as adminExport } from '../admin/vocabulary/export/+server';
import { POST as adminImport } from '../admin/vocabulary/import/+server';
import { POST as adminModerate } from '../admin/vocabulary/moderate/+server';
import { GET as adminQueue } from '../admin/vocabulary/+server';
import { GET as list, POST as suggest } from './+server';
import { POST as vote } from './[id]/vote/+server';

const event = (url: string, init?: RequestInit, extra: Record<string, unknown> = {}) =>
	({
		url: new URL(url, 'http://lab.test'),
		request: new Request(new URL(url, 'http://lab.test'), init),
		getClientAddress: () => '192.0.2.1',
		locals: { isAdmin: false },
		params: {},
		...extra
		// A handler reads only these fields of the SvelteKit event.
	}) as never;

const post = (body: unknown) => ({ method: 'POST', body: JSON.stringify(body) });

describe('word review routes', () => {
	it('takes a suggestion and an answer, and shows neither identity nor tallies', async () => {
		const created = await suggest(
			event('/api/vocabulary', post({ task: 'romanization', roman: 'ghar', word: 'घर', cc0Consent: true }))
		);
		expect(created.status).toBe(201);
		const { item } = await created.json();

		const answered = await vote(
			event(`/api/vocabulary/${item.id}/vote`, post({ choice: 'dont_know', cc0Consent: true }), {
				params: { id: item.id }
			})
		);
		expect(await answered.json()).toMatchObject({ ok: true, item: { status: 'pending' } });
		const shown = await (await list(event('/api/vocabulary?offensive=1'))).json();
		expect(shown.items).toEqual([]);
		expect(JSON.stringify(shown)).not.toContain('voter');
	});

	it('answers a body that is not a JSON object with 400', async () => {
		const response = await suggest(event('/api/vocabulary', post('text')));
		expect(response.status).toBe(400);
	});

	it('keeps every maintainer route behind sign-in', async () => {
		for (const [handler, url] of [
			[adminQueue, '/api/admin/vocabulary'],
			[adminExport, '/api/admin/vocabulary/export'],
			[adminImport, '/api/admin/vocabulary/import'],
			[adminModerate, '/api/admin/vocabulary/moderate']
		] as const) {
			const response = await handler(event(url, post({})));
			expect(response.status, url).toBe(401);
		}
	});
});
