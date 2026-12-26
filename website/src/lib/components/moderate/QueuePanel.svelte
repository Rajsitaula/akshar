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
	import SubmissionReview from './SubmissionReview.svelte';

	const prefs = usePreferences();
	const uid = $props.id();
	const t = (en: string, ne: string) => pickText(prefs.locale, en, ne);

	let mode = $state<Mode | ''>('');
	let status = $state<SubmissionStatus | ''>('');
	let selected = $state<string | null>(null);
	let feedback = $state('');
	let quickError = $state.raw<unknown>(null);
	let quickBusyId = $state<string | null>(null);
	const list = new PagedList<QueueItem>((cursor) => getModerationQueue({ mode, status, cursor }));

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
		void reloadAndPickFirst();
	}

	const selectedIndex = $derived(selected ? list.items.findIndex((i) => i.id === selected) : -1);
	const positionLabel = $derived(
		selectedIndex >= 0
			? `${formatNumber(selectedIndex + 1, prefs.locale)} / ${formatNumber(list.items.length, prefs.locale)}${list.cursor ? '+' : ''}`
			: ''
	);

	function preview(item: QueueItem) {
		const [first] = payloadLines(item.mode, item.payload, prefs.locale);
		return first ?? { value: t('Text erased', 'पाठ मेटाइएको'), lang: null };
	}

	function advanceAfter(id: string) {
		const idx = list.items.findIndex((item) => item.id === id);
		if (status === '') {
			// Default queue ("Needs a decision"): remove the decided item and auto-advance to the next.
			list.remove(id);
			if (list.items.length > 0) {
				const nextIdx = Math.min(Math.max(idx, 0), list.items.length - 1);
				selected = list.items[nextIdx].id;
			} else if (list.cursor) {
				selected = null;
				void list.more().then(() => {
					if (list.items.length > 0) selected = list.items[0].id;
				});
			} else {
				selected = null;
			}
		} else if (idx >= 0 && idx + 1 < list.items.length) {
			selected = list.items[idx + 1].id;
		}
	}

	function handleDecided(next: { id: string; status: SubmissionStatus; revision: number; decision: Decision }) {
		quickError = null;
		feedback =
			next.decision === 'accept'
				? t('✓ Approved.', '✓ स्वीकार भयो।')
				: next.decision === 'reject'
					? t('✕ Rejected.', '✕ अस्वीकार भयो।')
					: t('Decision saved.', 'निर्णय सुरक्षित भयो।');
		if (status !== '') {
			list.replace(next.id, { status: next.status, revision: next.revision });
		} else {
			advanceAfter(next.id);
		}
	}

	function skipCurrent() {
		if (list.items.length < 2) return;
		const nextIdx = selectedIndex >= 0 ? (selectedIndex + 1) % list.items.length : 0;
		selected = list.items[nextIdx].id;
	}

	function canQuickDecide(item: QueueItem): boolean {
		// Voice recordings and PII reports should be opened first so audio/details are checked.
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
			<label class="filter-field">
				<span class="sr-only">{t('Task type', 'कार्यको प्रकार')}</span>
				<select id="{uid}-mode" bind:value={mode} onchange={filter} aria-label={t('Task type', 'कार्यको प्रकार')}>
					<option value="">{t('All types', 'सबै प्रकार')}</option>
					{#each MODES as id (id)}<option value={id}>{say(prefs.locale, MODE_LABELS[id])}</option>{/each}
				</select>
			</label>
			<label class="filter-field">
				<span class="sr-only">{t('Status', 'अवस्था')}</span>
				<select id="{uid}-status" bind:value={status} onchange={filter} aria-label={t('Status', 'अवस्था')}>
					<option value="">{t('Needs a decision', 'निर्णय गर्न बाँकी')}</option>
					{#each STATUSES as id (id)}<option value={id}>{say(prefs.locale, STATUS_LABELS[id])}</option>{/each}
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
					{t('in queue', 'लाममा')}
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
						canSkip={list.items.length > 1}
						onskip={skipCurrent}
						ondecided={handleDecided}
					/>
				{/key}
			{:else if list.loaded && list.items.length === 0}
				<div class="card empty-card">
					<p>{t('All caught up! Nothing waiting here.', 'सबै समीक्षा सकियो! यहाँ केही बाँकी छैन।')}</p>
				</div>
			{:else}
				<p>{t('Loading queue…', 'लाम लोड हुँदैछ…')}</p>
			{/if}
		</section>

		<section class="queue-pane" aria-label={t('Queue', 'लाम')}>
			{#if list.loaded && list.items.length === 0}
				<p class="empty-hint">{t('Nothing matches these filters.', 'यी छनोटमा केही छैन।')}</p>
			{/if}
			<ul>
				{#each list.items as item (item.id)}
					{@const line = preview(item)}
					<li class:active={selected === item.id}>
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
								{#if item.pii}<span class="badge badge-crimson">{t('PII', 'निजी विवरण')}</span>{/if}
								<span>{formatDate(item.createdAt, prefs.locale)}</span>
							</span>
						</button>
						{#if canQuickDecide(item)}
							<div class="row-quick">
								<button
									type="button"
									class="mini-btn mini-approve"
									title={t('Approve', 'स्वीकार')}
									aria-label={t('Approve', 'स्वीकार')}
									disabled={quickBusyId !== null}
									onclick={() => quickDecide(item, 'accept')}
								>
									✓
								</button>
								<button
									type="button"
									class="mini-btn mini-reject"
									title={t('Reject', 'अस्वीकार')}
									aria-label={t('Reject', 'अस्वीकार')}
									disabled={quickBusyId !== null}
									onclick={() => quickDecide(item, 'reject')}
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
		gap: 0.6rem;
	}

	.filter-field select {
		min-height: 40px;
		font-size: 0.9rem;
	}

	.toolbar-status {
		display: flex;
		align-items: center;
		gap: 0.65rem;
	}

	.feedback-pill {
		padding: 0.22rem 0.65rem;
		border-radius: 999px;
		background: color-mix(in srgb, var(--status-success, #1f6f43) 12%, transparent);
		color: var(--status-success, #1f6f43);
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

	.empty-card {
		padding: 2rem;
		text-align: center;
		color: var(--ink-secondary);
	}

	.empty-card p,
	.empty-hint {
		margin: 0;
		color: var(--ink-muted);
	}

	ul {
		list-style: none;
		margin: 0 0 1rem;
		padding: 0;
		border-bottom: 1px solid var(--border-subtle);
	}

	li {
		display: flex;
		align-items: center;
		gap: 0.4rem;
		border-top: 1px solid var(--border-subtle);
	}

	li.active {
		background: var(--surface-subtle);
		box-shadow: inset 3px 0 0 var(--accent-primary);
	}

	.row-select {
		flex: 1 1 auto;
		min-width: 0;
		display: grid;
		gap: 0.25rem;
		padding: 0.75rem 0.65rem;
		border: 0;
		background: transparent;
		color: var(--ink-primary);
		font-size: 0.92rem;
		text-align: left;
		cursor: pointer;
	}

	.row-select:hover {
		background: var(--surface-subtle);
	}

	.row-select:focus-visible {
		outline-offset: -2px;
	}

	.row-quick {
		display: flex;
		align-items: center;
		gap: 0.3rem;
		padding-right: 0.5rem;
		flex-shrink: 0;
	}

	.mini-btn {
		width: 34px;
		height: 34px;
		border-radius: var(--radius-sm, 6px);
		border: 1px solid var(--border-subtle);
		background: transparent;
		font-size: 0.92rem;
		font-weight: 700;
		cursor: pointer;
		display: grid;
		place-items: center;
	}

	.mini-approve {
		color: var(--status-success, #1f6f43);
	}

	.mini-approve:hover:not(:disabled) {
		background: var(--status-success, #1f6f43);
		border-color: var(--status-success, #1f6f43);
		color: #fff;
	}

	.mini-reject {
		color: var(--status-danger, #c8102e);
	}

	.mini-reject:hover:not(:disabled) {
		background: var(--status-danger, #c8102e);
		border-color: var(--status-danger, #c8102e);
		color: #fff;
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

		.queue-pane {
			order: 1;
		}

		.review-pane {
			order: 2;
			position: sticky;
			top: 1.25rem;
		}
	}
</style>
