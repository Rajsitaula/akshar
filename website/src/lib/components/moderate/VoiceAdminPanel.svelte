<!--
  Voice Administration & Moderation Dashboard (/moderate -> Voice Dashboard tab).
  Visible to Moderators and Admins (admin-only export builder & user restriction controls gated by session.isAdmin).
  Exposes all 14 §11 analytics metrics, filterable recording queue with bulk actions, audited audio inspection
  with ASR/WER/CER/quality/moderation/votes/append-only transcript editor/lifecycle timeline, and speaker-disjoint
  dataset export builder (JSONL, TSV, Hugging Face metadata.jsonl, Manifest SHA-256).
-->
<script lang="ts">
	import { onDestroy, onMount, tick } from 'svelte';
	import {
		bulkAdminVoiceAction,
		createVoiceExport,
		editAdminVoiceTranscript,
		getAdminVoiceRecording,
		getModeratorAudio,
		getVoiceAdminAnalytics,
		listAdminVoiceRecordings,
		listVoiceExports,
		reevaluateVoiceUser,
		setAdminVoiceState,
		voiceExportDownloadUrl,
		type VoiceAdminAnalytics,
		type VoiceAdminRecordingDetail,
		type VoiceAdminRecordingSummary,
		type VoiceConfidenceTier,
		type VoiceExportSummary,
		type VoiceLifecycleState,
		type VoiceRecordingMode
	} from '$lib/client/api';
	import { describeError, formatDate, formatNumber } from '$lib/client/account';
	import { session } from '$lib/client/session.svelte';
	import DevanagariHelperStrip from '$lib/components/DevanagariHelperStrip.svelte';
	import Notice from '$lib/components/account/Notice.svelte';
	import {
		ConnectedButtonGroup,
		ExpressiveLoadingIndicator,
		ExpressiveToggle,
		FloatingToolbar,
		type ConnectedButtonItem
	} from '$lib/components/m3e';
	import { insertTextAtCursor } from '$lib/formHelpers';
	import { pickText } from '$lib/i18n';
	import { usePreferences } from '$lib/preferences.svelte';

	const prefs = usePreferences();
	const uid = $props.id();
	const t = (en: string, ne: string) => pickText(prefs.locale, en, ne);
	const num = (v: number) => formatNumber(v, prefs.locale);

	const LIFECYCLE_STATES: readonly VoiceLifecycleState[] = [
		'RAW',
		'PROCESSING',
		'PENDING_VERIFICATION',
		'NEEDS_ADDITIONAL_REVIEW',
		'TRANSCRIPT_CORRECTION_REQUIRED',
		'QUARANTINED',
		'HUMAN_VERIFIED',
		'REJECTED',
		'TRAINING_APPROVED',
		'EVALUATION_RESERVED',
		'WITHDRAWN'
	];

	const CONFIDENCE_TIERS: readonly VoiceConfidenceTier[] = [
		'high_confidence',
		'normal',
		'priority_review',
		'suspicious',
		'asr_unavailable'
	];

	const PROVINCES = [
		'koshi',
		'madhesh',
		'bagmati',
		'gandaki',
		'lumbini',
		'karnali',
		'sudurpashchim',
		'diaspora'
	] as const;

	// Analytics state
	let analytics = $state<VoiceAdminAnalytics | null>(null);
	let analyticsLoading = $state(true);
	let analyticsError = $state.raw<unknown>(null);

	// Recordings queue state
	let filterState = $state<VoiceLifecycleState | ''>('');
	let filterMode = $state<VoiceRecordingMode | ''>('');
	let filterTier = $state<VoiceConfidenceTier | ''>('');
	let filterFlagged = $state<'true' | 'false' | ''>('');
	let filterEscalated = $state<'true' | 'false' | ''>('');
	let filterProvince = $state('');

	const modeFilterItems = $derived<ConnectedButtonItem[]>([
		{ id: '', label: t('All modes', 'सबै विधा'), lang: prefs.locale },
		{ id: 'read_aloud', label: t('Read aloud', 'पढेर रेकर्ड'), lang: prefs.locale },
		{ id: 'natural_speech', label: t('Natural speech', 'स्वाभाविक बोली'), lang: prefs.locale }
	]);

	const flagFilterItems = $derived<ConnectedButtonItem[]>([
		{ id: '', label: t('Any flag', 'सबै'), lang: prefs.locale },
		{ id: 'true', label: t('Flagged', 'चिह्नित'), lang: prefs.locale },
		{ id: 'false', label: t('Clean', 'सफा'), lang: prefs.locale }
	]);

	let recordings = $state<VoiceAdminRecordingSummary[]>([]);
	let nextCursor = $state<string | null>(null);
	let queueLoading = $state(true);
	let queueError = $state.raw<unknown>(null);

	// Bulk selection
	let checkedIds = $state<string[]>([]);
	let bulkReason = $state('');
	let bulkBusy = $state(false);
	let actionFeedback = $state('');
	let actionError = $state.raw<unknown>(null);

	// Selected recording detail
	let selectedId = $state<string | null>(null);
	let detail = $state<VoiceAdminRecordingDetail | null>(null);
	let detailLoading = $state(false);
	let detailError = $state.raw<unknown>(null);
	let audioUrl = $state<string | null>(null);
	let audioBusy = $state(false);

	let stateReason = $state('');
	let stateOverride = $state(false);
	let stateBusy = $state(false);
	let editTranscriptText = $state('');
	let editTranscriptNotes = $state('');
	let editTranscriptEl = $state<HTMLTextAreaElement | null>(null);
	let transcriptBusy = $state(false);

	// User re-evaluation
	let reevalBusyId = $state<string | null>(null);

	// Exports (Admin)
	let exportsList = $state<VoiceExportSummary[]>([]);
	let exportsLoading = $state(false);
	let exportName = $state('akshar-nepali-voice');
	let exportDatasetVersion = $state('ne-voice-2026.1');
	let exportPublicOnly = $state(false);
	let exportIncludeEval = $state(false);
	let exportBusy = $state(false);
	let exportError = $state.raw<unknown>(null);
	let exportCreated = $state<VoiceExportSummary | null>(null);

	let detailSeq = 0;

	function formatDuration(ms: number | null | undefined): string {
		if (!ms || ms <= 0) return '0:00';
		const totalSec = Math.round(ms / 1000);
		const hours = Math.floor(totalSec / 3600);
		const mins = Math.floor((totalSec % 3600) / 60);
		const secs = totalSec % 60;
		const pad = (n: number) => String(n).padStart(2, '0');
		if (hours > 0) return `${hours}h ${pad(mins)}m`;
		return `${mins}:${pad(secs)}`;
	}

	function pct(ratio: number | null | undefined): string {
		if (ratio === null || ratio === undefined || !Number.isFinite(ratio)) return '—';
		const val = ratio <= 1 ? ratio * 100 : ratio;
		return `${val.toFixed(1)}%`;
	}

	function revokeDetailAudio() {
		if (audioUrl) {
			URL.revokeObjectURL(audioUrl);
			audioUrl = null;
		}
	}

	onDestroy(revokeDetailAudio);

	async function loadAnalytics() {
		analyticsLoading = true;
		analyticsError = null;
		try {
			analytics = await getVoiceAdminAnalytics();
		} catch (error) {
			analyticsError = error;
			session.noteFailure(error);
		} finally {
			analyticsLoading = false;
		}
	}

	async function loadQueue(cursor?: string) {
		queueLoading = true;
		queueError = null;
		try {
			const page = await listAdminVoiceRecordings({
				lifecycleState: filterState || undefined,
				recordingMode: filterMode || undefined,
				confidenceTier: filterTier || undefined,
				flagged: filterFlagged || undefined,
				escalated: filterEscalated || undefined,
				province: filterProvince || undefined,
				cursor,
				limit: 30
			});
			recordings = cursor ? [...recordings, ...(page.items ?? [])] : (page.items ?? []);
			nextCursor = page.nextCursor ?? null;
			if (!cursor) {
				checkedIds = [];
				if (recordings.length > 0 && !recordings.some((r) => r.id === selectedId)) {
					void openRecording(recordings[0].id);
				} else if (recordings.length === 0) {
					selectedId = null;
					detail = null;
					revokeDetailAudio();
				}
			}
		} catch (error) {
			queueError = error;
			session.noteFailure(error);
		} finally {
			queueLoading = false;
		}
	}

	async function openRecording(id: string) {
		selectedId = id;
		const seq = ++detailSeq;
		detailLoading = true;
		detailError = null;
		actionError = null;
		revokeDetailAudio();
		try {
			const res = await getAdminVoiceRecording(id);
			if (seq !== detailSeq) return;
			detail = res;
			editTranscriptText =
				res.recording.finalVerifiedTranscript ||
				res.recording.contributorTranscript ||
				res.recording.expectedTranscript ||
				'';
			editTranscriptNotes = '';
			stateReason = '';
		} catch (error) {
			if (seq !== detailSeq) return;
			detailError = error;
			session.noteFailure(error);
		} finally {
			if (seq === detailSeq) detailLoading = false;
		}
	}

	async function playAuditedAudio(recordingId: string) {
		if (audioBusy) return;
		audioBusy = true;
		actionError = null;
		try {
			const blob = await getModeratorAudio(recordingId);
			revokeDetailAudio();
			audioUrl = URL.createObjectURL(blob);
		} catch (error) {
			actionError = error;
			session.noteFailure(error);
		} finally {
			audioBusy = false;
		}
	}

	async function changeState(state: VoiceLifecycleState, clearModeration = false) {
		if (!detail || stateBusy) return;
		stateBusy = true;
		actionError = null;
		actionFeedback = '';
		const id = detail.recording.id;
		try {
			await setAdminVoiceState(id, {
				state,
				reason: stateReason.trim() || undefined,
				clearModeration,
				override: stateOverride || undefined
			});
			actionFeedback = t(`Updated recording state to ${state}.`, `रेकर्डिङ अवस्था ${state} मा अद्यावधिक भयो।`);
			stateReason = '';
			stateOverride = false;
			await Promise.all([openRecording(id), loadQueue(), loadAnalytics()]);
		} catch (error) {
			actionError = error;
			session.noteFailure(error);
		} finally {
			stateBusy = false;
		}
	}

	async function saveTranscriptRevision(event: SubmitEvent) {
		event.preventDefault();
		if (!detail || transcriptBusy) return;
		const cleaned = editTranscriptText.normalize('NFC').replace(/\s+/g, ' ').trim();
		if (!cleaned) return;
		transcriptBusy = true;
		actionError = null;
		actionFeedback = '';
		const id = detail.recording.id;
		try {
			await editAdminVoiceTranscript(id, {
				transcript: cleaned,
				notes: editTranscriptNotes.trim() || undefined
			});
			actionFeedback = t(
				'Appended new moderator transcript revision.',
				'नयाँ मोडरेटर ट्रान्सक्रिप्ट संशोधन थपियो।'
			);
			editTranscriptNotes = '';
			await Promise.all([openRecording(id), loadQueue()]);
		} catch (error) {
			actionError = error;
			session.noteFailure(error);
		} finally {
			transcriptBusy = false;
		}
	}

	function toggleSelectAll() {
		if (checkedIds.length === recordings.length) {
			checkedIds = [];
		} else {
			checkedIds = recordings.map((r) => r.id);
		}
	}

	function toggleRowCheck(id: string) {
		checkedIds = checkedIds.includes(id)
			? checkedIds.filter((x) => x !== id)
			: [...checkedIds, id];
	}

	async function runBulk(
		action: 'approve_training' | 'reserve_evaluation' | 'quarantine' | 'reject' | 'clear_to_verify'
	) {
		if (checkedIds.length === 0 || bulkBusy) return;
		bulkBusy = true;
		actionError = null;
		actionFeedback = '';
		try {
			const res = await bulkAdminVoiceAction({
				recordingIds: checkedIds,
				action,
				reason: bulkReason.trim() || undefined
			});
			actionFeedback = t(
				`Bulk action "${action}" applied to ${res.updated} recording(s).`,
				`समूह कार्य "${action}" ${num(res.updated)} रेकर्डिङमा लागू भयो।`
			);
			checkedIds = [];
			bulkReason = '';
			await Promise.all([loadQueue(), loadAnalytics()]);
			if (selectedId) await openRecording(selectedId);
		} catch (error) {
			actionError = error;
			session.noteFailure(error);
		} finally {
			bulkBusy = false;
		}
	}

	async function restrictAndReevaluate(userId: string) {
		if (!session.isAdmin || reevalBusyId) return;
		reevalBusyId = userId;
		actionError = null;
		actionFeedback = '';
		try {
			const res = await reevaluateVoiceUser(userId, {
				restrictHours: 168,
				revokeApprovals: true,
				reason: 'Admin restriction and vote/recording re-evaluation from Voice Dashboard'
			});
			actionFeedback = t(
				`User restricted (7d). Invalidated ${res.invalidatedVotes ?? 0} vote(s), reopened ${res.reopenedRecordings ?? 0} recording(s).`,
				`प्रयोगकर्ता ७ दिनका लागि सीमित गरियो। ${num(res.invalidatedVotes ?? 0)} मत रद्द र ${num(res.reopenedRecordings ?? 0)} रेकर्डिङ पुनः खोलियो।`
			);
			await Promise.all([loadAnalytics(), loadQueue()]);
		} catch (error) {
			actionError = error;
			session.noteFailure(error);
		} finally {
			reevalBusyId = null;
		}
	}

	async function loadExports() {
		if (!session.isAdmin) return;
		exportsLoading = true;
		try {
			exportsList = (await listVoiceExports()).exports ?? [];
		} catch (error) {
			exportError = error;
			session.noteFailure(error);
		} finally {
			exportsLoading = false;
		}
	}

	async function buildExport(event: SubmitEvent) {
		event.preventDefault();
		if (!session.isAdmin || exportBusy) return;
		exportBusy = true;
		exportError = null;
		exportCreated = null;
		try {
			const res = await createVoiceExport({
				name: exportName.trim(),
				datasetVersion: exportDatasetVersion.trim(),
				includePublicOnly: exportPublicOnly,
				includeEvaluation: exportIncludeEval
			});
			exportCreated = res.export;
			await loadExports();
		} catch (error) {
			exportError = error;
			session.noteFailure(error);
		} finally {
			exportBusy = false;
		}
	}

	async function insertIntoEditTranscript(text: string) {
		const res = insertTextAtCursor(editTranscriptEl, editTranscriptText, text);
		editTranscriptText = res.value;
		await tick();
		if (editTranscriptEl) {
			editTranscriptEl.focus();
			editTranscriptEl.setSelectionRange(res.nextCaret, res.nextCaret);
		}
	}

	async function replaceEditTranscript(text: string) {
		editTranscriptText = text;
		await tick();
		if (editTranscriptEl) {
			editTranscriptEl.focus();
			editTranscriptEl.setSelectionRange(text.length, text.length);
		}
	}

	function entriesOf(record?: Record<string, number>): [string, number][] {
		if (!record) return [];
		return Object.entries(record).sort((a, b) => b[1] - a[1]);
	}

	onMount(() => {
		void loadAnalytics();
		void loadQueue();
		if (session.isAdmin) void loadExports();
	});

	const werBucketTotal = $derived.by(() => {
		if (!analytics?.werBuckets) return 0;
		return Object.values(analytics.werBuckets).reduce<number>((sum, n) => sum + (n ?? 0), 0);
	});
</script>

<div class="voice-admin stack-lg">
	<!-- 1. Analytics Overview Grid (All 14 §11 Metrics) -->
	<section class="stack-md" aria-labelledby="{uid}-analytics">
		<div class="section-head">
			<h2 id="{uid}-analytics">{t('Voice Pipeline Analytics', 'आवाज पाइपलाइन विश्लेषण')}</h2>
			<button type="button" class="btn btn-outline btn-sm" disabled={analyticsLoading} onclick={() => void loadAnalytics()}>
				{analyticsLoading ? t('Refreshing…', 'ताजा हुँदैछ…') : t('Refresh metrics', 'तथ्याङ्क ताजा गर्नुहोस्')}
			</button>
		</div>

		{#if analyticsError}
			<Notice kind="error">{describeError(analyticsError, prefs.locale)}</Notice>
		{:else if analyticsLoading && !analytics}
			<div class="loading-row" role="status" aria-live="polite">
				<ExpressiveLoadingIndicator size="sm" contained={true} label={t('Loading analytics', 'विश्लेषण लोड हुँदैछ')} />
				<span>{t('Loading analytics…', 'विश्लेषण लोड हुँदैछ…')}</span>
			</div>
		{:else if analytics}
			<div class="kpi-grid">
				<div class="kpi-card">
					<span class="kpi-label">{t('Total recordings', 'कुल रेकर्डिङ')}</span>
					<strong class="kpi-value">{num(analytics.totalRecordings)}</strong>
				</div>
				<div class="kpi-card">
					<span class="kpi-label">{t('Unique speakers', 'अद्वितीय वक्ता')}</span>
					<strong class="kpi-value">{num(analytics.uniqueSpeakers)}</strong>
				</div>
				<div class="kpi-card">
					<span class="kpi-label">{t('Total duration', 'कुल अवधि')}</span>
					<strong class="kpi-value">{formatDuration(analytics.totalDurationMs)}</strong>
				</div>
				<div class="kpi-card">
					<span class="kpi-label">{t('Human-verified duration', 'मानव-प्रमाणित अवधि')}</span>
					<strong class="kpi-value tone-ok">{formatDuration(analytics.humanVerifiedDurationMs)}</strong>
				</div>
				<div class="kpi-card">
					<span class="kpi-label">{t('Training-approved duration', 'तालिम-स्वीकृत अवधि')}</span>
					<strong class="kpi-value tone-ok">{formatDuration(analytics.trainingApprovedDurationMs)}</strong>
				</div>
				<div class="kpi-card">
					<span class="kpi-label">{t('Pending verification', 'प्रमाणीकरण बाँकी')}</span>
					<strong class="kpi-value">{num(analytics.pendingVerificationCount)}</strong>
				</div>
				<div class="kpi-card">
					<span class="kpi-label">{t('Acceptance / Rejection', 'स्वीकृति / अस्वीकृति')}</span>
					<strong class="kpi-value">{pct(analytics.acceptanceRate)} / {pct(analytics.rejectionRate)}</strong>
				</div>
				<div class="kpi-card">
					<span class="kpi-label">{t('Reviewer agreement · Mean CER', 'समीक्षक सहमति · औसत CER')}</span>
					<strong class="kpi-value">{pct(analytics.reviewerAgreementRate)} · {pct(analytics.meanCer)}</strong>
				</div>
			</div>

			<!-- WER Buckets, Quality Flags, Moderation Flags & Rejection Reasons -->
			<div class="breakdown-grid">
				<div class="card-subtle stack-sm">
					<h3>{t('WER Distribution (Shrota)', 'WER वितरण (श्रोता)')}</h3>
					{#each [
						['0–10% (High confidence)', analytics.werBuckets['0_10'] ?? analytics.werBuckets['0-10%'] ?? 0],
						['10–30% (Normal)', analytics.werBuckets['10_30'] ?? analytics.werBuckets['10-30%'] ?? 0],
						['30–50% (Priority review)', analytics.werBuckets['30_50'] ?? analytics.werBuckets['30-50%'] ?? 0],
						['>50% (Suspicious)', analytics.werBuckets.over_50 ?? analytics.werBuckets['>50%'] ?? 0]
					] as [bucketLabel, count] (bucketLabel)}
						{@const width = werBucketTotal > 0 ? Math.round((Number(count) / werBucketTotal) * 100) : 0}
						<div class="bar-row">
							<div class="bar-meta">
								<span>{bucketLabel}</span>
								<strong class="tabular">{num(Number(count))} ({width}%)</strong>
							</div>
							<div class="bar-track">
								<div class="bar-fill" style:width={`${width}%`}></div>
							</div>
						</div>
					{/each}
				</div>

				<div class="card-subtle stack-sm">
					<h3>{t('Audio Quality & Moderation Flags', 'अडियो गुणस्तर र मोडरेसन चिह्न')}</h3>
					<div class="mini-split">
						<div>
							<p class="subhead">{t('Quality flags', 'गुणस्तर चिह्न')}</p>
							{#if entriesOf(analytics.qualityFlags).length === 0}
								<p class="muted">{t('None recorded', 'कुनै छैन')}</p>
							{:else}
								<ul class="kv-list">
									{#each entriesOf(analytics.qualityFlags) as [k, v] (k)}
										<li><span>{k}</span><strong class="tabular">{num(v)}</strong></li>
									{/each}
								</ul>
							{/if}
						</div>
						<div>
							<p class="subhead">{t('Profanity / PII flags', 'अपशब्द / PII चिह्न')}</p>
							{#if entriesOf(analytics.moderationFlags).length === 0}
								<p class="muted">{t('None recorded', 'कुनै छैन')}</p>
							{:else}
								<ul class="kv-list">
									{#each entriesOf(analytics.moderationFlags) as [k, v] (k)}
										<li><span>{k}</span><strong class="tabular">{num(v)}</strong></li>
									{/each}
								</ul>
							{/if}
						</div>
					</div>
				</div>

				<div class="card-subtle stack-sm">
					<h3>{t('Rejection Reasons', 'अस्वीकृतिका कारणहरू')}</h3>
					{#if entriesOf(analytics.rejectionReasons).length === 0}
						<p class="muted">{t('No rejections recorded.', 'कुनै अस्वीकृति छैन।')}</p>
					{:else}
						<ul class="kv-list">
							{#each entriesOf(analytics.rejectionReasons) as [reason, count] (reason)}
								<li><span>{reason}</span><strong class="tabular">{num(count)}</strong></li>
							{/each}
						</ul>
					{/if}
				</div>
			</div>

			<!-- Diversity Breakdown (Region / Dialect / Age / Category) & Daily Growth -->
			<div class="breakdown-grid">
				<div class="card-subtle stack-sm">
					<h3>{t('Diversity: Province & Dialect', 'विविधता: प्रदेश र भाषिका')}</h3>
					<div class="mini-split">
						<div>
							<p class="subhead">{t('By province', 'प्रदेशअनुसार')}</p>
							{#if entriesOf(analytics.diversity?.byProvince).length === 0}
								<p class="muted">{t('No data yet', 'डेटा छैन')}</p>
							{:else}
								<ul class="kv-list">
									{#each entriesOf(analytics.diversity?.byProvince) as [k, v] (k)}
										<li><span>{k}</span><strong class="tabular">{num(v)}</strong></li>
									{/each}
								</ul>
							{/if}
						</div>
						<div>
							<p class="subhead">{t('By dialect', 'भाषिकाअनुसार')}</p>
							{#if entriesOf(analytics.diversity?.byDialect).length === 0}
								<p class="muted">{t('No data yet', 'डेटा छैन')}</p>
							{:else}
								<ul class="kv-list">
									{#each entriesOf(analytics.diversity?.byDialect) as [k, v] (k)}
										<li><span>{k}</span><strong class="tabular">{num(v)}</strong></li>
									{/each}
								</ul>
							{/if}
						</div>
					</div>
				</div>

				<div class="card-subtle stack-sm">
					<h3>{t('Diversity: Age & Category', 'विविधता: उमेर र श्रेणी')}</h3>
					<div class="mini-split">
						<div>
							<p class="subhead">{t('By age range', 'उमेर समूह')}</p>
							{#if entriesOf(analytics.diversity?.byAgeRange).length === 0}
								<p class="muted">{t('No data yet', 'डेटा छैन')}</p>
							{:else}
								<ul class="kv-list">
									{#each entriesOf(analytics.diversity?.byAgeRange) as [k, v] (k)}
										<li><span>{k}</span><strong class="tabular">{num(v)}</strong></li>
									{/each}
								</ul>
							{/if}
						</div>
						<div>
							<p class="subhead">{t('By prompt category', 'वाक्य श्रेणी')}</p>
							{#if entriesOf(analytics.diversity?.byCategory).length === 0}
								<p class="muted">{t('No data yet', 'डेटा छैन')}</p>
							{:else}
								<ul class="kv-list">
									{#each entriesOf(analytics.diversity?.byCategory) as [k, v] (k)}
										<li><span>{k}</span><strong class="tabular">{num(v)}</strong></li>
									{/each}
								</ul>
							{/if}
						</div>
					</div>
				</div>

				<div class="card-subtle stack-sm">
					<h3>{t('Daily Growth', 'दैनिक वृद्धि')}</h3>
					{#if !analytics.dailyGrowth || analytics.dailyGrowth.length === 0}
						<p class="muted">{t('No daily activity yet.', 'अझै दैनिक गतिविधि छैन।')}</p>
					{:else}
						<div class="table-wrap compact-table">
							<table>
								<thead>
									<tr>
										<th>{t('Date', 'मिति')}</th>
										<th>{t('New', 'नयाँ')}</th>
										<th>{t('Verified', 'प्रमाणित')}</th>
									</tr>
								</thead>
								<tbody>
									{#each analytics.dailyGrowth.slice(-10) as day (day.date)}
										<tr>
											<td class="tabular">{day.date}</td>
											<td class="tabular">{num(day.recordings)}</td>
											<td class="tabular">{num(day.verified)}</td>
										</tr>
									{/each}
								</tbody>
							</table>
						</div>
					{/if}
				</div>
			</div>

			<!-- Flagged / Low-Reliability Users Table -->
			<div class="card-subtle stack-sm">
				<h3>{t('Flagged & Low-Reliability Users', 'चिह्नित र कम विश्वसनीय प्रयोगकर्ताहरू')}</h3>
				{#if !analytics.flaggedUsers || analytics.flaggedUsers.length === 0}
					<p class="muted">
						{t('No flagged or low-reliability users right now.', 'अहिले कुनै चिह्नित प्रयोगकर्ता छैनन्।')}
					</p>
				{:else}
					<div class="table-wrap">
						<table>
							<thead>
								<tr>
									<th>{t('User', 'प्रयोगकर्ता')}</th>
									<th>{t('Contrib. Rep', 'योगदान प्रतिष्ठा')}</th>
									<th>{t('Rev. Rel.', 'समीक्षा विश्वसनीयता')}</th>
									<th>{t('Rec (Sub/Rej)', 'रेकर्ड')}</th>
									<th>{t('Votes (Ok/Dis)', 'मत')}</th>
									<th>{t('Flags (Rapid/Coll)', 'चिह्न')}</th>
									{#if session.isAdmin}
										<th>{t('Action', 'कार्य')}</th>
									{/if}
								</tr>
							</thead>
							<tbody>
								{#each analytics.flaggedUsers as u (u.userId)}
									<tr>
										<td>
											<strong>{u.displayName || u.userId.slice(0, 8)}</strong>
											{#if u.restrictedUntil}
												<span class="badge badge-crimson">{t('Restricted', 'सीमित')}</span>
											{/if}
										</td>
										<td class="tabular">{u.contributorReputation.toFixed(2)}</td>
										<td class="tabular">{u.reviewerReliability.toFixed(2)}</td>
										<td class="tabular">{num(u.recordingsSubmitted)} / {num(u.recordingsRejected)}</td>
										<td class="tabular">{num(u.votesAgreed)} / {num(u.votesDisagreed)}</td>
										<td class="tabular">{num(u.rapidVoteFlags)} / {num(u.collusionFlags)}</td>
										{#if session.isAdmin}
											<td>
												<button
													type="button"
													class="btn btn-outline btn-sm"
													disabled={reevalBusyId !== null}
													onclick={() => void restrictAndReevaluate(u.userId)}
												>
													{reevalBusyId === u.userId
														? t('Working…', 'हुँदैछ…')
														: t('Restrict & Re-evaluate', 'सीमित र पुनर्मूल्याङ्कन')}
												</button>
											</td>
										{/if}
									</tr>
								{/each}
							</tbody>
						</table>
					</div>
				{/if}
			</div>
		{/if}
	</section>

	<!-- 2. Filterable Recordings Queue + Bulk Actions + Detailed Inspector -->
	<section class="stack-md" aria-labelledby="{uid}-queue">
		<div class="section-head">
			<h2 id="{uid}-queue">{t('Voice Recordings Queue & Inspector', 'आवाज रेकर्डिङ लाम र निरीक्षण')}</h2>
		</div>

		{#if actionFeedback}
			<Notice kind="ok">{actionFeedback}</Notice>
		{/if}
		{#if actionError}
			<Notice kind="error">{describeError(actionError, prefs.locale)}</Notice>
		{/if}

		<!-- Quick Connected Filters + Select Filters -->
		<div class="quick-filter-row">
			<ConnectedButtonGroup
				items={modeFilterItems}
				value={filterMode}
				onchange={(next) => {
					filterMode = next as VoiceRecordingMode | '';
					void loadQueue();
				}}
				ariaLabel={t('Recording mode', 'रेकर्डिङ विधा')}
				size="sm"
				variant="tonal"
				wrap={true}
			/>
			<ConnectedButtonGroup
				items={flagFilterItems}
				value={filterFlagged}
				onchange={(next) => {
					filterFlagged = next as 'true' | 'false' | '';
					void loadQueue();
				}}
				ariaLabel={t('Moderation flag', 'मोडरेसन चिह्न')}
				size="sm"
				variant="tonal"
				wrap={true}
			/>
		</div>

		<div class="filters-grid">
			<select bind:value={filterState} onchange={() => void loadQueue()} aria-label={t('Lifecycle state', 'अवस्था')}>
				<option value="">{t('All lifecycle states', 'सबै अवस्था')}</option>
				{#each LIFECYCLE_STATES as st (st)}
					<option value={st}>{st}</option>
				{/each}
			</select>
			<select bind:value={filterTier} onchange={() => void loadQueue()} aria-label={t('Confidence tier', 'विश्वास स्तर')}>
				<option value="">{t('All WER tiers', 'सबै WER स्तर')}</option>
				{#each CONFIDENCE_TIERS as tier (tier)}
					<option value={tier}>{tier}</option>
				{/each}
			</select>
			<select bind:value={filterEscalated} onchange={() => void loadQueue()} aria-label={t('Escalated', 'एस्केलेट')}>
				<option value="">{t('Escalated: Any', 'एस्केलेट: जुनसुकै')}</option>
				<option value="true">{t('Escalated only', 'एस्केलेट मात्र')}</option>
			</select>
			<select bind:value={filterProvince} onchange={() => void loadQueue()} aria-label={t('Province', 'प्रदेश')}>
				<option value="">{t('All provinces', 'सबै प्रदेश')}</option>
				{#each PROVINCES as prov (prov)}
					<option value={prov}>{prov}</option>
				{/each}
			</select>
		</div>

		<!-- Bulk Actions Bar -->
		{#if recordings.length > 0}
			<div class="bulk-bar">
				<label class="bulk-check">
					<input
						type="checkbox"
						checked={checkedIds.length > 0 && checkedIds.length === recordings.length}
						onchange={toggleSelectAll}
					/>
					<span>
						{checkedIds.length > 0
							? t(`${num(checkedIds.length)} selected`, `${num(checkedIds.length)} छानियो`)
							: t('Select all visible', 'देखिएका सबै छान्नुहोस्')}
					</span>
				</label>

				{#if checkedIds.length > 0}
					<input
						type="text"
						class="bulk-reason"
						placeholder={t('Optional reason for bulk action…', 'समूह कार्यको ऐच्छिक कारण…')}
						bind:value={bulkReason}
					/>
					<FloatingToolbar variant="standard" ariaLabel={t('Bulk voice actions', 'समूह आवाज कार्य')}>
						<button type="button" class="btn btn-forest btn-sm" disabled={bulkBusy} onclick={() => void runBulk('approve_training')}>
							{t('Approve for Training', 'तालिम स्वीकृत')}
						</button>
						<button type="button" class="btn btn-tonal btn-sm" disabled={bulkBusy} onclick={() => void runBulk('reserve_evaluation')}>
							{t('Reserve for Evaluation', 'मूल्याङ्कन सुरक्षित')}
						</button>
						<button type="button" class="btn btn-ghost btn-sm" disabled={bulkBusy} onclick={() => void runBulk('clear_to_verify')}>
							{t('Clear to Verify', 'प्रमाणीकरणमा पठाउनुहोस्')}
						</button>
						<button type="button" class="btn btn-ghost btn-sm" disabled={bulkBusy} onclick={() => void runBulk('quarantine')}>
							{t('Quarantine', 'क्वारेन्टाइन')}
						</button>
						<button type="button" class="btn btn-ghost btn-sm" disabled={bulkBusy} onclick={() => void runBulk('reject')}>
							{t('Reject', 'अस्वीकार')}
						</button>
					</FloatingToolbar>
				{/if}
			</div>
		{/if}

		{#if queueError}
			<Notice kind="error">{describeError(queueError, prefs.locale)}</Notice>
		{/if}

		<div class="split-workspace">
			<!-- Left: Recordings list -->
			<div class="queue-col stack-sm">
				{#if queueLoading && recordings.length === 0}
					<div class="loading-row" role="status" aria-live="polite">
						<ExpressiveLoadingIndicator size="sm" contained={true} label={t('Loading recordings', 'रेकर्डिङ लोड हुँदैछ')} />
						<span>{t('Loading voice recordings…', 'आवाज रेकर्डिङ लोड हुँदैछन्…')}</span>
					</div>
				{:else if recordings.length === 0}
					<div class="card-subtle">
						<p class="muted">{t('No recordings match these filters.', 'यी छनोटमा कुनै रेकर्डिङ छैन।')}</p>
					</div>
				{:else}
					<ul class="rec-list">
						{#each recordings as rec (rec.id)}
							<li class:active={selectedId === rec.id}>
								<input
									type="checkbox"
									class="row-check"
									checked={checkedIds.includes(rec.id)}
									aria-label={`Select recording ${rec.id}`}
									onchange={() => toggleRowCheck(rec.id)}
								/>
								<button
									type="button"
									class="rec-row-btn"
									aria-pressed={selectedId === rec.id}
									onclick={() => void openRecording(rec.id)}
								>
									<span class="rec-text" lang="ne">
										{rec.finalVerifiedTranscript || rec.contributorTranscript || rec.expectedTranscript}
									</span>
									<span class="rec-meta">
										<span class="badge">{rec.lifecycleState}</span>
										{#if rec.wer !== null}
											<span class="badge">WER {pct(rec.wer)}</span>
										{/if}
										{#if rec.moderationFlagged}
											<span class="badge badge-crimson">{t('Flagged', 'चिह्नित')}</span>
										{/if}
										{#if rec.escalatedToModerator}
											<span class="badge badge-amber">{t('Escalated', 'एस्केलेट')}</span>
										{/if}
										<span>{formatDuration(rec.durationMs)}</span>
										<span>{formatDate(rec.createdAt, prefs.locale)}</span>
									</span>
								</button>
							</li>
						{/each}
					</ul>

					{#if nextCursor}
						<button
							type="button"
							class="btn btn-outline btn-sm self-start"
							disabled={queueLoading}
							onclick={() => void loadQueue(nextCursor ?? undefined)}
						>
							{t('Load more', 'थप लोड गर्नुहोस्')}
						</button>
					{/if}
				{/if}
			</div>

			<!-- Right: Detailed Inspection Panel -->
			<div class="inspector-col">
				{#if detailLoading}
					<div class="card loading-row" role="status" aria-live="polite">
						<ExpressiveLoadingIndicator size="sm" contained={true} label={t('Loading details', 'विवरण लोड हुँदैछ')} />
						<span>{t('Loading recording details…', 'रेकर्डिङ विवरण लोड हुँदैछ…')}</span>
					</div>
				{:else if detailError}
					<Notice kind="error">{describeError(detailError, prefs.locale)}</Notice>
				{:else if !detail}
					<div class="card"><p class="muted">{t('Select a recording to inspect audio, ASR metrics, votes, and history.', 'अडियो, ASR तथ्याङ्क, मत र इतिहास हेर्न कुनै रेकर्डिङ छान्नुहोस्।')}</p></div>
				{:else}
					{@const rec = detail.recording}
					<div class="card stack-md">
						<div class="detail-head">
							<div class="row-wrap">
								<span class="badge badge-forest">{rec.lifecycleState}</span>
								<span class="badge">{rec.recordingMode}</span>
								{#if rec.confidenceTier}
									<span class="badge">{rec.confidenceTier}</span>
								{/if}
								{#if rec.moderationFlagged}
									<span class="badge badge-crimson">{t('Moderation flagged', 'मोडरेसन चिह्नित')}</span>
								{/if}
							</div>
							<code class="id-code">{rec.id}</code>
						</div>

						<!-- Audited Audio Playback -->
						<div class="audio-panel stack-sm">
							{#if audioUrl}
								<!-- svelte-ignore a11y_media_has_caption -->
								<audio controls src={audioUrl}></audio>
							{:else}
								<button
									type="button"
									class="btn btn-primary btn-sm self-start"
									disabled={audioBusy}
									onclick={() => void playAuditedAudio(rec.id)}
								>
									▶ {audioBusy ? t('Decrypting…', 'खोल्दै…') : t('Play audited audio', 'अडिटेड अडियो सुन्नुहोस्')}
								</button>
							{/if}
							<p class="muted small">
								{t(
									'Playback uses /api/v1/mod/recordings/{id}/audio and is permanently recorded in the audit log.',
									'सुनेको प्रत्येक पटक अडिट अभिलेखमा स्थायी रूपमा दर्ता हुन्छ।'
								)}
							</p>
						</div>

						<!-- Transcripts -->
						<div class="card-subtle stack-sm">
							<div>
								<span class="subhead">{t('Expected transcript', 'अपेक्षित पाठ')}</span>
								<p class="transcript-display" lang="ne">{rec.expectedTranscript}</p>
							</div>
							{#if rec.contributorTranscript}
								<div>
									<span class="subhead">{t('Contributor transcript (Natural speech)', 'योगदानकर्ता पाठ')}</span>
									<p class="transcript-display" lang="ne">{rec.contributorTranscript}</p>
								</div>
							{/if}
							{#if rec.finalVerifiedTranscript}
								<div>
									<span class="subhead">{t('Final verified transcript', 'अन्तिम प्रमाणित पाठ')}</span>
									<p class="transcript-display" lang="ne">{rec.finalVerifiedTranscript}</p>
								</div>
							{/if}
						</div>

						<!-- Single-click State Controls -->
						<div class="stack-sm">
							<label for="{uid}-st-reason" class="subhead">
								{t('Lifecycle state decision', 'अवस्था निर्णय')}
							</label>
							<input
								id="{uid}-st-reason"
								type="text"
								placeholder={t('Optional reason for audit log (required for override)…', 'अडिट अभिलेखका लागि कारण (ओभरराइडमा अनिवार्य)…')}
								bind:value={stateReason}
							/>
							{#if rec.lifecycleState !== 'HUMAN_VERIFIED' && rec.lifecycleState !== 'TRAINING_APPROVED' && rec.lifecycleState !== 'EVALUATION_RESERVED'}
								<ExpressiveToggle
									variant="switch"
									checked={stateOverride}
									onchange={(next) => (stateOverride = next)}
									label={t('Moderator override', 'मोडरेटर ओभरराइड')}
									description={t(
										'Allow approving for training/evaluation before community consensus (requires reason).',
										'सामुदायिक सहमतिअगावै तालिम/मूल्याङ्कन स्वीकृत गर्नुहोस् (कारण अनिवार्य)।'
									)}
									lang={prefs.locale}
								/>
							{/if}
							<FloatingToolbar variant="standard" ariaLabel={t('Recording lifecycle actions', 'रेकर्डिङ अवस्था कार्य')}>
								<button type="button" class="btn btn-forest btn-sm" disabled={stateBusy} onclick={() => void changeState('TRAINING_APPROVED')}>
									{t('Approve for Training', 'तालिम स्वीकृत')}
								</button>
								<button type="button" class="btn btn-tonal btn-sm" disabled={stateBusy} onclick={() => void changeState('EVALUATION_RESERVED')}>
									{t('Reserve for Evaluation', 'मूल्याङ्कन सुरक्षित')}
								</button>
								<button type="button" class="btn btn-ghost btn-sm" disabled={stateBusy} onclick={() => void changeState('PENDING_VERIFICATION', true)}>
									{t('Clear to Verify', 'प्रमाणीकरणमा पठाउनुहोस्')}
								</button>
								<button type="button" class="btn btn-ghost btn-sm" disabled={stateBusy} onclick={() => void changeState('HUMAN_VERIFIED')}>
									{t('Mark Human Verified', 'मानव प्रमाणित')}
								</button>
								<button type="button" class="btn btn-ghost btn-sm" disabled={stateBusy} onclick={() => void changeState('NEEDS_ADDITIONAL_REVIEW')}>
									{t('Needs Review', 'थप समीक्षा आवश्यक')}
								</button>
								<button type="button" class="btn btn-ghost btn-sm" disabled={stateBusy} onclick={() => void changeState('QUARANTINED')}>
									{t('Quarantine', 'क्वारेन्टाइन')}
								</button>
								<button type="button" class="btn btn-ghost btn-sm" disabled={stateBusy} onclick={() => void changeState('REJECTED')}>
									{t('Reject', 'अस्वीकार')}
								</button>
							</FloatingToolbar>
						</div>

						<!-- ASR Results (WER / CER / S / D / I) -->
						<div class="stack-sm">
							<h3>{t('ASR Transcripts & WER / CER Metrics', 'ASR पाठ र WER / CER मापन')}</h3>
							{#if !detail.asrResults || detail.asrResults.length === 0}
								<p class="muted">{t('No ASR result recorded yet.', 'अझै ASR नतिजा छैन।')}</p>
							{:else}
								<div class="table-wrap">
									<table>
										<thead>
											<tr>
												<th>{t('Model', 'मोडेल')}</th>
												<th>{t('Hypothesis', 'अनुमानित पाठ')}</th>
												<th>WER</th>
												<th>CER</th>
												<th>S / D / I</th>
												<th>{t('Tier', 'स्तर')}</th>
											</tr>
										</thead>
										<tbody>
											{#each detail.asrResults as asr (asr.id)}
												<tr>
													<td><code>{asr.modelName}</code> <span class="muted small">{asr.modelVersion}</span></td>
													<td lang="ne">{asr.transcript}</td>
													<td class="tabular">{pct(asr.wer)}</td>
													<td class="tabular">{pct(asr.cer)}</td>
													<td class="tabular">{asr.substitutions}/{asr.deletions}/{asr.insertions}</td>
													<td>{asr.confidenceTier ?? '—'}</td>
												</tr>
											{/each}
										</tbody>
									</table>
								</div>
							{/if}
						</div>

						<!-- Audio Quality Metrics & Moderation Flags -->
						<div class="stack-sm">
							<h3>{t('Audio Quality & Moderation Details', 'अडियो गुणस्तर र मोडरेसन विवरण')}</h3>
							<dl class="metrics-dl">
								<div><dt>Duration</dt><dd class="tabular">{rec.durationMs ?? '—'} ms</dd></div>
								<div><dt>Sample rate</dt><dd class="tabular">{rec.sampleRate ?? '—'} Hz</dd></div>
								<div><dt>RMS</dt><dd class="tabular">{rec.rmsDbfs != null ? `${rec.rmsDbfs.toFixed(1)} dBFS` : '—'}</dd></div>
								<div><dt>Peak</dt><dd class="tabular">{rec.peakDbfs != null ? `${rec.peakDbfs.toFixed(1)} dBFS` : '—'}</dd></div>
								<div><dt>Noise floor</dt><dd class="tabular">{rec.noiseFloorDbfs != null ? `${rec.noiseFloorDbfs.toFixed(1)} dBFS` : '—'}</dd></div>
								<div><dt>SNR</dt><dd class="tabular">{rec.snrDb != null ? `${rec.snrDb.toFixed(1)} dB` : '—'}</dd></div>
								<div><dt>Clipped</dt><dd class="tabular">{pct(rec.clippedRatio)}</dd></div>
								<div><dt>Voiced</dt><dd class="tabular">{pct(rec.voicedRatio)}</dd></div>
								<div><dt>Overlap risk</dt><dd class="tabular">{pct(rec.overlapRisk)}</dd></div>
							</dl>
							{#if rec.qualityFlags && rec.qualityFlags.length > 0}
								<div class="row-wrap">
									<span class="subhead">{t('Quality flags:', 'गुणस्तर चिह्न:')}</span>
									{#each rec.qualityFlags as f (f)}
										<span class="badge badge-amber">{f}</span>
									{/each}
								</div>
							{/if}
							{#if rec.moderationFlags && rec.moderationFlags.length > 0}
								<div class="callout callout-crimson">
									<strong>{t('Moderation matches:', 'मोडरेसन मिलान:')}</strong>
									<pre class="flag-json">{JSON.stringify(rec.moderationFlags, null, 2)}</pre>
								</div>
							{/if}
						</div>

						<!-- Community Votes -->
						<div class="stack-sm">
							<h3>{t('Community Verification Votes', 'सामुदायिक प्रमाणीकरण मतहरू')}</h3>
							{#if !detail.verifications || detail.verifications.length === 0}
								<p class="muted">{t('No community votes yet.', 'अझै सामुदायिक मत छैन।')}</p>
							{:else}
								<div class="table-wrap">
									<table>
										<thead>
											<tr>
												<th>{t('Verdict', 'निर्णय')}</th>
												<th>{t('Rev.', 'संशोधन')}</th>
												<th>{t('Listen / Review', 'सुनेको / समय')}</th>
												<th>{t('Proposed transcript', 'प्रस्तावित पाठ')}</th>
												<th>{t('Date', 'मिति')}</th>
											</tr>
										</thead>
										<tbody>
											{#each detail.verifications as v (v.id)}
												<tr class:invalidated={Boolean(v.invalidatedAt)}>
													<td>
														<strong>{v.verdict}</strong>
														{#if v.invalidatedAt}
															<span class="badge badge-crimson">{t('Invalidated', 'रद्द')}</span>
														{/if}
													</td>
													<td class="tabular">v{v.transcriptRevision}</td>
													<td class="tabular">{Math.round(v.listenMs / 1000)}s / {Math.round(v.reviewDurationMs / 1000)}s</td>
													<td lang="ne">{v.proposedTranscript ?? '—'}</td>
													<td class="tabular">{formatDate(v.createdAt, prefs.locale, true)}</td>
												</tr>
											{/each}
										</tbody>
									</table>
								</div>
							{/if}
						</div>

						<!-- Append-only Transcript Editor (Moderator revision) -->
						<form class="stack-sm editor-box" onsubmit={saveTranscriptRevision}>
							<h3>{t('Append Moderator Transcript Revision', 'मोडरेटर ट्रान्सक्रिप्ट संशोधन थप्नुहोस्')}</h3>
							<p class="muted small">
								{t(
									'Original submitted transcripts are never overwritten; saving appends a new audited moderator revision.',
									'मूल पाठ कहिल्यै मेटिँदैन; सुरक्षित गर्दा नयाँ अडिटेड मोडरेटर संशोधन थपिन्छ।'
								)}
							</p>
							<textarea
								rows="2"
								lang="ne"
								bind:this={editTranscriptEl}
								bind:value={editTranscriptText}
								disabled={transcriptBusy}
								required
							></textarea>
							<DevanagariHelperStrip
								defaultOpen={false}
								onInsert={insertIntoEditTranscript}
								onReplace={replaceEditTranscript}
							/>
							<input
								type="text"
								maxlength="400"
								placeholder={t('Revision notes (optional)…', 'संशोधन टिप्पणी (ऐच्छिक)…')}
								bind:value={editTranscriptNotes}
							/>
							<button type="submit" class="btn btn-primary btn-sm self-start" disabled={transcriptBusy}>
								{transcriptBusy ? t('Saving…', 'सुरक्षित हुँदैछ…') : t('Append transcript revision', 'संशोधन थप्नुहोस्')}
							</button>
						</form>

						<!-- Transcript Revisions & Full Audit History Timeline -->
						<details class="history-details">
							<summary>
								{t('Transcript revisions & full audit history', 'ट्रान्सक्रिप्ट संशोधन र पूर्ण अडिट इतिहास')}
								({num(detail.transcriptRevisions?.length ?? 0)} / {num(detail.events?.length ?? 0)})
							</summary>
							<div class="stack-md history-body">
								{#if detail.transcriptRevisions && detail.transcriptRevisions.length > 0}
									<div>
										<h4>{t('Transcript revisions', 'ट्रान्सक्रिप्ट संशोधनहरू')}</h4>
										<ol class="timeline">
											{#each detail.transcriptRevisions as rev (rev.id)}
												<li>
													<div class="row-wrap">
														<strong>v{rev.revisionNo} ({rev.source})</strong>
														<span class="muted small">{formatDate(rev.createdAt, prefs.locale, true)}</span>
													</div>
													<p lang="ne">{rev.transcript}</p>
													{#if rev.notes}<p class="muted small">{rev.notes}</p>{/if}
												</li>
											{/each}
										</ol>
									</div>
								{/if}
								{#if detail.events && detail.events.length > 0}
									<div>
										<h4>{t('Lifecycle & audit events', 'अवस्था र अडिट घटनाहरू')}</h4>
										<ol class="timeline">
											{#each detail.events as ev (ev.seq)}
												<li>
													<div class="row-wrap">
														<strong>{ev.actorKind}</strong>
														<span>{ev.fromState ? `${ev.fromState} → ${ev.toState}` : ev.toState}</span>
														<span class="muted small">{formatDate(ev.createdAt, prefs.locale, true)}</span>
													</div>
													{#if ev.reason}<p class="muted small">{ev.reason}</p>{/if}
												</li>
											{/each}
										</ol>
									</div>
								{/if}
							</div>
						</details>
					</div>
				{/if}
			</div>
		</div>
	</section>

	<!-- 3. Speaker-Disjoint Dataset Export Builder (Admin only) -->
	{#if session.isAdmin}
		<section class="card stack-md" aria-labelledby="{uid}-exports">
			<h2 id="{uid}-exports">{t('Speaker-Disjoint Voice Dataset Exports', 'वक्ता-पृथक् आवाज डेटासेट निकासी')}</h2>
			<p class="muted">
				{t(
					'Only TRAINING_APPROVED (and optionally EVALUATION_RESERVED) recordings with valid non-withdrawn consent enter exports. Speakers stay locked to one split (train / validation / evaluation) forever.',
					'वैध सहमति भएका TRAINING_APPROVED (र ऐच्छिक EVALUATION_RESERVED) रेकर्डिङ मात्र निकासीमा पर्छन्। एउटै वक्ता सधैँ एउटै विभाजनमा रहन्छन्।'
				)}
			</p>

			<form class="export-form" onsubmit={buildExport}>
				<div class="form-field">
					<label for="{uid}-exp-name">{t('Export name', 'निकासी नाम')}</label>
					<input
						id="{uid}-exp-name"
						type="text"
						required
						pattern="[a-z0-9][a-z0-9\-]{'{'}1,63{'}'}"
						bind:value={exportName}
					/>
				</div>
				<div class="form-field">
					<label for="{uid}-exp-ver">{t('Dataset version', 'डेटासेट संस्करण')}</label>
					<input id="{uid}-exp-ver" type="text" required bind:value={exportDatasetVersion} />
				</div>
				<div class="export-toggles">
					<ExpressiveToggle
						variant="switch"
						checked={exportPublicOnly}
						onchange={(next) => (exportPublicOnly = next)}
						label={t('Public-only release', 'सार्वजनिक मात्र')}
						description={t('Only speakers who opted into public dataset release', 'सार्वजनिक सहमति दिएका वक्ता मात्र')}
						lang={prefs.locale}
					/>
					<ExpressiveToggle
						variant="switch"
						checked={exportIncludeEval}
						onchange={(next) => (exportIncludeEval = next)}
						label={t('Include EVALUATION_RESERVED', 'EVALUATION_RESERVED समावेश')}
						lang={prefs.locale}
					/>
				</div>
				{#if exportError}
					<Notice kind="error">{describeError(exportError, prefs.locale)}</Notice>
				{/if}
				<div>
					<button type="submit" class="btn btn-primary" disabled={exportBusy}>
						{#if exportBusy}
							<ExpressiveLoadingIndicator size="sm" label={t('Building export', 'निकासी बन्दैछ')} />
							<span>{t('Building export…', 'निकासी तयार हुँदैछ…')}</span>
						{:else}
							{t('Build Speaker-Disjoint Export', 'वक्ता-पृथक् निकासी बनाउनुहोस्')}
						{/if}
					</button>
				</div>
			</form>

			{#if exportCreated}
				<Notice kind="ok">
					{t(
						`Sealed ${exportCreated.name} v${exportCreated.version} (${num(exportCreated.itemCount)} recordings, ${formatDuration(exportCreated.totalDurationMs)}).`,
						`${exportCreated.name} v${exportCreated.version} बन्द भयो (${num(exportCreated.itemCount)} रेकर्डिङ, ${formatDuration(exportCreated.totalDurationMs)})।`
					)}
				</Notice>
			{/if}

			{#if exportsLoading}
				<div class="loading-row" role="status" aria-live="polite">
					<ExpressiveLoadingIndicator size="sm" contained={true} label={t('Loading exports', 'निकासी लोड हुँदैछ')} />
					<span>{t('Loading exports…', 'निकासी सूची लोड हुँदैछ…')}</span>
				</div>
			{:else if exportsList.length === 0}
				<p class="muted">{t('No sealed voice exports yet.', 'अझै कुनै बन्द आवाज निकासी छैन।')}</p>
			{:else}
				<div class="table-wrap">
					<table>
						<thead>
							<tr>
								<th>{t('Export', 'निकासी')}</th>
								<th>{t('Items / Duration', 'सङ्ख्या / अवधि')}</th>
								<th>{t('Splits (T/V/E)', 'विभाजन')}</th>
								<th>{t('Manifest SHA-256', 'म्यानिफेस्ट SHA-256')}</th>
								<th>{t('Downloads', 'डाउनलोड')}</th>
							</tr>
						</thead>
						<tbody>
							{#each exportsList as exp (exp.id)}
								<tr>
									<td>
										<strong>{exp.name} v{exp.version}</strong>
										<div class="muted small">{exp.datasetVersion} · {formatDate(exp.createdAt, prefs.locale)}</div>
									</td>
									<td class="tabular">{num(exp.itemCount)} · {formatDuration(exp.totalDurationMs)}</td>
									<td class="tabular">
										{num(exp.splits?.train ?? 0)} / {num(exp.splits?.validation ?? 0)} / {num(exp.splits?.evaluation ?? 0)}
									</td>
									<td><code class="sha-inline">{exp.manifestSha256?.slice(0, 16)}…</code></td>
									<td>
										<div class="row-wrap">
											<a class="btn btn-outline btn-sm" href={voiceExportDownloadUrl(exp.id, 'jsonl')} data-sveltekit-reload>JSONL</a>
											<a class="btn btn-outline btn-sm" href={voiceExportDownloadUrl(exp.id, 'tsv')} data-sveltekit-reload>TSV</a>
											<a class="btn btn-outline btn-sm" href={voiceExportDownloadUrl(exp.id, 'hf_metadata')} data-sveltekit-reload>HF metadata.jsonl</a>
											<a class="btn btn-ghost btn-sm" href={voiceExportDownloadUrl(exp.id, 'manifest')} data-sveltekit-reload>Manifest</a>
										</div>
									</td>
								</tr>
							{/each}
						</tbody>
					</table>
				</div>
			{/if}
		</section>
	{/if}
</div>

<style>
	.voice-admin {
		width: 100%;
		min-width: 0;
	}

	.section-head {
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		justify-content: space-between;
		gap: 0.75rem;
	}

	h2,
	h3,
	h4,
	p {
		margin: 0;
	}

	.kpi-grid {
		display: grid;
		grid-template-columns: repeat(auto-fit, minmax(min(185px, 100%), 1fr));
		gap: 0.75rem;
	}

	.kpi-card {
		background: var(--surface-container-low);
		border: 1px solid var(--outline-hairline);
		border-radius: var(--radius-xl);
		padding: 0.95rem 1.1rem;
		display: flex;
		flex-direction: column;
		gap: 0.25rem;
	}

	.loading-row {
		display: flex;
		align-items: center;
		gap: 0.75rem;
		color: var(--ink-secondary);
		font-weight: 500;
	}

	.quick-filter-row {
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		gap: 0.65rem 1rem;
	}

	.export-toggles {
		grid-column: 1 / -1;
		display: flex;
		flex-wrap: wrap;
		gap: 0.65rem;
	}

	.kpi-label {
		font-size: var(--type-meta);
		color: var(--ink-muted);
	}

	.kpi-value {
		font-family: var(--font-display);
		font-size: 1.35rem;
		font-weight: 700;
		color: var(--ink-primary);
		font-variant-numeric: tabular-nums;
	}

	.kpi-value.tone-ok {
		color: var(--status-success);
	}

	.breakdown-grid {
		display: grid;
		grid-template-columns: repeat(auto-fit, minmax(min(270px, 100%), 1fr));
		gap: 1rem;
	}

	.bar-row {
		display: flex;
		flex-direction: column;
		gap: 0.2rem;
	}

	.bar-meta {
		display: flex;
		justify-content: space-between;
		gap: 0.5rem;
		font-size: var(--type-meta);
		color: var(--ink-secondary);
	}

	.bar-track {
		height: 8px;
		border-radius: var(--radius-pill);
		background: var(--surface-well);
		overflow: hidden;
	}

	.bar-fill {
		height: 100%;
		background: var(--accent-primary);
		border-radius: var(--radius-pill);
	}

	.mini-split {
		display: grid;
		grid-template-columns: repeat(auto-fit, minmax(min(130px, 100%), 1fr));
		gap: 0.75rem;
	}

	.subhead {
		display: block;
		font-size: var(--type-meta);
		font-weight: 700;
		color: var(--ink-secondary);
		margin-bottom: 0.25rem;
	}

	.kv-list {
		list-style: none;
		margin: 0;
		padding: 0;
		display: flex;
		flex-direction: column;
		gap: 0.25rem;
		font-size: var(--type-meta);
	}

	.kv-list li {
		display: flex;
		justify-content: space-between;
		gap: 0.5rem;
		color: var(--ink-primary);
	}

	.muted {
		color: var(--ink-muted);
	}

	.small {
		font-size: var(--type-meta);
	}

	.tabular {
		font-variant-numeric: tabular-nums;
	}

	.compact-table th,
	.compact-table td {
		padding: 0.45rem 0.65rem;
		font-size: var(--type-meta);
	}

	.filters-grid {
		display: grid;
		grid-template-columns: repeat(auto-fit, minmax(min(165px, 100%), 1fr));
		gap: 0.6rem;
	}

	.filters-grid select {
		min-height: 40px;
		font-size: 0.88rem;
		padding: 0.45rem 0.65rem;
	}

	.bulk-bar {
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		gap: 0.65rem 1rem;
		padding: 0.75rem 1rem;
		border-radius: var(--radius-xl);
		background: var(--surface-container-low);
		border: 1px solid var(--outline-hairline);
	}

	.bulk-check {
		display: inline-flex;
		align-items: center;
		gap: 0.45rem;
		font-size: var(--type-ui);
		font-weight: 600;
		cursor: pointer;
	}

	.bulk-check input {
		width: 1.05rem;
		height: 1.05rem;
		accent-color: var(--accent-primary);
	}

	.bulk-reason {
		flex: 1 1 13rem;
		min-height: 36px;
		font-size: 0.88rem;
		padding: 0.35rem 0.65rem;
	}

	.split-workspace {
		display: grid;
		grid-template-columns: minmax(0, 1fr);
		gap: 1.25rem;
	}

	@media (min-width: 68rem) {
		.split-workspace {
			grid-template-columns: minmax(0, 5fr) minmax(0, 7fr);
			align-items: start;
		}
	}

	.rec-list {
		list-style: none;
		margin: 0;
		padding: 0.35rem;
		border-radius: var(--radius-xl);
		background: var(--surface-container-low);
		border: 1px solid var(--outline-hairline);
		display: flex;
		flex-direction: column;
		gap: 0.2rem;
	}

	.rec-list li {
		display: flex;
		align-items: center;
		gap: 0.5rem;
		border-radius: var(--radius-lg);
		padding-left: 0.5rem;
		transition: background-color var(--motion-effects-fast);
	}

	.rec-list li.active {
		background: var(--surface-container-lowest);
		box-shadow: var(--shadow-tonal);
	}

	.row-check {
		width: 1.05rem;
		height: 1.05rem;
		accent-color: var(--accent-primary);
		flex-shrink: 0;
	}

	.rec-row-btn {
		flex: 1 1 auto;
		min-width: 0;
		display: flex;
		flex-direction: column;
		gap: 0.3rem;
		padding: 0.7rem 0.5rem;
		border: 0;
		background: transparent;
		color: var(--ink-primary);
		text-align: left;
		cursor: pointer;
	}

	.rec-text {
		font-size: 0.96rem;
		font-weight: 600;
		line-height: 1.45;
		overflow-wrap: anywhere;
	}

	.rec-meta {
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		gap: 0.3rem 0.55rem;
		font-size: 0.78rem;
		color: var(--ink-muted);
	}

	.detail-head {
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		justify-content: space-between;
		gap: 0.5rem;
	}

	.id-code {
		font-size: 0.76rem;
		overflow-wrap: anywhere;
	}

	.audio-panel audio {
		width: 100%;
	}

	.transcript-display {
		font-family: var(--font-display);
		font-size: 1.2rem;
		font-weight: 600;
		line-height: 1.55;
		color: var(--ink-primary);
		overflow-wrap: anywhere;
	}

	.metrics-dl {
		display: grid;
		grid-template-columns: repeat(auto-fit, minmax(min(115px, 100%), 1fr));
		gap: 0.5rem 0.75rem;
		margin: 0;
	}

	.metrics-dl dt {
		font-size: 0.76rem;
		color: var(--ink-muted);
	}

	.metrics-dl dd {
		margin: 0;
		font-size: 0.9rem;
		font-weight: 600;
		color: var(--ink-primary);
	}

	.flag-json {
		margin: 0.45rem 0 0;
		max-height: 10rem;
		overflow: auto;
		font-size: 0.78rem;
	}

	tr.invalidated {
		opacity: 0.6;
	}

	.editor-box {
		padding-top: 0.85rem;
		border-top: 1px solid var(--border-subtle);
	}

	.history-details {
		border-top: 1px solid var(--border-subtle);
		padding-top: 0.75rem;
	}

	.history-details summary {
		cursor: pointer;
		font-weight: 600;
		color: var(--ink-secondary);
	}

	.history-body {
		padding-top: 0.75rem;
	}

	.timeline {
		list-style: none;
		margin: 0.4rem 0 0;
		padding: 0;
	}

	.timeline li {
		padding: 0.5rem 0;
		border-top: 1px solid var(--border-subtle);
		display: flex;
		flex-direction: column;
		gap: 0.18rem;
		font-size: 0.88rem;
	}

	.export-form {
		display: grid;
		grid-template-columns: repeat(auto-fit, minmax(min(240px, 100%), 1fr));
		gap: 0.85rem;
		align-items: end;
	}

	.sha-inline {
		font-size: 0.78rem;
	}

	.self-start {
		align-self: flex-start;
	}
</style>
