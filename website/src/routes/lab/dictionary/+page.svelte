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
	import type { SentenceTag } from '$lib/server/types';
	import AlternativeSpellingsInput from '$lib/components/AlternativeSpellingsInput.svelte';
	import DevanagariHelperStrip from '$lib/components/DevanagariHelperStrip.svelte';
	import LabQuickNav from '$lib/components/LabQuickNav.svelte';
	import TurnstileWidget from '$lib/components/TurnstileWidget.svelte';
	import { insertTextAtCursor, mergeAlternativeSpellings } from '$lib/formHelpers';
	import { pickText } from '$lib/i18n';
	import {
		LAB_DOMAIN_OPTIONS,
		PART_OF_SPEECH_OPTIONS,
		formatMeaningPos
	} from '$lib/labTaxonomy';
	import { usePreferences } from '$lib/preferences.svelte';

	interface Props {
		data: PageData;
	}

	let { data }: Props = $props();
	const prefs = usePreferences();

	let devanagariText = $state('');
	let romanizedInput = $state('');
	let alternativeSpellings = $state<string[]>([]);
	let altDraft = $state('');
	let partOfSpeech = $state('');
	let meaningText = $state('');
	let domainTag = $state<SentenceTag>('everyday');
	let usageExample = $state('');
	let contextNote = $state('');
	let contributorHandle = $state('');
	let isAnonymous = $state(false);
	let cc0Consent = $state(false);
	onMount(() => {
		cc0Consent = readSessionConsent(CC0_CONSENT_KEY);
	});
	let turnstileToken = $state('');
	let turnstileResetKey = $state(0);

	let wordInputEl = $state<HTMLInputElement | null>(null);
	let exampleInputEl = $state<HTMLTextAreaElement | null>(null);
	let activeDevaTarget = $state<'word' | 'example'>('word');

	let submitting = $state(false);
	let errors = $state<string[]>([]);
	let successId = $state<string | null>(null);

	const activeDomainMeta = $derived(
		LAB_DOMAIN_OPTIONS.find((opt) => opt.value === domainTag) ?? LAB_DOMAIN_OPTIONS[0]
	);

	async function insertDevanagariChar(char: string) {
		if (activeDevaTarget === 'example') {
			const { value, nextCaret } = insertTextAtCursor(exampleInputEl, usageExample, char);
			usageExample = value;
			await tick();
			if (exampleInputEl) {
				exampleInputEl.focus();
				exampleInputEl.setSelectionRange(nextCaret, nextCaret);
			}
		} else {
			const { value, nextCaret } = insertTextAtCursor(wordInputEl, devanagariText, char);
			devanagariText = value;
			await tick();
			if (wordInputEl) {
				wordInputEl.focus();
				wordInputEl.setSelectionRange(nextCaret, nextCaret);
			}
		}
	}

	async function handleSubmit(event: SubmitEvent) {
		event.preventDefault();
		errors = [];
		successId = null;
		submitting = true;

		const mergedAlts = mergeAlternativeSpellings(alternativeSpellings, altDraft, 10, 80);
		alternativeSpellings = mergedAlts;
		altDraft = '';

		const meaningPos = formatMeaningPos(partOfSpeech, meaningText);

		try {
			const res = await fetch('/api/contributions', {
				method: 'POST',
				headers: { 'Content-Type': 'application/json' },
				body: JSON.stringify({
					kind: 'dictionary',
					devanagariText,
					romanizedInput: romanizedInput || null,
					alternativeSpellings: mergedAlts,
					meaningPos,
					sentenceTag: domainTag,
					usageExample,
					contextNote,
					contributorHandle: isAnonymous ? null : contributorHandle,
					isAnonymous,
					cc0Consent,
					turnstileToken
				})
			});

			const payload = (await res.json()) as {
				ok: boolean;
				errors?: string[];
				contribution?: { id: string };
			};

			if (!res.ok || !payload.ok) {
				errors = payload.errors ?? ['Unable to submit dictionary entry.'];
			} else {
				successId = payload.contribution?.id ?? 'submitted';
				devanagariText = '';
				romanizedInput = '';
				alternativeSpellings = [];
				altDraft = '';
				partOfSpeech = '';
				meaningText = '';
				domainTag = 'everyday';
				usageExample = '';
				contextNote = '';
			}
		} catch {
			errors = ['Network error while submitting dictionary word.'];
		} finally {
			submitting = false;
			turnstileResetKey += 1;
		}
	}
</script>

<svelte:head>
	<title>Submit Dictionary Word · Akshar Lab</title>
</svelte:head>

<section class="page-header">
	<div class="container">
		<span class="eyebrow">
			{pickText(prefs.locale, 'Akshar Lab · Nepali Dictionary', 'अक्षर ल्याब · नेपाली शब्दकोष')}
		</span>
		<h1>
			{pickText(prefs.locale, 'Contribute a Nepali Word', 'नेपाली शब्द योगदान गर्नुहोस्')}
		</h1>
		<p class="lead">
			{pickText(
				prefs.locale,
				'Expand Akshar open Nepali vocabulary with everyday, colloquial, formal, mixed, or geography words - complete with alternative spellings, part of speech, and natural usage examples.',
				'अक्षरको खुला नेपाली शब्दकोषमा दैनिक, बोलिचाली, औपचारिक, मिश्रित वा स्थाननाम शब्दहरू थप्नुहोस् - वैकल्पिक हिज्जे, शब्द वर्ग र प्रयोग उदाहरण सहित।'
			)}
		</p>
	</div>
</section>

<section class="container stack-md" style="max-width: 820px;">
	<LabQuickNav active="dictionary" />

	<form class="card stack-md" onsubmit={handleSubmit}>
		{#if successId}
			<div class="callout callout-forest" role="status">
				<strong>
					{pickText(prefs.locale, 'Dictionary entry recorded!', 'शब्दकोष प्रविष्टि दर्ता भयो!')}
				</strong>
				ID: <code>{successId}</code> (status: <strong>pending</strong>).
				<a href="/lab/verify">
					{pickText(prefs.locale, 'View in verification queue ->', 'प्रमाणीकरण लाममा हेर्नुहोस् ->')}
				</a>
			</div>
		{/if}

		{#if errors.length > 0}
			<div class="callout callout-crimson" role="alert">
				<strong>{pickText(prefs.locale, 'Submission blocked:', 'योगदान रोकियो:')}</strong>
				<ul style="margin: 0.4rem 0 0; padding-left: 1.2rem;">
					{#each errors as err (err)}
						<li>{err}</li>
					{/each}
				</ul>
			</div>
		{/if}

		<div class="grid-2">
			<div class="form-field">
				<label for="dict-word">
					{pickText(prefs.locale, 'Nepali Word (Devanagari) *', 'नेपाली शब्द (देवनागरी) *')}
				</label>
				<input
					id="dict-word"
					bind:this={wordInputEl}
					type="text"
					class="deva"
					bind:value={devanagariText}
					onfocus={() => (activeDevaTarget = 'word')}
					placeholder="e.g. सजिलो, भन्ज्याङ, काठमाडौँ"
					required
					maxlength="80"
				/>
			</div>

			<div class="form-field">
				<label for="dict-roman">
					{pickText(prefs.locale, 'Common Romanization (Optional)', 'सामान्य रोमनाइज्ड हिज्जे (ऐच्छिक)')}
				</label>
				<input
					id="dict-roman"
					type="text"
					bind:value={romanizedInput}
					placeholder="e.g. sajilo, bhanjyang, kathmandu"
					maxlength="80"
				/>
			</div>
		</div>

		<DevanagariHelperStrip
			defaultOpen={true}
			targetLabel={activeDevaTarget === 'example'
				? pickText(prefs.locale, 'Inserts into Usage Example', 'प्रयोग उदाहरणमा थपिन्छ')
				: pickText(prefs.locale, 'Inserts into Nepali Word', 'नेपाली शब्दमा थपिन्छ')}
			onInsert={insertDevanagariChar}
		/>

		<AlternativeSpellingsInput
			id="dict-alts"
			label={pickText(
				prefs.locale,
				'Alternative Spellings (Optional)',
				'वैकल्पिक हिज्जेहरू (ऐच्छिक)'
			)}
			hint={pickText(
				prefs.locale,
				'Add accepted Devanagari or Romanized variants (e.g. काठमाडौं, kathmadau, ktm). Press Enter after each item.',
				'स्वीकृत देवनागरी वा रोमनाइज्ड वैकल्पिक रूप थप्नुहोस् (जस्तै: काठमाडौं, kathmadau, ktm)।'
			)}
			placeholder="e.g. काठमाडौं, kathmadau (press Enter)"
			maxItems={10}
			maxLength={80}
			deva={true}
			bind:items={alternativeSpellings}
			bind:draft={altDraft}
		/>

		<div class="grid-2">
			<div class="form-field">
				<label for="dict-pos">
					{pickText(prefs.locale, 'Part of Speech (Optional)', 'शब्द वर्ग (ऐच्छिक)')}
				</label>
				<select id="dict-pos" bind:value={partOfSpeech}>
					{#each PART_OF_SPEECH_OPTIONS as opt (opt.value)}
						<option value={opt.value}>
							{opt.value
								? `${opt.labelEn} (${opt.labelNe})`
								: pickText(prefs.locale, opt.labelEn, opt.labelNe)}
						</option>
					{/each}
				</select>
			</div>

			<div class="form-field">
				<label for="dict-domain">
					{pickText(prefs.locale, 'Domain / Register', 'क्षेत्र / शैली')}
				</label>
				<select id="dict-domain" bind:value={domainTag}>
					{#each LAB_DOMAIN_OPTIONS as opt (opt.value)}
						<option value={opt.value}>{opt.labelEn} ({opt.labelNe})</option>
					{/each}
				</select>
				<span class="form-hint">
					{pickText(prefs.locale, activeDomainMeta.hintEn, activeDomainMeta.hintNe)}
				</span>
			</div>
		</div>

		<div class="form-field">
			<label for="dict-meaning">
				{pickText(prefs.locale, 'Short Meaning / Gloss (Optional)', 'छोटो अर्थ (ऐच्छिक)')}
			</label>
			<input
				id="dict-meaning"
				type="text"
				bind:value={meaningText}
				placeholder={pickText(
					prefs.locale,
					'e.g. mountain pass / ridge; easy, convenient',
					'जस्तै: पहाडी भन्ज्याङ; सजिलो वा सहज'
				)}
				maxlength="200"
			/>
			<span class="form-hint">
				{pickText(
					prefs.locale,
					'Write in your own words - never copy excerpts from copyrighted dictionaries.',
					'आफ्नै शब्दमा लेख्नुहोस् - प्रतिलिपि अधिकारयुक्त शब्दकोषबाट कपी नगर्नुहोस्।'
				)}
			</span>
		</div>

		<div class="form-field">
			<label for="dict-example">
				{pickText(prefs.locale, 'Usage Example Sentence (Optional)', 'प्रयोग उदाहरण वाक्य (ऐच्छिक)')}
			</label>
			<textarea
				id="dict-example"
				bind:this={exampleInputEl}
				rows="2"
				class="deva"
				bind:value={usageExample}
				onfocus={() => (activeDevaTarget = 'example')}
				placeholder="e.g. यो किबोर्ड चलाउन धेरै सजिलो छ।"
				maxlength="320"
			></textarea>
		</div>

		<div class="form-field">
			<label for="dict-note">
				{pickText(prefs.locale, 'Editorial / Spelling Note (Optional)', 'सम्पादकीय / हिज्जे टिप्पणी (ऐच्छिक)')}
			</label>
			<textarea
				id="dict-note"
				rows="2"
				bind:value={contextNote}
				placeholder={pickText(
					prefs.locale,
					'Optional: spelling preference, regional usage, or pronunciation tip.',
					'ऐच्छिक: ह्रस्व/दीर्घ, स्थानीय प्रयोग वा हिज्जेबारे छोटो टिप्पणी।'
				)}
				maxlength="400"
			></textarea>
		</div>

		<div class="grid-2">
			<div class="form-field">
				<label for="dict-handle">
					{pickText(
						prefs.locale,
						'Your Name / Nickname (Optional - No Account Needed)',
						'तपाईंको नाम / उपनाम (ऐच्छिक - खाता चाहिँदैन)'
					)}
				</label>
				<input
					id="dict-handle"
					type="text"
					bind:value={contributorHandle}
					disabled={isAnonymous}
					placeholder={pickText(
						prefs.locale,
						'Optional nickname (leave blank if you prefer)',
						'ऐच्छिक उपनाम (चाहेमा खाली छाड्नुहोस्)'
					)}
					maxlength="39"
				/>
			</div>
			<div class="form-field" style="justify-content: flex-end;">
				<label class="checkbox-row">
					<input type="checkbox" bind:checked={isAnonymous} />
					<span>
						{pickText(prefs.locale, 'Submit anonymously', 'अज्ञात रूपमा पठाउनुहोस्')}
					</span>
				</label>
			</div>
		</div>

		<div class="callout callout-forest stack-sm" style="font-size: 0.88rem;">
			<strong>
				{pickText(
					prefs.locale,
					'Informed Consent - Open CC0-1.0 Dataset & Zero Private Telemetry',
					'सुसूचित सहमति - खुला CC0-1.0 डाटासेट र शून्य गोप्य टेलिमेट्री'
				)}
			</strong>
			<p style="margin: 0;">
				{pickText(
					prefs.locale,
					'Verified dictionary entries are redistributed openly under CC0-1.0 (No Rights Reserved) so offline Nepali keyboards and NLP tools can ship them freely. Akshar collects zero private keyboard telemetry and only stores what you explicitly submit below.',
					'प्रमाणित शब्दकोष प्रविष्टिहरू CC0-1.0 (खुला सार्वजनिक डोमेन) अन्तर्गत वितरण गरिन्छन् ताकि अफलाइन नेपाली किबोर्ड र NLP उपकरणहरूले निःशुल्क प्रयोग गर्न सकून्। अक्षरले कुनै गोप्य टेलिमेट्री संकलन गर्दैन।'
				)}
			</p>
		</div>

		<label class="checkbox-row">
			<input
				type="checkbox"
				bind:checked={cc0Consent}
				onchange={() => writeSessionConsent(CC0_CONSENT_KEY, cc0Consent)}
				required
			/>
			<span>
				<strong>
					{pickText(
						prefs.locale,
						'CC0-1.0 Public Domain Consent (Required):',
						'CC0-1.0 सार्वजनिक डोमेन सहमति (अनिवार्य):'
					)}
				</strong>
				{pickText(
					prefs.locale,
					' I confirm this entry contains no personal data or copyrighted dictionary excerpts and voluntarily dedicate it under CC0-1.0 for public redistribution in Akshar Corpus.',
					' म पुष्टि गर्दछु कि यस प्रविष्टिमा कुनै व्यक्तिगत विवरण वा प्रतिलिपि अधिकारयुक्त अंश छैन र म यसलाई अक्षर कोषमा खुला पुनर्वितरणका लागि स्वेच्छाले CC0-1.0 अन्तर्गत समर्पण गर्दछु।'
				)}
			</span>
		</label>

		<TurnstileWidget
			siteKey={data.siteConfig.turnstileSiteKey}
			onToken={(token) => (turnstileToken = token)}
			resetKey={turnstileResetKey}
		/>

		<div class="row-wrap" style="justify-content: space-between;">
			<a href="/lab" class="btn btn-ghost">
				{pickText(prefs.locale, '<- Back to Lab', '<- ल्याबमा फर्कनुहोस्')}
			</a>
			<button type="submit" class="btn btn-primary" disabled={submitting}>
				{submitting
					? pickText(prefs.locale, 'Submitting...', 'पठाउँदैछ...')
					: pickText(prefs.locale, 'Submit Dictionary Word', 'नेपाली शब्द पठाउनुहोस्')}
			</button>
		</div>
	</form>
</section>
