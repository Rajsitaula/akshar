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

	const defenses = $derived([
		{
			area: pickText(
				prefs.locale,
				'Sensitive-field and clipboard hardening',
				'संवेदनशील फिल्ड र क्लिपबोर्ड सुरक्षा'
			),
			detail: pickText(
				prefs.locale,
				'Respects Android password, PIN, and OTP input flags, IME_FLAG_NO_PERSONALIZED_LEARNING, Android 13+ EXTRA_IS_SENSITIVE clipboard masking, and Incognito mode so secrets never enter suggestions or logs.',
				'पासवर्ड, PIN, OTP फ्ल्याग, IME_FLAG_NO_PERSONALIZED_LEARNING, EXTRA_IS_SENSITIVE क्लिपबोर्ड सुरक्षा र Incognito मोड पालना गरी गोप्य विवरण सुझाव वा लगबाट टाढा राखिन्छ।'
			)
		},
		{
			area: pickText(prefs.locale, 'Zip-Slip and Zip-Bomb defense', 'Zip-Slip र Zip-Bomb सुरक्षा'),
			detail: pickText(
				prefs.locale,
				'Imported .flex theme packages and external dictionary archives enforce canonical path validation (blocking traversal paths) and strict decompressed byte limits.',
				'आयात गरिने .flex थिम प्याकेज र शब्दकोश आर्काइभमा पथ जाँच र अधिकतम विस्तार साइज सीमा लागू गरिन्छ।'
			)
		},
		{
			area: pickText(prefs.locale, 'Zero-INTERNET manifest gate', 'शून्य-INTERNET म्यानिफेस्ट जाँच'),
			detail: pickText(
				prefs.locale,
				'CI inspects the merged AndroidManifest.xml on every build and fails immediately if android.permission.INTERNET is introduced transitively.',
				'हरेक बिल्डमा CI ले संयुक्त AndroidManifest.xml जाँच गर्छ र android.permission.INTERNET देखिए तुरुन्त बिल्ड असफल हुन्छ।'
			)
		},
		{
			area: pickText(prefs.locale, 'Language Lab anti-abuse and PII defense', 'भाषा ल्याब स्पाम र PII सुरक्षा'),
			detail: pickText(
				prefs.locale,
				'Public Lab endpoints enforce Turnstile verification, per-IP sliding-window rate limits, SHA-256 deduplication, automated PII blocking, and constant-time HttpOnly SameSite=Strict admin sessions.',
				'सार्वजनिक ल्याब API मा Turnstile जाँच, दर सीमा, SHA-256 डुप्लिकेट रोकथाम, स्वचालित PII अवरोध र सुरक्षित प्रशासक सत्र लागू छन्।'
			)
		}
	]);
</script>

<svelte:head>
	<title>{pickText(prefs.locale, 'Security and Threat Model: Akshar', 'सुरक्षा र जोखिम मोडेल: अक्षर')}</title>
	<meta
		name="description"
		content={pickText(
			prefs.locale,
			'Akshar security engineering, zero-INTERNET CI verification, IME threat model, and private vulnerability disclosure process.',
			'अक्षर सुरक्षा इन्जिनियरिङ, शून्य-INTERNET CI जाँच, IME जोखिम मोडेल र निजी सुरक्षा कमजोरी रिपोर्ट गर्ने प्रक्रिया।'
		)}
	/>
</svelte:head>

<section class="page-header">
	<div class="container">
		<h1>{pickText(prefs.locale, 'Security and vulnerability disclosure', 'सुरक्षा र कमजोरी रिपोर्टिङ')}</h1>
		<p class="lead">
			{pickText(
				prefs.locale,
				'Keyboard applications and public linguistic portals are high-trust surfaces. We publish our threat model openly and handle vulnerability reports privately.',
				'किबोर्ड एप र सार्वजनिक भाषा पोर्टल उच्च विश्वास चाहिने प्रणाली हुन्। हामी जोखिम मोडेल खुला राख्छौं र कमजोरी रिपोर्टहरू निजी रूपमा समन्वय गर्छौं।'
			)}
		</p>
	</div>
</section>

<div class="container stack-xl security-body">
	<div class="grid-2">
		{#each defenses as item (item.area)}
			<article class="card stack-sm">
				<h2 style="margin: 0; font-size: var(--type-h3);">{item.area}</h2>
				<p class="card-copy">{item.detail}</p>
			</article>
		{/each}
	</div>

	<section class="callout callout-crimson stack-sm" aria-labelledby="disclosure-heading">
		<h2 id="disclosure-heading" style="font-size: var(--type-h2); margin: 0;">
			{pickText(prefs.locale, 'Responsible vulnerability disclosure', 'जिम्मेवार सुरक्षा कमजोरी रिपोर्टिङ')}
		</h2>
		<p class="card-copy" style="color: var(--ink-primary);">
			<strong>
				{pickText(
					prefs.locale,
					'Please do not report security or privacy vulnerabilities in public GitHub issues or pull requests.',
					'कृपया सुरक्षा वा गोपनीयता कमजोरीहरू सार्वजनिक GitHub issue वा pull request मा नराख्नुहोस्।'
				)}
			</strong>
			{pickText(
				prefs.locale,
				' Submit private reports via GitHub Security Advisories using synthetic examples only (never include real passwords, OTPs, or personal messages).',
				' वास्तविक पासवर्ड, OTP वा निजी सन्देश नराखी नमुना उदाहरणसहित GitHub Security Advisories मार्फत निजी रूपमा रिपोर्ट गर्नुहोस्।'
			)}
		</p>
		<div class="row-wrap action-row">
			<a
				href={`${data.siteConfig.githubRepoUrl}/security/advisories/new`}
				target="_blank"
				rel="noopener noreferrer"
				class="btn btn-sm btn-primary"
			>
				{pickText(prefs.locale, 'Report privately on GitHub', 'GitHub मा निजी रिपोर्ट')}
			</a>
			<a
				href={githubBlobUrl(data.siteConfig.githubRepoUrl, 'docs/THREAT_MODEL.md')}
				target="_blank"
				rel="noopener noreferrer"
				class="btn btn-sm btn-outline"
			>
				THREAT_MODEL.md
			</a>
			<a
				href={githubBlobUrl(data.siteConfig.githubRepoUrl, 'docs/LAB_MODERATION.md')}
				target="_blank"
				rel="noopener noreferrer"
				class="btn btn-sm btn-ghost"
			>
				LAB_MODERATION.md
			</a>
		</div>
	</section>

	<section class="card stack-sm" aria-labelledby="response-heading">
		<h2 id="response-heading" style="margin: 0; font-size: var(--type-h3);">
			{pickText(prefs.locale, 'Response targets', 'प्रतिक्रिया समय लक्ष्य')}
		</h2>
		<ul class="clean-list">
			<li>
				<strong>{pickText(prefs.locale, 'Acknowledgment:', 'प्राप्ति सूचना:')}</strong>
				{pickText(prefs.locale, ' Within 72 hours of private advisory receipt.', ' निजी रिपोर्ट प्राप्त भएको ७२ घण्टाभित्र।')}
			</li>
			<li>
				<strong>{pickText(prefs.locale, 'Triage and severity assessment:', 'जाँच र गम्भीरता मूल्याङ्कन:')}</strong>
				{pickText(prefs.locale, ' Within 7 days.', ' ७ दिनभित्र।')}
			</li>
			<li>
				<strong>{pickText(prefs.locale, 'Coordinated disclosure:', 'समन्वित सार्वजनिकरण:')}</strong>
				{pickText(
					prefs.locale,
					' Patch verification, optional researcher credit, and public advisory once fixed builds ship.',
					' समाधान परीक्षण, ऐच्छिक श्रेय र सुधारिएको संस्करण जारी भएपछि सार्वजनिक सूचना।'
				)}
			</li>
		</ul>
	</section>
</div>

<style>
	.security-body {
		padding-bottom: 4rem;
	}

	.stack-xl {
		display: flex;
		flex-direction: column;
		gap: 2.25rem;
	}

	.card-copy {
		margin: 0;
		font-size: 0.94rem;
		color: var(--ink-secondary);
	}

	.clean-list {
		margin: 0;
		padding-left: 1.2rem;
		display: flex;
		flex-direction: column;
		gap: 0.45rem;
		color: var(--ink-secondary);
		font-size: 0.94rem;
	}

	.action-row {
		padding-top: 0.35rem;
	}
</style>
