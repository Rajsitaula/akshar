<!--
  Voice Lab: Read & Record + Natural Speech studio, My Voice Recordings with lifecycle status
  and withdrawal controls, and calm bottom privacy/deletion disclosures.
-->
<script lang="ts">
	import { onMount } from 'svelte';
	import { ExpressiveLoadingIndicator } from '$lib/components/m3e';
	import VoiceRecordings from '$lib/components/voice/VoiceRecordings.svelte';
	import VoiceStudio from '$lib/components/voice/VoiceStudio.svelte';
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

	const anySignInMethod = $derived(
		Boolean(features?.signIn.google || features?.signIn.github || features?.signIn.email)
	);

	onMount(async () => {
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
			'Read Nepali sentences aloud or record natural speech to strengthen open Nepali speech recognition. Adults only, explicit voice-v2 consent, removable anytime.',
			'खुला नेपाली वाक् पहिचान बलियो बनाउन नेपाली वाक्य पढ्नुहोस् वा स्वाभाविक बोली रेकर्ड गर्नुहोस्। वयस्कका लागि मात्र, स्पष्ट voice-v2 सहमति, जुनसुकै बेला मेटाउन मिल्ने।'
		)}
	/>
</svelte:head>

<section class="page-header compact-header">
	<div class="container header-row">
		<div class="header-copy">
			<h1>{t('Voice Lab', 'स्वर प्रयोगशाला')}</h1>
			<p class="lead">
				{t(
					'Contribute Read & Record sentences or Natural Speech in your own words, and manage or withdraw your recordings anytime.',
					'पढेर रेकर्ड वा आफ्नै शब्दमा स्वाभाविक बोली योगदान गर्नुहोस्, र आफ्ना रेकर्डिङ जुनसुकै बेला व्यवस्थापन वा फिर्ता लिनुहोस्।'
				)}
			</p>
		</div>
		<a class="btn btn-tonal btn-sm" href="/playground?mode=voice_verify">
			{t('Verify community voices', 'सामुदायिक आवाज प्रमाणित गर्नुहोस्')}
		</a>
	</div>
</section>

<div class="container voice-body">
	{#if !ready}
		<div class="loading-strip narrow" role="status" aria-live="polite">
			<ExpressiveLoadingIndicator
				size="md"
				contained={true}
				label={t('Checking Voice Lab status', 'स्वर प्रयोगशालाको अवस्था जाँच गरिँदैछ')}
			/>
			<span>{t('Checking Voice Lab status…', 'स्वर प्रयोगशालाको अवस्था जाँच गरिँदैछ…')}</span>
		</div>
		<noscript>
			<p>{t('Voice Lab needs JavaScript.', 'स्वर प्रयोगशालालाई JavaScript चाहिन्छ।')}</p>
		</noscript>
	{:else}
		<section class="studio-shell narrow" aria-label={t('Voice recording studio', 'आवाज रेकर्डिङ स्टुडियो')}>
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
			/>
		</section>

		{#if user || hasVoiceSession}
			<div class="narrow">
				<VoiceRecordings
					locale={prefs.locale}
					{refreshKey}
					onSignedOut={() => {
						user = null;
						hasVoiceSession = false;
					}}
				/>
			</div>
		{/if}

		<!-- Calm privacy, consent, and withdrawal disclosures -->
		<section class="privacy-footer narrow" aria-labelledby="voice-privacy-heading">
			<h2 id="voice-privacy-heading">
				{t('Privacy, consent & withdrawal details', 'गोपनीयता, सहमति र फिर्ता लिने विवरण')}
			</h2>
			{#if !user && features?.voice.collection && anySignInMethod}
				<p>
					{t(
						'You are contributing as a guest. Sign in anytime to collect verified points, verify others’ voices, and manage recordings across devices:',
						'तपाईं अतिथिका रूपमा योगदान गर्दै हुनुहुन्छ। प्रमाणित अङ्क जोड्न, अरूको आवाज प्रमाणित गर्न र सबै उपकरणबाट रेकर्डिङ व्यवस्थापन गर्न साइन इन गर्नुहोस्:'
					)}
					<a href="/signin?returnTo=/voice">{t('Sign in', 'साइन इन')}</a>
				</p>
			{/if}
			<p>
				{t(
					'Do not record other people’s voices, full names, phone numbers, addresses, or private information. Recordings are never used for speaker identification, voice cloning, or advertising. Speaking is optional — text challenges remain open in the',
					'अरू मानिसको आवाज, पूरा नाम, फोन नम्बर, ठेगाना वा निजी जानकारी रेकर्ड नगर्नुहोस्। रेकर्डिङ कहिल्यै वक्ता पहिचान, भ्वाइस क्लोनिङ वा विज्ञापनमा प्रयोग गरिँदैन। बोल्नु ऐच्छिक हो — पाठ अभ्यासहरू खुला छन्:'
				)}
				<a href="/playground">{t('Language Lab Playground', 'भाषा प्रयोगशाला')}</a>.
			</p>
			<p>
				{t(
					'Recordings are encrypted and not public by default unless you separately tick the optional public dataset checkbox. You can withdraw consent or delete recordings at any time from the list above or your Profile.',
					'रेकर्डिङ एन्क्रिप्टेड हुन्छन् र तपाईंले छुट्टै सार्वजनिक डेटासेट विकल्पमा चिह्न नलगाएसम्म सार्वजनिक हुँदैनन्। माथिको सूची वा प्रोफाइलबाट जुनसुकै बेला सहमति फिर्ता लिन वा रेकर्डिङ मेटाउन सक्नुहुन्छ।'
				)}
			</p>
			<p>
				{t(
					'Deleting removes your audio from storage and excludes it from all future exports. Copies already released in a published dataset or already absorbed into a trained model cannot be retroactively recalled.',
					'मेटाउँदा अडियो भण्डारण र भविष्यका सबै निकासीबाट हट्छ। पहिले नै सार्वजनिक भइसकेका डेटासेट वा तालिम पाइसकेका मोडेलबाट पूर्वप्रभावी रूपमा हटाउन सकिँदैन।'
				)}
			</p>
		</section>
	{/if}
</div>

<style>
	.compact-header {
		padding-block: clamp(1.6rem, 3.2vw, 2.3rem) clamp(1.25rem, 2.5vw, 1.75rem);
		background: var(--surface-container-low);
		border-bottom: 1px solid var(--outline-hairline);
	}

	.header-row {
		display: flex;
		flex-wrap: wrap;
		align-items: flex-end;
		justify-content: space-between;
		gap: 0.9rem 1.5rem;
	}

	.header-copy {
		flex: 1 1 22rem;
		min-width: 0;
	}

	.header-copy h1 {
		font-size: var(--type-headline-emphasized);
		margin-bottom: 0.3rem;
	}

	.voice-body {
		display: flex;
		flex-direction: column;
		gap: 2rem;
		padding-bottom: 4.25rem;
	}

	.narrow {
		width: 100%;
		max-width: 54rem;
	}

	.loading-strip {
		display: flex;
		align-items: center;
		gap: 0.9rem;
		padding: 1.4rem 1.5rem;
		border-radius: var(--radius-2xl);
		background: var(--surface-container-low);
		color: var(--ink-secondary);
		font-weight: 500;
	}

	.studio-shell {
		background: var(--surface-container-low);
		border: 1px solid var(--outline-hairline);
		border-radius: var(--radius-2xl);
		padding: clamp(1.2rem, 2.8vw, 2rem);
	}

	.privacy-footer {
		display: flex;
		flex-direction: column;
		gap: 0.75rem;
		padding: 1.35rem 1.5rem;
		border-radius: var(--radius-xl);
		background: var(--surface-container-low);
		border: 1px solid var(--outline-hairline);
		font-size: var(--type-meta);
		color: var(--ink-muted);
		line-height: 1.65;
	}

	.privacy-footer h2 {
		margin: 0;
		font-size: var(--type-ui);
		font-weight: 700;
		color: var(--ink-secondary);
	}

	.privacy-footer p {
		margin: 0;
		max-width: var(--prose-max);
	}

	@media (prefers-contrast: more) {
		.studio-shell,
		.privacy-footer {
			border-color: var(--border-control);
		}
	}
</style>
