<script lang="ts">
	import { onMount } from 'svelte';
	import { afterNavigate, goto } from '$app/navigation';
	import type { PageData } from './$types';
	import { verifyEmailSignIn } from '$lib/client/api';
	import { describeError, linkToken, safeReturnTo } from '$lib/client/account';
	import { session } from '$lib/client/session.svelte';
	import AccountsUnavailable from '$lib/components/account/AccountsUnavailable.svelte';
	import CodeForm from '$lib/components/account/CodeForm.svelte';
	import Notice from '$lib/components/account/Notice.svelte';
	import { pickText } from '$lib/i18n';
	import { usePreferences } from '$lib/preferences.svelte';

	let { data }: { data: PageData } = $props();
	const prefs = usePreferences();
	const t = (en: string, ne: string) => pickText(prefs.locale, en, ne);

	let token = $state<string | null>(null);
	let busy = $state(false);
	let error = $state.raw<unknown>(null);

	// Opening the page uses nothing up: a mail scanner that follows the link must not sign in.
	afterNavigate((nav) => {
		if (nav.shallow) return;
		const found = linkToken(new URL(window.location.href));
		if (!found) return;
		token = found;
		error = null;
		// Keep the token out of the address bar, history and any copied link.
		setTimeout(() => void goto('/auth/confirm', { shallow: true, replace: true, state: {} }));
	});

	onMount(() => void session.start(data.apiConfigured));

	function leave(returnTo: string) {
		session.expectSignIn();
		// The API answers "/" when no page was asked for.
		window.location.replace(returnTo === '/' ? '/profile' : safeReturnTo(returnTo));
	}

	async function confirm() {
		if (!token) return;
		busy = true;
		error = null;
		try {
			leave((await verifyEmailSignIn({ token })).returnTo);
		} catch (failure) {
			error = failure;
			busy = false;
		}
	}
</script>

<svelte:head>
	<title>{t('Confirm sign-in: Akshar', 'साइन इन पुष्टि: अक्षर')}</title>
	<meta name="robots" content="noindex" />
	<meta name="referrer" content="no-referrer" />
</svelte:head>

<section class="page-header">
	<div class="container confirm-head">
		<h1>{t('Confirm your sign-in', 'साइन इन पुष्टि गर्नुहोस्')}</h1>
	</div>
</section>

<div class="container page-body">
	<div class="confirm-body stack-md">
		{#if session.ready && !session.accountsAvailable}
			<AccountsUnavailable />
		{:else}
			<div class="card stack-md">
				{#if token}
					<div class="stack-sm">
						<p class="muted-copy">
							{t(
								'Press the button only if you asked to sign in to Akshar just now.',
								'भर्खरै तपाईं आफैँले अक्षरमा साइन इन माग्नुभएको हो भने मात्र बटन थिच्नुहोस्।'
							)}
						</p>
						{#if error}<Notice kind="error">{describeError(error, prefs.locale)}</Notice>{/if}
						<div class="row-wrap">
							<button type="button" class="btn btn-primary" disabled={busy} onclick={confirm}>
								{t('Sign in to Akshar', 'अक्षरमा साइन इन गर्नुहोस्')}
							</button>
							{#if error}
								<a class="btn btn-tonal" href="/signin">{t('Ask for a new link', 'नयाँ लिङ्क माग्नुहोस्')}</a>
							{/if}
						</div>
					</div>
				{/if}
				<section class:with-divider={Boolean(token)} aria-labelledby="code-title">
					<h2 id="code-title">
						{token
							? t('Or type the code instead', 'वा कोड टाइप गर्नुहोस्')
							: t('Type the code from the email', 'इमेलमा आएको कोड टाइप गर्नुहोस्')}
					</h2>
					<CodeForm primary={!token} onverified={leave} />
				</section>
			</div>
			<noscript>
				<p>{t('Signing in needs JavaScript.', 'साइन इन गर्न JavaScript चाहिन्छ।')}</p>
			</noscript>
		{/if}
	</div>
</div>

<style>
	.confirm-head {
		max-width: 44rem;
	}

	.confirm-body {
		max-width: 40rem;
	}

	section.with-divider {
		border-top: 1px solid var(--outline-hairline);
		padding-top: 1.25rem;
	}

	h2 {
		font-size: var(--type-h3);
		margin-bottom: 0.75rem;
	}
</style>
