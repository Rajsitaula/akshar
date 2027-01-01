<!--
  Copyright (C) 2026 The Akshar Contributors
  Licensed under the Apache License, Version 2.0
-->
<script lang="ts">
	import type { PageData } from './$types';
	import LabForm from '$lib/components/lab/LabForm.svelte';
	import LabPage from '$lib/components/lab/LabPage.svelte';
	import NepaliInput from '$lib/components/NepaliInput.svelte';
	import AlternativeSpellingsInput from '$lib/components/AlternativeSpellingsInput.svelte';
	import { mergeAlternativeSpellings } from '$lib/formHelpers';
	import { pickText } from '$lib/i18n';
	import { LAB_DOMAIN_OPTIONS, PART_OF_SPEECH_OPTIONS, formatMeaningPos } from '$lib/labTaxonomy';
	import { hasLatin } from '$lib/nepaliInput';
	import { usePreferences } from '$lib/preferences.svelte';
	import type { SentenceTag } from '$lib/server/types';

	interface Props {
		data: PageData;
	}

	let { data }: Props = $props();
	const prefs = usePreferences();
	const t = (en: string, ne: string) => pickText(prefs.locale, en, ne);

	let word = $state('');
	let roman = $state('');
	let spellings = $state<string[]>([]);
	let spellingDraft = $state('');
	let partOfSpeech = $state('');
	let meaning = $state('');
	let domainTag = $state<SentenceTag>('everyday');
	let example = $state('');
	let note = $state('');

	const build = () => ({
		kind: 'dictionary',
		devanagariText: word,
		romanizedInput: roman || null,
		alternativeSpellings: mergeAlternativeSpellings(spellings, spellingDraft, 10, 80),
		meaningPos: formatMeaningPos(partOfSpeech, meaning),
		sentenceTag: domainTag,
		usageExample: example,
		contextNote: note
	});

	const check = () => (hasLatin(word) ? t('Tap the Nepali word under the box first.', 'पहिले बाकसमुनिको नेपाली शब्द छान्नुहोस्।') : null);

	function clear() {
		word = roman = spellingDraft = partOfSpeech = meaning = example = note = '';
		spellings = [];
		domainTag = 'everyday';
	}
</script>

<svelte:head>
	<title>{t('Add a Word: Akshar Lab', 'शब्द थप्नुहोस्: अक्षर ल्याब')}</title>
</svelte:head>

<LabPage active="add" title={t('Add a word', 'शब्द थप्नुहोस्')}>
	<LabForm endpoint="/api/contributions" siteKey={data.siteConfig.turnstileSiteKey} {build} {check} {clear}>
		<NepaliInput id="dict-word" label={t('Nepali word', 'नेपाली शब्द')} placeholder="भन्ज्याङ" required bind:value={word} />

		{#snippet more()}
			<div class="form-field">
				<label for="dict-meaning">{t('What does it mean? In your own words.', 'अर्थ के हो? आफ्नै शब्दमा।')}</label>
				<input id="dict-meaning" type="text" maxlength="200" bind:value={meaning} />
			</div>
			<div class="form-field">
				<label for="dict-roman">{t('How do you write it in English letters?', 'अङ्ग्रेजी अक्षरमा कसरी लेख्नुहुन्छ?')}</label>
				<input id="dict-roman" type="text" maxlength="80" autocapitalize="off" spellcheck="false" placeholder="bhanjyang" bind:value={roman} />
			</div>
			<AlternativeSpellingsInput
				id="dict-alts"
				label={t('Other spellings', 'अरू हिज्जे')}
				maxItems={10}
				maxLength={80}
				deva={true}
				bind:items={spellings}
				bind:draft={spellingDraft}
			/>
			<NepaliInput id="dict-example" label={t('A sentence with this word', 'यो शब्द भएको वाक्य')} maxlength={320} rows={2} bind:value={example} />
			<div class="form-field">
				<label for="dict-pos">{t('Kind of word', 'शब्दको प्रकार')}</label>
				<select id="dict-pos" bind:value={partOfSpeech}>
					{#each PART_OF_SPEECH_OPTIONS as option (option.value)}
						<option value={option.value}>{t(option.labelEn, option.labelNe)}</option>
					{/each}
				</select>
			</div>
			<div class="form-field">
				<label for="dict-domain">{t('Where is it used?', 'कहाँ प्रयोग हुन्छ?')}</label>
				<select id="dict-domain" bind:value={domainTag}>
					{#each LAB_DOMAIN_OPTIONS as option (option.value)}
						<option value={option.value}>{t(option.labelEn, option.labelNe)}</option>
					{/each}
				</select>
			</div>
			<div class="form-field">
				<label for="dict-note">{t('Anything else?', 'अरू केही?')}</label>
				<input id="dict-note" type="text" maxlength="400" bind:value={note} />
			</div>
		{/snippet}
	</LabForm>
	<p class="form-hint">
		<a href="/lab/sentences">{t('Add a sentence', 'वाक्य थप्नुहोस्')}</a> ·
		<a href="/lab/transliteration">{t('Add how you type a word', 'तपाईं कसरी टाइप गर्नुहुन्छ थप्नुहोस्')}</a>
	</p>
</LabPage>
