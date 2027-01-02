<script lang="ts">
	import { page } from '$app/state';
	import { pickText } from '$lib/i18n';
	import { usePreferences } from '$lib/preferences.svelte';

	const prefs = usePreferences();
	const isNotFound = $derived(page.status === 404);
	const heading = $derived(
		isNotFound
			? pickText(prefs.locale, 'Page not found', 'पृष्ठ भेटिएन')
			: pickText(prefs.locale, 'Something went wrong', 'केही गडबड भयो')
	);
	const detail = $derived(
		isNotFound
			? pickText(
					prefs.locale,
					'That link does not match a page on Akshar. Check the address or return home.',
					'यो लिङ्क अक्षरको कुनै पृष्ठसँग मिलेन। ठेगाना जाँच्नुहोस् वा गृहपृष्ठमा फर्कनुहोस्।'
				)
			: pickText(
					prefs.locale,
					'This page could not be loaded right now. Try again in a moment or return home.',
					'यो पृष्ठ अहिले लोड हुन सकेन। एकछिनपछि फेरि प्रयास गर्नुहोस् वा गृहपृष्ठमा फर्कनुहोस्।'
				)
	);
</script>

<svelte:head>
	<title>{page.status}: {heading} · {pickText(prefs.locale, 'Akshar', 'अक्षर')}</title>
</svelte:head>

<section class="page-section error-wrap">
	<div class="container">
		<div class="card error-card stack-md">
			<span class="badge badge-crimson error-badge">HTTP {page.status}</span>
			<h1 class="error-title">{heading}</h1>
			<p class="muted-copy">{detail}</p>
			<div class="error-actions">
				<a href="/" class="btn btn-primary">
					{pickText(prefs.locale, 'Return home', 'गृहपृष्ठमा फर्कनुहोस्')}
				</a>
			</div>
		</div>
	</div>
</section>

<style>
	.error-wrap {
		padding-block: clamp(2.5rem, 6vw, 4.5rem);
	}

	.error-card {
		max-width: 34rem;
		margin-inline: auto;
	}

	.error-badge {
		align-self: flex-start;
	}

	.error-title {
		margin: 0;
		font-size: var(--type-h1);
	}

	.error-actions {
		padding-top: 0.25rem;
	}
</style>
