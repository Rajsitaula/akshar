<script lang="ts">
	import type { Points } from '$lib/client/api';
	import {
		formatDate,
		formatDelta,
		REASON_LABELS,
		say,
		type BadgeProgress,
		type LedgerRow,
		type Me
	} from '$lib/client/account';
	import type { PagedList } from '$lib/client/pagedList.svelte';
	import { pickText } from '$lib/i18n';
	import { usePreferences } from '$lib/preferences.svelte';
	import BadgeGrid from './BadgeGrid.svelte';
	import LeaderboardForm from './LeaderboardForm.svelte';
	import ListFooter from './ListFooter.svelte';
	import PointsSummary from './PointsSummary.svelte';

	interface Props {
		points: Points | null;
		ledger: PagedList<LedgerRow>;
		badges: BadgeProgress[];
		badgesComplete: boolean;
		me: Me;
		onmechange: (me: Me) => void;
	}

	let { points, ledger, badges, badgesComplete, me, onmechange }: Props = $props();
	const prefs = usePreferences();
	const t = (en: string, ne: string) => pickText(prefs.locale, en, ne);
	const versioned = $derived(ledger.items.some((row) => row.ruleVersion));
</script>

<div class="stack-lg">
	<PointsSummary {points} />

	<section class="stack-md" aria-labelledby="ledger-title">
		<div>
			<h2 id="ledger-title">{t('Points history', 'अंकको इतिहास')}</h2>
			<p>
				{t(
					'The server writes every line and never edits or deletes one. A correction is a new line that reverses an old one.',
					'प्रत्येक लाइन सर्भरले लेख्छ र कहिल्यै सम्पादन वा मेटाउँदैन। सच्याउनु पर्दा पुरानोलाई उल्टाउने नयाँ लाइन थपिन्छ।'
				)}
				{#if !versioned}
					{t(
						'The points rule version of each line is in your data download.',
						'प्रत्येक लाइनको अंक नियम संस्करण तपाईंको डेटा डाउनलोडमा हुन्छ।'
					)}
				{/if}
			</p>
		</div>
		{#if ledger.items.length > 0}
			<div class="table-wrap">
				<table>
					<caption class="sr-only">{t('Points history', 'अंकको इतिहास')}</caption>
					<thead>
						<tr>
							<th scope="col">{t('What happened', 'के भयो')}</th>
							<th scope="col">{t('Balance', 'खाता')}</th>
							<th scope="col" class="number">{t('Points', 'अंक')}</th>
							{#if versioned}<th scope="col">{t('Rules', 'नियम')}</th>{/if}
							<th scope="col">{t('Nepal time', 'नेपाली समय')}</th>
						</tr>
					</thead>
					<tbody>
						{#each ledger.items as row (row.id)}
							<tr>
								<td>{row.reason in REASON_LABELS ? say(prefs.locale, REASON_LABELS[row.reason]) : row.reason}</td>
								<td>
									<span class="badge" class:badge-forest={row.bucket === 'verified'}>
										{row.bucket === 'verified' ? t('Verified', 'प्रमाणित') : t('Pending', 'पर्खाइमा')}
									</span>
								</td>
								<td class="number">{formatDelta(row.delta, prefs.locale)}</td>
								{#if versioned}<td>{row.ruleVersion}</td>{/if}
								<td><time datetime={row.createdAt}>{formatDate(row.createdAt, prefs.locale, true)}</time></td>
							</tr>
						{/each}
					</tbody>
				</table>
			</div>
		{:else if ledger.loaded}
			<p>{t('No points yet. They appear when you contribute while signed in.', 'अझै अंक छैन। साइन इन गरेर योगदान गरेपछि यहाँ देखिन्छ।')}</p>
		{/if}
		<ListFooter list={ledger} />
	</section>

	<section class="stack-md" aria-labelledby="badges-title">
		<h2 id="badges-title">{t('Badges', 'पदक')}</h2>
		<BadgeGrid {badges} complete={badgesComplete} />
	</section>

	<section aria-labelledby="leaderboard-title">
		<h2 id="leaderboard-title">{t('Leaderboard', 'अग्रसूची')}</h2>
		<LeaderboardForm {me} onchange={onmechange} />
	</section>
</div>

<style>
	h2 {
		margin-bottom: 0.4rem;
	}

	p {
		margin: 0;
		max-width: var(--prose-max);
	}

	.number {
		text-align: right;
		font-variant-numeric: tabular-nums;
		white-space: nowrap;
	}

	time {
		white-space: nowrap;
	}
</style>
