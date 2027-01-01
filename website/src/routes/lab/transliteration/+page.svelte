<!--
  Copyright (C) 2026 The Akshar Contributors
  Licensed under the Apache License, Version 2.0
-->
<script lang="ts">
	import { untrack } from 'svelte';
	import { page } from '$app/state';
	import type { PageData } from './$types';
	import LabForm from '$lib/components/lab/LabForm.svelte';
	import LabPage from '$lib/components/lab/LabPage.svelte';
	import NepaliInput from '$lib/components/NepaliInput.svelte';
	import AlternativeSpellingsInput from '$lib/components/AlternativeSpellingsInput.svelte';
	import { mergeAlternativeSpellings } from '$lib/formHelpers';
	import { pickText } from '$lib/i18n';
	import { parsePlaygroundReportParams } from '$lib/playgroundReport';
	import { usePreferences } from '$lib/preferences.svelte';

	interface Props {
		data: PageData;
	}

	let { data }: Props = $props();
	const prefs = usePreferences();
	const t = (en: string, ne: string) => pickText(prefs.locale, en, ne);

	// Opened from the playground, the boxes start with what was typed and what came out.
	const report = untrack(() => parsePlaygroundReportParams(page.url.searchParams));
	const fixing = $derived(report.fromPlayground || page.url.searchParams.get('mode') === 'report');

	let roman = $state(report.romanized);
	let nepali = $state(report.legacySuggested);
	let spellings = $state<string[]>([]);
	let spellingDraft = $state('');
	let note = $state(report.initialContextNote);
	let observed = $state(report.observed);

	const build = () => ({
		kind: 'transliteration',
		romanizedInput: roman,
		devanagariText: nepali,
		alternativeSpellings: mergeAlternativeSpellings(spellings, spellingDraft, 12, 80),
		contextNote: note
	});

	function clear() {
		roman = nepali = spellingDraft = note = observed = '';
		spellings = [];
	}
</script>

<svelte:head>
	<title>{t('How You Type a Word: Akshar Lab', 'शब्द कसरी टाइप गर्नुहुन्छ: अक्षर ल्याब')}</title>
</svelte:head>

<LabPage
	active={fixing ? 'fix' : 'add'}
	title={fixing ? t('Akshar got it wrong?', 'अक्षरले गलत देखायो?') : t('How do you type it?', 'तपाईं कसरी टाइप गर्नुहुन्छ?')}
>
	<LabForm endpoint="/api/contributions" siteKey={data.siteConfig.turnstileSiteKey} {build} {clear}>
		<div class="form-field">
			<label for="tr-roman">{t('I type', 'म टाइप गर्छु')}</label>
			<input
				id="tr-roman"
				type="text"
				maxlength="80"
				required
				autocomplete="off"
				autocapitalize="off"
				spellcheck="false"
				placeholder="hunxa"
				bind:value={roman}
			/>
		</div>
		{#if observed}
			<p class="observed">
				{t('Akshar showed', 'अक्षरले देखायो')} <strong class="deva">{observed}</strong>
				{#if !nepali}
					<button type="button" class="btn btn-sm btn-ghost" onclick={() => (nepali = observed)}>
						{t('Start from this', 'यसैलाई सच्याउने')}
					</button>
				{/if}
			</p>
		{/if}
		<NepaliInput id="tr-deva" label={t('It should be', 'हुनुपर्ने')} placeholder="हुन्छ" maxlength={120} required bind:value={nepali} />

		{#snippet more()}
			<AlternativeSpellingsInput
				id="tr-alts"
				label={t('Other ways to type it', 'टाइप गर्ने अरू तरिका')}
				maxItems={12}
				maxLength={80}
				bind:items={spellings}
				bind:draft={spellingDraft}
			/>
			<div class="form-field">
				<label for="tr-note">{t('Anything else?', 'अरू केही?')}</label>
				<textarea id="tr-note" rows="2" maxlength="400" bind:value={note}></textarea>
			</div>
		{/snippet}
	</LabForm>
</LabPage>

<style>
	.observed {
		margin: 0;
		color: var(--ink-secondary);
	}
</style>
