<script lang="ts">
	import type { PageData } from './$types';
	import { COPY, pickText } from '$lib/i18n';
	import { usePreferences } from '$lib/preferences.svelte';
	import { transliterateSentence } from '$lib/engine/transliterator';
	import {
		CURRENT_RELEASE_TAG,
		getReleaseArtifact,
		releaseDownloadUrl,
		releasePageUrl
	} from '$lib/releases';
	import { HERO_COLLAGE_GRAPHIC } from '$lib/screenshots';

	interface Props {
		data: PageData;
	}

	let { data }: Props = $props();
	const prefs = usePreferences();
	const t = $derived(COPY[prefs.locale]);

	const offlineArtifact = getReleaseArtifact('offline');
	const offlineDownloadHref = $derived(
		releaseDownloadUrl(data.siteConfig.githubRepoUrl, offlineArtifact.filename)
	);

	let previewInput = $state('aaja office jaana ali dhila hunchha');
	const previewResult = $derived(transliterateSentence(previewInput));

	const sampleChips = [
		'namaste nepal',
		'aaja office jaana ali dhila hunchha',
		'mero naam akshar ho, kasto chha?',
		'kathmandu ramro chha, bholi ghar janchhu'
	];

	const pillars = $derived([
		{
			num: '01',
			title: pickText(prefs.locale, 'Akshar Keyboard', 'अक्षर किबोर्ड'),
			href: '/features',
			badge: pickText(prefs.locale, 'Android Alpha · 40% Focus', 'एन्ड्रोइड अल्फा · ४०% प्राथमिकता'),
			desc: pickText(
				prefs.locale,
				'Traditional Bakaman, Preeti-style mode, Direct Unicode Phonetic, Alphabet, smart Romanized Nepali, offline CLDR Nepali emoji search, swipe typing, and consistent keyboard height - Strict Offline, Offline Complete & Full editions.',
				'परम्परागत बकमान, प्रीति शैली, प्रत्यक्ष युनिकोड ध्वन्यात्मक, वर्णमाला, स्मार्ट रोमनाइज्ड, अफलाइन नेपाली इमोजी खोज र स्थिर उचाइ - पूर्ण अफलाइन, Offline Complete र पूर्ण संस्करणसहित।'
			)
		},
		{
			num: '02',
			title: pickText(prefs.locale, 'Akshar Engine', 'अक्षर इन्जिन'),
			href: '/developers',
			badge: pickText(prefs.locale, 'AKD1 · KMP · 35% Focus', 'AKD1 · KMP · ३५% प्राथमिकता'),
			desc: pickText(
				prefs.locale,
				'Shared offline KMP core (:core:nepali-linguistics) with compact AKD1 v1 binary lexicon (10.12 MB CI JVM heap), NFC Devanagari composition, akshara-safe deletion, Bikram Sambat & Preeti tools.',
				'कम्प्याक्ट AKD1 v1 बाइनरी शब्दकोश, देवनागरी संयोजन, अक्षर-सुरक्षित मेटाउने प्रणाली, बकमान म्यापिङ, रोमनाइज्ड र विक्रम संवत् उपकरणसहितको अफलाइन KMP कोर।'
			)
		},
		{
			num: '03',
			title: pickText(prefs.locale, 'Akshar Corpus', 'अक्षर भाषा कोष'),
			href: '/corpus',
			badge: pickText(prefs.locale, 'CC0-1.0 · 10% Focus', 'CC0-1.0 · १०% प्राथमिकता'),
			desc: pickText(
				prefs.locale,
				'Transparent, license-audited Nepali lexicons, informal Romanized chat mappings, and natural bilingual sentences - strictly separating verified open data from provisional starter sets.',
				'पारदर्शी र लाइसेन्स-प्रमाणित नेपाली शब्दकोष, च्याट रोमनाइज्ड जोडी र प्राकृतिक द्विभाषी वाक्यहरूको खुला भण्डार।'
			)
		},
		{
			num: '04',
			title: pickText(prefs.locale, 'Akshar Language Lab', 'अक्षर भाषा ल्याब'),
			href: '/lab',
			badge: pickText(
				prefs.locale,
				`10% Focus · ${data.stats.verified} verified`,
				`१०% प्राथमिकता · ${data.stats.verified} प्रमाणित`
			),
			desc: pickText(
				prefs.locale,
				'No-account community portal to submit Romanized pairs, Nepali words, sentences, or report wrong transliterations under CC0-1.0 with PII blocking and peer review.',
				'खाता बिना नै रोमनाइज्ड जोडी, नेपाली शब्द, वाक्य योगदान वा गलत रूपान्तरण रिपोर्ट गर्न मिल्ने CC0-1.0 खुला भाषा ल्याब।'
			)
		},
		{
			num: '05',
			title: pickText(prefs.locale, 'Akshar Benchmark', 'अक्षर बेन्चमार्क'),
			href: '/benchmark',
			badge: pickText(prefs.locale, '5% Focus · Honest Eval', '५% प्राथमिकता · इमान्दार मूल्याङ्कन'),
			desc: pickText(
				prefs.locale,
				'Reproducible evaluation against human-verified Nepali ground truth - actively expanding beyond the 215-item seed suite with zero fabricated scores or unverified claims.',
				'मानव-प्रमाणित नेपाली आधारमा पुनरुत्पादनीय मूल्याङ्कन - २१५-नमुना प्रारम्भिक सेटबाट विस्तार हुँदै, शून्य काल्पनिक अङ्कसहित।'
			)
		},
		{
			num: '06',
			title: pickText(prefs.locale, 'Akshar SDK & iOS', 'अक्षर SDK र iOS'),
			href: '/roadmap',
			badge: pickText(prefs.locale, 'Deferred · Post-v1.0', 'पछिका लागि स्थगित'),
			desc: pickText(
				prefs.locale,
				'Shared KMP core already compiles for JVM, Android, and Apple XCFramework; public SDK stability and native iOS UI are deferred (0% active focus) until Android daily-driver maturity.',
				'साझा KMP कोर JVM, एन्ड्रोइड र Apple XCFramework का लागि तयार छ; सार्वजनिक SDK र नेटिभ iOS एन्ड्रोइड दैनिक प्रयोग परिपक्व भएपछि अघि बढाइनेछ।'
			)
		}
	]);
</script>

<svelte:head>
	<title>Akshar (अक्षर) - {t.tagline}</title>
</svelte:head>

<section class="hero">
	<div class="container hero-grid">
		<div class="stack-md">
			<span class="eyebrow">{t.home.eyebrow}</span>
			<h1 class="deva">{t.home.heroTitle}</h1>
			<p class="hero-lead">{t.home.heroSubtitle}</p>

			<div class="row-wrap">
				<a href="/download#google-play-testing" class="btn btn-primary">
					{pickText(
						prefs.locale,
						'Join Google Play Testing',
						'गुगल प्ले परीक्षणमा जोडिनुहोस्'
					)} ->
				</a>
				<a
					href={offlineDownloadHref}
					class="btn btn-secondary"
					rel="noopener noreferrer"
				>
					{t.home.ctaDownload} ↓
				</a>
				<a href="/download#fdroid" class="btn btn-ghost">
					{pickText(prefs.locale, 'F-Droid & QR', 'F-Droid र QR')}
				</a>
				<a href="/playground" class="btn btn-ghost">{t.home.ctaPlayground}</a>
			</div>

			<div class="row-wrap trust-pills">
				<span class="badge badge-forest">
					{pickText(
						prefs.locale,
						'Google Play Closed Testing: Open',
						'गुगल प्ले क्लोज्ड टेस्टिङ: खुला'
					)}
				</span>
				<span class="badge badge-forest">
					{pickText(
						prefs.locale,
						'Strict Offline: Zero INTERNET permission',
						'पूर्ण अफलाइन: शून्य इन्टरनेट अनुमति'
					)}
				</span>
				<span class="badge">Apache-2.0</span>
				<span class="badge">CC0-1.0 Corpus</span>
				<span class="badge badge-amber">{CURRENT_RELEASE_TAG}</span>
			</div>
		</div>

		<figure class="collage-card card stack-sm">
			<div class="row-wrap" style="justify-content: space-between;">
				<span class="badge badge-forest">
					{pickText(
						prefs.locale,
						'Real Physical-Device Android Screenshots',
						'वास्तविक एन्ड्रोइड उपकरणका स्क्रिनसट'
					)}
				</span>
				<a href="/features#screenshots" class="collage-link">
					{pickText(prefs.locale, 'Inspect all 7 screens ->', 'सबै ७ स्क्रिन हेर्नुहोस् ->')}
				</a>
			</div>

			<a href="/features#screenshots" class="collage-frame" aria-label={pickText(prefs.locale, HERO_COLLAGE_GRAPHIC.altEn, HERO_COLLAGE_GRAPHIC.altNe)}>
				<img
					src={HERO_COLLAGE_GRAPHIC.src}
					width={HERO_COLLAGE_GRAPHIC.width}
					height={HERO_COLLAGE_GRAPHIC.height}
					alt={pickText(prefs.locale, HERO_COLLAGE_GRAPHIC.altEn, HERO_COLLAGE_GRAPHIC.altNe)}
					loading="eager"
					decoding="async"
					class="collage-img"
				/>
			</a>

			<figcaption class="collage-caption">
				{pickText(prefs.locale, HERO_COLLAGE_GRAPHIC.captionEn, HERO_COLLAGE_GRAPHIC.captionNe)}
			</figcaption>
		</figure>
	</div>
</section>

<section class="container" style="margin-top: 1.5rem;">
	<div class="callout callout-amber row-wrap" style="justify-content: space-between;">
		<div style="max-width: 74ch;">
			<strong>{t.home.alphaNoticeTitle}:</strong>
			{t.home.alphaNoticeBody}
		</div>
		<a
			href={releasePageUrl(data.siteConfig.githubRepoUrl)}
			target="_blank"
			rel="noopener noreferrer"
			class="btn btn-sm btn-secondary"
		>
			GitHub Release {CURRENT_RELEASE_TAG} ↗
		</a>
	</div>
</section>

<section class="container page-section" style="padding-bottom: 1rem;">
	<div class="card preview-card stack-md">
		<div class="preview-layout">
			<div class="stack-sm">
				<div class="row-wrap">
					<span class="badge badge-crimson">
						{pickText(prefs.locale, 'Client-side · 100% Offline', 'ब्राउजरमै · १००% अफलाइन')}
					</span>
					<span class="badge">
						{pickText(prefs.locale, 'Zero keystroke uploads', 'शून्य किस्ट्रोक अपलोड')}
					</span>
				</div>
				<h2 style="font-size: 1.4rem; margin: 0;">{t.home.previewTitle}</h2>
				<p style="font-size: 0.94rem; margin: 0;">{t.home.previewSubtitle}</p>

				<div class="row-wrap" style="padding-top: 0.2rem;">
					{#each sampleChips as chip (chip)}
						<button
							type="button"
							class="chip-btn"
							onclick={() => (previewInput = chip)}
						>
							{chip}
						</button>
					{/each}
				</div>

				<div class="row-wrap" style="padding-top: 0.35rem;">
					<a href="/playground" class="btn btn-sm btn-primary">{t.home.previewOpenFull} -></a>
					<a href="/playground?tab=phonetic" class="btn btn-sm btn-secondary">
						{pickText(prefs.locale, 'Try Unicode Phonetic Pad', 'युनिकोड ध्वन्यात्मक अभ्यास')}
					</a>
					<a href="/lab/transliteration" class="btn btn-sm btn-ghost">
						{pickText(prefs.locale, 'Report a wrong word', 'गलत शब्द रिपोर्ट')}
					</a>
				</div>
			</div>

			<div class="stack-sm">
				<label class="sr-only" for="home-mini-input">Romanized Nepali preview input</label>
				<input
					id="home-mini-input"
					type="text"
					bind:value={previewInput}
					placeholder="Type Romanized Nepali: namaste, chha, xa, ramro..."
					autocomplete="off"
					spellcheck="false"
				/>

				<div class="preview-output deva" aria-live="polite">
					{previewResult.output || 'नमस्ते नेपाल'}
				</div>

				<span class="form-hint">
					{pickText(
						prefs.locale,
						'Matches Akshar Engine phonetic lattice, vibhakti morphology & code-switch rules.',
						'अक्षर इन्जिनको ध्वन्यात्मक नियम, विभक्ति र अङ्ग्रेजी शब्द संरक्षणअनुसार चल्छ।'
					)}
				</span>
			</div>
		</div>
	</div>
</section>

<section class="container page-section">
	<div class="stack-sm" style="margin-bottom: 1.5rem;">
		<h2>{t.home.pillarsTitle}</h2>
		<p style="max-width: 68ch;">{t.home.pillarsSubtitle}</p>
	</div>

	<div class="grid-3">
		{#each pillars as pillar (pillar.num)}
			<a href={pillar.href} class="card pillar-card stack-sm">
				<div class="row-wrap" style="justify-content: space-between;">
					<span class="pillar-num">{pillar.num}</span>
					<span class="badge">{pillar.badge}</span>
				</div>
				<h3>{pillar.title}</h3>
				<p style="margin: 0; font-size: 0.92rem;">{pillar.desc}</p>
			</a>
		{/each}
	</div>
</section>

<section class="container page-section" style="padding-top: 0.5rem;">
	<div class="grid-2">
		<div class="card stack-sm">
			<span class="badge badge-forest" style="align-self: flex-start;">
				{pickText(
					prefs.locale,
					'Community Language Lab · No Account Needed',
					'सामुदायिक भाषा ल्याब · खाता आवश्यक छैन'
				)}
			</span>
			<h3>
				{pickText(prefs.locale, 'Help Improve Nepali Typing in 1 Click', 'एक क्लिकमै नेपाली टाइपिङ सुधारमा सघाउनुहोस्')}
			</h3>
			<p>
				{pickText(
					prefs.locale,
					'Akshar never collects private keystrokes. Instead, ordinary Nepali speakers voluntarily share Romanized variants, words, and sentences under CC0-1.0 - reviewed by peers before entering Akshar Corpus and offline lexicons.',
					'अक्षरले कहिल्यै निजी टाइपिङ संकलन गर्दैन। बरु नेपाली भाषीहरूले स्वेच्छाले रोमनाइज्ड रूप, शब्द र वाक्य CC0-1.0 अन्तर्गत साझा गर्नुहुन्छ - जुन सामुदायिक समीक्षापछि अफलाइन शब्दकोशमा समावेश हुन्छ।'
				)}
			</p>
			<div class="grid-4" style="margin-top: 0.25rem;">
				<div class="card-subtle">
					<div class="stat-value">{data.stats.verified}</div>
					<div class="stat-label">{pickText(prefs.locale, 'Verified', 'प्रमाणित')}</div>
				</div>
				<div class="card-subtle">
					<div class="stat-value">{data.stats.pending}</div>
					<div class="stat-label">{pickText(prefs.locale, 'Pending', 'बाँकी')}</div>
				</div>
				<div class="card-subtle">
					<div class="stat-value">{data.stats.total}</div>
					<div class="stat-label">{pickText(prefs.locale, 'Total', 'जम्मा')}</div>
				</div>
				<div class="card-subtle">
					<div class="stat-value">CC0</div>
					<div class="stat-label">{pickText(prefs.locale, 'Open Data', 'खुला डेटा')}</div>
				</div>
			</div>
			<div class="row-wrap" style="padding-top: 0.5rem;">
				<a href="/lab/transliteration" class="btn btn-sm btn-primary">
					{pickText(prefs.locale, 'Add Romanized Word', 'रोमनाइज्ड शब्द थप्नुहोस्')}
				</a>
				<a href="/lab/dictionary" class="btn btn-sm btn-secondary">
					{pickText(prefs.locale, 'Add Nepali Word', 'नेपाली शब्द थप्नुहोस्')}
				</a>
				<a href="/lab/verify" class="btn btn-sm btn-ghost">
					{pickText(prefs.locale, 'Verify Queue', 'प्रमाणीकरण लाम')}
				</a>
			</div>
		</div>

		<div class="card stack-sm">
			<span class="badge" style="align-self: flex-start;">
				{pickText(prefs.locale, 'Upstream Acknowledgment', 'मूल परियोजना आभार')}
			</span>
			<h3>{t.home.upstreamTitle}</h3>
			<p>{t.home.upstreamBody}</p>
			<p style="margin-bottom: 0.5rem;">
				Akshar also publishes an independent, transparent <a href="/contributors">AI-Assisted
					Development Policy</a>: <em>“Built with AI. Maintained by humans. Open to everyone.”</em>
			</p>
			<div class="row-wrap">
				<a href="/licenses" class="btn btn-sm btn-secondary">Licenses &amp; NOTICE</a>
				<a href="/privacy" class="btn btn-sm btn-ghost">Privacy Commitments</a>
				<a href="/contributors" class="btn btn-sm btn-ghost">Contributors</a>
			</div>
		</div>
	</div>
</section>

<style>
	.hero {
		padding: 2.75rem 0 2.25rem;
		background:
			radial-gradient(circle at 85% 15%, var(--accent-soft), transparent 45%),
			linear-gradient(180deg, var(--bg-subtle) 0%, var(--bg) 100%);
		border-bottom: 1px solid var(--border);
	}

	.hero-grid {
		display: grid;
		grid-template-columns: 0.96fr 1.14fr;
		gap: 2rem;
		align-items: center;
	}

	.hero-lead {
		font-size: 1.06rem;
		max-width: 56ch;
		margin: 0;
	}

	.trust-pills {
		padding-top: 0.25rem;
	}

	.collage-card {
		margin: 0;
		padding: 0.85rem;
		box-shadow: var(--shadow-md);
	}

	.collage-link {
		font-size: 0.82rem;
		font-weight: 700;
	}

	.collage-frame {
		display: block;
		border-radius: var(--radius-sm);
		overflow: hidden;
		border: 1px solid var(--border);
		background: #0f172a;
		transition:
			transform 0.16s ease,
			border-color 0.16s ease;
	}

	.collage-frame:hover {
		transform: translateY(-2px);
		border-color: var(--accent);
	}

	.collage-img {
		display: block;
		width: 100%;
		height: auto;
	}

	.collage-caption {
		font-size: 0.82rem;
		color: var(--text-muted);
		line-height: 1.45;
	}

	.preview-card {
		box-shadow: var(--shadow-sm);
	}

	.preview-layout {
		display: grid;
		grid-template-columns: 1fr 1fr;
		gap: 1.5rem;
		align-items: center;
	}

	.preview-output {
		min-height: 82px;
		padding: 0.95rem 1rem;
		border-radius: var(--radius-sm);
		background: var(--bg-subtle);
		border: 1px solid var(--border);
		font-size: 1.38rem;
		font-weight: 600;
		color: var(--text);
		word-break: break-word;
	}

	.chip-btn {
		font-family: var(--font-mono);
		font-size: 0.76rem;
		padding: 0.24rem 0.56rem;
		border-radius: 999px;
		border: 1px solid var(--border-strong);
		background: var(--bg-subtle);
		color: var(--text);
		cursor: pointer;
	}

	.chip-btn:hover {
		border-color: var(--accent);
		color: var(--accent);
	}

	.pillar-card {
		color: inherit;
		text-decoration: none;
		transition:
			transform 0.15s ease,
			border-color 0.15s ease;
	}

	.pillar-card:hover {
		text-decoration: none;
		border-color: var(--accent);
		transform: translateY(-2px);
	}

	.pillar-num {
		font-family: var(--font-mono);
		font-weight: 800;
		font-size: 0.85rem;
		color: var(--accent);
	}

	@media (max-width: 960px) {
		.hero-grid,
		.preview-layout {
			grid-template-columns: 1fr;
		}
	}
</style>
