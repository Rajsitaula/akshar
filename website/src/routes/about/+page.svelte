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

	const pillars = $derived([
		{
			name: pickText(prefs.locale, '1. Akshar Keyboard', '१. अक्षर किबोर्ड'),
			desc: pickText(
				prefs.locale,
				'Android Alpha today (Strict Offline, Offline Complete, and Full editions, 40% active focus). Native iOS waits until Android daily-driver maturity.',
				'हाल एन्ड्रोइड अल्फा उपलब्ध (पूर्ण अफलाइन, Offline Complete र पूर्ण संस्करण, ४०% सक्रिय ध्यान)। नेटिभ iOS एन्ड्रोइड परिपक्व भएपछि अघि बढाइनेछ।'
			)
		},
		{
			name: pickText(prefs.locale, '2. Akshar Engine', '२. अक्षर इन्जिन'),
			desc: pickText(
				prefs.locale,
				'Offline Kotlin Multiplatform Devanagari and AKD1 binary lexicon engine (35% active focus).',
				'अफलाइन Kotlin Multiplatform देवनागरी र AKD1 बाइनरी शब्दकोश इन्जिन (३५% सक्रिय ध्यान)।'
			)
		},
		{
			name: pickText(prefs.locale, '3. Akshar Corpus', '३. अक्षर भाषा कोष'),
			desc: pickText(
				prefs.locale,
				'Audited, provenance-tracked open Nepali wordlists and parallel sentences (10% focus).',
				'स्रोत अभिलेखित र इजाजतपत्र स्पष्ट भएका खुला नेपाली शब्दसूची तथा समानान्तर वाक्यहरू (१०% ध्यान)।'
			)
		},
		{
			name: pickText(prefs.locale, '4. Akshar Lab and Website', '४. अक्षर ल्याब र वेबसाइट'),
			desc: pickText(
				prefs.locale,
				'Browser-local Playground, CC0-1.0 contribution portal, and Word Review tools (10% focus).',
				'ब्राउजरभित्रै चल्ने प्रयोगशाला, CC0-1.0 योगदान पोर्टल र शब्द समीक्षा उपकरण (१०% ध्यान)।'
			)
		},
		{
			name: pickText(prefs.locale, '5. Akshar Benchmark', '५. अक्षर गुणस्तर मापन'),
			desc: pickText(
				prefs.locale,
				'Human-verified Nepali evaluation methodology expanding beyond the 215-item seed suite (5% focus).',
				'२१५-प्रविष्टि बीज परीक्षणभन्दा माथि विस्तार हुँदै गरेको मानव-प्रमाणित नेपाली मूल्याङ्कन विधि (५% ध्यान)।'
			)
		},
		{
			name: pickText(prefs.locale, '6. Akshar SDK and iOS', '६. अक्षर SDK र iOS'),
			desc: pickText(
				prefs.locale,
				'Shared KMP core preserved for Android, JVM, and Apple targets; public SDK stability and native iOS deferred until Android v1.0.',
				'Android, JVM र Apple का लागि साझा KMP कोर सुरक्षित राखिएको छ; सार्वजनिक SDK स्थिरता र नेटिभ iOS एन्ड्रोइड v1.0 पछि मात्र सुरु गरिनेछ।'
			)
		}
	]);
</script>

<svelte:head>
	<title>{pickText(prefs.locale, 'About Akshar: Akshar', 'अक्षरको बारेमा: अक्षर')}</title>
	<meta
		name="description"
		content={pickText(
			prefs.locale,
			'About Project Akshar: our mission, independent Apache-2.0 governance, FlorisBoard attribution, and the six-pillar open Nepali language ecosystem.',
			'प्रोजेक्ट अक्षरको बारेमा: हाम्रो उद्देश्य, स्वतन्त्र Apache-2.0 शासन, FlorisBoard श्रेय र छ-आधारस्तम्भ खुला नेपाली भाषा इकोसिस्टम।'
		)}
	/>
</svelte:head>

<section class="page-header">
	<div class="container">
		<h1>
			{pickText(prefs.locale, 'About Akshar', 'अक्षरको बारेमा')}
			{#if prefs.locale === 'en'}
				(<span lang="ne">अक्षर</span>)
			{/if}
		</h1>
		<p class="lead">
			{pickText(
				prefs.locale,
				'Your language. Your keyboard. Your privacy. An independent, community-driven, Apache-2.0 open-source Nepali language technology ecosystem.',
				'तपाईंको भाषा। तपाईंको किबोर्ड। तपाईंको गोपनीयता। स्वतन्त्र, समुदाय-सञ्चालित र Apache-2.0 खुला स्रोत नेपाली भाषा प्रविधि इकोसिस्टम।'
			)}
		</p>
		<div class="row-wrap page-header-actions">
			<a href="/keyboard" class="btn btn-primary">
				{pickText(prefs.locale, 'Try the keyboard', 'किबोर्ड चलाउनुहोस्')}
			</a>
			<a href="/vision" class="btn btn-tonal">
				{pickText(prefs.locale, 'Read vision', 'दृष्टिकोण पढ्नुहोस्')}
			</a>
			<a href="/privacy" class="btn btn-ghost">
				{pickText(prefs.locale, 'Privacy Policy', 'गोपनीयता नीति')}
			</a>
		</div>
	</div>
</section>

<div class="container stack-xl page-body">
	<div class="grid-2">
		<section class="editorial-col stack-sm">
			<h2>{pickText(prefs.locale, 'Why Akshar exists', 'अक्षर किन आवश्यक छ')}</h2>
			<p class="prose-copy">
				{pickText(
					prefs.locale,
					'Tens of millions of Nepali speakers type daily across phones and computers, yet have long faced an unfair trade-off: proprietary keyboards with opaque telemetry or ads, or open-source keyboards that treat Devanagari and Traditional Bakaman as secondary layouts.',
					'करोडौं नेपाली भाषीहरू हरेक दिन फोन र कम्प्युटरमा टाइप गर्छन्, तर लामो समयदेखि विज्ञापन र अपारदर्शी डेटा संकलन गर्ने किबोर्ड वा देवनागरी र बकमानलाई दोस्रो प्राथमिकतामा राख्ने विकल्पबीच छान्न बाध्य थिए।'
				)}
			</p>
			<p class="prose-copy">
				{pickText(
					prefs.locale,
					'Akshar exists to make high-precision Nepali typing (Traditional Bakaman, Preeti-style muscle memory, Direct Unicode Phonetic, Alphabet, and smart informal Romanized Nepali) open, offline-capable, auditable, and free from surveillance.',
					'अक्षरले परम्परागत बकमान, प्रीति शैली, प्रत्यक्ष युनिकोड ध्वन्यात्मक, वर्णमाला र स्मार्ट रोमनाइज्ड नेपाली टाइपिङलाई खुला, अफलाइन चल्ने, परीक्षणीय र निगरानीरहित बनाउन काम गर्छ।'
				)}
			</p>
		</section>

		<section class="editorial-col stack-sm">
			<h2>{pickText(prefs.locale, 'Independent community governance', 'स्वतन्त्र सामुदायिक शासन')}</h2>
			<p class="prose-copy">
				{pickText(
					prefs.locale,
					'Akshar is not backed by ad networks, data brokers, or closed platforms. Keyboard code is published under Apache License 2.0, community linguistic data under CC0-1.0, and architectural decisions are recorded publicly in ADRs and GOVERNANCE.md.',
					'अक्षर विज्ञापन सञ्जाल, डेटा दलाल वा बन्द प्लेटफर्मको अधीनमा छैन। किबोर्ड कोड Apache License 2.0 मा, सामुदायिक भाषिक तथ्याङ्क CC0-1.0 मा र प्राविधिक निर्णयहरू सार्वजनिक रूपमा GOVERNANCE.md मा अभिलेखित छन्।'
				)}
			</p>
			<div class="row-wrap action-row">
				<a
					href={githubBlobUrl(data.siteConfig.githubRepoUrl, 'GOVERNANCE.md')}
					target="_blank"
					rel="noopener noreferrer"
					class="btn btn-sm btn-tonal"
				>
					GOVERNANCE.md
				</a>
				<a href="/vision" class="btn btn-sm btn-ghost">
					{pickText(prefs.locale, 'Read vision', 'दृष्टिकोण पढ्नुहोस्')}
				</a>
				<a href="/privacy" class="btn btn-sm btn-ghost">
					{pickText(prefs.locale, 'Privacy Policy', 'गोपनीयता नीति')}
				</a>
			</div>
		</section>
	</div>

	<section class="stack-md" aria-labelledby="pillars-heading">
		<h2 id="pillars-heading" class="section-heading">
			{pickText(prefs.locale, 'The six-pillar ecosystem', 'छ-आधारस्तम्भ इकोसिस्टम')}
		</h2>
		<div class="pillars-group">
			{#each pillars as pillar (pillar.name)}
				<div class="pillar-item">
					<h3>{pillar.name}</h3>
					<p class="muted-copy">{pillar.desc}</p>
				</div>
			{/each}
		</div>
	</section>

	<section class="card attribution-panel stack-sm" aria-labelledby="upstream-heading">
		<h2 id="upstream-heading" class="section-heading">
			{pickText(
				prefs.locale,
				'Built on FlorisBoard (Apache-2.0)',
				'FlorisBoard (Apache-2.0) को आधारमा निर्मित'
			)}
		</h2>
		<p class="prose-copy">
			{pickText(
				prefs.locale,
				'Akshar is an independent Apache-2.0 derivative of FlorisBoard, preserving full upstream Git history and copyright notices from commit 2a44855c. Akshar is not affiliated with, sponsored by, or endorsed by the FlorisBoard project.',
				'अक्षर FlorisBoard को स्वतन्त्र Apache-2.0 परियोजना हो, जसमा कमिट 2a44855c देखिको मूल Git इतिहास र प्रतिलिपि अधिकार सूचना सुरक्षित छन्। अक्षर FlorisBoard परियोजनासँग आबद्ध वा समर्थित छैन।'
			)}
		</p>
		<div class="row-wrap">
			<a href="/licenses" class="btn btn-tonal btn-sm">
				{pickText(prefs.locale, 'Licenses and notices', 'इजाजतपत्र र सूचना')}
			</a>
			<a href="/support" class="btn btn-ghost btn-sm">
				{pickText(prefs.locale, 'Support Akshar', 'अक्षरलाई सहयोग')}
			</a>
		</div>
	</section>
</div>

<style>
	.section-heading {
		margin: 0;
	}

	.editorial-col h2 {
		margin-bottom: 0.35rem;
	}

	.prose-copy {
		margin: 0;
		font-size: 0.98rem;
		line-height: 1.72;
		color: var(--ink-secondary);
		max-width: var(--prose-max);
	}

	.action-row {
		padding-top: 0.35rem;
	}

	.pillars-group {
		display: grid;
		grid-template-columns: repeat(auto-fit, minmax(min(260px, 100%), 1fr));
		gap: 3px;
		border-radius: var(--radius-2xl);
		overflow: hidden;
	}

	.pillar-item {
		background: var(--surface-container-low);
		border: 1px solid transparent;
		padding: 1.25rem 1.35rem;
	}

	.pillar-item h3 {
		margin: 0 0 0.4rem;
		font-size: var(--type-h3);
	}

	.attribution-panel {
		max-width: 78ch;
	}

	@media (prefers-contrast: more) {
		.pillar-item {
			border-color: var(--border-control);
		}
	}
</style>
