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

	const datasetTracks = $derived([
		{
			name: pickText(prefs.locale, 'Transliteration pairs', 'रोमनाइज्ड रूपान्तरण जोडी'),
			license: 'CC0-1.0',
			scope: pickText(
				prefs.locale,
				'Romanized Nepali inputs paired with canonical NFC Devanagari and informal chat variants.',
				'मानक NFC देवनागरी र दैनिक च्याट हिज्जेसहितका रोमनाइज्ड नेपाली जोडीहरू।'
			),
			review: pickText(prefs.locale, 'Peer review and maintainer export gate', 'सहकर्मी समीक्षा र मेन्टेनर निकासी जाँच')
		},
		{
			name: pickText(prefs.locale, 'Reverse transliteration', 'उल्टो रूपान्तरण'),
			license: 'CC0-1.0',
			scope: pickText(
				prefs.locale,
				'Devanagari words paired with natural Latin spellings used by Nepali speakers.',
				'देवनागरी शब्दहरूसँग नेपाली भाषीले प्रयोग गर्ने स्वाभाविक रोमन हिज्जे।'
			),
			review: pickText(prefs.locale, 'Separate dataset track, human moderated', 'छुट्टै तथ्याङ्क श्रेणी, मानव समीक्षासहित')
		},
		{
			name: pickText(prefs.locale, 'Parallel sentences and translation', 'समानान्तर वाक्य र अनुवाद'),
			license: 'CC0-1.0',
			scope: pickText(
				prefs.locale,
				'Tagged everyday, formal, regional, and mixed Nepali-English sentences kept separate from held-out evaluations.',
				'दैनिक, औपचारिक, क्षेत्रीय र मिश्रित नेपाली-अङ्ग्रेजी वाक्य, मूल्याङ्कन सेटबाट अलग राखिएका।'
			),
			review: pickText(prefs.locale, 'Leakage-checked split separation', 'मूल्याङ्कन चुहावट जाँचसहित विभाजन')
		},
		{
			name: pickText(prefs.locale, 'Word corrections and preferences', 'शब्द सुधार र प्राथमिकता'),
			license: 'CC0-1.0',
			scope: pickText(
				prefs.locale,
				'Explicit typing corrections submitted from the Playground or Language Lab.',
				'प्रयोगशाला वा भाषा ल्याबबाट स्पष्ट रूपमा पठाइएका टाइपिङ सुधारहरू।'
			),
			review: pickText(prefs.locale, 'Blind review before acceptance', 'स्वीकृतिअघि निष्पक्ष समीक्षा')
		},
		{
			name: pickText(prefs.locale, 'Nepali vocabulary validation', 'नेपाली शब्दभण्डार प्रमाणीकरण'),
			license: 'CC0-1.0',
			scope: pickText(
				prefs.locale,
				'Append-only Word Review records covering validity, regional use, preferred spellings, and morphological forms.',
				'वैधता, क्षेत्रीय प्रयोग, मानक हिज्जे र रूप संरचना समेट्ने अपरिवर्तनीय शब्द समीक्षा अभिलेख।'
			),
			review: pickText(prefs.locale, 'Append-only audit trail and sign-off', 'अपरिवर्तनीय अभिलेख र आधिकारिक स्वीकृति')
		},
		{
			name: pickText(prefs.locale, 'Voice Lab speech recordings', 'स्वर प्रयोगशाला आवाज रेकर्डिङ'),
			license: pickText(prefs.locale, 'Separate explicit consent', 'अलग स्पष्ट सहमति'),
			scope: pickText(
				prefs.locale,
				'Optional 18+ speech prompts kept strictly separate from CC0 text datasets with per-recording withdrawal controls.',
				'१८ वर्षमाथिका ऐच्छिक आवाज रेकर्डिङ, CC0 पाठ तथ्याङ्कबाट पूर्णतः अलग र व्यक्तिगत फिर्ता अधिकारसहित।'
			),
			review: pickText(prefs.locale, 'Never mixed silently with text exports', 'पाठ निकासीमा कहिल्यै गोप्य रूपमा नमिसिने')
		}
	]);

	const stats = $derived([
		{
			value: lexiconFacts.entriesText,
			label: pickText(prefs.locale, 'Nepali AKD1 entries', 'नेपाली AKD1 प्रविष्टिहरू')
		},
		{
			value: lexiconFacts.akdSizeText,
			label: pickText(prefs.locale, 'Compiled binary size', 'संकलित बाइनरी साइज')
		},
		{
			value: String(lexiconFacts.sources.length),
			label: pickText(prefs.locale, 'Documented source records', 'अभिलेखित स्रोतहरू')
		},
		{
			value: String(lexiconFacts.pairs),
			label: pickText(prefs.locale, 'Word pair entries', 'शब्द जोडी प्रविष्टिहरू')
		}
	]);
</script>

<svelte:head>
	<title>{pickText(prefs.locale, 'Open Datasets and Provenance: Akshar', 'खुला तथ्याङ्क र स्रोत: अक्षर')}</title>
	<meta
		name="description"
		content={pickText(
			prefs.locale,
			'Open Nepali datasets, AKD1 lexicon provenance, separate Language Lab and Voice Lab tracks, and strict human moderation guarantees.',
			'खुला नेपाली तथ्याङ्क, AKD1 शब्दकोश स्रोत, अलग भाषा ल्याब र स्वर प्रयोगशाला श्रेणी तथा कडा मानव समीक्षा प्रतिबद्धता।'
		)}
	/>
</svelte:head>

<section class="page-header">
	<div class="container">
		<h1>{pickText(prefs.locale, 'Open Nepali Datasets and Provenance', 'खुला नेपाली तथ्याङ्क र स्रोत विवरण')}</h1>
		<p class="lead">
			{pickText(
				prefs.locale,
				`Generated directly from the repository provenance record (${lexiconFacts.dictionaryVersion}, built ${lexiconFacts.builtUtc}). Every contribution stream stays separate, human moderated, and never overwrites a shipped model silently.`,
				`रिपोजिटरीको स्रोत अभिलेख (${lexiconFacts.dictionaryVersion}, निर्मित ${lexiconFacts.builtUtc}) बाट प्रत्यक्ष प्रस्तुत। हरेक योगदान श्रेणी अलग, मानव-समीक्षित हुन्छ र कुनै पनि मोडेल गोप्य रूपमा बदलिँदैन।`
			)}
		</p>
		<div class="row-wrap page-header-actions">
			<a href="/licenses" class="btn btn-primary">
				{pickText(prefs.locale, 'View all 33 sources', 'सबै ३३ स्रोत हेर्नुहोस्')}
			</a>
			<a href="/corpus" class="btn btn-tonal">
				{pickText(prefs.locale, 'Corpus overview', 'भाषा कोष विवरण')}
			</a>
		</div>
	</div>
</section>

<div class="container stack-xl page-body">
	<section class="stat-strip" aria-label={pickText(prefs.locale, 'Current lexicon metrics', 'हालको शब्दकोश तथ्याङ्क')}>
		{#each stats as stat (stat.label)}
			<div class="stat-cell">
				<div class="stat-value">{stat.value}</div>
				<div class="stat-label">{stat.label}</div>
			</div>
		{/each}
	</section>

	<section class="callout callout-amber stack-xs" aria-labelledby="provenance-notice-heading">
		<h2 id="provenance-notice-heading" class="callout-title">
			{pickText(prefs.locale, 'Combined lexicon licensing and quarantine', 'संयुक्त शब्दकोश इजाजतपत्र र क्वारेन्टाइन')}
		</h2>
		<p class="callout-copy">{lexiconFacts.originText}.</p>
		<p class="callout-copy">{lexiconFacts.combinedLicenceText}</p>
		<p class="callout-copy">{lexiconFacts.quarantineText}</p>
	</section>

	<section class="stack-md" aria-labelledby="tracks-heading">
		<h2 id="tracks-heading" class="section-heading">
			{pickText(prefs.locale, 'Separate community dataset tracks', 'अलग सामुदायिक तथ्याङ्क श्रेणीहरू')}
		</h2>
		<div class="table-wrap">
			<table>
				<thead>
					<tr>
						<th>{pickText(prefs.locale, 'Dataset track', 'तथ्याङ्क श्रेणी')}</th>
						<th>{pickText(prefs.locale, 'License', 'इजाजतपत्र')}</th>
						<th>{pickText(prefs.locale, 'Scope', 'दायरा')}</th>
						<th>{pickText(prefs.locale, 'Moderation rule', 'समीक्षा नियम')}</th>
					</tr>
				</thead>
				<tbody>
					{#each datasetTracks as track (track.name)}
						<tr>
							<td><strong>{track.name}</strong></td>
							<td><code>{track.license}</code></td>
							<td>{track.scope}</td>
							<td>{track.review}</td>
						</tr>
					{/each}
				</tbody>
			</table>
		</div>
	</section>

	<section class="grid-2" aria-label={pickText(prefs.locale, 'Governance links', 'नीति र अभिलेख')}>
		<article class="card stack-sm">
			<h3 class="section-heading">{pickText(prefs.locale, 'No silent model overwrite', 'गोप्य मोडेल परिवर्तन निषेध')}</h3>
			<p class="muted-copy">
				{pickText(
					prefs.locale,
					'Community submissions never automatically retrain or overwrite the shipped keyboard lexicon or transliteration model. Verified records are exported in versioned snapshots after PII checks, human moderation, and leakage verification against held-out benchmarks.',
					'सामुदायिक योगदानले किबोर्डको शब्दकोश वा रूपान्तरण मोडेल स्वतः परिवर्तन गर्दैनन्। प्रमाणित प्रविष्टिहरू PII जाँच, मानव समीक्षा र बेन्चमार्क चुहावट जाँचपछि मात्र संस्करणयुक्त स्न्यापसटमा निकासी गरिन्छन्।'
				)}
			</p>
			<div class="row-wrap">
				<a href="/licenses" class="btn btn-tonal btn-sm">
					{pickText(prefs.locale, 'View all 33 sources', 'सबै ३३ स्रोत हेर्नुहोस्')}
				</a>
				<a href="/corpus" class="btn btn-ghost btn-sm">
					{pickText(prefs.locale, 'Corpus overview', 'भाषा कोष विवरण')}
				</a>
			</div>
		</article>

		<article class="card stack-sm">
			<h3 class="section-heading">{pickText(prefs.locale, 'Inspect source files', 'स्रोत फाइलहरू हेर्नुहोस्')}</h3>
			<p class="muted-copy">
				{pickText(
					prefs.locale,
					'Read the corpus schemas, provenance generator, and governance policy directly in the public GitHub repository.',
					'तथ्याङ्क संरचना, स्रोत अभिलेख निर्माण स्क्रिप्ट र शासन नीति सिधै GitHub रिपोजिटरीमा पढ्नुहोस्।'
				)}
			</p>
			<div class="row-wrap">
				<a
					href={githubTreeUrl(data.siteConfig.githubRepoUrl, 'corpus')}
					target="_blank"
					rel="noopener noreferrer"
					class="btn btn-tonal btn-sm"
				>
					corpus/
				</a>
				<a
					href={githubBlobUrl(data.siteConfig.githubRepoUrl, 'docs/CORPUS_GOVERNANCE.md')}
					target="_blank"
					rel="noopener noreferrer"
					class="btn btn-ghost btn-sm"
				>
					CORPUS_GOVERNANCE.md
				</a>
			</div>
		</article>
	</section>
</div>

<style>
	.section-heading {
		margin: 0;
	}

	.callout-title {
		margin: 0;
		font-size: var(--type-h3);
		color: inherit;
	}

	.callout-copy {
		margin: 0;
		font-size: 0.94rem;
	}
</style>
