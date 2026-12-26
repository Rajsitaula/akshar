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

	interface Props {
		id: string;
		ondecided: (next: { id: string; status: SubmissionStatus; revision: number }) => void;
	}

	let { id, ondecided }: Props = $props();
	const prefs = usePreferences();
	const uid = $props.id();
	const t = (en: string, ne: string) => pickText(prefs.locale, en, ne);

	let detail = $state.raw<ModerationDetail | null>(null);
	let error = $state.raw<unknown>(null);
	let notice = $state('');
	let reason = $state('');
	let busy = $state(false);
	let audioUrl = $state<string | null>(null);
	let gone = false;

	const DECISIONS: Record<Decision, { label: Bilingual; hint: Bilingual }> = {
		accept: {
			label: ['Accept', 'स्वीकार गर्नुहोस्'],
			hint: ['Accept: pending points become verified.', 'स्वीकार: पर्खाइका अंक प्रमाणित हुन्छन्।']
		},
		reject: {
			label: ['Reject', 'अस्वीकार गर्नुहोस्'],
			hint: ['Reject: the author sees your reason and can appeal once.', 'अस्वीकार: योगदानकर्ताले कारण देख्छन् र एक पटक पुनरावेदन गर्न सक्छन्।']
		},
		release: {
			label: ['Release', 'छोड्नुहोस्'],
			hint: ['Release: hand it back to the queue undecided.', 'छोड्ने: निर्णय नगरी लाममा फर्काउने।']
		},
		reopen: {
			label: ['Reopen', 'फेरि खोल्नुहोस्'],
			hint: ['Reopen: reverse the verified points and decide again.', 'फेरि खोल्ने: प्रमाणित अंक फिर्ता गरी फेरि निर्णय गर्ने।']
		}
	};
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
	const recordingId = $derived(typeof item?.payload?.recordingId === 'string' ? item.payload.recordingId : null);
	const reasonLength = $derived([...reason.trim()].length);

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

	async function decide(decision: Decision) {
		if (!item) return;
		busy = true;
		error = null;
		notice = '';
		try {
			// The revision that was read: if the entry has moved on, the server refuses.
			const { submission } = await decideSubmission(id, {
				decision,
				revision: item.revision,
				reason: reason.trim()
			});
			reason = '';
			notice = t('Decision saved.', 'निर्णय सुरक्षित भयो।');
			ondecided(submission);
			await load();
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
</script>

<div class="review stack-md">
	{#if item && detail}
		<div class="head">
			<h2>{say(prefs.locale, MODE_LABELS[item.mode])}</h2>
			<StatusChip status={item.status} />
		</div>
		<EntryText mode={item.mode} payload={item.payload} />

		{#if recordingId}
			<div class="stack-sm">
				{#if audioUrl}
					<!-- svelte-ignore a11y_media_has_caption -->
					<audio controls src={audioUrl}></audio>
				{:else}
					<div>
						<button type="button" class="btn btn-outline btn-sm" disabled={busy} onclick={() => listen(recordingId)}>
							{t('Load recording', 'रेकर्ड लोड गर्नुहोस्')}
						</button>
					</div>
				{/if}
				<p class="small">
					{t(
						'Each time you load a recording, your name, the recording and the time go into the audit log. Reject it if you hear a second person or private information.',
						'प्रत्येक पटक रेकर्ड लोड गर्दा तपाईंको नाम, रेकर्ड र समय अभिलेखमा लेखिन्छ। अर्को व्यक्ति वा निजी जानकारी सुनिए अस्वीकार गर्नुहोस्।'
					)}
				</p>
			</div>
		{/if}

		<dl class="facts">
			<div><dt>{t('Revision', 'संशोधन')}</dt><dd>{formatNumber(item.revision, prefs.locale)}</dd></div>
			<div><dt>{t('Sent', 'पठाइएको')}</dt><dd>{formatDate(item.createdAt, prefs.locale, true)}</dd></div>
			<div>
				<dt>{t('Author', 'योगदानकर्ता')}</dt>
				<dd>{item.authorUserId ? t('Signed in', 'साइन इन गरेको') : t('Anonymous', 'बेनामी')}</dd>
			</div>
			<div><dt>{t('Source', 'स्रोत')}</dt><dd>{item.sourceId}</dd></div>
			{#if item.engineVersion}<div><dt>{t('Engine', 'इन्जिन')}</dt><dd>{item.engineVersion}</dd></div>{/if}
			{#if item.datasetVersion}<div><dt>{t('Dataset', 'सङ्ग्रह')}</dt><dd>{item.datasetVersion}</dd></div>{/if}
			<div class="wide"><dt>ID</dt><dd><code>{item.id}</code></dd></div>
			{#if item.taskId}<div class="wide"><dt>{t('Task ID', 'कार्य ID')}</dt><dd><code>{item.taskId}</code></dd></div>{/if}
		</dl>

		<section class="decision stack-sm" aria-labelledby="{uid}-decide">
			<h3 id="{uid}-decide">{t('Decision', 'निर्णय')}</h3>
			<div aria-live="polite">{#if notice}<Notice kind="ok">{notice}</Notice>{/if}</div>
			{#if error}<Notice kind="error">{describeError(error, prefs.locale)}</Notice>{/if}
			{#if own}
				<Notice>
					{t('This is your own entry, so another moderator has to decide it.', 'यो तपाईंकै प्रविष्टि हो, त्यसैले अर्को मोडरेटरले निर्णय गर्नुपर्छ।')}
				</Notice>
			{:else if decisions.length === 0}
				<p class="small">
					{t(
						`No decision is possible while it is: ${STATUS_LABELS[item.status][0]}.`,
						`यो अवस्थामा निर्णय गर्न मिल्दैन: ${STATUS_LABELS[item.status][1]}।`
					)}
				</p>
			{:else}
				<div class="form-field">
					<label for="{uid}-reason">{t('Reason', 'कारण')}</label>
					<textarea id="{uid}-reason" rows="3" maxlength="600" aria-describedby="{uid}-reason-hint" bind:value={reason}
					></textarea>
					<span class="form-hint" id="{uid}-reason-hint">
						{t('3 to 600 characters. It is kept in the history and shown to the author.', '३ देखि ६०० अक्षर। इतिहासमा रहन्छ र योगदानकर्तालाई देखाइन्छ।')}
					</span>
				</div>
				<ul class="hints">
					{#each decisions as decision (decision)}<li>{say(prefs.locale, DECISIONS[decision].hint)}</li>{/each}
				</ul>
				<div class="row-wrap">
					{#each decisions as decision, index (decision)}
						<button
							type="button"
							class="btn {index === 0 ? 'btn-primary' : 'btn-outline'}"
							disabled={busy || reasonLength < 3}
							onclick={() => decide(decision)}
						>
							{say(prefs.locale, DECISIONS[decision].label)}
						</button>
					{/each}
				</div>
			{/if}
		</section>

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

		<section>
			<h3>{t('Reviews', 'समीक्षा')}</h3>
			{#if detail.reviews.length === 0}
				<p class="small">{t('No reviews yet.', 'अझै समीक्षा छैन।')}</p>
			{:else}
				<ul class="log">
					{#each detail.reviews as review, i (i)}
						<li>
							<span><strong>{label(VERDICTS, review.verdict)}</strong> {review.comment ?? ''}</span>
							<span class="small">
								{t('Revision', 'संशोधन')}
								{formatNumber(review.revision, prefs.locale)},
								{review.signedIn ? t('signed in', 'साइन इन गरेको') : t('anonymous', 'बेनामी')},
								{formatDate(review.createdAt, prefs.locale, true)}
							</span>
						</li>
					{/each}
				</ul>
			{/if}
		</section>

		<section>
			<h3>{t('Audit trail', 'पूरा अभिलेख')}</h3>
			<p class="small">{t('Lines are only ever added.', 'लाइन थपिन्छ मात्र, मेटिँदैन।')}</p>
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
						<span class="small">
							{formatDate(event.createdAt, prefs.locale, true)}
							{#if event.actorKind === 'moderator' && event.actorUserId}<code>{event.actorUserId}</code>{/if}
						</span>
					</li>
				{/each}
			</ol>
		</section>
	{:else if error}
		<Notice kind="error">{describeError(error, prefs.locale)}</Notice>
	{:else}
		<p role="status">{t('Loading.', 'लोड हुँदै।')}</p>
	{/if}
</div>

<style>
	.head {
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		gap: 0.6rem;
	}

	h2 {
		margin: 0;
		font-size: var(--type-h3);
	}

	h3 {
		margin-bottom: 0.4rem;
		font-size: 1.05rem;
		font-weight: 700;
	}

	p {
		margin: 0;
	}

	.small {
		color: var(--ink-muted);
		font-size: 0.88rem;
	}

	audio {
		width: 100%;
	}

	.facts {
		margin: 0;
		display: grid;
		grid-template-columns: repeat(auto-fit, minmax(min(9rem, 100%), 1fr));
		gap: 0.5rem 1rem;
		font-size: 0.92rem;
	}

	.facts .wide {
		grid-column: 1 / -1;
	}

	dt {
		color: var(--ink-muted);
		font-size: 0.85rem;
	}

	dd {
		margin: 0;
	}

	code {
		overflow-wrap: anywhere;
	}

	.decision {
		padding: 1.1rem;
		border-radius: var(--radius-md);
		background: var(--surface-subtle);
	}

	.hints {
		margin: 0;
		padding-left: 1.1rem;
		color: var(--ink-secondary);
		font-size: 0.88rem;
	}

	.log {
		list-style: none;
		margin: 0;
		padding: 0;
	}

	.log li {
		display: grid;
		gap: 0.15rem;
		padding: 0.6rem 0;
		border-top: 1px solid var(--border-subtle);
		font-size: 0.93rem;
		overflow-wrap: anywhere;
	}
</style>
