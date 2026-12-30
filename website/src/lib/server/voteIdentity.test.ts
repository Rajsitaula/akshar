import { afterEach, describe, expect, it, vi } from 'vitest';
import { deriveClientFingerprint } from './auth';
import { clientNetwork } from './clientNetwork';
import { getContributionService } from './contributions';
import { SlidingWindowRateLimiter } from './rateLimit';
import { voterFingerprint } from './vocabHttp';
import { POST as VOTE } from '../../routes/api/contributions/[id]/vote/+server';

afterEach(() => vi.unstubAllEnvs());

describe('who counts as one voter', () => {
	it('keeps IPv4 whole and cuts IPv6 to its /64', () => {
		expect(clientNetwork('203.0.113.7')).toBe('203.0.113.7');
		expect(clientNetwork('::ffff:203.0.113.7')).toBe('203.0.113.7');
		expect(clientNetwork('2001:db8:1:2:3:4:5:6')).toBe('2001:db8:1:2::/64');
		expect(clientNetwork('2001:0DB8:1:2::9')).toBe('2001:db8:1:2::/64');
		expect(clientNetwork('2001:db8::1')).toBe('2001:db8:0:0::/64');
		expect(clientNetwork('::1')).toBe('0:0:0:0::/64');
	});

	it('separates networks and joins addresses of one network', () => {
		expect(deriveClientFingerprint('203.0.113.7')).not.toBe(deriveClientFingerprint('203.0.113.8'));
		expect(deriveClientFingerprint('2001:db8:1:2::1')).toBe(deriveClientFingerprint('2001:db8:1:2::2'));
		expect(deriveClientFingerprint('2001:db8:1:2::1')).not.toBe(deriveClientFingerprint('2001:db8:1:3::1'));
		expect(voterFingerprint({ getClientAddress: () => '203.0.113.7' })).toBe(
			deriveClientFingerprint('203.0.113.7')
		);
	});

	it('limits a whole IPv6 network together', () => {
		const limiter = new SlidingWindowRateLimiter();
		const rule = { maxRequests: 1, windowMs: 1000 };
		expect(limiter.check('2001:db8:1:2::1', 'vote', rule).allowed).toBe(true);
		expect(limiter.check('2001:db8:1:2::2', 'vote', rule).allowed).toBe(false);
	});

	it('refuses a second vote sent with another User-Agent', async () => {
		vi.stubEnv('DATABASE_URL', '');
		const post = (url: string, body: unknown, agent: string) =>
			new Request(`http://localhost${url}`, {
				method: 'POST',
				headers: { 'content-type': 'application/json', 'user-agent': agent },
				body: JSON.stringify(body)
			});
		const made = await getContributionService().submitContribution({
			kind: 'transliteration',
			romanizedInput: 'zzvoter',
			devanagariText: 'मतदाता',
			cc0Consent: true
		});
		if (!made.ok) throw new Error(made.errors.join(' '));
		const id = made.data.id;
		const vote = (agent: string) =>
			VOTE({
				params: { id: id },
				request: post(`/api/contributions/${id}/vote`, { voteType: 'verify' }, agent),
				getClientAddress: () => '198.51.100.2'
			} as unknown as Parameters<typeof VOTE>[0]);
		expect((await vote('agent-1')).status).toBe(200);
		expect((await vote('agent-2')).status).toBe(409);
		expect((await vote('agent-3')).status).toBe(409);
	});
});
