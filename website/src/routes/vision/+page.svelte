<script lang="ts">
	import { pickText } from '$lib/i18n';
	import { usePreferences } from '$lib/preferences.svelte';

	const prefs = usePreferences();

	const pillars = $derived([
		{
			title: pickText(prefs.locale, 'Privacy-first local typing', 'गोपनीयता-प्रथम स्थानीय टाइपिङ'),
			body: pickText(
				prefs.locale,
				'A keyboard touches every private thought, password, message, and draft. Akshar keeps composition, prediction, voice recognition (in Offline Complete), and learning strictly on the device, with zero internet permission across all three Android editions.',
				'किबोर्डले तपाईंको हरेक निजी विचार, पासवर्ड, सन्देश र मस्यौदा छुन्छ। अक्षरले टाइपिङ, सुझाव र सिकाइलाई पूर्ण रूपमा फोनभित्रै राख्छ; तीनवटै एन्ड्रोइड संस्करणमा इन्टरनेट अनुमति छैन।'
			)
		},
		{
			title: pickText(prefs.locale, 'Open Nepali linguistics', 'खुला नेपाली भाषा विज्ञान'),
			body: pickText(
				prefs.locale,
				'Good Devanagari software should not live inside a closed black box. Akshar documents every lexicon source, builds reproducible evaluation suites, and welcomes community-verified linguistic work under CC0-1.0 without silent scraping.',
				'राम्रो देवनागरी सफ्टवेयर बन्द बाकसमा कैद हुनु हुँदैन। अक्षरले हरेक शब्दकोश स्रोतको अभिलेख राख्छ, परीक्षणीय मूल्याङ्कन सूची बनाउँछ र गोप्य संकलन बिना CC0-1.0 अन्तर्गत सामुदायिक योगदान स्वागत गर्छ।'
			)
		},
		{
			title: pickText(prefs.locale, 'Every way Nepali is typed', 'नेपाली टाइप गर्ने हरेक शैली'),
			body: pickText(
				prefs.locale,
				'Whether someone learned Traditional Bakaman, Preeti muscle memory, Direct Unicode Phonetic, Varnamala order, or everyday Romanized chat spellings, all layouts deserve equal care and canonical NFC Devanagari output.',
				'परम्परागत बकमान, प्रीति शैली, प्रत्यक्ष युनिकोड ध्वन्यात्मक, वर्णमाला क्रम वा दैनिक रोमनाइज्ड च्याट हिज्जे, सबैलाई समान सम्मान र शुद्ध NFC देवनागरी परिणाम मिल्नुपर्छ।'
			)
		},
		{
			title: pickText(prefs.locale, 'Android first, native iOS next', 'पहिले एन्ड्रोइड, त्यसपछि नेटिभ iOS'),
			body: pickText(
				prefs.locale,
				'We focus engineering energy on making Android a dependable daily-driver keyboard first. At the same time, the shared Kotlin Multiplatform linguistic core compiles cleanly for Apple targets so a future native iOS keyboard can ship offline without Full Access.',
				'हाम्रो हालको ध्यान एन्ड्रोइडलाई भरपर्दो दैनिक किबोर्ड बनाउनुमा छ। सँगै साझा Kotlin Multiplatform भाषा कोर Apple लक्ष्यका लागि पनि तयार छ, ताकि भविष्यमा पूर्ण पहुँच बिना अफलाइन iOS किबोर्ड बन्न सकोस्।'
			)
		}
	]);
</script>

<svelte:head>
	<title>{pickText(prefs.locale, 'Vision: Akshar', 'दृष्टिकोण: अक्षर')}</title>
	<meta
		name="description"
		content={pickText(
			prefs.locale,
			'Our language, our script. Why Project Akshar exists, why local-first typing matters, and the long-term vision for open Nepali language technology.',
			'हाम्रो भाषा, हाम्रो अक्षर। प्रोजेक्ट अक्षर किन आवश्यक छ, स्थानीय टाइपिङ किन महत्वपूर्ण छ र खुला नेपाली भाषा प्रविधिको दीर्घकालीन दृष्टिकोण।'
		)}
	/>
</svelte:head>

<article class="vision-article">
	<header class="vision-hero">
		<div class="container prose-col">
			<h1 lang="ne" class="vision-title">हाम्रो भाषा, हाम्रो अक्षर।</h1>
			<p class="vision-subtitle">
				{pickText(
					prefs.locale,
					'Language technology should belong to the people who speak and write it.',
					'भाषा प्रविधि त्यही समुदायको हुनुपर्छ जसले त्यो भाषा बोल्छ र लेख्छ।'
				)}
			</p>
		</div>
	</header>

	<div class="container prose-col essay-body">
		<p class="essay-lead">
			{pickText(
				prefs.locale,
				'Millions of Nepali speakers switch between Devanagari and Latin letters every single day. Yet for years, typing Nepali on a phone meant choosing between ad-supported keyboards with opaque cloud pipelines or open-source tools where Devanagari arrived as an afterthought.',
				'करोडौं नेपाली भाषीहरू हरेक दिन देवनागरी र रोमन अक्षरबीच आउजाउ गर्छन्। तर वर्षौंसम्म फोनमा नेपाली टाइप गर्नु भनेको विज्ञापन र अपारदर्शी क्लाउड सेवा भएको एप वा देवनागरीलाई दोस्रो दर्जामा राख्ने उपकरण रोज्नु जस्तै थियो।'
			)}
		</p>

		<p>
			{pickText(
				prefs.locale,
				'Akshar starts from a simple belief: Nepali deserves a fast, calm, well-crafted keyboard that respects both the script and the writer. From proper shirorekha proportions and dotted-circle matra display to offline Bikram Sambat dates and regional vocabulary, Nepali is the center of the design, not a translation layer.',
				'अक्षर एउटा सरल विश्वासबाट सुरु भएको हो: नेपाली भाषालाई छिटो, शान्त र सुसंस्कृत किबोर्ड चाहिन्छ जसले लिपि र लेखक दुवैको सम्मान गरोस्। शिरोरेखाको सन्तुलन, मात्रा प्रदर्शन, अफलाइन विक्रम संवत् मिति र क्षेत्रीय शब्दभण्डार, यी सबै यहाँ डिजाइनकै केन्द्रमा छन्।'
			)}
		</p>

		<hr class="editorial-rule" />

		<section class="principles-list" aria-label={pickText(prefs.locale, 'Vision principles', 'दृष्टिकोणका आधारहरू')}>
			{#each pillars as pillar (pillar.title)}
				<div class="principle-item">
					<h2>{pillar.title}</h2>
					<p>{pillar.body}</p>
				</div>
			{/each}
		</section>

		<hr class="editorial-rule" />

		<section class="essay-close">
			<h2>
				{pickText(prefs.locale, 'Built in public, improved together', 'सार्वजनिक रूपमा निर्मित, सँगै परिष्कृत')}
			</h2>
			<p>
				{pickText(
					prefs.locale,
					'No single team captures the richness of Nepali across Kathmandu, Pokhara, Biratnagar, the Terai, the mid-hills, and the diaspora. That is why Akshar pairs open-source software under Apache-2.0 with an explicit, human-reviewed Language Lab under CC0-1.0.',
					'काठमाडौं, पोखरा, विराटनगर, तराई, पहाड र प्रवासमा बोलिने नेपालीको समृद्धि कुनै एउटै टोलीले समेट्न सक्दैन। त्यसैले अक्षरले Apache-2.0 खुला सफ्टवेयरलाई CC0-1.0 मानव-समीक्षित भाषा ल्याबसँग जोडेको छ।'
				)}
			</p>
			<div class="row-wrap close-actions">
				<a href="/keyboard" class="btn btn-primary">
					{pickText(prefs.locale, 'Try the keyboard', 'किबोर्ड चलाउनुहोस्')}
				</a>
				<a href="/community" class="btn btn-outline">
					{pickText(prefs.locale, 'Join the community', 'समुदायमा जोडिनुहोस्')}
				</a>
				<a href="/roadmap" class="btn btn-ghost">
					{pickText(prefs.locale, 'Read roadmap', 'कार्ययोजना पढ्नुहोस्')}
				</a>
			</div>
		</section>
	</div>
</article>

<style>
	.vision-article {
		padding-bottom: 4.5rem;
	}

	.vision-hero {
		padding: 3.5rem 0 2.5rem;
		border-bottom: 1px solid var(--border-subtle);
		background: var(--surface-subtle);
	}

	.prose-col {
		max-width: 72ch;
	}

	.vision-title {
		font-size: clamp(2.1rem, 4.8vw, 3.6rem);
		line-height: 1.22;
		margin-bottom: 0.9rem;
		color: var(--ink-primary);
	}

	.vision-subtitle {
		margin: 0;
		font-size: var(--type-lead);
		color: var(--ink-secondary);
		line-height: 1.65;
	}

	.essay-body {
		padding-top: 2.75rem;
		display: flex;
		flex-direction: column;
		gap: 1.5rem;
	}

	.essay-lead {
		font-size: 1.15rem;
		line-height: 1.72;
		color: var(--ink-primary);
		margin: 0;
	}

	.essay-body p {
		margin: 0;
		font-size: 1.02rem;
		line-height: 1.75;
	}

	.editorial-rule {
		border: 0;
		border-top: 1px solid var(--border-subtle);
		margin: 1rem 0;
	}

	.principles-list {
		display: flex;
		flex-direction: column;
		gap: 2.25rem;
	}

	.principle-item h2 {
		margin-bottom: 0.5rem;
		font-size: var(--type-h2);
	}

	.essay-close h2 {
		margin-bottom: 0.65rem;
	}

	.close-actions {
		margin-top: 1.5rem;
	}
</style>
