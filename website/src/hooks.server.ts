import type { Handle } from '@sveltejs/kit/hooks';
import { verifyAdminRequest } from '$lib/server/auth';
import { bodyLimitFailure } from '$lib/server/bodyLimit';

/** Routes that may ask for the microphone (Voice Lab and Playground). Everywhere else it stays blocked. */
function allowsMicrophone(pathname: string): boolean {
	return (
		pathname === '/voice' ||
		pathname.startsWith('/voice/') ||
		pathname === '/playground' ||
		pathname.startsWith('/playground/')
	);
}

export const handle: Handle = async ({ event, resolve }) => {
	event.locals.isAdmin = verifyAdminRequest(event.request, event.cookies);

	// Pre-paint locale and theme from first-party cookies so dark-mode visitors never see a
	// light flash before hydration (doc 05 §1.1 guardrail 8).
	const lang = event.cookies.get('akshar_lang') === 'ne' ? 'ne' : 'en';
	const theme = event.cookies.get('akshar_theme') === 'dark' ? 'dark' : 'light';

	// Refused on the declared length, before any route reads or forwards the body.
	const response =
		bodyLimitFailure(event.request, event.url.pathname) ??
		(await resolve(event, {
			transformPageChunk: ({ html }) =>
				html.replace('%akshar.lang%', lang).replace('%akshar.theme%', theme)
		}));

	response.headers.set('X-Content-Type-Options', 'nosniff');
	response.headers.set('Referrer-Policy', 'strict-origin-when-cross-origin');
	response.headers.set('X-Frame-Options', 'DENY');
	response.headers.set(
		'Permissions-Policy',
		allowsMicrophone(event.url.pathname)
			? 'camera=(), microphone=(self), geolocation=()'
			: 'camera=(), microphone=(), geolocation=()'
	);
	return response;
};
