<!--
  Roman-Nepali Transliteration Dataset Moderation & Administration Dashboard
  (/moderate -> Roman-Nepali Dataset tab).
  Visible to Moderators and Admins (admin-only pipeline thresholds, trusted-reviewer controls,
  and split-safe dataset export builder gated by session.isAdmin).
-->
<script lang="ts">
	import { onMount, tick } from 'svelte';
	import {
		adminTranslitExportDownloadUrl,
		createAdminTranslitExport,
		editAdminTranslitSentence,
		getAdminTranslitAnalytics,
		getAdminTranslitConfig,
		getAdminTranslitSentence,
		listAdminTranslitExports,
		listAdminTranslitSentences,
		setAdminTranslitState,
		setAdminTrustedReviewer,
		updateAdminTranslitConfig,
		type TranslitAdminAnalytics,
		type TranslitAdminSentenceDetail,
		type TranslitAdminSentenceSummary,
		type TranslitCategory,
		type TranslitDifficulty,
		type TranslitExportBucket,
		type TranslitExportSummary,
		type TranslitPipelineConfig,
		type TranslitRomanVariant,
		type TranslitVerificationStatus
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
	import {
		TRANSLIT_CATEGORIES,
		TRANSLIT_DIFFICULTIES,
		TRANSLIT_EXPORT_BUCKETS,
		TRANSLIT_VERIFICATION_STATUSES,
		translitCategoryLabel
	} from '$lib/translit/taxonomy';

	const prefs = usePreferences();
	const uid = $props.id();
	const t = (en: string, ne: string) => pickText(prefs.locale, en, ne);
	const num = (v: number) => formatNumber(v, prefs.locale);

	// 1. Analytics state
	let analytics = $state<TranslitAdminAnalytics | null>(null);
	let analyticsLoading = $state(true);
	let analyticsError = $state.raw<unknown>(null);
	let trustedBusyId = $state<string | null>(null);

	// 2. Sentence queue & filters state
	let filterStatus = $state<TranslitVerificationStatus | ''>('');
	let filterCategory = $state<TranslitCategory | ''>('');
	let filterDifficulty = $state<TranslitDifficulty | ''>('');
	let filterCodeMix = $state<'true' | 'false' | ''>('');
	let filterAksharDisagrees = $state<'true' | 'false' | ''>('');
	let filterEscalated = $state<'true' | 'false' | ''>('');
	let filterFlagged = $state<'true' | 'false' | ''>('');
	let filterAuditSample = $state<'true' | 'false' | ''>('');
	let filterQuery = $state('');

	const aksharFilterItems = $derived<ConnectedButtonItem[]>([
		{ id: '', label: t('Akshar: Any', 'अक्षर: सबै'), lang: prefs.locale },
		{ id: 'true', label: t('Disagrees', 'असहमत'), lang: prefs.locale },
		{ id: 'false', label: t('Agrees', 'सहमत'), lang: prefs.locale }
	]);

	const codeMixFilterItems = $derived<ConnectedButtonItem[]>([
		{ id: '', label: t('Script: Any', 'भाषा: सबै'), lang: prefs.locale },
		{ id: 'true', label: t('Code-mixed', 'मिश्रित'), lang: prefs.locale },
		{ id: 'false', label: t('Pure Nepali', 'शुद्ध नेपाली'), lang: prefs.locale }
	]);

	let sentences = $state<TranslitAdminSentenceSummary[]>([]);
	let nextCursor = $state<string | null>(null);
	let queueLoading = $state(true);
	let queueError = $state.raw<unknown>(null);

	// 3. Selected sentence detail & inline moderator actions
	let selectedId = $state<string | null>(null);
	let detail = $state<TranslitAdminSentenceDetail | null>(null);
	let detailLoading = $state(false);
	let detailError = $state.raw<unknown>(null);
	let actionFeedback = $state('');
	let actionError = $state.raw<unknown>(null);
	let localActionError = $state('');

	let stateReason = $state('');
	let stateOverride = $state(false);
	let stateBusy = $state(false);

	let editUnicodeText = $state('');
	let editAlternativesText = $state('');
	let editGrammarText = $state('');
	let editNotes = $state('');
	let editUnicodeEl = $state<HTMLTextAreaElement | null>(null);
	let editBusy = $state(false);

	// 4. Admin pipeline config state
	let config = $state<TranslitPipelineConfig>({
		minAgreeingReviews: 2,
		disagreementReviews: 3,
		highConfidenceThreshold: 0.85,
		auditSampleRate: 0.05,
		minReviewMs: 1000,
		maxVocabSharePct: 5.0
	});
	let configLoading = $state(false);
	let configSaving = $state(false);
	let configSaved = $state('');
	let configError = $state<string | null>(null);
	let configApiError = $state.raw<unknown>(null);

	// 5. Admin split-safe exports state
	let exportsList = $state<TranslitExportSummary[]>([]);
	let exportsLoading = $state(false);
	let exportName = $state('akshar-roman-nepali');
	let exportDatasetVersion = $state('ne-translit-2026.1');
	let exportBucket = $state<TranslitExportBucket>('human_verified');
	let exportBusy = $state(false);
	let exportError = $state.raw<unknown>(null);
	let exportCreated = $state<TranslitExportSummary | null>(null);

	let detailSeq = 0;

	function pct(ratio: number | null | undefined): string {
		if (ratio === null || ratio === undefined || !Number.isFinite(ratio)) return '—';
		const val = ratio <= 1 ? ratio * 100 : ratio;
		return `${val.toFixed(1)}%`;
	}

	function entriesOf(record?: Record<string, number>): [string, number][] {
		if (!record) return [];
		return Object.entries(record).sort((a, b) => b[1] - a[1]);
	}

	function normalizeVariant(v: TranslitRomanVariant | string): TranslitRomanVariant {
		if (typeof v === 'string') return { roman: v };
		return v;
	}

	const maxCategoryCount = $derived.by(() => {
		const entries = entriesOf(analytics?.categoryDistribution);
		return entries.length > 0 ? Math.max(1, entries[0][1]) : 1;
	});

	async function loadAnalytics() {
		analyticsLoading = true;
		analyticsError = null;
		try {
			analytics = await getAdminTranslitAnalytics();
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
			const page = await listAdminTranslitSentences({
				status: filterStatus || undefined,
				category: filterCategory || undefined,
				difficulty: filterDifficulty || undefined,
				codeMix: filterCodeMix || undefined,
				aksharDisagrees: filterAksharDisagrees || undefined,
				escalated: filterEscalated || undefined,
				flagged: filterFlagged || undefined,
				auditSample: filterAuditSample || undefined,
				q: filterQuery.trim() || undefined,
				cursor,
				limit: 30
			});
			sentences = cursor ? [...sentences, ...(page.items ?? [])] : (page.items ?? []);
			nextCursor = page.nextCursor ?? null;
			if (!cursor) {
				if (sentences.length > 0 && !sentences.some((s) => s.id === selectedId)) {
					void openSentence(sentences[0].id);
				} else if (sentences.length === 0) {
					selectedId = null;
					detail = null;
				}
			}
		} catch (error) {
			queueError = error;
			session.noteFailure(error);
		} finally {
			queueLoading = false;
		}
	}

	async function openSentence(sentenceId: string) {
		selectedId = sentenceId;
		const seq = ++detailSeq;
		detailLoading = true;
		detailError = null;
		actionError = null;
		localActionError = '';
		try {
			const res = await getAdminTranslitSentence(sentenceId);
			if (seq !== detailSeq) return;
			detail = res;
			editUnicodeText = res.sentence.unicodeText ?? '';
			editAlternativesText = (res.sentence.alternativeUnicodeTargets ?? []).join('\n');
			editGrammarText = res.sentence.correctedGrammarText ?? '';
			editNotes = '';
			stateReason = '';
			stateOverride = false;
		} catch (error) {
			if (seq !== detailSeq) return;
			detailError = error;
			session.noteFailure(error);
		} finally {
			if (seq === detailSeq) detailLoading = false;
		}
	}

	async function changeState(state: TranslitVerificationStatus, clearModeration = false) {
		if (!detail || stateBusy) return;
		localActionError = '';
		actionError = null;
		actionFeedback = '';

		const trimmedReason = stateReason.trim();
		const needsOverrideReason =
			stateOverride && (state === 'TRAINING_APPROVED' || state === 'EVALUATION_RESERVED');
		if (needsOverrideReason && !trimmedReason) {
			localActionError = t(
				'An explicit audit reason is required when using moderator override.',
				'मोडरेटर ओभरराइड प्रयोग गर्दा स्पष्ट कारण लेख्नु अनिवार्य छ।'
			);
			return;
		}

		stateBusy = true;
		const sid = detail.sentence.id;
		try {
			await setAdminTranslitState(sid, {
				state,
				reason: trimmedReason || `Moderator transition to ${state}`,
				clearModeration: clearModeration || undefined,
				override: stateOverride || undefined
			});
			actionFeedback = t(
				`Updated sentence status to ${state}.`,
				`वाक्यको अवस्था ${state} मा अद्यावधिक भयो।`
			);
			stateReason = '';
			stateOverride = false;
			await Promise.all([openSentence(sid), loadQueue(), loadAnalytics()]);
		} catch (error) {
			actionError = error;
			session.noteFailure(error);
		} finally {
			stateBusy = false;
		}
	}

	async function saveModeratorEdit(event: SubmitEvent) {
		event.preventDefault();
		if (!detail || editBusy) return;
		const cleanedUnicode = editUnicodeText.normalize('NFC').replace(/\s+/g, ' ').trim();
		if (!cleanedUnicode) return;

		const alts = Array.from(
			new Set(
				editAlternativesText
					.split('\n')
					.map((line) => line.normalize('NFC').replace(/\s+/g, ' ').trim())
					.filter(Boolean)
			)
		);
		const cleanedGrammar = editGrammarText.normalize('NFC').replace(/\s+/g, ' ').trim();

		editBusy = true;
		actionError = null;
		localActionError = '';
		actionFeedback = '';
		const sid = detail.sentence.id;
		try {
			await editAdminTranslitSentence(sid, {
				unicodeText: cleanedUnicode,
				alternativeUnicodeTargets: alts,
				correctedGrammarText: cleanedGrammar || null,
				notes: editNotes.trim() || undefined
			});
			actionFeedback = t(
				'Appended immutable moderator revision.',
				'अपरिवर्तनीय मोडरेटर संशोधन थपियो।'
			);
			editNotes = '';
			await Promise.all([openSentence(sid), loadQueue()]);
		} catch (error) {
			actionError = error;
			session.noteFailure(error);
		} finally {
			editBusy = false;
		}
	}

	async function toggleTrustedReviewer(userId: string, nextTrusted: boolean) {
		if (!session.isAdmin || trustedBusyId) return;
		trustedBusyId = userId;
		actionError = null;
		actionFeedback = '';
		try {
			await setAdminTrustedReviewer(userId, nextTrusted);
			actionFeedback = nextTrusted
				? t('Granted trusted linguistic reviewer status.', 'विश्वसनीय भाषा समीक्षक दर्जा प्रदान गरियो।')
				: t('Revoked trusted linguistic reviewer status.', 'विश्वसनीय भाषा समीक्षक दर्जा हटाइयो।');
			await loadAnalytics();
		} catch (error) {
			actionError = error;
			session.noteFailure(error);
		} finally {
			trustedBusyId = null;
		}
	}

	async function loadConfig() {
		if (!session.isAdmin) return;
		configLoading = true;
		configApiError = null;
		try {
			const res = await getAdminTranslitConfig();
			if (res?.config) config = { ...config, ...res.config };
		} catch (error) {
			configApiError = error;
			session.noteFailure(error);
		} finally {
			configLoading = false;
		}
	}

	async function saveConfig(event: SubmitEvent) {
		event.preventDefault();
		if (!session.isAdmin || configSaving) return;
		configError = null;
		configApiError = null;
		configSaved = '';

		if (config.highConfidenceThreshold <= 0.5 || config.highConfidenceThreshold > 1) {
			configError = t(
				'High-confidence threshold must be between 0.51 and 1.00.',
				'उच्च विश्वास सीमा 0.51 र 1.00 बीच हुनुपर्छ।'
			);
			return;
		}

		configSaving = true;
		try {
			const res = await updateAdminTranslitConfig({
				minAgreeingReviews: Math.round(Number(config.minAgreeingReviews)),
				disagreementReviews: Math.round(Number(config.disagreementReviews)),
				highConfidenceThreshold: Number(config.highConfidenceThreshold),
				auditSampleRate: Number(config.auditSampleRate),
				minReviewMs: Math.round(Number(config.minReviewMs)),
				maxVocabSharePct: Number(config.maxVocabSharePct)
			});
			if (res?.config) config = { ...config, ...res.config };
			configSaved = t(
				'Transliteration pipeline thresholds updated live.',
				'लिप्यान्तरण पाइपलाइन सीमाहरू तुरुन्त अद्यावधिक भए।'
			);
		} catch (error) {
			configApiError = error;
			session.noteFailure(error);
		} finally {
			configSaving = false;
		}
	}

	async function loadExports() {
		if (!session.isAdmin) return;
		exportsLoading = true;
		try {
			exportsList = (await listAdminTranslitExports()).exports ?? [];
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
			const res = await createAdminTranslitExport({
				name: exportName.trim(),
				datasetVersion: exportDatasetVersion.trim(),
				bucket: exportBucket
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

	async function insertIntoEditUnicode(text: string) {
		const res = insertTextAtCursor(editUnicodeEl, editUnicodeText, text);
		editUnicodeText = res.value;
		await tick();
		if (editUnicodeEl) {
			editUnicodeEl.focus();
			editUnicodeEl.setSelectionRange(res.nextCaret, res.nextCaret);
		}
	}

	async function replaceEditUnicode(text: string) {
		editUnicodeText = text;
		await tick();
		if (editUnicodeEl) {
			editUnicodeEl.focus();
			editUnicodeEl.setSelectionRange(text.length, text.length);
		}
	}

	function handleSearchSubmit(event: SubmitEvent) {
		event.preventDefault();
		void loadQueue();
	}

	onMount(() => {
		void loadAnalytics();
		void loadQueue();
		if (session.isAdmin) {
			void loadConfig();
			void loadExports();
		}
	});
</script>

<div class="translit-admin stack-lg">
	<!-- 1. Analytics Overview (§17 — all 13+ metrics) -->
	<section class="stack-md" aria-labelledby="{uid}-analytics">
		<div class="section-head">
			<div>
				<h2 id="{uid}-analytics">
					{t('Roman-Nepali Transliteration Dataset Analytics', 'रोमन-नेपाली लिप्यान्तरण डेटासेट विश्लेषण')}
				</h2>
				<p class="muted">
					{t(
						'Synthetic and human-verified tiers remain strictly separated. Akshar engine disagreement is diagnostic only.',
						'कृत्रिम र मानव-प्रमाणित तथ्याङ्क कडाइका साथ पृथक् राखिन्छन्। अक्षर इन्जिन असहमति केवल निदानात्मक हो।'
					)}
				</p>
			</div>
			<button
				type="button"
				class="btn btn-outline btn-sm"
				disabled={analyticsLoading}
				onclick={() => void loadAnalytics()}
			>
				{analyticsLoading ? t('Refreshing…', 'ताजा हुँदैछ…') : t('Refresh metrics', 'तथ्याङ्क ताजा गर्नुहोस्')}
			</button>
		</div>

		{#if analyticsError}
			<Notice kind="error">{describeError(analyticsError, prefs.locale)}</Notice>
		{:else if analyticsLoading && !analytics}
			<div class="loading-row" role="status" aria-live="polite">
				<ExpressiveLoadingIndicator size="sm" contained={true} label={t('Loading analytics', 'विश्लेषण लोड हुँदैछ')} />
				<span>{t('Loading dataset analytics…', 'डेटासेट विश्लेषण लोड हुँदैछ…')}</span>
			</div>
		{:else if analytics}
			<div class="kpi-grid">
				<div class="kpi-card">
					<span class="kpi-label">{t('Total pairs', 'कुल जोडी')}</span>
					<strong class="kpi-value">{num(analytics.totalPairs)}</strong>
				</div>
				<div class="kpi-card">
					<span class="kpi-label">{t('Unique Roman / Unicode', 'अद्वितीय रोमन / युनिकोड')}</span>
					<strong class="kpi-value">{num(analytics.uniqueRoman)} / {num(analytics.uniqueUnicode)}</strong>
				</div>
				<div class="kpi-card">
					<span class="kpi-label">{t('Auto-validated (Synthetic)', 'स्वतः प्रमाणित (कृत्रिम)')}</span>
					<strong class="kpi-value">{num(analytics.autoValidated)}</strong>
				</div>
				<div class="kpi-card">
					<span class="kpi-label">{t('Human-verified', 'मानव-प्रमाणित')}</span>
					<strong class="kpi-value tone-ok">{num(analytics.humanVerified)}</strong>
				</div>
				<div class="kpi-card">
					<span class="kpi-label">{t('Human-corrected', 'मानव-सुधारिएको')}</span>
					<strong class="kpi-value tone-ok">{num(analytics.humanCorrected)}</strong>
				</div>
				<div class="kpi-card">
					<span class="kpi-label">{t('Multiple valid targets', 'बहु-मान्य रूप')}</span>
					<strong class="kpi-value">{num(analytics.multipleValidTargets)}</strong>
				</div>
				<div class="kpi-card">
					<span class="kpi-label">{t('Rejected / Quarantined', 'अस्वीकृत / क्वारेन्टाइन')}</span>
					<strong class="kpi-value tone-danger">{num(analytics.rejected)} / {num(analytics.quarantined)}</strong>
				</div>
				<div class="kpi-card">
					<span class="kpi-label">{t('Vocab coverage · Roman diversity', 'शब्दावली · रोमन विविधता')}</span>
					<strong class="kpi-value">
						{num(analytics.vocabCoverageCount)} · {analytics.romanizationDiversityAvg.toFixed(2)}x
					</strong>
				</div>
				<div class="kpi-card">
					<span class="kpi-label">{t('Human verification accuracy', 'मानव प्रमाणीकरण शुद्धता')}</span>
					<strong class="kpi-value tone-ok">{pct(analytics.humanVerificationAccuracy)}</strong>
				</div>
				<div class="kpi-card">
					<span class="kpi-label">{t('Reviewer agreement rate', 'समीक्षक सहमति दर')}</span>
					<strong class="kpi-value">{pct(analytics.reviewerAgreementRate)}</strong>
				</div>
				<div class="kpi-card">
					<span class="kpi-label">{t('Generation error rate', 'उत्पादन त्रुटि दर')}</span>
					<strong class="kpi-value">{pct(analytics.generationErrorRate)}</strong>
				</div>
				<div class="kpi-card">
					<span class="kpi-label">{t('Akshar engine disagreement', 'अक्षर इन्जिन असहमति')}</span>
					<strong class="kpi-value">{pct(analytics.aksharDisagreementRate)}</strong>
				</div>
				<div class="kpi-card">
					<span class="kpi-label">{t('Audit-sample error rate', 'अडिट नमुना त्रुटि दर')}</span>
					<strong class="kpi-value">{pct(analytics.auditSampleErrorRate)}</strong>
				</div>
			</div>

			{#if entriesOf(analytics.byStatus).length > 0}
				<div class="card-subtle stack-xs">
					<span class="subhead">{t('Lifecycle state counts', 'अवस्थाअनुसार सङ्ख्या')}</span>
					<div class="row-wrap">
						{#each entriesOf(analytics.byStatus) as [st, cnt] (st)}
							<span class="badge tabular">{st}: {num(cnt)}</span>
						{/each}
					</div>
				</div>
			{/if}

			<div class="breakdown-grid">
				<!-- Category distribution bars -->
				<div class="card-subtle stack-sm">
					<h3>{t('Category Distribution (23 domains)', 'श्रेणी वितरण (२३ क्षेत्र)')}</h3>
					{#if entriesOf(analytics.categoryDistribution).length === 0}
						<p class="muted">{t('No sentences recorded yet.', 'अझै कुनै वाक्य दर्ता छैन।')}</p>
					{:else}
						<div class="bars-scroll stack-xs">
							{#each entriesOf(analytics.categoryDistribution) as [cat, count] (cat)}
								{@const width = Math.round((count / maxCategoryCount) * 100)}
								<div class="bar-row">
									<div class="bar-meta">
										<span>{translitCategoryLabel(cat, prefs.locale)}</span>
										<strong class="tabular">{num(count)}</strong>
									</div>
									<div class="bar-track">
										<div class="bar-fill" style:width={`${width}%`}></div>
									</div>
								</div>
							{/each}
						</div>
					{/if}
				</div>

				<!-- 30-day Daily Growth table -->
				<div class="card-subtle stack-sm">
					<h3>{t('30-Day Daily Growth', '३०-दिने दैनिक वृद्धि')}</h3>
					{#if !analytics.dailyGrowth || analytics.dailyGrowth.length === 0}
						<p class="muted">{t('No daily activity yet.', 'अझै दैनिक गतिविधि छैन।')}</p>
					{:else}
						<div class="table-wrap compact-table growth-scroll">
							<table>
								<thead>
									<tr>
										<th>{t('Date', 'मिति')}</th>
										<th>{t('Added / Reviews', 'नयाँ / समीक्षा')}</th>
										<th>{t('Verified', 'प्रमाणित')}</th>
										<th>{t('Corrected', 'सुधारिएको')}</th>
									</tr>
								</thead>
								<tbody>
									{#each analytics.dailyGrowth.slice(-30) as day (day.date)}
										<tr>
											<td class="tabular">{day.date}</td>
											<td class="tabular">{num(day.added ?? day.pairs ?? day.reviews ?? 0)}</td>
											<td class="tabular">{num(day.verified)}</td>
											<td class="tabular">{num(day.corrected ?? 0)}</td>
										</tr>
									{/each}
								</tbody>
							</table>
						</div>
					{/if}
				</div>
			</div>

			<!-- Flagged / Reviewer Reliability & Trusted Reviewer table -->
			<div class="card-subtle stack-sm">
				<h3>{t('Reviewer Reliability & Flagged Accounts', 'समीक्षक विश्वसनीयता र चिह्नित खाताहरू')}</h3>
				{#if !analytics.flaggedUsers || analytics.flaggedUsers.length === 0}
					<p class="muted">
						{t('No flagged reviewers right now.', 'अहिले कुनै चिह्नित समीक्षक छैनन्।')}
					</p>
				{:else}
					<div class="table-wrap">
						<table>
							<thead>
								<tr>
									<th>{t('Reviewer', 'समीक्षक')}</th>
									<th>{t('Reliability', 'विश्वसनीयता')}</th>
									<th>{t('Reviews (Ok/Dis)', 'समीक्षा')}</th>
									<th>{t('Rapid flags', 'तीव्र चिह्न')}</th>
									<th>{t('Trusted', 'विश्वसनीय')}</th>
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
										</td>
										<td class="tabular">{u.reviewerReliability.toFixed(2)}</td>
										<td class="tabular">
											{num(u.reviewsTotal)} ({num(u.reviewsAgreed)}/{num(u.reviewsDisagreed)})
										</td>
										<td class="tabular">{num(u.rapidReviewFlags)}</td>
										<td>
											{#if u.isTrustedReviewer}
												<span class="badge badge-forest">{t('Trusted', 'विश्वसनीय')}</span>
											{:else}
												<span class="badge">{t('Standard', 'सामान्य')}</span>
											{/if}
										</td>
										{#if session.isAdmin}
											<td>
												<button
													type="button"
													class="btn btn-outline btn-sm"
													disabled={trustedBusyId !== null}
													onclick={() =>
														void toggleTrustedReviewer(u.userId, !Boolean(u.isTrustedReviewer))}
												>
													{trustedBusyId === u.userId
														? t('Saving…', 'हुँदैछ…')
														: u.isTrustedReviewer
															? t('Revoke trusted', 'हटाउनुहोस्')
															: t('Grant trusted', 'विश्वसनीय बनाउनुहोस्')}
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

	<!-- 2. Filterable Sentence Queue & Detail Inspector -->
	<section class="stack-md" aria-labelledby="{uid}-queue">
		<div class="section-head">
			<h2 id="{uid}-queue">
				{t('Sentence Verification Queue & Detail Inspector', 'वाक्य प्रमाणीकरण लाम र विस्तृत निरीक्षण')}
			</h2>
		</div>

		{#if actionFeedback}
			<Notice kind="ok">{actionFeedback}</Notice>
		{/if}
		{#if localActionError}
			<Notice kind="error">{localActionError}</Notice>
		{/if}
		{#if actionError}
			<Notice kind="error">{describeError(actionError, prefs.locale)}</Notice>
		{/if}

		<!-- Quick Connected Diagnostic & Code-Mix Filters -->
		<div class="quick-filter-row">
			<ConnectedButtonGroup
				items={aksharFilterItems}
				value={filterAksharDisagrees}
				onchange={(next) => {
					filterAksharDisagrees = next as 'true' | 'false' | '';
					void loadQueue();
				}}
				ariaLabel={t('Akshar diagnostic', 'अक्षर असहमति')}
				size="sm"
				variant="tonal"
				wrap={true}
			/>
			<ConnectedButtonGroup
				items={codeMixFilterItems}
				value={filterCodeMix}
				onchange={(next) => {
					filterCodeMix = next as 'true' | 'false' | '';
					void loadQueue();
				}}
				ariaLabel={t('Code-mix filter', 'मिश्रित भाषा')}
				size="sm"
				variant="tonal"
				wrap={true}
			/>
		</div>

		<!-- Filter Bar -->
		<form class="filters-grid" onsubmit={handleSearchSubmit}>
			<select bind:value={filterStatus} onchange={() => void loadQueue()} aria-label={t('Verification status', 'प्रमाणीकरण अवस्था')}>
				<option value="">{t('All 11 statuses', 'सबै ११ अवस्था')}</option>
				{#each TRANSLIT_VERIFICATION_STATUSES as st (st)}
					<option value={st}>{st}</option>
				{/each}
			</select>

			<select bind:value={filterCategory} onchange={() => void loadQueue()} aria-label={t('Category', 'श्रेणी')}>
				<option value="">{t('All 23 categories', 'सबै २३ श्रेणी')}</option>
				{#each TRANSLIT_CATEGORIES as cat (cat.id)}
					<option value={cat.id}>{pickText(prefs.locale, cat.labelEn, cat.labelNe)}</option>
				{/each}
			</select>

			<select bind:value={filterDifficulty} onchange={() => void loadQueue()} aria-label={t('Difficulty', 'कठिनाइ')}>
				<option value="">{t('All difficulties', 'सबै कठिनाइ')}</option>
				{#each TRANSLIT_DIFFICULTIES as diff (diff)}
					<option value={diff}>{diff}</option>
				{/each}
			</select>

			<select bind:value={filterEscalated} onchange={() => void loadQueue()} aria-label={t('Escalated', 'एस्केलेट')}>
				<option value="">{t('Escalated: Any', 'एस्केलेट: जुनसुकै')}</option>
				<option value="true">{t('Escalated only', 'एस्केलेट मात्र')}</option>
			</select>

			<select bind:value={filterFlagged} onchange={() => void loadQueue()} aria-label={t('Moderation flagged', 'मोडरेसन चिह्नित')}>
				<option value="">{t('Flagged: Any', 'चिह्नित: जुनसुकै')}</option>
				<option value="true">{t('Moderation flagged', 'मोडरेसन चिह्नित')}</option>
				<option value="false">{t('Not flagged', 'चिह्न नभएको')}</option>
			</select>

			<select bind:value={filterAuditSample} onchange={() => void loadQueue()} aria-label={t('Audit sample', 'अडिट नमुना')}>
				<option value="">{t('Audit sample: Any', 'अडिट नमुना: जुनसुकै')}</option>
				<option value="true">{t('Audit samples only', 'अडिट नमुना मात्र')}</option>
			</select>

			<div class="search-pair">
				<input
					type="search"
					placeholder={t('Search Roman or Unicode…', 'रोमन वा युनिकोड खोज्नुहोस्…')}
					aria-label={t('Search sentences', 'वाक्य खोज्नुहोस्')}
					bind:value={filterQuery}
				/>
				<button type="submit" class="btn btn-tonal btn-sm">
					{t('Search', 'खोज्नुहोस्')}
				</button>
			</div>
		</form>

		{#if queueError}
			<Notice kind="error">{describeError(queueError, prefs.locale)}</Notice>
		{/if}

		<div class="split-workspace">
			<!-- Left column: Sentence queue -->
			<div class="queue-col stack-sm">
				{#if queueLoading && sentences.length === 0}
					<div class="loading-row" role="status" aria-live="polite">
						<ExpressiveLoadingIndicator size="sm" contained={true} label={t('Loading sentences', 'वाक्य लोड हुँदैछ')} />
						<span>{t('Loading sentences…', 'वाक्यहरू लोड हुँदैछन्…')}</span>
					</div>
				{:else if sentences.length === 0}
					<div class="card-subtle">
						<p class="muted">{t('No sentences match these filters.', 'यी छनोटमा कुनै वाक्य भेटिएन।')}</p>
					</div>
				{:else}
					<ul class="sent-list">
						{#each sentences as s (s.id)}
							<li class:active={selectedId === s.id}>
								<button
									type="button"
									class="sent-row-btn"
									aria-pressed={selectedId === s.id}
									onclick={() => void openSentence(s.id)}
								>
									<span class="sent-roman" lang="en">{s.romanText}</span>
									<span class="sent-unicode" lang="ne">{s.unicodeText}</span>
									<span class="sent-meta">
										<span class="badge">{s.verificationStatus}</span>
										<span class="badge">{translitCategoryLabel(s.category, prefs.locale)}</span>
										{#if s.aksharDisagrees}
											<span class="badge badge-amber">{t('Akshar differs', 'अक्षर फरक')}</span>
										{/if}
										{#if s.moderationFlagged}
											<span class="badge badge-crimson">{t('Flagged', 'चिह्नित')}</span>
										{/if}
										{#if s.escalatedToModerator}
											<span class="badge badge-crimson">{t('Escalated', 'एस्केलेट')}</span>
										{/if}
										{#if s.isAuditSample}
											<span class="badge badge-forest">{t('Audit', 'अडिट')}</span>
										{/if}
										<span class="tabular">v{s.activeRevisionNo} · {num(s.humanReviewCount)} rev</span>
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

			<!-- Right column: Full Detail Inspector -->
			<div class="inspector-col">
				{#if detailLoading}
					<div class="card loading-row" role="status" aria-live="polite">
						<ExpressiveLoadingIndicator size="sm" contained={true} label={t('Loading details', 'विवरण लोड हुँदैछ')} />
						<span>{t('Loading sentence details…', 'वाक्य विवरण लोड हुँदैछ…')}</span>
					</div>
				{:else if detailError}
					<Notice kind="error">{describeError(detailError, prefs.locale)}</Notice>
				{:else if !detail}
					<div class="card">
						<p class="muted">
							{t(
								'Select a sentence to inspect original vs current Unicode, alternatives, Roman variants, Akshar diagnostics, provenance, and audit timeline.',
								'मूल र हालको युनिकोड, वैकल्पिक रूप, रोमन भिन्नता, अक्षर निदान, स्रोत र अडिट इतिहास हेर्न कुनै वाक्य छान्नुहोस्।'
							)}
						</p>
					</div>
				{:else}
					{@const s = detail.sentence}
					<div class="card stack-md">
						<div class="detail-head">
							<div class="row-wrap">
								<span class="badge badge-forest">{s.verificationStatus}</span>
								<span class="badge">{translitCategoryLabel(s.category, prefs.locale)}</span>
								<span class="badge">{s.register}</span>
								<span class="badge">{s.difficulty}</span>
								<span class="badge">split: {s.datasetSplit}</span>
								{#if s.isAuditSample}
									<span class="badge badge-forest">{t('Audit sample', 'अडिट नमुना')}</span>
								{/if}
								{#if s.hasIntentionalTypo}
									<span class="badge badge-amber">{t('Intentional typo', 'नियोजित टाइपो')}</span>
								{/if}
								{#if s.moderationFlagged}
									<span class="badge badge-crimson">{t('Moderation flagged', 'मोडरेसन चिह्नित')}</span>
								{/if}
							</div>
							<code class="id-code">{s.id}</code>
						</div>

						<!-- Immutable Original vs Current Unicode -->
						<div class="card-subtle stack-sm">
							<div class="compare-grid">
								<div class="stack-xs">
									<span class="subhead">{t('Current Roman text', 'हालको रोमन पाठ')}</span>
									<p class="roman-display" lang="en">{s.romanText}</p>
									{#if s.originalRomanText && s.originalRomanText !== s.romanText}
										<span class="muted small">
											{t('Immutable original:', 'अपरिवर्तनीय मूल:')} {s.originalRomanText}
										</span>
									{/if}
								</div>
								<div class="stack-xs">
									<span class="subhead">{t('Current Unicode text', 'हालको युनिकोड पाठ')} (v{s.activeRevisionNo})</span>
									<p class="unicode-display" lang="ne">{s.unicodeText}</p>
									{#if s.originalUnicodeText && s.originalUnicodeText !== s.unicodeText}
										<span class="muted small" lang="ne">
											{t('Immutable original:', 'अपरिवर्तनीय मूल:')} {s.originalUnicodeText}
										</span>
									{/if}
								</div>
							</div>

							{#if s.alternativeUnicodeTargets && s.alternativeUnicodeTargets.length > 0}
								<div class="sub-block">
									<span class="subhead">{t('Alternative valid Unicode targets', 'वैकल्पिक मान्य युनिकोड रूपहरू')}</span>
									<ul class="plain-list">
										{#each s.alternativeUnicodeTargets as alt, idx (`${alt}-${idx}`)}
											<li lang="ne">{alt}</li>
										{/each}
									</ul>
								</div>
							{/if}

							{#if s.correctedGrammarText}
								<div class="sub-block">
									<span class="subhead">
										{t(
											'Separate grammatical polish (does not replace transliteration)',
											'छुट्टै व्याकरण सुधार (लिप्यान्तरण बदल्दैन)'
										)}
									</span>
									<p class="unicode-small" lang="ne">{s.correctedGrammarText}</p>
								</div>
							{/if}

							{#if s.languageSpans && s.languageSpans.length > 0}
								<div class="sub-block">
									<span class="subhead">{t('Language spans (code-mixing)', 'भाषा खण्ड (कोड-मिक्सिङ)')}</span>
									<div class="row-wrap">
										{#each s.languageSpans as span, idx (`${span.text}-${idx}`)}
											<span class="badge badge-forest">
												{span.text} ({span.lang}{span.preserveLatin ? ' · Latin' : ''})
											</span>
										{/each}
									</div>
								</div>
							{/if}
						</div>

						<!-- Roman Variants (with Intentional Typo badges marked separately) -->
						<div class="stack-sm">
							<h3>{t('Roman Variants & Mobile Contributions', 'रोमन भिन्नता र मोबाइल योगदानहरू')}</h3>
							{#if (!s.alternativeRomanVariants || s.alternativeRomanVariants.length === 0) && (!detail.romanContributions || detail.romanContributions.length === 0)}
								<p class="muted">{t('No alternative Roman variants recorded yet.', 'अझै कुनै वैकल्पिक रोमन रूप छैन।')}</p>
							{:else}
								<ul class="variant-list">
									{#each (s.alternativeRomanVariants ?? []).map(normalizeVariant) as rv, idx (`${rv.roman}-${idx}`)}
										<li>
											<span class="variant-text" lang="en">{rv.roman}</span>
											<span class="row-wrap">
												{#if rv.isIntentionalTypo}
													<span class="badge badge-crimson">{t('Intentional typo', 'नियोजित टाइपो')}</span>
												{/if}
												{#if rv.variantType}
													<span class="badge">{rv.variantType}</span>
												{/if}
												{#if rv.source}
													<span class="muted small">{rv.source}</span>
												{/if}
											</span>
										</li>
									{/each}
									{#each detail.romanContributions ?? [] as rc (rc.id)}
										<li>
											<span class="variant-text" lang="en">{rc.romanText}</span>
											<span class="row-wrap">
												<span class="badge badge-forest">{t('Human Mode C', 'मानव विधा C')}</span>
												{#if rc.matchesExisting}
													<span class="badge">{t('Matches existing', 'पहिलेकैसँग मिल्यो')}</span>
												{/if}
												<span class="muted small">{formatDate(rc.createdAt, prefs.locale)}</span>
											</span>
										</li>
									{/each}
								</ul>
							{/if}
						</div>

						<!-- Akshar Diagnostic Output & Provenance -->
						<div class="stack-sm">
							<h3>{t('Akshar Engine Diagnostic & Provenance', 'अक्षर इन्जिन निदान र स्रोत विवरण')}</h3>
							<div class="card-subtle stack-xs">
								<div class="row-wrap">
									<span class={s.aksharDisagrees ? 'badge badge-amber' : 'badge badge-forest'}>
										{s.aksharDisagrees
											? t('Akshar engine disagrees (diagnostic)', 'अक्षर इन्जिन असहमत (निदानात्मक)')
											: t('Akshar engine agrees (diagnostic)', 'अक्षर इन्जिन सहमत (निदानात्मक)')}
									</span>
									{#if s.aksharCer !== null && s.aksharCer !== undefined}
										<span class="badge tabular">Akshar CER: {pct(s.aksharCer)}</span>
									{/if}
									{#if s.aksharEngineVersion}
										<span class="muted small">{s.aksharEngineVersion}</span>
									{/if}
								</div>
								{#if s.aksharEngineOutput}
									<p class="unicode-small" lang="ne">{s.aksharEngineOutput}</p>
								{:else}
									<p class="muted small">{t('No Akshar diagnostic output stored.', 'अक्षर निदान नतिजा सङ्ग्रहित छैन।')}</p>
								{/if}
							</div>

							<dl class="metrics-dl">
								<div><dt>{t('Generation', 'उत्पादन')}</dt><dd>{s.generationMethod} {s.generationModel ? `(${s.generationModel})` : ''}</dd></div>
								<div><dt>{t('Validation', 'प्रमाणीकरण')}</dt><dd>{s.validationMethod || '—'} {s.validationModel ? `(${s.validationModel})` : ''}</dd></div>
								<div><dt>{t('Confidence', 'विश्वास')}</dt><dd class="tabular">{pct(s.confidenceScore)}</dd></div>
								<div><dt>{t('Agreement', 'सहमति')}</dt><dd class="tabular">{pct(s.validatorAgreement)}</dd></div>
								<div><dt>{t('Reviews', 'समीक्षा')}</dt><dd class="tabular">{num(s.humanReviewCount)} / {num(s.requiredReviews ?? 2)}</dd></div>
								<div><dt>{t('License', 'इजाजत')}</dt><dd>{s.license}</dd></div>
							</dl>

							{#if s.qualityFlags && s.qualityFlags.length > 0}
								<div class="row-wrap">
									<span class="subhead">{t('Quality flags:', 'गुणस्तर चिह्न:')}</span>
									{#each s.qualityFlags as qf (qf)}
										<span class="badge badge-amber">{qf}</span>
									{/each}
								</div>
							{/if}
							{#if s.moderationFlags && s.moderationFlags.length > 0}
								<div class="callout callout-crimson">
									<strong>{t('Moderation flags:', 'मोडरेसन चिह्न:')}</strong>
									<pre class="flag-json">{JSON.stringify(s.moderationFlags, null, 2)}</pre>
								</div>
							{/if}
						</div>

						<!-- State Transition Controls -->
						<div class="stack-sm">
							<label for="{uid}-st-reason" class="subhead">
								{t('State transition decision', 'अवस्था परिवर्तन निर्णय')}
							</label>
							<input
								id="{uid}-st-reason"
								type="text"
								placeholder={t(
									'Audit reason (required for override or rejection)…',
									'अडिट कारण (ओभरराइड वा अस्वीकृतिमा अनिवार्य)…'
								)}
								bind:value={stateReason}
							/>
							{#if s.verificationStatus !== 'HUMAN_VERIFIED' && s.verificationStatus !== 'MULTIPLE_VALID_TARGETS' && s.verificationStatus !== 'TRAINING_APPROVED' && s.verificationStatus !== 'EVALUATION_RESERVED'}
								<ExpressiveToggle
									variant="switch"
									checked={stateOverride}
									onchange={(next) => (stateOverride = next)}
									label={t('Explicit moderator override', 'स्पष्ट मोडरेटर ओभरराइड')}
									description={t(
										'Allow Training/Evaluation approval before full human consensus (requires audit reason).',
										'पूर्ण मानव सहमतिअगावै तालिम/मूल्याङ्कन स्वीकृत गर्नुहोस् (अडिट कारण अनिवार्य)।'
									)}
									lang={prefs.locale}
								/>
							{/if}
							<FloatingToolbar variant="standard" ariaLabel={t('Sentence moderation actions', 'वाक्य मोडरेसन कार्य')}>
								<button type="button" class="btn btn-forest btn-sm" disabled={stateBusy} onclick={() => void changeState('TRAINING_APPROVED')}>
									{t('Approve for Training', 'तालिम स्वीकृत')}
								</button>
								<button type="button" class="btn btn-tonal btn-sm" disabled={stateBusy} onclick={() => void changeState('EVALUATION_RESERVED')}>
									{t('Reserve for Evaluation', 'मूल्याङ्कन सुरक्षित')}
								</button>
								<button type="button" class="btn btn-ghost btn-sm" disabled={stateBusy} onclick={() => void changeState('QUARANTINED')}>
									{t('Quarantine', 'क्वारेन्टाइन')}
								</button>
								<button type="button" class="btn btn-ghost btn-sm" disabled={stateBusy} onclick={() => void changeState('REJECTED')}>
									{t('Reject', 'अस्वीकार')}
								</button>
								<button type="button" class="btn btn-ghost btn-sm" disabled={stateBusy} onclick={() => void changeState('PENDING_HUMAN_VERIFICATION', true)}>
									{t('Reopen', 'पुनः खोल्नुहोस्')}
								</button>
							</FloatingToolbar>
						</div>

						<!-- Inline Moderator Transcript & Alternatives Editor -->
						<form class="stack-sm editor-box" onsubmit={saveModeratorEdit}>
							<h3>{t('Append Moderator Unicode / Alternatives Revision', 'मोडरेटर युनिकोड र वैकल्पिक संशोधन थप्नुहोस्')}</h3>
							<p class="muted small">
								{t(
									'Immutable originals are never overwritten; saving appends a new audited revision.',
									'अपरिवर्तनीय मूल पाठ कहिल्यै मेटिँदैन; सुरक्षित गर्दा नयाँ अडिटेड संशोधन थपिन्छ।'
								)}
							</p>
							<div class="form-field">
								<label for="{uid}-edit-uni">{t('Canonical Unicode transliteration', 'मुख्य युनिकोड लिप्यान्तरण')}</label>
								<textarea
									id="{uid}-edit-uni"
									rows="2"
									lang="ne"
									bind:this={editUnicodeEl}
									bind:value={editUnicodeText}
									disabled={editBusy}
									required
								></textarea>
							</div>
							<DevanagariHelperStrip
								defaultOpen={false}
								onInsert={insertIntoEditUnicode}
								onReplace={replaceEditUnicode}
							/>
							<div class="form-field">
								<label for="{uid}-edit-alts">{t('Alternative valid Unicode targets (one per line)', 'वैकल्पिक मान्य युनिकोड रूप (प्रति हरफ एक)')}</label>
								<textarea
									id="{uid}-edit-alts"
									rows="2"
									lang="ne"
									bind:value={editAlternativesText}
									disabled={editBusy}
								></textarea>
							</div>
							<div class="form-field">
								<label for="{uid}-edit-gram">{t('Separate grammatical polish (optional)', 'छुट्टै व्याकरण सुधार (ऐच्छिक)')}</label>
								<input
									id="{uid}-edit-gram"
									type="text"
									lang="ne"
									bind:value={editGrammarText}
									disabled={editBusy}
								/>
							</div>
							<input
								type="text"
								maxlength="400"
								placeholder={t('Revision notes (optional)…', 'संशोधन टिप्पणी (ऐच्छिक)…')}
								bind:value={editNotes}
							/>
							<button type="submit" class="btn btn-primary btn-sm self-start" disabled={editBusy}>
								{editBusy ? t('Saving…', 'सुरक्षित हुँदैछ…') : t('Append moderator revision', 'मोडरेटर संशोधन थप्नुहोस्')}
							</button>
						</form>

						<!-- Revisions, Reviews & Lifecycle Events Timeline -->
						<details class="history-details">
							<summary>
								{t('Revisions, Reviews & Lifecycle Timeline', 'संशोधन, समीक्षा र अवस्था इतिहास')}
								({num(detail.revisions?.length ?? 0)} / {num(detail.reviews?.length ?? 0)} / {num(detail.lifecycleEvents?.length ?? 0)})
							</summary>
							<div class="stack-md history-body">
								{#if detail.revisions && detail.revisions.length > 0}
									<div>
										<h4>{t('Revisions (append-only)', 'संशोधनहरू (अपरिवर्तनीय)')}</h4>
										<ol class="timeline">
											{#each detail.revisions as rev (rev.id)}
												<li>
													<div class="row-wrap">
														<strong>v{rev.revisionNo} ({rev.source})</strong>
														<span class="muted small">{formatDate(rev.createdAt, prefs.locale, true)}</span>
													</div>
													<p lang="ne">{rev.unicodeText}</p>
													{#if rev.notes}<p class="muted small">{rev.notes}</p>{/if}
												</li>
											{/each}
										</ol>
									</div>
								{/if}

								{#if detail.reviews && detail.reviews.length > 0}
									<div>
										<h4>{t('Community Reviews', 'सामुदायिक समीक्षाहरू')}</h4>
										<div class="table-wrap compact-table">
											<table>
												<thead>
													<tr>
														<th>{t('Mode / Verdict', 'विधा / निर्णय')}</th>
														<th>{t('Rev', 'सं.')}</th>
														<th>{t('Proposed', 'प्रस्तावित')}</th>
														<th>{t('Date', 'मिति')}</th>
													</tr>
												</thead>
												<tbody>
													{#each detail.reviews as r (r.id)}
														<tr class:invalidated={Boolean(r.invalidatedAt)}>
															<td>
																<strong>{r.reviewMode}</strong>: {r.verdict}
																{#if r.isTrustedReviewer}
																	<span class="badge badge-forest">{t('Trusted', 'विश्वसनीय')}</span>
																{/if}
															</td>
															<td class="tabular">v{r.revisionNo}</td>
															<td lang="ne">{r.proposedUnicode || r.proposedRoman || (r.acceptedTargets?.length ? r.acceptedTargets.join(' | ') : '—')}</td>
															<td class="tabular">{formatDate(r.createdAt, prefs.locale, true)}</td>
														</tr>
													{/each}
												</tbody>
											</table>
										</div>
									</div>
								{/if}

								{#if detail.lifecycleEvents && detail.lifecycleEvents.length > 0}
									<div>
										<h4>{t('Lifecycle Audit Trail', 'अवस्था अडिट अभिलेख')}</h4>
										<ol class="timeline">
											{#each detail.lifecycleEvents as ev (ev.seq)}
												<li>
													<div class="row-wrap">
														<strong>{ev.actorKind}</strong>
														<span>{ev.fromStatus ? `${ev.fromStatus} → ${ev.toStatus}` : ev.toStatus}</span>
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

	<!-- 3. Pipeline Thresholds & Split-Safe Exports (Admin-only) -->
	{#if session.isAdmin}
		<section class="card stack-md" aria-labelledby="{uid}-cfg">
			<div>
				<h2 id="{uid}-cfg">{t('Transliteration Pipeline Thresholds', 'लिप्यान्तरण पाइपलाइन सीमाहरू')}</h2>
				<p class="muted">
					{t(
						'Live-editable thresholds controlling human consensus, audit sampling rate, rapid-review guards, and vocabulary dominance caps.',
						'मानव सहमति, अडिट नमुना दर, तीव्र समीक्षा रोकथाम र शब्दावली सन्तुलन नियन्त्रण गर्ने प्रत्यक्ष सीमाहरू।'
					)}
				</p>
			</div>

			{#if configLoading}
				<div class="loading-row" role="status" aria-live="polite">
					<ExpressiveLoadingIndicator size="sm" contained={true} label={t('Loading thresholds', 'सीमा लोड हुँदैछ')} />
					<span>{t('Loading pipeline thresholds…', 'पाइपलाइन सीमा लोड हुँदैछ…')}</span>
				</div>
			{:else}
				<form class="stack-md" onsubmit={saveConfig}>
					<div class="cfg-grid">
						<div class="form-field">
							<label for="{uid}-min-agree">{t('Min agreeing reviews', 'न्यूनतम सहमत समीक्षा')}</label>
							<input id="{uid}-min-agree" type="number" min="2" max="5" step="1" bind:value={config.minAgreeingReviews} required />
						</div>
						<div class="form-field">
							<label for="{uid}-disagree-rev">{t('Disagreement reviews required', 'असहमतिमा आवश्यक समीक्षा')}</label>
							<input id="{uid}-disagree-rev" type="number" min="2" max="7" step="1" bind:value={config.disagreementReviews} required />
						</div>
						<div class="form-field">
							<label for="{uid}-hc-thresh">{t('High-confidence threshold', 'उच्च विश्वास सीमा')}</label>
							<input id="{uid}-hc-thresh" type="number" min="0.51" max="1" step="0.01" bind:value={config.highConfidenceThreshold} required />
						</div>
						<div class="form-field">
							<label for="{uid}-audit-rate">{t('Audit sample rate (0–0.5)', 'अडिट नमुना दर (0–0.5)')}</label>
							<input id="{uid}-audit-rate" type="number" min="0" max="0.5" step="0.01" bind:value={config.auditSampleRate} required />
						</div>
						<div class="form-field">
							<label for="{uid}-min-ms">{t('Min review duration (ms)', 'न्यूनतम समीक्षा समय (ms)')}</label>
							<input id="{uid}-min-ms" type="number" min="0" max="30000" step="100" bind:value={config.minReviewMs} required />
						</div>
						<div class="form-field">
							<label for="{uid}-max-vocab">{t('Max vocab share (%)', 'अधिकतम शब्दावली अंश (%)')}</label>
							<input id="{uid}-max-vocab" type="number" min="1" max="50" step="0.5" bind:value={config.maxVocabSharePct} required />
						</div>
					</div>

					{#if configError}<Notice kind="error">{configError}</Notice>{/if}
					{#if configApiError}<Notice kind="error">{describeError(configApiError, prefs.locale)}</Notice>{/if}
					{#if configSaved}<Notice kind="ok">{configSaved}</Notice>{/if}

					<div>
						<button type="submit" class="btn btn-primary" disabled={configSaving}>
							{configSaving
								? t('Saving…', 'सुरक्षित हुँदैछ…')
								: t('Save transliteration thresholds', 'लिप्यान्तरण सीमा सुरक्षित गर्नुहोस्')}
						</button>
					</div>
				</form>
			{/if}
		</section>

		<section class="card stack-md" aria-labelledby="{uid}-exports">
			<div>
				<h2 id="{uid}-exports">{t('Group-Locked Split-Safe Dataset Exports', 'समूह-बद्ध सुरक्षित डेटासेट निकासी')}</h2>
				<p class="muted">
					{t(
						'Exports enforce immutable sentence-group split isolation and never mix synthetic buckets with human-verified or held-out evaluation sets.',
						'निकासीले अपरिवर्तनीय वाक्य-समूह विभाजन कायम राख्छ र कृत्रिम, मानव-प्रमाणित तथा मूल्याङ्कन सेट कहिल्यै मिसाउँदैन।'
					)}
				</p>
			</div>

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
				<div class="form-field">
					<label for="{uid}-exp-bucket">{t('Dataset bucket', 'डेटासेट वर्ग')}</label>
					<select id="{uid}-exp-bucket" bind:value={exportBucket}>
						{#each TRANSLIT_EXPORT_BUCKETS as b (b.id)}
							<option value={b.id}>{pickText(prefs.locale, b.labelEn, b.labelNe)} ({b.id})</option>
						{/each}
					</select>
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
							{t('Build Split-Safe Export', 'सुरक्षित निकासी बनाउनुहोस्')}
						{/if}
					</button>
				</div>
			</form>

			{#if exportCreated}
				<Notice kind="ok">
					{t(
						`Sealed ${exportCreated.name} v${exportCreated.version} (${exportCreated.bucket}, ${num(exportCreated.itemCount)} pairs across ${num(exportCreated.groupCount)} groups).`,
						`${exportCreated.name} v${exportCreated.version} बन्द भयो (${exportCreated.bucket}, ${num(exportCreated.itemCount)} जोडी, ${num(exportCreated.groupCount)} समूह)।`
					)}
				</Notice>
			{/if}

			{#if exportsLoading}
				<div class="loading-row" role="status" aria-live="polite">
					<ExpressiveLoadingIndicator size="sm" contained={true} label={t('Loading exports', 'निकासी लोड हुँदैछ')} />
					<span>{t('Loading exports…', 'निकासी सूची लोड हुँदैछ…')}</span>
				</div>
			{:else if exportsList.length === 0}
				<p class="muted">{t('No sealed transliteration exports yet.', 'अझै कुनै बन्द निकासी छैन।')}</p>
			{:else}
				<div class="table-wrap">
					<table>
						<thead>
							<tr>
								<th>{t('Export / Bucket', 'निकासी / वर्ग')}</th>
								<th>{t('Pairs / Groups', 'जोडी / समूह')}</th>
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
										<div class="muted small">{exp.bucket} · {exp.datasetVersion} · {formatDate(exp.createdAt, prefs.locale)}</div>
									</td>
									<td class="tabular">{num(exp.itemCount)} / {num(exp.groupCount)}</td>
									<td class="tabular">
										{num(exp.splitCounts?.train ?? 0)} / {num(exp.splitCounts?.validation ?? 0)} / {num(exp.splitCounts?.evaluation ?? 0)}
									</td>
									<td><code class="sha-inline">{exp.manifestSha256?.slice(0, 16)}…</code></td>
									<td>
										<div class="row-wrap">
											<a class="btn btn-outline btn-sm" href={adminTranslitExportDownloadUrl(exp.id, 'jsonl')} data-sveltekit-reload>JSONL</a>
											<a class="btn btn-outline btn-sm" href={adminTranslitExportDownloadUrl(exp.id, 'tsv')} data-sveltekit-reload>TSV</a>
											<a class="btn btn-outline btn-sm" href={adminTranslitExportDownloadUrl(exp.id, 'hf_metadata')} data-sveltekit-reload>HF metadata.jsonl</a>
											<a class="btn btn-ghost btn-sm" href={adminTranslitExportDownloadUrl(exp.id, 'manifest')} data-sveltekit-reload>Manifest</a>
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
	.translit-admin {
		width: 100%;
		min-width: 0;
	}

	.stack-xs {
		display: flex;
		flex-direction: column;
		gap: 0.35rem;
	}

	.section-head {
		display: flex;
		flex-wrap: wrap;
		align-items: flex-start;
		justify-content: space-between;
		gap: 0.75rem;
	}

	h2,
	h3,
	h4,
	p {
		margin: 0;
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

	.kpi-label {
		font-size: var(--type-meta);
		color: var(--ink-muted);
	}

	.kpi-value {
		font-family: var(--font-display);
		font-size: 1.3rem;
		font-weight: 700;
		color: var(--ink-primary);
		font-variant-numeric: tabular-nums;
	}

	.kpi-value.tone-ok {
		color: var(--status-success);
	}

	.kpi-value.tone-danger {
		color: var(--status-danger);
	}

	.breakdown-grid {
		display: grid;
		grid-template-columns: repeat(auto-fit, minmax(min(300px, 100%), 1fr));
		gap: 1rem;
	}

	.bars-scroll {
		max-height: 22rem;
		overflow-y: auto;
		padding-right: 0.25rem;
	}

	.growth-scroll {
		max-height: 22rem;
		overflow-y: auto;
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

	.subhead {
		display: block;
		font-size: var(--type-meta);
		font-weight: 700;
		color: var(--ink-secondary);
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
		align-items: center;
	}

	.filters-grid select {
		min-height: 40px;
		font-size: 0.86rem;
		padding: 0.4rem 0.65rem;
	}

	.search-pair {
		display: flex;
		gap: 0.4rem;
		grid-column: span 2;
		min-width: 0;
	}

	@media (max-width: 40rem) {
		.search-pair {
			grid-column: span 1;
		}
	}

	.search-pair input {
		flex: 1 1 auto;
		min-width: 0;
		min-height: 40px;
		padding: 0.4rem 0.65rem;
		font-size: 0.88rem;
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

	.sent-list {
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

	.sent-list li {
		border-radius: var(--radius-lg);
		transition: background-color var(--motion-effects-fast);
	}

	.sent-list li.active {
		background: var(--surface-container-lowest);
		box-shadow: var(--shadow-tonal);
	}

	.sent-row-btn {
		width: 100%;
		display: flex;
		flex-direction: column;
		gap: 0.25rem;
		padding: 0.72rem 0.6rem;
		border: 0;
		background: transparent;
		color: var(--ink-primary);
		text-align: left;
		cursor: pointer;
	}

	.sent-roman {
		font-size: 0.9rem;
		font-weight: 600;
		color: var(--ink-secondary);
		overflow-wrap: anywhere;
	}

	.sent-unicode {
		font-size: 1rem;
		font-weight: 700;
		color: var(--ink-primary);
		line-height: 1.45;
		overflow-wrap: anywhere;
	}

	.sent-meta {
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		gap: 0.3rem 0.5rem;
		font-size: 0.76rem;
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

	.compare-grid {
		display: grid;
		grid-template-columns: repeat(auto-fit, minmax(min(220px, 100%), 1fr));
		gap: 0.85rem;
	}

	.roman-display {
		font-family: var(--font-display);
		font-size: 1.08rem;
		font-weight: 600;
		color: var(--ink-primary);
		overflow-wrap: anywhere;
	}

	.unicode-display {
		font-family: var(--font-display);
		font-size: 1.2rem;
		font-weight: 700;
		line-height: 1.55;
		color: var(--ink-primary);
		overflow-wrap: anywhere;
	}

	.unicode-small {
		font-size: 1rem;
		line-height: 1.55;
		color: var(--ink-primary);
		overflow-wrap: anywhere;
	}

	.sub-block {
		padding-top: 0.55rem;
		border-top: 1px solid var(--border-subtle);
		display: flex;
		flex-direction: column;
		gap: 0.3rem;
	}

	.plain-list {
		margin: 0;
		padding-left: 1.25rem;
		color: var(--ink-primary);
	}

	.variant-list {
		list-style: none;
		margin: 0;
		padding: 0;
		display: flex;
		flex-direction: column;
		gap: 0.45rem;
	}

	.variant-list li {
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		justify-content: space-between;
		gap: 0.4rem 0.75rem;
		padding: 0.5rem 0.75rem;
		border-radius: var(--radius-sm);
		background: var(--surface-subtle);
		border: 1px solid var(--border-subtle);
	}

	.variant-text {
		font-size: 0.94rem;
		font-weight: 500;
		color: var(--ink-primary);
		overflow-wrap: anywhere;
	}

	.metrics-dl {
		display: grid;
		grid-template-columns: repeat(auto-fit, minmax(min(135px, 100%), 1fr));
		gap: 0.5rem 0.75rem;
		margin: 0;
	}

	.metrics-dl dt {
		font-size: 0.76rem;
		color: var(--ink-muted);
	}

	.metrics-dl dd {
		margin: 0;
		font-size: 0.88rem;
		font-weight: 600;
		color: var(--ink-primary);
		overflow-wrap: anywhere;
	}

	.flag-json {
		margin: 0.45rem 0 0;
		max-height: 10rem;
		overflow: auto;
		font-size: 0.78rem;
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
		display: flex;
		flex-direction: column;
		gap: 0.55rem;
	}

	.timeline li {
		padding: 0.55rem 0.75rem;
		border-left: 2px solid var(--border-control);
		background: var(--surface-subtle);
		border-radius: 0 var(--radius-sm) var(--radius-sm) 0;
	}

	tr.invalidated {
		opacity: 0.6;
	}

	.cfg-grid {
		display: grid;
		grid-template-columns: repeat(auto-fit, minmax(min(210px, 100%), 1fr));
		gap: 0.85rem;
	}

	.cfg-grid input[type='number'] {
		width: 100%;
		font-family: inherit;
		font-size: 1rem;
		padding: 0.6rem 0.8rem;
		border-radius: var(--radius-md);
		border: 1px solid var(--border-control);
		background: var(--surface-elevated);
		color: var(--ink-primary);
		font-variant-numeric: tabular-nums;
	}

	.export-form {
		display: grid;
		grid-template-columns: repeat(auto-fit, minmax(min(210px, 100%), 1fr));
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
