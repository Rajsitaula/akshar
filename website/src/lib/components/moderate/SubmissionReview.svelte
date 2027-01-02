<!--
  One-at-a-time checking card for /moderate (also used inside the List and filters view).
  - Plain question + large text, no nested card boxes.
  - Urgent personal-data reports and appeals always show clearly BEFORE the buttons.
  - Voice recordings never autoload; playback is logged; Good stays disabled until playback starts.
  - Three key-like buttons (Good, Not good, Skip); Not good opens one-tap reasons + Just not good + Back.
-->
<script lang="ts">
	import { onDestroy, onMount, tick, untrack } from 'svelte';
	import {
		decideSubmission,
		getModerationItem,
		getModeratorAudio,
		type SubmissionStatus
	} from '$lib/client/api';
	import {
		describeError,
		formatNumber,
		isCode,
		say,
		STATUS_LABELS,
		type Decision,
		type ModerationDetail
	} from '$lib/client/account';
	import { session } from '$lib/client/session.svelte';
	import { pickText } from '$lib/i18n';
	import { usePreferences } from '$lib/preferences.svelte';
	import Notice from '$lib/components/account/Notice.svelte';
	import StatusChip from '$lib/components/account/StatusChip.svelte';
	import { ExpressiveLoadingIndicator } from '$lib/components/m3e';
	import EntryDetails from './EntryDetails.svelte';
	import {
		buildDecisionReason,
		buildStageContent,
		computeDecisionControls,
		questionForMode,
		rejectReasonsFor,
		REPORT_LABELS,
		summarizeUrgentContext
	} from './moderateLogic';

	export interface ReviewActivity {
		loading: boolean;
		busy: boolean;
		hasError: boolean;
		playingAudio: boolean;
		choosingReason: boolean;
		ownEntry: boolean;
	}

	interface Props {
		id: string;
		position?: string;
		canSkip?: boolean;
		/** Show status chip (useful in filtered list view; hidden on default checking screen). */
		showStatus?: boolean;
		/** Put optional note + details disclosure inside this card (used in List and filters view). */
		inlineMore?: boolean;
		/** Move focus to the question once loaded (set true after advancing from a previous entry). */
		autoFocus?: boolean;
		/** Bindable optional note typed under More. */
		note?: string;
		/** Optional fixture data for offline preview/testing without network requests. */
		initialDetail?: ModerationDetail | null;
		/** Optional viewer ID override for fixtures (defaults to signed-in session user). */
		viewerUserId?: string | null;
		/** Optional initial open state for the Not good reasons list. */
		initialReasonsOpen?: boolean;
		onskip?: () => void;
		ondecided: (next: {
			id: string;
			status: SubmissionStatus;
			revision: number;
			decision: Decision;
		}) => void;
		ondetail?: (detail: ModerationDetail | null) => void;
		onactivity?: (activity: ReviewActivity) => void;
	}

	let {
		id,
		position = '',
		canSkip = false,
		showStatus = false,
		inlineMore = false,
		autoFocus = false,
		note = $bindable(''),
		initialDetail = null,
		viewerUserId = undefined,
		initialReasonsOpen = false,
		onskip,
		ondecided,
		ondetail,
		onactivity
	}: Props = $props();

	const prefs = usePreferences();
	const uid = $props.id();
	const t = (en: string, ne: string) => pickText(prefs.locale, en, ne);

	let detail = $state.raw<ModerationDetail | null>(untrack(() => initialDetail));
	let loading = $state(untrack(() => !initialDetail));
	let error = $state.raw<unknown>(null);
	let audioError = $state.raw<unknown>(null);
	let busy = $state(false);
	let audioBusy = $state(false);
	let audioUrl = $state<string | null>(null);
	let audioPlayed = $state(false);
	let audioPlaying = $state(false);
	let reasonsOpen = $state(untrack(() => initialReasonsOpen));
	let gone = false;
	let didAutoFocus = false;

	let audioEl = $state<HTMLAudioElement | null>(null);
	let questionEl = $state<HTMLHeadingElement | null>(null);
	let reasonsHeadingEl = $state<HTMLParagraphElement | null>(null);
	let notGoodBtnEl = $state<HTMLButtonElement | null>(null);

	const item = $derived(detail?.submission ?? null);
	const effectiveViewerId = $derived(viewerUserId !== undefined ? viewerUserId : (session.user?.id ?? null));

	const controls = $derived(
		item
			? computeDecisionControls({
					status: item.status,
					mode: item.mode,
					payload: item.payload,
					authorUserId: item.authorUserId,
					viewerUserId: effectiveViewerId,
					audioPlayed,
					busy,
					canSkip
				})
			: null
	);

	const stage = $derived(item ? buildStageContent(item.mode, item.payload, prefs.locale) : null);
	const question = $derived(item ? say(prefs.locale, questionForMode(item.mode)) : '');
	const urgent = $derived(summarizeUrgentContext(detail));
	const rejectReasons = $derived(rejectReasonsFor(controls?.isVoice ?? false));
	const hasCustomNote = $derived([...note.trim()].length >= 3);
	const recordingId = $derived(controls?.recordingId ?? null);

	$effect(() => {
		ondetail?.(detail);
	});

	$effect(() => {
		onactivity?.({
			loading,
			busy: busy || audioBusy,
			hasError: Boolean(error || audioError),
			playingAudio: audioPlaying,
			choosingReason: reasonsOpen,
			ownEntry: controls?.own ?? false
		});
	});

	async function focusQuestionIfNeeded() {
		if (!autoFocus || didAutoFocus) return;
		didAutoFocus = true;
		await tick();
		questionEl?.focus();
	}

	async function load() {
		loading = true;
		error = null;
		try {
			const next = (await getModerationItem(id)) as unknown as ModerationDetail;
			if (!gone) {
				detail = next;
				loading = false;
				void focusQuestionIfNeeded();
			}
		} catch (failure) {
			if (!gone) {
				error = failure;
				loading = false;
			}
			session.noteFailure(failure);
		}
	}

	onMount(() => {
		reasonsOpen = initialReasonsOpen;
		if (initialDetail) {
			detail = initialDetail;
			loading = false;
			void focusQuestionIfNeeded();
		} else {
			void load();
		}
	});

	onDestroy(() => {
		gone = true;
		if (audioUrl) URL.revokeObjectURL(audioUrl);
	});

	async function openReasons() {
		if (!controls?.notGoodEnabled) return;
		reasonsOpen = true;
		await tick();
		reasonsHeadingEl?.focus();
	}

	async function closeReasons() {
		reasonsOpen = false;
		await tick();
		notGoodBtnEl?.focus();
	}

	async function decide(decision: Decision, overrideReason?: string) {
		if (!item || !controls || busy) return;
		if (decision === 'accept' && !controls.goodEnabled) return;
		busy = true;
		error = null;
		const finalReason = buildDecisionReason(decision, note, overrideReason);
		try {
			const { submission } = await decideSubmission(id, {
				decision,
				revision: item.revision,
				reason: finalReason
			});
			note = '';
			reasonsOpen = false;
			ondecided({ ...submission, decision });
			await tick();
			if (!gone && submission.id === id) {
				await load();
			}
		} catch (failure) {
			session.noteFailure(failure);
			if (isCode(failure, 'stale_revision') || isCode(failure, 'state_conflict')) {
				reasonsOpen = false;
				await load();
			}
			error = failure;
		} finally {
			busy = false;
		}
	}

	async function listen(recordingId: string) {
		if (audioBusy) return;
		audioBusy = true;
		audioError = null;
		try {
			const url = URL.createObjectURL(await getModeratorAudio(recordingId));
			if (gone) {
				URL.revokeObjectURL(url);
				return;
			}
			if (audioUrl) URL.revokeObjectURL(audioUrl);
			audioUrl = url;
			await tick();
			if (audioEl) {
				void audioEl.play().catch(() => {
					// Browser blocked async play after fetch; native controls let the moderator tap play.
				});
			}
		} catch (failure) {
			audioError = failure;
			session.noteFailure(failure);
		} finally {
			audioBusy = false;
		}
	}

	function onAudioPlay() {
		audioPlayed = true;
		audioPlaying = true;
	}

	function onAudioStop() {
		audioPlaying = false;
	}

	function reportLabel(reason: string): string {
		return Object.hasOwn(REPORT_LABELS, reason)
			? say(prefs.locale, REPORT_LABELS[reason])
			: reason;
	}

	function handleKeydown(event: KeyboardEvent) {
		if (busy || !controls || !item || event.metaKey || event.ctrlKey || event.altKey) return;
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

		if (event.key === 'Escape' && reasonsOpen) {
			event.preventDefault();
			void closeReasons();
			return;
		}

		const key = event.key.toLowerCase();
		if (controls.own) {
			if (key === 's' && controls.skipEnabled && onskip) {
				event.preventDefault();
				onskip();
			}
			return;
		}

		if (reasonsOpen) return;

		if (key === 'a' && controls.goodEnabled) {
			event.preventDefault();
			void decide('accept');
		} else if (key === 'r' && controls.notGoodEnabled) {
			event.preventDefault();
			void openReasons();
		} else if (key === 's' && controls.skipEnabled && onskip) {
			event.preventDefault();
			onskip();
		}
	}
</script>

<svelte:window onkeydown={handleKeydown} />

<article class="check-card" aria-busy={loading || busy}>
	{#if loading && !item}
		<div class="loading-row" role="status" aria-live="polite">
			<ExpressiveLoadingIndicator
				size="md"
				contained={true}
				label={t('Loading entry', 'प्रविष्टि लोड हुँदैछ')}
			/>
			<span>{t('Loading next entry...', 'अर्को प्रविष्टि लोड हुँदैछ...')}</span>
		</div>
	{:else if item && detail && controls && stage}
		<div class="card-body">
			{#if showStatus || position}
				<div class="meta-bar">
					{#if showStatus}
						<StatusChip status={item.status} />
					{/if}
					{#if position}
						<span class="position">{position}</span>
					{/if}
				</div>
			{/if}

			<h2 class="question" tabindex="-1" bind:this={questionEl}>{question}</h2>

			<!-- Large, scannable entry content with zero nested boxes -->
			<div class="stage">
				{#if stage.erased}
					<p class="erased-text">
						{t('The text of this entry was erased.', 'यो प्रविष्टिको पाठ मेटाइएको छ।')}
					</p>
				{:else}
					{#if stage.prompt}
						<div class="stage-prompt">
							{#if stage.prompt.label}
								<span class="piece-label">{stage.prompt.label}</span>
							{/if}
							<p
								class={['prompt-text', stage.prompt.struck && 'struck']}
								lang={stage.prompt.lang ?? undefined}
							>
								{stage.prompt.value}
							</p>
						</div>
					{/if}

					{#if stage.main}
						<div class="stage-main">
							{#if stage.main.label}
								<span class="piece-label">{stage.main.label}</span>
							{/if}
							<p
								class={['main-text', stage.main.lang === 'ne' && 'deva-main']}
								lang={stage.main.lang ?? undefined}
							>
								{stage.main.value}
							</p>
						</div>
					{/if}

					{#if stage.extras.length > 0}
						<div class="stage-extras">
							{#each stage.extras as extra, idx (`${extra.label ?? ''}-${idx}`)}
								<p class={['extra-line', extra.strong && 'strong']}>
									{#if extra.label}
										<span class="extra-label">{extra.label}:</span>
									{/if}
									<span class="extra-value" lang={extra.lang ?? undefined}>{extra.value}</span>
								</p>
							{/each}
						</div>
					{/if}
				{/if}
			</div>

			<!-- Audited voice playback: never autoloaded, only on tap -->
			{#if recordingId}
				<div class="audio-area">
					{#if audioUrl}
						<!-- svelte-ignore a11y_media_has_caption -->
						<audio
							bind:this={audioEl}
							controls
							src={audioUrl}
							onplay={onAudioPlay}
							onpause={onAudioStop}
							onended={onAudioStop}
						></audio>
					{:else}
						<button
							type="button"
							class="key-btn key-play"
							disabled={audioBusy}
							onclick={() => void listen(recordingId)}
						>
							{#if audioBusy}
								<ExpressiveLoadingIndicator size="sm" label={t('Loading audio', 'आवाज लोड हुँदैछ')} />
								<span>{t('Opening recording...', 'रेकर्ड खुल्दैछ...')}</span>
							{:else}
								<svg viewBox="0 0 24 24" width="22" height="22" aria-hidden="true">
									<polygon points="6,4 20,12 6,20" />
								</svg>
								<span>{t('Play recording', 'रेकर्ड सुन्नुहोस्')}</span>
							{/if}
						</button>
					{/if}

					{#if audioError}
						<Notice kind="error">{describeError(audioError, prefs.locale)}</Notice>
					{/if}

					<p class="logged-note">
						{t(
							'Playback is logged. Mark Not good if you hear private info or another voice.',
							'सुनेको अभिलेख रहन्छ। निजी कुरा वा अर्को आवाज सुनिए ठीक छैन थिच्नुहोस्।'
						)}
					</p>
				</div>
			{:else if controls.isVoice}
				<p class="logged-note">
					{t('No audio file is attached to this entry.', 'यो प्रविष्टिमा आवाज फाइल छैन।')}
				</p>
			{/if}

			<!-- Urgent safety notices (personal-data reports, open reports, appeals) ALWAYS BEFORE buttons -->
			{#if urgent.hasUrgent}
				<div class="urgent-stack" role="region" aria-label={t('Important note before deciding', 'निर्णयअघिको महत्त्वपूर्ण सूचना')}>
					{#if urgent.openPersonalDataReports.length > 0}
						<div class="urgent-banner urgent-danger">
							<p class="urgent-title">
								{t('Reported for personal info', 'व्यक्तिगत विवरणको उजुरी छ')}
							</p>
							<p class="urgent-copy">
								{t(
									'Check closely for names, phone numbers, or addresses.',
									'नाम, फोन नम्बर वा ठेगाना छ कि ध्यान दिएर हेर्नुहोस्।'
								)}
							</p>
							{#each urgent.openPersonalDataReports as report, i (i)}
								{#if report.details}
									<p class="urgent-quote">{report.details}</p>
								{/if}
							{/each}
						</div>
					{/if}

					{#if urgent.openOtherReports.length > 0}
						<div class="urgent-banner urgent-warn">
							<p class="urgent-title">{t('Reported by someone', 'कसैले उजुरी गरेका छन्')}</p>
							{#each urgent.openOtherReports as report, i (i)}
								<p class="urgent-copy">
									<strong>{reportLabel(report.reason)}</strong>{#if report.details}: {report.details}{/if}
								</p>
							{/each}
						</div>
					{/if}

					{#if urgent.appeals.length > 0}
						<div class="urgent-banner urgent-warn">
							<p class="urgent-title">
								{t('Author asked for another look', 'योगदानकर्ताले फेरि हेर्न अनुरोध गरेका छन्')}
							</p>
							{#each urgent.appeals as appeal, i (i)}
								<p class="urgent-quote">
									{appeal.statement ?? t('No message added.', 'कुनै सन्देश लेखिएको छैन।')}
								</p>
							{/each}
						</div>
					{/if}
				</div>
			{/if}

			{#if error}
				<Notice kind="error">{describeError(error, prefs.locale)}</Notice>
			{/if}

			<!-- Decision controls -->
			{#if controls.own}
				<div class="own-block">
					<p class="plain-note">
						{t(
							'This is your own entry. Another helper needs to check it.',
							'यो तपाईंकै प्रविष्टि हो। अर्को सहयोगीले जाँच्नुपर्छ।'
						)}
					</p>
					{#if controls.showSkip && onskip}
						<button type="button" class="key-btn key-skip own-next" onclick={onskip}>
							<span>{t('Next', 'अर्को')}</span>
							<kbd class="shortcut">S</kbd>
						</button>
					{:else}
						<p class="quiet-hint">
							{t('No other entries are waiting right now.', 'अहिले अरू कुनै प्रविष्टि बाँकी छैन।')}
						</p>
					{/if}
				</div>
			{:else if controls.finalized}
				<p class="plain-note">
					{t(
						`Already decided (${STATUS_LABELS[item.status][0]}).`,
						`पहिले नै टुङ्गिसकेको (${STATUS_LABELS[item.status][1]})।`
					)}
				</p>
			{:else if reasonsOpen && controls.showNotGood}
				<div class="reasons-panel">
					<div class="reasons-head">
						<p class="reasons-title" tabindex="-1" bind:this={reasonsHeadingEl}>
							{t('What is wrong?', 'के मिलेन?')}
						</p>
						<button
							type="button"
							class="btn btn-ghost back-btn"
							disabled={busy}
							onclick={() => void closeReasons()}
						>
							{t('Back', 'पछाडि')}
						</button>
					</div>

					<div class="reason-grid" role="group" aria-label={t('Pick a reason', 'कारण छान्नुहोस्')}>
						{#each rejectReasons as preset (preset.reason)}
							<button
								type="button"
								class={['key-btn key-reason', preset.tone === 'danger' && 'key-reason-danger']}
								disabled={busy}
								onclick={() => void decide('reject', preset.reason)}
							>
								<span>{say(prefs.locale, preset.label)}</span>
							</button>
						{/each}

						<button
							type="button"
							class="key-btn key-just-not-good"
							disabled={busy}
							onclick={() => void decide('reject')}
						>
							<span>{t('Just not good', 'यत्तिकै ठीक छैन')}</span>
						</button>
					</div>

					{#if hasCustomNote}
						<p class="quiet-hint">
							{t(
								'Your note under More will be sent if you tap Just not good.',
								'यत्तिकै ठीक छैन थिच्दा थपमा लेखिएको टिप्पणी जानेछ।'
							)}
						</p>
					{/if}

					{#if busy}
						<div class="saving-row" role="status" aria-live="polite">
							<ExpressiveLoadingIndicator size="sm" label={t('Saving decision', 'निर्णय सुरक्षित हुँदैछ')} />
							<span>{t('Saving...', 'सुरक्षित हुँदैछ...')}</span>
						</div>
					{/if}
				</div>
			{:else}
				<div class="actions-area">
					{#if controls.audioBlocksGood && controls.showGood && recordingId}
						<p class="listen-cue">
							{t('Listen first to enable Good.', 'ठीक छ थिच्नुअघि आवाज सुन्नुहोस्।')}
						</p>
					{/if}

					<div class="decision-grid" role="group" aria-label={t('Your decision', 'तपाईंको निर्णय')}>
						{#if controls.showGood}
							<button
								type="button"
								class="key-btn key-good"
								disabled={!controls.goodEnabled}
								onclick={() => void decide('accept')}
							>
								<svg viewBox="0 0 24 24" width="20" height="20" aria-hidden="true">
									<path d="m5 13 4 4L19 7" />
								</svg>
								<span>{t('Good', 'ठीक छ')}</span>
								<kbd class="shortcut">A</kbd>
							</button>
						{/if}

						{#if controls.showNotGood}
							<button
								type="button"
								class="key-btn key-not-good"
								disabled={!controls.notGoodEnabled}
								bind:this={notGoodBtnEl}
								onclick={() => void openReasons()}
							>
								<svg viewBox="0 0 24 24" width="20" height="20" aria-hidden="true">
									<path d="M6 6l12 12M18 6 6 18" />
								</svg>
								<span>{t('Not good', 'ठीक छैन')}</span>
								<kbd class="shortcut">R</kbd>
							</button>
						{/if}

						{#if controls.showSkip && onskip}
							<button
								type="button"
								class="key-btn key-skip"
								disabled={!controls.skipEnabled}
								onclick={onskip}
							>
								<span>{t('Skip', 'छोड्नुहोस्')}</span>
								<kbd class="shortcut">S</kbd>
							</button>
						{/if}
					</div>

					{#if controls.secondaryDecisions.length > 0}
						<div class="secondary-row">
							{#each controls.secondaryDecisions as decision (decision)}
								<button
									type="button"
									class="btn btn-outline secondary-btn"
									disabled={busy}
									onclick={() => void decide(decision)}
								>
									{decision === 'release'
										? t('Put back for others', 'अरूका लागि छोड्नुहोस्')
										: t('Reopen for checking', 'फेरि जाँच्न खोल्नुहोस्')}
								</button>
							{/each}
						</div>
					{/if}

					{#if busy}
						<div class="saving-row" role="status" aria-live="polite">
							<ExpressiveLoadingIndicator size="sm" label={t('Saving decision', 'निर्णय सुरक्षित हुँदैछ')} />
							<span>{t('Saving...', 'सुरक्षित हुँदैछ...')}</span>
						</div>
					{/if}
				</div>
			{/if}

			{#if inlineMore}
				<details class="inline-more">
					<summary>
						<span>
							{t('More (note and history)', 'थप (टिप्पणी र इतिहास)')}
							<span class="summary-counts">
								· {formatNumber(detail.reviews.length, prefs.locale)} /
								{formatNumber(detail.reports.length, prefs.locale)} /
								{formatNumber(detail.events.length, prefs.locale)}
							</span>
						</span>
						<svg class="chevron" viewBox="0 0 24 24" width="18" height="18" aria-hidden="true">
							<path d="m6 9 6 6 6-6" />
						</svg>
					</summary>
					<div class="inline-more-body stack-md">
						{#if !controls.own && !controls.finalized}
							<div class="form-field">
								<label for="{uid}-inline-note">
									{t('Optional note for this entry', 'यो प्रविष्टिका लागि ऐच्छिक टिप्पणी')}
								</label>
								<input
									id="{uid}-inline-note"
									type="text"
									maxlength="600"
									placeholder={t('Write a short note (not needed)...', 'छोटो टिप्पणी लेख्नुहोस् (अनिवार्य छैन)...')}
									bind:value={note}
								/>
							</div>
						{/if}
						<EntryDetails {detail} />
					</div>
				</details>
			{/if}
		</div>
	{:else if error}
		<div class="error-state stack-sm">
			<Notice kind="error">{describeError(error, prefs.locale)}</Notice>
			<div class="row-wrap">
				<button type="button" class="btn btn-primary retry-btn" onclick={() => void load()}>
					{t('Try again', 'फेरि प्रयास गर्नुहोस्')}
				</button>
				{#if canSkip && onskip}
					<button type="button" class="btn btn-ghost retry-btn" onclick={onskip}>
						{t('Skip', 'छोड्नुहोस्')}
					</button>
				{/if}
			</div>
		</div>
	{/if}
</article>

<style>
	.check-card {
		background: var(--surface-container-lowest);
		border: 1px solid var(--outline-hairline);
		border-radius: var(--radius-2xl);
		box-shadow: var(--shadow-tonal);
		padding: clamp(1.15rem, 3.5vw, 1.75rem);
	}

	:global([data-theme='dark']) .check-card {
		background: var(--surface-container-low);
	}

	.card-body {
		display: flex;
		flex-direction: column;
		gap: 1.15rem;
	}

	.loading-row,
	.saving-row {
		display: flex;
		align-items: center;
		gap: 0.75rem;
		color: var(--ink-secondary);
		font-weight: 500;
	}

	.loading-row {
		padding: 1.1rem 0.15rem;
	}

	.meta-bar {
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		justify-content: space-between;
		gap: 0.5rem;
	}

	.position {
		font-size: var(--type-meta);
		color: var(--ink-muted);
		font-variant-numeric: tabular-nums;
	}

	.question {
		margin: 0;
		font-size: clamp(1.02rem, 3vw, 1.16rem);
		font-weight: 600;
		color: var(--ink-secondary);
		line-height: 1.35;
	}

	.question:focus:not(:focus-visible),
	.reasons-title:focus:not(:focus-visible) {
		outline: none;
	}

	.stage {
		display: flex;
		flex-direction: column;
		gap: 0.65rem;
		padding: 0.25rem 0;
	}

	.stage-prompt,
	.stage-main {
		display: flex;
		flex-direction: column;
		gap: 0.15rem;
	}

	.piece-label {
		font-size: var(--type-meta);
		font-weight: 600;
		color: var(--ink-muted);
	}

	.prompt-text {
		margin: 0;
		font-size: clamp(1.12rem, 3.6vw, 1.32rem);
		font-weight: 600;
		color: var(--ink-secondary);
		line-height: 1.48;
		overflow-wrap: anywhere;
	}

	.prompt-text.struck {
		text-decoration: line-through;
		color: var(--accent-primary-text);
	}

	.main-text {
		margin: 0;
		font-family: var(--font-display);
		font-size: clamp(1.6rem, 5.8vw, 2.25rem);
		font-weight: 700;
		color: var(--ink-primary);
		line-height: 1.42;
		overflow-wrap: anywhere;
	}

	.main-text.deva-main {
		line-height: 1.52;
	}

	.stage-extras {
		display: flex;
		flex-direction: column;
		gap: 0.3rem;
		padding-top: 0.25rem;
	}

	.extra-line.strong {
		font-size: clamp(1.15rem, 4vw, 1.4rem);
		font-weight: 700;
		color: var(--ink-primary);
	}

	.extra-line {
		margin: 0;
		font-size: 0.96rem;
		line-height: 1.55;
		color: var(--ink-primary);
		overflow-wrap: anywhere;
	}

	.extra-label {
		color: var(--ink-muted);
		font-weight: 600;
		margin-right: 0.35rem;
	}

	.erased-text {
		margin: 0;
		font-size: 1rem;
		color: var(--ink-muted);
	}

	/* Audio player */
	.audio-area {
		display: flex;
		flex-direction: column;
		align-items: flex-start;
		gap: 0.55rem;
	}

	audio {
		width: 100%;
		min-height: 48px;
	}

	.logged-note {
		margin: 0;
		font-size: var(--type-meta);
		color: var(--ink-muted);
		line-height: 1.5;
	}

	/* Urgent notices before buttons */
	.urgent-stack {
		display: flex;
		flex-direction: column;
		gap: 0.6rem;
	}

	.urgent-banner {
		padding: 0.8rem 1rem;
		border-radius: var(--radius-md);
		border-left: 4px solid transparent;
		display: flex;
		flex-direction: column;
		gap: 0.25rem;
	}

	.urgent-danger {
		background: var(--primary-container);
		border-left-color: var(--accent-primary);
		color: var(--on-primary-container);
	}

	.urgent-warn {
		background: var(--tertiary-container);
		border-left-color: var(--status-warning);
		color: var(--on-tertiary-container);
	}

	.urgent-title {
		margin: 0;
		font-size: 0.94rem;
		font-weight: 700;
		color: inherit;
	}

	.urgent-copy,
	.urgent-quote {
		margin: 0;
		font-size: 0.9rem;
		line-height: 1.5;
		color: inherit;
		overflow-wrap: anywhere;
	}

	.urgent-quote {
		font-weight: 500;
	}

	/* Key-like playful buttons */
	.actions-area {
		display: flex;
		flex-direction: column;
		gap: 0.7rem;
	}

	.listen-cue,
	.quiet-hint,
	.plain-note {
		margin: 0;
		font-size: 0.92rem;
		color: var(--ink-secondary);
		line-height: 1.5;
	}

	.listen-cue {
		font-weight: 600;
		color: var(--on-tertiary-container);
		background: var(--tertiary-container);
		padding: 0.5rem 0.85rem;
		border-radius: var(--radius-md);
		align-self: flex-start;
	}

	.decision-grid {
		display: grid;
		grid-template-columns: repeat(2, minmax(0, 1fr));
		gap: 0.65rem;
	}

	.key-btn {
		--edge: var(--surface-container-highest);
		display: inline-flex;
		align-items: center;
		justify-content: center;
		gap: 0.45rem;
		min-height: 54px;
		padding: 0.7rem 1rem;
		border-radius: var(--radius-lg);
		border: 1px solid transparent;
		font-family: inherit;
		font-size: 1rem;
		font-weight: 700;
		line-height: 1.25;
		text-align: center;
		cursor: pointer;
		user-select: none;
		touch-action: manipulation;
		box-shadow: 0 4px 0 var(--edge);
		transition:
			background-color var(--motion-effects-fast),
			color var(--motion-effects-fast),
			transform var(--motion-effects-fast),
			box-shadow var(--motion-effects-fast);
	}

	.key-btn svg {
		fill: none;
		stroke: currentColor;
		stroke-width: 2.5;
		stroke-linecap: round;
		stroke-linejoin: round;
		flex-shrink: 0;
	}

	.key-play svg {
		fill: currentColor;
		stroke: none;
	}

	.key-btn:active:not(:disabled) {
		transform: translateY(3px);
		box-shadow: 0 1px 0 var(--edge);
	}

	.key-btn:disabled {
		opacity: 0.48;
		cursor: not-allowed;
		box-shadow: 0 2px 0 var(--edge);
	}

	.key-good {
		background: var(--status-success);
		color: var(--surface-canvas);
		--edge: color-mix(in srgb, var(--status-success) 68%, var(--ink-primary));
	}

	.key-not-good {
		background: var(--primary-container);
		color: var(--on-primary-container);
		--edge: color-mix(in srgb, var(--accent-primary) 45%, var(--primary-container));
	}

	.key-skip {
		grid-column: 1 / -1;
		background: var(--surface-container-high);
		color: var(--ink-primary);
		--edge: var(--surface-container-highest);
	}

	.key-play {
		width: 100%;
		max-width: 18rem;
		background: var(--secondary-container);
		color: var(--on-secondary-container);
		--edge: color-mix(in srgb, var(--on-secondary-container) 25%, var(--secondary-container));
	}

	:global([data-theme='dark']) .key-good {
		--edge: color-mix(in srgb, var(--status-success) 48%, var(--surface-container-lowest));
	}

	:global([data-theme='dark']) .key-not-good {
		--edge: color-mix(in srgb, var(--accent-primary) 65%, var(--surface-container-lowest));
	}

	:global([data-theme='dark']) .key-skip {
		--edge: var(--surface-container-lowest);
	}

	:global([data-theme='dark']) .key-play {
		--edge: var(--surface-container-lowest);
	}

	@media (max-width: 24rem) {
		.decision-grid {
			gap: 0.5rem;
		}

		.decision-grid .key-btn {
			padding: 0.65rem 0.6rem;
			gap: 0.32rem;
			font-size: 0.94rem;
		}

		.decision-grid .key-btn svg {
			width: 18px;
			height: 18px;
		}
	}

	@media (min-width: 32rem) {
		.decision-grid {
			grid-template-columns: minmax(0, 1fr) minmax(0, 1fr) minmax(0, 0.78fr);
		}

		.key-skip {
			grid-column: auto;
		}
	}

	@media (hover: hover) and (pointer: fine) {
		.key-good:hover:not(:disabled) {
			filter: brightness(0.95);
		}

		.key-not-good:hover:not(:disabled) {
			background: var(--accent-primary);
			color: var(--ink-on-accent);
		}

		.key-skip:hover:not(:disabled) {
			background: var(--surface-container-highest);
		}

		.key-play:hover:not(:disabled) {
			filter: brightness(0.96);
		}
	}

	.shortcut {
		font-family: var(--font-mono);
		font-size: 0.72rem;
		font-weight: 700;
		padding: 0.1rem 0.36rem;
		border-radius: var(--radius-xs);
		background: color-mix(in srgb, currentColor 15%, transparent);
		opacity: 0.85;
	}

	/* Never print keyboard shortcuts on phones or coarse pointers */
	@media (pointer: coarse), (max-width: 48rem) {
		.shortcut {
			display: none;
		}
	}

	/* Not good reasons panel */
	.reasons-panel {
		display: flex;
		flex-direction: column;
		gap: 0.75rem;
		padding-top: 0.75rem;
		border-top: 1px solid var(--outline-hairline);
	}

	.reasons-head {
		display: flex;
		align-items: center;
		justify-content: space-between;
		gap: 0.5rem;
	}

	.reasons-title {
		margin: 0;
		font-size: 1rem;
		font-weight: 700;
		color: var(--ink-primary);
	}

	.back-btn {
		min-height: 48px;
		padding-inline: 0.9rem;
		color: var(--ink-secondary);
	}

	.reason-grid {
		display: grid;
		grid-template-columns: minmax(0, 1fr);
		gap: 0.55rem;
	}

	.key-reason,
	.key-just-not-good {
		justify-content: flex-start;
		text-align: left;
		min-height: 52px;
		padding: 0.7rem 1.05rem;
		font-size: 0.96rem;
		background: var(--surface-container-low);
		color: var(--ink-primary);
		border-color: var(--outline-hairline);
		--edge: var(--surface-container-highest);
	}

	.key-reason-danger {
		background: var(--primary-container);
		color: var(--on-primary-container);
		border-color: transparent;
		--edge: color-mix(in srgb, var(--accent-primary) 42%, var(--primary-container));
	}

	.key-just-not-good {
		background: var(--surface-container-high);
		color: var(--ink-primary);
		border-color: transparent;
	}

	:global([data-theme='dark']) .key-reason:not(.key-reason-danger) {
		background: var(--surface-container);
		--edge: var(--surface-container-lowest);
	}

	:global([data-theme='dark']) .key-just-not-good {
		--edge: var(--surface-container-lowest);
	}

	:global([data-theme='dark']) .key-reason-danger {
		--edge: color-mix(in srgb, var(--accent-primary) 65%, var(--surface-container-lowest));
	}

	@media (hover: hover) and (pointer: fine) {
		.key-reason:hover:not(:disabled) {
			background: var(--surface-container-high);
		}

		.key-reason-danger:hover:not(:disabled) {
			background: var(--accent-primary);
			color: var(--ink-on-accent);
		}

		.key-just-not-good:hover:not(:disabled) {
			background: var(--surface-container-highest);
		}
	}

	.own-block {
		display: flex;
		flex-direction: column;
		align-items: flex-start;
		gap: 0.75rem;
	}

	.own-next {
		min-width: 9rem;
	}

	.secondary-row {
		display: flex;
		flex-wrap: wrap;
		gap: 0.5rem;
		padding-top: 0.25rem;
	}

	.secondary-btn,
	.retry-btn {
		min-height: 48px;
	}

	/* Inline More (only when rendered inside QueuePanel) */
	.inline-more {
		border-top: 1px solid var(--outline-hairline);
		padding-top: 0.35rem;
	}

	.inline-more summary {
		display: flex;
		align-items: center;
		justify-content: space-between;
		gap: 0.5rem;
		min-height: 48px;
		font-size: 0.9rem;
		font-weight: 600;
		color: var(--ink-secondary);
		cursor: pointer;
		list-style: none;
	}

	.inline-more summary::-webkit-details-marker {
		display: none;
	}

	.summary-counts {
		font-weight: 500;
		color: var(--ink-muted);
	}

	.chevron {
		fill: none;
		stroke: currentColor;
		stroke-width: 2;
		stroke-linecap: round;
		stroke-linejoin: round;
		flex-shrink: 0;
		transition: transform var(--motion-spatial-fast);
	}

	.inline-more[open] > summary .chevron {
		transform: rotate(180deg);
	}

	.inline-more-body {
		padding-top: 0.65rem;
	}

	@media (prefers-contrast: more) {
		.check-card,
		.key-btn {
			border-color: var(--border-control);
		}
	}

	@media (prefers-reduced-motion: reduce) {
		.key-btn,
		.chevron {
			transition: none;
		}

		.key-btn:active:not(:disabled) {
			transform: none;
			box-shadow: 0 4px 0 var(--edge);
		}
	}
</style>
