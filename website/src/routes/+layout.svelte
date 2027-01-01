<script lang="ts">
	import '../app.css';
	import { untrack, type Snippet } from 'svelte';
	import type { LayoutData } from './$types';
	import Header from '$lib/components/Header.svelte';
	import Footer from '$lib/components/Footer.svelte';
	import { initPreferences } from '$lib/preferences.svelte';
	import { installPressFeedback } from '$lib/pressFeedback';
	import { shareCard } from '$lib/share';
	import { page } from '$app/state';

	interface Props {
		data: LayoutData;
		children: Snippet;
	}

	let { data, children }: Props = $props();
	const prefs = initPreferences(
		untrack(() => data.initialLocale),
		untrack(() => data.initialTheme)
	);

	// Networks read only full addresses for the picture of a shared link.
	const origin = $derived(data.siteConfig.appUrl || page.url.origin);
	const share = $derived(shareCard(page.url.pathname));

	// First visit without a saved choice: follow the OS colour scheme (not persisted).
	$effect(() => {
		if (untrack(() => data.themeIsExplicit)) return;
		if (window.matchMedia?.('(prefers-color-scheme: dark)').matches) prefs.theme = 'dark';
	});

	$effect(() => {
		if (typeof document !== 'undefined') {
			document.documentElement.dataset.theme = prefs.theme;
			document.documentElement.lang = prefs.locale === 'ne' ? 'ne' : 'en';
		}
	});

	$effect(() => installPressFeedback());
</script>

<svelte:head>
	<meta
		name="description"
		content="Akshar (अक्षर) - Your language. Your keyboard. Your privacy. Independent Apache-2.0 open-source Nepali keyboard, KMP linguistics engine, CC0 corpus, and Akshar Language Lab."
	/>
	<meta property="og:type" content="website" />
	<meta property="og:site_name" content="Akshar (अक्षर)" />
	<meta property="og:title" content={share.title} />
	<meta property="og:description" content={share.description} />
	<meta property="og:url" content={`${origin}${page.url.pathname}`} />
	<meta property="og:image" content={`${origin}${share.image}`} />
	<meta property="og:image:type" content="image/jpeg" />
	<meta property="og:image:width" content="1200" />
	<meta property="og:image:height" content="630" />
	<meta property="og:image:alt" content={share.title} />
	<meta name="twitter:card" content="summary_large_image" />
</svelte:head>

<div class="app-shell" data-theme={prefs.theme}>
	<Header githubRepoUrl={data.siteConfig.githubRepoUrl} />
	<main class="main-content" id="main" tabindex="-1">
		{@render children()}
	</main>
	<Footer githubRepoUrl={data.siteConfig.githubRepoUrl} />
</div>

<style>
	.app-shell {
		min-height: 100svh;
		display: flex;
		flex-direction: column;
	}

	.main-content {
		flex: 1;
		min-width: 0;
	}

	.main-content:focus {
		outline: none;
	}
</style>
