import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { getContributionService } from './contributions';
import { POST as REPORT } from '../../routes/api/contributions/[id]/report/+server';
import { POST as VOTE } from '../../routes/api/contributions/[id]/vote/+server';

let word = 0;
/** A fresh verified entry, so that each test starts with no reports. */
async function verifiedEntry(): Promise<string> {
	const service = getContributionService();
	const made = await service.submitContribution({
		kind: 'transliteration',
		romanizedInput: `zzguard${'abcdefghij'[word++]}`,
		devanagariText: 'पहरेदार',
		cc0Consent: true
	});
	if (!made.ok) throw new Error(made.errors.join(' '));
	const done = await service.adminModerate(made.data.id, { actor: 'test', action: 'verify' });
	if (!done.ok) throw new Error(done.errors.join(' '));
	return made.data.id;
}

const event = (id: string, body: unknown, ip: string, agent = 'agent') => ({
	params: { id },
	request: new Request('http://localhost/', {
		method: 'POST',
		headers: { 'content-type': 'application/json', 'user-agent': agent },
		body: JSON.stringify(body)
	}),
	getClientAddress: () => ip
});
const report = (...args: Parameters<typeof event>) =>
	REPORT(event(...args) as unknown as Parameters<typeof REPORT>[0]);
const vote = (...args: Parameters<typeof event>) =>
	VOTE(event(...args) as unknown as Parameters<typeof VOTE>[0]);

const state = async (id: string) => {
	const entry = await getContributionService().getContribution(id);
	return { status: entry?.status, reports: entry?.reportCount };
};

beforeEach(() => void vi.stubEnv('DATABASE_URL', ''));
afterEach(() => vi.unstubAllEnvs());

describe('reports of a Language Lab entry', () => {
	it('counts one report per network, whatever the browser says it is', async () => {
		const id = await verifiedEntry();
		expect((await report(id, { reason: 'spam' }, '2001:db8:7:1::1', 'one')).status).toBe(200);
		const again = await report(id, { reason: 'other' }, '2001:db8:7:1::2', 'two');
		expect(again.status).toBe(409);
		expect((await again.json()).code).toBe('already_reported');
		expect(await state(id)).toEqual({ status: 'verified', reports: 1 });
	});

	it('still takes an entry down after reports from two networks', async () => {
		const id = await verifiedEntry();
		await report(id, { reason: 'spam' }, '203.0.113.21');
		await report(id, { reason: 'spam' }, '203.0.113.22');
		expect(await state(id)).toEqual({ status: 'disputed', reports: 2 });
	});

	it('refuses personal data and spam in the details, and stores nothing', async () => {
		const id = await verifiedEntry();
		const pii = await report(id, { reason: 'other', details: 'call 9841234567' }, '203.0.113.23');
		expect(pii.status).toBe(422);
		expect((await pii.json()).code).toBe('pii_detected');
		const spam = await report(
			id,
			{ reason: 'other', details: 'see https://example.com and https://example.org' },
			'203.0.113.23'
		);
		expect(spam.status).toBe(400);
		expect((await spam.json()).code).toBe('spam_detected');
		expect(await state(id)).toEqual({ status: 'verified', reports: 0 });
	});
});

describe('public answers to a vote or a report', () => {
	it('never contain the fingerprint', async () => {
		const id = await verifiedEntry();
		for (const res of [
			await report(id, { reason: 'other', details: 'wrong word' }, '203.0.113.24'),
			await vote(id, { voteType: 'verify' }, '203.0.113.24')
		]) {
			expect(res.status).toBe(200);
			expect(await res.text()).not.toMatch(/fingerprint/i);
		}
	});

	it.each([null, [], 'text', 7])('answer 400 to the body %j', async (body) => {
		for (const send of [report, vote]) {
			expect((await send('any', body, '203.0.113.25')).status).toBe(400);
		}
	});

	it('ignore text fields that are not text', async () => {
		const id = await verifiedEntry();
		expect((await report(id, { reason: 'other', details: { a: 1 } }, '203.0.113.26')).status).toBe(200);
		expect((await vote(id, { voteType: 'verify', comment: 5 }, '203.0.113.26')).status).toBe(200);
	});
});
