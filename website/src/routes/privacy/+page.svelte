<script lang="ts">
	import type { PageData } from './$types';
	import { pickText } from '$lib/i18n';
	import { usePreferences } from '$lib/preferences.svelte';
	import { CURRENT_RELEASE_TAG, githubBlobUrl } from '$lib/releases';

	interface Props {
		data: PageData;
	}

	let { data }: Props = $props();
	const prefs = usePreferences();

	const sixPointConsent = $derived([
		pickText(prefs.locale, 'Explicitly disabled by default, with zero background or silent collection.', 'सुरुदेखि नै बन्द रहन्छ; कुनै पृष्ठभूमि वा गोप्य संकलन हुँदैन।'),
		pickText(prefs.locale, 'Excluded from editions without internet permission.', 'इन्टरनेट अनुमति नभएका संस्करणमा पूर्णतः बाहिर राखिन्छ।'),
		pickText(prefs.locale, 'You review the exact word or pair before deciding to share.', 'साझा गर्नुअघि ठ्याक्कै कुन शब्द वा जोडी पठाउने तपाईं आफैँ हेर्नुहुन्छ।'),
		pickText(prefs.locale, 'Explicit CC0-1.0 public-domain license notice shown beforehand.', 'पठाउनुअघि स्पष्ट CC0-1.0 सार्वजनिक स्वामित्व सूचना देखाइन्छ।'),
		pickText(prefs.locale, 'Automatic exclusion of passwords, PINs, OTPs, emails, phone numbers, and Incognito sessions.', 'पासवर्ड, PIN, OTP, इमेल, फोन नम्बर र Incognito सत्र स्वतः हटाइन्छ।'),
		pickText(prefs.locale, 'One-tap opt-out and local deletion at any time with zero penalty.', 'कुनै पनि बेला एक ट्यापमै बन्द वा स्थानीय मेटाउने सुविधा।')
	]);
</script>

<svelte:head>
	<title>{pickText(prefs.locale, 'Privacy Policy: Akshar', 'गोपनीयता नीति: अक्षर')}</title>
	<meta
		name="description"
		content={pickText(
			prefs.locale,
			'Akshar Privacy Policy: Android zero-internet architecture, browser local-only typing, explicit-submission Language Lab, separate Voice Lab consent, and Cloudflare edge metadata.',
			'अक्षर गोपनीयता नीति: एन्ड्रोइड शून्य-इन्टरनेट वास्तुकला, ब्राउजरमै सीमित टाइपिङ, स्पष्ट सहमतिमा मात्र भाषा ल्याब, अलग स्वर प्रयोगशाला सहमति र Cloudflare मेटाडेटा जानकारी।'
		)}
	/>
</svelte:head>

<section class="page-header">
	<div class="container">
		<h1>{pickText(prefs.locale, 'Privacy Policy', 'गोपनीयता नीति')}</h1>
		<p class="lead">
			{pickText(
				prefs.locale,
				'A keyboard sees everything you write. Akshar enforces privacy through architecture and permissions, not promises alone.',
				'किबोर्डले तपाईंले लेख्ने हरेक कुरा देख्छ। अक्षरले गोपनीयतालाई केवल वाचामार्फत होइन, वास्तुकला र अनुमति सीमाले सुरक्षित गर्छ।'
			)}
		</p>
	</div>
</section>

<div class="container stack-xl privacy-body">
	<div class="callout callout-forest">
		<strong>{pickText(prefs.locale, 'Core guarantee:', 'मूल प्रतिबद्धता:')}</strong>
		{pickText(
			prefs.locale,
			' Akshar Keyboard never collects, logs, or uploads keystrokes, passwords, OTPs, clipboard history, or personal dictionaries. There are zero advertising SDKs, zero analytics trackers, and zero accounts required to type.',
			' अक्षर किबोर्डले तपाईंको किस्ट्रोक, पासवर्ड, OTP, क्लिपबोर्ड इतिहास वा व्यक्तिगत शब्दकोश कहिल्यै संकलन, लग वा अपलोड गर्दैन। विज्ञापन SDK, ट्र्याकर र खाता अनिवार्य छैन।'
		)}
	</div>

	<section class="card stack-sm" aria-labelledby="editions-privacy-heading">
		<h2 id="editions-privacy-heading" style="margin: 0;">
			{pickText(
				prefs.locale,
				'Android zero-internet architecture',
				'एन्ड्रोइड शून्य-इन्टरनेट वास्तुकला'
			)}
		</h2>
		<p class="card-copy">
			{pickText(
				prefs.locale,
				`Akshar builds three editions from one codebase: Strict Offline, Offline Complete, and Full. None declares android.permission.INTERNET in its merged Android manifest (verified automatically in CI), so the Android operating system blocks network sockets at the OS level. In ${CURRENT_RELEASE_TAG}, Google Play Closed Testing ships Offline Complete, while the Akshar F-Droid repo ships Strict Offline.`,
				`एउटै कोडबेसबाट तीन संस्करण बन्छन्: पूर्ण अफलाइन, Offline Complete र पूर्ण। कुनैमा पनि android.permission.INTERNET अनुमति छैन (CI मा स्वचालित जाँच), त्यसैले एन्ड्रोइड प्रणालीले नै नेटवर्क पहुँच रोक्छ। ${CURRENT_RELEASE_TAG} मा गुगल प्ले क्लोज्ड टेस्टिङमा Offline Complete र अक्षर F-Droid रिपोजिटरीमा पूर्ण अफलाइन संस्करण उपलब्ध छ।`
			)}
		</p>
	</section>

	<div class="grid-2">
		<section class="card stack-sm">
			<h2 style="margin: 0; font-size: var(--type-h3);">
				{pickText(prefs.locale, 'Strict Offline Edition', 'पूर्ण अफलाइन संस्करण')}
			</h2>
			<p class="card-copy">
				{pickText(
					prefs.locale,
					'Declares neither INTERNET nor RECORD_AUDIO. No speech model is bundled and the microphone cannot be opened. All layouts, dictionary predictions, Emoji Studio, and the bundled on-device transliteration model (ONNX Runtime, no network code) operate locally.',
					'INTERNET र RECORD_AUDIO दुवै अनुमति छैनन्। बोली चिन्ने मोडेल छैन र माइक्रोफोन खुल्न सक्दैन। सबै लेआउट, शब्दकोश, इमोजी स्टुडियो र फोनमै चल्ने रूपान्तरण मोडेल पूर्णतः स्थानीय रूपमा चल्छन्।'
				)}
			</p>
		</section>

		<section class="card stack-sm">
			<h2 style="margin: 0; font-size: var(--type-h3);">
				{pickText(prefs.locale, 'Offline Complete Edition', 'Offline Complete संस्करण')}
			</h2>
			<p class="card-copy">
				{pickText(
					prefs.locale,
					'Adds experimental on-device Nepali and English voice typing: bundled Shrota ASR for all Nepali layouts (including Romanized) and Android’s built-in on-device speech recognizer (Android 12+) for English layouts. Declares RECORD_AUDIO and never INTERNET, and never silently falls back to cloud speech. The microphone opens only after you tap the mic key, audio is never saved, and voice typing is disabled in password, PIN, OTP, and payment fields.',
					'प्रयोगात्मक फोनमै नेपाली र अङ्ग्रेजी भ्वाइस टाइपिङ थप्छ: रोमनाइज्डसहित सबै नेपाली लेआउटमा सँगै आउने Shrota मोडेल र अङ्ग्रेजी लेआउटमा Android को अन-डिभाइस स्पिच सेवा (Android 12+)। RECORD_AUDIO अनुमति छ, INTERNET कहिल्यै छैन, र क्लाउड स्पिचमा कहिल्यै आफैँ जाँदैन। माइक्रोफोन ट्यापमा मात्र खुल्छ, आवाज बचत हुँदैन र पासवर्ड, PIN, OTP तथा भुक्तानी फिल्डमा चल्दैन।'
				)}
			</p>
		</section>
	</div>

	<div class="grid-2">
		<section class="card stack-sm">
			<h2 style="margin: 0; font-size: var(--type-h3);">
				{pickText(prefs.locale, 'Full Edition speech boundary', 'पूर्ण संस्करण स्पिच सीमा')}
			</h2>
			<p class="card-copy">
				{pickText(
					prefs.locale,
					'Includes both on-device engines plus optional Android system speech fallback (and optional Android speech for Nepali). Akshar prefers the on-device recognizer first; if unavailable, the device’s default speech service operates under its own privacy terms only after an explicit one-time notice.',
					'दुवै अन-डिभाइस इन्जिनका साथै ऐच्छिक Android प्रणाली स्पिच विकल्प थप्छ। अक्षरले पहिले अफलाइन सेवालाई प्राथमिकता दिन्छ; उपलब्ध नभएमा मात्र एकपटक स्पष्ट सूचना स्वीकार गरेपछि प्रणाली स्पिच सेवा आफ्नै नीतिअनुसार चल्न सक्छ।'
				)}
			</p>
		</section>

		<section class="card stack-sm">
			<h2 style="margin: 0; font-size: var(--type-h3);">
				{pickText(prefs.locale, 'On-device neural transliteration', 'फोनमै चल्ने न्युरल रूपान्तरण')}
			</h2>
			<p class="card-copy">
				{pickText(
					prefs.locale,
					'The bundled transliteration model has no network code and never runs in password fields. In Incognito sessions or no-personalized-learning fields, nothing is cached, learned, or logged. You can turn it off in Settings, Typing, Neural transliteration. In ordinary fields the keyboard remembers the suggestions you pick, in one private file on your phone that is never uploaded or backed up; Settings, User dictionaries turns this off or clears it.',
					'यसमा नेटवर्क कोड छैन र पासवर्ड फिल्डमा कहिल्यै चल्दैन। Incognito वा सिकाइ निषेध गरिएका फिल्डमा केही पनि बचत वा लग हुँदैन। Settings, Typing, Neural transliteration बाट बन्द गर्न सकिन्छ। सामान्य फिल्डमा तपाईंले छानेका सुझाव फोनभित्रको एउटा निजी फाइलमा सम्झिन्छ, जुन कहिल्यै अपलोड वा ब्याकअप हुँदैन; Settings, User dictionaries बाट बन्द गर्न वा मेटाउन सकिन्छ।'
				)}
			</p>
		</section>
	</div>

	<section class="card stack-sm" aria-labelledby="web-privacy-heading">
		<h2 id="web-privacy-heading" style="margin: 0;">
			{pickText(
				prefs.locale,
				'Website, browser-local typing, and Language Lab',
				'वेबसाइट, ब्राउजरमै सीमित टाइपिङ र भाषा ल्याब'
			)}
		</h2>
		<ul class="clean-list">
			<li>
				<strong>{pickText(prefs.locale, 'Browser local-only typing:', 'ब्राउजरमै सीमित टाइपिङ:')}</strong>
				{pickText(
					prefs.locale,
					' Typing on /, /keyboard, /transliteration, and /playground runs 100% locally in your browser. Zero typed text is sent to our servers or placed into URL query parameters.',
					' /, /keyboard, /transliteration र /playground मा टाइप गरिएको पाठ १००% ब्राउजरभित्रै रहन्छ। कुनै अक्षर सर्भरमा पठाइँदैन वा URL मा राखिँदैन।'
				)}
			</li>
			<li>
				<strong>{pickText(prefs.locale, 'Smart Phrases:', 'स्मार्ट वाक्यांश:')}</strong>
				{pickText(
					prefs.locale,
					' Phrases you save on the web keyboard stay in this browser and are never sent to our servers. Delete them with X in the Smart Phrase panel, or by clearing this site’s browser data. Do not save private phrases on a shared computer.',
					' वेब किबोर्डमा सुरक्षित गरेका वाक्यांश यही ब्राउजरमा मात्र रहन्छन् र हाम्रो सर्भरमा कहिल्यै पठाइँदैनन्। स्मार्ट वाक्यांश प्यानलको X थिचेर वा यस साइटको ब्राउजर डेटा मेटाएर हटाउन सकिन्छ। साझा कम्प्युटरमा निजी वाक्यांश नराख्नुहोस्।'
				)}
			</li>
			<li>
				<strong>{pickText(prefs.locale, 'Functional cookies only:', 'कार्यात्मक कुकी मात्र:')}</strong>
				{pickText(
					prefs.locale,
					' Zero third-party analytics or ad pixels. Language and theme choices use two first-party cookies (akshar_lang and akshar_theme).',
					' तेस्रो पक्षीय एनालिटिक्स वा विज्ञापन कुकी छैनन्। भाषा र थिमका लागि केवल akshar_lang र akshar_theme कुकी प्रयोग हुन्छ।'
				)}
			</li>
			<li>
				<strong>{pickText(prefs.locale, 'Explicit-submission-only Language Lab:', 'स्पष्ट सहमतिमा मात्र भाषा ल्याब:')}</strong>
				{pickText(
					prefs.locale,
					' Text entries are sent only when you tick the CC0-1.0 box and click submit. Automated PII filters reject emails, phone numbers, card numbers, and tokens.',
					' तपाईंले CC0-1.0 बाकस चिन्ह लगाएर पठाउनुभए मात्र पाठ योगदान सर्भरमा पुग्छ। स्वचालित PII फिल्टरले इमेल, फोन नम्बर, कार्ड नम्बर र टोकन रोक्छ।'
				)}
			</li>
			<li>
				<strong>{pickText(prefs.locale, 'Word Review auditability:', 'शब्द समीक्षा अभिलेख:')}</strong>
				{pickText(
					prefs.locale,
					' Reviewer votes use a salted HMAC fingerprint to allow one vote per reviewer per round. Answers are append-only for audit integrity; public exports contain counts only, never fingerprints.',
					' प्रति समीक्षक एक मत सुनिश्चित गर्न साल्ट गरिएको HMAC फिंगरप्रिन्ट प्रयोग हुन्छ। अभिलेख अपरिवर्तनीय हुन्छ र सार्वजनिक निकासीमा गणना मात्र राखिन्छ।'
				)}
			</li>
			<li>
				<strong>{pickText(prefs.locale, 'Cloudflare edge metadata:', 'Cloudflare एज मेटाडेटा:')}</strong>
				{pickText(
					prefs.locale,
					' projectakshar.org is routed through Cloudflare Tunnel and Turnstile (on Lab submission forms). Standard edge request metadata (such as IP address, TLS, and user-agent headers) passes through Cloudflare for routing, abuse protection, and rate limiting. Raw IPs are never included in public datasets.',
					' projectakshar.org Cloudflare Tunnel र (ल्याब फाराममा) Turnstile मार्फत सञ्चालन हुन्छ। राउटिङ, स्पाम रोकथाम र सीमा नियन्त्रणका लागि IP र user-agent जस्ता मानक एज मेटाडेटा Cloudflare बाट गुज्रिन्छन्, तर सार्वजनिक तथ्याङ्कमा कहिल्यै राखिँदैनन्।'
				)}
			</li>
		</ul>
	</section>

	<section class="card stack-sm" aria-labelledby="voice-privacy-heading">
		<h2 id="voice-privacy-heading" style="margin: 0;">
			{pickText(
				prefs.locale,
				'Voice Lab consent, deletion, and withdrawal limits',
				'स्वर प्रयोगशाला सहमति, मेटाउने अधिकार र फिर्ता सीमा'
			)}
		</h2>
		<p class="card-copy">
			{pickText(
				prefs.locale,
				'Voice Lab participation is optional, restricted to adults aged 18+, and governed by its own consent, given with one tick that covers age, checking by people and software, storage and training. It does not cover publishing a recording or showing a name. Recordings are kept strictly separate from CC0 text datasets.',
				'स्वर प्रयोगशाला सहभागिता पूर्णतः ऐच्छिक र १८ वर्षमाथिका वयस्कका लागि मात्र खुला छ। यसका लागि छुट्टै सहमति लिइन्छ: एउटै चिह्नले उमेर, मानिस र सफ्टवेयरबाट जाँच, भण्डारण र प्रशिक्षण समेट्छ। रेकर्डिङ सार्वजनिक गर्ने वा नाम देखाउने कुरा यसमा पर्दैन। रेकर्डिङहरू CC0 पाठबाट अलग राखिन्छन्।'
			)}
		</p>
		<p class="card-copy">
			{pickText(
				prefs.locale,
				'When Voice Lab collection accounts are live, you can delete stored recordings and withdraw future training, public release, or attribution permissions. Already-published immutable dataset snapshots or models trained before withdrawal cannot always be retroactively rewritten.',
				'स्वर प्रयोगशाला खाता सक्रिय हुँदा तपाईं भण्डारित रेकर्डिङ मेटाउन र भविष्यको प्रशिक्षण, प्रकाशन वा श्रेय सहमति फिर्ता लिन सक्नुहुन्छ। फिर्ता लिनुअघि नै प्रकाशित भइसकेका स्थिर स्न्यापसट वा संकलित मोडेलबाट पूर्वप्रभावी रूपमा हटाउन सम्भव नहुन सक्छ।'
			)}
		</p>
	</section>

	<section class="card stack-sm" aria-labelledby="six-point-heading">
		<h2 id="six-point-heading" style="margin: 0;">
			{pickText(
				prefs.locale,
				'Six-point consent gate for any future in-app contribution',
				'भविष्यको कुनै पनि इन-एप योगदानका ६ सहमति सर्त'
			)}
		</h2>
		<ol class="clean-list">
			{#each sixPointConsent as rule (rule)}
				<li>{rule}</li>
			{/each}
		</ol>
		<div class="row-wrap action-row">
			<a
				href={githubBlobUrl(data.siteConfig.githubRepoUrl, 'PRIVACY.md')}
				target="_blank"
				rel="noopener noreferrer"
				class="btn btn-sm btn-outline"
			>
				PRIVACY.md
			</a>
			<a href="/terms" class="btn btn-sm btn-ghost">
				{pickText(prefs.locale, 'Terms of Use', 'प्रयोगका सर्तहरू')}
			</a>
			<a href="/security" class="btn btn-sm btn-ghost">
				{pickText(prefs.locale, 'Security policy', 'सुरक्षा नीति')}
			</a>
		</div>
	</section>
</div>

<style>
	.privacy-body {
		padding-bottom: 4rem;
	}

	.stack-xl {
		display: flex;
		flex-direction: column;
		gap: 2.25rem;
	}

	.card-copy {
		margin: 0;
		font-size: 0.95rem;
		line-height: 1.7;
		color: var(--ink-secondary);
	}

	.clean-list {
		margin: 0;
		padding-left: 1.25rem;
		display: flex;
		flex-direction: column;
		gap: 0.5rem;
		color: var(--ink-secondary);
		font-size: 0.94rem;
	}

	.action-row {
		padding-top: 0.4rem;
	}
</style>
