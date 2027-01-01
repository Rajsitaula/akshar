<!--
  Copyright (C) 2026 The Akshar Contributors
  Licensed under the Apache License, Version 2.0
-->
<script lang="ts">
	import { pickText } from '$lib/i18n';
	import { usePreferences } from '$lib/preferences.svelte';

	const prefs = usePreferences();
	const t = (en: string, ne: string) => pickText(prefs.locale, en, ne);

	const choices = $derived([
		{
			href: '/lab/words',
			title: t('Check words', 'शब्द जाँच्नुहोस्'),
			line: t('Right or wrong? Just tap.', 'ठीक कि बेठीक? थिचे पुग्छ।'),
			icon: 'M5 12.5l4.5 4.5L19 7.5'
		},
		{
			href: '/lab/words/suggest',
			title: t('Fix a word', 'शब्द सच्याउनुहोस्'),
			line: t('Tell us the right spelling.', 'सही हिज्जे बताउनुहोस्।'),
			icon: 'M4 20l1-4L16.5 4.5l3 3L8 19l-4 1M14 7l3 3'
		},
		{
			href: '/lab/dictionary',
			title: t('Add a word', 'शब्द थप्नुहोस्'),
			line: t('Is a Nepali word missing?', 'कुनै नेपाली शब्द छुट्यो?'),
			icon: 'M12 5v14M5 12h14'
		}
	]);
</script>

<svelte:head>
	<title>{t('Akshar Language Lab', 'अक्षर भाषा ल्याब')}</title>
</svelte:head>

<section class="container lab-home">
	<header>
		<h1>{t('Help Nepali typing', 'नेपाली टाइपिङ सुधारौँ')}</h1>
		<p>{t('No account needed.', 'खाता चाहिँदैन।')}</p>
	</header>

	<ul>
		{#each choices as choice (choice.href)}
			<li>
				<a href={choice.href}>
					<svg viewBox="0 0 24 24" aria-hidden="true"><path d={choice.icon} /></svg>
					<span><strong>{choice.title}</strong><span class="line">{choice.line}</span></span>
				</a>
			</li>
		{/each}
	</ul>

	<p class="also">
		<a href="/playground">{t('Play with words', 'शब्दसँग खेल्नुहोस्')}</a>
		<a href="/voice" data-sveltekit-reload>{t('Give your voice', 'आवाज दिनुहोस्')}</a>
		<a href="/lab/sentences">{t('Add a sentence', 'वाक्य थप्नुहोस्')}</a>
	</p>

	<details>
		<summary>{t('What happens to my answer?', 'मेरो उत्तर के हुन्छ?')}</summary>
		<p>
			{t(
				'Other Nepali speakers check it. When three agree, it can help the Akshar keyboard. Everyone may use it for free (CC0-1.0). Never send names, phone numbers, private messages or text copied from a book. Akshar never collects what you type on your phone.',
				'अरू नेपाली भाषीले जाँच्छन्। तीन जना सहमत भएपछि अक्षर किबोर्ड सुधार्न काम लाग्न सक्छ। सबैले निःशुल्क प्रयोग गर्न पाउँछन् (CC0-1.0)। नाम, फोन नम्बर, निजी सन्देश वा पुस्तकबाट सारेको कुरा नपठाउनुहोस्। फोनमा टाइप गरेको कुरा अक्षरले कहिल्यै लिँदैन।'
			)}
			<a href="/privacy">{t('Privacy', 'गोपनीयता')}</a>
		</p>
	</details>
</section>

<style>
	.lab-home {
		display: flex;
		flex-direction: column;
		gap: 1.5rem;
		max-width: 36rem;
		padding-top: 2rem;
		padding-bottom: 3rem;
	}

	h1 {
		margin: 0;
	}

	header p {
		margin: 0.25rem 0 0;
		color: var(--ink-secondary);
	}

	ul {
		display: grid;
		gap: 0.75rem;
		margin: 0;
		padding: 0;
		list-style: none;
	}

	li a {
		display: flex;
		align-items: center;
		gap: 1rem;
		padding: 1.1rem 1.25rem;
		border-radius: var(--radius-xl);
		background: var(--surface-container);
		color: var(--ink-primary);
		text-decoration: none;
	}

	li:first-child a {
		background: var(--primary-container);
		color: var(--on-primary-container);
	}

	@media (hover: hover) and (pointer: fine) {
		li a:hover {
			background: var(--surface-container-high);
		}

		li:first-child a:hover {
			background: var(--primary-container);
			text-decoration: underline;
		}
	}

	svg {
		flex-shrink: 0;
		width: 2rem;
		height: 2rem;
		fill: none;
		stroke: currentColor;
		stroke-width: 2;
		stroke-linecap: round;
		stroke-linejoin: round;
	}

	strong,
	.line {
		display: block;
	}

	strong {
		font-size: 1.2rem;
	}

	.also {
		display: flex;
		flex-wrap: wrap;
		gap: 0.25rem 1.5rem;
		margin: 0;
	}

	.also a {
		display: inline-flex;
		align-items: center;
		min-height: 2.75rem;
	}

	summary {
		min-height: 2.75rem;
		cursor: pointer;
		color: var(--ink-secondary);
	}

	details p {
		margin: 0;
		color: var(--ink-secondary);
	}
</style>
