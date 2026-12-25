<script lang="ts">
	import type { PageData } from './$types';
	import { githubBlobUrl } from '$lib/releases';
	import lexiconFacts from '$lib/lexiconFacts.json';

	interface Props {
		data: PageData;
	}

	let { data }: Props = $props();

	// The sources of the Nepali lexicon, written by tools/provenance/sync.py from PROVENANCE.json.
	const lexiconRows = lexiconFacts.sources.map((source) => ({
		component: `Nepali lexicon source: ${source.title}`,
		license: source.licence,
		attribution: source.attribution,
		notes: `Pack ${source.pack}; used for ${source.role}.`
	}));

	const licenseRows = [
		{
			component: 'Akshar Keyboard, KMP Engine, SDK & Website',
			license: 'Apache License 2.0',
			attribution: 'Copyright 2026 The Akshar Contributors',
			notes: 'Permissive open-source software license with patent grant and NOTICE preservation.'
		},
		{
			component: 'Upstream FlorisBoard Base',
			license: 'Apache License 2.0',
			attribution: 'Copyright 2020–2026 The FlorisBoard Contributors',
			notes: 'Full upstream Git history and NOTICE file preserved from commit 2a44855c.'
		},
		...lexiconRows,
		{
			component: 'SCOWL English Wordlist (en_US)',
			license: 'MIT-like / Permissive BSD',
			attribution: 'Kevin Atkinson & SCOWL Contributors',
			notes: 'Verified open English vocabulary (~58k words) for bilingual code-switching.'
		},
		{
			component: 'Unicode CLDR v48 Emoji Data',
			license: 'Unicode License v3',
			attribution: 'Copyright © 1991–2026 Unicode, Inc.',
			notes: 'Powers emoji metadata and Nepali emoji annotations.'
		},
		{
			component: `Extended Nepali Headword & Word-Form Vocabulary (quarantined; only in the APKs up to ${lexiconFacts.lastReleaseWithQuarantinedLists?.tag ?? 'an earlier release'})`,
			license: 'Unknown Data License',
			attribution: 'bikashpadhikari/nepali-brihat-sabdakosh-json (headwords and definition-derived word forms only)',
			notes: lexiconFacts.quarantineText
		},
		{
			component: 'Devanagari Display Fonts for Artistic Stickers (Yatra One, Kalam Bold, Rozha One)',
			license: 'SIL OFL 1.1',
			attribution: 'Indian Type Foundry & Catherine Leigh Schmidt (via Google Fonts)',
			notes: 'Three unmodified .ttf font files under app/src/main/res/font/ powering offline artistic Devanagari stickers; audited in ASSET_PROVENANCE.json.'
		},
		{
			component: 'NikitHamal/transliteration Reference & Benchmarking Scripts',
			license: 'MIT License',
			attribution: 'Copyright Nikit Hamal',
			notes: 'Preserved MIT attribution in NOTICE, in-app notice.txt, and THIRD_PARTY_NOTICES.md; zero third-party model weights bundled.'
		},
		{
			component: 'Akshar Language Lab Community Corpus',
			license: 'CC0-1.0 Public Domain',
			attribution: 'Akshar Lab Community Contributors',
			notes: 'Explicitly dedicated public-domain linguistic pairs, words, and sentences.'
		}
	];
</script>

<svelte:head>
	<title>Licenses &amp; Notices · Akshar (अक्षर)</title>
</svelte:head>

<section class="page-header">
	<div class="container">
		<span class="eyebrow">Open-Source Compliance</span>
		<h1>Licenses &amp; Attribution Notices</h1>
		<p class="lead">
			Strict license hygiene across software, upstream keyboard code, and third-party linguistic
			datasets. No incompatible copyleft mixing, no proprietary dictionaries, and full upstream
			credit.
		</p>
	</div>
</section>

<section class="container stack-lg">
	<div class="table-wrap">
		<table>
			<thead>
				<tr>
					<th>Component / Dataset</th>
					<th>License</th>
					<th>Attribution</th>
					<th>Compliance Notes</th>
				</tr>
			</thead>
			<tbody>
				{#each licenseRows as row (row.component)}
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

	<div class="card stack-sm">
		<h2>Excerpt from <code>NOTICE</code></h2>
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
				class="btn btn-sm btn-secondary"
			>
				LICENSE ↗
			</a>
			<a
				href={githubBlobUrl(data.siteConfig.githubRepoUrl, 'NOTICE')}
				target="_blank"
				rel="noopener noreferrer"
				class="btn btn-sm btn-secondary"
			>
				NOTICE ↗
			</a>
			<a
				href={githubBlobUrl(data.siteConfig.githubRepoUrl, 'THIRD_PARTY_NOTICES.md')}
				target="_blank"
				rel="noopener noreferrer"
				class="btn btn-sm btn-ghost"
			>
				THIRD_PARTY_NOTICES.md ↗
			</a>
		</div>
	</div>
</section>
