<!--
  Copyright (C) 2026 The Akshar Contributors
  Licensed under the Apache License, Version 2.0
-->
<script lang="ts">
	/**
	 * The CC0 agreement in one plain line, with the full wording one tap away. It is never ticked
	 * for anyone; once ticked it is remembered until the browser is closed.
	 */
	import { onMount } from 'svelte';
	import { CC0_CONSENT_KEY, readSessionConsent, writeSessionConsent } from '$lib/client/sessionConsent';
	import { pickText } from '$lib/i18n';
	import { usePreferences } from '$lib/preferences.svelte';

	interface Props {
		accepted: boolean;
		onchange?: () => void;
	}

	let { accepted = $bindable(), onchange }: Props = $props();
	const prefs = usePreferences();
	const t = (en: string, ne: string) => pickText(prefs.locale, en, ne);

	onMount(() => {
		accepted = readSessionConsent(CC0_CONSENT_KEY);
	});
</script>

<div class="consent">
	<label>
		<input
			type="checkbox"
			bind:checked={accepted}
			required
			onchange={() => {
				writeSessionConsent(CC0_CONSENT_KEY, accepted);
				onchange?.();
			}}
		/>
		<span>{t('Everyone may use what I send, for free.', 'मैले पठाएको कुरा सबैले निःशुल्क प्रयोग गर्न पाउँछन्।')}</span>
	</label>
	<details>
		<summary>{t('What does this mean?', 'यसको अर्थ के हो?')}</summary>
		<p>
			{t(
				'I confirm that what I send has no personal data and is not copied from a dictionary, book or website. I give it to the public domain under CC0-1.0, so Akshar and anyone else can use and share it.',
				'मैले पठाएको कुरामा कुनै व्यक्तिगत विवरण छैन र यो शब्दकोश, पुस्तक वा वेबसाइटबाट सारिएको होइन। म यसलाई CC0-1.0 अन्तर्गत सार्वजनिक डोमेनमा दिन्छु, जसले गर्दा अक्षर र अरू जोकोहीले प्रयोग र वितरण गर्न सक्छन्।'
			)}
		</p>
	</details>
</div>

<style>
	label {
		display: flex;
		align-items: center;
		gap: 0.65rem;
		min-height: 2.75rem;
		cursor: pointer;
	}

	input {
		flex-shrink: 0;
		width: 1.25rem;
		height: 1.25rem;
		accent-color: var(--accent-primary);
	}

	details {
		padding-left: 1.9rem;
		font-size: var(--type-meta);
		color: var(--ink-muted);
	}

	summary {
		cursor: pointer;
	}

	p {
		margin: 0.4rem 0 0;
	}
</style>
