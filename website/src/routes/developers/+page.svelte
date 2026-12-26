<script lang="ts">
	import type { PageData } from './$types';
	import { pickText } from '$lib/i18n';
	import { usePreferences } from '$lib/preferences.svelte';
	import { githubBlobUrl, githubTreeUrl } from '$lib/releases';

	interface Props {
		data: PageData;
	}

	let { data }: Props = $props();
	const prefs = usePreferences();

	const apis = $derived([
		{
			symbol: 'RomanizedNepaliTransliterator',
			summary: pickText(
				prefs.locale,
				'Hybrid phonetic syllable lattice and lexicon transliterator with bigram context, English code-switching preservation, and URL, email, and handle bypass.',
				'बाइग्राम सन्दर्भ, अङ्ग्रेजी शब्द संरक्षण र URL/इमेल/ह्यान्डल छोड्ने क्षमतासहितको हाइब्रिड ध्वन्यात्मक रूपान्तरण इन्जिन।'
			)
		},
		{
			symbol: 'DevanagariUnicodeComposer',
			summary: pickText(
				prefs.locale,
				'NFC Devanagari canonicalizer, double-virama guard, conjunct handling, and optional Preeti visual-order pre-base i-kar reordering.',
				'NFC देवनागरी मानकीकरण, दोहोरो हलन्त सुरक्षा, संयुक्ताक्षर संयोजन र ऐच्छिक प्रीति इ-कार क्रमबद्धता।'
			)
		},
		{
			symbol: 'DevanagariDeletionEngine',
			summary: pickText(
				prefs.locale,
				'Code-point-step Devanagari matra and virama deletion that preserves atomic emoji ZWJ deletion and computes akshara cursor boundaries.',
				'अक्षर र मात्राअनुसार देवनागरी मेट्ने इन्जिन जसले इमोजी ZWJ क्रम पनि सुरक्षित राख्छ।'
			)
		},
		{
			symbol: 'BakamanKeyMapper',
			summary: pickText(
				prefs.locale,
				'47-key MPP/LTK Traditional Nepali Bakaman normal and shift mapping plus Preeti half-consonant shift overrides.',
				'MPP/LTK परम्परागत नेपाली बकमान सामान्य र शिफ्ट म्यापिङ तथा प्रीति अर्ध-व्यञ्जन शिफ्ट नियमहरू।'
			)
		},
		{
			symbol: 'NepaliWordPredictor & NepaliAutocorrectEngine',
			summary: pickText(
				prefs.locale,
				'Prefix completions, bigram next-word predictions, weighted edit-distance scoring, and conservative confidence-gated corrections.',
				'शब्द पूरा गर्ने, अर्को शब्द सुझाव दिने र सुरक्षित सीमामा रहेर मात्र सुधार गर्ने इन्जिन।'
			)
		},
		{
			symbol: 'BikramSambatCalendar & PreetiUnicodeConverter',
			summary: pickText(
				prefs.locale,
				'Verified Bikram Sambat and Gregorian calendar conversion plus bidirectional Preeti and Unicode Devanagari utilities.',
				'प्रमाणित विक्रम संवत् र इस्वी संवत् रूपान्तरण तथा प्रीति र युनिकोड देवनागरी रूपान्तरण उपकरण।'
			)
		}
	]);
</script>

<svelte:head>
	<title>{pickText(prefs.locale, 'Developers and Architecture: Akshar', 'विकासकर्ता र वास्तुकला: अक्षर')}</title>
	<meta
		name="description"
		content={pickText(
			prefs.locale,
			'Developer guide for Project Akshar: shared Kotlin Multiplatform and JS engine, Android keyboard, Go /api/v1 backend, and open-source build instructions.',
			'प्रोजेक्ट अक्षर विकासकर्ता निर्देशिका: साझा Kotlin Multiplatform र JS इन्जिन, एन्ड्रोइड किबोर्ड, Go /api/v1 सेवा र बिल्ड निर्देशन।'
		)}
	/>
</svelte:head>

<section class="page-header">
	<div class="container">
		<h1>{pickText(prefs.locale, 'Build with Akshar', 'अक्षरसँग निर्माण गर्नुहोस्')}</h1>
		<p class="lead">
			{pickText(
				prefs.locale,
				'Embed offline Nepali transliteration, Devanagari composition, Bakaman mapping, Bikram Sambat dates, and Preeti conversion using the shared Kotlin Multiplatform core and Kotlin/JS browser bundle.',
				'साझा Kotlin Multiplatform कोर र Kotlin/JS ब्राउजर बन्डल प्रयोग गरी अफलाइन नेपाली रूपान्तरण, देवनागरी संयोजन, बकमान म्यापिङ, विक्रम संवत् मिति र प्रीति रूपान्तरण प्रयोग गर्नुहोस्।'
			)}
		</p>
		<div class="row-wrap header-links">
			<a
				href={githubTreeUrl(data.siteConfig.githubRepoUrl, 'core/nepali-linguistics')}
				target="_blank"
				rel="noopener noreferrer"
				class="btn btn-primary"
			>
				core/nepali-linguistics
			</a>
			<a href="/docs" class="btn btn-outline">
				{pickText(prefs.locale, 'Documentation hub', 'कागजात केन्द्र')}
			</a>
		</div>
	</div>
</section>

<div class="container stack-xl dev-body">
	<div class="callout callout-amber">
		<strong>{pickText(prefs.locale, 'Priority note:', 'प्राथमिकता सूचना:')}</strong>
		{pickText(
			prefs.locale,
			' The shared :core:nepali-linguistics module and AKD1 v1 binary lexicon are actively developed every release (35% focus) and compile for Android, JVM, JS, and Apple targets. Public SemVer SDK stability and native iOS UI remain deferred until Android v1.0 maturity.',
			' साझा :core:nepali-linguistics मोड्युल र AKD1 v1 बाइनरी शब्दकोश हरेक रिलिजमा सक्रिय रूपमा विकास भइरहेका छन् (३५% ध्यान) र Android, JVM, JS तथा Apple लक्ष्यमा कम्पाइल हुन्छन्। सार्वजनिक SDK स्थिरता र नेटिभ iOS UI एन्ड्रोइड v1.0 पछि मात्र अघि बढाइनेछ।'
		)}
	</div>

	<section class="grid-3" aria-label={pickText(prefs.locale, 'Architecture principles', 'वास्तुकला आधार')}>
		<article class="card stack-sm">
			<span class="badge badge-forest" style="align-self: flex-start;">
				{pickText(prefs.locale, '100% offline core', 'शतप्रतिशत अफलाइन कोर')}
			</span>
			<h2 style="margin: 0; font-size: var(--type-h3);">
				{pickText(prefs.locale, 'Zero network calls', 'शून्य नेटवर्क कल')}
			</h2>
			<p class="card-copy">
				{pickText(
					prefs.locale,
					'Pure deterministic Kotlin Multiplatform logic with no HTTP clients, telemetry hooks, or external API keys.',
					'कुनै HTTP क्लाइन्ट, टेलिमेट्री वा बाह्य API कुञ्जी बिनाको शुद्ध Kotlin Multiplatform कोड।'
				)}
			</p>
		</article>

		<article class="card stack-sm">
			<span class="badge badge-crimson" style="align-self: flex-start;">Apache-2.0</span>
			<h2 style="margin: 0; font-size: var(--type-h3);">
				{pickText(prefs.locale, 'Shared Kotlin/JS web engine', 'साझा Kotlin/JS वेब इन्जिन')}
			</h2>
			<p class="card-copy">
				{pickText(
					prefs.locale,
					'The website compiles the real Akshar core into akshar-core.mjs and runs it inside a Web Worker with zero typed-text network requests.',
					'वेबसाइटले वास्तविक अक्षर कोरलाई akshar-core.mjs मा संकलित गरी Web Worker भित्र चलाउँछ; टाइप गरिएको पाठ कहिल्यै नेटवर्कमा जाँदैन।'
				)}
			</p>
		</article>

		<article class="card stack-sm">
			<span class="badge" style="align-self: flex-start;">Go /api/v1</span>
			<h2 style="margin: 0; font-size: var(--type-h3);">
				{pickText(prefs.locale, 'Separated backend API', 'छुट्टै गो ब्याकएन्ड API')}
			</h2>
			<p class="card-copy">
				{pickText(
					prefs.locale,
					'Optional accounts, daily challenges, leaderboards, and Voice Lab workflows are cleanly isolated behind the Go /api/v1 boundary alongside PostgreSQL.',
					'ऐच्छिक खाता, दैनिक चुनौती, तालिका र स्वर प्रयोगशाला सेवाहरू Go /api/v1 र PostgreSQL मार्फत अलग रूपमा व्यवस्थित छन्।'
				)}
			</p>
		</article>
	</section>

	<section class="grid-2" aria-label={pickText(prefs.locale, 'Setup snippets', 'सेटअप उदाहरण')}>
		<div class="card stack-sm">
			<h2 style="margin: 0; font-size: var(--type-h3);">
				{pickText(prefs.locale, 'Android and JVM Gradle setup', 'Android र JVM Gradle सेटअप')}
			</h2>
			<pre><code>// settings.gradle.kts
include(":core:nepali-linguistics")

// app/build.gradle.kts
dependencies &#123;
    implementation(project(":core:nepali-linguistics"))
&#125;</code></pre>
			<pre><code>import org.akshar.linguistics.RomanizedNepaliTransliterator

val engine = RomanizedNepaliTransliterator()
val candidates = engine.transliterate(
    romanizedWord = "hunchha",
    previousNepaliWord = "ढिला",
    maxCandidates = 5
)</code></pre>
		</div>

		<div class="card stack-sm">
			<h2 style="margin: 0; font-size: var(--type-h3);">
				{pickText(prefs.locale, 'Website and Go API boundary', 'वेबसाइट र Go API संरचना')}
			</h2>
			<p class="card-copy">
				{pickText(
					prefs.locale,
					'Existing SvelteKit Language Lab routes (/api/contributions, /api/vocabulary) remain intact while optional community features mount under /api/v1.',
					'हालका SvelteKit भाषा ल्याब मार्ग (/api/contributions, /api/vocabulary) यथावत रहनेछन् र नयाँ सामुदायिक सेवा /api/v1 अन्तर्गत चल्नेछन्।'
				)}
			</p>
			<pre><code># Website dev &amp; tests
cd website
npm run check &amp;&amp; npm test

# Apple XCFramework (macOS + Xcode)
./gradlew :core:nepali-linguistics:assembleNepaliLinguisticsKitXCFramework</code></pre>
		</div>
	</section>

	<section class="stack-md" aria-labelledby="api-surface-heading">
		<h2 id="api-surface-heading">
			{pickText(prefs.locale, 'Core API surface (org.akshar.linguistics)', 'मुख्य API संरचना (org.akshar.linguistics)')}
		</h2>
		<div class="grid-2">
			{#each apis as api (api.symbol)}
				<article class="card stack-sm">
					<code class="api-symbol">{api.symbol}</code>
					<p class="card-copy">{api.summary}</p>
				</article>
			{/each}
		</div>
	</section>

	<div class="row-wrap">
		<a
			href={githubTreeUrl(data.siteConfig.githubRepoUrl, 'sdk')}
			target="_blank"
			rel="noopener noreferrer"
			class="btn btn-outline"
		>
			sdk/
		</a>
		<a
			href={githubBlobUrl(data.siteConfig.githubRepoUrl, 'docs/ARCHITECTURE.md')}
			target="_blank"
			rel="noopener noreferrer"
			class="btn btn-ghost"
		>
			ARCHITECTURE.md
		</a>
		<a
			href={githubBlobUrl(data.siteConfig.githubRepoUrl, 'docs/IOS.md')}
			target="_blank"
			rel="noopener noreferrer"
			class="btn btn-ghost"
		>
			docs/IOS.md
		</a>
	</div>
</div>

<style>
	.dev-body {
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

	.api-symbol {
		align-self: flex-start;
		word-break: break-word;
	}
</style>
