<script lang="ts">
	import type { PageData } from './$types';
	import { githubBlobUrl, githubTreeUrl } from '$lib/releases';
	import lexiconFacts from '$lib/lexiconFacts.json';

	interface Props {
		data: PageData;
	}

	let { data }: Props = $props();

	const datasetCatalog = [
		{
			name: 'Provisional Built-In Starter Lexicon',
			scope: '~1,580 everyday Nepali words + 110 bigrams',
			license: 'Apache-2.0 (Project-authored)',
			status: 'Shipped (Provisional)',
			notes:
				'Explicitly disclosed starter vocabulary inside :core:nepali-linguistics so offline typing works out of the box while larger audited corpora are merged.'
		},
		{
			name: 'Compiled Nepali Offline Lexicon (AKD1 v1)',
			scope: `${lexiconFacts.entriesText} Nepali entries + ${lexiconFacts.pairHeads} pair heads (source tree)`,
			license: `Each part keeps its own licence (${lexiconFacts.licenceParts.join(', ')})`,
			status: 'Bundled Offline',
			notes:
				`Origin of the entries: ${lexiconFacts.originText}. ${lexiconFacts.quarantineText}`
		},
		{
			name: 'SCOWL English Wordlist (en_US)',
			scope: '~58,000 English words',
			license: 'MIT-like / Permissive BSD',
			status: 'Verified External Source',
			notes:
				'Replaces unverified upstream English wordlist to power accurate Nepali–English code-switching and bilingual typing.'
		},
		{
			name: 'Akshar Lab Community Transliteration Pairs',
			scope: 'Growing CC0 community dataset (Target: 25,000+ verified pairs)',
			license: 'CC0-1.0 Public Domain',
			status: 'Active Collection',
			notes:
				'Real informal Nepali chat spellings (xa/cha/chha, hunxa/hunchha), honorifics, and place names exported strictly after verification.'
		},
		{
			name: 'Akshar Lab Parallel Nepali Sentences',
			scope: 'Growing CC0 community dataset (Target: 15,000+ tagged sentences)',
			license: 'CC0-1.0 Public Domain',
			status: 'Active Collection',
			notes:
				'Tagged standard, colloquial, mixed-nepali-english, regional, and literary sentences split cleanly into train vs. held-out evaluation sets.'
		}
	];

	const targetTable = [
		{ dataset: 'Romanized ↔ Devanagari Pairs', current: 'Baseline + Lab Queue', target: '25,000+ verified pairs (adjustable)', license: 'CC0-1.0' },
		{ dataset: 'Bundled Offline Nepali Lexicon (AKD1)', current: `${lexiconFacts.entriesText} entries (open sources only)`, target: 'Continuous human-verified refinement', license: 'Per part (see Licenses)' },
		{ dataset: 'Parallel Romanized–Devanagari Sentences', current: 'Lab Queue + Eval Seed', target: '15,000+ tagged sentences', license: 'CC0-1.0' },
		{ dataset: 'English Code-Switch Lexicon', current: '~58k SCOWL en_US', target: 'Maintained bilingual whitelist', license: 'Permissive' }
	];
</script>

<svelte:head>
	<title>Akshar Corpus · Akshar (अक्षर)</title>
</svelte:head>

<section class="page-header">
	<div class="container">
		<span class="eyebrow">Open Linguistic Data · Full Provenance</span>
		<h1>Akshar Corpus</h1>
		<p class="lead">
			Open, auditable, license-clean Nepali linguistic datasets. We never scrape private messages,
			never obscure provenance, and strictly separate provisional starter lists from verified
			community and third-party datasets.
		</p>
	</div>
</section>

<section class="container stack-lg">
	<div class="callout callout-amber">
		<strong>Lexicon Architecture &amp; Provenance Disclosure:</strong> Akshar compiles its offline
		Nepali lexicon into the compact <code>AKD1</code> v1 binary format. {lexiconFacts.summaryText}
		It ships alongside the 58,000-word SCOWL <code>en_US</code> lexicon and ~1,580-word starter fallback.
	</div>

	<div class="stack-md">
		<h2>Dataset Catalog &amp; Provenance</h2>
		<div class="table-wrap">
			<table>
				<thead>
					<tr>
						<th>Dataset</th>
						<th>Scale</th>
						<th>License</th>
						<th>Status</th>
						<th>Provenance Notes</th>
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
	</div>

	<div class="stack-md">
		<h2>Community Growth Targets (Adjustable Milestones)</h2>
		<p>
			Targets are living community milestones - never fabricated statistics. Every verified record is
			published transparently in the repository.
		</p>
		<div class="table-wrap">
			<table>
				<thead>
					<tr>
						<th>Corpus Track</th>
						<th>Current Baseline</th>
						<th>Adjustable Target</th>
						<th>License</th>
					</tr>
				</thead>
				<tbody>
					{#each targetTable as row (row.dataset)}
						<tr>
							<td><strong>{row.dataset}</strong></td>
							<td>{row.current}</td>
							<td>{row.target}</td>
							<td><code>{row.license}</code></td>
						</tr>
					{/each}
				</tbody>
			</table>
		</div>
	</div>

	<div class="grid-2">
		<div class="card stack-sm">
			<h3>Verified JSONL Export Schema</h3>
			<p>
				Unverified submissions in Akshar Lab are <strong>never</strong> exported. Only entries with
				<code>status = "verified"</code> and explicit <code>cc0_consent = true</code> enter JSONL
				corpus drops:
			</p>
			<pre><code>{`{"id":"ctr_9a2f...","kind":"transliteration","romanized_input":"hunchha","devanagari_text":"हुन्छ","alternative_spellings":["huncha","hunxa"],"license":"CC0-1.0","confirm_count":3,"verified_at":"2026-12-19T08:00:00Z"}`}</code></pre>
		</div>

		<div class="card stack-sm">
			<h3>Provenance &amp; Licensing Policy</h3>
			<ul class="clean-list">
				<li><strong>Zero License Laundering:</strong> LGPL-2.1 MPP dictionaries stay in clean external data modules with full attribution; Apache-2.0 source code remains pure.</li>
				<li><strong>Zero Private Keystroke Harvesting:</strong> Keyboard apps never silently upload user typing to grow the corpus.</li>
				<li><strong>NFC Canonicalization:</strong> All Devanagari entries pass Unicode NFC normalization and double-virama sanitization before commit.</li>
				<li><strong>PII Quarantine:</strong> Emails, phone numbers, card numbers, and tokens are blocked on intake and scrubbed on review.</li>
			</ul>
			<div class="row-wrap" style="padding-top: 0.4rem;">
				<a
					href={githubTreeUrl(data.siteConfig.githubRepoUrl, 'corpus')}
					target="_blank"
					rel="noopener noreferrer"
					class="btn btn-sm btn-secondary"
				>
					Browse corpus/ on GitHub ↗
				</a>
				<a
					href={githubBlobUrl(data.siteConfig.githubRepoUrl, 'docs/CORPUS_GOVERNANCE.md')}
					target="_blank"
					rel="noopener noreferrer"
					class="btn btn-sm btn-ghost"
				>
					CORPUS_GOVERNANCE.md ↗
				</a>
			</div>
		</div>
	</div>
</section>

<style>
	.clean-list {
		margin: 0;
		padding-left: 1.2rem;
		display: flex;
		flex-direction: column;
		gap: 0.48rem;
		color: var(--text-muted);
		font-size: 0.92rem;
	}
</style>
