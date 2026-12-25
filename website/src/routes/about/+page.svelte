<script lang="ts">
	import type { PageData } from './$types';
	import { githubBlobUrl } from '$lib/releases';

	interface Props {
		data: PageData;
	}

	let { data }: Props = $props();
</script>

<svelte:head>
	<title>About Akshar · Akshar (अक्षर)</title>
</svelte:head>

<section class="page-header">
	<div class="container">
		<span class="eyebrow">Mission &amp; Independence</span>
		<h1>About Akshar (<span class="deva">अक्षर</span>)</h1>
		<p class="lead">
			<em>Your language. Your keyboard. Your privacy.</em> - An independent, community-driven,
			Apache-2.0 open-source Nepali language technology ecosystem.
		</p>
	</div>
</section>

<section class="container stack-lg">
	<div class="grid-2">
		<div class="card stack-sm">
			<h2>Why Akshar Exists</h2>
			<p>
				Tens of millions of Nepali speakers type daily across phones and computers, yet have long
				faced an unfair trade-off: proprietary keyboards with opaque telemetry or ads, or
				open-source keyboards that treat Devanagari and Traditional Bakaman as secondary layouts.
			</p>
			<p style="margin-bottom: 0;">
				Akshar exists to make high-precision Nepali typing - Traditional Bakaman, Preeti-style
				muscle memory, Direct Unicode Phonetic, Alphabet, and smart informal Romanized Nepali -
				completely open, offline-capable, auditable, and free from surveillance forever.
			</p>
		</div>

		<div class="card stack-sm">
			<h2>Independent Community Governance</h2>
			<p>
				Akshar is not backed by ad networks, data brokers, or closed platforms. All keyboard code is
				published under <strong>Apache License 2.0</strong>, community linguistic data under
				<strong>CC0-1.0</strong>, and architectural decisions are recorded publicly in ADRs and
				<code>GOVERNANCE.md</code>.
			</p>
			<div class="row-wrap">
				<a
					href={githubBlobUrl(data.siteConfig.githubRepoUrl, 'GOVERNANCE.md')}
					target="_blank"
					rel="noopener noreferrer"
					class="btn btn-sm btn-secondary"
				>
					GOVERNANCE.md ↗
				</a>
				<a href="/privacy" class="btn btn-sm btn-ghost">Privacy Policy</a>
				<a href="/licenses" class="btn btn-sm btn-ghost">Licenses</a>
			</div>
		</div>
	</div>

	<div class="card stack-md">
		<h2>The Six-Pillar Ecosystem</h2>
		<div class="grid-3">
			<div class="card-subtle">
				<strong>1. Akshar Keyboard</strong>
				<p style="margin: 0.35rem 0 0; font-size: 0.9rem;">Android Alpha today (Strict Offline, Offline Complete &amp; Full, 40% active focus); native iOS deferred until Android daily-driver maturity.</p>
			</div>
			<div class="card-subtle">
				<strong>2. Akshar Engine</strong>
				<p style="margin: 0.35rem 0 0; font-size: 0.9rem;">Offline Kotlin Multiplatform Devanagari &amp; AKD1 binary lexicon engine (35% active focus).</p>
			</div>
			<div class="card-subtle">
				<strong>3. Akshar Corpus</strong>
				<p style="margin: 0.35rem 0 0; font-size: 0.9rem;">Audited, provenance-tracked open Nepali wordlists and parallel sentences (10% focus).</p>
			</div>
			<div class="card-subtle">
				<strong>4. Akshar Lab &amp; Website</strong>
				<p style="margin: 0.35rem 0 0; font-size: 0.9rem;">No-account CC0-1.0 contribution portal and interactive browser playground (10% focus).</p>
			</div>
			<div class="card-subtle">
				<strong>5. Akshar Benchmark</strong>
				<p style="margin: 0.35rem 0 0; font-size: 0.9rem;">Human-verified Nepali evaluation methodology expanding beyond the 215-item seed suite (5% focus).</p>
			</div>
			<div class="card-subtle">
				<strong>6. Akshar SDK &amp; iOS</strong>
				<p style="margin: 0.35rem 0 0; font-size: 0.9rem;">Shared KMP core preserved for Android/JVM/Apple; public SDK stability &amp; native iOS deferred (0% active focus) until Android v1.0.</p>
			</div>
		</div>
	</div>
</section>
