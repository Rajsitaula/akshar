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
		githubBlobUrl,
		releaseDownloadUrl,
		releasePageUrl
	} from '$lib/releases';
	import { HERO_COLLAGE_GRAPHIC } from '$lib/screenshots';

	interface Props {
		data: PageData;
	}

	let { data }: Props = $props();
	const prefs = usePreferences();
	const isNe = $derived(prefs.locale === 'ne');

	let copiedId = $state<string | null>(null);
	let copiedVerifyCmd = $state(false);
	let copiedFdroidUrl = $state(false);

	const shaVerifySnippet = $derived(buildSha256VerifyCommands(DOWNLOAD_EDITIONS));
	const fdroidQrPayload = $derived(data.fdroidQrPayload);
	const fdroidQrSvg = $derived(data.fdroidQrSvg);

	async function copyFdroidRepoUrl() {
		if (typeof navigator !== 'undefined' && navigator.clipboard) {
			await navigator.clipboard.writeText(FDROID_DISTRIBUTION.repoUrl);
			copiedFdroidUrl = true;
			setTimeout(() => {
				copiedFdroidUrl = false;
			}, 2500);
		}
	}

	async function copySha(id: string, sha: string) {
		if (typeof navigator !== 'undefined' && navigator.clipboard) {
			await navigator.clipboard.writeText(sha);
			copiedId = id;
			setTimeout(() => {
				if (copiedId === id) copiedId = null;
			}, 2500);
		}
	}

	async function copyVerifyCommands() {
		if (typeof navigator !== 'undefined' && navigator.clipboard) {
			await navigator.clipboard.writeText(shaVerifySnippet);
			copiedVerifyCmd = true;
			setTimeout(() => {
				copiedVerifyCmd = false;
			}, 2500);
		}
	}

	const cleanStatus = (text: string) => text.replaceAll(' · ', ', ');
</script>

<svelte:head>
	<title>
		{pickText(
			prefs.locale,
			`Download Akshar ${CURRENT_RELEASE_TAG}: Akshar`,
			`अक्षर ${CURRENT_RELEASE_TAG} डाउनलोड: अक्षर`
		)}
	</title>
	<meta
		name="description"
		content={pickText(
			prefs.locale,
			`Download Akshar ${CURRENT_RELEASE_TAG} for Android via Google Play Closed Testing, Akshar F-Droid repository, or signed GitHub Release APKs with SHA-256 checksums.`,
			`गुगल प्ले क्लोज्ड टेस्टिङ, अक्षर F-Droid रिपोजिटरी वा SHA-256 चेकसमसहित हस्ताक्षरित GitHub Release APK बाट एन्ड्रोइडका लागि अक्षर ${CURRENT_RELEASE_TAG} डाउनलोड गर्नुहोस्।`
		)}
	/>
</svelte:head>

<section class="page-header">
	<div class="container">
		<h1>{pickText(prefs.locale, 'Download Akshar Keyboard', 'अक्षर किबोर्ड डाउनलोड गर्नुहोस्')}</h1>
		<p class="lead">
			{pickText(
				prefs.locale,
				`Current release: ${CURRENT_RELEASE_TAG}. Join Google Play Closed Testing or download signed GitHub Release APKs without an account: Strict Offline (no microphone), Offline Complete (on-device Nepali voice typing), or Full (adds Android speech voice typing). No edition requests the INTERNET permission.`,
				`हालको संस्करण: ${CURRENT_RELEASE_TAG}। गुगल प्ले क्लोज्ड टेस्टिङमा सहभागी हुनुहोस् वा खाता बिना हस्ताक्षरित GitHub APK डाउनलोड गर्नुहोस्: पूर्ण अफलाइन (माइक्रोफोन छैन), Offline Complete (फोनमै नेपाली भ्वाइस टाइपिङ) वा पूर्ण संस्करण (Android स्पिच सेवाबाट भ्वाइस टाइपिङ)। कुनै पनि संस्करणमा INTERNET अनुमति छैन।`
			)}
		</p>
		<div class="row-wrap header-links">
			<a href="#google-play-testing" class="btn btn-primary">
				{pickText(prefs.locale, 'Google Play Closed Testing', 'गुगल प्ले क्लोज्ड टेस्टिङ')}
			</a>
			<a href="#fdroid" class="btn btn-outline">
				{pickText(prefs.locale, 'F-Droid repository', 'F-Droid रिपोजिटरी')}
			</a>
			<a href="#apk-editions" class="btn btn-ghost">
				{pickText(prefs.locale, 'Direct signed APKs', 'प्रत्यक्ष APK संस्करण')}
			</a>
		</div>
	</div>
</section>

<section class="container stack-xl download-body">
	<div class="callout callout-amber">
		<strong>{pickText(prefs.locale, 'Alpha release notice:', 'अल्फा रिलिज सूचना:')}</strong>
		{#if isNe}
			<code>{CURRENT_RELEASE_TAG}</code> Android 8.0+ (API 26+) का लागि GitHub Releases बाट स्थायी हस्ताक्षरित APK का रूपमा उपलब्ध छ। यस संस्करणमा रहेका सुविधा परियोजनाले अझै भौतिक फोनमा परीक्षण गरेको छैन। गुगल प्ले क्लोज्ड टेस्टिङ <code>{PLAY_CLOSED_TESTING.packageId}</code> अन्तर्गत खुला छ। अक्षरले तपाईंको हालको किबोर्ड आफैँ हटाउँदैन; सेटिङबाट तपाईंले आफैँ रोज्नुहुन्छ।
		{:else}
			<code>{CURRENT_RELEASE_TAG}</code> provides permanently signed release APKs directly from GitHub Releases for Android 8.0+ (API 26+). Nothing in this release has been tested on a physical device by the project yet. Google Play Closed Testing is open under <code>{PLAY_CLOSED_TESTING.packageId}</code>. Akshar does not replace your existing keyboard; you enable and choose it yourself in Android settings.
		{/if}
	</div>

	<article id="google-play-testing" class="card stack-md">
		<div class="row-between">
			<div class="row-wrap">
				<span class="badge badge-forest">
					{pickText(prefs.locale, 'Google Play Closed Testing (Active)', 'गुगल प्ले क्लोज्ड टेस्टिङ (सक्रिय)')}
				</span>
				<span class="badge">
					{pickText(
						prefs.locale,
						`Offline Complete (${PLAY_CLOSED_TESTING.packageId})`,
						`Offline Complete (${PLAY_CLOSED_TESTING.packageId})`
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
					'गुगल प्ले क्लोज्ड टेस्टिङमा सहभागी हुने तरिका'
				)}
			</h2>
			<p class="muted-copy">
				{pickText(
					prefs.locale,
					'From this release on, the Play build is the Offline Complete Edition: zero INTERNET permission, and RECORD_AUDIO strictly for on-device Nepali voice typing after you tap the microphone key (earlier Play builds were Strict Offline). Prefer no Google account or no microphone permission? Use the signed GitHub APKs below.',
					'यस रिलिजदेखि Play मा Offline Complete संस्करण जान्छ: INTERNET अनुमति छैन, र RECORD_AUDIO चाहिँ माइक्रोफोन कुञ्जी थिचेपछि फोनमै हुने नेपाली भ्वाइस टाइपिङका लागि मात्र हो (यसअघिका Play संस्करण पूर्ण अफलाइन थिए)। गुगल खाता वा माइक्रोफोन अनुमति बिना इन्स्टल गर्न तलका हस्ताक्षरित GitHub APK रोज्नुहोस्।'
				)}
			</p>
		</div>

		<ol class="play-steps">
			<li>
				<strong>
					{pickText(
						prefs.locale,
						'1. Fill out the tester registration form first.',
						'१. सबैभन्दा पहिले परीक्षक दर्ता फाराम भर्नुहोस्।'
					)}
				</strong>
				<a href={PLAY_CLOSED_TESTING.formUrl} target="_blank" rel="noopener noreferrer" class="step-link">
					{PLAY_CLOSED_TESTING.formUrl}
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
						'३. सूचीमा इमेल थपिएपछि तलको लिङ्कमा गएर Join Testing गर्नुहोस्।'
					)}
				</strong>
				<a href={PLAY_CLOSED_TESTING.optInUrl} target="_blank" rel="noopener noreferrer" class="step-link">
					{PLAY_CLOSED_TESTING.optInUrl}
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
				<a href={PLAY_CLOSED_TESTING.storeUrl} target="_blank" rel="noopener noreferrer" class="step-link">
					{PLAY_CLOSED_TESTING.storeUrl}
				</a>
				<span class="step-note">
					{pickText(
						prefs.locale,
						'Expected behavior: the Play Store listing shows "Not Found" until Steps 1 through 3 are completed.',
						'सामान्य जानकारी: चरण १ देखि ३ पूरा हुनुअघि प्ले स्टोर लिङ्क "Not Found" देखिनु सामान्य हो।'
					)}
				</span>
			</li>
		</ol>

		<div class="callout callout-forest">
			<p style="margin: 0;">
				<strong>{pickText(prefs.locale, 'Important note:', 'नोट:')}</strong>
				{pickText(
					prefs.locale,
					' Use the same Google account for the signup form and Google Play Store. Your email is used solely for Play allowlisting and is never accessed by the offline Akshar Keyboard app.',
					' फाराम भर्दा र गुगल प्ले स्टोरमा एउटै गुगल खाता प्रयोग गर्नुहोला। तपाईंको इमेल केवल परीक्षक सूचीका लागि प्रयोग हुन्छ र अफलाइन अक्षर एपले कहिल्यै पहुँच पाउँदैन।'
				)}
			</p>
		</div>

		<div class="row-wrap">
			<a href={PLAY_CLOSED_TESTING.formUrl} target="_blank" rel="noopener noreferrer" class="btn btn-primary">
				{pickText(prefs.locale, 'Step 1: Fill tester form', 'चरण १: फाराम भर्नुहोस्')}
			</a>
			<a href={PLAY_CLOSED_TESTING.optInUrl} target="_blank" rel="noopener noreferrer" class="btn btn-outline">
				{pickText(prefs.locale, 'Step 3: Join testing', 'चरण ३: Join Testing')}
			</a>
			<a href={PLAY_CLOSED_TESTING.storeUrl} target="_blank" rel="noopener noreferrer" class="btn btn-ghost">
				{pickText(prefs.locale, 'Step 4: Open Play Store', 'चरण ४: Google Play खोल्नुहोस्')}
			</a>
		</div>
	</article>

	<article id="fdroid" class="card stack-md">
		<div class="row-between">
			<div class="row-wrap">
				<span class="badge badge-forest">
					{pickText(
						prefs.locale,
						'Akshar Official F-Droid Repo (GitHub Pages)',
						'अक्षर आधिकारिक F-Droid रिपोजिटरी (GitHub Pages)'
					)}
				</span>
				<span class="badge">
					{pickText(
						prefs.locale,
						'Strict Offline, same signing key as GitHub APKs',
						'पूर्ण अफलाइन, GitHub APK सँग एउटै हस्ताक्षर'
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
							'Install via F-Droid',
							'F-Droid बाट अक्षर इन्स्टल गर्नुहोस्'
						)}
					</h2>
					<p class="muted-copy">
						{pickText(
							prefs.locale,
							'Add Akshar’s self-hosted F-Droid repository on GitHub Pages to receive signed Strict Offline Edition updates inside F-Droid without a Google account.',
							'कुनै गुगल खाता बिना F-Droid एपबाट सिधै हस्ताक्षरित पूर्ण अफलाइन संस्करणका अपडेटहरू पाउन अक्षरको आधिकारिक F-Droid रिपोजिटरी थप्नुहोस्।'
						)}
					</p>
				</div>

				<div class="stack-sm">
					<div class="row-between">
						<strong class="label-sm">
							{pickText(prefs.locale, 'Repository URL', 'रिपोजिटरी URL')}
						</strong>
						<button type="button" class="btn btn-sm btn-ghost copy-btn" onclick={copyFdroidRepoUrl}>
							{copiedFdroidUrl
								? pickText(prefs.locale, 'Copied', 'कपी भयो')
								: pickText(prefs.locale, 'Copy repo URL', 'URL कपी गर्नुहोस्')}
						</button>
					</div>
					<div class="sha-box">{FDROID_DISTRIBUTION.repoUrl}</div>
					{#if FDROID_DISTRIBUTION.repoFingerprint}
						<div class="sha-box">
							{pickText(prefs.locale, 'SHA-256 fingerprint:', 'SHA-256 फिंगरप्रिन्ट:')} {FDROID_DISTRIBUTION.repoFingerprint}
						</div>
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
							'Open F-Droid, go to Settings, Repositories, tap "+", and scan the QR code or paste the URL above.',
							'F-Droid खोली Settings, Repositories र "+" मा थिचेर QR कोड स्क्यान गर्नुहोस् वा माथिको URL पेस्ट गर्नुहोस्।'
						)}
					</li>
					<li>
						{pickText(
							prefs.locale,
							'Verify the repository SHA-256 fingerprint and tap Add Repository.',
							'रिपोजिटरीको SHA-256 फिंगरप्रिन्ट रुजु गरी Add Repository मा ट्याप गर्नुहोस्।'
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
					<a href={fdroidQrPayload} class="btn btn-outline">
						{pickText(prefs.locale, 'Open in F-Droid app', 'F-Droid एपमा खोल्नुहोस्')}
					</a>
					<a
						href={githubBlobUrl(data.siteConfig.githubRepoUrl, FDROID_DISTRIBUTION.docsPath)}
						target="_blank"
						rel="noopener noreferrer"
						class="btn btn-ghost"
					>
						{pickText(prefs.locale, 'F-Droid and signing docs', 'F-Droid र हस्ताक्षर विवरण')}
					</a>
					<a
						href={githubBlobUrl(data.siteConfig.githubRepoUrl, FDROID_DISTRIBUTION.recipePath)}
						target="_blank"
						rel="noopener noreferrer"
						class="btn btn-ghost"
					>
						{pickText(prefs.locale, 'fdroiddata recipe', 'fdroiddata रेसिपी')}
					</a>
				</div>
			</div>

			<div class="qr-panel">
				<div
					class="qr-frame"
					role="img"
					aria-label={pickText(
						prefs.locale,
						`Scannable QR code for ${fdroidQrPayload}`,
						`${fdroidQrPayload} का लागि स्क्यान गर्न मिल्ने QR कोड`
					)}
				>
					<svg
						viewBox={fdroidQrSvg.viewBox}
						xmlns="http://www.w3.org/2000/svg"
						shape-rendering="crispEdges"
						class="qr-svg"
					>
						<rect width="100%" height="100%" fill="var(--ink-on-accent)" />
						<path d={fdroidQrSvg.pathData} fill="var(--ink-on-gold)" />
					</svg>
				</div>
				<span class="qr-caption">
					{pickText(
						prefs.locale,
						'Scan in F-Droid Settings, Repositories, +',
						'F-Droid Settings, Repositories, + बाट स्क्यान गर्नुहोस्'
					)}
				</span>
				<code class="qr-uri">{fdroidQrPayload}</code>
			</div>
		</div>

		<div class="callout callout-amber">
			<strong>
				{pickText(
					prefs.locale,
					'Official F-Droid.org main repository status:',
					'आधिकारिक F-Droid.org मुख्य रिपोजिटरी स्थिति:'
				)}
			</strong>
			{pickText(
				prefs.locale,
				' On hold. Akshar is not in the official repository at present, and nothing is submitted. The self-hosted repository above is the F-Droid channel.',
				' रोकिएको छ। अक्षर हाल आधिकारिक मुख्य रिपोजिटरीमा छैन र नयाँ पेस गरिएको छैन। माथिको आफ्नै रिपोजिटरी नै F-Droid च्यानल हो।'
			)}
		</div>
	</article>

	<section class="stack-md" aria-labelledby="channels-heading">
		<div class="stack-xs">
			<h2 id="channels-heading" style="margin: 0;">
				{pickText(
					prefs.locale,
					'Release channels and signing compatibility',
					'रिलिज च्यानलहरू र हस्ताक्षर अनुकूलता'
				)}
			</h2>
			<p class="muted-copy">
				{pickText(
					prefs.locale,
					'All channels share package ID org.projectakshar.keyboard. Android requires matching signing certificates for in-place upgrades.',
					'सबै च्यानलले org.projectakshar.keyboard प्याकेज ID प्रयोग गर्छन्। सिधै अपडेट हुन हस्ताक्षर प्रमाणपत्र मिल्नुपर्छ।'
				)}
			</p>
		</div>

		<div class="grid-3">
			{#each RELEASE_CHANNELS as channel (channel.id)}
				<div class="channel-well">
					<div class="row-between">
						<strong>{pickText(prefs.locale, channel.labelEn, channel.labelNe)}</strong>
						<span class={`badge ${channel.active ? 'badge-amber' : ''}`}>
							{cleanStatus(pickText(prefs.locale, channel.statusEn, channel.statusNe))}
						</span>
					</div>
					<code class="tag-code">{channel.tagPattern}</code>
					<p class="channel-copy">{pickText(prefs.locale, channel.summaryEn, channel.summaryNe)}</p>
				</div>
			{/each}
		</div>

		<div class="table-wrap">
			<table>
				<thead>
					<tr>
						<th>{pickText(prefs.locale, 'Channel', 'च्यानल')}</th>
						<th>{pickText(prefs.locale, 'Edition', 'संस्करण')}</th>
						<th>{pickText(prefs.locale, 'APK signer', 'APK हस्ताक्षर')}</th>
						<th>{pickText(prefs.locale, 'In-place upgrades with', 'सिधा अपडेट मिल्ने')}</th>
					</tr>
				</thead>
				<tbody>
					<tr>
						<td><strong>GitHub Releases</strong></td>
						<td>{pickText(prefs.locale, 'Strict Offline, Offline Complete, and Full', 'पूर्ण अफलाइन, Offline Complete र पूर्ण')}</td>
						<td>{pickText(prefs.locale, 'Akshar Release Key', 'अक्षर रिलिज कुञ्जी')} (<code>98:98:BF:...</code>)</td>
						<td>{pickText(prefs.locale, 'Akshar F-Droid repo and Obtainium', 'अक्षर F-Droid रिपोजिटरी र Obtainium')}</td>
					</tr>
					<tr>
						<td><strong>Akshar F-Droid Repo</strong></td>
						<td>{pickText(prefs.locale, 'Strict Offline only', 'पूर्ण अफलाइन मात्र')}</td>
						<td>{pickText(prefs.locale, 'Akshar Release Key', 'अक्षर रिलिज कुञ्जी')} (<code>98:98:BF:...</code>)</td>
						<td>{pickText(prefs.locale, 'GitHub Releases and Obtainium', 'GitHub Releases र Obtainium')}</td>
					</tr>
					<tr>
						<td><strong>Google Play Closed Testing</strong></td>
						<td>{pickText(prefs.locale, 'Offline Complete (earlier builds were Strict Offline)', 'Offline Complete (यसअघिका संस्करण पूर्ण अफलाइन थिए)')}</td>
						<td>Google Play App Signing</td>
						<td>{pickText(prefs.locale, 'Google Play only (back up and reinstall to switch)', 'Google Play मात्र (बदल्न ब्याकअप लिएर पुनः इन्स्टल गर्नुहोस्)')}</td>
					</tr>
					<tr>
						<td><strong>{pickText(prefs.locale, 'Official F-Droid.org (on hold)', 'आधिकारिक F-Droid.org (रोकिएको)')}</strong></td>
						<td>{pickText(prefs.locale, 'Strict Offline (pure-FOSS dictionary)', 'पूर्ण अफलाइन (शुद्ध FOSS शब्दकोश)')}</td>
						<td>{pickText(prefs.locale, 'F-Droid key (or Akshar key if reproducible)', 'F-Droid कुञ्जी (वा पुनरुत्पादन मिले अक्षर कुञ्जी)')}</td>
						<td>{pickText(prefs.locale, 'Official F-Droid.org only', 'आधिकारिक F-Droid.org मात्र')}</td>
					</tr>
				</tbody>
			</table>
		</div>
	</section>

	<section id="apk-editions" class="stack-md" aria-labelledby="editions-heading">
		<h2 id="editions-heading">
			{pickText(prefs.locale, `Direct signed APKs (${CURRENT_RELEASE_TAG})`, `प्रत्यक्ष हस्ताक्षरित APK (${CURRENT_RELEASE_TAG})`)}
		</h2>
		<div class="grid-3">
			{#each DOWNLOAD_EDITIONS as artifact (artifact.id)}
				{@const url = releaseDownloadUrl(data.siteConfig.githubRepoUrl, artifact.filename)}
				<article class="card edition-card">
					<div class="stack-md">
						<div class="row-between">
							<span class={`badge ${artifact.recordAudioPermission ? 'badge-amber' : 'badge-forest'}`}>
								{cleanStatus(pickText(prefs.locale, artifact.badgeEn, artifact.badgeNe))}
							</span>
							<span class="badge">{CURRENT_RELEASE_TAG}</span>
						</div>

						<div class="stack-xs">
							<h3 style="margin: 0;">{pickText(prefs.locale, artifact.nameEn, artifact.nameNe)}</h3>
							<code class="tag-code">{artifact.filename}</code>
						</div>

						<ul class="clean-list">
							{#each isNe ? artifact.highlightsNe : artifact.highlightsEn as point (point)}
								<li>{point}</li>
							{/each}
						</ul>

						<div class="stack-xs">
							<div class="row-between">
								<strong class="label-sm">{pickText(prefs.locale, 'SHA-256 checksum', 'SHA-256 चेकसम')}</strong>
								{#if artifact.sha256}
									<button
										type="button"
										class="btn btn-sm btn-ghost"
										onclick={() => copySha(artifact.id, artifact.sha256!)}
									>
										{copiedId === artifact.id
											? pickText(prefs.locale, 'Copied', 'कपी भयो')
											: pickText(prefs.locale, 'Copy SHA-256', 'SHA-256 कपी')}
									</button>
								{:else}
									<a
										href={releaseDownloadUrl(data.siteConfig.githubRepoUrl, 'SHA256SUMS.txt')}
										target="_blank"
										rel="noopener noreferrer"
										class="text-action"
									>
										SHA256SUMS.txt
									</a>
								{/if}
							</div>
							<div class="sha-box">
								{artifact.sha256 ??
									pickText(
										prefs.locale,
										`Published in SHA256SUMS.txt alongside ${artifact.filename} and CycloneDX 1.5 SBOMs.`,
										`${artifact.filename} र CycloneDX 1.5 SBOM सँगै SHA256SUMS.txt मा प्रकाशित।`
									)}
							</div>
						</div>
					</div>

					<div class="row-wrap edition-actions">
						<a href={url} class="btn btn-outline btn-sm" rel="noopener noreferrer">
							{pickText(prefs.locale, 'Download APK', 'APK डाउनलोड')}
						</a>
						<a
							href={releasePageUrl(data.siteConfig.githubRepoUrl)}
							target="_blank"
							rel="noopener noreferrer"
							class="btn btn-ghost btn-sm"
						>
							{pickText(prefs.locale, 'Release notes', 'रिलिज विवरण')}
						</a>
					</div>
				</article>
			{/each}
		</div>
	</section>

	<figure class="preview-collage stack-sm">
		<div class="row-between">
			<strong class="preview-title">
				{pickText(prefs.locale, 'Real Android device preview', 'वास्तविक एन्ड्रोइड उपकरण पूर्वावलोकन')}
			</strong>
			<a href="/features#screenshots" class="text-action">
				{pickText(prefs.locale, 'Inspect all 7 screenshots', 'सबै ७ स्क्रिनसट हेर्नुहोस्')}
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
		<figcaption class="caption-copy">
			{pickText(prefs.locale, HERO_COLLAGE_GRAPHIC.captionEn, HERO_COLLAGE_GRAPHIC.captionNe)}
		</figcaption>
	</figure>

	<section class="card stack-sm" aria-labelledby="verify-apk-heading">
		<div class="row-between">
			<h2 id="verify-apk-heading" style="margin: 0;">
				{pickText(
					prefs.locale,
					`Verify your downloaded APK (${CURRENT_RELEASE_TAG})`,
					`डाउनलोड गरिएको APK रुजु गर्नुहोस् (${CURRENT_RELEASE_TAG})`
				)}
			</h2>
			<button type="button" class="btn btn-sm btn-outline copy-btn" onclick={copyVerifyCommands}>
				{copiedVerifyCmd
					? pickText(prefs.locale, 'Copied', 'कपी भयो')
					: pickText(prefs.locale, 'Copy sha256sum commands', 'कमान्ड कपी गर्नुहोस्')}
			</button>
		</div>
		<p class="muted-copy">
			{pickText(
				prefs.locale,
				'On Linux, macOS, or Termux, verify the SHA-256 hash before installing:',
				'इन्स्टल गर्नुअघि Linux, macOS वा Termux मा SHA-256 ह्यास रुजु गर्नुहोस्:'
			)}
		</p>
		<pre><code>{shaVerifySnippet}</code></pre>
		<p class="muted-copy">
			{pickText(prefs.locale, 'Official GitHub release page:', 'आधिकारिक GitHub रिलिज पृष्ठ:')}
			<a href={releasePageUrl(data.siteConfig.githubRepoUrl)} target="_blank" rel="noopener noreferrer">
				{releasePageUrl(data.siteConfig.githubRepoUrl)}
			</a>
		</p>
	</section>

	<div class="grid-2">
		<section class="card stack-sm">
			<span class="badge">{pickText(prefs.locale, 'iOS deferred', 'iOS स्थगित')}</span>
			<h2 style="margin: 0; font-size: var(--type-h2);">
				{pickText(prefs.locale, 'iOS and iPadOS status', 'iOS र iPadOS स्थिति')}
			</h2>
			<p class="muted-copy">
				{pickText(
					prefs.locale,
					'There is no iOS download yet. Engineering focus stays on making Akshar a reliable daily-driver Android keyboard first.',
					'अहिले iOS डाउनलोड उपलब्ध छैन। हालको मुख्य ध्यान अक्षरलाई भरपर्दो दैनिक एन्ड्रोइड किबोर्ड बनाउनुमा छ।'
				)}
			</p>
			<p class="muted-copy">
				{pickText(
					prefs.locale,
					'The shared Kotlin Multiplatform core already compiles for Apple targets (iosArm64 and iosSimulatorArm64) for a future native offline Swift extension.',
					'साझा Kotlin Multiplatform कोर Apple लक्ष्य (iosArm64 र iosSimulatorArm64) का लागि तयार छ, जसले भविष्यमा अफलाइन Swift किबोर्ड बनाउन सहज बनाउँछ।'
				)}
			</p>
			<a href="/roadmap" class="text-action">
				{pickText(prefs.locale, 'View roadmap', 'कार्ययोजना हेर्नुहोस्')}
			</a>
		</section>

		<section class="card stack-sm">
			<span class="badge badge-forest">{pickText(prefs.locale, 'Quick setup', 'छिटो सेटअप')}</span>
			<h2 style="margin: 0; font-size: var(--type-h2);">
				{pickText(prefs.locale, 'Install and enable on Android', 'एन्ड्रोइडमा इन्स्टल र सक्रिय गर्ने तरिका')}
			</h2>
			<ol class="clean-list">
				<li>
					{pickText(
						prefs.locale,
						`Download your preferred ${CURRENT_RELEASE_TAG} APK above and verify its SHA-256 checksum.`,
						`माथिबाट आफ्नो रुचिको ${CURRENT_RELEASE_TAG} APK डाउनलोड गरी SHA-256 चेकसम रुजु गर्नुहोस्।`
					)}
				</li>
				<li>
					{pickText(
						prefs.locale,
						'Install the APK (allow installation from your browser or file manager if prompted).',
						'APK इन्स्टल गर्नुहोस् (ब्राउजर वा फाइल म्यानेजरबाट अनुमति मागेमा स्वीकार गर्नुहोस्)।'
					)}
				</li>
				<li>
					{pickText(
						prefs.locale,
						'Open Akshar and follow the setup wizard to enable it in Android System Settings.',
						'अक्षर खोल्नुहोस् र सेटअप विचार्ड पछ्याएर एन्ड्रोइड प्रणाली सेटिङमा सक्रिय गर्नुहोस्।'
					)}
				</li>
				<li>
					{pickText(
						prefs.locale,
						'Switch layouts anytime with the flag key: Bakaman, Preeti mode, Unicode Phonetic, Romanized, Alphabet, and English QWERTY.',
						'झण्डा कुञ्जीबाट बकमान, प्रीति शैली, युनिकोड ध्वन्यात्मक, रोमनाइज्ड, वर्णमाला र अङ्ग्रेजी लेआउट तुरुन्त बदल्नुहोस्।'
					)}
				</li>
			</ol>
		</section>
	</div>
</section>

<style>
	.download-body {
		padding-bottom: 4rem;
	}

	.stack-xl {
		display: flex;
		flex-direction: column;
		gap: 2.25rem;
	}

	.stack-xs {
		display: flex;
		flex-direction: column;
		gap: 0.25rem;
	}

	.header-links {
		margin-top: 1.25rem;
	}

	.row-between {
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		justify-content: space-between;
		gap: 0.65rem 1rem;
	}

	.muted-copy {
		margin: 0;
		color: var(--ink-secondary);
		font-size: 0.95rem;
	}

	.label-sm {
		font-size: 0.86rem;
		color: var(--ink-primary);
	}

	.clean-list {
		margin: 0;
		padding-left: 1.2rem;
		display: flex;
		flex-direction: column;
		gap: 0.45rem;
		color: var(--ink-secondary);
		font-size: 0.93rem;
	}

	.play-steps {
		list-style: none;
		margin: 0;
		padding: 0;
		display: grid;
		gap: 0.65rem;
	}

	.play-steps li {
		display: flex;
		flex-direction: column;
		gap: 0.25rem;
		padding: 0.85rem 1rem;
		border-radius: var(--radius-md);
		background: var(--surface-subtle);
		font-size: 0.94rem;
		color: var(--ink-secondary);
	}

	.play-steps strong {
		color: var(--ink-primary);
	}

	.step-link {
		font-family: var(--font-mono);
		font-size: 0.84rem;
		word-break: break-all;
	}

	.step-note {
		font-size: 0.84rem;
		color: var(--ink-muted);
	}

	.fdroid-grid {
		display: grid;
		grid-template-columns: minmax(0, 1.6fr) minmax(220px, 260px);
		gap: 1.5rem;
		align-items: start;
	}

	.qr-panel {
		display: flex;
		flex-direction: column;
		align-items: center;
		gap: 0.6rem;
		padding: 1rem;
		border-radius: var(--radius-md);
		background: var(--surface-subtle);
		text-align: center;
	}

	.qr-frame {
		background: var(--ink-on-accent);
		padding: 8px;
		border-radius: var(--radius-sm);
		border: 1px solid var(--border-subtle);
		width: 210px;
		height: 210px;
	}

	.qr-svg {
		display: block;
		width: 100%;
		height: 100%;
	}

	.qr-caption {
		font-size: 0.82rem;
		font-weight: 600;
		color: var(--ink-primary);
	}

	.qr-uri {
		font-size: 0.72rem;
		word-break: break-all;
		color: var(--ink-muted);
	}

	.channel-well {
		display: flex;
		flex-direction: column;
		gap: 0.45rem;
		padding: 1.1rem;
		border-radius: var(--radius-md);
		background: var(--surface-subtle);
	}

	.channel-copy {
		margin: 0;
		font-size: 0.9rem;
		color: var(--ink-secondary);
	}

	.tag-code {
		align-self: flex-start;
		font-size: 0.78rem;
		word-break: break-all;
	}

	.edition-card {
		display: flex;
		flex-direction: column;
		justify-content: space-between;
		gap: 1.25rem;
	}

	.edition-actions {
		padding-top: 0.5rem;
		border-top: 1px solid var(--border-subtle);
	}

	.preview-collage {
		margin: 0;
		padding-top: 0.5rem;
		border-top: 1px solid var(--border-subtle);
	}

	.preview-title {
		font-size: 1rem;
		color: var(--ink-primary);
	}

	.collage-wrap {
		border-radius: var(--radius-lg);
		overflow: hidden;
		border: 1px solid var(--border-subtle);
		background: var(--surface-well);
	}

	.collage-img {
		display: block;
		width: 100%;
		height: auto;
	}

	.caption-copy {
		font-size: 0.86rem;
		color: var(--ink-muted);
	}

	.text-action {
		font-size: 0.88rem;
		font-weight: 600;
		text-decoration: underline;
		text-underline-offset: 0.2em;
	}

	.copy-btn {
		min-width: 9rem;
	}

	@media (max-width: 48.75rem) {
		.fdroid-grid {
			grid-template-columns: 1fr;
		}
	}
</style>
