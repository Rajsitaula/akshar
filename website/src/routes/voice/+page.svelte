<!--
  Voice Lab (docs/website-redesign/04 section 11). Loading the page asks for no microphone and
  sends no audio. One single-line session consent checkbox sits right above Record, Stop
  automatically sends valid recordings and advances to the next prompt, and full privacy/deletion
  disclosures live calmly at the bottom of the page.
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
	// Single 1-line consent checkbox above Record; never pre-ticked, remembered for the session.
	let consentAccepted = $state(false);
	let consentMissing = $state(false);

	let prompts = $state<Prompt[]>([]);
	let promptState = $state<'loading' | 'ready' | 'failed'>('loading');
	let attempt = $state(0);
	let variety = $state('');
	let take = $state<EncodedRecording | null>(null);
	let submitting = $state(false);
	let submitProblem = $state('');
	let sessionSentCount = $state(0);
	let lastSent = $state<{ points: number; count: number } | null>(null);
	let refreshKey = $state(0);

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
		const retrySec = Math.max(1, Math.ceil(error.retryAfter ?? 15));
		const waitEn = retrySec < 60 ? `${formatNumber(retrySec, prefs.locale)} seconds` : `${formatNumber(Math.ceil(retrySec / 60), prefs.locale)} minutes`;
		const waitNe = retrySec < 60 ? `${formatNumber(retrySec, prefs.locale)} सेकेन्ड` : `${formatNumber(Math.ceil(retrySec / 60), prefs.locale)} मिनेट`;
		const messages: Record<string, [string, string]> = {
			consent_outdated: [
				'The consent wording has changed. Please tick the consent box again.',
				'सहमतिको पाठ बदलिएको छ। कृपया सहमति बाकसमा फेरि चिन्ह लगाउनुहोस्।'
			],
			consent_required: [
				'Tick the 1-line consent box above Record before sending.',
				'पठाउनुअघि रेकर्ड माथिको सहमति बाकसमा चिन्ह लगाउनुहोस्।'
			],
			audio_rejected: [
				'The server refused this recording. Please record it again.',
				'सर्भरले यो रेकर्डिङ स्वीकार गरेन। कृपया फेरि रेकर्ड गर्नुहोस्।'
			],
			duplicate: ['This exact recording was already uploaded.', 'ठ्याक्कै यही रेकर्डिङ पहिले नै अपलोड भइसकेको छ।'],
			rate_limited: [`Too many uploads. Try again in about ${waitEn}.`, `धेरै अपलोड भयो। करिब ${waitNe}पछि प्रयास गर्नुहोस्।`],
			quota_exceeded: [
				'Your recording storage is full. Delete a recording below to make room.',
				'तपाईंको रेकर्डिङ भण्डारण भरियो। ठाउँ बनाउन तलबाट रेकर्डिङ मेटाउनुहोस्।'
			],
			task_unavailable: ['That prompt is no longer open. Skip to another one.', 'त्यो वाक्य अब खुला छैन। अर्कोमा जानुहोस्।'],
			reservation_expired: ['The upload took too long. Press Send again.', 'अपलोडमा धेरै समय लाग्यो। फेरि पठाउनुहोस्।'],
			voice_collection_disabled: ['Voice collection has just been closed. Nothing was stored.', 'स्वर सङ्कलन भर्खरै बन्द भयो। केही पनि सुरक्षित भएन।'],
			turnstile_failed: [
				'Please complete the human verification check and press Send again.',
				'कृपया मानव प्रमाणीकरण पूरा गरेर फेरि पठाउनुहोस् थिच्नुहोस्।'
			],
			network_error: [
				'The connection dropped. Check My voice recordings below before sending again.',
				'जडान टुट्यो। फेरि पठाउनुअघि तल मेरा स्वर रेकर्डिङ हेर्नुहोस्।'
			]
		};
		const known = messages[error.code];
		return known ? t(...known) : t('Sending failed. Please try again.', 'पठाउन सकिएन। फेरि प्रयास गर्नुहोस्।');
	}

	function ensureReadyToRecord(): boolean {
		submitProblem = '';
		if (!consented || !consent) {
			consentMissing = true;
			document.getElementById('voice-consent')?.focus();
			return false;
		}
		consentMissing = false;
		return true;
	}

	function handleTake(value: EncodedRecording | null) {
		take = value;
		submitProblem = '';
		if (value && value.errors.length === 0) {
			void submit(value);
		}
	}

	async function submit(recordingTake: EncodedRecording | null = take) {
		if (!recordingTake || recordingTake.errors.length > 0 || !current || submitting) return;
		submitProblem = '';
		consentMissing = !consented;
		if (consentMissing) {
			document.getElementById('voice-consent')?.focus();
			return;
		}
		if (!consent) return;
		if (needsTurnstile && !turnstileToken) {
			submitProblem = t(
				'Complete the human verification check below, then tap Send recording.',
				'तलको मानव प्रमाणीकरण पूरा गरेर रेकर्डिङ पठाउनुहोस् थिच्नुहोस्।'
			);
			return;
		}
		submitting = true;
		const taskId = current.id;
		const wav = recordingTake.wav;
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
			sessionSentCount += 1;
			lastSent = { points: result.pointsPending, count: sessionSentCount };
			prompts = prompts.filter((prompt) => prompt.id !== taskId);
			take = null;
			attempt += 1;
			hasVoiceSession = true;
			refreshKey += 1;
			if (!user) {
				turnstileToken = '';
				turnstileReset += 1;
			}
			if (prompts.length === 0) {
				await loadPrompts();
			}
			await tick();
			promptElement?.focus();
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
			'Read short Nepali prompts aloud to help build open Nepali speech technology. Optional, adults only, with one-time session consent.',
			'खुला नेपाली बोली प्रविधि बनाउन छोटा नेपाली वाक्य पढ्नुहोस्। ऐच्छिक, वयस्कका लागि मात्र, एक पटकको सत्र सहमतिसहित।'
		)}
	/>
</svelte:head>

<section class="page-header compact-header">
	<div class="container">
		<h1>{t('Voice Lab', 'स्वर प्रयोगशाला')}</h1>
		<p class="lead">
			{t(
				'Read the sentence aloud and tap Stop & send — the next sentence loads automatically.',
				'वाक्य पढेर सुनाउनुहोस् र रोकेर पठाउनुहोस् थिच्नुहोस् — अर्को वाक्य आफैँ आउँछ।'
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
			<section class="card stack-md narrow" aria-labelledby="record-heading">
				<div class="card-top-row">
					<h2 id="record-heading">{t('Read and record', 'पढ्नुहोस् र रेकर्ड गर्नुहोस्')}</h2>
					{#if lastSent}
						<p class="sent-pill" role="status">
							{t(
								`✓ Sent (${formatNumber(lastSent.count, prefs.locale)})`,
								`✓ पठाइयो (${formatNumber(lastSent.count, prefs.locale)})`
							)}
							{#if lastSent.points > 0}
								· +{formatNumber(lastSent.points, prefs.locale)} {t('pts', 'अङ्क')}
							{/if}
						</p>
					{/if}
				</div>

				{#if promptState === 'loading'}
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

					<!-- Single 1-line consent checkbox directly above the first recording start, valid for the entire session -->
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
										'I am 18+ and consent to store & use my recordings this session for Nepali speech tech (private by default, removable anytime).',
										'म १८+ छु र यस सत्रका मेरा रेकर्डिङ नेपाली बोली प्रविधिमा (निजी, जुनसुकै बेला मेटाउन मिल्ने) प्रयोग गर्न सहमत छु।'
									)}
								</span>
							</label>
							{#if consentMissing && !consentAccepted}
								<p id="consent-error" class="field-error" role="alert">
									{t('Tick the consent box above before recording.', 'रेकर्ड गर्नुअघि माथिको सहमति बाकसमा चिन्ह लगाउनुहोस्।')}
								</p>
							{:else}
								<span id="consent-error" class="sr-only"></span>
							{/if}
						</div>
					{/if}

					{#if needsTurnstile && features?.turnstileSiteKey}
						<TurnstileWidget
							siteKey={features.turnstileSiteKey}
							onToken={(tok) => (turnstileToken = tok)}
							resetKey={turnstileReset}
						/>
					{/if}

					{#key `${current.id}:${attempt}`}
						<VoiceRecorder
							locale={prefs.locale}
							minSeconds={current.minSeconds}
							maxSeconds={current.maxSeconds}
							primary
							autoSubmit
							hideValidTake={!submitProblem}
							disabled={submitting || consentState === 'failed'}
							beforeStart={ensureReadyToRecord}
							onTake={handleTake}
						/>
					{/key}

					{#if submitting}
						<p class="sending-note" role="status">
							{t('Sending recording and loading next sentence…', 'रेकर्डिङ पठाएर अर्को वाक्य लोड गरिँदैछ…')}
						</p>
					{/if}

					{#if submitProblem}
						<p class="callout callout-crimson" role="alert">{submitProblem}</p>
						{#if take && take.errors.length === 0}
							<button
								type="button"
								class="btn btn-primary self-start"
								disabled={submitting || !consent || (needsTurnstile && !turnstileToken)}
								onclick={() => void submit(take)}
							>
								{submitting ? t('Sending…', 'पठाउँदै…') : t('Send recording', 'रेकर्डिङ पठाउनुहोस्')}
							</button>
						{/if}
					{/if}

					<div class="actions">
						<div class="row-wrap action-bar">
							<button type="button" class="btn btn-ghost" disabled={submitting || prompts.length < 2} onclick={skip}>
								{t('Skip sentence', 'अर्को वाक्यमा जानुहोस्')}
							</button>
							<label class="variety-inline">
								<span class="sr-only">{t('Your variety or region (optional)', 'तपाईंको भाषिका वा क्षेत्र (ऐच्छिक)')}</span>
								<select id="variety" bind:value={variety} disabled={submitting} aria-label={t('Your variety or region (optional)', 'तपाईंको भाषिका वा क्षेत्र (ऐच्छिक)')}>
									<option value="">{t('Region / variety (optional)', 'क्षेत्र / भाषिका (ऐच्छिक)')}</option>
									{#each regionGroups as { group, en, ne } (group)}
										<optgroup label={t(en, ne)}>
											{#each REGION_OPTIONS.filter((r) => r.group === group && r.id !== 'other') as region (region.id)}
												<option value={region.id}>{prefs.locale === 'ne' ? region.labelNe : region.labelEn}</option>
											{/each}
										</optgroup>
									{/each}
									<option value="other">{t('Somewhere else', 'अन्यत्र')}</option>
								</select>
							</label>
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

		<!-- Calm privacy, consent, and deletion disclosure moved to the bottom of the page -->
		<section class="privacy-footer narrow" aria-labelledby="voice-privacy-heading">
			<h2 id="voice-privacy-heading">{t('Privacy, consent & deletion details', 'गोपनीयता, सहमति र मेटाउने विवरण')}</h2>
			{#if !user && contributing && anySignInMethod}
				<p>
					{t(
						'You are contributing as a guest. Sign in anytime to collect verified points and manage your recordings across devices:',
						'तपाईं अतिथिका रूपमा योगदान गर्दै हुनुहुन्छ। प्रमाणित अङ्क जोड्न र अन्य उपकरणबाट रेकर्डिङ व्यवस्थापन गर्न जुनसुकै बेला साइन इन गर्नुहोस्:'
					)}
					<a href="/signin?returnTo=/voice">{t('Sign in', 'साइन इन')}</a>
				</p>
			{/if}
			<p>
				{t(
					'Do not record other people’s voices, names, phone numbers, addresses, or private information. Speaking is optional — you can also contribute by typing on the',
					'अरू मानिसको आवाज, नाम, फोन नम्बर, ठेगाना वा कुनै निजी कुरा रेकर्ड नगर्नुहोस्। बोल्नु ऐच्छिक हो — तपाईं नबोलीकन टाइप गरेर पनि सहयोग गर्न सक्नुहुन्छ:'
				)}
				<a href="/playground">{t('Language Lab Playground', 'भाषा प्रयोगशाला')}</a>.
			</p>
			<p>
				{t(
					'Recordings are not public by default. You can request deletion or withdraw consent anytime from your profile or the list above, though the effect of a single recording cannot be removed from a model that has already been trained.',
					'रेकर्डिङ पूर्वनिर्धारित रूपमा सार्वजनिक हुँदैनन्। तपाईं आफ्नो प्रोफाइल वा माथिको सूचीबाट जुनसुकै बेला मेटाउन वा सहमति फिर्ता लिन अनुरोध गर्न सक्नुहुन्छ, तर पहिले नै तालिम पाइसकेको मोडेलबाट कुनै एक रेकर्डिङको प्रभाव हटाउन सकिँदैन।'
				)}
			</p>
			<p>
				{t(
					'Deleting removes your recording from our storage and from future datasets. Models already trained on it cannot unlearn it, and copies of already-published datasets cannot be recalled.',
					'मेटाउँदा तपाईंको रेकर्डिङ हाम्रो भण्डारण र भविष्यका डेटासेटबाट हट्छ। त्यसबाट पहिले नै तालिम पाइसकेको मोडेललाई त्यो बिर्साउन सकिँदैन, र पहिले नै सार्वजनिक भइसकेका डेटासेटका प्रतिलिपि फिर्ता लिन सकिँदैन।'
				)}
			</p>
			{#if consent}
				<details class="consent-details" lang={consent.locale}>
					<summary>{t('Full consent wording', 'पूर्ण सहमतिको पाठ')}</summary>
					<div class="consent-details-body">
						<p>{consent.body.intro}</p>
						<ul>
							<li>{consent.body.adultConfirmed}</li>
							<li>{consent.body.store}</li>
							<li>{consent.body.trainingEval}</li>
						</ul>
						<p>{consent.body.deletion}</p>
					</div>
				</details>
			{/if}
		</section>
	{/if}
</div>

<style>
	.compact-header {
		padding-block: 1.5rem 1.25rem;
	}

	.operator-note {
		font-size: 0.875rem;
	}

	.operator-note code {
		overflow-wrap: anywhere;
	}

	.voice-body {
		display: flex;
		flex-direction: column;
		gap: 2rem;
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

	.card-top-row {
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		justify-content: space-between;
		gap: 0.5rem 1rem;
	}

	.sent-pill {
		display: inline-flex;
		align-items: center;
		gap: 0.35rem;
		padding: 0.25rem 0.7rem;
		border-radius: 999px;
		background: color-mix(in srgb, var(--status-success) 12%, transparent);
		color: var(--status-success);
		font-size: var(--type-meta);
		font-weight: 700;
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
		gap: 0.35rem;
	}

	.checkbox-row {
		display: flex;
		align-items: flex-start;
		gap: 0.6rem;
		cursor: pointer;
		min-height: 44px;
		color: var(--ink-primary);
		font-size: var(--type-ui);
		line-height: 1.45;
	}

	.checkbox-row input[type='checkbox'] {
		margin-top: 0.2rem;
		flex-shrink: 0;
	}

	.sending-note {
		font-size: var(--type-ui);
		font-weight: 600;
		color: var(--ink-secondary);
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
		padding-top: 0.75rem;
		border-top: 1px solid var(--border-subtle);
	}

	.action-bar {
		width: 100%;
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		justify-content: space-between;
		gap: 0.75rem;
	}

	.variety-inline select {
		min-height: 40px;
		font-size: var(--type-meta);
		max-width: 100%;
	}

	.actions .btn {
		min-height: 44px;
	}

	.self-start {
		align-self: flex-start;
	}

	.privacy-footer {
		display: flex;
		flex-direction: column;
		gap: 0.75rem;
		padding-top: 1.5rem;
		border-top: 1px solid var(--border-subtle);
		font-size: var(--type-meta);
		color: var(--ink-muted);
		line-height: 1.65;
	}

	.privacy-footer h2 {
		font-size: var(--type-ui);
		font-weight: 700;
		color: var(--ink-secondary);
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
</style>
