<script lang="ts">
	import { startEmailSignIn } from '$lib/client/api';
	import { describeError } from '$lib/client/account';
	import { pickText } from '$lib/i18n';
	import { usePreferences } from '$lib/preferences.svelte';
	import TurnstileWidget from '$lib/components/TurnstileWidget.svelte';
	import CodeForm from './CodeForm.svelte';
	import Notice from './Notice.svelte';

	interface Props {
		siteKey: string | null;
		returnTo: string;
		onverified: (returnTo: string) => void | Promise<void>;
	}

	let { siteKey, returnTo, onverified }: Props = $props();
	const prefs = usePreferences();
	const uid = $props.id();
	const t = (en: string, ne: string) => pickText(prefs.locale, en, ne);

	let email = $state('');
	let sentTo = $state<string | null>(null);
	let busy = $state(false);
	let error = $state.raw<unknown>(null);
	// Cloudflare's script loads only once someone starts using this form.
	let started = $state(false);
	let token = $state('');
	let resetKey = $state(0);

	async function submit(event: SubmitEvent) {
		event.preventDefault();
		busy = true;
		error = null;
		try {
			const address = email.trim();
			await startEmailSignIn({
				email: address,
				locale: prefs.locale,
				returnTo,
				turnstileToken: token || undefined
			});
			sentTo = address;
		} catch (failure) {
			error = failure;
		} finally {
			busy = false;
			// A token can be checked once only.
			token = '';
			if (siteKey) resetKey += 1;
		}
	}
</script>

{#if sentTo}
	<div class="stack-sm">
		<Notice kind="ok">
			{t(
				`We sent a link and a code to ${sentTo}. Use either one.`,
				`${sentTo} मा एउटा लिङ्क र एउटा कोड पठाइयो। जुनसुकै एउटा प्रयोग गर्नुहोस्।`
			)}
		</Notice>
		<CodeForm email={sentTo} {onverified} />
		<div>
			<button type="button" class="btn btn-ghost btn-sm" onclick={() => (sentTo = null)}>
				{t('Send again or change address', 'फेरि पठाउने वा ठेगाना बदल्ने')}
			</button>
		</div>
	</div>
{:else}
	<form class="stack-sm" onsubmit={submit} onfocusin={() => (started = true)}>
		<div class="form-field">
			<label for="{uid}-email">{t('Email address', 'इमेल ठेगाना')}</label>
			<input
				id="{uid}-email"
				type="email"
				autocomplete="email"
				required
				aria-describedby="{uid}-hint"
				bind:value={email}
			/>
			<span class="form-hint" id="{uid}-hint">
				{t('No password. We send a link and a 6-digit code.', 'पासवर्ड चाहिँदैन। लिङ्क र ६ अङ्कको कोड पठाउँछौँ।')}
			</span>
		</div>
		{#if siteKey && started}
			<TurnstileWidget {siteKey} {resetKey} onToken={(value) => (token = value)} />
		{/if}
		{#if error}<Notice kind="error">{describeError(error, prefs.locale)}</Notice>{/if}
		<div>
			<button type="submit" class="btn btn-primary" disabled={busy || (siteKey !== null && started && !token)}>
				{t('Email me a code', 'इमेलमा कोड पठाउनुहोस्')}
			</button>
		</div>
	</form>
{/if}
