<!--
  Voice Lab (docs/website-redesign/04 section 11). Loading the page asks for no microphone and
  sends no audio. Collection is gated by the server flag; listening, deletion and withdrawal of
  existing recordings stay available when it is off.
-->
<script lang="ts">
	import { onMount, tick, untrack } from 'svelte';
	import TurnstileWidget from '$lib/components/TurnstileWidget.svelte';
	import VoiceRecorder from '$lib/components/voice/VoiceRecorder.svelte';
	import VoiceRecordings from '$lib/components/voice/VoiceRecordings.svelte';
	import {
		ApiError,
		createRecording,
		getFeatures,
		getSession,
		getVoiceConsent,
		listVoicePrompts,
		uploadRecording,
		type Features,
		type SessionUser
	} from '$lib/client/api';
	import {
		readSessionConsent,
		voiceConsentKey,
		writeSessionConsent
	} from '$lib/client/sessionConsent';
	import { pickText } from '$lib/i18n';
	import { usePreferences } from '$lib/preferences.svelte';
	import { REGION_OPTIONS } from '$lib/vocabTaxonomy';
	import { formatNumber } from '$lib/voice/format';
	import { describePrompt, type PromptKind } from '$lib/voice/prompt';
	import type { EncodedRecording } from '$lib/voice/wavEncoder';

	const prefs = usePreferences();
	const t = (en: string, ne: string) => pickText(prefs.locale, en, ne);

	interface Consent {
		versionId: string;
		locale: 'en' | 'ne';
		body: Record<string, string>;
	}

	type Prompt = { id: string; payload: Record<string, unknown> };

	let ready = $state(false);
	let features = $state<Features | null>(null);
	let user = $state<SessionUser | null>(null);
	let hasVoiceSession = $state(false);
	let turnstileToken = $state('');
	let turnstileReset = $state(0);

	let consent = $state<Consent | null>(null);
	let consentState = $state<'loading' | 'ready' | 'failed'>('loading');
	// Single explicit consent checkbox placed directly above Submit; never pre-ticked.
	let consentAccepted = $state(false);
	let consentMissing = $state(false);

	let prompts = $state<Prompt[]>([]);
	let promptState = $state<'loading' | 'ready' | 'failed'>('loading');
	let attempt = $state(0);
	let variety = $state('');
	let take = $state<EncodedRecording | null>(null);
	let submitting = $state(false);
	let submitProblem = $state('');
	let sent = $state<{ points: number } | null>(null);
	let refreshKey = $state(0);

	let nextButton = $state<HTMLButtonElement>();
	let promptElement = $state<HTMLElement>();

	const collection = $derived(features?.voice.collection === true);
	const guestAllowed = $derived(features?.voice.guestCollection === true);
	const contributing = $derived(collection && (user !== null || guestAllowed));
	const needsTurnstile = $derived(!user && Boolean(features?.turnstileSiteKey));
	const anySignInMethod = $derived(
		Boolean(features?.signIn.google || features?.signIn.github || features?.signIn.email)
	);
	const current = $derived(prompts[0] ? { id: prompts[0].id, ...describePrompt(prompts[0].payload) } : null);
	const consented = $derived(consentAccepted);

	const kindLabels: Record<PromptKind, [string, string]> = {
		nepali_sentence: ['Nepali sentence, Devanagari', 'नेपाली वाक्य, देवनागरी'],
		numbers_words: ['Nepali words or numbers', 'नेपाली शब्द वा अङ्क'],
		romanized: ['Romanized Nepali, spoken in Nepali', 'रोमन लिपिको नेपाली, नेपालीमै बोल्ने'],
		english: ['English speech, read in English', 'अङ्ग्रेजी बोली, अङ्ग्रेजीमै पढ्ने'],
		latin: ['Latin script, read exactly as written', 'रोमन लिपि, लेखिएजस्तै पढ्ने']
	};

	const regionGroups = [
		{ group: 'variety', en: 'Language varieties', ne: 'भाषिका' },
		{ group: 'province', en: 'Provinces', ne: 'प्रदेश' }
	] as const;

	async function loadPrompts() {
		promptState = 'loading';
		try {
			prompts = (await listVoicePrompts(20)).prompts;
			attempt += 1;
			take = null;
			promptState = 'ready';
		} catch (error) {
			promptState = 'failed';
			handleShared(error);
		}
	}

	onMount(async () => {
		const [featureResult, sessionResult] = await Promise.allSettled([getFeatures(), getSession()]);
		features = featureResult.status === 'fulfilled' ? featureResult.value : null;
		user = sessionResult.status === 'fulfilled' ? sessionResult.value.user : null;
		hasVoiceSession =
			sessionResult.status === 'fulfilled' &&
			(sessionResult.value.user !== null || sessionResult.value.hasVoiceSession === true);
		ready = true;
		if (features?.voice.collection && (user || features.voice.guestCollection)) await loadPrompts();
	});

	let consentRequest = 0;

	async function loadConsent(locale: 'en' | 'ne') {
		const request = ++consentRequest;
		consentState = 'loading';
		try {
			const result = (await getVoiceConsent(locale)).consent;
			if (request !== consentRequest) return;
			consent = { versionId: result.versionId, locale, body: result.body };
			consentAccepted = readSessionConsent(voiceConsentKey(result.versionId));
			consentState = 'ready';
		} catch {
			if (request !== consentRequest) return;
			consent = null;
			consentState = 'failed';
		}
	}

	$effect(() => {
		const locale = prefs.locale;
		untrack(() => void loadConsent(locale));
	});

	/** Failures that change what the page as a whole may offer. */
	function handleShared(error: unknown) {
		if (!(error instanceof ApiError)) return;
		if (error.status === 401) user = null;
		if (error.code === 'voice_collection_disabled' && features) {
			features = { ...features, voice: { collection: false } };
		}
	}

	function explain(error: unknown): string {
		if (!(error instanceof ApiError)) return t('Sending failed. Please try again.', 'पठाउन सकिएन। फेरि प्रयास गर्नुहोस्।');
		const wait = formatNumber(Math.ceil((error.retryAfter ?? 60) / 60), prefs.locale);
		const messages: Record<string, [string, string]> = {
			consent_outdated: [
				'The consent wording has changed. Please review it and tick the consent box again.',
				'सहमतिको पाठ बदलिएको छ। कृपया हेरेर सहमति बाकसमा फेरि चिन्ह लगाउनुहोस्।'
			],
			consent_required: ['Tick the consent box above Submit before uploading.', 'अपलोड गर्नुअघि पठाउनुहोस् माथिको सहमति बाकसमा चिन्ह लगाउनुहोस्।'],
			audio_rejected: [
				'The server refused this recording. Please record it again.',
				'सर्भरले यो रेकर्डिङ स्वीकार गरेन। कृपया फेरि रेकर्ड गर्नुहोस्।'
			],
			duplicate: ['This exact recording was already uploaded.', 'ठ्याक्कै यही रेकर्डिङ पहिले नै अपलोड भइसकेको छ।'],
			rate_limited: [`Too many uploads. Try again in about ${wait} minutes.`, `धेरै अपलोड भयो। करिब ${wait} मिनेटपछि प्रयास गर्नुहोस्।`],
			quota_exceeded: [
				'Your recording storage is full. Delete a recording below to make room.',
				'तपाईंको रेकर्डिङ भण्डारण भरियो। ठाउँ बनाउन तलबाट रेकर्डिङ मेटाउनुहोस्।'
			],
			task_unavailable: ['That prompt is no longer open. Skip to another one.', 'त्यो वाक्य अब खुला छैन। अर्कोमा जानुहोस्।'],
			reservation_expired: ['The upload took too long. Press Submit again.', 'अपलोडमा धेरै समय लाग्यो। फेरि पठाउनुहोस्।'],
			voice_collection_disabled: ['Voice collection has just been closed. Nothing was stored.', 'स्वर सङ्कलन भर्खरै बन्द भयो। केही पनि सुरक्षित भएन।'],
			turnstile_failed: [
				'Please complete the human verification check and press Submit again.',
				'कृपया मानव प्रमाणीकरण पूरा गरेर फेरि पठाउनुहोस् थिच्नुहोस्।'
			],
			network_error: [
				'The connection dropped. Check My voice recordings before sending again.',
				'जडान टुट्यो। फेरि पठाउनुअघि मेरा स्वर रेकर्डिङ हेर्नुहोस्।'
			]
		};
		const known = messages[error.code];
		return known ? t(...known) : t('Sending failed. Please try again.', 'पठाउन सकिएन। फेरि प्रयास गर्नुहोस्।');
	}

	async function submit() {
		if (!take || take.errors.length > 0 || !current || submitting) return;
		submitProblem = '';
		consentMissing = !consented;
		if (consentMissing) {
			document.getElementById('voice-consent')?.focus();
			return;
		}
		if (!consent) return;
		if (needsTurnstile && !turnstileToken) {
			submitProblem = t(
				'Complete the anti-spam verification below before submitting.',
				'पठाउनुअघि तलको स्प्याम-रोकथाम प्रमाणीकरण पूरा गर्नुहोस्।'
			);
			return;
		}
		submitting = true;
		const taskId = current.id;
		const wav = take.wav;
		try {
			const { recording } = await createRecording({
				taskId,
				variety: variety || undefined,
				turnstileToken: !user && turnstileToken ? turnstileToken : undefined,
				consent: {
					versionId: consent.versionId,
					locale: consent.locale,
					store: true,
					trainingEval: true,
					publicDataset: false,
					attribution: false,
					adultConfirmed: true
				}
			});
			const result = await uploadRecording(recording.id, wav);
			sent = { points: result.pointsPending };
			prompts = prompts.filter((prompt) => prompt.id !== taskId);
			take = null;
			hasVoiceSession = true;
			refreshKey += 1;
			if (!user) {
				turnstileToken = '';
				turnstileReset += 1;
			}
			await tick();
			nextButton?.focus();
		} catch (error) {
			submitProblem = explain(error);
			handleShared(error);
			if (!user) {
				turnstileToken = '';
				turnstileReset += 1;
			}
			if (error instanceof ApiError && error.code === 'consent_outdated') {
				if (consent) writeSessionConsent(voiceConsentKey(consent.versionId), false);
				consentAccepted = false;
				void loadConsent(prefs.locale);
			}
		} finally {
			submitting = false;
		}
	}

	async function next() {
		sent = null;
		submitProblem = '';
		if (prompts.length === 0) await loadPrompts();
		await tick();
		promptElement?.focus();
	}

	async function skip() {
		take = null;
		submitProblem = '';
		// The skipped prompt goes to the back; a new attempt drops its audio.
		prompts = [...prompts.slice(1), prompts[0]];
		attempt += 1;
		await tick();
		promptElement?.focus();
	}
</script>

<svelte:head>
	<title>{t('Voice Lab: Akshar', 'स्वर प्रयोगशाला: अक्षर')}</title>
	<meta
		name="description"
		content={t(
			'Read short Nepali prompts aloud to help build open Nepali speech technology. Optional, adults only, with separate explicit consent.',
			'खुला नेपाली बोली प्रविधि बनाउन छोटा नेपाली वाक्य पढ्नुहोस्। ऐच्छिक, वयस्कका लागि मात्र, छुट्टै स्पष्ट सहमतिसहित।'
		)}
	/>
</svelte:head>

<section class="page-header">
	<div class="container">
		<h1>{t('Voice Lab', 'स्वर प्रयोगशाला')}</h1>
		<p class="lead">
			{t(
				'Read a short prompt aloud to help Nepali speech technology. Speaking is optional, for adults, and nothing is sent until you press Submit.',
				'नेपाली बोली प्रविधिलाई सहयोग गर्न छोटो वाक्य पढेर सुनाउनुहोस्। बोल्नु ऐच्छिक हो, वयस्कका लागि हो, र तपाईंले पठाउनुहोस् नथिचेसम्म केही पनि पठाइँदैन।'
			)}
		</p>
	</div>
</section>

<div class="container voice-body">
	{#if !ready}
		<p role="status">{t('Checking Voice Lab status.', 'स्वर प्रयोगशालाको अवस्था जाँच गरिँदैछ।')}</p>
		<noscript>
			<p>{t('Voice Lab needs JavaScript.', 'स्वर प्रयोगशालालाई JavaScript चाहिन्छ।')}</p>
		</noscript>
	{:else}
		{#if !collection}
			<section class="callout" aria-labelledby="closed-heading">
				<h2 id="closed-heading">
					{features
						? t('Voice collection is not open yet', 'स्वर सङ्कलन अझै खुला छैन')
						: t('Voice Lab cannot be reached right now', 'अहिले स्वर प्रयोगशालासँग जडान हुन सकेन')}
				</h2>
				<p>
					{features
						? t(
								'Public recording stays switched off until the consent wording has passed legal review and moderators are ready to check recordings. No audio is accepted until then.',
								'सहमतिको पाठ कानुनी समीक्षाबाट पारित नहुँदासम्म र रेकर्डिङ जाँच्ने मोडरेटर तयार नहुँदासम्म सार्वजनिक रेकर्डिङ बन्द रहन्छ। तबसम्म कुनै अडियो लिइँदैन।'
							)
						: t(
								'No audio can be sent. Please try again later.',
								'कुनै अडियो पठाउन सकिँदैन। कृपया पछि फेरि प्रयास गर्नुहोस्।'
							)}
				</p>
				{#if features}
					<p class="operator-note">
						{t(
							'For whoever runs this site: after the consent review is complete, start the API with',
							'यो साइट चलाउनेका लागि: सहमति समीक्षा पूरा भएपछि API यी सेटिङसहित सुरु गर्नुहोस्:'
						)}
						<code>AKSHAR_VOICE_PUBLIC_COLLECTION_ENABLED=true</code>
						{t('and a private', 'र एउटा गोप्य')}
						<code>AKSHAR_VOICE_MASTER_KEY</code>{t(
							', and name at least one moderator. The microphone test below works either way and sends nothing.',
							', अनि कम्तीमा एक मोडरेटर तोक्नुहोस्। तलको माइक्रोफोन परीक्षण दुवै अवस्थामा चल्छ र केही पठाउँदैन।'
						)}
					</p>
				{/if}
				<p>
					<a href="/playground">{t('Help without speaking on the Playground', 'नबोलीकन प्रयोगशालाबाट सहयोग गर्नुहोस्')}</a>
				</p>
				{#if !user && features?.accounts}
					<p>
						<a href="/signin?returnTo=/voice">{t('Sign in to manage earlier recordings', 'पहिलेका रेकर्डिङ व्यवस्थापन गर्न साइन इन गर्नुहोस्')}</a>
					</p>
				{/if}
			</section>
		{:else if !user && !guestAllowed}
			<section class="card stack-sm narrow" aria-labelledby="signin-heading">
				<h2 id="signin-heading">{t('Sign in to record', 'रेकर्ड गर्न साइन इन गर्नुहोस्')}</h2>
				<p>
					{t(
						'Voice recordings need a verified account, so that your consent is on record and you can later delete a recording or withdraw.',
						'स्वर रेकर्डिङका लागि प्रमाणित खाता चाहिन्छ, ताकि तपाईंको सहमति अभिलेखमा रहोस् र पछि रेकर्डिङ मेटाउन वा सहमति फिर्ता लिन सक्नुहोस्।'
					)}
				</p>
				<div class="row-wrap">
					<a class="btn btn-primary" href="/signin?returnTo=/voice">{t('Sign in', 'साइन इन')}</a>
					<a href="/playground">{t('Help without an account', 'खाता बिना सहयोग गर्नुहोस्')}</a>
				</div>
			</section>
		{/if}

		{#if contributing}
			{#if !user && anySignInMethod}
				<p class="callout narrow">
					{t(
						'You can record right away as a guest. Sign in if you want to collect verified points and manage recordings across devices.',
						'तपाईं अतिथिका रूपमा तुरुन्तै रेकर्ड गर्न सक्नुहुन्छ। प्रमाणित अङ्क जोड्न र अन्य उपकरणबाट रेकर्डिङ व्यवस्थापन गर्न चाहे साइन इन गर्नुहोस्।'
					)}
					<a href="/signin?returnTo=/voice">{t('Sign in', 'साइन इन')}</a>
				</p>
			{/if}

			<section class="card stack-md narrow" aria-labelledby="record-heading">
				<h2 id="record-heading">{t('Read and record', 'पढ्नुहोस् र रेकर्ड गर्नुहोस्')}</h2>

				{#if sent}
					<div class="callout callout-forest" role="status">
						<p>
							{t('Uploaded. It now waits for a moderator.', 'अपलोड भयो। अब मोडरेटरको समीक्षा पर्खिँदैछ।')}
							{#if sent.points > 0}
								{t(
									`Pending points: ${formatNumber(sent.points, prefs.locale)}.`,
									`पर्खाइमा रहेका अङ्क: ${formatNumber(sent.points, prefs.locale)}।`
								)}
							{/if}
						</p>
					</div>
					<button bind:this={nextButton} type="button" class="btn btn-primary self-start" onclick={next}>
						{t('Next prompt', 'अर्को वाक्य')}
					</button>
				{:else if promptState === 'loading'}
					<p role="status">{t('Loading prompts.', 'वाक्यहरू लोड हुँदैछन्।')}</p>
				{:else if promptState === 'failed'}
					<p role="alert">{t('Prompts could not be loaded.', 'वाक्यहरू लोड हुन सकेनन्।')}</p>
					<button type="button" class="btn btn-outline self-start" onclick={loadPrompts}>
						{t('Try again', 'फेरि प्रयास गर्नुहोस्')}
					</button>
				{:else if !current}
					<p>{t('There are no open prompts for you right now. Thank you.', 'अहिले तपाईंका लागि कुनै खुला वाक्य छैन। धन्यवाद।')}</p>
					<button type="button" class="btn btn-outline self-start" onclick={loadPrompts}>
						{t('Check again', 'फेरि हेर्नुहोस्')}
					</button>
				{:else}
					<div class="prompt" bind:this={promptElement} tabindex="-1">
						<span class="badge">{t(...kindLabels[current.kind])}</span>
						<p class="prompt-text" lang={current.kind === 'english' || current.kind === 'latin' ? 'en' : current.kind === 'romanized' ? 'ne-Latn' : 'ne'}>
							{current.text}
						</p>
						{#if current.reference}
							<p class="reference">
								{t('Say it in Nepali:', 'नेपालीमा यसो भन्नुहोस्:')}
								<span lang="ne">{current.reference}</span>
							</p>
						{/if}
					</div>

					<div class="form-field">
						<label for="variety">{t('Your variety or region (optional)', 'तपाईंको भाषिका वा क्षेत्र (ऐच्छिक)')}</label>
						<select id="variety" bind:value={variety} disabled={submitting} aria-describedby="variety-hint">
							<option value="">{t('Prefer not to say', 'भन्न चाहन्नँ')}</option>
							{#each regionGroups as { group, en, ne } (group)}
								<optgroup label={t(en, ne)}>
									{#each REGION_OPTIONS.filter((r) => r.group === group && r.id !== 'other') as region (region.id)}
										<option value={region.id}>{prefs.locale === 'ne' ? region.labelNe : region.labelEn}</option>
									{/each}
								</optgroup>
							{/each}
							<option value="other">{t('Somewhere else', 'अन्यत्र')}</option>
						</select>
						<span id="variety-hint" class="form-hint">
							{t('Choose only if you want to. We never guess it.', 'चाहनुहुन्छ भने मात्र रोज्नुहोस्। हामी अनुमान गर्दैनौं।')}
						</span>
					</div>

					{#key `${current.id}:${attempt}`}
						<VoiceRecorder
							locale={prefs.locale}
							minSeconds={current.minSeconds}
							maxSeconds={current.maxSeconds}
							primary
							disabled={submitting}
							onTake={(value) => {
								take = value;
								submitProblem = '';
							}}
						/>
					{/key}

					{#if submitProblem}
						<p class="callout callout-crimson" role="alert">{submitProblem}</p>
					{/if}

					<div class="actions">
						{#if consentState === 'failed'}
							<div class="callout callout-amber" role="alert">
								<p>{t('The consent wording could not be loaded, so nothing can be sent right now.', 'सहमतिको पाठ लोड हुन सकेन, त्यसैले अहिले केही पठाउन सकिँदैन।')}</p>
								<button type="button" class="btn btn-outline btn-sm" onclick={() => loadConsent(prefs.locale)}>
									{t('Try again', 'फेरि प्रयास गर्नुहोस्')}
								</button>
							</div>
						{:else}
							<div class="consent-inline">
								<label class="checkbox-row">
									<input
										id="voice-consent"
										type="checkbox"
										bind:checked={consentAccepted}
										disabled={submitting || !consent}
										aria-invalid={consentMissing && !consentAccepted}
										aria-describedby="consent-error"
										onchange={() => {
											if (consent) writeSessionConsent(voiceConsentKey(consent.versionId), consentAccepted);
											if (consentAccepted) consentMissing = false;
										}}
									/>
									<span>
										{t(
											'I am 18 or older and agree that Akshar may store my recordings from this session (non-public by default) and use them to train and evaluate Nepali speech technology. I can delete or withdraw any recording anytime. (Remembered for this session — uncheck anytime.)',
											'म १८ वर्ष वा सोभन्दा माथिको छु र अक्षरले यस सत्रका मेरा रेकर्डिङहरू (पूर्वनिर्धारित रूपमा निजी) सुरक्षित राख्न तथा नेपाली बोली प्रविधिको तालिम र मूल्याङ्कनमा प्रयोग गर्न सहमति दिन्छु। म कुनै पनि रेकर्डिङ जुनसुकै बेला मेटाउन वा फिर्ता लिन सक्छु। (यो सत्रका लागि याद राखिन्छ — जुनसुकै बेला हटाउन सकिन्छ।)'
										)}
									</span>
								</label>
								{#if consentMissing && !consentAccepted}
									<p id="consent-error" class="field-error" role="alert">
										{t('Tick the consent box above before submitting.', 'पठाउनुअघि माथिको सहमति बाकसमा चिन्ह लगाउनुहोस्।')}
									</p>
								{:else}
									<span id="consent-error" class="sr-only"></span>
								{/if}
								{#if consent}
									<details class="consent-details" lang={consent.locale}>
										<summary>{t('Read full consent & privacy details', 'पूर्ण सहमति र गोपनीयता विवरण पढ्नुहोस्')}</summary>
										<div class="consent-details-body">
											<p>{consent.body.intro}</p>
											<ul>
												<li>{consent.body.adultConfirmed}</li>
												<li>{consent.body.store}</li>
												<li>{consent.body.trainingEval}</li>
											</ul>
											<p>{consent.body.deletion}</p>
											<p>
												{t(
													'Default recordings are non-public. Already-trained model weights cannot be selectively unlearned after training.',
													'रेकर्डिङ पूर्वनिर्धारित रूपमा सार्वजनिक हुँदैनन्। पहिले नै तालिम पाइसकेको मोडेलबाट कुनै एक रेकर्डिङको प्रभाव हटाउन सकिँदैन।'
												)}
											</p>
										</div>
									</details>
								{/if}
							</div>
						{/if}

						{#if take && needsTurnstile && features?.turnstileSiteKey}
							<TurnstileWidget
								siteKey={features.turnstileSiteKey}
								onToken={(tok) => (turnstileToken = tok)}
								resetKey={turnstileReset}
							/>
						{/if}
						{#if take}
							<button
								type="button"
								class="btn btn-primary"
								disabled={submitting || take.errors.length > 0 || !consent || (needsTurnstile && !turnstileToken)}
								onclick={submit}
							>
								{submitting ? t('Sending', 'पठाउँदै') : t('Submit recording', 'रेकर्डिङ पठाउनुहोस्')}
							</button>
							<p class="form-hint">
								{take.errors.length > 0
									? t('This recording would be refused. Record it again.', 'यो रेकर्डिङ स्वीकार हुँदैन। फेरि रेकर्ड गर्नुहोस्।')
									: t('Read the prompt differently? Record again before sending.', 'वाक्य फरक पढ्नुभयो? पठाउनुअघि फेरि रेकर्ड गर्नुहोस्।')}
							</p>
						{/if}
						<div class="row-wrap">
							<button type="button" class="btn btn-ghost" disabled={submitting || prompts.length < 2} onclick={skip}>
								{t('Skip prompt', 'यो वाक्य छोड्नुहोस्')}
							</button>
							<a href="/playground">{t('Prefer not to speak? Help on the Playground', 'बोल्न चाहनुहुन्न? प्रयोगशालाबाट सहयोग गर्नुहोस्')}</a>
						</div>
					</div>
				{/if}
			</section>
		{:else}
			<section class="stack-md narrow" aria-labelledby="test-heading">
				<h2 id="test-heading">{t('Microphone self-test', 'माइक्रोफोन परीक्षण')}</h2>
				<p>
					{t(
						'Record up to 10 seconds and play it back to check your microphone. The audio stays in this browser tab, is never uploaded, and is gone when you leave the page.',
						'माइक्रोफोन जाँच्न १० सेकेन्डसम्म रेकर्ड गरेर सुन्नुहोस्। अडियो यही ब्राउजर ट्याबमा रहन्छ, कहिल्यै अपलोड हुँदैन, र पृष्ठ छोड्दा हराउँछ।'
					)}
				</p>
				<VoiceRecorder locale={prefs.locale} maxSeconds={10} />
			</section>
		{/if}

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
	{/if}
</div>

<style>
	.operator-note {
		font-size: 0.875rem;
	}

	.operator-note code {
		overflow-wrap: anywhere;
	}

	.voice-body {
		display: flex;
		flex-direction: column;
		gap: 2.5rem;
		padding-bottom: 4rem;
	}

	.narrow {
		width: 100%;
		max-width: 48rem;
	}

	h2 {
		margin: 0;
	}

	p {
		margin: 0;
		max-width: var(--prose-max);
	}

	.callout {
		display: flex;
		flex-direction: column;
		align-items: flex-start;
		gap: 0.6rem;
	}

	.consent-inline {
		width: 100%;
		display: flex;
		flex-direction: column;
		gap: 0.45rem;
	}

	.checkbox-row {
		cursor: pointer;
		min-height: 44px;
		color: var(--ink-primary);
	}

	.consent-details {
		font-size: var(--type-meta);
		color: var(--ink-muted);
	}

	.consent-details summary {
		cursor: pointer;
		font-weight: 600;
		color: var(--ink-secondary);
		padding: 0.2rem 0;
	}

	.consent-details-body {
		margin-top: 0.45rem;
		padding: 0.75rem 0.9rem;
		border-radius: var(--radius-sm);
		background: var(--surface-container-low);
		border: 1px solid var(--border-subtle);
		display: flex;
		flex-direction: column;
		gap: 0.45rem;
	}

	.consent-details-body ul {
		margin: 0;
		padding-left: 1.2rem;
		display: flex;
		flex-direction: column;
		gap: 0.25rem;
	}

	.field-error {
		margin: 0;
		color: var(--status-danger);
		font-weight: 600;
		font-size: var(--type-ui);
	}

	.prompt {
		display: flex;
		flex-direction: column;
		align-items: flex-start;
		gap: 0.75rem;
		padding-bottom: 1rem;
		border-bottom: 1px solid var(--border-subtle);
	}

	.prompt .badge {
		white-space: normal;
	}

	.prompt-text {
		font-size: var(--type-h2);
		line-height: 1.7;
		color: var(--ink-primary);
		overflow-wrap: break-word;
	}

	.reference {
		color: var(--ink-secondary);
	}

	.actions {
		display: flex;
		flex-direction: column;
		align-items: flex-start;
		gap: 0.75rem;
		padding-top: 1rem;
		border-top: 1px solid var(--border-subtle);
	}

	.actions .btn {
		min-height: 48px;
	}

	.self-start {
		align-self: flex-start;
	}
</style>
