<!--
  Record, listen and check one take, entirely in the browser. The recording code is imported and
  the microphone asked for only when Record is pressed. Sending is the parent's job.
-->
<script lang="ts">
	import { onDestroy, tick } from 'svelte';
	import { pickText, type Locale } from '$lib/i18n';
	import { formatClock, formatNumber } from '$lib/voice/format';
	import type { ActiveRecording, RecorderErrorCode } from '$lib/voice/recorder';
	import type { EncodedRecording, QualityError, QualityWarning } from '$lib/voice/wavEncoder';

	interface Props {
		locale: Locale;
		minSeconds?: number;
		maxSeconds?: number;
		/** Big round Record button while primary. */
		primary?: boolean;
		disabled?: boolean;
		/** When true, Stop immediately sends valid takes (label reflects Stop and send). */
		autoSubmit?: boolean;
		/** Hide the playback preview for valid takes while parent auto-submits. */
		hideValidTake?: boolean;
		/** Optional guard called before requesting the microphone; return false to block recording. */
		beforeStart?: () => boolean;
		onTake?: (take: EncodedRecording | null) => void;
		/** Whether the microphone is on, and how loud it is now (0 to 1). */
		onActivity?: (recording: boolean, level: number) => void;
	}

	let {
		locale,
		minSeconds = 0,
		maxSeconds = 0,
		primary = false,
		disabled = false,
		autoSubmit = false,
		hideValidTake = false,
		beforeStart,
		onTake,
		onActivity
	}: Props = $props();

	const BARS = 28;
	const max = $derived(Math.min(30, maxSeconds || 30));
	const min = $derived(Math.max(0.5, minSeconds || 0));

	let phase = $state<'idle' | 'starting' | 'recording' | 'processing' | 'recorded'>('idle');
	let failure = $state<RecorderErrorCode | null>(null);
	let elapsed = $state(0);
	let levels = $state<number[]>(Array(BARS).fill(0));
	let take = $state<EncodedRecording | null>(null);
	let takeUrl = $state<string | null>(null);
	let button = $state<HTMLButtonElement>();

	let abort: AbortController | null = null;
	let active: ActiveRecording | null = null;

	const t = (en: string, ne: string) => pickText(locale, en, ne);
	const seconds = (value: number) => formatNumber(value, locale, { maximumFractionDigits: 1 });

	function clearTake() {
		if (takeUrl) URL.revokeObjectURL(takeUrl);
		takeUrl = null;
		if (take) {
			take = null;
			onTake?.(null);
		}
	}

	function release() {
		if (active) onActivity?.(false, 0);
		abort?.abort();
		abort = null;
		active = null;
	}

	/** Leaving the page or pressing cancel: the microphone goes off and the audio is dropped. */
	function cancel() {
		if (phase === 'idle' || phase === 'recorded') return;
		release();
		phase = 'idle';
		elapsed = 0;
	}

	async function start() {
		if (beforeStart && !beforeStart()) return;
		clearTake();
		failure = null;
		elapsed = 0;
		levels = Array(BARS).fill(0);
		phase = 'starting';
		const controller = new AbortController();
		abort = controller;
		try {
			const { startRecording } = await import('$lib/voice/recorder');
			const recording = await startRecording({
				minSeconds,
				maxSeconds,
				signal: controller.signal,
				onElapsed: (value) => (elapsed = value),
				onLevel: (level) => {
					// Decibels, so that ordinary speech moves the meter visibly.
					const scaled = (20 * Math.log10(level || 1e-6) + 60) / 60;
					levels = [...levels.slice(1), Math.max(0, Math.min(1, scaled))];
					if (phase === 'recording') onActivity?.(true, levels[BARS - 1]);
				},
				onLimit: () => void stop()
			});
			if (controller.signal.aborted) return recording.cancel();
			active = recording;
			phase = 'recording';
			onActivity?.(true, 0);
		} catch (error) {
			if (controller.signal.aborted) return;
			release();
			phase = 'idle';
			failure = (error as { code?: RecorderErrorCode }).code ?? 'failed';
		}
	}

	async function stop() {
		const recording = active;
		if (!recording || phase !== 'recording') return;
		const controller = abort;
		phase = 'processing';
		try {
			const result = await recording.stop();
			if (controller?.signal.aborted) return;
			take = result;
			takeUrl = URL.createObjectURL(result.wav);
			phase = 'recorded';
			onTake?.(result);
		} catch {
			if (controller?.signal.aborted) return;
			phase = 'idle';
			failure = 'failed';
		} finally {
			if (abort === controller) release();
		}
	}

	function press() {
		if (phase === 'recording') void stop();
		else if (phase === 'starting') cancel();
		else if (phase !== 'processing') void start();
	}

	async function discard() {
		clearTake();
		phase = 'idle';
		elapsed = 0;
		await tick();
		button?.focus();
	}

	onDestroy(() => {
		release();
		if (takeUrl) URL.revokeObjectURL(takeUrl);
	});

	const showingTake = $derived(
		Boolean(take && takeUrl && !(hideValidTake && take.errors.length === 0))
	);

	const buttonLabel = $derived(
		phase === 'recording'
			? autoSubmit
				? t('Stop and send', 'रोकेर पठाउनुहोस्')
				: t('Stop', 'रोक्नुहोस्')
			: phase === 'starting'
				? t('Cancel', 'रद्द गर्नुहोस्')
				: phase === 'processing'
					? autoSubmit
						? t('Sending...', 'पठाउँदै...')
						: t('Preparing...', 'तयार हुँदै...')
					: phase === 'recorded' && showingTake
						? t('Record again', 'फेरि रेकर्ड गर्नुहोस्')
						: t('Record', 'रेकर्ड गर्नुहोस्')
	);

	const statusText = $derived(
		phase === 'starting'
			? t('Allow the microphone.', 'माइक्रोफोन अनुमति दिनुहोस्।')
			: phase === 'recording'
				? autoSubmit
					? t('Listening. Tap again when done.', 'सुन्दैछ। सकिएपछि फेरि थिच्नुहोस्।')
					: t('Listening. Tap Stop when done.', 'सुन्दैछ। सकिएपछि रोक्नुहोस् थिच्नुहोस्।')
				: phase === 'processing' && autoSubmit
					? t('Sending your recording...', 'तपाईंको रेकर्डिङ पठाइँदैछ...')
					: ''
	);

	const failureText: Record<RecorderErrorCode, [string, string]> = {
		unsupported: [
			'This browser cannot record here. Try Chrome, Firefox or Safari.',
			'यो ब्राउजरमा यहाँ रेकर्ड गर्न मिल्दैन। Chrome, Firefox वा Safari प्रयोग गर्नुहोस्।'
		],
		denied: [
			'Microphone access is turned off. Allow it in your browser settings, then reload.',
			'माइक्रोफोन अनुमति बन्द छ। ब्राउजर सेटिङमा अनुमति दिएर यो पृष्ठ फेरि खोल्नुहोस्।'
		],
		no_device: ['No microphone was found.', 'कुनै माइक्रोफोन भेटिएन।'],
		busy: [
			'The microphone is busy. Close other apps using it and try again.',
			'माइक्रोफोन अरू एपमा प्रयोग भइरहेको छ। ती बन्द गरेर फेरि प्रयास गर्नुहोस्।'
		],
		failed: ['Recording did not work. Please try again.', 'रेकर्ड हुन सकेन। फेरि प्रयास गर्नुहोस्।']
	};

	function issueText(issue: QualityError | QualityWarning): string {
		switch (issue) {
			case 'too_short':
				return t(
					`Too short. Speak for at least ${seconds(min)} seconds.`,
					`धेरै छोटो भयो। कम्तीमा ${seconds(min)} सेकेन्ड बोल्नुहोस्।`
				);
			case 'too_long':
				return t(
					`Too long. Keep it under ${seconds(max)} seconds.`,
					`धेरै लामो भयो। ${seconds(max)} सेकेन्डभित्र बोल्नुहोस्।`
				);
			case 'silent':
				return t(
					'We could not hear your voice. Speak a little louder and try again.',
					'आवाज सुनिएन। अलि स्पष्ट बोलेर फेरि रेकर्ड गर्नुहोस्।'
				);
			case 'clipped':
				return t(
					'The sound was too loud and unclear. Hold the phone a little further away.',
					'आवाज धेरै चर्को भएर बुझिएन। फोन अलि टाढा राखेर फेरि बोल्नुहोस्।'
				);
			case 'corrupt':
				return t(
					'The microphone sound broke up. Please record again.',
					'माइक्रोफोनको आवाज बिग्रियो। कृपया फेरि रेकर्ड गर्नुहोस्।'
				);
			case 'too_large':
				return t('The recording is too large. Please keep it shorter.', 'रेकर्डिङ धेरै ठूलो भयो। अलि छोटो बोल्नुहोस्।');
			case 'quiet':
				return t(
					'This sounds quiet. Speaking closer to the phone will help.',
					'आवाज अलि मधुरो छ। फोन नजिक बोले अझ स्पष्ट हुन्छ।'
				);
			case 'some_clipping':
				return t(
					'Parts sound a bit loud. Listen, and record again if it sounds unclear.',
					'कहीँकहीँ आवाज चर्को छ। सुन्नुहोस्, अस्पष्ट लागे फेरि रेकर्ड गर्नुहोस्।'
				);
		}
	}
</script>

<svelte:window onpagehide={cancel} />

<div class={['recorder', primary && 'is-primary']}>
	{#if primary}
		<div class="round-control">
			<button
				bind:this={button}
				type="button"
				data-no-haptic
				class={[
					'record record-round',
					phase === 'recording' && 'is-recording',
					phase === 'recorded' && showingTake && 'is-secondary'
				]}
				disabled={disabled || phase === 'processing'}
				aria-label={buttonLabel}
				onclick={press}
				onkeydown={(event) => {
					// A held Enter must not start and stop over and over.
					if (event.repeat && event.key === 'Enter') event.preventDefault();
				}}
			>
				<svg viewBox="0 0 24 24" width="32" height="32" aria-hidden="true">
					{#if phase === 'recording'}
						<rect x="6.5" y="6.5" width="11" height="11" rx="2.5" class="stop-fill" />
					{:else}
						<rect x="9" y="3" width="6" height="11" rx="3" />
						<path d="M5 11a7 7 0 0 0 14 0M12 18v3M8 21h8" />
					{/if}
				</svg>
			</button>
			<span class="record-label" aria-hidden="true">{buttonLabel}</span>
			{#if phase === 'recording' || phase === 'processing'}
				<span class="clock">
					<span class="sr-only">{t('Length', 'लम्बाइ')}</span>
					{formatClock(elapsed, locale)} / {formatClock(max, locale)}
				</span>
			{/if}
		</div>
	{:else}
		<div class="controls">
			<button
				bind:this={button}
				type="button"
				data-no-haptic
				class="btn btn-outline record"
				disabled={disabled || phase === 'processing'}
				onclick={press}
				onkeydown={(event) => {
					if (event.repeat && event.key === 'Enter') event.preventDefault();
				}}
			>
				<svg viewBox="0 0 24 24" width="20" height="20" aria-hidden="true">
					{#if phase === 'recording'}
						<rect x="6" y="6" width="12" height="12" rx="2" />
					{:else}
						<rect x="9" y="3" width="6" height="11" rx="3" />
						<path d="M5 11a7 7 0 0 0 14 0M12 18v3M8 21h8" />
					{/if}
				</svg>
				{buttonLabel}
			</button>
			{#if phase === 'recording' || phase === 'processing' || showingTake}
				<span class="clock">
					<span class="sr-only">{t('Length', 'लम्बाइ')}</span>
					{formatClock(take ? take.metrics.durationSeconds : elapsed, locale)} / {formatClock(max, locale)}
				</span>
			{/if}
		</div>
	{/if}

	<p class={['status', !statusText && 'empty']} role="status">{statusText}</p>

	{#if phase === 'recording' || phase === 'processing'}
		<div class="meter" aria-hidden="true">
			{#each levels as level, i (i)}
				<span style:transform={`scaleY(${Math.max(0.06, level)})`}></span>
			{/each}
		</div>
		<div class="progress" aria-hidden="true">
			<span style:transform={`scaleX(${Math.min(1, elapsed / max)})`}></span>
		</div>
	{/if}

	{#if failure}
		<div class="callout callout-amber problem" role="alert">
			<p>{t(...failureText[failure])}</p>
			{#if failure === 'denied'}
				<button type="button" class="btn btn-outline btn-sm" onclick={() => location.reload()}>
					{t('Reload page', 'पृष्ठ फेरि खोल्नुहोस्')}
				</button>
			{/if}
		</div>
	{/if}

	{#if showingTake && take && takeUrl}
		<div class="take">
			<audio controls src={takeUrl} aria-label={t('Your recording', 'तपाईंको रेकर्डिङ')}></audio>
			{#if take.errors.length > 0}
				<ul class="callout callout-crimson issues" role="alert">
					{#each take.errors as issue (issue)}
						<li>{issueText(issue)}</li>
					{/each}
				</ul>
			{/if}
			{#if take.warnings.length > 0}
				<ul class="callout callout-amber issues">
					{#each take.warnings as issue (issue)}
						<li>{issueText(issue)}</li>
					{/each}
				</ul>
			{/if}
			<button type="button" class="btn btn-ghost discard" {disabled} onclick={discard}>
				{t('Discard', 'हटाउनुहोस्')}
			</button>
		</div>
	{/if}
</div>

<style>
	.recorder {
		display: flex;
		flex-direction: column;
		gap: 0.75rem;
	}

	.round-control {
		display: flex;
		flex-direction: column;
		align-items: center;
		gap: 0.55rem;
	}

	.record-round {
		display: inline-grid;
		place-items: center;
		width: 84px;
		height: 84px;
		padding: 0;
		border: 0;
		border-radius: 50%;
		background: var(--accent-primary);
		color: var(--ink-on-accent);
		cursor: pointer;
		user-select: none;
		touch-action: manipulation;
		box-shadow: var(--shadow-tonal);
		transition:
			background-color var(--motion-effects-fast),
			border-radius var(--motion-spatial-fast),
			transform var(--motion-effects-fast);
	}

	@media (hover: hover) and (pointer: fine) {
		.record-round:hover:not(:disabled) {
			background: var(--accent-primary-hover);
		}
	}

	.record-round:active:not(:disabled) {
		transform: scale(0.95);
	}

	.record-round:disabled {
		opacity: 0.55;
		cursor: not-allowed;
	}

	.record-round.is-recording {
		border-radius: var(--radius-2xl);
		background: var(--accent-primary-hover);
	}

	.record-round.is-secondary {
		background: var(--secondary-container);
		color: var(--on-secondary-container);
	}

	@media (hover: hover) and (pointer: fine) {
		.record-round.is-secondary:hover:not(:disabled) {
			background: var(--surface-container-highest);
		}
	}

	.record-round svg,
	.record svg {
		fill: none;
		stroke: currentColor;
		stroke-width: 1.9;
		stroke-linecap: round;
		stroke-linejoin: round;
	}

	.record-round svg .stop-fill {
		fill: currentColor;
		stroke: none;
	}

	.record-label {
		font-size: 0.96rem;
		font-weight: 600;
		color: var(--ink-primary);
		text-align: center;
	}

	.controls {
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		gap: 0.75rem 1rem;
	}

	.clock {
		font-variant-numeric: tabular-nums;
		font-size: 0.98rem;
		font-weight: 600;
		color: var(--ink-secondary);
	}

	.status {
		margin: 0;
		font-size: var(--type-ui);
		color: var(--ink-secondary);
		text-align: center;
	}

	.recorder:not(.is-primary) .status {
		text-align: left;
	}

	.status.empty {
		display: none;
	}

	.meter {
		display: flex;
		align-items: center;
		gap: 3px;
		height: 36px;
		max-width: 18rem;
		width: 100%;
		margin: 0 auto;
	}

	.meter span {
		flex: 1;
		height: 100%;
		border-radius: 2px;
		background: var(--ink-secondary);
	}

	.progress {
		height: 5px;
		border-radius: 999px;
		background: var(--surface-well);
		overflow: hidden;
		max-width: 18rem;
		width: 100%;
		margin: 0 auto;
	}

	.progress span {
		display: block;
		height: 100%;
		background: var(--accent-primary);
		transform-origin: left center;
	}

	/* Calm view: the progress bar and the status line carry the same information. */
	@media (prefers-reduced-motion: reduce) {
		.meter {
			display: none;
		}
	}

	.problem p {
		margin: 0 0 0.5rem;
	}

	.problem p:last-child {
		margin-bottom: 0;
	}

	.take {
		display: flex;
		flex-direction: column;
		gap: 0.75rem;
	}

	audio {
		width: 100%;
	}

	.issues {
		margin: 0;
		padding-left: 1.6rem;
	}

	.discard {
		align-self: flex-start;
		min-height: 44px;
	}
</style>