<script lang="ts">
	import type { PageData } from './$types';
	import { githubBlobUrl } from '$lib/releases';

	interface Props {
		data: PageData;
	}

	let { data }: Props = $props();

	const sixPointConsent = [
		'Explicitly disabled by default - zero background or silent collection.',
		'Strictly restricted to the Full Edition - the Strict Offline and Offline Complete Editions never declare android.permission.INTERNET.',
		'User sees and reviews the exact individual word or Romanized pair before approving.',
		'Explicit CC0-1.0 public-domain license notice shown prior to any voluntary share.',
		'Automatic exclusion of sensitive fields, passwords, PINs, OTPs, emails, phone numbers, and Incognito sessions.',
		'One-tap opt-out and complete local deletion at any time with zero penalty to offline keyboard functionality.'
	];
</script>

<svelte:head>
	<title>Privacy Policy · Akshar (अक्षर)</title>
</svelte:head>

<section class="page-header">
	<div class="container">
		<span class="eyebrow">Non-Negotiable Privacy Commitment</span>
		<h1>Privacy Policy</h1>
		<p class="lead">
			A keyboard sees everything you write. Akshar treats privacy as an architectural invariant - not
			marketing copy.
		</p>
	</div>
</section>

<section class="container stack-lg">
	<div class="callout callout-forest">
		<strong>Core Guarantee:</strong> Akshar Keyboard <strong>never</strong> collects, logs, or
		uploads keystrokes, passwords, OTPs, clipboard history, or personal dictionaries. There are
		<strong>zero advertising SDKs</strong>, <strong>zero analytics trackers</strong>, and
		<strong>zero user accounts required</strong>.
	</div>

	<div class="card stack-sm">
		<h2>Three Android Editions, None With Internet Permission</h2>
		<p>
			Akshar is built in three editions from the same source code: <strong>Strict Offline</strong>,
			<strong>Offline Complete</strong> (called Offline Voice during development) and
			<strong>Full</strong>. No edition declares <code>android.permission.INTERNET</code> in its
			merged Android manifest (checked automatically in CI), so the Android operating system itself
			guarantees that the keyboard cannot open a network socket.
		</p>
		<p style="margin-bottom: 0;">
			From <code>v0.9.0-alpha.1</code> the Google Play build is the Offline Complete Edition; Google
			Play builds up to <code>v0.8.0-alpha.1</code> were the Strict Offline Edition. Akshar's
			self-hosted F-Droid repository carries the Strict Offline Edition only.
		</p>
	</div>

	<div class="grid-2">
		<div class="card stack-sm">
			<h2>Strict Offline Edition Guarantee</h2>
			<p>
				The <strong>Akshar Strict Offline Edition</strong> declares neither
				<code>android.permission.INTERNET</code> nor
				<code>android.permission.RECORD_AUDIO</code>. It has no voice typing: no speech model is in
				the app and the microphone cannot be opened.
			</p>
			<p style="margin-bottom: 0;">
				All core layouts, Devanagari composition, Romanized transliteration, predictions, personal
				dictionary, clipboard history, Emoji Studio, and Nepali utilities operate 100% on-device.
				From <code>v0.9.0-alpha.1</code> the edition contains an inference runtime (ONNX Runtime)
				and a small transliteration model, used only to turn Romanized typing into Devanagari on
				the device.
			</p>
		</div>

		<div class="card stack-sm">
			<h2>Offline Complete Edition: Microphone for On-Device Voice Typing Only</h2>
			<p>
				The <strong>Offline Complete Edition</strong> is the Strict Offline Edition plus
				experimental on-device Nepali voice typing. It declares
				<code>android.permission.RECORD_AUDIO</code> and never
				<code>android.permission.INTERNET</code>.
			</p>
			<p style="margin-bottom: 0;">
				Speech is recognized on your phone by the bundled Shrota ASR model, only after you tap the
				microphone key and until you stop. Audio stays in memory for the sentence being spoken, is
				never written to storage, and cannot leave the device. Giving the permission never starts
				recording, the microphone is never used in the background, and voice typing is refused in
				password, PIN, OTP, and payment fields. This edition has no system speech recognizer and no
				English dictation.
			</p>
		</div>
	</div>

	<div class="grid-2">
		<div class="card stack-sm">
			<h2>Full Edition Boundaries</h2>
			<p style="margin-bottom: 0;">
				The <strong>Full Edition</strong> adds voice typing through your device's system
				<code>SpeechRecognizer</code> (English dictation, and Nepali if you choose it) to everything
				in Offline Complete. Akshar asks for Android's on-device recognizer first. Where that is
				missing, the device's default speech service may send audio to its provider under that
				provider's policy; Akshar starts it only after you accept a one-time notice. Audio is
				captured only after you tap the microphone key, never in the background and never in
				password, PIN, OTP, and payment fields.
			</p>
		</div>

		<div class="card stack-sm">
			<h2>Neural Transliteration Runs on the Device</h2>
			<p style="margin-bottom: 0;">
				In all three editions a bundled transliteration model reads the Romanized word you are
				typing and offers Devanagari spellings. It has no network code and needs no permission. It
				is never asked in password fields. In Incognito sessions and in fields where an app asks
				for no personalized learning it still runs, but nothing is cached, learned, or logged, and
				what was derived from your typing is cleared from memory when the input session ends. You
				can switch it off under Settings, Typing, Neural transliteration.
			</p>
		</div>
	</div>

	<div class="card stack-sm">
		<h2>6-Point Explicit Consent Requirement for Any Future In-App Contribution</h2>
		<p>
			Today, Akshar Keyboard has <strong>no in-app corpus upload feature</strong>. If an optional,
			voluntary “Suggest a missing word to Akshar Lab” shortcut is ever added to the Full Edition,
			it must satisfy all six non-negotiable gates:
		</p>
		<ol class="clean-list">
			{#each sixPointConsent as rule (rule)}
				<li>{rule}</li>
			{/each}
		</ol>
	</div>

	<div class="card stack-sm">
		<h2>Public Website &amp; Akshar Language Lab Disclosure</h2>
		<ul class="clean-list">
			<li><strong>Zero Third-Party Analytics:</strong> This website sets no advertising cookies and loads no Google Analytics, Meta Pixel, or third-party tracking scripts.</li>
			<li><strong>Preference Cookies Only:</strong> Switching EN/नेपाली or Light/Dark mode sets two strictly functional first-party cookies (<code>akshar_lang</code>, <code>akshar_theme</code>).</li>
			<li><strong>Romanized Playground:</strong> Runs 100% locally inside your browser tab; nothing typed into the playground is sent to our servers.</li>
			<li><strong>Voluntary Akshar Lab Submissions:</strong> Entries you intentionally submit under CC0-1.0 (transliteration pairs, dictionary words, sentences) become public linguistic data once verified. Automated server-side PII filters block emails, phone numbers, card numbers, and secrets.</li>
			<li><strong>Word Review Answers:</strong> An answer about a word is stored with the salted HMAC fingerprint used to allow one answer per reviewer, and any comment you type. Answers are never deleted, so that a decision can be audited and reverted; only counts, never fingerprints, appear in exports.</li>
			<li><strong>Anti-Spam Protection:</strong> When Cloudflare Turnstile is enabled in production, Turnstile verifies submission requests to prevent automated spam; IP addresses are used solely in memory for sliding-window rate limiting and salted HMAC voter de-duplication - never stored raw alongside public corpus exports.</li>
		</ul>
		<div style="padding-top: 0.4rem;">
			<a
				href={githubBlobUrl(data.siteConfig.githubRepoUrl, 'PRIVACY.md')}
				target="_blank"
				rel="noopener noreferrer"
				class="btn btn-sm btn-secondary"
			>
				Read Repository PRIVACY.md ↗
			</a>
		</div>
	</div>
</section>

<style>
	.clean-list {
		margin: 0;
		padding-left: 1.25rem;
		display: flex;
		flex-direction: column;
		gap: 0.45rem;
		color: var(--text-muted);
		font-size: 0.93rem;
	}
</style>
