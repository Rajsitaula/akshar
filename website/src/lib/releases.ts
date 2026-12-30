export interface ReleaseArtifact {
	// 'voice' is the build name of the Offline Complete Edition (called Offline Voice during development).
	id: 'offline' | 'voice' | 'full';
	nameEn: string;
	nameNe: string;
	badgeEn: string;
	badgeNe: string;
	filename: string;
	sha256: string | null;
	internetPermission: boolean;
	recordAudioPermission: boolean;
	highlightsEn: string[];
	highlightsNe: string[];
}

export interface PlayClosedTestingConfig {
	active: boolean;
	packageId: string;
	edition: 'offline' | 'voice';
	formUrl: string;
	optInUrl: string;
	storeUrl: string;
}

export interface FdroidDistributionConfig {
	repoUrl: string;
	repoWebUrl: string;
	fdroidAppUri: string;
	repoFingerprint: string | null;
	packageId: string;
	edition: 'offline';
	officialFdroidStatus: 'compliance-ready-pending-submission';
	recipePath: string;
	docsPath: string;
}

export interface ReleaseChannelInfo {
	id: 'alpha' | 'beta' | 'stable';
	labelEn: string;
	labelNe: string;
	statusEn: string;
	statusNe: string;
	active: boolean;
	tagPattern: string;
	summaryEn: string;
	summaryNe: string;
}

export const CURRENT_RELEASE_TAG = 'v0.9.0-alpha.5';

export const PLAY_CLOSED_TESTING: PlayClosedTestingConfig = {
	active: true,
	packageId: 'org.projectakshar.keyboard',
	// Offline Complete from v0.9.0-alpha.1 on; Play builds up to v0.8.0-alpha.1 were Strict Offline.
	edition: 'voice',
	formUrl: 'https://forms.gle/YvtEwjhJ9dVjb53t5',
	optInUrl: 'https://play.google.com/apps/testing/org.projectakshar.keyboard',
	storeUrl: 'https://play.google.com/store/apps/details?id=org.projectakshar.keyboard'
};

export const FDROID_DISTRIBUTION: FdroidDistributionConfig = {
	repoUrl: 'https://rajsitaula.github.io/akshar/fdroid/repo',
	repoWebUrl: 'https://rajsitaula.github.io/akshar/fdroid/',
	fdroidAppUri: 'fdroidrepos://rajsitaula.github.io/akshar/fdroid/repo',
	repoFingerprint: '51:83:6A:65:86:38:59:8F:7F:35:74:86:8C:45:41:37:5D:EC:D3:4B:2F:D8:C7:BF:D5:91:2E:94:8A:E3:1A:3E',
	packageId: 'org.projectakshar.keyboard',
	edition: 'offline',
	officialFdroidStatus: 'compliance-ready-pending-submission',
	recipePath: 'fdroid/metadata/org.projectakshar.keyboard.yml',
	docsPath: 'docs/FDROID.md'
};

export const RELEASE_CHANNELS: readonly ReleaseChannelInfo[] = [
	{
		id: 'alpha',
		labelEn: 'Alpha Channel',
		labelNe: 'अल्फा च्यानल (Alpha)',
		statusEn: `Active · ${CURRENT_RELEASE_TAG}`,
		statusNe: `सक्रिय · ${CURRENT_RELEASE_TAG}`,
		active: true,
		tagPattern: 'v0.x.y-alpha.N',
		summaryEn: 'Early community testing builds for Google Play Closed Testing, GitHub Releases, and Akshar F-Droid repo.',
		summaryNe: 'गुगल प्ले क्लोज्ड टेस्टिङ, GitHub Releases र अक्षर F-Droid रिपोजिटरीका लागि प्रारम्भिक परीक्षण संस्करण।'
	},
	{
		id: 'beta',
		labelEn: 'Beta Channel',
		labelNe: 'बेटा च्यानल (Beta)',
		statusEn: 'Upcoming',
		statusNe: 'आगामी',
		active: false,
		tagPattern: 'v0.x.y-beta.N',
		summaryEn: 'Stabilizing release candidates after broader physical-device QA and verified Nepali corpus expansion.',
		summaryNe: 'विस्तृत भौतिक उपकरण परीक्षण र प्रमाणित नेपाली शब्दकोश विस्तारपछिको स्थिर परीक्षण संस्करण।'
	},
	{
		id: 'stable',
		labelEn: 'Stable Channel',
		labelNe: 'स्थिर च्यानल (Stable)',
		statusEn: 'Upcoming (v1.0)',
		statusNe: 'आगामी (v1.0)',
		active: false,
		tagPattern: 'v1.x.y',
		summaryEn: 'Production-ready daily-driver releases for all users across Google Play, F-Droid, and GitHub Releases.',
		summaryNe: 'गुगल प्ले, F-Droid र GitHub Releases मा दैनिक प्रयोगका लागि उत्पादन-तयार संस्करण।'
	}
];

export function getFdroidQrPayload(config: FdroidDistributionConfig = FDROID_DISTRIBUTION): string {
	const fp = config.repoFingerprint?.replace(/:/g, '').trim();
	if (fp) {
		return `${config.fdroidAppUri}?fingerprint=${fp.toUpperCase()}`;
	}
	return config.fdroidAppUri;
}

export const RELEASE_ARTIFACTS: ReleaseArtifact[] = [
	{
		id: 'offline',
		nameEn: 'Strict Offline Edition (Signed Release Alpha)',
		nameNe: 'पूर्ण अफलाइन संस्करण (हस्ताक्षरित अल्फा)',
		badgeEn: 'Zero INTERNET permission, no microphone',
		badgeNe: 'शून्य इन्टरनेट अनुमति, माइक्रोफोन छैन',
		filename: 'akshar-v0.9.0-alpha.5-offline.apk',
		sha256: null,
		internetPermission: false,
		recordAudioPermission: false,
		highlightsEn: [
			'Permanently signed org.projectakshar.keyboard APK (versionCode 12) with CI-verified zero INTERNET & zero RECORD_AUDIO; the edition in the Akshar F-Droid repo',
			'Genuine Material 3 Expressive redesign (MaterialExpressiveTheme, SPEC_2025 dynamic colors, Akshar Parchment & Himalayan Night brand palette, reduced-motion support, 0 ms key-press blocking)',
			'Android typing-path stall fix eliminating global NLP preload mutex blocking and 14 main-thread runBlocking calls, plus compact default-off keypress popup',
			'All 6 layouts (including authentic Preeti Half-Shift alongside Traditional Bakaman), on-device neural Romanized transliteration, and Emoji Studio (experimental)'
		],
		highlightsNe: [
			'स्थायी हस्ताक्षरित org.projectakshar.keyboard APK (versionCode 12) - शून्य INTERNET र शून्य RECORD_AUDIO; अक्षर F-Droid रिपोजिटरीमा रहने संस्करण',
			'वास्तविक Material 3 Expressive डिजाइन (MaterialExpressiveTheme, SPEC_2025 डायनामिक रङ, अक्षर पार्चमेन्ट र हिमाली रात ब्रान्ड रङ, रिड्युस्ड-मोसन समर्थन र किस्ट्रोकमा शून्य ढिलाइ)',
			'किबोर्ड सुरु हुँदा वा लेआउट बदल्दा किस्ट्रोक अड्किने लक समस्या र मुख्य थ्रेडका १४ runBlocking कलहरू हटाइयो; सफा पूर्वनिर्धारित-बन्द की-प्रेस पपअप',
			'परम्परागत बकमानसँगै वास्तविक प्रिती हाफ-शिफ्टसहित सबै ६ लेआउट, फोनमै चल्ने न्युरल रोमनाइज्ड रूपान्तरण र इमोजी स्टुडियो (प्रयोगात्मक)'
		]
	},
	{
		id: 'voice',
		nameEn: 'Offline Complete Edition (Signed Release Alpha)',
		nameNe: 'Offline Complete संस्करण (हस्ताक्षरित अल्फा)',
		badgeEn: 'Zero INTERNET · on-device Nepali (Shrota) & English (Android on-device) voice typing',
		badgeNe: 'शून्य इन्टरनेट अनुमति · फोनमै नेपाली (Shrota) र अङ्ग्रेजी (Android अन-डिभाइस) भ्वाइस टाइपिङ',
		filename: 'akshar-v0.9.0-alpha.5-offline-complete.apk',
		sha256: null,
		internetPermission: false,
		recordAudioPermission: true,
		highlightsEn: [
			'Everything in Strict Offline (versionCode 12) plus automatic on-device voice typing by active layout: Shrota ASR for all Nepali layouts (including Romanized) and Android built-in on-device speech for English (Android 12+)',
			'Zero INTERNET permission and zero silent cloud fallback; if offline English is unavailable on your phone, Akshar explains how to enable or install it',
			'The microphone opens only after you tap the microphone key, audio is never saved, and voice typing is refused in password and payment fields',
			'The edition built for Google Play Closed Testing'
		],
		highlightsNe: [
			'पूर्ण अफलाइन संस्करणका सबै सुविधा (versionCode 12) र सक्रिय लेआउटअनुसार फोनमै भ्वाइस टाइपिङ: रोमनाइज्डसहित सबै नेपाली लेआउटमा Shrota ASR र अङ्ग्रेजी लेआउटमा Android को अन-डिभाइस स्पिच (Android 12+)',
			'शून्य INTERNET अनुमति र क्लाउड स्पिचमा कहिल्यै आफैँ नजाने सुरक्षा; अफलाइन अङ्ग्रेजी उपलब्ध नभए सक्षम वा डाउनलोड गर्ने स्पष्ट निर्देशन देखाइन्छ',
			'माइक्रोफोन कुञ्जी थिचेपछि मात्र खुल्छ, आवाज कहिल्यै सुरक्षित गरिँदैन र पासवर्ड तथा भुक्तानी फिल्डमा भ्वाइस टाइपिङ चल्दैन',
			'Google Play Closed Testing का लागि बनाइने संस्करण'
		]
	},
	{
		id: 'full',
		nameEn: 'Full Edition (Signed Release Alpha)',
		nameNe: 'पूर्ण संस्करण (हस्ताक्षरित अल्फा)',
		badgeEn: 'Zero INTERNET · on-device Nepali & English plus consented Android speech fallback',
		badgeNe: 'शून्य इन्टरनेट अनुमति · फोनमै नेपाली र अङ्ग्रेजी तथा सहमतिमा Android स्पिच विकल्प',
		filename: 'akshar-v0.9.0-alpha.5-full.apk',
		sha256: null,
		internetPermission: false,
		recordAudioPermission: true,
		highlightsEn: [
			'Everything in Offline Complete (org.projectakshar.keyboard, versionCode 12) plus optional system speech recognition fallback requiring explicit one-time user consent (and optional Android speech for Nepali)',
			'The app itself has no INTERNET permission; Android speech fallback uses your device speech service under its own privacy terms only after you tap Continue',
			'Voice typing is refused in password and payment fields',
			'Zero ads, zero trackers, zero background telemetry, zero keystroke uploads'
		],
		highlightsNe: [
			'Offline Complete संस्करणका सबै सुविधा (org.projectakshar.keyboard, versionCode 12) र स्पष्ट सहमतिपछि मात्र चल्ने प्रणाली स्पिच विकल्प (साथै रोजेमा नेपालीका लागि Android स्पिच)',
			'एपसँग INTERNET अनुमति छैन; प्रणाली स्पिच विकल्प तपाईंले Continue थिचेपछि मात्र छुट्टै एपको गोपनीयता नीतिअनुसार चल्छ',
			'पासवर्ड तथा भुक्तानी फिल्डमा भ्वाइस टाइपिङ चल्दैन',
			'शून्य विज्ञापन, शून्य ट्र्याकर, शून्य पृष्ठभूमि टेलिमेट्री'
		]
	}
];

export const DOWNLOAD_EDITIONS = RELEASE_ARTIFACTS;

export function getReleaseArtifact(id: ReleaseArtifact['id']): ReleaseArtifact {
	return RELEASE_ARTIFACTS.find((artifact) => artifact.id === id) ?? RELEASE_ARTIFACTS[0];
}

export function buildSha256VerifyCommands(
	artifacts: readonly ReleaseArtifact[] = RELEASE_ARTIFACTS
): string {
	return artifacts
		.map((artifact) =>
			artifact.sha256
				? `sha256sum ${artifact.filename}\n# Expected: ${artifact.sha256}`
				: `curl -fsSLO https://github.com/Rajsitaula/akshar/releases/download/${CURRENT_RELEASE_TAG}/SHA256SUMS.txt\nsha256sum -c --ignore-missing SHA256SUMS.txt # verifies ${artifact.filename}`
		)
		.join('\n\n');
}

export function releaseDownloadUrl(githubRepoUrl: string, filename: string): string {
	const base = githubRepoUrl.replace(/\/+$/, '');
	return `${base}/releases/download/${CURRENT_RELEASE_TAG}/${filename}`;
}

export function releasePageUrl(githubRepoUrl: string): string {
	const base = githubRepoUrl.replace(/\/+$/, '');
	return `${base}/releases/tag/${CURRENT_RELEASE_TAG}`;
}

export function githubBlobUrl(githubRepoUrl: string, path: string): string {
	const base = githubRepoUrl.replace(/\/+$/, '');
	return `${base}/blob/main/${path.replace(/^\/+/, '')}`;
}

export function githubTreeUrl(githubRepoUrl: string, path: string): string {
	const base = githubRepoUrl.replace(/\/+$/, '');
	return `${base}/tree/main/${path.replace(/^\/+/, '')}`;
}
