import type { LayoutServerLoad } from './$types';
import type { Locale, ThemeMode } from '$lib/i18n';
import { getPublicSiteConfig } from '$lib/server/config';

export const load: LayoutServerLoad = async ({ cookies }) => {
	const rawLang = cookies.get('akshar_lang');
	const rawTheme = cookies.get('akshar_theme');

	const initialLocale: Locale = rawLang === 'ne' ? 'ne' : 'en';
	const initialTheme: ThemeMode = rawTheme === 'dark' ? 'dark' : 'light';

	return {
		initialLocale,
		initialTheme,
		themeIsExplicit: rawTheme === 'dark' || rawTheme === 'light',
		siteConfig: getPublicSiteConfig()
	};
};
