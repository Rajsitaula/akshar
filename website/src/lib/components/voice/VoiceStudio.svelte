<!--
  Akshar Voice Studio used in both /voice and /playground.
  Default screen: the sentence in large letters, a big round record button, "Another sentence",
  one-line required consent with "Read more" for optional ticks and full legal text, and one quiet
  "More" menu for Speak freely, sentence kinds, send-automatically, speaker details, and Listen to others.
-->
<script lang="ts">
	import { tick, untrack } from 'svelte';
	import NepaliInput from '$lib/components/NepaliInput.svelte';
	import TurnstileWidget from '$lib/components/TurnstileWidget.svelte';
	import {
		ConnectedButtonGroup,
		ExpressiveLoadingIndicator,
		ExpressiveToggle,
		type ConnectedButtonItem
	} from '$lib/components/m3e';
	import SpeakerProfileCard from '$lib/components/voice/SpeakerProfileCard.svelte';
	import VoiceRecorder from '$lib/components/voice/VoiceRecorder.svelte';
	import { READ_SENTENCE_KINDS, VOICE_EXAMPLE_SENTENCE } from '$lib/components/voice/voicePlain';
	import {
		ApiError,
		createVoiceRecording,
		getVoiceConsent,
		listVoicePrompts,
		transcribeVoiceDraft,
		uploadRecording,
		type Features,
		type SessionUser,
		type SpeakerProfile,
		type VoicePromptItem,
		type VoiceRecordingMode
	} from '$lib/client/api';
	import {
		readSessionConsent,
		voiceConsentKey,
		writeSessionConsent
	} from '$lib/client/sessionConsent';
	import { pickText, type Locale } from '$lib/i18n';
	import { formatNumber } from '$lib/voice/format';
	import { describePrompt } from '$lib/voice/prompt';
	import type { EncodedRecording } from '$lib/voice/wavEncoder';

	interface Props {
		locale: Locale;
		features: Features | null;
		user: SessionUser | null;
		returnTo?: string;
		onSubmitted?: (event: {
			pointsPending: number;
			recordingMode: VoiceRecordingMode;
			hasVoiceSession: boolean;
		}) => void;
		onSignedOut?: () => void;
		onCollectionClosed?: () => void;
		onSwitchToVerify?: () => void;
	}

	let {
		locale,
		features,
		user,
		returnTo = '/playground?mode=voice_prompt',
		onSubmitted,
		onSignedOut,
		onCollectionClosed,
		onSwitchToVerify
	}: Props = $props();

	const uid = $props.id();
	const t = (en: string, ne: string) => pickText(locale, en, ne);

	interface ConsentDoc {
		versionId: string;
		locale: 'en' | 'ne';
		body: Record<string, string>;
	}

	let studioMode = $state<VoiceRecordingMode>('read_aloud');
	let selectedCategory = $state<string>('');
	let autoSendRead = $state<boolean>(true);

	const studioModeItems = $derived<ConnectedButtonItem[]>([
		{
			id: 'read_aloud',
			label: t('Read sentences', 'वाक्य पढ्नुहोस्'),
			lang: locale
		},
		{
			id: 'natural_speech',
			label: t('Speak freely', 'आफ्नै शब्दमा बोल्नुहोस्'),
			lang: locale
		}
	]);

	let consent = $state<ConsentDoc | null>(null);
	let consentState = $state<'loading' | 'ready' | 'failed'>('loading');
	let consentAccepted = $state(false);
	let consentMissing = $state(false);
	// Strictly unchecked by default: separate explicit opt-in for future public sharing.
	let allowPublicDataset = $state(false);
	let allowAttribution = $state(false);

	let prompts = $state<VoicePromptItem[]>([]);
	let promptState = $state<'loading' | 'ready' | 'failed'>('loading');
	let attempt = $state(0);

	let take = $state<EncodedRecording | null>(null);
	let transcribing = $state(false);
	let transcribeNote = $state('');
	let contributorTranscript = $state('');
	let transcriptInput = $state<ReturnType<typeof NepaliInput> | null>(null);

	let speakerProfile = $state<SpeakerProfile>({
		ageRange: 'prefer_not_to_say',
		gender: 'prefer_not_to_say',
		province: 'prefer_not_to_say',
		nativeLanguage: 'prefer_not_to_say',
		dialectAccent: 'prefer_not_to_say',
		recordingEnvironment: 'prefer_not_to_say'
	});

	let turnstileToken = $state('');
	let turnstileReset = $state(0);
	let submitting = $state(false);
	let submitProblem = $state('');
	let speakerShareReached = $state(false);
	let sessionSentCount = $state(0);
	let lastSent = $state<{ points: number; count: number } | null>(null);
	let promptHeadingEl = $state<HTMLElement | null>(null);

	const collection = $derived(features?.voice.collection === true);
	const guestAllowed = $derived(features?.voice.guestCollection === true);
	const contributing = $derived(collection && (user !== null || guestAllowed));
	const needsTurnstile = $derived(!user && Boolean(features?.turnstileSiteKey));

	const currentItem = $derived<VoicePromptItem | null>(prompts[0] ?? null);
	const currentPrompt = $derived.by(() => {
		if (!currentItem) return null;
		const described = describePrompt(currentItem.payload);
		const rawPromptEn = currentItem.payload?.promptEn;
		const promptEn = typeof rawPromptEn === 'string' ? rawPromptEn.trim() : '';
		return {
			id: currentItem.id,
			...described,
			promptEn
		};
	});

	let consentRequestSeq = 0;
	let promptRequestSeq = 0;
	let transcribeSeq = 0;

	async function loadConsent(loc: Locale) {
		const seq = ++consentRequestSeq;
		consentState = 'loading';
		try {
			const res = await getVoiceConsent(loc);
			if (seq !== consentRequestSeq) return;
			consent = {
				versionId: res.consent.versionId,
				locale: loc,
				body: res.consent.body
			};
			consentAccepted = readSessionConsent(voiceConsentKey(res.consent.versionId));
			consentState = 'ready';
		} catch {
			if (seq !== consentRequestSeq) return;
			consent = null;
			consentState = 'failed';
		}
	}

	async function loadPrompts() {
		if (!contributing) return;
		const seq = ++promptRequestSeq;
		promptState = 'loading';
		submitProblem = '';
		speakerShareReached = false;
		take = null;
		contributorTranscript = '';
		transcribeNote = '';
		try {
			const res = await listVoicePrompts({
				mode: studioMode,
				category: studioMode === 'read_aloud' && selectedCategory ? selectedCategory : undefined,
				limit: 20
			});
			if (seq !== promptRequestSeq) return;
			prompts = res.prompts ?? [];
			attempt += 1;
			promptState = 'ready';
		} catch (error) {
			if (seq !== promptRequestSeq) return;
			promptState = 'failed';
			handleSharedError(error);
		}
	}

	$effect(() => {
		const loc = locale;
		untrack(() => void loadConsent(loc));
	});

	$effect(() => {
		const readyToContribute = contributing;
		const mode = studioMode;
		const category = selectedCategory;
		void mode;
		void category;
		if (readyToContribute) {
			untrack(() => {
				void loadPrompts();
			});
		}
	});

	function handleSharedError(error: unknown) {
		if (!(error instanceof ApiError)) return;
		if (error.status === 401) onSignedOut?.();
		if (error.code === 'voice_collection_disabled') onCollectionClosed?.();
	}

	function explainAudioReason(reasonCode: string): [string, string] | null {
		switch (reasonCode) {
			case 'silent':
			case 'no_speech':
				return [
					'We could not hear your voice. Check your microphone and try again.',
					'बोली सुनिएन। माइक्रोफोन जाँचेर फेरि प्रयास गर्नुहोस्।'
				];
			case 'too_quiet':
			case 'low_volume':
				return [
					'The sound is too quiet. Speak closer to the phone and try again.',
					'आवाज धेरै मधुरो भयो। फोन नजिक बोलेर फेरि प्रयास गर्नुहोस्।'
				];
			case 'noisy':
			case 'excessive_noise':
			case 'low_snr':
				return [
					'There was too much background noise. Try again in a quieter spot.',
					'पृष्ठभूमिमा धेरै हल्ला सुनियो। अलि शान्त ठाउँमा फेरि रेकर्ड गर्नुहोस्।'
				];
			case 'clipped':
			case 'clipping':
			case 'distorted':
				return [
					'The sound was too loud and unclear. Hold the phone a little further away.',
					'आवाज धेरै चर्को भएर बुझिएन। फोन अलि टाढा राखेर फेरि प्रयास गर्नुहोस्।'
				];
			case 'cutoff':
			case 'truncated':
				return [
					'The start or end was cut off. Wait a moment before and after speaking.',
					'सुरु वा अन्त्य काटियो। बोल्नुअघि र पछि एकछिन पर्खनुहोस्।'
				];
			case 'too_short':
				return [
					'Too short. Please read the whole sentence clearly.',
					'धेरै छोटो भयो। पूरा वाक्य स्पष्टसँग पढ्नुहोस्।'
				];
			case 'too_long':
				return [
					'Too long. Please keep it shorter and try again.',
					'धेरै लामो भयो। अलि छोटो बोलेर फेरि प्रयास गर्नुहोस्।'
				];
			case 'duplicate':
			case 'near_duplicate':
				return [
					'This recording was already sent. Please record a new one.',
					'यो रेकर्डिङ पहिले नै पठाइसकिएको छ। कृपया नयाँ रेकर्ड गर्नुहोस्।'
				];
			default:
				return null;
		}
	}

	function explainError(error: unknown): string {
		if (!(error instanceof ApiError)) {
			return t('Could not send. Please try again.', 'पठाउन सकिएन। फेरि प्रयास गर्नुहोस्।');
		}
		if (locale === 'ne' && error.errorsNe.length > 0) {
			return error.errorsNe[0];
		}
		if (error.reasonCode) {
			const mapped = explainAudioReason(error.reasonCode);
			if (mapped) return t(...mapped);
		}
		const retrySec = Math.max(1, Math.ceil(error.retryAfter ?? 15));
		const waitEn =
			retrySec < 60
				? `${formatNumber(retrySec, locale)} seconds`
				: `${formatNumber(Math.ceil(retrySec / 60), locale)} minutes`;
		const waitNe =
			retrySec < 60
				? `${formatNumber(retrySec, locale)} सेकेन्ड`
				: `${formatNumber(Math.ceil(retrySec / 60), locale)} मिनेट`;

		const known: Record<string, [string, string]> = {
			consent_outdated: [
				'The consent wording was updated. Please tick the consent box again.',
				'सहमतिको पाठ अद्यावधिक भएको छ। कृपया सहमति बाकसमा फेरि चिह्न लगाउनुहोस्।'
			],
			consent_required: [
				'Please tick the consent box before recording or sending.',
				'रेकर्ड वा पठाउनुअघि सहमति बाकसमा चिह्न लगाउनुहोस्।'
			],
			audio_rejected: [
				error.errors[0] || 'The sound was not clear enough. Please record again.',
				'आवाज स्पष्ट भएन। कृपया फेरि स्पष्टसँग रेकर्ड गर्नुहोस्।'
			],
			duplicate: [
				'This recording was already sent. Please record a new one.',
				'यो रेकर्डिङ पहिले नै पठाइसकिएको छ। नयाँ रेकर्ड गर्नुहोस्।'
			],
			rate_limited: [
				`Too many recordings sent quickly. Try again in about ${waitEn}.`,
				`छोटो समयमा धेरै रेकर्डिङ पठाइयो। करिब ${waitNe}पछि फेरि प्रयास गर्नुहोस्।`
			],
			quota_exceeded: [
				'Your recording space is full. Delete an older recording to make room.',
				'तपाईंको रेकर्डिङ ठाउँ भरियो। ठाउँ बनाउन पुरानो रेकर्डिङ मेटाउनुहोस्।'
			],
			speaker_share_reached: [
				'Thank you! We need more voices from other people right now. You can still help by listening to others.',
				'धन्यवाद! अहिले अरू मानिसको आवाज पनि थप्नु छ। तपाईं अरूको आवाज सुनेर मद्दत गर्न सक्नुहुन्छ।'
			],
			task_unavailable: [
				'That sentence is no longer open. Try another sentence.',
				'यो वाक्य अब खुला छैन। अर्को वाक्य छान्नुहोस्।'
			],
			reservation_expired: [
				'That took too long to send. Press Send again.',
				'पठाउन ढिलो भयो। कृपया फेरि पठाउनुहोस् थिच्नुहोस्।'
			],
			voice_collection_disabled: [
				'Voice recording is closed right now. Nothing was sent.',
				'आवाज रेकर्डिङ अहिले बन्द छ। केही पनि पठाइएन।'
			],
			turnstile_failed: [
				'Complete the check below, then press Send again.',
				'तलको जाँच पूरा गरेर फेरि पठाउनुहोस् थिच्नुहोस्।'
			],
			network_error: [
				'No internet connection. Check your network and try again.',
				'इन्टरनेट जडान छैन। नेटवर्क जाँचेर फेरि प्रयास गर्नुहोस्।'
			]
		};
		const hit = known[error.code];
		if (hit) return t(...hit);
		return error.errors[0] ?? t('Could not send. Please try again.', 'पठाउन सकिएन। फेरि प्रयास गर्नुहोस्।');
	}

	function ensureReadyToRecord(): boolean {
		submitProblem = '';
		speakerShareReached = false;
		if (!consentAccepted || !consent) {
			consentMissing = true;
			document.getElementById(`${uid}-consent`)?.focus();
			return false;
		}
		consentMissing = false;
		return true;
	}

	async function runNaturalDraftTranscribe(wav: Blob) {
		const seq = ++transcribeSeq;
		transcribing = true;
		transcribeNote = '';
		try {
			const res = await transcribeVoiceDraft(wav);
			if (seq !== transcribeSeq) return;
			const draftText = (res.transcript ?? '').trim();
			if (draftText) {
				contributorTranscript = draftText;
				transcribeNote = t(
					'Check the words below and fix anything that does not match what you said.',
					'तल लेखिएको कुरा हेर्नुहोस् र आफूले बोलेको भन्दा फरक भए सच्याउनुहोस्।'
				);
			} else {
				transcribeNote = t(
					'Type what you said in Nepali below.',
					'तपाईंले बोल्नुभएको कुरा तल नेपालीमा लेख्नुहोस्।'
				);
			}
		} catch {
			if (seq !== transcribeSeq) return;
			transcribeNote = t(
				'Type what you said in Nepali below.',
				'तपाईंले बोल्नुभएको कुरा तल नेपालीमा लेख्नुहोस्।'
			);
		} finally {
			if (seq === transcribeSeq) transcribing = false;
		}
	}

	function handleTake(value: EncodedRecording | null) {
		take = value;
		submitProblem = '';
		speakerShareReached = false;
		if (!value) {
			transcribeSeq += 1;
			transcribing = false;
			transcribeNote = '';
			if (studioMode === 'natural_speech') contributorTranscript = '';
			return;
		}
		if (value.errors.length > 0) return;

		if (studioMode === 'read_aloud') {
			if (autoSendRead) {
				void submitTake(value);
			}
		} else {
			void runNaturalDraftTranscribe(value.wav);
		}
	}

	function speakerMetadataPayload(): Partial<SpeakerProfile> | undefined {
		const meta: Partial<SpeakerProfile> = {};
		let hasAny = false;
		for (const key of [
			'ageRange',
			'gender',
			'province',
			'nativeLanguage',
			'dialectAccent',
			'recordingEnvironment'
		] as const) {
			const val = speakerProfile[key];
			if (val && val !== 'prefer_not_to_say') {
				meta[key] = val;
				hasAny = true;
			}
		}
		return hasAny ? meta : undefined;
	}

	async function submitTake(recordingTake: EncodedRecording | null = take) {
		if (!recordingTake || recordingTake.errors.length > 0 || !currentPrompt || submitting) return;
		submitProblem = '';
		speakerShareReached = false;
		consentMissing = !consentAccepted;
		if (consentMissing || !consent) {
			document.getElementById(`${uid}-consent`)?.focus();
			return;
		}

		const cleanedTranscript = contributorTranscript.normalize('NFC').replace(/\s+/g, ' ').trim();
		if (studioMode === 'natural_speech') {
			if (!cleanedTranscript || !/[\u0900-\u097F]/.test(cleanedTranscript)) {
				submitProblem = t(
					'Please write what you said in Nepali before sending.',
					'पठाउनुअघि तपाईंले बोल्नुभएको कुरा नेपालीमा लेख्नुहोस्।'
				);
				transcriptInput?.focus();
				return;
			}
		}

		if (needsTurnstile && !turnstileToken) {
			submitProblem = t(
				'Complete the check below, then press Send.',
				'तलको जाँच पूरा गरेर पठाउनुहोस् थिच्नुहोस्।'
			);
			return;
		}

		submitting = true;
		const taskId = currentPrompt.id;
		const wav = recordingTake.wav;
		const metadata = speakerMetadataPayload();
		const variety =
			speakerProfile.province !== 'prefer_not_to_say' && speakerProfile.province !== 'diaspora'
				? speakerProfile.province
				: undefined;

		try {
			const { recording } = await createVoiceRecording({
				taskId,
				variety,
				recordingMode: studioMode,
				contributorTranscript: studioMode === 'natural_speech' ? cleanedTranscript : undefined,
				speakerMetadata: metadata,
				turnstileToken: !user && turnstileToken ? turnstileToken : undefined,
				consent: {
					versionId: consent.versionId,
					locale: consent.locale,
					store: true,
					asrAnalysis: true,
					humanReview: true,
					trainingEval: true,
					publicDataset: allowPublicDataset,
					attribution: user ? allowAttribution : false,
					adultConfirmed: true
				}
			});
			const result = await uploadRecording(recording.id, wav);
			sessionSentCount += 1;
			lastSent = { points: result.pointsPending ?? 0, count: sessionSentCount };
			prompts = prompts.filter((p) => p.id !== taskId);
			take = null;
			contributorTranscript = '';
			transcribeNote = '';
			attempt += 1;
			if (!user) {
				turnstileToken = '';
				turnstileReset += 1;
			}
			onSubmitted?.({
				pointsPending: result.pointsPending ?? 0,
				recordingMode: studioMode,
				hasVoiceSession: true
			});
			if (prompts.length === 0) {
				await loadPrompts();
			}
			await tick();
			promptHeadingEl?.focus();
		} catch (error) {
			submitProblem = explainError(error);
			speakerShareReached = error instanceof ApiError && error.code === 'speaker_share_reached';
			handleSharedError(error);
			if (!user) {
				turnstileToken = '';
				turnstileReset += 1;
			}
			if (error instanceof ApiError && error.code === 'consent_outdated') {
				if (consent) writeSessionConsent(voiceConsentKey(consent.versionId), false);
				consentAccepted = false;
				void loadConsent(locale);
			}
		} finally {
			submitting = false;
		}
	}

	async function skipPrompt() {
		if (submitting || prompts.length < 2) return;
		take = null;
		submitProblem = '';
		speakerShareReached = false;
		contributorTranscript = '';
		transcribeNote = '';
		prompts = [...prompts.slice(1), prompts[0]];
		attempt += 1;
		await tick();
		promptHeadingEl?.focus();
	}

	function switchStudioMode(next: VoiceRecordingMode) {
		if (studioMode === next || submitting) return;
		studioMode = next;
		take = null;
		submitProblem = '';
		speakerShareReached = false;
		contributorTranscript = '';
		transcribeNote = '';
		transcribeSeq += 1;
		transcribing = false;
	}
</script>

<div class="voice-studio">
	{#if !collection}
		<div class="signed-out stack-md">
			<p class="why-line">
				{features
					? t('Voice recording is closed right now.', 'अहिले आवाज रेकर्डिङ बन्द छ।')
					: t('Voice service cannot be reached right now.', 'अहिले आवाज सेवामा जडान हुन सकेन।')}
			</p>
			<details class="quiet-details">
				<summary>{t('Test your microphone', 'माइक्रोफोन जाँच्नुहोस्')}</summary>
				<div class="details-body">
					<VoiceRecorder {locale} maxSeconds={10} />
				</div>
			</details>
		</div>
	{:else if !user && !guestAllowed}
		<div class="signed-out stack-md">
			<p class="why-line">
				{t(
					'Sign in to help phones learn Nepali with your voice, and delete your recordings any time.',
					'आफ्नो आवाजले फोनलाई नेपाली सिकाउन र रेकर्डिङ जुनसुकै बेला मेटाउन साइन इन गर्नुहोस्।'
				)}
			</p>

			<div class="example-block">
				<span class="example-label">{t('Example', 'उदाहरण')}</span>
				<p class="example-sentence" lang="ne">{VOICE_EXAMPLE_SENTENCE}</p>
			</div>

			<a class="btn btn-primary sign-in-btn" href={`/signin?returnTo=${encodeURIComponent(returnTo)}`}>
				{t('Sign in', 'साइन इन गर्नुहोस्')}
			</a>
		</div>
	{:else}
		{#if studioMode === 'natural_speech'}
			<div class="mode-bar">
				<span class="mode-note">{t('Speak freely', 'आफ्नै शब्दमा बोल्नुहोस्')}</span>
				<button
					type="button"
					class="text-action"
					disabled={submitting}
					onclick={() => switchStudioMode('read_aloud')}
				>
					{t('Read sentences', 'वाक्य पढ्नुहोस्')}
				</button>
			</div>
		{/if}

		{#if lastSent}
			<p class="sent-line" role="status">
				{t(
					`Sent (${formatNumber(lastSent.count, locale)})`,
					`पठाइयो (${formatNumber(lastSent.count, locale)})`
				)}
			</p>
		{/if}

		{#if promptState === 'loading'}
			<div class="loading-row" role="status" aria-live="polite">
				<ExpressiveLoadingIndicator
					size="md"
					contained={true}
					label={t('Loading sentence', 'वाक्य लोड हुँदैछ')}
				/>
				<span>{t('Loading sentence...', 'वाक्य लोड हुँदैछ...')}</span>
			</div>
		{:else if promptState === 'failed'}
			<div class="state-block stack-sm">
				<p role="alert">{t('Could not load a sentence right now.', 'अहिले वाक्य लोड हुन सकेन।')}</p>
				<button type="button" class="btn btn-outline" onclick={() => void loadPrompts()}>
					{t('Try again', 'फेरि प्रयास गर्नुहोस्')}
				</button>
			</div>
		{:else if !currentPrompt}
			<div class="state-block stack-sm">
				<p>
					{t(
						'No more sentences left here. Try another kind under More.',
						'यहाँ अब बाँकी वाक्य छैनन्। थप विकल्पबाट अर्को प्रकार छान्नुहोस्।'
					)}
				</p>
				<div class="row-wrap">
					{#if studioMode === 'read_aloud' && selectedCategory !== ''}
						<button type="button" class="btn btn-outline" onclick={() => (selectedCategory = '')}>
							{t('Show all kinds', 'सबै प्रकार देखाउनुहोस्')}
						</button>
					{/if}
					<button type="button" class="btn btn-outline" onclick={() => void loadPrompts()}>
						{t('Check again', 'फेरि हेर्नुहोस्')}
					</button>
				</div>
			</div>
		{:else}
			<div class="stage">
				<div class="sentence-area" bind:this={promptHeadingEl} tabindex="-1">
					<p
						class="prompt-text"
						lang={currentPrompt.kind === 'english' || currentPrompt.kind === 'latin'
							? 'en'
							: currentPrompt.kind === 'romanized'
								? 'ne-Latn'
								: 'ne'}
					>
						{currentPrompt.text}
					</p>

					{#if studioMode === 'natural_speech' && currentPrompt.promptEn && locale === 'en'}
						<p class="prompt-sub" lang="en">{currentPrompt.promptEn}</p>
					{/if}

					{#if currentPrompt.reference}
						<p class="prompt-sub">
							{t('Say in Nepali:', 'नेपालीमा भन्नुहोस्:')}
							<strong lang="ne">{currentPrompt.reference}</strong>
						</p>
					{/if}
				</div>

				{#key `${studioMode}:${currentPrompt.id}:${attempt}`}
					<VoiceRecorder
						{locale}
						minSeconds={currentPrompt.minSeconds || (studioMode === 'natural_speech' ? 2 : 1)}
						maxSeconds={currentPrompt.maxSeconds || (studioMode === 'natural_speech' ? 25 : 15)}
						primary
						autoSubmit={studioMode === 'read_aloud' && autoSendRead}
						hideValidTake={studioMode === 'read_aloud' && autoSendRead && !submitProblem}
						disabled={submitting || consentState === 'failed'}
						beforeStart={ensureReadyToRecord}
						onTake={handleTake}
					/>
				{/key}

				{#if submitting}
					<div class="loading-row" role="status" aria-live="polite">
						<ExpressiveLoadingIndicator
							size="sm"
							contained={true}
							label={t('Sending recording', 'रेकर्डिङ पठाइँदैछ')}
						/>
						<span>{t('Sending...', 'पठाउँदै...')}</span>
					</div>
				{/if}

				{#if studioMode === 'natural_speech' && take && take.errors.length === 0}
					<div class="natural-transcript stack-sm">
						{#if transcribing}
							<div class="loading-row" role="status" aria-live="polite">
								<ExpressiveLoadingIndicator
									size="sm"
									contained={true}
									label={t('Writing down what you said', 'बोलेको कुरा लेखिँदैछ')}
								/>
								<span>{t('Writing down what you said...', 'तपाईंले बोल्नुभएको कुरा लेखिँदैछ...')}</span>
							</div>
						{:else if transcribeNote}
							<p class="draft-note">{transcribeNote}</p>
						{/if}

						<NepaliInput
							bind:this={transcriptInput}
							id={`${uid}-transcript`}
							label={t('What did you say?', 'तपाईंले के भन्नुभयो?')}
							bind:value={contributorTranscript}
							rows={3}
							maxlength={1000}
							disabled={submitting}
							placeholder={t(
								'Type what you said in Nepali...',
								'तपाईंले बोल्नुभएको कुरा नेपालीमा लेख्नुहोस्...'
							)}
							oninput={() => (submitProblem = '')}
						/>
					</div>
				{/if}

				{#if needsTurnstile && features?.turnstileSiteKey}
					<TurnstileWidget
						siteKey={features.turnstileSiteKey}
						onToken={(tok) => (turnstileToken = tok)}
						resetKey={turnstileReset}
					/>
				{/if}

				{#if submitProblem}
					<div class="callout callout-crimson stack-sm" role="alert">
						<p>{submitProblem}</p>
						{#if speakerShareReached && onSwitchToVerify}
							<button type="button" class="btn btn-outline self-start" onclick={onSwitchToVerify}>
								{t('Listen to others', 'अरूको आवाज सुन्नुहोस्')}
							</button>
						{/if}
					</div>
				{/if}

				<div class="stage-actions">
					{#if take && take.errors.length === 0 && (studioMode === 'natural_speech' || !autoSendRead || Boolean(submitProblem))}
						<button
							type="button"
							class="btn btn-primary"
							disabled={submitting || transcribing || !consent || (needsTurnstile && !turnstileToken)}
							onclick={() => void submitTake(take)}
						>
							{#if submitting}
								<ExpressiveLoadingIndicator size="sm" label={t('Sending', 'पठाउँदै')} />
								<span>{t('Sending...', 'पठाउँदै...')}</span>
							{:else}
								{t('Send', 'पठाउनुहोस्')}
							{/if}
						</button>
					{/if}

					<button
						type="button"
						class="btn btn-ghost another-btn"
						disabled={submitting || prompts.length < 2}
						onclick={() => void skipPrompt()}
					>
						{studioMode === 'natural_speech'
							? t('Another topic', 'अर्को विषय')
							: t('Another sentence', 'अर्को वाक्य')}
					</button>
				</div>
			</div>

			<!-- Consent: one required line + optional ticks and full server wording under Read more -->
			<div class="consent-area">
				{#if consentState === 'failed'}
					<div class="callout callout-amber stack-sm" role="alert">
						<p>
							{t(
								'Consent text could not be loaded right now.',
								'अहिले सहमतिको पाठ लोड हुन सकेन।'
							)}
						</p>
						<button
							type="button"
							class="btn btn-outline self-start"
							onclick={() => void loadConsent(locale)}
						>
							{t('Try again', 'फेरि प्रयास गर्नुहोस्')}
						</button>
					</div>
				{:else}
					<label class="consent-line">
						<input
							id="{uid}-consent"
							type="checkbox"
							bind:checked={consentAccepted}
							disabled={submitting || !consent}
							aria-invalid={consentMissing && !consentAccepted}
							aria-describedby="{uid}-consent-err"
							onchange={() => {
								if (consent) writeSessionConsent(voiceConsentKey(consent.versionId), consentAccepted);
								if (consentAccepted) consentMissing = false;
							}}
						/>
						<span>
							{t(
								'I am 18 or older. People and software may check my recording, keep it, and use it to train phones in Nepali. I can delete it any time.',
								'म १८ वर्ष वा माथिको छु। मेरो आवाज सुरक्षित राख्न, मानिस र सफ्टवेयरले जाँच्न र फोनलाई नेपाली सिकाउन तालिममा प्रयोग गर्न दिन्छु। म यो जुनसुकै बेला मेटाउन सक्छु।'
							)}
						</span>
					</label>

					{#if consentMissing && !consentAccepted}
						<p id="{uid}-consent-err" class="field-error" role="alert">
							{t(
								'Tick the box above before recording.',
								'रेकर्ड गर्नुअघि माथिको बाकसमा चिह्न लगाउनुहोस्।'
							)}
						</p>
					{:else}
						<span id="{uid}-consent-err" class="sr-only"></span>
					{/if}

					<details class="read-more">
						<summary>
							<span>{t('Read more', 'थप पढ्नुहोस्')}</span>
							<svg class="mini-chevron" viewBox="0 0 24 24" width="15" height="15" aria-hidden="true">
								<path d="M6.5 9.5 12 15l5.5-5.5" />
							</svg>
						</summary>
						<div class="read-more-body stack-sm">
							<label class="optional-tick">
								<input type="checkbox" bind:checked={allowPublicDataset} disabled={submitting} />
								<span>
									{t(
										'Optional: allow my accepted recordings in an open public Nepali voice collection.',
										'ऐच्छिक: मेरा स्वीकृत रेकर्डिङ भविष्यको खुला सार्वजनिक नेपाली आवाज सङ्ग्रहमा पनि राख्न दिन्छु।'
									)}
								</span>
							</label>

							{#if user}
								<label class="optional-tick">
									<input type="checkbox" bind:checked={allowAttribution} disabled={submitting} />
									<span>
										{t(
											'Optional: show my display name in the thank-you list.',
											'ऐच्छिक: आभार सूचीमा मेरो नाम देखाउनुहोस्।'
										)}
									</span>
								</label>
							{/if}

							{#if consent}
								<div class="legal-text stack-sm">
									{#if consent.body.intro}<p>{consent.body.intro}</p>{/if}
									<ul>
										{#if consent.body.adultConfirmed}<li>{consent.body.adultConfirmed}</li>{/if}
										{#if consent.body.store}<li>{consent.body.store}</li>{/if}
										{#if consent.body.asrAnalysis}<li>{consent.body.asrAnalysis}</li>{/if}
										{#if consent.body.humanReview}<li>{consent.body.humanReview}</li>{/if}
										{#if consent.body.trainingEval}<li>{consent.body.trainingEval}</li>{/if}
										{#if consent.body.publicDataset}<li>{consent.body.publicDataset}</li>{/if}
										{#if consent.body.attribution}<li>{consent.body.attribution}</li>{/if}
									</ul>
									{#if consent.body.deletion}<p>{consent.body.deletion}</p>{/if}
								</div>
							{/if}
						</div>
					</details>
				{/if}
			</div>
		{/if}

		<!-- Everything secondary goes under one quiet More -->
		<details class="quiet-details more-menu">
			<summary class="more-summary">
				<span>{t('More', 'थप विकल्प')}</span>
				<svg class="chevron" viewBox="0 0 24 24" width="18" height="18" aria-hidden="true">
					<path d="M6.5 9.5 12 15l5.5-5.5" />
				</svg>
			</summary>

			<div class="details-body stack-md">
				<div class="more-group stack-sm">
					<span class="group-label">{t('How to speak', 'कसरी बोल्ने')}</span>
					<ConnectedButtonGroup
						items={studioModeItems}
						value={studioMode}
						onchange={(next) => switchStudioMode(next as VoiceRecordingMode)}
						ariaLabel={t('How to speak', 'कसरी बोल्ने')}
						size="md"
						variant="primary"
						wrap={true}
					/>
				</div>

				{#if studioMode === 'read_aloud'}
					<div class="more-group stack-sm">
						<span class="group-label">{t('Kind of sentence', 'वाक्यको प्रकार')}</span>
						<div class="kind-chips" role="group" aria-label={t('Kind of sentence', 'वाक्यको प्रकार')}>
							{#each READ_SENTENCE_KINDS as kind (kind.id)}
								<button
									type="button"
									class={['chip kind-chip', selectedCategory === kind.id && 'active']}
									aria-pressed={selectedCategory === kind.id}
									disabled={submitting}
									onclick={() => (selectedCategory = kind.id)}
								>
									{t(kind.en, kind.ne)}
								</button>
							{/each}
						</div>
					</div>

					<ExpressiveToggle
						variant="switch"
						checked={autoSendRead}
						onchange={(next) => (autoSendRead = next)}
						label={t('Send right after stopping', 'रोक्नेबित्तिकै पठाउनुहोस्')}
						description={t(
							'Turn off to listen before sending.',
							'पठाउनुअघि सुन्न चाहेमा बन्द गर्नुहोस्।'
						)}
						disabled={submitting}
						lang={locale}
					/>
				{/if}

				<SpeakerProfileCard
					{locale}
					signedIn={user !== null}
					onChange={(next) => (speakerProfile = next)}
				/>

				{#if onSwitchToVerify}
					<div class="more-listen">
						<button type="button" class="btn btn-outline" onclick={onSwitchToVerify}>
							{t('Listen to others', 'अरूको आवाज सुन्नुहोस्')}
						</button>
					</div>
				{/if}
			</div>
		</details>
	{/if}
</div>

<style>
	.voice-studio {
		width: 100%;
		min-width: 0;
		display: flex;
		flex-direction: column;
		gap: 1.1rem;
	}

	.signed-out {
		align-items: flex-start;
	}

	.why-line {
		margin: 0;
		font-size: 1.02rem;
		line-height: 1.6;
		color: var(--ink-secondary);
	}

	.example-block {
		width: 100%;
		padding: 0.25rem 0 0.25rem 1rem;
		border-left: 3px solid var(--border-subtle);
		display: flex;
		flex-direction: column;
		gap: 0.2rem;
	}

	.example-label {
		font-size: var(--type-meta);
		font-weight: 600;
		color: var(--ink-muted);
	}

	.example-sentence {
		margin: 0;
		font-family: var(--font-display);
		font-size: clamp(1.3rem, 4.4vw, 1.7rem);
		font-weight: 700;
		line-height: 1.55;
		color: var(--ink-primary);
	}

	.sign-in-btn {
		min-height: 48px;
		padding-inline: 1.6rem;
		font-size: 1rem;
	}

	.mode-bar {
		display: flex;
		align-items: center;
		justify-content: space-between;
		gap: 0.75rem;
	}

	.mode-note {
		font-size: var(--type-meta);
		font-weight: 600;
		color: var(--ink-muted);
	}

	.text-action {
		min-height: 44px;
		padding: 0.25rem 0.5rem;
		border: 0;
		background: transparent;
		color: var(--accent-primary-text);
		font-size: var(--type-meta);
		font-weight: 600;
		cursor: pointer;
	}

	.text-action:hover {
		text-decoration: underline;
	}

	.sent-line {
		margin: 0;
		text-align: center;
		font-size: var(--type-meta);
		font-weight: 600;
		color: var(--status-success);
		font-variant-numeric: tabular-nums;
	}

	.loading-row {
		display: flex;
		align-items: center;
		justify-content: center;
		gap: 0.75rem;
		padding: 0.75rem 0;
		color: var(--ink-secondary);
		font-size: var(--type-ui);
		font-weight: 500;
	}

	.state-block {
		padding: 0.75rem 0;
		align-items: flex-start;
	}

	.state-block p {
		margin: 0;
	}

	.stage {
		display: flex;
		flex-direction: column;
		align-items: center;
		gap: 1.15rem;
	}

	.sentence-area {
		width: 100%;
		text-align: center;
		display: flex;
		flex-direction: column;
		gap: 0.45rem;
		padding: 0.25rem 0;
	}

	.sentence-area:focus {
		outline: none;
	}

	.prompt-text {
		margin: 0;
		font-family: var(--font-display);
		font-size: clamp(1.45rem, 4.8vw, 2.05rem);
		font-weight: 700;
		line-height: 1.55;
		color: var(--ink-primary);
		overflow-wrap: break-word;
	}

	.prompt-sub {
		margin: 0;
		font-size: 0.94rem;
		color: var(--ink-secondary);
	}

	.natural-transcript {
		width: 100%;
	}

	.draft-note {
		margin: 0;
		font-size: var(--type-meta);
		color: var(--ink-secondary);
	}

	.stage-actions {
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		justify-content: center;
		gap: 0.5rem 0.9rem;
	}

	.another-btn {
		color: var(--ink-secondary);
	}

	.consent-area {
		border-top: 1px solid var(--outline-hairline);
		padding-top: 0.85rem;
		display: flex;
		flex-direction: column;
		gap: 0.15rem;
	}

	.consent-line {
		display: flex;
		align-items: flex-start;
		gap: 0.7rem;
		min-height: 44px;
		font-size: 0.9rem;
		line-height: 1.5;
		color: var(--ink-primary);
		cursor: pointer;
	}

	.consent-line input[type='checkbox'],
	.optional-tick input[type='checkbox'] {
		flex-shrink: 0;
		width: 1.25rem;
		height: 1.25rem;
		margin-top: 0.12rem;
		accent-color: var(--accent-primary);
	}

	.field-error {
		margin: 0;
		padding-left: 1.95rem;
		font-size: var(--type-ui);
		font-weight: 600;
		color: var(--status-danger);
	}

	.read-more {
		padding-left: 1.95rem;
		font-size: var(--type-meta);
		color: var(--ink-muted);
	}

	.read-more summary {
		display: inline-flex;
		align-items: center;
		gap: 0.3rem;
		min-height: 44px;
		font-weight: 600;
		color: var(--ink-secondary);
		cursor: pointer;
		list-style: none;
	}

	.read-more summary::-webkit-details-marker {
		display: none;
	}

	.mini-chevron {
		fill: none;
		stroke: currentColor;
		stroke-width: 2.2;
		stroke-linecap: round;
		stroke-linejoin: round;
		transition: transform var(--motion-spatial-fast);
	}

	.read-more[open] > summary .mini-chevron {
		transform: rotate(180deg);
	}

	.read-more-body {
		padding: 0.45rem 0 0.25rem;
	}

	.optional-tick {
		display: flex;
		align-items: flex-start;
		gap: 0.6rem;
		min-height: 44px;
		color: var(--ink-primary);
		font-size: var(--type-meta);
		line-height: 1.48;
		cursor: pointer;
	}

	.legal-text {
		padding-top: 0.4rem;
		border-top: 1px solid var(--outline-hairline);
		color: var(--ink-muted);
		line-height: 1.55;
	}

	.legal-text p {
		margin: 0;
		color: var(--ink-muted);
	}

	.legal-text ul {
		margin: 0;
		padding-left: 1.2rem;
		display: flex;
		flex-direction: column;
		gap: 0.25rem;
	}

	.quiet-details {
		border-top: 1px solid var(--outline-hairline);
		padding-top: 0.2rem;
	}

	.quiet-details > summary {
		display: flex;
		align-items: center;
		justify-content: space-between;
		min-height: 44px;
		font-size: var(--type-ui);
		font-weight: 600;
		color: var(--ink-secondary);
		cursor: pointer;
		list-style: none;
	}

	.quiet-details > summary::-webkit-details-marker {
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

	.more-menu[open] > .more-summary .chevron {
		transform: rotate(180deg);
	}

	.details-body {
		padding-top: 0.75rem;
	}

	.group-label {
		font-size: var(--type-meta);
		font-weight: 600;
		color: var(--ink-secondary);
	}

	.kind-chips {
		display: flex;
		flex-wrap: wrap;
		gap: 0.45rem;
	}

	.kind-chip {
		min-height: 44px;
		padding-inline: 0.9rem;
	}

	.more-listen {
		border-top: 1px solid var(--outline-hairline);
		padding-top: 0.75rem;
	}

	.self-start {
		align-self: flex-start;
	}
</style>
