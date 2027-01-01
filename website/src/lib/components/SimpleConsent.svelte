<!--
  Copyright (C) 2026 The Akshar Contributors
  Licensed under the Apache License, Version 2.0
-->
<script lang="ts">
	/**
	 * The one consent box of the website: a single tick, its points separated by commas, and the full
	 * wording one tap away. It is never ticked for anyone; once ticked it is remembered until the
	 * browser is closed. Without `label` it is the CC0 agreement for words and sentences.
	 */
	import { onMount, type Snippet } from 'svelte';
	import { CC0_CONSENT_KEY, readSessionConsent, writeSessionConsent } from '$lib/client/sessionConsent';
	import { pickText } from '$lib/i18n';
	import { usePreferences } from '$lib/preferences.svelte';

	interface Props {
		accepted: boolean;
		onchange?: () => void;
		id?: string;
		label?: string;
		/** Where the tick is remembered; `null` while the wording is not known yet. */
		storageKey?: string | null;
		disabled?: boolean;
		/** Shown under the box when it still has to be ticked. */
		error?: string;
		/** The full wording, when it is not the CC0 one. */
		children?: Snippet;
	}

	let {
		accepted = $bindable(),
		onchange,
		id,
		label,
		storageKey = CC0_CONSENT_KEY,
		disabled = false,
		error = '',
		children
	}: Props = $props();
	const prefs = usePreferences();
	const uid = $props.id();
	const t = (en: string, ne: string) => pickText(prefs.locale, en, ne);

	onMount(() => {
		if (storageKey) accepted = readSessionConsent(storageKey);
	});
</script>

<div class="consent">
	<label>
		<input
			{id}
			type="checkbox"
			bind:checked={accepted}
			required
			{disabled}
			aria-invalid={error ? 'true' : undefined}
			aria-describedby={`${uid}-error`}
			onchange={() => {
				if (storageKey) writeSessionConsent(storageKey, accepted);
				onchange?.();
			}}
		/>
		<span>
			{label ??
				t(
					'It has no private details, it is not copied, and everyone may use it for free.',
					'यसमा निजी विवरण छैन, यो कतैबाट सारिएको होइन, र यो सबैले निःशुल्क प्रयोग गर्न सक्छन्।'
				)}
		</span>
	</label>
	<p id={`${uid}-error`} class="error" role="alert">{error}</p>
	<details>
		<summary>{t('What does this mean?', 'यसको अर्थ के हो?')}</summary>
		{#if children}
			{@render children()}
		{:else}
			<p>
				{t(
					'I confirm that what I send has no personal data and is not copied from a dictionary, book or website. I give it to the public domain under CC0-1.0, so Akshar and anyone else can use and share it.',
					'मैले पठाएको कुरामा कुनै व्यक्तिगत विवरण छैन र यो शब्दकोश, पुस्तक वा वेबसाइटबाट सारिएको होइन। म यसलाई CC0-1.0 अन्तर्गत सार्वजनिक डोमेनमा दिन्छु, जसले गर्दा अक्षर र अरू जोकोहीले प्रयोग र वितरण गर्न सक्छन्।'
				)}
			</p>
		{/if}
	</details>
</div>

<style>
	label {
		display: flex;
		align-items: flex-start;
		gap: 0.65rem;
		min-height: 2.75rem;
		padding-block: 0.6rem;
		cursor: pointer;
	}

	input {
		flex-shrink: 0;
		width: 1.25rem;
		height: 1.25rem;
		margin: 0.15rem 0 0;
		accent-color: var(--accent-primary);
	}

	details {
		padding-left: 1.9rem;
		font-size: var(--type-meta);
		color: var(--ink-muted);
	}

	summary {
		min-height: 2.75rem;
		align-content: center;
		cursor: pointer;
	}

	.error {
		color: var(--status-danger);
		font-weight: 600;
	}

	.error:empty {
		display: none;
	}

	p {
		margin: 0.4rem 0 0;
	}
</style>
