<!--
  Playful one-at-a-time moderation workspace for /moderate.
  Default view: LetterTrail, KeyBuddy, one entry card, and one quiet More menu.
  Everything else (List & filters, Voice Lab tools, Roman-Nepali dataset, and admin tools)
  opens from More with a clear "Back to checking" control.
-->
<script lang="ts">
	import { onMount, tick, untrack } from 'svelte';
	import { getModerationQueue, type SubmissionStatus } from '$lib/client/api';
	import {
		describeError,
		formatNumber,
		say,
		type Decision,
		type ModerationDetail,
		type QueueItem
	} from '$lib/client/account';
	import { PagedList } from '$lib/client/pagedList.svelte';
	import { pickText } from '$lib/i18n';
	import { usePreferences } from '$lib/preferences.svelte';
	import Notice from '$lib/components/account/Notice.svelte';
	import { ExpressiveLoadingIndicator } from '$lib/components/m3e';
	import KeyBuddy from '$lib/components/play/KeyBuddy.svelte';
	import { letterRound } from '$lib/components/play/letters';
	import LetterTrail from '$lib/components/play/LetterTrail.svelte';
	import ModerationTermsPanel from './ModerationTermsPanel.svelte';
	import MorePanel from './MorePanel.svelte';
	import QueuePanel from './QueuePanel.svelte';
	import SnapshotsPanel from './SnapshotsPanel.svelte';
	import SubmissionReview, { type ReviewActivity } from './SubmissionReview.svelte';
	import TasksPanel from './TasksPanel.svelte';
	import TranslitAdminPanel from './TranslitAdminPanel.svelte';
	import VoiceAdminPanel from './VoiceAdminPanel.svelte';
	import {
		canSkipItem,
		moreToolChoices,
		nextAfterDecide,
		nextAfterSkip,
		pickBuddyMood,
		type ModerateSectionId
	} from './moderateLogic';

	export interface ModerateFixture {
		state: 'item' | 'empty' | 'loading' | 'error';
		detail?: ModerationDetail;
		viewerUserId?: string | null;
		decidedCount?: number;
		canSkip?: boolean;
		reasonsOpen?: boolean;
		moreOpen?: boolean;
		feedbackText?: string;
		errorMessage?: string;
		ownWaiting?: number;
	}

	interface Props {
		isAdmin: boolean;
		/** Optional offline fixture for previewing states without touching the API. */
		fixture?: ModerateFixture;
	}

	let { isAdmin, fixture }: Props = $props();
	const prefs = usePreferences();
	const t = (en: string, ne: string) => pickText(prefs.locale, en, ne);

	let ownWaitingCount = $state(0);
	const list = new PagedList<QueueItem>(async (cursor) => {
		const page = await getModerationQueue({ cursor });
		ownWaitingCount = page.ownWaiting ?? 0;
		return page;
	});

	const initialFixture = untrack(() => fixture);
	let activeSection = $state<ModerateSectionId>('check');
	let selected = $state<string | null>(
		initialFixture?.state === 'item' ? (initialFixture.detail?.submission.id ?? null) : null
	);
	let decidedCount = $state(0);
	let hasAdvanced = $state(false);
	let moreOpen = $state(initialFixture?.moreOpen ?? false);
	let entryNote = $state('');
	let activeDetail = $state.raw<ModerationDetail | null>(
		initialFixture?.state === 'item' ? (initialFixture.detail ?? null) : null
	);
	let listDirty = $state(false);
	let feedback = $state<{ tone: 'success' | 'info'; text: string; key: number } | null>(
		initialFixture?.feedbackText
			? { tone: 'success', text: initialFixture.feedbackText, key: 1 }
			: null
	);
	let reviewActivity = $state<ReviewActivity>({
		loading: false,
		busy: false,
		hasError: false,
		playingAudio: false,
		choosingReason: false,
		ownEntry: false
	});

	let moreTriggerEl = $state<HTMLButtonElement | null>(null);
	let backToCheckingEl = $state<HTMLButtonElement | null>(null);
	let checkHeadingEl = $state<HTMLHeadingElement | null>(null);

	const isFixture = $derived(Boolean(fixture));
	const ownWaiting = $derived(fixture?.ownWaiting ?? ownWaitingCount);
	const effectiveCount = $derived(fixture?.decidedCount ?? decidedCount);
	const roundComplete = $derived(letterRound(effectiveCount).complete);

	const isEmpty = $derived(
		fixture
			? fixture.state === 'empty'
			: list.loaded && !list.loading && !list.error && list.items.length === 0 && !selected
	);

	const isLoading = $derived(
		fixture
			? fixture.state === 'loading'
			: (!list.loaded && list.loading) || (!selected && list.loading)
	);

	const isListError = $derived(
		fixture ? fixture.state === 'error' : Boolean(list.error) && list.items.length === 0
	);

	const canSkip = $derived(
		fixture
			? (fixture.canSkip ?? true)
			: canSkipItem(list.items.length, Boolean(list.cursor))
	);

	const showOptionalNote = $derived(
		Boolean(
			activeDetail &&
				!reviewActivity.ownEntry &&
				activeDetail.submission.status !== 'rejected' &&
				activeDetail.submission.status !== 'withdrawn'
		)
	);

	const buddyMood = $derived(
		pickBuddyMood({
			loading: isLoading || reviewActivity.loading,
			busy: reviewActivity.busy,
			hasError: isListError || reviewActivity.hasError,
			empty: isEmpty,
			playingAudio: reviewActivity.playingAudio,
			choosingReason: reviewActivity.choosingReason,
			ownEntry: reviewActivity.ownEntry,
			justDecided: feedback?.tone === 'success'
		})
	);

	const activeToolTitle = $derived.by(() => {
		if (activeSection === 'check') return '';
		const found = moreToolChoices(isAdmin).find((c) => c.id === activeSection);
		return found ? say(prefs.locale, found.title) : t('Tools', 'उपकरण');
	});

	async function reloadAndPickFirst() {
		selected = null;
		activeDetail = null;
		entryNote = '';
		await list.reload();
		if (list.items.length > 0) {
			selected = list.items[0].id;
		}
	}

	onMount(() => {
		if (fixture) {
			moreOpen = fixture.moreOpen ?? false;
			if (fixture.feedbackText) {
				feedback = { tone: 'success', text: fixture.feedbackText, key: 1 };
			}
			if (fixture.state === 'item' && fixture.detail) {
				selected = fixture.detail.submission.id;
				activeDetail = fixture.detail;
			}
			return;
		}
		void reloadAndPickFirst();
	});

	async function handleDecided(next: {
		id: string;
		status: SubmissionStatus;
		revision: number;
		decision: Decision;
	}) {
		decidedCount += 1;
		hasAdvanced = true;
		entryNote = '';
		activeDetail = null;
		feedback = {
			tone: 'success',
			text:
				next.decision === 'accept'
					? t('Marked good. Next one!', 'ठीक छ भनियो। अर्को आयो!')
					: next.decision === 'reject'
						? t('Marked not good. Next one!', 'ठीक छैन भनियो। अर्को आयो!')
						: t('Saved. Next one!', 'सुरक्षित भयो। अर्को आयो!'),
			key: Date.now()
		};

		if (isFixture) return;

		const step = nextAfterDecide({
			ids: list.items.map((item) => item.id),
			decidedId: next.id,
			statusFilter: '',
			hasCursor: Boolean(list.cursor)
		});

		if (step.removeDecided) list.remove(next.id);

		if (step.action === 'select') {
			selected = step.nextId;
		} else if (step.action === 'load_more') {
			selected = null;
			await list.more();
			selected = list.items[0]?.id ?? null;
		} else if (step.action === 'empty') {
			selected = null;
		}
	}

	async function handleSkip() {
		if (isFixture) {
			feedback = { tone: 'info', text: t('Skipped.', 'छोडियो।'), key: Date.now() };
			return;
		}

		const step = nextAfterSkip({
			ids: list.items.map((item) => item.id),
			currentId: selected,
			hasCursor: Boolean(list.cursor)
		});

		if (step.action === 'none') return;

		hasAdvanced = true;
		entryNote = '';
		feedback = { tone: 'info', text: t('Skipped.', 'छोडियो।'), key: Date.now() };

		if (step.action === 'select') {
			selected = step.nextId;
			return;
		}

		const prevLen = list.items.length;
		await list.more();
		if (list.items.length > prevLen) {
			selected = list.items[prevLen].id;
		} else if (list.items.length > 1) {
			selected = list.items[0].id;
		}
	}

	function handleExternalDecision() {
		decidedCount += 1;
		listDirty = true;
	}

	async function openSection(section: Exclude<ModerateSectionId, 'check'>) {
		if ((section === 'voice_config' || section === 'tasks' || section === 'snapshots') && !isAdmin) {
			return;
		}
		moreOpen = false;
		activeSection = section;
		await tick();
		backToCheckingEl?.focus();
	}

	async function backToChecking() {
		const needsReload = listDirty && !isFixture;
		listDirty = false;
		activeSection = 'check';
		moreOpen = false;
		if (needsReload) {
			void reloadAndPickFirst();
		}
		await tick();
		checkHeadingEl?.focus();
	}

	function handleWindowKeydown(event: KeyboardEvent) {
		if (event.key === 'Escape' && moreOpen && activeSection === 'check') {
			event.preventDefault();
			moreOpen = false;
			moreTriggerEl?.focus();
		}
	}
</script>

<svelte:window onkeydown={handleWindowKeydown} />

<div class={['mod-shell', activeSection !== 'check' && 'wide']}>
	{#if activeSection === 'check'}
		<LetterTrail locale={prefs.locale} count={effectiveCount} />

		<header class="mod-head">
			<div class="mod-title">
				<h1 tabindex="-1" bind:this={checkHeadingEl}>
					{t('Check entries', 'प्रविष्टि जाँच्नुहोस्')}
				</h1>
				<div class="status-slot" aria-live="polite" role="status">
					{#if feedback}
						{#key feedback.key}
							<p class={`feedback-line ${feedback.tone}`}>
								<svg viewBox="0 0 24 24" width="16" height="16" aria-hidden="true">
									{#if feedback.tone === 'success'}
										<path d="m5 13 4 4L19 7" />
									{:else}
										<path d="M5 12h14M13 6l6 6-6 6" />
									{/if}
								</svg>
								<span>
									{roundComplete && feedback.tone === 'success'
										? t('All 8 letters! New ones come next.', '८ वटै अक्षर जम्मा भए! अब नयाँ अक्षर आउँछन्।')
										: feedback.text}
								</span>
							</p>
						{/key}
					{:else if isEmpty}
						<p class="lead-line">
							{t('Everything is checked.', 'सबै जाँच सकियो।')}
						</p>
					{:else}
						<p class="lead-line">
							{t('Check one entry at a time.', 'एक पटकमा एउटा प्रविष्टि जाँच्नुहोस्।')}
						</p>
					{/if}
				</div>
			</div>
			<div class="mod-buddy">
				<KeyBuddy mood={buddyMood} hop={effectiveCount} />
			</div>
		</header>

		{#if isLoading}
			<div class="state-card loading-strip" role="status" aria-live="polite">
				<ExpressiveLoadingIndicator
					size="md"
					contained={true}
					label={t('Loading entries', 'प्रविष्टि लोड हुँदैछ')}
				/>
				<span>{t('Loading entries...', 'प्रविष्टि लोड हुँदैछ...')}</span>
			</div>
		{:else if isListError}
			<section class="state-card stack-md" aria-label={t('Could not load entries', 'प्रविष्टि लोड हुन सकेन')}>
				<Notice kind="error">
					{fixture?.errorMessage ?? describeError(list.error, prefs.locale)}
				</Notice>
				<div>
					<button
						type="button"
						class="btn btn-primary action-btn"
						onclick={() => void reloadAndPickFirst()}
					>
						{t('Try again', 'फेरि प्रयास गर्नुहोस्')}
					</button>
				</div>
			</section>
		{:else if isEmpty}
			<section class="state-card empty-card stack-md" aria-labelledby="mod-empty-heading">
				<h2 id="mod-empty-heading">
					{t('All done. Nothing is waiting.', 'सबै सकियो। अहिले केही बाँकी छैन।')}
				</h2>
				<p>
					{t(
						'Thank you for helping check community entries.',
						'सामुदायिक प्रविष्टि जाँच्न मद्दत गर्नुभएकोमा धन्यवाद।'
					)}
				</p>
				{#if ownWaiting > 0}
					<p>
						{t(
							`Your own entries (${ownWaiting}) go to another moderator.`,
							`तपाईंका आफ्नै प्रविष्टि (${formatNumber(ownWaiting, 'ne')}) अर्को मोडरेटरले जाँच्नुहुन्छ।`
						)}
					</p>
				{/if}
				<div class="row-wrap">
					<button
						type="button"
						class="btn btn-primary action-btn"
						onclick={() => void reloadAndPickFirst()}
					>
						{t('Check again', 'फेरि हेर्नुहोस्')}
					</button>
				</div>
			</section>
		{:else if selected}
			{#key selected}
				<SubmissionReview
					id={selected}
					{canSkip}
					autoFocus={hasAdvanced}
					bind:note={entryNote}
					initialDetail={fixture?.detail ?? null}
					viewerUserId={fixture?.viewerUserId}
					initialReasonsOpen={fixture?.reasonsOpen ?? false}
					onskip={() => void handleSkip()}
					ondecided={(next) => void handleDecided(next)}
					ondetail={(d) => (activeDetail = d)}
					onactivity={(a) => (reviewActivity = a)}
				/>
			{/key}
		{/if}

		<div class="controls-bar">
			<button
				type="button"
				class={['quiet-trigger', moreOpen && 'open']}
				aria-expanded={moreOpen}
				aria-controls="moderate-more-panel"
				bind:this={moreTriggerEl}
				onclick={() => (moreOpen = !moreOpen)}
			>
				<span>{t('More', 'थप')}</span>
				<svg viewBox="0 0 24 24" width="18" height="18" class="chevron" aria-hidden="true">
					<path d="m6 9 6 6 6-6" />
				</svg>
			</button>
		</div>

		{#if moreOpen}
			<MorePanel
				id="moderate-more-panel"
				{isAdmin}
				detail={activeDetail}
				showNote={showOptionalNote}
				bind:note={entryNote}
				onSelectSection={(section) => void openSection(section)}
			/>
		{/if}
	{:else}
		<div class="tool-bar">
			<button
				type="button"
				class="btn btn-tonal back-checking-btn"
				bind:this={backToCheckingEl}
				onclick={() => void backToChecking()}
			>
				<svg viewBox="0 0 24 24" width="18" height="18" aria-hidden="true">
					<path d="m15 18-6-6 6-6" />
				</svg>
				<span>{t('Back to checking', 'जाँच्न फर्कनुहोस्')}</span>
			</button>
			<h1 class="tool-title">{activeToolTitle}</h1>
		</div>

		<div class="tool-panel" role="region" aria-label={activeToolTitle}>
			{#if activeSection === 'list'}
				<QueuePanel ondecided={handleExternalDecision} />
			{:else if activeSection === 'voice_dashboard'}
				<VoiceAdminPanel />
			{:else if activeSection === 'translit_dashboard'}
				<TranslitAdminPanel />
			{:else if activeSection === 'voice_config' && isAdmin}
				<ModerationTermsPanel />
			{:else if activeSection === 'tasks' && isAdmin}
				<TasksPanel />
			{:else if activeSection === 'snapshots' && isAdmin}
				<SnapshotsPanel />
			{/if}
		</div>
	{/if}
</div>

<style>
	.mod-shell {
		width: 100%;
		max-width: 38rem;
		margin: 0 auto;
		padding: clamp(0.85rem, 2.5vw, 1.5rem) var(--gutter) 3.5rem;
		display: flex;
		flex-direction: column;
		gap: 0.9rem;
	}

	.mod-shell.wide {
		max-width: var(--container-max);
		gap: 1.25rem;
	}

	/* The buddy sits snugly on the top edge of the card, matching Playground and Voice Lab. */
	.mod-head {
		display: flex;
		align-items: flex-end;
		justify-content: space-between;
		gap: 0.85rem;
	}

	.mod-title {
		min-height: 4.1rem;
		min-width: 0;
	}

	.mod-head h1 {
		font-size: clamp(1.45rem, 4.5vw, 1.9rem);
		margin: 0 0 0.18rem;
	}

	.mod-head h1:focus:not(:focus-visible) {
		outline: none;
	}

	.mod-buddy {
		flex: none;
		width: clamp(4.5rem, 19vw, 5.85rem);
		margin: 0 0.85rem -0.95rem 0;
	}

	.status-slot {
		min-height: 1.5rem;
	}

	.lead-line {
		margin: 0;
		font-size: 0.95rem;
		color: var(--ink-secondary);
	}

	.feedback-line {
		margin: 0;
		display: flex;
		align-items: center;
		gap: 0.45rem;
		font-size: 0.92rem;
		font-weight: 600;
	}

	.feedback-line.success {
		color: var(--status-success);
	}

	.feedback-line.info {
		color: var(--ink-muted);
	}

	.feedback-line svg {
		fill: none;
		stroke: currentColor;
		stroke-width: 2.3;
		stroke-linecap: round;
		stroke-linejoin: round;
		flex-shrink: 0;
	}

	.state-card {
		background: var(--surface-container-lowest);
		border: 1px solid var(--outline-hairline);
		border-radius: var(--radius-2xl);
		box-shadow: var(--shadow-tonal);
		padding: clamp(1.25rem, 3.5vw, 1.85rem);
	}

	:global([data-theme='dark']) .state-card {
		background: var(--surface-container-low);
	}

	.loading-strip {
		display: flex;
		align-items: center;
		gap: 0.85rem;
		color: var(--ink-secondary);
		font-weight: 500;
	}

	.empty-card h2 {
		margin: 0;
		font-size: clamp(1.2rem, 4vw, 1.45rem);
	}

	.empty-card p {
		margin: 0;
		max-width: var(--prose-max);
	}

	.action-btn {
		min-height: 48px;
	}

	.controls-bar {
		display: flex;
		align-items: center;
		justify-content: flex-start;
	}

	.quiet-trigger {
		display: inline-flex;
		align-items: center;
		gap: 0.35rem;
		min-height: 48px;
		padding: 0.45rem 0.9rem;
		border: 0;
		border-radius: var(--radius-pill);
		background: transparent;
		color: var(--ink-secondary);
		font-size: 0.95rem;
		font-weight: 600;
		cursor: pointer;
		touch-action: manipulation;
		transition:
			background-color var(--motion-effects-fast),
			color var(--motion-effects-fast);
	}

	@media (hover: hover) and (pointer: fine) {
		.quiet-trigger:hover {
			background: var(--state-hover);
			color: var(--ink-primary);
		}
	}

	.quiet-trigger.open {
		background: var(--surface-container);
		color: var(--ink-primary);
	}

	.chevron {
		fill: none;
		stroke: currentColor;
		stroke-width: 2;
		stroke-linecap: round;
		stroke-linejoin: round;
		transition: transform var(--motion-spatial-fast);
	}

	.quiet-trigger.open .chevron {
		transform: rotate(180deg);
	}

	/* Tool sub-views opened from More */
	.tool-bar {
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		gap: 0.75rem 1.15rem;
		padding-bottom: 0.75rem;
		border-bottom: 1px solid var(--outline-hairline);
	}

	.back-checking-btn {
		min-height: 48px;
		padding-inline: 1rem 1.2rem;
	}

	.back-checking-btn svg {
		fill: none;
		stroke: currentColor;
		stroke-width: 2.2;
		stroke-linecap: round;
		stroke-linejoin: round;
	}

	.tool-title {
		margin: 0;
		font-size: var(--type-headline-emphasized);
	}

	.tool-panel {
		min-height: 20rem;
	}

	@media (prefers-contrast: more) {
		.state-card {
			border-color: var(--border-control);
		}
	}

	@media (prefers-reduced-motion: reduce) {
		.quiet-trigger,
		.chevron {
			transition: none;
		}
	}
</style>
