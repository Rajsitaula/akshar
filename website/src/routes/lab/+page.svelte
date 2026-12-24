<!--
  Copyright (C) 2026 The Akshar Contributors
  Licensed under the Apache License, Version 2.0
-->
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

	const stages = $derived([
		{
			step: '1',
			name: pickText(prefs.locale, 'Share in 20 Seconds', '२० सेकेन्डमै पठाउनुहोस्'),
			desc: pickText(
				prefs.locale,
				'No account or GitHub needed. Use the built-in Nepali key strip if you do not have a Nepali keyboard.',
				'कुनै खाता वा GitHub चाहिँदैन। नेपाली किबोर्ड नभए पनि फारमभित्रै देवनागरी कुञ्जी उपलब्ध छ।'
			)
		},
		{
			step: '2',
			name: pickText(prefs.locale, 'Automatic Privacy Check', 'स्वचालित गोपनीयता जाँच'),
			desc: pickText(
				prefs.locale,
				'Formats standard Unicode Nepali and blocks phone numbers, emails, or personal info automatically.',
				'मानक युनिकोड नेपाली बनाउँछ र फोन नम्बर, इमेल वा व्यक्तिगत विवरण स्वतः रोक्छ।'
			)
		},
		{
			step: '3',
			name: pickText(prefs.locale, 'Nepali Speaker Review', 'नेपाली भाषीद्वारा समीक्षा'),
			desc: pickText(
				prefs.locale,
				'3 independent community confirmations (or maintainer check) verify accurate Nepali spelling.',
				'३ स्वतन्त्र सामुदायिक सहमति (वा सम्पादक जाँच) पछि शुद्ध नेपाली हिज्जे प्रमाणित हुन्छ।'
			)
		},
		{
			step: '4',
			name: pickText(prefs.locale, 'Offline Keyboard Updates', 'अफलाइन किबोर्डमा समावेश'),
			desc: pickText(
				prefs.locale,
				'Verified CC0-1.0 entries improve Akshar offline Romanized typing and suggestions for everyone.',
				'प्रमाणित CC0-1.0 डेटा सबैको अफलाइन अक्षर किबोर्ड र सुझाव सुधार्न प्रयोग हुन्छ।'
			)
		}
	]);
</script>

<svelte:head>
	<title>Akshar Language Lab · Akshar (अक्षर)</title>
</svelte:head>

<section class="page-header">
	<div class="container">
		<span class="eyebrow">
			{pickText(
				prefs.locale,
				'Community Language Lab · No Account Required · CC0-1.0',
				'सामुदायिक भाषा ल्याब · खाता आवश्यक छैन · CC0-1.0'
			)}
		</span>
		<h1>{pickText(prefs.locale, 'Help Improve Nepali Typing', 'नेपाली टाइपिङ सुधार्न सघाउनुहोस्')}</h1>
		<p class="lead">
			{pickText(
				prefs.locale,
				'Akshar never tracks what you type on your phone. Instead, any Nepali speaker can help improve offline suggestions and Romanized spelling in 1 click - no GitHub account, no login, and no technical setup needed.',
				'अक्षरले तपाईंको फोनमा टाइप गरिएको कुरा कहिल्यै ट्र्याक गर्दैन। बरु हरेक नेपाली भाषीले १ क्लिकमै रोमनाइज्ड हिज्जे, शब्द वा वाक्य साझा गरेर अफलाइन नेपाली किबोर्ड सुधार्न सक्नुहुन्छ - कुनै GitHub खाता वा लगइन चाहिँदैन।'
			)}
		</p>
		<div class="row-wrap" style="margin-top: 1rem;">
			<span class="badge badge-forest">
				{pickText(prefs.locale, 'No GitHub or login required', 'GitHub वा लगइन चाहिँदैन')}
			</span>
			<span class="badge">
				{pickText(prefs.locale, 'Built-in Devanagari tap helper', 'फारमभित्रै देवनागरी कुञ्जी सहयोगी')}
			</span>
			<span class="badge badge-amber">
				{pickText(prefs.locale, 'Voluntary CC0-1.0 open Nepali data', 'स्वेच्छिक CC0-1.0 खुला नेपाली डेटा')}
			</span>
		</div>
	</div>
</section>

<section class="container stack-lg">
	<!-- 1-Click Core Contributor Actions -->
	<div class="stack-md">
		<div>
			<h2 style="margin-bottom: 0.25rem;">
				{pickText(prefs.locale, 'Start Contributing in 1 Click', 'एक क्लिकमै योगदान सुरु गर्नुहोस्')}
			</h2>
			<p style="margin: 0;">
				{pickText(
					prefs.locale,
					'Pick any task below - every single word, variant, or correction makes offline Nepali typing better.',
					'तलको कुनै पनि कार्य छान्नुहोस् - तपाईंको एउटा शब्द वा सुधारले पनि अफलाइन नेपाली टाइपिङ अझ सटीक बनाउँछ।'
				)}
			</p>
		</div>

		<div class="grid-2">
			<article class="card action-card stack-sm">
				<div class="row-wrap">
					<span class="badge badge-forest">
						{pickText(prefs.locale, 'Check Words', 'शब्द जाँच')}
					</span>
				</div>
				<h3>
					{pickText(prefs.locale, 'Is This a Real Nepali Word?', 'के यो साँच्चै नेपाली शब्द हो?')}
				</h3>
				<p style="margin: 0;">
					{pickText(
						prefs.locale,
						'Judge spellings, regional words, sentences and word forms one tap at a time. "I do not know" is always an answer.',
						'हिज्जे, क्षेत्रीय शब्द, वाक्य र शब्द रूप एक-एक गरी जाँच्नुहोस्। "थाहा छैन" पनि सधैँ एउटा उत्तर हो।'
					)}
				</p>
				<div class="row-wrap" style="margin-top: auto; padding-top: 0.4rem;">
					<a href="/lab/words" class="btn btn-primary">
						{pickText(prefs.locale, 'Check Words ->', 'शब्द जाँच्नुहोस् ->')}
					</a>
					<a href="/lab/words/suggest" class="btn btn-secondary">
						{pickText(prefs.locale, 'Report a spelling', 'हिज्जे रिपोर्ट')}
					</a>
				</div>
			</article>
			<article class="card action-card stack-sm">
				<div class="row-wrap" style="justify-content: space-between;">
					<span class="badge badge-crimson">
						{pickText(prefs.locale, 'Romanized Spelling', 'रोमनाइज्ड हिज्जे')}
					</span>
					<span class="badge">{data.stats.byKind.transliteration} {pickText(prefs.locale, 'entries', 'प्रविष्टि')}</span>
				</div>
				<h3>
					{pickText(
						prefs.locale,
						'Submit a Romanized Word or Variant',
						'रोमनाइज्ड शब्द वा च्याट रूप थप्नुहोस्'
					)}
				</h3>
				<p style="margin: 0;">
					{pickText(
						prefs.locale,
						'Share how you actually type Nepali in English letters (for example: chha, cha, xa -> छ or hunchha, hunxa -> हुन्छ).',
						'दैनिक च्याटमा अङ्ग्रेजी अक्षरबाट नेपाली कसरी टाइप गर्नुहुन्छ साझा गर्नुहोस् (जस्तै: chha, cha, xa -> छ वा hunchha, hunxa -> हुन्छ)।'
					)}
				</p>
				<div class="row-wrap" style="margin-top: auto; padding-top: 0.4rem;">
					<a href="/lab/transliteration" class="btn btn-primary">
						{pickText(prefs.locale, 'Submit Romanized Word ->', 'रोमनाइज्ड शब्द पठाउनुहोस् ->')}
					</a>
				</div>
			</article>

			<article class="card action-card stack-sm">
				<div class="row-wrap" style="justify-content: space-between;">
					<span class="badge badge-amber">
						{pickText(prefs.locale, 'Fix a Mistake', 'त्रुटि सुधार')}
					</span>
					<span class="badge">
						{pickText(prefs.locale, 'Direct Correction', 'प्रत्यक्ष सुधार')}
					</span>
				</div>
				<h3>
					{pickText(
						prefs.locale,
						'Report a Wrong Transliteration',
						'गलत रोमनाइज्ड नतिजा रिपोर्ट गर्नुहोस्'
					)}
				</h3>
				<p style="margin: 0;">
					{pickText(
						prefs.locale,
						'Did Akshar convert a Romanized word into the wrong Nepali word? Tell us what you typed and what it should be in 1 click.',
						'अक्षरले कुनै रोमनाइज्ड शब्दलाई गलत नेपाली शब्दमा बदल्यो? तपाईंले के टाइप गर्नुभयो र सही शब्द के हुनुपर्छ १ क्लिकमै पठाउनुहोस्।'
					)}
				</p>
				<div class="row-wrap" style="margin-top: auto; padding-top: 0.4rem;">
					<a href="/lab/transliteration?mode=report" class="btn btn-primary">
						{pickText(prefs.locale, 'Report Wrong Word ->', 'गलत शब्द रिपोर्ट गर्नुहोस् ->')}
					</a>
					<a href="/playground" class="btn btn-secondary">
						{pickText(prefs.locale, 'Test in Playground', 'प्रयोगशालामा जाँच्नुहोस्')}
					</a>
				</div>
			</article>

			<article class="card action-card stack-sm">
				<div class="row-wrap" style="justify-content: space-between;">
					<span class="badge badge-crimson">
						{pickText(prefs.locale, 'Nepali Vocabulary', 'नेपाली शब्दकोष')}
					</span>
					<span class="badge">{data.stats.byKind.dictionary} {pickText(prefs.locale, 'entries', 'प्रविष्टि')}</span>
				</div>
				<h3>
					{pickText(prefs.locale, 'Add a Nepali Word', 'नयाँ नेपाली शब्द थप्नुहोस्')}
				</h3>
				<p style="margin: 0;">
					{pickText(
						prefs.locale,
						'Add everyday, local, cultural, place-name, or formal Nepali words (plus optional spelling variants and short meaning).',
						'दैनिक, स्थानीय, सांस्कृतिक, स्थाननाम वा औपचारिक नेपाली शब्द (र चाहेमा वैकल्पिक हिज्जे तथा छोटो अर्थ) थप्नुहोस्।'
					)}
				</p>
				<div class="row-wrap" style="margin-top: auto; padding-top: 0.4rem;">
					<a href="/lab/dictionary" class="btn btn-primary">
						{pickText(prefs.locale, 'Submit Nepali Word ->', 'नेपाली शब्द पठाउनुहोस् ->')}
					</a>
				</div>
			</article>

			<article class="card action-card stack-sm">
				<div class="row-wrap" style="justify-content: space-between;">
					<span class="badge badge-crimson">
						{pickText(prefs.locale, 'Natural Sentences', 'प्राकृतिक वाक्य')}
					</span>
					<span class="badge">{data.stats.byKind.sentence} {pickText(prefs.locale, 'entries', 'प्रविष्टि')}</span>
				</div>
				<h3>
					{pickText(prefs.locale, 'Submit a Sentence Pair', 'रोमनाइज्ड + नेपाली वाक्य पठाउनुहोस्')}
				</h3>
				<p style="margin: 0;">
					{pickText(
						prefs.locale,
						'Share an everyday Nepali or mixed Nepali-English sentence pair to teach Akshar word context (generic examples only, never private chats).',
						'शब्द सन्दर्भ सिकाउन सामान्य नेपाली वा मिश्रित नेपाली-अङ्ग्रेजी वाक्य जोडी पठाउनुहोस् (सामान्य उदाहरण मात्र, निजी च्याट होइन)।'
					)}
				</p>
				<div class="row-wrap" style="margin-top: auto; padding-top: 0.4rem;">
					<a href="/lab/sentences" class="btn btn-primary">
						{pickText(prefs.locale, 'Submit Sentence Pair ->', 'वाक्य जोडी पठाउनुहोस् ->')}
					</a>
				</div>
			</article>
		</div>

		<!-- Community Verification Strip -->
		<article class="card verify-strip row-wrap" style="justify-content: space-between;">
			<div class="stack-xs" style="max-width: 68ch;">
				<div class="row-wrap">
					<span class="badge badge-forest">
						{data.stats.pending} {pickText(prefs.locale, 'waiting for review', 'समीक्षाको प्रतीक्षामा')}
					</span>
					<span class="badge">
						{pickText(prefs.locale, 'Peer Check', 'सामुदायिक जाँच')}
					</span>
				</div>
				<h3 style="margin: 0;">
					{pickText(
						prefs.locale,
						'Review & Verify Community Entries',
						'सामुदायिक योगदान जाँच र प्रमाणित गर्नुहोस्'
					)}
				</h3>
				<p style="margin: 0; font-size: 0.93rem;">
					{pickText(
						prefs.locale,
						'Only have a minute? Compare submitted Romanized and Nepali words side-by-side and tap Verify (सही), Suggest Correction (सुधार), or Flag (रिपोर्ट).',
						'एक मिनेट मात्र समय छ? पठाइएका रोमनाइज्ड र नेपाली शब्द दाँजेर सही, सुधार वा रिपोर्ट थिच्नुहोस्।'
					)}
				</p>
			</div>
			<a href="/lab/verify" class="btn btn-forest">
				{pickText(prefs.locale, 'Open Verification Queue ->', 'प्रमाणीकरण लाम खोल्नुहोस् ->')}
			</a>
		</article>
	</div>

	<!-- Consent & Licensing Clarity -->
	<div class="callout callout-forest stack-sm">
		<h2 style="font-size: 1.15rem; margin: 0;">
			{pickText(
				prefs.locale,
				'Clear Consent & Open Licensing (CC0-1.0 Public Domain)',
				'स्पष्ट सहमति र खुला लाइसेन्स (CC0-1.0 सार्वजनिक डोमेन)'
			)}
		</h2>
		<p style="margin: 0;">
			{pickText(
				prefs.locale,
				'Submitting is 100% voluntary and asks for your explicit CC0-1.0 consent checkbox so verified Nepali language entries can be shared freely inside Akshar offline dictionaries and open Nepali tools forever. Never submit copyrighted books/articles, personal names, phone numbers, emails, or private messages.',
				'यहाँ योगदान गर्नु १००% स्वेच्छिक हो। प्रत्येक फारममा स्पष्ट CC0-1.0 सहमति चिह्न राखेपछि मात्र प्रमाणित नेपाली भाषिक डेटा अक्षरको अफलाइन शब्दकोश र खुला नेपाली उपकरणमा निःशुल्क प्रयोग गरिन्छ। कृपया प्रतिलिपि अधिकारयुक्त सामग्री, व्यक्तिगत नाम, फोन नम्बर, इमेल वा निजी सन्देश कहिल्यै नपठाउनुहोस्।'
			)}
			<a
				href={githubBlobUrl(data.siteConfig.githubRepoUrl, 'docs/LAB_MODERATION.md')}
				target="_blank"
				rel="noopener noreferrer"
			>
				{pickText(prefs.locale, 'Read Moderation & Privacy Policy ↗', 'मोडरेसन र गोपनीयता नीति पढ्नुहोस् ↗')}
			</a>
		</p>
	</div>

	<!-- Plain-language workflow + live counts -->
	<div class="card stack-md">
		<div class="row-wrap" style="justify-content: space-between;">
			<h2 style="margin: 0;">
				{pickText(prefs.locale, 'How Your Contribution Helps', 'तपाईंको योगदान कसरी प्रयोग हुन्छ')}
			</h2>
			<div class="row-wrap">
				<span class="badge badge-forest">{data.stats.verified} {pickText(prefs.locale, 'verified', 'प्रमाणित')}</span>
				<span class="badge">{data.stats.pending} {pickText(prefs.locale, 'pending', 'बाँकी')}</span>
				<span class="badge">{data.stats.total} {pickText(prefs.locale, 'total', 'जम्मा')}</span>
			</div>
		</div>
		<div class="pipeline-grid">
			{#each stages as s (s.step)}
				<div class="card-subtle stack-sm">
					<span class="badge badge-crimson" style="align-self: flex-start;">
						{pickText(prefs.locale, `Step ${s.step}`, `चरण ${s.step}`)}
					</span>
					<strong>{s.name}</strong>
					<p style="margin: 0; font-size: 0.87rem;">{s.desc}</p>
				</div>
			{/each}
		</div>
	</div>

	{#if data.recentVerified.length > 0}
		<div class="stack-md">
			<div class="row-wrap" style="justify-content: space-between;">
				<h2 style="margin: 0;">
					{pickText(prefs.locale, 'Recently Verified Entries', 'हालै प्रमाणित प्रविष्टिहरू')}
				</h2>
				<a href="/lab/verify?status=verified" class="btn btn-sm btn-ghost">
					{pickText(prefs.locale, 'View all verified ->', 'सबै प्रमाणित हेर्नुहोस् ->')}
				</a>
			</div>
			<div class="grid-3">
				{#each data.recentVerified as item (item.id)}
					<div class="card stack-sm">
						<div class="row-wrap" style="justify-content: space-between;">
							<span class="badge">{item.kind}</span>
							<span class="badge badge-forest">
								{pickText(prefs.locale, `verified (${item.confirmCount})`, `प्रमाणित (${item.confirmCount})`)}
							</span>
						</div>
						<div class="deva" style="font-size: 1.25rem; font-weight: 700;">
							{item.devanagariText}
						</div>
						{#if item.romanizedInput}
							<div><code>{item.romanizedInput}</code></div>
						{/if}
						{#if item.alternativeSpellings.length > 0}
							<div class="form-hint">
								{pickText(prefs.locale, 'Variants:', 'वैकल्पिक:')} {item.alternativeSpellings.join(', ')}
							</div>
						{/if}
					</div>
				{/each}
			</div>
		</div>
	{/if}
</section>

<style>
	.stack-xs {
		display: flex;
		flex-direction: column;
		gap: 0.35rem;
	}

	.action-card {
		height: 100%;
	}

	.verify-strip {
		border-color: var(--forest);
		background: linear-gradient(90deg, var(--forest-soft), var(--bg-elevated) 55%);
	}

	.pipeline-grid {
		display: grid;
		grid-template-columns: repeat(auto-fit, minmax(210px, 1fr));
		gap: 0.85rem;
	}
</style>
