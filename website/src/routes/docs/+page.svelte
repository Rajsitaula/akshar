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
	let query = $state('');

	const docGroups = $derived([
		{
			category: pickText(prefs.locale, 'Architecture and engine', 'वास्तुकला र इन्जिन'),
			items: [
				{
					title: 'ARCHITECTURE.md',
					path: 'docs/ARCHITECTURE.md',
					desc: pickText(
						prefs.locale,
						'End-to-end system architecture, KMP core boundaries, shared Kotlin/JS web worker, and edition flavors.',
						'समग्र प्रणाली वास्तुकला, KMP कोर सीमा, साझा Kotlin/JS वेब वर्कर र संस्करण संरचना।'
					)
				},
				{
					title: 'LANGUAGE_ENGINE.md',
					path: 'docs/LANGUAGE_ENGINE.md',
					desc: pickText(
						prefs.locale,
						'Romanized transliteration lattice, phonetic keys, prediction scoring, and conservative autocorrection.',
						'रोमनाइज्ड रूपान्तरण ल्याटिस, ध्वन्यात्मक कुञ्जी, सुझाव स्कोरिङ र सुरक्षित सुधार।'
					)
				},
				{
					title: 'NEPALI_LAYOUTS.md',
					path: 'docs/NEPALI_LAYOUTS.md',
					desc: pickText(
						prefs.locale,
						'MPP/LTK Traditional Bakaman specification, Preeti half-consonant mode, Unicode Phonetic, and Alphabet layout.',
						'परम्परागत बकमान, प्रीति अर्ध-व्यञ्जन मोड, युनिकोड ध्वन्यात्मक र वर्णमाला लेआउट विवरण।'
					)
				},
				{
					title: 'IOS.md',
					path: 'docs/IOS.md',
					desc: pickText(
						prefs.locale,
						'Apple XCFramework architecture, memory strategy, and offline design without Full Access.',
						'Apple XCFramework वास्तुकला, मेमोरी रणनीति र पूर्ण पहुँच बिना अफलाइन डिजाइन।'
					)
				}
			]
		},
		{
			category: pickText(prefs.locale, 'Corpus, Lab, and Go /api/v1', 'भाषा कोष, ल्याब र Go /api/v1'),
			items: [
				{
					title: 'CORPUS_GOVERNANCE.md',
					path: 'docs/CORPUS_GOVERNANCE.md',
					desc: pickText(
						prefs.locale,
						'Dataset provenance, CC0-1.0 rules, separate source licenses, and quality review gates.',
						'तथ्याङ्क स्रोत, CC0-1.0 नियम, स्रोतगत इजाजतपत्र र गुणस्तर समीक्षा चरण।'
					)
				},
				{
					title: 'BENCHMARK_METHODOLOGY.md',
					path: 'docs/BENCHMARK_METHODOLOGY.md',
					desc: pickText(
						prefs.locale,
						'Human-verified Nepali ground truth, held-out evaluation splits, and reproducible testing protocol.',
						'मानव-प्रमाणित नेपाली मूल्याङ्कन, अलग परीक्षण सेट र पुनरुत्पादनयोग्य जाँच विधि।'
					)
				},
				{
					title: 'LAB_MODERATION.md',
					path: 'docs/LAB_MODERATION.md',
					desc: pickText(
						prefs.locale,
						'Language Lab submission states, Turnstile and rate limits, PII filters, and export gates.',
						'भाषा ल्याब अवस्था, Turnstile र सीमा, PII फिल्टर र निकासी जाँच नियम।'
					)
				},
				{
					title: '04-backend-and-privacy-architecture.md',
					path: 'docs/website-redesign/04-backend-and-privacy-architecture.md',
					desc: pickText(
						prefs.locale,
						'Go /api/v1 backend boundary, optional accounts, Voice Lab consent model, and local-only typing rule.',
						'Go /api/v1 ब्याकएन्ड सीमा, ऐच्छिक खाता, स्वर प्रयोगशाला सहमति र स्थानीय टाइपिङ नियम।'
					)
				}
			]
		},
		{
			category: pickText(prefs.locale, 'Policies, security, and community', 'नीति, सुरक्षा र समुदाय'),
			items: [
				{
					title: 'AI_POLICY.md',
					path: 'AI_POLICY.md',
					desc: pickText(
						prefs.locale,
						'Built with AI. Maintained by humans. Open to everyone. Accountability and upstream respect.',
						'AI को सहायतामा निर्मित, मानवद्वारा सञ्चालित, सबैका लागि खुला र उत्तरदायित्व नीति।'
					)
				},
				{
					title: 'THREAT_MODEL.md',
					path: 'docs/THREAT_MODEL.md',
					desc: pickText(
						prefs.locale,
						'IME threat model covering sensitive fields, clipboard hardening, archive safety, and Lab security.',
						'संवेदनशील फिल्ड, क्लिपबोर्ड सुरक्षा, आर्काइभ जाँच र ल्याब सुरक्षा मोडेल।'
					)
				},
				{
					title: 'LICENSING.md',
					path: 'docs/LICENSING.md',
					desc: pickText(
						prefs.locale,
						'Apache-2.0 compliance, FlorisBoard attribution history, and third-party notices.',
						'Apache-2.0 पालना, FlorisBoard श्रेय इतिहास र तेस्रो पक्षीय सूचनाहरू।'
					)
				},
				{
					title: 'CONTRIBUTING.md',
					path: 'CONTRIBUTING.md',
					desc: pickText(
						prefs.locale,
						'How to submit pull requests, report layout bugs, and run automated checks.',
						'pull request पठाउने, लेआउट त्रुटि रिपोर्ट गर्ने र स्वचालित परीक्षण चलाउने तरिका।'
					)
				}
			]
		}
	]);

	const normalizedQuery = $derived(query.trim().toLowerCase());
	const filteredGroups = $derived(
		docGroups
			.map((group) => ({
				category: group.category,
				items: group.items.filter(
					(item) =>
						!normalizedQuery ||
						item.title.toLowerCase().includes(normalizedQuery) ||
						item.desc.toLowerCase().includes(normalizedQuery) ||
						item.path.toLowerCase().includes(normalizedQuery)
				)
			}))
			.filter((group) => group.items.length > 0)
	);
</script>

<svelte:head>
	<title>{pickText(prefs.locale, 'Documentation Hub: Akshar', 'कागजात केन्द्र: अक्षर')}</title>
	<meta
		name="description"
		content={pickText(
			prefs.locale,
			'Search Akshar technical documentation covering architecture, shared Kotlin/JS core, Go /api/v1 backend, corpus governance, and security.',
			'वास्तुकला, साझा Kotlin/JS कोर, Go /api/v1 ब्याकएन्ड, भाषा कोष शासन र सुरक्षासम्बन्धी अक्षर प्राविधिक कागजात खोज्नुहोस्।'
		)}
	/>
</svelte:head>

<section class="page-header">
	<div class="container">
		<h1>{pickText(prefs.locale, 'Documentation Hub', 'कागजात केन्द्र')}</h1>
		<p class="lead">
			{pickText(
				prefs.locale,
				'Architectural decisions, dataset provenance records, threat models, and moderation policies versioned openly in GitHub.',
				'वास्तुकला निर्णय, तथ्याङ्क स्रोत अभिलेख, सुरक्षा मोडेल र मोडरेसन नीतिहरू GitHub मा खुला रूपमा व्यवस्थित छन्।'
			)}
		</p>
		<div class="header-bar page-header-actions">
			<div class="search-wrap">
				<label for="docs-search" class="sr-only">
					{pickText(prefs.locale, 'Filter documentation', 'कागजात खोज्नुहोस्')}
				</label>
				<input
					id="docs-search"
					type="search"
					bind:value={query}
					placeholder={pickText(
						prefs.locale,
						'Filter docs (for example: Bakaman, privacy, /api/v1)...',
						'कागजात खोज्नुहोस् (जस्तै: बकमान, privacy, /api/v1)...'
					)}
				/>
			</div>
			<a href="/developers" class="btn btn-primary">
				{pickText(prefs.locale, 'Developer guide', 'विकासकर्ता निर्देशिका')}
			</a>
		</div>
	</div>
</section>

<div class="container stack-xl page-body">
	{#if filteredGroups.length === 0}
		<div class="surface-note">
			<p class="no-match">
				{pickText(
					prefs.locale,
					`No documents matched "${query}".`,
					`"${query}" सँग मिल्ने कुनै कागजात भेटिएन।`
				)}
			</p>
			<button type="button" class="btn btn-tonal btn-sm" onclick={() => (query = '')}>
				{pickText(prefs.locale, 'Clear filter', 'खोज हटाउनुहोस्')}
			</button>
		</div>
	{:else}
		{#each filteredGroups as group (group.category)}
			<section class="stack-md">
				<h2 class="section-heading">{group.category}</h2>
				<ul class="tonal-list">
					{#each group.items as doc (doc.path)}
						<li class="tonal-link-item">
							<a
								href={githubBlobUrl(data.siteConfig.githubRepoUrl, doc.path)}
								target="_blank"
								rel="noopener noreferrer"
								class="tonal-row-link doc-row"
							>
								<div class="stack-xs doc-main">
									<div class="row-wrap">
										<code class="doc-title">{doc.title}</code>
										<span class="doc-path">{doc.path}</span>
									</div>
									<p class="muted-copy">{doc.desc}</p>
								</div>
								<span class="doc-arrow" aria-hidden="true">↗</span>
							</a>
						</li>
					{/each}
				</ul>
			</section>
		{/each}
	{/if}

	<section class="card stack-md" aria-labelledby="build-heading">
		<h2 id="build-heading" class="section-heading">
			{pickText(prefs.locale, 'Build from source', 'स्रोत कोडबाट बिल्ड गर्नुहोस्')}
		</h2>
		<div class="grid-2">
			<div class="stack-sm">
				<h3 class="section-heading">{pickText(prefs.locale, 'Android and KMP core', 'Android र KMP कोर')}</h3>
				<pre><code>git clone {data.siteConfig.githubRepoUrl}.git
cd akshar
./gradlew :core:nepali-linguistics:jvmTest
./gradlew :app:assembleOfflineDebug
./gradlew :app:assembleFullDebug</code></pre>
			</div>
			<div class="stack-sm">
				<h3 class="section-heading">{pickText(prefs.locale, 'Website and Language Lab', 'वेबसाइट र भाषा ल्याब')}</h3>
				<pre><code>cd website
cp .env.example .env
npm install
npm run check &amp;&amp; npm test
npm run dev</code></pre>
			</div>
		</div>
	</section>
</div>

<style>
	.section-heading {
		margin: 0;
	}

	.header-bar {
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		gap: 0.75rem;
	}

	.search-wrap {
		flex: 1 1 18rem;
		max-width: 30rem;
	}

	.no-match {
		margin: 0;
		color: var(--ink-primary);
		font-weight: 600;
	}

	.doc-row {
		align-items: flex-start;
	}

	.doc-main {
		min-width: 0;
	}

	.doc-title {
		font-weight: 700;
	}

	.doc-path {
		font-family: var(--font-mono);
		font-size: 0.78rem;
		color: var(--ink-muted);
		word-break: break-all;
	}

	.doc-arrow {
		color: var(--ink-muted);
		font-size: 1.05rem;
		line-height: 1.4;
		flex-shrink: 0;
	}
</style>
