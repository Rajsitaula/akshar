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

export const CURRENT_RELEASE_TAG = 'v0.9.0-alpha.1';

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
		filename: 'akshar-v0.9.0-alpha.1-offline.apk',
		sha256: null,
		internetPermission: false,
		recordAudioPermission: false,
		highlightsEn: [
			'Permanently signed org.projectakshar.keyboard APK (versionCode 10) with CI-verified zero INTERNET & zero RECORD_AUDIO; the edition in the Akshar F-Droid repo',
			'Neural Romanized Nepali transliteration on the device (experimental, on by default): this edition contains the ONNX Runtime inference runtime and a transliteration model, no speech model and no microphone access',
			'Emoji Studio (experimental): blend two emoji into one sticker on the phone, with a tab of Nepali blends',
			'Nepali dictionary rebuilt from open sources only; the Romanized full stop key types ।; the Nepali calendar has a year picker'
		],
		highlightsNe: [
			'स्थायी हस्ताक्षरित org.projectakshar.keyboard APK (versionCode 10) - शून्य INTERNET र शून्य RECORD_AUDIO; अक्षर F-Droid रिपोजिटरीमा रहने संस्करण',
			'फोनमै चल्ने न्युरल रोमनाइज्ड रूपान्तरण (प्रयोगात्मक, सुरुदेखि नै खुला): यस संस्करणमा ONNX Runtime र रूपान्तरण मोडेल छन्; बोली चिन्ने मोडेल र माइक्रोफोनको पहुँच छैन',
			'इमोजी स्टुडियो (प्रयोगात्मक): दुई इमोजी मिसाएर फोनमै एउटा स्टिकर, नेपाली मिश्रणहरूको ट्याबसहित',
			'खुला स्रोतबाट मात्र बनेको नेपाली शब्दकोश; रोमनाइज्डको पूर्णविराम कुञ्जीमा ।; पात्रोमा साल छान्ने सुविधा'
		]
	},
	{
		id: 'voice',
		nameEn: 'Offline Complete Edition (Signed Release Alpha)',
		nameNe: 'Offline Complete संस्करण (हस्ताक्षरित अल्फा)',
		badgeEn: 'Zero INTERNET · on-device Nepali voice typing (RECORD_AUDIO)',
		badgeNe: 'शून्य इन्टरनेट अनुमति · फोनमै नेपाली भ्वाइस टाइपिङ (RECORD_AUDIO)',
		filename: 'akshar-v0.9.0-alpha.1-offline-complete.apk',
		sha256: null,
		internetPermission: false,
		recordAudioPermission: true,
		highlightsEn: [
			'Everything in the Strict Offline Edition (versionCode 10) plus on-device Nepali voice typing (experimental) with the bundled Shrota Tiny v9 model; zero INTERNET permission',
			'The microphone opens only after you tap the microphone key, audio is never saved, and voice typing is refused in password and payment fields',
			'The edition built for Google Play from v0.9.0-alpha.1 on (Play builds up to v0.8.0-alpha.1 were Strict Offline)',
			'Not yet tested on a physical device by the project'
		],
		highlightsNe: [
			'पूर्ण अफलाइन संस्करणका सबै सुविधा (versionCode 10) र फोनमै हुने नेपाली भ्वाइस टाइपिङ (प्रयोगात्मक), सँगै आउने Shrota Tiny v9 मोडेलसहित; इन्टरनेट अनुमति छैन',
			'माइक्रोफोन कुञ्जी थिचेपछि मात्र माइक्रोफोन खुल्छ, आवाज कहिल्यै सुरक्षित गरिँदैन, र पासवर्ड तथा भुक्तानी फिल्डमा भ्वाइस टाइपिङ चल्दैन',
			'v0.9.0-alpha.1 देखि Google Play का लागि बन्ने संस्करण (v0.8.0-alpha.1 सम्म Play मा पूर्ण अफलाइन संस्करण थियो)',
			'परियोजनाले अहिलेसम्म फोनमा परीक्षण गरेको छैन'
		]
	},
	{
		id: 'full',
		nameEn: 'Full Edition (Signed Release Alpha)',
		nameNe: 'पूर्ण संस्करण (हस्ताक्षरित अल्फा)',
		badgeEn: 'Zero INTERNET · on-device and Android speech voice typing (RECORD_AUDIO)',
		badgeNe: 'शून्य इन्टरनेट अनुमति · फोनमै र Android को स्पिच सेवाबाट भ्वाइस टाइपिङ (RECORD_AUDIO)',
		filename: 'akshar-v0.9.0-alpha.1-full.apk',
		sha256: null,
		internetPermission: false,
		recordAudioPermission: true,
		highlightsEn: [
			'Everything in the Offline Complete Edition (org.projectakshar.keyboard, versionCode 10) plus voice typing through the speech service of your Android system: English, and Nepali if you choose it',
			'The app itself has no INTERNET permission; the Android speech service is a separate app that may use the network under its own privacy terms',
			'Voice typing is refused in password and payment fields',
			'Zero ads, zero trackers, zero background telemetry, zero keystroke uploads'
		],
		highlightsNe: [
			'Offline Complete संस्करणका सबै सुविधा (versionCode 10) र तपाईंको Android प्रणालीको स्पिच सेवाबाट भ्वाइस टाइपिङ: अङ्ग्रेजी, र रोजेमा नेपाली',
			'एपसँग INTERNET अनुमति छैन; Android को स्पिच सेवा छुट्टै एप हो, जसले आफ्नै गोपनीयता सर्तअनुसार नेटवर्क प्रयोग गर्न सक्छ',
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
