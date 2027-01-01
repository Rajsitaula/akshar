<!--
  Copyright (C) 2026 The Akshar Contributors
  Licensed under the Apache License, Version 2.0
-->
<script lang="ts">
	import type { PageData } from './$types';
	import LabForm from '$lib/components/lab/LabForm.svelte';
	import LabPage from '$lib/components/lab/LabPage.svelte';
	import NepaliInput from '$lib/components/NepaliInput.svelte';
	import { pickText } from '$lib/i18n';
	import { hasLatin } from '$lib/nepaliInput';
	import { usePreferences } from '$lib/preferences.svelte';
	import { REGION_OPTIONS, REGION_SOURCES, type VocabTask } from '$lib/vocabTaxonomy';

	interface Props {
		data: PageData;
	}

	let { data }: Props = $props();
	const prefs = usePreferences();
	const t = (en: string, ne: string) => pickText(prefs.locale, en, ne);

	let task = $state<VocabTask>('spelling_report');
	let word = $state('');
	let correct = $state('');
	let spellings = $state(['', '']);
	let roman = $state('');
	let stem = $state('');
	let sentence = $state('');
	let region = $state('');
	let variety = $state('');
	let note = $state('');
	let offensive = $state(false);

	const build = () => ({
		task,
		word,
		candidates: task === 'spelling_report' ? [correct] : task === 'preferred_spelling' ? spellings : [],
		roman,
		stem,
		sentence,
		region,
		variety,
		note,
		offensive
	});

	function check(): string | null {
		const nepali = task === 'preferred_spelling' ? spellings : task === 'spelling_report' ? [word, correct] : [word, stem];
		return nepali.some(hasLatin)
			? t('Tap the Nepali word under the box first.', 'पहिले बाकसमुनिको नेपाली शब्द छान्नुहोस्।')
			: null;
	}

	function clear() {
		word = correct = roman = stem = sentence = variety = note = '';
		spellings = ['', ''];
		offensive = false;
	}
</script>

<svelte:head>
	<title>{t('Fix a Word: Akshar Lab', 'शब्द सच्याउनुहोस्: अक्षर ल्याब')}</title>
</svelte:head>

<LabPage active="fix" title={t('Fix a word', 'शब्द सच्याउनुहोस्')}>
	<LabForm endpoint="/api/vocabulary" siteKey={data.siteConfig.turnstileSiteKey} {build} {check} {clear}>
		{#if task === 'preferred_spelling'}
			{#each spellings as _, index}
				<NepaliInput
					id={`s-spelling-${index}`}
					label={`${t('Spelling', 'हिज्जे')} ${index + 1}`}
					hint={index === 0}
					required
					bind:value={spellings[index]}
				/>
			{/each}
			{#if spellings.length < 4}
				<button type="button" class="btn btn-ghost" onclick={() => (spellings = [...spellings, ''])}>
					{t('One more spelling', 'अर्को हिज्जे')}
				</button>
			{/if}
		{:else}
			{#if task === 'romanization'}
				<div class="form-field">
					<label for="s-roman">{t('In English letters', 'अङ्ग्रेजी अक्षरमा')}</label>
					<input id="s-roman" type="text" maxlength="80" required autocapitalize="off" spellcheck="false" bind:value={roman} placeholder="ramro" />
				</div>
			{/if}
			{#if task === 'morph_form'}
				<NepaliInput id="s-stem" label={t('The word it comes from', 'मूल शब्द')} required bind:value={stem} />
			{/if}
			<NepaliInput
				id="s-word"
				label={task === 'spelling_report' ? t('Wrong', 'गलत') : t('Nepali word', 'नेपाली शब्द')}
				placeholder={task === 'spelling_report' ? 'आर्शिवाद' : ''}
				required
				bind:value={word}
			/>
		{/if}

		{#if task === 'spelling_report'}
			<NepaliInput id="s-correct" label={t('Right', 'सही')} placeholder="आशीर्वाद" hint={false} required bind:value={correct} />
		{:else if task === 'regional'}
			<div class="form-field">
				<label for="s-region">{t('Where do people say it?', 'कहाँ बोलिन्छ?')}</label>
				<select id="s-region" required bind:value={region}>
					<option value="" disabled>{t('Choose', 'छान्नुहोस्')}</option>
					{#each REGION_OPTIONS as option (option.id)}
						<option value={option.id}>{t(option.labelEn, option.labelNe)}</option>
					{/each}
				</select>
			</div>
			<div class="form-field">
				<label for="s-variety">{t('Village or district, if you like', 'चाहे गाउँ वा जिल्ला')}</label>
				<input id="s-variety" type="text" maxlength="80" bind:value={variety} />
			</div>
		{:else if task === 'example_sentence'}
			<NepaliInput
				id="s-sentence"
				label={t('Your own sentence with this word', 'यो शब्द भएको आफ्नै वाक्य')}
				maxlength={320}
				rows={3}
				required
				bind:value={sentence}
			/>
		{/if}

		{#snippet more()}
			<div class="form-field">
				<label for="s-task">{t('What is it about?', 'के बारे हो?')}</label>
				<select id="s-task" bind:value={task}>
					<option value="spelling_report">{t('A wrong spelling', 'गलत हिज्जे')}</option>
					<option value="preferred_spelling">{t('Which spelling is better', 'कुन हिज्जे राम्रो')}</option>
					<option value="regional">{t('A word from one area', 'कुनै ठाउँको शब्द')}</option>
					<option value="example_sentence">{t('A sentence with a word', 'शब्द भएको वाक्य')}</option>
					<option value="romanization">{t('How a word is typed in English letters', 'अङ्ग्रेजी अक्षरमा कसरी लेखिन्छ')}</option>
					<option value="morph_form">{t('A word form I am not sure of', 'पक्का नभएको शब्द रूप')}</option>
				</select>
				{#if task === 'regional'}
					<span class="form-hint">{t('List of places:', 'ठाउँको सूची:')} {REGION_SOURCES.join(' · ')}</span>
				{/if}
			</div>
			<div class="form-field">
				<label for="s-note">{t('Anything else?', 'अरू केही?')}</label>
				<input id="s-note" type="text" maxlength="300" bind:value={note} />
			</div>
			<label class="row-wrap">
				<input type="checkbox" bind:checked={offensive} />
				<span>{t('This is a rude word', 'यो अपशब्द हो')}</span>
			</label>
		{/snippet}
	</LabForm>
	<p class="form-hint">
		<a href="/lab/transliteration?mode=report">
			{t('I typed a word and Akshar showed the wrong one', 'मैले टाइप गर्दा अक्षरले गलत शब्द देखायो')}
		</a>
	</p>
</LabPage>
