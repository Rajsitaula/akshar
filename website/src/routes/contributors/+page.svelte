<script lang="ts">
	import type { PageData } from './$types';
	import { pickText } from '$lib/i18n';
	import { usePreferences } from '$lib/preferences.svelte';
	import { githubBlobUrl } from '$lib/releases';

	interface Props {
		data: PageData;
	}

	let { data }: Props = $props();
	const prefs = usePreferences();
</script>

<svelte:head>
	<title>{pickText(prefs.locale, 'Contributors and AI Policy: Akshar', 'योगदानकर्ता र AI नीति: अक्षर')}</title>
	<meta
		name="description"
		content={pickText(
			prefs.locale,
			'Credits to FlorisBoard contributors, Akshar transparent AI-assisted development statement, and verified Language Lab contributors.',
			'FlorisBoard योगदानकर्ताहरूलाई श्रेय, अक्षरको पारदर्शी AI-सहायता नीति र भाषा ल्याबका प्रमाणित योगदानकर्ताहरू।'
		)}
	/>
</svelte:head>

<section class="page-header">
	<div class="container">
		<h1>{pickText(prefs.locale, 'Contributors', 'योगदानकर्ताहरू')}</h1>
		<p class="lead">
			{pickText(
				prefs.locale,
				'Akshar stands on the work of open-source keyboard engineers, Nepali linguists, Bakaman typists, and community reviewers who verify every word and mapping.',
				'अक्षर खुला स्रोत किबोर्ड इन्जिनियर, नेपाली भाषाविद्, बकमान टाइपिस्ट र हरेक शब्द तथा म्यापिङ रुजु गर्ने सामुदायिक समीक्षकहरूको परिश्रममा उभिएको छ।'
			)}
		</p>
	</div>
</section>

<div class="container stack-xl contributors-body">
	<div class="grid-2">
		<article class="card stack-sm">
			<span class="badge badge-crimson" style="align-self: flex-start;">
				{pickText(prefs.locale, 'Upstream foundation', 'मूल आधार')}
			</span>
			<h2 style="margin: 0; font-size: var(--type-h2);">
				{pickText(prefs.locale, 'FlorisBoard contributors', 'FlorisBoard योगदानकर्ताहरू')}
			</h2>
			<p class="card-copy">
				{pickText(
					prefs.locale,
					'Akshar preserves FlorisBoard’s original Git history, copyright notices, and Apache License 2.0 attribution starting from upstream commit 2a44855c. We thank Patrick Goldinger and every upstream FlorisBoard contributor whose engineering made the Android base possible.',
					'अक्षरले कमिट 2a44855c देखिको FlorisBoard को मूल Git इतिहास, प्रतिलिपि अधिकार सूचना र Apache License 2.0 श्रेय सुरक्षित राखेको छ। हामी Patrick Goldinger र सम्पूर्ण FlorisBoard योगदानकर्ताहरूप्रति आभारी छौं।'
				)}
			</p>
			<p class="card-copy">
				{pickText(
					prefs.locale,
					'Akshar is independently maintained and is not affiliated with, sponsored by, or endorsed by the FlorisBoard project.',
					'अक्षर स्वतन्त्र रूपमा सञ्चालित छ र FlorisBoard परियोजनासँग आबद्ध, प्रायोजित वा समर्थित छैन।'
				)}
			</p>
		</article>

		<article class="card stack-sm">
			<span class="badge badge-forest" style="align-self: flex-start;">
				{pickText(prefs.locale, 'Transparent engineering', 'पारदर्शी इन्जिनियरिङ')}
			</span>
			<h2 style="margin: 0; font-size: var(--type-h2);">
				{pickText(prefs.locale, 'AI-assisted development statement', 'AI-सहायता विकास वक्तव्य')}
			</h2>
			<blockquote class="policy-quote">
				{pickText(
					prefs.locale,
					'Built with AI. Maintained by humans. Open to everyone.',
					'AI को सहायतामा निर्मित। मानवद्वारा सञ्चालित। सबैका लागि खुला।'
				)}
			</blockquote>
			<p class="card-copy">
				{pickText(
					prefs.locale,
					'Human maintainers remain accountable for code correctness, security, privacy, licensing compliance, and Nepali linguistic review. Out of respect for FlorisBoard’s human-only policy, AI-assisted work from Akshar is never submitted upstream.',
					'कोड शुद्धता, सुरक्षा, गोपनीयता, इजाजतपत्र पालना र नेपाली भाषिक समीक्षाको पूर्ण जिम्मेवारी मानव मेन्टेनरहरूकै हुन्छ। FlorisBoard को मानव-मात्र नीतिको सम्मान गर्दै अक्षरको AI-सहायता कार्य त्यहाँ पठाइँदैन।'
				)}
			</p>
			<div>
				<a
					href={githubBlobUrl(data.siteConfig.githubRepoUrl, 'AI_POLICY.md')}
					target="_blank"
					rel="noopener noreferrer"
					class="btn btn-sm btn-outline"
				>
					AI_POLICY.md
				</a>
			</div>
		</article>
	</div>

	<section class="stack-md" aria-labelledby="leaderboard-heading">
		<div class="row-between">
			<div>
				<h2 id="leaderboard-heading" style="margin: 0;">
					{pickText(
						prefs.locale,
						'Verified Language Lab contributors',
						'प्रमाणित भाषा ल्याब योगदानकर्ताहरू'
					)}
				</h2>
				<p class="muted-copy">
					{pickText(
						prefs.locale,
						`Counts reflect verified, non-anonymous CC0-1.0 contributions (${data.stats.storageMode === 'postgres' ? 'PostgreSQL' : 'In-Memory Dev Store'}).`,
						`गणनामा प्रमाणित तथा नाम सहितका CC0-1.0 योगदानहरू समावेश छन् (${data.stats.storageMode === 'postgres' ? 'PostgreSQL' : 'मेमोरी स्टोर'})।`
					)}
				</p>
			</div>
			<a href="/lab" class="btn btn-sm btn-primary">
				{pickText(prefs.locale, 'Contribute in Lab', 'ल्याबमा योगदान गर्नुहोस्')}
			</a>
		</div>

		{#if data.stats.leaderboard.length === 0}
			<div class="surface-note">
				<p class="muted-copy">
					{pickText(
						prefs.locale,
						'No verified named contributors are recorded yet in this instance. Anonymous submissions remain deeply valued and help grow open Nepali datasets without attaching public handles.',
						'यस प्रणालीमा हालसम्म नाम सहितका प्रमाणित योगदानकर्ता दर्ता भएका छैनन्। सार्वजनिक नाम नराखी गरिएका योगदानहरू पनि उत्तिकै महत्वपूर्ण छन्।'
					)}
				</p>
			</div>
		{:else}
			<div class="table-wrap">
				<table>
					<thead>
						<tr>
							<th>{pickText(prefs.locale, 'Rank', 'स्थान')}</th>
							<th>{pickText(prefs.locale, 'Handle', 'ह्यान्डल')}</th>
							<th>{pickText(prefs.locale, 'Verified total', 'जम्मा प्रमाणित')}</th>
							<th>{pickText(prefs.locale, 'Transliteration', 'रूपान्तरण')}</th>
							<th>{pickText(prefs.locale, 'Dictionary', 'शब्दकोश')}</th>
							<th>{pickText(prefs.locale, 'Sentences', 'वाक्य')}</th>
						</tr>
					</thead>
					<tbody>
						{#each data.stats.leaderboard as row, index (row.handle)}
							<tr>
								<td class="tabular"><strong>{index + 1}</strong></td>
								<td><code>@{row.handle}</code></td>
								<td class="tabular"><strong>{row.verifiedCount}</strong></td>
								<td class="tabular">{row.transliterationCount}</td>
								<td class="tabular">{row.dictionaryCount}</td>
								<td class="tabular">{row.sentenceCount}</td>
							</tr>
						{/each}
					</tbody>
				</table>
			</div>
		{/if}
	</section>
</div>

<style>
	.contributors-body {
		padding-bottom: 4rem;
	}

	.stack-xl {
		display: flex;
		flex-direction: column;
		gap: 2.75rem;
	}

	.row-between {
		display: flex;
		flex-wrap: wrap;
		align-items: flex-end;
		justify-content: space-between;
		gap: 0.75rem 1rem;
	}

	.card-copy,
	.muted-copy {
		margin: 0;
		font-size: 0.95rem;
		color: var(--ink-secondary);
		max-width: var(--prose-max);
	}

	.policy-quote {
		margin: 0.2rem 0 0.4rem;
		padding: 0.75rem 1rem;
		border-left: 3px solid var(--accent-primary);
		background: var(--surface-subtle);
		border-radius: 0 var(--radius-sm) var(--radius-sm) 0;
		font-weight: 700;
		font-size: 1.02rem;
		color: var(--ink-primary);
	}

	.surface-note {
		padding: 1.35rem 1.5rem;
		border-radius: var(--radius-lg);
		background: var(--surface-subtle);
		border-left: 3px solid var(--border-control);
	}

	.tabular {
		font-variant-numeric: tabular-nums;
	}
</style>
