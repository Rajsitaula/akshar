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
	import { LAB_DOMAIN_OPTIONS } from '$lib/labTaxonomy';
	import { usePreferences } from '$lib/preferences.svelte';
	import type { SentenceTag } from '$lib/server/types';

	interface Props {
		data: PageData;
	}

	let { data }: Props = $props();
	const prefs = usePreferences();
	const t = (en: string, ne: string) => pickText(prefs.locale, en, ne);

	let roman = $state('');
	let nepali = $state('');
	let spellings = $state<string[]>([]);
	let spellingDraft = $state('');
	let sentenceTag = $state<SentenceTag>('everyday');
	let note = $state('');

	const build = () => ({
		kind: 'sentence',
		romanizedInput: roman,
		devanagariText: nepali,
		alternativeSpellings: mergeAlternativeSpellings(spellings, spellingDraft, 8, 400),
		sentenceTag,
		contextNote: note
	});

	function clear() {
		roman = nepali = spellingDraft = note = '';
		spellings = [];
	}
</script>

<svelte:head>
	<title>{t('Add a Sentence: Akshar Lab', 'वाक्य थप्नुहोस्: अक्षर ल्याब')}</title>
</svelte:head>

<LabPage
	active="add"
	title={t('Add a sentence', 'वाक्य थप्नुहोस्')}
	line={t('Make one up. Never copy a private message.', 'आफैँ बनाउनुहोस्। कसैको निजी सन्देश नराख्नुहोस्।')}
>
	<LabForm endpoint="/api/contributions" siteKey={data.siteConfig.turnstileSiteKey} {build} {clear}>
		<div class="form-field">
			<label for="sent-roman">{t('In English letters, as you chat', 'अङ्ग्रेजी अक्षरमा, च्याटमा जस्तै')}</label>
			<textarea
				id="sent-roman"
				rows="2"
				maxlength="400"
				required
				autocapitalize="off"
				spellcheck="false"
				placeholder="aaja office jana dhila hunchha"
				bind:value={roman}
			></textarea>
		</div>
		<NepaliInput
			id="sent-deva"
			label={t('The same in Nepali', 'त्यही कुरा नेपालीमा')}
			placeholder="आज office जान ढिला हुन्छ"
			maxlength={500}
			rows={2}
			required
			bind:value={nepali}
		/>

		{#snippet more()}
			<AlternativeSpellingsInput
				id="sent-alts"
				label={t('Other ways to type it', 'टाइप गर्ने अरू तरिका')}
				maxItems={8}
				maxLength={400}
				bind:items={spellings}
				bind:draft={spellingDraft}
			/>
			<div class="form-field">
				<label for="sent-tag">{t('Kind of sentence', 'वाक्यको प्रकार')}</label>
				<select id="sent-tag" bind:value={sentenceTag}>
					{#each LAB_DOMAIN_OPTIONS as option (option.value)}
						<option value={option.value}>{t(option.labelEn, option.labelNe)}</option>
					{/each}
				</select>
			</div>
			<div class="form-field">
				<label for="sent-note">{t('Anything else?', 'अरू केही?')}</label>
				<input id="sent-note" type="text" maxlength="400" bind:value={note} />
			</div>
		{/snippet}
	</LabForm>
</LabPage>
