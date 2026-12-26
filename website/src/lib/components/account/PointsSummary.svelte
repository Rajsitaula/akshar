<script lang="ts">
	import type { Points } from '$lib/client/api';
	import { formatNumber } from '$lib/client/account';
	import { pickText } from '$lib/i18n';
	import { usePreferences } from '$lib/preferences.svelte';

	let { points }: { points: Points | null } = $props();
	const prefs = usePreferences();
	const t = (en: string, ne: string) => pickText(prefs.locale, en, ne);
	const number = (value: number | undefined) => (value === undefined ? '…' : formatNumber(value, prefs.locale));
</script>

<dl>
	<div>
		<dt>{t('Verified points', 'प्रमाणित अंक')}</dt>
		<dd class="stat-value">{number(points?.balances.verified)}</dd>
		<dd class="note">{t('From contributions a moderator accepted.', 'मोडरेटरले स्वीकृत गरेका योगदानबाट।')}</dd>
	</div>
	<div>
		<dt>{t('Pending points', 'पर्खाइमा रहेका अंक')}</dt>
		<dd class="stat-value pending">{number(points?.balances.pending)}</dd>
		<dd class="note">{t('Waiting for review. They can still drop to zero.', 'समीक्षा हुन बाँकी। शून्य पनि हुन सक्छ।')}</dd>
	</div>
	<div>
		<dt>{t('Current streak in days', 'हालको निरन्तरता (दिन)')}</dt>
		<dd class="stat-value">{number(points?.streak.current)}</dd>
		<dd class="note">
			{t('Longest:', 'सबैभन्दा लामो:')}
			{number(points?.streak.longest)}{t('. Days change at midnight in Kathmandu.', '। दिन काठमाडौँको मध्यरातमा फेरिन्छ।')}
		</dd>
	</div>
</dl>

<style>
	dl {
		margin: 0;
		display: grid;
		grid-template-columns: repeat(auto-fit, minmax(min(14rem, 100%), 1fr));
		border-block: 1px solid var(--border-subtle);
	}

	dl > div {
		padding: 1.1rem 1.25rem 1.1rem 0;
	}

	dt {
		font-weight: 600;
		font-size: 0.95rem;
	}

	dd {
		margin: 0;
	}

	.stat-value {
		font-size: 2.4rem;
		line-height: 1.4;
	}

	.pending {
		color: var(--ink-muted);
		font-weight: 500;
	}

	.note {
		color: var(--ink-muted);
		font-size: 0.88rem;
	}
</style>
