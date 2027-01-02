<!--
  One quiet "More" panel holding the optional note, entry history, moderation tools,
  admin-only tools, and older tool links, each with a short one-line purpose.
-->
<script lang="ts">
	import { formatNumber, say, type ModerationDetail } from '$lib/client/account';
	import { pickText } from '$lib/i18n';
	import { usePreferences } from '$lib/preferences.svelte';
	import EntryDetails from './EntryDetails.svelte';
	import {
		moreToolChoices,
		OLDER_TOOL_LINKS,
		type ModerateSectionId
	} from './moderateLogic';

	interface Props {
		id?: string;
		isAdmin: boolean;
		/** Active entry being checked, if any. */
		detail?: ModerationDetail | null;
		/** True when the active entry can take a decision right now. */
		showNote?: boolean;
		note?: string;
		onSelectSection: (section: Exclude<ModerateSectionId, 'check'>) => void;
	}

	let {
		id = 'moderate-more-panel',
		isAdmin,
		detail = null,
		showNote = false,
		note = $bindable(''),
		onSelectSection
	}: Props = $props();

	const prefs = usePreferences();
	const uid = $props.id();
	const t = (en: string, ne: string) => pickText(prefs.locale, en, ne);
	const choices = $derived(moreToolChoices(isAdmin));
	const countUnit = (n: number, enOne: string, enMany: string, ne: string) =>
		`${formatNumber(n, prefs.locale)} ${t(n === 1 ? enOne : enMany, ne)}`;
</script>

<div {id} class="more-panel" role="region" aria-label={t('More tools and options', 'थप उपकरण र विकल्प')}>
	{#if detail}
		<div class="more-section">
			{#if showNote}
				<div class="form-field note-field">
					<label for="{uid}-note">{t('Optional note for this entry', 'यो प्रविष्टिका लागि ऐच्छिक टिप्पणी')}</label>
					<input
						id="{uid}-note"
						type="text"
						maxlength="600"
						placeholder={t('Write a short note (not needed)...', 'छोटो टिप्पणी लेख्नुहोस् (अनिवार्य छैन)...')}
						bind:value={note}
					/>
					<span class="form-hint">
						{t(
							'Sent when you tap Good or Just not good.',
							'ठीक छ वा यत्तिकै ठीक छैन थिच्दा यो टिप्पणी जान्छ।'
						)}
					</span>
				</div>
			{/if}

			<details class="history-disclosure">
				<summary>
					<span>
						{t('Entry details and history', 'प्रविष्टिको विवरण र इतिहास')}
						<span class="summary-counts">
							({countUnit(detail.reviews.length, 'check', 'checks', 'जाँच')} ·
							{countUnit(detail.reports.length, 'report', 'reports', 'उजुरी')} ·
							{countUnit(detail.events.length, 'event', 'events', 'घटना')})
						</span>
					</span>
					<svg class="chevron" viewBox="0 0 24 24" width="18" height="18" aria-hidden="true">
						<path d="m6 9 6 6 6-6" />
					</svg>
				</summary>
				<div class="history-body">
					<EntryDetails {detail} />
				</div>
			</details>
		</div>
	{/if}

	<div class="more-section">
		<p class="section-label">{t('Tools', 'उपकरणहरू')}</p>
		<ul class="choice-list">
			{#each choices as choice (choice.id)}
				<li>
					<button
						type="button"
						class="choice-row"
						onclick={() => onSelectSection(choice.id)}
					>
						<span class="choice-copy">
							<span class="choice-title">{say(prefs.locale, choice.title)}</span>
							<span class="choice-purpose">{say(prefs.locale, choice.purpose)}</span>
						</span>
						<svg class="arrow" viewBox="0 0 24 24" width="18" height="18" aria-hidden="true">
							<path d="m9 6 6 6-6 6" />
						</svg>
					</button>
				</li>
			{/each}
		</ul>
	</div>

	<div class="more-section">
		<p class="section-label">{t('Older pages', 'पुराना पृष्ठहरू')}</p>
		<ul class="choice-list">
			{#each OLDER_TOOL_LINKS as link (link.href)}
				<li>
					<a class="choice-row" href={link.href}>
						<span class="choice-copy">
							<span class="choice-title">{say(prefs.locale, link.title)}</span>
							<span class="choice-purpose">{say(prefs.locale, link.purpose)}</span>
						</span>
						<svg class="arrow" viewBox="0 0 24 24" width="18" height="18" aria-hidden="true">
							<path d="m9 6 6 6-6 6" />
						</svg>
					</a>
				</li>
			{/each}
		</ul>
	</div>
</div>

<style>
	.more-panel {
		display: flex;
		flex-direction: column;
		gap: 1.1rem;
		padding: clamp(0.95rem, 2.5vw, 1.25rem);
		border-radius: var(--radius-xl);
		background: var(--surface-container-low);
		border: 1px solid var(--outline-hairline);
	}

	.more-section {
		display: flex;
		flex-direction: column;
		gap: 0.45rem;
	}

	.more-section + .more-section {
		padding-top: 0.9rem;
		border-top: 1px solid var(--outline-hairline);
	}

	.section-label {
		margin: 0;
		font-size: var(--type-meta);
		font-weight: 700;
		color: var(--ink-muted);
	}

	.note-field input {
		min-height: 48px;
		font-size: 0.96rem;
	}

	.history-disclosure summary {
		display: flex;
		align-items: center;
		justify-content: space-between;
		gap: 0.5rem;
		min-height: 48px;
		padding: 0.4rem 0;
		font-size: 0.92rem;
		font-weight: 600;
		color: var(--ink-primary);
		cursor: pointer;
		list-style: none;
	}

	.history-disclosure summary::-webkit-details-marker {
		display: none;
	}

	.summary-counts {
		font-weight: 500;
		color: var(--ink-muted);
		font-size: 0.84rem;
	}

	.chevron,
	.arrow {
		fill: none;
		stroke: currentColor;
		stroke-width: 2;
		stroke-linecap: round;
		stroke-linejoin: round;
		color: var(--ink-muted);
		flex-shrink: 0;
	}

	.chevron {
		transition: transform var(--motion-spatial-fast);
	}

	.history-disclosure[open] > summary .chevron {
		transform: rotate(180deg);
	}

	.history-body {
		padding-top: 0.5rem;
	}

	.choice-list {
		list-style: none;
		margin: 0;
		padding: 0;
		display: flex;
		flex-direction: column;
		gap: 0.25rem;
	}

	.choice-row {
		width: 100%;
		min-height: 54px;
		padding: 0.65rem 0.8rem;
		border: 0;
		border-radius: var(--radius-md);
		background: transparent;
		color: var(--ink-primary);
		text-align: left;
		text-decoration: none;
		display: flex;
		align-items: center;
		justify-content: space-between;
		gap: 0.75rem;
		cursor: pointer;
		touch-action: manipulation;
		transition: background-color var(--motion-effects-fast);
	}

	.choice-row:hover {
		text-decoration: none;
	}

	@media (hover: hover) and (pointer: fine) {
		.choice-row:hover {
			background: var(--surface-container-high);
		}
	}

	.choice-copy {
		display: flex;
		flex-direction: column;
		gap: 0.12rem;
		min-width: 0;
	}

	.choice-title {
		font-size: 0.96rem;
		font-weight: 600;
		color: var(--ink-primary);
		line-height: 1.3;
	}

	.choice-purpose {
		font-size: var(--type-meta);
		color: var(--ink-muted);
		line-height: 1.4;
	}

	@media (prefers-contrast: more) {
		.more-panel {
			border-color: var(--border-control);
		}
	}

	@media (prefers-reduced-motion: reduce) {
		.chevron,
		.choice-row {
			transition: none;
		}
	}
</style>
