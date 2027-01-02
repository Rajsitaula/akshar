<!--
  Copyright (C) 2026 The Akshar Contributors
  Licensed under the Apache License, Version 2.0
-->
<script lang="ts">
	import NepaliLayoutComparison from '$lib/components/NepaliLayoutComparison.svelte';
	import NepaliUnicodePhoneticPreview from '$lib/components/NepaliUnicodePhoneticPreview.svelte';
	import ScreenshotGallery from '$lib/components/ScreenshotGallery.svelte';
	import { pickText } from '$lib/i18n';
	import { usePreferences } from '$lib/preferences.svelte';
	import { CURRENT_RELEASE_TAG } from '$lib/releases';

	const prefs = usePreferences();

	const featureCards = $derived([
		{
			badge: pickText(prefs.locale, 'Shipped: Layouts', 'उपलब्ध: लेआउट'),
			title: pickText(
				prefs.locale,
				'Traditional Bakaman and Preeti Mode',
				'परम्परागत बकमान र प्रीति शैली'
			),
			desc: pickText(
				prefs.locale,
				'Faithful 4-row touch layout and 47-key hardware keyboard mapper aligned with the MPP/LTK Traditional Nepali specification, plus dedicated Preeti half-consonant shift mode emitting standard Unicode Devanagari.',
				'MPP/LTK परम्परागत नेपाली मापदण्डअनुसार ४-पङ्क्ति टच लेआउट र ४७-कुञ्जी भौतिक किबोर्ड म्यापर, र मानक युनिकोड देवनागरी दिने प्रीति अर्ध-व्यञ्जन शिफ्ट मोड।'
			)
		},
		{
			badge: pickText(prefs.locale, 'Shipped: Layouts', 'उपलब्ध: लेआउट'),
			title: pickText(
				prefs.locale,
				'Direct Nepali Unicode Phonetic',
				'प्रत्यक्ष नेपाली युनिकोड ध्वन्यात्मक'
			),
			desc: pickText(
				prefs.locale,
				'MPP Nepali Unicode Romanized mobile 11-11-8 grid with 30 Normal and 30 Shift keys, visual-only dotted circles (zero U+25CC emitted), and layout preview cards in Settings.',
				'३० सामान्य र ३० शिफ्ट कुञ्जीसहितको ११-११-८ मोबाइल ग्रिड, दृश्यका लागि मात्र थोप्ले गोला (U+25CC टाइप नहुने) र सेटिङभित्र लेआउट पूर्वावलोकन।'
			)
		},
		{
			badge: pickText(prefs.locale, 'Shipped: AKD1 Engine', 'उपलब्ध: AKD1 इन्जिन'),
			title: pickText(
				prefs.locale,
				'Smart Romanized Nepali and AKD1 Lexicon',
				'स्मार्ट रोमनाइज्ड नेपाली र AKD1 शब्दकोश'
			),
			desc: pickText(
				prefs.locale,
				'Hybrid phonetic syllable lattice and AKD1 v1 binary lexicon (10.12 MB CI JVM heap, 604 ms cold start, 0% seed FAR) handling chat variants (chha/cha/xa, hunxa), morphology, and English code-switching.',
				'हाइब्रिड ध्वन्यात्मक ल्याटिस र AKD1 v1 बाइनरी शब्दकोश जसले च्याट हिज्जे (chha/cha/xa, hunxa), विभक्ति रूप र अङ्ग्रेजी मिश्रित लेखन सहजै बुझ्छ।'
			)
		},
		{
			badge: pickText(prefs.locale, 'Shipped: CLDR v48', 'उपलब्ध: CLDR v48'),
			title: pickText(
				prefs.locale,
				'Offline Nepali Emoji Search',
				'अफलाइन नेपाली इमोजी खोज'
			),
			desc: pickText(
				prefs.locale,
				'Search 267 emojis completely offline using Devanagari, Romanized Nepali, or English keywords powered by bundled Unicode CLDR v48 annotations.',
				'इन्टरनेट बिना नै देवनागरी, रोमनाइज्ड नेपाली वा अङ्ग्रेजी शब्दबाट २६७ इमोजी खोज्ने सुविधा (Unicode CLDR v48)।'
			)
		},
		{
			badge: pickText(prefs.locale, 'Shipped: Ergonomics', 'उपलब्ध: सहजता'),
			title: pickText(
				prefs.locale,
				'Consistent Height and Sizing Controls',
				'स्थिर उचाइ र साइज नियन्त्रण'
			),
			desc: pickText(
				prefs.locale,
				'Prevents vertical keyboard jumping across all six layouts. Adjust portrait and landscape height, width, floating, one-handed, and Resize controls cleanly.',
				'छवटै लेआउट बदल्दा किबोर्डको उचाइ हल्लिन दिँदैन। पोर्ट्रेट, ल्यान्डस्केप, फ्लोटिङ, एक-हाते र साइज नियन्त्रण सहजै मिलाउन सकिन्छ।'
			)
		},
		{
			badge: pickText(prefs.locale, 'Shipped: Speed', 'उपलब्ध: गति'),
			title: pickText(
				prefs.locale,
				'Swipe Typing and Smartbar Undo',
				'स्वाइप टाइपिङ र स्मार्टबार Undo'
			),
			desc: pickText(
				prefs.locale,
				'Offline swipe typing for English and Romanized Nepali (suppressed on direct Devanagari layouts), paired with a 1-tap Smartbar Undo chip.',
				'अङ्ग्रेजी र रोमनाइज्ड नेपालीका लागि अफलाइन स्वाइप टाइपिङ, र एक-ट्याप स्मार्टबार Undo चिप।'
			)
		},
		{
			badge: pickText(prefs.locale, 'Shipped: Utilities', 'उपलब्ध: उपकरण'),
			title: pickText(
				prefs.locale,
				'Bikram Sambat, Snippets, and Preeti Tools',
				'विक्रम संवत्, वाक्यांश र प्रीति उपकरण'
			),
			desc: pickText(
				prefs.locale,
				'1-tap Bikram Sambat calendar and date picker, Nepali Quick Snippets, Preeti and Unicode converters, Stylish English text, and 146-phrase offline lookup.',
				'एक-ट्याप विक्रम संवत् पात्रो र मिति, नेपाली द्रुत वाक्यांश, प्रीति-युनिकोड रूपान्तरण र १४६ वाक्यांश अफलाइन खोज।'
			)
		},
		{
			badge: pickText(prefs.locale, 'Shipped: Privacy', 'उपलब्ध: गोपनीयता'),
			title: pickText(
				prefs.locale,
				'Sensitive-Field Guards and Wipe Control',
				'संवेदनशील फिल्ड सुरक्षा र सफाइ नियन्त्रण'
			),
			desc: pickText(
				prefs.locale,
				'Respects password, PIN, OTP, EXTRA_IS_SENSITIVE, and Incognito flags, with a one-tap option to clear locally learned typing data.',
				'पासवर्ड, PIN, OTP र Incognito मोडमा सिकाइ बन्द हुन्छ; र फोनमा सिकिएको टाइपिङ डेटा एक ट्यापमै मेटाउन सकिन्छ।'
			)
		},
		{
			badge: pickText(prefs.locale, 'Shipped: Themes', 'उपलब्ध: थिम'),
			title: pickText(
				prefs.locale,
				'14 Day & Night Themes and Quick Guide Tour',
				'१४ दिन र रातका थिम र द्रुत मार्गदर्शन'
			),
			desc: pickText(
				prefs.locale,
				'14 themes, each with day and night halves (including Shivaratri, Dashain, Tihar, Kumari, Everest, Chandra Surya, Jhanda, Rastriya, Dhaka, and Daura), a two-column picker, plus your own photo on Android (the photo stays on the phone).',
				'शिवरात्री, दशैं, तिहार, कुमारी, सगरमाथा, चन्द्र सूर्य, झन्डा, राष्ट्रिय, ढाका र दौरासहित १४ दिन र रातका थिम, दुई-स्तम्भको पिकर र एन्ड्रोइडमा आफ्नै फोटो (फोटो फोनमै रहन्छ)।'
			)
		},
		{
			badge: pickText(prefs.locale, 'Shipped: Stickers', 'उपलब्ध: स्टिकर'),
			title: pickText(
				prefs.locale,
				'Animated Nepali Character and Text Stickers',
				'चल्ने नेपाली पात्र र कलात्मक स्टिकर'
			),
			desc: pickText(
				prefs.locale,
				'Original Apache-2.0 Nepali character stickers, 116 artistic Devanagari text stickers, custom text-to-sticker generator, and automatic GIF/PNG delivery.',
				'मौलिक नेपाली पात्र स्टिकर, ११६ कलात्मक देवनागरी पाठ स्टिकर, आफैँ स्टिकर बनाउने सुविधा र स्वचालित GIF/PNG पठाउने व्यवस्था।'
			)
		},
		{
			badge: pickText(prefs.locale, 'Shipped: Optional', 'उपलब्ध: ऐच्छिक'),
			title: pickText(
				prefs.locale,
				'Handwriting, Hardware Keys, and Voice by Edition',
				'हस्तलेखन, भौतिक किबोर्ड र संस्करणअनुसार स्वर'
			),
			desc: pickText(
				prefs.locale,
				'Pure-Kotlin offline handwriting and physical keyboard mapping. Voice typing is absent in Strict Offline, runs on-device for both Nepali (Shrota) and English (Android on-device) in Offline Complete, and adds consented system fallback in Full.',
				'अफलाइन हस्तलेखन र भौतिक किबोर्ड म्यापिङ। भ्वाइस टाइपिङ पूर्ण अफलाइनमा छैन, Offline Complete मा फोनमै नेपाली (Shrota) र अङ्ग्रेजी (Android अन-डिभाइस) दुवै चल्छ, र पूर्ण संस्करणमा सहमतिमा प्रणाली स्पिच विकल्प थपिन्छ।'
			)
		},
		{
			badge: pickText(prefs.locale, `Experimental: ${CURRENT_RELEASE_TAG}`, `प्रयोगात्मक: ${CURRENT_RELEASE_TAG}`),
			title: pickText(
				prefs.locale,
				'Neural Transliteration and Emoji Studio',
				'न्युरल रूपान्तरण र इमोजी स्टुडियो'
			),
			desc: pickText(
				prefs.locale,
				'On-device TransliterationLM v8_compact (ONNX Runtime, no network code) and Emoji Studio blending two emoji into one sticker locally. Not yet tested on a physical device by the project.',
				'फोनमै चल्ने TransliterationLM v8_compact मोडेल (नेटवर्क कोड छैन) र दुई इमोजी मिसाएर स्टिकर बनाउने इमोजी स्टुडियो। परियोजनाले भौतिक फोनमा परीक्षण गर्न बाँकी छ।'
			)
		}
	]);

	const capabilityGroups = $derived([
		{
			heading: pickText(prefs.locale, 'Layouts & typing intelligence', 'लेआउट र टाइपिङ इन्जिन'),
			items: [featureCards[0], featureCards[1], featureCards[2], featureCards[5]]
		},
		{
			heading: pickText(prefs.locale, 'Ergonomics, tools & expression', 'सहजता, उपकरण र अभिव्यक्ति'),
			items: [featureCards[4], featureCards[3], featureCards[6], featureCards[8], featureCards[9]]
		},
		{
			heading: pickText(prefs.locale, 'Privacy, optional inputs & experimental', 'गोपनीयता, ऐच्छिक र प्रयोगात्मक'),
			items: [featureCards[7], featureCards[10], featureCards[11]]
		}
	]);

	const availabilityRows = $derived([
		{
			feature: pickText(prefs.locale, 'All 6 keyboard layouts (Bakaman, Preeti, Unicode Phonetic, Romanized, Alphabet, English)', 'सबै ६ किबोर्ड लेआउट (बकमान, प्रीति, युनिकोड ध्वन्यात्मक, रोमनाइज्ड, वर्णमाला, अङ्ग्रेजी)'),
			status: pickText(prefs.locale, 'Shipped', 'उपलब्ध'),
			badge: 'badge-forest',
			details: pickText(prefs.locale, `Available in ${CURRENT_RELEASE_TAG} across all three editions.`, `${CURRENT_RELEASE_TAG} का तीनवटै संस्करणमा उपलब्ध।`)
		},
		{
			feature: pickText(prefs.locale, 'AKD1 v1 binary lexicon, autocorrect, and personal dictionary', 'AKD1 v1 बाइनरी शब्दकोश, सुधार र व्यक्तिगत शब्दकोश'),
			status: pickText(prefs.locale, 'Shipped', 'उपलब्ध'),
			badge: 'badge-forest',
			details: pickText(prefs.locale, '10.12 MB CI JVM heap, 604 ms cold start, 0% FAR on seed suite.', '10.12 MB CI JVM मेमोरी, 604 ms सुरु समय, बीज परीक्षणमा 0% FAR।')
		},
		{
			feature: pickText(prefs.locale, 'Offline Nepali emoji search (Unicode CLDR v48)', 'अफलाइन नेपाली इमोजी खोज (CLDR v48)'),
			status: pickText(prefs.locale, 'Shipped', 'उपलब्ध'),
			badge: 'badge-forest',
			details: pickText(prefs.locale, '267 emojis searchable in Devanagari, Romanized, and English.', 'देवनागरी, रोमनाइज्ड र अङ्ग्रेजीमा २६७ इमोजी खोज्न मिल्ने।')
		},
		{
			feature: pickText(prefs.locale, 'Consistent height, resizing, floating, and one-handed modes', 'स्थिर उचाइ, साइज, फ्लोटिङ र एक-हाते मोड'),
			status: pickText(prefs.locale, 'Shipped', 'उपलब्ध'),
			badge: 'badge-forest',
			details: pickText(prefs.locale, 'Synced between Settings and live Resize controls.', 'सेटिङ र प्रत्यक्ष Resize नियन्त्रणबीच समन्वयित।')
		},
		{
			feature: pickText(prefs.locale, 'Bikram Sambat calendar, snippets, and Preeti tools', 'विक्रम संवत् पात्रो, वाक्यांश र प्रीति उपकरण'),
			status: pickText(prefs.locale, 'Shipped', 'उपलब्ध'),
			badge: 'badge-forest',
			details: pickText(prefs.locale, 'Built into Nepali Utilities, 100% offline.', 'नेपाली उपकरण प्यानलमा शतप्रतिशत अफलाइन उपलब्ध।')
		},
		{
			feature: pickText(prefs.locale, 'Nepali character stickers and artistic text stickers', 'नेपाली पात्र र कलात्मक पाठ स्टिकर'),
			status: pickText(prefs.locale, 'Shipped', 'उपलब्ध'),
			badge: 'badge-forest',
			details: pickText(prefs.locale, 'Original Apache-2.0 art plus SIL OFL-1.1 Devanagari sticker fonts.', 'मौलिक Apache-2.0 कला र SIL OFL-1.1 देवनागरी फन्टसहित।')
		},
		{
			feature: pickText(prefs.locale, 'On-device Nepali voice typing (Shrota Tiny v9)', 'फोनमै नेपाली भ्वाइस टाइपिङ (Shrota Tiny v9)'),
			status: pickText(prefs.locale, 'Experimental', 'प्रयोगात्मक'),
			badge: 'badge-amber',
			details: pickText(prefs.locale, 'Offline Complete and Full Editions; audio never saved.', 'Offline Complete र पूर्ण संस्करणमा; आवाज कहिल्यै बचत हुँदैन।')
		},
		{
			feature: pickText(prefs.locale, 'Neural Romanized transliteration and Emoji Studio', 'न्युरल रोमनाइज्ड रूपान्तरण र इमोजी स्टुडियो'),
			status: pickText(prefs.locale, 'Experimental', 'प्रयोगात्मक'),
			badge: 'badge-amber',
			details: pickText(prefs.locale, 'All three editions, local execution only; physical-device QA pending.', 'तीनवटै संस्करणमा फोनभित्रै चल्ने; भौतिक उपकरण परीक्षण बाँकी।')
		},
		{
			feature: pickText(prefs.locale, 'Native iOS keyboard extension', 'नेटिभ iOS किबोर्ड'),
			status: pickText(prefs.locale, 'Deferred', 'स्थगित'),
			badge: '',
			details: pickText(prefs.locale, 'Deferred until Android reaches v1.0 maturity (KMP core preserved).', 'एन्ड्रोइड v1.0 परिपक्व नभएसम्म स्थगित (KMP कोर सुरक्षित)।')
		}
	]);

	const editionRows = $derived([
		{
			capability: 'android.permission.INTERNET',
			offline: pickText(prefs.locale, 'Absent (CI-verified)', 'छैन (CI प्रमाणित)'),
			complete: pickText(prefs.locale, 'Absent (CI-verified)', 'छैन (CI प्रमाणित)'),
			full: pickText(prefs.locale, 'Absent (CI-verified)', 'छैन (CI प्रमाणित)')
		},
		{
			capability: 'android.permission.RECORD_AUDIO',
			offline: pickText(prefs.locale, 'Absent (no mic access)', 'छैन (माइक्रोफोन पहुँच छैन)'),
			complete: pickText(prefs.locale, 'On mic tap only (on-device Nepali & English)', 'ट्यापमा मात्र (फोनमै नेपाली र अङ्ग्रेजी)'),
			full: pickText(prefs.locale, 'On mic tap only', 'ट्यापमा मात्र')
		},
		{
			capability: pickText(prefs.locale, 'All 6 layouts and AKD1 lexicon', 'सबै ६ लेआउट र AKD1 शब्दकोश'),
			offline: pickText(prefs.locale, 'Included offline', 'अफलाइन समावेश'),
			complete: pickText(prefs.locale, 'Included offline', 'अफलाइन समावेश'),
			full: pickText(prefs.locale, 'Included offline', 'अफलाइन समावेश')
		},
		{
			capability: pickText(prefs.locale, 'Neural transliteration and Emoji Studio', 'न्युरल रूपान्तरण र इमोजी स्टुडियो'),
			offline: pickText(prefs.locale, 'Included on-device', 'फोनमै समावेश'),
			complete: pickText(prefs.locale, 'Included on-device', 'फोनमै समावेश'),
			full: pickText(prefs.locale, 'Included on-device', 'फोनमै समावेश')
		},
		{
			capability: pickText(prefs.locale, 'Shrota on-device Nepali voice typing', 'श्रोता फोनमै नेपाली भ्वाइस टाइपिङ'),
			offline: pickText(prefs.locale, 'Not included', 'समावेश छैन'),
			complete: pickText(prefs.locale, 'Included (audio never saved)', 'समावेश (आवाज बचत हुँदैन)'),
			full: pickText(prefs.locale, 'Included (audio never saved)', 'समावेश (आवाज बचत हुँदैन)')
		},
		{
			capability: pickText(prefs.locale, 'Android on-device English speech (API 31+)', 'Android अन-डिभाइस अङ्ग्रेजी स्पिच (API 31+)'),
			offline: pickText(prefs.locale, 'Not included', 'समावेश छैन'),
			complete: pickText(prefs.locale, 'Included (zero cloud fallback)', 'समावेश (क्लाउडमा जाँदैन)'),
			full: pickText(prefs.locale, 'Included', 'समावेश')
		},
		{
			capability: pickText(prefs.locale, 'Consented Android system speech fallback', 'सहमतिमा Android प्रणाली स्पिच विकल्प'),
			offline: pickText(prefs.locale, 'Not included', 'समावेश छैन'),
			complete: pickText(prefs.locale, 'Not included', 'समावेश छैन'),
			full: pickText(prefs.locale, 'Optional (explicit one-time consent)', 'ऐच्छिक (एकपटक स्पष्ट सहमति)')
		},
		{
			capability: pickText(prefs.locale, 'Ads, trackers, keystroke telemetry', 'विज्ञापन, ट्र्याकर र टेलिमेट्री'),
			offline: pickText(prefs.locale, 'Zero', 'शून्य'),
			complete: pickText(prefs.locale, 'Zero', 'शून्य'),
			full: pickText(prefs.locale, 'Zero', 'शून्य')
		},
		{
			capability: pickText(prefs.locale, 'Distribution', 'वितरण माध्यम'),
			offline: pickText(prefs.locale, 'GitHub Releases, Akshar F-Droid repo', 'GitHub Releases, अक्षर F-Droid'),
			complete: pickText(prefs.locale, 'GitHub Releases, Google Play Testing', 'GitHub Releases, गुगल प्ले टेस्टिङ'),
			full: 'GitHub Releases'
		}
	]);
</script>

<svelte:head>
	<title>{pickText(prefs.locale, 'Features: Akshar', 'सुविधाहरू: अक्षर')}</title>
	<meta
		name="description"
		content={pickText(
			prefs.locale,
			`Explore Akshar ${CURRENT_RELEASE_TAG} features, real Android screenshots, all six layouts, Unicode Phonetic preview, and edition comparisons.`,
			`अक्षर ${CURRENT_RELEASE_TAG} का सुविधाहरू, वास्तविक एन्ड्रोइड स्क्रिनसट, छ लेआउट, युनिकोड ध्वन्यात्मक पूर्वावलोकन र संस्करण तुलना हेर्नुहोस्।`
		)}
	/>
</svelte:head>

<section class="page-header">
	<div class="container">
		<h1>
			{pickText(prefs.locale, 'Designed for real Nepali typing', 'वास्तविक नेपाली टाइपिङका लागि निर्मित')}
		</h1>
		<p class="lead">
			{pickText(
				prefs.locale,
				`From Traditional Bakaman and Preeti journalists to Direct Unicode Phonetic and Romanized Nepali messaging, Akshar ${CURRENT_RELEASE_TAG} treats Devanagari as a first-class script.`,
				`परम्परागत बकमान र प्रीति प्रयोगकर्तादेखि प्रत्यक्ष युनिकोड ध्वन्यात्मक र रोमनाइज्ड नेपाली सन्देशसम्म, अक्षर ${CURRENT_RELEASE_TAG} ले देवनागरीलाई प्रथम श्रेणीको लिपिका रूपमा निर्माण गरेको छ।`
			)}
		</p>
		<div class="row-wrap page-header-actions">
			<a href="/keyboard" class="btn btn-primary">
				{pickText(prefs.locale, 'Try full interactive keyboard', 'पूर्ण किबोर्ड चलाएर हेर्नुहोस्')}
			</a>
			<a href="#screenshots" class="btn btn-tonal">
				{pickText(prefs.locale, 'Screenshots', 'स्क्रिनसटहरू')}
			</a>
			<a href="#unicode-phonetic-preview" class="btn btn-ghost">
				{pickText(prefs.locale, 'Unicode Phonetic preview', 'युनिकोड ध्वन्यात्मक पूर्वावलोकन')}
			</a>
		</div>
	</div>
</section>

<section class="container stack-xl page-body">
	<ScreenshotGallery />

	<NepaliLayoutComparison showTryLinks={true} />

	<div id="unicode-phonetic-preview" class="stack-md">
		<NepaliUnicodePhoneticPreview showPlaygroundLink={true} />
	</div>

	<section class="stack-lg" aria-labelledby="capabilities-heading">
		<div class="stack-xs">
			<h2 id="capabilities-heading" style="margin: 0;">
				{pickText(prefs.locale, 'Shipped capabilities', 'उपलब्ध मुख्य क्षमताहरू')}
			</h2>
			<p class="muted-copy">
				{pickText(
					prefs.locale,
					`Capabilities shipped in ${CURRENT_RELEASE_TAG} across Devanagari composition, layout ergonomics, and privacy controls.`,
					`${CURRENT_RELEASE_TAG} मा देवनागरी संयोजन, सहजता र गोपनीयता सुरक्षासहित उपलब्ध सुविधाहरू।`
				)}
			</p>
		</div>

		<div class="stack-lg">
			{#each capabilityGroups as group (group.heading)}
				<div class="stack-sm">
					<h3 class="group-heading">{group.heading}</h3>
					<ul class="tonal-list">
						{#each group.items as card (card.title)}
							<li class="cap-row">
								<div class="cap-head">
									<h4>{card.title}</h4>
									<span class="badge badge-forest">{card.badge}</span>
								</div>
								<p class="muted-copy">{card.desc}</p>
							</li>
						{/each}
					</ul>
				</div>
			{/each}
		</div>
	</section>

	<section class="stack-md" aria-labelledby="availability-heading">
		<div class="stack-xs">
			<h2 id="availability-heading" style="margin: 0;">
				{pickText(prefs.locale, 'Feature status: shipped versus planned', 'सुविधा स्थिति: उपलब्ध बनाम योजनाबद्ध')}
			</h2>
			<p class="muted-copy">
				{pickText(
					prefs.locale,
					'We separate features shipped in current Android builds from experimental and deferred tracks.',
					'हामी हाल उपलब्ध सुविधा, प्रयोगात्मक परीक्षण र स्थगित योजनाहरूलाई स्पष्ट रूपमा अलग देखाउँछौं।'
				)}
			</p>
		</div>

		<div class="table-wrap">
			<table>
				<thead>
					<tr>
						<th>{pickText(prefs.locale, 'Feature', 'सुविधा')}</th>
						<th>{pickText(prefs.locale, 'Status', 'स्थिति')}</th>
						<th>{pickText(prefs.locale, 'Details', 'विवरण')}</th>
					</tr>
				</thead>
				<tbody>
					{#each availabilityRows as row (row.feature)}
						<tr>
							<td><strong>{row.feature}</strong></td>
							<td><span class={`badge ${row.badge}`}>{row.status}</span></td>
							<td>{row.details}</td>
						</tr>
					{/each}
				</tbody>
			</table>
		</div>
	</section>

	<section class="stack-md" aria-labelledby="editions-heading">
		<div class="stack-xs">
			<h2 id="editions-heading" style="margin: 0;">
				{pickText(
					prefs.locale,
					'Strict Offline, Offline Complete, and Full editions',
					'पूर्ण अफलाइन, Offline Complete र पूर्ण संस्करणको तुलना'
				)}
			</h2>
			<p class="muted-copy">
				{pickText(
					prefs.locale,
					'Three Android builds from one open-source codebase. None requests the INTERNET permission.',
					'एउटै खुला स्रोत कोडबेसबाट तीन एन्ड्रोइड बिल्ड। कुनैले पनि INTERNET अनुमति माग्दैन।'
				)}
			</p>
		</div>

		<div class="table-wrap">
			<table>
				<thead>
					<tr>
						<th>{pickText(prefs.locale, 'Capability', 'सुविधा')}</th>
						<th>{pickText(prefs.locale, 'Strict Offline', 'पूर्ण अफलाइन')}</th>
						<th>{pickText(prefs.locale, 'Offline Complete', 'Offline Complete')}</th>
						<th>{pickText(prefs.locale, 'Full', 'पूर्ण')}</th>
					</tr>
				</thead>
				<tbody>
					{#each editionRows as row (row.capability)}
						<tr>
							<td><strong>{row.capability}</strong></td>
							<td>{row.offline}</td>
							<td>{row.complete}</td>
							<td>{row.full}</td>
						</tr>
					{/each}
				</tbody>
			</table>
		</div>
	</section>

	<div class="row-wrap">
		<a href="/download" class="btn btn-tonal-primary">
			{pickText(prefs.locale, `Download ${CURRENT_RELEASE_TAG} APKs`, `${CURRENT_RELEASE_TAG} APK डाउनलोड`)}
		</a>
		<a href="/playground" class="btn btn-tonal">
			{pickText(prefs.locale, 'Open Playground', 'प्रयोगशाला खोल्नुहोस्')}
		</a>
		<a href="/privacy" class="btn btn-ghost">
			{pickText(prefs.locale, 'Read Privacy Policy', 'गोपनीयता नीति पढ्नुहोस्')}
		</a>
	</div>
</section>

<style>
	.group-heading {
		margin: 0;
		font-size: var(--type-title-emphasized);
		color: var(--ink-primary);
	}

	.cap-row {
		display: flex;
		flex-direction: column;
		gap: 0.4rem;
	}

	.cap-head {
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		justify-content: space-between;
		gap: 0.5rem 1rem;
	}

	.cap-head h4 {
		margin: 0;
		font-size: var(--type-h3);
		color: var(--ink-primary);
	}
</style>
