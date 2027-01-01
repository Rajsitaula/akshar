<!--
  Copyright (C) 2026 The Akshar Contributors
  Licensed under the Apache License, Version 2.0
-->
<script lang="ts">
	/** The one or two boxes that matter, then consent and Send. Everything optional is under More. */
	import type { Snippet } from 'svelte';
	import SimpleConsent from '$lib/components/SimpleConsent.svelte';
	import TurnstileWidget from '$lib/components/TurnstileWidget.svelte';
	import { pickText } from '$lib/i18n';
	import { usePreferences } from '$lib/preferences.svelte';

	interface Props {
		endpoint: '/api/contributions' | '/api/vocabulary';
		siteKey: string;
		/** What to send, without consent, name and the human check, which are added here. */
		build: () => Record<string, unknown>;
		/** A reason not to send yet, or nothing. */
		check?: () => string | null;
		clear: () => void;
		children: Snippet;
		more?: Snippet;
	}

	let { endpoint, siteKey, build, check, clear, children, more }: Props = $props();
	const prefs = usePreferences();
	const t = (en: string, ne: string) => pickText(prefs.locale, en, ne);

	let accepted = $state(false);
	let handle = $state('');
	let token = $state('');
	let reset = $state(0);
	let sending = $state(false);
	let sent = $state(false);
	let errors = $state<string[]>([]);

	async function submit(event: SubmitEvent) {
		event.preventDefault();
		sent = false;
		const problem = check?.();
		errors = problem ? [problem] : [];
		if (problem) return;
		sending = true;
		try {
			const res = await fetch(endpoint, {
				method: 'POST',
				headers: { 'Content-Type': 'application/json' },
				body: JSON.stringify({
					...build(),
					contributorHandle: handle.trim() || null,
					isAnonymous: handle.trim() === '',
					cc0Consent: accepted,
					turnstileToken: token
				})
			});
			const payload = (await res.json()) as { ok: boolean; errors?: string[] };
			if (!res.ok || !payload.ok) {
				errors = payload.errors ?? [t('It could not be sent. Please try again.', 'पठाउन सकिएन। फेरि प्रयास गर्नुहोस्।')];
				return;
			}
			sent = true;
			clear();
		} catch {
			errors = [t('No internet? Please try again.', 'इन्टरनेट छैन कि? फेरि प्रयास गर्नुहोस्।')];
		} finally {
			sending = false;
			reset += 1;
		}
	}
</script>

<form onsubmit={submit}>
	<div role="status">
		{#if sent}
			<p class="thanks">
				{t('Thank you! Others will check it. You can send another.', 'धन्यवाद! अरूले जाँच्नेछन्। अर्को पनि पठाउन सक्नुहुन्छ।')}
			</p>
		{/if}
	</div>

	{@render children()}

	<SimpleConsent bind:accepted />
	<TurnstileWidget {siteKey} onToken={(value) => (token = value)} resetKey={reset} />

	{#if errors.length > 0}
		<div class="error" role="alert">
			{#each errors as error (error)}<p>{error}</p>{/each}
		</div>
	{/if}

	<button type="submit" class="btn btn-primary send" disabled={sending}>
		{sending ? t('Sending…', 'पठाउँदै…') : t('Send', 'पठाउनुहोस्')}
	</button>

	<details>
		<summary>{t('More', 'थप')}</summary>
		<div class="more">
			{@render more?.()}
			<div class="form-field">
				<label for="lab-handle">{t('Your name, if you want it shown', 'तपाईंको नाम, देखाउन चाहे मात्र')}</label>
				<input id="lab-handle" type="text" maxlength="39" autocomplete="off" bind:value={handle} />
			</div>
		</div>
	</details>
</form>

<style>
	form,
	.more {
		display: flex;
		flex-direction: column;
		gap: 1rem;
	}

	.send {
		min-height: 3.25rem;
		font-size: 1.05rem;
	}

	.thanks,
	.error p {
		margin: 0;
	}

	.thanks {
		padding: 0.8rem 1rem;
		border-radius: var(--radius-md);
		background: var(--status-success-bg);
		color: var(--status-success);
		font-weight: 600;
	}

	.error {
		color: var(--status-danger);
		font-weight: 600;
	}

	summary {
		min-height: 2.75rem;
		display: flex;
		align-items: center;
		cursor: pointer;
		font-weight: 600;
		color: var(--ink-secondary);
	}

	summary::after {
		content: '';
		width: 0.5rem;
		height: 0.5rem;
		margin-left: 0.6rem;
		border-right: 2px solid currentColor;
		border-bottom: 2px solid currentColor;
		transform: rotate(45deg) translate(-0.1rem, -0.1rem);
	}

	details[open] summary::after {
		transform: rotate(-135deg);
	}

	.more {
		padding-top: 0.5rem;
	}
</style>
