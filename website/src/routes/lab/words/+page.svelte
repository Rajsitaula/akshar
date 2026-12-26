<!--
  Copyright (C) 2026 The Akshar Contributors
  Licensed under the Apache License, Version 2.0
-->
<script lang="ts">
	import { onMount, tick, untrack } from 'svelte';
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
	import type { PublicVocabItem } from '$lib/server/vocabTypes';
	import {
		REGION_OPTIONS,
		VOCAB_TASKS,
		choiceSpec,
		regionLabel,
		taskSpec,
		type ChoiceSpec,
		type VocabTask
	} from '$lib/vocabTaxonomy';

	interface Props {
		data: PageData;
	}

	let { data }: Props = $props();
	const prefs = usePreferences();
	const t = (en: string, ne: string) => pickText(prefs.locale, en, ne);

	let items = $state<PublicVocabItem[]>(untrack(() => data.review.items));
	let total = $state(untrack(() => data.review.total));
	let taskFilter = $state<VocabTask | ''>('');
	let view = $state<'open' | 'validated'>('open');
	let includeOffensive = $state(false);
	let cc0Consent = $state(false);
	onMount(() => {
		cc0Consent = readSessionConsent(CC0_CONSENT_KEY);
	});
	let turnstileToken = $state('');
	let turnstileResetKey = $state(0);
	let feedback = $state<{ ok: boolean; text: string } | null>(null);
	let busy = $state(false);

	// The answer that is waiting for a corrected form or a region.
	let open = $state<{ id: string; spec: ChoiceSpec } | null>(null);
	let typed = $state('');
	let typedEl = $state<HTMLInputElement | null>(null);
	let offensive = $state<Record<string, boolean>>({});
	let comments = $state<Record<string, string>>({});
	let reporting = $state<string | null>(null);
	let reportReason = $state('spam');

	async function refresh() {
		busy = true;
		try {
			const params = new URLSearchParams({ view, limit: '10' });
			if (taskFilter) params.set('task', taskFilter);
			if (includeOffensive) params.set('offensive', '1');
			const res = await fetch(`/api/vocabulary?${params}`);
			const payload = await res.json();
			if (payload.ok) {
				items = payload.items;
				total = payload.total;
			}
		} finally {
			busy = false;
		}
	}

	async function post(url: string, body: Record<string, unknown>): Promise<string | null> {
		try {
			const res = await fetch(url, {
				method: 'POST',
				headers: { 'Content-Type': 'application/json' },
				body: JSON.stringify(body)
			});
			const payload = (await res.json()) as { ok: boolean; errors?: string[] };
			return res.ok && payload.ok ? null : (payload.errors ?? ['Request failed.']).join(' ');
		} catch {
			return t('Network error.', 'सञ्जाल त्रुटि।');
		}
	}

	async function send(item: PublicVocabItem, spec: ChoiceSpec, value: string | null = null) {
		feedback = null;
		if (!cc0Consent) {
			feedback = { ok: false, text: t('Tick the CC0 consent box first.', 'पहिले CC0 सहमति बाकसमा चिन्ह लगाउनुहोस्।') };
			return;
		}
		busy = true;
		const error = await post(`/api/vocabulary/${encodeURIComponent(item.id)}/vote`, {
			choice: spec.choice,
			value,
			offensive: offensive[item.id] === true,
			comment: comments[item.id] ?? '',
			cc0Consent,
			turnstileToken
		});
		turnstileResetKey += 1;
		busy = false;
		if (error) {
			feedback = { ok: false, text: error };
			return;
		}
		feedback = { ok: true, text: t('Answer recorded. Thank you.', 'तपाईंको उत्तर दर्ता भयो। धन्यवाद।') };
		open = null;
		typed = '';
		items = items.filter((i) => i.id !== item.id);
		total -= 1;
		if (items.length === 0) await refresh();
	}

	async function pick(item: PublicVocabItem, spec: ChoiceSpec) {
		if (spec.value === 'none') return send(item, spec);
		open = { id: item.id, spec };
		typed = '';
		await tick();
		typedEl?.focus();
	}

	async function insertChar(char: string) {
		const { value, nextCaret } = insertTextAtCursor(typedEl, typed, char);
		typed = value;
		await tick();
		typedEl?.focus();
		typedEl?.setSelectionRange(nextCaret, nextCaret);
	}

	async function sendReport(item: PublicVocabItem) {
		const error = await post(`/api/vocabulary/${encodeURIComponent(item.id)}/report`, {
			reason: reportReason
		});
		feedback = error
			? { ok: false, text: error }
			: { ok: true, text: t('Report sent to the maintainers.', 'रिपोर्ट सम्पादकहरूलाई पठाइयो।') };
		reporting = null;
		if (!error) await refresh();
	}

	/** A pair of words is judged with the same answers, worded for a pair. */
	function label(item: PublicVocabItem, spec: ChoiceSpec): string {
		if (item.unit === 'pair' && spec.choice === 'valid') {
			return t('A natural pair worth suggesting', 'सुझाउन लायक स्वाभाविक जोडी');
		}
		if (item.unit === 'pair' && spec.choice === 'not_a_word') {
			return t('Not a natural pair', 'स्वाभाविक जोडी होइन');
		}
		return t(spec.labelEn, spec.labelNe);
	}

	function question(item: PublicVocabItem): string {
		if (item.unit === 'pair') {
			return t('Do these two words belong together?', 'के यी दुई शब्द सँगै आउँछन्?');
		}
		const spec = taskSpec(item.task);
		return t(spec.questionEn, spec.questionNe);
	}

	function decisionText(item: PublicVocabItem): string {
		if (!item.decision) return '';
		const spec = choiceSpec(item.task, item.decision.choice);
		const value =
			item.decision.value && spec?.value === 'region'
				? regionLabel(item.decision.value, prefs.locale)
				: (item.decision.value ?? '');
		return `${spec ? label(item, spec) : item.decision.choice} ${value}`.trim();
	}
</script>

<svelte:head>
	<title>Check Words · Akshar Lab</title>
</svelte:head>

<section class="page-header">
	<div class="container">
		<span class="eyebrow">{t('Akshar Lab · Word Review', 'अक्षर ल्याब · शब्द समीक्षा')}</span>
		<h1>{t('Check Nepali Words', 'नेपाली शब्द जाँच्नुहोस्')}</h1>
		<p class="lead">
			{t(
				'Answer only what you are sure of: "I do not know" is always a good answer. Three people have to agree, a maintainer signs off anything that would remove or demote a word, and nothing changes the keyboard by itself.',
				'पक्का थाहा भएको मात्र उत्तर दिनुहोस्: "मलाई थाहा छैन" सधैँ राम्रो उत्तर हो। तीन जना सहमत हुनुपर्छ, शब्द हटाउने वा तल पार्ने निर्णयमा सम्पादकको स्वीकृति चाहिन्छ, र किबोर्डमा कुनै कुरा आफैँ बदलिँदैन।'
			)}
		</p>
	</div>
</section>

<section class="container stack-lg" style="max-width: 860px;">
	<LabQuickNav active="words" />

	<div class="card stack-sm">
		<div class="row-wrap" style="justify-content: space-between;">
			<div class="row-wrap">
				<label for="word-task" class="sr-only">{t('Kind of question', 'प्रश्नको प्रकार')}</label>
				<select id="word-task" bind:value={taskFilter} onchange={refresh} style="width: auto;">
					<option value="">{t('All kinds', 'सबै प्रकार')}</option>
					{#each VOCAB_TASKS as spec (spec.task)}
						<option value={spec.task}>{t(spec.labelEn, spec.labelNe)}</option>
					{/each}
				</select>
				<label for="word-view" class="sr-only">{t('Which items', 'कुन प्रविष्टि')}</label>
				<select id="word-view" bind:value={view} onchange={refresh} style="width: auto;">
					<option value="open">{t('Waiting for answers', 'उत्तर पर्खिरहेका')}</option>
					<option value="validated">{t('Validated decisions', 'प्रमाणित निर्णय')}</option>
				</select>
			</div>
			<a href="/lab/words/suggest" class="btn btn-sm btn-primary">
				{t('Report or suggest something', 'रिपोर्ट वा सुझाव दिनुहोस्')}
			</a>
		</div>
		<label class="checkbox-row">
			<input type="checkbox" bind:checked={includeOffensive} onchange={refresh} />
			<span>{t('Also show words marked offensive', 'अपशब्द भनी चिन्ह लगाइएका शब्द पनि देखाउनुहोस्')}</span>
		</label>
		<label class="checkbox-row">
			<input
				type="checkbox"
				bind:checked={cc0Consent}
				onchange={() => writeSessionConsent(CC0_CONSENT_KEY, cc0Consent)}
			/>
			<span>
				<strong>{t('CC0-1.0 Public Domain Consent (Required):', 'CC0-1.0 सार्वजनिक डोमेन सहमति (अनिवार्य):')}</strong>
				{t(
					'I confirm my answers and comments contain no personal data or copyrighted dictionary excerpts and voluntarily dedicate them under CC0-1.0 for public redistribution in Akshar Corpus.',
					'म पुष्टि गर्दछु कि मेरा उत्तर र टिप्पणीमा कुनै व्यक्तिगत विवरण वा प्रतिलिपि अधिकारयुक्त अंश छैन र म तिनलाई अक्षर कोषमा खुला पुनर्वितरणका लागि स्वेच्छाले CC0-1.0 अन्तर्गत समर्पण गर्दछु।'
				)}
			</span>
		</label>
		<TurnstileWidget
			siteKey={data.siteConfig.turnstileSiteKey}
			resetKey={turnstileResetKey}
			onToken={(token) => (turnstileToken = token)}
		/>
	</div>

	{#if feedback}
		<div class={`callout ${feedback.ok ? 'callout-forest' : 'callout-crimson'}`} role="status">
			{feedback.text}
		</div>
	{/if}

	{#if items.length === 0}
		<div class="card">
			{view === 'open'
				? t('Nothing is waiting for your answer right now.', 'अहिले तपाईंको उत्तर पर्खिरहेको केही छैन।')
				: t('No validated decisions yet.', 'अहिलेसम्म कुनै प्रमाणित निर्णय छैन।')}
		</div>
	{:else}
		<p class="form-hint">{total} {t('in this list', 'यस सूचीमा')}</p>
		{#each items as item (item.id)}
			<article class="card stack-sm">
				<div class="row-wrap">
					<span class="badge">{t(taskSpec(item.task).labelEn, taskSpec(item.task).labelNe)}</span>
					{#if item.offensive}
						<span class="badge badge-crimson">{t('marked offensive', 'अपशब्द')}</span>
					{/if}
				</div>

				{#if item.roman}
					<div><code>{item.roman}</code> →</div>
				{/if}
				{#if item.task !== 'preferred_spelling'}
					<div class="deva word">{item.word}</div>
				{/if}
				{#if item.stem}
					<div class="form-hint">{t('Stem:', 'मूल शब्द:')} <span class="deva">{item.stem}</span></div>
				{/if}
				{#if item.sentence}
					<blockquote class="deva sentence">{item.sentence}</blockquote>
				{/if}
				{#if item.candidates.length > 0}
					<div class="row-wrap">
						<span class="form-hint">
							{item.task === 'preferred_spelling'
								? t('Spellings:', 'हिज्जेहरू:')
								: t('Forms put forward:', 'प्रस्तावित रूप:')}
						</span>
						{#each item.candidates as candidate (candidate)}
							<span class="badge deva">{candidate}</span>
						{/each}
					</div>
				{/if}
				{#if item.region}
					<div class="form-hint">
						{t('Suggested region:', 'प्रस्तावित क्षेत्र:')}
						{regionLabel(item.region, prefs.locale)}{item.variety ? ` (${item.variety})` : ''}
					</div>
				{/if}
				{#if item.note}
					<div class="form-hint">{t('Note:', 'टिप्पणी:')} {item.note}</div>
				{/if}

				{#if view === 'validated'}
					<div><strong>{t('Decision:', 'निर्णय:')}</strong> <span class="deva">{decisionText(item)}</span></div>
				{:else}
					<p style="margin: 0;"><strong>{question(item)}</strong></p>
					<div class="row-wrap">
						{#each taskSpec(item.task).choices as spec (spec.choice)}
							<button
								type="button"
								class={`btn btn-sm ${spec.choice === 'dont_know' ? 'btn-ghost' : 'btn-secondary'}`}
								disabled={busy}
								onclick={() => pick(item, spec)}
							>
								{label(item, spec)}
							</button>
						{/each}
					</div>

					{#if open?.id === item.id}
						{@const spec = open.spec}
						<div class="card-subtle stack-sm">
							{#if spec.value === 'region'}
								<label for={`value-${item.id}`}>{t('Where is it used?', 'कहाँ प्रयोग हुन्छ?')}</label>
								<select id={`value-${item.id}`} bind:value={typed}>
									<option value="" disabled>{t('Choose…', 'छान्नुहोस्…')}</option>
									{#each REGION_OPTIONS as region (region.id)}
										<option value={region.id}>{t(region.labelEn, region.labelNe)}</option>
									{/each}
								</select>
							{:else if spec.value === 'variant'}
								<div class="row-wrap">
									{#each item.candidates as candidate (candidate)}
										<button
											type="button"
											class={`btn btn-sm deva ${typed === candidate ? 'btn-primary' : 'btn-secondary'}`}
											onclick={() => (typed = candidate)}
										>
											{candidate}
										</button>
									{/each}
								</div>
							{:else}
								<label for={`value-${item.id}`}>
									{spec.value === 'optional_word'
										? t('Correct form, if you know it', 'थाहा भए सही रूप')
										: t('Correct form', 'सही रूप')}
								</label>
								{#if item.candidates.length > 0}
									<div class="row-wrap">
										{#each item.candidates as candidate (candidate)}
											<button type="button" class="btn btn-sm btn-ghost deva" onclick={() => (typed = candidate)}>
												{candidate}
											</button>
										{/each}
									</div>
								{/if}
								<input id={`value-${item.id}`} class="deva" maxlength="80" bind:this={typedEl} bind:value={typed} />
								<DevanagariHelperStrip defaultOpen={false} onInsert={insertChar} />
							{/if}
							<div class="row-wrap">
								<button
									type="button"
									class="btn btn-sm btn-primary"
									disabled={busy || (spec.value !== 'optional_word' && !typed)}
									onclick={() => send(item, spec, typed || null)}
								>
									{t('Send answer', 'उत्तर पठाउनुहोस्')}
								</button>
								<button type="button" class="btn btn-sm btn-ghost" onclick={() => (open = null)}>
									{t('Cancel', 'रद्द गर्नुहोस्')}
								</button>
							</div>
						</div>
					{/if}

					<div class="row-wrap">
						<label class="checkbox-row">
							<input
								type="checkbox"
								checked={offensive[item.id] === true}
								onchange={(e) => (offensive[item.id] = e.currentTarget.checked)}
							/>
							<span>{t('This is offensive', 'यो अपशब्द हो')}</span>
						</label>
						<input
							type="text"
							maxlength="300"
							aria-label={t('Comment (optional)', 'टिप्पणी (ऐच्छिक)')}
							placeholder={t('Comment (optional)', 'टिप्पणी (ऐच्छिक)')}
							value={comments[item.id] ?? ''}
							oninput={(e) => (comments[item.id] = e.currentTarget.value)}
							style="flex: 1; min-width: 200px;"
						/>
						<button
							type="button"
							class="btn btn-sm btn-ghost"
							onclick={() => (reporting = reporting === item.id ? null : item.id)}
						>
							⚑ {t('Report', 'रिपोर्ट')}
						</button>
					</div>

					{#if reporting === item.id}
						<div class="row-wrap">
							<label for={`report-${item.id}`} class="sr-only">{t('Reason', 'कारण')}</label>
							<select id={`report-${item.id}`} bind:value={reportReason} style="width: auto;">
								<option value="spam">{t('Spam / Nonsense', 'स्पाम / निरर्थक')}</option>
								<option value="pii">{t('Contains personal information', 'व्यक्तिगत विवरण छ')}</option>
								<option value="abusive">{t('Abusive / Harassment', 'अभद्र / दुर्व्यवहार')}</option>
								<option value="wrong_language">{t('Not Nepali', 'नेपाली होइन')}</option>
								<option value="copyright">{t('Copyrighted material', 'प्रतिलिपि अधिकारयुक्त')}</option>
								<option value="other">{t('Other', 'अन्य')}</option>
							</select>
							<button type="button" class="btn btn-sm btn-primary" onclick={() => sendReport(item)}>
								{t('Send report', 'रिपोर्ट पठाउनुहोस्')}
							</button>
						</div>
					{/if}
				{/if}
			</article>
		{/each}
	{/if}
</section>

<style>
	.word {
		font-size: 1.6rem;
		font-weight: 700;
		word-break: break-word;
	}

	.sentence {
		margin: 0;
		padding: 0.6rem 0.9rem;
		border-left: 3px solid var(--accent);
		background: var(--bg-subtle);
		font-size: 1.15rem;
	}
</style>
