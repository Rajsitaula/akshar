<script lang="ts">
	import type { PageData } from './$types';
	import { pickText } from '$lib/i18n';
	import { usePreferences } from '$lib/preferences.svelte';
	import { CURRENT_RELEASE_TAG, githubBlobUrl, releasePageUrl } from '$lib/releases';
	import lexiconFacts from '$lib/lexiconFacts.json';

	interface Props {
		data: PageData;
	}

	let { data }: Props = $props();
	const prefs = usePreferences();

	const focusAllocation = [
		{
			area: 'Android Keyboard',
			percent: 40,
			badge: 'badge-crimson',
			note: 'Daily-driver typing ergonomics, 5 Nepali layouts + English US, consistent height, settings polish, accessibility, and OEM QA.'
		},
		{
			area: 'Akshar Engine',
			percent: 35,
			badge: 'badge-crimson',
			note: 'Offline Romanized Nepali accuracy, AKD1 binary lexicon, contextual prediction, vibhakti morphology, and conservative autocorrect.'
		},
		{
			area: 'Akshar Corpus',
			percent: 10,
			badge: 'badge-forest',
			note: 'License-audited Nepali lexicons, informal chat spellings, bigrams, and clean CC0-1.0 community dataset curation.'
		},
		{
			area: 'Akshar Lab & Website',
			percent: 10,
			badge: 'badge-forest',
			note: 'Simple 1-click contributor portal (no GitHub account needed), interactive browser Playground, and up-to-date downloads.'
		},
		{
			area: 'Akshar Benchmark',
			percent: 5,
			badge: 'badge-amber',
			note: 'Expanding honest evaluation beyond the 215-item seed suite and running reproducible CI non-regression checks.'
		},
		{
			area: 'Akshar SDK (Public Stability)',
			percent: 0,
			badge: '',
			note: 'Deferred until Android reaches daily-driver maturity. Shared KMP core stays clean and buildable.'
		},
		{
			area: 'Native iOS App',
			percent: 0,
			badge: '',
			note: 'Deferred until Android reaches daily-driver maturity. Existing ios/ scaffolds and Apple KMP targets are preserved.'
		}
	];

	const phases = [
		{
			phase: 'Phase 0 - Project Foundation',
			status: 'Completed',
			badge: 'badge-forest',
			items: [
				'Forked FlorisBoard commit 2a44855c preserving full upstream Git history and Apache-2.0 attribution.',
				'Established Akshar identity, coexistence package ID (org.akshar.keyboard), ADRs 0001-0004, threat model, and green GitHub Actions CI.'
			]
		},
		{
			phase: 'Phase 1 - Functional Android Alpha (v0.1.0-alpha.1)',
			status: 'Shipped',
			badge: 'badge-forest',
			items: [
				'Shipped :core:nepali-linguistics KMP core, Traditional Bakaman + Preeti shift mode, Romanized Nepali, Direct Alphabet, and English QWERTY.',
				'Shipped first Strict Offline (CI-verified zero INTERNET) and Full debug APKs with SHA-256 checksums, 4 Nepali Snygg themes, and 1,015/1,015 Nepali UI strings.'
			]
		},
		{
			phase: `Phase 2 & 3 - AKD1 Engine, Unicode Phonetic, Utilities & Ergonomics (v0.2.0 - ${CURRENT_RELEASE_TAG})`,
			status: `Shipped (${CURRENT_RELEASE_TAG})`,
			badge: 'badge-forest',
			items: [
				`Shipped compact AKD1 v1 binary lexicon alongside MPP Nepali (LGPL-2.1) & ~58k SCOWL English dictionaries (${lexiconFacts.lastReleaseWithQuarantinedLists?.tag}: ${lexiconFacts.lastReleaseWithQuarantinedLists?.entriesText} Nepali entries; the lexicon in the source tree has since been rebuilt from open sources only and holds ${lexiconFacts.entriesText} entries).`,
				'Shipped permanently signed org.projectakshar.keyboard APKs, self-hosted GitHub Pages F-Droid repository, Google Play Closed Testing (Strict Offline), and CycloneDX 1.5 SBOMs.',
				'Shipped graphical 9-step Quick Guide tour, 6 new Nepali art themes (10 built-in total), 1-step-per-screen onboarding wizard with top-right EN | ने app language toggle, physical keyboard Nepali mapping, larger 7-8/row emoji grid, and 1-tap Smartbar selection actions.',
				'Shipped 24 original Apache-2.0 illustrated Nepali character stickers, 116 artistic Devanagari text stickers (SIL OFL-1.1 fonts), custom text-to-sticker generator, and pure-Kotlin transparent animated GIF / static PNG auto-delivery.',
				'Launched Akshar Website, interactive browser Playground, Akshar Language Lab (CC0-1.0), Corpus pipeline, and CI benchmark runner.'
			]
		},
		{
			phase: 'Phase 4 & 5 - Corpus Scale, Physical-Device QA, Accessibility & Android v1.0',
			status: 'Active Focus',
			badge: 'badge-amber',
			items: [
				'Expand Akshar Corpus & Benchmark beyond the 215-item seed suite using community-verified Akshar Lab submissions and openly licensed Nepali datasets (and evaluate experimental neural fallback on physical phones).',
				'Evaluate optional ad-free GIF search provider isolated strictly to Full Edition.',
				'Complete 15+ Android app compatibility QA, low-end physical-device profiling, full Nepali/English TalkBack accessibility audit, and official F-Droid.org main repository submission.'
			]
		},
		{
			phase: 'Deferred Track - Native iOS App & Public SDK Stability (0% Active Focus)',
			status: 'Deferred (Post-v1.0)',
			badge: '',
			items: [
				'Native iOS keyboard extension (Swift UIInputViewController + SwiftUI companion app) and public SemVer SDK stabilization are explicitly deferred until Android reaches daily-driver maturity.',
				'Existing :core:nepali-linguistics Apple targets (iosArm64 / iosSimulatorArm64) and ios/ scaffolds remain preserved and tested in CI so future iOS work starts cleanly without requiring Allow Full Access.'
			]
		}
	];
</script>

<svelte:head>
	<title>Roadmap · Akshar (अक्षर)</title>
</svelte:head>

<section class="page-header">
	<div class="container">
		<span class="eyebrow">Android-First Milestone Delivery · Current: {CURRENT_RELEASE_TAG}</span>
		<h1>{pickText(prefs.locale, 'Ecosystem & Keyboard Roadmap', 'इकोसिस्टम र किबोर्ड कार्ययोजना')}</h1>
		<p class="lead">
			{pickText(
				prefs.locale,
				'Synchronized with verified repository progress. Every milestone is gated on linguistic accuracy, privacy invariants, and clean licensing - focusing engineering effort on Android daily-driver maturity before expanding to iOS or public SDK stability.',
				'प्रमाणित रिपोजिटरी प्रगतिअनुसार अद्यावधिक गरिएको कार्ययोजना। हाल मुख्य ध्यान एन्ड्रोइड किबोर्ड र अफलाइन नेपाली इन्जिनलाई दैनिक प्रयोगका लागि परिपक्व बनाउनु हो।'
			)}
		</p>
	</div>
</section>

<section class="container stack-lg">
	<div class="card stack-md">
		<div class="row-wrap" style="justify-content: space-between;">
			<div>
				<span class="badge badge-crimson" style="margin-bottom: 0.4rem;">Revised Focus Allocation</span>
				<h2 style="margin: 0;">Where Engineering Effort Goes Today</h2>
			</div>
			<a
				href={releasePageUrl(data.siteConfig.githubRepoUrl)}
				target="_blank"
				rel="noopener noreferrer"
				class="btn btn-sm btn-secondary"
			>
				Latest Release {CURRENT_RELEASE_TAG} ↗
			</a>
		</div>
		<p style="margin: 0; max-width: 74ch;">
			75% of active focus goes directly into <strong>Android Keyboard (40%)</strong> and
			<strong>Akshar Engine (35%)</strong> so Nepali typing feels fast, reliable, and genuinely
			useful every day. <strong>Native iOS (0%)</strong> and <strong>public SDK stability (0%)</strong>
			are intentionally deferred until Android reaches daily-driver maturity.
		</p>

		<div class="allocation-list">
			{#each focusAllocation as item (item.area)}
				<div class="alloc-row">
					<div class="alloc-head">
						<div class="row-wrap">
							<strong>{item.area}</strong>
							<span class={`badge ${item.badge}`}>{item.percent}%</span>
						</div>
						<span class="form-hint">{item.note}</span>
					</div>
					<div class="alloc-bar-track" aria-hidden="true">
						<div
							class={`alloc-bar-fill ${item.percent === 0 ? 'is-deferred' : ''}`}
							style={`width: ${Math.max(item.percent, 0)}%;`}
						></div>
					</div>
				</div>
			{/each}
		</div>
	</div>

	<div class="stack-md">
		{#each phases as p (p.phase)}
			<article class="card stack-sm">
				<div class="row-wrap" style="justify-content: space-between;">
					<h2 style="font-size: 1.25rem; margin: 0;">{p.phase}</h2>
					<span class={`badge ${p.badge}`}>{p.status}</span>
				</div>
				<ul class="clean-list">
					{#each p.items as item (item)}
						<li>{item}</li>
					{/each}
				</ul>
			</article>
		{/each}
	</div>

	<div class="card-subtle row-wrap" style="justify-content: space-between;">
		<span>Want the complete phase-by-phase repository checklist?</span>
		<a
			href={githubBlobUrl(data.siteConfig.githubRepoUrl, 'ROADMAP.md')}
			target="_blank"
			rel="noopener noreferrer"
			class="btn btn-sm btn-secondary"
		>
			View ROADMAP.md on GitHub ↗
		</a>
	</div>
</section>

<style>
	.allocation-list {
		display: flex;
		flex-direction: column;
		gap: 0.9rem;
	}

	.alloc-row {
		display: flex;
		flex-direction: column;
		gap: 0.42rem;
		padding: 0.85rem 1rem;
		border-radius: var(--radius-sm);
		border: 1px solid var(--border);
		background: var(--bg-subtle);
	}

	.alloc-head {
		display: flex;
		flex-direction: column;
		gap: 0.25rem;
	}

	.alloc-bar-track {
		width: 100%;
		height: 8px;
		border-radius: 999px;
		background: var(--bg);
		border: 1px solid var(--border);
		overflow: hidden;
	}

	.alloc-bar-fill {
		height: 100%;
		border-radius: 999px;
		background: var(--accent);
	}

	.alloc-bar-fill.is-deferred {
		background: transparent;
	}

	.clean-list {
		margin: 0;
		padding-left: 1.2rem;
		display: flex;
		flex-direction: column;
		gap: 0.42rem;
		color: var(--text-muted);
		font-size: 0.93rem;
	}
</style>
