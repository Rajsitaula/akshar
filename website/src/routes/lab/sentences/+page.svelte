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
	import { LAB_DOMAIN_OPTIONS } from '$lib/labTaxonomy';
	import { usePreferences } from '$lib/preferences.svelte';

	interface Props {
		data: PageData;
	}

	let { data }: Props = $props();
	const prefs = usePreferences();

	let romanizedInput = $state('');
	let devanagariText = $state('');
	let alternativeSpellings = $state<string[]>([]);
	let altDraft = $state('');
	let sentenceTag = $state<SentenceTag>('everyday');
	let contextNote = $state('');
	let contributorHandle = $state('');
	let isAnonymous = $state(false);
	let cc0Consent = $state(false);
	onMount(() => {
		cc0Consent = readSessionConsent(CC0_CONSENT_KEY);
	});
	let turnstileToken = $state('');
	let turnstileResetKey = $state(0);

	let devaTextareaEl = $state<HTMLTextAreaElement | null>(null);

	let submitting = $state(false);
	let errors = $state<string[]>([]);
	let successId = $state<string | null>(null);

	const activeDomainMeta = $derived(
		LAB_DOMAIN_OPTIONS.find((opt) => opt.value === sentenceTag) ?? LAB_DOMAIN_OPTIONS[0]
	);

	async function insertDevanagariChar(char: string) {
		const { value, nextCaret } = insertTextAtCursor(devaTextareaEl, devanagariText, char);
		devanagariText = value;
		await tick();
		if (devaTextareaEl) {
			devaTextareaEl.focus();
			devaTextareaEl.setSelectionRange(nextCaret, nextCaret);
		}
	}

	async function handleSubmit(event: SubmitEvent) {
		event.preventDefault();
		errors = [];
		successId = null;
		submitting = true;

		const mergedAlts = mergeAlternativeSpellings(alternativeSpellings, altDraft, 8, 400);
		alternativeSpellings = mergedAlts;
		altDraft = '';

		try {
			const res = await fetch('/api/contributions', {
				method: 'POST',
				headers: { 'Content-Type': 'application/json' },
				body: JSON.stringify({
					kind: 'sentence',
					romanizedInput,
					devanagariText,
					alternativeSpellings: mergedAlts,
					sentenceTag,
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
				errors = payload.errors ?? ['Unable to submit sentence pair.'];
			} else {
				successId = payload.contribution?.id ?? 'submitted';
				romanizedInput = '';
				devanagariText = '';
				alternativeSpellings = [];
				altDraft = '';
				contextNote = '';
			}
		} catch {
			errors = ['Network error while submitting sentence pair.'];
		} finally {
			submitting = false;
			turnstileResetKey += 1;
		}
	}
</script>

<svelte:head>
	<title>Submit Nepali Sentence · Akshar Lab</title>
</svelte:head>

<section class="page-header">
	<div class="container">
		<span class="eyebrow">
			{pickText(prefs.locale, 'Akshar Lab · Parallel Sentences', 'अक्षर ल्याब · समानान्तर वाक्यहरू')}
		</span>
		<h1>
			{pickText(
				prefs.locale,
				'Contribute a Natural Nepali Sentence',
				'प्राकृतिक नेपाली वाक्य योगदान गर्नुहोस्'
			)}
		</h1>
		<p class="lead">
			{pickText(
				prefs.locale,
				'Parallel Romanized + Devanagari sentences power contextual bigram disambiguation, Nepali-English code-switching, and honest Akshar Benchmark evaluation suites. Always write generic, synthetic examples - never private chats.',
				'रोमनाइज्ड र देवनागरी समानान्तर वाक्यहरूले सन्दर्भ अनुमान, मिश्रित नेपाली-अङ्ग्रेजी र अक्षर बेन्चमार्क मूल्याङ्कनलाई बलियो बनाउँछन्। कृपया सधैं सामान्य र काल्पनिक उदाहरण मात्र लेख्नुहोस् - निजी कुराकानी कहिल्यै नपठाउनुहोस्।'
			)}
		</p>
	</div>
</section>

<section class="container stack-md" style="max-width: 820px;">
	<LabQuickNav active="sentences" />

	<form class="card stack-md" onsubmit={handleSubmit}>
		{#if successId}
			<div class="callout callout-forest" role="status">
				<strong>
					{pickText(prefs.locale, 'Sentence submitted!', 'वाक्य दर्ता भयो!')}
				</strong>
				ID: <code>{successId}</code> (status: <strong>pending</strong>).
				<a href="/lab/verify">
					{pickText(prefs.locale, 'Help verify pending entries ->', 'प्रमाणीकरण लाम हेर्नुहोस् ->')}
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

		<div class="form-field">
			<label for="sent-roman">
				{pickText(prefs.locale, 'Natural Romanized Sentence *', 'प्राकृतिक रोमनाइज्ड वाक्य *')}
			</label>
			<textarea
				id="sent-roman"
				rows="3"
				bind:value={romanizedInput}
				placeholder="e.g. aaja office jaana ali dhila hunchha"
				required
				maxlength="400"
			></textarea>
			<span class="form-hint">
				{pickText(
					prefs.locale,
					'Write how Nepali speakers naturally type in Romanized Latin (जसरी सामान्यतया रोमनमा टाइप गरिन्छ).',
					'नेपाली प्रयोगकर्ताले दैनिक रोमनाइज्डमा जसरी टाइप गर्छन्, त्यसैगरी लेख्नुहोस्।'
				)}
			</span>
		</div>

		<div class="form-field">
			<label for="sent-deva">
				{pickText(prefs.locale, 'Nepali Devanagari Equivalent *', 'नेपाली देवनागरी रूप *')}
			</label>
			<textarea
				id="sent-deva"
				bind:this={devaTextareaEl}
				rows="3"
				class="deva"
				bind:value={devanagariText}
				placeholder="e.g. आज office जान अलि ढिला हुन्छ"
				required
				maxlength="500"
			></textarea>
			<span class="form-hint">
				{pickText(
					prefs.locale,
					'For mixed Nepali-English sentences, keep naturally English words (like office, meeting) in Latin.',
					'मिश्रित नेपाली-अङ्ग्रेजी वाक्यमा अङ्ग्रेजी शब्द (जस्तै office, meeting) अङ्ग्रेजीमै राख्नुहोस्।'
				)}
			</span>
		</div>

		<DevanagariHelperStrip
			defaultOpen={true}
			targetLabel={pickText(
				prefs.locale,
				'Inserts into Devanagari sentence',
				'देवनागरी वाक्यमा थपिन्छ'
			)}
			onInsert={insertDevanagariChar}
		/>

		<AlternativeSpellingsInput
			id="sent-alts"
			label={pickText(
				prefs.locale,
				'Alternative Romanized Spellings / Chat Variants (Optional)',
				'वैकल्पिक रोमनाइज्ड वा च्याट हिज्जे (ऐच्छिक)'
			)}
			hint={pickText(
				prefs.locale,
				'Optional chat-style Romanized versions of the same sentence (e.g. aaja office jana ali dhila hunxa). Press Enter to add.',
				'एउटै वाक्यको अर्को च्याट रोमनाइज्ड रूप थप्न सक्नुहुन्छ (जस्तै: aaja office jana ali dhila hunxa)।'
			)}
			placeholder="e.g. aaja office jana ali dhila hunxa (press Enter)"
			maxItems={8}
			maxLength={400}
			bind:items={alternativeSpellings}
			bind:draft={altDraft}
		/>

		<div class="form-field">
			<label for="sent-tag">
				{pickText(prefs.locale, 'Domain / Style Selector *', 'क्षेत्र / शैली छान्नुहोस् *')}
			</label>
			<select id="sent-tag" bind:value={sentenceTag}>
				{#each LAB_DOMAIN_OPTIONS as opt (opt.value)}
					<option value={opt.value}>{opt.labelEn} ({opt.labelNe})</option>
				{/each}
			</select>
			<span class="form-hint">
				{pickText(prefs.locale, activeDomainMeta.hintEn, activeDomainMeta.hintNe)}
			</span>
		</div>

		<div class="form-field">
			<label for="sent-note">
				{pickText(prefs.locale, 'Context Note (Optional)', 'सन्दर्भ टिप्पणी (ऐच्छिक)')}
			</label>
			<input
				id="sent-note"
				type="text"
				bind:value={contextNote}
				placeholder={pickText(
					prefs.locale,
					'Optional context note (generic example sentences only - never private chats).',
					'ऐच्छिक सन्दर्भ टिप्पणी (सामान्य उदाहरण मात्र - निजी कुराकानी कहिल्यै नपठाउनुहोस्)।'
				)}
				maxlength="400"
			/>
		</div>

		<div class="grid-2">
			<div class="form-field">
				<label for="sent-handle">
					{pickText(
						prefs.locale,
						'Your Name / Nickname (Optional - No Account Needed)',
						'तपाईंको नाम / उपनाम (ऐच्छिक - खाता चाहिँदैन)'
					)}
				</label>
				<input
					id="sent-handle"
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
					'Akshar has zero hidden telemetry and never collects private user messages. Sentences you explicitly contribute here go through PII screening and peer verification before public redistribution under CC0-1.0 in Akshar Corpus and Akshar Benchmark.',
					'अक्षरमा कुनै गोप्य टेलिमेट्री छैन र निजी सन्देश कहिल्यै संकलन गरिँदैन। यहाँ स्वेच्छाले पठाइएका वाक्यहरू व्यक्तिगत विवरण जाँच र सामुदायिक प्रमाणीकरणपछि CC0-1.0 अन्तर्गत अक्षर कोष र बेन्चमार्कमा खुला रूपमा वितरण गरिन्छन्।'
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
					' I confirm this sentence is original/synthetic, contains zero private messages or PII, and I voluntarily dedicate it under CC0-1.0 for open redistribution in Akshar Corpus and Akshar Benchmark.',
					' म पुष्टि गर्दछु कि यो वाक्य मौलिक/काल्पनिक हो, यसमा निजी सन्देश वा व्यक्तिगत विवरण छैन, र म यसलाई अक्षर कोष तथा बेन्चमार्कमा खुला पुनर्वितरणका लागि स्वेच्छाले CC0-1.0 अन्तर्गत समर्पण गर्दछु।'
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
					: pickText(prefs.locale, 'Submit Sentence Pair', 'नेपाली वाक्य पठाउनुहोस्')}
			</button>
		</div>
	</form>
</section>
