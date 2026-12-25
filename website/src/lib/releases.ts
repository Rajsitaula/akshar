export interface ReleaseArtifact {
	id: 'offline' | 'full';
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
	edition: 'offline';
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

// The source tree is at v0.9.0-alpha.1 (gradle.properties) while that release is being prepared.
// CURRENT_RELEASE_TAG names the latest PUBLISHED release: it moves only when the new one is out.
export const CURRENT_RELEASE_TAG = 'v0.8.0-alpha.1';

export const PLAY_CLOSED_TESTING: PlayClosedTestingConfig = {
	active: true,
	packageId: 'org.projectakshar.keyboard',
	edition: 'offline',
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
		badgeEn: 'Zero INTERNET permission',
		badgeNe: 'शून्य इन्टरनेट अनुमति',
		filename: 'akshar-v0.8.0-alpha.1-offline-release.apk',
		sha256: null,
		internetPermission: false,
		recordAudioPermission: false,
		highlightsEn: [
			'Permanently signed org.projectakshar.keyboard APK (versionCode 9) matching Google Play & Akshar F-Droid repo with CI-verified zero INTERNET & zero RECORD_AUDIO',
			'Nepali calendar month view in the keyboard date tool, an in-app Nepali calendar & a home screen BS date widget, with Saturday & Sunday in red',
			'Offline swipe typing for English & Romanized Nepali (on by default), Romanized Nepali in search fields & physical keyboard support for Nepali layouts',
			'Animated Nepali stickers, 116 artistic Devanagari text stickers, a larger emoji grid & a new setup wizard with app language choice'
		],
		highlightsNe: [
			'Google Play र अक्षर F-Droid रिपोजिटरीसँग मिल्ने स्थायी हस्ताक्षरित org.projectakshar.keyboard APK (versionCode 9) - शून्य INTERNET र शून्य RECORD_AUDIO',
			'किबोर्डको मिति उपकरणमा महिनाको पात्रो, एपभित्र नेपाली पात्रो र होम स्क्रिन मिति विजेट, शनिबार र आइतबार रातो रङमा',
			'अङ्ग्रेजी र रोमनाइज्ड नेपालीमा अफलाइन स्वाइप टाइपिङ, खोज फिल्डमा रोमनाइज्ड नेपाली र भौतिक किबोर्ड समर्थन',
			'एनिमेटेड नेपाली स्टिकर, ११६ कलात्मक अक्षर स्टिकर, ठूलो इमोजी ग्रिड र एपको भाषा छनोटसहितको नयाँ सेटअप'
		]
	},
	{
		id: 'full',
		nameEn: 'Full Edition (Signed Release Alpha)',
		nameNe: 'पूर्ण संस्करण (हस्ताक्षरित अल्फा)',
		badgeEn: 'Optional Voice Typing (RECORD_AUDIO)',
		badgeNe: 'ऐच्छिक भ्वाइस टाइपिङ (RECORD_AUDIO)',
		filename: 'akshar-v0.8.0-alpha.1-full-release.apk',
		sha256: null,
		internetPermission: false,
		recordAudioPermission: true,
		highlightsEn: [
			'Includes everything in Strict Offline Edition (org.projectakshar.keyboard, versionCode 9) plus optional in-IME Voice Typing (RECORD_AUDIO, blocked in password fields)',
			'Nepali calendar month view, in-app Nepali calendar & home screen BS date widget, plus offline swipe typing for English & Romanized Nepali',
			'Romanized Nepali in search fields, physical keyboard support, animated Nepali stickers & CycloneDX 1.5 SBOMs',
			'Zero ads, zero trackers, zero background telemetry, zero keystroke uploads'
		],
		highlightsNe: [
			'पूर्ण अफलाइन संस्करणका सबै सुविधाका साथ ऐच्छिक भ्वाइस टाइपिङ (RECORD_AUDIO, पासवर्ड फिल्डमा बन्द)',
			'महिनाको पात्रो, एपभित्र नेपाली पात्रो, होम स्क्रिन मिति विजेट र अफलाइन स्वाइप टाइपिङ',
			'खोज फिल्डमा रोमनाइज्ड नेपाली, भौतिक किबोर्ड समर्थन, एनिमेटेड स्टिकर र CycloneDX 1.5 SBOM',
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
