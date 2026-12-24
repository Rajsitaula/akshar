<!--
  Copyright (C) 2026 The Akshar Contributors
  Licensed under the Apache License, Version 2.0
-->
<script lang="ts">
	import { pickText } from '$lib/i18n';
	import { usePreferences } from '$lib/preferences.svelte';

	interface Props {
		active: 'transliteration' | 'dictionary' | 'sentences' | 'verify' | 'words';
	}

	let { active }: Props = $props();
	const prefs = usePreferences();

	const links = $derived([
		{
			id: 'transliteration' as const,
			href: '/lab/transliteration',
			label: pickText(prefs.locale, 'Romanized Word / Fix', 'रोमनाइज्ड / सुधार')
		},
		{
			id: 'dictionary' as const,
			href: '/lab/dictionary',
			label: pickText(prefs.locale, 'Nepali Word', 'नेपाली शब्द')
		},
		{
			id: 'sentences' as const,
			href: '/lab/sentences',
			label: pickText(prefs.locale, 'Sentence Pair', 'वाक्य जोडी')
		},
		{
			id: 'verify' as const,
			href: '/lab/verify',
			label: pickText(prefs.locale, 'Verify Queue', 'प्रमाणीकरण लाम')
		},
		{
			id: 'words' as const,
			href: '/lab/words',
			label: pickText(prefs.locale, 'Check Words', 'शब्द जाँच')
		}
	]);
</script>

<nav
	class="lab-nav card-subtle row-wrap"
	aria-label={pickText(prefs.locale, 'Akshar Lab contribution tasks', 'अक्षर ल्याब योगदान कार्यहरू')}
>
	<div class="row-wrap">
		{#each links as link (link.id)}
			<a
				href={link.href}
				aria-current={active === link.id ? 'page' : undefined}
				class={`btn btn-sm ${active === link.id ? 'btn-primary' : 'btn-secondary'}`}
			>
				{link.label}
			</a>
		{/each}
	</div>
	<span class="badge badge-forest" style="margin-left: auto;">
		{pickText(
			prefs.locale,
			'No account needed · CC0-1.0 Open Data',
			'खाता चाहिँदैन · CC0-1.0 खुला डेटा'
		)}
	</span>
</nav>

<style>
	.lab-nav {
		padding: 0.7rem 0.9rem;
		justify-content: space-between;
	}
</style>
