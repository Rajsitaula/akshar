<script lang="ts">
	import { onMount } from 'svelte';
	import { getModerationQueue, type SubmissionStatus } from '$lib/client/api';
	import {
		formatDate,
		formatNumber,
		MODE_LABELS,
		MODES,
		say,
		STATUS_LABELS,
		STATUSES,
		type Mode,
		type QueueItem
	} from '$lib/client/account';
	import { PagedList } from '$lib/client/pagedList.svelte';
	import { payloadLines } from '$lib/client/payload';
	import { pickText } from '$lib/i18n';
	import { usePreferences } from '$lib/preferences.svelte';
	import ListFooter from '$lib/components/account/ListFooter.svelte';
	import StatusChip from '$lib/components/account/StatusChip.svelte';
	import SubmissionReview from './SubmissionReview.svelte';

	const prefs = usePreferences();
	const uid = $props.id();
	const t = (en: string, ne: string) => pickText(prefs.locale, en, ne);

	let mode = $state<Mode | ''>('');
	let status = $state<SubmissionStatus | ''>('');
	let selected = $state<string | null>(null);
	const list = new PagedList<QueueItem>((cursor) => getModerationQueue({ mode, status, cursor }));

	onMount(() => void list.reload());

	function filter() {
		selected = null;
		void list.reload();
	}

	const preview = (item: QueueItem) => {
		const [first] = payloadLines(item.mode, item.payload, prefs.locale);
		return first ?? { value: t('Text erased', 'पाठ मेटाइएको'), lang: null };
	};
</script>

<div class="stack-md">
	<div class="filters">
		<div class="form-field">
			<label for="{uid}-mode">{t('Task type', 'कार्यको प्रकार')}</label>
			<select id="{uid}-mode" bind:value={mode} onchange={filter}>
				<option value="">{t('All types', 'सबै प्रकार')}</option>
				{#each MODES as id (id)}<option value={id}>{say(prefs.locale, MODE_LABELS[id])}</option>{/each}
			</select>
		</div>
		<div class="form-field">
			<label for="{uid}-status">{t('Status', 'अवस्था')}</label>
			<select id="{uid}-status" bind:value={status} onchange={filter}>
				<option value="">{t('Needs a decision', 'निर्णय गर्न बाँकी')}</option>
				{#each STATUSES as id (id)}<option value={id}>{say(prefs.locale, STATUS_LABELS[id])}</option>{/each}
			</select>
		</div>
	</div>

	<div class="split">
		<section aria-label={t('Queue', 'लाम')}>
			{#if list.loaded && list.items.length === 0}
				<p>{t('Nothing matches these filters.', 'यी छनोटमा केही छैन।')}</p>
			{/if}
			<ul>
				{#each list.items as item (item.id)}
					{@const line = preview(item)}
					<li>
						<button type="button" aria-pressed={selected === item.id} onclick={() => (selected = item.id)}>
							<span class="text" lang={line.lang ?? undefined}>{line.value}</span>
							<span class="row">
								<span>{say(prefs.locale, MODE_LABELS[item.mode])}</span>
								<StatusChip status={item.status} />
								{#if item.pii}<span class="badge badge-crimson">{t('Personal data report', 'व्यक्तिगत विवरणको उजुरी')}</span>{/if}
							</span>
							<span class="row meta">
								<span>{t('Agree', 'सहमत')} {formatNumber(item.agree, prefs.locale)}</span>
								<span>{t('Disagree', 'असहमत')} {formatNumber(item.disagree, prefs.locale)}</span>
								<span>{t('Reports', 'उजुरी')} {formatNumber(item.reports, prefs.locale)}</span>
								<span>{formatDate(item.createdAt, prefs.locale)}</span>
							</span>
						</button>
					</li>
				{/each}
			</ul>
			<ListFooter {list} />
		</section>

		<section aria-label={t('Selected entry', 'छानिएको प्रविष्टि')}>
			{#if selected}
				{#key selected}
					<SubmissionReview
						id={selected}
						ondecided={(next) => list.replace(next.id, { status: next.status, revision: next.revision })}
					/>
				{/key}
			{:else}
				<p>{t('Choose an entry to see its full history.', 'पूरा इतिहास हेर्न एउटा प्रविष्टि छान्नुहोस्।')}</p>
			{/if}
		</section>
	</div>
</div>

<style>
	.filters {
		display: grid;
		grid-template-columns: repeat(auto-fit, minmax(min(14rem, 100%), 1fr));
		gap: 0.9rem;
		max-width: 38rem;
	}

	.split {
		display: grid;
		grid-template-columns: minmax(0, 1fr);
		gap: 1.75rem;
	}

	ul {
		list-style: none;
		margin: 0 0 1rem;
		padding: 0;
		border-bottom: 1px solid var(--border-subtle);
	}

	li button {
		display: grid;
		gap: 0.35rem;
		width: 100%;
		padding: 0.85rem 0.75rem;
		border: 0;
		border-top: 1px solid var(--border-subtle);
		background: transparent;
		color: var(--ink-primary);
		font-size: 0.92rem;
		text-align: left;
		cursor: pointer;
	}

	li button:hover {
		background: var(--surface-subtle);
	}

	li button[aria-pressed='true'] {
		background: var(--surface-subtle);
		box-shadow: inset 3px 0 0 var(--accent-primary);
	}

	li button:focus-visible {
		outline-offset: -2px;
	}

	.text {
		font-size: 1.05rem;
		font-weight: 600;
		line-height: 1.7;
		overflow-wrap: anywhere;
	}

	.row {
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		gap: 0.25rem 0.8rem;
	}

	.meta {
		color: var(--ink-muted);
		font-size: 0.85rem;
	}

	@media (min-width: 64rem) {
		.split {
			grid-template-columns: minmax(0, 5fr) minmax(0, 7fr);
			align-items: start;
		}
	}
</style>
