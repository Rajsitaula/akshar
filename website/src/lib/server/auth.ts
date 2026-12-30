import crypto from 'node:crypto';
import type { Cookies } from '@sveltejs/kit';
import { clientNetwork } from './clientNetwork';
import { getServerConfig } from './config';

export const ADMIN_SESSION_COOKIE = 'akshar_admin_session';
const SESSION_TTL_SECONDS = 12 * 60 * 60; // 12 hours

function sha256Buffer(value: string): Buffer {
	return crypto.createHash('sha256').update(value, 'utf8').digest();
}

export function constantTimeEqual(a: string, b: string): boolean {
	if (!a || !b) return false;
	return crypto.timingSafeEqual(sha256Buffer(a), sha256Buffer(b));
}

export function isAdminConfigured(): boolean {
	return Boolean(getServerConfig().adminApiToken);
}

export function verifyAdminToken(candidateToken: string): boolean {
	const cfg = getServerConfig();
	if (!cfg.adminApiToken) return false;
	return constantTimeEqual(candidateToken.trim(), cfg.adminApiToken);
}

function signPayload(payloadB64: string, secret: string): string {
	return crypto.createHmac('sha256', secret).update(payloadB64, 'utf8').digest('base64url');
}

export function createAdminSessionValue(nowMs = Date.now()): string | null {
	const cfg = getServerConfig();
	if (!cfg.adminSessionSecret || !cfg.adminApiToken) return null;

	const exp = Math.floor(nowMs / 1000) + SESSION_TTL_SECONDS;
	const nonce = crypto.randomBytes(12).toString('base64url');
	const payloadB64 = Buffer.from(JSON.stringify({ role: 'admin', exp, nonce }), 'utf8').toString(
		'base64url'
	);
	const sig = signPayload(payloadB64, cfg.adminSessionSecret);
	return `${payloadB64}.${sig}`;
}

export function verifyAdminSessionValue(cookieValue: string | undefined, nowMs = Date.now()): boolean {
	if (!cookieValue) return false;
	const cfg = getServerConfig();
	if (!cfg.adminSessionSecret || !cfg.adminApiToken) return false;

	const parts = cookieValue.split('.');
	if (parts.length !== 2) return false;
	const [payloadB64, providedSig] = parts;
	const expectedSig = signPayload(payloadB64, cfg.adminSessionSecret);
	if (!constantTimeEqual(providedSig, expectedSig)) return false;

	try {
		const decoded = JSON.parse(Buffer.from(payloadB64, 'base64url').toString('utf8')) as {
			role?: string;
			exp?: number;
		};
		if (decoded.role !== 'admin') return false;
		if (typeof decoded.exp !== 'number') return false;
		return decoded.exp > Math.floor(nowMs / 1000);
	} catch {
		return false;
	}
}

export function verifyAdminRequest(request: Request, cookies: Cookies): boolean {
	const authHeader = request.headers.get('authorization') ?? '';
	if (authHeader.toLowerCase().startsWith('bearer ')) {
		const token = authHeader.slice(7).trim();
		if (verifyAdminToken(token)) return true;
	}

	const sessionCookie = cookies.get(ADMIN_SESSION_COOKIE);
	return verifyAdminSessionValue(sessionCookie);
}

export function setAdminSessionCookie(cookies: Cookies, sessionValue: string, isSecure: boolean): void {
	cookies.set(ADMIN_SESSION_COOKIE, sessionValue, {
		path: '/',
		httpOnly: true,
		sameSite: 'strict',
		secure: isSecure,
		maxAge: SESSION_TTL_SECONDS
	});
}

export function clearAdminSessionCookie(cookies: Cookies, isSecure: boolean): void {
	cookies.delete(ADMIN_SESSION_COOKIE, {
		path: '/',
		httpOnly: true,
		sameSite: 'strict',
		secure: isSecure
	});
}

/**
 * Identifies an anonymous voter or reporter for "one vote per entry". Only the network address
 * counts: anything the client sends itself, such as the User-Agent header, could be changed to
 * vote again.
 */
export function deriveClientFingerprint(ip: string): string {
	const cfg = getServerConfig();
	const salt = cfg.adminSessionSecret || 'akshar-lab-fingerprint-v1';
	return crypto
		.createHmac('sha256', salt)
		.update(clientNetwork(ip), 'utf8')
		.digest('hex')
		.slice(0, 24);
}
