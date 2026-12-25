<script lang="ts">
	import type { PageData } from './$types';
	import { CURRENT_RELEASE_TAG, githubBlobUrl, releasePageUrl } from '$lib/releases';

	interface Props {
		data: PageData;
	}

	let { data }: Props = $props();
</script>

<svelte:head>
	<title>Changelog · Akshar (अक्षर)</title>
</svelte:head>

<section class="page-header">
	<div class="container">
		<span class="eyebrow">Release History</span>
		<h1>Changelog</h1>
		<p class="lead">
			Synchronized with <code>CHANGELOG.md</code> and official GitHub Releases. Every release entry
			distinguishes verified shipped functionality from active work in progress.
		</p>
	</div>
</section>

<section class="container stack-lg">
	<article class="card stack-sm">
		<div class="row-wrap" style="justify-content: space-between;">
			<h2 style="margin: 0;">{CURRENT_RELEASE_TAG} - Three Editions, On-Device Nepali Voice Typing, Neural Transliteration, Emoji Studio &amp; a Dictionary From Open Sources</h2>
			<div class="row-wrap">
				<span class="badge badge-forest">Latest Pre-Release</span>
				<a
					href={releasePageUrl(data.siteConfig.githubRepoUrl)}
					target="_blank"
					rel="noopener noreferrer"
					class="btn btn-sm btn-secondary"
				>
					GitHub Release ↗
				</a>
			</div>
		</div>
		<ul class="clean-list">
			<li><strong>Not yet tested on a phone by the project.</strong> Everything in this release (<code>versionCode 10</code>) was built and checked by automated tests; nothing in it has been tested on a physical Android device by the project. Voice typing, neural transliteration and Emoji Studio are <strong>experimental</strong>.</li>
			<li>Akshar now comes in <strong>three editions</strong>, none with the <code>INTERNET</code> permission: <strong>Strict Offline</strong> (no microphone), <strong>Offline Complete</strong> (new: adds on-device Nepali voice typing; the Google Play edition from this release) and <strong>Full</strong> (adds voice typing through Android's speech service). The APK names changed to <code>-offline.apk</code>, <code>-offline-complete.apk</code> and <code>-full.apk</code>.</li>
			<li>Added <strong>on-device Nepali voice typing</strong> (Offline Complete and Full): tap the microphone key and speak; the bundled Shrota Tiny v9 model recognizes speech on the phone and a rule-based stage writes it as standard Nepali. The microphone opens only after your tap, audio is never saved, and voice typing is refused in password and payment fields.</li>
			<li>Added <strong>neural Romanized Nepali transliteration</strong> in all three editions, on by default: the rule-based suggestions appear at once, then a ranked row with the spellings of the bundled TransliterationLM <code>v8_compact</code> model. It runs on the device with no network code. The Strict Offline Edition therefore now contains an inference runtime (ONNX Runtime) and this model, and still no speech model and no microphone access.</li>
			<li>Added <strong>Emoji Studio</strong> in all three editions: a third tab in the emoji panel blends two emoji into one sticker on the phone, with recents, favourites, search in English and Nepali and a tab of Nepali blends. No finished blend is bundled and no service is used.</li>
			<li>Rebuilt the <strong>Nepali dictionary from open sources only</strong>: word lists without a data licence were removed, so it now holds 165,474 entries (the previous release held 193,423 with those lists). Every part keeps the licence of its source; no single licence is claimed for the whole.</li>
			<li>Typing details: the Romanized full stop key types <strong>।</strong>, a number word offers its digits, <code>हरु</code> is accepted while <code>हरू</code> is preferred, and the Nepali calendar has a year picker.</li>
		</ul>
	</article>

	<article class="card stack-sm">
		<div class="row-wrap" style="justify-content: space-between;">
			<h2 style="margin: 0;">v0.8.0-alpha.1 - Nepali Calendar &amp; Date Widget, Swipe Typing, WhatsApp Stickers, Bigger Dictionary &amp; On-Device Personalization</h2>
			<span class="badge">Published Pre-Release</span>
		</div>
		<ul class="clean-list">
			<li>Added a <strong>Nepali calendar month view</strong> to the keyboard's मिति / Date tool (<code>versionCode 9</code>): every day shows its BS and AD date, today is highlighted, <strong>Saturday and Sunday are red</strong>, and tapping a day inserts it in the chosen format. The same view opens full screen as the in-app <strong>नेपाली पात्रो</strong> (issue #76).</li>
			<li>Added a <strong>Nepali date home screen widget</strong> with today's BS date, the Nepali weekday and the AD date. It changes on its own just after midnight with no new permission and opens the in-app calendar when tapped.</li>
			<li>Made <strong>Romanized Nepali work in search fields</strong> and suggestion-disabled editors, turned on <strong>offline swipe typing</strong> for English and Romanized Nepali by default, added <strong>physical keyboard support</strong> for Nepali layouts, and activated the Architecture A Romanized Nepali transliteration upgrade. Romanized Nepali swipes are now more accurate (<code>ghar</code> → घर, <code>farkera</code> → फर्केर).</li>
			<li>Shipped <strong>animated Nepali stickers</strong> (the Momo Couple pack and animated character stickers), <strong>116 artistic Devanagari text stickers</strong>, a larger emoji grid with Emoji and Stickers tabs, and one-tap selection actions in the Smartbar. In WhatsApp, stickers now arrive as <strong>real WhatsApp stickers</strong>.</li>
			<li>Grew the offline Nepali dictionary to <strong>193,423 words</strong> with everyday word forms such as रामले, and added <strong>on-device personalization</strong>: suggestions remember the Romanized picks you make, learned data stays in memory on the phone, and a privacy gate turns learning off in password, PIN, OTP, payment and Incognito fields.</li>
			<li>Replaced setup with a <strong>one-step-per-screen wizard</strong> that starts with the app language (English / नेपाली) and ends with Theme &amp; Keyboard Height, and made the default keyboard 25% taller. Opening the layout settings from the keyboard no longer restarts the app first. Public holidays and an iOS app are not part of this release.</li>
		</ul>
	</article>

	<article class="card stack-sm">
		<div class="row-wrap" style="justify-content: space-between;">
			<h2 style="margin: 0;">v0.7.1-alpha.1 - Graphical Quick Guide Tour, 6 Nepali Themes, Offline Stickers, Redesigned Settings Home &amp; Native Size Optimization</h2>
			<span class="badge">Published Pre-Release</span>
		</div>
		<ul class="clean-list">
			<li>Replaced the static guide list with a <strong>9-step graphical Quick Guide tour</strong> (<code>versionCode 8</code>) drawn on an interactive keyboard rendered in the user's active theme with spotlight callouts, reduced-motion support, and bilingual English/Nepali copy.</li>
			<li>Added <strong>six new original Nepali themes</strong> (<strong>Everest</strong>, <strong>Chandra-Surya</strong>, <strong>Jhanda</strong>, <strong>Rastriya</strong>, <strong>Dhaka Topi</strong>, and <strong>Daura</strong>) with deterministic artwork, WCAG AA contrast, and live artwork rendering in the Theme Picker, Quick Guide, and Settings Home.</li>
			<li>Redesigned <strong>Welcome Setup</strong> and grouped <strong>Settings Home</strong> (activation status chip, live preview with "Take the tour", Material 3 section cards) and cleaned up About screen branding while keeping full FlorisBoard credits in Open-source licenses and <code>NOTICE</code>.</li>
			<li>Shipped <strong>18 offline Nepali cultural stickers</strong> and a 100% offline 512px <strong>Devanagari text-to-sticker generator</strong> with ephemeral caching and password/Incognito send guards.</li>
			<li>Optimized Rust/NDK release builds of <code>libfl_native.so</code> (~4 MB uncompressed reclaimed across 4 ABIs), hardened the self-hosted F-Droid repository pipeline, updated the official F-Droid.org pure-FOSS recipe for <code>0.7.1-alpha.1</code>, and published the NikitHamal/transliteration feasibility study with opt-in experimental Architecture A/D interfaces (production typing unchanged).</li>
		</ul>
	</article>

	<article class="card stack-sm">
		<div class="row-wrap" style="justify-content: space-between;">
			<h2 style="margin: 0;">v0.7.0-alpha.1 - Signed <code>org.projectakshar.keyboard</code>, Miti/Wakyansa, Theme Previews, Quick Guide &amp; Shift+Enter Fix</h2>
			<span class="badge">Published Pre-Release</span>
		</div>
		<ul class="clean-list">
			<li>Adopted Akshar's permanent package ID <strong><code>org.projectakshar.keyboard</code></strong> (<code>versionCode 7</code>) with permanently signed release APKs, aligning GitHub Releases and Google Play Console (which strictly ships the Offline Edition with automated zero-<code>INTERNET</code> / zero-<code>RECORD_AUDIO</code> guards).</li>
			<li>Redesigned the <strong>Miti (Bikram Sambat date)</strong> and <strong>Wakyansa (Nepali snippets)</strong> utility panels, added live visual <strong>Theme Preview cards</strong> with Day/Night/All filters, and promoted <strong>Emoji</strong> ahead of Handwriting in the default Smartbar.</li>
			<li>Added an interactive <strong>Post-Setup Quick Guide</strong> (English &amp; Nepali, with a live typing box and Settings Home shortcut), replaced verbose Spacebar text with a whisper-subtle <code>अक्षर</code> / <code>AKSHAR</code> brand watermark, and assigned Preeti Half-Shift its own <code>🇳🇵प</code> flag badge.</li>
			<li>Fixed long-press Enter (<code>Shift+Enter</code>) double-firing regular Enter on finger release, optimized single-pass Nepali next-word context ranking, and hardened Android privacy/backup/debug-log checks.</li>
		</ul>
	</article>

	<article class="card stack-sm">
		<div class="row-wrap" style="justify-content: space-between;">
			<h2 style="margin: 0;">v0.5.0-alpha.1 - 136k Nepali Lexicon, ZWJ/ZWNJ Key, Shift+Enter &amp; CycloneDX 1.5 SBOMs</h2>
			<span class="badge">Published Pre-Release</span>
		</div>
		<ul class="clean-list">
			<li>Added a dedicated <strong>ZWJ / ZWNJ button</strong> (<code>▸|◂</code> tap for ZWJ <code>U+200D</code>, long-press or Shift <code>◂|▸</code> for ZWNJ <code>U+200C</code>) immediately left of Enter on all 4 direct Devanagari layouts (omitted on English &amp; Romanized), plus <strong>Long-Press Enter = Shift+Enter</strong> soft line break across all layouts.</li>
			<li>Expanded <code>akshar_ne_v1.akd</code> to <strong>136,940 Nepali headwords</strong> calibrated with Leipzig <code>nep_news_2020_100K</code> CC-BY-4.0 frequencies &amp; 12,000 bigrams (<code>0.50 ms</code> CI p50, <code>0.00%</code> FAR, <code>+35.7%</code> attested corpus coverage, zero definitions; unresolved data-license provenance transparently disclosed).</li>
			<li>Added reproducible <strong>CycloneDX 1.5 SBOMs</strong> (Offline, Full, Rust Cargo, Website npm), in-app Apache-2.0 <code>NOTICE</code> &amp; cleaned AboutLibraries notices, onboarding layout picker, Smartbar Flag Language Switch, wider Spacebar, and deduplicated candidate chips.</li>
		</ul>
	</article>

	<article class="card stack-sm">
		<div class="row-wrap" style="justify-content: space-between;">
			<h2 style="margin: 0;">v0.4.0-alpha.1 - Compact AKD1 Binary Lexicon &amp; Nepali Unicode Phonetic Layout</h2>
			<span class="badge">Published Pre-Release</span>
		</div>
		<ul class="clean-list">
			<li>Shipped the community-requested <strong>Nepali - Unicode Phonetic</strong> (<code>nepali_unicode_phonetic</code>, 30-key MPP mobile 11-11-8 grid <code>ट ◌ौ ◌े र त य</code>) with visual-only dotted circles (zero <code>U+25CC</code> committed), direct Devanagari suggestions, logical-order Preeti isolation, swipe suppression, Flag badge <code>🇳🇵य</code>, Settings visual preview cards, interactive Website preview &amp; practice pad, and 20-word NFC automated tests.</li>
			<li>Implemented build-time <strong>AKD1 v1</strong> compact binary lexicon (<code>akd_compiler.py</code> + pure KMP <code>AksharBinaryLexicon</code>, IEEE CRC-32 verified, 129 KMP tests passing on JVM &amp; iOS Simulator), cutting CI JVM engine heap from 32.71 MB to <strong>10.12 MB</strong> (-69.1%), cold start to <strong>604 ms</strong>, and local Devanagari autocorrect p50 by 20.5x while preserving 0.00% false autocorrection.</li>
			<li>Added reproducible multi-format vocabulary processing pipeline (<code>process_vocabulary.py</code>) with strict public-release licensing boundaries, privacy-gated local usage recency, hardened sensitive-field rejection guards, and <strong>Settings -&gt; Typing -&gt; Dictionary -&gt; Clear learned typing data</strong>.</li>
		</ul>
	</article>

	<article class="card stack-sm">
		<div class="row-wrap" style="justify-content: space-between;">
			<h2 style="margin: 0;">v0.3.0-alpha.1 - Wave 1 Engine, Consistent Height &amp; Settings Overhaul</h2>
			<span class="badge">Published Pre-Release</span>
		</div>
		<ul class="clean-list">
			<li>Upgraded offline Romanized Nepali intelligence with dual-path <code>x -&gt; छ</code> / <code>क्ष</code>, <code>NepaliMorphologyEngine</code> (vibhakti &amp; verb participles), 2-word trigram context, local user bigram learning, and virama/nasal/conjunct autocorrect (lifting seed Romanized sentence Top-1 from 73.33% to 86.67% and spelling correction Top-1 from 65% to 95% at 0.00% false autocorrection).</li>
			<li>Fixed vertical keyboard height jumping across Bakaman, Preeti, Romanized, English, and Alphabet layouts, and added Settings -&gt; Keyboard -&gt; Layout &amp; Sizing controls (Portrait/Landscape height &amp; width sliders, live preview, layout mode, interactive Resize sync, Reset) backed by <code>ImeWindowConfig</code>.</li>
			<li>Enabled English &amp; Romanized swipe typing (auto-suppressed on Bakaman/Preeti/Alphabet), bundled 100% offline Unicode CLDR v48 Nepali emoji search (267 emojis), Smartbar 1-tap Undo chip, Stylish English text converter with Devanagari guard, and offline Nepali-English phrase translation.</li>
			<li>Completed a 16-area Settings &amp; discoverability audit (Nepali UI language picker, consolidated Privacy &amp; Edition controls, Clipboard clear history, Smartbar reset, Preeti preset, and default layout restore).</li>
		</ul>
	</article>

	<article class="card stack-sm">
		<div class="row-wrap" style="justify-content: space-between;">
			<h2 style="margin: 0;">v0.2.0-alpha.1 - Phase 2/3 &amp; Akshar Ecosystem Foundations</h2>
			<span class="badge">Published Pre-Release</span>
		</div>
		<ul class="clean-list">
			<li>Shipped 50,000-word Nepali (MPP, LGPL-2.1) and 58,000-word English (SCOWL) offline dictionaries, Flag Language Switch UX, personal dictionary bridge, 1-tap Backspace undo, voice typing (Full Edition), offline handwriting, Devanagari text editing, Bikram Sambat &amp; Preeti tools, and clipboard/ZipUtils/Devtools privacy hardening.</li>
			<li>Launched Akshar Corpus, Akshar Benchmark, bilingual Akshar Website &amp; Language Lab, Akshar SDK docs, and the self-updating 41-page GitHub Wiki.</li>
		</ul>
	</article>

	<article class="card stack-sm">
		<div class="row-wrap" style="justify-content: space-between;">
			<h2 style="margin: 0;">v0.1.0-alpha.1 - Functional Android Alpha (Phase 1)</h2>
			<span class="badge">Published Pre-Release</span>
		</div>
		<ul class="clean-list">
			<li>Published first verified <strong>Strict Offline Edition</strong> and <strong>Full Edition</strong> APKs with SHA-256 checksums.</li>
			<li>Implemented shared KMP core <code>:core:nepali-linguistics</code>, Traditional Bakaman, Preeti half-shift mode, Romanized Nepali, Direct Nepali Alphabet, English QWERTY, 4 original Nepali Snygg themes, and 1,015/1,015 Nepali companion UI translations.</li>
			<li>Fixed upstream Devanagari IME issues and removed license-conflicting <code>han.sqlite3</code>.</li>
		</ul>
	</article>

	<article class="card stack-sm">
		<div class="row-wrap" style="justify-content: space-between;">
			<h2 style="margin: 0;">Phase 0 - Project Foundation</h2>
			<span class="badge">Completed</span>
		</div>
		<ul class="clean-list">
			<li>Initialized Akshar derived from FlorisBoard commit <code>2a44855c</code> preserving full upstream Git history, Apache-2.0 notices, and upstream attribution.</li>
			<li>Authored public governance, privacy, security, licensing, AI policy, threat model, Bakaman layout specification JSON, and ADRs 0001–0004.</li>
		</ul>
	</article>

	<div>
		<a
			href={githubBlobUrl(data.siteConfig.githubRepoUrl, 'CHANGELOG.md')}
			target="_blank"
			rel="noopener noreferrer"
			class="btn btn-secondary"
		>
			Read Full CHANGELOG.md on GitHub ↗
		</a>
	</div>
</section>

<style>
	.clean-list {
		margin: 0;
		padding-left: 1.2rem;
		display: flex;
		flex-direction: column;
		gap: 0.45rem;
		color: var(--text-muted);
		font-size: 0.93rem;
	}
</style>
