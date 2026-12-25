<!--
  Copyright (C) 2026 The Akshar Contributors
  Licensed under the Apache License, Version 2.0
-->
<script lang="ts">
	import { tick, untrack } from 'svelte';
	import type { PageData } from './$types';
	import type {
		AbuseReason,
		ContributionKind,
		ContributionRecord,
		ContributionStatus,
		VoteType
	} from '$lib/server/types';
	import DevanagariHelperStrip from '$lib/components/DevanagariHelperStrip.svelte';
	import LabQuickNav from '$lib/components/LabQuickNav.svelte';
	import { insertTextAtCursor } from '$lib/formHelpers';
	import { pickText } from '$lib/i18n';
	import { domainTagLabel } from '$lib/labTaxonomy';
	import { usePreferences } from '$lib/preferences.svelte';

	interface Props {
		data: PageData;
	}

	let { data }: Props = $props();
	const prefs = usePreferences();

	let statusFilter = $state<ContributionStatus | 'all'>(untrack(() => data.initialStatus));
	let kindFilter = $state<ContributionKind | 'all'>(untrack(() => data.initialKind));
	let searchQuery = $state('');
	let items = $state<ContributionRecord[]>(untrack(() => data.items));
	let stats = $state(untrack(() => data.stats));
	let loading = $state(false);
	let feedback = $state<{ type: 'ok' | 'err'; text: string } | null>(null);

	let rationales = $state<Record<string, string>>({});

	let activeCorrectionId = $state<string | null>(null);
	let correctionText = $state('');
	let correctionInputEl = $state<HTMLInputElement | null>(null);

	let activeRejectId = $state<string | null>(null);
	let rejectMode = $state<'reject' | 'flag'>('reject');
	let reportReason = $state<AbuseReason>('spam');
	let reportDetails = $state('');

	async function refreshQueue(
		nextStatus: ContributionStatus | 'all' = statusFilter,
		nextKind: ContributionKind | 'all' = kindFilter,
		nextQuery: string = searchQuery
	) {
		statusFilter = nextStatus;
		kindFilter = nextKind;
		searchQuery = nextQuery;
		loading = true;
		try {
			const params = new URLSearchParams({
				status: nextStatus,
				kind: nextKind
			});
			if (nextQuery.trim()) {
				params.set('q', nextQuery.trim());
			}
			const res = await fetch(`/api/contributions?${params.toString()}`);
			const payload = (await res.json()) as {
				ok: boolean;
				items?: ContributionRecord[];
				stats?: typeof stats;
			};
			if (payload.ok && payload.items) {
				items = payload.items;
				if (payload.stats) stats = payload.stats;
			}
		} finally {
			loading = false;
		}
	}

	function setRationale(id: string, value: string) {
		rationales = { ...rationales, [id]: value };
	}

	function openCorrection(item: ContributionRecord) {
		if (activeCorrectionId === item.id) {
			activeCorrectionId = null;
			return;
		}
		activeCorrectionId = item.id;
		activeRejectId = null;
		correctionText = item.devanagariText;
	}

	function openRejectOrFlag(item: ContributionRecord, mode: 'reject' | 'flag') {
		if (activeRejectId === item.id && rejectMode === mode) {
			activeRejectId = null;
			return;
		}
		activeRejectId = item.id;
		rejectMode = mode;
		activeCorrectionId = null;
	}

	async function insertCorrectionChar(char: string) {
		const { value, nextCaret } = insertTextAtCursor(correctionInputEl, correctionText, char);
		correctionText = value;
		await tick();
		if (correctionInputEl) {
			correctionInputEl.focus();
			correctionInputEl.setSelectionRange(nextCaret, nextCaret);
		}
	}

	async function castVote(id: string, voteType: VoteType) {
		feedback = null;
		const rationale = (rationales[id] ?? '').trim();
		const body: Record<string, string | undefined> = {
			voteType,
			comment: rationale || undefined
		};
		if (voteType === 'correction') {
			body.suggestedCorrection = correctionText;
		}

		const res = await fetch(`/api/contributions/${encodeURIComponent(id)}/vote`, {
			method: 'POST',
			headers: { 'Content-Type': 'application/json' },
			body: JSON.stringify(body)
		});
		const payload = (await res.json()) as {
			ok: boolean;
			errors?: string[];
			contribution?: ContributionRecord;
		};

		if (!res.ok || !payload.ok) {
			feedback = { type: 'err', text: (payload.errors ?? ['Vote failed.']).join(' ') };
			return;
		}

		feedback = {
			type: 'ok',
			text: `Review recorded (${voteType}). Entry is now "${payload.contribution?.status}".`
		};
		activeCorrectionId = null;
		activeRejectId = null;
		correctionText = '';
		setRationale(id, '');
		await refreshQueue();
	}

	async function submitReport(id: string) {
		feedback = null;
		const combinedDetails = reportDetails.trim() || (rationales[id] ?? '').trim();
		const res = await fetch(`/api/contributions/${encodeURIComponent(id)}/report`, {
			method: 'POST',
			headers: { 'Content-Type': 'application/json' },
			body: JSON.stringify({
				reason: reportReason,
				details: combinedDetails || undefined
			})
		});
		const payload = (await res.json()) as {
			ok: boolean;
			errors?: string[];
			contribution?: ContributionRecord;
		};

		if (!res.ok || !payload.ok) {
			feedback = { type: 'err', text: (payload.errors ?? ['Report failed.']).join(' ') };
			return;
		}

		feedback = {
			type: 'ok',
			text: `Abuse report logged (${reportReason}). Status: "${payload.contribution?.status}".`
		};
		activeRejectId = null;
		reportDetails = '';
		setRationale(id, '');
		await refreshQueue();
	}

	function statusBadgeClass(status: ContributionStatus): string {
		if (status === 'verified') return 'badge-forest';
		if (status === 'disputed') return 'badge-amber';
		if (status === 'rejected') return 'badge-crimson';
		return '';
	}
</script>

<svelte:head>
	<title>Community Verification Queue · Akshar Lab</title>
</svelte:head>

<section class="page-header">
	<div class="container">
		<span class="eyebrow">
			{pickText(prefs.locale, 'Peer Review · Consensus Gate', 'सामुदायिक समीक्षा · प्रमाणीकरण चरण')}
		</span>
		<h1>
			{pickText(prefs.locale, 'Community Verification Queue', 'सामुदायिक प्रमाणीकरण लाम')}
		</h1>
		<p class="lead">
			{pickText(
				prefs.locale,
				'Compare Romanized input and proposed Devanagari side-by-side. Entries reach verified automatically after 3 independent confirmations with zero rejections (or via maintainer review). Conflicting votes, correction suggestions, or PII/abuse reports move an entry to disputed.',
				'रोमनाइज्ड इनपुट र प्रस्तावित देवनागरी सँगै दाँजेर समीक्षा गर्नुहोस्। शून्य अस्वीकार सहित ३ स्वतन्त्र सहमतिपछि प्रविष्टि स्वतः प्रमाणित हुन्छ। सुधार सुझाव वा रिपोर्ट आएमा प्रविष्टि विवादित (disputed) श्रेणीमा जान्छ।'
			)}
		</p>
	</div>
</section>

<section class="container stack-lg">
	<LabQuickNav active="verify" />

	<div class="card stack-sm">
		<div class="row-wrap" style="justify-content: space-between;">
			<div class="row-wrap">
				<button
					type="button"
					class={`btn btn-sm ${statusFilter === 'pending' ? 'btn-primary' : 'btn-secondary'}`}
					onclick={() => refreshQueue('pending', kindFilter)}
				>
					{pickText(prefs.locale, 'Pending', 'बाँकी')} ({stats.pending})
				</button>
				<button
					type="button"
					class={`btn btn-sm ${statusFilter === 'verified' ? 'btn-primary' : 'btn-secondary'}`}
					onclick={() => refreshQueue('verified', kindFilter)}
				>
					{pickText(prefs.locale, 'Verified', 'प्रमाणित')} ({stats.verified})
				</button>
				<button
					type="button"
					class={`btn btn-sm ${statusFilter === 'disputed' ? 'btn-primary' : 'btn-secondary'}`}
					onclick={() => refreshQueue('disputed', kindFilter)}
				>
					{pickText(prefs.locale, 'Disputed', 'विवादित')} ({stats.disputed})
				</button>
				<button
					type="button"
					class={`btn btn-sm ${statusFilter === 'rejected' ? 'btn-primary' : 'btn-secondary'}`}
					onclick={() => refreshQueue('rejected', kindFilter)}
				>
					{pickText(prefs.locale, 'Rejected', 'अस्वीकृत')} ({stats.rejected})
				</button>
			</div>

			<div class="row-wrap">
				<label for="verify-search" class="sr-only">Search queue</label>
				<input
					id="verify-search"
					type="search"
					bind:value={searchQuery}
					placeholder={pickText(prefs.locale, 'Search word or note...', 'शब्द वा टिप्पणी खोज्नुहोस्...')}
					style="width: 200px; padding: 0.42rem 0.7rem;"
					onkeydown={(e) => {
						if (e.key === 'Enter') {
							e.preventDefault();
							refreshQueue(statusFilter, kindFilter, searchQuery);
						}
					}}
				/>
				<label for="kind-filter" class="sr-only">Filter by type</label>
				<select
					id="kind-filter"
					value={kindFilter}
					onchange={(e) =>
						refreshQueue(
							statusFilter,
							(e.currentTarget as HTMLSelectElement).value as ContributionKind | 'all'
						)}
					style="width: auto; padding: 0.42rem 0.7rem;"
				>
					<option value="all">{pickText(prefs.locale, 'All types', 'सबै प्रकार')}</option>
					<option value="transliteration">
						{pickText(prefs.locale, 'Transliteration', 'रोमनाइज्ड जोडी')}
					</option>
					<option value="dictionary">{pickText(prefs.locale, 'Dictionary', 'शब्दकोष')}</option>
					<option value="sentence">{pickText(prefs.locale, 'Sentences', 'वाक्यहरू')}</option>
				</select>
			</div>
		</div>
	</div>

	{#if feedback}
		<div
			class={`callout ${feedback.type === 'ok' ? 'callout-forest' : 'callout-crimson'}`}
			role="status"
		>
			{feedback.text}
		</div>
	{/if}

	{#if loading}
		<div class="card">{pickText(prefs.locale, 'Loading queue...', 'लाम लोड हुँदैछ...')}</div>
	{:else if items.length === 0}
		<div class="card stack-sm">
			<h3>{pickText(prefs.locale, 'No entries in this filter', 'यस छनोटमा कुनै प्रविष्टि छैन')}</h3>
			<p style="margin: 0;">
				{pickText(
					prefs.locale,
					`There are currently no "${statusFilter}" entries matching your selection.`,
					`हाल "${statusFilter}" अवस्थामा मिल्ने कुनै प्रविष्टि छैन।`
				)}
				<a href="/lab/transliteration">
					{pickText(prefs.locale, 'Submit a new transliteration pair', 'नयाँ रोमनाइज्ड जोडी पठाउनुहोस्')}
				</a>
			</p>
		</div>
	{:else}
		<div class="stack-md">
			{#each items as item (item.id)}
				<article class="card stack-md">
					<div class="row-wrap" style="justify-content: space-between;">
						<div class="row-wrap">
							<span class="badge">{item.kind}</span>
							<span class={`badge ${statusBadgeClass(item.status)}`}>{item.status}</span>
							{#if item.sentenceTag}
								<span class="badge">{domainTagLabel(item.sentenceTag, prefs.locale)}</span>
							{/if}
						</div>
						<div class="row-wrap" style="font-size: 0.84rem; color: var(--text-muted);">
							<span>✓ {item.confirmCount} {pickText(prefs.locale, 'confirm', 'सही')}</span>
							<span>·</span>
							<span>✕ {item.rejectCount} {pickText(prefs.locale, 'reject', 'अस्वीकार')}</span>
							{#if item.reportCount > 0}
								<span>·</span>
								<span style="color: var(--accent);">⚑ {item.reportCount} {pickText(prefs.locale, 'report', 'रिपोर्ट')}</span>
							{/if}
						</div>
					</div>

					<div class="compare-grid">
						<div class="compare-pane">
							<span class="pane-label">
								{pickText(prefs.locale, 'Romanized Input (रोमनाइज्ड)', 'रोमनाइज्ड इनपुट')}
							</span>
							{#if item.romanizedInput}
								<div class="roman-display"><code>{item.romanizedInput}</code></div>
							{:else}
								<div class="form-hint">
									{pickText(prefs.locale, 'No Romanized input provided', 'रोमनाइज्ड इनपुट दिइएको छैन')}
								</div>
							{/if}

							{#if item.alternativeSpellings.length > 0}
								<div class="alt-block">
									<span class="pane-sublabel">
										{pickText(prefs.locale, 'Alternative Spellings:', 'वैकल्पिक हिज्जेहरू:')}
									</span>
									<div class="row-wrap" style="gap: 0.35rem;">
										{#each item.alternativeSpellings as alt (alt)}
											<span class="variant-pill deva">{alt}</span>
										{/each}
									</div>
								</div>
							{/if}
						</div>

						<div class="compare-pane compare-pane-deva">
							<span class="pane-label">
								{pickText(
									prefs.locale,
									'Proposed Devanagari (प्रस्तावित देवनागरी)',
									'प्रस्तावित देवनागरी'
								)}
							</span>
							<div class="deva deva-line">{item.devanagariText}</div>
							{#if item.meaningPos}
								<div class="form-hint" style="margin-top: 0.35rem;">
									<strong>{pickText(prefs.locale, 'Meaning / POS:', 'अर्थ / शब्द वर्ग:')}</strong>
									{item.meaningPos}
								</div>
							{/if}
						</div>
					</div>

					{#if item.usageExample || item.contextNote}
						<div class="context-box stack-sm">
							{#if item.usageExample}
								<div class="deva" style="font-size: 0.94rem;">
									<strong>
										{pickText(prefs.locale, 'Context / Usage Sentence:', 'सन्दर्भ / उदाहरण वाक्य:')}
									</strong>
									{item.usageExample}
								</div>
							{/if}
							{#if item.contextNote}
								<div class="form-hint" style="font-size: 0.88rem;">
									<strong>{pickText(prefs.locale, 'Contributor Note:', 'सन्दर्भ टिप्पणी:')}</strong>
									{item.contextNote}
								</div>
							{/if}
						</div>
					{/if}

					<div class="review-bar stack-sm">
						<div class="form-field">
							<label for={`rationale-${item.id}`} class="rationale-label">
								{pickText(
									prefs.locale,
									'Reviewer Rationale (Optional - attached to Verify, Correction, or Reject)',
									'समीक्षा कारण (ऐच्छिक - सही, सुधार वा अस्वीकारसँगै रेकर्ड हुन्छ)'
								)}
							</label>
							<input
								id={`rationale-${item.id}`}
								type="text"
								maxlength="300"
								value={rationales[item.id] ?? ''}
								oninput={(e) => setRationale(item.id, (e.currentTarget as HTMLInputElement).value)}
								placeholder={pickText(
									prefs.locale,
									'e.g. Standard Nepali hraswa/dirgha spelling confirmed, or explain why it needs fixing',
									'जस्तै: मानक नेपाली हिज्जे सही छ, वा किन सुधार आवश्यक छ लेख्नुहोस्'
								)}
							/>
						</div>

						<div class="row-wrap" style="justify-content: space-between;">
							<span class="form-hint">
								By {item.isAnonymous || !item.contributorHandle ? 'anonymous' : `@${item.contributorHandle}`}
								· ID <code>{item.id}</code>
							</span>

							<div class="row-wrap">
								{#if item.status !== 'rejected'}
									<button
										type="button"
										class="btn btn-sm btn-forest"
										onclick={() => castVote(item.id, 'verify')}
									>
										✓ Verify (सही)
									</button>
									<button
										type="button"
										class="btn btn-sm btn-secondary"
										onclick={() => openCorrection(item)}
									>
										✎ Needs Correction (सुधार)
									</button>
									<button
										type="button"
										class="btn btn-sm btn-ghost"
										onclick={() => castVote(item.id, 'unsure')}
									>
										? I do not know (थाहा छैन)
									</button>
									<button
										type="button"
										class="btn btn-sm btn-ghost"
										onclick={() => openRejectOrFlag(item, 'reject')}
									>
										✕ Reject / Flag (अस्वीकार)
									</button>
								{:else}
									<button
										type="button"
										class="btn btn-sm btn-ghost"
										onclick={() => openRejectOrFlag(item, 'flag')}
									>
										⚑ Flag Abuse / PII (रिपोर्ट)
									</button>
								{/if}
							</div>
						</div>
					</div>

					{#if activeCorrectionId === item.id}
						<div class="card-subtle stack-sm">
							<div class="form-field">
								<label for={`corr-${item.id}`}>
									{pickText(
										prefs.locale,
										'Suggested Correction (Devanagari or Romanized) *',
										'प्रस्तावित सुधार (देवनागरी वा रोमनाइज्ड) *'
									)}
								</label>
								<input
									id={`corr-${item.id}`}
									bind:this={correctionInputEl}
									type="text"
									class="deva"
									bind:value={correctionText}
									placeholder={pickText(
										prefs.locale,
										'Enter corrected Nepali Devanagari or Romanized spelling',
										'सही नेपाली देवनागरी वा रोमनाइज्ड हिज्जे लेख्नुहोस्'
									)}
									maxlength="300"
								/>
							</div>
							<DevanagariHelperStrip
								defaultOpen={false}
								targetLabel={pickText(prefs.locale, 'Inserts into correction', 'सुधारमा थपिन्छ')}
								onInsert={insertCorrectionChar}
							/>
							<div class="row-wrap">
								<button
									type="button"
									class="btn btn-sm btn-primary"
									onclick={() => castVote(item.id, 'correction')}
								>
									{pickText(prefs.locale, 'Submit Correction (सुधार)', 'सुधार पठाउनुहोस्')}
								</button>
								<button
									type="button"
									class="btn btn-sm btn-ghost"
									onclick={() => (activeCorrectionId = null)}
								>
									{pickText(prefs.locale, 'Cancel', 'रद्द गर्नुहोस्')}
								</button>
							</div>
						</div>
					{/if}

					{#if activeRejectId === item.id}
						<div class="card-subtle stack-sm">
							{#if item.status !== 'rejected'}
								<div class="row-wrap">
									<button
										type="button"
										class={`btn btn-sm ${rejectMode === 'reject' ? 'btn-primary' : 'btn-secondary'}`}
										onclick={() => (rejectMode = 'reject')}
									>
										✕ Reject Entry (अस्वीकार)
									</button>
									<button
										type="button"
										class={`btn btn-sm ${rejectMode === 'flag' ? 'btn-primary' : 'btn-secondary'}`}
										onclick={() => (rejectMode = 'flag')}
									>
										⚑ Flag Abuse / PII (रिपोर्ट)
									</button>
								</div>
							{/if}

							{#if rejectMode === 'reject' && item.status !== 'rejected'}
								<p style="margin: 0; font-size: 0.88rem;">
									{pickText(
										prefs.locale,
										'Use Reject when the linguistic mapping itself is inaccurate or non-Nepali. Add a brief reviewer rationale above so maintainers understand your decision.',
										'यदि रोमनाइज्ड वा देवनागरी हिज्जे गलत छ भने अस्वीकार प्रयोग गर्नुहोस्। माथिको समीक्षा कारण बक्समा छोटो कारण लेख्नुहोस्।'
									)}
								</p>
								<div class="row-wrap">
									<button
										type="button"
										class="btn btn-sm btn-primary"
										onclick={() => castVote(item.id, 'reject')}
									>
										✕ Confirm Reject (अस्वीकार)
									</button>
									<button
										type="button"
										class="btn btn-sm btn-ghost"
										onclick={() => (activeRejectId = null)}
									>
										{pickText(prefs.locale, 'Cancel', 'रद्द गर्नुहोस्')}
									</button>
								</div>
							{:else}
								<div class="form-field">
									<label for={`rep-reason-${item.id}`}>
										{pickText(prefs.locale, 'Flag Reason *', 'रिपोर्ट कारण *')}
									</label>
									<select id={`rep-reason-${item.id}`} bind:value={reportReason}>
										<option value="spam">{pickText(prefs.locale, 'Spam / Nonsense', 'स्पाम / निरर्थक')}</option>
										<option value="pii">{pickText(prefs.locale, 'Contains Personal Info (PII - immediate quarantine)', 'व्यक्तिगत विवरण छ (तुरुन्त क्वारेन्टाइन)')}</option>
										<option value="abusive">{pickText(prefs.locale, 'Abusive / Harassment', 'अभद्र / दुर्व्यवहार')}</option>
										<option value="wrong_language">{pickText(prefs.locale, 'Not Nepali / Wrong Language', 'नेपाली होइन / फरक भाषा')}</option>
										<option value="copyright">{pickText(prefs.locale, 'Copyrighted Source Material', 'प्रतिलिपि अधिकारयुक्त सामग्री')}</option>
										<option value="other">{pickText(prefs.locale, 'Other Policy Issue', 'अन्य नीति समस्या')}</option>
									</select>
								</div>
								<div class="form-field">
									<label for={`rep-details-${item.id}`}>
										{pickText(prefs.locale, 'Flag Details (Optional)', 'विस्तृत विवरण (ऐच्छिक)')}
									</label>
									<input
										id={`rep-details-${item.id}`}
										type="text"
										bind:value={reportDetails}
										placeholder={pickText(
											prefs.locale,
											'Briefly describe the policy or privacy issue',
											'नीति वा गोपनीयता समस्या छोटकरीमा लेख्नुहोस्'
										)}
										maxlength="400"
									/>
								</div>
								<div class="row-wrap">
									<button
										type="button"
										class="btn btn-sm btn-primary"
										onclick={() => submitReport(item.id)}
									>
										⚑ Submit Abuse Flag (रिपोर्ट)
									</button>
									<button
										type="button"
										class="btn btn-sm btn-ghost"
										onclick={() => (activeRejectId = null)}
									>
										{pickText(prefs.locale, 'Cancel', 'रद्द गर्नुहोस्')}
									</button>
								</div>
							{/if}
						</div>
					{/if}
				</article>
			{/each}
		</div>
	{/if}
</section>

<style>
	.compare-grid {
		display: grid;
		grid-template-columns: repeat(2, minmax(0, 1fr));
		gap: 0.9rem;
	}

	.compare-pane {
		display: flex;
		flex-direction: column;
		gap: 0.45rem;
		padding: 0.85rem 1rem;
		border-radius: var(--radius-sm);
		border: 1px solid var(--border);
		background: var(--bg-subtle);
	}

	.compare-pane-deva {
		border-color: var(--border-strong);
		background: var(--bg-elevated);
	}

	.pane-label {
		font-size: 0.74rem;
		font-weight: 700;
		text-transform: uppercase;
		letter-spacing: 0.04em;
		color: var(--text-muted);
	}

	.pane-sublabel {
		font-size: 0.78rem;
		font-weight: 650;
		color: var(--text-muted);
	}

	.roman-display {
		font-size: 1.08rem;
		word-break: break-word;
	}

	.deva-line {
		font-size: 1.45rem;
		font-weight: 700;
		color: var(--text);
		word-break: break-word;
	}

	.alt-block {
		display: flex;
		flex-direction: column;
		gap: 0.3rem;
		margin-top: 0.25rem;
		padding-top: 0.45rem;
		border-top: 1px dashed var(--border-strong);
	}

	.variant-pill {
		display: inline-flex;
		align-items: center;
		padding: 0.14rem 0.52rem;
		border-radius: 999px;
		font-size: 0.82rem;
		font-weight: 600;
		background: var(--bg-elevated);
		border: 1px solid var(--border-strong);
		color: var(--text);
	}

	.context-box {
		padding: 0.75rem 0.95rem;
		border-radius: var(--radius-sm);
		border-left: 3px solid var(--accent);
		background: var(--bg-subtle);
	}

	.review-bar {
		padding-top: 0.35rem;
		border-top: 1px solid var(--border);
	}

	.rationale-label {
		font-size: 0.8rem;
		font-weight: 650;
		color: var(--text-muted);
	}

	@media (max-width: 720px) {
		.compare-grid {
			grid-template-columns: 1fr;
		}
	}
</style>
