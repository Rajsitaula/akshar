<!--
  Copyright (C) 2026 The Akshar Contributors
  Licensed under the Apache License, Version 2.0
-->
<script lang="ts">
	import { onMount, untrack } from 'svelte';
	import type { PageData } from './$types';
	import CheckCard from '$lib/components/lab/CheckCard.svelte';
	import HumanCheck from '$lib/components/lab/HumanCheck.svelte';
	import LabPage from '$lib/components/lab/LabPage.svelte';
	import { checkKey, type CheckItem } from '$lib/checkQuestion';
	import { pickText } from '$lib/i18n';
	import { usePreferences } from '$lib/preferences.svelte';
	import type { PublicVocabItem } from '$lib/server/vocabTypes';

	interface Props {
		data: PageData;
	}

	let { data }: Props = $props();
	const prefs = usePreferences();
	const t = (en: string, ne: string) => pickText(prefs.locale, en, ne);

	// The server leaves out words this visitor has answered. Entries do not have that, so the
	// browser remembers them.
	const SEEN_KEY = 'akshar:lab:checked';
	let seen = $state<string[]>([]);
	let words = $state<PublicVocabItem[]>(untrack(() => data.words));
	let count = $state(0);
	let human = $state<HumanCheck | null>(null);

	const queue = $derived(
		[
			...words.map((item): CheckItem => ({ source: 'word', item })),
			...data.entries.map((item): CheckItem => ({ source: 'entry', item }))
		].filter((entry) => !seen.includes(checkKey(entry)))
	);
	const current = $derived(queue[0]);

	onMount(() => {
		try {
			const saved: unknown = JSON.parse(localStorage.getItem(SEEN_KEY) ?? '[]');
			if (Array.isArray(saved)) seen = saved.filter((key) => typeof key === 'string');
		} catch {
			// Blocked or damaged storage: start fresh.
		}
	});

	async function moreWords() {
		try {
			const res = await fetch('/api/vocabulary?view=open&limit=10');
			const payload = (await res.json()) as { ok: boolean; items?: PublicVocabItem[] };
			if (payload.ok && payload.items) words = payload.items;
		} catch {
			// The page then says that everything is checked, and a reload tries again.
		}
	}

	function next(entry: CheckItem, kind: 'answer' | 'report' | 'skip') {
		if (kind === 'answer') count += 1;
		seen = [...seen, checkKey(entry)].slice(-500);
		if (kind !== 'skip') {
			try {
				localStorage.setItem(SEEN_KEY, JSON.stringify(seen));
			} catch {
				// Only this visit remembers it then.
			}
		}
		if (queue.length === 0) void moreWords();
	}
</script>

<svelte:head>
	<title>{t('Check Words: Akshar Lab', 'शब्द जाँच्नुहोस्: अक्षर ल्याब')}</title>
</svelte:head>

<LabPage active="check" title={t('Check words', 'शब्द जाँच्नुहोस्')}>
	{#if current}
		{#key checkKey(current)}
			<CheckCard entry={current} getToken={() => human?.take() ?? Promise.resolve('')} ondone={(kind) => next(current, kind)} />
		{/key}
		<p class="thanks" role="status">
			{#if count > 0}{t(`Thank you! ${count} checked.`, `धन्यवाद! ${count.toLocaleString('ne-NP')} वटा जाँचियो।`)}{/if}
		</p>
		<HumanCheck bind:this={human} siteKey={data.siteConfig.turnstileSiteKey} />
	{:else}
		<div class="done">
			<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M5 12.5l4.5 4.5L19 7.5" /></svg>
			<h2>{t('All checked!', 'सबै जाँचिसकियो!')}</h2>
			<p>{t('Want to do something else?', 'अरू केही गर्ने?')}</p>
			<a class="btn btn-primary" href="/playground">{t('Play with words', 'शब्दसँग खेल्नुहोस्')}</a>
			<a class="btn btn-secondary" href="/lab/dictionary">{t('Add a word', 'शब्द थप्नुहोस्')}</a>
		</div>
	{/if}
	<p class="form-hint"><a href="/lab/verify">{t('See all words', 'सबै शब्द हेर्नुहोस्')}</a></p>
</LabPage>

<style>
	.thanks {
		min-height: 1.5rem;
		margin: 0;
		color: var(--status-success);
		font-weight: 600;
	}

	.done {
		display: flex;
		flex-direction: column;
		align-items: center;
		gap: 0.75rem;
		padding: 2rem 1.25rem;
		border-radius: var(--radius-xl);
		background: var(--surface-container);
		text-align: center;
	}

	.done h2,
	.done p {
		margin: 0;
	}

	.done .btn {
		width: 100%;
		max-width: 18rem;
		min-height: 3rem;
	}

	svg {
		width: 3rem;
		height: 3rem;
		fill: none;
		stroke: var(--status-success);
		stroke-width: 2.25;
		stroke-linecap: round;
		stroke-linejoin: round;
	}
</style>
