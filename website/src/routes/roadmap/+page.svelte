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

	const focusAllocation = $derived([
		{
			area: pickText(prefs.locale, 'Android Keyboard', 'एन्ड्रोइड किबोर्ड'),
			percent: 40,
			badge: 'badge-crimson',
			note: pickText(
				prefs.locale,
				'Daily-driver typing ergonomics, 5 Nepali layouts plus English US, consistent height, settings polish, accessibility, and OEM QA.',
				'दैनिक टाइपिङ सहजता, ५ नेपाली र अङ्ग्रेजी लेआउट, स्थिर उचाइ, सेटिङ सुधार, पहुँचयोग्यता र उपकरण परीक्षण।'
			)
		},
		{
			area: pickText(prefs.locale, 'Akshar Engine', 'अक्षर इन्जिन'),
			percent: 35,
			badge: 'badge-crimson',
			note: pickText(
				prefs.locale,
				'Offline Romanized Nepali accuracy, AKD1 binary lexicon, contextual prediction, morphology, and conservative autocorrect.',
				'अफलाइन रोमनाइज्ड शुद्धता, AKD1 बाइनरी शब्दकोश, सन्दर्भ सुझाव, रूप संरचना र सुरक्षित स्वचालित सुधार।'
			)
		},
		{
			area: pickText(prefs.locale, 'Akshar Corpus', 'अक्षर भाषा कोष'),
			percent: 10,
			badge: 'badge-forest',
			note: pickText(
				prefs.locale,
				'License-audited Nepali lexicons, informal chat spellings, bigrams, and clean CC0-1.0 community dataset curation.',
				'इजाजतपत्र जाँच गरिएका नेपाली शब्दकोश, च्याट हिज्जे, बाइग्राम र शुद्ध CC0-1.0 सामुदायिक तथ्याङ्क संकलन।'
			)
		},
		{
			area: pickText(prefs.locale, 'Akshar Lab and Website', 'अक्षर ल्याब र वेबसाइट'),
			percent: 10,
			badge: 'badge-forest',
			note: pickText(
				prefs.locale,
				'Simple contributor portal, interactive browser keyboard playground, and clear release downloads.',
				'सरल योगदान पोर्टल, ब्राउजरमै चल्ने प्रत्यक्ष किबोर्ड प्रयोगशाला र स्पष्ट रिलिज डाउनलोड।'
			)
		},
		{
			area: pickText(prefs.locale, 'Akshar Benchmark', 'अक्षर गुणस्तर मापन'),
			percent: 5,
			badge: 'badge-amber',
			note: pickText(
				prefs.locale,
				'Expanding honest evaluation beyond the 215-item seed suite and running reproducible CI non-regression checks.',
				'२१५-प्रविष्टि बीज परीक्षणभन्दा माथि इमान्दार मूल्याङ्कन विस्तार र पुनरुत्पादनयोग्य CI जाँच।'
			)
		},
		{
			area: pickText(prefs.locale, 'Public SDK stability', 'सार्वजनिक SDK स्थिरता'),
			percent: 0,
			badge: '',
			note: pickText(
				prefs.locale,
				'Deferred until Android reaches daily-driver maturity. Shared KMP core stays clean and buildable.',
				'एन्ड्रोइड दैनिक प्रयोगका लागि परिपक्व नभएसम्म स्थगित। साझा KMP कोर सफा र बिल्डयोग्य रहनेछ।'
			)
		},
		{
			area: pickText(prefs.locale, 'Native iOS app', 'नेटिभ iOS एप'),
			percent: 0,
			badge: '',
			note: pickText(
				prefs.locale,
				'Deferred until Android reaches daily-driver maturity. Existing ios/ scaffolds and Apple KMP targets are preserved.',
				'एन्ड्रोइड परिपक्व नभएसम्म स्थगित। हालका ios/ संरचना र Apple KMP लक्ष्य सुरक्षित राखिएका छन्।'
			)
		}
	]);

	const phases = $derived([
		{
			phase: pickText(prefs.locale, 'Phase 0: Project foundation', 'चरण ०: परियोजना आधार'),
			status: pickText(prefs.locale, 'Completed', 'सम्पन्न'),
			badge: 'badge-forest',
			items: [
				pickText(
					prefs.locale,
					'Forked FlorisBoard commit 2a44855c preserving full upstream Git history and Apache-2.0 attribution.',
					'मूल Git इतिहास र Apache-2.0 श्रेय सुरक्षित राख्दै FlorisBoard कमिट 2a44855c बाट सुरुआत।'
				),
				pickText(
					prefs.locale,
					'Established Akshar identity, ADRs 0001 to 0004, threat model, and automated GitHub Actions CI.',
					'अक्षर पहिचान, ADR 0001 देखि 0004, सुरक्षा मोडेल र स्वचालित GitHub Actions CI स्थापना।'
				)
			]
		},
		{
			phase: pickText(prefs.locale, 'Phase 1: Functional Android Alpha', 'चरण १: कार्यशील एन्ड्रोइड अल्फा'),
			status: pickText(prefs.locale, 'Shipped', 'उपलब्ध'),
			badge: 'badge-forest',
			items: [
				pickText(
					prefs.locale,
					'Shipped :core:nepali-linguistics KMP core, Traditional Bakaman, Preeti shift mode, Romanized Nepali, Alphabet, and English QWERTY.',
					':core:nepali-linguistics कोर, परम्परागत बकमान, प्रीति मोड, रोमनाइज्ड नेपाली, वर्णमाला र अङ्ग्रेजी लेआउट सार्वजनिक।'
				),
				pickText(
					prefs.locale,
					'Shipped CI-verified zero-INTERNET Strict Offline APK, SHA-256 checksums, Nepali themes, and Nepali UI translations.',
					'CI प्रमाणित शून्य-INTERNET पूर्ण अफलाइन APK, SHA-256 चेकसम, नेपाली थिम र नेपाली UI अनुवाद उपलब्ध।'
				)
			]
		},
		{
			phase: pickText(
				prefs.locale,
				`Phase 2 and 3: AKD1 Engine, Unicode Phonetic, Utilities, and Open Lexicon (${CURRENT_RELEASE_TAG})`,
				`चरण २ र ३: AKD1 इन्जिन, युनिकोड ध्वन्यात्मक, उपकरण र खुला शब्दकोश (${CURRENT_RELEASE_TAG})`
			),
			status: pickText(prefs.locale, `Shipped (${CURRENT_RELEASE_TAG})`, `उपलब्ध (${CURRENT_RELEASE_TAG})`),
			badge: 'badge-forest',
			items: [
				pickText(
					prefs.locale,
					`Current source-tree Nepali lexicon holds ${lexiconFacts.entriesText} entries (${lexiconFacts.akdSizeText}) rebuilt from open sources only. ${lexiconFacts.quarantineText}`,
					`हालको स्रोत कोडमा नेपाली शब्दकोश खुला स्रोतबाट मात्र पुनर्निर्माण गरिएको छ (${lexiconFacts.entriesText} प्रविष्टि, ${lexiconFacts.akdSizeText})।`
				),
				pickText(
					prefs.locale,
					'Shipped signed org.projectakshar.keyboard APKs, self-hosted F-Droid repo, Google Play Closed Testing, and CycloneDX 1.5 SBOMs.',
					'स्थायी हस्ताक्षरित org.projectakshar.keyboard APK, आफ्नै F-Droid रिपोजिटरी, गुगल प्ले क्लोज्ड टेस्टिङ र CycloneDX 1.5 SBOM उपलब्ध।'
				),
				pickText(
					prefs.locale,
					'Shipped 14 day and night themes (plus your own photo), 9-step Quick Guide, Bikram Sambat calendar, animated Nepali stickers, and Language Lab.',
					'१४ दिन र रातका थिम (साथै आफ्नै फोटो), ९-चरण द्रुत मार्गदर्शन, विक्रम संवत् पात्रो, चल्ने नेपाली स्टिकर र भाषा ल्याब सञ्चालन।'
				)
			]
		},
		{
			phase: pickText(
				prefs.locale,
				'Phase 4 and 5: Corpus scale, physical-device QA, accessibility, and Android v1.0',
				'चरण ४ र ५: भाषा कोष विस्तार, भौतिक उपकरण परीक्षण, पहुँचयोग्यता र एन्ड्रोइड v1.0'
			),
			status: pickText(prefs.locale, 'Active focus', 'सक्रिय प्राथमिकता'),
			badge: 'badge-amber',
			items: [
				pickText(
					prefs.locale,
					'Expand Akshar Corpus and Benchmark beyond the 215-item seed suite using verified Language Lab submissions.',
					'प्रमाणित भाषा ल्याब योगदानबाट भाषा कोष र बेन्चमार्कलाई २१५-प्रविष्टि बीज परीक्षणभन्दा माथि विस्तार गर्ने।'
				),
				pickText(
					prefs.locale,
					'Complete physical-device profiling for voice typing, neural transliteration, and Emoji Studio across everyday Android phones.',
					'साधारण एन्ड्रोइड फोनहरूमा भ्वाइस टाइपिङ, न्युरल रूपान्तरण र इमोजी स्टुडियोको भौतिक परीक्षण पूरा गर्ने।'
				),
				pickText(
					prefs.locale,
					'Complete TalkBack accessibility audit in Nepali and English, plus broader app compatibility QA.',
					'नेपाली र अङ्ग्रेजीमा TalkBack पहुँचयोग्यता समीक्षा र विभिन्न एप अनुकूलता परीक्षण सम्पन्न गर्ने।'
				)
			]
		},
		{
			phase: pickText(
				prefs.locale,
				'Deferred track: Native iOS app and public SDK stability',
				'स्थगित खण्ड: नेटिभ iOS एप र सार्वजनिक SDK स्थिरता'
			),
			status: pickText(prefs.locale, 'Deferred (post v1.0)', 'स्थगित (v1.0 पछि)'),
			badge: '',
			items: [
				pickText(
					prefs.locale,
					'Native Swift keyboard extension and public SemVer SDK stabilization remain deferred until Android reaches daily-driver maturity.',
					'एन्ड्रोइड दैनिक प्रयोगका लागि परिपक्व नभएसम्म नेटिभ Swift किबोर्ड र सार्वजनिक SDK स्थिरता स्थगित रहनेछ।'
				),
				pickText(
					prefs.locale,
					'Existing :core:nepali-linguistics Apple targets (iosArm64 and iosSimulatorArm64) stay buildable and tested in CI.',
					'हालका :core:nepali-linguistics Apple लक्ष्य (iosArm64 र iosSimulatorArm64) CI मा परीक्षण भइरहनेछन्।'
				)
			]
		}
	]);
</script>

<svelte:head>
	<title>{pickText(prefs.locale, 'Roadmap: Akshar', 'कार्ययोजना: अक्षर')}</title>
	<meta
		name="description"
		content={pickText(
			prefs.locale,
			`Project Akshar roadmap (${CURRENT_RELEASE_TAG}): active focus allocation, shipped milestones, lexicon quarantine note, and deferred iOS track.`,
			`प्रोजेक्ट अक्षर कार्ययोजना (${CURRENT_RELEASE_TAG}): सक्रिय प्राथमिकता विभाजन, उपलब्ध माइलस्टोन, शब्दकोश क्वारेन्टाइन विवरण र स्थगित iOS खण्ड।`
		)}
	/>
</svelte:head>

<section class="page-header">
	<div class="container">
		<h1>{pickText(prefs.locale, 'Ecosystem and keyboard roadmap', 'इकोसिस्टम र किबोर्ड कार्ययोजना')}</h1>
		<p class="lead">
			{pickText(
				prefs.locale,
				`Current release: ${CURRENT_RELEASE_TAG}. Every milestone is gated on linguistic accuracy, privacy invariants, and clean licensing, prioritizing Android daily-driver maturity first.`,
				`हालको संस्करण: ${CURRENT_RELEASE_TAG}। हरेक माइलस्टोन भाषिक शुद्धता, गोपनीयता नियम र सफा इजाजतपत्रमा आधारित छ; हाल मुख्य ध्यान एन्ड्रोइडको दैनिक परिपक्वतामा छ।`
			)}
		</p>
		<div class="row-wrap page-header-actions">
			<a
				href={releasePageUrl(data.siteConfig.githubRepoUrl)}
				target="_blank"
				rel="noopener noreferrer"
				class="btn btn-primary"
			>
				{pickText(prefs.locale, `Release ${CURRENT_RELEASE_TAG}`, `रिलिज ${CURRENT_RELEASE_TAG}`)}
			</a>
			<a
				href={githubBlobUrl(data.siteConfig.githubRepoUrl, 'ROADMAP.md')}
				target="_blank"
				rel="noopener noreferrer"
				class="btn btn-tonal"
			>
				ROADMAP.md
			</a>
		</div>
	</div>
</section>

<div class="container stack-xl page-body">
	<section class="card stack-md" aria-labelledby="focus-heading">
		<div class="stack-xs">
			<h2 id="focus-heading" class="section-heading">
				{pickText(prefs.locale, 'Where engineering effort goes today', 'हाल इन्जिनियरिङ प्रयासको विभाजन')}
			</h2>
			<p class="muted-copy focus-lead">
				{pickText(
					prefs.locale,
					'75% of active focus goes into Android Keyboard (40%) and Akshar Engine (35%) so daily Nepali typing feels reliable. Native iOS and public SDK stability stay at 0% until Android v1.0.',
					'७५% सक्रिय ध्यान एन्ड्रोइड किबोर्ड (४०%) र अक्षर इन्जिन (३५%) मा छ ताकि दैनिक नेपाली टाइपिङ भरपर्दो बनोस्। नेटिभ iOS र सार्वजनिक SDK स्थिरता एन्ड्रोइड v1.0 सम्म स्थगित छन्।'
				)}
			</p>
		</div>

		<div class="allocation-list">
			{#each focusAllocation as item (item.area)}
				<div class="alloc-row">
					<div class="alloc-head">
						<div class="row-between">
							<strong>{item.area}</strong>
							<span class={`badge ${item.badge} tabular`}>{item.percent}%</span>
						</div>
						<span class="alloc-note">{item.note}</span>
					</div>
					<div class="alloc-bar-track" aria-hidden="true">
						<div
							class="alloc-bar-fill"
							class:is-deferred={item.percent === 0}
							style={`width: ${Math.max(item.percent, 0)}%;`}
						></div>
					</div>
				</div>
			{/each}
		</div>
	</section>

	<section class="callout callout-amber stack-xs" aria-labelledby="quarantine-heading">
		<h2 id="quarantine-heading" class="callout-title">
			{pickText(prefs.locale, 'Open lexicon rebuild and quarantine note', 'खुला शब्दकोश पुनर्निर्माण र क्वारेन्टाइन')}
		</h2>
		<p class="callout-copy">{lexiconFacts.quarantineText}</p>
	</section>

	<section class="tonal-list" aria-label={pickText(prefs.locale, 'Roadmap phases', 'कार्ययोजनाका चरणहरू')}>
		{#each phases as p (p.phase)}
			<article class="tonal-item stack-sm">
				<div class="row-between">
					<h2 class="phase-title">{p.phase}</h2>
					<span class={`badge ${p.badge}`}>{p.status}</span>
				</div>
				<ul class="clean-list">
					{#each p.items as item (item)}
						<li>{item}</li>
					{/each}
				</ul>
			</article>
		{/each}
	</section>

	<div class="row-between footer-strip">
		<span class="muted-copy">
			{pickText(
				prefs.locale,
				'Want the full phase-by-phase repository checklist?',
				'पूर्ण चरणगत रिपोजिटरी सूची हेर्न चाहनुहुन्छ?'
			)}
		</span>
		<a
			href={githubBlobUrl(data.siteConfig.githubRepoUrl, 'ROADMAP.md')}
			target="_blank"
			rel="noopener noreferrer"
			class="btn btn-sm btn-tonal"
		>
			ROADMAP.md
		</a>
	</div>
</div>

<style>
	.section-heading {
		margin: 0;
	}

	.focus-lead {
		max-width: var(--prose-max);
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

	.allocation-list {
		display: flex;
		flex-direction: column;
		gap: 3px;
	}

	.alloc-row {
		display: flex;
		flex-direction: column;
		gap: 0.5rem;
		padding: 0.95rem 1.1rem;
		border-radius: var(--shape-connected-inner);
		background: var(--surface-container-lowest);
		border: 1px solid transparent;
	}

	.alloc-row:first-child {
		border-top-left-radius: var(--radius-xl);
		border-top-right-radius: var(--radius-xl);
	}

	.alloc-row:last-child {
		border-bottom-left-radius: var(--radius-xl);
		border-bottom-right-radius: var(--radius-xl);
	}

	.alloc-head {
		display: flex;
		flex-direction: column;
		gap: 0.25rem;
	}

	.alloc-note {
		font-size: 0.88rem;
		color: var(--ink-secondary);
	}

	.alloc-bar-track {
		width: 100%;
		height: 8px;
		border-radius: var(--radius-pill);
		background: var(--surface-container-high);
		overflow: hidden;
	}

	.alloc-bar-fill {
		height: 100%;
		border-radius: var(--radius-pill);
		background: var(--accent-primary);
	}

	.alloc-bar-fill.is-deferred {
		background: transparent;
	}

	.phase-title {
		font-size: var(--type-h3);
		margin: 0;
	}

	.footer-strip {
		padding-top: 1.25rem;
		border-top: 1px solid var(--outline-hairline);
	}

	@media (prefers-contrast: more) {
		.alloc-row {
			border-color: var(--border-control);
		}
	}
</style>
