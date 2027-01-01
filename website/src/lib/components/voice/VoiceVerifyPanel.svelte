<!--
  "Listen to others": one recording, Play, then Yes or No, with more choices shown only after No.
  Strictly blind: never displays ASR output, confidence score, speaker identity, or prior votes.
-->
<script lang="ts">
	import { onDestroy, tick, untrack } from 'svelte';
	import NepaliInput from '$lib/components/NepaliInput.svelte';
	import {
		ConnectedButtonGroup,
		ExpressiveLoadingIndicator,
		type ConnectedButtonItem
	} from '$lib/components/m3e';
	import {
		buildVoiceVoteFields,
		NO_VERIFY_CHOICES
	} from '$lib/components/voice/voicePlain';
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

	// Timing for anti-abuse (listenMs & reviewDurationMs)
	let openedAt = 0;
	let listenAccumMs = 0;
	let playStartedAt: number | null = null;

	// Progressive disclosure: more choices appear only after tapping No.
	let showNoChoices = $state(false);
	let pendingVerdict = $state<VoiceVerifyVerdict | null>(null);
	let proposedTranscript = $state('');
	let proposalInput = $state<ReturnType<typeof NepaliInput> | null>(null);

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
		showNoChoices = false;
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
				'Could not load this recording. Try again or skip.',
				'यो रेकर्डिङ लोड हुन सकेन। फेरि प्रयास गर्नुहोस् वा छोड्नुहोस्।'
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
					? error.errors[0] ?? t('Could not load recordings right now.', 'अहिले रेकर्डिङ लोड हुन सकेन।')
					: t('Could not load recordings right now.', 'अहिले रेकर्डिङ लोड हुन सकेन।');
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
			if (audioEl.ended || (duration > 0 && audioEl.currentTime >= duration - 0.05)) {
				audioEl.currentTime = 0;
				currentTime = 0;
			}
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

	function openNoPanel() {
		if (!currentItem || submitting) return;
		submitError = '';
		showNoChoices = true;
		pendingVerdict = null;
	}

	function closeNoPanel() {
		showNoChoices = false;
		pendingVerdict = null;
		proposedTranscript = '';
		submitError = '';
	}

	function handleChoiceClick(verdict: VoiceVerifyVerdict) {
		if (!currentItem || submitting) return;
		submitError = '';
		if (verdict === 'partial_match' || verdict === 'mismatch') {
			showNoChoices = true;
			pendingVerdict = verdict;
			void tick().then(() => proposalInput?.focus());
			return;
		}
		if (verdict === 'inappropriate' || verdict === 'personal_info') {
			showNoChoices = true;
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
		const fields = buildVoiceVoteFields(verdict, proposedTranscript);

		const itemId = currentItemId;
		if (!itemId) {
			submitting = false;
			return;
		}
		try {
			const res = await submitVoiceVote(itemId, {
				transcriptRevision: currentItem.transcriptRevision,
				...fields,
				listenMs,
				reviewDurationMs
			});

			if (verdict !== 'skip') {
				sessionVerifiedCount += 1;
				lastFeedback = t(
					`Saved (${formatNumber(sessionVerifiedCount, locale)})`,
					`सुरक्षित भयो (${formatNumber(sessionVerifiedCount, locale)})`
				);
			} else {
				lastFeedback = t('Skipped.', 'छोडियो।');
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
					'Someone updated this sentence. Loading the next recording...',
					'कसैले यो वाक्य सच्याउनुभयो। अर्को रेकर्डिङ लोड हुँदैछ...'
				);
				void loadQueue();
				return;
			}
			submitError =
				error instanceof ApiError
					? locale === 'ne' && error.errorsNe[0]
						? error.errorsNe[0]
						: error.errors[0] ?? t('Could not save. Please try again.', 'सुरक्षित हुन सकेन। फेरि प्रयास गर्नुहोस्।')
					: t('Could not save. Please try again.', 'सुरक्षित हुन सकेन। फेरि प्रयास गर्नुहोस्।');
		} finally {
			submitting = false;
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
		if (event.key === 'Escape') {
			if (pendingVerdict) {
				event.preventDefault();
				pendingVerdict = null;
			} else if (showNoChoices) {
				event.preventDefault();
				closeNoPanel();
			}
			return;
		}
		if (pendingVerdict) return;

		const lower = event.key.toLowerCase();
		if (lower === 'y' || event.key === '1') {
			event.preventDefault();
			handleChoiceClick('exact_match');
			return;
		}
		if (lower === 'n') {
			event.preventDefault();
			openNoPanel();
			return;
		}
		if (event.key === '7') {
			event.preventDefault();
			handleChoiceClick('skip');
			return;
		}
		const match = NO_VERIFY_CHOICES.find((c) => c.key === event.key);
		if (match) {
			event.preventDefault();
			handleChoiceClick(match.verdict);
		}
	}
</script>

<svelte:window onkeydown={handleWindowKeydown} />

<div class="verify-panel">
	{#if !features?.accounts}
		<p class="plain-msg">
			{t(
				'Listening to others is offline right now.',
				'अरूको आवाज सुन्ने सेवा अहिले बन्द छ।'
			)}
		</p>
	{:else if !user}
		<div class="signed-out stack-md">
			<p class="plain-msg">
				{t(
					'Sign in to listen to others and say if their recording matches the sentence.',
					'अरूको रेकर्डिङ सुनेर वाक्यसँग मिल्छ कि जाँच्न साइन इन गर्नुहोस्।'
				)}
			</p>
			<div class="row-wrap">
				<a
					class="btn btn-primary"
					href={`/signin?returnTo=${encodeURIComponent('/voice?mode=listen')}`}
				>
					{t('Sign in', 'साइन इन गर्नुहोस्')}
				</a>
				{#if onSwitchToRecord}
					<button type="button" class="btn btn-ghost" onclick={onSwitchToRecord}>
						{t('Read sentences instead', 'वाक्य पढ्नुहोस्')}
					</button>
				{/if}
			</div>
		</div>
	{:else}
		{#if lastFeedback}
			<p class="feedback-line" role="status">{lastFeedback}</p>
		{/if}

		{#if queueState === 'loading'}
			<div class="loading-row" role="status" aria-live="polite">
				<ExpressiveLoadingIndicator
					size="md"
					contained={true}
					label={t('Loading recording', 'रेकर्डिङ लोड हुँदैछ')}
				/>
				<span>{t('Loading recording...', 'रेकर्डिङ लोड हुँदैछ...')}</span>
			</div>
		{:else if queueState === 'failed'}
			<div class="callout callout-crimson stack-sm" role="alert">
				<p>{queueError}</p>
				<button type="button" class="btn btn-outline self-start" onclick={() => void loadQueue()}>
					{t('Try again', 'फेरि प्रयास गर्नुहोस्')}
				</button>
			</div>
		{:else if !currentItem}
			<div class="empty-state stack-md">
				<p class="plain-msg">
					{t(
						'No recordings are waiting right now.',
						'अहिले सुन्न बाँकी कुनै रेकर्डिङ छैन।'
					)}
				</p>
				<div class="row-wrap">
					{#if onSwitchToRecord}
						<button type="button" class="btn btn-primary" onclick={onSwitchToRecord}>
							{t('Record your voice', 'आवाज रेकर्ड गर्नुहोस्')}
						</button>
					{/if}
					<button type="button" class="btn btn-outline" onclick={() => void loadQueue()}>
						{t('Check again', 'फेरि हेर्नुहोस्')}
					</button>
				</div>
			</div>
		{:else}
			<div class="listen-stage">
				<!-- Expected sentence (strictly blind) -->
				<p class="expected-transcript" lang="ne">{currentTranscript}</p>

				<!-- Audio playback -->
				<div class="player" aria-label={t('Recording playback', 'रेकर्डिङ प्लेयर')}>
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
						<div class="loading-row" role="status" aria-live="polite">
							<ExpressiveLoadingIndicator
								size="sm"
								contained={true}
								label={t('Loading audio', 'आवाज लोड हुँदैछ')}
							/>
							<span>{t('Loading audio...', 'आवाज लोड हुँदैछ...')}</span>
						</div>
					{:else if audioError}
						<div class="callout callout-amber stack-sm" role="alert">
							<p>{audioError}</p>
							<button
								type="button"
								class="btn btn-outline self-start"
								onclick={() => void loadAudioFor(currentItem)}
							>
								{t('Try again', 'फेरि प्रयास गर्नुहोस्')}
							</button>
						</div>
					{:else}
						<button
							type="button"
							class="btn btn-primary play-btn"
							disabled={!audioUrl}
							onclick={togglePlay}
							aria-label={playing ? t('Pause recording', 'रोक्नुहोस्') : t('Play recording', 'सुन्नुहोस्')}
						>
							{#if playing}
								<svg viewBox="0 0 24 24" width="22" height="22" aria-hidden="true">
									<rect x="6" y="5" width="4" height="14" rx="1" />
									<rect x="14" y="5" width="4" height="14" rx="1" />
								</svg>
								{t('Pause', 'रोक्नुहोस्')}
							{:else}
								<svg viewBox="0 0 24 24" width="22" height="22" aria-hidden="true">
									<polygon points="6,4 20,12 6,20" />
								</svg>
								{t('Play', 'सुन्नुहोस्')}
							{/if}
						</button>

						<div class="scrubber-wrap">
							<label for="{uid}-scrub" class="sr-only">
								{t('Recording position', 'अडियो स्थिति')}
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
					{/if}
				</div>

				{#if submitError}
					<div class="callout callout-crimson" role="alert">
						<p>{submitError}</p>
					</div>
				{/if}

				<!-- Simple Yes or No first -->
				{#if !showNoChoices}
					<p class="question">
						{t('Does the recording match this sentence?', 'के आवाज यो वाक्यसँग मिल्छ?')}
					</p>
					<div class="yes-no-row" role="group" aria-label={t('Your answer', 'तपाईंको उत्तर')}>
						<button
							type="button"
							class="btn answer-btn answer-yes"
							disabled={submitting}
							onclick={() => handleChoiceClick('exact_match')}
						>
							{t('Yes', 'हो')}
						</button>
						<button
							type="button"
							class="btn answer-btn answer-no"
							disabled={submitting}
							onclick={openNoPanel}
						>
							{t('No', 'होइन')}
						</button>
					</div>
					<button
						type="button"
						class="btn btn-ghost skip-btn"
						disabled={submitting}
						onclick={() => handleChoiceClick('skip')}
					>
						{t('Skip', 'अर्को सुन्नुहोस्')}
					</button>
				{:else}
					<!-- More choices only after No -->
					<div class="no-panel stack-sm">
						<div class="no-head">
							<p class="question">{t('What was wrong?', 'के मिलेन?')}</p>
							<button
								type="button"
								class="btn btn-ghost"
								disabled={submitting}
								onclick={closeNoPanel}
							>
								{t('Back', 'पछाडि')}
							</button>
						</div>

						<div class="reason-list" role="group" aria-label={t('What was wrong?', 'के मिलेन?')}>
							{#each NO_VERIFY_CHOICES as choice (choice.verdict)}
								<button
									type="button"
									class={[
										'reason-btn',
										`tone-${choice.tone}`,
										pendingVerdict === choice.verdict && 'selected'
									]}
									disabled={submitting}
									onclick={() => handleChoiceClick(choice.verdict)}
								>
									{t(choice.en, choice.ne)}
								</button>
							{/each}
						</div>

						{#if needsCorrectionBox && pendingVerdict}
							<div class="followup stack-sm">
								<div class="followup-head">
									<button
										type="button"
										class="btn btn-ghost"
										onclick={() => {
											proposedTranscript = currentTranscript;
											proposalInput?.focus();
										}}
									>
										{t('Copy sentence to fix', 'सच्याउन वाक्य सार्नुहोस्')}
									</button>
								</div>

								<NepaliInput
									bind:this={proposalInput}
									id={`${uid}-proposal`}
									label={t('What did they actually say? (optional)', 'उहाँले वास्तवमा के भन्नुभयो? (ऐच्छिक)')}
									bind:value={proposedTranscript}
									rows={2}
									maxlength={1000}
									disabled={submitting}
									placeholder={t(
										'Leave blank or write what was spoken...',
										'खाली छोड्नुहोस् वा बोलिएको कुरा लेख्नुहोस्...'
									)}
								/>

								<div class="row-wrap">
									<button
										type="button"
										class="btn btn-primary"
										disabled={submitting}
										onclick={() => pendingVerdict && void sendVote(pendingVerdict)}
									>
										{#if submitting}
											<ExpressiveLoadingIndicator size="sm" label={t('Sending', 'पठाउँदै')} />
											<span>{t('Sending...', 'पठाउँदै...')}</span>
										{:else}
											{t('Send', 'पठाउनुहोस्')}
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

						{#if needsFlagConfirm && pendingVerdict}
							<div class="callout callout-crimson stack-sm" role="alert">
								<p>
									{pendingVerdict === 'inappropriate'
										? t(
												'Report this recording as rude or harmful? It will be hidden for review.',
												'यो रेकर्डिङ आपत्तिजनक भनी जानकारी गराउने? यो जाँचका लागि लुकाइनेछ।'
											)
										: t(
												'Report this recording as having private info (name, phone, address)? It will be hidden for review.',
												'यो रेकर्डिङमा व्यक्तिगत जानकारी (नाम, फोन, ठेगाना) छ भनी जानकारी गराउने? यो जाँचका लागि लुकाइनेछ।'
											)}
								</p>
								<div class="row-wrap">
									<button
										type="button"
										class="btn btn-primary"
										disabled={submitting}
										onclick={() => pendingVerdict && void sendVote(pendingVerdict)}
									>
										{submitting ? t('Sending...', 'पठाउँदै...') : t('Confirm', 'पुष्टि गर्नुहोस्')}
									</button>
									<button
										type="button"
										class="btn btn-outline"
										disabled={submitting}
										onclick={() => (pendingVerdict = null)}
									>
										{t('Cancel', 'रद्द गर्नुहोस्')}
									</button>
								</div>
							</div>
						{/if}
					</div>
				{/if}
			</div>

			<!-- Secondary playback controls & navigation under More -->
			<details class="more-menu">
				<summary class="more-summary">
					<span>{t('More', 'थप विकल्प')}</span>
					<svg class="chevron" viewBox="0 0 24 24" width="18" height="18" aria-hidden="true">
						<path d="M6.5 9.5 12 15l5.5-5.5" />
					</svg>
				</summary>
				<div class="more-body stack-md">
					<div class="more-row">
						<button type="button" class="btn btn-outline" disabled={!audioUrl} onclick={replay}>
							{t('Replay from start', 'सुरुदेखि सुन्नुहोस्')}
						</button>
						{#if onSwitchToRecord}
							<button type="button" class="btn btn-outline" onclick={onSwitchToRecord}>
								{t('Read sentences', 'वाक्य पढ्नुहोस्')}
							</button>
						{/if}
					</div>

					<div class="stack-sm">
						<span class="group-label">{t('Speed', 'गति')}</span>
						<ConnectedButtonGroup
							items={speedItems}
							value={String(playbackRate)}
							onchange={(next) => setSpeed(Number(next))}
							ariaLabel={t('Playback speed', 'बजाउने गति')}
							size="sm"
							variant="tonal"
						/>
					</div>

					<p class="shortcut-hint">
						{t(
							'Keyboard: Space play, R replay, 1 Yes, 2 to 6 No, 7 skip',
							'किबोर्ड: Space बजाउनुहोस्, R फेरि सुन्नुहोस्, 1 हो, 2-6 होइन, 7 छोड्नुहोस्'
						)}
					</p>
				</div>
			</details>
		{/if}
	{/if}
</div>

<style>
	.verify-panel {
		width: 100%;
		min-width: 0;
		display: flex;
		flex-direction: column;
		gap: 1.1rem;
	}

	.plain-msg {
		margin: 0;
		font-size: 1.02rem;
		line-height: 1.6;
		color: var(--ink-secondary);
	}

	.signed-out,
	.empty-state {
		align-items: flex-start;
	}

	.feedback-line {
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

	.listen-stage {
		display: flex;
		flex-direction: column;
		align-items: center;
		gap: 1.1rem;
	}

	.expected-transcript {
		margin: 0;
		text-align: center;
		font-family: var(--font-display);
		font-size: clamp(1.45rem, 4.8vw, 2.05rem);
		font-weight: 700;
		line-height: 1.55;
		color: var(--ink-primary);
		overflow-wrap: break-word;
	}

	.player {
		width: 100%;
		display: flex;
		flex-direction: column;
		align-items: center;
		gap: 0.75rem;
	}

	.play-btn {
		min-height: 52px;
		min-width: 10rem;
		font-size: 1.02rem;
	}

	.play-btn svg {
		fill: currentColor;
	}

	.scrubber-wrap {
		width: 100%;
		max-width: 24rem;
		display: flex;
		align-items: center;
		gap: 0.65rem;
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

	.tabular {
		font-variant-numeric: tabular-nums;
	}

	.question {
		margin: 0;
		font-size: 1rem;
		font-weight: 600;
		color: var(--ink-primary);
		text-align: center;
	}

	.yes-no-row {
		width: 100%;
		max-width: 22rem;
		display: grid;
		grid-template-columns: 1fr 1fr;
		gap: 0.75rem;
	}

	.answer-btn {
		min-height: 52px;
		font-size: 1.05rem;
		font-weight: 700;
	}

	.answer-yes {
		background: var(--status-success-bg);
		color: var(--status-success);
		border-color: transparent;
	}

	.answer-no {
		background: var(--surface-container-high);
		color: var(--ink-primary);
		border-color: transparent;
	}

	@media (hover: hover) and (pointer: fine) {
		.answer-yes:hover:not(:disabled) {
			filter: brightness(0.96);
		}
		.answer-no:hover:not(:disabled) {
			background: var(--surface-container-highest);
		}
	}

	.skip-btn {
		color: var(--ink-muted);
	}

	.no-panel {
		width: 100%;
		border-top: 1px solid var(--outline-hairline);
		padding-top: 0.9rem;
	}

	.no-head {
		display: flex;
		align-items: center;
		justify-content: space-between;
		gap: 0.75rem;
	}

	.no-head .question {
		text-align: left;
	}

	.reason-list {
		display: flex;
		flex-direction: column;
		gap: 0.5rem;
	}

	.reason-btn {
		width: 100%;
		min-height: 48px;
		padding: 0.65rem 1rem;
		border-radius: var(--radius-md);
		border: 1px solid var(--outline-hairline);
		background: var(--surface-container-low);
		color: var(--ink-primary);
		font-size: 0.96rem;
		font-weight: 600;
		text-align: left;
		cursor: pointer;
		touch-action: manipulation;
		transition:
			background-color var(--motion-effects-fast),
			border-color var(--motion-effects-fast);
	}

	.reason-btn:disabled {
		opacity: 0.55;
		cursor: not-allowed;
	}

	.reason-btn.tone-caution.selected {
		border-color: var(--status-warning);
		background: var(--tertiary-container);
	}

	.reason-btn.tone-danger.selected {
		border-color: var(--accent-primary);
		background: var(--primary-container);
	}

	@media (hover: hover) and (pointer: fine) {
		.reason-btn:hover:not(:disabled) {
			background: var(--surface-container);
		}
	}

	.followup {
		padding-top: 0.4rem;
		border-top: 1px solid var(--outline-hairline);
	}

	.followup-head {
		display: flex;
		justify-content: flex-end;
	}

	.more-menu {
		border-top: 1px solid var(--outline-hairline);
		padding-top: 0.2rem;
	}

	.more-summary {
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

	.more-summary::-webkit-details-marker {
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

	.more-body {
		padding-top: 0.75rem;
	}

	.more-row {
		display: flex;
		flex-wrap: wrap;
		gap: 0.6rem;
	}

	.group-label {
		font-size: var(--type-meta);
		font-weight: 600;
		color: var(--ink-secondary);
	}

	.shortcut-hint {
		margin: 0;
		font-size: var(--type-meta);
		color: var(--ink-muted);
	}

	@media (pointer: coarse) {
		.shortcut-hint {
			display: none;
		}
	}

	.self-start {
		align-self: flex-start;
	}

	@media (prefers-contrast: more) {
		.reason-btn,
		.answer-btn {
			border: 1px solid var(--border-control);
		}
	}
</style>
