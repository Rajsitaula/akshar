<!--
  Copyright (C) 2026 The Akshar Contributors
  Licensed under the Apache License, Version 2.0
-->
<script lang="ts">
	import { pickText } from '$lib/i18n';
	import { usePreferences } from '$lib/preferences.svelte';

	export type LabTab = 'check' | 'fix' | 'add';

	interface Props {
		active: LabTab;
	}

	let { active }: Props = $props();
	const prefs = usePreferences();

	const tabs = $derived([
		{ id: 'check', href: '/lab/words', label: pickText(prefs.locale, 'Check', 'जाँच्ने') },
		{ id: 'fix', href: '/lab/words/suggest', label: pickText(prefs.locale, 'Fix', 'सच्याउने') },
		{ id: 'add', href: '/lab/dictionary', label: pickText(prefs.locale, 'Add', 'थप्ने') }
	]);
</script>

<nav aria-label={pickText(prefs.locale, 'Ways to help', 'सघाउने तरिका')}>
	{#each tabs as tab (tab.id)}
		<a href={tab.href} aria-current={active === tab.id ? 'page' : undefined}>{tab.label}</a>
	{/each}
</nav>

<style>
	nav {
		display: grid;
		grid-template-columns: repeat(3, 1fr);
		gap: 0.25rem;
		padding: 0.25rem;
		border-radius: var(--radius-pill);
		background: var(--surface-container);
	}

	a {
		display: grid;
		place-items: center;
		min-height: 2.75rem;
		border-radius: var(--radius-pill);
		color: var(--ink-secondary);
		font-weight: 600;
		text-decoration: none;
	}

	a[aria-current='page'] {
		background: var(--surface-container-lowest);
		color: var(--ink-primary);
		box-shadow: var(--shadow-tonal);
	}
</style>
