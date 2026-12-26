<script lang="ts">
	import { verifyEmailSignIn } from '$lib/client/api';
	import { describeError, normalizeCode } from '$lib/client/account';
	import { pickText } from '$lib/i18n';
	import { usePreferences } from '$lib/preferences.svelte';
	import Notice from './Notice.svelte';

	interface Props {
		/** The address the code was sent to. Without it the form asks for the address too. */
		email?: string;
		primary?: boolean;
		onverified: (returnTo: string) => void | Promise<void>;
	}

	let { email, primary = true, onverified }: Props = $props();
	const prefs = usePreferences();
	const uid = $props.id();
	const t = (en: string, ne: string) => pickText(prefs.locale, en, ne);

	let typedEmail = $state('');
	let code = $state('');
	let busy = $state(false);
	let error = $state.raw<unknown>(null);

	async function submit(event: SubmitEvent) {
		event.preventDefault();
		busy = true;
		error = null;
		try {
			const result = await verifyEmailSignIn({ email: (email ?? typedEmail).trim(), code: normalizeCode(code) });
			await onverified(result.returnTo);
		} catch (failure) {
			error = failure;
			code = '';
		} finally {
			busy = false;
		}
	}
</script>

<form class="stack-sm" onsubmit={submit}>
	{#if email === undefined}
		<div class="form-field">
			<label for="{uid}-email">{t('Email address', 'इमेल ठेगाना')}</label>
			<input id="{uid}-email" type="email" autocomplete="email" required bind:value={typedEmail} />
		</div>
	{/if}
	<div class="form-field">
		<label for="{uid}-code">{t('6-digit code', '६ अङ्कको कोड')}</label>
		<input
			id="{uid}-code"
			class="code"
			type="text"
			inputmode="numeric"
			autocomplete="one-time-code"
			required
			aria-invalid={error ? 'true' : undefined}
			aria-describedby="{uid}-hint"
			bind:value={code}
		/>
		<span class="form-hint" id="{uid}-hint">
			{t('The code works once, for 10 minutes.', 'कोड १० मिनेटसम्म, एक पटक मात्र चल्छ।')}
		</span>
	</div>
	{#if error}<Notice kind="error">{describeError(error, prefs.locale)}</Notice>{/if}
	<div>
		<button
			type="submit"
			class="btn {primary ? 'btn-primary' : 'btn-outline'}"
			disabled={busy || normalizeCode(code).length !== 6}
		>
			{t('Confirm code', 'कोड पुष्टि गर्नुहोस्')}
		</button>
	</div>
</form>

<style>
	.code {
		max-width: 12rem;
		font-size: 1.25rem;
		font-variant-numeric: tabular-nums;
	}
</style>
