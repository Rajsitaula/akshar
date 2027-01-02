<script lang="ts">
	import type { PageData } from './$types';
	import { pickText } from '$lib/i18n';
	import { usePreferences } from '$lib/preferences.svelte';
	import { githubBlobUrl } from '$lib/releases';
	import lexiconFacts from '$lib/lexiconFacts.json';

	interface Props {
		data: PageData;
	}

	let { data }: Props = $props();
	const prefs = usePreferences();

	const lexiconRows = $derived(
		lexiconFacts.sources.map((source) => ({
			component: `${pickText(prefs.locale, 'Nepali lexicon source', 'नेपाली शब्दकोश स्रोत')}: ${source.title}`,
			license: source.licence,
			attribution: source.attribution,
			notes: `Pack ${source.pack}; ${source.role}.`
		}))
	);

	const licenseRows = $derived([
		{
			component: pickText(
				prefs.locale,
				'Akshar Keyboard, KMP Engine, SDK, and Website',
				'अक्षर किबोर्ड, KMP इन्जिन, SDK र वेबसाइट'
			),
			license: 'Apache License 2.0',
			attribution: 'Copyright 2026 The Akshar Contributors',
			notes: pickText(
				prefs.locale,
				'Permissive open-source software license with patent grant and NOTICE preservation.',
				'पेटेन्ट अधिकार र NOTICE संरक्षणसहितको खुला स्रोत सफ्टवेयर इजाजतपत्र।'
			)
		},
		{
			component: pickText(prefs.locale, 'Upstream FlorisBoard base', 'मूल FlorisBoard आधार'),
			license: 'Apache License 2.0',
			attribution: 'Copyright 2020-2026 The FlorisBoard Contributors',
			notes: pickText(
				prefs.locale,
				'Full upstream Git history and NOTICE preserved from commit 2a44855c.',
				'कमिट 2a44855c देखिको मूल Git इतिहास र NOTICE सुरक्षित।'
			)
		},
		...lexiconRows,
		{
			component: 'SCOWL English Wordlist (en_US)',
			license: 'MIT-like / Permissive BSD',
			attribution: 'Kevin Atkinson & SCOWL Contributors',
			notes: pickText(
				prefs.locale,
				'Open English vocabulary for bilingual code-switching.',
				'द्विभाषी लेखनका लागि खुला अङ्ग्रेजी शब्दसूची।'
			)
		},
		{
			component: pickText(prefs.locale, 'Mixed-case names', 'मिश्रित अक्षरका नामहरू'),
			license: 'CC0-1.0, Apache-2.0',
			attribution: 'Wikidata contributors, The Akshar Contributors',
			notes: pickText(
				prefs.locale,
				'Brands, apps and companies such as eSewa, kept as typed.',
				'eSewa जस्ता ब्रान्ड, एप र कम्पनीका नाम, टाइप गरेजस्तै राखिन्छन्।'
			)
		},
		{
			component: 'Unicode CLDR v48 Emoji Data',
			license: 'Unicode License v3',
			attribution: 'Copyright (c) 1991-2026 Unicode, Inc.',
			notes: pickText(
				prefs.locale,
				'Powers emoji metadata and Nepali emoji keyword annotations.',
				'इमोजी विवरण र नेपाली इमोजी खोज किवर्डका लागि प्रयुक्त।'
			)
		},
		{
			component: 'Microsoft Fluent Emoji',
			license: 'MIT License',
			attribution: 'Copyright (c) Microsoft Corporation',
			notes: pickText(
				prefs.locale,
				'Emoji artwork used in Emoji Studio and expressive assets.',
				'इमोजी स्टुडियो र अभिव्यक्ति सामग्रीमा प्रयुक्त इमोजी कलाकृति।'
			)
		},
		{
			component: 'Poppins & Noto Sans Devanagari (App, Keyboard & Web Fonts)',
			license: 'SIL OFL 1.1',
			attribution: 'The Poppins Project Authors (Indian Type Foundry) & Google (Noto Project)',
			notes: pickText(
				prefs.locale,
				'Bundled locally in Android app/src/main/res/font/ and self-hosted under website/static/fonts/ with full OFL-1.1 license texts. Poppins is modified: its Devanagari digits are removed so Noto Sans Devanagari draws them.',
				'एन्ड्रोइड app/src/main/res/font/ र website/static/fonts/ भित्र पूर्ण OFL-1.1 इजाजतपत्रसहित स्व-होस्ट गरिएका फन्ट। Poppins परिमार्जित छ: यसका देवनागरी अङ्क हटाइएका छन्, ती Noto Sans Devanagari ले देखाउँछ।'
			)
		},
		{
			component: 'Devanagari Sticker Display Fonts (Yatra One, Kalam Bold, Rozha One)',
			license: 'SIL OFL 1.1',
			attribution: 'Indian Type Foundry & Catherine Leigh Schmidt',
			notes: pickText(
				prefs.locale,
				'Unmodified OFL font files powering offline artistic Devanagari stickers.',
				'अफलाइन कलात्मक देवनागरी स्टिकरका लागि अपरिवर्तित OFL फन्ट फाइलहरू।'
			)
		},
		{
			component: pickText(
				prefs.locale,
				`Quarantined dictionary dump (earlier APKs up to ${lexiconFacts.lastReleaseWithQuarantinedLists?.tag ?? 'prior release'})`,
				`क्वारेन्टाइन शब्दसूची (${lexiconFacts.lastReleaseWithQuarantinedLists?.tag ?? 'अघिल्लो संस्करण'} सम्मका APK मा मात्र)`
			),
			license: 'Unknown Data License',
			attribution: 'bikashpadhikari/nepali-brihat-sabdakosh-json',
			notes: lexiconFacts.quarantineText
		},
		{
			component: 'NikitHamal/transliteration Reference Scripts',
			license: 'MIT License',
			attribution: 'Copyright Nikit Hamal',
			notes: pickText(
				prefs.locale,
				'Preserved MIT attribution in NOTICE and THIRD_PARTY_NOTICES.md.',
				'NOTICE र THIRD_PARTY_NOTICES.md मा सुरक्षित MIT श्रेय।'
			)
		},
		{
			component: pickText(
				prefs.locale,
				'Akshar Language Lab community corpus',
				'अक्षर भाषा ल्याब सामुदायिक कोष'
			),
			license: 'CC0-1.0 Public Domain',
			attribution: 'Akshar Lab Community Contributors',
			notes: pickText(
				prefs.locale,
				'Explicitly dedicated public-domain text pairs, words, and sentences.',
				'स्पष्ट रूपमा सार्वजनिक स्वामित्वमा समर्पित पाठ जोडी, शब्द र वाक्य।'
			)
		}
	]);
</script>

<svelte:head>
	<title>{pickText(prefs.locale, 'Licenses and Notices: Akshar', 'इजाजतपत्र र सूचना: अक्षर')}</title>
	<meta
		name="description"
		content={pickText(
			prefs.locale,
			'Complete open-source licenses and attributions for Akshar: Apache-2.0, FlorisBoard, all 33 Nepali lexicon sources, SIL OFL-1.1 fonts, Unicode CLDR, Fluent Emoji MIT, LGPL-2.1, and SCOWL.',
			'अक्षरका पूर्ण खुला स्रोत इजाजतपत्र र श्रेय: Apache-2.0, FlorisBoard, ३३ नेपाली शब्दकोश स्रोत, SIL OFL-1.1 फन्ट, Unicode CLDR, Fluent Emoji MIT, LGPL-2.1 र SCOWL।'
		)}
	/>
</svelte:head>

<section class="page-header">
	<div class="container">
		<h1>{pickText(prefs.locale, 'Licenses and attribution notices', 'इजाजतपत्र र श्रेय सूचनाहरू')}</h1>
		<p class="lead">
			{pickText(
				prefs.locale,
				`Strict license hygiene across software, upstream keyboard code, fonts, emoji assets, and all ${lexiconFacts.sources.length} Nepali lexicon sources read directly from provenance records.`,
				`सफ्टवेयर, मूल किबोर्ड कोड, फन्ट, इमोजी सामग्री र स्रोत अभिलेखबाट प्रत्यक्ष लिइएका सबै ${lexiconFacts.sources.length} नेपाली शब्दकोश स्रोतहरूको स्पष्ट इजाजतपत्र विवरण।`
			)}
		</p>
		<div class="row-wrap page-header-actions">
			<a
				href={githubBlobUrl(data.siteConfig.githubRepoUrl, 'LICENSE')}
				target="_blank"
				rel="noopener noreferrer"
				class="btn btn-primary"
			>
				LICENSE
			</a>
			<a
				href={githubBlobUrl(data.siteConfig.githubRepoUrl, 'NOTICE')}
				target="_blank"
				rel="noopener noreferrer"
				class="btn btn-tonal"
			>
				NOTICE
			</a>
			<a
				href={githubBlobUrl(data.siteConfig.githubRepoUrl, 'THIRD_PARTY_NOTICES.md')}
				target="_blank"
				rel="noopener noreferrer"
				class="btn btn-ghost"
			>
				THIRD_PARTY_NOTICES.md
			</a>
		</div>
	</div>
</section>

<div class="container page-body stack-xl">
	<div class="callout callout-amber">
		<strong>{pickText(prefs.locale, 'Combined lexicon notice:', 'संयुक्त शब्दकोश सूचना:')}</strong>
		{lexiconFacts.combinedLicenceText}
	</div>

	<div class="table-wrap">
		<table>
			<thead>
				<tr>
					<th>{pickText(prefs.locale, 'Component or dataset', 'अवयव वा तथ्याङ्क')}</th>
					<th>{pickText(prefs.locale, 'License', 'इजाजतपत्र')}</th>
					<th>{pickText(prefs.locale, 'Attribution', 'श्रेय')}</th>
					<th>{pickText(prefs.locale, 'Notes', 'टिप्पणी')}</th>
				</tr>
			</thead>
			<tbody>
				{#each licenseRows as row, idx (`${row.component}-${idx}`)}
					<tr>
						<td><strong>{row.component}</strong></td>
						<td><code>{row.license}</code></td>
						<td>{row.attribution}</td>
						<td>{row.notes}</td>
					</tr>
				{/each}
			</tbody>
		</table>
	</div>

	<section class="card stack-sm" aria-labelledby="notice-heading">
		<h2 id="notice-heading" class="section-heading">
			{pickText(prefs.locale, 'Excerpt from NOTICE', 'NOTICE बाट अंश')}
		</h2>
		<pre><code>Akshar (अक्षर)
"Your language. Your keyboard. Your privacy."
{data.siteConfig.githubRepoUrl}

Copyright 2026 The Akshar Contributors

This product is an independent derivative work based on FlorisBoard
(https://github.com/florisboard/florisboard, https://florisboard.org),
licensed under the Apache License, Version 2.0:

  Copyright 2020-2026 The FlorisBoard Contributors

Akshar is independently maintained and is not affiliated with, sponsored by,
or endorsed by the FlorisBoard project or its maintainers.</code></pre>
		<div class="row-wrap">
			<a
				href={githubBlobUrl(data.siteConfig.githubRepoUrl, 'LICENSE')}
				target="_blank"
				rel="noopener noreferrer"
				class="btn btn-sm btn-tonal"
			>
				LICENSE
			</a>
			<a
				href={githubBlobUrl(data.siteConfig.githubRepoUrl, 'NOTICE')}
				target="_blank"
				rel="noopener noreferrer"
				class="btn btn-sm btn-tonal"
			>
				NOTICE
			</a>
			<a
				href={githubBlobUrl(data.siteConfig.githubRepoUrl, 'THIRD_PARTY_NOTICES.md')}
				target="_blank"
				rel="noopener noreferrer"
				class="btn btn-sm btn-ghost"
			>
				THIRD_PARTY_NOTICES.md
			</a>
		</div>
	</section>
</div>

<style>
	.section-heading {
		margin: 0;
	}
</style>
