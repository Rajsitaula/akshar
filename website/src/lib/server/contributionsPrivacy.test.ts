import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';
import type { Cookies } from '@sveltejs/kit';
import { createAdminSessionValue, verifyAdminRequest } from './auth';
import { getContributionService } from './contributions';
import { GET, POST } from '../../routes/api/contributions/+server';
import { POST as VOTE } from '../../routes/api/contributions/[id]/vote/+server';
import { POST as REPORT } from '../../routes/api/contributions/[id]/report/+server';
import { load as verifyLoad } from '../../routes/lab/verify/+page.server';
import { load as wordsLoad } from '../../routes/lab/words/+page.server';

/** Regression tests for finding F1: unauthenticated reads of quarantined and moderator-only data. */

const ADMIN_TOKEN = 'test-admin-token-0123456789';
const NOTE = 'private-maintainer-note';

type Status = 'pending' | 'verified' | 'disputed' | 'rejected';
type Item = { id: string; status: Status; moderatorNote?: unknown; contentHash?: unknown };

const ids = {} as Record<Status, string>;

function cookies(values: Record<string, string> = {}): Cookies {
	return { get: (name: string) => values[name] } as unknown as Cookies;
}

/** What hooks.server.ts puts into locals for this request. */
function locals(headers: Record<string, string> = {}, jar: Record<string, string> = {}) {
	const request = new Request('http://localhost/', { headers });
	return { isAdmin: verifyAdminRequest(request, cookies(jar)) };
}

async function list(query: string, auth = locals()) {
	const url = new URL(`http://localhost/api/contributions?${query}`);
	const res = await GET({ url, locals: auth } as unknown as Parameters<typeof GET>[0]);
	const text = await res.text();
	return { text, body: JSON.parse(text) as { items: Item[]; restricted?: boolean } };
}

function postEvent(id: string, body: unknown, agent: string) {
	return {
		params: { id },
		request: new Request('http://localhost/', {
			method: 'POST',
			headers: { 'Content-Type': 'application/json', 'User-Agent': agent },
			body: JSON.stringify(body)
		}),
		getClientAddress: () => agent
	};
}

beforeAll(async () => {
	vi.stubEnv('ADMIN_API_TOKEN', ADMIN_TOKEN);
	vi.stubEnv('DATABASE_URL', '');
	const service = getContributionService();
	const words: Record<Status, [string, string]> = {
		pending: ['zzpending', 'पर्खाइ'],
		verified: ['zzverified', 'प्रमाणित'],
		disputed: ['zzdisputed', 'विवादित'],
		rejected: ['zzrejected', 'अस्वीकृत']
	};
	for (const [status, [roman, deva]] of Object.entries(words) as [Status, [string, string]][]) {
		const made = await service.submitContribution({
			kind: 'transliteration',
			romanizedInput: roman,
			devanagariText: deva,
			cc0Consent: true
		});
		if (!made.ok) throw new Error(made.errors.join(' '));
		ids[status] = made.data.id;
		const action = { pending: null, verified: 'verify', disputed: 'dispute', rejected: 'reject' }[
			status
		] as 'verify' | 'dispute' | 'reject' | null;
		if (action) {
			const done = await service.adminModerate(made.data.id, {
				actor: 'test',
				action,
				reason: NOTE
			});
			if (!done.ok) throw new Error(done.errors.join(' '));
		}
	}
});

beforeEach(() => {
	vi.stubEnv('ADMIN_API_TOKEN', ADMIN_TOKEN);
});

afterEach(() => {
	vi.unstubAllEnvs();
});

describe('F1: GET /api/contributions without administrator authentication', () => {
	it.each(['disputed', 'rejected'])('returns nothing for status=%s', async (status) => {
		const { body, text } = await list(`status=${status}&q=zz`);
		expect(body.items).toEqual([]);
		expect(body.restricted).toBe(true);
		expect(text).not.toContain(NOTE);
	});

	it('limits status=all to pending and verified, without moderator-only fields', async () => {
		const { body, text } = await list('status=all&q=zz&limit=200');
		expect(body.items.map((i) => i.id).sort()).toEqual([ids.pending, ids.verified].sort());
		for (const item of body.items) {
			expect(item).not.toHaveProperty('moderatorNote');
			expect(item).not.toHaveProperty('contentHash');
		}
		expect(text).not.toContain(NOTE);
		expect(text).not.toContain('moderatorNote');
		expect(text).not.toContain('contentHash');
	});

	it('does not accept a wrong bearer token', async () => {
		const { body } = await list('status=disputed&q=zz', locals({ authorization: 'Bearer nope' }));
		expect(body.items).toEqual([]);
	});

	it('strips moderator-only fields from a new submission response', async () => {
		const res = await POST({
			request: new Request('http://localhost/api/contributions', {
				method: 'POST',
				headers: { 'Content-Type': 'application/json' },
				body: JSON.stringify({
					kind: 'transliteration',
					romanizedInput: 'zznayaa',
					devanagariText: 'नयाँ',
					cc0Consent: true
				})
			}),
			getClientAddress: () => '192.0.2.10'
		} as unknown as Parameters<typeof POST>[0]);
		expect(res.status).toBe(201);
		const text = await res.text();
		expect(text).not.toContain('contentHash');
		expect(text).not.toContain('moderatorNote');
	});

	it('does not hand quarantined text back through a vote or a report', async () => {
		const voted = await VOTE(
			postEvent(ids.disputed, { voteType: 'unsure' }, '192.0.2.11') as unknown as Parameters<
				typeof VOTE
			>[0]
		);
		const reported = await REPORT(
			postEvent(ids.rejected, { reason: 'other' }, '192.0.2.12') as unknown as Parameters<
				typeof REPORT
			>[0]
		);
		for (const res of [voted, reported]) {
			expect(res.status).toBe(200);
			const { contribution } = (await res.json()) as { contribution: Record<string, unknown> };
			expect(Object.keys(contribution).sort()).toEqual(['id', 'kind', 'status']);
		}
	});

	it('applies the same rule to the server-rendered Lab pages', async () => {
		const visitor = {
			request: new Request('http://localhost/lab/words'),
			getClientAddress: () => '203.0.113.7'
		};
		const verify = (await verifyLoad({
			...visitor,
			url: new URL('http://localhost/lab/verify?status=disputed'),
			locals: locals()
		} as unknown as Parameters<typeof verifyLoad>[0])) as { items: Item[] };
		expect(verify.items).toEqual([]);

		const all = await verifyLoad({
			...visitor,
			url: new URL('http://localhost/lab/verify?status=all'),
			locals: locals()
		} as unknown as Parameters<typeof verifyLoad>[0]);
		const words = await wordsLoad(visitor as unknown as Parameters<typeof wordsLoad>[0]);
		for (const data of [all, words]) {
			const text = JSON.stringify(data);
			expect(text).not.toContain(NOTE);
			expect(text).not.toContain('contentHash');
			expect(text).not.toContain(ids.disputed);
			expect(text).not.toContain(ids.rejected);
		}
	});
});

describe('F1: authenticated administrators keep full access', () => {
	it.each(['disputed', 'rejected'] as const)('lists %s with the note (bearer token)', async (s) => {
		const { body } = await list(
			`status=${s}&q=zz`,
			locals({ authorization: `Bearer ${ADMIN_TOKEN}` })
		);
		expect(body.items.map((i) => i.id)).toEqual([ids[s]]);
		expect(body.items[0].moderatorNote).toBe(NOTE);
		expect(body.items[0].contentHash).toEqual(expect.any(String));
		expect(body.restricted).toBeUndefined();
	});

	it('lists every status with a session cookie', async () => {
		const session = createAdminSessionValue();
		expect(session).toBeTruthy();
		const { body } = await list(
			'status=all&q=zz&limit=200',
			locals({}, { akshar_admin_session: session as string })
		);
		const seen = body.items.map((i) => i.id);
		for (const id of Object.values(ids)) expect(seen).toContain(id);
	});
});
