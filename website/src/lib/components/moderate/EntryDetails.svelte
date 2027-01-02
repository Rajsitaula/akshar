<!--
  Full history, reports, appeals, and metadata for one entry.
  Kept tucked inside More so the main checking screen stays calm and clear.
-->
<script lang="ts">
	import {
		formatDate,
		formatNumber,
		say,
		STATUS_LABELS,
		type Bilingual,
		type ModerationDetail
	} from '$lib/client/account';
	import { pickText } from '$lib/i18n';
	import { usePreferences } from '$lib/preferences.svelte';
	import { ACTOR_LABELS, REPORT_LABELS, VERDICT_LABELS } from './moderateLogic';

	interface Props {
		detail: ModerationDetail;
	}

	let { detail }: Props = $props();
	const prefs = usePreferences();
	const t = (en: string, ne: string) => pickText(prefs.locale, en, ne);
	const item = $derived(detail.submission);

	const label = (labels: Record<string, Bilingual>, key: string) =>
		Object.hasOwn(labels, key) ? say(prefs.locale, labels[key]) : key;
</script>

<div class="details-body stack-md">
	{#if detail.appeals.length > 0}
		<section class="detail-group">
			<h3>{t('Appeal', 'पुनरावेदन')}</h3>
			<ul class="log">
				{#each detail.appeals as appeal, i (i)}
					<li>
						<span>{appeal.statement ?? t('No statement', 'कुनै भनाइ छैन')}</span>
						<span class="small">
							{formatDate(appeal.createdAt, prefs.locale, true)}
							{#if appeal.outcome}
								·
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
		<section class="detail-group">
			<h3>{t('Reports', 'उजुरी')}</h3>
			<ul class="log">
				{#each detail.reports as report, i (i)}
					<li>
						<span><strong>{label(REPORT_LABELS, report.reason)}</strong> {report.details ?? ''}</span>
						<span class="small">
							{formatDate(report.createdAt, prefs.locale, true)} ·
							{report.resolvedAt ? t('Resolved', 'टुङ्गियो') : t('Open', 'बाँकी')}
						</span>
					</li>
				{/each}
			</ul>
		</section>
	{/if}

	{#if detail.reviews.length > 0}
		<section class="detail-group">
			<h3>{t('Community checks', 'सामुदायिक जाँच')}</h3>
			<ul class="log">
				{#each detail.reviews as review, i (i)}
					<li>
						<span><strong>{label(VERDICT_LABELS, review.verdict)}</strong> {review.comment ?? ''}</span>
						<span class="small">
							{review.signedIn ? t('Signed in', 'साइन इन') : t('Guest', 'अतिथि')},
							{formatDate(review.createdAt, prefs.locale, true)}
						</span>
					</li>
				{/each}
			</ul>
		</section>
	{/if}

	<dl class="facts">
		<div>
			<dt>{t('Sent', 'पठाइएको')}</dt>
			<dd>{formatDate(item.createdAt, prefs.locale, true)}</dd>
		</div>
		<div>
			<dt>{t('Author', 'योगदानकर्ता')}</dt>
			<dd>{item.authorUserId ? t('Signed in', 'साइन इन') : t('Guest', 'अतिथि')}</dd>
		</div>
		<div>
			<dt>{t('Revision', 'संशोधन')}</dt>
			<dd>{formatNumber(item.revision, prefs.locale)}</dd>
		</div>
		<div>
			<dt>{t('Source', 'स्रोत')}</dt>
			<dd>{item.sourceId}</dd>
		</div>
		{#if item.engineVersion}
			<div>
				<dt>{t('Engine', 'इन्जिन')}</dt>
				<dd>{item.engineVersion}</dd>
			</div>
		{/if}
		{#if item.datasetVersion}
			<div>
				<dt>{t('Dataset', 'सङ्ग्रह')}</dt>
				<dd>{item.datasetVersion}</dd>
			</div>
		{/if}
		<div class="wide">
			<dt>ID</dt>
			<dd><code>{item.id}</code></dd>
		</div>
	</dl>

	{#if detail.events.length > 0}
		<section class="detail-group">
			<h3>{t('History', 'इतिहास')}</h3>
			<ol class="log">
				{#each detail.events as event, i (i)}
					<li>
						<span>
							<strong>{label(ACTOR_LABELS, event.actorKind)}</strong>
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
	{/if}
</div>

<style>
	.details-body {
		font-size: 0.88rem;
		color: var(--ink-muted);
	}

	h3 {
		margin: 0 0 0.35rem;
		font-size: 0.92rem;
		font-weight: 700;
		color: var(--ink-primary);
	}

	.small {
		color: var(--ink-muted);
		font-size: 0.82rem;
	}

	.facts {
		margin: 0;
		display: grid;
		grid-template-columns: repeat(auto-fit, minmax(min(7.5rem, 100%), 1fr));
		gap: 0.5rem 0.9rem;
		font-size: 0.85rem;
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
		overflow-wrap: anywhere;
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
		padding: 0.5rem 0;
		border-top: 1px solid var(--outline-hairline);
		font-size: 0.86rem;
		overflow-wrap: anywhere;
		color: var(--ink-primary);
	}
</style>
