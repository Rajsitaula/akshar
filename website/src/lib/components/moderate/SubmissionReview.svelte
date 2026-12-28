<script lang="ts">
	import { onDestroy, onMount } from 'svelte';
	import { decideSubmission, getModerationItem, getModeratorAudio, type SubmissionStatus } from '$lib/client/api';
	import {
		allowedDecisions,
		describeError,
		formatDate,
		formatNumber,
		isCode,
		MODE_LABELS,
		say,
		STATUS_LABELS,
		type Bilingual,
		type Decision,
		type ModerationDetail
	} from '$lib/client/account';
	import { session } from '$lib/client/session.svelte';
	import { pickText } from '$lib/i18n';
	import { usePreferences } from '$lib/preferences.svelte';
	import EntryText from '$lib/components/account/EntryText.svelte';
	import Notice from '$lib/components/account/Notice.svelte';
	import StatusChip from '$lib/components/account/StatusChip.svelte';
	import { ExpressiveLoadingIndicator, FloatingToolbar } from '$lib/components/m3e';

	interface Props {
		id: string;
		position?: string;
		canSkip?: boolean;
		onskip?: () => void;
		ondecided: (next: { id: string; status: SubmissionStatus; revision: number; decision: Decision }) => void;
	}

	let { id, position = '', canSkip = false, onskip, ondecided }: Props = $props();
	const prefs = usePreferences();
	const uid = $props.id();
	const t = (en: string, ne: string) => pickText(prefs.locale, en, ne);

	let detail = $state.raw<ModerationDetail | null>(null);
	let error = $state.raw<unknown>(null);
	let reason = $state('');
	let busy = $state(false);
	let audioUrl = $state<string | null>(null);
	let gone = false;

	const DEFAULT_REASONS: Record<Decision, string> = {
		accept: 'Approved by moderator',
		reject: 'Rejected by moderator',
		release: 'Released back to queue',
		reopen: 'Reopened for fresh review'
	};

	const QUICK_REJECT_REASONS: Array<{ label: Bilingual; reason: string; voiceOnly?: boolean }> = [
		{ label: ['Wrong / inaccurate', 'गलत वा अशुद्ध'], reason: 'Incorrect or inaccurate Nepali submission' },
		{ label: ['Unclear audio', 'अस्पष्ट आवाज'], reason: 'Audio is unclear, noisy, or cut off', voiceOnly: true },
		{ label: ['Spam / nonsense', 'स्प्याम / अर्थहीन'], reason: 'Spam or nonsensical content' },
		{ label: ['Personal info', 'व्यक्तिगत विवरण'], reason: 'Contains personal or private information (PII)' },
		{ label: ['Wrong language', 'गलत भाषा'], reason: 'Does not match the requested language or prompt' }
	];

	const ACTORS: Record<string, Bilingual> = {
		system: ['Automatic check', 'स्वचालित जाँच'],
		community: ['Community review', 'सामुदायिक समीक्षा'],
		moderator: ['Moderator', 'मोडरेटर'],
		user: ['Author', 'योगदानकर्ता']
	};
	const VERDICTS: Record<string, Bilingual> = {
		agree: ['Agree', 'सहमत'],
		disagree: ['Disagree', 'असहमत'],
		unsure: ['Unsure', 'निश्चित छैन']
	};
	const REPORTS: Record<string, Bilingual> = {
		spam: ['Spam', 'स्प्याम'],
		pii: ['Personal data', 'व्यक्तिगत विवरण'],
		abusive: ['Abusive', 'अपमानजनक'],
		wrong_language: ['Wrong language', 'गलत भाषा'],
		copyright: ['Copyright', 'प्रतिलिपि अधिकार'],
		other: ['Other', 'अन्य']
	};
	const label = (labels: Record<string, Bilingual>, key: string) =>
		Object.hasOwn(labels, key) ? say(prefs.locale, labels[key]) : key;

	const item = $derived(detail?.submission);
	const own = $derived(item?.authorUserId != null && item.authorUserId === session.user?.id);
	const decisions = $derived(item ? allowedDecisions(item.status) : []);
	const canAccept = $derived(decisions.includes('accept'));
	const canReject = $derived(decisions.includes('reject'));
	const secondaryDecisions = $derived(decisions.filter((d) => d !== 'accept' && d !== 'reject'));
	const recordingId = $derived(typeof item?.payload?.recordingId === 'string' ? item.payload.recordingId : null);
	const isVoice = $derived(item?.mode === 'voice_prompt' || recordingId !== null);
	const hasUrgentContext = $derived(
		Boolean(detail && (detail.appeals.length > 0 || detail.reports.some((r) => !r.resolvedAt)))
	);

	async function load() {
		try {
			const next = (await getModerationItem(id)) as unknown as ModerationDetail;
			if (!gone) detail = next;
		} catch (failure) {
			error = failure;
			session.noteFailure(failure);
		}
	}
	onMount(load);
	onDestroy(() => {
		gone = true;
		if (audioUrl) URL.revokeObjectURL(audioUrl);
	});

	async function decide(decision: Decision, overrideReason?: string) {
		if (!item || busy) return;
		busy = true;
		error = null;
		const custom = reason.trim();
		const finalReason =
			overrideReason ??
			([...custom].length >= 3 ? custom : DEFAULT_REASONS[decision]);
		try {
			const { submission } = await decideSubmission(id, {
				decision,
				revision: item.revision,
				reason: finalReason
			});
			reason = '';
			ondecided({ ...submission, decision });
			if (!gone && submission.id === id) {
				await load();
			}
		} catch (failure) {
			session.noteFailure(failure);
			if (isCode(failure, 'stale_revision') || isCode(failure, 'state_conflict')) await load();
			error = failure;
		} finally {
			busy = false;
		}
	}

	async function listen(recording: string) {
		busy = true;
		error = null;
		try {
			const url = URL.createObjectURL(await getModeratorAudio(recording));
			if (gone) URL.revokeObjectURL(url);
			else audioUrl = url;
		} catch (failure) {
			error = failure;
			session.noteFailure(failure);
		} finally {
			busy = false;
		}
	}

	function handleKeydown(event: KeyboardEvent) {
		if (busy || own || !item || event.metaKey || event.ctrlKey || event.altKey) return;
		const target = event.target as HTMLElement | null;
		if (target && (target.tagName === 'INPUT' || target.tagName === 'TEXTAREA' || target.tagName === 'SELECT' || target.isContentEditable)) {
			return;
		}
		const key = event.key.toLowerCase();
		if (key === 'a' && canAccept) {
			event.preventDefault();
			void decide('accept');
		} else if (key === 'r' && canReject) {
			event.preventDefault();
			void decide('reject');
		} else if (key === 's' && canSkip && onskip) {
			event.preventDefault();
			onskip();
		}
	}
</script>

<svelte:window onkeydown={handleKeydown} />

<div class="review card stack-md">
	{#if item && detail}
		<div class="head">
			<div class="head-left">
				<span class="mode-pill">{say(prefs.locale, MODE_LABELS[item.mode])}</span>
				<StatusChip status={item.status} />
				{#if detail.reports.some((r) => !r.resolvedAt && r.reason === 'pii')}
					<span class="badge badge-crimson">{t('Personal data report', 'व्यक्तिगत विवरण उजुरी')}</span>
				{/if}
			</div>
			{#if position}
				<span class="position">{position}</span>
			{/if}
		</div>

		<div class="entry-stage">
			<EntryText mode={item.mode} payload={item.payload} />
		</div>

		{#if recordingId}
			<div class="audio-box">
				{#if audioUrl}
					<!-- svelte-ignore a11y_media_has_caption -->
					<audio controls autoplay src={audioUrl}></audio>
				{:else}
					<button type="button" class="btn btn-outline" disabled={busy} onclick={() => listen(recordingId)}>
						▶ {t('Play recording', 'रेकर्ड सुन्नुहोस्')}
					</button>
				{/if}
				<p class="small">
					{t(
						'Playback is logged. Reject if you hear another person or private info.',
						'सुनेको अभिलेख रहन्छ। अर्को व्यक्ति वा निजी कुरा सुनिए अस्वीकार गर्नुहोस्।'
					)}
				</p>
			</div>
		{/if}

		{#if error}<Notice kind="error">{describeError(error, prefs.locale)}</Notice>{/if}

		{#if own}
			<Notice>
				{t('This is your own entry — another moderator must review it.', 'यो तपाईंकै प्रविष्टि हो — अर्को मोडरेटरले समीक्षा गर्नुपर्छ।')}
			</Notice>
			{#if canSkip && onskip}
				<button type="button" class="btn btn-outline self-start" onclick={onskip}>
					{t('Next entry →', 'अर्को प्रविष्टि →')}
				</button>
			{/if}
		{:else if decisions.length === 0}
			<p class="small">
				{t(
					`Already finalized (${STATUS_LABELS[item.status][0]}).`,
					`पहिले नै टुङ्गिसकेको (${STATUS_LABELS[item.status][1]})।`
				)}
			</p>
		{:else}
			<div class="quick-actions">
				<FloatingToolbar
					variant="standard"
					ariaLabel={t('Quick moderation decision', 'छिटो मोडरेसन निर्णय')}
				>
					{#if canAccept}
						<button
							type="button"
							class="btn btn-approve"
							disabled={busy}
							onclick={() => decide('accept')}
						>
							✓ {t('Approve', 'स्वीकार')}
							<kbd class="shortcut">A</kbd>
						</button>
					{/if}
					{#if canReject}
						<button
							type="button"
							class="btn btn-reject"
							disabled={busy}
							onclick={() => decide('reject')}
						>
							✕ {t('Reject', 'अस्वीकार')}
							<kbd class="shortcut">R</kbd>
						</button>
					{/if}
					{#if canSkip && onskip}
						<button type="button" class="btn btn-ghost btn-sm" disabled={busy} onclick={onskip}>
							{t('Skip', 'छोड्नुहोस्')}
							<kbd class="shortcut">S</kbd>
						</button>
					{/if}
					{#if busy}
						<ExpressiveLoadingIndicator size="sm" label={t('Saving decision', 'निर्णय सुरक्षित हुँदैछ')} />
					{/if}
				</FloatingToolbar>

				{#if canReject}
					<div class="reject-chips" role="group" aria-label={t('One-tap reject reason', 'एक क्लिक अस्वीकार कारण')}>
						<span class="chips-label">{t('Quick reject:', 'छिटो अस्वीकार:')}</span>
						{#each QUICK_REJECT_REASONS.filter((r) => !r.voiceOnly || isVoice) as preset (preset.reason)}
							<button
								type="button"
								class="chip-btn"
								disabled={busy}
								onclick={() => decide('reject', preset.reason)}
							>
								{say(prefs.locale, preset.label)}
							</button>
						{/each}
					</div>
				{/if}

				<div class="note-row">
					<label for="{uid}-reason" class="sr-only">{t('Optional note for author', 'योगदानकर्ताका लागि ऐच्छिक टिप्पणी')}</label>
					<input
						id="{uid}-reason"
						type="text"
						maxlength="600"
						placeholder={t('Optional note (not required to approve or reject)…', 'ऐच्छिक टिप्पणी (स्वीकार वा अस्वीकार गर्न अनिवार्य छैन)…')}
						bind:value={reason}
					/>
					{#each secondaryDecisions as decision (decision)}
						<button
							type="button"
							class="btn btn-outline btn-sm"
							disabled={busy}
							onclick={() => decide(decision)}
						>
							{decision === 'release' ? t('Release', 'छोड्नुहोस्') : t('Reopen', 'फेरि खोल्नुहोस्')}
						</button>
					{/each}
				</div>
			</div>
		{/if}

		<!-- Technical metadata, reports, reviews and full audit trail tucked cleanly below -->
		<details class="extra-details" open={hasUrgentContext}>
			<summary>
				{t('Details & history', 'विवरण र इतिहास')}
				({formatNumber(detail.reviews.length, prefs.locale)} {t('reviews', 'समीक्षा')} ·
				{formatNumber(detail.reports.length, prefs.locale)} {t('reports', 'उजुरी')} ·
				{formatNumber(detail.events.length, prefs.locale)} {t('events', 'घटना')})
			</summary>

			<div class="details-body stack-md">
				{#if detail.appeals.length > 0}
					<section>
						<h3>{t('Appeal', 'पुनरावेदन')}</h3>
						<ul class="log">
							{#each detail.appeals as appeal, i (i)}
								<li>
									<span>{appeal.statement ?? t('No statement', 'कुनै भनाइ छैन')}</span>
									<span class="small">
										{formatDate(appeal.createdAt, prefs.locale, true)}
										{#if appeal.outcome}
											{appeal.outcome === 'overturned'
												? t('Decision overturned', 'निर्णय उल्टियो')
												: t('Decision upheld', 'निर्णय कायम')}
										{/if}
									</span>
								</li>
							{/each}
						</ul>
					</section>
				{/if}

				{#if detail.reports.length > 0}
					<section>
						<h3>{t('Reports', 'उजुरी')}</h3>
						<ul class="log">
							{#each detail.reports as report, i (i)}
								<li>
									<span><strong>{label(REPORTS, report.reason)}</strong> {report.details ?? ''}</span>
									<span class="small">
										{formatDate(report.createdAt, prefs.locale, true)}
										{report.resolvedAt ? t('Resolved', 'टुङ्गियो') : t('Open', 'बाँकी')}
									</span>
								</li>
							{/each}
						</ul>
					</section>
				{/if}

				{#if detail.reviews.length > 0}
					<section>
						<h3>{t('Community reviews', 'सामुदायिक समीक्षा')}</h3>
						<ul class="log">
							{#each detail.reviews as review, i (i)}
								<li>
									<span><strong>{label(VERDICTS, review.verdict)}</strong> {review.comment ?? ''}</span>
									<span class="small">
										{review.signedIn ? t('signed in', 'साइन इन') : t('anonymous', 'बेनामी')},
										{formatDate(review.createdAt, prefs.locale, true)}
									</span>
								</li>
							{/each}
						</ul>
					</section>
				{/if}

				<dl class="facts">
					<div><dt>{t('Sent', 'पठाइएको')}</dt><dd>{formatDate(item.createdAt, prefs.locale, true)}</dd></div>
					<div>
						<dt>{t('Author', 'योगदानकर्ता')}</dt>
						<dd>{item.authorUserId ? t('Signed in', 'साइन इन') : t('Anonymous', 'बेनामी')}</dd>
					</div>
					<div><dt>{t('Revision', 'संशोधन')}</dt><dd>{formatNumber(item.revision, prefs.locale)}</dd></div>
					<div><dt>{t('Source', 'स्रोत')}</dt><dd>{item.sourceId}</dd></div>
					{#if item.engineVersion}<div><dt>{t('Engine', 'इन्जिन')}</dt><dd>{item.engineVersion}</dd></div>{/if}
					{#if item.datasetVersion}<div><dt>{t('Dataset', 'सङ्ग्रह')}</dt><dd>{item.datasetVersion}</dd></div>{/if}
					<div class="wide"><dt>ID</dt><dd><code>{item.id}</code></dd></div>
				</dl>

				<section>
					<h3>{t('Audit trail', 'पूरा अभिलेख')}</h3>
					<ol class="log">
						{#each detail.events as event, i (i)}
							<li>
								<span>
									<strong>{label(ACTORS, event.actorKind)}</strong>
									{event.from
										? t(
												`changed ${STATUS_LABELS[event.from][0]} to ${STATUS_LABELS[event.to][0]}`,
												`${STATUS_LABELS[event.from][1]} बाट ${STATUS_LABELS[event.to][1]}`
											)
										: say(prefs.locale, STATUS_LABELS[event.to])}
								</span>
								{#if event.reason}<span>{event.reason}</span>{/if}
								<span class="small">{formatDate(event.createdAt, prefs.locale, true)}</span>
							</li>
						{/each}
					</ol>
				</section>
			</div>
		</details>
	{:else if error}
		<Notice kind="error">{describeError(error, prefs.locale)}</Notice>
	{:else}
		<div class="loading-row" role="status" aria-live="polite">
			<ExpressiveLoadingIndicator
				size="md"
				contained={true}
				label={t('Loading entry', 'प्रविष्टि लोड हुँदैछ')}
			/>
			<span>{t('Loading entry…', 'प्रविष्टि लोड हुँदैछ…')}</span>
		</div>
	{/if}
</div>

<style>
	.review {
		background: var(--surface-container-low);
		border: 1px solid var(--outline-hairline);
		border-radius: var(--radius-2xl);
		box-shadow: none;
		padding: clamp(1.2rem, 2.5vw, 1.6rem);
	}

	.loading-row {
		display: flex;
		align-items: center;
		gap: 0.85rem;
		padding: 1rem 0.25rem;
		color: var(--ink-secondary);
		font-weight: 500;
	}

	.head {
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		justify-content: space-between;
		gap: 0.5rem 0.75rem;
	}

	.head-left {
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		gap: 0.5rem;
	}

	.mode-pill {
		font-weight: 700;
		font-size: 0.92rem;
		color: var(--ink-primary);
	}

	.position {
		font-size: var(--type-meta);
		color: var(--ink-muted);
		font-variant-numeric: tabular-nums;
	}

	.entry-stage {
		padding: 1.15rem 1.25rem;
		border-radius: var(--radius-xl);
		background: var(--surface-container-lowest);
		box-shadow: var(--shadow-tonal);
	}

	.audio-box {
		display: flex;
		flex-direction: column;
		align-items: flex-start;
		gap: 0.5rem;
	}

	audio {
		width: 100%;
	}

	.quick-actions {
		display: flex;
		flex-direction: column;
		align-items: flex-start;
		gap: 0.85rem;
	}

	.btn-approve,
	.btn-reject {
		min-height: 44px;
		padding-inline: 1.15rem;
		font-size: 0.95rem;
		font-weight: 700;
		gap: 0.45rem;
	}

	.btn-approve {
		background: var(--status-success);
		color: var(--surface-canvas);
		border: 1px solid transparent;
	}

	.btn-approve:hover:not(:disabled) {
		opacity: 0.92;
	}

	.btn-reject {
		background: var(--status-danger-bg);
		color: var(--status-danger);
		border: 1px solid transparent;
	}

	@media (hover: hover) and (pointer: fine) {
		.btn-reject:hover:not(:disabled) {
			background: var(--status-danger);
			color: var(--ink-on-accent);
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

	@media (pointer: coarse) {
		.shortcut {
			display: none;
		}
	}

	.reject-chips {
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		gap: 0.42rem;
	}

	.chips-label {
		font-size: var(--type-meta);
		color: var(--ink-muted);
		margin-right: 0.15rem;
	}

	.chip-btn {
		min-height: 36px;
		padding: 0.35rem 0.78rem;
		border-radius: var(--radius-pill);
		border: 1px solid transparent;
		background: var(--surface-container-high);
		color: var(--ink-secondary);
		font-size: 0.82rem;
		font-weight: 600;
		cursor: pointer;
		touch-action: manipulation;
		transition:
			background-color var(--motion-effects-fast),
			color var(--motion-effects-fast);
	}

	@media (hover: hover) and (pointer: fine) {
		.chip-btn:hover:not(:disabled) {
			background: var(--primary-container);
			color: var(--on-primary-container);
		}
	}

	.note-row {
		width: 100%;
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		gap: 0.5rem;
	}

	.note-row input {
		flex: 1 1 14rem;
		min-height: 40px;
		font-size: 0.9rem;
	}

	.extra-details {
		border-top: 1px solid var(--outline-hairline);
		padding-top: 0.75rem;
		font-size: 0.88rem;
		color: var(--ink-muted);
	}

	.extra-details summary {
		cursor: pointer;
		font-weight: 600;
		color: var(--ink-secondary);
		padding: 0.2rem 0;
	}

	.details-body {
		padding-top: 0.85rem;
	}

	h3 {
		margin: 0 0 0.35rem;
		font-size: 0.95rem;
		font-weight: 700;
		color: var(--ink-primary);
	}

	p {
		margin: 0;
	}

	.small {
		color: var(--ink-muted);
		font-size: 0.85rem;
	}

	.facts {
		margin: 0;
		display: grid;
		grid-template-columns: repeat(auto-fit, minmax(min(8rem, 100%), 1fr));
		gap: 0.45rem 0.9rem;
		font-size: 0.86rem;
	}

	.facts .wide {
		grid-column: 1 / -1;
	}

	dt {
		color: var(--ink-muted);
		font-size: 0.78rem;
	}

	dd {
		margin: 0;
		color: var(--ink-primary);
	}

	code {
		overflow-wrap: anywhere;
	}

	.log {
		list-style: none;
		margin: 0;
		padding: 0;
	}

	.log li {
		display: grid;
		gap: 0.15rem;
		padding: 0.55rem 0;
		border-top: 1px solid var(--outline-hairline);
		font-size: 0.88rem;
		overflow-wrap: anywhere;
		color: var(--ink-primary);
	}

	.self-start {
		align-self: flex-start;
	}
</style>
