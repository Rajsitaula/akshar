<script lang="ts">
	import type { PageData } from './$types';
	import { pickText } from '$lib/i18n';
	import { usePreferences } from '$lib/preferences.svelte';
	import { githubBlobUrl, githubTreeUrl } from '$lib/releases';
	import lexiconFacts from '$lib/lexiconFacts.json';

	interface Props {
		data: PageData;
	}

	let { data }: Props = $props();
	const prefs = usePreferences();

	const datasetCatalog = $derived([
		{
			name: pickText(prefs.locale, 'Provisional built-in starter lexicon', 'प्रारम्भिक भित्री शब्दकोश'),
			scope: pickText(prefs.locale, 'Small starter vocabulary and bigrams', 'सानो प्रारम्भिक शब्दसूची र बाइग्राम'),
			license: 'Apache-2.0',
			status: pickText(prefs.locale, 'Shipped (provisional)', 'उपलब्ध (प्रारम्भिक)'),
			notes: pickText(
				prefs.locale,
				'Project-authored fallback inside :core:nepali-linguistics so offline typing works out of the box.',
				':core:nepali-linguistics भित्रको आधारभूत सूची जसले अफलाइन टाइपिङ सुरुमै चल्न सहयोग गर्छ।'
			)
		},
		{
			name: pickText(prefs.locale, 'Compiled Nepali offline lexicon (AKD1 v1)', 'संकलित नेपाली अफलाइन शब्दकोश (AKD1 v1)'),
			scope: pickText(
				prefs.locale,
				`${lexiconFacts.entriesText} entries, ${lexiconFacts.pairHeads} pair heads`,
				`${lexiconFacts.entriesText} प्रविष्टि, ${lexiconFacts.pairHeads} जोडी शीर्ष`
			),
			license: lexiconFacts.licenceParts.join(', '),
			status: pickText(prefs.locale, 'Bundled offline', 'अफलाइन समावेश'),
			notes: `${lexiconFacts.originText}. ${lexiconFacts.quarantineText}`
		},
		{
			name: 'SCOWL English Wordlist (en_US)',
			scope: pickText(prefs.locale, '~58,000 English words', '~५८,००० अङ्ग्रेजी शब्द'),
			license: 'MIT-like / Permissive BSD',
			status: pickText(prefs.locale, 'Verified external source', 'प्रमाणित बाह्य स्रोत'),
			notes: pickText(
				prefs.locale,
				'Powers Nepali-English code-switching and bilingual typing.',
				'नेपाली-अङ्ग्रेजी मिश्रित र द्विभाषी टाइपिङका लागि प्रयुक्त।'
			)
		},
		{
			name: pickText(prefs.locale, 'Mixed-case names', 'मिश्रित अक्षरका नामहरू'),
			scope: pickText(prefs.locale, '~73,000 brands, apps and companies', '~७३,००० ब्रान्ड, एप र कम्पनी'),
			license: 'CC0-1.0, Apache-2.0',
			status: pickText(prefs.locale, 'Bundled offline', 'अफलाइन समावेश'),
			notes: pickText(
				prefs.locale,
				'From Wikidata and a list of names used in Nepal. Kept as typed.',
				'Wikidata र नेपालमा चल्ने नामहरूको सूचीबाट। टाइप गरेजस्तै राखिन्छन्।'
			)
		},
		{
			name: pickText(prefs.locale, 'Akshar Lab transliteration pairs', 'अक्षर ल्याब रूपान्तरण जोडी'),
			scope: pickText(prefs.locale, 'Growing CC0 community dataset', 'बढ्दो CC0 सामुदायिक तथ्याङ्क'),
			license: 'CC0-1.0',
			status: pickText(prefs.locale, 'Active collection', 'सक्रिय संकलन'),
			notes: pickText(
				prefs.locale,
				'Everyday chat spellings, honorifics, and place names exported strictly after human verification.',
				'दैनिक च्याट हिज्जे, आदरार्थी र स्थान नामहरू मानव प्रमाणीकरणपछि मात्र निकासी गरिन्छन्।'
			)
		},
		{
			name: pickText(prefs.locale, 'Akshar Lab parallel Nepali sentences', 'अक्षर ल्याब समानान्तर वाक्य'),
			scope: pickText(prefs.locale, 'Growing CC0 community dataset', 'बढ्दो CC0 सामुदायिक तथ्याङ्क'),
			license: 'CC0-1.0',
			status: pickText(prefs.locale, 'Active collection', 'सक्रिय संकलन'),
			notes: pickText(
				prefs.locale,
				'Tagged everyday, formal, mixed, and regional sentences split cleanly from held-out evaluations.',
				'दैनिक, औपचारिक, मिश्रित र क्षेत्रीय वाक्य, मूल्याङ्कन सेटबाट अलग राखिएका।'
			)
		}
	]);
</script>

<svelte:head>
	<title>{pickText(prefs.locale, 'Akshar Corpus: Akshar', 'अक्षर भाषा कोष: अक्षर')}</title>
	<meta
		name="description"
		content={pickText(
			prefs.locale,
			'Open, auditable Nepali linguistic datasets with full provenance sourced directly from lexiconFacts.json.',
			'lexiconFacts.json स्रोत अभिलेखबाट प्रत्यक्ष प्रस्तुत खुला र परीक्षणीय नेपाली भाषा कोष।'
		)}
	/>
</svelte:head>

<section class="page-header">
	<div class="container">
		<h1>{pickText(prefs.locale, 'Akshar Corpus', 'अक्षर भाषा कोष')}</h1>
		<p class="lead">
			{pickText(
				prefs.locale,
				'Open, auditable, license-clean Nepali linguistic datasets. We never scrape private messages and never obscure provenance.',
				'खुला, परीक्षणीय र स्पष्ट इजाजतपत्र भएका नेपाली भाषिक तथ्याङ्क। हामी निजी सन्देश संकलन गर्दैनौं र स्रोत कहिल्यै लुकाउँदैनौं।'
			)}
		</p>
		<div class="row-wrap header-links">
			<a href="/datasets" class="btn btn-primary">
				{pickText(prefs.locale, 'Open Datasets and Provenance', 'खुला तथ्याङ्क र स्रोत')}
			</a>
			<a href="/lab" class="btn btn-outline">
				{pickText(prefs.locale, 'Contribute in Akshar Lab', 'अक्षर ल्याबमा योगदान')}
			</a>
		</div>
	</div>
</section>

<div class="container stack-xl corpus-body">
	<div class="callout callout-amber">
		<strong>{pickText(prefs.locale, 'Lexicon provenance disclosure:', 'शब्दकोश स्रोत विवरण:')}</strong>
		{` ${lexiconFacts.summaryText}`}
	</div>

	<section class="stack-md" aria-labelledby="catalog-heading">
		<h2 id="catalog-heading" style="margin: 0;">
			{pickText(prefs.locale, 'Dataset catalog and provenance', 'तथ्याङ्क सूची र स्रोत')}
		</h2>
		<div class="table-wrap">
			<table>
				<thead>
					<tr>
						<th>{pickText(prefs.locale, 'Dataset', 'तथ्याङ्क')}</th>
						<th>{pickText(prefs.locale, 'Scale', 'परिमाण')}</th>
						<th>{pickText(prefs.locale, 'License', 'इजाजतपत्र')}</th>
						<th>{pickText(prefs.locale, 'Status', 'स्थिति')}</th>
						<th>{pickText(prefs.locale, 'Provenance notes', 'स्रोत टिप्पणी')}</th>
					</tr>
				</thead>
				<tbody>
					{#each datasetCatalog as ds (ds.name)}
						<tr>
							<td><strong>{ds.name}</strong></td>
							<td>{ds.scope}</td>
							<td><code>{ds.license}</code></td>
							<td><span class="badge">{ds.status}</span></td>
							<td>{ds.notes}</td>
						</tr>
					{/each}
				</tbody>
			</table>
		</div>
	</section>

	<div class="grid-2">
		<section class="card stack-sm">
			<h2 style="margin: 0; font-size: var(--type-h3);">
				{pickText(prefs.locale, 'Verified JSONL export schema', 'प्रमाणित JSONL निकासी संरचना')}
			</h2>
			<p class="card-copy">
				{pickText(
					prefs.locale,
					'Unverified submissions are never exported. Only verified entries with explicit CC0-1.0 consent enter dataset drops:',
					'अप्रमाणित योगदान कहिल्यै निकासी हुँदैन। स्पष्ट CC0-1.0 सहमति र प्रमाणीकरण भएका प्रविष्टि मात्र निकासी हुन्छन्:'
				)}
			</p>
			<pre><code>{`{"id":"ctr_9a2f...","kind":"transliteration","romanized_input":"hunchha","devanagari_text":"हुन्छ","alternative_spellings":["huncha","hunxa"],"license":"CC0-1.0","confirm_count":3,"verified_at":"2026-12-19T08:00:00Z"}`}</code></pre>
		</section>

		<section class="card stack-sm">
			<h2 style="margin: 0; font-size: var(--type-h3);">
				{pickText(prefs.locale, 'Provenance and licensing rules', 'स्रोत र इजाजतपत्र नियम')}
			</h2>
			<ul class="clean-list">
				<li>
					{pickText(
						prefs.locale,
						'Every dictionary source retains its own license and attribution.',
						'हरेक शब्दकोश स्रोतले आफ्नै इजाजतपत्र र श्रेय सुरक्षित राख्छ।'
					)}
				</li>
				<li>
					{pickText(
						prefs.locale,
						'Keyboard apps never upload user typing to grow the corpus.',
						'किबोर्ड एपले भाषा कोष बढाउन प्रयोगकर्ताको टाइपिङ कहिल्यै अपलोड गर्दैन।'
					)}
				</li>
				<li>
					{pickText(
						prefs.locale,
						'All Devanagari entries pass NFC normalization and PII filtering.',
						'सबै देवनागरी प्रविष्टि NFC मानकीकरण र PII जाँचबाट गुज्रन्छन्।'
					)}
				</li>
			</ul>
			<div class="row-wrap action-row">
				<a
					href={githubTreeUrl(data.siteConfig.githubRepoUrl, 'corpus')}
					target="_blank"
					rel="noopener noreferrer"
					class="btn btn-sm btn-outline"
				>
					corpus/
				</a>
				<a
					href={githubBlobUrl(data.siteConfig.githubRepoUrl, 'docs/CORPUS_GOVERNANCE.md')}
					target="_blank"
					rel="noopener noreferrer"
					class="btn btn-sm btn-ghost"
				>
					CORPUS_GOVERNANCE.md
				</a>
			</div>
		</section>
	</div>
</div>

<style>
	.corpus-body {
		padding-bottom: 4rem;
	}

	.stack-xl {
		display: flex;
		flex-direction: column;
		gap: 2.5rem;
	}

	.header-links {
		margin-top: 1.25rem;
	}

	.card-copy {
		margin: 0;
		font-size: 0.94rem;
		color: var(--ink-secondary);
	}

	.clean-list {
		margin: 0;
		padding-left: 1.2rem;
		display: flex;
		flex-direction: column;
		gap: 0.45rem;
		color: var(--ink-secondary);
		font-size: 0.94rem;
	}

	.action-row {
		padding-top: 0.4rem;
	}
</style>
