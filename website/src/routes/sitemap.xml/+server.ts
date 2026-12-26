import type { RequestHandler } from './$types';
import { getServerConfig } from '$lib/server/config';

const PUBLIC_ROUTES = [
	'/',
	'/keyboard',
	'/transliteration',
	'/playground',
	'/voice',
	'/community',
	'/support',
	'/vision',
	'/download',
	'/releases',
	'/changelog',
	'/features',
	'/datasets',
	'/corpus',
	'/benchmarks',
	'/benchmark',
	'/lab',
	'/lab/transliteration',
	'/lab/dictionary',
	'/lab/sentences',
	'/lab/verify',
	'/lab/words',
	'/lab/words/suggest',
	'/roadmap',
	'/docs',
	'/developers',
	'/contributors',
	'/privacy',
	'/terms',
	'/security',
	'/licenses',
	'/about'
] as const;

export const GET: RequestHandler = ({ url }) => {
	const cfg = getServerConfig();
	const origin = (cfg.appUrl || url.origin).replace(/\/+$/, '');
	const entries = PUBLIC_ROUTES.map(
		(route) => `  <url><loc>${origin}${route}</loc></url>`
	).join('\n');

	const xml = `<?xml version="1.0" encoding="UTF-8"?>\n<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">\n${entries}\n</urlset>\n`;

	return new Response(xml, {
		headers: {
			'Content-Type': 'application/xml; charset=utf-8',
			'Cache-Control': 'public, max-age=3600'
		}
	});
};
