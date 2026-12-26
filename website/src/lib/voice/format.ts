import type { Locale } from '$lib/i18n';

export function formatNumber(value: number, locale: Locale, options?: Intl.NumberFormatOptions): string {
	return new Intl.NumberFormat(locale === 'ne' ? 'ne-NP' : 'en-US', options).format(value);
}

/** 0:07, in the digits of the page's language. */
export function formatClock(seconds: number, locale: Locale): string {
	const whole = Math.max(0, Math.floor(seconds));
	return `${formatNumber(Math.floor(whole / 60), locale)}:${formatNumber(whole % 60, locale, { minimumIntegerDigits: 2 })}`;
}
