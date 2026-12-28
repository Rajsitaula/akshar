<!--
  Reusable Akshar Voice Studio used in both /playground (Mode H) and /voice.
  Supports:
    A. Read & Record (read_aloud) with 9 category filters, speaker-coverage badges, and Stop & send toggle
    B. Natural Speech (natural_speech) with conversational topic prompts, Shrota draft ASR, and DevanagariHelperStrip
  Strictly enforces voice-v2 consent (single required session checkbox + separate unchecked public-dataset opt-in),
  voluntary speaker diversity metadata, bilingual audio-quality rejection feedback, and zero technical WER/CER exposure.
-->
<script lang="ts">
	import { tick, untrack } from 'svelte';
	import DevanagariHelperStrip from '$lib/components/DevanagariHelperStrip.svelte';
	import TurnstileWidget from '$lib/components/TurnstileWidget.svelte';
	import {
		ConnectedButtonGroup,
		ExpressiveLoadingIndicator,
		ExpressiveToggle,
		type ConnectedButtonItem
	} from '$lib/components/m3e';
	import SpeakerProfileCard from '$lib/components/voice/SpeakerProfileCard.svelte';
	import VoiceRecorder from '$lib/components/voice/VoiceRecorder.svelte';
	import {
		ApiError,
		createVoiceRecording,
		getVoiceConsent,
		getVoiceDiversityStats,
		listVoicePrompts,
		transcribeVoiceDraft,
		uploadRecording,
		type Features,
		type SessionUser,
		type SpeakerProfile,
		type VoiceDiversityStats,
		type VoicePromptItem,
		type VoiceRecordingMode
	} from '$lib/client/api';
	import {
		readSessionConsent,
		voiceConsentKey,
		writeSessionConsent
	} from '$lib/client/sessionConsent';
	import { insertTextAtCursor } from '$lib/formHelpers';
	import { pickText, type Locale } from '$lib/i18n';
	import { formatNumber } from '$lib/voice/format';
	import { describePrompt, type PromptKind } from '$lib/voice/prompt';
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

	const READ_CATEGORIES = [
		{ id: '', en: 'All', ne: 'सबै' },
		{ id: 'everyday', en: 'Everyday', ne: 'दैनिक' },
		{ id: 'literary', en: 'Literary', ne: 'साहित्यिक' },
		{ id: 'regional', en: 'Regional', ne: 'क्षेत्रीय' },
		{ id: 'numbers_dates', en: 'Numbers & Dates', ne: 'अङ्क र मिति' },
		{ id: 'addresses', en: 'Addresses', ne: 'ठेगाना' },
		{ id: 'technical', en: 'Technical', ne: 'प्राविधिक' },
		{ id: 'names', en: 'Names', ne: 'नाम' },
		{ id: 'code_mixed', en: 'Mixed NE-EN', ne: 'मिश्रित ने-अं' }
	] as const;

	const KIND_LABELS: Record<PromptKind, [string, string]> = {
		nepali_sentence: ['Nepali sentence', 'नेपाली वाक्य'],
		numbers_words: ['Numbers & words', 'अङ्क र शब्द'],
		romanized: ['Romanized Nepali (speak in Nepali)', 'रोमन नेपाली (नेपालीमै बोल्नुहोस्)'],
		english: ['English speech', 'अङ्ग्रेजी बोली'],
		latin: ['Read as written', 'लेखिएजस्तै पढ्नुहोस्']
	};

	const PROVINCE_NAMES: Record<string, [string, string]> = {
		koshi: ['Koshi', 'कोशी'],
		madhesh: ['Madhesh', 'मधेश'],
		bagmati: ['Bagmati', 'बागमती'],
		gandaki: ['Gandaki', 'गण्डकी'],
		lumbini: ['Lumbini', 'लुम्बिनी'],
		karnali: ['Karnali', 'कर्णाली'],
		sudurpashchim: ['Sudurpashchim', 'सुदूरपश्चिम'],
		diaspora: ['Diaspora', 'प्रवास']
	};

	let studioMode = $state<VoiceRecordingMode>('read_aloud');
	let selectedCategory = $state<string>('');
	let autoSendRead = $state<boolean>(true);

	const studioModeItems = $derived<ConnectedButtonItem[]>([
		{
			id: 'read_aloud',
			label: t('Read & Record', 'पढेर रेकर्ड'),
			lang: locale
		},
		{
			id: 'natural_speech',
			label: t('Natural Speech', 'स्वाभाविक बोली'),
			lang: locale
		}
	]);

	let consent = $state<ConsentDoc | null>(null);
	let consentState = $state<'loading' | 'ready' | 'failed'>('loading');
	let consentAccepted = $state(false);
	let consentMissing = $state(false);
	// Strictly unchecked by default: separate explicit opt-in for future public dataset release.
	let allowPublicDataset = $state(false);
	let allowAttribution = $state(false);

	let prompts = $state<VoicePromptItem[]>([]);
	let promptState = $state<'loading' | 'ready' | 'failed'>('loading');
	let attempt = $state(0);

	let take = $state<EncodedRecording | null>(null);
	let transcribing = $state(false);
	let transcribeNote = $state('');
	let contributorTranscript = $state('');
	let transcriptEl = $state<HTMLTextAreaElement | null>(null);

	let speakerProfile = $state<SpeakerProfile>({
		ageRange: 'prefer_not_to_say',
		gender: 'prefer_not_to_say',
		province: 'prefer_not_to_say',
		nativeLanguage: 'prefer_not_to_say',
		dialectAccent: 'prefer_not_to_say',
		recordingEnvironment: 'prefer_not_to_say'
	});

	let diversityStats = $state<VoiceDiversityStats | null>(null);

	let turnstileToken = $state('');
	let turnstileReset = $state(0);
	let submitting = $state(false);
	let submitProblem = $state('');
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
		const rawCategory = currentItem.category ?? currentItem.payload?.category;
		const category = typeof rawCategory === 'string' ? rawCategory : '';
		const speakerCount =
			typeof currentItem.recordedCount === 'number'
				? currentItem.recordedCount
				: typeof currentItem.speakerCount === 'number'
					? currentItem.speakerCount
					: typeof currentItem.recordingCount === 'number'
						? currentItem.recordingCount
						: null;
		return {
			id: currentItem.id,
			...described,
			promptEn,
			category,
			speakerCount
		};
	});

	const diversityCue = $derived.by(() => {
		if (!diversityStats) return '';
		const under = diversityStats.underrepresentedProvinces ?? [];
		if (under.length > 0) {
			const named = under
				.slice(0, 3)
				.map((key) => (PROVINCE_NAMES[key] ? t(...PROVINCE_NAMES[key]) : key))
				.join(', ');
			return t(
				`Voices from ${named} are especially welcome right now.`,
				`अहिले ${named} क्षेत्रका आवाजहरू विशेष रूपमा स्वागतयोग्य छन्।`
			);
		}
		if (diversityStats.uniqueSpeakers > 0) {
			return t(
				`${formatNumber(diversityStats.uniqueSpeakers, locale)} speakers have contributed so far — every regional accent helps.`,
				`अहिलेसम्म ${formatNumber(diversityStats.uniqueSpeakers, locale)} वक्ताले योगदान गरिसक्नुभएको छ — हरेक क्षेत्रीय लवज उपयोगी हुन्छ।`
			);
		}
		return t(
			'Every accent, age group, and dialect makes open Nepali speech recognition fairer.',
			'हरेक लवज, उमेर समूह र भाषिकाले खुला नेपाली वाक् प्रविधिलाई अझ समावेशी बनाउँछ।'
		);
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

	async function loadDiversity() {
		try {
			diversityStats = await getVoiceDiversityStats();
		} catch {
			// Optional gentle cue; ignore errors silently.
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
				if (!diversityStats) void loadDiversity();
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
					'No speech was detected in the recording. Check your microphone and try again.',
					'रेकर्डिङमा बोली सुनिएन। माइक्रोफोन जाँचेर फेरि प्रयास गर्नुहोस्।'
				];
			case 'too_quiet':
			case 'low_volume':
				return [
					'The volume is too low. Move closer to the microphone and speak clearly.',
					'आवाज धेरै मधुरो छ। माइक्रोफोन नजिक बसेर स्पष्ट बोल्नुहोस्।'
				];
			case 'noisy':
			case 'excessive_noise':
			case 'low_snr':
				return [
					'Too much background noise was detected. Try recording in a quieter spot.',
					'पृष्ठभूमिमा धेरै हल्ला सुनियो। अलि शान्त ठाउँमा फेरि रेकर्ड गर्नुहोस्।'
				];
			case 'clipped':
			case 'clipping':
			case 'distorted':
				return [
					'The audio is clipped or distorted. Step slightly back from the microphone and try again.',
					'आवाज चर्को भएर बिग्रिएको छ। माइक्रोफोनबाट अलि टाढा बसेर फेरि प्रयास गर्नुहोस्।'
				];
			case 'cutoff':
			case 'truncated':
				return [
					'The recording looks cut off at the start or end. Pause briefly before and after speaking.',
					'रेकर्डिङ सुरु वा अन्त्यमा काटिएको जस्तो छ। बोल्नुअघि र पछि एकछिन पर्खनुहोस्।'
				];
			case 'too_short':
				return [
					'The recording is too short for this prompt. Speak the full sentence clearly.',
					'यो वाक्यका लागि रेकर्डिङ धेरै छोटो भयो। पूरा वाक्य स्पष्टसँग बोल्नुहोस्।'
				];
			case 'too_long':
				return [
					'The recording exceeded the maximum length. Keep it concise and try again.',
					'रेकर्डिङ अधिकतम समयभन्दा लामो भयो। छोटकरीमा फेरि रेकर्ड गर्नुहोस्।'
				];
			case 'duplicate':
			case 'near_duplicate':
				return [
					'This recording duplicates audio already submitted. Please record a fresh take.',
					'यो रेकर्डिङ पहिले नै पठाइसकिएको अडियोसँग मिल्छ। कृपया नयाँ रेकर्ड गर्नुहोस्।'
				];
			default:
				return null;
		}
	}

	function explainError(error: unknown): string {
		if (!(error instanceof ApiError)) {
			return t('Sending failed. Please try again.', 'पठाउन सकिएन। फेरि प्रयास गर्नुहोस्।');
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
				'The consent wording has been updated. Please tick the consent box again.',
				'सहमतिको पाठ अद्यावधिक भएको छ। कृपया सहमति बाकसमा फेरि चिह्न लगाउनुहोस्।'
			],
			consent_required: [
				'Please tick the required consent checkbox before recording or sending.',
				'रेकर्ड वा पठाउनुअघि अनिवार्य सहमति बाकसमा चिह्न लगाउनुहोस्।'
			],
			audio_rejected: [
				error.errors[0] || 'Audio quality check did not pass. Please record again clearly.',
				'अडियो गुणस्तर जाँच पास भएन। कृपया स्पष्ट रूपमा फेरि रेकर्ड गर्नुहोस्।'
			],
			duplicate: [
				'This exact recording was already uploaded. Record a fresh take.',
				'ठ्याक्कै यही रेकर्डिङ पहिले नै अपलोड भइसकेको छ। नयाँ रेकर्ड गर्नुहोस्।'
			],
			rate_limited: [
				`Too many uploads in a short time. Try again in about ${waitEn}.`,
				`छोटो समयमा धेरै अपलोड भयो। करिब ${waitNe}पछि फेरि प्रयास गर्नुहोस्।`
			],
			quota_exceeded: [
				'Your recording storage is full. Remove an older recording to make room.',
				'तपाईंको रेकर्डिङ भण्डारण भरियो। ठाउँ बनाउन पुरानो रेकर्डिङ हटाउनुहोस्।'
			],
			speaker_share_reached: [
				'Thank you! To keep the dataset balanced across speakers, please help by verifying others’ recordings for now.',
				'धन्यवाद! डेटासेटमा सबै वक्ताको सन्तुलन राख्न अहिलेका लागि कृपया अरूको आवाज प्रमाणित गरेर सहयोग गर्नुहोस्।'
			],
			task_unavailable: [
				'That prompt is no longer open. Skip to the next one.',
				'त्यो वाक्य अब खुला छैन। अर्को वाक्यमा जानुहोस्।'
			],
			reservation_expired: [
				'The upload window expired. Please press Send again.',
				'अपलोड समय सकियो। कृपया फेरि पठाउनुहोस् थिच्नुहोस्।'
			],
			voice_collection_disabled: [
				'Voice collection is currently closed. Nothing was uploaded.',
				'आवाज सङ्कलन अहिले बन्द छ। केही पनि अपलोड भएन।'
			],
			turnstile_failed: [
				'Please complete the human verification check and press Send again.',
				'कृपया मानव प्रमाणीकरण पूरा गरेर फेरि पठाउनुहोस् थिच्नुहोस्।'
			],
			network_error: [
				'Connection interrupted. Check your connection and try again.',
				'जडान टुट्यो। इन्टरनेट जाँचेर फेरि प्रयास गर्नुहोस्।'
			]
		};
		const hit = known[error.code];
		if (hit) return t(...hit);
		return error.errors[0] ?? t('Sending failed. Please try again.', 'पठाउन सकिएन। फेरि प्रयास गर्नुहोस्।');
	}

	function ensureReadyToRecord(): boolean {
		submitProblem = '';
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
					'Draft transcript filled by Shrota. Listen to your recording and fix any word that differs from what you spoke.',
					'श्रोताबाट मस्यौदा पाठ भरियो। आफ्नो रेकर्डिङ सुन्नुहोस् र बोलेको भन्दा फरक शब्द भए सच्याउनुहोस्।'
				);
			} else {
				transcribeNote = t(
					'No draft transcript was detected. Please type what you spoke in Nepali below.',
					'मस्यौदा पाठ तयार हुन सकेन। कृपया तपाईंले बोल्नुभएको कुरा तल नेपालीमा लेख्नुहोस्।'
				);
			}
		} catch {
			if (seq !== transcribeSeq) return;
			transcribeNote = t(
				'Draft transcription is unavailable right now. You can type what you spoke in Nepali below.',
				'अहिले मस्यौदा ट्रान्सक्रिप्सन उपलब्ध छैन। तपाईंले बोल्नुभएको कुरा तल नेपालीमा लेख्न सक्नुहुन्छ।'
			);
		} finally {
			if (seq === transcribeSeq) transcribing = false;
		}
	}

	function handleTake(value: EncodedRecording | null) {
		take = value;
		submitProblem = '';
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
		consentMissing = !consentAccepted;
		if (consentMissing || !consent) {
			document.getElementById(`${uid}-consent`)?.focus();
			return;
		}

		const cleanedTranscript = contributorTranscript.normalize('NFC').replace(/\s+/g, ' ').trim();
		if (studioMode === 'natural_speech') {
			if (!cleanedTranscript || !/[\u0900-\u097F]/.test(cleanedTranscript)) {
				submitProblem = t(
					'Please write or confirm what you spoke in Nepali Devanagari before submitting.',
					'पठाउनुअघि तपाईंले बोल्नुभएको कुरा नेपाली देवनागरीमा लेखेर पुष्टि गर्नुहोस्।'
				);
				transcriptEl?.focus();
				return;
			}
		}

		if (needsTurnstile && !turnstileToken) {
			submitProblem = t(
				'Complete the human verification check below, then press Send.',
				'तलको मानव प्रमाणीकरण पूरा गरेर पठाउनुहोस् थिच्नुहोस्।'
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
		contributorTranscript = '';
		transcribeNote = '';
		transcribeSeq += 1;
		transcribing = false;
	}

	async function insertIntoTranscript(text: string) {
		const res = insertTextAtCursor(transcriptEl, contributorTranscript, text);
		contributorTranscript = res.value;
		submitProblem = '';
		await tick();
		if (transcriptEl) {
			transcriptEl.focus();
			transcriptEl.setSelectionRange(res.nextCaret, res.nextCaret);
		}
	}

	async function replaceTranscript(text: string) {
		contributorTranscript = text;
		submitProblem = '';
		await tick();
		if (transcriptEl) {
			transcriptEl.focus();
			transcriptEl.setSelectionRange(text.length, text.length);
		}
	}

	function categoryLabel(catId: string): string {
		const found = READ_CATEGORIES.find((c) => c.id === catId);
		if (found) return t(found.en, found.ne);
		if (catId === 'conversational') return t('Conversational', 'संवादात्मक');
		return catId;
	}
</script>

<div class="voice-studio stack-md">
	{#if !collection}
		<section class="callout stack-sm" aria-labelledby="{uid}-closed">
			<h3 id="{uid}-closed">
				{features
					? t('Voice collection is not open yet', 'आवाज सङ्कलन अझै खुला छैन')
					: t('Voice service cannot be reached right now', 'अहिले आवाज सेवामा जडान हुन सकेन')}
			</h3>
			<p>
				{features
					? t(
							'Public recording stays switched off until consent review and moderation are enabled. You can still test your microphone locally below — nothing leaves your browser.',
							'सहमति समीक्षा र मोडरेसन सुरु नहुँदासम्म सार्वजनिक रेकर्डिङ बन्द रहन्छ। तल आफ्नै माइक्रोफोन परीक्षण गर्न सक्नुहुन्छ — केही पनि ब्राउजरबाहिर जाँदैन।'
						)
					: t(
							'No audio can be uploaded right now. You can test your microphone locally below.',
							'अहिले कुनै अडियो अपलोड गर्न सकिँदैन। तल आफ्नै माइक्रोफोन परीक्षण गर्न सक्नुहुन्छ।'
						)}
			</p>
			<div class="mic-test-box">
				<VoiceRecorder {locale} maxSeconds={10} />
			</div>
		</section>
	{:else if !user && !guestAllowed}
		<section class="callout stack-sm" aria-labelledby="{uid}-signin">
			<h3 id="{uid}-signin">{t('Sign in to contribute voice', 'आवाज योगदान गर्न साइन इन गर्नुहोस्')}</h3>
			<p>
				{t(
					'Voice recordings require an account so your consent is recorded and you can delete or withdraw any recording later.',
					'तपाईंको सहमति अभिलेखमा राख्न र पछि जुनसुकै बेला रेकर्डिङ मेटाउन वा फिर्ता लिन खाता आवश्यक छ।'
				)}
			</p>
			<div class="row-wrap">
				<a class="btn btn-primary" href={`/signin?returnTo=${encodeURIComponent(returnTo)}`}>
					{t('Sign in', 'साइन इन')}
				</a>
			</div>
			<div class="mic-test-box">
				<p class="small-label">{t('Local microphone check (stays in this browser):', 'स्थानीय माइक्रोफोन जाँच (ब्राउजरभित्रै रहन्छ):')}</p>
				<VoiceRecorder {locale} maxSeconds={10} />
			</div>
		</section>
	{:else}
		<!-- Mode toggle: Read & Record vs Natural Speech -->
		<div class="studio-topbar">
			<div class="mode-switch-wrap">
				<ConnectedButtonGroup
					items={studioModeItems}
					value={studioMode}
					onchange={(next) => switchStudioMode(next as VoiceRecordingMode)}
					ariaLabel={t('Voice recording mode', 'आवाज रेकर्डिङ विधा')}
					size="md"
					variant="primary"
					wrap={true}
				/>
				<span class="mode-caption">
					{studioMode === 'read_aloud'
						? t('Short Nepali sentences read aloud', 'छोटा नेपाली वाक्य पढेर रेकर्ड')
						: t('Answer conversational topics in your own words', 'संवादात्मक विषयमा आफ्नै शब्दमा बोल्नुहोस्')}
				</span>
			</div>

			<div class="studio-status-pills">
				{#if lastSent}
					<span class="sent-pill" role="status">
						{t(
							`✓ Sent (${formatNumber(lastSent.count, locale)})`,
							`✓ पठाइयो (${formatNumber(lastSent.count, locale)})`
						)}
						{#if lastSent.points > 0}
							· +{formatNumber(lastSent.points, locale)} {t('pts', 'अङ्क')}
						{/if}
					</span>
				{/if}
				{#if onSwitchToVerify}
					<button type="button" class="btn btn-tonal btn-sm" onclick={onSwitchToVerify}>
						{t('Verify others’ voices', 'अरूको आवाज प्रमाणित गर्नुहोस्')}
					</button>
				{/if}
			</div>
		</div>

		{#if diversityCue}
			<p class="diversity-cue">{diversityCue}</p>
		{/if}

		<!-- Category filter chips for Read & Record -->
		{#if studioMode === 'read_aloud'}
			<div class="category-strip" role="group" aria-label={t('Sentence categories', 'वाक्य श्रेणीहरू')}>
				{#each READ_CATEGORIES as cat (cat.id)}
					<button
						type="button"
						class="cat-chip"
						class:active={selectedCategory === cat.id}
						aria-pressed={selectedCategory === cat.id}
						disabled={submitting}
						onclick={() => (selectedCategory = cat.id)}
					>
						{t(cat.en, cat.ne)}
					</button>
				{/each}
			</div>
		{/if}

		{#if promptState === 'loading'}
			<div class="prompt-well loading-well" role="status" aria-live="polite">
				<ExpressiveLoadingIndicator
					size="md"
					contained={true}
					label={t('Loading Nepali prompts', 'नेपाली वाक्य लोड हुँदैछ')}
				/>
				<span>{t('Loading Nepali prompts…', 'नेपाली वाक्यहरू लोड हुँदैछन्…')}</span>
			</div>
		{:else if promptState === 'failed'}
			<div class="prompt-well stack-sm">
				<p role="alert">{t('Prompts could not be loaded right now.', 'अहिले वाक्यहरू लोड हुन सकेनन्।')}</p>
				<button type="button" class="btn btn-outline btn-sm self-start" onclick={() => void loadPrompts()}>
					{t('Try again', 'फेरि प्रयास गर्नुहोस्')}
				</button>
			</div>
		{:else if !currentPrompt}
			<div class="prompt-well stack-sm">
				<p>
					{t(
						'You have recorded all open prompts in this category. Try another category or switch to Natural speech!',
						'यस श्रेणीका सबै खुला वाक्य पूरा गर्नुभयो। अर्को श्रेणी छान्नुहोस् वा स्वाभाविक बोलीमा जानुहोस्!'
					)}
				</p>
				<div class="row-wrap">
					{#if studioMode === 'read_aloud' && selectedCategory !== ''}
						<button type="button" class="btn btn-outline btn-sm" onclick={() => (selectedCategory = '')}>
							{t('Show all categories', 'सबै श्रेणी देखाउनुहोस्')}
						</button>
					{/if}
					<button type="button" class="btn btn-outline btn-sm" onclick={() => void loadPrompts()}>
						{t('Check for more prompts', 'थप वाक्य खोज्नुहोस्')}
					</button>
				</div>
			</div>
		{:else}
			<!-- Prompt Card -->
			<div class="prompt-well" bind:this={promptHeadingEl} tabindex="-1">
				<div class="prompt-meta-row">
					<span class="badge">
						{#if studioMode === 'natural_speech'}
							{t('Conversational topic', 'संवादात्मक विषय')}
						{:else if currentPrompt.category}
							{categoryLabel(currentPrompt.category)}
						{:else}
							{t(...KIND_LABELS[currentPrompt.kind])}
						{/if}
					</span>

					{#if currentPrompt.speakerCount !== null}
						<span class="coverage-pill">
							{#if currentPrompt.speakerCount === 0}
								{t('Needs first speaker', 'पहिलो वक्ता आवश्यक')}
							{:else if currentPrompt.speakerCount === 1}
								{t('1 speaker recorded — help diversify', '१ वक्ताले रेकर्ड गर्नुभएको छ — विविधता थप्नुहोस्')}
							{:else}
								{t(
									`${formatNumber(currentPrompt.speakerCount, locale)} speakers recorded — help diversify`,
									`${formatNumber(currentPrompt.speakerCount, locale)} वक्ताले रेकर्ड गर्नुभएको छ — विविधता थप्नुहोस्`
								)}
							{/if}
						</span>
					{/if}
				</div>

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

				{#if currentPrompt.promptEn && locale === 'en'}
					<p class="prompt-sub" lang="en">{currentPrompt.promptEn}</p>
				{/if}

				{#if currentPrompt.reference}
					<p class="prompt-sub">
						{t('Speak in Nepali:', 'नेपालीमा बोल्नुहोस्:')}
						<strong lang="ne">{currentPrompt.reference}</strong>
					</p>
				{/if}
			</div>

			<!-- Streamlined voice-v2 Consent -->
			{#if consentState === 'failed'}
				<div class="callout callout-amber stack-sm" role="alert">
					<p>
						{t(
							'Consent wording could not be loaded, so recording upload is paused.',
							'सहमतिको पाठ लोड हुन सकेन, त्यसैले रेकर्डिङ पठाउन रोकिएको छ।'
						)}
					</p>
					<button
						type="button"
						class="btn btn-outline btn-sm self-start"
						onclick={() => void loadConsent(locale)}
					>
						{t('Try again', 'फेरि प्रयास गर्नुहोस्')}
					</button>
				</div>
			{:else}
				<div class="consent-block stack-sm">
					<label class="checkbox-row required-consent">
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
								'I am 18+ and consent for this session to encrypted storage, Shrota ASR & quality checks, human reviewer verification, and Nepali speech research/training (removable anytime).',
								'म १८+ छु र यस सत्रका मेरा रेकर्डिङ सुरक्षित भण्डारण, श्रोता ASR र गुणस्तर जाँच, मानव प्रमाणीकरण तथा नेपाली वाक् अनुसन्धान/तालिममा प्रयोग गर्न सहमत छु (जुनसुकै बेला हटाउन मिल्ने)।'
							)}
						</span>
					</label>

					{#if consentMissing && !consentAccepted}
						<p id="{uid}-consent-err" class="field-error" role="alert">
							{t(
								'Please tick the required consent box above before recording.',
								'रेकर्ड गर्नुअघि माथिको अनिवार्य सहमति बाकसमा चिह्न लगाउनुहोस्।'
							)}
						</p>
					{:else}
						<span id="{uid}-consent-err" class="sr-only"></span>
					{/if}

					<!-- Separate, explicit, unchecked-by-default public dataset opt-in -->
					<div class="optional-consents">
						<label class="mini-checkbox">
							<input type="checkbox" bind:checked={allowPublicDataset} disabled={submitting} />
							<span>
								{t(
									'Optional: also allow my verified recordings in a future open public Nepali speech dataset.',
									'ऐच्छिक: मेरा प्रमाणित रेकर्डिङ भविष्यको खुला सार्वजनिक नेपाली वाक् डेटासेटमा पनि समावेश गर्न अनुमति दिन्छु।'
								)}
							</span>
						</label>

						{#if user}
							<label class="mini-checkbox">
								<input type="checkbox" bind:checked={allowAttribution} disabled={submitting} />
								<span>
									{t(
										'Optional: credit my display name in dataset acknowledgements.',
										'ऐच्छिक: डेटासेट आभार सूचीमा मेरो नाम उल्लेख गर्नुहोस्।'
									)}
								</span>
							</label>
						{/if}
					</div>
				</div>
			{/if}

			{#if needsTurnstile && features?.turnstileSiteKey}
				<TurnstileWidget
					siteKey={features.turnstileSiteKey}
					onToken={(tok) => (turnstileToken = tok)}
					resetKey={turnstileReset}
				/>
			{/if}

			<!-- Read & Record quick-flow toggle -->
			{#if studioMode === 'read_aloud'}
				<ExpressiveToggle
					variant="switch"
					checked={autoSendRead}
					onchange={(next) => (autoSendRead = next)}
					label={t('Stop & send automatically', 'रोक्नेबित्तिकै स्वतः पठाउनुहोस्')}
					description={t(
						'Turn off to listen and review before sending.',
						'पठाउनुअघि सुन्न र जाँच्न चाहेमा बन्द गर्नुहोस्।'
					)}
					disabled={submitting}
					lang={locale}
				/>
			{/if}

			<!-- Recorder -->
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
				<div class="status-banner" role="status" aria-live="polite">
					<ExpressiveLoadingIndicator
						size="md"
						contained={true}
						label={t('Uploading recording', 'रेकर्डिङ अपलोड हुँदैछ')}
					/>
					<span>{t('Uploading and checking audio quality…', 'अपलोड र अडियो गुणस्तर जाँच हुँदैछ…')}</span>
				</div>
			{/if}

			<!-- Mode B: Natural Speech Editable Devanagari Transcript + DevanagariHelperStrip -->
			{#if studioMode === 'natural_speech' && take && take.errors.length === 0}
				<div class="natural-transcript stack-sm">
					{#if transcribing}
						<div class="status-banner" role="status" aria-live="polite">
							<ExpressiveLoadingIndicator
								size="md"
								contained={true}
								label={t('Transcribing with Shrota', 'श्रोताबाट पाठ तयार हुँदैछ')}
							/>
							<span>
								{t(
									'Generating a draft Devanagari transcript with Shrota…',
									'श्रोताबाट मस्यौदा देवनागरी पाठ तयार हुँदैछ…'
								)}
							</span>
						</div>
					{:else if transcribeNote}
						<p class="draft-note">{transcribeNote}</p>
					{/if}

					<div class="form-field">
						<label for="{uid}-transcript">
							{t(
								'What you spoke (edit to match your exact Nepali words)',
								'तपाईंले के बोल्नुभयो (आफूले बोलेका ठ्याक्कै नेपाली शब्द मिल्ने गरी सम्पादन गर्नुहोस्)'
							)}
						</label>
						<textarea
							id="{uid}-transcript"
							rows="3"
							lang="ne"
							class="deva-textarea"
							bind:this={transcriptEl}
							bind:value={contributorTranscript}
							oninput={() => (submitProblem = '')}
							disabled={submitting}
							placeholder={t(
								'Write or correct your spoken Nepali sentence in Devanagari…',
								'तपाईंले बोल्नुभएको नेपाली वाक्य देवनागरीमा लेख्नुहोस् वा सच्याउनुहोस्…'
							)}
						></textarea>
					</div>

					<DevanagariHelperStrip
						defaultOpen={true}
						onInsert={insertIntoTranscript}
						onReplace={replaceTranscript}
						targetLabel={t('Inserts into your spoken transcript', 'तपाईंको बोलिएको पाठमा थपिन्छ')}
					/>
				</div>
			{/if}

			{#if submitProblem}
				<div class="callout callout-crimson" role="alert">
					<p>{submitProblem}</p>
				</div>
			{/if}

			<!-- Submit & Skip Action Bar -->
			<div class="studio-actions">
				{#if take && take.errors.length === 0 && (studioMode === 'natural_speech' || !autoSendRead || Boolean(submitProblem))}
					<button
						type="button"
						class="btn btn-primary"
						disabled={submitting || transcribing || !consent || (needsTurnstile && !turnstileToken)}
						onclick={() => void submitTake(take)}
					>
						{#if submitting}
							<ExpressiveLoadingIndicator size="sm" label={t('Sending', 'पठाउँदै')} />
							<span>{t('Sending…', 'पठाउँदै…')}</span>
						{:else if studioMode === 'natural_speech'}
							{t('Submit natural speech', 'स्वाभाविक बोली पठाउनुहोस्')}
						{:else}
							{t('Send recording', 'रेकर्डिङ पठाउनुहोस्')}
						{/if}
					</button>
				{/if}

				<button
					type="button"
					class="btn btn-outline"
					disabled={submitting || prompts.length < 2}
					onclick={() => void skipPrompt()}
				>
					{t('Skip prompt', 'अर्को वाक्यमा जानुहोस्')}
				</button>
			</div>
		{/if}

		<!-- Voluntary Speaker Diversity Card -->
		<SpeakerProfileCard
			{locale}
			signedIn={user !== null}
			onChange={(next) => (speakerProfile = next)}
		/>

		<!-- Expandable full voice-v2 consent & withdrawal disclosure -->
		<details class="consent-disclosure">
			<summary>
				{t('Full voice-v2 consent & withdrawal notice', 'पूर्ण voice-v2 सहमति र फिर्ता लिने सूचना')}
			</summary>
			<div class="disclosure-body">
				{#if consent}
					<p>{consent.body.intro}</p>
					<ul>
						{#if consent.body.adultConfirmed}<li>{consent.body.adultConfirmed}</li>{/if}
						{#if consent.body.store}<li>{consent.body.store}</li>{/if}
						{#if consent.body.asrAnalysis}<li>{consent.body.asrAnalysis}</li>{/if}
						{#if consent.body.humanReview}<li>{consent.body.humanReview}</li>{/if}
						{#if consent.body.trainingEval}<li>{consent.body.trainingEval}</li>{/if}
						{#if consent.body.publicDataset}<li>{consent.body.publicDataset}</li>{/if}
						{#if consent.body.attribution}<li>{consent.body.attribution}</li>{/if}
					</ul>
					<p>{consent.body.deletion}</p>
				{:else}
					<p>
						{t(
							'Recordings are encrypted, never used for speaker identification or voice cloning, and can be withdrawn or deleted anytime from Voice Lab or your Profile.',
							'रेकर्डिङ एन्क्रिप्टेड हुन्छन्, वक्ता पहिचान वा भ्वाइस क्लोनिङमा कहिल्यै प्रयोग हुँदैनन्, र जुनसुकै बेला भ्वाइस ल्याब वा प्रोफाइलबाट हटाउन मिल्छ।'
						)}
					</p>
				{/if}
			</div>
		</details>
	{/if}
</div>

<style>
	.voice-studio {
		width: 100%;
		min-width: 0;
	}

	.studio-topbar {
		display: flex;
		flex-wrap: wrap;
		align-items: flex-start;
		justify-content: space-between;
		gap: 0.75rem 1.25rem;
	}

	.mode-switch-wrap {
		display: flex;
		flex-direction: column;
		align-items: flex-start;
		gap: 0.35rem;
		min-width: 0;
	}

	.mode-caption {
		font-size: var(--type-meta);
		color: var(--ink-muted);
	}

	.studio-status-pills {
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		gap: 0.5rem;
	}

	.sent-pill {
		display: inline-flex;
		align-items: center;
		gap: 0.3rem;
		padding: 0.32rem 0.82rem;
		border-radius: var(--radius-pill);
		background: var(--status-success-bg);
		color: var(--status-success);
		font-size: var(--type-meta);
		font-weight: 700;
		font-variant-numeric: tabular-nums;
	}

	.diversity-cue {
		margin: 0;
		padding: 0.62rem 0.95rem;
		border-radius: var(--radius-lg);
		background: var(--surface-container);
		font-size: var(--type-meta);
		color: var(--ink-secondary);
	}

	.category-strip {
		display: flex;
		flex-wrap: nowrap;
		gap: 0.4rem;
		overflow-x: auto;
		overscroll-behavior-x: contain;
		padding-bottom: 0.25rem;
		scrollbar-width: thin;
	}

	@media (min-width: 54rem) {
		.category-strip {
			flex-wrap: wrap;
			overflow-x: visible;
		}
	}

	.cat-chip {
		min-height: 36px;
		padding: 0.32rem 0.82rem;
		border-radius: var(--shape-morph-active);
		border: 1px solid transparent;
		background: var(--surface-container);
		color: var(--ink-secondary);
		font-size: 0.84rem;
		font-weight: 600;
		white-space: nowrap;
		flex-shrink: 0;
		cursor: pointer;
		touch-action: manipulation;
		transition:
			background-color var(--motion-effects-fast),
			color var(--motion-effects-fast),
			border-radius var(--motion-spatial-fast);
	}

	@media (hover: hover) and (pointer: fine) {
		.cat-chip:hover:not(.active):not(:disabled) {
			background: var(--surface-container-high);
			color: var(--ink-primary);
		}
	}

	.cat-chip.active {
		border-radius: var(--radius-pill);
		background: var(--secondary-container);
		color: var(--on-secondary-container);
	}

	.prompt-well {
		background: var(--surface-container-lowest);
		border-radius: var(--radius-xl);
		box-shadow: var(--shadow-tonal);
		padding: clamp(1.15rem, 2.5vw, 1.7rem);
		display: flex;
		flex-direction: column;
		gap: 0.7rem;
	}

	.loading-well {
		flex-direction: row;
		align-items: center;
		gap: 0.85rem;
		color: var(--ink-secondary);
		font-weight: 500;
	}

	.prompt-meta-row {
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		gap: 0.45rem 0.75rem;
	}

	.coverage-pill {
		font-size: 0.78rem;
		font-weight: 600;
		padding: 0.2rem 0.68rem;
		border-radius: var(--radius-pill);
		background: var(--surface-container);
		color: var(--ink-secondary);
	}

	.prompt-text {
		margin: 0;
		font-family: var(--font-display);
		font-size: clamp(1.45rem, 2.8vw, 2.05rem);
		font-weight: 700;
		line-height: 1.55;
		color: var(--ink-primary);
		overflow-wrap: break-word;
	}

	.prompt-sub {
		margin: 0;
		font-size: 0.92rem;
		color: var(--ink-secondary);
	}

	.consent-block {
		width: 100%;
	}

	.required-consent {
		cursor: pointer;
		color: var(--ink-primary);
		font-size: var(--type-ui);
		line-height: 1.5;
		background: var(--surface-container);
		border-color: var(--outline-hairline);
		border-radius: var(--radius-lg);
	}

	.optional-consents {
		display: flex;
		flex-direction: column;
		gap: 0.4rem;
		padding-left: 0.25rem;
	}

	.mini-checkbox {
		display: flex;
		align-items: flex-start;
		gap: 0.55rem;
		cursor: pointer;
		font-size: var(--type-meta);
		color: var(--ink-secondary);
		line-height: 1.45;
	}

	.mini-checkbox input[type='checkbox'] {
		margin-top: 0.18rem;
		width: 1rem;
		height: 1rem;
		accent-color: var(--accent-primary);
		flex-shrink: 0;
	}

	.field-error {
		margin: 0;
		font-size: var(--type-ui);
		font-weight: 600;
		color: var(--status-danger);
	}

	.status-banner {
		display: flex;
		align-items: center;
		gap: 0.85rem;
		padding: 0.85rem 1.05rem;
		border-radius: var(--radius-xl);
		background: var(--surface-container);
		color: var(--ink-primary);
		font-size: var(--type-ui);
		font-weight: 600;
	}

	.draft-note {
		margin: 0;
		font-size: var(--type-meta);
		color: var(--ink-secondary);
		background: var(--surface-container);
		padding: 0.6rem 0.85rem;
		border-radius: var(--radius-md);
	}

	.deva-textarea {
		font-size: 1.15rem;
		line-height: 1.7;
		min-height: 5.5rem;
	}

	.studio-actions {
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		gap: 0.65rem;
		padding-top: 0.65rem;
		border-top: 1px solid var(--outline-hairline);
	}

	.mic-test-box {
		width: 100%;
		padding-top: 0.55rem;
		border-top: 1px solid var(--outline-hairline);
	}

	.small-label {
		margin: 0 0 0.5rem;
		font-size: var(--type-meta);
		font-weight: 600;
		color: var(--ink-muted);
	}

	.consent-disclosure {
		font-size: var(--type-meta);
		color: var(--ink-muted);
	}

	.consent-disclosure summary {
		cursor: pointer;
		font-weight: 600;
		color: var(--ink-secondary);
		padding: 0.25rem 0;
	}

	.disclosure-body {
		margin-top: 0.5rem;
		padding: 0.95rem 1.1rem;
		border-radius: var(--radius-lg);
		background: var(--surface-container);
		display: flex;
		flex-direction: column;
		gap: 0.45rem;
		line-height: 1.55;
	}

	.disclosure-body p {
		margin: 0;
		color: var(--ink-secondary);
	}

	.disclosure-body ul {
		margin: 0;
		padding-left: 1.25rem;
		display: flex;
		flex-direction: column;
		gap: 0.25rem;
		color: var(--ink-secondary);
	}

	.self-start {
		align-self: flex-start;
	}

	@media (prefers-contrast: more) {
		.cat-chip,
		.prompt-well,
		.status-banner,
		.disclosure-body {
			border: 1px solid var(--border-control);
		}
	}
</style>
