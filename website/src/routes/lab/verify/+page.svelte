<!--
  Copyright (C) 2026 The Akshar Contributors
  Licensed under the Apache License, Version 2.0
-->
<script lang="ts">
	import { untrack } from 'svelte';
	import type { PageData } from './$types';
	import CheckCard from '$lib/components/lab/CheckCard.svelte';
	import LabPage from '$lib/components/lab/LabPage.svelte';
	import { pickText } from '$lib/i18n';
	import { usePreferences } from '$lib/preferences.svelte';
	import type { ContributionKind, ContributionRecord, ContributionStatus } from '$lib/server/types';
	import type { PublicVocabItem } from '$lib/server/vocabTypes';
	import { choiceSpec, regionLabel } from '$lib/vocabTaxonomy';

	interface Props {
		data: PageData;
	}

	let { data }: Props = $props();
	const prefs = usePreferences();
	const t = (en: string, ne: string) => pickText(prefs.locale, en, ne);

	let status = $state<ContributionStatus | 'all'>(untrack(() => data.initialStatus));
	let kind = $state<ContributionKind | 'all'>(untrack(() => data.initialKind));
	let search = $state('');
	let items = $state<ContributionRecord[]>(untrack(() => data.items));
	let open = $state<string | null>(null);
	let busy = $state(false);
	let message = $state('');

	// Disputed and rejected entries are only served to maintainers.
	const statuses = $derived<[ContributionStatus, string][]>([
		['pending', t('Waiting', 'जाँच्न बाँकी')],
		['verified', t('Right', 'ठीक')],
		...(data.isAdmin
			? ([
					['disputed', t('Unclear', 'दोधार')],
					['rejected', t('Not used', 'प्रयोग नभएको')]
				] as [ContributionStatus, string][])
			: [])
	]);
	const words = $derived(
		status === 'verified' && kind === 'all'
			? data.words.filter((w) => !search.trim() || w.word.includes(search.trim()))
			: []
	);

	async function load() {
		busy = true;
		open = null;
		try {
			const params = new URLSearchParams({ status, kind });
			if (search.trim()) params.set('q', search.trim());
			const res = await fetch(`/api/contributions?${params}`);
			const payload = (await res.json()) as { ok: boolean; items?: ContributionRecord[] };
			if (payload.ok && payload.items) items = payload.items;
		} catch {
			message = t('No internet? Please try again.', 'इन्टरनेट छैन कि? फेरि प्रयास गर्नुहोस्।');
		} finally {
			busy = false;
		}
	}

	async function done() {
		message = t('Thank you!', 'धन्यवाद!');
		await load();
	}

	function decision(word: PublicVocabItem): string {
		if (!word.decision) return '';
		const spec = choiceSpec(word.task, word.decision.choice);
		const value = word.decision.value ?? '';
		return [spec ? t(spec.labelEn, spec.labelNe) : '', spec?.value === 'region' && value ? regionLabel(value, prefs.locale) : value]
			.filter(Boolean)
			.join(': ');
	}
</script>

<svelte:head>
	<title>{t('All Words: Akshar Lab', 'सबै शब्द: अक्षर ल्याब')}</title>
</svelte:head>

<LabPage active="check" title={t('All words', 'सबै शब्द')}>
	<form
		onsubmit={(event) => {
			event.preventDefault();
			void load();
		}}
	>
		<label for="all-status" class="sr-only">{t('Which words', 'कुन शब्द')}</label>
		<select id="all-status" bind:value={status} onchange={load}>
			{#each statuses as [id, label] (id)}<option value={id}>{label}</option>{/each}
			{#if status === 'all'}<option value="all">{t('Everything', 'सबै')}</option>{/if}
		</select>
		<label for="all-kind" class="sr-only">{t('Kind', 'प्रकार')}</label>
		<select id="all-kind" bind:value={kind} onchange={load}>
			<option value="all">{t('Words and sentences', 'शब्द र वाक्य')}</option>
			<option value="dictionary">{t('Words', 'शब्द')}</option>
			<option value="transliteration">{t('How people type', 'टाइप गर्ने तरिका')}</option>
			<option value="sentence">{t('Sentences', 'वाक्य')}</option>
		</select>
		<label for="all-search" class="sr-only">{t('Find a word', 'शब्द खोज्नुहोस्')}</label>
		<input id="all-search" type="search" placeholder={t('Find a word', 'शब्द खोज्नुहोस्')} bind:value={search} onchange={load} />
	</form>

	<p role="status" class="message">{message}</p>

	{#if items.length === 0 && words.length === 0}
		<p>{t('Nothing here right now.', 'अहिले यहाँ केही छैन।')}</p>
	{:else}
		<ul aria-busy={busy}>
			{#each items as item (item.id)}
				<li>
					<button
						type="button"
						class="row"
						aria-expanded={open === item.id}
						onclick={() => (open = open === item.id ? null : item.id)}
					>
						<span class="deva" lang="ne">{item.devanagariText}</span>
						{#if item.romanizedInput}<span class="roman" lang="ne-Latn">{item.romanizedInput}</span>{/if}
					</button>
					{#if open === item.id}
						<CheckCard entry={{ source: 'entry', item }} getToken={() => Promise.resolve('')} ondone={done} />
						{#if item.alternativeSpellings.length > 0 || item.contextNote}
							<p class="form-hint">{[item.alternativeSpellings.join(', '), item.contextNote].filter(Boolean).join(' · ')}</p>
						{/if}
					{/if}
				</li>
			{/each}
			{#each words as word (word.id)}
				<li class="row">
					<span class="deva" lang="ne">{word.word}</span>
					<span class="roman">{decision(word)}</span>
				</li>
			{/each}
		</ul>
	{/if}
</LabPage>

<style>
	form {
		display: grid;
		grid-template-columns: 1fr 1fr;
		gap: 0.6rem;
	}

	form input {
		grid-column: 1 / -1;
	}

	.message {
		margin: 0;
		color: var(--status-success);
		font-weight: 600;
	}

	.message:empty {
		display: none;
	}

	ul {
		margin: 0;
		padding: 0;
		list-style: none;
	}

	li + li {
		border-top: 1px solid var(--outline-hairline);
	}

	.row {
		display: flex;
		flex-wrap: wrap;
		align-items: baseline;
		justify-content: space-between;
		gap: 0.15rem 1rem;
		width: 100%;
		min-height: 3.25rem;
		padding: 0.7rem 0.25rem;
		border: 0;
		background: none;
		color: var(--ink-primary);
		font: inherit;
		text-align: left;
	}

	button.row {
		cursor: pointer;
	}

	.deva {
		font-size: 1.2rem;
		font-weight: 600;
	}

	.roman {
		color: var(--ink-muted);
	}
</style>
