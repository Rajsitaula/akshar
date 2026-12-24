<script lang="ts">
	import type { PageData } from './$types';
	import { githubBlobUrl } from '$lib/releases';

	interface Props {
		data: PageData;
	}

	let { data }: Props = $props();

	const sixPointConsent = [
		'Explicitly disabled by default - zero background or silent collection.',
		'Strictly restricted to the Full Edition - Strict Offline Edition never declares android.permission.INTERNET.',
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

	<div class="grid-2">
		<div class="card stack-sm">
			<h2>Strict Offline Edition Guarantee</h2>
			<p>
				The <strong>Akshar Strict Offline Edition</strong> omits
				<code>android.permission.INTERNET</code> from its merged Android manifest (enforced
				automatically in CI). The Android operating system itself guarantees that the keyboard
				cannot open a network socket.
			</p>
			<p style="margin-bottom: 0;">
				All core layouts, Devanagari composition, Romanized transliteration, predictions, personal
				dictionary, clipboard history, and Nepali utilities operate 100% on-device.
			</p>
		</div>

		<div class="card stack-sm">
			<h2>Full Edition Boundaries</h2>
			<p>
				In the <strong>Full Edition</strong>, connected features (such as voice typing via your
				device’s system <code>SpeechRecognizer</code> or optional downloadable models) remain
				<strong>disabled by default</strong> and activate only on explicit user tap - never in the
				background, never in password/PIN fields, and never in Incognito mode.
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
