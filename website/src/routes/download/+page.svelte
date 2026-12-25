<script lang="ts">
	import type { PageData } from './$types';
	import { pickText } from '$lib/i18n';
	import { usePreferences } from '$lib/preferences.svelte';
	import {
		CURRENT_RELEASE_TAG,
		DOWNLOAD_EDITIONS,
		FDROID_DISTRIBUTION,
		PLAY_CLOSED_TESTING,
		RELEASE_CHANNELS,
		buildSha256VerifyCommands,
		getFdroidQrPayload,
		githubBlobUrl,
		releaseDownloadUrl,
		releasePageUrl
	} from '$lib/releases';
	import { encodeQrCode, renderQrSvgPath } from '$lib/qr';
	import { HERO_COLLAGE_GRAPHIC } from '$lib/screenshots';

	interface Props {
		data: PageData;
	}

	let { data }: Props = $props();
	const prefs = usePreferences();
	let copiedId = $state<string | null>(null);
	let copiedVerifyCmd = $state(false);
	let copiedFdroidUrl = $state(false);

	const shaVerifySnippet = $derived(buildSha256VerifyCommands(DOWNLOAD_EDITIONS));
	const fdroidQrPayload = getFdroidQrPayload(FDROID_DISTRIBUTION);
	const fdroidQrSvg = renderQrSvgPath(encodeQrCode(fdroidQrPayload), 4);

	async function copyFdroidRepoUrl() {
		if (typeof navigator !== 'undefined' && navigator.clipboard) {
			await navigator.clipboard.writeText(FDROID_DISTRIBUTION.repoUrl);
			copiedFdroidUrl = true;
			setTimeout(() => {
				copiedFdroidUrl = false;
			}, 2000);
		}
	}

	async function copySha(id: string, sha: string) {
		if (typeof navigator !== 'undefined' && navigator.clipboard) {
			await navigator.clipboard.writeText(sha);
			copiedId = id;
			setTimeout(() => {
				if (copiedId === id) copiedId = null;
			}, 2000);
		}
	}

	async function copyVerifyCommands() {
		if (typeof navigator !== 'undefined' && navigator.clipboard) {
			await navigator.clipboard.writeText(shaVerifySnippet);
			copiedVerifyCmd = true;
			setTimeout(() => {
				copiedVerifyCmd = false;
			}, 2000);
		}
	}
</script>

<svelte:head>
	<title>Download Akshar {CURRENT_RELEASE_TAG} · Akshar (अक्षर)</title>
</svelte:head>

<section class="page-header">
	<div class="container">
		<span class="eyebrow">Android Alpha Pre-Release · {CURRENT_RELEASE_TAG}</span>
		<h1>{pickText(prefs.locale, 'Download Akshar Keyboard', 'अक्षर किबोर्ड डाउनलोड गर्नुहोस्')}</h1>
		<p class="lead">
			{pickText(
				prefs.locale,
				'Join Google Play Closed Testing (Offline Complete Edition from this release on) or download signed GitHub Release APKs without any account: Strict Offline (no microphone), Offline Complete (adds on-device Nepali voice typing) or Full (adds voice typing through Android speech). No edition has the INTERNET permission. Always verify SHA-256 checksums for direct APKs.',
				'गुगल प्ले क्लोज्ड टेस्टिङ (यस रिलिजदेखि Offline Complete संस्करण) मा सहभागी हुनुहोस् वा कुनै खाता बिना सिधै हस्ताक्षरित GitHub APK डाउनलोड गर्नुहोस्: पूर्ण अफलाइन (माइक्रोफोन छैन), Offline Complete (फोनमै नेपाली भ्वाइस टाइपिङ थपिएको) वा पूर्ण संस्करण (Android को स्पिच सेवाबाट भ्वाइस टाइपिङ थपिएको)। कुनै पनि संस्करणमा INTERNET अनुमति छैन। प्रत्यक्ष APK का लागि SHA-256 चेकसम अवश्य रुजु गर्नुहोस्।'
			)}
		</p>
	</div>
</section>

<section class="container stack-lg">
	<div class="callout callout-amber">
		<strong>Alpha Release Notice:</strong> <code>{CURRENT_RELEASE_TAG}</code> provides permanently signed
		release APKs directly from GitHub Releases for Android 8.0+ (API 26+). Nothing in this release has been
		tested on a physical device by the project yet. Google Play Closed Testing is open under the official
		package ID (<code>{PLAY_CLOSED_TESTING.packageId}</code>); from this release the Play build is the Offline
		Complete Edition, and its upload follows the GitHub release, so Play testers may still have the
		previous release (Strict Offline Edition) for a while. Akshar does not replace your existing
		keyboard; you choose it yourself in the Android settings.
	</div>

	<article id="google-play-testing" class="card stack-md play-testing-card">
		<div class="row-wrap" style="justify-content: space-between;">
			<div class="row-wrap">
				<span class="badge badge-forest">
					{pickText(
						prefs.locale,
						'Google Play Closed Testing · Active',
						'गुगल प्ले क्लोज्ड टेस्टिङ · सक्रिय'
					)}
				</span>
				<span class="badge">
					{pickText(
						prefs.locale,
						`Offline Complete Edition · ${PLAY_CLOSED_TESTING.packageId}`,
						`Offline Complete संस्करण · ${PLAY_CLOSED_TESTING.packageId}`
					)}
				</span>
			</div>
			<span class="badge badge-amber">{CURRENT_RELEASE_TAG}</span>
		</div>

		<div class="stack-sm">
			<h2 style="margin: 0;">
				{pickText(
					prefs.locale,
					'Join Akshar on Google Play Closed Testing',
					'अक्षरको बेटा परीक्षणमा सहभागी हुने तरिका'
				)}
			</h2>
			<p style="margin: 0; color: var(--text-muted);">
				{pickText(
					prefs.locale,
					'Akshar Alpha is available through Google Play Closed Testing. From this release on the Play build is the Offline Complete Edition: zero INTERNET permission, and RECORD_AUDIO only for on-device Nepali voice typing after you tap the microphone key (earlier Play builds were the Strict Offline Edition). Prefer zero Google account or form signup, or no microphone permission at all? Use the direct signed GitHub APKs below.',
					'अक्षरको अल्फा संस्करण गुगल प्ले क्लोज्ड टेस्टिङमा उपलब्ध छ। यस रिलिजदेखि Play मा Offline Complete संस्करण जान्छ: INTERNET अनुमति छैन, र RECORD_AUDIO चाहिँ माइक्रोफोन कुञ्जी थिचेपछि फोनमै हुने नेपाली भ्वाइस टाइपिङका लागि मात्र हो (यसअघि Play मा पूर्ण अफलाइन संस्करण थियो)। गुगल खाता बिना, वा माइक्रोफोन अनुमति नै नभएको संस्करण इन्स्टल गर्न तलका प्रत्यक्ष हस्ताक्षरित GitHub APK डाउनलोड गर्न सक्नुहुन्छ।'
				)}
			</p>
		</div>

		<ol class="play-steps">
			<li>
				<strong>
					{pickText(
						prefs.locale,
						'1. Fill out the tester registration form first.',
						'१. सबैभन्दा पहिले तलको फाराम भर्नुहोस्।'
					)}
				</strong>
				<a
					href={PLAY_CLOSED_TESTING.formUrl}
					target="_blank"
					rel="noopener noreferrer"
					class="step-link"
				>
					{PLAY_CLOSED_TESTING.formUrl} ↗
				</a>
			</li>
			<li>
				<strong>
					{pickText(
						prefs.locale,
						'2. Wait briefly after submitting.',
						'२. फाराम भरिसकेपछि केही समय पर्खनुहोस्।'
					)}
				</strong>
				<span>
					{pickText(
						prefs.locale,
						'Your email address will be manually added to the Google Play tester allowlist.',
						'तपाईंको इमेल ठेगाना परीक्षकहरूको सूचीमा थपिनेछ।'
					)}
				</span>
			</li>
			<li>
				<strong>
					{pickText(
						prefs.locale,
						'3. Opt in on Google Play (Join Testing).',
						'३. सूचीमा इमेल थपिएपछि तलको लिङ्कमा गएर परीक्षणमा सहभागी हुनुहोस् (Join Testing)।'
					)}
				</strong>
				<a
					href={PLAY_CLOSED_TESTING.optInUrl}
					target="_blank"
					rel="noopener noreferrer"
					class="step-link"
				>
					{PLAY_CLOSED_TESTING.optInUrl} ↗
				</a>
			</li>
			<li>
				<strong>
					{pickText(
						prefs.locale,
						'4. Download Akshar Keyboard from Google Play Store.',
						'४. त्यसपछि गुगल प्ले स्टोरबाट अक्षर किबोर्ड डाउनलोड गर्नुहोस्।'
					)}
				</strong>
				<a
					href={PLAY_CLOSED_TESTING.storeUrl}
					target="_blank"
					rel="noopener noreferrer"
					class="step-link"
				>
					{PLAY_CLOSED_TESTING.storeUrl} ↗
				</a>
				<span class="step-note">
					{pickText(
						prefs.locale,
						'Expected behavior: the Play Store listing shows "Not Found" until Steps 1-3 are completed.',
						'सामान्य जानकारी: चरण १-३ पूरा हुनुअघि गुगल प्ले स्टोर लिङ्क "Not Found" देखिनु सामान्य हो।'
					)}
				</span>
			</li>
		</ol>

		<div class="callout callout-forest" style="margin: 0;">
			<p style="margin: 0 0 0.4rem;">
				<strong>{pickText(prefs.locale, 'Important Note:', 'नोट:')}</strong>
				{pickText(
					prefs.locale,
					' Use the same Google account for both the signup form and Google Play Store. Participation is optional; your email is used only for Play Closed Testing allowlisting and is never accessed by the offline Akshar Keyboard app.',
					' फाराम भर्दा र गुगल प्ले स्टोरमा एउटै गुगल खाता प्रयोग गर्नुहोला। किबोर्ड प्रयोग गर्नुहोस्, त्रुटिहरू औँल्याउनुहोस् र आफ्ना अमूल्य सुझावहरू दिनुहोस्। हाम्रो भाषा, हाम्रो अक्षर। 🇳🇵'
				)}
			</p>
		</div>

		<div class="row-wrap">
			<a
				href={PLAY_CLOSED_TESTING.formUrl}
				target="_blank"
				rel="noopener noreferrer"
				class="btn btn-primary"
			>
				{pickText(prefs.locale, 'Step 1: Fill Tester Form ↗', 'चरण १: फाराम भर्नुहोस् ↗')}
			</a>
			<a
				href={PLAY_CLOSED_TESTING.optInUrl}
				target="_blank"
				rel="noopener noreferrer"
				class="btn btn-secondary"
			>
				{pickText(prefs.locale, 'Step 3: Join Testing ↗', 'चरण ३: Join Testing ↗')}
			</a>
			<a
				href={PLAY_CLOSED_TESTING.storeUrl}
				target="_blank"
				rel="noopener noreferrer"
				class="btn btn-ghost"
			>
				{pickText(prefs.locale, 'Step 4: Open Play Store ↗', 'चरण ४: Google Play खोल्नुहोस् ↗')}
			</a>
		</div>
	</article>

	<article id="fdroid" class="card stack-md fdroid-card">
		<div class="row-wrap" style="justify-content: space-between;">
			<div class="row-wrap">
				<span class="badge badge-forest">
					{pickText(
						prefs.locale,
						'Akshar Official F-Droid Repo · GitHub Pages',
						'अक्षर आधिकारिक F-Droid रिपोजिटरी · GitHub Pages'
					)}
				</span>
				<span class="badge">
					{pickText(
						prefs.locale,
						'Strict Offline · Zero Ads · Same Key as GitHub APKs',
						'पूर्ण अफलाइन · शून्य विज्ञापन · GitHub APK सँग एउटै हस्ताक्षर'
					)}
				</span>
			</div>
			<span class="badge badge-amber">{CURRENT_RELEASE_TAG}</span>
		</div>

		<div class="fdroid-grid">
			<div class="stack-md">
				<div class="stack-sm">
					<h2 style="margin: 0;">
						{pickText(
							prefs.locale,
							'Install via F-Droid (Self-Hosted Repo & Official Readiness)',
							'F-Droid बाट अक्षर इन्स्टल गर्नुहोस्'
						)}
					</h2>
					<p style="margin: 0; color: var(--text-muted);">
						{pickText(
							prefs.locale,
							'Add Akshar\'s official self-hosted F-Droid repository on GitHub Pages to receive signed Strict Offline Edition updates directly inside the F-Droid app without any Google account. Our pure-FOSS build recipe for the main F-Droid.org repository is also prepared and awaiting compliance review and owner approval.',
							'कुनै गुगल खाता बिना F-Droid एपबाट सिधै हस्ताक्षरित पूर्ण अफलाइन संस्करणका अपडेटहरू पाउन अक्षरको आधिकारिक F-Droid रिपोजिटरी थप्नुहोस्। मुख्य F-Droid.org का लागि शुद्ध FOSS बिल्ड रेसिपी पनि तयार भइसकेको छ।'
						)}
					</p>
				</div>

				<div class="stack-sm">
					<div class="row-wrap" style="justify-content: space-between;">
						<strong style="font-size: 0.85rem;">
							{pickText(prefs.locale, 'Repository URL', 'रिपोजिटरी URL')}
						</strong>
						<button type="button" class="btn btn-sm btn-ghost" onclick={copyFdroidRepoUrl}>
							{copiedFdroidUrl ? 'Copied ✓' : 'Copy Repo URL'}
						</button>
					</div>
					<div class="sha-box">{FDROID_DISTRIBUTION.repoUrl}</div>
					{#if FDROID_DISTRIBUTION.repoFingerprint}
						<div class="sha-box" style="font-size: 0.78rem;">
							SHA-256 Fingerprint: {FDROID_DISTRIBUTION.repoFingerprint}
						</div>
					{:else}
						<p class="form-hint" style="margin: 0;">
							{pickText(
								prefs.locale,
								'One-time owner activation pending: once the GitHub Pages workflow publishes the first signed repo index, the permanent repository SHA-256 fingerprint is published at /fdroid/repo/fingerprint.txt and pinned into this QR code.',
								'एकपटक सक्रियता बाँकी: GitHub Pages बाट पहिलो हस्ताक्षरित रिपोजिटरी प्रकाशित भएपछि स्थायी SHA-256 फिंगरप्रिन्ट /fdroid/repo/fingerprint.txt र यो QR कोडमा थपिनेछ।'
							)}
						</p>
					{/if}
				</div>

				<ol class="clean-list">
					<li>
						{pickText(
							prefs.locale,
							'Install the F-Droid app on Android (f-droid.org).',
							'आफ्नो एन्ड्रोइड फोनमा F-Droid एप (f-droid.org) इन्स्टल गर्नुहोस्।'
						)}
					</li>
					<li>
						{pickText(
							prefs.locale,
							'Open F-Droid -> Settings -> Repositories -> "+" and scan the QR code or paste the Repository URL above.',
							'F-Droid खोल्नुहोस् -> Settings -> Repositories -> "+" मा थिचेर QR कोड स्क्यान गर्नुहोस् वा माथिको URL पेस्ट गर्नुहोस्।'
						)}
					</li>
					<li>
						{pickText(
							prefs.locale,
							'Verify the repository SHA-256 fingerprint against fingerprint.txt and tap Add Repository.',
							'fingerprint.txt सँग SHA-256 फिंगरप्रिन्ट रुजु गरी Add Repository मा ट्याप गर्नुहोस्।'
						)}
					</li>
					<li>
						{pickText(
							prefs.locale,
							'Search for "Akshar" and install the Strict Offline Edition (org.projectakshar.keyboard).',
							'"Akshar" खोज्नुहोस् र पूर्ण अफलाइन संस्करण (org.projectakshar.keyboard) इन्स्टल गर्नुहोस्।'
						)}
					</li>
				</ol>

				<div class="row-wrap">
					<a href={fdroidQrPayload} class="btn btn-primary">
						{pickText(prefs.locale, 'Open in F-Droid App ↗', 'F-Droid एपमा खोल्नुहोस् ↗')}
					</a>
					<a
						href={githubBlobUrl(data.siteConfig.githubRepoUrl, FDROID_DISTRIBUTION.docsPath)}
						target="_blank"
						rel="noopener noreferrer"
						class="btn btn-secondary"
					>
						{pickText(prefs.locale, 'F-Droid & Signing Docs ↗', 'F-Droid र हस्ताक्षर विवरण ↗')}
					</a>
					<a
						href={githubBlobUrl(data.siteConfig.githubRepoUrl, FDROID_DISTRIBUTION.recipePath)}
						target="_blank"
						rel="noopener noreferrer"
						class="btn btn-ghost"
					>
						{pickText(prefs.locale, 'Official fdroiddata Recipe ↗', 'आधिकारिक fdroiddata रेसिपी ↗')}
					</a>
				</div>
			</div>

			<div class="qr-panel">
				<div class="qr-frame" role="img" aria-label={`Scannable QR code for ${fdroidQrPayload}`}>
					<svg
						viewBox={fdroidQrSvg.viewBox}
						xmlns="http://www.w3.org/2000/svg"
						shape-rendering="crispEdges"
						class="qr-svg"
					>
						<rect width="100%" height="100%" fill="#ffffff" />
						<path d={fdroidQrSvg.pathData} fill="#0f172a" />
					</svg>
				</div>
				<span class="qr-caption">
					{pickText(
						prefs.locale,
						'Scan inside F-Droid -> Repositories -> +',
						'F-Droid -> Repositories -> + बाट स्क्यान गर्नुहोस्'
					)}
				</span>
				<code class="qr-uri">{fdroidQrPayload}</code>
			</div>
		</div>

		<div class="callout callout-amber" style="margin: 0;">
			<strong>
				{pickText(
					prefs.locale,
					'Official F-Droid.org Main Repository Status:',
					'आधिकारिक F-Droid.org मुख्य रिपोजिटरी स्थिति:'
				)}
			</strong>
			{pickText(
				prefs.locale,
				' On hold. Akshar is not in the official repository at present, and nothing is submitted. The self-hosted repository above is the F-Droid channel.',
				' रोकिएको छ। आधिकारिक रिपोजिटरीमा गरिएको पेस अस्वीकृत भयो; अहिले केही पेस गरिएको छैन र नयाँ पेसका लागि परियोजना मालिकको निर्णय चाहिन्छ। माथिको आफ्नै रिपोजिटरी नै F-Droid च्यानल हो।'
			)}
		</div>
	</article>

	<div class="card stack-md">
		<div class="stack-sm">
			<h3 style="margin: 0;">
				{pickText(
					prefs.locale,
					'Release Channels (Alpha, Beta & Stable) & Signing Compatibility',
					'रिलिज च्यानलहरू (Alpha, Beta, Stable) र हस्ताक्षर अनुकूलता'
				)}
			</h3>
			<p style="margin: 0; color: var(--text-muted); font-size: 0.93rem;">
				{pickText(
					prefs.locale,
					'All channels share package ID org.projectakshar.keyboard. Android requires matching signing certificates for in-place upgrades.',
					'सबै च्यानलले org.projectakshar.keyboard प्याकेज ID प्रयोग गर्छन्। सिधै अपडेट हुन हस्ताक्षर प्रमाणपत्र मिल्नुपर्छ।'
				)}
			</p>
		</div>

		<div class="grid-3">
			{#each RELEASE_CHANNELS as channel (channel.id)}
				<div class="channel-box">
					<div class="row-wrap" style="justify-content: space-between;">
						<strong>{pickText(prefs.locale, channel.labelEn, channel.labelNe)}</strong>
						<span class={`badge ${channel.active ? 'badge-amber' : ''}`}>
							{pickText(prefs.locale, channel.statusEn, channel.statusNe)}
						</span>
					</div>
					<code style="font-size: 0.78rem;">{channel.tagPattern}</code>
					<p style="margin: 0; font-size: 0.88rem; color: var(--text-muted);">
						{pickText(prefs.locale, channel.summaryEn, channel.summaryNe)}
					</p>
				</div>
			{/each}
		</div>

		<div class="table-scroll">
			<table class="compat-table">
				<thead>
					<tr>
						<th>{pickText(prefs.locale, 'Channel', 'च्यानल')}</th>
						<th>{pickText(prefs.locale, 'Edition', 'संस्करण')}</th>
						<th>{pickText(prefs.locale, 'APK Signer', 'APK हस्ताक्षर')}</th>
						<th>{pickText(prefs.locale, 'In-Place Upgrades With', 'सिधा अपडेट मिल्ने')}</th>
					</tr>
				</thead>
				<tbody>
					<tr>
						<td><strong>GitHub Releases</strong></td>
						<td>Strict Offline, Offline Complete &amp; Full</td>
						<td>Akshar Release Key (<code>98:98:BF:...</code>)</td>
						<td>Akshar F-Droid Repo &amp; Obtainium</td>
					</tr>
					<tr>
						<td><strong>Akshar F-Droid Repo</strong></td>
						<td>Strict Offline only</td>
						<td>Akshar Release Key (<code>98:98:BF:...</code>)</td>
						<td>GitHub Releases &amp; Obtainium</td>
					</tr>
					<tr>
						<td><strong>Google Play Closed Testing</strong></td>
						<td>Offline Complete <em>(Strict Offline before this release)</em></td>
						<td>Google Play App Signing</td>
						<td>Google Play only <em>(back up, uninstall, reinstall to switch)</em></td>
					</tr>
					<tr>
						<td><strong>Official F-Droid.org</strong> <em>(planned)</em></td>
						<td>Strict Offline (Pure-FOSS dict)</td>
						<td>F-Droid Key <em>(or Akshar key if Reproducible Builds matches)</em></td>
						<td>Official F-Droid.org only</td>
					</tr>
				</tbody>
			</table>
		</div>
	</div>

	<div class="grid-2">
		{#each DOWNLOAD_EDITIONS as artifact (artifact.id)}
			{@const url = releaseDownloadUrl(data.siteConfig.githubRepoUrl, artifact.filename)}
			<article class="card stack-md">
				<div class="row-wrap" style="justify-content: space-between;">
					<span class={`badge ${artifact.internetPermission || artifact.recordAudioPermission ? 'badge-amber' : 'badge-forest'}`}>
						{pickText(prefs.locale, artifact.badgeEn, artifact.badgeNe)}
					</span>
					<span class="badge">{CURRENT_RELEASE_TAG}</span>
				</div>

				<div>
					<h2>{pickText(prefs.locale, artifact.nameEn, artifact.nameNe)}</h2>
					<code style="font-size: 0.8rem;">{artifact.filename}</code>
				</div>

				<ul class="clean-list">
					{#each pickText(prefs.locale, 'en', 'ne') === 'ne' ? artifact.highlightsNe : artifact.highlightsEn as point (point)}
						<li>{point}</li>
					{/each}
				</ul>

				<div class="stack-sm">
					<div class="row-wrap" style="justify-content: space-between;">
						<strong style="font-size: 0.84rem;">SHA-256 Checksum</strong>
						{#if artifact.sha256}
							<button
								type="button"
								class="btn btn-sm btn-ghost"
								onclick={() => copySha(artifact.id, artifact.sha256!)}
							>
								{copiedId === artifact.id ? 'Copied ✓' : 'Copy SHA-256'}
							</button>
						{:else}
							<a
								href={releaseDownloadUrl(data.siteConfig.githubRepoUrl, 'SHA256SUMS.txt')}
								target="_blank"
								rel="noopener noreferrer"
								class="btn btn-sm btn-ghost"
							>
								SHA256SUMS.txt ↗
							</a>
						{/if}
					</div>
					<div class="sha-box">
						{artifact.sha256 ?? `Published in SHA256SUMS.txt alongside ${artifact.filename} and CycloneDX 1.5 SBOMs`}
					</div>
				</div>

				<div class="row-wrap">
					<a href={url} class="btn btn-primary" rel="noopener noreferrer">
						{pickText(prefs.locale, 'Download APK ↓', 'APK डाउनलोड गर्नुहोस् ↓')}
					</a>
					<a
						href={releasePageUrl(data.siteConfig.githubRepoUrl)}
						target="_blank"
						rel="noopener noreferrer"
						class="btn btn-secondary"
					>
						{pickText(prefs.locale, 'Release Notes ↗', 'रिलिज विवरण ↗')}
					</a>
				</div>
			</article>
		{/each}
	</div>

	<figure class="preview-collage card stack-sm">
		<div class="row-wrap" style="justify-content: space-between;">
			<div class="row-wrap">
				<span class="badge badge-forest">
					{pickText(prefs.locale, 'Real Android Device Preview', 'वास्तविक एन्ड्रोइड उपकरण पूर्वावलोकन')}
				</span>
				<strong style="font-size: 0.96rem;">
					{pickText(prefs.locale, 'What You Get Inside Akshar', 'अक्षरभित्र के-के पाउनुहुन्छ')}
				</strong>
			</div>
			<a href="/features#screenshots" class="btn btn-sm btn-ghost">
				{pickText(prefs.locale, 'Inspect all 7 screenshots ->', 'सबै ७ स्क्रिनसट हेर्नुहोस् ->')}
			</a>
		</div>
		<div class="collage-wrap">
			<img
				src={HERO_COLLAGE_GRAPHIC.src}
				width={HERO_COLLAGE_GRAPHIC.width}
				height={HERO_COLLAGE_GRAPHIC.height}
				alt={pickText(prefs.locale, HERO_COLLAGE_GRAPHIC.altEn, HERO_COLLAGE_GRAPHIC.altNe)}
				loading="lazy"
				decoding="async"
				class="collage-img"
			/>
		</div>
		<figcaption class="form-hint">
			{pickText(prefs.locale, HERO_COLLAGE_GRAPHIC.captionEn, HERO_COLLAGE_GRAPHIC.captionNe)}
		</figcaption>
	</figure>

	<div class="card stack-sm">
		<div class="row-wrap" style="justify-content: space-between;">
			<h3 style="margin: 0;">Verify Your Downloaded APK ({CURRENT_RELEASE_TAG})</h3>
			<button type="button" class="btn btn-sm btn-secondary" onclick={copyVerifyCommands}>
				{copiedVerifyCmd ? 'Copied ✓' : 'Copy sha256sum commands'}
			</button>
		</div>
		<p>On Linux, macOS, or Termux, verify the cryptographic SHA-256 hash before installing:</p>
		<pre><code>{shaVerifySnippet}</code></pre>
		<p style="margin-bottom: 0;">
			Official GitHub Release page:
			<a
				href={releasePageUrl(data.siteConfig.githubRepoUrl)}
				target="_blank"
				rel="noopener noreferrer"
			>
				{releasePageUrl(data.siteConfig.githubRepoUrl)}
			</a>
		</p>
	</div>

	<div class="grid-2">
		<div class="card stack-sm">
			<span class="badge">iOS Status (Deferred - 0% Active Focus)</span>
			<h3>iOS &amp; iPadOS - Deferred Until Android Maturity</h3>
			<p>
				There is <strong>no iOS download yet</strong>. Active engineering is prioritized on making
				Akshar a rock-solid daily-driver keyboard on Android first (40% Android Keyboard + 35%
				Akshar Engine).
			</p>
			<p style="margin-bottom: 0;">
				Akshar’s shared Kotlin Multiplatform core (<code>:core:nepali-linguistics</code>) already
				compiles and passes tests for Apple targets (<code>iosArm64</code> /
				<code>iosSimulatorArm64</code>) so a future native Swift keyboard extension can launch cleanly
				without requiring “Allow Full Access” once Android reaches v1.0 maturity. See the
				<a href="/roadmap">Roadmap</a>.
			</p>
		</div>

		<div class="card stack-sm">
			<span class="badge badge-forest">Install &amp; Enable on Android</span>
			<h3>Quick Setup Steps</h3>
			<ol class="clean-list">
				<li>Download your preferred <code>{CURRENT_RELEASE_TAG}</code> APK above and verify its SHA-256 checksum.</li>
				<li>Install the APK (allow installation from your browser/file manager if prompted).</li>
				<li>Open <strong>Akshar</strong> -> follow the setup wizard to enable Akshar in Android System Settings.</li>
				<li>Switch layouts anytime via the flag key: Traditional Bakaman, Preeti mode, Direct Unicode Phonetic, Romanized Nepali, Direct Alphabet, and English QWERTY.</li>
			</ol>
		</div>
	</div>
</section>

<style>
	.clean-list {
		margin: 0;
		padding-left: 1.2rem;
		display: flex;
		flex-direction: column;
		gap: 0.42rem;
		color: var(--text-muted);
		font-size: 0.93rem;
	}

	.preview-collage {
		margin: 0;
		padding: 1.1rem;
	}

	.collage-wrap {
		border-radius: var(--radius-sm);
		overflow: hidden;
		border: 1px solid var(--border);
		background: #0f172a;
	}

	.collage-img {
		display: block;
		width: 100%;
		height: auto;
	}

	.play-testing-card {
		border-color: color-mix(in srgb, var(--accent-forest, #1f6f50) 35%, var(--border));
	}

	.play-steps {
		list-style: none;
		margin: 0;
		padding: 0;
		display: grid;
		gap: 0.75rem;
	}

	.play-steps li {
		display: flex;
		flex-direction: column;
		gap: 0.25rem;
		padding: 0.75rem 0.9rem;
		border-radius: var(--radius-sm);
		border: 1px solid var(--border);
		background: var(--surface-subtle, var(--surface));
		font-size: 0.93rem;
	}

	.step-link {
		font-family: ui-monospace, SFMono-Regular, Menlo, Monaco, Consolas, monospace;
		font-size: 0.84rem;
		word-break: break-all;
	}

	.step-note {
		font-size: 0.83rem;
		color: var(--text-muted);
	}

	.fdroid-card {
		border-color: color-mix(in srgb, var(--accent-forest, #1f6f50) 30%, var(--border));
	}

	.fdroid-grid {
		display: grid;
		grid-template-columns: minmax(0, 1.6fr) minmax(220px, 260px);
		gap: 1.25rem;
		align-items: start;
	}

	@media (max-width: 780px) {
		.fdroid-grid {
			grid-template-columns: 1fr;
		}
	}

	.qr-panel {
		display: flex;
		flex-direction: column;
		align-items: center;
		gap: 0.55rem;
		padding: 0.9rem;
		border-radius: var(--radius-sm);
		border: 1px solid var(--border);
		background: var(--surface-subtle, var(--surface));
		text-align: center;
	}

	.qr-frame {
		background: #ffffff;
		padding: 8px;
		border-radius: 10px;
		border: 1px solid #cbd5e1;
		width: 210px;
		height: 210px;
	}

	.qr-svg {
		display: block;
		width: 100%;
		height: 100%;
	}

	.qr-caption {
		font-size: 0.8rem;
		font-weight: 600;
		color: var(--text-muted);
	}

	.qr-uri {
		font-size: 0.72rem;
		word-break: break-all;
		color: var(--text-muted);
	}

	.grid-3 {
		display: grid;
		grid-template-columns: repeat(3, minmax(0, 1fr));
		gap: 0.85rem;
	}

	@media (max-width: 780px) {
		.grid-3 {
			grid-template-columns: 1fr;
		}
	}

	.channel-box {
		display: flex;
		flex-direction: column;
		gap: 0.4rem;
		padding: 0.85rem;
		border-radius: var(--radius-sm);
		border: 1px solid var(--border);
		background: var(--surface-subtle, var(--surface));
	}

	.table-scroll {
		overflow-x: auto;
	}

	.compat-table {
		width: 100%;
		border-collapse: collapse;
		font-size: 0.87rem;
	}

	.compat-table th,
	.compat-table td {
		text-align: left;
		padding: 0.55rem 0.65rem;
		border-bottom: 1px solid var(--border);
		vertical-align: top;
	}
</style>
