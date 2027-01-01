<!--
  Copyright (C) 2026 The Akshar Contributors
  Licensed under the Apache License, Version 2.0
-->
<script lang="ts">
	/**
	 * One word, one question, a few large answers. A second step appears only when it is needed:
	 * the right word, a place, or the one-time consent before the first answer is kept.
	 */
	import NepaliInput from '$lib/components/NepaliInput.svelte';
	import SimpleConsent from '$lib/components/SimpleConsent.svelte';
	import { CC0_CONSENT_KEY, readSessionConsent } from '$lib/client/sessionConsent';
	import { answerRequest, toQuestion, type Answer, type CheckItem } from '$lib/checkQuestion';
	import { pickText } from '$lib/i18n';
	import { hasLatin } from '$lib/nepaliInput';
	import { usePreferences } from '$lib/preferences.svelte';
	import { REGION_OPTIONS } from '$lib/vocabTaxonomy';

	interface Props {
		entry: CheckItem;
		/** Waits for the human check; an empty text means that none is needed or none came. */
		getToken: () => Promise<string>;
		/** `skip`: nothing was sent, show the next one. */
		ondone: (kind: 'answer' | 'report' | 'skip') => void;
	}

	let { entry, getToken, ondone }: Props = $props();
	const prefs = usePreferences();
	const t = (en: string, ne: string) => pickText(prefs.locale, en, ne);

	const question = $derived(toQuestion(entry, prefs.locale));

	let step = $state<'answers' | 'value' | 'consent'>('answers');
	let chosen = $state<Answer | null>(null);
	let value = $state('');
	let accepted = $state(false);
	let offensive = $state(false);
	let comment = $state('');
	let reason = $state('spam');
	let busy = $state(false);
	let error = $state('');

	function back() {
		step = 'answers';
		chosen = null;
		value = '';
		error = '';
	}

	async function choose(answer: Answer) {
		error = '';
		// Not knowing is no reason to ask for consent: just go on.
		if (answer.tone === 'unsure' && !readSessionConsent(CC0_CONSENT_KEY)) return ondone('skip');
		chosen = answer;
		value = answer.value ?? '';
		if (answer.needs === 'nothing') return confirm();
		if (answer.needs !== 'region' && entry.source === 'entry') value = entry.item.devanagariText;
		step = 'value';
	}

	async function confirm() {
		if (chosen?.needs === 'word' && entry.source === 'word' && hasLatin(value)) {
			error = t('Tap the Nepali word under the box first.', 'पहिले बाकसमुनिको नेपाली शब्द छान्नुहोस्।');
			return;
		}
		if (!accepted && !readSessionConsent(CC0_CONSENT_KEY)) {
			step = 'consent';
			return;
		}
		await send();
	}

	async function post(url: string, body: Record<string, unknown>): Promise<boolean> {
		try {
			const res = await fetch(url, {
				method: 'POST',
				headers: { 'Content-Type': 'application/json' },
				body: JSON.stringify(body)
			});
			const payload = (await res.json()) as { ok: boolean; errors?: string[] };
			if (res.ok && payload.ok) return true;
			error = payload.errors?.join(' ') || t('It could not be sent. Please try again.', 'पठाउन सकिएन। फेरि प्रयास गर्नुहोस्।');
		} catch {
			error = t('No internet? Please try again.', 'इन्टरनेट छैन कि? फेरि प्रयास गर्नुहोस्।');
		}
		return false;
	}

	async function send() {
		if (!chosen || busy) return;
		busy = true;
		error = '';
		const turnstileToken = entry.source === 'word' ? await getToken() : '';
		const { url, body } = answerRequest(entry, chosen, value.trim() || null, {
			cc0Consent: true,
			turnstileToken,
			offensive,
			comment
		});
		const ok = await post(url, body);
		busy = false;
		if (ok) ondone('answer');
	}

	async function report() {
		busy = true;
		error = '';
		const base = entry.source === 'word' ? '/api/vocabulary' : '/api/contributions';
		const ok = await post(`${base}/${encodeURIComponent(entry.item.id)}/report`, {
			reason,
			...(comment.trim() ? { details: comment.trim() } : {})
		});
		busy = false;
		if (ok) ondone('report');
	}
</script>

<article aria-busy={busy}>
	<div class="subject">
		<h2>{question.ask}</h2>
		{#if question.roman}<p class="roman" lang="ne-Latn">{question.roman}</p>{/if}
		{#if question.word}
			<p class="word" class:long={question.word.length > 24} lang="ne">{question.word}</p>
		{/if}
		{#if question.sentence}<p class="sentence" lang="ne">{question.sentence}</p>{/if}
		{#if question.help}<p class="help">{question.help}</p>{/if}
	</div>

	{#if step === 'answers'}
		<div class="answers">
			{#each question.answers as answer (answer.id + (answer.value ?? ''))}
				<button
					type="button"
					class={`answer ${answer.tone}`}
					class:is-word={answer.isWord}
					lang={answer.isWord ? 'ne' : undefined}
					disabled={busy}
					onclick={() => void choose(answer)}>{answer.label}</button
				>
			{/each}
		</div>
	{:else}
		<form
			onsubmit={(event) => {
				event.preventDefault();
				void (step === 'consent' ? send() : confirm());
			}}
		>
			{#if step === 'consent'}
				<SimpleConsent bind:accepted />
			{:else if chosen?.needs === 'region'}
				<div class="form-field">
					<label for={`place-${entry.item.id}`}>{t('Where?', 'कहाँ?')}</label>
					<select id={`place-${entry.item.id}`} required bind:value>
						<option value="" disabled>{t('Choose', 'छान्नुहोस्')}</option>
						{#each REGION_OPTIONS as region (region.id)}
							<option value={region.id}>{t(region.labelEn, region.labelNe)}</option>
						{/each}
					</select>
				</div>
			{:else}
				{#if question.suggestions.length > 0}
					<div class="answers inline">
						{#each question.suggestions as suggestion (suggestion)}
							<button type="button" class="answer plain is-word" lang="ne" onclick={() => (value = suggestion)}>
								{suggestion}
							</button>
						{/each}
					</div>
				{/if}
				<NepaliInput
					id={`right-${entry.item.id}`}
					label={chosen?.needs === 'optional_word' ? t('What is right? You can skip this.', 'सही के हो? नलेखे पनि हुन्छ।') : t('What is right?', 'सही के हो?')}
					maxlength={entry.source === 'entry' ? 300 : 80}
					required={chosen?.needs === 'word'}
					bind:value
				/>
			{/if}
			<button type="submit" class="btn btn-primary" disabled={busy || (step === 'consent' && !accepted)}>
				{t('Send', 'पठाउनुहोस्')}
			</button>
			<button type="button" class="btn btn-ghost" onclick={back}>{t('Back', 'पछाडि')}</button>
		</form>
	{/if}

	<p class="error" role="alert">{error}</p>

	<details>
		<summary>{t('Something wrong here?', 'यहाँ केही गडबड छ?')}</summary>
		<div class="more">
			{#if entry.source === 'word'}
				<label class="row-wrap">
					<input type="checkbox" bind:checked={offensive} />
					<span>{t('This is a rude word', 'यो अपशब्द हो')}</span>
				</label>
			{:else}
				<button
					type="button"
					class="btn btn-ghost"
					disabled={busy}
					onclick={() => void choose({ id: 'reject', label: '', tone: 'no', needs: 'nothing' })}
				>
					{t('This should not be used at all', 'यो प्रयोग नै गर्नु हुँदैन')}
				</button>
			{/if}
			<div class="form-field">
				<label for={`note-${entry.item.id}`}>{t('Note', 'टिप्पणी')}</label>
				<input id={`note-${entry.item.id}`} type="text" maxlength="300" bind:value={comment} />
			</div>
			<div class="form-field">
				<label for={`reason-${entry.item.id}`}>{t('Report it', 'रिपोर्ट गर्नुहोस्')}</label>
				<select id={`reason-${entry.item.id}`} bind:value={reason}>
					<option value="spam">{t('Nonsense', 'अर्थ न बर्थको')}</option>
					<option value="pii">{t('Someone\'s private details', 'कसैको निजी विवरण')}</option>
					<option value="abusive">{t('Hurtful', 'अपमानजनक')}</option>
					<option value="wrong_language">{t('Not Nepali', 'नेपाली होइन')}</option>
					<option value="copyright">{t('Copied from somewhere', 'कतैबाट सारिएको')}</option>
					<option value="other">{t('Something else', 'अरू केही')}</option>
				</select>
			</div>
			<button type="button" class="btn btn-secondary" disabled={busy} onclick={() => void report()}>
				{t('Send report', 'रिपोर्ट पठाउनुहोस्')}
			</button>
		</div>
	</details>
</article>

<style>
	article,
	form,
	.more {
		display: flex;
		flex-direction: column;
		gap: 1rem;
	}

	.subject {
		display: flex;
		flex-direction: column;
		gap: 0.35rem;
		align-items: center;
		justify-content: center;
		min-height: 13rem;
		padding: 1.5rem 1.25rem;
		border-radius: var(--radius-xl);
		background: var(--surface-container);
		text-align: center;
	}

	h2 {
		margin: 0;
		font-size: 1rem;
		font-weight: 500;
		color: var(--ink-secondary);
	}

	.subject p {
		margin: 0;
		max-width: 100%;
		overflow-wrap: anywhere;
	}

	.word {
		font-size: clamp(2.25rem, 11vw, 3.25rem);
		font-weight: 700;
		line-height: 1.5;
	}

	.word.long {
		font-size: 1.5rem;
	}

	.roman {
		font-size: 1.35rem;
		color: var(--ink-secondary);
	}

	.sentence {
		font-size: 1.15rem;
	}

	.help {
		font-size: var(--type-meta);
		color: var(--ink-muted);
	}

	.answers {
		display: grid;
		gap: 0.6rem;
	}

	.answers.inline {
		grid-template-columns: repeat(auto-fit, minmax(8rem, 1fr));
	}

	.answer {
		min-height: 3.5rem;
		padding: 0.6rem 1rem;
		border: 0;
		border-radius: var(--radius-lg);
		background: var(--surface-container-high);
		color: var(--ink-primary);
		font: inherit;
		font-size: 1.05rem;
		font-weight: 600;
		cursor: pointer;
	}

	.answer.yes {
		background: var(--status-success-bg);
		color: var(--status-success);
	}

	.answer.no {
		background: var(--primary-container);
		color: var(--on-primary-container);
	}

	.answer.unsure {
		background: transparent;
		color: var(--ink-secondary);
	}

	.answer.is-word {
		font-size: 1.35rem;
	}

	.answer:disabled {
		opacity: 0.55;
		cursor: default;
	}

	.error {
		margin: 0;
		color: var(--status-danger);
		font-weight: 600;
	}

	.error:empty {
		display: none;
	}

	summary {
		min-height: 2.75rem;
		cursor: pointer;
		color: var(--ink-muted);
		font-size: var(--type-meta);
	}
</style>
