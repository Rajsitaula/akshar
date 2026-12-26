<script lang="ts">
	import type { PageData } from './$types';
	import { pickText } from '$lib/i18n';
	import { usePreferences } from '$lib/preferences.svelte';
	import {
		CURRENT_RELEASE_TAG,
		FDROID_DISTRIBUTION,
		PLAY_CLOSED_TESTING,
		RELEASE_ARTIFACTS,
		RELEASE_CHANNELS,
		buildSha256VerifyCommands,
		releaseDownloadUrl,
		releasePageUrl
	} from '$lib/releases';

	interface Props {
		data: PageData;
	}

	let { data }: Props = $props();
	const prefs = usePreferences();
	let copiedCmd = $state(false);

	const shaCommands = $derived(buildSha256VerifyCommands(RELEASE_ARTIFACTS));

	async function copyCommands() {
		if (typeof navigator !== 'undefined' && navigator.clipboard) {
			await navigator.clipboard.writeText(shaCommands);
			copiedCmd = true;
			setTimeout(() => {
				copiedCmd = false;
			}, 2500);
		}
	}
</script>

<svelte:head>
	<title>{pickText(prefs.locale, `Releases (${CURRENT_RELEASE_TAG}): Akshar`, `संस्करणहरू (${CURRENT_RELEASE_TAG}): अक्षर`)}</title>
	<meta
		name="description"
		content={pickText(
			prefs.locale,
			`Official Akshar release hub for ${CURRENT_RELEASE_TAG}: release channels, Android APK editions, F-Droid repository, Google Play testing, and SHA-256 verification.`,
			`अक्षर ${CURRENT_RELEASE_TAG} का आधिकारिक संस्करणहरू: रिलिज च्यानल, एन्ड्रोइड APK संस्करण, F-Droid, गुगल प्ले परीक्षण र SHA-256 प्रमाणीकरण।`
		)}
	/>
</svelte:head>

<section class="page-header">
	<div class="container">
		<h1>{pickText(prefs.locale, 'Akshar Releases', 'अक्षर संस्करणहरू')}</h1>
		<p class="lead">
			{pickText(
				prefs.locale,
				`Current release: ${CURRENT_RELEASE_TAG}. Every Android edition is published with transparent signing details, CycloneDX SBOM metadata, and SHA-256 checksums.`,
				`हालको संस्करण: ${CURRENT_RELEASE_TAG}। हरेक एन्ड्रोइड संस्करण पारदर्शी हस्ताक्षर विवरण, CycloneDX SBOM र SHA-256 चेकसमसहित प्रकाशित हुन्छ।`
			)}
		</p>
		<div class="row-wrap header-actions">
			<a href="/download" class="btn btn-primary">
				{pickText(prefs.locale, 'Open Download page', 'डाउनलोड पृष्ठ खोल्नुहोस्')}
			</a>
			<a
				href={releasePageUrl(data.siteConfig.githubRepoUrl)}
				target="_blank"
				rel="noopener noreferrer"
				class="btn btn-outline"
			>
				{pickText(prefs.locale, 'GitHub Release notes', 'GitHub रिलिज विवरण')}
			</a>
			<a href="/changelog" class="btn btn-ghost">
				{pickText(prefs.locale, 'Full changelog', 'पूर्ण परिवर्तन सूची')}
			</a>
		</div>
	</div>
</section>

<div class="container stack-xl releases-body">
	<section class="stack-md" aria-labelledby="channels-heading">
		<h2 id="channels-heading">
			{pickText(prefs.locale, 'Release channels', 'रिलिज च्यानलहरू')}
		</h2>
		<div class="grid-3">
			{#each RELEASE_CHANNELS as channel (channel.id)}
				<article class="card stack-sm">
					<div class="row-between">
						<h3 style="margin: 0;">{pickText(prefs.locale, channel.labelEn, channel.labelNe)}</h3>
						<span class={`badge ${channel.active ? 'badge-amber' : ''}`}>
							{pickText(prefs.locale, channel.statusEn, channel.statusNe)}
						</span>
					</div>
					<code class="tag-pattern">{channel.tagPattern}</code>
					<p class="card-copy">{pickText(prefs.locale, channel.summaryEn, channel.summaryNe)}</p>
				</article>
			{/each}
		</div>
	</section>

	<section class="stack-md" aria-labelledby="artifacts-heading">
		<div class="row-between">
			<h2 id="artifacts-heading">
				{pickText(prefs.locale, `Artifacts for ${CURRENT_RELEASE_TAG}`, `${CURRENT_RELEASE_TAG} का APK संस्करणहरू`)}
			</h2>
			<a
				href={releaseDownloadUrl(data.siteConfig.githubRepoUrl, 'SHA256SUMS.txt')}
				target="_blank"
				rel="noopener noreferrer"
				class="text-action"
			>
				SHA256SUMS.txt
			</a>
		</div>

		<div class="table-wrap">
			<table>
				<thead>
					<tr>
						<th>{pickText(prefs.locale, 'Edition', 'संस्करण')}</th>
						<th>{pickText(prefs.locale, 'Filename', 'फाइल नाम')}</th>
						<th>{pickText(prefs.locale, 'Permissions', 'अनुमतिहरू')}</th>
						<th>{pickText(prefs.locale, 'Action', 'कार्य')}</th>
					</tr>
				</thead>
				<tbody>
					{#each RELEASE_ARTIFACTS as artifact (artifact.id)}
						<tr>
							<td>
								<strong>{pickText(prefs.locale, artifact.nameEn, artifact.nameNe)}</strong>
								<div class="cell-sub">{pickText(prefs.locale, artifact.badgeEn, artifact.badgeNe)}</div>
							</td>
							<td><code>{artifact.filename}</code></td>
							<td>
								<span class={`badge ${artifact.recordAudioPermission ? 'badge-amber' : 'badge-forest'}`}>
									{artifact.recordAudioPermission
										? pickText(prefs.locale, 'No INTERNET, RECORD_AUDIO on tap', 'INTERNET छैन, ट्यापमा RECORD_AUDIO')
										: pickText(prefs.locale, 'No INTERNET, no mic', 'INTERNET र माइक्रोफोन छैन')}
								</span>
							</td>
							<td>
								<a
									href={releaseDownloadUrl(data.siteConfig.githubRepoUrl, artifact.filename)}
									rel="noopener noreferrer"
									class="btn btn-outline btn-sm"
								>
									{pickText(prefs.locale, 'Download APK', 'APK डाउनलोड')}
								</a>
							</td>
						</tr>
					{/each}
				</tbody>
			</table>
		</div>
	</section>

	<section class="grid-2" aria-label={pickText(prefs.locale, 'Distribution channels', 'वितरण माध्यमहरू')}>
		<article class="card stack-sm">
			<h2>{pickText(prefs.locale, 'Google Play Closed Testing', 'गुगल प्ले क्लोज्ड टेस्टिङ')}</h2>
			<p class="card-copy">
				{pickText(
					prefs.locale,
					`Active under package ID ${PLAY_CLOSED_TESTING.packageId}. Register once to join testing and receive Play Store updates.`,
					`प्याकेज ID ${PLAY_CLOSED_TESTING.packageId} अन्तर्गत सक्रिय छ। Play Store अपडेट पाउन एकपटक दर्ता गर्नुहोस्।`
				)}
			</p>
			<div class="row-wrap">
				<a href="/download#google-play-testing" class="btn btn-outline btn-sm">
					{pickText(prefs.locale, 'Setup instructions', 'सहभागी हुने विधि')}
				</a>
			</div>
		</article>

		<article class="card stack-sm">
			<h2>{pickText(prefs.locale, 'Akshar F-Droid repository', 'अक्षर F-Droid रिपोजिटरी')}</h2>
			<p class="card-copy">
				{pickText(
					prefs.locale,
					`Self-hosted repository carrying the Strict Offline Edition (${FDROID_DISTRIBUTION.packageId}) signed with the same key as GitHub APKs.`,
					`GitHub APK जस्तै हस्ताक्षर भएको पूर्ण अफलाइन संस्करण (${FDROID_DISTRIBUTION.packageId}) उपलब्ध हुने आफ्नै F-Droid रिपोजिटरी।`
				)}
			</p>
			<div class="sha-box">{FDROID_DISTRIBUTION.repoUrl}</div>
			<div class="row-wrap">
				<a href="/download#fdroid" class="btn btn-outline btn-sm">
					{pickText(prefs.locale, 'QR code and fingerprint', 'QR कोड र फिंगरप्रिन्ट')}
				</a>
			</div>
		</article>
	</section>

	<section class="card stack-sm" aria-labelledby="verify-heading">
		<div class="row-between">
			<h2 id="verify-heading" style="margin: 0;">
				{pickText(prefs.locale, 'Verify SHA-256 checksums', 'SHA-256 चेकसम रुजु गर्नुहोस्')}
			</h2>
			<button type="button" class="btn btn-outline btn-sm copy-btn" onclick={copyCommands}>
				{copiedCmd
					? pickText(prefs.locale, 'Copied', 'कपी भयो')
					: pickText(prefs.locale, 'Copy commands', 'कमान्ड कपी गर्नुहोस्')}
			</button>
		</div>
		<p class="card-copy">
			{pickText(
				prefs.locale,
				'Check downloaded APKs against SHA256SUMS.txt on Linux, macOS, or Termux before installing.',
				'इन्स्टल गर्नुअघि Linux, macOS वा Termux मा डाउनलोड गरिएका APK लाई SHA256SUMS.txt सँग रुजु गर्नुहोस्।'
			)}
		</p>
		<pre><code>{shaCommands}</code></pre>
	</section>
</div>

<style>
	.releases-body {
		padding-bottom: 4rem;
	}

	.stack-xl {
		display: flex;
		flex-direction: column;
		gap: 2.75rem;
	}

	.header-actions {
		margin-top: 1.25rem;
	}

	.row-between {
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		justify-content: space-between;
		gap: 0.75rem 1rem;
	}

	.tag-pattern {
		align-self: flex-start;
		font-size: 0.8rem;
	}

	.card-copy {
		margin: 0;
		font-size: 0.94rem;
		color: var(--ink-secondary);
	}

	.cell-sub {
		margin-top: 0.25rem;
		font-size: 0.84rem;
		color: var(--ink-muted);
	}

	.text-action {
		font-weight: 600;
		font-size: 0.92rem;
		text-decoration: underline;
		text-underline-offset: 0.2em;
	}

	.copy-btn {
		min-width: 9.5rem;
	}
</style>
