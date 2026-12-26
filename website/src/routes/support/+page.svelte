<script lang="ts">
	import type { PageData } from './$types';
	import { pickText } from '$lib/i18n';
	import { usePreferences } from '$lib/preferences.svelte';

	interface Props {
		data: PageData;
	}

	let { data }: Props = $props();
	const prefs = usePreferences();

	const fundingAreas = $derived([
		{
			title: pickText(prefs.locale, 'Hosting and infrastructure', 'होस्टिङ र पूर्वाधार'),
			body: pickText(
				prefs.locale,
				'Servers, PostgreSQL backups, TLS edge routing, and automated release builds that keep projectakshar.org and the Language Lab reliable.',
				'projectakshar.org र भाषा ल्याब भरपर्दो राख्न सर्भर, PostgreSQL ब्याकअप, सुरक्षित जडान र स्वचालित रिलिज बिल्डको खर्च।'
			)
		},
		{
			title: pickText(prefs.locale, 'Open Nepali language tools', 'खुला नेपाली भाषा उपकरण'),
			body: pickText(
				prefs.locale,
				'Offline lexicon builds, evaluation datasets, Devanagari font bundling, and testing across everyday Android devices.',
				'अफलाइन शब्दकोश निर्माण, मूल्याङ्कन तथ्याङ्क, देवनागरी फन्ट र साधारण एन्ड्रोइड उपकरणहरूमा परीक्षण।'
			)
		},
		{
			title: pickText(prefs.locale, 'Long-term open-source maintenance', 'दीर्घकालीन खुला स्रोत मर्मत'),
			body: pickText(
				prefs.locale,
				'Security updates, accessibility reviews, documentation in both English and Nepali, and sustainable maintainer stewardship.',
				'सुरक्षा अद्यावधिक, पहुँचयोग्यता समीक्षा, अङ्ग्रेजी र नेपाली दुवै भाषामा कागजात र दिगो परियोजना सञ्चालन।'
			)
		}
	]);

	const nonFinancialWays = $derived([
		{
			href: '/playground',
			title: pickText(prefs.locale, 'Test typing in the Playground', 'प्रयोगशालामा टाइपिङ परीक्षण गर्नुहोस्'),
			desc: pickText(
				prefs.locale,
				'Type real Nepali sentences across all layouts and flag spellings that feel unnatural.',
				'सबै लेआउटमा वास्तविक नेपाली वाक्य टाइप गरेर हेर्नुहोस् र नमिलेका हिज्जे औँल्याउनुहोस्।'
			),
			action: pickText(prefs.locale, 'Open Playground', 'प्रयोगशाला खोल्नुहोस्')
		},
		{
			href: '/lab/words',
			title: pickText(prefs.locale, 'Verify Nepali vocabulary', 'नेपाली शब्दहरू प्रमाणित गर्नुहोस्'),
			desc: pickText(
				prefs.locale,
				'Spend five minutes confirming everyday spellings and regional variants in the Word Review queue.',
				'शब्द समीक्षा लाममा पाँच मिनेट दिएर दैनिक हिज्जे र क्षेत्रीय रूप प्रमाणित गर्नुहोस्।'
			),
			action: pickText(prefs.locale, 'Review words', 'शब्द समीक्षा')
		},
		{
			href: '/developers',
			title: pickText(prefs.locale, 'Contribute code or docs', 'कोड वा कागजातमा योगदान गर्नुहोस्'),
			desc: pickText(
				prefs.locale,
				'Help improve the Kotlin Multiplatform core, Android keyboard UI, or bilingual documentation.',
				'Kotlin Multiplatform कोर, एन्ड्रोइड किबोर्ड UI वा द्विभाषी कागजात सुधार गर्न सघाउनुहोस्।'
			),
			action: pickText(prefs.locale, 'Developer guide', 'विकासकर्ता निर्देशिका')
		}
	]);
</script>

<svelte:head>
	<title>{pickText(prefs.locale, 'Support Akshar: Akshar', 'अक्षरलाई सहयोग: अक्षर')}</title>
	<meta
		name="description"
		content={pickText(
			prefs.locale,
			'Transparent information about supporting Project Akshar through open-source contributions, testing, and future community funding channels.',
			'खुला स्रोत योगदान, परीक्षण र आगामी सामुदायिक सहयोग माध्यममार्फत प्रोजेक्ट अक्षरलाई कसरी साथ दिन सकिन्छ भन्ने पारदर्शी जानकारी।'
		)}
	/>
</svelte:head>

<section class="page-header">
	<div class="container">
		<h1>{pickText(prefs.locale, 'Support Akshar', 'अक्षरलाई सहयोग गर्नुहोस्')}</h1>
		<p class="lead">
			{pickText(
				prefs.locale,
				'Akshar is free to use, free of ads, and built in the open. Financial contributions are optional and help sustain infrastructure and Nepali language engineering over the long term.',
				'अक्षर निःशुल्क, विज्ञापनरहित र खुला स्रोतमा निर्मित छ। आर्थिक सहयोग पूर्णतः ऐच्छिक हो र यसले पूर्वाधार तथा नेपाली भाषा प्रविधिको दीर्घकालीन विकासमा मद्दत गर्छ।'
			)}
		</p>
	</div>
</section>

<div class="container stack-xl support-body">
	<section class="notice-panel" aria-labelledby="channel-status-heading">
		<h2 id="channel-status-heading">
			{pickText(
				prefs.locale,
				'Payment channels are being configured',
				'भुक्तानी माध्यमहरू हाल व्यवस्थित हुँदैछन्'
			)}
		</h2>
		<p>
			{pickText(
				prefs.locale,
				'Direct Nepal-friendly and international support channels are not active yet. We do not list unverified handles, personal bank accounts, or placeholder donation links. Verified options will be published right here once configured transparently.',
				'नेपालमै सहज र अन्तर्राष्ट्रिय प्रत्यक्ष सहयोग माध्यमहरू अझै सक्रिय भइसकेका छैनन्। हामी अप्रमाणित खाता, व्यक्तिगत बैंक विवरण वा नक्कली दान लिङ्क राख्दैनौं। पारदर्शी रूपमा तयार भएपछि प्रमाणित माध्यमहरू यहीँ प्रकाशित गरिनेछन्।'
			)}
		</p>
		<div class="row-wrap">
			<a href={data.siteConfig.githubRepoUrl} target="_blank" rel="noopener noreferrer" class="btn btn-primary">
				{pickText(prefs.locale, 'Star and follow on GitHub', 'GitHub मा पछ्याउनुहोस्')}
			</a>
			<a href="/community" class="btn btn-outline">
				{pickText(prefs.locale, 'Visit Community Hub', 'समुदाय केन्द्र जानुहोस्')}
			</a>
		</div>
	</section>

	<section class="stack-md" aria-labelledby="helps-heading">
		<h2 id="helps-heading">
			{pickText(prefs.locale, 'What support helps maintain', 'सहयोगले के-के धान्न मद्दत गर्छ')}
		</h2>
		<div class="grid-3">
			{#each fundingAreas as area (area.title)}
				<article class="card stack-sm">
					<h3>{area.title}</h3>
					<p class="card-copy">{area.body}</p>
				</article>
			{/each}
		</div>
	</section>

	<section class="stack-md" aria-labelledby="independence-heading">
		<h2 id="independence-heading">
			{pickText(prefs.locale, 'Independence and neutrality pledge', 'स्वतन्त्रता र निष्पक्षता प्रतिबद्धता')}
		</h2>
		<div class="pledge-block">
			<p>
				{pickText(
					prefs.locale,
					'Donations never influence moderation decisions, linguistic accuracy reviews, dataset inclusion, or earned community points and badges. Akshar will remain open-source and free of paywalls, ads, and tracking regardless of funding.',
					'आर्थिक सहयोगले कहिल्यै पनि मोडरेसन निर्णय, भाषिक शुद्धता समीक्षा, भाषा कोष छनोट वा अर्जित सामुदायिक अङ्क र ब्याजलाई प्रभावित गर्दैन। सहयोग जति भए पनि अक्षर सधैं खुला स्रोत, विज्ञापनरहित र ट्र्याकिङरहित रहनेछ।'
				)}
			</p>
		</div>
	</section>

	<section class="stack-md" aria-labelledby="help-now-heading">
		<h2 id="help-now-heading">
			{pickText(prefs.locale, 'Ways to help right now', 'अहिले नै सहयोग गर्ने तरिकाहरू')}
		</h2>
		<div class="grid-3">
			{#each nonFinancialWays as way (way.href)}
				<article class="card help-card">
					<div class="stack-sm">
						<h3>{way.title}</h3>
						<p class="card-copy">{way.desc}</p>
					</div>
					<a href={way.href} class="text-action">{way.action}</a>
				</article>
			{/each}
		</div>
	</section>
</div>

<style>
	.support-body {
		padding-bottom: 4rem;
	}

	.stack-xl {
		display: flex;
		flex-direction: column;
		gap: 3rem;
	}

	.notice-panel {
		background: var(--surface-subtle);
		border-left: 4px solid var(--accent-primary);
		border-radius: var(--radius-lg);
		padding: 1.75rem;
		display: flex;
		flex-direction: column;
		gap: 0.9rem;
		align-items: flex-start;
	}

	.notice-panel h2 {
		margin: 0;
	}

	.notice-panel p {
		margin: 0;
		max-width: var(--prose-max);
		color: var(--ink-secondary);
	}

	.card-copy {
		margin: 0;
		font-size: 0.95rem;
		color: var(--ink-secondary);
	}

	.pledge-block {
		border-top: 1px solid var(--border-subtle);
		border-bottom: 1px solid var(--border-subtle);
		padding: 1.35rem 0;
	}

	.pledge-block p {
		margin: 0;
		max-width: var(--prose-max);
		font-size: 1.05rem;
		color: var(--ink-primary);
	}

	.help-card {
		display: flex;
		flex-direction: column;
		justify-content: space-between;
		gap: 1.25rem;
	}

	.help-card h3 {
		margin: 0;
	}

	.text-action {
		font-weight: 600;
		font-size: 0.93rem;
		align-self: flex-start;
		text-decoration: underline;
		text-underline-offset: 0.2em;
	}
</style>
