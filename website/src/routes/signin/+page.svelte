<script lang="ts">
	import { onMount } from 'svelte';
	import { page } from '$app/state';
	import type { PageData } from './$types';
	import { signInUrl } from '$lib/client/api';
	import { authResultMessage, safeReturnTo, signInReturn } from '$lib/client/account';
	import { session } from '$lib/client/session.svelte';
	import AccountsUnavailable from '$lib/components/account/AccountsUnavailable.svelte';
	import EmailSignIn from '$lib/components/account/EmailSignIn.svelte';
	import Notice from '$lib/components/account/Notice.svelte';
	import { pickText } from '$lib/i18n';
	import { usePreferences } from '$lib/preferences.svelte';

	let { data }: { data: PageData } = $props();
	const prefs = usePreferences();
	const t = (en: string, ne: string) => pickText(prefs.locale, en, ne);

	const target = $derived(safeReturnTo(page.url.searchParams.get('returnTo')));
	const reauth = $derived(page.url.searchParams.get('reauth') === '1');
	const failure = $derived(authResultMessage(page.url.searchParams.get('auth'), prefs.locale));
	const methods = $derived(session.features?.signIn ?? { google: false, github: false, email: false });
	const anyMethod = $derived(methods.google || methods.github || methods.email);
	let leaving = $state(false);

	/** A full load, because the Voice Lab gets its microphone permission from its own response. */
	function leave() {
		leaving = true;
		session.expectSignIn();
		window.location.replace(target);
	}

	onMount(async () => {
		await session.start(data.apiConfigured);
		if (session.user && !reauth && !failure) leave();
	});
</script>

<svelte:head>
	<title>{t('Sign in: Akshar', 'साइन इन: अक्षर')}</title>
	<meta name="robots" content="noindex" />
</svelte:head>

<section class="page-header">
	<div class="container signin-head">
		<h1>{reauth ? t('Confirm it is you', 'तपाईं नै हो भनी पुष्टि गर्नुहोस्') : t('Sign in', 'साइन इन')}</h1>
		<p class="lead">
			{reauth
				? t('Sign in again with any method linked to your account.', 'खातासँग जोडिएको कुनै पनि माध्यमबाट फेरि साइन इन गर्नुहोस्।')
				: t(
						'An account is optional. It keeps your contributions, points and recordings together, so you can find and remove them later.',
						'खाता ऐच्छिक हो। यसले तपाईंका योगदान, अंक र रेकर्ड एकै ठाउँमा राख्छ, जसले गर्दा पछि भेट्न र हटाउन सकिन्छ।'
					)}
		</p>
	</div>
</section>

<div class="container page-body">
	<div class="signin-body stack-md">
		{#if failure}<Notice kind="error">{failure}</Notice>{/if}

		{#if !session.ready || leaving}
			<p class="wait" role="status">{t('Checking sign-in options.', 'साइन इन विकल्प जाँच्दै।')}</p>
			<noscript>
				<p>{t('Signing in needs JavaScript.', 'साइन इन गर्न JavaScript चाहिन्छ।')}</p>
			</noscript>
		{:else if !session.accountsAvailable || !anyMethod}
			<AccountsUnavailable />
		{:else}
			{#if session.user && !reauth}
				<Notice>
					{t('You are signed in.', 'तपाईं साइन इन हुनुहुन्छ।')}
					<a href="/profile">{t('Open your profile', 'आफ्नो प्रोफाइल खोल्नुहोस्')}</a>
				</Notice>
			{/if}
			<div class="card stack-md">
				{#if methods.google || methods.github}
					<div class="providers">
						{#if methods.google}
							<a
								class="btn btn-tonal"
								data-sveltekit-reload
								href={signInUrl('google', signInReturn(target))}
								onclick={() => session.expectSignIn()}
							>
								{t('Continue with Google', 'Google बाट जारी राख्नुहोस्')}
							</a>
						{/if}
						{#if methods.github}
							<a
								class="btn btn-tonal"
								data-sveltekit-reload
								href={signInUrl('github', signInReturn(target))}
								onclick={() => session.expectSignIn()}
							>
								{t('Continue with GitHub', 'GitHub बाट जारी राख्नुहोस्')}
							</a>
						{/if}
					</div>
				{/if}
				{#if methods.email}
					<section class="email" class:has-providers={methods.google || methods.github} aria-labelledby="email-title">
						<h2 id="email-title">{t('Use your email', 'इमेल प्रयोग गर्नुहोस्')}</h2>
						<EmailSignIn siteKey={session.features?.turnstileSiteKey ?? null} returnTo={target} onverified={leave} />
					</section>
				{/if}
			</div>
			<p class="fine">
				{t('By signing in you accept the', 'साइन इन गरेर तपाईं यी कुरा स्विकार्नुहुन्छ:')}
				<a href="/terms">{t('terms of use', 'प्रयोगका सर्त')}</a>
				{t('and the', 'र')}
				<a href="/privacy">{t('privacy policy', 'गोपनीयता नीति')}</a>{t('.', '।')}
				{t(
					'What you type in the keyboard stays in your browser, signed in or not.',
					'किबोर्डमा टाइप गरेको कुरा साइन इन गरे पनि नगरे पनि तपाईंकै ब्राउजरमा रहन्छ।'
				)}
			</p>
		{/if}
	</div>
</div>

<style>
	.signin-head {
		max-width: 44rem;
	}

	.signin-body {
		max-width: 40rem;
	}

	.wait {
		margin: 0;
		min-height: 16rem;
		color: var(--ink-muted);
	}

	.providers {
		display: grid;
		gap: 0.65rem;
	}

	.email.has-providers {
		border-top: 1px solid var(--outline-hairline);
		padding-top: 1.25rem;
	}

	h2 {
		font-size: var(--type-h3);
		margin-bottom: 0.75rem;
	}

	.fine {
		margin: 0;
		font-size: 0.9rem;
		color: var(--ink-muted);
	}

	.fine a {
		text-decoration: underline;
	}
</style>
