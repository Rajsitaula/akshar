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
		/** Filled Record button while there is no take. Off where it is a secondary action. */
		primary?: boolean;
		disabled?: boolean;
		/** When true, Stop immediately sends valid takes (label reflects Stop & send). */
		autoSubmit?: boolean;
		/** Hide the playback preview for valid takes while parent auto-submits. */
		hideValidTake?: boolean;
		/** Optional guard called before requesting the microphone; return false to block recording. */
		beforeStart?: () => boolean;
		onTake?: (take: EncodedRecording | null) => void;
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
		onTake
	}: Props = $props();

	const BARS = 32;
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
				},
				onLimit: () => void stop()
			});
			if (controller.signal.aborted) return recording.cancel();
			active = recording;
			phase = 'recording';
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

	const buttonLabel = $derived(
		phase === 'recording'
			? autoSubmit
				? t('Stop & send', 'रोकेर पठाउनुहोस्')
				: t('Stop', 'रोक्नुहोस्')
			: phase === 'starting'
				? t('Cancel', 'रद्द गर्नुहोस्')
				: phase === 'processing'
					? autoSubmit
						? t('Sending…', 'पठाउँदै…')
						: t('Preparing audio', 'अडियो तयार हुँदै')
					: phase === 'recorded' && !(hideValidTake && take && take.errors.length === 0)
						? t('Record again', 'फेरि रेकर्ड गर्नुहोस्')
						: t('Record', 'रेकर्ड गर्नुहोस्')
	);

	const statusText = $derived(
		phase === 'starting'
			? t('Waiting for microphone permission.', 'माइक्रोफोन अनुमति पर्खिँदै।')
			: phase === 'recording'
				? autoSubmit
					? t('Recording… Tap Stop & send when finished.', 'रेकर्ड हुँदैछ… सकिएपछि रोकेर पठाउनुहोस् थिच्नुहोस्।')
					: t('Recording. The microphone is on.', 'रेकर्ड हुँदैछ। माइक्रोफोन खुला छ।')
				: phase === 'processing' && autoSubmit
					? t('Sending recording…', 'रेकर्डिङ पठाइँदैछ…')
					: phase === 'recorded' && !(hideValidTake && take && take.errors.length === 0)
						? t(
								'Recording stopped and the microphone is off. Check below and try again.',
								'रेकर्डिङ रोकियो र माइक्रोफोन बन्द भयो। तल हेरेर फेरि प्रयास गर्नुहोस्।'
							)
						: ''
	);

	const failureText: Record<RecorderErrorCode, [string, string]> = {
		unsupported: [
			'This browser cannot record here. Try a current version of Chrome, Firefox or Safari over HTTPS.',
			'यो ब्राउजरले यहाँ रेकर्ड गर्न सक्दैन। HTTPS मा Chrome, Firefox वा Safari को नयाँ संस्करण प्रयोग गर्नुहोस्।'
		],
		denied: [
			'Microphone access was not allowed. Allow it in your browser settings, then reload this page.',
			'माइक्रोफोन अनुमति दिइएन। ब्राउजर सेटिङमा अनुमति दिएर यो पृष्ठ फेरि लोड गर्नुहोस्।'
		],
		no_device: ['No microphone was found.', 'कुनै माइक्रोफोन भेटिएन।'],
		busy: [
			'The microphone is busy. Close other apps or tabs that use it and try again.',
			'माइक्रोफोन व्यस्त छ। त्यसलाई प्रयोग गर्ने अरू एप वा ट्याब बन्द गरेर फेरि प्रयास गर्नुहोस्।'
		],
		failed: ['Recording did not work. Please try again.', 'रेकर्डिङ हुन सकेन। फेरि प्रयास गर्नुहोस्।']
	};

	function issueText(issue: QualityError | QualityWarning): string {
		switch (issue) {
			case 'too_short':
				return t(`Too short. Record at least ${seconds(min)} seconds.`, `धेरै छोटो भयो। कम्तीमा ${seconds(min)} सेकेन्ड रेकर्ड गर्नुहोस्।`);
			case 'too_long':
				return t(`Too long. Keep it under ${seconds(max)} seconds.`, `धेरै लामो भयो। ${seconds(max)} सेकेन्डभित्र राख्नुहोस्।`);
			case 'silent':
				return t('We could not hear enough speech. Check the microphone and record again.', 'पर्याप्त बोली सुनिएन। माइक्रोफोन जाँचेर फेरि रेकर्ड गर्नुहोस्।');
			case 'clipped':
				return t('The sound is distorted. Move away from the microphone and record again.', 'आवाज बिग्रिएको छ। माइक्रोफोनबाट अलि टाढा बसेर फेरि रेकर्ड गर्नुहोस्।');
			case 'corrupt':
				return t('The microphone signal looks faulty. Record again or try another microphone.', 'माइक्रोफोनको सङ्केत बिग्रिएको देखिन्छ। फेरि रेकर्ड गर्नुहोस् वा अर्को माइक्रोफोन प्रयोग गर्नुहोस्।');
			case 'too_large':
				return t('The file is larger than 3 MiB.', 'फाइल ३ MiB भन्दा ठूलो छ।');
			case 'quiet':
				return t('This is quiet. Moving closer to the microphone would help.', 'आवाज मधुरो छ। माइक्रोफोन नजिक बस्दा राम्रो हुन्छ।');
			case 'some_clipping':
				return t('A few peaks are distorted. Listen, and record again if it sounds harsh.', 'केही ठाउँमा आवाज बिग्रिएको छ। सुन्नुहोस्, चर्को लागे फेरि रेकर्ड गर्नुहोस्।');
		}
	}

	const volumeLabel = $derived.by(() => {
		if (!take) return '';
		if (take.errors.includes('silent')) return t('Silent', 'आवाज छैन');
		if (take.warnings.includes('quiet')) return t('Quiet', 'मधुरो');
		return t('Good', 'ठीक');
	});

	const clippingLabel = $derived.by(() => {
		if (!take) return '';
		if (take.errors.includes('clipped')) return t('Distorted', 'बिग्रिएको');
		if (take.warnings.includes('some_clipping')) return t('Some', 'केही');
		return t('None', 'छैन');
	});
</script>

<svelte:window onpagehide={cancel} />

<div class="recorder">
	<div class="controls">
		<button
			bind:this={button}
			type="button"
			data-no-haptic
			class={`btn record ${primary && phase !== 'recorded' ? 'btn-primary' : 'btn-outline'}`}
			disabled={disabled || phase === 'processing'}
			onclick={press}
			onkeydown={(event) => {
				// A held Enter must not start and stop over and over.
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
		<span class="clock">
			<span class="sr-only">{t('Length', 'लम्बाइ')}</span>
			{formatClock(take ? take.metrics.durationSeconds : elapsed, locale)} / {formatClock(max, locale)}
		</span>
	</div>

	<p class="status" role="status">{statusText}</p>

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
					{t('Reload page', 'पृष्ठ फेरि लोड गर्नुहोस्')}
				</button>
			{/if}
		</div>
	{/if}

	{#if take && takeUrl && !(hideValidTake && take.errors.length === 0)}
		<div class="take">
			<audio controls src={takeUrl} aria-label={t('Your recording', 'तपाईंको रेकर्डिङ')}></audio>
			<dl class="readout">
				<div>
					<dt>{t('Duration', 'अवधि')}</dt>
					<dd>{seconds(take.metrics.durationSeconds)} {t('s', 'से.')}</dd>
				</div>
				<div>
					<dt>{t('Volume', 'आवाजको स्तर')}</dt>
					<dd>
						{volumeLabel}
						({formatNumber(take.metrics.rmsDbfs, locale, { maximumFractionDigits: 0 })} dBFS)
					</dd>
				</div>
				<div>
					<dt>{t('Distortion', 'विकृति')}</dt>
					<dd>{clippingLabel}</dd>
				</div>
			</dl>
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
			<button type="button" class="btn btn-ghost btn-sm discard" {disabled} onclick={discard}>
				{t('Discard recording', 'रेकर्डिङ हटाउनुहोस्')}
			</button>
		</div>
	{/if}
</div>

<style>
	.recorder {
		display: flex;
		flex-direction: column;
		gap: 0.85rem;
	}

	.controls {
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		gap: 0.75rem 1.25rem;
	}

	.record {
		min-height: 56px;
		min-width: 12rem;
		font-size: 1.05rem;
		touch-action: manipulation;
	}

	.record svg {
		fill: none;
		stroke: currentColor;
		stroke-width: 1.75;
		stroke-linecap: round;
		stroke-linejoin: round;
	}

	.clock {
		font-variant-numeric: tabular-nums;
		font-size: 1.15rem;
		font-weight: 600;
		color: var(--ink-primary);
	}

	.status {
		margin: 0;
		min-height: 1lh;
		font-size: var(--type-ui);
	}

	.meter {
		display: flex;
		align-items: center;
		gap: 3px;
		height: 48px;
	}

	.meter span {
		flex: 1;
		height: 100%;
		border-radius: 2px;
		background: var(--ink-secondary);
	}

	.progress {
		height: 6px;
		border-radius: 999px;
		background: var(--surface-well);
		overflow: hidden;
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
		gap: 0.85rem;
	}

	audio {
		width: 100%;
	}

	.readout {
		display: flex;
		flex-wrap: wrap;
		gap: 0.5rem 2rem;
		margin: 0;
		font-variant-numeric: tabular-nums;
	}

	.readout dt {
		font-size: var(--type-meta);
		color: var(--ink-muted);
	}

	.readout dd {
		margin: 0;
		font-weight: 600;
		color: var(--ink-primary);
	}

	.issues {
		margin: 0;
		padding-left: 2.2rem;
	}

	.discard {
		align-self: flex-start;
	}
</style>
