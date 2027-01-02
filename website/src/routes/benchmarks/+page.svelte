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

	const snapshot = $derived([
		{
			value: '10.12 MB',
			label: pickText(prefs.locale, 'AKD1 v1 CI JVM heap', 'AKD1 v1 CI JVM मेमोरी'),
			note: pickText(prefs.locale, 'Measured in automated CI JVM run', 'स्वचालित CI JVM परीक्षणमा मापन')
		},
		{
			value: '604 ms',
			label: pickText(prefs.locale, 'Engine cold start', 'इन्जिन सुरु हुने समय'),
			note: pickText(prefs.locale, 'Measured in automated CI JVM run', 'स्वचालित CI JVM परीक्षणमा मापन')
		},
		{
			value: '0.00%',
			label: pickText(prefs.locale, 'Seed false autocorrect rate', 'गलत स्वचालित सुधार दर'),
			note: pickText(prefs.locale, 'On the 215-item 0.1.0-seed suite', '२१५-प्रविष्टि 0.1.0-seed परीक्षणमा')
		},
		{
			value: '215',
			label: pickText(prefs.locale, 'Seed evaluation items', 'बीज मूल्याङ्कन प्रविष्टि'),
			note: pickText(prefs.locale, 'Provisional baseline, actively expanding', 'प्रारम्भिक आधार, निरन्तर विस्तार हुँदै')
		}
	]);

	const dimensions = $derived([
		{
			name: pickText(prefs.locale, 'Memory and cold start', 'मेमोरी र सुरु समय'),
			measures: pickText(
				prefs.locale,
				'Footprint and startup latency of the AKD1 v1 binary lexicon in :core:nepali-linguistics.',
				':core:nepali-linguistics भित्रको AKD1 v1 बाइनरी शब्दकोशको मेमोरी र सुरु समय।'
			),
			status: pickText(prefs.locale, 'Measured in CI JVM', 'CI JVM मा मापित'),
			tone: 'badge-forest'
		},
		{
			name: pickText(prefs.locale, 'Romanized transliteration accuracy', 'रोमनाइज्ड रूपान्तरण शुद्धता'),
			measures: pickText(
				prefs.locale,
				'Exact NFC Devanagari matches on human-verified words, chat spellings, and multi-word sentences.',
				'मानव-प्रमाणित शब्द, च्याट हिज्जे र वाक्यमा शुद्ध NFC देवनागरी मिलान।'
			),
			status: pickText(prefs.locale, 'CI seed active (expanding)', 'CI बीज सक्रिय (विस्तार हुँदै)'),
			tone: 'badge-amber'
		},
		{
			name: pickText(prefs.locale, 'English code-switching', 'अङ्ग्रेजी मिश्रित लेखन'),
			measures: pickText(
				prefs.locale,
				'Preserving ordinary English words and bypassing URLs, emails, and handles inside mixed sentences.',
				'मिश्रित वाक्यमा सामान्य अङ्ग्रेजी शब्द र URL, इमेल तथा ह्यान्डल सुरक्षित राख्ने क्षमता।'
			),
			status: pickText(prefs.locale, 'CI seed active (expanding)', 'CI बीज सक्रिय (विस्तार हुँदै)'),
			tone: 'badge-amber'
		},
		{
			name: pickText(prefs.locale, 'Conservative autocorrect safety', 'सुरक्षित स्वचालित सुधार'),
			measures: pickText(
				prefs.locale,
				'Ensuring proper nouns, cultural terms, and valid Nepali words are never silently overwritten.',
				'व्यक्तिवाचक नाम, सांस्कृतिक शब्द र वैध नेपाली शब्दहरू गलत रूपमा नबदलियोस् भन्ने जाँच।'
			),
			status: pickText(prefs.locale, '0.00% FAR on seed suite', 'बीज परीक्षणमा 0.00% FAR'),
			tone: 'badge-forest'
		},
		{
			name: pickText(prefs.locale, 'On-device latency and comparisons', 'फोनमै गति र तुलनात्मक परीक्षण'),
			measures: pickText(
				prefs.locale,
				'Physical Android keypress timing and controlled offline runs alongside other Nepali keyboards.',
				'भौतिक एन्ड्रोइड उपकरणमा कुञ्जी प्रतिक्रिया समय र अन्य नेपाली किबोर्डसँग नियन्त्रित अफलाइन तुलना।'
			),
			status: 'NOT_MEASURED',
			tone: ''
		}
	]);
</script>

<svelte:head>
	<title>{pickText(prefs.locale, 'Benchmarks: Akshar', 'गुणस्तर मापन: अक्षर')}</title>
	<meta
		name="description"
		content={pickText(
			prefs.locale,
			'Reproducible Akshar evaluation methodology, CI JVM engine metrics, held-out benchmark policy, and honest NOT_MEASURED labels.',
			'अक्षरको पुनरुत्पादनयोग्य मूल्याङ्कन विधि, CI JVM इन्जिन मापन, अलग बेन्चमार्क नीति र इमान्दार NOT_MEASURED स्थिति।'
		)}
	/>
</svelte:head>

<section class="page-header">
	<div class="container">
		<h1>{pickText(prefs.locale, 'Benchmarks and evaluation', 'गुणस्तर मापन र मूल्याङ्कन')}</h1>
		<p class="lead">
			{pickText(
				prefs.locale,
				`Published evaluation facts for ${CURRENT_RELEASE_TAG}. We report CI measurements as CI measurements, mark physical-device runs NOT_MEASURED until executed, and avoid fabricated comparison scores.`,
				`${CURRENT_RELEASE_TAG} का प्रकाशित मूल्याङ्कन तथ्यहरू। हामी CI मापनलाई CI मापनकै रूपमा देखाउँछौं, भौतिक उपकरणमा नगरिएका परीक्षणलाई NOT_MEASURED लेख्छौं र काल्पनिक तुलना अङ्क राख्दैनौं।`
			)}
		</p>
		<div class="row-wrap page-header-actions">
			<a
				href={githubTreeUrl(data.siteConfig.githubRepoUrl, 'benchmarks')}
				target="_blank"
				rel="noopener noreferrer"
				class="btn btn-primary"
			>
				benchmarks/
			</a>
			<a href="/lab/sentences" class="btn btn-tonal">
				{pickText(prefs.locale, 'Contribute sentences', 'वाक्य योगदान')}
			</a>
		</div>
	</div>
</section>

<div class="container stack-xl page-body">
	<section class="stat-strip" aria-label={pickText(prefs.locale, 'CI JVM snapshot', 'CI JVM मापन')}>
		{#each snapshot as stat (stat.label)}
			<div class="stat-cell">
				<div class="stat-value">{stat.value}</div>
				<strong class="stat-title">{stat.label}</strong>
				<span class="stat-label">{stat.note}</span>
			</div>
		{/each}
	</section>

	<section class="stack-md" aria-labelledby="dimensions-heading">
		<h2 id="dimensions-heading" class="section-heading">
			{pickText(prefs.locale, 'Evaluation dimensions', 'मूल्याङ्कन आयामहरू')}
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
					{#each dimensions as row (row.name)}
						<tr>
							<td><strong>{row.name}</strong></td>
							<td>{row.measures}</td>
							<td><span class={`badge ${row.tone}`}>{row.status}</span></td>
						</tr>
					{/each}
				</tbody>
			</table>
		</div>
	</section>

	<section class="grid-2" aria-label={pickText(prefs.locale, 'Evaluation rules', 'मूल्याङ्कन नियमहरू')}>
		<article class="card stack-sm">
			<h2 class="section-heading">{pickText(prefs.locale, 'Methodology rules', 'मूल्याङ्कनका नियमहरू')}</h2>
			<ul class="clean-list">
				<li>
					{pickText(
						prefs.locale,
						'Human-verified ground truth in canonical NFC Devanagari, never distilled from proprietary keyboards.',
						'मानक NFC देवनागरीमा मानव-प्रमाणित उत्तरहरू; अन्य स्वामित्वयुक्त किबोर्डबाट नकल गरिएको होइन।'
					)}
				</li>
				<li>
					{pickText(
						prefs.locale,
						'Held-out evaluation splits checked for leakage against training and lexicon inputs.',
						'प्रशिक्षण र शब्दकोश सामग्रीसँग नदोहोरिने गरी चुहावट जाँच गरिएका मूल्याङ्कन सेट।'
					)}
				</li>
				<li>
					{pickText(
						prefs.locale,
						'Offline and online modes separated strictly during any future device comparison.',
						'भविष्यमा गरिने कुनै पनि उपकरण तुलनामा अफलाइन र अनलाइन अवस्था अलग-अलग अभिलेखिनेछ।'
					)}
				</li>
			</ul>
		</article>

		<article class="card stack-sm">
			<h2 class="section-heading">{pickText(prefs.locale, 'Artifacts and legacy route', 'स्रोत र कागजात')}</h2>
			<p class="muted-copy">
				{pickText(
					prefs.locale,
					'Inspect the seed datasets and scripts in the repository, or contribute clean evaluation sentences under CC0-1.0.',
					'रिपोजिटरीमा बीज तथ्याङ्क र स्क्रिप्टहरू हेर्नुहोस् वा CC0-1.0 अन्तर्गत मूल्याङ्कन वाक्य योगदान गर्नुहोस्।'
				)}
			</p>
			<div class="row-wrap">
				<a
					href={githubTreeUrl(data.siteConfig.githubRepoUrl, 'benchmarks')}
					target="_blank"
					rel="noopener noreferrer"
					class="btn btn-tonal btn-sm"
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
				<a href="/lab/sentences" class="btn btn-ghost btn-sm">
					{pickText(prefs.locale, 'Contribute sentences', 'वाक्य योगदान')}
				</a>
			</div>
		</article>
	</section>
</div>

<style>
	.section-heading {
		margin: 0;
	}

	.stat-title {
		font-size: 0.94rem;
		color: var(--ink-primary);
	}
</style>
