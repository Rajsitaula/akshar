<!--
  Copyright (C) 2026 The Akshar Contributors
  Licensed under the Apache License, Version 2.0
-->
<script lang="ts">
	import { onMount, tick } from 'svelte';
	import type { PageData } from './$types';
	import {
		CC0_CONSENT_KEY,
		readSessionConsent,
		writeSessionConsent
	} from '$lib/client/sessionConsent';
	import DevanagariHelperStrip from '$lib/components/DevanagariHelperStrip.svelte';
	import LabQuickNav from '$lib/components/LabQuickNav.svelte';
	import TurnstileWidget from '$lib/components/TurnstileWidget.svelte';
	import { insertTextAtCursor } from '$lib/formHelpers';
	import { pickText } from '$lib/i18n';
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
	let contributorHandle = $state('');
	let isAnonymous = $state(true);
	let cc0Consent = $state(false);
	onMount(() => {
		cc0Consent = readSessionConsent(CC0_CONSENT_KEY);
	});
	let turnstileToken = $state('');
	let turnstileResetKey = $state(0);
	let submitting = $state(false);
	let errors = $state<string[]>([]);
	let sent = $state<{ id: string; similar: number } | null>(null);

	// The Devanagari field that was focused last, for the tap helper.
	let target: HTMLInputElement | HTMLTextAreaElement | null = null;

	function remember(event: FocusEvent) {
		target = event.currentTarget as HTMLInputElement | HTMLTextAreaElement;
	}

	async function insertChar(char: string) {
		if (!target) return;
		const element = target;
		const { value, nextCaret } = insertTextAtCursor(element, element.value, char);
		element.value = value;
		element.dispatchEvent(new Event('input', { bubbles: true }));
		await tick();
		element.focus();
		element.setSelectionRange(nextCaret, nextCaret);
	}

	async function submit(event: SubmitEvent) {
		event.preventDefault();
		errors = [];
		sent = null;
		submitting = true;
		try {
			const res = await fetch('/api/vocabulary', {
				method: 'POST',
				headers: { 'Content-Type': 'application/json' },
				body: JSON.stringify({
					task,
					word,
					candidates:
						task === 'spelling_report' ? [correct] : task === 'preferred_spelling' ? spellings : [],
					roman,
					stem,
					sentence,
					region,
					variety,
					note,
					offensive,
					contributorHandle: isAnonymous ? null : contributorHandle,
					isAnonymous,
					cc0Consent,
					turnstileToken
				})
			});
			const payload = await res.json();
			if (!res.ok || !payload.ok) {
				errors = payload.errors ?? ['Unable to send.'];
				return;
			}
			sent = { id: payload.item.id, similar: payload.similar.length };
			word = correct = roman = stem = sentence = variety = note = '';
			spellings = ['', ''];
			offensive = false;
		} catch {
			errors = [t('Network error.', 'सञ्जाल त्रुटि।')];
		} finally {
			submitting = false;
			turnstileResetKey += 1;
		}
	}
</script>

<svelte:head>
	<title>Report or Suggest a Word · Akshar Lab</title>
</svelte:head>

<section class="page-header">
	<div class="container">
		<span class="eyebrow">{t('Akshar Lab · Word Review', 'अक्षर ल्याब · शब्द समीक्षा')}</span>
		<h1>{t('Report or Suggest Something About a Word', 'शब्दबारे रिपोर्ट वा सुझाव')}</h1>
		<p class="lead">
			{t(
				'Other Nepali speakers check it before maintainers see it. To add a word that is missing, use the Nepali Word form.',
				'सम्पादकले हेर्नुअघि अरू नेपाली भाषीले जाँच्छन्। छुटेको शब्द थप्न "नेपाली शब्द" फारम प्रयोग गर्नुहोस्।'
			)}
			<a href="/lab/dictionary">{t('Add a missing word →', 'छुटेको शब्द थप्नुहोस् →')}</a>
		</p>
	</div>
</section>

<section class="container stack-md" style="max-width: 760px;">
	<LabQuickNav active="words" />

	<form class="card stack-md" onsubmit={submit}>
		{#if sent}
			<div class="callout callout-forest" role="status">
				<strong>{t('Sent to the review queue.', 'समीक्षा लाममा पठाइयो।')}</strong>
				ID: <code>{sent.id}</code>.
				{#if sent.similar > 0}
					{t('A very similar entry is already there; a maintainer will compare them.', 'धेरै मिल्दो प्रविष्टि पहिले नै छ; सम्पादकले तुलना गर्नेछन्।')}
				{/if}
				<a href="/lab/words">{t('Check other words →', 'अरू शब्द जाँच्नुहोस् →')}</a>
			</div>
		{/if}
		{#if errors.length > 0}
			<div class="callout callout-crimson" role="alert">
				{#each errors as error (error)}<div>{error}</div>{/each}
			</div>
		{/if}

		<div class="form-field">
			<label for="s-task">{t('What is it about? *', 'के बारे? *')}</label>
			<select id="s-task" bind:value={task}>
				<option value="spelling_report">{t('A wrong spelling', 'गलत हिज्जे')}</option>
				<option value="preferred_spelling">{t('Which spelling should come first', 'कुन हिज्जे पहिले आउनुपर्छ')}</option>
				<option value="regional">{t('A regional word', 'क्षेत्रीय शब्द')}</option>
				<option value="example_sentence">{t('An example sentence for a word', 'शब्दको उदाहरण वाक्य')}</option>
				<option value="romanization">{t('A Romanized mapping to check', 'रोमनाइज्ड जोडी जाँच')}</option>
				<option value="morph_form">{t('A word form I am not sure about', 'पक्का नभएको शब्द रूप')}</option>
			</select>
		</div>

		{#if task === 'preferred_spelling'}
			{#each spellings as _, index}
				<div class="form-field">
					<label for={`s-spelling-${index}`}>{t('Spelling', 'हिज्जे')} {index + 1} *</label>
					<input id={`s-spelling-${index}`} class="deva" maxlength="80" required bind:value={spellings[index]} onfocus={remember} />
				</div>
			{/each}
			{#if spellings.length < 4}
				<button type="button" class="btn btn-sm btn-ghost" onclick={() => (spellings = [...spellings, ''])}>
					+ {t('Another spelling', 'अर्को हिज्जे')}
				</button>
			{/if}
		{:else}
			{#if task === 'romanization'}
				<div class="form-field">
					<label for="s-roman">{t('Typed in Latin letters *', 'अङ्ग्रेजी अक्षरमा टाइप *')}</label>
					<input id="s-roman" maxlength="80" required bind:value={roman} placeholder="ramro" />
				</div>
			{/if}
			{#if task === 'morph_form'}
				<div class="form-field">
					<label for="s-stem">{t('Stem or base word *', 'मूल शब्द वा धातु *')}</label>
					<input id="s-stem" class="deva" maxlength="80" required bind:value={stem} onfocus={remember} />
				</div>
			{/if}
			<div class="form-field">
				<label for="s-word">
					{task === 'spelling_report'
						? t('The wrong spelling *', 'गलत हिज्जे *')
						: task === 'morph_form'
							? t('The form *', 'रूप *')
							: t('Nepali word *', 'नेपाली शब्द *')}
				</label>
				<input id="s-word" class="deva" maxlength="80" required bind:value={word} onfocus={remember} />
			</div>
		{/if}

		{#if task === 'spelling_report'}
			<div class="form-field">
				<label for="s-correct">{t('The correct spelling *', 'सही हिज्जे *')}</label>
				<input id="s-correct" class="deva" maxlength="80" required bind:value={correct} onfocus={remember} />
			</div>
		{/if}
		{#if task === 'regional'}
			<div class="form-field">
				<label for="s-region">{t('Region or variety *', 'क्षेत्र वा भाषिका *')}</label>
				<select id="s-region" required bind:value={region}>
					<option value="" disabled>{t('Choose…', 'छान्नुहोस्…')}</option>
					{#each REGION_OPTIONS as option (option.id)}
						<option value={option.id}>{t(option.labelEn, option.labelNe)}</option>
					{/each}
				</select>
				<span class="form-hint">{t('List sources:', 'सूचीका स्रोत:')} {REGION_SOURCES.join(' · ')}</span>
			</div>
			<div class="form-field">
				<label for="s-variety">{t('Place or variety in your own words', 'आफ्नै शब्दमा ठाउँ वा भाषिका')}</label>
				<input id="s-variety" maxlength="80" bind:value={variety} />
			</div>
		{/if}
		{#if task === 'example_sentence'}
			<div class="form-field">
				<label for="s-sentence">{t('A natural sentence using the word *', 'शब्द प्रयोग भएको स्वाभाविक वाक्य *')}</label>
				<textarea id="s-sentence" class="deva" maxlength="320" rows="3" required bind:value={sentence} onfocus={remember}></textarea>
				<span class="form-hint">{t('Write your own. Do not copy from books or news. No names of private people.', 'आफ्नै वाक्य लेख्नुहोस्। पुस्तक वा समाचारबाट नसार्नुहोस्। निजी व्यक्तिको नाम नराख्नुहोस्।')}</span>
			</div>
		{/if}

		<DevanagariHelperStrip defaultOpen={false} onInsert={insertChar} />

		<div class="form-field">
			<label for="s-note">{t('Note (optional)', 'टिप्पणी (ऐच्छिक)')}</label>
			<input id="s-note" maxlength="300" bind:value={note} />
		</div>
		<label class="checkbox-row">
			<input type="checkbox" bind:checked={offensive} />
			<span>{t('This word or sentence is offensive', 'यो शब्द वा वाक्य अपशब्द हो')}</span>
		</label>
		<label class="checkbox-row">
			<input type="checkbox" bind:checked={isAnonymous} />
			<span>{t('Submit anonymously', 'नाम नखुलाई पठाउनुहोस्')}</span>
		</label>
		{#if !isAnonymous}
			<div class="form-field">
				<label for="s-handle">{t('Public handle', 'सार्वजनिक नाम')}</label>
				<input id="s-handle" maxlength="39" bind:value={contributorHandle} />
			</div>
		{/if}
		<label class="checkbox-row">
			<input
				type="checkbox"
				bind:checked={cc0Consent}
				onchange={() => writeSessionConsent(CC0_CONSENT_KEY, cc0Consent)}
				required
			/>
			<span>
				<strong>{t('CC0-1.0 Public Domain Consent (Required):', 'CC0-1.0 सार्वजनिक डोमेन सहमति (अनिवार्य):')}</strong>
				{t(
					'I confirm this entry contains no personal data or copyrighted dictionary excerpts and voluntarily dedicate it under CC0-1.0 for public redistribution in Akshar Corpus.',
					'म पुष्टि गर्दछु कि यस प्रविष्टिमा कुनै व्यक्तिगत विवरण वा प्रतिलिपि अधिकारयुक्त अंश छैन र म यसलाई अक्षर कोषमा खुला पुनर्वितरणका लागि स्वेच्छाले CC0-1.0 अन्तर्गत समर्पण गर्दछु।'
				)}
			</span>
		</label>
		<TurnstileWidget
			siteKey={data.siteConfig.turnstileSiteKey}
			resetKey={turnstileResetKey}
			onToken={(token) => (turnstileToken = token)}
		/>
		<button type="submit" class="btn btn-primary" disabled={submitting}>
			{submitting ? t('Sending…', 'पठाउँदै…') : t('Send to review', 'समीक्षामा पठाउनुहोस्')}
		</button>
	</form>
</section>
