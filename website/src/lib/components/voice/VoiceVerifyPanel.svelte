<!--
  Community Voice Verification ("आवाज प्रमाणीकरण — Voice Verification") embedded in Playground Mode I.
  Strictly blind: NEVER displays ASR transcript, confidence score, WER/CER, contributor identity,
  or prior reviewer votes.
-->
<script lang="ts">
	import { onDestroy, tick, untrack } from 'svelte';
	import DevanagariHelperStrip from '$lib/components/DevanagariHelperStrip.svelte';
	import {
		ConnectedButtonGroup,
		ExpressiveLoadingIndicator,
		type ConnectedButtonItem
	} from '$lib/components/m3e';
	import {
		ApiError,
		getVoiceVerifyAudio,
		getVoiceVerifyQueue,
		submitVoiceVote,
		type Features,
		type SessionUser,
		type VoiceVerifyQueueItem,
		type VoiceVerifyVerdict
	} from '$lib/client/api';
	import { insertTextAtCursor } from '$lib/formHelpers';
	import { pickText, type Locale } from '$lib/i18n';
	import { formatClock, formatNumber } from '$lib/voice/format';

	interface Props {
		locale: Locale;
		features: Features | null;
		user: SessionUser | null;
		onVerified?: (event: { verdict: VoiceVerifyVerdict; pointsPending: number }) => void;
		onSignedOut?: () => void;
		onSwitchToRecord?: () => void;
	}

	let { locale, features, user, onVerified, onSignedOut, onSwitchToRecord }: Props = $props();
	const uid = $props.id();
	const t = (en: string, ne: string) => pickText(locale, en, ne);

	interface ChoiceSpec {
		verdict: VoiceVerifyVerdict;
		key: string;
		ne: string;
		en: string;
		tone: 'positive' | 'caution' | 'danger' | 'neutral';
	}

	const CHOICES: readonly ChoiceSpec[] = [
		{
			verdict: 'exact_match',
			key: '1',
			ne: 'ठ्याक्कै मिल्छ',
			en: 'Recording matches the transcript',
			tone: 'positive'
		},
		{
			verdict: 'partial_match',
			key: '2',
			ne: 'आंशिक रूपमा मिल्छ',
			en: 'Partially matches',
			tone: 'caution'
		},
		{
			verdict: 'mismatch',
			key: '3',
			ne: 'मिल्दैन',
			en: 'Recording does not match',
			tone: 'caution'
		},
		{
			verdict: 'poor_audio',
			key: '4',
			ne: 'आवाज स्पष्ट छैन',
			en: 'Poor audio quality',
			tone: 'neutral'
		},
		{
			verdict: 'inappropriate',
			key: '5',
			ne: 'आपत्तिजनक सामग्री छ',
			en: 'Inappropriate content',
			tone: 'danger'
		},
		{
			verdict: 'personal_info',
			key: '6',
			ne: 'व्यक्तिगत जानकारी छ',
			en: 'Contains personal information',
			tone: 'danger'
		},
		{
			verdict: 'skip',
			key: '7',
			ne: 'छोड्नुहोस्',
			en: 'Skip',
			tone: 'neutral'
		}
	] as const;

	const SPEEDS = [0.75, 1, 1.25, 1.5] as const;
	const speedItems: readonly ConnectedButtonItem[] = SPEEDS.map((rate) => ({
		id: String(rate),
		label: `${rate}x`,
		lang: 'en'
	}));

	let queue = $state<VoiceVerifyQueueItem[]>([]);
	let queueState = $state<'idle' | 'loading' | 'ready' | 'failed'>('idle');
	let queueError = $state('');

	let audioEl = $state<HTMLAudioElement | null>(null);
	let audioUrl = $state<string | null>(null);
	let audioLoading = $state(false);
	let audioError = $state('');
	let playing = $state(false);
	let currentTime = $state(0);
	let duration = $state(0);
	let playbackRate = $state<number>(1);

	// Telemetry for anti-abuse (listenMs & reviewDurationMs)
	let openedAt = 0;
	let listenAccumMs = 0;
	let playStartedAt: number | null = null;

	// Pending verdict state (for partial_match / mismatch transcript proposal, or quarantine confirm)
	let pendingVerdict = $state<VoiceVerifyVerdict | null>(null);
	let proposedTranscript = $state('');
	let proposalEl = $state<HTMLTextAreaElement | null>(null);

	let submitting = $state(false);
	let submitError = $state('');
	let lastFeedback = $state('');
	let sessionVerifiedCount = $state(0);

	let audioLoadSeq = 0;

	const currentItem = $derived<VoiceVerifyQueueItem | null>(queue[0] ?? null);
	const currentItemId = $derived(currentItem ? (currentItem.recordingId || currentItem.id || '') : '');
	const currentTranscript = $derived(
		currentItem ? (currentItem.transcript || currentItem.expectedTranscript || '') : ''
	);
	const needsCorrectionBox = $derived(
		pendingVerdict === 'partial_match' || pendingVerdict === 'mismatch'
	);
	const needsFlagConfirm = $derived(
		pendingVerdict === 'inappropriate' || pendingVerdict === 'personal_info'
	);

	function revokeAudio() {
		if (audioUrl) {
			URL.revokeObjectURL(audioUrl);
			audioUrl = null;
		}
	}

	function flushListenMs(): number {
		if (playStartedAt !== null) {
			listenAccumMs += Math.max(0, Date.now() - playStartedAt);
			playStartedAt = null;
		}
		return Math.round(listenAccumMs);
	}

	function resetItemState() {
		playing = false;
		currentTime = 0;
		duration = currentItem?.durationMs ? currentItem.durationMs / 1000 : 0;
		openedAt = Date.now();
		listenAccumMs = 0;
		playStartedAt = null;
		pendingVerdict = null;
		proposedTranscript = '';
		submitError = '';
		audioError = '';
	}

	async function loadAudioFor(item: VoiceVerifyQueueItem | null) {
		const seq = ++audioLoadSeq;
		revokeAudio();
		resetItemState();
		const targetId = item ? (item.recordingId || item.id || '') : '';
		if (!item || !targetId) return;

		audioLoading = true;
		try {
			const blob = await getVoiceVerifyAudio(targetId);
			if (seq !== audioLoadSeq) return;
			audioUrl = URL.createObjectURL(blob);
			await tick();
			if (audioEl) {
				audioEl.playbackRate = playbackRate;
			}
		} catch (error) {
			if (seq !== audioLoadSeq) return;
			if (error instanceof ApiError && error.status === 401) {
				onSignedOut?.();
				return;
			}
			audioError = t(
				'Could not load this audio clip. You can try again or skip it.',
				'यो अडियो क्लिप लोड हुन सकेन। फेरि प्रयास गर्नुहोस् वा छोड्नुहोस्।'
			);
		} finally {
			if (seq === audioLoadSeq) audioLoading = false;
		}
	}

	async function loadQueue() {
		if (!user) return;
		queueState = 'loading';
		queueError = '';
		submitError = '';
		try {
			const res = await getVoiceVerifyQueue(15);
			queue = res.items ?? [];
			queueState = 'ready';
			await loadAudioFor(queue[0] ?? null);
		} catch (error) {
			queueState = 'failed';
			if (error instanceof ApiError && error.status === 401) {
				onSignedOut?.();
				return;
			}
			queueError =
				error instanceof ApiError
					? error.errors[0] ?? t('Verification queue could not be loaded.', 'प्रमाणीकरण लाम लोड हुन सकेन।')
					: t('Verification queue could not be loaded.', 'प्रमाणीकरण लाम लोड हुन सकेन।');
		}
	}

	$effect(() => {
		const signedIn = user !== null;
		if (signedIn) {
			untrack(() => void loadQueue());
		} else {
			untrack(() => {
				revokeAudio();
				queue = [];
				queueState = 'idle';
			});
		}
	});

	onDestroy(() => {
		flushListenMs();
		revokeAudio();
	});

	function togglePlay() {
		if (!audioEl || !audioUrl) return;
		if (audioEl.paused) {
			audioEl.playbackRate = playbackRate;
			void audioEl.play().catch(() => {});
		} else {
			audioEl.pause();
		}
	}

	function replay() {
		if (!audioEl || !audioUrl) return;
		audioEl.currentTime = 0;
		currentTime = 0;
		audioEl.playbackRate = playbackRate;
		void audioEl.play().catch(() => {});
	}

	function setSpeed(rate: number) {
		playbackRate = rate;
		if (audioEl) audioEl.playbackRate = rate;
	}

	function handleScrub(event: Event) {
		const value = Number((event.currentTarget as HTMLInputElement).value);
		if (audioEl && Number.isFinite(value)) {
			audioEl.currentTime = value;
			currentTime = value;
		}
	}

	function onAudioPlay() {
		playing = true;
		if (playStartedAt === null) playStartedAt = Date.now();
	}

	function onAudioPauseOrEnd() {
		playing = false;
		if (playStartedAt !== null) {
			listenAccumMs += Math.max(0, Date.now() - playStartedAt);
			playStartedAt = null;
		}
	}

	function onAudioTimeUpdate() {
		if (!audioEl) return;
		currentTime = audioEl.currentTime;
		if (Number.isFinite(audioEl.duration) && audioEl.duration > 0) {
			duration = audioEl.duration;
		}
	}

	function onAudioLoadedMetadata() {
		if (!audioEl) return;
		audioEl.playbackRate = playbackRate;
		if (Number.isFinite(audioEl.duration) && audioEl.duration > 0) {
			duration = audioEl.duration;
		}
	}

	function handleChoiceClick(verdict: VoiceVerifyVerdict) {
		if (!currentItem || submitting) return;
		submitError = '';
		if (verdict === 'partial_match' || verdict === 'mismatch') {
			pendingVerdict = verdict;
			void tick().then(() => proposalEl?.focus());
			return;
		}
		if (verdict === 'inappropriate' || verdict === 'personal_info') {
			pendingVerdict = verdict;
			return;
		}
		void sendVote(verdict);
	}

	async function sendVote(verdict: VoiceVerifyVerdict) {
		if (!currentItem || submitting) return;
		submitting = true;
		submitError = '';
		if (audioEl && !audioEl.paused) audioEl.pause();
		const listenMs = flushListenMs();
		const reviewDurationMs = Math.max(0, Date.now() - openedAt);
		const cleanedProposal = proposedTranscript.normalize('NFC').replace(/\s+/g, ' ').trim();

		const audioQualityOk =
			verdict === 'poor_audio' ? false : verdict === 'skip' ? undefined : true;
		const transcriptCorrect =
			verdict === 'exact_match'
				? true
				: verdict === 'partial_match' || verdict === 'mismatch'
					? false
					: undefined;

		const itemId = currentItemId;
		if (!itemId) {
			submitting = false;
			return;
		}
		try {
			const res = await submitVoiceVote(itemId, {
				transcriptRevision: currentItem.transcriptRevision,
				verdict,
				audioQualityOk,
				transcriptCorrect,
				proposedTranscript:
					(verdict === 'partial_match' || verdict === 'mismatch') && cleanedProposal
						? cleanedProposal
						: undefined,
				listenMs,
				reviewDurationMs
			});

			if (verdict !== 'skip') {
				sessionVerifiedCount += 1;
				lastFeedback = t(
					`✓ Verification saved (${formatNumber(sessionVerifiedCount, locale)} this session)`,
					`✓ प्रमाणीकरण सुरक्षित भयो (यस सत्रमा ${formatNumber(sessionVerifiedCount, locale)})`
				);
			} else {
				lastFeedback = t('Skipped to the next recording.', 'अर्को रेकर्डिङमा सारियो।');
			}

			onVerified?.({
				verdict,
				pointsPending: res.pointsAwarded ?? res.pointsPending ?? 0
			});

			queue = queue.filter((q) => (q.recordingId || q.id) !== itemId);
			if (queue.length === 0) {
				await loadQueue();
			} else {
				await loadAudioFor(queue[0]);
			}
		} catch (error) {
			if (error instanceof ApiError && error.status === 401) {
				onSignedOut?.();
				return;
			}
			if (error instanceof ApiError && error.code === 'stale_revision') {
				submitError = t(
					'The transcript was updated by another reviewer. Refreshing queue…',
					'अर्को समीक्षकले पाठ अद्यावधिक गर्नुभएको छ। लाम ताजा गरिँदैछ…'
				);
				void loadQueue();
				return;
			}
			submitError =
				error instanceof ApiError
					? locale === 'ne' && error.errorsNe[0]
						? error.errorsNe[0]
						: error.errors[0] ?? t('Vote could not be saved. Try again.', 'मत सुरक्षित हुन सकेन। फेरि प्रयास गर्नुहोस्।')
					: t('Vote could not be saved. Try again.', 'मत सुरक्षित हुन सकेन। फेरि प्रयास गर्नुहोस्।');
		} finally {
			submitting = false;
		}
	}

	async function insertProposal(text: string) {
		const res = insertTextAtCursor(proposalEl, proposedTranscript, text);
		proposedTranscript = res.value;
		await tick();
		if (proposalEl) {
			proposalEl.focus();
			proposalEl.setSelectionRange(res.nextCaret, res.nextCaret);
		}
	}

	async function replaceProposal(text: string) {
		proposedTranscript = text;
		await tick();
		if (proposalEl) {
			proposalEl.focus();
			proposalEl.setSelectionRange(text.length, text.length);
		}
	}

	function handleWindowKeydown(event: KeyboardEvent) {
		if (!user || !currentItem || submitting) return;
		if (event.metaKey || event.ctrlKey || event.altKey) return;
		const target = event.target as HTMLElement | null;
		if (
			target &&
			(target.tagName === 'INPUT' ||
				target.tagName === 'TEXTAREA' ||
				target.tagName === 'SELECT' ||
				target.isContentEditable)
		) {
			return;
		}

		if (event.key === ' ' && target?.tagName !== 'BUTTON') {
			event.preventDefault();
			togglePlay();
			return;
		}
		if (event.key.toLowerCase() === 'r') {
			event.preventDefault();
			replay();
			return;
		}
		if (pendingVerdict) {
			if (event.key === 'Escape') {
				event.preventDefault();
				pendingVerdict = null;
			}
			return;
		}

		const idx = Number(event.key) - 1;
		if (idx >= 0 && idx < CHOICES.length) {
			event.preventDefault();
			handleChoiceClick(CHOICES[idx].verdict);
		}
	}
</script>

<svelte:window onkeydown={handleWindowKeydown} />

<div class="verify-panel stack-md">
	{#if !features?.accounts}
		<div class="callout stack-sm">
			<h3>{t('Voice verification is offline right now', 'आवाज प्रमाणीकरण अहिले अफलाइन छ')}</h3>
			<p>
				{t(
					'Connect the Language Lab API to review and verify community Nepali voice recordings.',
					'सामुदायिक नेपाली आवाज रेकर्डिङ समीक्षा र प्रमाणित गर्न भाषा ल्याब API जडान आवश्यक छ।'
				)}
			</p>
		</div>
	{:else if !user}
		<div class="callout stack-sm" aria-labelledby="{uid}-signin-title">
			<h3 id="{uid}-signin-title">
				{t('Sign in to verify community voices', 'सामुदायिक आवाज प्रमाणित गर्न साइन इन गर्नुहोस्')}
			</h3>
			<p>
				{t(
					'Voice verification is blind and requires a signed-in account so reviewers never evaluate their own recordings and earn verified contributor points.',
					'आवाज प्रमाणीकरण निष्पक्ष र स्वतन्त्र हुन्छ। आफ्नै रेकर्डिङ नपरोस् र प्रमाणित अङ्क जोड्न सकियोस् भनेर साइन इन आवश्यक छ।'
				)}
			</p>
			<div class="row-wrap">
				<a
					class="btn btn-primary"
					href={`/signin?returnTo=${encodeURIComponent('/playground?mode=voice_verify')}`}
				>
					{t('Sign in to start verifying', 'प्रमाणीकरण सुरु गर्न साइन इन गर्नुहोस्')}
				</a>
				{#if onSwitchToRecord}
					<button type="button" class="btn btn-outline" onclick={onSwitchToRecord}>
						{t('Or record your voice in Mode H', 'वा विधा H मा आवाज रेकर्ड गर्नुहोस्')}
					</button>
				{/if}
			</div>
		</div>
	{:else}
		<!-- Header with session count & blind-review reminder -->
		<div class="verify-header">
			<p class="blind-reminder">
				{t(
					'Judge what was actually spoken, not what you think was intended.',
					'वक्ताले के भन्न खोज्नुभएको होइन, वास्तवमा के बोल्नुभयो सो आधारमा जाँच्नुहोस्।'
				)}
			</p>
			<div class="header-badges">
				<span class="badge badge-forest tabular">
					{t(
						`Verified: ${formatNumber(sessionVerifiedCount, locale)}`,
						`प्रमाणित: ${formatNumber(sessionVerifiedCount, locale)}`
					)}
				</span>
				{#if queue.length > 0}
					<span class="badge tabular">
						{t(
							`${formatNumber(queue.length, locale)} ready`,
							`${formatNumber(queue.length, locale)} बाँकी`
						)}
					</span>
				{/if}
			</div>
		</div>

		{#if lastFeedback}
			<p class="feedback-line" role="status">{lastFeedback}</p>
		{/if}

		{#if queueState === 'loading'}
			<div class="verify-well loading-well" role="status" aria-live="polite">
				<ExpressiveLoadingIndicator
					size="md"
					contained={true}
					label={t('Loading next recording', 'अर्को रेकर्डिङ लोड हुँदैछ')}
				/>
				<span>
					{t('Loading next recording to verify…', 'प्रमाणीकरणका लागि अर्को रेकर्डिङ लोड हुँदैछ…')}
				</span>
			</div>
		{:else if queueState === 'failed'}
			<div class="callout callout-crimson stack-sm" role="alert">
				<p>{queueError}</p>
				<button type="button" class="btn btn-outline btn-sm self-start" onclick={() => void loadQueue()}>
					{t('Try again', 'फेरि प्रयास गर्नुहोस्')}
				</button>
			</div>
		{:else if !currentItem}
			<!-- Honest empty state -->
			<div class="verify-well empty-state stack-sm">
				<h3>
					{t(
						'You are all caught up on voice verification!',
						'तपाईंले उपलब्ध सबै आवाज प्रमाणीकरण पूरा गर्नुभयो!'
					)}
				</h3>
				<p>
					{t(
						'There are no recordings waiting for your review right now. Help grow the dataset by recording a few sentences yourself.',
						'अहिले तपाईंको समीक्षाका लागि कुनै रेकर्डिङ बाँकी छैन। केही वाक्य आफैँ रेकर्ड गरेर नेपाली आवाज डेटासेट बढाउन सहयोग गर्नुहोस्।'
					)}
				</p>
				<div class="row-wrap">
					{#if onSwitchToRecord}
						<button type="button" class="btn btn-primary" onclick={onSwitchToRecord}>
							{t('Record your voice (Mode H)', 'आवाज रेकर्ड गर्नुहोस् (विधा H)')}
						</button>
					{/if}
					<button type="button" class="btn btn-outline" onclick={() => void loadQueue()}>
						{t('Check queue again', 'लाम फेरि जाँच्नुहोस्')}
					</button>
				</div>
			</div>
		{:else}
			<!-- Expected Transcript Card (Strictly blind: NO ASR, NO WER/CER, NO speaker name, NO prior votes) -->
			<div class="verify-well stack-sm">
				<div class="transcript-head">
					<span class="badge">
						{currentItem.recordingMode === 'natural_speech'
							? t('Natural speech transcript', 'स्वाभाविक बोली पाठ')
							: t('Expected Devanagari transcript', 'अपेक्षित देवनागरी पाठ')}
					</span>
					<span class="shortcut-hint">
						{t('Keys: Space Play · R Replay · 1–7 Vote', 'कुञ्जी: Space बजाउनुहोस् · R दोहोर्‍याउनुहोस् · 1–7 मत')}
					</span>
				</div>
				<p class="expected-transcript" lang="ne">{currentTranscript}</p>
			</div>

			<!-- Custom Accessible HTML5 Audio Player -->
			<div class="player-box stack-sm" aria-label={t('Voice recording playback', 'आवाज रेकर्डिङ प्लेयर')}>
				<!-- svelte-ignore a11y_media_has_caption -->
				<audio
					bind:this={audioEl}
					src={audioUrl ?? undefined}
					preload="auto"
					onplay={onAudioPlay}
					onpause={onAudioPauseOrEnd}
					onended={onAudioPauseOrEnd}
					ontimeupdate={onAudioTimeUpdate}
					onloadedmetadata={onAudioLoadedMetadata}
				></audio>

				{#if audioLoading}
					<div class="player-loading" role="status" aria-live="polite">
						<ExpressiveLoadingIndicator
							size="sm"
							contained={true}
							label={t('Loading audio clip', 'अडियो क्लिप लोड हुँदैछ')}
						/>
						<span>{t('Loading audio clip…', 'अडियो क्लिप लोड हुँदैछ…')}</span>
					</div>
				{:else if audioError}
					<div class="callout callout-amber stack-sm" role="alert">
						<p>{audioError}</p>
						<button
							type="button"
							class="btn btn-outline btn-sm self-start"
							onclick={() => void loadAudioFor(currentItem)}
						>
							{t('Reload audio', 'अडियो फेरि लोड गर्नुहोस्')}
						</button>
					</div>
				{:else}
					<div class="player-controls">
						<button
							type="button"
							class="btn btn-primary play-btn"
							disabled={!audioUrl}
							onclick={togglePlay}
							aria-label={playing ? t('Pause recording', 'रोक्नुहोस्') : t('Play recording', 'सुन्नुहोस्')}
						>
							{#if playing}
								<svg viewBox="0 0 24 24" width="18" height="18" aria-hidden="true">
									<rect x="6" y="5" width="4" height="14" rx="1" />
									<rect x="14" y="5" width="4" height="14" rx="1" />
								</svg>
								{t('Pause', 'रोक्नुहोस्')}
							{:else}
								<svg viewBox="0 0 24 24" width="18" height="18" aria-hidden="true">
									<polygon points="6,4 20,12 6,20" />
								</svg>
								{t('Play', 'सुन्नुहोस्')}
							{/if}
						</button>

						<button
							type="button"
							class="btn btn-outline btn-sm"
							disabled={!audioUrl}
							onclick={replay}
						>
							{t('Replay', 'फेरि सुन्नुहोस्')}
						</button>

						<div class="scrubber-wrap">
							<label for="{uid}-scrub" class="sr-only">
								{t('Audio playback position', 'अडियो समय स्थिति')}
							</label>
							<input
								id="{uid}-scrub"
								type="range"
								class="scrubber"
								min="0"
								max={Math.max(0.1, duration)}
								step="0.05"
								value={currentTime}
								disabled={!audioUrl}
								oninput={handleScrub}
							/>
							<span class="time-readout tabular">
								{formatClock(currentTime, locale)} / {formatClock(duration, locale)}
							</span>
						</div>

						<ConnectedButtonGroup
							items={speedItems}
							value={String(playbackRate)}
							onchange={(next) => setSpeed(Number(next))}
							ariaLabel={t('Playback speed', 'बजाउने गति')}
							size="sm"
							variant="tonal"
						/>
					</div>
				{/if}
			</div>

			{#if submitError}
				<div class="callout callout-crimson" role="alert">
					<p>{submitError}</p>
				</div>
			{/if}

			<!-- 7 Verification Choice Buttons -->
			<div class="choices-grid" role="group" aria-label={t('Verification choices', 'प्रमाणीकरण विकल्पहरू')}>
				{#each CHOICES as choice (choice.verdict)}
					<button
						type="button"
						class={`choice-btn tone-${choice.tone}`}
						class:selected={pendingVerdict === choice.verdict}
						disabled={submitting}
						onclick={() => handleChoiceClick(choice.verdict)}
					>
						<span class="choice-top">
							<span class="choice-ne" lang="ne">{choice.ne}</span>
							<kbd class="choice-key" aria-hidden="true">{choice.key}</kbd>
						</span>
						<span class="choice-en" lang="en">{choice.en}</span>
					</button>
				{/each}
			</div>

			<!-- Optional Propose Corrected Transcript for partial_match / mismatch -->
			{#if needsCorrectionBox && pendingVerdict}
				<div class="followup-box stack-sm">
					<div class="followup-head">
						<strong>
							{pendingVerdict === 'partial_match'
								? t(
										'Partially matches — optionally propose the exact spoken transcript',
										'आंशिक रूपमा मिल्छ — ऐच्छिक रूपमा ठ्याक्कै बोलिएको पाठ सुझाव दिनुहोस्'
									)
								: t(
										'Does not match — optionally type what was actually spoken',
										'मिल्दैन — ऐच्छिक रूपमा वास्तवमा बोलिएको कुरा लेख्नुहोस्'
									)}
						</strong>
						<button
							type="button"
							class="btn btn-ghost btn-sm"
							onclick={() => {
								proposedTranscript = currentTranscript;
								proposalEl?.focus();
							}}
						>
							{t('Copy transcript to edit', 'सम्पादन गर्न पाठ सार्नुहोस्')}
						</button>
					</div>

					<div class="form-field">
						<label for="{uid}-proposal">
							{t('Proposed corrected Nepali transcript (optional)', 'प्रस्तावित शुद्ध नेपाली पाठ (ऐच्छिक)')}
						</label>
						<textarea
							id="{uid}-proposal"
							rows="2"
							lang="ne"
							class="proposal-input"
							bind:this={proposalEl}
							bind:value={proposedTranscript}
							disabled={submitting}
							placeholder={t(
								'Leave blank to submit without a transcript edit, or write what was spoken…',
								'पाठ नसुधारी पठाउन खाली छोड्नुहोस्, वा वास्तवमा बोलिएको कुरा लेख्नुहोस्…'
							)}
						></textarea>
					</div>

					<DevanagariHelperStrip
						defaultOpen={false}
						onInsert={insertProposal}
						onReplace={replaceProposal}
						targetLabel={t('Inserts into proposed transcript', 'प्रस्तावित पाठमा थपिन्छ')}
					/>

					<div class="row-wrap">
						<button
							type="button"
							class="btn btn-primary"
							disabled={submitting}
							onclick={() => pendingVerdict && void sendVote(pendingVerdict)}
						>
							{#if submitting}
								<ExpressiveLoadingIndicator size="sm" label={t('Submitting', 'पठाउँदै')} />
								<span>{t('Submitting…', 'पठाउँदै…')}</span>
							{:else}
								{t('Confirm & submit vote', 'पुष्टि गरी मत पठाउनुहोस्')}
							{/if}
						</button>
						<button
							type="button"
							class="btn btn-ghost"
							disabled={submitting}
							onclick={() => {
								pendingVerdict = null;
								proposedTranscript = '';
							}}
						>
							{t('Cancel', 'रद्द गर्नुहोस्')}
						</button>
					</div>
				</div>
			{/if}

			<!-- Inline 1-step confirm guard for quarantine flags -->
			{#if needsFlagConfirm && pendingVerdict}
				<div class="callout callout-crimson stack-sm" role="alert">
					<p>
						{pendingVerdict === 'inappropriate'
							? t(
									'Flag this recording as inappropriate content? It will be quarantined immediately for moderator review.',
									'यो रेकर्डिङलाई आपत्तिजनक सामग्रीका रूपमा चिह्न लगाउने? यो तुरुन्तै मोडरेटर जाँचका लागि क्वारेन्टाइन हुनेछ।'
								)
							: t(
									'Flag this recording as containing personal information (phone, address, name, etc.)? It will be quarantined immediately for moderator review.',
									'यो रेकर्डिङमा व्यक्तिगत जानकारी (फोन, ठेगाना, नाम आदि) छ भनी चिह्न लगाउने? यो तुरुन्तै मोडरेटर जाँचका लागि क्वारेन्टाइन हुनेछ।'
								)}
					</p>
					<div class="row-wrap">
						<button
							type="button"
							class="btn btn-primary btn-sm"
							disabled={submitting}
							onclick={() => pendingVerdict && void sendVote(pendingVerdict)}
						>
							{submitting ? t('Sending…', 'पठाउँदै…') : t('Confirm flag', 'चिह्न पुष्टि गर्नुहोस्')}
						</button>
						<button
							type="button"
							class="btn btn-outline btn-sm"
							disabled={submitting}
							onclick={() => (pendingVerdict = null)}
						>
							{t('Cancel', 'रद्द गर्नुहोस्')}
						</button>
					</div>
				</div>
			{/if}
		{/if}
	{/if}
</div>

<style>
	.verify-panel {
		width: 100%;
		min-width: 0;
	}

	.verify-header {
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		justify-content: space-between;
		gap: 0.65rem 1rem;
		padding: 0.75rem 1rem;
		border-radius: var(--radius-xl);
		background: var(--surface-container);
	}

	.blind-reminder {
		margin: 0;
		font-size: var(--type-ui);
		font-weight: 600;
		color: var(--ink-primary);
		flex: 1 1 18rem;
	}

	.header-badges {
		display: flex;
		flex-wrap: wrap;
		gap: 0.45rem;
	}

	.tabular {
		font-variant-numeric: tabular-nums;
	}

	.feedback-line {
		margin: 0;
		font-size: var(--type-meta);
		font-weight: 700;
		color: var(--status-success);
	}

	.verify-well {
		background: var(--surface-container-lowest);
		border-radius: var(--radius-xl);
		box-shadow: var(--shadow-tonal);
		padding: clamp(1.15rem, 2.5vw, 1.75rem);
	}

	.loading-well {
		display: flex;
		align-items: center;
		gap: 0.85rem;
		color: var(--ink-secondary);
		font-weight: 500;
	}

	.transcript-head {
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		justify-content: space-between;
		gap: 0.5rem;
	}

	.shortcut-hint {
		font-size: 0.78rem;
		color: var(--ink-muted);
	}

	@media (pointer: coarse) {
		.shortcut-hint,
		.choice-key {
			display: none;
		}
	}

	.expected-transcript {
		margin: 0;
		font-family: var(--font-display);
		font-size: clamp(1.45rem, 3vw, 2.2rem);
		font-weight: 700;
		line-height: 1.55;
		color: var(--ink-primary);
		overflow-wrap: break-word;
	}

	.player-box {
		padding: 1rem 1.15rem;
		border-radius: var(--radius-xl);
		background: var(--surface-container);
	}

	.player-loading {
		display: flex;
		align-items: center;
		gap: 0.7rem;
		font-size: var(--type-ui);
		color: var(--ink-secondary);
		font-weight: 500;
	}

	.player-controls {
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		gap: 0.65rem 0.9rem;
	}

	.play-btn {
		min-width: 7.5rem;
	}

	.play-btn svg {
		fill: currentColor;
	}

	.scrubber-wrap {
		display: flex;
		align-items: center;
		gap: 0.65rem;
		flex: 1 1 12rem;
		min-width: 0;
	}

	.scrubber {
		flex: 1 1 auto;
		min-width: 0;
		accent-color: var(--accent-primary);
		cursor: pointer;
	}

	.time-readout {
		font-size: var(--type-meta);
		font-weight: 600;
		color: var(--ink-secondary);
		white-space: nowrap;
	}

	.choices-grid {
		display: grid;
		grid-template-columns: repeat(auto-fit, minmax(min(215px, 100%), 1fr));
		gap: 0.65rem;
	}

	.choice-btn {
		display: flex;
		flex-direction: column;
		align-items: flex-start;
		gap: 0.25rem;
		min-height: 66px;
		padding: 0.82rem 1rem;
		border-radius: var(--radius-md);
		border: 1px solid var(--outline-hairline);
		background: var(--surface-container-lowest);
		color: var(--ink-primary);
		text-align: left;
		cursor: pointer;
		touch-action: manipulation;
		transition:
			background-color var(--motion-effects-fast),
			border-color var(--motion-effects-fast),
			border-radius var(--motion-spatial-fast),
			transform var(--motion-effects-fast);
	}

	.choice-btn:active:not(:disabled) {
		transform: scale(0.98);
	}

	.choice-btn:disabled {
		opacity: 0.52;
		cursor: not-allowed;
	}

	.choice-btn.selected {
		border-radius: var(--radius-xl);
	}

	.choice-btn.tone-positive {
		border-color: transparent;
		background: var(--status-success-bg);
	}

	.choice-btn.tone-positive .choice-ne {
		color: var(--status-success);
	}

	.choice-btn.tone-caution.selected {
		border-color: var(--status-warning);
		background: var(--tertiary-container);
	}

	.choice-btn.tone-danger.selected {
		border-color: var(--accent-primary);
		background: var(--primary-container);
	}

	@media (hover: hover) and (pointer: fine) {
		.choice-btn.tone-caution:hover:not(:disabled) {
			background: var(--tertiary-container);
		}
		.choice-btn.tone-danger:hover:not(:disabled) {
			background: var(--primary-container);
		}
		.choice-btn.tone-neutral:hover:not(:disabled) {
			background: var(--surface-container-high);
		}
	}

	.choice-top {
		width: 100%;
		display: flex;
		align-items: center;
		justify-content: space-between;
		gap: 0.5rem;
	}

	.choice-ne {
		font-size: 1.02rem;
		font-weight: 700;
		color: var(--ink-primary);
		line-height: 1.38;
	}

	.choice-en {
		font-size: 0.8rem;
		color: var(--ink-secondary);
		line-height: 1.35;
	}

	.choice-key {
		font-family: var(--font-mono);
		font-size: 0.74rem;
		font-weight: 700;
		padding: 0.1rem 0.42rem;
		border-radius: var(--radius-xs);
		background: var(--surface-container);
		color: var(--ink-muted);
		flex-shrink: 0;
	}

	.followup-box {
		padding: 1.1rem;
		border-radius: var(--radius-xl);
		background: var(--surface-container);
	}

	.followup-head {
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		justify-content: space-between;
		gap: 0.5rem;
		font-size: var(--type-ui);
		color: var(--ink-primary);
	}

	.proposal-input {
		font-size: 1.12rem;
		line-height: 1.7;
	}

	.empty-state h3,
	.empty-state p {
		margin: 0;
	}

	.self-start {
		align-self: flex-start;
	}

	@media (prefers-contrast: more) {
		.verify-well,
		.player-box,
		.choice-btn {
			border: 1px solid var(--border-control);
		}
	}
</style>
