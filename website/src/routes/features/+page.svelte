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

	const featureCards = [
		{
			badge: 'Shipped · Layouts',
			title: 'Traditional Nepali Bakaman (बकमान) & Preeti Mode',
			desc: 'Faithful 4-row touch layout and 47-key hardware keyboard mapper aligned with the MPP/LTK Traditional Nepali specification, plus dedicated Preeti half-consonant shift mode (nepali_bakaman_preeti) emitting 100% standard Unicode Devanagari.'
		},
		{
			badge: 'Shipped · Community Requested',
			title: 'Direct Nepali Unicode Phonetic (युनिकोड ध्वन्यात्मक)',
			desc: 'MPP Nepali Unicode Romanized mobile 11-11-8 grid (nepali_unicode_phonetic) with 30 Normal + 30 Shift keys, visual-only dotted circles (zero U+25CC emitted), and visual layout preview cards inside Settings -> Languages & Layouts.'
		},
		{
			badge: 'Shipped · AKD1 Engine',
			title: 'Smart Romanized Nepali & Compact AKD1 Lexicon',
			desc: 'Hybrid phonetic syllable lattice + AKD1 v1 compact binary lexicon (10.12 MB CI JVM heap, 604 ms cold start, O(1) phonetic autocorrect at 0% FAR) handling chat variants (chha/cha/xa, hunxa), vibhakti morphology, and English code-switching.'
		},
		{
			badge: 'Shipped · Offline CLDR v48',
			title: 'Offline Nepali Emoji Search (267 Emojis)',
			desc: 'Search emojis completely offline using Devanagari, Romanized Nepali, or English keywords powered by bundled Unicode CLDR v48 annotations - zero network requests required.'
		},
		{
			badge: 'Shipped · Ergonomics',
			title: 'Consistent Height + Layout & Sizing Controls',
			desc: 'Eliminates vertical keyboard jumping when switching across Bakaman, Preeti, Romanized, Unicode Phonetic, Alphabet, and English. Tune Portrait/Landscape height, width, one-handed, floating, and Resize sync under Settings -> Keyboard -> Layout & Sizing.'
		},
		{
			badge: 'Shipped · Speed & Control',
			title: 'Swipe Typing & Smartbar 1-Tap Undo Chip',
			desc: 'Gesture / swipe typing enabled for English and Romanized Nepali (automatically suppressed on Bakaman, Preeti, Unicode Phonetic, and Alphabet), paired with a 1-tap Smartbar Undo chip and Backspace correction undo.'
		},
		{
			badge: 'Shipped · Nepali Utilities',
			title: 'Bikram Sambat, Snippets, Stylish Text & Offline Phrase Lookup',
			desc: '1-tap Bikram Sambat (वि.सं.) date picker, categorized Nepali Quick Snippets, Preeti <-> Unicode tools, Stylish English text converter (with Devanagari pass-through guard), and 146-phrase offline Nepali-English translation.'
		},
		{
			badge: 'Shipped · Privacy Controls',
			title: 'Sensitive-Field Guards & Clear Learned Typing Data',
			desc: 'Respects Android EXTRA_IS_SENSITIVE, password/PIN fields, IME_FLAG_NO_PERSONALIZED_LEARNING, and Incognito mode - plus one-tap reset via Settings -> Typing -> Dictionary -> Clear learned typing data.'
		},
		{
			badge: 'Shipped · Themes & Guide',
			title: '10 Built-In Nepali Themes, 1-Step Onboarding & Graphical Quick Guide',
			desc: 'Includes 6 original Nepali art themes (Everest, Chandra-Surya, Jhanda, Rastriya, Dhaka Topi, Daura) + 4 classic Akshar themes, a 1-step-per-screen bilingual setup wizard with top-right EN | ने app language toggle, and a 9-step spotlight Quick Guide tour.'
		},
		{
			badge: 'Shipped · Expressive Stickers',
			title: 'Animated Nepali Character & Artistic Text Stickers + Selection Actions',
			desc: '24 original Apache-2.0 Viber-style illustrated Nepali character stickers, 116 artistic Devanagari text stickers, custom text-to-sticker generator, automatic animated GIF / static PNG delivery per app, larger 7–8/row emoji grid, and 1-tap Smartbar selection actions (Sticker, Style, Translate, Convert).'
		},
		{
			badge: 'Shipped · Optional Input',
			title: 'Offline Handwriting, Hardware Keyboard Mapping & Voice Typing by Edition',
			desc: '100% offline pure-Kotlin handwriting canvas and physical keyboard mapping for Bakaman, Romanized, Unicode Phonetic & Alphabet. Voice typing is not in the Strict Offline Edition: the Offline Complete and Full Editions recognize Nepali speech on the device (experimental), and only the Full Edition can also use the Android speech service. The microphone opens strictly on an explicit mic tap; no edition has the INTERNET permission.'
		},
		{
			badge: 'Experimental · New in v0.9.0-alpha.1',
			title: 'Neural Romanized Transliteration & Emoji Studio in Every Edition',
			desc: 'Romanized Nepali suggestions come from the rules at once, then from a ranked row with the spellings of the bundled TransliterationLM v8_compact model, run on the device with ONNX Runtime (on by default, no network code). Emoji Studio blends two emoji into one sticker on the phone, with a tab of Nepali blends. Neither has been tested on a physical device by the project yet.'
		}
	];

	const availabilityRows = [
		{
			feature: 'Traditional Bakaman, Preeti mode, Unicode Phonetic, Romanized, Alphabet, English US',
			status: 'Shipped',
			badge: 'badge-forest',
			details: `Available now in ${CURRENT_RELEASE_TAG} (Strict Offline, Offline Complete & Full)`
		},
		{
			feature: 'Compact AKD1 v1 binary lexicon, conservative autocorrect & personal dictionary',
			status: 'Shipped',
			badge: 'badge-forest',
			details: '10.12 MB CI JVM heap, 604 ms cold start, 0% FAR on seed suite'
		},
		{
			feature: 'Offline Nepali Emoji Search (Unicode CLDR v48 keywords)',
			status: 'Shipped',
			badge: 'badge-forest',
			details: '267 emojis searchable offline in Devanagari, Romanized, and English'
		},
		{
			feature: 'Consistent keyboard height & Settings -> Keyboard -> Layout & Sizing',
			status: 'Shipped',
			badge: 'badge-forest',
			details: 'Portrait/Landscape height & width sliders, Resize sync, Floating, One-handed'
		},
		{
			feature: 'Swipe typing (English & Romanized), 1-tap Undo chip, Stylish text, Offline phrase lookup',
			status: 'Shipped',
			badge: 'badge-forest',
			details: 'Strict-offline safe with Devanagari pass-through & password/Incognito guards'
		},
		{
			feature: 'Clear learned typing data (Settings -> Typing -> Dictionary)',
			status: 'Shipped',
			badge: 'badge-forest',
			details: 'One-tap wipe of local learned usage and personal suggestion recency'
		},
		{
			feature: 'Bikram Sambat date utility, Nepali Quick Snippets & Preeti <-> Unicode tools',
			status: 'Shipped',
			badge: 'badge-forest',
			details: 'Built into the Nepali Utilities keyboard panel - 100% offline'
		},
		{
			feature: 'Offline Nepali character stickers, animated GIFs & artistic Devanagari text stickers',
			status: 'Shipped',
			badge: 'badge-forest',
			details: '24 original Apache-2.0 character SVGs + 116 artistic Devanagari text stickers (SIL OFL-1.1 fonts) + custom text-to-sticker + auto GIF/PNG delivery'
		},
		{
			feature: '10 built-in Nepali themes, 9-step Quick Guide tour, 1-step onboarding & EN | ने toggle',
			status: 'Shipped',
			badge: 'badge-forest',
			details: 'Everest, Chandra-Surya, Jhanda, Rastriya, Dhaka Topi, Daura + 4 classic themes; Smartbar selection actions & hardware keyboard Nepali mapping'
		},
		{
			feature: 'On-device Nepali voice typing (bundled Shrota Tiny v9 model)',
			status: 'Experimental',
			badge: 'badge-amber',
			details: 'Offline Complete & Full Editions; microphone only after a tap, audio never saved; not yet tested on a physical device by the project'
		},
		{
			feature: 'Neural Romanized Nepali transliteration (TransliterationLM v8_compact on ONNX Runtime)',
			status: 'Experimental',
			badge: 'badge-amber',
			details: 'All three editions, on by default, on the device with no network code; not yet tested on a physical device by the project'
		},
		{
			feature: 'Emoji Studio: blend two emoji into one sticker, with a tab of Nepali blends',
			status: 'Experimental',
			badge: 'badge-amber',
			details: 'All three editions, drawn on the phone from bundled art; no finished blend is bundled and no service is used'
		},
		{
			feature: 'Ad-free GIF search provider (opt-in Full Edition only)',
			status: 'Planned',
			badge: 'badge-amber',
			details: 'Strictly isolated from Strict Offline Edition (Phase 4)'
		},
		{
			feature: 'Native iOS keyboard extension & companion app',
			status: 'Deferred',
			badge: '',
			details: '0% active focus until Android daily-driver v1.0 maturity (KMP core preserved)'
		}
	];

	const editionRows = [
		{
			capability: 'android.permission.INTERNET',
			offline: 'Absent (CI-verified in merged manifest)',
			complete: 'Absent (CI-verified in merged manifest)',
			full: 'Absent today (reserved only for future opt-in connected tools)'
		},
		{
			capability: 'android.permission.RECORD_AUDIO',
			offline: 'Absent (CI-verified in merged manifest)',
			complete: 'Declared for on-device voice typing only, used after you tap the microphone key',
			full: 'Declared for voice typing only, used after you tap the microphone key'
		},
		{
			capability: 'All 6 Layouts (Bakaman, Preeti, Romanized, Unicode Phonetic, Alphabet, English US)',
			offline: '100% Included Offline',
			complete: '100% Included Offline',
			full: '100% Included Offline'
		},
		{
			capability: 'AKD1 Binary Lexicon, Predictions, Autocorrect, Swipe Typing & 1-Tap Undo Chip',
			offline: '100% Included Offline',
			complete: '100% Included Offline',
			full: '100% Included Offline'
		},
		{
			capability: 'Neural Romanized Nepali Transliteration (experimental, on by default)',
			offline: 'Included: ONNX Runtime and the TransliterationLM v8_compact model run on the device',
			complete: 'Included, same as Strict Offline',
			full: 'Included, same as Strict Offline'
		},
		{
			capability: 'Emoji Studio (experimental)',
			offline: 'Included, drawn on the phone',
			complete: 'Included, drawn on the phone',
			full: 'Included, drawn on the phone'
		},
		{
			capability: 'Offline CLDR Nepali Emoji Search, Stylish Text & 146-Phrase Nepali-English Lookup',
			offline: '100% Included Offline',
			complete: '100% Included Offline',
			full: '100% Included Offline'
		},
		{
			capability: 'Consistent Height, Layout & Sizing Controls, Clear Learned Typing Data, Bikram Sambat & Snippets',
			offline: '100% Included Offline',
			complete: '100% Included Offline',
			full: '100% Included Offline'
		},
		{
			capability: 'Offline Handwriting Canvas',
			offline: 'Pure on-device Kotlin canvas (zero proprietary SDK)',
			complete: 'Pure on-device Kotlin canvas (zero proprietary SDK)',
			full: 'Pure on-device Kotlin canvas (zero proprietary SDK)'
		},
		{
			capability: 'On-Device Nepali Voice Typing (experimental; bundled Shrota Tiny v9 model)',
			offline: 'Not included: no speech model, and the app cannot open the microphone',
			complete: 'Included; recognized on the phone, audio never saved',
			full: 'Included; recognized on the phone, audio never saved'
		},
		{
			capability: 'Voice Typing Through the Android Speech Service (English, and Nepali by choice)',
			offline: 'Not included',
			complete: 'Not included',
			full: 'Optional; the speech service is a separate app with its own privacy terms'
		},
		{
			capability: 'Proprietary SDKs / Ads / Trackers / Silent Telemetry',
			offline: 'Zero (strictly forbidden)',
			complete: 'Zero ads · Zero trackers · Zero keystroke telemetry',
			full: 'Zero ads · Zero trackers · Zero keystroke telemetry'
		},
		{
			capability: 'Where to Get It',
			offline: 'GitHub Releases · Akshar F-Droid repo',
			complete: 'GitHub Releases · Google Play Closed Testing (from v0.9.0-alpha.1)',
			full: 'GitHub Releases'
		}
	];
</script>

<svelte:head>
	<title>Features · Akshar (अक्षर)</title>
</svelte:head>

<section class="page-header">
	<div class="container">
		<span class="eyebrow">
			{pickText(
				prefs.locale,
				`Capabilities, Screenshots & Editions · ${CURRENT_RELEASE_TAG}`,
				`सुविधा, वास्तविक स्क्रिनसट र संस्करणहरू · ${CURRENT_RELEASE_TAG}`
			)}
		</span>
		<h1>
			{pickText(prefs.locale, 'Designed for real Nepali typing', 'वास्तविक नेपाली टाइपिङका लागि निर्मित')}
		</h1>
		<p class="lead">
			{pickText(
				prefs.locale,
				'From Traditional Bakaman and Preeti journalists to Direct Unicode Phonetic and smart bilingual Romanized Nepali messaging, Akshar treats Devanagari as a first-class script - backed by real Android builds you can verify today.',
				'परम्परागत बकमान र प्रीति प्रयोगकर्तादेखि प्रत्यक्ष युनिकोड ध्वन्यात्मक र स्मार्ट रोमनाइज्ड नेपाली सन्देशसम्म, अक्षरले देवनागरीलाई प्रथम श्रेणीको लिपिका रूपमा निर्माण गरेको छ।'
			)}
		</p>
	</div>
</section>

<section class="container stack-lg">
	<ScreenshotGallery />

	<NepaliLayoutComparison showTryLinks={true} />

	<div id="unicode-phonetic-preview" class="stack-md">
		<NepaliUnicodePhoneticPreview showPlaygroundLink={true} />
	</div>

	<div class="stack-md">
		<div>
			<h2>{pickText(prefs.locale, 'Shipped Capabilities', 'उपलब्ध मुख्य क्षमताहरू')}</h2>
			<p>
				{pickText(
					prefs.locale,
					`Everything below is shipped and verifiable in ${CURRENT_RELEASE_TAG} across Akshar offline Devanagari composition, layout ergonomics, and privacy controls.`,
					`तल उल्लेखित सबै सुविधाहरू ${CURRENT_RELEASE_TAG} मा उपलब्ध छन् र अफलाइन देवनागरी संयोजन तथा गोपनीयता सुरक्षासहित काम गर्छन्।`
				)}
			</p>
		</div>

		<div class="grid-3">
			{#each featureCards as card (card.title)}
				<article class="card stack-sm">
					<span class="badge badge-forest" style="align-self: flex-start;">{card.badge}</span>
					<h3>{card.title}</h3>
					<p style="margin: 0; font-size: 0.93rem;">{card.desc}</p>
				</article>
			{/each}
		</div>
	</div>

	<div class="stack-md">
		<div>
			<h2>
				{pickText(
					prefs.locale,
					'Honest Feature Availability: Shipped vs. Planned',
					'इमान्दार सुविधा स्थिति: उपलब्ध बनाम योजनाबद्ध'
				)}
			</h2>
			<p>
				{pickText(
					prefs.locale,
					'We clearly distinguish capabilities shipped in current Android builds from features still on the roadmap.',
					'हामी हालको एन्ड्रोइड बिल्डमा उपलब्ध भइसकेका सुविधा र अझै योजनामा रहेका सुविधालाई स्पष्ट रूपमा अलग देखाउँछौं।'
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
	</div>

	<div class="stack-md">
		<div>
			<h2>
				{pickText(
					prefs.locale,
					'Strict Offline, Offline Complete & Full Editions',
					'पूर्ण अफलाइन, Offline Complete र पूर्ण संस्करणको तुलना'
				)}
			</h2>
			<p>
				{pickText(
					prefs.locale,
					'Three Android builds from one open-source codebase, none with the INTERNET permission: Strict Offline has no microphone access at all, Offline Complete adds Nepali voice typing recognized on the phone, and Full adds voice typing through the Android speech service.',
					'एउटै खुला-स्रोत कोडबेसबाट तीन एन्ड्रोइड बिल्ड, कुनैमा पनि INTERNET अनुमति छैन: पूर्ण अफलाइनमा माइक्रोफोनको पहुँच नै छैन, Offline Complete मा फोनमै हुने नेपाली भ्वाइस टाइपिङ थपिएको छ, र पूर्ण संस्करणमा Android को स्पिच सेवाबाट हुने भ्वाइस टाइपिङ पनि छ।'
				)}
			</p>
		</div>

		<div class="table-wrap">
			<table>
				<thead>
					<tr>
						<th>{pickText(prefs.locale, 'Capability', 'सुविधा')}</th>
						<th>{pickText(prefs.locale, 'Strict Offline Edition', 'पूर्ण अफलाइन संस्करण')}</th>
						<th>{pickText(prefs.locale, 'Offline Complete Edition', 'Offline Complete संस्करण')}</th>
						<th>{pickText(prefs.locale, 'Full Edition', 'पूर्ण संस्करण')}</th>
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
	</div>

	<div class="row-wrap">
		<a href="/download" class="btn btn-primary">
			{pickText(prefs.locale, `Download ${CURRENT_RELEASE_TAG} APKs`, `${CURRENT_RELEASE_TAG} APK डाउनलोड गर्नुहोस्`)}
		</a>
		<a href="/playground" class="btn btn-secondary">
			{pickText(prefs.locale, 'Open Interactive Playground', 'प्रत्यक्ष प्रयोगशाला खोल्नुहोस्')}
		</a>
		<a href="/privacy" class="btn btn-ghost">
			{pickText(prefs.locale, 'Read Privacy Guarantees', 'गोपनीयता प्रतिबद्धता पढ्नुहोस्')}
		</a>
	</div>
</section>
