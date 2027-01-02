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
</script>

<svelte:head>
	<title>{pickText(prefs.locale, 'Terms of Use: Akshar', 'प्रयोगका सर्तहरू: अक्षर')}</title>
	<meta
		name="description"
		content={pickText(
			prefs.locale,
			'Plain-language Terms of Use for Akshar software, Apache-2.0 code, CC0-1.0 text contributions, separate Voice Lab consent, and moderation appeals.',
			'अक्षर सफ्टवेयर, Apache-2.0 कोड, CC0-1.0 पाठ योगदान, अलग स्वर प्रयोगशाला सहमति र मोडरेसन पुनरावेदनका सरल प्रयोग सर्तहरू।'
		)}
	/>
</svelte:head>

<section class="page-header">
	<div class="container">
		<h1>{pickText(prefs.locale, 'Terms of Use', 'प्रयोगका सर्तहरू')}</h1>
		<p class="lead">
			{pickText(
				prefs.locale,
				'Plain-language terms covering the open-source Akshar keyboard, this website, Language Lab text contributions, and the optional Voice Lab.',
				'खुला स्रोत अक्षर किबोर्ड, यो वेबसाइट, भाषा ल्याबका पाठ योगदान र ऐच्छिक स्वर प्रयोगशालाका लागि सरल प्रयोग सर्तहरू।'
			)}
		</p>
		<div class="row-wrap page-header-actions">
			<a href="/privacy" class="btn btn-primary">
				{pickText(prefs.locale, 'Privacy Policy', 'गोपनीयता नीति')}
			</a>
			<a href="/licenses" class="btn btn-tonal">
				{pickText(prefs.locale, 'Licenses and Notices', 'इजाजतपत्र र सूचना')}
			</a>
			<a
				href={githubBlobUrl(data.siteConfig.githubRepoUrl, 'LICENSE')}
				target="_blank"
				rel="noopener noreferrer"
				class="btn btn-ghost"
			>
				Apache-2.0 LICENSE
			</a>
		</div>
	</div>
</section>

<div class="container page-body">
	<div class="prose-col prose-sections">
		<section class="term-section">
			<h2>{pickText(prefs.locale, '1. Open-source software license', '१. खुला स्रोत सफ्टवेयर इजाजतपत्र')}</h2>
			<p>
				{pickText(
					prefs.locale,
					'Akshar Keyboard, the shared Kotlin Multiplatform linguistic core, and this website source code are licensed under the Apache License, Version 2.0. You may use, study, modify, and redistribute the software under Apache-2.0 while preserving copyright and NOTICE files. Individual third-party dictionaries, fonts, and datasets keep their own licenses listed on the Licenses page.',
					'अक्षर किबोर्ड, साझा Kotlin Multiplatform भाषा कोर र यस वेबसाइटको स्रोत कोड Apache License 2.0 अन्तर्गत उपलब्ध छन्। प्रतिलिपि अधिकार र NOTICE सुरक्षित राखी तपाईं यसलाई प्रयोग, अध्ययन, परिमार्जन र वितरण गर्न सक्नुहुन्छ। शब्दकोश, फन्ट र तेस्रो पक्षीय तथ्याङ्कले इजाजतपत्र पृष्ठमा उल्लेख गरिएअनुसार आफ्नै सर्त कायम राख्छन्।'
				)}
			</p>
			<p>
				{pickText(
					prefs.locale,
					'Alpha pre-release builds are provided as is, without warranty of any kind, to the extent permitted by law.',
					'अल्फा पूर्व-रिलिज संस्करणहरू कानुनले अनुमति दिएसम्म कुनै पनि प्रकारको वारेन्टी बिना जस्ताको तस्तै उपलब्ध गराइन्छन्।'
				)}
			</p>
		</section>

		<section class="term-section">
			<h2>{pickText(prefs.locale, '2. CC0-1.0 text contributions', '२. CC0-1.0 पाठ योगदान')}</h2>
			<p>
				{pickText(
					prefs.locale,
					'When you explicitly tick the consent box and submit a transliteration pair, dictionary word, correction, or sentence in the Language Lab, you dedicate that text contribution to the public domain under CC0-1.0. Please submit only text you have the right to share, and never submit passwords, phone numbers, email addresses, payment details, or private messages.',
					'जब तपाईं स्पष्ट सहमति बाकस चिन्ह लगाएर भाषा ल्याबमा रूपान्तरण जोडी, शब्दकोश शब्द, सुधार वा वाक्य पठाउनुहुन्छ, तब तपाईं त्यो पाठ योगदानलाई CC0-1.0 अन्तर्गत सार्वजनिक स्वामित्वमा समर्पित गर्नुहुन्छ। साझा गर्ने अधिकार भएको पाठ मात्र पठाउनुहोस् र पासवर्ड, फोन नम्बर, इमेल, भुक्तानी विवरण वा निजी सन्देश कहिल्यै नपठाउनुहोस्।'
				)}
			</p>
		</section>

		<section class="term-section">
			<h2>{pickText(prefs.locale, '3. Voice Lab consent and adult-only policy', '३. स्वर प्रयोगशाला सहमति र वयस्क मात्र नीति')}</h2>
			<p>
				{pickText(
					prefs.locale,
					'Voice Lab participation is strictly optional and restricted to adults aged 18 or older. Speech recordings are governed by their own consent, given with one tick that covers age, checking by people and software, storage and training. It does not cover publishing a recording or showing a name. Voice recordings are never bundled silently with CC0 text submissions.',
					'स्वर प्रयोगशालामा सहभागिता पूर्णतः ऐच्छिक हो र १८ वर्ष वा सोभन्दा माथिका वयस्कका लागि मात्र खुला छ। आवाज रेकर्डिङका लागि छुट्टै सहमति लिइन्छ: एउटै चिह्नले उमेर, मानिस र सफ्टवेयरबाट जाँच, भण्डारण र प्रशिक्षण समेट्छ। रेकर्डिङ सार्वजनिक गर्ने वा नाम देखाउने कुरा यसमा पर्दैन। आवाज रेकर्डिङहरू CC0 पाठ योगदानमा कहिल्यै गोप्य रूपमा मिसाइँदैनन्।'
				)}
			</p>
		</section>

		<section class="term-section">
			<h2>{pickText(prefs.locale, '4. Acceptable use and abuse prevention', '४. उचित प्रयोग र दुरुपयोग रोकथाम')}</h2>
			<p>
				{pickText(
					prefs.locale,
					'Do not flood endpoints, bypass rate limits, submit spam, harass contributors, or upload unlawful content, hate speech, or personal information belonging to others. We may hide, reject, or quarantine items and restrict abusive traffic to protect reviewers and data quality.',
					'सेवामा अत्यधिक अनुरोध पठाउने, सीमा छल्ने, स्पाम हाल्ने, योगदानकर्तालाई दुःख दिने वा अरूको व्यक्तिगत विवरण तथा गैरकानुनी सामग्री पठाउने कार्य निषेध छ। समीक्षक र तथ्याङ्क गुणस्तर जोगाउन हामी त्यस्ता सामग्री लुकाउन वा अस्वीकार गर्न सक्छौं।'
				)}
			</p>
		</section>

		<section class="term-section">
			<h2>{pickText(prefs.locale, '5. Moderation, withdrawals, and appeals', '५. मोडरेसन, फिर्ता र पुनरावेदन')}</h2>
			<p>
				{pickText(
					prefs.locale,
					'All submissions pass automated safety checks and human review before entering verified datasets. Donations or sponsorship never alter moderation outcomes or earned points. Where account features are enabled, contributors may request withdrawal of eligible items or appeal a moderation decision; already-published immutable public releases or aggregated models may not be retroactively altered.',
					'सबै योगदानहरू प्रमाणित तथ्याङ्कमा प्रवेश गर्नुअघि स्वचालित सुरक्षा जाँच र मानव समीक्षाबाट गुज्रन्छन्। आर्थिक सहयोगले मोडरेसन निर्णय वा अङ्कलाई कहिल्यै बदल्दैन। खाता सुविधा सक्रिय भएका ठाउँमा योगदानकर्ताले योग्य सामग्री फिर्ता गर्न वा निर्णयमा पुनरावेदन गर्न सक्छन्; पहिल्यै प्रकाशित भइसकेका सार्वजनिक संस्करण वा संकलित मोडेलबाट पूर्वप्रभावी रूपमा हटाउन सम्भव नहुन सक्छ।'
				)}
			</p>
		</section>

		<section class="term-section">
			<h2>{pickText(prefs.locale, '6. Related documents', '६. सम्बन्धित दस्तावेजहरू')}</h2>
			<div class="row-wrap">
				<a href="/privacy" class="btn btn-tonal btn-sm">
					{pickText(prefs.locale, 'Privacy Policy', 'गोपनीयता नीति')}
				</a>
				<a href="/licenses" class="btn btn-tonal btn-sm">
					{pickText(prefs.locale, 'Licenses and Notices', 'इजाजतपत्र र सूचना')}
				</a>
				<a href="/security" class="btn btn-ghost btn-sm">
					{pickText(prefs.locale, 'Security disclosure', 'सुरक्षा जानकारी')}
				</a>
				<a
					href={githubBlobUrl(data.siteConfig.githubRepoUrl, 'LICENSE')}
					target="_blank"
					rel="noopener noreferrer"
					class="btn btn-ghost btn-sm"
				>
					Apache-2.0 LICENSE
				</a>
			</div>
		</section>
	</div>
</div>

<style>
	.prose-sections {
		display: flex;
		flex-direction: column;
		gap: 2rem;
	}

	.term-section {
		padding-bottom: 1.75rem;
		border-bottom: 1px solid var(--outline-hairline);
	}

	.term-section:last-child {
		border-bottom: 0;
		padding-bottom: 0;
	}

	.term-section h2 {
		margin-bottom: 0.65rem;
		font-size: var(--type-h2);
	}

	.term-section p {
		margin: 0 0 0.85rem;
		font-size: 1rem;
		line-height: 1.72;
		color: var(--ink-secondary);
	}

	.term-section p:last-child {
		margin-bottom: 0;
	}
</style>
