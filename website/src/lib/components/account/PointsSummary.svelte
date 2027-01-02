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

<dl class="stat-strip points-strip">
	<div class="stat-cell">
		<dt>{t('Verified points', 'प्रमाणित अंक')}</dt>
		<dd class="stat-value tabular">{number(points?.balances.verified)}</dd>
		<dd class="note">{t('From contributions a moderator accepted.', 'मोडरेटरले स्वीकृत गरेका योगदानबाट।')}</dd>
	</div>
	<div class="stat-cell">
		<dt>{t('Pending points', 'पर्खाइमा रहेका अंक')}</dt>
		<dd class="stat-value pending tabular">{number(points?.balances.pending)}</dd>
		<dd class="note">{t('Waiting for review. They can still drop to zero.', 'समीक्षा हुन बाँकी। शून्य पनि हुन सक्छ।')}</dd>
	</div>
	<div class="stat-cell">
		<dt>{t('Current streak in days', 'हालको निरन्तरता (दिन)')}</dt>
		<dd class="stat-value tabular">{number(points?.streak.current)}</dd>
		<dd class="note">
			{t('Longest:', 'सबैभन्दा लामो:')}
			{number(points?.streak.longest)}{t('. Days change at midnight in Kathmandu.', '। दिन काठमाडौँको मध्यरातमा फेरिन्छ।')}
		</dd>
	</div>
</dl>

<style>
	.points-strip {
		margin: 0;
		grid-template-columns: repeat(auto-fit, minmax(min(14rem, 100%), 1fr));
	}

	dt {
		font-weight: 600;
		font-size: 0.94rem;
		color: var(--ink-primary);
	}

	dd {
		margin: 0;
	}

	.stat-value {
		font-family: var(--font-display);
		font-size: clamp(1.9rem, 3.5vw, 2.4rem);
		font-weight: 800;
		line-height: 1.25;
		color: var(--ink-primary);
	}

	.pending {
		color: var(--ink-muted);
		font-weight: 600;
	}

	.note {
		color: var(--ink-muted);
		font-size: 0.88rem;
		line-height: 1.5;
	}
</style>
