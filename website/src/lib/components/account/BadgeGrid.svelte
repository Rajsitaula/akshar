<script lang="ts">
	import { formatDate, formatNumber, say, type BadgeProgress } from '$lib/client/account';
	import { pickText } from '$lib/i18n';
	import { usePreferences } from '$lib/preferences.svelte';

	interface Props {
		badges: BadgeProgress[];
		/** False while older contributions are not loaded, so a count is only a minimum. */
		complete: boolean;
	}

	let { badges, complete }: Props = $props();
	const prefs = usePreferences();
	const t = (en: string, ne: string) => pickText(prefs.locale, en, ne);
	const glyphs: Record<string, string> = {
		first_letter: 'अ',
		word_friend: 'श',
		language_helper: 'भा',
		voice_friend: 'स्व',
		sentence_adept: 'वा',
		akshar_guardian: 'सं'
	};

	function progress(badge: BadgeProgress): string {
		const count = formatNumber(badge.count, prefs.locale);
		const target = formatNumber(badge.target, prefs.locale);
		return complete
			? t(`${count} of ${target} accepted`, `${target} मध्ये ${count} स्वीकृत`)
			: t(`At least ${count} of ${target} accepted`, `${target} मध्ये कम्तीमा ${count} स्वीकृत`);
	}
</script>

<ul>
	{#each badges as badge (badge.key)}
		<li class:earned={badge.awardedAt !== null}>
			<span class="key" lang="ne" aria-hidden="true">{glyphs[badge.key]}</span>
			<div>
				<h3 lang="ne">{badge.name[1]}</h3>
				{#if prefs.locale === 'en'}<p class="en">{badge.name[0]}</p>{/if}
				<p>{say(prefs.locale, badge.hint)}</p>
				{#if badge.awardedAt}
					<p class="state">
						{t('Earned', 'प्राप्त')}
						{formatDate(badge.awardedAt, prefs.locale)}
					</p>
				{:else}
					<progress max={badge.target} value={badge.count} aria-label={progress(badge)}></progress>
					<p class="state">{progress(badge)}</p>
				{/if}
			</div>
		</li>
	{/each}
</ul>

<style>
	ul {
		list-style: none;
		margin: 0;
		padding: 0;
		display: grid;
		grid-template-columns: repeat(auto-fill, minmax(min(17rem, 100%), 1fr));
		gap: 0.85rem;
	}

	li {
		display: grid;
		grid-template-columns: 3.25rem minmax(0, 1fr);
		gap: 0.9rem;
		padding: 1rem 1.1rem;
		border-radius: var(--radius-2xl);
		background: var(--surface-container-low);
		border: 1px solid transparent;
	}

	.key {
		display: grid;
		place-items: center;
		width: 3.25rem;
		height: 3.25rem;
		border: 1px solid transparent;
		border-radius: var(--radius-lg);
		background: var(--surface-container);
		color: var(--ink-muted);
		font-family: var(--font-display);
		font-size: 1.35rem;
		line-height: 1.5;
	}

	.earned .key {
		background: var(--accent-gold);
		color: var(--ink-on-gold);
		font-weight: 700;
	}

	h3 {
		margin: 0;
		font-weight: 700;
	}

	p {
		margin: 0;
		font-size: 0.9rem;
	}

	.en {
		color: var(--ink-primary);
	}

	.state {
		color: var(--ink-muted);
	}

	.earned .state {
		color: var(--accent-gold-text);
		font-weight: 600;
	}

	progress {
		display: block;
		width: 100%;
		height: 0.45rem;
		margin: 0.45rem 0 0.25rem;
		appearance: none;
		border: 0;
		border-radius: var(--radius-pill);
		background: var(--surface-container-highest);
		overflow: hidden;
	}

	progress::-webkit-progress-bar {
		background: var(--surface-container-highest);
	}

	progress::-webkit-progress-value {
		background: var(--accent-gold);
		border-radius: var(--radius-pill);
	}

	progress::-moz-progress-bar {
		background: var(--accent-gold);
		border-radius: var(--radius-pill);
	}

	@media (prefers-contrast: more) {
		li,
		.key {
			border-color: var(--border-control);
		}
	}
</style>
