<script lang="ts">
	import type { PageData } from './$types';
	import { pickText } from '$lib/i18n';
	import { usePreferences } from '$lib/preferences.svelte';
	import { CURRENT_RELEASE_TAG, githubBlobUrl, releasePageUrl } from '$lib/releases';

	interface Props {
		data: PageData;
	}

	let { data }: Props = $props();
	const prefs = usePreferences();
</script>

<svelte:head>
	<title>{pickText(prefs.locale, 'Changelog: Akshar', 'परिवर्तन सूची: अक्षर')}</title>
	<meta
		name="description"
		content={pickText(
			prefs.locale,
			'Release history for Project Akshar synchronized with CHANGELOG.md and official GitHub Releases.',
			'CHANGELOG.md र आधिकारिक GitHub Releases सँग समन्वयित प्रोजेक्ट अक्षरको संस्करण इतिहास।'
		)}
	/>
</svelte:head>

<section class="page-header">
	<div class="container">
		<h1>{pickText(prefs.locale, 'Changelog', 'परिवर्तन सूची')}</h1>
		<p class="lead">
			{pickText(
				prefs.locale,
				'Synchronized with CHANGELOG.md and official GitHub Releases. Every release entry distinguishes shipped functionality from experimental work and historical lexicon snapshots.',
				'CHANGELOG.md र आधिकारिक GitHub Releases सँग समन्वयित। हरेक संस्करणमा उपलब्ध सुविधा, प्रयोगात्मक परीक्षण र तत्कालीन शब्दकोश तथ्याङ्क स्पष्ट रूपमा राखिएको छ।'
			)}
		</p>
		<div class="row-wrap page-header-actions">
			<a href="/releases" class="btn btn-primary">
				{pickText(prefs.locale, 'Current release hub', 'हालको संस्करण केन्द्र')}
			</a>
			<a
				href={githubBlobUrl(data.siteConfig.githubRepoUrl, 'CHANGELOG.md')}
				target="_blank"
				rel="noopener noreferrer"
				class="btn btn-tonal"
			>
				CHANGELOG.md
			</a>
		</div>
	</div>
</section>

<section class="container stack-xl page-body">
	<article class="card latest-release stack-sm">
		<div class="row-between release-head">
			<h2 class="release-title">
				{CURRENT_RELEASE_TAG}: Smart Phrase, New Themes &amp; Better Typing
			</h2>
			<div class="row-wrap">
				<span class="badge badge-forest">{pickText(prefs.locale, 'Latest pre-release', 'नयाँ पूर्व-रिलिज')}</span>
				<a
					href={releasePageUrl(data.siteConfig.githubRepoUrl)}
					target="_blank"
					rel="noopener noreferrer"
					class="btn btn-sm btn-tonal"
				>
					{pickText(prefs.locale, 'GitHub Release', 'GitHub रिलिज')}
				</a>
			</div>
		</div>
		<ul class="clean-list">
			<li><strong>Smart Phrase</strong> (<code>versionCode 16</code>): save text you type often with a short shortcut, then tap to insert it.</li>
			<li><strong>14 new theme pairs</strong> that follow light and dark mode, and themes from your own photo.</li>
			<li><strong>Typing forgives missing letters:</strong> <code>namte</code> gives नमस्ते. Next-word suggestions are right more often.</li>
			<li><strong>Voice typing uses the sentence</strong> to choose words and repair misheard ones, on the phone.</li>
			<li><strong>TalkBack labels</strong> in English and Nepali, and a Burmese keyboard.</li>
			<li>Checked with automated tests. The project has not tested it on a physical phone yet.</li>
		</ul>
	</article>

	<div class="tonal-list">
	<article class="tonal-item stack-sm">
		<div class="row-between release-head">
			<h2 class="release-title">
				v0.9.0-alpha.5: Names, Dates &amp; a New Top Bar
			</h2>
			<span class="badge">{pickText(prefs.locale, 'Published pre-release', 'प्रकाशित पूर्व-रिलिज')}</span>
		</div>
		<ul class="clean-list">
			<li><strong>Names and brands stay as you type them</strong> (<code>versionCode 14</code>): <code>eSewa</code>, <code>connectIPS</code>, <code>YouTube</code> and 73,448 mixed-case names in all.</li>
			<li><strong>31,127 more Nepali words</strong>, and Roman spellings that do not follow the sound: <code>messi</code> gives मेस्सी.</li>
			<li><strong>Today's date as a suggestion:</strong> type <code>today</code>, <code>date</code>, <code>miti</code>, <code>aaja</code> or <code>gate</code>. The website keyboard offers it in Romanized Nepali.</li>
			<li><strong>New top bar and emoji key:</strong> calendar, stickers, text editing and clipboard on the bar, and emoji on the bottom row.</li>
			<li>Checked with automated tests, and the website keyboard in a browser. The project has not tested it on a physical phone yet.</li>
		</ul>
	</article>

	<article class="tonal-item stack-sm">
		<div class="row-between release-head">
			<h2 class="release-title">
				v0.9.0-alpha.4: Romanized Typing Fixes, Learned Choices &amp; Poppins
			</h2>
			<span class="badge">{pickText(prefs.locale, 'Published pre-release', 'प्रकाशित पूर्व-रिलिज')}</span>
		</div>
		<ul class="clean-list">
			<li><strong>Romanized typing no longer depends on capital letters</strong> (<code>versionCode 13</code>), in the app and on this website.</li>
			<li><strong>Deleting and retyping part of a word works:</strong> Space no longer leaves Roman letters or converts only the end of the word.</li>
			<li><strong>The Android keyboard follows the word you choose:</strong> three picks of the same suggestion put it first, and it stays first after a restart. Choices are saved only on the phone; Settings, User dictionaries turns this off or clears it.</li>
			<li><strong>Poppins</strong> is the new typeface of the app, the keys and this website.</li>
			<li>Checked with automated tests and simulated text editors. The project has not tested it on a physical phone yet.</li>
		</ul>
	</article>

	<article class="tonal-item stack-sm">
		<div class="row-between release-head">
			<h2 class="release-title">
				v0.9.0-alpha.3: Genuine Material 3 Expressive Redesign, Android Typing-Path Stall Fix &amp; Language Lab Pipeline
			</h2>
			<span class="badge">{pickText(prefs.locale, 'Published pre-release', 'प्रकाशित पूर्व-रिलिज')}</span>
		</div>
		<ul class="clean-list">
			<li><strong>Genuine Material 3 Expressive across Android &amp; <code>projectakshar.org</code></strong> (<code>versionCode 12</code>, <code>compose-bom:2026.12.00</code> / <code>material3:1.5.0</code>, <code>compileSdk 37.1</code>): migrated Android app &amp; IME themes to <code>MaterialExpressiveTheme</code>, <code>MotionScheme.expressive()</code> + <code>ReducedMotionScheme</code>, <code>SPEC_2025</code> dynamic colors anchored to Akshar Parchment &amp; Himalayan Night brand seeds, 30 typography styles, connected button groups, split buttons, floating toolbars, and morphing loading indicators with <code>0 ms</code> animation blocking on keystrokes.</li>
			<li><strong>Android typing-path mutex &amp; <code>runBlocking</code> stall fix:</strong> removed global <code>NlpManager.providers</code> mutex blocking during startup/layout dictionary preloading and eliminated 14 main-thread <code>runBlocking</code> calls across <code>AbstractEditorInstance</code>, <code>EditorInstance</code>, and <code>NlpManager</code>.</li>
			<li><strong>Preserved features &amp; cleanup:</strong> keeps compact default-off keypress popup, distinct Bakaman vs. Preeti Half-Shift layouts, Offline Complete on-device Nepali + English voice typing (zero <code>INTERNET</code>), all 16 static + 6 dynamic + custom <code>.flex</code> themes, dead-code removal, and reproducible-build SDK 37.1 support.</li>
			<li><strong>Website Language Lab &amp; Dataset pipelines:</strong> added Playground voice collection, automated audio validation, blind community verification, and speaker-disjoint exports alongside the Roman–Nepali dataset pipeline and Mode J community verification.</li>
		</ul>
	</article>

	<article class="tonal-item stack-sm">
		<div class="row-between release-head">
			<h2 class="release-title">
				v0.9.0-alpha.2: On-Device English Voice Typing for Offline Complete, Authentic Preeti Half-Shift, Typing Performance, and M3 Expressive Polish
			</h2>
			<span class="badge">{pickText(prefs.locale, 'Published pre-release', 'प्रकाशित पूर्व-रिलिज')}</span>
		</div>
		<ul class="clean-list">
			<li><strong>Offline Complete (Google Play &amp; GitHub) now supports both Nepali and English on-device voice typing</strong> (<code>versionCode 11</code>): all Nepali layouts (including Romanized Nepali) automatically use Akshar's bundled Shrota ASR model, while English layouts automatically use Android's built-in on-device speech recognizer (Android 12+). Zero <code>INTERNET</code> permission and zero silent fallback to cloud speech; if offline English is unavailable, Akshar explains how to enable or install it.</li>
			<li><strong>Authentic Preeti Half-Shift keyboard layout</strong> (<code>nepali_bakaman_preeti</code>): separated cleanly from Traditional Bakaman with direct Shift half-consonants, Reph/Paden/Halant composition, dedicated <code>ne-preeti</code> Alt-code conjunct popups, physical keyboard CapsLock parity, and website keyboard parity.</li>
			<li><strong>Typing pipeline performance &amp; UI polish:</strong> single-pass neural encoding, zero-allocation edit-distance hot paths, smoother Android UI-thread input dispatch, compact default-off keypress popup, and Material 3 Expressive updates.</li>
			<li><strong>Website Language Lab &amp; Voice Lab UX:</strong> streamlined 1-click <code>/moderate</code> queue, Stop-to-auto-send on <code>/voice</code>, session-scoped consent across lab forms, and built-in offline Romanized and Preeti typing helpers.</li>
		</ul>
	</article>

	<article class="tonal-item stack-sm">
		<div class="row-between release-head">
			<h2 class="release-title">
				v0.9.0-alpha.1: Three Editions, On-Device Nepali Voice Typing, Neural Transliteration, Emoji Studio, and a Dictionary From Open Sources
			</h2>
			<span class="badge">{pickText(prefs.locale, 'Published pre-release', 'प्रकाशित पूर्व-रिलिज')}</span>
		</div>
		<ul class="clean-list">
			<li><strong>Not yet tested on a phone by the project.</strong> Everything in this release (<code>versionCode 10</code>) was built and checked by automated tests; nothing in it has been tested on a physical Android device by the project. Voice typing, neural transliteration, and Emoji Studio are <strong>experimental</strong>.</li>
			<li>Akshar now comes in <strong>three editions</strong>, none with the <code>INTERNET</code> permission: <strong>Strict Offline</strong> (no microphone), <strong>Offline Complete</strong> (new: adds on-device Nepali voice typing; the Google Play edition from this release), and <strong>Full</strong> (adds voice typing through Android's speech service). The APK names changed to <code>-offline.apk</code>, <code>-offline-complete.apk</code>, and <code>-full.apk</code>.</li>
			<li>Added <strong>on-device Nepali voice typing</strong> (Offline Complete and Full): tap the microphone key and speak; the bundled Shrota Tiny v9 model recognizes speech on the phone and a rule-based stage writes it as standard Nepali. The microphone opens only after your tap, audio is never saved, and voice typing is refused in password and payment fields.</li>
			<li>Added <strong>neural Romanized Nepali transliteration</strong> in all three editions, on by default: the rule-based suggestions appear at once, then a ranked row with the spellings of the bundled TransliterationLM <code>v8_compact</code> model. It runs on the device with no network code. The Strict Offline Edition therefore now contains an inference runtime (ONNX Runtime) and this model, and still no speech model and no microphone access.</li>
			<li>Added <strong>Emoji Studio</strong> in all three editions: a third tab in the emoji panel blends two emoji into one sticker on the phone, with recents, favourites, search in English and Nepali, and a tab of Nepali blends. No finished blend is bundled and no service is used.</li>
			<li>Rebuilt the <strong>Nepali dictionary from open sources only</strong>: word lists without a data licence were removed, so it now holds 165,474 entries (the previous release held 193,423 with those lists). Every part keeps the licence of its source; no single licence is claimed for the whole.</li>
			<li>Typing details: the Romanized full stop key types <strong>।</strong>, a number word offers its digits, <code>हरु</code> is accepted while <code>हरू</code> is preferred, and the Nepali calendar has a year picker.</li>
		</ul>
	</article>

	<article class="tonal-item stack-sm">
		<div class="row-between release-head">
			<h2 class="release-title">v0.8.0-alpha.1: Nepali Calendar and Date Widget, Swipe Typing, WhatsApp Stickers, Bigger Dictionary, and On-Device Personalization</h2>
			<span class="badge">{pickText(prefs.locale, 'Published pre-release', 'प्रकाशित पूर्व-रिलिज')}</span>
		</div>
		<ul class="clean-list">
			<li>Added a <strong>Nepali calendar month view</strong> to the keyboard's मिति / Date tool (<code>versionCode 9</code>): every day shows its BS and AD date, today is highlighted, <strong>Saturday and Sunday are red</strong>, and tapping a day inserts it in the chosen format. The same view opens full screen as the in-app <strong>नेपाली पात्रो</strong> (issue #76).</li>
			<li>Added a <strong>Nepali date home screen widget</strong> with today's BS date, the Nepali weekday, and the AD date. It changes on its own just after midnight with no new permission and opens the in-app calendar when tapped.</li>
			<li>Made <strong>Romanized Nepali work in search fields</strong> and suggestion-disabled editors, turned on <strong>offline swipe typing</strong> for English and Romanized Nepali by default, added <strong>physical keyboard support</strong> for Nepali layouts, and activated the Architecture A Romanized Nepali transliteration upgrade. Romanized Nepali swipes are now more accurate (<code>ghar</code> to घर, <code>farkera</code> to फर्केर).</li>
			<li>Shipped <strong>animated Nepali stickers</strong> (the Momo Couple pack and animated character stickers), <strong>116 artistic Devanagari text stickers</strong>, a larger emoji grid with Emoji and Stickers tabs, and one-tap selection actions in the Smartbar. In WhatsApp, stickers now arrive as <strong>real WhatsApp stickers</strong>.</li>
			<li>Grew the offline Nepali dictionary to <strong>193,423 words</strong> with everyday word forms such as रामले, and added <strong>on-device personalization</strong>: suggestions remember the Romanized picks you make, learned data stays in memory on the phone, and a privacy gate turns learning off in password, PIN, OTP, payment, and Incognito fields.</li>
			<li>Replaced setup with a <strong>one-step-per-screen wizard</strong> that starts with the app language (English / नेपाली) and ends with Theme and Keyboard Height, and made the default keyboard 25% taller. Opening the layout settings from the keyboard no longer restarts the app first. Public holidays and an iOS app are not part of this release.</li>
		</ul>
	</article>

	<article class="tonal-item stack-sm">
		<div class="row-between release-head">
			<h2 class="release-title">v0.7.1-alpha.1: Graphical Quick Guide Tour, 6 Nepali Themes, Offline Stickers, Redesigned Settings Home, and Native Size Optimization</h2>
			<span class="badge">{pickText(prefs.locale, 'Published pre-release', 'प्रकाशित पूर्व-रिलिज')}</span>
		</div>
		<ul class="clean-list">
			<li>Replaced the static guide list with a <strong>9-step graphical Quick Guide tour</strong> (<code>versionCode 8</code>) drawn on an interactive keyboard rendered in the user's active theme with spotlight callouts, reduced-motion support, and bilingual English/Nepali copy.</li>
			<li>Added <strong>six new original Nepali themes</strong> (<strong>Everest</strong>, <strong>Chandra-Surya</strong>, <strong>Jhanda</strong>, <strong>Rastriya</strong>, <strong>Dhaka Topi</strong>, and <strong>Daura</strong>) with deterministic artwork, WCAG AA contrast, and live artwork rendering in the Theme Picker, Quick Guide, and Settings Home.</li>
			<li>Redesigned <strong>Welcome Setup</strong> and grouped <strong>Settings Home</strong> (activation status chip, live preview with "Take the tour", Material 3 section cards) and cleaned up About screen branding while keeping full FlorisBoard credits in Open-source licenses and <code>NOTICE</code>.</li>
			<li>Shipped <strong>18 offline Nepali cultural stickers</strong> and a 100% offline 512px <strong>Devanagari text-to-sticker generator</strong> with ephemeral caching and password/Incognito send guards.</li>
			<li>Optimized Rust/NDK release builds of <code>libfl_native.so</code> (~4 MB uncompressed reclaimed across 4 ABIs), hardened the self-hosted F-Droid repository pipeline, updated the official F-Droid.org pure-FOSS recipe for <code>0.7.1-alpha.1</code>, and published the NikitHamal/transliteration feasibility study with opt-in experimental Architecture A/D interfaces.</li>
		</ul>
	</article>

	<article class="tonal-item stack-sm">
		<div class="row-between release-head">
			<h2 class="release-title">v0.7.0-alpha.1: Signed <code>org.projectakshar.keyboard</code>, Miti/Wakyansa, Theme Previews, Quick Guide, and Shift+Enter Fix</h2>
			<span class="badge">{pickText(prefs.locale, 'Published pre-release', 'प्रकाशित पूर्व-रिलिज')}</span>
		</div>
		<ul class="clean-list">
			<li>Adopted Akshar's permanent package ID <strong><code>org.projectakshar.keyboard</code></strong> (<code>versionCode 7</code>) with permanently signed release APKs, aligning GitHub Releases and Google Play Console (which strictly shipped the Offline Edition with automated zero-<code>INTERNET</code> and zero-<code>RECORD_AUDIO</code> guards).</li>
			<li>Redesigned the <strong>Miti (Bikram Sambat date)</strong> and <strong>Wakyansa (Nepali snippets)</strong> utility panels, added live visual <strong>Theme Preview cards</strong> with Day/Night/All filters, and promoted <strong>Emoji</strong> ahead of Handwriting in the default Smartbar.</li>
			<li>Added an interactive <strong>Post-Setup Quick Guide</strong> (English and Nepali, with a live typing box and Settings Home shortcut), replaced verbose Spacebar text with a subtle <code>अक्षर</code> / <code>AKSHAR</code> brand label, and assigned Preeti Half-Shift its own flag badge.</li>
			<li>Fixed long-press Enter (<code>Shift+Enter</code>) double-firing regular Enter on finger release, optimized single-pass Nepali next-word context ranking, and hardened Android privacy, backup, and debug-log checks.</li>
		</ul>
	</article>

	<article class="tonal-item stack-sm">
		<div class="row-between release-head">
			<h2 class="release-title">v0.5.0-alpha.1: 136k Nepali Lexicon, ZWJ/ZWNJ Key, Shift+Enter, and CycloneDX 1.5 SBOMs</h2>
			<span class="badge">{pickText(prefs.locale, 'Published pre-release', 'प्रकाशित पूर्व-रिलिज')}</span>
		</div>
		<ul class="clean-list">
			<li>Added a dedicated <strong>ZWJ / ZWNJ button</strong> (tap for ZWJ <code>U+200D</code>, long-press or Shift for ZWNJ <code>U+200C</code>) immediately left of Enter on all 4 direct Devanagari layouts (omitted on English and Romanized), plus <strong>Long-Press Enter = Shift+Enter</strong> soft line break across all layouts.</li>
			<li>Expanded <code>akshar_ne_v1.akd</code> to <strong>136,940 Nepali headwords</strong> calibrated with Leipzig <code>nep_news_2020_100K</code> CC-BY-4.0 frequencies and 12,000 bigrams (<code>0.50 ms</code> CI p50, <code>0.00%</code> FAR, <code>+35.7%</code> attested corpus coverage, zero definitions; unresolved data-license provenance transparently disclosed).</li>
			<li>Added reproducible <strong>CycloneDX 1.5 SBOMs</strong> (Offline, Full, Rust Cargo, Website npm), in-app Apache-2.0 <code>NOTICE</code> and cleaned AboutLibraries notices, onboarding layout picker, Smartbar Flag Language Switch, wider Spacebar, and deduplicated candidate chips.</li>
		</ul>
	</article>

	<article class="tonal-item stack-sm">
		<div class="row-between release-head">
			<h2 class="release-title">v0.4.0-alpha.1: Compact AKD1 Binary Lexicon and Nepali Unicode Phonetic Layout</h2>
			<span class="badge">{pickText(prefs.locale, 'Published pre-release', 'प्रकाशित पूर्व-रिलिज')}</span>
		</div>
		<ul class="clean-list">
			<li>Shipped the community-requested <strong>Nepali Unicode Phonetic</strong> (<code>nepali_unicode_phonetic</code>, 30-key MPP mobile 11-11-8 grid <code>ट ◌ौ ◌े र त य</code>) with visual-only dotted circles (zero <code>U+25CC</code> committed), direct Devanagari suggestions, logical-order Preeti isolation, swipe suppression, Settings visual preview cards, interactive Website preview and practice pad, and 20-word NFC automated tests.</li>
			<li>Implemented build-time <strong>AKD1 v1</strong> compact binary lexicon (<code>akd_compiler.py</code> and pure KMP <code>AksharBinaryLexicon</code>, IEEE CRC-32 verified, 129 KMP tests passing on JVM and iOS Simulator), cutting CI JVM engine heap from 32.71 MB to <strong>10.12 MB</strong> (-69.1%), cold start to <strong>604 ms</strong>, and local Devanagari autocorrect p50 by 20.5x while preserving 0.00% false autocorrection.</li>
			<li>Added reproducible multi-format vocabulary processing pipeline (<code>process_vocabulary.py</code>) with strict public-release licensing boundaries, privacy-gated local usage recency, hardened sensitive-field rejection guards, and <strong>Settings, Typing, Dictionary, Clear learned typing data</strong>.</li>
		</ul>
	</article>

	<article class="tonal-item stack-sm">
		<div class="row-between release-head">
			<h2 class="release-title">v0.3.0-alpha.1: Wave 1 Engine, Consistent Height, and Settings Overhaul</h2>
			<span class="badge">{pickText(prefs.locale, 'Published pre-release', 'प्रकाशित पूर्व-रिलिज')}</span>
		</div>
		<ul class="clean-list">
			<li>Upgraded offline Romanized Nepali intelligence with dual-path <code>x</code> to <code>छ</code> / <code>क्ष</code>, <code>NepaliMorphologyEngine</code> (vibhakti and verb participles), 2-word trigram context, local user bigram learning, and virama/nasal/conjunct autocorrect (lifting seed Romanized sentence Top-1 from 73.33% to 86.67% and spelling correction Top-1 from 65% to 95% at 0.00% false autocorrection).</li>
			<li>Fixed vertical keyboard height jumping across Bakaman, Preeti, Romanized, English, and Alphabet layouts, and added Settings, Keyboard, Layout and Sizing controls backed by <code>ImeWindowConfig</code>.</li>
			<li>Enabled English and Romanized swipe typing (auto-suppressed on Bakaman/Preeti/Alphabet), bundled offline Unicode CLDR v48 Nepali emoji search (267 emojis), Smartbar 1-tap Undo chip, Stylish English text converter with Devanagari guard, and offline Nepali-English phrase translation.</li>
			<li>Completed a 16-area Settings and discoverability audit (Nepali UI language picker, consolidated Privacy and Edition controls, Clipboard clear history, Smartbar reset, Preeti preset, and default layout restore).</li>
		</ul>
	</article>

	<article class="tonal-item stack-sm">
		<div class="row-between release-head">
			<h2 class="release-title">v0.2.0-alpha.1: Phase 2/3 and Akshar Ecosystem Foundations</h2>
			<span class="badge">{pickText(prefs.locale, 'Published pre-release', 'प्रकाशित पूर्व-रिलिज')}</span>
		</div>
		<ul class="clean-list">
			<li>Shipped 50,000-word Nepali (MPP, LGPL-2.1) and 58,000-word English (SCOWL) offline dictionaries, Flag Language Switch UX, personal dictionary bridge, 1-tap Backspace undo, voice typing (Full Edition), offline handwriting, Devanagari text editing, Bikram Sambat and Preeti tools, and clipboard/ZipUtils/Devtools privacy hardening.</li>
			<li>Launched Akshar Corpus, Akshar Benchmark, bilingual Akshar Website and Language Lab, Akshar SDK docs, and the self-updating 41-page GitHub Wiki.</li>
		</ul>
	</article>

	<article class="tonal-item stack-sm">
		<div class="row-between release-head">
			<h2 class="release-title">v0.1.0-alpha.1: Functional Android Alpha (Phase 1)</h2>
			<span class="badge">{pickText(prefs.locale, 'Published pre-release', 'प्रकाशित पूर्व-रिलिज')}</span>
		</div>
		<ul class="clean-list">
			<li>Published first verified <strong>Strict Offline Edition</strong> and <strong>Full Edition</strong> APKs with SHA-256 checksums.</li>
			<li>Implemented shared KMP core <code>:core:nepali-linguistics</code>, Traditional Bakaman, Preeti half-shift mode, Romanized Nepali, Direct Nepali Alphabet, English QWERTY, 4 original Nepali Snygg themes, and 1,015/1,015 Nepali companion UI translations.</li>
			<li>Fixed upstream Devanagari IME issues and removed license-conflicting <code>han.sqlite3</code>.</li>
		</ul>
	</article>

	<article class="tonal-item stack-sm">
		<div class="row-between release-head">
			<h2 class="release-title">Phase 0: Project Foundation</h2>
			<span class="badge">{pickText(prefs.locale, 'Completed', 'सम्पन्न')}</span>
		</div>
		<ul class="clean-list">
			<li>Initialized Akshar derived from FlorisBoard commit <code>2a44855c</code> preserving full upstream Git history, Apache-2.0 notices, and upstream attribution.</li>
			<li>Authored public governance, privacy, security, licensing, AI policy, threat model, Bakaman layout specification JSON, and ADRs 0001 to 0004.</li>
		</ul>
	</article>
	</div>
</section>

<style>
	.latest-release {
		background: var(--surface-container);
	}

	.release-head {
		align-items: flex-start;
	}

	.release-title {
		font-size: var(--type-h3);
		margin: 0;
		flex: 1 1 20rem;
	}
</style>
