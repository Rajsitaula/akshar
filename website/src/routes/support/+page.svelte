<script lang="ts">
	import type { PageData } from './$types';
	import { pickText } from '$lib/i18n';
	import { DONATE_URL } from '$lib/donate';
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
			'Support Project Akshar with a donation, open-source contributions or testing.',
			'आर्थिक सहयोग, खुला स्रोत योगदान वा परीक्षणमार्फत प्रोजेक्ट अक्षरलाई साथ दिनुहोस्।'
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

<div class="container stack-xl page-body">
	<section class="card donate-panel stack-sm" aria-labelledby="donate-heading">
		<h2 id="donate-heading" class="section-heading">
			{pickText(prefs.locale, 'Buy Akshar a momo', 'अक्षरलाई एक प्लेट मम')}
		</h2>
		<p class="donate-copy">
			{pickText(
				prefs.locale,
				'Give any amount to the maintainer of Akshar on BuyMeMomo. You pay on the BuyMeMomo website. Akshar never sees your payment details.',
				'अक्षरको हेरचाह गर्ने व्यक्तिलाई BuyMeMomo मा आफूले चाहेको रकम दिन सकिन्छ। भुक्तानी BuyMeMomo को वेबसाइटमा हुन्छ। अक्षरले तपाईंको भुक्तानी विवरण कहिल्यै देख्दैन।'
			)}
		</p>
		<div class="row-wrap donate-actions">
			<a href={DONATE_URL} target="_blank" rel="noopener noreferrer" class="btn btn-primary">
				{pickText(prefs.locale, 'Donate on BuyMeMomo', 'BuyMeMomo मा सहयोग गर्नुहोस्')}
			</a>
			<a href={data.siteConfig.githubRepoUrl} target="_blank" rel="noopener noreferrer" class="btn btn-tonal">
				{pickText(prefs.locale, 'Star and follow on GitHub', 'GitHub मा पछ्याउनुहोस्')}
			</a>
			<a href="/community" class="btn btn-ghost">
				{pickText(prefs.locale, 'Visit Community Hub', 'समुदाय केन्द्र जानुहोस्')}
			</a>
		</div>
	</section>

	<section class="stack-md" aria-labelledby="helps-heading">
		<h2 id="helps-heading" class="section-heading">
			{pickText(prefs.locale, 'What support helps maintain', 'सहयोगले के-के धान्न मद्दत गर्छ')}
		</h2>
		<div class="stat-strip">
			{#each fundingAreas as area (area.title)}
				<article class="stat-cell area-cell">
					<h3 class="section-heading">{area.title}</h3>
					<p class="muted-copy">{area.body}</p>
				</article>
			{/each}
		</div>
	</section>

	<section class="stack-sm prose-col" aria-labelledby="independence-heading">
		<h2 id="independence-heading" class="section-heading">
			{pickText(prefs.locale, 'Independence and neutrality pledge', 'स्वतन्त्रता र निष्पक्षता प्रतिबद्धता')}
		</h2>
		<p class="pledge-copy">
			{pickText(
				prefs.locale,
				'Donations never influence moderation decisions, linguistic accuracy reviews, dataset inclusion, or earned community points and badges. Akshar will remain open-source and free of paywalls, ads, and tracking regardless of funding.',
				'आर्थिक सहयोगले कहिल्यै पनि मोडरेसन निर्णय, भाषिक शुद्धता समीक्षा, भाषा कोष छनोट वा अर्जित सामुदायिक अङ्क र ब्याजलाई प्रभावित गर्दैन। सहयोग जति भए पनि अक्षर सधैं खुला स्रोत, विज्ञापनरहित र ट्र्याकिङरहित रहनेछ।'
			)}
		</p>
	</section>

	<section class="stack-md" aria-labelledby="help-now-heading">
		<h2 id="help-now-heading" class="section-heading">
			{pickText(prefs.locale, 'Ways to help right now', 'अहिले नै सहयोग गर्ने तरिकाहरू')}
		</h2>
		<div class="grid-3">
			{#each nonFinancialWays as way (way.href)}
				<a href={way.href} class="tile-link">
					<div class="stack-sm">
						<h3 class="section-heading">{way.title}</h3>
						<p class="muted-copy">{way.desc}</p>
					</div>
					<span class="tile-cta">{way.action}</span>
				</a>
			{/each}
		</div>
	</section>
</div>

<style>
	.section-heading {
		margin: 0;
	}

	.donate-panel {
		background: var(--primary-container);
		color: var(--on-primary-container);
		padding: clamp(1.4rem, 3vw, 2rem);
		align-items: flex-start;
	}

	.donate-panel h2 {
		color: var(--on-primary-container);
	}

	.donate-copy {
		margin: 0;
		max-width: var(--prose-max);
		color: var(--on-primary-container);
	}

	.donate-actions {
		padding-top: 0.35rem;
	}

	.area-cell {
		gap: 0.45rem;
	}

	.pledge-copy {
		margin: 0;
		font-size: 1.04rem;
		line-height: 1.72;
		color: var(--ink-primary);
	}

	.tile-cta {
		font-weight: 600;
		font-size: 0.94rem;
		color: var(--accent-primary-text);
		text-decoration: underline;
		text-underline-offset: 0.2em;
	}
</style>
