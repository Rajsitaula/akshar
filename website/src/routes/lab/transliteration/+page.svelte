<!--
  Copyright (C) 2026 The Akshar Contributors
  Licensed under the Apache License, Version 2.0
-->
<script lang="ts">
	import { onMount, tick, untrack } from 'svelte';
	import { page } from '$app/state';
	import type { PageData } from './$types';
	import {
		CC0_CONSENT_KEY,
		readSessionConsent,
		writeSessionConsent
	} from '$lib/client/sessionConsent';
	import AlternativeSpellingsInput from '$lib/components/AlternativeSpellingsInput.svelte';
	import DevanagariHelperStrip from '$lib/components/DevanagariHelperStrip.svelte';
	import LabQuickNav from '$lib/components/LabQuickNav.svelte';
	import TurnstileWidget from '$lib/components/TurnstileWidget.svelte';
	import { insertTextAtCursor, mergeAlternativeSpellings } from '$lib/formHelpers';
	import { pickText } from '$lib/i18n';
	import { parsePlaygroundReportParams } from '$lib/playgroundReport';
	import { usePreferences } from '$lib/preferences.svelte';

	interface Props {
		data: PageData;
	}

	let { data }: Props = $props();
	const prefs = usePreferences();

	const initialReport = untrack(() => parsePlaygroundReportParams(page.url.searchParams));
	const isReportMode = $derived(
		initialReport.fromPlayground || page.url.searchParams.get('mode') === 'report'
	);

	let romanizedInput = $state(initialReport.romanized);
	let devanagariText = $state(initialReport.legacySuggested);
	let alternativeSpellings = $state<string[]>([]);
	let altDraft = $state('');
	let contextNote = $state(initialReport.initialContextNote);
	let contributorHandle = $state('');
	let isAnonymous = $state(false);
	let cc0Consent = $state(false);
	onMount(() => {
		cc0Consent = readSessionConsent(CC0_CONSENT_KEY);
	});
	let turnstileToken = $state('');
	let turnstileResetKey = $state(0);

	let devaInputEl = $state<HTMLInputElement | null>(null);

	let submitting = $state(false);
	let errors = $state<string[]>([]);
	let successId = $state<string | null>(null);

	async function insertDevanagariChar(char: string) {
		const { value, nextCaret } = insertTextAtCursor(devaInputEl, devanagariText, char);
		devanagariText = value;
		await tick();
		if (devaInputEl) {
			devaInputEl.focus();
			devaInputEl.setSelectionRange(nextCaret, nextCaret);
		}
	}

	async function copyObservedToEditor() {
		if (!initialReport.observed) return;
		devanagariText = initialReport.observed;
		await tick();
		devaInputEl?.focus();
	}

	async function handleSubmit(event: SubmitEvent) {
		event.preventDefault();
		errors = [];
		successId = null;
		submitting = true;

		const mergedAlts = mergeAlternativeSpellings(alternativeSpellings, altDraft, 12, 80);
		alternativeSpellings = mergedAlts;
		altDraft = '';

		try {
			const res = await fetch('/api/contributions', {
				method: 'POST',
				headers: { 'Content-Type': 'application/json' },
				body: JSON.stringify({
					kind: 'transliteration',
					romanizedInput,
					devanagariText,
					alternativeSpellings: mergedAlts,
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
				errors = payload.errors ?? ['Unable to submit contribution. Please review your inputs.'];
			} else {
				successId = payload.contribution?.id ?? 'submitted';
				romanizedInput = '';
				devanagariText = '';
				alternativeSpellings = [];
				altDraft = '';
				contextNote = '';
			}
		} catch {
			errors = ['Network error while submitting contribution. Please try again.'];
		} finally {
			submitting = false;
			turnstileResetKey += 1;
		}
	}
</script>

<svelte:head>
	<title>Submit Transliteration · Akshar Lab</title>
</svelte:head>

<section class="page-header">
	<div class="container">
		<span class="eyebrow">
			{pickText(
				prefs.locale,
				'Akshar Lab · Transliteration Mapping',
				'अक्षर ल्याब · रोमनाइज्ड जोडी योगदान'
			)}
		</span>
		<h1>
			{isReportMode
				? pickText(
						prefs.locale,
						'Report a Wrong Transliteration',
						'गलत रोमनाइज्ड नतिजा रिपोर्ट गर्नुहोस्'
					)
				: pickText(
						prefs.locale,
						'Contribute Romanized -> Nepali Pair',
						'रोमनाइज्ड -> नेपाली जोडी योगदान गर्नुहोस्'
					)}
		</h1>
		<p class="lead">
			{isReportMode
				? pickText(
						prefs.locale,
						'Enter the Romanized spelling you typed and the correct Nepali Devanagari word it should produce. No GitHub account or Nepali keyboard required.',
						'तपाईंले अङ्ग्रेजीमा टाइप गरेको रोमनाइज्ड हिज्जे र त्यसको सही नेपाली देवनागरी रूप लेख्नुहोस्। कुनै GitHub खाता वा नेपाली किबोर्ड चाहिँदैन।'
					)
				: pickText(
						prefs.locale,
						'Help Akshar learn everyday Nepali chat spellings, suffixes, and local variants (for example, chha / cha / xa -> छ). No account or Nepali keyboard required.',
						'अक्षरलाई दैनिक नेपाली च्याट हिज्जे, विभक्ति र स्थानीय रूपहरू सिक्न सहयोग गर्नुहोस् (जस्तै: chha / cha / xa -> छ)। कुनै खाता वा नेपाली किबोर्ड नभए पनि तलको देवनागरी सहयोगी प्रयोग गर्न सकिन्छ।'
					)}
		</p>
	</div>
</section>

<section class="container stack-md" style="max-width: 820px;">
	<LabQuickNav active="transliteration" />

	<form class="card stack-md" onsubmit={handleSubmit}>
		{#if !initialReport.fromPlayground && isReportMode && !successId}
			<div class="callout callout-amber stack-sm" role="note">
				<strong>
					{pickText(
						prefs.locale,
						'Quick Wrong-Transliteration Report',
						'द्रुत गलत-रूपान्तरण रिपोर्ट'
					)}
				</strong>
				<p style="margin: 0; font-size: 0.9rem;">
					{pickText(
						prefs.locale,
						'Type the Romanized word you entered, write the correct Nepali word beside it, and optionally mention what Akshar showed in the note box below. Want to test it live first?',
						'तपाईंले टाइप गरेको रोमनाइज्ड शब्द र सही नेपाली रूप तल लेख्नुहोस्, अनि चाहेमा अक्षरले देखाएको गलत नतिजा टिप्पणीमा उल्लेख गर्नुहोस्।'
					)}
					<a href="/playground">
						{pickText(prefs.locale, 'Open Playground ->', 'प्रयोगशालामा जाँच्नुहोस् ->')}
					</a>
				</p>
			</div>
		{/if}
		{#if initialReport.fromPlayground && !successId}
			<div class="callout callout-amber stack-sm" role="note">
				<div class="row-wrap" style="justify-content: space-between;">
					<strong>
						{pickText(
							prefs.locale,
							'Pre-filled from Playground - Human Review Required',
							'प्रयोगशालाबाट पूर्व-भरिएको - कृपया जाँच गरेर सही देवनागरी लेख्नुहोस्'
						)}
					</strong>
					<span class="badge badge-amber">
						{pickText(prefs.locale, 'Not yet submitted', 'अहिलेसम्म पठाइएको छैन')}
					</span>
				</div>
				<div class="prefill-grid">
					<div>
						<span class="form-hint">{pickText(prefs.locale, 'Romanized:', 'रोमनाइज्ड:')}</span>
						<code>{initialReport.romanized}</code>
					</div>
					{#if initialReport.observed}
						<div>
							<span class="form-hint">
								{pickText(prefs.locale, 'Observed output:', 'देखिएको नतिजा:')}
							</span>
							<span class="deva" style="font-weight: 700;">{initialReport.observed}</span>
						</div>
					{/if}
				</div>
				{#if initialReport.context}
					<div class="form-hint">
						<strong>{pickText(prefs.locale, 'Context sentence:', 'सन्दर्भ वाक्य:')}</strong>
						{initialReport.context}
					</div>
				{/if}
				<div class="row-wrap" style="justify-content: space-between;">
					<span class="form-hint">
						{pickText(
							prefs.locale,
							'Please enter the correct Nepali Devanagari spelling below and accept CC0-1.0 consent to submit.',
							'कृपया तल सही नेपाली देवनागरी हिज्जे लेख्नुहोस् र पठाउन CC0-1.0 सहमति दिनुहोस्।'
						)}
					</span>
					{#if initialReport.observed && !devanagariText}
						<button type="button" class="btn btn-sm btn-secondary" onclick={copyObservedToEditor}>
							{pickText(prefs.locale, 'Copy observed to edit', 'सच्याउन देखिएको पाठ कपी गर्नुहोस्')}
						</button>
					{/if}
				</div>
			</div>
		{/if}

		{#if successId}
			<div class="callout callout-forest" role="status">
				<strong>{pickText(prefs.locale, 'Thank you!', 'धन्यवाद!')}</strong>
				{pickText(
					prefs.locale,
					` Your transliteration entry (${successId}) entered the pending verification queue.`,
					` तपाईंको रोमनाइज्ड जोडी (${successId}) प्रमाणीकरण लाममा दर्ता भयो।`
				)}
				<a href="/lab/verify">
					{pickText(prefs.locale, 'Review pending submissions ->', 'प्रमाणीकरण लाम हेर्नुहोस् ->')}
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
				<label for="tr-roman">
					{pickText(prefs.locale, 'Primary Romanized Input *', 'मुख्य रोमनाइज्ड इनपुट *')}
				</label>
				<input
					id="tr-roman"
					type="text"
					bind:value={romanizedInput}
					placeholder="e.g. chha, hunchha, kathmanduko"
					required
					maxlength="80"
				/>
				<span class="form-hint">
					{pickText(
						prefs.locale,
						'Latin spelling as typed on a QWERTY keyboard (रोमनाइज्ड हिज्जे).',
						'सामान्य अङ्ग्रेजी किबोर्डमा टाइप गरिने रोमनाइज्ड हिज्जे।'
					)}
				</span>
			</div>

			<div class="form-field">
				<label for="tr-deva">
					{pickText(
						prefs.locale,
						'Correct Nepali Devanagari Equivalent *',
						'सही नेपाली देवनागरी रूप *'
					)}
				</label>
				<input
					id="tr-deva"
					bind:this={devaInputEl}
					type="text"
					class="deva"
					bind:value={devanagariText}
					placeholder="e.g. छ, हुन्छ, काठमाडौँको"
					required
					maxlength="120"
				/>
				<span class="form-hint">
					{pickText(
						prefs.locale,
						'Saved automatically as clean standard Nepali Unicode.',
						'स्वतः शुद्ध मानक नेपाली युनिकोडमा सुरक्षित हुन्छ।'
					)}
				</span>
			</div>
		</div>

		<DevanagariHelperStrip
			defaultOpen={true}
			targetLabel={pickText(
				prefs.locale,
				'Inserts into Devanagari field',
				'देवनागरी बक्समा थपिन्छ'
			)}
			onInsert={insertDevanagariChar}
		/>

		<AlternativeSpellingsInput
			id="tr-alts"
			label={pickText(
				prefs.locale,
				'Alternative Romanized Spellings (Optional)',
				'वैकल्पिक रोमनाइज्ड हिज्जेहरू (ऐच्छिक)'
			)}
			hint={pickText(
				prefs.locale,
				'Type each chat or regional variant and press Enter or comma (e.g. cha, xa for छ). Up to 12 variants.',
				'प्रत्येक वैकल्पिक हिज्जे लेखेर Enter वा कमा थिच्नुहोस् (जस्तै छ को लागि cha, xa)। बढीमा १२ वटा।'
			)}
			placeholder="e.g. cha, xa, chaa (press Enter to add chip)"
			maxItems={12}
			maxLength={80}
			bind:items={alternativeSpellings}
			bind:draft={altDraft}
		/>

		<div class="form-field">
			<label for="tr-note">
				{pickText(
					prefs.locale,
					'Context / Usage Note (Optional)',
					'सन्दर्भ वा प्रयोग टिप्पणी (ऐच्छिक)'
				)}
			</label>
			<textarea
				id="tr-note"
				rows="3"
				bind:value={contextNote}
				placeholder={pickText(
					prefs.locale,
					'Optional: example sentence, what Akshar showed instead, or local usage (never include personal info).',
					'ऐच्छिक: प्रयोग वाक्य, अक्षरले देखाएको गलत रूप वा स्थानीय चलन (व्यक्तिगत विवरण कहिल्यै नराख्नुहोस्)।'
				)}
				maxlength="400"
			></textarea>
		</div>

		<div class="grid-2">
			<div class="form-field">
				<label for="tr-handle">
					{pickText(
						prefs.locale,
						'Your Name / Nickname (Optional - No Account Needed)',
						'तपाईंको नाम / उपनाम (ऐच्छिक - खाता चाहिँदैन)'
					)}
				</label>
				<input
					id="tr-handle"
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
				<span class="form-hint">
					{pickText(
						prefs.locale,
						'Only used to credit verified entries on the community contributors page.',
						'राखिएमा प्रमाणित योगदानकर्ता सूचीमा मात्र देखाइन्छ।'
					)}
				</span>
			</div>

			<div class="form-field" style="justify-content: flex-end;">
				<label class="checkbox-row">
					<input type="checkbox" bind:checked={isAnonymous} />
					<span>
						{pickText(
							prefs.locale,
							'Submit anonymously (do not attach a public handle)',
							'अज्ञात रूपमा पठाउनुहोस् (सार्वजनिक नाम नजोड्नुहोस्)'
						)}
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
					'Akshar never collects private keyboard keystrokes or background telemetry. Only the linguistic entry you explicitly submit here is reviewed by community peers and, once verified, redistributed openly under CC0-1.0 (Public Domain) in Akshar Corpus and offline Akshar Engine lexicons.',
					'अक्षरले कहिल्यै गोप्य किबोर्ड टाइपिङ वा पृष्ठभूमि टेलिमेट्री संकलन गर्दैन। तपाईंले स्वेच्छाले यहाँ पठाउनुभएको भाषिक जोडी मात्र सामुदायिक प्रमाणीकरणपछि CC0-1.0 (सार्वजनिक डोमेन) अन्तर्गत अक्षर कोष र अफलाइन इन्जिनमा खुला रूपमा वितरण गरिन्छ।'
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
					' I confirm this linguistic entry contains no personal or private data, is my original or public linguistic knowledge, and I voluntarily dedicate it under CC0-1.0 for open redistribution in Akshar Corpus and Akshar Engine.',
					' म पुष्टि गर्दछु कि यस योगदानमा कुनै व्यक्तिगत वा गोप्य विवरण छैन र म यसलाई अक्षर कोष तथा अफलाइन इन्जिनमा खुला पुनर्वितरणका लागि स्वेच्छाले CC0-1.0 अन्तर्गत समर्पण गर्दछु।'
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
					: pickText(prefs.locale, 'Submit Transliteration Pair', 'रोमनाइज्ड जोडी पठाउनुहोस्')}
			</button>
		</div>
	</form>
</section>

<style>
	.prefill-grid {
		display: flex;
		flex-wrap: wrap;
		gap: 1rem;
		align-items: center;
	}
</style>
