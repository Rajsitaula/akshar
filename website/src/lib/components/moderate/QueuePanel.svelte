<script lang="ts">
	import { onMount } from 'svelte';
	import { decideSubmission, getModerationQueue, type SubmissionStatus } from '$lib/client/api';
	import {
		allowedDecisions,
		describeError,
		formatDate,
		formatNumber,
		MODE_LABELS,
		MODES,
		say,
		STATUS_LABELS,
		STATUSES,
		type Decision,
		type Mode,
		type QueueItem
	} from '$lib/client/account';
	import { PagedList } from '$lib/client/pagedList.svelte';
	import { payloadLines } from '$lib/client/payload';
	import { session } from '$lib/client/session.svelte';
	import { pickText } from '$lib/i18n';
	import { usePreferences } from '$lib/preferences.svelte';
	import ListFooter from '$lib/components/account/ListFooter.svelte';
	import Notice from '$lib/components/account/Notice.svelte';
	import StatusChip from '$lib/components/account/StatusChip.svelte';
	import {
		ConnectedButtonGroup,
		ExpressiveLoadingIndicator,
		type ConnectedButtonItem
	} from '$lib/components/m3e';
	import SubmissionReview from './SubmissionReview.svelte';
	import { canSkipItem, nextAfterDecide, nextAfterSkip } from './moderateLogic';

	interface Props {
		ondecided?: () => void;
	}

	let { ondecided }: Props = $props();
	const prefs = usePreferences();
	const uid = $props.id();
	const t = (en: string, ne: string) => pickText(prefs.locale, en, ne);

	let mode = $state<Mode | ''>('');
	let status = $state<SubmissionStatus | ''>('');
	let selected = $state<string | null>(null);
	let hasAdvanced = $state(false);
	let feedback = $state('');
	let quickError = $state.raw<unknown>(null);
	let quickBusyId = $state<string | null>(null);
	const list = new PagedList<QueueItem>((cursor) => getModerationQueue({ mode, status, cursor }));

	const statusItems = $derived<ConnectedButtonItem[]>([
		{ id: '', label: t('Needs decision', 'निर्णय बाँकी'), lang: prefs.locale },
		...STATUSES.map((id) => ({
			id,
			label: say(prefs.locale, STATUS_LABELS[id]),
			lang: prefs.locale
		}))
	]);

	function selectStatusFilter(next: string) {
		const typed = next as SubmissionStatus | '';
		if (status === typed) return;
		status = typed;
		filter();
	}

	async function reloadAndPickFirst() {
		selected = null;
		await list.reload();
		if (list.items.length > 0) {
			selected = list.items[0].id;
		}
	}

	onMount(() => void reloadAndPickFirst());

	function filter() {
		feedback = '';
		quickError = null;
		hasAdvanced = false;
		void reloadAndPickFirst();
	}

	const selectedIndex = $derived(selected ? list.items.findIndex((i) => i.id === selected) : -1);
	const positionLabel = $derived(
		selectedIndex >= 0
			? `${formatNumber(selectedIndex + 1, prefs.locale)} / ${formatNumber(list.items.length, prefs.locale)}${list.cursor ? '+' : ''}`
			: ''
	);
	const canSkip = $derived(canSkipItem(list.items.length, Boolean(list.cursor)));

	function preview(item: QueueItem) {
		const [first] = payloadLines(item.mode, item.payload, prefs.locale);
		return first ?? { value: t('Text erased', 'पाठ मेटाइएको'), lang: null };
	}

	const rows = $derived(
		list.items.map((item) => ({
			item,
			line: preview(item)
		}))
	);

	async function advanceAfter(id: string) {
		const step = nextAfterDecide({
			ids: list.items.map((item) => item.id),
			decidedId: id,
			statusFilter: status,
			hasCursor: Boolean(list.cursor)
		});
		if (step.removeDecided) list.remove(id);

		if (step.action === 'select') {
			selected = step.nextId;
		} else if (step.action === 'load_more') {
			const prevLen = list.items.length;
			if (step.removeDecided) selected = null;
			await list.more();
			if (step.removeDecided) {
				selected = list.items[0]?.id ?? null;
			} else if (list.items.length > prevLen) {
				selected = list.items[prevLen].id;
			}
		} else if (step.action === 'empty') {
			selected = null;
		}
	}

	function handleDecided(next: {
		id: string;
		status: SubmissionStatus;
		revision: number;
		decision: Decision;
	}) {
		quickError = null;
		hasAdvanced = true;
		feedback =
			next.decision === 'accept'
				? t('Marked good.', 'ठीक छ भनियो।')
				: next.decision === 'reject'
					? t('Marked not good.', 'ठीक छैन भनियो।')
					: t('Decision saved.', 'निर्णय सुरक्षित भयो।');
		ondecided?.();
		if (status !== '') {
			list.replace(next.id, { status: next.status, revision: next.revision });
		}
		void advanceAfter(next.id);
	}

	async function skipCurrent() {
		const step = nextAfterSkip({
			ids: list.items.map((item) => item.id),
			currentId: selected,
			hasCursor: Boolean(list.cursor)
		});
		if (step.action === 'none') return;
		hasAdvanced = true;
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

	function canQuickDecide(item: QueueItem): boolean {
		// Voice recordings and personal-data reports must be opened first so audio/details are checked.
		if (item.mode === 'voice_prompt' || item.pii) return false;
		const allowed = allowedDecisions(item.status);
		return allowed.includes('accept') && allowed.includes('reject');
	}

	async function quickDecide(item: QueueItem, decision: 'accept' | 'reject') {
		if (quickBusyId) return;
		quickBusyId = item.id;
		quickError = null;
		try {
			const { submission } = await decideSubmission(item.id, {
				decision,
				revision: item.revision,
				reason: decision === 'accept' ? 'Approved by moderator' : 'Rejected by moderator'
			});
			handleDecided({ ...submission, decision });
		} catch (failure) {
			session.noteFailure(failure);
			quickError = failure;
			selected = item.id;
		} finally {
			quickBusyId = null;
		}
	}
</script>

<div class="stack-md">
	<div class="toolbar">
		<div class="filters">
			<ConnectedButtonGroup
				items={statusItems}
				value={status}
				onchange={selectStatusFilter}
				ariaLabel={t('Status filter', 'अवस्था छनोट')}
				size="sm"
				variant="tonal"
				wrap={true}
			/>
			<label class="filter-field">
				<span class="sr-only">{t('Entry type', 'प्रविष्टिको प्रकार')}</span>
				<select
					id="{uid}-mode"
					bind:value={mode}
					onchange={filter}
					aria-label={t('Entry type', 'प्रविष्टिको प्रकार')}
				>
					<option value="">{t('All types', 'सबै प्रकार')}</option>
					{#each MODES as id (id)}
						<option value={id}>{say(prefs.locale, MODE_LABELS[id])}</option>
					{/each}
				</select>
			</label>
		</div>

		<div class="toolbar-status" aria-live="polite">
			{#if feedback}
				<span class="feedback-pill">{feedback}</span>
			{/if}
			{#if list.loaded}
				<span class="count-label">
					{formatNumber(list.items.length, prefs.locale)}{list.cursor ? '+' : ''}
					{t('entries', 'प्रविष्टि')}
				</span>
			{/if}
		</div>
	</div>

	{#if quickError}
		<Notice kind="error">{describeError(quickError, prefs.locale)}</Notice>
	{/if}

	<div class="split">
		<!-- Active review card comes first on phones and right-side on desktop -->
		<section class="review-pane" aria-label={t('Selected entry', 'छानिएको प्रविष्टि')}>
			{#if selected}
				{#key selected}
					<SubmissionReview
						id={selected}
						position={positionLabel}
						showStatus={true}
						inlineMore={true}
						autoFocus={hasAdvanced}
						{canSkip}
						onskip={() => void skipCurrent()}
						ondecided={handleDecided}
					/>
				{/key}
			{:else if list.loaded && list.items.length === 0}
				<div class="empty-card">
					<p>{t('All done. Nothing is waiting.', 'सबै सकियो। अहिले केही बाँकी छैन।')}</p>
				</div>
			{:else}
				<div class="loading-card" role="status" aria-live="polite">
					<ExpressiveLoadingIndicator
						size="md"
						contained={true}
						label={t('Loading list', 'सूची लोड हुँदैछ')}
					/>
					<span>{t('Loading list...', 'सूची लोड हुँदैछ...')}</span>
				</div>
			{/if}
		</section>

		<section class="list-pane" aria-label={t('Entries list', 'प्रविष्टि सूची')}>
			{#if list.loaded && list.items.length === 0}
				<p class="empty-hint">{t('Nothing matches these filters.', 'यी छनोटमा केही छैन।')}</p>
			{/if}
			<ul>
				{#each rows as { item, line } (item.id)}
					<li class={[selected === item.id && 'active']}>
						<button
							type="button"
							class="row-select"
							aria-pressed={selected === item.id}
							onclick={() => (selected = item.id)}
						>
							<span class="text" lang={line.lang ?? undefined}>{line.value}</span>
							<span class="row meta">
								<span>{say(prefs.locale, MODE_LABELS[item.mode])}</span>
								{#if status !== ''}<StatusChip status={item.status} />{/if}
								{#if item.pii}
									<span class="badge badge-crimson">{t('Personal info', 'निजी विवरण')}</span>
								{/if}
								<span>{formatDate(item.createdAt, prefs.locale)}</span>
							</span>
						</button>
						{#if canQuickDecide(item)}
							<div class="row-quick">
								<button
									type="button"
									class="mini-btn mini-approve"
									title={t('Good', 'ठीक छ')}
									aria-label={t('Good', 'ठीक छ')}
									disabled={quickBusyId !== null}
									onclick={() => void quickDecide(item, 'accept')}
								>
									✓
								</button>
								<button
									type="button"
									class="mini-btn mini-reject"
									title={t('Not good', 'ठीक छैन')}
									aria-label={t('Not good', 'ठीक छैन')}
									disabled={quickBusyId !== null}
									onclick={() => void quickDecide(item, 'reject')}
								>
									✕
								</button>
							</div>
						{/if}
					</li>
				{/each}
			</ul>
			<ListFooter {list} />
		</section>
	</div>
</div>

<style>
	.toolbar {
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		justify-content: space-between;
		gap: 0.75rem 1.25rem;
	}

	.filters {
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		gap: 0.65rem;
	}

	.filter-field select {
		min-height: 44px;
		padding: 0.4rem 0.85rem;
		font-size: 0.88rem;
		border-radius: var(--radius-pill);
	}

	.toolbar-status {
		display: flex;
		align-items: center;
		gap: 0.65rem;
	}

	.feedback-pill {
		padding: 0.28rem 0.78rem;
		border-radius: var(--radius-pill);
		background: var(--status-success-bg);
		color: var(--status-success);
		font-size: 0.84rem;
		font-weight: 700;
	}

	.count-label {
		font-size: 0.86rem;
		color: var(--ink-muted);
		font-variant-numeric: tabular-nums;
	}

	.split {
		display: grid;
		grid-template-columns: minmax(0, 1fr);
		gap: 1.5rem;
	}

	.empty-card,
	.loading-card {
		background: var(--surface-container-low);
		border: 1px solid var(--outline-hairline);
		border-radius: var(--radius-2xl);
		padding: 1.75rem;
		color: var(--ink-secondary);
	}

	.loading-card {
		display: flex;
		align-items: center;
		gap: 0.85rem;
		font-weight: 500;
	}

	.empty-card p,
	.empty-hint {
		margin: 0;
		color: var(--ink-muted);
	}

	ul {
		list-style: none;
		margin: 0 0 1rem;
		padding: 0.35rem;
		border-radius: var(--radius-xl);
		background: var(--surface-container-low);
		border: 1px solid var(--outline-hairline);
		display: flex;
		flex-direction: column;
		gap: 0.25rem;
	}

	li {
		display: flex;
		align-items: center;
		gap: 0.4rem;
		border-radius: var(--radius-lg);
		transition: background-color var(--motion-effects-fast);
	}

	li.active {
		background: var(--surface-container-lowest);
		box-shadow: var(--shadow-tonal);
	}

	.row-select {
		flex: 1 1 auto;
		min-width: 0;
		min-height: 48px;
		display: grid;
		gap: 0.25rem;
		padding: 0.78rem 0.85rem;
		border: 0;
		border-radius: var(--radius-lg);
		background: transparent;
		color: var(--ink-primary);
		font-size: 0.92rem;
		text-align: left;
		cursor: pointer;
	}

	@media (hover: hover) and (pointer: fine) {
		li:not(.active):hover {
			background: var(--surface-container);
		}
	}

	.row-select:focus-visible {
		outline-offset: -2px;
	}

	.row-quick {
		display: flex;
		align-items: center;
		gap: 0.35rem;
		padding-right: 0.5rem;
		flex-shrink: 0;
	}

	.mini-btn {
		width: 48px;
		height: 48px;
		border-radius: var(--radius-pill);
		border: 1px solid transparent;
		font-size: 1rem;
		font-weight: 700;
		cursor: pointer;
		display: grid;
		place-items: center;
		touch-action: manipulation;
		transition:
			background-color var(--motion-effects-fast),
			color var(--motion-effects-fast);
	}

	.mini-approve {
		background: var(--status-success-bg);
		color: var(--status-success);
	}

	@media (hover: hover) and (pointer: fine) {
		.mini-approve:hover:not(:disabled) {
			background: var(--status-success);
			color: var(--surface-canvas);
		}
	}

	.mini-reject {
		background: var(--primary-container);
		color: var(--on-primary-container);
	}

	@media (hover: hover) and (pointer: fine) {
		.mini-reject:hover:not(:disabled) {
			background: var(--accent-primary);
			color: var(--ink-on-accent);
		}
	}

	.text {
		font-size: 0.98rem;
		font-weight: 600;
		line-height: 1.5;
		overflow-wrap: anywhere;
	}

	.row {
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		gap: 0.2rem 0.65rem;
	}

	.meta {
		color: var(--ink-muted);
		font-size: 0.82rem;
	}

	@media (min-width: 64rem) {
		.split {
			grid-template-columns: minmax(0, 5fr) minmax(0, 7fr);
			align-items: start;
		}

		.list-pane {
			order: 1;
		}

		.review-pane {
			order: 2;
			position: sticky;
			top: calc(var(--nav-h) + 1rem);
		}
	}

	@media (prefers-reduced-motion: reduce) {
		li,
		.mini-btn {
			transition: none;
		}
	}
</style>
