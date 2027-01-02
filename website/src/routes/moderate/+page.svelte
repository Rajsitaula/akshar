<script lang="ts">
	import { onMount } from 'svelte';
	import type { PageData } from './$types';
	import { describeError, signInPath } from '$lib/client/account';
	import { session } from '$lib/client/session.svelte';
	import Notice from '$lib/components/account/Notice.svelte';
	import { ExpressiveLoadingIndicator } from '$lib/components/m3e';
	import ModerateWorkspace from '$lib/components/moderate/ModerateWorkspace.svelte';
	import KeyBuddy, { type BuddyMood } from '$lib/components/play/KeyBuddy.svelte';
	import { pickText } from '$lib/i18n';
	import { usePreferences } from '$lib/preferences.svelte';

	let { data }: { data: PageData } = $props();
	const prefs = usePreferences();
	const t = (en: string, ne: string) => pickText(prefs.locale, en, ne);
	let retrying = $state(false);

	const gateBuddyMood = $derived<BuddyMood>(
		!session.ready || session.availability === 'failed'
			? 'think'
			: !session.accountsAvailable || (session.user && !session.isModerator)
				? 'rest'
				: 'idle'
	);

	const anySignInMethod = $derived(
		Boolean(
			session.features?.signIn.google ||
				session.features?.signIn.github ||
				session.features?.signIn.email
		)
	);

	async function retryAccess() {
		retrying = true;
		await session.refresh();
		retrying = false;
	}

	onMount(() => void session.start(data.apiConfigured));
</script>

<svelte:head>
	<title>{t('Check entries: Akshar', 'प्रविष्टि जाँच्नुहोस्: अक्षर')}</title>
	<meta name="robots" content="noindex, nofollow" />
</svelte:head>

{#if session.ready && session.accountsAvailable && session.user && session.isModerator}
	<ModerateWorkspace isAdmin={session.isAdmin} />
{:else}
	<div class="gate-shell">
		<header class="gate-head">
			<div class="gate-title">
				<h1>{t('Check entries', 'प्रविष्टि जाँच्नुहोस्')}</h1>
				<p class="lead-line">
					{t('Help keep community words and voices clean.', 'सामुदायिक शब्द र आवाज सही राख्न मद्दत गर्नुहोस्।')}
				</p>
			</div>
			<div class="gate-buddy">
				<KeyBuddy mood={gateBuddyMood} />
			</div>
		</header>

		{#if !session.ready}
			<div class="gate-card loading-row" role="status" aria-live="polite">
				<ExpressiveLoadingIndicator
					size="md"
					contained={true}
					label={t('Checking access', 'पहुँच जाँच्दै')}
				/>
				<span>{t('Checking your access...', 'तपाईंको पहुँच जाँचिँदैछ...')}</span>
			</div>
			<noscript>
				<p>{t('This page needs JavaScript.', 'यो पृष्ठलाई JavaScript चाहिन्छ।')}</p>
			</noscript>
		{:else if !session.accountsAvailable}
			<section class="gate-card stack-md" aria-labelledby="mod-unavailable-heading">
				{#if session.availability === 'failed'}
					<h2 id="mod-unavailable-heading">
						{t('Could not check your account', 'तपाईंको खाता जाँच्न सकिएन')}
					</h2>
					<Notice kind="error">{describeError(session.error, prefs.locale)}</Notice>
					<div>
						<button
							type="button"
							class="btn btn-primary gate-btn"
							disabled={retrying}
							onclick={() => void retryAccess()}
						>
							{retrying ? t('Checking...', 'जाँचिँदैछ...') : t('Try again', 'फेरि प्रयास गर्नुहोस्')}
						</button>
					</div>
				{:else}
					<h2 id="mod-unavailable-heading">
						{t('Sign-in is not open yet', 'साइन इन अझै खुलेको छैन')}
					</h2>
					<p>
						{t(
							'Accounts are not turned on for this server yet. You can still practice in the Playground.',
							'यो सर्भरमा खाता सुविधा अझै खोलिएको छैन। तपाईं प्रयोगशालामा अभ्यास गर्न सक्नुहुन्छ।'
						)}
					</p>
					<div class="row-wrap">
						<a class="btn btn-primary gate-btn" href="/playground">
							{t('Open Playground', 'प्रयोगशाला खोल्नुहोस्')}
						</a>
					</div>
				{/if}
			</section>
		{:else if !session.user}
			<section class="gate-card stack-md" aria-labelledby="mod-signin-heading">
				<h2 id="mod-signin-heading">
					{t('Sign in to check entries', 'प्रविष्टि जाँच्न साइन इन गर्नुहोस्')}
				</h2>
				<p>
					{t(
						'Sign in with a helper account so every decision is recorded safely.',
						'प्रत्येक निर्णय सुरक्षित रूपमा अभिलेख रहोस् भनेर सहयोगी खाताबाट साइन इन गर्नुहोस्।'
					)}
				</p>
				<div class="row-wrap">
					{#if anySignInMethod}
						<a class="btn btn-primary gate-btn" href={signInPath('/moderate')}>
							{t('Sign in', 'साइन इन गर्नुहोस्')}
						</a>
					{/if}
					<a class="btn btn-tonal gate-btn" href="/admin">
						{t('Site admin sign-in', 'साइट प्रशासक साइन इन')}
					</a>
				</div>
			</section>
		{:else}
			<section class="gate-card stack-md" aria-labelledby="mod-role-heading">
				<h2 id="mod-role-heading">
					{t('Helper access needed', 'सहयोगी पहुँच चाहिन्छ')}
				</h2>
				<p>
					{t(
						'Your account cannot check entries here yet. You can still help in the Playground.',
						'तपाईंको खाताबाट यहाँ प्रविष्टि जाँच्ने अनुमति छैन। तपाईं प्रयोगशालाबाट सहयोग गर्न सक्नुहुन्छ।'
					)}
				</p>
				<div class="row-wrap">
					<a class="btn btn-primary gate-btn" href="/playground">
						{t('Open Playground', 'प्रयोगशाला खोल्नुहोस्')}
					</a>
					<a class="btn btn-outline gate-btn" href="/profile">
						{t('Open profile', 'प्रोफाइल खोल्नुहोस्')}
					</a>
				</div>
			</section>
		{/if}
	</div>
{/if}

<style>
	.gate-shell {
		width: 100%;
		max-width: 38rem;
		margin: 0 auto;
		padding: clamp(1rem, 3vw, 2rem) var(--gutter) 4rem;
		display: flex;
		flex-direction: column;
		gap: 0.9rem;
	}

	.gate-head {
		display: flex;
		align-items: flex-end;
		justify-content: space-between;
		gap: 0.85rem;
	}

	.gate-title {
		min-width: 0;
	}

	.gate-head h1 {
		font-size: clamp(1.45rem, 4.5vw, 1.9rem);
		margin: 0 0 0.2rem;
	}

	.lead-line {
		margin: 0;
		font-size: 0.95rem;
		color: var(--ink-secondary);
	}

	.gate-buddy {
		flex: none;
		width: clamp(4.5rem, 19vw, 5.85rem);
		margin: 0 0.85rem -0.95rem 0;
	}

	.gate-card {
		background: var(--surface-container-lowest);
		border: 1px solid var(--outline-hairline);
		border-radius: var(--radius-2xl);
		box-shadow: var(--shadow-tonal);
		padding: clamp(1.25rem, 3.5vw, 1.85rem);
	}

	:global([data-theme='dark']) .gate-card {
		background: var(--surface-container-low);
	}

	.gate-card h2 {
		margin: 0;
		font-size: var(--type-title-emphasized);
	}

	.gate-card p {
		margin: 0;
		max-width: var(--prose-max);
	}

	.loading-row {
		display: flex;
		align-items: center;
		gap: 0.85rem;
		color: var(--ink-secondary);
		font-weight: 500;
	}

	.gate-btn {
		min-height: 48px;
	}

	@media (prefers-contrast: more) {
		.gate-card {
			border-color: var(--border-control);
		}
	}
</style>
