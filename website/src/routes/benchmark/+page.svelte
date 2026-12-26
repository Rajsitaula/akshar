<script lang="ts">
	import type { PageData } from './$types';
	import { pickText } from '$lib/i18n';
	import { usePreferences } from '$lib/preferences.svelte';
	import { CURRENT_RELEASE_TAG, githubBlobUrl, githubTreeUrl } from '$lib/releases';

	interface Props {
		data: PageData;
	}

	let { data }: Props = $props();
	const prefs = usePreferences();

	const ciSnapshot = $derived([
		{
			label: pickText(prefs.locale, 'AKD1 v1 CI JVM engine heap', 'AKD1 v1 CI JVM इन्जिन मेमोरी'),
			value: '10.12 MB',
			note: pickText(prefs.locale, 'Measured in CI JVM run', 'CI JVM परीक्षणमा मापन')
		},
		{
			label: pickText(prefs.locale, 'AKD1 v1 engine cold start', 'AKD1 v1 सुरु समय'),
			value: '604 ms',
			note: pickText(prefs.locale, 'Measured in CI JVM run', 'CI JVM परीक्षणमा मापन')
		},
		{
			label: pickText(prefs.locale, 'Seed false autocorrect rate', 'गलत स्वचालित सुधार दर'),
			value: '0.00%',
			note: pickText(prefs.locale, 'On the 215-item seed suite', '२१५-प्रविष्टि बीज परीक्षणमा')
		},
		{
			label: pickText(prefs.locale, 'Seed evaluation suite', 'बीज मूल्याङ्कन सूची'),
			value: '215',
			note: pickText(prefs.locale, 'Provisional baseline, expanding', 'प्रारम्भिक आधार, विस्तार हुँदै')
		}
	]);

	const metrics = $derived([
		{
			metric: pickText(prefs.locale, 'Engine memory and cold start (AKD1 v1)', 'इन्जिन मेमोरी र सुरु समय (AKD1 v1)'),
			desc: pickText(
				prefs.locale,
				'Compact binary lexicon footprint and startup time in :core:nepali-linguistics.',
				':core:nepali-linguistics भित्रको बाइनरी शब्दकोशको मेमोरी र सुरु समय।'
			),
			status: pickText(prefs.locale, `Measured in CI (${CURRENT_RELEASE_TAG})`, `CI मा मापित (${CURRENT_RELEASE_TAG})`)
		},
		{
			metric: pickText(prefs.locale, 'Top-1 and Top-3 Romanized transliteration', 'रोमनाइज्ड रूपान्तरण शुद्धता'),
			desc: pickText(
				prefs.locale,
				'Exact NFC Devanagari match on human-verified words, chat spellings, and multi-word sentences.',
				'मानव-प्रमाणित शब्द, च्याट हिज्जे र वाक्यमा शुद्ध NFC देवनागरी मिलान।'
			),
			status: pickText(prefs.locale, 'CI seed active (expanding)', 'CI बीज सक्रिय (विस्तार हुँदै)')
		},
		{
			metric: pickText(prefs.locale, 'Code-switching preservation', 'अङ्ग्रेजी मिश्रित लेखन संरक्षण'),
			desc: pickText(
				prefs.locale,
				'Preserving ordinary English words and bypassing URLs and handles inside mixed sentences.',
				'मिश्रित वाक्यमा सामान्य अङ्ग्रेजी शब्द र URL तथा ह्यान्डल सुरक्षित राख्ने क्षमता।'
			),
			status: pickText(prefs.locale, 'CI seed active (expanding)', 'CI बीज सक्रिय (विस्तार हुँदै)')
		},
		{
			metric: pickText(prefs.locale, 'Conservative autocorrect safety (FAR)', 'सुरक्षित स्वचालित सुधार (FAR)'),
			desc: pickText(
				prefs.locale,
				'False-positive replacement rate on valid Nepali proper nouns and cultural terms.',
				'नेपाली नाम र सांस्कृतिक शब्दहरू गलत रूपमा नबदलियोस् भन्ने जाँच।'
			),
			status: pickText(prefs.locale, '0.00% FAR on seed suite', 'बीज परीक्षणमा 0.00% FAR')
		},
		{
			metric: pickText(prefs.locale, 'On-device keypress latency and comparisons', 'फोनमै प्रतिक्रिया समय र तुलना'),
			desc: pickText(
				prefs.locale,
				'Physical Android keypress timing and controlled offline runs alongside other keyboards.',
				'भौतिक एन्ड्रोइड उपकरणमा प्रतिक्रिया समय र अन्य किबोर्डसँग नियन्त्रित अफलाइन तुलना।'
			),
			status: 'NOT_MEASURED'
		}
	]);
</script>

<svelte:head>
	<title>{pickText(prefs.locale, 'Akshar Benchmark: Akshar', 'गुणस्तर मापन: अक्षर')}</title>
	<meta
		name="description"
		content={pickText(
			prefs.locale,
			'Reproducible Akshar evaluation methodology, CI JVM metrics, and honest NOT_MEASURED labels.',
			'अक्षरको पुनरुत्पादनयोग्य मूल्याङ्कन विधि, CI JVM मापन र इमान्दार NOT_MEASURED स्थिति।'
		)}
	/>
</svelte:head>

<section class="page-header">
	<div class="container">
		<h1>{pickText(prefs.locale, 'Akshar Benchmark', 'अक्षर गुणस्तर मापन')}</h1>
		<p class="lead">
			{pickText(
				prefs.locale,
				`Published measurements for ${CURRENT_RELEASE_TAG}. We report CI JVM measurements as CI measurements, mark physical-device runs NOT_MEASURED, and never fabricate comparative scores.`,
				`${CURRENT_RELEASE_TAG} का प्रकाशित मापनहरू। हामी CI JVM मापनलाई स्पष्ट रूपमा उल्लेख गर्छौं, भौतिक फोनमा नगरिएका परीक्षणलाई NOT_MEASURED लेख्छौं र काल्पनिक तुलना अङ्क राख्दैनौं।`
			)}
		</p>
		<div class="row-wrap header-links">
			<a href="/benchmarks" class="btn btn-primary">
				{pickText(prefs.locale, 'Open Benchmarks hub', 'गुणस्तर मापन केन्द्र')}
			</a>
			<a href="/lab/sentences" class="btn btn-outline">
				{pickText(prefs.locale, 'Contribute evaluation sentences', 'मूल्याङ्कन वाक्य योगदान')}
			</a>
		</div>
	</div>
</section>

<div class="container stack-xl benchmark-body">
	<div class="callout callout-amber">
		<strong>{pickText(prefs.locale, 'Honest dataset maturity:', 'तथ्याङ्क परिपक्वता सूचना:')}</strong>
		{pickText(
			prefs.locale,
			' Automated CI runs currently verify AKD1 v1 heap (10.12 MB JVM), cold start (604 ms), and non-regression gates over the provisional 215-item 0.1.0-seed suite. Physical-device latency and comparative tests remain NOT_MEASURED.',
			' स्वचालित CI परीक्षणले हाल AKD1 v1 मेमोरी (10.12 MB JVM), सुरु समय (604 ms) र प्रारम्भिक २१५-प्रविष्टि बीज परीक्षण जाँच गर्छ। भौतिक फोनको गति र तुलनात्मक परीक्षण NOT_MEASURED छन्।'
		)}
	</div>

	<section class="grid-4" aria-label={pickText(prefs.locale, 'CI JVM snapshot', 'CI JVM मापन')}>
		{#each ciSnapshot as stat (stat.label)}
			<div class="card stack-xs">
				<div class="stat-value">{stat.value}</div>
				<strong class="stat-title">{stat.label}</strong>
				<span class="stat-label">{stat.note}</span>
			</div>
		{/each}
	</section>

	<section class="stack-md" aria-labelledby="dimensions-heading">
		<h2 id="dimensions-heading" style="margin: 0;">
			{pickText(prefs.locale, 'Evaluation dimensions and status', 'मूल्याङ्कन आयाम र स्थिति')}
		</h2>
		<div class="table-wrap">
			<table>
				<thead>
					<tr>
						<th>{pickText(prefs.locale, 'Dimension', 'आयाम')}</th>
						<th>{pickText(prefs.locale, 'What it measures', 'के मापन गर्छ')}</th>
						<th>{pickText(prefs.locale, 'Status', 'स्थिति')}</th>
					</tr>
				</thead>
				<tbody>
					{#each metrics as m (m.metric)}
						<tr>
							<td><strong>{m.metric}</strong></td>
							<td>{m.desc}</td>
							<td><span class="badge">{m.status}</span></td>
						</tr>
					{/each}
				</tbody>
			</table>
		</div>
	</section>

	<div class="row-wrap">
		<a
			href={githubTreeUrl(data.siteConfig.githubRepoUrl, 'benchmarks')}
			target="_blank"
			rel="noopener noreferrer"
			class="btn btn-outline btn-sm"
		>
			benchmarks/
		</a>
		<a
			href={githubBlobUrl(data.siteConfig.githubRepoUrl, 'docs/BENCHMARK_METHODOLOGY.md')}
			target="_blank"
			rel="noopener noreferrer"
			class="btn btn-ghost btn-sm"
		>
			BENCHMARK_METHODOLOGY.md
		</a>
	</div>
</div>

<style>
	.benchmark-body {
		padding-bottom: 4rem;
	}

	.stack-xl {
		display: flex;
		flex-direction: column;
		gap: 2.25rem;
	}

	.stack-xs {
		display: flex;
		flex-direction: column;
		gap: 0.25rem;
	}

	.header-links {
		margin-top: 1.25rem;
	}

	.stat-title {
		font-size: 0.92rem;
		color: var(--ink-primary);
	}
</style>
