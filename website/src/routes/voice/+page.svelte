<!--
  Voice Lab: one task at a time inside one calm box, plain recordings list below,
  and a closed "Your privacy" section with all facts kept.
-->
<script lang="ts">
	import { onMount } from 'svelte';
	import { ExpressiveLoadingIndicator } from '$lib/components/m3e';
	import VoiceRecordings from '$lib/components/voice/VoiceRecordings.svelte';
	import VoiceStudio from '$lib/components/voice/VoiceStudio.svelte';
	import VoiceVerifyPanel from '$lib/components/voice/VoiceVerifyPanel.svelte';
	import {
		getFeatures,
		getSession,
		type Features,
		type SessionUser
	} from '$lib/client/api';
	import { pickText } from '$lib/i18n';
	import { usePreferences } from '$lib/preferences.svelte';

	const prefs = usePreferences();
	const t = (en: string, ne: string) => pickText(prefs.locale, en, ne);

	let ready = $state(false);
	let features = $state<Features | null>(null);
	let user = $state<SessionUser | null>(null);
	let hasVoiceSession = $state(false);
	let refreshKey = $state(0);
	let view = $state<'record' | 'listen'>('record');

	const anySignInMethod = $derived(
		Boolean(features?.signIn.google || features?.signIn.github || features?.signIn.email)
	);
	const canRecord = $derived(
		features?.voice.collection === true &&
			(user !== null || features?.voice.guestCollection === true)
	);

	function setView(next: 'record' | 'listen') {
		view = next;
		if (typeof window !== 'undefined') {
			const url = new URL(window.location.href);
			if (next === 'listen') url.searchParams.set('mode', 'listen');
			else url.searchParams.delete('mode');
			window.history.replaceState(null, '', url.pathname + url.search);
		}
	}

	onMount(async () => {
		if (new URLSearchParams(window.location.search).get('mode') === 'listen') {
			view = 'listen';
		}
		const [featureResult, sessionResult] = await Promise.allSettled([getFeatures(), getSession()]);
		features = featureResult.status === 'fulfilled' ? featureResult.value : null;
		user = sessionResult.status === 'fulfilled' ? sessionResult.value.user : null;
		hasVoiceSession =
			sessionResult.status === 'fulfilled' &&
			(sessionResult.value.user !== null || sessionResult.value.hasVoiceSession === true);
		ready = true;
	});
</script>

<svelte:head>
	<title>{t('Voice Lab: Akshar', 'स्वर प्रयोगशाला: अक्षर')}</title>
	<meta
		name="description"
		content={t(
			'Read Nepali sentences aloud to help phones understand Nepali. Adults only, clear consent, delete any time.',
			'फोनले नेपाली बुझ्न सिकोस् भनेर नेपाली वाक्य ठूलो स्वरमा पढ्नुहोस्। १८ वर्षमाथिका लागि मात्र, स्पष्ट सहमति, जुनसुकै बेला मेटाउन मिल्ने।'
		)}
	/>
</svelte:head>

<div class="container voice-page">
	<header class="voice-head">
		<h1>
			{view === 'listen'
				? t('Listen to others', 'अरूको आवाज सुन्नुहोस्')
				: t('Voice Lab', 'स्वर प्रयोगशाला')}
		</h1>
		{#if ready && view === 'record' && canRecord}
			<p class="subtitle">
				{t('Read the sentence aloud.', 'यो वाक्य ठूलो स्वरमा पढ्नुहोस्।')}
			</p>
		{/if}
	</header>

	{#if !ready}
		<div class="voice-card loading-strip" role="status" aria-live="polite">
			<ExpressiveLoadingIndicator
				size="md"
				contained={true}
				label={t('Loading Voice Lab', 'स्वर प्रयोगशाला लोड हुँदैछ')}
			/>
			<span>{t('Loading...', 'लोड हुँदैछ...')}</span>
		</div>
		<noscript>
			<p>{t('Voice Lab needs JavaScript.', 'स्वर प्रयोगशालालाई JavaScript चाहिन्छ।')}</p>
		</noscript>
	{:else}
		<section
			class="voice-card"
			aria-label={view === 'listen'
				? t('Listen to others', 'अरूको आवाज सुन्नुहोस्')
				: t('Record your voice', 'आवाज रेकर्ड गर्नुहोस्')}
		>
			{#if view === 'listen'}
				<VoiceVerifyPanel
					locale={prefs.locale}
					{features}
					{user}
					onSignedOut={() => {
						user = null;
					}}
					onSwitchToRecord={() => setView('record')}
				/>
			{:else}
				<VoiceStudio
					locale={prefs.locale}
					{features}
					{user}
					returnTo="/voice"
					onSubmitted={() => {
						hasVoiceSession = true;
						refreshKey += 1;
					}}
					onSignedOut={() => {
						user = null;
					}}
					onCollectionClosed={() => {
						if (features) features = { ...features, voice: { collection: false } };
					}}
					onSwitchToVerify={user ? () => setView('listen') : undefined}
				/>
			{/if}
		</section>

		{#if view === 'record' && (user || hasVoiceSession)}
			<VoiceRecordings
				locale={prefs.locale}
				{refreshKey}
				onSignedOut={() => {
					user = null;
					hasVoiceSession = false;
				}}
			/>
		{/if}

		<details class="privacy-details">
			<summary class="privacy-summary">
				<span>{t('Your privacy', 'तपाईंको गोपनीयता')}</span>
				<svg class="chevron" viewBox="0 0 24 24" width="18" height="18" aria-hidden="true">
					<path d="M6.5 9.5 12 15l5.5-5.5" />
				</svg>
			</summary>
			<div class="privacy-body">
				{#if !user && features?.voice.collection && features?.voice.guestCollection && anySignInMethod}
					<p>
						{t(
							'You are recording as a guest. Sign in any time to listen to others and manage recordings across devices:',
							'तपाईं अतिथिका रूपमा रेकर्ड गर्दै हुनुहुन्छ। अरूको आवाज सुन्न र सबै उपकरणबाट रेकर्डिङ व्यवस्थापन गर्न जुनसुकै बेला साइन इन गर्नुहोस्:'
						)}
						<a href="/signin?returnTo=/voice">{t('Sign in', 'साइन इन गर्नुहोस्')}</a>
					</p>
				{/if}
				<p>
					{t(
						'Do not record other people, full names, phone numbers, addresses, or private details. Recordings are never used to identify you, copy your voice, or show ads. Speaking is optional. Text tasks are open in the',
						'अरू मानिसको आवाज, पूरा नाम, फोन नम्बर, ठेगाना वा निजी विवरण रेकर्ड नगर्नुहोस्। रेकर्डिङ कहिल्यै तपाईंको पहिचान गर्न, आवाज नक्कल गर्न वा विज्ञापनमा प्रयोग हुँदैन। बोल्नु ऐच्छिक हो। पाठ अभ्यासहरू खुला छन्:'
					)}
					<a href="/playground">{t('Playground', 'प्रयोगशाला')}</a>.
				</p>
				<p>
					{t(
						'Recordings are encrypted and stay private unless you separately tick the optional public sharing box under Read more. You can remove consent or delete recordings any time from My recordings or your',
						'रेकर्डिङ सुरक्षित रूपमा एन्क्रिप्ट हुन्छन् र तपाईंले थप पढ्नुहोस् भित्रको ऐच्छिक सार्वजनिक बाकसमा चिह्न नलगाएसम्म निजी रहन्छन्। मेरा रेकर्डिङ वा प्रोफाइलबाट जुनसुकै बेला सहमति हटाउन वा रेकर्डिङ मेटाउन सक्नुहुन्छ:'
					)}
					<a href="/profile">{t('Profile', 'प्रोफाइल')}</a>.
				</p>
				<p>
					{t(
						'Deleting removes your audio from storage and all future releases. Copies already shared in an earlier public release or already used in a trained model cannot be taken back.',
						'मेटाउँदा तपाईंको अडियो भण्डारण र भविष्यका सबै प्रकाशनबाट हट्छ। पहिले नै सार्वजनिक भइसकेका प्रतिलिपि वा तालिम पाइसकेका मोडेलबाट भने पूर्वप्रभावी रूपमा हटाउन सकिँदैन।'
					)}
					<a href="/privacy">{t('Privacy policy', 'गोपनीयता नीति')}</a>
				</p>
			</div>
		</details>
	{/if}
</div>

<style>
	.voice-page {
		max-width: 42rem;
		padding-top: clamp(1rem, 2.5vw, 1.75rem);
		padding-bottom: 3.5rem;
		display: flex;
		flex-direction: column;
		gap: 1.5rem;
	}

	.voice-head {
		display: flex;
		flex-direction: column;
		gap: 0.25rem;
	}

	.voice-head h1 {
		margin: 0;
		font-size: var(--type-headline-emphasized);
	}

	.subtitle {
		margin: 0;
		font-size: 0.98rem;
		color: var(--ink-secondary);
	}

	.voice-card {
		background: var(--surface-elevated);
		border: 1px solid var(--outline-hairline);
		border-radius: var(--radius-2xl);
		box-shadow: var(--shadow-tonal);
		padding: clamp(1.15rem, 3vw, 1.85rem);
	}

	.loading-strip {
		display: flex;
		align-items: center;
		gap: 0.9rem;
		color: var(--ink-secondary);
		font-weight: 500;
	}

	.privacy-details {
		border-top: 1px solid var(--outline-hairline);
		padding-top: 0.25rem;
	}

	.privacy-summary {
		display: flex;
		align-items: center;
		justify-content: space-between;
		min-height: 44px;
		font-size: var(--type-ui);
		font-weight: 600;
		color: var(--ink-muted);
		cursor: pointer;
		list-style: none;
	}

	.privacy-summary::-webkit-details-marker {
		display: none;
	}

	.chevron {
		fill: none;
		stroke: currentColor;
		stroke-width: 2;
		stroke-linecap: round;
		stroke-linejoin: round;
		transition: transform var(--motion-spatial-fast);
	}

	.privacy-details[open] .chevron {
		transform: rotate(180deg);
	}

	.privacy-body {
		padding-top: 0.6rem;
		display: flex;
		flex-direction: column;
		gap: 0.65rem;
		font-size: var(--type-meta);
		color: var(--ink-muted);
		line-height: 1.65;
	}

	.privacy-body p {
		margin: 0;
		max-width: var(--prose-max);
		color: var(--ink-muted);
	}

	@media (prefers-contrast: more) {
		.voice-card {
			border-color: var(--border-control);
		}
	}
</style>
